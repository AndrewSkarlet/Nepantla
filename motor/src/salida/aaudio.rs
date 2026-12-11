//! AAudio directo con ndk-sys (sin el crate `ndk`). Pide y CONSULTA lo que Android
//! aceptó: frecuencia, formato, modo compartido, uso y contenido.
//!
//! Regla 1: todo flujo sale con USAGE_MEDIA + CONTENT_TYPE_MUSIC (sin fijarlo, el G8
//! dejaba las pistas de baja latencia como USAGE_GAME).
//! Formato: entero de 32 bits (0.12.0), el mismo del búfer del motor.

use std::cell::UnsafeCell;
use std::ffi::c_void;
use std::sync::atomic::Ordering::Relaxed;
use std::sync::Arc;

use ringbuf::HeapCons;

use super::aaudio_ffi::{self as af, ffi};
use super::codigos::*;
use super::{liberacion, llenar, Compartido, FlujoActivo, Peticion};
use crate::contratos::{ErrorMotor, InfoSalida};

/// Lo que comparte el callback de datos. El consumidor solo lo toca el callback.
struct DatosFlujo {
    consumidor: UnsafeCell<HeapCons<i32>>,
    compartido: Arc<Compartido>,
    canales: usize,
}

struct FlujoAAudio {
    flujo: *mut ffi::AAudioStream,
    datos: *mut DatosFlujo,
    frecuencia: u32,
}

impl FlujoActivo for FlujoAAudio {
    fn subdesbordamientos_backend(&self) -> Option<i32> {
        Some(unsafe { ffi::AAudioStream_getXRunCount(self.flujo) })
    }
    fn pausar_salida(&self) -> Result<(), String> {
        let r = unsafe { ffi::AAudioStream_requestPause(self.flujo) };
        if r == 0 { Ok(()) } else { Err(af::texto_resultado(r)) }
    }
    fn reanudar_salida(&self) -> Result<(), String> {
        let r = unsafe { ffi::AAudioStream_requestStart(self.flujo) };
        if r == 0 { Ok(()) } else { Err(af::texto_resultado(r)) }
    }
}

impl Drop for FlujoAAudio {
    fn drop(&mut self) {
        unsafe {
            ffi::AAudioStream_requestStop(self.flujo);
            // close espera a que termine el callback: después ya se pueden soltar los datos
            ffi::AAudioStream_close(self.flujo);
            drop(Box::from_raw(self.datos));
        }
        // Android libera la salida (DIRECT) un poco después: la próxima apertura lo respeta
        liberacion::registrar_cierre(self.frecuencia);
    }
}

unsafe extern "C" fn al_pedir_datos(
    _flujo: *mut ffi::AAudioStream,
    usuario: *mut c_void,
    audio: *mut c_void,
    num_frames: i32,
) -> ffi::aaudio_data_callback_result_t {
    let d = &*(usuario as *const DatosFlujo);
    // SAFETY: AAudio entrega num_frames × canales muestras del formato aceptado (se
    // comprobó al abrir) y solo este callback toca el consumidor
    let destino = std::slice::from_raw_parts_mut(audio as *mut i32, num_frames.max(0) as usize * d.canales);
    llenar(destino, &mut *d.consumidor.get(), &d.compartido);
    0 // AAUDIO_CALLBACK_RESULT_CONTINUE
}

unsafe extern "C" fn al_fallar(_flujo: *mut ffi::AAudioStream, usuario: *mut c_void, error: ffi::aaudio_result_t) {
    // Hilo de AAudio (no el de datos): solo se marca, la sesión lo reporta
    let d = &*(usuario as *const DatosFlujo);
    d.compartido.metricas.errores_salida.fetch_add(1, Relaxed);
    d.compartido.error_backend.store(if error == ERROR_DESCONECTADO { 1 } else { 2 }, Relaxed);
}

pub fn abrir(
    peticion: Peticion,
    consumidor: HeapCons<i32>,
    compartido: Arc<Compartido>,
) -> Result<(Box<dyn FlujoActivo>, InfoSalida), ErrorMotor> {
    let canales = peticion.canales.max(1) as usize;
    let datos = Box::into_raw(Box::new(DatosFlujo { consumidor: UnsafeCell::new(consumidor), compartido, canales }));
    let soltar = || unsafe { drop(Box::from_raw(datos)) };
    let formato_pedido = FORMATO_I32;
    // Directa: Ninguno (sin FAST). Mezclador: baja latencia (FAST, nunca deep_buffer)
    let rendimiento_pedido = peticion.rendimiento;

    unsafe {
        let mut constructor: *mut ffi::AAudioStreamBuilder = std::ptr::null_mut();
        let r = ffi::AAudio_createStreamBuilder(&mut constructor);
        if r != 0 || constructor.is_null() {
            soltar();
            return Err(ErrorMotor::fatal("AAUDIO_NO_DISPONIBLE", format!("No se pudo crear el constructor de AAudio: {}", af::texto_resultado(r))));
        }
        ffi::AAudioStreamBuilder_setDirection(constructor, ffi::AAUDIO_DIRECTION_OUTPUT as i32);
        ffi::AAudioStreamBuilder_setFormat(constructor, formato_pedido);
        ffi::AAudioStreamBuilder_setChannelCount(constructor, peticion.canales as i32);
        ffi::AAudioStreamBuilder_setSampleRate(constructor, peticion.frecuencia as i32);
        ffi::AAudioStreamBuilder_setPerformanceMode(constructor, rendimiento_pedido);
        ffi::AAudioStreamBuilder_setSharingMode(constructor, if peticion.exclusivo { COMPARTIDO_EXCLUSIVO } else { COMPARTIDO_COMPARTIDO });
        let (uso_fijado, contenido_fijado) = af::fijar_media_musica(constructor);
        ffi::AAudioStreamBuilder_setDataCallback(constructor, Some(al_pedir_datos), datos as *mut c_void);
        ffi::AAudioStreamBuilder_setErrorCallback(constructor, Some(al_fallar), datos as *mut c_void);

        let mut flujo: *mut ffi::AAudioStream = std::ptr::null_mut();
        let r = ffi::AAudioStreamBuilder_openStream(constructor, &mut flujo);
        ffi::AAudioStreamBuilder_delete(constructor);
        if r != 0 || flujo.is_null() {
            soltar();
            return Err(ErrorMotor::fatal("FLUJO_NO_ABIERTO",
                format!("AAudio no abrió el flujo a {} Hz: {}", peticion.frecuencia, af::texto_resultado(r))));
        }
        // A partir de aquí, cerrar = soltar el FlujoAAudio (cierra y libera los datos)
        let aceptada = ffi::AAudioStream_getSampleRate(flujo).max(0) as u32;
        let salida = FlujoAAudio { flujo, datos, frecuencia: aceptada };
        let canales_aceptados = ffi::AAudioStream_getChannelCount(flujo).max(0) as u16;
        let formato = ffi::AAudioStream_getFormat(flujo);

        if aceptada != peticion.frecuencia {
            return Err(ErrorMotor::fatal("FRECUENCIA_NO_ACEPTADA",
                format!("Se pidieron {} Hz y AAudio aceptó {} Hz", peticion.frecuencia, aceptada)));
        }
        if canales_aceptados != peticion.canales {
            return Err(ErrorMotor::fatal("CANALES_NO_ACEPTADOS",
                format!("Se pidieron {} canales y AAudio aceptó {}", peticion.canales, canales_aceptados)));
        }
        if formato != formato_pedido {
            return Err(ErrorMotor::fatal("FORMATO_SALIDA_NO_ACEPTADO",
                format!("Se pidió {} y AAudio aceptó {}", texto_formato(formato_pedido), texto_formato(formato))));
        }

        let mut notas = vec!["El uso de MMAP no se puede consultar con la API pública; el modo EXCLUSIVO concedido implica MMAP".to_string()];
        let modo = ffi::AAudioStream_getSharingMode(flujo);
        if peticion.exclusivo && modo != COMPARTIDO_EXCLUSIVO {
            notas.push("Se pidió modo exclusivo y Android lo negó: el audio pasa por el mezclador".into());
        }
        if !uso_fijado || !contenido_fijado {
            notas.push("Android anterior a 9: no se pudo fijar el uso MEDIA ni el contenido MÚSICA".into());
        }
        let (uso, contenido) = af::uso_y_contenido(flujo);
        let rafaga = ffi::AAudioStream_getFramesPerBurst(flujo);
        let capacidad = ffi::AAudioStream_getBufferCapacityInFrames(flujo);
        let tamano_bufer = ffi::AAudioStream_getBufferSizeInFrames(flujo);

        let info = InfoSalida {
            backend: "AAudio directo".into(),
            dispositivo_id: Some(ffi::AAudioStream_getDeviceId(flujo)),
            // AAudioStream_isMMapUsed no es API pública del NDK
            mmap_en_uso: None,
            frecuencia_solicitada: Some(peticion.frecuencia),
            frecuencia_aceptada: Some(aceptada),
            canales_solicitados: Some(peticion.canales),
            canales_aceptados: Some(canales_aceptados),
            formato_solicitado: Some(texto_formato(formato_pedido)),
            formato_aceptado: Some(texto_formato(formato)),
            modo_compartido: Some(texto_compartido(modo)),
            modo_rendimiento: Some(texto_rendimiento(ffi::AAudioStream_getPerformanceMode(flujo))),
            frames_por_rafaga: Some(rafaga),
            capacidad_bufer_frames: Some(capacidad),
            latencia_estimada_ms: if aceptada > 0 && tamano_bufer > 0 {
                Some(tamano_bufer as f64 * 1000.0 / aceptada as f64)
            } else {
                None
            },
            frecuencia_mezclador_sondeo: None,
            uso: uso.map(texto_uso),
            contenido: contenido.map(texto_contenido),
            configuraciones_reportadas: vec![],
            notas,
        };

        let r = ffi::AAudioStream_requestStart(flujo);
        if r != 0 {
            return Err(ErrorMotor::fatal("FLUJO_NO_INICIADO", format!("AAudio no pudo iniciar el flujo: {}", af::texto_resultado(r))));
        }
        Ok((Box::new(salida), info))
    }
}

/// Abre un flujo sin pedir frecuencia: lo que Android elija es la del mezclador de la
/// ruta actual. Lleva uso MEDIA / MÚSICA como cualquier otro flujo del motor. No arranca.
pub fn sondear_mezclador() -> Option<super::Sondeo> {
    unsafe {
        let mut constructor: *mut ffi::AAudioStreamBuilder = std::ptr::null_mut();
        if ffi::AAudio_createStreamBuilder(&mut constructor) != 0 || constructor.is_null() {
            return None;
        }
        ffi::AAudioStreamBuilder_setDirection(constructor, ffi::AAUDIO_DIRECTION_OUTPUT as i32);
        ffi::AAudioStreamBuilder_setFormat(constructor, FORMATO_FLOTANTE);
        ffi::AAudioStreamBuilder_setChannelCount(constructor, 2);
        ffi::AAudioStreamBuilder_setSharingMode(constructor, COMPARTIDO_COMPARTIDO);
        // Sin baja latencia: en el G8 toda pista FAST queda como USAGE_GAME aunque se pida
        // MEDIA (dumps del bloque 3: «Usg e»); sin FAST queda MEDIA. Solo se lee la frecuencia.
        ffi::AAudioStreamBuilder_setPerformanceMode(constructor, RENDIMIENTO_NINGUNO);
        af::fijar_media_musica(constructor);
        let mut flujo: *mut ffi::AAudioStream = std::ptr::null_mut();
        let r = ffi::AAudioStreamBuilder_openStream(constructor, &mut flujo);
        ffi::AAudioStreamBuilder_delete(constructor);
        if r != 0 || flujo.is_null() {
            return None;
        }
        let f = ffi::AAudioStream_getSampleRate(flujo);
        let (uso, contenido) = af::uso_y_contenido(flujo);
        ffi::AAudioStream_close(flujo);
        if f > 0 { Some(super::Sondeo { frecuencia: f as u32, uso, contenido }) } else { None }
    }
}
