//! HE-AAC v1 y v2 (y lo demás del AAC que Symphonia no lee) con el decodificador del sistema.
//!
//! Core lo usa solo cuando hace falta: el AAC-LC lo sigue decodificando Symphonia. El contenedor también lo lee
//! Symphonia; de aquí para allá van los paquetes, y vuelven muestras con la marca de tiempo del paquete de donde salen.
//! En Android es AMediaCodec, que trabaja en su propio hilo y va unos paquetes por detrás. En la PC no hay ninguno: las
//! pruebas usan uno simulado, y el sonido de verdad solo se puede comprobar en un teléfono.

use symphonia::core::codecs::audio::AudioCodecParameters;
use symphonia::core::errors::Error as ErrorSym;
use symphonia::core::formats::{FormatReader, Track};
use symphonia::core::units::TimeBase;

use crate::contratos::ErrorMotor;
use crate::decodificador::{buscar_symphonia, reabrir, ts_a_frames, ts_a_frames_con_signo, NO_VUELVEN_DEL_FINAL};
use crate::propios::{Descripcion, FuentePropia};

pub enum Salida {
    /// Todavía no hay nada
    Nada,
    /// Hay muestras: la marca del paquete de donde salen, en microsegundos
    Audio { us: i64 },
    /// Ya salió todo
    Fin,
}

/// Qué pasó con un paquete
pub enum Entrada {
    Dentro,
    /// No le cabe todavía: se le vuelve a dar después
    Lleno,
    /// Este no lo va a poder leer nunca (es más grande que su búfer): se sigue con el próximo
    Descartado,
}

/// Lo que se le pide a un decodificador que trabaja por su cuenta
pub trait DecodificadorDelSistema: Send {
    /// Le da un paquete (None: no hay más)
    fn meter(&mut self, paquete: Option<&[u8]>, us: i64) -> Result<Entrada, String>;
    /// Deja en `salida` (vacía) lo que tenga listo, o espera un poco a que lo tenga
    fn sacar(&mut self, salida: &mut Vec<f32>, espera_us: i64) -> Result<Salida, String>;
    /// Frecuencia y canales de lo que sale: el archivo puede declarar la mitad de los dos
    fn formato(&self) -> Option<(u32, u16)>;
    /// Olvida todo lo que tenía, para seguir desde otro sitio
    fn vaciar(&mut self) -> Result<(), String>;
}

fn crear(configuracion: &[u8], frecuencia: u32, canales: u16) -> Option<Box<dyn DecodificadorDelSistema>> {
    #[cfg(target_os = "android")]
    return crate::aac_android::CodecAndroid::crear(configuracion, frecuencia, canales).map(|c| Box::new(c) as _);
    #[cfg(test)]
    return pruebas::simulado(configuracion, frecuencia, canales);
    #[cfg(not(any(target_os = "android", test)))]
    {
        let _ = (configuracion, frecuencia, canales);
        None
    }
}

/// Las marcas van adelantadas un segundo: las de Matroska pueden empezar antes de cero, y AMediaCodec no admite eso
const DESFASE_US: i64 = 1_000_000;

/// Lo que se espera cada vez, y cuántas veces seguidas antes de darlo por muerto (5 s)
const ESPERA_US: i64 = 20_000;
const ESPERAS_MAX: u32 = 250;

/// Paquetes con que se empieza antes de lo pedido, en ms: el SBR y el solape necesitan los anteriores
const PREVIO_MS: u64 = 200;

/// Lo que se decodifica al abrir para saber qué sale: el estéreo de HE-AAC v2 no siempre se ve en el primero
const BLOQUES_DE_PRUEBA: usize = 6;

/// Lo más largo que se rellena con silencio (segundos), como en los demás formatos
const HUECO_MAXIMO_S: i64 = 10;

struct AacDelSistema {
    formato: Box<dyn FormatReader + 'static>,
    extension: String,
    pista: u32,
    base: Option<TimeBase>,
    sistema: Box<dyn DecodificadorDelSistema>,
    frecuencia: u32,
    canales: u16,
    /// Lo que agregó el codificador al principio, y lo que dura la canción (en frames de lo que sale)
    origen: i64,
    total: Option<i64>,
    /// Un paquete que no cupo
    pendiente: Option<(Box<[u8]>, i64)>,
    /// Ya se le dijo que no hay más
    sin_mas: bool,
    /// El frame que sigue, contando lo del codificador (en Matroska eso va antes de 0). None = lo dirá la marca del
    /// próximo bloque
    posicion: Option<i64>,
    /// Lo anterior a este frame no se entrega
    desde: i64,
    bloque: Vec<f32>,
    /// Paquetes que no aceptó y faltan por decir
    descartados: u32,
    fallo_lectura: bool,
}

/// La configuración que va en el archivo o, si no la trae (AAC suelto), la que se deduce de su cabecera
fn configuracion(p: &AudioCodecParameters) -> Option<Vec<u8>> {
    const FRECUENCIAS: [u32; 13] = [96_000, 88_200, 64_000, 48_000, 44_100, 32_000, 24_000, 22_050, 16_000, 12_000, 11_025, 8_000, 7_350];
    if let Some(c) = p.extra_data.as_deref().filter(|c| c.len() >= 2) {
        return Some(c.to_vec());
    }
    let frecuencia = FRECUENCIAS.iter().position(|f| Some(*f) == p.sample_rate)? as u16;
    let canales = match p.channels.as_ref().map_or(2, |c| c.count()) {
        n @ 1..=6 => n as u16,
        8 => 7,
        _ => return None,
    };
    // Tipo 2 (AAC-LC): el decodificador encuentra solo el SBR y el PS que van dentro
    Some((2 << 11 | frecuencia << 7 | canales << 3).to_be_bytes().to_vec())
}

/// Lo que agregó el codificador al principio y al final
pub enum Recorte {
    /// En la lista de edición de un MP4, en la escala de la pista
    Lista(u32, u32),
    /// En la etiqueta de iTunes, en muestras de lo que sale
    Itunes(u32, u32),
}

/// Abre la pista con el decodificador del sistema. None: no hay, o tampoco la entiende
pub fn abrir(formato: Box<dyn FormatReader + 'static>, pista: &Track, p: &AudioCodecParameters, recorte: Option<Recorte>, extension: &str)
    -> Option<Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor>> {
    let declarados = p.channels.as_ref().map_or(2, |c| c.count() as u16);
    let sistema = crear(&configuracion(p)?, p.sample_rate?, declarados)?;
    let mut a = AacDelSistema {
        formato, extension: extension.into(), pista: pista.id, base: pista.time_base, sistema, frecuencia: p.sample_rate?, canales: declarados,
        origen: 0, total: None, pendiente: None, sin_mas: false, posicion: None, desde: 0, bloque: Vec::new(), descartados: 0, fallo_lectura: false,
    };
    let abierto = a.averiguar();
    if a.fallo_lectura {
        return Some(Err(ErrorMotor::fatal("ERROR_LECTURA", format!("No se pudo leer el archivo: {}", abierto.err().unwrap_or_default()))));
    }
    if let Err(e) = abierto {
        log::warn!("AAC del sistema: {e}");
        return None;
    }
    let escala = |n: u64| ts_a_frames(n, a.base, a.frecuencia as u64) as i64;
    let (retardo, relleno) = match recorte {
        Some(Recorte::Lista(d, r)) => (escala(d as u64), escala(r as u64)),
        Some(Recorte::Itunes(d, r)) => (d as i64, r as i64),
        None => (0, 0),
    };
    a.origen = retardo;
    a.total = pista.num_frames.filter(|n| *n > 0).map(|n| (escala(n) - retardo - relleno).max(0));
    a.desde = a.origen;
    let descripcion = Descripcion {
        contenedor: "AAC",
        codec: "aac",
        decodificador: "Decodificador de AAC de Android".into(),
        frecuencia: a.frecuencia,
        canales: a.canales,
        bits: None,
        formato_muestra: None,
        conversion: "Decodificado a Float64 (el códec no declara profundidad)".into(),
        duracion_frames: a.total.map(|n| n as u64),
        posiciones: Vec::new(),
        diagnostico: None,
    };
    Some(Ok((Box::new(a), descripcion)))
}

impl AacDelSistema {
    /// Decodifica el principio para saber la frecuencia y los canales de verdad, y vuelve al inicio
    fn averiguar(&mut self) -> Result<(), String> {
        let mut bloques = 0;
        while bloques < BLOQUES_DE_PRUEBA {
            match self.bloque()? {
                Salida::Fin => break,
                _ => bloques += 1,
            }
            let (frecuencia, canales) = self.sistema.formato().ok_or("no dice qué entrega")?;
            // Antes del primer SBR o del primer PS puede salir la mitad
            self.frecuencia = if bloques == 1 { frecuencia } else { self.frecuencia.max(frecuencia) };
            self.canales = if bloques == 1 { canales } else { self.canales.max(canales) };
        }
        if bloques == 0 || self.frecuencia == 0 || self.canales == 0 {
            return Err("no entrega nada".into());
        }
        self.volver_al_principio()?;
        // Se le van a volver a dar
        self.descartados = 0;
        self.desde = 0;
        Ok(())
    }

    fn volver_al_principio(&mut self) -> Result<(), String> {
        reabrir(&mut self.formato, &self.extension)?;
        self.limpiar()
    }

    fn limpiar(&mut self) -> Result<(), String> {
        self.pendiente = None;
        self.posicion = None;
        self.sin_mas = false;
        self.sistema.vaciar()
    }

    /// El siguiente paquete de la pista y su marca
    fn paquete(&mut self) -> Result<Option<(Box<[u8]>, i64)>, String> {
        loop {
            match self.formato.next_packet() {
                Ok(Some(p)) if p.track_id == self.pista => {
                    let us = ts_a_frames_con_signo(p.pts.get(), self.base, 1_000_000).saturating_add(DESFASE_US);
                    // Más de un segundo antes de que empiece la canción: ni se oye ni hace falta para lo que sigue
                    if us >= 0 {
                        return Ok(Some((p.data, us)));
                    }
                }
                Ok(Some(_)) => {}
                Ok(None) => return Ok(None),
                Err(ErrorSym::IoError(e)) if e.kind() == std::io::ErrorKind::UnexpectedEof => return Ok(None),
                Err(ErrorSym::IoError(e)) => {
                    self.fallo_lectura = true;
                    return Err(e.to_string());
                }
                Err(ErrorSym::DecodeError(_) | ErrorSym::ResetRequired) => {}
                Err(e) => return Err(e.to_string()),
            }
        }
    }

    /// Le da todo lo que le quepa y espera a que saque un bloque
    fn bloque(&mut self) -> Result<Salida, String> {
        for _ in 0..ESPERAS_MAX {
            while !self.sin_mas {
                if self.pendiente.is_none() {
                    self.pendiente = self.paquete()?;
                }
                let (datos, us) = self.pendiente.as_ref().map_or((None, 0), |(d, us)| (Some(&**d), *us));
                match self.sistema.meter(datos, us)? {
                    Entrada::Dentro => {}
                    Entrada::Lleno => break,
                    Entrada::Descartado => self.descartados += 1,
                }
                self.sin_mas = self.pendiente.take().is_none();
            }
            self.bloque.clear();
            match self.sistema.sacar(&mut self.bloque, ESPERA_US)? {
                Salida::Nada => {}
                Salida::Audio { .. } if self.bloque.is_empty() => {}
                salida => return Ok(salida),
            }
        }
        Err("el decodificador de Android no responde".into())
    }

    /// Los canales que sobran de lo que se anunció se mezclan, para no perder ninguno. Devuelve cuántos quedan
    fn juntar_canales(&mut self, entran: usize) -> usize {
        let salen = self.canales as usize;
        if entran <= salen {
            return entran;
        }
        let (todos, mut estereo) = (self.bloque.iter().map(|x| *x as f64).collect::<Vec<_>>(), Vec::new());
        crate::contratos::a_estereo(&todos, entran, &mut estereo);
        self.bloque.clear();
        if salen == 1 {
            self.bloque.extend(estereo.chunks_exact(2).map(|p| ((p[0] + p[1]) / 2.0) as f32));
        } else {
            self.bloque.extend(estereo.iter().map(|x| *x as f32));
        }
        salen.min(2)
    }
}

impl FuentePropia for AacDelSistema {
    fn siguiente(&mut self, salida: &mut Vec<f64>) -> Result<bool, String> {
        salida.clear();
        loop {
            let us = match self.bloque()? {
                Salida::Audio { us } => us,
                _ => return Ok(false),
            };
            // Como se anunció al abrir. Si aún no hay SBR o PS, cada muestra se repite; si aparecen más tarde de lo que se miró,
            // se promedian las que caen en cada frame y se juntan los canales: ni suena lento ni falta un lado
            let (frecuencia, canales) = self.sistema.formato().unwrap_or((self.frecuencia, self.canales));
            let (anunciada, sale) = (self.frecuencia as usize, frecuencia.max(1) as usize);
            let entran = self.juntar_canales(canales.max(1) as usize);
            let salen = self.canales as usize;
            let hay = self.bloque.len() / entran;
            let frames = (hay * anunciada / sale) as i64;

            let marca = ts_a_frames_con_signo(us - DESFASE_US, TimeBase::try_new(1, 1_000_000), self.frecuencia as u64);
            // La marca solo cuenta al empezar, y si salta: se perdió algo en medio y su sitio va en silencio
            let posicion = self.posicion.unwrap_or(marca);
            let hueco = Some(marca - posicion).filter(|h| *h > frames / 2 && *h <= HUECO_MAXIMO_S * self.frecuencia as i64).unwrap_or(0);
            let (inicio, fin) = (posicion, posicion + hueco + frames);
            self.posicion = Some(fin);
            let hasta = self.total.map_or(fin, |t| fin.min(self.origen + t));
            let desde = self.desde.max(inicio);
            if desde >= hasta {
                if self.total.is_some_and(|t| inicio >= self.origen + t) {
                    return Ok(false); // lo que queda es relleno
                }
                continue;
            }
            for f in desde..hasta {
                let Ok(i) = usize::try_from(f - inicio - hueco) else {
                    salida.extend(std::iter::repeat_n(0.0, salen));
                    continue;
                };
                let de = i * sale / anunciada;
                let a = ((i + 1) * sale / anunciada).clamp(de + 1, hay);
                salida.extend((0..salen).map(|c| {
                    (de..a).map(|i| self.bloque[i * entran + c.min(entran - 1)] as f64).sum::<f64>() / (a - de) as f64
                }));
            }
            return Ok(true);
        }
    }

    fn buscar(&mut self, frame: u64) -> Result<u64, String> {
        // En la escala de la pista, que puede ser la mitad de la frecuencia que sale
        let escala = self.base.filter(|b| b.numer.get() == 1).map_or(self.frecuencia as u64, |b| b.denom.get() as u64);
        let ms = frame * 1000 / self.frecuencia as u64;
        let origen = self.origen as u64 * escala / self.frecuencia as u64;
        let mut hecho = Err(String::new());
        for intento in 0..2 {
            let contenedor = self.formato.format_info().short_name;
            if (intento > 0 || self.sin_mas) && (intento > 0 || NO_VUELVEN_DEL_FINAL.contains(&contenedor)) {
                reabrir(&mut self.formato, &self.extension)?;
            }
            hecho = match buscar_symphonia(&mut self.formato, self.pista, ms, self.base, escala, origen, PREVIO_MS) {
                // Un Matroska sin índice no vuelve atrás: cae después, y hay que empezar de nuevo
                Ok((_, pedido, real)) if real > pedido => Err("cayó después".into()),
                Ok(_) => Ok(()),
                Err(e) => Err(e.to_string()),
            };
            if hecho.is_ok() {
                break;
            }
        }
        hecho?;
        self.limpiar()?;
        self.desde = self.origen + frame as i64;
        Ok(frame)
    }

    fn error_de_lectura(&self) -> bool {
        self.fallo_lectura
    }

    fn danos_nuevos(&mut self) -> u32 {
        std::mem::take(&mut self.descartados)
    }
}

#[cfg(test)]
pub(crate) mod pruebas {
    use super::*;
    use std::cell::Cell;
    use std::collections::VecDeque;

    /// Cómo se porta el decodificador simulado
    #[derive(Clone, Copy)]
    pub struct Simulacion {
        /// Cuántas veces la frecuencia que declara el archivo
        pub veces: u32,
        pub canales: u16,
        /// Bloques que salen con la mitad de la frecuencia, antes del primer SBR, y con un solo canal, antes del primer PS
        pub a_medias: usize,
        pub en_mono: usize,
        /// Lo que vale el canal derecho por cada 1 del izquierdo
        pub derecho: f32,
        /// Los paquetes que se guarda antes de sacar el primero
        pub retardo: usize,
        /// Este paquete no sale (dañado)
        pub pierde: Option<usize>,
        /// Este no cabe en su búfer, contando desde que se vació
        pub no_cabe: Option<usize>,
        pub muerto: bool,
    }

    impl Default for Simulacion {
        fn default() -> Self {
            Self { veces: 1, canales: 2, a_medias: 0, en_mono: 0, derecho: 1.0, retardo: 2, pierde: None, no_cabe: None, muerto: false }
        }
    }

    thread_local!(static SIMULACION: Cell<Option<Simulacion>> = const { Cell::new(None) });

    /// Mientras corre `f`, hay un decodificador del sistema en este hilo
    pub fn con<T>(s: Simulacion, f: impl FnOnce() -> T) -> T {
        SIMULACION.set(Some(s));
        let r = f();
        SIMULACION.set(None);
        r
    }

    /// El valor que da el simulado en un frame: así cada muestra dice de dónde es
    pub fn valor(frame: u64) -> f64 {
        (frame + 1) as f64 / (1 << 22) as f64
    }

    /// Cada paquete da 1024 frames (por `veces`) que valen su posición según la marca. Como el de verdad: admite pocos a la
    /// vez, va por detrás, y solo suelta lo último cuando sabe que no hay más
    struct Simulado {
        s: Simulacion,
        frecuencia: u32,
        dentro: VecDeque<Option<i64>>,
        entrados: usize,
        desde_vaciar: usize,
        salidos: usize,
        formato: Option<(u32, u16)>,
    }

    pub fn simulado(configuracion: &[u8], frecuencia: u32, _canales: u16) -> Option<Box<dyn DecodificadorDelSistema>> {
        assert!(configuracion.len() >= 2 && matches!(configuracion[0] >> 3, 2 | 5 | 29), "{configuracion:?}");
        let s = SIMULACION.get()?;
        Some(Box::new(Simulado { s, frecuencia, dentro: VecDeque::new(), entrados: 0, desde_vaciar: 0, salidos: 0, formato: None }))
    }

    impl DecodificadorDelSistema for Simulado {
        fn meter(&mut self, paquete: Option<&[u8]>, us: i64) -> Result<Entrada, String> {
            if self.dentro.len() >= 4 {
                return Ok(Entrada::Lleno);
            }
            assert!(self.dentro.back() != Some(&None), "después del final no se mete nada");
            assert!(us >= 0 && paquete.is_none_or(|p| !p.is_empty()));
            let perdido = paquete.is_some() && self.s.pierde == Some(self.entrados);
            self.entrados += 1;
            self.desde_vaciar += 1;
            if self.s.no_cabe == Some(self.desde_vaciar - 1) {
                return Ok(Entrada::Descartado);
            }
            if !perdido {
                self.dentro.push_back(paquete.map(|_| us));
            }
            Ok(Entrada::Dentro)
        }

        fn sacar(&mut self, salida: &mut Vec<f32>, _espera_us: i64) -> Result<Salida, String> {
            let acaba = self.dentro.back() == Some(&None);
            if self.s.muerto || self.dentro.is_empty() || !acaba && self.dentro.len() <= self.s.retardo {
                return Ok(Salida::Nada);
            }
            let Some(us) = self.dentro.pop_front().unwrap() else { self.dentro.push_back(None); return Ok(Salida::Fin) };
            let (medias, mono) = (self.salidos < self.s.a_medias, self.salidos < self.s.en_mono);
            self.salidos += 1;
            let entera = self.frecuencia * self.s.veces;
            let (frecuencia, canales) = (if medias { entera / 2 } else { entera }, if mono { 1 } else { self.s.canales });
            self.formato = Some((frecuencia, canales));
            let primero = ((us - DESFASE_US).max(0) as f64 * entera as f64 / 1e6).round() as u64;
            let paso = (entera / frecuencia) as u64;
            for f in (0..1024 * self.s.veces as u64).step_by(paso as usize) {
                let v = valor(primero + f) as f32;
                salida.extend((0..canales).map(|c| if c == 1 { v * self.s.derecho } else { v }));
            }
            Ok(Salida::Audio { us })
        }

        fn formato(&self) -> Option<(u32, u16)> {
            self.formato
        }

        fn vaciar(&mut self) -> Result<(), String> {
            self.dentro.clear();
            (self.salidos, self.desde_vaciar) = (0, 0);
            Ok(())
        }
    }
}
