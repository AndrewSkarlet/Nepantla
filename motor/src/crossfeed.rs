//! Crossfeed para audífonos (0.32.0): un poco de los graves de cada canal en el otro, como pasa con bocinas.
//!
//! Con audífonos cada oído oye solo su canal, y lo que viene cargado a un lado (discos viejos, sobre todo) cansa. En una
//! sala, el otro oído también lo oye: más bajo, sin agudos (la cabeza los tapa) y un poco después. La idea es la de
//! Bauer, la misma de bs2b; el código es nuestro.
//!
//! Se trabaja sobre la **diferencia** de los canales, L = (izq − der)/2: a cada canal se le quita 2 · `mezcla` · PB(L) y al otro se
//! le suma, con PB un paso bajo de primer orden en `CORTE_HZ`. Sale lo mismo que «directo + cruzado», pero:
//! - lo que es igual en los dos canales (la voz, el bajo) no se toca ni un bit;
//! - el paso bajo ya trae el retraso: 1/(2π·700 Hz) ≈ 0.23 ms, lo que tarda el sonido en rodear la cabeza.
//!
//! Va después del ecualizador y de la mezcla del crossfade, y antes del limitador. Apagado no hace nada: las muestras
//! pasan intactas. Encender, apagar o cambiar de nivel va con rampa de 30 ms.

/// Donde la cabeza empieza a tapar
const CORTE_HZ: f64 = 700.0;
const RAMPA_MS: f64 = 30.0;
/// Bajo esto, el filtro está en cero (sin números subnormales en silencio)
const UMBRAL_DESNORMAL: f64 = 1e-30;

/// Cuántos dB más bajo llegan los graves al otro oído: menos es más cruce
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Nivel {
    #[default]
    Apagado,
    Suave,
    Medio,
    Fuerte,
}

impl Nivel {
    /// El número de la app; uno desconocido es apagado
    pub fn desde(n: u32) -> Self {
        match n { 1 => Self::Suave, 2 => Self::Medio, 3 => Self::Fuerte, _ => Self::Apagado }
    }

    pub fn nombre(self) -> Option<&'static str> {
        match self { Self::Apagado => None, Self::Suave => Some("suave"), Self::Medio => Some("medio"), Self::Fuerte => Some("fuerte") }
    }

    fn separacion_db(self) -> Option<f64> {
        match self { Self::Apagado => None, Self::Suave => Some(9.5), Self::Medio => Some(6.0), Self::Fuerte => Some(4.5) }
    }

    /// Parte de los graves que pasa al otro lado. Directo y cruzado suman 1, y están a `separacion_db`
    fn mezcla(self) -> f64 {
        self.separacion_db().map_or(0.0, |db| { let r = 10f64.powf(-db / 20.0); r / (1.0 + r) })
    }
}

/// Vive con la salida: cruza de una pista a otra sin cortes
pub struct Crossfeed {
    alfa: f64,
    paso: f64,
    mezcla: f64,
    /// Estado del paso bajo de la diferencia
    grave: f64,
}

impl Crossfeed {
    pub fn nuevo(frecuencia: u32) -> Self {
        let fs = frecuencia as f64;
        Self { alfa: 1.0 - (-std::f64::consts::TAU * CORTE_HZ / fs).exp(), paso: 0.5 / (fs * RAMPA_MS / 1000.0), mezcla: 0.0, grave: 0.0 }
    }

    /// ¿Cambia el audio con ese nivel? También mientras se termina de apagar
    pub fn altera(&self, nivel: Nivel) -> bool { nivel != Nivel::Apagado || self.mezcla > 0.0 }

    /// Tras una búsqueda: lo de antes ya no sigue, y no hace falta rampa
    pub fn reiniciar(&mut self, nivel: Nivel) {
        self.grave = 0.0;
        self.mezcla = nivel.mezcla();
    }

    /// Estéreo entrelazado, en el lugar. false = no se tocó
    pub fn procesar(&mut self, nivel: Nivel, datos: &mut [f64]) -> bool {
        if !self.altera(nivel) {
            return false;
        }
        let meta = nivel.mezcla();
        for f in datos.chunks_exact_mut(2) {
            if self.mezcla != meta {
                self.mezcla = if self.mezcla < meta { (self.mezcla + self.paso).min(meta) } else { (self.mezcla - self.paso).max(meta) };
            }
            let lado = 0.5 * (f[0] - f[1]);
            self.grave += self.alfa * (lado - self.grave);
            let x = 2.0 * self.mezcla * self.grave;
            // En mono exacto no se suma nada, ni un cero que cambie un signo
            if x != 0.0 {
                f[0] -= x;
                f[1] += x;
            }
        }
        if self.grave.abs() < UMBRAL_DESNORMAL || self.mezcla == 0.0 {
            self.grave = 0.0;
        }
        true
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    const FS: u32 = 48_000;

    /// Un tono solo en el izquierdo: amplitud en cada lado, ya en régimen
    fn lados(nivel: Nivel, hz: f64) -> (f64, f64) {
        let mut c = Crossfeed::nuevo(FS);
        let mut d: Vec<f64> = (0..FS as usize).flat_map(|i| [0.5 * (std::f64::consts::TAU * hz * i as f64 / FS as f64).sin(), 0.0]).collect();
        assert!(c.procesar(nivel, &mut d));
        let rms = |k: usize| (d[FS as usize..].chunks_exact(2).map(|f| f[k] * f[k]).sum::<f64>() / (FS as f64 / 2.0)).sqrt() * 2f64.sqrt() / 0.5;
        (rms(0), rms(1))
    }

    #[test]
    fn los_graves_cruzan_y_los_agudos_no() {
        for nivel in [Nivel::Suave, Nivel::Medio, Nivel::Fuerte] {
            let (i, d) = lados(nivel, 40.0);
            let separacion = 20.0 * (i / d).log10();
            assert!((separacion - nivel.separacion_db().unwrap()).abs() < 0.1, "{nivel:?}: {separacion:.2} dB");
            assert!((i + d - 1.0).abs() < 0.01, "directo y cruzado suman lo de antes");
            let (i, d) = lados(nivel, 10_000.0);
            assert!((0.97..=1.03).contains(&i) && d < 0.04, "{nivel:?} a 10 kHz: {i:.3} y {d:.3}");
        }
    }

    /// Lo que está al centro no se toca ni un bit, y apagado no se toca nada
    #[test]
    fn el_centro_y_apagado_quedan_intactos() {
        let voz: Vec<f64> = (0..5_000).flat_map(|i| { let v = 0.7 * (i as f64 * 0.05).sin(); [v, v] }).collect();
        let mut d = voz.clone();
        assert!(Crossfeed::nuevo(FS).procesar(Nivel::Fuerte, &mut d));
        assert_eq!(d, voz);
        let estereo: Vec<f64> = (0..5_000).map(|i| 0.7 * (i as f64 * 0.05).sin()).collect();
        let mut d = estereo.clone();
        assert!(!Crossfeed::nuevo(FS).procesar(Nivel::Apagado, &mut d));
        assert_eq!(d, estereo);
    }

    /// Encender y apagar a media canción no hace un escalón, y al terminar de apagarse vuelve a ser exacto
    #[test]
    fn se_enciende_y_se_apaga_sin_clic() {
        let mut c = Crossfeed::nuevo(FS);
        let original: Vec<f64> = (0..30_000).flat_map(|i| [0.5 * (i as f64 * 0.01).sin(), 0.0]).collect();
        let mut d = original.clone();
        for (k, t) in d.chunks_mut(20_000).enumerate() {
            c.procesar([Nivel::Apagado, Nivel::Fuerte, Nivel::Apagado][k], t);
        }
        // El tono cambia como mucho 0.005 por muestra; el cruce, en 30 ms, casi nada
        for k in 0..2 {
            let salto = d.chunks_exact(2).map(|f| f[k]).collect::<Vec<_>>().windows(2).map(|w| (w[1] - w[0]).abs()).fold(0.0, f64::max);
            assert!(salto < 0.0055, "canal {k}: {salto}");
        }
        assert_eq!(d[..20_000], original[..20_000]);
        assert!(d[20_000..40_000] != original[20_000..40_000]);
        assert_eq!(d[40_000 + 4_000..], original[40_000 + 4_000..], "30 ms después ya es la original");
        assert!(!c.altera(Nivel::Apagado));
    }

    /// Suena igual a cualquier frecuencia de salida
    #[test]
    fn igual_a_cualquier_frecuencia() {
        for fs in [44_100u32, 96_000, 192_000, 384_000] {
            let mut c = Crossfeed::nuevo(fs);
            c.reiniciar(Nivel::Medio);
            let n = fs as usize / 2;
            let mut d: Vec<f64> = (0..n).flat_map(|i| [(std::f64::consts::TAU * 700.0 * i as f64 / fs as f64).sin(), 0.0]).collect();
            c.procesar(Nivel::Medio, &mut d);
            let der = d[n..].chunks_exact(2).map(|f| f[1].abs()).fold(0.0, f64::max);
            // En el corte, el paso bajo deja 1/√2
            assert!((der - Nivel::Medio.mezcla() / 2f64.sqrt()).abs() < 0.02, "{fs} Hz: {der:.4}");
        }
    }
}
