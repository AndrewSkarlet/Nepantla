//! ReplayGain (0.12.0, bloque 4): etiquetas, decisión de la ganancia y su aplicación.
//!
//! Etiquetas que se leen (nunca se escribe en los archivos del usuario):
//! - **FLAC / Ogg Vorbis** (comentarios Vorbis), **MP3** (ID3v2 `TXXX` y APEv2) y **M4A**
//!   (átomos libres `----:com.apple.iTunes:replaygain_*`): Symphonia ya las traduce a
//!   `StandardTag::ReplayGain*`.
//! - **Ogg Opus**: `R128_TRACK_GAIN` / `R128_ALBUM_GAIN` (Q7.8 en dB, referencia −23 LUFS).
//! - **WAV** con bloque `id3 `: Symphonia no lo expone; se lee aquí con un lector mínimo
//!   (solo etiquetas, sin tocar el audio).
//!
//! La ganancia se aplica en f64 en Core, antes del margen y del remuestreo. Con el pico
//! conocido (etiqueta o análisis) se limita para que no pase de 0 dBFS.

use std::io::{Read, Seek, SeekFrom};

use serde::{Deserialize, Serialize};
use symphonia::core::meta::{RawValue, StandardTag, Tag};

/// Referencia de ReplayGain 2.0 (las etiquetas REPLAYGAIN_* están calculadas para ella)
pub const REFERENCIA_RG2_LUFS: f64 = -18.0;
/// Referencia de las etiquetas R128_* de Opus (EBU R128)
pub const REFERENCIA_R128_LUFS: f64 = -23.0;
/// Límites razonables de ganancia (una etiqueta absurda no debe volar los oídos)
pub const GANANCIA_MIN_DB: f64 = -30.0;
pub const GANANCIA_MAX_DB: f64 = 20.0;
/// Un pico de etiqueta mayor que esto (+6 dBFS) no es un pico: hay programas que escriben la muestra
/// entera (32767) o un porcentaje (98.5)
const PICO_MAXIMO: f64 = 2.0;

/// Lo que traen las etiquetas del archivo (dB relativos a la referencia de cada formato)
#[derive(Clone, Debug, Default, PartialEq, Serialize)]
pub struct EtiquetasRg {
    pub pista_db: Option<f64>,
    pub pista_pico: Option<f64>,
    pub album_db: Option<f64>,
    pub album_pico: Option<f64>,
    /// Referencia de esas ganancias: −18 LUFS (REPLAYGAIN_*) o −23 LUFS (R128_* de Opus)
    pub referencia_lufs: f64,
    /// Dónde se encontraron: "Vorbis / ID3v2 / MP4 (estándar)", "Opus R128", "APEv2", "WAV id3"
    pub fuente: Option<String>,
}

impl EtiquetasRg {
    pub fn vacias() -> Self {
        Self { referencia_lufs: REFERENCIA_RG2_LUFS, ..Default::default() }
    }

    pub fn hay(&self) -> bool {
        self.pista_db.is_some() || self.album_db.is_some()
    }

    /// Completa lo que falte con `otras` (p. ej. el lector propio de APE/WAV)
    fn completar(&mut self, otras: EtiquetasRg) {
        if !self.hay() && otras.hay() {
            *self = otras;
        }
    }
}

/// La coma decimal («-6,20 dB», «0,98») pasa a punto
fn con_punto(v: &str) -> String {
    let v = v.trim();
    if v.contains('.') { v.to_string() } else { v.replace(',', ".") }
}

/// "−6.20 dB", "-6,2", "+1.5 dB" → dB
pub fn texto_a_db(v: &str) -> Option<f64> {
    let limpio = con_punto(v).replace('−', "-");
    let numero = limpio.trim_end_matches(|c: char| c.is_ascii_alphabetic() || c.is_whitespace());
    numero.trim().parse::<f64>().ok().filter(|x| x.is_finite())
}

/// "0.988", "0,988" → pico lineal (1.0 = escala completa). Uno absurdo cuenta como si no viniera
pub fn texto_a_pico(v: &str) -> Option<f64> {
    con_punto(v).parse::<f64>().ok().filter(|x| *x > 0.0 && *x <= PICO_MAXIMO)
}

/// R128_*_GAIN: entero Q7.8 (dB × 256)
pub fn r128_a_db(v: &str) -> Option<f64> {
    v.trim().parse::<i32>().ok().map(|q| q as f64 / 256.0)
}

fn texto(v: &RawValue) -> String {
    match v {
        RawValue::String(s) => s.as_str().to_string(),
        RawValue::StringList(l) => l.first().cloned().unwrap_or_default(),
        RawValue::Float(f) => f.to_string(),
        RawValue::SignedInt(n) => n.to_string(),
        RawValue::UnsignedInt(n) => n.to_string(),
        _ => String::new(),
    }
}

/// Las etiquetas de Symphonia (todas las revisiones) → ReplayGain
pub fn de_etiquetas<'a>(tags: impl Iterator<Item = &'a Tag>) -> EtiquetasRg {
    let mut rg = EtiquetasRg::vacias();
    let mut r128 = EtiquetasRg { referencia_lufs: REFERENCIA_R128_LUFS, ..Default::default() };
    for t in tags {
        match &t.std {
            Some(StandardTag::ReplayGainTrackGain(v)) => rg.pista_db = rg.pista_db.or(texto_a_db(v)),
            Some(StandardTag::ReplayGainTrackPeak(v)) => rg.pista_pico = rg.pista_pico.or(texto_a_pico(v)),
            Some(StandardTag::ReplayGainAlbumGain(v)) => rg.album_db = rg.album_db.or(texto_a_db(v)),
            Some(StandardTag::ReplayGainAlbumPeak(v)) => rg.album_pico = rg.album_pico.or(texto_a_pico(v)),
            _ => {
                let clave = t.raw.key.trim().to_ascii_uppercase();
                let valor = texto(&t.raw.value);
                match clave.as_str() {
                    "R128_TRACK_GAIN" => r128.pista_db = r128.pista_db.or(r128_a_db(&valor)),
                    "R128_ALBUM_GAIN" => r128.album_db = r128.album_db.or(r128_a_db(&valor)),
                    _ => {}
                }
            }
        }
    }
    if rg.hay() {
        rg.fuente = Some("Etiquetas REPLAYGAIN (Vorbis / ID3v2 / APEv2 / MP4)".into());
        rg
    } else if r128.hay() {
        // R128 no trae picos: si el archivo tiene REPLAYGAIN_*_PEAK (sin sus ganancias), se usan
        // para que la ganancia no pase de 0 dBFS
        r128.pista_pico = rg.pista_pico;
        r128.album_pico = rg.album_pico;
        r128.fuente = Some(if r128.pista_pico.is_some() || r128.album_pico.is_some() {
            "Opus R128_TRACK_GAIN / R128_ALBUM_GAIN (picos de REPLAYGAIN_*_PEAK)"
        } else {
            "Opus R128_TRACK_GAIN / R128_ALBUM_GAIN"
        }.into());
        r128
    } else {
        EtiquetasRg::vacias()
    }
}

/// Pares clave/valor (APEv2, ID3 TXXX) → ReplayGain
pub(crate) fn de_pares(pares: &[(String, String)], fuente: &str) -> EtiquetasRg {
    let mut rg = EtiquetasRg::vacias();
    for (k, v) in pares {
        match k.trim().to_ascii_uppercase().as_str() {
            "REPLAYGAIN_TRACK_GAIN" => rg.pista_db = rg.pista_db.or(texto_a_db(v)),
            "REPLAYGAIN_TRACK_PEAK" => rg.pista_pico = rg.pista_pico.or(texto_a_pico(v)),
            "REPLAYGAIN_ALBUM_GAIN" => rg.album_db = rg.album_db.or(texto_a_db(v)),
            "REPLAYGAIN_ALBUM_PEAK" => rg.album_pico = rg.album_pico.or(texto_a_pico(v)),
            _ => {}
        }
    }
    if rg.hay() {
        rg.fuente = Some(fuente.into());
    }
    rg
}

// ---------- Lector mínimo de etiquetas que Symphonia no expone ----------

/// Antes de abrir el contenedor, lo que Symphonia no expone o no lee:
/// - WAV: el bloque `id3 ` (TXXX)
/// - APE, WavPack y Musepack: APEv2 al final del archivo (bloque 5a)
/// - DSF: el ID3v2 al que apunta su cabecera; DFF: el bloque «ID3 »
///
/// Deja la posición al inicio. Solo lee etiquetas (nunca escribe).
pub fn leer_extra<R: Read + Seek + ?Sized>(f: &mut R, extension: &str) -> EtiquetasRg {
    let ext = extension.to_ascii_lowercase();
    let mut firma = [0u8; 16];
    let _ = f.seek(SeekFrom::Start(0));
    let leida = f.read_exact(&mut firma).is_ok();
    let r = if leida && &firma[..4] == b"DSD " {
        leer_dsf_id3(f).map(|p| de_pares(&p, "DSF ID3v2 (TXXX)"))
    } else if leida && &firma[..4] == b"FRM8" && &firma[12..16] == b"DSD " {
        leer_dff_id3(f).map(|p| de_pares(&p, "DFF ID3 (TXXX)"))
    } else if leida && (&firma[..4] == b"MAC " || &firma[..4] == b"wvpk" || &firma[..4] == b"MPCK" || &firma[..3] == b"MP+") {
        // Por su firma: con un URI de MediaStore puede no haber extensión (revisión del motor)
        leer_apev2(f).map(|p| de_pares(&p, "APEv2 (Monkey's Audio / WavPack / Musepack)"))
    } else if leida && &firma[..4] == b"RIFF" && &firma[8..12] == b"WAVE" {
        leer_wav_id3(f).map(|p| de_pares(&p, "WAV id3 (TXXX)"))
    } else {
        match ext.as_str() {
            "wav" | "wave" => leer_wav_id3(f).map(|p| de_pares(&p, "WAV id3 (TXXX)")),
            "ape" | "wv" | "mpc" => leer_apev2(f).map(|p| de_pares(&p, "APEv2 (Monkey's Audio / WavPack / Musepack)")),
            _ => None,
        }
    };
    let _ = f.seek(SeekFrom::Start(0));
    r.unwrap_or_else(EtiquetasRg::vacias)
}

/// APEv2 al final (también con un ID3v1 detrás): pares clave / valor de texto
fn leer_apev2<R: Read + Seek + ?Sized>(f: &mut R) -> Option<Vec<(String, String)>> {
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
        let tamano = u32le(&pie[12..16]) as u64; // ítems + pie
        let cuantos = u32le(&pie[16..20]);
        if tamano < 32 || tamano > fin {
            return None;
        }
        // Ítem por ítem, sin leer los que no son texto corto: una portada pesa varios MB
        let fin_items = fin - 32;
        let mut pos = fin - tamano;
        let mut pares = Vec::new();
        for _ in 0..cuantos.min(1000) {
            // Largo del valor, banderas y la clave (255 bytes como mucho) con su 0
            let mut cab = [0u8; 8 + 256];
            let n = (fin_items.saturating_sub(pos)).min(cab.len() as u64) as usize;
            if n < 8 {
                break;
            }
            f.seek(SeekFrom::Start(pos)).ok()?;
            f.read_exact(&mut cab[..n]).ok()?;
            let tam_valor = u32le(&cab[..4]) as u64;
            let banderas = u32le(&cab[4..8]);
            let largo_clave = cab[8..n].iter().position(|&b| b == 0)?;
            pos += 8 + largo_clave as u64 + 1;
            if pos + tam_valor > fin_items {
                break;
            }
            // Solo texto UTF-8 (bits 1-2 de las banderas en 0)
            if banderas & 0x6 == 0 && tam_valor <= TEXTO_MAX {
                let mut valor = vec![0u8; tam_valor as usize];
                f.seek(SeekFrom::Start(pos)).ok()?;
                f.read_exact(&mut valor).ok()?;
                pares.push((String::from_utf8_lossy(&cab[8..8 + largo_clave]).into_owned(), String::from_utf8_lossy(&valor).trim_end_matches('\0').to_string()));
            }
            pos += tam_valor;
        }
        return Some(pares);
    }
    None
}

/// Los TXXX de la etiqueta ID3v2.3 / v2.4 que empieza en `pos`. Va de marco en marco sin leer los demás:
/// con una portada, la etiqueta pesa varios MB
fn leer_id3_en<R: Read + Seek + ?Sized>(f: &mut R, pos: u64, limite: Option<u64>) -> Option<Vec<(String, String)>> {
    let mut cab = [0u8; 10];
    f.seek(SeekFrom::Start(pos)).ok()?;
    f.read_exact(&mut cab).ok()?;
    if &cab[..3] != b"ID3" {
        return None;
    }
    let version = cab[3];
    let sincro = |b: &[u8]| ((b[0] as u64 & 0x7f) << 21) | ((b[1] as u64 & 0x7f) << 14) | ((b[2] as u64 & 0x7f) << 7) | (b[3] as u64 & 0x7f);
    let tam = sincro(&cab[6..10]);
    let tam = limite.map(|l| tam.min(l.saturating_sub(10))).unwrap_or(tam);
    let fin = pos.checked_add(10)?.checked_add(tam)?;
    let mut i = pos + 10;
    let mut pares = Vec::new();
    for _ in 0..MARCOS_MAX {
        if i + 10 > fin {
            break;
        }
        let mut marco = [0u8; 10];
        f.seek(SeekFrom::Start(i)).ok()?;
        if f.read_exact(&mut marco).is_err() || marco[0] == 0 {
            break;
        }
        let tamano = if version >= 4 { sincro(&marco[4..8]) } else { u32::from_be_bytes([marco[4], marco[5], marco[6], marco[7]]) as u64 };
        let largo = tamano.min(fin - i - 10);
        if &marco[..4] == b"TXXX" && (1..=TEXTO_MAX).contains(&largo) {
            let mut datos = vec![0u8; largo as usize];
            if f.read_exact(&mut datos).is_err() {
                break;
            }
            pares.extend(texto_txxx(&datos));
        }
        i += 10 + tamano;
    }
    Some(pares)
}

/// Un texto más largo que esto no es ReplayGain: no se lee
const TEXTO_MAX: u64 = 64 << 10;
/// Tope de marcos de una etiqueta ID3 (una hostil podría traer millones vacíos)
const MARCOS_MAX: usize = 4096;

/// DSF: la cabecera «DSD » dice dónde está el ID3v2 (0 = sin etiquetas)
fn leer_dsf_id3<R: Read + Seek + ?Sized>(f: &mut R) -> Option<Vec<(String, String)>> {
    let mut b = [0u8; 8];
    f.seek(SeekFrom::Start(20)).ok()?;
    f.read_exact(&mut b).ok()?;
    let pos = u64::from_le_bytes(b);
    if pos == 0 { None } else { leer_id3_en(f, pos, None) }
}

/// DFF: el bloque «ID3 » (no es del estándar, pero lo usan los programas de etiquetas)
fn leer_dff_id3<R: Read + Seek + ?Sized>(f: &mut R) -> Option<Vec<(String, String)>> {
    let mut b = [0u8; 12];
    f.seek(SeekFrom::Start(4)).ok()?;
    f.read_exact(&mut b[..8]).ok()?;
    // Sumas comprobadas: un tamaño hostil no desborda (en debug sería un pánico)
    let fin = 12u64.checked_add(u64::from_be_bytes([b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7]]))?;
    let mut pos = 16u64;
    for _ in 0..crate::dsd::MAX_BLOQUES_DFF {
        if pos.checked_add(12)? > fin {
            return None;
        }
        f.seek(SeekFrom::Start(pos)).ok()?;
        f.read_exact(&mut b).ok()?;
        let tam = u64::from_be_bytes([b[4], b[5], b[6], b[7], b[8], b[9], b[10], b[11]]);
        if &b[..4] == b"ID3 " {
            return leer_id3_en(f, pos + 12, Some(tam));
        }
        pos = pos.checked_add(12)?.checked_add(tam)?.checked_add(tam & 1)?;
    }
    None
}

/// Completa las etiquetas del contenedor con las del lector propio
pub fn combinar(mut contenedor: EtiquetasRg, extra: EtiquetasRg) -> EtiquetasRg {
    contenedor.completar(extra);
    contenedor
}

fn u32le(b: &[u8]) -> u32 {
    u32::from_le_bytes([b[0], b[1], b[2], b[3]])
}

/// WAV: busca el bloque "id3 " / "ID3 " del RIFF y lee sus TXXX
fn leer_wav_id3<R: Read + Seek + ?Sized>(f: &mut R) -> Option<Vec<(String, String)>> {
    f.seek(SeekFrom::Start(0)).ok()?;
    let mut cab = [0u8; 12];
    f.read_exact(&mut cab).ok()?;
    if &cab[..4] != b"RIFF" || &cab[8..12] != b"WAVE" {
        return None;
    }
    let mut pos = 12u64;
    for _ in 0..64 {
        let mut c = [0u8; 8];
        f.seek(SeekFrom::Start(pos)).ok()?;
        if f.read_exact(&mut c).is_err() {
            return None;
        }
        let tamano = u32le(&c[4..8]) as u64;
        if c[..4].eq_ignore_ascii_case(b"id3 ") {
            return leer_id3_en(f, pos + 8, Some(tamano));
        }
        pos += 8 + tamano + (tamano & 1);
    }
    None
}

/// Marcos TXXX de una etiqueta ID3v2.3 / v2.4 completa
#[cfg(test)]
fn txxx_de_id3(d: &[u8]) -> Vec<(String, String)> {
    leer_id3_en(&mut std::io::Cursor::new(d), 0, None).unwrap_or_default()
}

fn texto_txxx(m: &[u8]) -> Option<(String, String)> {
    let codificacion = *m.first()?;
    let cuerpo = &m[1..];
    let partes: Vec<String> = match codificacion {
        // ISO-8859-1 o UTF-8: separado por 0
        0 | 3 => cuerpo.split(|&b| b == 0).map(|p| String::from_utf8_lossy(p).to_string()).collect(),
        // UTF-16, separado por 00 00 alineado. Codificación 2: big endian sin BOM. Codificación 1:
        // cada cadena trae su BOM (FE FF = big endian, FF FE = little endian); el BOM se quita
        _ => {
            let pares: Vec<[u8; 2]> = cuerpo.chunks_exact(2).map(|c| [c[0], c[1]]).collect();
            pares.split(|p| *p == [0, 0]).map(|cadena| {
                let (big_endian, texto) = match cadena.first() {
                    Some([0xFE, 0xFF]) => (true, &cadena[1..]),
                    Some([0xFF, 0xFE]) => (false, &cadena[1..]),
                    _ => (codificacion == 2, cadena),
                };
                let unidades: Vec<u16> = texto.iter()
                    .map(|p| if big_endian { u16::from_be_bytes(*p) } else { u16::from_le_bytes(*p) })
                    .collect();
                String::from_utf16_lossy(&unidades)
            }).collect()
        }
    };
    let mut it = partes.into_iter().filter(|p| !p.is_empty());
    Some((it.next()?, it.next().unwrap_or_default()))
}

// ---------- Decisión de la ganancia ----------

#[derive(Clone, Copy, Debug, PartialEq, Eq, Default, Serialize, Deserialize)]
pub enum ModoRg {
    /// Álbum, con respaldo a pista (predeterminado)
    #[default]
    #[serde(rename = "ALBUM")] Album,
    #[serde(rename = "PISTA")] Pista,
    #[serde(rename = "APAGADO")] Apagado,
}

/// Sonoridad medida con EBU R128 por la app (análisis guardado en su base de datos)
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Analisis {
    pub pista_lufs: f64,
    #[serde(default)]
    pub pista_pico: Option<f64>,
    #[serde(default)]
    pub album_lufs: Option<f64>,
    #[serde(default)]
    pub album_pico: Option<f64>,
}

/// Lo que manda la app por pista: ajustes y, si hay, el análisis guardado
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct PeticionGanancia {
    #[serde(default)]
    pub modo: ModoRg,
    #[serde(default)]
    pub preamp_db: f64,
    #[serde(default = "referencia_por_defecto")]
    pub referencia_lufs: f64,
    #[serde(default)]
    pub analisis: Option<Analisis>,
    /// Margen antes de remuestrear (corrección 3 de 0.12.0): 0..−9 dB, −3 por defecto
    #[serde(default = "margen_por_defecto")]
    pub margen_db: f64,
    /// Limitador suave con anticipación después del remuestreo (en lugar de recortar)
    #[serde(default = "si")]
    pub limitador: bool,
    /// Memoria del preamp adaptativo del ecualizador (0.13.0): lo que la app recuerda para esta
    /// canción con el perfil `eq_perfil` (dB ≤ 0). Core lo usa solo si `eq_perfil` es el hash del
    /// perfil que tiene aplicado (`ecualizador::hash_perfil`)
    #[serde(default)]
    pub eq_adaptativo_db: Option<f64>,
    #[serde(default)]
    pub eq_perfil: Option<String>,
    /// 0.16.0 #4B: el ecualizador de ESTA pista. Ausente (None) = el global de siempre; `null`
    /// (Some(None)) = sin ecualizador; objeto (Some(Some(v))) = un perfil v1. Lo valida
    /// `ecualizador::EqPista`. Con perfil, `eq_perfil` debe ser el hash de ese perfil.
    #[serde(default, deserialize_with = "tres_estados", skip_serializing_if = "Option::is_none")]
    pub eq: Option<Option<serde_json::Value>>,
    /// 0.23.0: crossfade automático entre la pista que suena y ESTA, en ms (0 = gapless). La app
    /// manda 0 entre pistas seguidas de un álbum, al repetir una y con BitPerfect.
    #[serde(default)]
    pub crossfade_ms: u32,
}

/// Distingue «el campo no vino» (None, por `default`) de «vino `null`» (Some(None))
fn tres_estados<'de, D: serde::Deserializer<'de>>(d: D) -> Result<Option<Option<serde_json::Value>>, D::Error> {
    Ok(Some(Option::<serde_json::Value>::deserialize(d)?))
}

fn referencia_por_defecto() -> f64 {
    REFERENCIA_RG2_LUFS
}

fn margen_por_defecto() -> f64 {
    crate::remuestreo::MARGEN_PREDETERMINADO_DB
}

fn si() -> bool {
    true
}

/// Margen y limitador de una pista (los de la petición, o los predeterminados)
pub fn etapa_de(p: Option<&PeticionGanancia>) -> (f64, bool) {
    p.map(|p| (p.margen_db, p.limitador)).unwrap_or((margen_por_defecto(), true))
}

/// De dónde salió la ganancia aplicada
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum Origen {
    #[serde(rename = "ETIQUETA_ALBUM")] EtiquetaAlbum,
    #[serde(rename = "ETIQUETA_PISTA")] EtiquetaPista,
    #[serde(rename = "ANALISIS_ALBUM")] AnalisisAlbum,
    #[serde(rename = "ANALISIS_PISTA")] AnalisisPista,
    /// Sin etiquetas ni análisis: no se aplica nada (la app pide el análisis)
    #[serde(rename = "NINGUNO")] Ninguno,
    /// ReplayGain apagado en Ajustes (o la app no mandó ajustes)
    #[serde(rename = "APAGADO")] Apagado,
}

/// Lo que se aplicó a una pista (va en la foto, el informe y el diagnóstico)
#[derive(Clone, Debug, PartialEq, Serialize)]
pub struct InfoGanancia {
    pub modo: ModoRg,
    pub origen: Origen,
    /// Ganancia final aplicada en f64 (0 si no hay)
    pub ganancia_db: f64,
    /// Lo que pedía la fuente ya llevado a la referencia elegida, sin preamp ni límite
    pub base_db: Option<f64>,
    pub preamp_db: f64,
    pub referencia_lufs: f64,
    /// Pico conocido de la fuente usada (lineal) y si la ganancia se recortó por él
    pub pico: Option<f64>,
    pub limitada_por_pico: bool,
    /// El archivo trae etiquetas ReplayGain (si no, la app debe analizarlo)
    pub tiene_etiquetas: bool,
    pub fuente: Option<String>,
}

impl InfoGanancia {
    /// "etiqueta de álbum", "análisis de pista"… (para eventos y conversiones)
    pub fn describir_origen(&self) -> &'static str {
        match self.origen {
            Origen::EtiquetaAlbum => "etiqueta de álbum",
            Origen::EtiquetaPista => "etiqueta de pista",
            Origen::AnalisisAlbum => "análisis de álbum",
            Origen::AnalisisPista => "análisis de pista",
            Origen::Ninguno => "sin etiquetas ni análisis",
            Origen::Apagado => "apagado",
        }
    }

    pub fn activa(&self) -> bool {
        !matches!(self.origen, Origen::Ninguno | Origen::Apagado)
    }

    /// Factor lineal para multiplicar las muestras
    pub fn factor(&self) -> f64 {
        if self.activa() { 10f64.powf(self.ganancia_db / 20.0) } else { 1.0 }
    }
}

/// Decide la ganancia de una pista. Prioridad: etiquetas del archivo y luego el análisis
/// guardado; en modo Álbum se usa la de álbum y, si falta, la de pista.
pub fn decidir(etiquetas: &EtiquetasRg, peticion: Option<&PeticionGanancia>) -> InfoGanancia {
    let tiene = etiquetas.hay();
    let Some(p) = peticion.filter(|p| p.modo != ModoRg::Apagado) else {
        return InfoGanancia {
            modo: peticion.map(|p| p.modo).unwrap_or(ModoRg::Apagado), origen: Origen::Apagado, ganancia_db: 0.0, base_db: None,
            preamp_db: peticion.map(|p| p.preamp_db).unwrap_or(0.0),
            referencia_lufs: peticion.map(|p| p.referencia_lufs).unwrap_or(REFERENCIA_RG2_LUFS),
            pico: None, limitada_por_pico: false, tiene_etiquetas: tiene, fuente: etiquetas.fuente.clone(),
        };
    };
    let album = p.modo == ModoRg::Album;
    // Etiquetas: la ganancia lleva a la referencia de la etiqueta; se mueve a la elegida
    let de_etiqueta = |db: Option<f64>, pico: Option<f64>, origen| db.map(|d| (d + p.referencia_lufs - etiquetas.referencia_lufs, pico, origen));
    let elegido = if tiene {
        let a = de_etiqueta(etiquetas.album_db, etiquetas.album_pico, Origen::EtiquetaAlbum);
        let t = de_etiqueta(etiquetas.pista_db, etiquetas.pista_pico, Origen::EtiquetaPista);
        if album { a.or(t) } else { t.or(a) }
    } else if let Some(an) = &p.analisis {
        // Análisis: la ganancia es lo que falta para llegar a la referencia
        let a = an.album_lufs.map(|l| (p.referencia_lufs - l, an.album_pico, Origen::AnalisisAlbum));
        let t = Some((p.referencia_lufs - an.pista_lufs, an.pista_pico, Origen::AnalisisPista));
        if album { a.or(t) } else { t }
    } else {
        None
    };
    let Some((base, pico, origen)) = elegido else {
        return InfoGanancia {
            modo: p.modo, origen: Origen::Ninguno, ganancia_db: 0.0, base_db: None, preamp_db: p.preamp_db,
            referencia_lufs: p.referencia_lufs, pico: None, limitada_por_pico: false, tiene_etiquetas: tiene, fuente: None,
        };
    };
    let mut g = (base + p.preamp_db).clamp(GANANCIA_MIN_DB, GANANCIA_MAX_DB);
    // Protección: con el pico conocido, que no pase de 0 dBFS
    let mut limitada = false;
    if let Some(pk) = pico.filter(|x| *x > 0.0) {
        let tope = -20.0 * pk.log10();
        if g > tope {
            g = tope.max(GANANCIA_MIN_DB);
            limitada = true;
        }
    }
    let fuente = match origen {
        Origen::EtiquetaAlbum | Origen::EtiquetaPista => etiquetas.fuente.clone(),
        _ => Some("Análisis EBU R128 de la app".into()),
    };
    InfoGanancia {
        modo: p.modo, origen, ganancia_db: g, base_db: Some(base), preamp_db: p.preamp_db, referencia_lufs: p.referencia_lufs,
        pico, limitada_por_pico: limitada, tiene_etiquetas: tiene, fuente,
    }
}

// ---------- Análisis EBU R128 (archivos sin etiquetas) ----------

/// Versión del analizador: si cambia, la app vuelve a analizar lo guardado
pub const VERSION_ANALISIS: u32 = 1;

/// Sonoridad de un archivo: lo que la app guarda en su base de datos
#[derive(Clone, Debug, PartialEq, Serialize)]
pub struct ResultadoAnalisis {
    /// Sonoridad integrada EBU R128 (LUFS)
    pub lufs: f64,
    /// Pico real (true peak, sobremuestreado) y pico de muestra, lineales
    pub pico_real: f64,
    pub pico_muestra: f64,
    pub frecuencia: u32,
    pub canales: u16,
    pub duracion_ms: u64,
    pub ms_analisis: u64,
    pub version: u32,
    /// El archivo se acabó antes de lo que declara (cortado): la medida es solo de lo que se pudo
    /// leer. La app no la guarda en su base
    pub parcial: bool,
    /// Frames que declara el archivo (None si no los declara) y los que se midieron
    pub frames_esperados: Option<u64>,
    pub frames_obtenidos: u64,
}

/// Decodifica el archivo completo (el mismo decodificador del motor, en f64) y mide su
/// sonoridad. Solo lee: nunca escribe en el archivo. Para correr en un hilo de fondo.
pub fn analizar(
    fuente: Box<dyn symphonia::core::io::MediaSource>,
    extension: &str,
    parar: &std::sync::atomic::AtomicBool,
    esperar: &dyn Fn() -> bool,
) -> Result<ResultadoAnalisis, crate::contratos::ErrorMotor> {
    use crate::contratos::ErrorMotor;
    use crate::decodificador::{self, Entrega, FinDecodificacion};
    use ebur128::{EbuR128, Mode};

    let t = std::time::Instant::now();
    let mut abierto = decodificador::abrir(fuente, extension)?;
    let frecuencia = abierto.info.frecuencia.unwrap_or(0);
    if frecuencia == 0 {
        return Err(ErrorMotor::fatal("FRECUENCIA_DESCONOCIDA", "El archivo no declara su frecuencia de muestreo"));
    }
    let declarados = abierto.info.duracion_frames;
    let metricas = crate::diagnostico::metricas::Metricas::nuevas();
    let buscar = std::sync::atomic::AtomicU64::new(decodificador::SIN_BUSQUEDA);
    let mut medidor: Option<EbuR128> = None;
    let mut canales = 0usize;
    let mut frames = 0u64;
    let mut error: Option<String> = None;
    let fin = decodificador::decodificar(&mut abierto, &metricas, parar, &buscar, |e| {
        let Entrega::Audio(m, c) = e else { return true };
        // Revisión del motor: mientras suena algo pesado (DSD, APE) el análisis se espera
        while esperar() && !parar.load(std::sync::atomic::Ordering::Relaxed) {
            std::thread::sleep(std::time::Duration::from_millis(250));
        }
        if medidor.is_none() {
            canales = c;
            match EbuR128::new(c as u32, frecuencia, Mode::I | Mode::TRUE_PEAK | Mode::SAMPLE_PEAK) {
                Ok(x) => medidor = Some(x),
                Err(e) => { error = Some(format!("{e:?}")); return false; }
            }
        }
        if c != canales {
            error = Some("El número de canales cambió a mitad del archivo".into());
            return false;
        }
        frames += (m.len() / c.max(1)) as u64;
        if let Some(x) = medidor.as_mut() {
            if let Err(e) = x.add_frames_f64(m) {
                error = Some(format!("{e:?}"));
                return false;
            }
        }
        true
    }, |_, _, _| {});
    if let Some(e) = error {
        return Err(ErrorMotor::fatal("ANALISIS_FALLIDO", format!("EBU R128: {e}")));
    }
    let (parcial, frames_esperados) = match fin {
        FinDecodificacion::ArchivoIncompleto { esperados, .. } => (true, Some(esperados)),
        FinDecodificacion::FinNormal => (false, None),
        FinDecodificacion::Detenido => return Err(ErrorMotor::fatal("ANALISIS_CANCELADO", "Se canceló el análisis")),
        FinDecodificacion::ErrorLectura(m) => return Err(ErrorMotor::fatal("ERROR_LECTURA", m)),
        FinDecodificacion::ErrorFatal(m) => return Err(ErrorMotor::fatal("ERROR_DECODIFICACION", m)),
    };
    let m = medidor.ok_or_else(|| ErrorMotor::fatal("ANALISIS_FALLIDO", "El archivo no tiene audio"))?;
    let lufs = m.loudness_global().map_err(|e| ErrorMotor::fatal("ANALISIS_FALLIDO", format!("{e:?}")))?;
    if !lufs.is_finite() {
        return Err(ErrorMotor::fatal("SIN_SONORIDAD", "El archivo es silencio (o muy corto): no hay sonoridad que medir"));
    }
    let pico = |f: &dyn Fn(u32) -> Result<f64, ebur128::Error>| (0..canales as u32).filter_map(|c| f(c).ok()).fold(0f64, f64::max);
    Ok(ResultadoAnalisis {
        lufs,
        pico_real: pico(&|c| m.true_peak(c)),
        pico_muestra: pico(&|c| m.sample_peak(c)),
        frecuencia,
        canales: canales as u16,
        duracion_ms: frames * 1000 / frecuencia as u64,
        ms_analisis: t.elapsed().as_millis() as u64,
        version: VERSION_ANALISIS,
        parcial,
        frames_esperados: frames_esperados.or(declarados),
        frames_obtenidos: frames,
    })
}

#[cfg(test)]
mod pruebas {
    use super::*;
    use std::io::Cursor;

    /// Lee un archivo de pruebas/replaygain como lo hace el decodificador
    pub(crate) fn etiquetas_de(nombre: &str) -> EtiquetasRg {
        use symphonia::core::formats::probe::Hint;
        use symphonia::core::formats::FormatOptions;
        use symphonia::core::io::MediaSourceStream;
        use symphonia::core::meta::MetadataOptions;
        let bytes = std::fs::read(format!("{}/pruebas/replaygain/{nombre}", env!("CARGO_MANIFEST_DIR"))).unwrap();
        let ext = nombre.rsplit('.').next().unwrap();
        let mut c = Cursor::new(bytes);
        let extra = leer_extra(&mut c, ext);
        let mss = MediaSourceStream::new(Box::new(c), Default::default());
        let mut h = Hint::new();
        h.with_extension(ext);
        let mut f = symphonia::default::get_probe().probe(&h, mss, FormatOptions::default(), MetadataOptions::default()).unwrap();
        let mut tags = Vec::new();
        let mut m = f.metadata();
        loop {
            if let Some(r) = m.current() {
                tags.extend(r.media.tags.iter().cloned());
                tags.extend(r.per_track.iter().flat_map(|p| p.metadata.tags.iter().cloned()));
            }
            if m.pop().is_none() { break; }
        }
        combinar(de_etiquetas(tags.iter()), extra)
    }

    /// Revisión del motor: APE, WavPack y WAV que llegan sin extensión (URI de MediaStore) se
    /// reconocen por su firma y su ReplayGain se lee igual (antes se analizaba todo el álbum)
    #[test]
    fn rg_sin_extension_por_la_firma() {
        for (nombre, fuente) in [("rg.ape", "APEv2 (Monkey's Audio / WavPack / Musepack)"), ("rg.wv", "APEv2 (Monkey's Audio / WavPack / Musepack)"), ("rg.wav", "WAV id3 (TXXX)")] {
            let bytes = std::fs::read(format!("{}/pruebas/replaygain/{nombre}", env!("CARGO_MANIFEST_DIR"))).unwrap();
            let e = leer_extra(&mut Cursor::new(bytes), "");
            assert_eq!(e.fuente.as_deref(), Some(fuente), "{nombre}");
            rg_completo(&e);
        }
    }

    fn rg_completo(e: &EtiquetasRg) {
        assert_eq!(e.pista_db, Some(-6.2));
        assert_eq!(e.pista_pico, Some(0.501187));
        assert_eq!(e.album_db, Some(-7.5));
        assert_eq!(e.album_pico, Some(0.891251));
        assert_eq!(e.referencia_lufs, -18.0);
    }

    #[test]
    fn lee_flac_mp3_m4a_y_wav() {
        for n in ["rg.flac", "rg.mp3", "rg.m4a", "rg.wav"] {
            let e = etiquetas_de(n);
            rg_completo(&e);
            assert!(e.fuente.is_some(), "{n}");
        }
        assert_eq!(etiquetas_de("rg.wav").fuente.as_deref(), Some("WAV id3 (TXXX)"));
    }

    #[test]
    fn lee_ape_en_mp3() {
        let e = etiquetas_de("rg_ape.mp3");
        assert_eq!(e.pista_db, Some(-3.1));
        assert_eq!(e.pista_pico, Some(0.7));
        assert_eq!(e.album_db, None);
        // Symphonia lee el APEv2 del final del MP3
        assert!(e.fuente.as_deref().unwrap().contains("APEv2"));
    }

    /// R128 no trae picos: si el archivo también tiene REPLAYGAIN_TRACK_PEAK se usa, y la
    /// ganancia queda limitada para no pasar de 0 dBFS
    #[test]
    fn r128_toma_los_picos_de_replaygain() {
        let e = etiquetas_de("r128_positivo_con_pico.opus");
        assert_eq!(e.pista_db, Some(6.0));
        assert_eq!(e.referencia_lufs, -23.0);
        assert_eq!(e.pista_pico, Some(0.944061));
        assert!(e.fuente.as_deref().unwrap().contains("REPLAYGAIN_*_PEAK"), "{:?}", e.fuente);
        let p = PeticionGanancia { modo: ModoRg::Pista, preamp_db: 0.0, referencia_lufs: -18.0, analisis: None, margen_db: -3.0,
            limitador: true, eq_adaptativo_db: None, eq_perfil: None, eq: None, crossfade_ms: 0 };
        let g = decidir(&e, Some(&p));
        assert!(g.limitada_por_pico);
        assert!((g.ganancia_db - (-20.0 * 0.944061f64.log10())).abs() < 1e-9, "{}", g.ganancia_db);
        // Sin esa etiqueta no hay pico
        assert_eq!(etiquetas_de("r128_positivo.opus").pista_pico, None);
    }

    #[test]
    fn lee_opus_r128_con_su_referencia() {
        let e = etiquetas_de("r128.opus");
        assert_eq!(e.pista_db, Some(-1587.0 / 256.0));
        assert_eq!(e.album_db, Some(-5.0));
        assert_eq!(e.referencia_lufs, -23.0);
        assert_eq!(e.pista_pico, None);
    }

    #[test]
    fn sin_etiquetas() {
        let e = etiquetas_de("sin_rg.flac");
        assert!(!e.hay());
        assert_eq!(e.fuente, None);
    }

    #[test]
    fn textos_de_ganancia() {
        assert_eq!(texto_a_db("-6.20 dB"), Some(-6.2));
        assert_eq!(texto_a_db("+1.5 dB"), Some(1.5));
        assert_eq!(texto_a_db("−3"), Some(-3.0));
        assert_eq!(texto_a_db("dB"), None);
        assert_eq!(texto_a_pico("0.98"), Some(0.98));
        assert_eq!(texto_a_pico("0"), None);
        assert_eq!(r128_a_db("-1280"), Some(-5.0));
    }

    /// Con una portada grande la etiqueta pasa de 1 MiB: el ReplayGain se lee igual, y la portada no se
    /// lee (APE, WavPack, WAV, DSF y DFF). Antes se ignoraba la etiqueta entera
    #[test]
    fn rg_con_una_portada_de_varios_mb() {
        struct Cuenta(Cursor<Vec<u8>>, usize);
        impl Read for Cuenta {
            fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> { let n = self.0.read(b)?; self.1 += n; Ok(n) }
        }
        impl Seek for Cuenta {
            fn seek(&mut self, p: SeekFrom) -> std::io::Result<u64> { self.0.seek(p) }
        }
        let portada = vec![0x11u8; 3 << 20];
        let item = |k: &str, v: &[u8], b: u32| [&(v.len() as u32).to_le_bytes()[..], &b.to_le_bytes(), k.as_bytes(), &[0], v].concat();
        let items = [item("Cover Art (Front)", &portada, 2), item("REPLAYGAIN_TRACK_GAIN", b"-6.20 dB", 0)].concat();
        let ape = [&items[..], b"APETAGEX", &2000u32.to_le_bytes(), &(items.len() as u32 + 32).to_le_bytes(), &2u32.to_le_bytes(), &[0; 12]].concat();
        let sincro = |n: usize| [(n >> 21) as u8 & 0x7f, (n >> 14) as u8 & 0x7f, (n >> 7) as u8 & 0x7f, n as u8 & 0x7f];
        let marco = |id: &[u8], d: &[u8]| [id, &sincro(d.len()), &[0, 0], d].concat();
        let marcos = [marco(b"APIC", &portada), marco(b"TXXX", b"\x03REPLAYGAIN_TRACK_GAIN\0-6.20 dB")].concat();
        let id3 = [b"ID3\x04\0\0", &sincro(marcos.len())[..], &marcos].concat();
        let par = [&id3[..], &vec![0; id3.len() & 1]].concat();
        let wav = [b"RIFF\0\0\0\0WAVEid3 ", &(id3.len() as u32).to_le_bytes()[..], &par].concat();
        let dsf = [b"DSD ", &28u64.to_le_bytes()[..], &(28 + id3.len() as u64).to_le_bytes(), &28u64.to_le_bytes(), &id3].concat();
        let dff = [b"FRM8", &(4 + 12 + par.len() as u64).to_be_bytes()[..], b"DSD ID3 ", &(id3.len() as u64).to_be_bytes(), &par].concat();
        for (nombre, bytes) in [("ape", [b"MAC ............", &ape[..]].concat()), ("wv", [b"wvpk............", &ape[..]].concat()), ("wav", wav), ("dsf", dsf), ("dff", dff)] {
            let mut f = Cuenta(Cursor::new(bytes), 0);
            assert_eq!(leer_extra(&mut f, "").pista_db, Some(-6.2), "{nombre}");
            assert!(f.1 < 4096, "{nombre}: leyó {} bytes", f.1);
        }
    }

    /// Con coma decimal, como la escriben algunos programas en español
    #[test]
    fn texto_a_pico_con_coma_decimal() {
        for (texto, pico) in [("0,98", Some(0.98)), (" 1,000000 ", Some(1.0)), ("0.988", Some(0.988)), ("0,0", None), ("1,234.5", None)] {
            assert_eq!(texto_a_pico(texto), pico, "{texto}");
        }
    }

    #[test]
    fn texto_a_db_con_coma_decimal() {
        for (texto, db) in [("-6,20 dB", Some(-6.2)), ("-6.20 dB", Some(-6.2)), ("+1,5", Some(1.5)), ("1,234.5 dB", None), ("1,2,3 dB", None)] {
            assert_eq!(texto_a_db(texto), db, "{texto}");
        }
    }

    fn pedir(modo: ModoRg) -> PeticionGanancia {
        PeticionGanancia { modo, preamp_db: 0.0, referencia_lufs: -18.0, analisis: None, margen_db: -3.0, limitador: true, eq_adaptativo_db: None, eq_perfil: None, eq: None, crossfade_ms: 0 }
    }

    fn rg(pista: f64, pico_p: f64, album: Option<f64>, pico_a: Option<f64>) -> EtiquetasRg {
        EtiquetasRg { pista_db: Some(pista), pista_pico: Some(pico_p), album_db: album, album_pico: pico_a, referencia_lufs: -18.0, fuente: Some("prueba".into()) }
    }

    #[test]
    fn album_por_defecto_con_respaldo_a_pista() {
        let e = rg(-6.2, 0.5, Some(-7.5), Some(0.89));
        let g = decidir(&e, Some(&pedir(ModoRg::Album)));
        assert_eq!(g.origen, Origen::EtiquetaAlbum);
        assert!((g.ganancia_db + 7.5).abs() < 1e-9);
        // Sin álbum: la de pista
        let solo_pista = rg(-6.2, 0.5, None, None);
        let g = decidir(&solo_pista, Some(&pedir(ModoRg::Album)));
        assert_eq!(g.origen, Origen::EtiquetaPista);
        assert!((g.ganancia_db + 6.2).abs() < 1e-9);
        // Modo pista
        let g = decidir(&e, Some(&pedir(ModoRg::Pista)));
        assert_eq!(g.origen, Origen::EtiquetaPista);
        assert!((g.factor() - 10f64.powf(-6.2 / 20.0)).abs() < 1e-12);
    }

    #[test]
    fn apagado_o_sin_ajustes_no_aplica_nada() {
        let e = rg(-6.2, 0.5, Some(-7.5), Some(0.89));
        for p in [Some(pedir(ModoRg::Apagado)), None] {
            let g = decidir(&e, p.as_ref());
            assert_eq!(g.origen, Origen::Apagado);
            assert_eq!(g.factor(), 1.0);
            assert!(g.tiene_etiquetas);
        }
    }

    #[test]
    fn preamp_y_referencia() {
        let e = rg(-6.2, 0.2, None, None);
        let mut p = pedir(ModoRg::Pista);
        p.preamp_db = 2.0;
        p.referencia_lufs = -14.0; // 4 dB más fuerte que −18
        let g = decidir(&e, Some(&p));
        assert!((g.base_db.unwrap() + 2.2).abs() < 1e-9);
        assert!((g.ganancia_db + 0.2).abs() < 1e-9);
        assert!(!g.limitada_por_pico);
    }

    #[test]
    fn proteccion_de_pico_no_pasa_de_0_dbfs() {
        // +5 dB con un pico de 0.89 (−1.01 dBFS): se limita a +1.01 dB
        let e = rg(5.0, 0.891251, None, None);
        let g = decidir(&e, Some(&pedir(ModoRg::Pista)));
        assert!(g.limitada_por_pico);
        assert!((g.ganancia_db - 1.0).abs() < 1e-3);
        assert!(g.pico.unwrap() * g.factor() <= 1.0 + 1e-9);
        // Sin pico conocido no se limita
        let sin_pico = EtiquetasRg { pista_pico: None, ..e };
        let g = decidir(&sin_pico, Some(&pedir(ModoRg::Pista)));
        assert!(!g.limitada_por_pico);
        assert!((g.ganancia_db - 5.0).abs() < 1e-9);
    }

    /// Un pico absurdo bajaba la pista 90 dB (32767) o 40 dB (98.5): sin sonido. Se ignora
    #[test]
    fn un_pico_absurdo_no_silencia_la_pista() {
        for texto in ["32767", "98.5", "98,5", "2.01", "inf", "NaN"] {
            assert_eq!(texto_a_pico(texto), None, "{texto}");
            let e = EtiquetasRg { pista_pico: texto_a_pico(texto), ..rg(-6.2, 1.0, None, None) };
            let g = decidir(&e, Some(&pedir(ModoRg::Pista)));
            assert!((g.ganancia_db + 6.2).abs() < 1e-9 && !g.limitada_por_pico, "{texto}: {} dB", g.ganancia_db);
        }
        // Un máster muy fuerte sí puede pasar de 1.0
        assert_eq!(texto_a_pico("1.35"), Some(1.35));
        // Venga de donde venga, el límite por pico no pasa del mínimo
        for pico in [32767.0, 98.5] {
            let g = decidir(&rg(-6.2, pico, None, None), Some(&pedir(ModoRg::Pista)));
            assert!(g.ganancia_db >= GANANCIA_MIN_DB, "{pico}: {} dB", g.ganancia_db);
        }
    }

    #[test]
    fn opus_r128_se_lleva_a_la_referencia_elegida() {
        let e = etiquetas_de("r128.opus");
        let g = decidir(&e, Some(&pedir(ModoRg::Pista)));
        // −6.199 dB respecto de −23 LUFS = −1.199 dB respecto de −18
        assert_eq!(g.origen, Origen::EtiquetaPista);
        assert!((g.ganancia_db - (-1587.0 / 256.0 + 5.0)).abs() < 1e-9);
        let a = decidir(&e, Some(&pedir(ModoRg::Album)));
        assert!((a.ganancia_db - 0.0).abs() < 1e-9, "R128 álbum −5 dB a −23 = 0 dB a −18");
    }

    #[test]
    fn sin_etiquetas_usa_el_analisis_o_nada() {
        let vacias = EtiquetasRg::vacias();
        let g = decidir(&vacias, Some(&pedir(ModoRg::Album)));
        assert_eq!(g.origen, Origen::Ninguno);
        assert!(!g.tiene_etiquetas);
        assert_eq!(g.factor(), 1.0);
        let mut p = pedir(ModoRg::Album);
        p.analisis = Some(Analisis { pista_lufs: -9.0, pista_pico: Some(0.98), album_lufs: Some(-10.0), album_pico: Some(0.99) });
        let g = decidir(&vacias, Some(&p));
        assert_eq!(g.origen, Origen::AnalisisAlbum);
        assert!((g.ganancia_db + 8.0).abs() < 1e-9);
        // Sin álbum analizado: el de pista
        p.analisis = Some(Analisis { pista_lufs: -24.0, pista_pico: Some(0.5), album_lufs: None, album_pico: None });
        let g = decidir(&vacias, Some(&p));
        assert_eq!(g.origen, Origen::AnalisisPista);
        // +6 dB pedidos, pico 0.5 (−6.02 dBFS): cabe justo
        assert!((g.ganancia_db - 6.0).abs() < 1e-9);
        assert!(!g.limitada_por_pico);
        // Las etiquetas ganan al análisis
        let g = decidir(&rg(-3.0, 0.5, None, None), Some(&p));
        assert_eq!(g.origen, Origen::EtiquetaPista);
    }

    #[test]
    fn la_peticion_llega_en_json() {
        let p: PeticionGanancia = serde_json::from_str(r#"{"modo":"PISTA","preamp_db":-1.5,"referencia_lufs":-16,"analisis":{"pista_lufs":-12.3,"pista_pico":0.9}}"#).unwrap();
        assert_eq!(p.modo, ModoRg::Pista);
        assert_eq!(p.analisis.unwrap().album_lufs, None);
        let d: PeticionGanancia = serde_json::from_str("{}").unwrap();
        assert_eq!((d.modo, d.preamp_db, d.referencia_lufs), (ModoRg::Album, 0.0, -18.0));
    }

    /// WAV PCM 24 bits estéreo con un seno de 1 kHz de pico `amplitud` en ambos canales
    fn wav_seno(frecuencia: u32, segundos: u32, amplitud: f64) -> Vec<u8> {
        let frames = frecuencia * segundos;
        let mut v = Vec::new();
        v.extend_from_slice(b"RIFF");
        v.extend_from_slice(&(36 + frames * 6).to_le_bytes());
        v.extend_from_slice(b"WAVEfmt ");
        v.extend_from_slice(&16u32.to_le_bytes());
        v.extend_from_slice(&1u16.to_le_bytes());
        v.extend_from_slice(&2u16.to_le_bytes());
        v.extend_from_slice(&frecuencia.to_le_bytes());
        v.extend_from_slice(&(frecuencia * 6).to_le_bytes());
        v.extend_from_slice(&6u16.to_le_bytes());
        v.extend_from_slice(&24u16.to_le_bytes());
        v.extend_from_slice(b"data");
        v.extend_from_slice(&(frames * 6).to_le_bytes());
        for i in 0..frames {
            let x = amplitud * (2.0 * std::f64::consts::PI * 1000.0 * i as f64 / frecuencia as f64).sin();
            let n = (x * 8_388_607.0).round() as i32;
            for _ in 0..2 { v.extend_from_slice(&n.to_le_bytes()[..3]); }
        }
        v
    }

    /// Un archivo cortado se mide hasta donde llega, pero el resultado dice que es parcial (la app
    /// no lo guarda) y cuántos frames había y cuántos se midieron; uno completo no es parcial
    /// TXXX en UTF-16: codificación 2 (big endian sin BOM), 1 con BOM FE FF (big endian) y 1 con
    /// BOM FF FE (little endian). El BOM no queda en el texto
    #[test]
    fn txxx_en_utf16_big_y_little_endian() {
        let utf16 = |t: &str, be: bool| -> Vec<u8> { t.encode_utf16().flat_map(|u| if be { u.to_be_bytes() } else { u.to_le_bytes() }).collect() };
        let marco = |codificacion: u8, bom: &[u8], be: bool| -> Vec<u8> {
            let mut m = vec![codificacion];
            for (i, t) in ["REPLAYGAIN_TRACK_GAIN", "-4.00 dB"].iter().enumerate() {
                m.extend_from_slice(bom);
                m.extend(utf16(t, be));
                if i == 0 { m.extend_from_slice(&[0, 0]); }
            }
            m
        };
        let esperado = Some(("REPLAYGAIN_TRACK_GAIN".to_string(), "-4.00 dB".to_string()));
        assert_eq!(texto_txxx(&marco(2, &[], true)), esperado, "UTF-16BE (codificación 2)");
        assert_eq!(texto_txxx(&marco(1, &[0xFE, 0xFF], true)), esperado, "UTF-16 con BOM FE FF");
        assert_eq!(texto_txxx(&marco(1, &[0xFF, 0xFE], false)), esperado, "UTF-16 con BOM FF FE");
        // Y entero, desde una etiqueta ID3v2.4
        let cuerpo = marco(2, &[], true);
        let mut id3 = b"ID3\x04\x00\x00".to_vec();
        let total = 10 + cuerpo.len();
        id3.extend_from_slice(&[0, 0, (total >> 7) as u8 & 0x7f, total as u8 & 0x7f]);
        id3.extend_from_slice(b"TXXX");
        id3.extend_from_slice(&[0, 0, (cuerpo.len() >> 7) as u8 & 0x7f, cuerpo.len() as u8 & 0x7f, 0, 0]);
        id3.extend_from_slice(&cuerpo);
        let e = de_pares(&txxx_de_id3(&id3), "prueba");
        assert_eq!(e.pista_db, Some(-4.0));
    }

    #[test]
    fn analisis_de_un_archivo_cortado_es_parcial() {
        let parar = std::sync::atomic::AtomicBool::new(false);
        let completo = wav_seno(48_000, 2, 0.5);
        let r = analizar(Box::new(Cursor::new(completo.clone())), "wav", &parar, &|| false).unwrap();
        assert!(!r.parcial);
        assert_eq!((r.frames_esperados, r.frames_obtenidos), (Some(96_000), 96_000));
        // Cortado a la mitad (la cabecera sigue declarando 2 s)
        let cortado = completo[..44 + 48_000 * 6].to_vec();
        let r = analizar(Box::new(Cursor::new(cortado)), "wav", &parar, &|| false).unwrap();
        assert!(r.parcial);
        assert_eq!((r.frames_esperados, r.frames_obtenidos), (Some(96_000), 48_000));
        assert!((r.lufs - -6.02).abs() < 0.1, "lo leído se mide igual: {}", r.lufs);
        let json = serde_json::to_value(&r).unwrap();
        assert_eq!(json["parcial"], true);
        assert_eq!(json["frames_esperados"], 96_000);
        assert_eq!(json["frames_obtenidos"], 48_000);
    }

    #[test]
    fn analisis_ebu_r128_de_un_seno_calibrado() {
        // EBU Tech 3341: seno estéreo de 1 kHz con pico de −23 dBFS = −23 LUFS
        let parar = std::sync::atomic::AtomicBool::new(false);
        for (amplitud, esperado) in [(10f64.powf(-23.0 / 20.0), -23.0), (0.5, -6.02)] {
            let r = analizar(Box::new(Cursor::new(wav_seno(48_000, 3, amplitud))), "wav", &parar, &|| false).unwrap();
            assert!((r.lufs - esperado).abs() < 0.1, "{amplitud}: {} LUFS (se esperaban {esperado})", r.lufs);
            assert!((r.pico_muestra - amplitud).abs() < 1e-3, "pico de muestra {}", r.pico_muestra);
            assert!(r.pico_real >= r.pico_muestra - 1e-9 && r.pico_real < amplitud * 1.01, "pico real {}", r.pico_real);
            assert_eq!((r.frecuencia, r.canales, r.duracion_ms, r.version), (48_000, 2, 3_000, VERSION_ANALISIS));
        }
    }

    #[test]
    fn analisis_del_flac_sin_etiquetas_y_su_ganancia() {
        let bytes = std::fs::read(format!("{}/pruebas/replaygain/sin_rg.flac", env!("CARGO_MANIFEST_DIR"))).unwrap();
        let parar = std::sync::atomic::AtomicBool::new(false);
        let r = analizar(Box::new(Cursor::new(bytes)), "flac", &parar, &|| false).unwrap();
        assert!(r.lufs > -40.0 && r.lufs < -10.0, "{} LUFS", r.lufs);
        // Con ese análisis, la ganancia lleva el archivo a −18 LUFS
        let p = PeticionGanancia { modo: ModoRg::Pista, preamp_db: 0.0, referencia_lufs: -18.0,
            analisis: Some(Analisis { pista_lufs: r.lufs, pista_pico: Some(r.pico_real), album_lufs: None, album_pico: None }), margen_db: -3.0, limitador: true,
            eq_adaptativo_db: None, eq_perfil: None, eq: None, crossfade_ms: 0 };
        let g = decidir(&EtiquetasRg::vacias(), Some(&p));
        assert_eq!(g.origen, Origen::AnalisisPista);
        let esperado = (-18.0 - r.lufs).min(-20.0 * r.pico_real.log10());
        assert!((g.ganancia_db - esperado).abs() < 1e-9);
    }

    #[test]
    fn analisis_de_silencio_no_inventa_sonoridad() {
        let parar = std::sync::atomic::AtomicBool::new(false);
        let e = analizar(Box::new(Cursor::new(wav_seno(48_000, 1, 0.0))), "wav", &parar, &|| false).unwrap_err();
        assert_eq!(e.codigo, "SIN_SONORIDAD");
    }

    /// Revisión del motor: mientras `esperar` dice que sí, el análisis no avanza; se puede cancelar
    #[test]
    fn el_analisis_espera_y_se_cancela() {
        use std::sync::atomic::{AtomicBool, AtomicU32, Ordering::Relaxed};
        let parar = AtomicBool::new(false);
        let preguntas = AtomicU32::new(0);
        // Espera durante las primeras preguntas y luego sigue: termina bien
        let esperar = || preguntas.fetch_add(1, Relaxed) < 3;
        let r = analizar(Box::new(Cursor::new(wav_seno(48_000, 1, 0.5))), "wav", &parar, &esperar);
        assert!(r.is_ok());
        assert!(preguntas.load(Relaxed) >= 3);
        // Esperando para siempre, pero cancelado: vuelve con ANALISIS_CANCELADO
        parar.store(true, Relaxed);
        let e = analizar(Box::new(Cursor::new(wav_seno(48_000, 1, 0.5))), "wav", &parar, &|| true).unwrap_err();
        assert_eq!(e.codigo, "ANALISIS_CANCELADO");
    }
}
