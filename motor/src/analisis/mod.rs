//! Análisis de la biblioteca (0.28.0): el archivo se decodifica completo una sola vez y de ahí salen los
//! daños y todas las medidas. Solo lee: nunca escribe en los archivos del usuario. Para correr en un hilo
//! de fondo, de uno en uno.

mod a44;
mod calidad;
mod cuiclatl;
mod huella;
pub mod medidas;
pub mod musical;

use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::Relaxed};
use std::time::{Duration, Instant};

use ebur128::{EbuR128, Mode};
use serde::Serialize;

use crate::contratos::ErrorMotor;
use crate::decodificador::{self, Abierto, Entrega, FinDecodificacion};
use crate::diagnostico::eventos::codigo;

/// Descripciones de daños que se guardan; los demás solo se cuentan
const DETALLES_MAX: usize = 10;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum EstadoArchivo {
    #[serde(rename = "BIEN")] Bien,
    #[serde(rename = "DANADO")] Danado,
    /// Core no lee ese formato (HE-AAC, DTS…): no se sabe si está bien
    #[serde(rename = "NO_COMPATIBLE")] NoCompatible,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum MotivoDano {
    /// La cabecera o el contenedor no se entienden: no suena nada
    #[serde(rename = "NO_ABRE")] NoAbre,
    /// Se corta antes de lo que declara
    #[serde(rename = "INCOMPLETO")] Incompleto,
    /// Trozos ilegibles o que faltan en medio
    #[serde(rename = "DATOS_DANADOS")] DatosDanados,
    /// El decodificador se rinde a medias
    #[serde(rename = "NO_SE_DECODIFICA")] NoSeDecodifica,
    /// Todo se lee, pero no es el audio que se guardó: el MD5 que trae el FLAC es otro
    #[serde(rename = "SUMA_DISTINTA")] SumaDistinta,
}

/// Lo que se sabe de un archivo tras decodificarlo entero. Lo que no se pudo medir va en null
#[derive(Clone, Debug, PartialEq, Serialize)]
pub struct InformeArchivo {
    pub estado: EstadoArchivo,
    pub motivo: Option<MotivoDano>,
    /// Qué se encontró, en texto («Datos dañados en 5851 ms: se perdieron 105 ms…»)
    pub detalles: Vec<String>,
    pub danos: u64,
    /// Las medidas son solo de una parte del audio
    pub parcial: bool,
    pub frecuencia: Option<u32>,
    pub canales: Option<u16>,
    pub duracion_ms: Option<u64>,
    /// Sonoridad integrada (EBU R128) y su rango (LRA, EBU Tech 3342)
    pub lufs: Option<f64>,
    pub rango_sonoridad_lu: Option<f64>,
    /// Lineales: 1.0 = 0 dBFS
    pub pico_real: Option<f64>,
    pub pico_muestra: Option<f64>,
    pub muestras_recortadas: Option<u64>,
    pub rango_dinamico_db: Option<f64>,
    /// 0 a 1
    pub energia: Option<f64>,
    /// null = no se llegó a abrir
    pub sin_perdida: Option<bool>,
    /// Los que dice el archivo, y cuántos llevan música. Solo en lo entero y sin pérdida
    pub bits: Option<u32>,
    pub bits_con_musica: Option<u32>,
    /// Si el audio es el que dice el MD5 del FLAC. null = no trae, o no se pudo comprobar
    pub suma_md5: Option<bool>,
    /// El espectro, hasta dónde llega y si tiene marcas de compresión
    pub calidad: Option<calidad::CalidadMedida>,
    /// Chromaprint de los primeros 2 minutos, como la da fpcalc (AcoustID)
    pub huella: Option<String>,
    /// Lo detectado y su confianza (0 a 1), y con qué librería
    pub bpm: Option<f64>,
    pub bpm_confianza: Option<f64>,
    /// El que sigue si se contó mal, y qué tan seguro es que `bpm` sea el bueno. `bpm_confianza` solo habla del ritmo
    pub bpm_otro: Option<f64>,
    pub bpm_confianza_cuenta: Option<f64>,
    /// «Am», «F#»…
    pub tonalidad: Option<String>,
    pub tonalidad_confianza: Option<f64>,
    pub detector: Option<&'static str>,
    /// Lo que dicen las etiquetas del archivo, si se entiende
    pub bpm_etiqueta: Option<f64>,
    pub tonalidad_etiqueta: Option<String>,
    pub ms_analisis: u64,
}

impl InformeArchivo {
    fn nuevo(estado: EstadoArchivo, motivo: Option<MotivoDano>, detalles: Vec<String>) -> Self {
        Self {
            estado, motivo, detalles, danos: 0, parcial: false, frecuencia: None, canales: None, duracion_ms: None, lufs: None,
            rango_sonoridad_lu: None, pico_real: None, pico_muestra: None, muestras_recortadas: None, rango_dinamico_db: None, energia: None,
            sin_perdida: None, bits: None, bits_con_musica: None, suma_md5: None, calidad: None, huella: None, bpm: None, bpm_confianza: None, bpm_otro: None, bpm_confianza_cuenta: None, tonalidad: None, tonalidad_confianza: None, detector: None, bpm_etiqueta: None,
            tonalidad_etiqueta: None, ms_analisis: 0,
        }
    }
}

/// Todo lo que se mide mientras pasa el audio
struct Medidores {
    canales: usize,
    r128: EbuR128,
    recorte: medidas::Recorte,
    rango: medidas::RangoDinamico,
    energia: medidas::Energia,
    bits: Option<medidas::BitsConMusica>,
    calidad: Option<calidad::Medidor>,
    /// None = no se pudo calcular: no impide medir lo demás
    huella: Option<huella::Huella>,
    tramo: Option<musical::Tramo>,
    mono: Vec<f64>,
}

impl Medidores {
    fn nuevos(canales: usize, frecuencia: u32, bits_enteros: Option<u32>, duracion_ms: Option<u64>, sin_perdida: bool) -> Result<Self, String> {
        Ok(Self {
            canales,
            r128: EbuR128::new(canales as u32, frecuencia, Mode::I | Mode::LRA | Mode::TRUE_PEAK | Mode::SAMPLE_PEAK).map_err(|e| format!("EBU R128: {e:?}"))?,
            recorte: medidas::Recorte::nuevo(bits_enteros),
            rango: medidas::RangoDinamico::nuevo(frecuencia),
            energia: medidas::Energia::nuevo(frecuencia),
            bits: medidas::BitsConMusica::nuevo(bits_enteros.filter(|_| sin_perdida)),
            calidad: calidad::Medidor::nuevo(frecuencia, canales, sin_perdida),
            huella: huella::Huella::nueva(frecuencia, canales).ok(),
            tramo: musical::Tramo::nuevo(frecuencia, duracion_ms).ok(),
            mono: Vec::new(),
        })
    }

    fn agregar(&mut self, m: &[f64]) -> Result<(), String> {
        self.r128.add_frames_f64(m).map_err(|e| format!("EBU R128: {e:?}"))?;
        self.recorte.agregar(m, self.canales);
        self.rango.agregar(m, self.canales);
        if let Some(b) = &mut self.bits { b.agregar(m) }
        if let Some(c) = &mut self.calidad { c.agregar(m) }
        self.mono.clear();
        self.mono.extend(m.chunks_exact(self.canales).map(|f| f.iter().sum::<f64>() / self.canales as f64));
        self.energia.agregar(&self.mono);
        if self.huella.as_mut().is_some_and(|h| h.agregar(m, &self.mono).is_err()) {
            self.huella = None;
        }
        if self.tramo.as_mut().is_some_and(|t| t.agregar(&self.mono).is_err()) {
            self.tramo = None;
        }
        Ok(())
    }

    /// Devuelve el tramo para buscar BPM y tonalidad, y lo que falta de la calidad: es lo que más tarda, y va cuando ya se soltó lo demás
    fn terminar(self, i: &mut InformeArchivo) -> (Option<Vec<f32>>, Option<calidad::Medidor>) {
        let pico = |f: &dyn Fn(u32) -> Result<f64, ebur128::Error>| (0..self.canales as u32).filter_map(|c| f(c).ok()).reduce(f64::max);
        // El silencio no tiene sonoridad (−∞)
        i.lufs = self.r128.loudness_global().ok().filter(|x| x.is_finite());
        i.rango_sonoridad_lu = self.r128.loudness_range().ok().filter(|x| x.is_finite() && i.lufs.is_some());
        i.pico_real = pico(&|c| self.r128.true_peak(c));
        i.pico_muestra = pico(&|c| self.r128.sample_peak(c));
        i.muestras_recortadas = Some(self.recorte.total());
        i.rango_dinamico_db = self.rango.terminar();
        i.energia = self.energia.terminar(i.lufs);
        i.huella = self.huella.and_then(|h| h.terminar());
        i.bits_con_musica = self.bits.and_then(|b| b.terminar());
        (self.tramo.and_then(|t| t.terminar()), self.calidad)
    }
}

fn detectar_musica(tramo: &[f32], i: &mut InformeArchivo) {
    let d = musical::detector();
    // Un pánico de la librería no debe tirar lo que ya se midió
    let Ok(m) = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| d.detectar(tramo))) else { return };
    i.detector = Some(d.nombre());
    (i.bpm, i.bpm_confianza) = (m.bpm.map(|b| b.0), m.bpm.map(|b| b.1));
    (i.bpm_otro, i.bpm_confianza_cuenta) = (m.otro_bpm.map(|b| b.0), m.otro_bpm.map(|b| b.1));
    (i.tonalidad, i.tonalidad_confianza) = (m.tonalidad.map(|t| t.0.nombre()), m.tonalidad.map(|t| t.1));
}

fn bits_enteros(a: &Abierto) -> Option<u32> {
    let entero = a.info.formato_muestra.as_deref().is_some_and(|f| !f.starts_with("FLOTANTE"));
    // DSD es de 1 bit: lo que se mide es su conversión, en flotante
    a.info.bits.filter(|b| entero && *b >= 8)
}

/// Un error al abrir: del archivo, del formato, o de quien lo lee (ese no dice nada del archivo: es un Err)
fn no_abrio(e: ErrorMotor) -> Result<InformeArchivo, ErrorMotor> {
    let (estado, motivo) = match e.codigo {
        "ERROR_LECTURA" => return Err(e),
        "CODEC_NO_SOPORTADO" | "FORMATO_NO_RECONOCIDO" | "VIDEO_SIN_AUDIO" => (EstadoArchivo::NoCompatible, None),
        _ => (EstadoArchivo::Danado, Some(MotivoDano::NoAbre)),
    };
    Ok(InformeArchivo::nuevo(estado, motivo, vec![e.mensaje]))
}

/// `analizar` más el BPM y la tonalidad que ya traen las etiquetas
pub fn analizar_archivo(mut archivo: std::fs::File, extension: &str, parar: &AtomicBool, esperar: &dyn Fn() -> bool) -> Result<InformeArchivo, ErrorMotor> {
    let e = archivo.try_clone().map(|copia| crate::metadatos::leer(Box::new(copia), extension)).unwrap_or_default();
    // La copia comparte la posición con el original
    std::io::Seek::rewind(&mut archivo).map_err(|e| ErrorMotor::fatal("ERROR_LECTURA", format!("No se pudo leer el archivo: {e}")))?;
    let mut i = analizar(Box::new(archivo), extension, parar, esperar)?;
    i.bpm_etiqueta = e.bpm;
    i.tonalidad_etiqueta = e.tonalidad.and_then(|t| musical::Tonalidad::de_texto(&t)).map(|t| t.nombre());
    Ok(i)
}

/// Decodifica el archivo completo y lo mide. `parar` lo cancela (ANALISIS_CANCELADO); mientras `esperar`
/// diga que sí, no avanza. Un archivo dañado no es un error: el informe lo dice.
pub fn analizar(
    fuente: Box<dyn symphonia::core::io::MediaSource>,
    extension: &str,
    parar: &AtomicBool,
    esperar: &dyn Fn() -> bool,
) -> Result<InformeArchivo, ErrorMotor> {
    let t = Instant::now();
    let ceder = || while esperar() && !parar.load(Relaxed) {
        std::thread::sleep(Duration::from_millis(250));
    };
    ceder();
    let mut abierto = match decodificador::abrir_para_analizar(fuente, extension) {
        Ok(a) => a,
        Err(e) => return no_abrio(e),
    };
    let frecuencia = abierto.info.frecuencia.filter(|f| *f > 0);
    let Some(frecuencia) = frecuencia else {
        return no_abrio(ErrorMotor::fatal("FRECUENCIA_DESCONOCIDA", "El archivo no declara su frecuencia de muestreo"));
    };
    let bits = bits_enteros(&abierto);
    let sin_perdida = abierto.info.codec.as_deref().is_some_and(|c| !decodificador::codec_con_perdida(c));
    let dicha = abierto.info.duracion_ms;
    let metricas = crate::diagnostico::metricas::Metricas::nuevas();
    let mut medidores: Option<Medidores> = None;
    let mut frames = 0u64;
    let mut fallo: Option<String> = None;
    let mut detalles = Vec::new();
    let fin = decodificador::decodificar(&mut abierto, &metricas, parar, &AtomicU64::new(decodificador::SIN_BUSQUEDA), |e| {
        let Entrega::Audio(m, c) = e else { return true };
        ceder();
        let r = match &mut medidores {
            Some(x) if x.canales != c => Err("El número de canales cambia a mitad del archivo".to_string()),
            Some(x) => x.agregar(m),
            nada => Medidores::nuevos(c, frecuencia, bits, dicha, sin_perdida).and_then(|mut x| { x.agregar(m)?; *nada = Some(x); Ok(()) }),
        };
        frames += (m.len() / c.max(1)) as u64;
        r.map_err(|e| fallo = Some(e)).is_ok()
    }, |c, _, texto| if c == codigo::PAQUETE_DANADO && detalles.len() < DETALLES_MAX { detalles.push(texto) });

    let danos = metricas.paquetes_danados.load(Relaxed);
    let mut motivo = (danos > 0).then_some(MotivoDano::DatosDanados);
    let mut parcial = false;
    let mut suma_md5 = None;
    match fin {
        _ if fallo.is_some() => {
            motivo = Some(MotivoDano::NoSeDecodifica);
            detalles.extend(fallo);
            parcial = true;
        }
        FinDecodificacion::Detenido => return Err(ErrorMotor::fatal("ANALISIS_CANCELADO", "Se canceló el análisis")),
        FinDecodificacion::ErrorLectura(m) => return Err(ErrorMotor::fatal("ERROR_LECTURA", m)),
        FinDecodificacion::ErrorFatal(m) => {
            motivo = Some(MotivoDano::NoSeDecodifica);
            detalles.push(m);
            parcial = true;
        }
        FinDecodificacion::ArchivoIncompleto { esperados, obtenidos } => {
            motivo = Some(MotivoDano::Incompleto);
            let s = |n: u64| n as f64 / frecuencia as f64;
            detalles.push(if esperados > obtenidos {
                format!("Se corta en {:.1} s de {:.1} s", s(obtenidos), s(esperados))
            } else {
                format!("Le falta el final: se corta en {:.1} s", s(obtenidos))
            });
            parcial = true;
        }
        FinDecodificacion::FinNormal => {
            suma_md5 = abierto.suma_coincide().filter(|_| motivo.is_none());
            if suma_md5 == Some(false) {
                motivo = Some(MotivoDano::SumaDistinta);
                detalles.push("El audio no coincide con el MD5 que guarda el FLAC".into());
            }
        }
    }
    if frames == 0 && motivo.is_none() {
        motivo = Some(MotivoDano::NoSeDecodifica);
        detalles.push("El archivo no tiene audio".into());
    }
    let mut i = InformeArchivo::nuevo(if motivo.is_some() { EstadoArchivo::Danado } else { EstadoArchivo::Bien }, motivo, detalles);
    i.danos = danos;
    i.parcial = parcial;
    i.suma_md5 = suma_md5;
    i.frecuencia = Some(frecuencia);
    i.sin_perdida = Some(sin_perdida);
    i.bits = bits.filter(|_| sin_perdida);
    i.canales = medidores.as_ref().map(|m| m.canales as u16);
    i.duracion_ms = Some(frames * 1000 / frecuencia as u64);
    if let Some(m) = medidores {
        let (tramo, calidad) = m.terminar(&mut i);
        // Las dos cosas tardan: entre una y otra se puede cancelar. El silencio no tiene BPM ni tonalidad
        let seguir = || {
            ceder();
            if parar.load(Relaxed) { Err(ErrorMotor::fatal("ANALISIS_CANCELADO", "Se canceló el análisis")) } else { Ok(()) }
        };
        if let Some(tramo) = tramo.filter(|_| i.lufs.is_some()) {
            seguir()?;
            detectar_musica(&tramo, &mut i);
        }
        if let Some(c) = calidad {
            seguir()?;
            // Un pánico de la librería no debe tirar lo que ya se midió
            i.calidad = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| c.terminar())).ok().flatten();
        }
    }
    i.ms_analisis = t.elapsed().as_millis() as u64;
    Ok(i)
}

#[cfg(test)]
mod pruebas;
