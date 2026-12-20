//! Nepantla Core: el motor de audio de Nepantla (versión en Cargo.toml).
//!
//! Pipeline: archivo → lector (Symphonia, libopus, APE, WavPack, DSD) → PCM f64 → estéreo con ReplayGain
//! y margen → remuestreo SoXR (f64) → ecualizador → limitador → entero 32 bits (o 16 con dither TPDF)
//! → búfer SPSC → salida AAudio (la del reproductor; cpal/Oboe solo desde el Laboratorio) → Android.
//!
//! Kotlin lo controla por JNI (clase com.project.nepantla.MotorNepantla). Toda
//! función JNI atrapa los pánicos: un error del motor nunca cierra la app.

// En la PC (pruebas) no existe la parte de Android: sus imports quedan sin usar
#![cfg_attr(not(target_os = "android"), allow(unused_imports, dead_code))]

pub mod contratos;
pub mod decodificador;
pub mod dsd;
pub mod ecualizador;
pub mod propios;
pub mod etiquetas;
pub mod generador;
pub mod diagnostico;
pub mod remuestreo;
pub mod replaygain;
pub mod limitador;
pub mod metadatos;
pub mod salida;
pub mod sesion;
#[cfg(test)]
mod pruebas_cadena;
#[cfg(test)]
mod pruebas_formatos;

use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::Ordering::Relaxed;
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;

use jni::objects::{JObject, JString};
use jni::sys::{jboolean, jint, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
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

fn protegido<T>(nombre: &str, por_defecto: T, f: impl FnOnce() -> T) -> T {
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(v) => v,
        Err(p) => {
            let texto = p.downcast_ref::<&str>().map(|s| s.to_string())
                .or_else(|| p.downcast_ref::<String>().cloned())
                .unwrap_or_else(|| "pánico sin mensaje".into());
            registro().emitir(0, Modulo::Jni, Nivel::Error, codigo::PANICO_ATRAPADO, format!("{nombre}: {texto}"), None);
            por_defecto
        }
    }
}

fn a_java(env: &mut JNIEnv, texto: String) -> jstring {
    env.new_string(texto).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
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
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeIniciar(env: JNIEnv, _yo: JObject, contexto: JObject) {
    protegido("nativeIniciar", (), || {
        #[cfg(target_os = "android")]
        {
            android_logger::init_once(android_logger::Config::default().with_tag("NepantlaMotor").with_max_level(log::LevelFilter::Info));
            // cpal y AAudio necesitan el contexto de Android
            if let Ok(vm) = env.get_java_vm() {
                if let Ok(global) = env.new_global_ref(contexto) {
                    unsafe { ndk_context::initialize_android_context(vm.get_java_vm_pointer() as *mut _, global.as_obj().as_raw() as *mut _) };
                    std::mem::forget(global); // Debe vivir mientras viva la app
                }
            }
        }
        #[cfg(not(target_os = "android"))]
        let _ = (env, contexto);
        registro().emitir(0, Modulo::Motor, Nivel::Info, codigo::MOTOR_INICIADO,
            format!("Motor Nepantla {} listo", env!("CARGO_PKG_VERSION")), None);
    })
}

/// Empieza una sesión con el descriptor `fd` (el motor se queda con él).
/// `backend`: 0 = AAudio nativo, 1 = cpal/Oboe. `remuestreo`: JSON de `Remuestreador`
/// (vacío = ninguno). `salida`: JSON de `PlanSalida` del detector (vacío = sin plan: frecuencia
/// del archivo o del mezclador, como antes; "PENDIENTE" = la app lo manda después con
/// nativeFijarPlan y la sesión lo espera antes de abrir la salida). `token`: con qué número
/// identifica la app a esta pista.
/// Devuelve {"sesion": id} o {"error": …}.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeReproducir(
    mut env: JNIEnv, _yo: JObject, fd: jint, extension: JString, backend: jint, remuestreo: JString, salida: JString,
    ganancia: JString, token: jlong, fundido_entrada: jboolean,
) -> jstring {
    let ganancia: String = env.get_string(&ganancia).map(|s| s.into()).unwrap_or_default();
    let extension: String = env.get_string(&extension).map(|s| s.into()).unwrap_or_default();
    let remuestreo: String = env.get_string(&remuestreo).map(|s| s.into()).unwrap_or_default();
    let salida: String = env.get_string(&salida).map(|s| s.into()).unwrap_or_default();
    #[cfg(unix)]
    let archivo = tomar_descriptor(fd);
    let respuesta = protegido("nativeReproducir", error_json("PANICO_ATRAPADO", "Error interno del motor"), move || {
        detener_actual();
        #[cfg(unix)]
        let Some(archivo) = archivo else {
            return error_json("DESCRIPTOR_INVALIDO", "Android no entregó un descriptor de archivo válido");
        };
        #[cfg(not(unix))]
        if fd < 0 {
            return error_json("DESCRIPTOR_INVALIDO", "Android no entregó un descriptor de archivo válido");
        }
        let remuestreador: remuestreo::Remuestreador = if remuestreo.trim().is_empty() {
            Default::default()
        } else {
            match serde_json::from_str(&remuestreo) {
                Ok(r) => r,
                Err(e) => return error_json("REMUESTREO_INVALIDO", &format!("Configuración de remuestreo inválida: {e}")),
            }
        };
        let pendiente = salida.trim() == "PENDIENTE";
        let plan: Option<salida::plan::PlanSalida> = if salida.trim().is_empty() || pendiente {
            None
        } else {
            match serde_json::from_str(&salida) {
                Ok(p) => Some(p),
                Err(e) => return error_json("PLAN_SALIDA_INVALIDO", &format!("Plan de salida inválido: {e}")),
            }
        };
        arrancar_vigilante();
        let sesion = Sesion::nueva(Backend::desde_entero(backend), remuestreador);
        sesion.fijar_plan(plan);
        // 0.15.0 #3: reabre la canción que sonaba (otra configuración): entra con fundido
        if fundido_entrada == JNI_TRUE {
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
                if catch_unwind(AssertUnwindSafe(|| sesion::correr(para_hilo, archivo, extension, token.max(0) as u64, ganancia))).is_err() {
                    s.metricas.errores_fatales.fetch_add(1, Relaxed);
                    s.evento(Modulo::Motor, Nivel::Error, codigo::PANICO_ATRAPADO, "Error interno en el hilo de la sesión", None);
                    s.pasar_a(EstadoPipeline::ErrorFatal);
                }
            });
            match hilo {
                Ok(h) => {
                    if let Ok(mut a) = ACTUAL.lock() {
                        *a = Some(Actual { sesion, hilo: Some(h) });
                    }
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
    });
    a_java(&mut env, respuesta)
}

/// Entrega el plan de salida que la app calculó en segundo plano (vacío = sin plan). Solo
/// para la sesión `sesion` si sigue siendo la actual. true si se entregó.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeFijarPlan(mut env: JNIEnv, _yo: JObject, sesion: jlong, salida: JString) -> jboolean {
    let salida: String = env.get_string(&salida).map(|s| s.into()).unwrap_or_default();
    let hecho = protegido("nativeFijarPlan", false, || {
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
    });
    if hecho { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativePausar(_env: JNIEnv, _yo: JObject, pausa: jboolean) {
    protegido("nativePausar", (), || {
        if let Some(s) = sesion_actual() {
            let pausar = pausa == JNI_TRUE;
            if s.estado().es_final() || s.compartido.pausa.swap(pausar, Relaxed) == pausar {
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
    })
}

/// Busca una posición (ms) en la pista que se oye. false si no se pudo (p. ej. el
/// decodificador ya va en la pista siguiente: la app debe reiniciar la sesión).
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeBuscar(_env: JNIEnv, _yo: JObject, ms: jlong) -> jboolean {
    let ok = protegido("nativeBuscar", false, || sesion_actual().map(|s| s.buscar(ms.max(0) as u64)).unwrap_or(false));
    if ok { JNI_TRUE } else { JNI_FALSE }
}

/// Prepara en segundo plano la pista que sigue a la actual (gapless). El motor se
/// queda con `fd`. Devuelve {"ok": true} o {"error": …}.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativePrepararSiguiente(
    mut env: JNIEnv, _yo: JObject, fd: jint, extension: JString, ganancia: JString, token: jlong,
) -> jstring {
    let extension: String = env.get_string(&extension).map(|s| s.into()).unwrap_or_default();
    let ganancia: String = env.get_string(&ganancia).map(|s| s.into()).unwrap_or_default();
    let respuesta = protegido("nativePrepararSiguiente", error_json("PANICO_ATRAPADO", "Error interno del motor"), || {
        if fd < 0 {
            return error_json("DESCRIPTOR_INVALIDO", "Android no entregó un descriptor de archivo válido");
        }
        #[cfg(unix)]
        {
            use std::os::fd::FromRawFd;
            // SAFETY: Kotlin hizo detachFd(): el descriptor ya es solo del motor
            let archivo = unsafe { std::fs::File::from_raw_fd(fd) };
            let Some(s) = sesion_actual().filter(|s| !s.estado().es_final()) else {
                return error_json("SIN_SESION", "No hay una sesión sonando");
            };
            let fuente = sesion::fuente_de_archivo(&s, archivo, extension, token.max(0) as u64)
                .con_ganancia(peticion_ganancia(&ganancia));
            s.preparar_siguiente(fuente);
            json!({"ok": true, "sesion": s.id}).to_string()
        }
        #[cfg(not(unix))]
        { let _ = (extension, token, ganancia); error_json("SOLO_ANDROID", "Solo en Android") }
    });
    a_java(&mut env, respuesta)
}

/// Cancela la pista siguiente. false si el decodificador ya entró en ella.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeCancelarSiguiente(_env: JNIEnv, _yo: JObject) -> jboolean {
    let ok = protegido("nativeCancelarSiguiente", true, || sesion_actual().map(|s| s.cancelar_siguiente()).unwrap_or(true));
    if ok { JNI_TRUE } else { JNI_FALSE }
}

/// 0.15.0 #3: cierra la sesión `sesion` (si es la actual) para reabrir la canción con otra
/// configuración: fundido de salida como una búsqueda y después se detiene (su flujo AAudio
/// queda estacionado para la sesión nueva si la frecuencia no cambia). Devuelve
/// {"posicion_ms", "token"} donde debe seguir la sesión nueva, o {} si no era la actual.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeCerrarParaReabrir(mut env: JNIEnv, _yo: JObject, sesion: jlong) -> jstring {
    let respuesta = protegido("nativeCerrarParaReabrir", "{}".to_string(), || {
        let Some(s) = sesion_actual().filter(|s| s.id as i64 == sesion && !s.estado().es_final()) else { return "{}".to_string() };
        let (ms, token) = s.apagar_para_reabrir();
        detener_actual();
        json!({"posicion_ms": ms, "token": token}).to_string()
    });
    a_java(&mut env, respuesta)
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeDetener(_env: JNIEnv, _yo: JObject) {
    protegido("nativeDetener", (), detener_actual)
}

/// Foto del estado y las métricas de la sesión actual (JSON)
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeEstado(mut env: JNIEnv, _yo: JObject) -> jstring {
    let texto = protegido("nativeEstado", "{}".to_string(), || match sesion_actual() {
        Some(s) => s.foto().to_string(),
        None => json!({"estado": EstadoPipeline::Inactivo}).to_string(),
    });
    a_java(&mut env, texto)
}

/// Estado ligero para el sondeo del reproductor (sin métricas): ver Sesion::foto_ligera
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeEstadoLigero(mut env: JNIEnv, _yo: JObject) -> jstring {
    let texto = protegido("nativeEstadoLigero", "{}".to_string(), || match sesion_actual() {
        Some(s) => s.foto_ligera().to_string(),
        None => json!({"estado": EstadoPipeline::Inactivo}).to_string(),
    });
    a_java(&mut env, texto)
}

/// Eventos con id mayor a `desde` (JSON arreglo)
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeEventos(mut env: JNIEnv, _yo: JObject, desde: jlong) -> jstring {
    let texto = protegido("nativeEventos", "[]".to_string(), || {
        serde_json::to_string(&registro().desde(desde.max(0) as u64)).unwrap_or_else(|_| "[]".into())
    });
    a_java(&mut env, texto)
}

/// Informe completo de la sesión actual o la última (JSON, o "null")
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeInforme(mut env: JNIEnv, _yo: JObject) -> jstring {
    let texto = protegido("nativeInforme", "null".to_string(), || match sesion_actual() {
        Some(s) => serde_json::to_string(&s.informe()).unwrap_or_else(|_| "null".into()),
        None => "null".into(),
    });
    a_java(&mut env, texto)
}

/// Nivel mínimo de los eventos que se guardan (0 rastreo … 4 error)
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeNivelMinimo(_env: JNIEnv, _yo: JObject, nivel: jint) {
    protegido("nativeNivelMinimo", (), || registro().fijar_nivel_minimo(Nivel::desde_u8(nivel.clamp(0, 4) as u8)))
}

/// Un String de Java: None si es null o no se pudo leer
fn texto_de_java(env: &mut JNIEnv, s: &JString) -> Option<String> {
    if s.is_null() {
        return None;
    }
    env.get_string(s).ok().map(|t| t.into())
}

/// Ecualizador v1: aplica el perfil (JSON v1, ver motor/ECUALIZADOR.md; vacío = sin ecualizador)
/// a la cadena que suena y a las que vengan. Devuelve {"ok": true, "ecualizador": {…resumen}}
/// o {"error": {"codigo", "mensaje"}} (con error no cambia nada).
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeFijarEcualizador(mut env: JNIEnv, _yo: JObject, perfil: JString) -> jstring {
    let perfil: String = env.get_string(&perfil).map(|s| s.into()).unwrap_or_default();
    let texto = protegido("nativeFijarEcualizador",
        json!({"error": {"codigo": "ERROR_INTERNO", "mensaje": "El motor no pudo aplicar el perfil"}}).to_string(),
        || ecualizador::fijar_global(&perfil).to_string());
    a_java(&mut env, texto)
}

/// 0.16.0 #2b: curva de respuesta de un perfil (solo análisis, ecualizador::curva_respuesta):
/// `frecuencia` = la de salida (Hz), `puntos` = 2…2048 (0 = 256). JSON o {"error": …}.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeRespuestaEcualizador(
    mut env: JNIEnv, _yo: JObject, perfil: JString, frecuencia: jint, puntos: jint,
) -> jstring {
    // #4D: un texto nulo (o ilegible) no es «sin perfil»: con error no se dibuja una curva plana
    let Some(perfil) = texto_de_java(&mut env, &perfil) else {
        return a_java(&mut env, error_json("ARGUMENTO_INVALIDO", "perfil: se esperaba un texto (\"\" = sin perfil), llegó null"));
    };
    let texto = protegido("nativeRespuestaEcualizador",
        json!({"error": {"codigo": "ERROR_INTERNO", "mensaje": "El motor no pudo calcular la curva"}}).to_string(),
        || ecualizador::curva_respuesta(&perfil, frecuencia.max(0) as u32, puntos.max(0) as usize).to_string());
    a_java(&mut env, texto)
}

/// 0.16.0 #4B: cambia el ecualizador de una pista ya pedida (la actual o la siguiente) por su
/// token. `perfil`: vacío = volver al global; `null` = sin ecualizador; objeto = perfil v1.
/// `hash`: el que la app usa para la memoria del preamp adaptativo (vacío = el del texto).
/// {"ok": true, "token", "eq": {…}} o {"error": {…}} (TOKEN_DESCONOCIDO, SIN_SESION o el del perfil).
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeFijarEcualizadorPista(
    mut env: JNIEnv, _yo: JObject, token: jlong, perfil: JString, hash: JString,
) -> jstring {
    // #4D: null NO es «volver al global» ni «sin EQ» (esos son "" y "null"): se rechaza sin cambiar nada
    let Some(perfil) = texto_de_java(&mut env, &perfil) else {
        return a_java(&mut env, error_json("ARGUMENTO_INVALIDO", "perfil: se esperaba un texto (\"\" = global, \"null\" = sin EQ, o un perfil v1), llegó null"));
    };
    // El hash es opcional: null = el del texto
    let hash: String = texto_de_java(&mut env, &hash).unwrap_or_default();
    let texto = protegido("nativeFijarEcualizadorPista",
        json!({"error": {"codigo": "ERROR_INTERNO", "mensaje": "El motor no pudo cambiar el ecualizador de la pista"}}).to_string(),
        || match sesion_actual() {
            Some(s) => s.fijar_eq_pista(token.max(0) as u64, &perfil, Some(hash.as_str())).to_string(),
            None => error_json("SIN_SESION", "No hay una sesión sonando"),
        });
    a_java(&mut env, texto)
}

/// La pantalla del ecualizador se abrió (true) o se cerró (false): con ella abierta el búfer baja
/// a 200 ms (400 con APE y DSD) para que un ajuste se oiga pronto. El aviso vale 30 s: la app
/// lo renueva mientras la pantalla siga abierta; si deja de hacerlo, el búfer vuelve a 1 s.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativePantallaEcualizador(_env: JNIEnv, _yo: JObject, abierta: jboolean) {
    protegido("nativePantallaEcualizador", (), || ecualizador::fijar_pantalla_abierta(abierta != JNI_FALSE))
}

/// Escribe un WAV de prueba (0 = PCM16, 1 = PCM24, 2 = Float32) en el descriptor `fd`
/// (el motor lo cierra). Devuelve {"bytes": n, "archivo": nombre} o {"error": …}.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeGenerarPrueba(mut env: JNIEnv, _yo: JObject, fd: jint, formato: jint) -> jstring {
    #[cfg(unix)]
    let archivo = tomar_descriptor(fd);
    let texto = protegido("nativeGenerarPrueba", error_json("PANICO_ATRAPADO", "Error interno"), move || {
        let Some(f) = generador::ArchivoPrueba::desde_codigo(formato) else {
            return error_json("FORMATO_INVALIDO", "Archivo de prueba desconocido");
        };
        if fd < 0 { return error_json("DESCRIPTOR_INVALIDO", "Descriptor inválido"); }
        let datos = f.generar();
        #[cfg(unix)]
        {
            use std::io::Write;
            let Some(mut archivo) = archivo else { return error_json("DESCRIPTOR_INVALIDO", "Descriptor inválido") };
            if let Err(e) = archivo.write_all(&datos).and_then(|_| archivo.flush()) {
                return error_json("ESCRITURA_FALLIDA", &e.to_string());
            }
        }
        json!({"bytes": datos.len(), "archivo": f.nombre()}).to_string()
    });
    a_java(&mut env, texto)
}

/// Lee la advertencia de contenido (explícito) de un archivo sin decodificar audio ni
/// tocar la sesión que suena. El motor cierra el descriptor. Devuelve el JSON de
/// etiquetas::Advertencia ({"contenido": "EXPLICITO" | "NO_EXPLICITO" | "CENSURADO" |
/// "NO_RECONOCIDO" | "SIN_ETIQUETA" | "NO_DISPONIBLE", "fuente", "valor", "motivo"}).
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeAdvertencia(mut env: JNIEnv, _yo: JObject, fd: jint, extension: JString) -> jstring {
    let extension: String = env.get_string(&extension).map(|s| s.into()).unwrap_or_default();
    let texto = protegido("nativeAdvertencia", error_json("PANICO_ATRAPADO", "Error interno"), || {
        if fd < 0 { return error_json("DESCRIPTOR_INVALIDO", "Descriptor inválido"); }
        #[cfg(unix)]
        {
            use std::os::fd::FromRawFd;
            // SAFETY: Kotlin hizo detachFd(): el descriptor es del motor (se cierra al soltar el File)
            let archivo = unsafe { std::fs::File::from_raw_fd(fd) };
            let a = etiquetas::leer(Box::new(archivo), &extension);
            serde_json::to_string(&a).unwrap_or_else(|e| error_json("JSON", &e.to_string()))
        }
        #[cfg(not(unix))]
        { let _ = extension; error_json("SOLO_ANDROID", "Solo en Android") }
    });
    a_java(&mut env, texto)
}

/// Metadatos de un archivo para la biblioteca propia (bloque 5b): JSON de `Metadatos`
/// (sin los bytes de la portada; `portada` dice si hay)
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeMetadatos(mut env: JNIEnv, _yo: JObject, fd: jint, extension: JString) -> jstring {
    let extension: String = env.get_string(&extension).map(|s| s.into()).unwrap_or_default();
    let texto = protegido("nativeMetadatos", error_json("PANICO_ATRAPADO", "Error interno"), || {
        if fd < 0 { return error_json("DESCRIPTOR_INVALIDO", "Descriptor inválido"); }
        #[cfg(unix)]
        {
            use std::os::fd::FromRawFd;
            // SAFETY: Kotlin hizo detachFd(): el descriptor es del motor (se cierra al soltar el File)
            let archivo = unsafe { std::fs::File::from_raw_fd(fd) };
            serde_json::to_string(&metadatos::leer(Box::new(archivo), &extension)).unwrap_or_else(|e| error_json("JSON", &e.to_string()))
        }
        #[cfg(not(unix))]
        { let _ = extension; error_json("SOLO_ANDROID", "Solo en Android") }
    });
    a_java(&mut env, texto)
}

/// Bytes de la portada incrustada (JPEG/PNG tal cual), o null si no hay
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativePortada(env: JNIEnv, _yo: JObject, fd: jint, extension: JString) -> jni::sys::jbyteArray {
    let mut env = env;
    let extension: String = env.get_string(&extension).map(|s| s.into()).unwrap_or_default();
    let imagen: Option<Vec<u8>> = protegido("nativePortada", None, || {
        if fd < 0 { return None; }
        #[cfg(unix)]
        {
            use std::os::fd::FromRawFd;
            // SAFETY: Kotlin hizo detachFd(): el descriptor es del motor
            let archivo = unsafe { std::fs::File::from_raw_fd(fd) };
            metadatos::leer(Box::new(archivo), &extension).imagen
        }
        #[cfg(not(unix))]
        { let _ = extension; None }
    });
    match imagen.and_then(|b| env.byte_array_from_slice(&b).ok()) {
        Some(a) => a.into_raw(),
        None => std::ptr::null_mut(),
    }
}

/// Análisis EBU R128 de un archivo sin etiquetas ReplayGain (bloque 4). Lo llama la app en
/// un hilo de fondo; decodifica el archivo completo sin tocar la sesión ni la salida, y nunca
/// escribe en él. Devuelve el ResultadoAnalisis en JSON o {"error": …}.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeAnalizarSonoridad(mut env: JNIEnv, _yo: JObject, fd: jint, extension: JString) -> jstring {
    let extension: String = env.get_string(&extension).map(|s| s.into()).unwrap_or_default();
    let texto = protegido("nativeAnalizarSonoridad", error_json("PANICO", "Error interno del motor"), || {
        if fd < 0 {
            return error_json("DESCRIPTOR_INVALIDO", "Android no entregó un descriptor de archivo válido");
        }
        #[cfg(unix)]
        {
            use std::os::fd::FromRawFd;
            // SAFETY: Kotlin hizo detachFd(): el descriptor es del motor (se cierra al soltar el File)
            let archivo = unsafe { std::fs::File::from_raw_fd(fd) };
            // Revisión del motor: prioridad baja, se puede cancelar y espera mientras suena
            // algo pesado (DSD, APE)
            sesion::bajar_prioridad();
            ANALISIS_PARAR.store(false, Relaxed);
            let esperar = || sesion_actual().is_some_and(|s| s.deberia_avanzar() && s.es_pesada());
            match replaygain::analizar(Box::new(archivo), &extension, &ANALISIS_PARAR, &esperar) {
                Ok(r) => serde_json::to_string(&r).unwrap_or_else(|e| error_json("JSON", &e.to_string())),
                Err(e) => error_json(e.codigo, &e.mensaje),
            }
        }
        #[cfg(not(unix))]
        { let _ = extension; error_json("SOLO_ANDROID", "Solo en Android") }
    });
    a_java(&mut env, texto)
}

/// Cancela el análisis de sonoridad en curso (vuelve con ANALISIS_CANCELADO)
static ANALISIS_PARAR: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeCancelarAnalisis(_env: JNIEnv, _yo: JObject) {
    ANALISIS_PARAR.store(true, Relaxed);
}

/// Extensiones que Core sabe leer (bloque 5a): JSON [{"extension", "descripcion"}]
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeFormatosSoportados(mut env: JNIEnv, _yo: JObject) -> jstring {
    let texto = protegido("nativeFormatosSoportados", "[]".to_string(), || decodificador::formatos_soportados().to_string());
    a_java(&mut env, texto)
}

/// Detector de salida (0.12.0, bloque 2): frecuencia que Android da a un flujo AAudio
/// sin frecuencia pedida, es decir, la del mezclador de la ruta actual. 0 = desconocida.
/// Solo lee: reutiliza el sondeo que ya hace la sesión, sin cambiarlo.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeSondearMezclador(_env: JNIEnv, _yo: JObject) -> jint {
    protegido("nativeSondearMezclador", 0, || {
        #[cfg(target_os = "android")]
        { salida::sondear_mezclador().map(|s| s.frecuencia as jint).unwrap_or(0) }
        #[cfg(not(target_os = "android"))]
        { 0 }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeVersion(mut env: JNIEnv, _yo: JObject) -> jstring {
    a_java(&mut env, env!("CARGO_PKG_VERSION").to_string())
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

    #[test]
    fn detener_sin_sesion_no_truena() {
        detener_actual();
        assert!(sesion_actual().is_none() || sesion_actual().is_some());
    }
}
