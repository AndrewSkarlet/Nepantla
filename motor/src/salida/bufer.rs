//! El búfer entre la sesión y el callback: audio en f64, y la única conversión al formato de salida.
//!
//! La sesión escribe f64 (`Escritor`) y el callback convierte al entregar (`Lector`), con los fundidos y el
//! dither ya hechos en f64. Antes se convertía al escribir: los fundidos del callback trabajaban sobre
//! enteros (a 16 bits, sin dither) y a 24 bits se redondeaba dos veces.
//!
//! El callback no sabe de pistas: el escritor deja una marca en la muestra donde cambia si el audio lleva
//! dither. Todo es SPSC y sin asignar memoria.

use ringbuf::traits::{Consumer, Observer, Producer, Split};
use ringbuf::{HeapCons, HeapProd, HeapRb};

use super::ruido::Ruido;
use super::MuestraSalida;

/// Desde la muestra `en` (contando todas las escritas), con dither o sin él
#[derive(Clone, Copy)]
struct Marca {
    en: u64,
    dither: bool,
}

/// Cambios que caben sin leer. Solo hay uno al encender o apagar el EQ, al mezclar o al cambiar de pista
const MARCAS: usize = 128;

/// Lo que debe salir en un tramo, resumido en un número: `hasta` es la muestra donde acaba. Sale de lo que se leyó del archivo, antes de que Core le haga
/// nada, y se compara con los bytes que se le dan al USB (`Comprobador`)
#[derive(Clone, Copy)]
struct Tramo {
    hasta: u64,
    suma: u64,
}

/// Muestras de cada tramo. Todos empiezan en un múltiplo suyo
pub const TRAMO: u64 = 1_024;

/// Cambia con cualquier muestra distinta, y también si cambian de orden
#[inline]
fn sumar(suma: u64, muestra: i32) -> u64 { (suma.rotate_left(5) ^ muestra as u32 as u64).wrapping_mul(0x9E37_79B9_7F4A_7C15) }

/// `frecuencia`: la de la salida (de ella sale el noise shaping)
pub fn crear(muestras: usize, frecuencia: u32) -> (Escritor, Lector) {
    let (audio_p, audio_c) = HeapRb::<f64>::new(muestras).split();
    let (marcas_p, marcas_c) = HeapRb::<Marca>::new(MARCAS).split();
    let (tramos_p, tramos_c) = HeapRb::<Tramo>::new(muestras / TRAMO as usize + 2).split();
    (Escritor { audio: audio_p, marcas: marcas_p, escritas: 0, dither: false, tramos: tramos_p, suma: 0, sumadas: 0 },
     Lector { audio: audio_c, marcas: marcas_c, leidas: 0, dither: false, ruido: Ruido::nuevo(frecuencia), volumen: 1.0, volumen_a: 1.0, volumen_paso: 1.0 / (frecuencia as f64 * 0.1),
         intacta: false, entrando: false, corrida: Corrida::Nada, comprobador: Comprobador { tramos: tramos_c, en: 0, suma: 0, sumadas: 0 } })
}

/// Lado de la sesión
pub struct Escritor {
    audio: HeapProd<f64>,
    marcas: HeapProd<Marca>,
    escritas: u64,
    dither: bool,
    tramos: HeapProd<Tramo>,
    /// El tramo que se está escribiendo: su suma, y cuántas muestras suyas la tienen
    suma: u64,
    sumadas: u64,
}

impl Escritor {
    pub fn occupied_len(&self) -> usize { self.audio.occupied_len() }
    pub fn vacant_len(&self) -> usize { self.audio.vacant_len() }
    /// Todas las que se han escrito
    pub fn escritas(&self) -> u64 { self.escritas }

    /// Escribe lo que quepa; devuelve cuántas muestras. `dither`: lo llevan si la salida baja de bits
    pub fn escribir(&mut self, datos: &[f64], dither: bool) -> usize { self.escribir_con(datos, dither, None) }

    /// `originales`: esas mismas muestras como venían en el archivo, en entero de 32 bits, para comprobar lo que salga
    pub fn escribir_con(&mut self, datos: &[f64], dither: bool, originales: Option<&[i32]>) -> usize {
        // La marca va antes que el audio: quien ve la muestra ya puede ver su marca. Si no cupiera, se
        // vuelve a intentar con lo siguiente que se escriba
        if dither != self.dither && !datos.is_empty() && self.marcas.try_push(Marca { en: self.escritas, dither }).is_ok() {
            self.dither = dither;
        }
        // El sitio libre solo puede crecer: cabrán justo estas. Su tramo va antes que ellas, por lo mismo que la marca
        let n = datos.len().min(self.audio.vacant_len());
        self.anotar(n, originales.filter(|o| o.len() == datos.len()));
        let n = self.audio.push_slice(&datos[..n]);
        self.escritas += n as u64;
        n
    }
}

impl Escritor {
    fn anotar(&mut self, n: usize, originales: Option<&[i32]>) {
        for k in 0..n {
            if let Some(o) = originales { (self.suma, self.sumadas) = (sumar(self.suma, o[k]), self.sumadas + 1); } else if self.sumadas == 0 {
                // Sin originales no hay nada que sumar: se salta al final del tramo
                return;
            }
            let hasta = self.escritas + k as u64 + 1;
            if hasta.is_multiple_of(TRAMO) {
                // Uno que no se pudo sumar entero no se comprueba
                if self.sumadas == TRAMO { let _ = self.tramos.try_push(Tramo { hasta, suma: self.suma }); }
                (self.suma, self.sumadas) = (0, 0);
            }
        }
    }
}

/// Lo que entregó el último callback, para saber qué muestras son los bytes que salen
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Corrida {
    Nada,
    /// Seguidas, desde el principio del destino: la primera (contando todas las escritas) y cuántas
    Una(u64, usize),
    /// Con un salto en medio, o a otro volumen a propósito: no se comprueba
    Varias,
}

/// Compara lo que se le da al USB con lo que se leyó del archivo
struct Comprobador {
    tramos: HeapCons<Tramo>,
    /// La muestra que toca, la suma de su tramo y cuántas lleva seguidas
    en: u64,
    suma: u64,
    sumadas: u64,
}

impl Comprobador {
    /// (iguales, distintas): solo de tramos enteros
    fn pasar(&mut self, desde: u64, muestras: impl Iterator<Item = i32>) -> (u64, u64) {
        // Hubo un salto: el tramo que iba se queda sin comprobar
        if desde != self.en { (self.en, self.suma, self.sumadas) = (desde, 0, 0); }
        let (mut iguales, mut distintas) = (0, 0);
        for m in muestras {
            self.suma = sumar(self.suma, m);
            self.sumadas += 1;
            self.en += 1;
            if self.en.is_multiple_of(TRAMO) {
                while self.tramos.try_peek().is_some_and(|t| t.hasta < self.en) { self.tramos.skip(1); }
                if let Some(t) = self.tramos.try_peek().copied().filter(|t| t.hasta == self.en) {
                    self.tramos.skip(1);
                    if self.sumadas == TRAMO { if t.suma == self.suma { iguales += TRAMO } else { distintas += TRAMO } }
                }
                (self.suma, self.sumadas) = (0, 0);
            }
        }
        (iguales, distintas)
    }
}

/// Lado del callback. Seguro para tiempo real
pub struct Lector {
    audio: HeapCons<f64>,
    marcas: HeapCons<Marca>,
    leidas: u64,
    dither: bool,
    ruido: Ruido,
    /// Volumen de Nepantla, solo en USB exclusivo (con Android lo pone Android): el de ahora y al que va, sin saltos. 1 = no toca nada
    volumen: f64,
    volumen_a: f64,
    /// Lo más que se mueve por muestra: de un extremo al otro en 50 ms
    volumen_paso: f64,
    /// BitPerfect: nada cambia las muestras, tampoco al entrar, al buscar o al pausar
    intacta: bool,
    /// Lo que sigue entra desde el silencio
    entrando: bool,
    corrida: Corrida,
    comprobador: Comprobador,
}

impl Lector {
    pub fn fijar_intacta(&mut self, si: bool) { self.intacta = si; }
    /// ¿Sale sin tocar? Si Nepantla tiene que bajar el volumen, no: entonces entra y sale poco a poco, como siempre
    pub fn exacta(&self) -> bool { self.intacta && self.volumen == 1.0 && self.volumen_a == 1.0 }

    /// Dónde cortar sin cambiar muestras y que se note lo menos posible, en los próximos `frames`: el pedacito que se mueve menos y, ahí, su frame más callado. Solo el
    /// frame más callado no basta: un grave fuerte también pasa por cero, y cortado ahí se oye
    pub fn mas_callado(&self, frames: usize) -> usize {
        const PEDAZO: usize = 32;
        let frames = frames.min(self.audio.occupied_len() / 2);
        let nivel = |i: usize| self.mirar(i * 2).abs().max(self.mirar(i * 2 + 1).abs());
        let mayor = |a: usize| (a..(a + PEDAZO).min(frames)).map(nivel).fold(0.0, f64::max);
        let Some((_, a)) = (0..frames).step_by(PEDAZO).map(|a| (mayor(a), a)).min_by(|x, y| x.0.total_cmp(&y.0)) else { return 0 };
        (a..(a + PEDAZO).min(frames)).min_by(|x, y| nivel(*x).total_cmp(&nivel(*y))).unwrap_or(0)
    }

    /// Antes de cada callback que se vaya a comprobar
    pub fn olvidar_corrida(&mut self) { self.corrida = Corrida::Nada; }

    /// Los bytes que se le van a dar al USB, con `ancho` por muestra: (iguales a las del archivo, distintas)
    pub fn comprobar(&mut self, bytes: &[u8], ancho: usize) -> (u64, u64) {
        let Corrida::Una(desde, n) = self.corrida else { return (0, 0) };
        self.comprobador.pasar(desde, bytes.chunks_exact(ancho).take(n).map(|b| {
            // Lo que no llega a 32 bits va arriba
            let mut x = [0u8; 4];
            x[4 - ancho..].copy_from_slice(b);
            i32::from_le_bytes(x)
        }))
    }

    pub fn occupied_len(&self) -> usize { self.audio.occupied_len() }
    /// Todas las que se han leído o saltado
    pub fn leidas(&self) -> u64 { self.leidas }

    pub fn fijar_volumen(&mut self, v: f64) { self.volumen_a = if v.is_finite() { v.clamp(0.0, 1.0) } else { 0.0 };
        // En BitPerfect, si no hay que bajar nada, entra tal cual
        if self.entrando && self.intacta && self.volumen_a == 1.0 { self.volumen = 1.0; }
        self.entrando = false;
    }
    /// Lo que sigue entra desde el silencio
    pub fn callar(&mut self) { (self.volumen, self.entrando) = (0.0, true); }

    #[inline]
    fn con_volumen(&mut self, g: f64) -> f64 {
        if self.volumen != self.volumen_a { self.volumen += (self.volumen_a - self.volumen).clamp(-self.volumen_paso, self.volumen_paso); }
        g * self.volumen
    }

    /// Tira `n` muestras; devuelve cuántas había
    pub fn saltar(&mut self, n: usize) -> usize {
        let n = self.audio.skip(n);
        self.leidas += n as u64;
        n
    }

    /// ¿La muestra que toca (`leidas`) lleva dither?
    #[inline]
    fn al_dia(&mut self) {
        while let Some(m) = self.marcas.try_peek().filter(|m| m.en <= self.leidas) {
            self.dither = m.dither;
            self.marcas.skip(1);
            self.ruido.olvidar();
        }
    }

    #[inline]
    fn convertir<T: MuestraSalida>(&mut self, v: f64, canal: usize, fundida: bool) -> T {
        // Un fundido cambia las muestras: también las de una pista que iba exacta
        if self.dither || fundida { T::con_dither(v, canal, &mut self.ruido) } else { T::desde_f64(v) }
    }

    /// Llena `destino` con lo que haya, multiplicado por `ganancia(frame)`; 1 = sin tocar. Devuelve las
    /// muestras copiadas
    pub fn entregar<T: MuestraSalida>(&mut self, destino: &mut [T], ganancia: impl Fn(usize) -> f64) -> usize {
        let mut tramo = [0f64; 256];
        let mut hechas = 0;
        let desde = self.leidas;
        let mut tocada = false;
        while hechas < destino.len() {
            let n = (destino.len() - hechas).min(tramo.len());
            let leidas = self.audio.pop_slice(&mut tramo[..n]);
            for (k, v) in tramo[..leidas].iter().enumerate() {
                self.al_dia();
                let g = self.con_volumen(ganancia((hechas + k) / 2));
                tocada |= g != 1.0;
                destino[hechas + k] = if g == 1.0 { self.convertir(*v, hechas + k, false) } else { self.convertir(*v * g, hechas + k, true) };
                self.leidas += 1;
            }
            hechas += leidas;
            if leidas < n {
                break;
            }
        }
        if hechas > 0 { self.corrida = if self.corrida == Corrida::Nada && !tocada { Corrida::Una(desde, hechas) } else { Corrida::Varias }; }
        hechas
    }

    /// Pasa de lo que toca a lo que está `distancia` muestras más adelante, cruzando a lo largo de `destino`,
    /// y sigue por allá: lo de en medio se tira. Tiene que haber `distancia + destino.len()` muestras
    pub fn cruzar<T: MuestraSalida>(&mut self, destino: &mut [T], distancia: usize, ganancia: impl Fn(usize) -> f64) {
        let frames = (destino.len() / 2).max(1) as f64;
        self.corrida = Corrida::Varias;
        for (i, d) in destino.iter_mut().enumerate() {
            let (vieja, nueva) = (self.mirar(i), self.mirar(distancia + i));
            let g = (i / 2 + 1) as f64 / frames;
            let v = self.con_volumen(ganancia(i / 2));
            *d = self.convertir((vieja * (1.0 - g) + nueva * g) * v, i, true);
        }
        self.saltar(distancia + destino.len());
    }

    #[inline]
    fn mirar(&self, i: usize) -> f64 {
        let (a, b) = self.audio.as_slices();
        a.get(i).or_else(|| b.get(i - a.len().min(i))).copied().unwrap_or(0.0)
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;
    use crate::salida::{F32Crudo, I24Empacado};

    const LSB: f64 = 1.0 / 32_768.0;

    /// Las marcas valen desde su muestra exacta, también si lo de en medio se salta
    #[test]
    fn el_dither_empieza_y_termina_en_su_muestra() {
        // Un cuarto de LSB: sin dither siempre redondea a 0; con dither, a veces no
        let (mut e, mut l) = crear(8_192, 48_000);
        for (n, dither) in [(1_001, false), (3_000, true), (999, false)] {
            assert_eq!(e.escribir(&vec![LSB / 4.0; n], dither), n);
        }
        let mut d = vec![9i16; 5_000];
        assert_eq!(l.entregar(&mut d, |_| 1.0), 5_000);
        assert!(d[..1_001].iter().all(|x| *x == 0));
        assert!(d[1_001..4_001].iter().filter(|x| **x != 0).count() > 300);
        assert!(d[4_001..].iter().all(|x| *x == 0));

        e.escribir(&[LSB / 4.0; 100], true);
        e.escribir(&[LSB / 4.0; 4_000], false);
        assert_eq!(l.saltar(150), 150);
        assert_eq!(l.entregar(&mut d, |_| 1.0), 3_950);
        assert!(d[..3_950].iter().all(|x| *x == 0), "la marca de lo saltado también cuenta");
    }

    /// Un fundido lleva dither aunque la pista vaya exacta: truncado, la distorsión se quedaba
    #[test]
    fn el_fundido_lleva_dither_y_lo_demas_sigue_exacto() {
        let (mut e, mut l) = crear(8_192, 48_000);
        e.escribir(&[LSB; 4_000], false);
        let mut d = vec![9i16; 4_000];
        l.entregar(&mut d, |i| if i < 1_000 { 0.3 } else { 1.0 });
        let media = d[..2_000].iter().map(|x| *x as f64).sum::<f64>() / 2_000.0;
        assert!((media - 0.3).abs() < 0.12, "media {media}: truncado sería 0");
        assert!(d[2_000..].iter().all(|x| *x == 1));
    }

    /// Una sola conversión a 24 bits: pasando por 32 se redondeaba dos veces, y este valor subía de más
    #[test]
    fn a_24_bits_se_redondea_una_vez() {
        let (mut e, mut l) = crear(8, 48_000);
        let v = (5.0 + 0.5 - 1e-4) / 8_388_608.0;
        e.escribir(&[v, v], false);
        let mut d = [I24Empacado([0; 3]); 2];
        l.entregar(&mut d, |_| 1.0);
        assert_eq!(d[0].valor(), 5);
        let dos_veces = ((crate::contratos::a_i32(v) as i64 + 0x80) >> 8) as i32;
        assert_eq!(dos_veces, 6, "así salía antes");
    }

    /// cargo test --release --lib costo_de_entregar -- --ignored --nocapture
    #[test]
    #[ignore]
    fn costo_de_entregar() {
        fn medir<T: MuestraSalida>(que: &str, dither: bool) {
            let (mut e, mut l) = crear(96_000, 48_000);
            let datos: Vec<f64> = (0..96_000).map(|i| 0.4 * (i as f64 * 0.01).sin()).collect();
            let mut d = [T::SILENCIO; 192];
            let mut t = std::time::Duration::ZERO;
            for _ in 0..100 {
                e.escribir(&datos, dither);
                let reloj = std::time::Instant::now();
                while l.entregar(std::hint::black_box(&mut d), |_| 1.0) > 0 {}
                t += reloj.elapsed();
            }
            println!("{que}: {:.0} ns por callback de 96 frames (2 ms); {:.2} ms por minuto de música", t.as_nanos() as f64 / 100.0 / 500.0, t.as_secs_f64() * 600.0);
        }
        medir::<i16>("16 bits con dither y noise shaping", true);
        medir::<i16>("16 bits exacto", false);
        medir::<I24Empacado>("24 bits con dither", true);
        medir::<I24Empacado>("24 bits exacto", false);
        medir::<F32Crudo>("float", false);
    }

    /// El cruce mira también lo que el búfer circular guarda dando la vuelta
    #[test]
    fn el_cruce_da_la_vuelta_al_bufer() {
        let (mut e, mut l) = crear(20, 48_000);
        e.escribir(&[0.0; 14], false);
        l.saltar(14);
        assert_eq!(e.escribir(&[[0.0; 10], [0.5; 10]].concat(), false), 20);
        let mut d = [0i32; 4];
        l.cruzar(&mut d, 10, |_| 1.0);
        assert_eq!(d, [1 << 29, 1 << 29, 1 << 30, 1 << 30]);
        assert_eq!(l.occupied_len(), 6);
    }
}
