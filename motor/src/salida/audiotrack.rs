//! 0.34.6: salida por AudioTrack, la puerta clásica (en Java) al mezclador de Android. Es opcional: la de siempre es AAudio.
//!
//! La pista la crea la clase `SalidaAudioTrack` de la app, y aquí se le escribe desde un hilo propio (`escritor`). Sale por el
//! mezclador normal, sin baja latencia: búfer más grande y, en muchos teléfonos, los efectos de sonido del sistema.
//! Las firmas de los métodos las comprueba `SalidaAudioTrackTest` contra la clase: si no coinciden, solo se sabría al sonar.

use std::sync::{Arc, Mutex, OnceLock};
use std::time::Instant;

use jni::objects::{JByteBuffer, JClass, JIntArray, JObject, JString};
use jni::refs::Global;
use jni::{jni_sig, jni_str, Env, JValue, JavaVM};

use super::bufer::Lector;
use super::codigos::*;
use super::escritor::{conviene_descansar, correr, Control, Pista};
use super::{Compartido, FlujoActivo, Peticion};
use crate::contratos::{ErrorMotor, InfoSalida};

/// Lo que se escribe de una vez
const TROZO_MS: u32 = 20;

/// La clase de la app. Se guarda al iniciar porque un hilo nativo no encuentra las clases de la app, solo las de Android
static CLASE: OnceLock<Global<JClass<'static>>> = OnceLock::new();
static ULTIMO_FALLO: Mutex<Option<Instant>> = Mutex::new(None);

/// La llama nativeIniciar. Si falla, AudioTrack no abre y se sale por AAudio
pub fn registrar_clase(env: &mut Env) {
    let clase = env.find_class(jni_str!("com/project/nepantla/SalidaAudioTrack")).and_then(|c| env.new_global_ref(c));
    match clase {
        Ok(c) => { let _ = CLASE.set(c); }
        Err(_) => env.exception_clear(),
    }
}

/// Corre `f` con el entorno de Java de este hilo. Una excepción se limpia y es un error
fn con_java<T>(f: impl FnOnce(&mut Env) -> jni::errors::Result<T>) -> Result<T, String> {
    let vm = JavaVM::singleton().map_err(|e| e.to_string())?;
    vm.attach_current_thread(|env| {
        let r = f(env);
        if r.is_err() { env.exception_clear(); }
        r
    }).map_err(|e: jni::errors::Error| e.to_string())
}

type Objeto = Arc<Global<JObject<'static>>>;

/// La pista, vista desde el hilo que le escribe
struct PistaJava {
    objeto: Objeto,
    trozo: *mut u8,
}

// SAFETY: `trozo` es del ByteBuffer que guarda `objeto`, y solo lo toca el hilo que escribe
unsafe impl Send for PistaJava {}

impl Pista for PistaJava {
    fn trozo(&self) -> *mut u8 { self.trozo }
    fn escribir(&mut self, desde: usize, bytes: usize) -> i32 {
        con_java(|env| env.call_method(&*self.objeto, jni_str!("escribir"), jni_sig!("(II)I"),
            &[JValue::Int(desde as i32), JValue::Int(bytes as i32)])?.i()).unwrap_or(-1)
    }
    fn cortes(&mut self) -> Option<i32> {
        con_java(|env| env.call_method(&*self.objeto, jni_str!("cortes"), jni_sig!("()I"), &[])?.i()).ok().filter(|c| *c >= 0)
    }
    fn cerrar(&mut self, hasta_el_final: bool) { cerrar(&self.objeto, hasta_el_final); }
}

fn cerrar(objeto: &Objeto, hasta_el_final: bool) {
    let _ = con_java(|env| env.call_method(&**objeto, jni_str!("cerrar"), jni_sig!("(Z)V"), &[JValue::Bool(hasta_el_final)]).map(|_| ()));
}

fn si_o_no(objeto: &Objeto, pausa: bool) -> Result<(), String> {
    match con_java(|env| env.call_method(&**objeto, jni_str!("pausar"), jni_sig!("(Z)Z"), &[JValue::Bool(pausa)])?.z())? {
        true => Ok(()),
        false => Err(if pausa { "AudioTrack no se pausó" } else { "AudioTrack no volvió a arrancar" }.into()),
    }
}

struct FlujoAudioTrack {
    control: Arc<Control>,
    objeto: Objeto,
}

impl FlujoActivo for FlujoAudioTrack {
    fn subdesbordamientos_backend(&self) -> Option<i32> { self.control.cortes() }
    fn retraso_ms(&self) -> Option<f64> {
        con_java(|env| env.call_method(&*self.objeto, jni_str!("retraso"), jni_sig!("()I"), &[])?.i()).ok().filter(|ms| *ms >= 0).map(f64::from)
    }
    fn pausar_salida(&self) -> Result<(), String> {
        // Primero el aviso: al pausar, Android suelta la escritura a medias y el hilo no debe insistir
        self.control.pausar(true);
        si_o_no(&self.objeto, true).inspect_err(|_| self.control.pausar(false))
    }
    fn reanudar_salida(&self) -> Result<(), String> {
        let r = si_o_no(&self.objeto, false);
        self.control.pausar(false);
        r
    }
}

impl Drop for FlujoAudioTrack {
    // El hilo cierra la pista. No se le espera: puede estar esperando a Android
    fn drop(&mut self) { self.control.cerrar(); }
}

fn error(codigo: &'static str, mensaje: String) -> ErrorMotor { ErrorMotor::fatal(codigo, mensaje) }

pub fn abrir(peticion: Peticion, lector: Lector, compartido: Arc<Compartido>) -> Result<(Box<dyn FlujoActivo>, InfoSalida), ErrorMotor> {
    abrir_pista(peticion, lector, compartido).map(|(flujo, info)| (Box::new(flujo) as Box<dyn FlujoActivo>, info))
}

fn abrir_pista(peticion: Peticion, lector: Lector, compartido: Arc<Compartido>) -> Result<(FlujoAudioTrack, InfoSalida), ErrorMotor> {
    if conviene_descansar(*ULTIMO_FALLO.lock().unwrap_or_else(|p| p.into_inner()), Instant::now()) {
        return Err(error("AUDIOTRACK_FALLO_RECIENTE", "AudioTrack falló hace un momento".into()));
    }
    let clase = CLASE.get().ok_or_else(|| error("AUDIOTRACK_NO_DISPONIBLE", "No se encontró la clase de AudioTrack".into()))?;
    let formato = match peticion.formato {
        FORMATO_I16 | FORMATO_I24 | FORMATO_FLOTANTE => peticion.formato,
        _ => FORMATO_I32,
    };
    let frames = (peticion.frecuencia / 1000 * TROZO_MS).max(64) as usize;
    let bytes = frames * 2 * bytes_por_muestra(formato);

    // [frecuencia, canales, formato, frames del búfer, dispositivo], como quedaron
    let abierta = con_java(|env| {
        let o = env.call_static_method(clase, jni_str!("abrir"), jni_sig!("(III)Lcom/project/nepantla/SalidaAudioTrack;"),
            &[JValue::Int(peticion.frecuencia as i32), JValue::Int(formato), JValue::Int(bytes as i32)])?.l()?;
        let texto = env.call_method(&o, jni_str!("error"), jni_sig!("()Ljava/lang/String;"), &[])?.l()?;
        if !texto.is_null() {
            let texto = env.cast_local::<JString>(texto)?;
            return Ok(Err(texto.try_to_string(env)?));
        }
        let datos = env.call_method(&o, jni_str!("datos"), jni_sig!("()[I"), &[])?.l()?;
        let datos = env.cast_local::<JIntArray>(datos)?;
        let mut d = [0i32; 5];
        datos.get_region(env, 0, &mut d)?;
        let b = env.call_method(&o, jni_str!("trozo"), jni_sig!("()Ljava/nio/ByteBuffer;"), &[])?.l()?;
        let b = env.cast_local::<JByteBuffer>(b)?;
        let memoria = (env.get_direct_buffer_address(&b)?, env.get_direct_buffer_capacity(&b)?);
        Ok(Ok((env.new_global_ref(&o)?, d, memoria.0 as usize, memoria.1)))
    });
    let (objeto, d, trozo, capacidad) = match abierta {
        Ok(Ok(x)) => x,
        Ok(Err(e)) | Err(e) => return Err(error("AUDIOTRACK_NO_ABIERTO", format!("AudioTrack no abrió a {} Hz: {e}", peticion.frecuencia))),
    };
    let objeto: Objeto = Arc::new(objeto);
    let [hz, canales, aceptado, bufer, dispositivo] = d;
    if hz != peticion.frecuencia as i32 || canales != 2 || aceptado != formato || capacidad < bytes || trozo % 4 != 0 {
        cerrar(&objeto, false);
        return Err(error("AUDIOTRACK_OTRA_CONFIGURACION",
            format!("Se pidió {} Hz en {} y AudioTrack abrió {hz} Hz en {}, con {canales} canales", peticion.frecuencia, texto_formato(formato), texto_formato(aceptado))));
    }

    let control = Arc::new(Control::nuevo(lector, compartido));
    let (para_hilo, mut pista) = (control.clone(), PistaJava { objeto: objeto.clone(), trozo: trozo as *mut u8 });
    let hilo = std::thread::Builder::new().name("nepantla-audiotrack".into()).spawn(move || {
        // SAFETY: el ByteBuffer es directo, de al menos `bytes`, alineado a 4 y vive con `objeto`
        if unsafe { correr(&para_hilo, &mut pista, formato, frames) }.is_some() {
            *ULTIMO_FALLO.lock().unwrap_or_else(|p| p.into_inner()) = Some(Instant::now());
        }
    });
    if let Err(e) = hilo {
        cerrar(&objeto, false);
        return Err(error("AUDIOTRACK_NO_ABIERTO", format!("No se creó el hilo de AudioTrack: {e}")));
    }

    let info = InfoSalida {
        backend: super::Backend::AudioTrack.nombre().into(),
        dispositivo_id: Some(dispositivo).filter(|x| *x > 0),
        frecuencia_solicitada: Some(peticion.frecuencia),
        frecuencia_aceptada: Some(hz as u32),
        canales_solicitados: Some(peticion.canales),
        canales_aceptados: Some(canales as u16),
        formato_solicitado: Some(texto_formato(formato)),
        formato_aceptado: Some(texto_formato(aceptado)),
        modo_compartido: Some(texto_compartido(COMPARTIDO_COMPARTIDO)),
        modo_rendimiento: Some(texto_rendimiento(RENDIMIENTO_NINGUNO)),
        frames_por_rafaga: Some(frames as i32),
        capacidad_bufer_frames: Some(bufer),
        latencia_estimada_ms: Some(bufer as f64 * 1000.0 / hz as f64).filter(|_| bufer > 0),
        uso: Some(texto_uso(USO_MEDIA)),
        contenido: Some(texto_contenido(CONTENIDO_MUSICA)),
        notas: vec!["AudioTrack no dice con qué trabaja el hardware".into()],
        ..Default::default()
    };
    Ok((FlujoAudioTrack { control, objeto }, info))
}

/// Una pista que toca silencio hasta que se suelta lo que devuelve. Con ella Android no cierra su salida (`usb/exclusivo.rs`)
pub fn silencio() -> Result<Box<dyn Send>, String> {
    let peticion = Peticion { frecuencia: 48_000, canales: 2, rendimiento: 0, formato: FORMATO_I16, dispositivo: None, backend: super::Backend::AudioTrack };
    // Sin nada que leer y sin estar lista, todo lo que sale es silencio
    let (_, lector) = super::bufer::crear(2, 48_000);
    let (pista, _) = abrir_pista(peticion, lector, Arc::new(Compartido::nuevo(Default::default()))).map_err(|e| e.mensaje)?;
    Ok(Box::new(pista))
}
