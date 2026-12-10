//! Nepantla 0.12.0 · bloque 1: experimento de salida directa (Laboratorio).
//!
//! Abre una salida AAudio APARTE del motor de reproducción (no lo toca: ni la
//! sesión, ni el búfer, ni `salida::aaudio`) con el formato y la frecuencia
//! pedidos y hace sonar un tono de prueba. La salida va siempre con
//! USAGE_MEDIA + CONTENT_TYPE_MUSIC, en modo compartido, y por defecto sin
//! baja latencia (sin flag FAST), que es como Poweramp cae en DIRECT en el G8.
//!
//! Sirve para ver con `dumpsys media.audio_flinger` / `media.audio_policy`
//! si Android manda la pista a una salida DIRECT o al mezclador. No hay
//! alternativas automáticas: si Android rechaza la configuración, se informa
//! tal cual (las alternativas son trabajo de los bloques siguientes).
//!
//! Se usa `ndk-sys` directo (y no el crate `ndk`) porque `ndk` 0.9 no conoce
//! AAUDIO_FORMAT_PCM_I32. Las funciones de API 28 (uso, tipo de contenido,
//! sesión) se buscan con `dlsym`: enlazarlas directo impediría cargar el
//! motor en Android 8.

use std::f64::consts::TAU;

// ---------- Constantes de AAudio (aaudio/AAudio.h) ----------
pub const FORMATO_I16: i32 = 1;
pub const FORMATO_FLOTANTE: i32 = 2;
pub const FORMATO_I32: i32 = 4;
pub const RENDIMIENTO_NINGUNO: i32 = 10;
pub const RENDIMIENTO_AHORRO: i32 = 11;
pub const RENDIMIENTO_BAJA_LATENCIA: i32 = 12;
pub const COMPARTIDO_EXCLUSIVO: i32 = 0;
pub const COMPARTIDO_COMPARTIDO: i32 = 1;
pub const USO_MEDIA: i32 = 1;
pub const CONTENIDO_MUSICA: i32 = 2;
pub const ERROR_DESCONECTADO: i32 = -899;

/// Frecuencia del tono de prueba (La 440 Hz) y su nivel (−20 dBFS)
pub const TONO_HZ: f64 = 440.0;
pub const TONO_AMPLITUD: f64 = 0.1;
/// Subida suave al empezar, para que no truene
const RAMPA_MS: f64 = 50.0;

pub fn texto_formato(f: i32) -> String {
    match f {
        FORMATO_I16 => "ENTERO_16".into(),
        FORMATO_FLOTANTE => "FLOTANTE_32".into(),
        3 => "ENTERO_24_EMPACADO".into(),
        FORMATO_I32 => "ENTERO_32".into(),
        5 => "IEC61937".into(),
        0 => "SIN_ESPECIFICAR".into(),
        otro => format!("DESCONOCIDO_{otro}"),
    }
}

pub fn texto_rendimiento(p: i32) -> String {
    match p {
        RENDIMIENTO_NINGUNO => "NINGUNO".into(),
        RENDIMIENTO_AHORRO => "AHORRO_DE_ENERGIA".into(),
        RENDIMIENTO_BAJA_LATENCIA => "BAJA_LATENCIA".into(),
        otro => format!("DESCONOCIDO_{otro}"),
    }
}

pub fn texto_compartido(m: i32) -> String {
    match m {
        COMPARTIDO_EXCLUSIVO => "EXCLUSIVO".into(),
        COMPARTIDO_COMPARTIDO => "COMPARTIDO".into(),
        otro => format!("DESCONOCIDO_{otro}"),
    }
}

/// Nombre de AAUDIO_USAGE_* (los que importan aquí; el resto, con su número)
pub fn texto_uso(u: i32) -> String {
    match u {
        USO_MEDIA => "MEDIA".into(),
        14 => "GAME".into(),
        0 => "SIN_ESPECIFICAR".into(),
        otro => format!("USO_{otro}"),
    }
}

pub fn texto_contenido(c: i32) -> String {
    match c {
        1 => "VOZ".into(),
        CONTENIDO_MUSICA => "MUSICA".into(),
        3 => "PELICULA".into(),
        4 => "SONIFICACION".into(),
        0 => "SIN_ESPECIFICAR".into(),
        otro => format!("CONTENIDO_{otro}"),
    }
}

/// Tono senoidal en f64 con subida suave. Lo usa solo el callback de audio.
pub struct Tono {
    fase: f64,
    paso: f64,
    amplitud: f64,
    rampa_total: u32,
    rampa_hecha: u32,
}

impl Tono {
    pub fn nuevo(frecuencia_salida: u32) -> Self {
        let fs = frecuencia_salida.max(1) as f64;
        Self {
            fase: 0.0,
            paso: TAU * TONO_HZ / fs,
            amplitud: TONO_AMPLITUD,
            rampa_total: ((RAMPA_MS / 1000.0) * fs).round().max(1.0) as u32,
            rampa_hecha: 0,
        }
    }

    #[inline]
    pub fn siguiente(&mut self) -> f64 {
        let ganancia = if self.rampa_hecha < self.rampa_total {
            self.rampa_hecha += 1;
            self.rampa_hecha as f64 / self.rampa_total as f64
        } else {
            1.0
        };
        let v = self.amplitud * ganancia * self.fase.sin();
        self.fase += self.paso;
        if self.fase >= TAU {
            self.fase -= TAU;
        }
        v
    }
}

/// f64 en [-1, 1] → entero de 32 bits (escala completa 2^31). A 32 bits el
/// error de redondeo queda ~−186 dBFS: no hace falta dither.
#[inline]
pub fn a_i32(v: f64) -> i32 {
    (v * 2_147_483_648.0).round().clamp(i32::MIN as f64, i32::MAX as f64) as i32
}

/// Llena frames entrelazados con el mismo valor en todos los canales
pub fn llenar_i32(tono: &mut Tono, destino: &mut [i32], canales: usize) {
    let canales = canales.max(1);
    for frame in destino.chunks_exact_mut(canales) {
        let v = a_i32(tono.siguiente());
        frame.fill(v);
    }
}

pub fn llenar_f32(tono: &mut Tono, destino: &mut [f32], canales: usize) {
    let canales = canales.max(1);
    for frame in destino.chunks_exact_mut(canales) {
        let v = tono.siguiente() as f32;
        frame.fill(v);
    }
}

/// Petición del experimento (lo que manda la app)
#[derive(Clone, Copy, Debug)]
pub struct PeticionExperimento {
    pub frecuencia: u32,
    pub formato: i32,
    pub rendimiento: i32,
    /// AAUDIO_CONTENT_TYPE_*; 0 = no se fija (AAudio usa MUSIC: no existe UNKNOWN en AAudio)
    pub contenido: i32,
    /// AAUDIO_SHARING_MODE_* (exclusivo = MMAP si Android lo concede; pide baja latencia)
    pub compartido: i32,
}

impl PeticionExperimento {
    /// Valida lo que llega por JNI. Solo se aceptan los formatos del experimento.
    pub fn desde(frecuencia: i32, formato: i32, rendimiento: i32, contenido: i32, compartido: i32) -> Result<Self, String> {
        if !(8_000..=768_000).contains(&frecuencia) {
            return Err(format!("Frecuencia fuera de rango: {frecuencia} Hz"));
        }
        if formato != FORMATO_I32 && formato != FORMATO_FLOTANTE {
            return Err(format!("Formato no previsto en el experimento: {}", texto_formato(formato)));
        }
        if ![RENDIMIENTO_NINGUNO, RENDIMIENTO_AHORRO, RENDIMIENTO_BAJA_LATENCIA].contains(&rendimiento) {
            return Err(format!("Modo de rendimiento no previsto: {rendimiento}"));
        }
        if contenido != 0 && contenido != CONTENIDO_MUSICA {
            return Err(format!("Tipo de contenido no previsto: {contenido}"));
        }
        if compartido != COMPARTIDO_COMPARTIDO && compartido != COMPARTIDO_EXCLUSIVO {
            return Err(format!("Modo compartido no previsto: {compartido}"));
        }
        Ok(Self { frecuencia: frecuencia as u32, formato, rendimiento, contenido, compartido })
    }
}

// ---------- Bitácora de aperturas (0.12.0, bloque 2b) ----------
//
// Cada apertura, cierre, reapertura, desconexión y espera del experimento, con la hora
// (epoch en ms, para cruzarla con las horas de dumpsys), la frecuencia y el deviceId.

use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};

const MAX_BITACORA: usize = 120;
static BITACORA: Mutex<Vec<serde_json::Value>> = Mutex::new(Vec::new());

fn ahora_ms() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0)
}

/// Anota un evento. Nunca falla (si el candado quedó envenenado, se usa igual).
pub fn anotar(evento: &str, mut datos: serde_json::Value) {
    if !datos.is_object() {
        datos = serde_json::json!({});
    }
    datos["ms"] = ahora_ms().into();
    datos["evento"] = evento.into();
    datos["origen"] = "CORE".into();
    let mut b = BITACORA.lock().unwrap_or_else(|e| e.into_inner());
    b.push(datos);
    let sobran = b.len().saturating_sub(MAX_BITACORA);
    if sobran > 0 {
        b.drain(..sobran);
    }
}

pub fn bitacora() -> serde_json::Value {
    serde_json::Value::Array(BITACORA.lock().unwrap_or_else(|e| e.into_inner()).clone())
}

/// Android libera una salida directa DESPUÉS de que el flujo se cierra (en el G8, el hilo DIRECT
/// se cerró 614 ms después de pedir la apertura siguiente). Como direct_pcm admite una sola salida
/// abierta, abrir antes manda el flujo nuevo al mezclador. Margen: 1 s.
pub const ESPERA_LIBERACION_MS: u64 = 1_000;

/// Cuánto esperar antes de abrir: solo si el flujo anterior o el nuevo pasan de 192 kHz
/// (los que pueden ocupar una salida directa) y el cierre fue hace menos de la espera.
pub fn espera_necesaria(ms_desde_cierre: Option<u64>, frecuencia_anterior: u32, frecuencia_nueva: u32) -> u64 {
    let Some(desde) = ms_desde_cierre else { return 0 };
    let directa = frecuencia_anterior > 192_000 || frecuencia_nueva > 192_000;
    if directa && desde < ESPERA_LIBERACION_MS { ESPERA_LIBERACION_MS - desde } else { 0 }
}

#[cfg(target_os = "android")]
pub use android::{detener, estado, iniciar, pausar};

/// En la PC no hay AAudio: el experimento solo existe en el teléfono
#[cfg(not(target_os = "android"))]
pub fn iniciar(_p: PeticionExperimento) -> serde_json::Value {
    serde_json::json!({"error": {"codigo": "SOLO_ANDROID", "mensaje": "El experimento de salida solo corre en Android"}})
}
#[cfg(not(target_os = "android"))]
pub fn detener() {}
#[cfg(not(target_os = "android"))]
pub fn pausar(_pausa: bool) -> bool { false }
#[cfg(not(target_os = "android"))]
pub fn estado() -> serde_json::Value {
    serde_json::json!({"activo": false})
}

#[cfg(target_os = "android")]
mod android {
    use std::cell::UnsafeCell;
    use std::ffi::{c_void, CStr};
    use std::sync::atomic::{AtomicI32, AtomicU64, Ordering::Relaxed};
    use std::sync::Mutex;
    use std::time::Instant;

    use ndk_sys as ffi;
    use serde_json::{json, Value};

    use super::*;

    /// Lo que comparte el callback con el resto. El tono solo lo toca el callback.
    struct DatosCallback {
        tono: UnsafeCell<Tono>,
        formato: i32,
        canales: usize,
        frames: AtomicU64,
        callbacks: AtomicU64,
        error: AtomicI32,
        /// Para la bitácora del callback de error
        frecuencia: u32,
        apertura: u64,
    }

    struct Experimento {
        flujo: *mut ffi::AAudioStream,
        datos: *mut DatosCallback,
        inicio: Instant,
        info: Value,
        frecuencia: u32,
        sesion: Option<i32>,
        apertura: u64,
        pausado: bool,
    }

    /// Último cierre (para esperar a que Android libere una salida directa)
    static ULTIMO_CIERRE: Mutex<Option<(Instant, u32)>> = Mutex::new(None);
    /// Número de apertura (1, 2, 3…) desde que arrancó la app
    static APERTURAS: AtomicU64 = AtomicU64::new(0);

    // El flujo y los datos se usan solo bajo el Mutex (y el callback, por AAudio)
    unsafe impl Send for Experimento {}

    impl Drop for Experimento {
        fn drop(&mut self) {
            let t = Instant::now();
            let dispositivo = unsafe { ffi::AAudioStream_getDeviceId(self.flujo) };
            unsafe {
                ffi::AAudioStream_requestStop(self.flujo);
                // close espera a que termine el callback: después ya se pueden soltar los datos
                ffi::AAudioStream_close(self.flujo);
                drop(Box::from_raw(self.datos));
            }
            *ULTIMO_CIERRE.lock().unwrap_or_else(|e| e.into_inner()) = Some((Instant::now(), self.frecuencia));
            anotar("CERRADO", json!({
                "apertura": self.apertura,
                "frecuencia": self.frecuencia,
                "dispositivo_id": dispositivo,
                "sesion": self.sesion,
                "ms_cerrar": t.elapsed().as_millis() as u64,
                "segundos_abierto": self.inicio.elapsed().as_secs_f64(),
                "nota": "AAudio cerró el flujo; Android libera la salida (DIRECT) un poco después",
            }));
        }
    }

    static ACTUAL: Mutex<Option<Experimento>> = Mutex::new(None);

    unsafe extern "C" fn al_pedir_datos(
        _flujo: *mut ffi::AAudioStream,
        usuario: *mut c_void,
        audio: *mut c_void,
        num_frames: i32,
    ) -> ffi::aaudio_data_callback_result_t {
        let d = &*(usuario as *const DatosCallback);
        let frames = num_frames.max(0) as usize;
        let muestras = frames * d.canales;
        // SAFETY: solo este callback toca el tono; AAudio entrega num_frames × canales
        // muestras del formato que se aceptó (se comprobó al abrir)
        let tono = &mut *d.tono.get();
        if d.formato == FORMATO_I32 {
            llenar_i32(tono, std::slice::from_raw_parts_mut(audio as *mut i32, muestras), d.canales);
        } else {
            llenar_f32(tono, std::slice::from_raw_parts_mut(audio as *mut f32, muestras), d.canales);
        }
        d.frames.fetch_add(frames as u64, Relaxed);
        d.callbacks.fetch_add(1, Relaxed);
        0 // AAUDIO_CALLBACK_RESULT_CONTINUE
    }

    unsafe extern "C" fn al_fallar(flujo: *mut ffi::AAudioStream, usuario: *mut c_void, error: ffi::aaudio_result_t) {
        // Hilo propio de AAudio (no el de audio): se puede anotar. Cerrar aquí está prohibido;
        // el experimento NO reabre por su cuenta (eso lo decide el motor en otro bloque)
        let d = &*(usuario as *const DatosCallback);
        d.error.store(error, Relaxed);
        anotar(if error == ERROR_DESCONECTADO { "DESCONECTADO" } else { "ERROR_FLUJO" }, json!({
            "apertura": d.apertura,
            "frecuencia": d.frecuencia,
            "dispositivo_id": ffi::AAudioStream_getDeviceId(flujo),
            "codigo": error,
            "detalle": texto_resultado(error),
        }));
    }

    fn texto_resultado(r: i32) -> String {
        unsafe {
            let p = ffi::AAudio_convertResultToText(r);
            if p.is_null() {
                format!("{r}")
            } else {
                format!("{} ({r})", CStr::from_ptr(p).to_string_lossy())
            }
        }
    }

    /// Busca una función de libaaudio que puede no existir en este Android
    unsafe fn simbolo(nombre: &CStr) -> *mut c_void {
        libc::dlsym(libc::RTLD_DEFAULT, nombre.as_ptr())
    }

    type FijarEntero = unsafe extern "C" fn(*mut ffi::AAudioStreamBuilder, i32);
    type LeerEntero = unsafe extern "C" fn(*mut ffi::AAudioStream) -> i32;

    unsafe fn fijar(constructor: *mut ffi::AAudioStreamBuilder, nombre: &CStr, valor: i32) -> bool {
        let f = simbolo(nombre);
        if f.is_null() {
            return false;
        }
        let f: FijarEntero = std::mem::transmute(f);
        f(constructor, valor);
        true
    }

    unsafe fn leer(flujo: *mut ffi::AAudioStream, nombre: &CStr) -> Option<i32> {
        let f = simbolo(nombre);
        if f.is_null() {
            return None;
        }
        let f: LeerEntero = std::mem::transmute(f);
        Some(f(flujo))
    }

    fn error(codigo: &str, mensaje: String) -> Value {
        json!({"error": {"codigo": codigo, "mensaje": mensaje}})
    }

    pub fn iniciar(p: PeticionExperimento) -> Value {
        let apertura = APERTURAS.fetch_add(1, Relaxed) + 1;
        // Si había un flujo abierto, esto es una reapertura: se cierra antes (queda en la bitácora)
        let habia = ACTUAL.lock().unwrap_or_else(|e| e.into_inner()).as_ref()
            .map(|e| (e.apertura, e.frecuencia));
        if let Some((anterior, frecuencia)) = habia {
            anotar("REAPERTURA", json!({"apertura": apertura, "cierra_apertura": anterior, "frecuencia_anterior": frecuencia}));
        }
        detener();
        // Esperar a que Android libere la salida directa del flujo anterior
        let cierre = *ULTIMO_CIERRE.lock().unwrap_or_else(|e| e.into_inner());
        let espera = espera_necesaria(
            cierre.map(|(t, _)| t.elapsed().as_millis() as u64),
            cierre.map(|(_, f)| f).unwrap_or(0),
            p.frecuencia,
        );
        if espera > 0 {
            anotar("ESPERA", json!({
                "apertura": apertura, "espera_ms": espera, "frecuencia": p.frecuencia,
                "motivo": "El flujo anterior se cerró hace poco: Android aún puede tener ocupada la salida directa",
            }));
            std::thread::sleep(std::time::Duration::from_millis(espera));
        }
        anotar("APERTURA_PEDIDA", json!({
            "apertura": apertura,
            "frecuencia": p.frecuencia,
            "formato": texto_formato(p.formato),
            "rendimiento": texto_rendimiento(p.rendimiento),
            "modo_compartido": texto_compartido(p.compartido),
        }));
        let canales = 2usize;
        let datos = Box::into_raw(Box::new(DatosCallback {
            tono: UnsafeCell::new(Tono::nuevo(p.frecuencia)),
            formato: p.formato,
            canales,
            frames: AtomicU64::new(0),
            callbacks: AtomicU64::new(0),
            error: AtomicI32::new(0),
            frecuencia: p.frecuencia,
            apertura,
        }));
        let soltar_datos = || unsafe { drop(Box::from_raw(datos)) };

        unsafe {
            let mut constructor: *mut ffi::AAudioStreamBuilder = std::ptr::null_mut();
            let r = ffi::AAudio_createStreamBuilder(&mut constructor);
            if r != 0 || constructor.is_null() {
                soltar_datos();
                return error("AAUDIO_NO_DISPONIBLE", format!("No se pudo crear el constructor: {}", texto_resultado(r)));
            }
            ffi::AAudioStreamBuilder_setDirection(constructor, ffi::AAUDIO_DIRECTION_OUTPUT as i32);
            ffi::AAudioStreamBuilder_setFormat(constructor, p.formato);
            ffi::AAudioStreamBuilder_setSampleRate(constructor, p.frecuencia as i32);
            ffi::AAudioStreamBuilder_setChannelCount(constructor, canales as i32);
            ffi::AAudioStreamBuilder_setSharingMode(constructor, p.compartido);
            ffi::AAudioStreamBuilder_setPerformanceMode(constructor, p.rendimiento);
            // API 28: uso y contenido (regla 1) y una sesión propia para hallar la pista en el dump
            let uso_fijado = fijar(constructor, c"AAudioStreamBuilder_setUsage", USO_MEDIA);
            // contenido 0: no se llama (AAudio lo toma como MUSIC; UNKNOWN no existe en AAudio)
            let contenido_fijado = p.contenido == 0
                || fijar(constructor, c"AAudioStreamBuilder_setContentType", p.contenido);
            let sesion_pedida = fijar(constructor, c"AAudioStreamBuilder_setSessionId", 0 /* ALLOCATE */);
            ffi::AAudioStreamBuilder_setDataCallback(constructor, Some(al_pedir_datos), datos as *mut c_void);
            ffi::AAudioStreamBuilder_setErrorCallback(constructor, Some(al_fallar), datos as *mut c_void);

            let mut flujo: *mut ffi::AAudioStream = std::ptr::null_mut();
            let r = ffi::AAudioStreamBuilder_openStream(constructor, &mut flujo);
            ffi::AAudioStreamBuilder_delete(constructor);
            if r != 0 || flujo.is_null() {
                soltar_datos();
                anotar("RECHAZADO", json!({"apertura": apertura, "frecuencia": p.frecuencia, "detalle": texto_resultado(r)}));
                return error(
                    "FLUJO_NO_ABIERTO",
                    format!(
                        "Android rechazó {} a {} Hz ({}): {}",
                        texto_formato(p.formato), p.frecuencia, texto_rendimiento(p.rendimiento), texto_resultado(r)
                    ),
                );
            }

            let frecuencia = ffi::AAudioStream_getSampleRate(flujo);
            let formato = ffi::AAudioStream_getFormat(flujo);
            let canales_aceptados = ffi::AAudioStream_getChannelCount(flujo);
            let mut notas: Vec<String> = vec![];
            // El callback escribe en el formato pedido: si Android aceptó otro, no se arranca
            if formato != p.formato || canales_aceptados != canales as i32 {
                ffi::AAudioStream_close(flujo);
                soltar_datos();
                anotar("RECHAZADO", json!({"apertura": apertura, "frecuencia": frecuencia, "detalle": "formato o canales distintos de lo pedido"}));
                return error(
                    "FORMATO_NO_ACEPTADO",
                    format!(
                        "Se pidió {} estéreo y AAudio aceptó {} con {} canales",
                        texto_formato(p.formato), texto_formato(formato), canales_aceptados
                    ),
                );
            }
            if frecuencia != p.frecuencia as i32 {
                notas.push(format!("Se pidieron {} Hz y AAudio aceptó {frecuencia} Hz: el tono se genera a esa frecuencia", p.frecuencia));
                (*(*datos).tono.get()) = Tono::nuevo(frecuencia.max(1) as u32);
            }
            if p.contenido == 0 {
                notas.push("AAudio no tiene contenido UNKNOWN: sin fijarlo, Android usa MUSIC".into());
            }
            if p.compartido == COMPARTIDO_EXCLUSIVO && ffi::AAudioStream_getSharingMode(flujo) != COMPARTIDO_EXCLUSIVO {
                notas.push("Se pidió modo exclusivo (MMAP) y Android lo negó: va compartido".into());
            }
            if !uso_fijado || !contenido_fijado {
                notas.push("Android anterior a 9: no se pudo fijar el uso MEDIA ni el contenido MUSICA".into());
            }

            let sesion = if sesion_pedida { leer(flujo, c"AAudioStream_getSessionId") } else { None };
            anotar("ABIERTO", json!({
                "apertura": apertura,
                "frecuencia": frecuencia,
                "dispositivo_id": ffi::AAudioStream_getDeviceId(flujo),
                "sesion": sesion,
                "rendimiento": texto_rendimiento(ffi::AAudioStream_getPerformanceMode(flujo)),
                "frames_por_rafaga": ffi::AAudioStream_getFramesPerBurst(flujo),
                "capacidad_bufer_frames": ffi::AAudioStream_getBufferCapacityInFrames(flujo),
            }));
            let r = ffi::AAudioStream_requestStart(flujo);
            if r != 0 {
                ffi::AAudioStream_close(flujo);
                soltar_datos();
                anotar("RECHAZADO", json!({"apertura": apertura, "frecuencia": frecuencia, "detalle": format!("requestStart: {}", texto_resultado(r))}));
                return error("FLUJO_NO_INICIADO", format!("AAudio no pudo iniciar el flujo: {}", texto_resultado(r)));
            }

            let info = json!({
                "api": "AAUDIO",
                "pid": std::process::id(),
                "solicitado": {
                    "frecuencia": p.frecuencia,
                    "formato": texto_formato(p.formato),
                    "canales": canales,
                    "rendimiento": texto_rendimiento(p.rendimiento),
                    "modo_compartido": texto_compartido(p.compartido),
                    "uso": if uso_fijado { Value::from("MEDIA") } else { Value::Null },
                    "contenido": if p.contenido == 0 { Value::from("SIN_FIJAR") } else if contenido_fijado { Value::from(texto_contenido(p.contenido)) } else { Value::Null },
                },
                "aceptado": {
                    "frecuencia": frecuencia,
                    "formato": texto_formato(formato),
                    "canales": canales_aceptados,
                    "rendimiento": texto_rendimiento(ffi::AAudioStream_getPerformanceMode(flujo)),
                    "modo_compartido": texto_compartido(ffi::AAudioStream_getSharingMode(flujo)),
                    "uso": leer(flujo, c"AAudioStream_getUsage").map(texto_uso),
                    "contenido": leer(flujo, c"AAudioStream_getContentType").map(texto_contenido),
                    "sesion_audio": sesion,
                    "dispositivo_id": ffi::AAudioStream_getDeviceId(flujo),
                    "frames_por_rafaga": ffi::AAudioStream_getFramesPerBurst(flujo),
                    "capacidad_bufer_frames": ffi::AAudioStream_getBufferCapacityInFrames(flujo),
                    "tamano_bufer_frames": ffi::AAudioStream_getBufferSizeInFrames(flujo),
                },
                "senal": {"tono_hz": TONO_HZ, "nivel_dbfs": -20.0},
                "apertura": apertura,
                "espera_ms": espera,
                "notas": notas,
            });
            anotar("INICIADO", json!({"apertura": apertura, "frecuencia": frecuencia}));

            // Aunque el candado esté envenenado, el flujo queda guardado (si no, nadie lo cerraría)
            *ACTUAL.lock().unwrap_or_else(|e| e.into_inner()) = Some(Experimento {
                flujo, datos, inicio: Instant::now(), info: info.clone(), frecuencia: frecuencia.max(0) as u32, sesion, apertura, pausado: false,
            });
            info
        }
    }

    pub fn detener() {
        let anterior = ACTUAL.lock().unwrap_or_else(|e| e.into_inner()).take();
        drop(anterior); // Drop: detiene, cierra, suelta los datos y lo anota
    }

    /// Pausa o reanuda el flujo del experimento (la misma barra del Laboratorio que pausa el motor).
    /// false si no hay flujo o AAudio lo rechazó (queda en la bitácora).
    pub fn pausar(pausa: bool) -> bool {
        let mut a = ACTUAL.lock().unwrap_or_else(|e| e.into_inner());
        let Some(e) = a.as_mut() else { return false };
        if e.pausado == pausa {
            return true;
        }
        let r = unsafe {
            if pausa { ffi::AAudioStream_requestPause(e.flujo) } else { ffi::AAudioStream_requestStart(e.flujo) }
        };
        let datos = json!({
            "apertura": e.apertura,
            "frecuencia": e.frecuencia,
            "dispositivo_id": unsafe { ffi::AAudioStream_getDeviceId(e.flujo) },
        });
        if r == 0 {
            e.pausado = pausa;
            anotar(if pausa { "PAUSA" } else { "REANUDA" }, datos);
            true
        } else {
            let mut datos = datos;
            datos["detalle"] = texto_resultado(r).into();
            anotar(if pausa { "PAUSA_RECHAZADA" } else { "REANUDA_RECHAZADA" }, datos);
            false
        }
    }

    pub fn estado() -> Value {
        let a = ACTUAL.lock().unwrap_or_else(|e| e.into_inner());
        let Some(e) = a.as_ref() else { return json!({"activo": false}) };
        unsafe {
            let d = &*e.datos;
            let error = d.error.load(Relaxed);
            json!({
                "activo": true,
                "pausado": e.pausado,
                "segundos": e.inicio.elapsed().as_secs_f64(),
                "estado_flujo": ffi::AAudioStream_getState(e.flujo),
                "frames": d.frames.load(Relaxed),
                "callbacks": d.callbacks.load(Relaxed),
                "subdesbordamientos": ffi::AAudioStream_getXRunCount(e.flujo),
                "dispositivo_id": ffi::AAudioStream_getDeviceId(e.flujo),
                "error": if error == 0 { Value::Null } else if error == ERROR_DESCONECTADO {
                    Value::from("DESCONECTADO: cambió el dispositivo de salida")
                } else {
                    Value::from(texto_resultado(error))
                },
                "info": e.info,
            })
        }
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    #[test]
    fn espera_solo_tras_cerrar_una_salida_que_puede_ser_directa() {
        // Sin cierre previo: no se espera
        assert_eq!(espera_necesaria(None, 0, 384_000), 0);
        // Caso del G8: 352.8 kHz cerrado hace 50 ms y se pide 384 kHz
        assert_eq!(espera_necesaria(Some(50), 352_800, 384_000), ESPERA_LIBERACION_MS - 50);
        // Solo el nuevo es alto
        assert_eq!(espera_necesaria(Some(200), 48_000, 384_000), ESPERA_LIBERACION_MS - 200);
        // Ya pasó el tiempo
        assert_eq!(espera_necesaria(Some(1_500), 384_000, 384_000), 0);
        // Mezclador a mezclador: no hace falta
        assert_eq!(espera_necesaria(Some(10), 48_000, 96_000), 0);
    }

    #[test]
    fn bitacora_anota_con_hora_y_se_limita() {
        for i in 0..(MAX_BITACORA + 5) {
            anotar("PRUEBA", serde_json::json!({"i": i, "frecuencia": 384_000}));
        }
        let b = bitacora();
        let lista = b.as_array().unwrap();
        assert!(lista.len() <= MAX_BITACORA);
        let ultimo = lista.last().unwrap();
        assert_eq!(ultimo["evento"], "PRUEBA");
        assert_eq!(ultimo["i"], MAX_BITACORA + 4);
        assert!(ultimo["ms"].as_u64().unwrap() > 1_600_000_000_000);
    }

    #[test]
    fn a_i32_escala_y_satura() {
        assert_eq!(a_i32(0.0), 0);
        assert_eq!(a_i32(1.0), i32::MAX);
        assert_eq!(a_i32(-1.0), i32::MIN);
        assert_eq!(a_i32(2.0), i32::MAX);
        assert_eq!(a_i32(0.5), 1 << 30);
    }

    #[test]
    fn tono_sube_suave_y_respeta_nivel() {
        let fs = 96_000;
        let mut t = Tono::nuevo(fs);
        let rampa = (RAMPA_MS / 1000.0 * fs as f64) as usize;
        let mut maximo_rampa: f64 = 0.0;
        for _ in 0..rampa / 10 {
            maximo_rampa = maximo_rampa.max(t.siguiente().abs());
        }
        assert!(maximo_rampa < TONO_AMPLITUD * 0.11, "la rampa empieza baja: {maximo_rampa}");
        for _ in 0..rampa {
            t.siguiente();
        }
        let maximo = (0..fs).map(|_| t.siguiente().abs()).fold(0.0, f64::max);
        assert!((maximo - TONO_AMPLITUD).abs() < 1e-6, "pico a −20 dBFS: {maximo}");
    }

    #[test]
    fn tono_tiene_la_frecuencia_correcta() {
        // Cruces por cero ascendentes en 1 s = 440
        let fs = 44_100;
        let mut t = Tono::nuevo(fs);
        let muestras: Vec<f64> = (0..fs).map(|_| t.siguiente()).collect();
        let cruces = muestras.windows(2).filter(|w| w[0] < 0.0 && w[1] >= 0.0).count();
        assert!((cruces as i64 - 440).abs() <= 1, "cruces: {cruces}");
    }

    #[test]
    fn llenar_i32_copia_en_ambos_canales() {
        let mut t = Tono::nuevo(48_000);
        let mut d = vec![0i32; 2 * 4800];
        llenar_i32(&mut t, &mut d, 2);
        assert!(d.chunks_exact(2).all(|f| f[0] == f[1]));
        assert!(d.iter().any(|&v| v != 0));
        let pico = d.iter().map(|v| (*v as i64).abs()).max().unwrap();
        assert!(pico <= (TONO_AMPLITUD * 2_147_483_648.0) as i64 + 1);
    }

    #[test]
    fn llenar_f32_y_i32_dan_la_misma_senal() {
        let mut a = Tono::nuevo(96_000);
        let mut b = Tono::nuevo(96_000);
        let mut fi = vec![0i32; 2 * 1000];
        let mut ff = vec![0f32; 2 * 1000];
        llenar_i32(&mut a, &mut fi, 2);
        llenar_f32(&mut b, &mut ff, 2);
        for (i, f) in fi.iter().zip(&ff) {
            assert!((*i as f64 / 2_147_483_648.0 - *f as f64).abs() < 1e-6);
        }
    }

    #[test]
    fn peticion_valida_lo_que_llega_por_jni() {
        let m = CONTENIDO_MUSICA;
        let c = COMPARTIDO_COMPARTIDO;
        assert!(PeticionExperimento::desde(96_000, FORMATO_I32, RENDIMIENTO_NINGUNO, m, c).is_ok());
        assert!(PeticionExperimento::desde(44_100, FORMATO_FLOTANTE, RENDIMIENTO_BAJA_LATENCIA, m, c).is_ok());
        assert!(PeticionExperimento::desde(352_800, FORMATO_I32, RENDIMIENTO_NINGUNO, 0, c).is_ok());
        assert!(PeticionExperimento::desde(384_000, FORMATO_I32, RENDIMIENTO_BAJA_LATENCIA, m, COMPARTIDO_EXCLUSIVO).is_ok());
        assert!(PeticionExperimento::desde(0, FORMATO_I32, RENDIMIENTO_NINGUNO, m, c).is_err());
        assert!(PeticionExperimento::desde(96_000, FORMATO_I16, RENDIMIENTO_NINGUNO, m, c).is_err());
        assert!(PeticionExperimento::desde(96_000, FORMATO_I32, 99, m, c).is_err());
        assert!(PeticionExperimento::desde(96_000, FORMATO_I32, RENDIMIENTO_NINGUNO, 3, c).is_err());
        assert!(PeticionExperimento::desde(96_000, FORMATO_I32, RENDIMIENTO_NINGUNO, m, 7).is_err());
    }
}
