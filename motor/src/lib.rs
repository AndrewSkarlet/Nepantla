//! Nepantla Core: el motor de audio de Nepantla (versión en Cargo.toml).
//!
//! Pipeline: archivo → lector (Symphonia, libopus, APE, WavPack, DSD) → PCM f64 → estéreo con ReplayGain
//! y margen → remuestreo SoXR (f64) → ecualizador → limitador → búfer en f64 → callback, que convierte al formato de salida (con dither a 16 y 24 bits, y noise shaping a 16)
//! → búfer SPSC → salida AAudio → Android.
//!
//! Kotlin lo controla por JNI (clase com.project.nepantla.MotorNepantla). Toda
//! función JNI atrapa los pánicos: un error del motor nunca cierra la app.

pub mod analisis;
pub mod contratos;
pub mod decodificador;
mod dff_dst;
pub mod dsd;
pub mod en_vivo;
pub mod crossfeed;
pub mod efectos;
pub mod ecualizador;
pub mod propios;
pub mod sacd;
pub mod codecs;
pub mod consola;
pub mod contenedores;
mod convertida;
pub mod aac_sistema;
#[cfg(target_os = "android")]
pub mod aac_android;
pub mod etiquetas;
// Archivos WAV de prueba: solo para las pruebas del motor
#[cfg(test)]
pub mod generador;
pub mod diagnostico;
pub mod remuestreo;
pub mod replaygain;
pub mod limitador;
pub mod metadatos;
pub mod salida;
pub mod sesion;
pub mod tempo;
pub mod usb;
pub mod virtuales;
pub mod reloj;
pub mod vibracion;
pub mod visual;
#[cfg(test)]
mod pruebas_cadena;
#[cfg(test)]
mod pruebas_formatos;
#[cfg(test)]
mod pruebas_codecs;
#[cfg(test)]
pub mod memoria_pruebas;

use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;

use jni::objects::{JByteArray, JFloatArray, JObject, JString};
use jni::sys::{jboolean, jbyteArray, jfloat, jint, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::{Env, EnvUnowned, Outcome};
use serde_json::json;

use contratos::EstadoPipeline;
use diagnostico::eventos::{codigo, registro, Modulo, Nivel};
use salida::Backend;
use sesion::Sesion;

struct Actual {
    sesion: Arc<Sesion>,
    hilo: Option<JoinHandle<()>>,
}

/// La sesión actual (o la última, para poder exportar su informe al terminar)
static ACTUAL: Mutex<Option<Actual>> = Mutex::new(None);

fn sesion_actual() -> Option<Arc<Sesion>> {
    ACTUAL.lock().ok().and_then(|a| a.as_ref().map(|a| a.sesion.clone()))
}

/// Cuánto se espera a que el hilo de una sesión termine al detenerla
const ESPERA_CIERRE: std::time::Duration = std::time::Duration::from_secs(3);

/// Detiene la sesión en curso y espera a que su hilo termine (con límite: un hilo
/// atorado no debe bloquear a la app; si no termina, se registra y su salida no se reutiliza)
fn detener_actual() {
    let actual = match ACTUAL.lock() {
        Ok(mut a) => a.as_mut().map(|a| {
            a.sesion.parar.store(true, Relaxed);
            // Si el hilo espera (pausa, búfer lleno), que se entere ya
            a.sesion.despertar();
            if !a.sesion.estado().es_final() {
                a.sesion.pasar_a(EstadoPipeline::Deteniendo);
            }
            (a.sesion.clone(), a.hilo.take())
        }),
        Err(_) => None,
    };
    if let Some((sesion, Some(h))) = actual {
        if !esperar_hilo(h, ESPERA_CIERRE) {
            sesion.compartido.reutilizable.store(false, Relaxed);
            sesion.evento(Modulo::Motor, Nivel::Error, codigo::HILO_NO_TERMINO,
                format!("El hilo de la sesión no terminó en {} s: se abandona (su salida se cerrará al terminar, sin reutilizarse)", ESPERA_CIERRE.as_secs()),
                None);
        }
    }
}

/// Espera a que el hilo termine, como mucho `limite`. true si terminó.
fn esperar_hilo(h: JoinHandle<()>, limite: std::time::Duration) -> bool {
    let (tx, rx) = std::sync::mpsc::channel();
    let _ = std::thread::Builder::new().name("nepantla-cierre".into()).spawn(move || {
        let _ = h.join();
        let _ = tx.send(());
    });
    rx.recv_timeout(limite).is_ok()
}

/// Vigilancia de sesiones atoradas (bloque 6): un solo hilo para el proceso
fn arrancar_vigilante() {
    static ARRANCADO: std::sync::OnceLock<()> = std::sync::OnceLock::new();
    ARRANCADO.get_or_init(|| {
        let _ = std::thread::Builder::new().name("nepantla-vigilante".into()).spawn(|| {
            let mut v = sesion::Vigilante::default();
            let mut id = 0u64;
            let mut espera = 250;
            loop {
                std::thread::sleep(std::time::Duration::from_millis(espera));
                // Sin sesión que deba avanzar (nada suena, pausa, terminada) despierta poco:
                // el límite (8 s) sobra para notar después una que se atore
                espera = if sesion_actual().is_some_and(|s| s.deberia_avanzar()) { 250 } else { 2_000 };
                let Some(s) = sesion_actual() else { continue };
                if s.id != id {
                    id = s.id;
                    v = sesion::Vigilante::default();
                }
                v.revisar(&s, std::time::Instant::now(), sesion::LIMITE_ATORADA);
            }
        });
    });
}

/// Corre `f` atrapando pánicos; si truena, registra el evento y devuelve `por_defecto`
/// El descriptor que Kotlin le pasó al motor (con detachFd): se toma ANTES de cualquier
/// validación, para que un regreso temprano lo cierre (revisión del motor: antes, con un JSON
/// inválido, quedaba abierto para siempre). None si es inválido.
#[cfg(unix)]
fn tomar_descriptor(fd: jint) -> Option<std::fs::File> {
    use std::os::fd::FromRawFd;
    // SAFETY: Kotlin hizo detachFd(): el descriptor ya es solo del motor
    (fd >= 0).then(|| unsafe { std::fs::File::from_raw_fd(fd) })
}

/// Registra un pánico atrapado (evento PANICO_ATRAPADO con su mensaje)
fn registrar_panico(nombre: &str, p: Box<dyn std::any::Any + Send>) {
    let texto = p.downcast_ref::<&str>().map(|s| s.to_string())
        .or_else(|| p.downcast_ref::<String>().cloned())
        .unwrap_or_else(|| "pánico sin mensaje".into());
    registro().emitir(0, Modulo::Jni, Nivel::Error, codigo::PANICO_ATRAPADO, format!("{nombre}: {texto}"), None);
}

/// Corre `f` atrapando pánicos; si truena, registra el evento y devuelve `por_defecto`
fn protegido<T>(nombre: &str, por_defecto: T, f: impl FnOnce() -> T) -> T {
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(v) => v,
        Err(p) => {
            registrar_panico(nombre, p);
            por_defecto
        }
    }
}

/// Frontera JNI (jni 0.22): corre `f` con el `Env` de la llamada (EnvUnowned::with_env).
/// with_env atrapa lo que truene fuera de `protegido` (p. ej. una llamada a JNI): se registra
/// igual y se devuelve `por_defecto()`. Nunca cruza un pánico a Java ni se lanza una excepción.
fn nativa<'local, T>(
    env: &mut EnvUnowned<'local>, nombre: &str, por_defecto: impl FnOnce() -> T, f: impl FnOnce(&mut Env<'local>) -> T,
) -> T {
    match env.with_env(|e| Ok::<T, jni::errors::Error>(f(e))).into_outcome() {
        Outcome::Ok(v) => v,
        // El cierre nunca devuelve Err
        Outcome::Err(_) => por_defecto(),
        Outcome::Panic(p) => {
            registrar_panico(nombre, p);
            por_defecto()
        }
    }
}

/// `nativa` para las funciones que devuelven JSON: `por_defecto` es el mismo JSON de error que
/// da su `protegido`, y también sale si lo que truena es la parte de JNI.
fn nativa_texto<'local>(
    env: &mut EnvUnowned<'local>, nombre: &str, por_defecto: String, f: impl FnOnce(&mut Env<'local>) -> String,
) -> jstring {
    match nativa(env, nombre, || None, |e| {
        let texto = f(e);
        Some(a_java(e, texto))
    }) {
        Some(j) => j,
        None => nativa(env, nombre, std::ptr::null_mut, |e| a_java(e, por_defecto)),
    }
}

/// Texto de Rust → String de Java (null si Java no pudo crearlo)
fn a_java(env: &mut Env, texto: String) -> jstring {
    env.new_string(texto).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

/// Un String de Java para el motor. Si llega null o JNI no lo puede leer: Err con el JSON
/// {"error": {"codigo": "ARGUMENTO_INVALIDO", …}} (antes se tomaba como texto vacío).
fn leer_texto(env: &Env, s: &JString, si_null: &str) -> Result<String, String> {
    if s.is_null() {
        return Err(error_json("ARGUMENTO_INVALIDO", si_null));
    }
    s.try_to_string(env).map_err(|e| {
        // Sin memoria, GetStringUTFChars deja una excepción pendiente: con ella no se puede
        // volver a llamar a JNI (ni crear el texto de la respuesta)
        if env.exception_check() {
            env.exception_clear();
        }
        error_json("ARGUMENTO_INVALIDO", &format!("No se pudo leer el texto: {e}"))
    })
}

/// Lee un argumento de texto en una función que devuelve JSON: si no se puede, la función
/// devuelve el error ARGUMENTO_INVALIDO
macro_rules! argumento {
    ($env:expr, $s:expr, $nombre:literal) => {
        match leer_texto($env, &$s, concat!($nombre, ": se esperaba un texto, llegó null")) {
            Ok(t) => t,
            Err(e) => return e,
        }
    };
}

/// Petición de ReplayGain que manda la app por pista (vacío o inválido = sin ReplayGain)
fn peticion_ganancia(texto: &str) -> Option<replaygain::PeticionGanancia> {
    if texto.trim().is_empty() {
        return None;
    }
    serde_json::from_str(texto).ok()
}

fn error_json(codigo: &str, mensaje: &str) -> String {
    json!({"error": {"codigo": codigo, "mensaje": mensaje}}).to_string()
}

// ---------- JNI ----------

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeIniciar(mut env: EnvUnowned, _yo: JObject, contexto: JObject) {
    // El contexto no hace falta: AAudio es nativo y AudioTrack solo necesita su clase
    let _ = contexto;
    nativa(&mut env, "nativeIniciar", || (), |env| protegido("nativeIniciar", (), || {
        #[cfg(not(target_os = "android"))]
        let _ = env;
        #[cfg(target_os = "android")]
        {
            salida::audiotrack::registrar_clase(env);
            android_logger::init_once(android_logger::Config::default().with_tag("NepantlaMotor").with_max_level(log::LevelFilter::Info));
        }
        registro().emitir(0, Modulo::Motor, Nivel::Info, codigo::MOTOR_INICIADO,
            format!("Motor Nepantla {} listo", env!("CARGO_PKG_VERSION")), None);
    }))
}

/// Empieza una sesión con el descriptor `fd` (el motor se queda con él).
/// La salida es AAudio, o AudioTrack si lo dice el plan. `remuestreo`: JSON de `Remuestreador`
/// (vacío = ninguno). `salida`: JSON de `PlanSalida` del detector (vacío = sin plan: frecuencia
/// del archivo o del mezclador, como antes; "PENDIENTE" = la app lo manda después con
/// nativeFijarPlan y la sesión lo espera antes de abrir la salida). `token`: con qué número
/// identifica la app a esta pista.
/// Devuelve {"sesion": id} o {"error": …}.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeReproducir(
    mut env: EnvUnowned, _yo: JObject, fd: jint, extension: JString, remuestreo: JString, salida: JString,
    ganancia: JString, token: jlong, fundido_entrada: jboolean,
) -> jstring {
    // Primero el descriptor: si un argumento no se puede leer, se cierra al regresar
    #[cfg(unix)]
    let archivo = tomar_descriptor(fd);
    let interno = error_json("PANICO_ATRAPADO", "Error interno del motor");
    nativa_texto(&mut env, "nativeReproducir", interno.clone(), |env| {
        let ganancia = argumento!(env, ganancia, "ganancia");
        let extension = argumento!(env, extension, "extension");
        let remuestreo = argumento!(env, remuestreo, "remuestreo");
        let salida = argumento!(env, salida, "salida");
        protegido("nativeReproducir", interno, move || {
            #[cfg(unix)]
            { reproducir(archivo, fd, extension, remuestreo, salida, ganancia, token, fundido_entrada == JNI_TRUE) }
            #[cfg(not(unix))]
            { reproducir(fd, extension, remuestreo, salida, ganancia, token, fundido_entrada == JNI_TRUE) }
        })
    })
}

/// Remuestreo y plan que pide la app, validados. Error: el JSON de error de siempre
/// (REMUESTREO_INVALIDO, PLAN_SALIDA_INVALIDO). `pendiente`: la app manda el plan después.
fn validar_pedido(remuestreo: &str, salida: &str) -> Result<(remuestreo::Remuestreador, Option<salida::plan::PlanSalida>, bool), String> {
    let remuestreador: remuestreo::Remuestreador = if remuestreo.trim().is_empty() {
        Default::default()
    } else {
        serde_json::from_str(remuestreo).map_err(|e| error_json("REMUESTREO_INVALIDO", &format!("Configuración de remuestreo inválida: {e}")))?
    };
    let pendiente = salida.trim() == "PENDIENTE";
    let plan = if salida.trim().is_empty() || pendiente {
        None
    } else {
        Some(serde_json::from_str(salida).map_err(|e| error_json("PLAN_SALIDA_INVALIDO", &format!("Plan de salida inválido: {e}")))?)
    };
    Ok((remuestreador, plan, pendiente))
}

/// El cuerpo de nativeReproducir. Todo se valida ANTES de detener lo que suena (0.19.0): una
/// petición inválida (descriptor, remuestreo o plan) da su error y no corta la canción actual.
#[allow(clippy::too_many_arguments)]
fn reproducir(
    #[cfg(unix)] archivo: Option<std::fs::File>, fd: jint, extension: String, remuestreo: String, salida: String,
    ganancia: String, token: jlong, fundido_entrada: bool,
) -> String {
    #[cfg(unix)]
    let Some(archivo) = archivo else {
        return error_json("DESCRIPTOR_INVALIDO", "Android no entregó un descriptor de archivo válido");
    };
    #[cfg(unix)]
    let _ = fd;
    #[cfg(not(unix))]
    if fd < 0 {
        return error_json("DESCRIPTOR_INVALIDO", "Android no entregó un descriptor de archivo válido");
    }
    let (remuestreador, plan, pendiente) = match validar_pedido(&remuestreo, &salida) {
        Ok(v) => v,
        Err(e) => return e,
    };
    detener_actual();
    arrancar_vigilante();
    let sesion = Sesion::nueva(Backend::AAudio, remuestreador);
    sesion.fijar_plan(plan);
    aplicar_crossfade(&sesion);
    aplicar_crossfeed(&sesion);
    aplicar_efectos(&sesion);
    aplicar_vibracion(&sesion);
    aplicar_visual(&sesion);
    aplicar_tempo(&sesion);
    // 0.15.0 #3: reabre la canción que sonaba (otra configuración): entra con fundido
    if fundido_entrada {
        sesion.entrar_con_fundido();
    }
    if pendiente {
        sesion.marcar_plan_pendiente();
    }
    let id = sesion.id;
    #[cfg(target_os = "android")]
    {
        let para_hilo = sesion.clone();
        let hilo = std::thread::Builder::new().name("nepantla-sesion".into()).spawn(move || {
            let s = para_hilo.clone();
            let ganancia = peticion_ganancia(&ganancia);
            let dsd = opciones_dsd();
            if catch_unwind(AssertUnwindSafe(|| sesion::correr(para_hilo, archivo, extension, token.max(0) as u64, ganancia, dsd))).is_err() {
                s.metricas.errores_fatales.fetch_add(1, Relaxed);
                s.evento(Modulo::Motor, Nivel::Error, codigo::PANICO_ATRAPADO, "Error interno en el hilo de la sesión", None);
                s.pasar_a(EstadoPipeline::ErrorFatal);
            }
        });
        match hilo {
            Ok(h) => {
                publicar(sesion, h);
                json!({"sesion": id}).to_string()
            }
            Err(e) => error_json("HILO_NO_CREADO", &e.to_string()),
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        #[cfg(unix)]
        drop(archivo);
        let _ = (sesion, extension, token, ganancia);
        error_json("SOLO_ANDROID", &format!("La sesión {id} solo puede sonar en Android"))
    }
}

/// La sesión nueva pasa a ser la actual. Crossfade, velocidad y tono se vuelven a mirar: lo que se cambió
/// mientras arrancaba le llegó a la anterior
#[cfg_attr(not(any(target_os = "android", test)), allow(dead_code))]
fn publicar(sesion: Arc<Sesion>, hilo: JoinHandle<()>) {
    if let Ok(mut a) = ACTUAL.lock() {
        *a = Some(Actual { sesion: sesion.clone(), hilo: Some(hilo) });
    }
    aplicar_crossfade(&sesion);
    aplicar_crossfeed(&sesion);
    aplicar_efectos(&sesion);
    aplicar_vibracion(&sesion);
    aplicar_visual(&sesion);
    aplicar_tempo(&sesion);
}

/// Entrega el plan de salida que la app calculó en segundo plano (vacío = sin plan). Solo
/// para la sesión `sesion` si sigue siendo la actual. true si se entregó.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeFijarPlan(mut env: EnvUnowned, _yo: JObject, sesion: jlong, salida: JString) -> jboolean {
    let hecho = nativa(&mut env, "nativeFijarPlan", || false, |env| {
        // Devuelve un booleano: un texto que no se puede leer no se toma como «sin plan», se
        // rechaza (false) y queda en los eventos
        let salida = match leer_texto(env, &salida, "salida: se esperaba un texto, llegó null") {
            Ok(t) => t,
            Err(e) => {
                registro().emitir(0, Modulo::Jni, Nivel::Error, "ARGUMENTO_INVALIDO", format!("nativeFijarPlan: {e}"), None);
                return false;
            }
        };
        protegido("nativeFijarPlan", false, || {
            let Some(s) = sesion_actual().filter(|s| s.id as i64 == sesion) else { return false };
            let plan = if salida.trim().is_empty() {
                None
            } else {
                match serde_json::from_str::<salida::plan::PlanSalida>(&salida) {
                    Ok(p) => Some(p),
                    Err(e) => {
                        s.evento(Modulo::Salida, Nivel::Error, "PLAN_SALIDA_INVALIDO", format!("Plan de salida inválido: {e}"), None);
                        None
                    }
                }
            };
            s.fijar_plan(plan);
            true
        })
    });
    if hecho { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativePausar(mut env: EnvUnowned, _yo: JObject, pausa: jboolean, de_golpe: jboolean) {
    nativa(&mut env, "nativePausar", || (), |_| protegido("nativePausar", (), || {
        if let Some(s) = sesion_actual() {
            let pausar = pausa == JNI_TRUE;
            // Antes que la pausa: el callback ya la ve al verla. También si ya se estaba apagando poco a poco
            s.compartido.pausa_de_golpe.store(pausar && de_golpe == JNI_TRUE, Relaxed);
            if s.estado().es_final() || s.compartido.pausa.swap(pausar, std::sync::atomic::Ordering::AcqRel) == pausar {
                return;
            }
            // Al reanudar tras una pausa larga, el hilo vuelve a arrancar la salida ya
            s.despertar();
            if s.compartido.listo.load(Relaxed) {
                s.pasar_a(if pausar { EstadoPipeline::EnPausa } else { EstadoPipeline::Reproduciendo });
            }
            let (c, t) = if pausar { (codigo::REPRODUCCION_PAUSADA, "En pausa") } else { (codigo::REPRODUCCION_REANUDADA, "Reanudada") };
            s.evento(Modulo::Motor, Nivel::Info, c, t, Some(json!({"posicion_ms": s.posicion_ms()})));
        }
    }))
}

/// Busca una posición (ms) en la pista que se oye. false si no se pudo (p. ej. el
/// decodificador ya va en la pista siguiente: la app debe reiniciar la sesión).
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeBuscar(mut env: EnvUnowned, _yo: JObject, ms: jlong) -> jboolean {
    let ok = nativa(&mut env, "nativeBuscar", || false, |_| {
        protegido("nativeBuscar", false, || sesion_actual().map(|s| s.buscar(ms.max(0) as u64)).unwrap_or(false))
    });
    if ok { JNI_TRUE } else { JNI_FALSE }
}

/// Como nativeBuscar, en la pista `token`: la que se oye o la que está entrando con crossfade (o a la
/// que se saltó) y aún no se oye. false: no es ninguna de ellas.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeBuscarEn(mut env: EnvUnowned, _yo: JObject, token: jlong, ms: jlong) -> jboolean {
    let ok = nativa(&mut env, "nativeBuscarEn", || false, |_| {
        protegido("nativeBuscarEn", false, || sesion_actual().is_some_and(|s| s.buscar_en(token.max(0) as u64, ms.max(0) as u64)))
    });
    if ok { JNI_TRUE } else { JNI_FALSE }
}

/// Prepara en segundo plano la pista que sigue a la actual (gapless). El motor se
/// queda con `fd`. Devuelve {"ok": true} o {"error": …}.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativePrepararSiguiente(
    mut env: EnvUnowned, _yo: JObject, fd: jint, extension: JString, ganancia: JString, token: jlong,
) -> jstring {
    // Primero el descriptor: si un argumento no se puede leer, se cierra al regresar
    #[cfg(unix)]
    let archivo = tomar_descriptor(fd);
    let interno = error_json("PANICO_ATRAPADO", "Error interno del motor");
    nativa_texto(&mut env, "nativePrepararSiguiente", interno.clone(), |env| {
        let extension = argumento!(env, extension, "extension");
        let ganancia = argumento!(env, ganancia, "ganancia");
        protegido("nativePrepararSiguiente", interno, move || {
            if fd < 0 {
                return error_json("DESCRIPTOR_INVALIDO", "Android no entregó un descriptor de archivo válido");
            }
            #[cfg(unix)]
            {
                let Some(archivo) = archivo else {
                    return error_json("DESCRIPTOR_INVALIDO", "Android no entregó un descriptor de archivo válido");
                };
                let Some(s) = sesion_actual().filter(|s| !s.estado().es_final()) else {
                    return error_json("SIN_SESION", "No hay una sesión sonando");
                };
                let fuente = sesion::fuente_de_archivo(&s, archivo, extension, token.max(0) as u64)
                    .con_ganancia(peticion_ganancia(&ganancia)).con_dsd(opciones_dsd());
                s.preparar_siguiente(fuente);
                json!({"ok": true, "sesion": s.id}).to_string()
            }
            #[cfg(not(unix))]
            { let _ = (extension, token, ganancia); error_json("SOLO_ANDROID", "Solo en Android") }
        })
    })
}

/// Ajustes de la conversión DSD (0.20.0, TEMPORAL mientras se miden en el teléfono): bit 0 = DSD
/// ligero, bit 1 = DSD en f32. La app los manda antes de cada nativeReproducir y
/// nativePrepararSiguiente; la pista que se abre se queda con los que había al pedirla.
static OPCIONES_DSD: std::sync::atomic::AtomicU8 = std::sync::atomic::AtomicU8::new(0);

fn fijar_opciones_dsd(o: dsd::OpcionesDsd) {
    OPCIONES_DSD.store(o.ligero as u8 | (o.en_f32 as u8) << 1, Relaxed);
}

fn opciones_dsd() -> dsd::OpcionesDsd {
    let v = OPCIONES_DSD.load(Relaxed);
    dsd::OpcionesDsd { ligero: v & 1 != 0, en_f32: v & 2 != 0 }
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeOpcionesDsd(mut env: EnvUnowned, _yo: JObject, ligero: jboolean, en_f32: jboolean) {
    nativa(&mut env, "nativeOpcionesDsd", || (), |_| fijar_opciones_dsd(dsd::OpcionesDsd { ligero, en_f32 }))
}

/// Crossfade de Ajustes (0.23.0): los ms en los bits bajos y la curva lineal en el más alto. Lo toman
/// la sesión que suena y las que vengan. (Con el candado puesto mientras se le pasa a la sesión: si no, un
/// valor viejo podría llegarle después del nuevo)
static CROSSFADE: Mutex<(u32, bool)> = Mutex::new((0, false));

fn aplicar_crossfade(s: &Sesion) {
    let Ok(g) = CROSSFADE.lock() else { return };
    s.crossfade_ms.store(g.0, Relaxed);
    s.crossfade_lineal.store(g.1, Relaxed);
}

fn cambiar_crossfade(ms: u32, lineal: bool) {
    if let Ok(mut g) = CROSSFADE.lock() { *g = (ms, lineal); }
    if let Some(s) = sesion_actual() { aplicar_crossfade(&s); }
}

/// Los efectos (efectos::Ajuste empacado) y el fundido de la pausa en ms, para las sesiones que vengan
static EFECTOS: Mutex<(u64, u32)> = Mutex::new((0, 0));

fn aplicar_efectos(s: &Sesion) {
    if let Ok(g) = EFECTOS.lock() {
        s.efectos.store(g.0, Relaxed);
        s.fijar_fundido_pausa(g.1);
    }
}

fn cambiar_efectos(efectos: u64, fundido_pausa_ms: u32) {
    if let Ok(mut g) = EFECTOS.lock() { *g = (efectos, fundido_pausa_ms); }
    if let Some(s) = sesion_actual() { aplicar_efectos(&s); }
}

/// Lo que se pase de su límite se recorta
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeEfectos(mut env: EnvUnowned, _yo: JObject, balance: jint, mono: jboolean, compresor: jint, ancho: jint, sala: jint, reverberacion: jint, extra: jint, fundido_pausa_ms: jint) {
    let a = efectos::Ajuste {
        balance: balance.clamp(-100, 100) as i8,
        mono: mono == JNI_TRUE,
        compresor: efectos::Compresor::desde(compresor.max(0) as u64),
        ancho: ancho.clamp(0, 100) as u8,
        sala: efectos::Sala::desde(sala.max(0) as u64),
        reverberacion: reverberacion.clamp(0, 100) as u8,
        extra: extra.clamp(0, efectos::EXTRA_MAXIMO as jint) as u8,
    };
    nativa(&mut env, "nativeEfectos", || (), |_| cambiar_efectos(a.empacar(), fundido_pausa_ms.max(0) as u32))
}

/// Crossfeed para audífonos: 0 = apagado, 1 suave, 2 medio, 3 fuerte. Si la salida son audífonos lo decide la app, que manda 0
/// en las demás. Igual que el crossfade: lo toman la sesión que suena y las que vengan
static CROSSFEED: Mutex<u32> = Mutex::new(0);

fn aplicar_crossfeed(s: &Sesion) {
    if let Ok(g) = CROSSFEED.lock() { s.crossfeed.store(*g, Relaxed); }
}

fn cambiar_crossfeed(nivel: u32) {
    if let Ok(mut g) = CROSSFEED.lock() { *g = nivel; }
    if let Some(s) = sesion_actual() { aplicar_crossfeed(&s); }
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeCrossfeed(mut env: EnvUnowned, _yo: JObject, nivel: jint) {
    nativa(&mut env, "nativeCrossfeed", || (), |_| cambiar_crossfeed(nivel.max(0) as u32))
}

/// 0.39.0: vibrar con la música. Encendida, la sesión busca los golpes graves; no cambia nada de lo que suena
/// (None = apagada)
static VIBRACION: Mutex<Option<vibracion::Ajuste>> = Mutex::new(None);

fn aplicar_vibracion(s: &Sesion) {
    if let Ok(g) = VIBRACION.lock() { s.compartido.vibracion.activar(g.is_some(), g.unwrap_or_default()); }
}

fn cambiar_vibracion(a: Option<vibracion::Ajuste>) {
    if let Ok(mut g) = VIBRACION.lock() { *g = a; }
    if let Some(s) = sesion_actual() { aplicar_vibracion(&s); }
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeVibracion(mut env: EnvUnowned, _yo: JObject, si: jboolean, fuente: jint, detalle: jint) {
    nativa(&mut env, "nativeVibracion", || (), |_| cambiar_vibracion((si == JNI_TRUE).then(|| vibracion::Ajuste::de(fuente, detalle))))
}

/// Más de 0 = vibra ya, con esa fuerza (1 a 100). Si no, en cuántos ms volver a preguntar, en negativo
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeSiguienteGolpe(mut env: EnvUnowned, _yo: JObject, adelanto_ms: jint) -> jint {
    nativa(&mut env, "nativeSiguienteGolpe", || -100, |_| sesion_actual().map_or(-100, |s| s.compartido.vibracion.siguiente(adelanto_ms as f64)))
}

/// 0.41.0: lo que dibujan los visualizadores. Solo se mide con uno abierto; no cambia nada de lo que suena
static VISUAL: AtomicBool = AtomicBool::new(false);

fn aplicar_visual(s: &Sesion) { s.compartido.visual.activar(VISUAL.load(Relaxed)); }

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeVisual(mut env: EnvUnowned, _yo: JObject, si: jboolean) {
    nativa(&mut env, "nativeVisual", || (), |_| {
        VISUAL.store(si == JNI_TRUE, Relaxed);
        if let Some(s) = sesion_actual() { aplicar_visual(&s); }
    })
}

/// Llena `destino` con lo que se oye ahora, en el orden de `Cuadro::numeros`. false = no suena nada, y no lo toca
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeCuadroVisual(mut env: EnvUnowned, _yo: JObject, destino: JFloatArray) -> jboolean {
    nativa(&mut env, "nativeCuadroVisual", || JNI_FALSE, |env| {
        let Some(c) = sesion_actual().and_then(|s| s.compartido.visual.ahora()) else { return JNI_FALSE };
        if destino.set_region(env, 0, &c.numeros()).is_ok() { JNI_TRUE } else { JNI_FALSE }
    })
}

/// Los segundos de crossfade de Ajustes en ms (0 = apagado; más de 12 000 se queda en 12 000) y si la
/// curva es lineal (si no, potencia constante). El automático lo pide además cada pista en su petición
/// (`crossfade_ms`): así la app decide entre qué pistas va.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeCrossfade(mut env: EnvUnowned, _yo: JObject, ms: jint, lineal: jboolean) {
    nativa(&mut env, "nativeCrossfade", || (), |_| {
        cambiar_crossfade((ms.max(0) as u32).min(sesion::CRUCE_MAXIMO_MS), lineal == JNI_TRUE);
    })
}

/// Velocidad y tono (0.23.0): lo toman la sesión que suena, ya y con rampa, y las que vengan
static TEMPO: Mutex<Option<tempo::Ajuste>> = Mutex::new(None);

fn aplicar_tempo(s: &Sesion) {
    let Ok(g) = TEMPO.lock() else { return };
    if let Some(a) = *g { s.fijar_tempo(a); }
}

fn cambiar_tempo(a: tempo::Ajuste) {
    if let Ok(mut g) = TEMPO.lock() { *g = Some(a); }
    if let Some(s) = sesion_actual() { aplicar_tempo(&s); }
}

/// `velocidad`: 0.5 a 2. `semitonos`: −12 a 12. `mantener_tono`: false = el tono sube y baja con la
/// velocidad, como un disco. A 1 y 0 la etapa se quita y la pista vuelve a salir tal cual.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeVelocidadTono(mut env: EnvUnowned, _yo: JObject, velocidad: jfloat, semitonos: jfloat, mantener_tono: jboolean) {
    nativa(&mut env, "nativeVelocidadTono", || (), |_| protegido("nativeVelocidadTono", (), || {
        cambiar_tempo(tempo::Ajuste::valido(velocidad as f64, semitonos as f64, mantener_tono == JNI_TRUE));
    }))
}

/// «Siguiente» o «anterior» con crossfade: pasa a la pista `token`, que tiene que ser la que se pidió
/// con nativePrepararSiguiente (lista o preparándose), mezclándola con lo que suena durante `ms`. El
/// cambio se ve en la foto (`pista_actual`) cuando empieza a oírse. false: no se puede (la app abre
/// una sesión nueva, como siempre).
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeSaltar(mut env: EnvUnowned, _yo: JObject, token: jlong, ms: jint) -> jboolean {
    let ok = nativa(&mut env, "nativeSaltar", || false, |_| {
        protegido("nativeSaltar", false, || sesion_actual().is_some_and(|s| s.saltar(token.max(0) as u64, ms.max(0) as u32)))
    });
    if ok { JNI_TRUE } else { JNI_FALSE }
}

/// Hilos por pista DSD que pide el perfil del teléfono (0.21.0; `hilos_dsd` de perfiles_audio.json).
/// 0 = sin valor: los elige el motor. Vale para las pistas que se abran después.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeHilosDsd(mut env: EnvUnowned, _yo: JObject, hilos: jint) {
    nativa(&mut env, "nativeHilosDsd", || (), |_| dsd::fijar_hilos_del_perfil(hilos.max(0) as usize))
}

/// Cancela la pista siguiente. false si el decodificador ya entró en ella.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeCancelarSiguiente(mut env: EnvUnowned, _yo: JObject) -> jboolean {
    let ok = nativa(&mut env, "nativeCancelarSiguiente", || true, |_| {
        protegido("nativeCancelarSiguiente", true, || sesion_actual().map(|s| s.cancelar_siguiente()).unwrap_or(true))
    });
    if ok { JNI_TRUE } else { JNI_FALSE }
}

/// 0.15.0 #3: cierra la sesión `sesion` (si es la actual) para reabrir la canción con otra
/// configuración: fundido de salida como una búsqueda y después se detiene (su flujo AAudio
/// queda estacionado para la sesión nueva si la frecuencia no cambia). Devuelve
/// {"posicion_ms", "token"} donde debe seguir la sesión nueva, o {} si no era la actual.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeCerrarParaReabrir(mut env: EnvUnowned, _yo: JObject, sesion: jlong) -> jstring {
    nativa_texto(&mut env, "nativeCerrarParaReabrir", "{}".to_string(), |_| protegido("nativeCerrarParaReabrir", "{}".to_string(), || {
        let Some(s) = sesion_actual().filter(|s| s.id as i64 == sesion && !s.estado().es_final()) else { return "{}".to_string() };
        let (ms, token) = s.apagar_para_reabrir();
        detener_actual();
        json!({"posicion_ms": ms, "token": token}).to_string()
    }))
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeDetener(mut env: EnvUnowned, _yo: JObject) {
    nativa(&mut env, "nativeDetener", || (), |_| protegido("nativeDetener", (), detener_actual))
}

/// Foto del estado y las métricas de la sesión actual (JSON)
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeEstado(mut env: EnvUnowned, _yo: JObject) -> jstring {
    nativa_texto(&mut env, "nativeEstado", "{}".to_string(), |_| protegido("nativeEstado", "{}".to_string(), || match sesion_actual() {
        Some(s) => s.foto().to_string(),
        None => json!({"estado": EstadoPipeline::Inactivo, "ultimo_sondeo": salida::sondeo_en_cache().map(|x| x.a_json())}).to_string(),
    }))
}

/// Estado ligero para el sondeo del reproductor (sin métricas): ver Sesion::foto_ligera
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeEstadoLigero(mut env: EnvUnowned, _yo: JObject) -> jstring {
    nativa_texto(&mut env, "nativeEstadoLigero", "{}".to_string(), |_| protegido("nativeEstadoLigero", "{}".to_string(), || match sesion_actual() {
        Some(s) => s.foto_ligera().to_string(),
        None => json!({"estado": EstadoPipeline::Inactivo}).to_string(),
    }))
}

/// Eventos con id mayor a `desde` (JSON arreglo)
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeEventos(mut env: EnvUnowned, _yo: JObject, desde: jlong) -> jstring {
    nativa_texto(&mut env, "nativeEventos", "[]".to_string(), |_| protegido("nativeEventos", "[]".to_string(), || {
        serde_json::to_string(&registro().desde(desde.max(0) as u64)).unwrap_or_else(|_| "[]".into())
    }))
}

/// Informe completo de la sesión actual o la última (JSON, o "null")
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeInforme(mut env: EnvUnowned, _yo: JObject) -> jstring {
    nativa_texto(&mut env, "nativeInforme", "null".to_string(), |_| protegido("nativeInforme", "null".to_string(), || match sesion_actual() {
        Some(s) => serde_json::to_string(&s.informe()).unwrap_or_else(|_| "null".into()),
        None => "null".into(),
    }))
}

/// Ecualizador v1: aplica el perfil (JSON v1, ver motor/ECUALIZADOR.md; vacío = sin ecualizador)
/// a la cadena que suena y a las que vengan. Devuelve {"ok": true, "ecualizador": {…resumen}}
/// o {"error": {"codigo", "mensaje"}} (con error no cambia nada).
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeFijarEcualizador(mut env: EnvUnowned, _yo: JObject, perfil: JString) -> jstring {
    let interno = json!({"error": {"codigo": "ERROR_INTERNO", "mensaje": "El motor no pudo aplicar el perfil"}}).to_string();
    nativa_texto(&mut env, "nativeFijarEcualizador", interno.clone(), |env| {
        // null ya no es «sin ecualizador» (eso es ""): se rechaza sin cambiar nada
        let perfil = argumento!(env, perfil, "perfil");
        protegido("nativeFijarEcualizador", interno, || ecualizador::fijar_global(&perfil).to_string())
    })
}

/// 0.16.0 #2b: curva de respuesta de un perfil (solo análisis, ecualizador::curva_respuesta):
/// `frecuencia` = la de salida (Hz), `puntos` = 2…2048 (0 = 256). JSON o {"error": …}.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeRespuestaEcualizador(
    mut env: EnvUnowned, _yo: JObject, perfil: JString, frecuencia: jint, puntos: jint,
) -> jstring {
    let interno = json!({"error": {"codigo": "ERROR_INTERNO", "mensaje": "El motor no pudo calcular la curva"}}).to_string();
    nativa_texto(&mut env, "nativeRespuestaEcualizador", interno.clone(), |env| {
        // #4D: un texto nulo (o ilegible) no es «sin perfil»: con error no se dibuja una curva plana
        let perfil = match leer_texto(env, &perfil, "perfil: se esperaba un texto (\"\" = sin perfil), llegó null") {
            Ok(t) => t,
            Err(e) => return e,
        };
        protegido("nativeRespuestaEcualizador", interno,
            || ecualizador::curva_respuesta(&perfil, frecuencia.max(0) as u32, puntos.max(0) as usize).to_string())
    })
}

/// 0.16.0 #4B: cambia el ecualizador de una pista ya pedida (la actual o la siguiente) por su
/// token. `perfil`: vacío = volver al global; `null` = sin ecualizador; objeto = perfil v1.
/// `hash`: el que la app usa para la memoria del preamp adaptativo (vacío = el del texto).
/// {"ok": true, "token", "eq": {…}} o {"error": {…}} (TOKEN_DESCONOCIDO, SIN_SESION o el del perfil).
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeFijarEcualizadorPista(
    mut env: EnvUnowned, _yo: JObject, token: jlong, perfil: JString, hash: JString,
) -> jstring {
    let interno = json!({"error": {"codigo": "ERROR_INTERNO", "mensaje": "El motor no pudo cambiar el ecualizador de la pista"}}).to_string();
    nativa_texto(&mut env, "nativeFijarEcualizadorPista", interno.clone(), |env| {
        // #4D: null NO es «volver al global» ni «sin EQ» (esos son "" y "null"): se rechaza sin cambiar nada
        let perfil = match leer_texto(env, &perfil, "perfil: se esperaba un texto (\"\" = global, \"null\" = sin EQ, o un perfil v1), llegó null") {
            Ok(t) => t,
            Err(e) => return e,
        };
        // El hash es opcional: null = el del texto. Uno que llega pero no se puede leer, es error.
        let hash = if hash.is_null() { String::new() } else { argumento!(env, hash, "hash") };
        protegido("nativeFijarEcualizadorPista", interno, || match sesion_actual() {
            Some(s) => s.fijar_eq_pista(token.max(0) as u64, &perfil, Some(hash.as_str())).to_string(),
            None => error_json("SIN_SESION", "No hay una sesión sonando"),
        })
    })
}

/// La pantalla del ecualizador se abrió (true) o se cerró (false): con ella abierta el búfer baja
/// a 200 ms (400 con APE y DSD) para que un ajuste se oiga pronto. El aviso vale 30 s: la app
/// lo renueva mientras la pantalla siga abierta; si deja de hacerlo, el búfer vuelve a 1 s.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativePantallaEcualizador(mut env: EnvUnowned, _yo: JObject, abierta: jboolean) {
    nativa(&mut env, "nativePantallaEcualizador", || (), |_| {
        protegido("nativePantallaEcualizador", (), || ecualizador::fijar_pantalla_abierta(abierta != JNI_FALSE))
    })
}

/// Lee la advertencia de contenido (explícito) de un archivo sin decodificar audio ni
/// tocar la sesión que suena. El motor cierra el descriptor. Devuelve el JSON de
/// etiquetas::Advertencia ({"contenido": "EXPLICITO" | "NO_EXPLICITO" | "CENSURADO" |
/// "NO_RECONOCIDO" | "SIN_ETIQUETA" | "NO_DISPONIBLE", "fuente", "valor", "motivo"}).
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeAdvertencia(mut env: EnvUnowned, _yo: JObject, fd: jint, extension: JString) -> jstring {
    // Primero el descriptor: si la extensión no se puede leer, se cierra al regresar
    #[cfg(unix)]
    let archivo = tomar_descriptor(fd);
    let interno = error_json("PANICO_ATRAPADO", "Error interno");
    nativa_texto(&mut env, "nativeAdvertencia", interno.clone(), |env| {
        let extension = argumento!(env, extension, "extension");
        protegido("nativeAdvertencia", interno, move || {
            if fd < 0 { return error_json("DESCRIPTOR_INVALIDO", "Descriptor inválido"); }
            #[cfg(unix)]
            {
                let Some(archivo) = archivo else { return error_json("DESCRIPTOR_INVALIDO", "Descriptor inválido") };
                let a = etiquetas::leer(Box::new(archivo), &extension);
                serde_json::to_string(&a).unwrap_or_else(|e| error_json("JSON", &e.to_string()))
            }
            #[cfg(not(unix))]
            { let _ = extension; error_json("SOLO_ANDROID", "Solo en Android") }
        })
    })
}

/// Metadatos de un archivo para la biblioteca propia (bloque 5b): JSON de `Metadatos`
/// (sin los bytes de la portada; `portada` dice si hay)
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeMetadatos(mut env: EnvUnowned, _yo: JObject, fd: jint, extension: JString) -> jstring {
    // Primero el descriptor: si la extensión no se puede leer, se cierra al regresar
    #[cfg(unix)]
    let archivo = tomar_descriptor(fd);
    let interno = error_json("PANICO_ATRAPADO", "Error interno");
    nativa_texto(&mut env, "nativeMetadatos", interno.clone(), |env| {
        let extension = argumento!(env, extension, "extension");
        protegido("nativeMetadatos", interno, move || {
            if fd < 0 { return error_json("DESCRIPTOR_INVALIDO", "Descriptor inválido"); }
            #[cfg(unix)]
            {
                let Some(archivo) = archivo else { return error_json("DESCRIPTOR_INVALIDO", "Descriptor inválido") };
                serde_json::to_string(&metadatos::leer(Box::new(archivo), &extension)).unwrap_or_else(|e| error_json("JSON", &e.to_string()))
            }
            #[cfg(not(unix))]
            { let _ = extension; error_json("SOLO_ANDROID", "Solo en Android") }
        })
    })
}

/// Qué es un DAC USB y qué acepta (usb/mod.rs), de sus descriptores. Con `fd` (la conexión que abrió la app, que la sigue
/// cerrando ella) se le preguntan además sus frecuencias y su volumen; -1 = solo los descriptores
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeUsbLeer(mut env: EnvUnowned, _yo: JObject, descriptores: JByteArray, fd: jint) -> jstring {
    let interno = error_json("PANICO_ATRAPADO", "Error interno del motor");
    nativa_texto(&mut env, "nativeUsbLeer", interno.clone(), |env| {
        let bytes = match env.convert_byte_array(&descriptores) {
            Ok(b) => b,
            Err(e) => {
                if env.exception_check() { env.exception_clear(); }
                return error_json("ARGUMENTO_INVALIDO", &format!("descriptores: {e}"));
            }
        };
        protegido("nativeUsbLeer", interno, move || {
            #[cfg(target_os = "android")]
            if fd >= 0 { return usb::consultar(&bytes, &mut usb::usbfs::Usbfs(fd)).to_string(); }
            let _ = fd;
            usb::leer(&bytes).to_string()
        })
    })
}

/// Entra al modo USB exclusivo (usb/exclusivo.rs) con un DAC que la app ya tomó. `fd` es suyo: no lo cierra hasta después de
/// nativeUsbSalir. `guardado`: los «originales» de la vez anterior, si la app se cerró sin salir; "" si no. Devuelve el estado y los
/// «originales», o el error. `solo_salida`: la app no tomó la interfaz de control, y Core suelta la de salida cuando no suena nada
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeUsbEntrar(mut env: EnvUnowned, _yo: JObject, descriptores: JByteArray, fd: jint, guardado: JString, solo_salida: jboolean) -> jstring {
    let interno = error_json("PANICO_ATRAPADO", "Error interno del motor");
    nativa_texto(&mut env, "nativeUsbEntrar", interno.clone(), |env| {
        let bytes = match env.convert_byte_array(&descriptores) {
            Ok(b) => b,
            Err(e) => {
                if env.exception_check() { env.exception_clear(); }
                return error_json("ARGUMENTO_INVALIDO", &format!("descriptores: {e}"));
            }
        };
        // Sin poder leerlo se entra igual, como si no hubiera nada guardado
        let guardado = leer_texto(env, &guardado, "").unwrap_or_default();
        protegido("nativeUsbEntrar", interno, move || {
            #[cfg(target_os = "android")]
            return match usb::exclusivo::Exclusivo::preparar_con(&bytes, Arc::new(usb::usbfs::Usbfs(fd)), &guardado, solo_salida) {
                Ok(e) => {
                    let mut j = e.estado();
                    j["originales"] = e.originales();
                    usb::exclusivo::entrar(e);
                    j.to_string()
                }
                Err(e) => error_json("USB_NO_ENTRO", &e),
            };
            #[cfg(not(target_os = "android"))]
            { let _ = (bytes, fd, guardado, solo_salida); error_json("SOLO_ANDROID", "Solo en Android") }
        })
    })
}

/// Calla el DAC y suelta el modo. Al volver, la app ya puede cerrar la conexión. Dice cómo quedó el reloj del DAC, o "" si no tiene
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeUsbSalir(mut env: EnvUnowned, _yo: JObject) -> jstring {
    nativa_texto(&mut env, "nativeUsbSalir", String::new(), |_| protegido("nativeUsbSalir", String::new(), usb::exclusivo::salir))
}

/// Reinicia el DAC después de nativeUsbSalir y de soltar sus interfaces, con la conexión todavía abierta. "" = bien; si no, por qué no
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeUsbReiniciar(mut env: EnvUnowned, _yo: JObject, fd: jint) -> jstring {
    nativa_texto(&mut env, "nativeUsbReiniciar", "Error interno del motor".into(), |_| protegido("nativeUsbReiniciar", "Error interno del motor".into(), move || {
        #[cfg(target_os = "android")]
        return usb::usbfs::reiniciar(fd).err().unwrap_or_default();
        #[cfg(not(target_os = "android"))]
        { let _ = fd; "Solo en Android".into() }
    }))
}

/// Prueba: seguir el ritmo de los DAC asíncronos (usb/retorno.rs)
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeUsbSeguirRetorno(mut env: EnvUnowned, _yo: JObject, si: jboolean) {
    nativa(&mut env, "nativeUsbSeguirRetorno", || (), |_| protegido("nativeUsbSeguirRetorno", (), || usb::exclusivo::seguir_retorno(si)))
}

/// Otra app empezó a sonar por Android, o ya no suena ninguna: retomar el DAC espera a que Android cierre su salida
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeUsbAndroidSuena(mut env: EnvUnowned, _yo: JObject, si: jboolean) {
    nativa(&mut env, "nativeUsbAndroidSuena", || (), |_| protegido("nativeUsbAndroidSuena", (), || usb::exclusivo::android_suena(si)))
}

/// Devolverle el DAC a Android en cada pausa, o quedárselo hasta salir
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeUsbSoltarAlPausar(mut env: EnvUnowned, _yo: JObject, si: jboolean) {
    nativa(&mut env, "nativeUsbSoltarAlPausar", || (), |_| protegido("nativeUsbSoltarAlPausar", (), || usb::exclusivo::soltar_al_pausar(si)))
}

/// En centésimas de dB, 0 o menos; el mínimo de un entero = mudo. Sube poco a poco y baja enseguida
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeUsbVolumen(mut env: EnvUnowned, _yo: JObject, centesimas: jint) {
    nativa(&mut env, "nativeUsbVolumen", || (), |_| protegido("nativeUsbVolumen", (), || { if let Some(e) = usb::exclusivo::activo() { e.fijar_volumen(centesimas); } }))
}

/// Cómo va el modo exclusivo; "" = apagado
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeUsbEstado(mut env: EnvUnowned, _yo: JObject) -> jstring {
    nativa_texto(&mut env, "nativeUsbEstado", String::new(), |_| protegido("nativeUsbEstado", String::new(), || usb::exclusivo::activo().map(|e| e.estado().to_string()).unwrap_or_default()))
}

/// Bytes de la portada incrustada (JPEG/PNG tal cual), o null si no hay
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativePortada(mut env: EnvUnowned, _yo: JObject, fd: jint, extension: JString) -> jbyteArray {
    // Primero el descriptor: si la extensión no se puede leer, se cierra al regresar
    #[cfg(unix)]
    let archivo = tomar_descriptor(fd);
    nativa(&mut env, "nativePortada", std::ptr::null_mut, |env| {
        // Devuelve bytes, no JSON: un texto que no se puede leer da null y queda en los eventos
        let extension = match leer_texto(env, &extension, "extension: se esperaba un texto, llegó null") {
            Ok(t) => t,
            Err(e) => {
                registro().emitir(0, Modulo::Jni, Nivel::Error, "ARGUMENTO_INVALIDO", format!("nativePortada: {e}"), None);
                return std::ptr::null_mut();
            }
        };
        let imagen: Option<Vec<u8>> = protegido("nativePortada", None, move || {
            if fd < 0 { return None; }
            #[cfg(unix)]
            { metadatos::portada(Box::new(archivo?), &extension) }
            #[cfg(not(unix))]
            { let _ = extension; None }
        });
        match imagen.map(|b| env.byte_array_from_slice(&b)) {
            Some(Ok(a)) => a.into_raw(),
            Some(Err(_)) => {
                // Sin memoria para el arreglo: que no quede una excepción pendiente
                if env.exception_check() {
                    env.exception_clear();
                }
                std::ptr::null_mut()
            }
            None => std::ptr::null_mut(),
        }
    })
}

/// Análisis EBU R128 de un archivo sin etiquetas ReplayGain (bloque 4). Lo llama la app en
/// un hilo de fondo; decodifica el archivo completo sin tocar la sesión ni la salida, y nunca
/// escribe en él. Devuelve el ResultadoAnalisis en JSON o {"error": …}.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeAnalizarSonoridad(mut env: EnvUnowned, _yo: JObject, fd: jint, extension: JString) -> jstring {
    // Primero el descriptor: si la extensión no se puede leer, se cierra al regresar
    #[cfg(unix)]
    let archivo = tomar_descriptor(fd);
    let interno = error_json("PANICO", "Error interno del motor");
    nativa_texto(&mut env, "nativeAnalizarSonoridad", interno.clone(), |env| {
        let extension = argumento!(env, extension, "extension");
        protegido("nativeAnalizarSonoridad", interno, move || {
            if fd < 0 {
                return error_json("DESCRIPTOR_INVALIDO", "Android no entregó un descriptor de archivo válido");
            }
            #[cfg(unix)]
            {
                let Some(archivo) = archivo else {
                    return error_json("DESCRIPTOR_INVALIDO", "Android no entregó un descriptor de archivo válido");
                };
                // Revisión del motor: prioridad baja, se puede cancelar y espera mientras suena
                // algo pesado (DSD, APE)
                sesion::bajar_prioridad();
                // Su propio número de petición y su indicador (cancelar lo marca si está aquí)
                let peticion = PeticionAnalisis::nueva();
                let esperar = || sesion_actual().is_some_and(|s| s.deberia_avanzar() && s.es_pesada());
                match replaygain::analizar(Box::new(archivo), &extension, &peticion.parar, &esperar) {
                    Ok(r) => serde_json::to_string(&r).unwrap_or_else(|e| error_json("JSON", &e.to_string())),
                    Err(e) => error_json(e.codigo, &e.mensaje),
                }
            }
            #[cfg(not(unix))]
            { let _ = extension; error_json("SOLO_ANDROID", "Solo en Android") }
        })
    })
}

/// 0.28.0: decodifica el archivo completo y lo mide todo (analisis::InformeArchivo). Con {"error": …} no se
/// supo nada del archivo: ERROR_LECTURA (intentarlo otro día) o ANALISIS_CANCELADO
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeAnalizarArchivo(mut env: EnvUnowned, _yo: JObject, fd: jint, extension: JString) -> jstring {
    // Primero el descriptor: si la extensión no se puede leer, se cierra al regresar
    #[cfg(unix)]
    let archivo = tomar_descriptor(fd);
    let interno = error_json("PANICO", "Error interno del motor");
    nativa_texto(&mut env, "nativeAnalizarArchivo", interno.clone(), |env| {
        let extension = argumento!(env, extension, "extension");
        protegido("nativeAnalizarArchivo", interno, move || {
            #[cfg(unix)]
            {
                let Some(archivo) = archivo else {
                    return error_json("DESCRIPTOR_INVALIDO", "Android no entregó un descriptor de archivo válido");
                };
                sesion::bajar_prioridad();
                let peticion = PeticionAnalisis::en(&ANALISIS_BIBLIOTECA);
                let esperar = || sesion_actual().is_some_and(|s| s.necesita_la_cpu());
                match analisis::analizar_archivo(archivo, &extension, &peticion.parar, &esperar) {
                    Ok(r) => serde_json::to_string(&r).unwrap_or_else(|e| error_json("JSON", &e.to_string())),
                    Err(e) => error_json(e.codigo, &e.mensaje),
                }
            }
            #[cfg(not(unix))]
            { let _ = (fd, extension); error_json("SOLO_ANDROID", "Solo en Android") }
        })
    })
}

/// Detiene el análisis de la biblioteca (vuelve con ANALISIS_CANCELADO); el de ReplayGain sigue
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeCancelarAnalisisBiblioteca(mut env: EnvUnowned, _yo: JObject) {
    nativa(&mut env, "nativeCancelarAnalisisBiblioteca", || (), |_| {
        cancelar_en(&ANALISIS_BIBLIOTECA);
    })
}

/// Análisis de sonoridad en curso o en espera: número de petición y su indicador. Antes había un
/// solo indicador global y cada análisis nuevo lo ponía en false: deshacía la cancelación de los
/// demás.
static ANALISIS: Registro = Mutex::new(Vec::new());
/// Los de la biblioteca van aparte: al cerrar el reproductor se cancela solo el de ReplayGain
static ANALISIS_BIBLIOTECA: Registro = Mutex::new(Vec::new());
type Registro = Mutex<Vec<(u64, Arc<std::sync::atomic::AtomicBool>)>>;
static SIGUIENTE_ANALISIS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);

/// Un análisis registrado: su número y su indicador. Se quita del registro al soltarlo.
struct PeticionAnalisis {
    registro: &'static Registro,
    id: u64,
    parar: Arc<std::sync::atomic::AtomicBool>,
}

impl PeticionAnalisis {
    fn nueva() -> Self {
        Self::en(&ANALISIS)
    }

    fn en(registro: &'static Registro) -> Self {
        let parar = Arc::new(std::sync::atomic::AtomicBool::new(false));
        let id = SIGUIENTE_ANALISIS.fetch_add(1, Relaxed);
        registro.lock().unwrap_or_else(|p| p.into_inner()).push((id, parar.clone()));
        Self { registro, id, parar }
    }
}

impl Drop for PeticionAnalisis {
    fn drop(&mut self) {
        self.registro.lock().unwrap_or_else(|p| p.into_inner()).retain(|(id, _)| *id != self.id);
    }
}

/// Detiene el análisis que corre y los que esperan (vuelven con ANALISIS_CANCELADO). Uno que
/// llegue después no queda cancelado. Devuelve cuántos se cancelaron.
fn cancelar_analisis() -> usize {
    cancelar_en(&ANALISIS)
}

fn cancelar_en(registro: &Registro) -> usize {
    let lista = registro.lock().unwrap_or_else(|p| p.into_inner());
    for (_, parar) in lista.iter() {
        parar.store(true, Relaxed);
    }
    lista.len()
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeCancelarAnalisis(mut env: EnvUnowned, _yo: JObject) {
    nativa(&mut env, "nativeCancelarAnalisis", || (), |_| {
        cancelar_analisis();
    })
}

/// Extensiones que Core sabe leer (bloque 5a): JSON [{"extension", "descripcion"}]
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeFormatosSoportados(mut env: EnvUnowned, _yo: JObject) -> jstring {
    nativa_texto(&mut env, "nativeFormatosSoportados", "[]".to_string(), |_| {
        protegido("nativeFormatosSoportados", "[]".to_string(), || decodificador::formatos_soportados().to_string())
    })
}

/// Detector de salida (0.12.0, bloque 2): frecuencia que Android da a un flujo AAudio
/// sin frecuencia pedida, es decir, la del mezclador de la ruta actual, y su hardware. «{}» = no se pudo.
/// Solo lee: reutiliza el sondeo que ya hace la sesión, sin cambiarlo.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeSondearSalida(mut env: EnvUnowned, _yo: JObject) -> jstring {
    nativa_texto(&mut env, "nativeSondearSalida", "{}".to_string(), |_| protegido("nativeSondearSalida", "{}".to_string(), || {
        #[cfg(target_os = "android")]
        { salida::sondear_mezclador().map(|s| s.a_json().to_string()).unwrap_or_else(|| "{}".into()) }
        #[cfg(not(target_os = "android"))]
        { "{}".to_string() }
    }))
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeVersion(mut env: EnvUnowned, _yo: JObject) -> jstring {
    nativa_texto(&mut env, "nativeVersion", String::new(), |_| env!("CARGO_PKG_VERSION").to_string())
}

#[cfg(test)]
mod pruebas {
    use super::*;

    #[test]
    fn el_descriptor_se_cierra_aunque_se_regrese_antes() {
        use std::os::fd::IntoRawFd;
        let fd = std::fs::File::open("/dev/null").unwrap().into_raw_fd();
        let ruta = format!("/proc/self/fd/{fd}");
        assert!(std::fs::read_link(&ruta).is_ok());
        // Como un regreso temprano (JSON inválido): se suelta sin usarlo
        drop(super::tomar_descriptor(fd));
        assert!(std::fs::read_link(&ruta).is_err(), "quedó abierto");
        assert!(super::tomar_descriptor(-1).is_none());
    }

    /// 0.24.0: lo que se cambia mientras una sesión arranca (ya copió los ajustes y aún no es la actual)
    /// también le llega. Antes le llegaba solo a la anterior
    #[test]
    fn un_ajuste_mientras_arranca_la_sesion_no_se_pierde() {
        let _g = ACTUAL_PRUEBAS.lock().unwrap_or_else(|p| p.into_inner());
        let hilo = || std::thread::spawn(|| {});
        let sesion = || Sesion::nueva(Backend::AAudio, Default::default());
        let (vieja, nueva) = (sesion(), sesion());
        publicar(vieja.clone(), hilo());
        aplicar_crossfade(&nueva);
        aplicar_crossfeed(&nueva);
        aplicar_efectos(&nueva);
        aplicar_tempo(&nueva);
        cambiar_efectos(1 << 8, 250);
        cambiar_crossfade(5_000, true);
        cambiar_crossfeed(2);
        cambiar_tempo(tempo::Ajuste::valido(1.25, 2.0, false));
        publicar(nueva.clone(), hilo());
        for s in [&vieja, &nueva] {
            assert_eq!((s.crossfade_ms.load(Relaxed), s.crossfade_lineal.load(Relaxed)), (5_000, true));
            assert_eq!(s.crossfeed.load(Relaxed), 2);
            assert_eq!(s.efectos.load(Relaxed), 1 << 8);
            let t = &s.foto()["tempo"];
            assert_eq!((t["velocidad"].as_f64(), t["tono"].as_f64(), t["mantener_tono"].as_bool()), (Some(1.25), Some(2.0), Some(false)));
        }
        cambiar_crossfade(0, false);
        cambiar_crossfeed(0);
        cambiar_efectos(0, 0);
        *TEMPO.lock().unwrap() = None;
        *ACTUAL.lock().unwrap() = None;
    }

    #[test]
    fn protegido_atrapa_panicos() {
        let v = protegido("prueba", 7, || -> i32 { panic!("a propósito") });
        assert_eq!(v, 7);
        assert!(registro().desde(0).iter().any(|e| e.codigo == codigo::PANICO_ATRAPADO && e.descripcion.contains("a propósito")));
    }

    #[test]
    fn error_json_es_valido() {
        let v: serde_json::Value = serde_json::from_str(&error_json("X", "dice \"hola\"")).unwrap();
        assert_eq!(v["error"]["codigo"], "X");
    }

    #[test]
    fn esperar_hilo_con_limite() {
        // Un hilo atorado no bloquea a quien detiene la sesión
        let lento = std::thread::spawn(|| std::thread::sleep(std::time::Duration::from_millis(1_500)));
        let t = std::time::Instant::now();
        assert!(!esperar_hilo(lento, std::time::Duration::from_millis(100)));
        assert!(t.elapsed() < std::time::Duration::from_millis(600));
        let rapido = std::thread::spawn(|| {});
        assert!(esperar_hilo(rapido, std::time::Duration::from_secs(2)));
    }

    /// Las pruebas que tocan ACTUAL (la sesión global) no corren a la vez
    static ACTUAL_PRUEBAS: Mutex<()> = Mutex::new(());

    /// 0.19.0 #9: cancelar detiene el análisis que corre y los que esperan; uno que llega después
    /// no queda cancelado (antes, al empezar, cada análisis ponía el indicador global en false)
    #[test]
    fn cancelar_detiene_el_analisis_que_corre_y_los_que_esperan() {
        let wav = || {
            let mut v = b"RIFF".to_vec();
            let n = 48_000 * 4u32;
            v.extend_from_slice(&(36 + n).to_le_bytes());
            v.extend_from_slice(b"WAVEfmt ");
            for x in [16u32.to_le_bytes().to_vec(), 1u16.to_le_bytes().to_vec(), 2u16.to_le_bytes().to_vec(), 48_000u32.to_le_bytes().to_vec(),
                (48_000u32 * 4).to_le_bytes().to_vec(), 4u16.to_le_bytes().to_vec(), 16u16.to_le_bytes().to_vec()] { v.extend(x); }
            v.extend_from_slice(b"data");
            v.extend_from_slice(&n.to_le_bytes());
            v.extend((0..n / 2).flat_map(|i| (((i as f64 * 0.06).sin() * 8_000.0) as i16).to_le_bytes()));
            v
        };
        // Dos análisis «en espera» (como mientras suena un DSD): no avanzan hasta que se cancelen
        let hilos: Vec<_> = (0..2).map(|_| {
            let bytes = wav();
            std::thread::spawn(move || {
                let p = PeticionAnalisis::nueva();
                replaygain::analizar(Box::new(std::io::Cursor::new(bytes)), "wav", &p.parar, &|| true).map(|_| ()).map_err(|e| e.codigo)
            })
        }).collect();
        // Que los dos estén registrados antes de cancelar
        let limite = std::time::Instant::now() + std::time::Duration::from_secs(5);
        while ANALISIS.lock().unwrap().len() < 2 && std::time::Instant::now() < limite {
            std::thread::sleep(std::time::Duration::from_millis(5));
        }
        assert!(cancelar_analisis() >= 2);
        for h in hilos {
            assert_eq!(h.join().unwrap(), Err("ANALISIS_CANCELADO"));
        }
        // El que llega después trabaja normal
        let p = PeticionAnalisis::nueva();
        assert!(!p.parar.load(Relaxed));
        let r = replaygain::analizar(Box::new(std::io::Cursor::new(wav())), "wav", &p.parar, &|| false);
        assert!(r.is_ok(), "{:?}", r.err().map(|e| e.codigo));
        let id = p.id;
        drop(p);
        assert!(ANALISIS.lock().unwrap().iter().all(|(i, _)| *i != id), "al terminar sale del registro");
    }

    /// 0.28.0: cerrar el reproductor no detiene el análisis de la biblioteca, ni al revés
    #[test]
    fn cada_analisis_se_cancela_por_su_lado() {
        let biblioteca = PeticionAnalisis::en(&ANALISIS_BIBLIOTECA);
        cancelar_analisis();
        assert!(!biblioteca.parar.load(Relaxed));
        let otra = PeticionAnalisis::en(&ANALISIS_BIBLIOTECA);
        assert_eq!(cancelar_en(&ANALISIS_BIBLIOTECA), 2);
        assert!(biblioteca.parar.load(Relaxed) && otra.parar.load(Relaxed));
        drop((biblioteca, otra));
        assert_eq!(cancelar_en(&ANALISIS_BIBLIOTECA), 0);
    }

    /// 0.20.0: los ajustes DSD que manda la app llegan tal cual a la pista que se abre
    #[test]
    fn opciones_dsd_de_ida_y_vuelta() {
        let _g = ACTUAL_PRUEBAS.lock().unwrap_or_else(|p| p.into_inner());
        for ligero in [false, true] {
            for en_f32 in [false, true] {
                fijar_opciones_dsd(dsd::OpcionesDsd { ligero, en_f32 });
                assert_eq!(opciones_dsd(), dsd::OpcionesDsd { ligero, en_f32 });
            }
        }
        fijar_opciones_dsd(dsd::OpcionesDsd::default());
        assert_eq!(opciones_dsd(), dsd::OpcionesDsd::default());
    }

    #[test]
    fn validar_pedido_da_los_errores_de_siempre() {
        assert!(validar_pedido("", "").is_ok());
        let (_, plan, pendiente) = validar_pedido("", "PENDIENTE").unwrap();
        assert!(plan.is_none() && pendiente);
        let e = validar_pedido("{no es json", "").unwrap_err();
        assert!(e.contains("REMUESTREO_INVALIDO"), "{e}");
        let e = validar_pedido("", r#"{"mezclador_hz":48000}"#).unwrap_err();
        assert!(e.contains("PLAN_SALIDA_INVALIDO"), "{e}");
    }

    /// 0.19.0 #8: una petición inválida no detiene lo que suena (antes se detenía primero y
    /// después se validaba: la canción actual se cortaba por un plan mal formado)
    #[test]
    fn una_peticion_invalida_no_detiene_lo_que_suena() {
        let _g = ACTUAL_PRUEBAS.lock().unwrap_or_else(|p| p.into_inner());
        let sonando = Sesion::nueva(Backend::AAudio, remuestreo::Remuestreador::Ninguno);
        *ACTUAL.lock().unwrap() = Some(Actual { sesion: sonando.clone(), hilo: None });
        let archivo = || Some(std::fs::File::open("/dev/null").unwrap());
        for (remuestreo, salida, codigo) in [("", r#"{"mezclador_hz":48000}"#, "PLAN_SALIDA_INVALIDO"), ("{no", "", "REMUESTREO_INVALIDO")] {
            let r = reproducir(archivo(), 3, "flac".into(), remuestreo.into(), salida.into(), String::new(), 1, false);
            assert!(r.contains(codigo), "{r}");
            assert!(!sonando.parar.load(Relaxed), "{codigo}: no se detuvo lo que suena");
        }
        let r = reproducir(None, -1, "flac".into(), String::new(), String::new(), String::new(), 1, false);
        assert!(r.contains("DESCRIPTOR_INVALIDO"), "{r}");
        assert!(!sonando.parar.load(Relaxed));
        // Una petición válida sí la detiene
        let _ = reproducir(archivo(), 3, "flac".into(), String::new(), String::new(), String::new(), 1, false);
        assert!(sonando.parar.load(Relaxed));
        *ACTUAL.lock().unwrap() = None;
    }

    #[test]
    fn detener_sin_sesion_no_truena() {
        let _g = ACTUAL_PRUEBAS.lock().unwrap_or_else(|p| p.into_inner());
        detener_actual();
        assert!(sesion_actual().is_none() || sesion_actual().is_some());
    }
}
