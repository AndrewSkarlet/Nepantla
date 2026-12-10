//! AAudio directo con el crate `ndk`. A diferencia de cpal, aquí sí se puede
//! consultar lo que Android aceptó (frecuencia, formato, modo compartido…).

use std::sync::atomic::Ordering::Relaxed;
use std::sync::Arc;

use ndk::audio::{
    AudioCallbackResult, AudioDirection, AudioFormat, AudioPerformanceMode, AudioSharingMode, AudioStream,
    AudioStreamBuilder,
};
use ringbuf::HeapCons;

use super::{llenar, Compartido, FlujoActivo, Peticion};
use crate::contratos::{ErrorMotor, InfoSalida};

struct FlujoAAudio {
    flujo: AudioStream,
}

impl FlujoActivo for FlujoAAudio {
    fn subdesbordamientos_backend(&self) -> Option<i32> {
        Some(self.flujo.x_run_count())
    }
    fn pausar_salida(&self) -> Result<(), String> {
        self.flujo.request_pause().map_err(|e| format!("{e:?}"))
    }
    fn reanudar_salida(&self) -> Result<(), String> {
        self.flujo.request_start().map_err(|e| format!("{e:?}"))
    }
}

impl Drop for FlujoAAudio {
    fn drop(&mut self) {
        let _ = self.flujo.request_stop();
    }
}

fn texto_modo(m: AudioSharingMode) -> String {
    match m {
        AudioSharingMode::Exclusive => "EXCLUSIVO".into(),
        AudioSharingMode::Shared => "COMPARTIDO".into(),
        #[allow(unreachable_patterns)]
        otro => format!("{otro:?}").to_uppercase(),
    }
}

fn texto_formato(f: AudioFormat) -> String {
    match f {
        AudioFormat::PCM_Float => "FLOTANTE_32".into(),
        AudioFormat::PCM_I16 => "ENTERO_16".into(),
        #[allow(unreachable_patterns)]
        otro => format!("{otro:?}").to_uppercase(),
    }
}

fn texto_rendimiento(p: AudioPerformanceMode) -> String {
    match p {
        AudioPerformanceMode::LowLatency => "BAJA_LATENCIA".into(),
        AudioPerformanceMode::PowerSaving => "AHORRO_DE_ENERGIA".into(),
        AudioPerformanceMode::None => "NINGUNO".into(),
        #[allow(unreachable_patterns)]
        otro => format!("{otro:?}").to_uppercase(),
    }
}

pub fn abrir(
    peticion: Peticion,
    mut consumidor: HeapCons<f32>,
    compartido: Arc<Compartido>,
) -> Result<(Box<dyn FlujoActivo>, InfoSalida), ErrorMotor> {
    let comp_datos = compartido.clone();
    let comp_error = compartido.clone();
    let canales = peticion.canales.max(1) as usize;

    let constructor = AudioStreamBuilder::new()
        .map_err(|e| ErrorMotor::fatal("AAUDIO_NO_DISPONIBLE", format!("No se pudo crear el constructor de AAudio: {e:?}")))?
        .direction(AudioDirection::Output)
        .format(AudioFormat::PCM_Float)
        .channel_count(peticion.canales as i32)
        .sample_rate(peticion.frecuencia as i32)
        .performance_mode(AudioPerformanceMode::LowLatency)
        .sharing_mode(if peticion.exclusivo { AudioSharingMode::Exclusive } else { AudioSharingMode::Shared })
        .data_callback(Box::new(move |_flujo, datos, num_frames| {
            // SAFETY: AAudio entrega un búfer de num_frames × canales floats (pedimos PCM_Float)
            let destino = unsafe { std::slice::from_raw_parts_mut(datos as *mut f32, num_frames.max(0) as usize * canales) };
            llenar(destino, &mut consumidor, &comp_datos);
            AudioCallbackResult::Continue
        }))
        .error_callback(Box::new(move |_flujo, error| {
            // Hilo de AAudio (no el de datos): solo se marca, la sesión lo reporta
            comp_error.metricas.errores_salida.fetch_add(1, Relaxed);
            let codigo = match format!("{error:?}") {
                s if s.contains("Disconnected") => 1,
                _ => 2,
            };
            comp_error.error_backend.store(codigo, Relaxed);
        }));

    let flujo = constructor.open_stream().map_err(|e| {
        ErrorMotor::fatal("FLUJO_NO_ABIERTO", format!("AAudio no abrió el flujo a {} Hz: {e:?}", peticion.frecuencia))
    })?;

    let aceptada = flujo.sample_rate().max(0) as u32;
    let canales_aceptados = flujo.channel_count().max(0) as u16;
    let formato = flujo.format();
    let rafaga = flujo.frames_per_burst();
    let capacidad = flujo.buffer_capacity_in_frames();
    let tamano_bufer = flujo.buffer_size_in_frames();

    if aceptada != peticion.frecuencia {
        return Err(ErrorMotor::fatal(
            "FRECUENCIA_NO_ACEPTADA",
            format!("Se pidieron {} Hz y AAudio aceptó {} Hz; el motor aún no remuestrea", peticion.frecuencia, aceptada),
        ));
    }
    if canales_aceptados != peticion.canales {
        return Err(ErrorMotor::fatal(
            "CANALES_NO_ACEPTADOS",
            format!("Se pidieron {} canales y AAudio aceptó {}", peticion.canales, canales_aceptados),
        ));
    }
    if formato != AudioFormat::PCM_Float {
        return Err(ErrorMotor::fatal(
            "FORMATO_SALIDA_NO_ACEPTADO",
            format!("Se pidió FLOTANTE_32 y AAudio aceptó {}", texto_formato(formato)),
        ));
    }

    let mut notas = vec!["El uso de MMAP no se puede consultar con la API pública; el modo EXCLUSIVO concedido implica MMAP".to_string()];
    let modo = flujo.sharing_mode();
    if peticion.exclusivo && modo != AudioSharingMode::Exclusive {
        notas.push("Se pidió modo exclusivo y Android lo negó: el audio pasa por el mezclador".into());
    }

    let info = InfoSalida {
        backend: "AAudio directo".into(),
        dispositivo_id: Some(flujo.device_id()),
        // AAudioStream_isMMapUsed no es API pública del NDK
        mmap_en_uso: None,
        frecuencia_solicitada: Some(peticion.frecuencia),
        frecuencia_aceptada: Some(aceptada),
        canales_solicitados: Some(peticion.canales),
        canales_aceptados: Some(canales_aceptados),
        formato_solicitado: Some("FLOTANTE_32".into()),
        formato_aceptado: Some(texto_formato(formato)),
        modo_compartido: Some(texto_modo(modo)),
        modo_rendimiento: Some(texto_rendimiento(flujo.performance_mode())),
        frames_por_rafaga: Some(rafaga),
        capacidad_bufer_frames: Some(capacidad),
        latencia_estimada_ms: if aceptada > 0 && tamano_bufer > 0 {
            Some(tamano_bufer as f64 * 1000.0 / aceptada as f64)
        } else {
            None
        },
        frecuencia_mezclador_sondeo: None,
        configuraciones_reportadas: vec![],
        notas,
    };

    flujo
        .request_start()
        .map_err(|e| ErrorMotor::fatal("FLUJO_NO_INICIADO", format!("AAudio no pudo iniciar el flujo: {e:?}")))?;

    Ok((Box::new(FlujoAAudio { flujo }), info))
}

/// Abre un flujo sin pedir frecuencia: lo que Android elija es la del mezclador
pub fn sondear_mezclador() -> Option<u32> {
    let flujo = AudioStreamBuilder::new()
        .ok()?
        .direction(AudioDirection::Output)
        .format(AudioFormat::PCM_Float)
        .channel_count(2)
        .sharing_mode(AudioSharingMode::Shared)
        .performance_mode(AudioPerformanceMode::LowLatency)
        .open_stream()
        .ok()?;
    let f = flujo.sample_rate();
    drop(flujo);
    if f > 0 { Some(f as u32) } else { None }
}
