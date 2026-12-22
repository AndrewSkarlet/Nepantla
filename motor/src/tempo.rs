//! Velocidad y tono (0.23.0) con Signalsmith Stretch (`terceros/signalsmith`), en f64.
//!
//! La etapa va después del remuestreo y antes del ecualizador: lo que se ecualiza es lo que se oye.
//! A velocidad 1 y tono 0 **no existe**: las muestras pasan tal cual (bit a bit).
//!
//! - Entra audio de la pista (f64 estéreo a la frecuencia de salida) y sale estirado. El retardo de la
//!   librería (120 ms) no se oye ni corre la posición: se le da el audio por adelantado.
//! - `anclas`: qué frame de la pista suena en cada frame de salida. Con eso la posición, el crossfade y
//!   las fronteras entre pistas siguen siendo exactos con la velocidad cambiando.
//! - Los cambios en vivo van con rampa. Al encenderse a media pista empieza a 1× (donde lo estirado y lo
//!   original son lo mismo), cruza y de ahí cambia; al volver a 1× cruza al original y la etapa se quita.

use std::collections::VecDeque;

/// Cómo empieza su línea en la lista de conversiones de la pista
pub const CONVERSION: &str = "Signalsmith Stretch 1.4.0";
pub const VELOCIDAD_MIN: f64 = 0.5;
pub const VELOCIDAD_MAX: f64 = 2.0;
pub const TONO_MAX: f64 = 12.0;
/// Hasta aquí el tono se mueve parejo; de aquí para arriba se conserva más el timbre (el valor del
/// ejemplo del autor)
const LIMITE_TIMBRE_HZ: f64 = 8_000.0;
/// Se trabaja de 10 en 10 ms
const BLOQUES_POR_SEGUNDO: usize = 100;
/// Lo más que cambian en un bloque: 0.05× y 1 semitono (de 1× a 1.5× en 100 ms)
const PASO_VELOCIDAD: f64 = 0.05;
const PASO_TONO: f64 = 1.0;
/// Al encenderse: el original solo, y luego el cruce con lo estirado
const ENTRADA_MS: usize = 100;
const CRUCE_MS: usize = 30;
/// Con la misma semilla, el mismo audio (la librería solo la usa por debajo de 0.5×)
const SEMILLA: std::ffi::c_long = 0x4e45;

mod ffi {
    use std::ffi::{c_int, c_long};
    #[repr(C)]
    pub struct Estirador { _privado: [u8; 0] }
    extern "C" {
        pub fn nepantla_st_nuevo(canales: c_int, frecuencia: f64, semilla: c_long) -> *mut Estirador;
        pub fn nepantla_st_borrar(e: *mut Estirador);
        pub fn nepantla_st_latencia_entrada(e: *const Estirador) -> c_int;
        pub fn nepantla_st_latencia_salida(e: *const Estirador) -> c_int;
        pub fn nepantla_st_tono(e: *mut Estirador, factor: f64, limite: f64) -> c_int;
        pub fn nepantla_st_largo_inicial(e: *const Estirador, velocidad: f64) -> c_int;
        pub fn nepantla_st_empezar(e: *mut Estirador, entrada: *const f64, frames: c_int) -> c_int;
        pub fn nepantla_st_procesar(e: *mut Estirador, entrada: *const f64, frames: c_int, salida: *mut f64, frames_salida: c_int) -> c_int;
    }
}

/// La librería, estéreo
struct Estirador(*mut ffi::Estirador);

// SAFETY: el objeto no comparte nada con otros ni guarda el hilo; solo lo usa quien lo tiene
unsafe impl Send for Estirador {}

impl Estirador {
    fn nuevo(fs: u32) -> Option<Self> {
        // SAFETY: devuelve un objeto nuevo o null
        let p = unsafe { ffi::nepantla_st_nuevo(2, fs as f64, SEMILLA) };
        (!p.is_null()).then_some(Self(p))
    }
    fn latencias(&self) -> (usize, usize) {
        // SAFETY: `self.0` es válido hasta el Drop
        unsafe { (ffi::nepantla_st_latencia_entrada(self.0).max(0) as usize, ffi::nepantla_st_latencia_salida(self.0).max(0) as usize) }
    }
    fn tono(&mut self, factor: f64, limite: f64) {
        // SAFETY: ídem
        unsafe { ffi::nepantla_st_tono(self.0, factor, limite); }
    }
    fn largo_inicial(&self, velocidad: f64) -> usize {
        // SAFETY: ídem
        unsafe { ffi::nepantla_st_largo_inicial(self.0, velocidad).max(1) as usize }
    }
    /// `entrada`: estéreo entrelazado
    fn empezar(&mut self, entrada: &[f64]) -> bool {
        // SAFETY: se leen `len / 2` frames de dos canales
        unsafe { ffi::nepantla_st_empezar(self.0, entrada.as_ptr(), (entrada.len() / 2) as i32) == 1 }
    }
    fn procesar(&mut self, entrada: &[f64], salida: &mut [f64]) -> bool {
        // SAFETY: se leen y escriben `len / 2` frames de dos canales; no se solapan (&, &mut)
        unsafe { ffi::nepantla_st_procesar(self.0, entrada.as_ptr(), (entrada.len() / 2) as i32, salida.as_mut_ptr(), (salida.len() / 2) as i32) == 1 }
    }
}

impl Drop for Estirador {
    fn drop(&mut self) {
        // SAFETY: lo creó `nuevo` y nadie más lo tiene
        unsafe { ffi::nepantla_st_borrar(self.0) }
    }
}

/// Lo que pide el usuario
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Ajuste {
    pub velocidad: f64,
    /// Semitonos
    pub tono: f64,
    /// false: el tono sube y baja con la velocidad, como un disco
    pub mantener_tono: bool,
}

impl Default for Ajuste {
    fn default() -> Self { Self { velocidad: 1.0, tono: 0.0, mantener_tono: true } }
}

impl Ajuste {
    /// Dentro de rango; lo que no sea un número se toma como «sin cambio»
    pub fn valido(velocidad: f64, tono: f64, mantener_tono: bool) -> Self {
        let n = |x: f64, si_no: f64| if x.is_finite() { x } else { si_no };
        // A centésimas: lo que llega de la app viene en float
        let r = |x: f64| (x * 100.0).round() / 100.0;
        Self { velocidad: r(n(velocidad, 1.0)).clamp(VELOCIDAD_MIN, VELOCIDAD_MAX), tono: r(n(tono, 0.0)).clamp(-TONO_MAX, TONO_MAX), mantener_tono }
    }
    /// Nada que hacer: la pista suena tal cual
    pub fn neutro(&self) -> bool { self.velocidad == 1.0 && self.tono == 0.0 }
    /// Semitonos de verdad (con el tono ligado a la velocidad, los suyos)
    fn semitonos(&self) -> f64 {
        self.tono + if self.mantener_tono { 0.0 } else { 12.0 * self.velocidad.log2() }
    }
    pub fn describir(&self) -> String {
        let mut v = Vec::new();
        if self.velocidad != 1.0 { v.push(format!("velocidad {}×", self.velocidad)); }
        if self.tono != 0.0 { v.push(format!("tono {:+} semitonos", self.tono).replace('-', "−")); }
        if self.velocidad != 1.0 && !self.mantener_tono { v.push("el tono sigue a la velocidad".into()); }
        if v.is_empty() { "velocidad y tono normales".into() } else { v.join(", ") }
    }
}

/// Desde el frame de salida `salida` suena el frame `pista` de `token`, avanzando a `velocidad`
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Ancla {
    pub salida: u64,
    pub token: u64,
    pub pista: f64,
    pub velocidad: f64,
}

#[derive(Clone, Copy, Debug, PartialEq)]
enum Fase {
    /// Falta audio para empezar. `seco`: a media pista, entra cruzando desde el original
    Empezando { seco: bool },
    /// Frames de salida que lleva la entrada desde el original
    Entrando(usize),
    Activa,
    /// Frames del cruce hacia el original
    Saliendo(usize),
    /// Ya es el original: la etapa sobra
    Fuera,
}

/// Una pista (o varias seguidas, sin corte) estirada
pub struct Tempo {
    st: Estirador,
    fs: u32,
    bloque: usize,
    latencia_entrada: usize,
    latencia_salida: usize,
    fase: Fase,
    velocidad: f64,
    semitonos: f64,
    tono_puesto: (f64, bool),
    /// Audio de la pista desde el frame `base` (cuenta seguida, sin importar las fronteras)
    entrada: Vec<f64>,
    base: u64,
    /// Hasta dónde se le dio a la librería
    dados: u64,
    /// Frame de la pista (en esa cuenta) que toca producir
    pos: f64,
    /// Producido y no leído; `producidos` y `leidos` en frames
    cola: VecDeque<f64>,
    producidos: u64,
    leidos: u64,
    anclas: VecDeque<Ancla>,
    /// Dónde empieza cada pista: (frame de la cuenta, token, frame suyo)
    pistas: VecDeque<(u64, u64, f64)>,
}

impl Tempo {
    /// `seco`: ya sonaba el original y se entra sin que se note; si no, empieza ya con el ajuste.
    /// `pista`: el frame de `token` que llega primero
    pub fn nuevo(fs: u32, ajuste: Ajuste, seco: bool, token: u64, pista: f64) -> Option<Self> {
        let st = Estirador::nuevo(fs)?;
        let (latencia_entrada, latencia_salida) = st.latencias();
        let (velocidad, semitonos) = if seco { (1.0, 0.0) } else { (ajuste.velocidad, ajuste.semitonos()) };
        Some(Self {
            st, fs, bloque: (fs as usize / BLOQUES_POR_SEGUNDO).max(1), latencia_entrada, latencia_salida,
            fase: Fase::Empezando { seco }, velocidad, semitonos, tono_puesto: (f64::NAN, true),
            entrada: Vec::new(), base: 0, dados: 0, pos: 0.0, cola: VecDeque::new(), producidos: 0, leidos: 0,
            anclas: VecDeque::new(), pistas: VecDeque::from([(0, token, pista)]),
        })
    }

    fn recibidos(&self) -> u64 { self.base + (self.entrada.len() / 2) as u64 }

    /// Otra pista desde su principio (gapless), cuando entren los `faltan` frames que aún son de la
    /// anterior (los que guarda el remuestreador)
    pub fn nueva_pista(&mut self, token: u64, faltan: u64) {
        self.pistas.push_back((self.recibidos() + faltan, token, 0.0));
    }

    /// Frames de la pista que ya entraron y todavía no se leen
    pub fn en_camino(&self) -> u64 {
        let en_cola = match self.anclas.iter().rev().find(|a| a.salida <= self.leidos) {
            Some(_) => (self.cola.len() / 2) as f64 * self.velocidad,
            None => 0.0,
        };
        (self.recibidos() as f64 - self.pos + en_cola).max(0.0).round() as u64
    }

    /// La búsqueda cayó `frames` más allá de lo que se pidió
    pub fn corregir(&mut self, frames: f64) {
        for p in self.pistas.iter_mut() { p.2 += frames; }
        for a in self.anclas.iter_mut() { a.pista += frames; }
    }

    /// Búsqueda: lo de antes ya no sigue
    pub fn reiniciar(&mut self, ajuste: Ajuste, token: u64, pista: f64) {
        let desde = self.recibidos();
        self.entrada.clear();
        (self.base, self.dados, self.pos) = (desde, desde, desde as f64);
        self.cola.clear();
        self.leidos = self.producidos;
        self.anclas.clear();
        self.pistas = VecDeque::from([(desde, token, pista)]);
        self.fase = Fase::Empezando { seco: false };
        (self.velocidad, self.semitonos) = (ajuste.velocidad, ajuste.semitonos());
    }

    /// La etapa ya no hace nada: se puede quitar (después de leer lo que quede)
    pub fn fuera(&self) -> bool { self.fase == Fase::Fuera && self.cola.is_empty() }

    /// Frames de salida que faltan por salir de lo que ya entró, a la velocidad de ahora
    pub fn pendientes(&self) -> u64 {
        (self.cola.len() / 2) as u64 + ((self.recibidos() as f64 - self.pos).max(0.0) / self.velocidad).round() as u64
    }

    pub fn velocidad(&self) -> f64 { self.velocidad }

    /// Cuántos frames hay listos para leer
    pub fn listos(&self) -> usize { self.cola.len() / 2 }

    /// El frame de la pista que suena en el próximo frame que se lea: (token, frame)
    pub fn posicion(&self) -> (u64, f64) {
        match self.anclas.iter().rev().find(|a| a.salida <= self.leidos) {
            Some(a) => (a.token, a.pista + (self.leidos - a.salida) as f64 * a.velocidad),
            None => self.lugar(self.pos),
        }
    }

    /// De la cuenta seguida a (token, frame de la pista)
    fn lugar(&self, pos: f64) -> (u64, f64) {
        let (desde, token, pista) = *self.pistas.iter().rev().find(|p| p.0 as f64 <= pos + 1e-6).unwrap_or(&self.pistas[0]);
        (token, pista + pos - desde as f64)
    }

    fn anclar(&mut self, salida: u64, token: u64, pista: f64, velocidad: f64) {
        if let Some(a) = self.anclas.back() {
            // Sigue igual que venía: no hace falta otra
            if a.token == token && a.velocidad == velocidad && (a.pista + (salida - a.salida) as f64 * velocidad - pista).abs() < 1e-3 {
                return;
            }
        }
        self.anclas.push_back(Ancla { salida, token, pista, velocidad });
    }

    /// Entra audio de la pista; lo estirado queda listo para `leer`
    pub fn dar(&mut self, datos: &[f64], ajuste: Ajuste) {
        self.entrada.extend_from_slice(datos);
        while self.un_bloque(ajuste, None) {}
        self.recortar();
    }

    /// No llega más audio: sale todo lo que falta, hasta el último frame de la pista
    pub fn vaciar(&mut self, ajuste: Ajuste) {
        let fin = self.recibidos();
        let relleno = self.latencia_entrada + (self.latencia_salida as f64 * VELOCIDAD_MAX) as usize + 2 * self.bloque * 2;
        self.entrada.resize(self.entrada.len() + relleno * 2, 0.0);
        while (self.pos as u64) < fin && self.un_bloque(ajuste, Some(fin)) {}
        // El silencio que se agregó no es de la pista
        let (token, pista) = self.lugar(fin as f64);
        self.entrada.clear();
        (self.base, self.dados, self.pos) = (fin, fin, fin as f64);
        self.pistas = VecDeque::from([(fin, token, pista)]);
        if self.fase != Fase::Fuera { self.fase = Fase::Empezando { seco: false }; }
    }

    /// Saca hasta `frames` frames y las anclas que caen en ellos (contadas desde el primero que sale)
    pub fn leer(&mut self, frames: usize, a: &mut Vec<f64>, mut ancla: impl FnMut(Ancla)) {
        let n = frames.min(self.cola.len() / 2);
        a.extend(self.cola.drain(..n * 2));
        for x in self.anclas.iter().filter(|x| x.salida >= self.leidos && x.salida < self.leidos + n as u64) {
            ancla(Ancla { salida: x.salida - self.leidos, ..*x });
        }
        self.leidos += n as u64;
        while self.anclas.len() > 1 && self.anclas[1].salida <= self.leidos { self.anclas.pop_front(); }
    }

    /// Lo que ya no hace falta: antes de lo que toca producir (el original se guarda por si se vuelve a él)
    fn recortar(&mut self) {
        let hasta = (self.pos.floor().max(0.0) as u64).min(self.dados);
        let sobran = hasta.saturating_sub(self.base + 1) as usize;
        if sobran >= self.fs as usize / 4 {
            self.entrada.drain(..sobran * 2);
            self.base += sobran as u64;
        }
        while self.pistas.len() > 1 && (self.pistas[1].0 as f64) <= self.pos { self.pistas.pop_front(); }
    }

    fn original(&self, desde: u64, frames: usize) -> &[f64] {
        let i = (desde - self.base) as usize * 2;
        &self.entrada[i..i + frames * 2]
    }

    fn poner_tono(&mut self, ajuste: Ajuste) {
        let nuevo = (self.semitonos, ajuste.mantener_tono);
        if self.tono_puesto != nuevo {
            self.tono_puesto = nuevo;
            // Con el tono ligado a la velocidad se mueve todo parejo, como un disco
            let limite = if ajuste.mantener_tono && self.semitonos != 0.0 { LIMITE_TIMBRE_HZ / self.fs as f64 } else { 0.0 };
            self.st.tono((self.semitonos / 12.0).exp2(), limite);
        }
    }

    /// Produce un bloque si hay audio para ello. `fin`: el último frame de la pista (al vaciar)
    fn un_bloque(&mut self, ajuste: Ajuste, fin: Option<u64>) -> bool {
        if let Fase::Empezando { seco } = self.fase {
            let largo = self.st.largo_inicial(self.velocidad) as u64;
            if self.recibidos() < self.dados + largo {
                return false;
            }
            self.poner_tono(ajuste);
            let i = (self.dados - self.base) as usize * 2;
            if !self.st.empezar(&self.entrada[i..i + largo as usize * 2]) {
                self.fase = Fase::Fuera;
                return true;
            }
            self.dados += largo;
            self.fase = if seco { Fase::Entrando(0) } else { Fase::Activa };
        }
        if self.fase == Fase::Fuera {
            // El original, tal cual
            let desde = self.pos.round() as u64;
            let hasta = fin.unwrap_or(u64::MAX).min(self.recibidos());
            if hasta <= desde { return false; }
            let datos = self.original(desde, (hasta - desde) as usize).to_vec();
            self.emitir(&datos, 1.0, desde as f64);
            self.pos = hasta as f64;
            self.dados = self.dados.max(hasta);
            return true;
        }
        // La velocidad y el tono se acercan a lo pedido; al entrar y al salir se quedan en 1× y 0
        let (v, t) = match self.fase {
            Fase::Activa => (ajuste.velocidad, ajuste.semitonos()),
            _ => (1.0, 0.0),
        };
        let velocidad = self.velocidad + (v - self.velocidad).clamp(-PASO_VELOCIDAD, PASO_VELOCIDAD);
        let velocidad = if (velocidad - v).abs() < 1e-9 { v } else { velocidad };
        let mut frames = self.bloque;
        if let Some(f) = fin { frames = frames.min(((f as f64 - self.pos) / velocidad).round().max(1.0) as usize); }
        let hasta = self.pos + frames as f64 * velocidad;
        // Lo que la librería necesita tener para que la posición siga exacta
        let falta = ((hasta + self.latencia_entrada as f64 + self.latencia_salida as f64 * velocidad).round() as u64).saturating_sub(self.dados) as usize;
        if self.recibidos() < self.dados + falta as u64 {
            return false;
        }
        self.velocidad = velocidad;
        self.semitonos += (t - self.semitonos).clamp(-PASO_TONO, PASO_TONO);
        self.poner_tono(ajuste);
        let mut sale = vec![0.0; frames * 2];
        let i = (self.dados - self.base) as usize * 2;
        if !self.st.procesar(&self.entrada[i..i + falta * 2], &mut sale) {
            self.fase = Fase::Fuera;
            return true;
        }
        self.dados += falta as u64;
        let ms = |x: usize| self.fs as usize * x / 1000;
        match self.fase {
            Fase::Entrando(n) => {
                // A 1× y sin tono lo estirado es lo mismo que el original: un cruce lineal
                let seco = self.original(self.pos.round() as u64, frames);
                for (k, (x, o)) in sale.chunks_exact_mut(2).zip(seco.chunks_exact(2)).enumerate() {
                    let g = ((n + k) as f64 - ms(ENTRADA_MS) as f64).max(0.0) / ms(CRUCE_MS) as f64;
                    let g = g.min(1.0);
                    x[0] = o[0] + (x[0] - o[0]) * g;
                    x[1] = o[1] + (x[1] - o[1]) * g;
                }
                let n = n + frames;
                self.fase = if n >= ms(ENTRADA_MS) + ms(CRUCE_MS) { Fase::Activa } else { Fase::Entrando(n) };
            }
            Fase::Activa if ajuste.neutro() && self.velocidad == 1.0 && self.semitonos == 0.0 => {
                // Ya va a 1×: desde aquí, al original (al frame entero más cercano)
                self.emitir(&sale, velocidad, self.pos);
                self.pos = hasta.round();
                self.fase = Fase::Saliendo(0);
                return true;
            }
            Fase::Saliendo(n) => {
                // Las fases de lo estirado ya no son las del original: potencia constante
                let seco = self.original(self.pos.round() as u64, frames);
                for (k, (x, o)) in sale.chunks_exact_mut(2).zip(seco.chunks_exact(2)).enumerate() {
                    let (s, c) = (((n + k) as f64 / ms(CRUCE_MS) as f64).min(1.0) * std::f64::consts::FRAC_PI_2).sin_cos();
                    let c = if n + k >= ms(CRUCE_MS) { 0.0 } else { c };
                    x[0] = o[0] * s + x[0] * c;
                    x[1] = o[1] * s + x[1] * c;
                }
                let n = n + frames;
                self.fase = if n >= ms(CRUCE_MS) { Fase::Fuera } else { Fase::Saliendo(n) };
            }
            _ => {}
        }
        self.emitir(&sale, velocidad, self.pos);
        self.pos = hasta;
        true
    }

    /// Un bloque a la cola, con sus anclas (y la de la pista nueva, si empieza dentro)
    fn emitir(&mut self, datos: &[f64], velocidad: f64, pos: f64) {
        let frames = (datos.len() / 2) as u64;
        let (token, pista) = self.lugar(pos);
        self.anclar(self.producidos, token, pista, velocidad);
        let hasta = pos + frames as f64 * velocidad;
        let dentro: Vec<(u64, u64, f64)> = self.pistas.iter().copied().filter(|p| p.0 as f64 > pos + 1e-6 && (p.0 as f64) < hasta).collect();
        for (desde, token, pista) in dentro {
            let k = ((desde as f64 - pos) / velocidad).ceil();
            self.anclar(self.producidos + k as u64, token, pista + (pos + k * velocidad - desde as f64), velocidad);
        }
        self.cola.extend(datos);
        self.producidos += frames;
    }
}

#[cfg(test)]
mod pruebas {
    /// La versión que dicen los informes es la que se compila (la etiqueta 1.4.0 lleva {1, 3, 2} dentro)
    #[test]
    fn la_version_es_la_del_archivo_copiado() {
        let dir = concat!(env!("CARGO_MANIFEST_DIR"), "/terceros/signalsmith/");
        let version = super::CONVERSION.rsplit(' ').next().unwrap();
        let leeme = std::fs::read_to_string(format!("{dir}LEEME.md")).unwrap();
        assert!(leeme.contains(&format!("| `signalsmith-stretch.h` | {version} |")), "{version}");
        // Si se copia otra, hay que cambiar las tres cosas
        let h = std::fs::read(format!("{dir}signalsmith-stretch.h")).unwrap();
        let suma = h.iter().filter(|b| **b != b'\r').fold(0xcbf2_9ce4_8422_2325u64, |s, b| (s ^ *b as u64).wrapping_mul(0x100_0000_01b3));
        assert_eq!((version, suma), ("1.4.0", 16_283_099_863_943_012_378));
    }

    use super::*;

    const FS: u32 = 48_000;

    fn seno(hz: f64, frames: usize) -> Vec<f64> {
        (0..frames).flat_map(|i| { let x = 0.5 * (std::f64::consts::TAU * hz * i as f64 / FS as f64).sin(); [x, x * 0.6] }).collect()
    }

    /// Ruido que no se repite: cualquier corrimiento se nota
    fn ruido(frames: usize) -> Vec<f64> {
        let mut r = 7u32;
        (0..frames * 2).map(|_| { r = r.wrapping_mul(1_664_525).wrapping_add(1_013_904_223); r as i32 as f64 / 2f64.powi(33) }).collect()
    }

    /// Todo de una vez, en trozos de `trozo` frames
    fn pasar(t: &mut Tempo, datos: &[f64], ajuste: Ajuste, trozo: usize) -> Vec<f64> {
        let mut v = Vec::new();
        for d in datos.chunks(trozo * 2) {
            t.dar(d, ajuste);
            t.leer(usize::MAX, &mut v, |_| {});
        }
        t.vaciar(ajuste);
        t.leer(usize::MAX, &mut v, |_| {});
        v
    }

    fn ajuste(velocidad: f64, tono: f64) -> Ajuste { Ajuste::valido(velocidad, tono, true) }

    /// Frecuencia dominante contando cruces por cero (canal izquierdo)
    fn frecuencia(v: &[f64]) -> f64 {
        let l: Vec<f64> = v.chunks_exact(2).map(|f| f[0]).collect();
        let c = l.windows(2).filter(|w| w[0] < 0.0 && w[1] >= 0.0).count();
        c as f64 * FS as f64 / l.len() as f64
    }

    fn rms(v: &[f64]) -> f64 { (v.iter().map(|x| x * x).sum::<f64>() / v.len().max(1) as f64).sqrt() }

    #[test]
    fn dura_lo_que_tiene_que_durar_y_conserva_el_tono() {
        let datos = seno(440.0, 240_000);
        for v in [0.5, 0.75, 0.9, 1.25, 1.5, 2.0] {
            for trozo in [480, 4096, 13_000] {
                let a = ajuste(v, 0.0);
                let sale = pasar(&mut Tempo::nuevo(FS, a, false, 1, 0.0).unwrap(), &datos, a, trozo);
                let esperados = (240_000.0 / v).round() as i64;
                assert!((sale.len() as i64 / 2 - esperados).abs() <= 1, "{v}× con trozos de {trozo}: {} frames, no {esperados}", sale.len() / 2);
                let medio = &sale[sale.len() / 8 * 2..sale.len() / 4 * 2];
                assert!((frecuencia(medio) - 440.0).abs() < 3.0, "{v}×: {} Hz", frecuencia(medio));
                assert!((rms(medio) / rms(&datos) - 1.0).abs() < 0.05, "{v}×: el nivel no cambia");
            }
        }
    }

    #[test]
    fn el_tono_cambia_sin_cambiar_la_duracion() {
        let datos = seno(440.0, 192_000);
        for semis in [-12.0, -3.0, 2.0, 7.0, 12.0] {
            let a = ajuste(1.0, semis);
            let sale = pasar(&mut Tempo::nuevo(FS, a, false, 1, 0.0).unwrap(), &datos, a, 4096);
            assert_eq!(sale.len(), datos.len());
            let hz = frecuencia(&sale[48_000 * 2..144_000 * 2]);
            let esperado = 440.0 * 2f64.powf(semis / 12.0);
            assert!((hz / esperado - 1.0).abs() < 0.01, "{semis} semitonos: {hz} Hz, no {esperado}");
        }
        // Sin mantener el tono, a 1.5× sube como un disco
        let a = Ajuste::valido(1.5, 0.0, false);
        let sale = pasar(&mut Tempo::nuevo(FS, a, false, 1, 0.0).unwrap(), &datos, a, 4096);
        assert!((frecuencia(&sale[32_000 * 2..96_000 * 2]) / 660.0 - 1.0).abs() < 0.01);
    }

    /// Un golpe tiene que oírse donde dice la posición
    #[test]
    fn la_posicion_cuadra_con_lo_que_se_oye() {
        for v in [0.75, 1.25, 2.0] {
            let mut datos = vec![0.0; 240_000 * 2];
            let golpe = 120_000;
            for k in 0..300 { for c in 0..2 { datos[(golpe + k) * 2 + c] = 0.8 * (k as f64 * 0.35).sin() * (1.0 - k as f64 / 300.0); } }
            let a = ajuste(v, 0.0);
            let mut t = Tempo::nuevo(FS, a, false, 1, 0.0).unwrap();
            let (mut sale, mut anclas) = (Vec::new(), Vec::new());
            for d in datos.chunks(4096 * 2) {
                t.dar(d, a);
                let antes = sale.len() as u64 / 2;
                t.leer(usize::MAX, &mut sale, |x| anclas.push(Ancla { salida: x.salida + antes, ..x }));
            }
            let pico = sale.chunks_exact(2).enumerate().max_by(|x, y| x.1[0].abs().total_cmp(&y.1[0].abs())).unwrap().0;
            assert_eq!(anclas.len(), 1, "a velocidad fija basta una");
            let dice = anclas[0].pista + pico as f64 * anclas[0].velocidad;
            assert!((dice - golpe as f64).abs() < 480.0, "{v}×: el golpe suena cuando la posición dice {dice}");
        }
    }

    /// Encender a media pista no se nota: mientras va a 1× es el original, y la posición no salta
    #[test]
    fn entrar_y_salir_a_media_pista() {
        let datos = ruido(480_000);
        let mut t = Tempo::nuevo(FS, ajuste(1.25, 0.0), true, 1, 1_000.0).unwrap();
        let (mut sale, mut anclas) = (Vec::new(), Vec::new());
        for (k, d) in datos.chunks(4096 * 2).enumerate() {
            t.dar(d, if k < 50 { ajuste(1.25, 0.0) } else { ajuste(1.0, 0.0) });
            let antes = sale.len() as u64 / 2;
            t.leer(usize::MAX, &mut sale, |x| anclas.push(Ancla { salida: x.salida + antes, ..x }));
        }
        assert!(t.fuera(), "de vuelta a 1×, la etapa sobra");
        // El principio es el original exacto
        let exactos = FS as usize * ENTRADA_MS / 1000;
        assert_eq!(sale[..exactos * 2], datos[..exactos * 2]);
        // ...y el cruce, casi (lo estirado a 1× es lo mismo)
        let error = sale[exactos * 2..(exactos + 1_400) * 2].iter().zip(&datos[exactos * 2..]).map(|(a, b)| (a - b).abs()).fold(0.0, f64::max);
        assert!(error < 0.02, "{error}");
        // Al final vuelve a ser el original, exacto y en su sitio
        let cola = 48_000 * 2;
        assert_eq!(sale[sale.len() - cola..], datos[datos.len() - cola..]);
        // Las anclas no dejan saltos: cada una empieza donde acaba la anterior
        assert_eq!(anclas[0], Ancla { salida: 0, token: 1, pista: 1_000.0, velocidad: 1.0 });
        for w in anclas.windows(2) {
            let llega = w[0].pista + (w[1].salida - w[0].salida) as f64 * w[0].velocidad;
            assert!((llega - w[1].pista).abs() <= 1.0, "{w:?}");
        }
        let u = anclas.last().unwrap();
        assert_eq!((u.velocidad, u.pista + (sale.len() as u64 / 2 - u.salida) as f64), (1.0, 481_000.0));
        // Fuera, lo que sigue pasa igual
        assert_eq!(t.pendientes(), 0);
    }

    /// Dos pistas seguidas: la segunda empieza en su frame, sin corte
    #[test]
    fn dos_pistas_seguidas() {
        let a = ajuste(1.5, 0.0);
        let datos = seno(300.0, 288_000);
        let entero = pasar(&mut Tempo::nuevo(FS, a, false, 1, 0.0).unwrap(), &datos, a, 4096);
        let mut t = Tempo::nuevo(FS, a, false, 1, 0.0).unwrap();
        let (mut sale, mut anclas) = (Vec::new(), Vec::new());
        t.dar(&datos[..144_000 * 2], a);
        let antes = t.pendientes();
        assert_eq!(antes, 96_000);
        t.nueva_pista(2, 0);
        t.dar(&datos[144_000 * 2..], a);
        t.vaciar(a);
        t.leer(usize::MAX, &mut sale, |x| anclas.push(x));
        assert_eq!(anclas.len(), 2);
        assert_eq!((anclas[1].token, anclas[1].salida), (2, 96_000));
        assert!(anclas[1].pista.abs() < 1.5);
        let error = sale.iter().zip(&entero).map(|(a, b)| (a - b).abs()).fold(0.0, f64::max);
        assert!(error < 1e-9, "igual que si fuera un solo archivo: {error}");
    }

    #[test]
    fn buscar_y_pistas_cortisimas() {
        let a = ajuste(1.5, 0.0);
        let mut t = Tempo::nuevo(FS, a, false, 1, 0.0).unwrap();
        t.dar(&seno(300.0, 48_000), a);
        t.reiniciar(a, 1, 500_000.0);
        assert_eq!((t.listos(), t.pendientes(), t.posicion()), (0, 0, (1, 500_000.0)));
        let sale = pasar(&mut t, &seno(300.0, 48_000), a, 4096);
        assert_eq!(sale.len() / 2, 32_000);
        // Más corta que lo que la librería necesita para empezar
        let sale = pasar(&mut Tempo::nuevo(FS, a, false, 1, 0.0).unwrap(), &seno(300.0, 900), a, 4096);
        assert_eq!(sale.len() / 2, 600);
        assert!(pasar(&mut Tempo::nuevo(FS, a, false, 1, 0.0).unwrap(), &[], a, 4096).is_empty());
    }

    #[test]
    fn los_ajustes_se_acotan() {
        assert_eq!(Ajuste::valido(9.0, -40.0, true), Ajuste { velocidad: 2.0, tono: -12.0, mantener_tono: true });
        assert_eq!(Ajuste::valido(f64::NAN, f64::INFINITY, true), Ajuste::default());
        assert!(Ajuste::valido(1.0f32 as f64, 0.0, false).neutro());
        assert_eq!(Ajuste::valido(1.1f32 as f64, 0.0, true).velocidad, 1.1, "sin los decimales del float");
        assert_eq!(ajuste(1.25, -2.0).describir(), "velocidad 1.25×, tono −2 semitonos");
    }
}
