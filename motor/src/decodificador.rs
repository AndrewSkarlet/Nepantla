//! Lectura y decodificación con Symphonia.
//!
//! Distingue cómo termina un archivo: fin normal, archivo incompleto (truncado),
//! error de lectura o error fatal. Los paquetes dañados se saltan y se cuentan.

use std::io::{ErrorKind, Read, Seek, SeekFrom};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::Relaxed};
use std::sync::Arc;
use std::time::Instant;

use symphonia::core::codecs::audio::well_known::{CODEC_ID_AAC, CODEC_ID_AC3, CODEC_ID_EAC3};
use symphonia::core::codecs::audio::{AudioDecoder, AudioDecoderOptions};
use symphonia::core::errors::{Error as ErrorSym, SeekErrorKind};
use symphonia::core::formats::{FormatReader, SeekMode, SeekTo, TrackType};
use symphonia::core::units::{Time, TimeBase};
use symphonia::core::io::{MediaSource, MediaSourceStream};

use crate::contratos::{DistribucionCanales, ErrorMotor, InfoOrigen};
use crate::diagnostico::eventos::{codigo, Nivel};
use crate::diagnostico::metricas::{Metricas, RitmoPista};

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

/// Un archivo que se lee solo hasta `fin`: lo de después (etiquetas al final) no existe para quien lo lee
pub(crate) struct Recortado {
    interno: Box<dyn MediaSource>,
    pos: u64,
    fin: u64,
}

impl Recortado {
    pub fn nuevo(interno: Box<dyn MediaSource>, fin: u64) -> Self {
        Self { interno, pos: 0, fin }
    }
}

impl Read for Recortado {
    fn read(&mut self, buf: &mut [u8]) -> std::io::Result<usize> {
        let quedan = self.fin.saturating_sub(self.pos).min(buf.len() as u64) as usize;
        if quedan == 0 {
            return Ok(0);
        }
        let n = self.interno.read(&mut buf[..quedan])?;
        self.pos += n as u64;
        Ok(n)
    }
}

impl Seek for Recortado {
    fn seek(&mut self, pos: SeekFrom) -> std::io::Result<u64> {
        // Desde el final: desde el recortado
        let pos = match pos {
            SeekFrom::End(d) => SeekFrom::Start(self.fin.checked_add_signed(d).ok_or(ErrorKind::InvalidInput)?),
            // Con la posición propia: el interno puede haber quedado en otra tras una lectura fallida
            SeekFrom::Current(d) => SeekFrom::Start(self.pos.checked_add_signed(d).ok_or(ErrorKind::InvalidInput)?),
            otro => otro,
        };
        self.pos = self.interno.seek(pos)?;
        Ok(self.pos)
    }
}

impl MediaSource for Recortado {
    fn is_seekable(&self) -> bool { self.interno.is_seekable() }
    fn byte_len(&self) -> Option<u64> { Some(self.fin) }
}

/// FLAC con ID3v1 o APEv2 al final: Symphonia lee la etiqueta como parte del último frame, falla su
/// CRC y lo descarta (73 ms menos y un aviso de archivo incompleto). Se le da el archivo sin ella.
fn flac_sin_etiquetas_al_final(mut fuente: Box<dyn MediaSource>) -> std::io::Result<Box<dyn MediaSource>> {
    let fin = if es_flac(&mut *fuente)? { crate::metadatos::fin_sin_etiquetas(&mut *fuente)? } else { None };
    fuente.seek(SeekFrom::Start(0))?;
    Ok(match fin {
        Some(fin) => Box::new(Recortado::nuevo(fuente, fin)),
        None => fuente,
    })
}

/// La firma «fLaC», al principio o después de un ID3v2
fn es_flac(f: &mut dyn MediaSource) -> std::io::Result<bool> {
    let mut b = [0u8; 10];
    f.seek(SeekFrom::Start(0))?;
    if f.read_exact(&mut b).is_err() {
        return Ok(false); // no hay ni 10 bytes: lo dirá el contenedor
    }
    if &b[..3] == b"ID3" {
        // El tamaño va en 4 bytes de 7 bits, sin la cabecera de 10
        let largo = b[6..10].iter().fold(0u64, |s, x| s << 7 | (x & 0x7f) as u64);
        f.seek(SeekFrom::Start(10 + largo))?;
        if f.read_exact(&mut b[..4]).is_err() {
            return Ok(false);
        }
    }
    Ok(&b[..4] == b"fLaC")
}

pub struct Abierto {
    /// ReplayGain que declara el archivo (0.12.0, bloque 4)
    pub replaygain: crate::replaygain::EtiquetasRg,
    /// Lo que pidió la app para esta pista (ajustes de ReplayGain y su análisis guardado)
    pub peticion_ganancia: Option<crate::replaygain::PeticionGanancia>,
    /// Symphonia (contenedor + códec) o un decodificador propio (APE, WavPack, DSD)
    pub lector: Lector,
    pub info: InfoOrigen,
    pub pista: u32,
    pub base_tiempo: Option<TimeBase>,
    /// Encoder delay / padding que declara el contenedor (None = no lo declara).
    /// Symphonia los recorta al decodificar cuando existen (MP3 con LAME, Vorbis);
    /// el motor nunca los inventa.
    pub retardo_codificador: Option<u32>,
    pub relleno_codificador: Option<u32>,
    /// El retardo no lo dice el archivo: es el mínimo de cualquier AAC-LC (M4A por fragmentos)
    pub retardo_supuesto: bool,
    /// Posiciones de los canales en el orden del bloque (bits de Position); vacío = por cantidad
    pub posiciones: Vec<u64>,
    /// Frames del archivo ya entregados (sigue contando entre la predecodificación y la
    /// decodificación: el aviso de archivo truncado los necesita todos)
    pub posicion: u64,
    /// Donde tiene que empezar el paquete que sigue, en frames según las marcas del contenedor
    /// (None = no se sabe). Si empieza después, en medio había datos dañados
    pub esperado: Option<i64>,
    /// La marca del último paquete, como la da el contenedor
    pub marca: Option<i64>,
    /// Tras buscar en Matroska, Symphonia 0.6.1 marca mal los bloques del grupo donde cae (convierte
    /// mal el tiempo del índice): con el salto al grupo siguiente no se puede saber si hay un hueco
    pub marcas_dudosas: bool,
    /// El hueco de unos datos dañados que falta entregar como silencio, y el paquete que va detrás
    /// (la predecodificación puede parar en medio)
    pub hueco: Hueco,
    /// Primer tramo ya decodificado al preparar la pista (bloque 7, punto 2)
    pub preludio: Option<Preludio>,
    /// Nombre del archivo para los avisos (la ruta del descriptor; None = no se sabe)
    pub nombre: Option<String>,
    /// Lo que el lector propio dejó para el diagnóstico de la apertura (DSD_ABIERTO)
    pub diagnostico_apertura: Option<serde_json::Value>,
    /// Muestras NaN o infinitas que trajo esta pista (MUESTRAS_NO_FINITAS se avisa con la primera)
    pub no_finitas: u64,
    /// Ritmo del decodificador en esta pista (lectores propios: APE, WavPack y DSD), para el
    /// diagnóstico. Compartido: la sesión lo lee mientras el decodificador trabaja
    pub ritmo: Arc<RitmoPista>,
    /// DSD: los extremos de la pista, para el gapless (los pone la sesión al abrir)
    pub empalme: Option<Arc<crate::dsd::Empalme>>,
    /// Lo que se oía (ms) al pedir la última búsqueda; lo escribe la sesión. Si la búsqueda falla se vuelve
    /// ahí: el decodificador va varios segundos por delante. None = no se sabe
    pub oida_ms: Option<Arc<AtomicU64>>,
    /// Opus: la ganancia que pide su cabecera, que se aplica siempre (RFC 7845, 5.1); 1.0 = ninguna
    pub ganancia_cabecera: f64,
    /// La marca del contenedor (en frames) donde empieza la canción: el retardo del codificador en AAC de
    /// MP4 y en Opus de Ogg. Todo lo demás (posición, búsqueda, huecos) se cuenta desde ahí
    pub origen: u64,
    /// Frames de la canción si el contenedor dice cuánto relleno hay al final y no lo quita Symphonia
    pub largo: Option<u64>,
    /// Opus y AC-3 en Matroska: el retardo exacto (sus marcas lo llevan redondeado al ms)
    retardo_exacto: Option<u64>,
    /// El primer paquete, si se leyó al abrir para saber en qué marca empieza (FLAC)
    primero: Option<symphonia::core::packet::Packet>,
    /// La que dio la app, para reabrir el lector
    extension: String,
    /// Un Ogg sin su última página: está cortado (nada más lo dice, porque la duración va en ella)
    sin_final: bool,
    /// Las canciones del archivo que no se pudieron leer y faltan por decir
    saltadas: crate::contenedores::Saltadas,
    /// Una emisión en vivo: no se puede volver atrás, y otra canción de un Ogg es el final (la app vuelve a conectar)
    en_vivo: bool,
    /// El lector llegó al final del archivo
    al_final: bool,
    /// La pista es solo un trozo del archivo (ver `virtuales`)
    pub tramo: Option<crate::virtuales::Tramo>,
}

impl Abierto {
    /// Al terminar de decodificar todo (abrir_para_analizar): ¿es el audio que se guardó? None = el archivo no
    /// trae su suma (solo FLAC la tiene), o no es de este audio (recortado sin recodificar)
    pub fn suma_coincide(&mut self) -> Option<bool> {
        if self.origen != 0 || self.info.duracion_frames != Some(self.posicion) {
            return None;
        }
        match &mut self.lector {
            Lector::Symphonia { decodificador, .. } => decodificador.finalize().verify_ok,
            Lector::Propio(_) => None,
        }
    }

    /// Cuántos frames va a entregar la pista, si el archivo lo dice de verdad. None = no lo dice o solo
    /// es una estimación (MP3 sin Xing): no se sabe cuándo termina hasta llegar
    pub fn frames_totales(&self) -> Option<u64> {
        if let Some(t) = &self.tramo {
            return t.largo;
        }
        let quitados = self.retardo_codificador.unwrap_or(0) as u64 + self.relleno_codificador.unwrap_or(0) as u64;
        self.largo.or(self.info.duracion_frames.map(|n| n.saturating_sub(quitados))).or_else(|| match &self.lector {
            Lector::Symphonia { formato, .. } => duracion_del_contenedor(&**formato, self.info.frecuencia.unwrap_or(0) as u64).map(|n| n.saturating_sub(quitados)),
            Lector::Propio(_) => None,
        }).filter(|n| *n > 0)
    }
}

#[derive(Default)]
pub struct Hueco {
    frames: u64,
    paquete: Vec<f64>,
    canales: usize,
}

/// Lo que el hilo de preparación ya decodificó de una pista: sale antes que lo demás
#[derive(Default)]
pub struct Preludio {
    /// Bloques tal como los entregó el decodificador (muestras entrelazadas, canales)
    pub bloques: Vec<(Vec<f64>, usize)>,
    /// Avisos del decodificador durante la predecodificación (se publican al usarse)
    pub avisos: Vec<(&'static str, Nivel, String)>,
    /// Si la predecodificación terminó en error, se informa al llegar a ese punto
    pub fin: Option<FinDecodificacion>,
    /// Los bloques ya convertidos por la sesión (en lugar de `bloques`)
    pub convertido: Vec<f64>,
}

impl Preludio {
    pub fn frames(&self) -> u64 {
        self.bloques.iter().map(|(m, c)| (m.len() / (*c).max(1)) as u64).sum()
    }
}

/// Decodifica por adelantado al menos `frames_min` frames (o hasta el final) y los deja en
/// `abierto.preludio`; el decodificador queda listo para seguir desde ahí. Usa sus propias
/// métricas (la pista aún no suena y puede cancelarse): se suman al usarla.
/// `seguir` permite cancelar (pista reemplazada).
pub fn predecodificar(abierto: &mut Abierto, frames_min: u64, parar: &AtomicBool, seguir: impl Fn() -> bool) -> Metricas {
    let metricas = Metricas::nuevas();
    let mut p = abierto.preludio.take().unwrap_or_default();
    let mut frames = p.frames();
    let sin_busqueda = AtomicU64::new(SIN_BUSQUEDA);
    let mut suficiente = false;
    let mut avisos = Vec::new();
    let fin = decodificar_en_linea(abierto, &metricas, parar, &sin_busqueda, |e| {
        if let Entrega::Audio(m, c) = e {
            p.bloques.push((m.to_vec(), c));
            frames += (m.len() / c.max(1)) as u64;
        }
        suficiente = frames >= frames_min;
        !suficiente && seguir()
    }, |c, n, t| avisos.push((c, n, t)));
    p.avisos.extend(avisos);
    // Al final del archivo, el decodificador lo vuelve a ver al seguir; un error se guarda
    if !suficiente && matches!(fin, FinDecodificacion::ErrorFatal(_) | FinDecodificacion::ErrorLectura(_)) {
        p.fin = Some(fin);
    }
    abierto.preludio = Some(p);
    metricas
}

pub enum Lector {
    Symphonia { formato: Box<dyn FormatReader + 'static>, decodificador: Box<dyn AudioDecoder> },
    Propio(Box<dyn crate::propios::FuentePropia>),
}

/// Lo que el decodificador entrega a la sesión
pub enum Entrega<'a> {
    /// Muestras f64 entrelazadas y número de canales (0.12.0: el motor procesa en f64;
    /// entero de 16/24/32 bits y float32 caben exactos en f64)
    Audio(&'a [f64], usize),
    /// Se buscó una posición: lo que siga empieza en `ms` (descartar lo anterior)
    /// (`frame`: lo mismo, exacto)
    Busqueda { ms: u64, frame: u64 },
    /// Primer tramo que la sesión ya convirtió al preparar la pista (f64 estéreo a la
    /// frecuencia de salida): sale primero, mientras el decodificador sigue en su hilo
    Convertido(&'a [f64]),
}

/// Valor de `buscar` cuando no hay búsqueda pendiente
pub const SIN_BUSQUEDA: u64 = u64::MAX;

/// Abre el archivo, detecta el formato y crea el decodificador
pub fn abrir(fuente: Box<dyn MediaSource>, extension: &str) -> Result<Abierto, ErrorMotor> {
    abrir_con(fuente, extension, crate::dsd::OpcionesDsd::default())
}

/// `abrir` con los ajustes de la conversión DSD (0.20.0; solo cuentan si el archivo es DSF o DFF)
pub fn abrir_con(fuente: Box<dyn MediaSource>, extension: &str, dsd: crate::dsd::OpcionesDsd) -> Result<Abierto, ErrorMotor> {
    abrir_todo(fuente, extension, dsd, false)
}

/// Para el análisis de la biblioteca (0.28.0): suma el MD5 de lo que decodifica (ver `suma_coincide`) y usa
/// la conversión DSD más ligera, que mide lo mismo (0.005 LUFS)
pub fn abrir_para_analizar(fuente: Box<dyn MediaSource>, extension: &str) -> Result<Abierto, ErrorMotor> {
    abrir_todo(fuente, extension, crate::dsd::OpcionesDsd { ligero: true, en_f32: true }, true)
}

/// Tiene video y ninguna pista de audio, ni siquiera de un códec que Core no lea (la portada animada de un
/// disco, p. ej.): no es una canción, y tampoco está dañado
pub fn es_video_sin_audio(formato: &dyn symphonia::core::formats::FormatReader) -> bool {
    let hay = |t: TrackType| formato.tracks().iter().any(|p| p.track_type() == Some(t));
    hay(TrackType::Video) && !hay(TrackType::Audio)
}

/// Lo que sale de aquí declara una frecuencia posible, o ninguna: lo usan igual lo que suena, la siguiente, el análisis y las
/// canciones de un Ogg
fn abrir_todo(fuente: Box<dyn MediaSource>, extension: &str, dsd: crate::dsd::OpcionesDsd, sumar: bool) -> Result<Abierto, ErrorMotor> {
    let abierto = abrir_sin_revisar(fuente, extension, dsd, sumar)?;
    crate::salida::plan::revisar_frecuencia_de_archivo(abierto.info.frecuencia)?;
    Ok(abierto)
}

fn abrir_sin_revisar(mut fuente: Box<dyn MediaSource>, extension: &str, dsd: crate::dsd::OpcionesDsd, sumar: bool) -> Result<Abierto, ErrorMotor> {
    // En vivo no hay etiquetas al final, y los formatos propios necesitan saltar en el archivo
    let en_vivo = !fuente.is_seekable();
    let (mut rg_extra, mut sin_final) = Default::default();
    if !en_vivo {
        // ReplayGain que Symphonia no expone (WAV id3, APEv2, DSF/DFF ID3): antes, y vuelve al inicio
        rg_extra = crate::replaygain::leer_extra(&mut *fuente, extension);
        // Formatos que Symphonia no lee (bloque 5a): por la firma del archivo
        if let Some(tipo) = crate::propios::detectar_con(&mut *fuente, extension) {
            return abrir_propio(tipo, fuente, extension, rg_extra, dsd);
        }
        sin_final = ogg_sin_final(&mut *fuente);
        fuente = flac_sin_etiquetas_al_final(fuente)
            .map_err(|e| ErrorMotor::fatal("ERROR_LECTURA", format!("No se pudo leer el archivo: {e}")))?;
    }
    let flujo = MediaSourceStream::new(fuente, Default::default());
    let saltadas = crate::contenedores::Saltadas::default();
    let mut formato = crate::contenedores::abrir_contando(flujo, extension, &saltadas)
        .map_err(|e| match e {
            // No se pudo leer: problema de almacenamiento, no del archivo
            ErrorSym::IoError(io) if io.kind() != ErrorKind::UnexpectedEof => ErrorMotor::fatal("ERROR_LECTURA", format!("No se pudo leer el archivo: {io}")),
            // Datos mal formados o cortados: el archivo está dañado
            ErrorSym::IoError(_) | ErrorSym::DecodeError(_) | ErrorSym::LimitError(_) =>
                ErrorMotor::fatal("ARCHIVO_CORRUPTO", format!("El contenedor está dañado o incompleto: {e}")),
            _ => ErrorMotor::fatal("FORMATO_NO_RECONOCIDO", format!("{AUN_NO_COMPATIBLE}: contenedor no reconocido ({e})")),
        })?;
    if es_video_sin_audio(&*formato) {
        return Err(ErrorMotor::fatal("VIDEO_SIN_AUDIO", "Es un video sin audio"));
    }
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
    // AC-3, E-AC-3 y DTS: los canales están en cada paquete, y el contenedor no los dice bien
    let paquete_visto = crate::codecs::es_de_paquetes(p.codec).then(|| primer_paquete(&mut formato, elegida.id)).flatten();
    let (p, nombre_codec) = paquete_visto.as_ref().map_or((p.clone(), None), |x| crate::codecs::completar(&p, &x.data));
    let registro_codecs = codecs();
    let codec = registro_codecs.get_audio_decoder(p.codec).map(|d| nombre_codec.unwrap_or(d.codec.info.short_name).to_string());
    let decodificador = match registro_codecs.get_audio_decoder(p.codec) {
        // Symphonia no trae decodificador para este códec (p. ej. Opus en 0.6.1)
        None => {
            let nombre = nombre_codec_sin_decodificador(p.codec);
            return Err(ErrorMotor::fatal("CODEC_NO_SOPORTADO", format!("{AUN_NO_COMPATIBLE}: {nombre}")));
        }
        Some(_) => match registro_codecs.make_audio_decoder(&sin_retardo_opus(&p), &AudioDecoderOptions::default().verify(sumar)) {
            Ok(d) => d,
            // HE-AAC con señalización explícita (la configuración declara SBR o PS), u otro AAC
            Err(ErrorSym::Unsupported(e)) if p.codec == CODEC_ID_AAC => {
                let error = ErrorMotor::fatal("CODEC_NO_SOPORTADO", format!("{}: {} ({e})", AUN_NO_COMPATIBLE, nombre_aac(p.extra_data.as_deref())));
                return con_el_sistema(formato, &elegida, &p, extension, rg_extra).unwrap_or(Err(error));
            }
            Err(e @ ErrorSym::Unsupported(_)) => return Err(ErrorMotor::fatal("CODEC_NO_SOPORTADO",
                format!("{AUN_NO_COMPATIBLE}: variante de {} ({e})", codec.clone().unwrap_or_default()))),
            Err(e) => return Err(ErrorMotor::fatal("ERROR_INICIALIZACION_DECODIFICADOR",
                format!("No se pudo crear el decodificador de «{}»: {e}", codec.clone().unwrap_or_default()))),
        },
    };
    // HE-AAC con señalización implícita (se declara AAC-LC y el SBR viaja en los datos): se mira
    // en los primeros paquetes, antes de que suene nada, en lugar de reproducir solo el núcleo AAC-LC (la mitad
    // del ancho de banda). Lo decodifica Android; si no puede, se rechaza
    if p.codec == CODEC_ID_AAC {
        if let Err(e) = revisar_he_aac(&mut formato, elegida.id, extension) {
            let es_he = e.codigo == "CODEC_NO_SOPORTADO";
            return es_he.then(|| con_el_sistema(formato, &elegida, &p, extension, rg_extra)).flatten().unwrap_or(Err(e));
        }
    }
    // Un códec con pérdida no tiene bits: entrega float (Matroska puede declarar 16 para un Opus)
    let (bits, formato_archivo) = if codec.as_deref().is_some_and(codec_con_perdida) {
        (None, None)
    } else {
        // (un CAF comprimido declara 0 bits)
        let bits = p.bits_per_sample.filter(|b| *b > 0).or_else(|| codec.as_deref().and_then(bits_por_nombre_pcm))
            .or_else(|| if codec.as_deref() == Some("alac") { bits_alac(p.extra_data.as_deref()) } else { None });
        // FLAC y ALAC: Symphonia no dice el formato de muestra, sale de sus bits
        let por_bits = || bits.filter(|_| matches!(codec.as_deref(), Some("flac" | "alac"))).map(formato_por_bits);
        (bits, p.sample_format.or_else(|| codec.as_deref().and_then(formato_por_nombre_pcm)).or_else(por_bits))
    };
    let (formato_muestra, conversion_pcm) = describir_formato(formato_archivo, bits);
    let canales = p.channels.as_ref().map(|c| c.count() as u16);
    let posiciones = match &p.channels {
        Some(symphonia::core::audio::Channels::Positioned(m)) => crate::contratos::posiciones_de_mascara(m.bits()),
        _ => Vec::new(),
    };
    let frecuencia = p.sample_rate;
    // Un FLAC recortado sin recodificar conserva la numeración y la duración del original: su primer
    // bloque dice dónde empieza
    let primero = if codec.as_deref() == Some("flac") && marcas_exactas(elegida.time_base, frecuencia.unwrap_or(0) as u64) {
        formato.next_packet().ok().flatten().filter(|p| p.track_id == elegida.id)
    } else {
        None
    };
    // Un Ogg grabado de la radio, igual: empieza a media canción, con la marca que llevaba. Un Opus normal empieza en su retardo
    let en_ogg = (formato.format_info().short_name == "ogg").then(|| (elegida.start_ts.get().max(0) as u64)
        .saturating_sub(p.extra_data.as_deref().and_then(retardo_de_opus).unwrap_or(0)));
    let empieza_en = primero.as_ref().map(|p| p.pts.get().max(0) as u64).or(en_ogg).unwrap_or(0);
    let primero = primero.or(paquete_visto);
    // Un M4A fragmentado (descargas por partes) la lleva en 0: es que no la dice
    let duracion_frames = elegida.num_frames.map(|n| n.saturating_sub(empieza_en)).filter(|n| *n > 0);
    let flac32 = codec.as_deref() == Some("flac") && crate::codecs::bits_de_flac(p.extra_data.as_deref()) == Some(32);
    let biblioteca = if flac32 { crate::codecs::BIBLIOTECA.into() } else { biblioteca_de(codec.as_deref()) };
    let info = InfoOrigen {
        contenedor: Some(if extension.is_empty() { nombre_contenedor(formato.format_info().short_name) } else { extension.to_uppercase() }),
        codec,
        formato_muestra,
        conversion_pcm,
        frecuencia,
        // Si el contenedor no lo declara (p. ej. WAV float en Symphonia), un códec PCM
        // lo dice en su nombre: pcm_f32le = 32 bits en el archivo
        bits,
        canales,
        distribucion: DistribucionCanales::desde_cantidad(canales),
        posiciones_canales: texto_posiciones(&posiciones),
        duracion_ms: match (duracion_frames, frecuencia) {
            (Some(n), Some(f)) if f > 0 => Some(n.saturating_mul(1000) / f as u64),
            _ => duracion_aproximada_ms(&elegida, &*formato),
        },
        duracion_frames,
        pista_seleccionada: Some(elegida.id),
        pistas_totales,
        decodificador: biblioteca,
    };
    let etiquetas = etiquetas_de(&mut formato);
    let replaygain = crate::replaygain::combinar(crate::replaygain::de_etiquetas(etiquetas.iter()), rg_extra);
    let es_opus = p.codec == symphonia::core::codecs::audio::well_known::CODEC_ID_OPUS;
    let ganancia_cabecera = p.extra_data.as_deref().filter(|_| es_opus).map_or(1.0, ganancia_opus);
    let contenedor = formato.format_info().short_name;
    let retardo_opus = p.extra_data.as_deref().filter(|_| es_opus).and_then(retardo_de_opus);
    // AC-3 en Matroska: el del codificador son 256 muestras, el solape de su transformada
    let retardo_ac3 = primero.as_ref().filter(|_| contenedor == "matroska" && matches!(p.codec, CODEC_ID_AC3 | CODEC_ID_EAC3))
        .map(|x| -ts_a_frames_con_signo(x.pts.get(), elegida.time_base, frecuencia.unwrap_or(0) as u64))
        .filter(|r| (r - 256).unsigned_abs() <= frecuencia.unwrap_or(0) as u64 / 1000 + 1)
        .map(|_| 256u64);
    // iTunes lo dice en su propia etiqueta; los demás, en la lista de edición (parche de Symphonia)
    let aac_mp4 = contenedor == "isomp4" && p.codec == symphonia::core::codecs::audio::well_known::CODEC_ID_AAC;
    let declarado = aac_mp4.then(|| itunsmpb(&etiquetas).or(elegida.delay.map(|d| (d, elegida.padding.unwrap_or(0))))).flatten();
    // Por fragmentos (duración 0) muchos no lo dicen en ningún lado: el mínimo, que nunca quita música
    let retardo_supuesto = aac_mp4 && declarado.is_none() && elegida.num_frames == Some(0);
    let recorte_mp4 = declarado.or(retardo_supuesto.then_some((RETARDO_AAC_MINIMO, 0)))
        .filter(|(d, r)| *d <= RETARDO_AAC_MAX && duracion_frames.is_none_or(|n| n > *d as u64 + *r as u64))
        // Por fragmentos no dice cuánto dura: el retardo se quita igual, y el relleno no se sabe dónde empieza
        .map(|(d, r)| (d, duracion_frames.map(|_| r)));
    let (retardo_codificador, relleno_codificador) = match (contenedor, retardo_opus, recorte_mp4) {
        ("isomp4", _, r) => (r.map(|r| r.0), r.and_then(|r| r.1)),
        ("matroska", Some(r), _) => (Some(r as u32), elegida.padding),
        ("matroska", None, _) if retardo_ac3.is_some() => (Some(256), elegida.padding),
        _ => (elegida.delay, elegida.padding),
    };
    let origen = match contenedor {
        "ogg" => empieza_en + retardo_opus.unwrap_or(0),
        _ => recorte_mp4.map_or(empieza_en, |r| r.0 as u64),
    };
    let largo = recorte_mp4.zip(duracion_frames).map(|((d, r), n)| n - d as u64 - r.unwrap_or(0) as u64);
    Ok(Abierto {
        replaygain, peticion_ganancia: None,
        lector: Lector::Symphonia { formato, decodificador }, info, pista: elegida.id, base_tiempo: elegida.time_base,
        retardo_codificador, relleno_codificador, retardo_supuesto, origen, largo, primero, extension: extension.to_string(), al_final: false, tramo: None, sin_final, saltadas, en_vivo,
        retardo_exacto: retardo_opus.filter(|_| contenedor == "matroska").or(retardo_ac3),
        posiciones, posicion: 0, esperado: None, marca: None, marcas_dudosas: false, hueco: Hueco::default(), preludio: None, nombre: None, diagnostico_apertura: None, no_finitas: 0, ritmo: Default::default(), empalme: None, oida_ms: None, ganancia_cabecera,
    })
}

/// El primero de la pista (en un video, los de la imagen pueden ir antes)
fn primer_paquete(formato: &mut Box<dyn FormatReader + 'static>, pista: u32) -> Option<symphonia::core::packet::Packet> {
    (0..1_000).map_while(|_| formato.next_packet().ok().flatten()).find(|p| p.track_id == pista)
}

/// Extensiones que Core sabe leer (bloque 5a). La app las cruza con la biblioteca para
/// avisar qué archivos todavía no se pueden reproducir con Core.
pub const EXTENSIONES_SOPORTADAS: &[(&str, &str)] = &[
    ("flac", "FLAC"), ("mp3", "MP3"), ("mp2", "MP2"), ("mp1", "MP1"),
    ("m4a", "AAC / ALAC en MP4 (HE-AAC, con Android)"), ("mp4", "AAC / ALAC en MP4 (HE-AAC, con Android)"), ("m4b", "AAC en MP4"), ("aac", "AAC (ADTS)"),
    ("wav", "WAV (PCM / float / ADPCM / DTS)"), ("wave", "WAV"), ("aif", "AIFF"), ("aiff", "AIFF"), ("aifc", "AIFF-C"), ("caf", "CAF"),
    ("ogg", "Ogg Vorbis / Opus / FLAC"), ("oga", "Ogg Vorbis / Opus / FLAC"), ("opus", "Opus (libopus)"),
    ("mka", "Matroska (FLAC, Vorbis, Opus, AAC, AC-3, DTS…)"), ("webm", "WebM (Vorbis / Opus)"),
    ("ape", "Monkey's Audio (ape-decoder)"), ("wv", "WavPack, también con DSD (libwavpack)"),
    ("ac3", "AC-3 (Nepantla Codecs)"), ("eac3", "E-AC-3 (Nepantla Codecs)"), ("ec3", "E-AC-3 (Nepantla Codecs)"),
    ("dts", "DTS (Nepantla Codecs)"), ("dtshd", "DTS-HD (Nepantla Codecs)"),
    ("mpc", "Musepack (Nepantla Codecs)"), ("spx", "Speex (Nepantla Codecs)"),
    ("amr", "AMR (Nepantla Codecs)"), ("awb", "AMR-WB (Nepantla Codecs)"), ("3gp", "AMR y AAC (3GP)"),
    ("dsf", "DSD (DSF) → PCM en Core"), ("dff", "DSD (DSDIFF, también con DST) → PCM en Core"), ("iso", "SACD → PCM en Core"),
];

pub fn formatos_soportados() -> serde_json::Value {
    serde_json::Value::Array(EXTENSIONES_SOPORTADAS.iter()
        .map(|(e, d)| serde_json::json!({"extension": e, "descripcion": d})).collect())
}

/// Códecs de Symphonia, más Opus con libopus (bloque 5a), y AC-3, DTS y el FLAC de 32 bits con Nepantla Codecs
pub fn codecs() -> &'static symphonia::core::codecs::registry::CodecRegistry {
    static REGISTRO: std::sync::OnceLock<symphonia::core::codecs::registry::CodecRegistry> = std::sync::OnceLock::new();
    REGISTRO.get_or_init(|| {
        let mut r = symphonia::core::codecs::registry::CodecRegistry::new();
        symphonia::default::register_enabled_codecs(&mut r);
        r.register_audio_decoder::<symphonia_adapter_libopus::OpusDecoder>();
        r.register_audio_decoder::<crate::codecs::Paquetes>();
        r.register_audio_decoder::<crate::codecs::Flac32>();
        r
    })
}

/// Qué biblioteca decodifica cada códec (para el diagnóstico)
fn biblioteca_de(codec: Option<&str>) -> String {
    match codec {
        Some(c) if c.eq_ignore_ascii_case("opus") || c.contains("libopus") => "libopus (adaptador de Symphonia)".into(),
        Some("ac3" | "eac3" | "dts" | "dts-hd") => crate::codecs::BIBLIOTECA.into(),
        _ => format!("Symphonia {VERSION_SYMPHONIA}"),
    }
}

fn texto_posiciones(p: &[u64]) -> Option<String> {
    if p.is_empty() { None } else { Some(p.iter().map(|&x| crate::contratos::nombre_posicion(x)).collect::<Vec<_>>().join(" ")) }
}

fn abrir_propio(tipo: crate::propios::Tipo, fuente: Box<dyn MediaSource>, extension: &str, replaygain: crate::replaygain::EtiquetasRg,
    dsd: crate::dsd::OpcionesDsd) -> Result<Abierto, ErrorMotor> {
    let (mut propio, d) = crate::propios::abrir_con(tipo, fuente, dsd)?;
    let replaygain = propio.replaygain().map_or(replaygain.clone(), |cabecera| crate::replaygain::combinar(replaygain, cabecera));
    Ok(abierto_de(propio, d, extension, replaygain))
}

/// Un AAC que Symphonia no decodifica (HE-AAC), con el decodificador del sistema. None: no hay, o no pudo
fn con_el_sistema(mut formato: Box<dyn FormatReader + 'static>, pista: &symphonia::core::formats::Track, p: &symphonia::core::codecs::audio::AudioCodecParameters,
    extension: &str, rg_extra: crate::replaygain::EtiquetasRg) -> Option<Result<Abierto, ErrorMotor>> {
    use crate::aac_sistema::Recorte;
    let etiquetas = etiquetas_de(&mut formato);
    let (contenedor, pistas_totales) = (formato.format_info().short_name, formato.tracks().len());
    let duracion_ms = duracion_aproximada_ms(pista, &*formato);
    let recorte = (contenedor == "isomp4").then(|| {
        let lista = pista.delay.map(|d| Recorte::Lista(d, pista.padding.unwrap_or(0)));
        itunsmpb(&etiquetas).filter(|(d, _)| *d <= RETARDO_AAC_MAX).map(|(d, r)| Recorte::Itunes(d, r)).or(lista)
    }).flatten();
    Some(crate::aac_sistema::abrir(formato, pista, p, recorte, extension)?.map(|(propio, d)| {
        let mut a = abierto_de(propio, d, extension, crate::replaygain::combinar(crate::replaygain::de_etiquetas(etiquetas.iter()), rg_extra));
        if extension.is_empty() {
            a.info.contenedor = Some(nombre_contenedor(contenedor));
        }
        a.info.duracion_ms = a.info.duracion_ms.or(duracion_ms);
        (a.info.pista_seleccionada, a.info.pistas_totales) = (Some(pista.id), pistas_totales);
        a
    }))
}

fn abierto_de(propio: Box<dyn crate::propios::FuentePropia>, d: crate::propios::Descripcion, extension: &str, replaygain: crate::replaygain::EtiquetasRg) -> Abierto {
    let info = InfoOrigen {
        contenedor: Some(if extension.is_empty() { d.contenedor.to_string() } else { extension.to_uppercase() }),
        codec: Some(d.codec.to_string()),
        formato_muestra: d.formato_muestra,
        conversion_pcm: Some(d.conversion),
        frecuencia: Some(d.frecuencia),
        bits: d.bits,
        canales: Some(d.canales),
        distribucion: DistribucionCanales::desde_cantidad(Some(d.canales)),
        posiciones_canales: texto_posiciones(&d.posiciones),
        duracion_ms: d.duracion_frames.filter(|_| d.frecuencia > 0).map(|n| n.saturating_mul(1000) / d.frecuencia as u64),
        duracion_frames: d.duracion_frames,
        pista_seleccionada: None,
        pistas_totales: 1,
        decodificador: d.decodificador,
    };
    Abierto {
        replaygain, peticion_ganancia: None,
        lector: Lector::Propio(propio), info, pista: 0, base_tiempo: None,
        retardo_codificador: None, relleno_codificador: None, retardo_supuesto: false,
        posiciones: d.posiciones, posicion: 0, esperado: None, marca: None, marcas_dudosas: false, hueco: Hueco::default(), preludio: None, nombre: None, diagnostico_apertura: d.diagnostico, no_finitas: 0, ritmo: Default::default(), empalme: None, oida_ms: None, ganancia_cabecera: 1.0, origen: 0, largo: None, retardo_exacto: None, primero: None, extension: String::new(), al_final: false, tramo: None, sin_final: false, saltadas: Default::default(), en_vivo: false,
    }
}

/// ReplayGain de todas las revisiones de metadatos que leyó el contenedor (ID3v2 al inicio,
/// comentarios Vorbis, átomos MP4, APEv2 al final…). No vuelve a leer el archivo.
fn etiquetas_de(formato: &mut Box<dyn FormatReader + 'static>) -> Vec<symphonia::core::meta::Tag> {
    let mut tags = Vec::new();
    let mut m = formato.metadata();
    loop {
        if let Some(r) = m.current() {
            tags.extend(r.media.tags.iter().cloned());
            tags.extend(r.per_track.iter().flat_map(|p| p.metadata.tags.iter().cloned()));
        }
        if m.pop().is_none() {
            break;
        }
    }
    tags
}

/// Comienzo de los mensajes de formatos que Core aún no lee (los cubrirá FFmpeg). La app muestra
/// la línea que empieza así
pub const AUN_NO_COMPATIBLE: &str = "Formato aún no compatible";

/// Paquetes de una pista AAC que se miran al abrir buscando SBR (casi todas las tramas de HE-AAC lo traen)
const PAQUETES_REVISION_AAC: usize = 16;

/// Mira los primeros paquetes de la pista AAC: si traen SBR es HE-AAC (o HE-AACv2, cuyo PS va dentro del SBR) y no
/// se abre como AAC-LC. Si no, vuelve al inicio.
fn revisar_he_aac(formato: &mut Box<dyn FormatReader>, pista: u32, extension: &str) -> Result<(), ErrorMotor> {
    let (mut revisados, mut sbr) = (0, nepantla_codecs::aac::Sbr::new());
    while revisados < PAQUETES_REVISION_AAC {
        // Fin o error: lo atiende la decodificación normal
        let Ok(Some(paquete)) = formato.next_packet() else { break };
        if paquete.track_id == pista {
            revisados += 1;
            sbr.look(&paquete.data);
        }
    }
    if sbr.found() {
        return Err(ErrorMotor::fatal("CODEC_NO_SOPORTADO", format!("{AUN_NO_COMPATIBLE}: HE-AAC (SBR/PS); Core solo lee AAC-LC")));
    }
    // Un Matroska sin índice no vuelve atrás (cae después de lo leído y se perdería el principio), y desde el final
    // tampoco vuelven otros
    let volvio = revisados == PAQUETES_REVISION_AAC && formato.seek(SeekMode::Accurate, SeekTo::Time { time: Time::from_millis_u64(0), track_id: Some(pista) })
        .is_ok_and(|s| s.actual_ts <= s.required_ts);
    if !volvio {
        reabrir(formato, extension)
            .map_err(|e| ErrorMotor::fatal("ARCHIVO_CORRUPTO", format!("No se pudo volver al inicio tras revisar el AAC: {e}")))?;
    }
    Ok(())
}

/// Qué AAC declara la configuración (AudioSpecificConfig): tipo de objeto 5 = HE-AAC (SBR),
/// 29 = HE-AACv2 (PS)
pub(crate) fn nombre_aac(asc: Option<&[u8]>) -> &'static str {
    match asc.and_then(|a| a.first()).map(|b| b >> 3) {
        Some(5) => "HE-AAC (SBR)",
        Some(29) => "HE-AACv2 (PS)",
        _ => "variante de AAC que Core no lee (HE-AAC u otra)",
    }
}

/// ¿Es un Ogg cuya última página entera no lleva la marca de fin? Así queda una descarga a medias. Se
/// miran los últimos 128 KB, donde siempre cabe una página entera (65 KB como mucho). Vuelve al inicio
fn ogg_sin_final(f: &mut dyn MediaSource) -> bool {
    let mirar = |f: &mut dyn MediaSource| -> std::io::Result<bool> {
        let mut firma = [0u8; 4];
        f.seek(SeekFrom::Start(0))?;
        f.read_exact(&mut firma)?;
        if &firma != b"OggS" {
            return Ok(false);
        }
        let largo = f.seek(SeekFrom::End(0))?;
        f.seek(SeekFrom::Start(largo.saturating_sub(128 << 10)))?;
        let mut cola = Vec::new();
        f.take(128 << 10).read_to_end(&mut cola)?;
        // De atrás hacia adelante, la primera que esté entera: 27 bytes, su tabla y lo que suma la tabla
        for i in (0..cola.len().saturating_sub(26)).rev().filter(|i| cola[*i..].starts_with(b"OggS\0")) {
            let tabla = i + 27..i + 27 + cola[i + 26] as usize;
            if let Some(t) = cola.get(tabla.clone()) {
                if tabla.end + t.iter().map(|x| *x as usize).sum::<usize>() <= cola.len() {
                    return Ok(cola[i + 5] & 4 == 0);
                }
            }
        }
        Ok(false)
    };
    let r = mirar(f).unwrap_or(false);
    let _ = f.seek(SeekFrom::Start(0));
    r
}

/// El primer paquete de un AAC-LC nunca es audio completo: le falta el solape del anterior. Es lo que quita
/// cualquier decodificador si nadie dice cuánto (ffmpeg pone justo 1024; Apple, 2112)
const RETARDO_AAC_MINIMO: u32 = 1024;

/// Más que esto no es el retardo de un codificador AAC (1024 a 2624), sino un recorte hecho a mano
const RETARDO_AAC_MAX: u32 = 8192;

/// «Pre-skip» de la cabecera de Opus: lo que hay que quitar del principio, a 48 kHz
pub(crate) fn retardo_de_opus(cabecera: &[u8]) -> Option<u64> {
    let b = cabecera.get(10..12).filter(|_| cabecera.starts_with(b"OpusHead"))?;
    Some(u16::from_le_bytes([b[0], b[1]]) as u64)
}

/// Los parámetros para el decodificador de Opus con el «pre-skip» en 0. El adaptador lo quita del primer
/// paquete que decodifica, aunque sea tras una búsqueda: lo quita el motor, que sabe dónde está
fn sin_retardo_opus(p: &symphonia::core::codecs::audio::AudioCodecParameters) -> symphonia::core::codecs::audio::AudioCodecParameters {
    let mut p = p.clone();
    if let Some(c) = p.extra_data.as_mut().filter(|c| c.len() >= 12 && c.starts_with(b"OpusHead")) {
        c[10..12].fill(0);
    }
    p
}

/// Retardo y relleno que escribe iTunes: « 00000000 00000840 000001CA 00000000003F31F6 …» (en hexadecimal)
fn itunsmpb(etiquetas: &[symphonia::core::meta::Tag]) -> Option<(u32, u32)> {
    let etiqueta = etiquetas.iter().find(|t| t.raw.key.to_ascii_lowercase().ends_with("itunsmpb"))?;
    let symphonia::core::meta::RawValue::String(texto) = &etiqueta.raw.value else { return None };
    let mut campos = texto.split_whitespace().skip(1).map(|c| u32::from_str_radix(c, 16).ok());
    Some((campos.next()??, campos.next()??))
}

/// «Output gain» de la cabecera de Opus (OpusHead): entero Q7.8 en dB. Las etiquetas R128_* se calculan
/// contando con ella
fn ganancia_opus(cabecera: &[u8]) -> f64 {
    match cabecera {
        [b'O', b'p', b'u', b's', b'H', b'e', b'a', b'd', _, _, _, _, _, _, _, _, a, b, ..] => {
            // Con el mismo tope que ReplayGain: una cabecera absurda no debe volar los oídos
            let db = i16::from_le_bytes([*a, *b]) as f64 / 256.0;
            10f64.powf(db.min(crate::replaygain::GANANCIA_MAX_DB) / 20.0)
        }
        _ => 1.0,
    }
}

/// El contenedor que reconoció Symphonia, cuando la app no pudo dar la extensión del archivo
fn nombre_contenedor(corto: &str) -> String {
    match corto {
        "matroska" => "MATROSKA".into(), // no dice si es MKA o WebM
        "isomp4" => "MP4".into(),
        "wave" => "WAV".into(),
        otro => otro.to_uppercase(),
    }
}

/// Nombre legible de un códec conocido que Symphonia no puede decodificar
pub fn nombre_codec_sin_decodificador(id: symphonia::core::codecs::audio::AudioCodecId) -> String {
    use symphonia::core::codecs::audio::well_known::*;
    match id {
        CODEC_ID_OPUS => "Opus".into(),
        CODEC_ID_TRUEHD => "Dolby TrueHD".into(),
        CODEC_ID_WMA => "WMA".into(),
        CODEC_ID_AAC => "AAC (variante)".into(),
        otro => format!("el códec {otro:?}"),
    }
}

/// Versión de Symphonia con la que se compiló el motor, y el commit si no es la publicada (una prueba la compara con Cargo.lock)
pub const VERSION_SYMPHONIA: &str = "0.6.1 (a0fded4)";

/// Los códecs PCM declaran su formato en el nombre (pcm_s16le, pcm_f32be…)
pub fn formato_por_nombre_pcm(nombre: &str) -> Option<symphonia::core::audio::sample::SampleFormat> {
    use symphonia::core::audio::sample::SampleFormat as F;
    let resto = nombre.strip_prefix("pcm_")?;
    let tipo = resto.chars().next()?;
    let bits: String = resto[1..].chars().take_while(|c| c.is_ascii_digit()).collect();
    Some(match (tipo, bits.as_str()) {
        ('s', "8") => F::S8, ('s', "16") => F::S16, ('s', "24") => F::S24, ('s', "32") => F::S32,
        ('u', "8") => F::U8, ('u', "16") => F::U16, ('u', "24") => F::U24, ('u', "32") => F::U32,
        ('f', "32") => F::F32, ('f', "64") => F::F64,
        _ => return None,
    })
}

pub fn bits_por_nombre_pcm(nombre: &str) -> Option<u32> {
    let resto = nombre.strip_prefix("pcm_")?;
    resto[1..].chars().take_while(|c| c.is_ascii_digit()).collect::<String>().parse().ok()
}

/// Códecs con pérdida: entregan float de 32 bits y los bits que declare el contenedor no valen. DTS-HD no pierde, pero también
/// entrega float, y al buscar necesita lo anterior, por su núcleo
pub fn codec_con_perdida(codec: &str) -> bool {
    matches!(codec, "mp1" | "mp2" | "mp3" | "aac" | "vorbis" | "opus" | "ac3" | "eac3" | "dts" | "dts-hd" | "Musepack" | "Speex" | "AMR" | "AMR-WB")
}

/// Entero con signo donde caben `bits` (FLAC y ALAC)
fn formato_por_bits(bits: u32) -> symphonia::core::audio::sample::SampleFormat {
    use symphonia::core::audio::sample::SampleFormat as F;
    match bits {
        0..=8 => F::S8,
        9..=16 => F::S16,
        17..=24 => F::S24,
        _ => F::S32,
    }
}

/// Bits de un ALAC: el byte bitDepth de su configuración (ALACSpecificConfig: frameLength de 4
/// bytes, compatibleVersion y bitDepth), que puede venir detrás de los átomos «frma» y «alac»
fn bits_alac(extra: Option<&[u8]>) -> Option<u32> {
    let mut b = extra?;
    for atomo in [b"frma", b"alac"] {
        if b.get(4..8) == Some(&atomo[..]) {
            b = b.get(12..)?;
        }
    }
    b.get(5).map(|x| *x as u32).filter(|x| (1..=32).contains(x))
}

/// Formato de las muestras que entregó el decodificador (según el tipo de búfer)
fn formato_de_bufer(b: &symphonia::core::audio::GenericAudioBufferRef<'_>) -> &'static str {
    use symphonia::core::audio::GenericAudioBufferRef as B;
    match b {
        B::U8(_) => "SIN_SIGNO_8", B::U16(_) => "SIN_SIGNO_16", B::U24(_) => "SIN_SIGNO_24", B::U32(_) => "SIN_SIGNO_32",
        B::S8(_) => "ENTERO_8", B::S16(_) => "ENTERO_16", B::S24(_) => "ENTERO_24", B::S32(_) => "ENTERO_32",
        B::F32(_) => "FLOTANTE_32", B::F64(_) => "FLOTANTE_64",
        #[allow(unreachable_patterns)]
        _ => "OTRO",
    }
}

/// Formato de muestra del archivo y cómo llega a f64 (precisión de procesamiento del motor)
pub fn describir_formato(f: Option<symphonia::core::audio::sample::SampleFormat>, bits: Option<u32>) -> (Option<String>, Option<String>) {
    use symphonia::core::audio::sample::SampleFormat as F;
    let Some(f) = f else {
        return (None, Some(match bits {
            Some(b) => format!("Decodificado a Float64 (el archivo declara {b} bits)"),
            None => "Decodificado a Float64 (el códec no declara profundidad)".into(),
        }));
    };
    let (nombre, conversion) = match f {
        F::S16 => ("ENTERO_16", "Entero 16 → Float64 (÷32768: exacta)"),
        F::S24 => ("ENTERO_24", "Entero 24 → Float64 (÷8388608: exacta)"),
        F::S32 => ("ENTERO_32", "Entero 32 → Float64 (exacta: 53 bits de mantisa)"),
        F::S8 => ("ENTERO_8", "Entero 8 → Float64 (exacta)"),
        F::U8 => ("SIN_SIGNO_8", "Sin signo 8 → Float64 (exacta)"),
        F::U16 => ("SIN_SIGNO_16", "Sin signo 16 → Float64 (exacta)"),
        F::U24 => ("SIN_SIGNO_24", "Sin signo 24 → Float64 (exacta)"),
        F::U32 => ("SIN_SIGNO_32", "Sin signo 32 → Float64 (exacta)"),
        F::F32 => ("FLOTANTE_32", "Float32 → Float64 (exacta)"),
        F::F64 => ("FLOTANTE_64", "Float64 → Float64 (copia directa)"),
        #[allow(unreachable_patterns)]
        _ => ("OTRO", "Convertido a Float64"),
    };
    (Some(nombre.into()), Some(conversion.into()))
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

/// Decodifica hasta el final. `entregar` recibe cada bloque f64 (o el aviso de una
/// búsqueda) y devuelve false para detener. `buscar`: ms a buscar (SIN_BUSQUEDA = nada).
/// Frames por trozo que recibe la sesión (margen, SoXR, limitador y búfer nunca ven más)
pub const FRAMES_POR_TROZO: usize = 4096;
/// Adelanto mínimo de la decodificación (segundos de audio del archivo)
const ADELANTO_MINIMO_S: f64 = 2.0;
/// El adelanto cubre este múltiplo del paquete más lento medido
const ADELANTO_FACTOR: f64 = 2.5;
const ADELANTO_MAXIMO_S: f64 = 30.0;
/// Revisión del motor: el adelanto también tiene tope en memoria (30 s de f64 a alta
/// frecuencia son cientos de MB); siempre cabe al menos un paquete
const ADELANTO_MAXIMO_BYTES: f64 = 48.0 * 1024.0 * 1024.0;
/// Con el adelanto lleno, el hilo del decodificador espera un aviso (consumo, buscar,
/// detener); el plazo es solo de respaldo (antes: 20 ms, ~50 despertares por segundo)
const ESPERA_ADELANTO_LLENO: std::time::Duration = std::time::Duration::from_millis(250);

enum Mensaje {
    Audio { muestras: Vec<f64>, canales: usize },
    Busqueda { ms: u64, frame: u64 },
    Aviso(&'static str, Nivel, String),
}

#[derive(Default)]
struct EstadoCola {
    mensajes: std::collections::VecDeque<Mensaje>,
    frames: u64,
    fin: Option<FinDecodificacion>,
    /// Segundos de audio que se mantienen decodificados por adelantado (se adapta)
    objetivo_s: f64,
    /// Peor tiempo de decodificación de un paquete (s)
    peor_paquete_s: f64,
    /// Bloques ya entregados, para llenarlos otra vez en lugar de pedir memoria nueva en cada paquete
    libres: Vec<Vec<f64>>,
}

/// Cuántos bloques se guardan para usarlos otra vez, y de cuántas muestras como mucho (los enormes, de APE, se sueltan)
const LIBRES_MAX: usize = 4;
const LIBRE_MUESTRAS_MAX: usize = 64 * 1024;

/// Decodifica algo más de la pista, en este hilo, siguiendo donde iba (0.23.0: cada canción de un
/// crossfade avanza por su cuenta). `entregar` recibe cada bloque; para al juntar `frames_min`.
/// `buscar`: antes se va a ese ms, y lo primero que se entrega es la marca de la búsqueda.
/// None = hay más; Some = así terminó. Lo del preludio lo toma antes quien llama.
pub fn avanzar(abierto: &mut Abierto, frames_min: u64, buscar: Option<u64>, metricas: &Metricas, parar: &AtomicBool,
    mut entregar: impl FnMut(Entrega<'_>), aviso: impl FnMut(&'static str, Nivel, String)) -> Option<FinDecodificacion> {
    let sin_busqueda = AtomicU64::new(buscar.unwrap_or(SIN_BUSQUEDA));
    let mut frames = 0u64;
    let mut suficiente = false;
    let fin = decodificar_en_linea(abierto, metricas, parar, &sin_busqueda, |e| {
        if let Entrega::Audio(m, c) = e {
            frames += (m.len() / c.max(1)) as u64;
        }
        entregar(e);
        suficiente = frames >= frames_min;
        !suficiente
    }, aviso);
    if suficiente && fin == FinDecodificacion::Detenido { None } else { Some(fin) }
}

/// Lo que decía un pánico atrapado
pub(crate) fn texto_de_panico(p: &(dyn std::any::Any + Send)) -> String {
    p.downcast_ref::<String>().cloned()
        .or_else(|| p.downcast_ref::<&str>().map(|s| s.to_string()))
        .unwrap_or_else(|| "pánico sin mensaje".into())
}

/// Decodifica hasta el final con un hilo propio de adelanto (bloque 6, punto 1):
/// - el decodificador trabaja en su hilo y mantiene decodificado por adelantado al menos
///   2 s de audio, o 2.5 veces lo que tardó su paquete más lento (APE Extra High/Insane:
///   paquetes de más de 1 000 000 de frames que tardan más de 1 s);
/// - `entregar` (en el hilo que llama) recibe trozos de hasta FRAMES_POR_TROZO frames,
///   aunque el paquete decodificado sea enorme;
/// - una búsqueda descarta lo decodificado de antes (contador de generación).
///
/// `entregar` devuelve false para detener. `buscar`: ms a buscar (SIN_BUSQUEDA = nada).
pub fn decodificar(
    abierto: &mut Abierto,
    metricas: &Metricas,
    parar: &AtomicBool,
    buscar: &AtomicU64,
    entregar: impl FnMut(Entrega<'_>) -> bool,
    aviso: impl FnMut(&'static str, Nivel, String),
) -> FinDecodificacion {
    decodificar_conservando(abierto, metricas, parar, buscar, &AtomicBool::new(false), entregar, aviso)
}

/// Como siempre, pero si `entregar` devuelve false con `conservar` en true, lo que ya estaba
/// decodificado y no se entregó queda en `abierto.preludio`: la pista puede seguir justo ahí
/// (0.23.0: al empezar un crossfade la que sale pasa a su propio hilo)
pub fn decodificar_conservando(
    abierto: &mut Abierto,
    metricas: &Metricas,
    parar: &AtomicBool,
    buscar: &AtomicU64,
    conservar: &AtomicBool,
    mut entregar: impl FnMut(Entrega<'_>) -> bool,
    mut aviso: impl FnMut(&'static str, Nivel, String),
) -> FinDecodificacion {
    let mut resto = Preludio::default();
    let frecuencia = abierto.info.frecuencia.unwrap_or(48_000).max(1) as f64;
    // Primer tramo decodificado al preparar la pista (bloque 7, punto 2): sale primero
    let mut preludio = abierto.preludio.take().unwrap_or_default();
    for (c, n, t) in preludio.avisos.drain(..) {
        aviso(c, n, t);
    }
    // Frames de un bloque entrelazado
    let frames_de = |m: &[f64], c: usize| (m.len() / c.max(1)) as u64;
    let total_preludio: u64 = preludio.bloques.iter().map(|(m, c)| frames_de(m, *c)).sum();
    // Lo decodificado que no se entregó (detener o buscar) se cuenta: no es pérdida
    let tirar = |n: u64| { metricas.frames_adelanto_descartados.fetch_add(n, Relaxed); };
    if let Some(fin) = preludio.fin.take() {
        // La predecodificación ya encontró un error: lo legible suena y se informa
        let mut dados = 0u64;
        for (i, trozo) in preludio.convertido.chunks(FRAMES_POR_TROZO * 2).enumerate() {
            if parar.load(Relaxed) || !entregar(Entrega::Convertido(trozo)) {
                if conservar.load(Relaxed) {
                    let dado = (i * FRAMES_POR_TROZO * 2 + trozo.len()).min(preludio.convertido.len());
                    preludio.convertido.drain(..dado);
                    preludio.fin = Some(fin);
                    abierto.preludio = Some(preludio);
                } else {
                    tirar(total_preludio);
                }
                return FinDecodificacion::Detenido;
            }
        }
        for (i, (m, c)) in preludio.bloques.iter().enumerate() {
            for (k, trozo) in m.chunks(FRAMES_POR_TROZO * (*c).max(1)).enumerate() {
                if parar.load(Relaxed) {
                    tirar(total_preludio - dados);
                    return FinDecodificacion::Detenido;
                }
                // Un trozo entregado ya cuenta como convertido aunque la sesión se detenga
                dados += frames_de(trozo, *c);
                if !entregar(Entrega::Audio(trozo, *c)) {
                    if conservar.load(Relaxed) {
                        let dado = k * FRAMES_POR_TROZO * (*c).max(1) + trozo.len();
                        resto.bloques.push((m[dado..].to_vec(), *c));
                        resto.bloques.extend_from_slice(&preludio.bloques[i + 1..]);
                        resto.fin = Some(fin);
                        abierto.preludio = Some(resto);
                    } else {
                        tirar(total_preludio - dados);
                    }
                    return FinDecodificacion::Detenido;
                }
            }
        }
        return fin;
    }
    let cola = std::sync::Mutex::new(EstadoCola { objetivo_s: ADELANTO_MINIMO_S, ..Default::default() });
    let senal = std::sync::Condvar::new();
    let cortar = AtomicBool::new(false);
    // La búsqueda la toma este hilo (la sesión la ve pendiente mientras tanto) y se la
    // pasa al decodificador por aquí
    let buscar_interno = AtomicU64::new(SIN_BUSQUEDA);
    let espera = std::time::Duration::from_millis(20);
    let en_hilo = &mut *abierto;
    let conservado = &mut resto;
    let resultado = std::thread::scope(|ambito| {
        let (cola, senal, cortar, buscar_interno) = (&cola, &senal, &cortar, &buscar_interno);
        let hilo = std::thread::Builder::new().name("nepantla-decodificador".into()).spawn_scoped(ambito, move || {
            let mut desde = Instant::now();
            // Un pánico del decodificador no debe dejar a la sesión esperando: se vuelve error
            let fin = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| decodificar_en_linea(en_hilo, metricas, parar, buscar_interno, |e| {
                let mut g = cola.lock().unwrap_or_else(|p| p.into_inner());
                match e {
                    Entrega::Audio(m, c) => {
                        // Lo que tardó este paquete (desde la entrega anterior): adapta el adelanto
                        let s = desde.elapsed().as_secs_f64();
                        if s > g.peor_paquete_s {
                            g.peor_paquete_s = s;
                            // En segundos de audio, con tope en memoria (f64 por muestra)
                            let tope_s = ADELANTO_MAXIMO_BYTES / (frecuencia * c.max(1) as f64 * 8.0);
                            g.objetivo_s = (s * ADELANTO_FACTOR).clamp(ADELANTO_MINIMO_S, ADELANTO_MAXIMO_S).min(tope_s.max(0.5));
                        }
                        g.frames += (m.len() / c.max(1)) as u64;
                        let mut muestras = g.libres.pop().unwrap_or_default();
                        muestras.extend_from_slice(m);
                        g.mensajes.push_back(Mensaje::Audio { muestras, canales: c });
                        senal.notify_all();
                        // Con suficiente adelanto se espera (sin dejar de atender detener y buscar)
                        // (la sesión avisa al consumir, buscar o detener: el plazo es solo de respaldo)
                        while g.frames as f64 >= g.objetivo_s * frecuencia
                            && !cortar.load(Relaxed) && !parar.load(Relaxed) && buscar_interno.load(Relaxed) == SIN_BUSQUEDA
                        {
                            g = senal.wait_timeout(g, ESPERA_ADELANTO_LLENO).map(|r| r.0).unwrap_or_else(|p| p.into_inner().0);
                        }
                        desde = Instant::now();
                        !cortar.load(Relaxed)
                    }
                    Entrega::Busqueda { ms, frame } => {
                        // Lo decodificado antes de la búsqueda ya no debe sonar
                        g.mensajes.retain(|x| !matches!(x, Mensaje::Audio { .. }));
                        tirar(g.frames);
                        g.frames = 0;
                        g.mensajes.push_back(Mensaje::Busqueda { ms, frame });
                        senal.notify_all();
                        desde = Instant::now();
                        !cortar.load(Relaxed)
                    }
                    // El decodificador en línea nunca entrega audio ya convertido
                    Entrega::Convertido(_) => !cortar.load(Relaxed),
                }
            }, |codigo, nivel, texto| {
                let mut g = cola.lock().unwrap_or_else(|p| p.into_inner());
                g.mensajes.push_back(Mensaje::Aviso(codigo, nivel, texto));
                senal.notify_all();
            }))).unwrap_or_else(|p| FinDecodificacion::ErrorFatal(format!("Error interno del decodificador: {}", texto_de_panico(&*p))));
            let mut g = cola.lock().unwrap_or_else(|p| p.into_inner());
            g.fin = Some(fin);
            senal.notify_all();
        });
        if let Err(e) = hilo {
            return FinDecodificacion::ErrorFatal(format!("No se pudo crear el hilo de decodificación: {e}"));
        }
        let detener = || {
            cortar.store(true, Relaxed);
            senal.notify_all();
            FinDecodificacion::Detenido
        };
        let mut dados_preludio = 0u64;
        // Mientras el decodificador sigue en su hilo, sale lo que ya estaba decodificado
        // (una búsqueda o detener lo interrumpen: lo atiende el ciclo de abajo)
        for (i, trozo) in preludio.convertido.chunks(FRAMES_POR_TROZO * 2).enumerate() {
            if buscar.load(Relaxed) != SIN_BUSQUEDA || parar.load(Relaxed) {
                break;
            }
            if !entregar(Entrega::Convertido(trozo)) {
                if conservar.load(Relaxed) {
                    conservado.convertido = preludio.convertido[i * FRAMES_POR_TROZO * 2 + trozo.len()..].to_vec();
                    conservado.bloques = std::mem::take(&mut preludio.bloques);
                } else {
                    tirar(total_preludio);
                }
                return detener();
            }
        }
        'preludio: for (i, (m, c)) in preludio.bloques.iter().enumerate() {
            for (k, trozo) in m.chunks(FRAMES_POR_TROZO * (*c).max(1)).enumerate() {
                if buscar.load(Relaxed) != SIN_BUSQUEDA || parar.load(Relaxed) {
                    tirar(total_preludio - dados_preludio);
                    break 'preludio;
                }
                dados_preludio += frames_de(trozo, *c);
                if !entregar(Entrega::Audio(trozo, *c)) {
                    if conservar.load(Relaxed) {
                        let dado = k * FRAMES_POR_TROZO * (*c).max(1) + trozo.len();
                        conservado.bloques.push((m[dado..].to_vec(), *c));
                        conservado.bloques.extend_from_slice(&preludio.bloques[i + 1..]);
                    } else {
                        tirar(total_preludio - dados_preludio);
                    }
                    return detener();
                }
            }
        }
        drop(preludio);
        // El último bloque entregado: vuelve a `libres` al tomar el siguiente mensaje, con el mismo candado
        let mut usado: Option<Vec<f64>> = None;
        // true mientras se espera la marca de una búsqueda pedida (lo anterior se tira)
        let mut esperando_busqueda = false;
        loop {
            // ¿La sesión pidió buscar? Se toma y se pasa al decodificador. Si el decodificador
            // ya terminó el archivo, la búsqueda queda pendiente para la sesión (que reabre la pista)
            if buscar.load(Relaxed) != SIN_BUSQUEDA {
                let mut g = cola.lock().unwrap_or_else(|p| p.into_inner());
                if g.fin.is_some() {
                    return g.fin.take().unwrap_or(FinDecodificacion::FinNormal);
                }
                let pedido = buscar.swap(SIN_BUSQUEDA, Relaxed);
                buscar_interno.store(pedido, Relaxed);
                g.mensajes.retain(|x| !matches!(x, Mensaje::Audio { .. }));
                tirar(g.frames);
                g.frames = 0;
                esperando_busqueda = true;
                senal.notify_all();
            }
            let mensaje = {
                let mut g = cola.lock().unwrap_or_else(|p| p.into_inner());
                if let Some(mut v) = usado.take().filter(|v| v.capacity() <= LIBRE_MUESTRAS_MAX && g.libres.len() < LIBRES_MAX) {
                    v.clear();
                    g.libres.push(v);
                }
                loop {
                    if let Some(m) = g.mensajes.pop_front() {
                        if let Mensaje::Audio { muestras, canales, .. } = &m {
                            g.frames = g.frames.saturating_sub((muestras.len() / canales.max(&1)) as u64);
                        }
                        senal.notify_all();
                        break Some(m);
                    }
                    if g.fin.is_some() || buscar.load(Relaxed) != SIN_BUSQUEDA || parar.load(Relaxed) {
                        break None;
                    }
                    g = senal.wait_timeout(g, espera).map(|r| r.0).unwrap_or_else(|p| p.into_inner().0);
                }
            };
            match mensaje {
                None => {
                    if parar.load(Relaxed) {
                        // Detenida (o atorada): no se espera a que el decodificador entregue más
                        return detener();
                    }
                    if buscar.load(Relaxed) != SIN_BUSQUEDA {
                        continue;
                    }
                    // El decodificador terminó el archivo sin atender la búsqueda que se le pasó:
                    // vuelve a quedar pendiente para la sesión (que reabre la pista desde ahí)
                    let pendiente = buscar_interno.swap(SIN_BUSQUEDA, Relaxed);
                    if esperando_busqueda && pendiente != SIN_BUSQUEDA {
                        let _ = buscar.compare_exchange(SIN_BUSQUEDA, pendiente, Relaxed, Relaxed);
                    }
                    let mut g = cola.lock().unwrap_or_else(|p| p.into_inner());
                    return g.fin.take().unwrap_or(FinDecodificacion::FinNormal);
                }
                Some(Mensaje::Aviso(c, n, t)) => aviso(c, n, t),
                Some(Mensaje::Busqueda { ms, frame }) => {
                    // Si llegó otra búsqueda mientras tanto, se sigue esperando la suya
                    if buscar_interno.load(Relaxed) == SIN_BUSQUEDA {
                        esperando_busqueda = false;
                    }
                    if !entregar(Entrega::Busqueda { ms, frame }) {
                        return detener();
                    }
                }
                Some(Mensaje::Audio { muestras, canales, .. }) => {
                    let total = frames_de(&muestras, canales);
                    if esperando_busqueda {
                        tirar(total);
                        continue; // audio de antes de la búsqueda
                    }
                    let mut dados = 0u64;
                    for trozo in muestras.chunks(FRAMES_POR_TROZO * canales.max(1)) {
                        // Llegó una búsqueda mientras se entregaba este paquete: el resto ya no va
                        if buscar.load(Relaxed) != SIN_BUSQUEDA {
                            tirar(total - dados);
                            break;
                        }
                        dados += frames_de(trozo, canales);
                        if !entregar(Entrega::Audio(trozo, canales)) {
                            if conservar.load(Relaxed) {
                                conservado.bloques.push((muestras[dados as usize * canales.max(1)..].to_vec(), canales));
                            } else {
                                tirar(total - dados);
                            }
                            return detener();
                        }
                    }
                    usado = Some(muestras);
                }
            }
        }
    });
    // Lo que quedó decodificado por adelantado en la cola (al detener, o una pista terminada
    // con una búsqueda pendiente): el hilo ya terminó, así que no llega nada más
    let mut g = cola.lock().unwrap_or_else(|p| p.into_inner());
    if conservar.load(Relaxed) && resultado == FinDecodificacion::Detenido {
        for m in g.mensajes.drain(..) {
            match m {
                Mensaje::Audio { muestras, canales } => resto.bloques.push((muestras, canales)),
                Mensaje::Aviso(c, n, t) => resto.avisos.push((c, n, t)),
                Mensaje::Busqueda { .. } => {}
            }
        }
        resto.bloques.retain(|(m, _)| !m.is_empty());
        // El final normal lo vuelve a ver al seguir; un error se guarda
        resto.fin = g.fin.take().filter(|f| matches!(f, FinDecodificacion::ErrorFatal(_) | FinDecodificacion::ErrorLectura(_)));
        abierto.preludio = Some(resto);
        return resultado;
    }
    tirar(g.frames);
    drop(g);
    resultado
}

/// Una marca de tiempo de la pista (en su base de tiempo) en frames a `frecuencia` Hz,
/// redondeada. Con base 1/frecuencia (FLAC, WAV…) da la misma marca; sin base de tiempo o sin
/// frecuencia, la marca se toma como frames.
pub(crate) fn ts_a_frames(ts: u64, base: Option<TimeBase>, frecuencia: u64) -> u64 {
    match base {
        Some(tb) if frecuencia > 0 => {
            let (n, d) = (tb.numer.get() as u128, tb.denom.get() as u128);
            ((ts as u128 * n * frecuencia as u128 + d / 2) / d).min(u64::MAX as u128) as u64
        }
        _ => ts,
    }
}

/// `ts_a_frames` con signo: las marcas empiezan antes de 0 si el códec tiene retardo (Opus)
pub(crate) fn ts_a_frames_con_signo(ts: i64, base: Option<TimeBase>, frecuencia: u64) -> i64 {
    let f = ts_a_frames(ts.unsigned_abs(), base, frecuencia).min(i64::MAX as u64) as i64;
    if ts < 0 { -f } else { f }
}

/// ¿Las marcas cuentan frames exactos? Las de Matroska no: van en ms, o en una escala de casi un
/// frame (mkvmerge), y se redondean
fn marcas_exactas(base: Option<TimeBase>, frecuencia: u64) -> bool {
    base.is_none_or(|tb| tb.numer.get() == 1 && tb.denom.get() as u64 == frecuencia)
}

/// Cuánto puede adelantarse la marca de un paquete sin que sea un hueco: lo que redondean dos marcas,
/// si no cuentan frames exactos. Un códec con pérdida puede declarar duraciones un poco distintas de
/// las que entrega: 50 ms.
fn tolerancia_hueco(base: Option<TimeBase>, frecuencia: u64, con_perdida: bool) -> i64 {
    let por_marca = ts_a_frames(1, base, frecuencia).max(1) as i64;
    let redondeo = if marcas_exactas(base, frecuencia) { 0 } else { 2 * por_marca + 2 };
    if con_perdida { redondeo.max(frecuencia as i64 / 20) } else { redondeo }
}

/// Lo más largo que se rellena con silencio si el archivo no dice cuánto dura (segundos): una marca
/// disparatada no debe volverse horas de silencio
const HUECO_MAXIMO_S: u64 = 10;

/// Quita del inicio de un bloque lo que falta recortar tras una búsqueda; devuelve cuántos frames
fn recortar_inicio(recortar: &mut u64, frames: u64, tras_buscar: bool, metricas: &Metricas) -> u64 {
    let quitar = (*recortar).min(frames);
    *recortar -= quitar;
    if tras_buscar {
        metricas.frames_recortados_busqueda.fetch_add(quitar, Relaxed);
    }
    quitar
}

/// Contenedores en los que Symphonia no sabe volver atrás cuando su lector ya llegó al final: o la búsqueda
/// falla, o no llega más audio. Pasa en los últimos segundos de una canción, con todo ya decodificado
pub(crate) const NO_VUELVEN_DEL_FINAL: [&str; 3] = ["isomp4", "caf", "matroska"];

/// Vuelve a abrir el contenedor sobre el mismo archivo, desde el principio. El decodificador sigue siendo
/// el mismo
pub(crate) fn reabrir(formato: &mut Box<dyn FormatReader + 'static>, extension: &str) -> Result<(), String> {
    let mut flujo = std::mem::replace(formato, Box::new(SinLector::default())).into_inner();
    flujo.seek(SeekFrom::Start(0)).map_err(|e| e.to_string())?;
    *formato = crate::contenedores::abrir(flujo, extension).map_err(|e| e.to_string())?;
    Ok(())
}

/// Ocupa el lugar del lector mientras se reabre (y si no se pudo): no tiene nada
#[derive(Default)]
struct SinLector {
    info: symphonia::core::formats::MediaInfo,
    metadatos: symphonia::core::meta::MetadataLog,
}

impl FormatReader for SinLector {
    fn format_info(&self) -> &symphonia::core::formats::FormatInfo {
        static NINGUNO: symphonia::core::formats::FormatInfo = symphonia::core::formats::FormatInfo {
            format: symphonia::core::formats::FORMAT_ID_NULL, short_name: "", long_name: "",
        };
        &NINGUNO
    }
    fn media_info(&self) -> &symphonia::core::formats::MediaInfo {
        &self.info
    }
    fn metadata(&mut self) -> symphonia::core::meta::Metadata<'_> {
        self.metadatos.metadata()
    }
    fn seek(&mut self, _modo: SeekMode, _a: SeekTo) -> Result<symphonia::core::formats::SeekedTo, ErrorSym> {
        Err(ErrorSym::SeekError(SeekErrorKind::Unseekable))
    }
    fn tracks(&self) -> &[symphonia::core::formats::Track] {
        &[]
    }
    fn next_packet(&mut self) -> Result<Option<symphonia::core::packet::Packet>, ErrorSym> {
        Ok(None)
    }
    fn into_inner<'s>(self: Box<Self>) -> MediaSourceStream<'s> where Self: 's {
        MediaSourceStream::new(Box::new(std::io::Cursor::new(Vec::new())), Default::default())
    }
}

/// Los parámetros de la canción que sigue en un Ogg con varias (ver `contenedores`). None: no es eso, o es de otra pista: ahí se acaba
fn parametros_nuevos(formato: &dyn FormatReader, pista: u32) -> Option<symphonia::core::codecs::audio::AudioCodecParameters> {
    let pista = formato.tracks().iter().find(|t| t.id == pista && matches!(formato.format_info().short_name, "ogg" | "mp1" | "mp2" | "mp3"))?;
    pista.codec_params.as_ref()?.audio().cloned()
}

/// A dónde se vuelve si una búsqueda falla: a lo que se oía, o donde va el decodificador si no se sabe
fn donde_se_oia(oida: &Option<Arc<AtomicU64>>, en_decodificador: u64) -> u64 {
    oida.as_ref().map_or(en_decodificador, |o| o.load(Relaxed).min(en_decodificador))
}

/// Un WAV cortado deja buscar donde ya no hay datos: el frame donde acaban, probando a medias entre el
/// principio y `hasta` (unas 20 lecturas cortas)
fn fin_de_los_datos(formato: &mut Box<dyn FormatReader + 'static>, decodificador: &mut Box<dyn AudioDecoder>, pista: u32,
    base: Option<TimeBase>, frecuencia: u64, hasta: u64) -> u64 {
    let (mut hay, mut no_hay) = (0, hasta);
    while hay < no_hay {
        let medio = hay + (no_hay - hay) / 2;
        let destino = SeekTo::Timestamp { ts: symphonia::core::units::Timestamp::new(medio as i64), track_id: pista };
        let paquete = formato.seek(SeekMode::Accurate, destino).ok().and_then(|_| formato.next_packet().ok().flatten());
        // Lo que da al decodificarlo: el último puede venir a medias y declarar más
        decodificador.reset();
        let fin = paquete.and_then(|p| {
            let frames = decodificador.decode(&p).map(|d| d.frames() as u64).ok().filter(|n| *n > 0)?;
            Some(ts_a_frames(p.pts.get().max(0) as u64, base, frecuencia) + frames)
        });
        match fin {
            // El último paquete con datos llega hasta aquí
            Some(fin) if fin <= medio => return fin.max(hay),
            Some(fin) => hay = fin,
            None => no_hay = medio,
        }
    }
    hay.min(hasta)
}

/// Con pérdida, cada paquete se completa con los anteriores (el solape de AAC y MP3, el depósito de bits de
/// MP3, la predicción de Opus): recién buscado, los primeros 20 a 80 ms salían mal. Se decodifica desde
/// 200 ms antes y se tiran. Vorbis no lo necesita (Symphonia ya empieza un paquete antes), y más allá del
/// final no hay nada que preparar. (200 ms son frames exactos a cualquier frecuencia)
fn previo_al_buscar(info: &InfoOrigen, objetivo: u64) -> u64 {
    let codec = info.codec.as_deref().unwrap_or("");
    if codec_con_perdida(codec) && codec != "vorbis" && info.duracion_ms.is_none_or(|d| objetivo < d) { 200 } else { 0 }
}

/// Busca `objetivo` ms en la pista y devuelve la búsqueda, el frame pedido y el frame donde
/// quedó el contenedor (los dos en frames, no en la base de tiempo de la pista).
///
/// Matroska en Symphonia cae en el primer paquete que EMPIEZA después del destino cuando los
/// bloques no traen duración (aun en modo preciso): 56 ms tarde con FLAC, 22 ms con PCM. Si el
/// contenedor cae después del frame pedido, se descarta ese paquete (si no, el demultiplexor lo
/// vuelve a dar en la búsqueda siguiente) y se busca un poco antes; lo que sobra se recorta.
///
/// `origen`: la marca donde empieza la canción. Lo pedido y lo que se devuelve se cuentan desde ella.
/// `previo`: cuántos ms antes de lo pedido se empieza a decodificar (ver `previo_al_buscar`); se recortan.
pub(crate) fn buscar_symphonia(formato: &mut Box<dyn FormatReader + 'static>, pista: u32, objetivo: u64, base: Option<TimeBase>, frecuencia: u64, origen: u64, previo: u64)
    -> Result<(symphonia::core::formats::SeekedTo, u64, u64), ErrorSym> {
    let en_frames = |ms: u64| ms.saturating_mul(frecuencia) / 1000;
    let mut antes = previo;
    let mut pedido = None;
    for intento in 0.. {
        let ms = objetivo.saturating_sub(antes);
        // Con origen, por marca (solo lo llevan contenedores que cuentan frames exactos): lo previo puede
        // caer antes de la canción, en el retardo del codificador
        let marca = (en_frames(objetivo).saturating_add(origen)).saturating_sub(en_frames(antes));
        let destino = if origen > 0 {
            SeekTo::Timestamp { ts: symphonia::core::units::Timestamp::new(marca.min(i64::MAX as u64) as i64), track_id: pista }
        } else {
            SeekTo::Time { time: Time::from_millis_u64(ms), track_id: Some(pista) }
        };
        let s = formato.seek(SeekMode::Accurate, destino)?;
        let req = *pedido.get_or_insert_with(|| if origen > 0 { en_frames(objetivo).saturating_add(origen) } else {
            ts_a_frames(s.required_ts.get().max(0) as u64, base, frecuencia).saturating_add(en_frames(objetivo - ms))
        });
        let act = ts_a_frames(s.actual_ts.get().max(0) as u64, base, frecuencia);
        if act <= req || ms == 0 || frecuencia == 0 || intento == 7 {
            return Ok((s, req.saturating_sub(origen), act.saturating_sub(origen)));
        }
        // Cayó `act − req` frames tarde: se pide antes, con 50 ms de margen
        let _ = formato.next_packet();
        antes = antes.saturating_add((act - req) * 1000 / frecuencia + 50);
    }
    unreachable!()
}

/// La duración de una pista que no dice cuántos frames tiene, en ms: la de contar sus tramas (un MP3 sin
/// Xing, ver contenedores.rs) o la que declara el contenedor (MKA y WebM). Sirve para
/// mostrarla y para la barra; nunca para decidir si el archivo está incompleto ni dónde termina
pub(crate) fn duracion_aproximada_ms(pista: &symphonia::core::formats::Track, formato: &dyn FormatReader) -> Option<u64> {
    if pista.num_frames.is_some_and(|n| n > 0) {
        return None;
    }
    let info = formato.media_info();
    pista.duration.map(|d| (d, pista.time_base)).or(info.duration.map(|d| (d, info.time_base)))
        .filter(|(_, base)| base.is_some())
        .map(|(d, base)| ts_a_frames(d.get(), base, 1000)).filter(|ms| *ms > 0)
}

/// La duración que declara el contenedor, en frames: Matroska no la da por pista. Va redondeada. La que
/// Symphonia estima para un MP3 sin Xing no cuenta: aquí se decide si falta audio
fn duracion_del_contenedor(formato: &dyn FormatReader, frecuencia: u64) -> Option<u64> {
    if formato.tracks().iter().any(|t| t.duration.is_some()) {
        return None;
    }
    let info = formato.media_info();
    info.duration.map(|d| ts_a_frames(d.get(), info.time_base, frecuencia)).filter(|n| *n > 0 && info.time_base.is_some())
}

/// Una búsqueda que falló, ¿pedía ir más allá del final? Entonces la pista termina ahí. Si no, el
/// fallo es otro (archivo cortado, lectura) y sigue donde iba. `sin_datos`: el contenedor dijo «fuera
/// de rango» o se acabó el archivo; con la duración conocida solo cuenta en su último 0.5 % (la
/// tolerancia de siempre), porque un archivo cortado dice lo mismo antes de su final declarado.
fn pasa_del_final(objetivo_ms: u64, frecuencia: u64, total: Option<u64>, sin_datos: bool) -> bool {
    match total.filter(|_| frecuencia > 0) {
        Some(n) => {
            let pedido = objetivo_ms.saturating_mul(frecuencia) / 1000;
            pedido >= n || (sin_datos && pedido + n / 200 >= n)
        }
        None => sin_datos,
    }
}

/// NaN e infinito no pueden seguir por la cadena (el RMS, el remuestreo, el limitador y la salida
/// float los propagan): NaN → 0.0, ±infinito → ±1.0. Devuelve cuántas cambió.
fn limpiar_no_finitas(muestras: &mut [f64]) -> u64 {
    // Casi nunca hay: primero se mira el bloque entero sin saltos, que sale mucho más barato
    if muestras.iter().fold(true, |bien, x| bien & x.is_finite()) {
        return 0;
    }
    let mut n = 0;
    for x in muestras.iter_mut().filter(|x| !x.is_finite()) {
        *x = if x.is_nan() { 0.0 } else { x.signum() };
        n += 1;
    }
    n
}

/// Cuenta las no finitas de un bloque y, con las primeras de la pista, deja MUESTRAS_NO_FINITAS
fn contar_no_finitas(n: u64, no_finitas: &mut u64, metricas: &Metricas, aviso: &mut impl FnMut(&'static str, Nivel, String)) {
    if n == 0 {
        return;
    }
    metricas.muestras_no_finitas.fetch_add(n, Relaxed);
    if *no_finitas == 0 {
        aviso(codigo::MUESTRAS_NO_FINITAS, Nivel::Advertencia,
            format!("La pista trae muestras NaN o infinitas ({n} en este bloque): se cambian por 0 (NaN) y ±1 (infinito); el total va en las métricas"));
    }
    *no_finitas += n;
}

/// La decodificación en el hilo que llama: la usan el hilo de adelanto y `convertida`. Si se para, sigue donde iba
pub(crate) fn decodificar_en_linea(
    abierto: &mut Abierto,
    metricas: &Metricas,
    parar: &AtomicBool,
    buscar: &AtomicU64,
    entregar: impl FnMut(Entrega<'_>) -> bool,
    aviso: impl FnMut(&'static str, Nivel, String),
) -> FinDecodificacion {
    if abierto.tramo.is_some() {
        crate::virtuales::decodificar(abierto, metricas, parar, buscar, entregar, aviso)
    } else {
        decodificar_entero(abierto, metricas, parar, buscar, entregar, aviso)
    }
}

/// El archivo entero, sin mirar `tramo`
pub(crate) fn decodificar_entero(
    abierto: &mut Abierto,
    metricas: &Metricas,
    parar: &AtomicBool,
    buscar: &AtomicU64,
    mut entregar: impl FnMut(Entrega<'_>) -> bool,
    mut aviso: impl FnMut(&'static str, Nivel, String),
) -> FinDecodificacion {
    if matches!(abierto.lector, Lector::Propio(_)) {
        return decodificar_propio(abierto, metricas, parar, buscar, entregar, aviso);
    }
    let frecuencia = abierto.info.frecuencia.unwrap_or(0) as u64;
    let con_perdida = abierto.info.codec.as_deref().is_some_and(codec_con_perdida);
    let tolerancia = tolerancia_hueco(abierto.base_tiempo, frecuencia, con_perdida);
    // El último paquete no se pudo decodificar y ya se avisó: el hueco que deja no se cuenta otra vez
    let mut ya_avisado = false;
    let Lector::Symphonia { formato, decodificador } = &mut abierto.lector else { unreachable!() };
    let mut muestras: Vec<f64> = Vec::with_capacity(16 * 1024);
    let mut formato_avisado = false;
    // Posición (en frames del archivo) del siguiente frame que se entregará: abierto.posicion
    // Frames a recortar al inicio tras una búsqueda precisa
    let mut recortar: u64 = 0;
    // El frame pedido, hasta que llega el primer paquete con audio (solo códecs con pérdida)
    // Al empezar la pista también: lo que hay antes de su principio es retardo del codificador
    let al_principio = abierto.posicion == 0 && abierto.marca.is_none() && abierto.esperado.is_none();
    let mut pedido: Option<i64> = (con_perdida && al_principio).then_some(0);
    let mut ventana_frames = 0u64;
    let mut ventana_ns = 0u64;
    // Se buscó y todavía no llega audio: si el archivo se acaba así, la posición es la pedida y no dice
    // hasta dónde hay datos
    let mut sin_audio_tras_buscar = false;

    loop {
        // Al abrir, o al llegar a una que ya no se puede
        if abierto.saltadas.load(Relaxed) > 0 {
            let n = abierto.saltadas.swap(0, Relaxed);
            metricas.paquetes_danados.fetch_add(n, Relaxed);
            metricas.errores_recuperables.fetch_add(n, Relaxed);
            aviso(codigo::PAQUETE_DANADO, Nivel::Advertencia, match n {
                1 => "Una canción de este archivo no se puede leer: se salta".to_string(),
                _ => format!("{n} canciones de este archivo no se pueden leer: se saltan"),
            });
        }
        if parar.load(Relaxed) {
            return FinDecodificacion::Detenido;
        }
        let objetivo = buscar.swap(SIN_BUSQUEDA, Relaxed);
        if objetivo != SIN_BUSQUEDA {
            abierto.hueco = Hueco::default();
            abierto.esperado = None;
            abierto.marcas_dudosas = !marcas_exactas(abierto.base_tiempo, frecuencia);
            abierto.marca = None;
            abierto.primero = None;
            let (pista, base, origen) = (abierto.pista, abierto.base_tiempo, abierto.origen);
            let previo = previo_al_buscar(&abierto.info, objetivo);
            let intento = |formato: &mut Box<dyn FormatReader + 'static>| buscar_symphonia(formato, pista, objetivo, base, frecuencia, origen, previo);
            // Con el lector en el final, MP4 da por buena la búsqueda y no entrega nada: se reabre antes
            let mut reabierto = false;
            if std::mem::take(&mut abierto.al_final) && NO_VUELVEN_DEL_FINAL.contains(&formato.format_info().short_name) {
                reabierto = true;
                if let Err(e) = reabrir(formato, &abierto.extension) {
                    return FinDecodificacion::ErrorLectura(e);
                }
            }
            let mut resultado = intento(formato);
            // Falló, o cayó después de lo pedido (un Matroska sin índice no puede volver atrás): desde el
            // principio del archivo. Si es más allá del final no hay nada que buscar
            let tarde = resultado.as_ref().is_ok_and(|(_, req, act)| *act > *req + frecuencia / 10);
            let antes_del_final = abierto.info.duracion_ms.is_none_or(|ms| objetivo < ms);
            if (tarde || resultado.is_err() && antes_del_final) && !reabierto && NO_VUELVEN_DEL_FINAL.contains(&formato.format_info().short_name) {
                if let Err(e) = reabrir(formato, &abierto.extension) {
                    return FinDecodificacion::ErrorLectura(e);
                }
                resultado = intento(formato);
            }
            match resultado {
                Ok((s, req, act)) => {
                    decodificador.reset();
                    sin_audio_tras_buscar = true;
                    recortar = req.saturating_sub(act);
                    abierto.posicion = req;
                    pedido = con_perdida.then_some(req as i64);
                    // Si lo pedido estaba en unos datos dañados, cae después: ese hueco también va. Más de
                    // 1 s no es eso: un FLAC recortado sin recodificar conserva la numeración del original
                    abierto.esperado = (act <= req + frecuencia && !abierto.marcas_dudosas).then_some(act.min(req) as i64);
                    // El ms del frame pedido (no el del último intento, que pudo ser antes)
                    let ms = match (abierto.base_tiempo, frecuencia) {
                        (_, f) if f > 0 => req * 1000 / f,
                        (Some(tb), _) => tb.calc_time(s.required_ts).map(|t| t.as_millis().max(0) as u64).unwrap_or(objetivo),
                        _ => objetivo,
                    };
                    aviso(codigo::BUSQUEDA, Nivel::Info, format!("Búsqueda a {ms} ms (recorte de {recortar} frames)"));
                    if !entregar(Entrega::Busqueda { ms, frame: abierto.posicion }) {
                        return FinDecodificacion::Detenido;
                    }
                }
                // La sesión espera la marca de la búsqueda para volver a sonar: aunque falle, se manda
                Err(e) => {
                    aviso(codigo::BUSQUEDA_FALLIDA, Nivel::Advertencia, format!("No se pudo buscar {objetivo} ms: {e}"));
                    let total = abierto.info.duracion_frames.or_else(|| duracion_del_contenedor(&**formato, frecuencia));
                    let sin_datos = match &e {
                        ErrorSym::SeekError(SeekErrorKind::OutOfRange) => true,
                        ErrorSym::IoError(io) => io.kind() == ErrorKind::UnexpectedEof,
                        _ => false,
                    };
                    if pasa_del_final(objetivo, frecuencia, total, sin_datos) {
                        abierto.posicion = total.unwrap_or(abierto.posicion);
                        let ms = total.and_then(|n| (n * 1000).checked_div(frecuencia)).unwrap_or(objetivo);
                        return if entregar(Entrega::Busqueda { ms, frame: abierto.posicion }) { FinDecodificacion::FinNormal } else { FinDecodificacion::Detenido };
                    }
                    // Sigue donde iba. La búsqueda fallida pudo mover el archivo: se vuelve a ese punto
                    // (si tampoco se puede, la lectura que sigue dirá qué pasa con el archivo)
                    decodificador.reset();
                    recortar = 0;
                    let en_decodificador = (abierto.posicion * 1000).checked_div(frecuencia).unwrap_or(0);
                    let mut ms = donde_se_oia(&abierto.oida_ms, en_decodificador);
                    pedido = None;
                    if let Ok((_, req, act)) = buscar_symphonia(formato, abierto.pista, ms, abierto.base_tiempo, frecuencia, abierto.origen, previo_al_buscar(&abierto.info, ms)) {
                        recortar = req.saturating_sub(act);
                        abierto.posicion = req;
                        pedido = con_perdida.then_some(req as i64);
                    } else {
                        ms = en_decodificador;
                    }
                    if !entregar(Entrega::Busqueda { ms, frame: abierto.posicion }) {
                        return FinDecodificacion::Detenido;
                    }
                }
            }
            continue;
        }
        // Datos dañados: primero su silencio (por trozos, para atender buscar y detener) y luego el
        // paquete que ya se había decodificado
        if abierto.hueco.canales > 0 {
            let h = &mut abierto.hueco;
            let canales = h.canales;
            let frames = if h.frames > 0 {
                let n = h.frames.min(FRAMES_POR_TROZO as u64);
                h.frames -= n;
                muestras.clear();
                muestras.resize(n as usize * canales, 0.0);
                metricas.frames_decodificados.fetch_add(n, Relaxed);
                n
            } else {
                muestras = std::mem::take(&mut h.paquete);
                h.canales = 0;
                (muestras.len() / canales) as u64
            };
            let quitar = recortar_inicio(&mut recortar, frames, sin_audio_tras_buscar, metricas);
            abierto.posicion += frames - quitar;
            sin_audio_tras_buscar &= quitar == frames;
            if quitar < frames && !entregar(Entrega::Audio(&muestras[quitar as usize * canales..], canales)) {
                return FinDecodificacion::Detenido;
            }
            continue;
        }
        let t_lectura = Instant::now();
        let paquete = match abierto.primero.take().map_or_else(|| formato.next_packet(), |p| Ok(Some(p))) {
            Ok(Some(p)) => p,
            // 0.6: el final normal del archivo es Ok(None)
            Ok(None) => {
                abierto.al_final = true;
                if sin_audio_tras_buscar && abierto.info.duracion_frames.is_some_and(|d| abierto.posicion < d) {
                    abierto.posicion = fin_de_los_datos(formato, decodificador, abierto.pista, abierto.base_tiempo, frecuencia, abierto.posicion);
                }
                let obtenidos = abierto.posicion;
                // La duración del contenedor incluye el retardo y el relleno del codificador
                // (p. ej. el pre-skip de Opus), que se recortan al decodificar
                let recortados = abierto.retardo_codificador.unwrap_or(0) as u64 + abierto.relleno_codificador.unwrap_or(0) as u64;
                // Hasta dónde llegó el último paquete: si es el final, lo que falta se perdió en medio
                let llego = abierto.esperado.unwrap_or(0).max(0) as u64;
                // Un MKA o WebM dañado también termina así: se compara con lo que dice el contenedor
                let total = abierto.info.duracion_frames.map(|d| d.saturating_sub(recortados))
                    .or_else(|| duracion_del_contenedor(&**formato, frecuencia).map(|d| d.saturating_sub(frecuencia / 10)));
                return match total {
                    // Faltan más de 0.5 % de los frames declarados: archivo truncado
                    Some(esperados) if obtenidos.max(llego) + esperados / 200 < esperados => {
                        FinDecodificacion::ArchivoIncompleto { esperados, obtenidos }
                    }
                    // Cortado, pero no se sabe cuánto falta
                    _ if abierto.sin_final => FinDecodificacion::ArchivoIncompleto { esperados: obtenidos, obtenidos },
                    _ => FinDecodificacion::FinNormal,
                };
            }
            // 0.6: un fin de archivo inesperado es un archivo cortado... si falta algo. Un MKA o WebM
            // escrito de corrido (sin índice ni tamaños) también termina así con todo su audio
            Err(ErrorSym::IoError(e)) if e.kind() == ErrorKind::UnexpectedEof => {
                abierto.al_final = true;
                if sin_audio_tras_buscar && abierto.info.duracion_frames.is_some_and(|d| abierto.posicion < d) {
                    abierto.posicion = fin_de_los_datos(formato, decodificador, abierto.pista, abierto.base_tiempo, frecuencia, abierto.posicion);
                }
                let obtenidos = abierto.posicion;
                let recortados = abierto.retardo_codificador.unwrap_or(0) as u64 + abierto.relleno_codificador.unwrap_or(0) as u64;
                let llego = abierto.esperado.unwrap_or(0).max(0) as u64;
                // La de la pista es exacta; la del contenedor va redondeada: 100 ms
                let (total, margen) = match abierto.info.duracion_frames {
                    Some(d) => (Some(d.saturating_sub(recortados)), 0),
                    None => (duracion_del_contenedor(&**formato, frecuencia), frecuencia / 10),
                };
                return match total {
                    Some(esperados) if obtenidos.max(llego) + margen < esperados => FinDecodificacion::ArchivoIncompleto { esperados, obtenidos },
                    _ if abierto.sin_final => FinDecodificacion::ArchivoIncompleto { esperados: obtenidos, obtenidos },
                    _ => FinDecodificacion::FinNormal,
                };
            }
            Err(ErrorSym::IoError(e)) => return FinDecodificacion::ErrorLectura(e.to_string()),
            // En vivo, la que sigue puede tener otra frecuencia, y sus marcas vuelven a empezar
            Err(ErrorSym::ResetRequired) if abierto.en_vivo => return FinDecodificacion::FinNormal,
            // Sigue otra canción del mismo archivo: sus cabeceras son otras, así que el decodificador también
            Err(ErrorSym::ResetRequired) if parametros_nuevos(&**formato, abierto.pista).is_some() => {
                let Some(p) = &parametros_nuevos(&**formato, abierto.pista) else { continue };
                match codecs().make_audio_decoder(&sin_retardo_opus(p), &AudioDecoderOptions::default()) {
                    Ok(d) => *decodificador = d,
                    Err(e) => return FinDecodificacion::ErrorFatal(e.to_string()),
                }
                abierto.ganancia_cabecera = p.extra_data.as_deref().map_or(1.0, ganancia_opus);
                let convertida = p.codec == symphonia::core::codecs::audio::well_known::CODEC_ID_PCM_F64LE;
                // Lo que agregó el codificador al principio de esta va antes de donde acabó la otra: se quita
                pedido = Some(abierto.posicion as i64);
                aviso(codigo::DECODIFICADOR_REINICIADO, Nivel::Info,
                    format!("Sigue otra canción del mismo archivo{}", if convertida { ", convertida al formato de la primera" } else { "" }));
                continue;
            }
            Err(ErrorSym::ResetRequired) => {
                decodificador.reset();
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
        let decodificado = match decodificador.decode(&paquete) {
            Ok(d) => d,
            Err(ErrorSym::DecodeError(m)) => {
                metricas.paquetes_danados.fetch_add(1, Relaxed);
                metricas.errores_recuperables.fetch_add(1, Relaxed);
                aviso(codigo::PAQUETE_DANADO, Nivel::Advertencia, format!("Paquete dañado, se salta: {m}"));
                ya_avisado = true;
                continue;
            }
            Err(ErrorSym::IoError(e)) => {
                metricas.paquetes_danados.fetch_add(1, Relaxed);
                metricas.errores_recuperables.fetch_add(1, Relaxed);
                aviso(codigo::PAQUETE_DANADO, Nivel::Advertencia, format!("Paquete ilegible, se salta: {e}"));
                ya_avisado = true;
                continue;
            }
            Err(ErrorSym::ResetRequired) => {
                decodificador.reset();
                metricas.recuperaciones.fetch_add(1, Relaxed);
                continue;
            }
            Err(e) => {
                metricas.errores_decodificacion.fetch_add(1, Relaxed);
                return FinDecodificacion::ErrorFatal(e.to_string());
            }
        };
        if !formato_avisado {
            formato_avisado = true;
            aviso(codigo::FORMATO_DECODIFICADO, Nivel::Info, formato_de_bufer(&decodificado).to_string());
        }
        let canales = decodificado.spec().channels().count().max(1);
        // Se reusa el vector (solo crece si no alcanza: sin asignar en cada paquete)
        muestras.resize(decodificado.samples_interleaved(), 0.0);
        decodificado.copy_to_slice_interleaved(&mut muestras[..]);
        contar_no_finitas(limpiar_no_finitas(&mut muestras), &mut abierto.no_finitas, metricas, &mut aviso);
        if abierto.ganancia_cabecera != 1.0 {
            muestras.iter_mut().for_each(|x| *x *= abierto.ganancia_cabecera);
        }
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

        // Tras buscar, el primer paquete puede no dar audio (Vorbis): se recorta desde donde empieza el
        // primero que sí, no desde donde cayó la búsqueda
        if let Some(p) = pedido.filter(|_| frames > 0) {
            let audio = paquete.pts.get().saturating_add(paquete.trim_start.get() as i64);
            let audio = match abierto.retardo_exacto {
                // Matroska redondea al ms la marca del primero, que es menos el retardo
                Some(retardo) if audio < 0 => -(retardo as i64),
                _ => ts_a_frames_con_signo(audio, abierto.base_tiempo, frecuencia) - abierto.origen as i64,
            };
            recortar = p.saturating_sub(audio).max(0) as u64;
            pedido = None;
        }

        // ¿Empieza donde terminó el anterior? Un bloque de FLAC dañado no llega hasta aquí (el
        // demultiplexor lo descarta por su CRC): solo se nota en la marca del siguiente
        if frecuencia > 0 && abierto.base_tiempo.is_some() && !abierto.marcas_dudosas {
            let duracion = ts_a_frames(paquete.block_dur().get(), abierto.base_tiempo, frecuencia);
            let ts = match abierto.esperado {
                // Varios paquetes de un bloque de Matroska que no dicen cuánto duran: todos llevan la
                // marca del primero, y cada uno sigue al anterior
                Some(e) if duracion == 0 && abierto.marca == Some(paquete.pts.get()) => e,
                _ => ts_a_frames_con_signo(paquete.pts.get(), abierto.base_tiempo, frecuencia) - abierto.origen as i64,
            };
            abierto.marca = Some(paquete.pts.get());
            let hueco = abierto.esperado.map_or(0, |e| ts.saturating_sub(e));
            // Lo que ocupa: lo que entregó, o lo que declara (Vorbis: el primero tras buscar no entrega)
            let ocupa = if con_perdida && duracion > 0 { duracion } else { frames };
            abierto.esperado = Some(ts.saturating_add(ocupa as i64));
            if hueco > tolerancia {
                let hueco = hueco as u64;
                // Se rellena con silencio, para que lo que sigue suene en su sitio
                let cabe = abierto.info.duracion_frames.map_or(HUECO_MAXIMO_S * frecuencia, |d| d.saturating_sub(abierto.posicion));
                let rellenar = hueco <= cabe + recortar;
                if !ya_avisado {
                    metricas.paquetes_danados.fetch_add(1, Relaxed);
                    metricas.errores_recuperables.fetch_add(1, Relaxed);
                }
                aviso(codigo::PAQUETE_DANADO, Nivel::Advertencia, format!("Datos dañados en {} ms: se perdieron {} ms{}",
                    abierto.posicion * 1000 / frecuencia, hueco.saturating_mul(1000).div_ceil(frecuencia), if rellenar { ", van en silencio" } else { "" }));
                if rellenar {
                    abierto.hueco = Hueco { frames: hueco, paquete: std::mem::take(&mut muestras), canales };
                    ya_avisado = false;
                    continue;
                }
                if con_perdida {
                    abierto.posicion += hueco;
                }
            }
            ya_avisado = false;
        }

        // Tras una búsqueda precisa: quitar los frames anteriores a la posición pedida
        let inicio = recortar_inicio(&mut recortar, frames, sin_audio_tras_buscar, metricas) as usize * canales;
        // El relleno del codificador al final
        let frames = match abierto.largo {
            Some(largo) => frames.min((inicio / canales) as u64 + largo.saturating_sub(abierto.posicion)),
            None => frames,
        };
        muestras.truncate(frames as usize * canales);
        abierto.posicion += frames - (inicio / canales) as u64;
        sin_audio_tras_buscar &= inicio >= muestras.len();
        if inicio < muestras.len() && !entregar(Entrega::Audio(&muestras[inicio..], canales)) {
            return FinDecodificacion::Detenido;
        }
    }
}

/// Lo mismo para los formatos propios (APE, WavPack, DSD): bloques f64, búsqueda por frame
fn decodificar_propio(
    abierto: &mut Abierto,
    metricas: &Metricas,
    parar: &AtomicBool,
    buscar: &AtomicU64,
    mut entregar: impl FnMut(Entrega<'_>) -> bool,
    mut aviso: impl FnMut(&'static str, Nivel, String),
) -> FinDecodificacion {
    let frecuencia = abierto.info.frecuencia.unwrap_or(0) as u64;
    let canales = abierto.info.canales.unwrap_or(2).max(1) as usize;
    let declarados = abierto.info.duracion_frames;
    let formato_muestra = abierto.info.formato_muestra.clone().unwrap_or_else(|| "FLOTANTE_32".into());
    let ritmo = abierto.ritmo.clone();
    let Lector::Propio(fuente) = &mut abierto.lector else { unreachable!() };
    let mut muestras: Vec<f64> = Vec::with_capacity(16 * 1024);
    let mut formato_avisado = false;
    let (mut ventana_frames, mut ventana_ns) = (0u64, 0u64);
    // Lo que falta del silencio de un bloque dañado
    let mut silencio = 0u64;
    loop {
        if parar.load(Relaxed) {
            return FinDecodificacion::Detenido;
        }
        let objetivo = buscar.swap(SIN_BUSQUEDA, Relaxed);
        if objetivo != SIN_BUSQUEDA {
            let frame = if frecuencia > 0 { objetivo.saturating_mul(frecuencia) / 1000 } else { 0 };
            silencio = 0;
            match fuente.buscar(frame) {
                Ok(real) => {
                    abierto.posicion = real;
                    let ms = (real * 1000).checked_div(frecuencia).unwrap_or(objetivo);
                    aviso(codigo::BUSQUEDA, Nivel::Info, format!("Búsqueda a {ms} ms"));
                    if !entregar(Entrega::Busqueda { ms, frame: abierto.posicion }) {
                        return FinDecodificacion::Detenido;
                    }
                }
                // Como con Symphonia: la marca se manda aunque falle
                Err(e) => {
                    aviso(codigo::BUSQUEDA_FALLIDA, Nivel::Advertencia, format!("No se pudo buscar {objetivo} ms: {e}"));
                    if pasa_del_final(objetivo, frecuencia, declarados, false) {
                        abierto.posicion = declarados.unwrap_or(abierto.posicion);
                        let ms = (abierto.posicion * 1000).checked_div(frecuencia).unwrap_or(objetivo);
                        return if entregar(Entrega::Busqueda { ms, frame: abierto.posicion }) { FinDecodificacion::FinNormal } else { FinDecodificacion::Detenido };
                    }
                    let oida = donde_se_oia(&abierto.oida_ms, (abierto.posicion * 1000).checked_div(frecuencia).unwrap_or(0));
                    if let Ok(real) = fuente.buscar((oida * frecuencia / 1000).min(abierto.posicion)) {
                        abierto.posicion = real;
                    }
                    let ms = (abierto.posicion * 1000).checked_div(frecuencia).unwrap_or(0);
                    if !entregar(Entrega::Busqueda { ms, frame: abierto.posicion }) {
                        return FinDecodificacion::Detenido;
                    }
                }
            }
            continue;
        }
        if silencio > 0 {
            // Por trozos, para atender buscar y detener
            let n = silencio.min(FRAMES_POR_TROZO as u64);
            silencio -= n;
            muestras.clear();
            muestras.resize(n as usize * canales, 0.0);
            metricas.frames_decodificados.fetch_add(n, Relaxed);
            abierto.posicion += n;
            if !entregar(Entrega::Audio(&muestras, canales)) {
                return FinDecodificacion::Detenido;
            }
            continue;
        }
        let t = Instant::now();
        let leido = fuente.siguiente(&mut muestras);
        let danos = fuente.danos_nuevos();
        if danos > 0 {
            metricas.paquetes_danados.fetch_add(danos as u64, Relaxed);
            metricas.errores_recuperables.fetch_add(danos as u64, Relaxed);
            aviso(codigo::PAQUETE_DANADO, Nivel::Advertencia, format!("Bloque dañado cerca de {} ms: puede faltar audio o ir en silencio",
                (abierto.posicion * 1000).checked_div(frecuencia).unwrap_or(0)));
        }
        match leido {
            Ok(true) => {}
            Ok(false) => {
                let posicion = abierto.posicion.min(fuente.fin_real().unwrap_or(u64::MAX));
                return match declarados {
                    // La fuente sabe que el archivo se cortó (DSD), o faltan más del 0.5 %
                    Some(esperados) if posicion < esperados && (fuente.truncada() || posicion + esperados / 200 < esperados) => {
                        FinDecodificacion::ArchivoIncompleto { esperados, obtenidos: posicion }
                    }
                    _ => FinDecodificacion::FinNormal,
                };
            }
            Err(e) => {
                if fuente.error_de_lectura() {
                    // Si ya había salido todo, no se perdió nada
                    let completa = declarados.is_some_and(|d| abierto.posicion >= d);
                    return if completa { FinDecodificacion::FinNormal } else { FinDecodificacion::ErrorLectura(e) };
                }
                // Dañado, pero se puede seguir con el que va detrás: su sitio va en silencio
                if let Some(frames) = fuente.saltar_danado() {
                    metricas.paquetes_danados.fetch_add(1, Relaxed);
                    metricas.errores_recuperables.fetch_add(1, Relaxed);
                    aviso(codigo::PAQUETE_DANADO, Nivel::Advertencia, format!("Bloque dañado en {} ms: se perdieron {} ms, van en silencio ({e})",
                        (abierto.posicion * 1000).checked_div(frecuencia).unwrap_or(0), (frames * 1000).checked_div(frecuencia).unwrap_or(0)));
                    silencio = frames;
                    continue;
                }
                // Un bloque ilegible al final se trata como archivo cortado; antes, como error
                let posicion = abierto.posicion.min(fuente.fin_real().unwrap_or(u64::MAX));
                return match declarados {
                    Some(esperados) if posicion > 0 && posicion < esperados => {
                        aviso(codigo::PAQUETE_DANADO, Nivel::Advertencia, format!("Bloque ilegible: {e}"));
                        FinDecodificacion::ArchivoIncompleto { esperados, obtenidos: posicion }
                    }
                    _ => {
                        metricas.errores_decodificacion.fetch_add(1, Relaxed);
                        FinDecodificacion::ErrorFatal(e)
                    }
                };
            }
        }
        let ns = t.elapsed().as_nanos() as u64;
        if !formato_avisado {
            formato_avisado = true;
            aviso(codigo::FORMATO_DECODIFICADO, Nivel::Info, formato_muestra.clone());
        }
        contar_no_finitas(limpiar_no_finitas(&mut muestras), &mut abierto.no_finitas, metricas, &mut aviso);
        let frames = (muestras.len() / canales) as u64;
        metricas.registrar_paquete(ns, frames);
        ritmo.registrar(frames, ns);
        ventana_frames += frames;
        ventana_ns += ns;
        if frecuencia > 0 && ventana_frames >= frecuencia {
            let audio_ns = ventana_frames * 1_000_000_000 / frecuencia;
            if let Some(rtf) = crate::diagnostico::metricas::factor_tiempo_real(audio_ns, ventana_ns) {
                metricas.registrar_ventana_rtf(rtf);
                ritmo.registrar_ventana(rtf);
            }
            ventana_frames = 0;
            ventana_ns = 0;
        }
        abierto.posicion += frames;
        if !muestras.is_empty() && !entregar(Entrega::Audio(&muestras, canales)) {
            return FinDecodificacion::Detenido;
        }
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;
    use std::io::Cursor;

    /// iTunes dice el retardo y el relleno en su etiqueta; una mal escrita se ignora
    #[test]
    fn retardo_y_relleno_de_itunes() {
        use symphonia::core::meta::{RawTag, Tag};
        let de = |clave: &str, texto: &str| itunsmpb(&[Tag::new(RawTag::new(clave, texto))]);
        let bueno = " 00000000 00000840 000001CA 00000000003F31F6 00000000 00000000";
        assert_eq!(de("----:com.apple.iTunes:iTunSMPB", bueno), Some((2112, 458)));
        assert_eq!(de("com.apple.iTunes:iTunNORM", bueno), None);
        assert_eq!(de("iTunSMPB", " 00000000 xyz 000001CA"), None);
        assert_eq!(de("iTunSMPB", ""), None);
    }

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
        let buscar = AtomicU64::new(SIN_BUSQUEDA);
        let mut entregadas = 0u64;
        let fin = decodificar(&mut ab, &metricas, &parar, &buscar, |e| { if let Entrega::Audio(m, _) = e { entregadas += m.len() as u64; } true }, |_, _, _| {});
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
        let buscar = AtomicU64::new(SIN_BUSQUEDA);
        let fin = decodificar(&mut ab, &metricas, &parar, &buscar, |_| true, |_, _, _| {});
        assert_eq!(fin, FinDecodificacion::Detenido);
    }

    #[test]
    fn busqueda_precisa_salta_al_frame_pedido() {
        // 2 s a 44.1 kHz; buscar 1000 ms debe entregar exactamente el segundo restante
        let datos = wav(44_100, 2, 88_200, 88_200);
        let metricas = Arc::new(Metricas::nuevas());
        let n = datos.len() as u64;
        let fuente = LectorContado::nuevo(Cursor::new(datos), Some(n), metricas.clone());
        let mut ab = abrir(Box::new(fuente), "wav").unwrap();
        let parar = AtomicBool::new(false);
        let buscar = AtomicU64::new(1_000);
        let (mut frames, mut busquedas, mut primera) = (0u64, vec![], None);
        let fin = decodificar(&mut ab, &metricas, &parar, &buscar, |e| {
            match e {
                Entrega::Busqueda { ms, .. } => busquedas.push(ms),
                Entrega::Convertido(_) => {}
                Entrega::Audio(m, c) => { if primera.is_none() { primera = Some(m[0]); } frames += (m.len() / c) as u64; }
            }
            true
        }, |_, _, _| {});
        assert_eq!(fin, FinDecodificacion::FinNormal);
        assert_eq!(busquedas, vec![1_000]);
        assert_eq!(frames, 44_100);
        // La primera muestra entregada es la del frame 44100 del archivo
        let esperada = ((((44_100u32 * 2) % 200) as i16 - 100) * 100) as f64 / 32_768.0;
        assert_eq!(primera, Some(esperada));
    }

    #[test]
    fn version_symphonia_coincide_con_cargo_lock() {
        let lock = include_str!("../Cargo.lock");
        let i = lock.find("name = \"symphonia\"\n").expect("symphonia en Cargo.lock");
        let mut lineas = lock[i..].lines().skip(1);
        let (version, commit) = VERSION_SYMPHONIA.strip_suffix(')').unwrap().split_once(" (").unwrap();
        assert_eq!(lineas.next().unwrap(), format!("version = \"{version}\""));
        let origen = lineas.next().unwrap();
        assert!(origen.starts_with(&format!("source = \"git+https://github.com/pdeljanov/Symphonia?rev={commit}")), "{origen}");
    }
}
