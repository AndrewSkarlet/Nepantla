//! Medidas del audio completo (0.28.0): muestras recortadas, rango dinámico y energía. La sonoridad y el
//! pico real salen de `ebur128`. Todas se alimentan por trozos, con el audio entrelazado del decodificador.

// ---------- Muestras recortadas ----------

/// Seguidas a tope para contarlas: una sola muestra en el máximo es lo normal en un master a 0 dBFS
const SEGUIDAS_MIN: u64 = 3;

/// Muestras recortadas, sumando todos los canales:
/// - Entero (FLAC, ALAC, WAV…): las de cada tramo de 3 o más seguidas a tope, del mismo signo.
/// - Con pérdida o flotante: las que pasan de 0 dBFS, que se cortarían al darlas a la salida.
///
/// Un recorte hecho antes de bajar el volumen del master (a −0.3 dB, p. ej.) no se nota aquí.
pub struct Recorte {
    /// None = flotante
    tope: Option<f64>,
    /// Por canal: signo del tramo y cuántas lleva
    tramos: Vec<(bool, u64)>,
    total: u64,
}

impl Recorte {
    pub fn nuevo(bits_enteros: Option<u32>) -> Self {
        // El máximo positivo de n bits es 1 − 2^−(n−1)
        Self { tope: bits_enteros.map(|b| 1.0 - 1.5 / (1u64 << (b.clamp(2, 32) - 1)) as f64), tramos: Vec::new(), total: 0 }
    }

    pub fn agregar(&mut self, m: &[f64], canales: usize) {
        let Some(tope) = self.tope else {
            self.total += m.iter().filter(|x| x.abs() > 1.0).count() as u64;
            return;
        };
        self.tramos.resize(canales, (false, 0));
        for frame in m.chunks_exact(canales) {
            for (x, t) in frame.iter().zip(&mut self.tramos) {
                if x.abs() >= tope {
                    let positivo = *x > 0.0;
                    *t = if t.1 > 0 && t.0 == positivo { (positivo, t.1 + 1) } else { (positivo, 1) };
                    match t.1 {
                        SEGUIDAS_MIN => self.total += SEGUIDAS_MIN,
                        n if n > SEGUIDAS_MIN => self.total += 1,
                        _ => {}
                    }
                } else {
                    t.1 = 0;
                }
            }
        }
    }

    pub fn total(&self) -> u64 {
        self.total
    }
}

// ---------- Bits con música ----------

/// Cuántos de los bits que dice tener el archivo cambian de verdad. Un 24-bit hecho rellenando uno de 16 trae los últimos 8
/// siempre en cero, y aquí da 16. Solo para audio entero y sin pérdida.
pub struct BitsConMusica {
    bits: u32,
    /// Los que alguna vez no fueron cero
    vistos: i64,
}

impl BitsConMusica {
    /// None = no son enteros, y la cuenta no significa nada
    pub fn nuevo(bits_enteros: Option<u32>) -> Option<Self> {
        bits_enteros.filter(|b| (8..=32).contains(b)).map(|bits| Self { bits, vistos: 0 })
    }

    pub fn agregar(&mut self, m: &[f64]) {
        let escala = (1i64 << (self.bits - 1)) as f64;
        self.vistos = m.iter().fold(self.vistos, |v, x| v | (x * escala) as i64);
    }

    /// None = puro silencio
    pub fn terminar(&self) -> Option<u32> {
        (self.vistos != 0).then(|| self.bits - self.vistos.trailing_zeros().min(self.bits - 1))
    }
}

// ---------- Rango dinámico ----------

/// Bloques de 3 s, como el medidor DR
const BLOQUE_S: f64 = 3.0;

/// Rango dinámico en dB, con el método del medidor DR (el «DR12» de las fichas de discos): por canal, el
/// segundo pico más alto contra el nivel medio del 20 % de bloques de 3 s más fuertes; y la media de los canales.
pub struct RangoDinamico {
    frames_bloque: usize,
    llevan: usize,
    /// Por canal, del bloque en curso: suma de cuadrados y pico
    actual: Vec<(f64, f64)>,
    /// Por canal, de cada bloque: cuadrado del RMS (el de un seno a tope vale 1) y pico
    bloques: Vec<Vec<(f64, f64)>>,
}

impl RangoDinamico {
    pub fn nuevo(frecuencia: u32) -> Self {
        Self { frames_bloque: (frecuencia as f64 * BLOQUE_S) as usize, llevan: 0, actual: Vec::new(), bloques: Vec::new() }
    }

    pub fn agregar(&mut self, m: &[f64], canales: usize) {
        self.actual.resize(canales, (0.0, 0.0));
        self.bloques.resize(canales, Vec::new());
        for frame in m.chunks_exact(canales) {
            for (x, a) in frame.iter().zip(&mut self.actual) {
                a.0 += x * x;
                a.1 = a.1.max(x.abs());
            }
            self.llevan += 1;
            if self.llevan == self.frames_bloque {
                self.cerrar_bloque();
            }
        }
    }

    fn cerrar_bloque(&mut self) {
        for (a, b) in self.actual.iter_mut().zip(&mut self.bloques) {
            b.push((2.0 * a.0 / self.llevan as f64, a.1));
            *a = (0.0, 0.0);
        }
        self.llevan = 0;
    }

    /// None = silencio o menos de medio bloque
    pub fn terminar(mut self) -> Option<f64> {
        // Lo que sobra al final cuenta si es medio bloque o más: menos daría un nivel poco fiable
        if self.llevan * 2 >= self.frames_bloque {
            self.cerrar_bloque();
        }
        let por_canal: Vec<f64> = self.bloques.iter_mut().filter_map(|b| {
            b.sort_by(|x, y| y.0.total_cmp(&x.0));
            let fuertes = &b[..b.len().div_ceil(5)];
            let nivel = (fuertes.iter().map(|x| x.0).sum::<f64>() / fuertes.len().max(1) as f64).sqrt();
            let mut picos: Vec<f64> = b.iter().map(|x| x.1).collect();
            picos.sort_by(|x, y| y.total_cmp(x));
            let pico = *picos.get(1).or(picos.first())?;
            (nivel > 0.0 && pico > 0.0).then(|| 20.0 * (pico / nivel).log10())
        }).collect();
        (!por_canal.is_empty()).then(|| (por_canal.iter().sum::<f64>() / por_canal.len() as f64).max(0.0))
    }
}

// ---------- Energía ----------

/// Cuadros de ~23 ms para ver los golpes
const CUADRO_S: f64 = 0.0232;
/// Un cuadro por debajo de esto (dB) cuenta como silencio
const SUELO_DB: f64 = -60.0;

/// Pasabajos de un polo
#[derive(Clone, Copy)]
struct Polo { a: f64, y: f64 }

impl Polo {
    fn nuevo(corte_hz: f64, frecuencia: u32) -> Self {
        Self { a: 1.0 - (-2.0 * std::f64::consts::PI * corte_hz / frecuencia as f64).exp(), y: 0.0 }
    }
    fn pasar(&mut self, x: f64) -> f64 {
        self.y += self.a * (x - self.y);
        self.y
    }
}

/// Qué tan intensa se siente una canción, de 0 a 1. No es una norma: es una mezcla propia de lo fuerte que
/// suena (LUFS), de cuántos golpes tiene (lo que sube el nivel de un cuadro al siguiente en graves, medios y
/// agudos) y de lo brillante que es (cuánto hay sobre 2 kHz). Sirve para comparar canciones entre sí.
pub struct Energia {
    bajos: Polo,
    medios: Polo,
    /// Dos polos a 10 kHz: el ruido ultrasónico de DSD no es brillo
    agudos: [Polo; 2],
    frames_cuadro: usize,
    llevan: usize,
    cuadro: [f64; 3],
    previo: Option<[f64; 3]>,
    total: [f64; 3],
    subidas: f64,
    cuadros: u64,
}

impl Energia {
    pub fn nuevo(frecuencia: u32) -> Self {
        Self {
            bajos: Polo::nuevo(200.0, frecuencia), medios: Polo::nuevo(2_000.0, frecuencia), agudos: [Polo::nuevo(10_000.0, frecuencia); 2],
            frames_cuadro: ((frecuencia as f64 * CUADRO_S) as usize).max(1), llevan: 0, cuadro: [0.0; 3], previo: None, total: [0.0; 3],
            subidas: 0.0, cuadros: 0,
        }
    }

    pub fn agregar(&mut self, mono: &[f64]) {
        for &x in mono {
            let b = self.bajos.pasar(x);
            let m = self.medios.pasar(x);
            let a = self.agudos[0].pasar(x - m);
            let a = self.agudos[1].pasar(a);
            for (c, v) in self.cuadro.iter_mut().zip([b, m - b, a]) {
                *c += v * v;
            }
            self.llevan += 1;
            if self.llevan == self.frames_cuadro {
                self.cerrar_cuadro();
            }
        }
    }

    fn cerrar_cuadro(&mut self) {
        let n = self.llevan as f64;
        let db = self.cuadro.map(|c| (10.0 * (c / n).max(1e-12).log10()).max(SUELO_DB));
        for (t, c) in self.total.iter_mut().zip(&self.cuadro) {
            *t += c;
        }
        if let Some(p) = self.previo {
            self.subidas += db.iter().zip(&p).map(|(x, y)| (x - y).max(0.0)).sum::<f64>() / 3.0;
            self.cuadros += 1;
        }
        self.previo = Some(db);
        self.cuadro = [0.0; 3];
        self.llevan = 0;
    }

    /// None = silencio
    pub fn terminar(self, lufs: Option<f64>) -> Option<f64> {
        let suma: f64 = self.total.iter().sum();
        if self.cuadros == 0 || suma <= 0.0 {
            return None;
        }
        let entre = |x: f64, cero: f64, uno: f64| ((x - cero) / (uno - cero)).clamp(0.0, 1.0);
        let fuerza = entre(lufs?, -30.0, -6.0);
        let golpes = entre(self.subidas / self.cuadros as f64, 0.0, 1.5);
        let brillo = entre(10.0 * (self.total[2] / suma).max(1e-12).log10(), -30.0, -6.0);
        Some(0.45 * fuerza + 0.30 * golpes + 0.25 * brillo)
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    fn seno(n: usize, amplitud: f64, hz: f64) -> Vec<f64> {
        (0..n).map(|i| amplitud * (2.0 * std::f64::consts::PI * hz * i as f64 / 44_100.0).sin()).collect()
    }

    #[test]
    fn recorte_en_entero_cuenta_tramos_de_tres_o_mas() {
        let max = 32_767.0 / 32_768.0;
        let de = |m: &[f64], c: usize| { let mut r = Recorte::nuevo(Some(16)); r.agregar(m, c); r.total() };
        assert_eq!(de(&[0.0, max, 0.0, max, max, 0.0], 1), 0, "uno o dos a tope no es recorte");
        assert_eq!(de(&[0.0, max, max, max, max, 0.5, -1.0, -1.0, -1.0], 1), 7);
        assert_eq!(de(&[max, max, -1.0, -1.0], 1), 0, "cambia de signo: son dos tramos de dos");
        assert_eq!(de(&[max, 0.0, max, 0.0, max, 0.0], 2), 3, "por canal");
        assert_eq!(de(&[32_766.0 / 32_768.0; 8], 1), 0, "un paso por debajo del tope");
        // Partido en trozos da lo mismo
        let mut r = Recorte::nuevo(Some(16));
        for x in [max, max, max, max] { r.agregar(&[x], 1); }
        assert_eq!(r.total(), 4);
        // 24 bits: el tope de 16 no llega
        let mut r = Recorte::nuevo(Some(24));
        r.agregar(&[max; 6], 1);
        assert_eq!(r.total(), 0);
    }

    #[test]
    fn recorte_con_perdida_cuenta_lo_que_pasa_de_cero() {
        let mut r = Recorte::nuevo(None);
        r.agregar(&[1.0, 1.0, 1.0, 1.2, -1.01, 0.3], 2);
        assert_eq!(r.total(), 2);
    }

    #[test]
    fn rango_dinamico_del_medidor_dr() {
        let de = |m: &[f64]| { let mut r = RangoDinamico::nuevo(44_100); for t in m.chunks(4_096) { r.agregar(t, 1); } r.terminar() };
        // Un seno: el pico es su propio nivel (el RMS del medidor lleva √2)
        assert!(de(&seno(44_100 * 30, 0.5, 1_000.0)).unwrap() < 0.05);
        // El mismo con dos golpes a 1.0 en bloques distintos: 20·log10(1 / 0.1) = 20 dB
        let mut m = seno(44_100 * 30, 0.1, 1_000.0);
        m[50_000] = 1.0;
        m[44_100 * 10] = 1.0;
        assert!((de(&m).unwrap() - 20.0).abs() < 0.1, "{:?}", de(&m));
        // Con uno solo no: cuenta el segundo pico
        m[50_000] = 0.0;
        assert!(de(&m).unwrap() < 0.2);
        assert_eq!(de(&vec![0.0; 44_100 * 10]), None, "silencio");
        assert_eq!(de(&seno(10_000, 0.5, 1_000.0)), None, "muy corto");
    }

    #[test]
    fn energia_ordena_como_se_siente() {
        let de = |m: &[f64], lufs: f64| { let mut e = Energia::nuevo(44_100); e.agregar(m); e.terminar(Some(lufs)) };
        let n = 44_100 * 10;
        let suave = de(&seno(n, 0.05, 220.0), -29.0).unwrap();
        // Golpes de ruido cada medio segundo
        let mut semilla = 1u32;
        let ritmo: Vec<f64> = (0..n).map(|i| {
            semilla = semilla.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
            (semilla as f64 / u32::MAX as f64 - 0.5) * (-((i % 11_025) as f64) / 1_500.0).exp()
        }).collect();
        let ritmico = de(&ritmo, -14.0).unwrap();
        assert!(suave < 0.15 && ritmico > 0.5, "{suave} {ritmico}");
        assert!((0.0..=1.0).contains(&ritmico));
        assert!(de(&ritmo, -8.0).unwrap() > ritmico, "más fuerte, más energía");
        assert_eq!(de(&vec![0.0; n], -70.0), None);
        let mut e = Energia::nuevo(44_100);
        e.agregar(&ritmo);
        assert_eq!(e.terminar(None), None, "sin sonoridad no hay con qué compararla");
    }
}
