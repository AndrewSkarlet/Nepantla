//! BPM y tonalidad. La detección va detrás de `DetectorMusical`: para cambiar de librería se escribe otro
//! archivo como cuiclatl.rs, se cambia `detector()` y se sube la versión de BPM y TONALIDAD en la app
//! (ClaseAnalisis), que vuelve a analizar las canciones.

use super::a44::{A44, FRECUENCIA};

/// Una de las 24 tonalidades
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Tonalidad {
    /// 0 = Do … 11 = Si
    pub tonica: u8,
    pub menor: bool,
}

const MAYORES: [&str; 12] = ["C", "Db", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B"];
const MENORES: [&str; 12] = ["C", "C#", "D", "Eb", "E", "F", "F#", "G", "G#", "A", "Bb", "B"];

impl Tonalidad {
    /// «Am», «F#», «Bb»: como se guarda en la app
    pub fn nombre(self) -> String {
        let t = self.tonica as usize % 12;
        if self.menor { format!("{}m", MENORES[t]) } else { MAYORES[t].to_string() }
    }

    /// Lo que escriben los programas en la etiqueta: «Am», «A minor», «G♯m», «Bbmaj», «8A» (Camelot) o «1m»
    /// (Open Key). None = no se entiende, o no tiene («o»)
    pub fn de_texto(s: &str) -> Option<Self> {
        let s = s.trim().replace('♯', "#").replace('♭', "b");
        let digitos = s.len() - s.trim_start_matches(|c: char| c.is_ascii_digit()).len();
        if digitos > 0 {
            let n: i32 = s[..digitos].parse().ok().filter(|n| (1..=12).contains(n))?;
            // En la rueda cada paso es una quinta (7 semitonos). 8B = 1d = Do mayor; 8A = 1m = La menor
            let (quintas, menor) = match s[digitos..].trim().to_ascii_lowercase().as_str() {
                "a" => (n - 8, true),
                "b" => (n - 8, false),
                "m" => (n - 1, true),
                "d" => (n - 1, false),
                _ => return None,
            };
            return Some(Self { tonica: (quintas * 7 + if menor { 9 } else { 0 }).rem_euclid(12) as u8, menor });
        }
        let mut letras = s.chars();
        let base: i32 = match letras.next()?.to_ascii_uppercase() { 'C' => 0, 'D' => 2, 'E' => 4, 'F' => 5, 'G' => 7, 'A' => 9, 'B' => 11, _ => return None };
        let resto = letras.as_str();
        let (altera, resto) = match resto.chars().next() {
            Some('#') => (1, &resto[1..]),
            Some('b') => (-1, &resto[1..]),
            _ => (0, resto),
        };
        let resto = resto.trim_matches(|c: char| c.is_whitespace() || c == '-');
        // «M» sola es mayor y «m» menor: antes de pasar a minúsculas
        let menor = match resto {
            "" | "M" => false,
            "m" => true,
            _ => match resto.to_ascii_lowercase().as_str() {
                "maj" | "major" | "mayor" => false,
                "min" | "minor" | "menor" => true,
                _ => return None,
            },
        };
        Some(Self { tonica: (base + altera).rem_euclid(12) as u8, menor })
    }
}

/// Lo detectado, con su confianza de 0 a 1 (sirve para ordenar; no es una probabilidad exacta)
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Musica {
    /// Su confianza dice qué tan marcado está el ritmo
    pub bpm: Option<(f64, f64)>,
    /// El BPM que sigue si se contó mal (el doble, la mitad…), y qué tan seguro es que `bpm` sea el bueno
    pub otro_bpm: Option<(f64, f64)>,
    pub tonalidad: Option<(Tonalidad, f64)>,
}

pub trait DetectorMusical {
    /// Librería y versión: se guarda con el resultado
    fn nombre(&self) -> &'static str;
    /// `mono`: un tramo de hasta 2 minutos a 44.1 kHz, de −1 a 1
    fn detectar(&self, mono: &[f32]) -> Musica;
}

/// El que se usa
pub fn detector() -> Box<dyn DetectorMusical> {
    Box::new(super::cuiclatl::Cuiclatl)
}

// ---------- El tramo que se analiza ----------

const SEGUNDOS: u64 = 120;
const LARGO: usize = SEGUNDOS as usize * FRECUENCIA as usize;
/// Si no se sabe cuánto dura, se salta la entrada
const ENTRADA_S: u64 = 30;
/// Con menos no hay compases suficientes
const MINIMO_S: usize = 10;

/// Lo que se deja juntar de más antes de tirarlo, para no mover todo en cada bloque
const DE_MAS: usize = 20 * FRECUENCIA as usize;

/// Los 2 minutos del centro: la parte más representativa, sin entrada ni final. El centro sale de lo que el archivo dice durar:
/// si se acaba antes de llegar (dice más de lo que tiene), valen los últimos 2 minutos que hubo
pub struct Tramo {
    a44: A44,
    llevan: u64,
    desde: u64,
    hasta: u64,
    /// No se sabe cuánto dura: se guarda también la entrada, por si no hay más
    a_ciegas: bool,
    audio: Vec<f32>,
    /// Dónde empieza el centro en `audio`. None = aún no se llega
    centro: Option<usize>,
    frecuencia: u32,
}

impl Tramo {
    pub fn nuevo(frecuencia: u32, duracion_ms: Option<u64>) -> Result<Self, String> {
        let f = frecuencia as u64;
        let (desde, hasta) = match duracion_ms {
            Some(d) => { let desde = (d.saturating_sub(SEGUNDOS * 1000) / 2).saturating_mul(f) / 1000; (desde, desde + SEGUNDOS * f) }
            None => (0, (ENTRADA_S + SEGUNDOS) * f),
        };
        Ok(Self { a44: A44::nuevo(frecuencia)?, llevan: 0, desde, hasta, a_ciegas: duracion_ms.is_none(), audio: Vec::new(), centro: (desde == 0).then_some(0), frecuencia })
    }

    pub fn agregar(&mut self, mono: &[f64]) -> Result<(), String> {
        let (a, b) = (self.llevan, self.llevan + mono.len() as u64);
        self.llevan = b;
        let (i, f) = ((self.desde.clamp(a, b) - a) as usize, (self.hasta.clamp(a, b) - a) as usize);
        if i > 0 {
            self.a44.pasar(&mono[..i], &mut self.audio)?;
        }
        if f > i {
            if self.centro.is_none() {
                // El centro empieza de cero: así no depende de lo que hubo antes
                self.a44.vaciar(&mut self.audio)?;
                self.a44 = A44::nuevo(self.frecuencia)?;
                self.centro = Some(self.audio.len());
            }
            self.a44.pasar(&mono[i..f], &mut self.audio)?;
        }
        // De lo anterior al centro solo se guarda lo que haría falta
        let sobra = self.audio.len().saturating_sub(LARGO).min(self.centro.unwrap_or(usize::MAX));
        if sobra > DE_MAS {
            self.audio.drain(..sobra);
            self.centro = self.centro.map(|c| c - sobra);
        }
        Ok(())
    }

    /// None = muy corto
    pub fn terminar(mut self) -> Option<Vec<f32>> {
        self.a44.vaciar(&mut self.audio).ok()?;
        // Entero, o le falta menos de un segundo
        let centro = self.centro.filter(|c| self.audio.len() - c + FRECUENCIA as usize >= LARGO);
        let quitar = centro.unwrap_or(if self.a_ciegas { 0 } else { self.audio.len().saturating_sub(LARGO) });
        self.audio.drain(..quitar);
        if self.a_ciegas && self.audio.len() > LARGO {
            let quitar = (self.audio.len() - LARGO).min(ENTRADA_S as usize * FRECUENCIA as usize);
            self.audio.drain(..quitar);
        }
        (self.audio.len() >= MINIMO_S * FRECUENCIA as usize).then_some(self.audio)
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    #[test]
    fn tonalidad_de_las_etiquetas() {
        let n = |s: &str| Tonalidad::de_texto(s).map(|t| t.nombre());
        for (texto, nombre) in [("Am", "Am"), ("A minor", "Am"), ("a min", "Am"), ("C", "C"), ("CM", "C"), ("Cmaj", "C"), ("Bb major", "Bb"), ("A#", "Bb"), ("G♯m", "G#m"),
            ("Abm", "G#m"), ("F#m", "F#m"), ("Gb", "F#"), ("Cb", "B"), ("8A", "Am"), ("08B", "C"), ("1m", "Am"), ("1d", "C"), ("12A", "C#m"), ("5a", "Cm"), ("6d", "B"), ("9B", "G"), (" Dm ", "Dm")] {
            assert_eq!(n(texto).as_deref(), Some(nombre), "{texto}");
        }
        for malo in ["", "o", "H", "13A", "0A", "8C", "Amarillo", "Cm7", "ñ", "8"] {
            assert_eq!(n(malo), None, "{malo}");
        }
        // Las 24 se escriben y se leen igual
        for t in (0..24u8).map(|i| Tonalidad { tonica: i % 12, menor: i >= 12 }) {
            assert_eq!(Tonalidad::de_texto(&t.nombre()), Some(t));
        }
    }

    #[test]
    fn el_tramo_es_el_del_centro() {
        let f = FRECUENCIA as usize;
        // Cada muestra dice en qué segundo está
        let cancion: Vec<f64> = (0..300 * f).map(|i| (i / f) as f64).collect();
        let de = |segundos: usize, dicho: Option<u64>| {
            let mut t = Tramo::nuevo(FRECUENCIA, dicho).unwrap();
            for trozo in cancion[..segundos * f].chunks(4_096) { t.agregar(trozo).unwrap(); }
            t.terminar().map(|a| (a[0] as usize, a[a.len() - 1] as usize, a.len() / f))
        };
        assert_eq!(de(300, Some(300_000)), Some((90, 209, 120)));
        assert_eq!(de(60, Some(60_000)), Some((0, 59, 60)));
        assert_eq!(de(9, Some(9_000)), None);
        // Sin saber cuánto dura: tras 30 s de entrada; si no llega, lo que haya
        assert_eq!(de(300, None), Some((30, 149, 120)));
        assert_eq!(de(130, None), Some((10, 129, 120)));
        assert_eq!(de(60, None), Some((0, 59, 60)));
        // Dice que dura más de lo que tiene: los últimos 2 minutos que hubo
        for dicho in [420_000, 1_200_000, u64::MAX] {
            assert_eq!(de(180, Some(dicho)), Some((60, 179, 120)), "{dicho}");
        }
        assert_eq!(de(300, Some(1_200_000)), Some((180, 299, 120)));
        assert_eq!(de(40, Some(1_200_000)), Some((0, 39, 40)));
        assert_eq!(de(9, Some(1_200_000)), None);
    }

    /// Lo que hay antes no cambia el centro, tampoco al pasarlo a 44.1 kHz
    #[test]
    fn el_centro_no_depende_de_lo_anterior() {
        let f = 48_000;
        let ruido: Vec<f64> = (0..200 * f).map(|i| ((i as u32).wrapping_mul(2_654_435_761).rotate_left(9) as i32) as f64 / 4e9).collect();
        let mut t = Tramo::nuevo(f as u32, Some(200_000)).unwrap();
        for trozo in ruido.chunks(5_000) { t.agregar(trozo).unwrap(); }
        assert!(t.audio.capacity() < 4 * LARGO);
        let (mut a44, mut solo) = (A44::nuevo(f as u32).unwrap(), Vec::new());
        a44.pasar(&ruido[40 * f..160 * f], &mut solo).unwrap();
        a44.vaciar(&mut solo).unwrap();
        assert!(t.terminar().unwrap() == solo);
    }
}
