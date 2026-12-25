//! La mesa: dos platos, crossfader, efectos de sonido y limitador. Todo pasa en el callback de AAudio: aquí no se pide ni
//! se suelta memoria, no hay candados y no se espera a nadie.

use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::Relaxed};
use std::sync::Arc;

use ringbuf::traits::{Consumer, Producer};
use ringbuf::{HeapCons, HeapProd};

use super::cancion::Cancion;
use super::filtros::{Frame, Suave};
use super::plato::{Plato, Tabla};
use super::sonidos;
use crate::limitador::Limitador;

/// Lo que pide la pantalla. El `usize` es el plato: 0 o 1
pub enum Orden {
    Cargar(usize, Arc<Cancion>),
    Sonar(usize, bool),
    Saltar(usize, f64),
    Tocar(usize, bool),
    Girar(usize, f64),
    Velocidad(usize, f64),
    Volumen(usize, f64),
    /// 0 graves, 1 medios, 2 agudos; 1.0 = igual
    Banda(usize, usize, f64),
    Filtro(usize, f64),
    Eco(usize, f64),
    EcoTiempo(usize, f64),
    /// −1 solo el primero, 1 solo el segundo
    Cruce(f64),
    /// true: casi todo el recorrido suenan los dos y corta en la orilla, para scratch
    CruceCorte(bool),
    General(f64),
    Sonido(usize),
    PararTodo,
}

/// Lo que la pantalla lee mientras suena
#[derive(Default)]
pub struct Medida {
    pub posicion: AtomicU64,
    pub giro: AtomicU64,
    pub sonando: AtomicBool,
    /// Pico desde la última lectura
    pub pico: AtomicU64,
}

#[derive(Default)]
pub struct Medidas {
    pub platos: [Medida; 2],
    pub pico: AtomicU64,
    pub limitadas: AtomicU64,
    /// Lo que tarda el callback, como parte del tiempo que tiene (1.0 = todo): el peor caso desde la última lectura
    pub carga: AtomicU64,
}

pub fn guardar(a: &AtomicU64, v: f64) { a.store(v.to_bits(), Relaxed) }
pub fn leer(a: &AtomicU64) -> f64 { f64::from_bits(a.load(Relaxed)) }
/// Lee y vuelve a cero
pub fn tomar(a: &AtomicU64) -> f64 { f64::from_bits(a.swap(0, Relaxed)) }
fn subir(a: &AtomicU64, v: f64) { if v > leer(a) { guardar(a, v) } }

#[derive(Clone, Copy, Default)]
struct Voz { cual: usize, i: usize, viva: bool }

/// Frames que se calculan de una vez
const TROZO: usize = 256;

pub struct Mezclador {
    ordenes: HeapCons<Orden>,
    /// Las canciones quitadas vuelven por aquí: soltar 100 MB dentro del callback cortaría el audio
    basura: HeapProd<Arc<Cancion>>,
    medidas: Arc<Medidas>,
    platos: [Plato; 2],
    tabla: Tabla,
    cruce: f64,
    corte: bool,
    lados: [Suave; 2],
    general: Suave,
    sonidos: Vec<Arc<Vec<f32>>>,
    voces: [Voz; 8],
    limitador: Limitador,
    mezcla: Vec<f64>,
    limitada: Vec<f64>,
    pub fs: u32,
}

fn tirar(basura: &mut HeapProd<Arc<Cancion>>, c: Arc<Cancion>) {
    // No cabe solo si nadie la vacía: se pierde esa memoria antes que cortar el audio
    if let Err(c) = basura.try_push(c) { std::mem::forget(c); }
}

impl Mezclador {
    pub fn nuevo(fs: u32, ordenes: HeapCons<Orden>, basura: HeapProd<Arc<Cancion>>, medidas: Arc<Medidas>) -> Self {
        let f = fs as f64;
        let mut m = Self {
            ordenes, basura, medidas, platos: [Plato::nuevo(f), Plato::nuevo(f)], tabla: Tabla::nueva(), cruce: 0.0, corte: false,
            lados: [Suave::nuevo(1.0, 2.0, f); 2], general: Suave::nuevo(0.8, 5.0, f), sonidos: sonidos::todos(fs), voces: [Voz::default(); 8],
            limitador: Limitador::nuevo(fs), mezcla: Vec::with_capacity(TROZO * 2), limitada: Vec::with_capacity(TROZO * 2 + 8), fs,
        };
        m.cruzar();
        m
    }

    fn cruzar(&mut self) {
        let x = (self.cruce + 1.0) / 2.0;
        let (a, b) = if self.corte {
            // Un 5 % en cada orilla
            (((1.0 - x) * 20.0).min(1.0), (x * 20.0).min(1.0))
        } else {
            // Potencia constante: a la mitad, cada uno a −3 dB
            let (s, c) = (x * std::f64::consts::FRAC_PI_2).sin_cos();
            (if x >= 1.0 { 0.0 } else { c }, s)
        };
        (self.lados[0].meta, self.lados[1].meta) = (a, b);
    }

    fn cumplir(&mut self, o: Orden) {
        match o {
            Orden::Cargar(p, c) => if let Some(v) = self.platos[p].cargar(c) { tirar(&mut self.basura, v) },
            Orden::Sonar(p, si) => self.platos[p].sonando = si,
            Orden::Saltar(p, s) => self.platos[p].saltar(s),
            Orden::Tocar(p, si) => self.platos[p].tocar(si),
            Orden::Girar(p, s) => self.platos[p].girar(s),
            Orden::Velocidad(p, v) => self.platos[p].velocidad = v,
            Orden::Volumen(p, v) => self.platos[p].volumen.meta = v,
            Orden::Banda(p, b, v) => self.platos[p].bandas.ganancias[b].meta = v,
            Orden::Filtro(p, v) => self.platos[p].filtro.perilla.meta = v,
            Orden::Eco(p, v) => self.platos[p].eco.cantidad.meta = v,
            Orden::EcoTiempo(p, s) => self.platos[p].eco.tiempo(s),
            Orden::Cruce(x) => { self.cruce = x; self.cruzar() }
            Orden::CruceCorte(si) => { self.corte = si; self.cruzar() }
            Orden::General(v) => self.general.meta = v,
            Orden::Sonido(cual) => {
                // Sin voz libre se quita la que más lleva
                let v = self.voces.iter_mut().max_by_key(|v| if v.viva { v.i } else { usize::MAX });
                if let Some(v) = v { *v = Voz { cual, i: 0, viva: true } }
            }
            Orden::PararTodo => for p in &mut self.platos { p.sonando = false; p.tocar(false) },
        }
    }

    /// Llena `salida` (estéreo entrelazado)
    pub fn llenar(&mut self, salida: &mut [f32]) {
        while let Some(o) = self.ordenes.try_pop() { self.cumplir(o); }
        for trozo in salida.chunks_mut(TROZO * 2) { self.un_trozo(trozo); }
        let m = &self.medidas;
        for (p, m) in self.platos.iter().zip(&m.platos) {
            guardar(&m.posicion, p.pos / self.fs as f64);
            guardar(&m.giro, p.giro);
            m.sonando.store(p.sonando, Relaxed);
        }
        m.limitadas.store(self.limitador.muestras_limitadas, Relaxed);
    }

    fn un_trozo(&mut self, salida: &mut [f32]) {
        let Self { platos, basura, tabla, lados, general, voces, sonidos, mezcla, limitada, limitador, medidas, .. } = self;
        let mut picos = [0f64; 2];
        mezcla.clear();
        for _ in 0..salida.len() / 2 {
            let mut suma: Frame = [0.0; 2];
            for (k, plato) in platos.iter_mut().enumerate() {
                let x = plato.siguiente(tabla, &mut |c| tirar(basura, c));
                picos[k] = picos[k].max(x[0].abs()).max(x[1].abs());
                let lado = lados[k].siguiente();
                let x = x.map(|x| x * lado);
                let eco = plato.eco.pasar(x);
                for c in 0..2 { suma[c] += x[c] + eco[c]; }
            }
            for v in voces.iter_mut().filter(|v| v.viva) {
                match sonidos[v.cual].get(v.i) {
                    Some(x) => { suma[0] += *x as f64; suma[1] += *x as f64; v.i += 1 }
                    None => v.viva = false,
                }
            }
            let g = general.siguiente();
            mezcla.extend(suma.map(|x| if x.is_finite() { x * g } else { 0.0 }));
        }
        limitador.procesar(mezcla, limitada);
        // El limitador se queda al principio con su anticipación (1.5 ms): va como silencio
        let faltan = salida.len().saturating_sub(limitada.len());
        salida[..faltan].fill(0.0);
        let mut pico = 0f32;
        for (s, x) in salida[faltan..].iter_mut().zip(limitada.iter()) {
            *s = *x as f32;
            pico = pico.max(s.abs());
        }
        for k in 0..2 { subir(&medidas.platos[k].pico, picos[k]); }
        subir(&medidas.pico, pico as f64);
    }

    pub fn anotar_carga(&self, parte: f64) { subir(&self.medidas.carga, parte) }
}
