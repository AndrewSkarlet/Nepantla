//! La salida de la consola: un flujo de AAudio propio, el más corto que dé el teléfono, sin búfer del motor delante.

use std::ffi::c_void;
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::time::Instant;

use super::mezclador::Mezclador;
use crate::contratos::ErrorMotor;
use crate::salida::aaudio_ffi::{self as af, ffi};
use crate::salida::codigos::{COMPARTIDO_COMPARTIDO, FORMATO_FLOTANTE, RENDIMIENTO_BAJA_LATENCIA};

struct Datos {
    mezclador: Mezclador,
    fallo: AtomicBool,
}

pub struct Salida {
    flujo: *mut ffi::AAudioStream,
    datos: *mut Datos,
    pub rafaga: i32,
    pub bufer: i32,
}

// SAFETY: fuera del callback solo la usa quien tiene el candado de la consola (jni.rs)
unsafe impl Send for Salida {}

unsafe extern "C" fn al_pedir(_f: *mut ffi::AAudioStream, usuario: *mut c_void, audio: *mut c_void, frames: i32) -> ffi::aaudio_data_callback_result_t {
    let n = frames.max(0) as usize * 2;
    // SAFETY: el flujo se abrió en float y estéreo (se comprobó), y nadie más toca los datos mientras vive
    let salida = std::slice::from_raw_parts_mut(audio as *mut f32, n);
    let datos = usuario as *mut Datos;
    if (*datos).fallo.load(Relaxed) {
        salida.fill(0.0);
        return 0;
    }
    // Un pánico no puede cruzar a C: silencio, y la consola lo dice
    let bien = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let m = &mut (*datos).mezclador;
        let t = Instant::now();
        m.llenar(salida);
        if frames > 0 { m.anotar_carga(t.elapsed().as_secs_f64() * m.fs as f64 / frames as f64); }
    })).is_ok();
    if !bien {
        std::slice::from_raw_parts_mut(audio as *mut f32, n).fill(0.0);
        (*datos).fallo.store(true, Relaxed);
    }
    0 // AAUDIO_CALLBACK_RESULT_CONTINUE
}

unsafe extern "C" fn al_fallar(_f: *mut ffi::AAudioStream, usuario: *mut c_void, _error: ffi::aaudio_result_t) {
    // SAFETY: solo se marca un atómico. La referencia es a ese campo, no a todo: el callback de datos puede estar usando el resto
    (*std::ptr::addr_of!((*(usuario as *mut Datos)).fallo)).store(true, Relaxed);
}

impl Salida {
    /// Si no se puede abrir, devuelve también el mezclador para intentarlo otra vez
    pub fn abrir(mezclador: Mezclador) -> Result<Self, (ErrorMotor, Mezclador)> {
        let fs = mezclador.fs as i32;
        let datos = Box::into_raw(Box::new(Datos { mezclador, fallo: AtomicBool::new(false) }));
        // SAFETY: AAudio en crudo. `datos` se recupera solo cuando ya no hay flujo que lo use
        unsafe {
            let mal = |codigo, texto: String| (ErrorMotor::fatal(codigo, texto), Box::from_raw(datos).mezclador);
            let mut c: *mut ffi::AAudioStreamBuilder = std::ptr::null_mut();
            let r = ffi::AAudio_createStreamBuilder(&mut c);
            if r != 0 || c.is_null() { return Err(mal("AAUDIO_NO_DISPONIBLE", af::texto_resultado(r))); }
            ffi::AAudioStreamBuilder_setDirection(c, ffi::AAUDIO_DIRECTION_OUTPUT as i32);
            ffi::AAudioStreamBuilder_setFormat(c, FORMATO_FLOTANTE);
            ffi::AAudioStreamBuilder_setChannelCount(c, 2);
            ffi::AAudioStreamBuilder_setSampleRate(c, fs);
            ffi::AAudioStreamBuilder_setPerformanceMode(c, RENDIMIENTO_BAJA_LATENCIA);
            ffi::AAudioStreamBuilder_setSharingMode(c, COMPARTIDO_COMPARTIDO);
            af::fijar_media_musica(c);
            ffi::AAudioStreamBuilder_setDataCallback(c, Some(al_pedir), datos as *mut c_void);
            ffi::AAudioStreamBuilder_setErrorCallback(c, Some(al_fallar), datos as *mut c_void);
            let mut flujo: *mut ffi::AAudioStream = std::ptr::null_mut();
            let r = ffi::AAudioStreamBuilder_openStream(c, &mut flujo);
            ffi::AAudioStreamBuilder_delete(c);
            if r != 0 || flujo.is_null() { return Err(mal("FLUJO_NO_ABIERTO", af::texto_resultado(r))); }
            if ffi::AAudioStream_getFormat(flujo) != FORMATO_FLOTANTE || ffi::AAudioStream_getChannelCount(flujo) != 2 || ffi::AAudioStream_getSampleRate(flujo) != fs {
                ffi::AAudioStream_close(flujo);
                return Err(mal("FLUJO_DISTINTO", "Android abrió la salida con otro formato".into()));
            }
            let rafaga = ffi::AAudioStream_getFramesPerBurst(flujo);
            // Dos ráfagas: una suena mientras se calcula la otra. Lo mínimo que aguanta sin cortes
            ffi::AAudioStream_setBufferSizeInFrames(flujo, rafaga * 2);
            let bufer = ffi::AAudioStream_getBufferSizeInFrames(flujo);
            let r = ffi::AAudioStream_requestStart(flujo);
            if r != 0 {
                ffi::AAudioStream_close(flujo);
                return Err(mal("FLUJO_NO_INICIADO", af::texto_resultado(r)));
            }
            Ok(Self { flujo, datos, rafaga, bufer })
        }
    }

    pub fn fallo(&self) -> bool {
        // SAFETY: solo ese campo, que es atómico
        unsafe { (*std::ptr::addr_of!((*self.datos).fallo)).load(Relaxed) }
    }

    pub fn cortes(&self) -> i32 {
        // SAFETY: el flujo vive hasta `cerrar` o el Drop
        unsafe { ffi::AAudioStream_getXRunCount(self.flujo) }
    }

    /// Cierra el flujo y devuelve el mezclador, con sus canciones, para abrir otro
    pub fn cerrar(self) -> Mezclador {
        let s = std::mem::ManuallyDrop::new(self);
        // SAFETY: después de `close` ya no hay callbacks, y el Drop no se ejecuta
        unsafe { s.soltar().mezclador }
    }

    unsafe fn soltar(&self) -> Box<Datos> {
        ffi::AAudioStream_requestStop(self.flujo);
        ffi::AAudioStream_close(self.flujo);
        Box::from_raw(self.datos)
    }
}

impl Drop for Salida {
    fn drop(&mut self) {
        // SAFETY: es la única vez que se sueltan
        drop(unsafe { self.soltar() });
    }
}
