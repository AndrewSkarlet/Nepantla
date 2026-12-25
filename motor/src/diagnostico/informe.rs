//! Parte del informe de diagnóstico que genera el motor (Kotlin le agrega los
//! datos de la app y del teléfono). JSON versionado; lo desconocido es null.

use serde::Serialize;

use crate::contratos::{DescriptorFlujo, ErrorMotor, InfoOrigen, InfoSalida};
use crate::diagnostico::eventos::Evento;
use crate::diagnostico::metricas::{FotoMetricas, RitmoPista};

/// 4 (0.13.0): bloque «ecualizador», «bit_perfecta», «dsp» ACTIVO/INACTIVO (ya no
/// NO_IMPLEMENTADO) y frames_adelanto_descartados en el cierre.
/// 5 (0.13.0, punto D): fuera «exclusivo_pedido», «dac» y «salida.mmap_en_uso» (lo mide la Sonda)
pub const VERSION_ESQUEMA: u32 = 5;

#[derive(Serialize)]
pub struct InformeMotor {
    pub version_esquema: u32,
    pub version_motor: &'static str,
    pub id_sesion: u64,
    pub backend_salida: String,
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
    /// Último sondeo del mezclador (0.25.0): el flujo aparte que se abre al cambiar de dispositivo
    pub ultimo_sondeo: Option<serde_json::Value>,
    pub metricas: FotoMetricas,
    pub eventos: Vec<Evento>,
    pub errores: Vec<ErrorMotor>,
    pub limitaciones: Vec<String>,
    /// La pista que se oye es DSD (0.20.0): tasa, ajustes de la conversión y cómo va. No sale
    /// en los demás formatos
    #[serde(skip_serializing_if = "Option::is_none")]
    pub dsd: Option<SeccionDsd>,
}

/// DSD de la pista que se oye: lo que dejó DSD_ABIERTO más el ritmo del decodificador y los
/// subdesbordamientos, los dos solo de esta pista. Va en el informe y en la foto del motor (de
/// ahí la toma el diagnóstico de reproducción de la app, con la sesión todavía sonando).
/// Sus campos son contrato con la app: pruebas/diagnostico/foto_dsd.json
#[derive(Serialize, Clone, Debug, PartialEq)]
pub struct SeccionDsd {
    pub tasa: String,
    pub frecuencia_dsd: u64,
    pub frecuencia_salida: u64,
    /// «normal» o «ligero» (la etapa C diezma ×2)
    pub modo: String,
    /// «f64» o «f32» (etapas B y C)
    pub precision: String,
    /// Veces tiempo real del decodificador (incluye la conversión DSD → PCM)
    pub factor_tiempo_real_promedio: Option<f64>,
    pub factor_tiempo_real_min: Option<f64>,
    /// Huecos que el callback llenó con silencio porque el búfer estaba vacío, desde que se oye
    /// esta pista
    pub subdesbordamientos_motor: u64,
    /// Los que reporta AAudio (None si no se pueden consultar)
    pub subdesbordamientos_backend: Option<u64>,
}

impl SeccionDsd {
    /// De los datos de DSD_ABIERTO, el ritmo de la pista y sus subdesbordamientos
    pub fn de(abierto: &serde_json::Value, ritmo: &RitmoPista, sub_motor: u64, sub_backend: Option<u64>) -> Self {
        let dos = |x: f64| (x * 100.0).round() / 100.0;
        let frecuencia_salida = abierto["frecuencia_salida"].as_u64().unwrap_or(0);
        let texto = |k: &str, defecto: &str| abierto[k].as_str().unwrap_or(defecto).to_string();
        Self {
            tasa: texto("tasa", "DSD"),
            frecuencia_dsd: abierto["frecuencia_dsd"].as_u64().unwrap_or(0),
            frecuencia_salida,
            modo: texto("modo", "normal"),
            precision: texto("precision", "f64"),
            factor_tiempo_real_promedio: ritmo.promedio(frecuencia_salida).map(dos),
            factor_tiempo_real_min: ritmo.minimo().map(dos),
            subdesbordamientos_motor: sub_motor,
            subdesbordamientos_backend: sub_backend,
        }
    }
}

#[derive(Serialize)]
pub struct SeccionDecodificador {
    /// Quién decodifica, como en `origen.decodificador`
    pub backend: Option<String>,
    /// El códec
    pub nombre: Option<String>,
}

#[derive(Serialize)]
pub struct SeccionDsp {
    pub activo: bool,
    pub estado: &'static str,
    pub modulos: Vec<String>,
    pub formato_procesamiento: Option<String>,
}

impl SeccionDsp {
    /// El ecualizador más lo demás que Core le hace a la señal (ReplayGain, downmix, limitador):
    /// con cualquiera, «dsp» está activo (0.19.0; antes solo miraba el EQ)
    pub fn de(eq: Option<&serde_json::Value>, otros: Vec<String>) -> Self {
        let mut d = Self::de_ecualizador(eq);
        if !otros.is_empty() {
            d.activo = true;
            d.estado = "ACTIVO";
            d.modulos.extend(otros);
            d.formato_procesamiento = Some("FLOTANTE_64".into());
        }
        d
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
        "Opus multicanal (más de 2 canales) y DSD comprimido (DST) en un DFF no se soportan todavía; en un SACD, sí, salvo tramas con segmentos; DoP no está en los planes de Core".into(),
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
            duracion_sesion_ms: 1500,
            estado_final: "COMPLETADO".into(),
            motivo_terminacion: Some("FIN_NORMAL".into()),
            origen: None,
            decodificador: SeccionDecodificador { backend: None, nombre: None },
            pcm: None,
            conversiones_aplicadas: vec![],
            remuestreo: None,
            dsp: SeccionDsp::de_ecualizador(None),
            ecualizador: None,
            bit_perfecta: None,
            salida: None,
            ultimo_sondeo: None,
            metricas: Metricas::nuevas().foto(None, None, crate::diagnostico::metricas::CapacidadBackend::Ninguno),
            eventos: vec![],
            errores: vec![],
            limitaciones: limitaciones_base(),
            dsd: None,
        };
        let texto = serde_json::to_string(&informe).unwrap();
        let v: serde_json::Value = serde_json::from_str(&texto).unwrap();
        assert_eq!(v["version_esquema"], 5);
        assert!(v.get("dac").is_none() && v.get("exclusivo_pedido").is_none());
        assert!(v["origen"].is_null());
        assert_eq!(v["dsp"]["estado"], "INACTIVO");
        assert!(v["ecualizador"].is_null());
        assert!(v["bit_perfecta"].is_null());
        assert!(!v["limitaciones"][0].as_str().unwrap().contains("sin ecualizador"));
        let activo = serde_json::json!({"activo": true, "plano": false, "modo": "GRAFICO", "bandas": 12});
        let d = SeccionDsp::de_ecualizador(Some(&activo));
        assert!(d.activo);
        assert_eq!(d.estado, "ACTIVO");
        assert_eq!(d.modulos, vec!["Ecualizador v1 (gráfico, 12 bandas)".to_string()]);
        let plano = serde_json::json!({"activo": true, "plano": true});
        assert_eq!(SeccionDsp::de_ecualizador(Some(&plano)).estado, "INACTIVO");
        assert!(v["metricas"]["decodificacion"]["frames_por_segundo"].is_null());
        assert!(v["limitaciones"].as_array().unwrap().len() >= 5);
    }
}
