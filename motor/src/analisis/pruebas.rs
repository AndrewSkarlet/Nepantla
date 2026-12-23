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
    for (bytes, ext) in [(std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/pruebas/tono_ac3.mka")).unwrap(), "mka"), (vec![7u8; 5_000], "xyz")] {
        let i = informe(bytes, ext);
        assert_eq!((i.estado, i.motivo), (EstadoArchivo::NoCompatible, None), "{:?}", i.detalles);
    }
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
