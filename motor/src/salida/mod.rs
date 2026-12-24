//! Salida de audio: AAudio nativo (ndk-sys), que pide y CONSULTA la configuración aceptada.
//!
//! Su callback de tiempo real usa `llenar()`: sin bloqueos, sin asignar memoria, sin
//! registrar, sin JNI. Solo atómicos y el búfer SPSC.

use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering::{Acquire, Relaxed, Release}};
use std::sync::Arc;

use ringbuf::traits::{Consumer, Observer};
use ringbuf::HeapCons;
use serde::Serialize;

use crate::contratos::InfoHardware;
#[cfg(target_os = "android")]
use crate::contratos::{ErrorMotor, InfoSalida};
use crate::diagnostico::metricas::Metricas;

pub mod codigos;
pub mod plan;
#[cfg(target_os = "android")]
pub mod aaudio_ffi;
#[cfg(target_os = "android")]
pub mod aaudio;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum Backend {
    #[serde(rename = "AAUDIO_NATIVO")] AAudio,
}

impl Backend {
    pub fn nombre(self) -> &'static str {
        match self {
            Self::AAudio => "AAudio nativo",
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
    /// Frames que faltan del fundido de entrada tras una búsqueda (solo lo baja el callback)
    pub rampa_entrada: AtomicU32,
    /// 0.23.0: la sesión rehízo lo que faltaba por sonar desde la posición `corte_en` (un crossfade
    /// que empieza ya): al llegar ahí el callback se salta los `corte_frames` de la versión vieja y
    /// sigue con la nueva, que va detrás en el mismo búfer. 0 = nada pendiente. Lo pone la sesión
    /// (corte_en primero) y lo baja el callback.
    pub corte_en: AtomicU64,
    pub corte_frames: AtomicU64,
}

impl Compartido {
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
            rampa_entrada: AtomicU32::new(0),
            corte_en: AtomicU64::new(0),
            corte_frames: AtomicU64::new(0),
        }
    }
}

/// Tipo de muestra que pide la salida. El búfer del motor lleva entero de 32 bits (0.12.0) o,
/// con salida float, los bits del f32: AAudio recibe i32, I24Empacado, i16 o F32Crudo.
pub trait MuestraSalida: Copy {
    const SILENCIO: Self;
    fn desde_i32(v: i32) -> Self;
    /// Multiplica por una ganancia entre 0 y 1 (fundidos de una búsqueda)
    fn escalar(self, g: f64) -> Self;
    /// De esta (g = 0) a `otra` (g = 1)
    fn hacia(self, otra: Self, g: f64) -> Self;
    /// Saca del búfer y convierte; devuelve las muestras copiadas
    #[inline]
    fn copiar_desde(destino: &mut [Self], consumidor: &mut HeapCons<i32>) -> usize {
        copiar(destino, consumidor)
    }
}

impl MuestraSalida for i32 {
    const SILENCIO: Self = 0;
    #[inline]
    fn desde_i32(v: i32) -> Self { v }
    #[inline]
    fn escalar(self, g: f64) -> Self { (self as f64 * g) as i32 }
    #[inline]
    fn hacia(self, otra: Self, g: f64) -> Self { (self as f64 * (1.0 - g) + otra as f64 * g) as i32 }
    /// Mismo formato que el búfer: directo, sin tramo intermedio
    #[inline]
    fn copiar_desde(destino: &mut [Self], consumidor: &mut HeapCons<i32>) -> usize {
        consumidor.pop_slice(destino)
    }
}

/// Perfil eficiente: entero de 16 bits (redondeo de los 16 bits altos, con saturación)
impl MuestraSalida for i16 {
    const SILENCIO: Self = 0;
    #[inline]
    fn desde_i32(v: i32) -> Self { ((v as i64 + 0x8000) >> 16).clamp(i16::MIN as i64, i16::MAX as i64) as i16 }
    #[inline]
    fn escalar(self, g: f64) -> Self { (self as f64 * g) as i16 }
    #[inline]
    fn hacia(self, otra: Self, g: f64) -> Self { (self as f64 * (1.0 - g) + otra as f64 * g) as i16 }
}

/// 0.24.0: entero de 24 bits en 3 bytes seguidos, el menos significativo primero (así lo pide AAudio en
/// PCM_I24_PACKED). Redondeo de los 24 bits altos, con saturación: lo que ya es de 24 pasa exacto.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(transparent)]
pub struct I24Empacado(pub [u8; 3]);

impl I24Empacado {
    #[inline]
    fn nuevo(v: i32) -> Self {
        let [a, b, c, _] = v.to_le_bytes();
        Self([a, b, c])
    }
    /// Su valor, de −8 388 608 a 8 388 607
    #[inline]
    pub fn valor(self) -> i32 {
        let [a, b, c] = self.0;
        i32::from_le_bytes([0, a, b, c]) >> 8
    }
}

impl MuestraSalida for I24Empacado {
    const SILENCIO: Self = Self([0; 3]);
    #[inline]
    fn desde_i32(v: i32) -> Self { Self::nuevo(((v as i64 + 0x80) >> 8).min(0x7f_ffff) as i32) }
    #[inline]
    fn escalar(self, g: f64) -> Self { Self::nuevo((self.valor() as f64 * g) as i32) }
    #[inline]
    fn hacia(self, otra: Self, g: f64) -> Self { Self::nuevo((self.valor() as f64 * (1.0 - g) + otra.valor() as f64 * g) as i32) }
}

/// 0.15.0 #4: muestra float de la salida AAudio PCM_FLOAT cuando el búfer lleva los bits del
/// f32 (la sesión ya convirtió f64 → f32; aquí solo se reinterpreta, sin pasar por entero).
/// Mismo diseño en memoria que f32: el callback recibe el puntero de AAudio como `[F32Crudo]`.
#[derive(Clone, Copy, Debug, PartialEq)]
#[repr(transparent)]
pub struct F32Crudo(pub f32);

impl MuestraSalida for F32Crudo {
    const SILENCIO: Self = F32Crudo(0.0);
    #[inline]
    fn desde_i32(v: i32) -> Self { F32Crudo(f32::from_bits(v as u32)) }
    #[inline]
    fn escalar(self, g: f64) -> Self { F32Crudo((self.0 as f64 * g) as f32) }
    #[inline]
    fn hacia(self, otra: Self, g: f64) -> Self { F32Crudo((self.0 as f64 * (1.0 - g) + otra.0 as f64 * g) as f32) }
}

/// Fundido lineal sobre frames estéreo: el frame `i` (de `total`) lleva `ganancia(i)`
#[inline]
fn fundir<T: MuestraSalida>(frames: &mut [T], ganancia: impl Fn(usize) -> f64) {
    for (i, f) in frames.chunks_exact_mut(2).enumerate() {
        let g = ganancia(i);
        f[0] = f[0].escalar(g);
        f[1] = f[1].escalar(g);
    }
}

/// Copia del búfer al destino convirtiendo por tramos (sin asignar memoria). Devuelve las muestras copiadas.
#[inline]
fn copiar<T: MuestraSalida>(destino: &mut [T], consumidor: &mut HeapCons<i32>) -> usize {
    let mut tramo = [0i32; 256];
    let mut hechas = 0;
    while hechas < destino.len() {
        let n = (destino.len() - hechas).min(tramo.len());
        let leidas = consumidor.pop_slice(&mut tramo[..n]);
        for (d, v) in destino[hechas..hechas + leidas].iter_mut().zip(&tramo[..leidas]) {
            *d = T::desde_i32(*v);
        }
        hechas += leidas;
        if leidas < n {
            break;
        }
    }
    hechas
}

/// Llena el búfer que entrega AAudio (`n` muestras en `formato`) desde el de la sesión; sin fuente
/// (estacionado, o la sesión la está cambiando), silencio. Seguro para tiempo real.
///
/// # Safety
/// `audio` debe apuntar a `n` muestras escribibles de `formato`, alineadas para su tipo.
#[cfg_attr(not(any(target_os = "android", test)), allow(dead_code))]
pub(crate) unsafe fn llenar_crudo(audio: *mut u8, n: usize, formato: i32, fuente: Option<(&mut HeapCons<i32>, &Compartido)>) {
    // SAFETY: lo garantiza quien llama
    unsafe fn como<T: MuestraSalida>(audio: *mut u8, n: usize, fuente: Option<(&mut HeapCons<i32>, &Compartido)>) {
        let destino = std::slice::from_raw_parts_mut(audio as *mut T, n);
        match fuente {
            Some((consumidor, compartido)) => llenar(destino, consumidor, compartido),
            None => destino.fill(T::SILENCIO),
        }
    }
    match formato {
        codigos::FORMATO_I16 => como::<i16>(audio, n, fuente),
        codigos::FORMATO_I24 => como::<I24Empacado>(audio, n, fuente),
        // El búfer lleva los bits del f32 (la sesión ya convirtió): solo se reinterpretan
        codigos::FORMATO_FLOTANTE => como::<F32Crudo>(audio, n, fuente),
        _ => como::<i32>(audio, n, fuente),
    }
}

/// Corazón del callback (estéreo entrelazado). Seguro para tiempo real.
/// `destino.len() / 2` es el tamaño REAL de esta llamada (puede variar).
pub fn llenar<T: MuestraSalida>(destino: &mut [T], consumidor: &mut HeapCons<i32>, c: &Compartido) {
    let m = &c.metricas;
    let solicitados = (destino.len() / 2) as u64;
    if c.descartar.load(Relaxed) {
        // Búsqueda (bloque 7, punto 1): si estaba sonando, lo que quedaba se apaga con un
        // fundido corto (sin chasquido); el resto del búfer ya no corresponde a la nueva
        // posición y se tira. Después, silencio hasta que la sesión vuelva a llenarlo.
        let mut fundidos = 0;
        if !c.pausa.load(Relaxed) && c.listo.load(Relaxed) {
            let n = (c.fundido_frames.load(Relaxed) as usize)
                .min(consumidor.occupied_len() / 2)
                .min(destino.len() / 2);
            fundidos = T::copiar_desde(&mut destino[..n * 2], consumidor) / 2;
            fundir(&mut destino[..fundidos * 2], |i| 1.0 - (i + 1) as f64 / fundidos as f64);
        }
        destino[fundidos * 2..].fill(T::SILENCIO);
        let tirados = consumidor.skip(consumidor.occupied_len() & !1);
        // Lo que se iba a saltar ya lo contó la sesión (frames_rehechos)
        let corte = c.corte_frames.swap(0, Relaxed);
        m.frames_descartados_busqueda.fetch_add(((tirados / 2) as u64).saturating_sub(corte), Relaxed);
        c.rampa_entrada.store(0, Relaxed);
        // Hasta que la sesión vuelva a llenar el búfer: silencio que no cuenta como corte
        c.listo.store(false, Relaxed);
        m.registrar_callback(solicitados, fundidos as u64);
        c.posicion_frames.fetch_add(fundidos as u64, Relaxed);
        // Lo último: quien espera a que se tire el búfer ya ve la posición con el fundido contado
        c.descartar.store(false, Release);
        return;
    }
    if c.pausa.load(Relaxed) || !c.listo.load(Relaxed) {
        // En pausa o llenando: silencio, sin consumir y sin avanzar la posición
        destino.fill(T::SILENCIO);
        m.registrar_callback(solicitados, 0);
        return;
    }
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
            antes = T::copiar_desde(&mut destino[..(faltan + cruzar) * 2], consumidor);
            consumidor.skip((corte - cruzar) * 2);
            let mut nuevas = [T::SILENCIO; 256];
            for (k, tramo) in destino[..cruzar * 2].chunks_mut(256).enumerate() {
                T::copiar_desde(&mut nuevas[..tramo.len()], consumidor);
                for (i, (x, y)) in tramo.iter_mut().zip(&nuevas).enumerate() {
                    *x = x.hacia(*y, (k * 128 + i / 2 + 1) as f64 / cruzar as f64);
                }
            }
            c.corte_frames.store(0, Release);
        }
    }
    // Solo frames completos (nunca dejar un canal a medias)
    let disponibles = consumidor.occupied_len() & !1;
    let a_leer = disponibles.min((destino.len() - antes) & !1);
    let leidos = antes + T::copiar_desde(&mut destino[antes..antes + a_leer], consumidor);
    // Fundido de entrada tras una búsqueda
    let rampa = c.rampa_entrada.load(Relaxed) as usize;
    if rampa > 0 && leidos > 0 {
        let total = (c.fundido_frames.load(Relaxed) as usize).max(rampa);
        let n = rampa.min(leidos / 2);
        let hecho = total - rampa;
        fundir(&mut destino[..n * 2], |i| (hecho + i + 1) as f64 / total as f64);
        c.rampa_entrada.store((rampa - n) as u32, Relaxed);
    }
    if leidos < destino.len() {
        destino[leidos..].fill(T::SILENCIO);
        if !c.sin_mas_audio.load(Relaxed) {
            m.subdesbordamientos_motor.fetch_add(1, Relaxed);
        }
    }
    m.registrar_callback(solicitados, (leidos / 2) as u64);
    c.posicion_frames.fetch_add((leidos / 2) as u64, Relaxed);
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

/// Flujo abierto y sonando. Se cierra al soltarlo (Drop).
pub trait FlujoActivo {
    /// Subdesbordamientos que reporta el sistema (AAudio). None si no se puede consultar.
    fn subdesbordamientos_backend(&self) -> Option<i32>;
    /// Pausa larga: detiene la salida de Android (deja de pedir audio) sin cerrarla.
    /// Lo que hay en el búfer se conserva. Lo llama solo el hilo de la sesión.
    fn pausar_salida(&self) -> Result<(), String> { Ok(()) }
    /// Vuelve a arrancar una salida pausada con `pausar_salida`
    fn reanudar_salida(&self) -> Result<(), String> { Ok(()) }
}

#[cfg(target_os = "android")]
pub fn abrir(
    peticion: Peticion,
    consumidor: HeapCons<i32>,
    compartido: Arc<Compartido>,
) -> Result<(Box<dyn FlujoActivo>, InfoSalida), ErrorMotor> {
    aaudio::abrir(peticion, consumidor, compartido)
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
    /// El sondeo va sin baja latencia: Android puede mandarlo por otro mezclador que al flujo que suena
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

/// Lo del caché; si nunca se sondeó en este proceso, se sondea una vez
#[cfg(target_os = "android")]
pub fn mezclador_conocido() -> Option<u32> {
    sondeo_en_cache().or_else(sondear_mezclador).map(|s| s.frecuencia)
}

#[cfg(test)]
mod pruebas {
    use super::*;
    use ringbuf::traits::{Producer, Split};
    use ringbuf::HeapRb;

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
        let p = Peticion { frecuencia: 384_000, canales: 2, rendimiento: codigos::RENDIMIENTO_NINGUNO, formato: codigos::FORMATO_I32, dispositivo: Some(239) };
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

    fn preparar(cap: usize) -> (ringbuf::HeapProd<i32>, HeapCons<i32>, Compartido) {
        let (p, c) = HeapRb::<i32>::new(cap).split();
        (p, c, Compartido::nuevo(Arc::new(Metricas::nuevas())))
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
            let mut pedir = |n: usize, c: &mut HeapCons<i32>| {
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
            let mut pedir = |n: usize, c: &mut HeapCons<i32>| {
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
        assert_eq!(d, [2, -1, i16::MAX, i16::MIN, i16::MAX, 0]);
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
            0x01, 0x00, 0x00, 0xff, 0xff, 0xff,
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
            assert_eq!(I24Empacado::desde_i32(v << 8).valor(), v);
        }
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        p.push_slice(&[1_000_000 << 8, -1_000_000 << 8, 1_000_000 << 8, -1_000_000 << 8]);
        comp.fundido_frames.store(2, Relaxed);
        comp.descartar.store(true, Relaxed);
        let mut d = [I24Empacado([7; 3]); 6];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(d.map(|x| x.valor()), [500_000, -500_000, 0, 0, 0, 0]);
    }

    /// 0.15.0 #4: con salida float el búfer lleva los bits del f32: se reinterpretan tal cual
    /// (sin pasar por entero) y el fundido de una búsqueda los escala igual
    #[test]
    fn aaudio_float_reinterpreta_los_bits() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        let valores = [0.123_456_79f32, -0.5, 1.25, -1.0e-9];
        p.push_slice(&valores.map(|v| v.to_bits() as i32));
        let mut d = [F32Crudo(9.0); 4];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(d.map(|x| x.0), valores, "exacto, incluso > 1.0 y valores muy pequeños");
        // Fundido de salida de una búsqueda: el último frame del fundido queda en 0
        p.push_slice(&[0.5f32, 0.5, 0.5, 0.5].map(|v| v.to_bits() as i32));
        comp.fundido_frames.store(2, Relaxed);
        comp.descartar.store(true, Relaxed);
        let mut d = [F32Crudo(9.0); 4];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(d.map(|x| x.0), [0.25, 0.25, 0.0, 0.0]);
    }
}
