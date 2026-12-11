//! Limitador suave de pico real (0.12.0, corrección 3).
//!
//! Va después del remuestreo y antes de pasar a 32 bits, en lugar de recortar en seco.
//! Solo actúa cuando hay remuestreo: sin procesamiento la ruta sigue siendo bit-perfect.
//!
//! - Detección: pico de muestra y, si la salida va a menos de 176.4 kHz, también los
//!   picos entre muestras (interpolación 4× con sinc de 8 coeficientes, ventana de Lanczos).
//!   A 176.4 kHz o más la salida ya está sobremuestreada respecto al audio: el pico de
//!   muestra se aproxima al real.
//! - Ganancia: mínimo deslizante de la ganancia necesaria en una ventana de anticipación
//!   (1.5 ms) seguido de un promedio de la misma longitud: la ganancia ya bajó cuando el
//!   pico sale de la línea de retardo y nunca supera la necesaria. Recuperación exponencial.
//! - Sin asignar memoria en el proceso: todo se reserva al crearlo.

use std::collections::VecDeque;

/// Techo del limitador (dBFS de pico real)
pub const TECHO_DBFS: f64 = -0.3;
const ANTICIPACION_MS: f64 = 1.5;
const RECUPERACION_MS: f64 = 80.0;
/// A partir de esta frecuencia el pico de muestra basta como estimación del pico real
const FRECUENCIA_SOBREMUESTREADA: u32 = 176_400;
/// Muestras de contexto de la interpolación a cada lado (8 coeficientes)
const MEDIO: usize = 4;

pub struct Limitador {
    techo: f64,
    largo: usize,
    recuperacion: f64,
    pico_real: bool,
    /// Coeficientes de la interpolación en las fases 1/4, 2/4 y 3/4
    coef: [[f64; 2 * MEDIO]; 3],
    /// Frames recientes de entrada para la interpolación (izq, der)
    historia: VecDeque<(f64, f64)>,
    /// Línea de retardo de la señal (frames ya evaluados)
    retardo: VecDeque<(f64, f64)>,
    /// Mínimo deslizante (índice, ganancia necesaria)
    minimos: VecDeque<(u64, f64)>,
    /// Ganancias tras la recuperación, para el promedio
    ganancias: VecDeque<f64>,
    suma: f64,
    recuperada: f64,
    indice: u64,
    /// Frames que entraron y que ya salieron (el vaciado entrega la diferencia)
    entrados: u64,
    salidos: u64,
    /// Muestras (por canal) a las que se bajó la ganancia
    pub muestras_limitadas: u64,
}

fn sinc(x: f64) -> f64 {
    if x.abs() < 1e-12 { 1.0 } else { (std::f64::consts::PI * x).sin() / (std::f64::consts::PI * x) }
}

impl Limitador {
    pub fn nuevo(frecuencia: u32) -> Self {
        let largo = ((frecuencia as f64 * ANTICIPACION_MS / 1000.0).round() as usize).max(1);
        let mut coef = [[0.0; 2 * MEDIO]; 3];
        for (f, fila) in coef.iter_mut().enumerate() {
            let fase = (f + 1) as f64 / 4.0;
            for (k, c) in fila.iter_mut().enumerate() {
                // Muestras desde i−3 hasta i+4; el punto está en i + fase
                let x = fase - (k as f64 - (MEDIO as f64 - 1.0));
                *c = sinc(x) * sinc(x / MEDIO as f64);
            }
        }
        let mut historia = VecDeque::with_capacity(2 * MEDIO + 1);
        // Contexto de silencio antes del primer frame
        historia.extend(std::iter::repeat_n((0.0, 0.0), MEDIO - 1));
        Self {
            techo: 10f64.powf(TECHO_DBFS / 20.0),
            largo,
            recuperacion: 1.0 - (-1.0 / (frecuencia as f64 * RECUPERACION_MS / 1000.0)).exp(),
            pico_real: frecuencia < FRECUENCIA_SOBREMUESTREADA,
            coef,
            historia,
            retardo: VecDeque::with_capacity(largo + 2 * MEDIO + 2),
            minimos: VecDeque::with_capacity(largo + 2),
            ganancias: VecDeque::with_capacity(largo + 1),
            suma: 0.0,
            recuperada: 1.0,
            indice: 0,
            entrados: 0,
            salidos: 0,
            muestras_limitadas: 0,
        }
    }

    /// Frames de retardo que introduce (anticipación + contexto de la interpolación)
    pub fn retardo_frames(&self) -> usize {
        self.largo - 1 + if self.pico_real { MEDIO } else { 0 }
    }

    /// Pico (estimado) del tramo que empieza en el frame `MEDIO−1` de la historia
    fn pico_del_frame(&self) -> f64 {
        let (l, r) = self.historia[MEDIO - 1];
        let mut p = l.abs().max(r.abs());
        if self.pico_real {
            for fila in &self.coef {
                let (mut a, mut b) = (0.0, 0.0);
                for (c, &(x, y)) in fila.iter().zip(self.historia.iter()) {
                    a += c * x;
                    b += c * y;
                }
                p = p.max(a.abs()).max(b.abs());
            }
        }
        p
    }

    /// Un frame evaluado entra a la anticipación; sale (si ya está lleno) el frame limitado
    fn evaluar(&mut self, frame: (f64, f64), pico: f64, salida: &mut Vec<f64>) {
        let necesaria = if pico > self.techo { self.techo / pico } else { 1.0 };
        let i = self.indice;
        self.indice += 1;
        while self.minimos.back().is_some_and(|&(_, g)| g >= necesaria) {
            self.minimos.pop_back();
        }
        self.minimos.push_back((i, necesaria));
        while self.minimos.front().is_some_and(|&(j, _)| j + (self.largo as u64) <= i) {
            self.minimos.pop_front();
        }
        let minimo = self.minimos.front().map(|&(_, g)| g).unwrap_or(1.0);
        // Recuperación: sube despacio; baja de inmediato (el promedio suaviza la bajada)
        self.recuperada = (self.recuperada + (1.0 - self.recuperada) * self.recuperacion).min(minimo);
        self.ganancias.push_back(self.recuperada);
        self.suma += self.recuperada;
        if self.ganancias.len() > self.largo {
            self.suma -= self.ganancias.pop_front().unwrap_or(1.0);
        }
        self.retardo.push_back(frame);
        if self.retardo.len() >= self.largo {
            let g = if self.ganancias.len() == self.largo { self.suma / self.largo as f64 } else { 1.0 };
            let (l, r) = self.retardo.pop_front().unwrap_or((0.0, 0.0));
            // Por redondeo del promedio, 1 − ε cuenta como sin cambio
            let g = if g > 1.0 - 1e-12 { 1.0 } else { g };
            if g < 1.0 {
                self.muestras_limitadas += 2;
            }
            self.salidos += 1;
            salida.push(l * g);
            salida.push(r * g);
        }
    }

    /// Procesa audio estéreo entrelazado y agrega a `salida` lo que ya pasó el retardo
    pub fn procesar(&mut self, entrada: &[f64], salida: &mut Vec<f64>) {
        salida.clear();
        for fr in entrada.chunks_exact(2) {
            self.entrados += 1;
            self.empujar((fr[0], fr[1]), salida);
        }
    }

    fn empujar(&mut self, frame: (f64, f64), salida: &mut Vec<f64>) {
        if !self.pico_real {
            let pico = frame.0.abs().max(frame.1.abs());
            self.evaluar(frame, pico, salida);
            return;
        }
        self.historia.push_back(frame);
        if self.historia.len() < 2 * MEDIO {
            return;
        }
        let pico = self.pico_del_frame();
        let evaluado = self.historia[MEDIO - 1];
        self.historia.pop_front();
        self.evaluar(evaluado, pico, salida);
    }

    /// Fin de la pista: entrega lo que queda en el retardo (empuja silencio detrás)
    pub fn vaciar(&mut self, salida: &mut Vec<f64>) {
        salida.clear();
        while self.salidos < self.entrados {
            self.empujar((0.0, 0.0), salida);
        }
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    fn senal(frecuencia: u32, hz: f64, amplitud: f64, frames: usize, fase: f64) -> Vec<f64> {
        (0..frames).flat_map(|n| {
            let v = amplitud * (2.0 * std::f64::consts::PI * hz * n as f64 / frecuencia as f64 + fase).sin();
            [v, v]
        }).collect()
    }

    fn correr(l: &mut Limitador, entrada: &[f64]) -> Vec<f64> {
        let mut todo = Vec::new();
        let mut tramo = Vec::new();
        for bloque in entrada.chunks(1000) {
            l.procesar(bloque, &mut tramo);
            todo.extend_from_slice(&tramo);
        }
        l.vaciar(&mut tramo);
        todo.extend_from_slice(&tramo);
        todo
    }

    #[test]
    fn bajo_el_techo_no_cambia_nada_salvo_el_retardo() {
        for f in [48_000, 384_000] {
            let x = senal(f, 1000.0, 0.5, 4_800, 0.3);
            let mut l = Limitador::nuevo(f);
            let d = l.retardo_frames();
            let y = correr(&mut l, &x);
            assert_eq!(y.len(), x.len(), "el vaciado devuelve todo el retardo");
            assert_eq!(l.muestras_limitadas, 0);
            assert_eq!(&y[..], &x[..], "sin cambio y alineado (retardo {d} frames compensado por el orden)");
        }
    }

    #[test]
    fn baja_los_picos_al_techo_sin_recortar() {
        // +2.7 dBFS como el pico real medido en el G8
        let x = senal(384_000, 997.0, 10f64.powf(2.7 / 20.0), 38_400, 0.0);
        let mut l = Limitador::nuevo(384_000);
        let y = correr(&mut l, &x);
        let pico = y.iter().fold(0f64, |m, v| m.max(v.abs()));
        assert!(pico <= 10f64.powf(TECHO_DBFS / 20.0) + 1e-9, "pico {pico}");
        assert!(l.muestras_limitadas > 0);
        assert_eq!(y.len(), x.len());
    }

    #[test]
    fn detecta_picos_entre_muestras_a_48_khz() {
        // fs/4 con fase de 45°: las muestras quedan en ±0.707·A, el pico real es A
        let a = 0.99;
        let x = senal(48_000, 12_000.0, a, 4_800, std::f64::consts::FRAC_PI_4);
        let muestra = x.iter().fold(0f64, |m, v| m.max(v.abs()));
        assert!(muestra < 0.71, "pico de muestra {muestra}");
        let mut l = Limitador::nuevo(48_000);
        let _ = correr(&mut l, &x);
        assert!(l.muestras_limitadas > 0, "el pico real (−0.09 dBFS) pasa el techo aunque las muestras no");
        // A 384 kHz no se interpola: solo pico de muestra
        let mut l = Limitador::nuevo(384_000);
        let _ = correr(&mut l, &senal(384_000, 1000.0, 0.95, 3_840, 0.0));
        assert_eq!(l.muestras_limitadas, 0);
    }

    #[test]
    fn la_ganancia_vuelve_despues_del_pico() {
        let f = 48_000;
        let mut x = senal(f, 1000.0, 0.5, 48_000, 0.0);
        // Un golpe de +3 dB en medio
        for v in x[20_000..20_200].iter_mut() {
            *v *= 2.8;
        }
        let mut l = Limitador::nuevo(f);
        let y = correr(&mut l, &x);
        // El golpe va de los frames 10 000 a 10 100; 6 constantes de recuperación después
        // (80 ms = 3 840 frames), la ganancia ya volvió casi a 1
        let tras = 2 * (10_100 + 6 * 3_840);
        let dif = y[tras..].iter().zip(&x[tras..]).fold(0f64, |m, (a, b)| m.max((a - b).abs()));
        assert!(dif < 2e-3, "diferencia {dif}");
        // Antes del golpe (menos la anticipación), intacta
        let antes = 2 * (10_000 - 200);
        assert_eq!(&y[..antes], &x[..antes]);
        assert!(y.iter().fold(0f64, |m, v| m.max(v.abs())) <= 1.0);
    }
}
