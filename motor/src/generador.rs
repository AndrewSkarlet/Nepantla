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

/// Valor ideal de un canal (0 = izquierdo, 1 = derecho)
pub fn senal_canal(i: u64, canal: u16, frecuencia: u32) -> f64 {
    let x = senal(i, frecuencia);
    if canal == 0 { x } else { x * RAZON_DERECHO }
}

/// Genera el WAV completo en memoria
pub fn generar_wav(formato: FormatoPrueba) -> Vec<u8> {
    generar_wav_con(formato, FRECUENCIA, SEGUNDOS)
}

pub fn generar_wav_con(formato: FormatoPrueba, frecuencia: u32, segundos: u32) -> Vec<u8> {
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
            let x = senal_canal(i, c, frecuencia);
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

    use crate::decodificador::{abrir, decodificar, FinDecodificacion, LectorContado};
    use crate::diagnostico::metricas::Metricas;
    use crate::remuestreo::{crear, CalidadSoxr, FaseSoxr, Remuestreador};

    const FORMATOS: [FormatoPrueba; 3] = [FormatoPrueba::Pcm16, FormatoPrueba::Pcm24, FormatoPrueba::Float32];

    struct Resultado {
        info: crate::contratos::InfoOrigen,
        fin: FinDecodificacion,
        muestras: Vec<f32>,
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
        let mut muestras = Vec::with_capacity((FRECUENCIA * SEGUNDOS * 2) as usize);
        let t = Instant::now();
        let fin = decodificar(&mut ab, &metricas, &parar, |m, canales| { assert_eq!(canales, 2); muestras.extend_from_slice(m); true }, |_, _, _| {});
        Resultado { info, fin, muestras, metricas, ms_decodificacion: t.elapsed().as_secs_f64() * 1000.0 }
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
                if s.to_bits() != f.esperado_f32(senal_canal(i, c, FRECUENCIA)).to_bits() { distintas += 1; }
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
                max = max.max((*s as f64 - ideal).abs());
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
            let mut pico = 0f32;
            for par in r.muestras.chunks_exact(2) {
                el += (par[0] as f64).powi(2);
                der += (par[1] as f64).powi(2);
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
        fila("PCM interno", celda(&|_| "FLOTANTE_32 estéreo".into()));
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
