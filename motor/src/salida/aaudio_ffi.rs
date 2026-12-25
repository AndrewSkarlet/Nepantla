//! Base de AAudio en crudo (ndk-sys) para el motor.
//!
//! El crate `ndk` 0.9 no conoce AAUDIO_FORMAT_PCM_I32 ni deja fijar el uso con
//! `api-level-26`, y sin uso explícito hay teléfonos que dejan las pistas de baja latencia
//! como USAGE_GAME. Las funciones de API 28 (uso, tipo de contenido, sesión) se buscan en
//! tiempo de ejecución: enlazarlas directo impediría cargar el motor en Android 8.

use std::ffi::{c_void, CStr};
use std::sync::OnceLock;

pub use ndk_sys as ffi;

use super::codigos::{CONTENIDO_MUSICA, USO_MEDIA};

pub fn texto_resultado(r: i32) -> String {
    unsafe {
        let p = ffi::AAudio_convertResultToText(r);
        if p.is_null() {
            format!("{r}")
        } else {
            format!("{} ({r})", CStr::from_ptr(p).to_string_lossy())
        }
    }
}

/// libaaudio.so abierta a mano (respaldo si RTLD_DEFAULT no la ve desde el espacio de la app)
fn biblioteca() -> *mut c_void {
    static H: OnceLock<usize> = OnceLock::new();
    *H.get_or_init(|| unsafe { libc::dlopen(c"libaaudio.so".as_ptr(), libc::RTLD_NOW) as usize }) as *mut c_void
}

/// Busca una función de libaaudio que puede no existir en este Android
///
/// # Safety
/// `nombre` debe ser un símbolo de AAudio; el puntero se transmuta a su firma real.
pub unsafe fn simbolo(nombre: &CStr) -> *mut c_void {
    let f = libc::dlsym(libc::RTLD_DEFAULT, nombre.as_ptr());
    if !f.is_null() {
        return f;
    }
    let h = biblioteca();
    if h.is_null() { std::ptr::null_mut() } else { libc::dlsym(h, nombre.as_ptr()) }
}

type FijarEntero = unsafe extern "C" fn(*mut ffi::AAudioStreamBuilder, i32);
type LeerEntero = unsafe extern "C" fn(*mut ffi::AAudioStream) -> i32;

/// Llama a `AAudioStreamBuilder_setX(constructor, valor)` si existe. false si no existe.
///
/// # Safety
/// `constructor` debe ser válido y `nombre` una función `(builder, int32)`.
pub unsafe fn fijar(constructor: *mut ffi::AAudioStreamBuilder, nombre: &CStr, valor: i32) -> bool {
    let f = simbolo(nombre);
    if f.is_null() {
        return false;
    }
    let f: FijarEntero = std::mem::transmute(f);
    f(constructor, valor);
    true
}

/// Llama a `AAudioStream_getX(flujo)` si existe
///
/// # Safety
/// `flujo` debe ser válido y `nombre` una función `(stream) -> int32`.
pub unsafe fn leer(flujo: *mut ffi::AAudioStream, nombre: &CStr) -> Option<i32> {
    let f = simbolo(nombre);
    if f.is_null() {
        return None;
    }
    let f: LeerEntero = std::mem::transmute(f);
    Some(f(flujo))
}

/// 0.25.0: lo que usa el hardware de este flujo. None en lo que este Android no tenga (antes del 14)
///
/// # Safety
/// `flujo` debe ser válido.
pub unsafe fn hardware(flujo: *mut ffi::AAudioStream) -> super::Hardware {
    super::Hardware::leer(|nombre| leer(flujo, nombre))
}

/// ¿El flujo va por MMAP (casi directo al hardware) o por AudioFlinger? Depende de la marca. La función no está en el
/// NDK, pero libaaudio la exporta y Oboe la usa igual. None si no existe
///
/// # Safety
/// `flujo` debe ser válido.
pub unsafe fn usa_mmap(flujo: *mut ffi::AAudioStream) -> Option<bool> {
    let f = simbolo(c"AAudioStream_isMMapUsed");
    if f.is_null() {
        return None;
    }
    let f: unsafe extern "C" fn(*mut ffi::AAudioStream) -> bool = std::mem::transmute(f);
    Some(f(flujo))
}

/// Regla 1: siempre USAGE_MEDIA + CONTENT_TYPE_MUSIC. Devuelve (uso fijado, contenido fijado).
///
/// # Safety
/// `constructor` debe ser válido.
pub unsafe fn fijar_media_musica(constructor: *mut ffi::AAudioStreamBuilder) -> (bool, bool) {
    (
        fijar(constructor, c"AAudioStreamBuilder_setUsage", USO_MEDIA),
        fijar(constructor, c"AAudioStreamBuilder_setContentType", CONTENIDO_MUSICA),
    )
}

/// Uso y contenido con que quedó el flujo (None si Android < 9)
///
/// # Safety
/// `flujo` debe ser válido.
pub unsafe fn uso_y_contenido(flujo: *mut ffi::AAudioStream) -> (Option<i32>, Option<i32>) {
    (leer(flujo, c"AAudioStream_getUsage"), leer(flujo, c"AAudioStream_getContentType"))
}
