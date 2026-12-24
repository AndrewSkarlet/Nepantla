//! Dither, y a 16 bits también noise shaping (0.32.0).
//!
//! Al bajar de bits siempre queda un error. El dither TPDF lo vuelve ruido parejo, sin distorsión. El noise shaping le resta a cada
//! muestra parte de los errores anteriores: el ruido total sube un poco, pero se va de los 2 a 5 kHz, donde el oído es más fino, hacia
//! los agudos más altos, donde casi no se oye.
//!
//! El filtro se calcula para cada frecuencia de salida, y es nuestro: de todos los de `ORDEN`, el que deja menos ruido pesado con el
//! umbral de audición (la fórmula de Terhardt, 1979). Es el mismo problema que la predicción lineal, así que sale con Levinson-Durbin,
//! y por eso siempre es estable. A 24 bits basta el dither: el ruido ya está a unos −140 dBFS.

use crate::contratos::DitherTpdf;

const ORDEN: usize = 8;
/// Cuánto se deja subir el umbral desde su punto más fino (dB). Con más, el ruido de los agudos altos crece sin que se gane nada
const RANGO_DB: f64 = 30.0;

/// Umbral de audición en dB
fn umbral_db(hz: f64) -> f64 {
    let k = hz.max(20.0) / 1_000.0;
    3.64 * k.powf(-0.8) - 6.5 * (-0.6 * (k - 3.3).powi(2)).exp() + 1e-3 * k.powi(4)
}

fn disenar(fs: f64) -> [f64; ORDEN] {
    const PUNTOS: usize = 1_024;
    let hz = |i: usize| (i as f64 + 0.5) / PUNTOS as f64 * fs / 2.0;
    let minimo = (0..PUNTOS).map(|i| umbral_db(hz(i))).fold(f64::INFINITY, f64::min);
    // Autocorrelación del peso (lo que más se oye pesa más)
    let mut r = [0.0; ORDEN + 1];
    for i in 0..PUNTOS {
        let peso = 10f64.powf(-umbral_db(hz(i)).min(minimo + RANGO_DB) / 10.0);
        for (k, x) in r.iter_mut().enumerate() {
            *x += peso * (std::f64::consts::PI * (i as f64 + 0.5) / PUNTOS as f64 * k as f64).cos();
        }
    }
    let (mut c, mut queda) = ([0.0; ORDEN], r[0]);
    for i in 0..ORDEN {
        let k = (r[i + 1] - (0..i).map(|j| c[j] * r[i - j]).sum::<f64>()) / queda;
        let antes = c;
        for j in 0..i { c[j] = antes[j] - k * antes[i - 1 - j]; }
        c[i] = k;
        queda *= 1.0 - k * k;
    }
    c
}

pub struct Ruido {
    tpdf: DitherTpdf,
    filtro: [f64; ORDEN],
    /// Los últimos errores de cada canal, el más nuevo primero (en pasos de 16 bits)
    errores: [[f64; ORDEN]; 2],
}

impl Ruido {
    pub fn nuevo(frecuencia: u32) -> Self {
        Self { tpdf: DitherTpdf::default(), filtro: disenar(frecuencia as f64), errores: [[0.0; ORDEN]; 2] }
    }

    /// Lo que sigue va exacto: los errores de antes ya no cuentan
    pub fn olvidar(&mut self) { self.errores = [[0.0; ORDEN]; 2]; }

    /// `x` en pasos de la salida → entero, solo con dither
    #[inline]
    pub fn redondear(&mut self, x: f64) -> f64 { (x + self.tpdf.ruido()).round() }

    /// Igual, con noise shaping
    #[inline]
    pub fn moldear(&mut self, x: f64, canal: usize) -> f64 {
        // Un NaN se quedaría dando vueltas en los errores
        if !x.is_finite() { return 0.0; }
        let e = &mut self.errores[canal & 1];
        let v = x - self.filtro.iter().zip(e.iter()).map(|(c, e)| c * e).sum::<f64>();
        let y = (v + self.tpdf.ruido()).round();
        e.copy_within(..ORDEN - 1, 1);
        // Antes de saturar: al pasar de escala completa el error no se acumula
        e[0] = y - v;
        y
    }
}

/// Deshace el noise shaping de un canal: del error que se mide a la salida al que se hizo en cada redondeo. Así las pruebas ven si hubo
/// un solo dither, y si fue TPDF
#[cfg(test)]
pub fn blanquear(error: impl Iterator<Item = f64>, frecuencia: u32) -> Vec<f64> {
    let filtro = disenar(frecuencia as f64);
    let mut e: Vec<f64> = Vec::new();
    for x in error {
        let n = e.len();
        e.push(x + (0..ORDEN.min(n)).map(|k| filtro[k] * e[n - 1 - k]).sum::<f64>());
    }
    e
}

#[cfg(test)]
mod pruebas {
    use super::*;

    /// Potencia del ruido entre dos frecuencias contra la del dither solo (dB)
    fn cambio_db(fs: f64, desde: f64, hasta: f64, peso: impl Fn(f64) -> f64) -> f64 {
        let c = disenar(fs);
        let (mut con, mut sin) = (0.0, 0.0);
        for i in 0..4_000 {
            let hz = desde + (hasta - desde) * (i as f64 + 0.5) / 4_000.0;
            let w = std::f64::consts::TAU * hz / fs;
            let (mut re, mut im) = (1.0, 0.0);
            for (k, x) in c.iter().enumerate() { re -= x * (w * (k + 1) as f64).cos(); im += x * (w * (k + 1) as f64).sin(); }
            con += (re * re + im * im) * peso(hz);
            sin += peso(hz);
        }
        10.0 * (con / sin).log10()
    }

    /// Lo que se oye baja, y lo que sube arriba no se dispara
    #[test]
    fn el_ruido_se_va_a_donde_no_se_oye() {
        for fs in [44_100.0, 48_000.0, 96_000.0, 192_000.0] {
            let audible = cambio_db(fs, 20.0, 20_000.0, |hz| 10f64.powf(-umbral_db(hz) / 10.0));
            assert!(audible < -11.0, "{fs}: audible {audible:.1} dB");
            assert!(cambio_db(fs, 2_000.0, 5_000.0, |_| 1.0) < -14.0);
            let total = cambio_db(fs, 0.0, fs / 2.0, |_| 1.0);
            assert!((0.0..9.0).contains(&total), "{fs}: total {total:.1} dB");
        }
        // Las bajas también dan un filtro que sirve
        for fs in [8_000.0, 22_050.0] { assert!(cambio_db(fs, 0.0, fs / 2.0, |_| 1.0) < 9.0); }
    }

    /// El ruido de verdad tiene esa forma: el promedio sigue a la señal y cada redondeo lleva un TPDF
    #[test]
    fn cada_redondeo_lleva_un_tpdf() {
        let mut r = Ruido::nuevo(48_000);
        let e: Vec<f64> = (0..200_000).map(|_| r.moldear(0.3, 0) - 0.3).collect();
        assert!((e.iter().sum::<f64>() / e.len() as f64).abs() < 0.01, "el promedio es la señal");
        let total = e.iter().map(|x| x * x).sum::<f64>() / e.len() as f64;
        assert!(total > 0.5, "moldeado hay más ruido en total: {total}");
        let blanco = blanquear(e.into_iter(), 48_000);
        assert!(blanco.iter().all(|x| x.abs() <= 1.5 + 1e-6));
        let var = blanco.iter().map(|x| x * x).sum::<f64>() / blanco.len() as f64;
        assert!((var - 0.25).abs() < 0.01, "varianza {var}");
    }

    /// Ni un NaN ni una señal fuera de escala lo dejan mal para después
    #[test]
    fn lo_malo_no_se_queda() {
        let mut r = Ruido::nuevo(44_100);
        assert_eq!(r.moldear(f64::NAN, 0), 0.0);
        assert_eq!(r.moldear(f64::INFINITY, 1), 0.0);
        for _ in 0..100_000 { r.moldear(90_000.0, 0); }
        assert!((0..1_000).all(|_| r.moldear(0.0, 0).abs() < 12.0));
        r.olvidar();
        assert_eq!(r.errores, [[0.0; ORDEN]; 2]);
    }
}
