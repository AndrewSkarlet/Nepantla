//! Ecualizador v1 de Nepantla Core (0.13.0, bloque 2).
//!
//! Biquads RBJ (Audio EQ Cookbook) en f64, forma directa transpuesta II, en cascada. Un solo
//! motor para los dos modos: el gráfico (bandas fijas de pico) y el paramétrico (hasta
//! `MAX_BANDAS_PARAMETRICO` bandas con tipo, frecuencia, Q y ganancia). El formato del
//! perfil v1 está documentado en `motor/ECUALIZADOR.md`.
//!
//! Va DESPUÉS del remuestreador y antes del limitador y del paso a entero, a la frecuencia
//! de salida: todas las pistas de una cadena gapless salen a esa frecuencia, así que los
//! coeficientes no cambian entre pistas y el estado de los filtros sigue de una a otra sin
//! clics. Vive con la salida (no con la pista): si la frecuencia de salida cambia, la salida
//! se reabre (no hay gapless) y el ecualizador se crea de nuevo.
//!
//! - Apagado o plano: `procesar` devuelve la entrada tal cual (cero costo, muestras intactas).
//! - Cambios de ganancia, frecuencia, Q y preamp: rampa de parámetros de `FUNDIDO_MS`; los
//!   coeficientes se recalculan cada `BLOQUE_COEF` frames y el preamp por muestra.
//! - Cambios de estructura (tipos, número de bandas, modo) y encender o apagar: fundido
//!   cruzado de `FUNDIDO_MS` entre la cadena vieja (o la señal seca) y la nueva.
//! - Preamp automático: −máx(0, pico de |H(f)| de toda la cascada); manual: el valor pedido.

use std::sync::atomic::{AtomicU64, Ordering::Relaxed};
use std::sync::{Arc, Mutex, OnceLock};

use serde::Deserialize;
use serde_json::{json, Value};

/// Versión del formato de perfil que entiende este motor
pub const VERSION_PERFIL: u32 = 1;
pub const MAX_BANDAS_PARAMETRICO: usize = 16;
/// Rampas de parámetros y fundidos cruzados
pub const FUNDIDO_MS: f64 = 30.0;
/// Cada cuántos frames se recalculan los coeficientes durante una rampa
const BLOQUE_COEF: usize = 32;

pub const FRECUENCIA_MIN_HZ: f64 = 20.0;
pub const FRECUENCIA_MAX_HZ: f64 = 20_000.0;
pub const Q_MIN: f64 = 0.1;
pub const Q_MAX: f64 = 10.0;
pub const Q_MAX_NOTCH: f64 = 30.0;
/// Pendiente S de los shelves (RBJ): 1 = la más empinada sin sobrepaso
pub const PENDIENTE_MIN: f64 = 0.1;
pub const PENDIENTE_MAX: f64 = 1.0;
pub const GANANCIA_GRAFICO_DB: f64 = 12.0;
pub const GANANCIA_PARAMETRICO_DB: f64 = 15.0;
pub const PREAMP_MIN_DB: f64 = -24.0;
pub const PREAMP_MAX_DB: f64 = 12.0;
/// En tiempo de ejecución ninguna frecuencia pasa de esta fracción de la de muestreo
const LIMITE_NYQUIST: f64 = 0.45;
/// Preamp adaptativo (#2.14): lo más que baja y su rampa
pub const ADAPTATIVO_TOPE_DB: f64 = -12.0;
pub const ADAPTATIVO_RAMPA_MS: f64 = 50.0;
/// Estados de filtro por debajo de esto pasan a cero (evita números subnormales en silencio)
const UMBRAL_DESNORMAL: f64 = 1e-30;

// ---------- Tipos de filtro ----------

/// Tipos del modo paramétrico. Pensados para que un importador de Equalizer APO / AutoEq
/// se mapee directo (ver `codigo_apo` y la tabla de `ECUALIZADOR.md`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, serde::Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TipoFiltro {
    /// Pico (campana). APO: PK
    Pico,
    /// Shelf bajo con Q o pendiente. APO: LSC (RBJ con frecuencia de esquina y Q)
    ShelfBajo,
    /// Shelf alto con Q o pendiente. APO: HSC
    ShelfAlto,
    /// Paso bajo de 2.º orden. APO: LPQ (LP = LPQ con Q 0.7071)
    PasoBajo,
    /// Paso alto de 2.º orden. APO: HPQ (HP = HPQ con Q 0.7071)
    PasoAlto,
    /// Paso banda, pico de 0 dB. APO: BP
    PasoBanda,
    /// Notch. APO: NO
    Notch,
    /// Paso todo (solo fase). APO: AP
    PasoTodo,
}

impl TipoFiltro {
    pub const TODOS: [TipoFiltro; 8] = [
        TipoFiltro::Pico, TipoFiltro::ShelfBajo, TipoFiltro::ShelfAlto, TipoFiltro::PasoBajo,
        TipoFiltro::PasoAlto, TipoFiltro::PasoBanda, TipoFiltro::Notch, TipoFiltro::PasoTodo,
    ];

    /// Código del filtro en Equalizer APO (el que escribe AutoEq)
    pub fn codigo_apo(self) -> &'static str {
        match self {
            TipoFiltro::Pico => "PK",
            TipoFiltro::ShelfBajo => "LSC",
            TipoFiltro::ShelfAlto => "HSC",
            TipoFiltro::PasoBajo => "LPQ",
            TipoFiltro::PasoAlto => "HPQ",
            TipoFiltro::PasoBanda => "BP",
            TipoFiltro::Notch => "NO",
            TipoFiltro::PasoTodo => "AP",
        }
    }

    /// Lo contrario de `codigo_apo` (para el futuro importador). LP y HP sin Q son LPQ/HPQ
    /// con Q 0.7071 (los resuelve el importador).
    pub fn desde_codigo_apo(codigo: &str) -> Option<TipoFiltro> {
        TipoFiltro::TODOS.into_iter().find(|t| t.codigo_apo().eq_ignore_ascii_case(codigo))
    }

    /// ¿La banda tiene ganancia? (en los demás la ganancia no se usa)
    pub fn usa_ganancia(self) -> bool {
        matches!(self, TipoFiltro::Pico | TipoFiltro::ShelfBajo | TipoFiltro::ShelfAlto)
    }

    pub fn es_shelf(self) -> bool {
        matches!(self, TipoFiltro::ShelfBajo | TipoFiltro::ShelfAlto)
    }

    fn q_max(self) -> f64 {
        if self == TipoFiltro::Notch { Q_MAX_NOTCH } else { Q_MAX }
    }
}

// ---------- Perfil ----------

#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, serde::Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Modo {
    Grafico,
    Parametrico,
}

/// Preamp: automático (headroom según el pico de la respuesta) o manual
#[derive(Clone, Copy, Debug, PartialEq, Default, Deserialize)]
#[serde(tag = "modo", rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Preamp {
    #[default]
    Automatico,
    Manual { db: f64 },
}

/// Una banda ya validada
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Banda {
    pub tipo: TipoFiltro,
    pub frecuencia_hz: f64,
    pub q: f64,
    /// Solo shelves: pendiente S en lugar de Q (si viene, manda sobre Q)
    pub pendiente: Option<f64>,
    pub ganancia_db: f64,
}

impl Banda {
    /// ¿Esta banda no cambia nada? (shelf o pico a 0 dB). Paso todo NO lo es: cambia la fase.
    pub fn es_identidad(&self) -> bool {
        self.tipo.usa_ganancia() && self.ganancia_db == 0.0
    }
}

/// Perfil v1 ya validado: solo las bandas que suenan en el modo elegido
#[derive(Clone, Debug, PartialEq)]
pub struct Perfil {
    pub activo: bool,
    pub modo: Modo,
    pub preamp: Preamp,
    pub bandas: Vec<Banda>,
}

impl Perfil {
    /// Apagado, o nada que cambie las muestras: el ecualizador se salta por completo
    pub fn plano(&self) -> bool {
        if !self.activo {
            return true;
        }
        let preamp_cero = match self.preamp {
            Preamp::Automatico => true, // con todas las bandas en identidad, el automático es 0 dB
            Preamp::Manual { db } => db == 0.0,
        };
        preamp_cero && self.bandas.iter().all(Banda::es_identidad)
    }

    /// Preamp que se aplica a la frecuencia de muestreo `fs` (dB)
    pub fn preamp_db(&self, fs: f64) -> f64 {
        match self.preamp {
            Preamp::Automatico => -pico_db(&self.bandas, fs).max(0.0),
            Preamp::Manual { db } => db,
        }
    }

    /// Resumen para la app y la foto del motor
    pub fn resumen(&self, fs: f64) -> Value {
        json!({
            "version": VERSION_PERFIL,
            "activo": self.activo,
            "plano": self.plano(),
            "modo": self.modo,
            "bandas": self.bandas.len(),
            "preamp_automatico": self.preamp == Preamp::Automatico,
            "preamp_db": redondear(self.preamp_db(fs)),
            "pico_db": redondear(pico_db(&self.bandas, fs)),
            "frecuencia_referencia": fs as u32,
            // Lo que suena, banda por banda (para el informe)
            "detalle": self.bandas.iter().map(|b| json!({
                "tipo": b.tipo, "frecuencia_hz": redondear(b.frecuencia_hz), "q": redondear(b.q),
                "pendiente": b.pendiente, "ganancia_db": redondear(b.ganancia_db),
            })).collect::<Vec<_>>(),
        })
    }
}

fn redondear(x: f64) -> f64 {
    (x * 100.0).round() / 100.0
}

/// Error al leer un perfil (nada se aplica)
#[derive(Clone, Debug, PartialEq)]
pub struct ErrorPerfil {
    pub codigo: &'static str,
    pub mensaje: String,
}

impl ErrorPerfil {
    fn nuevo(codigo: &'static str, mensaje: impl Into<String>) -> Self {
        Self { codigo, mensaje: mensaje.into() }
    }
    pub fn a_json(&self) -> Value {
        json!({"error": {"codigo": self.codigo, "mensaje": self.mensaje}})
    }
}

#[derive(Deserialize)]
struct PerfilCrudo {
    #[serde(default = "verdadero")]
    activo: bool,
    modo: Modo,
    #[serde(default)]
    preamp: Preamp,
    grafico: Option<GraficoCrudo>,
    parametrico: Option<ParametricoCrudo>,
}

#[derive(Deserialize)]
struct GraficoCrudo {
    ganancias_db: Vec<f64>,
}

#[derive(Deserialize)]
struct ParametricoCrudo {
    bandas: Vec<BandaCruda>,
}

#[derive(Deserialize)]
struct BandaCruda {
    tipo: TipoFiltro,
    frecuencia_hz: f64,
    #[serde(default = "q_butterworth")]
    q: f64,
    pendiente: Option<f64>,
    #[serde(default)]
    ganancia_db: f64,
    #[serde(default = "verdadero")]
    activa: bool,
}

fn verdadero() -> bool {
    true
}

fn q_butterworth() -> f64 {
    std::f64::consts::FRAC_1_SQRT_2
}

/// Las 12 bandas del modo gráfico (0.32.0; antes 10, de una octava). A la misma distancia, 0.83 de octava, y
/// redondeadas: así dos vecinas se suman igual en toda la gama
pub const CENTROS_GRAFICO: [f64; 12] = [25.0, 45.0, 80.0, 140.0, 250.0, 450.0, 800.0, 1_400.0, 2_500.0, 4_500.0, 8_000.0, 14_000.0];
/// La Q de una banda tan ancha como esa distancia
pub const Q_GRAFICO: f64 = 1.71;

fn en_rango(nombre: &str, valor: f64, min: f64, max: f64) -> Result<f64, ErrorPerfil> {
    if valor.is_finite() && valor >= min && valor <= max {
        Ok(valor)
    } else {
        Err(ErrorPerfil::nuevo("FUERA_DE_RANGO", format!("{nombre} = {valor} fuera de [{min}, {max}]")))
    }
}

/// Lee un perfil v1. Vacío = sin ecualizador. Los campos desconocidos se ignoran; una versión
/// desconocida o un valor fuera de rango es un error (no se ajusta en silencio).
pub fn leer_perfil(texto: &str) -> Result<Option<Perfil>, ErrorPerfil> {
    if texto.trim().is_empty() {
        return Ok(None);
    }
    let v: Value = serde_json::from_str(texto).map_err(|e| ErrorPerfil::nuevo("JSON_INVALIDO", e.to_string()))?;
    match v.get("version").and_then(Value::as_u64) {
        Some(n) if n == VERSION_PERFIL as u64 => {}
        Some(n) => return Err(ErrorPerfil::nuevo("VERSION_DESCONOCIDA", format!("Perfil versión {n}; este motor entiende la {VERSION_PERFIL}"))),
        None => return Err(ErrorPerfil::nuevo("SIN_VERSION", "El perfil no dice su versión")),
    }
    let c: PerfilCrudo = serde_json::from_value(v).map_err(|e| ErrorPerfil::nuevo("PERFIL_INVALIDO", e.to_string()))?;
    if let Preamp::Manual { db } = c.preamp {
        en_rango("preamp.db", db, PREAMP_MIN_DB, PREAMP_MAX_DB)?;
    }
    let bandas = match c.modo {
        Modo::Grafico => {
            let g = c.grafico.ok_or_else(|| ErrorPerfil::nuevo("FALTA_SECCION", "modo GRAFICO sin la sección «grafico»"))?;
            if g.ganancias_db.len() != CENTROS_GRAFICO.len() {
                return Err(ErrorPerfil::nuevo("BANDAS_NO_ADMITIDAS",
                    format!("El gráfico tiene {} bandas; este motor usa {}", g.ganancias_db.len(), CENTROS_GRAFICO.len())));
            }
            CENTROS_GRAFICO.into_iter().zip(g.ganancias_db).map(|(f, db)| {
                Ok(Banda { tipo: TipoFiltro::Pico, frecuencia_hz: f, q: Q_GRAFICO, pendiente: None,
                    ganancia_db: en_rango("ganancias_db", db, -GANANCIA_GRAFICO_DB, GANANCIA_GRAFICO_DB)? })
            }).collect::<Result<Vec<_>, _>>()?
        }
        Modo::Parametrico => {
            let p = c.parametrico.ok_or_else(|| ErrorPerfil::nuevo("FALTA_SECCION", "modo PARAMETRICO sin la sección «parametrico»"))?;
            if p.bandas.len() > MAX_BANDAS_PARAMETRICO {
                return Err(ErrorPerfil::nuevo("DEMASIADAS_BANDAS", format!("{} bandas; el máximo es {MAX_BANDAS_PARAMETRICO}", p.bandas.len())));
            }
            let mut v = Vec::new();
            for b in p.bandas {
                let frecuencia_hz = en_rango("frecuencia_hz", b.frecuencia_hz, FRECUENCIA_MIN_HZ, FRECUENCIA_MAX_HZ)?;
                let q = en_rango("q", b.q, Q_MIN, b.tipo.q_max())?;
                let pendiente = match b.pendiente {
                    Some(_) if !b.tipo.es_shelf() => return Err(ErrorPerfil::nuevo("FUERA_DE_RANGO", "pendiente solo existe en los shelves")),
                    Some(s) => Some(en_rango("pendiente", s, PENDIENTE_MIN, PENDIENTE_MAX)?),
                    None => None,
                };
                let ganancia_db = if b.tipo.usa_ganancia() {
                    en_rango("ganancia_db", b.ganancia_db, -GANANCIA_PARAMETRICO_DB, GANANCIA_PARAMETRICO_DB)?
                } else {
                    0.0
                };
                // Las inactivas se validan (el perfil debe ser correcto) pero no suenan
                if b.activa {
                    v.push(Banda { tipo: b.tipo, frecuencia_hz, q, pendiente, ganancia_db });
                }
            }
            v
        }
    };
    Ok(Some(Perfil { activo: c.activo, modo: c.modo, preamp: c.preamp, bandas }))
}

// ---------- Coeficientes y respuesta ----------

/// Biquad normalizado (a0 = 1)
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Coef {
    pub b0: f64,
    pub b1: f64,
    pub b2: f64,
    pub a1: f64,
    pub a2: f64,
}

impl Coef {
    /// RBJ Audio EQ Cookbook a la frecuencia de muestreo `fs`
    pub fn de(b: &Banda, fs: f64) -> Coef {
        let f = b.frecuencia_hz.clamp(1.0, fs * LIMITE_NYQUIST);
        let w0 = 2.0 * std::f64::consts::PI * f / fs;
        let (sen, cos) = w0.sin_cos();
        let a = 10f64.powf(b.ganancia_db / 40.0);
        let alfa = match (b.tipo.es_shelf(), b.pendiente) {
            (true, Some(s)) => sen / 2.0 * ((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0).max(0.0).sqrt(),
            _ => sen / (2.0 * b.q),
        };
        let (b0, b1, b2, a0, a1, a2) = match b.tipo {
            TipoFiltro::Pico => (1.0 + alfa * a, -2.0 * cos, 1.0 - alfa * a, 1.0 + alfa / a, -2.0 * cos, 1.0 - alfa / a),
            TipoFiltro::ShelfBajo => {
                let r = 2.0 * a.sqrt() * alfa;
                (a * ((a + 1.0) - (a - 1.0) * cos + r), 2.0 * a * ((a - 1.0) - (a + 1.0) * cos), a * ((a + 1.0) - (a - 1.0) * cos - r),
                 (a + 1.0) + (a - 1.0) * cos + r, -2.0 * ((a - 1.0) + (a + 1.0) * cos), (a + 1.0) + (a - 1.0) * cos - r)
            }
            TipoFiltro::ShelfAlto => {
                let r = 2.0 * a.sqrt() * alfa;
                (a * ((a + 1.0) + (a - 1.0) * cos + r), -2.0 * a * ((a - 1.0) + (a + 1.0) * cos), a * ((a + 1.0) + (a - 1.0) * cos - r),
                 (a + 1.0) - (a - 1.0) * cos + r, 2.0 * ((a - 1.0) - (a + 1.0) * cos), (a + 1.0) - (a - 1.0) * cos - r)
            }
            TipoFiltro::PasoBajo => ((1.0 - cos) / 2.0, 1.0 - cos, (1.0 - cos) / 2.0, 1.0 + alfa, -2.0 * cos, 1.0 - alfa),
            TipoFiltro::PasoAlto => ((1.0 + cos) / 2.0, -(1.0 + cos), (1.0 + cos) / 2.0, 1.0 + alfa, -2.0 * cos, 1.0 - alfa),
            TipoFiltro::PasoBanda => (alfa, 0.0, -alfa, 1.0 + alfa, -2.0 * cos, 1.0 - alfa),
            TipoFiltro::Notch => (1.0, -2.0 * cos, 1.0, 1.0 + alfa, -2.0 * cos, 1.0 - alfa),
            TipoFiltro::PasoTodo => (1.0 - alfa, -2.0 * cos, 1.0 + alfa, 1.0 + alfa, -2.0 * cos, 1.0 - alfa),
        };
        Coef { b0: b0 / a0, b1: b1 / a0, b2: b2 / a0, a1: a1 / a0, a2: a2 / a0 }
    }

    /// |H(e^jω)| a la frecuencia `f`
    pub fn magnitud(&self, f: f64, fs: f64) -> f64 {
        let w = 2.0 * std::f64::consts::PI * f / fs;
        let (s1, c1) = w.sin_cos();
        let (s2, c2) = (2.0 * w).sin_cos();
        // e^{-jω} = c1 − j s1
        let (nr, ni) = (self.b0 + self.b1 * c1 + self.b2 * c2, -(self.b1 * s1 + self.b2 * s2));
        let (dr, di) = (1.0 + self.a1 * c1 + self.a2 * c2, -(self.a1 * s1 + self.a2 * s2));
        ((nr * nr + ni * ni) / (dr * dr + di * di)).sqrt()
    }

    /// Polos dentro del círculo unidad (triángulo de estabilidad de un biquad)
    pub fn estable(&self) -> bool {
        self.a2.abs() < 1.0 && self.a1.abs() < 1.0 + self.a2
    }
}

fn a_db(x: f64) -> f64 {
    20.0 * x.max(1e-300).log10()
}

/// Respuesta de la cascada en dB (sin preamp)
pub fn respuesta_db(bandas: &[Banda], fs: f64, f: f64) -> f64 {
    bandas.iter().map(|b| a_db(Coef::de(b, fs).magnitud(f, fs))).sum()
}

/// Pico de la respuesta de la cascada (dB, sin preamp) entre 10 Hz y 0.49·fs: 512 puntos
/// logarítmicos más los centros de las bandas (donde caen los picos de cada una)
pub fn pico_db(bandas: &[Banda], fs: f64) -> f64 {
    if bandas.is_empty() {
        return 0.0;
    }
    let coefs: Vec<Coef> = bandas.iter().map(|b| Coef::de(b, fs)).collect();
    let (lo, hi) = (10f64.ln(), (fs * 0.49).ln());
    let rejilla = (0..512).map(|i| (lo + (hi - lo) * i as f64 / 511.0).exp());
    let centros = bandas.iter().map(|b| b.frecuencia_hz.clamp(1.0, fs * LIMITE_NYQUIST));
    rejilla.chain(centros)
        .map(|f| coefs.iter().map(|c| a_db(c.magnitud(f, fs))).sum::<f64>())
        .fold(f64::NEG_INFINITY, f64::max)
}

// ---------- Ecualizador por pista (0.16.0 #4B) ----------

/// El ecualizador que pidió la app para una pista (ya validado). Lo guarda la sesión por token.
#[derive(Clone, Debug, PartialEq)]
pub enum EqPista {
    /// Sin campo `eq`: el perfil global (comportamiento de siempre)
    Global,
    /// `eq: null`: esta pista sin ecualizador
    Ninguno,
    /// Un perfil v1. `hash`: el de la app (`eq_perfil`) o, si no lo mandó, el del texto del perfil.
    /// `nombre` y `nivel` (#4D): datos extra del objeto (`"nombre"`, `"nivel"`) para los eventos;
    /// no cambian el sonido.
    Perfil { perfil: Arc<Perfil>, texto: String, hash: String, nombre: Option<String>, nivel: Option<String> },
    /// El perfil no es válido: la pista suena SIN ecualizador (nunca falla la pista)
    Invalido { codigo: &'static str, mensaje: String },
}

impl EqPista {
    /// Del campo `eq` de la petición por pista
    pub fn de_peticion(eq: &Option<Option<Value>>, hash_app: Option<&str>) -> EqPista {
        match eq {
            None => EqPista::Global,
            Some(None) => EqPista::Ninguno,
            Some(Some(v)) => Self::de_valor(v, hash_app),
        }
    }

    /// Del texto de `nativeFijarEcualizadorPista`: vacío = volver al global; `null` = sin
    /// ecualizador; un objeto = perfil v1; cualquier otra cosa, inválido
    pub fn de_texto(texto: &str, hash_app: Option<&str>) -> EqPista {
        let t = texto.trim();
        if t.is_empty() {
            return EqPista::Global;
        }
        match serde_json::from_str::<Value>(t) {
            Ok(Value::Null) => EqPista::Ninguno,
            Ok(v) => Self::de_valor(&v, hash_app),
            Err(e) => EqPista::Invalido { codigo: "JSON_INVALIDO", mensaje: e.to_string() },
        }
    }

    fn de_valor(v: &Value, hash_app: Option<&str>) -> EqPista {
        if !v.is_object() {
            return EqPista::Invalido { codigo: "PERFIL_INVALIDO", mensaje: "El ecualizador de la pista debe ser un objeto (perfil v1) o null".into() };
        }
        let texto = v.to_string();
        match leer_perfil(&texto) {
            Ok(Some(perfil)) => {
                let hash = hash_app.filter(|h| !h.is_empty()).map(str::to_string)
                    .unwrap_or_else(|| texto_hash(hash_perfil(&texto)));
                let extra = |k: &str| v.get(k).and_then(Value::as_str).map(|t| t.chars().take(80).collect::<String>());
                EqPista::Perfil { perfil: Arc::new(perfil), texto, hash, nombre: extra("nombre"), nivel: extra("nivel") }
            }
            Ok(None) => EqPista::Ninguno,
            Err(e) => EqPista::Invalido { codigo: e.codigo, mensaje: e.mensaje },
        }
    }

    /// GLOBAL, NINGUNO, PERFIL o INVALIDO
    pub fn estado(&self) -> &'static str {
        match self {
            EqPista::Global => "GLOBAL",
            EqPista::Ninguno => "NINGUNO",
            EqPista::Perfil { .. } => "PERFIL",
            EqPista::Invalido { .. } => "INVALIDO",
        }
    }

    /// El hash del perfil de la pista (para la memoria del preamp adaptativo); None sin perfil propio
    pub fn hash(&self) -> Option<&str> {
        match self {
            EqPista::Perfil { hash, .. } => Some(hash),
            _ => None,
        }
    }

    /// Para los mensajes de los eventos: «Rock» (playlist), sin ecualizador, el global…
    pub fn descripcion(&self) -> String {
        match self {
            EqPista::Global => "el global".into(),
            EqPista::Ninguno => "sin ecualizador".into(),
            EqPista::Invalido { codigo, .. } => format!("inválido ({codigo}): sin ecualizador"),
            EqPista::Perfil { nombre, nivel, hash, .. } => {
                let n = nombre.as_ref().map(|n| format!("«{n}»")).unwrap_or_else(|| format!("perfil {hash}"));
                match nivel.as_deref().map(nombre_nivel) {
                    Some(nv) => format!("{n} ({nv})"),
                    None => n,
                }
            }
        }
    }

    pub fn a_json(&self) -> Value {
        match self {
            EqPista::Perfil { perfil, hash, nombre, nivel, .. } => json!({
                "estado": self.estado(), "hash": hash, "activo": perfil.activo, "plano": perfil.plano(),
                "modo": perfil.modo, "bandas": perfil.bandas.len(), "nombre": nombre, "nivel": nivel,
            }),
            EqPista::Invalido { codigo, mensaje } => json!({"estado": self.estado(), "error": {"codigo": codigo, "mensaje": mensaje}}),
            _ => json!({"estado": self.estado()}),
        }
    }
}

/// El nivel de la precedencia que manda la app, en palabras
fn nombre_nivel(nivel: &str) -> &str {
    match nivel {
        "PLAYLIST" => "playlist",
        "CANCION" => "canción",
        "ALBUM" => "álbum",
        "DISPOSITIVO" => "dispositivo",
        "GLOBAL" => "global",
        "NINGUNO" => "ninguno",
        otro => otro,
    }
}

// ---------- Curva de respuesta para la interfaz (0.16.0 #2b) ----------

/// Puntos de la curva: 2 … 2048 (256 si se pide 0)
pub const CURVA_PUNTOS_MAX: usize = 2048;

/// Curva de respuesta de un perfil a la frecuencia de salida `fs` (solo análisis: usa la misma
/// `respuesta_db` y los mismos coeficientes que suenan, sin tocar el procesado). `puntos`
/// frecuencias logarítmicas de 20 Hz a min(20 kHz, 0.49·fs). Por banda (las activas del modo),
/// la suma de las bandas, el preamp que se aplicaría y lo que suena (`total_db`: 0 si el perfil
/// está apagado o plano, porque entonces el ecualizador se salta).
pub fn curva_respuesta(texto: &str, fs: u32, puntos: usize) -> Value {
    let fs = fs.max(8_000) as f64;
    let n = if puntos == 0 { 256 } else { puntos.clamp(2, CURVA_PUNTOS_MAX) };
    let perfil = match leer_perfil(texto) {
        Ok(p) => p,
        Err(e) => return e.a_json(),
    };
    let (lo, hi) = (FRECUENCIA_MIN_HZ.ln(), FRECUENCIA_MAX_HZ.min(fs * 0.49).ln());
    let frecuencias: Vec<f64> = (0..n).map(|i| (lo + (hi - lo) * i as f64 / (n - 1) as f64).exp()).collect();
    let bandas: &[Banda] = perfil.as_ref().map(|p| p.bandas.as_slice()).unwrap_or(&[]);
    let coefs: Vec<Coef> = bandas.iter().map(|b| Coef::de(b, fs)).collect();
    // Cada punto de cada banda una sola vez; la suma sale de ahí (en el mismo orden que antes:
    // el resultado es el mismo bit a bit) y por banda va redondeado
    let crudo: Vec<Vec<f64>> = coefs.iter()
        .map(|c| frecuencias.iter().map(|&f| a_db(c.magnitud(f, fs))).collect())
        .collect();
    let suma: Vec<f64> = (0..frecuencias.len())
        .map(|i| crudo.iter().map(|b| b[i]).sum::<f64>())
        .collect();
    let por_banda: Vec<Vec<f64>> = crudo.iter().map(|b| b.iter().map(|d| redondear(*d)).collect()).collect();
    let suena = perfil.as_ref().is_some_and(|p| !p.plano());
    let preamp = perfil.as_ref().map(|p| p.preamp_db(fs)).unwrap_or(0.0);
    json!({
        "frecuencia_referencia": fs as u32,
        "frecuencias_hz": frecuencias.iter().map(|f| redondear(*f)).collect::<Vec<_>>(),
        "por_banda_db": por_banda,
        "bandas_db": suma.iter().map(|d| redondear(*d)).collect::<Vec<_>>(),
        "preamp_db": redondear(preamp),
        "pico_db": redondear(pico_db(bandas, fs)),
        "total_db": suma.iter().map(|d| if suena { redondear(d + preamp) } else { 0.0 }).collect::<Vec<_>>(),
        "suena": suena,
        "activo": perfil.as_ref().map(|p| p.activo).unwrap_or(false),
        "modo": perfil.as_ref().map(|p| p.modo),
        "bandas": bandas.len(),
    })
}

// ---------- Fuente del perfil (lo que manda la app) ----------

/// De dónde lee el ecualizador de la cadena su perfil. En el motor es una sola para todo el
/// proceso (`fuente_global`); las pruebas usan la suya para no pisarse entre hilos.
pub struct FuentePerfil {
    generacion: AtomicU64,
    perfil: Mutex<Option<Arc<Perfil>>>,
    /// Hash del texto del perfil vigente (`hash_perfil`; 0 = ninguno): la memoria del preamp
    /// adaptativo de la app solo vale para ese perfil
    hash: AtomicU64,
    /// Hasta cuándo vale el último aviso de «pantalla del EQ abierta» (ms de `reloj_ms`; 0 = cerrada)
    pantalla_hasta_ms: AtomicU64,
}

/// Cuánto vale un aviso de «pantalla abierta»: la app lo renueva antes; si deja de hacerlo
/// (se cerró mal, murió), el búfer vuelve solo a 1 s
pub const VIGENCIA_PANTALLA: std::time::Duration = std::time::Duration::from_secs(30);

/// Reloj monótono del proceso en ms (siempre > 0)
fn reloj_ms() -> u64 {
    static EPOCA: OnceLock<std::time::Instant> = OnceLock::new();
    EPOCA.get_or_init(std::time::Instant::now).elapsed().as_millis() as u64 + 1
}

impl FuentePerfil {
    pub fn nueva() -> Arc<Self> {
        Arc::new(Self { generacion: AtomicU64::new(0), perfil: Mutex::new(None), hash: AtomicU64::new(0), pantalla_hasta_ms: AtomicU64::new(0) })
    }

    /// Hash del perfil vigente (0 = ninguno)
    pub fn hash(&self) -> u64 {
        self.hash.load(Relaxed)
    }

    /// Fija el perfil y el hash de su texto
    pub fn fijar_con_texto(&self, perfil: Option<Perfil>, texto: &str) {
        self.hash.store(if perfil.is_some() { hash_perfil(texto) } else { 0 }, Relaxed);
        self.fijar(perfil);
    }

    /// La pantalla del EQ se abrió (o sigue abierta: renovar antes de `VIGENCIA_PANTALLA`) o se cerró
    pub fn pantalla(&self, abierta: bool) {
        self.pantalla_por(abierta, VIGENCIA_PANTALLA);
    }

    pub fn pantalla_por(&self, abierta: bool, vigencia: std::time::Duration) {
        let hasta = if abierta { reloj_ms() + vigencia.as_millis() as u64 } else { 0 };
        self.pantalla_hasta_ms.store(hasta, Relaxed);
    }

    /// ¿Hay un aviso de pantalla abierta vigente?
    pub fn pantalla_abierta(&self) -> bool {
        reloj_ms() < self.pantalla_hasta_ms.load(Relaxed)
    }

    pub fn fijar(&self, perfil: Option<Perfil>) {
        if let Ok(mut p) = self.perfil.lock() {
            *p = perfil.map(Arc::new);
            self.generacion.fetch_add(1, Relaxed);
        }
    }

    pub fn leer(&self) -> (u64, Option<Arc<Perfil>>) {
        match self.perfil.lock() {
            Ok(p) => (self.generacion.load(Relaxed), p.clone()),
            Err(_) => (self.generacion.load(Relaxed), None),
        }
    }

    fn generacion(&self) -> u64 {
        self.generacion.load(Relaxed)
    }
}

pub fn fuente_global() -> Arc<FuentePerfil> {
    static GLOBAL: OnceLock<Arc<FuentePerfil>> = OnceLock::new();
    GLOBAL.get_or_init(FuentePerfil::nueva).clone()
}

/// Hash del texto de un perfil: FNV-1a de 64 bits sobre sus bytes UTF-8. La app calcula el mismo
/// (`MemoriaAdaptativo.hashPerfil`) para guardar la memoria del preamp adaptativo por perfil
pub fn hash_perfil(texto: &str) -> u64 {
    texto.as_bytes().iter().fold(0xcbf2_9ce4_8422_2325u64, |h, b| (h ^ *b as u64).wrapping_mul(0x0000_0100_0000_01b3))
}

/// El hash como lo escribe la app: 16 cifras hexadecimales en minúscula
pub fn texto_hash(h: u64) -> String {
    format!("{h:016x}")
}

/// Frecuencia de salida de la última cadena (para el resumen que se devuelve a la app)
static ULTIMA_FRECUENCIA: AtomicU64 = AtomicU64::new(48_000);

/// Lo que llama la app (por JNI): lee, valida y aplica el perfil. Devuelve el resumen o el error.
pub fn fijar_global(texto: &str) -> Value {
    match leer_perfil(texto) {
        Ok(p) => {
            let fs = ULTIMA_FRECUENCIA.load(Relaxed) as f64;
            let mut resumen = p.as_ref().map(|p| p.resumen(fs)).unwrap_or_else(|| json!({"activo": false, "plano": true}));
            if p.is_some() {
                resumen["perfil_hash"] = json!(texto_hash(hash_perfil(texto)));
            }
            fuente_global().fijar_con_texto(p, texto);
            json!({"ok": true, "ecualizador": resumen})
        }
        Err(e) => e.a_json(),
    }
}

/// La pantalla del ecualizador está abierta (la app lo avisa y lo renueva): búfer bajo
pub fn fijar_pantalla_abierta(abierta: bool) {
    fuente_global().pantalla(abierta);
}

// ---------- Procesamiento ----------

#[derive(Clone, Copy, Debug, PartialEq)]
struct Parametros {
    f: f64,
    q: f64,
    s: Option<f64>,
    g: f64,
}

impl Parametros {
    fn de(b: &Banda) -> Self {
        Self { f: b.frecuencia_hz, q: b.q, s: b.pendiente, g: b.ganancia_db }
    }

    /// Frecuencia, Q y pendiente en escala logarítmica; ganancia en dB lineal
    fn interpolar(a: &Self, b: &Self, t: f64) -> Self {
        let log = |x: f64, y: f64| (x.ln() + (y.ln() - x.ln()) * t).exp();
        Self {
            f: log(a.f, b.f),
            q: log(a.q, b.q),
            s: match (a.s, b.s) { (Some(x), Some(y)) => Some(log(x, y)), (_, y) => y },
            g: a.g + (b.g - a.g) * t,
        }
    }
}

struct Etapa {
    tipo: TipoFiltro,
    desde: Parametros,
    hacia: Parametros,
    coef: Coef,
    /// TDF-II: (s1, s2) por canal
    estado: Vec<[f64; 2]>,
}

impl Etapa {
    fn coef_de(&self, p: &Parametros, fs: f64) -> Coef {
        Coef::de(&Banda { tipo: self.tipo, frecuencia_hz: p.f, q: p.q, pendiente: p.s, ganancia_db: p.g }, fs)
    }

    /// Filtra en el lugar un trozo entrelazado de `canales` canales
    fn procesar(&mut self, trozo: &mut [f64], canales: usize) {
        if canales == 2 && self.estado.len() == 2 {
            self.procesar_estereo(trozo);
        } else {
            self.procesar_general(trozo, canales);
        }
    }

    /// Estéreo en una sola pasada: las mismas operaciones y en el mismo orden que `procesar_general`
    /// (da los mismos bits), pero las dos cadenas de cada canal van a la par y el procesador las
    /// adelanta juntas en lugar de recorrer el trozo dos veces de dos en dos
    fn procesar_estereo(&mut self, trozo: &mut [f64]) {
        let Coef { b0, b1, b2, a1, a2 } = self.coef;
        let ([mut l1, mut l2], [mut r1, mut r2]) = (self.estado[0], self.estado[1]);
        let mut frames = trozo.chunks_exact_mut(2);
        for f in &mut frames {
            let (el, er) = (f[0], f[1]);
            let yl = b0 * el + l1;
            let yr = b0 * er + r1;
            l1 = b1 * el - a1 * yl + l2;
            r1 = b1 * er - a1 * yr + r2;
            l2 = b2 * el - a2 * yl;
            r2 = b2 * er - a2 * yr;
            f[0] = yl;
            f[1] = yr;
        }
        // Un trozo que no acaba en frame completo: la muestra suelta es del izquierdo
        if let [x] = frames.into_remainder() {
            let entrada = *x;
            let y = b0 * entrada + l1;
            l1 = b1 * entrada - a1 * y + l2;
            l2 = b2 * entrada - a2 * y;
            *x = y;
        }
        let limpio = |s: f64| if s.abs() < UMBRAL_DESNORMAL { 0.0 } else { s };
        self.estado[0] = [limpio(l1), limpio(l2)];
        self.estado[1] = [limpio(r1), limpio(r2)];
    }

    fn procesar_general(&mut self, trozo: &mut [f64], canales: usize) {
        let Coef { b0, b1, b2, a1, a2 } = self.coef;
        for (ch, z) in self.estado.iter_mut().enumerate() {
            let (mut s1, mut s2) = (z[0], z[1]);
            for x in trozo.iter_mut().skip(ch).step_by(canales) {
                let entrada = *x;
                let y = b0 * entrada + s1;
                s1 = b1 * entrada - a1 * y + s2;
                s2 = b2 * entrada - a2 * y;
                *x = y;
            }
            z[0] = if s1.abs() < UMBRAL_DESNORMAL { 0.0 } else { s1 };
            z[1] = if s2.abs() < UMBRAL_DESNORMAL { 0.0 } else { s2 };
        }
    }
}

/// Un perfil compilado a una frecuencia de muestreo, con su estado y su rampa
struct Cadena {
    fs: f64,
    canales: usize,
    etapas: Vec<Etapa>,
    /// Preamp lineal al empezar y al terminar la rampa, y el que suena
    preamp_desde: f64,
    preamp_hacia: f64,
    preamp: f64,
    /// Rampa en bloques de `BLOQUE_COEF` frames (0 = sin rampa)
    paso: usize,
    pasos: usize,
}

impl Cadena {
    fn nueva(perfil: &Perfil, fs: f64, canales: usize) -> Self {
        let preamp = 10f64.powf(perfil.preamp_db(fs) / 20.0);
        let etapas = perfil.bandas.iter().map(|b| {
            let p = Parametros::de(b);
            Etapa { tipo: b.tipo, desde: p, hacia: p, coef: Coef::de(b, fs), estado: vec![[0.0; 2]; canales] }
        }).collect();
        Self { fs, canales, etapas, preamp_desde: preamp, preamp_hacia: preamp, preamp, paso: 0, pasos: 0 }
    }

    /// Mismos tipos en el mismo orden (y la misma forma de los shelves): se puede ir por rampa
    fn misma_estructura(&self, perfil: &Perfil) -> bool {
        self.etapas.len() == perfil.bandas.len()
            && self.etapas.iter().zip(&perfil.bandas).all(|(e, b)| e.tipo == b.tipo && e.hacia.s.is_some() == b.pendiente.is_some())
    }

    /// Rampa desde lo que suena ahora hacia `perfil` (misma estructura)
    fn redirigir(&mut self, perfil: &Perfil) {
        let t = self.avance();
        for (e, b) in self.etapas.iter_mut().zip(&perfil.bandas) {
            e.desde = Parametros::interpolar(&e.desde, &e.hacia, t);
            e.hacia = Parametros::de(b);
        }
        self.preamp_desde = self.preamp;
        self.preamp_hacia = 10f64.powf(perfil.preamp_db(self.fs) / 20.0);
        self.paso = 0;
        self.pasos = ((FUNDIDO_MS / 1000.0 * self.fs) / BLOQUE_COEF as f64).ceil().max(1.0) as usize;
    }

    fn avance(&self) -> f64 {
        if self.pasos == 0 { 1.0 } else { self.paso as f64 / self.pasos as f64 }
    }

    fn reiniciar_estado(&mut self) {
        for e in &mut self.etapas {
            e.estado.iter_mut().for_each(|z| *z = [0.0; 2]);
        }
    }

    /// Filtra en el lugar
    fn procesar(&mut self, datos: &mut [f64]) {
        let c = self.canales;
        for trozo in datos.chunks_mut(BLOQUE_COEF * c) {
            let frames = trozo.len() / c;
            let g0 = self.preamp;
            if self.pasos > 0 {
                self.paso += 1;
                let t = self.avance();
                let fs = self.fs;
                for e in &mut self.etapas {
                    let p = Parametros::interpolar(&e.desde, &e.hacia, t);
                    e.coef = e.coef_de(&p, fs);
                }
                self.preamp = self.preamp_desde + (self.preamp_hacia - self.preamp_desde) * t;
                if self.paso >= self.pasos {
                    // Rampa terminada: exactamente el objetivo
                    for e in &mut self.etapas {
                        e.desde = e.hacia;
                    }
                    self.preamp = self.preamp_hacia;
                    self.preamp_desde = self.preamp_hacia;
                    self.paso = 0;
                    self.pasos = 0;
                }
            }
            // Preamp por muestra (sin escalones) dentro del bloque
            let g1 = self.preamp;
            if g0 == g1 {
                if g0 != 1.0 {
                    trozo.iter_mut().for_each(|x| *x *= g0);
                }
            } else {
                for (k, frame) in trozo.chunks_mut(c).enumerate() {
                    let g = g0 + (g1 - g0) * (k + 1) as f64 / frames as f64;
                    frame.iter_mut().for_each(|x| *x *= g);
                }
            }
            for e in &mut self.etapas {
                e.procesar(trozo, c);
            }
        }
    }
}

/// Lo que suena antes de un fundido cruzado: la señal seca o una cadena
enum Origen {
    Seco,
    Cadena(Cadena),
}

struct Fundido {
    desde: Origen,
    pos: usize,
    largo: usize,
}

/// El ecualizador de una cadena de pistas (una salida, una frecuencia)
pub struct Ecualizador {
    fs: f64,
    canales: usize,
    fuente: Arc<FuentePerfil>,
    generacion: u64,
    /// Lo que suena (None = seco)
    actual: Option<Cadena>,
    /// Perfil que corresponde a `actual` (None si es seco)
    perfil: Option<Arc<Perfil>>,
    /// El que mandó la app, aunque sea plano o esté apagado (para el resumen)
    pedido: Option<Arc<Perfil>>,
    fundido: Option<Fundido>,
    /// Cambio de estructura que llegó a mitad de un fundido: se aplica al terminarlo
    pendiente: Option<Option<Arc<Perfil>>>,
    salida: Vec<f64>,
    otra: Vec<f64>,
    /// Se aplicó un perfil (o cambió el preamp adaptativo) desde la última vez que se preguntó
    cambio: bool,
    /// Preamp adaptativo (#2.14): solo con headroom automático. Si el pico real tras el EQ pasa
    /// del techo del limitador (masters recortados: la respuesta en frecuencia no lo prevé), baja
    /// lo justo, con rampa, hasta −12 dB. Nunca sube a mitad de pista: vuelve a 0 dB al empezar
    /// otra pista o al cambiar de perfil (y se mide de nuevo).
    adaptativo: Rampa,
    adaptativo_origen: &'static str,
    // ---- 0.16.0 #4C: ecualizador por pista ----
    /// Lo que pide la pista que suena: None = el global (`fuente`); Some(None) = sin EQ;
    /// Some(Some(p)) = su perfil. Mientras una pista tiene el suyo, el global no la toca.
    pista: Option<Option<Arc<Perfil>>>,
    /// Hash del perfil propio de la pista (memoria del preamp adaptativo); None = el del global
    hash_pista: Option<String>,
    /// Cambio de pista programado: se aplica dentro de `frames` frames (lo que el remuestreador
    /// aún debe de la pista anterior). Con su memoria del preamp adaptativo.
    diferido: Option<CambioPista>,
    /// Ya pasó audio por aquí (antes, un perfil se aplica de una, como al crear el ecualizador)
    procesado: bool,
}

/// Qué hizo un cambio en vivo (actualizar_pista)
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Actualizacion {
    /// Lo mismo que suena: nada que hacer
    Igual,
    /// Se aplicó ya (rampa o fundido)
    Aplicada,
    /// La frontera de la pista aún no llega: reemplaza lo que va a empezar en ella
    Programada,
}

/// Lo que pide una pista: el objetivo (None = global), su hash y la memoria del preamp adaptativo
#[derive(Clone, Debug)]
pub struct CambioPista {
    pub objetivo: Option<Option<Arc<Perfil>>>,
    pub hash: Option<String>,
    pub memoria: Option<(f64, String)>,
    pub frames: usize,
}

impl CambioPista {
    /// Del EqPista que la sesión guardó para la pista
    pub fn de(eq: &EqPista, memoria: Option<(f64, String)>, frames: usize) -> Self {
        let (objetivo, hash) = match eq {
            EqPista::Global => (None, None),
            EqPista::Ninguno | EqPista::Invalido { .. } => (Some(None), None),
            EqPista::Perfil { perfil, hash, .. } => (Some(Some(perfil.clone())), Some(hash.clone())),
        };
        Self { objetivo, hash, memoria, frames }
    }
}

/// Ganancia lineal: `desde` hasta el frame `inicio`, y de ahí a `hacia` en `largo` frames
#[derive(Clone, Copy, Debug)]
struct Rampa {
    desde: f64,
    hacia: f64,
    pos: usize,
    inicio: usize,
    largo: usize,
}

impl Rampa {
    const UNO: Rampa = Rampa { desde: 1.0, hacia: 1.0, pos: 0, inicio: 0, largo: 0 };

    /// Ganancia del frame `pos` (contado desde que empezó la rampa)
    fn en(&self, pos: usize) -> f64 {
        if pos < self.inicio {
            return self.desde;
        }
        let k = pos - self.inicio;
        if self.largo == 0 || k >= self.largo { self.hacia } else { self.desde + (self.hacia - self.desde) * (k + 1) as f64 / self.largo as f64 }
    }

    /// La del próximo frame
    fn actual(&self) -> f64 {
        self.en(self.pos)
    }

    /// Desde donde va ahora hacia `hacia`, empezando ya
    fn hacia(&mut self, hacia: f64, largo: usize) {
        *self = Rampa { desde: self.actual(), hacia, pos: 0, inicio: 0, largo };
    }

    /// Desde donde va ahora hacia `hacia`, llegando justo en el frame `llegar` del trozo que
    /// empieza (como mucho `largo` frames de rampa: si el exceso está más adelante, empieza después)
    fn llegar_en(&mut self, hacia: f64, llegar: usize, largo: usize) {
        let l = largo.min(llegar);
        *self = Rampa { desde: self.actual(), hacia, pos: 0, inicio: llegar - l, largo: l };
    }

    fn es_uno(&self) -> bool {
        self.hacia == 1.0 && self.actual() == 1.0
    }
}

impl Ecualizador {
    /// Empieza ya con el perfil vigente de `fuente`, sin fundido (no hay audio anterior)
    pub fn nuevo(fs: u32, canales: usize, fuente: Arc<FuentePerfil>) -> Self {
        ULTIMA_FRECUENCIA.store(fs as u64, Relaxed);
        let (generacion, perfil) = fuente.leer();
        let mut e = Self { fs: fs as f64, canales, fuente, generacion, actual: None, perfil: None, pedido: perfil.clone(), fundido: None, pendiente: None, salida: Vec::new(), otra: Vec::new(), cambio: true,
            pista: None, hash_pista: None, diferido: None, procesado: false,
            adaptativo: Rampa::UNO, adaptativo_origen: "NINGUNO" };
        let objetivo = perfil.filter(|p| !p.plano());
        e.actual = objetivo.as_ref().map(|p| Cadena::nueva(p, e.fs, canales));
        e.perfil = objetivo;
        e
    }

    /// ¿Cambia las muestras? (activo, en un fundido o con preamp adaptativo que aún no vuelve a
    /// 0 dB). Con false, `procesar` es la identidad.
    pub fn altera(&self) -> bool {
        self.actual.is_some() || self.fundido.is_some() || !self.adaptativo.es_uno()
    }

    /// Preamp adaptativo hacia el que va (dB, ≤ 0)
    pub fn preamp_adaptativo_db(&self) -> f64 {
        20.0 * self.adaptativo.hacia.log10()
    }

    fn largo_rampa(&self) -> usize {
        ((ADAPTATIVO_RAMPA_MS / 1000.0) * self.fs).round().max(1.0) as usize
    }

    /// Vuelve a 0 dB (con rampa) y se mide de nuevo
    fn reiniciar_adaptativo(&mut self) {
        if self.adaptativo.hacia != 1.0 {
            let largo = self.largo_rampa();
            self.adaptativo.hacia(1.0, largo);
            self.cambio = true;
        }
        self.adaptativo_origen = "NINGUNO";
    }

    /// Empieza otra pista (no una búsqueda en la misma): el preamp adaptativo vuelve a 0 dB, o
    /// arranca ya en lo que la app recuerda para esta canción con este perfil (`memoria`: dB y
    /// hash del perfil con que se midió). La memoria solo vale con headroom automático y si el
    /// hash es el del perfil vigente; si luego se mide algo más bajo, baja como siempre.
    pub fn nueva_pista(&mut self, memoria: Option<(f64, &str)>) {
        let automatico = self.perfil.as_ref().is_some_and(|p| p.preamp == Preamp::Automatico);
        // 0.16.0 #4C: con perfil propio, su hash; si no, el del global
        let vigente = self.hash_pista.clone().unwrap_or_else(|| texto_hash(self.fuente.hash()));
        match memoria {
            Some((db, hash)) if automatico && db < 0.0 && db.is_finite() && hash == vigente => {
                // De golpe en la frontera (como ReplayGain por pista): sin rampa, para que ni los
                // primeros milisegundos pasen del techo
                let objetivo = 10f64.powf(db.max(ADAPTATIVO_TOPE_DB) / 20.0);
                self.adaptativo.hacia(objetivo, 0);
                self.adaptativo_origen = "MEMORIA";
                self.cambio = true;
            }
            _ => self.reiniciar_adaptativo(),
        }
    }

    /// Resumen de lo que aplica ahora (para la foto del motor)
    pub fn resumen(&self) -> Value {
        match &self.pedido {
            Some(p) => {
                let mut r = p.resumen(self.fs);
                r["en_fundido"] = json!(self.fundido.is_some());
                let adaptativo = redondear(self.preamp_adaptativo_db());
                r["preamp_adaptativo_db"] = json!(adaptativo);
                r["preamp_adaptativo_origen"] = json!(self.adaptativo_origen);
                // 0.16.0 #4C: con perfil propio de la pista, su hash (el de la memoria del preamp)
                r["perfil_hash"] = json!(self.hash_pista.clone().unwrap_or_else(|| texto_hash(self.fuente.hash())));
                r["origen"] = json!(match &self.pista { None => "GLOBAL", Some(_) => "PISTA" });
                r["preamp_total_db"] = json!(redondear(r["preamp_db"].as_f64().unwrap_or(0.0) + adaptativo));
                r
            }
            None => json!({"activo": false, "plano": true, "en_fundido": self.fundido.is_some(), "frecuencia_referencia": self.fs as u32}),
        }
    }

    /// Lee la fuente si cambió (una lectura atómica por bloque; el candado solo al cambiar).
    /// true si se aplicó un perfil nuevo.
    pub fn revisar(&mut self) -> bool {
        if self.fuente.generacion() == self.generacion {
            return false;
        }
        // 0.16.0 #4C: una pista con su propio EQ (o sin EQ) no sigue al global
        if self.pista.is_some() {
            self.generacion = self.fuente.generacion();
            return false;
        }
        let (g, p) = self.fuente.leer();
        self.generacion = g;
        self.fijar(p);
        self.cambio = true;
        true
    }

    /// El resumen, una vez por cada perfil aplicado (None si no cambió)
    pub fn tomar_cambio(&mut self) -> Option<Value> {
        std::mem::replace(&mut self.cambio, false).then(|| self.resumen())
    }

    fn fijar(&mut self, perfil: Option<Arc<Perfil>>) {
        // Otro perfil: el preamp adaptativo se mide de nuevo
        self.reiniciar_adaptativo();
        self.pedido = perfil.clone();
        let objetivo = perfil.filter(|p| !p.plano());
        // Misma estructura: rampa de parámetros (también a mitad de un fundido)
        if let (Some(c), Some(p)) = (self.actual.as_mut(), objetivo.as_ref()) {
            if c.misma_estructura(p) {
                c.redirigir(p);
                self.perfil = objetivo;
                self.pendiente = None;
                return;
            }
        }
        if self.fundido.is_some() {
            self.pendiente = Some(objetivo);
            return;
        }
        if self.actual.is_none() && objetivo.is_none() {
            self.perfil = None;
            return;
        }
        let desde = match self.actual.take() {
            Some(c) => Origen::Cadena(c),
            None => Origen::Seco,
        };
        let largo = ((FUNDIDO_MS / 1000.0) * self.fs).round().max(1.0) as usize;
        self.fundido = Some(Fundido { desde, pos: 0, largo });
        self.actual = objetivo.as_ref().map(|p| Cadena::nueva(p, self.fs, self.canales));
        self.perfil = objetivo;
    }

    // ---------- 0.16.0 #4C: ecualizador por pista y la frontera ----------

    /// El perfil que le toca a una objetivo (None = el global vigente)
    fn perfil_de(&mut self, objetivo: &Option<Option<Arc<Perfil>>>) -> Option<Arc<Perfil>> {
        match objetivo {
            Some(p) => p.clone(),
            None => {
                let (g, p) = self.fuente.leer();
                self.generacion = g;
                p
            }
        }
    }

    /// ¿Lo que pide la pista es lo que ya suena? (mismo perfil, o los dos sin EQ)
    fn mismo(&mut self, objetivo: &Option<Option<Arc<Perfil>>>) -> bool {
        let p = self.perfil_de(objetivo);
        match (&p, &self.pedido) {
            (None, None) => true,
            (Some(a), Some(b)) => Arc::ptr_eq(a, b) || **a == **b,
            _ => false,
        }
    }

    /// Empieza una pista (al decodificar su primera muestra). Si pide lo mismo que suena, NO se
    /// toca nada (ni rampa ni reinicio de filtros) y solo se reinicia el preamp adaptativo, como
    /// siempre. Si pide otra cosa, el cambio se programa a `frames` frames (lo que el remuestreador
    /// todavía debe de la anterior: así empieza justo en la primera muestra de la pista) y usa la
    /// rampa o el fundido de siempre. true si el perfil cambia.
    pub fn empezar_pista(&mut self, cambio: CambioPista) -> bool {
        self.diferido = None;
        if self.mismo(&cambio.objetivo) {
            self.pista = cambio.objetivo;
            self.hash_pista = cambio.hash;
            self.nueva_pista(cambio.memoria.as_ref().map(|(db, h)| (*db, h.as_str())));
            return false;
        }
        if cambio.frames == 0 || !self.procesado {
            self.aplicar(cambio);
        } else {
            self.diferido = Some(cambio);
        }
        true
    }

    fn aplicar(&mut self, cambio: CambioPista) {
        let perfil = self.perfil_de(&cambio.objetivo);
        self.pista = cambio.objetivo;
        self.hash_pista = cambio.hash;
        if self.procesado {
            self.fijar(perfil);
        } else {
            // Nada sonó todavía: de una, sin fundido (como al crear el ecualizador)
            self.pedido = perfil.clone();
            let objetivo = perfil.filter(|p| !p.plano());
            self.actual = objetivo.as_ref().map(|p| Cadena::nueva(p, self.fs, self.canales));
            self.perfil = objetivo;
            self.fundido = None;
            self.pendiente = None;
        }
        self.cambio = true;
        self.nueva_pista(cambio.memoria.as_ref().map(|(db, h)| (*db, h.as_str())));
    }

    /// La app cambió el EQ de la pista que se decodifica (nativeFijarEcualizadorPista): si hay un
    /// cambio programado (la frontera aún no llega) se reemplaza; si no, se aplica ya con rampa o
    /// fundido. No toca la memoria del preamp adaptativo (es la misma pista).
    pub fn actualizar_pista(&mut self, objetivo: Option<Option<Arc<Perfil>>>, hash: Option<String>) -> Actualizacion {
        if let Some(d) = self.diferido.as_mut() {
            d.objetivo = objetivo;
            d.hash = hash;
            return Actualizacion::Programada;
        }
        if self.mismo(&objetivo) {
            self.pista = objetivo;
            self.hash_pista = hash;
            return Actualizacion::Igual;
        }
        let perfil = self.perfil_de(&objetivo);
        self.pista = objetivo;
        self.hash_pista = hash;
        self.fijar(perfil);
        self.cambio = true;
        Actualizacion::Aplicada
    }

    /// Recién creado: todavía no pasó audio por él
    pub fn fresco(&self) -> bool {
        !self.procesado
    }

    /// Frames que faltan para el cambio programado (None si no hay)
    pub fn frames_para_cambio(&self) -> Option<usize> {
        self.diferido.as_ref().map(|d| d.frames)
    }

    /// Búsqueda: el audio de antes ya no sigue. Estado a cero y sin fundido pendiente.
    pub fn reiniciar(&mut self) {
        // Un cambio de pista programado ya no tiene audio anterior que terminar: va ya
        if let Some(d) = self.diferido.take() {
            let perfil = self.perfil_de(&d.objetivo);
            self.pista = d.objetivo.clone();
            self.hash_pista = d.hash.clone();
            self.pedido = perfil.clone();
            self.pendiente = Some(perfil);
            self.cambio = true;
            self.nueva_pista(d.memoria.as_ref().map(|(db, h)| (*db, h.as_str())));
        }
        self.fundido = None;
        if let Some(p) = self.pendiente.take() {
            let objetivo = p.filter(|p| !p.plano());
            self.actual = objetivo.as_ref().map(|p| Cadena::nueva(p, self.fs, self.canales));
            self.perfil = objetivo;
        }
        if let Some(c) = self.actual.as_mut() {
            c.reiniciar_estado();
        }
    }

    /// Procesa un trozo entrelazado. Sin ecualizador (apagado o plano) devuelve `datos` tal cual.
    pub fn procesar<'a>(&'a mut self, datos: &'a [f64]) -> &'a [f64] {
        self.procesar_con_marca(datos).0
    }

    /// Como `procesar`, y además si este trozo se alteró (false = salió tal cual). Copia el trozo
    /// (para quien solo tiene una referencia); la cadena usa `procesar_en`, sin copiar.
    pub fn procesar_con_marca<'a>(&'a mut self, datos: &'a [f64]) -> (&'a [f64], bool) {
        let mut salida = std::mem::take(&mut self.salida);
        salida.clear();
        salida.extend_from_slice(datos);
        let alterado = self.procesar_en(&mut salida);
        self.salida = salida;
        if alterado { (&self.salida, true) } else { (datos, false) }
    }

    /// Filtra en el lugar (0.16.0 #4D: sin copiar el trozo; solo un fundido necesita la señal de
    /// antes). true si se alteró. Con un cambio de pista programado dentro de este trozo, se parte
    /// justo ahí: lo de antes con el perfil de la pista anterior y lo de después con el nuevo
    /// (rampa o fundido desde esa muestra).
    pub fn procesar_en(&mut self, datos: &mut [f64]) -> bool {
        let frames = datos.len() / self.canales.max(1);
        let Some(faltan) = self.diferido.as_ref().map(|d| d.frames) else {
            return self.procesar_trozo(datos);
        };
        if faltan > frames {
            // La frontera está más adelante: todo este trozo es de la pista anterior
            if let Some(d) = self.diferido.as_mut() { d.frames -= frames; }
            return self.procesar_trozo(datos);
        }
        // La frontera cae en este trozo (o justo al final): se parte ahí
        let (antes, despues) = datos.split_at_mut(faltan * self.canales);
        let m1 = self.procesar_trozo(antes);
        if let Some(d) = self.diferido.take() { self.aplicar(d); }
        let m2 = !despues.is_empty() && self.procesar_trozo(despues);
        m1 || m2
    }

    fn procesar_trozo(&mut self, datos: &mut [f64]) -> bool {
        if !datos.is_empty() {
            self.procesado = true;
        }
        self.revisar();
        if !self.altera() {
            return false;
        }
        // Un fundido mezcla con la cadena anterior: necesita la señal sin filtrar
        if self.fundido.is_some() {
            self.otra.clear();
            self.otra.extend_from_slice(datos);
        }
        if let Some(c) = self.actual.as_mut() {
            c.procesar(datos);
        }
        if let Some(f) = self.fundido.as_mut() {
            if let Origen::Cadena(c) = &mut f.desde {
                c.procesar(&mut self.otra);
            }
            // Cruce lineal (las dos ramas vienen de la misma señal: sin bache de nivel)
            for (k, (nuevo, viejo)) in datos.chunks_mut(self.canales).zip(self.otra.chunks(self.canales)).enumerate() {
                let t = ((f.pos + k + 1) as f64 / f.largo as f64).min(1.0);
                for (n, v) in nuevo.iter_mut().zip(viejo) {
                    *n = v + (*n - v) * t;
                }
            }
            f.pos += datos.len() / self.canales;
            if f.pos >= f.largo {
                self.fundido = None;
                if let Some(p) = self.pendiente.take() {
                    self.fijar(p);
                }
            }
        }
        self.adaptar(datos);
        true
    }

    /// Preamp adaptativo: mide el pico de lo que salió del EQ (antes de esta ganancia) y, si
    /// pasa del techo del limitador, baja el objetivo lo justo; luego aplica la rampa
    fn adaptar(&mut self, datos: &mut [f64]) {
        let automatico = self.perfil.as_ref().is_some_and(|p| p.preamp == Preamp::Automatico);
        if automatico {
            // Constantes (antes: dos powf por trozo)
            let (techo, tope) = (*TECHO_LINEAL, *TOPE_ADAPTATIVO_LINEAL);
            let pico = datos.iter().fold(0f64, |m, x| m.max(x.abs()));
            let necesario = if pico > 0.0 { (techo / pico).max(tope) } else { 1.0 };
            if necesario < self.adaptativo.hacia - 1e-12 {
                // La rampa termina ANTES de la primera muestra que pasaría con la ganancia de
                // ahora (el trozo entero está a la vista): nada de él llega al limitador sobre el techo
                let ahora = self.adaptativo.actual().max(self.adaptativo.hacia);
                let primero = datos.chunks(self.canales)
                    .position(|f| f.iter().any(|x| x.abs() * ahora > techo))
                    .unwrap_or(0);
                let largo = self.largo_rampa();
                self.adaptativo.llegar_en(necesario, primero, largo);
                self.adaptativo_origen = "MEDICION";
                self.cambio = true;
            }
        }
        if self.adaptativo.es_uno() {
            return;
        }
        let r = self.adaptativo;
        for (k, frame) in datos.chunks_mut(self.canales).enumerate() {
            let g = r.en(r.pos + k);
            frame.iter_mut().for_each(|x| *x *= g);
        }
        let frames = datos.len() / self.canales;
        self.adaptativo.pos = (r.pos + frames).min(r.inicio + r.largo);
    }
}

/// Techo del limitador y tope del preamp adaptativo, lineales (se calculan una vez)
static TECHO_LINEAL: std::sync::LazyLock<f64> = std::sync::LazyLock::new(|| 10f64.powf(crate::limitador::TECHO_DBFS / 20.0));
static TOPE_ADAPTATIVO_LINEAL: std::sync::LazyLock<f64> = std::sync::LazyLock::new(|| 10f64.powf(ADAPTATIVO_TOPE_DB / 20.0));

#[cfg(test)]
// 0.7071 en las pruebas es la Q que escriben los perfiles, no la constante 1/√2
#[allow(clippy::approx_constant)]
mod pruebas {
    use super::*;

    /// El camino estéreo de una sola pasada da exactamente los mismos bits que el general
    #[test]
    fn etapa_estereo_igual_que_la_general() {
        let banda = Banda { tipo: TipoFiltro::Pico, frecuencia_hz: 1000.0, q: 1.0, pendiente: None, ganancia_db: 6.0 };
        let nueva = || Etapa { tipo: TipoFiltro::Pico, desde: Parametros::de(&banda), hacia: Parametros::de(&banda), coef: Coef::de(&banda, 48_000.0), estado: vec![[0.0; 2]; 2] };
        let (mut a, mut b) = (nueva(), nueva());
        let mut semilla = 12345u64;
        for largo in [480usize, 481, 2, 1, 1024] {
            let senal: Vec<f64> = (0..largo).map(|_| {
                semilla = semilla.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407);
                (semilla >> 11) as f64 / (1u64 << 53) as f64 * 2.0 - 1.0
            }).collect();
            let (mut x, mut y) = (senal.clone(), senal);
            a.procesar_estereo(&mut x);
            b.procesar_general(&mut y, 2);
            assert!(x.iter().zip(&y).all(|(p, q)| p.to_bits() == q.to_bits()), "largo {largo}");
            assert_eq!(a.estado, b.estado);
        }
    }

    /// 0.16.0 #1: los perfiles de ejemplo que también lee la app (PerfilEqTest). Los válidos se
    /// leen; los de error, con el código de su nombre (`error_<CODIGO>_…`).
    #[test]
    fn curva_de_respuesta_para_la_interfaz() {
        let perfil = r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[
            {"tipo":"PICO","frecuencia_hz":1000,"q":1.0,"ganancia_db":6.0},
            {"tipo":"PASO_ALTO","frecuencia_hz":30,"q":0.7071}]}}"#;
        let c = curva_respuesta(perfil, 48_000, 129);
        let f: Vec<f64> = c["frecuencias_hz"].as_array().unwrap().iter().map(|v| v.as_f64().unwrap()).collect();
        assert_eq!(f.len(), 129);
        assert_eq!(f[0], 20.0);
        assert!((f[128] - 20_000.0).abs() < 0.5);
        assert!(f.windows(2).all(|w| w[1] > w[0]));
        let bandas: Vec<f64> = c["bandas_db"].as_array().unwrap().iter().map(|v| v.as_f64().unwrap()).collect();
        // La misma respuesta que suena: en 1 kHz, la de respuesta_db con el perfil leído
        let p = leer_perfil(perfil).unwrap().unwrap();
        let i = f.iter().position(|x| (*x - 1000.0).abs() / 1000.0 < 0.03).unwrap();
        assert!((bandas[i] - respuesta_db(&p.bandas, 48_000.0, f[i])).abs() < 0.01);
        assert!(bandas[i] > 5.5);
        // Cada punto, exactamente la respuesta que suena (calculada una sola vez por banda), en las
        // frecuencias sin redondear
        let (lo, hi) = (FRECUENCIA_MIN_HZ.ln(), FRECUENCIA_MAX_HZ.min(48_000.0 * 0.49).ln());
        for k in 0..129 {
            let fk = (lo + (hi - lo) * k as f64 / 128.0).exp();
            assert_eq!(bandas[k], redondear(respuesta_db(&p.bandas, 48_000.0, fk)), "punto {k}");
        }
        assert!(bandas[0] < -3.0, "el paso alto corta en 20 Hz: {}", bandas[0]);
        // Preamp automático: −pico; lo que suena nunca pasa de 0 dB
        assert!((c["preamp_db"].as_f64().unwrap() + c["pico_db"].as_f64().unwrap()).abs() < 0.01);
        assert!(c["total_db"].as_array().unwrap().iter().all(|v| v.as_f64().unwrap() <= 0.01));
        assert_eq!(c["por_banda_db"].as_array().unwrap().len(), 2);
        assert_eq!(c["suena"], true);
        // A 44.1 kHz la curva llega a 0.49·fs (no a 20 kHz)
        let c = curva_respuesta(perfil, 44_100, 10);
        let ultima = c["frecuencias_hz"].as_array().unwrap().last().unwrap().as_f64().unwrap();
        assert!((ultima - 20_000.0).abs() < 0.5);
        let c = curva_respuesta(perfil, 32_000, 10);
        assert!((c["frecuencias_hz"].as_array().unwrap().last().unwrap().as_f64().unwrap() - 15_680.0).abs() < 0.5);
        // Apagado: las bandas se dibujan, pero no suena nada
        let apagado = perfil.replacen("\"version\":1", "\"version\":1,\"activo\":false", 1);
        let c = curva_respuesta(&apagado, 48_000, 16);
        assert_eq!(c["suena"], false);
        assert!(c["total_db"].as_array().unwrap().iter().all(|v| v.as_f64().unwrap() == 0.0));
        // Sin perfil: plano; perfil inválido: el error de siempre
        assert_eq!(curva_respuesta("", 48_000, 4)["bandas"], 0);
        assert_eq!(curva_respuesta("{", 48_000, 4)["error"]["codigo"], "JSON_INVALIDO");
        // Puntos acotados
        assert_eq!(curva_respuesta(perfil, 48_000, 1)["frecuencias_hz"].as_array().unwrap().len(), 2);
        assert_eq!(curva_respuesta(perfil, 48_000, 0)["frecuencias_hz"].as_array().unwrap().len(), 256);
        assert_eq!(curva_respuesta(perfil, 48_000, 99_999)["frecuencias_hz"].as_array().unwrap().len(), CURVA_PUNTOS_MAX);
    }

    #[test]
    fn archivos_de_ejemplo_de_perfiles() {
        let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/ecualizador/perfiles");
        let mut vistos = 0;
        for e in std::fs::read_dir(&dir).unwrap() {
            let ruta = e.unwrap().path();
            let nombre = ruta.file_name().unwrap().to_string_lossy().to_string();
            if !nombre.ends_with(".json") { continue; }
            let texto = std::fs::read_to_string(&ruta).unwrap();
            let r = leer_perfil(&texto);
            if nombre.starts_with("valido_") {
                assert!(matches!(r, Ok(Some(_))), "{nombre}: {r:?}");
            } else {
                let codigo = nombre.trim_start_matches("error_").trim_end_matches(".json");
                let err = r.expect_err(&nombre);
                assert!(codigo.starts_with(err.codigo), "{nombre}: dio {} ({})", err.codigo, err.mensaje);
            }
            vistos += 1;
        }
        assert!(vistos >= 25, "solo {vistos} archivos");
    }

    fn banda(tipo: TipoFiltro, f: f64, q: f64, g: f64) -> Banda {
        Banda { tipo, frecuencia_hz: f, q, pendiente: None, ganancia_db: g }
    }

    fn perfil(bandas: Vec<Banda>, preamp: Preamp) -> Perfil {
        Perfil { activo: true, modo: Modo::Parametrico, preamp, bandas }
    }

    fn cerca(a: f64, b: f64, tol: f64) -> bool {
        (a - b).abs() <= tol
    }

    /// Seno estéreo entrelazado
    fn seno(f: f64, fs: f64, frames: usize, amp: f64) -> Vec<f64> {
        (0..frames).flat_map(|i| {
            let v = amp * (2.0 * std::f64::consts::PI * f * i as f64 / fs).sin();
            [v, v]
        }).collect()
    }

    fn con_perfil(fs: u32, p: Option<Perfil>) -> (Ecualizador, Arc<FuentePerfil>) {
        let fuente = FuentePerfil::nueva();
        fuente.fijar(p);
        (Ecualizador::nuevo(fs, 2, fuente.clone()), fuente)
    }

    fn procesar_todo(eq: &mut Ecualizador, datos: &[f64], trozo: usize) -> Vec<f64> {
        let mut out = Vec::new();
        for t in datos.chunks(trozo * 2) {
            out.extend_from_slice(eq.procesar(t));
        }
        out
    }

    fn salto_maximo(v: &[f64]) -> f64 {
        v.chunks(2).map(|f| f[0]).collect::<Vec<_>>().windows(2).map(|w| (w[1] - w[0]).abs()).fold(0.0, f64::max)
    }

    // ---- Coeficientes ----

    #[test]
    fn coeficientes_de_referencia_rbj() {
        // Calculados aparte con las fórmulas del cookbook
        let c = Coef::de(&banda(TipoFiltro::Pico, 1000.0, 1.0, 6.0), 48_000.0);
        let r = [1.043953086990335, -1.8953207239365961, 0.8677222847598566, -1.8953207239365961, 0.9116753717501915];
        for (x, y) in [c.b0, c.b1, c.b2, c.a1, c.a2].iter().zip(r) {
            assert!(cerca(*x, y, 1e-12), "{x} vs {y}");
        }
        let c = Coef::de(&banda(TipoFiltro::ShelfBajo, 100.0, 0.7071, -4.0), 44_100.0);
        let r = [0.9976778757747934, -1.9774397659591187, 0.9799213267851635, -1.9773931392678887, 0.9776458292511869];
        for (x, y) in [c.b0, c.b1, c.b2, c.a1, c.a2].iter().zip(r) {
            assert!(cerca(*x, y, 1e-12), "{x} vs {y}");
        }
    }

    #[test]
    fn el_pico_da_su_ganancia_en_el_centro() {
        for fs in [44_100.0, 48_000.0, 96_000.0, 192_000.0] {
            for (f, q, g) in [(31.25, 1.41, 12.0), (1000.0, 0.7, -9.0), (8000.0, 4.0, 15.0), (16000.0, 1.41, -12.0)] {
                let c = Coef::de(&banda(TipoFiltro::Pico, f, q, g), fs);
                assert!(cerca(a_db(c.magnitud(f, fs)), g, 0.01), "fs {fs} f {f}: {}", a_db(c.magnitud(f, fs)));
            }
        }
    }

    #[test]
    fn shelves_llegan_a_su_ganancia_y_a_cero_del_otro_lado() {
        let fs = 48_000.0;
        let bajo = Coef::de(&banda(TipoFiltro::ShelfBajo, 200.0, 0.7071, 6.0), fs);
        assert!(cerca(a_db(bajo.magnitud(10.0, fs)), 6.0, 0.05));
        assert!(cerca(a_db(bajo.magnitud(15_000.0, fs)), 0.0, 0.05));
        // RBJ: a la frecuencia del shelf, la mitad de la ganancia
        assert!(cerca(a_db(bajo.magnitud(200.0, fs)), 3.0, 0.05));
        let alto = Coef::de(&banda(TipoFiltro::ShelfAlto, 5000.0, 0.7071, -8.0), fs);
        assert!(cerca(a_db(alto.magnitud(20_000.0, fs)), -8.0, 0.3));
        assert!(cerca(a_db(alto.magnitud(20.0, fs)), 0.0, 0.05));
        // Con pendiente S = 1 (la más empinada sin sobrepaso) también llega
        let s = Coef::de(&Banda { tipo: TipoFiltro::ShelfBajo, frecuencia_hz: 200.0, q: 0.7071, pendiente: Some(1.0), ganancia_db: 6.0 }, fs);
        assert!(cerca(a_db(s.magnitud(10.0, fs)), 6.0, 0.05));
        assert!(cerca(a_db(s.magnitud(200.0, fs)), 3.0, 0.05));
    }

    #[test]
    fn pasos_notch_y_paso_todo() {
        let fs = 48_000.0;
        let q = std::f64::consts::FRAC_1_SQRT_2;
        let pb = Coef::de(&banda(TipoFiltro::PasoBajo, 1000.0, q, 0.0), fs);
        assert!(cerca(a_db(pb.magnitud(1000.0, fs)), -3.01, 0.02));
        assert!(cerca(a_db(pb.magnitud(20.0, fs)), 0.0, 0.01));
        let pa = Coef::de(&banda(TipoFiltro::PasoAlto, 1000.0, q, 0.0), fs);
        assert!(cerca(a_db(pa.magnitud(1000.0, fs)), -3.01, 0.02));
        assert!(a_db(pa.magnitud(50.0, fs)) < -40.0);
        let bp = Coef::de(&banda(TipoFiltro::PasoBanda, 2000.0, 2.0, 0.0), fs);
        assert!(cerca(a_db(bp.magnitud(2000.0, fs)), 0.0, 0.01));
        let no = Coef::de(&banda(TipoFiltro::Notch, 3000.0, 10.0, 0.0), fs);
        assert!(a_db(no.magnitud(3000.0, fs)) < -100.0);
        let ap = Coef::de(&banda(TipoFiltro::PasoTodo, 500.0, 1.0, 0.0), fs);
        for f in [20.0, 500.0, 5000.0, 20_000.0] {
            assert!(cerca(ap.magnitud(f, fs), 1.0, 1e-9));
        }
    }

    #[test]
    fn todos_los_filtros_son_estables_en_los_extremos() {
        for fs in [44_100.0, 48_000.0, 96_000.0, 192_000.0, 384_000.0] {
            for tipo in TipoFiltro::TODOS {
                for f in [20.0, 100.0, 1000.0, 10_000.0, 20_000.0] {
                    for q in [Q_MIN, 0.7071, 4.0, tipo.q_max()] {
                        for g in [-GANANCIA_PARAMETRICO_DB, 0.0, GANANCIA_PARAMETRICO_DB] {
                            let c = Coef::de(&banda(tipo, f, q, g), fs);
                            assert!(c.estable(), "{tipo:?} fs {fs} f {f} q {q} g {g}: {c:?}");
                            assert!([c.b0, c.b1, c.b2, c.a1, c.a2].iter().all(|x| x.is_finite()));
                        }
                    }
                    for s in [PENDIENTE_MIN, PENDIENTE_MAX] {
                        if tipo.es_shelf() {
                            let c = Coef::de(&Banda { tipo, frecuencia_hz: f, q: 1.0, pendiente: Some(s), ganancia_db: 15.0 }, fs);
                            assert!(c.estable(), "{tipo:?} S {s}");
                        }
                    }
                }
            }
        }
    }

    #[test]
    fn la_tabla_apo_va_y_vuelve() {
        for t in TipoFiltro::TODOS {
            assert_eq!(TipoFiltro::desde_codigo_apo(t.codigo_apo()), Some(t));
        }
        assert_eq!(TipoFiltro::desde_codigo_apo("pk"), Some(TipoFiltro::Pico));
        assert_eq!(TipoFiltro::desde_codigo_apo("LSC"), Some(TipoFiltro::ShelfBajo));
        assert_eq!(TipoFiltro::desde_codigo_apo("XX"), None);
    }

    // ---- Perfil ----

    /// Todas arriba lo mismo: la curva queda pareja, sin que unas vecinas se sumen más que otras
    #[test]
    fn las_12_bandas_se_suman_parejo() {
        let bandas: Vec<Banda> = CENTROS_GRAFICO.iter().map(|&f| Banda { tipo: TipoFiltro::Pico, frecuencia_hz: f, q: Q_GRAFICO, pendiente: None, ganancia_db: 6.0 }).collect();
        for fs in [44_100.0, 48_000.0, 192_000.0] {
            let pico = pico_db(&bandas, fs);
            assert!((8.0..9.5).contains(&pico), "a {fs} Hz: {pico:.2} dB");
        }
    }

    #[test]
    fn perfil_grafico_de_12_bandas() {
        let p = leer_perfil(r#"{"version":1,"modo":"GRAFICO","grafico":{"ganancias_db":[1,0,0,0,0,0,0,0,0,0,0,-2]},"campo_futuro":"se ignora"}"#).unwrap().unwrap();
        assert_eq!(p.bandas.iter().map(|b| b.frecuencia_hz).collect::<Vec<_>>(), CENTROS_GRAFICO);
        assert_eq!((p.bandas[0].ganancia_db, p.bandas[11].ganancia_db), (1.0, -2.0));
        assert!(p.bandas.iter().all(|b| b.tipo == TipoFiltro::Pico && b.q == Q_GRAFICO));
        assert_eq!(p.preamp, Preamp::Automatico);
        assert!(p.activo);
        assert!(!p.plano());
    }

    #[test]
    fn perfil_parametrico_con_todos_los_tipos() {
        let p = leer_perfil(r#"{"version":1,"modo":"PARAMETRICO","preamp":{"modo":"MANUAL","db":-6},
            "parametrico":{"bandas":[
              {"tipo":"PICO","frecuencia_hz":1000,"q":1,"ganancia_db":3},
              {"tipo":"SHELF_BAJO","frecuencia_hz":105,"q":0.7,"ganancia_db":5.5},
              {"tipo":"SHELF_ALTO","frecuencia_hz":10000,"pendiente":0.8,"ganancia_db":-2},
              {"tipo":"PASO_ALTO","frecuencia_hz":25},
              {"tipo":"PASO_BAJO","frecuencia_hz":18000,"q":0.5},
              {"tipo":"PASO_BANDA","frecuencia_hz":2000,"q":2},
              {"tipo":"NOTCH","frecuencia_hz":60,"q":30},
              {"tipo":"PASO_TODO","frecuencia_hz":300,"q":0.7},
              {"tipo":"PICO","frecuencia_hz":5000,"q":2,"ganancia_db":9,"activa":false}]}}"#).unwrap().unwrap();
        assert_eq!(p.bandas.len(), 8, "la inactiva no suena");
        assert_eq!(p.preamp, Preamp::Manual { db: -6.0 });
        assert_eq!(p.bandas[2].pendiente, Some(0.8));
        assert!(cerca(p.bandas[3].q, std::f64::consts::FRAC_1_SQRT_2, 1e-12), "sin Q: Butterworth");
        assert_eq!(p.bandas[5].ganancia_db, 0.0);
    }

    #[test]
    fn errores_de_perfil() {
        let codigo = |t: &str| leer_perfil(t).unwrap_err().codigo;
        assert_eq!(codigo("{no es json"), "JSON_INVALIDO");
        assert_eq!(codigo(r#"{"modo":"GRAFICO"}"#), "SIN_VERSION");
        assert_eq!(codigo(r#"{"version":2,"modo":"GRAFICO"}"#), "VERSION_DESCONOCIDA");
        assert_eq!(codigo(r#"{"version":1,"modo":"GRAFICO"}"#), "FALTA_SECCION");
        assert_eq!(codigo(r#"{"version":1,"modo":"GRAFICO","grafico":{"ganancias_db":[0,0,0,0,0,0,0,0,0]}}"#), "BANDAS_NO_ADMITIDAS");
        assert_eq!(codigo(r#"{"version":1,"modo":"GRAFICO","grafico":{"ganancias_db":[13,0,0,0,0,0,0,0,0,0,0,0]}}"#), "FUERA_DE_RANGO");
        assert_eq!(codigo(r#"{"version":1,"modo":"GRAFICO","preamp":{"modo":"MANUAL","db":20},"grafico":{"ganancias_db":[0,0,0,0,0,0,0,0,0,0,0,0]}}"#), "FUERA_DE_RANGO");
        assert_eq!(codigo(r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":10,"q":1}]}}"#), "FUERA_DE_RANGO");
        assert_eq!(codigo(r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":100,"q":11}]}}"#), "FUERA_DE_RANGO");
        assert_eq!(codigo(r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":100,"pendiente":0.5}]}}"#), "FUERA_DE_RANGO");
        assert_eq!(codigo(r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"ZUMBIDO","frecuencia_hz":100}]}}"#), "PERFIL_INVALIDO");
        let muchas = format!(r#"{{"version":1,"modo":"PARAMETRICO","parametrico":{{"bandas":[{}]}}}}"#,
            vec![r#"{"tipo":"PICO","frecuencia_hz":100}"#; 17].join(","));
        assert_eq!(codigo(&muchas), "DEMASIADAS_BANDAS");
        assert_eq!(leer_perfil("  ").unwrap(), None);
    }

    #[test]
    fn plano_y_no_plano() {
        let cero = |t| banda(t, 1000.0, 1.0, 0.0);
        assert!(perfil(vec![cero(TipoFiltro::Pico), cero(TipoFiltro::ShelfAlto)], Preamp::Automatico).plano());
        assert!(perfil(vec![cero(TipoFiltro::Pico)], Preamp::Manual { db: 0.0 }).plano());
        assert!(!perfil(vec![cero(TipoFiltro::Pico)], Preamp::Manual { db: -1.0 }).plano(), "el preamp manual cambia las muestras");
        assert!(!perfil(vec![cero(TipoFiltro::PasoTodo)], Preamp::Automatico).plano(), "paso todo cambia la fase");
        assert!(!perfil(vec![cero(TipoFiltro::PasoAlto)], Preamp::Automatico).plano());
        let mut apagado = perfil(vec![banda(TipoFiltro::Pico, 1000.0, 1.0, 9.0)], Preamp::Automatico);
        apagado.activo = false;
        assert!(apagado.plano());
    }

    // ---- Headroom ----

    #[test]
    fn el_preamp_automatico_deja_la_respuesta_bajo_0_db() {
        let fs = 48_000.0;
        // Dos bandas vecinas que se suman: el pico pasa de la ganancia de cada una
        let p = perfil(vec![banda(TipoFiltro::Pico, 1000.0, 1.0, 6.0), banda(TipoFiltro::Pico, 1500.0, 1.0, 6.0)], Preamp::Automatico);
        let pico = pico_db(&p.bandas, fs);
        assert!(pico > 6.0, "las bandas se suman: {pico}");
        assert!(cerca(p.preamp_db(fs), -pico, 1e-12));
        let (lo, hi) = (20f64.ln(), 20_000f64.ln());
        for i in 0..2000 {
            let f = (lo + (hi - lo) * i as f64 / 1999.0).exp();
            assert!(respuesta_db(&p.bandas, fs, f) + p.preamp_db(fs) <= 0.01, "{f} Hz");
        }
        // Solo cortes: no hace falta bajar nada
        let corte = perfil(vec![banda(TipoFiltro::Pico, 1000.0, 1.0, -6.0)], Preamp::Automatico);
        assert_eq!(corte.preamp_db(fs), 0.0);
        // Manual: exactamente lo pedido
        assert_eq!(perfil(vec![banda(TipoFiltro::Pico, 1000.0, 1.0, 6.0)], Preamp::Manual { db: 2.5 }).preamp_db(fs), 2.5);
    }

    #[test]
    fn un_seno_a_escala_completa_en_el_pico_no_pasa_de_0_dbfs() {
        let fs = 48_000.0;
        let p = perfil(vec![banda(TipoFiltro::Pico, 1000.0, 2.0, 12.0)], Preamp::Automatico);
        let (mut eq, _) = con_perfil(48_000, Some(p));
        let out = procesar_todo(&mut eq, &seno(1000.0, fs, 48_000, 1.0), 512);
        // Régimen estacionario (sin el transitorio del arranque)
        let pico = out[48_000..].iter().fold(0f64, |m, x| m.max(x.abs()));
        assert!(pico <= 1.0 + 1e-6, "{pico}");
        // El adaptativo (#2.14) deja el pico justo en el techo del limitador, sin bajar de más
        assert!(pico > techo() * 0.999, "el preamp no baja de más: {pico}");
    }

    // ---- Procesamiento ----

    #[test]
    fn apagado_o_plano_deja_las_muestras_intactas() {
        let datos = seno(440.0, 48_000.0, 4096, 0.7);
        let mut apagado = perfil(vec![banda(TipoFiltro::Pico, 1000.0, 1.0, 9.0)], Preamp::Automatico);
        apagado.activo = false;
        for p in [None, Some(apagado), Some(perfil(vec![banda(TipoFiltro::Pico, 1000.0, 1.0, 0.0)], Preamp::Automatico))] {
            let (mut eq, _) = con_perfil(48_000, p);
            assert!(!eq.altera());
            let out = eq.procesar(&datos);
            assert!(std::ptr::eq(out, datos.as_slice()), "ni siquiera se copia");
        }
    }

    #[test]
    fn partir_en_trozos_da_exactamente_lo_mismo() {
        // Como una frontera gapless: el estado sigue de un trozo al otro
        let p = perfil(vec![banda(TipoFiltro::Pico, 200.0, 0.7, 6.0), banda(TipoFiltro::ShelfAlto, 8000.0, 0.7, -3.0), banda(TipoFiltro::PasoTodo, 1000.0, 1.0, 0.0)], Preamp::Automatico);
        let datos: Vec<f64> = (0..20_000).map(|i| ((i * 7919) % 2001) as f64 / 1000.0 - 1.0).collect();
        let (mut a, _) = con_perfil(44_100, Some(p.clone()));
        let entero = a.procesar(&datos).to_vec();
        let (mut b, _) = con_perfil(44_100, Some(p));
        let mut partido = Vec::new();
        let mut i = 0;
        for n in [1usize, 31, 32, 33, 1000, 4097, 9999].iter().cycle() {
            if i >= datos.len() { break; }
            let fin = (i + n * 2).min(datos.len());
            partido.extend_from_slice(b.procesar(&datos[i..fin]));
            i = fin;
        }
        assert_eq!(entero, partido);
    }

    #[test]
    fn mover_la_ganancia_va_por_rampa_sin_saltos() {
        let fs = 48_000.0;
        let banda_en = |g| perfil(vec![banda(TipoFiltro::Pico, 1000.0, 1.0, g)], Preamp::Manual { db: 0.0 });
        let (mut eq, fuente) = con_perfil(48_000, Some(banda_en(-12.0)));
        let datos = seno(1000.0, fs, 48_000, 0.25);
        let mut out = procesar_todo(&mut eq, &datos[..48_000], 256);
        fuente.fijar(Some(banda_en(12.0)));
        out.extend(procesar_todo(&mut eq, &datos[48_000..], 256));
        // El salto máximo entre muestras nunca pasa del de un seno de la amplitud final
        let amp_final = 0.25 * 10f64.powf(12.0 / 20.0);
        let limite = amp_final * 2.0 * std::f64::consts::PI * 1000.0 / fs * 1.05;
        assert!(salto_maximo(&out) <= limite, "{} > {limite}", salto_maximo(&out));
        // Y termina exactamente en el objetivo
        let pico = out[out.len() - 9600..].iter().fold(0f64, |m, x| m.max(x.abs()));
        assert!(cerca(pico, amp_final, amp_final * 0.01), "{pico} vs {amp_final}");
    }

    #[test]
    fn encender_apagar_y_cambiar_de_estructura_van_por_fundido() {
        let fs = 48_000.0;
        let datos = seno(1000.0, fs, 96_000, 0.25);
        let (mut eq, fuente) = con_perfil(48_000, None);
        let mut out = procesar_todo(&mut eq, &datos[..24_000], 100);
        // Encender (desde seco): +12 dB
        fuente.fijar(Some(perfil(vec![banda(TipoFiltro::Pico, 1000.0, 1.0, 12.0)], Preamp::Manual { db: 0.0 })));
        out.extend(procesar_todo(&mut eq, &datos[24_000..72_000], 100));
        assert!(eq.altera());
        // Cambiar de estructura: otro tipo
        fuente.fijar(Some(perfil(vec![banda(TipoFiltro::ShelfBajo, 2000.0, 0.7, 12.0)], Preamp::Manual { db: 0.0 })));
        out.extend(procesar_todo(&mut eq, &datos[72_000..120_000], 100));
        // Apagar: vuelve a seco y después ya no procesa
        fuente.fijar(None);
        out.extend(procesar_todo(&mut eq, &datos[120_000..], 100));
        assert!(!eq.altera());
        let amp_max = 0.25 * 10f64.powf(12.0 / 20.0);
        let limite = amp_max * 2.0 * std::f64::consts::PI * 1000.0 / fs * 1.05;
        assert!(salto_maximo(&out) <= limite, "{} > {limite}", salto_maximo(&out));
        // Al final, seco: exactamente la entrada
        assert_eq!(&out[out.len() - 1000..], &datos[datos.len() - 1000..]);
    }

    #[test]
    fn cambios_seguidos_a_mitad_de_un_fundido_terminan_en_el_ultimo() {
        let fs = 48_000;
        let (mut eq, fuente) = con_perfil(fs, None);
        let datos = seno(300.0, fs as f64, 48_000, 0.3);
        let ultimo = perfil(vec![banda(TipoFiltro::PasoAlto, 500.0, 0.7071, 0.0)], Preamp::Automatico);
        fuente.fijar(Some(perfil(vec![banda(TipoFiltro::Pico, 1000.0, 1.0, 6.0)], Preamp::Automatico)));
        procesar_todo(&mut eq, &datos[..200], 100);
        fuente.fijar(Some(perfil(vec![banda(TipoFiltro::Notch, 1000.0, 5.0, 0.0)], Preamp::Automatico)));
        procesar_todo(&mut eq, &datos[200..400], 100);
        fuente.fijar(Some(ultimo.clone()));
        let out = procesar_todo(&mut eq, &datos[400..], 100);
        // Ya en régimen: igual (a precisión numérica) que una cadena nueva con el último perfil
        let (mut ref_eq, _) = con_perfil(fs, Some(ultimo));
        let referencia = procesar_todo(&mut ref_eq, &datos[400..], 100);
        let n = out.len();
        for (a, b) in out[n - 4000..].iter().zip(&referencia[n - 4000..]) {
            assert!(cerca(*a, *b, 1e-9), "{a} vs {b}");
        }
    }

    #[test]
    fn en_silencio_el_estado_llega_a_cero() {
        let p = perfil(vec![banda(TipoFiltro::Pico, 100.0, 10.0, 12.0)], Preamp::Automatico);
        let (mut eq, _) = con_perfil(48_000, Some(p));
        procesar_todo(&mut eq, &seno(100.0, 48_000.0, 4800, 1.0), 480);
        procesar_todo(&mut eq, &vec![0.0; 2 * 480_000], 480);
        let c = eq.actual.as_ref().unwrap();
        assert!(c.etapas.iter().all(|e| e.estado.iter().all(|z| z[0] == 0.0 && z[1] == 0.0)), "sin subnormales");
    }

    #[test]
    fn la_busqueda_borra_el_estado() {
        let p = perfil(vec![banda(TipoFiltro::Pico, 100.0, 10.0, 12.0)], Preamp::Automatico);
        let (mut eq, _) = con_perfil(48_000, Some(p.clone()));
        procesar_todo(&mut eq, &seno(100.0, 48_000.0, 4800, 1.0), 480);
        eq.reiniciar();
        let datos = seno(250.0, 48_000.0, 2000, 0.5);
        let a = eq.procesar(&datos).to_vec();
        let (mut nuevo, _) = con_perfil(48_000, Some(p));
        assert_eq!(a, nuevo.procesar(&datos));
    }

    #[test]
    fn resumen_para_la_app() {
        let fuente = FuentePerfil::nueva();
        fuente.fijar(leer_perfil(r#"{"version":1,"modo":"GRAFICO","grafico":{"ganancias_db":[0,0,0,0,0,0,0,6,0,0,0,0]}}"#).unwrap());
        let eq = Ecualizador::nuevo(48_000, 2, fuente);
        let r = eq.resumen();
        assert_eq!(r["activo"], true);
        assert_eq!(r["modo"], "GRAFICO");
        assert_eq!(r["bandas"], 12);
        assert!(r["preamp_db"].as_f64().unwrap() < -5.9);
    }

    /// Costo en la PC (no es el del teléfono): `cargo test --release -- --ignored costo --nocapture`
    #[test]
    #[ignore]
    fn costo_por_frame() {
        for (fs, n) in [(48_000u32, 12usize), (192_000, 12), (48_000, 16)] {
            let bandas = (0..n).map(|k| banda(TipoFiltro::Pico, 30.0 * 2f64.powi(k as i32 % 10), 1.4, 3.0)).collect();
            let (mut eq, _) = con_perfil(fs, Some(perfil(bandas, Preamp::Automatico)));
            let datos = seno(1000.0, fs as f64, fs as usize * 10, 0.5);
            let t = std::time::Instant::now();
            procesar_todo(&mut eq, &datos, 1024);
            let ns = t.elapsed().as_nanos() as f64 / (fs as f64 * 10.0);
            println!("{n} bandas a {fs} Hz: {ns:.1} ns por frame estéreo ({:.3} % de un núcleo)", ns * fs as f64 / 1e7);
        }
    }

    #[test]
    fn el_aviso_de_pantalla_caduca_si_no_se_renueva() {
        let f = FuentePerfil::nueva();
        assert!(!f.pantalla_abierta());
        f.pantalla_por(true, std::time::Duration::from_millis(60));
        assert!(f.pantalla_abierta());
        std::thread::sleep(std::time::Duration::from_millis(30));
        f.pantalla_por(true, std::time::Duration::from_millis(60)); // renovado
        std::thread::sleep(std::time::Duration::from_millis(40));
        assert!(f.pantalla_abierta(), "la renovación extiende el plazo");
        std::thread::sleep(std::time::Duration::from_millis(40));
        assert!(!f.pantalla_abierta(), "sin renovar vuelve solo a 1 s");
        f.pantalla(true);
        f.pantalla(false);
        assert!(!f.pantalla_abierta());
    }

    /// Los perfiles de prueba, en todas las parejas y en cuatro momentos: el resultado en
    /// régimen es el de una cadena nueva con el perfil final (nunca queda un preamp viejo)
    #[test]
    fn cambiar_entre_perfiles_nunca_deja_un_preamp_viejo() {
        let perfiles = [
            r#"{"version":1,"modo":"GRAFICO","grafico":{"ganancias_db":[0,0,0,0,0,0,0,0,0,0,0,0]}}"#,
            r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"SHELF_BAJO","frecuencia_hz":120,"q":0.7071,"ganancia_db":6}]}}"#,
            r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":1500,"q":1,"ganancia_db":-9}]}}"#,
            r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PASO_ALTO","frecuencia_hz":200,"q":0.7071}]}}"#,
            r#"{"version":1,"modo":"GRAFICO","grafico":{"ganancias_db":[6,6,0,0,0,0,0,0,0,0,0,0]}}"#,
            "",
        ];
        // El preamp automático del de graves sí se calcula
        assert!(cerca(leer_perfil(perfiles[1]).unwrap().unwrap().preamp_db(48_000.0), -6.0, 0.01));
        let datos = seno(40.0, 48_000.0, 48_000, 0.5);
        let regimen = |eq: &mut Ecualizador| {
            let out = procesar_todo(eq, &datos, 512);
            out[out.len() - 9600..].iter().fold(0f64, |m, x| m.max(x.abs()))
        };
        for a in 0..perfiles.len() {
            for b in 0..perfiles.len() {
                for antes in [0usize, 1, 3, 30] {
                    let (mut eq, fuente) = con_perfil(48_000, leer_perfil(perfiles[a]).unwrap());
                    procesar_todo(&mut eq, &datos[..antes * 1024], 512);
                    fuente.fijar(leer_perfil(perfiles[b]).unwrap());
                    let obtenido = regimen(&mut eq);
                    let (mut nuevo, _) = con_perfil(48_000, leer_perfil(perfiles[b]).unwrap());
                    let esperado = regimen(&mut nuevo);
                    assert!(cerca(obtenido, esperado, 1e-6), "{a} → {b} tras {antes} trozos: {obtenido} vs {esperado}");
                }
            }
        }
    }

    // ---- Preamp adaptativo (#2.14) ----

    /// Master «ladrillo»: ruido con mucho grave, recortado a ±1 (RMS ~ −4 dBFS)
    fn master_recortado(frames: usize) -> Vec<f64> {
        let mut x: u64 = 0x9E37_79B9_7F4A_7C15;
        let (mut b1, mut b2) = (0.0f64, 0.0f64);
        let crudo: Vec<f64> = (0..frames).map(|_| {
            x ^= x << 13; x ^= x >> 7; x ^= x << 17;
            let w = (x as f64 / u64::MAX as f64) * 2.0 - 1.0;
            b1 = 0.995 * b1 + 0.05 * w;
            b2 = 0.9 * b2 + 0.1 * w;
            3.0 * b1 + 1.5 * b2 + 0.3 * w
        }).collect();
        let pk = crudo.iter().fold(0f64, |m, a| m.max(a.abs()));
        crudo.iter().flat_map(|a| { let y = (a / pk * 4.0).clamp(-1.0, 1.0); [y, y] }).collect()
    }

    const CORTE_EN_MEDIOS: &str = r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":1500,"q":1,"ganancia_db":-9}]}}"#;

    fn techo() -> f64 {
        10f64.powf(crate::limitador::TECHO_DBFS / 20.0)
    }

    #[test]
    fn el_adaptativo_atrapa_los_picos_de_un_master_recortado_y_nunca_sube() {
        let datos = master_recortado(480_000);
        let (mut eq, _) = con_perfil(48_000, leer_perfil(CORTE_EN_MEDIOS).unwrap());
        let mut salida = Vec::new();
        let mut anterior = 0.0;
        for t in datos.chunks(1024) {
            salida.extend_from_slice(eq.procesar(t));
            let db = eq.preamp_adaptativo_db();
            assert!(db <= anterior + 1e-12, "subió a mitad de pista: {anterior} → {db}");
            anterior = db;
        }
        assert!(anterior < -0.5 && anterior >= ADAPTATIVO_TOPE_DB, "{anterior}");
        let sobre = salida.iter().filter(|x| x.abs() > techo() + 1e-9).count() as f64 / salida.len() as f64;
        assert!(sobre < 0.002, "{:.3} % sobre el techo (sin adaptativo: ~15 %)", sobre * 100.0);
        assert_eq!(eq.resumen()["preamp_adaptativo_origen"], "MEDICION");
    }

    #[test]
    fn con_preamp_manual_el_adaptativo_no_toca_nada() {
        let manual = r#"{"version":1,"modo":"PARAMETRICO","preamp":{"modo":"MANUAL","db":0},"parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":1500,"q":1,"ganancia_db":-9}]}}"#;
        let (mut eq, _) = con_perfil(48_000, leer_perfil(manual).unwrap());
        procesar_todo(&mut eq, &master_recortado(96_000), 1024);
        assert_eq!(eq.preamp_adaptativo_db(), 0.0);
        assert_eq!(eq.resumen()["preamp_adaptativo_origen"], "NINGUNO");
    }

    #[test]
    fn el_adaptativo_no_baja_de_menos_12_db() {
        let fuerte: Vec<f64> = master_recortado(48_000).iter().map(|x| x * 20.0).collect();
        let (mut eq, _) = con_perfil(48_000, leer_perfil(CORTE_EN_MEDIOS).unwrap());
        procesar_todo(&mut eq, &fuerte, 1024);
        assert!(cerca(eq.preamp_adaptativo_db(), ADAPTATIVO_TOPE_DB, 1e-9));
    }

    #[test]
    fn otra_pista_u_otro_perfil_vuelven_a_0_db_con_rampa() {
        let datos = master_recortado(96_000);
        let (mut eq, fuente) = con_perfil(48_000, leer_perfil(CORTE_EN_MEDIOS).unwrap());
        procesar_todo(&mut eq, &datos, 1024);
        assert!(eq.preamp_adaptativo_db() < -0.5);
        eq.nueva_pista(None);
        assert_eq!(eq.preamp_adaptativo_db(), 0.0);
        assert_eq!(eq.resumen()["preamp_adaptativo_origen"], "NINGUNO");
        // La subida va por rampa de 50 ms: el primer frame casi no cambia
        assert!(eq.adaptativo.en(0) < 0.95);
        assert_eq!(eq.adaptativo.largo, 2_400);
        procesar_todo(&mut eq, &datos, 1024);
        assert!(eq.preamp_adaptativo_db() < -0.5, "se mide de nuevo");
        fuente.fijar(leer_perfil(r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PASO_ALTO","frecuencia_hz":200,"q":0.7071}]}}"#).unwrap());
        eq.procesar(&datos[..2048]);
        assert_eq!(eq.resumen()["modo"], "PARAMETRICO");
        assert!(eq.resumen()["preamp_adaptativo_db"].as_f64().unwrap() <= 0.0);
    }

    #[test]
    fn apagar_el_eq_con_adaptativo_termina_exacto_en_la_entrada() {
        let datos = master_recortado(96_000);
        let (mut eq, fuente) = con_perfil(48_000, leer_perfil(CORTE_EN_MEDIOS).unwrap());
        procesar_todo(&mut eq, &datos, 1024);
        assert!(eq.preamp_adaptativo_db() < -0.5);
        fuente.fijar(None);
        let out = procesar_todo(&mut eq, &datos, 1024);
        assert!(!eq.altera(), "volvió a 0 dB y se salta");
        assert_eq!(&out[out.len() - 4096..], &datos[datos.len() - 4096..]);
    }

    // ---- Memoria del preamp adaptativo (#3.7) ----

    #[test]
    fn hash_del_perfil_fnv1a_64_igual_que_en_la_app() {
        // Vectores de FNV-1a de 64 bits (la app usa los mismos en MemoriaAdaptativoTest)
        assert_eq!(texto_hash(hash_perfil("")), "cbf29ce484222325");
        assert_eq!(texto_hash(hash_perfil("a")), "af63dc4c8601ec8c");
        assert_eq!(texto_hash(hash_perfil("ñ")), texto_hash(hash_perfil("ñ")));
        assert_ne!(hash_perfil(CORTE_EN_MEDIOS), hash_perfil(""));
    }

    fn con_texto(texto: &str) -> (Ecualizador, Arc<FuentePerfil>) {
        let fuente = FuentePerfil::nueva();
        fuente.fijar_con_texto(leer_perfil(texto).unwrap(), texto);
        (Ecualizador::nuevo(48_000, 2, fuente.clone()), fuente)
    }

    #[test]
    fn la_memoria_arranca_la_pista_en_el_valor_recordado() {
        let (mut eq, _) = con_texto(CORTE_EN_MEDIOS);
        let hash = texto_hash(hash_perfil(CORTE_EN_MEDIOS));
        eq.nueva_pista(Some((-3.0, &hash)));
        assert!(cerca(eq.preamp_adaptativo_db(), -3.0, 1e-9));
        assert_eq!(eq.resumen()["preamp_adaptativo_origen"], "MEMORIA");
        assert_eq!(eq.resumen()["perfil_hash"], hash.as_str());
        // Con lo recordado ya no hace falta bajar más: nada pasa del techo y sigue diciendo MEMORIA
        let out = procesar_todo(&mut eq, &master_recortado(96_000)[4_800..], 1024);
        assert!(out.iter().all(|x| x.abs() <= techo() + 1e-9));
        assert_eq!(eq.resumen()["preamp_adaptativo_origen"], "MEMORIA");
        // Una memoria fuera del tope se lleva a −12 dB
        eq.nueva_pista(Some((-30.0, &hash)));
        assert!(cerca(eq.preamp_adaptativo_db(), ADAPTATIVO_TOPE_DB, 1e-9));
    }

    #[test]
    fn la_memoria_de_otro_perfil_o_con_preamp_manual_no_se_usa() {
        let (mut eq, _) = con_texto(CORTE_EN_MEDIOS);
        eq.nueva_pista(Some((-3.0, "0000000000000000")));
        assert_eq!(eq.preamp_adaptativo_db(), 0.0);
        assert_eq!(eq.resumen()["preamp_adaptativo_origen"], "NINGUNO");
        let manual = r#"{"version":1,"modo":"PARAMETRICO","preamp":{"modo":"MANUAL","db":0},"parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":1500,"q":1,"ganancia_db":-9}]}}"#;
        let (mut eq, _) = con_texto(manual);
        eq.nueva_pista(Some((-3.0, &texto_hash(hash_perfil(manual)))));
        assert_eq!(eq.preamp_adaptativo_db(), 0.0);
    }

    // ---- 0.16.0 #4C: el EQ de cada pista y la frontera ----

    fn cambio(perfil: Option<Option<Perfil>>, frames: usize) -> CambioPista {
        CambioPista { objetivo: perfil.map(|p| p.map(Arc::new)), hash: None, memoria: None, frames }
    }

    fn corte() -> Perfil {
        perfil(vec![banda(TipoFiltro::Pico, 1000.0, 1.0, -6.0)], Preamp::Automatico)
    }

    fn dos_bandas() -> Perfil {
        perfil(vec![banda(TipoFiltro::Pico, 3000.0, 2.0, -4.0), banda(TipoFiltro::Pico, 200.0, 1.0, -3.0)], Preamp::Automatico)
    }

    /// Partir el trozo en la frontera da exactamente lo mismo que procesar hasta ahí y cambiar a
    /// mano: con cualquier tamaño de trozo, la frontera en cualquier punto (también en el borde)
    #[test]
    fn el_cambio_diferido_parte_el_trozo_justo_en_la_frontera() {
        let x = seno(997.0, 48_000.0, 20_000, 0.5);
        for (nombre, otro) in [("fundido", Some(dos_bandas())), ("rampa", Some(perfil(vec![banda(TipoFiltro::Pico, 2500.0, 1.5, -5.0)], Preamp::Automatico))), ("sin EQ", None)] {
            for &(inicio, diferido) in &[(4_096usize, 1usize), (4_096, 777), (4_096, 4_096), (4_000, 96), (3_000, 5_000), (4_096, 8_192)] {
                // Referencia: hasta la frontera con el perfil de A, luego el de B sin diferir
                let (mut r, _) = con_perfil(48_000, Some(corte()));
                let frontera = inicio + diferido;
                let mut esperado = procesar_todo(&mut r, &x[..frontera * 2], 512);
                assert!(r.empezar_pista(cambio(Some(otro.clone()), 0)));
                esperado.extend(procesar_todo(&mut r, &x[frontera * 2..], 512));
                for trozo in [1usize, 37, 512, 4_096] {
                    let (mut e, _) = con_perfil(48_000, Some(corte()));
                    // La pista B empieza a decodificarse en `inicio`; su audio sale `diferido` después
                    let mut obtenido = procesar_todo(&mut e, &x[..inicio * 2], 512);
                    assert!(e.empezar_pista(cambio(Some(otro.clone()), diferido)));
                    assert_eq!(e.frames_para_cambio(), Some(diferido));
                    // Trozos de `trozo` mientras no pasen la frontera; luego uno que la cruza (o que
                    // empieza justo en ella) y termina 512 después, como el primero de la referencia
                    let mut k = inicio;
                    while k + trozo <= frontera {
                        obtenido.extend_from_slice(e.procesar(&x[k * 2..(k + trozo) * 2]));
                        k += trozo;
                    }
                    obtenido.extend_from_slice(e.procesar(&x[k * 2..(frontera + 512) * 2]));
                    assert_eq!(e.frames_para_cambio(), None, "{nombre}: el cambio se aplicó en la frontera");
                    obtenido.extend(procesar_todo(&mut e, &x[(frontera + 512) * 2..], 512));
                    assert_eq!(obtenido.len(), esperado.len());
                    let distinta = obtenido.iter().zip(&esperado).position(|(a, b)| a.to_bits() != b.to_bits());
                    assert_eq!(distinta, None, "{nombre}: frontera {frontera} (inicio {inicio} + {diferido}), trozos de {trozo}");
                }
            }
        }
    }

    /// Un trozo que cruza la frontera se parte en ella: lo de antes con A, lo de después con B
    #[test]
    fn un_trozo_que_cruza_la_frontera_se_parte_en_ella() {
        let x = seno(997.0, 48_000.0, 8_192, 0.5);
        let (mut r, _) = con_perfil(48_000, Some(corte()));
        let mut esperado = r.procesar(&x[..1_000 * 2]).to_vec();
        r.empezar_pista(cambio(Some(Some(dos_bandas())), 0));
        esperado.extend_from_slice(r.procesar(&x[1_000 * 2..]));
        let (mut e, _) = con_perfil(48_000, Some(corte()));
        let mut obtenido = e.procesar(&x[..600 * 2]).to_vec();
        e.empezar_pista(cambio(Some(Some(dos_bandas())), 400));
        // Un solo trozo de 600 a 8192: se parte en el frame 1000
        obtenido.extend_from_slice(e.procesar(&x[600 * 2..]));
        assert!(obtenido.iter().zip(&esperado).all(|(a, b)| a.to_bits() == b.to_bits()));
    }

    /// Mismo perfil (aunque sea otra copia): nada se toca, ni con frames diferidos
    #[test]
    fn el_mismo_perfil_no_cambia_nada() {
        let x = seno(997.0, 48_000.0, 6_000, 0.5);
        let (mut r, _) = con_perfil(48_000, Some(corte()));
        let esperado = procesar_todo(&mut r, &x, 333);
        let (mut e, _) = con_perfil(48_000, Some(corte()));
        let mut obtenido = procesar_todo(&mut e, &x[..2_000 * 2], 333);
        assert!(!e.empezar_pista(cambio(Some(Some(corte())), 123)));
        assert_eq!(e.frames_para_cambio(), None);
        // Y volver al global (que es el mismo) tampoco
        assert!(!e.empezar_pista(cambio(None, 50)));
        obtenido.extend(procesar_todo(&mut e, &x[2_000 * 2..], 333));
        assert!(obtenido.iter().zip(&esperado).all(|(a, b)| a.to_bits() == b.to_bits()));
    }

    /// La primera pista toma su perfil de una (sin fundido: nada sonó todavía)
    #[test]
    fn la_primera_pista_toma_su_perfil_sin_fundido() {
        let x = seno(997.0, 48_000.0, 6_000, 0.5);
        let (mut r, _) = con_perfil(48_000, Some(dos_bandas()));
        let esperado = procesar_todo(&mut r, &x, 512);
        let (mut e, _) = con_perfil(48_000, Some(corte()));
        assert!(e.fresco());
        assert!(e.empezar_pista(cambio(Some(Some(dos_bandas())), 0)));
        let obtenido = procesar_todo(&mut e, &x, 512);
        assert!(!e.fresco());
        assert!(obtenido.iter().zip(&esperado).all(|(a, b)| a.to_bits() == b.to_bits()));
    }

    /// Búsqueda con el cambio aún pendiente: el audio de A ya no sigue, B va con el suyo ya
    #[test]
    fn busqueda_con_el_cambio_pendiente_aplica_el_de_b() {
        let x = seno(997.0, 48_000.0, 4_000, 0.5);
        let (mut e, _) = con_perfil(48_000, Some(corte()));
        procesar_todo(&mut e, &x, 512);
        e.empezar_pista(cambio(Some(Some(dos_bandas())), 10_000));
        e.reiniciar();
        assert_eq!(e.frames_para_cambio(), None);
        assert_eq!(e.resumen()["bandas"], 2);
        assert_eq!(e.resumen()["origen"], "PISTA");
        // Sale como B desde cero, sin fundido
        let (mut r, _) = con_perfil(48_000, Some(dos_bandas()));
        let esperado = procesar_todo(&mut r, &x, 512);
        let obtenido = procesar_todo(&mut e, &x, 512);
        assert!(obtenido.iter().zip(&esperado).all(|(a, b)| a.to_bits() == b.to_bits()));
    }

    /// Con perfil propio el global no la toca; al volver al global, lo sigue otra vez
    #[test]
    fn con_perfil_propio_el_global_no_toca_la_pista() {
        let (mut e, fuente) = con_perfil(48_000, Some(corte()));
        let x = seno(997.0, 48_000.0, 2_000, 0.5);
        procesar_todo(&mut e, &x, 512);
        e.empezar_pista(cambio(Some(Some(dos_bandas())), 0));
        fuente.fijar(None);
        procesar_todo(&mut e, &x, 512);
        assert_eq!(e.resumen()["bandas"], 2);
        // Cambio en vivo de la pista: a lo global (que ahora es nada)
        e.actualizar_pista(None, None);
        procesar_todo(&mut e, &x, 512);
        assert_eq!(e.resumen()["activo"], false);
        fuente.fijar(Some(corte()));
        procesar_todo(&mut e, &x, 512);
        assert_eq!(e.resumen()["bandas"], 1);
        assert_eq!(e.resumen()["origen"], "GLOBAL");
    }

    /// Cambio en vivo con la frontera aún pendiente: reemplaza lo que va a empezar
    #[test]
    fn cambio_en_vivo_antes_de_la_frontera_reemplaza_el_pendiente() {
        let (mut e, _) = con_perfil(48_000, Some(corte()));
        let x = seno(997.0, 48_000.0, 2_000, 0.5);
        procesar_todo(&mut e, &x, 512);
        e.empezar_pista(cambio(Some(Some(dos_bandas())), 500));
        e.actualizar_pista(Some(None), None);
        assert_eq!(e.frames_para_cambio(), Some(500));
        procesar_todo(&mut e, &x, 512);
        procesar_todo(&mut e, &x, 512);
        assert_eq!(e.resumen()["activo"], false, "B quedó sin EQ (lo último que pidió la app)");
    }
}
