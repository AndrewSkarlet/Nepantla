//! PlaylistDJ (experimento): una consola de dos platos con scratch, bandas, filtro, eco y efectos.
//!
//! Va aparte de la sesión, que tiene cerca de 1 s de audio hecho por adelantado: un scratch se oiría tarde. Aquí las
//! canciones están enteras en memoria y cada muestra se calcula cuando AAudio la pide. No comparte nada con el
//! reproductor, que tiene que estar en pausa mientras se usa (lo consigue la app con el foco de audio).

pub mod cancion;
pub mod filtros;
pub mod mezclador;
pub mod plato;
pub mod ritmo;
pub mod sonidos;
#[cfg(target_os = "android")]
mod android;
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
mod datos;
mod jni;
#[cfg(test)]
mod pruebas;

use std::sync::atomic::{AtomicBool, AtomicU8, Ordering::Relaxed};
use std::sync::{Arc, Mutex, MutexGuard};

use ringbuf::traits::{Consumer, Producer, Split};
use ringbuf::{HeapCons, HeapProd, HeapRb};
use serde_json::json;
use symphonia::core::io::MediaSource;

use crate::contratos::ErrorMotor;
use cancion::Cancion;
use ritmo::Rejilla;
use mezclador::{leer, tomar, Medidas, Mezclador, Orden};

/// Hasta dónde se puede cambiar la velocidad: el tono cambia con ella, y más ya no parece la misma canción
pub const VELOCIDAD_MIN: f64 = 0.8;
pub const VELOCIDAD_MAX: f64 = 1.2;

struct Puesta { cancion: Arc<Cancion>, rejilla: Option<Rejilla>, /// Se eligió otra: ya no hay que buscar sus golpes
    quitada: Arc<AtomicBool> }

struct Carga { parar: Arc<AtomicBool>, avance: Arc<AtomicU8> }

pub struct Consola {
    ordenes: Mutex<HeapProd<Orden>>,
    basura: Mutex<HeapCons<Arc<Cancion>>>,
    medidas: Arc<Medidas>,
    cargas: Mutex<[Option<Carga>; 2]>,
    /// Lo que está puesto en cada plato, para buscarle los golpes y corregirlos
    puestas: Mutex<[Option<Puesta>; 2]>,
    pub frecuencia: u32,
}

fn candado<T>(m: &Mutex<T>) -> MutexGuard<'_, T> { m.lock().unwrap_or_else(|p| p.into_inner()) }

impl Consola {
    /// La mitad de la pantalla y la que va en el callback
    pub fn nueva(frecuencia: u32) -> (Arc<Self>, Mezclador) {
        let (ordenes, recibe) = HeapRb::new(1024).split();
        let (tira, basura) = HeapRb::new(16).split();
        let medidas = Arc::new(Medidas::default());
        let mezclador = Mezclador::nuevo(frecuencia, recibe, tira, medidas.clone());
        let c = Self { ordenes: Mutex::new(ordenes), basura: Mutex::new(basura), medidas, cargas: Mutex::default(), puestas: Mutex::default(), frecuencia };
        (Arc::new(c), mezclador)
    }

    /// false: la fila está llena (la salida no está sonando) o el dato no sirve
    pub fn ordenar(&self, o: Orden) -> bool { candado(&self.ordenes).try_push(o).is_ok() }

    /// Una orden de la pantalla, con números: es el único sitio que los revisa
    pub fn mandar(&self, que: &str, plato: usize, valor: f64) -> bool {
        if !valor.is_finite() { return false; }
        // Aquí `plato` es el sonido, y el valor, su ritmo; negativo = que pare
        if que == "bucle" {
            let ritmo = (valor >= 0.0).then_some(valor as usize);
            return plato < sonidos::NOMBRES.len() && ritmo.is_none_or(|r| r < ritmo::RITMOS.len()) && self.ordenar(Orden::Bucle(plato, ritmo));
        }
        if plato > 1 { return false; }
        let (p, v) = (plato, valor);
        self.ordenar(match que {
            "sonar" => Orden::Sonar(p, v != 0.0),
            "saltar" => Orden::Saltar(p, v.max(0.0)),
            "tocar" => Orden::Tocar(p, v != 0.0),
            "girar" => Orden::Girar(p, v),
            "velocidad" => Orden::Velocidad(p, v.clamp(VELOCIDAD_MIN, VELOCIDAD_MAX)),
            "volumen" => Orden::Volumen(p, v.clamp(0.0, 1.0)),
            "graves" => Orden::Banda(p, 0, v.clamp(0.0, 2.0)),
            "medios" => Orden::Banda(p, 1, v.clamp(0.0, 2.0)),
            "agudos" => Orden::Banda(p, 2, v.clamp(0.0, 2.0)),
            "filtro" => Orden::Filtro(p, v.clamp(-1.0, 1.0)),
            "eco" => Orden::Eco(p, v.clamp(0.0, 1.0)),
            "eco_tiempo" => Orden::EcoTiempo(p, v),
            "cruce" => Orden::Cruce(v.clamp(-1.0, 1.0)),
            "cruce_corte" => Orden::CruceCorte(v != 0.0),
            "general" => Orden::General(v.clamp(0.0, 1.0)),
            "sonido" if v >= 0.0 && (v as usize) < sonidos::NOMBRES.len() => Orden::Sonido(v as usize),
            "sonidos_nivel" => Orden::NivelSonidos(v.clamp(0.0, 1.5)),
            "alinear" => Orden::Alinear(p),
            "rejilla_mover" | "rejilla_golpes" | "rejilla_aqui" | "rejilla_cada" => return self.corregir(que, p, v),
            "parar_todo" => Orden::PararTodo,
            _ => return false,
        })
    }

    /// Lee la canción (tarda: en un hilo de fondo) y la pone en el plato, parada. Elegir otra cancela la que iba
    pub fn cargar(&self, plato: usize, fuente: Box<dyn MediaSource>, extension: &str) -> Result<serde_json::Value, ErrorMotor> {
        if plato > 1 { return Err(ErrorMotor::fatal("PLATO_INVALIDO", "Solo hay dos platos")); }
        let parar = Arc::new(AtomicBool::new(false));
        let avance = Arc::new(AtomicU8::new(0));
        let nueva = Carga { parar: parar.clone(), avance: avance.clone() };
        if let Some(c) = candado(&self.cargas)[plato].replace(nueva) { c.parar.store(true, Relaxed); }
        let leida = cancion::leer(fuente, extension, self.frecuencia, &parar, &avance);
        let onda = leida.as_ref().ok().map(|c| (c.onda(), c.detalle(), c.puntos_por_segundo()));
        // Con el candado puesto: si otra carga empieza ahora, espera, y la suya entra después
        let mut cargas = candado(&self.cargas);
        if cargas[plato].as_ref().is_some_and(|c| Arc::ptr_eq(&c.parar, &parar)) { cargas[plato] = None; }
        let c = Arc::new(leida?);
        if parar.load(Relaxed) { return Err(ErrorMotor::fatal("CARGA_CANCELADA", "Se eligió otra canción")); }
        let segundos = c.frames() as f64 / self.frecuencia as f64;
        let puesta = Puesta { cancion: c.clone(), rejilla: None, quitada: Arc::default() };
        if let Some(v) = candado(&self.puestas)[plato].replace(puesta) { v.quitada.store(true, Relaxed); }
        if !self.ordenar(Orden::Cargar(plato, c)) { return Err(ErrorMotor::fatal("CONSOLA_PARADA", "La salida de audio no está sonando")); }
        let (onda, (detalle, graves), por_segundo) = onda.unwrap_or_default();
        Ok(json!({ "segundos": segundos, "onda": onda, "detalle": detalle, "graves": graves, "por_segundo": por_segundo }))
    }

    /// Busca los golpes de lo que está puesto (tarda: en un hilo de fondo). Ok(null) = no tiene un ritmo claro
    pub fn golpes(&self, plato: usize, bpm: Option<f64>) -> Result<serde_json::Value, ErrorMotor> {
        let puesta = candado(&self.puestas).get(plato).and_then(|p| p.as_ref()).map(|p| (p.cancion.clone(), p.quitada.clone()));
        let Some((cancion, quitada)) = puesta else { return Err(ErrorMotor::fatal("PLATO_VACIO", "No hay una canción en este plato")) };
        let rejilla = cancion.golpes(bpm.filter(|b| (20.0..=400.0).contains(b)), &quitada)?;
        let mut puestas = candado(&self.puestas);
        let Some(p) = puestas[plato].as_mut().filter(|p| Arc::ptr_eq(&p.cancion, &cancion)) else {
            return Err(ErrorMotor::fatal("CARGA_CANCELADA", "Se eligió otra canción"));
        };
        p.rejilla = rejilla;
        self.ordenar(Orden::Rejilla(plato, rejilla));
        Ok(rejilla.map_or(serde_json::Value::Null, |r| r.json()))
    }

    /// Lo que se corrige a mano: moverla en segundos o en golpes, decir que aquí empieza un compás, o el doble y la mitad
    fn corregir(&self, que: &str, plato: usize, v: f64) -> bool {
        let mut puestas = candado(&self.puestas);
        let Some(p) = &mut puestas[plato] else { return false };
        let Some(r) = p.rejilla else { return false };
        let nueva = match que {
            "rejilla_mover" => r.mover(v),
            "rejilla_golpes" => r.mover(v * r.cada),
            "rejilla_aqui" => Rejilla::nueva(leer(&self.medidas.platos[plato].posicion), r.cada, r.confianza),
            // El golpe que ya estaba bien se queda en su sitio
            _ if v > 0.0 => Rejilla::nueva(r.primero, r.cada * v, r.confianza),
            _ => None,
        };
        let Some(nueva) = nueva else { return false };
        // Lo dijo una persona: ya no es dudosa
        p.rejilla = Some(Rejilla { confianza: 1.0, ..nueva });
        self.ordenar(Orden::Rejilla(plato, p.rejilla))
    }

    pub fn cancelar_cargas(&self) {
        for c in candado(&self.cargas).iter().flatten() { c.parar.store(true, Relaxed); }
        for p in candado(&self.puestas).iter().flatten() { p.quitada.store(true, Relaxed); }
    }

    /// Lo que se ve en la pantalla. Aquí se suelta también la memoria de las canciones quitadas
    pub fn estado(&self) -> serde_json::Value {
        while let Some(c) = { let c = candado(&self.basura).try_pop(); c } { drop(c); }
        let cargas = candado(&self.cargas);
        let rejillas = candado(&self.puestas).each_ref().map(|p| p.as_ref().and_then(|p| p.rejilla).map(|r| r.json()));
        let m = &self.medidas;
        let bucles = m.bucles.load(Relaxed);
        let bucles: Vec<i64> = (0..sonidos::NOMBRES.len()).map(|k| (bucles >> (4 * k) & 15) as i64 - 1).collect();
        let platos: Vec<_> = m.platos.iter().zip(cargas.iter()).zip(rejillas).map(|((p, c), r)| json!({
            "posicion": leer(&p.posicion), "giro": leer(&p.giro), "sonando": p.sonando.load(Relaxed), "pico": tomar(&p.pico),
            "cargando": c.as_ref().map(|c| c.avance.load(Relaxed)),
            "rejilla": r,
        })).collect();
        json!({ "platos": platos, "bucles": bucles, "pico": tomar(&m.pico), "carga": tomar(&m.carga), "limitadas": m.limitadas.load(Relaxed), "frecuencia": self.frecuencia })
    }
}

/// La velocidad del plato que se iguala para que lleve el ritmo del otro. `de`: su BPM; `a`: el BPM del otro y su velocidad.
/// Uno puede estar medido al doble o a la mitad: se toma lo que pida cambiar menos. None = están demasiado lejos
pub fn igualar(de: f64, a: f64, velocidad_a: f64) -> Option<f64> {
    if !(de > 0.0 && a > 0.0 && de.is_finite() && a.is_finite() && velocidad_a.is_finite()) { return None; }
    let v = a * velocidad_a / de;
    [v, v * 2.0, v / 2.0].into_iter().min_by(|x, y| x.ln().abs().total_cmp(&y.ln().abs())).filter(|v| (VELOCIDAD_MIN..=VELOCIDAD_MAX).contains(v))
}
