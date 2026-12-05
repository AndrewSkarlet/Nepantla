//! Motor de audio de Nepantla (fase 1: laboratorio)
//!
//! - Decodifica con Symphonia (FLAC, ALAC, WAV, AIFF, MP3, AAC, Vorbis…).
//! - Sale por AAudio (vía cpal) a la frecuencia original del archivo.
//! - Kotlin lo controla por JNI (clase com.project.nepantla.MotorNepantla).
//!
//! Hilos: uno de "reproducción" que decodifica y mantiene viva la salida, y el
//! hilo de audio de AAudio que lee del búfer circular.

use std::fs::File;
use std::os::fd::FromRawFd;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;
use std::time::Duration;

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use jni::objects::{JObject, JString};
use jni::sys::{jboolean, jint, jlong, jstring};
use jni::JNIEnv;
use ringbuf::traits::{Consumer, Observer, Producer, Split};
use ringbuf::HeapRb;
use symphonia::core::audio::SampleBuffer;
use symphonia::core::codecs::DecoderOptions;
use symphonia::core::formats::FormatOptions;
use symphonia::core::io::MediaSourceStream;
use symphonia::core::meta::MetadataOptions;
use symphonia::core::probe::Hint;

struct Control {
    parar: Arc<AtomicBool>,
    pausa: Arc<AtomicBool>,
    cuadros: Arc<AtomicU64>, // Cuadros (frames) ya enviados al DAC
    terminado: Arc<AtomicBool>,
    frecuencia: u32,
    duracion_ms: u64,
    hilo: Option<JoinHandle<()>>,
}

static MOTOR: Mutex<Option<Control>> = Mutex::new(None);

// ---------- JNI ----------

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeIniciar(env: JNIEnv, _yo: JObject, contexto: JObject) {
    android_logger::init_once(android_logger::Config::default().with_tag("NepantlaMotor").with_max_level(log::LevelFilter::Info));
    // cpal necesita el contexto de Android para hablar con AAudio
    if let Ok(vm) = env.get_java_vm() {
        if let Ok(global) = env.new_global_ref(contexto) {
            unsafe { ndk_context::initialize_android_context(vm.get_java_vm_pointer() as *mut _, global.as_obj().as_raw() as *mut _) };
            std::mem::forget(global); // Debe vivir mientras viva la app
        }
    }
    log::info!("Motor Nepantla iniciado");
}

/// Abre el archivo (descriptor `fd`, el motor se queda con él) y empieza a sonar.
/// Devuelve un JSON con lo que detectó Symphonia, o {"error": "..."}.
#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeReproducir(env: JNIEnv, _yo: JObject, fd: jint, extension: JString) -> jstring {
    let mut env = env;
    let ext: String = env.get_string(&extension).map(|s| s.into()).unwrap_or_default();
    detener();
    let resultado = match reproducir(fd, &ext) {
        Ok(info) => info,
        Err(e) => format!("{{\"error\":\"{}\"}}", e.replace('"', "'")),
    };
    env.new_string(resultado).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativePausar(_env: JNIEnv, _yo: JObject, pausar: jboolean) {
    if let Some(c) = MOTOR.lock().unwrap().as_ref() {
        c.pausa.store(pausar != 0, Ordering::Relaxed);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeDetener(_env: JNIEnv, _yo: JObject) {
    detener();
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativePosicionMs(_env: JNIEnv, _yo: JObject) -> jlong {
    match MOTOR.lock().unwrap().as_ref() {
        Some(c) if c.frecuencia > 0 => (c.cuadros.load(Ordering::Relaxed) * 1000 / c.frecuencia as u64) as jlong,
        _ => 0,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeDuracionMs(_env: JNIEnv, _yo: JObject) -> jlong {
    MOTOR.lock().unwrap().as_ref().map(|c| c.duracion_ms as jlong).unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_project_nepantla_MotorNepantla_nativeTerminado(_env: JNIEnv, _yo: JObject) -> jboolean {
    MOTOR.lock().unwrap().as_ref().map(|c| c.terminado.load(Ordering::Relaxed) as jboolean).unwrap_or(1)
}

// ---------- Motor ----------

fn detener() {
    let anterior = MOTOR.lock().unwrap().take();
    if let Some(mut c) = anterior {
        c.parar.store(true, Ordering::Relaxed);
        if let Some(h) = c.hilo.take() {
            let _ = h.join();
        }
    }
}

fn reproducir(fd: i32, extension: &str) -> Result<String, String> {
    let archivo = unsafe { File::from_raw_fd(fd) };
    let fuente = MediaSourceStream::new(Box::new(archivo), Default::default());
    let mut pista = Hint::new();
    if !extension.is_empty() {
        pista.with_extension(extension);
    }
    let sondeo = symphonia::default::get_probe()
        .format(&pista, fuente, &FormatOptions::default(), &MetadataOptions::default())
        .map_err(|e| format!("No se reconoce el formato: {e}"))?;
    let mut formato = sondeo.format;
    let pista = formato.default_track().ok_or("El archivo no tiene pista de audio")?.clone();
    let parametros = pista.codec_params.clone();
    let frecuencia = parametros.sample_rate.ok_or("Frecuencia desconocida")?;
    let canales = parametros.channels.map(|c| c.count()).unwrap_or(2);
    let bits = parametros.bits_per_sample.unwrap_or(0);
    let duracion_ms = parametros.n_frames.map(|n| n * 1000 / frecuencia as u64).unwrap_or(0);
    let codec = symphonia::default::get_codecs()
        .get_codec(parametros.codec)
        .map(|d| d.short_name)
        .unwrap_or("desconocido");
    let mut decodificador = symphonia::default::get_codecs()
        .make(&parametros, &DecoderOptions::default())
        .map_err(|e| format!("Symphonia no puede decodificar «{codec}»: {e}"))?;

    // Salida AAudio a la frecuencia original, siempre estéreo
    let anfitrion = cpal::default_host();
    let dispositivo = anfitrion.default_output_device().ok_or("No hay salida de audio")?;
    let config = cpal::StreamConfig {
        channels: 2,
        sample_rate: cpal::SampleRate(frecuencia),
        buffer_size: cpal::BufferSize::Default,
    };

    // Búfer circular de ~1 s entre el decodificador y AAudio
    let anillo = HeapRb::<f32>::new(frecuencia as usize * 2);
    let (mut productor, mut consumidor) = anillo.split();

    let parar = Arc::new(AtomicBool::new(false));
    let pausa = Arc::new(AtomicBool::new(false));
    let cuadros = Arc::new(AtomicU64::new(0));
    let terminado = Arc::new(AtomicBool::new(false));

    let (p2, c2) = (pausa.clone(), cuadros.clone());
    let (parar_h, terminado_h) = (parar.clone(), terminado.clone());
    let pista_id = pista.id;

    let hilo = std::thread::Builder::new().name("nepantla-reproduccion".into()).spawn(move || {
        let flujo = dispositivo.build_output_stream(
            &config,
            move |datos: &mut [f32], _| {
                if p2.load(Ordering::Relaxed) {
                    datos.fill(0.0);
                    return;
                }
                let leidos = consumidor.pop_slice(datos);
                datos[leidos..].fill(0.0);
                c2.fetch_add((leidos / 2) as u64, Ordering::Relaxed);
            },
            |e| log::error!("Error de salida AAudio: {e}"),
            None,
        );
        let flujo = match flujo {
            Ok(f) => f,
            Err(e) => {
                log::error!("No se pudo abrir AAudio a {frecuencia} Hz: {e}");
                terminado_h.store(true, Ordering::Relaxed);
                return;
            }
        };
        let _ = flujo.play();

        let mut temporal: Vec<f32> = Vec::new();
        'decodificar: while !parar_h.load(Ordering::Relaxed) {
            let paquete = match formato.next_packet() {
                Ok(p) => p,
                Err(_) => break, // Fin del archivo (o error de lectura)
            };
            if paquete.track_id() != pista_id {
                continue;
            }
            let decodificado = match decodificador.decode(&paquete) {
                Ok(d) => d,
                Err(e) => {
                    log::warn!("Paquete dañado, se salta: {e}");
                    continue;
                }
            };
            let mut muestras = SampleBuffer::<f32>::new(decodificado.capacity() as u64, *decodificado.spec());
            muestras.copy_interleaved_ref(decodificado);
            // A estéreo: mono se duplica; más de 2 canales, se toman los 2 primeros
            temporal.clear();
            for cuadro in muestras.samples().chunks(canales.max(1)) {
                let i = cuadro[0];
                let d = if canales > 1 { cuadro[1] } else { cuadro[0] };
                temporal.push(i);
                temporal.push(d);
            }
            let mut enviados = 0;
            while enviados < temporal.len() {
                if parar_h.load(Ordering::Relaxed) {
                    break 'decodificar;
                }
                enviados += productor.push_slice(&temporal[enviados..]);
                if enviados < temporal.len() {
                    std::thread::sleep(Duration::from_millis(5)); // Búfer lleno: esperar a AAudio
                }
            }
        }
        // Dejar que suene lo que queda en el búfer
        while !parar_h.load(Ordering::Relaxed) && productor.occupied_len() > 0 {
            std::thread::sleep(Duration::from_millis(20));
        }
        terminado_h.store(true, Ordering::Relaxed);
        drop(flujo);
    }).map_err(|e| e.to_string())?;

    *MOTOR.lock().unwrap() = Some(Control {
        parar,
        pausa,
        cuadros,
        terminado,
        frecuencia,
        duracion_ms,
        hilo: Some(hilo),
    });

    Ok(format!(
        "{{\"codec\":\"{codec}\",\"frecuencia\":{frecuencia},\"bits\":{bits},\"canales\":{canales},\"duracionMs\":{duracion_ms}}}"
    ))
}
