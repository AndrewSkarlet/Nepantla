//! Una canción entera en memoria, a la frecuencia de salida: el scratch va a cualquier punto y al revés, y ningún
//! decodificador puede seguirlo leyendo del archivo.

use std::sync::atomic::{AtomicBool, AtomicU64, AtomicU8, Ordering::Relaxed};

use symphonia::core::io::MediaSource;

use crate::contratos::{a_estereo, ErrorMotor};
use crate::decodificador::{self, Entrega, FinDecodificacion, SIN_BUSQUEDA};
use crate::diagnostico::metricas::Metricas;
use super::ritmo::Rejilla;
use crate::remuestreo::{self, CalidadSoxr, FaseSoxr, Remuestreador};

/// Va en 16 bits para que quepan dos: a 48 kHz son 11.5 MB por minuto
pub const MINUTOS_MAX: u64 = 15;
/// Lo que se guarda va 1 dB más bajo: un MP3 o el remuestreo pasan un poco de 1.0, y así no se recorta
const ESCALA: f64 = 32_767.0 / 1.122_018_454_301_963_3;
const DE_ENTERO: f32 = (1.0 / ESCALA) as f32;
/// Puntos del dibujo de la onda entera
pub const PUNTOS_ONDA: usize = 400;
/// Y del que corre, por segundo de canción
pub const PUNTOS_POR_SEGUNDO: usize = 150;
/// Por debajo de esto, el dibujo lo cuenta como bombo o bajo
const GRAVES_HZ: f64 = 150.0;

pub struct Cancion {
    muestras: Vec<i16>,
    pub frecuencia: u32,
}

impl Cancion {
    pub fn frames(&self) -> usize { self.muestras.len() / 2 }

    /// (izquierda, derecha) del frame `i`; fuera de la canción, silencio
    #[inline]
    pub fn frame(&self, i: i64) -> (f32, f32) {
        let Some(k) = usize::try_from(i).ok().and_then(|i| i.checked_mul(2)) else { return (0.0, 0.0) };
        match self.muestras.get(k..k + 2) {
            Some(m) => (m[0] as f32 * DE_ENTERO, m[1] as f32 * DE_ENTERO),
            None => (0.0, 0.0),
        }
    }

    /// El pico (0 a 100) de cada trozo, para dibujar la onda
    pub fn onda(&self) -> Vec<u8> {
        let frames = self.frames();
        (0..PUNTOS_ONDA).map(|p| {
            let tramo = &self.muestras[frames * p / PUNTOS_ONDA * 2..frames * (p + 1) / PUNTOS_ONDA * 2];
            let pico = tramo.iter().map(|m| m.unsigned_abs()).max().unwrap_or(0);
            (pico as f32 * DE_ENTERO * 100.0).round().min(100.0) as u8
        }).collect()
    }

    /// La onda de cerca: el pico de todo y el de los graves en cada punto. Una letra por punto, de «(» (0) a «Z» (50):
    /// son decenas de miles, y como números el JSON tardaría en leerse
    pub fn detalle(&self) -> (String, String) {
        let trozo = (self.frecuencia as usize / PUNTOS_POR_SEGUNDO).max(1) * 2;
        let a = (1.0 - (-std::f64::consts::TAU * GRAVES_HZ / self.frecuencia as f64).exp()) as f32;
        let letra = |x: f32| (b'(' + (x * 50.0).round().clamp(0.0, 50.0) as u8) as char;
        let (mut z1, mut z2) = (0f32, 0f32);
        self.muestras.chunks(trozo).map(|t| {
            let (mut pico, mut graves) = (0f32, 0f32);
            for m in t.chunks_exact(2) {
                let (i, d) = (m[0] as f32 * DE_ENTERO, m[1] as f32 * DE_ENTERO);
                pico = pico.max(i.abs()).max(d.abs());
                z1 += ((i + d) / 2.0 - z1) * a;
                z2 += (z1 - z2) * a;
                graves = graves.max(z2.abs());
            }
            (letra(pico), letra(graves))
        }).unzip()
    }

    /// Cuánto dura de verdad cada punto de `detalle`: 44 100 no se divide entre todo
    pub fn puntos_por_segundo(&self) -> f64 { self.frecuencia as f64 / (self.frecuencia as usize / PUNTOS_POR_SEGUNDO).max(1) as f64 }

    /// Dónde caen los golpes. Sin `bpm` se busca también. Tarda varios segundos: en un hilo de fondo, y la canción ya se
    /// puede tocar. Ok(None) = no tiene un ritmo claro
    pub fn golpes(&self, bpm: Option<f64>, parar: &AtomicBool) -> Result<Option<Rejilla>, ErrorMotor> {
        let mut mono = Vec::with_capacity(1 << 16);
        let mut por_trozos = |dar: &mut dyn FnMut(&[f32])| {
            for t in self.muestras.chunks(1 << 17) {
                if parar.load(Relaxed) { return Err(ErrorMotor::fatal("CARGA_CANCELADA", "Se eligió otra canción")); }
                mono.clear();
                mono.extend(t.chunks_exact(2).map(|m| (m[0] as f32 + m[1] as f32) * 0.5 * DE_ENTERO));
                dar(&mono);
            }
            Ok(())
        };
        let bpm = match bpm {
            Some(b) => b,
            None => {
                let Some(mut a) = nepantla_cuiclatl::Analizador::nuevo(self.frecuencia) else { return Ok(None) };
                por_trozos(&mut |m| a.agregar(m))?;
                let Some(b) = a.terminar().bpm else { return Ok(None) };
                b.valor
            }
        };
        let Some(mut b) = nepantla_cuiclatl::BuscaGolpes::nuevo(self.frecuencia) else { return Ok(None) };
        por_trozos(&mut |m| b.agregar(m))?;
        Ok(match b.terminar(bpm) {
            Some(g) => Rejilla::nueva(g.valor.primero, g.valor.cada, g.confianza),
            // Con el puro BPM ya hay bucles; el primer golpe se pone a mano
            None => Rejilla::nueva(0.0, 60.0 / bpm, 0.0),
        })
    }

    fn agregar(&mut self, datos: &[f64]) -> Result<(), ErrorMotor> {
        if (self.muestras.len() + datos.len()) as u64 / 2 > MINUTOS_MAX * 60 * self.frecuencia as u64 {
            return Err(ErrorMotor::fatal("CANCION_LARGA", format!("La consola acepta canciones de hasta {MINUTOS_MAX} minutos")));
        }
        // Sin memoria se avisa: pedirla sin más cerraría la app
        self.muestras.try_reserve(datos.len()).map_err(|_| sin_memoria())?;
        // `as` satura, y un NaN es 0
        self.muestras.extend(datos.iter().map(|x| (x * ESCALA).round() as i16));
        Ok(())
    }

    #[cfg(test)]
    pub fn de_muestras(datos: &[f64], frecuencia: u32) -> Self {
        let mut c = Self { muestras: Vec::new(), frecuencia };
        c.agregar(datos).unwrap();
        c
    }
}

fn sin_memoria() -> ErrorMotor {
    ErrorMotor::fatal("SIN_MEMORIA", "No hay memoria para esta canción")
}

/// Decodifica la canción entera. `avance`: 0 a 100, si el archivo dice cuánto dura
pub fn leer(fuente: Box<dyn MediaSource>, extension: &str, frecuencia: u32, parar: &AtomicBool, avance: &AtomicU8) -> Result<Cancion, ErrorMotor> {
    let mut abierto = decodificador::abrir(fuente, extension)?;
    let origen = abierto.info.frecuencia.filter(|f| crate::salida::plan::frecuencia_soportada(*f))
        .ok_or_else(|| ErrorMotor::fatal("FRECUENCIA_NO_SOPORTADA", "El archivo no dice su frecuencia, o el motor no la acepta"))?;
    // Alta y no la máxima: aquí alguien espera a que cargue
    let calidad = Remuestreador::Soxr { calidad: CalidadSoxr::Alta, fase: FaseSoxr::Lineal, empinado: false };
    let mut convertidor = remuestreo::crear(calidad, origen, frecuencia).map_err(|e| ErrorMotor::fatal("REMUESTREO", e))?;
    let mut cancion = Cancion { muestras: Vec::new(), frecuencia };
    let total = abierto.frames_totales();
    if let Some(n) = total {
        // De una vez: creciendo a trozos habría un momento con dos copias. Lo que diga el archivo no pasa del tope
        let n = (n as f64 * frecuencia as f64 / origen as f64) as u64 + 1024;
        let n = n.min(MINUTOS_MAX * 60 * frecuencia as u64) as usize;
        cancion.muestras.try_reserve_exact(n * 2).map_err(|_| sin_memoria())?;
    }
    let metricas = Metricas::nuevas();
    let (mut estereo, mut convertido) = (Vec::new(), Vec::new());
    let mut leidos = 0u64;
    let mut fallo = None;
    let fin = decodificador::decodificar_en_linea(&mut abierto, &metricas, parar, &AtomicU64::new(SIN_BUSQUEDA), |e| {
        let Entrega::Audio(m, canales) = e else { return true };
        leidos += (m.len() / canales.max(1)) as u64;
        if let Some(t) = total { avance.store((leidos * 100 / t.max(1)).min(100) as u8, Relaxed); }
        a_estereo(m, canales, &mut estereo);
        let r = match &mut convertidor {
            None => cancion.agregar(&estereo),
            Some(c) => {
                convertido.clear();
                c.procesar(&estereo, &mut convertido).map_err(|e| ErrorMotor::fatal("REMUESTREO", e)).and_then(|_| cancion.agregar(&convertido))
            }
        };
        fallo = r.err();
        fallo.is_none()
    }, |_, _, _| {});
    if let Some(e) = fallo { return Err(e); }
    if parar.load(Relaxed) { return Err(ErrorMotor::fatal("CARGA_CANCELADA", "Se eligió otra canción")); }
    match fin {
        FinDecodificacion::ErrorLectura(m) => return Err(ErrorMotor::fatal("ERROR_LECTURA", m)),
        FinDecodificacion::ErrorFatal(m) if cancion.muestras.is_empty() => return Err(ErrorMotor::fatal("NO_SE_DECODIFICA", m)),
        // Cortada o dañada: suena lo que tiene
        _ => {}
    }
    if let Some(c) = &mut convertidor {
        convertido.clear();
        c.vaciar(&mut convertido).map_err(|e| ErrorMotor::fatal("REMUESTREO", e))?;
        cancion.agregar(&convertido)?;
    }
    if cancion.muestras.is_empty() { return Err(ErrorMotor::fatal("SIN_AUDIO", "El archivo no tiene audio")); }
    Ok(cancion)
}
