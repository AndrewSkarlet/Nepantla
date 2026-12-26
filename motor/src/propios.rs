//! Formatos que Symphonia 0.6.1 no lee (bloque 5a). Cada uno entrega muestras f64
//! entrelazadas por bloques, con búsqueda por frame, igual que el resto del motor:
//!
//! - APE (Monkey's Audio): `ape-decoder` (Rust puro, MIT/Apache-2.0).
//! - WavPack: libwavpack 5.6.0 (BSD), compilada con el motor (terceros/wavpack). Con DSD dentro (0.29.0),
//!   libwavpack devuelve los bits originales y los convierte `dsd`, como un DFF.
//! - DSD (DSF / DFF): conversión a PCM en Core (ver `dsd`).

use std::ffi::{c_char, c_int, c_void, CStr};
use std::io::{Read, Seek, SeekFrom};

use symphonia::core::io::MediaSource;

use crate::contratos::ErrorMotor;

/// Una fuente de audio que no pasa por Symphonia
pub trait FuentePropia: Send {
    /// Agrega a `salida` (vacía) el siguiente bloque f64 entrelazado. Ok(false) al final.
    fn siguiente(&mut self, salida: &mut Vec<f64>) -> Result<bool, String>;
    /// Va al frame pedido; devuelve el frame donde quedó
    fn buscar(&mut self, frame: u64) -> Result<u64, String>;
    /// Hilos que puede usar (DSD: un hilo por mitad de los canales). Los demás lo ignoran.
    fn fijar_hilos(&mut self, _hilos: usize) {}
    /// true si los datos se acabaron antes de lo que declara la cabecera (archivo cortado):
    /// el decodificador lo informa como ARCHIVO_INCOMPLETO aunque falte poco
    fn truncada(&self) -> bool {
        false
    }
    /// Con los datos cortados: el frame donde acaban, si la fuente lo sabe (tras buscar más allá, la
    /// posición no lo dice)
    fn fin_real(&self) -> Option<u64> {
        None
    }
    /// El último error de `siguiente` fue del almacenamiento (se desconectó, no se pudo leer) y no de los datos
    fn error_de_lectura(&self) -> bool {
        false
    }
    /// Tras un error de `siguiente`: los frames del bloque dañado, si la fuente puede seguir con el que va
    /// detrás (APE: cada bloque se decodifica solo). None = no hay más que leer
    fn saltar_danado(&mut self) -> Option<u64> {
        None
    }
    /// Daños que la fuente notó sola desde la última vez que se preguntó, sin dejar de entregar audio
    /// (WavPack: la suma de un bloque no coincide, y libwavpack lo calla o lo rellena)
    fn danos_nuevos(&mut self) -> u32 {
        0
    }
    /// El ReplayGain que va en la cabecera y no en las etiquetas (Musepack). Se pide recién abierta
    fn replaygain(&mut self) -> Option<crate::replaygain::EtiquetasRg> {
        None
    }
    /// DSD: los extremos de la pista, para que un gapless entre dos sea continuo. Se pide recién
    /// abierta (lee el principio y el final del archivo). None = no aplica o no se pudo leer
    fn empalme(&mut self) -> Option<crate::dsd::Empalme> {
        None
    }
    /// DSD, antes de decodificar nada: esta pista sigue a `anterior` sin corte
    fn seguir_a(&mut self, _anterior: &crate::dsd::Empalme) {}
}

/// Lo que se sabe del archivo al abrirlo
pub struct Descripcion {
    pub contenedor: &'static str,
    pub codec: &'static str,
    pub decodificador: String,
    pub frecuencia: u32,
    pub canales: u16,
    pub bits: Option<u32>,
    /// None = con pérdida: el archivo no tiene muestras de un formato
    pub formato_muestra: Option<String>,
    pub conversion: String,
    pub duracion_frames: Option<u64>,
    /// Posiciones de los canales (bits de Position, en orden); vacío = por cantidad
    pub posiciones: Vec<u64>,
    /// Datos de la apertura para el diagnóstico (DSD: tasa, retardo…); None = nada extra
    pub diagnostico: Option<serde_json::Value>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Tipo {
    Ape,
    WavPack,
    Dsf,
    Dff,
    /// AC-3 y E-AC-3 (Nepantla Codecs, como los que siguen)
    Ac3,
    /// DTS y DTS-HD, sueltos o en un WAV
    Dts,
    Musepack,
    Speex,
    /// AMR y AMR-WB
    Amr,
    /// WAV con ADPCM
    Adpcm,
    /// La ISO de un SACD
    Sacd,
    /// Solo en las pruebas: paquetes enormes y lentos (como APE Insane en un teléfono)
    #[cfg(test)]
    Lenta,
}

/// Por la firma del archivo (no por la extensión): «MAC », «wvpk», «MPCK» o «MP+», «#!AMR», «DSD », «FRM8»…«DSD »; en AC-3 y DTS, la cabecera de una trama, y en Speex, la primera página del Ogg
pub fn detectar(fuente: &mut dyn MediaSource) -> Option<Tipo> {
    let mut cabecera = [0u8; 64];
    let inicio = fuente.stream_position().ok()?;
    let leidos = leer_lo_que_haya(fuente, &mut cabecera);
    let _ = fuente.seek(SeekFrom::Start(inicio));
    let c = &cabecera[..leidos];
    // Una etiqueta ID3v2 al inicio (habitual en APE, WavPack y Musepack): se mira lo que sigue
    if c.len() >= 10 && &c[..3] == b"ID3" {
        let tam = ((c[6] as u64 & 0x7f) << 21) | ((c[7] as u64 & 0x7f) << 14) | ((c[8] as u64 & 0x7f) << 7) | (c[9] as u64 & 0x7f);
        let pie = if c[5] & 0x10 != 0 { 10 } else { 0 };
        let mut otra = [0u8; 4];
        let _ = fuente.seek(SeekFrom::Start(inicio + 10 + tam + pie));
        let n = leer_lo_que_haya(fuente, &mut otra);
        let _ = fuente.seek(SeekFrom::Start(inicio));
        return match &otra[..n] {
            b"MAC " => Some(Tipo::Ape),
            b"wvpk" => Some(Tipo::WavPack),
            b"MPCK" | [b'M', b'P', b'+', _] => Some(Tipo::Musepack),
            _ => None,
        };
    }
    #[cfg(test)]
    if c.starts_with(b"NEPANTLA_LENTA") {
        return Some(Tipo::Lenta);
    }
    if crate::sacd::puede_ser(c) && crate::sacd::es_sacd(fuente) {
        let _ = fuente.seek(SeekFrom::Start(inicio));
        return Some(Tipo::Sacd);
    }
    let _ = fuente.seek(SeekFrom::Start(inicio));
    let es_wav = crate::metadatos::es_wav(c);
    if es_wav || !c.is_empty() && c.iter().all(|x| *x == 0) {
        let tipo = if es_wav && crate::codecs::es_adpcm(fuente) { Some(Tipo::Adpcm) } else { crate::codecs::hay_dts(fuente).then_some(Tipo::Dts) };
        let _ = fuente.seek(SeekFrom::Start(inicio));
        return tipo;
    }
    if crate::metadatos::es_mp4(c) {
        let tipo = (fuente.is_seekable() && crate::codecs::es_mp4_con_amr(fuente)).then_some(Tipo::Amr);
        let _ = fuente.seek(SeekFrom::Start(inicio));
        return tipo;
    }
    match c {
        [b'M', b'A', b'C', b' ', ..] => Some(Tipo::Ape),
        [b'w', b'v', b'p', b'k', ..] => Some(Tipo::WavPack),
        [b'M', b'P', b'C', b'K', ..] | [b'M', b'P', b'+', ..] => Some(Tipo::Musepack),
        c if c.starts_with(b"#!AMR") => Some(Tipo::Amr),
        [b'D', b'S', b'D', b' ', ..] => Some(Tipo::Dsf),
        [b'F', b'R', b'M', b'8', _, _, _, _, _, _, _, _, b'D', b'S', b'D', b' ', ..] => Some(Tipo::Dff),
        c if crate::codecs::es_speex(c) => Some(Tipo::Speex),
        c if crate::codecs::es_ac3(c) => Some(Tipo::Ac3),
        c if crate::codecs::es_dts(c) => Some(Tipo::Dts),
        _ => None,
    }
}

/// Como `detectar`, con la extensión para lo que la firma no dice: un `.dts` puede empezar a media trama, y Symphonia encuentra
/// en él tramas de MP3 donde no las hay (se abría, no sonaba y terminaba como si nada). En una ISO cualquiera, igual
pub fn detectar_con(fuente: &mut dyn MediaSource, extension: &str) -> Option<Tipo> {
    detectar(fuente).or_else(|| {
        if extension.eq_ignore_ascii_case("iso") {
            return Some(Tipo::Sacd);
        }
        let es_ext = ["dts", "dtshd", "dtsma"].iter().any(|e| extension.eq_ignore_ascii_case(e));
        let mut firma = [0u8; 4];
        let inicio = fuente.stream_position().ok()?;
        leer_lo_que_haya(fuente, &mut firma);
        let _ = fuente.seek(SeekFrom::Start(inicio));
        (es_ext && &firma != b"RIFF").then_some(Tipo::Dts)
    })
}

fn leer_lo_que_haya(r: &mut dyn MediaSource, b: &mut [u8]) -> usize {
    let mut n = 0;
    while n < b.len() {
        match r.read(&mut b[n..]) {
            Ok(0) | Err(_) => break,
            Ok(k) => n += k,
        }
    }
    n
}

pub fn abrir(tipo: Tipo, fuente: Box<dyn MediaSource>) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
    abrir_con(tipo, fuente, crate::dsd::OpcionesDsd::default())
}

/// Con los ajustes de la conversión DSD (lo que no es DSD no los usa)
pub fn abrir_con(tipo: Tipo, fuente: Box<dyn MediaSource>, dsd: crate::dsd::OpcionesDsd) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
    match tipo {
        Tipo::Ape => Ape::abrir(fuente),
        Tipo::WavPack => WavPack::abrir(fuente, dsd),
        Tipo::Dsf | Tipo::Dff => crate::dsd::abrir_con(tipo, fuente, dsd),
        Tipo::Sacd => crate::sacd::abrir(fuente, dsd),
        Tipo::Ac3 | Tipo::Dts | Tipo::Musepack | Tipo::Speex | Tipo::Amr | Tipo::Adpcm => crate::codecs::abrir(tipo, fuente),
        #[cfg(test)]
        Tipo::Lenta => pruebas::Lenta::abrir(fuente),
    }
}

fn texto_formato(bits: u32, flotante: bool) -> (String, String) {
    if flotante {
        ("FLOTANTE_32".into(), "Flotante 32 → Float64 (exacto)".into())
    } else {
        (format!("ENTERO_{bits}"), format!("Entero {bits} bits → Float64 (exacto)"))
    }
}

// ---------- APE ----------

struct Ape {
    d: ape_decoder::ApeDecoder<Box<dyn MediaSource>>,
    siguiente_frame: u32,
    saltar: u32,
    bytes: usize,
    flotante: bool,
    canales: usize,
    /// El último bloque que falló, si está dañado (no cortado) y se puede saltar
    danado: Option<u32>,
    danados_seguidos: u32,
    alguno_bien: bool,
    fallo_lectura: bool,
}

impl Ape {
    fn abrir(fuente: Box<dyn MediaSource>) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
        let d = ape_decoder::ApeDecoder::new(fuente).map_err(|e| match e {
            ape_decoder::ApeError::Io(io) => ErrorMotor::fatal("ERROR_LECTURA", format!("No se pudo leer el APE: {io}")),
            ape_decoder::ApeError::UnsupportedVersion(v) => ErrorMotor::fatal("CODEC_NO_SOPORTADO", format!("Versión de Monkey's Audio no soportada ({v})")),
            otro => ErrorMotor::fatal("ARCHIVO_CORRUPTO", format!("El APE está dañado: {otro}")),
        })?;
        let i = d.info().clone();
        if i.is_big_endian {
            return Err(ErrorMotor::fatal("CODEC_NO_SOPORTADO", "APE con muestras big-endian (no soportado)"));
        }
        let bits = i.bits_per_sample as u32;
        let (formato_muestra, conversion) = texto_formato(bits, i.is_floating_point);
        let desc = Descripcion {
            contenedor: "APE",
            codec: "Monkey's Audio",
            decodificador: "ape-decoder 0.3 (Rust)".into(),
            frecuencia: i.sample_rate,
            canales: i.channels,
            bits: Some(bits),
            formato_muestra: Some(formato_muestra),
            conversion,
            duracion_frames: Some(i.total_samples),
            posiciones: Vec::new(),
            diagnostico: None,
        };
        let bytes = (i.bytes_per_sample as usize).max(1);
        Ok((Box::new(Ape { d, siguiente_frame: 0, saltar: 0, bytes, flotante: i.is_floating_point, canales: i.channels.max(1) as usize,
            danado: None, danados_seguidos: 0, alguno_bien: false, fallo_lectura: false }), desc))
    }
}

/// Bloques de APE dañados uno tras otro que se saltan antes de rendirse
const DANADOS_SEGUIDOS_MAX: u32 = 3;

impl Ape {
    /// Dónde acaba un bloque en el archivo, según su cabecera
    fn fin_bloque(&self, bloque: u32) -> u64 {
        let f = self.d.file_info();
        if bloque + 1 < self.d.total_frames() {
            f.seek_byte(bloque + 1)
        } else {
            f.seek_byte(0) + f.descriptor.frame_data_bytes as u64 + ((f.descriptor.frame_data_bytes_high as u64) << 32)
        }
    }
}

/// Bytes PCM little-endian (como WAV: 8 bits sin signo) → f64 en [−1, 1)
fn pcm_le_a_f64(datos: &[u8], bytes: usize, flotante: bool, salida: &mut Vec<f64>) {
    salida.reserve(datos.len() / bytes);
    for m in datos.chunks_exact(bytes) {
        let v = match (bytes, flotante) {
            (4, true) => f32::from_le_bytes([m[0], m[1], m[2], m[3]]) as f64,
            (1, _) => (m[0] as f64 - 128.0) / 128.0,
            (2, _) => i16::from_le_bytes([m[0], m[1]]) as f64 / 32_768.0,
            (3, _) => (i32::from_le_bytes([0, m[0], m[1], m[2]]) >> 8) as f64 / 8_388_608.0,
            (4, _) => i32::from_le_bytes([m[0], m[1], m[2], m[3]]) as f64 / 2_147_483_648.0,
            _ => 0.0,
        };
        salida.push(v);
    }
}

impl FuentePropia for Ape {
    fn siguiente(&mut self, salida: &mut Vec<f64>) -> Result<bool, String> {
        salida.clear();
        if self.siguiente_frame >= self.d.total_frames() {
            return Ok(false);
        }
        let bloque = self.siguiente_frame;
        let datos = match self.d.decode_frame(bloque) {
            Ok(datos) => datos,
            Err(e) => {
                // Dañado (entero en el archivo) es distinto de cortado o ilegible
                self.fallo_lectura = matches!(e, ape_decoder::ApeError::Io(_));
                self.danado = (!self.fallo_lectura && self.fin_bloque(bloque) <= self.d.file_info().file_bytes)
                    .then_some(bloque);
                return Err(e.to_string());
            }
        };
        self.danados_seguidos = 0;
        self.alguno_bien = true;
        self.siguiente_frame += 1;
        let saltar = (self.saltar as usize * self.canales * self.bytes).min(datos.len());
        self.saltar = 0;
        pcm_le_a_f64(&datos[saltar..], self.bytes, self.flotante, salida);
        Ok(true)
    }

    fn buscar(&mut self, frame: u64) -> Result<u64, String> {
        let r = self.d.seek(frame).map_err(|e| e.to_string())?;
        self.siguiente_frame = r.frame_index;
        self.saltar = r.skip_samples;
        self.danados_seguidos = 0;
        Ok(r.actual_sample)
    }

    fn truncada(&self) -> bool {
        self.fin_real().is_some()
    }

    fn error_de_lectura(&self) -> bool {
        self.fallo_lectura
    }

    /// Hasta el último bloque que está entero en el archivo
    fn fin_real(&self) -> Option<u64> {
        let (largo, total) = (self.d.file_info().file_bytes, self.d.total_frames());
        if total == 0 || self.fin_bloque(total - 1) <= largo {
            return None;
        }
        let enteros = (0..total).take_while(|i| self.fin_bloque(*i) <= largo).count() as u64;
        Some(enteros * self.d.info().frame_samples(0) as u64)
    }

    fn saltar_danado(&mut self) -> Option<u64> {
        let bloque = self.danado.take()?;
        self.danados_seguidos += 1;
        // Muchos seguidos, o todos: no es un daño, es un archivo que no se puede decodificar
        let ultimo = bloque + 1 >= self.d.total_frames();
        if self.danados_seguidos > DANADOS_SEGUIDOS_MAX || ultimo && !self.alguno_bien {
            return None;
        }
        let frames = self.d.info().frame_samples(bloque).saturating_sub(std::mem::take(&mut self.saltar) as u32);
        self.siguiente_frame += 1;
        Some(frames as u64)
    }
}

// ---------- WavPack (libwavpack) ----------

#[repr(C)]
struct LectorWv {
    read_bytes: unsafe extern "C" fn(*mut c_void, *mut c_void, i32) -> i32,
    write_bytes: unsafe extern "C" fn(*mut c_void, *mut c_void, i32) -> i32,
    get_pos: unsafe extern "C" fn(*mut c_void) -> i64,
    set_pos_abs: unsafe extern "C" fn(*mut c_void, i64) -> c_int,
    set_pos_rel: unsafe extern "C" fn(*mut c_void, i64, c_int) -> c_int,
    push_back_byte: unsafe extern "C" fn(*mut c_void, c_int) -> c_int,
    get_length: unsafe extern "C" fn(*mut c_void) -> i64,
    can_seek: unsafe extern "C" fn(*mut c_void) -> c_int,
    truncate_here: unsafe extern "C" fn(*mut c_void) -> c_int,
    close: unsafe extern "C" fn(*mut c_void) -> c_int,
}

#[repr(C)]
struct ContextoWv {
    _privado: [u8; 0],
}

extern "C" {
    fn WavpackOpenFileInputEx64(reader: *mut LectorWv, wv_id: *mut c_void, wvc_id: *mut c_void, error: *mut c_char, flags: c_int, norm_offset: c_int) -> *mut ContextoWv;
    fn WavpackUnpackSamples(wpc: *mut ContextoWv, buffer: *mut i32, samples: u32) -> u32;
    fn WavpackGetNumSamples64(wpc: *mut ContextoWv) -> i64;
    fn WavpackSeekSample64(wpc: *mut ContextoWv, sample: i64) -> c_int;
    fn WavpackCloseFile(wpc: *mut ContextoWv) -> *mut ContextoWv;
    fn WavpackGetSampleRate(wpc: *mut ContextoWv) -> u32;
    fn WavpackGetBitsPerSample(wpc: *mut ContextoWv) -> c_int;
    fn WavpackGetBytesPerSample(wpc: *mut ContextoWv) -> c_int;
    fn WavpackGetNumChannels(wpc: *mut ContextoWv) -> c_int;
    fn WavpackGetNumErrors(wpc: *mut ContextoWv) -> c_int;
    fn WavpackGetMode(wpc: *mut ContextoWv) -> c_int;
    fn WavpackGetChannelMask(wpc: *mut ContextoWv) -> c_int;
    fn WavpackGetQualifyMode(wpc: *mut ContextoWv) -> c_int;
    fn WavpackGetNativeSampleRate(wpc: *mut ContextoWv) -> u32;
    fn WavpackGetErrorMessage(wpc: *mut ContextoWv) -> *mut c_char;
    fn WavpackGetLibraryVersionString() -> *const c_char;
}

const OPEN_TAGS: c_int = 0x2;
const OPEN_NORMALIZE: c_int = 0x10;
/// Un WavPack DSD se abre con sus bits tal cual (cada «muestra» es un byte: 8 bits, el primero en el más alto)
const OPEN_DSD_NATIVE: c_int = 0x100;
const QMODE_DSD_AUDIO: c_int = 0x30;
const MODE_FLOAT: c_int = 0x8;

/// El archivo que lee libwavpack (con un byte devuelto, como pide su interfaz)
struct EstadoLector {
    fuente: Box<dyn MediaSource>,
    devuelto: Option<u8>,
    /// Lo que dijo el almacenamiento si una lectura falló (libwavpack solo ve que faltan datos)
    fallo: Option<String>,
    /// Dónde empieza el archivo, para volver a abrirlo
    inicio: u64,
}

unsafe fn estado<'a>(id: *mut c_void) -> &'a mut EstadoLector {
    &mut *(id as *mut EstadoLector)
}

unsafe extern "C" fn wv_leer(id: *mut c_void, datos: *mut c_void, cuantos: i32) -> i32 {
    let e = estado(id);
    if cuantos <= 0 {
        return 0;
    }
    let destino = std::slice::from_raw_parts_mut(datos as *mut u8, cuantos as usize);
    let mut n = 0;
    if let Some(b) = e.devuelto.take() {
        destino[0] = b;
        n = 1;
    }
    while n < destino.len() {
        match e.fuente.read(&mut destino[n..]) {
            Ok(0) => break,
            Ok(k) => n += k,
            Err(ref x) if x.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(x) => {
                e.fallo = Some(x.to_string());
                break;
            }
        }
    }
    n as i32
}

unsafe extern "C" fn wv_escribir(_id: *mut c_void, _d: *mut c_void, _n: i32) -> i32 {
    0 // nunca se escribe en los archivos del usuario
}

unsafe extern "C" fn wv_posicion(id: *mut c_void) -> i64 {
    let e = estado(id);
    e.fuente.stream_position().map(|p| p as i64 - e.devuelto.is_some() as i64).unwrap_or(-1)
}

unsafe extern "C" fn wv_ir(id: *mut c_void, pos: i64) -> c_int {
    let e = estado(id);
    e.devuelto = None;
    if e.fuente.seek(SeekFrom::Start(pos.max(0) as u64)).is_ok() { 0 } else { -1 }
}

unsafe extern "C" fn wv_ir_relativo(id: *mut c_void, delta: i64, modo: c_int) -> c_int {
    let e = estado(id);
    let destino = match modo {
        0 => SeekFrom::Start(delta.max(0) as u64),
        1 => SeekFrom::Current(delta - e.devuelto.is_some() as i64),
        _ => SeekFrom::End(delta),
    };
    e.devuelto = None;
    if e.fuente.seek(destino).is_ok() { 0 } else { -1 }
}

unsafe extern "C" fn wv_devolver(id: *mut c_void, c: c_int) -> c_int {
    estado(id).devuelto = Some(c as u8);
    c
}

unsafe extern "C" fn wv_largo(id: *mut c_void) -> i64 {
    let e = estado(id);
    if let Some(l) = e.fuente.byte_len() {
        return l as i64;
    }
    let Ok(actual) = e.fuente.stream_position() else { return 0 };
    let largo = e.fuente.seek(SeekFrom::End(0)).map(|l| l as i64).unwrap_or(0);
    let _ = e.fuente.seek(SeekFrom::Start(actual));
    largo
}

unsafe extern "C" fn wv_se_puede_buscar(_id: *mut c_void) -> c_int {
    1
}

unsafe extern "C" fn wv_nada(_id: *mut c_void) -> c_int {
    0
}

struct WavPack {
    /// Nulo: no se pudo volver a abrir tras una búsqueda que falló
    ctx: *mut ContextoWv,
    /// Por qué no se puede leer hasta que se busque otra vez. Tras una búsqueda que falla, libwavpack solo admite que se cierre el contexto (lo
    /// dice unpack_seek.c): se abre otro, que está al principio y no donde se oía
    sin_sitio: Option<String>,
    // libwavpack guarda punteros a estos dos: viven tanto como el contexto
    _lector: Box<LectorWv>,
    _estado: Box<EstadoLector>,
    canales: usize,
    flotante: bool,
    escala: f64,
    bufer: Vec<i32>,
    /// Errores de libwavpack ya avisados
    errores: c_int,
}

// SAFETY: el contexto de libwavpack no comparte estado global; solo lo usa un hilo a la vez
unsafe impl Send for WavPack {}
// SAFETY: nada que tome &self toca el contexto; solo se usa con &mut
unsafe impl Sync for WavPack {}

impl Drop for WavPack {
    fn drop(&mut self) {
        self.cerrar();
    }
}

pub fn version_libwavpack() -> String {
    unsafe { CStr::from_ptr(WavpackGetLibraryVersionString()).to_string_lossy().into_owned() }
}

/// Con las mismas opciones siempre. En el error, lo que dice libwavpack
fn abrir_contexto(lector: &mut LectorWv, estado: &mut EstadoLector) -> Result<*mut ContextoWv, String> {
    let mut error = [0 as c_char; 80];
    let ctx = unsafe {
        WavpackOpenFileInputEx64(lector, estado as *mut EstadoLector as *mut c_void,
            std::ptr::null_mut(), error.as_mut_ptr(), OPEN_TAGS | OPEN_NORMALIZE | OPEN_DSD_NATIVE, 0)
    };
    if ctx.is_null() { Err(unsafe { CStr::from_ptr(error.as_ptr()) }.to_string_lossy().into_owned()) } else { Ok(ctx) }
}

impl WavPack {
    fn abrir(mut fuente: Box<dyn MediaSource>, dsd: crate::dsd::OpcionesDsd) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
        let mut lector = Box::new(LectorWv {
            read_bytes: wv_leer, write_bytes: wv_escribir, get_pos: wv_posicion, set_pos_abs: wv_ir,
            set_pos_rel: wv_ir_relativo, push_back_byte: wv_devolver, get_length: wv_largo,
            can_seek: wv_se_puede_buscar, truncate_here: wv_nada, close: wv_nada,
        });
        let inicio = fuente.stream_position().unwrap_or(0);
        let mut estado = Box::new(EstadoLector { fuente, devuelto: None, fallo: None, inicio });
        let ctx = abrir_contexto(&mut lector, &mut estado).map_err(|texto| ErrorMotor::fatal(
            if texto.contains("not compatible") { "CODEC_NO_SOPORTADO" } else { "ARCHIVO_CORRUPTO" },
            format!("libwavpack no abrió el archivo: {texto}")))?;
        let (frecuencia, bits, bytes, canales, modo, total) = unsafe {
            (WavpackGetSampleRate(ctx), WavpackGetBitsPerSample(ctx), WavpackGetBytesPerSample(ctx),
             WavpackGetNumChannels(ctx), WavpackGetMode(ctx), WavpackGetNumSamples64(ctx))
        };
        let flotante = modo & MODE_FLOAT != 0;
        // La máscara de WavPack es la de WAVE: los mismos bits que Position
        let posiciones = {
            let m = unsafe { WavpackGetChannelMask(ctx) } as u32 as u64;
            let p = crate::contratos::posiciones_de_mascara(m);
            if p.len() == canales.max(1) as usize { p } else { Vec::new() }
        };
        let escala = 1.0 / (1u64 << (bytes.clamp(1, 4) as u32 * 8 - 1)) as f64;
        // Desde aquí el contexto es de `wv`, que lo cierra al soltarse
        let wv = WavPack {
            ctx, sin_sitio: None, _lector: lector, _estado: estado, canales: canales.max(1) as usize, flotante, escala,
            bufer: vec![0; 4096 * canales.max(1) as usize], errores: 0,
        };
        if unsafe { WavpackGetQualifyMode(ctx) } & QMODE_DSD_AUDIO != 0 {
            return abrir_wavpack_dsd(wv, unsafe { WavpackGetNativeSampleRate(ctx) }, total, posiciones, dsd);
        }
        let (formato_muestra, conversion) = texto_formato(if flotante { 32 } else { bits.max(1) as u32 }, flotante);
        let desc = Descripcion {
            contenedor: "WV",
            codec: "WavPack",
            decodificador: format!("libwavpack {}", version_libwavpack()),
            frecuencia,
            canales: canales.max(1) as u16,
            bits: Some(if flotante { 32 } else { bits.max(1) as u32 }),
            formato_muestra: Some(formato_muestra),
            conversion,
            duracion_frames: if total >= 0 { Some(total as u64) } else { None },
            posiciones,
            diagnostico: None,
        };
        Ok((Box::new(wv), desc))
    }

    fn cerrar(&mut self) {
        if !self.ctx.is_null() {
            unsafe { WavpackCloseFile(self.ctx) };
            self.ctx = std::ptr::null_mut();
        }
    }

    /// El archivo desde el principio, con un contexto nuevo
    fn reabrir(&mut self) -> Result<(), String> {
        self.cerrar();
        let e = &mut *self._estado;
        e.devuelto = None;
        e.fallo = None;
        self.errores = 0;
        if let Err(x) = e.fuente.seek(SeekFrom::Start(e.inicio)) {
            e.fallo = Some(x.to_string());
            return Err(x.to_string());
        }
        self.ctx = abrir_contexto(&mut self._lector, e).map_err(|t| e.fallo.clone().unwrap_or(t))?;
        Ok(())
    }

    /// Lo que dice libwavpack de su último fallo; el del almacenamiento, si fue suyo. None = no hubo
    fn error(&self) -> Option<String> {
        self._estado.fallo.clone().or_else(|| {
            if self.ctx.is_null() {
                return self.sin_sitio.clone();
            }
            let e = unsafe { CStr::from_ptr(WavpackGetErrorMessage(self.ctx)) }.to_string_lossy().into_owned();
            (!e.is_empty()).then_some(e)
        })
    }
}

impl FuentePropia for WavPack {
    fn siguiente(&mut self, salida: &mut Vec<f64>) -> Result<bool, String> {
        salida.clear();
        if let Some(e) = &self.sin_sitio {
            return Err(e.clone());
        }
        let pedidos = (self.bufer.len() / self.canales) as u32;
        let n = unsafe { WavpackUnpackSamples(self.ctx, self.bufer.as_mut_ptr(), pedidos) } as usize;
        if n == 0 {
            return self.error().map_or(Ok(false), Err);
        }
        let datos = &self.bufer[..n * self.canales];
        if self.flotante {
            salida.extend(datos.iter().map(|&v| f32::from_bits(v as u32) as f64));
        } else {
            salida.extend(datos.iter().map(|&v| v as f64 * self.escala));
        }
        Ok(true)
    }

    fn buscar(&mut self, frame: u64) -> Result<u64, String> {
        if self.ctx.is_null() {
            self.reabrir().inspect_err(|e| self.sin_sitio = Some(e.clone()))?;
        }
        self._estado.fallo = None;
        if unsafe { WavpackSeekSample64(self.ctx, frame as i64) } != 0 {
            self.sin_sitio = None;
            return Ok(frame);
        }
        let fallo = self._estado.fallo.take();
        let e = fallo.clone().or_else(|| self.error()).unwrap_or_else(|| "el archivo no llega hasta ahí".into());
        self.sin_sitio = Some(e.clone());
        // El motivo que cuenta es el de esta búsqueda, salvo que volver a abrir tampoco se pueda
        if self.reabrir().is_ok() {
            self._estado.fallo = fallo;
        }
        Err(e)
    }

    fn error_de_lectura(&self) -> bool {
        self._estado.fallo.is_some()
    }

    fn danos_nuevos(&mut self) -> u32 {
        if self.ctx.is_null() {
            return 0;
        }
        let total = unsafe { WavpackGetNumErrors(self.ctx) };
        let nuevos = total - self.errores;
        self.errores = total;
        nuevos.max(0) as u32
    }
}

// ---------- WavPack DSD (0.29.0) ----------

/// Los bytes DSD que va descomprimiendo libwavpack, como si fueran un archivo: un byte de cada canal,
/// entrelazados. Así los lee el conversor de siempre.
struct FlujoDsd {
    wv: WavPack,
    /// Bytes por canal, según la cabecera
    total: u64,
    /// Dónde se va a leer, y dónde está libwavpack (en bytes por canal). None = no se sabe: hay que buscar
    pos: u64,
    en: Option<u64>,
    danos: std::sync::Arc<std::sync::atomic::AtomicU32>,
}

impl FlujoDsd {
    fn ir(&mut self) -> std::io::Result<()> {
        if self.en != Some(self.pos) {
            self.en = None;
            self.wv.buscar(self.pos).map_err(std::io::Error::other)?;
            self.en = Some(self.pos);
        }
        Ok(())
    }
}

impl Read for FlujoDsd {
    fn read(&mut self, buf: &mut [u8]) -> std::io::Result<usize> {
        let canales = self.wv.canales;
        let cuantos = ((buf.len() / canales).min(self.wv.bufer.len() / canales) as u64).min(self.total.saturating_sub(self.pos)) as u32;
        if cuantos == 0 {
            return Ok(0);
        }
        self.ir()?;
        self.wv._estado.fallo = None;
        let n = unsafe { WavpackUnpackSamples(self.wv.ctx, self.wv.bufer.as_mut_ptr(), cuantos) } as usize;
        self.danos.fetch_add(self.wv.danos_nuevos(), std::sync::atomic::Ordering::Relaxed);
        if n == 0 {
            // Datos que faltan: el archivo está cortado, y el conversor lo nota solo
            let Some(e) = self.wv._estado.fallo.take() else { return Ok(0) };
            self.en = None;
            return Err(std::io::Error::other(e));
        }
        self.pos += n as u64;
        self.en = Some(self.pos);
        for (b, m) in buf.iter_mut().zip(&self.wv.bufer[..n * canales]) {
            *b = *m as u8;
        }
        Ok(n * canales)
    }
}

impl Seek for FlujoDsd {
    fn seek(&mut self, a: SeekFrom) -> std::io::Result<u64> {
        let canales = self.wv.canales as u64;
        let byte = match a {
            SeekFrom::Start(p) => Some(p),
            SeekFrom::Current(d) => (self.pos * canales).checked_add_signed(d),
            SeekFrom::End(d) => (self.total * canales).checked_add_signed(d),
        };
        // El conversor solo pide el principio de un byte de todos los canales
        let byte = byte.filter(|b| b.is_multiple_of(canales)).ok_or(std::io::ErrorKind::InvalidInput)?;
        self.pos = byte / canales;
        // Se busca ya, y no al leer: así, si falla, el decodificador vuelve a donde se oía
        if self.pos < self.total {
            self.ir()?;
        }
        Ok(byte)
    }
}

impl MediaSource for FlujoDsd {
    fn is_seekable(&self) -> bool { true }
    fn byte_len(&self) -> Option<u64> { Some(self.total * self.wv.canales as u64) }
}

/// El conversor DSD sobre lo que entrega otro lector (WavPack, SACD o DFF con DST), que además dice los bloques dañados que ese notó
pub(crate) struct DsdConDanos {
    pub(crate) dsd: Box<dyn FuentePropia>,
    pub(crate) danos: std::sync::Arc<std::sync::atomic::AtomicU32>,
    /// Se puede ir al final sin recorrer el archivo. Si no, no se une con la pista que sigue: abrirlo tardaría segundos
    pub(crate) final_a_mano: bool,
}

fn abrir_wavpack_dsd(wv: WavPack, frecuencia: u32, total: i64, posiciones: Vec<u64>, opciones: crate::dsd::OpcionesDsd) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
    // Hecho a una tubería, no dice cuánto dura
    let total = u64::try_from(total).map_err(|_| ErrorMotor::fatal("CODEC_NO_SOPORTADO", "WavPack DSD que no dice cuánto dura"))?;
    let bits_canal = total.checked_mul(8).ok_or_else(|| ErrorMotor::fatal("ARCHIVO_CORRUPTO", "WavPack DSD con una duración imposible"))?;
    let cab = crate::dsd::CabeceraDsd { frecuencia, canales: wv.canales, bits_canal, datos: 0, metadatos: 0, posiciones, dst: None };
    let danos = std::sync::Arc::new(std::sync::atomic::AtomicU32::new(0));
    let flujo = FlujoDsd { wv, total, pos: 0, en: Some(0), danos: danos.clone() };
    let (dsd, mut d) = crate::dsd::abrir_flujo(Box::new(flujo), &cab, "WV", opciones)?;
    d.decodificador = format!("libwavpack {} + {}", version_libwavpack(), d.decodificador);
    Ok((Box::new(DsdConDanos { dsd, danos, final_a_mano: true }), d))
}

impl FuentePropia for DsdConDanos {
    fn siguiente(&mut self, salida: &mut Vec<f64>) -> Result<bool, String> { self.dsd.siguiente(salida) }
    fn buscar(&mut self, frame: u64) -> Result<u64, String> { self.dsd.buscar(frame) }
    fn fijar_hilos(&mut self, hilos: usize) { self.dsd.fijar_hilos(hilos) }
    fn truncada(&self) -> bool { self.dsd.truncada() }
    fn fin_real(&self) -> Option<u64> { self.dsd.fin_real() }
    fn error_de_lectura(&self) -> bool { self.dsd.error_de_lectura() }
    fn danos_nuevos(&mut self) -> u32 { self.danos.swap(0, std::sync::atomic::Ordering::Relaxed) }
    fn empalme(&mut self) -> Option<crate::dsd::Empalme> { if self.final_a_mano { self.dsd.empalme() } else { None } }
    fn seguir_a(&mut self, anterior: &crate::dsd::Empalme) { self.dsd.seguir_a(anterior) }
}

#[cfg(test)]
pub mod pruebas {
    use super::*;

    /// WavpackConfig de wavpack.h (libwavpack 5.6.0)
    #[repr(C)]
    #[derive(Default)]
    struct ConfigWv {
        bitrate: f32, shaping_weight: f32,
        bits_per_sample: c_int, bytes_per_sample: c_int,
        qmode: c_int, flags: c_int, xmode: c_int, num_channels: c_int, float_norm_exp: c_int,
        block_samples: i32, extra_flags: i32, sample_rate: i32, channel_mask: i32,
        md5_checksum: [u8; 16], md5_read: u8,
        num_tag_strings: c_int,
        tag_strings: usize,
    }

    extern "C" {
        fn WavpackOpenFileOutput(salida: unsafe extern "C" fn(*mut c_void, *mut c_void, i32) -> c_int, wv_id: *mut c_void, wvc_id: *mut c_void) -> *mut ContextoWv;
        fn WavpackSetConfiguration64(wpc: *mut ContextoWv, config: *mut ConfigWv, total: i64, canales: *const u8) -> c_int;
        fn WavpackPackInit(wpc: *mut ContextoWv) -> c_int;
        fn WavpackPackSamples(wpc: *mut ContextoWv, muestras: *mut i32, cuantas: u32) -> c_int;
        fn WavpackFlushSamples(wpc: *mut ContextoWv) -> c_int;
    }

    unsafe extern "C" fn guardar(id: *mut c_void, datos: *mut c_void, n: i32) -> c_int {
        (*(id as *mut Vec<u8>)).extend_from_slice(std::slice::from_raw_parts(datos as *const u8, n as usize));
        1
    }

    /// WavPack DSD con los bytes de un DFF (entrelazados, el primer bit en el más alto). `alto`: el modo «high»,
    /// que comprime de otra forma
    pub fn wavpack_dsd(frecuencia_dsd: u32, canales: usize, bytes: &[u8], alto: bool) -> Vec<u8> {
        comprimir(ConfigWv {
            bits_per_sample: 8, bytes_per_sample: 1, qmode: 0x20, flags: if alto { 0x800 } else { 0 }, num_channels: canales as c_int,
            sample_rate: (frecuencia_dsd / 8) as i32, ..Default::default()
        }, bytes.iter().map(|b| *b as i32).collect())
    }

    pub fn wavpack_pcm(frecuencia: u32, canales: usize, bits: u32, muestras: Vec<i32>) -> Vec<u8> {
        comprimir(ConfigWv {
            bits_per_sample: bits as c_int, bytes_per_sample: bits.div_ceil(8) as c_int, num_channels: canales as c_int, sample_rate: frecuencia as i32, ..Default::default()
        }, muestras)
    }

    fn comprimir(mut c: ConfigWv, mut muestras: Vec<i32>) -> Vec<u8> {
        let mut salida: Vec<u8> = Vec::new();
        let n = muestras.len() / c.num_channels as usize;
        c.channel_mask = if c.num_channels == 1 { 4 } else { (1 << c.num_channels) - 1 };
        unsafe {
            let w = WavpackOpenFileOutput(guardar, &mut salida as *mut Vec<u8> as *mut c_void, std::ptr::null_mut());
            assert!(WavpackSetConfiguration64(w, &mut c, n as i64, std::ptr::null()) != 0 && WavpackPackInit(w) != 0
                && WavpackPackSamples(w, muestras.as_mut_ptr(), n as u32) != 0 && WavpackFlushSamples(w) != 0,
                "{:?}", CStr::from_ptr(WavpackGetErrorMessage(w)));
            WavpackCloseFile(w);
        }
        salida
    }

    /// Fuente sintética: «NEPANTLA_LENTA» + frecuencia, frames por paquete, paquetes y ms que
    /// tarda cada paquete (u32 LE). Tono de 1 kHz a −12 dBFS.
    pub struct Lenta {
        frecuencia: u32,
        por_paquete: usize,
        paquetes: u32,
        ms: u64,
        siguiente: u32,
        fase: u64,
    }

    pub fn archivo_lento(frecuencia: u32, por_paquete: u32, paquetes: u32, ms: u32) -> Vec<u8> {
        let mut v = b"NEPANTLA_LENTA\0\0".to_vec();
        for x in [frecuencia, por_paquete, paquetes, ms] { v.extend_from_slice(&x.to_le_bytes()); }
        v
    }

    impl Lenta {
        pub fn abrir(mut f: Box<dyn MediaSource>) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
            let mut b = [0u8; 32];
            f.seek(SeekFrom::Start(0)).ok();
            f.read_exact(&mut b).map_err(|e| ErrorMotor::fatal("ARCHIVO_CORRUPTO", e.to_string()))?;
            let u = |i: usize| u32::from_le_bytes([b[i], b[i + 1], b[i + 2], b[i + 3]]);
            let l = Lenta { frecuencia: u(16), por_paquete: u(20) as usize, paquetes: u(24), ms: u(28) as u64, siguiente: 0, fase: 0 };
            let d = Descripcion {
                contenedor: "PRUEBA", codec: "Prueba lenta", decodificador: "prueba".into(), frecuencia: l.frecuencia,
                canales: 2, bits: Some(24), formato_muestra: Some("ENTERO_24".into()), conversion: "prueba".into(),
                duracion_frames: Some(l.por_paquete as u64 * l.paquetes as u64), posiciones: Vec::new(), diagnostico: None,
            };
            Ok((Box::new(l), d))
        }
    }

    impl FuentePropia for Lenta {
        fn siguiente(&mut self, salida: &mut Vec<f64>) -> Result<bool, String> {
            salida.clear();
            if self.siguiente >= self.paquetes {
                return Ok(false);
            }
            std::thread::sleep(std::time::Duration::from_millis(self.ms));
            self.siguiente += 1;
            let w = 2.0 * std::f64::consts::PI * 1000.0 / self.frecuencia as f64;
            for _ in 0..self.por_paquete {
                let v = 0.25 * (w * self.fase as f64).sin();
                self.fase += 1;
                salida.push(v);
                salida.push(v);
            }
            Ok(true)
        }
        fn buscar(&mut self, frame: u64) -> Result<u64, String> {
            self.siguiente = (frame / self.por_paquete as u64) as u32;
            self.fase = self.siguiente as u64 * self.por_paquete as u64;
            Ok(self.fase)
        }
    }

    #[test]
    fn pcm_le_de_8_a_32_bits() {
        let mut v = Vec::new();
        pcm_le_a_f64(&[0, 128, 255], 1, false, &mut v);
        assert_eq!(v, vec![-1.0, 0.0, 127.0 / 128.0]);
        v.clear();
        pcm_le_a_f64(&[0x00, 0x80, 0xff, 0x7f], 2, false, &mut v);
        assert_eq!(v, vec![-1.0, 32_767.0 / 32_768.0]);
        v.clear();
        pcm_le_a_f64(&[0x00, 0x00, 0x80], 3, false, &mut v);
        assert_eq!(v, vec![-1.0]);
        v.clear();
        pcm_le_a_f64(&0.25f32.to_le_bytes(), 4, true, &mut v);
        assert_eq!(v, vec![0.25]);
    }

    #[test]
    fn la_firma_decide_el_formato() {
        let mut c = std::io::Cursor::new(b"MAC \x96\x0f\0\0\0\0\0\0\0\0\0\0".to_vec());
        assert_eq!(detectar(&mut c), Some(Tipo::Ape));
        let mut c = std::io::Cursor::new(b"wvpk\0\0\0\0\0\0\0\0\0\0\0\0".to_vec());
        assert_eq!(detectar(&mut c), Some(Tipo::WavPack));
        let mut c = std::io::Cursor::new(b"DSD \x1c\0\0\0\0\0\0\0\0\0\0\0".to_vec());
        assert_eq!(detectar(&mut c), Some(Tipo::Dsf));
        let mut c = std::io::Cursor::new(b"FRM8\0\0\0\0\0\0\0\0DSD ".to_vec());
        assert_eq!(detectar(&mut c), Some(Tipo::Dff));
        let mut c = std::io::Cursor::new(b"fLaC\0\0\0\0\0\0\0\0\0\0\0\0".to_vec());
        assert_eq!(detectar(&mut c), None);
        assert_eq!(c.position(), 0, "vuelve al inicio");
    }
}
