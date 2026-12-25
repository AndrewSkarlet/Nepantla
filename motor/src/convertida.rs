//! Una canción pasada a la frecuencia y los canales de otra, para que suenen como una sola pista (un Ogg con varias canciones
//! de distinto formato, ver `contenedores`).
//!
//! La abre y la decodifica el motor de siempre, así que sus recortes, sus daños y sus saltos son los de una canción suelta.
//! Aquí solo se mezclan los canales, se cambia la frecuencia y se cuentan los frames.

use std::io::ErrorKind;
use std::sync::atomic::{AtomicBool, AtomicU64};

use symphonia::core::errors::{Error as ErrorSym, Result, SeekErrorKind};
use symphonia::core::io::MediaSource;

use crate::contratos::{a_estereo, Downmix, FL, FR};
use crate::decodificador::{self, Abierto, Entrega, FinDecodificacion, SIN_BUSQUEDA};
use crate::diagnostico::metricas::Metricas;
use crate::remuestreo::{CalidadSoxr, Convertidor, FaseSoxr, Remuestreador};

/// Lo más que se entrega de una vez
pub const FRAMES_MAX: usize = 4_096;

/// Lo que puede sobrar o faltar al final por redondear: más que esto es que de verdad falta audio
const REDONDEO: u64 = 64;

/// El formato al que se pasa
#[derive(Clone)]
pub struct Destino {
    pub frecuencia: u32,
    pub canales: usize,
    /// Las de cada canal (bits de `Position`); vacío = no se saben
    pub posiciones: Vec<u64>,
}

pub struct Convertida {
    abierto: Abierto,
    destino: Destino,
    frecuencia: u32,
    mezcla: Option<Downmix>,
    /// Uno por cada dos canales. Vacío: la frecuencia es la misma
    conversores: Vec<Box<dyn Convertidor>>,
    /// Cuántos frames tiene, ya convertida
    frames: u64,
    /// El que sigue
    en: u64,
    /// Convertido y sin entregar, y cuántos frames de ahí van antes de lo que se buscó
    listo: Vec<f64>,
    sobran: u64,
    fin: Option<FinDecodificacion>,
    metricas: Metricas,
}

impl Convertida {
    /// `frames`: cuántos suenan de ella, a su frecuencia. None: no se puede abrir
    pub fn abrir(fuente: Box<dyn MediaSource>, extension: &str, destino: Destino, frames: u64) -> Option<Self> {
        let abierto = decodificador::abrir(fuente, extension).ok()?;
        let frecuencia = abierto.info.frecuencia.filter(|f| *f > 0)?;
        let frames = pasar(frames, frecuencia, destino.frecuencia);
        let mezcla = (abierto.posiciones.len() > 2).then(|| Downmix::para(&abierto.posiciones));
        let mut c = Self { abierto, frecuencia, mezcla, conversores: Vec::new(), frames, en: 0, listo: Vec::new(), sobran: 0, fin: None, metricas: Metricas::nuevas(), destino };
        c.reiniciar().ok()?;
        Some(c)
    }

    pub fn frames(&self) -> u64 {
        self.frames
    }

    fn reiniciar(&mut self) -> Result<()> {
        (self.fin, self.sobran) = (None, 0);
        self.listo.clear();
        self.conversores.clear();
        let calidad = Remuestreador::Soxr { calidad: CalidadSoxr::MuyAlta, fase: FaseSoxr::Lineal, empinado: false };
        for _ in 0..self.destino.canales.div_ceil(2) {
            let c = crate::remuestreo::crear(calidad, self.frecuencia, self.destino.frecuencia).map_err(otro)?;
            self.conversores.extend(c);
        }
        Ok(())
    }

    /// Los frames que siguen, entrelazados, y el número del primero. None = se acabó
    pub fn siguiente(&mut self) -> Result<Option<(u64, Vec<f64>)>> {
        let canales = self.destino.canales;
        loop {
            let hay = (self.listo.len() / canales) as u64;
            let quitar = self.sobran.min(hay);
            self.sobran -= quitar;
            self.listo.drain(..quitar as usize * canales);
            let n = (hay - quitar).min(self.frames.saturating_sub(self.en)).min(FRAMES_MAX as u64);
            if n > 0 {
                let en = self.en;
                self.en += n;
                return Ok(Some((en, self.listo.drain(..n as usize * canales).collect())));
            }
            if self.en >= self.frames {
                return Ok(None);
            }
            match &self.fin {
                None => self.decodificar(None).map(|_| ())?,
                Some(FinDecodificacion::FinNormal) if self.frames - self.en <= REDONDEO => {
                    self.listo.resize((self.frames - self.en) as usize * canales, 0.0);
                }
                Some(FinDecodificacion::FinNormal | FinDecodificacion::Detenido) => return Ok(None),
                Some(FinDecodificacion::ArchivoIncompleto { .. }) => return Err(ErrorSym::IoError(ErrorKind::UnexpectedEof.into())),
                Some(FinDecodificacion::ErrorLectura(e)) => return Err(otro(e.clone())),
                Some(FinDecodificacion::ErrorFatal(_)) => return Err(ErrorSym::DecodeError("one of the songs of the file")),
            }
        }
    }

    /// Lo próximo que entrega `siguiente` es ese frame. Devuelve en cuál quedó: tras un daño puede ser otro
    pub fn buscar(&mut self, frame: u64) -> Result<u64> {
        self.reiniciar()?;
        // Un poco antes, para que el filtro llegue con lo suyo. Y en un múltiplo de 200 ms, que cae en un frame exacto en las dos
        // frecuencias: así lo que sale es lo mismo que sin saltar
        let ms = (pasar(frame, self.destino.frecuencia, 1_000).saturating_sub(100)) / 200 * 200;
        let real = self.decodificar(Some(ms))?.ok_or(ErrorSym::SeekError(SeekErrorKind::Unseekable))?;
        let desde = pasar(real, self.frecuencia, self.destino.frecuencia);
        self.sobran = frame.saturating_sub(desde);
        self.en = frame.max(desde);
        Ok(self.en)
    }

    /// Decodifica y convierte un trozo. Con `ms`, primero busca, y devuelve el frame en que cayó
    fn decodificar(&mut self, ms: Option<u64>) -> Result<Option<u64>> {
        let (parar, buscar) = (AtomicBool::new(false), AtomicU64::new(ms.unwrap_or(SIN_BUSQUEDA)));
        let (mut real, mut trozo, mut canales) = (None, Vec::new(), 0);
        let fin = decodificador::decodificar_en_linea(&mut self.abierto, &self.metricas, &parar, &buscar, |e| match e {
            Entrega::Busqueda { frame, .. } => {
                real = Some(frame);
                true
            }
            Entrega::Audio(x, c) => {
                trozo.extend_from_slice(x);
                canales = c;
                false
            }
            Entrega::Convertido(_) => true,
        }, |_, _, _| {});
        if canales > 0 {
            let mezclado = self.mezclar(trozo, canales);
            self.convertir(Some(mezclado))?;
        }
        if fin != FinDecodificacion::Detenido {
            self.convertir(None)?;
            self.fin = Some(fin);
        }
        Ok(real)
    }

    fn mezclar(&self, trozo: Vec<f64>, canales: usize) -> Vec<f64> {
        let destino = self.destino.canales;
        if canales == destino {
            return trozo;
        }
        let mut estereo = Vec::with_capacity(trozo.len() / canales * 2);
        match self.mezcla.as_ref().filter(|m| m.canales() == canales) {
            Some(m) => m.aplicar(&trozo, &mut estereo),
            None => { a_estereo(&trozo, canales, &mut estereo); }
        }
        let pares = estereo.chunks_exact(2);
        match destino {
            1 => pares.map(|p| (p[0] + p[1]) / 2.0).collect(),
            2 => estereo,
            // En los dos de adelante, y los demás en silencio
            _ => {
                let donde = |p: u64, si_no: usize| self.destino.posiciones.iter().position(|x| *x == p).unwrap_or(si_no);
                let (izq, der) = (donde(FL, 0), donde(FR, 1));
                let mut todos = vec![0.0; pares.len() * destino];
                for (frame, p) in todos.chunks_exact_mut(destino).zip(pares) {
                    (frame[izq], frame[der]) = (p[0], p[1]);
                }
                todos
            }
        }
    }

    /// None: ya no hay más, y sale lo que quede en los filtros
    fn convertir(&mut self, trozo: Option<Vec<f64>>) -> Result<()> {
        if self.conversores.is_empty() {
            self.listo.extend(trozo.unwrap_or_default());
            return Ok(());
        }
        let canales = self.destino.canales;
        let mut pares = Vec::new();
        for (i, c) in self.conversores.iter_mut().enumerate() {
            let mut par = Vec::new();
            match &trozo {
                Some(t) => {
                    let entrada: Vec<f64> = t.chunks_exact(canales).flat_map(|f| [f[2 * i], f.get(2 * i + 1).copied().unwrap_or(0.0)]).collect();
                    c.procesar(&entrada, &mut par)
                }
                None => c.vaciar(&mut par),
            }.map_err(otro)?;
            pares.push(par);
        }
        // Todos llevan lo mismo recibido, así que dan los mismos frames
        let frames = pares.iter().map(|p| p.len() / 2).min().unwrap_or(0);
        self.listo.extend((0..frames).flat_map(|f| (0..canales).map(move |c| (f, c))).map(|(f, c)| pares[c / 2][2 * f + c % 2]));
        Ok(())
    }
}

fn otro(e: String) -> ErrorSym {
    ErrorSym::IoError(std::io::Error::other(e))
}

/// Frames de una frecuencia a otra
fn pasar(frames: u64, de: u32, a: u32) -> u64 {
    ((frames as u128 * a as u128 + de as u128 / 2) / de.max(1) as u128).min(u64::MAX as u128) as u64
}
