//! Sonar directo por el DAC (bloque 2): entrar, mandar el audio y el volumen.
//!
//! **El volumen va primero.** Android baja la música antes de mandarla y deja el DAC al máximo; aquí ya no la baja nadie. Antes de la primera muestra
//! se baja el del DAC y se lee otra vez, por si no hizo caso: entonces la baja Nepantla. Al subirlo va despacio; al bajarlo, enseguida.
//!
//! Con el modo encendido, la salida es esta o ninguna: si el DAC se va, abrir da error y nada pasa a la bocina.

use std::sync::atomic::{AtomicBool, AtomicI32, AtomicU64, Ordering::{Acquire, Relaxed, Release}};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use super::consulta::{self, Consulta, Control, NivelDac};
use super::descriptores::{self, Clase, Dac, Extremo, Frecuencias, Salida};
use crate::contratos::{ErrorMotor, InfoSalida};
use crate::salida::{bufer::Lector, codigos, llenar_crudo, Compartido, FlujoActivo, Peticion};

pub const FRECUENCIA: u32 = 48_000;
/// En centésimas de dB, siempre 0 o menos
pub const VOLUMEN_INICIAL: i32 = -4_000;
pub const MUDO: i32 = i32::MIN;
/// Debajo de esto ya no se oye: de aquí parte el que estaba mudo
const PISO: i32 = -8_000;
/// Cada cuánto se mueve el volumen, y cuánto puede subir de una vez (25 dB por segundo)
const PASO_VOLUMEN: Duration = Duration::from_millis(40);
const SUBIDA_MAXIMA: i32 = 100;
/// Lo que va en cada envío, y cuántos hay en camino (50 ms: aguanta un tropiezo con la pantalla apagada)
const ENVIO_MS: u32 = 5;
const EN_CAMINO: usize = 10;

/// El DAC, ya tomado por la app. Se usa desde varios hilos
pub trait Puerto: Send + Sync {
    fn leer(&self, tipo: u8, pedido: u8, valor: u16, indice: u16, donde: &mut [u8]) -> Result<usize, String>;
    fn escribir(&self, tipo: u8, pedido: u8, valor: u16, indice: u16, datos: &[u8]) -> Result<(), String>;
    fn alterno(&self, interfaz: u8, alterno: u8) -> Result<(), String>;
    /// Paquetes por segundo que lleva ese extremo (depende de la velocidad del puerto)
    fn ritmo(&self, e: &Extremo) -> Result<u32, String>;
    fn flujo(&self, e: &Extremo) -> Box<dyn Isocrono>;
}

/// Ya no hay DAC
#[derive(Debug, PartialEq, Eq)]
pub struct Perdido(pub String);

/// Los envíos de audio, en orden
pub trait Isocrono: Send {
    /// `paquetes`: el largo de cada uno; `datos`: todos seguidos
    fn enviar(&mut self, paquetes: &[u32], datos: &[u8]) -> Result<(), Perdido>;
    /// El siguiente que terminó: cuántos de sus paquetes fallaron. None = ninguno en `ms`
    fn esperar(&mut self, ms: u32) -> Result<Option<u32>, Perdido>;
}

struct Lee<'a>(&'a dyn Puerto);
impl Control for Lee<'_> {
    fn leer(&mut self, tipo: u8, pedido: u8, valor: u16, indice: u16, donde: &mut [u8]) -> Result<usize, String> { self.0.leer(tipo, pedido, valor, indice, donde) }
}

/// Cuántos frames van en cada paquete: a 44.1 kHz no son todos iguales
pub struct Ritmo { hz: u32, por_segundo: u32, resto: u32 }
impl Ritmo {
    pub fn nuevo(hz: u32, por_segundo: u32) -> Self { Self { hz, por_segundo, resto: 0 } }
    pub fn siguiente(&mut self) -> u32 {
        self.resto += self.hz;
        let n = self.resto / self.por_segundo;
        self.resto %= self.por_segundo;
        n
    }
    fn mayor(&self) -> u32 { self.hz.div_ceil(self.por_segundo) }
}

// ---------- Volumen ----------

struct Perilla { niveles: Vec<NivelDac>, indice: u16 }

impl Perilla {
    fn nueva(d: &Dac, s: &Salida, c: &Consulta) -> Option<Self> {
        // Un solo control: el primero que tenga esta salida. Con más de uno en el camino, los demás se quedan como estaban
        let v = s.volumen.iter().find(|v| !v.canales.is_empty())?;
        let niveles: Vec<NivelDac> = c.volumen.iter().filter(|n| n.unidad == v.unidad).cloned().collect();
        // Tiene que mandar sobre los dos oídos: el de todos, o el de cada uno
        let canales: Vec<u8> = niveles.iter().map(|n| n.canal).collect();
        let sirve = canales.contains(&0) || canales.contains(&1) && canales.contains(&2);
        (sirve && niveles.iter().all(|n| n.minimo_db < n.maximo_db)).then_some(Self { niveles, indice: (v.unidad as u16) << 8 | d.interfaz_control as u16 })
    }

    /// Lo que puede poner más cerca de `db`, sin pasar nunca de 0
    fn alcanza(&self, db: f64) -> f64 {
        self.niveles.iter().map(|n| {
            let paso = if n.paso_db > 0.0 { n.paso_db } else { 1.0 / 256.0 };
            (n.minimo_db + ((db - n.minimo_db) / paso).round() * paso).clamp(n.minimo_db, n.maximo_db.min(0.0).max(n.minimo_db))
        }).fold(0.0, f64::min)
    }

    /// true = todos quedaron ahí o más abajo
    fn poner(&self, p: &dyn Puerto, db: f64) -> bool {
        self.niveles.iter().all(|n| {
            let valor = 2 << 8 | n.canal as u16;
            let v = (db.clamp(n.minimo_db, n.maximo_db) * 256.0).round() as i16;
            let mut b = [0u8; 2];
            p.escribir(0x21, 0x01, valor, self.indice, &v.to_le_bytes()).is_ok()
                && [0x81u8, 0x01].iter().any(|pedido| p.leer(0xA1, *pedido, valor, self.indice, &mut b) == Ok(2))
                && i16::from_le_bytes(b) as f64 / 256.0 <= db + n.paso_db.max(0.0) + 0.1
        })
    }
}

/// `db` en centésimas → lo que se le pide al DAC y lo que baja Nepantla (lineal)
fn repartir(perilla: Option<&Perilla>, cdb: i32) -> (Option<f64>, f64) {
    if cdb == MUDO { return (perilla.map(|p| p.alcanza(PISO as f64 / 100.0)), 0.0); }
    let db = (cdb as f64 / 100.0).min(0.0);
    let Some(p) = perilla else { return (None, 10f64.powf(db / 20.0)) };
    let suyo = p.alcanza(db);
    let minimo = p.niveles.iter().map(|n| n.minimo_db).fold(f64::MIN, f64::max);
    // Lo que el DAC no puede bajar. Entre dos pasos suyos no se corrige: la música sigue saliendo exacta
    (Some(suyo), if db < minimo { 10f64.powf((db - minimo) / 20.0) } else { 1.0 })
}

/// El siguiente nivel camino a `objetivo`: baja de golpe y sube poco a poco
fn mover(actual: i32, objetivo: i32) -> i32 {
    if objetivo <= actual { objetivo } else { actual.max(PISO).saturating_add(SUBIDA_MAXIMA).min(objetivo) }
}

// ---------- El modo ----------

pub struct Exclusivo {
    puerto: Arc<dyn Puerto>,
    salida: Salida,
    por_segundo: u32,
    perilla: Option<Perilla>,
    /// Centésimas de dB
    objetivo: AtomicI32,
    actual: AtomicI32,
    /// Lo que baja Nepantla (los bits de un f64)
    propio: AtomicU64,
    perdido: AtomicBool,
    vivo: AtomicBool,
    pub enviados: AtomicU64,
    pub fallidos: AtomicU64,
    /// Un solo flujo a la vez
    uno: Mutex<()>,
}

static ACTIVO: Mutex<Option<Arc<Exclusivo>>> = Mutex::new(None);
pub fn activo() -> Option<Arc<Exclusivo>> { ACTIVO.lock().unwrap_or_else(|p| p.into_inner()).clone() }

impl Exclusivo {
    /// Deja el DAC listo y con el volumen bajo. No manda nada todavía
    pub fn preparar(bytes: &[u8], puerto: Arc<dyn Puerto>) -> Result<Arc<Self>, String> {
        let p = puerto.as_ref();
        let d = descriptores::leer(bytes)?;
        let c = consulta::consultar(&d, &mut Lee(p));
        let v = descriptores::compatible(&d, Some(&c));
        let con = match (v.si, v.con) { (Some(true), Some(con)) => con, _ => return Err(v.motivo) };
        let s = d.salidas.iter().find(|s| (s.interfaz, s.alterno) == con).cloned().ok_or("No tiene esa salida")?;
        if s.bytes_por_muestra != 3 { return Err("Recibe 24 bits en 4 bytes, y todavía no se sabe mandar así".into()); }
        // Callado mientras se prepara
        p.alterno(s.interfaz, 0)?;
        let mut perilla = Perilla::nueva(&d, &s, &c);
        let inicio = VOLUMEN_INICIAL as f64 / 100.0;
        if perilla.as_ref().is_some_and(|k| !k.poner(p, k.alcanza(inicio))) {
            // Dice que tiene volumen, pero no lo baja: no se le vuelve a hacer caso
            perilla = None;
        }
        if let (Clase::Uac2, Frecuencias::DelReloj(r)) = (d.clase, &s.frecuencias) {
            let reloj = consulta::reloj_puesto(&d, &mut Lee(p), *r)?;
            let indice = (reloj as u16) << 8 | d.interfaz_control as u16;
            let ahora = |b: &mut [u8; 4]| p.leer(0xA1, 0x01, 1 << 8, indice, b).ok().filter(|n| *n == 4).map(|_| u32::from_le_bytes(*b));
            let mut b = [0u8; 4];
            if ahora(&mut b) != Some(FRECUENCIA) {
                p.escribir(0x21, 0x01, 1 << 8, indice, &FRECUENCIA.to_le_bytes()).map_err(|e| format!("No aceptó 48 kHz: {e}"))?;
                if ahora(&mut b).is_some_and(|f| f != FRECUENCIA) { return Err("No se quedó en 48 kHz".into()); }
            }
        }
        p.alterno(s.interfaz, s.alterno)?;
        if d.clase == Clase::Uac1 {
            let hz = FRECUENCIA.to_le_bytes();
            let puesta = p.escribir(0x22, 0x01, 1 << 8, s.extremo.direccion as u16, &hz[..3]);
            // El que solo tiene una puede no dejar que se la pongan
            let unica = matches!(&s.frecuencias, Frecuencias::Lista(l) if l.len() == 1);
            if let (Err(e), false) = (puesta, unica) { return Err(format!("No aceptó 48 kHz: {e}")); }
        }
        let por_segundo = p.ritmo(&s.extremo)?;
        if por_segundo == 0 || Ritmo::nuevo(FRECUENCIA, por_segundo).mayor() * 6 > s.extremo.max_bytes { return Err(format!("No caben 48 kHz en {por_segundo} paquetes de {} bytes", s.extremo.max_bytes)); }
        // El silencio, al final: con el volumen ya bajo
        if let Some(v) = s.volumen.iter().find(|v| !v.silencio.is_empty()) {
            for canal in &v.silencio { let _ = p.escribir(0x21, 0x01, 1 << 8 | *canal as u16, (v.unidad as u16) << 8 | d.interfaz_control as u16, &[0]); }
        }
        let propio = repartir(perilla.as_ref(), VOLUMEN_INICIAL).1;
        Ok(Arc::new(Self {
            puerto, salida: s, por_segundo, perilla, objetivo: AtomicI32::new(VOLUMEN_INICIAL), actual: AtomicI32::new(VOLUMEN_INICIAL), propio: AtomicU64::new(propio.to_bits()),
            perdido: AtomicBool::new(false), vivo: AtomicBool::new(true), enviados: AtomicU64::new(0), fallidos: AtomicU64::new(0), uno: Mutex::new(()),
        }))
    }

    pub fn fijar_volumen(&self, cdb: i32) { self.objetivo.store(if cdb == MUDO { MUDO } else { cdb.clamp(PISO, 0) }, Relaxed); }

    /// Un paso hacia el volumen pedido. En su propio hilo: hablarle al DAC tarda
    fn ajustar_volumen(&self) {
        let (actual, objetivo) = (self.actual.load(Relaxed), self.objetivo.load(Relaxed));
        if actual == objetivo { return; }
        let nuevo = mover(actual, objetivo);
        let (suyo, propio) = repartir(self.perilla.as_ref(), nuevo);
        if let (Some(k), Some(db)) = (&self.perilla, suyo) {
            // No obedeció: se queda donde estaba y se vuelve a intentar. Si había que bajar, lo baja Nepantla mientras tanto
            if !k.poner(self.puerto.as_ref(), db) {
                if nuevo < actual { self.propio.store(repartir(None, nuevo).1.to_bits(), Release); }
                return;
            }
        }
        self.propio.store(propio.to_bits(), Release);
        self.actual.store(nuevo, Relaxed);
    }

    pub fn estado(&self) -> serde_json::Value {
        let cdb = |v: i32| if v == MUDO { serde_json::Value::Null } else { serde_json::json!(v as f64 / 100.0) };
        serde_json::json!({
            "interfaz": self.salida.interfaz, "alterno": self.salida.alterno, "frecuencia": FRECUENCIA, "bits": self.salida.bits, "paquetes_por_segundo": self.por_segundo,
            "volumen_db": cdb(self.actual.load(Relaxed)), "volumen_del_dac": self.perilla.is_some(), "perdido": self.perdido.load(Relaxed),
            "paquetes": self.enviados.load(Relaxed), "fallidos": self.fallidos.load(Relaxed),
        })
    }
}

/// Desde aquí el audio va al DAC. Con un hilo que mueve el volumen
pub fn entrar(e: Arc<Exclusivo>) {
    salir();
    *ACTIVO.lock().unwrap_or_else(|p| p.into_inner()) = Some(e.clone());
    let _ = std::thread::Builder::new().name("nepantla-usb-vol".into()).spawn(move || {
        while e.vivo.load(Relaxed) && !e.perdido.load(Relaxed) { e.ajustar_volumen(); std::thread::sleep(PASO_VOLUMEN); }
    });
}

/// Calla el DAC y suelta el modo. Al volver ya no se usa la conexión: la app puede cerrarla
pub fn salir() {
    let Some(e) = ACTIVO.lock().unwrap_or_else(|p| p.into_inner()).take() else { return };
    e.vivo.store(false, Relaxed);
    // Espera a que termine el flujo, si había
    drop(e.uno.lock().unwrap_or_else(|p| p.into_inner()));
    std::thread::sleep(PASO_VOLUMEN);
    if !e.perdido.load(Relaxed) { let _ = e.puerto.alterno(e.salida.interfaz, 0); }
}

// ---------- El flujo ----------

struct FlujoUsb { parar: Arc<AtomicBool>, hilo: Option<std::thread::JoinHandle<()>> }
impl FlujoActivo for FlujoUsb { fn subdesbordamientos_backend(&self) -> Option<i32> { None } }
impl Drop for FlujoUsb {
    fn drop(&mut self) {
        self.parar.store(true, Relaxed);
        if let Some(h) = self.hilo.take() { let _ = h.join(); }
    }
}

pub fn abrir(e: Arc<Exclusivo>, peticion: Peticion, mut lector: Lector, compartido: Arc<Compartido>) -> Result<(Box<dyn FlujoActivo>, InfoSalida), ErrorMotor> {
    if e.perdido.load(Relaxed) { return Err(ErrorMotor::fatal("USB_DESCONECTADO", "El DAC USB ya no está")); }
    if peticion.frecuencia != FRECUENCIA || peticion.canales != 2 || peticion.formato != codigos::FORMATO_I24 {
        return Err(ErrorMotor::fatal("USB_FORMATO", format!("El DAC está a 24 bits y {FRECUENCIA} Hz, y se pidió {} a {} Hz", codigos::texto_formato(peticion.formato), peticion.frecuencia)));
    }
    let parar = Arc::new(AtomicBool::new(false));
    let info = InfoSalida {
        backend: "USB exclusivo".into(), frecuencia_solicitada: Some(FRECUENCIA), frecuencia_aceptada: Some(FRECUENCIA), canales_solicitados: Some(2), canales_aceptados: Some(2),
        formato_solicitado: Some(codigos::texto_formato(codigos::FORMATO_I24)), formato_aceptado: Some(codigos::texto_formato(codigos::FORMATO_I24)),
        modo_compartido: Some("EXCLUSIVO".into()), frames_por_rafaga: Some((FRECUENCIA * ENVIO_MS / 1000) as i32), latencia_estimada_ms: Some((ENVIO_MS as usize * EN_CAMINO) as f64),
        notas: vec!["Directo al DAC por USB, sin el mezclador de Android".into()], ..InfoSalida::default()
    };
    let p = parar.clone();
    let hilo = std::thread::Builder::new().name("nepantla-usb".into()).spawn(move || {
        prioridad_de_audio();
        // El anterior termina de callarse antes de que empiece este
        let _uno = e.uno.lock().unwrap_or_else(|x| x.into_inner());
        // Entra desde el silencio
        lector.callar();
        if let Err(Perdido(motivo)) = bombear(&e, e.puerto.flujo(&e.salida.extremo).as_mut(), &mut lector, &compartido, &p) {
            log::warn!("El DAC USB se perdió: {motivo}");
            e.perdido.store(true, Relaxed);
            compartido.metricas.errores_salida.fetch_add(1, Relaxed);
            // 1 = desconectado
            compartido.error_backend.store(1, Relaxed);
        }
    }).map_err(|x| ErrorMotor::fatal("USB_SIN_HILO", x.to_string()))?;
    Ok((Box::new(FlujoUsb { parar, hilo: Some(hilo) }), info))
}

/// Como la de las pistas de audio de Android
fn prioridad_de_audio() {
    #[cfg(target_os = "android")]
    // SAFETY: solo cambia la prioridad de este hilo
    unsafe { libc::setpriority(libc::PRIO_PROCESS as _, 0, -19); }
}

fn bombear(e: &Exclusivo, iso: &mut dyn Isocrono, lector: &mut Lector, compartido: &Compartido, parar: &AtomicBool) -> Result<(), Perdido> {
    let por_envio = (e.por_segundo * ENVIO_MS / 1000).max(1) as usize;
    let mut ritmo = Ritmo::nuevo(FRECUENCIA, e.por_segundo);
    let mut largos = vec![0u32; por_envio];
    let mut datos = vec![0u8; por_envio * ritmo.mayor() as usize * 6];
    let (mut en_camino, mut callados) = (0, 0);
    loop {
        let termina = parar.load(Relaxed) || !e.vivo.load(Relaxed);
        while en_camino < EN_CAMINO && !termina {
            for l in &mut largos { *l = ritmo.siguiente() * 6; }
            let bytes = largos.iter().sum::<u32>() as usize;
            lector.fijar_volumen(f64::from_bits(e.propio.load(Acquire)));
            // SAFETY: `datos` tiene `bytes` bytes, que son bytes / 3 muestras de 3 bytes (sin alineación)
            let roto = unsafe {
                let destino = datos.as_mut_ptr();
                crate::salida::callback_protegido(destino, bytes, || llenar_crudo(destino, bytes / 3, codigos::FORMATO_I24, Some((&mut *lector, compartido))))
            };
            if roto { compartido.metricas.errores_salida.fetch_add(1, Relaxed); compartido.error_backend.store(crate::salida::ERROR_BACKEND_PANICO, Relaxed); }
            iso.enviar(&largos, &datos[..bytes])?;
            en_camino += 1;
        }
        // Lo que ya va en camino termina de sonar: 50 ms
        if termina && en_camino == 0 { return Ok(()); }
        match iso.esperar(200)? {
            Some(fallidos) => {
                en_camino -= 1;
                callados = 0;
                e.enviados.fetch_add(por_envio as u64, Relaxed);
                e.fallidos.fetch_add(fallidos as u64, Relaxed);
            }
            None => { callados += 1; if callados >= 5 { return Err(Perdido("lleva 1 s sin recibir nada".into())); } }
        }
    }
}

#[cfg(test)]
#[path = "exclusivo_pruebas.rs"]
mod pruebas;
