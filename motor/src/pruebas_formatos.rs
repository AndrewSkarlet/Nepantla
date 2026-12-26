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
pub(crate) fn tono(m: &[f64], canales: usize, canal: usize, frecuencia: u32) -> (f64, f64) {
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

/// Los seis canales llevan el mismo ruido: si se separan mal, dejan de parecerse (con la Symphonia 0.6.1, el último daba 0.02)
#[test]
fn vorbis_5_1_con_canales_juntos() {
    let (m, c, _) = todo("cinco1_acoplado.ogg");
    assert_eq!((c, m.len()), (6, 6 * 44_100));
    let suma = |a: usize, b: usize| m.chunks_exact(6).map(|f| f[a] * f[b]).sum::<f64>();
    let parecido = |canal: usize| suma(0, canal) / (suma(0, 0) * suma(canal, canal)).sqrt();
    // Lo mismo que da FFmpeg. El cuarto es el LFE, que solo lleva graves
    for (canal, minimo) in [(1, 0.994), (2, 0.996), (4, 0.996), (5, 0.68)] {
        assert!(parecido(canal) > minimo, "canal {canal}: {:.3}", parecido(canal));
    }
}

/// La Symphonia 0.6.1 descartaba las tramas en las que cada canal lleva un tipo de bloque
#[test]
fn mp3_con_bloques_distintos_en_cada_canal() {
    let c = correr(&mut abrir("bloques_distintos.mp3"), SIN_BUSQUEDA);
    assert_eq!((c.frames(), c.danados), (44_100, 0), "{:?}", c.avisos);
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
            Entrega::Busqueda { ms, .. } => { ms_busqueda = Some(ms); salida.clear(); }
            Entrega::Convertido(_) => {}
        }
        true
    }, |_, _, _| {});
    assert_eq!(ms_busqueda, Some(500), "{nombre}");
    let desde = frecuencia / 2 * c;
    assert_eq!(salida.len(), r.len() - desde, "{nombre}: largo tras buscar");
    assert!(salida == r[desde..], "{nombre}: muestras tras buscar");
}

/// Busca `ms` y devuelve lo que sale después (y el ms que informó la búsqueda)
fn tras_buscar(nombre: &str, ms: u64) -> (Vec<f64>, Option<u64>) {
    let mut a = abrir(nombre);
    let (m, parar, buscar) = (Metricas::nuevas(), AtomicBool::new(false), AtomicU64::new(ms));
    let mut salida = Vec::new();
    let mut ms_busqueda = None;
    decodificador::decodificar(&mut a, &m, &parar, &buscar, |e| {
        match e {
            Entrega::Audio(x, _) => salida.extend_from_slice(x),
            Entrega::Busqueda { ms, .. } => { ms_busqueda = Some(ms); salida.clear(); }
            Entrega::Convertido(_) => {}
        }
        true
    }, |_, _, _| {});
    (salida, ms_busqueda)
}

/// Matroska guarda los tiempos en su base (aquí 1/1000 s), no en frames, y Symphonia caía en el
/// paquete que EMPIEZA después del destino (56 ms tarde con FLAC, 22 ms con PCM). Buscar 1000 ms
/// tiene que dar lo mismo, bit a bit, que decodificar todo y quitar el primer segundo, cuando los
/// paquetes empiezan en milisegundos enteros: FLAC a 48 kHz (paquetes de 96 ms) y PCM a 44.1 kHz
/// en paquetes de 10 ms
#[test]
fn matroska_busca_exacto() {
    for nombre in ["flac48.mka", "pcm44.mka"] {
        let (todo, c, a) = todo(nombre);
        let f = a.info.frecuencia.unwrap() as usize;
        let (salida, ms) = tras_buscar(nombre, 1000);
        assert_eq!(ms, Some(1000), "{nombre}");
        let desde = f * c;
        // Lo que falta o sobra al final dice cuánto se corrió el inicio (el tono se repite cada
        // 250 ms: comparar el principio confundiría un corrimiento con otro)
        let tarde_ms = ((todo.len() - desde) as f64 - salida.len() as f64) / c as f64 * 1000.0 / f as f64;
        assert_eq!(salida.len(), todo.len() - desde, "{nombre}: empieza {tarde_ms:+.1} ms tarde");
        assert!(salida[..] == todo[desde..], "{nombre}: tras buscar 1000 ms, lo mismo que sin buscar");
    }
}

/// Con los paquetes de 1024 frames que pone ffmpeg (23.22 ms), Matroska guarda su inicio
/// redondeado al milisegundo: no se puede saber el frame exacto. La búsqueda queda dentro de
/// esa resolución (±0.5 ms) y lo que sale es el audio de ahí, sin saltos (antes: 22 ms tarde)
#[test]
fn matroska_busca_dentro_de_la_resolucion_del_contenedor() {
    let nombre = "pcm44_paquetes1024.mka";
    let (todo, c, a) = todo(nombre);
    let f = a.info.frecuencia.unwrap() as usize;
    let (salida, ms) = tras_buscar(nombre, 1000);
    assert_eq!(ms, Some(1000));
    let desde = f * c;
    let corrido = (todo.len() - desde) as isize / c as isize - (salida.len() / c) as isize;
    assert!(corrido.unsigned_abs() <= f / 2000, "{nombre}: corrido {corrido} frames ({:+.2} ms)", corrido as f64 * 1000.0 / f as f64);
    let inicio = (desde as isize + corrido * c as isize) as usize;
    assert!(salida[..] == todo[inicio..], "{nombre}: lo que sale es el audio desde ahí");
}

#[test]
fn ape_y_wavpack_buscan_exacto() {
    busqueda_exacta("ape16.ape", "ape16_ref.wav");
    busqueda_exacta("wavpack16.wv", "fuente16.wav");
    busqueda_exacta("wavpack24.wv", "fuente24.wav");
}

// ---------- DSD (bloque 5a, paso 3) ----------

pub(crate) fn abrir_bytes(bytes: Vec<u8>, extension: &str) -> Abierto {
    decodificador::abrir(lector(bytes), extension).unwrap_or_else(|e| panic!("{extension}: {} {}", e.codigo, e.mensaje))
}

/// Amplitud del tono `hz` y nivel del resto (dB bajo el tono), en la mitad central
fn analizar_tono(v: &[f64], frecuencia: u32, hz: f64) -> (f64, f64) {
    let v = &v[v.len() / 4..v.len() * 3 / 4];
    let w = 2.0 * std::f64::consts::PI * hz / frecuencia as f64;
    let n = v.len() as f64;
    let (s, c) = v.iter().enumerate().fold((0.0, 0.0), |(s, c), (i, x)| (s + x * (w * i as f64).sin(), c + x * (w * i as f64).cos()));
    let (a, b) = (2.0 * s / n, 2.0 * c / n);
    let amplitud = (a * a + b * b).sqrt();
    let resto: f64 = v.iter().enumerate().map(|(i, x)| { let r = x - a * (w * i as f64).sin() - b * (w * i as f64).cos(); r * r }).sum::<f64>() / n;
    (amplitud, 10.0 * (resto / (amplitud * amplitud / 2.0)).log10())
}

#[test]
fn dsf_y_dff_a_pcm_352_8_khz() {
    let f = 2_822_400;
    let bits = crate::dsd::pruebas::senal(f, 0.5, [1_000.0, 2_000.0], 0.5);
    let (dsf, dff) = (crate::dsd::pruebas::dsf(f, &bits), crate::dsd::pruebas::dff(f, &bits));
    let mut a = abrir_bytes(dsf, "dsf");
    assert_eq!(a.info.frecuencia, Some(352_800));
    assert_eq!(a.info.duracion_frames, Some(176_400));
    assert_eq!(a.info.bits, Some(1));
    assert!(a.info.formato_muestra.as_deref().unwrap().starts_with("DSD64"));
    let (x, c) = decodificar(&mut a);
    assert_eq!(c, 2);
    assert_eq!(x.len(), 176_400 * 2, "un frame PCM por cada 8 bits DSD");
    let izq: Vec<f64> = x.chunks_exact(2).map(|f| f[0]).collect();
    let der: Vec<f64> = x.chunks_exact(2).map(|f| f[1]).collect();
    let (amp_i, resto_i) = analizar_tono(&izq, 352_800, 1_000.0);
    let (amp_d, _) = analizar_tono(&der, 352_800, 2_000.0);
    // Ganancia 1: la amplitud del modulador (0.5) sale igual
    assert!((20.0 * (amp_i / 0.5).log10()).abs() < 0.05, "izquierda {amp_i:.4}");
    assert!((20.0 * (amp_d / 0.5).log10()).abs() < 0.05, "derecha {amp_d:.4}");
    // Lo que queda hasta ~65 kHz: sobre todo ruido ultrasónico, que el modulador de prueba (5.º orden)
    // empuja arriba de 20 kHz (≈ −47 dB)
    assert!(resto_i < -45.0, "resto {resto_i:.1} dB");
    // En la banda de audio (SoXR a 44.1 kHz corta en 20 kHz): el conversor no agrega nada audible
    let r = crate::remuestreo::Remuestreador::Soxr {
        calidad: crate::remuestreo::CalidadSoxr::MuyAlta, fase: crate::remuestreo::FaseSoxr::Lineal, empinado: false };
    let mut conv = crate::remuestreo::crear(r, 352_800, 44_100).unwrap().unwrap();
    let estereo: Vec<f64> = izq.iter().flat_map(|v| [*v, *v]).collect();
    let mut a44 = Vec::new();
    conv.procesar(&estereo, &mut a44).unwrap();
    conv.vaciar(&mut a44).unwrap();
    let banda: Vec<f64> = a44.chunks_exact(2).map(|f| f[0]).collect();
    let (_, resto_banda) = analizar_tono(&banda, 44_100, 1_000.0);
    // (sale ≈ −101 dB con el modulador de prueba de 5.º orden; el umbral queda holgado)
    assert!(resto_banda < -65.0, "ruido y distorsión en 20 kHz: {resto_banda:.1} dB");
    // DFF con los mismos bits (MSB primero, entrelazado por byte): exactamente lo mismo
    let mut b = abrir_bytes(dff, "dff");
    let (y, _) = decodificar(&mut b);
    assert_eq!(x.len(), y.len());
    let distinta = x.iter().zip(&y).position(|(p, q)| p != q);
    assert!(distinta.is_none(), "DSF y DFF deben dar el mismo PCM: muestra {:?} ({:?} ≠ {:?})",
        distinta, distinta.map(|i| x[i]), distinta.map(|i| y[i]));
}

#[test]
fn dsd_busca_exacto() {
    let f = 2_822_400;
    let bits = crate::dsd::pruebas::senal(f, 1.0, [1_000.0, 3_000.0], 0.4);
    for (bytes, ext) in [(crate::dsd::pruebas::dsf(f, &bits), "dsf"), (crate::dsd::pruebas::dff(f, &bits), "dff")] {
        let (todo, _) = decodificar(&mut abrir_bytes(bytes.clone(), ext));
        let mut a = abrir_bytes(bytes, ext);
        let (m, parar, buscar) = (Metricas::nuevas(), AtomicBool::new(false), AtomicU64::new(500));
        let mut salida = Vec::new();
        decodificador::decodificar(&mut a, &m, &parar, &buscar, |e| {
            match e {
                Entrega::Audio(x, _) => salida.extend_from_slice(x),
                Entrega::Busqueda { .. } => salida.clear(),
                Entrega::Convertido(_) => {}
            }
            true
        }, |_, _, _| {});
        let desde = 176_400 * 2;
        assert_eq!(salida.len(), todo.len() - desde, "{ext}");
        assert!(salida == todo[desde..], "{ext}: tras buscar, lo mismo que sin buscar");
    }
}

#[test]
fn dsd128_y_familia_de_48_khz() {
    for (f, salida) in [(5_644_800u32, 352_800u32), (3_072_000, 384_000)] {
        let bits = crate::dsd::pruebas::senal(f, 0.25, [1_000.0, 1_000.0], 0.5);
        let mut a = abrir_bytes(crate::dsd::pruebas::dsf(f, &bits), "dsf");
        assert_eq!(a.info.frecuencia, Some(salida));
        let (x, _) = decodificar(&mut a);
        assert_eq!(x.len() as u64, (f as u64 / 4) / (f / salida) as u64 * 2);
        let izq: Vec<f64> = x.chunks_exact(2).map(|f| f[0]).collect();
        let (amp, resto) = analizar_tono(&izq, salida, 1_000.0);
        assert!((20.0 * (amp / 0.5).log10()).abs() < 0.05, "{f}: {amp:.4}");
        // El ruido ultrasónico del modulador de prueba (5.º orden) pasa hasta 100 kHz
        assert!(resto < -45.0, "{f}: resto {resto:.1} dB");
    }
}

// ---------- DSD cortado (0.18.0, punto 4) ----------

/// Decodifica todo y devuelve los frames y cómo terminó
fn frames_y_fin(bytes: Vec<u8>, ext: &str) -> (u64, decodificador::FinDecodificacion) {
    let mut a = abrir_bytes(bytes, ext);
    let (m, parar, buscar) = (Metricas::nuevas(), AtomicBool::new(false), AtomicU64::new(SIN_BUSQUEDA));
    let mut frames = 0u64;
    let fin = decodificador::decodificar(&mut a, &m, &parar, &buscar, |e| {
        if let Entrega::Audio(x, c) = e {
            frames += (x.len() / c) as u64;
        }
        true
    }, |_, _, _| {});
    (frames, fin)
}

#[test]
fn dsd_cortado_a_la_mitad_entrega_la_mitad_y_avisa() {
    let f = 2_822_400;
    let bits = crate::dsd::pruebas::senal(f, 1.0, [1_000.0, 1_000.0], 0.4);
    for (bytes, ext) in [(crate::dsd::pruebas::dsf(f, &bits), "dsf"), (crate::dsd::pruebas::dff(f, &bits), "dff")] {
        let total = 352_800u64;
        // Completo: todo y sin aviso
        let (frames, fin) = frames_y_fin(bytes.clone(), ext);
        assert_eq!(frames, total, "{ext}");
        assert_eq!(fin, decodificador::FinDecodificacion::FinNormal, "{ext}: un archivo completo no avisa");
        // Cortado a la mitad: cerca de la mitad (DSF: lo que cae en el último grupo de bloques)
        let mitad = bytes[..bytes.len() / 2].to_vec();
        let (frames, fin) = frames_y_fin(mitad, ext);
        let proporcion = frames as f64 / total as f64;
        assert!((0.48..0.51).contains(&proporcion), "{ext}: {frames} de {total} frames ({proporcion:.4})");
        assert_eq!(fin, decodificador::FinDecodificacion::ArchivoIncompleto { esperados: total, obtenidos: frames }, "{ext}");
        // Un corte pequeño (bajo el 0.5 % que tolera el aviso genérico) también avisa: faltan 100
        // frames. En DSF el último bloque de cada canal trae 544 bytes de datos y el resto es
        // relleno hasta 4096: cortar solo relleno no es un archivo incompleto
        let quitar = if ext == "dsf" { 4096 - 544 + 100 } else { 200 };
        let (frames, fin) = frames_y_fin(bytes[..bytes.len() - quitar].to_vec(), ext);
        assert_eq!(frames, total - 100, "{ext}");
        assert_eq!(fin, decodificador::FinDecodificacion::ArchivoIncompleto { esperados: total, obtenidos: frames }, "{ext}");
        // Quitar solo el relleno del DSF no es un archivo incompleto
        if ext == "dsf" {
            let (frames, fin) = frames_y_fin(bytes[..bytes.len() - (4096 - 544)].to_vec(), ext);
            assert_eq!((frames, fin), (total, decodificador::FinDecodificacion::FinNormal));
        }
    }
}

/// Buscar más allá de donde acaban los datos de un DSD cortado: el informe dice hasta dónde hay
/// audio (5 s), no la posición pedida (8 s). También con el DSD ligero
#[test]
fn dsd_cortado_buscar_mas_alla_dice_donde_acaban_los_datos() {
    let f = 2_822_400usize;
    let bits = vec![(0..f * 10).map(|i| 0x69u8 >> (7 - i % 8) & 1 == 1).collect::<Vec<bool>>(); 2];
    for (bytes, ext, cabecera, grupo) in [(crate::dsd::pruebas::dsf(f as u32, &bits), "dsf", 92, 4096), (crate::dsd::pruebas::dff(f as u32, &bits), "dff", 0, 1)] {
        // DSF: hasta el último grupo de bloques completo antes de 5 s; DFF: 5 s (menos lo que ocupa la cabecera)
        let por_canal = f * 5 / 8 / grupo * grupo;
        let cortado = bytes[..cabecera + por_canal * 2].to_vec();
        for (ligero, por_segundo) in [(false, 352_800u64), (true, 176_400)] {
            let o = crate::dsd::OpcionesDsd { ligero, ..Default::default() };
            // Dentro de lo que hay, justo después y mucho después
            for ms in [2_000, 5_001, 8_000] {
                let mut a = decodificador::abrir_con(lector(cortado.clone()), ext, o).unwrap();
                let c = correr(&mut a, ms);
                let decodificador::FinDecodificacion::ArchivoIncompleto { esperados, obtenidos } = c.fin else { panic!("{ext} a {ms}: {:?}", c.fin) };
                assert_eq!(esperados, por_segundo * 10, "{ext}");
                let segundos = obtenidos as f64 / por_segundo as f64;
                assert!((4.98..=5.0).contains(&segundos), "{ext} ligero={ligero} a {ms} ms: el informe dice {segundos} s");
                assert_eq!(c.frames() as u64, obtenidos.saturating_sub(por_segundo * ms / 1000), "{ext} a {ms}");
            }
        }
    }
}

/// El corte usa el silencio del formato: lo que se entrega antes del corte es idéntico a lo que
/// se entrega del archivo completo (salvo la cola de los filtros, que se vacía con silencio)
#[test]
fn dsd_cortado_entrega_lo_mismo_hasta_el_corte() {
    let f = 2_822_400;
    let bits = crate::dsd::pruebas::senal(f, 0.5, [1_000.0, 2_000.0], 0.4);
    for (bytes, ext) in [(crate::dsd::pruebas::dsf(f, &bits), "dsf"), (crate::dsd::pruebas::dff(f, &bits), "dff")] {
        let (todo, c) = decodificar(&mut abrir_bytes(bytes.clone(), ext));
        let mut a = abrir_bytes(bytes[..bytes.len() * 2 / 3].to_vec(), ext);
        let (m, parar, buscar) = (Metricas::nuevas(), AtomicBool::new(false), AtomicU64::new(SIN_BUSQUEDA));
        let mut cortado = Vec::new();
        decodificador::decodificar(&mut a, &m, &parar, &buscar, |e| {
            if let Entrega::Audio(x, _) = e { cortado.extend_from_slice(x); }
            true
        }, |_, _, _| {});
        // Lejos del corte (más que el retardo de los filtros) es lo mismo bit a bit
        let seguro = cortado.len() - 2_000 * c;
        assert!(cortado[..seguro] == todo[..seguro], "{ext}");
    }
}

// ---------- ReplayGain de los formatos nuevos (bloque 5a, paso 5) ----------

fn abrir_rg(nombre: &str) -> Abierto {
    let bytes = std::fs::read(std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/replaygain").join(nombre)).unwrap();
    abrir_bytes(bytes, nombre.rsplit('.').next().unwrap())
}

#[test]
fn rg_de_ape_y_wavpack_en_apev2() {
    for n in ["rg.ape", "rg.wv"] {
        let e = abrir_rg(n).replaygain;
        assert_eq!(e.pista_db, Some(-6.2), "{n}");
        assert_eq!(e.pista_pico, Some(0.501187), "{n}");
        assert_eq!(e.album_db, Some(-7.5), "{n}");
        assert_eq!(e.album_pico, Some(0.891251), "{n}");
        assert_eq!(e.fuente.as_deref(), Some("APEv2 (Monkey's Audio / WavPack)"), "{n}");
    }
    // Sin etiquetas: nada
    assert_eq!(abrir("wavpack16.wv").replaygain.pista_db, None);
}

/// ID3v2.4 con TXXX de ReplayGain (como lo escriben foobar2000 o mutagen)
fn id3_replaygain() -> Vec<u8> {
    let sincro = |n: usize| [((n >> 21) & 0x7f) as u8, ((n >> 14) & 0x7f) as u8, ((n >> 7) & 0x7f) as u8, (n & 0x7f) as u8];
    let mut marcos = Vec::new();
    for (k, v) in [("REPLAYGAIN_TRACK_GAIN", "-4.00 dB"), ("REPLAYGAIN_TRACK_PEAK", "0.80"), ("REPLAYGAIN_ALBUM_GAIN", "-5.00 dB")] {
        let mut cuerpo = vec![3u8];
        cuerpo.extend_from_slice(k.as_bytes());
        cuerpo.push(0);
        cuerpo.extend_from_slice(v.as_bytes());
        marcos.extend_from_slice(b"TXXX");
        marcos.extend_from_slice(&sincro(cuerpo.len()));
        marcos.extend_from_slice(&[0, 0]);
        marcos.extend_from_slice(&cuerpo);
    }
    let mut v = b"ID3\x04\x00\x00".to_vec();
    v.extend_from_slice(&sincro(marcos.len()));
    v.extend_from_slice(&marcos);
    v
}

#[test]
fn rg_de_dsf_y_dff_en_id3() {
    let f = 2_822_400;
    let bits = crate::dsd::pruebas::senal(f, 0.05, [1_000.0, 1_000.0], 0.4);
    let id3 = id3_replaygain();
    // DSF: el ID3v2 va al final y la cabecera apunta a él
    let mut dsf = crate::dsd::pruebas::dsf(f, &bits);
    let pos = dsf.len() as u64;
    dsf[20..28].copy_from_slice(&pos.to_le_bytes());
    dsf.extend_from_slice(&id3);
    let total = dsf.len() as u64;
    dsf[12..20].copy_from_slice(&total.to_le_bytes());
    // DFF: un bloque «ID3 » al final del FRM8
    let mut dff = crate::dsd::pruebas::dff(f, &bits);
    dff.extend_from_slice(b"ID3 ");
    dff.extend_from_slice(&(id3.len() as u64).to_be_bytes());
    dff.extend_from_slice(&id3);
    if id3.len() % 2 == 1 { dff.push(0); }
    let frm = (dff.len() - 12) as u64;
    dff[4..12].copy_from_slice(&frm.to_be_bytes());
    for (bytes, ext, fuente) in [(dsf, "dsf", "DSF ID3v2 (TXXX)"), (dff, "dff", "DFF ID3 (TXXX)")] {
        let mut a = abrir_bytes(bytes, ext);
        let e = a.replaygain.clone();
        assert_eq!(e.pista_db, Some(-4.0), "{ext}");
        assert_eq!(e.pista_pico, Some(0.8), "{ext}");
        assert_eq!(e.album_db, Some(-5.0), "{ext}");
        assert_eq!(e.fuente.as_deref(), Some(fuente));
        // Las etiquetas al final no estorban la decodificación
        let (x, _) = decodificar(&mut a);
        assert_eq!(x.len(), 17_640 * 2, "{ext}");
    }
}

// ---------- Metadatos para la biblioteca propia (bloque 5b) ----------

fn metadatos_de(nombre: &str) -> crate::metadatos::Metadatos {
    let bytes = std::fs::read(std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/metadatos").join(nombre)).unwrap();
    crate::metadatos::leer(lector(bytes), nombre.rsplit('.').next().unwrap())
}

/// 0.27.0: RELEASETYPE y MEDIA con las claves de cada formato (FLAC, ID3v2, MP4, APEv2). En el M4A, el
/// átomo «stik» (tipo de medio de iTunes) no se toma por MEDIA
#[test]
fn tipo_de_lanzamiento_y_medio() {
    for (n, tipo, medio) in [("lanzamiento.flac", "album; live", "CD"), ("lanzamiento.mp3", "ep", "Digital Media"),
        ("lanzamiento.m4a", "single", "Vinyl"), ("lanzamiento.wv", "album; compilation", "SACD")] {
        let m = metadatos_de(n);
        assert_eq!(m.tipo_lanzamiento.as_deref(), Some(tipo), "{n}");
        assert_eq!(m.medio.as_deref(), Some(medio), "{n}");
        assert_eq!((m.titulo.as_deref(), m.disco), (Some("Uno"), Some(2)), "{n}");
    }
    // Sin esas etiquetas no se inventa nada
    let m = metadatos_de("meta.flac");
    assert_eq!((m.tipo_lanzamiento, m.medio), (None, None));
}

/// Lo mismo en el ID3 que Core lee por su cuenta (DSF, DFF y WAV)
#[test]
fn tipo_de_lanzamiento_en_el_id3_de_dsd() {
    let mut marcos = Vec::new();
    for (id, texto) in [(b"TXXX", &b"\x03MusicBrainz Album Type\0album\0live\0ALBUM"[..]), (b"TMED", &b"\x03SACD"[..])] {
        marcos.extend_from_slice(id);
        marcos.extend_from_slice(&[0, 0, 0, texto.len() as u8, 0, 0]);
        marcos.extend_from_slice(texto);
    }
    let mut tag = b"ID3\x04\0\0\0\0\0".to_vec();
    tag.push(marcos.len() as u8);
    tag.extend(marcos);
    let m = crate::metadatos::de_id3(&tag, "DSF ID3v2");
    assert_eq!((m.tipo_lanzamiento.as_deref(), m.medio.as_deref()), (Some("album; live"), Some("SACD")));
}

fn portada_de_prueba() -> Vec<u8> {
    std::fs::read(std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/metadatos/portada.jpg")).unwrap()
}

fn comprobar_etiquetas(m: &crate::metadatos::Metadatos, n: &str) {
    assert_eq!(m.titulo.as_deref(), Some("Tímida, santa y peligrosa"), "{n}");
    assert_eq!(m.artista.as_deref(), Some("Artista Ñ"), "{n}");
    assert_eq!(m.album.as_deref(), Some("Álbum de prueba"), "{n}");
    assert_eq!(m.artista_album.as_deref(), Some("Varios"), "{n}");
    assert_eq!(m.pista, Some(3), "{n}");
    assert_eq!(m.disco, Some(2), "{n}");
    assert_eq!(m.anio.as_deref(), Some("2024"), "{n}");
    assert_eq!(m.genero.as_deref(), Some("Bolero"), "{n}");
}

#[test]
fn metadatos_y_portada_de_flac_wavpack_y_ape() {
    let jpg = portada_de_prueba();
    for (n, fuente) in [("meta.flac", "Symphonia (FLAC)"), ("meta.wv", "APEv2"), ("meta.ape", "APEv2")] {
        let m = metadatos_de(n);
        comprobar_etiquetas(&m, n);
        assert_eq!(m.fuente.as_deref(), Some(fuente), "{n}");
        assert!(m.portada, "{n}");
        assert_eq!(m.imagen.as_deref(), Some(&jpg[..]), "{n}: la portada sale tal cual");
        assert_eq!(m.duracion_ms, Some(1_000), "{n}");
        assert_eq!(m.frecuencia, Some(44_100), "{n}");
        assert_eq!(m.canales, Some(2), "{n}");
    }
    // El JSON para la app no lleva los bytes de la imagen
    let json = serde_json::to_value(metadatos_de("meta.wv")).unwrap();
    assert_eq!(json["portada"], true);
    assert!(json.get("imagen").is_none());
}

/// ID3v2.3 con marcos de texto (UTF-16 con BOM, como Mp3tag) y APIC de portada frontal
/// 0.28.0: BPM y tonalidad con las claves de cada formato, y en el ID3 que Core lee por su cuenta
#[test]
fn bpm_y_tonalidad_de_las_etiquetas() {
    for (n, bpm, tono) in [("musica.flac", 127.98, "8A"), ("musica.mp3", 174.0, "F#m"), ("musica.m4a", 98.0, "Bb"), ("musica.wv", 88.5, "1m")] {
        let m = metadatos_de(n);
        assert_eq!((m.bpm, m.tonalidad.as_deref()), (Some(bpm), Some(tono)), "{n}");
    }
    let m = metadatos_de("meta.flac");
    assert_eq!((m.bpm, m.tonalidad), (None, None));
    let id3 = |marcos: &[(&[u8; 4], &[u8])]| {
        let mut cuerpo = Vec::new();
        for (id, texto) in marcos {
            cuerpo.extend_from_slice(*id);
            cuerpo.extend_from_slice(&[0, 0, 0, texto.len() as u8, 0, 0]);
            cuerpo.extend_from_slice(texto);
        }
        let mut tag = b"ID3\x04\0\0\0\0\0".to_vec();
        tag.push(cuerpo.len() as u8);
        tag.extend(cuerpo);
        crate::metadatos::de_id3(&tag, "DSF ID3v2")
    };
    let m = id3(&[(b"TBPM", b"\x03124,5"), (b"TXXX", b"\x03INITIAL KEY\0Dm")]);
    assert_eq!((m.bpm, m.tonalidad.as_deref()), (Some(124.5), Some("Dm")));
    // 0 es «sin BPM», y un número absurdo tampoco lo es
    assert_eq!(id3(&[(b"TBPM", b"\x030")]).bpm, None);
    assert_eq!(id3(&[(b"TBPM", b"\x0312800")]).bpm, None);
}

fn id3_completo(jpg: &[u8]) -> Vec<u8> {
    let mut marcos = Vec::new();
    let mut marco = |id: &[u8; 4], cuerpo: Vec<u8>| {
        marcos.extend_from_slice(id);
        marcos.extend_from_slice(&(cuerpo.len() as u32).to_be_bytes());
        marcos.extend_from_slice(&[0, 0]);
        marcos.extend_from_slice(&cuerpo);
    };
    let texto = |s: &str| -> Vec<u8> { [1u8, 0xff, 0xfe].into_iter().chain(s.encode_utf16().flat_map(|u| u.to_le_bytes())).collect() };
    marco(b"TIT2", texto("Tímida, santa y peligrosa"));
    marco(b"TPE1", texto("Artista Ñ"));
    marco(b"TALB", texto("Álbum de prueba"));
    marco(b"TPE2", texto("Varios"));
    marco(b"TRCK", texto("3/12"));
    marco(b"TPOS", texto("2/2"));
    marco(b"TYER", texto("2024"));
    marco(b"TCON", texto("Bolero"));
    let mut apic = vec![0u8];
    apic.extend_from_slice(b"image/jpeg\0");
    apic.push(3);
    apic.extend_from_slice(b"Portada\0");
    apic.extend_from_slice(jpg);
    marco(b"APIC", apic);
    let n = marcos.len();
    let mut v = b"ID3\x03\x00\x00".to_vec();
    v.extend_from_slice(&[((n >> 21) & 0x7f) as u8, ((n >> 14) & 0x7f) as u8, ((n >> 7) & 0x7f) as u8, (n & 0x7f) as u8]);
    v.extend_from_slice(&marcos);
    v
}

/// Bloque 7, punto 8: portada de Opus y Vorbis en METADATA_BLOCK_PICTURE (bloque FLAC en
/// base64 dentro de los comentarios Vorbis, como la escriben Mp3tag y mutagen)
#[test]
fn metadatos_y_portada_de_opus_y_vorbis() {
    let jpg = portada_de_prueba();
    for n in ["meta.opus", "meta.ogg"] {
        let m = metadatos_de(n);
        comprobar_etiquetas(&m, n);
        assert!(m.portada, "{n}");
        assert_eq!(m.imagen.as_deref(), Some(&jpg[..]), "{n}: la portada sale tal cual");
    }
}

/// Un DSF y un DFF de 0,1 s con la etiqueta `id3` donde la pone cada formato
fn dsf_y_dff_con_id3(id3: &[u8]) -> (Vec<u8>, Vec<u8>) {
    let f = 2_822_400;
    let bits = crate::dsd::pruebas::senal(f, 0.1, [1_000.0, 1_000.0], 0.4);
    let mut dsf = crate::dsd::pruebas::dsf(f, &bits);
    let pos = dsf.len() as u64;
    dsf[20..28].copy_from_slice(&pos.to_le_bytes());
    dsf.extend_from_slice(id3);
    let mut dff = crate::dsd::pruebas::dff(f, &bits);
    dff.extend_from_slice(b"ID3 ");
    dff.extend_from_slice(&(id3.len() as u64).to_be_bytes());
    dff.extend_from_slice(id3);
    if id3.len() % 2 == 1 { dff.push(0); }
    let frm = (dff.len() - 12) as u64;
    dff[4..12].copy_from_slice(&frm.to_be_bytes());
    (dsf, dff)
}

/// Un WAV con la etiqueta `id3` en un bloque «id3 » al final
fn wav_con_id3(wav: &[u8], id3: &[u8]) -> Vec<u8> {
    let mut v = wav.to_vec();
    v.extend_from_slice(b"id3 ");
    v.extend_from_slice(&(id3.len() as u32).to_le_bytes());
    v.extend_from_slice(id3);
    if id3.len() % 2 == 1 { v.push(0); }
    let riff = (v.len() - 8) as u32;
    v[4..8].copy_from_slice(&riff.to_le_bytes());
    v
}

/// Un MP3 VBR sin cabecera Xing (Symphonia solo estima su duración) con `id3` delante en lugar de
/// la suya, y su audio repetido `veces` veces
fn mp3_vbr_sin_xing_con_id3(id3: &[u8], veces: usize) -> Vec<u8> {
    let original = bytes_de("vbr_sin_xing_fuerte.mp3");
    let saltar = if &original[..3] == b"ID3" {
        10 + (((original[6] as usize & 0x7f) << 21) | ((original[7] as usize & 0x7f) << 14) | ((original[8] as usize & 0x7f) << 7) | (original[9] as usize & 0x7f))
    } else { 0 };
    let mut v = id3.to_vec();
    for _ in 0..veces {
        v.extend_from_slice(&original[saltar..]);
    }
    v
}

/// La portada sola (la que pide la biblioteca) es la misma que da leer() completo, en todos los
/// archivos de prueba (con y sin portada) y en MP3, WAV, DSF y DFF con portada en su ID3
#[test]
fn portada_sola_igual_que_la_de_leer() {
    let jpg = portada_de_prueba();
    let mut casos: Vec<(String, String, Vec<u8>)> = Vec::new();
    for carpeta in ["pruebas/formatos", "pruebas/metadatos"] {
        let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join(carpeta);
        let mut nombres: Vec<_> = std::fs::read_dir(&dir).unwrap().map(|e| e.unwrap().path()).collect();
        nombres.sort();
        for p in nombres {
            let ext = p.extension().and_then(|e| e.to_str()).unwrap_or("").to_string();
            if ext == "md" || ext == "jpg" {
                continue;
            }
            casos.push((p.file_name().unwrap().to_string_lossy().into_owned(), ext, std::fs::read(&p).unwrap()));
        }
    }
    let id3 = id3_completo(&jpg);
    let (dsf, dff) = dsf_y_dff_con_id3(&id3);
    casos.push(("dsf con ID3".into(), "dsf".into(), dsf));
    casos.push(("dff con ID3".into(), "dff".into(), dff));
    casos.push(("wav con id3".into(), "wav".into(), wav_con_id3(&bytes_de("fuente16.wav"), &id3)));
    casos.push(("mp3 VBR sin Xing con APIC".into(), "mp3".into(), mp3_vbr_sin_xing_con_id3(&id3, 3)));
    // Con otra ID3 delante, y cortados: la portada va al principio
    let delante = [&b"ID3\x04\0\0\0\0\0\x0a"[..], &[0; 10]].concat();
    for (nombre, carpeta) in [("portada.m4a", "metadatos"), ("meta.ogg", "metadatos"), ("meta.opus", "metadatos"), ("meta.flac", "metadatos")] {
        let ext = nombre.rsplit('.').next().unwrap();
        let bytes = std::fs::read(format!("{}/pruebas/{carpeta}/{nombre}", env!("CARGO_MANIFEST_DIR"))).unwrap();
        casos.push((format!("{nombre} con ID3 delante"), ext.into(), [&delante[..], &bytes].concat()));
        for parte in [9, 7, 5] {
            casos.push((format!("{nombre} cortado a {parte}/10"), ext.into(), bytes[..bytes.len() * parte / 10].to_vec()));
        }
    }
    let mut con_portada = Vec::new();
    for (nombre, ext, bytes) in casos {
        let antes = crate::metadatos::leer(lector(bytes.clone()), &ext).imagen;
        let ahora = crate::metadatos::portada(lector(bytes), &ext);
        assert_eq!(antes, ahora, "{nombre}: la portada sola tiene que ser la misma");
        if ahora.is_some() {
            con_portada.push(nombre);
        }
    }
    // Con portada: FLAC, WavPack, APE, Ogg, Opus, M4A y los armados aquí
    for n in ["meta.flac", "meta.wv", "meta.ape", "meta.ogg", "meta.opus", "portada.m4a", "dsf con ID3", "dff con ID3", "wav con id3", "mp3 VBR sin Xing con APIC",
        "portada.m4a con ID3 delante", "meta.opus con ID3 delante", "meta.flac cortado a 5/10"] {
        assert!(con_portada.iter().any(|c| c == n), "{n} debería tener portada: {con_portada:?}");
    }
}

/// Medición manual: cuánto tarda la portada de un MP3 VBR sin Xing de unos 23 min con leer() completo
/// (contaba todos los frames) y con portada(). `cargo test --release medir_portada -- --ignored --nocapture`
#[test]
#[ignore]
fn medir_portada_mp3_vbr_sin_xing() {
    let jpg = portada_de_prueba();
    let mp3 = mp3_vbr_sin_xing_con_id3(&id3_completo(&jpg), 200);
    let vueltas = 5;
    let medir = |f: &dyn Fn() -> Option<Vec<u8>>| {
        let t = std::time::Instant::now();
        for _ in 0..vueltas {
            assert_eq!(f().as_deref(), Some(&jpg[..]));
        }
        t.elapsed().as_secs_f64() * 1000.0 / vueltas as f64
    };
    let antes = medir(&|| crate::metadatos::leer(lector(mp3.clone()), "mp3").imagen);
    let ahora = medir(&|| crate::metadatos::portada(lector(mp3.clone()), "mp3"));
    let ms = crate::metadatos::leer(lector(mp3.clone()), "mp3").duracion_ms.unwrap_or(0);
    println!("MP3 VBR sin Xing, {:.1} MB, {:.1} min: leer() {antes:.2} ms, portada() {ahora:.2} ms ({:.0}× más rápido)",
        mp3.len() as f64 / 1e6, ms as f64 / 60_000.0, antes / ahora);
}

#[test]
fn metadatos_y_portada_de_dsf_y_dff() {
    let jpg = portada_de_prueba();
    let (dsf, dff) = dsf_y_dff_con_id3(&id3_completo(&jpg));
    for (bytes, ext) in [(dsf, "dsf"), (dff, "dff")] {
        let m = crate::metadatos::leer(lector(bytes), ext);
        comprobar_etiquetas(&m, ext);
        assert_eq!(m.imagen.as_deref(), Some(&jpg[..]), "{ext}");
        assert_eq!(m.duracion_ms, Some(100), "{ext}");
        assert_eq!(m.frecuencia, Some(352_800), "{ext}: la del PCM que sale de Core");
        assert_eq!(m.codec.as_deref(), Some("DSD"));
    }
}

#[test]
fn sin_etiquetas_no_falla() {
    let m = crate::metadatos::leer(lector(std::fs::read(ruta("fuente16.wav")).unwrap()), "wav");
    assert_eq!(m.titulo, None);
    assert!(!m.portada);
    assert_eq!(m.duracion_ms, Some(1_000));
    let m = crate::metadatos::leer(lector(b"no es audio".to_vec()), "flac");
    assert_eq!(m, crate::metadatos::Metadatos::default());
}

#[test]
fn ape_extra_high_e_insane_son_exactos() {
    igual_a_referencia("ape_extra.ape", "ape_extra_ref.wav");
    igual_a_referencia("ape_insane.ape", "ape_insane_ref.wav");
}

/// Bloque 6, punto 1: un paquete de 1 200 000 frames (como APE Insane) llega en trozos
/// de hasta 4 096 frames, y el primero llega antes de que el paquete siguiente se decodifique
#[test]
fn los_paquetes_enormes_llegan_en_trozos_acotados() {
    let mut a = abrir_bytes(crate::propios::pruebas::archivo_lento(48_000, 1_200_000, 2, 100), "prueba");
    let (m, parar, buscar) = (Metricas::nuevas(), AtomicBool::new(false), AtomicU64::new(SIN_BUSQUEDA));
    let (mut mayor, mut total, mut trozos) = (0usize, 0usize, 0usize);
    decodificador::decodificar(&mut a, &m, &parar, &buscar, |e| {
        if let Entrega::Audio(x, c) = e {
            mayor = mayor.max(x.len() / c);
            total += x.len() / c;
            trozos += 1;
        }
        true
    }, |_, _, _| {});
    assert!(mayor <= decodificador::FRAMES_POR_TROZO, "trozo de {mayor} frames");
    assert_eq!(total, 2_400_000);
    assert!(trozos >= 2_400_000 / decodificador::FRAMES_POR_TROZO);
}

// ---------- Formatos que Core aún no lee (0.13.0, retiro de ExoPlayer) ----------

fn error_al_abrir(nombre: &str) -> crate::contratos::ErrorMotor {
    let extension = nombre.rsplit('.').next().unwrap_or("").to_string();
    let bytes = std::fs::read(ruta(nombre)).unwrap();
    match decodificador::abrir(lector(bytes), &extension) {
        Ok(_) => panic!("{nombre} no debió abrir"),
        Err(e) => e,
    }
}

/// HE-AAC implícito (el encabezado dice AAC-LC a 22.05 kHz y el SBR viaja en los datos: ffprobe lo
/// ve como HE-AAC a 44.1 kHz). Antes sonaba solo el núcleo AAC-LC, a la mitad del ancho de banda.
/// Ahora se rechaza al abrir, sin entregar una sola muestra
#[test]
fn he_aac_implicito_se_rechaza_al_abrir() {
    let e = error_al_abrir("he_aac_implicito.aac");
    assert_eq!(e.codigo, "CODEC_NO_SOPORTADO");
    assert!(e.mensaje.starts_with("Formato aún no compatible: HE-AAC"), "{}", e.mensaje);
}

/// El AAC-LC de siempre se sigue leyendo completo (MP4 y ADTS), también a 22.05 kHz: la revisión
/// de SBR vuelve al inicio y no se pierde nada
#[test]
fn aac_lc_se_sigue_leyendo_completo() {
    for nombre in ["aac_lc.m4a", "aac_lc.aac", "aac_lc_22050.aac"] {
        let (x, c, a) = todo(nombre);
        assert_eq!(c, 2, "{nombre}");
        let f = a.info.frecuencia.unwrap();
        // ~1 s de audio (el AAC agrega el retardo del codificador en ADTS)
        let segundos = x.len() as f64 / 2.0 / f as f64;
        assert!((0.95..1.2).contains(&segundos), "{nombre}: {segundos} s");
        let (hz, rms) = tono(&x, 2, 0, f);
        assert!((hz - 440.0).abs() < 5.0, "{nombre}: tono de {hz} Hz");
        assert!(rms > 0.01, "{nombre}: suena ({rms})");
    }
}

#[test]
fn nombre_del_aac_segun_su_configuracion() {
    // AudioSpecificConfig: los 5 primeros bits son el tipo de objeto
    assert_eq!(decodificador::nombre_aac(Some(&[5 << 3, 0])), "HE-AAC (SBR)");
    assert_eq!(decodificador::nombre_aac(Some(&[29 << 3, 0])), "HE-AACv2 (PS)");
    assert!(decodificador::nombre_aac(None).starts_with("variante de AAC"));
}

/// Un DFF cortado que llevaba un ID3 después del audio (como lo dejan los etiquetadores): FRM8
/// cuenta un bloque que ya no está. Suena la mitad que hay y avisa; antes daba ARCHIVO_CORRUPTO
#[test]
fn dff_cortado_con_etiquetas_al_final_entrega_lo_que_hay_y_avisa() {
    let f = 2_822_400;
    let mut dff = crate::dsd::pruebas::dff(f, &crate::dsd::pruebas::senal(f, 0.5, [1_000.0, 2_000.0], 0.4));
    dff.extend(crate::dsd::pruebas_hostiles::bloque_dff(b"ID3 ", 64, &[0; 64]));
    let tam = (dff.len() - 12) as u64;
    dff[4..12].copy_from_slice(&tam.to_be_bytes());
    assert_eq!(frames_y_fin(dff.clone(), "dff"), (176_400, decodificador::FinDecodificacion::FinNormal), "completo");
    // En el audio, justo al final del audio y a la mitad de la cabecera del ID3
    let (frames, fin) = frames_y_fin(dff[..dff.len() / 2].to_vec(), "dff");
    assert!((87_000..88_300).contains(&frames), "a la mitad: {frames} frames");
    assert_eq!(fin, decodificador::FinDecodificacion::ArchivoIncompleto { esperados: 176_400, obtenidos: frames });
    for quitar in [76, 70] {
        assert_eq!(frames_y_fin(dff[..dff.len() - quitar].to_vec(), "dff"), (176_400, decodificador::FinDecodificacion::FinNormal),
            "sin el ID3 el audio está completo");
    }
    // Sin nada de audio sigue siendo un archivo dañado
    assert_eq!(decodificador::abrir(lector(dff[..60].to_vec()), "dff").err().map(|e| e.codigo), Some("ARCHIVO_CORRUPTO"));
}

// ---------- Retardo de la cadena DSD (0.18.0, punto 5) ----------

/// Retardo que queda en la salida (frames, + = sale tarde) de un tono de 1 kHz por la cadena
/// real (decodificador completo): fase ajustada sobre 200 periodos exactos del centro
fn retardo_residual(f: u32, salida: u32, bits: &[Vec<bool>; 2]) -> f64 {
    let mut a = abrir_bytes(crate::dsd::pruebas::dsf(f, bits), "dsf");
    let (x, c) = decodificar(&mut a);
    let y: Vec<f64> = x.chunks_exact(c).map(|fr| fr[0]).collect();
    let w = 2.0 * std::f64::consts::PI * 1_000.0 / salida as f64;
    let largo = (salida / 1_000 * 200) as usize;
    let desde = (y.len() - largo) / 2;
    let (mut s, mut co) = (0.0, 0.0);
    for (j, v) in y.iter().enumerate().skip(desde).take(largo) {
        s += v * (w * j as f64).sin();
        co += v * (w * j as f64).cos();
    }
    // y ≈ A·sin(w·j − w·d)
    (-co).atan2(s) / w
}

#[test]
fn dsd_sale_con_menos_de_media_muestra_de_retardo() {
    for f in [2_822_400u32, 5_644_800, 11_289_600, 22_579_200] {
        let p = crate::dsd::plan(f).unwrap();
        let bits = crate::dsd::pruebas::senal(f, 0.3, [1_000.0, 1_000.0], 0.5);
        let residual = retardo_residual(f, p.salida, &bits);
        assert!(residual.abs() < 0.5, "{}: residual {residual:+.4} frames", crate::dsd::nombre_dsd(f));
        // La fórmula describe la cadena real: el residual es lo que quita el redondeo
        let redondeo = p.retardo_exacto() - p.retardo() as f64;
        assert!((residual - redondeo).abs() < 0.01, "{}: medido {residual:+.4}, fórmula {redondeo:+.4}", crate::dsd::nombre_dsd(f));
    }
}

/// Buscar da lo mismo, bit a bit, que reproducir desde el principio (DSD64 y DSD256, DSF y DFF)
#[test]
fn dsd_buscar_igual_que_desde_el_principio_en_dsd64_y_dsd256() {
    for f in [2_822_400u32, 11_289_600] {
        let bits = crate::dsd::pruebas::senal(f, 0.6, [1_000.0, 3_000.0], 0.4);
        for (bytes, ext) in [(crate::dsd::pruebas::dsf(f, &bits), "dsf"), (crate::dsd::pruebas::dff(f, &bits), "dff")] {
            let (todo, c) = decodificar(&mut abrir_bytes(bytes.clone(), ext));
            for ms in [250u64, 333] {
                let mut a = abrir_bytes(bytes.clone(), ext);
                let (m, parar, buscar) = (Metricas::nuevas(), AtomicBool::new(false), AtomicU64::new(ms));
                let mut salida = Vec::new();
                decodificador::decodificar(&mut a, &m, &parar, &buscar, |e| {
                    match e {
                        Entrega::Audio(x, _) => salida.extend_from_slice(x),
                        Entrega::Busqueda { .. } => salida.clear(),
                        Entrega::Convertido(_) => {}
                    }
                    true
                }, |_, _, _| {});
                let desde = (352_800 * ms / 1000) as usize * c;
                assert_eq!(salida.len(), todo.len() - desde, "{} {ext} {ms} ms", crate::dsd::nombre_dsd(f));
                assert!(salida == todo[desde..], "{} {ext} {ms} ms: tras buscar, lo mismo que sin buscar", crate::dsd::nombre_dsd(f));
            }
        }
    }
}

// ---------- Calidad con el modulador de pruebas de 5.º orden (0.18.0, punto 6) ----------

/// Amplitud del componente `hz` en `y` (a `salida` Hz), sobre `largo` muestras desde `desde`
fn componente(y: &[f64], salida: f64, hz: f64, desde: usize, largo: usize) -> f64 {
    let w = 2.0 * std::f64::consts::PI * hz / salida;
    let (mut s, mut c) = (0.0, 0.0);
    for (j, v) in y.iter().enumerate().skip(desde).take(largo) {
        s += v * (w * j as f64).sin();
        c += v * (w * j as f64).cos();
    }
    2.0 * (s * s + c * c).sqrt() / largo as f64
}

/// Canal izquierdo de un DSD decodificado
fn izquierdo(bytes: Vec<u8>, ext: &str) -> Vec<f64> {
    let (x, c) = decodificar(&mut abrir_bytes(bytes, ext));
    x.chunks_exact(c).map(|fr| fr[0]).collect()
}

/// 1 kHz a 0 dB SACD (amplitud 0.5) y a −1 dB SACD: el nivel sale ±0.001 dB y los armónicos
/// 2 a 5 quedan bajo −140 dB (medidos sobre 800 periodos exactos del centro)
#[test]
fn dsd_nivel_y_armonicos_con_el_modulador_de_5_orden() {
    for (f, segundos, amplitudes) in [(2_822_400u32, 1.0, [0.5, 0.5 * 10f64.powf(-1.0 / 20.0)]), (11_289_600, 0.5, [0.5, 0.5])] {
        for amp in amplitudes {
            let y = izquierdo(crate::dsd::pruebas::dsf(f, &crate::dsd::pruebas::senal(f, segundos, [1_000.0, 1_000.0], amp)), "dsf");
            let largo = if segundos >= 1.0 { 352_800 * 8 / 10 } else { 352_800 * 4 / 10 };
            let desde = (y.len() - largo) / 2;
            let a1 = componente(&y, 352_800.0, 1_000.0, desde, largo);
            let nivel = 20.0 * (a1 / amp).log10();
            assert!(nivel.abs() < 0.001, "{} a {amp}: nivel {nivel:+.5} dB", crate::dsd::nombre_dsd(f));
            for k in 2..=5 {
                let h = 20.0 * (componente(&y, 352_800.0, 1_000.0 * k as f64, desde, largo) / a1).log10();
                assert!(h < -140.0, "{} a {amp}: armónico {k} en {h:.1} dB", crate::dsd::nombre_dsd(f));
            }
        }
    }
}

/// Silencio (0x69 con MSB primero; 0x96 en DSF) da 0.0 exacto en todas las tasas, DSF y DFF
#[test]
fn dsd_silencio_0x69_da_cero_exacto() {
    let patron = [false, true, true, false, true, false, false, true]; // 0x69 en el tiempo
    for f in [2_822_400u32, 5_644_800, 11_289_600, 22_579_200, 3_072_000] {
        let bits: Vec<bool> = (0..f as usize / 20).map(|i| patron[i % 8]).collect();
        let canales = [bits.clone(), bits];
        for (bytes, ext) in [(crate::dsd::pruebas::dsf(f, &canales), "dsf"), (crate::dsd::pruebas::dff(f, &canales), "dff")] {
            let (x, _) = decodificar(&mut abrir_bytes(bytes, ext));
            assert!(!x.is_empty());
            let distinta = x.iter().position(|v| *v != 0.0);
            assert!(distinta.is_none(), "{} {ext}: muestra {distinta:?} = {:?}", crate::dsd::nombre_dsd(f), distinta.map(|i| x[i]));
        }
    }
}

/// DSF y DFF con los mismos bits del modulador de 5.º orden dan el mismo PCM, bit a bit
#[test]
fn dsd_dsf_igual_a_dff_con_el_modulador_de_5_orden() {
    for f in [2_822_400u32, 11_289_600] {
        let bits = crate::dsd::pruebas::senal(f, 0.2, [1_000.0, 2_500.0], 0.5);
        let (a, _) = decodificar(&mut abrir_bytes(crate::dsd::pruebas::dsf(f, &bits), "dsf"));
        let (b, _) = decodificar(&mut abrir_bytes(crate::dsd::pruebas::dff(f, &bits), "dff"));
        assert!(a == b, "{}: DSF y DFF distintos", crate::dsd::nombre_dsd(f));
    }
}

/// DC de 0.5 (0 dB SACD) sale 0.5: la media del centro dentro de 1e-6
#[test]
fn dsd_dc_0_5() {
    for f in [2_822_400u32, 11_289_600] {
        let b = crate::dsd::pruebas::modular(&vec![0.5; f as usize / 2]);
        let y = izquierdo(crate::dsd::pruebas::dsf(f, &[b.clone(), b]), "dsf");
        let centro = &y[y.len() / 4..y.len() * 3 / 4];
        let media = centro.iter().sum::<f64>() / centro.len() as f64;
        assert!((media - 0.5).abs() < 1e-6, "{}: media {media:.9}", crate::dsd::nombre_dsd(f));
    }
}

/// El modulador no se desborda ni se queda inestable:
/// - a 0 dB SACD (0.5) y −1 dB SACD es exactamente la NTF de ntf.txt: sin reinicios;
/// - a 0 dBFS y −1 dBFS (amplitud 1 y 0.891, más de lo que puede un lazo de 1 bit de 5.º
///   orden) la protección reinicia sus estados: todo finito y acotado;
/// - al bajar de nuevo a −1.9 dB SACD (0.4), vuelve a trabajar sin reinicios y el nivel es exacto.
#[test]
fn dsd_modulador_estable_a_nivel_alto() {
    use crate::dsd::pruebas::{modular_con_estado, LIMITE_SOBRECARGA};
    let f = 2_822_400u32;
    let tono = |amp: f64, desde: usize, n: usize| -> Vec<f64> {
        (desde..desde + n).map(|i| amp * (2.0 * std::f64::consts::PI * 1_000.0 * i as f64 / f as f64).sin()).collect()
    };
    let n = f as usize / 5;
    for amp in [0.5, 0.5 * 10f64.powf(-1.0 / 20.0)] {
        let (_, e) = modular_con_estado(&tono(amp, 0, n));
        assert_eq!(e.reinicios, 0, "a {amp}: {e:?}");
        assert!(e.maximo < 1.5, "a {amp}: {e:?}");
    }
    for amp in [1.0, 10f64.powf(-1.0 / 20.0)] {
        let (bits, e) = modular_con_estado(&tono(amp, 0, n));
        assert_eq!(bits.len(), n);
        assert!(e.maximo.is_finite() && e.maximo <= LIMITE_SOBRECARGA, "a {amp} (0/−1 dBFS): {e:?}");
        assert!(e.reinicios > 0, "a {amp} la protección tiene que actuar");
    }
    // Sobrecarga y después nivel normal
    let sobrecarga = tono(1.0, 0, n);
    let mut todo = sobrecarga.clone();
    todo.extend(tono(0.4, n, 2 * n));
    let (_, solo_sobrecarga) = modular_con_estado(&sobrecarga);
    let (bits, e) = modular_con_estado(&todo);
    assert_eq!(e.reinicios, solo_sobrecarga.reinicios, "tras la sobrecarga no se vuelve a reiniciar");
    let canales = [bits.clone(), bits];
    let y = izquierdo(crate::dsd::pruebas::dsf(f, &canales), "dsf");
    // Lo normal (0.2 a 0.6 s): desde 0.1 s después del cambio, 200 periodos exactos
    let (desde, largo) = (n / 8 + 352_800 / 10, 352_800 * 2 / 10);
    assert!(desde + largo <= y.len());
    let nivel = 20.0 * (componente(&y, 352_800.0, 1_000.0, desde, largo) / 0.4).log10();
    assert!(nivel.abs() < 0.001, "nivel tras la sobrecarga {nivel:+.5} dB");
}

// ---------- 0.21.0: búsquedas que fallan, etiquetas al final, daños y contenedores sin índice ----------

/// Lo que salió de una pista: muestras después de la última búsqueda, cómo terminó y sus avisos
pub(crate) struct Corrida {
    pub(crate) salida: Vec<f64>,
    pub(crate) canales: usize,
    pub(crate) ms: Option<u64>,
    pub(crate) fin: decodificador::FinDecodificacion,
    pub(crate) avisos: Vec<(&'static str, String)>,
    pub(crate) posicion: u64,
    pub(crate) danados: u64,
}

impl Corrida {
    fn frames(&self) -> usize {
        self.salida.len() / self.canales.max(1)
    }
    fn avisos_de(&self, codigo: &str) -> Vec<&str> {
        self.avisos.iter().filter(|(c, _)| *c == codigo).map(|(_, t)| t.as_str()).collect()
    }
}

/// Decodifica con la búsqueda pedida (SIN_BUSQUEDA = ninguna), como la sesión
pub(crate) fn correr(a: &mut Abierto, buscar: u64) -> Corrida {
    let (m, parar, buscar) = (Metricas::nuevas(), AtomicBool::new(false), AtomicU64::new(buscar));
    let (mut salida, mut canales, mut ms_busqueda, mut avisos) = (Vec::new(), 0, None, Vec::new());
    // Si el archivo se acaba antes de atender la búsqueda (uno muy corto), queda pendiente y se vuelve a
    // decodificar, como hace la sesión
    let fin = loop {
        let fin = decodificador::decodificar(a, &m, &parar, &buscar, |e| {
        match e {
            Entrega::Audio(x, c) => { canales = c; salida.extend_from_slice(x); }
            Entrega::Busqueda { ms, .. } => { ms_busqueda = Some(ms); salida.clear(); }
            Entrega::Convertido(_) => {}
        }
        true
    }, |c, _, t| avisos.push((c, t)));
        if buscar.load(std::sync::atomic::Ordering::Relaxed) == SIN_BUSQUEDA {
            break fin;
        }
    };
    Corrida { salida, canales, ms: ms_busqueda, fin, avisos, posicion: a.posicion, danados: m.paquetes_danados.load(std::sync::atomic::Ordering::Relaxed) }
}

pub(crate) fn bytes_de(nombre: &str) -> Vec<u8> {
    std::fs::read(ruta(nombre)).unwrap_or_else(|e| panic!("falta {nombre}: {e}"))
}

/// Buscar más allá del final (o justo en él, como al arrastrar la barra hasta el tope): la marca de
/// la búsqueda llega siempre y la pista termina limpia. Antes solo quedaba BUSQUEDA_FALLIDA, la
/// sesión esperaba una marca que no llegaba y la pista seguía en silencio hasta el final.
#[test]
fn buscar_mas_alla_del_final_termina_la_pista() {
    use decodificador::FinDecodificacion::FinNormal;
    for (nombre, pedidos, final_ms) in [
        ("flac10s.flac", [10_000, 12_000], Some(10_000)),
        ("wavpack16.wv", [1_000, 99_000], Some(1_000)),
        ("fuente16.wav", [9_000, 99_000], Some(1_000)),
        ("alac16.m4a", [9_000, 99_000], Some(1_000)),
        ("vorbis6s.ogg", [6_000, 99_000], Some(6_000)),
        ("aac_lc.aac", [9_000, 99_000], None),
        ("corto.mp3", [9_000, 99_000], None), // no declara duración
        ("flac48.mka", [9_000, 99_000], None),
    ] {
        for ms in pedidos {
            let c = correr(&mut abrir(nombre), ms);
            assert!(c.ms.is_some(), "{nombre} a {ms} ms: la marca de la búsqueda no llegó");
            if final_ms.is_some() {
                assert_eq!(c.ms, final_ms, "{nombre} a {ms} ms: queda en el final");
            }
            assert_eq!(c.fin, FinNormal, "{nombre} a {ms} ms");
            assert_eq!(c.frames(), 0, "{nombre} a {ms} ms: no hay nada después del final");
        }
    }
}

/// Un archivo cortado no llega a la posición pedida aunque la duración declarada la incluya: la
/// pista sigue donde iba (aquí, el principio), suena hasta el corte y avisa con lo que faltó
#[test]
fn buscar_despues_del_corte_sigue_donde_iba() {
    let bytes = bytes_de("flac10s.flac");
    let mitad = bytes[..bytes.len() / 2].to_vec();
    let sin_buscar = correr(&mut abrir_bytes(mitad.clone(), "flac"), SIN_BUSQUEDA);
    assert!(sin_buscar.frames() > 200_000);
    let c = correr(&mut abrir_bytes(mitad, "flac"), 8_000);
    assert_eq!(c.avisos_de("BUSQUEDA_FALLIDA").len(), 1);
    assert_eq!(c.ms, Some(0));
    assert_eq!(c.frames(), sin_buscar.frames());
    assert_eq!(c.fin, sin_buscar.fin);
}

/// FLAC y ALAC son enteros de los bits que declaran, no «códec con pérdida»: con «seguir pista» la
/// salida va en entero. Opus en Matroska, que trae BitDepth 16, es float como cualquier otro Opus
#[test]
fn flac_y_alac_son_enteros_y_opus_en_matroska_es_float() {
    use crate::salida::codigos::{FORMATO_FLOTANTE, FORMATO_I16, FORMATO_I32};
    let plan = crate::salida::plan::PlanSalida { bits_pista: true, ..Default::default() };
    for (nombre, formato, bits, salida) in [
        ("flac10s.flac", Some("ENTERO_16"), Some(16), FORMATO_I16),
        ("flac24.flac", Some("ENTERO_24"), Some(24), FORMATO_I32),
        ("alac16.m4a", Some("ENTERO_16"), Some(16), FORMATO_I16),
        ("alac24.m4a", Some("ENTERO_24"), Some(24), FORMATO_I32),
        ("alac16.caf", Some("ENTERO_16"), Some(16), FORMATO_I16),
        ("flac48.mka", Some("ENTERO_16"), Some(16), FORMATO_I16),
        ("fuente24.wav", Some("ENTERO_24"), Some(24), FORMATO_I32),
        ("opus.mka", None, None, FORMATO_FLOTANTE),
        ("opus.opus", None, None, FORMATO_FLOTANTE),
        ("vorbis.ogg", None, None, FORMATO_FLOTANTE),
        ("aac_lc.m4a", None, None, FORMATO_FLOTANTE),
        ("corto.mp3", None, None, FORMATO_FLOTANTE),
    ] {
        let i = abrir(nombre).info;
        assert_eq!((i.formato_muestra.as_deref(), i.bits), (formato, bits), "{nombre}");
        assert_eq!(plan.formato_para(i.formato_muestra.as_deref()), salida, "{nombre}");
        let perdida = decodificador::codec_con_perdida(i.codec.as_deref().unwrap());
        assert_eq!(perdida, formato.is_none(), "{nombre}: {:?}", i.codec);
    }
}

fn id3v1(titulo: &str) -> Vec<u8> {
    let mut v = b"TAG".to_vec();
    v.extend_from_slice(titulo.as_bytes());
    v.resize(128, 0);
    v
}

/// APEv2 con un título; `cabecera`: con la cabecera opcional de 32 bytes
pub(crate) fn apev2_con_titulo(titulo: &str, cabecera: bool) -> Vec<u8> {
    let mut item = (titulo.len() as u32).to_le_bytes().to_vec();
    item.extend_from_slice(&[0; 4]);
    item.extend_from_slice(b"Title\0");
    item.extend_from_slice(titulo.as_bytes());
    let extremo = |es_cabecera: bool| {
        let mut v = b"APETAGEX".to_vec();
        v.extend_from_slice(&2000u32.to_le_bytes());
        v.extend_from_slice(&(item.len() as u32 + 32).to_le_bytes());
        v.extend_from_slice(&1u32.to_le_bytes());
        let banderas = if cabecera { 1u32 << 31 } else { 0 } | if es_cabecera { 1 << 29 } else { 0 };
        v.extend_from_slice(&banderas.to_le_bytes());
        v.extend_from_slice(&[0; 8]);
        v
    };
    let mut v = if cabecera { extremo(true) } else { Vec::new() };
    v.extend_from_slice(&item);
    v.extend_from_slice(&extremo(false));
    v
}

/// Un FLAC con etiquetas de otros formatos al final entrega todo su audio, igual que sin ellas, y
/// se busca igual (antes: el último bloque se perdía y salía ARCHIVO_INCOMPLETO)
#[test]
fn flac_con_etiquetas_al_final_entrega_todo() {
    use decodificador::FinDecodificacion::FinNormal;
    let flac = bytes_de("flac10s.flac");
    let limpio = correr(&mut abrir_bytes(flac.clone(), "flac"), SIN_BUSQUEDA);
    let casos = [
        ("ID3v1", vec![id3v1("Uno")]),
        ("APEv2", vec![apev2_con_titulo("Dos", false)]),
        ("APEv2 con cabecera", vec![apev2_con_titulo("Tres", true)]),
        ("APEv2 + ID3v1", vec![apev2_con_titulo("Cuatro", true), id3v1("Cuatro")]),
    ];
    for (nombre, etiquetas) in casos {
        let mut bytes = flac.clone();
        bytes.extend(etiquetas.concat());
        // También con un ID3v2 delante (13 bytes: la cabecera y 3 de relleno)
        let con_id3v2 = [&b"ID3\x04\0\0\0\0\0\x03\0\0\0"[..], &bytes].concat();
        for bytes in [bytes, con_id3v2] {
            let c = correr(&mut abrir_bytes(bytes.clone(), "flac"), SIN_BUSQUEDA);
            assert_eq!((c.frames(), &c.fin), (441_000, &FinNormal), "{nombre}");
            assert!(c.salida == limpio.salida, "{nombre}: el mismo audio");
            let c = correr(&mut abrir_bytes(bytes, "flac"), 9_950);
            assert_eq!((c.frames(), &c.fin), (2_205, &FinNormal), "{nombre}: tras buscar");
        }
    }
}

/// 200 bytes dañados a la mitad de un FLAC: se avisa con lo que se perdió, ese tramo va en silencio y
/// lo demás suena en su sitio, idéntico. Antes el bloque desaparecía sin aviso, lo que seguía se
/// adelantaba y el final parecía un archivo incompleto
#[test]
fn flac_con_un_bloque_danado_avisa_y_conserva_la_posicion() {
    use decodificador::FinDecodificacion::FinNormal;
    let flac = bytes_de("flac10s.flac");
    let limpio = correr(&mut abrir_bytes(flac.clone(), "flac"), SIN_BUSQUEDA);
    assert_eq!((limpio.danados, limpio.avisos_de("PAQUETE_DANADO").len()), (0, 0), "sano: sin avisos");
    let mut danado = flac;
    let mitad = danado.len() / 2;
    danado[mitad..mitad + 200].iter_mut().for_each(|b| *b ^= 0x5a);

    let c = correr(&mut abrir_bytes(danado.clone(), "flac"), SIN_BUSQUEDA);
    let avisos = c.avisos_de("PAQUETE_DANADO");
    assert_eq!((avisos.len(), c.danados), (1, 1), "{avisos:?}");
    assert!(avisos[0].contains("se perdieron 105 ms"), "un bloque de 4608 frames: {}", avisos[0]);
    assert_eq!((c.frames(), c.posicion, &c.fin), (441_000, 441_000, &FinNormal));
    let distintas: Vec<usize> = (0..441_000).filter(|i| c.salida[i * 2..i * 2 + 2] != limpio.salida[i * 2..i * 2 + 2]).collect();
    let (desde, hasta) = (distintas[0], distintas[distintas.len() - 1]);
    assert!(hasta - desde < 4_608, "solo cambia el bloque dañado: {desde}..{hasta}");
    let bloque = desde / 4_608 * 4_608;
    assert!(c.salida[bloque * 2..(bloque + 4_608) * 2].iter().all(|x| *x == 0.0), "va en silencio");

    // Buscar antes del daño, dentro de él y después: desde lo pedido, sin correrse
    for frame in [bloque - 10_000, bloque + 2_000, bloque + 20_000] {
        let ms = frame as u64 * 1000 / 44_100;
        let f = ms as usize * 44_100 / 1000;
        let b = correr(&mut abrir_bytes(danado.clone(), "flac"), ms);
        assert_eq!((b.frames(), &b.fin), (441_000 - f, &FinNormal), "a {ms} ms");
        assert!(b.salida[..] == c.salida[f * 2..], "a {ms} ms: lo mismo que sin buscar");
    }

    // La predecodificación (la pista preparada para el gapless) puede parar en medio del hueco
    let mut a = abrir_bytes(danado, "flac");
    decodificador::predecodificar(&mut a, bloque as u64 + 1, &AtomicBool::new(false), || true);
    let p = correr(&mut a, SIN_BUSQUEDA);
    assert!(p.salida == c.salida, "con el primer tramo predecodificado, lo mismo");
}

/// ID3v1 sin número de pista (o con 0): no es la pista 0
#[test]
fn id3v1_con_pista_0_no_tiene_pista() {
    let con_pista = |n: u8| {
        let mut tag = id3v1("Titulo");
        tag[126] = n; // ID3v1.1: un cero en 125 y el número en 126
        [bytes_de("corto.mp3"), tag].concat()
    };
    for (n, esperada) in [(0, None), (7, Some(7))] {
        let m = crate::metadatos::leer(lector(con_pista(n)), "mp3");
        assert_eq!((m.titulo.as_deref(), m.pista), (Some("Titulo"), esperada));
    }
}

/// Los archivos sanos no dan avisos de datos dañados, en todos los contenedores y tras buscar
#[test]
fn los_archivos_sanos_no_avisan_de_danos() {
    for nombre in ["flac10s.flac", "flac24.flac", "cinco1.flac", "flac48.mka", "pcm44.mka", "pcm44_paquetes1024.mka", "alac16.m4a", "alac24.m4a",
        "aac_lc.m4a", "aac_lc.aac", "aiff16.aiff", "fuente16.wav", "vorbis.ogg", "vorbis6s.ogg", "cinco1.ogg", "opus.opus", "opus.mka", "corto.mp3"] {
        for ms in [SIN_BUSQUEDA, 100, 500] {
            let c = correr(&mut abrir(nombre), ms);
            assert_eq!((c.danados, c.avisos_de("PAQUETE_DANADO").len()), (0, 0), "{nombre} a {ms}: {:?}", c.avisos);
        }
    }
}

/// Un FLAC recortado sin recodificar (ffmpeg -c copy) conserva la numeración del original: su
/// primer bloque no está en 0. No es un hueco: ni al empezar ni al buscar se rellena con silencio
#[test]
fn flac_recortado_con_la_numeracion_del_original_no_es_un_hueco() {
    let flac = bytes_de("flac10s.flac");
    // La cabecera (hasta el último bloque de metadatos) y los frames desde el 30 (3.1 s)
    let mut inicio = 4;
    loop {
        let ultimo = flac[inicio] & 0x80 != 0;
        inicio += 4 + u32::from_be_bytes([0, flac[inicio + 1], flac[inicio + 2], flac[inicio + 3]]) as usize;
        if ultimo {
            break;
        }
    }
    // Bloque fijo, 44.1 kHz: sincronía ff f8, y el número del frame en el quinto byte
    let frame_30 = (inicio..flac.len() - 5).find(|&i| flac[i..i + 2] == [0xff, 0xf8] && flac[i + 4] == 30).unwrap();
    let recortado = [&flac[..inicio], &flac[frame_30..]].concat();
    let quedan = 441_000 - 30 * 4_608;
    for ms in [SIN_BUSQUEDA, 1_000] {
        let c = correr(&mut abrir_bytes(recortado.clone(), "flac"), ms);
        // 0.22.0: buscar a 1 s cae en el segundo 1 del recorte (antes, en su principio)
        let quedan = if ms == SIN_BUSQUEDA { quedan } else { quedan - 44_100 };
        assert_eq!((c.frames(), c.danados), (quedan, 0), "a {ms}: {:?}", c.avisos);
        assert!(c.salida[..4_608 * 2].iter().any(|x| *x != 0.0), "a {ms}: suena desde el principio");
    }
}

/// Buscar en un MKA con índice, a cualquier punto: el salto de marcas entre grupos no son datos
/// dañados, y no se mete silencio
#[test]
fn buscar_en_matroska_con_indice_no_inventa_huecos() {
    for ms in (0..12_000).step_by(500) {
        let c = correr(&mut abrir("flac12s.mka"), ms);
        assert_eq!((c.danados, c.avisos_de("PAQUETE_DANADO").len()), (0, 0), "a {ms}: {:?}", c.avisos);
    }
}

/// Un MKA de mkvmerge guarda las marcas en una escala de casi una muestra (22 674 ns), redondeadas: la
/// 0.21.0 tomaba ese redondeo por datos dañados y metía muestras de silencio. El audio tiene que ser
/// idéntico al del FLAC del que salió
#[test]
fn matroska_de_mkvmerge_es_identico_al_original() {
    use decodificador::FinDecodificacion::FinNormal;
    let original = correr(&mut abrir("flac10s.flac"), SIN_BUSQUEDA);
    assert_eq!(original.frames(), 441_000);
    let c = correr(&mut abrir("flac10s_mkvmerge.mka"), SIN_BUSQUEDA);
    assert_eq!((c.frames(), c.posicion, c.danados, &c.fin), (441_000, 441_000, 0, &FinNormal), "{:?}", c.avisos);
    assert!(c.salida == original.salida, "el audio no es idéntico");
    // Buscar (aunque hoy caiga en otro sitio) tampoco inventa huecos
    for ms in (0..10_000).step_by(500) {
        let c = correr(&mut abrir("flac10s_mkvmerge.mka"), ms);
        assert_eq!((c.danados, c.avisos_de("PAQUETE_DANADO").len()), (0, 0), "a {ms}: {:?}", c.avisos);
    }
}

/// Con varios paquetes por bloque y sin duración (Opus y Vorbis de mkvmerge), Symphonia les pone a todos
/// la hora del primero: el salto al bloque siguiente no son datos dañados
#[test]
fn matroska_con_varios_paquetes_por_bloque_no_inventa_huecos() {
    for (nombre, original) in [("vorbis6s_mkvmerge.mka", "vorbis6s.ogg"), ("opus_mkvmerge.webm", "opus.opus")] {
        let c = correr(&mut abrir(nombre), SIN_BUSQUEDA);
        assert_eq!((c.danados, c.avisos_de("PAQUETE_DANADO").len(), c.posicion), (0, 0, c.frames() as u64), "{nombre}: {:?}", c.avisos);
        // El mismo audio (el contenedor no dice cuánto relleno quitar al final)
        let o = correr(&mut abrir(original), SIN_BUSQUEDA);
        assert!(c.salida.len() >= o.salida.len() && c.salida[..o.salida.len()] == o.salida[..], "{nombre}: {} y {} frames", c.frames(), o.frames());
    }
}

/// Un bloque dañado de verdad en un MKA de mkvmerge se sigue notando, y lo que sigue suena en su sitio
#[test]
fn matroska_de_mkvmerge_con_un_bloque_danado() {
    let original = correr(&mut abrir("flac10s.flac"), SIN_BUSQUEDA);
    let mut b = bytes_de("flac10s_mkvmerge.mka");
    let m = b.len() / 2;
    b[m..m + 200].iter_mut().for_each(|x| *x ^= 0x5a);
    let c = correr(&mut decodificador::abrir(lector(b), "mka").unwrap(), SIN_BUSQUEDA);
    assert_eq!((c.danados, c.avisos_de("PAQUETE_DANADO").is_empty()), (1, false));
    assert!(c.frames().abs_diff(441_000) <= 2, "{} frames", c.frames());
    let cola = 100_000 * c.canales;
    assert!(c.salida[c.salida.len() - cola..] == original.salida[original.salida.len() - cola..]);
}

/// Tras buscar, el primer paquete de Vorbis no da audio. El recorte lo contaba como si sí y la pista
/// empezaba 23 ms tarde. Buscar tiene que dar lo mismo que decodificar todo y quitar el principio
#[test]
fn vorbis_busca_exacto() {
    let (todo, c, _) = todo("vorbis6s.ogg");
    assert_eq!(todo.len() / c, 264_600);
    for s in [0, 1, 3, 5] {
        let b = correr(&mut abrir("vorbis6s.ogg"), s * 1000);
        let desde = s as usize * 44_100;
        assert_eq!((b.ms, b.frames(), b.posicion), (Some(s * 1000), 264_600 - desde, 264_600), "a {s} s");
        // El primer bloque se suma con el anterior, que tras buscar también se decodificó
        assert!(b.salida[..] == todo[desde * c..], "a {s} s: lo mismo que sin buscar");
    }
}

/// Un MKA o WebM escrito de corrido (sin índice, duración ni tamaños) acaba donde acaban sus datos:
/// no es un archivo incompleto
#[test]
fn matroska_sin_indice_termina_normal() {
    use decodificador::FinDecodificacion::FinNormal;
    for (nombre, frames) in [("flac_sin_cues.mka", 44_100), ("opus_sin_cues.webm", 48_000)] {
        let c = correr(&mut abrir(nombre), SIN_BUSQUEDA);
        assert_eq!((c.frames(), &c.fin), (frames, &FinNormal), "{nombre}");
        let c = correr(&mut abrir(nombre), 500);
        assert_eq!(&c.fin, &FinNormal, "{nombre}: tras buscar");
    }
}

/// Un MKA que sí declara su duración y está cortado sigue siendo incompleto, con los frames que
/// faltan. Y buscar donde Symphonia no encuentra el punto (los últimos segundos de un archivo con
/// índice) no termina la pista: sigue donde iba
#[test]
fn matroska_con_duracion_cortado_o_sin_encontrar_el_punto() {
    use decodificador::FinDecodificacion::{ArchivoIncompleto, FinNormal};
    let mut bytes = bytes_de("flac12s.mka");
    let c = correr(&mut abrir_bytes(bytes.clone(), "mka"), 11_500);
    assert_eq!(c.fin, FinNormal);
    assert!(c.frames() > 0, "no se queda sin audio");
    // El segmento, de tamaño desconocido, y la lista que apunta al índice del final, de relleno: con
    // ellos Symphonia ni abre el archivo cortado
    let donde = |id: [u8; 4]| bytes.windows(4).position(|v| v == id).unwrap();
    let (segmento, lista) = (donde([0x18, 0x53, 0x80, 0x67]) + 4, donde([0x11, 0x4d, 0x9b, 0x74]));
    bytes[segmento..segmento + 8].copy_from_slice(&[1, 255, 255, 255, 255, 255, 255, 255]);
    let largo = bytes[lista + 4] & 0x7f;
    bytes[lista..lista + 5].copy_from_slice(&[0xec, 0x10, 0, 0, largo]);
    bytes.truncate(bytes.len() / 2);
    let c = correr(&mut abrir_bytes(bytes, "mka"), SIN_BUSQUEDA);
    let ArchivoIncompleto { esperados, obtenidos } = c.fin else { panic!("{:?}", c.fin) };
    assert_eq!((esperados, obtenidos), (529_200, c.frames() as u64));
    assert!((200_000..330_000).contains(&obtenidos), "cerca de la mitad: {obtenidos}");
}

/// Buscar en un Matroska con índice cae en su sitio, en toda la pista, con archivos de ffmpeg y de
/// mkvmerge (fallo de Symphonia: Matroska lo lee Nepantla Codecs). Antes unas búsquedas caían hasta 0,5 s tarde
/// y otras fallaban; con mkvmerge, casi todas
#[test]
fn matroska_con_indice_busca_en_su_sitio() {
    // Lo que redondea el contenedor: 1 ms con ffmpeg, una muestra con mkvmerge
    for (nombre, segundos, margen) in [("flac12s.mka", 12, 45), ("flac10s_mkvmerge.mka", 10, 2)] {
        let (todo, canales, _) = todo(nombre);
        for ms in (0..segundos * 1000).step_by(100) {
            let c = correr(&mut abrir(nombre), ms);
            assert!(c.avisos_de("BUSQUEDA_FALLIDA").is_empty(), "{nombre} a {ms}: {:?}", c.avisos);
            let faltan = todo.len() / canales - ms as usize * 441 / 10;
            assert!(c.frames().abs_diff(faltan) <= margen, "{nombre} a {ms}: {} frames, se esperaban {faltan}", c.frames());
            assert!(c.salida[..] == todo[todo.len() - c.salida.len()..], "{nombre} a {ms}: no es el mismo audio");
        }
    }
}

/// Buscar en un WAV ADPCM (IMA y MS) da lo mismo que decodificar entero desde ahí (fallo
/// de Symphonia). Antes la lectura saltaba más allá del final: no había más audio
#[test]
fn wav_adpcm_busca_en_su_sitio() {
    use decodificador::FinDecodificacion::FinNormal;
    for (nombre, frames) in [("adpcm_ima.wav", 32_656), ("adpcm_ms.wav", 32_576)] {
        let (todo, canales, _) = todo(nombre);
        assert_eq!((todo.len(), canales), (frames, 1), "{nombre}");
        for ms in (0..4000).step_by(250) {
            let c = correr(&mut abrir(nombre), ms);
            assert_eq!((c.ms, &c.fin), (Some(ms), &FinNormal), "{nombre} a {ms}");
            assert!(c.salida[..] == todo[ms as usize * 8..], "{nombre} a {ms}: {} frames", c.frames());
        }
    }
}

/// Un MP3 VBR sin Xing entrega todo su audio y termina normal, empiece fuerte o en silencio (fallo de
/// Symphonia): su duración es una estimación. Se muestra, pero no recorta la pista ni
/// la da por incompleta. Antes se perdía el final, o salía como archivo cortado
#[test]
fn mp3_vbr_sin_xing_suena_entero() {
    use decodificador::FinDecodificacion::FinNormal;
    for nombre in ["vbr_sin_xing_fuerte.mp3", "vbr_sin_xing_silencio.mp3"] {
        let mut a = abrir(nombre);
        assert_eq!(a.info.duracion_frames, None, "{nombre}");
        let ms = a.info.duracion_ms.expect(nombre);
        assert!(ms > 5_000, "{nombre}: {ms} ms");
        assert_eq!(crate::metadatos::leer(lector(bytes_de(nombre)), "mp3").duracion_ms, Some(ms), "{nombre}");
        let c = correr(&mut a, SIN_BUSQUEDA);
        assert_eq!((c.frames(), &c.fin), (155_520, &FinNormal), "{nombre}");
        // Cerca del final, más allá de lo que se estimaba para el que empieza fuerte
        let b = correr(&mut abrir(nombre), 6_500);
        assert_eq!((b.ms, b.frames(), &b.fin), (Some(6_500), 155_520 - 143_325, &FinNormal), "{nombre}");
    }
}

/// Con varios paquetes por bloque (AAC, Opus y Vorbis de mkvmerge), buscar, también al inicio, no repite
/// audio que esperaba en la cola de Symphonia (ya no se usa para esto)
#[test]
fn matroska_con_varios_paquetes_por_bloque_no_repite_al_buscar() {
    // Lo que se puede adelantar o atrasar, en frames: el redondeo del contenedor (AAC y Vorbis)
    for (nombre, segundos) in [("aac_mkvmerge.mka", 1), ("vorbis6s_mkvmerge.mka", 6)] {
        let (todo, canales, _) = todo(nombre);
        for ms in (0..segundos * 1000).step_by(50) {
            let c = correr(&mut abrir(nombre), ms);
            assert!(c.avisos_de("BUSQUEDA_FALLIDA").is_empty(), "{nombre} a {ms}: {:?}", c.avisos);
            let faltan = todo.len() / canales - ms as usize * 441 / 10;
            assert!(c.frames().abs_diff(faltan) <= 1024, "{nombre} a {ms}: {} frames, se esperaban {faltan}", c.frames());
        }
    }
}

/// Buscar en un Matroska cae en el bloque que contiene lo pedido, no en el siguiente (fallo de Symphonia):
/// volver al inicio de un Opus de mkvmerge no pierde sus primeros 160 ms, y el último bloque se encuentra
#[test]
fn matroska_busca_en_el_bloque_que_contiene_lo_pedido() {
    let (todo, canales, _) = todo("opus_mkvmerge.webm");
    for ms in (0..1000).step_by(20) {
        let c = correr(&mut abrir("opus_mkvmerge.webm"), ms);
        let faltan = todo.len() / canales - ms as usize * 48;
        assert!(c.frames().abs_diff(faltan) <= 1000, "a {ms}: {} frames, se esperaban {faltan}", c.frames());
    }
    for ms in [11_900, 11_950, 11_990] {
        let c = correr(&mut abrir("flac12s.mka"), ms);
        assert!(c.avisos_de("BUSQUEDA_FALLIDA").is_empty(), "a {ms}: {:?}", c.avisos);
        assert!(c.frames().abs_diff((12_000 - ms as usize) * 441 / 10) <= 45, "a {ms}: {} frames", c.frames());
    }
}

/// Matroska dice cuánto dura en el contenedor, no en la pista: la app la necesita para el tiempo, la
/// barra y la búsqueda. Un MKA o WebM escrito de corrido no la dice
#[test]
fn matroska_dice_cuanto_dura() {
    for (nombre, ms) in [("flac12s.mka", Some(12_000)), ("flac10s_mkvmerge.mka", Some(10_000)), ("opus.mka", None),
        ("opus_mkvmerge.webm", None), ("flac_sin_cues.mka", Some(0)), ("opus_sin_cues.webm", Some(0))] {
        let a = abrir(nombre);
        let m = crate::metadatos::leer(lector(bytes_de(nombre)), nombre.rsplit('.').next().unwrap());
        assert_eq!(a.info.duracion_ms, m.duracion_ms, "{nombre}");
        match ms {
            Some(0) => assert_eq!(a.info.duracion_ms, None, "{nombre}"),
            Some(ms) => assert!(a.info.duracion_ms.unwrap().abs_diff(ms) <= 1, "{nombre}: {:?}", a.info.duracion_ms),
            // Opus: 1 s, más el retardo y el relleno del codificador
            None => assert!((1_000..1_040).contains(&a.info.duracion_ms.unwrap()), "{nombre}: {:?}", a.info.duracion_ms),
        }
        // Es redondeada: no decide si el archivo está incompleto
        assert_eq!(a.info.duracion_frames, None, "{nombre}");
    }
}

/// Sin extensión (un archivo de MediaStore cuyo tipo no se conoce) el contenedor es el que reconoce
/// Symphonia, no «desconocido»
#[test]
fn el_contenedor_se_sabe_sin_extension() {
    for (nombre, contenedor) in [("flac12s.mka", "MATROSKA"), ("opus_mkvmerge.webm", "MATROSKA"), ("aac_lc.m4a", "MP4"),
        ("fuente16.wav", "WAV"), ("vorbis.ogg", "OGG"), ("flac10s.flac", "FLAC"), ("aiff16.aiff", "AIFF"), ("alac16.caf", "CAF")] {
        let a = decodificador::abrir(lector(bytes_de(nombre)), "").unwrap();
        assert_eq!(a.info.contenedor.as_deref(), Some(contenedor), "{nombre}");
        // Con extensión, la del archivo
        let ext = nombre.rsplit('.').next().unwrap();
        assert_eq!(abrir(nombre).info.contenedor, Some(ext.to_uppercase()), "{nombre}");
    }
}

/// Un M4A fragmentado lleva la duración en 0: es que no la dice. Antes el motor informaba 0 y la app
/// cambiaba por eso la que ya tenía
#[test]
fn m4a_fragmentado_no_dura_cero() {
    let a = abrir("fragmentado.m4a");
    assert_eq!((a.info.duracion_frames, a.info.duracion_ms), (None, None));
    assert_eq!(crate::metadatos::leer(lector(bytes_de("fragmentado.m4a")), "m4a").duracion_ms, None);
    let (todo, c, _) = todo("fragmentado.m4a");
    assert!(todo.len() / c >= 44_100, "{} frames", todo.len() / c);
}

/// Un MKA o WebM dañado a la mitad se acaba en el daño (Symphonia pierde la estructura): se avisa que está
/// incompleto. Antes parecía un final normal. Uno sano termina normal, sin duración o con ella
#[test]
fn matroska_danado_a_la_mitad_avisa_que_esta_incompleto() {
    use decodificador::FinDecodificacion::{ArchivoIncompleto, FinNormal};
    // Bloques de un paquete: 200 bytes dañados se llevan la cabecera del siguiente
    for nombre in ["opus.mka"] {
        let sano = correr(&mut abrir(nombre), SIN_BUSQUEDA);
        assert_eq!(sano.fin, FinNormal, "{nombre}");
        let mut b = bytes_de(nombre);
        let m = b.len() / 2;
        b[m..m + 200].iter_mut().for_each(|x| *x ^= 0x5a);
        let c = correr(&mut decodificador::abrir(lector(b), nombre.rsplit('.').next().unwrap()).unwrap(), SIN_BUSQUEDA);
        let ArchivoIncompleto { esperados, obtenidos } = c.fin else { panic!("{nombre}: {:?}, {} de {} frames", c.fin, c.frames(), sano.frames()) };
        assert!(obtenidos == c.frames() as u64 && obtenidos < esperados && esperados.abs_diff(sano.frames() as u64) < 5_600, "{nombre}: {obtenidos} de {esperados}");
    }
}

/// Una página de Ogg dañada se lleva 1 o 2 s de Vorbis u Opus: van en silencio, y lo que sigue suena en su
/// sitio. Antes se avisaba, pero lo que seguía sonaba adelantado
#[test]
fn ogg_con_una_pagina_danada_conserva_la_posicion() {
    use decodificador::FinDecodificacion::FinNormal;
    for (nombre, frames) in [("vorbis6s.ogg", 264_600), ("opus6s.opus", 288_000)] {
        let sano = correr(&mut abrir(nombre), SIN_BUSQUEDA);
        assert_eq!((sano.frames(), sano.danados), (frames, 0), "{nombre}");
        let mut b = bytes_de(nombre);
        let m = b.len() / 2;
        b[m..m + 200].iter_mut().for_each(|x| *x ^= 0x5a);
        let c = correr(&mut decodificador::abrir(lector(b), nombre.rsplit('.').next().unwrap()).unwrap(), SIN_BUSQUEDA);
        assert_eq!((c.frames(), c.posicion, &c.fin), (frames, frames as u64, &FinNormal), "{nombre}: {:?}", c.avisos);
        assert!(c.danados > 0 && c.avisos_de("PAQUETE_DANADO").iter().any(|t| t.contains("van en silencio")), "{nombre}: {:?}", c.avisos);
        // El último segundo es el mismo audio, en el mismo sitio
        let cola = (frames - 44_100) * c.canales;
        let dif = c.salida[cola..].iter().zip(&sano.salida[cola..]).fold(0f64, |m, (a, b)| m.max((a - b).abs()));
        assert!(dif < 1e-3, "{nombre}: difiere {dif}");
    }
}

/// Un APE de `n` bloques de 1 s, repitiendo el único de ape16.ape, y dónde empieza y cuánto mide cada uno
fn ape_de_bloques(n: u32) -> (Vec<u8>, usize, usize) {
    let b = bytes_de("ape16.ape");
    let u = |i: usize| u32::from_le_bytes(b[i..i + 4].try_into().unwrap()) as usize;
    let (descriptor, cabecera, indice, wav, audio) = (u(8), u(12), u(16), u(20), u(24));
    let inicio = descriptor + cabecera + indice + wav;
    let mut bloque = b[inicio..inicio + audio].to_vec();
    bloque.resize(audio.next_multiple_of(4), 0);
    let (total, largo) = (descriptor + cabecera + 4 * n as usize + wav, bloque.len());
    let mut v = b[..descriptor + cabecera].to_vec();
    let mut pon = |i: usize, x: u32| v[i..i + 4].copy_from_slice(&x.to_le_bytes());
    pon(16, 4 * n);
    pon(24, n * largo as u32);
    pon(descriptor + 4, 44_100);
    pon(descriptor + 12, n);
    (0..n as usize).for_each(|i| v.extend_from_slice(&((total + i * largo) as u32).to_le_bytes()));
    v.extend_from_slice(&b[descriptor + cabecera + indice..inicio]);
    (0..n).for_each(|_| v.extend_from_slice(&bloque));
    v.extend_from_slice(&b[inicio + audio..]);
    (v, total, largo)
}

/// Un APE con un bloque dañado pierde ese bloque (en silencio), no todo lo que sigue. Con todos dañados
/// es un error, no silencio
#[test]
fn ape_con_un_bloque_danado_sigue_con_los_demas() {
    use decodificador::FinDecodificacion::{ErrorFatal, FinNormal};
    let (sano, inicio, largo) = ape_de_bloques(4);
    let abrir = |b: &[u8]| decodificador::abrir(lector(b.to_vec()), "ape").unwrap();
    let bien = correr(&mut abrir(&sano), SIN_BUSQUEDA);
    assert_eq!((bien.frames(), &bien.fin, bien.danados), (176_400, &FinNormal, 0));
    let danar = |bloques: &[usize]| {
        let mut b = sano.clone();
        for i in bloques { b[inicio + i * largo + 5000..][..200].iter_mut().for_each(|x| *x ^= 0x5a); }
        b
    };
    let segundo = 44_100 * bien.canales;
    for malo in 0..4 {
        let c = correr(&mut abrir(&danar(&[malo])), SIN_BUSQUEDA);
        assert_eq!((c.frames(), c.posicion, &c.fin, c.danados), (176_400, 176_400, &FinNormal, 1), "bloque {malo}: {:?}", c.avisos);
        for i in 0..4 {
            let trozo = &c.salida[i * segundo..(i + 1) * segundo];
            if i == malo { assert!(trozo.iter().all(|x| *x == 0.0), "el {i} va en silencio"); }
            else { assert!(trozo == &bien.salida[i * segundo..(i + 1) * segundo], "bloque {i} con el {malo} dañado"); }
        }
    }
    // Buscar dentro del dañado: solo falta lo que quedaba de él
    let c = correr(&mut abrir(&danar(&[1])), 1_500);
    assert_eq!((c.frames(), c.posicion), (176_400 - 66_150, 176_400));
    let c = correr(&mut abrir(&danar(&[0, 1, 2, 3])), SIN_BUSQUEDA);
    assert!(matches!(c.fin, ErrorFatal(_)) || matches!(c.fin, decodificador::FinDecodificacion::ArchivoIncompleto { .. }), "{:?}", c.fin);
}

/// Buscar más allá de donde se corta un WAV o un APE: el informe dice dónde acaban los datos, no la
/// posición pedida
#[test]
fn cortado_y_buscar_mas_alla_dice_donde_acaban_los_datos() {
    use decodificador::FinDecodificacion::ArchivoIncompleto;
    let ima = bytes_de("adpcm_ima.wav");
    let wav = bytes_de("fuente16.wav");
    let ape = ape_de_bloques(4).0;
    for (nombre, b, ext, pedidos) in [("wav", &wav[..wav.len() * 6 / 10], "wav", [620, 800, 990]), ("adpcm", &ima[..ima.len() * 6 / 10], "wav", [2_500, 3_000, 3_900]),
        ("wav casi vacío", &wav[..200], "wav", [10, 500, 990]), ("ape", &ape[..ape.len() * 6 / 10], "ape", [2_100, 3_000, 3_900])] {
        let entero = correr(&mut decodificador::abrir(lector(b.to_vec()), ext).unwrap(), SIN_BUSQUEDA);
        let ArchivoIncompleto { esperados, obtenidos } = entero.fin else { panic!("{nombre}: {:?}", entero.fin) };
        assert_eq!(obtenidos, entero.frames() as u64, "{nombre}");
        for ms in pedidos {
            let c = correr(&mut decodificador::abrir(lector(b.to_vec()), ext).unwrap(), ms);
            assert_eq!((c.frames(), &c.fin), (0, &ArchivoIncompleto { esperados, obtenidos }), "{nombre} a {ms}");
        }
    }
}

/// Si el almacenamiento se pierde a media canción (una tarjeta que se desconecta), es un error de lectura,
/// no un archivo incompleto: DSD, APE y WavPack como los demás. Lo leído antes suena
#[test]
fn perder_el_almacenamiento_es_un_error_de_lectura() {
    struct SePierde(std::io::Cursor<Vec<u8>>, std::sync::Arc<AtomicBool>);
    impl std::io::Read for SePierde {
        fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> {
            // Ya abierto, el último tercio no se puede leer
            let quedan = (self.0.get_ref().len() as u64 * 2 / 3).saturating_sub(self.0.position()) as usize;
            if !self.1.load(std::sync::atomic::Ordering::Relaxed) { return self.0.read(b); }
            if quedan == 0 { return Err(std::io::Error::other("tarjeta fuera")); }
            let n = b.len().min(quedan);
            self.0.read(&mut b[..n])
        }
    }
    impl std::io::Seek for SePierde {
        fn seek(&mut self, p: std::io::SeekFrom) -> std::io::Result<u64> { self.0.seek(p) }
    }
    impl symphonia::core::io::MediaSource for SePierde {
        fn is_seekable(&self) -> bool { true }
        fn byte_len(&self) -> Option<u64> { Some(self.0.get_ref().len() as u64) }
    }
    use crate::dsd::pruebas as dsd;
    let s = dsd::senal(2_822_400, 1.0, [1_000.0, 300.0], 0.3);
    for (ext, bytes) in [("dsf", dsd::dsf(2_822_400, &s)), ("dff", dsd::dff(2_822_400, &s)), ("ape", ape_de_bloques(4).0), ("wv", bytes_de("wavpack24.wv"))] {
        let fuera = std::sync::Arc::new(AtomicBool::new(false));
        let mut a = decodificador::abrir(Box::new(SePierde(std::io::Cursor::new(bytes), fuera.clone())), ext).unwrap();
        fuera.store(true, std::sync::atomic::Ordering::Relaxed);
        let c = correr(&mut a, SIN_BUSQUEDA);
        assert!(matches!(c.fin, decodificador::FinDecodificacion::ErrorLectura(_)), "{ext}: {:?}", c.fin);
        assert!(c.frames() > 0 && (c.frames() as u64) < a.info.duracion_frames.unwrap(), "{ext}: {} frames", c.frames());
    }
}

/// La cabecera de Opus puede traer una ganancia que se aplica siempre, aparte de ReplayGain: con −12 dB en
/// ella, el mismo audio sale 12 dB más bajo (en Ogg y en Matroska). Con 0 dB no se toca
#[test]
fn opus_aplica_la_ganancia_de_su_cabecera() {
    fn crc_ogg(d: &[u8]) -> u32 {
        d.iter().fold(0, |r, x| (0..8).fold(r ^ (*x as u32) << 24, |r, _| if r >> 31 != 0 { r << 1 ^ 0x04c1_1db7 } else { r << 1 }))
    }
    for nombre in ["opus.opus", "opus_mkvmerge.webm"] {
        let mut b = bytes_de(nombre);
        let normal = correr(&mut abrir(nombre), SIN_BUSQUEDA);
        assert_eq!(abrir(nombre).ganancia_cabecera, 1.0);
        let i = b.windows(8).position(|v| v == b"OpusHead").unwrap();
        b[i + 16..i + 18].copy_from_slice(&(-12i16 * 256).to_le_bytes());
        if nombre.ends_with("opus") {
            b[22..26].fill(0);
            let crc = crc_ogg(&b[..28 + b[27] as usize]);
            b[22..26].copy_from_slice(&crc.to_le_bytes());
        }
        let c = correr(&mut decodificador::abrir(lector(b), nombre.rsplit('.').next().unwrap()).unwrap(), SIN_BUSQUEDA);
        let g = 10f64.powf(-12.0 / 20.0);
        assert!(c.salida.len() == normal.salida.len() && c.salida.iter().zip(&normal.salida).all(|(a, b)| *a == b * g), "{nombre}");
    }
}

/// Gapless exacto: sin el retardo ni el relleno del codificador. AAC en MP4 (lista de edición) y Opus en
/// Matroska (de ffmpeg y de mkvmerge) dan justo los frames del original, en su sitio, también al buscar
#[test]
fn gapless_exacto_en_aac_de_mp4_y_opus_de_matroska() {
    use decodificador::FinDecodificacion::FinNormal;
    let original = correr(&mut abrir("fuente16.wav"), SIN_BUSQUEDA);
    for (nombre, retardo) in [("aac_lc.m4a", 1024), ("opus.opus", 312), ("opus.mka", 312), ("opus_mkvmerge.webm", 312), ("opus_sin_cues.webm", 312)] {
        let mut a = abrir(nombre);
        assert_eq!(a.retardo_codificador, Some(retardo), "{nombre}");
        let hz = a.info.frecuencia.unwrap() as usize;
        let c = correr(&mut a, SIN_BUSQUEDA);
        assert_eq!((c.frames(), c.posicion, &c.fin), (hz, hz as u64, &FinNormal), "{nombre}");
        // En su sitio: 440 Hz a la izquierda, en fase con el original (0,1 rad son 1,6 muestras a 44,1 kHz)
        let fase = |x: &[f64], canales: usize, hz: usize| {
            let (mut sen, mut cos) = (0.0, 0.0);
            for i in hz / 4..hz * 3 / 4 {
                let w = 2.0 * std::f64::consts::PI * 440.0 * i as f64 / hz as f64;
                sen += x[i * canales] * w.sin();
                cos += x[i * canales] * w.cos();
            }
            f64::atan2(cos, sen)
        };
        let dif = fase(&c.salida, c.canales, hz) - fase(&original.salida, original.canales, 44_100);
        assert!(dif.abs() < 0.1, "{nombre}: {dif} rad");
        for ms in [0, 100, 500, 900] {
            let b = correr(&mut abrir(nombre), ms);
            // Matroska de ffmpeg redondea al ms sus marcas y el retardo
            let margen = if ["opus.mka", "opus_sin_cues.webm"].contains(&nombre) { 96 } else { 1 };
            assert!(b.frames().abs_diff(hz - hz * ms as usize / 1000) <= margen, "{nombre} a {ms}: {} frames", b.frames());
        }
    }
}
/// Buscar cuando el decodificador ya leyó todo el archivo (los últimos segundos de una canción: va por
/// delante) da lo mismo que recién abierto. En M4A no llegaba más audio, y en CAF y Matroska fallaba
#[test]
fn buscar_con_todo_decodificado_da_lo_mismo_que_recien_abierto() {
    for nombre in ["flac10s.flac", "wavpack16.wv", "ape16.ape", "fuente16.wav", "adpcm_ima.wav", "aiff16.aiff", "alac16.m4a", "alac16.caf", "aac_lc.m4a",
        "fragmentado.m4a", "aac_lc.aac", "vbr_sin_xing_fuerte.mp3", "vorbis6s.ogg", "opus6s.opus", "opus.mka", "flac12s.mka", "flac10s_mkvmerge.mka",
        "aac_mkvmerge.mka", "opus_mkvmerge.webm", "opus_sin_cues.webm", "flac_sin_cues.mka", "pcm44.mka"] {
        let mut a = abrir(nombre);
        let entero = correr(&mut a, SIN_BUSQUEDA);
        for ms in [300, 0, 100] {
            let bien = correr(&mut abrir(nombre), ms);
            let c = correr(&mut a, ms);
            assert!(c.avisos_de("BUSQUEDA_FALLIDA").is_empty(), "{nombre} a {ms}: {:?}", c.avisos);
            assert_eq!((c.frames(), c.posicion, c.ms, &c.fin), (bien.frames(), bien.posicion, bien.ms, &bien.fin), "{nombre} a {ms}");
            assert!(c.frames() > entero.frames() / 2, "{nombre} a {ms}: {} frames", c.frames());
        }
    }
}

/// Un Matroska sin índice solo sabe buscar hacia adelante: para volver atrás se reabre. Antes sonaba lo
/// de después como si fuera lo pedido
#[test]
fn matroska_sin_indice_puede_volver_atras() {
    let entero = correr(&mut abrir("flac_sin_cues.mka"), SIN_BUSQUEDA);
    // Se decodifican 0,5 s y se pide volver a 0,1 s
    let mut a = abrir("flac_sin_cues.mka");
    decodificador::predecodificar(&mut a, 22_050, &AtomicBool::new(false), || true);
    a.preludio = None;
    let c = correr(&mut a, 100);
    assert_eq!((c.ms, c.frames()), (Some(100), 44_100 - 4_410));
    assert!(c.salida[..] == entero.salida[4_410 * entero.canales..]);
}

/// Archivos recortados sin recodificar: la duración es la que queda, y buscar cae en su sitio. Un FLAC
/// conserva la numeración del original (la búsqueda caía segundos antes); un Ogg trae al principio un
/// trozo que hay que descartar (caía tarde)
#[test]
fn recortado_sin_recodificar_busca_en_su_sitio() {
    let flac = bytes_de("flac10s.flac");
    let mut inicio = 4;
    loop {
        let ultimo = flac[inicio] & 0x80 != 0;
        inicio += 4 + u32::from_be_bytes([0, flac[inicio + 1], flac[inicio + 2], flac[inicio + 3]]) as usize;
        if ultimo { break; }
    }
    let bloque_30 = (inicio..flac.len() - 5).find(|&i| flac[i..i + 2] == [0xff, 0xf8] && flac[i + 4] == 30).unwrap();
    let recortado = [&flac[..inicio], &flac[bloque_30..]].concat();
    for (nombre, b, ext) in [("flac", recortado, "flac"), ("vorbis", bytes_de("vorbis_recortado.ogg"), "ogg"), ("opus", bytes_de("opus_recortado.opus"), "opus")] {
        let mut a = abrir_bytes(b.clone(), ext);
        let hz = a.info.frecuencia.unwrap() as usize;
        // En Opus la duración declarada cuenta el retardo del codificador
        let quitados = if nombre == "opus" { a.retardo_codificador.unwrap() as u64 } else { 0 };
        let c = correr(&mut a, SIN_BUSQUEDA);
        assert_eq!(a.info.duracion_frames.map(|d| d - quitados), Some(c.frames() as u64), "{nombre}: la duración");
        if nombre == "flac" {
            assert_eq!(c.frames(), 441_000 - 30 * 4_608);
        }
        for ms in (0..3_000).step_by(250) {
            let d = correr(&mut abrir_bytes(b.clone(), ext), ms);
            assert_eq!((d.frames(), d.ms), (c.frames() - ms as usize * hz / 1000, Some(ms)), "{nombre} a {ms}");
            if nombre == "flac" {
                assert!(d.salida[..] == c.salida[ms as usize * hz / 1000 * c.canales..], "{nombre} a {ms}: no es el mismo audio");
            }
        }
    }
}

/// Una descarga a medias suena hasta donde llega y avisa que está incompleta, en cualquier contenedor.
/// MKA, WebM, AIFF, CAF y FLAC en Ogg ni abrían; Vorbis y Opus en Ogg terminaban como si nada
#[test]
fn cortado_suena_hasta_donde_llega_y_avisa() {
    use decodificador::FinDecodificacion::ArchivoIncompleto;
    for (nombre, sin_perdida) in [("flac12s.mka", true), ("flac10s_mkvmerge.mka", true), ("opus.mka", false), ("pcm44.mka", true),
        ("aiff16.aiff", true), ("aiff24.aiff", true), ("pcm16.caf", true), ("flac.ogg", true), ("vorbis6s.ogg", false), ("opus6s.opus", false),
        ("fuente16.wav", true), ("flac10s.flac", true)] {
        let entero = correr(&mut abrir(nombre), SIN_BUSQUEDA);
        let b = bytes_de(nombre);
        let ext = nombre.rsplit('.').next().unwrap();
        for por_ciento in [30, 60, 95] {
            // La duración de Matroska va redondeada: que falten menos de 100 ms no se nota (estos duran 1 y 1,5 s)
            if por_ciento == 95 && ["opus.mka", "pcm44.mka"].contains(&nombre) { continue; }
            // En los pequeños, el 30 % puede ser casi todo cabeceras
            if por_ciento == 30 && b.len() < 100_000 { continue; }
            let corte = b[..b.len() * por_ciento / 100].to_vec();
            let mut a = decodificador::abrir(lector(corte.clone()), ext).unwrap_or_else(|e| panic!("{nombre} al {por_ciento} %: {}", e.mensaje));
            let c = correr(&mut a, SIN_BUSQUEDA);
            let ArchivoIncompleto { esperados, obtenidos } = c.fin else { panic!("{nombre} al {por_ciento} %: {:?} con {} de {}", c.fin, c.frames(), entero.frames()) };
            assert!(obtenidos == c.frames() as u64 && obtenidos <= esperados, "{nombre} al {por_ciento} %: {obtenidos} de {esperados}, salen {}", c.frames());
            let parte = c.frames() * 100 / entero.frames();
            assert!((por_ciento.saturating_sub(30)..=por_ciento + 6).contains(&parte), "{nombre} al {por_ciento} %: sale el {parte} %");
            if sin_perdida {
                assert!(c.salida[..] == entero.salida[..c.salida.len()], "{nombre} al {por_ciento} %: no es el mismo audio");
            }
            // También se puede buscar dentro de lo que hay
            let d = correr(&mut decodificador::abrir(lector(corte), ext).unwrap(), 100);
            assert!(c.frames().saturating_sub(d.frames()).abs_diff(a.info.frecuencia.unwrap() as usize / 10) <= 100, "{nombre} al {por_ciento} %: buscar da {} de {}", d.frames(), c.frames());
        }
    }
}

/// Un AAC en Matroska sin índice empieza donde empieza: al revisar si es HE-AAC se leen 8 paquetes, y
/// Symphonia no podía volver atrás (se perdían ~160 ms del principio)
#[test]
fn aac_en_matroska_sin_indice_no_pierde_el_principio() {
    let con = correr(&mut abrir("aac_con_cues.mka"), SIN_BUSQUEDA);
    let sin = correr(&mut abrir("aac_sin_cues.mka"), SIN_BUSQUEDA);
    assert_eq!((sin.frames(), sin.posicion, &sin.fin), (con.frames(), con.posicion, &con.fin));
    assert!(sin.salida == con.salida, "no es el mismo audio");
    // Y se puede volver al principio después
    let c = correr(&mut abrir("aac_sin_cues.mka"), 0);
    assert_eq!((c.ms, c.frames()), (Some(0), con.frames()));
}

/// La duración de un MP3 VBR sin Xing sale de contar sus frames, no de los primeros
#[test]
fn mp3_vbr_sin_xing_dice_lo_que_dura() {
    for nombre in ["vbr_sin_xing_fuerte.mp3", "vbr_sin_xing_silencio.mp3"] {
        assert_eq!(abrir(nombre).info.duracion_ms, Some(7_053), "{nombre}");
    }
}

/// Buscar en un ms absurdo (lo que quiera mandar quien llame a nativeBuscar) no desborda las cuentas en
/// frames: es ir más allá del final. (Sin optimizar, un desborde es un pánico)
#[test]
fn buscar_un_ms_enorme_no_desborda() {
    use decodificador::FinDecodificacion::FinNormal;
    let f = 2_822_400;
    let dsf = crate::dsd::pruebas::dsf(f, &crate::dsd::pruebas::senal(f, 0.1, [1_000.0, 2_000.0], 0.5));
    for ms in [u64::MAX / 2, u64::MAX - 1, u64::MAX / 44_100, u32::MAX as u64 * 1000] {
        for nombre in ["ape16.ape", "wavpack16.wv", "aac_lc.m4a", "fragmentado.m4a", "opus.opus", "opus.mka", "flac10s.flac", "fuente16.wav", "corto.mp3", "aac_lc.aac", "alac16.caf", "vorbis.ogg"] {
            let c = correr(&mut abrir(nombre), ms);
            // (APE se queda en el último frame)
            assert_eq!((&c.fin, c.frames() <= 1), (&FinNormal, true), "{nombre} a {ms}: {} frames, {:?}", c.frames(), c.avisos);
        }
        let c = correr(&mut abrir_bytes(dsf.clone(), "dsf"), ms);
        assert_eq!((&c.fin, c.frames() <= 1), (&FinNormal, true), "dsf a {ms}: {} frames", c.frames());
    }
}

/// Un M4A por fragmentos no dice cuánto dura, pero su lista de edición trae el retardo del codificador:
/// también se quita (parche 13 de Symphonia). Antes empezaba con 1024 frames de más
#[test]
fn m4a_fragmentado_sin_el_retardo_del_codificador() {
    let normal = correr(&mut abrir("aac_lc.m4a"), SIN_BUSQUEDA);
    let mut a = abrir("fragmentado_con_retardo.m4a");
    assert_eq!((a.retardo_codificador, a.relleno_codificador, a.info.duracion_frames, a.frames_totales()), (Some(1024), None, None, None));
    let partes = correr(&mut a, SIN_BUSQUEDA);
    assert_eq!(partes.fin, decodificador::FinDecodificacion::FinNormal);
    // El relleno del final no se sabe: como mucho un paquete de más
    assert!((normal.frames()..=normal.frames() + 1024).contains(&partes.frames()), "{} frames", partes.frames());
    assert!(partes.salida[..normal.salida.len()] == normal.salida[..], "no es el mismo audio desde el principio");
    // Al buscar, en el mismo sitio
    for ms in [0, 100, 500] {
        let (n, p) = (correr(&mut abrir("aac_lc.m4a"), ms), correr(&mut abrir("fragmentado_con_retardo.m4a"), ms));
        assert_eq!(p.frames() - n.frames(), partes.frames() - normal.frames(), "a {ms} ms");
        // (el decodificador rellena algunas bandas con ruido propio, que tras buscar es otro)
        let peor = n.salida.iter().zip(&p.salida).map(|(x, y)| (x - y).abs()).fold(0.0, f64::max);
        assert!(peor < 1e-3, "a {ms} ms: difiere en {peor}");
    }
}

/// El mismo, si no declara el retardo en ningún lado: se quita el mínimo de un AAC-LC, un paquete, y empieza
/// donde el original. En un M4A normal que no lo declara no se supone nada
#[test]
fn m4a_fragmentado_que_no_declara_el_retardo() {
    let normal = correr(&mut abrir("aac_lc.m4a"), SIN_BUSQUEDA);
    let mut a = abrir("fragmentado.m4a");
    assert_eq!((a.retardo_codificador, a.relleno_codificador, a.retardo_supuesto), (Some(1024), None, true));
    assert_eq!(crate::sesion::datos_gapless(&a)["metadatos_gapless"], "SUPUESTOS_AAC");
    let partes = correr(&mut a, SIN_BUSQUEDA);
    assert_eq!((partes.frames(), &partes.fin), (46_080 - 1024, &decodificador::FinDecodificacion::FinNormal));
    // Los dos salen de fuente16.wav con el mismo codificador: el mismo audio desde el primer frame
    let peor = normal.salida.iter().zip(&partes.salida).map(|(x, y)| (x - y).abs()).fold(0.0, f64::max);
    assert!(peor < 1e-3, "difiere en {peor}");
    for nombre in ["fragmentado_con_retardo.m4a", "aac_lc.m4a", "alac16.m4a"] {
        assert!(!abrir(nombre).retardo_supuesto, "{nombre}");
    }
}

/// 0.24.0: buscar en un códec con pérdida da lo mismo que llegar ahí sonando. El decodificador necesita lo
/// anterior: sin ello los primeros 20 a 80 ms salían con un error del tamaño de la señal
#[test]
fn buscar_con_perdida_suena_igual_que_llegar_sonando() {
    for (nombre, tolera) in [("aac_lc.m4a", 1e-3), ("fragmentado_con_retardo.m4a", 1e-3), ("aac_lc.aac", 1e-3), ("aac_lc_22050.aac", 1e-3),
        ("vbr_sin_xing_fuerte.mp3", 0.0), ("vbr_sin_xing_silencio.mp3", 0.0), ("vorbis6s.ogg", 0.0), ("opus6s.opus", 1e-3), ("opus.opus", 1e-3)] {
        let mut a = abrir(nombre);
        let hz = a.info.frecuencia.unwrap() as usize;
        let entero = correr(&mut a, SIN_BUSQUEDA);
        for ms in [0, 50, 130, 300, 500, 700, 950] {
            let c = correr(&mut abrir(nombre), ms as u64);
            let resto = &entero.salida[ms * hz / 1000 * entero.canales..];
            assert_eq!((c.salida.len(), &c.fin), (resto.len(), &entero.fin), "{nombre} a {ms}");
            assert!(c.ms.unwrap().abs_diff(ms as u64) <= 1, "{nombre} a {ms}: {:?}", c.ms);
            let peor = c.salida.iter().zip(resto).map(|(x, y)| (x - y).abs()).fold(0.0, f64::max);
            assert!(peor <= tolera, "{nombre} a {ms}: difiere en {peor}");
        }
    }
}

// ---------- 0.28.0: un WavPack dañado se nota ----------

/// Lo que avisa el decodificador de un archivo, hasta el final: (frames, avisos de daño, contados)
fn danos_de(bytes: Vec<u8>, ext: &str, buscar_ms: Option<u64>) -> (u64, Vec<String>, u64) {
    let mut a = abrir_bytes(bytes, ext);
    let m = Metricas::nuevas();
    let buscar = AtomicU64::new(buscar_ms.unwrap_or(SIN_BUSQUEDA));
    let (mut frames, mut avisos) = (0u64, Vec::new());
    decodificador::decodificar(&mut a, &m, &AtomicBool::new(false), &buscar, |e| {
        if let Entrega::Audio(x, c) = e { frames += (x.len() / c) as u64; }
        true
    }, |c, _, t| if c == crate::codigo::PAQUETE_DANADO { avisos.push(t) });
    (frames, avisos, m.paquetes_danados.load(std::sync::atomic::Ordering::Relaxed))
}

#[test]
fn wavpack_danado_avisa_y_sigue() {
    let bueno = std::fs::read(ruta("wavpack16.wv")).unwrap();
    assert_eq!(danos_de(bueno.clone(), "wv", None), (44_100, vec![], 0), "sano: sin avisos");
    assert_eq!(danos_de(bueno.clone(), "wv", Some(500)).1, Vec::<String>::new(), "buscar en uno sano tampoco avisa");
    let mut malo = bueno;
    let k = malo.len() * 6 / 10;
    malo[k..k + 40].iter_mut().for_each(|b| *b ^= 0x5a);
    let (frames, avisos, contados) = danos_de(malo, "wv", None);
    assert_eq!(frames, 44_100, "sigue sonando hasta el final");
    assert!(!avisos.is_empty() && contados >= 1, "{avisos:?}, {contados}");
    assert!(avisos[0].starts_with("Bloque dañado cerca de"), "{avisos:?}");
}

// ---------- 0.29.0: WavPack DSD ----------

/// Los bytes de audio de un DFF de las pruebas: lo que va dentro de un WavPack DSD
fn bytes_de_dff(dff: &[u8]) -> &[u8] {
    let (cab, _) = crate::dsd::cabecera_dff(&mut std::io::Cursor::new(dff.to_vec())).unwrap_or_else(|e| panic!("{}", e.mensaje));
    &dff[cab.datos as usize..][..(cab.bits_canal / 8) as usize * cab.canales]
}

/// WavPack guarda el DSD sin pérdida: suena igual que el DFF original, muestra por muestra, con cualquiera de
/// sus dos compresiones, con los ajustes de DSD y también al buscar
#[test]
fn wavpack_dsd_suena_igual_que_el_original() {
    for (f, segundos) in [(2_822_400u32, 0.4), (5_644_800, 0.2), (3_072_000, 0.2)] {
        let dff = crate::dsd::pruebas::dff(f, &crate::dsd::pruebas::senal(f, segundos, [1_000.0, 2_000.0], 0.4));
        let (esperado, _) = decodificar(&mut abrir_bytes(dff.clone(), "dff"));
        for alto in [false, true] {
            let wv = crate::propios::pruebas::wavpack_dsd(f, 2, bytes_de_dff(&dff), alto);
            assert!(wv.len() < bytes_de_dff(&dff).len(), "{f} alto={alto}: comprime");
            let mut a = abrir_bytes(wv.clone(), "wv");
            assert_eq!((a.info.codec.as_deref(), a.info.bits, a.info.contenedor.as_deref()), (Some("DSD"), Some(1), Some("WV")));
            assert_eq!(a.info.frecuencia, Some(crate::dsd::salida_de(f).unwrap().0));
            assert!(a.info.decodificador.starts_with("libwavpack 5.6.0 + DSD"), "{}", a.info.decodificador);
            assert_eq!(a.diagnostico_apertura.as_ref().unwrap()["tasa"], crate::dsd::nombre_dsd(f));
            let (x, c) = decodificar(&mut a);
            assert_eq!((c, x.len()), (2, esperado.len()), "{f} alto={alto}");
            assert!(x == esperado, "{f} alto={alto}: distinto del DFF");
            assert_eq!(danos_de(wv.clone(), "wv", None), ((esperado.len() / 2) as u64, vec![], 0), "sano: sin avisos");
            for ms in [150, 20, 0] {
                let mut a = abrir_bytes(wv.clone(), "wv");
                let r = correr(&mut a, ms);
                let desde = (ms * a.info.frecuencia.unwrap() as u64 / 1000) as usize * 2;
                assert!(r.salida == esperado[desde..], "{f} alto={alto} a {ms} ms");
            }
        }
        // Los ajustes de la conversión también valen
        let o = crate::dsd::OpcionesDsd { ligero: true, en_f32: true };
        let wv = crate::propios::pruebas::wavpack_dsd(f, 2, bytes_de_dff(&dff), false);
        let con = |b: Vec<u8>, e: &str| decodificar(&mut decodificador::abrir_con(lector(b), e, o).unwrap_or_else(|x| panic!("{}", x.mensaje))).0;
        assert!(con(wv, "wv") == con(dff, "dff"), "{f}: DSD ligero en f32");
    }
}

#[test]
fn wavpack_dsd_mono_y_5_1() {
    let f = 2_822_400;
    let bits = crate::dsd::pruebas::senal(f, 0.1, [1_000.0, 2_000.0], 0.4);
    for canales in [1usize, 6] {
        let dff = crate::dsd::pruebas::dff(f, &(0..canales).map(|c| bits[c % 2].clone()).collect::<Vec<_>>());
        let mut a = abrir_bytes(crate::propios::pruebas::wavpack_dsd(f, canales, bytes_de_dff(&dff), true), "wv");
        assert_eq!(a.info.posiciones_canales.as_deref().map(|p| p.split(' ').count()), Some(canales));
        assert!(decodificar(&mut a).0 == decodificar(&mut abrir_bytes(dff, "dff")).0, "{canales} canales");
    }
}

/// Dañado sigue hasta el final y avisa; cortado suena hasta donde llega y lo dice. Con sus metadatos, y con
/// los extremos para un gapless entre pistas DSD
#[test]
fn wavpack_dsd_danado_cortado_y_metadatos() {
    let f = 2_822_400;
    let dff = crate::dsd::pruebas::dff(f, &crate::dsd::pruebas::senal(f, 2.0, [1_000.0, 2_000.0], 0.4));
    let bueno = crate::propios::pruebas::wavpack_dsd(f, 2, bytes_de_dff(&dff), false);
    let mut malo = bueno.clone();
    let k = malo.len() * 6 / 10;
    malo[k..k + 40].iter_mut().for_each(|b| *b ^= 0x5a);
    let (frames, avisos, contados) = danos_de(malo, "wv", None);
    assert_eq!(frames, 705_600, "sigue sonando hasta el final");
    assert!(!avisos.is_empty() && contados >= 1, "{avisos:?}, {contados}");

    let (frames, fin) = frames_y_fin(bueno[..bueno.len() / 2].to_vec(), "wv");
    assert!(matches!(fin, decodificador::FinDecodificacion::ArchivoIncompleto { esperados: 705_600, .. }), "{fin:?}");
    assert!((176_400..=360_000).contains(&frames), "la mitad del archivo: {frames} frames");

    let m = crate::metadatos::leer(lector(bueno.clone()), "wv");
    assert_eq!((m.codec.as_deref(), m.frecuencia, m.canales, m.bits, m.duracion_ms), (Some("DSD"), Some(352_800), Some(2), Some(1), Some(2_000)));
    let (mut p, _) = crate::propios::abrir(crate::propios::Tipo::WavPack, lector(bueno)).unwrap_or_else(|e| panic!("{}", e.mensaje));
    assert!(p.empalme().is_some());
}

/// Uno cortado conserva sus etiquetas, que van delante del audio
#[test]
fn matroska_cortado_conserva_sus_etiquetas() {
    let bytes = bytes_de("etiquetas.mka");
    let leer = |b: &[u8]| crate::metadatos::leer(Box::new(std::io::Cursor::new(b.to_vec())), "mka");
    let entero = leer(&bytes);
    // ffmpeg no dice de qué nivel son: el artista salía como el del disco, y del título, el álbum y los números no había nada
    let m = &entero;
    assert_eq!((m.titulo.as_deref(), m.artista.as_deref(), m.album.as_deref()), (Some("Tímida, santa y peligrosa"), Some("Artista Ñ"), Some("Álbum de prueba")));
    assert_eq!((m.artista_album.as_deref(), m.pista, m.disco, m.anio.as_deref(), m.genero.as_deref()), (Some("Varios"), Some(3), Some(2), Some("2024"), Some("Bolero")));
    assert!(m.imagen.as_ref().is_some_and(|i| i.starts_with(&[0xff, 0xd8])));
    assert_eq!(entero.duracion_ms, Some(12_000));
    assert_eq!(leer(&bytes[..bytes.len() * 2 / 3]), entero);
}

/// Un disco entero en un FLAC, con su hoja en la etiqueta CUESHEET: la app la recibe tal como está
#[test]
fn la_hoja_que_va_dentro_de_un_flac() {
    let bytes = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/pruebas/metadatos/cue.flac")).unwrap();
    let m = crate::metadatos::leer(lector(bytes), "flac");
    let cue = m.cue.as_deref().unwrap();
    assert!(cue.starts_with("PERFORMER \"Ana\"\n") && cue.contains("\n    TITLE \"La otra canción\"\n    INDEX 01 00:01:00"), "{cue}");
    assert_eq!(serde_json::to_value(&m).unwrap()["cue"], cue);
    // Lo normal es que no traiga: entonces no se escribe
    let sin = crate::metadatos::leer(lector(bytes_de("flac24.flac")), "flac");
    assert!(serde_json::to_value(&sin).unwrap().get("cue").is_none());
}

/// ffmpeg, al copiar un archivo con portada, la deja como una pista de video de una sola imagen
#[test]
fn matroska_con_la_portada_en_una_pista() {
    let bytes = bytes_de("portada_en_pista.mka");
    let m = crate::metadatos::leer(lector(bytes.clone()), "mka");
    assert_eq!((m.titulo.as_deref(), m.artista.as_deref(), m.album.as_deref(), m.artista_album.as_deref(), m.pista),
        (Some("Song"), Some("Singer"), Some("Album"), None, Some(3)));
    assert!(m.portada && !m.sin_audio);
    let imagen = m.imagen.unwrap();
    assert!(imagen.starts_with(&[0xff, 0xd8]));
    assert_eq!(crate::metadatos::portada(lector(bytes), "mka"), Some(imagen));
}

/// Algunos programas ponen una etiqueta ID3 delante de cualquier archivo: el Matroska no abría, y el MP4 abría sin sonar
#[test]
fn una_id3_delante_no_estorba_a_matroska_ni_a_mp4() {
    let titulo = "Canción de prueba";
    let mut texto = vec![3u8]; // UTF-8
    texto.extend(titulo.as_bytes());
    let mut marco = b"TIT2".to_vec();
    marco.extend((texto.len() as u32).to_be_bytes());
    marco.extend([0, 0]);
    marco.extend(texto);
    marco.resize(400, 0); // relleno, como lo dejan
    let mut etiqueta = b"ID3\x03\x00\x00\x00\x00".to_vec();
    etiqueta.extend([(marco.len() >> 7) as u8, (marco.len() & 0x7f) as u8]);
    etiqueta.extend(marco);

    for nombre in ["flac12s.mka", "etiquetas.mka", "opus_mkvmerge.webm", "aac_lc.m4a", "alac16.m4a", "cinco1.mp4"] {
        let ext = nombre.rsplit('.').next().unwrap();
        let limpio = bytes_de(nombre);
        let con_id3 = [&etiqueta[..], &limpio].concat();
        let suena = |b: &[u8], ms: Option<u64>| {
            let mut a = decodificador::abrir(lector(b.to_vec()), ext).unwrap_or_else(|e| panic!("{nombre}: {} {}", e.codigo, e.mensaje));
            let (mut v, mut en) = (Vec::new(), None);
            decodificador::avanzar(&mut a, u64::MAX, ms, &Metricas::nuevas(), &AtomicBool::new(false), |e| match e {
                Entrega::Audio(m, _) => v.extend_from_slice(m),
                Entrega::Busqueda { ms, .. } => en = Some(ms),
                _ => {}
            }, |_, _, _| {});
            (a.info.duracion_ms, en, v)
        };
        for ms in [None, Some(0), Some(300)] {
            let (esperado, dado) = (suena(&limpio, ms), suena(&con_id3, ms));
            assert!(!esperado.2.is_empty(), "{nombre}");
            assert!(dado == esperado, "{nombre} desde {ms:?}: {:?} {:?} {} muestras, y debían ser {:?} {:?} {}",
                dado.0, dado.1, dado.2.len(), esperado.0, esperado.1, esperado.2.len());
        }
        // Las etiquetas del archivo mandan; la de delante solo completa
        let leer = |b: &[u8]| crate::metadatos::leer(Box::new(std::io::Cursor::new(b.to_vec())), ext);
        let (antes, ahora) = (leer(&limpio), leer(&con_id3));
        assert_eq!(ahora.titulo, antes.titulo.clone().or(Some(titulo.into())), "{nombre}");
        assert_eq!((ahora.artista_album, ahora.genero, ahora.duracion_ms, ahora.codec), (antes.artista_album, antes.genero, antes.duracion_ms, antes.codec), "{nombre}");
    }
}

// ---------- 0.34.0 ----------

/// La frecuencia de un MP4 no llega a 96 kHz: FFmpeg escribe 0, y otros la mitad. La dice la configuración del AAC
#[test]
fn m4a_de_96_khz() {
    let ceros = bytes_de("aac_96khz.m4a");
    let en = ceros.windows(4).position(|w| w == b"mp4a").unwrap() + 28;
    assert_eq!(ceros[en..en + 4], [0; 4]);
    let mut mitad = ceros.clone();
    mitad[en..en + 2].copy_from_slice(&48_000u16.to_be_bytes());
    for bytes in [ceros, mitad] {
        let mut a = abrir_bytes(bytes.clone(), "m4a");
        assert_eq!((a.info.frecuencia, a.frames_totales()), (Some(96_000), Some(48_000)));
        let c = correr(&mut a, SIN_BUSQUEDA);
        assert_eq!((c.frames(), &c.fin), (48_000, &decodificador::FinDecodificacion::FinNormal));
        assert!((tono(&c.salida, 1, 0, 96_000).0 - 440.0).abs() < 5.0);
        let b = correr(&mut abrir_bytes(bytes, "m4a"), 250);
        assert_eq!((b.ms, b.frames()), (Some(250), 24_000));
    }
}

/// Con los canales juntos, la diferencia de dos de 32 bits pide 33: sonaba ruido a todo volumen
#[test]
fn flac_de_32_bits_con_los_canales_juntos() {
    for nombre in ["mid_side_32.flac", "left_side_32.flac", "right_side_32.flac"] {
        let mut a = decodificador::abrir_para_analizar(lector(bytes_de(nombre)), "flac").unwrap();
        assert!(a.info.decodificador.starts_with("Nepantla Codecs"), "{}", a.info.decodificador);
        assert_eq!((a.info.bits, a.info.canales), (Some(32), Some(2)));
        let c = correr(&mut a, SIN_BUSQUEDA);
        assert_eq!((c.frames(), c.danados, a.suma_coincide()), (4_410, 0, Some(true)), "{nombre}");
        // Un bloque dañado: no pasa por bueno
        let mut malo = bytes_de(nombre);
        let en = malo.len() / 2;
        malo[en] ^= 0x10;
        let mut a = decodificador::abrir_para_analizar(lector(malo), "flac").unwrap();
        correr(&mut a, SIN_BUSQUEDA);
        assert_ne!(a.suma_coincide(), Some(true));
    }
    assert!(abrir("flac24.flac").info.decodificador.starts_with("Symphonia"));
}

/// Un WAV como RF64: los tamaños del archivo y del audio van aparte, en 64 bits
fn rf64(wav: &[u8]) -> Vec<u8> {
    let datos = wav.windows(4).position(|w| w == b"data").unwrap();
    let audio = u32::from_le_bytes(wav[datos + 4..datos + 8].try_into().unwrap()) as u64;
    let mut v = b"RF64\xff\xff\xff\xffWAVEds64\x1c\0\0\0".to_vec();
    v.extend([wav.len() as u64 + 28, audio, 0].map(u64::to_le_bytes).concat());
    v.extend([0; 4]);
    v.extend(&wav[12..datos + 4]);
    v.extend([0xff; 4]);
    v.extend(&wav[datos + 8..]);
    v
}

#[test]
fn wav_en_rf64() {
    for nombre in ["fuente16.wav", "fuente24.wav"] {
        let wav = correr(&mut abrir(nombre), SIN_BUSQUEDA);
        let bytes = rf64(&bytes_de(nombre));
        for (bytes, ext) in [(bytes.clone(), "wav"), (bytes.clone(), ""), ([b"BW64", &bytes[4..]].concat(), "wav")] {
            let mut a = abrir_bytes(bytes.clone(), ext);
            assert_eq!((a.info.contenedor.as_deref(), a.info.duracion_frames), (Some("WAV"), Some(wav.frames() as u64)));
            let c = correr(&mut a, SIN_BUSQUEDA);
            assert!(c.salida == wav.salida && c.fin == decodificador::FinDecodificacion::FinNormal, "{nombre}");
            let b = correr(&mut abrir_bytes(bytes, ext), 500);
            assert!(b.salida == wav.salida[wav.salida.len() - b.salida.len()..] && b.ms == Some(500));
        }
        let c = correr(&mut abrir_bytes(bytes[..bytes.len() / 2].to_vec(), "wav"), SIN_BUSQUEDA);
        assert!(matches!(c.fin, decodificador::FinDecodificacion::ArchivoIncompleto { .. }) && c.salida == wav.salida[..c.salida.len()]);
    }
    // Sus etiquetas, que van después del audio
    let id3 = [&b"ID3\x03\0\0\0\0\0\x16TIT2\0\0\0\x0c\0\0\0T\xedtulo RF64"[..]].concat();
    let bytes = [&rf64(&bytes_de("fuente16.wav"))[..], b"id3 ", &(id3.len() as u32).to_le_bytes(), &id3].concat();
    let m = crate::metadatos::leer(lector(bytes), "wav");
    assert_eq!((m.titulo.as_deref(), m.codec.as_deref()), (Some("Título RF64"), Some("pcm_s16le")));
}

/// Donde empieza cada canción de un Ogg con varias
fn canciones(bytes: &[u8]) -> Vec<Vec<u8>> {
    let mut inicios: Vec<usize> = (0..bytes.len() - 6).filter(|i| bytes[*i..].starts_with(b"OggS\0\x02")).collect();
    inicios.push(bytes.len());
    inicios.windows(2).map(|w| bytes[w[0]..w[1]].to_vec()).collect()
}

#[test]
fn ogg_con_varias_canciones_suena_entero() {
    for (nombre, frecuencia) in [("tres_canciones.ogg", 44_100), ("tres_canciones.opus", 48_000)] {
        let ext = nombre.rsplit('.').next().unwrap();
        let bytes = bytes_de(nombre);
        let partes = canciones(&bytes);
        assert_eq!(partes.len(), 3);
        let sueltas: Vec<f64> = partes.iter().flat_map(|p| correr(&mut abrir_bytes(p.clone(), ext), SIN_BUSQUEDA).salida).collect();
        assert_eq!(sueltas.len(), frecuencia * 9 / 2);
        let mut a = abrir(nombre);
        // La de Opus cuenta lo que agrega el codificador al principio
        let agregado = if ext == "opus" { 312 } else { 0 };
        assert_eq!(a.info.duracion_frames, Some(sueltas.len() as u64 + agregado), "{nombre}");
        let c = correr(&mut a, SIN_BUSQUEDA);
        assert!(c.salida == sueltas && c.fin == decodificador::FinDecodificacion::FinNormal, "{nombre}");
        // Dentro de cada una, justo donde cambian, y en lo que se decodifica antes de lo pedido
        for ms in [0, 500, 990, 1_000, 1_010, 1_100, 2_000, 2_990, 3_000, 3_150, 4_400] {
            let b = correr(&mut abrir(nombre), ms);
            let desde = ms as usize * frecuencia / 1_000;
            assert_eq!((b.ms, b.frames()), (Some(ms), sueltas.len() - desde), "{nombre}: {ms}");
            // Con pérdida, lo primero tras buscar no es idéntico
            let peor = b.salida.iter().zip(&sueltas[desde..]).map(|(x, y)| (x - y).abs()).fold(0.0, f64::max);
            assert!(peor < 0.01, "{nombre}: {ms} ({peor})");
        }
        // Cortado en la última
        let c = correr(&mut abrir_bytes(bytes[..bytes.len() - partes[2].len() / 2].to_vec(), ext), SIN_BUSQUEDA);
        assert!(matches!(c.fin, decodificador::FinDecodificacion::ArchivoIncompleto { .. }) && c.frames() >= 3 * frecuencia, "{nombre}: {:?}", c.fin); // a la última no le queda ni una página
    }
}

/// Si una es distinta de la primera, se pasa a su formato: antes la música acababa ahí
#[test]
fn ogg_con_canciones_de_distinto_formato() {
    use decodificador::FinDecodificacion::{ArchivoIncompleto, FinNormal};
    let (vorbis, opus) = (canciones(&bytes_de("tres_canciones.ogg")), canciones(&bytes_de("tres_canciones.opus")));
    let (cinco1, flac) = (bytes_de("cinco1_acoplado.ogg"), bytes_de("flac.ogg"));
    let suelta = |b: &[u8]| correr(&mut abrir_bytes(b.to_vec(), "ogg"), SIN_BUSQUEDA);

    // Otro códec y otra frecuencia, en los dos sentidos: 440, 880 y 660 Hz
    for (partes, f) in [([&vorbis[0], &opus[1], &vorbis[2]], 44_100), ([&opus[0], &vorbis[1], &opus[2]], 48_000)] {
        let bytes = [&partes[0][..], partes[1], partes[2]].concat();
        let mut a = abrir_bytes(bytes.clone(), "ogg");
        assert_eq!((a.info.frecuencia, a.info.duracion_ms.map(|ms| ms / 10)), (Some(f as u32), Some(450)));
        let c = correr(&mut a, SIN_BUSQUEDA);
        assert_eq!((c.canales, c.frames(), &c.fin, c.danados), (1, f * 9 / 2, &FinNormal, 0));
        // Las que son como la primera, idénticas a sueltas
        assert!(c.salida[..f] == suelta(partes[0]).salida[..] && c.salida[3 * f..] == suelta(partes[2]).salida[..]);
        for (desde, hasta, tono_hz) in [(0, f, 440.0), (f, 3 * f, 880.0), (3 * f, f * 9 / 2, 660.0)] {
            let (hz, _) = tono(&c.salida[desde..hasta], 1, 0, f as u32);
            assert!((hz - tono_hz).abs() < 3.0, "{hz} por {tono_hz}");
        }
        // Un salto a la convertida da lo mismo que sin saltar
        for ms in [500, 990, 1_000, 1_010, 1_100, 1_730, 2_000, 2_900, 2_990, 3_000, 3_150, 4_400] {
            let b = correr(&mut abrir_bytes(bytes.clone(), "ogg"), ms);
            let desde = ms as usize * f / 1_000;
            assert_eq!((b.ms, b.frames(), &b.fin), (Some(ms), c.frames() - desde, &FinNormal), "{ms}");
            let peor = b.salida.iter().zip(&c.salida[desde..]).map(|(x, y)| (x - y).abs()).fold(0.0, f64::max);
            assert!(peor < 0.01, "{ms} ({peor})");
        }
    }
    // Cortado en la convertida: suena hasta ahí, y se dice
    let c = suelta(&[&vorbis[0][..], &flac[..flac.len() / 2]].concat());
    assert!(matches!(c.fin, ArchivoIncompleto { .. }) && c.frames() > 44_100 + 20_000, "{:?} {}", c.fin, c.frames());

    // De 5.1 a mono: la mezcla a estéreo de siempre, y el promedio
    let c = suelta(&[&vorbis[0][..], &cinco1].concat());
    let de_5_1 = suelta(&cinco1);
    let mut estereo = Vec::new();
    crate::contratos::Downmix::para(&abrir("cinco1_acoplado.ogg").posiciones).aplicar(&de_5_1.salida, &mut estereo);
    let mono: Vec<f64> = estereo.chunks_exact(2).map(|p| (p[0] + p[1]) / 2.0).collect();
    assert_eq!((c.canales, c.frames()), (1, 44_100 + de_5_1.frames()));
    assert!(c.salida[44_100..] == mono);
    // De mono a 5.1: adelante, y los demás en silencio
    let c = suelta(&[&cinco1[..], &vorbis[0]].concat());
    let de_mono = suelta(&vorbis[0]);
    assert_eq!((c.canales, c.frames()), (6, de_5_1.frames() + 44_100));
    assert!(c.salida[de_5_1.salida.len()..].chunks_exact(6).zip(&de_mono.salida).all(|(f, m)| f == [*m, *m, 0.0, 0.0, 0.0, 0.0]));
    // De mono a 48 kHz a 5.1 a 44.1: los seis canales pasan por el filtro
    let c = suelta(&[&cinco1[..], &opus[0]].concat());
    assert_eq!((c.canales, c.frames()), (6, de_5_1.frames() + 44_100));
    // Uno sin pérdida con otro que sí
    let c = suelta(&[&flac[..], &opus[1]].concat());
    assert_eq!((c.frames(), c.fin), (suelta(&flac).frames() + 2 * 44_100, FinNormal));
    // Dañado al azar: ni se cierra ni se queda
    let sano = [&vorbis[0][..], &opus[1], &cinco1].concat();
    let mut azar = 0x2545_f491u32;
    for _ in 0..60 {
        let mut malo = sano.clone();
        for _ in 0..8 {
            azar ^= azar << 13;
            azar ^= azar >> 17;
            azar ^= azar << 5;
            let en = azar as usize % malo.len();
            malo[en] ^= 1 << (azar >> 29);
        }
        if let Ok(mut a) = decodificador::abrir(lector(malo), "ogg") {
            assert!(correr(&mut a, (azar % 4_000) as u64).frames() < 10 * 44_100);
        }
    }
}

/// Una canción que no se puede leer se salta, sea la que sea, y se dice. Antes la música acababa ahí, o no abría
#[test]
fn ogg_con_una_cancion_que_no_se_puede_leer() {
    use decodificador::FinDecodificacion::FinNormal;
    let partes = canciones(&bytes_de("tres_canciones.ogg"));
    // Su cabecera ya no dice de qué códec es
    let mala = |p: &[u8]| {
        let mut p = p.to_vec();
        p[29] ^= 0x5a;
        let largo = 27 + p[26] as usize + p[27..27 + p[26] as usize].iter().map(|x| *x as usize).sum::<usize>();
        p[22..26].fill(0);
        let suma = p[..largo].iter().fold(0u32, |c, b| (0..8).fold(c ^ (*b as u32) << 24, |c, _| c << 1 ^ (c >> 31) * 0x04c1_1db7));
        p[22..26].copy_from_slice(&suma.to_le_bytes());
        p
    };
    let suelta = |p: &[u8]| correr(&mut abrir_bytes(p.to_vec(), "ogg"), SIN_BUSQUEDA).salida;
    let analizar = |b: &[u8]| {
        let fuente = Box::new(std::io::Cursor::new(b.to_vec()));
        crate::analisis::analizar(fuente, "ogg", &std::sync::atomic::AtomicBool::new(false), &|| false).unwrap()
    };
    for malas in [&[0][..], &[1], &[2], &[0, 1], &[1, 2], &[0, 2]] {
        let bytes: Vec<u8> = (0..3).flat_map(|i| if malas.contains(&i) { mala(&partes[i]) } else { partes[i].clone() }).collect();
        let buenas: Vec<f64> = (0..3).filter(|i| !malas.contains(i)).flat_map(|i| suelta(&partes[i])).collect();
        let mut a = abrir_bytes(bytes.clone(), "ogg");
        assert_eq!(a.info.duracion_frames, Some(buenas.len() as u64), "{malas:?}");
        let c = correr(&mut a, SIN_BUSQUEDA);
        assert!(c.salida == buenas, "{malas:?}: {} por {}", c.salida.len(), buenas.len());
        assert_eq!((&c.fin, c.danados), (&FinNormal, malas.len() as u64), "{malas:?}");
        let b = correr(&mut abrir_bytes(bytes.clone(), "ogg"), 300);
        assert_eq!(b.salida.len(), buenas.len() - 13_230, "{malas:?}");
        let i = analizar(&bytes);
        assert!(i.estado == crate::analisis::EstadoArchivo::Danado && i.motivo.is_some() && i.lufs.is_some(), "{malas:?}");
    }
    // Ninguna: el error de la primera
    let e = decodificador::abrir(lector(partes.iter().flat_map(|p| mala(p)).collect()), "ogg").err().unwrap();
    assert!(!e.mensaje.is_empty());

    // Un video en medio: suena lo suyo, y las marcas de su imagen no cuentan
    let video = suelta(&bytes_de("con_video.ogv"));
    let c = correr(&mut abrir_bytes([&partes[0][..], &bytes_de("con_video.ogv"), &partes[2]].concat(), "ogg"), SIN_BUSQUEDA);
    let (primera, ultima) = (suelta(&partes[0]), suelta(&partes[2]));
    assert_eq!((c.salida.len(), &c.fin, c.danados), (primera.len() + video.len() + ultima.len(), &FinNormal, 0));
    assert!(c.salida[primera.len() + video.len()..] == ultima[..]);
}

/// Lo que se graba de una radio empieza a media canción, con la marca que llevaba, y acaba en medio de otra, sin su página final
#[test]
fn ogg_grabado_de_la_radio() {
    let paginas = |b: &[u8]| -> Vec<Vec<u8>> {
        let (mut v, mut i) = (Vec::new(), 0);
        while i < b.len() {
            let n = b[i + 26] as usize;
            let largo = 27 + n + b[i + 27..i + 27 + n].iter().map(|x| *x as usize).sum::<usize>();
            v.push(b[i..i + largo].to_vec());
            i += largo;
        }
        v
    };
    // Sin las primeras páginas con audio, o sin la última
    let a_medias = |nombre: &str| {
        let (cabecera, audio): (Vec<_>, Vec<_>) = paginas(&bytes_de(nombre)).into_iter().partition(|p| p[6..14] == [0; 8]);
        ([&cabecera[..], &audio[audio.len() / 2..]].concat().concat(), [&cabecera[..], &audio[..audio.len() - 1]].concat().concat())
    };
    let suelta = |b: &[u8]| correr(&mut abrir_bytes(b.to_vec(), "ogg"), SIN_BUSQUEDA);
    let entera = canciones(&bytes_de("tres_canciones.ogg")).remove(1);
    let archivos: Vec<_> = ["vorbis6s.ogg", "opus6s.opus", "flac.ogg"].into_iter().map(|n| (n, a_medias(n))).collect();
    for (nombre, (empezada, _)) in &archivos {
        let primera = suelta(empezada);
        assert!(primera.frames() > 20_000, "{nombre}");
        // El mismo archivo dos veces no: llevaría el mismo número de serie, y así no se distinguen
        for (otra, (_, sin_final)) in archivos.iter().filter(|(otra, _)| otra != nombre) {
            let ultima = suelta(sin_final);
            let bytes = [&empezada[..], &entera, sin_final].concat();
            let mut a = abrir_bytes(bytes.clone(), "ogg");
            let c = correr(&mut a, SIN_BUSQUEDA);
            // Sin hueco ni nada de menos, a la frecuencia de la primera
            let f = a.info.frecuencia.unwrap() as usize;
            let f_ultima = abrir_bytes(sin_final.clone(), "ogg").info.frecuencia.unwrap() as usize;
            let esperados = primera.frames() + 2 * f + ultima.frames() * f / f_ultima;
            assert!(c.frames().abs_diff(esperados) <= 2, "{nombre} y {otra}: {} por {esperados}", c.frames());
            assert!(c.salida[..primera.salida.len()] == primera.salida[..], "{nombre} y {otra}");
            assert!(matches!(c.fin, decodificador::FinDecodificacion::ArchivoIncompleto { .. }), "{nombre} y {otra}: {:?}", c.fin);
        }
    }
}

#[test]
fn mp3_pegados_suenan_todos() {
    let uno = std::fs::read(ruta("../tono-lame.mp3")).unwrap();
    let suelto = correr(&mut abrir_bytes(uno.clone(), "mp3"), SIN_BUSQUEDA);
    let n = suelto.salida.len();
    let etiqueta = b"ID3\x03\0\0\0\0\0\x0a\0\0\0\0\0\0\0\0\0\0";
    for bytes in [[&uno[..], &uno, &uno].concat(), [&uno[..], etiqueta, &uno, etiqueta, &uno].concat()] {
        let mut a = abrir_bytes(bytes.clone(), "mp3");
        let c = correr(&mut a, SIN_BUSQUEDA);
        assert_eq!(c.fin, decodificador::FinDecodificacion::FinNormal);
        // Entre dos queda lo que agregó el codificador: menos de 60 ms
        let hueco = (c.salida.len() - 3 * n) / 2;
        assert!(hueco < 60 * 48 * c.canales, "{hueco}");
        assert!(c.salida[..n] == suelto.salida[..] && a.info.duracion_ms.unwrap() > 2_900 * n as u64 / c.canales as u64 / a.info.frecuencia.unwrap() as u64);
        // En la segunda, a un frame exacto a cualquier frecuencia
        let ms = a.info.duracion_ms.unwrap() / 200 * 100;
        let b = correr(&mut abrir_bytes(bytes, "mp3"), ms);
        let desde = c.salida.len() - b.salida.len();
        assert!(b.ms == Some(ms) && b.salida.iter().zip(&c.salida[desde..]).all(|(x, y)| (x - y).abs() < 1e-3));
    }
}

/// Lo que se dice de las muestras sale del códec, no solo de cuántos bits tienen: 32 pueden ser en flotante, y las de 8 van sin signo
#[test]
fn matroska_con_pcm_en_flotante_y_de_8_bits() {
    for (nombre, formato, bits) in [("f32_corto.mka", "FLOTANTE_32", 32), ("u8_corto.mka", "SIN_SIGNO_8", 8)] {
        let mut a = abrir(nombre);
        assert_eq!((a.info.formato_muestra.as_deref(), a.info.bits), (Some(formato), Some(bits)), "{nombre}");
        let c = correr(&mut a, SIN_BUSQUEDA);
        let (hz, _) = tono(&c.salida, 1, 0, 8_000);
        assert!(c.frames() == 1_600 && (hz - 440.0).abs() < 3.0, "{nombre}: {} {hz}", c.frames());
    }
}

/// 65 536, que en 16 bits son ninguno: el error de un archivo sin audio que se pueda leer
#[test]
fn matroska_con_canales_imposibles() {
    // Uno de tres bytes, en el sitio de la profundidad de bits que va detrás
    let mut flac = bytes_de("flac10s_mkvmerge.mka");
    let en = flac.windows(5).position(|w| w[..2] == [0x9f, 0x81] && w[3..] == [0x62, 0x64]).unwrap();
    flac[en..en + 7].copy_from_slice(&[0x9f, 0x83, 1, 0, 0, 0xec, 0x80]);
    let e = decodificador::abrir(lector(flac), "mka").err().expect("no abre");
    assert!(["CODEC_NO_SOPORTADO", "SIN_PISTA_DE_AUDIO"].contains(&e.codigo), "{} {}", e.codigo, e.mensaje);
}

/// Si cambian de frecuencia o de canales, se pasan a los de la primera, como en un Ogg: antes solo sonaba la primera, y como si
/// estuviera completa
#[test]
fn mp3_pegados_de_distinto_formato() {
    use decodificador::FinDecodificacion::FinNormal;
    let (estereo, mono, a_48) = (bytes_de("pegado_estereo.mp3"), bytes_de("pegado_mono.mp3"), bytes_de("pegado_48.mp3"));
    let suelta = |b: &[u8]| {
        let mut a = abrir_bytes(b.to_vec(), "mp3");
        let c = correr(&mut a, SIN_BUSQUEDA);
        (c.salida, c.canales, a.info.frecuencia.unwrap() as usize)
    };
    let etiqueta = b"ID3\x03\0\0\0\0\0\x16TIT2\0\0\0\x0c\0\0\0T\xedtulo RF64";
    for (partes, hz) in [([&estereo, &mono, &estereo], [440.0, 880.0, 440.0]), ([&mono, &estereo, &mono], [880.0, 440.0, 880.0]),
        ([&estereo, &a_48, &mono], [440.0, 660.0, 880.0]), ([&a_48, &estereo, &a_48], [660.0, 440.0, 660.0])] {
        for con_etiqueta in [false, true] {
            let bytes: Vec<u8> = partes.iter().flat_map(|p| [if con_etiqueta { &etiqueta[..] } else { &[] }, p].concat()).collect();
            let mut a = abrir_bytes(bytes.clone(), "mp3");
            let (primera, canales, f) = suelta(partes[0]);
            assert_eq!((a.info.codec.as_deref(), a.info.canales, a.info.frecuencia), (Some("mp3"), Some(canales as u16), Some(f as u32)));
            let c = correr(&mut a, SIN_BUSQUEDA);
            assert_eq!((&c.fin, c.danados, c.canales), (&FinNormal, 0, canales));
            assert!(c.salida[..primera.len()] == primera[..]);
            // Cada una dura lo suyo, y suena a lo suyo: ni más grave ni más agudo
            let mut en = 0;
            for (p, hz) in partes.iter().zip(hz) {
                let (muestras, sus_canales, su_f) = suelta(p);
                let dura = (muestras.len() / sus_canales * f + su_f / 2) / su_f;
                let (oido, fuerza) = tono(&c.salida[en * canales..(en + dura) * canales], canales, 0, f as u32);
                assert!((oido - hz).abs() < 5.0 && fuerza > 0.02, "{oido} por {hz} ({fuerza})");
                en += dura;
            }
            assert!(c.frames().abs_diff(en) <= 2, "{} por {en}", c.frames());
            assert!(a.info.duracion_ms.unwrap().abs_diff((en * 1000 / f) as u64) <= 1);
            for ms in [0, 700, 1_490, 1_510, 1_700, 2_400, 3_100, 4_000] {
                let b = correr(&mut abrir_bytes(bytes.clone(), "mp3"), ms);
                let desde = ms as usize * f / 1000;
                assert_eq!((b.ms, b.frames(), &b.fin), (Some(ms), c.frames() - desde, &FinNormal), "{ms}");
                let peor = b.salida.iter().zip(&c.salida[desde * canales..]).map(|(x, y)| (x - y).abs()).fold(0.0, f64::max);
                assert!(peor < 0.01, "{ms} ({peor})");
            }
            let titulo = crate::metadatos::leer(lector(bytes), "mp3").titulo;
            assert_eq!(titulo.is_some(), con_etiqueta);
        }
    }
}

/// Un grupo que dice medir 0: la búsqueda se quedaba en un ciclo sin fin, y no sonaba nada
#[test]
fn matroska_con_un_grupo_de_tamano_cero() {
    let sano = correr(&mut abrir("flac_sin_cues.mka"), SIN_BUSQUEDA);
    let mut bytes = bytes_de("flac_sin_cues.mka");
    bytes[505..508].copy_from_slice(&[0x20, 0, 0]);
    assert!(correr(&mut abrir_bytes(bytes.clone(), "mka"), SIN_BUSQUEDA).salida == sano.salida);
    for ms in [0, 500, 900, 1_000] {
        let (b, s) = (correr(&mut abrir_bytes(bytes.clone(), "mka"), ms), correr(&mut abrir("flac_sin_cues.mka"), ms));
        assert!(b.salida == s.salida && b.ms == s.ms, "{ms}");
    }
}

// ---------- Emisiones en vivo (radio por internet) ----------

fn abrir_en_vivo(bytes: Vec<u8>, extension: &str) -> Abierto {
    let lector = Box::new(crate::en_vivo::EnVivo::nuevo(std::io::Cursor::new(bytes)));
    decodificador::abrir(lector, extension).unwrap_or_else(|e| panic!("en vivo, .{extension} no abrió: {} {}", e.codigo, e.mensaje))
}

/// Sin poder saltar ni saber cuánto mide, sale lo mismo que del archivo
#[test]
fn en_vivo_suena_lo_mismo_que_el_archivo() {
    for nombre in ["corto.mp3", "aac_lc.aac", "vorbis6s.ogg", "opus6s.opus", "flac10s.flac", "flac.ogg"] {
        let bytes = std::fs::read(ruta(nombre)).unwrap();
        // La extensión sale del tipo que dice la estación, que puede no decirlo
        for extension in [nombre.rsplit('.').next().unwrap(), ""] {
            let mut a = abrir_en_vivo(bytes.clone(), extension);
            let (vivo, canales) = decodificar(&mut a);
            let (archivo, c, b) = todo(nombre);
            assert_eq!((canales, a.info.frecuencia), (c, b.info.frecuencia), "{nombre}");
            let distinta = vivo.iter().zip(&archivo).position(|(x, y)| x != y);
            assert_eq!((vivo.len(), distinta), (archivo.len(), None), "{nombre} como «{extension}»");
        }
    }
}

/// Se entra a media canción: lo primero que llega es el final de una trama
#[test]
fn en_vivo_se_entra_a_media_trama() {
    for (nombre, corte) in [("vbr_sin_xing_fuerte.mp3", 5_001), ("aac_lc.aac", 1_777)] {
        let bytes = std::fs::read(ruta(nombre)).unwrap()[corte..].to_vec();
        let mut a = abrir_en_vivo(bytes, nombre.rsplit('.').next().unwrap());
        let (m, canales) = decodificar(&mut a);
        assert!(m.len() / canales > a.info.frecuencia.unwrap() as usize / 2, "{nombre}: {} frames", m.len() / canales);
        assert!(m.iter().any(|x| x.abs() > 0.01), "{nombre}: en silencio");
    }
}

/// HE-AAC, que es lo que más usan las estaciones: se miran sus tramas y se vuelve al principio sin poder saltar
#[test]
fn en_vivo_el_he_aac_va_al_decodificador_del_sistema() {
    use crate::aac_sistema::pruebas::{con, valor, Simulacion};
    let bytes = std::fs::read(ruta("he_aac_implicito.aac")).unwrap();
    con(Simulacion { veces: 2, ..Default::default() }, || {
        let mut a = abrir_en_vivo(bytes, "aac");
        assert_eq!((a.info.frecuencia, a.info.canales), (Some(44_100), Some(2)));
        let (m, _) = decodificar(&mut a);
        assert_eq!(m[0], valor(0), "empieza en la primera");
        assert!(m.len() >= 2 * 2048 * 6);
    });
}

/// Las estaciones en Ogg mandan un archivo tras otro. Termina con el primero y la app vuelve a conectar: antes, con otra
/// numeración, no sonaba nada más
#[test]
fn en_vivo_otra_cancion_de_un_ogg_es_el_final() {
    for (nombre, solo) in [("tres_canciones.ogg", "vorbis"), ("tres_canciones.opus", "opus")] {
        let mut a = abrir_en_vivo(std::fs::read(ruta(nombre)).unwrap(), "ogg");
        assert!(a.info.codec.as_deref().is_some_and(|c| c.contains(solo)), "{:?}", a.info.codec);
        let (m, _) = decodificar(&mut a);
        let (entero, _, _) = todo(nombre);
        assert!(!m.is_empty() && m.len() < entero.len(), "{nombre}: {} de {}", m.len(), entero.len());
        assert!(m == entero[..m.len()], "{nombre}: la primera es la misma");
    }
}

/// Lo que llega no es audio (una página web, basura): un error, sin quedarse leyendo
#[test]
fn en_vivo_lo_que_no_es_audio_da_error() {
    let basura: Vec<u8> = (0..3_000_000u32).map(|i| (i.wrapping_mul(2_654_435_761) >> 13) as u8 & 0x7f).collect();
    for bytes in [b"<html><body>404</body></html>".repeat(50), basura, Vec::new()] {
        let r = decodificador::abrir(Box::new(crate::en_vivo::EnVivo::nuevo(std::io::Cursor::new(bytes))), "mp3");
        assert!(r.is_err());
    }
}

/// Un almacenamiento que deja de leer cuando se le dice
struct SeDesconecta(std::io::Cursor<Vec<u8>>, std::sync::Arc<AtomicBool>);
impl std::io::Read for SeDesconecta {
    fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> {
        if self.1.load(std::sync::atomic::Ordering::Relaxed) { Err(std::io::Error::other("sin almacenamiento")) } else { self.0.read(b) }
    }
}
impl std::io::Seek for SeDesconecta {
    fn seek(&mut self, p: std::io::SeekFrom) -> std::io::Result<u64> { self.0.seek(p) }
}
impl symphonia::core::io::MediaSource for SeDesconecta {
    fn is_seekable(&self) -> bool { true }
    fn byte_len(&self) -> Option<u64> { Some(self.0.get_ref().len() as u64) }
}

/// WavPack de `segundos`, de 16 o 24 bits o con DSD
fn wavpack_largo(que: &str, segundos: usize) -> Vec<u8> {
    let ruido = |i: usize| (i as u32).wrapping_mul(2_654_435_761).rotate_left(9);
    match que {
        "dsd" => crate::propios::pruebas::wavpack_dsd(2_822_400, 2, &(0..2 * 352_800 * segundos).map(|i| ruido(i) as u8).collect::<Vec<_>>(), false),
        _ => {
            let bits = if que == "16" { 16 } else { 24 };
            crate::propios::pruebas::wavpack_pcm(44_100, 2, bits, (0..2 * 44_100 * segundos).map(|i| ruido(i) as i32 >> (33 - bits)).collect())
        }
    }
}

/// Se corta por la mitad y, sonando cerca del principio, se busca casi al final: lo que sigue es lo mismo que había donde se oía
#[test]
fn wavpack_cortado_buscar_donde_falta_sigue_donde_se_oia() {
    use std::sync::atomic::Ordering::Relaxed;
    for que in ["16", "24", "dsd"] {
        let entero = wavpack_largo(que, 6);
        let sano = correr(&mut abrir_bytes(entero.clone(), "wv"), SIN_BUSQUEDA).salida;
        let mut a = abrir_bytes(entero[..entero.len() / 2].to_vec(), "wv");
        let destino = a.info.duracion_ms.unwrap() * 95 / 100;
        let (m, parar, buscar) = (Metricas::nuevas(), AtomicBool::new(false), AtomicU64::new(SIN_BUSQUEDA));
        let (mut marca, mut despues, mut avisos) = (None, Vec::new(), Vec::new());
        let mut pedida = false;
        let fin = decodificador::decodificar(&mut a, &m, &parar, &buscar, |e| {
            match e {
                Entrega::Audio(x, _) if marca.is_some() => despues.extend_from_slice(x),
                Entrega::Audio(..) if !pedida => { pedida = true; buscar.store(destino, Relaxed) }
                Entrega::Busqueda { frame, .. } => marca = Some(frame),
                _ => {}
            }
            true
        }, |c, _, _| avisos.push(c));
        let desde = marca.expect("se avisa dónde sigue") as usize * 2;
        assert!(avisos.contains(&crate::diagnostico::eventos::codigo::BUSQUEDA_FALLIDA), "{que}: {avisos:?}");
        assert!(despues.len() > sano.len() / 3, "{que}: siguen {} de {} muestras", despues.len(), sano.len());
        // En DSD, los filtros gastan el final del corte con silencio
        let n = despues.len() - if que == "dsd" { 4_000 } else { 0 };
        let distinta = despues[..n].iter().zip(&sano[desde..]).position(|(x, y)| x != y);
        assert_eq!(distinta, None, "{que}: de {n} muestras, desde la {desde}");
        assert!(matches!(fin, decodificador::FinDecodificacion::ArchivoIncompleto { .. }), "{que}: {fin:?}");
    }
}

/// El almacenamiento se va a media canción: buscar lo dice, nada se cierra y, si vuelve, se puede seguir
#[test]
fn wavpack_sin_almacenamiento_buscar_da_error_de_lectura() {
    use std::sync::atomic::Ordering::Relaxed;
    for que in ["16", "dsd"] {
        let bytes = wavpack_largo(que, 4);
        let se_fue = std::sync::Arc::new(AtomicBool::new(false));
        let fuente = Box::new(SeDesconecta(std::io::Cursor::new(bytes), se_fue.clone()));
        let (mut f, d) = crate::propios::abrir(crate::propios::Tipo::WavPack, fuente).map_err(|e| e.mensaje).unwrap();
        let mut v = Vec::new();
        assert_eq!(f.siguiente(&mut v), Ok(true));
        let principio = v.clone();
        se_fue.store(true, Relaxed);
        let lejos = d.duracion_frames.unwrap() * 3 / 4;
        for _ in 0..3 {
            assert!(f.buscar(lejos).unwrap_err().contains("sin almacenamiento"), "{que}");
            assert!(f.siguiente(&mut v).unwrap_err().contains("sin almacenamiento") && f.error_de_lectura(), "{que}");
            assert_eq!(f.danos_nuevos(), 0);
        }
        se_fue.store(false, Relaxed);
        assert_eq!(f.buscar(0), Ok(0));
        assert_eq!(f.siguiente(&mut v), Ok(true));
        assert!(v == principio, "{que}: al volver, suena desde ahí");
    }
}
