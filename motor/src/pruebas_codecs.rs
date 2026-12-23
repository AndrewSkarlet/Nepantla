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
        busca_en_su_sitio(nombre, 0.02);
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
