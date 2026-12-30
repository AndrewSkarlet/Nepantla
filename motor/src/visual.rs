//! 0.41.0: lo que dibujan los visualizadores: volumen de cada canal, bandas, graves y velocidad de la música. Dibuja la app
//! (`Visualizadores.kt`).
//!
//! Como en `vibracion.rs`: mira una copia de lo que ya se escribió en el búfer, en el hilo de la sesión, así que no puede cambiar el
//! sonido. Sin un visualizador abierto no mira nada.

use crate::reloj::Reloj;
use std::collections::VecDeque;
use std::f32::consts::PI;
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::Mutex;

pub const BANDAS: usize = 24;
/// Lo que va antes de las bandas en `numeros`
const SUELTOS: usize = 6;
pub const NUMEROS: usize = SUELTOS + BANDAS;

/// Cuadros por segundo: los de una pantalla normal
const POR_SEGUNDO: u32 = 60;
/// Muestras de cada transformada. A 48 kHz son 43 ms: distingue los graves y todavía sigue los golpes
const VENTANA: usize = 2048;
const GRAVE_HZ: f32 = 45.0;
const AGUDO_HZ: f32 = 16_000.0;
/// Lo más flojo que se dibuja
const PISO_DB: f32 = -66.0;
/// Hasta qué banda cuenta como grave: unos 150 Hz
const BANDAS_GRAVES: usize = 5;
/// Los graves se comparan con lo más fuerte de los últimos segundos: así da igual el volumen con que se grabó
const MEMORIA_S: f32 = 4.0;

/// Para la velocidad: 8 s de ataques
const ATAQUES: usize = 8 * POR_SEGUNDO as usize;
const BPM_MIN: f32 = 60.0;
const BPM_MAX: f32 = 180.0;
/// Menos parecido que esto entre un golpe y el siguiente, y no hay un ritmo claro
const PARECIDO_MINIMO: f32 = 0.15;

/// La sesión va hasta 1 s por delante y Bluetooth puede tardar otros 3
const CUADROS_MAX: usize = 5 * POR_SEGUNDO as usize;
/// Un cuadro más atrasado que esto ya no es lo que se oye
const VIEJO_MS: f64 = 100.0;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Cuadro {
    /// Muestra del búfer a la que corresponde (izquierda y derecha cuentan aparte)
    pub en: u64,
    /// Volumen medio (RMS) y máximo de cada canal. 1.0 = 0 dBFS
    pub medio: [f32; 2],
    pub maximo: [f32; 2],
    /// De 0 a 1
    pub graves: f32,
    /// Estimado con los últimos segundos: puede ser el doble o la mitad. None = no se sabe
    pub bpm: Option<f32>,
    /// De 0 a 1, de grave a agudo
    pub bandas: [f32; BANDAS],
}

impl Cuadro {
    /// Para la app (`CuadroVisual.kt`): medio y máximo de cada canal, graves, bpm (NaN = no se sabe) y las bandas
    pub fn numeros(&self) -> [f32; NUMEROS] {
        let mut n = [0.0; NUMEROS];
        n[..SUELTOS].copy_from_slice(&[self.medio[0], self.medio[1], self.maximo[0], self.maximo[1], self.graves, self.bpm.unwrap_or(f32::NAN)]);
        n[SUELTOS..].copy_from_slice(&self.bandas);
        n
    }
}

struct Analizador {
    /// La muestra que sigue: si llega otra, hubo un salto y se empieza de nuevo
    sigue: u64,
    /// Frames del archivo por cada uno de la transformada: a 192 kHz se promedian de 4 en 4
    junta: usize,
    por_cuadro: usize,
    en_cuadro: usize,
    suma: [f64; 2],
    maximo: [f64; 2],
    juntando: (f32, usize),
    ventana: VecDeque<f32>,
    peso: Vec<f32>,
    giros: Vec<(f32, f32)>,
    /// Dónde empieza y acaba cada banda, en pasos de la transformada
    limites: [f32; BANDAS + 1],
    antes: [f32; BANDAS],
    grave_max: f32,
    ataques: VecDeque<f32>,
    faltan_bpm: u32,
    bpm: Option<f32>,
}

impl Analizador {
    fn nuevo(hz: u32, en: u64) -> Self {
        let hz = hz.max(8_000);
        let junta = (hz as f32 / 48_000.0).round().max(1.0) as usize;
        let por_paso = hz as f32 / junta as f32 / VENTANA as f32;
        // Con una frecuencia baja no hay agudos: las bandas que quedan fuera se quedan en 0
        let limite = |i: usize| GRAVE_HZ * (AGUDO_HZ / GRAVE_HZ).powf(i as f32 / BANDAS as f32) / por_paso;
        Self {
            sigue: en, junta, por_cuadro: (hz / POR_SEGUNDO) as usize, en_cuadro: 0, suma: [0.0; 2], maximo: [0.0; 2], juntando: (0.0, 0),
            ventana: VecDeque::from(vec![0.0; VENTANA]),
            peso: (0..VENTANA).map(|i| 0.5 - 0.5 * (2.0 * PI * i as f32 / VENTANA as f32).cos()).collect(),
            giros: (0..VENTANA / 2).map(|i| (2.0 * PI * i as f32 / VENTANA as f32).sin_cos()).map(|(s, c)| (c, -s)).collect(),
            limites: std::array::from_fn(limite), antes: [0.0; BANDAS], grave_max: 0.0,
            ataques: VecDeque::with_capacity(ATAQUES + 1), faltan_bpm: 0, bpm: None,
        }
    }

    fn mirar(&mut self, datos: &[f64], mut avisar: impl FnMut(Cuadro)) {
        for (i, par) in datos.chunks_exact(2).enumerate() {
            // Un NaN se quedaría en las cuentas
            let [a, b] = [par[0], par[1]].map(|v| if v.is_finite() { v } else { 0.0 });
            for (c, v) in [a, b].into_iter().enumerate() {
                self.suma[c] += v * v;
                self.maximo[c] = self.maximo[c].max(v.abs());
            }
            self.juntando.0 += ((a + b) * 0.5) as f32;
            self.juntando.1 += 1;
            if self.juntando.1 == self.junta {
                self.ventana.pop_front();
                self.ventana.push_back(self.juntando.0 / self.junta as f32);
                self.juntando = (0.0, 0);
            }
            self.en_cuadro += 1;
            if self.en_cuadro == self.por_cuadro {
                // El final de la ventana: un golpe se nota en cuanto entra en ella, y con su centro se dibujaba hasta 21 ms antes de oírse
                avisar(self.cerrar(self.sigue + (i as u64 + 1) * 2));
            }
        }
        self.sigue += datos.len() as u64;
    }

    fn cerrar(&mut self, en: u64) -> Cuadro {
        let n = self.en_cuadro as f64;
        let medio = self.suma.map(|s| (s / n).sqrt() as f32);
        let maximo = self.maximo.map(|v| v as f32);
        (self.en_cuadro, self.suma, self.maximo) = (0, [0.0; 2], [0.0; 2]);
        let bandas = self.bandas();

        let grave = bandas[..BANDAS_GRAVES].iter().copied().fold(0.0, f32::max);
        self.grave_max = grave.max(self.grave_max * (-1.0 / (MEMORIA_S * POR_SEGUNDO as f32)).exp());
        // Entre la mitad del máximo y el máximo: lo que hay siempre no cuenta como golpe
        let graves = if self.grave_max > 0.05 { ((grave / self.grave_max - 0.5) * 2.0).clamp(0.0, 1.0) } else { 0.0 };

        let ataque = bandas.iter().zip(&self.antes).map(|(a, b)| (a - b).max(0.0)).sum::<f32>();
        self.antes = bandas;
        self.ataques.push_back(ataque);
        if self.ataques.len() > ATAQUES { self.ataques.pop_front(); }
        self.faltan_bpm = self.faltan_bpm.saturating_sub(1);
        if self.faltan_bpm == 0 {
            self.faltan_bpm = POR_SEGUNDO;
            self.bpm = velocidad(self.ataques.make_contiguous());
        }
        Cuadro { en, medio, maximo, graves, bpm: self.bpm, bandas }
    }

    fn bandas(&self) -> [f32; BANDAS] {
        let mut x: Vec<(f32, f32)> = self.ventana.iter().zip(&self.peso).map(|(v, p)| (v * p, 0.0)).collect();
        transformar(&mut x, &self.giros);
        // Un seno a 0 dBFS da 1.0: la ventana de Hann deja la mitad, y cada lado de la transformada lleva la otra
        let potencia = |k: usize| x.get(k).filter(|_| k < VENTANA / 2).map_or(0.0, |(a, b)| (a * a + b * b) * (4.0 / VENTANA as f32).powi(2));
        std::array::from_fn(|i| {
            let (de, a) = (self.limites[i], self.limites[i + 1]);
            // Las más graves son más angostas que un paso: ahí se lee entre dos
            let p = if a - de < 1.5 {
                let medio = (de + a) * 0.5;
                let k = medio as usize;
                potencia(k) + (potencia(k + 1) - potencia(k)) * (medio - k as f32)
            } else {
                (de.round() as usize..(a.round() as usize)).map(potencia).fold(0.0, f32::max)
            };
            // La música tiene menos energía cuanto más agudo: sin compensarlo, la derecha casi no se movería
            let db = 10.0 * p.max(1e-12).log10() + i as f32 * 0.8;
            (1.0 - db / PISO_DB).clamp(0.0, 1.0)
        })
    }
}

/// Transformada de Fourier de Cooley y Tukey, en su sitio. `giros`: las potencias de e^(−2πi/n), la primera mitad
fn transformar(x: &mut [(f32, f32)], giros: &[(f32, f32)]) {
    let n = x.len();
    let bits = n.trailing_zeros();
    for i in 0..n {
        let j = i.reverse_bits() >> (usize::BITS - bits);
        if i < j { x.swap(i, j); }
    }
    let mut medio = 1;
    while medio < n {
        let salto = n / (2 * medio);
        for grupo in x.chunks_exact_mut(2 * medio) {
            let (izq, der) = grupo.split_at_mut(medio);
            for (k, (a, b)) in izq.iter_mut().zip(der).enumerate() {
                let (c, s) = giros[k * salto];
                let t = (b.0 * c - b.1 * s, b.0 * s + b.1 * c);
                *b = (a.0 - t.0, a.1 - t.1);
                *a = (a.0 + t.0, a.1 + t.1);
            }
        }
        medio *= 2;
    }
}

/// Cada cuánto se repiten los ataques, en golpes por minuto. None: hay poco que comparar, o no se repiten
fn velocidad(ataques: &[f32]) -> Option<f32> {
    if ataques.len() < ATAQUES / 2 { return None; }
    let media = ataques.iter().sum::<f32>() / ataques.len() as f32;
    let x: Vec<f32> = ataques.iter().map(|v| v - media).collect();
    let total = x.iter().map(|v| v * v).sum::<f32>() / x.len() as f32;
    if total < 1e-6 { return None; }
    let por_minuto = POR_SEGUNDO as f32 * 60.0;
    let parecido = |d: usize| x[d..].iter().zip(&x).map(|(a, b)| a * b).sum::<f32>() / (x.len() - d) as f32 / total;
    let (primero, ultimo) = ((por_minuto / BPM_MAX) as usize, (por_minuto / BPM_MIN) as usize);
    let p: Vec<f32> = (primero - 1..=ultimo + 1).map(parecido).collect();
    // Un ritmo se parece igual al doble y a la mitad: se prefiere lo que esté cerca de 120
    let valor = |i: usize| p[i] * (-0.5 * ((por_minuto / (primero - 1 + i) as f32 / 120.0).log2() / 0.9).powi(2)).exp();
    let i = (1..p.len() - 1).max_by(|a, b| valor(*a).total_cmp(&valor(*b)))?;
    if p[i] < PARECIDO_MINIMO { return None; }
    // El máximo cae entre dos cuadros: la parábola que pasa por los tres puntos dice dónde
    let curva = p[i - 1] - 2.0 * p[i] + p[i + 1];
    let corrido = if curva < 0.0 { (0.5 * (p[i - 1] - p[i + 1]) / curva).clamp(-0.5, 0.5) } else { 0.0 };
    Some(por_minuto / ((primero - 1 + i) as f32 + corrido))
}

#[derive(Default)]
struct Interior { hz: u32, cuadros: VecDeque<Cuadro> }

/// Lo que comparten la sesión (escribe), el callback (dice por dónde va) y la app (pregunta qué se oye)
pub struct Visual {
    activo: AtomicBool,
    reloj: Reloj,
    /// Solo se toma un instante: la pantalla lo espera en cada cuadro
    interior: Mutex<Interior>,
    /// Las cuentas de la sesión, aparte: al llenar el búfer duran más que un cuadro de la pantalla, y el dibujo se trababa
    analizador: Mutex<Option<Analizador>>,
}

impl Visual {
    pub fn nuevo() -> Self { Self { activo: AtomicBool::new(false), reloj: Reloj::nuevo(), interior: Mutex::new(Interior::default()), analizador: Mutex::new(None) } }

    pub fn activo(&self) -> bool { self.activo.load(Relaxed) }
    fn interior(&self) -> std::sync::MutexGuard<'_, Interior> { self.interior.lock().unwrap_or_else(|p| p.into_inner()) }
    fn cuentas(&self) -> std::sync::MutexGuard<'_, Option<Analizador>> { self.analizador.lock().unwrap_or_else(|p| p.into_inner()) }
    #[cfg(test)]
    pub fn en_espera(&self) -> Vec<Cuadro> { self.interior().cuadros.iter().copied().collect() }

    pub fn activar(&self, si: bool) {
        self.activo.store(si, Relaxed);
        if !si {
            self.interior().cuadros = VecDeque::new();
            // Si la sesión está con ellas, no se le espera: las suelta al terminar
            if let Ok(mut a) = self.analizador.try_lock() { *a = None; }
        }
    }

    /// La sesión abrió una salida: el búfer es nuevo y cuenta desde cero
    pub fn abrir(&self, hz: u32, retraso_ms: Option<f64>) {
        *self.interior() = Interior { hz, ..Interior::default() };
        *self.cuentas() = None;
        self.reloj.abrir(retraso_ms);
    }

    /// Lo que la sesión acaba de escribir en el búfer; empieza en la muestra `en`
    pub fn escrito(&self, datos: &[f64], en: u64) {
        if !self.activo() || datos.is_empty() { return; }
        let hz = self.interior().hz;
        let mut cuentas = self.cuentas();
        let a = match &mut *cuentas {
            Some(a) if a.sigue == en => a,
            otro => otro.insert(Analizador::nuevo(hz, en)),
        };
        a.mirar(datos, |c| {
            let mut i = self.interior();
            // Se cerró mientras tanto: esto ya no lo dibuja nadie
            if !self.activo() { return; }
            if i.cuadros.len() >= CUADROS_MAX { i.cuadros.pop_front(); }
            i.cuadros.push_back(c);
        });
        if !self.activo() { *cuentas = None; }
    }

    /// Desde el callback. Seguro para tiempo real: solo atómicos
    #[inline]
    pub fn entregado(&self, hasta: u64, salto: bool) {
        if self.activo() { self.reloj.entregado(hasta, salto, self.reloj.ahora_us()); }
    }

    pub fn medir_retraso(&self, ms: f64) { self.reloj.medir(ms, self.reloj.ahora_us()); }

    /// Lo que se oye ahora. None: no suena nada
    pub fn ahora(&self) -> Option<Cuadro> { self.en(self.reloj.ahora_us()) }

    fn en(&self, ahora: u64) -> Option<Cuadro> {
        if !self.activo() { return None; }
        let mut i = self.interior();
        if i.hz == 0 { return None; }
        let (hz, vale_desde) = (i.hz, self.reloj.vale_desde());
        while i.cuadros.front().is_some_and(|c| c.en <= vale_desde) { i.cuadros.pop_front(); }
        let falta = |c: &Cuadro| self.reloj.falta_ms(c.en, hz, ahora);
        // El último que ya se oyó. Se queda en la lista: la pantalla puede ir más rápido que los cuadros
        while i.cuadros.get(1).is_some_and(|c| falta(c) <= 0.0) { i.cuadros.pop_front(); }
        i.cuadros.front().copied().filter(|c| (-VIEJO_MS..=0.0).contains(&falta(c)))
    }
}

#[cfg(test)]
#[path = "visual_pruebas.rs"]
mod pruebas;
