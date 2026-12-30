//! Plan de salida: a qué frecuencia y en qué formato abre Core la salida.
//!
//! Lo arma la app con el detector (dispositivo actual y frecuencia del mezclador) y llega
//! por JNI en JSON. Desde 0.13.0 (punto D) hay una sola ruta: el **mezclador** de Android,
//! con AAudio a su frecuencia y baja latencia (FAST, nunca deep_buffer). Core remuestrea con
//! SoXR a esa frecuencia exacta y nunca sube por encima de ella. La ruta directa a 352.8/384
//! kHz se retiró: la Sonda mostró que el DAC recibe igual lo del mezclador.

use serde::{Deserialize, Serialize};

use super::codigos::{FORMATO_FLOTANTE, FORMATO_I16, FORMATO_I24, FORMATO_I32, RENDIMIENTO_BAJA_LATENCIA};

/// Si no se conoce el mezclador
pub const MEZCLADOR_POR_DEFECTO: u32 = 48_000;

/// Frecuencias de salida que acepta el motor (Hz). Fuera de esto: FRECUENCIA_NO_SOPORTADA, antes
/// de reservar el búfer (que es de ~1 s: un WAV que declara 4 000 000 000 Hz pedía 32 GB)
pub const FRECUENCIA_MIN: u32 = 8_000;
pub const FRECUENCIA_MAX: u32 = 768_000;

pub fn frecuencia_soportada(hz: u32) -> bool {
    (FRECUENCIA_MIN..=FRECUENCIA_MAX).contains(&hz)
}

/// El error de una frecuencia fuera de 8 000–768 000 Hz; `que` dice de dónde salió
pub fn frecuencia_no_soportada(hz: u32, que: &str) -> crate::contratos::ErrorMotor {
    crate::contratos::ErrorMotor::fatal("FRECUENCIA_NO_SOPORTADA",
        format!("{que} a {hz} Hz: el motor acepta de {FRECUENCIA_MIN} a {FRECUENCIA_MAX} Hz"))
}

/// Lo más bajo que puede declarar un archivo. Lo que está entre esto y `FRECUENCIA_MIN` se puede convertir a la del mezclador;
/// menos no es audio, sino una cabecera dañada, y convertirlo pide miles de millones de muestras por cada segundo leído
pub const FRECUENCIA_MIN_ARCHIVO: u32 = 1_000;

/// El error de un archivo que declara una frecuencia imposible. La que no declara (0) es otro error
pub fn revisar_frecuencia_de_archivo(hz: Option<u32>) -> Result<(), crate::contratos::ErrorMotor> {
    match hz.filter(|f| *f > 0 && !(FRECUENCIA_MIN_ARCHIVO..=FRECUENCIA_MAX).contains(f)) {
        Some(f) => Err(crate::contratos::ErrorMotor::fatal("FRECUENCIA_NO_SOPORTADA",
            format!("El archivo declara su audio a {f} Hz: el motor lee de {FRECUENCIA_MIN_ARCHIVO} a {FRECUENCIA_MAX} Hz"))),
        None => Ok(()),
    }
}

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
    /// Salida en entero de 16 bits con dither TPDF: el mezclador de Android es de 16 bits. Android
    /// no lo publica: la app lo sabe por el perfil medido del teléfono (perfiles_audio.json).
    /// Gana sobre `flotante`.
    #[serde(default)]
    pub bits_16: bool,
    /// 0.24.0 (Avanzado): salida en entero de 24 bits empacado, con dither si el audio se procesa. Gana sobre `flotante`.
    #[serde(default)]
    pub bits_24: bool,
    /// 0.15.0 #4: salida en float de 32 bits (AAudio PCM_FLOAT), sin dither: el formato del
    /// mezclador cuando no es de 16 bits (regla de salida, docs/Propuesta-ModosSalida-0.13.0.md).
    /// La app lo manda siempre: sin él, el plan no es válido.
    pub flotante: bool,
    /// 0.15.0 #6 (Avanzado): frecuencia de salida fija (Hz). Ausente = la del mezclador.
    #[serde(default)]
    pub frecuencia_fija: Option<u32>,
    /// 0.15.0 #6 (Avanzado): la salida sigue la frecuencia de cada pista (sin remuestreo de
    /// Core; Android reconvierte si su mezclador va a otra). Gana sobre `frecuencia_fija`.
    #[serde(default)]
    pub frecuencia_pista: bool,
    /// 0.15.0 #6 (Avanzado): el formato sigue al de cada pista: enteros de hasta 16 bits →
    /// entero 16; de 24 y 32 → entero 32; float, DSD o códecs con pérdida → float. Gana sobre
    /// `bits_16`, `bits_24` y `flotante`.
    #[serde(default)]
    pub bits_pista: bool,
    /// 0.34.6: sale por AudioTrack en vez de AAudio. Si no abre, la sesión baja a AAudio
    #[serde(default)]
    pub audiotrack: bool,
    /// 0.35.0 (USB exclusivo): las que acepta el DAC. Cada pista va en la suya o, si no la tiene, en la que menos pierde. Ganan sobre las demás
    #[serde(default)]
    pub frecuencias_dac: Vec<u32>,
    /// 0.44.0 (BitPerfect): todo lo que acepta el DAC, en (bits, Hz). Con él, cada canción va con su frecuencia y sus bits, y nada cambia las muestras: ni
    /// fundidos al buscar ni al entrar. Vacío = BitperfectXMixed, siempre en los bits de `bits_16` o `bits_24`
    #[serde(default)]
    pub modos_dac: Vec<(u8, u32)>,
    /// 0.44.0 (BitPerfect): si el DAC no acepta la canción, no suena y se dice. Si no, se convierte lo que haga falta
    #[serde(default)]
    pub detener_si_no_cabe: bool,
}

/// La del DAC para una pista a `hz`: la misma; si no, un múltiplo suyo (la conversión más limpia); si no, la siguiente más alta, que conserva todo
/// lo que suena; y si el DAC no llega, la mayor que la divide exacto o la más alta que tenga
fn la_del_dac(hz: u32, dac: &[u32]) -> Option<u32> {
    let mayores = || dac.iter().copied().filter(|f| *f >= hz);
    mayores().filter(|f| hz > 0 && f.is_multiple_of(hz)).min()
        .or_else(|| mayores().min())
        .or_else(|| dac.iter().copied().filter(|f| *f > 0 && hz.is_multiple_of(*f)).max())
        .or_else(|| dac.iter().copied().max())
}

impl PlanSalida {
    /// Frecuencia de salida: la del mezclador, sea cual sea la del archivo. `mezclador_sesion`
    /// es el sondeo propio del motor (por si la app no lo mandó).
    pub fn destino(&self, mezclador_sesion: Option<u32>) -> u32 {
        self.mezclador_hz.or(mezclador_sesion).unwrap_or(MEZCLADOR_POR_DEFECTO)
    }

    /// 0.15.0 #6: frecuencia de salida para una pista a `frecuencia` Hz: la de la pista (seguir
    /// pista), la fija, o la del mezclador. Puede quedar fuera de 8 000–768 000 Hz (una fija o una
    /// pista imposibles): la sesión la comprueba antes de reservar el búfer (frecuencia_soportada)
    pub fn destino_para(&self, frecuencia: u32, mezclador_sesion: Option<u32>) -> u32 {
        // En BitPerfect vale también la que el DAC solo tiene con menos bits: puede ser justo la de esta canción
        if self.modos_dac.iter().any(|m| m.1 == frecuencia) { return frecuencia; }
        if let Some(f) = la_del_dac(frecuencia, &self.frecuencias_dac).filter(|_| frecuencia > 0) {
            f
        } else if self.frecuencia_pista && frecuencia > 0 {
            frecuencia
        } else if let Some(f) = self.frecuencia_fija.filter(|f| *f > 0) {
            f
        } else {
            self.destino(mezclador_sesion)
        }
    }

    /// ¿La frecuencia de salida es la del mezclador? (Automático y Manual)
    #[cfg(test)]
    pub fn sigue_al_mezclador(&self) -> bool {
        !self.frecuencia_pista && self.frecuencia_fija.filter(|f| *f > 0).is_none()
    }

    /// 0.15.0 #6: formato de salida para una pista con muestras `formato_muestra` (null = códec
    /// con pérdida). Con `bits_pista`, el de la pista; si no, el del plan.
    pub fn formato_para(&self, formato_muestra: Option<&str>) -> i32 {
        if !self.bits_pista {
            return self.formato();
        }
        match formato_muestra {
            Some(f) if f.starts_with("ENTERO_") || f.starts_with("SIN_SIGNO_") => {
                match f.rsplit('_').next().and_then(|b| b.parse::<u32>().ok()) {
                    Some(b) if b <= 16 => FORMATO_I16,
                    _ => FORMATO_I32,
                }
            }
            // Float, DSD y lo que llega de un códec con pérdida (f32)
            _ => FORMATO_FLOTANTE,
        }
    }

    /// BitPerfect
    pub fn intacta(&self) -> bool { !self.modos_dac.is_empty() }

    /// El formato para una pista que sale a `destino` Hz. En BitPerfect, los bits de la canción o los que sigan, que la llevan exacta; si no se sabe o se
    /// tiene que convertir, los más que tenga el DAC ahí
    pub fn formato_en(&self, formato_muestra: Option<&str>, frecuencia: u32, destino: u32) -> i32 {
        if !self.intacta() { return self.formato_para(formato_muestra); }
        let suyos = formato_muestra.filter(|f| destino == frecuencia && (f.starts_with("ENTERO_") || f.starts_with("SIN_SIGNO_"))).and_then(|f| f.rsplit('_').next()?.parse::<u8>().ok());
        let hay = || self.modos_dac.iter().filter(|m| m.1 == destino).map(|m| m.0);
        match suyos.and_then(|b| hay().filter(|x| *x >= b).min()).or_else(|| hay().max()) {
            Some(16) => FORMATO_I16,
            Some(24) => FORMATO_I24,
            Some(_) => FORMATO_I32,
            None => self.formato(),
        }
    }

    /// Baja latencia (FAST, nunca deep_buffer). Solo cuenta con AAudio
    pub fn rendimiento(&self) -> i32 {
        RENDIMIENTO_BAJA_LATENCIA
    }

    /// Directo al DAC: solo ese plan trae sus frecuencias
    pub fn es_usb(&self) -> bool { !self.frecuencias_dac.is_empty() }

    pub fn backend(&self) -> super::Backend {
        if self.es_usb() { super::Backend::Usb } else if self.audiotrack { super::Backend::AudioTrack } else { super::Backend::AAudio }
    }

    /// 16 bits si el plan lo pide; si no, 24; si no, float; y si no pide nada, entero de 32 bits
    pub fn formato(&self) -> i32 {
        if self.bits_16 { FORMATO_I16 } else if self.bits_24 { FORMATO_I24 } else if self.flotante { FORMATO_FLOTANTE } else { FORMATO_I32 }
    }

    /// El volumen lo aplica Android en el mezclador; Core no aplica volumen digital. En USB exclusivo, el DAC o Nepantla
    pub fn volumen(&self) -> &'static str {
        if self.es_usb() { "USB_EXCLUSIVO" } else { "SISTEMA_EN_EL_MEZCLADOR" }
    }

    pub fn nombre(&self) -> &'static str {
        if self.es_usb() { "USB directo" } else { "Mezclador" }
    }

    /// Para los eventos, a media frase: «Ruta mezclador» o «USB directo»
    pub fn en_evento(&self) -> &'static str {
        if self.es_usb() { "USB directo" } else { "Ruta mezclador" }
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    fn mezclador(hz: Option<u32>) -> PlanSalida {
        PlanSalida { mezclador_hz: hz, ..Default::default() }
    }

    /// BitPerfect: la frecuencia y los bits de la canción; si no están, los que la llevan exacta
    #[test]
    fn bitperfect_va_en_los_bits_de_la_cancion() {
        let p = PlanSalida { frecuencias_dac: vec![48_000, 96_000], modos_dac: vec![(24, 48_000), (24, 96_000), (16, 44_100), (16, 48_000)], bits_24: true, ..mezclador(Some(48_000)) };
        let va = |f: Option<&str>, hz: u32| { let d = p.destino_para(hz, None); (p.formato_en(f, hz, d), d) };
        assert_eq!(va(Some("ENTERO_16"), 44_100), (FORMATO_I16, 44_100));
        assert_eq!(va(Some("ENTERO_16"), 48_000), (FORMATO_I16, 48_000));
        assert_eq!(va(Some("SIN_SIGNO_8"), 48_000), (FORMATO_I16, 48_000));
        assert_eq!(va(Some("ENTERO_24"), 48_000), (FORMATO_I24, 48_000));
        assert_eq!(va(Some("ENTERO_16"), 96_000), (FORMATO_I24, 96_000), "no hay de 16: en 24 también va exacta");
        assert_eq!(va(Some("ENTERO_32"), 96_000), (FORMATO_I24, 96_000), "los más que tenga");
        assert_eq!(va(None, 48_000), (FORMATO_I24, 48_000), "con pérdida");
        assert_eq!(va(Some("ENTERO_16"), 192_000), (FORMATO_I24, 96_000), "convertida");
        let mixed = PlanSalida { modos_dac: vec![], ..p.clone() };
        assert_eq!((mixed.formato_en(Some("ENTERO_16"), 48_000, 48_000), mixed.destino_para(44_100, None)), (FORMATO_I24, 48_000), "BitperfectXMixed, como siempre");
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

    /// Lo que manda la app (ReglaSalida.Plan.aJson). Sin decir nada, AAudio, como siempre
    #[test]
    fn el_plan_dice_por_que_salida() {
        use crate::salida::Backend;
        let plan = |t: &str| serde_json::from_str::<PlanSalida>(t).unwrap().backend();
        assert_eq!(plan(r#"{"flotante": true}"#), Backend::AAudio);
        assert_eq!(plan(r#"{"flotante": true, "audiotrack": true}"#), Backend::AudioTrack);
        assert_eq!(plan(r#"{"flotante": false, "bits_24": true, "frecuencias_dac": [48000]}"#), Backend::Usb);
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
    fn veinticuatro_bits_si_el_plan_lo_pide() {
        let p: PlanSalida = serde_json::from_str(r#"{"mezclador_hz":48000,"bits_24":true,"flotante":false}"#).unwrap();
        assert_eq!(p.formato(), FORMATO_I24);
        assert_eq!(p.formato_para(Some("ENTERO_16")), FORMATO_I24, "para todas las pistas");
        assert_eq!(PlanSalida { flotante: true, ..p.clone() }.formato(), FORMATO_I24, "gana sobre float");
        assert_eq!(PlanSalida { bits_16: true, ..p.clone() }.formato(), FORMATO_I16, "el mezclador de 16 bits gana");
        assert_eq!(PlanSalida { bits_pista: true, ..p }.formato_para(Some("ENTERO_16")), FORMATO_I16, "seguir pista gana");
    }

    #[test]
    fn frecuencia_fija_o_de_la_pista() {
        let m = mezclador(Some(48_000));
        assert_eq!(m.destino_para(44_100, None), 48_000, "sin nada: la del mezclador");
        assert!(m.sigue_al_mezclador());
        let fija = PlanSalida { frecuencia_fija: Some(96_000), ..m.clone() };
        assert_eq!(fija.destino_para(44_100, None), 96_000);
        assert!(!fija.sigue_al_mezclador());
        let pista = PlanSalida { frecuencia_pista: true, frecuencia_fija: Some(96_000), ..m.clone() };
        assert_eq!(pista.destino_para(44_100, None), 44_100, "seguir pista gana");
        assert_eq!(pista.destino_para(0, None), 96_000, "sin frecuencia de pista: la fija");
        let p: PlanSalida = serde_json::from_str(r#"{"mezclador_hz":48000,"flotante":true,"frecuencia_fija":88200}"#).unwrap();
        assert_eq!(p.destino_para(44_100, None), 88_200);
    }

    #[test]
    fn la_que_menos_pierde_en_el_dac() {
        let con = |l: &[u32], hz| PlanSalida { frecuencias_dac: l.to_vec(), ..mezclador(Some(48_000)) }.destino_para(hz, None);
        let chico = [44_100, 48_000];
        assert_eq!([44_100, 48_000, 88_200, 96_000, 176_400, 192_000].map(|f| con(&chico, f)), [44_100, 48_000, 44_100, 48_000, 44_100, 48_000]);
        assert_eq!([22_050, 24_000, 32_000, 8_000].map(|f| con(&chico, f)), [44_100, 48_000, 44_100, 48_000]);
        let mediano = [44_100, 48_000, 96_000];
        assert_eq!([88_200, 176_400, 352_800].map(|f| con(&mediano, f)), [96_000, 44_100, 44_100]);
        assert_eq!(con(&[48_000], 44_100), 48_000);
        assert_eq!(con(&[], 44_100), 48_000, "sin DAC, la del mezclador");
        assert_eq!(con(&chico, 0), 48_000, "sin saber la de la pista");
        let p: PlanSalida = serde_json::from_str(r#"{"mezclador_hz":48000,"flotante":false,"bits_24":true,"frecuencias_dac":[44100,48000]}"#).unwrap();
        assert_eq!(p.destino_para(44_100, None), 44_100);
    }

    #[test]
    fn bits_de_la_pista() {
        let p = PlanSalida { bits_pista: true, bits_16: true, ..mezclador(Some(48_000)) };
        assert_eq!(p.formato_para(Some("ENTERO_16")), FORMATO_I16);
        assert_eq!(p.formato_para(Some("SIN_SIGNO_8")), FORMATO_I16);
        assert_eq!(p.formato_para(Some("ENTERO_24")), FORMATO_I32);
        assert_eq!(p.formato_para(Some("ENTERO_32")), FORMATO_I32);
        assert_eq!(p.formato_para(Some("FLOTANTE_32")), FORMATO_FLOTANTE);
        assert_eq!(p.formato_para(Some("DSD64 (1 bit, 2.8224 MHz)")), FORMATO_FLOTANTE);
        assert_eq!(p.formato_para(None), FORMATO_FLOTANTE, "códec con pérdida");
        // Sin bits_pista, el del plan
        assert_eq!(mezclador(Some(48_000)).formato_para(Some("ENTERO_16")), FORMATO_I32);
    }

    #[test]
    fn float_si_el_plan_lo_pide() {
        assert_eq!(PlanSalida { flotante: true, ..mezclador(Some(48_000)) }.formato(), FORMATO_FLOTANTE);
        let p: PlanSalida = serde_json::from_str(r#"{"mezclador_hz":48000,"flotante":true}"#).unwrap();
        assert_eq!(p.formato(), FORMATO_FLOTANTE);
    }

    /// El plan como lo manda la app (ReglaSalida.Plan.aJson). Sin `flotante`, no es un plan válido.
    #[test]
    fn llega_en_json_como_lo_manda_la_app() {
        let p: PlanSalida = serde_json::from_str(
            r#"{"mezclador_hz":48000,"dispositivo":"Audífonos con cable","dispositivo_id":4,"bits_16":false,"flotante":true}"#,
        ).unwrap();
        assert_eq!(p.mezclador_hz, Some(48_000));
        assert_eq!(p.dispositivo_id, Some(4));
        assert!(!p.bits_16);
        assert_eq!(p.formato(), FORMATO_FLOTANTE);
        assert!(serde_json::from_str::<PlanSalida>(r#"{"mezclador_hz":48000}"#).is_err());
    }
}
