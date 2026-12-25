//! Remuestreo propio del motor (estéreo entrelazado, f64 desde 0.12.0).
//!
//! Para que la conversión de frecuencia la haga el motor con un algoritmo
//! conocido y medible, en lugar de dejarla al mezclador de Android:
//! - **SoXr** (libsoxr, C): calidades de 16 a 28 bits, fase lineal/intermedia/mínima,
//!   filtro empinado. Todas en doble precisión (motor cr64).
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
#[derive(Clone, Copy, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(tag = "tipo")]
pub enum Remuestreador {
    /// El motor no convierte: lo hace Android si hace falta
    #[default]
    #[serde(rename = "NINGUNO")]
    Ninguno,
    #[serde(rename = "SOXR")]
    Soxr { calidad: CalidadSoxr, fase: FaseSoxr, empinado: bool },
    #[serde(rename = "RUBATO_FFT")]
    RubatoFft,
    /// `calidad` (0.15.0 #4): los mismos niveles que SoXR. Alta = interpolación cuadrática,
    /// Muy alta = cúbica (la de siempre, predeterminada); las demás, lineal. Medido con 256
    /// puntos, peor caso (15 kHz, 44.1 → 48 kHz): Alta 139.5 dB (SoXR Alta 147 dB), Muy alta
    /// 183.6 dB (SoXR Muy alta 189 dB).
    #[serde(rename = "RUBATO_SINC")]
    RubatoSinc { longitud: usize, calidad: CalidadSoxr },
}

/// Longitud del filtro de Rubato Sinc: 256 por defecto (Automático y Manual); 512 solo en Avanzado
#[cfg(test)]
pub const LONGITUD_SINC_PREDETERMINADA: usize = 256;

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
                    CalidadSoxr::MuyAlta => "muy alta (28 bits)",
                },
                match fase { FaseSoxr::Lineal => "lineal", FaseSoxr::Intermedia => "intermedia", FaseSoxr::Minima => "mínima" },
                if *empinado { " · filtro empinado" } else { "" }
            ),
            Self::RubatoFft => "Rubato FFT (síncrono)".into(),
            Self::RubatoSinc { longitud, calidad } => format!("Rubato Sinc (asíncrono) · {} · {longitud} puntos · {} · Blackman-Harris²",
                match calidad { CalidadSoxr::MuyAlta => "muy alta", CalidadSoxr::Alta => "alta", _ => "baja" },
                match interpolacion_sinc(*calidad) { SincInterpolacion::Cubica => "cúbico", SincInterpolacion::Cuadratica => "cuadrático", SincInterpolacion::Lineal => "lineal" }),
        }
    }
}

/// Interpolación de la tabla de Rubato Sinc según el nivel
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SincInterpolacion { Lineal, Cuadratica, Cubica }

pub fn interpolacion_sinc(calidad: CalidadSoxr) -> SincInterpolacion {
    match calidad {
        CalidadSoxr::MuyAlta => SincInterpolacion::Cubica,
        CalidadSoxr::Alta => SincInterpolacion::Cuadratica,
        _ => SincInterpolacion::Lineal,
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
    /// 0.16.0 #4C: frames de salida que todavía corresponden a la entrada ya recibida (lo que
    /// sigue dentro del filtro y del búfer de entrada): round(entrada · razón) − salida entregada.
    /// Al seguir con el mismo remuestreador en la pista siguiente, es dónde empieza esa pista.
    fn pendientes_salida(&self) -> u64;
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
        Remuestreador::RubatoSinc { longitud, calidad } => Box::new(rubato_conv::Rubato::sinc(entrada_hz, salida_hz, longitud, interpolacion_sinc(calidad))?),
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
    /// Bandera aparte de la receta: sin ella, de Alta para abajo libsoxr calcula en 32 bits
    const SOXR_DOUBLE_PRECISION: c_ulong = 16;

    fn texto(e: ErrorT) -> Option<String> {
        if e.is_null() { None } else { Some(unsafe { CStr::from_ptr(e) }.to_string_lossy().into_owned()) }
    }

    pub struct Soxr {
        s: SoxrT,
        razon: f64,
        motor: String,
        entrada_total: u64,
        salida_total: u64,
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
            // La fase y el filtro van en la receta. Hasta la 0.31.0 iban en las banderas, donde esos números
            // son otra cosa: la fase mínima encendía el motor de velocidad variable (vr32) y seguía lineal
            let mut receta = receta | match fase {
                FaseSoxr::Lineal => SOXR_LINEAR_PHASE,
                FaseSoxr::Intermedia => SOXR_INTERMEDIATE_PHASE,
                FaseSoxr::Minima => SOXR_MINIMUM_PHASE,
            };
            if empinado { receta |= SOXR_STEEP_FILTER; }
            let mut error: ErrorT = null();
            let s = unsafe {
                let q = soxr_quality_spec(receta, SOXR_DOUBLE_PRECISION);
                let io = soxr_io_spec(FLOAT64_I, FLOAT64_I);
                let rt = soxr_runtime_spec(1);
                soxr_create(entrada as f64, salida as f64, CANALES as c_uint, &mut error, &io, &q, &rt)
            };
            if let Some(e) = texto(error) { return Err(format!("libsoxr: {e}")); }
            if s.is_null() { return Err("libsoxr no creó el convertidor".into()); }
            let motor = texto(unsafe { soxr_engine(s) }).unwrap_or_default();
            Ok(Self { s, razon: salida as f64 / entrada as f64, motor, entrada_total: 0, salida_total: 0 })
        }

        fn correr(&mut self, entrada: Option<&[f64]>, salida: &mut Vec<f64>) -> Result<(), String> {
            let mut pos = 0usize;
            let frames_in = entrada.map_or(0, |e| e.len() / CANALES);
            loop {
                let restantes = frames_in - pos;
                let cap = ((restantes as f64 * self.razon) as usize + 512).max(1024);
                // libsoxr escribe directo al final de `salida`: sin un búfer intermedio que copiar
                salida.reserve(cap * CANALES);
                let (mut idone, mut odone) = (0usize, 0usize);
                let ptr_in = match entrada {
                    Some(e) => e[pos * CANALES..].as_ptr() as *const c_void,
                    None => null(), // fin de entrada: vaciar el filtro
                };
                let err = unsafe {
                    soxr_process(self.s, ptr_in, restantes, &mut idone, salida.spare_capacity_mut().as_mut_ptr() as *mut c_void, cap, &mut odone)
                };
                if let Some(e) = texto(err) { return Err(format!("libsoxr: {e}")); }
                // SAFETY: se reservaron `cap` frames y libsoxr escribió los primeros `odone`, que nunca pasan de `cap`
                unsafe { salida.set_len(salida.len() + odone.min(cap) * CANALES) };
                self.salida_total += odone as u64;
                self.entrada_total += idone as u64;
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
        fn pendientes_salida(&self) -> u64 {
            ((self.entrada_total as f64 * self.razon).round() as u64).saturating_sub(self.salida_total)
        }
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
        /// Bloque con el que se vacía al final (el resto y silencio): se reusa entre vueltas
        final_: Vec<f64>,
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
            Ok(Self::armar(Box::new(r), "rubato 5.1.1 · FFT", entrada, salida))
        }

        pub fn sinc(entrada: u32, salida: u32, longitud: usize, interpolacion: SincInterpolacion) -> Result<Self, String> {
            let p = SincInterpolationParameters {
                sinc_len: longitud.clamp(32, 1024),
                f_cutoff: None,
                oversampling_factor: 128,
                interpolation: match interpolacion {
                    SincInterpolacion::Cubica => SincInterpolationType::Cubic,
                    SincInterpolacion::Cuadratica => SincInterpolationType::Quadratic,
                    SincInterpolacion::Lineal => SincInterpolationType::Linear,
                },
                window: WindowFunction::BlackmanHarris2,
            };
            let r = Async::<f64>::new_sinc(salida as f64 / entrada as f64, 1.1, &p, BLOQUE, CANALES, FixedAsync::Input)
                .map_err(|e| format!("rubato: {e}"))?;
            Ok(Self::armar(Box::new(r), "rubato 5.1.1 · Sinc", entrada, salida))
        }

        fn armar(r: Box<dyn Resampler<f64> + Send>, nombre: &'static str, entrada: u32, salida: u32) -> Self {
            let por_descartar = r.output_delay();
            Self {
                r, nombre, pendiente: Vec::with_capacity(BLOQUE * CANALES * 2), temporal: Vec::new(), final_: Vec::new(),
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
            // Cada bloque se pasa como rebanada de `pendiente` (sin copiarlo a un Vec nuevo) y lo
            // consumido se recorta UNA vez al final (antes: un drain+collect por bloque)
            let pendiente = std::mem::take(&mut self.pendiente);
            let mut usado = 0;
            let mut resultado = Ok(());
            loop {
                let n = self.r.input_frames_next() * CANALES;
                if pendiente.len() - usado < n { break; }
                if let Err(e) = self.bloque(&pendiente[usado..usado + n], None, salida) {
                    resultado = Err(e);
                    break;
                }
                usado += n;
            }
            self.pendiente = pendiente;
            self.pendiente.drain(..usado);
            resultado
        }

        fn vaciar(&mut self, salida: &mut Vec<f64>) -> Result<(), String> {
            // Lo esperado exacto: entrada × razón. Se alimenta silencio hasta alcanzarlo y se recorta.
            let esperado = (self.entrada_total as f64 * self.razon).round() as u64;
            let mut resto = std::mem::take(&mut self.pendiente);
            let mut bloque = std::mem::take(&mut self.final_);
            let mut vueltas = 0;
            while self.salida_total < esperado && vueltas < 64 {
                let n_in = self.r.input_frames_next();
                let reales = (resto.len() / CANALES).min(n_in);
                bloque.clear();
                bloque.extend_from_slice(&resto[..reales * CANALES]);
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
            self.final_ = bloque;
            Ok(())
        }

        fn retardo_frames(&self) -> Option<f64> { Some(self.r.output_delay() as f64) }
        fn pendientes_salida(&self) -> u64 {
            ((self.entrada_total as f64 * self.razon).round() as u64).saturating_sub(self.salida_total)
        }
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

    /// Vaciar con el búfer guardado no deja restos de una vuelta en la siguiente: el final es el
    /// mismo que alimentando a mano el silencio que hace falta y recortando a lo esperado
    #[test]
    fn vaciar_da_lo_mismo_que_alimentar_silencio() {
        for r in [Remuestreador::RubatoFft, Remuestreador::RubatoSinc { longitud: 256, calidad: CalidadSoxr::MuyAlta }] {
            for (de, a) in [(44_100, 48_000), (96_000, 44_100)] {
                // Con y sin un resto que no llena un bloque
                for frames in [1usize, 700, 4_096, 30_011] {
                    let mut entrada = seno(997.0, de, 1.0);
                    entrada.truncate(frames * 2);
                    let (vaciado, _) = convertir(r, de, a, &entrada);
                    entrada.resize(entrada.len() + de as usize * 2, 0.0);
                    let mut c = crear(r, de, a).unwrap().unwrap();
                    let mut a_mano = Vec::new();
                    c.procesar(&entrada, &mut a_mano).unwrap();
                    assert_eq!(vaciado.len(), (frames as f64 * a as f64 / de as f64).round() as usize * 2);
                    assert!(vaciado[..] == a_mano[..vaciado.len()], "{r:?} {de} → {a}, {frames} frames");
                }
            }
        }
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
            Remuestreador::RubatoSinc { longitud: 256, calidad: CalidadSoxr::MuyAlta },
            Remuestreador::RubatoSinc { longitud: 256, calidad: CalidadSoxr::Alta },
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

    /// SNR (dB) de un seno de `hz` convertido: ajuste por mínimos cuadrados a la frecuencia exacta
    fn snr_seno(r: Remuestreador, hz: f64, de: u32, a: u32) -> f64 {
        let entrada = seno(hz, de, 1.0);
        let (salida, _) = convertir(r, de, a, &entrada);
        let l: Vec<f64> = salida.chunks(2).map(|f| f[0]).collect();
        let (off, m) = (l.len() / 4, &l[l.len() / 4..l.len() * 3 / 4]);
        let w = 2.0 * std::f64::consts::PI * hz / a as f64;
        let (mut ss, mut cc, mut sc, mut ys, mut yc) = (0.0, 0.0, 0.0, 0.0, 0.0);
        for (k, v) in m.iter().enumerate() {
            let (s, c) = ((k + off) as f64 * w).sin_cos();
            ss += s * s; cc += c * c; sc += s * c; ys += v * s; yc += v * c;
        }
        let det = ss * cc - sc * sc;
        let (aa, bb) = ((ys * cc - yc * sc) / det, (yc * ss - ys * sc) / det);
        let (mut err, mut sig) = (0.0, 0.0);
        for (k, v) in m.iter().enumerate() {
            let (s, c) = ((k + off) as f64 * w).sin_cos();
            let e = aa * s + bb * c;
            err += (v - e) * (v - e);
            sig += e * e;
        }
        10.0 * (sig / err).log10()
    }

    /// 0.15.0 #4: Rubato Sinc usa los mismos niveles que SoXR: Alta (cuadrático) pasa de los 20 bits (122 dB)
    /// de SoXR Alta, y Muy alta (cúbico) queda muy por encima de Alta, con 256 puntos
    #[test]
    fn niveles_de_sinc_a_la_altura_de_soxr() {
        let soxr_alta = Remuestreador::Soxr { calidad: CalidadSoxr::Alta, fase: FaseSoxr::Lineal, empinado: false };
        let sinc = |calidad| Remuestreador::RubatoSinc { longitud: LONGITUD_SINC_PREDETERMINADA, calidad };
        let (s_alta, r_alta, r_muy) = (snr_seno(soxr_alta, 15_000.0, 44_100, 48_000),
            snr_seno(sinc(CalidadSoxr::Alta), 15_000.0, 44_100, 48_000), snr_seno(sinc(CalidadSoxr::MuyAlta), 15_000.0, 44_100, 48_000));
        assert!(r_alta > 135.0, "Sinc Alta {r_alta:.1} dB");
        // En 32 bits daba 133
        assert!(s_alta > 145.0, "SoXR Alta {s_alta:.1} dB");
        assert!(r_muy > r_alta + 30.0, "Sinc Muy alta {r_muy:.1} dB, Alta {r_alta:.1} dB");
        assert_eq!(interpolacion_sinc(CalidadSoxr::Alta), SincInterpolacion::Cuadratica);
        assert_eq!(interpolacion_sinc(CalidadSoxr::MuyAlta), SincInterpolacion::Cubica);
        assert!(sinc(CalidadSoxr::Alta).descripcion().contains("cuadrático"));
    }

    /// Todas las calidades, fases y filtros calculan en 64 bits
    #[test]
    fn soxr_siempre_en_doble_precision() {
        for calidad in [CalidadSoxr::Rapida, CalidadSoxr::Baja, CalidadSoxr::Media, CalidadSoxr::Alta, CalidadSoxr::MuyAlta] {
            for fase in [FaseSoxr::Lineal, FaseSoxr::Intermedia, FaseSoxr::Minima] {
                for empinado in [false, true] {
                    let c = crear(Remuestreador::Soxr { calidad, fase, empinado }, 44_100, 48_000).unwrap().unwrap();
                    assert!(c.motor().contains("cr64"), "{calidad:?} {fase:?} {empinado}: {}", c.motor());
                }
            }
        }
    }

    /// Energía de la respuesta a un impulso antes y después de su pico
    fn antes_y_despues(fase: FaseSoxr, empinado: bool) -> (f64, f64) {
        let mut c = crear(Remuestreador::Soxr { calidad: CalidadSoxr::MuyAlta, fase, empinado }, 44_100, 48_000).unwrap().unwrap();
        let mut x = vec![0.0; 8_820 * 2];
        (x[8_820], x[8_821]) = (1.0, 1.0);
        let mut y = Vec::new();
        c.procesar(&x, &mut y).unwrap();
        c.vaciar(&mut y).unwrap();
        let y: Vec<f64> = y.chunks(2).map(|f| f[0]).collect();
        let pico = (0..y.len()).max_by(|a, b| y[*a].abs().total_cmp(&y[*b].abs())).unwrap();
        let e = |v: &[f64]| v.iter().map(|x| x * x).sum::<f64>();
        (e(&y[..pico]), e(&y[pico + 1..]))
    }

    /// La fase y el filtro que se eligen son los que suenan
    #[test]
    fn la_fase_y_el_filtro_de_soxr_se_aplican() {
        let (a, d) = antes_y_despues(FaseSoxr::Lineal, false);
        assert!((a / d - 1.0).abs() < 0.01, "lineal: igual a los dos lados ({a}, {d})");
        let (ai, di) = antes_y_despues(FaseSoxr::Intermedia, false);
        assert!(di > ai * 1.5, "intermedia: más después ({ai}, {di})");
        let (am, dm) = antes_y_despues(FaseSoxr::Minima, false);
        assert!(dm > am * 8.0, "mínima: casi todo después ({am}, {dm})");
        let (ae, _) = antes_y_despues(FaseSoxr::Lineal, true);
        assert!((ae / a - 1.0).abs() > 0.05, "el empinado es otro filtro ({ae}, {a})");
    }

    #[test]
    fn configuracion_llega_en_json() {
        let r: Remuestreador = serde_json::from_str(r#"{"tipo":"SOXR","calidad":"MUY_ALTA","fase":"MINIMA","empinado":true}"#).unwrap();
        assert_eq!(r, Remuestreador::Soxr { calidad: CalidadSoxr::MuyAlta, fase: FaseSoxr::Minima, empinado: true });
        let r: Remuestreador = serde_json::from_str(r#"{"tipo":"RUBATO_SINC","longitud":256,"calidad":"ALTA"}"#).unwrap();
        assert_eq!(r, Remuestreador::RubatoSinc { longitud: 256, calidad: CalidadSoxr::Alta });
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
