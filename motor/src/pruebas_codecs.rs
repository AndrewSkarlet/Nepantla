//! Pruebas de los formatos que decodifica Nepantla Codecs, con la misma ruta que usa la sesión. Que cada decodificador
//! da las muestras correctas ya lo prueba la librería: aquí se mira lo que pone el motor (reconocer el archivo,
//! canales, duración, buscar, daños y metadatos).

use crate::decodificador::{self, Abierto, FinDecodificacion, SIN_BUSQUEDA};
use crate::pruebas_formatos::{abrir, abrir_bytes, bytes_de, correr, lector, todo, tono};

fn posiciones(a: &Abierto) -> (Option<u16>, Option<&str>) {
    (a.info.canales, a.info.posiciones_canales.as_deref())
}

/// Buscar da lo mismo que decodificar desde el principio, con el margen del ruido al azar que piden algunos códecs
fn busca_en_su_sitio(nombre: &str, margen: f64) {
    let (x, canales, a) = todo(nombre);
    let frecuencia = a.info.frecuencia.unwrap() as u64;
    let largo_ms = (x.len() / canales) as u64 * 1000 / frecuencia;
    for ms in (0..largo_ms).step_by(largo_ms as usize / 14) {
        let c = correr(&mut abrir(nombre), ms);
        let desde = (ms * frecuencia / 1000) as usize * canales;
        assert_eq!((c.salida.len(), c.fin), (x.len() - desde, FinDecodificacion::FinNormal), "{nombre} a {ms} ms");
        assert!(c.ms.is_some_and(|r| r == ms || r + 1 == ms), "{nombre} a {ms} ms: dice {:?}", c.ms); // el ms del frame, hacia abajo
        let lejos = c.salida.iter().zip(&x[desde..]).fold(0f64, |m, (a, b)| m.max((a - b).abs()));
        assert!(lejos <= margen, "{nombre} a {ms} ms: {lejos} de diferencia");
    }
}

#[test]
fn la_version_de_nepantla_codecs_coincide_con_cargo_lock() {
    let lock = include_str!("../Cargo.lock");
    let i = lock.find("name = \"nepantla-codecs\"\n").expect("nepantla-codecs en Cargo.lock");
    let version = lock[i..].lines().nth(1).unwrap().trim_start_matches("version = ").trim_matches('"');
    assert_eq!(crate::codecs::BIBLIOTECA, format!("Nepantla Codecs {version}"));
}

// ---------- AC-3 y E-AC-3 ----------

#[test]
fn ac3_y_eac3_suenan_con_cada_canal_en_su_sitio() {
    for (nombre, codec, frames) in [("cinco1.ac3", "ac3", 96_768), ("cinco1.eac3", "eac3", 49_152), ("cinco1.mp4", "eac3", 49_152)] {
        let (x, canales, a) = todo(nombre);
        assert_eq!((x.len() / canales, a.info.codec.as_deref()), (frames, Some(codec)), "{nombre}");
        assert_eq!((posiciones(&a), a.info.frecuencia), ((Some(6), Some("FL FR FC LFE SL SR")), Some(48_000)), "{nombre}");
        assert_eq!(a.info.duracion_ms, Some(frames as u64 * 1000 / 48_000), "{nombre}");
        assert_eq!((a.info.bits, a.info.formato_muestra.as_deref()), (None, None), "{nombre}: con pérdida");
        assert!(decodificador::codec_con_perdida(codec) && a.info.decodificador.starts_with("Nepantla Codecs"), "{nombre}");
        for (canal, hz) in [300.0, 500.0, 700.0, 50.0, 1100.0, 1500.0].into_iter().enumerate() {
            let (medido, rms) = tono(&x, canales, canal, 48_000);
            assert!((medido - hz).abs() < 3.0 && (rms - 0.1 / 2f64.sqrt()).abs() < 0.002, "{nombre}, canal {canal}: {medido:.1} Hz, {rms:.4}");
        }
    }
}

/// Las mismas tramas dan las mismas muestras vengan de donde vengan
#[test]
fn ac3_suena_igual_suelto_y_en_un_contenedor() {
    let (suelto, canales, _) = todo("tono.ac3");
    let mka = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/pruebas/tono_ac3.mka")).unwrap();
    // Matroska dice que las primeras 256 muestras son del codificador, y suelto no lo dice nadie
    for (nombre, a, quitadas) in [("sin extensión", abrir_bytes(bytes_de("tono.ac3"), ""), 0), ("mka", abrir_bytes(mka, "mka"), 256)] {
        assert_eq!(a.retardo_codificador.unwrap_or(0), quitadas as u32, "{nombre}");
        let (c, esperado) = (correr(&mut { a }, SIN_BUSQUEDA), &suelto[quitadas * canales..]);
        assert_eq!((c.canales, c.salida.len(), c.fin), (canales, esperado.len(), FinDecodificacion::FinNormal), "{nombre}");
        assert!(c.salida == esperado, "{nombre}");
    }
    assert!(todo("cinco1.eac3").0 == todo("cinco1.mp4").0);
}

#[test]
fn ac3_y_eac3_buscan_en_su_sitio() {
    for nombre in ["tono.ac3", "cinco1.ac3", "cinco1.eac3", "cinco1.mp4"] {
        busca_en_su_sitio(nombre, 0.0005);
    }
}

/// Una trama dañada va en silencio, y lo que sigue suena en su sitio
#[test]
fn ac3_danado_sigue_en_su_sitio() {
    let bueno = bytes_de("cinco1.ac3");
    let trama = bueno.len() / 63;
    let mut malo = bueno.clone();
    malo[20 * trama + 50] ^= 1;
    malo[30 * trama..33 * trama].fill(0);
    let (sano, _, _) = todo("cinco1.ac3");
    let c = correr(&mut abrir_bytes(malo, "ac3"), SIN_BUSQUEDA);
    assert_eq!((c.salida.len(), c.danados, c.fin), (sano.len(), 2, FinDecodificacion::FinNormal), "{:?}", c.avisos);
    let trozo = |x: &[f64], i: usize| x[i * 1536 * 6..(i + 1) * 1536 * 6].to_vec();
    for i in [20, 30, 31, 32] {
        assert!(trozo(&c.salida, i).iter().all(|x| *x == 0.0), "trama {i}");
    }
    // La siguiente a una perdida empieza a medias: le falta el solape
    let lejos = |i: usize| trozo(&c.salida, i).iter().zip(trozo(&sano, i)).fold(0f64, |m, (a, b)| m.max((a - b).abs()));
    for i in [0, 19, 22, 29, 34, 62] {
        assert!(lejos(i) < 0.0005, "trama {i}: {}", lejos(i));
    }
    // Cortado: hasta donde llega
    let c = correr(&mut abrir_bytes(bueno[..bueno.len() / 2].to_vec(), "ac3"), SIN_BUSQUEDA);
    assert_eq!((c.salida.len(), c.fin), (31 * 1536 * 6, FinDecodificacion::FinNormal));
}

#[test]
fn ac3_en_la_biblioteca() {
    for (nombre, ms, codec) in [("cinco1.ac3", 2_016, "ac3"), ("cinco1.eac3", 1_024, "eac3"), ("cinco1.mp4", 1_024, "eac3")] {
        let m = crate::metadatos::leer(lector(bytes_de(nombre)), nombre.rsplit('.').next().unwrap());
        assert_eq!((m.duracion_ms, m.frecuencia, m.codec.as_deref(), m.bits), (Some(ms), Some(48_000), Some(codec), None), "{nombre}");
    }
    assert_eq!(crate::metadatos::leer(lector(bytes_de("cinco1.ac3")), "ac3").canales, Some(6));
    for extension in ["ac3", "eac3", "ec3"] {
        assert!(decodificador::EXTENSIONES_SOPORTADAS.iter().any(|(e, _)| *e == extension));
    }
}

// ---------- DTS ----------

/// Las palabras de 16 bits al revés, como van en un CD y en un WAV
fn al_reves(b: &[u8]) -> Vec<u8> {
    b.chunks_exact(2).flat_map(|p| [p[1], p[0]]).collect()
}

fn wav(datos: &[u8]) -> Vec<u8> {
    let mut v = b"RIFF".to_vec();
    v.extend((datos.len() as u32 + 36).to_le_bytes());
    v.extend(b"WAVEfmt \x10\0\0\0\x01\0\x02\0\x44\xac\0\0\x10\xb1\x02\0\x04\0\x10\0data");
    v.extend((datos.len() as u32).to_le_bytes());
    v.extend(datos);
    v
}

/// Suelto se abría como MP3 (no sonaba y terminaba como si nada), y dentro de un WAV, como PCM: sonaba a ruido
#[test]
fn dts_suena_igual_de_todas_las_formas_en_que_se_guarda() {
    let dts = bytes_de("dts.dts");
    let (esperado, canales, a) = todo("dts.dts");
    assert_eq!((posiciones(&a), a.info.frecuencia, a.info.codec.as_deref()), ((Some(2), Some("FL FR")), Some(44_100), Some("dts")));
    assert_eq!((a.info.bits, a.info.formato_muestra.as_deref(), a.info.duracion_frames), (None, None, Some(esperado.len() as u64 / 2)));
    assert!(decodificador::codec_con_perdida("dts") && a.info.decodificador.starts_with("Nepantla Codecs"));
    for canal in 0..2 {
        assert!(tono(&esperado, canales, canal, 44_100).1 > 0.02);
    }
    let con_ceros = |b: Vec<u8>| [vec![0u8; 100_000], b].concat();
    let media_trama = [&dts[300..700], &dts].concat();
    let hd = [&b"DTSHDHDR\0\0\0\0\0\0\0\x04abcdSTRMDATA"[..], &(dts.len() as u64).to_be_bytes(), &dts].concat();
    let casos = [(dts.clone(), ""), (al_reves(&dts), "dts"), (al_reves(&dts), ""), (con_ceros(dts.clone()), "dts"), (con_ceros(dts.clone()), ""),
        (media_trama, "dts"), (hd, ""), (wav(&al_reves(&dts)), "wav"), (wav(&con_ceros(al_reves(&dts))), "wav"), (wav(&dts), "dts")];
    for (i, (bytes, ext)) in casos.into_iter().enumerate() {
        let m = crate::metadatos::leer(lector(bytes.clone()), ext);
        let c = correr(&mut abrir_bytes(bytes, ext), SIN_BUSQUEDA);
        assert_eq!((c.canales, c.salida.len(), c.fin), (canales, esperado.len(), FinDecodificacion::FinNormal), "caso {i}");
        assert!(c.salida == esperado, "caso {i}");
        assert_eq!((m.codec.as_deref(), m.duracion_ms, m.frecuencia, m.canales, m.bits), (Some("dts"), a.info.duracion_ms, Some(44_100), Some(2), None), "caso {i}");
    }
}

/// En un Matroska van las mismas tramas
#[test]
fn dts_suena_igual_en_un_matroska_y_busca_en_su_sitio() {
    let (suelto, canales, _) = todo("cinco1.dts");
    let (mka, _, a) = todo("cinco1.mka");
    assert_eq!((posiciones(&a), a.info.codec.as_deref()), ((Some(6), Some("FL FR FC LFE SL SR")), Some("dts")));
    for (canal, hz) in [300.0, 500.0, 700.0, 50.0, 1100.0, 1500.0].into_iter().enumerate() {
        let (medido, rms) = tono(&suelto, canales, canal, 48_000);
        // El codificador de ffmpeg baja los graves a menos de la mitad: su decodificador da ese mismo nivel
        let nivel = if canal == 3 { 0.032 } else { 0.1 / 2f64.sqrt() };
        assert!((medido - hz).abs() < 3.0 && (rms - nivel).abs() < 0.002, "canal {canal}: {medido:.1} Hz, {rms:.4}");
    }
    assert_eq!((mka.len(), a.info.duracion_ms.map(|ms| ms / 10)), (suelto.len(), Some(suelto.len() as u64 / canales as u64 / 480)));
    assert!(mka == suelto);
    busca_en_su_sitio("cinco1.dts", 1e-5);
    // Matroska redondea al ms dónde empieza cada trama
    for ms in (0..1_990).step_by(131) {
        let c = correr(&mut abrir("cinco1.mka"), ms);
        let desde = suelto.len() - c.salida.len();
        assert!((desde / canales).abs_diff(ms as usize * 48) <= 48 && desde % canales == 0, "a {ms} ms: {desde}");
        let lejos = c.salida.iter().zip(&suelto[desde..]).fold(0f64, |m, (a, b)| m.max((a - b).abs()));
        assert!(lejos <= 1e-5, "a {ms} ms: {lejos} de diferencia");
    }
}

/// Como lo que se graba de la televisión: de estéreo a 5.1 y de vuelta. Sonaba acelerado y con los canales revueltos
#[test]
fn un_ac3_que_cambia_de_canales_sigue_en_su_sitio() {
    let (cinco, estereo) = (bytes_de("cinco1.ac3"), bytes_de("estereo48.ac3"));
    let frames = |b: &[u8]| abrir_bytes(b.to_vec(), "ac3").info.duracion_frames.unwrap();
    for (a, b) in [(&cinco, &estereo), (&estereo, &cinco)] {
        let mut todo = abrir_bytes([&a[..], b].concat(), "ac3");
        assert_eq!((todo.info.canales, todo.info.duracion_frames), (Some(6), Some(frames(a) + frames(b))));
        let c = correr(&mut todo, SIN_BUSQUEDA);
        assert_eq!((c.salida.len() as u64, c.fin, c.danados), (6 * (frames(a) + frames(b)), FinDecodificacion::FinNormal, 0));
        // Lo estéreo, solo en los de delante
        let desde = if a == &estereo { 0 } else { frames(a) as usize } + 4 * 1536;
        let trozo = &c.salida[6 * desde..][..6 * 1536];
        assert!(trozo.chunks_exact(6).all(|f| f[2..] == [0.0; 4]) && trozo.iter().any(|x| x.abs() > 0.05));
    }
    // A otra frecuencia (44.1 kHz) no se puede seguir: avisa y va en silencio
    let c = correr(&mut abrir_bytes([&cinco[..], &bytes_de("tono.ac3")].concat(), "ac3"), SIN_BUSQUEDA);
    assert!(c.danados > 0 && c.salida[6 * frames(&cinco) as usize..].iter().all(|x| *x == 0.0));
}

/// Un archivo roto a propósito: cajas dentro de cajas sin fin. Acababa con la memoria de la pila, y eso cierra la app
#[test]
fn un_mp4_con_cajas_sin_fin_no_cierra_la_app() {
    let mut b = [&[0, 0, 0, 16][..], b"ftypM4A ", &[0; 4]].concat();
    let dentro = [&[0; 4][..], b"mdia"].concat().repeat(100_000);
    for (caja, mas) in [(b"moov", 16), (b"trak", 8)] {
        b.extend((dentro.len() as u32 + mas).to_be_bytes());
        b.extend(caja);
    }
    b.extend(dentro);
    for ext in ["m4a", ""] {
        assert!(decodificador::abrir(lector(b.clone()), ext).is_err());
        assert!(crate::metadatos::leer(lector(b.clone()), ext).codec.is_none());
        assert!(crate::metadatos::portada(lector(b.clone()), ext).is_none());
    }
}

/// En un 7.1 con altavoces «anchos» (así vienen algunos DTS-HD), los ocho canales llegan al estéreo
#[test]
fn los_altavoces_que_un_wav_no_tiene_se_mezclan_como_laterales() {
    use crate::contratos::{nombre_posicion, Downmix};
    use nepantla_codecs::Channels as C;
    let nombres = |c: C| crate::codecs::en_wav(c).into_iter().map(nombre_posicion).collect::<Vec<_>>().join(" ");
    let cinco1 = C::STEREO | C::FRONT_CENTER | C::LFE | C::SIDE_LEFT | C::SIDE_RIGHT;
    assert_eq!(nombres(cinco1), "FL FR FC LFE SL SR");
    assert_eq!(nombres(cinco1 | C::BACK_LEFT | C::BACK_RIGHT), "FL FR FC LFE BL BR SL SR");
    for par in [C::WIDE_LEFT | C::WIDE_RIGHT, C::SURROUND_DIRECT_LEFT | C::SURROUND_DIRECT_RIGHT] {
        assert_eq!(nombres(cinco1 | par), "FL FR FC LFE BL BR SL SR");
        let mezcla = Downmix::para(&crate::codecs::en_wav(cinco1 | par));
        for (canal, lado) in [(4, 0), (5, 1), (6, 0), (7, 1)] {
            let mut cuadro = [0.0; 8];
            cuadro[canal] = 1.0;
            let mut salida = Vec::new();
            mezcla.aplicar(&cuadro, &mut salida);
            assert!(salida[lado] > 0.1 && salida[1 - lado] == 0.0, "canal {canal}: {salida:?}");
        }
        assert!(!mezcla.descripcion.contains("sin posición"), "{}", mezcla.descripcion);
    }
}

#[test]
fn dts_danado_sigue_en_su_sitio() {
    let bueno = bytes_de("cinco1.dts");
    let (sano, canales, a) = todo("cinco1.dts");
    let trama = bueno.len() / (a.info.duracion_frames.unwrap() as usize / 512);
    let mut malo = bueno.clone();
    malo[100 * trama..103 * trama].fill(0x55);
    let c = correr(&mut abrir_bytes(malo, "dts"), SIN_BUSQUEDA);
    assert_eq!((c.salida.len(), c.fin), (sano.len(), FinDecodificacion::FinNormal));
    assert!(c.salida[..100 * 512 * canales] == sano[..100 * 512 * canales] && c.salida[105 * 512 * canales..] == sano[105 * 512 * canales..]);
    assert!(c.salida[101 * 512 * canales..102 * 512 * canales].iter().all(|x| *x == 0.0));

    // Lo que no es DTS se dice, y un WAV normal sigue siendo PCM
    let e = decodificador::abrir(lector(vec![0x55; 5_000]), "dts").err().unwrap();
    assert_eq!(e.codigo, "ARCHIVO_CORRUPTO");
    for nombre in ["fuente16.wav", "adpcm_ima.wav"] {
        assert_ne!(crate::propios::detectar(&mut *lector(bytes_de(nombre))), Some(crate::propios::Tipo::Dts));
    }
    let silencio = abrir_bytes(wav(&[0; 400_000]), "wav");
    assert_eq!(silencio.info.codec.as_deref(), Some("pcm_s16le"));
    for extension in ["dts", "dtshd"] {
        assert!(decodificador::EXTENSIONES_SOPORTADAS.iter().any(|(e, _)| *e == extension));
    }
}

// ---------- Musepack ----------

#[test]
fn musepack_suena_y_busca_en_su_sitio() {
    let (x, canales, a) = todo("musepack.mpc");
    assert_eq!((x.len(), canales, a.info.frecuencia), (2 * 26_460, 2, Some(44_100)));
    assert_eq!((a.info.codec.as_deref(), a.info.duracion_ms, a.info.bits), (Some("Musepack"), Some(600), None));
    assert!(decodificador::codec_con_perdida("Musepack"));
    assert!((0..2).all(|c| tono(&x, canales, c, 44_100).1 > 0.01));
    busca_en_su_sitio("musepack.mpc", 1e-6);
    // Con un ID3v2 delante, y cortado
    let bytes = bytes_de("musepack.mpc");
    let con_id3 = [&b"ID3\x03\0\0\0\0\x01\0"[..], &[0; 128], &bytes].concat();
    assert!(correr(&mut abrir_bytes(con_id3, ""), SIN_BUSQUEDA).salida == x);
    let c = correr(&mut abrir_bytes(bytes[..bytes.len() / 2].to_vec(), "mpc"), SIN_BUSQUEDA);
    assert!(matches!(c.fin, FinDecodificacion::ArchivoIncompleto { esperados: 26_460, .. }), "{:?}", c.fin);
    // La trama que partió el corte va en silencio
    let entero = c.salida.len() - 2 * 1152;
    assert!(entero / 2 > 2 * 4_608 && c.salida[..entero] == x[..entero] && c.salida[entero..].iter().all(|x| *x == 0.0), "{}", entero / 2);
}

/// El ReplayGain va en la cabecera; si también está en las etiquetas, mandan ellas
#[test]
fn musepack_trae_su_replaygain_y_sus_etiquetas() {
    let sin = bytes_de("musepack.mpc");
    assert!(!abrir_bytes(sin.clone(), "mpc").replaygain.hay());
    let mut con = sin.clone();
    let i = con.windows(2).position(|w| w == b"RG").unwrap() + 4;
    con[i..i + 8].copy_from_slice(&[0x49, 0xd2, 0x5a, 0x54, 0x4b, 0xd2, 0x5a, 0x54]); // −9 y −11 dB, a tope
    let rg = abrir_bytes(con.clone(), "mpc").replaygain;
    let cerca = |a: Option<f64>, b: f64| a.is_some_and(|a| (a - b).abs() < 0.01);
    assert!(cerca(rg.pista_db, -9.0) && cerca(rg.album_db, -11.0) && rg.pista_pico.is_some_and(|p| (0.9..=1.1).contains(&p)), "{rg:?}");

    con.extend(crate::pruebas_formatos::apev2_con_titulo("Ajolote", true));
    let m = crate::metadatos::leer(lector(con), "mpc");
    assert_eq!((m.titulo.as_deref(), m.duracion_ms, m.codec.as_deref()), (Some("Ajolote"), Some(600), Some("Musepack")));
}

// ---------- Speex ----------

#[test]
fn speex_suena_y_busca_en_su_sitio() {
    // Un Ogg con Speex: con su extensión, con la de Vorbis y sin ella
    for extension in ["spx", "ogg", ""] {
        let mut a = abrir_bytes(bytes_de("speex.spx"), extension);
        assert_eq!((a.info.codec.as_deref(), a.info.frecuencia, a.info.canales), (Some("Speex"), Some(16_000), Some(1)));
        let c = correr(&mut a, SIN_BUSQUEDA);
        let (hz, rms) = tono(&c.salida, 1, 0, 16_000);
        assert_eq!((c.fin, a.info.duracion_frames), (FinDecodificacion::FinNormal, Some(c.salida.len() as u64)));
        assert!((4_500..5_000).contains(&c.salida.len()) && hz > 400.0 && rms > 0.02, "{} frames, {hz:.0} Hz, {rms}", c.salida.len());
    }
    let (_, canales, a) = todo("speex_estereo.spx");
    assert_eq!((canales, a.info.contenedor.as_deref()), (2, Some("SPX")));
    for nombre in ["speex.spx", "speex_estereo.spx"] {
        busca_en_su_sitio(nombre, 0.05);
    }
    assert!(decodificador::codec_con_perdida("Speex"));
}

/// Los comentarios son los de Vorbis. Uno roto no se lleva a los demás
#[test]
fn speex_en_la_biblioteca() {
    let m = crate::metadatos::leer(lector(bytes_de("speex.spx")), "spx");
    assert_eq!((m.codec.as_deref(), m.frecuencia, m.canales), (Some("Speex"), Some(16_000), Some(1)));
    assert_eq!(m.duracion_ms, Some(286)); // 300 menos lo que el codificador dejó sin guardar

    let comentario = |t: &str| [&(t.len() as u32).to_le_bytes()[..], t.as_bytes()].concat();
    let paquete = [comentario("codificador"), 5u32.to_le_bytes().to_vec(), comentario("TITLE=Ajolote"), comentario("sin igual"),
        comentario("TrackNumber=3/9"), comentario("REPLAYGAIN_TRACK_GAIN=-6.50 dB"), vec![200, 0, 0, 0, b'x']].concat();
    let mut bytes = bytes_de("speex.spx");
    let pagina = |tipo: u8, numero: u32, datos: &[u8]| {
        let mut p = [&b"OggS\0"[..], &[tipo], &[0; 8], &bytes_de("speex.spx")[14..18], &numero.to_le_bytes(), &[0; 4], &[1, datos.len() as u8], datos].concat();
        let suma = p.iter().fold(0u32, |c, b| (0..8).fold(c ^ (*b as u32) << 24, |c, _| c << 1 ^ if c >> 31 == 1 { 0x04c1_1db7 } else { 0 }));
        p[22..26].copy_from_slice(&suma.to_le_bytes());
        p
    };
    // En lugar de la segunda página, que es la de los comentarios
    let paginas: Vec<usize> = (0..bytes.len() - 4).filter(|i| bytes[*i..].starts_with(b"OggS")).collect();
    bytes.splice(paginas[1]..paginas[2], pagina(0, 1, &paquete));
    let m = crate::metadatos::leer(lector(bytes.clone()), "spx");
    assert_eq!((m.titulo.as_deref(), m.pista, m.fuente.as_deref()), (Some("Ajolote"), Some(3), Some("Vorbis")));
    assert_eq!(abrir_bytes(bytes, "spx").replaygain.pista_db, Some(-6.5));
}

// ---------- AMR ----------

/// Las grabaciones de voz de muchos teléfonos. Es el mismo AMR que suelto, y decía que no tenía audio
#[test]
fn amr_en_un_3gp_suena_igual_que_suelto() {
    for (nombre, suelto, codec, frecuencia) in [("amr.3gp", "amr.amr", "AMR", 8_000), ("amr_wb.3gp", "amr_wb.awb", "AMR-WB", 16_000)] {
        let (x, canales, a) = todo(nombre);
        assert_eq!((a.info.contenedor.as_deref(), a.info.codec.as_deref(), a.info.frecuencia, canales, a.info.duracion_ms),
            (Some("3GP"), Some(codec), Some(frecuencia), 1, Some(2_000)));
        assert!(x.len() == 2 * frecuencia as usize && x[..] == todo(suelto).0[..x.len()], "{nombre}");
        busca_en_su_sitio(nombre, 0.05);
        let m = crate::metadatos::leer(lector(bytes_de(nombre)), "3gp");
        assert_eq!((m.codec.as_deref(), m.frecuencia, m.duracion_ms, m.sin_audio), (Some(codec), Some(frecuencia), Some(2_000), false));
    }
}

#[test]
fn amr_suena_y_busca_en_su_sitio() {
    for (nombre, codec, frecuencia) in [("amr.amr", "AMR", 8_000), ("amr_wb.awb", "AMR-WB", 16_000)] {
        let (x, canales, a) = todo(nombre);
        assert_eq!((x.len(), canales, a.info.frecuencia), (8 * frecuencia as usize, 1, Some(frecuencia)), "{nombre}");
        assert_eq!((a.info.codec.as_deref(), a.info.duracion_ms, a.info.bits), (Some(codec), Some(8_000), None), "{nombre}");
        assert!(tono(&x, 1, 0, frecuencia).1 > 0.02 && decodificador::codec_con_perdida(codec), "{nombre}");
        busca_en_su_sitio(nombre, 0.05); // el ruido de las pausas es al azar
        let m = crate::metadatos::leer(lector(bytes_de(nombre)), "");
        assert_eq!((m.codec.as_deref(), m.duracion_ms), (Some(codec), Some(8_000)), "{nombre}");
        // Cortado: hasta la última trama entera
        let bytes = bytes_de(nombre);
        let c = correr(&mut abrir_bytes(bytes[..bytes.len() / 2].to_vec(), ""), SIN_BUSQUEDA);
        assert!(c.fin == FinDecodificacion::FinNormal && c.salida.len() > x.len() / 3 && c.salida == x[..c.salida.len()], "{nombre}");
    }
}

// ---------- HE-AAC, con un decodificador del sistema simulado ----------

mod he_aac {
    use super::*;
    use crate::aac_sistema::pruebas::{con, valor, Simulacion};

    /// Un M4A cuya configuración dice HE-AAC (tipo 5). Los paquetes son de AAC-LC: aquí da igual
    fn m4a_he_aac(nombre: &str) -> Vec<u8> {
        let mut b = bytes_de(nombre);
        let i = b.windows(4).position(|w| w == [0x12, 0x10, 0x56, 0xe5]).expect("AudioSpecificConfig");
        b[i..i + 5].copy_from_slice(&[0x2a, 0x12, 0x08, 0, 0]);
        b
    }

    /// Cada muestra es la que toca: la del frame `desde` y las que siguen, en los dos canales
    fn comprobar(salida: &[f64], desde: u64, que: &str) {
        for (i, par) in salida.chunks_exact(2).enumerate() {
            assert!(par.iter().all(|x| *x == valor(desde + i as u64)), "{que}: frame {i}: {par:?} y no {}", valor(desde + i as u64));
        }
    }

    #[test]
    fn suena_entero_sin_lo_que_agrego_el_codificador() {
        con(Simulacion::default(), || {
            let mut a = abrir_bytes(m4a_he_aac("aac_lc.m4a"), "m4a");
            assert_eq!((a.info.codec.as_deref(), a.info.frecuencia, a.info.canales), (Some("aac"), Some(44_100), Some(2)));
            assert_eq!((a.info.duracion_frames, a.info.duracion_ms, a.info.contenedor.as_deref()), (Some(44_100), Some(1_000), Some("M4A")));
            assert!(a.info.decodificador.contains("Android"), "{}", a.info.decodificador);
            let c = correr(&mut a, SIN_BUSQUEDA);
            assert_eq!((c.salida.len(), c.canales, c.fin, c.danados), (2 * 44_100, 2, FinDecodificacion::FinNormal, 0));
            comprobar(&c.salida, 1024, "desde el principio"); // 1024: el retardo que declara el archivo
        });
    }

    #[test]
    fn busca_en_su_sitio_tambien_desde_el_final() {
        con(Simulacion { retardo: 3, ..Default::default() }, || {
            for ms in [0, 1, 20, 333, 700, 990] {
                let mut a = abrir_bytes(m4a_he_aac("aac_lc.m4a"), "m4a");
                for vuelta in 0..2 { // la segunda, con todo ya leído
                    let c = correr(&mut a, ms);
                    let desde = ms * 44_100 / 1000;
                    assert_eq!((c.salida.len() as u64, c.fin), (2 * (44_100 - desde), FinDecodificacion::FinNormal), "{ms} ms, vuelta {vuelta}");
                    comprobar(&c.salida, 1024 + desde, &format!("{ms} ms, vuelta {vuelta}"));
                }
            }
        });
    }

    /// El archivo dice 22.05 kHz mono y sale a 44.1 kHz estéreo: es el SBR y el PS que van dentro
    #[test]
    fn sin_declarar_sale_con_la_frecuencia_y_los_canales_de_verdad() {
        let bytes = bytes_de("he_aac_implicito.aac");
        let abierto = || {
            let a = abrir_bytes(bytes.clone(), "aac");
            assert_eq!((a.info.frecuencia, a.info.canales), (Some(44_100), Some(2)));
            a
        };
        con(Simulacion { veces: 2, ..Default::default() }, || {
            let c = correr(&mut abierto(), SIN_BUSQUEDA);
            assert!(c.fin == FinDecodificacion::FinNormal && c.salida.len() >= 2 * 2048 * 6, "{} frames", c.salida.len() / 2);
            comprobar(&c.salida, 0, "suelto");
            comprobar(&correr(&mut abierto(), 100).salida, 4_410, "suelto, a 100 ms");
        });
        // Los dos primeros bloques, antes del SBR, salen a la mitad y mono: cada muestra va dos veces y en los dos canales
        con(Simulacion { veces: 2, a_medias: 2, en_mono: 2, ..Default::default() }, || {
            let c = correr(&mut abierto(), SIN_BUSQUEDA);
            for (i, par) in c.salida.chunks_exact(2).enumerate().take(4096) {
                assert_eq!(par, [valor(i as u64 & !1); 2], "frame {i}");
            }
            comprobar(&c.salida[2 * 4096..], 4096, "con el SBR");
        });
    }

    /// El SBR o el PS aparecen después de lo que se miró al abrir: lo que sale sigue siendo lo que se anunció, en su tiempo
    /// y con los dos lados
    #[test]
    fn el_sbr_o_el_ps_que_llegan_tarde_no_cambian_la_velocidad_ni_quitan_un_lado() {
        let bytes = bytes_de("he_aac_implicito.aac");
        const TARDE: usize = 9;
        // Solo la frecuencia: se anunció la mitad
        con(Simulacion { veces: 2, a_medias: TARDE, ..Default::default() }, || {
            let mut a = abrir_bytes(bytes.clone(), "aac");
            assert_eq!((a.info.frecuencia, a.info.canales), (Some(22_050), Some(2)));
            let c = correr(&mut a, SIN_BUSQUEDA);
            assert!(c.salida.len() > 2 * 1024 * (TARDE + 2) && c.salida.len() % 2048 == 0);
            for (i, par) in c.salida.chunks_exact(2).enumerate() {
                let i = i as u64;
                let toca = if i < 1024 * TARDE as u64 { valor(2 * i) } else { (valor(2 * i) + valor(2 * i + 1)) / 2.0 };
                assert_eq!(par, [toca; 2], "frame {i}");
            }
        });
        // Solo los canales: se anunció uno, y lleva lo de los dos
        con(Simulacion { en_mono: TARDE, derecho: 0.5, ..Default::default() }, || {
            let mut a = abrir_bytes(bytes.clone(), "aac");
            assert_eq!((a.info.frecuencia, a.info.canales), (Some(22_050), Some(1)));
            let c = correr(&mut a, SIN_BUSQUEDA);
            assert!(c.salida.len() > 1024 * (TARDE + 2));
            for (i, x) in c.salida.iter().enumerate() {
                let toca = valor(i as u64) * if i < 1024 * TARDE { 1.0 } else { 0.75 };
                assert!((x - toca).abs() < 1e-9, "frame {i}");
            }
        });
    }

    /// Un paquete que no le cabe al de Android no acaba la canción: su sitio va en silencio y se dice
    #[test]
    fn un_paquete_que_no_cabe_se_descarta_y_se_sigue() {
        con(Simulacion { no_cabe: Some(20), ..Default::default() }, || {
            let c = correr(&mut abrir_bytes(m4a_he_aac("aac_lc.m4a"), "m4a"), SIN_BUSQUEDA);
            assert_eq!((c.salida.len(), c.fin, c.danados), (2 * 44_100, FinDecodificacion::FinNormal, 1));
            assert_eq!(c.salida.iter().filter(|x| **x == 0.0).count(), 2 * 1024);
        });
    }

    /// Las marcas que van mucho antes del principio no llegan al decodificador (el simulado lo comprueba), que las pide sin signo
    #[test]
    fn lo_que_va_mucho_antes_del_principio_no_se_le_da() {
        let mut b = bytes_de("aac_con_cues.mka");
        let i = b.windows(4).position(|w| w == [0x12, 0x10, 0x56, 0xe5]).unwrap();
        b[i..i + 5].copy_from_slice(&[0x2a, 0x12, 0x08, 0, 0]);
        // La marca de cada bloque, dentro de su grupo: los tres primeros, 30 s antes
        let bloques: Vec<usize> = (0..b.len() - 8).filter(|i| b[*i] == 0xa3 && b[i + 1] & 0xc0 == 0x40 && b[i + 3] == 0x81 && b[i + 6] == 0x80).take(3).collect();
        assert_eq!(bloques.len(), 3);
        for i in bloques {
            b[i + 4..i + 6].copy_from_slice(&(-30_000i16).to_be_bytes());
        }
        con(Simulacion::default(), || {
            let c = correr(&mut abrir_bytes(b, "mka"), SIN_BUSQUEDA);
            assert!(c.fin == FinDecodificacion::FinNormal && c.salida.len() / 2 > 40_000, "{} {:?}", c.salida.len() / 2, c.fin);
        });
    }

    /// Un `.aac` suelto no dice cuánto dura: Symphonia lo calcula con unas pocas tramas. Con esa cuenta, a uno entero le
    /// faltaba el final, o parecía cortado
    #[test]
    fn suelto_y_de_velocidad_variable_suena_entero() {
        // Las tramas de verdad al principio, para que se vea el SBR, y luego otras más largas o más cortas
        let base = bytes_de("he_aac_implicito.aac");
        let largo = |b: &[u8]| (b[3] as usize & 3) << 11 | (b[4] as usize) << 3 | b[5] as usize >> 5;
        let mut tramas = Vec::new();
        let mut resto = &base[..];
        while resto.len() > 7 {
            let (t, r) = resto.split_at(largo(resto));
            tramas.push(t);
            resto = r;
        }
        let de = |n: usize| {
            let mut t = tramas[0].to_vec();
            t.resize(n, 0);
            t[3] = t[3] & !3 | (n >> 11) as u8;
            t[4] = (n >> 3) as u8;
            t[5] = t[5] & 0x1f | (n << 5) as u8;
            t
        };
        for (corta, larga) in [(60, 1500), (1500, 60)] {
            let mut bytes = base.clone();
            // Se miran cien tramas en cuatro sitios: las distintas van donde no se mira
            let cuantas = 12 * 400;
            for i in 0..cuantas {
                bytes.extend(de(if i % 1200 < 150 { larga } else { corta }));
            }
            con(Simulacion { veces: 2, ..Default::default() }, || {
                let mut a = abrir_bytes(bytes.clone(), "aac");
                assert!(a.info.duracion_frames.is_none() && a.info.duracion_ms.is_some_and(|ms| ms > 0));
                let c = correr(&mut a, SIN_BUSQUEDA);
                assert_eq!((c.salida.len() / 2, c.fin), ((tramas.len() + cuantas) * 2048, FinDecodificacion::FinNormal), "{corta} y {larga}");
            });
        }
    }

    #[test]
    fn en_matroska_tambien() {
        let mut b = bytes_de("aac_con_cues.mka");
        let i = b.windows(4).position(|w| w == [0x12, 0x10, 0x56, 0xe5]).unwrap();
        b[i..i + 5].copy_from_slice(&[0x2a, 0x12, 0x08, 0, 0]);
        con(Simulacion::default(), || {
            let c = correr(&mut abrir_bytes(b.clone(), "mka"), SIN_BUSQUEDA);
            assert!((44_100..=46_080).contains(&(c.salida.len() / 2)) && c.fin == FinDecodificacion::FinNormal, "{} {:?}", c.salida.len() / 2, c.fin);
            // Sus marcas van al milisegundo
            let cerca = |x: &[f64], desde: i64| x.iter().step_by(2).enumerate().all(|(i, x)| ((x * (1 << 22) as f64) as i64 - 1 - desde - i as i64).abs() <= 44);
            assert!(cerca(&c.salida, 0));
            assert!(cerca(&correr(&mut abrir_bytes(b, "mka"), 500).salida, 22_050));
        });
    }

    #[test]
    fn un_paquete_danado_va_en_silencio_y_si_no_responde_se_rechaza() {
        // De los que entran, contando los de la prueba al abrir
        con(Simulacion { pierde: Some(30), ..Default::default() }, || {
            let c = correr(&mut abrir_bytes(m4a_he_aac("aac_lc.m4a"), "m4a"), SIN_BUSQUEDA);
            assert_eq!((c.salida.len(), c.fin), (2 * 44_100, FinDecodificacion::FinNormal));
            let mudos = c.salida.iter().filter(|x| **x == 0.0).count();
            assert_eq!(mudos, 2 * 1024);
            assert!(c.salida.chunks_exact(2).enumerate().all(|(i, p)| p[0] == 0.0 || p[0] == valor(1024 + i as u64)));
        });
        // No responde: se rechaza al abrir, como si no hubiera
        con(Simulacion { muerto: true, ..Default::default() }, || {
            assert!(decodificador::abrir(lector(m4a_he_aac("aac_lc.m4a")), "m4a").is_err_and(|e| e.codigo == "CODEC_NO_SOPORTADO"));
        });
    }

    /// Si Android no puede, se dice lo de siempre
    #[test]
    fn sin_decodificador_se_rechaza_al_abrir() {
        let rechazo = |b: Vec<u8>| match decodificador::abrir(lector(b), "m4a") {
            Ok(_) => panic!("no debió abrir"),
            Err(e) => (e.codigo, e.mensaje),
        };
        let (codigo, mensaje) = rechazo(m4a_he_aac("aac_lc.m4a"));
        assert!(codigo == "CODEC_NO_SOPORTADO" && mensaje.starts_with("Formato aún no compatible: HE-AAC (SBR)"), "{mensaje}");
    }
}
