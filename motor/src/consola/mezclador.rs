//! La mesa: dos platos, crossfader, efectos de sonido y limitador. Todo pasa en el callback de AAudio: aquí no se pide ni
//! se suelta memoria, no hay candados y no se espera a nadie.

use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::Relaxed};
use std::sync::Arc;

use ringbuf::traits::{Consumer, Producer};
use ringbuf::{HeapCons, HeapProd};

use super::cancion::Cancion;
use super::filtros::{Frame, Suave};
use super::plato::{Plato, Tabla};
use super::ritmo::{self, Rejilla, Reloj, Ritmo};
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
    /// Repite un sonido con un ritmo; None = ya no
    Bucle(usize, Option<usize>),
    NivelSonidos(f64),
    Rejilla(usize, Option<Rejilla>),
    /// Mueve el plato para que sus golpes caigan con los del otro
    Alinear(usize),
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
    /// Qué ritmo repite cada sonido: 4 bits por sonido, 0 = ninguno
    pub bucles: AtomicU64,
    /// Lo que tarda el callback, como parte del tiempo que tiene (1.0 = todo): el peor caso desde la última lectura
    pub carga: AtomicU64,
}

pub fn guardar(a: &AtomicU64, v: f64) { a.store(v.to_bits(), Relaxed) }
pub fn leer(a: &AtomicU64) -> f64 { f64::from_bits(a.load(Relaxed)) }
/// Lee y vuelve a cero
pub fn tomar(a: &AtomicU64) -> f64 { f64::from_bits(a.swap(0, Relaxed)) }
fn subir(a: &AtomicU64, v: f64) { if v > leer(a) { guardar(a, v) } }

#[derive(Clone, Copy, Default)]
struct Voz { cual: usize, i: usize, viva: bool, nivel: f32, /// Baja a 0 cuando su bucle vuelve a sonar: cortar en seco se oiría
    fundido: f32, apagando: bool, de_bucle: bool }

#[derive(Clone, Copy, Default)]
struct Bucle { ritmo: Option<usize>, /// Frames desde que sonó
    hace: u32 }

/// Un mismo bucle no suena dos veces en menos que esto, aunque el reloj salte un poco hacia atrás
const REPETIDO_MS: u32 = 12;
const APAGAR_MS: f32 = 4.0;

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
    voces: [Voz; 16],
    nivel_sonidos: Suave,
    ritmos: Vec<Ritmo>,
    bucles: [Bucle; sonidos::NOMBRES.len()],
    reloj: Reloj,
    /// El plato que lleva el ritmo de los bucles
    maestro: usize,
    limitador: Limitador,
    mezcla: Vec<f64>,
    limitada: Vec<f64>,
    pub fs: u32,
}

fn tirar(basura: &mut HeapProd<Arc<Cancion>>, c: Arc<Cancion>) {
    // No cabe solo si nadie la vacía: se pierde esa memoria antes que cortar el audio
    if let Err(c) = basura.try_push(c) { std::mem::forget(c); }
}

/// Sin voz libre se quita la que más lleva
fn soltar(voces: &mut [Voz], cual: usize, nivel: f32, de_bucle: bool) {
    let v = voces.iter_mut().max_by_key(|v| if v.viva { v.i } else { usize::MAX });
    if let Some(v) = v { *v = Voz { cual, i: 0, viva: true, nivel, fundido: 1.0, apagando: false, de_bucle } }
}

/// Lo que venía sonando del bucle de este sonido. Lo tocado a mano se queda
fn apagar(voces: &mut [Voz], cual: usize) {
    for v in voces.iter_mut().filter(|v| v.viva && v.de_bucle && v.cual == cual) { v.apagando = true; }
}

impl Mezclador {
    pub fn nuevo(fs: u32, ordenes: HeapCons<Orden>, basura: HeapProd<Arc<Cancion>>, medidas: Arc<Medidas>) -> Self {
        let f = fs as f64;
        let mut m = Self {
            ordenes, basura, medidas, platos: [Plato::nuevo(f), Plato::nuevo(f)], tabla: Tabla::nueva(), cruce: 0.0, corte: false,
            lados: [Suave::nuevo(1.0, 2.0, f); 2], general: Suave::nuevo(0.8, 5.0, f), sonidos: sonidos::todos(fs), voces: [Voz::default(); 16],
            nivel_sonidos: Suave::nuevo(1.0, 5.0, f), ritmos: ritmo::ritmos(), bucles: Default::default(), reloj: Reloj::nuevo(f), maestro: 0,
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
            Orden::Sonido(cual) => soltar(&mut self.voces, cual, 1.0, false),
            Orden::Bucle(cual, ritmo) => {
                self.bucles[cual] = Bucle { ritmo, hace: u32::MAX };
                if ritmo.is_none() { apagar(&mut self.voces, cual) }
            }
            Orden::NivelSonidos(v) => self.nivel_sonidos.meta = v,
            Orden::Rejilla(p, r) => self.platos[p].rejilla = r,
            Orden::Alinear(p) => {
                let de = |p: &Plato| p.rejilla.map(|r| (r, p.pos / self.fs as f64, p.velocidad));
                if let (Some(a), Some(b)) = (de(&self.platos[p]), de(&self.platos[1 - p])) { self.platos[p].empujar(ritmo::desfase(a, b)) }
            }
            Orden::PararTodo => {
                for p in &mut self.platos { p.sonando = false; p.tocar(false) }
                for cual in 0..self.bucles.len() { self.cumplir(Orden::Bucle(cual, None)) }
            }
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
        let bucles = self.bucles.iter().enumerate().map(|(k, b)| b.ritmo.map_or(0, |r| r as u64 + 1) << (4 * k)).sum();
        m.bucles.store(bucles, Relaxed);
        m.limitadas.store(self.limitador.muestras_limitadas, Relaxed);
    }

    fn un_trozo(&mut self, salida: &mut [f32]) {
        // El que lleva el ritmo lo sigue llevando mientras suene y se oiga
        let lleva = |p: &Plato, lado: &Suave| p.sonando && p.rejilla.is_some() && lado.meta > 0.1;
        let (m, o) = (self.maestro, 1 - self.maestro);
        if !lleva(&self.platos[m], &self.lados[m]) && lleva(&self.platos[o], &self.lados[o]) { self.maestro = o; }
        if let Some(r) = self.platos[self.maestro].rejilla { self.reloj.ritmo(60.0 / r.cada * self.platos[self.maestro].velocidad); }
        let Self { platos, maestro, reloj, ritmos, bucles, nivel_sonidos, fs, basura, tabla, lados, general, voces, sonidos, mezcla, limitada, limitador, medidas, .. } = self;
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
            let tic = reloj.avanzar(platos[*maestro].golpe());
            for (cual, b) in bucles.iter_mut().enumerate() {
                let Some(r) = b.ritmo else { continue };
                b.hace = b.hace.saturating_add(1);
                let nivel = tic.map_or(0.0, |t| ritmos[r][t]);
                if nivel > 0.0 && b.hace > REPETIDO_MS * *fs / 1000 {
                    b.hace = 0;
                    apagar(voces, cual);
                    soltar(voces, cual, nivel, true);
                }
            }
            let nivel = nivel_sonidos.siguiente();
            for v in voces.iter_mut().filter(|v| v.viva) {
                match sonidos[v.cual].get(v.i) {
                    Some(x) if v.fundido > 0.0 => {
                        let x = (*x * v.nivel * v.fundido) as f64 * nivel;
                        suma[0] += x;
                        suma[1] += x;
                        v.i += 1;
                        if v.apagando { v.fundido -= 1000.0 / (APAGAR_MS * *fs as f32) }
                    }
                    _ => v.viva = false,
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
