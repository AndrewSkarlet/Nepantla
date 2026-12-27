//! La ISO de un SACD (0.29.0). Se abre como una sola canción, y `etiquetas` dice dónde empieza cada pista (0.34.4): la app las
//! muestra por separado y pide cada una como un trozo (`virtuales`). El disco lo lee Nepantla Codecs, que también descomprime el DST (0.33.0);
//! sus tramas, puestas una tras otra, son como los datos de un DFF, y las convierte `dsd` como siempre.
//!
//! Suena el estéreo; si solo hay multicanal, ese.

use std::io::{Error, ErrorKind, Read, Seek, SeekFrom};
use std::sync::atomic::{AtomicU32, Ordering::Relaxed};
use std::sync::Arc;

use nepantla_codecs::dst;
use nepantla_codecs::sacd::{self, Area, Coding, Text, FRAMES_PER_SECOND, FRAME_BYTES, SAMPLE_RATE};
use symphonia::core::io::MediaSource;

use crate::contratos::ErrorMotor;
use crate::decodificador::AUN_NO_COMPATIBLE;
use crate::dsd::{CabeceraDsd, OpcionesDsd, SILENCIO_DSD};
use crate::metadatos::{Metadatos, PistaDelIndice};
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

/// Qué área suena. Siempre hay una: sin ninguna, el disco no abre
fn elegida(areas: &[Area]) -> usize {
    areas.iter().position(|a| a.channel_count == 2).unwrap_or(0)
}

/// Hay tramas DST que Nepantla Codecs no sabe leer. Un disco hecho así no debe sonar a silencio, sino decirlo: se miran la
/// primera y la de en medio
fn revisar_dst(lector: &mut sacd::Reader<Box<dyn MediaSource>>, canales: usize, hay: u64) -> Result<(), ErrorMotor> {
    let mut dst = dst::Decoder::new(canales, FRAME_BYTES);
    for n in [0, hay / 2] {
        if lector.seek(n).is_err() {
            continue;
        }
        if let Ok(Some(t)) = lector.next_frame() {
            if let Err(e @ nepantla_codecs::Error::Unsupported(_)) = dst.decode(t.data) {
                return Err(ErrorMotor::fatal("CODEC_NO_SOPORTADO", format!("{AUN_NO_COMPATIBLE}: SACD con un DST que no se sabe leer ({e})")));
            }
        }
    }
    Ok(())
}

pub fn abrir(fuente: Box<dyn MediaSource>, opciones: OpcionesDsd) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
    let mut lector = sacd::Reader::open(fuente).map_err(|e| match e {
        nepantla_codecs::Error::Io(e) => ErrorMotor::fatal("ERROR_LECTURA", format!("No se pudo leer el archivo: {e}")),
        _ => ErrorMotor::fatal("FORMATO_NO_RECONOCIDO", format!("{AUN_NO_COMPATIBLE}: una ISO que no es de SACD ({e})")),
    })?;
    lector.select(elegida(lector.areas()));
    let hay = lector.frames_present().map_err(|e| ErrorMotor::fatal("ERROR_LECTURA", format!("No se pudo leer el archivo: {e}")))?;
    let Area { channel_count: canales, channels, frames, coding, .. } = *lector.area();
    let dst = coding == Coding::Dst;
    if dst {
        revisar_dst(&mut lector, canales, hay)?;
        lector.select(elegida(lector.areas()));
    }
    let cabecera = CabeceraDsd {
        frecuencia: SAMPLE_RATE, canales, bits_canal: frames * FRAME_BYTES as u64 * 8, datos: 0, metadatos: 0,
        posiciones: crate::codecs::en_wav(channels), dst: None,
    };
    let danos = Arc::new(AtomicU32::new(0));
    let dst = dst.then(|| dst::Decoder::new(canales, FRAME_BYTES));
    let con_dst = if dst.is_some() { " (DST)" } else { "" };
    let flujo = Flujo { lector, dst, tamano: canales * FRAME_BYTES, hay, pos: 0, trama: None, otra: None, danos: danos.clone() };
    let (dsd, mut d) = crate::dsd::abrir_flujo(Box::new(flujo), &cabecera, "SACD", opciones)?;
    d.decodificador = format!("{}{con_dst} + {}", crate::codecs::BIBLIOTECA, d.decodificador);
    Ok((Box::new(DsdConDanos { dsd, danos, final_a_mano: true }), d))
}

/// Las tramas del área, como un solo archivo de datos DSD
struct Flujo {
    lector: sacd::Reader<Box<dyn MediaSource>>,
    /// Si el disco viene comprimido
    dst: Option<dst::Decoder>,
    /// Bytes de una trama, ya sin comprimir
    tamano: usize,
    /// Tramas que hay en el archivo: menos que las que dice el disco, si está cortado
    hay: u64,
    pos: u64,
    /// La que se está leyendo, y después la que salió en lugar de una dañada
    trama: Option<(u64, Vec<u8>)>,
    /// Como está en el disco: se descomprime cuando le toca sonar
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
        let leida = self.otra.take_if(|o| o.0 == n).and_then(|(_, datos)| match &mut self.dst {
            Some(dst) => dst.decode(&datos).ok().map(<[u8]>::to_vec),
            None => Some(datos),
        });
        self.trama = match leida {
            Some(datos) => Some((n, datos)),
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

/// Lo que dice el disco de sí mismo. La canción es el disco entero: lleva su título
pub fn etiquetas(fuente: &mut dyn MediaSource) -> Option<Metadatos> {
    let lector = sacd::Reader::open(fuente).ok()?;
    let disco = lector.disc();
    let area = &lector.areas()[elegida(lector.areas())];
    let album = texto(&disco.album);
    Some(Metadatos {
        titulo: texto(&disco.title).or_else(|| album.clone()),
        artista: texto(&disco.artist),
        artista_album: texto(&disco.artist),
        album,
        anio: disco.date.map(|(anio, _, _)| anio.to_string()),
        medio: Some("SACD".into()),
        fuente: Some("Índice del SACD".into()),
        // Para el disco que no se pueda decodificar: en los demás son los mismos
        duracion_ms: Some(area.frames * 1000 / FRAMES_PER_SECOND as u64),
        canales: Some(area.channel_count as u16),
        pistas: pistas(area),
        ..Default::default()
    })
}

/// Las pistas del área que suena. Cada una llega hasta donde empieza la siguiente: lo que haya entre las dos (aplausos, una pausa)
/// suena al final de la primera, como en un `.cue`. Con un índice que no va en orden, ninguna: el disco sale entero
fn pistas(area: &Area) -> Vec<PistaDelIndice> {
    let t = &area.tracks;
    let en_orden = t.windows(2).all(|p| p[0].start < p[1].start) && t.iter().all(|x| x.frames > 0 && x.start < area.frames);
    if !en_orden {
        return Vec::new();
    }
    t.iter().enumerate().map(|(i, x)| PistaDelIndice {
        numero: i as u32 + 1,
        titulo: texto(&x.title),
        artista: texto(&x.performer),
        inicio: x.start,
        fin: t.get(i + 1).map_or((x.start + x.frames).min(area.frames), |otra| otra.start),
    }).collect()
}

/// Un texto que no se sabe leer (japonés, chino…) es como si no estuviera: mejor el nombre del archivo que símbolos raros
fn texto(t: &Text) -> Option<String> {
    let s = t.to_string().trim().to_string();
    (!s.is_empty() && !s.contains(char::REPLACEMENT_CHARACTER)).then_some(s)
}

#[cfg(test)]
pub mod pruebas {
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

    /// Un codificador de DST con lo justo: un filtro y una tabla para los dos canales, sin comprimir
    pub fn a_dst(trama: &[u8]) -> Vec<u8> {
        const FILTRO: [i32; 13] = [-243, -250, -238, -144, -74, 28, 99, 146, 174, 158, 136, 90, 48];
        let tabla: Vec<u32> = (0..64).map(|i| (110 * (64 - i) / 64).max(1)).collect();
        let numero = |bits: &mut Vec<bool>, x: u32, n: u32| bits.extend((0..n).rev().map(|i| x >> i & 1 == 1));
        let mut bits = Vec::new();
        // DST, un segmento y un mapa para todo, y ningún canal empieza a 1/2
        numero(&mut bits, 0b11_1111_00, 8);
        numero(&mut bits, FILTRO.len() as u32 - 1, 7);
        numero(&mut bits, 0, 1);
        FILTRO.iter().for_each(|x| numero(&mut bits, *x as u32 & 0x1ff, 9));
        numero(&mut bits, tabla.len() as u32 - 1, 6);
        numero(&mut bits, 0, 1);
        tabla.iter().for_each(|x| numero(&mut bits, x - 1, 7));
        numero(&mut bits, 0, 1);

        let (mut bajo, mut ancho) = (0u32, 4095u32);
        let mut poner = |fallo: bool, p: u32| {
            let del_fallo = (ancho >> 8 | ancho >> 7 & 1) * p;
            if fallo {
                bajo += ancho - del_fallo;
                ancho = del_fallo;
            } else {
                ancho -= del_fallo;
            }
            if bajo > 0xfff {
                bajo -= 0x1000;
                let cero = bits.iter().rposition(|x| !x).unwrap();
                bits[cero..].iter_mut().for_each(|x| *x = !*x);
            }
            while ancho < 0x800 {
                bits.push(bajo & 0x800 != 0);
                (bajo, ancho) = (bajo << 1 & 0xfff, ancho << 1);
            }
            bajo
        };
        // El bit que no es audio
        let mut fin = poner(false, ((FILTRO[0] as u32 & 0x7f).reverse_bits() >> 25) + 1);
        let bit = |n: usize, canal: usize| trama[n / 8 * 2 + canal] >> (7 - n % 8) & 1 == 1;
        for n in 0..FRAME_BYTES * 8 {
            for canal in 0..2 {
                let antes = |k: usize| if n > k { bit(n - 1 - k, canal) } else { (k - n) % 2 == 1 };
                let suma: i32 = FILTRO.iter().enumerate().map(|(k, x)| if antes(k) { *x } else { -x }).sum();
                fin = poner((suma >= 0) != bit(n, canal), tabla[(suma.unsigned_abs() as usize / 8).min(63)]);
            }
        }
        numero(&mut bits, fin, 12);
        let mut v: Vec<u8> = bits.chunks(8).map(|b| b.iter().enumerate().map(|(i, x)| (*x as u8) << (7 - i)).sum()).collect();
        // Un disco no trae los ceros del final
        while v.last() == Some(&0) {
            v.pop();
        }
        v
    }

    /// Una ISO con solo el estéreo, como las que se han visto: tres tramas en cada 14 bloques, y con DST, unas tras otras
    fn iso(datos: &[u8], con_dst: bool) -> Vec<u8> {
        let tramas: Vec<Vec<u8>> = datos.chunks_exact(2 * FRAME_BYTES).map(|t| if con_dst { a_dst(t) } else { t.to_vec() }).collect();
        iso_con(&tramas, con_dst)
    }

    fn iso_con(tramas: &[Vec<u8>], con_dst: bool) -> Vec<u8> {
        // Dónde empieza cada una. En un bloque no cabe el principio de dos
        assert!(tramas.iter().all(|t| t.len() >= 2016));
        let inicios: Vec<usize> = tramas.iter().scan(0, |en, t| { *en += t.len(); Some(*en - t.len()) }).collect();
        let audio: Vec<u8> = tramas.concat().chunks(2016).enumerate().flat_map(|(i, trozo)| {
            let desde = i * 2016;
            let trama = inicios.partition_point(|x| *x < desde);
            let empieza = inicios.get(trama).map_or(desde + trozo.len(), |x| (*x).min(desde + trozo.len()));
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
                b.extend(tiempo(trama));
                b.resize(b.len() + con_dst as usize, 0);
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
        poner(b, 0x40, &tiempo(tramas.len()));
        poner(b, 0x48, &552u32.to_be_bytes());
        poner(b, 0x4c, &((552 + audio.len() / BLOQUE - 1) as u32).to_be_bytes());
        v.extend(audio);
        v
    }

    /// Un DFF, y solo sus datos
    pub fn senal_dff(segundos: f64) -> (Vec<u8>, Vec<u8>) {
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

    /// El índice de pistas, en los bloques que siguen al del área: (inicio, tramas, lo que dice de ella)
    fn con_pistas(mut v: Vec<u8>, pistas: &[(usize, usize, &[u8])]) -> Vec<u8> {
        v[544 * BLOQUE + 0x45] = pistas.len() as u8;
        v[544 * BLOQUE + 0x5a] = 2;
        poner(&mut v[545 * BLOQUE..], 0, b"SACDTRL2");
        poner(&mut v[546 * BLOQUE..], 0, b"SACDTTxt");
        for (i, (inicio, tramas, textos)) in pistas.iter().enumerate() {
            poner(&mut v[545 * BLOQUE..], 8 + 4 * i, &tiempo(*inicio));
            poner(&mut v[545 * BLOQUE..], 1028 + 4 * i, &tiempo(*tramas));
            let en = 0x200 + 0x80 * i;
            poner(&mut v[546 * BLOQUE..], 8 + 2 * i, &(en as u16).to_be_bytes());
            poner(&mut v[546 * BLOQUE..], en, textos);
        }
        v
    }

    /// Cada pista suena como un trozo del disco, y juntas dan el disco entero desde la primera, sin perder ni repetir nada
    #[test]
    fn el_indice_separa_el_disco_en_pistas() {
        use crate::virtuales::{aplicar, TramoPedido};
        let (_, datos) = senal_dff(0.8);
        // La segunda acaba 5 tramas antes de la tercera, que no dice nada de sí misma
        let indice: [(usize, usize, &[u8]); 3] =
            [(3, 17, b"\x02\0\0\0\x01 Canci\xf3n\0\0\0\x02 Ana\0"), (20, 15, b"\x01\0\0\0\x01 Dos\0"), (40, 20, b"\0")];
        for con_dst in [false, true] {
            let v = con_pistas(iso(&datos, con_dst), &indice);
            let m = crate::metadatos::leer(lector(v.clone()), "iso");
            let p = |numero, titulo: Option<&str>, artista: Option<&str>, inicio, fin| PistaDelIndice {
                numero, titulo: titulo.map(Into::into), artista: artista.map(Into::into), inicio, fin,
            };
            assert_eq!(m.pistas, [p(1, Some("Canción"), Some("Ana"), 3, 20), p(2, Some("Dos"), None, 20, 40), p(3, None, None, 40, 60)]);

            let entero = correr(&mut abrir_bytes(v.clone(), "iso"), SIN_BUSQUEDA).salida;
            let mut junto = Vec::new();
            for x in &m.pistas {
                let mut a = abrir_bytes(v.clone(), "iso");
                aplicar(&mut a, TramoPedido { inicio: x.inicio, fin: Some(x.fin) }).unwrap();
                let c = correr(&mut a, SIN_BUSQUEDA);
                assert_eq!(c.fin, FinDecodificacion::FinNormal);
                junto.extend(c.salida);
            }
            let trama = 2 * 352_800 / 75;
            assert_eq!(junto.len(), entero.len() - 3 * trama);
            assert!(junto == entero[3 * trama..], "DST: {con_dst}");
        }
        // Sin índice, o con uno que no va en orden o se sale del disco, no hay pistas y no se escribe el campo
        for malo in [&[][..], &[(20, 5, &b"\0"[..]), (10, 5, b"\0")], &[(0, 0, b"\0")], &[(0, 5, b"\0"), (90, 5, b"\0")]] {
            let m = crate::metadatos::leer(lector(con_pistas(iso(&datos, false), malo)), "iso");
            assert!(m.pistas.is_empty() && m.titulo.is_some() && !serde_json::to_string(&m).unwrap().contains("pistas"));
        }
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
        let mut f = Flujo { hay: l.frames_present().unwrap(), lector: l, dst: None, tamano, pos: 0, trama: None, otra: None, danos: Default::default() };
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

    /// Comprimido sin pérdida: suena lo mismo, muestra por muestra, también al saltar y con un trozo dañado
    #[test]
    fn con_dst_suena_lo_mismo() {
        let (dff, datos) = senal_dff(0.8);
        let con_dst = iso(&datos, true);
        assert!(con_dst.len() < iso(&datos, false).len());
        for ext in ["iso", ""] {
            let mut a = abrir_bytes(con_dst.clone(), ext);
            assert_eq!((a.info.codec.as_deref(), a.info.canales, a.info.duracion_ms), (Some("DSD"), Some(2), Some(800)));
            assert!(a.info.decodificador.contains("(DST)"), "{}", a.info.decodificador);
            let c = correr(&mut a, SIN_BUSQUEDA);
            assert_eq!(c.fin, FinDecodificacion::FinNormal);
            let e = correr(&mut abrir_bytes(dff.clone(), "dff"), SIN_BUSQUEDA);
            assert!(c.salida == e.salida);
            assert_eq!(c.avisos.len(), e.avisos.len(), "{:?}", c.avisos);
            for ms in [1, 300, 777] {
                let (c, e) = (correr(&mut abrir_bytes(con_dst.clone(), ext), ms), correr(&mut abrir_bytes(dff.clone(), "dff"), ms));
                assert!(c.salida == e.salida && c.ms == e.ms, "a {ms} ms");
            }
            let m = crate::metadatos::leer(lector(con_dst.clone()), ext);
            assert_eq!((m.album.as_deref(), m.duracion_ms, m.codec.as_deref(), m.canales), (Some("Álbum"), Some(800), Some("DSD"), Some(2)));
        }

        // Una trama que se lee bien del disco, pero no se descomprime: la 30, en silencio y con aviso
        let mut tramas: Vec<Vec<u8>> = datos.chunks_exact(2 * FRAME_BYTES).map(a_dst).collect();
        tramas[30].truncate(2100);
        let c = correr(&mut abrir_bytes(iso_con(&tramas, true), "iso"), SIN_BUSQUEDA);
        let e = correr(&mut abrir_bytes(dff, "dff"), SIN_BUSQUEDA);
        let (entero, trama) = (e.salida, 2 * 352_800 / 75);
        assert_eq!((c.salida.len(), c.fin), (entero.len(), FinDecodificacion::FinNormal));
        assert!(c.salida[..29 * trama] == entero[..29 * trama] && c.salida[33 * trama..] == entero[33 * trama..]);
        assert!(c.salida != entero && c.avisos.len() > e.avisos.len(), "{:?}", c.avisos);
    }

    /// Se dice por qué no suena, y en la biblioteca sale con su nombre y su duración
    #[test]
    fn lo_que_no_se_puede_leer_se_avisa() {
        // Con segmentos, que Nepantla Codecs no lee
        let mut tramas: Vec<Vec<u8>> = senal_dff(0.8).1.chunks_exact(2 * FRAME_BYTES).map(a_dst).collect();
        tramas.iter_mut().for_each(|t| t[0] = 0b1110_0000);
        let con_dst = iso_con(&tramas, true);
        for ext in ["iso", ""] {
            let e = decodificador::abrir(lector(con_dst.clone()), ext).err().unwrap();
            assert_eq!(e.codigo, "CODEC_NO_SOPORTADO");
            assert!(e.mensaje.starts_with("Formato aún no compatible: SACD con un DST que no se sabe leer"), "{}", e.mensaje);
            let m = crate::metadatos::leer(lector(con_dst.clone()), ext);
            assert_eq!((m.album.as_deref(), m.duracion_ms, m.canales), (Some("Álbum"), Some(800), Some(2)));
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
