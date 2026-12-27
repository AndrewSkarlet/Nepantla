//! 0.39.0: los golpes graves de lo que suena, para que el teléfono vibre con ellos. Vibra la app (`Vibracion.kt`); aquí se dice
//! cuándo y con qué fuerza. Desde la 0.40.0 también puede seguir la voz o todo, y con más o menos detalle.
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
/// Donde está casi toda la voz. También caen aquí guitarras, teclados y la caja: es una aproximación, no la voz separada
const VOZ_HZ: (f64, f64) = (300.0, 3_000.0);
/// Butterworth de segundo orden
const Q: f64 = std::f64::consts::FRAC_1_SQRT_2;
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
/// −50 dB: menos es silencio
const NIVEL_MINIMO: f64 = 0.003;
/// Lo que se sigue tiene que ser una parte de lo que suena: si no, serían los restos de otra cosa
const PARTE_MINIMA: f64 = 0.15;

/// Un golpe más atrasado que esto se tira: vibrar a destiempo es peor que no vibrar
const TARDE_MS: f64 = 50.0;
/// Entre una entrega y otra se supone que la música avanza; pasado esto, que se detuvo
const SIN_ENTREGAS_US: u64 = 100_000;
/// Lo más que se espera sin preguntar otra vez
const ESPERA_MS: f64 = 100.0;
const GOLPES_MAX: usize = 64;
const NO_SE_SABE: u64 = u64::MAX;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub enum Fuente { #[default] Graves, Voz, General }

/// Lo que se elige en Ajustes. De fábrica, como en la 0.39.0
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Ajuste {
    pub fuente: Fuente,
    /// De 0 (solo lo más marcado) a 100 (casi todo)
    pub detalle: u8,
}

impl Default for Ajuste {
    fn default() -> Self { Self { fuente: Fuente::Graves, detalle: 50 } }
}

impl Ajuste {
    /// Los códigos de la app. Uno que no se conoce es el de fábrica
    pub fn de(fuente: i32, detalle: i32) -> Self {
        Self { fuente: match fuente { 1 => Fuente::Voz, 2 => Fuente::General, _ => Fuente::Graves }, detalle: detalle.clamp(0, 100) as u8 }
    }

    /// Entre el mínimo, lo de fábrica (50) y el máximo
    fn entre(self, minimo: f64, medio: f64, maximo: f64) -> f64 {
        let d = self.detalle as f64 / 50.0;
        if d <= 1.0 { minimo + (medio - minimo) * d } else { medio + (maximo - medio) * (d - 1.0) }
    }
    /// Cuánto tiene que subir, como parte de lo más fuerte de los últimos segundos
    fn subida(self) -> f64 { self.entre(0.6, 0.2, 0.06) }
    /// Cuántas veces más que antes. Menos de 1.25 y una nota sostenida de 30 Hz ya parecería varios golpes
    fn veces(self) -> f64 { self.entre(2.0, 1.4, 1.28) }
    /// Lo menos que hay entre un golpe y otro, en pasos. Más seguido el motor del teléfono no se detiene, y se siente un zumbido:
    /// el pulso más largo de la app es de 75 ms
    fn descanso(self) -> u32 { self.entre(60.0, 24.0, 16.0).round() as u32 }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Golpe {
    /// Muestra del búfer donde empieza (izquierda y derecha cuentan aparte)
    pub en: u64,
    /// De 1 a 100
    pub fuerza: u8,
}

/// Filtro de segundo orden (RBJ)
#[derive(Clone, Copy, Default)]
struct Filtro { b0: f64, b1: f64, a1: f64, a2: f64, z1: f64, z2: f64 }

impl Filtro {
    fn nuevo(hz: f64, corte: f64, q: f64, deja_lo_agudo: bool) -> Self {
        // A 8 kHz el corte de la voz todavía cabe
        let w = std::f64::consts::TAU * corte.min(hz * 0.45) / hz;
        let alfa = w.sin() / (2.0 * q);
        let a0 = 1.0 + alfa;
        let (b0, b1) = if deja_lo_agudo { ((1.0 + w.cos()) / 2.0, -(1.0 + w.cos())) } else { ((1.0 - w.cos()) / 2.0, 1.0 - w.cos()) };
        Self { b0: b0 / a0, b1: b1 / a0, a1: -2.0 * w.cos() / a0, a2: (1.0 - alfa) / a0, z1: 0.0, z2: 0.0 }
    }
    #[inline]
    fn pasar(&mut self, x: f64) -> f64 {
        let y = self.b0 * x + self.z1;
        self.z1 = self.b1 * x - self.a1 * y + self.z2;
        self.z2 = self.b0 * x - self.a2 * y;
        y
    }
}

/// Un golpe del que todavía no se sabe la fuerza
struct Subida { en: u64, desde: f64, pico: f64, pasos: u32 }

struct Detector {
    ajuste: Ajuste,
    /// Ninguno para «general»
    filtros: Option<[Filtro; 2]>,
    muestras_por_paso: usize,
    /// La muestra que sigue: si llega otra, hubo un salto y se empieza de nuevo
    sigue: u64,
    empieza_paso: u64,
    en_paso: usize,
    pico: f64,
    pico_todo: f64,
    nivel: f64,
    todo: f64,
    referencia: f64,
    bajada: f64,
    olvido: f64,
    previos: VecDeque<f64>,
    subida: Option<Subida>,
    descanso: u32,
}

impl Detector {
    fn nuevo(hz: u32, en: u64, ajuste: Ajuste) -> Self {
        let f = hz.max(8_000) as f64;
        let por_paso = |ms: f64| (-(PASO_MS as f64) / ms).exp();
        Self {
            ajuste,
            filtros: match ajuste.fuente {
                // Los dos juntos, un Butterworth de cuarto orden
                Fuente::Graves => Some([Filtro::nuevo(f, CORTE_HZ, 0.541_196_1, false), Filtro::nuevo(f, CORTE_HZ, 1.306_563, false)]),
                Fuente::Voz => Some([Filtro::nuevo(f, VOZ_HZ.0, Q, true), Filtro::nuevo(f, VOZ_HZ.1, Q, false)]),
                Fuente::General => None,
            },
            muestras_por_paso: (f as usize * PASO_MS as usize / 1000) * 2,
            sigue: en, empieza_paso: en, en_paso: 0, pico: 0.0, pico_todo: 0.0, nivel: 0.0, todo: 0.0, referencia: 0.0,
            bajada: por_paso(BAJADA_MS), olvido: por_paso(MEMORIA_MS), previos: VecDeque::with_capacity(ANTES + 1), subida: None,
            // Si se empieza a media canción, lo que ya sonaba parecería un golpe
            descanso: if en == 0 { 0 } else { ajuste.descanso() },
        }
    }

    fn mirar(&mut self, datos: &[f64], mut avisar: impl FnMut(Golpe)) {
        for par in datos.chunks_exact(2) {
            let x = (par[0] + par[1]) * 0.5;
            // Un NaN se quedaría para siempre en el filtro
            let x = if x.is_finite() { x } else { 0.0 };
            let y = match &mut self.filtros { Some([a, b]) => b.pasar(a.pasar(x)), None => x };
            self.pico = self.pico.max(y.abs());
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
        self.nivel = self.pico.max(self.nivel * self.bajada);
        self.todo = self.pico_todo.max(self.todo * self.bajada);
        (self.en_paso, self.pico, self.pico_todo) = (0, 0.0, 0.0);
        self.referencia = self.nivel.max(self.referencia * self.olvido);
        self.descanso = self.descanso.saturating_sub(1);
        let antes = if self.previos.len() < ANTES { 0.0 } else { self.previos.iter().copied().fold(f64::MAX, f64::min) };
        self.previos.push_back(self.nivel);
        if self.previos.len() > ANTES { self.previos.pop_front(); }

        if let Some(s) = self.subida.as_mut() {
            s.pico = s.pico.max(self.nivel);
            s.pasos += 1;
            if s.pasos < HASTA_EL_PICO { return None; }
            let s = self.subida.take()?;
            let fuerza = ((s.pico - s.desde) / self.referencia.max(NIVEL_MINIMO)).clamp(0.01, 1.0);
            return Some(Golpe { en: s.en, fuerza: (fuerza * 100.0).round() as u8 });
        }
        let sube = self.nivel > antes * self.ajuste.veces() && self.nivel - antes > self.referencia * self.ajuste.subida();
        if self.descanso == 0 && sube && self.nivel > NIVEL_MINIMO && self.nivel > self.todo * PARTE_MINIMA {
            self.subida = Some(Subida { en, desde: antes, pico: self.nivel, pasos: 0 });
            self.descanso = self.ajuste.descanso();
        }
        None
    }
}

#[derive(Default)]
struct Interior { hz: u32, ajuste: Ajuste, detector: Option<Detector>, golpes: VecDeque<Golpe> }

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

    /// Un ajuste nuevo vale para lo que se escriba desde ahora: se siente en 1 s o menos
    pub fn activar(&self, si: bool, ajuste: Ajuste) {
        self.activa.store(si, Relaxed);
        let mut i = self.interior();
        if !si || i.ajuste != ajuste { i.detector = None; }
        if !si { i.golpes.clear(); }
        i.ajuste = ajuste;
    }

    fn interior(&self) -> std::sync::MutexGuard<'_, Interior> { self.interior.lock().unwrap_or_else(|p| p.into_inner()) }
    fn ahora_us(&self) -> u64 { self.inicio.elapsed().as_micros() as u64 }

    /// La sesión abrió una salida: el búfer es nuevo y cuenta desde cero. `retraso_ms`: el que se estima, hasta medirlo
    pub fn abrir(&self, hz: u32, retraso_ms: Option<f64>) {
        let mut i = self.interior();
        *i = Interior { hz, ajuste: i.ajuste, ..Interior::default() };
        drop(i);
        self.entregadas.store(0, Relaxed);
        self.vale_desde.store(0, Relaxed);
        self.retraso_us.store(retraso_ms.map_or(NO_SE_SABE, a_us), Relaxed);
    }

    /// Lo que la sesión acaba de escribir en el búfer; empieza en la muestra `en`
    pub fn escrito(&self, datos: &[f64], en: u64) {
        if !self.activa() || datos.is_empty() { return; }
        let mut i = self.interior();
        let Interior { hz, ajuste, detector, golpes } = &mut *i;
        let d = match detector {
            Some(d) if d.sigue == en => d,
            otro => otro.insert(Detector::nuevo(*hz, en, *ajuste)),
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
