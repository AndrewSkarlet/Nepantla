//! Lectura y decodificación con Symphonia.
//!
//! Distingue cómo termina un archivo: fin normal, archivo incompleto (truncado),
//! error de lectura o error fatal. Los paquetes dañados se saltan y se cuentan.

use std::io::{ErrorKind, Read, Seek, SeekFrom};
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::Arc;
use std::time::Instant;

use symphonia::core::codecs::audio::{AudioDecoder, AudioDecoderOptions};
use symphonia::core::errors::Error as ErrorSym;
use symphonia::core::formats::probe::Hint;
use symphonia::core::formats::{FormatOptions, FormatReader, TrackType};
use symphonia::core::io::{MediaSource, MediaSourceStream};
use symphonia::core::meta::MetadataOptions;

use crate::contratos::{DistribucionCanales, ErrorMotor, InfoOrigen};
use crate::diagnostico::eventos::{codigo, Nivel};
use crate::diagnostico::metricas::Metricas;

/// Envoltura del archivo que cuenta bytes y tiempo de lectura (lectura LÓGICA)
pub struct LectorContado<R> {
    interno: R,
    tamano: Option<u64>,
    metricas: Arc<Metricas>,
}

impl<R> LectorContado<R> {
    pub fn nuevo(interno: R, tamano: Option<u64>, metricas: Arc<Metricas>) -> Self {
        Self { interno, tamano, metricas }
    }
}

impl<R: Read> Read for LectorContado<R> {
    fn read(&mut self, buf: &mut [u8]) -> std::io::Result<usize> {
        let t = Instant::now();
        let r = self.interno.read(buf);
        self.metricas.ns_lectura.fetch_add(t.elapsed().as_nanos() as u64, Relaxed);
        match &r {
            Ok(n) => { self.metricas.bytes_leidos.fetch_add(*n as u64, Relaxed); }
            Err(_) => { self.metricas.errores_lectura.fetch_add(1, Relaxed); }
        }
        r
    }
}

impl<R: Seek> Seek for LectorContado<R> {
    fn seek(&mut self, pos: SeekFrom) -> std::io::Result<u64> { self.interno.seek(pos) }
}

impl<R: Read + Seek + Send + Sync> MediaSource for LectorContado<R> {
    fn is_seekable(&self) -> bool { true }
    fn byte_len(&self) -> Option<u64> { self.tamano }
}

pub struct Abierto {
    pub formato: Box<dyn FormatReader + 'static>,
    pub decodificador: Box<dyn AudioDecoder>,
    pub info: InfoOrigen,
    pub pista: u32,
}

/// Abre el archivo, detecta el formato y crea el decodificador
pub fn abrir(fuente: Box<dyn MediaSource>, extension: &str) -> Result<Abierto, ErrorMotor> {
    let flujo = MediaSourceStream::new(fuente, Default::default());
    let mut pista = Hint::new();
    if !extension.is_empty() {
        pista.with_extension(extension);
    }
    let formato = symphonia::default::get_probe()
        .probe(&pista, flujo, FormatOptions::default(), MetadataOptions::default())
        .map_err(|e| ErrorMotor::fatal("FORMATO_NO_RECONOCIDO", format!("Symphonia no reconoce el formato: {e}")))?;
    let pistas_totales = formato.tracks().len();
    let elegida = formato
        .default_track(TrackType::Audio)
        .ok_or_else(|| ErrorMotor::fatal("SIN_PISTA_DE_AUDIO", "El archivo no tiene pista de audio"))?
        .clone();
    let p = elegida
        .codec_params
        .as_ref()
        .and_then(|c| c.audio())
        .ok_or_else(|| ErrorMotor::fatal("SIN_PISTA_DE_AUDIO", "La pista no tiene parámetros de audio"))?
        .clone();
    let registro_codecs = symphonia::default::get_codecs();
    let codec = registro_codecs.get_audio_decoder(p.codec).map(|d| d.codec.info.short_name.to_string());
    let decodificador = registro_codecs
        .make_audio_decoder(&p, &AudioDecoderOptions::default())
        .map_err(|e| ErrorMotor::fatal("CODEC_NO_SOPORTADO", format!("Symphonia no puede decodificar «{}»: {e}", codec.clone().unwrap_or_else(|| "desconocido".into()))))?;
    let canales = p.channels.as_ref().map(|c| c.count() as u16);
    let frecuencia = p.sample_rate;
    let duracion_frames = elegida.num_frames;
    let info = InfoOrigen {
        contenedor: if extension.is_empty() { None } else { Some(extension.to_uppercase()) },
        codec,
        frecuencia,
        bits: p.bits_per_sample,
        canales,
        distribucion: DistribucionCanales::desde_cantidad(canales),
        duracion_ms: match (duracion_frames, frecuencia) {
            (Some(n), Some(f)) if f > 0 => Some(n * 1000 / f as u64),
            _ => None,
        },
        duracion_frames,
        pista_seleccionada: Some(elegida.id),
        pistas_totales,
        decodificador: "symphonia 0.6".into(),
    };
    Ok(Abierto { formato, decodificador, info, pista: elegida.id })
}

/// Cómo terminó la decodificación
#[derive(Clone, Debug, PartialEq)]
pub enum FinDecodificacion {
    FinNormal,
    ArchivoIncompleto { esperados: u64, obtenidos: u64 },
    ErrorLectura(String),
    Detenido,
    ErrorFatal(String),
}

impl FinDecodificacion {
    pub fn codigo(&self) -> &'static str {
        match self {
            Self::FinNormal => "FIN_NORMAL",
            Self::ArchivoIncompleto { .. } => "ARCHIVO_INCOMPLETO",
            Self::ErrorLectura(_) => "ERROR_LECTURA",
            Self::Detenido => "DETENIDO_POR_USUARIO",
            Self::ErrorFatal(_) => "ERROR_FATAL",
        }
    }
}

/// Decodifica hasta el final. `entregar(muestras_entrelazadas, canales)` recibe cada
/// bloque en Float32 y devuelve false para detener. `aviso` recibe eventos.
pub fn decodificar(
    abierto: &mut Abierto,
    metricas: &Metricas,
    parar: &AtomicBool,
    mut entregar: impl FnMut(&[f32], usize) -> bool,
    mut aviso: impl FnMut(&'static str, Nivel, String),
) -> FinDecodificacion {
    let frecuencia = abierto.info.frecuencia.unwrap_or(0) as u64;
    let mut muestras: Vec<f32> = Vec::with_capacity(16 * 1024);
    let mut ventana_frames = 0u64;
    let mut ventana_ns = 0u64;

    loop {
        if parar.load(Relaxed) {
            return FinDecodificacion::Detenido;
        }
        let t_lectura = Instant::now();
        let paquete = match abierto.formato.next_packet() {
            Ok(Some(p)) => p,
            // 0.6: el final normal del archivo es Ok(None)
            Ok(None) => {
                let obtenidos = metricas.frames_decodificados.load(Relaxed);
                return match abierto.info.duracion_frames {
                    // Faltan más de 0.5 % de los frames declarados: archivo truncado
                    Some(esperados) if obtenidos + esperados / 200 < esperados => {
                        FinDecodificacion::ArchivoIncompleto { esperados, obtenidos }
                    }
                    _ => FinDecodificacion::FinNormal,
                };
            }
            // 0.6: un fin de archivo inesperado es un archivo cortado
            Err(ErrorSym::IoError(e)) if e.kind() == ErrorKind::UnexpectedEof => {
                let obtenidos = metricas.frames_decodificados.load(Relaxed);
                return FinDecodificacion::ArchivoIncompleto {
                    esperados: abierto.info.duracion_frames.unwrap_or(obtenidos),
                    obtenidos,
                };
            }
            Err(ErrorSym::IoError(e)) => return FinDecodificacion::ErrorLectura(e.to_string()),
            Err(ErrorSym::ResetRequired) => {
                abierto.decodificador.reset();
                metricas.recuperaciones.fetch_add(1, Relaxed);
                aviso(codigo::DECODIFICADOR_REINICIADO, Nivel::Advertencia, "El formato pidió reiniciar el decodificador".into());
                continue;
            }
            Err(e) => return FinDecodificacion::ErrorFatal(e.to_string()),
        };
        let ns_lectura = t_lectura.elapsed().as_nanos() as u64;
        if paquete.track_id != abierto.pista {
            continue;
        }

        let t_decodificacion = Instant::now();
        let decodificado = match abierto.decodificador.decode(&paquete) {
            Ok(d) => d,
            Err(ErrorSym::DecodeError(m)) => {
                metricas.paquetes_danados.fetch_add(1, Relaxed);
                metricas.errores_recuperables.fetch_add(1, Relaxed);
                aviso(codigo::PAQUETE_DANADO, Nivel::Advertencia, format!("Paquete dañado, se salta: {m}"));
                continue;
            }
            Err(ErrorSym::IoError(e)) => {
                metricas.paquetes_danados.fetch_add(1, Relaxed);
                metricas.errores_recuperables.fetch_add(1, Relaxed);
                aviso(codigo::PAQUETE_DANADO, Nivel::Advertencia, format!("Paquete ilegible, se salta: {e}"));
                continue;
            }
            Err(ErrorSym::ResetRequired) => {
                abierto.decodificador.reset();
                metricas.recuperaciones.fetch_add(1, Relaxed);
                continue;
            }
            Err(e) => {
                metricas.errores_decodificacion.fetch_add(1, Relaxed);
                return FinDecodificacion::ErrorFatal(e.to_string());
            }
        };
        let canales = decodificado.spec().channels().count().max(1);
        // Se reusa el vector (solo crece si no alcanza: sin asignar en cada paquete)
        muestras.resize(decodificado.samples_interleaved(), 0.0);
        decodificado.copy_to_slice_interleaved(&mut muestras[..]);
        let frames = (muestras.len() / canales) as u64;
        let ns_decodificacion = t_decodificacion.elapsed().as_nanos() as u64;
        metricas.registrar_paquete(ns_decodificacion, frames);

        // Factor de tiempo real por ventanas de ~1 s de audio
        ventana_frames += frames;
        ventana_ns += ns_lectura + ns_decodificacion;
        if frecuencia > 0 && ventana_frames >= frecuencia {
            let audio_ns = ventana_frames * 1_000_000_000 / frecuencia;
            if let Some(rtf) = crate::diagnostico::metricas::factor_tiempo_real(audio_ns, ventana_ns) {
                metricas.registrar_ventana_rtf(rtf);
            }
            ventana_frames = 0;
            ventana_ns = 0;
        }

        if !entregar(&muestras, canales) {
            return FinDecodificacion::Detenido;
        }
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;
    use std::io::Cursor;

    /// WAV PCM 16-bit sintético. `frames_declarados` puede ser mayor que los reales (truncado).
    fn wav(frecuencia: u32, canales: u16, frames_reales: u32, frames_declarados: u32) -> Vec<u8> {
        let bytes_por_frame = 2 * canales as u32;
        let datos_declarados = frames_declarados * bytes_por_frame;
        let mut v = Vec::new();
        v.extend_from_slice(b"RIFF");
        v.extend_from_slice(&(36 + datos_declarados).to_le_bytes());
        v.extend_from_slice(b"WAVEfmt ");
        v.extend_from_slice(&16u32.to_le_bytes());
        v.extend_from_slice(&1u16.to_le_bytes()); // PCM
        v.extend_from_slice(&canales.to_le_bytes());
        v.extend_from_slice(&frecuencia.to_le_bytes());
        v.extend_from_slice(&(frecuencia * bytes_por_frame).to_le_bytes());
        v.extend_from_slice(&(bytes_por_frame as u16).to_le_bytes());
        v.extend_from_slice(&16u16.to_le_bytes());
        v.extend_from_slice(b"data");
        v.extend_from_slice(&datos_declarados.to_le_bytes());
        for i in 0..(frames_reales * canales as u32) {
            let muestra = ((i % 200) as i16 - 100) * 100;
            v.extend_from_slice(&muestra.to_le_bytes());
        }
        v
    }

    fn correr(datos: Vec<u8>) -> (FinDecodificacion, Arc<Metricas>, InfoOrigen, u64) {
        let metricas = Arc::new(Metricas::nuevas());
        let tamano = datos.len() as u64;
        let fuente = LectorContado::nuevo(Cursor::new(datos), Some(tamano), metricas.clone());
        let mut ab = abrir(Box::new(fuente), "wav").expect("debe abrir");
        let info = ab.info.clone();
        let parar = AtomicBool::new(false);
        let mut entregadas = 0u64;
        let fin = decodificar(&mut ab, &metricas, &parar, |m, _| { entregadas += m.len() as u64; true }, |_, _, _| {});
        (fin, metricas, info, entregadas)
    }

    #[test]
    fn archivo_completo_termina_normal() {
        let (fin, m, info, muestras) = correr(wav(44_100, 2, 44_100, 44_100));
        assert_eq!(fin, FinDecodificacion::FinNormal);
        assert_eq!(info.frecuencia, Some(44_100));
        assert_eq!(info.canales, Some(2));
        assert_eq!(info.bits, Some(16));
        assert_eq!(info.duracion_ms, Some(1000));
        assert_eq!(m.frames_decodificados.load(Relaxed), 44_100);
        assert_eq!(muestras, 88_200);
        assert!(m.bytes_leidos.load(Relaxed) > 176_000);
    }

    #[test]
    fn archivo_truncado_se_reporta_incompleto() {
        let (fin, _, _, _) = correr(wav(48_000, 2, 24_000, 48_000));
        match fin {
            FinDecodificacion::ArchivoIncompleto { esperados, obtenidos } => {
                assert_eq!(esperados, 48_000);
                assert!(obtenidos <= 24_000);
            }
            otro => panic!("se esperaba ARCHIVO_INCOMPLETO, salió {otro:?}"),
        }
    }

    #[test]
    fn mono_se_detecta() {
        let (fin, _, info, _) = correr(wav(22_050, 1, 2_205, 2_205));
        assert_eq!(fin, FinDecodificacion::FinNormal);
        assert_eq!(info.distribucion, DistribucionCanales::Mono);
    }

    #[test]
    fn basura_no_se_reconoce_y_no_truena() {
        let metricas = Arc::new(Metricas::nuevas());
        let datos = vec![7u8; 4096];
        let fuente = LectorContado::nuevo(Cursor::new(datos), Some(4096), metricas);
        let r = abrir(Box::new(fuente), "");
        assert_eq!(r.err().map(|e| e.codigo), Some("FORMATO_NO_RECONOCIDO"));
    }

    #[test]
    fn detener_corta_la_decodificacion() {
        let metricas = Arc::new(Metricas::nuevas());
        let datos = wav(44_100, 2, 44_100, 44_100);
        let tamano = datos.len() as u64;
        let fuente = LectorContado::nuevo(Cursor::new(datos), Some(tamano), metricas.clone());
        let mut ab = abrir(Box::new(fuente), "wav").unwrap();
        let parar = AtomicBool::new(true);
        let fin = decodificar(&mut ab, &metricas, &parar, |_, _| true, |_, _, _| {});
        assert_eq!(fin, FinDecodificacion::Detenido);
    }
}
