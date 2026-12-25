//! La consola desde Kotlin (com.project.nepantla.MotorConsola)

use std::sync::{Arc, Mutex};

use jni::objects::{JObject, JString};
use jni::sys::{jboolean, jdouble, jint, jstring};
use jni::EnvUnowned;
use serde_json::json;

use super::{candado, Consola};
use crate::{error_json, leer_texto, nativa, nativa_texto, protegido};

/// La que está abierta. La salida tiene su propio candado: abrirla y cerrarla tarda, y las órdenes no esperan a eso
static CONSOLA: Mutex<Option<Arc<Consola>>> = Mutex::new(None);

fn actual() -> Option<Arc<Consola>> { candado(&CONSOLA).clone() }

#[cfg(target_os = "android")]
mod salida {
    use super::*;
    use crate::consola::android::Salida;
    use crate::consola::mezclador::{Mezclador, Orden};

    pub enum Lugar { Nada, Sonando(Salida), /// Sin salida; se intenta otra vez
        Suelto(Box<Mezclador>, std::time::Instant) }
    pub static SALIDA: Mutex<Lugar> = Mutex::new(Lugar::Nada);

    pub fn abrir() -> String {
        let mut lugar = candado(&SALIDA);
        if !matches!(*lugar, Lugar::Nada) { return json!({ "abierta": true }).to_string(); }
        let fs = crate::salida::mezclador_conocido().unwrap_or(crate::salida::plan::MEZCLADOR_POR_DEFECTO);
        let (consola, mezclador) = Consola::nueva(fs);
        match Salida::abrir(mezclador) {
            Ok(s) => {
                *lugar = Lugar::Sonando(s);
                *candado(&CONSOLA) = Some(consola);
                json!({ "abierta": true }).to_string()
            }
            Err((e, _)) => error_json(e.codigo, &e.mensaje),
        }
    }

    pub fn cerrar() {
        let vieja = candado(&CONSOLA).take();
        if let Some(c) = vieja { c.cancelar_cargas(); }
        let mut lugar = candado(&SALIDA);
        *lugar = Lugar::Nada;
    }

    /// Android cierra el flujo al cambiar de dispositivo. Se abre otro con todo en su sitio, pero parado: al quitar los
    /// audífonos no debe seguir por la bocina
    pub fn revisar(c: &Consola) -> serde_json::Value {
        let mut lugar = candado(&SALIDA);
        if matches!(&*lugar, Lugar::Sonando(s) if s.fallo()) {
            if let Lugar::Sonando(s) = std::mem::replace(&mut *lugar, Lugar::Nada) {
                let m = s.cerrar();
                c.ordenar(Orden::PararTodo);
                *lugar = Lugar::Suelto(Box::new(m), std::time::Instant::now());
            }
        }
        if matches!(&*lugar, Lugar::Suelto(_, desde) if *desde <= std::time::Instant::now()) {
            if let Lugar::Suelto(m, _) = std::mem::replace(&mut *lugar, Lugar::Nada) {
                *lugar = match Salida::abrir(*m) {
                    Ok(s) => Lugar::Sonando(s),
                    Err((_, m)) => Lugar::Suelto(Box::new(m), std::time::Instant::now() + std::time::Duration::from_millis(500)),
                };
            }
        }
        match &*lugar {
            Lugar::Sonando(s) => json!({ "abierta": true, "rafaga": s.rafaga, "bufer": s.bufer, "cortes": s.cortes() }),
            _ => json!({ "abierta": false }),
        }
    }
}

#[cfg(not(target_os = "android"))]
mod salida {
    use super::*;
    pub fn abrir() -> String { error_json("SOLO_ANDROID", "Solo en Android") }
    pub fn cerrar() { *candado(&CONSOLA) = None; }
    pub fn revisar(_c: &Consola) -> serde_json::Value { json!({ "abierta": false }) }
}

fn cerrada() -> String { error_json("CONSOLA_CERRADA", "La consola no está abierta") }

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorConsola_nativeAbrir(mut env: EnvUnowned, _yo: JObject) -> jstring {
    let interno = error_json("PANICO", "Error interno del motor");
    nativa_texto(&mut env, "consola.abrir", interno.clone(), |_| protegido("consola.abrir", interno, salida::abrir))
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorConsola_nativeCerrar(mut env: EnvUnowned, _yo: JObject) {
    nativa(&mut env, "consola.cerrar", || (), |_| protegido("consola.cerrar", (), salida::cerrar))
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorConsola_nativeCargar(mut env: EnvUnowned, _yo: JObject, plato: jint, fd: jint, extension: JString) -> jstring {
    // Primero el descriptor: así se cierra aunque algo salga mal
    #[cfg(unix)]
    let archivo = crate::tomar_descriptor(fd);
    let interno = error_json("PANICO", "Error interno del motor");
    nativa_texto(&mut env, "consola.cargar", interno.clone(), |env| {
        let extension = match leer_texto(env, &extension, "extension: se esperaba un texto, llegó null") { Ok(t) => t, Err(e) => return e };
        protegido("consola.cargar", interno, move || {
            #[cfg(unix)]
            {
                let Some(archivo) = archivo else { return error_json("DESCRIPTOR_INVALIDO", "Android no entregó un descriptor de archivo válido") };
                let Some(c) = actual() else { return cerrada() };
                match c.cargar(plato.max(0) as usize, Box::new(archivo), &extension) {
                    Ok(j) => j.to_string(),
                    Err(e) => error_json(e.codigo, &e.mensaje),
                }
            }
            #[cfg(not(unix))]
            { let _ = (plato, fd, extension); error_json("SOLO_ANDROID", "Solo en Android") }
        })
    })
}

/// Busca los golpes de lo que está puesto. `bpm`: el de «Analizar mi música»; NaN si no se sabe
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorConsola_nativeGolpes(mut env: EnvUnowned, _yo: JObject, plato: jint, bpm: jdouble) -> jstring {
    let interno = error_json("PANICO", "Error interno del motor");
    nativa_texto(&mut env, "consola.golpes", interno.clone(), |_| protegido("consola.golpes", interno, move || {
        let Some(c) = actual() else { return cerrada() };
        match c.golpes(plato.max(0) as usize, Some(bpm)) {
            Ok(r) => json!({ "rejilla": r }).to_string(),
            Err(e) => error_json(e.codigo, &e.mensaje),
        }
    }))
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorConsola_nativeMandar(mut env: EnvUnowned, _yo: JObject, que: JString, plato: jint, valor: jdouble) -> jboolean {
    nativa(&mut env, "consola.mandar", || false as jboolean, |env| {
        let Ok(que) = leer_texto(env, &que, "que") else { return false as jboolean };
        protegido("consola.mandar", false, || actual().is_some_and(|c| c.mandar(&que, plato.max(0) as usize, valor))) as jboolean
    })
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorConsola_nativeEstado(mut env: EnvUnowned, _yo: JObject) -> jstring {
    nativa_texto(&mut env, "consola.estado", cerrada(), |_| protegido("consola.estado", cerrada(), || {
        let Some(c) = actual() else { return cerrada() };
        let mut e = c.estado();
        e["salida"] = salida::revisar(&c);
        e.to_string()
    }))
}

/// La velocidad para llevar el ritmo del otro; NaN si están demasiado lejos
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorConsola_nativeIgualar(mut env: EnvUnowned, _yo: JObject, de: jdouble, a: jdouble, velocidad: jdouble) -> jdouble {
    nativa(&mut env, "consola.igualar", || f64::NAN, |_| super::igualar(de, a, velocidad).unwrap_or(f64::NAN))
}
