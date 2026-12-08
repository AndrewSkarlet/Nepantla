//! Etiquetas de contenido explícito, leídas con Symphonia sin decodificar audio.
//!
//! Solo se usa lo que el archivo declara. Nunca se infiere nada del título ni del
//! nombre del archivo.
//!
//! Qué reconoce (Symphonia 0.6.1):
//! - **M4A / MP4**: átomo `rtng` del iTunes. Symphonia ya lo convierte en
//!   `StandardTag::ContentAdvisory`.
//! - **FLAC / OGG (comentarios Vorbis)**: `ITUNESADVISORY` (lo que escriben iTunes,
//!   Mp3tag, MusicBrainz Picard, foobar2000, ffmpeg) y `EXPLICIT`. Symphonia los deja
//!   como etiqueta cruda, sin traducir.
//! - **MP3 (ID3v2)**: `TXXX` con descripción `ITUNESADVISORY` o `EXPLICIT`. Symphonia
//!   tiene mal escrita la descripción en su tabla («itunesadvistory»), así que también
//!   llega cruda y se interpreta aquí.
//! - **APE**: mismas claves que Vorbis.
//!
//! Valores del iTunes: 0 = sin advertencia, 1 o 4 = explícito, 2 = versión censurada.
//! Para `EXPLICIT` se aceptan además 1/0, true/false, yes/no y explicit/clean.

use serde::Serialize;
use symphonia::core::common::Limit;
use symphonia::core::formats::probe::Hint;
use symphonia::core::formats::FormatOptions;
use symphonia::core::io::{MediaSource, MediaSourceStream};
use symphonia::core::meta::{ContentAdvisory, MetadataOptions, MetadataRevision, RawValue, StandardTag, Tag};

/// Qué dice el archivo sobre su contenido
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Contenido {
    /// Etiqueta reconocida: contenido explícito
    Explicito,
    /// Etiqueta reconocida: sin advertencia
    NoExplicito,
    /// Etiqueta reconocida: versión censurada ("clean")
    Censurado,
    /// Hay una etiqueta de advertencia con un valor que no se entiende
    NoReconocido,
    /// El archivo se leyó y no trae ninguna etiqueta de advertencia
    SinEtiqueta,
    /// No se pudo leer el archivo o el formato no tiene metadatos legibles
    NoDisponible,
}

/// Resultado normalizado para la app
#[derive(Clone, Debug, PartialEq, Eq, Serialize)]
pub struct Advertencia {
    pub contenido: Contenido,
    /// Dónde se encontró: "MP4 rtng", "Vorbis ITUNESADVISORY", "ID3v2 TXXX:ITUNESADVISORY"…
    pub fuente: Option<String>,
    /// Valor tal como venía en el archivo
    pub valor: Option<String>,
    /// Motivo cuando es NO_DISPONIBLE
    pub motivo: Option<String>,
}

impl Advertencia {
    fn no_disponible(motivo: String) -> Self {
        Self { contenido: Contenido::NoDisponible, fuente: None, valor: None, motivo: Some(motivo) }
    }
    fn sin_etiqueta() -> Self {
        Self { contenido: Contenido::SinEtiqueta, fuente: None, valor: None, motivo: None }
    }
}

/// Lee la advertencia de contenido de un archivo (solo contenedor y metadatos; no
/// crea decodificador ni toca la salida de audio)
pub fn leer(fuente: Box<dyn MediaSource>, extension: &str) -> Advertencia {
    let flujo = MediaSourceStream::new(fuente, Default::default());
    let mut pista = Hint::new();
    if !extension.is_empty() {
        pista.with_extension(extension);
    }
    // Solo interesan etiquetas cortas: las imágenes (portadas de varios MB) y las
    // etiquetas enormes (letras, notas) se saltan para no cargar memoria por canción
    let mut opciones_meta = MetadataOptions::default();
    opciones_meta.limit_visual_bytes = Limit::Maximum(0);
    opciones_meta.limit_tag_bytes = Limit::Maximum(64 * 1024);
    let mut opciones_formato = FormatOptions::default();
    opciones_formato.prebuild_seek_index = false;
    let mut formato = match symphonia::default::get_probe().probe(&pista, flujo, opciones_formato, opciones_meta) {
        Ok(f) => f,
        Err(e) => return Advertencia::no_disponible(format!("Symphonia no pudo leer el contenedor: {e}")),
    };
    // Se revisan todas las revisiones de metadatos (ID3v2 al inicio, Vorbis del
    // contenedor, APE al final…); la primera advertencia reconocida gana
    let mut metadatos = formato.metadata();
    let mut encontrada: Option<Advertencia> = None;
    loop {
        if let Some(r) = metadatos.current() {
            if let Some(a) = de_revision(r) {
                // Una reconocida gana sobre una con valor raro
                let mejor = match &encontrada {
                    None => true,
                    Some(prev) => prev.contenido == Contenido::NoReconocido && a.contenido != Contenido::NoReconocido,
                };
                if mejor {
                    encontrada = Some(a);
                }
            }
        }
        if metadatos.pop().is_none() {
            break;
        }
    }
    encontrada.unwrap_or_else(Advertencia::sin_etiqueta)
}

fn de_revision(r: &MetadataRevision) -> Option<Advertencia> {
    let todas = r.media.tags.iter().chain(r.per_track.iter().flat_map(|p| p.metadata.tags.iter()));
    let mut resultado: Option<Advertencia> = None;
    for t in todas {
        if let Some(a) = de_etiqueta(t) {
            if a.contenido != Contenido::NoReconocido {
                return Some(a);
            }
            resultado.get_or_insert(a);
        }
    }
    resultado
}

/// Una etiqueta de Symphonia → advertencia (None si no es de advertencia)
pub(crate) fn de_etiqueta(t: &Tag) -> Option<Advertencia> {
    // 1) Ya traducida por Symphonia (MP4 rtng y lo que mapee en el futuro)
    if let Some(StandardTag::ContentAdvisory(c)) = &t.std {
        let contenido = match c {
            ContentAdvisory::Explicit => Contenido::Explicito,
            ContentAdvisory::None => Contenido::NoExplicito,
            ContentAdvisory::Censored => Contenido::Censurado,
        };
        return Some(Advertencia {
            contenido,
            fuente: Some(format!("{} (estándar)", t.raw.key)),
            valor: Some(texto_de(&t.raw.value)),
            motivo: None,
        });
    }
    // 2) Cruda: comentarios Vorbis / APE (clave directa) o ID3v2 TXXX (clave en la descripción)
    let clave = t.raw.key.trim();
    let (clave_efectiva, fuente) = if clave.eq_ignore_ascii_case("TXXX") {
        let desc = t.raw.sub_fields.as_ref()?.iter()
            .find(|s| s.field.eq_ignore_ascii_case("DESCRIPTION") || s.field.to_ascii_lowercase().contains("desc"))
            .map(|s| texto_de(&s.value))?;
        (desc.clone(), format!("ID3v2 TXXX:{desc}"))
    } else {
        (clave.to_string(), clave.to_string())
    };
    let normal = clave_efectiva.trim().to_ascii_uppercase().replace([' ', '_', '-'], "");
    let valor = texto_de(&t.raw.value);
    let contenido = match normal.as_str() {
        "ITUNESADVISORY" | "RTNG" => valor_itunes(&valor),
        "EXPLICIT" => valor_explicit(&valor),
        _ => return None,
    };
    Some(Advertencia { contenido, fuente: Some(fuente), valor: Some(valor), motivo: None })
}

fn valor_itunes(v: &str) -> Contenido {
    match v.trim().parse::<i64>() {
        Ok(0) => Contenido::NoExplicito,
        Ok(1) | Ok(4) => Contenido::Explicito,
        Ok(2) => Contenido::Censurado,
        _ => valor_explicit(v),
    }
}

fn valor_explicit(v: &str) -> Contenido {
    match v.trim().to_ascii_lowercase().as_str() {
        "1" | "true" | "yes" | "explicit" | "e" => Contenido::Explicito,
        "0" | "false" | "no" | "none" => Contenido::NoExplicito,
        "clean" | "censored" | "2" => Contenido::Censurado,
        _ => Contenido::NoReconocido,
    }
}

fn texto_de(v: &RawValue) -> String {
    match v {
        RawValue::String(s) => s.as_str().to_string(),
        RawValue::StringList(l) => l.first().cloned().unwrap_or_default(),
        RawValue::UnsignedInt(n) => n.to_string(),
        RawValue::SignedInt(n) => n.to_string(),
        RawValue::Boolean(b) => if *b { "1".into() } else { "0".into() },
        RawValue::Float(f) => f.to_string(),
        RawValue::Flag => "1".into(),
        RawValue::Binary(b) => b.first().map(|x| x.to_string()).unwrap_or_default(),
        _ => String::new(),
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;
    use std::io::Cursor;
    use symphonia::core::meta::{RawTag, RawTagSubField};

    fn archivo(nombre: &str) -> Advertencia {
        let ruta = format!("{}/pruebas/etiquetas/{nombre}", env!("CARGO_MANIFEST_DIR"));
        let bytes = std::fs::read(&ruta).unwrap_or_else(|e| panic!("{ruta}: {e}"));
        let ext = nombre.rsplit('.').next().unwrap_or("");
        leer(Box::new(Cursor::new(bytes)), ext)
    }

    #[test]
    fn flac_vorbis_itunesadvisory_explicito() {
        let a = archivo("explicito.flac");
        assert_eq!(a.contenido, Contenido::Explicito, "{a:?}");
        assert_eq!(a.valor.as_deref(), Some("1"));
    }

    #[test]
    fn flac_censurado_no_es_explicito() {
        assert_eq!(archivo("censurado.flac").contenido, Contenido::Censurado);
    }

    #[test]
    fn flac_sin_etiqueta() {
        let a = archivo("limpio_sin_etiqueta.flac");
        assert_eq!(a.contenido, Contenido::SinEtiqueta, "{a:?}");
        assert!(a.fuente.is_none());
    }

    #[test]
    fn ogg_vorbis_explicito() {
        assert_eq!(archivo("explicito.ogg").contenido, Contenido::Explicito);
    }

    #[test]
    fn mp3_id3v2_txxx_explicito() {
        let a = archivo("explicito.mp3");
        assert_eq!(a.contenido, Contenido::Explicito, "{a:?}");
        assert!(a.fuente.as_deref().unwrap_or("").contains("TXXX"), "{a:?}");
    }

    #[test]
    fn mp3_sin_etiqueta() {
        let ruta = format!("{}/pruebas/tono-lame.mp3", env!("CARGO_MANIFEST_DIR"));
        let a = leer(Box::new(Cursor::new(std::fs::read(ruta).unwrap())), "mp3");
        assert_eq!(a.contenido, Contenido::SinEtiqueta, "{a:?}");
    }

    #[test]
    fn m4a_rtng_explicito_limpio_y_ausente() {
        assert_eq!(archivo("explicito.m4a").contenido, Contenido::Explicito);
        assert_eq!(archivo("limpio_rtng0.m4a").contenido, Contenido::NoExplicito);
        assert_eq!(archivo("limpio.m4a").contenido, Contenido::SinEtiqueta);
    }

    #[test]
    fn con_portada_incrustada_se_lee_igual_sin_cargar_la_imagen() {
        assert_eq!(archivo("explicito_portada.flac").contenido, Contenido::Explicito);
        assert_eq!(archivo("explicito_portada.mp3").contenido, Contenido::Explicito);
    }

    #[test]
    fn basura_no_disponible() {
        let a = leer(Box::new(Cursor::new(vec![0u8; 64])), "");
        assert_eq!(a.contenido, Contenido::NoDisponible);
        assert!(a.motivo.is_some());
    }

    #[test]
    fn valores_raros_no_se_toman_como_explicitos() {
        let t = Tag::new(RawTag::new("ITUNESADVISORY", "quizá"));
        assert_eq!(de_etiqueta(&t).unwrap().contenido, Contenido::NoReconocido);
        let t = Tag::new(RawTag::new("TITLE", "Explicit Content (Explicit)"));
        assert!(de_etiqueta(&t).is_none(), "el título nunca cuenta");
        let t = Tag::new(RawTag::new_with_sub_fields("TXXX", "yes",
            vec![RawTagSubField::new("DESCRIPTION", "EXPLICIT")].into_boxed_slice()));
        assert_eq!(de_etiqueta(&t).unwrap().contenido, Contenido::Explicito);
    }

    #[test]
    fn json_normalizado() {
        let v = serde_json::to_value(archivo("explicito.flac")).unwrap();
        assert_eq!(v["contenido"], "EXPLICITO");
        let v = serde_json::to_value(archivo("limpio_sin_etiqueta.flac")).unwrap();
        assert_eq!(v["contenido"], "SIN_ETIQUETA");
    }
}
