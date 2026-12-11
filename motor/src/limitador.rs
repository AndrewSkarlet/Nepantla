//! Limitador suave con anticipación (0.12.0, corrección 3; ajustado en el bloque 6).
//!
//! Va después del remuestreo y antes de pasar a 32 bits, en lugar de recortar en seco.
//! Solo actúa cuando hay remuestreo: sin procesamiento la ruta sigue siendo bit-perfect.
//!
//! - Detección: pico de muestra a la frecuencia de salida, que es lo que se recorta al
//!   pasar a 32 bits. Techo duro de −0.3 dBFS, sin rodilla: por debajo no toca nada.
//!   (Hasta el bloque 6 estimaba además picos entre muestras bajo 176.4 kHz: con un pico de
//!   −0.62 dBFS limitaba 178 056 muestras en el Motorola. Esa detección queda disponible
//!   con `con_picos_entre_muestras`, pero no se usa.)
//! - Ganancia: mínimo deslizante de la ganancia necesaria en una ventana de anticipación
//!   (1.5 ms) seguido de un promedio de la misma longitud: la ganancia ya bajó cuando el
//!   pico sale de la línea de retardo y nunca supera la necesaria. Recuperación exponencial.
//! - Sin asignar memoria en el proceso: todo se reserva al crearlo.

use std::collections::VecDeque;

/// Techo del limitador (dBFS de pico de muestra)
pub const TECHO_DBFS: f64 = -0.3;
/// Una muestra cuenta como limitada si su ganancia bajó más de 0.001 dB
const UMBRAL_LIMITADA: f64 = 0.999_884_877; // 10^(−0.001/20)
const ANTICIPACION_MS: f64 = 1.5;
const RECUPERACION_MS: f64 = 80.0;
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
    /// El de la cadena: pico de muestra
    pub fn nuevo(frecuencia: u32) -> Self {
        Self::crear(frecuencia, false)
    }

    /// Con estimación de picos entre muestras (interpolación 4×); no se usa en la cadena
    pub fn con_picos_entre_muestras(frecuencia: u32) -> Self {
        Self::crear(frecuencia, true)
    }

    fn crear(frecuencia: u32, entre_muestras: bool) -> Self {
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
            pico_real: entre_muestras,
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
            // Solo cuentan las muestras cuya ganancia de verdad bajó (más de 0.001 dB)
            if g < UMBRAL_LIMITADA {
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
    fn bajo_el_techo_no_limita_aunque_entre_muestras_pase() {
        // fs/4 con fase de 45°: las muestras quedan en ±0.707·A y el pico real es A.
        // Con A = 0.99 el pico de muestra es −3.1 dBFS: no se toca nada (la versión
        // anterior estimaba el pico real y limitaba)
        let x = senal(48_000, 12_000.0, 0.99, 4_800, std::f64::consts::FRAC_PI_4);
        let mut l = Limitador::nuevo(48_000);
        let y = correr(&mut l, &x);
        assert_eq!(l.muestras_limitadas, 0);
        assert_eq!(y, x);
        // La estimación entre muestras sigue disponible
        let mut l = Limitador::con_picos_entre_muestras(48_000);
        let _ = correr(&mut l, &x);
        assert!(l.muestras_limitadas > 0);
    }

    /// El caso medido en el Motorola: pico de −0.62 dBFS antes del limitador → 0 muestras
    #[test]
    fn pico_de_menos_0_62_dbfs_no_limita_nada() {
        let a = 10f64.powf(-0.62 / 20.0);
        let mut x = senal(48_000, 997.0, a * 0.5, 48_000, 0.0);
        // Ráfagas que llegan justo a −0.62 dBFS, con mucho contenido agudo
        for (i, v) in x.iter_mut().enumerate().skip(10_000).take(2_000) {
            *v = if (i / 2) % 2 == 0 { a } else { -a };
        }
        let mut l = Limitador::nuevo(48_000);
        let y = correr(&mut l, &x);
        assert_eq!(l.muestras_limitadas, 0);
        assert_eq!(y, x);
    }

    #[test]
    fn justo_sobre_el_techo_limita_pocas_muestras() {
        // Un solo pico 0.1 dB sobre el techo: se limita el pico y su entorno, no la canción
        let mut x = senal(48_000, 997.0, 0.3, 48_000, 0.0);
        let techo = 10f64.powf(TECHO_DBFS / 20.0);
        x[20_000] = techo * 10f64.powf(0.1 / 20.0);
        x[20_001] = x[20_000];
        let mut l = Limitador::nuevo(48_000);
        let y = correr(&mut l, &x);
        assert!(y.iter().fold(0f64, |m, v| m.max(v.abs())) <= techo + 1e-9);
        assert!(l.muestras_limitadas > 0);
        // Anticipación + recuperación (80 ms de constante) hasta quedar a menos de 0.001 dB:
        // unos 370 ms, por debajo de medio segundo
        assert!(l.muestras_limitadas < 48_000, "{} muestras", l.muestras_limitadas);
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
