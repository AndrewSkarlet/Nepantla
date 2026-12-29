//! El espectro de la canción y si parece venir de un archivo comprimido, con Nepantla Cuiclatl.

use nepantla_cuiclatl::{BuscaCalidad, Codec, Marcas};
use serde::Serialize;

/// Lo que dejan los códecs con pérdida, aunque el archivo sea un FLAC
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum MarcasDeCompresion {
    /// El archivo ya es con pérdida, va a más de 48 kHz, es muy corto o casi todo es silencio
    #[serde(rename = "SIN_BUSCAR")] SinBuscar,
    #[serde(rename = "NINGUNA")] Ninguna,
    #[serde(rename = "MP3")] Mp3,
    #[serde(rename = "AAC")] Aac,
    #[serde(rename = "VORBIS")] Vorbis,
}

#[derive(Clone, Debug, PartialEq, Serialize)]
pub struct CalidadMedida {
    /// dB, del grave al agudo. La parte i empieza en (i / cuántas)² de la mitad de la frecuencia de muestreo
    pub tonos: Vec<i16>,
    /// dB de graves, voces y agudos, a lo largo de la canción
    pub momentos: Vec<[i16; 3]>,
    /// Lo más agudo que se oye, en Hz
    pub llega_hz: u32,
    /// Dónde se acaban de golpe los agudos. null = bajan poco a poco, o llegan hasta arriba
    pub corte_hz: Option<u32>,
    pub marcas: MarcasDeCompresion,
}

pub struct Medidor {
    busca: BuscaCalidad,
    f32s: Vec<f32>,
}

impl Medidor {
    /// `sin_perdida`: si no, no se buscan las marcas, porque ya se sabe que las tiene
    pub fn nuevo(frecuencia: u32, canales: usize, sin_perdida: bool) -> Option<Self> {
        BuscaCalidad::nuevo(frecuencia, canales, sin_perdida).map(|busca| Self { busca, f32s: Vec::new() })
    }

    pub fn agregar(&mut self, m: &[f64]) {
        self.f32s.clear();
        self.f32s.extend(m.iter().map(|x| *x as f32));
        self.busca.agregar(&self.f32s);
    }

    /// None = muy corta o en silencio
    pub fn terminar(self) -> Option<CalidadMedida> {
        let c = self.busca.terminar()?;
        let db = |v: f64| v.round() as i16;
        Some(CalidadMedida {
            tonos: c.tonos.iter().map(|v| db(*v)).collect(),
            momentos: c.momentos.iter().map(|m| m.map(db)).collect(),
            llega_hz: c.llega.round() as u32,
            corte_hz: c.corte.map(|f| f.round() as u32),
            marcas: match c.marcas {
                Marcas::SinBuscar => MarcasDeCompresion::SinBuscar,
                Marcas::Ninguna => MarcasDeCompresion::Ninguna,
                Marcas::De(Codec::Mp3) => MarcasDeCompresion::Mp3,
                Marcas::De(Codec::Aac) => MarcasDeCompresion::Aac,
                Marcas::De(Codec::Vorbis) => MarcasDeCompresion::Vorbis,
            },
        })
    }
}
