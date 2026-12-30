//! Los DAC asíncronos llevan su propio reloj y dicen, por un extremo aparte, cuánta música quieren. Aquí se entiende ese número y se saca a qué ritmo mandarle.
//!
//! **Experimental: probado solo con un DAC simulado.** Los formatos (10.14 y 16.16) son los conocidos de USB; la norma (USB 2.0, 5.12.4.2) no se pudo abrir al
//! escribirlo, y hay aparatos que usan otro. Por eso no se confía en el largo: vale la lectura que quede cerca de la frecuencia de la canción.
//! Solo cambia cuántas muestras lleva cada paquete, nunca las muestras.

use std::time::{Duration, Instant};

/// Millonésimas de Hz: con menos, lo que se pierde al redondear se junta en unas horas
pub const MICRO: u64 = 1_000_000;
/// Lo más que se aparta una lectura creíble. Los formatos posibles se separan entre sí al menos el doble: nunca caben dos
const CREIBLE: f64 = 0.025;
/// Lo más que se le hace caso: un reloj de verdad se aparta unas centésimas de 1 %
const LIMITE: u64 = 200;
/// Cuánto pesa cada lectura. Hay 200 ms de música en camino, y corregir de golpe haría subir y bajar el ritmo sin asentarse
const SUAVE: i64 = 32;
/// Sin noticias por este tiempo, otra vez la frecuencia de la canción
const CADUCA: Duration = Duration::from_secs(2);

/// Lo que pide, en Hz. `por_segundo`: los paquetes de música. None = no dice nada creíble
pub fn interpretar(bytes: &[u8], hz: u32, por_segundo: u32) -> Option<f64> {
    if !(3..=4).contains(&bytes.len()) || hz == 0 { return None; }
    let v = bytes.iter().rev().fold(0u32, |n, b| n << 8 | *b as u32) as f64;
    // Muestras por milisegundo, por microtrama o por paquete
    [14, 16].into_iter().flat_map(|bajo| [1_000, 8_000, por_segundo].map(|n| v / (1u32 << bajo) as f64 * n as f64)).find(|x| (x / hz as f64 - 1.0).abs() <= CREIBLE)
}

pub struct Seguidor { hz: u32, por_segundo: u32, micro: u64, visto: Option<Instant>, pub leidos: u64, pub raros: u64 }

impl Seguidor {
    pub fn nuevo(hz: u32, por_segundo: u32) -> Self { Self { hz, por_segundo, micro: hz as u64 * MICRO, visto: None, leidos: 0, raros: 0 } }

    pub fn oir(&mut self, bytes: &[u8], ahora: Instant) {
        let Some(pide) = interpretar(bytes, self.hz, self.por_segundo) else { self.raros += 1; return };
        let justo = self.hz as u64 * MICRO;
        let nuevo = self.micro as i64 + ((pide * MICRO as f64) as i64 - self.micro as i64) / SUAVE;
        self.micro = (nuevo.max(0) as u64).clamp(justo - justo / LIMITE, justo + justo / LIMITE);
        self.visto = Some(ahora);
        self.leidos += 1;
    }

    /// A cuánto mandarle, en millonésimas de Hz
    pub fn ritmo(&mut self, ahora: Instant) -> u64 {
        if self.visto.is_some_and(|v| ahora.saturating_duration_since(v) > CADUCA) { self.visto = None; self.micro = self.hz as u64 * MICRO; }
        self.micro
    }

    /// Cuánto se aparta de la frecuencia de la canción, en partes por millón. None = no se le está haciendo caso
    pub fn ppm(&self) -> Option<f64> { self.visto.map(|_| (self.micro as f64 / (self.hz as u64 * MICRO) as f64 - 1.0) * 1e6) }
}

#[cfg(test)]
mod pruebas {
    use super::*;
    use crate::usb::exclusivo::Ritmo;

    fn dice(hz: f64, bajo: u32, por_segundo: f64, largo: usize) -> Vec<u8> { ((hz / por_segundo * (1u32 << bajo) as f64).round() as u32).to_le_bytes()[..largo].to_vec() }

    #[test]
    fn entiende_los_formatos_y_descarta_lo_demas() {
        for hz in [44_100u32, 48_000, 96_000, 192_000] {
            for (bajo, ps, largo) in [(14, 1_000.0, 3), (14, 1_000.0, 4), (16, 1_000.0, 4), (16, 8_000.0, 4)] {
                let x = interpretar(&dice(hz as f64 * 1.0003, bajo, ps, largo), hz, 8_000).unwrap();
                assert!((x / hz as f64 - 1.0003).abs() < 2e-5, "{hz} {bajo} {ps}: {x}");
            }
            for malo in [&[][..], &[0, 0, 0], &[0xFF; 4], &[1, 2], &[0; 8]] { assert_eq!(interpretar(malo, hz, 8_000), None); }
            assert_eq!(interpretar(&dice(hz as f64 * 1.05, 14, 1_000.0, 3), hz, 1_000), None);
        }
    }

    /// Tres horas con un DAC que mide su reloj y corrige según lo que le queda. Lo que se le manda llega 200 ms tarde
    fn tres_horas(hz: u32, ppm: f64, oye: bool) -> (f64, f64) {
        let (suyo, ini) = (hz as f64 * (1.0 + ppm / 1e6), Instant::now());
        let (mut s, mut r) = (Seguidor::nuevo(hz, 1_000), Ritmo::nuevo(hz, 1_000));
        let mut camino = std::collections::VecDeque::from(vec![hz / 1_000; 200]);
        let (mut lleva, mut peor) = (0f64, (0f64, 0f64));
        for ms in 0..3 * 3_600_000u64 {
            let ahora = ini + Duration::from_millis(ms);
            if ms % 8 == 0 && oye { s.oir(&dice(suyo - lleva * 0.5, 14, 1_000.0, 3), ahora); }
            // Cada tanto contesta basura, o se calla un rato
            if ms % 977 == 0 && oye { s.oir(&[0xFF; 3], ahora); }
            r.fijar(s.ritmo(ahora));
            camino.push_back(r.siguiente());
            lleva += camino.pop_front().unwrap() as f64 - suyo / 1_000.0;
            peor = (peor.0.min(lleva), peor.1.max(lleva));
        }
        peor
    }

    #[test]
    fn su_reserva_ni_se_vacia_ni_se_desborda() {
        for (hz, ppm) in [(44_100, 100.0), (48_000, -300.0), (96_000, 50.0)] {
            let (menos, mas) = tres_horas(hz, ppm, true);
            // Un milisegundo de música
            assert!(menos > -(hz as f64) / 1_000.0 && mas < hz as f64 / 1_000.0, "{hz} {ppm}: {menos} {mas}");
        }
        // Sin oírlo sí: por eso existe
        assert!(tres_horas(44_100, 100.0, false).0 < -1_000.0);
    }

    #[test]
    fn si_se_calla_o_exagera_no_se_le_sigue() {
        let ini = Instant::now();
        let mut s = Seguidor::nuevo(48_000, 1_000);
        for _ in 0..1_000 { s.oir(&dice(48_900.0, 14, 1_000.0, 3), ini); }
        assert_eq!(s.ritmo(ini + CADUCA), 48_240 * MICRO, "el límite es 0.5 %");
        assert_eq!((s.ritmo(ini + CADUCA + Duration::from_millis(1)), s.ppm()), (48_000 * MICRO, None));
    }
}
