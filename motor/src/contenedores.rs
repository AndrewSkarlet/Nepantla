//! Abre cualquier contenedor. Casi todos los lee Symphonia; los que en ella fallaban los lee Nepantla Codecs, con la misma
//! interfaz, así que el resto del motor no los distingue.

use std::io::{ErrorKind, Read, Seek, SeekFrom};
use std::sync::atomic::{AtomicU64, Ordering::Relaxed};
use std::sync::{Arc, Mutex};

use nepantla_codecs::{matroska, mp4, mpeg, ogg, pcm, Error};
use symphonia::core::audio::{Channels, Position};
use symphonia::core::codecs::audio::well_known::*;
use symphonia::core::codecs::audio::{AudioCodecId, AudioCodecParameters};
use symphonia::core::codecs::video::VideoCodecParameters;
use symphonia::core::codecs::subtitle::SubtitleCodecParameters;
use symphonia::core::codecs::CodecParameters;
use symphonia::core::errors::{Error as ErrorSym, Result, SeekErrorKind};
use symphonia::core::formats::probe::Hint;
use symphonia::core::formats::{Attachment, FileAttachment, FormatInfo, FormatOptions, FormatReader, MediaInfo, SeekMode, SeekTo, SeekedTo, Track, TrackFlags};
use symphonia::core::io::{MediaSource, MediaSourceStream};
use symphonia::core::meta::{ChapterGroup, Metadata, MetadataBuilder, MetadataInfo, MetadataLog, MetadataOptions, MetadataRevision, StandardTag, StandardVisualKey, Tag, Visual};
use symphonia::core::packet::Packet;
use symphonia::core::units::{Duration, TimeBase, Timestamp};

use crate::convertida::{Convertida, Destino, FRAMES_MAX};

type Flujo = MediaSourceStream<'static>;

/// Cuántas canciones de un mismo archivo no se pudieron leer y se saltaron, sin contar las que ya se dijeron
pub type Saltadas = Arc<AtomicU64>;

/// Abre el contenedor desde el principio del archivo
pub fn abrir(flujo: Flujo, extension: &str) -> Result<Box<dyn FormatReader + 'static>> {
    abrir_contando(flujo, extension, &Saltadas::default())
}

/// `abrir`, y en `saltadas` se suman las canciones que haya que saltarse, al abrir o al llegar a ellas
pub fn abrir_contando(mut flujo: Flujo, extension: &str, saltadas: &Saltadas) -> Result<Box<dyn FormatReader + 'static>> {
    // En vivo no hay final que mirar ni tramas que contar
    if !flujo.is_seekable() {
        return con_symphonia(flujo, extension).map(sin_duracion_inventada);
    }
    let mut firma = [0u8; 12];
    let leidos = leer_lo_que_haya(&mut flujo, &mut firma)?;
    flujo.seek(SeekFrom::Start(0))?;
    if let Some(inicio) = inicio_tras_id3(&mut flujo)? {
        let sin_etiqueta = Desde::nuevo(flujo, inicio)?;
        return abrir_contando(MediaSourceStream::new(Box::new(sin_etiqueta), Default::default()), extension, saltadas);
    }
    let formato: Result<Box<dyn FormatReader + 'static>> = match &firma[..leidos] {
        [b'I', b'D', b'3', ..] | [0xff, 0xe0..=0xff, ..] => {
            let declara = mpeg::declares_its_length(&mut flujo);
            flujo.seek(SeekFrom::Start(0))?;
            con_tramas_contadas(con_symphonia(flujo, extension)?, declara.map_err(error)?, extension, Some(saltadas))
        }
        [b'F', b'O', b'R', b'M', ..] | [b'c', b'a', b'f', b'f', ..] => {
            let pcm = pcm::find(&mut flujo);
            flujo.seek(SeekFrom::Start(0))?;
            match pcm.map_err(error)?.filter(|p| p.frames_present < p.frames).and_then(|p| Some((p, codec_pcm(&p)?))) {
                Some((p, codec)) => Ok(Box::new(PcmPropio::nuevo(flujo, p, codec, &firma[..4])?)),
                None => con_symphonia(flujo, extension),
            }
        }
        [b'R', b'F', b'6', b'4', ..] | [b'B', b'W', b'6', b'4', ..] => {
            let pcm = pcm::find(&mut flujo).map_err(error)?.and_then(|p| Some((p, codec_pcm(&p)?)));
            let (pcm, codec) = pcm.ok_or(ErrorSym::Unsupported("rf64: format"))?;
            // Lo demás del archivo, como un WAV normal sin audio: de ahí salen las etiquetas
            let resto = pcm::without_samples(&mut flujo).map_err(error)?.unwrap_or_default();
            flujo.seek(SeekFrom::Start(0))?;
            let mut lector = PcmPropio::nuevo(flujo, pcm, codec, &firma[..4])?;
            let resto = MediaSourceStream::new(Box::new(std::io::Cursor::new(resto)), Default::default());
            if let Ok(mut f) = con_symphonia(resto, "wav") {
                lector.etiquetas = etiquetas_leidas(&mut *f);
            }
            Ok(Box::new(lector))
        }
        [0x1a, 0x45, 0xdf, 0xa3, ..] => Ok(Box::new(Mka::abrir(flujo, extension)?)),
        [b'O', b'g', b'g', b'S', ..] => {
            let mut flujo = ogg_hasta_su_ultima_pagina(flujo)?;
            let inicios = ogg::parts(&mut flujo).map_err(error)?;
            let largo = flujo.seek(SeekFrom::End(0))?;
            let partes: Vec<_> = inicios.iter().copied().zip(inicios.iter().skip(1).copied().chain([largo])).collect();
            flujo.seek(SeekFrom::Start(0))?;
            if partes.len() > 1 { Encadenado::abrir(flujo, Pegados::Ogg, &partes, extension, saltadas, None) } else { con_symphonia(flujo, extension) }
        }
        [_, _, _, _, b'f', b't', b'y', b'p', ..] | [_, _, _, _, b'm', b'o', b'o', b'v', ..] => {
            // Si no se entiende, lo dirá Symphonia
            let pistas = mp4::tracks(&mut flujo).unwrap_or_default();
            flujo.seek(SeekFrom::Start(0))?;
            Ok(con_recortes(con_symphonia(flujo, extension)?, &pistas))
        }
        _ => con_tramas_contadas(con_symphonia(flujo, extension)?, None, extension, Some(saltadas)),
    };
    formato.map(sin_duracion_inventada)
}

/// Lo mismo, solo para leer sus etiquetas: sin contar las tramas de un MP3 que no dice cuánto dura, que es lo que tarda
pub fn abrir_para_etiquetas(mut flujo: Flujo, extension: &str) -> Result<Box<dyn FormatReader + 'static>> {
    let mut firma = [0u8; 4];
    let leidos = leer_lo_que_haya(&mut flujo, &mut firma)?;
    flujo.seek(SeekFrom::Start(0))?;
    let es_mp3 = matches!(&firma[..leidos], [b'I', b'D', b'3', ..] | [0xff, 0xe0..=0xff, ..]) && inicio_tras_id3(&mut flujo)?.is_none();
    if es_mp3 { con_symphonia(flujo, extension) } else { abrir(flujo, extension) }
}

/// Un `.aac` suelto no dice cuánto dura: Symphonia lo calcula con el tamaño de unas pocas tramas y lo da como exacto. Vale para
/// enseñarlo; para decidir si falta audio o dónde acaba, no
fn sin_duracion_inventada(formato: Box<dyn FormatReader + 'static>) -> Box<dyn FormatReader + 'static> {
    if formato.format_info().short_name != "aac" {
        return formato;
    }
    let pistas = formato.tracks().iter().cloned().map(|p| Track { num_frames: None, ..p }).collect();
    Box::new(ConPistas { formato, pistas })
}

/// Dónde empieza un Matroska o un MP4 al que otro programa le puso una etiqueta ID3 delante. Sus posiciones cuentan desde ahí:
/// leído desde el principio no abre, o abre y no suena
pub(crate) fn inicio_tras_id3<R: Read + Seek + ?Sized>(f: &mut R) -> std::io::Result<Option<u64>> {
    let mut b = [0u8; 10];
    f.seek(SeekFrom::Start(0))?;
    let mut inicio = None;
    if leer_lo_que_haya(f, &mut b)? == b.len() && b.starts_with(b"ID3") {
        let pie = if b[5] & 0x10 != 0 { 10 } else { 0 };
        // El tamaño va en 4 bytes de 7 bits, sin la cabecera de 10
        let fin = 10 + pie + b[6..10].iter().fold(0, |s, x| s << 7 | (x & 0x7f) as u64);
        f.seek(SeekFrom::Start(fin))?;
        let n = leer_lo_que_haya(f, &mut b[..8])?;
        inicio = matches!(&b[..n], [0x1a, 0x45, 0xdf, 0xa3, ..] | [_, _, _, _, b'f', b't', b'y', b'p']).then_some(fin);
    }
    f.seek(SeekFrom::Start(0))?;
    Ok(inicio)
}

/// Un archivo sin sus primeros bytes
struct Desde {
    interno: Flujo,
    inicio: u64,
}

impl Desde {
    fn nuevo(mut interno: Flujo, inicio: u64) -> std::io::Result<Self> {
        interno.seek(SeekFrom::Start(inicio))?;
        Ok(Self { interno, inicio })
    }
}

impl Read for Desde {
    fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> {
        self.interno.read(b)
    }
}

impl Seek for Desde {
    fn seek(&mut self, pos: SeekFrom) -> std::io::Result<u64> {
        let pos = match pos {
            SeekFrom::Start(p) => SeekFrom::Start(p.checked_add(self.inicio).ok_or(ErrorKind::InvalidInput)?),
            otro => otro,
        };
        let en = self.interno.seek(pos)?;
        // Antes del principio no hay nada
        en.checked_sub(self.inicio).ok_or_else(|| ErrorKind::InvalidInput.into())
    }
}

impl MediaSource for Desde {
    fn is_seekable(&self) -> bool { self.interno.is_seekable() }
    fn byte_len(&self) -> Option<u64> { self.interno.byte_len().map(|n| n.saturating_sub(self.inicio)) }
}

fn leer_lo_que_haya<R: Read + ?Sized>(flujo: &mut R, b: &mut [u8]) -> std::io::Result<usize> {
    let mut n = 0;
    while n < b.len() {
        match flujo.read(&mut b[n..])? {
            0 => break,
            k => n += k,
        }
    }
    Ok(n)
}

fn con_symphonia(flujo: Flujo, extension: &str) -> Result<Box<dyn FormatReader + 'static>> {
    let mut pista = Hint::new();
    if !extension.is_empty() {
        pista.with_extension(extension);
    }
    symphonia::default::get_probe().probe(&pista, flujo, FormatOptions::default(), MetadataOptions::default())
}

/// Un error de la librería, como lo daría Symphonia
fn error(e: Error) -> ErrorSym {
    match e {
        Error::Io(e) => ErrorSym::IoError(e.into()),
        Error::Truncated => ErrorSym::IoError(ErrorKind::UnexpectedEof.into()),
        Error::Unsupported(e) => ErrorSym::Unsupported(e),
        Error::Invalid(e) => ErrorSym::DecodeError(e),
        _ => ErrorSym::DecodeError("nepantla codecs"),
    }
}

/// Las etiquetas que ya leyó otro lector del mismo archivo
fn etiquetas_leidas(formato: &mut dyn FormatReader) -> MetadataLog {
    let mut todas = MetadataLog::default();
    let mut m = formato.metadata();
    loop {
        if let Some(r) = m.current() {
            todas.push(r.clone());
        }
        if m.pop().is_none() {
            return todas;
        }
    }
}

/// La marca que se pide al buscar, en la escala de la pista
fn marca_pedida(a: SeekTo, pistas: &[Track]) -> Result<(u32, Timestamp)> {
    let (id, marca) = match a {
        SeekTo::Timestamp { ts, track_id } => (track_id, Some(ts)),
        SeekTo::Time { time, track_id } => {
            let pista = track_id.map_or(pistas.first(), |id| pistas.iter().find(|p| p.id == id));
            let pista = pista.ok_or(ErrorSym::SeekError(SeekErrorKind::InvalidTrack))?;
            (pista.id, pista.time_base.and_then(|b| b.calc_timestamp(time)))
        }
    };
    marca.map(|m| (id, m)).ok_or(ErrorSym::SeekError(SeekErrorKind::OutOfRange))
}

// ---------- MP3 que no dice cuánto dura ----------

/// Symphonia estima la duración de un MP3 sin Xing ni VBRI con sus primeras tramas, y corta el audio ahí: en uno de
/// velocidad variable puede faltar el final. Y en varios MP3 pegados, donde acaba el primero, que solo cuenta lo suyo. Este
/// cuenta las tramas de verdad. Las etiquetas son las que ya leyó Symphonia
struct Mp3Contado {
    lector: mpeg::Reader<Flujo>,
    /// Lo que agregó el codificador al principio, si el primero lo dice
    retardo: u64,
    formato: &'static FormatInfo,
    info: MediaInfo,
    pista: [Track; 1],
    etiquetas: MetadataLog,
    capitulos: Option<ChapterGroup>,
}

/// `declara`: si el archivo dice cuánto dura. None = no empieza como un MP3 (o tiene algo antes), así que no se sabe.
/// `pegados`: si son varios de distinta frecuencia o canales, se encadenan (y ahí van los que se salten). None = no se mira
fn con_tramas_contadas(mut formato: Box<dyn FormatReader + 'static>, declara: Option<bool>, extension: &str, pegados: Option<&Saltadas>) -> Result<Box<dyn FormatReader + 'static>> {
    if !matches!(formato.format_info().short_name, "mp1" | "mp2" | "mp3") || declara == Some(true) {
        return Ok(formato);
    }
    let etiquetas = etiquetas_leidas(&mut *formato);
    let (nombre, mut pista, capitulos) = (formato.format_info().short_name, formato.tracks()[0].clone(), formato.chapters().cloned());
    let mut flujo = formato.into_inner();
    flujo.seek(SeekFrom::Start(0))?;
    let lector = mpeg::Reader::open(flujo).map_err(error)?;
    if lector.says_its_length() {
        let mut flujo = lector.into_inner();
        flujo.seek(SeekFrom::Start(0))?;
        return con_symphonia(flujo, extension);
    }
    let lector = match pegados.filter(|_| !lector.is_uniform()) {
        Some(saltadas) => {
            let mut flujo = lector.into_inner();
            let partes: Vec<_> = mpeg::parts(&mut flujo).map_err(error)?.iter().map(|p| (p.start, p.end)).collect();
            flujo.seek(SeekFrom::Start(0))?;
            if partes.len() > 1 {
                // Con las etiquetas que ya se leyeron: están antes del audio, y las partes son solo audio
                return Encadenado::abrir(flujo, Pegados::Mp3, &partes, extension, saltadas, Some((etiquetas, capitulos)));
            }
            mpeg::Reader::open(flujo).map_err(error)?
        }
        None => lector,
    };
    // El retardo del primero se quita, como hace Symphonia. Lo que hay entre uno y otro no: son unos 50 ms de silencio
    let retardo = pista.delay.map_or(0, |d| d as u64).min(lector.frames());
    (pista.num_frames, pista.duration, pista.padding) = (None, Some(Duration::new(lector.frames() - retardo)), None);
    let formato = match nombre {
        "mp1" => &FormatInfo { format: symphonia::core::formats::well_known::FORMAT_ID_MP1, short_name: "mp1", long_name: "MPEG Audio Layer 1" },
        "mp2" => &FormatInfo { format: symphonia::core::formats::well_known::FORMAT_ID_MP2, short_name: "mp2", long_name: "MPEG Audio Layer 2" },
        _ => &FormatInfo { format: symphonia::core::formats::well_known::FORMAT_ID_MP3, short_name: "mp3", long_name: "MPEG Audio Layer 3" },
    };
    Ok(Box::new(Mp3Contado { lector, retardo, formato, info: MediaInfo::default(), pista: [pista], etiquetas, capitulos }))
}

impl FormatReader for Mp3Contado {
    fn format_info(&self) -> &FormatInfo {
        self.formato
    }

    fn media_info(&self) -> &MediaInfo {
        &self.info
    }

    fn metadata(&mut self) -> Metadata<'_> {
        self.etiquetas.metadata()
    }

    fn chapters(&self) -> Option<&ChapterGroup> {
        self.capitulos.as_ref()
    }

    fn tracks(&self) -> &[Track] {
        &self.pista
    }

    fn next_packet(&mut self) -> Result<Option<Packet>> {
        let (id, dura, retardo) = (self.pista[0].id, self.lector.header().frames as u64, self.retardo);
        let paquete = self.lector.next_packet().map_err(error)?;
        Ok(paquete.map(|(datos, primero)| {
            let sobra = retardo.saturating_sub(primero).min(dura);
            let mut p = Packet::new(id, Timestamp::new(primero as i64 - retardo as i64), Duration::new(dura - sobra), datos);
            p.trim_start = Duration::new(sobra);
            p
        }))
    }

    fn seek(&mut self, _: SeekMode, a: SeekTo) -> Result<SeekedTo> {
        let (track_id, required_ts) = marca_pedida(a, &self.pista)?;
        let pedido = required_ts.get().checked_add(self.retardo as i64).and_then(|p| u64::try_from(p).ok()).filter(|p| *p <= self.lector.frames());
        let pedido = pedido.ok_or(ErrorSym::SeekError(SeekErrorKind::OutOfRange))?;
        let real = self.lector.seek_to_decode(pedido).map_err(error)?;
        Ok(SeekedTo { track_id, required_ts, actual_ts: Timestamp::new(real as i64 - self.retardo as i64) })
    }

    fn into_inner<'s>(self: Box<Self>) -> MediaSourceStream<'s>
    where
        Self: 's,
    {
        self.lector.into_inner()
    }
}

// ---------- MP4: lo que agregó el codificador ----------

/// El lector de Symphonia, con las pistas corregidas
struct ConPistas {
    formato: Box<dyn FormatReader + 'static>,
    pistas: Vec<Track>,
}

/// Symphonia lee la lista de edición y no la usa: el retardo y el relleno van en cada pista
fn con_recortes(formato: Box<dyn FormatReader + 'static>, declaradas: &[mp4::Track]) -> Box<dyn FormatReader + 'static> {
    let mut pistas = formato.tracks().to_vec();
    for p in &mut pistas {
        let audio = p.codec_params.as_ref().is_some_and(|c| c.audio().is_some());
        let recorte = declaradas.iter().find(|d| audio && d.id == p.id).and_then(|d| d.trim());
        if let Some((Ok(retardo), Ok(relleno))) = recorte.map(|r| (r.delay.try_into(), r.padding.unwrap_or(0).try_into())) {
            p.delay = Some(retardo);
            // Por fragmentos no se sabe cuánto sobra al final
            p.padding = recorte.and_then(|r| r.padding).map(|_| relleno);
        }
        corregir_frecuencia_aac(p);
    }
    Box::new(ConPistas { formato, pistas })
}

/// La frecuencia de un MP4 va en 16 bits: con 88.2 o 96 kHz no cabe, y FFmpeg escribe 0 (otros, la mitad). En AAC manda la de su
/// configuración, y con ella se sabe también cuántos frames hay
fn corregir_frecuencia_aac(p: &mut Track) {
    let Some(CodecParameters::Audio(a)) = &mut p.codec_params else { return };
    if a.codec != CODEC_ID_AAC {
        return;
    }
    let Some(config) = a.extra_data.as_deref().and_then(ConfiguracionAac::leer) else { return };
    let declarada = a.sample_rate.unwrap_or(0);
    let buena = match config.con_sbr {
        // HE-AAC que lo dice: lo que sale es la de su SBR. La del archivo puede ser cualquiera de las dos
        Some(_) if declarada > 0 => return,
        Some(sbr) => sbr,
        // Un HE-AAC puede no decirlo, y entonces su configuración da la mitad de lo que suena, que es lo que dice el archivo
        None if declarada == config.frecuencia || declarada == 2 * config.frecuencia => return,
        None => config.frecuencia,
    };
    if buena == 0 {
        return;
    }
    a.with_sample_rate(buena);
    // Un frame por unidad de tiempo: la duración los cuenta. Si no, no se sabe
    let exacta = p.time_base.is_some_and(|b| Some(b) == TimeBase::try_from_recip(buena));
    p.num_frames = p.duration.filter(|_| exacta).map(|d| d.get());
}

/// Lo que se usa del AudioSpecificConfig (ISO/IEC 14496-3, 1.6.2.1)
#[derive(Debug, PartialEq)]
struct ConfiguracionAac {
    frecuencia: u32,
    /// La que sale al agregar el SBR, si declara que lo lleva
    con_sbr: Option<u32>,
}

impl ConfiguracionAac {
    fn leer(datos: &[u8]) -> Option<Self> {
        const FRECUENCIAS: [u32; 13] = [96_000, 88_200, 64_000, 48_000, 44_100, 32_000, 24_000, 22_050, 16_000, 12_000, 11_025, 8_000, 7_350];
        let mut en = 0;
        let mut bits = |n: usize| {
            let v = (en..en + n).try_fold(0u32, |v, i| Some(v << 1 | (*datos.get(i / 8)? >> (7 - i % 8) & 1) as u32));
            en += n;
            v
        };
        let tipo = match bits(5)? {
            31 => 32 + bits(6)?,
            t => t,
        };
        let frecuencia = |bits: &mut dyn FnMut(usize) -> Option<u32>| match bits(4)? {
            15 => bits(24),
            i => FRECUENCIAS.get(i as usize).copied(),
        };
        let nucleo = frecuencia(&mut bits)?;
        // En medio van los canales, en 4 bits, que aquí no importan
        let con_sbr = if matches!(tipo, 5 | 29) { bits(4).and_then(|_| frecuencia(&mut bits)) } else { None };
        Some(Self { frecuencia: nucleo, con_sbr })
    }
}

impl FormatReader for ConPistas {
    fn format_info(&self) -> &FormatInfo {
        self.formato.format_info()
    }

    fn media_info(&self) -> &MediaInfo {
        self.formato.media_info()
    }

    fn attachments(&self) -> &[Attachment] {
        self.formato.attachments()
    }

    fn chapters(&self) -> Option<&ChapterGroup> {
        self.formato.chapters()
    }

    fn metadata(&mut self) -> Metadata<'_> {
        self.formato.metadata()
    }

    fn seek(&mut self, modo: SeekMode, a: SeekTo) -> Result<SeekedTo> {
        self.formato.seek(modo, a)
    }

    fn tracks(&self) -> &[Track] {
        &self.pistas
    }

    fn next_packet(&mut self) -> Result<Option<Packet>> {
        self.formato.next_packet()
    }

    fn into_inner<'s>(self: Box<Self>) -> MediaSourceStream<'s>
    where
        Self: 's,
    {
        self.formato.into_inner()
    }
}

// ---------- Ogg cortado ----------

/// Symphonia busca la última página al final del archivo, y cortado puede no haber ninguna entera cerca: se le da
/// hasta donde termina la última que sí lo está
fn ogg_hasta_su_ultima_pagina(mut flujo: Flujo) -> Result<Flujo> {
    let ultima = ogg::last_page(&mut flujo).map_err(error)?;
    let largo = flujo.seek(SeekFrom::End(0))?;
    flujo.seek(SeekFrom::Start(0))?;
    Ok(match ultima.filter(|u| u.end < largo) {
        Some(u) => MediaSourceStream::new(Box::new(crate::decodificador::Recortado::nuevo(Box::new(flujo), u.end)), Default::default()),
        None => flujo,
    })
}

/// La marca de la última página entera de esa pista: dónde acaba lo que hay. No la llevan las páginas en que no termina ningún
/// paquete, y las de otra pista (la imagen de un video) cuentan en otra unidad
fn ultima_marca(flujo: &mut Flujo, pista: u32) -> Option<u64> {
    let largo = flujo.seek(SeekFrom::End(0)).ok()?;
    // Una página ocupa 65 KB como mucho
    let mirar = largo.min(256 << 10);
    flujo.seek(SeekFrom::Start(largo - mirar)).ok()?;
    let mut cola = Vec::new();
    flujo.take(mirar).read_to_end(&mut cola).ok()?;
    (0..cola.len().saturating_sub(26)).rev().filter(|i| cola[*i..].starts_with(b"OggS\0") && cola[i + 14..i + 18] == pista.to_le_bytes()).find_map(|i| {
        let tabla = cola.get(i + 27..i + 27 + cola[i + 26] as usize)?;
        let entera = i + 27 + tabla.len() + tabla.iter().map(|x| *x as usize).sum::<usize>() <= cola.len();
        let marca = i64::from_le_bytes(cola[i + 6..i + 14].try_into().ok()?);
        (entera && marca > 0).then_some(marca as u64)
    })
}

// ---------- Varias canciones en un archivo ----------

/// De qué son las canciones
#[derive(Clone, Copy, PartialEq)]
enum Pegados {
    Ogg,
    Mp3,
}

impl Pegados {
    /// Una sola, en su trozo del archivo
    fn abrir_una(self, mut flujo: Flujo, extension: &str) -> Result<Box<dyn FormatReader + 'static>> {
        if self == Self::Ogg {
            return con_symphonia(flujo, extension);
        }
        let declara = mpeg::declares_its_length(&mut flujo);
        flujo.seek(SeekFrom::Start(0))?;
        con_tramas_contadas(con_symphonia(flujo, extension)?, declara.map_err(error)?, extension, None)
    }

    /// La marca donde acaba. En Ogg, todo por sus marcas: una grabación de la radio empieza a media canción (con la marca que
    /// llevaba) y acaba en medio de otra (sin la página final, que es de donde Symphonia saca cuánto dura)
    fn acaba(self, trozo: &mut Flujo, pista: &Track) -> Option<i64> {
        let dice = pista.num_frames.or(pista.duration.map(|d| d.get()));
        let fin = if self == Self::Ogg { ultima_marca(trozo, pista.id).or(pista.num_frames) } else { dice };
        fin.and_then(|n| i64::try_from(n).ok())
    }
}

/// Un Ogg puede traer varias canciones, una detrás de otra (lo que se graba de una radio, o archivos pegados). Symphonia se
/// queda en la primera: la pista cambia de número y las marcas vuelven a 0. Aquí salen como una sola pista seguida. Al pasar
/// de una a otra pide reiniciar el decodificador (`ResetRequired`), y en `tracks` están los parámetros de la que sigue.
///
/// También varios MP3 pegados, si cambian de frecuencia o de canales: Symphonia se quedaba en el primero.
///
/// Las que no son como la primera (otro códec, otra frecuencia u otros canales) salen ya decodificadas y pasadas a su formato: la
/// sesión no puede cambiar a media pista.
///
/// La que no se puede leer se salta, y la primera es la primera que se pueda leer. Cuántas fueron va en `saltadas`
struct Encadenado {
    archivo: Compartido,
    de: Pegados,
    extension: String,
    partes: Vec<Parte>,
    actual: usize,
    lector: LectorDeParte,
    destino: Destino,
    formato: FormatInfo,
    pista: [Track; 1],
    /// Se pasó a otra y falta decirlo
    cambio: bool,
    info: MediaInfo,
    etiquetas: MetadataLog,
    capitulos: Option<ChapterGroup>,
    saltadas: Saltadas,
}

/// Quién lee la canción que suena
enum LectorDeParte {
    Directo(Box<dyn FormatReader + 'static>),
    /// Mutex: solo para poder pasarlo entre hilos
    Convertido(Box<Mutex<Convertida>>),
}

struct Parte {
    desde: u64,
    hasta: u64,
    pista: Track,
    /// Si no es como la primera, cuántos frames suenan de ella, a su frecuencia
    convertida: Option<u64>,
    /// Lo que se suma a sus marcas para que sigan a las de la anterior, y dónde acaba con ellas
    inicio: i64,
    fin: i64,
    /// Abrió la primera vez y ya no
    mala: bool,
}

/// ¿Es por esa canción? Si lo que no se pudo leer es el almacenamiento, las demás tampoco van a poder
fn es_de_la_cancion(e: &ErrorSym) -> bool {
    !matches!(e, ErrorSym::IoError(e) if e.kind() != ErrorKind::UnexpectedEof)
}

/// Más que esto no es una colección de canciones
const PARTES_MAX: usize = 1_000;

impl Encadenado {
    /// `trozos`: dónde empieza y acaba cada una. `de_todas`: las etiquetas y los capítulos, si no son los de la primera
    fn abrir(flujo: Flujo, de: Pegados, trozos: &[(u64, u64)], extension: &str, saltadas: &Saltadas, de_todas: Option<(MetadataLog, Option<ChapterGroup>)>)
        -> Result<Box<dyn FormatReader + 'static>> {
        let archivo = Compartido::nuevo(flujo)?;
        let mut partes: Vec<Parte> = Vec::new();
        let (mut primero, mut fallo) = (None, None);
        let mut omitidas = 0;
        for (desde, hasta) in trozos.iter().copied().take(PARTES_MAX) {
            let formato = match de.abrir_una(archivo.trozo(desde, hasta), extension) {
                Ok(f) => f,
                Err(e) if !es_de_la_cancion(&e) => return Err(e),
                Err(e) => {
                    fallo = fallo.or(Some(e));
                    omitidas += 1;
                    continue;
                }
            };
            // Sin audio no es una canción
            let Some(pista) = formato.default_track(symphonia::core::formats::TrackType::Audio).cloned() else { continue };
            let Some(acaba) = de.acaba(&mut archivo.trozo(desde, hasta), &pista) else { continue };
            let empieza = pista.start_ts.get().max(0);
            // Lo que agrega Opus al principio, si es que está
            let empieza = empieza.max(retardo_opus(&pista));
            if acaba < empieza {
                continue;
            }
            let antes = partes.last().map(|p| p.fin);
            if let Some(primera) = partes.first().filter(|p| !se_pueden_seguir(&p.pista, &pista)) {
                let suenan = (acaba - empieza) as u64;
                let convertida = destino_de(&primera.pista).and_then(|(destino, pcm)| {
                    Some((Convertida::abrir(Box::new(archivo.trozo(desde, hasta)), extension, destino, suenan)?, pcm))
                });
                let Some((c, pcm)) = convertida else {
                    omitidas += 1;
                    continue;
                };
                let (inicio, mut pista) = (antes.unwrap_or(0), pista);
                pista.codec_params = Some(CodecParameters::Audio(pcm));
                partes.push(Parte { desde, hasta, inicio, fin: inicio.saturating_add(c.frames().min(i64::MAX as u64) as i64), pista, convertida: Some(suenan), mala: false });
                continue;
            }
            // La primera conserva sus marcas. En las demás, lo primero que suena va donde acabó la anterior
            let inicio = antes.map_or(0, |fin| fin - empieza);
            partes.push(Parte { desde, hasta, inicio, fin: inicio.saturating_add(acaba), pista, convertida: None, mala: false });
            primero = primero.or(Some(formato));
        }
        let destino = partes.first().and_then(|p| destino_de(&p.pista)).map(|(d, _)| d);
        saltadas.fetch_add(omitidas, Relaxed);
        let (Some(mut formato), Some(destino), true) = (primero, destino, partes.len() > 1) else {
            // Con una sola que suena, o que no dice su frecuencia, no hay nada que encadenar
            return match (partes.first(), fallo) {
                (Some(p), _) => de.abrir_una(archivo.trozo(p.desde, p.hasta), extension),
                (None, Some(e)) => Err(e),
                (None, None) => con_symphonia(archivo.trozo(0, archivo.largo), extension),
            };
        };
        let (etiquetas, capitulos) = de_todas.unwrap_or_else(|| (etiquetas_leidas(&mut *formato), formato.chapters().cloned()));
        let info_formato = *formato.format_info();
        let mut pista = partes[0].pista.clone();
        // Como lo da Symphonia: la marca donde acaba. En MP3 sale de contar tramas, y si alguna no se decodifica serían menos:
        // no sirve para decidir si falta audio
        pista.num_frames = partes.last().map(|p| p.fin as u64);
        pista.duration = pista.num_frames.map(Duration::new);
        pista.num_frames = pista.num_frames.filter(|_| de == Pegados::Ogg);
        pista.padding = None;
        let (lector, formato) = (LectorDeParte::Directo(formato), info_formato);
        Ok(Box::new(Self { archivo, de, extension: extension.into(), partes, actual: 0, lector, destino, formato, pista: [pista], cambio: false, info: MediaInfo::default(), etiquetas, capitulos, saltadas: saltadas.clone() }))
    }

    fn ir_a(&mut self, parte: usize) -> Result<()> {
        let p = &self.partes[parte];
        let trozo = self.archivo.trozo(p.desde, p.hasta);
        self.lector = if let Some(frames) = p.convertida {
            let c = Convertida::abrir(Box::new(trozo), &self.extension, self.destino.clone(), frames);
            LectorDeParte::Convertido(Box::new(Mutex::new(c.ok_or(ErrorSym::Unsupported("one of the songs of the file"))?)))
        } else {
            LectorDeParte::Directo(self.de.abrir_una(trozo, &self.extension)?)
        };
        self.pista[0].codec_params = p.pista.codec_params.clone();
        (self.actual, self.cambio) = (parte, true);
        Ok(())
    }

    /// A la primera que abra desde `parte`. `false`: ya no queda ninguna
    fn ir_a_la_que_se_pueda(&mut self, parte: usize) -> Result<bool> {
        for i in parte..self.partes.len() {
            if self.partes[i].mala {
                continue;
            }
            match self.ir_a(i) {
                Ok(()) => return Ok(true),
                Err(e) if !es_de_la_cancion(&e) => return Err(e),
                Err(_) => {
                    self.partes[i].mala = true;
                    self.saltadas.fetch_add(1, Relaxed);
                }
            }
        }
        Ok(false)
    }
}

/// Mismo códec, frecuencia y canales: basta con otro decodificador
fn se_pueden_seguir(a: &Track, b: &Track) -> bool {
    let datos = |t: &Track| t.codec_params.as_ref()?.audio().map(|p| (p.codec, p.sample_rate, p.channels.as_ref().map(|c| c.count())));
    datos(a).is_some() && datos(a) == datos(b)
}

/// El formato de la primera canción, al que se pasan las distintas, y los parámetros del PCM en que salen
fn destino_de(pista: &Track) -> Option<(Destino, AudioCodecParameters)> {
    let p = pista.codec_params.as_ref()?.audio()?;
    let (frecuencia, canales) = (p.sample_rate.filter(|f| *f > 0)?, p.channels.clone().filter(|c| c.count() > 0)?);
    let posiciones = match &canales {
        Channels::Positioned(m) => crate::contratos::posiciones_de_mascara(m.bits()),
        _ => Vec::new(),
    };
    let mut pcm = AudioCodecParameters::new();
    pcm.for_codec(CODEC_ID_PCM_F64LE).with_sample_rate(frecuencia).with_channels(canales.clone()).with_max_frames_per_packet(FRAMES_MAX as u64);
    Some((Destino { frecuencia, canales: canales.count(), posiciones }, pcm))
}

/// Lo que hay que quitar del principio de un Opus
fn retardo_opus(pista: &Track) -> i64 {
    let datos = pista.codec_params.as_ref().and_then(|p| p.audio()?.extra_data.as_deref());
    datos.and_then(crate::decodificador::retardo_de_opus).unwrap_or(0) as i64
}

impl FormatReader for Encadenado {
    fn format_info(&self) -> &FormatInfo {
        &self.formato
    }

    fn media_info(&self) -> &MediaInfo {
        &self.info
    }

    fn metadata(&mut self) -> Metadata<'_> {
        self.etiquetas.metadata()
    }

    fn chapters(&self) -> Option<&ChapterGroup> {
        self.capitulos.as_ref()
    }

    fn tracks(&self) -> &[Track] {
        &self.pista
    }

    fn next_packet(&mut self) -> Result<Option<Packet>> {
        loop {
            if std::mem::take(&mut self.cambio) {
                return Err(ErrorSym::ResetRequired);
            }
            let parte = &self.partes[self.actual];
            let quedan = self.actual + 1 < self.partes.len();
            let siguiente = match &mut self.lector {
                LectorDeParte::Directo(f) => f.next_packet(),
                LectorDeParte::Convertido(c) => c.get_mut().unwrap_or_else(|e| e.into_inner()).siguiente().map(|s| s.map(|(en, muestras)| {
                    let datos: Vec<u8> = muestras.iter().flat_map(|x| x.to_le_bytes()).collect();
                    Packet::new(parte.pista.id, Timestamp::new(en as i64), Duration::new((muestras.len() / self.destino.canales) as u64), datos)
                })),
            };
            let sigue = match siguiente {
                Ok(Some(mut p)) if p.track_id == parte.pista.id => {
                    p.track_id = self.pista[0].id;
                    p.pts = Timestamp::new(p.pts.get().saturating_add(parte.inicio));
                    return Ok(Some(p));
                }
                Ok(Some(_)) => true,
                Ok(None) if quedan => self.ir_a_la_que_se_pueda(self.actual + 1)?,
                // Una de en medio que no está entera, o que de ahí en adelante no se entiende
                Err(e) if quedan && es_de_la_cancion(&e) => self.ir_a_la_que_se_pueda(self.actual + 1)?,
                otro => return otro,
            };
            if !sigue {
                return Ok(None);
            }
        }
    }

    fn seek(&mut self, modo: SeekMode, a: SeekTo) -> Result<SeekedTo> {
        let (track_id, required_ts) = marca_pedida(a, &self.pista)?;
        // El final justo es de la última
        let pedido = required_ts.get();
        let parte = self.partes.iter().position(|p| pedido < p.fin).or((pedido == self.partes[self.partes.len() - 1].fin).then_some(self.partes.len() - 1));
        let parte = parte.ok_or(ErrorSym::SeekError(SeekErrorKind::OutOfRange))?;
        if parte != self.actual && !self.ir_a_la_que_se_pueda(parte)? {
            return Err(ErrorSym::SeekError(SeekErrorKind::OutOfRange));
        }
        // Si no se pudo abrir la pedida, desde el principio de la que sigue
        let pedido = if self.actual > parte { pedido.max(self.partes[self.actual - 1].fin) } else { pedido };
        let p = &self.partes[self.actual];
        let real = p.inicio + match &mut self.lector {
            LectorDeParte::Directo(f) => f.seek(modo, SeekTo::Timestamp { ts: Timestamp::new(pedido - p.inicio), track_id: p.pista.id })?.actual_ts.get(),
            LectorDeParte::Convertido(c) => c.get_mut().unwrap_or_else(|e| e.into_inner()).buscar((pedido - p.inicio).max(0) as u64)? as i64,
        };
        Ok(SeekedTo { track_id, required_ts, actual_ts: Timestamp::new(real) })
    }

    fn into_inner<'s>(self: Box<Self>) -> MediaSourceStream<'s>
    where
        Self: 's,
    {
        self.archivo.trozo(0, self.archivo.largo)
    }
}

/// Un archivo del que se leen varios trozos, cada uno como si fuera un archivo entero
#[derive(Clone)]
struct Compartido {
    flujo: std::sync::Arc<std::sync::Mutex<Flujo>>,
    largo: u64,
}

impl Compartido {
    fn nuevo(mut flujo: Flujo) -> std::io::Result<Self> {
        let largo = flujo.seek(SeekFrom::End(0))?;
        Ok(Self { flujo: std::sync::Arc::new(std::sync::Mutex::new(flujo)), largo })
    }

    fn trozo(&self, desde: u64, hasta: u64) -> Flujo {
        MediaSourceStream::new(Box::new(Trozo { archivo: self.clone(), desde, hasta, en: desde }), Default::default())
    }
}

struct Trozo {
    archivo: Compartido,
    desde: u64,
    hasta: u64,
    /// Dónde va, contando desde el principio del archivo
    en: u64,
}

impl Read for Trozo {
    fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> {
        let cabe = b.len().min(self.hasta.saturating_sub(self.en) as usize);
        if cabe == 0 {
            return Ok(0);
        }
        let mut flujo = self.archivo.flujo.lock().unwrap_or_else(|e| e.into_inner());
        flujo.seek(SeekFrom::Start(self.en))?;
        let n = flujo.read(&mut b[..cabe])?;
        self.en += n as u64;
        Ok(n)
    }
}

impl Seek for Trozo {
    fn seek(&mut self, pos: SeekFrom) -> std::io::Result<u64> {
        let en = match pos {
            SeekFrom::Start(p) => self.desde.checked_add(p),
            SeekFrom::Current(d) => self.en.checked_add_signed(d),
            SeekFrom::End(d) => self.hasta.checked_add_signed(d),
        };
        self.en = en.filter(|en| *en >= self.desde).ok_or(ErrorKind::InvalidInput)?;
        Ok(self.en - self.desde)
    }
}

impl MediaSource for Trozo {
    fn is_seekable(&self) -> bool { true }
    fn byte_len(&self) -> Option<u64> { Some(self.hasta - self.desde) }
}

// ---------- AIFF y CAF cortados, y RF64 ----------

/// Symphonia no abre un AIFF o un CAF al que le falta el final: al abrir se salta el audio, para ver qué hay detrás.
/// Este lee las muestras que hay. También las de un RF64 (el WAV de más de 4 GB), que Symphonia no conoce
struct PcmPropio {
    flujo: Flujo,
    pcm: pcm::Pcm,
    formato: &'static FormatInfo,
    info: MediaInfo,
    pista: [Track; 1],
    etiquetas: MetadataLog,
    siguiente: u64,
}

const FRAMES_POR_PAQUETE: u64 = 1152;

fn codec_pcm(p: &pcm::Pcm) -> Option<AudioCodecId> {
    use pcm::Encoding::*;
    Some(match (p.encoding, p.bits, p.little_endian) {
        (Signed, 8, _) => CODEC_ID_PCM_S8,
        (Signed, 16, false) => CODEC_ID_PCM_S16BE,
        (Signed, 16, true) => CODEC_ID_PCM_S16LE,
        (Signed, 24, false) => CODEC_ID_PCM_S24BE,
        (Signed, 24, true) => CODEC_ID_PCM_S24LE,
        (Signed, 32, false) => CODEC_ID_PCM_S32BE,
        (Signed, 32, true) => CODEC_ID_PCM_S32LE,
        (Unsigned, 8, _) => CODEC_ID_PCM_U8,
        (Float, 32, false) => CODEC_ID_PCM_F32BE,
        (Float, 32, true) => CODEC_ID_PCM_F32LE,
        (Float, 64, false) => CODEC_ID_PCM_F64BE,
        (Float, 64, true) => CODEC_ID_PCM_F64LE,
        (ALaw, ..) => CODEC_ID_PCM_ALAW,
        (MuLaw, ..) => CODEC_ID_PCM_MULAW,
        _ => return None,
    })
}

impl PcmPropio {
    fn nuevo(flujo: Flujo, pcm: pcm::Pcm, codec: AudioCodecId, firma: &[u8]) -> Result<Self> {
        let mut p = AudioCodecParameters::new();
        p.for_codec(codec).with_sample_rate(pcm.sample_rate).with_max_frames_per_packet(FRAMES_POR_PAQUETE);
        let posiciones = Position::from_bits(pcm.speakers as u64).filter(|m| m.bits().count_ones() == pcm.channels);
        p.with_channels(match pcm.channels {
            _ if posiciones.is_some() => Channels::Positioned(posiciones.unwrap_or(Position::FRONT_LEFT)),
            1 => Channels::Positioned(Position::FRONT_LEFT),
            2 => Channels::Positioned(Position::FRONT_LEFT | Position::FRONT_RIGHT),
            n => Channels::Discrete(n as u16),
        });
        if !matches!(pcm.encoding, pcm::Encoding::ALaw | pcm::Encoding::MuLaw) {
            p.with_bits_per_sample(pcm.bits).with_bits_per_coded_sample(pcm.bits);
        }
        let mut pista = Track::new(0);
        // La que declara: con ella se sabe que está incompleto
        pista.with_codec_params(CodecParameters::Audio(p)).with_num_frames(pcm.frames);
        pista.time_base = TimeBase::try_from_recip(pcm.sample_rate);
        let formato = if firma == b"caff" {
            &FormatInfo { format: symphonia::core::formats::well_known::FORMAT_ID_CAF, short_name: "caf", long_name: "Core Audio Format" }
        } else if firma != b"FORM" {
            &FormatInfo { format: symphonia::core::formats::well_known::FORMAT_ID_WAVE, short_name: "wave", long_name: "Waveform Audio File Format (RF64)" }
        } else {
            &FormatInfo { format: symphonia::core::formats::well_known::FORMAT_ID_AIFF, short_name: "aiff", long_name: "Audio Interchange File Format" }
        };
        let mut este = Self { flujo, pcm, formato, info: MediaInfo::default(), pista: [pista], etiquetas: MetadataLog::default(), siguiente: 0 };
        este.ir_a(0)?;
        Ok(este)
    }

    fn ir_a(&mut self, frame: u64) -> Result<()> {
        // Más allá de lo que hay no hay nada, pero se puede ir: quien lee ve que ahí se acaba
        let byte = self.pcm.start + frame.min(self.pcm.frames_present) * self.pcm.frame_size() as u64;
        self.flujo.seek(SeekFrom::Start(byte))?;
        self.siguiente = frame;
        Ok(())
    }
}

impl FormatReader for PcmPropio {
    fn format_info(&self) -> &FormatInfo {
        self.formato
    }

    fn media_info(&self) -> &MediaInfo {
        &self.info
    }

    fn metadata(&mut self) -> Metadata<'_> {
        self.etiquetas.metadata()
    }

    fn tracks(&self) -> &[Track] {
        &self.pista
    }

    fn next_packet(&mut self) -> Result<Option<Packet>> {
        let frames = self.pcm.frames_present.saturating_sub(self.siguiente).min(FRAMES_POR_PAQUETE);
        if frames == 0 {
            return Ok(None);
        }
        let mut datos = vec![0; frames as usize * self.pcm.frame_size()];
        self.flujo.read_exact(&mut datos)?;
        let marca = Timestamp::new(self.siguiente as i64);
        self.siguiente += frames;
        Ok(Some(Packet::new(0, marca, Duration::new(frames), datos)))
    }

    fn seek(&mut self, _: SeekMode, a: SeekTo) -> Result<SeekedTo> {
        let (track_id, required_ts) = marca_pedida(a, &self.pista)?;
        let pedido = u64::try_from(required_ts.get()).ok().filter(|p| *p <= self.pcm.frames);
        self.ir_a(pedido.ok_or(ErrorSym::SeekError(SeekErrorKind::OutOfRange))?)?;
        Ok(SeekedTo { track_id, required_ts, actual_ts: required_ts })
    }

    fn into_inner<'s>(self: Box<Self>) -> MediaSourceStream<'s>
    where
        Self: 's,
    {
        self.flujo
    }
}

// ---------- Matroska ----------

/// En Symphonia, buscar en un Matroska caía en otro sitio, no se leía cuánto sobra al final y uno cortado no abría. Este
/// es el de Nepantla Codecs. Sus etiquetas también se confundían (`etiquetas_mka`): de Symphonia salen solo los capítulos
/// y los adjuntos, si puede leerlos
struct Mka {
    lector: matroska::Reader<Flujo>,
    info: MediaInfo,
    pistas: Vec<Track>,
    /// Lo que agregó el codificador al principio de cada una, en su escala
    retardos: Vec<i64>,
    etiquetas: MetadataLog,
    capitulos: Option<ChapterGroup>,
    adjuntos: Vec<Attachment>,
}

fn copia(a: &Attachment) -> Option<Attachment> {
    match a {
        Attachment::File(f) => Some(Attachment::File(FileAttachment {
            name: f.name.clone(), description: f.description.clone(), media_type: f.media_type.clone(), data: f.data.clone(),
        })),
        #[allow(unreachable_patterns)]
        _ => None,
    }
}

/// Bloques dañados de corrido que se saltan antes de darlo por perdido
const DANOS_SEGUIDOS_MAX: usize = 1_000;

impl Mka {
    fn abrir(flujo: Flujo, extension: &str) -> Result<Self> {
        let mut lector = matroska::Reader::open(flujo).map_err(error)?;
        // Lo que no se pueda leer de ellas no impide que suene
        let mut etiquetas = MetadataLog::default();
        let (leidas, imagenes) = (lector.tags().unwrap_or_default(), lector.pictures().unwrap_or_default());
        etiquetas.push(etiquetas_mka(lector.title(), &leidas, imagenes, lector.tracks()));
        let (mut capitulos, mut adjuntos) = (None, Vec::new());
        // Sin su audio, Symphonia también las lee de uno cortado
        if let Ok(b) = lector.without_packets() {
            let flujo = MediaSourceStream::new(Box::new(std::io::Cursor::new(b)), Default::default());
            if let Ok(f) = con_symphonia(flujo, extension) {
                (capitulos, adjuntos) = (f.chapters().cloned(), f.attachments().iter().filter_map(copia).collect());
            }
        }
        let unidad = lector.time_unit();
        let base = u32::try_from(unidad).ok().and_then(|n| TimeBase::try_new(n, 1_000_000_000)).map(|b| b.reduce());
        let base = base.ok_or(ErrorSym::Unsupported("mkv: time unit"))?;
        let mut info = MediaInfo::new();
        info.with_time_base(base);
        if let Some(dura) = lector.duration() {
            info.with_duration(Duration::new(dura.round() as u64));
        }
        let pistas = lector.tracks().iter().map(|p| pista_mka(p, base)).collect();
        let retardos = lector.tracks().iter().map(|p| (p.delay / unidad) as i64).collect();
        Ok(Self { lector, info, pistas, retardos, etiquetas, capitulos, adjuntos })
    }

    fn retardo(&self, pista: u64) -> i64 {
        self.pistas.iter().position(|p| p.id as u64 == pista).map_or(0, |i| self.retardos[i])
    }

    fn paquete(&self, p: matroska::Packet) -> Packet {
        let marca = Timestamp::new(p.time.saturating_sub(self.retardo(p.track)));
        let frecuencia = self.pistas.iter().find(|t| t.id as u64 == p.track)
            .and_then(|t| t.codec_params.as_ref()?.audio()?.sample_rate).unwrap_or(0);
        let mut paquete = Packet::new(p.track as u32, marca, Duration::new(p.duration), p.data);
        // Lo que sobra va en nanosegundos, y los decodificadores lo quitan en muestras
        let sobra = (p.padding as u128 * frecuencia as u128 + 500_000_000) / 1_000_000_000;
        paquete.trim_end = Duration::new(sobra as u64);
        paquete
    }
}

fn pista_mka(p: &matroska::Track, base: TimeBase) -> Track {
    let mut pista = Track::new(u32::try_from(p.number).unwrap_or(u32::MAX));
    pista.with_time_base(base).with_language(&p.language);
    if p.default {
        pista.with_flags(TrackFlags::DEFAULT);
    }
    // Una pista que no se puede leer va sin parámetros: se sabe que está
    let parametros = match (p.kind, &p.audio) {
        (matroska::TrackKind::Audio, Some(audio)) if !p.encoded => audio_mka(p, audio).map(CodecParameters::Audio),
        (matroska::TrackKind::Video, _) => Some(CodecParameters::Video(VideoCodecParameters::default())),
        (matroska::TrackKind::Subtitles, _) => Some(CodecParameters::Subtitle(SubtitleCodecParameters::new())),
        _ => None,
    };
    if let Some(parametros) = parametros {
        pista.with_codec_params(parametros);
        // Ponerle los parámetros le cambia la escala
        pista.with_time_base(base);
    }
    pista
}

fn audio_mka(p: &matroska::Track, audio: &matroska::Audio) -> Option<AudioCodecParameters> {
    let codec = match (&p.codec[..], audio.bits) {
        ("A_MPEG/L1", _) => CODEC_ID_MP1,
        ("A_MPEG/L2", _) => CODEC_ID_MP2,
        ("A_MPEG/L3", _) => CODEC_ID_MP3,
        ("A_FLAC", _) => CODEC_ID_FLAC,
        ("A_OPUS", _) => CODEC_ID_OPUS,
        ("A_VORBIS", _) => CODEC_ID_VORBIS,
        ("A_ALAC", _) => CODEC_ID_ALAC,
        ("A_AC3" | "A_AC3/BSID9" | "A_AC3/BSID10", _) => CODEC_ID_AC3,
        ("A_EAC3", _) => CODEC_ID_EAC3,
        ("A_TRUEHD", _) => CODEC_ID_TRUEHD,
        ("A_TTA1", _) => CODEC_ID_TTA,
        ("A_WAVPACK4", _) => CODEC_ID_WAVPACK,
        ("A_MPC", _) => CODEC_ID_MUSEPACK,
        (c, _) if c.starts_with("A_AAC") => CODEC_ID_AAC,
        (c, _) if c.starts_with("A_DTS") => CODEC_ID_DCA,
        ("A_PCM/INT/LIT", Some(8)) => CODEC_ID_PCM_U8,
        ("A_PCM/INT/LIT", Some(16)) => CODEC_ID_PCM_S16LE,
        ("A_PCM/INT/LIT", Some(24)) => CODEC_ID_PCM_S24LE,
        ("A_PCM/INT/LIT", Some(32)) => CODEC_ID_PCM_S32LE,
        ("A_PCM/INT/BIG", Some(16)) => CODEC_ID_PCM_S16BE,
        ("A_PCM/INT/BIG", Some(24)) => CODEC_ID_PCM_S24BE,
        ("A_PCM/INT/BIG", Some(32)) => CODEC_ID_PCM_S32BE,
        ("A_PCM/FLOAT/IEEE", Some(32)) => CODEC_ID_PCM_F32LE,
        ("A_PCM/FLOAT/IEEE", Some(64)) => CODEC_ID_PCM_F64LE,
        _ => return None,
    };
    // Sin canales, o con más de los que caben, la cabecera está mal: no se inventa cuántos son
    let canales = u16::try_from(audio.channels).ok().filter(|c| *c > 0)?;
    let mut a = AudioCodecParameters::new();
    a.for_codec(codec).with_sample_rate(audio.sample_rate.round() as u32).with_channels(Channels::Discrete(canales));
    if let Some(bits) = audio.bits {
        use symphonia::core::audio::sample::SampleFormat as F;
        a.with_bits_per_sample(bits);
        a.sample_format = match (codec, bits) {
            (CODEC_ID_PCM_F32LE, _) => Some(F::F32),
            (CODEC_ID_PCM_F64LE, _) => Some(F::F64),
            (CODEC_ID_PCM_U8, _) => Some(F::U8),
            (_, 8) => Some(F::S8),
            (_, 16) => Some(F::S16),
            (_, 24) => Some(F::S24),
            (_, 32) => Some(F::S32),
            _ => None,
        };
    }
    let extra = match codec {
        CODEC_ID_VORBIS => cabeceras_vorbis(&p.private)?,
        CODEC_ID_FLAC => streaminfo(&p.private)?.to_vec(),
        _ => p.private.clone(),
    };
    if !extra.is_empty() {
        a.with_extra_data(extra.into_boxed_slice());
    }
    Some(a)
}

/// Las tres cabeceras de Vorbis van juntas, con los tamaños de las dos primeras delante. El decodificador quiere la
/// primera y la última
fn cabeceras_vorbis(b: &[u8]) -> Option<Vec<u8>> {
    let mut resto = b.strip_prefix(&[2])?;
    let mut largo = || {
        let largas = resto.iter().position(|x| *x != 255)?;
        let n = 255 * largas + resto[largas] as usize;
        resto = &resto[largas + 1..];
        Some(n)
    };
    let (primera, segunda) = (largo()?, largo()?);
    Some([resto.get(..primera)?, resto.get(primera + segunda..)?].concat())
}

/// El bloque STREAMINFO, que es el primero después de la firma
fn streaminfo(b: &[u8]) -> Option<&[u8]> {
    let mut b = b.strip_prefix(b"fLaC")?;
    loop {
        let (cabecera, resto) = b.split_first_chunk::<4>()?;
        let (datos, resto) = resto.split_at_checked(u32::from_be_bytes([0, cabecera[1], cabecera[2], cabecera[3]]) as usize)?;
        if cabecera[0] & 0x7f == 0 {
            return Some(datos).filter(|d| d.len() == 34);
        }
        b = resto;
    }
}

/// Las etiquetas de un Matroska, con los nombres que entiende el resto del motor.
///
/// En la norma, lo que no dice de qué nivel es habla del álbum. ffmpeg no lo dice nunca y escribe juntas las de la canción y las del
/// álbum: leído al pie de la letra (como hace Symphonia), el artista salía como el del disco, y el título y el álbum se perdían.
/// Aquí lo que no dice su nivel es de la canción, y solo es del álbum si su nombre lo dice.
fn etiquetas_mka(titulo: Option<&str>, etiquetas: &[matroska::Tag], imagenes: Vec<matroska::Picture>, pistas: &[matroska::Track]) -> MetadataRevision {
    const ALBUM: Option<u64> = Some(50);
    const PARTE: Option<u64> = Some(40);
    const CANCION: Option<u64> = Some(30);
    // Las de un capítulo o las del video no hablan de la canción
    let es_audio = |n: u64| pistas.iter().any(|p| p.number == n && p.kind == matroska::TrackKind::Audio);
    let sirven: Vec<_> = etiquetas.iter().filter(|e| match e.target {
        matroska::Target::File => true,
        matroska::Target::Track(n) => es_audio(n),
        matroska::Target::Other => false,
    }).filter(|e| !e.value.trim().is_empty()).collect();
    let en = |nombres: &[&str], nivel: Option<u64>| sirven.iter()
        .find(|e| e.level == nivel && nombres.iter().any(|n| e.name.eq_ignore_ascii_case(n))).map(|e| e.value.trim());
    let cualquiera = |nombres: &[&str]| [CANCION, None, ALBUM].iter().find_map(|n| en(nombres, *n));

    let mut revision = MetadataBuilder::new(MetadataInfo {
        metadata: symphonia::core::meta::well_known::METADATA_ID_MATROSKA, short_name: "matroska", long_name: "Matroska",
    });
    let mut poner = |nombre: &str, valor: Option<&str>, estandar: fn(Arc<String>) -> StandardTag| if let Some(v) = valor {
        revision.add_tag(Tag::new_from_parts(nombre, v, Some(estandar(Arc::new(v.to_string())))));
    };
    let titulo = titulo.map(str::trim).filter(|t| !t.is_empty());
    let del_album = cualquiera(&["ALBUM"]).or(en(&["TITLE"], ALBUM));
    poner("TITLE", en(&["TITLE"], CANCION).or(titulo).or(en(&["TITLE"], None)).or(en(&["TITLE"], ALBUM)), StandardTag::TrackTitle);
    poner("ALBUM", del_album, StandardTag::Album);
    // El del álbum vale para la canción si ella no dice el suyo
    poner("ARTIST", cualquiera(&["ARTIST"]).or_else(|| cualquiera(&["LEAD_PERFORMER"])), StandardTag::Artist);
    poner("ALBUM_ARTIST", cualquiera(&["ALBUM_ARTIST", "ALBUMARTIST", "ALBUM ARTIST"]).or(en(&["ARTIST"], ALBUM)), StandardTag::AlbumArtist);
    poner("GENRE", cualquiera(&["GENRE"]), StandardTag::Genre);
    poner("COMPOSER", cualquiera(&["COMPOSER"]), StandardTag::Composer);
    poner("DATE", ["DATE", "DATE_RELEASED", "DATE_RECORDED", "YEAR"].iter().find_map(|n| cualquiera(&[*n])), StandardTag::ReleaseDate);
    // «3/12» es la 3
    let numero = |v: Option<&str>| v?.split('/').next()?.trim().parse::<u64>().ok();
    let pista = en(&["PART_NUMBER"], CANCION).or(en(&["PART_NUMBER"], None)).or_else(|| cualquiera(&["TRACKNUMBER", "TRACK"]));
    if let Some(n) = numero(pista) {
        revision.add_tag(Tag::new_from_parts("PART_NUMBER", n, Some(StandardTag::TrackNumber(n))));
    }
    if let Some(n) = numero(cualquiera(&["DISC", "DISCNUMBER"]).or(en(&["PART_NUMBER"], PARTE))) {
        revision.add_tag(Tag::new_from_parts("DISC", n, Some(StandardTag::DiscNumber(n))));
    }
    // Todas, con su nombre: de ahí salen el BPM, la advertencia, el medio… La ganancia de la norma no dice en su nombre de qué es
    for e in &sirven {
        let (nombre, del_disco) = (e.name.to_ascii_uppercase(), e.level == ALBUM);
        let valor = Arc::new(e.value.clone());
        let estandar = match nombre.as_str() {
            "REPLAYGAIN_GAIN" if del_disco => Some(StandardTag::ReplayGainAlbumGain(valor)),
            "REPLAYGAIN_PEAK" if del_disco => Some(StandardTag::ReplayGainAlbumPeak(valor)),
            "REPLAYGAIN_GAIN" | "REPLAYGAIN_TRACK_GAIN" => Some(StandardTag::ReplayGainTrackGain(valor)),
            "REPLAYGAIN_PEAK" | "REPLAYGAIN_TRACK_PEAK" => Some(StandardTag::ReplayGainTrackPeak(valor)),
            "REPLAYGAIN_ALBUM_GAIN" => Some(StandardTag::ReplayGainAlbumGain(valor)),
            "REPLAYGAIN_ALBUM_PEAK" => Some(StandardTag::ReplayGainAlbumPeak(valor)),
            _ => None,
        };
        revision.add_tag(Tag::new_from_parts(e.name.as_str(), e.value.as_str(), estandar));
    }
    // La portada se llama «cover»; lo demás puede ser cualquier imagen
    for i in imagenes.into_iter().filter(|i| i.data.len() <= crate::metadatos::PORTADA_MAX) {
        let frente = i.name.is_empty() || i.name.to_ascii_lowercase().starts_with("cover.");
        revision.add_visual(Visual {
            media_type: Some(i.media_type), dimensions: None, color_mode: None, usage: frente.then_some(StandardVisualKey::FrontCover),
            tags: Vec::new(), data: i.data.into_boxed_slice(),
        });
    }
    revision.build()
}

impl FormatReader for Mka {
    fn format_info(&self) -> &FormatInfo {
        &FormatInfo { format: symphonia::core::formats::well_known::FORMAT_ID_MKV, short_name: "matroska", long_name: "Matroska / WebM" }
    }

    fn media_info(&self) -> &MediaInfo {
        &self.info
    }

    fn attachments(&self) -> &[Attachment] {
        &self.adjuntos
    }

    fn chapters(&self) -> Option<&ChapterGroup> {
        self.capitulos.as_ref()
    }

    fn metadata(&mut self) -> Metadata<'_> {
        self.etiquetas.metadata()
    }

    fn tracks(&self) -> &[Track] {
        &self.pistas
    }

    fn next_packet(&mut self) -> Result<Option<Packet>> {
        for _ in 0..DANOS_SEGUIDOS_MAX {
            match self.lector.next_packet() {
                Ok(Some(p)) => return Ok(Some(self.paquete(p))),
                Ok(None) if self.lector.is_cut() => return Err(ErrorSym::IoError(ErrorKind::UnexpectedEof.into())),
                Ok(None) => return Ok(None),
                Err(e @ Error::Io(_)) => return Err(error(e)),
                // Se sigue con lo que hay después: el motor nota el hueco por las marcas
                Err(_) => {}
            }
        }
        Err(ErrorSym::DecodeError("mkv: too much damage"))
    }

    fn seek(&mut self, _: SeekMode, a: SeekTo) -> Result<SeekedTo> {
        let (track_id, required_ts) = marca_pedida(a, &self.pistas)?;
        let retardo = self.retardo(track_id as u64);
        let real = self.lector.seek(track_id as u64, required_ts.get().saturating_add(retardo)).map_err(error)?;
        let real = real.ok_or(ErrorSym::SeekError(SeekErrorKind::OutOfRange))?;
        Ok(SeekedTo { track_id, required_ts, actual_ts: Timestamp::new(real.saturating_sub(retardo)) })
    }

    fn into_inner<'s>(self: Box<Self>) -> MediaSourceStream<'s>
    where
        Self: 's,
    {
        self.lector.into_inner()
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    /// Una marca imposible, con el retardo de Opus que se le resta
    #[test]
    fn matroska_con_una_marca_imposible() {
        let bytes = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/pruebas/formatos/opus.mka")).unwrap();
        let mut m = Mka::abrir(MediaSourceStream::new(Box::new(std::io::Cursor::new(bytes)), Default::default()), "mka").unwrap();
        assert!(m.retardos[0] > 0);
        let mut p = m.lector.next_packet().unwrap().unwrap();
        p.time = i64::MIN;
        assert_eq!(m.paquete(p).pts.get(), i64::MIN);
    }

    /// Las etiquetas de cada nivel van a su sitio, y las de un capítulo o del video no se mezclan
    #[test]
    fn las_etiquetas_de_matroska_segun_su_nivel() {
        use matroska::{Tag as E, Target, Track as P, TrackKind};
        let e = |name: &str, value: &str, level, target| E { name: name.into(), value: value.into(), level, target };
        let pista = |number, kind| {
            let mut p = P::default();
            (p.number, p.kind) = (number, kind);
            p
        };
        let pistas = [pista(1, TrackKind::Audio), pista(2, TrackKind::Video)];
        let leer = |titulo, etiquetas: &[E]| {
            let r = etiquetas_mka(titulo, etiquetas, Vec::new(), &pistas);
            let rg = crate::replaygain::de_etiquetas(r.media.tags.iter());
            let std: Vec<_> = r.media.tags.into_iter().filter_map(|t| t.std).map(|t| format!("{t:?}")).filter(|t| !t.starts_with("ReplayGain")).collect();
            (std, rg)
        };
        // Como lo escribe quien sigue la norma
        let (std, rg) = leer(Some("Archivo"), &[
            e("TITLE", "El disco", Some(50), Target::File), e("ARTIST", "La banda", Some(50), Target::File), e("REPLAYGAIN_GAIN", "-7.00 dB", Some(50), Target::File),
            e("TITLE", "Capítulo", Some(30), Target::Other), e("TITLE", "Video", Some(30), Target::Track(2)),
            e("TITLE", "Canción", Some(30), Target::Track(1)), e("ARTIST", "Quien canta", Some(30), Target::Track(1)),
            e("PART_NUMBER", "2", Some(40), Target::File), e("PART_NUMBER", "5", Some(30), Target::Track(1)), e("REPLAYGAIN_GAIN", "-4.00 dB", Some(30), Target::Track(1)),
        ]);
        assert_eq!(std, ["TrackTitle(\"Canción\")", "Album(\"El disco\")", "Artist(\"Quien canta\")", "AlbumArtist(\"La banda\")", "TrackNumber(5)", "DiscNumber(2)"]);
        assert_eq!((rg.pista_db, rg.album_db), (Some(-4.0), Some(-7.0)));
        // Como lo escribe ffmpeg: sin decir el nivel, y el título aparte
        let (std, rg) = leer(Some("Canción"), &[
            e("ARTIST", "Quien canta", None, Target::File), e("ALBUM", "El disco", None, Target::File), e("DISC", "1/2", None, Target::File),
            e("REPLAYGAIN_TRACK_GAIN", "-4.00 dB", None, Target::File), e("GENRE", " ", None, Target::File),
        ]);
        assert_eq!(std, ["TrackTitle(\"Canción\")", "Album(\"El disco\")", "Artist(\"Quien canta\")", "DiscNumber(1)"]);
        assert_eq!((rg.pista_db, rg.album_db), (Some(-4.0), None));
        assert!(leer(None, &[]).0.is_empty());
    }

    #[test]
    fn la_frecuencia_de_un_aac_es_la_de_su_configuracion() {
        // Lo que dice el MP4, su configuración, y lo que tiene que salir
        let (lc_96, lc_88, lc_48, lc_22) = ([0x10, 0x10], [0x10, 0x90], [0x11, 0x90], [0x13, 0x90]);
        // HE-AAC que lo declara: 24 kHz, y 48 con su SBR. Y una frecuencia escrita con sus 24 bits
        let (he, a_mano) = ([0x2b, 0x11, 0x88], [0x17, 0x80, 0xbb, 0x80, 0x10]);
        for (declara, config, sale) in [
            (0, &lc_96[..], 96_000), (48_000, &lc_96, 96_000), (30_464, &lc_96, 96_000), (0, &lc_88, 88_200), (48_000, &lc_48, 48_000),
            (44_100, &lc_22, 44_100), (22_050, &lc_22, 22_050), (0, &he, 48_000), (48_000, &he, 48_000), (24_000, &he, 24_000), (0, &a_mano, 96_000),
            (0, &[], 0), (0, &[0x17], 0),
        ] {
            let mut a = AudioCodecParameters::new();
            a.for_codec(CODEC_ID_AAC).with_sample_rate(declara).with_extra_data(config.into());
            let mut p = Track::new(1);
            p.with_codec_params(CodecParameters::Audio(a)).with_duration(Duration::new(1_000));
            p.time_base = TimeBase::try_from_recip(96_000);
            corregir_frecuencia_aac(&mut p);
            let frecuencia = p.codec_params.as_ref().and_then(|c| c.audio()?.sample_rate);
            assert_eq!(frecuencia, Some(sale), "{declara} {config:?}");
            assert_eq!(p.num_frames, (sale == 96_000).then_some(1_000), "{declara} {config:?}");
        }
    }
}
