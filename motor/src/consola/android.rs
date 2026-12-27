//! La salida de la consola: un flujo de AAudio propio, el más corto que dé el teléfono, sin búfer del motor delante.

use std::ffi::c_void;
use std::time::Instant;

use super::datos::Datos;
use super::mezclador::Mezclador;
use crate::contratos::ErrorMotor;
use crate::salida::aaudio_ffi::{self as af, ffi};
use crate::salida::codigos::{COMPARTIDO_COMPARTIDO, FORMATO_FLOTANTE, RENDIMIENTO_BAJA_LATENCIA};
use crate::salida::{Retirados, ESPERA_ANTES_DE_CERRAR};

/// El aviso de desconexión llega en otro hilo y `close` no lo espera: al quitar los audífonos podía leer memoria ya liberada, y
/// eso cierra la app. Pesan unos bytes: el mezclador, con sus canciones, se quita antes
static RETIRADOS: Retirados<DatosRetirados> = Retirados::nuevo();

struct DatosRetirados(*const Datos);

// SAFETY: ya nadie más es dueño de esos datos; un callback atrasado solo los lee, y Datos se puede compartir entre hilos
unsafe impl Send for DatosRetirados {}

impl Drop for DatosRetirados {
    fn drop(&mut self) {
        // SAFETY: salió de Box::into_raw en `abrir`, y solo se suelta aquí
        drop(unsafe { Box::from_raw(self.0 as *mut Datos) });
    }
}

pub struct Salida {
    flujo: *mut ffi::AAudioStream,
    /// De `Box::into_raw`: solo se leen, y pasan a RETIRADOS al cerrar
    datos: *const Datos,
    pub rafaga: i32,
    pub bufer: i32,
}

// SAFETY: fuera del callback solo la usa quien tiene el candado de la consola (jni.rs)
unsafe impl Send for Salida {}

unsafe extern "C" fn al_pedir(_f: *mut ffi::AAudioStream, usuario: *mut c_void, audio: *mut c_void, frames: i32) -> ffi::aaudio_data_callback_result_t {
    // SAFETY: el flujo se abrió en float y estéreo (se comprobó), y los datos duran más que él (RETIRADOS)
    let (salida, datos) = (std::slice::from_raw_parts_mut(audio as *mut f32, frames.max(0) as usize * 2), &*(usuario as *const Datos));
    datos.llenar(salida);
    0 // AAUDIO_CALLBACK_RESULT_CONTINUE
}

unsafe extern "C" fn al_fallar(_f: *mut ffi::AAudioStream, usuario: *mut c_void, _error: ffi::aaudio_result_t) {
    // SAFETY: los datos duran más que el flujo (RETIRADOS)
    (*(usuario as *const Datos)).marcar_fallo();
}

/// Ya no hay flujo que use los datos, pero un callback atrasado todavía puede leerlos
///
/// SAFETY: `datos` salió de `Box::into_raw` en `abrir`, y se llama una sola vez
unsafe fn retirar(datos: *const Datos) -> Mezclador {
    let mezclador = (*datos).quitar().expect("solo se quita aquí");
    RETIRADOS.retirar(DatosRetirados(datos), Instant::now());
    mezclador
}

impl Salida {
    /// Si no se puede abrir, devuelve también el mezclador para intentarlo otra vez
    pub fn abrir(mezclador: Mezclador) -> Result<Self, (ErrorMotor, Mezclador)> {
        let fs = mezclador.fs as i32;
        let datos = Box::into_raw(Box::new(Datos::nuevos(mezclador)));
        // SAFETY: AAudio en crudo. `datos` se recupera solo cuando ya no hay flujo que lo use
        unsafe {
            let mal = |codigo, texto: String| (ErrorMotor::fatal(codigo, texto), retirar(datos));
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
        // SAFETY: los datos viven hasta `cerrar` o el Drop
        unsafe { (*self.datos).fallo() }
    }

    pub fn cortes(&self) -> i32 {
        // SAFETY: el flujo vive hasta `cerrar` o el Drop
        unsafe { ffi::AAudioStream_getXRunCount(self.flujo) }
    }

    /// Cierra el flujo y devuelve el mezclador, con sus canciones, para abrir otro
    pub fn cerrar(self) -> Mezclador {
        let s = std::mem::ManuallyDrop::new(self);
        // SAFETY: el Drop no se ejecuta
        unsafe { s.soltar() }
    }

    unsafe fn soltar(&self) -> Mezclador {
        ffi::AAudioStream_requestStop(self.flujo);
        // Como en el reproductor (salida/aaudio.rs): puede llegar un callback justo después de parar
        std::thread::sleep(ESPERA_ANTES_DE_CERRAR);
        ffi::AAudioStream_close(self.flujo);
        retirar(self.datos)
    }
}

impl Drop for Salida {
    fn drop(&mut self) {
        // SAFETY: es la única vez que se sueltan
        drop(unsafe { self.soltar() });
    }
}
