//! Los efectos de sonido de los botones. Se calculan aquí: nada grabado ni de nadie más.

use std::f64::consts::TAU;
use std::sync::Arc;

/// El orden es el de los botones de la pantalla (ConsolaDj.kt)
pub const NOMBRES: [&str; 12] = [
    "Bocina", "Sirena", "Láser", "Subida", "Caída", "Bombo", "Palmada", "Rasguño", "Aplauso", "Caja", "Platillo", "Timbal",
];
const PICO: f64 = 0.6;

struct Ruido(u64);
impl Ruido {
    /// De −1 a 1, siempre los mismos
    fn siguiente(&mut self) -> f64 {
        self.0 ^= self.0 << 13;
        self.0 ^= self.0 >> 7;
        self.0 ^= self.0 << 17;
        (self.0 >> 11) as f64 / (1u64 << 52) as f64 - 1.0
    }
}

/// Un paso bajo y un paso banda que se mueven
#[derive(Default)]
struct Movil([f64; 2]);
impl Movil {
    /// (graves, banda)
    fn pasar(&mut self, x: f64, hz: f64, k: f64, fs: f64) -> (f64, f64) {
        let g = (std::f64::consts::PI * hz.clamp(20.0, fs * 0.45) / fs).tan();
        let v1 = (self.0[0] + g * (x - self.0[1])) / (1.0 + g * (g + k));
        let v2 = self.0[1] + g * v1;
        self.0 = [2.0 * v1 - self.0[0], 2.0 * v2 - self.0[1]];
        (v2, v1)
    }
}

pub fn todos(fs: u32) -> Vec<Arc<Vec<f32>>> {
    (0..NOMBRES.len()).map(|i| Arc::new(uno(i, fs as f64))).collect()
}

fn uno(cual: usize, fs: f64) -> Vec<f32> {
    let largo = [1.3, 2.4, 0.45, 4.0, 2.5, 0.45, 0.35, 0.42, 0.26, 0.24, 0.09, 0.4][cual];
    let mut ruido = Ruido(0x4e45_5041_4e54_4c41);
    let mut f = [0.0f64; 4];
    let (mut m1, mut m2) = (Movil::default(), Movil::default());
    let n = (largo * fs) as usize;
    let mut v: Vec<f64> = (0..n).map(|i| {
        let t = i as f64 / fs;
        let p = t / largo;
        // Avanza el oscilador `k` a `hz` y da su fase, de 0 a 1
        let mut fase = |k: usize, hz: f64| { f[k] = (f[k] + hz / fs).fract(); f[k] };
        match cual {
            // Bocina: tres toques, el último largo; sierras apenas desafinadas que caen al final
            0 => {
                let toque = [(0.0, 0.13), (0.18, 0.31), (0.36, 1.3)].iter().find(|(a, b)| t >= *a && t < *b);
                let caida = if t > 0.9 { 1.0 - (t - 0.9) * 0.5 } else { 1.0 };
                let s: f64 = [466.0, 469.5, 587.0, 590.0].iter().enumerate().map(|(k, hz)| fase(k, hz * caida) * 2.0 - 1.0).sum();
                let g = toque.map_or(0.0, |(a, b)| ((t - a) * 200.0).min((b - t) * if *b > 1.0 { 3.0 } else { 100.0 }).clamp(0.0, 1.0));
                m1.pasar((s * 0.8).tanh() * g, 3_500.0, 0.9, fs).0
            }
            1 => {
                let hz = 850.0 + 400.0 * (TAU * t * 1.25 - TAU / 4.0).sin();
                (TAU * fase(0, hz)).sin() + 0.25 * (TAU * fase(1, hz * 2.0)).sin()
            }
            2 => (TAU * fase(0, 180.0 + 3_800.0 * (-t * 11.0).exp())).sin() * (-t * 5.0).exp(),
            // Subida: ruido que se abre y se corta en seco
            3 => {
                let r = ruido.siguiente();
                (m1.pasar(r, 200.0 * 40f64.powf(p), 0.35, fs).1 + 0.25 * (TAU * fase(0, 110.0 * 8f64.powf(p))).sin()) * p.powf(1.5)
            }
            4 => {
                let r = ruido.siguiente();
                (TAU * fase(0, 32.0 + 110.0 * (-t * 2.2).exp())).sin() * (-t * 1.3).exp() + m1.pasar(r, 6_000.0 * (-t * 3.0).exp(), 1.0, fs).0 * 0.5 * (-t * 3.0).exp()
            }
            5 => (TAU * fase(0, 46.0 + 180.0 * (-t * 32.0).exp())).sin() * (-t * 9.0).exp(),
            // Palmada: varias manos casi juntas
            6 => {
                let g = [0.0, 0.011, 0.023].iter().map(|a| if t >= *a { (-(t - a) * 160.0).exp() } else { 0.0 }).sum::<f64>()
                    + if t > 0.03 { 0.7 * (-(t - 0.03) * 18.0).exp() } else { 0.0 };
                let r = ruido.siguiente();
                m1.pasar(r, 1_300.0, 0.6, fs).1 * g
            }
            // Aplauso: seco y brillante, para repetirlo muy junto; la palmada es más ancha y tapa a la que sigue
            8 => {
                let g = [0.0, 0.007, 0.014].iter().map(|a| if t >= *a { (-(t - a) * 260.0).exp() } else { 0.0 }).sum::<f64>()
                    + if t > 0.016 { 0.9 * (-(t - 0.016) * 30.0).exp() } else { 0.0 };
                let r = ruido.siguiente();
                (m1.pasar(r, 1_700.0, 0.45, fs).1 + 0.45 * m2.pasar(r, 3_400.0, 0.6, fs).1) * g
            }
            // Caja: el cuerpo y los alambres
            9 => {
                let r = ruido.siguiente();
                let cuerpo = (TAU * fase(0, 185.0 + 120.0 * (-t * 60.0).exp())).sin() * (-t * 26.0).exp();
                cuerpo * 0.8 + m1.pasar(r, 4_200.0, 0.9, fs).1 * (-t * 22.0).exp()
            }
            10 => {
                let r = ruido.siguiente();
                m1.pasar(r, 9_000.0, 0.5, fs).1 * (-t * 60.0).exp()
            }
            // Timbal: agudo y metálico, con el golpe del aro
            11 => {
                let hz = 330.0 + 60.0 * (-t * 45.0).exp();
                let r = ruido.siguiente();
                ((TAU * fase(0, hz)).sin() + 0.5 * (TAU * fase(1, hz * 1.59)).sin() + 0.25 * (TAU * fase(2, hz * 2.14)).sin()) * (-t * 13.0).exp()
                    + r * 0.3 * (-t * 250.0).exp()
            }
            // Rasguño: la mano va y vuelve, y el timbre sube y baja con ella
            _ => {
                let mano = (TAU * t / 0.21).sin().abs();
                let r = ruido.siguiente();
                let s = fase(0, 40.0 + 420.0 * mano) * 2.0 - 1.0;
                (m1.pasar(r, 300.0 + 3_200.0 * mano, 0.3, fs).1 * 0.8 + m2.pasar(s, 400.0 + 2_500.0 * mano, 0.5, fs).1) * mano
            }
        }
    }).collect();
    // Entra y sale sin chasquido
    let borde = (0.003 * fs) as usize;
    for i in 0..borde.min(n / 2) {
        let g = i as f64 / borde as f64;
        v[i] *= g;
        v[n - 1 - i] *= g;
    }
    let pico = v.iter().fold(1e-9f64, |a, x| a.max(x.abs()));
    v.iter().map(|x| (x * PICO / pico) as f32).collect()
}
