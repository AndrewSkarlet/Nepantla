//! Parte del informe de diagnóstico que genera el motor (Kotlin le agrega los
//! datos de la app y del teléfono). JSON versionado; lo desconocido es null.

use serde::Serialize;

use crate::contratos::{DescriptorFlujo, ErrorMotor, InfoOrigen, InfoSalida};
use crate::diagnostico::eventos::Evento;
use crate::diagnostico::metricas::FotoMetricas;

/// 4 (0.13.0): bloque «ecualizador», «bit_perfecta», «dsp» ACTIVO/INACTIVO (ya no
/// NO_IMPLEMENTADO) y frames_adelanto_descartados en el cierre
pub const VERSION_ESQUEMA: u32 = 4;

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
    /// Ecualizador v1 que aplica la cadena (resumen del motor; null antes de abrir la salida)
    pub ecualizador: Option<serde_json::Value>,
    /// La pista que se decodifica no se alteró: sin remuestreo del motor y sin ecualizador
    /// (null si aún no se sabe)
    pub bit_perfecta: Option<bool>,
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

    /// Según el resumen del ecualizador (el único módulo de DSP por ahora)
    pub fn de_ecualizador(resumen: Option<&serde_json::Value>) -> Self {
        let activo = resumen.is_some_and(|r| r["activo"] == true && r["plano"] == false);
        if !activo {
            return Self { activo: false, estado: "INACTIVO", modulos: vec![], formato_procesamiento: None };
        }
        let r = resumen.unwrap();
        let modo = if r["modo"] == "GRAFICO" { "gráfico" } else { "paramétrico" };
        Self {
            activo: true,
            estado: "ACTIVO",
            modulos: vec![format!("Ecualizador v1 ({modo}, {} bandas)", r["bandas"].as_u64().unwrap_or(0))],
            formato_procesamiento: Some("FLOTANTE_64".into()),
        }
    }
}

/// Limitaciones conocidas de esta versión (siempre van en el informe)
pub fn limitaciones_base() -> Vec<String> {
    vec![
        "Procesamiento de Core: ReplayGain, el margen antes de remuestrear, el ecualizador v1 (biquads en f64), el limitador suave (con remuestreo o con el ecualizador) y el downmix multicanal (ITU-R BS.775)".into(),
        "Ecualizador: el preamp automático se calcula con la respuesta en frecuencia; en masters muy recortados el pico real puede pasar de 0 dBFS y lo atrapa el limitador".into(),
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
            dsp: SeccionDsp::de_ecualizador(None),
            ecualizador: None,
            bit_perfecta: None,
            salida: None,
            dac: SeccionDac::no_verificado(),
            metricas: Metricas::nuevas().foto(None, None, crate::diagnostico::metricas::CapacidadBackend::Ninguno),
            eventos: vec![],
            errores: vec![],
            limitaciones: limitaciones_base(),
        };
        let texto = serde_json::to_string(&informe).unwrap();
        let v: serde_json::Value = serde_json::from_str(&texto).unwrap();
        assert_eq!(v["version_esquema"], 4);
        assert!(v["origen"].is_null());
        assert_eq!(v["dsp"]["estado"], "INACTIVO");
        assert!(v["ecualizador"].is_null());
        assert!(v["bit_perfecta"].is_null());
        assert!(!v["limitaciones"][0].as_str().unwrap().contains("sin ecualizador"));
        let activo = serde_json::json!({"activo": true, "plano": false, "modo": "GRAFICO", "bandas": 10});
        let d = SeccionDsp::de_ecualizador(Some(&activo));
        assert!(d.activo);
        assert_eq!(d.estado, "ACTIVO");
        assert_eq!(d.modulos, vec!["Ecualizador v1 (gráfico, 10 bandas)".to_string()]);
        let plano = serde_json::json!({"activo": true, "plano": true});
        assert_eq!(SeccionDsp::de_ecualizador(Some(&plano)).estado, "INACTIVO");
        assert!(v["metricas"]["decodificacion"]["frames_por_segundo"].is_null());
        assert!(v["limitaciones"].as_array().unwrap().len() >= 5);
    }
}
