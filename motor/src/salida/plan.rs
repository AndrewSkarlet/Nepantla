//! Plan de salida (0.12.0, bloque 3): qué ruta usa el motor y a qué frecuencia.
//!
//! Lo arma la app con el detector (perfiles directos de Android, dispositivo actual,
//! mezclador) y llega por JNI en JSON. El motor lo usa para cada pista:
//! - **Directa** (audífonos con cable, línea, USB con perfil PCM directo a más de 192 kHz):
//!   AAudio I32 a 384 kHz (o 352.8/384 por familia), rendimiento Ninguno, sin volumen digital.
//! - **Mezclador** (todo lo demás): AAudio I32 a la frecuencia del mezclador, baja latencia
//!   (FAST, nunca deep_buffer).
//!
//! Si Android rechaza la ruta directa, el motor baja al mezclador (regla 6: nunca fallar).

use serde::{Deserialize, Serialize};

use super::codigos::{FORMATO_I16, FORMATO_I32, RENDIMIENTO_AHORRO, RENDIMIENTO_BAJA_LATENCIA, RENDIMIENTO_NINGUNO};
use super::liberacion::MAX_SIN_DIRECTA;

pub const DIRECTA_44: u32 = 352_800;
pub const DIRECTA_48: u32 = 384_000;
/// Si no se conoce el mezclador
pub const MEZCLADOR_POR_DEFECTO: u32 = 48_000;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum Ruta {
    #[serde(rename = "DIRECTA")] Directa,
    #[serde(rename = "MEZCLADOR")] Mezclador,
}

/// Ajuste «Frecuencia en salida directa»
#[derive(Clone, Copy, Debug, PartialEq, Eq, Default, Serialize, Deserialize)]
pub enum FrecuenciaDirecta {
    /// 384 kHz siempre: nunca reabre (gapless entre familias)
    #[default]
    #[serde(rename = "FIJA_384")] Fija384,
    /// 352.8 kHz para la familia de 44.1 y 384 kHz para la de 48: reabre al cambiar de familia
    #[serde(rename = "POR_FAMILIA")] PorFamilia,
}

/// Ajuste «Calidad de SoXR en la ruta directa» (bloque 7, punto 5). «Alta» (20 bits) deja
/// el ruido y la distorsión cerca de −130 dB y es ~25 % más rápida que «muy alta» (28 bits)
#[derive(Clone, Copy, Debug, PartialEq, Eq, Default, Serialize, Deserialize)]
pub enum CalidadDirecta {
    #[default]
    #[serde(rename = "ALTA")] Alta,
    #[serde(rename = "MUY_ALTA")] MuyAlta,
}

/// Perfil de salida (revisión del motor): «Calidad» (lo de siempre) o «Eficiente»: el motor
/// se adapta a lo que pide el mezclador de Android (entero de 16 bits, modo de ahorro de
/// energía) y deja que Android remuestree, también con audífonos, para no gastar batería en
/// calidad que no se aprovecha
#[derive(Clone, Copy, Debug, PartialEq, Eq, Default, Serialize, Deserialize)]
pub enum Perfil {
    #[default]
    #[serde(rename = "CALIDAD")] Calidad,
    #[serde(rename = "EFICIENTE")] Eficiente,
}

/// En el perfil eficiente, por encima de esto Core baja a la frecuencia del mezclador (el
/// mezclador de Android no acepta más: DSD y alta resolución)
pub const MAX_EFICIENTE: u32 = 192_000;

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct PlanSalida {
    pub ruta: Ruta,
    #[serde(default)]
    pub perfil: Perfil,
    #[serde(default)]
    pub frecuencia_directa: FrecuenciaDirecta,
    /// Calidad de SoXR en la ruta directa (en el mezclador manda el ajuste del remuestreo)
    #[serde(default)]
    pub calidad_directa: CalidadDirecta,
    /// Frecuencias PCM 32 bits de más de 192 kHz que anuncia el perfil directo
    #[serde(default)]
    pub directas: Vec<u32>,
    /// Frecuencia del mezclador de la ruta actual (sondeo); None = desconocida
    #[serde(default)]
    pub mezclador_hz: Option<u32>,
    /// Solo para mostrar (p. ej. "AUDIFONOS_CABLE")
    #[serde(default)]
    pub dispositivo: Option<String>,
    /// Id de Android (AudioDeviceInfo) del dispositivo al que va MEDIA ahora: un flujo
    /// estacionado solo se reutiliza si su dispositivo real es este (pruebas de la #7.20)
    #[serde(default)]
    pub dispositivo_id: Option<i32>,
    /// true si el motor bajó a esta ruta porque Android rechazó la directa
    #[serde(default)]
    pub alterna: bool,
}

pub fn es_familia_44(frecuencia: u32) -> bool {
    frecuencia > 0 && frecuencia.is_multiple_of(11_025)
}

impl PlanSalida {
    /// Frecuencia de salida para un archivo a `frecuencia_archivo`. `mezclador_sesion` es el
    /// sondeo propio del motor (por si la app no lo mandó).
    pub fn destino(&self, frecuencia_archivo: u32, mezclador_sesion: Option<u32>) -> u32 {
        if self.perfil == Perfil::Eficiente {
            // La del archivo (Android remuestrea); si pasa de lo que acepta el mezclador, la de este
            return if frecuencia_archivo > 0 && frecuencia_archivo <= MAX_EFICIENTE {
                frecuencia_archivo
            } else {
                self.mezclador_hz.or(mezclador_sesion).unwrap_or(MEZCLADOR_POR_DEFECTO)
            };
        }
        match self.ruta {
            Ruta::Mezclador => self.mezclador_hz.or(mezclador_sesion).unwrap_or(MEZCLADOR_POR_DEFECTO),
            Ruta::Directa => {
                let hay = |f: u32| self.directas.is_empty() || self.directas.contains(&f);
                let preferida = match self.frecuencia_directa {
                    FrecuenciaDirecta::Fija384 => DIRECTA_48,
                    FrecuenciaDirecta::PorFamilia if es_familia_44(frecuencia_archivo) => DIRECTA_44,
                    FrecuenciaDirecta::PorFamilia => DIRECTA_48,
                };
                if hay(preferida) {
                    return preferida;
                }
                // La preferida no está en el perfil: la más alta disponible hasta 384 kHz
                self.directas.iter().copied().filter(|f| *f > MAX_SIN_DIRECTA && *f <= DIRECTA_48).max()
                    .or_else(|| self.directas.iter().copied().filter(|f| *f > MAX_SIN_DIRECTA).min())
                    .unwrap_or(DIRECTA_48)
            }
        }
    }

    /// Directa: sin FAST (como cae en DIRECT). Mezclador: baja latencia (FAST, nunca deep_buffer).
    pub fn rendimiento(&self) -> i32 {
        if self.perfil == Perfil::Eficiente {
            return RENDIMIENTO_AHORRO;
        }
        match self.ruta {
            Ruta::Directa => RENDIMIENTO_NINGUNO,
            Ruta::Mezclador => RENDIMIENTO_BAJA_LATENCIA,
        }
    }

    /// Formato de la salida: entero de 32 bits; en el perfil eficiente, de 16 (el del mezclador)
    pub fn formato(&self) -> i32 {
        if self.perfil == Perfil::Eficiente { FORMATO_I16 } else { FORMATO_I32 }
    }

    /// En la directa el volumen lo aplica el hardware; en el mezclador, Android. Core no aplica
    /// volumen digital en ninguna (solo ganancia de normalización o preamp, que hoy no hay).
    pub fn volumen(&self) -> &'static str {
        match self.ruta {
            Ruta::Directa => "HARDWARE",
            Ruta::Mezclador => "SISTEMA_EN_EL_MEZCLADOR",
        }
    }

    /// La ruta a la que se baja si Android rechaza esta (None si ya es el mezclador)
    pub fn alterna(&self) -> Option<PlanSalida> {
        match self.ruta {
            Ruta::Directa => Some(PlanSalida {
                ruta: Ruta::Mezclador,
                alterna: true,
                directas: vec![],
                ..self.clone()
            }),
            Ruta::Mezclador => None,
        }
    }

    pub fn nombre(&self) -> &'static str {
        match self.ruta {
            Ruta::Directa => "Directa",
            Ruta::Mezclador => "Mezclador",
        }
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    fn directa(modo: FrecuenciaDirecta, directas: Vec<u32>) -> PlanSalida {
        PlanSalida { ruta: Ruta::Directa, perfil: Perfil::Calidad, frecuencia_directa: modo, calidad_directa: CalidadDirecta::Alta, directas, mezclador_hz: Some(48_000), dispositivo: None, dispositivo_id: None, alterna: false }
    }

    #[test]
    fn fija_384_usa_384_para_todo() {
        let p = directa(FrecuenciaDirecta::Fija384, vec![352_800, 384_000]);
        for f in [44_100, 48_000, 88_200, 96_000, 176_400, 192_000, 352_800] {
            assert_eq!(p.destino(f, None), 384_000, "{f}");
        }
        assert_eq!(p.rendimiento(), RENDIMIENTO_NINGUNO);
        assert_eq!(p.volumen(), "HARDWARE");
    }

    #[test]
    fn por_familia_elige_352_8_o_384() {
        let p = directa(FrecuenciaDirecta::PorFamilia, vec![352_800, 384_000]);
        for f in [22_050, 44_100, 88_200, 176_400, 352_800] {
            assert_eq!(p.destino(f, None), 352_800, "{f}");
        }
        for f in [32_000, 48_000, 96_000, 192_000, 384_000] {
            assert_eq!(p.destino(f, None), 384_000, "{f}");
        }
    }

    #[test]
    fn si_falta_la_preferida_usa_otra_alta_del_perfil() {
        assert_eq!(directa(FrecuenciaDirecta::Fija384, vec![352_800]).destino(48_000, None), 352_800);
        assert_eq!(directa(FrecuenciaDirecta::PorFamilia, vec![384_000]).destino(44_100, None), 384_000);
        // Sin lista (no se envió): la preferida
        assert_eq!(directa(FrecuenciaDirecta::PorFamilia, vec![]).destino(44_100, None), 352_800);
    }

    #[test]
    fn mezclador_usa_su_frecuencia_y_baja_latencia() {
        let p = PlanSalida { ruta: Ruta::Mezclador, perfil: Perfil::Calidad, frecuencia_directa: FrecuenciaDirecta::Fija384, calidad_directa: CalidadDirecta::Alta, directas: vec![], mezclador_hz: Some(48_000), dispositivo: None, dispositivo_id: None, alterna: false };
        assert_eq!(p.destino(44_100, None), 48_000);
        assert_eq!(p.destino(192_000, Some(44_100)), 48_000);
        assert_eq!(p.rendimiento(), RENDIMIENTO_BAJA_LATENCIA);
        let sin = PlanSalida { mezclador_hz: None, ..p.clone() };
        assert_eq!(sin.destino(96_000, Some(44_100)), 44_100);
        assert_eq!(sin.destino(96_000, None), MEZCLADOR_POR_DEFECTO);
        assert!(p.alterna().is_none());
    }

    #[test]
    fn la_alterna_de_la_directa_es_el_mezclador() {
        let a = directa(FrecuenciaDirecta::PorFamilia, vec![352_800, 384_000]).alterna().unwrap();
        assert_eq!(a.ruta, Ruta::Mezclador);
        assert!(a.alterna);
        assert_eq!(a.destino(44_100, None), 48_000);
    }

    #[test]
    fn llega_en_json() {
        let p: PlanSalida = serde_json::from_str(
            r#"{"ruta":"DIRECTA","frecuencia_directa":"POR_FAMILIA","directas":[352800,384000],"mezclador_hz":48000,"dispositivo":"AUDIFONOS_CABLE"}"#,
        ).unwrap();
        assert_eq!(p.ruta, Ruta::Directa);
        assert_eq!(p.frecuencia_directa, FrecuenciaDirecta::PorFamilia);
        assert!(!p.alterna);
        let m: PlanSalida = serde_json::from_str(r#"{"ruta":"MEZCLADOR"}"#).unwrap();
        assert_eq!(m.frecuencia_directa, FrecuenciaDirecta::Fija384);
        assert_eq!(m.mezclador_hz, None);
    }
}
