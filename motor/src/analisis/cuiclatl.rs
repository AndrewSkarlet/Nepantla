//! `DetectorMusical` con Nepantla Cuiclatl. Es el único archivo que conoce esa librería.

use super::a44::FRECUENCIA;
use super::musical::{DetectorMusical, Musica, Tonalidad};

pub struct Cuiclatl;

impl DetectorMusical for Cuiclatl {
    fn nombre(&self) -> &'static str {
        "cuiclatl 0.5.0"
    }

    fn detectar(&self, mono: &[f32]) -> Musica {
        let a = nepantla_cuiclatl::analizar(mono, FRECUENCIA);
        Musica {
            bpm: a.bpm.map(|b| (b.valor, b.confianza)),
            otro_bpm: a.otro_bpm.map(|o| (o.valor, o.confianza_en_el_elegido)),
            tonalidad: a.tonalidad.map(|t| (Tonalidad { tonica: t.valor.tonica, menor: t.valor.menor }, t.confianza)),
        }
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    /// La versión que se compila es la que dice el nombre, que se guarda con cada canción
    #[test]
    fn la_version_es_la_de_cargo() {
        let lock = include_str!("../../Cargo.lock").replace('\r', "");
        let version = Cuiclatl.nombre().rsplit(' ').next().unwrap();
        assert!(lock.contains(&format!("name = \"nepantla-cuiclatl\"\nversion = \"{version}\"")), "{version}");
    }

    #[test]
    fn las_notas_son_las_mismas() {
        for t in nepantla_cuiclatl::Tonalidad::todas() {
            let aqui = Tonalidad { tonica: t.tonica, menor: t.menor };
            assert_eq!((aqui.nombre(), Tonalidad::de_texto(&t.camelot())), (t.nombre(), Some(aqui)));
        }
    }
}
