//! Huella de audio (Chromaprint, la de AcoustID) de los primeros 2 minutos: la misma canción da casi la misma
//! huella aunque cambien el formato, el bitrate o las etiquetas.

use rusty_chromaprint::{Configuration, FingerprintCompressor, Fingerprinter};

use super::a44::{A44, FRECUENCIA};

/// Lo que mira `fpcalc`, el programa de AcoustID
const SEGUNDOS: usize = 120;

pub struct Huella {
    configuracion: Configuration,
    calculo: Fingerprinter,
    /// Frames que faltan, a la frecuencia que entra
    faltan: usize,
    canales: usize,
    /// Más de 48 kHz (hi-res y DSD): primero a 44.1. A 48 o menos entra tal cual, como en fpcalc
    bajar: Option<A44>,
    mono: Vec<f32>,
    enteros: Vec<i16>,
}

fn a_i16(x: f64) -> i16 {
    (x * 32_768.0).clamp(-32_768.0, 32_767.0) as i16
}

impl Huella {
    pub fn nueva(frecuencia: u32, canales: usize) -> Result<Self, String> {
        let bajar = if frecuencia > 48_000 { Some(A44::nuevo(frecuencia)?) } else { None };
        // El algoritmo por defecto de Chromaprint, el que entiende AcoustID
        let configuracion = Configuration::preset_test2();
        let mut calculo = Fingerprinter::new(&configuracion);
        let (f, c) = if bajar.is_some() { (FRECUENCIA, 1) } else { (frecuencia, canales as u32) };
        calculo.start(f, c).map_err(|e| format!("Chromaprint: {e:?}"))?;
        Ok(Self { configuracion, calculo, faltan: frecuencia as usize * SEGUNDOS, canales, bajar, mono: Vec::new(), enteros: Vec::new() })
    }

    /// El mismo trozo, entrelazado y en mono
    pub fn agregar(&mut self, m: &[f64], mono: &[f64]) -> Result<(), String> {
        let n = mono.len().min(self.faltan);
        if n == 0 {
            return Ok(());
        }
        self.faltan -= n;
        self.enteros.clear();
        match &mut self.bajar {
            None => self.enteros.extend(m[..n * self.canales].iter().map(|x| a_i16(*x))),
            Some(b) => {
                self.mono.clear();
                b.pasar(&mono[..n], &mut self.mono)?;
                self.enteros.extend(self.mono.iter().map(|x| a_i16(*x as f64)));
            }
        }
        self.calculo.consume(&self.enteros);
        Ok(())
    }

    /// Comprimida y en base64, como la da fpcalc. None = muy corto
    pub fn terminar(mut self) -> Option<String> {
        if let Some(mut b) = self.bajar.take() {
            self.mono.clear();
            b.vaciar(&mut self.mono).ok()?;
            self.enteros.clear();
            self.enteros.extend(self.mono.iter().map(|x| a_i16(*x as f64)));
            self.calculo.consume(&self.enteros);
        }
        self.calculo.finish();
        let huella = self.calculo.fingerprint();
        (!huella.is_empty()).then(|| base64(&FingerprintCompressor::from(&self.configuracion).compress(huella)))
    }
}

/// Base64 para direcciones web, sin relleno
fn base64(d: &[u8]) -> String {
    const LETRAS: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    let mut s = String::with_capacity(d.len().div_ceil(3) * 4);
    for c in d.chunks(3) {
        let n = (c[0] as u32) << 16 | (*c.get(1).unwrap_or(&0) as u32) << 8 | *c.get(2).unwrap_or(&0) as u32;
        for i in 0..=c.len() {
            s.push(LETRAS[(n >> (18 - 6 * i)) as usize & 63] as char);
        }
    }
    s
}

#[cfg(test)]
mod pruebas {
    #[test]
    fn base64_como_el_de_acoustid() {
        assert_eq!([&b""[..], b"f", b"fo", b"foo", b"foob"].map(super::base64), ["", "Zg", "Zm8", "Zm9v", "Zm9vYg"]);
        assert_eq!(super::base64(&[0xff, 0xef, 0xfe]), "_-_-");
    }
}
