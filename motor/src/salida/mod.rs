//! Salida de audio: AAudio nativo (ndk-sys), que pide y CONSULTA la configuración aceptada. Desde la 0.34.6, también
//! AudioTrack, si se elige.
//!
//! Su callback de tiempo real usa `llenar()`: sin bloqueos, sin asignar memoria, sin
//! registrar, sin JNI. Solo atómicos y el búfer SPSC.

use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering::{Acquire, Relaxed, Release}};
use std::sync::Arc;

use serde::Serialize;

use crate::contratos::InfoHardware;
#[cfg(target_os = "android")]
use crate::contratos::{ErrorMotor, InfoSalida};
use crate::diagnostico::metricas::Metricas;
use bufer::Lector;
use ruido::Ruido;

pub mod bufer;
pub mod codigos;
#[cfg(any(target_os = "android", test))]
pub mod escritor;
pub mod plan;
pub mod ruido;
#[cfg(target_os = "android")]
pub mod aaudio_ffi;
#[cfg(target_os = "android")]
pub mod aaudio;
#[cfg(target_os = "android")]
pub mod audiotrack;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum Backend {
    #[serde(rename = "AAUDIO_NATIVO")] AAudio,
    /// 0.34.6: la salida clásica de Android, si se elige en Ajustes
    #[serde(rename = "AUDIOTRACK")] AudioTrack,
    /// 0.37.1: directo al DAC (usb/exclusivo.rs)
    #[serde(rename = "USB_EXCLUSIVO")] Usb,
}

impl Backend {
    pub fn nombre(self) -> &'static str {
        match self {
            Self::AAudio => "AAudio nativo",
            Self::AudioTrack => "AudioTrack",
            Self::Usb => "USB exclusivo",
        }
    }

    /// Quién dijo que se quedó sin audio, y cómo se llama ese contador
    pub fn contador(self) -> (&'static str, &'static str) {
        match self {
            Self::AAudio => ("AAudio", "AAudioStream_getXRunCount"),
            Self::AudioTrack => ("AudioTrack", "AudioTrack.getUnderrunCount"),
            Self::Usb => ("El USB", "envíos de Nepantla al DAC"),
        }
    }
}

/// Estado que comparten la sesión y el callback (solo atómicos)
pub struct Compartido {
    /// false si la sesión terminó mal (error o atorada): su salida no se reutiliza
    pub reutilizable: AtomicBool,
    pub pausa: AtomicBool,
    /// false mientras se llena el búfer al inicio: se entrega silencio sin contar faltantes
    pub listo: AtomicBool,
    /// true cuando ya no llegará más audio: lo que falte es fin, no subdesbordamiento
    pub sin_mas_audio: AtomicBool,
    pub metricas: Arc<Metricas>,
    /// Último error reportado por el backend (código numérico; 0 = ninguno)
    pub error_backend: AtomicU64,
    /// La sesión pidió tirar lo que hay en el búfer (búsqueda). El callback lo baja a false.
    pub descartar: AtomicBool,
    /// Posición de reproducción en frames de salida (la ajusta una búsqueda)
    pub posicion_frames: AtomicU64,
    /// Largo de los fundidos de una búsqueda en frames de salida (lo fija la sesión al abrir)
    pub fundido_frames: AtomicU32,
    /// Al tirar el búfer, por dónde va lo que se apaga y cuánto es, en frames (0 = sin empezar). Solo los toca el callback
    descarte_hechos: AtomicU32,
    descarte_total: AtomicU32,
    /// Frames que faltan del fundido de entrada tras una búsqueda (solo lo baja el callback)
    pub rampa_entrada: AtomicU32,
    /// 0.42.0: fundido al pausar y al reanudar, en frames de salida (0 = de golpe). Lo fija la sesión
    pub fundido_pausa_frames: AtomicU32,
    /// Pausar sin fundido: se desconectaron los audífonos, y lo que siga saldría por la bocina
    pub pausa_de_golpe: AtomicBool,
    /// Pausar con un fundido de `PAUSA_BREVE_MS` como mucho: entra una llamada u otra app, y el de «Largo» seguiría sonando encima
    pub pausa_breve: AtomicBool,
    /// Lo más que dura el fundido con `pausa_breve`, en frames de salida. Lo fija la sesión junto con el otro
    pub breve_frames: AtomicU32,
    /// Cuánto del fundido va apagado: 0 = a su volumen, todo = callado. Solo lo toca el callback
    pausa_apagado: AtomicU32,
    /// Lo último que entregó el callback fue música (y no silencio): solo entonces hay algo que apagar poco a poco
    sonaba: AtomicBool,
    /// 0.23.0: la sesión rehízo lo que faltaba por sonar desde la posición `corte_en` (un crossfade
    /// que empieza ya): al llegar ahí el callback se salta los `corte_frames` de la versión vieja y
    /// sigue con la nueva, que va detrás en el mismo búfer. 0 = nada pendiente. Lo pone la sesión
    /// (corte_en primero) y lo baja el callback.
    pub corte_en: AtomicU64,
    pub corte_frames: AtomicU64,
    /// 0.39.0: los golpes graves, para vibrar con ellos
    pub vibracion: crate::vibracion::Vibracion,
    /// 0.41.0: lo que dibujan los visualizadores
    pub visual: crate::visual::Visual,
}

impl Compartido {
    /// La salida ya no sirve y la app tiene que abrir otra: se desconectó (1), AAudio dio otro error (2;
    /// Android 11 dice «tiempo agotado» al conectar audífonos) o el callback falló (3). Tras cualquiera
    /// de los tres AAudio ya no pide audio, o solo recibe silencio
    pub fn salida_perdida(&self) -> bool { self.error_backend.load(Relaxed) != 0 }

    /// Por dónde va lo entregado, para lo que acompaña a la música. Apagado, solo mira dos banderas
    #[inline]
    fn entregado(&self, hasta: u64, salto: bool) {
        self.vibracion.entregado(hasta, salto);
        self.visual.entregado(hasta, salto);
    }

    pub fn nuevo(metricas: Arc<Metricas>) -> Self {
        Self {
            reutilizable: AtomicBool::new(true),
            pausa: AtomicBool::new(false),
            listo: AtomicBool::new(false),
            sin_mas_audio: AtomicBool::new(false),
            metricas,
            error_backend: AtomicU64::new(0),
            descartar: AtomicBool::new(false),
            posicion_frames: AtomicU64::new(0),
            fundido_frames: AtomicU32::new(0),
            descarte_hechos: AtomicU32::new(0),
            descarte_total: AtomicU32::new(0),
            rampa_entrada: AtomicU32::new(0),
            fundido_pausa_frames: AtomicU32::new(0),
            pausa_de_golpe: AtomicBool::new(false),
            pausa_breve: AtomicBool::new(false),
            breve_frames: AtomicU32::new(0),
            pausa_apagado: AtomicU32::new(0),
            sonaba: AtomicBool::new(false),
            corte_en: AtomicU64::new(0),
            corte_frames: AtomicU64::new(0),
            vibracion: crate::vibracion::Vibracion::nueva(),
            visual: crate::visual::Visual::nuevo(),
        }
    }
}

/// Tipo de muestra que pide la salida. El búfer del motor lleva f64 (salida/bufer.rs): esta es la única
/// conversión de toda la cadena.
pub trait MuestraSalida: Copy {
    const SILENCIO: Self;
    /// Redondea al más cercano; satura en los extremos
    fn desde_f64(v: f64) -> Self;
    /// Igual, con dither si este formato lo necesita
    #[inline]
    fn con_dither(v: f64, _canal: usize, _ruido: &mut Ruido) -> Self { Self::desde_f64(v) }
}

impl MuestraSalida for i32 {
    const SILENCIO: Self = 0;
    #[inline]
    fn desde_f64(v: f64) -> Self { crate::contratos::a_i32(v) }
}

impl MuestraSalida for i16 {
    const SILENCIO: Self = 0;
    // `as` satura (y un NaN es 0)
    #[inline]
    fn desde_f64(v: f64) -> Self { (v * 32_768.0).round() as i16 }
    #[inline]
    fn con_dither(v: f64, canal: usize, ruido: &mut Ruido) -> Self { ruido.moldear(v * 32_768.0, canal) as i16 }
}

/// 0.24.0: entero de 24 bits en 3 bytes seguidos, el menos significativo primero (así lo pide AAudio en
/// PCM_I24_PACKED). Lo que ya es de 24 pasa exacto.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(transparent)]
pub struct I24Empacado(pub [u8; 3]);

impl I24Empacado {
    /// Su valor, de −8 388 608 a 8 388 607
    #[cfg(test)]
    pub fn valor(self) -> i32 {
        let [a, b, c] = self.0;
        i32::from_le_bytes([0, a, b, c]) >> 8
    }
}

impl I24Empacado {
    /// `x` en pasos de 24 bits, ya redondeado
    #[inline]
    fn de(x: f64) -> Self {
        let [a, b, c, _] = (x.clamp(-8_388_608.0, 8_388_607.0) as i32).to_le_bytes();
        Self([a, b, c])
    }
}

impl MuestraSalida for I24Empacado {
    const SILENCIO: Self = Self([0; 3]);
    #[inline]
    fn desde_f64(v: f64) -> Self { Self::de((v * 8_388_608.0).round()) }
    #[inline]
    fn con_dither(v: f64, _canal: usize, ruido: &mut Ruido) -> Self { Self::de(ruido.redondear(v * 8_388_608.0)) }
}

/// Salida AAudio PCM_FLOAT. No se recorta: el float admite pasar de escala completa y Android decide.
/// Mismo diseño en memoria que f32: el callback recibe el puntero de AAudio como `[F32Crudo]`.
#[derive(Clone, Copy, Debug, PartialEq)]
#[repr(transparent)]
pub struct F32Crudo(pub f32);

impl MuestraSalida for F32Crudo {
    const SILENCIO: Self = F32Crudo(0.0);
    #[inline]
    fn desde_f64(v: f64) -> Self { F32Crudo(v as f32) }
}

/// Llena el búfer que entrega AAudio (`n` muestras en `formato`) desde el de la sesión; sin fuente
/// (estacionado, o la sesión la está cambiando), silencio. Seguro para tiempo real.
///
/// # Safety
/// `audio` debe apuntar a `n` muestras escribibles de `formato`, alineadas para su tipo.
#[cfg_attr(not(any(target_os = "android", test)), allow(dead_code))]
pub(crate) unsafe fn llenar_crudo(audio: *mut u8, n: usize, formato: i32, fuente: Option<(&mut Lector, &Compartido)>) {
    // SAFETY: lo garantiza quien llama
    unsafe fn como<T: MuestraSalida>(audio: *mut u8, n: usize, fuente: Option<(&mut Lector, &Compartido)>) {
        let destino = std::slice::from_raw_parts_mut(audio as *mut T, n);
        match fuente {
            Some((consumidor, compartido)) => llenar(destino, consumidor, compartido),
            None => destino.fill(T::SILENCIO),
        }
    }
    match formato {
        codigos::FORMATO_I16 => como::<i16>(audio, n, fuente),
        codigos::FORMATO_I24 => como::<I24Empacado>(audio, n, fuente),
        codigos::FORMATO_FLOTANTE => como::<F32Crudo>(audio, n, fuente),
        _ => como::<i32>(audio, n, fuente),
    }
}

impl Compartido {
    /// En pausa, y ya se acabó su fundido: lo que salga es silencio hasta reanudar. Si se estaba tirando el búfer, falta que termine
    pub(crate) fn callado_por_pausa(&self, exacta: bool) -> bool {
        self.pausa.load(Relaxed) && self.descarte_total.load(Relaxed) == 0 && (exacta || self.pausa_apagado.load(Relaxed) >= self.fundido_pausa_frames.load(Relaxed))
    }
}

/// De 1 a 0, sin esquinas al empezar ni al acabar
#[inline]
fn apagar(van: usize, total: usize) -> f64 { let x = 1.0 - van as f64 / total.max(1) as f64; x * x * (3.0 - 2.0 * x) }

/// Corazón del callback (estéreo entrelazado). Seguro para tiempo real.
/// `destino.len() / 2` es el tamaño REAL de esta llamada (puede variar).
pub fn llenar<T: MuestraSalida>(destino: &mut [T], consumidor: &mut Lector, c: &Compartido) {
    let m = &c.metricas;
    let solicitados = (destino.len() / 2) as u64;
    let pausa = c.pausa.load(Relaxed);
    // BitPerfect: ningún fundido. Donde hace falta cortar, se corta en lo más callado
    let exacta = consumidor.exacta();
    // El fundido de la pausa: `apagado` va de 0 a `largo` al pausar, y de vuelta al reanudar. Mientras baja se sigue sonando
    let largo = if exacta { 0 } else { c.fundido_pausa_frames.load(Relaxed) };
    let apagado = if pausa && (!c.sonaba.load(Relaxed) || c.pausa_de_golpe.load(Relaxed)) { largo } else { c.pausa_apagado.load(Relaxed).min(largo) };
    c.pausa_apagado.store(apagado, Relaxed);
    // Cuánto del fundido se avanza con cada frame. Con prisa va a saltos, y así un cambio de idea a medio camino sigue desde el mismo volumen
    let paso = if pausa && c.pausa_breve.load(Relaxed) { c.fundido_pausa_frames.load(Relaxed).div_ceil(c.breve_frames.load(Relaxed).max(1)).max(1) } else { 1 };
    let callado = pausa && apagado == largo;
    let de_pausa = |i: usize| {
        let i = i as u32 + 1;
        let a = if pausa { apagado.saturating_add(i.saturating_mul(paso)).min(largo) } else { apagado.saturating_sub(i) };
        if a == 0 { 1.0 } else { let x = (largo - a) as f64 / largo as f64; x * x * (3.0 - 2.0 * x) }
    };
    if c.descartar.load(Relaxed) {
        // Búsqueda (bloque 7, punto 1): si estaba sonando, lo que quedaba se apaga con un
        // fundido corto (sin chasquido); el resto del búfer ya no corresponde a la nueva
        // posición y se tira. Después, silencio hasta que la sesión vuelva a llenarlo.
        let mut fundidos = 0;
        if !callado && c.listo.load(Relaxed) {
            let hay = consumidor.occupied_len() / 2;
            let (hechos, mut total) = (c.descarte_hechos.load(Relaxed) as usize, c.descarte_total.load(Relaxed) as usize);
            if total == 0 {
                total = (c.fundido_frames.load(Relaxed) as usize).min(hay);
                if exacta && total > 0 { total = consumidor.mas_callado(total) + 1; }
            }
            let n = total.saturating_sub(hechos).min(hay).min(destino.len() / 2);
            fundidos = consumidor.entregar(&mut destino[..n * 2], |i| if exacta { 1.0 } else { apagar(hechos + i + 1, total) * de_pausa(i) }) / 2;
            // El de la pausa también avanza: si no, el siguiente callback lo empezaría otra vez, y el volumen subiría de golpe
            c.pausa_apagado.store(if pausa { apagado.saturating_add((n as u32).saturating_mul(paso)).min(largo) } else { apagado.saturating_sub(n as u32) }, Relaxed);
            // No cabe en este callback: sigue en el que viene. Antes se apretaba en uno solo, y en USB son 5 ms
            if n > 0 && hechos + n < total {
                c.descarte_hechos.store((hechos + n) as u32, Relaxed);
                c.descarte_total.store(total as u32, Relaxed);
                destino[fundidos * 2..].fill(T::SILENCIO);
                m.registrar_callback(solicitados, fundidos as u64);
                c.posicion_frames.fetch_add(fundidos as u64, Relaxed);
                c.entregado(consumidor.leidas(), false);
                return;
            }
        }
        c.descarte_hechos.store(0, Relaxed);
        c.descarte_total.store(0, Relaxed);
        destino[fundidos * 2..].fill(T::SILENCIO);
        let tirados = consumidor.saltar(consumidor.occupied_len() & !1);
        // Lo que se iba a saltar ya lo contó la sesión (frames_rehechos)
        let corte = c.corte_frames.swap(0, Relaxed);
        m.frames_descartados_busqueda.fetch_add(((tirados / 2) as u64).saturating_sub(corte), Relaxed);
        c.rampa_entrada.store(0, Relaxed);
        c.sonaba.store(false, Relaxed);
        // Hasta que la sesión vuelva a llenar el búfer: silencio que no cuenta como corte
        c.listo.store(false, Relaxed);
        m.registrar_callback(solicitados, fundidos as u64);
        c.posicion_frames.fetch_add(fundidos as u64, Relaxed);
        c.entregado(consumidor.leidas(), true);
        // Lo último: quien espera a que se tire el búfer ya ve la posición con el fundido contado
        c.descartar.store(false, Release);
        return;
    }
    if callado || !c.listo.load(Relaxed) {
        // En pausa o llenando: silencio, sin consumir y sin avanzar la posición
        destino.fill(T::SILENCIO);
        c.sonaba.store(false, Relaxed);
        m.registrar_callback(solicitados, 0);
        c.entregado(consumidor.leidas(), true);
        return;
    }
    // El fundido de la pausa se acaba a la mitad de este callback: de ahí en adelante, silencio sin gastar música
    let (destino, callar) = destino.split_at_mut(if pausa { destino.len().min((largo - apagado).div_ceil(paso) as usize * 2) } else { destino.len() });
    callar.fill(T::SILENCIO);
    let oidos = (destino.len() / 2) as u32;
    c.pausa_apagado.store(if pausa { apagado.saturating_add(oidos.saturating_mul(paso)).min(largo) } else { apagado.saturating_sub(oidos) }, Relaxed);
    // Fundido de entrada tras una búsqueda: los primeros frames de este callback
    let mut rampa = c.rampa_entrada.load(Relaxed) as usize;
    if exacta && rampa > 0 {
        // Lo que se salta cuenta como oído: la posición sigue siendo la del archivo
        let saltados = consumidor.mas_callado(rampa);
        consumidor.saltar(saltados * 2);
        c.posicion_frames.fetch_add(saltados as u64, Relaxed);
        m.frames_descartados_busqueda.fetch_add(saltados as u64, Relaxed);
        c.entregado(consumidor.leidas(), true);
        c.rampa_entrada.store(0, Relaxed);
        rampa = 0;
    }
    let total = (c.fundido_frames.load(Relaxed) as usize).max(rampa);
    let entrada = |i: usize| de_pausa(i) * if i < rampa { (total - rampa + i + 1) as f64 / total as f64 } else { 1.0 };
    // 0.23.0: hasta el corte suena lo que había; ahí se salta lo que se rehízo, si la versión nueva ya
    // llegó. Si no, sigue la vieja: más tarde se salta lo mismo (lo viejo que quede más lo nuevo que
    // ya sonó en su versión vieja), así que la posición siempre cuadra
    let mut antes = 0;
    let corte = c.corte_frames.load(Acquire) as usize;
    if corte > 0 {
        let faltan = c.corte_en.load(Relaxed).saturating_sub(c.posicion_frames.load(Relaxed)) as usize;
        let pedidos = destino.len() / 2;
        // Con ~40 ms de lo nuevo detrás: si no, el cambio dejaría el búfer casi vacío. Al final, con lo que
        // haya: no va a llegar más
        let detras = if c.sin_mas_audio.load(Relaxed) { faltan } else { pedidos.max(c.fundido_frames.load(Relaxed) as usize * 5) };
        if faltan <= pedidos && consumidor.occupied_len() / 2 >= corte + detras {
            m.corte_tarde_max.fetch_max(c.posicion_frames.load(Relaxed).saturating_sub(c.corte_en.load(Relaxed)), Relaxed);
            // Tarde: la versión nueva ya no va por donde iba la vieja, así que se pasa de una a otra con el
            // fundido corto de una búsqueda (0.24.0)
            let cruzar = if faltan > 0 || c.posicion_frames.load(Relaxed) == c.corte_en.load(Relaxed) { 0 } else {
                (c.fundido_frames.load(Relaxed) as usize).min(pedidos).min(corte).min(consumidor.occupied_len() / 2 - corte)
            };
            antes = consumidor.entregar(&mut destino[..faltan * 2], entrada);
            consumidor.cruzar(&mut destino[antes..antes + cruzar * 2], corte * 2, |i| entrada(faltan + i));
            antes += cruzar * 2;
            c.corte_frames.store(0, Release);
            c.entregado(consumidor.leidas(), true);
        }
    }
    // Solo frames completos (nunca dejar un canal a medias)
    let disponibles = consumidor.occupied_len() & !1;
    let a_leer = disponibles.min((destino.len() - antes) & !1);
    let leidos = antes + consumidor.entregar(&mut destino[antes..antes + a_leer], |i| entrada(antes / 2 + i));
    if rampa > 0 {
        c.rampa_entrada.store((rampa - rampa.min(leidos / 2)) as u32, Relaxed);
    }
    if leidos < destino.len() {
        destino[leidos..].fill(T::SILENCIO);
        if !c.sin_mas_audio.load(Relaxed) {
            m.subdesbordamientos_motor.fetch_add(1, Relaxed);
        }
    }
    c.sonaba.store(leidos > 0, Relaxed);
    m.registrar_callback(solicitados, (leidos / 2) as u64);
    c.posicion_frames.fetch_add((leidos / 2) as u64, Relaxed);
    c.entregado(consumidor.leidas(), false);
}

/// Lo último que suena al parar a media canción, para que no se corte de golpe. Si va exacta no se cambia ni una muestra: sigue hasta lo más callado que haya cerca, y
/// ahí calla. Si no, se apaga en ese rato
pub(crate) struct Despedida { hechos: usize, total: usize, exacta: bool }

impl Despedida {
    /// `suena`: false = no estaba saliendo música
    pub(crate) fn nueva(lector: &Lector, c: &Compartido, suena: bool, frames: usize) -> Self {
        let suena = suena && c.sonaba.load(Relaxed) && c.listo.load(Relaxed) && !c.pausa.load(Relaxed) && !c.descartar.load(Relaxed);
        let (frames, exacta) = (if suena { frames.min(lector.occupied_len() / 2) } else { 0 }, lector.exacta());
        Self { hechos: 0, total: if exacta && frames > 0 { lector.mas_callado(frames) + 1 } else { frames }, exacta }
    }

    /// # Safety
    /// Como `llenar_crudo`
    pub(crate) unsafe fn llenar_crudo(&mut self, audio: *mut u8, n: usize, formato: i32, lector: &mut Lector) {
        // SAFETY: lo garantiza quien llama
        match formato {
            codigos::FORMATO_I16 => self.llenar(std::slice::from_raw_parts_mut(audio as *mut i16, n), lector),
            codigos::FORMATO_I24 => self.llenar(std::slice::from_raw_parts_mut(audio as *mut I24Empacado, n), lector),
            codigos::FORMATO_FLOTANTE => self.llenar(std::slice::from_raw_parts_mut(audio as *mut F32Crudo, n), lector),
            _ => self.llenar(std::slice::from_raw_parts_mut(audio as *mut i32, n), lector),
        }
    }

    fn llenar<T: MuestraSalida>(&mut self, destino: &mut [T], lector: &mut Lector) {
        let n = (self.total - self.hechos).min(destino.len() / 2);
        let (hechos, total, exacta) = (self.hechos, self.total, self.exacta);
        let leidas = lector.entregar(&mut destino[..n * 2], |i| if exacta { 1.0 } else { apagar(hechos + i + 1, total) });
        destino[leidas..].fill(T::SILENCIO);
        self.hechos += n;
    }
}

/// Petición de salida
#[derive(Clone, Copy, Debug)]
pub struct Peticion {
    pub frecuencia: u32,
    pub canales: u16,
    /// Solo AAudio: AAUDIO_PERFORMANCE_MODE_* (lo decide el plan de salida)
    pub rendimiento: i32,
    /// Solo AAudio: AAUDIO_FORMAT_PCM_I32, I24_PACKED (0.24.0), I16 (mezclador de 16 bits) o FLOAT
    pub formato: i32,
    /// Id de Android del dispositivo al que debe ir (del plan); None = no se sabe
    pub dispositivo: Option<i32>,
    /// 0.34.6: por cuál de las dos salidas
    pub backend: Backend,
}

/// Lo que debe coincidir para reutilizar un flujo abierto (corrección 2 de 0.12.0):
/// frecuencia, formato y dispositivo (más canales y rendimiento, que también
/// cambian la salida de Android). El dispositivo cuenta por generación: cada cambio de
/// dispositivo (la app vuelve a detectar y sondea) descarta el flujo estacionado.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub struct ClaveFlujo {
    pub frecuencia: u32,
    pub canales: u16,
    pub formato: i32,
    pub rendimiento: i32,
    /// Dispositivo de Android al que debe ir (del plan). Sin saberlo no se reutiliza.
    pub dispositivo: Option<i32>,
}

impl ClaveFlujo {
    pub fn de(p: &Peticion) -> Self {
        Self { frecuencia: p.frecuencia, canales: p.canales, formato: p.formato, rendimiento: p.rendimiento, dispositivo: p.dispositivo }
    }

    /// ¿Un flujo abierto con `self`, cuyo dispositivo real es `real`, sirve para `pedida`?
    /// Misma frecuencia, canales, formato y rendimiento, y el dispositivo que pide el plan es el del flujo. Un flujo directo de
    /// audífonos nunca sirve para el altavoz.
    pub fn sirve_para(&self, pedida: &ClaveFlujo, real: Option<i32>) -> bool {
        self.frecuencia == pedida.frecuencia && self.canales == pedida.canales && self.formato == pedida.formato
            && self.rendimiento == pedida.rendimiento
            && pedida.dispositivo.is_some() && pedida.dispositivo == self.dispositivo && pedida.dispositivo == real
    }
}

/// Cuánto espera un flujo estacionado a la siguiente sesión antes de cerrarse
pub const ESPERA_ESTACIONADO_MS: u64 = 2_500;

/// Antes de esperar la liberación de Android: si hay un flujo estacionado que no sirve
/// para `clave`, se cierra ya (así la espera cuenta desde su cierre). Sin efecto fuera de Android.
pub fn preparar_apertura(clave: &ClaveFlujo) {
    #[cfg(target_os = "android")]
    aaudio::descartar_estacionado_si(|c| c != clave);
    #[cfg(not(target_os = "android"))]
    let _ = clave;
}

/// `error_backend` cuando el callback de tiempo real tronó (0.19.0; 1 = desconectado, 2 = otro
/// error de AAudio)
pub const ERROR_BACKEND_PANICO: u64 = 3;

/// Corre el cuerpo del callback de tiempo real atrapando un pánico: uno que cruce el
/// `extern "C"` de AAudio aborta el proceso. Si hay pánico, los `bytes` de `audio` quedan en
/// silencio (todo ceros: 0 en entero y +0,0 en float) y devuelve true para que se marque el fallo.
///
/// # Safety
/// `audio` debe apuntar a `bytes` bytes escribibles.
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
pub(crate) unsafe fn callback_protegido(audio: *mut u8, bytes: usize, cuerpo: impl FnOnce()) -> bool {
    match std::panic::catch_unwind(std::panic::AssertUnwindSafe(cuerpo)) {
        Ok(()) => false,
        Err(_) => {
            std::ptr::write_bytes(audio, 0, bytes);
            true
        }
    }
}

/// Tamaño del búfer de AAudio antes y después de agrandarlo (frames)
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct BuferAgrandado {
    pub antes: i32,
    pub ahora: i32,
}

/// Una ráfaga más, sin pasar de la capacidad, como recomienda la guía de AAudio cuando hay cortes.
/// None si ya está al tope o AAudio no dio los datos
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
pub(crate) fn bufer_agrandado(actual: i32, rafaga: i32, capacidad: i32) -> Option<i32> {
    if actual <= 0 || rafaga <= 0 || actual >= capacidad {
        return None;
    }
    Some(actual.saturating_add(rafaga).min(capacidad))
}

/// Cuánto se guarda la memoria de un flujo cerrado antes de liberarla
pub const GUARDAR_RETIRADOS: std::time::Duration = std::time::Duration::from_secs(5);

/// Entre parar y cerrar un flujo (lo mismo que espera Oboe). La usan el reproductor y la consola
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
pub const ESPERA_ANTES_DE_CERRAR: std::time::Duration = std::time::Duration::from_millis(10);

/// Lo que un callback atrasado de Android todavía podría leer. Se libera cuando se retira otra cosa y ya
/// pasó GUARDAR_RETIRADOS
pub struct Retirados<T>(std::sync::Mutex<Vec<(std::time::Instant, T)>>);

#[cfg_attr(not(target_os = "android"), allow(dead_code))]
impl<T> Retirados<T> {
    pub const fn nuevo() -> Self { Self(std::sync::Mutex::new(Vec::new())) }

    pub fn retirar(&self, x: T, ahora: std::time::Instant) {
        let mut lista = self.0.lock().unwrap_or_else(|p| p.into_inner());
        lista.retain(|(desde, _)| ahora.saturating_duration_since(*desde) < GUARDAR_RETIRADOS);
        lista.push((ahora, x));
    }
}

/// Un corte del USB exclusivo: cuánto tardó el audio, y lo que Linux dice del hilo que lo manda. None = no se pudo leer
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Corte {
    pub espera_ms: u32,
    /// Para cuánto había audio en camino
    pub tenia_ms: u32,
    /// Lo que esperó un procesador libre
    pub sin_turno_ms: Option<u32>,
    /// Veces que hubo que traer su memoria del almacenamiento
    pub lecturas_de_memoria: Option<u32>,
}

/// Flujo abierto y sonando. Se cierra al soltarlo (Drop).
pub trait FlujoActivo {
    /// Subdesbordamientos que reporta el sistema (AAudio). None si no se puede consultar.
    fn subdesbordamientos_backend(&self) -> Option<i32>;
    /// El último corte, si se midió. Solo en USB exclusivo
    fn ultimo_corte(&self) -> Option<Corte> { None }
    /// Cuánto falta para oír lo último que se entregó. None si la salida no lo dice
    fn retraso_ms(&self) -> Option<f64> { None }
    /// Hubo cortes del lado de Android: agranda el búfer de AAudio una ráfaga. None si ya no cabe más
    /// o no se puede. Lo llama solo el hilo de la sesión.
    fn agrandar_bufer(&self) -> Option<BuferAgrandado> { None }
    /// Pausa larga: detiene la salida de Android (deja de pedir audio) sin cerrarla.
    /// Lo que hay en el búfer se conserva. Lo llama solo el hilo de la sesión.
    fn pausar_salida(&self) -> Result<(), String> { Ok(()) }
    /// Vuelve a arrancar una salida pausada con `pausar_salida`
    fn reanudar_salida(&self) -> Result<(), String> { Ok(()) }
}

#[cfg(target_os = "android")]
pub fn abrir(
    peticion: Peticion,
    consumidor: Lector,
    compartido: Arc<Compartido>,
) -> Result<(Box<dyn FlujoActivo>, InfoSalida), ErrorMotor> {
    // En USB exclusivo, el DAC o nada: nunca pasa a la bocina
    if let Some(e) = crate::usb::exclusivo::activo() { return crate::usb::exclusivo::abrir(e, peticion, consumidor, compartido); }
    match peticion.backend {
        // Con el plan de un DAC que ya se soltó no debería llegarse aquí. Si pasa, se abre como siempre
        Backend::AAudio | Backend::Usb => aaudio::abrir(peticion, consumidor, compartido),
        Backend::AudioTrack => audiotrack::abrir(peticion, consumidor, compartido),
    }
}

/// Último sondeo del mezclador (0.12.0): se sondea al cambiar de dispositivo (la app lo
/// pide al detectar) y no en cada canción. Cada sondeo abre un flujo que nunca arranca.
static MEZCLADOR_EN_CACHE: std::sync::Mutex<Option<Sondeo>> = std::sync::Mutex::new(None);

/// 0.25.0: lo que devuelven AAudioStream_getHardware*, tal cual. None = este Android no la tiene.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct Hardware {
    pub frecuencia: Option<i32>,
    pub formato: Option<i32>,
    pub canales: Option<i32>,
}

impl Hardware {
    /// `leer` llama a la función de AAudio con ese nombre, si existe
    pub fn leer(leer: impl Fn(&std::ffi::CStr) -> Option<i32>) -> Self {
        Self {
            frecuencia: leer(c"AAudioStream_getHardwareSampleRate"),
            formato: leer(c"AAudioStream_getHardwareFormat"),
            canales: leer(c"AAudioStream_getHardwareChannelCount"),
        }
    }

    /// Para mostrar: 0 o un error de AAudio no son un dato
    pub fn info(&self) -> InfoHardware {
        let positivo = |v: Option<i32>| v.and_then(|v| u32::try_from(v).ok()).filter(|v| *v > 0);
        InfoHardware {
            frecuencia: positivo(self.frecuencia),
            formato: self.formato.and_then(codigos::texto_formato_hardware),
            canales: positivo(self.canales),
        }
    }
}

/// Resultado de un sondeo: frecuencia y con qué quedó el flujo
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Sondeo {
    pub frecuencia: u32,
    pub uso: Option<i32>,
    pub contenido: Option<i32>,
    /// Baja latencia, como lo que suena; NINGUNO si Android la rechazó
    pub rendimiento: i32,
    pub dispositivo_id: i32,
    pub hardware: Hardware,
}

impl Sondeo {
    /// Para la bitácora (confirma que el sondeo también fue MEDIA / MÚSICA) y el diagnóstico
    pub fn a_json(&self) -> serde_json::Value {
        serde_json::json!({
            "frecuencia": self.frecuencia,
            "uso": self.uso.map(codigos::texto_uso),
            "contenido": self.contenido.map(codigos::texto_contenido),
            "modo_rendimiento": codigos::texto_rendimiento(self.rendimiento),
            "dispositivo_id": self.dispositivo_id,
            "hardware": self.hardware.info(),
        })
    }
}

pub fn guardar_sondeo(s: Option<Sondeo>) {
    if let Ok(mut g) = MEZCLADOR_EN_CACHE.lock() {
        *g = s;
    }
}

pub fn sondeo_en_cache() -> Option<Sondeo> {
    MEZCLADOR_EN_CACHE.lock().ok().and_then(|g| *g)
}

/// Frecuencia nativa del mezclador de Android: abre un flujo de sondeo (sin frecuencia
/// pedida, MEDIA / MÚSICA) y guarda el resultado. Solo al detectar (cambio de dispositivo).
#[cfg(target_os = "android")]
pub fn sondear_mezclador() -> Option<Sondeo> {
    // Se sondea al cambiar de dispositivo: un flujo estacionado ya no es del dispositivo actual
    aaudio::descartar_estacionado_si(|_| true);
    let s = aaudio::sondear_mezclador();
    guardar_sondeo(s);
    s
}

/// 0.34.6: frecuencia del mezclador normal, por donde sale AudioTrack. En algunas marcas no es la del de baja latencia, que
/// es la que trae el plan. None = no se sabe
pub fn mezclador_normal() -> Option<u32> {
    #[cfg(target_os = "android")]
    { aaudio::sondear_con(codigos::RENDIMIENTO_NINGUNO).map(|s| s.frecuencia) }
    #[cfg(not(target_os = "android"))]
    { None }
}

/// Lo del caché; si nunca se sondeó en este proceso, se sondea una vez
#[cfg(target_os = "android")]
pub fn mezclador_conocido() -> Option<u32> {
    sondeo_en_cache().or_else(sondear_mezclador).map(|s| s.frecuencia)
}

#[cfg(test)]
mod pruebas {
    use super::*;

    #[test]
    fn el_bufer_crece_una_rafaga_hasta_su_capacidad() {
        assert_eq!(bufer_agrandado(192, 96, 400), Some(288));
        assert_eq!(bufer_agrandado(384, 96, 400), Some(400));
        assert_eq!(bufer_agrandado(400, 96, 400), None);
        // Un error de AAudio es negativo
        for (actual, rafaga, capacidad) in [(-1, 96, 400), (192, 0, 400), (192, 96, -1)] {
            assert_eq!(bufer_agrandado(actual, rafaga, capacidad), None);
        }
    }

    /// Un callback que llega después de cerrar el flujo todavía encuentra su memoria
    #[test]
    fn la_memoria_de_un_flujo_cerrado_no_se_libera_enseguida() {
        let (r, t) = (Retirados::nuevo(), std::time::Instant::now());
        let (a, b) = (Arc::new(()), Arc::new(()));
        r.retirar(a.clone(), t);
        r.retirar(b.clone(), t + GUARDAR_RETIRADOS / 2);
        assert_eq!((Arc::strong_count(&a), Arc::strong_count(&b)), (2, 2));
        r.retirar(Arc::new(()), t + GUARDAR_RETIRADOS);
        assert_eq!((Arc::strong_count(&a), Arc::strong_count(&b)), (1, 2), "sale el viejo y queda el reciente");
    }

    /// 0.25.0: Android 14 da los tres; en uno anterior dlsym no los encuentra y no hay dato
    #[test]
    fn lo_que_usa_el_hardware() {
        let h = Hardware::leer(|n| match n.to_str().unwrap() {
            "AAudioStream_getHardwareSampleRate" => Some(48_000),
            "AAudioStream_getHardwareFormat" => Some(codigos::FORMATO_I16),
            "AAudioStream_getHardwareChannelCount" => Some(2),
            otra => panic!("{otra} no es de AAudio"),
        });
        assert_eq!(h.info(), InfoHardware { frecuencia: Some(48_000), formato: Some("ENTERO_16".into()), canales: Some(2) });

        let antes_del_14 = Hardware::leer(|_| None);
        assert_eq!(serde_json::to_value(antes_del_14.info()).unwrap(),
            serde_json::json!({"frecuencia": null, "formato": null, "canales": null}));
        // 0 (sin especificar) o un código de error tampoco se muestran como dato
        let raro = |v| Hardware { frecuencia: Some(v), formato: Some(0), canales: Some(v) }.info();
        assert_eq!(raro(0), InfoHardware::default());
        assert_eq!(raro(-899), InfoHardware::default());
        // AAudio contesta I24 también si el hardware usa 8.24, y −1 si no conoce el formato
        let formato = |f| Hardware { formato: Some(f), ..Default::default() }.info().formato.unwrap();
        assert_eq!(formato(codigos::FORMATO_I24), "ENTERO_24_O_8_24");
        assert_eq!(formato(codigos::FORMATO_I32), "ENTERO_32");
        assert_eq!(formato(-1), "NO_RECONOCIDO_POR_AAUDIO");
    }

    /// 0.25.0: el sondeo dice también con qué modo y por qué dispositivo leyó el hardware
    #[test]
    fn el_sondeo_lleva_el_hardware() {
        let s = Sondeo {
            frecuencia: 48_000, uso: Some(1), contenido: Some(2), rendimiento: codigos::RENDIMIENTO_NINGUNO, dispositivo_id: 22,
            hardware: Hardware { frecuencia: Some(96_000), formato: Some(4), canales: Some(2) },
        };
        assert_eq!(s.a_json(), serde_json::json!({
            "frecuencia": 48_000, "uso": "MEDIA", "contenido": "MUSICA", "modo_rendimiento": "NINGUNO", "dispositivo_id": 22,
            "hardware": {"frecuencia": 96_000, "formato": "ENTERO_32", "canales": 2},
        }));
    }

    /// 0.19.0 #12: un pánico en el cuerpo del callback no cruza a AAudio; el búfer queda en
    /// silencio aunque el cuerpo ya hubiera escrito una parte, y se avisa para marcar el fallo
    #[test]
    fn callback_protegido_entrega_silencio_si_hay_panico() {
        let mut enteros = [7i32; 64];
        let p = enteros.as_mut_ptr();
        let fallo = unsafe {
            callback_protegido(p as *mut u8, 64 * 4, || {
                *p = 123;
                panic!("a propósito");
            })
        };
        assert!(fallo);
        assert!(enteros.iter().all(|&x| x == 0));

        let mut flotantes = [0.5f32; 32];
        let p = flotantes.as_mut_ptr();
        assert!(unsafe { callback_protegido(p as *mut u8, 32 * 4, || panic!("a propósito")) });
        assert!(flotantes.iter().all(|&x| x == 0.0 && x.is_sign_positive()));

        // Sin pánico no toca nada
        let mut cortos = [3i16; 16];
        let p = cortos.as_mut_ptr();
        assert!(!unsafe { callback_protegido(p as *mut u8, 16 * 2, || *p = 9) });
        assert_eq!(cortos[0], 9);
        assert!(cortos[1..].iter().all(|&x| x == 3));
    }

    /// Corrección 2: un flujo se reutiliza solo con la misma frecuencia, formato y salida
    #[test]
    fn clave_de_reutilizacion() {
        let p = Peticion { frecuencia: 384_000, canales: 2, rendimiento: codigos::RENDIMIENTO_NINGUNO, formato: codigos::FORMATO_I32, dispositivo: Some(239), backend: Backend::AAudio };
        assert_eq!(ClaveFlujo::de(&p), ClaveFlujo::de(&p.clone()));
        assert_eq!(ClaveFlujo::de(&p).formato, codigos::FORMATO_I32);
        assert_ne!(ClaveFlujo::de(&p), ClaveFlujo::de(&Peticion { frecuencia: 352_800, ..p }), "otra frecuencia");
        assert_ne!(ClaveFlujo::de(&p), ClaveFlujo::de(&Peticion { rendimiento: codigos::RENDIMIENTO_BAJA_LATENCIA, ..p }), "otra ruta");
        assert_ne!(ClaveFlujo::de(&p), ClaveFlujo::de(&Peticion { formato: codigos::FORMATO_I16, ..p }), "otro formato");
        // Pruebas de la #7.20: solo con el mismo dispositivo, y el real del flujo
        let k = ClaveFlujo::de(&p);
        assert!(k.sirve_para(&ClaveFlujo::de(&p), Some(239)));
        assert!(!k.sirve_para(&ClaveFlujo::de(&Peticion { dispositivo: Some(2), ..p }), Some(239)), "audífonos → altavoz: no");
        assert!(!k.sirve_para(&ClaveFlujo::de(&p), Some(2)), "Android lo desvió a otro dispositivo: no");
        assert!(!k.sirve_para(&ClaveFlujo::de(&Peticion { dispositivo: None, ..p }), Some(239)), "sin saber el dispositivo: no");
        // El perfil eficiente (16 bits, ahorro) se reutiliza igual que el de calidad
        let e = Peticion { frecuencia: 48_000, formato: codigos::FORMATO_I16, rendimiento: codigos::RENDIMIENTO_AHORRO, ..p };
        assert!(ClaveFlujo::de(&e).sirve_para(&ClaveFlujo::de(&e), Some(239)));
        assert!(!ClaveFlujo::de(&e).sirve_para(&ClaveFlujo::de(&Peticion { formato: codigos::FORMATO_I32, ..e }), Some(239)));
        // Fuera de Android no hay flujo estacionado: no hace nada
        preparar_apertura(&ClaveFlujo::de(&p));
    }

    /// Escribe enteros de 32 bits: en f64 caben exactos, y así las cuentas se leen
    struct EnEnteros(bufer::Escritor);
    impl EnEnteros {
        fn push_slice(&mut self, v: &[i32]) { self.0.escribir(&v.iter().map(|x| *x as f64 / 2f64.powi(31)).collect::<Vec<_>>(), false); }
    }

    fn preparar(cap: usize) -> (EnEnteros, Lector, Compartido) {
        let (p, c) = bufer::crear(cap, 48_000);
        (EnEnteros(p), c, Compartido::nuevo(Arc::new(Metricas::nuevas())))
    }

    #[test]
    fn llenando_entrega_silencio_sin_contar() {
        let (mut p, mut c, comp) = preparar(64);
        p.push_slice(&[5; 8]);
        let mut d = [1i32; 8];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(d, [0; 8]);
        assert_eq!(comp.metricas.frames_consumidos.load(Relaxed), 0);
        assert_eq!(comp.metricas.subdesbordamientos_motor.load(Relaxed), 0);
        assert_eq!(c.occupied_len(), 8); // no consumió
    }

    #[test]
    fn pausa_no_avanza() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        comp.pausa.store(true, Relaxed);
        p.push_slice(&[5; 8]);
        let mut d = [1i32; 8];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(d, [0; 8]);
        assert_eq!(comp.metricas.frames_consumidos.load(Relaxed), 0);
    }

    #[test]
    fn faltante_cuenta_subdesbordamiento_y_completa_con_ceros() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        p.push_slice(&[5; 4]);
        let mut d = [1i32; 8];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(&d[..4], &[5; 4]);
        assert_eq!(&d[4..], &[0; 4]);
        assert_eq!(comp.metricas.frames_consumidos.load(Relaxed), 2);
        assert_eq!(comp.metricas.subdesbordamientos_motor.load(Relaxed), 1);
    }

    #[test]
    fn al_final_lo_faltante_no_es_subdesbordamiento() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        comp.sin_mas_audio.store(true, Relaxed);
        p.push_slice(&[5; 2]);
        let mut d = [1i32; 8];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(comp.metricas.subdesbordamientos_motor.load(Relaxed), 0);
        assert_eq!(comp.metricas.frames_consumidos.load(Relaxed), 1);
    }

    /// 0.23.0: lo rehecho sustituye a lo viejo justo en su frame, y la posición no se entera. Vale
    /// también si el callback ya pasó del corte cuando lo ve o si lo nuevo aún no llega
    #[test]
    fn el_corte_cambia_lo_viejo_por_lo_nuevo_en_su_frame() {
        // Viejo: frames 0..20 con valor 1000 + n; nuevo desde el 8: 2000 + n
        let probar = |leidos_antes: usize, nuevos_a_tiempo: bool| -> Vec<i32> {
            let (mut p, mut c, comp) = preparar(256);
            comp.listo.store(true, Relaxed);
            let frames = |desde: i32, hasta: i32, base: i32| (desde..hasta).flat_map(|n| [base + n; 2]).collect::<Vec<_>>();
            p.push_slice(&frames(0, 20, 1000));
            let mut sono = Vec::new();
            let mut pedir = |n: usize, c: &mut Lector| {
                let mut d = vec![0i32; n * 2];
                llenar(&mut d, c, &comp);
                sono.extend(d.chunks(2).map(|f| f[0]));
            };
            pedir(leidos_antes, &mut c);
            if nuevos_a_tiempo { p.push_slice(&frames(8, 30, 2000)); }
            comp.corte_en.store(8, Relaxed);
            comp.corte_frames.store(12, Relaxed);
            pedir(6, &mut c);
            if !nuevos_a_tiempo { p.push_slice(&frames(8, 30, 2000)); }
            for _ in 0..2 { pedir(6, &mut c); }
            assert_eq!(comp.corte_frames.load(Relaxed), 0);
            assert_eq!(comp.posicion_frames.load(Relaxed) as usize, leidos_antes + 18);
            sono
        };
        let numeros = |cambio: i32, hasta: i32| (0..hasta).map(|n| if n < cambio { 1000 + n } else { 2000 + n }).collect::<Vec<_>>();
        assert_eq!(probar(4, true), numeros(8, 22), "a tiempo: en su frame");
        assert_eq!(probar(8, true), numeros(8, 26));
        assert_eq!(probar(11, true), numeros(11, 29), "tarde: desde donde va, sin perder ni repetir");
        assert_eq!(probar(6, false), numeros(12, 24), "sin lo nuevo detrás sigue lo viejo");
    }

    /// 0.24.0: al final de todo, con lo rehecho más corto que un callback, el cambio también se hace.
    /// Antes se quedaba esperando un callback entero de lo nuevo: lo viejo sonaba, y detrás lo mismo otra vez
    #[test]
    fn el_corte_al_final_con_poco_audio_nuevo() {
        // Lo que tarda en verse el corte: a tiempo, justo, y cuando ya se pasó un poco
        for leidos_antes in [4, 8, 9] {
            let (mut p, mut c, comp) = preparar(256);
            comp.listo.store(true, Relaxed);
            let frames = |desde: i32, hasta: i32, base: i32| (desde..hasta).flat_map(|n| [base + n; 2]).collect::<Vec<_>>();
            // Viejo: frames 0..20; nuevo: del 8 al 11, y ya no hay más
            p.push_slice(&frames(0, 20, 1000));
            let mut sono = Vec::new();
            let mut pedir = |n: usize, c: &mut Lector| {
                let mut d = vec![0i32; n * 2];
                llenar(&mut d, c, &comp);
                sono.extend(d.chunks(2).map(|f| f[0]).filter(|x| *x != 0));
            };
            pedir(leidos_antes, &mut c);
            p.push_slice(&frames(8, 11, 2000));
            comp.corte_en.store(8, Relaxed);
            comp.corte_frames.store(12, Relaxed);
            comp.sin_mas_audio.store(true, Relaxed);
            for _ in 0..5 { pedir(6, &mut c); }
            let cambio = leidos_antes.max(8) as i32;
            assert_eq!(sono, (0..11).map(|n| if n < cambio { 1000 + n } else { 2000 + n }).collect::<Vec<_>>(), "visto en {leidos_antes}");
            assert_eq!((comp.corte_frames.load(Relaxed), comp.posicion_frames.load(Relaxed), c.occupied_len()), (0, 11, 0));
        }
    }

    /// 0.24.0: si el cambio llega tarde, lo viejo y lo nuevo ya no van por el mismo sitio: se cruza en vez de
    /// saltar. Lo que suena después está en su frame
    #[test]
    fn el_corte_tarde_cruza_sin_escalon() {
        let (mut p, mut c, comp) = preparar(4096);
        comp.listo.store(true, Relaxed);
        comp.fundido_frames.store(200, Relaxed);
        p.push_slice(&[1_000_000; 700 * 2]);
        let mut d = [0i32; 110 * 2];
        llenar(&mut d, &mut c, &comp);
        // El corte era en el 100: se ve en el 110. Nuevo: 3 000 000 + su frame
        p.push_slice(&(100..1_400).flat_map(|n| [3_000_000 + n; 2]).collect::<Vec<i32>>());
        comp.corte_en.store(100, Relaxed);
        comp.corte_frames.store(600, Relaxed);
        let mut d = [0i32; 300 * 2];
        llenar(&mut d, &mut c, &comp);
        let izq: Vec<i32> = d.iter().step_by(2).copied().collect();
        assert!(izq[..200].windows(2).all(|w| (1..=10_100).contains(&(w[1] - w[0]))), "sube parejo");
        assert!(izq[0] < 1_020_000);
        assert_eq!(izq[199..], (309..410).map(|n| 3_000_000 + n).collect::<Vec<i32>>(), "y sigue en su frame");
        assert_eq!((comp.posicion_frames.load(Relaxed), comp.metricas.corte_tarde_max.load(Relaxed)), (410, 10));
        assert_eq!(c.occupied_len() / 2, 1_400 - 410);
    }

    #[test]
    fn nunca_lee_medio_frame() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        p.push_slice(&[5; 3]); // 1.5 frames
        let mut d = [1i32; 4];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(c.occupied_len(), 1);
        assert_eq!(comp.metricas.frames_consumidos.load(Relaxed), 1);
    }

    #[test]
    fn callbacks_variables_se_cuentan_uno_por_uno() {
        let (mut p, mut c, comp) = preparar(8192);
        comp.listo.store(true, Relaxed);
        p.push_slice(&[1; 4000]);
        for frames in [192usize, 960, 2004] {
            let mut d = vec![0i32; frames * 2];
            llenar(&mut d, &mut c, &comp);
        }
        let f = comp.metricas.foto(Some(48_000), None, crate::diagnostico::metricas::CapacidadBackend::AAudio).salida;
        assert_eq!(f.callbacks, 3);
        assert_eq!(f.frames_solicitados, 3156);
        assert_eq!(f.frames_consumidos, 2000); // solo había 2000 frames
        assert_eq!(f.frames_por_callback_min, Some(192));
        assert_eq!(f.frames_por_callback_max, Some(2004));
        assert_eq!(f.subdesbordamientos_motor, 1);
    }

    #[test]
    fn descartar_vacia_el_bufer_una_vez() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        p.push_slice(&[5; 20]);
        comp.descartar.store(true, Relaxed);
        let mut d = [1i32; 8];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(d, [0; 8]);
        assert_eq!(c.occupied_len(), 0);
        assert!(!comp.descartar.load(Relaxed));
        assert_eq!(comp.metricas.frames_descartados_busqueda.load(Relaxed), 10);
        assert_eq!(comp.posicion_frames.load(Relaxed), 0);
        // Silencio sin contar faltantes hasta que la sesión vuelva a llenar el búfer
        assert!(!comp.listo.load(Relaxed));
        llenar(&mut d, &mut c, &comp);
        assert_eq!(comp.metricas.subdesbordamientos_motor.load(Relaxed), 0);
        p.push_slice(&[3; 8]);
        comp.listo.store(true, Relaxed);
        llenar(&mut d, &mut c, &comp);
        assert_eq!(comp.posicion_frames.load(Relaxed), 4);
    }

    /// Bloque 7, punto 1: al buscar sonando, lo que quedaba se apaga con un fundido
    /// (sin escalón) y al volver entra con otro fundido
    #[test]
    fn busqueda_con_fundido_de_salida_y_de_entrada() {
        let (mut p, mut c, comp) = preparar(4096);
        comp.listo.store(true, Relaxed);
        comp.fundido_frames.store(8, Relaxed);
        p.push_slice(&[1_000_000; 200]);
        comp.descartar.store(true, Relaxed);
        let mut d = [7i32; 40];
        llenar(&mut d, &mut c, &comp);
        // 8 frames que bajan de forma monótona hasta 0, después silencio
        let izq: Vec<i32> = d.iter().step_by(2).copied().collect();
        assert!(izq[0] < 1_000_000 && izq[0] > 800_000, "{izq:?}");
        assert!(izq[..8].windows(2).all(|w| w[1] < w[0]), "{izq:?}");
        assert_eq!(izq[7], 0);
        assert!(d[16..].iter().all(|&v| v == 0));
        assert_eq!(c.occupied_len(), 0, "el resto se tiró");
        assert_eq!(comp.posicion_frames.load(Relaxed), 8);
        assert_eq!(comp.metricas.frames_descartados_busqueda.load(Relaxed), 92);
        // De vuelta: fundido de entrada repartido entre callbacks
        p.push_slice(&[1_000_000; 200]);
        comp.rampa_entrada.store(8, Relaxed);
        comp.listo.store(true, Relaxed);
        let mut d = [0i32; 10];
        llenar(&mut d, &mut c, &comp);
        let izq: Vec<i32> = d.iter().step_by(2).copied().collect();
        assert_eq!(izq, vec![125_000, 250_000, 375_000, 500_000, 625_000]);
        llenar(&mut d, &mut c, &comp);
        let izq: Vec<i32> = d.iter().step_by(2).copied().collect();
        assert_eq!(izq, vec![750_000, 875_000, 1_000_000, 1_000_000, 1_000_000]);
        assert_eq!(comp.rampa_entrada.load(Relaxed), 0);
    }

    /// Se pausa mientras se adelanta: los dos fundidos bajan a la vez, en varios callbacks, y entre uno y otro no hay un salto hacia arriba
    #[test]
    fn pausar_mientras_se_busca_no_sube_el_volumen() {
        let (mut p, mut c, comp) = preparar(4_096);
        comp.listo.store(true, Relaxed);
        comp.fundido_frames.store(400, Relaxed);
        comp.fundido_pausa_frames.store(200, Relaxed);
        p.push_slice(&[1_000_000; 2_000]);
        let mut d = [0i32; 100];
        llenar(&mut d, &mut c, &comp);
        comp.descartar.store(true, Relaxed);
        let mut todo = vec![];
        for k in 0..10 {
            // La pausa llega con la búsqueda empezada
            if k == 1 { comp.pausa.store(true, Relaxed); }
            llenar(&mut d, &mut c, &comp);
            todo.extend(d.iter().step_by(2).copied());
        }
        assert!(todo.windows(2).all(|x| x[1] <= x[0]), "{todo:?}");
        assert!(todo[0] > 990_000 && todo[250..].iter().all(|x| *x == 0), "la pausa dura lo suyo: {todo:?}");
        assert!(!comp.descartar.load(Relaxed) && comp.callado_por_pausa(false));
    }

    /// En pausa no hay fundido: se tira todo y la posición no avanza
    #[test]
    fn busqueda_en_pausa_sin_fundido() {
        let (mut p, mut c, comp) = preparar(256);
        comp.listo.store(true, Relaxed);
        comp.pausa.store(true, Relaxed);
        comp.fundido_frames.store(8, Relaxed);
        p.push_slice(&[5; 100]);
        comp.descartar.store(true, Relaxed);
        let mut d = [1i32; 40];
        llenar(&mut d, &mut c, &comp);
        assert!(d.iter().all(|&v| v == 0));
        assert_eq!(comp.posicion_frames.load(Relaxed), 0);
        assert_eq!(c.occupied_len(), 0);
    }

    #[test]
    fn copia_en_tramos_largos_sin_perder_orden() {
        // Más de un tramo interno (256): el orden y los valores se conservan
        let (mut p, mut c, comp) = preparar(4096);
        comp.listo.store(true, Relaxed);
        let datos: Vec<i32> = (0..1000).map(|i| i * 7 - 3000).collect();
        p.push_slice(&datos);
        let mut d = vec![0i32; 1000];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(d, datos);
    }

    /// Perfil eficiente: 16 bits con redondeo y sin desbordar
    #[test]
    fn a_16_bits_redondea_y_satura() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        p.push_slice(&[0x0001_8000, -0x0001_8000, i32::MAX, i32::MIN, 0x7fff_7fff, 0]);
        let mut d = [9i16; 6];
        llenar(&mut d, &mut c, &comp);
        // El medio se aleja del cero en los dos sentidos (antes subía siempre)
        assert_eq!(d, [2, -2, i16::MAX, i16::MIN, i16::MAX, 0]);
    }

    /// 0.24.0: a 24 bits se escriben 3 bytes por muestra, seguidos y con el menos significativo primero.
    /// Lo que ya es de 24 bits (o de 16) pasa exacto; lo demás se redondea sin desbordar
    #[test]
    fn a_24_bits_empacado_byte_por_byte() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        p.push_slice(&[0x123456 << 8, -1 << 8, i32::MIN, 0x7f_ffff << 8, i32::MAX, 0x0000_0180, 0x0000_017f, -0x0000_0180, 0x0102 << 16, 0]);
        // Un byte de más a cada lado: ni se corre ni se pasa
        let mut d = [0xaau8; 2 + 12 * 3];
        unsafe { llenar_crudo(d.as_mut_ptr().add(1), 12, codigos::FORMATO_I24, Some((&mut c, &comp))) };
        assert_eq!(d[1..37], [
            0x56, 0x34, 0x12, 0xff, 0xff, 0xff,
            0x00, 0x00, 0x80, 0xff, 0xff, 0x7f,
            0xff, 0xff, 0x7f, 0x02, 0x00, 0x00,
            0x01, 0x00, 0x00, 0xfe, 0xff, 0xff,
            0x00, 0x02, 0x01, 0x00, 0x00, 0x00,
            0, 0, 0, 0, 0, 0, // lo que faltó, en silencio
        ]);
        assert_eq!((d[0], d[37]), (0xaa, 0xaa));
        assert_eq!(comp.metricas.frames_consumidos.load(Relaxed), 5);
        // Sin fuente, silencio
        unsafe { llenar_crudo(d.as_mut_ptr().add(1), 12, codigos::FORMATO_I24, None) };
        assert!(d[1..37].iter().all(|b| *b == 0));
    }

    /// Los 65 536 valores de 16 bits y una muestra de los de 24, ida y vuelta; y el fundido de una
    /// búsqueda, que escala con su signo
    #[test]
    fn a_24_bits_exacto_y_con_fundido() {
        for v in (-8_388_608..=8_388_607).step_by(101).chain((-32_768..=32_767).map(|x| x << 8)).chain([8_388_607, -8_388_608]) {
            assert_eq!(I24Empacado::desde_f64(v as f64 / 8_388_608.0).valor(), v);
        }
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        p.push_slice(&[1_000_000 << 8, -1_000_000 << 8, 1_000_000 << 8, -1_000_000 << 8]);
        comp.fundido_frames.store(2, Relaxed);
        comp.descartar.store(true, Relaxed);
        let mut d = [I24Empacado([7; 3]); 6];
        llenar(&mut d, &mut c, &comp);
        // Con dither: a lo más 1.5 pasos. El último del fundido es 0 más su dither
        for (x, y) in d.iter().zip([500_000, -500_000, 0, 0]) { assert!(x.valor().abs_diff(y) <= 1, "{d:?}"); }
        assert_eq!(d[4..], [I24Empacado([0; 3]); 2]);
    }

    /// Con salida float no se recorta ni se redondea a entero, y el fundido de una búsqueda escala igual
    #[test]
    fn a_float_sin_recortar() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        let valores = [0.123_456_79f32, -0.5, 1.25, -1.0e-9];
        p.0.escribir(&valores.map(|v| v as f64), false);
        let mut d = [F32Crudo(9.0); 4];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(d.map(|x| x.0), valores, "exacto, incluso > 1.0 y valores muy pequeños");
        // Fundido de salida de una búsqueda: el último frame del fundido queda en 0
        p.0.escribir(&[0.5; 4], false);
        comp.fundido_frames.store(2, Relaxed);
        comp.descartar.store(true, Relaxed);
        let mut d = [F32Crudo(9.0); 4];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(d.map(|x| x.0), [0.25, 0.25, 0.0, 0.0]);
    }
}
