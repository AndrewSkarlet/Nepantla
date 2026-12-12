//! Generador reproducible de archivos WAV de prueba.
//!
//! La señal se calcula en f64 y se escribe DIRECTAMENTE en cada formato
//! (no se convierte un archivo de 16 bits en uno de 24/32):
//! - PCM entero 16 bits: round(x · 32768)
//! - PCM entero 24 bits: round(x · 8388608)
//! - IEEE Float 32 bits: x as f32
//!
//! Señal (idéntica en los tres, determinista):
//! - 0–10 s: tonos de 100 Hz, 1 kHz y 10 kHz sumados (−18 dBFS cada uno)
//! - 10–30 s: barrido logarítmico de 20 Hz a 20 kHz a −6 dBFS
//! - Canal derecho = 0.7 × izquierdo (para detectar canales cruzados)
//! - Rampas de 10 ms al inicio, en el cambio y al final (sin clics)
//!
//! Pico máximo teórico: 0.5 (−6 dBFS): queda margen de sobra contra el clipping.
//!
//! Señal **completa** (segunda batería, frecuencias de muestreo):
//! - 0–8 s: los mismos tres tonos
//! - 8–22 s: barrido logarítmico 20 Hz → 20 kHz a −6 dBFS
//! - 22–26 s: 1 kHz a −60 dBFS (señal de baja amplitud)
//! - 26–30 s: 1 kHz a −0.5 dBFS (cerca del límite, sin saturar)

use std::f64::consts::PI;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FormatoPrueba {
    Pcm16,
    Pcm24,
    Float32,
}

impl FormatoPrueba {
    pub fn desde_entero(v: i32) -> Option<Self> {
        match v { 0 => Some(Self::Pcm16), 1 => Some(Self::Pcm24), 2 => Some(Self::Float32), _ => None }
    }
    pub fn nombre_archivo(self) -> &'static str {
        match self { Self::Pcm16 => "test_pcm16.wav", Self::Pcm24 => "test_pcm24.wav", Self::Float32 => "test_float32.wav" }
    }
    pub fn bits(self) -> u16 {
        match self { Self::Pcm16 => 16, Self::Pcm24 => 24, Self::Float32 => 32 }
    }
    /// Valor que se espera leer en Float32 para una muestra ideal `x`
    /// (es exactamente lo que se escribió en el archivo, ya cuantizado)
    pub fn esperado_f32(self, x: f64) -> f32 {
        match self {
            Self::Pcm16 => cuantizar(x, 32_768.0, -32_768, 32_767) as f32 / 32_768.0,
            Self::Pcm24 => cuantizar(x, 8_388_608.0, -8_388_608, 8_388_607) as f32 / 8_388_608.0,
            Self::Float32 => x as f32,
        }
    }
}

/// Qué señal lleva el archivo
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Senal {
    /// Primera batería (formatos): tonos + barrido, pico −6 dBFS
    Basica,
    /// Segunda batería (frecuencias): + baja amplitud y casi a escala completa
    Completa,
}

/// Un archivo de prueba: formato, frecuencia y señal
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ArchivoPrueba {
    pub formato: FormatoPrueba,
    pub frecuencia: u32,
    pub senal: Senal,
}

impl ArchivoPrueba {
    /// Códigos que usa Kotlin: 0–2 = primera batería, 10–13 = segunda batería
    pub fn desde_codigo(c: i32) -> Option<Self> {
        let basica = |formato| Self { formato, frecuencia: FRECUENCIA, senal: Senal::Basica };
        let completa = |frecuencia| Self { formato: FormatoPrueba::Pcm24, frecuencia, senal: Senal::Completa };
        Some(match c {
            0 => basica(FormatoPrueba::Pcm16),
            1 => basica(FormatoPrueba::Pcm24),
            2 => basica(FormatoPrueba::Float32),
            10 => completa(44_100),
            11 => completa(48_000),
            12 => completa(96_000),
            13 => completa(192_000),
            _ => return None,
        })
    }

    pub fn nombre(&self) -> String {
        match self.senal {
            Senal::Basica => self.formato.nombre_archivo().to_string(),
            Senal::Completa => format!("test_{}.wav", self.frecuencia),
        }
    }

    pub fn generar(&self) -> Vec<u8> {
        generar_wav_senal(self.formato, self.frecuencia, SEGUNDOS, self.senal)
    }

    /// Valor ideal de un canal en el frame `i`
    pub fn ideal(&self, i: u64, canal: u16) -> f64 {
        senal_canal_con(self.senal, i, canal, self.frecuencia)
    }
}

pub const FRECUENCIA: u32 = 44_100;
pub const SEGUNDOS: u32 = 30;
pub const CANALES: u16 = 2;
pub const RAZON_DERECHO: f64 = 0.7;

fn cuantizar(x: f64, escala: f64, min: i64, max: i64) -> i64 {
    ((x * escala).round() as i64).clamp(min, max)
}

fn rampa(t: f64, inicio: f64, fin: f64) -> f64 {
    let r = 0.010;
    let a = ((t - inicio) / r).clamp(0.0, 1.0);
    let b = ((fin - t) / r).clamp(0.0, 1.0);
    a.min(b)
}

/// Muestra ideal (f64) del canal izquierdo en el frame `i`
pub fn senal(i: u64, frecuencia: u32) -> f64 {
    let t = i as f64 / frecuencia as f64;
    let total = SEGUNDOS as f64;
    if t < 10.0 {
        let a = 10f64.powf(-18.0 / 20.0); // −18 dBFS por tono
        let s = (2.0 * PI * 100.0 * t).sin() + (2.0 * PI * 1_000.0 * t).sin() + (2.0 * PI * 10_000.0 * t).sin();
        a * s * rampa(t, 0.0, 10.0)
    } else {
        // Barrido logarítmico 20 Hz → 20 kHz en 20 s (fase integrada, continua)
        let (f0, f1, d) = (20.0f64, 20_000.0f64, total - 10.0);
        let tt = t - 10.0;
        let k = (f1 / f0).ln();
        let fase = 2.0 * PI * f0 * d / k * ((tt / d * k).exp() - 1.0);
        0.5 * fase.sin() * rampa(t, 10.0, total)
    }
}

/// Señal completa (segunda batería), canal izquierdo
pub fn senal_completa(i: u64, frecuencia: u32) -> f64 {
    let t = i as f64 / frecuencia as f64;
    let tono = |hz: f64| (2.0 * PI * hz * t).sin();
    if t < 8.0 {
        let a = 10f64.powf(-18.0 / 20.0);
        a * (tono(100.0) + tono(1_000.0) + tono(10_000.0)) * rampa(t, 0.0, 8.0)
    } else if t < 22.0 {
        let (f0, f1, d) = (20.0f64, 20_000.0f64, 14.0);
        let tt = t - 8.0;
        let k = (f1 / f0).ln();
        let fase = 2.0 * PI * f0 * d / k * ((tt / d * k).exp() - 1.0);
        0.5 * fase.sin() * rampa(t, 8.0, 22.0)
    } else if t < 26.0 {
        BAJA_AMPLITUD * tono(1_000.0) * rampa(t, 22.0, 26.0)
    } else {
        CASI_LIMITE * tono(1_000.0) * rampa(t, 26.0, SEGUNDOS as f64)
    }
}

/// −60 dBFS
pub const BAJA_AMPLITUD: f64 = 0.001;
/// −0.5 dBFS
pub const CASI_LIMITE: f64 = 0.944_060_876_3;

/// Valor ideal de un canal (0 = izquierdo, 1 = derecho) de la señal básica
pub fn senal_canal(i: u64, canal: u16, frecuencia: u32) -> f64 {
    senal_canal_con(Senal::Basica, i, canal, frecuencia)
}

pub fn senal_canal_con(senal_tipo: Senal, i: u64, canal: u16, frecuencia: u32) -> f64 {
    let x = match senal_tipo {
        Senal::Basica => senal(i, frecuencia),
        Senal::Completa => senal_completa(i, frecuencia),
    };
    if canal == 0 { x } else { x * RAZON_DERECHO }
}

/// Genera el WAV completo en memoria
pub fn generar_wav(formato: FormatoPrueba) -> Vec<u8> {
    generar_wav_con(formato, FRECUENCIA, SEGUNDOS)
}

pub fn generar_wav_con(formato: FormatoPrueba, frecuencia: u32, segundos: u32) -> Vec<u8> {
    generar_wav_senal(formato, frecuencia, segundos, Senal::Basica)
}

pub fn generar_wav_senal(formato: FormatoPrueba, frecuencia: u32, segundos: u32, senal_tipo: Senal) -> Vec<u8> {
    let frames = frecuencia as u64 * segundos as u64;
    let bytes_muestra = formato.bits() as u32 / 8;
    let bloque = bytes_muestra * CANALES as u32;
    let datos = frames as u32 * bloque;
    let flotante = formato == FormatoPrueba::Float32;
    // WAVE_FORMAT_EXTENSIBLE no hace falta: 1 = PCM entero, 3 = IEEE float.
    // Float necesita el bloque 'fact' según la especificación.
    let tam_fmt = if flotante { 18u32 } else { 16 };
    let extra_fact = if flotante { 12u32 } else { 0 };
    let mut v = Vec::with_capacity(44 + datos as usize + 16);
    v.extend_from_slice(b"RIFF");
    v.extend_from_slice(&(4 + 8 + tam_fmt + extra_fact + 8 + datos).to_le_bytes());
    v.extend_from_slice(b"WAVEfmt ");
    v.extend_from_slice(&tam_fmt.to_le_bytes());
    v.extend_from_slice(&(if flotante { 3u16 } else { 1 }).to_le_bytes());
    v.extend_from_slice(&CANALES.to_le_bytes());
    v.extend_from_slice(&frecuencia.to_le_bytes());
    v.extend_from_slice(&(frecuencia * bloque).to_le_bytes());
    v.extend_from_slice(&(bloque as u16).to_le_bytes());
    v.extend_from_slice(&formato.bits().to_le_bytes());
    if flotante {
        v.extend_from_slice(&0u16.to_le_bytes()); // cbSize
        v.extend_from_slice(b"fact");
        v.extend_from_slice(&4u32.to_le_bytes());
        v.extend_from_slice(&(frames as u32).to_le_bytes());
    }
    v.extend_from_slice(b"data");
    v.extend_from_slice(&datos.to_le_bytes());
    for i in 0..frames {
        for c in 0..CANALES {
            let x = senal_canal_con(senal_tipo, i, c, frecuencia);
            match formato {
                FormatoPrueba::Pcm16 => v.extend_from_slice(&(cuantizar(x, 32_768.0, -32_768, 32_767) as i16).to_le_bytes()),
                FormatoPrueba::Pcm24 => {
                    let q = cuantizar(x, 8_388_608.0, -8_388_608, 8_388_607) as i32;
                    v.extend_from_slice(&q.to_le_bytes()[..3]);
                }
                FormatoPrueba::Float32 => v.extend_from_slice(&(x as f32).to_le_bytes()),
            }
        }
    }
    v
}

#[cfg(test)]
mod pruebas {
    use super::*;
    use std::io::Cursor;
    use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
    use std::sync::Arc;
    use std::time::Instant;

    use crate::decodificador::{abrir, decodificar, Entrega, FinDecodificacion, LectorContado};
    use crate::diagnostico::metricas::Metricas;
    use crate::remuestreo::{crear, CalidadSoxr, FaseSoxr, Remuestreador};

    const FORMATOS: [FormatoPrueba; 3] = [FormatoPrueba::Pcm16, FormatoPrueba::Pcm24, FormatoPrueba::Float32];

    struct Resultado {
        info: crate::contratos::InfoOrigen,
        fin: FinDecodificacion,
        muestras: Vec<f64>,
        metricas: Arc<Metricas>,
        ms_decodificacion: f64,
    }

    fn decodificar_formato(f: FormatoPrueba) -> Resultado {
        let datos = generar_wav(f);
        let metricas = Arc::new(Metricas::nuevas());
        let n = datos.len() as u64;
        let fuente = LectorContado::nuevo(Cursor::new(datos), Some(n), metricas.clone());
        let mut ab = abrir(Box::new(fuente), "wav").expect("debe abrir el WAV");
        let info = ab.info.clone();
        let parar = AtomicBool::new(false);
        let buscar = std::sync::atomic::AtomicU64::new(u64::MAX);
        let mut muestras = Vec::with_capacity((FRECUENCIA * SEGUNDOS * 2) as usize);
        let t = Instant::now();
        let fin = decodificar(&mut ab, &metricas, &parar, &buscar, |e| {
            if let Entrega::Audio(m, canales) = e { assert_eq!(canales, 2); muestras.extend_from_slice(m); }
            true
        }, |_, _, _| {});
        Resultado { info, fin, muestras, metricas, ms_decodificacion: t.elapsed().as_secs_f64() * 1000.0 }
    }

    fn decodificar_archivo(a: ArchivoPrueba) -> Resultado {
        let datos = a.generar();
        let metricas = Arc::new(Metricas::nuevas());
        let n = datos.len() as u64;
        let fuente = LectorContado::nuevo(Cursor::new(datos), Some(n), metricas.clone());
        let mut ab = abrir(Box::new(fuente), "wav").expect("debe abrir el WAV");
        let info = ab.info.clone();
        let parar = AtomicBool::new(false);
        let buscar = std::sync::atomic::AtomicU64::new(u64::MAX);
        let mut muestras = Vec::with_capacity((a.frecuencia * SEGUNDOS * 2) as usize);
        let t = Instant::now();
        let fin = decodificar(&mut ab, &metricas, &parar, &buscar, |e| {
            if let Entrega::Audio(m, _) = e { muestras.extend_from_slice(m); }
            true
        }, |_, _, _| {});
        Resultado { info, fin, muestras, metricas, ms_decodificacion: t.elapsed().as_secs_f64() * 1000.0 }
    }

    const FRECUENCIAS: [u32; 4] = [44_100, 48_000, 96_000, 192_000];

    fn completa(f: u32) -> ArchivoPrueba {
        ArchivoPrueba { formato: FormatoPrueba::Pcm24, frecuencia: f, senal: Senal::Completa }
    }

    fn soxr_muy_alta() -> Remuestreador {
        Remuestreador::Soxr { calidad: CalidadSoxr::MuyAlta, fase: FaseSoxr::Lineal, empinado: false }
    }

    /// Convierte con la misma decisión que la sesión (mezclador a 48 kHz)
    fn remuestrear(muestras: &[f64], de: u32) -> (Option<Vec<f64>>, &'static str, f64, usize) {
        let (destino, estado) = crate::remuestreo::decidir(soxr_muy_alta(), de, Some(48_000));
        let Some(mut c) = crear(soxr_muy_alta(), de, destino).unwrap() else { return (None, estado, 0.0, 0) };
        let mut salida = Vec::new();
        let t = Instant::now();
        for trozo in muestras.chunks(4608 * 2) { c.procesar(trozo, &mut salida).unwrap(); }
        let antes = salida.len();
        c.vaciar(&mut salida).unwrap();
        let vaciado = (salida.len() - antes) / 2;
        (Some(salida), estado, t.elapsed().as_secs_f64() * 1000.0, vaciado)
    }

    #[test]
    fn senal_completa_sin_saturar_y_con_sus_partes() {
        for f in FRECUENCIAS {
            let mut pico = 0f64;
            for i in 0..(f as u64 * SEGUNDOS as u64) { pico = pico.max(senal_completa(i, f).abs()); }
            assert!(pico <= CASI_LIMITE + 1e-9 && pico > 0.94, "{f} Hz: pico {pico}");
        }
    }

    #[test]
    fn segunda_bateria_decodifica_exacto() {
        for f in FRECUENCIAS {
            let a = completa(f);
            let r = decodificar_archivo(a);
            assert_eq!(r.fin, FinDecodificacion::FinNormal, "{f}");
            assert_eq!(r.info.frecuencia, Some(f));
            assert_eq!(r.info.bits, Some(24));
            assert_eq!(r.info.formato_muestra.as_deref(), Some("ENTERO_24"));
            assert_eq!(r.info.duracion_ms, Some(30_000), "{f}");
            assert_eq!((r.muestras.len() / 2) as u64, f as u64 * 30, "{f}: frames");
            assert_eq!(r.metricas.paquetes_danados.load(Relaxed) + r.metricas.errores_decodificacion.load(Relaxed), 0);
            let mut distintas = 0;
            let (mut el, mut der, mut pico) = (0f64, 0f64, 0f64);
            for (k, s) in r.muestras.iter().enumerate() {
                let (i, c) = ((k / 2) as u64, (k % 2) as u16);
                // f64 representa exacto lo que entrega el archivo (16/24 bits o float32)
                if *s != a.formato.esperado_f32(a.ideal(i, c)) as f64 { distintas += 1; }
                if c == 0 { el += s.powi(2) } else { der += s.powi(2) }
                pico = pico.max(s.abs());
            }
            assert_eq!(distintas, 0, "{f}: muestras distintas a lo escrito");
            assert!(((der / el).sqrt() - RAZON_DERECHO).abs() < 1e-3, "{f}: canales");
            assert!(pico < 1.0 && pico > 0.94, "{f}: pico {pico}");
            // −60 dBFS: RMS del tono ≈ 0.001/√2 (24 bits lo representa con holgura)
            let (ini, fin) = ((23 * f) as usize, (25 * f) as usize);
            let rms = (r.muestras[ini * 2..fin * 2].iter().step_by(2).map(|x| x.powi(2)).sum::<f64>() / (fin - ini) as f64).sqrt();
            assert!((rms - BAJA_AMPLITUD / 2f64.sqrt()).abs() < 1e-6, "{f}: RMS baja amplitud {rms}");
        }
    }

    #[test]
    fn segunda_bateria_remuestrea_solo_cuando_hace_falta() {
        for f in FRECUENCIAS {
            let r = decodificar_archivo(completa(f));
            let (salida, estado, _, vaciado) = remuestrear(&r.muestras, f);
            if f == 48_000 {
                assert_eq!(estado, "NO_NECESARIO");
                assert!(salida.is_none(), "48 kHz: SoXr no debe activarse");
                continue;
            }
            assert_eq!(estado, "ACTIVO", "{f}");
            let salida = salida.unwrap();
            let frames = (salida.len() / 2) as i64;
            assert!((frames - 1_440_000).abs() <= 2, "{f}: {frames} frames");
            assert!(vaciado > 0, "{f}: el vaciado final debe entregar audio");
            // El tono de 1 kHz cerca del límite sigue a 1 kHz y con su nivel (26.5–29.5 s a 48 kHz)
            let tramo: Vec<f64> = salida[(26_500 * 48) * 2..(29_500 * 48) * 2].iter().step_by(2).copied().collect();
            let cruces = tramo.windows(2).filter(|w| (w[0] < 0.0) != (w[1] < 0.0)).count() as i64;
            assert!((cruces - 6_000).abs() <= 4, "{f}: {cruces} cruces por cero (se esperaban 6000)");
            let rms = (tramo.iter().map(|x| x.powi(2)).sum::<f64>() / tramo.len() as f64).sqrt();
            assert!((rms - CASI_LIMITE / 2f64.sqrt()).abs() < 0.005, "{f}: RMS {rms}");
            let pico = salida.iter().fold(0f64, |m, x| m.max(x.abs()));
            assert!(pico < 1.0, "{f}: el remuestreo saturó (pico {pico})");
        }
    }

    #[test]
    fn tabla_frecuencias() {
        let mut col = Vec::new();
        for f in FRECUENCIAS {
            let r = decodificar_archivo(completa(f));
            let (salida, estado, ms, vaciado) = remuestrear(&r.muestras, f);
            let frames_in = r.muestras.len() / 2;
            let frames_out = salida.as_ref().map_or(frames_in, |s| s.len() / 2);
            let desv = salida.as_ref().map(|_| frames_out as i64 - (frames_in as f64 * 48_000.0 / f as f64).round() as i64);
            col.push((r, estado, ms, frames_out, desv, vaciado));
        }
        let celda = |g: &dyn Fn(usize) -> String| (0..4).map(|k| g(k)).collect::<Vec<_>>().join(" | ");
        eprintln!("\n| Métrica | 44.1 kHz | 48 kHz | 96 kHz | 192 kHz |\n|---|---|---|---|---|");
        eprintln!("| Códec / bits | {} |", celda(&|k| format!("{} / {}", col[k].0.info.codec.clone().unwrap_or_default(), col[k].0.info.bits.unwrap_or(0))));
        eprintln!("| Frames decodificados | {} |", celda(&|k| (col[k].0.muestras.len() / 2).to_string()));
        eprintln!("| Decodificación (PC) | {} |", celda(&|k| format!("{:.1} ms", col[k].0.ms_decodificacion)));
        eprintln!("| Remuestreo | {} |", celda(&|k| col[k].1.to_string()));
        eprintln!("| Tiempo de remuestreo (PC) | {} |", celda(&|k| if col[k].2 > 0.0 { format!("{:.1} ms", col[k].2) } else { "—".into() }));
        eprintln!("| Factor de tiempo real (PC) | {} |", celda(&|k| if col[k].2 > 0.0 { format!("{:.0}×", 30_000.0 / col[k].2) } else { "—".into() }));
        eprintln!("| Frames de salida (48 kHz) | {} |", celda(&|k| col[k].3.to_string()));
        eprintln!("| Desviación | {} |", celda(&|k| col[k].4.map(|d| format!("{d} frames")).unwrap_or_else(|| "—".into())));
        eprintln!("| Vaciado final | {} |", celda(&|k| if col[k].2 > 0.0 { format!("{} frames", col[k].5) } else { "—".into() }));
    }

    #[test]
    fn el_generador_no_satura() {
        let mut pico = 0f64;
        for i in 0..(FRECUENCIA as u64 * SEGUNDOS as u64) {
            pico = pico.max(senal(i, FRECUENCIA).abs());
        }
        assert!(pico <= 0.5 + 1e-9, "pico {pico}");
        assert!(pico > 0.45, "la señal debe tener nivel útil (pico {pico})");
    }

    #[test]
    fn detecta_los_tres_formatos() {
        for f in FORMATOS {
            let r = decodificar_formato(f);
            let i = &r.info;
            assert_eq!(r.fin, FinDecodificacion::FinNormal, "{f:?}");
            assert_eq!(i.contenedor.as_deref(), Some("WAV"));
            let (codec, formato) = match f {
                FormatoPrueba::Pcm16 => ("pcm_s16le", "ENTERO_16"),
                FormatoPrueba::Pcm24 => ("pcm_s24le", "ENTERO_24"),
                FormatoPrueba::Float32 => ("pcm_f32le", "FLOTANTE_32"),
            };
            assert_eq!(i.codec.as_deref(), Some(codec), "{f:?}");
            assert_eq!(i.formato_muestra.as_deref(), Some(formato), "{f:?}");
            assert_eq!(i.bits, Some(f.bits() as u32), "{f:?}");
            assert_eq!(i.frecuencia, Some(FRECUENCIA));
            assert_eq!(i.canales, Some(2));
            assert_eq!(i.duracion_frames, Some(FRECUENCIA as u64 * SEGUNDOS as u64));
            assert_eq!(i.duracion_ms, Some(SEGUNDOS as u64 * 1000));
            assert_eq!(r.metricas.paquetes_danados.load(Relaxed), 0);
            assert_eq!(r.metricas.errores_decodificacion.load(Relaxed), 0);
            assert_eq!(r.muestras.len() as u64, FRECUENCIA as u64 * SEGUNDOS as u64 * 2, "{f:?}: frames");
        }
    }

    #[test]
    fn conversion_a_float32_es_exacta() {
        // Lo decodificado es EXACTAMENTE lo que se escribió (÷32768 o ÷8388608 son
        // potencias de 2: no pierden nada en Float32). Float32 se copia bit a bit.
        for f in FORMATOS {
            let r = decodificar_formato(f);
            let mut distintas = 0usize;
            for (k, s) in r.muestras.iter().enumerate() {
                let (i, c) = ((k / 2) as u64, (k % 2) as u16);
                if *s != f.esperado_f32(senal_canal(i, c, FRECUENCIA)) as f64 { distintas += 1; }
            }
            assert_eq!(distintas, 0, "{f:?}: {distintas} muestras distintas a lo escrito");
        }
    }

    #[test]
    fn el_error_frente_a_la_senal_ideal_es_solo_la_cuantizacion_original() {
        for f in FORMATOS {
            let r = decodificar_formato(f);
            let mut max = 0f64;
            for (k, s) in r.muestras.iter().enumerate() {
                let ideal = senal_canal((k / 2) as u64, (k % 2) as u16, FRECUENCIA);
                max = max.max((*s - ideal).abs());
            }
            let limite = match f {
                FormatoPrueba::Pcm16 => 0.5 / 32_768.0,
                FormatoPrueba::Pcm24 => 0.5 / 8_388_608.0,
                FormatoPrueba::Float32 => 0.5f64 * f32::EPSILON as f64, // |x| ≤ 0.5
            };
            assert!(max <= limite * 1.000_001, "{f:?}: error máx {max:e} > {limite:e}");
        }
    }

    #[test]
    fn conserva_canales_y_no_satura() {
        for f in FORMATOS {
            let r = decodificar_formato(f);
            let (mut el, mut der) = (0f64, 0f64);
            let mut pico = 0f64;
            for par in r.muestras.chunks_exact(2) {
                el += par[0].powi(2);
                der += par[1].powi(2);
                pico = pico.max(par[0].abs()).max(par[1].abs());
            }
            let razon = (der / el).sqrt();
            assert!((razon - RAZON_DERECHO).abs() < 1e-3, "{f:?}: derecho/izquierdo = {razon}");
            assert!(pico <= 0.5001 && pico < 1.0, "{f:?}: pico {pico}");
        }
    }

    #[test]
    fn remuestreo_soxr_cuadra_en_los_tres() {
        for f in FORMATOS {
            let r = decodificar_formato(f);
            let mut c = crear(Remuestreador::Soxr { calidad: CalidadSoxr::MuyAlta, fase: FaseSoxr::Lineal, empinado: false }, FRECUENCIA, 48_000)
                .unwrap().unwrap();
            let mut salida = Vec::new();
            for trozo in r.muestras.chunks(4608 * 2) { c.procesar(trozo, &mut salida).unwrap(); }
            let antes = salida.len();
            c.vaciar(&mut salida).unwrap();
            assert!(salida.len() > antes, "{f:?}: el vaciado final debe entregar el resto del filtro");
            let frames = (salida.len() / 2) as i64;
            assert!((frames - 48_000 * SEGUNDOS as i64).abs() <= 2, "{f:?}: {frames} frames");
        }
    }

    /// Imprime la tabla comparativa (correr con --nocapture). Los tiempos son de la
    /// máquina donde corre la prueba, NO del teléfono.
    #[test]
    fn tabla_comparativa() {
        let mut filas: Vec<[String; 4]> = vec![];
        let mut col = Vec::new();
        for f in FORMATOS {
            let r = decodificar_formato(f);
            let mut c = crear(Remuestreador::Soxr { calidad: CalidadSoxr::MuyAlta, fase: FaseSoxr::Lineal, empinado: false }, FRECUENCIA, 48_000).unwrap().unwrap();
            let mut salida = Vec::new();
            let t = Instant::now();
            for trozo in r.muestras.chunks(4608 * 2) { c.procesar(trozo, &mut salida).unwrap(); }
            c.vaciar(&mut salida).unwrap();
            let ms_rem = t.elapsed().as_secs_f64() * 1000.0;
            let frames_out = salida.len() / 2;
            let esperados = (r.muestras.len() / 2) as f64 * 48_000.0 / FRECUENCIA as f64;
            col.push((r, ms_rem, frames_out, frames_out as i64 - esperados.round() as i64, c.motor()));
        }
        let celda = |g: &dyn Fn(usize) -> String| [g(0), g(1), g(2)];
        let mut fila = |n: &str, v: [String; 3]| filas.push([n.to_string(), v[0].clone(), v[1].clone(), v[2].clone()]);
        fila("Códec detectado", celda(&|k| col[k].0.info.codec.clone().unwrap_or_default()));
        fila("Formato de muestra", celda(&|k| col[k].0.info.formato_muestra.clone().unwrap_or_default()));
        fila("Bits originales", celda(&|k| format!("{:?}", col[k].0.info.bits.unwrap_or(0))));
        fila("PCM interno", celda(&|_| "FLOTANTE_64 estéreo".into()));
        fila("Frames decodificados", celda(&|k| (col[k].0.muestras.len() / 2).to_string()));
        fila("Tiempo de decodificación (PC)", celda(&|k| format!("{:.1} ms", col[k].0.ms_decodificacion)));
        fila("Remuestreo", celda(&|k| col[k].4.clone()));
        fila("Tiempo de remuestreo (PC)", celda(&|k| format!("{:.1} ms", col[k].1)));
        fila("Factor de tiempo real remuestreo (PC)", celda(&|k| format!("{:.0}×", SEGUNDOS as f64 * 1000.0 / col[k].1)));
        fila("Frames de salida (48 kHz)", celda(&|k| col[k].2.to_string()));
        fila("Desviación frente a lo ideal", celda(&|k| format!("{} frames", col[k].3)));
        fila("Paquetes dañados / errores", celda(&|k| format!("{} / {}", col[k].0.metricas.paquetes_danados.load(Relaxed), col[k].0.metricas.errores_decodificacion.load(Relaxed))));
        eprintln!("\n| Métrica | PCM16 | PCM24 | Float32 |\n|---|---|---|---|");
        for f in filas { eprintln!("| {} | {} | {} | {} |", f[0], f[1], f[2], f[3]); }
    }
}
