//! Limitador suave con anticipación (0.12.0, corrección 3; ajustado en el bloque 6).
//!
//! Va después del remuestreo y antes de pasar a 32 bits, en lugar de recortar en seco.
//! Solo actúa cuando hay remuestreo: sin procesamiento la ruta sigue siendo bit-perfect.
//!
//! - Detección: pico de muestra a la frecuencia de salida, que es lo que se recorta al
//!   pasar a 32 bits. Techo duro de −0.3 dBFS, sin rodilla: por debajo no toca nada.
//!   (Hasta el bloque 6 estimaba además picos entre muestras bajo 176.4 kHz: con picos de
//!   muestra bajo el techo, como −0.62 dBFS, llegaba a limitar más de cien mil muestras
//!   de una canción. Esa detección queda disponible con `con_picos_entre_muestras`, pero no
//!   se usa.)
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
    /// Ganancias de la ventana del promedio que no son 1 (0 = en reposo)
    no_unos: usize,
    /// Camino rápido en reposo (bloque 7): las pruebas lo apagan para comparar
    rapido: bool,
    /// Lo mismo para `recuperar`
    por_tramos: bool,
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
            no_unos: 0,
            rapido: true,
            por_tramos: true,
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
        // Recuperación: sube despacio; baja de inmediato (el promedio suaviza la bajada). A
        // menos de 10⁻¹² de 1 (inaudible) se fija en 1: si no, por redondeo nunca llegaba
        self.recuperada = (self.recuperada + (1.0 - self.recuperada) * self.recuperacion).min(minimo);
        if self.recuperada > 1.0 - 1e-12 {
            self.recuperada = 1.0;
        }
        self.ganancias.push_back(self.recuperada);
        self.suma += self.recuperada;
        if self.recuperada != 1.0 {
            self.no_unos += 1;
        }
        if self.ganancias.len() > self.largo {
            let sale = self.ganancias.pop_front().unwrap_or(1.0);
            self.suma -= sale;
            if sale != 1.0 {
                self.no_unos -= 1;
            }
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
        salida.reserve(entrada.len());
        let frames = entrada.len() / 2;
        let mut i = 0;
        while i < frames {
            // Camino rápido (bloque 7): en reposo, lo que no pasa del techo sale tal cual,
            // solo retrasado; el resultado es el mismo que frame por frame
            if self.en_reposo() {
                let techo = self.techo;
                let tramo = entrada[i * 2..frames * 2].chunks_exact(2)
                    .take_while(|f| f[0].abs() <= techo && f[1].abs() <= techo).count();
                if tramo > 0 {
                    self.pasar_en_reposo(&entrada[i * 2..(i + tramo) * 2], salida);
                    i += tramo;
                    continue;
                }
            } else if self.solo_recupera() {
                let hechos = self.recuperar(&entrada[i * 2..frames * 2], salida);
                if hechos > 0 {
                    i += hechos;
                    continue;
                }
            }
            self.entrados += 1;
            self.empujar((entrada[i * 2], entrada[i * 2 + 1]), salida);
            i += 1;
        }
    }

    /// Ganancia 1 en toda la ventana y la anticipación ya llena (solo con pico de muestra)
    fn en_reposo(&self) -> bool {
        self.rapido && !self.pico_real && self.recuperada == 1.0 && self.no_unos == 0
            && self.ganancias.len() == self.largo && self.retardo.len() + 1 == self.largo
            && self.minimos.front().is_none_or(|&(_, g)| g == 1.0)
    }

    /// `tramo` (frames bajo el techo) en reposo: sale lo que estaba en el retardo y entra lo
    /// nuevo; las ganancias siguen en 1 y el mínimo deslizante queda en 1
    fn pasar_en_reposo(&mut self, tramo: &[f64], salida: &mut Vec<f64>) {
        let k = tramo.len() / 2;
        let d = self.retardo.len();
        if k >= d {
            for (l, r) in self.retardo.drain(..) {
                salida.push(l);
                salida.push(r);
            }
            salida.extend_from_slice(&tramo[..(k - d) * 2]);
            self.retardo.extend(tramo[(k - d) * 2..].chunks_exact(2).map(|f| (f[0], f[1])));
        } else {
            for _ in 0..k {
                let (l, r) = self.retardo.pop_front().unwrap_or((0.0, 0.0));
                salida.push(l);
                salida.push(r);
            }
            self.retardo.extend(tramo.chunks_exact(2).map(|f| (f[0], f[1])));
        }
        self.indice += k as u64;
        self.minimos.clear();
        self.minimos.push_back((self.indice - 1, 1.0));
        // Todas las ganancias de la ventana son 1: la suma vuelve a ser exacta
        self.suma = self.largo as f64;
        self.entrados += k as u64;
        self.salidos += k as u64;
    }

    /// Nada en la ventana pide bajar: la ganancia solo va de vuelta a 1 (y la anticipación ya está llena)
    fn solo_recupera(&self) -> bool {
        self.por_tramos && !self.pico_real && self.ganancias.len() == self.largo && self.retardo.len() + 1 == self.largo
            && self.minimos.front().is_some_and(|&(_, g)| g == 1.0)
    }

    /// Los frames bajo el techo mientras la ganancia vuelve a 1, hasta el primero que pasa del techo o hasta quedar en reposo. Las cuentas
    /// son las de `evaluar`, en el mismo orden (da los mismos bits), sin buscar en cada frame el mínimo, que aquí siempre es 1. Devuelve
    /// cuántos frames hizo
    fn recuperar(&mut self, entrada: &[f64], salida: &mut Vec<f64>) -> usize {
        let (techo, largo, paso) = (self.techo, self.largo as f64, self.recuperacion);
        let (mut recuperada, mut suma, mut no_unos) = (self.recuperada, self.suma, self.no_unos);
        let mut limitados = 0u64;
        let mut hechos = 0;
        for f in entrada.chunks_exact(2) {
            // Aquí `procesar` ya pasaría al reposo
            if f[0].abs().max(f[1].abs()) > techo || hechos > 0 && recuperada == 1.0 && no_unos == 0 {
                break;
            }
            recuperada = (recuperada + (1.0 - recuperada) * paso).min(1.0);
            if recuperada > 1.0 - 1e-12 {
                recuperada = 1.0;
            }
            let sale = self.ganancias.pop_front().unwrap_or(1.0);
            self.ganancias.push_back(recuperada);
            suma += recuperada;
            suma -= sale;
            no_unos = no_unos + (recuperada != 1.0) as usize - (sale != 1.0) as usize;
            let g = suma / largo;
            let g = if g > 1.0 - 1e-12 { 1.0 } else { g };
            limitados += (g < UMBRAL_LIMITADA) as u64;
            self.retardo.push_back((f[0], f[1]));
            let (l, r) = self.retardo.pop_front().unwrap_or((0.0, 0.0));
            salida.extend_from_slice(&[l * g, r * g]);
            hechos += 1;
        }
        if hechos > 0 {
            (self.recuperada, self.suma, self.no_unos) = (recuperada, suma, no_unos);
            self.muestras_limitadas += limitados * 2;
            self.indice += hechos as u64;
            self.minimos.clear();
            self.minimos.push_back((self.indice - 1, 1.0));
            self.entrados += hechos as u64;
            self.salidos += hechos as u64;
        }
        hechos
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
        // +2.7 dBFS: un pico sobre la escala completa, como los que deja el remuestreo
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

    /// Ráfagas agudas con picos de muestra bajo el techo (−0.62 dBFS) → 0 muestras limitadas:
    /// la detección es por muestra, no entre muestras
    #[test]
    fn rafagas_agudas_bajo_el_techo_no_limitan_nada() {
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

#[cfg(test)]
mod pruebas_reposo {
    use super::*;

    /// El camino rápido da exactamente lo mismo que frame por frame: música bajo el techo,
    /// con picos que sí limitan en medio y recuperación hasta volver al reposo
    #[test]
    fn el_camino_rapido_da_lo_mismo() {
        let fs = 384_000u32;
        let mut x = Vec::new();
        for (amp, frames) in [(0.5, 40_000usize), (1.4, 3_000), (0.6, 120_000), (0.98, 2_000), (0.3, 50_000)] {
            x.extend((0..frames).flat_map(|i| { let v = amp * (i as f64 * 0.0173).sin(); [v, -v * 0.9] }));
        }
        let correr = |rapido: bool, bloque: usize| {
            let mut l = Limitador::nuevo(fs);
            l.rapido = rapido;
            l.por_tramos = rapido;
            let (mut todo, mut y) = (Vec::new(), Vec::new());
            for b in x.chunks(bloque * 2) {
                l.procesar(b, &mut y);
                todo.extend_from_slice(&y);
            }
            l.vaciar(&mut y);
            todo.extend_from_slice(&y);
            (todo, l.muestras_limitadas)
        };
        let (lento, n_lento) = correr(false, 4096);
        assert!(n_lento > 0, "la prueba debe limitar algo");
        for bloque in [1usize, 7, 500, 4096, 100_000] {
            let (rapido, n) = correr(true, bloque);
            assert_eq!(rapido.len(), lento.len(), "bloque {bloque}");
            assert!(rapido.iter().zip(&lento).all(|(a, b)| a == b), "bloque {bloque}: distinto");
            assert_eq!(n, n_lento, "bloque {bloque}");
        }
    }

    /// `recuperar` contra frame por frame, con música que pasa del techo cada tanto: la recuperación se corta a la mitad una y otra vez, que es donde los dos
    /// caminos se turnan. Bit por bit, y con el mismo estado al final. (El reposo va en los dos: al volver a él la suma se
    /// pone exacta, así que contra la cuenta sin reposo el último bit sí puede cambiar después)
    #[test]
    fn recuperar_por_tramos_da_los_mismos_bits() {
        let mut semilla = 7u64;
        let mut azar = || {
            semilla = semilla.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407);
            (semilla >> 11) as f64 / (1u64 << 53) as f64
        };
        for fs in [44_100u32, 96_000] {
            // Golpes de 1 a 40 ms sobre el techo, separados de 0 a 700 ms (y uno de 4 s: llega al reposo)
            let mut x: Vec<f64> = Vec::new();
            for k in 0..40 {
                let calma = if k == 20 { 4.0 } else { azar() * 0.7 };
                for (s, amp) in [(calma, 0.9), (0.001 + azar() * 0.039, 1.0 + azar())] {
                    x.extend((0..(s * fs as f64) as usize).flat_map(|_| [amp * (azar() * 2.0 - 1.0), amp * (azar() * 2.0 - 1.0)]));
                }
            }
            let correr = |por_tramos: bool, bloque: usize| {
                let mut l = Limitador::nuevo(fs);
                l.por_tramos = por_tramos;
                let (mut todo, mut y) = (Vec::new(), Vec::new());
                for b in x.chunks(bloque * 2) {
                    l.procesar(b, &mut y);
                    todo.extend(y.iter().map(|v| v.to_bits()));
                }
                let estado = (l.recuperada.to_bits(), l.suma.to_bits(), l.no_unos, l.indice, l.entrados, l.salidos, l.muestras_limitadas);
                l.vaciar(&mut y);
                todo.extend(y.iter().map(|v| v.to_bits()));
                (todo, estado)
            };
            let lento = correr(false, 4096);
            assert!(lento.1.6 > 0, "la prueba debe limitar algo");
            for bloque in [1usize, 97, 4096, x.len()] {
                assert!(correr(true, bloque) == lento, "{fs} Hz, bloque {bloque}: distinto");
            }
        }
    }
}

#[cfg(test)]
mod medicion_limitador {
    /// cargo test --release medir_limitador -- --nocapture --ignored
    #[test]
    #[ignore]
    fn medir_limitador() {
        let fs = 384_000u32;
        let n = fs as usize * 10;
        let x: Vec<f64> = (0..n).flat_map(|i| { let v = 0.5 * (i as f64 * 0.0163).sin(); [v, v] }).collect();
        let mut l = super::Limitador::nuevo(fs);
        let mut y = Vec::new();
        let t = std::time::Instant::now();
        for b in x.chunks(8192) {
            l.procesar(b, &mut y);
        }
        let s = t.elapsed().as_secs_f64();
        println!("limitador 384 kHz: {:.1}× tiempo real ({:.1} ms por 10 s)", 10.0 / s, s * 1e3);
    }
}
