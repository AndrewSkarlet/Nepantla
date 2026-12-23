//! Mono a 44.1 kHz: la frecuencia con la que se afinaron la huella y el BPM. Más arriba gastan mucho más, y
//! el BPM sale mal (a 96 kHz, 1.2 GB de memoria por canción).

use crate::remuestreo::{self, CalidadSoxr, Convertidor, FaseSoxr, Remuestreador};

pub const FRECUENCIA: u32 = 44_100;

pub struct A44 {
    /// None = ya está a 44.1 kHz
    conversor: Option<Box<dyn Convertidor>>,
    entra: Vec<f64>,
    sale: Vec<f64>,
}

impl A44 {
    pub fn nuevo(frecuencia: u32) -> Result<Self, String> {
        let soxr = Remuestreador::Soxr { calidad: CalidadSoxr::Media, fase: FaseSoxr::Lineal, empinado: false };
        Ok(Self { conversor: remuestreo::crear(soxr, frecuencia, FRECUENCIA)?, entra: Vec::new(), sale: Vec::new() })
    }

    /// Agrega a `salida` lo que ya esté convertido
    pub fn pasar(&mut self, mono: &[f64], salida: &mut Vec<f32>) -> Result<(), String> {
        let Some(c) = &mut self.conversor else {
            salida.extend(mono.iter().map(|x| *x as f32));
            return Ok(());
        };
        // Los conversores del motor son estéreo: el mismo canal dos veces
        self.entra.clear();
        self.entra.extend(mono.iter().flat_map(|x| [*x, *x]));
        self.sale.clear();
        c.procesar(&self.entra, &mut self.sale)?;
        salida.extend(self.sale.iter().step_by(2).map(|x| *x as f32));
        Ok(())
    }

    /// Lo que queda dentro del filtro
    pub fn vaciar(&mut self, salida: &mut Vec<f32>) -> Result<(), String> {
        if let Some(c) = &mut self.conversor {
            self.sale.clear();
            c.vaciar(&mut self.sale)?;
            salida.extend(self.sale.iter().step_by(2).map(|x| *x as f32));
        }
        Ok(())
    }
}
