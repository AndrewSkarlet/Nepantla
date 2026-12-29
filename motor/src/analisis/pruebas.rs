use super::*;
use crate::pruebas_formatos::{lector, ruta};

fn informe(bytes: Vec<u8>, ext: &str) -> InformeArchivo {
    analizar(lector(bytes), ext, &AtomicBool::new(false), &|| false).unwrap_or_else(|e| panic!("{ext}: {} {}", e.codigo, e.mensaje))
}

fn archivo(nombre: &str) -> Vec<u8> {
    std::fs::read(ruta(nombre)).unwrap()
}

fn danar(nombre: &str, en: f64) -> Vec<u8> {
    let mut v = archivo(nombre);
    let k = (v.len() as f64 * en) as usize;
    v[k..k + 40].iter_mut().for_each(|b| *b ^= 0x5a);
    v
}

/// WAV de 16 bits, estéreo
pub fn wav(frecuencia: u32, m: &[i16]) -> Vec<u8> {
    let datos: Vec<u8> = m.iter().flat_map(|x| x.to_le_bytes()).collect();
    let mut v = b"RIFF".to_vec();
    v.extend((36 + datos.len() as u32).to_le_bytes());
    v.extend(b"WAVEfmt \x10\0\0\0\x01\0\x02\0");
    v.extend(frecuencia.to_le_bytes());
    v.extend((frecuencia * 4).to_le_bytes());
    v.extend(b"\x04\0\x10\0data");
    v.extend((datos.len() as u32).to_le_bytes());
    v.extend(datos);
    v
}

/// Los archivos sanos de todos los formatos no se dan por dañados. Falta alac16.caf: ffmpeg cuenta su último
/// paquete como lleno, y en 1 s eso pasa de la tolerancia del 0.5 % (en una canción de más de 19 s, no)
#[test]
fn los_sanos_estan_bien() {
    for n in ["flac10s.flac", "flac24.flac", "flac.ogg", "flac12s.mka", "flac10s_mkvmerge.mka", "flac_sin_cues.mka", "cinco1.flac", "corto.mp3", "vbr_sin_xing_fuerte.mp3", "aac_lc.m4a",
        "aac_lc.aac", "fragmentado.m4a", "alac16.m4a", "alac24.m4a", "pcm16.caf", "vorbis6s.ogg", "opus6s.opus", "opus.mka", "ape16.ape", "ape24.ape", "ape_insane.ape",
        "wavpack16.wv", "wavpack24.wv", "fuente16.wav", "aiff24.aiff"] {
        let i = informe(archivo(n), n.rsplit('.').next().unwrap());
        assert_eq!((i.estado, i.motivo, i.danos, i.parcial), (EstadoArchivo::Bien, None, 0, false), "{n}: {:?}", i.detalles);
        // La sonoridad necesita un bloque de 400 ms (flac24.flac dura 200)
        assert_eq!(i.lufs.is_some(), i.duracion_ms.unwrap() >= 400, "{n}: {i:?}");
        assert!(i.pico_real.is_some() && i.duracion_ms.unwrap() >= 200, "{n}: {i:?}");
        // El MP3 «fuerte» pasa de verdad de 0 dBFS
        assert_eq!(i.muestras_recortadas.unwrap() > 0, n.contains("fuerte"), "{n}: {i:?}");
    }
}

#[test]
fn los_danados_dicen_por_que() {
    for (n, detalle) in [("flac10s.flac", "Datos dañados en"), ("vorbis6s.ogg", "Datos dañados en"), ("wavpack16.wv", "Bloque dañado cerca de"), ("aac_lc.m4a", "Paquete dañado")] {
        let i = informe(danar(n, 0.6), n.rsplit('.').next().unwrap());
        assert_eq!((i.estado, i.motivo), (EstadoArchivo::Danado, Some(MotivoDano::DatosDanados)), "{n}");
        assert!(i.danos > 0 && i.detalles[0].contains(detalle), "{n}: {:?}", i.detalles);
        assert!(!i.parcial && i.lufs.is_some(), "{n}: el resto se mide");
    }
    let bueno = archivo("flac10s.flac");
    let i = informe(bueno[..bueno.len() / 2].to_vec(), "flac");
    assert_eq!((i.estado, i.motivo, i.parcial), (EstadoArchivo::Danado, Some(MotivoDano::Incompleto), true));
    assert!(i.detalles.last().unwrap().starts_with("Se corta en"), "{:?}", i.detalles);
    // Solo quedan las cabeceras de un APE: nada que decodificar
    let i = informe(danar("ape16.ape", 0.6), "ape");
    assert_eq!((i.estado, i.motivo), (EstadoArchivo::Danado, Some(MotivoDano::NoSeDecodifica)));
    let i = informe(archivo("fuente16.wav")[..30].to_vec(), "wav");
    assert_eq!((i.estado, i.motivo, i.lufs), (EstadoArchivo::Danado, Some(MotivoDano::NoAbre), None));
}

/// Un FLAC cuyos bloques se leen bien, pero cuyo audio no es el que se guardó
#[test]
fn el_md5_del_flac_descubre_otro_audio() {
    for n in ["flac10s.flac", "flac24.flac"] {
        let mut v = archivo(n);
        // STREAMINFO: 4 + 4 bytes y el MD5 al final de sus 34
        let md5 = 8 + 18;
        assert!(v[md5..md5 + 16].iter().any(|b| *b != 0), "{n} trae MD5");
        v[md5] ^= 1;
        let i = informe(v.clone(), "flac");
        assert_eq!((i.estado, i.motivo, i.danos), (EstadoArchivo::Danado, Some(MotivoDano::SumaDistinta), 0), "{n}");
        assert!(!i.parcial && i.pico_real.is_some());
        // Muchos codificadores lo dejan en ceros: no hay con qué comparar
        v[md5..md5 + 16].fill(0);
        assert_eq!(informe(v, "flac").estado, EstadoArchivo::Bien, "{n} sin MD5");
    }
}

#[test]
fn lo_que_core_no_lee_no_esta_danado() {
    for (bytes, ext) in [(std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/pruebas/tono_truehd.mka")).unwrap(), "mka"), (vec![7u8; 5_000], "xyz")] {
        let i = informe(bytes, ext);
        assert_eq!((i.estado, i.motivo), (EstadoArchivo::NoCompatible, None), "{:?}", i.detalles);
    }
}

/// La portada animada de un disco (cover.mp4) no es una canción ni está dañada. Con audio, sí es una canción
#[test]
fn un_video_sin_audio_no_esta_danado() {
    for n in ["video_sin_audio.mp4", "video_sin_audio.webm"] {
        let ext = n.rsplit('.').next().unwrap();
        let i = informe(archivo(n), ext);
        assert_eq!((i.estado, i.motivo), (EstadoArchivo::NoCompatible, None), "{n}: {:?}", i.detalles);
        assert!(crate::metadatos::leer(lector(archivo(n)), ext).sin_audio, "{n}");
    }
    let i = informe(archivo("video_con_audio.mp4"), "mp4");
    assert_eq!((i.estado, i.motivo), (EstadoArchivo::Bien, None), "{:?}", i.detalles);
    for (n, ext) in [("video_con_audio.mp4", "mp4"), ("aac_lc.m4a", "m4a"), ("opus_mkvmerge.webm", "webm"), ("flac10s.flac", "flac")] {
        assert!(!crate::metadatos::leer(lector(archivo(n)), ext).sin_audio, "{n}");
    }
    // Un códec de audio que Core no lee sigue siendo audio; y de un video cortado antes de su índice no se sabe
    let truehd = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/pruebas/tono_truehd.mka")).unwrap();
    assert!(!crate::metadatos::leer(lector(truehd), "mka").sin_audio);
    let cortado = archivo("video_sin_audio.mp4")[..600].to_vec();
    assert!(!crate::metadatos::leer(lector(cortado), "mp4").sin_audio);
}

/// Si falla el almacenamiento no se dice nada del archivo: se intenta otro día
#[test]
fn un_error_de_lectura_no_es_un_archivo_danado() {
    struct Falla(std::io::Cursor<Vec<u8>>, u64);
    impl std::io::Read for Falla {
        fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> {
            if self.0.position() >= self.1 { Err(std::io::Error::other("tarjeta retirada")) } else { self.0.read(b) }
        }
    }
    impl std::io::Seek for Falla { fn seek(&mut self, p: std::io::SeekFrom) -> std::io::Result<u64> { self.0.seek(p) } }
    impl symphonia::core::io::MediaSource for Falla {
        fn is_seekable(&self) -> bool { true }
        fn byte_len(&self) -> Option<u64> { Some(self.0.get_ref().len() as u64) }
    }
    let v = archivo("flac10s.flac");
    let mitad = v.len() as u64 / 2;
    let e = analizar(Box::new(Falla(std::io::Cursor::new(v), mitad)), "flac", &AtomicBool::new(false), &|| false).unwrap_err();
    assert_eq!(e.codigo, "ERROR_LECTURA");
}

#[test]
fn se_cancela_y_espera() {
    let e = analizar(lector(archivo("flac10s.flac")), "flac", &AtomicBool::new(true), &|| false).unwrap_err();
    assert_eq!(e.codigo, "ANALISIS_CANCELADO");
    // Espera mientras se lo pidan, y cancelarlo lo saca de la espera
    let parar = AtomicBool::new(false);
    let r = std::thread::scope(|s| {
        let h = s.spawn(|| analizar(lector(archivo("flac10s.flac")), "flac", &parar, &|| true));
        std::thread::sleep(Duration::from_millis(600));
        assert!(!h.is_finished());
        parar.store(true, Relaxed);
        h.join().unwrap()
    });
    assert_eq!(r.unwrap_err().codigo, "ANALISIS_CANCELADO");
}

/// Las mismas cifras que el análisis de ReplayGain: la app usa cualquiera de los dos
#[test]
fn la_sonoridad_es_la_de_replaygain() {
    for n in ["flac10s.flac", "opus6s.opus", "wavpack24.wv"] {
        let ext = n.rsplit('.').next().unwrap();
        let a = informe(archivo(n), ext);
        let b = crate::replaygain::analizar(lector(archivo(n)), ext, &AtomicBool::new(false), &|| false).unwrap();
        assert!((a.lufs.unwrap() - b.lufs).abs() < 1e-9, "{n}: {:?} {}", a.lufs, b.lufs);
        assert_eq!((a.pico_real, a.pico_muestra, a.duracion_ms), (Some(b.pico_real), Some(b.pico_muestra), Some(b.duracion_ms)), "{n}");
    }
}

#[test]
fn recorte_y_silencio_en_un_archivo() {
    // Un seno que se sale: se aplana arriba y abajo
    let m: Vec<i16> = (0..44_100 * 4).flat_map(|i| {
        let x = (1.5 * (2.0 * std::f64::consts::PI * 100.0 * i as f64 / 44_100.0).sin() * 32_768.0).clamp(-32_768.0, 32_767.0) as i16;
        [x, 0]
    }).collect();
    let i = informe(wav(44_100, &m), "wav");
    let a_tope = m.iter().filter(|x| **x == i16::MAX || **x == i16::MIN).count() as u64;
    assert!(a_tope > 50_000);
    assert_eq!(i.muestras_recortadas, Some(a_tope));
    let i = informe(wav(44_100, &vec![0; 44_100 * 8]), "wav");
    assert_eq!((i.estado, i.lufs, i.energia, i.rango_dinamico_db, i.muestras_recortadas), (EstadoArchivo::Bien, None, None, None, Some(0)));
}

/// Una canción sencilla: bombo y platillo, bajo y acordes (Am–Dm–Em–Am) al tempo pedido
pub fn cancion(frecuencia: u32, segundos: f64, bpm: f64) -> Vec<i16> {
    let f = frecuencia as f64;
    let golpe = 60.0 / bpm;
    let nota = |n: f64| 440.0 * 2f64.powf((n - 69.0) / 12.0);
    let acordes = [[57.0, 60.0, 64.0], [62.0, 65.0, 69.0], [64.0, 67.0, 71.0], [57.0, 60.0, 64.0]];
    let mut semilla = 1u32;
    (0..(f * segundos) as usize).flat_map(|i| {
        let t = i as f64 / f;
        let onda = |hz: f64| (2.0 * std::f64::consts::PI * hz * t).sin();
        let a = &acordes[(t / (golpe * 4.0)) as usize % 4];
        let (en_golpe, en_medio) = (t % golpe, (t + golpe / 2.0) % golpe);
        let bombo = 0.5 * (-en_golpe * 18.0).exp() * (2.0 * std::f64::consts::PI * 55.0 * en_golpe).sin();
        semilla = semilla.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
        let platillo = 0.12 * (-en_medio * 40.0).exp() * (semilla as f64 / u32::MAX as f64 * 2.0 - 1.0);
        let armonia: f64 = a.iter().map(|n| 0.07 * (onda(nota(*n)) + 0.4 * onda(2.0 * nota(*n)))).sum();
        let bajo = 0.12 * onda(nota(a[0] - 24.0));
        let x = ((bombo + platillo + armonia + bajo) * 32_767.0).round() as i16;
        [x, x]
    }).collect()
}

/// Bits que cambian entre dos huellas comprimidas (0 a 1). Solo para las pruebas
fn diferencia(a: &str, b: &str) -> f64 {
    let (a, b) = (descomprimir(a), descomprimir(b));
    let n = a.len().min(b.len());
    assert!(n > 20 && a.len().abs_diff(b.len()) <= 2, "{} y {}", a.len(), b.len());
    a.iter().zip(&b).map(|(x, y)| (x ^ y).count_ones()).sum::<u32>() as f64 / (32 * n) as f64
}

fn descomprimir(s: &str) -> Vec<u32> {
    let valor = |c: u8| b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".iter().position(|x| *x == c).unwrap() as u32;
    let bytes: Vec<u8> = s.as_bytes().chunks(4).flat_map(|c| {
        let n = c.iter().enumerate().fold(0u32, |n, (i, x)| n | valor(*x) << (18 - 6 * i));
        n.to_be_bytes()[1..c.len()].to_vec()
    }).collect();
    let bits: Vec<bool> = bytes[4..].iter().flat_map(|b| (0..8).map(move |i| b >> i & 1 == 1)).collect();
    let leer = |pos: usize, n: usize| (0..n).map(|i| (bits[pos + i] as u32) << i).sum::<u32>();
    let total = u32::from_be_bytes([0, bytes[1], bytes[2], bytes[3]]) as usize;
    // Primero los saltos de 3 bits (0 = fin del valor), y desde el byte siguiente los sobrantes de 5
    let (mut normales, mut pos, mut ceros) = (Vec::new(), 0, 0);
    while ceros < total {
        let v = leer(pos, 3);
        ceros += (v == 0) as usize;
        normales.push(v);
        pos += 3;
    }
    pos = pos.div_ceil(8) * 8;
    let (mut salida, mut valor, mut bit) = (Vec::new(), 0u32, 0u32);
    for v in normales {
        if v == 0 {
            salida.push(valor ^ salida.last().copied().unwrap_or(0));
            (valor, bit) = (0, 0);
            continue;
        }
        bit += v;
        if v == 7 {
            bit += leer(pos, 5);
            pos += 5;
        }
        valor |= 1 << (bit - 1);
    }
    salida
}

/// Compatible con AcoustID: la de Chromaprint en C (ffmpeg -f chromaprint) de los 30 s de `cancion`
const HUELLA_EN_C: &str = "AQAA3VISKcoTopGP80d3i2iqHp_xPEePz4F_dMePXkce4_KEhxAdfESanXgOV7Vx2De-9GhefPjxJED4Q_xC4YOFi3B-HP6N87CNHz68onzx4xd8Hd9Co9-HN7CaodaDH02NnjmeHH2EN_CJbsqDH02NnjmeHH2EN0i_HN2U439CoclRiznuPEd__HgY-OnxB0eu48eTbYKdQ8c5HulPvIcr-LxwHX6DvviH5_gOhGtmwdegBz5eHT5xmD9-2C4OH_6KHkefC00sHV8Wo_9wo5GPH9_hM7h2_BF63Gjk4_jRnEG_43mE8DiFRv5w_vhFNBWDfj6e5yjx5vAzoT_-oNeRH3fxZBDV4gpiv_BzuMdhuxbOwBVqZcHxHN-R_-inCeLh48QLnzCP08fhlYUPr-hX_Phy9HrguMajDy98Bt2U4w9qozlzXMcv9DV8Bt2U4w9qo3mPa8YvhK_hJ0e3Hf9ToT-aqsfnHM_R43PgH93RB7mPx3jlCU8IUcVHpDnxhYarGyfsG3569MWH_wBCEAFEOWWEKIISQoyAjCHIjENGAQeg0gBAhYRTwBhHoHDAEUCAAMoIKIQiVgEioBCKWAUIEUAYBYgAiCoFlCDUCQkYQ0AIxJRAigABABOKGqWAEmQwZxwUhAsCDAKKICYUUIQZq4gYEBCijFUEESAgAcoIhYCwRBgBAVQIAYSdA0woCogQmjggoAMKEiYMEYQBBYiAQCjCEABEQCAUQ8AIIoBQQjmhjCiCEiWMFApZgwwCSjgABA";

#[test]
fn la_huella_es_la_de_chromaprint() {
    let de = |frecuencia: u32, bpm: f64| informe(wav(frecuencia, &cancion(frecuencia, 30.0, bpm)), "wav").huella.unwrap();
    let nuestra = de(44_100, 120.0);
    let d = diferencia(&nuestra, HUELLA_EN_C);
    assert!(d < 0.03, "contra la de C: {:.3}", d);
    // La misma canción a otra frecuencia (más de 48 kHz se baja antes); otra canción no se parece
    for f in [48_000, 96_000, 192_000] {
        let d = diferencia(&nuestra, &de(f, 120.0));
        assert!(d < 0.05, "{f}: {d:.3}");
    }
    let otra = diferencia(&nuestra, &de(44_100, 97.0));
    assert!(otra > 0.12, "otra canción: {otra:.3}");
    // Menos de 3 s no alcanzan
    assert_eq!(informe(archivo("fuente16.wav"), "wav").huella, None);
}

#[test]
fn bpm_y_tonalidad_de_una_cancion() {
    for (frecuencia, bpm) in [(44_100, 120.0), (96_000, 120.0), (48_000, 97.0)] {
        let i = informe(wav(frecuencia, &cancion(frecuencia, 40.0, bpm)), "wav");
        let dado = i.bpm.unwrap();
        assert!((dado - bpm).abs() < 1.0, "{frecuencia} Hz: {dado} en lugar de {bpm}");
        // La menor, o su relativa: tienen las mismas notas
        assert!(["Am", "C"].contains(&i.tonalidad.as_deref().unwrap()), "{frecuencia} Hz: {:?}", i.tonalidad);
        assert!((0.0..=1.0).contains(&i.bpm_confianza.unwrap()) && (0.0..=1.0).contains(&i.tonalidad_confianza.unwrap()));
        assert_eq!(i.detector, Some("cuiclatl 0.5.0"));
        // El otro es el doble, la mitad, o tres por cada dos
        let veces = i.bpm_otro.unwrap() / dado;
        assert!([2.0, 0.5, 1.5, 2.0 / 3.0].iter().any(|v| (veces / v - 1.0).abs() < 1e-6), "{veces}");
        assert!((0.0..=1.0).contains(&i.bpm_confianza_cuenta.unwrap()));
    }
    // Silencio, y una muy corta
    for m in [vec![0; 44_100 * 2 * 20], cancion(44_100, 5.0, 120.0)] {
        let i = informe(wav(44_100, &m), "wav");
        assert_eq!((i.bpm, i.bpm_otro, i.tonalidad), (None, None, None));
    }
}

#[test]
fn las_etiquetas_del_archivo_van_en_el_informe() {
    let abrir = |n: &str| std::fs::File::open(std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/metadatos").join(n)).unwrap();
    for (n, bpm, tono) in [("musica.flac", 127.98, "Am"), ("musica.m4a", 98.0, "Bb"), ("musica.wv", 88.5, "Am")] {
        let i = analizar_archivo(abrir(n), n.rsplit('.').next().unwrap(), &AtomicBool::new(false), &|| false).unwrap();
        assert_eq!((i.estado, i.bpm_etiqueta, i.tonalidad_etiqueta.as_deref()), (EstadoArchivo::Bien, Some(bpm), Some(tono)), "{n}: {:?}", i.detalles);
        assert!(i.duracion_ms.unwrap() >= 200, "{n}: se decodifica desde el principio");
    }
}

#[test]
fn dsd_se_mide_y_se_nota_si_esta_cortado() {
    let f = 2_822_400;
    let bits = crate::dsd::pruebas::senal(f, 1.0, [1_000.0, 1_000.0], 0.4);
    for (v, ext) in [(crate::dsd::pruebas::dsf(f, &bits), "dsf"), (crate::dsd::pruebas::dff(f, &bits), "dff")] {
        let i = informe(v.clone(), ext);
        assert_eq!((i.estado, i.duracion_ms), (EstadoArchivo::Bien, Some(1_000)), "{ext}: {:?}", i.detalles);
        assert!((i.pico_real.unwrap() - 0.4).abs() < 0.02, "{ext}: {:?}", i.pico_real);
        assert_eq!(i.muestras_recortadas, Some(0));
        let i = informe(v[..v.len() / 2].to_vec(), ext);
        assert_eq!((i.estado, i.motivo, i.parcial), (EstadoArchivo::Danado, Some(MotivoDano::Incompleto), true), "{ext}");
    }
}

// ---------- La calidad ----------

fn a_wav(m: &[f64]) -> Vec<u8> {
    wav(44_100, &m.iter().map(|x| (x * 32_768.0).round().clamp(-32_768.0, 32_767.0) as i16).collect::<Vec<_>>())
}

/// Un MP3 pasado a WAV, sin sus primeras muestras, se reconoce; el mismo ruido sin comprimir, no
#[test]
fn un_mp3_pasado_a_wav_se_nota() {
    let (m, canales, _) = crate::pruebas_formatos::todo("ruido12s_128.mp3");
    assert_eq!(canales, 2);
    let i = informe(a_wav(&m[2 * 1_000..]), "wav");
    let c = i.calidad.unwrap();
    assert_eq!(c.marcas, calidad::MarcasDeCompresion::Mp3);
    assert!(c.corte_hz.is_some_and(|f| (15_500..=17_500).contains(&f)), "{:?}", c.corte_hz);
    // En el propio MP3 no se buscan: ya se sabe
    let i = informe(archivo("ruido12s_128.mp3"), "mp3");
    assert_eq!((i.calidad.unwrap().marcas, i.bits_con_musica, i.suma_md5), (calidad::MarcasDeCompresion::SinBuscar, None, None));
    assert_eq!((i.sin_perdida, i.bits), (Some(false), None));

    let mut azar = 7u32;
    let ruido: Vec<f64> = (0..2 * 44_100 * 12).map(|_| {
        azar = azar.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
        ((azar >> 8) as f64 / 8_388_608.0 - 1.0) * 0.2
    }).collect();
    let c = informe(a_wav(&ruido), "wav").calidad.unwrap();
    assert_eq!((c.marcas, c.corte_hz, c.tonos.len(), c.momentos.len()), (calidad::MarcasDeCompresion::Ninguna, None, 32, 96));
    assert!(c.llega_hz > 21_900);
}

#[test]
fn los_bits_con_musica() {
    let bits = |b: u32, m: &[f64]| { let mut x = medidas::BitsConMusica::nuevo(Some(b)).unwrap(); x.agregar(m); x.terminar() };
    // 16 bits rellenados a 24: los últimos 8 van en cero
    let de_16: Vec<f64> = (-500..500).map(|i| i as f64 / 32_768.0).collect();
    assert_eq!((bits(16, &de_16), bits(24, &de_16), bits(32, &de_16)), (Some(16), Some(16), Some(16)));
    assert_eq!(bits(24, &[0.5, 1.0 / 8_388_608.0]), Some(24));
    assert_eq!(bits(32, &[-1.0, 1.0 / 2_147_483_648.0]), Some(32));
    assert_eq!((bits(16, &[0.0; 9]), bits(16, &[-1.0, 0.5])), (None, Some(2)));
    assert!(medidas::BitsConMusica::nuevo(None).is_none());
    // En los archivos de verdad. Los de 24 bits que hizo ffmpeg con un tono solo llenan 17: lo dicen igual en su propia salida
    for (n, esperado) in [("flac10s.flac", 16), ("fuente16.wav", 16), ("flac24.flac", 17), ("wavpack24.wv", 17), ("ape24.ape", 24), ("alac24.m4a", 17)] {
        assert_eq!(informe(archivo(n), n.rsplit('.').next().unwrap()).bits_con_musica, Some(esperado), "{n}");
    }
}

#[test]
fn la_suma_del_flac_se_dice_en_los_tres_casos() {
    let mut v = archivo("flac10s.flac");
    assert_eq!(informe(v.clone(), "flac").suma_md5, Some(true));
    v[26] ^= 1;
    assert_eq!(informe(v.clone(), "flac").suma_md5, Some(false));
    v[26..42].fill(0);
    assert_eq!(informe(v, "flac").suma_md5, None);
    assert_eq!(informe(archivo("fuente16.wav"), "wav").suma_md5, None);
}
