//! `DetectorMusical` con stratum-dsp. Es el único archivo que conoce esa librería.

use stratum_dsp::{analyze_audio, AnalysisConfig, Key};

use super::a44::FRECUENCIA;
use super::musical::{DetectorMusical, Musica, Tonalidad};

pub struct Stratum;

impl DetectorMusical for Stratum {
    fn nombre(&self) -> &'static str {
        "stratum-dsp 2.2.0"
    }

    fn detectar(&self, mono: &[f32]) -> Musica {
        // Una sola llamada: BPM y tonalidad comparten el espectrograma
        let Ok(r) = analyze_audio(mono, FRECUENCIA, &AnalysisConfig::default()) else { return Musica::default() };
        let confianza = |c: f32| if c.is_finite() { c.clamp(0.0, 1.0) as f64 } else { 0.0 };
        Musica {
            // 0 = no encontró ninguno
            bpm: (r.bpm.is_finite() && r.bpm > 0.0).then(|| (r.bpm as f64, confianza(r.bpm_confidence))),
            tonalidad: r.key.map(|k| {
                let (t, menor) = match k { Key::Major(t) => (t, false), Key::Minor(t) => (t, true) };
                (Tonalidad { tonica: (t % 12) as u8, menor }, confianza(r.key_confidence))
            }),
        }
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    /// La versión fija de Cargo.toml es la que dice el nombre
    #[test]
    fn la_version_es_la_de_cargo() {
        let cargo = include_str!("../../Cargo.toml");
        let version = Stratum.nombre().rsplit(' ').next().unwrap();
        assert!(cargo.contains(&format!("stratum-dsp = {{ version = \"={version}\"")), "{version}");
    }

    #[test]
    fn las_notas_son_las_mismas() {
        for t in 0..12u32 {
            for (k, menor) in [(Key::Major(t), false), (Key::Minor(t), true)] {
                assert_eq!(Tonalidad::de_texto(&k.name()), Some(Tonalidad { tonica: t as u8, menor }), "{}", k.name());
                assert_eq!(Tonalidad::de_texto(&k.alphanumeric()), Some(Tonalidad { tonica: t as u8, menor }), "{}", k.alphanumeric());
            }
        }
    }
}
