//! Contratos de audio: cómo se describe y transporta el audio entre módulos.
//!
//! Vocabulario (para no confundir unidades):
//! - **Muestra**: un valor de amplitud de UN canal.
//! - **Frame (cuadro)**: una muestra por cada canal en el mismo instante.
//!   En estéreo, 1 frame = 2 muestras.
//! - **Byte**: tamaño en memoria = frames × canales × bytes por muestra.
//!
//! Y nunca se mezclan estos conceptos:
//! - Profundidad de bits del ARCHIVO (p. ej. 24-bit) ≠ precisión de PROCESAMIENTO
//!   (Float32 interno) ≠ formato de SALIDA (lo que acepta el backend).

use serde::Serialize;

/// Formato de cada muestra
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum FormatoMuestra {
    #[serde(rename = "ENTERO_16")]
    S16,
    #[serde(rename = "ENTERO_24")]
    S24,
    #[serde(rename = "ENTERO_32")]
    S32,
    #[serde(rename = "FLOTANTE_32")]
    F32,
    #[serde(rename = "FLOTANTE_64")]
    F64,
}

impl FormatoMuestra {
    pub fn bytes(self) -> usize {
        match self {
            Self::S16 => 2,
            Self::S24 => 3,
            Self::S32 | Self::F32 => 4,
            Self::F64 => 8,
        }
    }
}

/// Cómo se acomodan las muestras de varios canales en memoria
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum Entrelazado {
    /// I D I D I D… (como lo pide AAudio)
    #[serde(rename = "ENTRELAZADO")]
    Entrelazado,
    /// I I I… D D D… (como lo entregan algunos decodificadores)
    #[serde(rename = "PLANAR")]
    Planar,
}

/// Distribución de canales
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum DistribucionCanales {
    #[serde(rename = "MONO")]
    Mono,
    #[serde(rename = "ESTEREO")]
    Estereo,
    #[serde(rename = "MULTICANAL")]
    Multicanal(u16),
    #[serde(rename = "DESCONOCIDA")]
    Desconocida,
}

impl DistribucionCanales {
    pub fn desde_cantidad(n: Option<u16>) -> Self {
        match n {
            Some(1) => Self::Mono,
            Some(2) => Self::Estereo,
            Some(n) if n > 2 => Self::Multicanal(n),
            _ => Self::Desconocida,
        }
    }
}

/// Codificación de un flujo: PCM con un formato conocido o comprimida (códec)
#[derive(Clone, Debug, PartialEq, Eq, Serialize)]
pub enum Codificacion {
    #[serde(rename = "PCM")]
    Pcm(FormatoMuestra),
    #[serde(rename = "COMPRIMIDA")]
    Comprimida(String),
}

/// Características de un flujo de audio en una etapa del pipeline.
/// `None` = no se sabe (nunca se usa 0 para "desconocido").
#[derive(Clone, Debug, PartialEq, Serialize)]
pub struct DescriptorFlujo {
    pub frecuencia: Option<u32>,
    pub canales: Option<u16>,
    pub distribucion: DistribucionCanales,
    pub codificacion: Option<Codificacion>,
    pub entrelazado: Option<Entrelazado>,
    /// Bits del archivo de origen, si el formato los declara
    pub bits_originales: Option<u32>,
    /// Precisión con la que el motor procesa internamente
    pub precision_procesamiento: Option<FormatoMuestra>,
    pub duracion_frames: Option<u64>,
}

/// Un bloque de PCM que viaja entre etapas. Préstamo (sin copiar): no asigna memoria.
pub struct BloqueAudio<'a> {
    /// Muestras entrelazadas
    pub muestras: &'a [f64],
    pub canales: u16,
    pub formato: FormatoMuestra,
    /// Posición del primer frame del bloque, en frames desde el inicio
    pub posicion_frames: u64,
    /// true si hay un salto respecto al bloque anterior (paquete dañado, búsqueda…)
    pub discontinuidad: bool,
}

impl BloqueAudio<'_> {
    pub fn frames(&self) -> usize {
        if self.canales == 0 { 0 } else { self.muestras.len() / self.canales as usize }
    }
    pub fn bytes(&self) -> usize {
        self.muestras.len() * self.formato.bytes()
    }
}

/// Información del archivo de origen
#[derive(Clone, Debug, Serialize)]
pub struct InfoOrigen {
    pub contenedor: Option<String>,
    pub codec: Option<String>,
    /// Formato de las muestras del ARCHIVO según el decodificador (ENTERO_16,
    /// ENTERO_24, FLOTANTE_32…). null si el códec no lo declara (p. ej. con pérdida).
    pub formato_muestra: Option<String>,
    /// Cómo llegan esas muestras a Float32 (texto; la conversión no aumenta resolución)
    pub conversion_pcm: Option<String>,
    pub frecuencia: Option<u32>,
    pub bits: Option<u32>,
    pub canales: Option<u16>,
    pub distribucion: DistribucionCanales,
    /// Posiciones de los canales («FL FR FC LFE BL BR»), si el archivo las declara
    pub posiciones_canales: Option<String>,
    pub duracion_ms: Option<u64>,
    pub duracion_frames: Option<u64>,
    /// Id de la pista elegida (la predeterminada del archivo)
    pub pista_seleccionada: Option<u32>,
    pub pistas_totales: usize,
    pub decodificador: String,
}

/// 0.25.0: con qué trabaja el hardware según Android (AAudioStream_getHardware*, Android 14 en
/// adelante): lo que su mezclador le entrega al HAL del dispositivo, no lo que recibe el DAC. Es de
/// cuando se abrió el flujo. Lo que Android no informa es null. Solo se muestra: no decide nada.
#[derive(Clone, Debug, Default, PartialEq, Serialize)]
pub struct InfoHardware {
    pub frecuencia: Option<u32>,
    pub formato: Option<String>,
    pub canales: Option<u32>,
}

/// Lo que se pidió a la salida y lo que (si se sabe) aceptó de verdad
#[derive(Clone, Debug, Default, Serialize)]
pub struct InfoSalida {
    pub backend: String,
    /// Id del dispositivo de salida según AAudio (0 = sin especificar). null si no se puede consultar.
    pub dispositivo_id: Option<i32>,
    pub frecuencia_solicitada: Option<u32>,
    pub frecuencia_aceptada: Option<u32>,
    pub canales_solicitados: Option<u16>,
    pub canales_aceptados: Option<u16>,
    pub formato_solicitado: Option<String>,
    pub formato_aceptado: Option<String>,
    /// Aparte de lo pedido y lo aceptado: lo que usa el hardware (0.25.0)
    pub hardware: InfoHardware,
    /// AAudio: EXCLUSIVO / COMPARTIDO (compartido = pasa por el mezclador de Android)
    pub modo_compartido: Option<String>,
    pub modo_rendimiento: Option<String>,
    pub frames_por_rafaga: Option<i32>,
    pub capacidad_bufer_frames: Option<i32>,
    pub latencia_estimada_ms: Option<f64>,
    /// Frecuencia del mezclador compartido de Android, medida con un flujo de sondeo
    pub frecuencia_mezclador_sondeo: Option<u32>,
    /// Uso y tipo de contenido con que quedó el flujo (AAudio, Android 9+). Siempre se pide MEDIA / MUSICA.
    pub uso: Option<String>,
    pub contenido: Option<String>,
    /// Configuraciones que el backend dice soportar (si las expone)
    pub configuraciones_reportadas: Vec<String>,
    pub notas: Vec<String>,
    /// El flujo de la sesión anterior se reutilizó (misma frecuencia, formato y dispositivo):
    /// no se cerró ni se esperó a que Android liberara la salida
    pub reutilizado: bool,
}

/// Estados del pipeline. Cada uno refleja lo que de verdad está pasando.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
#[repr(u8)]
pub enum EstadoPipeline {
    #[serde(rename = "INACTIVO")] Inactivo = 0,
    #[serde(rename = "INICIALIZANDO")] Inicializando,
    #[serde(rename = "LEYENDO")] Leyendo,
    #[serde(rename = "DECODIFICANDO")] Decodificando,
    #[serde(rename = "PROCESANDO")] Procesando,
    #[serde(rename = "LLENANDO_BUFER")] LlenandoBufer,
    #[serde(rename = "INICIANDO_SALIDA")] IniciandoSalida,
    #[serde(rename = "REPRODUCIENDO")] Reproduciendo,
    #[serde(rename = "EN_PAUSA")] EnPausa,
    #[serde(rename = "VACIANDO")] Vaciando,
    #[serde(rename = "COMPLETADO")] Completado,
    #[serde(rename = "DETENIENDO")] Deteniendo,
    #[serde(rename = "DETENIDO")] Detenido,
    #[serde(rename = "ERROR_RECUPERABLE")] ErrorRecuperable,
    #[serde(rename = "ERROR_FATAL")] ErrorFatal,
}

impl EstadoPipeline {
    pub fn desde_u8(v: u8) -> Self {
        use EstadoPipeline::*;
        [Inactivo, Inicializando, Leyendo, Decodificando, Procesando, LlenandoBufer, IniciandoSalida,
         Reproduciendo, EnPausa, Vaciando, Completado, Deteniendo, Detenido, ErrorRecuperable, ErrorFatal]
            .get(v as usize).copied().unwrap_or(Inactivo)
    }

    pub fn es_final(self) -> bool {
        matches!(self, Self::Completado | Self::Detenido | Self::ErrorFatal)
    }

    /// ¿Es válido pasar de `self` a `hacia`? (los estados finales solo vuelven a INICIALIZANDO)
    pub fn puede_pasar_a(self, hacia: Self) -> bool {
        use EstadoPipeline::*;
        if self == hacia { return true; }
        match self {
            Completado | Detenido | ErrorFatal | Inactivo => matches!(hacia, Inicializando),
            Deteniendo => matches!(hacia, Detenido | ErrorFatal),
            _ => !matches!(hacia, Inactivo),
        }
    }
}

/// Error estructurado del motor
#[derive(Clone, Debug, Serialize)]
pub struct ErrorMotor {
    pub codigo: &'static str,
    pub mensaje: String,
    pub recuperable: bool,
}

impl ErrorMotor {
    pub fn fatal(codigo: &'static str, mensaje: impl Into<String>) -> Self {
        Self { codigo, mensaje: mensaje.into(), recuperable: false }
    }
    pub fn recuperable(codigo: &'static str, mensaje: impl Into<String>) -> Self {
        Self { codigo, mensaje: mensaje.into(), recuperable: true }
    }
}

/// Causa de un error, para decidir qué hacer después (la app salta, reintenta o
/// reabre la salida según esto). Nunca todo es "fatal": cada código cae en una causa.
pub fn categoria_error(codigo: &str) -> &'static str {
    match codigo {
        "CODEC_NO_SOPORTADO" | "FORMATO_NO_RECONOCIDO" | "FRECUENCIA_NO_SOPORTADA" | "VIDEO_SIN_AUDIO" => "CODEC_NO_SOPORTADO",
        "ARCHIVO_CORRUPTO" | "ARCHIVO_INCOMPLETO" | "SIN_PISTA_DE_AUDIO" | "FRECUENCIA_DESCONOCIDA" => "ARCHIVO_CORRUPTO",
        "ERROR_LECTURA" | "DESCRIPTOR_INVALIDO" => "ERROR_LECTURA",
        "ERROR_INICIALIZACION_DECODIFICADOR" => "ERROR_INICIALIZACION_DECODIFICADOR",
        "ERROR_DECODIFICADOR" | "ERROR_DECODIFICACION" | "REMUESTREO_ERROR" => "ERROR_DECODIFICACION",
        c if c.contains("FLUJO") || c.contains("AAUDIO") || c.contains("DISPOSITIVO") || c.contains("ACEPTAD")
            || c.contains("SALIDA") || c.contains("CPAL") => "ERROR_SALIDA_AUDIO",
        _ => "DESCONOCIDO",
    }
}

/// Cómo llegan los canales del archivo a los dos de la salida
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum PoliticaCanales {
    #[serde(rename = "MONO_DUPLICADO")] MonoDuplicado,
    #[serde(rename = "ESTEREO_DIRECTO")] EstereoDirecto,
    #[serde(rename = "DOWNMIX_ITU")] DownmixItu,
}

impl PoliticaCanales {
    pub fn para(canales: usize) -> Self {
        match canales {
            0 | 1 => Self::MonoDuplicado,
            2 => Self::EstereoDirecto,
            _ => Self::DownmixItu,
        }
    }
}

/// f64 en [-1, 1] → entero de 32 bits (escala completa 2^31, satura en los extremos).
/// A 32 bits el error de redondeo queda en ~−186 dBFS: no hace falta dither.
#[inline]
pub fn a_i32(v: f64) -> i32 {
    (v * 2_147_483_648.0).round().clamp(i32::MIN as f64, i32::MAX as f64) as i32
}

/// Conversión final del motor (f64 → entero de 32 bits). Reemplaza `salida`.
/// Devuelve cuántas muestras pasaban de escala completa (se saturaron).
#[cfg(test)]
pub fn cuantizar_i32(entrada: &[f64], salida: &mut Vec<i32>) -> u64 {
    cuantizar_i32_con_pico(entrada, salida).0
}

/// Igual, y además el pico absoluto del bloque medido en f64 (antes de recortar)
pub fn cuantizar_i32_con_pico(entrada: &[f64], salida: &mut Vec<i32>) -> (u64, f64) {
    let (s, p, _) = cuantizar_i32_con_nivel(entrada, salida);
    (s, p)
}

/// Igual, y además la suma de cuadrados del bloque (para el nivel RMS, bloque 6)
pub fn cuantizar_i32_con_nivel(entrada: &[f64], salida: &mut Vec<i32>) -> (u64, f64, f64) {
    salida.clear();
    salida.reserve(entrada.len());
    let mut saturadas = 0u64;
    let mut pico = 0f64;
    let mut cuadrados = 0f64;
    for &v in entrada {
        let a = v.abs();
        if a > pico {
            pico = a;
        }
        if a > 1.0 {
            saturadas += 1;
        }
        cuadrados += v * v;
        salida.push(a_i32(v));
    }
    (saturadas, pico, cuadrados)
}

/// 0.15.0 #4: conversión final a float de 32 bits (salida AAudio PCM_FLOAT, sin dither). El
/// búfer lleva i32: aquí van los BITS del f32 (`f32::to_bits`), que el callback reinterpreta.
/// No se recorta: el float admite pasar de escala completa y Android decide (se cuentan igual).
pub fn cuantizar_f32_con_nivel(entrada: &[f64], salida: &mut Vec<i32>) -> (u64, f64, f64) {
    salida.clear();
    salida.reserve(entrada.len());
    let mut saturadas = 0u64;
    let mut pico = 0f64;
    let mut cuadrados = 0f64;
    for &v in entrada {
        let a = v.abs();
        if a > pico {
            pico = a;
        }
        if a > 1.0 {
            saturadas += 1;
        }
        cuadrados += v * v;
        salida.push((v as f32).to_bits() as i32);
    }
    (saturadas, pico, cuadrados)
}

/// Dither TPDF para pasar a 16 bits (perfil eficiente): ruido triangular de ±1 LSB (dos
/// uniformes de ±½ LSB), de modo que el error de cuantización no depende de la señal (sin
/// distorsión en señales bajas, solo un piso de ruido plano ~−98 dBFS). Generador xorshift:
/// sin memoria nueva ni candados.
#[derive(Clone)]
pub struct DitherTpdf {
    estado: u64,
}

impl Default for DitherTpdf {
    fn default() -> Self { Self { estado: 0x9E37_79B9_7F4A_7C15 } }
}

impl DitherTpdf {
    #[inline]
    fn uniforme(&mut self) -> f64 {
        let mut x = self.estado;
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.estado = x;
        // [−½, ½)
        (x >> 11) as f64 / (1u64 << 53) as f64 - 0.5
    }

    /// Ruido TPDF en LSB: [−1, 1)
    #[inline]
    pub fn ruido(&mut self) -> f64 {
        self.uniforme() + self.uniforme()
    }
}

/// Como cuantizar_i32_con_nivel, pero a 16 bits con dither TPDF: cada valor queda en la
/// rejilla de 16 bits (múltiplo de 65536 en el entero de 32 que lleva el búfer), así la
/// salida de 16 bits es exacta. El nivel (pico, RMS, saturadas) se mide antes del dither.
pub fn cuantizar_i16_tpdf_con_nivel(entrada: &[f64], salida: &mut Vec<i32>, dither: &mut DitherTpdf) -> (u64, f64, f64) {
    salida.clear();
    salida.reserve(entrada.len());
    let mut saturadas = 0u64;
    let mut pico = 0f64;
    let mut cuadrados = 0f64;
    for &v in entrada {
        let a = v.abs();
        if a > pico {
            pico = a;
        }
        if a > 1.0 {
            saturadas += 1;
        }
        cuadrados += v * v;
        let q = (v * 32_768.0 + dither.ruido()).round().clamp(-32_768.0, 32_767.0) as i32;
        salida.push(q << 16);
    }
    (saturadas, pico, cuadrados)
}

/// Convierte muestras entrelazadas de `canales` canales a estéreo entrelazado
/// según la política. Reusa `salida` (sin asignar si ya tiene capacidad).
pub fn a_estereo(entrada: &[f64], canales: usize, salida: &mut Vec<f64>) -> PoliticaCanales {
    let politica = PoliticaCanales::para(canales);
    if canales > 2 {
        // Sin distribución conocida: la habitual de WAV para esa cantidad de canales
        Downmix::para(&posiciones_por_cantidad(canales)).aplicar(entrada, salida);
        return politica;
    }
    salida.clear();
    let c = canales.max(1);
    for cuadro in entrada.chunks_exact(c) {
        let izq = cuadro[0];
        let der = if c > 1 { cuadro[1] } else { cuadro[0] };
        salida.push(izq);
        salida.push(der);
    }
    politica
}

// ---------- Downmix multicanal a estéreo (bloque 5a) ----------
//
// Coeficientes ITU-R BS.775: frontales 1, centro y envolventes −3 dB (√½) a su lado,
// centro trasero −6 dB a cada lado, LFE descartado. Se normaliza para que la suma de
// coeficientes de un lado no pase de 1: nunca satura (5.1 → −7.66 dB).
// Las posiciones son los bits de `symphonia::core::audio::Position`, en el orden de
// los canales del bloque (de menor a mayor).

pub const FL: u64 = 1 << 0;
pub const FR: u64 = 1 << 1;
pub const FC: u64 = 1 << 2;
pub const LFE: u64 = 1 << 3;
pub const BL: u64 = 1 << 4;
pub const BR: u64 = 1 << 5;
pub const FLC: u64 = 1 << 6;
pub const FRC: u64 = 1 << 7;
pub const BC: u64 = 1 << 8;
pub const SL: u64 = 1 << 9;
pub const SR: u64 = 1 << 10;

/// Distribución habitual de WAV (WAVEFORMATEXTENSIBLE) para `n` canales
pub fn posiciones_por_cantidad(n: usize) -> Vec<u64> {
    match n {
        1 => vec![FC],
        2 => vec![FL, FR],
        3 => vec![FL, FR, FC],
        4 => vec![FL, FR, BL, BR],
        5 => vec![FL, FR, FC, BL, BR],
        6 => vec![FL, FR, FC, LFE, BL, BR],
        7 => vec![FL, FR, FC, LFE, BC, SL, SR],
        8 => vec![FL, FR, FC, LFE, BL, BR, SL, SR],
        n => (0..n).map(|i| 1u64 << (32 + i.min(31))).collect(), // sin posición conocida
    }
}

/// Los bits de una máscara, de menor a mayor (orden de los canales)
pub fn posiciones_de_mascara(mascara: u64) -> Vec<u64> {
    (0..64).map(|i| 1u64 << i).filter(|b| mascara & b != 0).collect()
}

pub fn nombre_posicion(p: u64) -> &'static str {
    match p {
        FL => "FL", FR => "FR", FC => "FC", LFE => "LFE", BL => "BL", BR => "BR",
        FLC => "FLC", FRC => "FRC", BC => "BC", SL => "SL", SR => "SR",
        _ => "?",
    }
}

/// «5.1», «7.1», «4.0»… según las posiciones
pub fn nombre_distribucion(pos: &[u64]) -> String {
    let lfe = pos.iter().filter(|&&p| p == LFE).count();
    format!("{}.{}", pos.len() - lfe, lfe)
}

pub struct Downmix {
    izq: Vec<f64>,
    der: Vec<f64>,
    pub normalizacion_db: f64,
    pub descripcion: String,
}

impl Downmix {
    pub fn para(pos: &[u64]) -> Self {
        let r = std::f64::consts::FRAC_1_SQRT_2;
        let (mut izq, mut der) = (Vec::with_capacity(pos.len()), Vec::with_capacity(pos.len()));
        let mut ignoradas = 0;
        for &p in pos {
            let (l, d) = match p {
                FL => (1.0, 0.0),
                FR => (0.0, 1.0),
                FC => (r, r),
                LFE => (0.0, 0.0),
                BL | SL | FLC => (r, 0.0),
                BR | SR | FRC => (0.0, r),
                BC => (0.5, 0.5),
                _ => { ignoradas += 1; (0.0, 0.0) }
            };
            izq.push(l);
            der.push(d);
        }
        let suma = izq.iter().sum::<f64>().max(der.iter().sum::<f64>());
        let norma = if suma > 1.0 { 1.0 / suma } else { 1.0 };
        for c in izq.iter_mut().chain(der.iter_mut()) {
            *c *= norma;
        }
        let normalizacion_db = 20.0 * norma.log10();
        let nombres: Vec<&str> = pos.iter().map(|&p| nombre_posicion(p)).collect();
        let descripcion = format!(
            "{} ({}) → estéreo: downmix ITU-R BS.775 en f64 (centro y envolventes −3 dB{}), normalizado {} dB{}",
            nombre_distribucion(pos), nombres.join(" "),
            if pos.contains(&LFE) { ", LFE descartado" } else { "" },
            format!("{normalizacion_db:.2}").replace('-', "−"),
            if ignoradas > 0 { format!("; {ignoradas} canales sin posición conocida no se mezclan") } else { String::new() },
        );
        Self { izq, der, normalizacion_db, descripcion }
    }

    pub fn canales(&self) -> usize {
        self.izq.len()
    }

    /// Entrelazado de `izq.len()` canales → estéreo entrelazado. Reusa `salida`.
    pub fn aplicar(&self, entrada: &[f64], salida: &mut Vec<f64>) {
        salida.clear();
        let c = self.izq.len().max(1);
        for cuadro in entrada.chunks_exact(c) {
            let (mut l, mut r) = (0.0, 0.0);
            for ((x, a), b) in cuadro.iter().zip(&self.izq).zip(&self.der) {
                l += x * a;
                r += x * b;
            }
            salida.push(l);
            salida.push(r);
        }
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    #[test]
    fn cada_error_cae_en_una_causa() {
        assert_eq!(categoria_error("CODEC_NO_SOPORTADO"), "CODEC_NO_SOPORTADO");
        assert_eq!(categoria_error("FORMATO_NO_RECONOCIDO"), "CODEC_NO_SOPORTADO");
        assert_eq!(categoria_error("ARCHIVO_INCOMPLETO"), "ARCHIVO_CORRUPTO");
        assert_eq!(categoria_error("ERROR_LECTURA"), "ERROR_LECTURA");
        assert_eq!(categoria_error("ERROR_INICIALIZACION_DECODIFICADOR"), "ERROR_INICIALIZACION_DECODIFICADOR");
        assert_eq!(categoria_error("ERROR_DECODIFICADOR"), "ERROR_DECODIFICACION");
        assert_eq!(categoria_error("AAUDIO_FLUJO_NO_ABIERTO"), "ERROR_SALIDA_AUDIO");
    }

    #[test]
    fn frames_y_bytes_de_un_bloque() {
        let m = [0.0f64; 8];
        let b = BloqueAudio { muestras: &m, canales: 2, formato: FormatoMuestra::F32, posicion_frames: 0, discontinuidad: false };
        assert_eq!(b.frames(), 4);
        assert_eq!(b.bytes(), 32);
    }

    #[test]
    fn politica_de_canales() {
        let mut s = Vec::new();
        assert_eq!(a_estereo(&[0.5, 0.25], 1, &mut s), PoliticaCanales::MonoDuplicado);
        assert_eq!(s, vec![0.5, 0.5, 0.25, 0.25]);
        assert_eq!(a_estereo(&[0.1, 0.2, 0.3, 0.4], 2, &mut s), PoliticaCanales::EstereoDirecto);
        assert_eq!(s, vec![0.1, 0.2, 0.3, 0.4]);
        // 5.1 (FL FR FC LFE BL BR): downmix ITU normalizado (bloque 5a)
        assert_eq!(a_estereo(&[1.0, 2.0, 3.0, 4.0, 5.0, 6.0], 6, &mut s), PoliticaCanales::DownmixItu);
        let (n, r) = (1.0 + std::f64::consts::SQRT_2, std::f64::consts::FRAC_1_SQRT_2);
        assert!((s[0] - (1.0 + 3.0 * r + 5.0 * r) / n).abs() < 1e-12);
        assert!((s[1] - (2.0 + 3.0 * r + 6.0 * r) / n).abs() < 1e-12);
    }

    #[test]
    fn transiciones_de_estado() {
        use EstadoPipeline::*;
        assert!(Inactivo.puede_pasar_a(Inicializando));
        assert!(!Inactivo.puede_pasar_a(Reproduciendo));
        assert!(Reproduciendo.puede_pasar_a(EnPausa));
        assert!(EnPausa.puede_pasar_a(Reproduciendo));
        assert!(!Completado.puede_pasar_a(Reproduciendo));
        assert!(Deteniendo.puede_pasar_a(Detenido));
        assert!(!Deteniendo.puede_pasar_a(Reproduciendo));
        for v in 0..15u8 {
            assert_eq!(EstadoPipeline::desde_u8(v) as u8, v);
        }
    }

    #[test]
    fn distribucion_desconocida_no_es_cero() {
        assert_eq!(DistribucionCanales::desde_cantidad(None), DistribucionCanales::Desconocida);
        assert_eq!(DistribucionCanales::desde_cantidad(Some(6)), DistribucionCanales::Multicanal(6));
    }

    #[test]
    fn cuantizacion_a_32_bits_escala_redondea_y_satura() {
        let mut v = Vec::new();
        assert_eq!(cuantizar_i32_con_pico(&[0.1, -0.75, 0.5], &mut v), (0, 0.75));
        assert_eq!(cuantizar_i32_con_pico(&[1.2, -1.0], &mut v), (1, 1.2));
        assert_eq!(a_i32(0.0), 0);
        assert_eq!(a_i32(0.5), 1 << 30);
        assert_eq!(a_i32(-0.5), -(1 << 30));
        assert_eq!(a_i32(1.0), i32::MAX);
        assert_eq!(a_i32(-1.0), i32::MIN);
        // 16 y 24 bits pasan exactos: un valor de 16 bits ocupa los 16 bits altos
        assert_eq!(a_i32(12_345.0 / 32_768.0), 12_345 << 16);
        assert_eq!(a_i32(-4_000_000.0 / 8_388_608.0), -4_000_000 << 8);
        let mut s = Vec::new();
        assert_eq!(cuantizar_i32(&[0.25, 1.5, -2.0, -1.0], &mut s), 2);
        assert_eq!(s, vec![1 << 29, i32::MAX, i32::MIN, i32::MIN]);
    }
}

#[cfg(test)]
mod pruebas_downmix {
    use super::*;

    #[test]
    fn coeficientes_itu_normalizados() {
        let d = Downmix::para(&[FL, FR, FC, LFE, BL, BR]);
        let n = 1.0 + std::f64::consts::SQRT_2;
        let mut s = Vec::new();
        // Solo el frontal izquierdo
        d.aplicar(&[1.0, 0.0, 0.0, 0.0, 0.0, 0.0], &mut s);
        assert!((s[0] - 1.0 / n).abs() < 1e-12 && s[1] == 0.0);
        // Centro: −3 dB a cada lado
        d.aplicar(&[0.0, 0.0, 1.0, 0.0, 0.0, 0.0], &mut s);
        assert!((s[0] - std::f64::consts::FRAC_1_SQRT_2 / n).abs() < 1e-12 && s[0] == s[1]);
        // LFE descartado
        d.aplicar(&[0.0, 0.0, 0.0, 1.0, 0.0, 0.0], &mut s);
        assert_eq!(s, vec![0.0, 0.0]);
        // Todo a escala completa con la misma fase: nunca pasa de 1
        d.aplicar(&[1.0; 6], &mut s);
        assert!(s[0] <= 1.0 + 1e-12 && s[1] <= 1.0 + 1e-12);
        assert!((d.normalizacion_db + 7.6555).abs() < 1e-3);
        assert_eq!(nombre_distribucion(&[FL, FR, FC, LFE, BL, BR]), "5.1");
        assert_eq!(nombre_distribucion(&posiciones_por_cantidad(8)), "7.1");
        // Cuadrafónico: sin centro, normalizado por 1 + √½
        let q = Downmix::para(&posiciones_por_cantidad(4));
        assert!((q.normalizacion_db - 20.0 * (1.0 / (1.0 + std::f64::consts::FRAC_1_SQRT_2)).log10()).abs() < 1e-9);
    }
}

#[cfg(test)]
mod pruebas_dither {
    use super::*;

    /// TPDF: todo queda en la rejilla de 16 bits; el promedio sigue a la señal aunque esté por
    /// debajo de 1 LSB (sin dither se perdería) y el error tiene la varianza de TPDF (¼ LSB²)
    #[test]
    fn dither_tpdf_a_16_bits() {
        let mut d = DitherTpdf::default();
        let lsb = 1.0 / 32_768.0;
        let x = vec![0.3 * lsb; 200_000];
        let mut y = Vec::new();
        cuantizar_i16_tpdf_con_nivel(&x, &mut y, &mut d);
        assert!(y.iter().all(|v| v % 65_536 == 0), "en la rejilla de 16 bits");
        let q: Vec<f64> = y.iter().map(|v| (*v >> 16) as f64).collect();
        let media = q.iter().sum::<f64>() / q.len() as f64;
        assert!((media - 0.3).abs() < 0.01, "media {media} (sin dither sería 0)");
        let var = q.iter().map(|v| (v - 0.3).powi(2)).sum::<f64>() / q.len() as f64;
        assert!((var - 0.25).abs() < 0.02, "varianza {var} LSB²");
        assert!(q.iter().all(|v| (-1.0..=2.0).contains(v)), "a lo más ±1 LSB de ruido");
        // Satura sin desbordar
        cuantizar_i16_tpdf_con_nivel(&[1.5, -1.5], &mut y, &mut d);
        assert_eq!(y, vec![32_767 << 16, -32_768 << 16]);
    }
}
