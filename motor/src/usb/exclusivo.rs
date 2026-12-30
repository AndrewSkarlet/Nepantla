//! Sonar directo por el DAC: entrar, poner la frecuencia de cada canción, mandar el audio y el volumen.
//!
//! **El volumen va primero.** Android baja la música antes de mandarla y deja el DAC al máximo; aquí ya no la baja nadie. Antes de la primera muestra
//! se baja el del DAC y se lee otra vez, por si no hizo caso: entonces la baja Nepantla. Al subirlo va despacio; al bajarlo, enseguida.
//!
//! Con el modo encendido, la salida es esta o ninguna: si el DAC se va, abrir da error y nada pasa a la bocina.

use std::sync::atomic::{AtomicBool, AtomicI32, AtomicU32, AtomicU64, Ordering::{Acquire, Relaxed, Release}};
use std::collections::VecDeque;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use super::consulta::{self, Consulta, Control, NivelDac};
use super::descriptores::{self, Clase, Dac, Extremo, Frecuencias, Modo, Salida, Sincronia};
use super::retorno::{Seguidor, MICRO};
use crate::contratos::{ErrorMotor, InfoSalida};
use crate::salida::{bufer::Lector, codigos, Corte, Despedida, llenar_crudo, Compartido, FlujoActivo, Peticion};

/// La que se pone al entrar, si la tiene: las de cada canción se ponen al abrirla
const FRECUENCIA_INICIAL: u32 = 48_000;
/// Lo que se espera a que termine el flujo anterior para cambiar la frecuencia
const ESPERA_ANTERIOR: Duration = Duration::from_secs(2);
/// En centésimas de dB. Más de 0 solo si el DAC mismo pasa de 0 (volumen extra en BitPerfect): Nepantla nunca sube las muestras
pub const VOLUMEN_INICIAL: i32 = -4_000;
pub const MUDO: i32 = i32::MIN;
/// Debajo de esto ya no se oye: de aquí parte el que estaba mudo
const PISO: i32 = -8_000;
/// Lo que puede separarse lo que contesta el DAC de lo pedido: algunos redondean a pasos más grandes de los que dicen
const HOLGURA_DB: f64 = 1.5;
/// Cuántas veces se le repite un nivel si contesta otro. Si no contesta, hasta que conteste
const REPETIR: u32 = 25;
const SIN_CONTESTAR: u32 = u32::MAX;
const TECHO: i32 = crate::efectos::EXTRA_MAXIMO as i32 * 10;
/// Cada cuánto se mueve el volumen, y cuánto puede subir de una vez (25 dB por segundo)
const PASO_VOLUMEN: Duration = Duration::from_millis(40);
const SUBIDA_MAXIMA: i32 = 100;
/// Lo que va en cada envío, y cuántos hay en camino. Con 10 (50 ms) hubo cortes en un Motorola al cambiar de aplicación: el teléfono deja al hilo sin turno un momento
const ENVIO_MS: u32 = 5;
const EN_CAMINO: usize = 40;
/// Con puro silencio, menos: la canción que sigue tendría que esperar a que pase
const EN_CAMINO_CALLADO: usize = 10;
/// Lo que hay en el DAC y en camino: si Nepantla tarda más, se queda sin música
pub const BUFER_MS: u32 = ENVIO_MS * EN_CAMINO as u32;
/// El silencio que se le manda tras cambiarle la frecuencia o los bits, antes de la música: un DAC adaptativo tarda en agarrar el ritmo, y lo que llega mientras
/// se oye como un tronido o se pierde. Sin medir en ninguno: es holgado a propósito
const ASENTAR_MS: u32 = 100;
/// Lo que descansa el DAC después de cambiarle el alterno, antes de pedirle otra cosa
const DESCANSO: Duration = Duration::from_millis(30);
/// Al parar a media canción: lo que tarda en apagarse, o hasta dónde se busca lo más callado si no se puede tocar la música
const DESPEDIDA_MS: u32 = 60;
/// Entre una canción y la que sigue, el DAC recibe silencio hasta por este tiempo: quedarse sin nada de golpe también truena
const GUARDIA: Duration = Duration::from_millis(2_500);
/// Cuántas veces seguidas se vuelve a empezar si el DAC sigue ahí pero no acepta un envío
const REINTENTOS: u32 = 5;
/// Con este rato de música ya no son seguidas: es Android, que interrumpe otra vez. Bloquear y desbloquear lo hizo cuatro veces en nueve segundos (Andrew, 30 dic 2026)
const VOLVIO: Duration = Duration::from_millis(500);
/// Pero un DAC que falla y vuelve sin parar no sirve: tantas con menos de 5 s entre una y otra, y se deja
const INTERRUPCIONES: u32 = 30;
/// Android cierra su salida unos 3 s después de su último sonido, y al cerrarla le quita el extremo a quien lo tenga (Sonda, 29 y 30 dic 2026)
const CIERRE_DE_ANDROID: Duration = Duration::from_millis(3_500);
/// Lo más que espera la música a que Android termine: otra app puede no callarse nunca. Menos que `LIMITE_ATORADA`
const ESPERA_A_ANDROID: Duration = Duration::from_secs(5);

/// Con un silencio de Android abierto, cuánto se espera antes de tomar el DAC. Con 0 ms no sonó, y con 100, 250, 500 y 1000 sí (Sonda, 30 dic 2026)
const ANTES_DE_TOMAR: Duration = Duration::from_millis(500);
/// Hasta cuánto después de cerrar el silencio se puede abrir otro sin que Android haya cerrado su salida. Tarda unos 3 s
const AUN_ABIERTA: Duration = Duration::from_secs(2);
/// El silencio de Android. Mientras está abierto, Android no cierra su salida, y el DAC no se le duerme
enum Silencio { Abierto(#[allow(dead_code)] Box<dyn Send>, Instant), NoAbrio, Cerrado(Option<Instant>) }

/// Lo que se sabe de las otras apps: si alguna suena ahora, o cuándo se calló la última
#[derive(Clone, Copy)]
enum Ajeno { Nada, Suena, Callo(Instant) }
static AJENO: Mutex<Ajeno> = Mutex::new(Ajeno::Nada);
/// La app avisa cuando otra empieza a sonar por Android y cuando ya no suena ninguna
pub fn android_suena(si: bool) {
    let nuevo = if si { Ajeno::Suena } else { Ajeno::Callo(Instant::now()) };
    *AJENO.lock().unwrap_or_else(|x| x.into_inner()) = nuevo;
    if let Some(e) = activo() { *e.ajeno.lock().unwrap_or_else(|x| x.into_inner()) = nuevo; }
}

/// Soltar el DAC al pausar. Encendido de fábrica; lo escoge quien usa la app (Andrew, 30 dic 2026)
static SOLTAR_AL_PAUSAR: AtomicBool = AtomicBool::new(true);
pub fn soltar_al_pausar(si: bool) {
    SOLTAR_AL_PAUSAR.store(si, Relaxed);
    let Some(e) = activo() else { return };
    e.suelta.store(si, Relaxed);
    // Ya en silencio y sin nadie que lo use: que no espere a la siguiente pausa
    if si { let _ = std::thread::Builder::new().name("nepantla-usb-suelta".into()).spawn(move || { if let Ok(_uno) = e.uno.try_lock() { e.soltar_del_todo(); } }); }
}

/// Prueba de Nepantla Depuración, apagada: seguir a los DAC asíncronos (`retorno.rs`). Vale desde la siguiente vez que empieza a sonar
static SEGUIR_RETORNO: AtomicBool = AtomicBool::new(false);
pub fn seguir_retorno(si: bool) {
    SEGUIR_RETORNO.store(si, Relaxed);
    if let Some(e) = activo() { e.seguir.store(si, Relaxed); }
}

/// El DAC, ya tomado por la app. Se usa desde varios hilos
pub trait Puerto: Send + Sync {
    fn leer(&self, tipo: u8, pedido: u8, valor: u16, indice: u16, donde: &mut [u8]) -> Result<usize, String>;
    fn escribir(&self, tipo: u8, pedido: u8, valor: u16, indice: u16, datos: &[u8]) -> Result<(), String>;
    fn alterno(&self, interfaz: u8, alterno: u8) -> Result<(), String>;
    /// Paquetes por segundo que lleva ese extremo (depende de la velocidad del puerto)
    fn ritmo(&self, e: &Extremo) -> Result<u32, String>;
    /// `retorno`: por donde un DAC asíncrono dice a qué ritmo va
    fn flujo(&self, e: &Extremo, retorno: Option<&Extremo>) -> Box<dyn Isocrono>;
    /// ¿Sigue conectado? Un envío que falla no siempre es que se fue
    fn sigue(&self) -> bool;
    /// Devolverle la interfaz a Android, y volver a quitársela. Solo si no se tomó la de control: su tarjeta de sonido sigue ahí
    fn soltar(&self, interfaz: u8) -> Result<(), String>;
    fn tomar(&self, interfaz: u8) -> Result<(), String>;
    /// Una pista de Android que toca silencio hasta que se suelta lo que devuelve
    fn silencio(&self) -> Result<Box<dyn Send>, String>;
}

/// No aceptó un envío. Si además ya no contesta (`Puerto::sigue`), es que se fue
#[derive(Debug, PartialEq, Eq)]
pub struct Perdido(pub String);

/// Los envíos de audio, en orden
pub trait Isocrono: Send {
    /// `paquetes`: el largo de cada uno; `datos`: todos seguidos
    fn enviar(&mut self, paquetes: &[u32], datos: &[u8]) -> Result<(), Perdido>;
    /// El siguiente que terminó: cuántos de sus paquetes fallaron. None = ninguno en `ms`
    fn esperar(&mut self, ms: u32) -> Result<Option<u32>, Perdido>;
    /// Después de un fallo: lo que se le dio y no llegó al DAC, en orden, para repetirlo. Ya no se puede enviar más por aquí
    fn pendientes(&mut self) -> Pendientes;
    /// Empezar o dejar de oír el retorno. Dejar, solo sin nada en camino. Si no se puede, la música sigue igual
    fn escuchar(&mut self, _si: bool) {}
    /// Lo último que dijo el DAC, si dijo algo desde la vez anterior
    fn retorno(&mut self) -> Option<Vec<u8>> { None }
}

/// `contados`: cuántos paquetes de estos (o que sí llegaron, ya con el fallo) se dieron por perdidos
#[derive(Default)]
pub struct Pendientes { pub envios: Vec<(Vec<u32>, Vec<u8>)>, pub contados: u64 }

struct Lee<'a>(&'a dyn Puerto);
impl Control for Lee<'_> {
    fn leer(&mut self, tipo: u8, pedido: u8, valor: u16, indice: u16, donde: &mut [u8]) -> Result<usize, String> { self.0.leer(tipo, pedido, valor, indice, donde) }
}

/// Cuántos frames van en cada paquete: a 44.1 kHz no son todos iguales. `micro`: en millonésimas de Hz, para seguir a un DAC que lleva su reloj
pub struct Ritmo { micro: u64, por_segundo: u64, resto: u64, tope: u64 }
impl Ritmo {
    pub fn nuevo(hz: u32, por_segundo: u32) -> Self { Self { micro: hz as u64 * MICRO, por_segundo: por_segundo as u64, resto: 0, tope: u64::MAX } }
    pub fn siguiente(&mut self) -> u32 {
        self.resto += self.micro;
        let uno = self.por_segundo * MICRO;
        let n = (self.resto / uno).min(self.tope);
        // Lo que no cupo no se junta: si el DAC pide más de lo que cabe, no hay cómo dárselo
        self.resto %= uno;
        n as u32
    }
    pub fn fijar(&mut self, micro: u64) { self.micro = micro; }
    fn mayor(&self) -> u32 { self.micro.div_ceil(self.por_segundo * MICRO) as u32 }
    /// Un paquete puede llevar un frame más, si cabe
    fn que_sigue(hz: u32, por_segundo: u32, s: &Salida) -> Self {
        let r = Self::nuevo(hz, por_segundo);
        let tope = (r.mayor() + 1).min(s.extremo.max_bytes / (2 * s.bytes_por_muestra as u32).max(1));
        Self { tope: tope as u64, ..r }
    }
}

// ---------- Volumen ----------

struct Perilla { niveles: Vec<NivelDac>, indice: u16 }

impl Perilla {
    fn nueva(d: &Dac, s: &Salida, c: &Consulta) -> Option<Self> {
        // Un solo control: el primero que sirva de los que tiene esta salida. Con más de uno en el camino, los demás se quedan como estaban
        s.volumen.iter().find_map(|v| {
            // Un canal que no contestó, o con un rango imposible, no estorba a los que sí
            let niveles: Vec<NivelDac> = c.volumen.iter().filter(|n| n.unidad == v.unidad && n.minimo_db < n.maximo_db).cloned().collect();
            // Tiene que mandar sobre los dos oídos: el de todos, o el de cada uno
            let hay = |canal: u8| niveles.iter().any(|n| n.canal == canal);
            (hay(0) || hay(1) && hay(2)).then(|| Self { niveles, indice: (v.unidad as u16) << 8 | d.interfaz_control as u16 })
        })
    }

    /// Lo más que da en los dos oídos
    fn maximo(&self) -> f64 { self.niveles.iter().map(|n| n.maximo_db).fold(f64::MAX, f64::min) }

    /// Lo que puede poner más cerca de `db`. No pasa de 0 si no se le pide
    fn alcanza(&self, db: f64) -> f64 {
        self.niveles.iter().map(|n| {
            let paso = if n.paso_db > 0.0 { n.paso_db } else { 1.0 / 256.0 };
            (n.minimo_db + ((db - n.minimo_db) / paso).round() * paso).clamp(n.minimo_db, n.maximo_db.min(db.max(0.0)).max(n.minimo_db))
        }).fold(f64::MAX, f64::min)
    }

    /// Se lo pide a todos los canales, aunque alguno falle. Lo que contestaron: el más bajo y el más alto. None = alguno no contestó
    fn pedir(&self, p: &dyn Puerto, db: f64) -> Option<(f64, f64)> {
        let dicho: Vec<Option<f64>> = self.niveles.iter().map(|n| {
            let valor = 2 << 8 | n.canal as u16;
            let v = (db.clamp(n.minimo_db, n.maximo_db) * 256.0).round() as i16;
            let mut b = [0u8; 2];
            (p.escribir(0x21, 0x01, valor, self.indice, &v.to_le_bytes()).is_ok()
                && [0x81u8, 0x01].iter().any(|pedido| p.leer(0xA1, *pedido, valor, self.indice, &mut b) == Ok(2)))
                .then(|| i16::from_le_bytes(b) as f64 / 256.0)
        }).collect();
        dicho.into_iter().try_fold((f64::MAX, f64::MIN), |(a, b), x| x.map(|x| (a.min(x), b.max(x))))
    }

    fn holgura(&self) -> f64 { self.niveles.iter().map(|n| n.paso_db).fold(HOLGURA_DB, f64::max) + 0.1 }

    /// Ok = todos quedaron ahí o más abajo. Se insiste: recién abierto o recién cambiado de frecuencia, un DAC puede no contestar a la primera. Err: qué contestó
    fn poner(&self, p: &dyn Puerto, db: f64) -> Result<(), String> {
        let mut queja = String::new();
        for vuelta in 0..4 {
            if vuelta > 0 { std::thread::sleep(DESCANSO); }
            match self.pedir(p, db) {
                Some((_, alto)) if alto <= db + self.holgura() => return Ok(()),
                Some((_, alto)) => queja = format!("se le pidió {db:.1} dB y contestó {alto:.1}"),
                None => queja = format!("se le pidió {db:.1} dB y no contestó"),
            }
        }
        Err(queja)
    }

    fn minimo(&self) -> f64 { self.niveles.iter().map(|n| n.minimo_db).fold(f64::MIN, f64::max) }
}

/// `db` en centésimas → lo que se le pide al DAC y lo que baja Nepantla (lineal)
fn repartir(perilla: Option<&Perilla>, cdb: i32) -> (Option<f64>, f64) {
    if cdb == MUDO { return (perilla.map(|p| p.alcanza(PISO as f64 / 100.0)), 0.0); }
    let db = cdb as f64 / 100.0;
    let Some(p) = perilla else { return (None, 10f64.powf(db.min(0.0) / 20.0)) };
    let suyo = p.alcanza(db);
    let minimo = p.minimo();
    // Lo que el DAC no puede bajar. Entre dos pasos suyos no se corrige: la música sigue saliendo exacta
    (Some(suyo), if db < minimo { 10f64.powf((db - minimo) / 20.0) } else { 1.0 })
}

/// El siguiente nivel camino a `objetivo`: baja de golpe y sube poco a poco
fn mover(actual: i32, objetivo: i32) -> i32 {
    if objetivo <= actual { objetivo } else { actual.max(PISO).saturating_add(SUBIDA_MAXIMA).min(objetivo) }
}

/// Una foto del DAC antes de tocarlo: su reloj, su volumen y su silencio, como los pedidos (tipo, valor, índice, bytes) que los devuelven. Android baja la música en el
/// teléfono y cuenta con que el DAC siga arriba: si se queda en el de Nepantla, después todo suena casi mudo hasta reconectarlo
struct Originales(Vec<(u8, u16, u16, Vec<u8>)>);

impl Originales {
    /// `si_no_dice`: la frecuencia en que se deja un reloj de USB Audio 2 que no contesta cuál tenía. Algo hay que ponerle: la de la última canción no es la de Android
    fn leer(p: &dyn Puerto, d: &Dac, s: &Salida, si_no_dice: u32) -> Self {
        // El actual: 0x81 en USB Audio 1, 0x01 en el 2
        let pedido = if d.clase == Clase::Uac1 { 0x81 } else { 0x01 };
        // El reloj, primero. En USB Audio 2 es de todo el DAC, y se queda con la última frecuencia; en el 1 es de la salida, y con ella cerrada puede no contestar
        let reloj = match &s.frecuencias {
            Frecuencias::DelReloj(r) => consulta::reloj_puesto(d, &mut Lee(p), *r).ok().map(|r| (0x21, (r as u16) << 8 | d.interfaz_control as u16, 4)),
            // El básico de USB Audio 3 solo tiene una frecuencia: no hay reloj que tocar
            _ if d.clase == Clase::Uac3 => None,
            _ => Some((0x22, s.extremo.direccion as u16, 3)),
        };
        let mut l = Vec::new();
        if let Some((tipo, indice, largo)) = reloj {
            let mut b = vec![0u8; largo];
            // Cero no es una frecuencia: es que no la sabe
            if p.leer(tipo | 0x80, pedido, 1 << 8, indice, &mut b) == Ok(largo) && b.iter().any(|x| *x != 0) { l.push((tipo, 1 << 8, indice, b)); }
            else if largo == 4 { l.push((tipo, 1 << 8, indice, si_no_dice.to_le_bytes().to_vec())); }
        }
        for v in &s.volumen {
            let indice = (v.unidad as u16) << 8 | d.interfaz_control as u16;
            let pedidos = v.canales.iter().map(|c| (2 << 8 | *c as u16, 2)).chain(v.silencio.iter().map(|c| (1 << 8 | *c as u16, 1)));
            for (valor, largo) in pedidos {
                let mut b = vec![0u8; largo];
                // Lo que no se pudo leer no se inventa: se queda como esté
                if p.leer(0xA1, pedido, valor, indice, &mut b) == Ok(largo) { l.push((0x21, valor, indice, b)); }
            }
        }
        Self(l)
    }

    /// `[[tipo, valor, índice, [bytes]], …]`, para que la app lo guarde por si se cierra de golpe
    fn a_json(&self) -> serde_json::Value { self.0.iter().map(|(t, v, i, b)| serde_json::json!([t, v, i, b])).collect() }

    /// Si la app se cerró sin devolver el DAC, lo que se acaba de leer es lo que le puso Nepantla: vale lo guardado entonces. Solo de los mismos
    /// pedidos y del mismo tamaño, que un archivo dañado no le mande otra cosa. Quien llama se asegura de que sea la misma conexión
    fn retomar(&mut self, guardado: &str) {
        let Ok(l) = serde_json::from_str::<Vec<(u8, u16, u16, Vec<u8>)>>(guardado) else { return };
        for (tipo, valor, indice, b) in &mut self.0 {
            if let Some(x) = l.iter().find(|x| (x.0, x.1, x.2, x.3.len()) == (*tipo, *valor, *indice, b.len())) { b.clone_from(&x.3); }
        }
    }

    fn devolver_volumen(&self, p: &dyn Puerto) {
        for (tipo, valor, indice, b) in self.0.iter().filter(|x| x.0 == 0x21 && x.1 >> 8 == 2 && x.3.len() == 2) { let _ = p.escribir(*tipo, 0x01, *valor, *indice, b); }
    }

    /// Dice en qué quedó el reloj, leído del DAC: es lo único que no se puede ver desde Android. Vacío si no tiene
    fn devolver(&self, p: &dyn Puerto) -> String {
        for (tipo, valor, indice, b) in &self.0 {
            if let Err(e) = p.escribir(*tipo, 0x01, *valor, *indice, b) { log::warn!("No se pudo devolver el DAC a como estaba ({tipo:02x} {valor:04x}): {e}"); }
        }
        // El silencio y el volumen ocupan 1 y 2 bytes
        let Some((_, valor, indice, puesto)) = self.0.iter().find(|x| x.3.len() == 4) else { return String::new() };
        let hz = |b: &[u8]| b.iter().rev().fold(0u32, |n, x| n << 8 | *x as u32);
        let mut b = [0u8; 4];
        let quedo = if p.leer(0xA1, 0x01, *valor, *indice, &mut b) == Ok(4) { format!("quedó en {} Hz", hz(&b)) } else { "no contestó en cuál quedó".into() };
        format!("Reloj del DAC: se le puso {} Hz y {quedo}", hz(puesto))
    }
}

// ---------- El modo ----------

pub struct Exclusivo {
    puerto: Arc<dyn Puerto>,
    dac: Dac,
    /// En cuántos bits se le entrega siempre, salvo en BitPerfect, y todo lo que acepta
    bits: u8,
    modos: Vec<Modo>,
    /// La frecuencia puesta en el DAC (0 = ninguna: se quedó a medias) y sus paquetes por segundo
    hz: AtomicU32,
    bits_puestos: AtomicU32,
    por_segundo: AtomicU32,
    /// Hacerle caso al retorno de un DAC asíncrono. Apagado, su música va como la de todos
    seguir: AtomicBool,
    seguidor: Mutex<Seguidor>,
    /// Hablarle del volumen, de uno en uno
    turno_volumen: Mutex<()>,
    /// Solo se tomó la interfaz de salida: la de control sigue siendo de Android. En un Motorola, quitársela lo dejaba mudo; y así se puede soltar al pausar
    solo_salida: bool,
    /// Ahora lo tiene Android, porque no suena nada. Se vuelve a tomar al poner la frecuencia
    suelto: AtomicBool,
    /// Soltarlo al pausar, si se tomó solo la salida
    suelta: AtomicBool,
    ajeno: Mutex<Ajeno>,
    /// Solo suena si Android tiene su salida abierta: los EarPods, que en su configuración de USB Audio 3 se callan cuando la cierra
    pide_silencio: bool,
    silencio: Mutex<Silencio>,
    /// Lo que se esperó a Android la última vez que se retomó
    espero_ms: AtomicU32,
    veces_suelto: AtomicU32,
    originales: Mutex<Originales>,
    perilla: Option<Perilla>,
    /// Por qué el volumen lo pone Nepantla y no el DAC. Vacío si lo pone el DAC
    sin_perilla: String,
    /// Centésimas de dB
    objetivo: AtomicI32,
    actual: AtomicI32,
    /// Lo que baja Nepantla (los bits de un f64)
    propio: AtomicU64,
    /// Cuántas veces más se le repite al DAC el nivel de ahora (0 = lo confirmó), cuántas no lo aceptó, y lo último que contestó
    dudoso: AtomicU32,
    rechazos: AtomicU32,
    leido: AtomicI32,
    perdido: AtomicBool,
    /// La última vez que no aceptó un envío: qué dijo Linux. Y cuántas veces se siguió después
    motivo: Mutex<String>,
    recuperados: AtomicU32,
    /// Se le acaba de cambiar la frecuencia o los bits
    cambiado: AtomicBool,
    /// Cuántos esperan el turno: quien hace guardia se lo da
    esperan: AtomicU32,
    /// Lo que va al DAC, para que la canción que sigue continúe sin dejarlo sin nada
    heredado: Mutex<Option<Heredado>>,
    vivo: AtomicBool,
    pub enviados: AtomicU64,
    pub fallidos: AtomicU64,
    /// BitPerfect: muestras entregadas al USB iguales a las leídas del archivo, y distintas
    pub iguales: AtomicU64,
    pub distintas: AtomicU64,
    /// Veces que el DAC se quedó sin música porque el teléfono tardó en mandarla, y lo más que tardó
    pub vaciados: AtomicU32,
    pub peor_espera_ms: AtomicU32,
    /// El último corte: solo se toca cuando hay uno
    corte: Mutex<Option<Corte>>,
    /// La que Android le dejó al hilo que manda la música (de −20, la más alta, a 19). i32::MIN: no se sabe
    prioridad: AtomicI32,
    /// Un solo flujo a la vez
    uno: Mutex<()>,
}

struct Heredado { iso: Box<dyn Isocrono>, en_camino: usize, hz: u32, bits: u8 }

static ACTIVO: Mutex<Option<Arc<Exclusivo>>> = Mutex::new(None);
pub fn activo() -> Option<Arc<Exclusivo>> { ACTIVO.lock().unwrap_or_else(|p| p.into_inner()).clone() }

impl Exclusivo {
    /// Deja el DAC listo y con el volumen bajo. No manda nada todavía. `guardado`: cómo estaba, si la vez anterior no se le devolvió; "" si no
    pub fn preparar(bytes: &[u8], puerto: Arc<dyn Puerto>, guardado: &str) -> Result<Arc<Self>, String> { Self::preparar_con(bytes, puerto, guardado, false) }

    /// `solo_salida`: la app no tomó la interfaz de control. Err también si así no se puede: entonces hay que tomarlas todas
    pub fn preparar_con(bytes: &[u8], puerto: Arc<dyn Puerto>, guardado: &str, solo_salida: bool) -> Result<Arc<Self>, String> {
        let p = puerto.as_ref();
        let mut d = descriptores::leer(bytes)?;
        if solo_salida {
            let Some(suya) = d.salidas.first().map(|s| s.interfaz) else { return Err("No tiene por dónde sonar".into()) };
            if d.salidas.iter().any(|s| s.interfaz != suya) { return Err("Tiene más de una salida".into()); }
            // GET_CONFIGURATION: es del aparato, y Linux lo deja sin tener la de control. Cambiarla no: volvería a crear la tarjeta, que es lo que deja mudo al Motorola
            let mut b = [0u8; 1];
            if bytes[17] > 1 && p.leer(0x80, 0x08, 0, 0, &mut b) == Ok(1) && b[0] != d.configuracion {
                d = descriptores::basica(bytes, b[0]).filter(|o| o.salidas.iter().all(|s| s.interfaz == suya)).ok_or_else(|| format!("Android usa su configuración {}, que no se sabe leer", b[0]))?;
            }
            // Linux no deja pedirle nada a una interfaz ajena, pero solo mira ese byte, y muchos DAC solo miran el otro (la unidad). Medido con un KT; uno que
            // no lo entienda no contesta, y entonces su volumen lo baja Nepantla
            d.interfaz_control = suya;
        }
        let c = consulta::consultar(&d, &mut Lee(p));
        let (bits, modos) = descriptores::todos_los_modos(&d, Some(&c));
        let Some(primero) = modos.iter().find(|m| m.hz == FRECUENCIA_INICIAL && m.bits == bits).or(modos.first()).copied() else { return Err(descriptores::compatible(&d, Some(&c)).motivo) };
        let s = d.salidas[primero.salida].clone();
        let mut originales = Originales::leer(p, &d, &s, primero.hz);
        originales.retomar(guardado);
        // Callado mientras se prepara
        p.alterno(s.interfaz, 0)?;
        let mut perilla = Perilla::nueva(&d, &s, &c);
        let mut sin_perilla = if perilla.is_some() { String::new() }
            else if d.clase == Clase::Uac3 { "Android lo usa como USB Audio 3, y así su volumen no se deja mover".into() }
            else if s.volumen.iter().all(|v| v.canales.is_empty()) { "no tiene volumen propio".into() }
            else if c.errores.is_empty() { format!("los niveles que dice no sirven: {:?}", c.volumen.iter().map(|n| (n.canal, n.minimo_db, n.maximo_db)).collect::<Vec<_>>()) }
            else { format!("no dijo sus niveles ({})", c.errores.join("; ")) };
        let inicio = VOLUMEN_INICIAL as f64 / 100.0;
        if let Some(Err(queja)) = perilla.as_ref().map(|k| k.poner(p, k.alcanza(inicio))) {
            // Dice que tiene volumen, pero no lo baja: no se le vuelve a hacer caso. Pudo bajarlo sin decirlo, y Nepantla lo bajaría otra vez: vuelve a como estaba
            originales.devolver_volumen(p);
            sin_perilla = queja;
            perilla = None;
        }
        // Por la interfaz de salida, uno que no entiende puede contestar cualquier cosa: si no se le va a mover el volumen, tampoco se le devuelve
        if solo_salida && perilla.is_none() { originales.0.retain(|x| x.0 != 0x21 || x.3.len() != 2); }
        let propio = repartir(perilla.as_ref(), VOLUMEN_INICIAL).1;
        let e = Self {
            puerto: puerto.clone(), pide_silencio: solo_salida && d.clase == Clase::Uac3, dac: d, bits, modos, hz: AtomicU32::new(0), bits_puestos: AtomicU32::new(0), por_segundo: AtomicU32::new(0), seguir: AtomicBool::new(SEGUIR_RETORNO.load(Relaxed)), seguidor: Mutex::new(Seguidor::nuevo(0, 0)), turno_volumen: Mutex::new(()), solo_salida, suelto: AtomicBool::new(false), suelta: AtomicBool::new(SOLTAR_AL_PAUSAR.load(Relaxed)), ajeno: Mutex::new(*AJENO.lock().unwrap_or_else(|x| x.into_inner())), espero_ms: AtomicU32::new(0), silencio: Mutex::new(Silencio::Cerrado(None)), veces_suelto: AtomicU32::new(0), originales: Mutex::new(originales), perilla, sin_perilla,
            motivo: Mutex::new(String::new()), recuperados: AtomicU32::new(0), cambiado: AtomicBool::new(true), esperan: AtomicU32::new(0), heredado: Mutex::new(None),
            objetivo: AtomicI32::new(VOLUMEN_INICIAL), actual: AtomicI32::new(VOLUMEN_INICIAL), propio: AtomicU64::new(propio.to_bits()), perdido: AtomicBool::new(false),
            vivo: AtomicBool::new(true), enviados: AtomicU64::new(0), fallidos: AtomicU64::new(0), iguales: AtomicU64::new(0), distintas: AtomicU64::new(0), vaciados: AtomicU32::new(0), peor_espera_ms: AtomicU32::new(0), dudoso: AtomicU32::new(0), rechazos: AtomicU32::new(0), leido: AtomicI32::new(i32::MIN), corte: Mutex::new(None), prioridad: AtomicI32::new(i32::MIN), uno: Mutex::new(()),
        };
        // El reloj de un USB Audio 2 no es de la salida: sin la interfaz de control puede no dejarse cambiar, y es mejor saberlo ya
        let otra = e.modos.iter().find(|m| m.hz != primero.hz && m.bits == bits).filter(|_| solo_salida && e.dac.clase == Clase::Uac2).map(|m| m.hz);
        for hz in otra.into_iter().chain([primero.hz]) { if let Err(m) = e.poner(hz, bits) { e.devolver(); return Err(m); } }
        // El silencio, al final: con el volumen ya bajo
        e.quitar_silencio(&s);
        Ok(Arc::new(e))
    }

    fn quitar_silencio(&self, s: &Salida) {
        let Some(v) = s.volumen.iter().find(|v| !v.silencio.is_empty()) else { return };
        for canal in &v.silencio { let _ = self.puerto.escribir(0x21, 0x01, 1 << 8 | *canal as u16, (v.unidad as u16) << 8 | self.dac.interfaz_control as u16, &[0]); }
    }

    /// Por dónde se manda la música. Al tomar solo la salida, no hay otra
    fn interfaz(&self) -> Option<u8> { self.modos.first().and_then(|m| self.dac.salidas.get(m.salida)).map(|s| s.interfaz) }

    /// Solo si dice que es asíncrono y trae por dónde contarlo. Los demás ni se enteran
    fn sigue(&self, s: &Salida) -> bool { self.seguir.load(Relaxed) && s.extremo.sincronia == Sincronia::Asincrono && s.retorno.is_some() }

    fn oir(&self, iso: &mut dyn Isocrono, ritmo: &mut Ritmo) {
        let mut s = self.seguidor.lock().unwrap_or_else(|x| x.into_inner());
        let ahora = Instant::now();
        if let Some(b) = iso.retorno() { s.oir(&b, ahora); }
        ritmo.fijar(s.ritmo(ahora));
    }

    /// No suena nada: el DAC vuelve a Android, como estaba, y la música de otras apps ya sale por él. Quien llama tiene el turno y nada en camino.
    /// `ajeno`: Android ya lo está usando, porque quitó el extremo. No se le quita a él
    fn soltar(&self, ajeno: bool) {
        if !self.solo_salida || !self.suelta.load(Relaxed) || self.suelto.load(Relaxed) || self.perdido.load(Relaxed) || !self.vivo.load(Relaxed) { return; }
        {
            let mut s = self.silencio.lock().unwrap_or_else(|x| x.into_inner());
            match *s {
                // Todavía no: se cierra, y quien llama vuelve a llamar hasta que Android haya cerrado su salida
                Silencio::Abierto(..) => { *s = Silencio::Cerrado(Some(Instant::now())); return; }
                Silencio::Cerrado(Some(t)) if t.elapsed() < CIERRE_DE_ANDROID => return,
                _ => {}
            }
        }
        self.soltar_ya(ajeno);
    }

    /// Lo mismo, esperando lo que haga falta. Si alguien pide el turno, se lo da
    fn soltar_del_todo(&self) {
        loop {
            self.soltar(false);
            if !self.solo_salida || self.suelto.load(Relaxed) || !self.suelta.load(Relaxed) || self.esperan.load(Relaxed) > 0 || !self.vivo.load(Relaxed) || self.perdido.load(Relaxed) { return; }
            std::thread::sleep(Duration::from_millis(20));
        }
    }

    fn soltar_ya(&self, ajeno: bool) {
        let Some(i) = self.interfaz() else { return };
        *self.silencio.lock().unwrap_or_else(|x| x.into_inner()) = Silencio::Cerrado(None);
        let _turno = self.turno_volumen.lock().unwrap_or_else(|x| x.into_inner());
        self.soltar_heredado();
        let p = self.puerto.as_ref();
        // En USB Audio 1 el reloj es del extremo: antes de cerrarlo
        self.originales.lock().unwrap_or_else(|x| x.into_inner()).devolver(p);
        if !ajeno { let _ = p.alterno(i, 0); }
        if let Err(m) = p.soltar(i) { log::warn!("No se pudo soltar el DAC: {m}"); }
        self.hz.store(0, Relaxed);
        self.suelto.store(true, Relaxed);
        self.veces_suelto.fetch_add(1, Relaxed);
    }

    /// Con Android ocupado en un silencio, sus avisos y los sonidos de bloqueo no cortan la música (KT y Echo-BP, con la Sonda). Si se suelta al pausar no se usa, salvo
    /// que haga falta para sonar: habría que cerrarlo 3.5 s antes, y no se sabe si otra app que empiece en ese rato se oye
    fn con_silencio(&self) -> bool { self.solo_salida && (self.pide_silencio || !self.suelta.load(Relaxed)) }

    /// Va a sonar: que Android tenga su salida abierta. Quien llama tiene el turno. `libre`: no hay música en camino, y se puede soltar para empezar de nuevo
    fn ocupar_a_android(&self, libre: bool) {
        if !self.con_silencio() { return; }
        let cerrado = match *self.silencio.lock().unwrap_or_else(|x| x.into_inner()) { Silencio::Cerrado(t) => t, _ => return };
        // Android puede estar cerrándola en este momento, y le quitaría el extremo: se empieza de nuevo
        if !self.suelto.load(Relaxed) && cerrado.is_none_or(|t| t.elapsed() > AUN_ABIERTA) {
            if !libre { return; }
            self.soltar_ya(false);
        }
        let nuevo = match self.puerto.silencio() {
            Ok(s) => Silencio::Abierto(s, Instant::now()),
            Err(m) => {
                log::warn!("Android no abrió el silencio: {m}");
                *self.motivo.lock().unwrap_or_else(|x| x.into_inner()) = format!("Android no abrió el silencio que necesita este DAC: {m}");
                Silencio::NoAbrio
            }
        };
        *self.silencio.lock().unwrap_or_else(|x| x.into_inner()) = nuevo;
    }

    /// Está suelto, y Android todavía no termina con él: retomarlo ahora acabaría en un corte en mitad de la música
    fn android_ocupado(&self) -> bool {
        if !self.suelto.load(Relaxed) { return false; }
        if self.con_silencio() {
            return match *self.silencio.lock().unwrap_or_else(|x| x.into_inner()) { Silencio::Abierto(_, t) => t.elapsed() < ANTES_DE_TOMAR, Silencio::NoAbrio => false, Silencio::Cerrado(_) => true };
        }
        match *self.ajeno.lock().unwrap_or_else(|x| x.into_inner()) {
            Ajeno::Nada => false,
            Ajeno::Suena => true,
            Ajeno::Callo(t) => t.elapsed() < CIERRE_DE_ANDROID,
        }
    }

    /// Antes de retomarlo. En pausa no se cuenta el límite: ahí no hay prisa
    fn esperar_a_android(&self, en_pausa: &dyn Fn() -> bool, parar: &AtomicBool) {
        let mut desde = Instant::now();
        if !en_pausa() { self.ocupar_a_android(true); }
        while self.android_ocupado() && self.vivo.load(Relaxed) && !parar.load(Relaxed) {
            if en_pausa() { desde = Instant::now(); } else if desde.elapsed() >= ESPERA_A_ANDROID { break; } else { self.ocupar_a_android(true); }
            std::thread::sleep(Duration::from_millis(20));
        }
        self.espero_ms.store(desde.elapsed().as_millis() as u32, Relaxed);
    }

    /// Va a sonar otra vez. Android pudo moverle algo mientras tanto: lo suyo se lee de nuevo
    fn retomar(&self, s: &Salida) -> Result<(), String> {
        let _turno = self.turno_volumen.lock().unwrap_or_else(|x| x.into_inner());
        let p = self.puerto.as_ref();
        p.tomar(s.interfaz)?;
        let mut o = Originales::leer(p, &self.dac, s, FRECUENCIA_INICIAL);
        if self.perilla.is_none() { o.0.retain(|x| x.0 != 0x21 || x.3.len() != 2); }
        *self.originales.lock().unwrap_or_else(|x| x.into_inner()) = o;
        // Si se bajó mientras tanto, empieza ahí. Si se subió, sube poco a poco, como siempre
        let actual = self.actual.load(Relaxed).min(self.objetivo.load(Relaxed));
        self.actual.store(actual, Relaxed);
        self.dudoso.store(0, Relaxed);
        self.propio.store(repartir(self.perilla.as_ref(), actual).1.to_bits(), Release);
        self.suelto.store(false, Relaxed);
        Ok(())
    }

    /// Callado, y con el reloj y el volumen que tenía antes de entrar
    fn devolver(&self) -> String {
        let _turno = self.turno_volumen.lock().unwrap_or_else(|x| x.into_inner());
        self.vivo.store(false, Relaxed);
        self.soltar_heredado();
        // Ya lo tiene Android, como estaba
        if self.suelto.load(Relaxed) { return String::new(); }
        if self.solo_salida {
            let cerrado = {
                let mut s = self.silencio.lock().unwrap_or_else(|x| x.into_inner());
                if matches!(*s, Silencio::Abierto(..)) { *s = Silencio::Cerrado(Some(Instant::now())); }
                if let Silencio::Cerrado(Some(t)) = *s { Some(t) } else { None }
            };
            while cerrado.is_some_and(|t| t.elapsed() < CIERRE_DE_ANDROID) && self.puerto.sigue() { std::thread::sleep(Duration::from_millis(20)); }
        }
        let callar = || if let Some(i) = self.interfaz() { let _ = self.puerto.alterno(i, 0); };
        let originales = self.originales.lock().unwrap_or_else(|x| x.into_inner());
        if !self.solo_salida { callar(); return originales.devolver(self.puerto.as_ref()); }
        let reloj = originales.devolver(self.puerto.as_ref());
        callar();
        reloj
    }

    fn salida_de(&self, hz: u32, bits: u8) -> Option<&Salida> { self.modos.iter().find(|m| m.hz == hz && m.bits == bits).and_then(|m| self.dac.salidas.get(m.salida)) }

    fn soltar_heredado(&self) { drop(self.heredado.lock().unwrap_or_else(|x| x.into_inner()).take()); }

    /// Deja el DAC en `hz` y `bits`, con el volumen que tenía. Quien llama se asegura de que no haya nada sonando
    fn poner(&self, hz: u32, bits: u8) -> Result<(), String> {
        if self.hz.load(Relaxed) == hz && self.bits_puestos.load(Relaxed) == bits as u32 { return Ok(()); }
        let (p, d) = (self.puerto.as_ref(), &self.dac);
        let s = self.salida_de(hz, bits).ok_or_else(|| format!("El DAC no tiene {hz} Hz en {bits} bits"))?;
        // Si algo falla en medio, la próxima vez se pone todo otra vez
        self.hz.store(0, Relaxed);
        let vuelve = self.suelto.load(Relaxed);
        if vuelve { self.retomar(s)?; }
        self.cambiado.store(true, Relaxed);
        // Lo que quedaba en camino era silencio: que acabe solo. Cancelarlo y cambiar de alterno enseguida es más de lo que aguanta un DAC delicado
        if let Some(h) = self.heredado.lock().unwrap_or_else(|x| x.into_inner()).as_mut() {
            while h.en_camino > 0 && matches!(h.iso.esperar(50), Ok(Some(_))) { h.en_camino -= 1; }
        }
        self.soltar_heredado();
        p.alterno(s.interfaz, 0)?;
        std::thread::sleep(DESCANSO);
        if let (Clase::Uac2, Frecuencias::DelReloj(r)) = (d.clase, &s.frecuencias) {
            let reloj = consulta::reloj_puesto(d, &mut Lee(p), *r)?;
            let indice = (reloj as u16) << 8 | d.interfaz_control as u16;
            let ahora = |b: &mut [u8; 4]| p.leer(0xA1, 0x01, 1 << 8, indice, b).ok().filter(|n| *n == 4).map(|_| u32::from_le_bytes(*b));
            let mut b = [0u8; 4];
            if ahora(&mut b) != Some(hz) {
                p.escribir(0x21, 0x01, 1 << 8, indice, &hz.to_le_bytes()).map_err(|e| format!("No aceptó {hz} Hz: {e}"))?;
                if ahora(&mut b).is_some_and(|f| f != hz) { return Err(format!("No se quedó en {hz} Hz")); }
            }
        }
        p.alterno(s.interfaz, s.alterno)?;
        if d.clase == Clase::Uac1 {
            let puesta = p.escribir(0x22, 0x01, 1 << 8, s.extremo.direccion as u16, &hz.to_le_bytes()[..3]);
            // El que solo tiene una puede no dejar que se la pongan
            let unica = matches!(&s.frecuencias, Frecuencias::Lista(l) if l.len() == 1);
            if let (Err(e), false) = (puesta, unica) { return Err(format!("No aceptó {hz} Hz: {e}")); }
        }
        std::thread::sleep(DESCANSO);
        let por_segundo = p.ritmo(&s.extremo)?;
        if por_segundo == 0 || Ritmo::nuevo(hz, por_segundo).mayor() * s.bytes_por_muestra as u32 * 2 > s.extremo.max_bytes {
            return Err(format!("No caben {hz} Hz en {por_segundo} paquetes de {} bytes", s.extremo.max_bytes));
        }
        // Al cambiar de frecuencia, un DAC puede volver a su volumen de fábrica, que suele ser el máximo: se le pone otra vez antes de mandar nada
        if let Some(k) = &self.perilla {
            let _turno = self.turno_volumen.lock().unwrap_or_else(|x| x.into_inner());
            if let Some(db) = repartir(Some(k), self.actual.load(Relaxed)).0 {
                k.poner(p, db).map_err(|q| format!("El DAC no bajó su volumen al cambiar de frecuencia: {q}"))?;
            }
        }
        if vuelve { self.quitar_silencio(s); }
        self.por_segundo.store(por_segundo, Relaxed);
        *self.seguidor.lock().unwrap_or_else(|x| x.into_inner()) = Seguidor::nuevo(hz, por_segundo);
        self.bits_puestos.store(bits as u32, Relaxed);
        self.hz.store(hz, Relaxed);
        Ok(())
    }

    pub fn fijar_volumen(&self, cdb: i32) { self.objetivo.store(if cdb == MUDO { MUDO } else { cdb.clamp(PISO, TECHO) }, Relaxed); }

    /// Lo que el DAC no baja lo baja Nepantla, y entonces la música ya no llega intacta
    pub fn baja_el_volumen(&self) -> bool { f64::from_bits(self.propio.load(Acquire)) != 1.0 }

    /// Todavía va camino al nivel pedido
    pub fn volumen_se_mueve(&self) -> bool { self.actual.load(Relaxed) != self.objetivo.load(Relaxed) }

    /// Si ahora lo tiene Android, y cuántas veces se le ha soltado
    pub fn espero_ms(&self) -> u32 { self.espero_ms.load(Relaxed) }
    pub fn suelto(&self) -> (bool, u32) { (self.suelto.load(Relaxed), self.veces_suelto.load(Relaxed)) }

    /// Quién pone el volumen y desde dónde, para el registro
    pub fn quien_baja(&self) -> String {
        match &self.perilla {
            Some(k) => format!("el DAC da de {:.1} a {:.1} dB, va en {:.1} y Nepantla baja {:.1} dB", k.minimo(), k.maximo(), self.actual.load(Relaxed).max(PISO) as f64 / 100.0, -20.0 * f64::from_bits(self.propio.load(Acquire)).max(1e-9).log10() + 0.0),
            None if !self.baja_el_volumen() => format!("al máximo, sin que Nepantla baje nada; el DAC no deja mover el suyo: {}", self.sin_perilla),
            None => format!("Nepantla baja {:.1} dB, porque el DAC no deja mover el suyo: {}", -20.0 * f64::from_bits(self.propio.load(Acquire)).max(1e-9).log10(), self.sin_perilla),
        }
    }

    pub fn recuperados(&self) -> u32 { self.recuperados.load(Relaxed) }
    pub fn motivo(&self) -> String { self.motivo.lock().unwrap_or_else(|x| x.into_inner()).clone() }

    /// Un paso hacia el volumen pedido. En su propio hilo: hablarle al DAC tarda
    fn ajustar_volumen(&self) {
        let _turno = self.turno_volumen.lock().unwrap_or_else(|x| x.into_inner());
        // Al salir ya se le devolvió el suyo
        if !self.vivo.load(Relaxed) { return; }
        // Suelto no se le habla. Si lo baja Nepantla no hace falta: así, al volver, suena ya en su nivel
        if self.suelto.load(Relaxed) && self.perilla.is_some() { return; }
        let (actual, objetivo) = (self.actual.load(Relaxed), self.objetivo.load(Relaxed));
        // Un nivel que el DAC no confirmó se repite, aunque ya se haya vuelto a él: si no, se quedaba con menos volumen del que dice la barra
        let dudoso = self.dudoso.load(Relaxed);
        if actual == objetivo && dudoso == 0 { return; }
        let nuevo = mover(actual, objetivo);
        let (suyo, mut propio) = repartir(self.perilla.as_ref(), nuevo);
        let mut queda = 0;
        if let (Some(k), Some(db)) = (&self.perilla, suyo) {
            match k.pedir(self.puerto.as_ref(), db) {
                // No contestó: el DAC sigue donde estaba, y se vuelve a intentar. Si había que bajar, Nepantla baja mientras tanto solo la diferencia
                None => {
                    let falta = if nuevo == MUDO { 0.0 } else { 10f64.powf((nuevo.saturating_sub(actual.max(PISO))).min(0) as f64 / 2_000.0) };
                    self.propio.store((repartir(Some(k), actual).1 * falta).to_bits(), Release);
                    self.dudoso.store(SIN_CONTESTAR, Relaxed);
                    self.rechazos.fetch_add(1, Relaxed);
                    return;
                }
                Some((bajo, alto)) => {
                    self.leido.store((bajo * 100.0).round() as i32, Relaxed);
                    let sobra = alto - db > k.holgura();
                    if sobra || db - bajo > k.holgura() {
                        // Contestó otro: puede ser el de antes. Se repite unas veces, y lo que se quede arriba lo baja Nepantla
                        if sobra { propio *= 10f64.powf((db - alto) / 20.0); }
                        queda = if nuevo != actual || dudoso == SIN_CONTESTAR { REPETIR } else { dudoso.saturating_sub(1) };
                        self.rechazos.fetch_add(1, Relaxed);
                    }
                }
            }
        }
        self.dudoso.store(queda, Relaxed);
        self.propio.store(propio.to_bits(), Release);
        self.actual.store(nuevo, Relaxed);
    }

    /// Muestras iguales a las del archivo, distintas, y paquetes que el USB no mandó, desde que se entró
    pub fn comprobado(&self) -> [u64; 3] { [&self.iguales, &self.distintas, &self.fallidos].map(|x| x.load(Relaxed)) }

    /// Cómo estaba el DAC: lo que se le devuelve al salir
    pub fn originales(&self) -> serde_json::Value { self.originales.lock().unwrap_or_else(|x| x.into_inner()).a_json() }

    pub fn estado(&self) -> serde_json::Value {
        let cdb = |v: i32| if v == MUDO { serde_json::Value::Null } else { serde_json::json!(v as f64 / 100.0) };
        let hz = self.hz.load(Relaxed);
        let bits = self.bits_puestos.load(Relaxed) as u8;
        let salida = self.salida_de(hz, bits);
        // null = no aplica, o la prueba está apagada
        let retorno = salida.filter(|s| self.sigue(s)).map(|_| { let s = self.seguidor.lock().unwrap_or_else(|x| x.into_inner()); serde_json::json!({"ppm": s.ppm(), "leidos": s.leidos, "raros": s.raros}) });
        serde_json::json!({
            "retorno": retorno, "interfaz": salida.map(|s| s.interfaz), "alterno": salida.map(|s| s.alterno), "frecuencia": (hz > 0).then_some(hz), "bits": self.bits, "bits_puestos": (hz > 0).then_some(bits),
            "bytes_por_muestra": salida.map(|s| s.bytes_por_muestra), "frecuencias": self.modos.iter().filter(|m| m.bits == self.bits).map(|m| m.hz).collect::<Vec<_>>(),
            "modos": self.modos.iter().map(|m| (m.bits as u32, m.hz)).collect::<Vec<_>>(), "iguales": self.iguales.load(Relaxed), "distintas": self.distintas.load(Relaxed),
            "paquetes_por_segundo": self.por_segundo.load(Relaxed), "bufer_ms": BUFER_MS,
            "volumen_db": cdb(self.actual.load(Relaxed)), "volumen_rechazos": self.rechazos.load(Relaxed), "volumen_leido_db": cdb(self.leido.load(Relaxed)), "volumen_de_nepantla": f64::from_bits(self.propio.load(Acquire)),
            "volumen_del_dac": self.perilla.is_some(), "volumen_maximo_db": self.perilla.as_ref().map(Perilla::maximo), "volumen_minimo_db": self.perilla.as_ref().map(Perilla::minimo),
            "volumen_quien": self.quien_baja(), "motivo": Some(self.motivo()).filter(|m| !m.is_empty()), "recuperados": self.recuperados(), "solo_salida": self.solo_salida, "suelto": self.suelto.load(Relaxed), "con_silencio": self.con_silencio(), "soltar_al_pausar": self.suelta.load(Relaxed), "espero_a_android_ms": self.espero_ms.load(Relaxed), "veces_suelto": self.veces_suelto.load(Relaxed), "perdido": self.perdido.load(Relaxed),
            "paquetes": self.enviados.load(Relaxed), "fallidos": self.fallidos.load(Relaxed), "vaciados": self.vaciados.load(Relaxed), "peor_espera_ms": self.peor_espera_ms.load(Relaxed),
            "prioridad": Some(self.prioridad.load(Relaxed)).filter(|p| *p != i32::MIN),
        })
    }
}

/// Desde aquí el audio va al DAC. Con un hilo que mueve el volumen
pub fn entrar(e: Arc<Exclusivo>) {
    salir();
    // Todavía no suena nada
    { let _uno = e.uno.lock().unwrap_or_else(|p| p.into_inner()); e.soltar(false); }
    *ACTIVO.lock().unwrap_or_else(|p| p.into_inner()) = Some(e.clone());
    // Lo que haya avisado la app mientras se preparaba
    let ajeno = *AJENO.lock().unwrap_or_else(|x| x.into_inner());
    *e.ajeno.lock().unwrap_or_else(|x| x.into_inner()) = ajeno;
    let _ = std::thread::Builder::new().name("nepantla-usb-vol".into()).spawn(move || {
        while e.vivo.load(Relaxed) && !e.perdido.load(Relaxed) { e.ajustar_volumen(); std::thread::sleep(PASO_VOLUMEN); }
    });
}

/// Calla el DAC y suelta el modo. Al volver ya no se usa la conexión: la app puede cerrarla. Dice cómo quedó el reloj del DAC
pub fn salir() -> String {
    let Some(e) = ACTIVO.lock().unwrap_or_else(|p| p.into_inner()).take() else { return String::new() };
    e.vivo.store(false, Relaxed);
    // Espera a que termine el flujo, si había
    drop(e.uno.lock().unwrap_or_else(|p| p.into_inner()));
    std::thread::sleep(PASO_VOLUMEN);
    if e.perdido.load(Relaxed) { String::new() } else { e.devolver() }
}

// ---------- El flujo ----------

/// `quieto`: pausa larga; no se manda ni silencio
/// `cortes_antes`: los que ya había al abrirlo, que son de otras canciones
/// `callado`: avisa cuando ya no suena nada suyo. Su hilo puede seguir de guardia, mandando silencio
struct FlujoUsb { exclusivo: Arc<Exclusivo>, cortes_antes: u32, parar: Arc<AtomicBool>, quieto: Arc<AtomicBool>, callado: Option<std::sync::mpsc::Receiver<()>> }
impl FlujoActivo for FlujoUsb {
    fn subdesbordamientos_backend(&self) -> Option<i32> { Some(self.exclusivo.vaciados.load(Relaxed).saturating_sub(self.cortes_antes).min(i32::MAX as u32) as i32) }
    fn ultimo_corte(&self) -> Option<Corte> { *self.exclusivo.corte.lock().unwrap_or_else(|p| p.into_inner()) }
    fn retraso_ms(&self) -> Option<f64> { Some(BUFER_MS as f64) }
    fn pausar_salida(&self) -> Result<(), String> { self.quieto.store(true, Relaxed); Ok(()) }
    fn reanudar_salida(&self) -> Result<(), String> { self.quieto.store(false, Relaxed); Ok(()) }
}
impl Drop for FlujoUsb {
    fn drop(&mut self) {
        self.parar.store(true, Relaxed);
        // Un error es que el hilo ya acabó
        if let Some(c) = self.callado.take() { let _ = c.recv(); }
    }
}

pub fn abrir(e: Arc<Exclusivo>, peticion: Peticion, mut lector: Lector, compartido: Arc<Compartido>) -> Result<(Box<dyn FlujoActivo>, InfoSalida), ErrorMotor> {
    if e.perdido.load(Relaxed) { return Err(ErrorMotor::fatal("USB_DESCONECTADO", "El DAC USB ya no está")); }
    let (hz, formato) = (peticion.frecuencia, peticion.formato);
    let bits = bits_de(formato);
    let Some((bits, salida)) = bits.and_then(|b| Some((b, e.salida_de(hz, b)?.clone()))).filter(|_| peticion.canales == 2) else {
        return Err(ErrorMotor::fatal("USB_FORMATO", format!("El DAC recibe {} bits, y se pidió {} a {hz} Hz", e.bits, codigos::texto_formato(formato))));
    };
    {
        // El anterior termina de callarse antes de cambiar la frecuencia
        let ini = Instant::now();
        let _espera = Espera::nueva(&e.esperan);
        let _uno = loop {
            match e.uno.try_lock() {
                Ok(t) => break t,
                Err(std::sync::TryLockError::Poisoned(x)) => break x.into_inner(),
                Err(_) if ini.elapsed() < ESPERA_ANTERIOR => std::thread::sleep(Duration::from_millis(2)),
                Err(_) => return Err(ErrorMotor::fatal("USB_OCUPADO", "El DAC todavía suena con lo anterior")),
            }
        };
        // Si Android aún no termina, lo retoma el hilo del flujo, que puede esperar
        if let Err(m) = if e.android_ocupado() { Ok(()) } else { e.poner(hz, bits) } {
            *e.motivo.lock().unwrap_or_else(|x| x.into_inner()) = m.clone();
            if e.puerto.sigue() { return Err(ErrorMotor::fatal("USB_FRECUENCIA", m)); }
            // Se apagó al cambiarlo: probar otra frecuencia no sirve, y la app tiene que saberlo
            e.perdido.store(true, Relaxed);
            return Err(ErrorMotor::fatal("USB_DESCONECTADO", format!("El DAC USB se apagó al cambiarle la frecuencia o los bits: {m}")));
        }
    }
    let (parar, quieto) = (Arc::new(AtomicBool::new(false)), Arc::new(AtomicBool::new(false)));
    let info = InfoSalida {
        backend: "USB exclusivo".into(), frecuencia_solicitada: Some(hz), frecuencia_aceptada: Some(hz), canales_solicitados: Some(2), canales_aceptados: Some(2),
        formato_solicitado: Some(codigos::texto_formato(formato)), formato_aceptado: Some(codigos::texto_formato(formato)),
        modo_compartido: Some("EXCLUSIVO".into()), frames_por_rafaga: Some((hz * ENVIO_MS / 1000) as i32), latencia_estimada_ms: Some(BUFER_MS as f64),
        notas: vec!["Directo al DAC por USB, sin el mezclador de Android".into()], ..InfoSalida::default()
    };
    let (e2, p, q) = (e.clone(), parar.clone(), quieto.clone());
    let cortes_antes = e.vaciados.load(Relaxed);
    let (avisa, callado) = std::sync::mpsc::channel();
    std::thread::Builder::new().name("nepantla-usb".into()).spawn(move || {
        if let Some(p) = prioridad_de_audio() { e.prioridad.store(p, Relaxed); }
        sonar_en(&e, &salida, (hz, bits), &mut lector, &compartido, &p, &q, &|| { let _ = avisa.send(()); });
    }).map_err(|x| ErrorMotor::fatal("USB_SIN_HILO", x.to_string()))?;
    Ok((Box::new(FlujoUsb { exclusivo: e2, cortes_antes, parar, quieto, callado: Some(callado) }), info))
}

/// En cuántos bits va un formato de Core. None = no se manda así por USB
fn bits_de(formato: i32) -> Option<u8> { match formato { codigos::FORMATO_I16 => Some(16), codigos::FORMATO_I24 => Some(24), codigos::FORMATO_I32 => Some(32), _ => None } }

/// Alguien quiere el turno, mientras viva esto
struct Espera<'a>(&'a AtomicU32);
impl<'a> Espera<'a> { fn nueva(n: &'a AtomicU32) -> Self { n.fetch_add(1, Relaxed); Self(n) } }
impl Drop for Espera<'_> { fn drop(&mut self) { self.0.fetch_sub(1, Relaxed); } }

/// Lo que hace el hilo del flujo: toma el turno, deja el DAC en su frecuencia y manda la música hasta que le pidan parar. `callado`: se llama cuando ya no suena nada
/// suyo; después se queda de guardia, por si viene otra canción
#[allow(clippy::too_many_arguments)]
fn sonar_en(e: &Exclusivo, salida: &Salida, (hz, bits): (u32, u8), lector: &mut Lector, compartido: &Compartido, parar: &AtomicBool, quieto: &AtomicBool, callado: &dyn Fn()) {
    let espera = Espera::nueva(&e.esperan);
    let _uno = e.uno.lock().unwrap_or_else(|x| x.into_inner());
    drop(espera);
    if parar.load(Relaxed) || !e.vivo.load(Relaxed) { return; }
    let falla = |tipo: u64| { compartido.metricas.errores_salida.fetch_add(1, Relaxed); compartido.error_backend.store(tipo, Relaxed); };
    let en_pausa = || quieto.load(Relaxed) || compartido.pausa.load(Relaxed);
    e.esperar_a_android(&en_pausa, parar);
    if parar.load(Relaxed) || !e.vivo.load(Relaxed) { return; }
    // Otro flujo pudo cambiarla antes de que este empezara. Con el turno ya no suena nadie más: se pone otra vez, y si no se puede, se dice.
    // 2 = la app vuelve a abrir la salida
    if let Err(m) = e.poner(hz, bits) { log::warn!("El DAC no volvió a {hz} Hz: {m}"); return falla(2); }
    let (mut seguidas, mut interrupciones) = (0, 0);
    // Lo que no llegó al DAC por un fallo: va antes que lo demás
    let mut repetir = VecDeque::new();
    loop {
        // Entra desde el silencio
        if repetir.is_empty() { lector.callar(); }
        let heredado = e.heredado.lock().unwrap_or_else(|x| x.into_inner()).take().filter(|h| (h.hz, h.bits) == (hz, bits));
        let (mut iso, ya) = heredado.map_or_else(|| (e.puerto.flujo(&salida.extremo, salida.retorno.as_ref()), 0), |h| (h.iso, h.en_camino));
        let asentar = if e.cambiado.swap(false, Relaxed) { (ASENTAR_MS / ENVIO_MS) as usize } else { 0 };
        let inicio = Instant::now();
        let motivo = match bombear(e, salida, (hz, bits), iso.as_mut(), (ya, asentar), &mut repetir, lector, compartido, parar, quieto) {
            Ok(en_camino) => {
                callado();
                if let Some(en_camino) = guardia(e, salida, hz, iso.as_mut(), en_camino, quieto) {
                    *e.heredado.lock().unwrap_or_else(|x| x.into_inner()) = Some(Heredado { iso, en_camino, hz, bits });
                } else {
                    // Nadie siguió: se acabó la música
                    drop(iso);
                    e.soltar_del_todo();
                }
                return;
            }
            Err(Perdido(m)) => m,
        };
        let p = iso.pendientes();
        drop(iso);
        for x in p.envios.into_iter().rev() { repetir.push_front(x); }
        // Se van a repetir: todavía no se perdieron
        let _ = e.fallidos.try_update(Relaxed, Relaxed, |n| Some(n.saturating_sub(p.contados)));
        // Android abrió su salida justo al pausar: ya no hay nada que sonar, y es suyo
        if e.solo_salida && e.suelta.load(Relaxed) && compartido.callado_por_pausa(lector.exacta()) && !parar.load(Relaxed) && e.puerto.sigue() {
            // Lo que no llegó es el final de lo que se apagaba: al seguir se oiría un pedacito viejo. En BitPerfect no hay fundido, y es música que falta
            if !lector.exacta() { repetir.clear(); }
            e.soltar(true);
            continue;
        }
        log::warn!("El DAC USB no aceptó un envío: {motivo}");
        *e.motivo.lock().unwrap_or_else(|x| x.into_inner()) = motivo;
        if inicio.elapsed() > VOLVIO { seguidas = 0; }
        interrupciones = if inicio.elapsed() > Duration::from_secs(5) { 1 } else { interrupciones + 1 };
        // Sigue conectado: puede ser que el alterno ya no esté puesto, o un tropiezo. Se pone todo otra vez y se sigue donde iba
        let mut listo = false;
        while !listo && seguidas < REINTENTOS && interrupciones <= INTERRUPCIONES && e.vivo.load(Relaxed) && e.puerto.sigue() {
            seguidas += 1;
            // Ya se quería parar: no hay nada que seguir, pero la próxima lo pone todo otra vez
            if parar.load(Relaxed) { e.hz.store(0, Relaxed); return; }
            std::thread::sleep(DESCANSO * 2 * seguidas);
            e.hz.store(0, Relaxed);
            listo = e.poner(hz, bits).map_err(|m| *e.motivo.lock().unwrap_or_else(|x| x.into_inner()) = m).is_ok();
        }
        if !listo {
            e.fallidos.fetch_add(repetir.iter().map(|x: &(Vec<u32>, Vec<u8>)| x.0.len() as u64).sum(), Relaxed);
            if !e.vivo.load(Relaxed) { return; }
            e.perdido.store(true, Relaxed);
            // 1 = desconectado
            return falla(1);
        }
        e.recuperados.fetch_add(1, Relaxed);
    }
}

/// Entre canciones: silencio, para que el DAC no se quede sin nada de golpe. Hasta que alguien pida el turno: devuelve cuántos envíos quedan en camino, que hereda.
/// None = se acabó sin que nadie siguiera
fn guardia(e: &Exclusivo, salida: &Salida, hz: u32, iso: &mut dyn Isocrono, mut en_camino: usize, quieto: &AtomicBool) -> Option<usize> {
    // Tras una pausa larga ya no recibía nada
    if quieto.load(Relaxed) || e.suelto.load(Relaxed) { return None; }
    let por_segundo = e.por_segundo.load(Relaxed);
    let sigue = e.sigue(salida);
    let mut ritmo = if sigue { Ritmo::que_sigue(hz, por_segundo, salida) } else { Ritmo::nuevo(hz, por_segundo) };
    let mut largos = vec![0u32; (por_segundo * ENVIO_MS / 1000).max(1) as usize];
    let ceros = vec![0u8; largos.len() * (ritmo.mayor() as usize + sigue as usize) * 2 * salida.bytes_por_muestra as usize];
    let ini = Instant::now();
    while ini.elapsed() < GUARDIA && e.vivo.load(Relaxed) {
        if e.esperan.load(Relaxed) > 0 { return Some(en_camino); }
        if sigue { e.oir(iso, &mut ritmo); }
        while en_camino < EN_CAMINO_CALLADO {
            for l in &mut largos { *l = ritmo.siguiente() * 2 * salida.bytes_por_muestra as u32; }
            // Aquí no sonaba nada: si falla, lo ve la canción que siga, que vuelve a poner el DAC
            if iso.enviar(&largos, &ceros[..largos.iter().sum::<u32>() as usize]).is_err() { e.hz.store(0, Relaxed); return None; }
            en_camino += 1;
        }
        match iso.esperar(50) { Ok(Some(_)) => en_camino -= 1, Ok(None) => {} Err(_) => { e.hz.store(0, Relaxed); return None; } }
    }
    None
}

/// Como la de las pistas de audio de Android. Devuelve la que quedó: el sistema puede no darla
fn prioridad_de_audio() -> Option<i32> {
    #[cfg(target_os = "android")]
    // SAFETY: solo cambia y lee la prioridad de este hilo
    return unsafe {
        libc::setpriority(libc::PRIO_PROCESS as _, 0, -19);
        Some(libc::getpriority(libc::PRIO_PROCESS as _, 0))
    };
    #[cfg(not(target_os = "android"))]
    None
}

/// Lo que Linux cuenta de este hilo, para saber por qué hubo un corte: cuánto esperó turno de CPU y cuántas veces hubo que traer su memoria del
/// almacenamiento. Si ninguna de las dos lo explica, el hilo dormía: el aviso del USB llegó tarde. Se crea en el hilo que mide
struct Testigo { turno: Option<std::fs::File>, memoria: Option<std::fs::File>, antes: (Option<u64>, Option<u64>), envios: u32 }

impl Testigo {
    /// Leer cuesta poco, pero no se hace en cada envío: cada medio segundo
    const CADA: u32 = 500 / ENVIO_MS;

    fn nuevo() -> Self {
        let abrir = |que: &str| std::fs::File::open(format!("/proc/thread-self/{que}")).ok();
        let mut t = Self { turno: abrir("schedstat"), memoria: abrir("stat"), antes: (None, None), envios: 0 };
        t.antes = t.leer();
        t
    }

    fn leer(&mut self) -> (Option<u64>, Option<u64>) {
        let texto = |f: &mut Option<std::fs::File>| -> Option<([u8; 512], usize)> {
            use std::io::{Read, Seek, SeekFrom};
            let (f, mut b) = (f.as_mut()?, [0u8; 512]);
            f.seek(SeekFrom::Start(0)).ok()?;
            let n = f.read(&mut b).ok()?;
            Some((b, n))
        };
        let (turno, memoria) = (texto(&mut self.turno), texto(&mut self.memoria));
        (turno.and_then(|(b, n)| turno_ms(std::str::from_utf8(&b[..n]).ok()?)), memoria.and_then(|(b, n)| lecturas(std::str::from_utf8(&b[..n]).ok()?)))
    }

    fn pasar(&mut self) {
        self.envios += 1;
        if self.envios >= Self::CADA { self.envios = 0; self.antes = self.leer(); }
    }

    /// Cuenta desde la última lectura: hasta medio segundo antes del corte
    fn corte(&mut self, espera_ms: u32, tenia_ms: u32) -> Corte {
        let (antes, ahora) = (self.antes, self.leer());
        (self.antes, self.envios) = (ahora, 0);
        let mas = |a: Option<u64>, b: Option<u64>| Some(b?.saturating_sub(a?).min(u32::MAX as u64) as u32);
        Corte { espera_ms, tenia_ms, sin_turno_ms: mas(antes.0, ahora.0), lecturas_de_memoria: mas(antes.1, ahora.1) }
    }
}

/// `schedstat`: nanosegundos corriendo, nanosegundos esperando turno y turnos
fn turno_ms(schedstat: &str) -> Option<u64> { Some(schedstat.split_whitespace().nth(1)?.parse::<u64>().ok()? / 1_000_000) }

/// `majflt`, el campo 12 de `stat`. El 2 es el nombre, entre paréntesis, y puede llevar espacios
fn lecturas(stat: &str) -> Option<u64> { stat.rsplit_once(')')?.1.split_whitespace().nth(9)?.parse().ok() }

/// De 3 a 4 bytes por muestra: los 24 bits van arriba (USB Audio Data Formats, 2.3.1.7.1) y el de abajo, en cero
fn ensanchar(de_3: &[u8], de_4: &mut [u8]) {
    for (m, d) in de_3.chunks_exact(3).zip(de_4.chunks_exact_mut(4)) { d.copy_from_slice(&[0, m[0], m[1], m[2]]); }
}

/// `repetir`: lo que no llegó por un fallo, ya listo para mandar.
/// `ya`: los envíos de silencio que heredó en camino. `asentar`: los de silencio que van antes que la música. Al parar devuelve cuántos quedan en camino, todos de silencio
#[allow(clippy::too_many_arguments)]
fn bombear(e: &Exclusivo, salida: &Salida, (hz, bits): (u32, u8), iso: &mut dyn Isocrono, (ya, mut asentar): (usize, usize), repetir: &mut VecDeque<(Vec<u32>, Vec<u8>)>, lector: &mut Lector, compartido: &Compartido, parar: &AtomicBool, quieto: &AtomicBool) -> Result<usize, Perdido> {
    let por_segundo = e.por_segundo.load(Relaxed);
    let por_envio = (por_segundo * ENVIO_MS / 1000).max(1) as usize;
    let sigue = e.sigue(salida);
    let mut ritmo = if sigue { Ritmo::que_sigue(hz, por_segundo, salida) } else { Ritmo::nuevo(hz, por_segundo) };
    if sigue { iso.escuchar(true); }
    let mut largos = vec![0u32; por_envio];
    let formato = match bits { 16 => codigos::FORMATO_I16, 24 => codigos::FORMATO_I24, _ => codigos::FORMATO_I32 };
    let ancho = salida.bytes_por_muestra as usize;
    // Alineado para enteros de 32 bits. `anchos`: solo si los 24 bits viajan en 4 bytes
    let mayor = por_envio * (ritmo.mayor() as usize + sigue as usize) * 2;
    let mut datos = vec![0i32; mayor];
    let mut anchos = vec![0u8; if bits == 24 && ancho == 4 { mayor * 4 } else { 0 }];
    let (mut en_camino, mut callados) = (ya, 0);
    // Los últimos envíos que fueron puro silencio
    let mut en_silencio = ya;
    // Al parar: lo último que suena
    let mut despedida = None::<Despedida>;
    // Cuándo salió el último envío, y para cuántos ms había en camino con él
    let mut ultimo = None::<(Instant, u32)>;
    let mut testigo = Testigo::nuevo();
    // Si el DAC deja de aceptar, lo que iba en camino no llegó: que no se dé por entregado
    let perdidos = |en_camino: usize| { e.fallidos.fetch_add((en_camino * por_envio) as u64, Relaxed); };
    loop {
        let termina = parar.load(Relaxed) || !e.vivo.load(Relaxed);
        // Con solo la salida tomada no se espera a la pausa larga: Android la quiere ya
        let descansa = quieto.load(Relaxed) || e.solo_salida && e.suelta.load(Relaxed) && compartido.callado_por_pausa(lector.exacta());
        if descansa && !termina && en_camino == 0 {
            if sigue && e.solo_salida && e.suelta.load(Relaxed) && !e.suelto.load(Relaxed) { iso.escuchar(false); }
            e.soltar(false);
            ultimo = None;
            lector.callar();
            std::thread::sleep(Duration::from_millis(20));
            continue;
        }
        // Una pausa corta: el silencio se cerró, y el DAC sigue tomado
        if !descansa && !termina { e.ocupar_a_android(en_camino == 0); }
        if e.suelto.load(Relaxed) && !termina {
            e.esperar_a_android(&|| quieto.load(Relaxed) || compartido.pausa.load(Relaxed), parar);
            // En la espera se pudo pausar otra vez, o parar
            if compartido.pausa.load(Relaxed) { std::thread::sleep(Duration::from_millis(20)); continue; }
            if parar.load(Relaxed) || !e.vivo.load(Relaxed) { continue; }
            e.poner(hz, bits).map_err(Perdido)?;
            e.cambiado.store(false, Relaxed);
            if sigue { iso.escuchar(true); }
            asentar = (ASENTAR_MS / ENVIO_MS) as usize;
        }
        // Otra canción, o se buscó: lo de antes ya no
        if termina || compartido.descartar.load(Relaxed) { repetir.clear(); }
        if termina && despedida.is_none() { despedida = Some(Despedida::nueva(lector, compartido, !descansa && asentar == 0, (hz * DESPEDIDA_MS / 1000) as usize)); }
        if sigue { e.oir(iso, &mut ritmo); }
        // Parando, la despedida y el silencio van detrás de lo que ya iba, aunque el camino esté lleno
        let tope = |en_silencio: usize| if termina { EN_CAMINO + EN_CAMINO_CALLADO } else if en_silencio > 0 { EN_CAMINO_CALLADO } else { EN_CAMINO };
        while en_camino < tope(en_silencio) && !descansa && !(termina && en_silencio >= EN_CAMINO_CALLADO) {
            if let Some((largos, bytes)) = repetir.front().filter(|_| asentar == 0) {
                iso.enviar(largos, bytes).inspect_err(|_| perdidos(en_camino))?;
                repetir.pop_front();
                en_camino += 1;
                en_silencio = 0;
                ultimo = Some((Instant::now(), en_camino as u32 * ENVIO_MS));
                continue;
            }
            let mut muestras = 0;
            for l in &mut largos { let n = ritmo.siguiente() as usize * 2; muestras += n; *l = (n * ancho) as u32; }
            let suyos = muestras * if bits == 24 { 3 } else { ancho };
            lector.fijar_volumen(f64::from_bits(e.propio.load(Acquire)));
            lector.olvidar_corrida();
            // SAFETY: `datos` tiene sitio para `muestras` de hasta 4 bytes, alineado a 4
            let roto = unsafe {
                let destino = datos.as_mut_ptr().cast::<u8>();
                crate::salida::callback_protegido(destino, suyos, || match despedida.as_mut() {
                    Some(d) => d.llenar_crudo(destino, muestras, formato, lector),
                    None if asentar > 0 => llenar_crudo(destino, muestras, formato, None),
                    None => llenar_crudo(destino, muestras, formato, Some((&mut *lector, compartido))),
                })
            };
            if roto { compartido.metricas.errores_salida.fetch_add(1, Relaxed); compartido.error_backend.store(crate::salida::ERROR_BACKEND_PANICO, Relaxed); }
            asentar = asentar.saturating_sub(1);
            // SAFETY: los `suyos` bytes caben en `datos`, y cualquier i32 se puede leer como bytes
            let bytes = unsafe { std::slice::from_raw_parts(datos.as_ptr().cast::<u8>(), suyos) };
            // Antes de mandar: lo que se trabe ahí dentro también cuenta
            let ahora = Instant::now();
            if !anchos.is_empty() { ensanchar(bytes, &mut anchos[..muestras * 4]); }
            let salen = if anchos.is_empty() { bytes } else { &anchos[..muestras * 4] };
            // Se miran los mismos bytes que se mandan: después de esto Nepantla ya no los toca
            let (iguales, distintas) = if roto { (0, 0) } else { lector.comprobar(salen, ancho) };
            iso.enviar(&largos, salen).inspect_err(|_| perdidos(en_camino))?;
            e.iguales.fetch_add(iguales, Relaxed);
            e.distintas.fetch_add(distintas, Relaxed);
            en_camino += 1;
            // Si pasó más de lo que había en camino con el envío anterior, el DAC se quedó sin nada. Al empezar la música aún no hay `BUFER_MS`.
            // Si lo anterior era silencio, no se oyó
            let antes = ultimo.replace((ahora, en_camino as u32 * ENVIO_MS)).filter(|_| en_silencio == 0);
            en_silencio = if bytes.iter().all(|b| *b == 0) { en_silencio + 1 } else { 0 };
            if let Some((espera, tenia)) = antes.map(|(u, tenia)| (ahora.duration_since(u).as_millis() as u32, tenia)) {
                e.peor_espera_ms.fetch_max(espera, Relaxed);
                // Antes que la cuenta: quien la ve subir lee este
                if espera > tenia { *e.corte.lock().unwrap_or_else(|p| p.into_inner()) = Some(testigo.corte(espera, tenia)); e.vaciados.fetch_add(1, Release); }
            }
            testigo.pasar();
        }
        // La música que ya va en camino termina de sonar, y detrás va silencio. Lo que quede de él lo hereda la canción que sigue
        if termina && en_camino <= en_silencio { return Ok(en_camino); }
        match iso.esperar(200).inspect_err(|_| perdidos(en_camino))? {
            Some(fallidos) => {
                en_camino -= 1;
                callados = 0;
                e.enviados.fetch_add(por_envio as u64, Relaxed);
                e.fallidos.fetch_add(fallidos as u64, Relaxed);
            }
            None => { callados += 1; if callados >= 5 { perdidos(en_camino); return Err(Perdido("lleva 1 s sin recibir nada".into())); } }
        }
    }
}

#[cfg(test)]
#[path = "exclusivo_pruebas.rs"]
mod pruebas;
