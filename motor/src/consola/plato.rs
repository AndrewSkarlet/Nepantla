//! Un plato: una canción que gira. Suelta, va a su velocidad; tocada, sigue a la mano, también hacia atrás.

use std::f64::consts::PI;
use std::sync::Arc;

use super::cancion::Cancion;
use super::filtros::{Bandas, Eco, Filtro, Frame, Suave};
use super::ritmo::Rejilla;

/// Lo más rápido que gira, a mano
const VELOCIDAD_MAX: f64 = 16.0;
/// Qué tan pegado va el disco a la mano (1/s). La pantalla avisa cada 8 a 16 ms: más duro, se oirían los escalones; más
/// flojo, llegaría tarde (así son unos 20 ms)
const MANO: f64 = 90.0;
/// Lo que tarda en tomar velocidad o en pararse
const MOTOR_MS: f64 = 25.0;
/// Por debajo de esto el sonido se apaga: una aguja quieta no suena
const CASI_QUIETO: f64 = 0.05;
/// Al saltar o cambiar de canción se baja y se sube en esto
const FUNDIDO_MS: f64 = 5.0;

// ---------- Leer la canción a cualquier velocidad ----------

/// Muestras a cada lado, y pasos de la tabla entre dos muestras
const LADO: usize = 16;
const PASOS: usize = 512;
/// Más rápido que esto el filtro ya no se ensancha: costaría demasiado, y solo pasa un instante en un scratch
const ENSANCHE_MAX: f64 = 4.0;

/// Sinc con ventana de Kaiser. Con ella, a 1× y sin fracción sale la muestra exacta
pub struct Tabla(Vec<f32>);

impl Tabla {
    pub fn nueva() -> Self {
        let bessel = |x: f64| {
            let (mut suma, mut t) = (1.0, 1.0);
            for k in 1..30 { t *= (x / 2.0 / k as f64).powi(2); suma += t; }
            suma
        };
        let beta = 8.0;
        Self((0..=LADO * PASOS + 1).map(|i| {
            let x = i as f64 / PASOS as f64;
            if i == 0 { return 1.0; }
            // En las muestras vecinas es cero de verdad, no casi
            if x >= LADO as f64 || i % PASOS == 0 { return 0.0; }
            ((PI * x).sin() / (PI * x) * bessel(beta * (1.0 - (x / LADO as f64).powi(2)).sqrt()) / bessel(beta)) as f32
        }).collect())
    }
    #[inline]
    fn en(&self, x: f64) -> f32 {
        let p = x.abs() * PASOS as f64;
        let i = p as usize;
        if i > LADO * PASOS { return 0.0; }
        self.0[i] + (self.0[i + 1] - self.0[i]) * (p - i as f64) as f32
    }
    /// El sonido en `pos`. Al ir rápido, el filtro baja para que los agudos no se doblen
    pub fn leer(&self, c: &Cancion, pos: f64, velocidad: f64) -> Frame {
        let r = velocidad.abs().clamp(1.0, ENSANCHE_MAX);
        let base = pos.floor();
        let f = pos - base;
        let lado = (LADO as f64 * r).ceil() as i64;
        let (mut izq, mut der) = (0f32, 0f32);
        for k in 1 - lado..=lado {
            let h = self.en((k as f64 - f) / r);
            if h != 0.0 {
                let (a, b) = c.frame(base as i64 + k);
                izq += a * h;
                der += b * h;
            }
        }
        [izq as f64 / r, der as f64 / r]
    }
}

// ---------- El plato ----------

pub struct Plato {
    pub cancion: Option<Arc<Cancion>>,
    /// Lo que entra cuando se apague lo que suena
    cambio: Option<Arc<Cancion>>,
    salto: Option<f64>,
    /// Un salto desde donde vaya, para que los golpes caigan juntos
    empujon: Option<f64>,
    pub rejilla: Option<Rejilla>,
    pub pos: f64,
    /// Frames de la canción por frame de salida
    pub giro: f64,
    pub sonando: bool,
    pub velocidad: f64,
    mano: Option<f64>,
    pub volumen: Suave,
    pub bandas: Bandas,
    pub filtro: Filtro,
    pub eco: Eco,
    fundido: f64,
    fs: f64,
}

impl Plato {
    pub fn nuevo(fs: f64) -> Self {
        Self {
            cancion: None, cambio: None, salto: None, empujon: None, rejilla: None, pos: 0.0, giro: 0.0, sonando: false, velocidad: 1.0, mano: None,
            volumen: Suave::nuevo(1.0, 5.0, fs), bandas: Bandas::nuevas(fs), filtro: Filtro::nuevo(fs), eco: Eco::nuevo(fs), fundido: 1.0, fs,
        }
    }

    /// Devuelve la que esperaba su turno y ya no va a sonar: aquí no se libera memoria
    pub fn cargar(&mut self, c: Arc<Cancion>) -> Option<Arc<Cancion>> {
        self.sonando = false;
        self.salto = None;
        self.empujon = None;
        self.rejilla = None;
        self.cambio.replace(c)
    }

    pub fn saltar(&mut self, segundos: f64) { self.salto = Some(segundos * self.fs); }

    pub fn empujar(&mut self, segundos: f64) { self.empujon = Some(segundos * self.fs); }

    /// Por qué golpe va, si gira sola: con la mano encima no lleva el ritmo
    #[inline]
    pub fn golpe(&self) -> Option<f64> {
        if !self.sonando || self.mano.is_some() || self.giro < 0.5 { return None; }
        self.rejilla.map(|r| r.golpe(self.pos / self.fs))
    }

    pub fn tocar(&mut self, tocado: bool) { self.mano = tocado.then_some(self.pos); }

    /// La mano movió el disco: `segundos` de canción, negativos hacia atrás
    pub fn girar(&mut self, segundos: f64) {
        let largo = self.largo();
        if let Some(m) = &mut self.mano { *m = (*m + segundos * self.fs).clamp(0.0, largo); }
    }

    pub fn largo(&self) -> f64 { self.cancion.as_ref().map_or(0.0, |c| c.frames() as f64) }

    /// El siguiente frame, después del volumen. La canción que se quita sale por `basura`
    #[inline]
    pub fn siguiente(&mut self, tabla: &Tabla, basura: &mut impl FnMut(Arc<Cancion>)) -> Frame {
        self.cambiar(basura);
        let seco = self.girar_y_leer(tabla);
        let v = self.volumen.siguiente();
        let x = self.bandas.pasar(seco.map(|x| x * self.fundido));
        self.filtro.pasar(x).map(|x| x * v)
    }

    fn cambiar(&mut self, basura: &mut impl FnMut(Arc<Cancion>)) {
        let paso = 1000.0 / (FUNDIDO_MS * self.fs);
        if self.cambio.is_none() && self.salto.is_none() && self.empujon.is_none() {
            self.fundido = (self.fundido + paso).min(1.0);
            return;
        }
        self.fundido -= paso;
        if self.fundido > 0.0 && self.giro != 0.0 { return; }
        self.fundido = 0.0;
        if let Some(nueva) = self.cambio.take() {
            if let Some(vieja) = self.cancion.replace(nueva) { basura(vieja); }
            (self.pos, self.giro) = (0.0, 0.0);
        }
        if let Some(d) = self.empujon.take() { self.pos = (self.pos + d).clamp(0.0, self.largo()); }
        if let Some(p) = self.salto.take() { self.pos = p.clamp(0.0, self.largo()); }
        if self.mano.is_some() { self.mano = Some(self.pos); }
    }

    #[inline]
    fn girar_y_leer(&mut self, tabla: &Tabla) -> Frame {
        let Some(c) = &self.cancion else { return [0.0; 2] };
        let largo = c.frames() as f64;
        match self.mano {
            Some(m) => {
                // Un resorte con el freno justo entre la mano y el disco
                let dt = 1.0 / self.fs;
                let fuerza = MANO * MANO * (m - self.pos) * dt - 2.0 * MANO * self.giro;
                self.giro = (self.giro + fuerza * dt).clamp(-VELOCIDAD_MAX, VELOCIDAD_MAX);
                if (m - self.pos).abs() < 1e-3 && self.giro.abs() < 1e-5 { self.giro = 0.0; }
            }
            None => {
                let meta = if self.sonando { self.velocidad } else { 0.0 };
                self.giro += (meta - self.giro) * (1000.0 / (MOTOR_MS * self.fs));
                if (meta - self.giro).abs() < 1e-5 { self.giro = meta; }
            }
        }
        if self.giro == 0.0 { return [0.0; 2]; }
        let x = tabla.leer(c, self.pos, self.giro);
        let g = (self.giro.abs() / CASI_QUIETO).min(1.0);
        self.pos += self.giro;
        if self.pos >= largo || self.pos < 0.0 {
            // Fin de la canción, o la mano llegó al principio
            if self.pos >= largo && self.mano.is_none() { self.sonando = false; }
            self.pos = self.pos.clamp(0.0, largo);
            self.giro = 0.0;
        }
        x.map(|x| x * g)
    }
}
