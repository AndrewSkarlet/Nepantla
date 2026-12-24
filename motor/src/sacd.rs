//! La ISO de un SACD (0.29.0), como una sola canción. El disco lo lee Nepantla Codecs; sus tramas, puestas una tras otra, son
//! como los datos de un DFF, y las convierte `dsd` como siempre.
//!
//! Suena el estéreo; si solo hay multicanal, ese. Con DST (la compresión de muchos discos) todavía no suena nada.

use std::io::{Error, ErrorKind, Read, Seek, SeekFrom};
use std::sync::atomic::{AtomicU32, Ordering::Relaxed};
use std::sync::Arc;

use nepantla_codecs::sacd::{self, Area, Coding, Text, FRAMES_PER_SECOND, FRAME_BYTES, SAMPLE_RATE};
use symphonia::core::io::MediaSource;

use crate::contratos::ErrorMotor;
use crate::decodificador::AUN_NO_COMPATIBLE;
use crate::dsd::{CabeceraDsd, OpcionesDsd, SILENCIO_DSD};
use crate::metadatos::Metadatos;
use crate::propios::{Descripcion, DsdConDanos, FuentePropia};

/// Lo que dice el índice de un SACD. En uno de bloques largos, lo primero es el número del bloque 0
pub fn puede_ser(principio: &[u8]) -> bool {
    !principio.is_empty() && principio.iter().all(|x| *x == 0) || principio.starts_with(&[0, 3, 0, 0])
}

pub fn es_sacd(fuente: &mut dyn MediaSource) -> bool {
    sacd::is_sacd(fuente)
}

/// Seguro que no es un SACD. Si no se pudo leer, o está cortado, no se sabe
pub fn es_otra_iso(fuente: &mut dyn MediaSource) -> bool {
    !es_sacd(fuente) && !matches!(sacd::Reader::open(fuente), Err(nepantla_codecs::Error::Io(_)))
}

/// Qué área suena
fn elegida(areas: &[Area]) -> Option<usize> {
    let suena = |a: &Area| a.coding == Coding::Dsd;
    areas.iter().position(|a| suena(a) && a.channel_count == 2).or_else(|| areas.iter().position(suena))
}

pub fn abrir(fuente: Box<dyn MediaSource>, opciones: OpcionesDsd) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
    let mut lector = sacd::Reader::open(fuente).map_err(|e| match e {
        nepantla_codecs::Error::Io(e) => ErrorMotor::fatal("ERROR_LECTURA", format!("No se pudo leer el archivo: {e}")),
        _ => ErrorMotor::fatal("FORMATO_NO_RECONOCIDO", format!("{AUN_NO_COMPATIBLE}: una ISO que no es de SACD ({e})")),
    })?;
    let area = elegida(lector.areas())
        .ok_or_else(|| ErrorMotor::fatal("CODEC_NO_SOPORTADO", format!("{AUN_NO_COMPATIBLE}: SACD comprimido con DST")))?;
    lector.select(area);
    let hay = lector.frames_present().map_err(|e| ErrorMotor::fatal("ERROR_LECTURA", format!("No se pudo leer el archivo: {e}")))?;
    let Area { channel_count: canales, channels, frames, .. } = *lector.area();
    let cabecera = CabeceraDsd {
        frecuencia: SAMPLE_RATE, canales, bits_canal: frames * FRAME_BYTES as u64 * 8, datos: 0, metadatos: 0,
        posiciones: crate::codecs::en_wav(channels),
    };
    let danos = Arc::new(AtomicU32::new(0));
    let flujo = Flujo { lector, tamano: canales * FRAME_BYTES, hay, pos: 0, trama: None, otra: None, danos: danos.clone() };
    let (dsd, mut d) = crate::dsd::abrir_flujo(Box::new(flujo), &cabecera, "SACD", opciones)?;
    d.decodificador = format!("{} + {}", crate::codecs::BIBLIOTECA, d.decodificador);
    Ok((Box::new(DsdConDanos { dsd, danos }), d))
}

/// Las tramas del área, como un solo archivo de datos DSD
struct Flujo {
    lector: sacd::Reader<Box<dyn MediaSource>>,
    /// Bytes de una trama
    tamano: usize,
    /// Tramas que hay en el archivo: menos que las que dice el disco, si está cortado
    hay: u64,
    pos: u64,
    /// La que se está leyendo, y la que salió en lugar de una dañada
    trama: Option<(u64, Vec<u8>)>,
    otra: Option<(u64, Vec<u8>)>,
    danos: Arc<AtomicU32>,
}

impl Flujo {
    /// Deja lista la trama `n`. Una dañada va en silencio, para que las demás suenen en su sitio
    fn preparar(&mut self, n: u64) -> std::io::Result<()> {
        if self.trama.as_ref().is_some_and(|t| t.0 == n) {
            return Ok(());
        }
        // La guardada está después de un daño: al volver atrás, lo de antes hay que leerlo
        let atras = self.trama.as_ref().is_some_and(|t| n < t.0);
        if atras || self.otra.as_ref().is_none_or(|o| o.0 < n) {
            self.otra = None;
            if self.lector.position() != n {
                self.lector.seek(n).map_err(error)?;
            }
            while self.otra.is_none() && self.lector.position() <= n {
                match self.lector.next_frame() {
                    Ok(Some(t)) => self.otra = Some((t.number, t.data.to_vec())),
                    Ok(None) => break,
                    Err(nepantla_codecs::Error::Io(e)) => return Err(e.into()),
                    Err(_) => {}
                }
            }
        }
        self.trama = match self.otra.take_if(|o| o.0 == n) {
            Some(t) => Some(t),
            None => {
                self.danos.fetch_add(1, Relaxed);
                Some((n, vec![SILENCIO_DSD; self.tamano]))
            }
        };
        Ok(())
    }
}

fn error(e: nepantla_codecs::Error) -> Error {
    match e {
        nepantla_codecs::Error::Io(e) => e.into(),
        e => Error::other(e.to_string()),
    }
}

impl Read for Flujo {
    fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> {
        let (n, desde) = (self.pos / self.tamano as u64, (self.pos % self.tamano as u64) as usize);
        if n >= self.hay || b.is_empty() {
            return Ok(0);
        }
        self.preparar(n)?;
        let trama = self.trama.as_ref().map_or(&[][..], |t| &t.1[desde..]);
        let cuantos = trama.len().min(b.len());
        b[..cuantos].copy_from_slice(&trama[..cuantos]);
        self.pos += cuantos as u64;
        Ok(cuantos)
    }
}

impl Seek for Flujo {
    fn seek(&mut self, a: SeekFrom) -> std::io::Result<u64> {
        let pos = match a {
            SeekFrom::Start(p) => Some(p),
            SeekFrom::Current(d) => self.pos.checked_add_signed(d),
            SeekFrom::End(d) => (self.hay * self.tamano as u64).checked_add_signed(d),
        };
        self.pos = pos.ok_or(ErrorKind::InvalidInput)?;
        Ok(self.pos)
    }
}

impl MediaSource for Flujo {
    fn is_seekable(&self) -> bool { true }
    fn byte_len(&self) -> Option<u64> { Some(self.hay * self.tamano as u64) }
}

/// Lo que dice el disco de sí mismo, también si trae DST. La canción es el disco entero: lleva su título
pub fn etiquetas(fuente: &mut dyn MediaSource) -> Option<Metadatos> {
    let lector = sacd::Reader::open(fuente).ok()?;
    let disco = lector.disc();
    let album = texto(&disco.album);
    let mut m = Metadatos {
        titulo: texto(&disco.title).or_else(|| album.clone()),
        artista: texto(&disco.artist),
        artista_album: texto(&disco.artist),
        album,
        anio: disco.date.map(|(anio, _, _)| anio.to_string()),
        medio: Some("SACD".into()),
        fuente: Some("Índice del SACD".into()),
        ..Default::default()
    };
    // Si suena, estos datos los da el decodificador
    if elegida(lector.areas()).is_none() {
        let a = lector.areas().first()?;
        m.duracion_ms = Some(a.frames * 1000 / FRAMES_PER_SECOND as u64);
        m.canales = Some(a.channel_count as u16);
        m.codec = Some("DST".into());
    }
    Some(m)
}

/// Un texto que no se sabe leer (japonés, chino…) es como si no estuviera: mejor el nombre del archivo que símbolos raros
fn texto(t: &Text) -> Option<String> {
    let s = t.to_string().trim().to_string();
    (!s.is_empty() && !s.contains(char::REPLACEMENT_CHARACTER)).then_some(s)
}

#[cfg(test)]
mod pruebas {
    use super::*;
    use crate::decodificador::{self, FinDecodificacion, SIN_BUSQUEDA};
    use crate::dsd::pruebas::{dff, senal};
    use crate::pruebas_formatos::{abrir_bytes, correr, lector, tono};

    const BLOQUE: usize = 2048;

    fn poner(b: &mut [u8], en: usize, que: &[u8]) {
        b[en..en + que.len()].copy_from_slice(que);
    }

    /// Minutos, segundos y tramas
    fn tiempo(t: usize) -> [u8; 3] {
        [t / 4500, t / 75 % 60, t % 75].map(|x| x as u8)
    }

    /// Una ISO con solo el estéreo, como las que se han visto: tres tramas en cada 14 bloques, y si no, con la marca de DST
    fn iso(datos: &[u8], con_dst: bool) -> Vec<u8> {
        let tamano = 2 * FRAME_BYTES;
        let tramas = datos.len() / tamano;
        let datos = &datos[..tramas * tamano];
        let audio: Vec<u8> = datos.chunks(2016).enumerate().flat_map(|(i, trozo)| {
            let desde = i * 2016;
            let empieza = desde.next_multiple_of(tamano).min(desde + trozo.len());
            let hay = empieza < desde + trozo.len();
            let mut paquetes = vec![0u16];
            if empieza > desde {
                paquetes.push(2 << 11 | (empieza - desde) as u16);
            }
            if hay {
                paquetes.push(0x8000 | 2 << 11 | (desde + trozo.len() - empieza) as u16);
            }
            let largo = 1 + 2 * paquetes.len() + if hay { 3 + con_dst as usize } else { 0 };
            paquetes[0] = 3 << 11 | (32 - largo) as u16;
            let mut b = vec![(paquetes.len() as u8) << 5 | (hay as u8) << 2 | con_dst as u8];
            b.extend(paquetes.iter().flat_map(|p| p.to_be_bytes()));
            if hay {
                b.extend(tiempo(empieza / tamano));
            }
            b.resize(32, 0);
            b.extend(trozo);
            b.resize(BLOQUE, 0);
            b
        }).collect();
        let mut v = vec![0u8; 552 * BLOQUE];
        for copia in [510, 520, 530] {
            let b = &mut v[copia * BLOQUE..][..2 * BLOQUE];
            poner(b, 0, b"SACDMTOC");
            poner(b, 0x40, &544u32.to_be_bytes());
            poner(b, 0x78, &[0x07, 0xd1, 5, 15]);
            poner(b, 0x8a, &[2]);
            let b = &mut b[BLOQUE..];
            poner(b, 0, b"SACDText");
            poner(b, 0x10, &[0, 0x40, 0, 0x48]);
            poner(b, 0x40, b"\xc1lbum\0\0\0Alguien\0");
        }
        let b = &mut v[544 * BLOQUE..];
        poner(b, 0, b"TWOCHTOC");
        b[0x0b] = 8;
        b[0x20] = 2;
        poner(b, 0x40, &tiempo(tramas));
        poner(b, 0x48, &552u32.to_be_bytes());
        poner(b, 0x4c, &((552 + audio.len() / BLOQUE - 1) as u32).to_be_bytes());
        v.extend(audio);
        v
    }

    /// Un DFF, y solo sus datos
    fn senal_dff(segundos: f64) -> (Vec<u8>, Vec<u8>) {
        let v = dff(SAMPLE_RATE, &senal(SAMPLE_RATE, segundos, [1_000.0, 500.0], 0.4));
        let en = v.windows(4).rposition(|w| w == b"DSD ").unwrap() + 12;
        let datos = v[en..].to_vec();
        (v, datos)
    }

    #[test]
    fn suena_lo_mismo_que_un_dff_con_sus_datos() {
        // 60 tramas exactas
        let (dff, datos) = senal_dff(0.8);
        assert_eq!(datos.len(), 60 * 2 * FRAME_BYTES);
        let corta = iso(&datos, false);
        // Con 12 bytes delante de cada bloque y 4 detrás
        let larga: Vec<u8> = corta.chunks(BLOQUE).enumerate()
            .flat_map(|(i, b)| [&(0x30000 + i as u32).to_be_bytes(), &[0; 8][..], b, &[7; 4]].concat()).collect();
        let esperado = correr(&mut abrir_bytes(dff.clone(), "dff"), SIN_BUSQUEDA);
        assert!((tono(&esperado.salida, 2, 0, 352_800).0 - 1_000.0).abs() < 2.0 && (tono(&esperado.salida, 2, 1, 352_800).0 - 500.0).abs() < 2.0);
        for (iso, ext) in [(&corta, "iso"), (&larga, "iso"), (&corta, ""), (&larga, "")] {
            let mut a = abrir_bytes(iso.clone(), ext);
            assert_eq!((a.info.codec.as_deref(), a.info.canales, a.info.duracion_ms), (Some("DSD"), Some(2), Some(800)));
            assert!(a.info.decodificador.starts_with("Nepantla Codecs") && a.info.contenedor.as_deref().is_some_and(|c| ["ISO", "SACD"].contains(&c)));
            let c = correr(&mut a, SIN_BUSQUEDA);
            assert_eq!(c.fin, FinDecodificacion::FinNormal);
            assert!(c.salida == esperado.salida);
            for ms in [1, 300, 777] {
                let (c, e) = (correr(&mut abrir_bytes(iso.clone(), ext), ms), correr(&mut abrir_bytes(dff.clone(), "dff"), ms));
                assert!(c.salida == e.salida && c.ms == e.ms, "a {ms} ms");
            }
            let m = crate::metadatos::leer(lector(iso.clone()), ext);
            assert_eq!((m.titulo.as_deref(), m.artista.as_deref(), m.album.as_deref(), m.anio.as_deref()), (Some("Álbum"), Some("Alguien"), Some("Álbum"), Some("2001")));
            assert_eq!((m.codec.as_deref(), m.duracion_ms, m.canales), (Some("DSD"), Some(800), Some(2)));
        }
    }

    #[test]
    fn lo_danado_va_en_silencio_y_un_disco_cortado_lo_dice() {
        let (dff, datos) = senal_dff(1.6);
        let bueno = iso(&datos, false);
        let entero = correr(&mut abrir_bytes(dff, "dff"), SIN_BUSQUEDA).salida;
        // Las tramas 45 a 47
        let mut malo = bueno.clone();
        malo[(552 + 15 * 14) * BLOQUE..][..14 * BLOQUE].fill(0xff);
        let c = correr(&mut abrir_bytes(malo, "iso"), SIN_BUSQUEDA);
        assert_eq!((c.salida.len(), c.fin), (entero.len(), FinDecodificacion::FinNormal));
        let trama = 2 * 352_800 / 75;
        assert!(c.salida[..44 * trama] == entero[..44 * trama] && c.salida[50 * trama..] == entero[50 * trama..]);
        assert!(c.salida[46 * trama..47 * trama].iter().all(|x| x.abs() < 0.01));
        assert!(!c.avisos.is_empty());

        let c = correr(&mut abrir_bytes(bueno[..bueno.len() - 100 * BLOQUE].to_vec(), "iso"), SIN_BUSQUEDA);
        assert!(matches!(c.fin, FinDecodificacion::ArchivoIncompleto { .. }), "{:?}", c.fin);
        assert!(c.salida.len() > 90 * trama && c.salida.len() < 100 * trama && c.salida[..90 * trama] == entero[..90 * trama]);
    }

    /// La trama que se guarda de después de un daño no tapa lo que hay antes al volver atrás
    #[test]
    fn al_volver_atras_desde_un_dano_se_lee_lo_que_hay() {
        let (_, datos) = senal_dff(1.6);
        let mut malo = iso(&datos, false);
        malo[(552 + 15 * 14) * BLOQUE..][..14 * BLOQUE].fill(0xff);
        let mut l = sacd::Reader::open(lector(malo)).unwrap();
        l.select(0);
        let tamano = 2 * FRAME_BYTES;
        let mut f = Flujo { hay: l.frames_present().unwrap(), lector: l, tamano, pos: 0, trama: None, otra: None, danos: Default::default() };
        let mut leer = |n: usize| {
            let mut b = vec![0; tamano];
            f.seek(SeekFrom::Start((n * tamano) as u64)).unwrap();
            f.read_exact(&mut b).unwrap();
            b
        };
        for n in [45, 10, 46, 11, 12, 60] {
            let danada = (45..48).contains(&n);
            assert!(leer(n) == if danada { vec![SILENCIO_DSD; tamano] } else { datos[n * tamano..][..tamano].to_vec() }, "trama {n}");
        }
        assert_eq!(f.danos.load(Relaxed), 2);
    }

    /// Se dice por qué no suena, y en la biblioteca sale con su nombre y su duración
    #[test]
    fn con_dst_se_avisa_y_se_leen_sus_etiquetas() {
        let con_dst = iso(&senal_dff(0.8).1, true);
        for ext in ["iso", ""] {
            let e = decodificador::abrir(lector(con_dst.clone()), ext).err().unwrap();
            assert_eq!((e.codigo, e.mensaje.as_str()), ("CODEC_NO_SOPORTADO", "Formato aún no compatible: SACD comprimido con DST"));
            let m = crate::metadatos::leer(lector(con_dst.clone()), ext);
            assert_eq!((m.album.as_deref(), m.duracion_ms, m.codec.as_deref(), m.canales), (Some("Álbum"), Some(800), Some("DST"), Some(2)));
        }
        // Cualquier otra ISO
        let e = decodificador::abrir(lector(b"CD001".repeat(300_000)), "iso").err().unwrap();
        assert!(e.mensaje.starts_with("Formato aún no compatible: una ISO que no es de SACD"), "{}", e.mensaje);
        // … y no es música: la biblioteca la deja fuera
        for otra in [vec![0; 2_000_000], b"CD001".repeat(300_000)] {
            let m = crate::metadatos::leer(lector(otra), "iso");
            assert!(m.codec.is_none() && m.sin_audio);
        }
        assert!(!crate::metadatos::leer(lector(con_dst), "iso").sin_audio);
        assert!(decodificador::EXTENSIONES_SOPORTADAS.iter().any(|(e, _)| *e == "iso"));
    }
}
