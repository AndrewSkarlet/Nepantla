//! Qué se está oyendo ahora. La sesión analiza lo que escribe, hasta 1 s antes de que suene; aquí se sabe cuánto falta para oír cada muestra.
//! Lo usan la vibración y los visualizadores.
//!
//! El callback solo apunta por dónde va: son atómicos, seguros en tiempo real.

use std::sync::atomic::{AtomicU64, Ordering::Relaxed};
use std::time::Instant;

/// Entre una entrega y otra se supone que la música avanza; pasado esto, que se detuvo
const SIN_ENTREGAS_US: u64 = 100_000;
const NO_SE_SABE: u64 = u64::MAX;

pub struct Reloj {
    inicio: Instant,
    /// Muestras entregadas a la salida, y cuándo
    entregadas: AtomicU64,
    cuando_us: AtomicU64,
    /// Lo de antes ya no se va a oír: hubo una pausa, una búsqueda o un corte
    vale_desde: AtomicU64,
    retraso_us: AtomicU64,
}

impl Reloj {
    pub fn nuevo() -> Self {
        Self {
            inicio: Instant::now(), entregadas: AtomicU64::new(0), cuando_us: AtomicU64::new(0),
            vale_desde: AtomicU64::new(0), retraso_us: AtomicU64::new(NO_SE_SABE),
        }
    }

    pub fn ahora_us(&self) -> u64 { self.inicio.elapsed().as_micros() as u64 }
    pub fn vale_desde(&self) -> u64 { self.vale_desde.load(Relaxed) }
    #[cfg(test)]
    pub fn entregadas(&self) -> u64 { self.entregadas.load(Relaxed) }
    #[cfg(test)]
    pub fn retraso_us(&self) -> u64 { self.retraso_us.load(Relaxed) }

    /// Una salida nueva cuenta desde cero. `retraso_ms`: el que se estima, hasta medirlo
    pub fn abrir(&self, retraso_ms: Option<f64>) {
        self.entregadas.store(0, Relaxed);
        self.vale_desde.store(0, Relaxed);
        self.retraso_us.store(retraso_ms.map_or(NO_SE_SABE, a_us), Relaxed);
    }

    /// Ya se entregó hasta la muestra `hasta`. `salto`: lo de antes no se oye (pausa, búsqueda o corte)
    pub fn entregado(&self, hasta: u64, salto: bool, ahora: u64) {
        if salto { self.vale_desde.store(hasta, Relaxed); }
        self.entregadas.store(hasta, Relaxed);
        self.cuando_us.store(ahora, Relaxed);
    }

    /// Cuánto falta para oír lo último que se le dio a Android, medido en `ahora`
    pub fn medir(&self, ms: f64, ahora: u64) {
        if !ms.is_finite() || !(0.0..=3_000.0).contains(&ms) { return; }
        // Desde la entrega ya se oyó un poco: el retraso se cuenta desde ella
        let nuevo = a_us(ms) + self.desde_la_entrega(ahora);
        let viejo = self.retraso_us.load(Relaxed);
        // Cada medida baila unos milisegundos; un cambio grande (otro dispositivo) entra de una vez
        let queda = if viejo == NO_SE_SABE || viejo.abs_diff(nuevo) > 40_000 { nuevo } else { (viejo * 3 + nuevo) / 4 };
        self.retraso_us.store(queda, Relaxed);
    }

    fn desde_la_entrega(&self, ahora: u64) -> u64 { ahora.saturating_sub(self.cuando_us.load(Relaxed)).min(SIN_ENTREGAS_US) }

    /// Cuántos ms faltan para oír la muestra `en` (izquierda y derecha cuentan aparte). Negativo: ya se oyó
    pub fn falta_ms(&self, en: u64, hz: u32, ahora: u64) -> f64 {
        let retraso = match self.retraso_us.load(Relaxed) { NO_SE_SABE => 0, r => r } as f64 / 1_000.0;
        let por_ms = hz as f64 * 2.0 / 1_000.0;
        (en as f64 - self.entregadas.load(Relaxed) as f64) / por_ms + retraso - self.desde_la_entrega(ahora) as f64 / 1_000.0
    }
}

fn a_us(ms: f64) -> u64 { if ms.is_finite() { (ms.max(0.0) * 1_000.0) as u64 } else { 0 } }
