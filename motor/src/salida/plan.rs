//! Plan de salida: a qué frecuencia y en qué formato abre Core la salida.
//!
//! Lo arma la app con el detector (dispositivo actual y frecuencia del mezclador) y llega
//! por JNI en JSON. Desde 0.13.0 (punto D) hay una sola ruta: el **mezclador** de Android,
//! con AAudio a su frecuencia y baja latencia (FAST, nunca deep_buffer). Core remuestrea con
//! SoXR a esa frecuencia exacta y nunca sube por encima de ella. La ruta directa a 352.8/384
//! kHz se retiró: la Sonda mostró que el DAC recibe igual lo del mezclador.

use serde::{Deserialize, Serialize};

use super::codigos::{FORMATO_FLOTANTE, FORMATO_I16, FORMATO_I32, RENDIMIENTO_BAJA_LATENCIA};

/// Si no se conoce el mezclador
pub const MEZCLADOR_POR_DEFECTO: u32 = 48_000;

#[derive(Clone, Debug, PartialEq, Default, Serialize, Deserialize)]
pub struct PlanSalida {
    /// Frecuencia del mezclador de la ruta actual (sondeo); None = desconocida
    #[serde(default)]
    pub mezclador_hz: Option<u32>,
    /// Solo para mostrar (p. ej. "Audífonos con cable")
    #[serde(default)]
    pub dispositivo: Option<String>,
    /// Id de Android (AudioDeviceInfo) del dispositivo al que va MEDIA ahora: un flujo
    /// estacionado solo se reutiliza si su dispositivo real es este (pruebas de la #7.20)
    #[serde(default)]
    pub dispositivo_id: Option<i32>,
    /// Salida en entero de 16 bits con dither TPDF: el mezclador de Android es de 16 bits (el
    /// LG G8 con LineageOS, medido con la Sonda). Gana sobre `flotante`.
    #[serde(default)]
    pub bits_16: bool,
    /// 0.15.0 #4: salida en float de 32 bits (AAudio PCM_FLOAT), sin dither: el formato del
    /// mezclador cuando no es de 16 bits (regla de salida, docs/Propuesta-ModosSalida-0.13.0.md).
    /// Ausente (plan de una app anterior) = entero de 32 bits, como antes.
    #[serde(default)]
    pub flotante: bool,
}

impl PlanSalida {
    /// Frecuencia de salida: la del mezclador, sea cual sea la del archivo. `mezclador_sesion`
    /// es el sondeo propio del motor (por si la app no lo mandó).
    pub fn destino(&self, mezclador_sesion: Option<u32>) -> u32 {
        self.mezclador_hz.or(mezclador_sesion).unwrap_or(MEZCLADOR_POR_DEFECTO)
    }

    /// Baja latencia (FAST, nunca deep_buffer)
    pub fn rendimiento(&self) -> i32 {
        RENDIMIENTO_BAJA_LATENCIA
    }

    /// 16 bits si el plan lo pide; si no, float si lo pide; si no, entero de 32 bits
    pub fn formato(&self) -> i32 {
        if self.bits_16 { FORMATO_I16 } else if self.flotante { FORMATO_FLOTANTE } else { FORMATO_I32 }
    }

    /// El volumen lo aplica Android en el mezclador; Core no aplica volumen digital
    pub fn volumen(&self) -> &'static str {
        "SISTEMA_EN_EL_MEZCLADOR"
    }

    pub fn nombre(&self) -> &'static str {
        "Mezclador"
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    fn mezclador(hz: Option<u32>) -> PlanSalida {
        PlanSalida { mezclador_hz: hz, dispositivo: None, dispositivo_id: None, bits_16: false, flotante: false }
    }

    #[test]
    fn usa_la_frecuencia_del_mezclador_para_todo() {
        let p = mezclador(Some(48_000));
        assert_eq!(p.destino(None), 48_000);
        assert_eq!(p.destino(Some(44_100)), 48_000, "manda la del plan");
        assert_eq!(p.rendimiento(), RENDIMIENTO_BAJA_LATENCIA);
        assert_eq!(p.formato(), FORMATO_I32);
        assert_eq!(p.volumen(), "SISTEMA_EN_EL_MEZCLADOR");
    }

    #[test]
    fn sin_mezclador_usa_el_sondeo_o_48_khz() {
        let sin = mezclador(None);
        assert_eq!(sin.destino(Some(44_100)), 44_100);
        assert_eq!(sin.destino(None), MEZCLADOR_POR_DEFECTO);
    }

    #[test]
    fn dieciseis_bits_si_el_plan_lo_pide() {
        assert_eq!(PlanSalida { bits_16: true, ..mezclador(Some(48_000)) }.formato(), FORMATO_I16);
        // 16 bits gana sobre float
        assert_eq!(PlanSalida { bits_16: true, flotante: true, ..mezclador(Some(48_000)) }.formato(), FORMATO_I16);
    }

    #[test]
    fn float_si_el_plan_lo_pide() {
        assert_eq!(PlanSalida { flotante: true, ..mezclador(Some(48_000)) }.formato(), FORMATO_FLOTANTE);
        let p: PlanSalida = serde_json::from_str(r#"{"mezclador_hz":48000,"flotante":true}"#).unwrap();
        assert_eq!(p.formato(), FORMATO_FLOTANTE);
    }

    #[test]
    fn llega_en_json_y_tolera_un_plan_viejo() {
        let p: PlanSalida = serde_json::from_str(r#"{"mezclador_hz":48000,"dispositivo":"Audífonos con cable","dispositivo_id":4}"#).unwrap();
        assert_eq!(p.mezclador_hz, Some(48_000));
        assert_eq!(p.dispositivo_id, Some(4));
        assert!(!p.bits_16);
        // Un plan de una app anterior (ruta directa, frecuencia por familia…): lo que ya no existe
        // se ignora y sale por el mezclador
        let viejo: PlanSalida = serde_json::from_str(
            r#"{"ruta":"DIRECTA","frecuencia_directa":"POR_FAMILIA","calidad_directa":"MUY_ALTA","perfil":"EFICIENTE","directas":[352800,384000],"mezclador_hz":48000}"#,
        ).unwrap();
        assert_eq!(viejo.destino(None), 48_000);
        assert_eq!(viejo.formato(), FORMATO_I32);
        let vacio: PlanSalida = serde_json::from_str("{}").unwrap();
        assert_eq!(vacio, PlanSalida::default());
    }
}
