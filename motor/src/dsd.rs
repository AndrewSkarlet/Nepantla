//! DSD (DSF / DFF, y WavPack DSD desde 0.29.0) → PCM en Core (bloque 5a, paso 3).
//!
//! El flujo de 1 bit se convierte a PCM con un FIR de diezmado de fase lineal:
//! - Salida a 352.8 kHz (DSD64/128/256/512 de la familia de 44.1 kHz) o 384 kHz (familia
//!   de 48 kHz). Después, la cadena de siempre la lleva con SoXR a la frecuencia del
//!   mezclador.
//! - Filtro: ventana de Kaiser (≈110 dB), paso plano hasta 30 kHz y rechazo desde 100 kHz:
//!   quita el ruido ultrasónico que el modulador sigma-delta empuja arriba y evita que el
//!   que queda se pliegue al diezmar. Ganancia 1: 0 dB SACD (modulación del 50 %) = −6 dBFS.
//! - Rápido: el filtro se aplica por bytes con tablas de 256 entradas (8 coeficientes por
//!   consulta), sin multiplicar bit a bit.
//! - Precisión: todo en f64 por defecto. Con el ajuste «DSD en f32» (0.20.0), las etapas B y C
//!   (coeficientes, colas y productos) van en f32 y se pasa a f64 al entregar; la etapa A (las
//!   tablas por byte) sigue en f64. La diferencia contra f64 queda bajo −130 dBFS (tono de 1 kHz
//!   a −6 y a −60 dBFS, DSD64 a DSD256) y el silencio sigue siendo 0.0 exacto.
//! - El DST (DSD comprimido) lo descomprimen `sacd` y `dff_dst` antes de llegar aquí. DoP queda para después.

use std::io::{Seek, SeekFrom};
use std::sync::mpsc::{sync_channel, Receiver, SyncSender};
use std::sync::Arc;

use symphonia::core::io::MediaSource;

use crate::contratos::ErrorMotor;
use crate::propios::{Descripcion, FuentePropia, Tipo};

/// Ajustes de la conversión (0.20.0), los dos apagados por defecto: así la salida es la de
/// siempre, bit a bit.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct OpcionesDsd {
    /// DSD ligero: la etapa C diezma ×2 y la salida queda a 176.4 kHz (familia de 44.1) o
    /// 192 kHz (familia de 48). El filtro es el mismo: rechazo desde 100 kHz, así que lo que se
    /// pliega sobre 0–30 kHz (146.4–176.4 kHz, o 162–192) ya viene atenuado ≥ 110 dB.
    pub ligero: bool,
    /// DSD en f32: las etapas B y C en f32 (la A sigue en f64); se pasa a f64 al entregar
    pub en_f32: bool,
}

/// Muestra de las etapas B y C: f64 (siempre) o f32 (DSD en f32). Con f64 el código es el
/// mismo de antes: la conversión es la identidad y `punto` es el de f64.
trait Muestra: Copy + Default + Send + Sync + std::ops::Add<Output = Self> + std::ops::Mul<Output = Self> + 'static {
    fn de_f64(x: f64) -> Self;
    fn a_f64(self) -> f64;
    fn punto(h: &[Self], x: &[Self]) -> Self;
}

impl Muestra for f64 {
    #[inline]
    fn de_f64(x: f64) -> Self { x }
    #[inline]
    fn a_f64(self) -> f64 { self }
    #[inline]
    fn punto(h: &[f64], x: &[f64]) -> f64 { punto(h, x) }
}

impl Muestra for f32 {
    #[inline]
    fn de_f64(x: f64) -> Self { x as f32 }
    #[inline]
    fn a_f64(self) -> f64 { self as f64 }
    #[inline]
    fn punto(h: &[f32], x: &[f32]) -> f32 { punto_f32(h, x) }
}

/// Byte de silencio DSD (01101001: media cero)
pub const SILENCIO_DSD: u8 = 0x69;
/// Bytes por canal que se convierten por vuelta (DSD128: ~93 ms): así el hilo aparte compensa
const BYTES_POR_VUELTA: usize = 64 * 1024;
/// ...pero cada canal pasa por las tres etapas de a 4 KB: lo intermedio cabe en la caché
const SUB_BLOQUE: usize = 4096;
const PASO_HZ: f64 = 30_000.0;
const RECHAZO_HZ: f64 = 100_000.0;
const ATENUACION_DB: f64 = 110.0;

/// FIR pasa-bajos de fase lineal (ventana de Kaiser, ATENUACION_DB): plano hasta `paso` Hz,
/// atenuado desde `rechazo` Hz, a `fs`. Suma 1 (ganancia 1). Largo múltiplo de 8 (para las
/// tablas por byte) o impar (retardo entero).
pub fn disenar(fs: f64, paso: f64, rechazo: f64, multiplo_8: bool) -> Vec<f64> {
    let delta = 2.0 * std::f64::consts::PI * (rechazo - paso) / fs;
    // La fórmula de Kaiser estima el largo justo; 10 % más para asegurar la atenuación
    let n_min = ((ATENUACION_DB - 8.0) / (2.285 * delta) * 1.1).ceil() as usize;
    let n = if multiplo_8 { n_min.div_ceil(8).max(1) * 8 } else { n_min | 1 };
    let beta = 0.1102 * (ATENUACION_DB - 8.7);
    let corte = (paso + rechazo) / 2.0 / fs; // ciclos por muestra
    let centro = (n as f64 - 1.0) / 2.0;
    let i0_beta = bessel_i0(beta);
    let mut h: Vec<f64> = (0..n).map(|k| {
        let x = k as f64 - centro;
        let sinc = if x.abs() < 1e-12 { 2.0 * corte } else { (2.0 * std::f64::consts::PI * corte * x).sin() / (std::f64::consts::PI * x) };
        let r = if centro > 0.0 { x / centro } else { 0.0 };
        let ventana = bessel_i0(beta * (1.0 - r * r).max(0.0).sqrt()) / i0_beta;
        sinc * ventana
    }).collect();
    let suma: f64 = h.iter().sum();
    for c in &mut h {
        *c /= suma;
    }
    h
}

/// Las etapas de la conversión (bloque 6: antes era un solo FIR de 576 coeficientes en
/// DSD128, con tablas de 147 KB que no cabían en la caché del teléfono):
/// - A: 1 bit → frecuencia intermedia, por tablas de bytes (pocas: caben en L1). Solo
///   protege 0–100 kHz del plegado.
/// - B (DSD128 y más): media banda ×2 hacia la salida (la mitad de sus coeficientes son 0).
/// - C: a la frecuencia de salida, el filtro fino: plano hasta 30 kHz, rechazo desde 100 kHz.
pub struct PlanDsd {
    /// Frecuencia de salida (la mitad de la de C en el modo ligero)
    pub salida: u32,
    /// Bits DSD por frame de salida
    pub razon: u32,
    /// DSD ligero: la etapa C diezma ×2 (sus filtros son los mismos que en el modo normal)
    pub ligero: bool,
    pub razon_a: u32,
    pub a: Vec<f64>,
    pub b: Option<Vec<f64>>,
    pub c: Vec<f64>,
}

pub fn plan(frecuencia_dsd: u32) -> Option<PlanDsd> {
    plan_con(frecuencia_dsd, OpcionesDsd::default())
}

/// El plan con los ajustes: los filtros son siempre los del modo normal (C trabaja a 352.8 o
/// 384 kHz); en el modo ligero solo cambia que C entrega una salida de cada dos
pub fn plan_con(frecuencia_dsd: u32, opciones: OpcionesDsd) -> Option<PlanDsd> {
    let (salida, razon) = salida_de(frecuencia_dsd)?;
    let fs = frecuencia_dsd as f64;
    let f = salida as f64;
    let intermedia = if razon >= 16 { 2.0 * f } else { f };
    let a = disenar(fs, RECHAZO_HZ, intermedia - RECHAZO_HZ, true);
    let b = (intermedia > f).then(|| disenar(intermedia, RECHAZO_HZ, f - RECHAZO_HZ, false));
    let c = disenar(f, PASO_HZ, RECHAZO_HZ, false);
    let (salida, razon) = if opciones.ligero { (salida / 2, razon * 2) } else { (salida, razon) };
    Some(PlanDsd { salida, razon, ligero: opciones.ligero, razon_a: (fs / intermedia) as u32, a, b, c })
}

impl PlanDsd {
    /// Retardo exacto de la cadena (fase lineal), en frames de salida, contando cuándo sale cada
    /// etapa (no solo el centro de cada filtro):
    /// - A: su primera salida es en el byte paso_a − 1, con la ventana terminando en el bit
    ///   8·paso_a − 1: ((NA−1)/2 − (8·paso_a − 1)) bits, entre `razon` bits por frame;
    /// - B (media banda ×2, solo DSD128 y más): sale con la segunda entrada (índice par):
    ///   ((NB−1)/2 − 1) muestras intermedias, la mitad en frames de salida;
    /// - C: (NC−1)/2.
    ///
    /// Medido contra la cadena real (un tono de 1 kHz): el residual es exactamente lo que
    /// quita el redondeo (DSD64 −0.44, DSD128/256/512 ≈ −0.23 frames).
    ///
    /// En el modo ligero, la mitad (los frames de salida duran el doble).
    pub fn retardo_exacto(&self) -> f64 {
        if self.ligero { self.retardo_exacto_c() / 2.0 } else { self.retardo_exacto_c() }
    }

    /// Frames de salida que se descartan al principio: el retardo exacto, redondeado
    pub fn retardo(&self) -> u64 {
        self.retardo_exacto().round() as u64
    }

    /// Frecuencia a la que trabaja la etapa C (en el modo ligero, el doble de la salida)
    pub fn frecuencia_c(&self) -> u32 {
        if self.ligero { self.salida * 2 } else { self.salida }
    }

    /// Retardo exacto en frames de la etapa C (los de salida del modo normal)
    fn retardo_exacto_c(&self) -> f64 {
        let razon_c = if self.ligero { self.razon / 2 } else { self.razon };
        let paso_a = (self.razon_a / 8) as f64;
        let a = ((self.a.len() - 1) as f64 / 2.0 - (8.0 * paso_a - 1.0)) / razon_c as f64;
        let b = self.b.as_ref().map(|b| ((b.len() - 1) as f64 / 2.0 - 1.0) / 2.0).unwrap_or(0.0);
        let c = (self.c.len() - 1) as f64 / 2.0;
        a + b + c
    }

    /// Frames de la etapa C que se descartan (el del modo normal). En el modo ligero se
    /// conservan las salidas de C con su misma paridad: el frame ligero k es el normal 2k.
    pub fn retardo_c(&self) -> u64 {
        self.retardo_exacto_c().round() as u64
    }

    /// Respuesta en dB de toda la cadena a `hz` (sin contar el plegado)
    pub fn respuesta_db(&self, frecuencia_dsd: u32, hz: f64) -> f64 {
        let g = |h: &[f64], fs: f64| {
            let w = 2.0 * std::f64::consts::PI * hz / fs;
            let (re, im) = h.iter().enumerate().fold((0.0, 0.0), |(x, y), (k, c)| (x + c * (w * k as f64).cos(), y - c * (w * k as f64).sin()));
            (re * re + im * im).sqrt()
        };
        let fs = frecuencia_dsd as f64;
        let mut m = g(&self.a, fs);
        if let Some(b) = &self.b {
            m *= g(b, fs / self.razon_a as f64);
        }
        let fc = self.frecuencia_c() as f64;
        if hz < fc / 2.0 {
            m *= g(&self.c, fc);
        }
        20.0 * m.max(1e-300).log10()
    }
}

/// Producto de un FIR con la ventana `x` (mismo largo). En ARM (el teléfono), NEON con
/// multiplicación y suma fusionadas (FMLA, 2 × f64 por instrucción, 4 acumuladores):
/// el compilador ya vectorizaba, pero con FMUL + FADD por separado (bloque 7, punto 4)
#[cfg(target_arch = "aarch64")]
#[inline]
fn punto(h: &[f64], x: &[f64]) -> f64 {
    use std::arch::aarch64::*;
    let n = h.len();
    let x = &x[..n];
    // SAFETY: NEON es parte de aarch64; toda lectura cae dentro de h y x (i + 2 ≤ n)
    unsafe {
        let (ph, px) = (h.as_ptr(), x.as_ptr());
        let mut a0 = vdupq_n_f64(0.0);
        let (mut a1, mut a2, mut a3) = (a0, a0, a0);
        let mut i = 0;
        while i + 8 <= n {
            a0 = vfmaq_f64(a0, vld1q_f64(ph.add(i)), vld1q_f64(px.add(i)));
            a1 = vfmaq_f64(a1, vld1q_f64(ph.add(i + 2)), vld1q_f64(px.add(i + 2)));
            a2 = vfmaq_f64(a2, vld1q_f64(ph.add(i + 4)), vld1q_f64(px.add(i + 4)));
            a3 = vfmaq_f64(a3, vld1q_f64(ph.add(i + 6)), vld1q_f64(px.add(i + 6)));
            i += 8;
        }
        while i + 2 <= n {
            a0 = vfmaq_f64(a0, vld1q_f64(ph.add(i)), vld1q_f64(px.add(i)));
            i += 2;
        }
        let mut r = vaddvq_f64(vaddq_f64(vaddq_f64(a0, a1), vaddq_f64(a2, a3)));
        if i < n {
            r = h[i].mul_add(x[i], r);
        }
        r
    }
}

/// Producto de un FIR con la ventana `x` (mismo largo) con ocho acumuladores: el
/// compilador lo vectoriza (en la PC era el doble de rápido que plegando la simetría)
#[cfg(not(target_arch = "aarch64"))]
#[inline]
fn punto(h: &[f64], x: &[f64]) -> f64 {
    let mut acc = [0.0f64; 8];
    let (hc, xc) = (h.chunks_exact(8), x.chunks_exact(8));
    let (hr, xr) = (hc.remainder(), xc.remainder());
    for (a, b) in hc.zip(xc) {
        for l in 0..8 {
            acc[l] += a[l] * b[l];
        }
    }
    let mut r = 0.0;
    for (a, b) in hr.iter().zip(xr) {
        r += a * b;
    }
    ((acc[0] + acc[1]) + (acc[2] + acc[3])) + ((acc[4] + acc[5]) + (acc[6] + acc[7])) + r
}

/// `punto` en f32 (DSD en f32). En ARM, NEON con FMLA de 4 × f32: bloques de 8 (dos registros,
/// dos acumuladores), luego de 4 y lo que sobre (en C, 41 coeficientes: 5 bloques y 1 suelto)
#[cfg(target_arch = "aarch64")]
#[inline]
fn punto_f32(h: &[f32], x: &[f32]) -> f32 {
    use std::arch::aarch64::*;
    let n = h.len();
    let x = &x[..n];
    // SAFETY: NEON es parte de aarch64; toda lectura cae dentro de h y x (i + 4 ≤ n)
    unsafe {
        let (ph, px) = (h.as_ptr(), x.as_ptr());
        let mut a0 = vdupq_n_f32(0.0);
        let mut a1 = a0;
        let mut i = 0;
        while i + 8 <= n {
            a0 = vfmaq_f32(a0, vld1q_f32(ph.add(i)), vld1q_f32(px.add(i)));
            a1 = vfmaq_f32(a1, vld1q_f32(ph.add(i + 4)), vld1q_f32(px.add(i + 4)));
            i += 8;
        }
        if i + 4 <= n {
            a0 = vfmaq_f32(a0, vld1q_f32(ph.add(i)), vld1q_f32(px.add(i)));
            i += 4;
        }
        let mut r = vaddvq_f32(vaddq_f32(a0, a1));
        while i < n {
            r = h[i].mul_add(x[i], r);
            i += 1;
        }
        r
    }
}

/// `punto` en f32 fuera de ARM: ocho acumuladores (el compilador lo vectoriza)
#[cfg(not(target_arch = "aarch64"))]
#[inline]
fn punto_f32(h: &[f32], x: &[f32]) -> f32 {
    let mut acc = [0.0f32; 8];
    let (hc, xc) = (h.chunks_exact(8), x[..h.len()].chunks_exact(8));
    let (hr, xr) = (hc.remainder(), xc.remainder());
    for (a, b) in hc.zip(xc) {
        for l in 0..8 {
            acc[l] += a[l] * b[l];
        }
    }
    let mut r = 0.0;
    for (a, b) in hr.iter().zip(xr) {
        r += a * b;
    }
    ((acc[0] + acc[1]) + (acc[2] + acc[3])) + ((acc[4] + acc[5]) + (acc[6] + acc[7])) + r
}

/// Etapa A: una salida cada `paso` bytes con las tablas por byte. `trabajo` = cola (largo
/// de las tablas − 1) + bloque de `n` bytes. `cuenta`: bytes desde la última salida.
fn etapa_a(tablas: &[[f64; 256]], trabajo: &[u8], n: usize, paso: usize, cuenta: &mut usize, salida: &mut Vec<f64>) {
    let ba = tablas.len();
    salida.clear();
    let mut k = *cuenta;
    for j in 0..n {
        k += 1;
        if k < paso {
            continue;
        }
        k = 0;
        let ventana = &trabajo[j..j + ba];
        let mut acc = [0.0f64; 4];
        let (tc, vc) = (tablas.chunks_exact(4), ventana.chunks_exact(4));
        let (tr, vr) = (tc.remainder(), vc.remainder());
        for (t, v) in tc.zip(vc) {
            for l in 0..4 {
                acc[l] += t[l][v[l] as usize];
            }
        }
        let mut r = 0.0;
        for (t, &v) in tr.iter().zip(vr) {
            r += t[v as usize];
        }
        salida.push((acc[0] + acc[1]) + (acc[2] + acc[3]) + r);
    }
    *cuenta = k;
}

/// Etapas B y C: FIR sobre `trabajo` = cola (largo − 1) + entrada. Con `diezmar`, una
/// salida de cada dos según la paridad de `indice` (muestras desde el inicio del archivo).
fn etapa_fir<T: Muestra>(h: &[T], trabajo: &[T], entradas: usize, diezmar: bool, indice: &mut u64, salida: &mut Vec<T>) {
    let n = h.len();
    salida.clear();
    if !diezmar {
        for q in 0..entradas {
            salida.push(T::punto(h, &trabajo[q..q + n]));
        }
        return;
    }
    let mut i = *indice;
    for q in 0..entradas {
        i += 1;
        if i % 2 == 1 {
            continue;
        }
        salida.push(T::punto(h, &trabajo[q..q + n]));
    }
    *indice = i;
}

/// Etapa C del modo ligero: diezmado ×2. Solo calcula las salidas j (contadas desde el inicio
/// del archivo: `indice` es la j de la primera entrada) con j ≡ `fase` (mod 2); el bucle avanza de
/// 2 en 2, sin comprobar la paridad en cada vuelta.
fn etapa_fir_x2<T: Muestra>(h: &[T], trabajo: &[T], entradas: usize, fase: u64, indice: &mut u64, salida: &mut Vec<T>) {
    let n = h.len();
    salida.clear();
    let mut q = ((*indice + fase) & 1) as usize;
    while q < entradas {
        salida.push(T::punto(h, &trabajo[q..q + n]));
        q += 2;
    }
    *indice += entradas as u64;
}

/// Media banda ×2 (polifásica): de los coeficientes solo cuentan el central y los de
/// posición impar respecto de él (los otros son cero). Para cada salida, esos impares caen
/// en muestras de una misma paridad: se separan las dos fases y el producto queda continuo.
/// `impares` = h[1], h[3], …; `centro` = h[(n−1)/2], con (n−1)/2 par.
#[allow(clippy::too_many_arguments)]
fn etapa_media_banda<T: Muestra>(impares: &[T], centro: T, n: usize, trabajo: &[T], entradas: usize, indice: &mut u64,
    fases: &mut [Vec<T>; 2], salida: &mut Vec<T>) {
    salida.clear();
    for f in fases.iter_mut() {
        f.clear();
    }
    for (k, &x) in trabajo.iter().enumerate() {
        fases[k % 2].push(x);
    }
    let medio = (n - 1) / 2;
    let mut i = *indice;
    for q in 0..entradas {
        i += 1;
        if i % 2 == 1 {
            continue;
        }
        // x[q + 1 + 2j] para los impares; x[q + medio] para el central
        let inicio = q + 1;
        let fase = &fases[inicio % 2];
        let desde = inicio / 2;
        let y = T::punto(impares, &fase[desde..desde + impares.len()]) + centro * trabajo[q + medio];
        salida.push(y);
    }
    *indice = i;
}

fn bessel_i0(x: f64) -> f64 {
    let (mut suma, mut termino, mut k) = (1.0, 1.0, 1.0);
    loop {
        termino *= (x / (2.0 * k)) * (x / (2.0 * k));
        suma += termino;
        if termino < suma * 1e-17 {
            return suma;
        }
        k += 1.0;
    }
}

/// Tablas por byte: tabla[j][b] = Σ_t h[8j+t]·(±1 según el bit del instante t), menos lo que
/// esa misma tabla da para el byte de silencio.
///
/// Por qué se resta: el silencio (0x69 con MSB primero; 0x96 con LSB primero, la misma
/// secuencia en el tiempo) es antisimétrico dentro del byte y h es simétrico con largo múltiplo
/// de 8, así que Σ_j tabla[j][silencio] = 0 exactamente en aritmética exacta. En f64 los
/// términos que se cancelan se suman en distinto orden y quedaba un residuo de ~1e-17. Restarlo
/// tabla por tabla no cambia el filtro (mismos coeficientes, misma respuesta; solo el redondeo,
/// del orden de 1e-17) y hace que el silencio dé 0.0 exacto en toda la cadena.
fn tablas(h: &[f64], lsb_primero: bool) -> Vec<[f64; 256]> {
    let silencio = if lsb_primero { SILENCIO_DSD.reverse_bits() } else { SILENCIO_DSD } as usize;
    h.chunks_exact(8).map(|c| {
        let mut t = [0.0; 256];
        for (b, v) in t.iter_mut().enumerate() {
            *v = (0..8).map(|i| {
                let bit = if lsb_primero { (b >> i) & 1 } else { (b >> (7 - i)) & 1 };
                if bit == 1 { c[i] } else { -c[i] }
            }).sum();
        }
        let s = t[silencio];
        for v in t.iter_mut() {
            *v -= s;
        }
        t
    }).collect()
}

/// Hilos por pista que pide el perfil del teléfono (`hilos_dsd` de perfiles_audio.json); 0 = sin valor
static HILOS_DEL_PERFIL: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);

/// Vale para las pistas que se abran desde ahora. 0 = sin valor en el perfil
pub fn fijar_hilos_del_perfil(hilos: usize) {
    HILOS_DEL_PERFIL.store(hilos, std::sync::atomic::Ordering::Relaxed);
}

/// Cuántos hilos usa una pista: los del perfil, sin pasar de uno por canal. Sin perfil, dos si hay
/// más de un canal y al menos 2 núcleos
fn hilos_para(canales: usize, nucleos: usize, perfil: usize) -> usize {
    match perfil {
        0 if canales > 1 && nucleos >= 2 => 2,
        0 => 1,
        n => n.min(canales).max(1),
    }
}

/// Los extremos de una pista DSD (0.20.0), para que un gapless entre dos sea continuo. Los filtros
/// necesitan lo que hay a los dos lados: si cada pista los llena con silencio, en la frontera
/// quedan ~80 µs a medio nivel, un clic donde la música no está en silencio (discos en vivo).
/// Son bytes del flujo, así que sirven aunque cambien el contenedor o los ajustes.
pub struct Empalme {
    frecuencia: u32,
    /// Primeros y últimos bytes de cada canal (MSB primero): lo que llena los filtros
    principio: Vec<Vec<u8>>,
    final_: Vec<Vec<u8>>,
    /// Principio de la pista que sigue; lo lee el conversor al vaciar los filtros al final
    relevo: Relevo,
}

type Relevo = std::sync::Arc<std::sync::Mutex<Option<Vec<Vec<u8>>>>>;

impl Empalme {
    /// Misma tasa DSD y mismos canales: el flujo de `otra` puede seguir al de esta
    fn sirve(&self, otra: &Empalme) -> bool {
        self.frecuencia == otra.frecuencia && self.principio.len() == otra.principio.len()
    }
    /// La pista que sigue ya está lista: esta terminará con su principio
    pub fn sigue(&self, siguiente: &Empalme) {
        let principio = self.sirve(siguiente).then(|| siguiente.principio.clone());
        *self.relevo.lock().unwrap_or_else(|p| p.into_inner()) = principio;
    }
    /// Se canceló o cambió la siguiente: esta termina en silencio
    pub fn sin_siguiente(&self) {
        *self.relevo.lock().unwrap_or_else(|p| p.into_inner()) = None;
    }
}

/// Dónde están los bytes de cada canal en el archivo
#[derive(Clone, Copy, Debug)]
enum Disposicion {
    /// DSF: bloques de `bloque` bytes por canal, uno tras otro (LSB primero)
    Bloques { bloque: u64 },
    /// DFF: un byte de cada canal, entrelazado (MSB primero)
    Entrelazada,
}

/// El conversor; `T` es la muestra de las etapas B y C (f64, o f32 con «DSD en f32»)
#[allow(private_bounds)]
pub struct Dsd<T: Muestra = f64> {
    fuente: Box<dyn MediaSource>,
    datos: u64,
    disposicion: Disposicion,
    canales: usize,
    /// Bytes válidos por canal
    bytes_canal: u64,
    /// Bytes de entrada por frame de salida (razón / 8)
    paso: usize,
    /// Bytes de entrada por salida de la etapa A
    paso_a: usize,
    /// Los filtros de las tres etapas (de solo lectura: los comparten los hilos)
    filtros: Arc<Filtros<T>>,
    /// Estado de cada canal (colas y memoria de trabajo), repartidos en grupos: uno por hilo
    grupos: Vec<Grupo<T>>,
    /// Hilos para los canales (bloque 7, punto 4): 1 = todo en el hilo del decodificador
    pub hilos: usize,
    /// Los hilos fijos, uno por grupo menos el último, y el hilo que los abrió
    obreros: Vec<Obrero<T>>,
    dueno: Option<std::thread::ThreadId>,
    /// Salidas de la etapa A desde el inicio del archivo (fase del diezmado ×2 de B)
    indice_a: u64,
    /// Siguiente byte por canal que se leerá
    siguiente_byte: u64,
    /// Una lectura falló a medias: el archivo ya no está en `siguiente_byte`
    fuera_de_lugar: bool,
    /// Frames de salida que se tiran (retardo del filtro, o hasta el destino de una búsqueda)
    descartar: u64,
    frames_total: u64,
    frames_entregados: u64,
    retardo: u64,
    lectura: Vec<u8>,
    por_canal: Vec<Vec<u8>>,
    /// Bytes empujados desde la última salida de la etapa A
    cuenta: usize,
    /// Silencio con el orden de bits del formato (la misma secuencia en el tiempo)
    silencio: u8,
    /// Los datos se acabaron antes de lo declarado (archivo cortado): frames_total ya se ajustó
    truncada: bool,
    frecuencia_dsd: u32,
    /// Ver Empalme::relevo
    relevo: Relevo,
    /// DSD ligero: frames_total, descartar y la posición de buscar van en frames ligeros (uno de
    /// cada dos de C); `retardo` y `paso` siguen en frames de C
    ligero: bool,
    /// Para la descripción
    pub largo_a: usize,
    pub largo_b: Option<usize>,
    pub largo_c: usize,
    pub razon_a: u32,
}

#[allow(private_bounds)]
impl<T: Muestra> Dsd<T> {
    #[allow(clippy::too_many_arguments)]
    fn nuevo(fuente: Box<dyn MediaSource>, datos: u64, disposicion: Disposicion, canales: usize, frecuencia_dsd: u32, bits_canal: u64,
        opciones: OpcionesDsd) -> Result<(Self, u32, u32), ErrorMotor> {
        let p = plan_con(frecuencia_dsd, opciones)
            .ok_or_else(|| ErrorMotor::fatal("CODEC_NO_SOPORTADO", format!("Frecuencia DSD no soportada: {frecuencia_dsd} Hz")))?;
        if canales == 0 || canales > 8 {
            return Err(ErrorMotor::fatal("ARCHIVO_CORRUPTO", format!("DSD con {canales} canales")));
        }
        let lsb = matches!(disposicion, Disposicion::Bloques { .. });
        let tablas = tablas(&p.a, lsb);
        let ba = tablas.len();
        // En frames de C (los del modo normal)
        let retardo = p.retardo_c();
        let bytes_canal = bits_canal / 8;
        // 0x69 con MSB primero (DFF) es 0x96 con LSB primero (DSF)
        let silencio = if lsb { SILENCIO_DSD.reverse_bits() } else { SILENCIO_DSD };
        let b = p.b.as_ref().map(|h| {
            let medio = (h.len() - 1) / 2;
            debug_assert!(medio % 2 == 0, "media banda con el centro en posición par");
            ((1..h.len()).step_by(2).map(|k| T::de_f64(h[k])).collect::<Vec<_>>(), T::de_f64(h[medio]), h.len())
        });
        let c: Vec<T> = p.c.iter().map(|&x| T::de_f64(x)).collect();
        let nb = p.b.as_ref().map(|h| h.len()).unwrap_or(1);
        let nc = p.c.len();
        let canal = Canal {
            cola_a: vec![silencio; ba - 1], cola_b: vec![T::default(); nb - 1], cola_c: vec![T::default(); nc - 1],
            fase_c: p.ligero.then_some(retardo % 2),
            ..Default::default()
        };
        let nucleos = std::thread::available_parallelism().map_or(1, |n| n.get());
        let hilos = hilos_para(canales, nucleos, HILOS_DEL_PERFIL.load(std::sync::atomic::Ordering::Relaxed));
        // Frames de C: bits entre los bits por frame del modo normal
        let razon_c = if p.ligero { p.razon / 2 } else { p.razon };
        let frames_c = bits_canal / razon_c as u64;
        if frames_c == 0 {
            return Err(ErrorMotor::fatal("ARCHIVO_CORRUPTO", "DSD sin audio (cero muestras)"));
        }
        // Lo que se entrega: en el modo ligero, los frames de C de la misma paridad que el retardo
        let (descartar, frames_total) = if p.ligero { (retardo / 2, frames_c.div_ceil(2)) } else { (retardo, frames_c) };
        let mut d = Self {
            fuente, datos, disposicion, canales, bytes_canal, paso: (razon_c / 8) as usize, paso_a: (p.razon_a / 8) as usize,
            filtros: Arc::new(Filtros { tablas, b, c }),
            grupos: vec![Grupo { canales: vec![canal; canales], entrada: vec![Vec::new(); canales] }],
            hilos, obreros: Vec::new(), dueno: None,
            indice_a: 0,
            siguiente_byte: 0, fuera_de_lugar: false, descartar, frames_total, frames_entregados: 0,
            retardo, lectura: Vec::new(), por_canal: vec![Vec::new(); canales], cuenta: 0, silencio, truncada: false,
            frecuencia_dsd, relevo: Default::default(),
            ligero: p.ligero,
            largo_a: p.a.len(), largo_b: p.b.as_ref().map(|b| b.len()), largo_c: p.c.len(), razon_a: p.razon_a,
        };
        d.repartir(hilos);
        d.ir_a_byte(0)?;
        Ok((d, p.salida, p.razon))
    }

    fn ir_a_byte(&mut self, byte: u64) -> Result<(), ErrorMotor> {
        self.siguiente_byte = byte;
        let pos = match self.disposicion {
            Disposicion::Bloques { bloque } => self.datos + (byte / bloque) * bloque * self.canales as u64,
            Disposicion::Entrelazada => self.datos + byte * self.canales as u64,
        };
        self.fuera_de_lugar = true;
        self.fuente.seek(SeekFrom::Start(pos)).map_err(|e| ErrorMotor::fatal("ERROR_LECTURA", format!("No se pudo leer el DSD: {e}")))?;
        self.fuera_de_lugar = false;
        Ok(())
    }

    /// `leer`, con un reintento si falla el almacenamiento. Una lectura que falla puede haber
    /// avanzado el archivo: siempre se vuelve antes al byte que toca (si no, lo que sigue sale
    /// corrido: canales cambiados y ruido hasta el final de la pista).
    fn leer_o_reintentar(&mut self, por_canal: &mut [Vec<u8>], tope: usize) -> Result<usize, String> {
        let mut error = String::new();
        for _ in 0..2 {
            if self.fuera_de_lugar {
                if let Err(e) = self.ir_a_byte(self.siguiente_byte) {
                    error = e.mensaje;
                    continue;
                }
            }
            match self.leer(por_canal, tope) {
                Ok(n) => return Ok(n),
                Err(e) => {
                    self.fuera_de_lugar = true;
                    error = e;
                }
            }
        }
        Err(error)
    }

    /// Frames de C que hay que pasar antes de un punto para que los filtros estén llenos de audio
    /// real (con margen): al buscar y al seguir a otra pista
    fn frames_previos(&self) -> u64 {
        let ventanas = (self.filtros.tablas.len() as u64 * 8).div_ceil(self.paso as u64 * 8)
            + self.largo_b.map(|n| n as u64).unwrap_or(0).div_ceil(2) + self.largo_c as u64;
        ventanas + self.retardo + 2
    }

    /// Bytes entre MSB primero (Empalme) y el orden del formato: en DSF están al revés
    fn cambiar_orden(&self, canales: &[Vec<u8>]) -> Vec<Vec<u8>> {
        let lsb = matches!(self.disposicion, Disposicion::Bloques { .. });
        canales.iter().map(|c| c.iter().map(|b| if lsb { b.reverse_bits() } else { *b }).collect()).collect()
    }

    /// `n` bytes por canal desde `desde` (MSB primero), sin cambiar el estado: se vuelve al
    /// principio. None si no están todos (archivo cortado o muy corto) o no se pudieron leer.
    fn leer_extremo(&mut self, desde: u64, n: usize) -> Option<Vec<Vec<u8>>> {
        let antes = (self.bytes_canal, self.frames_total, self.truncada);
        let mut v = vec![Vec::new(); self.canales];
        let mut bien = self.ir_a_byte(desde).is_ok();
        while bien && v[0].len() < n {
            let faltan = n - v[0].len();
            bien = matches!(self.leer(&mut v, faltan), Ok(k) if k > 0);
        }
        // Un final que falta no se da por visto aquí: el corte se descubre al decodificar
        (self.bytes_canal, self.frames_total, self.truncada) = antes;
        // Si no se puede volver, leer_o_reintentar lo intenta otra vez
        let _ = self.ir_a_byte(0);
        if !bien {
            return None;
        }
        for c in &mut v {
            c.truncate(n);
        }
        Some(self.cambiar_orden(&v))
    }

    /// Lee el siguiente tramo desde `siguiente_byte` y lo AGREGA por canal: un grupo de bloques (DSF)
    /// o hasta `tope` bytes por canal (DFF: una vuelta entera de una vez, no de a 4 KB).
    /// Si el archivo se acaba antes de lo declarado, usa solo lo que llegó completo en todos los
    /// canales y termina ahí (`cortar_en`).
    fn leer(&mut self, por_canal: &mut [Vec<u8>], tope: usize) -> Result<usize, String> {
        let restantes = self.bytes_canal.saturating_sub(self.siguiente_byte);
        if restantes == 0 {
            return Ok(0);
        }
        let n = match self.disposicion {
            Disposicion::Bloques { bloque } => {
                // Un grupo de bloques completo (todos los canales); se usa desde el desplazamiento
                let (bloque, desde) = (bloque as usize, (self.siguiente_byte % bloque) as usize);
                self.lectura.resize(bloque * self.canales, self.silencio);
                let (leidos, error) = leer_todo(&mut *self.fuente, &mut self.lectura);
                if let Some(e) = error {
                    return Err(e.to_string());
                }
                self.lectura[leidos..].fill(self.silencio);
                let pedidos = ((bloque - desde) as u64).min(restantes) as usize;
                // Bytes de cada canal que de verdad llegaron (el último canal se corta primero)
                let llegaron = (0..self.canales)
                    .map(|c| leidos.saturating_sub(c * bloque).min(bloque).saturating_sub(desde))
                    .min().unwrap_or(0);
                let n = pedidos.min(llegaron);
                for (c, v) in por_canal.iter_mut().enumerate() {
                    let base = c * bloque + desde;
                    v.extend_from_slice(&self.lectura[base..base + n]);
                }
                if n < pedidos {
                    self.cortar_tras_leer(n);
                }
                n
            }
            Disposicion::Entrelazada => {
                let pedidos = restantes.min(tope as u64) as usize;
                self.lectura.resize(pedidos * self.canales, self.silencio);
                let (leidos, error) = leer_todo(&mut *self.fuente, &mut self.lectura);
                self.lectura[leidos..].fill(self.silencio);
                // Solo los frames completos (un byte de cada canal)
                let n = pedidos.min(leidos / self.canales);
                // Falló el almacenamiento: lo que llegó antes suena, y la lectura siguiente reintenta
                // desde ahí
                if let Some(e) = &error {
                    if n == 0 {
                        return Err(e.to_string());
                    }
                    self.fuera_de_lugar = true;
                }
                separar_canales(&self.lectura[..n * self.canales], por_canal);
                if n < pedidos && error.is_none() {
                    self.cortar_tras_leer(n);
                }
                n
            }
        };
        self.siguiente_byte += n as u64;
        Ok(n)
    }

    /// Llegaron `n` bytes por canal y no los pedidos: el archivo se acaba ahí. Si no llegó ninguno
    /// (se buscó más allá del corte), donde acaban sus datos, no en la posición buscada.
    fn cortar_tras_leer(&mut self, n: usize) {
        let mut fin = self.siguiente_byte + n as u64;
        if let (0, Some(largo)) = (n, self.fuente.byte_len()) {
            let (hay, canales) = (largo.saturating_sub(self.datos), self.canales as u64);
            let reales = match self.disposicion {
                // Grupos completos y, del último, lo que llegó del último canal
                Disposicion::Bloques { bloque } => {
                    let grupo = bloque * canales;
                    hay / grupo * bloque + (hay % grupo).saturating_sub(grupo - bloque)
                }
                Disposicion::Entrelazada => hay / canales,
            };
            fin = fin.min(reales);
        }
        self.cortar_en(fin);
    }

    /// El archivo se acaba en el byte `byte` de cada canal: lo que queda se entrega hasta ahí
    /// (con la cola de los filtros vaciada con silencio) y la fuente queda marcada como truncada
    fn cortar_en(&mut self, byte: u64) {
        if byte < self.bytes_canal {
            self.bytes_canal = byte;
            let frames_c = byte / self.paso as u64;
            self.frames_total = self.frames_total.min(if self.ligero { frames_c.div_ceil(2) } else { frames_c });
            self.truncada = true;
        }
    }

    /// Reparte los canales en grupos seguidos, uno por hilo. El último va en el hilo que llama; los
    /// demás hilos se abren con la primera vuelta y viven hasta que se cierra la pista.
    fn repartir(&mut self, hilos: usize) {
        self.obreros.clear();
        self.dueno = None;
        self.hilos = hilos.max(1);
        let canales: Vec<Canal<T>> = self.grupos.drain(..).flat_map(|g| g.canales).collect();
        let (total, cuantos) = (canales.len(), self.hilos.min(canales.len()).max(1));
        let mut canales = canales.into_iter();
        self.grupos = (0..cuantos).map(|i| {
            let n = total * (i + 1) / cuantos - total * i / cuantos;
            Grupo { canales: canales.by_ref().take(n).collect(), entrada: vec![Vec::new(); n] }
        }).collect();
    }

    fn estados_mut(&mut self) -> impl Iterator<Item = &mut Canal<T>> {
        self.grupos.iter_mut().flat_map(|g| g.canales.iter_mut())
    }

    /// Los hilos fijos que faltan. Los abre el hilo que decodifica, para que tengan su prioridad: la
    /// pista siguiente se prepara en uno de prioridad baja, y al sonar pasa a otro.
    fn abrir_obreros(&mut self) {
        let quien = std::thread::current().id();
        if self.dueno != Some(quien) {
            self.obreros.clear();
            self.dueno = Some(quien);
            for _ in 1..self.grupos.len() {
                // Si el sistema no da más hilos, esos canales van en este
                let Ok(o) = Obrero::abrir(self.filtros.clone()) else { break };
                self.obreros.push(o);
            }
        }
    }

    /// Procesa `n` bytes por canal de `origen` (vacío = silencio) por las tres etapas y agrega los
    /// frames que salen. Todo por bloques y sobre memoria continua. Con más de un hilo, cada grupo
    /// de canales va en el suyo (cada canal es independiente).
    fn procesar(&mut self, n: usize, origen: &mut [Vec<u8>], salida: &mut Vec<f64>) {
        let vuelta = Vuelta { n, silencio: origen.is_empty().then_some(self.silencio), paso_a: self.paso_a, cuenta: self.cuenta, indice: self.indice_a };
        // Los bytes se prestan a los grupos (cambian de dueño, no se copian)
        for (v, e) in origen.iter_mut().zip(self.grupos.iter_mut().flat_map(|g| g.entrada.iter_mut())) {
            std::mem::swap(v, e);
        }
        if self.grupos.len() > 1 {
            self.abrir_obreros();
        }
        let fuera = self.obreros.len();
        for (o, g) in self.obreros.iter_mut().zip(&mut self.grupos) {
            o.mandar(std::mem::take(g), vuelta);
        }
        let mut r = (self.cuenta, self.indice_a);
        for g in &mut self.grupos[fuera..] {
            r = g.procesar(&self.filtros, &vuelta);
        }
        for (o, g) in self.obreros.iter_mut().zip(&mut self.grupos) {
            *g = o.recoger();
        }
        for (v, e) in origen.iter_mut().zip(self.grupos.iter_mut().flat_map(|g| g.entrada.iter_mut())) {
            std::mem::swap(v, e);
        }
        (self.cuenta, self.indice_a) = (r.0, if self.filtros.b.is_some() { r.1 } else { self.indice_a });
        let salidas = self.grupos.iter().flat_map(|g| &g.canales).next().map_or(0, |e| e.salida.len());
        // Entrelazado, descontando el retardo (o lo anterior al destino de una búsqueda)
        for i in 0..salidas {
            if self.descartar > 0 {
                self.descartar -= 1;
                continue;
            }
            if self.frames_entregados >= self.frames_total {
                break;
            }
            for e in self.grupos.iter().flat_map(|g| &g.canales) {
                salida.push(e.salida[i]);
            }
            self.frames_entregados += 1;
        }
    }
}

/// Los canales que van en un mismo hilo, con sus bytes de la vuelta
struct Grupo<T: Muestra> {
    canales: Vec<Canal<T>>,
    entrada: Vec<Vec<u8>>,
}

impl<T: Muestra> Default for Grupo<T> {
    fn default() -> Self {
        Self { canales: Vec::new(), entrada: Vec::new() }
    }
}

/// Lo que comparten todos los canales en una vuelta
#[derive(Clone, Copy)]
struct Vuelta {
    n: usize,
    /// Some = no hay bytes del archivo: silencio con este byte
    silencio: Option<u8>,
    paso_a: usize,
    cuenta: usize,
    indice: u64,
}

impl<T: Muestra> Grupo<T> {
    fn procesar(&mut self, filtros: &Filtros<T>, v: &Vuelta) -> (usize, u64) {
        let mut r = (v.cuenta, v.indice);
        for (e, entrada) in self.canales.iter_mut().zip(&self.entrada) {
            let entrada = v.silencio.is_none().then(|| &entrada[..v.n]);
            r = e.procesar(filtros, entrada, v.n, v.paso_a, v.silencio.unwrap_or(SILENCIO_DSD), v.cuenta, v.indice);
        }
        r
    }
}

/// Un hilo fijo: recibe un grupo de canales por vuelta y lo devuelve procesado. Antes se abría y
/// cerraba un hilo en cada vuelta (cada ~23 a 186 ms).
struct Obrero<T: Muestra> {
    trabajo: Option<SyncSender<(Grupo<T>, Vuelta)>>,
    hecho: Receiver<Grupo<T>>,
    hilo: Option<std::thread::JoinHandle<()>>,
}

impl<T: Muestra> Obrero<T> {
    fn abrir(filtros: Arc<Filtros<T>>) -> std::io::Result<Self> {
        let (trabajo, pedidos) = sync_channel::<(Grupo<T>, Vuelta)>(1);
        let (listo, hecho) = sync_channel(1);
        let hilo = std::thread::Builder::new().name("nepantla-dsd".into()).spawn(move || {
            // Termina cuando se cierra la pista (se suelta `trabajo`)
            while let Ok((mut grupo, vuelta)) = pedidos.recv() {
                grupo.procesar(&filtros, &vuelta);
                if listo.send(grupo).is_err() {
                    break;
                }
            }
        })?;
        Ok(Self { trabajo: Some(trabajo), hecho, hilo: Some(hilo) })
    }

    fn mandar(&mut self, grupo: Grupo<T>, vuelta: Vuelta) {
        if self.trabajo.as_ref().is_none_or(|t| t.send((grupo, vuelta)).is_err()) {
            self.propagar_panico();
        }
    }

    fn recoger(&mut self) -> Grupo<T> {
        match self.hecho.recv() {
            Ok(g) => g,
            Err(_) => self.propagar_panico(),
        }
    }

    /// El hilo solo se acaba antes de tiempo por un pánico: sigue en el del decodificador, que lo
    /// vuelve error
    fn propagar_panico(&mut self) -> ! {
        match self.hilo.take().map(|h| h.join()) {
            Some(Err(p)) => std::panic::resume_unwind(p),
            _ => panic!("el hilo del DSD terminó antes de tiempo"),
        }
    }
}

impl<T: Muestra> Drop for Obrero<T> {
    fn drop(&mut self) {
        self.trabajo = None;
        if let Some(h) = self.hilo.take() {
            let _ = h.join();
        }
    }
}

/// Filtros de las tres etapas (A siempre en f64; B y C en `T`)
struct Filtros<T: Muestra = f64> {
    tablas: Vec<[f64; 256]>,
    /// Etapa B (media banda: coeficientes impares, central y largo) y C (completa, impar)
    b: Option<(Vec<T>, T, usize)>,
    c: Vec<T>,
}

/// Estado de un canal: lo último de cada etapa (largo de su filtro − 1) para la ventana
/// siguiente, y memoria de trabajo que se reusa (sin asignar por bloque)
/// Alineado a 128 bytes: cada hilo escribe en su canal sin compartir líneas de caché
/// con el otro (sin esto, dos hilos iban más lento que uno)
#[derive(Clone, Default)]
#[repr(align(128))]
struct Canal<T: Muestra = f64> {
    cola_a: Vec<u8>,
    cola_b: Vec<T>,
    cola_c: Vec<T>,
    trabajo_a: Vec<u8>,
    trabajo_b: Vec<T>,
    trabajo_c: Vec<T>,
    salida_a: Vec<f64>,
    salida_b: Vec<T>,
    fases: [Vec<T>; 2],
    salida_c: Vec<T>,
    /// Lo que sale de la etapa C en esta vuelta (en f64)
    salida: Vec<f64>,
    /// DSD ligero: C entrega solo las salidas j ≡ fase (mod 2). None = todas (modo normal)
    fase_c: Option<u64>,
    /// Índice j (desde el inicio del archivo) de la siguiente entrada de C
    indice_c: u64,
}

impl<T: Muestra> Canal<T> {
    /// `n` bytes de este canal (None = silencio) por las tres etapas, en sub-bloques que
    /// caben en la caché. Devuelve la cuenta de la etapa A y el índice de B al terminar
    /// (iguales en todos los canales).
    #[allow(clippy::too_many_arguments)]
    fn procesar(&mut self, f: &Filtros<T>, entrada: Option<&[u8]>, n: usize, paso_a: usize, silencio: u8, cuenta0: usize, indice0: u64) -> (usize, u64) {
        self.salida.clear();
        let (mut cuenta, mut indice) = (cuenta0, indice0);
        let mut hecho = 0;
        while hecho < n {
            let k = (n - hecho).min(SUB_BLOQUE);
            let parte = entrada.map(|o| &o[hecho..hecho + k]);
            self.sub_bloque(f, parte, k, paso_a, silencio, &mut cuenta, &mut indice);
            hecho += k;
        }
        (cuenta, indice)
    }

    #[allow(clippy::too_many_arguments)]
    fn sub_bloque(&mut self, f: &Filtros<T>, entrada: Option<&[u8]>, n: usize, paso_a: usize, silencio: u8, cuenta: &mut usize, indice: &mut u64) {
        let ba = f.tablas.len();
        // Etapa A: cola + bloque; una muestra cada `paso_a` bytes
        self.trabajo_a.clear();
        self.trabajo_a.extend_from_slice(&self.cola_a);
        match entrada {
            Some(o) => self.trabajo_a.extend_from_slice(o),
            None => self.trabajo_a.extend(std::iter::repeat_n(silencio, n)),
        }
        etapa_a(&f.tablas, &self.trabajo_a, n, paso_a, cuenta, &mut self.salida_a);
        let largo = self.trabajo_a.len();
        self.cola_a.clear();
        self.cola_a.extend_from_slice(&self.trabajo_a[largo - (ba - 1)..]);
        // Etapa B (media banda ×2), si hay
        if let Some((impares, centro, nb)) = &f.b {
            let nb = *nb;
            self.trabajo_b.clear();
            self.trabajo_b.extend_from_slice(&self.cola_b);
            self.trabajo_b.extend(self.salida_a.iter().map(|&x| T::de_f64(x)));
            etapa_media_banda(impares, *centro, nb, &self.trabajo_b, self.salida_a.len(), indice, &mut self.fases, &mut self.salida_b);
            let largo = self.trabajo_b.len();
            self.cola_b.clear();
            self.cola_b.extend_from_slice(&self.trabajo_b[largo - (nb - 1)..]);
        }
        // Etapa C: el filtro fino a la frecuencia de salida
        let nc = f.c.len();
        self.trabajo_c.clear();
        self.trabajo_c.extend_from_slice(&self.cola_c);
        let entradas = if f.b.is_some() {
            self.trabajo_c.extend_from_slice(&self.salida_b);
            self.salida_b.len()
        } else {
            self.trabajo_c.extend(self.salida_a.iter().map(|&x| T::de_f64(x)));
            self.salida_a.len()
        };
        match self.fase_c {
            None => {
                let mut sin_uso = 0;
                etapa_fir(&f.c, &self.trabajo_c, entradas, false, &mut sin_uso, &mut self.salida_c);
            }
            Some(fase) => etapa_fir_x2(&f.c, &self.trabajo_c, entradas, fase, &mut self.indice_c, &mut self.salida_c),
        }
        self.salida.extend(self.salida_c.iter().map(|&x| x.a_f64()));
        let largo = self.trabajo_c.len();
        self.cola_c.clear();
        self.cola_c.extend_from_slice(&self.trabajo_c[largo - (nc - 1)..]);
    }
}

/// Un byte de cada canal por turno → AGREGA a cada canal los suyos, en una sola pasada
fn separar_canales(entrelazado: &[u8], por_canal: &mut [Vec<u8>]) {
    let n = entrelazado.len() / por_canal.len();
    if let [a, b] = por_canal {
        let (desde_a, desde_b) = (a.len(), b.len());
        a.resize(desde_a + n, 0);
        b.resize(desde_b + n, 0);
        for ((f, x), y) in entrelazado.chunks_exact(2).zip(&mut a[desde_a..]).zip(&mut b[desde_b..]) {
            (*x, *y) = (f[0], f[1]);
        }
        return;
    }
    for v in por_canal.iter_mut() {
        v.reserve(n);
    }
    for f in entrelazado.chunks_exact(por_canal.len()) {
        for (v, x) in por_canal.iter_mut().zip(f) {
            v.push(*x);
        }
    }
}

/// Llena `b` con lo que haya y devuelve cuántos bytes leyó (menos que `b.len()` si el archivo
/// se acaba o la lectura falla: entonces va también el error). Dsd::leer rellena lo que no
/// se leyó con el silencio del formato (self.silencio).
fn leer_todo(r: &mut dyn MediaSource, b: &mut [u8]) -> (usize, Option<std::io::Error>) {
    let mut n = 0;
    while n < b.len() {
        match r.read(&mut b[n..]) {
            Ok(0) => break,
            Ok(k) => n += k,
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => {}
            Err(e) => return (n, Some(e)),
        }
    }
    (n, None)
}

/// Frecuencia PCM de salida y razón de diezmado
pub fn salida_de(frecuencia_dsd: u32) -> Option<(u32, u32)> {
    for base in [352_800u32, 384_000] {
        if frecuencia_dsd.is_multiple_of(base) {
            let r = frecuencia_dsd / base;
            if [8, 16, 32, 64].contains(&r) {
                return Some((base, r));
            }
        }
    }
    None
}

pub fn nombre_dsd(frecuencia_dsd: u32) -> String {
    let multiplo = frecuencia_dsd as f64 / 44_100.0;
    if frecuencia_dsd.is_multiple_of(44_100) {
        format!("DSD{}", multiplo as u32)
    } else {
        format!("DSD{} (familia de 48 kHz)", (frecuencia_dsd / 48_000))
    }
}

#[allow(private_bounds)]
impl<T: Muestra> FuentePropia for Dsd<T> {
    fn fijar_hilos(&mut self, hilos: usize) {
        self.repartir(hilos);
    }

    // `siguiente` solo falla si no pudo leer; unos datos cortados terminan con `truncada`
    fn error_de_lectura(&self) -> bool {
        true
    }

    fn truncada(&self) -> bool {
        self.truncada
    }

    fn fin_real(&self) -> Option<u64> {
        self.truncada.then_some(self.frames_total)
    }

    fn empalme(&mut self) -> Option<Empalme> {
        let n = self.frames_previos() * self.paso as u64;
        let desde = self.bytes_canal.checked_sub(n)?;
        let principio = self.leer_extremo(0, n as usize)?;
        let final_ = self.leer_extremo(desde, n as usize)?;
        Some(Empalme { frecuencia: self.frecuencia_dsd, principio, final_, relevo: self.relevo.clone() })
    }

    /// Pasa el final de la anterior por los filtros como si fuera lo que hay antes del byte 0. Los
    /// frames que salen son de la anterior: se tiran junto con el retardo.
    fn seguir_a(&mut self, anterior: &Empalme) {
        let previos = self.frames_previos();
        let n = previos as usize * self.paso;
        if anterior.frecuencia != self.frecuencia_dsd || anterior.final_.len() != self.canales || anterior.final_[0].len() != n {
            return;
        }
        // La primera entrada de C es la del frame −previos: solo importa su paridad (modo ligero).
        // La de B es par (2 entradas por frame de C) y la cuenta de A empieza igual
        for e in self.estados_mut() {
            e.indice_c = previos % 2;
        }
        let antes = previos + self.retardo;
        self.descartar = if self.ligero { antes / 2 } else { antes };
        let mut bytes = self.cambiar_orden(&anterior.final_);
        let mut nada = Vec::new();
        self.procesar(n, &mut bytes, &mut nada);
        debug_assert!(nada.is_empty());
    }

    fn siguiente(&mut self, salida: &mut Vec<f64>) -> Result<bool, String> {
        salida.clear();
        if self.frames_entregados >= self.frames_total {
            return Ok(false);
        }
        let mut por_canal = std::mem::take(&mut self.por_canal);
        for v in por_canal.iter_mut() {
            v.clear();
        }
        // Varios bloques por vez (~32 KB por canal): así el hilo por canal compensa
        let mut n = 0;
        while n < BYTES_POR_VUELTA {
            match self.leer_o_reintentar(&mut por_canal, BYTES_POR_VUELTA - n) {
                Ok(0) => break,
                Ok(k) => n += k,
                Err(e) if n == 0 => {
                    self.por_canal = por_canal;
                    return Err(e);
                }
                // Lo que ya se leyó se entrega; la vuelta siguiente vuelve a intentarlo
                Err(_) => break,
            }
        }
        if n > 0 {
            salida.reserve(n / self.paso * self.canales);
            self.procesar(n, &mut por_canal, salida);
            self.por_canal = por_canal;
        } else {
            self.por_canal = por_canal;
            // Fin: el retardo de los filtros se vacía empujando el principio de la pista que sigue
            // (si es DSD y ya está lista) o silencio
            let relevo = if self.truncada { None } else { self.relevo.lock().unwrap_or_else(|p| p.into_inner()).clone() };
            if let Some(r) = relevo {
                let mut r = self.cambiar_orden(&r);
                self.procesar(r[0].len(), &mut r, salida);
            }
            let mut vueltas = 0;
            while self.frames_entregados < self.frames_total && vueltas < 64 {
                self.procesar(self.paso * 1024, &mut [], salida);
                vueltas += 1;
            }
        }
        Ok(true)
    }

    fn buscar(&mut self, frame: u64) -> Result<u64, String> {
        let frame = frame.min(self.frames_total);
        // En frames de C (el frame ligero k es el 2k de C)
        let destino = if self.ligero { frame * 2 } else { frame };
        // Se arranca antes del destino para llenar las tres etapas con audio real
        let desde_frame = destino.saturating_sub(self.frames_previos());
        let byte = desde_frame * self.paso as u64;
        let s = self.silencio;
        for e in self.estados_mut() {
            e.cola_a.fill(s);
            e.cola_b.fill(T::default());
            e.cola_c.fill(T::default());
            // La primera entrada de C tras la lectura desde `byte` es la del frame desde_frame
            e.indice_c = desde_frame;
        }
        self.cuenta = 0;
        // Misma fase del diezmado ×2 que leyendo desde el principio
        self.indice_a = byte / self.paso_a as u64;
        self.ir_a_byte(byte).map_err(|e| e.mensaje)?;
        // Con la lectura desde `byte`, el frame k que sale de C es desde_frame + k − retardo. En
        // el modo ligero, de esos se calculan los de la misma paridad que destino + retardo
        let antes = (destino - desde_frame) + self.retardo;
        self.descartar = if self.ligero { antes / 2 } else { antes };
        self.frames_entregados = frame;
        Ok(frame)
    }
}

/// Error al leer la cabecera. Solo es culpa del archivo si se acaba antes de tiempo o si manda a
/// una posición imposible; lo demás es del almacenamiento (la app reintenta una vez)
pub(crate) fn error_lectura(e: std::io::Error) -> ErrorMotor {
    use std::io::ErrorKind::{InvalidInput, UnexpectedEof};
    match e.kind() {
        UnexpectedEof | InvalidInput => ErrorMotor::fatal("ARCHIVO_CORRUPTO", format!("El DSD está dañado o incompleto: {e}")),
        _ => ErrorMotor::fatal("ERROR_LECTURA", format!("No se pudo leer el DSD: {e}")),
    }
}

fn u32_le(r: &mut dyn MediaSource) -> Result<u32, ErrorMotor> {
    let mut b = [0u8; 4];
    r.read_exact(&mut b).map_err(error_lectura)?;
    Ok(u32::from_le_bytes(b))
}

fn u64_le(r: &mut dyn MediaSource) -> Result<u64, ErrorMotor> {
    let mut b = [0u8; 8];
    r.read_exact(&mut b).map_err(error_lectura)?;
    Ok(u64::from_le_bytes(b))
}

fn etiqueta(r: &mut dyn MediaSource) -> Result<[u8; 4], ErrorMotor> {
    let mut b = [0u8; 4];
    r.read_exact(&mut b).map_err(error_lectura)?;
    Ok(b)
}

/// Lo que se lee de la cabecera de un DSD
pub struct CabeceraDsd {
    pub frecuencia: u32,
    pub canales: usize,
    pub bits_canal: u64,
    pub datos: u64,
    /// DSF: posición del ID3v2 (0 = sin etiquetas)
    pub metadatos: u64,
    /// Posiciones de los canales (DSF las declara por tipo); vacío = por cantidad
    pub posiciones: Vec<u64>,
    /// DFF con DST: dónde están las tramas. Entonces `datos` es 0
    pub dst: Option<crate::dff_dst::Donde>,
}

/// Bloque DSF por canal: el estándar usa 4096 bytes; más de 1 MiB no es un DSF real
pub const MAX_BLOQUE_DSF: u64 = 1 << 20;
/// Un grupo de bloques (todos los canales) se lee de una vez: como máximo 8 MiB
pub const MAX_GRUPO_DSF: u64 = 8 << 20;

/// DSF: «DSD » / «fmt » / «data». Tamaños sumados con comprobación y el bloque validado ANTES
/// de reservar nada para leerlo (Dsd::leer reserva bloque × canales).
pub fn cabecera_dsf(f: &mut dyn MediaSource) -> Result<(CabeceraDsd, u64), ErrorMotor> {
    f.seek(SeekFrom::Start(0)).map_err(error_lectura)?;
    if &etiqueta(f)? != b"DSD " {
        return Err(corrupto("Falta la cabecera DSD de DSF"));
    }
    let tam_dsd = u64_le(f)?;
    let _total = u64_le(f)?;
    let metadatos = u64_le(f)?;
    f.seek(SeekFrom::Start(tam_dsd)).map_err(error_lectura)?;
    if &etiqueta(f)? != b"fmt " {
        return Err(corrupto("Falta el bloque fmt de DSF"));
    }
    let tam_fmt = u64_le(f)?;
    let _version = u32_le(f)?;
    let id_formato = u32_le(f)?;
    let tipo_canales = u32_le(f)?;
    let canales = u32_le(f)? as usize;
    let frecuencia = u32_le(f)?;
    let bits_muestra = u32_le(f)?;
    let muestras = u64_le(f)?;
    let bloque = u32_le(f)? as u64;
    if id_formato != 0 {
        return Err(ErrorMotor::fatal("CODEC_NO_SOPORTADO", "DSF con formato distinto de DSD crudo"));
    }
    if bits_muestra != 1 {
        return Err(ErrorMotor::fatal("CODEC_NO_SOPORTADO", "DSF con bits MSB primero (8 bits por muestra) no soportado"));
    }
    if canales == 0 || canales > 8 {
        return Err(corrupto(format!("DSD con {canales} canales")));
    }
    // Antes de cualquier reserva: Dsd::leer pide bloque × canales bytes de una vez
    if bloque == 0 || bloque > MAX_BLOQUE_DSF || bloque * canales as u64 > MAX_GRUPO_DSF {
        return Err(corrupto(format!("DSF con un bloque de {bloque} bytes por canal ({canales} canales)")));
    }
    let inicio_data = sumar(tam_dsd, tam_fmt)?;
    f.seek(SeekFrom::Start(inicio_data)).map_err(error_lectura)?;
    if &etiqueta(f)? != b"data" {
        return Err(corrupto("Falta el bloque data de DSF"));
    }
    // El tamaño de «data» incluye su cabecera de 12 bytes
    let tam_datos = u64_le(f)?;
    let datos = sumar(inicio_data, 12)?;
    // Las muestras declaradas tienen que caber en el bloque data
    let necesarios = (muestras / 8).checked_mul(canales as u64);
    if necesarios.is_none_or(|n| n > tam_datos.saturating_sub(12)) {
        return Err(corrupto(format!(
            "DSF con {muestras} muestras por canal declaradas, pero su bloque data solo tiene {} bytes", tam_datos.saturating_sub(12))));
    }
    use crate::contratos::{BL, BR, FC, FL, FR, LFE};
    // Tipos de canal de DSF (especificación de Sony)
    let posiciones = match tipo_canales {
        3 => vec![FL, FR, FC],
        4 => vec![FL, FR, BL, BR],
        5 => vec![FL, FR, FC, LFE],
        6 => vec![FL, FR, FC, BL, BR],
        7 => vec![FL, FR, FC, LFE, BL, BR],
        _ => Vec::new(),
    };
    let posiciones = if posiciones.len() == canales { posiciones } else { Vec::new() };
    Ok((CabeceraDsd { frecuencia, canales, bits_canal: muestras, datos, metadatos, posiciones, dst: None }, bloque))
}

fn u32_be(r: &mut dyn MediaSource) -> Result<u32, ErrorMotor> {
    let mut b = [0u8; 4];
    r.read_exact(&mut b).map_err(error_lectura)?;
    Ok(u32::from_be_bytes(b))
}

fn u64_be(r: &mut dyn MediaSource) -> Result<u64, ErrorMotor> {
    let mut b = [0u8; 8];
    r.read_exact(&mut b).map_err(error_lectura)?;
    Ok(u64::from_be_bytes(b))
}

/// Bloques que se recorren como máximo en un DFF (los del nivel superior y los de PROP), como
/// id3_dff en metadatos.rs: un archivo con más no es un DSDIFF real
pub const MAX_BLOQUES_DFF: usize = 256;

pub(crate) fn corrupto(texto: impl Into<String>) -> ErrorMotor {
    ErrorMotor::fatal("ARCHIVO_CORRUPTO", texto)
}

/// `a + b` sin desbordar: si no cabe en u64, el archivo miente sobre sus tamaños
fn sumar(a: u64, b: u64) -> Result<u64, ErrorMotor> {
    a.checked_add(b).ok_or_else(|| corrupto("DSD con un tamaño de bloque imposible (la posición se desborda)"))
}

/// Posición del bloque que sigue a uno de `tam` bytes en `pos` (cabecera de 12 bytes y relleno
/// a par). Error si se desborda o si no avanza.
fn bloque_siguiente(pos: u64, tam: u64) -> Result<u64, ErrorMotor> {
    let sig = sumar(sumar(sumar(pos, 12)?, tam)?, tam & 1)?;
    if sig <= pos {
        return Err(corrupto("DSDIFF con un bloque que no avanza"));
    }
    Ok(sig)
}

/// DSDIFF: FRM8 / PROP (FS, CHNL, CMPR) / DSD (datos). Devuelve también dónde está «ID3 ».
/// Toda posición se suma con comprobación y se recorren como máximo MAX_BLOQUES_DFF bloques:
/// un archivo hostil da ARCHIVO_CORRUPTO, nunca un ciclo sin fin ni un desborde.
pub fn cabecera_dff(f: &mut dyn MediaSource) -> Result<(CabeceraDsd, Option<(u64, u64)>), ErrorMotor> {
    f.seek(SeekFrom::Start(0)).map_err(error_lectura)?;
    if &etiqueta(f)? != b"FRM8" {
        return Err(corrupto("Falta la cabecera FRM8 de DSDIFF"));
    }
    let tam_frm = u64_be(f)?;
    if &etiqueta(f)? != b"DSD " {
        return Err(corrupto("DSDIFF sin tipo DSD"));
    }
    let fin = sumar(12, tam_frm)?;
    let (mut frecuencia, mut canales, mut datos, mut tam_datos, mut id3) = (0u32, 0usize, 0u64, 0u64, None);
    let mut dst: Option<crate::dff_dst::Donde> = None;
    let mut pos = 16u64;
    let mut bloques = 0;
    while sumar(pos, 12)? <= fin {
        bloques += 1;
        if bloques > MAX_BLOQUES_DFF {
            return Err(corrupto(format!("DSDIFF con más de {MAX_BLOQUES_DFF} bloques")));
        }
        f.seek(SeekFrom::Start(pos)).map_err(error_lectura)?;
        let mut cabecera = [0u8; 12];
        match f.read_exact(&mut cabecera) {
            Ok(()) => {}
            // Archivo cortado: FRM8 cuenta bloques que van después del audio (un ID3, comentarios)
            // y ya no están. Con el audio localizado se abre igual: suena hasta donde hay datos
            // y avisa ARCHIVO_INCOMPLETO
            Err(e) if e.kind() == std::io::ErrorKind::UnexpectedEof && (datos != 0 || dst.is_some()) => break,
            Err(e) => return Err(error_lectura(e)),
        }
        let id: [u8; 4] = std::array::from_fn(|i| cabecera[i]);
        let tam = u64::from_be_bytes(std::array::from_fn(|i| cabecera[4 + i]));
        let contenido = sumar(pos, 12)?;
        match &id {
            b"PROP" => {
                // «SND » y sus sub-bloques
                let fin_prop = sumar(contenido, tam)?;
                let mut p = sumar(contenido, 4)?;
                let mut sub = 0;
                while sumar(p, 12)? <= fin_prop {
                    sub += 1;
                    if sub > MAX_BLOQUES_DFF {
                        return Err(corrupto(format!("DSDIFF con más de {MAX_BLOQUES_DFF} bloques en PROP")));
                    }
                    f.seek(SeekFrom::Start(p)).map_err(error_lectura)?;
                    let sid = etiqueta(f)?;
                    let stam = u64_be(f)?;
                    match &sid {
                        // Un sub-bloque más corto que su valor leería el bloque siguiente
                        b"FS  " if stam < 4 => return Err(corrupto("DSDIFF con el bloque FS más corto que su valor")),
                        b"CHNL" if stam < 2 => return Err(corrupto("DSDIFF con el bloque CHNL más corto que su valor")),
                        b"CMPR" if stam < 4 => return Err(corrupto("DSDIFF con el bloque CMPR más corto que su valor")),
                        b"FS  " => frecuencia = u32_be(f)?,
                        b"CHNL" => {
                            let mut b = [0u8; 2];
                            f.read_exact(&mut b).map_err(error_lectura)?;
                            canales = u16::from_be_bytes(b) as usize;
                        }
                        // Si es DST lo dice también el bloque de los datos
                        b"CMPR" if ![*b"DSD ", *b"DST "].contains(&etiqueta(f)?) => {
                            return Err(ErrorMotor::fatal("CODEC_NO_SOPORTADO", "DSDIFF con una compresión que no se conoce"));
                        }
                        _ => {}
                    }
                    p = bloque_siguiente(p, stam)?;
                }
            }
            b"DSD " => {
                // Los datos no pueden pasar del final que declara FRM8
                if sumar(contenido, tam)? > fin {
                    return Err(corrupto("DSDIFF con el bloque de datos más largo que el archivo declarado"));
                }
                datos = contenido;
                tam_datos = tam;
            }
            b"DST " => {
                let fin_dst = sumar(contenido, tam)?;
                if fin_dst > fin {
                    return Err(corrupto("DSDIFF con el bloque de datos más largo que el archivo declarado"));
                }
                // Lo primero es FRTE: cuántas tramas hay, y cuántas van en un segundo
                let (id, tam_frte) = (etiqueta(f)?, u64_be(f)?);
                if &id != b"FRTE" || tam_frte < 6 {
                    return Err(corrupto("DSDIFF con DST que no dice cuántas tramas tiene"));
                }
                let tramas = u32_be(f)?;
                let mut b = [0u8; 2];
                f.read_exact(&mut b).map_err(error_lectura)?;
                let por_segundo = u16::from_be_bytes(b);
                dst = Some(crate::dff_dst::Donde { tramas, por_segundo, inicio: bloque_siguiente(contenido, tam_frte)?, fin: fin_dst, indice: None });
            }
            b"DSTI" => if let Some(d) = &mut dst { d.indice = Some((contenido, tam)) },
            b"ID3 " => id3 = Some((contenido, tam)),
            _ => {}
        }
        pos = bloque_siguiente(pos, tam)?;
    }
    if frecuencia == 0 || canales == 0 || dst.is_none() && (datos == 0 || tam_datos == 0) {
        return Err(corrupto("DSDIFF sin frecuencia, canales o datos"));
    }
    if canales > 8 {
        return Err(corrupto(format!("DSD con {canales} canales")));
    }
    if let Some(d) = dst {
        let bits_canal = d.bytes_por_trama(frecuencia)? as u64 * 8 * d.tramas as u64;
        return Ok((CabeceraDsd { frecuencia, canales, bits_canal, datos: 0, metadatos: 0, posiciones: Vec::new(), dst }, id3));
    }
    let bits_canal = (tam_datos / canales as u64).checked_mul(8)
        .ok_or_else(|| corrupto("DSDIFF con un bloque de datos imposible"))?;
    Ok((CabeceraDsd { frecuencia, canales, bits_canal, datos, metadatos: 0, posiciones: Vec::new(), dst: None }, id3))
}

pub fn abrir(tipo: Tipo, fuente: Box<dyn MediaSource>) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
    abrir_con(tipo, fuente, OpcionesDsd::default())
}

/// Abre con los ajustes de la conversión (DSD ligero)
pub fn abrir_con(tipo: Tipo, mut fuente: Box<dyn MediaSource>, opciones: OpcionesDsd) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
    let t = std::time::Instant::now();
    let (cab, disposicion, contenedor) = match tipo {
        Tipo::Dsf => {
            let (c, bloque) = cabecera_dsf(&mut *fuente)?;
            (c, Disposicion::Bloques { bloque }, "DSF")
        }
        _ => {
            let (c, _) = cabecera_dff(&mut *fuente)?;
            if c.dst.is_some() {
                return crate::dff_dst::abrir(fuente, &c, opciones);
            }
            (c, Disposicion::Entrelazada, "DFF")
        }
    };
    if opciones.en_f32 {
        let d = Dsd::<f32>::nuevo(fuente, cab.datos, disposicion, cab.canales, cab.frecuencia, cab.bits_canal, opciones)?;
        describir(d, &cab, contenedor, opciones, t)
    } else {
        let d = Dsd::<f64>::nuevo(fuente, cab.datos, disposicion, cab.canales, cab.frecuencia, cab.bits_canal, opciones)?;
        describir(d, &cab, contenedor, opciones, t)
    }
}

/// Un flujo DSD que otro lector ya descomprimió (WavPack DSD): un byte de cada canal, entrelazado y con el
/// primer bit en el más alto, como en DFF
pub(crate) fn abrir_flujo(flujo: Box<dyn MediaSource>, cab: &CabeceraDsd, contenedor: &'static str, opciones: OpcionesDsd) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
    let t = std::time::Instant::now();
    if opciones.en_f32 {
        let d = Dsd::<f32>::nuevo(flujo, cab.datos, Disposicion::Entrelazada, cab.canales, cab.frecuencia, cab.bits_canal, opciones)?;
        describir(d, cab, contenedor, opciones, t)
    } else {
        let d = Dsd::<f64>::nuevo(flujo, cab.datos, Disposicion::Entrelazada, cab.canales, cab.frecuencia, cab.bits_canal, opciones)?;
        describir(d, cab, contenedor, opciones, t)
    }
}

/// La descripción y el diagnóstico de la apertura (DSD_ABIERTO)
#[allow(private_bounds)]
fn describir<T: Muestra>((d, salida, razon): (Dsd<T>, u32, u32), cab: &CabeceraDsd, contenedor: &'static str, opciones: OpcionesDsd,
    t: std::time::Instant) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
    let precision = if opciones.en_f32 { "f32 (etapas B y C; A en f64)" } else { "f64" };
    let (modo, precision_corta) = (if d.ligero { "ligero" } else { "normal" }, if opciones.en_f32 { "f32" } else { "f64" });
    let ligero = if d.ligero { " ×2 (DSD ligero)" } else { "" };
    let etapas = match d.largo_b {
        Some(nb) => format!("A ×{} ({} coef. por tablas de bytes) · B ×2 media banda ({nb}) · C 30/100 kHz ({}){ligero}", d.razon_a, d.largo_a, d.largo_c),
        None => format!("A ×{} ({} coef. por tablas de bytes) · C 30/100 kHz ({}){ligero}", d.razon_a, d.largo_a, d.largo_c),
    };
    let frames = d.frames_total;
    let p = plan_con(cab.frecuencia, opciones);
    let retardo_exacto = p.as_ref().map(|p| p.retardo_exacto()).unwrap_or(0.0);
    // Frames que se descartan al principio, en frames de salida
    let retardo_frames = if d.ligero { d.retardo / 2 } else { d.retardo };
    // Para la consola de eventos (DSD_ABIERTO): la sesión agrega el nombre y los ms totales
    let diagnostico = serde_json::json!({
        "tasa": nombre_dsd(cab.frecuencia),
        "frecuencia_dsd": cab.frecuencia,
        "contenedor": contenedor,
        "canales": cab.canales,
        "frames_total": frames,
        "frecuencia_salida": salida,
        "retardo_frames": retardo_frames,
        "retardo_exacto": (retardo_exacto * 10_000.0).round() / 10_000.0,
        // Ajustes de la conversión (0.20.0): «normal» / «ligero» y «f64» / «f32»
        "modo": modo,
        "precision": precision_corta,
        "ms_cabecera_y_filtros": t.elapsed().as_secs_f64() * 1000.0,
    });
    let desc = Descripcion {
        contenedor,
        codec: "DSD",
        decodificador: format!("DSD → PCM de Nepantla Core ({etapas}; Kaiser {ATENUACION_DB:.0} dB{})",
            if d.hilos > 1 { format!("; {} hilos", d.hilos) } else { String::new() }),
        frecuencia: salida,
        canales: cab.canales as u16,
        bits: Some(1),
        formato_muestra: Some(format!("{} · 1 bit a {:.4} MHz", nombre_dsd(cab.frecuencia), cab.frecuencia as f64 / 1e6)),
        conversion: format!("DSD {:.4} MHz → PCM {:.1} kHz en {precision} (diezmado ×{razon}; paso hasta 30 kHz, rechazo desde 100 kHz{})",
            cab.frecuencia as f64 / 1e6, salida as f64 / 1000.0,
            if d.ligero { "; DSD ligero: la etapa C diezma ×2" } else { "" }),
        duracion_frames: Some(frames),
        posiciones: cab.posiciones.clone(),
        diagnostico: Some(diagnostico),
    };
    Ok((Box::new(d), desc))
}

#[cfg(test)]
pub mod pruebas {
    use super::*;

    /// NTF del modulador de pruebas, de dsd-revision/pruebas/ntf.txt: numerador y denominador
    /// en potencias de z⁻¹ (primera y segunda línea). 5.º orden, cinco ceros en DC, |NTF| ≤ 1.5
    pub fn ntf() -> ([f64; 6], [f64; 6]) {
        const TEXTO: &str = include_str!(concat!(env!("CARGO_MANIFEST_DIR"), "/../dsd-revision/pruebas/ntf.txt"));
        let mut lineas = TEXTO.lines().filter(|l| !l.trim().is_empty()).map(|l| {
            let v: Vec<f64> = l.split_whitespace().map(|x| x.parse().expect("ntf.txt: coeficiente inválido")).collect();
            <[f64; 6]>::try_from(v).expect("ntf.txt: se esperaban 6 coeficientes por línea")
        });
        let (num, den) = (lineas.next().expect("ntf.txt: falta el numerador"), lineas.next().expect("ntf.txt: falta el denominador"));
        assert!(num[0] == 1.0 && den[0] == 1.0, "ntf.txt: la NTF debe empezar en 1 (causal)");
        (num, den)
    }

    /// Si la entrada del cuantizador pasa de esto, el lazo se sobrecargó: se reinician los
    /// estados (a 0 dB SACD llega a ≈1.3 y no se reinicia nunca)
    pub const LIMITE_SOBRECARGA: f64 = 2.0;

    /// Lo que pasó dentro del modulador (para comprobar que es estable)
    #[derive(Debug, Default)]
    pub struct EstadoModulador {
        /// Mayor |entrada del cuantizador|
        pub maximo: f64,
        /// Veces que se reiniciaron los estados por sobrecarga
        pub reinicios: usize,
    }

    /// Modulador sigma-delta de 5.º orden con realimentación del error: Y = X + NTF·E, con la NTF
    /// de ntf.txt. La salida del cuantizador es ±1 y E = Y − V; el filtro del lazo es NTF − 1,
    /// que no tiene término en z⁰. Estable hasta 0 dB SACD (amplitud 0.5); más arriba un lazo de
    /// 1 bit de orden alto diverge, y la protección contra sobrecarga reinicia sus estados.
    pub fn modular_con_estado(x: &[f64]) -> (Vec<bool>, EstadoModulador) {
        let (num, den) = ntf();
        let c: [f64; 6] = std::array::from_fn(|k| num[k] - den[k]);
        // e[k] = E[n−1−k], w[k] = W[n−1−k] (W = (NTF − 1)·E)
        let (mut e, mut w) = ([0.0f64; 5], [0.0f64; 5]);
        let mut estado = EstadoModulador::default();
        let bits = x.iter().map(|&xn| {
            let mut wn: f64 = (0..5).map(|k| c[k + 1] * e[k] - den[k + 1] * w[k]).sum();
            let mut v = xn + wn;
            if !(v.abs() <= LIMITE_SOBRECARGA) {
                e = [0.0; 5];
                w = [0.0; 5];
                wn = 0.0;
                v = xn;
                estado.reinicios += 1;
            }
            estado.maximo = estado.maximo.max(v.abs());
            let y = if v >= 0.0 { 1.0 } else { -1.0 };
            e.rotate_right(1);
            e[0] = y - v;
            w.rotate_right(1);
            w[0] = wn;
            y > 0.0
        }).collect();
        (bits, estado)
    }

    /// Modulador de 5.º orden de las pruebas (ver modular_con_estado)
    pub fn modular(x: &[f64]) -> Vec<bool> {
        modular_con_estado(x).0
    }

    /// Bits por canal → bytes con el orden de bits del formato
    fn empaquetar(bits: &[bool], lsb: bool) -> Vec<u8> {
        bits.chunks(8).map(|c| {
            let mut b = 0u8;
            for (i, &x) in c.iter().enumerate() {
                if x { b |= if lsb { 1 << i } else { 0x80 >> i }; }
            }
            if c.len() < 8 { for i in c.len()..8 { if (SILENCIO_DSD >> (if lsb { i } else { 7 - i })) & 1 == 1 { b |= if lsb { 1 << i } else { 0x80 >> i }; } } }
            b
        }).collect()
    }

    pub fn senal(frecuencia_dsd: u32, segundos: f64, hz: [f64; 2], amplitud: f64) -> [Vec<bool>; 2] {
        let n = (frecuencia_dsd as f64 * segundos) as usize;
        let canal = |f: f64| -> Vec<f64> { (0..n).map(|i| amplitud * (2.0 * std::f64::consts::PI * f * i as f64 / frecuencia_dsd as f64).sin()).collect() };
        [modular(&canal(hz[0])), modular(&canal(hz[1]))]
    }

    pub fn dsf(frecuencia_dsd: u32, canales: &[Vec<bool>]) -> Vec<u8> {
        let bloque = 4096usize;
        let por_canal: Vec<Vec<u8>> = canales.iter().map(|c| empaquetar(c, true)).collect();
        let bytes = por_canal[0].len();
        let grupos = bytes.div_ceil(bloque);
        let mut datos = Vec::new();
        for g in 0..grupos {
            for c in &por_canal {
                let mut b = c[g * bloque..((g + 1) * bloque).min(bytes)].to_vec();
                b.resize(bloque, 0);
                datos.extend_from_slice(&b);
            }
        }
        let mut v = Vec::new();
        let total = 28 + 52 + 12 + datos.len() as u64;
        v.extend_from_slice(b"DSD "); v.extend_from_slice(&28u64.to_le_bytes()); v.extend_from_slice(&total.to_le_bytes()); v.extend_from_slice(&0u64.to_le_bytes());
        v.extend_from_slice(b"fmt "); v.extend_from_slice(&52u64.to_le_bytes());
        for x in [1u32, 0, 2, canales.len() as u32, frecuencia_dsd, 1] { v.extend_from_slice(&x.to_le_bytes()); }
        v.extend_from_slice(&(canales[0].len() as u64).to_le_bytes());
        v.extend_from_slice(&(bloque as u32).to_le_bytes()); v.extend_from_slice(&0u32.to_le_bytes());
        v.extend_from_slice(b"data"); v.extend_from_slice(&(12 + datos.len() as u64).to_le_bytes());
        v.extend_from_slice(&datos);
        v
    }

    pub fn dff(frecuencia_dsd: u32, canales: &[Vec<bool>]) -> Vec<u8> {
        let por_canal: Vec<Vec<u8>> = canales.iter().map(|c| empaquetar(c, false)).collect();
        let mut datos = Vec::new();
        for i in 0..por_canal[0].len() { for c in &por_canal { datos.push(c[i]); } }
        let mut prop = Vec::new();
        prop.extend_from_slice(b"SND ");
        prop.extend_from_slice(b"FS  "); prop.extend_from_slice(&4u64.to_be_bytes()); prop.extend_from_slice(&frecuencia_dsd.to_be_bytes());
        prop.extend_from_slice(b"CHNL"); prop.extend_from_slice(&10u64.to_be_bytes()); prop.extend_from_slice(&(canales.len() as u16).to_be_bytes()); prop.extend_from_slice(b"SLFTSRGT");
        prop.extend_from_slice(b"CMPR"); prop.extend_from_slice(&20u64.to_be_bytes()); prop.extend_from_slice(b"DSD "); prop.push(14); prop.extend_from_slice(b"not compressed"); prop.push(0);
        let mut cuerpo = Vec::new();
        cuerpo.extend_from_slice(b"FVER"); cuerpo.extend_from_slice(&4u64.to_be_bytes()); cuerpo.extend_from_slice(&0x0105_0000u32.to_be_bytes());
        cuerpo.extend_from_slice(b"PROP"); cuerpo.extend_from_slice(&(prop.len() as u64).to_be_bytes()); cuerpo.extend_from_slice(&prop);
        cuerpo.extend_from_slice(b"DSD "); cuerpo.extend_from_slice(&(datos.len() as u64).to_be_bytes()); cuerpo.extend_from_slice(&datos);
        let mut v = Vec::new();
        v.extend_from_slice(b"FRM8"); v.extend_from_slice(&(4 + cuerpo.len() as u64).to_be_bytes()); v.extend_from_slice(b"DSD ");
        v.extend_from_slice(&cuerpo);
        v
    }

    #[test]
    fn filtro_simetrico_de_ganancia_1_y_bytes_enteros() {
        for f in [2_822_400u32, 5_644_800, 11_289_600, 22_579_200, 3_072_000] {
            let p = plan(f).unwrap();
            assert_eq!(p.a.len() % 8, 0);
            assert_eq!(p.c.len() % 2, 1);
            for h in [Some(&p.a), p.b.as_ref(), Some(&p.c)].into_iter().flatten() {
                assert!((h.iter().sum::<f64>() - 1.0).abs() < 1e-12, "ganancia 1");
                assert!(h.iter().zip(h.iter().rev()).all(|(a, b)| (a - b).abs() < 1e-15), "fase lineal");
            }
            // Toda la cadena: plana a 20 kHz, −100 dB o menos desde 100 kHz
            assert!(p.respuesta_db(f, 20_000.0).abs() < 0.01, "{f}: 20 kHz {:.4} dB", p.respuesta_db(f, 20_000.0));
            for hz in [100_000.0, 150_000.0] {
                assert!(p.respuesta_db(f, hz) < -100.0, "{f}: {hz} Hz {:.1} dB", p.respuesta_db(f, hz));
            }
            // Lo que se plegaría sobre 0–20 kHz al diezmar a la salida y a la intermedia
            let salida = p.salida as f64;
            for hz in [salida - 20_000.0, 2.0 * salida - 20_000.0] {
                if hz < f as f64 / 2.0 {
                    assert!(p.respuesta_db(f, hz) < -100.0, "{f}: plegado desde {hz} Hz {:.1} dB", p.respuesta_db(f, hz));
                }
            }
            // B es de media banda: ceros a distancia par del centro (la polifásica los salta)
            if let Some(h) = &p.b {
                let medio = (h.len() - 1) / 2;
                assert_eq!(medio % 2, 0);
                for k in (0..h.len()).filter(|k| (*k as i64 - medio as i64) % 2 == 0 && *k != medio) {
                    assert!(h[k].abs() < 1e-15, "{f}: h[{k}] = {}", h[k]);
                }
            }
            // La etapa A cabe en la caché L1 aun en DSD512 (tablas de 2 KB por byte)
            assert!(p.a.len() / 8 * 256 * 8 <= 96 * 1024, "{f}: tablas de {} KB", p.a.len() / 8 * 2);
        }
        assert_eq!(salida_de(2_822_400), Some((352_800, 8)));
        assert_eq!(salida_de(5_644_800), Some((352_800, 16)));
        assert_eq!(salida_de(3_072_000), Some((384_000, 8)));
        assert_eq!(salida_de(1_000_000), None);
        assert_eq!(nombre_dsd(2_822_400), "DSD64");
        assert_eq!(nombre_dsd(11_289_600), "DSD256");
    }
}

#[cfg(test)]
mod medicion {
    use super::*;

    /// DSF de `segundos` con bits pseudoaleatorios (para medir velocidad, no calidad)
    fn dsf_aleatorio(frecuencia: u32, segundos: f64) -> Vec<u8> {
        let n = (frecuencia as f64 * segundos) as usize;
        let mut x = 0x1234_5678u32;
        let mut bits = || { x ^= x << 13; x ^= x >> 17; x ^= x << 5; x & 1 == 1 };
        let canales: Vec<Vec<bool>> = (0..2).map(|_| (0..n).map(|_| bits()).collect()).collect();
        super::pruebas::dsf(frecuencia, &canales)
    }

    /// Veces tiempo real de la conversión DSD → PCM (sin el resto de la cadena) con un
    /// número de hilos fijo (None = el que elige el conversor)
    pub fn veces_con_hilos(frecuencia: u32, segundos: f64, hilos: Option<usize>) -> f64 {
        let bytes = dsf_aleatorio(frecuencia, segundos);
        let (mut f, _) = abrir(Tipo::Dsf, Box::new(std::io::Cursor::new(bytes))).unwrap();
        if let Some(h) = hilos {
            f.fijar_hilos(h);
        }
        let mut v = Vec::new();
        let t = std::time::Instant::now();
        while f.siguiente(&mut v).unwrap() {}
        segundos / t.elapsed().as_secs_f64()
    }

    /// cargo test --release tabla_dsd -- --nocapture
    #[test]
    fn tabla_dsd() {
        println!("| DSD | 1 hilo | 2 hilos |");
        println!("|---|---|---|");
        for (nombre, f) in [("DSD64", 2_822_400u32), ("DSD128", 5_644_800), ("DSD256", 11_289_600)] {
            let s = if cfg!(debug_assertions) { 0.2 } else { 8.0 };
            let (x1, x2) = (veces_con_hilos(f, s, Some(1)), veces_con_hilos(f, s, Some(2)));
            println!("| {nombre} | {x1:.1}× | {x2:.1}× |");
        }
    }

    /// Veces tiempo real de la conversión con los ajustes (0.20.0) sobre un DSF ya armado
    fn veces_con_opciones(bytes: &[u8], segundos: f64, opciones: OpcionesDsd, hilos: usize) -> f64 {
        let (mut f, _) = abrir_con(Tipo::Dsf, Box::new(std::io::Cursor::new(bytes.to_vec())), opciones).unwrap();
        f.fijar_hilos(hilos);
        let mut v = Vec::new();
        let t = std::time::Instant::now();
        while f.siguiente(&mut v).unwrap() {}
        segundos / t.elapsed().as_secs_f64()
    }

    /// Lo mismo que tabla_dsd con cada ajuste (0.20.0). En el teléfono es donde importa: aquí
    /// solo compara los modos en la misma máquina. Ignorada para que no se mezcle con las filas
    /// de tabla_dsd en el resumen del CI (que filtra por «tabla_dsd»):
    /// cargo test --release tabla_dsd_modos -- --nocapture --ignored --test-threads=1
    #[test]
    #[ignore]
    fn tabla_dsd_modos() {
        let modos = [("normal", OpcionesDsd::default()), ("ligero", OpcionesDsd { ligero: true, en_f32: false }),
            ("f32", OpcionesDsd { ligero: false, en_f32: true }), ("ligero + f32", OpcionesDsd { ligero: true, en_f32: true })];
        println!("| DSD (modo) | 1 hilo | 2 hilos |");
        println!("|---|---|---|");
        for (nombre, f) in [("DSD64", 2_822_400u32), ("DSD128", 5_644_800), ("DSD256", 11_289_600)] {
            let s = if cfg!(debug_assertions) { 0.2 } else { 8.0 };
            let bytes = dsf_aleatorio(f, s);
            for (modo, o) in modos {
                let (x1, x2) = (veces_con_opciones(&bytes, s, o, 1), veces_con_opciones(&bytes, s, o, 2));
                println!("| {nombre} ({modo}) | {x1:.1}× | {x2:.1}× |");
            }
        }
    }
}

#[cfg(test)]
mod pruebas_punto {
    use super::*;

    /// El producto (NEON en ARM, ocho acumuladores en la PC) coincide con la suma directa
    /// para todos los largos (el resto de 8 y de 2 incluidos)
    #[test]
    fn punto_coincide_con_la_suma_directa() {
        let mut x = 0x9e37_79b9u32;
        let mut azar = || { x ^= x << 13; x ^= x >> 17; x ^= x << 5; x as f64 / u32::MAX as f64 - 0.5 };
        for n in 1..=64 {
            let h: Vec<f64> = (0..n).map(|_| azar()).collect();
            let v: Vec<f64> = (0..n + 5).map(|_| azar()).collect();
            let directo: f64 = h.iter().zip(&v).map(|(a, b)| a * b).sum();
            let p = punto(&h, &v[..n]);
            assert!((p - directo).abs() < 1e-13, "n={n}: {p} ≠ {directo}");
        }
    }
}

#[cfg(test)]
mod pruebas_hilos {
    use super::*;

    /// Un hilo por mitad de los canales da exactamente el mismo PCM que uno solo (también
    /// tras buscar), con 2 y con 6 canales
    #[test]
    fn dos_hilos_dan_lo_mismo_que_uno() {
        for canales in [2usize, 6] {
            let bits: Vec<Vec<bool>> = (0..canales)
                .map(|c| super::pruebas::senal(5_644_800, 0.15, [300.0 * (c + 1) as f64, 500.0], 0.4)[0].clone())
                .collect();
            let dsf = super::pruebas::dsf(5_644_800, &bits);
            let correr = |hilos: usize, buscar: Option<u64>| {
                let (mut f, _) = abrir(Tipo::Dsf, Box::new(std::io::Cursor::new(dsf.clone()))).unwrap();
                f.fijar_hilos(hilos);
                if let Some(fr) = buscar {
                    f.buscar(fr).unwrap();
                }
                let (mut todo, mut v) = (Vec::new(), Vec::new());
                while f.siguiente(&mut v).unwrap() {
                    todo.extend_from_slice(&v);
                }
                todo
            };
            for b in [None, Some(20_000)] {
                let (uno, dos) = (correr(1, b), correr(2, b));
                assert!(!uno.is_empty());
                assert_eq!(uno.len(), dos.len(), "{canales} canales");
                assert!(uno.iter().zip(&dos).all(|(a, b)| a == b), "{canales} canales, búsqueda {b:?}: distinto");
            }
        }
    }
}

#[cfg(test)]
mod pruebas_hilo_fijo {
    use super::*;

    fn pista(canales: usize) -> Dsd {
        let f = 2_822_400u32;
        let mut x = 0x1234_5678u32;
        let n = f as usize / 2 / 8 * canales;
        let datos: Vec<u8> = (0..n).map(|_| { x ^= x << 13; x ^= x >> 17; x ^= x << 5; x as u8 }).collect();
        Dsd::nuevo(Box::new(std::io::Cursor::new(datos)), 0, Disposicion::Entrelazada, canales, f, f as u64 / 2, OpcionesDsd::default()).unwrap().0
    }

    fn todo(d: &mut Dsd) -> Vec<f64> {
        let (mut todo, mut v) = (Vec::new(), Vec::new());
        while d.siguiente(&mut v).unwrap() {
            todo.extend_from_slice(&v);
        }
        todo
    }

    /// Los hilos los decide el perfil, sin pasar de uno por canal; sin valor, como siempre
    #[test]
    fn los_hilos_salen_del_perfil() {
        for (canales, nucleos, perfil, esperado) in [
            (2, 8, 0, 2), (2, 1, 0, 1), (1, 8, 0, 1), (6, 8, 0, 2), // sin valor
            (2, 8, 1, 1), (2, 8, 2, 2), (2, 1, 2, 2), (2, 8, 4, 2), (6, 8, 3, 3), (6, 8, 99, 6), (1, 8, 2, 1),
        ] {
            assert_eq!(hilos_para(canales, nucleos, perfil), esperado, "{canales} canales, {nucleos} núcleos, perfil {perfil}");
        }
    }

    /// Cualquier reparto da el mismo PCM, también cambiándolo entre búsquedas
    #[test]
    fn cualquier_numero_de_hilos_da_lo_mismo() {
        for canales in [1usize, 2, 5, 6] {
            let uno = { let mut d = pista(canales); d.fijar_hilos(1); todo(&mut d) };
            let mut d = pista(canales);
            for hilos in [2usize, 3, 4, 6, 9] {
                d.fijar_hilos(hilos);
                d.buscar(0).unwrap();
                assert!(todo(&mut d) == uno, "{canales} canales, {hilos} hilos");
                assert_eq!(d.obreros.len(), hilos.min(canales) - 1);
            }
        }
    }

    /// El hilo es el mismo en todas las vueltas y tras buscar. Si la pista pasa a otro hilo (la
    /// prepara uno de prioridad baja y la decodifica otro), se abre desde ese, sin cambiar el audio
    #[test]
    fn el_hilo_vive_con_la_pista_y_sigue_a_quien_la_decodifica() {
        let ids = |d: &Dsd| d.obreros.iter().map(|o| o.hilo.as_ref().unwrap().thread().id()).collect::<Vec<_>>();
        let uno = { let mut d = pista(2); d.fijar_hilos(1); todo(&mut d) };
        let mut d = pista(2);
        d.fijar_hilos(2);
        assert!(d.obreros.is_empty(), "abrir la pista no abre hilos");
        let mut v = Vec::new();
        d.siguiente(&mut v).unwrap();
        let (primero, mut audio) = (ids(&d), v.clone());
        d.siguiente(&mut v).unwrap();
        audio.extend_from_slice(&v);
        assert_eq!((ids(&d), primero.len()), (primero.clone(), 1));
        let (segundo, resto) = std::thread::scope(|a| a.spawn(|| {
            let resto = todo(&mut d);
            (ids(&d), resto)
        }).join().unwrap());
        audio.extend(resto);
        assert!(segundo.len() == 1 && segundo != primero, "lo abre el hilo que decodifica");
        assert!(audio == uno);
    }

    /// Un pánico en el hilo llega al del decodificador (que lo vuelve error) y cerrar la pista no
    /// se queda esperando
    #[test]
    fn un_panico_en_el_hilo_se_propaga() {
        let mut d = pista(2);
        d.fijar_hilos(2);
        // Una cola más corta de lo que debe: la etapa A se sale de su bloque
        d.grupos[0].canales[0].cola_a.clear();
        let r = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| d.siguiente(&mut Vec::new())));
        assert!(r.is_err());
        drop(d);
    }
}

#[cfg(test)]
mod perfil {
    use super::*;

    /// Cuenta las lecturas que se le piden al archivo
    struct Contada(std::io::Cursor<Vec<u8>>, std::sync::Arc<std::sync::atomic::AtomicU64>);
    impl std::io::Read for Contada {
        fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> {
            self.1.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
            self.0.read(b)
        }
    }
    impl std::io::Seek for Contada {
        fn seek(&mut self, p: SeekFrom) -> std::io::Result<u64> { self.0.seek(p) }
    }
    impl MediaSource for Contada {
        fn is_seekable(&self) -> bool { true }
        fn byte_len(&self) -> Option<u64> { Some(self.0.get_ref().len() as u64) }
    }

    /// DFF en lecturas de una vuelta entera: lo mismo que el DSF de los mismos bits (que se lee como
    /// siempre) con DSD64 y DSD256, 1, 2 y 6 canales, entero, tras buscar y cortado; y con 16 veces
    /// menos lecturas que de a 4 KB por canal
    #[test]
    fn dff_leido_por_vueltas_da_lo_mismo() {
        for (f, canales) in [(2_822_400u32, 2usize), (11_289_600, 2), (2_822_400, 1), (2_822_400, 6)] {
            let mut x = 0x1234_5678u32;
            // 0.4 s y pico: la última vuelta no está completa
            let n = (f as usize * 2 / 5 + 7_777) / 128 * 128;
            let bits: Vec<Vec<bool>> = (0..canales).map(|_| (0..n).map(|_| { x ^= x << 13; x ^= x >> 17; x ^= x << 5; x & 1 == 1 }).collect()).collect();
            let (dsf, dff) = (super::pruebas::dsf(f, &bits), super::pruebas::dff(f, &bits));
            let correr = |tipo: Tipo, bytes: &[u8], buscar: Option<u64>| {
                let cuenta = std::sync::Arc::new(std::sync::atomic::AtomicU64::new(0));
                let mut d = abrir(tipo, Box::new(Contada(std::io::Cursor::new(bytes.to_vec()), cuenta.clone()))).unwrap().0;
                if let Some(frame) = buscar {
                    d.buscar(frame).unwrap();
                }
                cuenta.store(0, std::sync::atomic::Ordering::Relaxed);
                let (mut todo, mut v) = (Vec::new(), Vec::new());
                while d.siguiente(&mut v).unwrap() {
                    todo.extend_from_slice(&v);
                }
                (todo, cuenta.load(std::sync::atomic::Ordering::Relaxed), d.truncada())
            };
            for buscar in [None, Some(1), Some(50_001)] {
                let (esperado, _, _) = correr(Tipo::Dsf, &dsf, buscar);
                let (salida, lecturas, truncada) = correr(Tipo::Dff, &dff, buscar);
                assert!(!esperado.is_empty() && salida == esperado && !truncada, "{f} Hz, {canales} canales, {buscar:?}");
                assert!(lecturas <= (n / 8).div_ceil(BYTES_POR_VUELTA) as u64, "{lecturas} lecturas");
            }
            // Cortado a media vuelta y a medio frame: lo mismo hasta el corte (menos la cola de los filtros)
            let (entero, _, _) = correr(Tipo::Dff, &dff, None);
            let (cortado, _, truncada) = correr(Tipo::Dff, &dff[..dff.len() * 2 / 3 + 1], None);
            let seguro = cortado.len() - 2_000 * canales;
            assert!(truncada && seguro > entero.len() / 2 && cortado[..seguro] == entero[..seguro], "{f} Hz, {canales} canales: cortado");
        }
    }

    /// La pista entera, como la lee el decodificador: archivo, canales y etapas, con 1 y 2 hilos (la
    /// mejor de 5 vueltas). Sale con el mismo filtro: cargo test --release perfil_etapas -- --nocapture --ignored
    #[test]
    #[ignore]
    fn perfil_etapas_pista() {
        for (nombre, f) in [("DSD64", 2_822_400u32), ("DSD256", 11_289_600)] {
            let segundos = 5u32;
            let mut x = 0x1234_5678u32;
            let bits: Vec<Vec<bool>> = (0..2).map(|_| (0..f * segundos).map(|_| { x ^= x << 13; x ^= x >> 17; x ^= x << 5; x & 1 == 1 }).collect()).collect();
            for (tipo, bytes) in [(Tipo::Dsf, super::pruebas::dsf(f, &bits)), (Tipo::Dff, super::pruebas::dff(f, &bits))] {
                let mut fila = format!("{nombre} {tipo:?} ({segundos} s, 2 canales):");
                for hilos in [1usize, 2] {
                    let (mut mejor, mut lecturas) = (f64::MAX, 0);
                    for _ in 0..5 {
                        let cuenta = std::sync::Arc::new(std::sync::atomic::AtomicU64::new(0));
                        let mut d = abrir(tipo, Box::new(Contada(std::io::Cursor::new(bytes.clone()), cuenta.clone()))).unwrap().0;
                        d.fijar_hilos(hilos);
                        cuenta.store(0, std::sync::atomic::Ordering::Relaxed);
                        let mut v = Vec::new();
                        let t = std::time::Instant::now();
                        while d.siguiente(&mut v).unwrap() {}
                        mejor = mejor.min(t.elapsed().as_secs_f64());
                        lecturas = cuenta.load(std::sync::atomic::Ordering::Relaxed);
                    }
                    fila += &format!(" {hilos} hilo(s) {:.1} ms ({:.0}× tiempo real), {lecturas} lecturas ·", mejor * 1e3, segundos as f64 / mejor);
                }
                println!("{}", fila.trim_end_matches('·'));
            }
        }
    }

    /// cargo test --release perfil_etapas -- --nocapture --ignored
    #[test]
    #[ignore]
    fn perfil_etapas() {
        for (nombre, f) in [("DSD64", 2_822_400u32), ("DSD128", 5_644_800), ("DSD256", 11_289_600)] {
            let p = plan(f).unwrap();
            let lsb = true;
            let filtros = Filtros {
                tablas: tablas(&p.a, lsb),
                b: p.b.as_ref().map(|h| ((1..h.len()).step_by(2).map(|k| h[k]).collect::<Vec<_>>(), h[(h.len() - 1) / 2], h.len())),
                c: p.c.clone(),
            };
            let segundos = 3.0;
            let n = (f as f64 * segundos / 8.0) as usize;
            let mut x = 0x1234_5678u32;
            let datos: Vec<u8> = (0..n).map(|_| { x ^= x << 13; x ^= x >> 17; x ^= x << 5; x as u8 }).collect();
            let mut e = Canal {
                cola_a: vec![0x69; filtros.tablas.len() - 1],
                cola_b: vec![0.0; p.b.as_ref().map(|h| h.len()).unwrap_or(1) - 1],
                cola_c: vec![0.0; p.c.len() - 1],
                ..Default::default()
            };
            let (mut ta, mut tb, mut tc) = (0f64, 0f64, 0f64);
            let paso_a = (p.razon_a / 8) as usize;
            let (mut cuenta, mut indice) = (0usize, 0u64);
            for bloque in datos.chunks(32 * 1024) {
                let t = std::time::Instant::now();
                e.trabajo_a.clear();
                e.trabajo_a.extend_from_slice(&e.cola_a);
                e.trabajo_a.extend_from_slice(bloque);
                etapa_a(&filtros.tablas, &e.trabajo_a, bloque.len(), paso_a, &mut cuenta, &mut e.salida_a);
                let l = e.trabajo_a.len();
                let ba = filtros.tablas.len();
                e.cola_a = e.trabajo_a[l - (ba - 1)..].to_vec();
                ta += t.elapsed().as_secs_f64();
                let t = std::time::Instant::now();
                if let Some((imp, cen, nb)) = &filtros.b {
                    e.trabajo_b.clear();
                    e.trabajo_b.extend_from_slice(&e.cola_b);
                    e.trabajo_b.extend_from_slice(&e.salida_a);
                    etapa_media_banda(imp, *cen, *nb, &e.trabajo_b, e.salida_a.len(), &mut indice, &mut e.fases, &mut e.salida_b);
                    let l = e.trabajo_b.len();
                    e.cola_b = e.trabajo_b[l - (nb - 1)..].to_vec();
                }
                tb += t.elapsed().as_secs_f64();
                let t = std::time::Instant::now();
                let ent: &[f64] = if filtros.b.is_some() { &e.salida_b } else { &e.salida_a };
                e.trabajo_c.clear();
                e.trabajo_c.extend_from_slice(&e.cola_c);
                e.trabajo_c.extend_from_slice(ent);
                let k = ent.len();
                let mut z = 0;
                etapa_fir(&filtros.c, &e.trabajo_c, k, false, &mut z, &mut e.salida);
                let l = e.trabajo_c.len();
                e.cola_c = e.trabajo_c[l - (filtros.c.len() - 1)..].to_vec();
                tc += t.elapsed().as_secs_f64();
            }
            // Dos canales a la vez en dos hilos, todo el archivo (sin sincronizar por vuelta)
            let correr_canal = || {
                let mut e = Canal {
                    cola_a: vec![0x69; filtros.tablas.len() - 1],
                    cola_b: vec![0.0; p.b.as_ref().map(|h| h.len()).unwrap_or(1) - 1],
                    cola_c: vec![0.0; p.c.len() - 1],
                    ..Default::default()
                };
                let (mut cu, mut ix) = (0usize, 0u64);
                for bloque in datos.chunks(64 * 1024) {
                    let r = e.procesar(&filtros, Some(bloque), bloque.len(), paso_a, 0x69, cu, ix);
                    cu = r.0;
                    ix = r.1;
                }
            };
            let t = std::time::Instant::now();
            correr_canal();
            let uno = t.elapsed().as_secs_f64();
            let t = std::time::Instant::now();
            std::thread::scope(|sc| { sc.spawn(correr_canal); correr_canal(); });
            let dos = t.elapsed().as_secs_f64();
            println!("{nombre}: 1 canal {:.1} ms · 2 canales en 2 hilos {:.1} ms (escala {:.2}×)", uno * 1e3, dos * 1e3, 2.0 * uno / dos);
            let tot = ta + tb + tc;
            println!("{nombre}: un canal {:.1}× · A {:.0}% · B {:.0}% · C {:.0}% (A {} coef/{} tablas, B {:?}, C {})",
                segundos / tot, ta / tot * 100.0, tb / tot * 100.0, tc / tot * 100.0, p.a.len(), filtros.tablas.len(), p.b.as_ref().map(|b| b.len()), p.c.len());
        }
    }
}

/// Archivos DSD hostiles: error limpio (ARCHIVO_CORRUPTO o el que toque), sin pánico, sin ciclos
/// sin fin y sin reservar memoria absurda
#[cfg(test)]
pub mod pruebas_hostiles {
    use std::time::{Duration, Instant};

    /// Abre como lo hace la sesión (ReplayGain + lector propio) y, si abre, lee el primer tramo
    /// (ahí se reserva el búfer de lectura); también como la biblioteca (metadatos).
    /// Devuelve el código de error de la apertura y lo que tardó todo.
    pub fn abrir_hostil(bytes: &[u8], ext: &str) -> (Option<&'static str>, Duration) {
        let t = Instant::now();
        let r = crate::decodificador::abrir(crate::pruebas_formatos::lector(bytes.to_vec()), ext);
        let codigo = match r {
            Ok(mut a) => {
                if let crate::decodificador::Lector::Propio(f) = &mut a.lector {
                    let _ = f.siguiente(&mut Vec::new());
                }
                None
            }
            Err(e) => Some(e.codigo),
        };
        let _ = crate::metadatos::leer(crate::pruebas_formatos::lector(bytes.to_vec()), ext);
        (codigo, t.elapsed())
    }

    /// Bloque DSDIFF: id, tamaño declarado y contenido
    pub fn bloque_dff(id: &[u8; 4], tam: u64, contenido: &[u8]) -> Vec<u8> {
        let mut v = id.to_vec();
        v.extend_from_slice(&tam.to_be_bytes());
        v.extend_from_slice(contenido);
        v
    }

    /// FRM8 con `cuerpo`; `tam_frm` = el tamaño declarado (None = el real)
    pub fn frm8(cuerpo: &[u8], tam_frm: Option<u64>) -> Vec<u8> {
        let mut v = b"FRM8".to_vec();
        v.extend_from_slice(&tam_frm.unwrap_or(4 + cuerpo.len() as u64).to_be_bytes());
        v.extend_from_slice(b"DSD ");
        v.extend_from_slice(cuerpo);
        v
    }

    /// PROP con FS (tamaño `tam_fs`), CHNL con `canales` y CMPR «DSD »; `extra` = sub-bloques de más
    pub fn prop(frecuencia: u32, canales: u16, tam_fs: u64, extra: &[u8]) -> Vec<u8> {
        let mut p = b"SND ".to_vec();
        p.extend(bloque_dff(b"FS  ", tam_fs, &frecuencia.to_be_bytes()));
        let mut chnl = canales.to_be_bytes().to_vec();
        chnl.extend((0..canales).flat_map(|_| *b"C   "));
        p.extend(bloque_dff(b"CHNL", chnl.len() as u64, &chnl));
        let mut cmpr = b"DSD ".to_vec();
        cmpr.push(14);
        cmpr.extend_from_slice(b"not compressed");
        cmpr.push(0);
        p.extend(bloque_dff(b"CMPR", cmpr.len() as u64, &cmpr));
        p.extend_from_slice(extra);
        p
    }

    /// DFF con PROP `prop_`, bloques `antes` de los datos y `datos` (tamaño declarado `tam_datos`,
    /// None = el real); `tam_frm` = el tamaño FRM8 declarado (None = el real)
    pub fn dff_con(prop_: Vec<u8>, antes: &[u8], datos: &[u8], tam_datos: Option<u64>, tam_frm: Option<u64>) -> Vec<u8> {
        let mut cuerpo = bloque_dff(b"FVER", 4, &0x0105_0000u32.to_be_bytes());
        cuerpo.extend(bloque_dff(b"PROP", prop_.len() as u64, &prop_));
        cuerpo.extend_from_slice(antes);
        cuerpo.extend(bloque_dff(b"DSD ", tam_datos.unwrap_or(datos.len() as u64), datos));
        frm8(&cuerpo, tam_frm)
    }

    /// Todos los archivos hostiles de la lista: error limpio (el código esperado), sin pánico, en
    /// menos de un segundo y sin reservar más de 16 MiB. Por el camino de la sesión (y leyendo el
    /// primer tramo si abre) y por el de la biblioteca (metadatos).
    #[test]
    fn archivos_hostiles_dsf_y_dff_dan_error_limpio() {
        use super::pruebas_dsf::{dsf_con, BLOQUE, CANALES, MUESTRAS, TAM_DATA};
        const C: &str = "ARCHIVO_CORRUPTO";
        let le32 = |v: u32| v.to_le_bytes().to_vec();
        let le64 = |v: u64| v.to_le_bytes().to_vec();
        let dsf_valido = dsf_con(&[]);
        let datos = vec![0x69u8; 2 * 4096];
        let f = 2_822_400;
        let dff_valido = dff_con(prop(f, 2, 4, &[]), &[], &datos, None, None);
        let muchos: Vec<u8> = (0..300).flat_map(|_| bloque_dff(b"XTRA", 0, &[])).collect();
        let sub_muchos: Vec<u8> = (0..300).flat_map(|_| bloque_dff(b"XTRA", 0, &[])).collect();
        let casos: Vec<(&str, Vec<u8>, &str, &str)> = vec![
            // DSF
            ("DSF cabecera truncada a la mitad", dsf_valido[..60].to_vec(), "dsf", C),
            ("DSF tam_dsd + tam_fmt se desborda", dsf_con(&[(32, le64(u64::MAX - 10))]), "dsf", C),
            ("DSF muestras × canales se desborda", dsf_con(&[(MUESTRAS, le64(u64::MAX))]), "dsf", C),
            ("DSF bloque de longitud cero", dsf_con(&[(BLOQUE, le32(0))]), "dsf", C),
            ("DSF sin muestras", dsf_con(&[(MUESTRAS, le64(0))]), "dsf", C),
            ("DSF 0 canales", dsf_con(&[(CANALES, le32(0))]), "dsf", C),
            ("DSF 9 canales", dsf_con(&[(CANALES, le32(9))]), "dsf", C),
            ("DSF bloque de 512 MB con 8 canales", dsf_con(&[(CANALES, le32(8)), (BLOQUE, le32(512 << 20))]), "dsf", C),
            ("DSF data más corto que lo declarado", dsf_con(&[(TAM_DATA, le64(112))]), "dsf", C),
            // DFF
            ("DFF cabecera truncada a la mitad", dff_valido[..40].to_vec(), "dff", C),
            ("DFF FRM8 de tamaño u64::MAX (12 + tamaño se desborda)", dff_con(prop(f, 2, 4, &[]), &[], &datos, None, Some(u64::MAX)), "dff", C),
            ("DFF bloque de u64::MAX − 11", dff_con(prop(f, 2, 4, &[]), &bloque_dff(b"XTRA", u64::MAX - 11, &[]), &datos, None, None), "dff", C),
            ("DFF bloque de datos de longitud cero", dff_con(prop(f, 2, 4, &[]), &[], &[], None, None), "dff", C),
            ("DFF FS de longitud cero", dff_con(prop(f, 2, 0, &[]), &[], &datos, None, None), "dff", C),
            // El segundo CMPR leería el bloque siguiente (aquí, justo un «DSD »)
            ("DFF CMPR de longitud cero", dff_con(prop(f, 2, 4, &bloque_dff(b"CMPR", 0, &[])), &[], &datos, None, None), "dff", C),
            ("DFF CMPR de 2 bytes", dff_con(prop(f, 2, 4, &bloque_dff(b"CMPR", 2, b"DS")), &[], &datos, None, None), "dff", C),
            ("DFF 0 canales", dff_con(prop(f, 0, 4, &[]), &[], &datos, None, None), "dff", C),
            ("DFF 9 canales", dff_con(prop(f, 9, 4, &[]), &[], &vec![0x69; 9 * 4096], None, None), "dff", C),
            ("DFF datos más largos que el FRM8 declarado", dff_con(prop(f, 2, 4, &[]), &[], &datos, Some(1 << 40), None), "dff", C),
            ("DFF más de 256 bloques", dff_con(prop(f, 2, 4, &[]), &muchos, &datos, None, None), "dff", C),
            ("DFF más de 256 bloques en PROP", dff_con(prop(f, 2, 4, &sub_muchos), &[], &datos, None, None), "dff", C),
            ("DFF ciclo de PROP que no avanza (u64::MAX − 11)", dff_con(prop(f, 2, 4, &bloque_dff(b"XTRA", u64::MAX - 11, &[])), &[], &datos, None, None), "dff", C),
        ];
        // Los archivos de referencia abren bien
        assert_eq!(abrir_hostil(&dsf_valido, "dsf").0, None, "DSF válido");
        assert_eq!(abrir_hostil(&dff_valido, "dff").0, None, "DFF válido");
        for (nombre, bytes, ext, esperado) in casos {
            let r = std::panic::catch_unwind(|| crate::memoria_pruebas::mayor_reserva(|| abrir_hostil(&bytes, ext)));
            let ((codigo, t), mayor) = r.unwrap_or_else(|_| panic!("{nombre}: PÁNICO (tiene que ser un error limpio)"));
            assert_eq!(codigo, Some(esperado), "{nombre}");
            assert!(t < Duration::from_secs(1), "{nombre}: tardó {t:?}");
            assert!(mayor < 16 << 20, "{nombre}: reservó {mayor} bytes");
        }
    }

    /// Revisa los DSF/DFF de una carpeta como los abre la app (para los archivos que genera
    /// tools/dsd-archivos-prueba): NEPANTLA_DSD_DIR=carpeta cargo test --release revisar_carpeta_dsd -- --ignored --nocapture
    #[test]
    #[ignore]
    fn revisar_carpeta_dsd() {
        let Ok(dir) = std::env::var("NEPANTLA_DSD_DIR") else {
            println!("Falta NEPANTLA_DSD_DIR=carpeta con los .dsf/.dff");
            return;
        };
        let mut rutas: Vec<_> = std::fs::read_dir(&dir).unwrap().filter_map(|e| e.ok().map(|e| e.path()))
            .filter(|p| p.extension().is_some_and(|e| e.eq_ignore_ascii_case("dsf") || e.eq_ignore_ascii_case("dff")))
            .collect();
        rutas.sort();
        for ruta in rutas {
            let ext = ruta.extension().unwrap().to_string_lossy().to_lowercase();
            let bytes = std::fs::read(&ruta).unwrap();
            let t = Instant::now();
            let r = std::panic::catch_unwind(|| {
                match crate::decodificador::abrir(crate::pruebas_formatos::lector(bytes.clone()), &ext) {
                    Err(e) => format!("ERROR {}: {}", e.codigo, e.mensaje),
                    Ok(mut a) => {
                        let declarados = a.info.duracion_frames;
                        let (m, parar, buscar) = (crate::diagnostico::metricas::Metricas::nuevas(),
                            std::sync::atomic::AtomicBool::new(false), std::sync::atomic::AtomicU64::new(crate::decodificador::SIN_BUSQUEDA));
                        let mut frames = 0u64;
                        let fin = crate::decodificador::decodificar(&mut a, &m, &parar, &buscar, |e| {
                            if let crate::decodificador::Entrega::Audio(x, c) = e { frames += (x.len() / c) as u64; }
                            true
                        }, |_, _, _| {});
                        format!("abre ({}) · {frames} de {declarados:?} frames · fin {} · {}", a.info.formato_muestra.unwrap_or_default(), fin.codigo(),
                            a.diagnostico_apertura.map(|d| d.to_string()).unwrap_or_default())
                    }
                }
            });
            let texto = r.unwrap_or_else(|_| "PÁNICO".into());
            println!("{:<55} {:>7.1} ms  {texto}", ruta.file_name().unwrap().to_string_lossy(), t.elapsed().as_secs_f64() * 1000.0);
        }
    }

    #[test]
    fn dff_de_1_kb_con_un_bloque_de_u64_max_menos_11_se_rechaza_en_menos_de_un_segundo() {
        // 16 + 12 + (u64::MAX − 11) se desborda: antes, en release, la posición daba la vuelta
        // y volvía a 16 (ciclo sin fin); en debug, pánico
        let mut cuerpo = bloque_dff(b"FVER", u64::MAX - 11, &[0; 4]);
        cuerpo.resize(1024 - 16, 0);
        let archivo = frm8(&cuerpo, Some(1024 - 12));
        assert_eq!(archivo.len(), 1024);
        let (codigo, t) = abrir_hostil(&archivo, "dff");
        assert_eq!(codigo, Some("ARCHIVO_CORRUPTO"));
        assert!(t < Duration::from_secs(1), "tardó {t:?}");
    }
}

/// Gapless entre pistas DSD (0.20.0)
#[cfg(test)]
mod pruebas_empalme {
    use super::*;
    use std::io::Cursor;

    type Abierta = (Box<dyn FuentePropia>, Tipo);

    fn pista(f: u32, bits: &[Vec<bool>], r: std::ops::Range<usize>, tipo: Tipo, o: OpcionesDsd) -> Abierta {
        let c: Vec<Vec<bool>> = bits.iter().map(|b| b[r.clone()].to_vec()).collect();
        let bytes = if tipo == Tipo::Dsf { super::pruebas::dsf(f, &c) } else { super::pruebas::dff(f, &c) };
        (abrir_con(tipo, Box::new(Cursor::new(bytes)), o).unwrap().0, tipo)
    }

    fn todo(f: &mut dyn FuentePropia) -> Vec<f64> {
        let (mut todo, mut v) = (Vec::new(), Vec::new());
        while f.siguiente(&mut v).unwrap() {
            todo.extend_from_slice(&v);
        }
        todo
    }

    /// Un flujo partido en tres pistas suena idéntico, bit a bit, al flujo entero: en las cuatro
    /// tasas, con cada ajuste y mezclando DSF y DFF. Sin empalme no (es lo que se corrige).
    #[test]
    fn pistas_de_un_mismo_flujo_son_continuas() {
        for f in [2_822_400u32, 5_644_800, 11_289_600, 3_072_000] {
            let bits = super::pruebas::senal(f, 0.15, [1_000.0, 997.0], 0.4);
            // Cortes en frames pares de la etapa C, donde la señal no está en silencio
            let grano = salida_de(f).unwrap().1 as usize * 2;
            let corte = |s: f64| (f as f64 * s) as usize / grano * grano;
            let (c1, c2, n) = (corte(0.05025), corte(0.10025), bits[0].len());
            for ligero in [false, true] {
                for en_f32 in [false, true] {
                    let o = OpcionesDsd { ligero, en_f32 };
                    let entero = todo(&mut *pista(f, &bits, 0..n, Tipo::Dsf, o).0);
                    let abrir_tres = || [pista(f, &bits, 0..c1, Tipo::Dsf, o), pista(f, &bits, c1..c2, Tipo::Dff, o), pista(f, &bits, c2..n, Tipo::Dsf, o)];
                    let mut p = abrir_tres();
                    let e: Vec<Empalme> = p.iter_mut().map(|x| x.0.empalme().expect("extremos")).collect();
                    for k in 1..3 {
                        p[k].0.seguir_a(&e[k - 1]);
                        e[k - 1].sigue(&e[k]);
                    }
                    let junto: Vec<f64> = p.iter_mut().flat_map(|x| todo(&mut *x.0)).collect();
                    assert_eq!(junto.len(), entero.len(), "{} {o:?}", nombre_dsd(f));
                    assert!(junto == entero, "{} {o:?}: la frontera no es continua", nombre_dsd(f));
                    let suelto: Vec<f64> = abrir_tres().iter_mut().flat_map(|x| todo(&mut *x.0)).collect();
                    assert!(suelto != entero, "la prueba no distingue el corte");
                }
            }
        }
    }

    /// Lo que no se une suena como siempre: leer los extremos no cambia nada, otra tasa no se
    /// mezcla, una siguiente cancelada no deja rastro y un archivo cortado no tiene extremos
    #[test]
    fn sin_pista_compatible_todo_queda_igual() {
        let (f, o) = (2_822_400u32, OpcionesDsd::default());
        let bits = super::pruebas::senal(f, 0.05, [1_000.0, 700.0], 0.4);
        let n = bits[0].len();
        let otra = super::pruebas::senal(5_644_800, 0.05, [1_000.0, 700.0], 0.4);
        let sola = todo(&mut *pista(f, &bits, 0..n, Tipo::Dsf, o).0);
        let mut a = pista(f, &bits, 0..n, Tipo::Dsf, o).0;
        let ea = a.empalme().unwrap();
        let eb = pista(5_644_800, &otra, 0..otra[0].len(), Tipo::Dsf, o).0.empalme().unwrap();
        a.seguir_a(&eb);
        ea.sigue(&eb);
        assert!(todo(&mut *a) == sola, "otra tasa DSD");
        let mut a = pista(f, &bits, 0..n, Tipo::Dsf, o).0;
        let ea = a.empalme().unwrap();
        ea.sigue(&pista(f, &bits, 0..n, Tipo::Dff, o).0.empalme().unwrap());
        ea.sin_siguiente();
        assert!(todo(&mut *a) == sola, "siguiente cancelada");
        // Cortado: sin extremos, y el aviso de incompleto sigue saliendo donde se acaban los datos
        for (bytes, tipo) in [(super::pruebas::dsf(f, &bits), Tipo::Dsf), (super::pruebas::dff(f, &bits), Tipo::Dff)] {
            let mitad = bytes[..bytes.len() / 2].to_vec();
            let abrir = || abrir_con(tipo, Box::new(Cursor::new(mitad.clone())), o).unwrap().0;
            let (mut x, mut y) = (abrir(), abrir());
            assert!(x.empalme().is_none());
            assert!(!x.truncada());
            assert!(todo(&mut *x) == todo(&mut *y) && x.truncada() && y.truncada(), "{tipo:?}");
        }
        // Tras volver a buscar en la que ya seguía a otra, manda la búsqueda
        let mut b = pista(f, &bits, 0..n, Tipo::Dff, o).0;
        b.seguir_a(&ea);
        b.buscar(0).unwrap();
        assert!(todo(&mut *b) == sola);
    }
}

/// Fallos del almacenamiento (0.20.0): no son un archivo dañado
#[cfg(test)]
mod pruebas_lectura {
    use super::*;
    use std::io::{Cursor, ErrorKind, Read};

    /// Lector que falla en la lectura número `en` (contando desde 1), o en todas desde ahí. Con
    /// `parcial`, antes de fallar entrega solo una parte de lo pedido (como un error a medio bloque)
    pub struct Tropieza {
        pub datos: Cursor<Vec<u8>>,
        pub lecturas: usize,
        pub en: usize,
        pub parcial: Option<usize>,
        pub siempre: bool,
        pub tipo: ErrorKind,
    }

    impl Read for Tropieza {
        fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> {
            // De a 8 KB como mucho: así los fallos caen también a media vuelta de un DFF (0.21.0)
            let tope = b.len().min(8192);
            let b = &mut b[..tope];
            self.lecturas += 1;
            if let (true, Some(n)) = (self.lecturas == self.en, self.parcial) {
                let n = n.min(b.len());
                return self.datos.read(&mut b[..n]);
            }
            let falla = self.en + self.parcial.is_some() as usize;
            if self.lecturas == falla || self.siempre && self.lecturas > falla {
                return Err(self.tipo.into());
            }
            self.datos.read(b)
        }
    }
    impl Seek for Tropieza {
        fn seek(&mut self, p: SeekFrom) -> std::io::Result<u64> { self.datos.seek(p) }
    }
    impl MediaSource for Tropieza {
        fn is_seekable(&self) -> bool { true }
        fn byte_len(&self) -> Option<u64> { Some(self.datos.get_ref().len() as u64) }
    }

    fn archivos() -> [(Vec<u8>, Tipo); 2] {
        let f = 2_822_400;
        let s = super::pruebas::senal(f, 0.5, [1_000.0, 300.0], 0.3);
        [(super::pruebas::dsf(f, &s), Tipo::Dsf), (super::pruebas::dff(f, &s), Tipo::Dff)]
    }

    /// En cualquier lectura de la cabecera: el almacenamiento da ERROR_LECTURA (se reintenta); un
    /// archivo que se acaba, ARCHIVO_CORRUPTO
    #[test]
    fn error_de_almacenamiento_en_la_cabecera_no_es_archivo_corrupto() {
        for (bytes, tipo) in archivos() {
            for en in 1..=8 {
                for (error, codigo) in [(ErrorKind::Other, "ERROR_LECTURA"), (ErrorKind::PermissionDenied, "ERROR_LECTURA"), (ErrorKind::UnexpectedEof, "ARCHIVO_CORRUPTO")] {
                    let l = Tropieza { datos: Cursor::new(bytes.clone()), lecturas: 0, en, parcial: None, siempre: false, tipo: error };
                    let e = abrir(tipo, Box::new(l)).err().unwrap_or_else(|| panic!("{tipo:?}: la lectura {en} no falló"));
                    assert_eq!(e.codigo, codigo, "{tipo:?}, lectura {en}, {error:?}");
                }
            }
        }
        assert_eq!(crate::contratos::categoria_error("ERROR_LECTURA"), "ERROR_LECTURA", "la categoría con la que la app reintenta");
    }

    fn todo(f: &mut dyn FuentePropia) -> (Vec<f64>, Result<(), String>) {
        let (mut todo, mut v) = (Vec::new(), Vec::new());
        loop {
            match f.siguiente(&mut v) {
                Ok(true) => todo.extend_from_slice(&v),
                Ok(false) => return (todo, Ok(())),
                Err(e) => return (todo, Err(e)),
            }
        }
    }

    /// Una lectura que falla a medias (en cualquier punto) no cambia ni una muestra: se vuelve al
    /// byte que tocaba y se reintenta. Antes el resto de la pista salía corrido
    #[test]
    fn un_error_de_lectura_pasajero_no_desordena_lo_que_sigue() {
        for (bytes, tipo) in archivos() {
            let bien = todo(&mut *abrir(tipo, Box::new(Cursor::new(bytes.clone()))).unwrap().0).0;
            // Primera del audio, primera de una vuelta y una cualquiera. 1 y 4097 dejan el archivo a
            // medio frame; 4096 (una página) cambiaba los canales del DSF
            for en in [30, 31, 40, 47, 60] {
                for parcial in [None, Some(1), Some(4096), Some(4097)] {
                    let l = Tropieza { datos: Cursor::new(bytes.clone()), lecturas: 0, en, parcial, siempre: false, tipo: ErrorKind::Other };
                    let (x, fin) = todo(&mut *abrir(tipo, Box::new(l)).unwrap().0);
                    assert_eq!(fin, Ok(()), "{tipo:?} lectura {en} {parcial:?}");
                    assert!(x == bien, "{tipo:?} lectura {en} {parcial:?}: cambió el audio");
                }
            }
        }
    }

    /// Si el almacenamiento se pierde, lo ya leído suena bien y termina con error (sin ciclos)
    #[test]
    fn un_error_de_lectura_permanente_entrega_lo_leido_y_termina() {
        for (bytes, tipo) in archivos() {
            let bien = todo(&mut *abrir(tipo, Box::new(Cursor::new(bytes.clone()))).unwrap().0).0;
            let l = Tropieza { datos: Cursor::new(bytes), lecturas: 0, en: 45, parcial: Some(4096), siempre: true, tipo: ErrorKind::Other };
            let (x, fin) = todo(&mut *abrir(tipo, Box::new(l)).unwrap().0);
            assert!(fin.is_err(), "{tipo:?}");
            assert!(!x.is_empty() && x.len() < bien.len() && x == bien[..x.len()], "{tipo:?}: {} de {}", x.len(), bien.len());
        }
    }
}

#[cfg(test)]
mod pruebas_dsf {
    use super::pruebas_hostiles::abrir_hostil;

    /// DSF corto (DSD64, 2 canales, 1/64 s, bloques de 4096) con lo que se quiera cambiar en la
    /// cabecera: (desplazamiento, bytes)
    pub fn dsf_con(cambios: &[(usize, Vec<u8>)]) -> Vec<u8> {
        let bits = [vec![false; 2_822_400 / 64], vec![true; 2_822_400 / 64]];
        let mut v = super::pruebas::dsf(2_822_400, &bits);
        for (pos, b) in cambios {
            v[*pos..pos + b.len()].copy_from_slice(b);
        }
        v
    }

    // Desplazamientos en la cabecera DSF de las pruebas (28 «DSD » + 52 «fmt » + «data»)
    pub const CANALES: usize = 28 + 24;
    pub const MUESTRAS: usize = 28 + 36;
    pub const BLOQUE: usize = 28 + 44;
    pub const TAM_DATA: usize = 80 + 4;

    #[test]
    fn bloque_de_512_mb_con_8_canales_da_error_sin_reservar_memoria() {
        let archivo = dsf_con(&[(CANALES, 8u32.to_le_bytes().to_vec()), (BLOQUE, (512u32 << 20).to_le_bytes().to_vec())]);
        let ((codigo, _), mayor) = crate::memoria_pruebas::mayor_reserva(|| abrir_hostil(&archivo, "dsf"));
        assert_eq!(codigo, Some("ARCHIVO_CORRUPTO"));
        // Antes se reservaban 4 GiB (512 MB × 8) para leer el primer grupo de bloques
        assert!(mayor < 16 << 20, "reservó {mayor} bytes");
    }

    #[test]
    fn bloque_cero_mayor_de_1_mib_o_grupo_mayor_de_8_mib() {
        for (bloque, canales) in [(0u32, 2u32), ((1 << 20) + 1, 2), (1 << 20, 8)] {
            let archivo = dsf_con(&[(CANALES, canales.to_le_bytes().to_vec()), (BLOQUE, bloque.to_le_bytes().to_vec())]);
            assert_eq!(abrir_hostil(&archivo, "dsf").0, Some("ARCHIVO_CORRUPTO"), "bloque {bloque}, {canales} canales");
        }
        // 1 MiB × 8 canales = 8 MiB: el límite justo
        let justo = dsf_con(&[(BLOQUE, (1u32 << 20).to_le_bytes().to_vec())]);
        assert_ne!(abrir_hostil(&justo, "dsf").0, Some("ARCHIVO_CORRUPTO"), "1 MiB por canal, 2 canales");
    }

    #[test]
    fn muestras_que_no_caben_en_el_bloque_data() {
        // El doble de muestras de las que hay en «data»
        let archivo = dsf_con(&[(MUESTRAS, (2 * 2_822_400u64 / 64 * 2).to_le_bytes().to_vec())]);
        assert_eq!(abrir_hostil(&archivo, "dsf").0, Some("ARCHIVO_CORRUPTO"));
        // Muestras que se desbordan al multiplicar por los canales
        let archivo = dsf_con(&[(MUESTRAS, u64::MAX.to_le_bytes().to_vec())]);
        assert_eq!(abrir_hostil(&archivo, "dsf").0, Some("ARCHIVO_CORRUPTO"));
        // Bloque data más corto que lo declarado (100 bytes de datos)
        let archivo = dsf_con(&[(TAM_DATA, 112u64.to_le_bytes().to_vec())]);
        assert_eq!(abrir_hostil(&archivo, "dsf").0, Some("ARCHIVO_CORRUPTO"));
        // El archivo bien hecho abre
        assert_eq!(abrir_hostil(&dsf_con(&[]), "dsf").0, None);
    }

    #[test]
    fn tam_dsd_mas_tam_fmt_que_se_desborda() {
        // tam_fmt (desplazamiento 32): 28 + (u64::MAX − 10) no cabe en u64
        let archivo = dsf_con(&[(32, (u64::MAX - 10).to_le_bytes().to_vec())]);
        assert_eq!(abrir_hostil(&archivo, "dsf").0, Some("ARCHIVO_CORRUPTO"));
    }
}

/// DSD ligero (0.20.0 #1): la etapa C diezma ×2
#[cfg(test)]
mod pruebas_ligero {
    use super::*;

    const LIGERO: OpcionesDsd = OpcionesDsd { ligero: true, en_f32: false };

    /// Respuesta en dB de un FIR a `hz` (a `fs`)
    fn db(h: &[f64], fs: f64, hz: f64) -> f64 {
        let w = 2.0 * std::f64::consts::PI * hz / fs;
        let (re, im) = h.iter().enumerate().fold((0.0, 0.0), |(x, y), (k, c)| (x + c * (w * k as f64).cos(), y - c * (w * k as f64).sin()));
        20.0 * (re * re + im * im).sqrt().max(1e-300).log10()
    }

    /// La banda de la etapa C que el diezmado ×2 pliega sobre 0–30 kHz (de fo − 30 kHz a fo,
    /// con fo la salida ligera): su atenuación es la del diseño (Kaiser, ≥ 110 dB)
    #[test]
    fn ligero_la_banda_que_se_pliega_esta_atenuada_110_db() {
        for f in [2_822_400u32, 5_644_800, 11_289_600, 22_579_200, 3_072_000, 6_144_000] {
            let p = plan_con(f, LIGERO).unwrap();
            let (fc, fo) = (p.frecuencia_c() as f64, p.salida as f64);
            assert_eq!(fo * 2.0, fc);
            let peor = (0..=3_000).map(|k| fo - 30_000.0 + 30_000.0 * k as f64 / 3_000.0)
                .map(|hz| (hz, db(&p.c, fc, hz))).fold((0.0, f64::MIN), |a, b| if b.1 > a.1 { b } else { a });
            println!("{}: C a {:.1} kHz; peor en la banda {:.1}–{:.1} kHz: {:.1} dB a {:.2} kHz",
                nombre_dsd(f), fc / 1000.0, (fo - 30_000.0) / 1000.0, fo / 1000.0, peor.1, peor.0 / 1000.0);
            assert!(peor.1 <= -ATENUACION_DB, "{}: {:.1} dB a {:.0} Hz", nombre_dsd(f), peor.1, peor.0);
        }
    }

    /// Decodifica todo (desde `buscar` si se pide); devuelve el PCM entrelazado y la descripción
    fn decodificar(bytes: &[u8], tipo: Tipo, opciones: OpcionesDsd, hilos: usize, buscar: Option<u64>) -> (Vec<f64>, Descripcion) {
        let (mut f, d) = abrir_con(tipo, Box::new(std::io::Cursor::new(bytes.to_vec())), opciones).unwrap();
        f.fijar_hilos(hilos);
        if let Some(k) = buscar {
            f.buscar(k).unwrap();
        }
        let (mut todo, mut v) = (Vec::new(), Vec::new());
        while f.siguiente(&mut v).unwrap() {
            todo.extend_from_slice(&v);
        }
        (todo, d)
    }

    /// Una de cada dos: el frame ligero k es exactamente el frame normal 2k (bit a bit), con 1 y
    /// 2 hilos, en DSF y DFF, en las dos familias
    #[test]
    fn ligero_es_una_de_cada_dos_muestras_de_la_normal() {
        for (f, tipo) in [(2_822_400u32, Tipo::Dsf), (5_644_800, Tipo::Dff), (11_289_600, Tipo::Dsf), (6_144_000, Tipo::Dsf), (3_072_000, Tipo::Dff)] {
            let bits = super::pruebas::senal(f, 0.12, [1_000.0, 3_000.0], 0.4);
            let bytes = if tipo == Tipo::Dsf { super::pruebas::dsf(f, &bits) } else { super::pruebas::dff(f, &bits) };
            let (normal, dn) = decodificar(&bytes, tipo, OpcionesDsd::default(), 1, None);
            let (ligero, dl) = decodificar(&bytes, tipo, LIGERO, 1, None);
            let (ligero2, _) = decodificar(&bytes, tipo, LIGERO, 2, None);
            let nombre = nombre_dsd(f);
            assert_eq!(dl.frecuencia * 2, dn.frecuencia, "{nombre}");
            assert!([176_400, 192_000].contains(&dl.frecuencia), "{nombre}: {}", dl.frecuencia);
            let (tn, tl) = (dn.duracion_frames.unwrap(), dl.duracion_frames.unwrap());
            assert_eq!(tl, tn.div_ceil(2), "{nombre}: frames declarados");
            assert_eq!(normal.len() as u64, tn * 2, "{nombre}");
            assert_eq!(ligero.len() as u64, tl * 2, "{nombre}");
            let esperado: Vec<f64> = normal.chunks_exact(2).step_by(2).flatten().copied().collect();
            assert!(ligero == esperado, "{nombre}: la salida ligera no es una de cada dos de la normal");
            assert!(ligero2 == ligero, "{nombre}: 2 hilos ≠ 1 hilo");
            assert!(dl.conversion.contains("DSD ligero") && !dn.conversion.contains("ligero"), "{}", dl.conversion);
        }
    }

    /// buscar(k) en el modo ligero da lo mismo que buscar(2k) en el normal tomando una de cada
    /// dos; el retardo exacto es la mitad (en frames de salida: el mismo tiempo) y se descartan
    /// los mismos frames de C
    #[test]
    fn ligero_buscar_y_retardo_coinciden_con_el_normal() {
        for f in [2_822_400u32, 5_644_800, 11_289_600, 3_072_000] {
            let (pn, pl) = (plan(f).unwrap(), plan_con(f, LIGERO).unwrap());
            assert!((pl.retardo_exacto() * 2.0 - pn.retardo_exacto()).abs() < 1e-12, "{}", nombre_dsd(f));
            assert_eq!(pl.retardo_c(), pn.retardo(), "{}", nombre_dsd(f));
            // En segundos, el residual del redondeo no cambia (en frames ligeros es la mitad)
            let residual_n = (pn.retardo() as f64 - pn.retardo_exacto()) / pn.salida as f64;
            let residual_l = (pl.retardo_c() as f64 / 2.0 - pl.retardo_exacto()) / pl.salida as f64;
            assert!((residual_n - residual_l).abs() < 1e-15, "{}", nombre_dsd(f));

            let bits = super::pruebas::senal(f, 0.15, [1_000.0, 700.0], 0.4);
            let bytes = super::pruebas::dsf(f, &bits);
            let (_, dl) = decodificar(&bytes, Tipo::Dsf, LIGERO, 1, None);
            let tl = dl.duracion_frames.unwrap();
            for k in [0u64, 1, 2, 777, 5_001, tl - 3, tl - 1, tl] {
                let (n, _) = decodificar(&bytes, Tipo::Dsf, OpcionesDsd::default(), 1, Some(2 * k));
                let (l, _) = decodificar(&bytes, Tipo::Dsf, LIGERO, 1, Some(k));
                let (l2, _) = decodificar(&bytes, Tipo::Dsf, LIGERO, 2, Some(k));
                let esperado: Vec<f64> = n.chunks_exact(2).step_by(2).flatten().copied().collect();
                assert_eq!(l.len() as u64, (tl - k) * 2, "{} k={k}", nombre_dsd(f));
                assert!(l == esperado, "{} buscar {k}: distinto del normal en {}", nombre_dsd(f), 2 * k);
                assert!(l2 == l, "{} buscar {k}: 2 hilos ≠ 1 hilo", nombre_dsd(f));
            }
        }
    }

    /// Amplitud del componente `hz` (a `fs`) en `y`
    fn componente(y: &[f64], fs: f64, hz: f64) -> f64 {
        let w = 2.0 * std::f64::consts::PI * hz / fs;
        let (mut s, mut c) = (0.0, 0.0);
        for (j, v) in y.iter().enumerate() {
            s += v * (w * j as f64).sin();
            c += v * (w * j as f64).cos();
        }
        2.0 * (s * s + c * c).sqrt() / y.len() as f64
    }

    /// Ruido ultrasónico de 100 a 170 kHz (un tono cada kHz, fases al azar, −22 dBFS en total)
    /// pasado por el modulador. Lo que el modo ligero pliega sobre 0–30 kHz es lo que la salida
    /// normal tiene de fo − 30 kHz a fo: se mide ahí, tono por tono (en la salida normal, sin el
    /// piso del modulador que hay debajo de 30 kHz), y también en la ligera, en la frecuencia a la
    /// que cae cada tono, contra la normal en esa misma frecuencia. Tiene que quedar ≥ 110 dB
    /// bajo el ruido que entra (la atenuación del diseño)
    #[test]
    fn ligero_ruido_ultrasonico_de_100_a_170_khz_no_se_pliega() {
        for f in [2_822_400u32, 5_644_800, 3_072_000] {
            let segundos = 0.25;
            let n = (f as f64 * segundos) as usize;
            let tonos: Vec<f64> = (100..=170).map(|k| k as f64 * 1_000.0).collect();
            let amp = 0.01;
            let mut azar = 0x2545_f491u32;
            let mut fases: Vec<(f64, f64, f64, f64)> = tonos.iter().map(|&hz| {
                azar ^= azar << 13; azar ^= azar >> 17; azar ^= azar << 5;
                let fase = azar as f64 / u32::MAX as f64 * 2.0 * std::f64::consts::PI;
                let w = 2.0 * std::f64::consts::PI * hz / f as f64;
                (fase.cos(), fase.sin(), w.cos(), w.sin())
            }).collect();
            let x: Vec<f64> = (0..n).map(|_| {
                let mut v = 0.0;
                for (c, s, cw, sw) in fases.iter_mut() {
                    v += amp * *s;
                    let (c2, s2) = (*c * *cw - *s * *sw, *s * *cw + *c * *sw);
                    *c = c2;
                    *s = s2;
                }
                v
            }).collect();
            let (bits, estado) = super::pruebas::modular_con_estado(&x);
            assert_eq!(estado.reinicios, 0, "el modulador se sobrecargó");
            let bytes = super::pruebas::dsf(f, &[bits.clone(), bits]);
            let izquierdo = |o: OpcionesDsd| -> (Vec<f64>, f64) {
                let (y, d) = decodificar(&bytes, Tipo::Dsf, o, 1, None);
                // Sin el arranque ni el final (los filtros llenándose)
                let y: Vec<f64> = y.chunks_exact(2).map(|fr| fr[0]).collect();
                let quitar = y.len() / 10;
                (y[quitar..y.len() - quitar].to_vec(), d.frecuencia as f64)
            };
            let ((normal, fc), (ligero, fo)) = (izquierdo(OpcionesDsd::default()), izquierdo(LIGERO));
            let (mut peor_fuente, mut peor_ligero) = (f64::MIN, f64::MIN);
            for &g in tonos.iter().filter(|&&g| g >= fo - 30_000.0 && g < fo) {
                let fuente = 20.0 * (componente(&normal, fc, g) / amp).log10();
                // En la ligera el tono g cae en fo − g; se descuenta lo que la normal ya tiene ahí
                let cae = fo - g;
                let (l, base) = (componente(&ligero, fo, cae), componente(&normal, fc, cae));
                let pliegue = 20.0 * ((l - base).abs().max(1e-30) / amp).log10();
                peor_fuente = peor_fuente.max(fuente);
                peor_ligero = peor_ligero.max(pliegue);
            }
            println!("{}: de 100–170 kHz a {amp} por tono: lo que se pliega {peor_fuente:.1} dB (salida normal en {:.1}–{:.1} kHz); \
                medido en la ligera {peor_ligero:.1} dB", nombre_dsd(f), (fo - 30_000.0) / 1000.0, fo / 1000.0);
            assert!(peor_fuente <= -ATENUACION_DB, "{}: se pliega a {peor_fuente:.1} dB", nombre_dsd(f));
            assert!(peor_ligero <= -ATENUACION_DB, "{}: en la ligera {peor_ligero:.1} dB", nombre_dsd(f));
        }
    }
}

/// DSD en f32 (0.20.0 #2): etapas B y C en f32
#[cfg(test)]
mod pruebas_f32 {
    use super::*;

    const F32: OpcionesDsd = OpcionesDsd { ligero: false, en_f32: true };

    /// El producto en f32 (NEON en ARM, ocho acumuladores en la PC) coincide con la suma directa
    /// en f64 para todos los largos (41, el de C, incluido)
    #[test]
    fn punto_f32_coincide_con_la_suma_directa() {
        let mut x = 0x9e37_79b9u32;
        let mut azar = || { x ^= x << 13; x ^= x >> 17; x ^= x << 5; (x as f64 / u32::MAX as f64 - 0.5) as f32 };
        for n in 1..=64 {
            let h: Vec<f32> = (0..n).map(|_| azar()).collect();
            let v: Vec<f32> = (0..n + 5).map(|_| azar()).collect();
            let directo: f64 = h.iter().zip(&v).map(|(a, b)| *a as f64 * *b as f64).sum();
            let p = punto_f32(&h, &v[..n]) as f64;
            assert!((p - directo).abs() < 1e-5, "n={n}: {p} ≠ {directo}");
        }
    }

    fn decodificar(bytes: &[u8], opciones: OpcionesDsd, hilos: usize, buscar: Option<u64>) -> Vec<f64> {
        let (mut f, _) = abrir_con(Tipo::Dsf, Box::new(std::io::Cursor::new(bytes.to_vec())), opciones).unwrap();
        f.fijar_hilos(hilos);
        if let Some(k) = buscar {
            f.buscar(k).unwrap();
        }
        let (mut todo, mut v) = (Vec::new(), Vec::new());
        while f.siguiente(&mut v).unwrap() {
            todo.extend_from_slice(&v);
        }
        todo
    }

    /// Diferencia (pico y RMS, en dBFS) entre f32 y f64 con un tono de 1 kHz a −6 y a −60 dBFS:
    /// bajo −130 dBFS en DSD64, DSD128 y DSD256 (también con DSD ligero)
    #[test]
    fn f32_difiere_de_f64_menos_de_130_dbfs() {
        let db = |x: f64| 20.0 * x.max(1e-300).log10();
        for f in [2_822_400u32, 5_644_800, 11_289_600] {
            for nivel in [-6.0f64, -60.0] {
                let amp = 10f64.powf(nivel / 20.0);
                let bits = super::pruebas::senal(f, 0.25, [1_000.0, 1_000.0], amp);
                let bytes = super::pruebas::dsf(f, &bits);
                for ligero in [false, true] {
                    let a = decodificar(&bytes, OpcionesDsd { ligero, en_f32: false }, 1, None);
                    let b = decodificar(&bytes, OpcionesDsd { ligero, en_f32: true }, 1, None);
                    assert_eq!(a.len(), b.len());
                    let pico = a.iter().zip(&b).map(|(x, y)| (x - y).abs()).fold(0.0, f64::max);
                    let rms = (a.iter().zip(&b).map(|(x, y)| (x - y) * (x - y)).sum::<f64>() / a.len() as f64).sqrt();
                    println!("{} a {nivel} dBFS{}: diferencia pico {:.1} dBFS, RMS {:.1} dBFS",
                        nombre_dsd(f), if ligero { " (ligero)" } else { "" }, db(pico), db(rms));
                    assert!(db(pico) < -130.0, "{} a {nivel} dBFS: pico {:.1} dBFS", nombre_dsd(f), db(pico));
                }
            }
        }
    }

    /// El silencio (0x69) sigue saliendo 0.0 exacto en f32 (también ligero y tras buscar)
    #[test]
    fn f32_silencio_es_cero_exacto() {
        for f in [2_822_400u32, 5_644_800, 11_289_600] {
            let n = (f as f64 * 0.1) as usize;
            // El modulador no da silencio digital: bits del byte 0x69 repetido (MSB primero)
            let bits: Vec<bool> = (0..n).map(|i| (SILENCIO_DSD >> (7 - i % 8)) & 1 == 1).collect();
            let bytes = super::pruebas::dsf(f, &[bits.clone(), bits]);
            for o in [F32, OpcionesDsd { ligero: true, en_f32: true }] {
                for buscar in [None, Some(1_000)] {
                    let y = decodificar(&bytes, o, 1, buscar);
                    assert!(!y.is_empty());
                    assert!(y.iter().all(|&x| x == 0.0 && x.is_sign_positive()), "{} {o:?}: no es 0.0", nombre_dsd(f));
                }
            }
        }
    }

    /// En f32, dos hilos dan lo mismo que uno y buscar da lo mismo que decodificar todo
    #[test]
    fn f32_hilos_y_buscar() {
        let f = 5_644_800u32;
        let bytes = super::pruebas::dsf(f, &super::pruebas::senal(f, 0.15, [1_000.0, 700.0], 0.4));
        let todo = decodificar(&bytes, F32, 1, None);
        assert!(decodificar(&bytes, F32, 2, None) == todo);
        let k = 20_000u64;
        let desde = decodificar(&bytes, F32, 2, Some(k));
        let resto = &todo[k as usize * 2..];
        let pico = desde.iter().zip(resto).map(|(a, b)| (a - b).abs()).fold(0.0, f64::max);
        assert_eq!(desde.len(), resto.len());
        // Tras buscar las colas arrancan de cero: la diferencia es la del redondeo de f32
        assert!(pico < 1e-6, "buscar en f32: {pico:e}");
    }
}
