//! Efectos de sonido (0.42.0): compresor, sonido más abierto, reverberación, mono, balance y volumen extra (0.44.0).
//!
//! Van después del ecualizador, de la mezcla del crossfade y del crossfeed, y antes del limitador: si alguno sube el volumen, ahí se
//! cuidan los picos. Primero se empareja, luego se le da espacio, y el balance va al final para que lo respete también la
//! reverberación. Apagados no hacen nada: las muestras pasan intactas. Todo lo que se enciende, se apaga o se mueve va con rampa.
//!
//! El código es nuestro. Las ideas son las conocidas: un compresor que mira el nivel de los dos canales a la vez, el ensanchado
//! sobre la diferencia de los canales, y una red de ocho retardos que se alimentan entre sí (la de Jot) para la sala.

const RAMPA_MS: f64 = 30.0;
/// Lo más que sube el volumen extra, en décimas de dB, y lo que tarda en llegar ahí: nunca de golpe
pub const EXTRA_MAXIMO: u8 = 60;
const RAMPA_EXTRA_MS: f64 = 1_000.0;
/// Bajo esto se pone en cero (sin números subnormales en silencio)
const UMBRAL_DESNORMAL: f64 = 1e-30;
/// Debajo de aquí los lados no se abren: los graves se quedan al centro
const CORTE_ANCHO_HZ: f64 = 200.0;
/// La reverberación con la cantidad al máximo, contra la música
const SALA_MAXIMA: f64 = 0.7;

/// Lo que se pide desde la app. De fábrica, nada
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Ajuste {
    /// De −100 (solo el izquierdo) a 100 (solo el derecho)
    pub balance: i8,
    pub mono: bool,
    pub compresor: Compresor,
    /// Sonido más abierto: de 0 a 100
    pub ancho: u8,
    pub sala: Sala,
    /// Cuánta reverberación: de 0 a 100
    pub reverberacion: u8,
    /// Volumen extra, en décimas de dB: de 0 a `EXTRA_MAXIMO`. Los picos los cuida el limitador
    pub extra: u8,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Compresor {
    #[default]
    Apagado,
    Suave,
    Medio,
    Fuerte,
}

impl Compresor {
    pub fn desde(n: u64) -> Self {
        match n { 1 => Self::Suave, 2 => Self::Medio, 3 => Self::Fuerte, _ => Self::Apagado }
    }

    fn nombre(self) -> &'static str {
        match self { Self::Apagado => "apagado", Self::Suave => "suave", Self::Medio => "medio", Self::Fuerte => "fuerte" }
    }

    /// Desde qué nivel actúa (dBFS, RMS) y la razón
    fn curva(self) -> Option<(f64, f64)> {
        match self { Self::Apagado => None, Self::Suave => Some((-34.0, 1.5)), Self::Medio => Some((-36.0, 2.2)), Self::Fuerte => Some((-38.0, 4.0)) }
    }

    /// dB que se suman a lo que suena a `nivel`. Lo que ya va a `NIVEL_DE_SIEMPRE` se queda igual: así, encenderlo no cambia el
    /// volumen general, solo acerca lo bajo y lo fuerte
    fn ganancia_db(self, nivel: f64) -> f64 {
        self.curva().map_or(0.0, |(desde, razon)| ((NIVEL_DE_SIEMPRE - nivel.max(desde)) * (1.0 - 1.0 / razon)).min(SUBE_MAXIMO_DB))
    }
}

/// Lo que suele medir la música de hoy (dBFS, RMS)
const NIVEL_DE_SIEMPRE: f64 = -14.0;
/// Lo más que sube lo bajito, en dB: lo que ya subía Medio. En Fuerte llegaba a 18, y con él subía el siseo de la grabación
const SUBE_MAXIMO_DB: f64 = 12.0;
/// Más bajo que esto es silencio o ruido de fondo: la ganancia se queda donde iba, y no lo levanta
const NIVEL_DE_SILENCIO: f64 = -65.0;

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Sala {
    #[default]
    Apagada,
    Cuarto,
    Sala,
    Catedral,
}

impl Sala {
    pub fn desde(n: u64) -> Self {
        match n { 1 => Self::Cuarto, 2 => Self::Sala, 3 => Self::Catedral, _ => Self::Apagada }
    }

    /// Cuánto tarda en apagarse 60 dB (s), tamaño, lo que tarda en empezar (ms) y dónde se apagan antes los agudos (Hz)
    fn medidas(self) -> Option<(f64, f64, f64, f64)> {
        match self {
            Self::Apagada => None,
            Self::Cuarto => Some((0.5, 0.45, 4.0, 7_000.0)),
            Self::Sala => Some((1.4, 1.0, 14.0, 5_500.0)),
            Self::Catedral => Some((3.2, 1.5, 28.0, 4_000.0)),
        }
    }
}

impl Ajuste {
    /// Todo en un número, para que la sesión lo lea de una vez
    pub fn empacar(self) -> u64 {
        self.balance as u8 as u64 | (self.mono as u64) << 8 | (self.compresor as u64) << 16 | (self.ancho as u64) << 24
            | (self.sala as u64) << 32 | (self.reverberacion as u64) << 40 | (self.extra as u64) << 48
    }

    /// Lo que se pase de su límite se recorta, y un número desconocido es apagado
    pub fn desempacar(n: u64) -> Self {
        let b = |k: u32| (n >> k) & 0xff;
        Self {
            balance: (b(0) as u8 as i8).max(-100).min(100),
            mono: b(8) != 0,
            compresor: Compresor::desde(b(16)),
            ancho: b(24).min(100) as u8,
            sala: Sala::desde(b(32)),
            reverberacion: b(40).min(100) as u8,
            extra: b(48).min(EXTRA_MAXIMO as u64) as u8,
        }
    }

    /// ¿Hace algo?
    pub fn neutro(self) -> bool {
        self.balance == 0 && !self.mono && self.compresor == Compresor::Apagado && self.ancho == 0 && self.humedad() == 0.0 && self.extra == 0
    }

    fn humedad(self) -> f64 { if self.sala == Sala::Apagada { 0.0 } else { self.reverberacion as f64 / 100.0 * SALA_MAXIMA } }

    fn extra(self) -> f64 { 10f64.powf(self.extra as f64 / 200.0) }

    /// Lo que queda de cada canal
    fn lados(self) -> [f64; 2] {
        let b = self.balance as f64 / 100.0;
        [1.0 - b.max(0.0), 1.0 + b.min(0.0)]
    }

    /// Para la lista de conversiones y el diagnóstico. None = nada
    pub fn describir(self) -> Option<String> {
        if self.neutro() { return None; }
        let mut v = Vec::new();
        if self.compresor != Compresor::Apagado { v.push(format!("compresor {}", self.compresor.nombre())); }
        if self.ancho > 0 { v.push(format!("sonido más abierto {} %", self.ancho)); }
        if self.humedad() > 0.0 {
            let sala = match self.sala { Sala::Cuarto => "cuarto", Sala::Catedral => "catedral", _ => "sala" };
            v.push(format!("reverberación de {sala} {} %", self.reverberacion));
        }
        if self.mono { v.push("mono".into()); }
        match self.balance {
            0 => {}
            b if b < 0 => v.push(format!("balance {} % a la izquierda", -(b as i32))),
            b => v.push(format!("balance {b} % a la derecha")),
        }
        if self.extra > 0 { v.push(format!("volumen extra +{:.1} dB", self.extra as f64 / 10.0)); }
        Some(v.join(", "))
    }
}

/// Un valor que llega a su meta con rampa
struct Suave {
    v: f64,
    paso: f64,
}

impl Suave {
    /// `recorrido`: lo que se mueve en `RAMPA_MS`
    fn nuevo(v: f64, recorrido: f64, fs: f64) -> Self { Self { v, paso: recorrido / (fs * RAMPA_MS / 1000.0) } }
    #[inline]
    fn hacia(&mut self, meta: f64) -> f64 {
        if self.v != meta { self.v = if self.v < meta { (self.v + self.paso).min(meta) } else { (self.v - self.paso).max(meta) }; }
        self.v
    }
}

/// Vive con la salida: cruza de una pista a otra sin cortes
pub struct Efectos {
    fs: f64,
    nivelador: Emparejador,
    ancho: Suave,
    /// Los graves de la diferencia de los canales
    grave: f64,
    alfa: f64,
    /// None = nunca se ha encendido, o ya se apagó: no ocupa memoria
    sala: Option<Box<Red>>,
    humedad: Suave,
    mono: Suave,
    lados: [Suave; 2],
    /// None = todavía no pasa nada por aquí: lo primero que suena ya lleva el suyo, y solo lo que cambie después va con rampa
    extra: Option<Suave>,
}

impl Efectos {
    pub fn nuevo(frecuencia: u32) -> Self {
        let fs = frecuencia as f64;
        Self {
            fs,
            nivelador: Emparejador::nuevo(fs),
            ancho: Suave::nuevo(0.0, 1.0, fs),
            grave: 0.0,
            alfa: paso_bajo(CORTE_ANCHO_HZ, fs),
            sala: None,
            humedad: Suave::nuevo(0.0, SALA_MAXIMA, fs),
            mono: Suave::nuevo(0.0, 1.0, fs),
            lados: [Suave::nuevo(1.0, 1.0, fs), Suave::nuevo(1.0, 1.0, fs)],
            extra: None,
        }
    }

    /// ¿Cambia el audio con ese ajuste? También mientras se termina de apagar
    pub fn altera(&self, a: Ajuste) -> bool {
        !a.neutro() || self.nivelador.db != 0.0 || self.ancho.v != 0.0 || self.humedad.v != 0.0 || self.mono.v != 0.0
            || self.lados.iter().any(|l| l.v != 1.0) || self.extra.as_ref().is_some_and(|x| x.v != 1.0)
    }

    /// Tras una búsqueda: lo de antes ya no sigue, y no hace falta rampa. `sonando`: la sala conserva su eco, que se va apagando mientras entra el nuevo, como en
    /// una de verdad. Vacía tardaba en llenarse, y al adelantar el eco empezaba más corto. En pausa se vacía: al seguir se oiría el de otro momento
    pub fn reiniciar(&mut self, a: Ajuste, sonando: bool) {
        // El compresor sí recuerda su ganancia: la canción es la misma, y desde cero se oiría subir
        self.nivelador.olvidar(a.compresor);
        self.grave = 0.0;
        self.ancho.v = a.ancho as f64 / 100.0;
        if !sonando || a.humedad() == 0.0 || self.sala.as_ref().is_some_and(|s| s.cual != a.sala) { self.sala = None; }
        self.humedad.v = a.humedad();
        self.mono.v = a.mono as u8 as f64;
        for (l, meta) in self.lados.iter_mut().zip(a.lados()) { l.v = meta; }
    }

    /// Cuánto hay que hacerle oír de lo anterior para que siga como iba (ms)
    pub fn calentar_ms(a: Ajuste) -> u64 { if a.humedad() > 0.0 { 1_500 } else { 0 } }

    /// Estéreo entrelazado, en el lugar. false = no se tocó
    pub fn procesar(&mut self, a: Ajuste, datos: &mut [f64]) -> bool {
        let (extra, fs) = (a.extra(), self.fs);
        self.extra.get_or_insert_with(|| Suave::nuevo(extra, RAMPA_MS / RAMPA_EXTRA_MS, fs));
        if !self.altera(a) { return false; }
        if a.compresor != Compresor::Apagado || self.nivelador.db != 0.0 { self.nivelador.procesar(a.compresor, datos); }
        if a.ancho > 0 || self.ancho.v != 0.0 { self.abrir(a.ancho as f64 / 100.0, datos); }
        if a.humedad() > 0.0 || self.humedad.v != 0.0 { self.poner_sala(a, datos); }
        if a.mono || self.mono.v != 0.0 { self.juntar(a.mono, datos); }
        let lados = a.lados();
        if (0..2).any(|k| lados[k] != 1.0 || self.lados[k].v != 1.0) {
            for f in datos.chunks_exact_mut(2) {
                for k in 0..2 { f[k] *= self.lados[k].hacia(lados[k]); }
            }
        }
        if let Some(g) = self.extra.as_mut().filter(|g| g.v != 1.0 || extra != 1.0) {
            for f in datos.chunks_exact_mut(2) { let g = g.hacia(extra); f[0] *= g; f[1] *= g; }
        }
        true
    }

    /// A cada canal se le suma más de lo que lo distingue del otro. Lo del centro (la voz, el bajo) no cambia
    fn abrir(&mut self, meta: f64, datos: &mut [f64]) {
        for f in datos.chunks_exact_mut(2) {
            // Una muestra dañada (NaN o infinita) no abre nada, ni se queda en los graves de las que siguen
            let lado = 0.5 * (f[0] - f[1]);
            let lado = if lado.is_finite() { lado } else { 0.0 };
            self.grave += self.alfa * (lado - self.grave);
            let x = self.ancho.hacia(meta) * (lado - self.grave);
            if x != 0.0 {
                f[0] += x;
                f[1] -= x;
            }
        }
        if self.grave.abs() < UMBRAL_DESNORMAL || !self.grave.is_finite() || self.ancho.v == 0.0 { self.grave = 0.0; }
    }

    fn poner_sala(&mut self, a: Ajuste, datos: &mut [f64]) {
        for f in datos.chunks_exact_mut(2) {
            // Otra sala: la de antes se apaga primero, y la nueva empieza vacía
            let otra = self.sala.as_ref().is_some_and(|s| s.cual != a.sala);
            if self.sala.is_none() || otra && self.humedad.v == 0.0 {
                self.sala = Red::nueva(a.sala, self.fs).map(Box::new);
            }
            let otra = otra && self.sala.as_ref().is_some_and(|s| s.cual != a.sala);
            let g = self.humedad.hacia(if otra { 0.0 } else { a.humedad() });
            let Some(red) = self.sala.as_mut() else { break };
            let eco = red.pasar([f[0], f[1]]);
            f[0] += g * eco[0];
            f[1] += g * eco[1];
        }
        if self.humedad.v == 0.0 && a.humedad() == 0.0 { self.sala = None; }
    }

    fn juntar(&mut self, si: bool, datos: &mut [f64]) {
        for f in datos.chunks_exact_mut(2) {
            let m = self.mono.hacia(si as u8 as f64);
            let centro = 0.5 * (f[0] + f[1]);
            // Ya en mono, los dos salen idénticos, sin redondeos distintos
            if m == 1.0 { f.fill(centro); } else { for x in f { *x += m * (centro - *x); } }
        }
    }
}

fn paso_bajo(corte: f64, fs: f64) -> f64 { 1.0 - (-std::f64::consts::TAU * corte / fs).exp() }

/// El compresor. El nivel se mira cada `tramo` muestras y la ganancia se mueve recta entre una y otra: el oído no lo nota, y sale
/// mucho más barato que un logaritmo por muestra
struct Emparejador {
    tramo: usize,
    van: usize,
    energia: f64,
    potencia: f64,
    /// Ganancia a la que se va, en dB
    db: f64,
    ganancia: f64,
    paso: f64,
    nivel: f64,
    bajar: f64,
    subir: f64,
    apagar: f64,
}

impl Emparejador {
    fn nuevo(fs: f64) -> Self {
        let tramo = (fs / 1_500.0).round().max(8.0);
        let coef = |ms: f64| 1.0 - (-tramo / (fs * ms / 1000.0)).exp();
        Self { tramo: tramo as usize, van: 0, energia: 0.0, potencia: 0.0, db: 0.0, ganancia: 1.0, paso: 0.0, nivel: coef(10.0), bajar: coef(8.0), subir: coef(350.0), apagar: coef(20.0) }
    }

    fn olvidar(&mut self, c: Compresor) {
        if c == Compresor::Apagado { self.db = 0.0; }
        self.ganancia = 10f64.powf(self.db / 20.0);
        (self.van, self.energia, self.potencia, self.paso) = (0, 0.0, 0.0, 0.0);
    }

    fn procesar(&mut self, c: Compresor, datos: &mut [f64]) {
        for f in datos.chunks_exact_mut(2) {
            self.energia += f[0] * f[0] + f[1] * f[1];
            self.ganancia += self.paso;
            f[0] *= self.ganancia;
            f[1] *= self.ganancia;
            self.van += 1;
            if self.van == self.tramo { self.decidir(c); }
        }
    }

    fn decidir(&mut self, c: Compresor) {
        let media = self.energia / (2 * self.tramo) as f64;
        (self.van, self.energia) = (0, 0.0);
        // Un NaN del archivo no se queda aquí para siempre
        self.potencia = if media.is_finite() { self.potencia + self.nivel * (media - self.potencia) } else { 0.0 };
        let nivel = 10.0 * (self.potencia + 1e-20).log10();
        if c == Compresor::Apagado {
            self.db -= self.apagar * self.db;
            if self.db.abs() < 0.005 { self.db = 0.0; }
        } else if nivel > NIVEL_DE_SILENCIO {
            let meta = c.ganancia_db(nivel);
            self.db += if meta < self.db { self.bajar } else { self.subir } * (meta - self.db);
        }
        let a = 10f64.powf(self.db / 20.0);
        self.paso = (a - self.ganancia) / self.tramo as f64;
        if self.db == 0.0 { (self.ganancia, self.paso) = (1.0, 0.0); }
    }
}

const LINEAS: usize = 8;
/// Largo de cada retardo en una sala de tamaño 1 (ms). Sin múltiplos entre sí, para que los ecos no caigan juntos
const RETARDOS_MS: [f64; LINEAS] = [31.3, 37.9, 41.7, 47.3, 53.9, 61.1, 67.3, 73.7];
/// Los que difuminan la entrada, por canal
const DIFUSORES_MS: [[f64; 2]; 2] = [[4.7, 11.3], [5.3, 10.1]];

struct Retardo {
    datos: Vec<f64>,
    i: usize,
}

impl Retardo {
    fn nuevo(ms: f64, fs: f64) -> Self { Self { datos: vec![0.0; ((ms * fs / 1000.0).round() as usize).max(1)], i: 0 } }
    /// Lo más viejo
    #[inline]
    fn leer(&self) -> f64 { self.datos[self.i] }
    #[inline]
    fn escribir(&mut self, v: f64) {
        self.datos[self.i] = if v.abs() < UMBRAL_DESNORMAL || !v.is_finite() { 0.0 } else { v };
        self.i += 1;
        if self.i == self.datos.len() { self.i = 0; }
    }
}

struct Red {
    cual: Sala,
    antes: [Retardo; 2],
    difusores: [[Retardo; 2]; 2],
    lineas: [Retardo; LINEAS],
    /// Lo que conserva cada vuelta, para que todas se apaguen a la vez
    vuelta: [f64; LINEAS],
    /// Sin agudos en cada vuelta, y sin graves a la entrada: retumban
    agudos: [f64; LINEAS],
    alfa_agudos: f64,
    graves: [f64; 2],
    alfa_graves: f64,
    entrada: f64,
}

impl Red {
    fn nueva(cual: Sala, fs: f64) -> Option<Self> {
        let (segundos, tamano, antes, agudos) = cual.medidas()?;
        let lineas = RETARDOS_MS.map(|ms| Retardo::nuevo(ms * tamano, fs));
        let vuelta = std::array::from_fn(|k| 10f64.powf(-3.0 * lineas[k].datos.len() as f64 / (fs * segundos)));
        // La energía que se junta dando vueltas crece con lo que tarda en apagarse: así las tres salas entran igual de fuertes
        let perdida: f64 = vuelta.iter().map(|g: &f64| 1.0 - g * g).sum::<f64>() / LINEAS as f64;
        Some(Self {
            cual,
            antes: std::array::from_fn(|_| Retardo::nuevo(antes, fs)),
            difusores: DIFUSORES_MS.map(|c| c.map(|ms| Retardo::nuevo(ms, fs))),
            lineas,
            vuelta,
            agudos: [0.0; LINEAS],
            alfa_agudos: paso_bajo(agudos, fs),
            graves: [0.0; 2],
            alfa_graves: paso_bajo(150.0, fs),
            entrada: perdida.sqrt(),
        })
    }

    #[inline]
    fn pasar(&mut self, x: [f64; 2]) -> [f64; 2] {
        let mut dentro = [0.0; 2];
        for k in 0..2 {
            let mut v = self.antes[k].leer();
            self.antes[k].escribir(x[k]);
            self.graves[k] += self.alfa_graves * (v - self.graves[k]);
            if self.graves[k].abs() < UMBRAL_DESNORMAL || !self.graves[k].is_finite() { self.graves[k] = 0.0; }
            v -= self.graves[k];
            for d in self.difusores[k].iter_mut() {
                let viejo = d.leer();
                let nuevo = v + 0.6 * viejo;
                d.escribir(nuevo);
                v = viejo - 0.6 * nuevo;
            }
            dentro[k] = v * self.entrada;
        }
        let mut s = [0.0; LINEAS];
        for k in 0..LINEAS {
            self.agudos[k] += self.alfa_agudos * (self.lineas[k].leer() - self.agudos[k]);
            if self.agudos[k].abs() < UMBRAL_DESNORMAL { self.agudos[k] = 0.0; }
            s[k] = self.agudos[k];
        }
        // Cada línea recibe de todas las demás, sin ganar ni perder energía
        let suma = s.iter().zip(&self.vuelta).map(|(v, g)| v * g).sum::<f64>() * 2.0 / LINEAS as f64;
        for k in 0..LINEAS {
            // Cada canal entra por cuatro, con el signo alternado: lo que hay en una y otra salida no se parece
            let signo = if k & 2 == 0 { 1.0 } else { -1.0 };
            self.lineas[k].escribir(s[k] * self.vuelta[k] - suma + signo * dentro[k & 1]);
        }
        [0.5 * (s[0] + s[3] - s[4] + s[7]), 0.5 * (s[1] + s[2] - s[5] + s[6])]
    }
}

#[cfg(test)]
mod pruebas {
    use super::*;

    const FS: u32 = 48_000;

    fn tono(db: f64, hz: f64, frames: usize, der: f64) -> Vec<f64> {
        let a = 10f64.powf(db / 20.0) * 2f64.sqrt();
        (0..frames).flat_map(|i| { let v = a * (std::f64::consts::TAU * hz * i as f64 / FS as f64).sin(); [v, v * der] }).collect()
    }

    fn ruido(frames: usize) -> Vec<f64> {
        let mut x = 0x1234_5678_9abc_def1u64;
        (0..frames * 2).map(|_| { x ^= x << 13; x ^= x >> 7; x ^= x << 17; (x as i64 as f64 / i64::MAX as f64) * 0.3 }).collect()
    }

    fn rms(d: &[f64], canal: usize) -> f64 { (d.chunks_exact(2).map(|f| f[canal] * f[canal]).sum::<f64>() / (d.len() / 2) as f64).sqrt() }
    fn db(x: f64) -> f64 { 20.0 * x.log10() }
    fn salto(d: &[f64]) -> f64 { (0..2).flat_map(|k| d.windows(3).skip(k).step_by(2).map(|w| (w[2] - w[0]).abs())).fold(0.0, f64::max) }

    fn todo() -> Ajuste { Ajuste { balance: -30, mono: true, compresor: Compresor::Fuerte, ancho: 80, sala: Sala::Catedral, reverberacion: 90, extra: 60 } }

    #[test]
    fn el_ajuste_va_y_vuelve_en_un_numero() {
        for a in [Ajuste::default(), todo(), Ajuste { balance: 100, ..Default::default() }, Ajuste { balance: -100, sala: Sala::Cuarto, ..Default::default() }] {
            assert_eq!(Ajuste::desempacar(a.empacar()), a);
        }
        let raro = Ajuste::desempacar(u64::MAX);
        assert_eq!(raro.extra, EXTRA_MAXIMO);
        assert_eq!((raro.ancho, raro.reverberacion, raro.compresor, raro.sala), (100, 100, Compresor::Apagado, Sala::Apagada));
        assert_eq!(Ajuste::desempacar(0x80).balance, -100, "−128 no se pasa");
        // Una sala sin cantidad, o cantidad sin sala, no es nada
        assert!(Ajuste { sala: Sala::Sala, ..Default::default() }.neutro());
        assert!(Ajuste { reverberacion: 50, ..Default::default() }.neutro());
        assert_eq!(Ajuste::default().describir(), None);
        assert_eq!(Ajuste { balance: -20, mono: true, ..Default::default() }.describir().unwrap(), "mono, balance 20 % a la izquierda");
    }

    #[test]
    fn apagados_no_tocan_ni_un_bit() {
        let original = ruido(5_000);
        let mut d = original.clone();
        assert!(!Efectos::nuevo(FS).procesar(Ajuste::default(), &mut d));
        assert_eq!(d, original);
    }

    /// Encender todo y apagarlo: sin escalones, y al terminar vuelve a ser exacto
    #[test]
    fn se_encienden_y_se_apagan_sin_clic() {
        let original = tono(-20.0, 100.0, 300_000, 0.5);
        let natural = salto(&original);
        for a in [todo(), Ajuste { mono: true, ..Default::default() }, Ajuste { balance: 100, ..Default::default() }, Ajuste { compresor: Compresor::Medio, ..Default::default() },
            Ajuste { ancho: 100, ..Default::default() }, Ajuste { sala: Sala::Sala, reverberacion: 100, ..Default::default() }] {
            let (mut e, mut d) = (Efectos::nuevo(FS), original.clone());
            for (k, t) in d.chunks_mut(200_000).enumerate() { for t in t.chunks_mut(1_024) { e.procesar(if k == 1 { a } else { Ajuste::default() }, t); } }
            assert_eq!(d[..200_000], original[..200_000]);
            assert!(d[200_000..400_000] != original[200_000..400_000]);
            assert_eq!(d[500_000..], original[500_000..], "{a:?}: ya apagado es la original");
            assert!(!e.altera(Ajuste::default()), "{a:?}");
            assert!(salto(&d) < natural * 4.0, "{a:?}: {} contra {natural}", salto(&d));
        }
    }

    /// Encendido a media canción sube poco a poco, hasta el doble con 6 dB; al apagarlo vuelve a ser la original
    #[test]
    fn el_volumen_extra_no_sube_de_golpe() {
        let original = tono(-20.0, 100.0, 200_000, 1.0);
        let a = Ajuste { extra: 60, ..Default::default() };
        let (mut e, mut d) = (Efectos::nuevo(FS), original.clone());
        for (k, t) in d.chunks_mut(2_000).enumerate() { e.procesar(if (50..150).contains(&k) { a } else { Ajuste::default() }, t); }
        assert_eq!(d[..100_000], original[..100_000]);
        let sube = |desde: usize| db(rms(&d[desde..desde + 9_600], 0)) - db(rms(&original[desde..desde + 9_600], 0));
        assert!(sube(100_000) < 1.0 && (2.0..5.0).contains(&sube(140_000)) && (sube(250_000) - 6.0).abs() < 0.01, "{} {} {}", sube(100_000), sube(140_000), sube(250_000));
        assert!(salto(&d) < salto(&original) * 2.1);
        assert_eq!(d[398_000..], original[398_000..]);
        // La primera canción ya entra con el suyo
        let mut d = original.clone();
        Efectos::nuevo(FS).procesar(a, &mut d);
        assert!((d[101] / original[101] - 10f64.powf(0.3)).abs() < 1e-9);
        assert_eq!(a.describir().unwrap(), "volumen extra +6.0 dB");
    }

    #[test]
    fn mono_y_balance() {
        let mut d = tono(-20.0, 440.0, 48_000, 0.0);
        let mut e = Efectos::nuevo(FS);
        let mono = Ajuste { mono: true, ..Default::default() };
        e.reiniciar(mono, true);
        e.procesar(mono, &mut d);
        assert!(d.chunks_exact(2).all(|f| f[0] == f[1]), "los dos lados, idénticos");
        assert!((db(rms(&d, 0)) + 26.0).abs() < 0.1, "la mitad de lo que había en uno solo");

        for (balance, izq, der) in [(100, 0.0, 1.0), (-100, 1.0, 0.0), (50, 0.5, 1.0)] {
            let original = ruido(1_000);
            let mut d = original.clone();
            let a = Ajuste { balance, ..Default::default() };
            let mut e = Efectos::nuevo(FS);
            e.reiniciar(a, true);
            e.procesar(a, &mut d);
            for (s, o) in d.chunks_exact(2).zip(original.chunks_exact(2)) { assert_eq!((s[0], s[1]), (o[0] * izq, o[1] * der)); }
        }
    }

    /// Con mono y balance a un lado, por ese lado sale todo: es para quien oye de uno solo
    #[test]
    fn de_un_solo_lado_no_se_pierde_el_otro() {
        let mut d = tono(-20.0, 440.0, 48_000, 0.0);
        let a = Ajuste { mono: true, balance: 100, ..Default::default() };
        let mut e = Efectos::nuevo(FS);
        e.reiniciar(a, true);
        e.procesar(a, &mut d);
        assert!(rms(&d, 0) == 0.0 && db(rms(&d, 1)) > -27.0);
    }

    /// Lo bajito sube, lo fuerte baja y lo de siempre se queda igual
    #[test]
    fn el_compresor_acerca_lo_bajo_y_lo_fuerte() {
        for c in [Compresor::Suave, Compresor::Medio, Compresor::Fuerte] {
            let a = Ajuste { compresor: c, ..Default::default() };
            let sale = |entra: f64| {
                let mut d = tono(entra, 1_000.0, 144_000, 1.0);
                Efectos::nuevo(FS).procesar(a, &mut d);
                db(rms(&d[192_000..], 0))
            };
            let (bajo, siempre, fuerte) = (sale(-34.0), sale(-14.0), sale(-4.0));
            assert!((siempre + 14.0).abs() < 0.3, "{c:?}: {siempre}");
            assert!(bajo > -28.0 && fuerte < -7.0, "{c:?}: {bajo} y {fuerte}");
            assert!(bajo < siempre && siempre < fuerte, "{c:?}: no se voltean");
        }
    }

    /// El ruido de fondo entre canciones no se levanta
    #[test]
    fn el_compresor_deja_el_silencio() {
        let mut d = tono(-75.0, 1_000.0, 96_000, 1.0);
        Efectos::nuevo(FS).procesar(Ajuste { compresor: Compresor::Fuerte, ..Default::default() }, &mut d);
        assert!((db(rms(&d, 0)) + 75.0).abs() < 0.01);
    }

    #[test]
    fn abrir_no_toca_el_centro_ni_los_graves() {
        let a = Ajuste { ancho: 100, ..Default::default() };
        let centro = tono(-20.0, 1_000.0, 10_000, 1.0);
        let mut d = centro.clone();
        Efectos::nuevo(FS).procesar(a, &mut d);
        assert_eq!(d, centro, "lo igual en los dos no cambia ni un bit");
        // La diferencia de los canales: al doble en agudos, casi igual en graves
        for (hz, minimo, maximo) in [(5_000.0, 5.7, 6.1), (30.0, -0.5, 1.0)] {
            let original = tono(-20.0, hz, 48_000, -1.0);
            let mut d = original.clone();
            let mut e = Efectos::nuevo(FS);
            e.reiniciar(a, true);
            e.procesar(a, &mut d);
            let sube = db(rms(&d[24_000..], 0)) - db(rms(&original[24_000..], 0));
            assert!((minimo..maximo).contains(&sube), "{hz} Hz: {sube}");
        }
    }

    /// Cada sala se apaga en lo que dice, y las tres entran igual de fuertes, a cualquier frecuencia
    #[test]
    fn las_salas_se_apagan_a_su_tiempo() {
        for fs in [44_100u32, 48_000, 192_000] {
            let mut niveles = Vec::new();
            for sala in [Sala::Cuarto, Sala::Sala, Sala::Catedral] {
                let segundos = sala.medidas().unwrap().0;
                let mut red = Red::nueva(sala, fs as f64).unwrap();
                // Con los agudos de una canción: el ruido parejo a 192 kHz es casi todo ultrasonido
                let (mut entra, corte, mut va) = (ruido(fs as usize * 2), paso_bajo(1_000.0, fs as f64), [0.0; 2]);
                for f in entra.chunks_exact_mut(2) { for k in 0..2 { va[k] += corte * (f[k] - va[k]); f[k] = va[k]; } }
                let eco: Vec<f64> = entra.chunks_exact(2).flat_map(|f| red.pasar([f[0], f[1]])).collect();
                let lleno = &eco[eco.len() / 2..];
                niveles.push(db(rms(lleno, 0)) - db(rms(&entra, 0)));
                let igual = lleno.chunks_exact(2).map(|f| f[0] * f[1]).sum::<f64>() / (lleno.len() / 2) as f64 / (rms(lleno, 0) * rms(lleno, 1));
                assert!(igual.abs() < 0.3, "{sala:?}: los dos lados se parecen {igual}");
                // Ya sin música: a la mitad de su tiempo tiene que haber bajado unos 30 dB (más, por los agudos)
                let cola: Vec<f64> = (0..(fs as f64 * segundos) as usize).flat_map(|_| red.pasar([0.0; 2])).collect();
                let tramo = (fs as usize / 20) * 2;
                let medio = (cola.len() / 2) & !1;
                let baja = db(rms(&cola[medio..medio + tramo], 0)) - db(rms(&cola[..tramo], 0));
                assert!((-42.0..-22.0).contains(&baja), "{sala:?} a {fs} Hz: {baja} dB a la mitad");
                assert!(rms(&cola[cola.len() - tramo..], 0) > 0.0);
            }
            assert!(niveles.iter().all(|n| (-12.0..2.0).contains(n)), "{fs} Hz: {niveles:?}");
        }
    }

    /// Un archivo dañado con NaN o infinitos no deja el efecto mudo ni roto para lo que sigue
    #[test]
    fn un_nan_no_se_queda() {
        let a = Ajuste { mono: false, ..todo() };
        let mut e = Efectos::nuevo(FS);
        let mut malo = ruido(2_000);
        malo[501] = f64::NAN;
        malo[900] = f64::INFINITY;
        e.procesar(a, &mut malo);
        let mut d = ruido(96_000);
        e.procesar(a, &mut d);
        assert!(d[100_000..].iter().all(|x| x.is_finite() && x.abs() < 10.0));
        assert!(rms(&d[100_000..], 0) > 0.01);
    }

    /// En Fuerte, lo muy bajito subía 18 dB y con él el siseo
    #[test]
    fn el_compresor_no_levanta_el_siseo() {
        for c in [Compresor::Suave, Compresor::Medio, Compresor::Fuerte] {
            for nivel in [-64.0, -50.0, -38.0, -30.0] { assert!(c.ganancia_db(nivel) <= 12.0 + 1e-9, "{c:?} a {nivel}: {}", c.ganancia_db(nivel)); }
        }
        let mut d = tono(-55.0, 1_000.0, 144_000, 1.0);
        Efectos::nuevo(FS).procesar(Ajuste { compresor: Compresor::Fuerte, ..Default::default() }, &mut d);
        assert!((db(rms(&d[192_000..], 0)) + 43.0).abs() < 0.2);
    }

    /// «Sonido más abierto»: una muestra dañada solo se daña a sí misma. Antes, los graves de lo que seguía en ese trozo salían dañados también
    #[test]
    fn una_muestra_danada_no_rompe_las_que_siguen() {
        let a = Ajuste { ancho: 100, ..Default::default() };
        for malo in [f64::NAN, f64::INFINITY, f64::NEG_INFINITY] {
            let (mut sano, mut d) = (ruido(2_000), ruido(2_000));
            d[1_000] = malo;
            for v in [&mut sano, &mut d] { let mut e = Efectos::nuevo(FS); e.reiniciar(a, true); e.procesar(a, v); }
            assert!(d.iter().enumerate().all(|(i, x)| i == 1_000 || x.is_finite()), "{malo}");
            assert!(d[1_200..].iter().zip(&sano[1_200..]).all(|(x, y)| (x - y).abs() < 0.02), "{malo}: y suenan casi igual que sin ella");
        }
    }

    /// Andrew, 29 dic 2026: al adelantar, el eco arrancaba más corto. Buscando con la música sonando, la sala sigue llena
    #[test]
    fn al_adelantar_el_eco_no_empieza_vacio() {
        let a = Ajuste { sala: Sala::Catedral, reverberacion: 100, ..Default::default() };
        // Cuánto eco hay en los primeros 50 ms de lo que sigue
        let eco = |sonando: Option<bool>| {
            let mut e = Efectos::nuevo(FS);
            e.reiniciar(a, true);
            e.procesar(a, &mut ruido(FS as usize * 4));
            if let Some(s) = sonando { e.reiniciar(a, s); }
            let (seca, mut d) = (ruido(2_400), ruido(2_400));
            e.procesar(a, &mut d);
            rms(&d.iter().zip(&seca).map(|(x, y)| x - y).collect::<Vec<_>>(), 0)
        };
        let (sigue, busca, en_pausa) = (eco(None), eco(Some(true)), eco(Some(false)));
        assert!((db(busca) - db(sigue)).abs() < 0.5, "{busca} contra {sigue}");
        assert!(db(en_pausa) < db(sigue) - 6.0, "en pausa no queda eco de antes: {en_pausa}");
        // Otra sala, o ninguna: no se conserva
        let mut e = Efectos::nuevo(FS);
        e.procesar(a, &mut ruido(1_000));
        e.reiniciar(Ajuste { sala: Sala::Cuarto, ..a }, true);
        assert!(e.sala.is_none());
    }

    /// Cuánto cuesta por segundo de música, con todo encendido: `cargo test --release --lib costo_de_los_efectos -- --ignored --nocapture`
    #[test]
    #[ignore]
    fn costo_de_los_efectos() {
        for fs in [48_000u32, 192_000, 384_000] {
            let (mut e, mut d) = (Efectos::nuevo(fs), ruido(fs as usize));
            e.procesar(todo(), &mut d);
            let t = std::time::Instant::now();
            for _ in 0..5 { e.procesar(todo(), &mut d); }
            println!("{fs} Hz: {:.2} ms por segundo de música", t.elapsed().as_secs_f64() * 1000.0 / 5.0);
        }
    }
}
