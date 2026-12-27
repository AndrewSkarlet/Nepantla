//! AAudio nativo con ndk-sys (sin el crate `ndk`). Pide y CONSULTA lo que Android
//! aceptó: frecuencia, formato, modo compartido, uso y contenido.
//!
//! Regla 1: todo flujo sale con USAGE_MEDIA + CONTENT_TYPE_MUSIC (sin fijarlo, hay teléfonos
//! que dejan las pistas de baja latencia como USAGE_GAME).
//! Formato: el que pide el plan (entero de 16, 24 empacado o 32 bits, o float).

use std::ffi::c_void;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::Relaxed};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use super::aaudio_ffi::{self as af, ffi};
use super::bufer::Lector;
use super::codigos::*;
use super::{llenar_crudo, ClaveFlujo, Compartido, FlujoActivo, Peticion, Retirados, ESPERA_ANTES_DE_CERRAR, ESPERA_ESTACIONADO_MS};
use crate::contratos::{ErrorMotor, InfoSalida};

/// Lo que el callback lee de la sesión que suena. Se cambia al reutilizar el flujo.
struct Fuente {
    consumidor: Lector,
    compartido: Arc<Compartido>,
}

/// Lo que comparte el callback de datos. `fuente` = None: flujo estacionado (silencio).
struct DatosFlujo {
    /// El callback solo usa try_lock (nunca espera): si la sesión la está cambiando, silencio
    fuente: Mutex<Option<Fuente>>,
    canales: usize,
    /// Formato aceptado (AAUDIO_FORMAT_*)
    formato: i32,
    /// AAudio reportó un error (p. ej. desconexión): el flujo ya no se reutiliza
    fallo: AtomicBool,
}

/// El flujo de AAudio en sí: soltarlo lo cierra de verdad
struct Crudo {
    flujo: *mut ffi::AAudioStream,
    datos: *mut DatosFlujo,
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
        self.soltar_fuente();
        unsafe {
            ffi::AAudioStream_requestStop(self.flujo);
            // Puede llegar un callback justo después de parar, y en algunos Android hasta después de
            // cerrar (Oboe se protege de lo mismo). Esta espera cubre casi todos; el resto, RETIRADOS
            std::thread::sleep(ESPERA_ANTES_DE_CERRAR);
            ffi::AAudioStream_close(self.flujo);
        }
        RETIRADOS.retirar(DatosRetirados(self.datos), Instant::now());
    }
}

/// Los datos de un flujo ya cerrado. Al soltarlos se libera su memoria
struct DatosRetirados(*mut DatosFlujo);

// SAFETY: ya nadie más es dueño de esos datos; un callback atrasado solo los lee, con su candado
unsafe impl Send for DatosRetirados {}

impl Drop for DatosRetirados {
    fn drop(&mut self) {
        // SAFETY: salió de Box::into_raw en `abrir`, y solo se suelta aquí
        unsafe { drop(Box::from_raw(self.0)) }
    }
}

/// El aviso de desconexión llega en otro hilo y `close` no lo espera: si la memoria se libera ya, leerla
/// cierra la app. Pesa unos bytes: la fuente, con su búfer, se suelta antes
static RETIRADOS: Retirados<DatosRetirados> = Retirados::nuevo();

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
    fn agrandar_bufer(&self) -> Option<super::BuferAgrandado> {
        let flujo = self.crudo().flujo;
        unsafe {
            let antes = ffi::AAudioStream_getBufferSizeInFrames(flujo);
            let pedido = super::bufer_agrandado(antes, ffi::AAudioStream_getFramesPerBurst(flujo),
                ffi::AAudioStream_getBufferCapacityInFrames(flujo))?;
            // Devuelve el tamaño que quedó, o un error (negativo)
            let ahora = ffi::AAudioStream_setBufferSizeInFrames(flujo, pedido);
            (ahora > antes).then_some(super::BuferAgrandado { antes, ahora })
        }
    }
    /// AAudio dice qué frame salió y a qué hora: lo escrito menos eso es lo que falta por oír. Con Bluetooth cuenta lo que
    /// el teléfono sepa de los audífonos
    fn retraso_ms(&self) -> Option<f64> {
        let flujo = self.crudo().flujo;
        let (mut frame, mut hora) = (0i64, 0i64);
        let mut t = libc::timespec { tv_sec: 0, tv_nsec: 0 };
        // SAFETY: el flujo vive mientras `self`, y los punteros son de variables de aquí
        let (escritos, hz) = unsafe {
            if ffi::AAudioStream_getTimestamp(flujo, libc::CLOCK_MONOTONIC as _, &mut frame, &mut hora) != 0
                || libc::clock_gettime(libc::CLOCK_MONOTONIC, &mut t) != 0 { return None; }
            (ffi::AAudioStream_getFramesWritten(flujo), ffi::AAudioStream_getSampleRate(flujo))
        };
        let pasados_ms = (t.tv_sec as i64 * 1_000_000_000 + t.tv_nsec as i64 - hora) as f64 / 1e6;
        (hz > 0).then(|| (escritos - frame) as f64 * 1_000.0 / hz as f64 - pasados_ms)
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
fn adoptar(clave: &ClaveFlujo, consumidor: Lector, compartido: Arc<Compartido>) -> Result<(Crudo, InfoSalida), (Lector, Arc<Compartido>)> {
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
    // Pudo crecer en la sesión anterior
    info.latencia_estimada_ms = latencia_ms(unsafe { ffi::AAudioStream_getBufferSizeInFrames(crudo.flujo) }, info.frecuencia_aceptada);
    info.dispositivo_id = Some(real);
    info.hardware = unsafe { af::hardware(crudo.flujo) }.info();
    info.notas.push("Flujo reutilizado de la sesión anterior: misma frecuencia, formato y dispositivo (no se cerró ni se esperó a Android)".into());
    Ok((crudo, info))
}

/// Lo que dura el búfer de AAudio
fn latencia_ms(bufer_frames: i32, frecuencia: Option<u32>) -> Option<f64> {
    frecuencia.filter(|f| *f > 0 && bufer_frames > 0).map(|f| bufer_frames as f64 * 1000.0 / f as f64)
}

/// Formatos que abre el motor: entero de 16, de 24 empacado, float o entero de 32 (cualquier otro → 32)
fn formato_aaudio(pedido: i32) -> i32 {
    match pedido {
        FORMATO_I16 | FORMATO_I24 | FORMATO_FLOTANTE => pedido,
        _ => FORMATO_I32,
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
    // comprobó al abrir)
    let n = num_frames.max(0) as usize * d.canales;
    let bytes = n * bytes_por_muestra(d.formato);
    // Un pánico que cruza este `extern "C"` aborta el proceso (0.19.0): se atrapa, se entrega
    // silencio y se marca el fallo
    if super::callback_protegido(audio as *mut u8, bytes, || llenar_salida(d, audio, n)) {
        marcar_panico(d);
    }
    0 // AAUDIO_CALLBACK_RESULT_CONTINUE
}

/// Tras un pánico en el callback: el flujo ya no se reutiliza y la sesión lo reporta
/// (ERROR_SALIDA). Solo atómicos y try_lock: sigue en tiempo real. El candado puede quedar
/// envenenado por el pánico; los callbacks siguientes dan silencio (try_lock falla).
fn marcar_panico(d: &DatosFlujo) {
    d.fallo.store(true, Relaxed);
    let guardia = match d.fuente.try_lock() {
        Ok(g) => Some(g),
        Err(std::sync::TryLockError::Poisoned(p)) => Some(p.into_inner()),
        Err(std::sync::TryLockError::WouldBlock) => None,
    };
    if let Some(f) = guardia.as_deref().and_then(|f| f.as_ref()) {
        f.compartido.metricas.errores_salida.fetch_add(1, Relaxed);
        f.compartido.error_backend.store(super::ERROR_BACKEND_PANICO, Relaxed);
    }
}

/// El cuerpo del callback: copia del búfer SPSC al de AAudio
unsafe fn llenar_salida(d: &DatosFlujo, audio: *mut c_void, n: usize) {
    // try_lock: nunca espera en tiempo real. Ocupado (la sesión cambia la fuente) o
    // estacionado (sin fuente): silencio
    let mut fuente = d.fuente.try_lock().ok();
    let fuente = fuente.as_deref_mut().and_then(|f| f.as_mut()).map(|f| (&mut f.consumidor, &*f.compartido));
    llenar_crudo(audio as *mut u8, n, d.formato, fuente);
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
    consumidor: Lector,
    compartido: Arc<Compartido>,
) -> Result<(Box<dyn FlujoActivo>, InfoSalida), ErrorMotor> {
    let canales = peticion.canales.max(1) as usize;
    let clave = ClaveFlujo::de(&peticion);
    // ¿El flujo de la sesión anterior sirve? (misma frecuencia, formato y dispositivo)
    let (consumidor, compartido) = match adoptar(&clave, consumidor, compartido) {
        Ok((crudo, info)) => return Ok((Box::new(FlujoAAudio { crudo: Some(crudo) }), info)),
        Err(devueltos) => devueltos,
    };
    let datos = Box::into_raw(Box::new(DatosFlujo {
        fuente: Mutex::new(Some(Fuente { consumidor, compartido })),
        canales,
        formato: formato_aaudio(peticion.formato),
        fallo: AtomicBool::new(false),
    }));
    let soltar = || unsafe { drop(Box::from_raw(datos)) };
    // El formato del plan. 24 y 32 bits son de Android 12 en adelante: si no los abre, la sesión baja
    // al siguiente de su lista (sesion::cadena_formatos)
    let formato_pedido = formato_aaudio(peticion.formato);
    // Baja latencia (FAST, nunca deep_buffer); Ninguno si Android la rechazó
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
        ffi::AAudioStreamBuilder_setSharingMode(constructor, COMPARTIDO_COMPARTIDO);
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
        let mut salida = Crudo { flujo, datos, clave, info: InfoSalida::default(), xrun_base: 0 };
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

        let mut notas: Vec<String> = Vec::new();
        let modo = ffi::AAudioStream_getSharingMode(flujo);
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
            frecuencia_solicitada: Some(peticion.frecuencia),
            frecuencia_aceptada: Some(aceptada),
            canales_solicitados: Some(peticion.canales),
            canales_aceptados: Some(canales_aceptados),
            formato_solicitado: Some(texto_formato(formato_pedido)),
            formato_aceptado: Some(texto_formato(formato)),
            hardware: af::hardware(flujo).info(),
            mmap: af::usa_mmap(flujo),
            modo_compartido: Some(texto_compartido(modo)),
            modo_rendimiento: Some(texto_rendimiento(ffi::AAudioStream_getPerformanceMode(flujo))),
            frames_por_rafaga: Some(rafaga),
            capacidad_bufer_frames: Some(capacidad),
            latencia_estimada_ms: latencia_ms(tamano_bufer, Some(aceptada)),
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
///
/// Se abre como lo que va a sonar: con baja latencia y, si Android la rechaza, sin ella. Sin baja latencia puede
/// pasar por otro mezclador (el de `deep_buffer`), que en algunas marcas va a otra frecuencia
pub fn sondear_mezclador() -> Option<super::Sondeo> {
    [RENDIMIENTO_BAJA_LATENCIA, RENDIMIENTO_NINGUNO].into_iter().find_map(sondear_con)
}

pub(super) fn sondear_con(rendimiento_pedido: i32) -> Option<super::Sondeo> {
    unsafe {
        let mut constructor: *mut ffi::AAudioStreamBuilder = std::ptr::null_mut();
        if ffi::AAudio_createStreamBuilder(&mut constructor) != 0 || constructor.is_null() {
            return None;
        }
        ffi::AAudioStreamBuilder_setDirection(constructor, ffi::AAUDIO_DIRECTION_OUTPUT as i32);
        ffi::AAudioStreamBuilder_setFormat(constructor, FORMATO_FLOTANTE);
        ffi::AAudioStreamBuilder_setChannelCount(constructor, 2);
        ffi::AAudioStreamBuilder_setSharingMode(constructor, COMPARTIDO_COMPARTIDO);
        ffi::AAudioStreamBuilder_setPerformanceMode(constructor, rendimiento_pedido);
        af::fijar_media_musica(constructor);
        let mut flujo: *mut ffi::AAudioStream = std::ptr::null_mut();
        let r = ffi::AAudioStreamBuilder_openStream(constructor, &mut flujo);
        ffi::AAudioStreamBuilder_delete(constructor);
        if r != 0 || flujo.is_null() {
            return None;
        }
        let f = ffi::AAudioStream_getSampleRate(flujo);
        let (uso, contenido) = af::uso_y_contenido(flujo);
        let rendimiento = ffi::AAudioStream_getPerformanceMode(flujo);
        let dispositivo_id = ffi::AAudioStream_getDeviceId(flujo);
        let hardware = af::hardware(flujo);
        ffi::AAudioStream_close(flujo);
        if f > 0 { Some(super::Sondeo { frecuencia: f as u32, uso, contenido, rendimiento, dispositivo_id, hardware }) } else { None }
    }
}
