//! Lo que comparten la consola y el callback de Android. No depende de Android, para poder probarlo en la PC.

use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::Mutex;
use std::time::Instant;

use super::candado;
use super::mezclador::Mezclador;

/// Un callback puede llegar después de cerrar la salida, cuando el mezclador ya pasó a otra. Por eso va en un candado, y se
/// puede quitar: quien llegue tarde encuentra que no hay nada y entrega silencio
pub struct Datos {
    mezclador: Mutex<Option<Mezclador>>,
    fallo: AtomicBool,
}

impl Datos {
    pub fn nuevos(mezclador: Mezclador) -> Self {
        Self { mezclador: Mutex::new(Some(mezclador)), fallo: AtomicBool::new(false) }
    }

    /// Lo que pide Android, en estéreo. No espera nunca: mientras la salida suena, nadie más usa el candado
    pub fn llenar(&self, salida: &mut [f32]) {
        let frames = salida.len() / 2;
        // Un pánico no puede cruzar a C: silencio, y la consola lo dice
        let sono = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            let Ok(mut candado) = self.mezclador.try_lock() else { return false };
            let Some(m) = candado.as_mut().filter(|_| !self.fallo()) else { return false };
            let t = Instant::now();
            m.llenar(salida);
            if frames > 0 { m.anotar_carga(t.elapsed().as_secs_f64() * m.fs as f64 / frames as f64); }
            true
        }));
        if !matches!(sono, Ok(true)) { salida.fill(0.0); }
        if sono.is_err() { self.marcar_fallo(); }
    }

    pub fn fallo(&self) -> bool { self.fallo.load(Relaxed) }

    pub fn marcar_fallo(&self) { self.fallo.store(true, Relaxed); }

    /// El mezclador, con sus canciones, para otra salida. Si un callback lo está usando, espera a que termine
    pub fn quitar(&self) -> Option<Mezclador> { candado(&self.mezclador).take() }
}
