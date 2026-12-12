//! AAudio nativo con ndk-sys (sin el crate `ndk`). Pide y CONSULTA lo que Android
//! aceptó: frecuencia, formato, modo compartido, uso y contenido.
//!
//! Regla 1: todo flujo sale con USAGE_MEDIA + CONTENT_TYPE_MUSIC (sin fijarlo, el G8
//! dejaba las pistas de baja latencia como USAGE_GAME).
//! Formato: entero de 32 bits (0.12.0), el mismo del búfer del motor.

use std::ffi::c_void;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::Relaxed};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use ringbuf::HeapCons;

use super::aaudio_ffi::{self as af, ffi};
use super::codigos::*;
use super::{liberacion, llenar, ClaveFlujo, Compartido, FlujoActivo, Peticion, ESPERA_ESTACIONADO_MS};
use crate::contratos::{ErrorMotor, InfoSalida};

/// AAUDIO_ERROR_INVALID_STATE: en el G8, abrir la salida directa justo después de cerrar otra
const ERROR_ESTADO_INVALIDO: i32 = -895;
/// Reintentos (cada ESPERA_REINTENTO_MS) antes de bajar al mezclador: hasta ~1 s más
const REINTENTOS_DIRECTA: u32 = 4;
const ESPERA_REINTENTO_MS: u64 = 250;

/// Lo que el callback lee de la sesión que suena. Se cambia al reutilizar el flujo.
struct Fuente {
    consumidor: HeapCons<i32>,
    compartido: Arc<Compartido>,
}

/// Lo que comparte el callback de datos. `fuente` = None: flujo estacionado (silencio).
struct DatosFlujo {
    /// El callback solo usa try_lock (nunca espera): si la sesión la está cambiando, silencio
    fuente: Mutex<Option<Fuente>>,
    canales: usize,
    /// Formato aceptado: I32 o I16 (perfil eficiente)
    formato: i32,
    /// AAudio reportó un error (p. ej. desconexión): el flujo ya no se reutiliza
    fallo: AtomicBool,
}

/// El flujo de AAudio en sí: soltarlo lo cierra de verdad
struct Crudo {
    flujo: *mut ffi::AAudioStream,
    datos: *mut DatosFlujo,
    frecuencia: u32,
    clave: ClaveFlujo,
    /// Lo que aceptó Android al abrirlo (se repite al reutilizarlo)
    info: InfoSalida,
    /// Subdesbordamientos de AAudio al empezar la sesión actual (el contador es del flujo)
    xrun_base: i32,
}

// SAFETY: el flujo y los datos se tocan desde un solo hilo a la vez (la sesión, o el
// vigilante del estacionado bajo su candado); el callback solo usa `datos` por try_lock
unsafe impl Send for Crudo {}

impl Crudo {
    fn datos(&self) -> &DatosFlujo {
        // SAFETY: `datos` vive hasta el Drop de Crudo
        unsafe { &*self.datos }
    }
    /// Sano: sin error del backend y arrancado o en pausa
    fn sano(&self) -> bool {
        let estado = unsafe { ffi::AAudioStream_getState(self.flujo) } as u32;
        !self.datos().fallo.load(Relaxed)
            && matches!(estado, ffi::AAUDIO_STREAM_STATE_STARTED | ffi::AAUDIO_STREAM_STATE_STARTING
                | ffi::AAUDIO_STREAM_STATE_PAUSED | ffi::AAUDIO_STREAM_STATE_PAUSING)
    }
    fn soltar_fuente(&self) {
        if let Ok(mut f) = self.datos().fuente.lock() {
            *f = None;
        }
    }
}

impl Drop for Crudo {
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

/// Flujo de una sesión. Al soltarlo no se cierra: queda estacionado para la siguiente
/// sesión (si sigue sano) y se cierra solo si nadie lo reutiliza a tiempo.
struct FlujoAAudio {
    crudo: Option<Crudo>,
}

impl FlujoAAudio {
    fn crudo(&self) -> &Crudo {
        self.crudo.as_ref().expect("flujo vivo")
    }
}

impl FlujoActivo for FlujoAAudio {
    fn subdesbordamientos_backend(&self) -> Option<i32> {
        let c = self.crudo();
        Some(unsafe { ffi::AAudioStream_getXRunCount(c.flujo) } - c.xrun_base)
    }
    fn pausar_salida(&self) -> Result<(), String> {
        let r = unsafe { ffi::AAudioStream_requestPause(self.crudo().flujo) };
        if r == 0 { Ok(()) } else { Err(af::texto_resultado(r)) }
    }
    fn reanudar_salida(&self) -> Result<(), String> {
        let r = unsafe { ffi::AAudioStream_requestStart(self.crudo().flujo) };
        if r == 0 { Ok(()) } else { Err(af::texto_resultado(r)) }
    }
}

impl Drop for FlujoAAudio {
    fn drop(&mut self) {
        if let Some(c) = self.crudo.take() {
            estacionar(c);
        }
    }
}

// ---------- Flujo estacionado (corrección 2) ----------

struct Estacionado {
    id: u64,
    crudo: Crudo,
}

static ESTACIONADO: Mutex<Option<Estacionado>> = Mutex::new(None);
static SIGUIENTE_ID: AtomicU64 = AtomicU64::new(1);

/// La sesión terminó: el flujo queda abierto dando silencio unos segundos por si la
/// siguiente sesión usa la misma salida. Si no está sano, se cierra ya.
fn estacionar(c: Crudo) {
    // Una sesión que terminó mal (error, atorada) no deja su salida para la siguiente
    let reutilizable = c.datos().fuente.lock().ok()
        .and_then(|f| f.as_ref().map(|f| f.compartido.reutilizable.load(Relaxed)))
        .unwrap_or(false);
    c.soltar_fuente();
    if !reutilizable || !c.sano() {
        drop(c);
        return;
    }
    let id = SIGUIENTE_ID.fetch_add(1, Relaxed);
    let anterior = ESTACIONADO.lock().ok().and_then(|mut e| e.replace(Estacionado { id, crudo: c }));
    drop(anterior);
    let _ = std::thread::Builder::new().name("nepantla-estacionado".into()).spawn(move || {
        std::thread::sleep(Duration::from_millis(ESPERA_ESTACIONADO_MS));
        descartar_estacionado_si_id(id);
    });
}

fn descartar_estacionado_si_id(id: u64) {
    let viejo = ESTACIONADO.lock().ok().and_then(|mut e| if e.as_ref().map(|x| x.id) == Some(id) { e.take() } else { None });
    drop(viejo); // cierra fuera del candado
}

/// Cierra el flujo estacionado si `condicion(clave)` lo pide
pub fn descartar_estacionado_si(condicion: impl Fn(&ClaveFlujo) -> bool) {
    let viejo = ESTACIONADO.lock().ok().and_then(|mut e| {
        if e.as_ref().map(|x| condicion(&x.crudo.clave) || !x.crudo.sano()).unwrap_or(false) { e.take() } else { None }
    });
    drop(viejo);
}

/// Toma el flujo estacionado si sirve para `clave`: se vacía (búfer nuevo de la sesión),
/// se le da la fuente nueva y se arranca. None si no hay o no sirve (entonces se cierra).
fn adoptar(clave: &ClaveFlujo, consumidor: HeapCons<i32>, compartido: Arc<Compartido>) -> Result<(Crudo, InfoSalida), (HeapCons<i32>, Arc<Compartido>)> {
    let e = ESTACIONADO.lock().ok().and_then(|mut e| e.take());
    let Some(Estacionado { mut crudo, .. }) = e else { return Err((consumidor, compartido)) };
    // El dispositivo REAL del flujo: si Android lo desvió (p. ej. se desconectaron los
    // audífonos) ya no es el del plan y no se reutiliza (pruebas de la #7.20)
    let real = unsafe { ffi::AAudioStream_getDeviceId(crudo.flujo) };
    if !crudo.clave.sirve_para(clave, Some(real)) || !crudo.sano() {
        drop(crudo);
        return Err((consumidor, compartido));
    }
    // Búfer vacío de la sesión nueva: lo de la anterior ya no se oye (el flujo daba silencio)
    *crudo.datos().fuente.lock().unwrap_or_else(|p| p.into_inner()) = Some(Fuente { consumidor, compartido });
    crudo.xrun_base = unsafe { ffi::AAudioStream_getXRunCount(crudo.flujo) };
    // Si estaba en pausa (la sesión anterior terminó pausada), se vuelve a arrancar. Si ya
    // está arrancado (lo normal: da silencio estacionado) no se pide: AAudio responde
    // INVALID_STATE y antes eso cerraba el flujo y abría otro en cada salto rápido
    let estado = unsafe { ffi::AAudioStream_getState(crudo.flujo) } as u32;
    let arrancado = matches!(estado, ffi::AAUDIO_STREAM_STATE_STARTED | ffi::AAUDIO_STREAM_STATE_STARTING);
    let r = if arrancado { 0 } else { unsafe { ffi::AAudioStream_requestStart(crudo.flujo) } };
    if r != 0 {
        let f = crudo.datos().fuente.lock().unwrap_or_else(|p| p.into_inner()).take();
        drop(crudo);
        return match f {
            Some(Fuente { consumidor, compartido }) => Err((consumidor, compartido)),
            None => unreachable!("la fuente se acaba de poner"),
        };
    }
    let mut info = crudo.info.clone();
    info.reutilizado = true;
    info.dispositivo_id = Some(real);
    info.notas.push("Flujo reutilizado de la sesión anterior: misma frecuencia, formato y dispositivo (no se cerró ni se esperó a Android)".into());
    Ok((crudo, info))
}

unsafe extern "C" fn al_pedir_datos(
    _flujo: *mut ffi::AAudioStream,
    usuario: *mut c_void,
    audio: *mut c_void,
    num_frames: i32,
) -> ffi::aaudio_data_callback_result_t {
    let d = &*(usuario as *const DatosFlujo);
    // SAFETY: AAudio entrega num_frames × canales muestras del formato aceptado (se
    // comprobó al abrir)
    let n = num_frames.max(0) as usize * d.canales;
    // try_lock: nunca espera en tiempo real. Ocupado (la sesión cambia la fuente) o
    // estacionado (sin fuente): silencio
    if d.formato == FORMATO_I16 {
        let destino = std::slice::from_raw_parts_mut(audio as *mut i16, n);
        match d.fuente.try_lock() {
            Ok(mut f) => match f.as_mut() {
                Some(f) => llenar(destino, &mut f.consumidor, &f.compartido),
                None => destino.fill(0),
            },
            Err(_) => destino.fill(0),
        }
        return 0;
    }
    let destino = std::slice::from_raw_parts_mut(audio as *mut i32, n);
    match d.fuente.try_lock() {
        Ok(mut f) => match f.as_mut() {
            Some(f) => llenar(destino, &mut f.consumidor, &f.compartido),
            None => destino.fill(0),
        },
        Err(_) => destino.fill(0),
    }
    0 // AAUDIO_CALLBACK_RESULT_CONTINUE
}

unsafe extern "C" fn al_fallar(_flujo: *mut ffi::AAudioStream, usuario: *mut c_void, error: ffi::aaudio_result_t) {
    // Hilo de AAudio (no el de datos): solo se marca, la sesión lo reporta
    let d = &*(usuario as *const DatosFlujo);
    d.fallo.store(true, Relaxed);
    if let Ok(f) = d.fuente.lock() {
        if let Some(f) = f.as_ref() {
            f.compartido.metricas.errores_salida.fetch_add(1, Relaxed);
            f.compartido.error_backend.store(if error == ERROR_DESCONECTADO { 1 } else { 2 }, Relaxed);
        }
    }
}

pub fn abrir(
    peticion: Peticion,
    consumidor: HeapCons<i32>,
    compartido: Arc<Compartido>,
) -> Result<(Box<dyn FlujoActivo>, InfoSalida), ErrorMotor> {
    let canales = peticion.canales.max(1) as usize;
    let clave = ClaveFlujo::de(&peticion);
    // ¿El flujo de la sesión anterior sirve? (misma frecuencia, formato y dispositivo)
    let (consumidor, compartido) = match adoptar(&clave, consumidor, compartido) {
        Ok((crudo, info)) => return Ok((Box::new(FlujoAAudio { crudo: Some(crudo) }), info)),
        Err(devueltos) => devueltos,
    };
    // Si `adoptar` cerró un flujo directo que no servía, Android tarda en liberar la salida
    // (bloque 7: en saltos rápidos, abrir enseguida daba AAUDIO_ERROR_INVALID_STATE)
    let mut notas_apertura = Vec::new();
    let esperado = liberacion::esperar_antes_de_abrir(peticion.frecuencia);
    if esperado > 0 {
        notas_apertura.push(format!("Se esperaron {esperado} ms a que Android liberara la salida directa del flujo anterior"));
    }
    let datos = Box::into_raw(Box::new(DatosFlujo {
        fuente: Mutex::new(Some(Fuente { consumidor, compartido })),
        canales,
        formato: if peticion.formato == FORMATO_I16 { FORMATO_I16 } else { FORMATO_I32 },
        fallo: AtomicBool::new(false),
    }));
    let soltar = || unsafe { drop(Box::from_raw(datos)) };
    // Entero de 32 bits; entero de 16 en el perfil eficiente (el formato del mezclador)
    let formato_pedido = if peticion.formato == FORMATO_I16 { FORMATO_I16 } else { FORMATO_I32 };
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
        let mut r = ffi::AAudioStreamBuilder_openStream(constructor, &mut flujo);
        // La salida directa sigue ocupada por un flujo que se acaba de cerrar: se reintenta
        // unas veces antes de bajar al mezclador
        let mut reintentos = 0;
        while r == ERROR_ESTADO_INVALIDO && peticion.frecuencia > liberacion::MAX_SIN_DIRECTA && reintentos < REINTENTOS_DIRECTA {
            std::thread::sleep(Duration::from_millis(ESPERA_REINTENTO_MS));
            reintentos += 1;
            flujo = std::ptr::null_mut();
            r = ffi::AAudioStreamBuilder_openStream(constructor, &mut flujo);
        }
        if reintentos > 0 && r == 0 {
            notas_apertura.push(format!("La salida directa estaba ocupada (AAUDIO_ERROR_INVALID_STATE): se abrió al reintento {reintentos}"));
        }
        ffi::AAudioStreamBuilder_delete(constructor);
        if r != 0 || flujo.is_null() {
            soltar();
            return Err(ErrorMotor::fatal("FLUJO_NO_ABIERTO",
                format!("AAudio no abrió el flujo a {} Hz: {}", peticion.frecuencia, af::texto_resultado(r))));
        }
        // A partir de aquí, cerrar = soltar el FlujoAAudio (cierra y libera los datos)
        let aceptada = ffi::AAudioStream_getSampleRate(flujo).max(0) as u32;
        let mut salida = Crudo { flujo, datos, frecuencia: aceptada, clave, info: InfoSalida::default(), xrun_base: 0 };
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
        notas.extend(notas_apertura);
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
            backend: "AAudio nativo".into(),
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
            reutilizado: false,
        };

        let r = ffi::AAudioStream_requestStart(flujo);
        if r != 0 {
            return Err(ErrorMotor::fatal("FLUJO_NO_INICIADO", format!("AAudio no pudo iniciar el flujo: {}", af::texto_resultado(r))));
        }
        salida.info = info.clone();
        Ok((Box::new(FlujoAAudio { crudo: Some(salida) }), info))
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
