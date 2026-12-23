//! Los formatos que decodifica Nepantla Codecs, nuestra librería aparte
//! (<https://github.com/AndrewSkarlet/Nepantla-Codecs>).
//!
//! Un archivo entero va como los demás lectores propios (`FuentePropia`). Lo que llega en paquetes de un Matroska o
//! un MP4 lo sigue leyendo Symphonia, que encuentra aquí su decodificador.

use nepantla_codecs::{ac3, adpcm, amr, musepack, speex, Channels as Canales, Error};
use symphonia::core::audio::{AsGenericAudioBufferRef, Audio, AudioBuffer, AudioMut, AudioSpec, Channels, GenericAudioBufferRef, Position};
use symphonia::core::codecs::audio::well_known::{CODEC_ID_AC3, CODEC_ID_EAC3};
use symphonia::core::codecs::audio::{AudioCodecId, AudioCodecParameters, AudioDecoder, AudioDecoderOptions, FinalizeResult};
use symphonia::core::codecs::registry::{RegisterableAudioDecoder, SupportedAudioCodec};
use symphonia::core::codecs::CodecInfo;
use symphonia::core::errors::{Error as ErrorSym, Result as ResultSym};
use symphonia::core::io::MediaSource;
use symphonia::core::packet::PacketRef;

use crate::contratos::ErrorMotor;
use crate::propios::{Descripcion, FuentePropia, Tipo};
use crate::replaygain::EtiquetasRg;

type Fuente = Box<dyn MediaSource>;

/// La versión la compara una prueba con Cargo.lock
pub const BIBLIOTECA: &str = "Nepantla Codecs 0.1.0";

// ---------- Archivos enteros ----------

/// Los lectores de la librería se usan igual, pero cada uno es de su tipo
trait LectorDeArchivo: Send {
    fn siguiente(&mut self) -> Result<Option<&nepantla_codecs::AudioBuffer>, Error>;
    fn ir_a(&mut self, frame: u64) -> Result<(), Error>;
    fn posicion(&self) -> u64;
}

macro_rules! lectores {
    ($($lector:ty),*) => { $(impl LectorDeArchivo for $lector {
        fn siguiente(&mut self) -> Result<Option<&nepantla_codecs::AudioBuffer>, Error> { self.next_frame() }
        fn ir_a(&mut self, frame: u64) -> Result<(), Error> { self.seek(frame) }
        fn posicion(&self) -> u64 { self.position() }
    })* };
}
lectores!(ac3::Reader<Fuente>, adpcm::Reader<Fuente>, amr::Reader<Fuente>, musepack::Reader<Fuente>, speex::Reader<Fuente>);

struct Archivo<L> {
    lector: L,
    replaygain: Option<EtiquetasRg>,
    /// Dónde acaban los datos, si el archivo está cortado y se sabe
    fin_real: Option<u64>,
    frecuencia: u64,
    /// Lo que se perdió con el último error, y lo que lleva perdido sin nada bueno en medio
    perdidos: u64,
    seguidos: u64,
    fallo_lectura: bool,
}

/// Más de esto dañado de corrido no es un daño: es un archivo que no se puede decodificar
const PERDIDO_MAXIMO_S: u64 = 10;

impl<L: LectorDeArchivo> FuentePropia for Archivo<L> {
    fn siguiente(&mut self, salida: &mut Vec<f64>) -> Result<bool, String> {
        salida.clear();
        let antes = self.lector.posicion();
        match self.lector.siguiente() {
            Ok(Some(audio)) => {
                salida.extend(audio.samples().iter().map(|x| *x as f64));
                self.seguidos = 0;
                Ok(true)
            }
            Ok(None) => Ok(false),
            Err(e) => {
                self.fallo_lectura = matches!(e, Error::Io(_));
                self.perdidos = self.lector.posicion() - antes;
                Err(e.to_string())
            }
        }
    }

    fn buscar(&mut self, frame: u64) -> Result<u64, String> {
        self.seguidos = 0;
        self.lector.ir_a(frame).map_err(|e| e.to_string())?;
        Ok(self.lector.posicion())
    }

    fn error_de_lectura(&self) -> bool {
        self.fallo_lectura
    }

    fn fin_real(&self) -> Option<u64> {
        self.fin_real
    }

    fn replaygain(&mut self) -> Option<EtiquetasRg> {
        self.replaygain.take()
    }

    fn saltar_danado(&mut self) -> Option<u64> {
        let perdidos = std::mem::take(&mut self.perdidos);
        self.seguidos += perdidos;
        (perdidos > 0 && self.seguidos <= PERDIDO_MAXIMO_S * self.frecuencia).then_some(perdidos)
    }
}

pub fn abrir(tipo: Tipo, fuente: Fuente) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
    match tipo {
        Tipo::Ac3 => {
            let l = ac3::Reader::with_options(fuente, OPCIONES_AC3).map_err(|e| error("AC-3", e))?;
            let codec = nombre_dolby(l.header().format);
            let (frecuencia, canales, frames) = (l.header().sample_rate, l.channels(), l.frames());
            listo(archivo(l, "AC-3", codec, frecuencia, canales, Some(frames), None))
        }
        Tipo::Musepack => {
            let l = musepack::Reader::open(fuente).map_err(|e| error("Musepack", e))?;
            let i = l.info().clone();
            let rg = i.replay_gain;
            // Va en la cabecera, además de en las etiquetas
            let replaygain = EtiquetasRg {
                pista_db: rg.track_gain.map(f64::from), pista_pico: rg.track_peak.map(f64::from),
                album_db: rg.album_gain.map(f64::from), album_pico: rg.album_peak.map(f64::from),
                fuente: Some("Cabecera de Musepack".into()), ..EtiquetasRg::vacias()
            };
            listo(archivo(l, "MPC", "Musepack", i.sample_rate, i.channels, Some(i.frames), Some(replaygain).filter(EtiquetasRg::hay)))
        }
        Tipo::Speex => {
            let l = speex::Reader::open(fuente).map_err(|e| error("Speex", e))?;
            let (h, frames) = (l.header().clone(), l.frames());
            let replaygain = crate::replaygain::de_pares(&comentarios(l.comments()), "Vorbis / ID3v2 / MP4 (estándar)");
            listo(archivo(l, "OGG", "Speex", h.sample_rate, h.channels, frames, Some(replaygain).filter(EtiquetasRg::hay)))
        }
        Tipo::Amr => {
            let l = amr::Reader::open(fuente).map_err(|e| error("AMR", e))?;
            let (nombre, frecuencia, frames) = (if l.band() == amr::Band::Wide { "AMR-WB" } else { "AMR" }, l.band().sample_rate(), l.frames());
            listo(archivo(l, nombre, nombre, frecuencia, Canales::FRONT_CENTER, Some(frames), None))
        }
        Tipo::Adpcm => {
            let mut l = adpcm::Reader::open(fuente).map_err(|e| error("ADPCM", e))?;
            let (frames, hay) = (l.frames(), l.frames_present().map_err(|e| error("ADPCM", e))?);
            let codec = if l.header().kind == adpcm::Kind::Ima { "adpcm_ima_wav" } else { "adpcm_ms" };
            let (frecuencia, canales) = (l.header().sample_rate, l.header().channels);
            let (mut a, d) = archivo(l, "WAV", codec, frecuencia, canales, Some(frames), None);
            a.fin_real = (hay < frames).then_some(hay);
            Ok((Box::new(a), d))
        }
        _ => unreachable!("{tipo:?} no es de Nepantla Codecs"),
    }
}

fn archivo<L: LectorDeArchivo + 'static>(lector: L, contenedor: &'static str, codec: &'static str, frecuencia: u32, canales: Canales, frames: Option<u64>,
    replaygain: Option<EtiquetasRg>)
    -> (Archivo<L>, Descripcion) {
    let descripcion = Descripcion {
        contenedor,
        codec,
        decodificador: BIBLIOTECA.into(),
        frecuencia,
        canales: canales.count() as u16,
        bits: None,
        formato_muestra: None,
        conversion: "Decodificado a Float64 (el códec no declara profundidad)".into(),
        duracion_frames: frames,
        posiciones: canales.iter().map(|c| c.bits() as u64).collect(),
        diagnostico: None,
    };
    (Archivo { lector, replaygain, fin_real: None, frecuencia: frecuencia as u64, perdidos: 0, seguidos: 0, fallo_lectura: false }, descripcion)
}

fn error(formato: &str, e: Error) -> ErrorMotor {
    match e {
        Error::Io(e) => ErrorMotor::fatal("ERROR_LECTURA", format!("No se pudo leer el archivo: {e}")),
        Error::Unsupported(e) => ErrorMotor::fatal("CODEC_NO_SOPORTADO", format!("{}: variante de {formato} ({e})", crate::decodificador::AUN_NO_COMPATIBLE)),
        e => ErrorMotor::fatal("ARCHIVO_CORRUPTO", format!("El archivo {formato} está dañado: {e}")),
    }
}

/// Un lector y su descripción, para quien los pide sin saber de qué tipo es
fn listo<L: LectorDeArchivo + 'static>((a, d): (Archivo<L>, Descripcion)) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
    Ok((Box::new(a), d))
}

// ---------- ADPCM en WAV ----------

/// Un WAV con ADPCM. Su cabecera puede no ser lo primero, así que se abre
pub fn es_adpcm(fuente: &mut dyn MediaSource) -> bool {
    adpcm::Reader::open(fuente).is_ok()
}

// ---------- Speex ----------

/// La primera página de un Ogg: 27 bytes, su tabla y el principio del códec
pub fn es_speex(principio: &[u8]) -> bool {
    let codec = principio.get(26).and_then(|n| principio[27..].get(*n as usize..));
    principio.starts_with(b"OggS") && codec.is_some_and(|c| c.starts_with(b"Speex   "))
}

/// Las etiquetas, con los nombres de Vorbis
pub fn etiquetas_speex(fuente: &mut dyn MediaSource) -> Option<Vec<(String, String)>> {
    speex::Reader::open(fuente).ok().map(|l| comentarios(l.comments()))
}

/// Comentarios de Vorbis: quién lo codificó, cuántos hay y cada uno, con su tamaño delante
fn comentarios(b: &[u8]) -> Vec<(String, String)> {
    fn trozo(b: &[u8]) -> Option<(&[u8], &[u8])> {
        let (largo, resto) = b.split_first_chunk()?;
        resto.split_at_checked(u32::from_le_bytes(*largo) as usize)
    }
    // Cuántos son (4 bytes) no hace falta: se leen hasta que se acaban
    let mut resto = trozo(b).and_then(|(_, r)| r.get(4..)).unwrap_or(&[]);
    std::iter::from_fn(|| {
        let (texto, r) = trozo(resto)?;
        resto = r;
        Some(String::from_utf8_lossy(texto))
    }).filter_map(|t| t.split_once('=').map(|(k, v)| (k.to_string(), v.to_string()))).collect()
}

// ---------- AC-3 y E-AC-3 ----------

/// Sin la compresión de rango que pide la norma por defecto (baja lo fuerte y sube lo suave): suena la mezcla original
const OPCIONES_AC3: ac3::Options = ac3::Options { dynamic_range_control: 0.0, verify: true };

fn nombre_dolby(f: ac3::Format) -> &'static str {
    match f {
        ac3::Format::Ac3 => "ac3",
        _ => "eac3",
    }
}

pub fn es_ac3(principio: &[u8]) -> bool {
    ac3::FrameHeader::parse(principio).is_ok()
}

/// Lo que un paquete de AC-3 dice de sí mismo: el contenedor no da las posiciones de los canales, y con E-AC-3 puede
/// quedarse corto (cuenta los del núcleo)
pub fn completar(p: &AudioCodecParameters, paquete: &[u8]) -> AudioCodecParameters {
    let mut p = p.clone();
    if let Ok(l) = ac3::Reader::open(std::io::Cursor::new(paquete)) {
        p.sample_rate = Some(l.header().sample_rate);
        p.channels = Some(posiciones(l.channels()));
    }
    p
}

/// Los bits de las posiciones son los mismos
fn posiciones(c: Canales) -> Channels {
    Position::from_bits(c.bits() as u64).map_or(Channels::Discrete(c.count() as u16), Channels::Positioned)
}

/// Los paquetes de un Matroska o un MP4
pub struct Ac3 {
    parametros: AudioCodecParameters,
    decodificador: ac3::Decoder,
    /// Del tamaño y los canales del último paquete
    bufer: AudioBuffer<f32>,
}

impl AudioDecoder for Ac3 {
    fn codec_info(&self) -> &CodecInfo {
        let i = (self.parametros.codec == CODEC_ID_EAC3) as usize;
        &Self::supported_codecs()[i].info
    }

    fn codec_params(&self) -> &AudioCodecParameters {
        &self.parametros
    }

    fn reset(&mut self) {
        self.decodificador.reset();
    }

    fn decode_ref(&mut self, paquete: &PacketRef<'_>) -> ResultSym<GenericAudioBufferRef<'_>> {
        self.bufer.clear();
        let audio = self.decodificador.decode(paquete.data).map_err(|e| ErrorSym::DecodeError(match e {
            Error::Checksum => "ac3: check sum",
            Error::Truncated => "ac3: truncated frame",
            Error::Invalid(e) | Error::Unsupported(e) => e,
            _ => "ac3",
        }))?;
        let (canales, frames) = (posiciones(audio.channels()), audio.frames());
        if self.bufer.spec().rate() != audio.sample_rate() || self.bufer.spec().channels() != &canales || self.bufer.capacity() < frames {
            self.bufer = AudioBuffer::new(AudioSpec::new(audio.sample_rate(), canales), frames);
        }
        self.bufer.render_uninit(Some(frames));
        self.bufer.copy_from_slice_interleaved(&audio.samples());
        self.bufer.trim(paquete.trim_start.get() as usize, paquete.trim_end.get() as usize);
        Ok(self.bufer.as_generic_audio_buffer_ref())
    }

    fn finalize(&mut self) -> FinalizeResult {
        FinalizeResult::default()
    }

    fn last_decoded(&self) -> GenericAudioBufferRef<'_> {
        self.bufer.as_generic_audio_buffer_ref()
    }
}

impl RegisterableAudioDecoder for Ac3 {
    fn try_registry_new(p: &AudioCodecParameters, _: &AudioDecoderOptions) -> ResultSym<Box<dyn AudioDecoder>> {
        Ok(Box::new(Ac3 { parametros: p.clone(), decodificador: ac3::Decoder::with_options(OPCIONES_AC3), bufer: AudioBuffer::new(AudioSpec::new(48_000, Channels::Discrete(1)), 1) }))
    }

    fn supported_codecs() -> &'static [SupportedAudioCodec] {
        const fn uno(id: AudioCodecId, short_name: &'static str, long_name: &'static str) -> SupportedAudioCodec {
            SupportedAudioCodec { id, info: CodecInfo { short_name, long_name, profiles: &[] } }
        }
        &[const { uno(CODEC_ID_AC3, "ac3", "AC-3 (Dolby Digital)") }, const { uno(CODEC_ID_EAC3, "eac3", "E-AC-3 (Dolby Digital Plus)") }]
    }
}
