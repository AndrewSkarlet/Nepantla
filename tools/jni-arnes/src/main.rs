//! Arnés JNI del motor: llama a las funciones nativas de lib.rs (Java_com_project_nepantla_…)
//! con una JVM real y -Xcheck:jni. Comprueba que ningún pánico ni excepción cruce a Java, que un
//! texto null o ilegible dé ARGUMENTO_INVALIDO y que los descriptores se cierren siempre.
//! Termina con código 1 si algo falla. Cómo correrlo: README.md.
use jni::objects::{JObject, JString};
use jni::sys::{jstring, JNI_TRUE};
use jni::{EnvUnowned, InitArgsBuilder, JNIVersion, JavaVM};
use nepantla_motor::*;
use std::os::fd::IntoRawFd;

fn abierto(fd: i32) -> bool { std::fs::read_link(format!("/proc/self/fd/{fd}")).is_ok() }
fn fd_nuevo() -> i32 { std::fs::File::open("/dev/null").unwrap().into_raw_fd() }

fn main() {
    let args = InitArgsBuilder::new().version(JNIVersion::V1_8).option("-Xcheck:jni").build().unwrap();
    let jvm = JavaVM::new(args).unwrap();
    let resultado = jvm.attach_current_thread(|env| -> jni::errors::Result<u32> {
        let raw = env.get_raw();
        let un = || unsafe { EnvUnowned::from_raw(raw) };
        let texto = |env: &mut jni::Env, j: jstring| -> String {
            if j.is_null() { return "<null>".into() }
            let s = unsafe { JString::from_raw(env, j) };
            s.try_to_string(env).unwrap()
        };
        let mut fallos = 0;
        let mut revisar = |nombre: &str, ok: bool, detalle: &str| {
            println!("[{}] {nombre}: {detalle}", if ok { "OK" } else { "FALLA" });
            if !ok { fallos += 1 }
        };
        let codigo = |t: &str| serde_json::from_str::<serde_json::Value>(t).ok()
            .and_then(|v| v["error"]["codigo"].as_str().map(String::from)).unwrap_or_default();

        // nativeIniciar con contexto null (ya no lo usa)
        Java_com_project_nepantla_MotorNepantla_nativeIniciar(un(), JObject::null(), JObject::null());
        revisar("nativeIniciar", !env.exception_check(), "sin excepción");

        let v = Java_com_project_nepantla_MotorNepantla_nativeVersion(un(), JObject::null());
        let v = texto(env, v);
        revisar("nativeVersion", !v.is_empty() && v != "<null>", &v);

        // Perfil null → ARGUMENTO_INVALIDO; "" → sin EQ (ok)
        let r = Java_com_project_nepantla_MotorNepantla_nativeFijarEcualizador(un(), JObject::null(), JString::null());
        let r = texto(env, r);
        revisar("nativeFijarEcualizador(null)", codigo(&r) == "ARGUMENTO_INVALIDO", &r);
        let vacio = env.new_string("")?;
        let r = Java_com_project_nepantla_MotorNepantla_nativeFijarEcualizador(un(), JObject::null(), vacio);
        let r = texto(env, r);
        revisar("nativeFijarEcualizador(\"\")", r.contains("\"ok\":true"), &r);

        // Arreglo de la rama del EQ: mensaje propio para null
        let r = Java_com_project_nepantla_MotorNepantla_nativeRespuestaEcualizador(un(), JObject::null(), JString::null(), 48_000, 0);
        let r = texto(env, r);
        revisar("nativeRespuestaEcualizador(null)", codigo(&r) == "ARGUMENTO_INVALIDO" && r.contains("sin perfil"), &r);
        let r = Java_com_project_nepantla_MotorNepantla_nativeFijarEcualizadorPista(un(), JObject::null(), 1, JString::null(), JString::null());
        let r = texto(env, r);
        revisar("nativeFijarEcualizadorPista(null, null)", codigo(&r) == "ARGUMENTO_INVALIDO" && r.contains("global"), &r);
        // hash null es opcional: con perfil válido pasa a buscar la sesión
        let p = env.new_string("")?;
        let r = Java_com_project_nepantla_MotorNepantla_nativeFijarEcualizadorPista(un(), JObject::null(), 1, p, JString::null());
        let r = texto(env, r);
        revisar("nativeFijarEcualizadorPista(\"\", hash null)", codigo(&r) == "SIN_SESION", &r);

        // Texto UTF-16 con un sustituto suelto (no es Unicode válido): sin pánico ni excepción
        let malo: jstring = unsafe {
            let chars: [u16; 3] = [0x0041, 0xD800, 0x0042];
            ((**raw).v1_1.NewString)(raw as *mut _, chars.as_ptr(), 3)
        };
        let malo = unsafe { JString::from_raw(env, malo) };
        let r = Java_com_project_nepantla_MotorNepantla_nativeFijarEcualizador(un(), JObject::null(), malo);
        let r = texto(env, r);
        revisar("nativeFijarEcualizador(sustituto suelto)", !env.exception_check() && !r.is_empty(), &r);

        // Con archivo: argumento null → ARGUMENTO_INVALIDO y el descriptor se cierra igual
        for nombre in ["nativeAdvertencia", "nativeMetadatos", "nativeAnalizarSonoridad"] {
            let fd = fd_nuevo();
            let r = match nombre {
                "nativeAdvertencia" => Java_com_project_nepantla_MotorNepantla_nativeAdvertencia(un(), JObject::null(), fd, JString::null()),
                "nativeMetadatos" => Java_com_project_nepantla_MotorNepantla_nativeMetadatos(un(), JObject::null(), fd, JString::null()),
                _ => Java_com_project_nepantla_MotorNepantla_nativeAnalizarSonoridad(un(), JObject::null(), fd, JString::null()),
            };
            let r = texto(env, r);
            revisar(&format!("{nombre}(null)"), codigo(&r) == "ARGUMENTO_INVALIDO" && !abierto(fd), &format!("{r} · fd abierto: {}", abierto(fd)));
        }
        // Con extensión válida: lee /dev/null y cierra el descriptor
        let fd = fd_nuevo();
        let ext = env.new_string("flac")?;
        let r = Java_com_project_nepantla_MotorNepantla_nativeMetadatos(un(), JObject::null(), fd, ext);
        let r = texto(env, r);
        revisar("nativeMetadatos(\"flac\")", !r.is_empty() && !abierto(fd), &format!("{} · fd abierto: {}", &r[..r.len().min(80)], abierto(fd)));
        // Descriptor inválido
        let ext = env.new_string("flac")?;
        let r = Java_com_project_nepantla_MotorNepantla_nativeAdvertencia(un(), JObject::null(), -1, ext);
        let r = texto(env, r);
        revisar("nativeAdvertencia(fd -1)", codigo(&r) == "DESCRIPTOR_INVALIDO", &r);

        // nativeReproducir: extensión null → ARGUMENTO_INVALIDO y el descriptor se cierra
        let fd = fd_nuevo();
        let (a, b, c) = (env.new_string("")?, env.new_string("")?, env.new_string("")?);
        let r = Java_com_project_nepantla_MotorNepantla_nativeReproducir(un(), JObject::null(), fd, JString::null(), a, b, c, 5, false);
        let r = texto(env, r);
        revisar("nativeReproducir(extension null)", codigo(&r) == "ARGUMENTO_INVALIDO" && !abierto(fd), &format!("{r} · fd abierto: {}", abierto(fd)));
        // Con todo válido: en la PC no suena (SOLO_ANDROID), pero el descriptor se cierra
        let fd = fd_nuevo();
        let (e, a, b, c) = (env.new_string("flac")?, env.new_string("")?, env.new_string("")?, env.new_string("")?);
        let r = Java_com_project_nepantla_MotorNepantla_nativeReproducir(un(), JObject::null(), fd, e, a, b, c, 5, false);
        let r = texto(env, r);
        revisar("nativeReproducir(válido, PC)", codigo(&r) == "SOLO_ANDROID" && !abierto(fd), &format!("{r} · fd abierto: {}", abierto(fd)));
        // Plan inválido: mismo error que antes
        let fd = fd_nuevo();
        let (e, a, b, c) = (env.new_string("flac")?, env.new_string("")?, env.new_string("{\"mezclador_hz\":48000}")?, env.new_string("")?);
        let r = Java_com_project_nepantla_MotorNepantla_nativeReproducir(un(), JObject::null(), fd, e, a, b, c, 5, false);
        let r = texto(env, r);
        revisar("nativeReproducir(plan sin flotante)", codigo(&r) == "PLAN_SALIDA_INVALIDO" && !abierto(fd), &r);

        // nativePrepararSiguiente: null → ARGUMENTO_INVALIDO, descriptor cerrado
        let fd = fd_nuevo();
        let g = env.new_string("")?;
        let r = Java_com_project_nepantla_MotorNepantla_nativePrepararSiguiente(un(), JObject::null(), fd, JString::null(), g, 6);
        let r = texto(env, r);
        revisar("nativePrepararSiguiente(null)", codigo(&r) == "ARGUMENTO_INVALIDO" && !abierto(fd), &r);
        let fd = fd_nuevo();
        let (e, g) = (env.new_string("flac")?, env.new_string("")?);
        let r = Java_com_project_nepantla_MotorNepantla_nativePrepararSiguiente(un(), JObject::null(), fd, e, g, 6);
        let r = texto(env, r);
        revisar("nativePrepararSiguiente(sin sesión)", codigo(&r) == "SIN_SESION" && !abierto(fd), &r);

        // nativePortada: null → null y descriptor cerrado
        let fd = fd_nuevo();
        let r = Java_com_project_nepantla_MotorNepantla_nativePortada(un(), JObject::null(), fd, JString::null());
        revisar("nativePortada(null)", r.is_null() && !abierto(fd), &format!("null: {} · fd abierto: {}", r.is_null(), abierto(fd)));

        // nativeFijarPlan: null → false (sin sesión también es false)
        let r = Java_com_project_nepantla_MotorNepantla_nativeFijarPlan(un(), JObject::null(), 1, JString::null());
        revisar("nativeFijarPlan(null)", r != JNI_TRUE, "false");

        // Las de estado
        let r = Java_com_project_nepantla_MotorNepantla_nativeEstado(un(), JObject::null());
        let r = texto(env, r);
        revisar("nativeEstado", r.contains("estado"), &r[..r.len().min(80)]);
        let r = Java_com_project_nepantla_MotorNepantla_nativeEventos(un(), JObject::null(), 0);
        let r = texto(env, r);
        revisar("nativeEventos", r.contains("ARGUMENTO_INVALIDO") && r.contains("MOTOR_INICIADO"), "registra ARGUMENTO_INVALIDO de FijarPlan/Portada y MOTOR_INICIADO");
        let r = Java_com_project_nepantla_MotorNepantla_nativeFormatosSoportados(un(), JObject::null());
        let r = texto(env, r);
        revisar("nativeFormatosSoportados", r.starts_with('['), &r[..r.len().min(60)]);
        Java_com_project_nepantla_MotorNepantla_nativePausar(un(), JObject::null(), JNI_TRUE);
        Java_com_project_nepantla_MotorNepantla_nativeDetener(un(), JObject::null());
        Java_com_project_nepantla_MotorNepantla_nativeCancelarAnalisis(un(), JObject::null());
        let _ = Java_com_project_nepantla_MotorNepantla_nativeSondearMezclador(un(), JObject::null());
        revisar("pausar/detener/cancelar/sondear", !env.exception_check(), "sin excepción");

        println!("\nfallos: {fallos}");
        Ok(fallos)
    });
    match resultado {
        Ok(0) => {}
        Ok(_) => std::process::exit(1),
        Err(e) => {
            eprintln!("La JVM falló: {e}");
            std::process::exit(2);
        }
    }
}
