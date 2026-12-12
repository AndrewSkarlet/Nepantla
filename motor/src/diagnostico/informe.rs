//! Parte del informe de diagnóstico que genera el motor (Kotlin le agrega los
//! datos de la app y del teléfono). JSON versionado; lo desconocido es null.

use serde::Serialize;

use crate::contratos::{DescriptorFlujo, ErrorMotor, InfoOrigen, InfoSalida};
use crate::diagnostico::eventos::Evento;
use crate::diagnostico::metricas::FotoMetricas;

pub const VERSION_ESQUEMA: u32 = 3;

#[derive(Serialize)]
pub struct InformeMotor {
    pub version_esquema: u32,
    pub version_motor: &'static str,
    pub id_sesion: u64,
    pub backend_salida: String,
    pub exclusivo_pedido: bool,
    pub duracion_sesion_ms: u64,
    pub estado_final: String,
    pub motivo_terminacion: Option<String>,
    pub origen: Option<InfoOrigen>,
    pub decodificador: SeccionDecodificador,
    pub pcm: Option<DescriptorFlujo>,
    pub conversiones_aplicadas: Vec<String>,
    pub remuestreo: Option<crate::sesion::InfoRemuestreo>,
    pub dsp: SeccionDsp,
    pub salida: Option<InfoSalida>,
    /// Lo que llega físicamente al DAC: nunca verificado desde la app
    pub dac: SeccionDac,
    pub metricas: FotoMetricas,
    pub eventos: Vec<Evento>,
    pub errores: Vec<ErrorMotor>,
    pub limitaciones: Vec<String>,
}

#[derive(Serialize)]
pub struct SeccionDecodificador {
    pub backend: &'static str,
    pub nombre: Option<String>,
}

#[derive(Serialize)]
pub struct SeccionDac {
    pub verificado: bool,
    pub nota: &'static str,
}

impl SeccionDac {
    pub fn no_verificado() -> Self {
        Self {
            verificado: false,
            nota: "Android no da evidencia de la frecuencia y el formato físicos del DAC. Lo aceptado por AAudio es lo que entra al sistema de audio; puede convertirse después (mezclador, HAL, DSP).",
        }
    }
}

#[derive(Serialize)]
pub struct SeccionDsp {
    pub activo: bool,
    pub estado: &'static str,
    pub modulos: Vec<String>,
    pub formato_procesamiento: Option<String>,
}

impl SeccionDsp {
    pub fn no_implementado() -> Self {
        Self { activo: false, estado: "NO_IMPLEMENTADO", modulos: vec![], formato_procesamiento: None }
    }
}

/// Limitaciones conocidas de esta versión (siempre van en el informe)
pub fn limitaciones_base() -> Vec<String> {
    vec![
        "Procesamiento de Core: solo ReplayGain, el margen antes de remuestrear, el limitador suave (con remuestreo) y el downmix multicanal (ITU-R BS.775); sin ecualizador".into(),
        "Si no se elige remuestreador y el backend no acepta la frecuencia de origen, la sesión falla con un error explícito".into(),
        "Opus multicanal (más de 2 canales), DSD comprimido (DST), DoP y WavPack DSD no se soportan todavía".into(),
        "Con cpal/Oboe no se puede consultar la configuración realmente aceptada por Android".into(),
        "La lectura medida es lógica (bytes entregados por el archivo), no I/O físico del almacenamiento".into(),
        "No se puede verificar qué frecuencia y profundidad llegan físicamente al DAC; solo lo que reporta la API".into(),
    ]
}

#[cfg(test)]
mod pruebas {
    use super::*;
    use crate::diagnostico::metricas::Metricas;

    #[test]
    fn informe_es_json_valido_con_nulls() {
        let informe = InformeMotor {
            version_esquema: VERSION_ESQUEMA,
            version_motor: "0.2.0",
            id_sesion: 3,
            backend_salida: "AAUDIO_NATIVO".into(),
            exclusivo_pedido: false,
            duracion_sesion_ms: 1500,
            estado_final: "COMPLETADO".into(),
            motivo_terminacion: Some("FIN_NORMAL".into()),
            origen: None,
            decodificador: SeccionDecodificador { backend: "symphonia", nombre: None },
            pcm: None,
            conversiones_aplicadas: vec![],
            remuestreo: None,
            dsp: SeccionDsp::no_implementado(),
            salida: None,
            dac: SeccionDac::no_verificado(),
            metricas: Metricas::nuevas().foto(None, None, crate::diagnostico::metricas::CapacidadBackend::Ninguno),
            eventos: vec![],
            errores: vec![],
            limitaciones: limitaciones_base(),
        };
        let texto = serde_json::to_string(&informe).unwrap();
        let v: serde_json::Value = serde_json::from_str(&texto).unwrap();
        assert_eq!(v["version_esquema"], 3);
        assert!(v["origen"].is_null());
        assert_eq!(v["dsp"]["estado"], "NO_IMPLEMENTADO");
        assert!(v["metricas"]["decodificacion"]["frames_por_segundo"].is_null());
        assert!(v["limitaciones"].as_array().unwrap().len() >= 5);
    }
}
