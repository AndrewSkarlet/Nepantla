//! Abre cualquier contenedor. Casi todos los lee Symphonia; los que en ella fallaban los lee Nepantla Codecs, con la misma
//! interfaz, así que el resto del motor no los distingue.

use std::io::{ErrorKind, Read, Seek, SeekFrom};

use nepantla_codecs::{mpeg, Error};
use symphonia::core::errors::{Error as ErrorSym, Result, SeekErrorKind};
use symphonia::core::formats::probe::Hint;
use symphonia::core::formats::{FormatInfo, FormatOptions, FormatReader, MediaInfo, SeekMode, SeekTo, SeekedTo, Track};
use symphonia::core::io::MediaSourceStream;
use symphonia::core::meta::{ChapterGroup, Metadata, MetadataLog, MetadataOptions};
use symphonia::core::packet::Packet;
use symphonia::core::units::{Duration, Timestamp};

type Flujo = MediaSourceStream<'static>;

/// Abre el contenedor desde el principio del archivo
pub fn abrir(mut flujo: Flujo, extension: &str) -> Result<Box<dyn FormatReader + 'static>> {
    let declara = mp3_dice_cuanto_dura(&mut flujo)?;
    let formato = con_symphonia(flujo, extension)?;
    if matches!(formato.format_info().short_name, "mp1" | "mp2" | "mp3") && declara != Some(true) {
        return mp3_contado(formato, extension);
    }
    Ok(formato)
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
/// velocidad variable puede faltar el final. Este cuenta las tramas de verdad. Las etiquetas son las que ya leyó Symphonia
struct Mp3Contado {
    lector: mpeg::Reader<Flujo>,
    formato: &'static FormatInfo,
    info: MediaInfo,
    pista: [Track; 1],
    etiquetas: MetadataLog,
    capitulos: Option<ChapterGroup>,
}

/// None: no empieza como un MP3 (o tiene algo antes), así que no se sabe. Vuelve al inicio
fn mp3_dice_cuanto_dura(flujo: &mut Flujo) -> Result<Option<bool>> {
    let mut b = [0u8; 3];
    let leidos = flujo.read(&mut b)?;
    flujo.seek(SeekFrom::Start(0))?;
    if leidos < 3 || &b != b"ID3" && (b[0] != 0xff || b[1] & 0xe0 != 0xe0) {
        return Ok(None);
    }
    let dice = mpeg::declares_its_length(&mut *flujo);
    flujo.seek(SeekFrom::Start(0))?;
    dice.map_err(error)
}

fn mp3_contado(mut formato: Box<dyn FormatReader + 'static>, extension: &str) -> Result<Box<dyn FormatReader + 'static>> {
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
    (pista.num_frames, pista.duration) = (None, Some(Duration::new(lector.frames())));
    let formato = match nombre {
        "mp1" => &FormatInfo { format: symphonia::core::formats::well_known::FORMAT_ID_MP1, short_name: "mp1", long_name: "MPEG Audio Layer 1" },
        "mp2" => &FormatInfo { format: symphonia::core::formats::well_known::FORMAT_ID_MP2, short_name: "mp2", long_name: "MPEG Audio Layer 2" },
        _ => &FormatInfo { format: symphonia::core::formats::well_known::FORMAT_ID_MP3, short_name: "mp3", long_name: "MPEG Audio Layer 3" },
    };
    Ok(Box::new(Mp3Contado { lector, formato, info: MediaInfo::default(), pista: [pista], etiquetas, capitulos }))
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
        let (id, dura) = (self.pista[0].id, Duration::new(self.lector.header().frames as u64));
        let paquete = self.lector.next_packet().map_err(error)?;
        Ok(paquete.map(|(datos, primero)| Packet::new(id, Timestamp::new(primero as i64), dura, datos)))
    }

    fn seek(&mut self, _: SeekMode, a: SeekTo) -> Result<SeekedTo> {
        let (track_id, required_ts) = marca_pedida(a, &self.pista)?;
        let pedido = u64::try_from(required_ts.get()).ok().filter(|p| *p <= self.lector.frames());
        let pedido = pedido.ok_or(ErrorSym::SeekError(SeekErrorKind::OutOfRange))?;
        let real = self.lector.seek_to_decode(pedido).map_err(error)?;
        Ok(SeekedTo { track_id, required_ts, actual_ts: Timestamp::new(real as i64) })
    }

    fn into_inner<'s>(self: Box<Self>) -> MediaSourceStream<'s>
    where
        Self: 's,
    {
        self.lector.into_inner()
    }
}
