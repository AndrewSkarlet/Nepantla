//! Metadatos y portada de un archivo, sin decodificar audio (0.12.0, bloque 5b).
//!
//! La biblioteca de la app viene de MediaStore, que no indexa APE, WavPack ni DSD. Para
//! los archivos que la app encuentra por su cuenta, Core lee aquí título, artista,
//! álbum, número de pista y disco, año, género, duración y la portada:
//! - Symphonia: comentarios Vorbis (FLAC, Ogg, Opus), átomos MP4, ID3v2 de MP3, AIFF.
//! - APE, WavPack y Musepack: APEv2 al final del archivo (la portada es un ítem binario).
//! - DSF: el ID3v2 al que apunta la cabecera; DFF: el bloque «ID3 »; WAV: el bloque `id3 `.
//!
//! Solo lee: nunca escribe en los archivos del usuario.

use std::io::{Read, Seek, SeekFrom};

use serde::Serialize;
use symphonia::core::formats::{FormatReader, TrackType};
use symphonia::core::io::{MediaSource, MediaSourceStream};
use symphonia::core::meta::{RawValue, StandardTag, StandardVisualKey};

use crate::propios::Tipo;

/// Una canción dentro del archivo, según su propio índice. En cuadros (75 por segundo), como los trozos de un `.cue`
#[derive(Clone, Debug, Default, PartialEq, Serialize)]
pub struct PistaDelIndice {
    pub numero: u32,
    pub titulo: Option<String>,
    pub artista: Option<String>,
    pub inicio: u64,
    pub fin: u64,
}

#[derive(Clone, Debug, Default, PartialEq, Serialize)]
pub struct Metadatos {
    pub titulo: Option<String>,
    pub artista: Option<String>,
    pub album: Option<String>,
    pub artista_album: Option<String>,
    pub pista: Option<u32>,
    pub disco: Option<u32>,
    pub anio: Option<String>,
    pub genero: Option<String>,
    pub duracion_ms: Option<u64>,
    pub frecuencia: Option<u32>,
    pub canales: Option<u16>,
    pub bits: Option<u32>,
    pub codec: Option<String>,
    /// RELEASETYPE (0.27.0), como lo escribió el archivo; varios valores, separados por «; »: «album; live»
    pub tipo_lanzamiento: Option<String>,
    /// MEDIA: «CD», «Digital Media», «Vinyl»…
    pub medio: Option<String>,
    /// BPM (0.28.0), con decimales si los trae; y la tonalidad como la escribió el archivo («Am», «8A»…)
    pub bpm: Option<f64>,
    pub tonalidad: Option<String>,
    /// De dónde salieron las etiquetas
    pub fuente: Option<String>,
    /// Es un video sin audio (0.28.0), o una ISO que no es de SACD (0.31.0): no es una canción
    pub sin_audio: bool,
    /// Hay portada (los bytes se piden aparte)
    pub portada: bool,
    /// Las canciones de un disco en un solo archivo (0.34.4): hoy, solo la ISO de un SACD. Sin índice no se escribe
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub pistas: Vec<PistaDelIndice>,
    /// La hoja `.cue` que algunos programas guardan dentro del archivo, en la etiqueta CUESHEET (0.36.0). Tal como está: la
    /// separa la app, que ya sabe leerlas
    #[serde(skip_serializing_if = "Option::is_none")]
    pub cue: Option<String>,
    #[serde(skip)]
    pub imagen: Option<Vec<u8>>,
}

impl Metadatos {
    /// Lo que falta, de otra fuente (no pisa lo que ya hay)
    fn completar(&mut self, o: Metadatos) {
        macro_rules! si_falta { ($($c:ident),*) => { $( if self.$c.is_none() { self.$c = o.$c; } )* } }
        si_falta!(titulo, artista, album, artista_album, pista, disco, anio, genero, duracion_ms, frecuencia, canales, bits, codec, tipo_lanzamiento, medio, bpm, tonalidad, fuente, cue, imagen);
        if self.pistas.is_empty() { self.pistas = o.pistas; }
        self.sin_audio |= o.sin_audio;
        self.portada = self.imagen.is_some();
    }
}

/// Portada más grande que esto no se copia: una imagen enorme en las etiquetas duplicaba memoria
/// (y luego cruzaba JNI) solo para mostrar una miniatura
pub const PORTADA_MAX: usize = 16 * 1024 * 1024;

/// Una hoja `.cue` no pasa de unos KB (el mismo tope que tienen en la app las que van aparte)
const CUE_MAX: usize = 1024 * 1024;

/// Lee todo lo que se pueda; nunca falla del todo (un archivo sin etiquetas da vacío)
pub fn leer(mut fuente: Box<dyn MediaSource>, extension: &str) -> Metadatos {
    let ext = extension.to_ascii_lowercase();
    let mut m = Metadatos::default();
    // Etiquetas que Symphonia no ve (APEv2 de APE/WavPack/Musepack, ID3 de DSF/DFF/WAV)
    // (las de un WAV con ADPCM son las de cualquier WAV)
    let tipo = crate::propios::detectar_con(&mut *fuente, &ext).filter(|t| *t != Tipo::Adpcm);
    let firma = firma(&mut *fuente);
    let crudas = match tipo {
        // Un WAV, también si lleva DTS
        None | Some(Tipo::Dts) if es_wav(&firma) => id3_wav(&mut *fuente).map(|d| de_id3(&d, "WAV id3")),
        Some(Tipo::Ape | Tipo::WavPack | Tipo::Musepack) => apev2(&mut *fuente).map(|i| de_apev2(&i)),
        Some(Tipo::Dsf) => id3_dsf(&mut *fuente).map(|d| de_id3(&d, "DSF ID3v2")),
        Some(Tipo::Dff) => id3_dff(&mut *fuente).map(|d| de_id3(&d, "DFF ID3")),
        Some(Tipo::Speex) => crate::codecs::etiquetas_speex(&mut *fuente).map(|e| de_vorbis(&e)),
        Some(Tipo::Sacd) => crate::sacd::etiquetas(&mut *fuente),
        Some(Tipo::Ac3 | Tipo::Dts | Tipo::Amr) => None, // no llevan
        Some(Tipo::Adpcm) => None,
        #[cfg(test)]
        Some(Tipo::Lenta) => None,
        None => None,
    };
    // Una ISO de otra cosa (un CD, un instalador): no es música, y la biblioteca no la muestra
    m.sin_audio = tipo == Some(Tipo::Sacd) && crate::sacd::es_otra_iso(&mut *fuente);
    if let Some(c) = crudas {
        m.completar(c);
    }
    // Pegada delante de un Matroska o un MP4: solo completa lo que ellos no digan
    let delante = match crate::contenedores::inicio_tras_id3(&mut *fuente) {
        Ok(Some(_)) => id3_en(&mut *fuente, 0, None).map(|d| de_id3(&d, "ID3v2")),
        _ => None,
    };
    let _ = fuente.seek(SeekFrom::Start(0));
    // Un 3GP con AMR lo decodifica un lector propio, pero sus etiquetas las lee Symphonia, como en cualquier MP4
    if tipo == Some(Tipo::Amr) && es_mp4(&firma) {
        let Ok(mut formato) = crate::contenedores::abrir(MediaSourceStream::new(fuente, Default::default()), &ext) else { return m };
        etiquetas_de(&mut *formato, &ext, &mut m);
        fuente = Box::new(formato.into_inner());
        let _ = fuente.seek(SeekFrom::Start(0));
    }
    match tipo {
        Some(t) => {
            // Formato, frecuencia y duración: abriendo el decodificador propio (lee solo la cabecera)
            if let Ok((_, d)) = crate::propios::abrir(t, fuente) {
                m.completar(Metadatos {
                    duracion_ms: d.duracion_frames.filter(|_| d.frecuencia > 0).map(|n| n * 1000 / d.frecuencia as u64),
                    frecuencia: Some(d.frecuencia),
                    canales: Some(d.canales),
                    bits: d.bits,
                    codec: Some(d.codec.to_string()),
                    ..Default::default()
                });
            }
        }
        None => m.completar(de_symphonia(fuente, &ext)),
    }
    if let Some(d) = delante {
        m.completar(d);
    }
    m
}

/// Solo la portada, la misma que daría `leer(..).imagen`, sin lo demás: no abre el decodificador
/// propio (APE, WavPack y DSD diseñaban sus filtros solo para la frecuencia y la duración) ni cuenta
/// los frames de un MP3 sin cabecera Xing (recorría el archivo entero). Para la biblioteca, que pide
/// muchas portadas seguidas
pub fn portada(mut fuente: Box<dyn MediaSource>, extension: &str) -> Option<Vec<u8>> {
    let ext = extension.to_ascii_lowercase();
    let tipo = crate::propios::detectar_con(&mut *fuente, &ext);
    let firma = firma(&mut *fuente);
    let propia = match tipo {
        // Un WAV, también si lleva ADPCM o DTS
        None | Some(Tipo::Adpcm | Tipo::Dts) if es_wav(&firma) => id3_wav(&mut *fuente).and_then(|d| de_id3(&d, "WAV id3").imagen),
        Some(Tipo::Ape | Tipo::WavPack | Tipo::Musepack) => apev2(&mut *fuente).and_then(|i| de_apev2(&i).imagen),
        Some(Tipo::Dsf) => id3_dsf(&mut *fuente).and_then(|d| de_id3(&d, "DSF ID3v2").imagen),
        Some(Tipo::Dff) => id3_dff(&mut *fuente).and_then(|d| de_id3(&d, "DFF ID3").imagen),
        Some(Tipo::Speex) => crate::codecs::etiquetas_speex(&mut *fuente).and_then(|e| de_vorbis(&e).imagen),
        Some(Tipo::Ac3 | Tipo::Dts | Tipo::Amr | Tipo::Adpcm | Tipo::Sacd) => None, // no llevan
        #[cfg(test)]
        Some(Tipo::Lenta) => None,
        None => None,
    };
    // Con decodificador propio solo cuentan sus etiquetas (como en `leer`)
    let de_symphonia = tipo.is_none() || tipo == Some(Tipo::Amr) && es_mp4(&firma);
    if propia.is_some() || !de_symphonia {
        return propia;
    }
    let _ = fuente.seek(SeekFrom::Start(0));
    let mut formato = crate::contenedores::abrir_para_etiquetas(MediaSourceStream::new(fuente, Default::default()), &ext).ok()?;
    let mut meta = formato.metadata();
    loop {
        if let Some(r) = meta.current() {
            if let Some(i) = imagen_de_revision(r) {
                return Some(i);
            }
        }
        meta.pop()?;
    }
}

/// La portada de una revisión de metadatos de Symphonia: la frontal o, si no hay, la primera
fn imagen_de_revision(r: &symphonia::core::meta::MetadataRevision) -> Option<Vec<u8>> {
    let visuales: Vec<_> = r.media.visuals.iter().chain(r.per_track.iter().flat_map(|p| p.metadata.visuals.iter()))
        .filter(|v| v.data.len() <= PORTADA_MAX).collect();
    let elegida = visuales.iter().find(|v| v.usage == Some(StandardVisualKey::FrontCover)).or(visuales.first());
    elegida.map(|v| v.data.to_vec())
}

fn firma(f: &mut dyn MediaSource) -> [u8; 16] {
    let mut b = [0u8; 16];
    let _ = f.seek(SeekFrom::Start(0));
    let _ = f.read(&mut b);
    let _ = f.seek(SeekFrom::Start(0));
    b
}

// ---------- Symphonia ----------

fn de_symphonia(fuente: Box<dyn MediaSource>, ext: &str) -> Metadatos {
    let mut m = Metadatos::default();
    let flujo = MediaSourceStream::new(fuente, Default::default());
    let Ok(mut formato) = crate::contenedores::abrir(flujo, ext) else { return m };
    m.sin_audio = crate::decodificador::es_video_sin_audio(&*formato);
    if let Some(t) = formato.default_track(TrackType::Audio) {
        if let Some(a) = t.codec_params.as_ref().and_then(|c| c.audio()) {
            m.frecuencia = a.sample_rate;
            m.canales = a.channels.as_ref().map(|c| c.count() as u16);
            m.bits = a.bits_per_sample;
            m.codec = crate::decodificador::codecs().get_audio_decoder(a.codec).map(|d| d.codec.info.short_name.to_string());
            if let (Some(n), Some(f)) = (t.num_frames.filter(|n| *n > 0), a.sample_rate) {
                if f > 0 {
                    m.duracion_ms = Some(n.saturating_sub(t.delay.unwrap_or(0) as u64 + t.padding.unwrap_or(0) as u64) * 1000 / f as u64);
                }
            }
            m.duracion_ms = m.duracion_ms.or_else(|| crate::decodificador::duracion_aproximada_ms(t, &*formato));
        }
    }
    etiquetas_de(&mut *formato, ext, &mut m);
    m
}

/// Las etiquetas y la portada que leyó el contenedor
fn etiquetas_de(formato: &mut dyn FormatReader, ext: &str, m: &mut Metadatos) {
    let mut meta = formato.metadata();
    loop {
        if let Some(r) = meta.current() {
            let tags = r.media.tags.iter().chain(r.per_track.iter().flat_map(|p| p.metadata.tags.iter()));
            for t in tags {
                if let (None, true, RawValue::String(s)) = (&m.cue, t.raw.key.eq_ignore_ascii_case("CUESHEET"), &t.raw.value) {
                    m.cue = Some(s.to_string()).filter(|s| !s.trim().is_empty() && s.len() <= CUE_MAX);
                }
                de_lanzamiento(m, t);
                de_musica(m, t.raw.key.rsplit(':').next().unwrap_or(""), &match &t.raw.value {
                    RawValue::String(s) => s.to_string(),
                    RawValue::UnsignedInt(n) => n.to_string(),
                    RawValue::SignedInt(n) => n.to_string(),
                    _ => String::new(),
                });
                let Some(std) = &t.std else { continue };
                let texto = |s: &std::sync::Arc<String>| Some(s.trim().to_string()).filter(|x| !x.is_empty());
                match std {
                    StandardTag::TrackTitle(s) if m.titulo.is_none() => m.titulo = texto(s),
                    StandardTag::Artist(s) if m.artista.is_none() => m.artista = texto(s),
                    StandardTag::Album(s) if m.album.is_none() => m.album = texto(s),
                    StandardTag::AlbumArtist(s) if m.artista_album.is_none() => m.artista_album = texto(s),
                    // 0 = sin número (así lo deja un ID3v1)
                    StandardTag::TrackNumber(n) if m.pista.is_none() && *n > 0 => m.pista = Some(*n as u32),
                    StandardTag::DiscNumber(n) if m.disco.is_none() => m.disco = Some(*n as u32),
                    StandardTag::Genre(s) if m.genero.is_none() => m.genero = texto(s),
                    StandardTag::RecordingDate(s) | StandardTag::ReleaseDate(s) if m.anio.is_none() => m.anio = texto(s),
                    StandardTag::RecordingYear(y) | StandardTag::ReleaseYear(y) if m.anio.is_none() => m.anio = Some(y.to_string()),
                    _ => {}
                }
            }
            if m.imagen.is_none() {
                m.imagen = imagen_de_revision(r);
            }
            if m.fuente.is_none() && (m.titulo.is_some() || m.artista.is_some()) {
                m.fuente = Some(format!("Symphonia ({})", ext.to_uppercase()));
            }
        }
        if meta.pop().is_none() {
            break;
        }
    }
    m.portada = m.imagen.is_some();
}

// ---------- Tipo de lanzamiento y medio (0.27.0) ----------

/// Un valor más de RELEASETYPE (pueden ser varias etiquetas o una con varios valores), sin repetir
fn sumar_tipo(m: &mut Metadatos, valor: &str) {
    for v in valor.split(['\0', ';', ',', '/']).map(str::trim).filter(|v| !v.is_empty()) {
        match m.tipo_lanzamiento.as_mut() {
            None => m.tipo_lanzamiento = Some(v.to_string()),
            Some(t) if t.split("; ").any(|x| x.eq_ignore_ascii_case(v)) => {}
            Some(t) => { t.push_str("; "); t.push_str(v); }
        }
    }
}

/// Las claves con que cada formato escribe el tipo de lanzamiento (Picard, Mp3tag, foobar2000)
fn es_tipo_lanzamiento(clave: &str) -> bool {
    ["RELEASETYPE", "MUSICBRAINZ_ALBUMTYPE", "MUSICBRAINZ ALBUM TYPE"].iter().any(|c| clave.eq_ignore_ascii_case(c))
}

fn de_lanzamiento(m: &mut Metadatos, t: &symphonia::core::meta::Tag) {
    // «TXXX:MusicBrainz Album Type», «com.apple.iTunes:MEDIA» → lo que va después de «:»
    let clave = t.raw.key.rsplit(':').next().unwrap_or("");
    match &t.std {
        Some(StandardTag::MusicBrainzReleaseType(s)) => sumar_tipo(m, s),
        // En MP4 Symphonia llama así también al átomo «stik» (música, película…), que no es MEDIA
        Some(StandardTag::MediaFormat(s)) if t.raw.key != "stik" => poner_medio(m, s),
        _ => if let symphonia::core::meta::RawValue::String(s) = &t.raw.value {
            if es_tipo_lanzamiento(clave) {
                sumar_tipo(m, s);
            } else if clave.eq_ignore_ascii_case("MEDIA") {
                poner_medio(m, s);
            }
        },
    }
}

fn poner_medio(m: &mut Metadatos, s: &str) {
    let s = s.split('\0').next().unwrap_or("").trim();
    if m.medio.is_none() && !s.is_empty() {
        m.medio = Some(s.to_string());
    }
}

// ---------- BPM y tonalidad (0.28.0) ----------

/// Con las claves de cada formato: BPM / TBPM / tmpo, y INITIALKEY / KEY / TKEY
fn de_musica(m: &mut Metadatos, clave: &str, valor: &str) {
    let clave: String = clave.chars().filter(|c| !" _".contains(*c)).collect::<String>().to_ascii_uppercase();
    let valor = valor.split('\0').next().unwrap_or("").trim();
    match clave.as_str() {
        // 0 = sin BPM (iTunes lo escribe siempre). Fuera de rango no es un BPM
        "BPM" | "TBPM" | "TMPO" if m.bpm.is_none() => m.bpm = valor.replace(',', ".").parse().ok().filter(|b| (20.0..=400.0).contains(b)),
        "INITIALKEY" | "KEY" | "TKEY" if m.tonalidad.is_none() && !valor.is_empty() => m.tonalidad = Some(valor.to_string()),
        _ => {}
    }
}

// ---------- APEv2 ----------

#[derive(Debug, Clone, PartialEq)]
pub enum ItemApe {
    Texto(String),
    Binario(Vec<u8>),
}

/// Ítems del APEv2 al final del archivo (también con un ID3v1 detrás)
pub fn apev2<R: Read + Seek + ?Sized>(f: &mut R) -> Option<Vec<(String, ItemApe)>> {
    let largo = f.seek(SeekFrom::End(0)).ok()?;
    for fin in [largo, largo.saturating_sub(128)] {
        if fin < 32 {
            continue;
        }
        let mut pie = [0u8; 32];
        f.seek(SeekFrom::Start(fin - 32)).ok()?;
        f.read_exact(&mut pie).ok()?;
        if &pie[..8] != b"APETAGEX" {
            continue;
        }
        let tamano = u32::from_le_bytes([pie[12], pie[13], pie[14], pie[15]]) as u64;
        let cuantos = u32::from_le_bytes([pie[16], pie[17], pie[18], pie[19]]);
        if tamano < 32 || tamano > fin || tamano > 32 << 20 {
            return None;
        }
        let mut d = vec![0u8; (tamano - 32) as usize];
        f.seek(SeekFrom::Start(fin - tamano)).ok()?;
        f.read_exact(&mut d).ok()?;
        let mut items = Vec::new();
        let mut i = 0usize;
        for _ in 0..cuantos.min(1000) {
            if i + 8 > d.len() {
                break;
            }
            let tam = u32::from_le_bytes([d[i], d[i + 1], d[i + 2], d[i + 3]]) as usize;
            let banderas = u32::from_le_bytes([d[i + 4], d[i + 5], d[i + 6], d[i + 7]]);
            i += 8;
            let Some(fin_clave) = d[i..].iter().position(|&b| b == 0).map(|p| p + i) else { break };
            let clave = String::from_utf8_lossy(&d[i..fin_clave]).into_owned();
            i = fin_clave + 1;
            if i + tam > d.len() {
                break;
            }
            let valor = &d[i..i + tam];
            items.push((clave, if (banderas >> 1) & 3 == 1 {
                ItemApe::Binario(valor.to_vec())
            } else {
                ItemApe::Texto(String::from_utf8_lossy(valor).trim_end_matches('\0').to_string())
            }));
            i += tam;
        }
        return Some(items);
    }
    None
}

/// Dónde acaba el archivo sin las etiquetas que otros programas agregan al final: ID3v1 (128 bytes)
/// y APEv2 (con o sin cabecera), en cualquier orden. None = no trae.
pub fn fin_sin_etiquetas<R: Read + Seek + ?Sized>(f: &mut R) -> std::io::Result<Option<u64>> {
    let largo = f.seek(SeekFrom::End(0))?;
    let mut fin = largo;
    for _ in 0..4 {
        let antes = fin;
        if fin >= 128 {
            let mut tag = [0u8; 3];
            f.seek(SeekFrom::Start(fin - 128))?;
            f.read_exact(&mut tag)?;
            if &tag == b"TAG" {
                fin -= 128;
            }
        }
        if fin >= 32 {
            let mut pie = [0u8; 32];
            f.seek(SeekFrom::Start(fin - 32))?;
            f.read_exact(&mut pie)?;
            if &pie[..8] == b"APETAGEX" {
                // Ítems + pie; la cabecera (bit 31 de las banderas) no se cuenta en el tamaño
                let tamano = u32::from_le_bytes([pie[12], pie[13], pie[14], pie[15]]) as u64;
                let cabecera = if pie[23] & 0x80 != 0 { 32 } else { 0 };
                if tamano >= 32 && tamano + cabecera <= fin {
                    fin -= tamano + cabecera;
                }
            }
        }
        if fin == antes {
            break;
        }
    }
    Ok((fin < largo).then_some(fin))
}

/// «3/12» → 3
fn numero(s: &str) -> Option<u32> {
    s.split('/').next()?.trim().parse().ok()
}

fn de_apev2(items: &[(String, ItemApe)]) -> Metadatos {
    let mut m = Metadatos { fuente: Some("APEv2".into()), ..Default::default() };
    for (k, v) in items {
        let k = k.to_ascii_lowercase();
        match v {
            ItemApe::Texto(t) => {
                if es_tipo_lanzamiento(&k) {
                    sumar_tipo(&mut m, t);
                    continue;
                }
                // Varios valores van separados por \0: se toma el primero
                let t = t.split('\0').next().unwrap_or("").trim().to_string();
                if t.is_empty() {
                    continue;
                }
                de_musica(&mut m, &k, &t);
                match k.as_str() {
                    "title" => m.titulo = Some(t),
                    "artist" => m.artista = Some(t),
                    "album" => m.album = Some(t),
                    "album artist" | "albumartist" => m.artista_album = Some(t),
                    "track" => m.pista = numero(&t),
                    "disc" | "discnumber" => m.disco = numero(&t),
                    "year" | "date" => m.anio = Some(t),
                    "genre" => m.genero = Some(t),
                    "media" => m.medio = Some(t),
                    _ => {}
                }
            }
            // «Cover Art (Front)»: nombre del archivo, \0, imagen
            ItemApe::Binario(b) if k.starts_with("cover art") && (m.imagen.is_none() || k.contains("front")) => {
                let inicio = b.iter().position(|&x| x == 0).map(|p| p + 1).unwrap_or(0);
                if b.len() - inicio <= PORTADA_MAX {
                    m.imagen = Some(b[inicio..].to_vec());
                }
            }
            _ => {}
        }
    }
    m.portada = m.imagen.is_some();
    m
}

/// Comentarios de Vorbis que no lee Symphonia (los de Speex): casi los mismos nombres que en APEv2
fn de_vorbis(etiquetas: &[(String, String)]) -> Metadatos {
    let nombre = |k: &str| match k.to_ascii_lowercase().as_str() {
        "tracknumber" => "track".to_string(),
        otro => otro.to_string(),
    };
    let items: Vec<_> = etiquetas.iter().map(|(k, v)| (nombre(k), ItemApe::Texto(v.clone()))).collect();
    Metadatos { fuente: (!items.is_empty()).then(|| "Vorbis".into()), ..de_apev2(&items) }
}

// ---------- ID3v2 ----------

fn sincro(b: &[u8]) -> usize {
    ((b[0] as usize & 0x7f) << 21) | ((b[1] as usize & 0x7f) << 14) | ((b[2] as usize & 0x7f) << 7) | (b[3] as usize & 0x7f)
}

/// Quita la «desincronización» (0xFF 0x00 → 0xFF)
fn resincronizar(d: &[u8]) -> Vec<u8> {
    let mut v = Vec::with_capacity(d.len());
    let mut i = 0;
    while i < d.len() {
        v.push(d[i]);
        if d[i] == 0xff && i + 1 < d.len() && d[i + 1] == 0 {
            i += 1;
        }
        i += 1;
    }
    v
}

/// Texto según la codificación de ID3 (0 Latin-1, 1 UTF-16 con BOM, 2 UTF-16BE, 3 UTF-8).
/// Devuelve el texto y cuántos bytes ocupó con su terminador.
fn texto_id3(cod: u8, d: &[u8]) -> (String, usize) {
    if cod == 1 || cod == 2 {
        let mut fin = d.len();
        let mut i = 0;
        while i + 1 < d.len() {
            if d[i] == 0 && d[i + 1] == 0 {
                fin = i;
                break;
            }
            i += 2;
        }
        let (mut be, mut desde) = (cod == 2, 0);
        if fin >= 2 && cod == 1 {
            if d[0] == 0xff && d[1] == 0xfe { be = false; desde = 2; } else if d[0] == 0xfe && d[1] == 0xff { be = true; desde = 2; }
        }
        let u: Vec<u16> = d[desde..fin].chunks_exact(2).map(|c| if be { u16::from_be_bytes([c[0], c[1]]) } else { u16::from_le_bytes([c[0], c[1]]) }).collect();
        (String::from_utf16_lossy(&u), (fin + 2).min(d.len()))
    } else {
        let fin = d.iter().position(|&b| b == 0).unwrap_or(d.len());
        let t = if cod == 3 { String::from_utf8_lossy(&d[..fin]).into_owned() } else { d[..fin].iter().map(|&b| b as char).collect() };
        (t, (fin + 1).min(d.len()))
    }
}

/// Tope de marcos de una etiqueta ID3 (una hostil podría traer millones vacíos)
const MARCOS_ID3_MAX: usize = 4096;

/// Un marco de ID3v2.3 / v2.4 listo para leer: sin desincronización ni indicador de longitud
pub(crate) struct MarcoId3 {
    pub id: [u8; 4],
    pub datos: Vec<u8>,
}

/// Recorre los marcos de la etiqueta ID3v2.3 / v2.4 que empieza en `pos` y entrega a `cada` los que
/// `quiero` acepta y miden hasta `maximo` bytes; los demás se saltan sin leerlos (con portada, la
/// etiqueta pesa varios MB). `limite`: tamaño del bloque que la contiene, si lo hay. Atiende lo que
/// escriben los programas de etiquetas: desincronización de toda la etiqueta (v2.3) o por marco
/// (v2.4), cabecera extendida e indicador de longitud. None si no hay una etiqueta v2.3 / v2.4 ahí.
/// Lo usan los metadatos (de_id3) y el ReplayGain de DSF, DFF y WAV (replaygain.rs)
pub(crate) fn marcos_id3<R: Read + Seek + ?Sized>(
    f: &mut R,
    pos: u64,
    limite: Option<u64>,
    maximo: usize,
    mut quiero: impl FnMut(&[u8; 4]) -> bool,
    mut cada: impl FnMut(MarcoId3),
) -> Option<()> {
    let mut cab = [0u8; 10];
    f.seek(SeekFrom::Start(pos)).ok()?;
    f.read_exact(&mut cab).ok()?;
    if &cab[..3] != b"ID3" || cab[3] < 3 {
        return None;
    }
    let (version, banderas) = (cab[3], cab[5]);
    let mut tam = sincro(&cab[6..10]) as u64;
    if let Some(l) = limite {
        tam = tam.min(l.saturating_sub(10));
    }
    if version == 3 && banderas & 0x80 != 0 {
        // Toda la etiqueta desincronizada: los marcos no están donde dicen hasta quitarla
        if tam > 32 << 20 {
            return None;
        }
        let mut cuerpo = Vec::new();
        f.take(tam).read_to_end(&mut cuerpo).ok()?;
        let cuerpo = resincronizar(&cuerpo);
        let fin = cuerpo.len() as u64;
        recorrer_marcos(&mut std::io::Cursor::new(cuerpo), 0, fin, version, banderas, maximo, &mut quiero, &mut cada);
    } else {
        recorrer_marcos(f, pos + 10, (pos + 10).saturating_add(tam), version, banderas, maximo, &mut quiero, &mut cada);
    }
    Some(())
}

#[allow(clippy::too_many_arguments)]
fn recorrer_marcos<R: Read + Seek + ?Sized>(
    f: &mut R,
    inicio: u64,
    fin: u64,
    version: u8,
    banderas: u8,
    maximo: usize,
    quiero: &mut impl FnMut(&[u8; 4]) -> bool,
    cada: &mut impl FnMut(MarcoId3),
) {
    let mut i = inicio;
    let mut b = [0u8; 10];
    if banderas & 0x40 != 0 {
        // Cabecera extendida: en v2.4 su tamaño se incluye a sí mismo; en v2.3, no
        if f.seek(SeekFrom::Start(i)).is_err() || f.read_exact(&mut b[..4]).is_err() {
            return;
        }
        i += if version == 4 { sincro(&b[..4]) as u64 } else { 4 + u32::from_be_bytes([b[0], b[1], b[2], b[3]]) as u64 };
    }
    for _ in 0..MARCOS_ID3_MAX {
        if i.saturating_add(10) > fin || f.seek(SeekFrom::Start(i)).is_err() || f.read_exact(&mut b).is_err() || b[0] == 0 {
            return;
        }
        let id = [b[0], b[1], b[2], b[3]];
        let tam = if version == 4 { sincro(&b[4..8]) } else { u32::from_be_bytes([b[4], b[5], b[6], b[7]]) as usize } as u64;
        let fb = b[9];
        i += 10;
        if tam == 0 || i.saturating_add(tam) > fin {
            return;
        }
        if tam as usize <= maximo && quiero(&id) {
            let mut d = vec![0u8; tam as usize];
            if f.read_exact(&mut d).is_err() {
                return;
            }
            if version == 4 && fb & 0x02 != 0 {
                d = resincronizar(&d);
            }
            if version == 4 && fb & 0x01 != 0 && d.len() >= 4 {
                d.drain(..4); // longitud de datos
            }
            if !d.is_empty() {
                cada(MarcoId3 { id, datos: d });
            }
        }
        i += tam;
    }
}

/// TXXX: la descripción y el primer valor, en la codificación que diga el marco
pub(crate) fn texto_txxx(d: &[u8]) -> Option<(String, String)> {
    let (&cod, resto) = d.split_first()?;
    let (clave, usado) = texto_id3(cod, resto);
    let valor = texto_id3(cod, &resto[usado.min(resto.len())..]).0;
    Some((clave, valor))
}

/// Marcos de una etiqueta ID3v2.3 / v2.4 completa (con su cabecera de 10 bytes)
pub fn de_id3(etiqueta: &[u8], fuente: &str) -> Metadatos {
    let mut m = Metadatos { fuente: Some(fuente.into()), ..Default::default() };
    let mut portada_frente = false;
    let mut c = std::io::Cursor::new(etiqueta);
    marcos_id3(&mut c, 0, None, usize::MAX, |id| id[0] == b'T' || id == b"APIC", |MarcoId3 { id, datos: d }| {
        if id[0] == b'T' && &id != b"TXXX" {
            let (t, _) = texto_id3(d[0], &d[1..]);
            let t = t.trim().to_string();
            if t.is_empty() {
                return;
            }
            match &id {
                b"TIT2" => m.titulo = Some(t),
                b"TPE1" => m.artista = Some(t),
                b"TALB" => m.album = Some(t),
                b"TPE2" => m.artista_album = Some(t),
                b"TRCK" => m.pista = numero(&t),
                b"TPOS" => m.disco = numero(&t),
                b"TDRC" | b"TYER" => { if m.anio.is_none() { m.anio = Some(t) } }
                b"TCON" => m.genero = Some(t),
                b"TMED" => m.medio = Some(t),
                b"TBPM" | b"TKEY" => de_musica(&mut m, &String::from_utf8_lossy(&id), &t),
                _ => {}
            }
        } else if &id == b"TXXX" {
            let (clave, usado) = texto_id3(d[0], &d[1..]);
            if es_tipo_lanzamiento(clave.trim()) {
                // ID3v2.4 separa varios valores con nulos: se leen todos
                let mut resto = &d[(1 + usado).min(d.len())..];
                while !resto.is_empty() {
                    let (v, n) = texto_id3(d[0], resto);
                    sumar_tipo(&mut m, &v);
                    if n == 0 { break; }
                    resto = &resto[n..];
                }
            } else {
                de_musica(&mut m, clave.trim(), &texto_id3(d[0], &d[(1 + usado).min(d.len())..]).0);
            }
        } else if &id == b"APIC" && (m.imagen.is_none() || !portada_frente) {
            let cod = d[0];
            let fin_mime = d[1..].iter().position(|&b| b == 0).map(|p| p + 1);
            let Some(fin_mime) = fin_mime else { return };
            let p = fin_mime + 1;
            if p >= d.len() {
                return;
            }
            let tipo = d[p];
            let (_, usado) = texto_id3(cod, &d[p + 1..]);
            let inicio = p + 1 + usado;
            if inicio < d.len() && d.len() - inicio <= PORTADA_MAX && (m.imagen.is_none() || tipo == 3) {
                m.imagen = Some(d[inicio..].to_vec());
                portada_frente = tipo == 3;
            }
        }
    });
    m.portada = m.imagen.is_some();
    m
}

fn id3_en<R: Read + Seek + ?Sized>(f: &mut R, pos: u64, limite: Option<u64>) -> Option<Vec<u8>> {
    let mut cab = [0u8; 10];
    f.seek(SeekFrom::Start(pos)).ok()?;
    f.read_exact(&mut cab).ok()?;
    if &cab[..3] != b"ID3" {
        return None;
    }
    let mut tam = sincro(&cab[6..10]) as u64;
    if let Some(l) = limite {
        tam = tam.min(l.saturating_sub(10));
    }
    if tam > 32 << 20 {
        return None;
    }
    let mut v = cab.to_vec();
    v.resize(10 + tam as usize, 0);
    f.read_exact(&mut v[10..]).ok()?;
    Some(v)
}

fn id3_dsf<R: Read + Seek + ?Sized>(f: &mut R) -> Option<Vec<u8>> {
    let (pos, limite) = donde_id3_dsf(f)?;
    id3_en(f, pos, limite)
}

fn id3_dff<R: Read + Seek + ?Sized>(f: &mut R) -> Option<Vec<u8>> {
    let (pos, limite) = donde_id3_dff(f)?;
    id3_en(f, pos, limite)
}

fn id3_wav<R: Read + Seek + ?Sized>(f: &mut R) -> Option<Vec<u8>> {
    let (pos, limite) = donde_id3_wav(f)?;
    id3_en(f, pos, limite)
}

// Dónde empieza el ID3v2 de un DSF, DFF o WAV y cuánto mide su bloque (None: sin límite).
// Los usan estos metadatos y el lector de ReplayGain (replaygain.rs): uno solo, para que los dos
// encuentren la etiqueta en el mismo lugar.

/// DSF: la cabecera «DSD » dice dónde está el ID3v2 (0 = sin etiquetas)
pub(crate) fn donde_id3_dsf<R: Read + Seek + ?Sized>(f: &mut R) -> Option<(u64, Option<u64>)> {
    let mut b = [0u8; 8];
    f.seek(SeekFrom::Start(20)).ok()?;
    f.read_exact(&mut b).ok()?;
    let pos = u64::from_le_bytes(b);
    if pos == 0 { None } else { Some((pos, None)) }
}

/// DFF: el bloque «ID3 » (no es del estándar, pero lo usan los programas de etiquetas)
pub(crate) fn donde_id3_dff<R: Read + Seek + ?Sized>(f: &mut R) -> Option<(u64, Option<u64>)> {
    let mut b = [0u8; 12];
    f.seek(SeekFrom::Start(4)).ok()?;
    f.read_exact(&mut b[..8]).ok()?;
    // Sumas comprobadas: un tamaño hostil no desborda (en debug sería un pánico)
    let fin = 12u64.checked_add(u64::from_be_bytes(b[..8].try_into().ok()?))?;
    let mut pos = 16u64;
    for _ in 0..crate::dsd::MAX_BLOQUES_DFF {
        if pos.checked_add(12)? > fin {
            return None;
        }
        f.seek(SeekFrom::Start(pos)).ok()?;
        f.read_exact(&mut b).ok()?;
        let tam = u64::from_be_bytes(b[4..12].try_into().ok()?);
        if &b[..4] == b"ID3 " {
            return Some((pos + 12, Some(tam)));
        }
        pos = pos.checked_add(12)?.checked_add(tam)?.checked_add(tam & 1)?;
    }
    None
}

/// Un WAV, o un RF64 (el de más de 4 GB; BW64 es el mismo con otro nombre)
pub(crate) fn es_wav(principio: &[u8]) -> bool {
    [b"RIFF", b"RF64", b"BW64"].iter().any(|f| principio.starts_with(*f)) && principio.get(8..12) == Some(b"WAVE")
}

/// Un MP4, o lo que es igual por dentro (M4A, 3GP)
pub(crate) fn es_mp4(principio: &[u8]) -> bool {
    matches!(principio.get(4..8), Some(b"ftyp" | b"moov"))
}

/// WAV: el bloque «id3 » / «ID3 » del RIFF
pub(crate) fn donde_id3_wav<R: Read + Seek + ?Sized>(f: &mut R) -> Option<(u64, Option<u64>)> {
    let mut c = [0u8; 12];
    f.seek(SeekFrom::Start(0)).ok()?;
    f.read_exact(&mut c).ok()?;
    if !es_wav(&c) {
        return None;
    }
    let mut pos = 12u64;
    // En un RF64, lo que ocupa el audio va aparte, en 64 bits
    let mut audio = u32::MAX as u64;
    for _ in 0..64 {
        let mut h = [0u8; 8];
        f.seek(SeekFrom::Start(pos)).ok()?;
        f.read_exact(&mut h).ok()?;
        let mut tam = u32::from_le_bytes([h[4], h[5], h[6], h[7]]) as u64;
        if h[..4].eq_ignore_ascii_case(b"id3 ") {
            return Some((pos + 8, Some(tam)));
        }
        if &h[..4] == b"ds64" {
            let mut t = [0u8; 16];
            f.read_exact(&mut t).ok()?;
            audio = u64::from_le_bytes(t[8..].try_into().ok()?);
        }
        if &h[..4] == b"data" && tam == u32::MAX as u64 {
            tam = audio;
        }
        pos = pos.checked_add(8)?.checked_add(tam)?.checked_add(tam & 1)?;
    }
    None
}

#[cfg(test)]
mod pruebas {
    use super::*;

    #[test]
    fn numeros_de_pista_y_textos_id3() {
        assert_eq!(numero("3/12"), Some(3));
        assert_eq!(numero(" 7 "), Some(7));
        assert_eq!(numero("x"), None);
        assert_eq!(texto_id3(3, b"Hola\0resto"), ("Hola".to_string(), 5));
        assert_eq!(texto_id3(0, b"Canci\xf3n"), ("Canción".to_string(), 7));
        let utf16: Vec<u8> = [0xff, 0xfe].into_iter().chain("Año".encode_utf16().flat_map(|u| u.to_le_bytes())).chain([0, 0]).collect();
        assert_eq!(texto_id3(1, &utf16).0, "Año");
        assert_eq!(resincronizar(&[0xff, 0x00, 0xe0, 0xff, 0x00]), vec![0xff, 0xe0, 0xff]);
    }

    /// ID3v2.3 con un APIC (portada frontal) de `n` bytes
    fn id3_con_portada(n: usize) -> Vec<u8> {
        let mut apic = vec![0u8]; // Latin-1
        apic.extend_from_slice(b"image/jpeg\0");
        apic.push(3); // portada frontal
        apic.push(0); // descripción vacía
        apic.extend(std::iter::repeat_n(0xabu8, n));
        let mut cuerpo = b"APIC".to_vec();
        cuerpo.extend_from_slice(&(apic.len() as u32).to_be_bytes());
        cuerpo.extend_from_slice(&[0, 0]);
        cuerpo.extend(apic);
        let t = cuerpo.len();
        let mut v = b"ID3\x03\x00\x00".to_vec();
        v.extend([(t >> 21) & 0x7f, (t >> 14) & 0x7f, (t >> 7) & 0x7f, t & 0x7f].map(|x| x as u8));
        v.extend(cuerpo);
        v
    }

    /// 0.19.0 #10: una portada de más de 16 MiB no se copia (por Symphonia, ID3 propio y APEv2)
    #[test]
    fn portadas_de_mas_de_16_mib_no_se_copian() {
        let mp3 = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/pruebas/formatos/corto.mp3")).unwrap();
        for (n, cabe) in [(1024, true), (PORTADA_MAX, true), (PORTADA_MAX + 1, false), (17 << 20, false)] {
            let id3 = id3_con_portada(n);
            // Symphonia (MP3 con el ID3v2 delante)
            let archivo: Vec<u8> = id3.iter().chain(mp3.iter()).copied().collect();
            let m = leer(Box::new(std::io::Cursor::new(archivo)), "mp3");
            assert_eq!(m.portada, cabe, "Symphonia, {n} bytes");
            assert_eq!(m.imagen.map(|i| i.len()), cabe.then_some(n), "Symphonia, {n} bytes");
            // Lector ID3 propio (DSF/DFF/WAV)
            let m = de_id3(&id3, "prueba");
            assert_eq!(m.imagen.map(|i| i.len()), cabe.then_some(n), "ID3, {n} bytes");
            // APEv2
            let mut b = b"portada.jpg\0".to_vec();
            b.resize(b.len() + n, 0xab);
            let m = de_apev2(&[("cover art (front)".to_string(), ItemApe::Binario(b))]);
            assert_eq!(m.imagen.map(|i| i.len()), cabe.then_some(n), "APEv2, {n} bytes");
        }
    }
}
