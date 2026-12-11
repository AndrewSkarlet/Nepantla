//! Pruebas de formatos (bloque 5a): cada archivo de motor/pruebas/formatos se abre y se
//! decodifica con la misma ruta que usa la sesión. Los formatos sin pérdida deben dar
//! exactamente las muestras de su WAV de referencia; los que tienen pérdida, la duración,
//! la frecuencia y el nivel esperados.

use std::sync::atomic::{AtomicBool, AtomicU64};

use crate::decodificador::{self, Abierto, Entrega, LectorContado, SIN_BUSQUEDA};
use crate::diagnostico::metricas::Metricas;

pub(crate) fn ruta(nombre: &str) -> std::path::PathBuf {
    std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/formatos").join(nombre)
}

pub(crate) fn lector(bytes: Vec<u8>) -> Box<dyn symphonia::core::io::MediaSource> {
    let tam = bytes.len() as u64;
    Box::new(LectorContado::nuevo(std::io::Cursor::new(bytes), Some(tam), std::sync::Arc::new(Metricas::nuevas())))
}

pub(crate) fn abrir(nombre: &str) -> Abierto {
    let extension = nombre.rsplit('.').next().unwrap_or("").to_string();
    let bytes = std::fs::read(ruta(nombre)).unwrap_or_else(|e| panic!("falta {nombre}: {e}"));
    decodificador::abrir(lector(bytes), &extension)
        .unwrap_or_else(|e| panic!("{nombre} no abrió: {} {}", e.codigo, e.mensaje))
}

/// Muestras f64 entrelazadas tal como las entrega el decodificador, y sus canales
pub(crate) fn decodificar(a: &mut Abierto) -> (Vec<f64>, usize) {
    let (m, parar, buscar) = (Metricas::nuevas(), AtomicBool::new(false), AtomicU64::new(SIN_BUSQUEDA));
    let mut salida = Vec::new();
    let mut canales = 0;
    let fin = decodificador::decodificar(a, &m, &parar, &buscar, |e| {
        if let Entrega::Audio(x, c) = e {
            canales = c;
            salida.extend_from_slice(x);
        }
        true
    }, |_, _, _| {});
    assert_eq!(fin, decodificador::FinDecodificacion::FinNormal);
    (salida, canales)
}

pub(crate) fn todo(nombre: &str) -> (Vec<f64>, usize, Abierto) {
    let mut a = abrir(nombre);
    let (m, c) = decodificar(&mut a);
    (m, c, a)
}

/// RMS del seno de las fuentes (amplitud 1/16)
const RMS_FUENTE: f64 = 0.0625 / std::f64::consts::SQRT_2;

fn igual_a_referencia(nombre: &str, referencia: &str) {
    let (x, cx, a) = todo(nombre);
    let (r, cr, b) = todo(referencia);
    assert_eq!(cx, cr, "{nombre}: canales");
    assert_eq!(a.info.frecuencia, b.info.frecuencia, "{nombre}: frecuencia");
    assert_eq!(x.len(), r.len(), "{nombre}: largo ({} frente a {})", x.len(), r.len());
    let distinta = x.iter().zip(&r).position(|(p, q)| p != q);
    assert!(distinta.is_none(), "{nombre}: muestra {} distinta ({} ≠ {})", distinta.unwrap(), x[distinta.unwrap()], r[distinta.unwrap()]);
}

/// Frecuencia dominante de un canal (cruces por cero) y su RMS
fn tono(m: &[f64], canales: usize, canal: usize, frecuencia: u32) -> (f64, f64) {
    let v: Vec<f64> = m.chunks_exact(canales).map(|f| f[canal]).collect();
    // Sin el primer y último 10 %: arranque del códec y relleno
    let v = &v[v.len() / 10..v.len() * 9 / 10];
    let cruces = v.windows(2).filter(|w| (w[0] < 0.0) != (w[1] < 0.0)).count();
    let hz = cruces as f64 / 2.0 / (v.len() as f64 / frecuencia as f64);
    let rms = (v.iter().map(|x| x * x).sum::<f64>() / v.len() as f64).sqrt();
    (hz, rms)
}

#[test]
fn alac_16_y_24_bits_son_exactos() {
    igual_a_referencia("alac16.m4a", "fuente16.wav");
    igual_a_referencia("alac24.m4a", "fuente24.wav");
}

#[test]
fn aiff_16_y_24_bits_son_exactos() {
    igual_a_referencia("aiff16.aiff", "fuente16.wav");
    igual_a_referencia("aiff24.aiff", "fuente24.wav");
}

#[test]
fn vorbis_suena_como_la_fuente() {
    let (m, c, a) = todo("vorbis.ogg");
    assert_eq!(c, 2);
    assert_eq!(a.info.frecuencia, Some(44_100));
    let frames = m.len() / 2;
    assert!((frames as i64 - 44_100).abs() < 1_100, "duración {frames} frames");
    let (hz_i, rms_i) = tono(&m, 2, 0, 44_100);
    let (hz_d, _) = tono(&m, 2, 1, 44_100);
    assert!((hz_i - 440.0).abs() < 5.0, "izquierda {hz_i:.1} Hz");
    assert!((hz_d - 660.0).abs() < 5.0, "derecha {hz_d:.1} Hz");
    // El seno de ffmpeg sale a 1/8 de escala; con volume=0.5, amplitud 1/16: RMS (1/16)/√2
    assert!((rms_i - RMS_FUENTE).abs() < 0.004, "rms {rms_i:.4}");
}

#[test]
fn opus_se_decodifica_con_libopus() {
    let (m, c, a) = todo("opus.opus");
    assert_eq!(c, 2);
    assert_eq!(a.info.frecuencia, Some(48_000));
    assert!(a.info.decodificador.contains("libopus"), "{}", a.info.decodificador);
    let frames = m.len() / 2;
    // El pre-skip se recorta: 1 s a 48 kHz (con tolerancia de un paquete)
    assert!((frames as i64 - 48_000).abs() <= 960, "duración {frames} frames");
    let (hz_i, rms_i) = tono(&m, 2, 0, 48_000);
    let (hz_d, _) = tono(&m, 2, 1, 48_000);
    assert!((hz_i - 440.0).abs() < 5.0, "izquierda {hz_i:.1} Hz");
    assert!((hz_d - 660.0).abs() < 5.0, "derecha {hz_d:.1} Hz");
    assert!((rms_i - RMS_FUENTE).abs() < 0.004, "rms {rms_i:.4}");
}

#[test]
fn el_opus_de_las_pruebas_anteriores_tambien_suena() {
    let opus = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/tono.opus");
    let bytes = std::fs::read(opus).unwrap();
    let mut a = decodificador::abrir(lector(bytes), "opus").unwrap();
    let (m, _) = decodificar(&mut a);
    assert!(m.iter().any(|x| x.abs() > 0.01), "no es silencio");
}

#[test]
fn ape_16_y_24_bits_son_exactos() {
    igual_a_referencia("ape16.ape", "ape16_ref.wav");
    igual_a_referencia("ape24.ape", "ape24_ref.wav");
    let a = abrir("ape16.ape");
    assert!(a.info.decodificador.starts_with("ape-decoder"), "{}", a.info.decodificador);
    assert_eq!(a.info.codec.as_deref(), Some("Monkey's Audio"));
}

#[test]
fn wavpack_16_y_24_bits_son_exactos() {
    igual_a_referencia("wavpack16.wv", "fuente16.wav");
    igual_a_referencia("wavpack24.wv", "fuente24.wav");
    let a = abrir("wavpack16.wv");
    assert!(a.info.decodificador.starts_with("libwavpack 5."), "{}", a.info.decodificador);
    assert_eq!(a.info.bits, Some(16));
    assert_eq!(a.info.duracion_frames, Some(44_100));
}

/// Busca a 500 ms y compara con la referencia desde ese punto
fn busqueda_exacta(nombre: &str, referencia: &str) {
    let (r, c, b) = todo(referencia);
    let frecuencia = b.info.frecuencia.unwrap() as usize;
    let mut a = abrir(nombre);
    let (m, parar, buscar) = (Metricas::nuevas(), AtomicBool::new(false), AtomicU64::new(500));
    let mut salida = Vec::new();
    let mut ms_busqueda = None;
    decodificador::decodificar(&mut a, &m, &parar, &buscar, |e| {
        match e {
            Entrega::Audio(x, _) => salida.extend_from_slice(x),
            Entrega::Busqueda { ms } => { ms_busqueda = Some(ms); salida.clear(); }
        }
        true
    }, |_, _, _| {});
    assert_eq!(ms_busqueda, Some(500), "{nombre}");
    let desde = frecuencia / 2 * c;
    assert_eq!(salida.len(), r.len() - desde, "{nombre}: largo tras buscar");
    assert!(salida == r[desde..], "{nombre}: muestras tras buscar");
}

#[test]
fn ape_y_wavpack_buscan_exacto() {
    busqueda_exacta("ape16.ape", "ape16_ref.wav");
    busqueda_exacta("wavpack16.wv", "fuente16.wav");
    busqueda_exacta("wavpack24.wv", "fuente24.wav");
}
