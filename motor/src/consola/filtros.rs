//! Lo que le pasa al sonido de un plato: tres bandas, filtro y eco. Nada pide memoria después de crearse.

use std::f64::consts::{FRAC_1_SQRT_2, PI, TAU};

pub type Frame = [f64; 2];

/// Se acerca al valor pedido sin escalones: un control que salta se oye como un chasquido
#[derive(Clone, Copy)]
pub struct Suave { valor: f64, pub meta: f64, paso: f64 }

impl Suave {
    pub fn nuevo(valor: f64, ms: f64, fs: f64) -> Self {
        Self { valor, meta: valor, paso: 1.0 - (-1000.0 / (ms * fs)).exp() }
    }
    #[inline]
    pub fn siguiente(&mut self) -> f64 {
        self.valor += (self.meta - self.valor) * self.paso;
        // Llega de verdad: el 1 exacto deja pasar la señal tal cual, y un resto diminuto cuesta CPU
        if (self.meta - self.valor).abs() < 1e-6 { self.valor = self.meta; }
        self.valor
    }
}

/// Un biquad (forma transpuesta II), estéreo
#[derive(Clone, Copy)]
struct Biquad { b0: f64, b1: f64, b2: f64, a1: f64, a2: f64, z: [[f64; 2]; 2] }

impl Biquad {
    /// Butterworth de segundo orden: pasa lo de abajo o lo de arriba de `hz`
    fn butterworth(hz: f64, fs: f64, agudos: bool) -> Self {
        // En una salida de 8 kHz el cruce de los agudos pasaría de la mitad de la frecuencia
        let w = TAU * hz.min(fs * 0.45) / fs;
        let (s, c) = w.sin_cos();
        let alfa = s * FRAC_1_SQRT_2;
        let a0 = 1.0 + alfa;
        let (b0, b1) = if agudos { ((1.0 + c) / 2.0, -(1.0 + c)) } else { ((1.0 - c) / 2.0, 1.0 - c) };
        Self { b0: b0 / a0, b1: b1 / a0, b2: b0 / a0, a1: -2.0 * c / a0, a2: (1.0 - alfa) / a0, z: [[0.0; 2]; 2] }
    }
    #[inline]
    fn pasar(&mut self, x: Frame) -> Frame {
        let mut y = [0.0; 2];
        for c in 0..2 {
            let z = &mut self.z[c];
            y[c] = self.b0 * x[c] + z[0];
            z[0] = self.b1 * x[c] - self.a1 * y[c] + z[1];
            z[1] = self.b2 * x[c] - self.a2 * y[c];
        }
        y
    }
}

/// Dos Butterworth seguidos (Linkwitz-Riley): graves y agudos separados así, sumados, dan el nivel original
#[derive(Clone, Copy)]
struct Cruce([Biquad; 2]);

impl Cruce {
    fn nuevo(hz: f64, fs: f64, agudos: bool) -> Self { Self([Biquad::butterworth(hz, fs, agudos); 2]) }
    #[inline]
    fn pasar(&mut self, x: Frame) -> Frame { let y = self.0[0].pasar(x); self.0[1].pasar(y) }
}

const GRAVES_HZ: f64 = 250.0;
const AGUDOS_HZ: f64 = 2_500.0;

/// Graves, medios y agudos. En 0 una banda desaparece, como en una mesa de DJ
pub struct Bandas {
    bajo: Cruce,
    alto: Cruce,
    medio_bajo: Cruce,
    medio_alto: Cruce,
    // Los graves pasan también por el segundo cruce: si no, llegarían con otra fase y al sumar habría un hueco
    fase: [Cruce; 2],
    pub ganancias: [Suave; 3],
}

impl Bandas {
    pub fn nuevas(fs: f64) -> Self {
        Self {
            bajo: Cruce::nuevo(GRAVES_HZ, fs, false), alto: Cruce::nuevo(GRAVES_HZ, fs, true),
            medio_bajo: Cruce::nuevo(AGUDOS_HZ, fs, false), medio_alto: Cruce::nuevo(AGUDOS_HZ, fs, true),
            fase: [Cruce::nuevo(AGUDOS_HZ, fs, false), Cruce::nuevo(AGUDOS_HZ, fs, true)],
            ganancias: [Suave::nuevo(1.0, 5.0, fs); 3],
        }
    }
    #[inline]
    pub fn pasar(&mut self, x: Frame) -> Frame {
        let g = self.bajo.pasar(x);
        let (g1, g2) = (self.fase[0].pasar(g), self.fase[1].pasar(g));
        let resto = self.alto.pasar(x);
        let (m, a) = (self.medio_bajo.pasar(resto), self.medio_alto.pasar(resto));
        let [kg, km, ka] = [self.ganancias[0].siguiente(), self.ganancias[1].siguiente(), self.ganancias[2].siguiente()];
        [0, 1].map(|c| (g1[c] + g2[c]) * kg + m[c] * km + a[c] * ka)
    }
}

/// Cada cuántos frames se recalcula el filtro mientras se mueve
const TRAMO_FILTRO: u32 = 16;

/// Una perilla: al centro no hace nada, a la izquierda quita agudos y a la derecha quita graves
pub struct Filtro { pub perilla: Suave, fs: f64, cuenta: u32, g: f64, k: f64, z: [[f64; 2]; 2] }

impl Filtro {
    pub fn nuevo(fs: f64) -> Self {
        Self { perilla: Suave::nuevo(0.0, 15.0, fs), fs, cuenta: 0, g: 0.0, k: 1.0, z: [[0.0; 2]; 2] }
    }
    #[inline]
    pub fn pasar(&mut self, x: Frame) -> Frame {
        let p = self.perilla.siguiente();
        if p == 0.0 && self.perilla.meta == 0.0 {
            (self.z, self.cuenta) = ([[0.0; 2]; 2], 0);
            return x;
        }
        if self.cuenta == 0 {
            // De 20 kHz a 100 Hz, o de 20 Hz a 8 kHz, en octavas
            let hz = if p < 0.0 { 20_000.0 * (0.005f64).powf(-p) } else { 20.0 * (400f64).powf(p) };
            self.g = (PI * hz.min(self.fs * 0.45) / self.fs).tan();
            self.k = 1.0;
            self.cuenta = TRAMO_FILTRO;
        }
        self.cuenta -= 1;
        // Cerca del centro entra cruzando con el original
        let mezcla = (p.abs() * 20.0).min(1.0);
        let (g, k) = (self.g, self.k);
        let a = 1.0 / (1.0 + g * (g + k));
        [0, 1].map(|c| {
            // Variable de estado con integradores trapezoidales: aguanta que la perilla se mueva rápido
            let z = &mut self.z[c];
            let v1 = a * (z[0] + g * (x[c] - z[1]));
            let v2 = z[1] + g * v1;
            *z = [2.0 * v1 - z[0], 2.0 * v2 - z[1]];
            let y = if p < 0.0 { v2 } else { x[c] - k * v1 - v2 };
            x[c] + (y - x[c]) * mezcla
        })
    }
}

const ECO_SEGUNDOS_MAX: f64 = 2.0;
const REPITE: f64 = 0.55;

/// Eco que sigue sonando al bajar el volumen o al quitarlo: va después de los faders
pub struct Eco { linea: Vec<Frame>, i: usize, pub cantidad: Suave, segundos: Suave, fs: f64, queda: usize }

impl Eco {
    pub fn nuevo(fs: f64) -> Self {
        Self {
            linea: vec![[0.0; 2]; (ECO_SEGUNDOS_MAX * fs) as usize + 4], i: 0, cantidad: Suave::nuevo(0.0, 10.0, fs),
            segundos: Suave::nuevo(0.375, 80.0, fs), fs, queda: 0,
        }
    }
    pub fn tiempo(&mut self, segundos: f64) { self.segundos.meta = segundos.clamp(0.05, ECO_SEGUNDOS_MAX); }
    /// Devuelve solo las repeticiones
    #[inline]
    pub fn pasar(&mut self, x: Frame) -> Frame {
        let cantidad = self.cantidad.siguiente();
        let atras = self.segundos.siguiente() * self.fs;
        let n = self.linea.len();
        if cantidad > 0.0 {
            // Unas 20 vueltas de la línea bajan 100 dB; después ya no hay nada que repetir
            self.queda = n * 20;
        } else if self.queda == 0 {
            return [0.0; 2];
        }
        self.queda = self.queda.saturating_sub(1);
        let entero = atras as usize;
        let f = atras - entero as f64;
        let (a, b) = (self.linea[(self.i + n - entero) % n], self.linea[(self.i + n - entero - 1) % n]);
        let y = [0, 1].map(|c| a[c] + (b[c] - a[c]) * f);
        self.linea[self.i] = [0, 1].map(|c| {
            let v = x[c] * cantidad + y[c] * REPITE;
            // Los números casi cero son lentísimos en algunos procesadores
            if v.abs() < 1e-12 { 0.0 } else { v }
        });
        self.i = (self.i + 1) % n;
        y
    }
}
