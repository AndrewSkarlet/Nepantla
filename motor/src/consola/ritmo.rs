//! El compás de la consola: dónde caen los golpes de cada canción, y los efectos que se repiten con ellos.

use serde_json::{json, Value};

use super::VELOCIDAD_MAX;

/// Golpes por compás. Los otros compases existen, pero ni Cuiclatl ni la etiqueta los dicen
pub const COMPAS: f64 = 4.0;
/// Sin ninguna canción puesta, un dembow
const BPM_INICIAL: f64 = 110.0;

/// Dónde caen los golpes, en segundos de canción. `primero` empieza un compás: de 0 a cuatro golpes
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Rejilla {
    pub primero: f64,
    pub cada: f64,
    /// De 0 a 1. 0 = solo se sabe el BPM, y los golpes se ponen a mano
    pub confianza: f64,
}

impl Rejilla {
    /// None si no es un ritmo que se pueda tocar
    pub fn nueva(primero: f64, cada: f64, confianza: f64) -> Option<Self> {
        if !(primero.is_finite() && (60.0 / 400.0..=60.0 / 20.0).contains(&cada)) { return None; }
        Some(Self { primero: primero.rem_euclid(cada * COMPAS), cada, confianza })
    }
    pub fn mover(self, segundos: f64) -> Option<Self> { Self::nueva(self.primero + segundos, self.cada, self.confianza) }
    /// Cuántos golpes van en el segundo `t`, con decimales
    pub fn golpe(&self, t: f64) -> f64 { (t - self.primero) / self.cada }
    pub fn json(&self) -> Value { json!({ "primero": self.primero, "cada": self.cada, "confianza": self.confianza }) }
}

/// Cuánto hay que mover el plato (en segundos de su canción) para que sus golpes caigan con los del otro. Cada uno: su
/// rejilla, dónde va y a qué velocidad. Si uno va al doble, basta con que caigan juntos los que coinciden
pub fn desfase(de: (Rejilla, f64, f64), a: (Rejilla, f64, f64)) -> f64 {
    let dura = |(r, _, v): (Rejilla, f64, f64)| r.cada / v;
    let falta = |(r, t, v): (Rejilla, f64, f64)| (1.0 - r.golpe(t).rem_euclid(1.0)) * r.cada / v;
    let corto = dura(de).min(dura(a));
    let d = falta(de) - falta(a);
    (d - (d / corto).round() * corto) * de.2
}

// ---------- Los efectos en bucle ----------

/// El orden es el de la pantalla (ConsolaDj.kt). Las fracciones son partes de un golpe
pub const RITMOS: [&str; 11] =
    ["Dembow", "Dembow doble", "Ráfaga", "Cada golpe", "2 y 4", "Contratiempo", "1/2", "1/4", "1/8", "1/16", "Cada compás"];

/// Partes de un golpe: caben los dieciseisavos y los tresillos
const TICS: usize = 48;
const TICS_COMPAS: usize = TICS * COMPAS as usize;

/// Qué tan fuerte suena en cada tic de un compás. 0 = nada
pub type Ritmo = [f32; TICS_COMPAS];

pub fn ritmos() -> Vec<Ritmo> { (0..RITMOS.len()).map(un_ritmo).collect() }

fn un_ritmo(cual: usize) -> Ritmo {
    let mut r = [0f32; TICS_COMPAS];
    let mut en = |golpe: f64, nivel: f32| r[(golpe * TICS as f64).round() as usize] = nivel;
    match cual {
        // La caja del dembow: 3 + 3 + 2 dieciseisavos, dos veces por compás
        0 => for g in [0.75, 1.5, 2.75, 3.5] { en(g, 1.0) },
        // Con aplausos muy juntos detrás del segundo, y una ráfaga que lleva al compás que sigue
        1 => for (g, n) in [(0.75, 1.0), (1.5, 1.0), (1.625, 0.7), (2.75, 1.0), (3.5, 1.0), (3.625, 0.7), (3.75, 0.8), (3.875, 0.9)] { en(g, n) },
        // Cada golpe más juntos y más fuertes: 4, 4, 8 y 16
        2 => for (g, veces) in [4, 4, 8, 16].into_iter().enumerate() {
            for k in 0..veces {
                let t = g as f64 + k as f64 / veces as f64;
                en(t, 0.5 + 0.5 * (t / COMPAS) as f32);
            }
        },
        3 => for g in 0..4 { en(g as f64, 1.0) },
        4 => for g in [1.0, 3.0] { en(g, 1.0) },
        5 => for g in 0..4 { en(g as f64 + 0.5, 1.0) },
        6..=9 => {
            let veces = 2usize << (cual - 6);
            for k in 0..4 * veces { en(k as f64 / veces as f64, 1.0) }
        }
        _ => en(0.0, 1.0),
    }
    r
}

/// Cuenta los golpes: los de la canción mientras gira sola, y los suyos cuando se para o tiene la mano encima
pub struct Reloj { golpe: f64, paso: f64, tic: i64, fs: f64 }

impl Reloj {
    pub fn nuevo(fs: f64) -> Self { Self { golpe: 0.0, paso: BPM_INICIAL / 60.0 / fs, tic: -1, fs } }

    /// A qué ritmo sigue cuando la canción no lo lleva
    pub fn ritmo(&mut self, bpm: f64) { self.paso = bpm / 60.0 / self.fs }

    /// Un frame más. Da el tic del compás que acaba de empezar
    #[inline]
    pub fn avanzar(&mut self, cancion: Option<f64>) -> Option<usize> {
        self.golpe = cancion.unwrap_or(self.golpe + self.paso);
        let t = self.golpe * TICS as f64;
        let tic = t.floor();
        if tic as i64 == self.tic { return None; }
        self.tic = tic as i64;
        // Al saltar se cae a la mitad de un tic que ya empezó: ese no suena, o cada salto daría un golpe a destiempo
        (t - tic <= self.paso * TICS as f64 * (VELOCIDAD_MAX + 0.5)).then_some(self.tic.rem_euclid(TICS_COMPAS as i64) as usize)
    }
}
