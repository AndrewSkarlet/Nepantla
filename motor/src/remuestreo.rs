//! Remuestreo propio del motor (estéreo entrelazado, f64 desde 0.12.0).
//!
//! Para que la conversión de frecuencia la haga el motor con un algoritmo
//! conocido y medible, en lugar de dejarla al mezclador de Android:
//! - **SoXr** (libsoxr, C): calidades de 16 a 28 bits, fase lineal/intermedia/mínima,
//!   filtro empinado. "Muy alta" usa doble precisión (motor cr64).
//! - **Rubato FFT** (Rust): síncrono; razón fija, muy rápido, máxima calidad.
//! - **Rubato Sinc** (Rust): asíncrono; la razón se puede ajustar en vivo
//!   (base para corregir deriva de relojes o cambiar velocidad en el futuro).
//!
//! Corre en el hilo de la sesión, NUNCA en el callback de audio.

use serde::{Deserialize, Serialize};

pub const CANALES: usize = 2;

/// Margen antes de remuestrear (dB, en f64). SoXR reconstruye la señal entre muestras y
/// puede dar picos sobre 0 dBFS (también en FLAC de masters muy comprimidos); en entero de
/// 32 bits eso se recortaría. Ajustable cuando se mida cuánto hace falta.
pub const MARGEN_PREDETERMINADO_DB: f64 = -3.0;
/// El ajuste va de 0 a −9 dB en pasos de 0.5 dB
pub const MARGEN_MINIMO_DB: f64 = -9.0;

/// Margen que de verdad se aplica: si ReplayGain ya baja la señal, solo lo que falte
/// (no se suman). ReplayGain positivo no cuenta.
pub fn margen_efectivo(pedido_db: f64, replaygain_db: f64) -> f64 {
    let pedido = if pedido_db.is_finite() { pedido_db.clamp(MARGEN_MINIMO_DB, 0.0) } else { MARGEN_PREDETERMINADO_DB };
    (pedido - replaygain_db.min(0.0)).min(0.0)
}

/// Factor lineal de una ganancia en dB
pub fn factor_db(db: f64) -> f64 {
    10f64.powf(db / 20.0)
}

pub fn texto_margen(db: f64) -> String {
    format!("Margen de {:.1} dB antes de remuestrear (picos entre muestras)", db).replace('-', "−")
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum CalidadSoxr {
    #[serde(rename = "RAPIDA")] Rapida,
    #[serde(rename = "BAJA")] Baja,
    #[serde(rename = "MEDIA")] Media,
    #[serde(rename = "ALTA")] Alta,
    #[serde(rename = "MUY_ALTA")] MuyAlta,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum FaseSoxr {
    #[serde(rename = "LINEAL")] Lineal,
    #[serde(rename = "INTERMEDIA")] Intermedia,
    #[serde(rename = "MINIMA")] Minima,
}

/// Qué remuestreador usar (llega de Kotlin como JSON)
#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
#[serde(tag = "tipo")]
pub enum Remuestreador {
    /// El motor no convierte: lo hace Android si hace falta
    #[serde(rename = "NINGUNO")]
    Ninguno,
    #[serde(rename = "SOXR")]
    Soxr { calidad: CalidadSoxr, fase: FaseSoxr, empinado: bool },
    #[serde(rename = "RUBATO_FFT")]
    RubatoFft,
    #[serde(rename = "RUBATO_SINC")]
    RubatoSinc { longitud: usize },
}

impl Default for Remuestreador {
    fn default() -> Self { Self::Ninguno }
}

impl Remuestreador {
    pub fn descripcion(&self) -> String {
        match self {
            Self::Ninguno => "Ninguno (Android convierte si hace falta)".into(),
            Self::Soxr { calidad, fase, empinado } => format!(
                "SoXr · calidad {} · fase {}{}",
                match calidad {
                    CalidadSoxr::Rapida => "rápida",
                    CalidadSoxr::Baja => "baja (16 bits)",
                    CalidadSoxr::Media => "media (16 bits)",
                    CalidadSoxr::Alta => "alta (20 bits)",
                    CalidadSoxr::MuyAlta => "muy alta (28 bits, doble precisión)",
                },
                match fase { FaseSoxr::Lineal => "lineal", FaseSoxr::Intermedia => "intermedia", FaseSoxr::Minima => "mínima" },
                if *empinado { " · filtro empinado" } else { "" }
            ),
            Self::RubatoFft => "Rubato FFT (síncrono)".into(),
            Self::RubatoSinc { longitud } => format!("Rubato Sinc (asíncrono) · {longitud} puntos · cúbico · Blackman-Harris²"),
        }
    }
}

/// Un convertidor de frecuencia en marcha
pub trait Convertidor: Send {
    /// Convierte `entrada` (estéreo entrelazado) y AGREGA el resultado a `salida`
    fn procesar(&mut self, entrada: &[f64], salida: &mut Vec<f64>) -> Result<(), String>;
    /// Fin del audio: entrega lo que quede dentro del filtro
    fn vaciar(&mut self, salida: &mut Vec<f64>) -> Result<(), String>;
    /// Retardo del filtro, en frames de salida (si se conoce)
    fn retardo_frames(&self) -> Option<f64>;
    fn motor(&self) -> String;
}

/// Decide la frecuencia de salida y si el motor remuestrea. Pura (se prueba sin teléfono).
/// Devuelve (frecuencia de salida, estado): ACTIVO | NO_NECESARIO | NO_SOLICITADO | SIN_DESTINO
pub fn decidir(r: Remuestreador, frecuencia: u32, mezclador: Option<u32>) -> (u32, &'static str) {
    if r == Remuestreador::Ninguno {
        return (frecuencia, "NO_SOLICITADO");
    }
    match mezclador {
        None => (frecuencia, "SIN_DESTINO"),
        Some(m) if m == frecuencia => (frecuencia, "NO_NECESARIO"),
        Some(m) => (m, "ACTIVO"),
    }
}

pub fn crear(r: Remuestreador, entrada_hz: u32, salida_hz: u32) -> Result<Option<Box<dyn Convertidor>>, String> {
    if entrada_hz == salida_hz || r == Remuestreador::Ninguno {
        return Ok(None);
    }
    Ok(Some(match r {
        Remuestreador::Ninguno => unreachable!(),
        Remuestreador::Soxr { calidad, fase, empinado } => Box::new(soxr::Soxr::nuevo(entrada_hz, salida_hz, calidad, fase, empinado)?),
        Remuestreador::RubatoFft => Box::new(rubato_conv::Rubato::fft(entrada_hz, salida_hz)?),
        Remuestreador::RubatoSinc { longitud } => Box::new(rubato_conv::Rubato::sinc(entrada_hz, salida_hz, longitud)?),
    }))
}

// ---------------- SoXr (libsoxr por FFI) ----------------

mod soxr {
    use super::*;
    use std::ffi::{c_char, c_double, c_uint, c_ulong, c_void, CStr};
    use std::ptr::{null, null_mut};

    #[repr(C)]
    struct IoSpec { itype: c_uint, otype: c_uint, scale: c_double, e: *mut c_void, flags: c_ulong }
    #[repr(C)]
    struct QualitySpec { precision: c_double, phase_response: c_double, passband_end: c_double, stopband_begin: c_double, e: *mut c_void, flags: c_ulong }
    #[repr(C)]
    struct RuntimeSpec { log2_min_dft_size: c_uint, log2_large_dft_size: c_uint, coef_size_kbytes: c_uint, num_threads: c_uint, e: *mut c_void, flags: c_ulong }

    type SoxrT = *mut c_void;
    type ErrorT = *const c_char;

    extern "C" {
        fn soxr_create(irate: c_double, orate: c_double, canales: c_uint, error: *mut ErrorT,
                       io: *const IoSpec, q: *const QualitySpec, rt: *const RuntimeSpec) -> SoxrT;
        fn soxr_process(s: SoxrT, entrada: *const c_void, ilen: usize, idone: *mut usize,
                        salida: *mut c_void, olen: usize, odone: *mut usize) -> ErrorT;
        fn soxr_delay(s: SoxrT) -> c_double;
        fn soxr_engine(s: SoxrT) -> *const c_char;
        fn soxr_delete(s: SoxrT);
        fn soxr_quality_spec(receta: c_ulong, flags: c_ulong) -> QualitySpec;
        fn soxr_io_spec(itype: c_uint, otype: c_uint) -> IoSpec;
        fn soxr_runtime_spec(hilos: c_uint) -> RuntimeSpec;
    }

    /// soxr_datatype_t: SOXR_FLOAT64_I (entrelazado, doble precisión)
    const FLOAT64_I: c_uint = 1;
    const SOXR_LINEAR_PHASE: c_ulong = 0x00;
    const SOXR_INTERMEDIATE_PHASE: c_ulong = 0x10;
    const SOXR_MINIMUM_PHASE: c_ulong = 0x30;
    const SOXR_STEEP_FILTER: c_ulong = 0x40;

    fn texto(e: ErrorT) -> Option<String> {
        if e.is_null() { None } else { Some(unsafe { CStr::from_ptr(e) }.to_string_lossy().into_owned()) }
    }

    pub struct Soxr {
        s: SoxrT,
        razon: f64,
        motor: String,
        temporal: Vec<f64>,
    }

    // El puntero solo lo usa el hilo de la sesión
    unsafe impl Send for Soxr {}

    impl Soxr {
        pub fn nuevo(entrada: u32, salida: u32, calidad: CalidadSoxr, fase: FaseSoxr, empinado: bool) -> Result<Self, String> {
            let receta: c_ulong = match calidad {
                CalidadSoxr::Rapida => 0,
                CalidadSoxr::Baja => 1,
                CalidadSoxr::Media => 2,
                CalidadSoxr::Alta => 4,
                CalidadSoxr::MuyAlta => 6,
            };
            let mut banderas = match fase {
                FaseSoxr::Lineal => SOXR_LINEAR_PHASE,
                FaseSoxr::Intermedia => SOXR_INTERMEDIATE_PHASE,
                FaseSoxr::Minima => SOXR_MINIMUM_PHASE,
            };
            if empinado { banderas |= SOXR_STEEP_FILTER; }
            let mut error: ErrorT = null();
            let s = unsafe {
                let q = soxr_quality_spec(receta, banderas);
                let io = soxr_io_spec(FLOAT64_I, FLOAT64_I);
                let rt = soxr_runtime_spec(1);
                soxr_create(entrada as f64, salida as f64, CANALES as c_uint, &mut error, &io, &q, &rt)
            };
            if let Some(e) = texto(error) { return Err(format!("libsoxr: {e}")); }
            if s.is_null() { return Err("libsoxr no creó el convertidor".into()); }
            let motor = texto(unsafe { soxr_engine(s) }).unwrap_or_default();
            Ok(Self { s, razon: salida as f64 / entrada as f64, motor, temporal: Vec::new() })
        }

        fn correr(&mut self, entrada: Option<&[f64]>, salida: &mut Vec<f64>) -> Result<(), String> {
            let mut pos = 0usize;
            let frames_in = entrada.map_or(0, |e| e.len() / CANALES);
            loop {
                let restantes = frames_in - pos;
                let cap = ((restantes as f64 * self.razon) as usize + 512).max(1024);
                self.temporal.resize(cap * CANALES, 0.0);
                let (mut idone, mut odone) = (0usize, 0usize);
                let ptr_in = match entrada {
                    Some(e) => e[pos * CANALES..].as_ptr() as *const c_void,
                    None => null(), // fin de entrada: vaciar el filtro
                };
                let err = unsafe {
                    soxr_process(self.s, ptr_in, restantes, &mut idone, self.temporal.as_mut_ptr() as *mut c_void, cap, &mut odone)
                };
                if let Some(e) = texto(err) { return Err(format!("libsoxr: {e}")); }
                salida.extend_from_slice(&self.temporal[..odone * CANALES]);
                pos += idone;
                let termino = match entrada { Some(_) => pos >= frames_in && odone < cap, None => odone == 0 };
                if termino { return Ok(()); }
            }
        }
    }

    impl Convertidor for Soxr {
        fn procesar(&mut self, entrada: &[f64], salida: &mut Vec<f64>) -> Result<(), String> {
            self.correr(Some(entrada), salida)
        }
        fn vaciar(&mut self, salida: &mut Vec<f64>) -> Result<(), String> {
            self.correr(None, salida)
        }
        fn retardo_frames(&self) -> Option<f64> { Some(unsafe { soxr_delay(self.s) }) }
        fn motor(&self) -> String { format!("libsoxr 0.1.3 ({})", self.motor) }
    }

    impl Drop for Soxr {
        fn drop(&mut self) { unsafe { soxr_delete(self.s) }; self.s = null_mut(); }
    }
}

// ---------------- Rubato ----------------

mod rubato_conv {
    use super::*;
    use audioadapter_buffers::direct::InterleavedSlice;
    use rubato::{Async, FixedAsync, FixedSync, Fft, Indexing, Resampler, SincInterpolationParameters, SincInterpolationType, WindowFunction};

    const BLOQUE: usize = 1024;

    pub struct Rubato {
        r: Box<dyn Resampler<f64> + Send>,
        nombre: &'static str,
        /// Entrada pendiente (aún no completa un bloque)
        pendiente: Vec<f64>,
        temporal: Vec<f64>,
        /// Frames de salida que hay que descartar al inicio (retardo del filtro)
        por_descartar: usize,
        entrada_total: u64,
        salida_total: u64,
        razon: f64,
    }

    impl Rubato {
        pub fn fft(entrada: u32, salida: u32) -> Result<Self, String> {
            let r = Fft::<f64>::new(entrada as usize, salida as usize, BLOQUE, CANALES, FixedSync::Input)
                .map_err(|e| format!("rubato: {e}"))?;
            Ok(Self::armar(Box::new(r), "rubato 5.1 · FFT", entrada, salida))
        }

        pub fn sinc(entrada: u32, salida: u32, longitud: usize) -> Result<Self, String> {
            let p = SincInterpolationParameters {
                sinc_len: longitud.clamp(32, 1024),
                f_cutoff: None,
                oversampling_factor: 128,
                interpolation: SincInterpolationType::Cubic,
                window: WindowFunction::BlackmanHarris2,
            };
            let r = Async::<f64>::new_sinc(salida as f64 / entrada as f64, 1.1, &p, BLOQUE, CANALES, FixedAsync::Input)
                .map_err(|e| format!("rubato: {e}"))?;
            Ok(Self::armar(Box::new(r), "rubato 5.1 · Sinc", entrada, salida))
        }

        fn armar(r: Box<dyn Resampler<f64> + Send>, nombre: &'static str, entrada: u32, salida: u32) -> Self {
            let por_descartar = r.output_delay();
            Self {
                r, nombre, pendiente: Vec::with_capacity(BLOQUE * CANALES * 2), temporal: Vec::new(),
                por_descartar, entrada_total: 0, salida_total: 0, razon: salida as f64 / entrada as f64,
            }
        }

        /// Procesa un bloque; `parcial` = frames reales si es el último (resto con silencio)
        fn bloque(&mut self, datos: &[f64], parcial: Option<usize>, salida: &mut Vec<f64>) -> Result<usize, String> {
            let n_in = self.r.input_frames_next();
            let n_out = self.r.output_frames_next();
            self.temporal.resize(n_out * CANALES, 0.0);
            let entrada = InterleavedSlice::new(datos, CANALES, n_in).map_err(|e| format!("rubato: {e}"))?;
            let mut destino = InterleavedSlice::new_mut(&mut self.temporal, CANALES, n_out).map_err(|e| format!("rubato: {e}"))?;
            let indice = parcial.map(|p| Indexing { input_offset: 0, output_offset: 0, partial_len: Some(p), active_channels_mask: None });
            let (_, hechos) = self.r.process_into_buffer(&entrada, &mut destino, indice.as_ref()).map_err(|e| format!("rubato: {e}"))?;
            let saltar = self.por_descartar.min(hechos);
            self.por_descartar -= saltar;
            salida.extend_from_slice(&self.temporal[saltar * CANALES..hechos * CANALES]);
            self.salida_total += (hechos - saltar) as u64;
            Ok(n_in)
        }
    }

    impl Convertidor for Rubato {
        fn procesar(&mut self, entrada: &[f64], salida: &mut Vec<f64>) -> Result<(), String> {
            self.entrada_total += (entrada.len() / CANALES) as u64;
            self.pendiente.extend_from_slice(entrada);
            loop {
                let n_in = self.r.input_frames_next();
                if self.pendiente.len() < n_in * CANALES { return Ok(()); }
                let bloque: Vec<f64> = self.pendiente.drain(..n_in * CANALES).collect();
                self.bloque(&bloque, None, salida)?;
            }
        }

        fn vaciar(&mut self, salida: &mut Vec<f64>) -> Result<(), String> {
            // Lo esperado exacto: entrada × razón. Se alimenta silencio hasta alcanzarlo y se recorta.
            let esperado = (self.entrada_total as f64 * self.razon).round() as u64;
            let mut resto = std::mem::take(&mut self.pendiente);
            let mut vueltas = 0;
            while self.salida_total < esperado && vueltas < 64 {
                let n_in = self.r.input_frames_next();
                let reales = (resto.len() / CANALES).min(n_in);
                let mut bloque = resto[..reales * CANALES].to_vec();
                resto.drain(..reales * CANALES);
                bloque.resize(n_in * CANALES, 0.0);
                let antes = salida.len();
                self.bloque(&bloque, Some(reales), salida)?;
                if self.salida_total > esperado {
                    let sobra = (self.salida_total - esperado) as usize;
                    let nuevo_largo = salida.len().saturating_sub(sobra * CANALES).max(antes.min(salida.len()));
                    salida.truncate(nuevo_largo);
                    self.salida_total = esperado;
                }
                vueltas += 1;
            }
            Ok(())
        }

        fn retardo_frames(&self) -> Option<f64> { Some(self.r.output_delay() as f64) }
        fn motor(&self) -> String { self.nombre.into() }
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    fn seno(hz: f64, frecuencia: u32, segundos: f64) -> Vec<f64> {
        let n = (frecuencia as f64 * segundos) as usize;
        let mut v = Vec::with_capacity(n * 2);
        for i in 0..n {
            let x = (2.0 * std::f64::consts::PI * hz * i as f64 / frecuencia as f64).sin() * 0.5;
            v.push(x);
            v.push(x);
        }
        v
    }

    /// Convierte en bloques irregulares (como llegan los paquetes) y devuelve la salida
    fn convertir(r: Remuestreador, de: u32, a: u32, entrada: &[f64]) -> (Vec<f64>, String) {
        let mut c = crear(r, de, a).unwrap().expect("debe crear convertidor");
        let mut salida = Vec::new();
        for trozo in entrada.chunks(4096 * 2 + 6) {
            c.procesar(trozo, &mut salida).unwrap();
        }
        c.vaciar(&mut salida).unwrap();
        (salida, c.motor())
    }

    fn rms(v: &[f64]) -> f64 {
        (v.iter().map(|x| x.powi(2)).sum::<f64>() / v.len().max(1) as f64).sqrt()
    }

    fn todos() -> Vec<Remuestreador> {
        vec![
            Remuestreador::Soxr { calidad: CalidadSoxr::Alta, fase: FaseSoxr::Lineal, empinado: false },
            Remuestreador::Soxr { calidad: CalidadSoxr::MuyAlta, fase: FaseSoxr::Minima, empinado: true },
            Remuestreador::Soxr { calidad: CalidadSoxr::Rapida, fase: FaseSoxr::Lineal, empinado: false },
            Remuestreador::RubatoFft,
            Remuestreador::RubatoSinc { longitud: 256 },
        ]
    }

    #[test]
    fn decision_de_remuestreo() {
        let s = Remuestreador::Soxr { calidad: CalidadSoxr::MuyAlta, fase: FaseSoxr::Lineal, empinado: false };
        assert_eq!(decidir(s, 44_100, Some(48_000)), (48_000, "ACTIVO"));
        assert_eq!(decidir(s, 48_000, Some(48_000)), (48_000, "NO_NECESARIO"));
        assert_eq!(decidir(s, 96_000, Some(48_000)), (48_000, "ACTIVO"));
        assert_eq!(decidir(s, 96_000, None), (96_000, "SIN_DESTINO"));
        assert_eq!(decidir(Remuestreador::Ninguno, 44_100, Some(48_000)), (44_100, "NO_SOLICITADO"));
    }

    #[test]
    fn misma_frecuencia_o_ninguno_no_crea_convertidor() {
        assert!(crear(Remuestreador::RubatoFft, 48_000, 48_000).unwrap().is_none());
        assert!(crear(Remuestreador::Ninguno, 44_100, 48_000).unwrap().is_none());
    }

    #[test]
    fn largo_de_salida_cuadra_con_la_razon() {
        for (de, a) in [(44_100u32, 48_000u32), (96_000, 48_000), (192_000, 48_000), (48_000, 44_100)] {
            let entrada = seno(1000.0, de, 1.0);
            for r in todos() {
                let (salida, motor) = convertir(r, de, a, &entrada);
                let esperado = a as i64; // 1 s
                let obtenido = (salida.len() / 2) as i64;
                assert!((obtenido - esperado).abs() <= 2, "{motor} {de}→{a}: {obtenido} frames, se esperaban {esperado}");
            }
        }
    }

    #[test]
    fn conserva_la_senal() {
        // Un seno de 1 kHz debe salir con la misma energía (RMS ≈ 0.354) en la parte estable
        let entrada = seno(1000.0, 44_100, 1.0);
        for r in todos() {
            let (salida, motor) = convertir(r, 44_100, 48_000, &entrada);
            let centro = &salida[salida.len() / 4..salida.len() * 3 / 4];
            let v = rms(centro);
            assert!((v - 0.3536).abs() < 0.01, "{motor}: RMS {v}");
        }
    }

    #[test]
    fn muy_alta_usa_doble_precision() {
        let c = crear(Remuestreador::Soxr { calidad: CalidadSoxr::MuyAlta, fase: FaseSoxr::Lineal, empinado: false }, 44_100, 48_000).unwrap().unwrap();
        assert!(c.motor().contains("cr64"), "motor: {}", c.motor());
        let c = crear(Remuestreador::Soxr { calidad: CalidadSoxr::Alta, fase: FaseSoxr::Lineal, empinado: false }, 44_100, 48_000).unwrap().unwrap();
        assert!(c.motor().contains("cr32"), "motor: {}", c.motor());
    }

    #[test]
    fn configuracion_llega_en_json() {
        let r: Remuestreador = serde_json::from_str(r#"{"tipo":"SOXR","calidad":"MUY_ALTA","fase":"MINIMA","empinado":true}"#).unwrap();
        assert_eq!(r, Remuestreador::Soxr { calidad: CalidadSoxr::MuyAlta, fase: FaseSoxr::Minima, empinado: true });
        let r: Remuestreador = serde_json::from_str(r#"{"tipo":"RUBATO_SINC","longitud":128}"#).unwrap();
        assert_eq!(r, Remuestreador::RubatoSinc { longitud: 128 });
        let r: Remuestreador = serde_json::from_str(r#"{"tipo":"NINGUNO"}"#).unwrap();
        assert_eq!(r, Remuestreador::Ninguno);
    }

    #[test]
    fn margen_ajustable_y_replaygain() {
        assert!((factor_db(-1.0) - 0.891_250_938).abs() < 1e-9);
        assert_eq!(texto_margen(-3.0), "Margen de −3.0 dB antes de remuestrear (picos entre muestras)");
        // Sin ReplayGain: el pedido, acotado a 0..−9 dB
        assert_eq!(margen_efectivo(-3.0, 0.0), -3.0);
        assert_eq!(margen_efectivo(-12.0, 0.0), -9.0);
        assert_eq!(margen_efectivo(2.0, 0.0), 0.0);
        // ReplayGain ya baja: solo lo que falta
        assert_eq!(margen_efectivo(-3.0, -1.0), -2.0);
        assert_eq!(margen_efectivo(-3.0, -6.0), 0.0);
        // ReplayGain positivo no cuenta
        assert_eq!(margen_efectivo(-3.0, 2.5), -3.0);
        assert_eq!(margen_efectivo(f64::NAN, 0.0), MARGEN_PREDETERMINADO_DB);
    }
}

/// Bloque 7, punto 5: SoXR «alta» contra «muy alta» a 384 kHz (medición de la antigua ruta
/// directa, retirada en 0.13.0; sirve para comparar las calidades de SoXR)
#[cfg(test)]
mod calidad_384 {
    use super::*;

    const ALTA: Remuestreador = Remuestreador::Soxr { calidad: CalidadSoxr::Alta, fase: FaseSoxr::Lineal, empinado: false };
    const MUY_ALTA: Remuestreador = Remuestreador::Soxr { calidad: CalidadSoxr::MuyAlta, fase: FaseSoxr::Lineal, empinado: false };

    fn tono(hz: f64, fs: u32, segundos: f64, amplitud: f64) -> Vec<f64> {
        let n = (fs as f64 * segundos) as usize;
        (0..n).flat_map(|i| { let v = amplitud * (2.0 * std::f64::consts::PI * hz * i as f64 / fs as f64).sin(); [v, v] }).collect()
    }

    fn convertir(r: Remuestreador, de: u32, a: u32, x: &[f64]) -> (Vec<f64>, f64) {
        let mut c = crear(r, de, a).unwrap().unwrap();
        let mut y = Vec::new();
        let t = std::time::Instant::now();
        for b in x.chunks(8192) {
            c.procesar(b, &mut y).unwrap();
        }
        c.vaciar(&mut y).unwrap();
        (y, t.elapsed().as_secs_f64())
    }

    /// Amplitud del tono (ajuste por mínimos cuadrados a seno + coseno) y, en dB respecto
    /// del tono, todo lo demás (ruido, distorsión, imágenes): THD+N. Canal izquierdo, la
    /// parte estable (sin los bordes del filtro).
    fn analizar(y: &[f64], fs: u32, hz: f64) -> (f64, f64) {
        let v: Vec<f64> = y.chunks_exact(2).map(|f| f[0]).collect();
        let v = &v[v.len() / 8..v.len() * 7 / 8];
        let w = 2.0 * std::f64::consts::PI * hz / fs as f64;
        let (mut ss, mut cc, mut sc, mut ys, mut yc) = (0.0, 0.0, 0.0, 0.0, 0.0);
        for (i, &x) in v.iter().enumerate() {
            let (s, c) = (w * i as f64).sin_cos();
            ss += s * s; cc += c * c; sc += s * c; ys += x * s; yc += x * c;
        }
        let det = ss * cc - sc * sc;
        let a = (ys * cc - yc * sc) / det;
        let b = (yc * ss - ys * sc) / det;
        let resto: f64 = v.iter().enumerate().map(|(i, &x)| { let (s, c) = (w * i as f64).sin_cos(); (x - a * s - b * c).powi(2) }).sum::<f64>() / v.len() as f64;
        let amp = (a * a + b * b).sqrt();
        (amp, 10.0 * (resto / (amp * amp / 2.0)).log10())
    }

    /// (calidad, entrada → THD+N de 1 kHz, desviación máxima 20 Hz–20 kHz, veces tiempo real)
    fn medir(r: Remuestreador, de: u32) -> (f64, f64, f64) {
        let (y, t) = convertir(r, de, 384_000, &tono(1_000.0, de, 2.0, 0.5));
        let (amp, thdn) = analizar(&y, 384_000, 1_000.0);
        let mut desviacion = (20.0 * (amp / 0.5).log10()).abs();
        for hz in [20.0, 100.0, 5_000.0, 10_000.0, 15_000.0, 19_000.0, 20_000.0] {
            let (y, _) = convertir(r, de, 384_000, &tono(hz, de, 0.5, 0.5));
            let (a, _) = analizar(&y, 384_000, hz);
            desviacion = desviacion.max((20.0 * (a / 0.5).log10()).abs());
        }
        (thdn, desviacion, 2.0 / t)
    }

    /// cargo test --release tabla_soxr_384 -- --nocapture
    #[test]
    fn tabla_soxr_384() {
        println!("| SoXR → 384 kHz | Entrada | THD+N (1 kHz, −6 dBFS) | Respuesta 20 Hz–20 kHz | Veces tiempo real (PC) |");
        println!("|---|---|---|---|---|");
        for de in [44_100u32, 48_000, 96_000, 352_800] {
            for (nombre, r) in [("alta", ALTA), ("muy alta", MUY_ALTA)] {
                let (thdn, desv, x) = medir(r, de);
                println!("| {nombre} | {:.1} kHz | {thdn:.1} dB | ±{desv:.5} dB | {x:.1}× |", de as f64 / 1000.0);
            }
        }
    }

    /// «Alta» basta en la ruta directa: ruido + distorsión muy por debajo de lo audible (y
    /// del ruido de un DAC de 24 bits) y respuesta plana en la banda de audio
    #[test]
    fn alta_a_384_khz_basta() {
        for de in [44_100u32, 48_000, 96_000] {
            let (thdn, desv, _) = medir(ALTA, de);
            assert!(thdn < -110.0, "{de} Hz: THD+N {thdn:.1} dB");
            assert!(desv < 0.01, "{de} Hz: respuesta ±{desv} dB");
        }
    }
}

/// Bloque 7: SoXR en varios hilos a la vez (la sesión y la preparación de la siguiente). La
/// caché de tablas FFT de libsoxr es global: sin candados de verdad salía basura de vez en cuando.
#[cfg(test)]
mod hilos_soxr {
    use super::*;

    fn convertir(r: Remuestreador, de: u32, a: u32) -> Vec<f64> {
        let x: Vec<f64> = (0..de as usize / 2).flat_map(|i| { let v = 0.4 * (i as f64 * 0.031).sin(); [v, -v] }).collect();
        let mut c = crear(r, de, a).unwrap().unwrap();
        let mut y = Vec::new();
        for b in x.chunks(3000) {
            c.procesar(b, &mut y).unwrap();
        }
        c.vaciar(&mut y).unwrap();
        y
    }

    #[test]
    fn varios_hilos_dan_lo_mismo_que_uno() {
        let casos: Vec<(Remuestreador, u32, u32)> = [
            (CalidadSoxr::MuyAlta, 44_100, 384_000), (CalidadSoxr::Alta, 48_000, 384_000),
            (CalidadSoxr::MuyAlta, 352_800, 384_000), (CalidadSoxr::MuyAlta, 96_000, 44_100),
            (CalidadSoxr::Alta, 22_050, 352_800), (CalidadSoxr::MuyAlta, 192_000, 48_000),
        ].into_iter().map(|(q, de, a)| (Remuestreador::Soxr { calidad: q, fase: FaseSoxr::Lineal, empinado: true }, de, a)).collect();
        let referencia: Vec<Vec<f64>> = casos.iter().map(|&(r, de, a)| convertir(r, de, a)).collect();
        for _ in 0..3 {
            let hilos: Vec<_> = casos.iter().cloned().map(|(r, de, a)| std::thread::spawn(move || convertir(r, de, a))).collect();
            for (h, esperado) in hilos.into_iter().zip(&referencia) {
                assert!(h.join().unwrap() == *esperado, "un hilo dio otro resultado");
            }
        }
    }
}
