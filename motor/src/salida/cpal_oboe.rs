//! Salida con cpal (Oboe por dentro). cpal no expone la configuración que
//! Android aceptó de verdad: esos campos quedan en null (no se inventan).

use std::sync::atomic::Ordering::Relaxed;
use std::sync::Arc;

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use ringbuf::HeapCons;

use super::{llenar, Compartido, FlujoActivo, Peticion};
use crate::contratos::{ErrorMotor, InfoSalida};

struct FlujoCpal {
    _flujo: cpal::Stream,
}

impl FlujoActivo for FlujoCpal {
    fn subdesbordamientos_backend(&self) -> Option<i32> {
        None
    }
    fn pausar_salida(&self) -> Result<(), String> {
        self._flujo.pause().map_err(|e| e.to_string())
    }
    fn reanudar_salida(&self) -> Result<(), String> {
        self._flujo.play().map_err(|e| e.to_string())
    }
}

pub fn abrir(
    peticion: Peticion,
    mut consumidor: HeapCons<i32>,
    compartido: Arc<Compartido>,
) -> Result<(Box<dyn FlujoActivo>, InfoSalida), ErrorMotor> {
    let host = cpal::default_host();
    let dispositivo = host
        .default_output_device()
        .ok_or_else(|| ErrorMotor::fatal("SIN_DISPOSITIVO_SALIDA", "cpal no encontró salida de audio"))?;

    // Lo que el backend dice soportar (rangos), solo como referencia
    let mut reportadas = Vec::new();
    let mut frecuencia_en_rango = None;
    if let Ok(configs) = dispositivo.supported_output_configs() {
        for c in configs {
            reportadas.push(format!(
                "{} canales, {}–{} Hz, {:?}",
                c.channels(),
                c.min_sample_rate().0,
                c.max_sample_rate().0,
                c.sample_format()
            ));
            if c.channels() == peticion.canales
                && c.min_sample_rate().0 <= peticion.frecuencia
                && peticion.frecuencia <= c.max_sample_rate().0
            {
                frecuencia_en_rango = Some(true);
            }
        }
        if frecuencia_en_rango.is_none() && !reportadas.is_empty() {
            frecuencia_en_rango = Some(false);
        }
    }
    if frecuencia_en_rango == Some(false) {
        return Err(ErrorMotor::fatal(
            "FRECUENCIA_NO_ACEPTADA",
            format!("cpal no reporta soporte para {} Hz con {} canales", peticion.frecuencia, peticion.canales),
        ));
    }

    let config = cpal::StreamConfig {
        channels: peticion.canales,
        sample_rate: cpal::SampleRate(peticion.frecuencia),
        buffer_size: cpal::BufferSize::Default,
    };
    let comp_datos = compartido.clone();
    let comp_error = compartido;
    let flujo = dispositivo
        .build_output_stream(
            &config,
            // El búfer es entero de 32 bits: llenar() lo convierte a float en el callback
            move |datos: &mut [f32], _| llenar(datos, &mut consumidor, &comp_datos),
            move |_e| {
                comp_error.metricas.errores_salida.fetch_add(1, Relaxed);
                comp_error.error_backend.store(2, Relaxed);
            },
            None,
        )
        .map_err(|e| ErrorMotor::fatal("FLUJO_NO_ABIERTO", format!("cpal no abrió el flujo: {e}")))?;
    flujo
        .play()
        .map_err(|e| ErrorMotor::fatal("FLUJO_NO_INICIADO", format!("cpal no pudo iniciar el flujo: {e}")))?;

    let info = InfoSalida {
        backend: "cpal / Oboe".into(),
        dispositivo_id: None,
        mmap_en_uso: None,
        frecuencia_solicitada: Some(peticion.frecuencia),
        frecuencia_aceptada: None,
        canales_solicitados: Some(peticion.canales),
        canales_aceptados: None,
        formato_solicitado: Some("FLOTANTE_32".into()),
        formato_aceptado: None,
        modo_compartido: None,
        modo_rendimiento: None,
        frames_por_rafaga: None,
        capacidad_bufer_frames: None,
        latencia_estimada_ms: None,
        frecuencia_mezclador_sondeo: None,
        // Oboe pide MEDIA / MUSIC por defecto, pero cpal no deja consultarlo
        uso: None,
        contenido: None,
        configuraciones_reportadas: reportadas,
        notas: vec!["cpal no permite consultar la configuración aceptada: esos valores quedan como desconocidos".into()],
        reutilizado: false,
    };
    Ok((Box::new(FlujoCpal { _flujo: flujo }), info))
}
