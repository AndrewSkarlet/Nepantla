//! 0.39.0: los golpes graves de lo que suena, para que el teléfono vibre con ellos. Vibra la app (`Vibracion.kt`); aquí se dice
//! cuándo y con qué fuerza.
//!
//! Solo mira una copia de lo que ya se escribió en el búfer, así que no puede cambiar el sonido. Lo hace el hilo de la sesión, que
//! va hasta 1 s por delante de lo que se oye: el callback solo apunta por dónde va. Apagado no mira nada.
//!
//! Lo que se oye va detrás de lo que se entrega: unos milisegundos con AAudio, 200 ms en USB exclusivo y más por Bluetooth. Eso lo
//! dice cada salida (`FlujoActivo::retraso_ms`), y se descuenta.

use std::collections::VecDeque;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::Relaxed};
use std::sync::Mutex;
use std::time::Instant;

/// Hasta aquí es «grave»: el bombo y el bajo
const CORTE_HZ: f64 = 100.0;
/// Cada cuánto se mide el nivel
const PASO_MS: u32 = 5;
/// Lo que tarda en bajar la envolvente: más que medio ciclo de 30 Hz, para que una nota sostenida no parezca varios golpes
const BAJADA_MS: f64 = 80.0;
/// Contra lo más fuerte de los últimos segundos: así da igual el volumen con que se grabó
const MEMORIA_MS: f64 = 3_000.0;
/// El nivel de antes del golpe, en pasos
const ANTES: usize = 12;
/// Cuánto se espera al punto más alto del golpe, en pasos
const HASTA_EL_PICO: u32 = 8;
/// Más seguido el motor del teléfono no se detiene entre uno y otro, y se siente un zumbido. En pasos
const DESCANSO: u32 = 24;
/// −50 dB: menos es silencio
const NIVEL_MINIMO: f64 = 0.003;
/// Lo grave tiene que ser una parte de lo que suena: si no, serían los restos de una voz o de una guitarra
const PARTE_GRAVE: f64 = 0.15;

/// Un golpe más atrasado que esto se tira: vibrar a destiempo es peor que no vibrar
const TARDE_MS: f64 = 50.0;
/// Entre una entrega y otra se supone que la música avanza; pasado esto, que se detuvo
const SIN_ENTREGAS_US: u64 = 100_000;
/// Lo más que se espera sin preguntar otra vez
const ESPERA_MS: f64 = 100.0;
const GOLPES_MAX: usize = 64;
const NO_SE_SABE: u64 = u64::MAX;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Golpe {
    /// Muestra del búfer donde empieza (izquierda y derecha cuentan aparte)
    pub en: u64,
    /// De 1 a 100
    pub fuerza: u8,
}

/// Pasabajos de segundo orden (RBJ)
#[derive(Clone, Copy, Default)]
struct Pasabajos { b0: f64, a1: f64, a2: f64, z1: f64, z2: f64 }

impl Pasabajos {
    fn nuevo(hz: f64, q: f64) -> Self {
        let w = std::f64::consts::TAU * CORTE_HZ / hz;
        let alfa = w.sin() / (2.0 * q);
        let a0 = 1.0 + alfa;
        Self { b0: (1.0 - w.cos()) / 2.0 / a0, a1: -2.0 * w.cos() / a0, a2: (1.0 - alfa) / a0, z1: 0.0, z2: 0.0 }
    }
    #[inline]
    fn pasar(&mut self, x: f64) -> f64 {
        let y = self.b0 * x + self.z1;
        self.z1 = 2.0 * self.b0 * x - self.a1 * y + self.z2;
        self.z2 = self.b0 * x - self.a2 * y;
        y
    }
}

/// Un golpe del que todavía no se sabe la fuerza
struct Subida { en: u64, desde: f64, pico: f64, pasos: u32 }

struct Detector {
    filtros: [Pasabajos; 2],
    muestras_por_paso: usize,
    /// La muestra que sigue: si llega otra, hubo un salto y se empieza de nuevo
    sigue: u64,
    empieza_paso: u64,
    en_paso: usize,
    pico_grave: f64,
    pico_todo: f64,
    grave: f64,
    todo: f64,
    referencia: f64,
    bajada: f64,
    olvido: f64,
    previos: VecDeque<f64>,
    subida: Option<Subida>,
    descanso: u32,
}

impl Detector {
    fn nuevo(hz: u32, en: u64) -> Self {
        let f = hz.max(8_000) as f64;
        let por_paso = |ms: f64| (-(PASO_MS as f64) / ms).exp();
        Self {
            // Los dos juntos, un Butterworth de cuarto orden
            filtros: [Pasabajos::nuevo(f, 0.541_196_1), Pasabajos::nuevo(f, 1.306_563)],
            muestras_por_paso: (f as usize * PASO_MS as usize / 1000) * 2,
            sigue: en, empieza_paso: en, en_paso: 0, pico_grave: 0.0, pico_todo: 0.0, grave: 0.0, todo: 0.0, referencia: 0.0,
            bajada: por_paso(BAJADA_MS), olvido: por_paso(MEMORIA_MS), previos: VecDeque::with_capacity(ANTES + 1), subida: None,
            // Si se empieza a media canción, lo que ya sonaba parecería un golpe
            descanso: if en == 0 { 0 } else { DESCANSO },
        }
    }

    fn mirar(&mut self, datos: &[f64], mut avisar: impl FnMut(Golpe)) {
        for par in datos.chunks_exact(2) {
            let x = (par[0] + par[1]) * 0.5;
            // Un NaN se quedaría para siempre en el filtro
            let x = if x.is_finite() { x } else { 0.0 };
            let y = self.filtros[0].pasar(x);
            let y = self.filtros[1].pasar(y);
            self.pico_grave = self.pico_grave.max(y.abs());
            self.pico_todo = self.pico_todo.max(x.abs());
            self.en_paso += 2;
            if self.en_paso >= self.muestras_por_paso {
                if let Some(g) = self.cerrar_paso() { avisar(g); }
            }
        }
        self.sigue += datos.len() as u64;
    }

    fn cerrar_paso(&mut self) -> Option<Golpe> {
        let en = self.empieza_paso;
        self.empieza_paso += self.en_paso as u64;
        self.grave = self.pico_grave.max(self.grave * self.bajada);
        self.todo = self.pico_todo.max(self.todo * self.bajada);
        (self.en_paso, self.pico_grave, self.pico_todo) = (0, 0.0, 0.0);
        self.referencia = self.grave.max(self.referencia * self.olvido);
        self.descanso = self.descanso.saturating_sub(1);
        let antes = if self.previos.len() < ANTES { 0.0 } else { self.previos.iter().copied().fold(f64::MAX, f64::min) };
        self.previos.push_back(self.grave);
        if self.previos.len() > ANTES { self.previos.pop_front(); }

        if let Some(s) = self.subida.as_mut() {
            s.pico = s.pico.max(self.grave);
            s.pasos += 1;
            if s.pasos < HASTA_EL_PICO { return None; }
            let s = self.subida.take()?;
            let fuerza = ((s.pico - s.desde) / self.referencia.max(NIVEL_MINIMO)).clamp(0.01, 1.0);
            return Some(Golpe { en: s.en, fuerza: (fuerza * 100.0).round() as u8 });
        }
        let sube = self.grave > antes * 1.4 && self.grave - antes > self.referencia * 0.2;
        if self.descanso == 0 && sube && self.grave > NIVEL_MINIMO && self.grave > self.todo * PARTE_GRAVE {
            self.subida = Some(Subida { en, desde: antes, pico: self.grave, pasos: 0 });
            self.descanso = DESCANSO;
        }
        None
    }
}

#[derive(Default)]
struct Interior { hz: u32, detector: Option<Detector>, golpes: VecDeque<Golpe> }

/// Lo que comparten la sesión (escribe), el callback (dice por dónde va) y la app (pregunta cuándo vibrar)
pub struct Vibracion {
    activa: AtomicBool,
    inicio: Instant,
    /// Muestras entregadas a la salida, y cuándo
    entregadas: AtomicU64,
    cuando_us: AtomicU64,
    /// Lo de antes ya no se va a oír: hubo una pausa, una búsqueda o un corte
    vale_desde: AtomicU64,
    retraso_us: AtomicU64,
    interior: Mutex<Interior>,
}

impl Vibracion {
    pub fn nueva() -> Self {
        Self {
            activa: AtomicBool::new(false), inicio: Instant::now(), entregadas: AtomicU64::new(0), cuando_us: AtomicU64::new(0),
            vale_desde: AtomicU64::new(0), retraso_us: AtomicU64::new(NO_SE_SABE), interior: Mutex::new(Interior::default()),
        }
    }

    pub fn activa(&self) -> bool { self.activa.load(Relaxed) }
    #[cfg(test)]
    pub fn en_espera(&self) -> Vec<Golpe> { self.interior().golpes.iter().copied().collect() }

    pub fn activar(&self, si: bool) {
        self.activa.store(si, Relaxed);
        if !si {
            let mut i = self.interior();
            i.detector = None;
            i.golpes.clear();
        }
    }

    fn interior(&self) -> std::sync::MutexGuard<'_, Interior> { self.interior.lock().unwrap_or_else(|p| p.into_inner()) }
    fn ahora_us(&self) -> u64 { self.inicio.elapsed().as_micros() as u64 }

    /// La sesión abrió una salida: el búfer es nuevo y cuenta desde cero. `retraso_ms`: el que se estima, hasta medirlo
    pub fn abrir(&self, hz: u32, retraso_ms: Option<f64>) {
        *self.interior() = Interior { hz, ..Interior::default() };
        self.entregadas.store(0, Relaxed);
        self.vale_desde.store(0, Relaxed);
        self.retraso_us.store(retraso_ms.map_or(NO_SE_SABE, a_us), Relaxed);
    }

    /// Lo que la sesión acaba de escribir en el búfer; empieza en la muestra `en`
    pub fn escrito(&self, datos: &[f64], en: u64) {
        if !self.activa() || datos.is_empty() { return; }
        let mut i = self.interior();
        let Interior { hz, detector, golpes } = &mut *i;
        let d = match detector {
            Some(d) if d.sigue == en => d,
            otro => otro.insert(Detector::nuevo(*hz, en)),
        };
        d.mirar(datos, |g| {
            if golpes.len() >= GOLPES_MAX { golpes.pop_front(); }
            golpes.push_back(g);
        });
    }

    /// Desde el callback: ya entregó hasta la muestra `hasta`. `salto`: lo de antes no se oye (pausa, búsqueda o corte).
    /// Seguro para tiempo real: solo atómicos
    #[inline]
    pub fn entregado(&self, hasta: u64, salto: bool) {
        if !self.activa() { return; }
        self.entregado_en(hasta, salto, self.ahora_us());
    }

    fn entregado_en(&self, hasta: u64, salto: bool, ahora: u64) {
        if salto { self.vale_desde.store(hasta, Relaxed); }
        self.entregadas.store(hasta, Relaxed);
        self.cuando_us.store(ahora, Relaxed);
    }

    /// Cuánto falta para oír lo último que se le dio a Android, medido ahora
    pub fn medir_retraso(&self, ms: f64) { self.medir_en(ms, self.ahora_us()); }

    fn medir_en(&self, ms: f64, ahora: u64) {
        if !ms.is_finite() || !(0.0..=3_000.0).contains(&ms) { return; }
        // Desde la entrega ya se oyó un poco: el retraso se cuenta desde ella
        let desde_la_entrega = ahora.saturating_sub(self.cuando_us.load(Relaxed)).min(SIN_ENTREGAS_US);
        let nuevo = a_us(ms) + desde_la_entrega;
        let viejo = self.retraso_us.load(Relaxed);
        // Cada medida baila unos milisegundos; un cambio grande (otro dispositivo) entra de una vez
        let queda = if viejo == NO_SE_SABE || viejo.abs_diff(nuevo) > 40_000 { nuevo } else { (viejo * 3 + nuevo) / 4 };
        self.retraso_us.store(queda, Relaxed);
    }

    /// Para la app. Más de 0 = vibra ya, con esa fuerza (1 a 100). 0 o menos = vuelve a preguntar en tantos ms, en negativo.
    /// `adelanto_ms`: lo que tarda en sentirse el motor del teléfono
    pub fn siguiente(&self, adelanto_ms: f64) -> i32 { self.siguiente_en(adelanto_ms, self.ahora_us()) }

    fn siguiente_en(&self, adelanto_ms: f64, ahora: u64) -> i32 {
        let nada = -(ESPERA_MS as i32);
        if !self.activa() { return nada; }
        let mut i = self.interior();
        if i.hz == 0 { return nada; }
        let por_ms = i.hz as f64 * 2.0 / 1_000.0;
        let retraso = match self.retraso_us.load(Relaxed) { NO_SE_SABE => 0, r => r } as f64 / 1_000.0;
        let desde_la_entrega = ahora.saturating_sub(self.cuando_us.load(Relaxed)).min(SIN_ENTREGAS_US) as f64 / 1_000.0;
        let entregadas = self.entregadas.load(Relaxed);
        let vale_desde = self.vale_desde.load(Relaxed);
        while let Some(g) = i.golpes.front().copied() {
            let falta = (g.en as f64 - entregadas as f64) / por_ms + retraso - desde_la_entrega - adelanto_ms;
            if g.en < vale_desde || falta < -TARDE_MS { i.golpes.pop_front(); continue; }
            if falta < 1.0 { i.golpes.pop_front(); return g.fuerza.max(1) as i32; }
            return -(falta.min(ESPERA_MS) as i32).max(1);
        }
        nada
    }
}

fn a_us(ms: f64) -> u64 { if ms.is_finite() { (ms.max(0.0) * 1_000.0) as u64 } else { 0 } }

#[cfg(test)]
#[path = "vibracion_pruebas.rs"]
mod pruebas;
