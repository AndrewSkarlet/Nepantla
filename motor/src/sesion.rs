//! Una sesión = una reproducción, de abrir el archivo hasta que termina.
//! El hilo de la sesión decodifica, llena el búfer, vigila los contadores del
//! callback y los convierte en eventos (el callback nunca registra nada).

use std::collections::VecDeque;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, AtomicU8, Ordering::Relaxed};
use std::sync::{Arc, Condvar, Mutex};
use std::time::{Duration, Instant};

use crate::crossfeed::{Crossfeed, Nivel as NivelCrossfeed};
use crate::efectos::{Ajuste as AjusteEfectos, Efectos};
use crate::salida::bufer::{self, Escritor, Lector};
use symphonia::core::io::MediaSource;
use serde::Serialize;
use serde_json::json;

use crate::contratos::*;
use crate::decodificador::{self, Abierto, Entrega, FinDecodificacion};
use crate::diagnostico::eventos::{codigo, registro, Modulo, Nivel};
use crate::diagnostico::informe::{self, InformeMotor, SeccionDecodificador, SeccionDsp};
use crate::diagnostico::metricas::{frames_a_ms, CapacidadBackend, Metricas};
use crate::remuestreo::{CalidadSoxr, FaseSoxr, Remuestreador};
use crate::salida::codigos::{texto_rendimiento, RENDIMIENTO_BAJA_LATENCIA, RENDIMIENTO_NINGUNO};
use crate::salida::plan::PlanSalida;
use crate::salida::{Backend, Compartido, FlujoActivo, Peticion};

mod cruce;
pub use cruce::CRUCE_MAXIMO_MS;

/// Qué pasó con la conversión de frecuencia en esta sesión
#[derive(Clone, Debug, Serialize)]
pub struct InfoRemuestreo {
    /// Más de 2 canales llevados a estéreo (downmix ITU): la señal ya no es la del archivo
    pub downmix: bool,
    pub solicitado: Remuestreador,
    pub descripcion: String,
    /// ACTIVO | NO_NECESARIO | NO_SOLICITADO | SIN_DESTINO | ERROR
    pub estado: &'static str,
    pub motor: Option<String>,
    pub entrada_hz: u32,
    pub salida_hz: u32,
    pub retardo_frames: Option<f64>,
    pub nota: Option<String>,
    /// Vaciado final del filtro: COMPLETO | NO_EJECUTADO | ERROR (null si no hay remuestreo activo)
    pub vaciado: Option<&'static str>,
    /// Frames que entregó el vaciado final
    pub frames_vaciado: Option<u64>,
    /// Ganancia aplicada antes de remuestrear (dB); null si no hay remuestreo. Es el
    /// margen efectivo: si ReplayGain ya baja la señal, solo lo que faltaba del pedido
    pub margen_db: Option<f64>,
    /// Margen pedido en Ajustes (0..−9 dB)
    pub margen_pedido_db: Option<f64>,
    /// Limitador suave con anticipación después del remuestreo (null si no hay remuestreo)
    pub limitador: Option<bool>,
    /// Muestras (por canal) a las que el limitador bajó la ganancia
    pub muestras_limitadas: u64,
    /// Pico tras el remuestreo, antes del limitador (solo con limitador)
    pub pico_previo_dbfs: Option<f64>,
    /// ReplayGain de esta pista (se aplica en f64 antes del margen y del remuestreo)
    pub ganancia: Option<crate::replaygain::InfoGanancia>,
    /// De esta pista, medido en f64 justo antes de convertir a 32 bits (después de SoXR y del
    /// margen si hay remuestreo): muestras que se recortaron y pico
    pub muestras_saturadas: u64,
    pub pico: Option<f64>,
    pub pico_dbfs: Option<f64>,
    /// Nivel RMS de la pista, medido en el mismo punto que el pico (bloque 6)
    pub rms_dbfs: Option<f64>,
    /// 0.15.0 #4: el formato de salida guarda exactas las muestras del archivo (p. ej. float de
    /// 32 bits no guarda un entero de 32). Sin remuestreo ni EQ, decide si es «bit-perfect».
    pub salida_exacta: Option<bool>,
    /// 0.15.0 #6: lo que pidió el plan para esta pista (antes de los respaldos) y lo que se usa
    pub formato_pedido: Option<String>,
    pub formato_salida: Option<String>,
    pub frecuencia_pedida: Option<u32>,
    /// Nivel del crossfeed que lleva la pista (null = ninguno)
    pub crossfeed: Option<&'static str>,
    /// 0.42.0: los efectos que lleva la pista, en texto (null = ninguno)
    pub efectos: Option<String>,
}

impl InfoRemuestreo {
    /// ReplayGain cambia la señal: ganancia activa distinta de 0 dB
    pub fn rg_altera(&self) -> bool {
        self.ganancia.as_ref().is_some_and(|g| g.activa() && g.ganancia_db.abs() > 1e-9)
    }

    /// Lo que Core le hace a la señal además del ecualizador (para «dsp» del informe)
    pub fn modulos_dsp(&self) -> Vec<String> {
        let mut v = Vec::new();
        if let Some(g) = self.ganancia.as_ref().filter(|_| self.rg_altera()) {
            v.push(format!("ReplayGain {:+.2} dB", g.ganancia_db).replace('-', "−"));
        }
        if self.downmix {
            v.push("Downmix ITU-R BS.775 a estéreo".into());
        }
        if let Some(n) = self.crossfeed {
            v.push(format!("Crossfeed {n}"));
        }
        if let Some(e) = &self.efectos {
            v.push(format!("Efectos: {e}"));
        }
        if self.limitador == Some(true) {
            v.push("Limitador suave con anticipación".into());
        }
        v
    }
}

/// Precisión interna del remuestreador. Todos calculan en f64; si libsoxr dijera otra cosa, manda él
pub fn bits_de_remuestreo(r: &Remuestreador, motor: Option<&str>) -> u32 {
    match r {
        Remuestreador::Soxr { .. } if motor.is_some_and(|m| m.contains("cr32") || m.contains("vr32")) => 32,
        Remuestreador::Soxr { .. } | Remuestreador::RubatoFft | Remuestreador::RubatoSinc { .. } => 64,
        Remuestreador::Ninguno => 0,
    }
}

/// 0.15.0 #4: ¿las muestras del archivo caben exactas en el formato de salida? Float de 32 bits:
/// enteros hasta 24 bits y float de 32 (los códecs con pérdida entregan f32). Entero de 16: solo
/// archivos de 16 bits o menos. Entero de 24: solo enteros de hasta 24. Entero de 32: solo enteros (0.19.0: un float de 32 o lo que
/// entrega un códec con pérdida se redondea al pasar a entero, no es exacto).
pub fn exacta_en_formato(formato_muestra: Option<&str>, bits: Option<u32>, formato_salida: i32) -> bool {
    use crate::salida::codigos::{FORMATO_FLOTANTE, FORMATO_I16, FORMATO_I24};
    let flotante = formato_muestra.is_some_and(|f| f.starts_with("FLOTANTE"));
    let hasta = |max: u32| match formato_muestra {
        Some(f) if f.starts_with("FLOTANTE") => f == "FLOTANTE_32" && max >= 24,
        Some(f) => f.rsplit('_').next().and_then(|n| n.parse::<u32>().ok()).is_some_and(|b| b <= max),
        // Sin formato declarado: con pérdida (llega en f32) o por los bits del archivo
        None => bits.map_or(max >= 24, |b| b <= max),
    };
    match formato_salida {
        FORMATO_FLOTANTE => hasta(24),
        FORMATO_I16 => hasta(16),
        // Sin formato ni bits declarados es un códec con pérdida: llega en float
        FORMATO_I24 => !flotante && (formato_muestra.is_some() || bits.is_some()) && hasta(24),
        _ => match formato_muestra {
            Some(_) => !flotante,
            // Sin formato declarado: con los bits del archivo es entero; sin ellos, con pérdida
            None => bits.is_some_and(|b| b <= 32),
        },
    }
}

pub static SIGUIENTE_SESION: AtomicU64 = AtomicU64::new(1);

/// Lo necesario para abrir una pista: un lector y su extensión. `token` lo pone la
/// app para saber de qué canción habla el motor (0 = sin token).
pub struct Fuente {
    pub token: u64,
    pub lector: Box<dyn MediaSource>,
    pub extension: String,
    /// Ajustes de ReplayGain y análisis guardado para esta pista (None = sin ReplayGain)
    pub ganancia: Option<crate::replaygain::PeticionGanancia>,
    /// Nombre del archivo para los avisos (None = no se sabe)
    pub nombre: Option<String>,
    /// Ajustes de la conversión DSD (0.20.0): los que la app tenía al pedir la pista
    pub dsd: crate::dsd::OpcionesDsd,
}

impl Fuente {
    pub fn con_dsd(mut self, dsd: crate::dsd::OpcionesDsd) -> Self {
        self.dsd = dsd;
        self
    }

    pub fn con_ganancia(mut self, ganancia: Option<crate::replaygain::PeticionGanancia>) -> Self {
        self.ganancia = ganancia;
        self
    }
}

/// Error de UNA pista (no de la sesión): la app decide si salta, reintenta o reabre
#[derive(Clone, Debug, Serialize)]
pub struct ErrorPista {
    pub token: u64,
    /// CODEC_NO_SOPORTADO | ARCHIVO_CORRUPTO | ERROR_LECTURA | ERROR_INICIALIZACION_DECODIFICADOR
    /// | ERROR_DECODIFICACION | ERROR_SALIDA_AUDIO
    pub categoria: &'static str,
    pub codigo: &'static str,
    pub mensaje: String,
    /// PREPARACION | APERTURA | DECODIFICACION | SALIDA
    pub fase: &'static str,
}

impl ErrorPista {
    fn de(token: u64, e: &ErrorMotor, fase: &'static str) -> Self {
        Self { token, categoria: categoria_error(e.codigo), codigo: e.codigo, mensaje: e.mensaje.clone(), fase }
    }
}

/// Pista abierta (contenedor y decodificador listos) esperando su turno
pub struct PistaLista {
    pub token: u64,
    pub abierto: Abierto,
    pub ms_preparacion: u64,
    /// Primer tramo ya remuestreado para la ruta prevista (bloque 7, punto 2)
    tramo_previo: Option<TramoPrevio>,
    /// Lo que costó decodificar el primer tramo (se suma a la sesión al usar la pista)
    metricas_preparacion: Option<crate::diagnostico::metricas::Metricas>,
    /// Se saltó a ella con crossfade: los ms que pidió la app, y desde dónde si ya se buscó en ella
    salto_ms: u32,
    salto_desde: Option<u64>,
}

/// Primer tramo de la pista siguiente, decodificado y remuestreado mientras sonaba la
/// anterior: en la transición solo falta el limitador y copiarlo al búfer. El remuestreador
/// sigue con su estado (continuidad exacta con lo que se decodifique después).
struct TramoPrevio {
    destino: u32,
    remuestreador: Remuestreador,
    /// ReplayGain y margen con que se calculó (bits de f64)
    rg: u64,
    margen: u64,
    convertidor: Box<dyn crate::remuestreo::Convertidor>,
    /// f64 estéreo a la frecuencia de salida, antes del limitador
    salida: Vec<f64>,
    frames_entrada: u64,
    ns: u64,
}

impl TramoPrevio {
    /// ¿Sigue valiendo para la pista tal como se configuró en la transición?
    fn sirve_para(&self, p: &PistaConfigurada, rg: f64, margen: f64) -> bool {
        p.convertidor.is_some() && p.destino == self.destino && p.remuestreo.solicitado == self.remuestreador
            && self.rg == rg.to_bits() && self.margen == margen.to_bits()
    }
}

/// Estado de la preparación anticipada de la pista siguiente
pub enum Siguiente {
    Ninguna,
    Preparando { token: u64 },
    Lista(Box<PistaLista>),
    Fallida(ErrorPista),
}

/// Pista que ya se está escribiendo en el búfer pero todavía no se oye:
/// cuando el callback consume `en_frames`, lo que suena pasa a ser esta pista.
struct Frontera {
    en_frames: u64,
    token: u64,
    token_anterior: u64,
    origen: InfoOrigen,
    pcm: DescriptorFlujo,
    conversiones: Vec<String>,
    remuestreo: InfoRemuestreo,
    gapless: serde_json::Value,
    frecuencia: u32,
    inicio: Instant,
    sub_motor_inicio: u64,
    bit_perfecta: bool,
    bufer_frames_al_cambio: u64,
    /// La pista entra con crossfade ({"ms", "salto"}); None = gapless
    cruce: Option<serde_json::Value>,
}

/// Tras reabrir la salida: se mide cuánto tardó en volver a sonar
struct CortePendiente {
    desde: Instant,
    frames_al_abrir: u64,
    token: u64,
    token_anterior: u64,
    frecuencia_anterior: u32,
    frecuencia_nueva: u32,
    sub_inicio: u64,
    bit_perfecta: bool,
}

const SIN_FRONTERA: u64 = u64::MAX;
/// Pausa más larga que esto: se detiene la salida de Android (sin callbacks de silencio)
pub const REPOSO_SALIDA_TRAS_MS: u64 = 10_000;
/// Esperas del hilo de la sesión (antes: sondeo fijo de 2–3 ms, también en pausa).
/// Un aviso (pausa, reanudar, buscar, detener, pista siguiente lista) lo despierta antes.
const ESPERA_EN_PAUSA: Duration = Duration::from_millis(250);
/// Sonando con el búfer (~1 s) lleno o esperando la pista siguiente
const ESPERA_SONANDO: Duration = Duration::from_millis(20);
/// Con el búfer lleno, lo más que se duerme (el búfer es de 1 s: queda más de medio segundo)
const ESPERA_BUFER_LLENO_MAX: Duration = Duration::from_millis(250);
/// Vaciado antes de reabrir la salida: se mantiene fino para medir bien el corte
const ESPERA_DRENADO: Duration = Duration::from_millis(2);
/// Búfer adaptable (bloque 2): con la pantalla del ecualizador abierta el decodificador deja
/// solo esto en el búfer, para que un ajuste se oiga pronto. Los formatos con bloques pesados
/// (APE, DSD) dejan más, para no quedarse sin audio.
pub const BUFER_BAJO_MS: u64 = 200;
pub const BUFER_BAJO_PESADOS_MS: u64 = 400;
/// Transiciones y errores recientes que se guardan para la foto
const MAX_RECIENTES: usize = 8;

/// Datos de la sesión que cambian poco (protegidos por Mutex; nunca los toca el callback)
#[derive(Default)]
pub struct Datos {
    pub origen: Option<InfoOrigen>,
    pub pcm: Option<DescriptorFlujo>,
    pub salida: Option<InfoSalida>,
    pub conversiones: Vec<String>,
    pub errores: Vec<ErrorMotor>,
    pub limitaciones_extra: Vec<String>,
    pub motivo: Option<String>,
    pub remuestreo: Option<InfoRemuestreo>,
    /// Encoder delay/padding de la pista que se oye (lo que declara el contenedor)
    pub gapless: Option<serde_json::Value>,
    /// Ecualizador v1 que aplica la cadena (resumen; None antes de abrir la salida)
    pub ecualizador: Option<serde_json::Value>,
    /// Las últimas pistas DSD abiertas, para la sección «dsd» de la foto y del informe
    pub dsd_pistas: Vec<PistaDsd>,
    /// Pista que se oye y los subdesbordamientos (motor, AAudio) que la sesión ya tenía cuando
    /// empezó a oírse: con eso se cuentan los de la pista
    pub sub_al_empezar: Option<(u64, u64, u64)>,
}

/// Una pista DSD: lo que dejó DSD_ABIERTO y el ritmo de su decodificador
pub struct PistaDsd {
    pub token: u64,
    pub abierto: serde_json::Value,
    pub ritmo: Arc<crate::diagnostico::metricas::RitmoPista>,
}

pub struct Sesion {
    pub id: u64,
    /// De dónde lee la cadena el perfil del ecualizador (en el motor, la del proceso)
    pub ecualizador: Arc<crate::ecualizador::FuentePerfil>,
    /// Búfer bajo (pantalla del EQ abierta) para el formato que se decodifica, en ms
    bufer_bajo_ms: AtomicU64,
    /// El ecualizador alteró la pista que se decodifica (para «bit_perfecta» del informe)
    eq_altero_pista: AtomicBool,
    /// Token de la pista a la que se refiere `eq_altero_pista`
    eq_pista: AtomicU64,
    /// Por dónde sale. Lo fija el plan, y vuelve a AAudio si AudioTrack no abre
    backend: Mutex<Backend>,
    pub remuestreador: Remuestreador,
    pub inicio: Instant,
    pub fin_ms: AtomicU64,
    pub estado: AtomicU8,
    pub parar: AtomicBool,
    /// Búsqueda pendiente en ms (decodificador::SIN_BUSQUEDA = ninguna)
    pub buscar_ms: AtomicU64,
    /// Lo que se oía (ms) al pedir la última búsqueda: ahí se vuelve si falla
    oida_ms: Arc<AtomicU64>,
    pub compartido: Arc<Compartido>,
    pub metricas: Arc<Metricas>,
    pub datos: Mutex<Datos>,
    /// Frecuencia del archivo
    pub frecuencia: AtomicU64,
    /// Frecuencia que llega al búfer y a la salida (igual a la del archivo si no hay remuestreo)
    pub frecuencia_salida: AtomicU64,
    // ---- Cadena de pistas (gapless) ----
    /// Pista que se OYE (token de la app)
    pub token_actual: AtomicU64,
    /// Pista que el decodificador está leyendo (va adelantado hasta ~1 s)
    pub token_decodificando: AtomicU64,
    pub siguiente: Mutex<Siguiente>,
    generacion_siguiente: AtomicU64,
    /// Extremos de la pista que se decodifica, si es DSD (gapless continuo; ver dsd::Empalme)
    empalme: Mutex<Option<Arc<crate::dsd::Empalme>>>,
    /// Qué frame de qué pista suena en cada frame de salida: desde aquí se cuenta la posición. Las
    /// búsquedas y la velocidad ponen otra
    anclas: Mutex<VecDeque<crate::tempo::Ancla>>,
    /// Velocidad y tono (0.23.0), y la última pista que pasó por esa etapa y con qué
    tempo: Mutex<crate::tempo::Ajuste>,
    tempo_dicho: Mutex<Option<(u64, crate::tempo::Ajuste)>>,
    fronteras: Mutex<VecDeque<Frontera>>,
    frontera_en: AtomicU64,
    pub errores_pistas: Mutex<VecDeque<ErrorPista>>,
    pub transiciones: Mutex<VecDeque<serde_json::Value>>,
    corte_pendiente: Mutex<Option<CortePendiente>>,
    // ---- Esperas con condición y pausa larga ----
    aviso: Mutex<u64>,
    aviso_cv: Condvar,
    /// Pausa a partir de la cual la salida entra en reposo (ms); las pruebas lo acortan
    pub reposo_tras_ms: AtomicU64,
    /// Plan de salida de la app (0.12.0). None = como antes (frecuencia del archivo o del mezclador)
    plan: Mutex<Option<PlanSalida>>,
    /// La app todavía lo está calculando (detección en segundo plano): la sesión abre el
    /// archivo y lo espera antes de abrir la salida
    plan_pendiente: AtomicBool,
    /// Cuánto se espera el plan como máximo (ms); después sigue sin plan. Las pruebas lo acortan.
    pub espera_plan_ms: AtomicU64,
    // ---- Búsqueda (bloque 7, punto 1) ----
    /// BUSQUEDA_NINGUNA / PEDIDA (silenciada, sin audio de la posición nueva) / RELLENANDO
    busqueda_estado: AtomicU8,
    /// Cuándo se pidió y cuándo el decodificador quedó en la posición nueva
    busqueda_tiempos: Mutex<Option<TiemposBusqueda>>,
    /// Frecuencia del mezclador que usa la cadena (0 = no se sabe); la lee la preparación
    mezclador_sesion: AtomicU32,
    /// La pista que se oye ya terminó de decodificarse y se espera a que la siguiente acabe
    /// de prepararse: no avanzar no es estar atorada (esa espera tiene su propio límite)
    esperando_preparacion: AtomicBool,
    /// 0.15.0 #3: la sesión reabre la canción que sonaba (cambio de configuración): al empezar
    /// a sonar entra con el fundido de entrada de una búsqueda (si no está en pausa)
    entrada_con_fundido: AtomicBool,
    /// 0.15.0 #4.1: formatos que Android rechazó en esta sesión (máscara de bits por código
    /// AAUDIO_FORMAT_*): las pistas siguientes ya se configuran con el respaldo
    formatos_rechazados: AtomicU32,
    /// 0.15.0 #6: frecuencias que Android no abrió en esta sesión: esas pistas van a la del mezclador
    frecuencias_rechazadas: Mutex<Vec<u32>>,
    /// 0.16.0 #4B: el ecualizador que pidió la app para cada pista (por token), ya validado. Desde
    /// #4C se aplica en la frontera (decodificar_pista) y en vivo (ecualizar).
    eq_pistas: Mutex<std::collections::BTreeMap<u64, crate::ecualizador::EqPista>>,
    /// 0.16.0 #4C: sube con cada cambio en vivo (fijar_eq_pista); el hilo de decodificación lo
    /// compara con lo que ya aplicó (`eq_pistas_vista`)
    eq_pistas_gen: AtomicU64,
    eq_pistas_vista: AtomicU64,
    // ---- Crossfade (0.23.0; ver sesion/cruce.rs) ----
    /// Los segundos de Ajustes en ms (0 = apagado: no se guarda el historial) y la curva
    pub crossfade_ms: AtomicU32,
    pub crossfade_lineal: AtomicBool,
    /// Suena una emisión en vivo: siempre a velocidad normal, porque llega al ritmo que se oye
    pub en_vivo: AtomicBool,
    /// Crossfeed para audífonos (crossfeed::Nivel; 0 = apagado)
    pub crossfeed: AtomicU32,
    /// Balance, mono, compresor, sonido más abierto y reverberación (efectos::Ajuste empacado; 0 = nada)
    pub efectos: AtomicU64,
    /// Lo que dura el fundido al pausar y al reanudar (0 = de golpe)
    fundido_pausa_ms: AtomicU32,
    /// Pista a la que se salta, en cuántos ms y desde qué ms suyo (None = desde el principio)
    salto: Mutex<Option<(u64, u32, Option<u64>)>>,
    /// Pruebas: el hilo de la voz de esta pista truena tras tantas vueltas
    #[cfg(test)]
    pub voz_que_truena: Mutex<Option<(u64, u32)>>,
    /// Se está mezclando: las búsquedas son de la que entra y no del decodificador de la que sale
    en_cruce: Mutex<bool>,
    buscar_cruce: AtomicU64,
    /// Última pista que entró mezclada con otra (para «bit_perfecta»)
    mezcla_pista: AtomicU64,
    /// Las cuentas del USB al empezar la canción que suena (`comprobado`)
    comprobado_al_empezar: Mutex<[u64; 3]>,
    /// Lo último que se anotó de BitPerfect (la pista y qué la cambia), y lo que se vio en la revisión de antes
    #[allow(clippy::type_complexity)]
    bitperfect_dicho: Mutex<(Option<(u64, Vec<&'static str>)>, Option<(u64, Vec<&'static str>)>)>,
}

/// 0.16.0 #4D: guarda el EQ de una pista y olvida los más viejos pasando de EQ_PISTAS_MAX, pero
/// nunca los de `vivos` (la que suena, la que se decodifica, el búfer y la siguiente) ni el que
/// se acaba de guardar
fn insertar_eq_pista(m: &mut std::collections::BTreeMap<u64, crate::ecualizador::EqPista>, token: u64, eq: crate::ecualizador::EqPista, vivos: &[u64]) {
    m.insert(token, eq);
    while m.len() > EQ_PISTAS_MAX {
        let Some(viejo) = m.keys().copied().find(|t| *t != token && !vivos.contains(t)) else { break };
        m.remove(&viejo);
    }
}

/// Pistas cuyo ecualizador se recuerda (la que suena, la que se decodifica, la siguiente y algo de margen)
const EQ_PISTAS_MAX: usize = 8;

/// Una búsqueda en curso: cuándo se pidió, cuándo el decodificador quedó en la posición
/// nueva, a dónde y si sonaba al pedirla (solo entonces entra con fundido)
struct TiemposBusqueda {
    inicio: Instant,
    posicionada: Option<Instant>,
    ms: u64,
    sonando: bool,
}

const BUSQUEDA_NINGUNA: u8 = 0;
/// Pedida: la salida ya se silenció (fundido) y el búfer se tiró; aún no hay audio nuevo
const BUSQUEDA_PEDIDA: u8 = 1;
/// El decodificador ya está en la posición nueva: se rellena el búfer antes de sonar
const BUSQUEDA_RELLENANDO: u8 = 2;
/// Fundidos de una búsqueda (salida y entrada)
const FUNDIDO_BUSQUEDA_MS: u32 = 8;
/// Directo al DAC. Con menos, Andrew oía un sonidito al saltar (29 dic 2026)
const FUNDIDO_BUSQUEDA_USB_MS: u32 = 20;
/// Lo que dura el fundido cuando pausa una llamada u otra app: sin chasquido, y sin seguir sobre el timbre
pub const PAUSA_BREVE_MS: u64 = 30;
/// Lo más que puede durar el de la pausa: más largo parecería que no hizo caso
const FUNDIDO_PAUSA_MAX_MS: u32 = 2_000;
/// Hasta dónde se puede buscar en una pista que no dice cuánto dura (1 000 h)
const BUSQUEDA_MAXIMA_MS: u64 = 3_600_000_000;

/// 0.15.0 #4/#6: formato que el plan pide para una pista (16 o 24 bits, float, entero de 32, o el de la
/// pista en Avanzado); sin plan, entero de 32.
pub fn formato_pedido(s: &Sesion, formato_muestra: Option<&str>, frecuencia: u32, destino: u32) -> i32 {
    match s.plan() {
        Some(p) => p.formato_en(formato_muestra, frecuencia, destino),
        None => crate::salida::codigos::FORMATO_I32,
    }
}

/// El que se usa: el pedido o, si Android ya lo rechazó en esta sesión (#4.1), el primero de
/// su cadena de respaldo que no haya rechazado
pub fn formato_para_pista(s: &Sesion, formato_muestra: Option<&str>, frecuencia: u32, destino: u32) -> i32 {
    let pedido = formato_pedido(s, formato_muestra, frecuencia, destino);
    let rechazados = s.formatos_rechazados.load(Relaxed);
    cadena_formatos(pedido).iter().copied().find(|f| rechazados & (1 << *f) == 0).unwrap_or(pedido)
}

/// 0.15.0 #6: frecuencia de salida para una pista: la del plan (mezclador, fija o la de la
/// pista); si Android ya no abrió esa frecuencia en esta sesión, la del mezclador
fn destino_de(s: &Sesion, plan: &PlanSalida, frecuencia: u32, mezclador: Option<u32>) -> u32 {
    let d = plan.destino_para(frecuencia, mezclador);
    if s.frecuencias_rechazadas.lock().map(|r| r.contains(&d)).unwrap_or(false) { plan.destino(mezclador) } else { d }
}

/// BitPerfect, si se pidió detenerse: por qué el DAC no puede con esta canción tal cual. Solo por su frecuencia o sus bits: una con pérdida, en DSD o de más
/// canales no es cosa del DAC
fn no_cabe(s: &Sesion, p: &PistaConfigurada) -> Option<ErrorMotor> {
    if !s.plan().is_some_and(|x| x.intacta() && x.detener_si_no_cabe) { return None; }
    if p.destino != p.frecuencia { return Some(ErrorMotor::fatal(codigo::DAC_NO_ACEPTA, format!("El DAC no acepta {} Hz", p.frecuencia))); }
    let entera = p.info.formato_muestra.as_deref().is_some_and(|f| f.starts_with("ENTERO_") || f.starts_with("SIN_SIGNO_"));
    (entera && p.remuestreo.salida_exacta == Some(false))
        .then(|| ErrorMotor::fatal(codigo::DAC_NO_ACEPTA, format!("El DAC no acepta los {} bits de esta canción a {} Hz", p.info.bits.map_or("?".into(), |b| b.to_string()), p.frecuencia)))
}

/// 0.15.0 #4.1: formatos que se intentan, en orden, si Android rechaza el pedido: float →
/// entero 32 → entero 16. El de 24 baja al de 32, donde cabe exacto, y al float, que también lleva 24
/// bits (antes de Android 12 no hay ninguno de los dos enteros). La sesión solo falla si ninguno abre.
pub fn cadena_formatos(pedido: i32) -> &'static [i32] {
    use crate::salida::codigos::{FORMATO_FLOTANTE, FORMATO_I16, FORMATO_I24, FORMATO_I32};
    match pedido {
        FORMATO_FLOTANTE => &[FORMATO_FLOTANTE, FORMATO_I32, FORMATO_I16],
        FORMATO_I16 => &[FORMATO_I16],
        FORMATO_I24 => &[FORMATO_I24, FORMATO_I32, FORMATO_FLOTANTE, FORMATO_I16],
        _ => &[FORMATO_I32, FORMATO_I16],
    }
}

/// Textos de la conversión final a 24 bits y a float (lista de conversiones de la pista)
pub const CONVERSION_24_EXACTO: &str = "Float64 → Entero 24 exacto, sin dither (el audio ya es de 24 bits o menos y no se procesa)";
pub const CONVERSION_24_DITHER: &str = "Float64 → Entero 24 con dither TPDF";
pub const CONVERSION_FLOTANTE: &str = "Float64 → Float 32 (sin dither: 24 bits de mantisa, el formato del mezclador)";

/// Espera máxima del plan de salida: la detección (binder + un flujo de sondeo) tarda decenas de ms
pub const ESPERA_PLAN_MS: u64 = 3_000;

impl Sesion {
    pub fn nueva(backend: Backend, remuestreador: Remuestreador) -> Arc<Self> {
        Self::nueva_con_ecualizador(backend, remuestreador, crate::ecualizador::fuente_global())
    }

    /// Con su propia fuente de perfil (las pruebas, para no pisarse con otras sesiones)
    pub fn nueva_con_ecualizador(backend: Backend, remuestreador: Remuestreador, ecualizador: Arc<crate::ecualizador::FuentePerfil>) -> Arc<Self> {
        let metricas = Arc::new(Metricas::nuevas());
        Arc::new(Self {
            id: SIGUIENTE_SESION.fetch_add(1, Relaxed),
            ecualizador,
            bufer_bajo_ms: AtomicU64::new(BUFER_BAJO_MS),
            eq_altero_pista: AtomicBool::new(false),
            eq_pista: AtomicU64::new(0),
            backend: Mutex::new(backend),
            remuestreador,
            inicio: Instant::now(),
            fin_ms: AtomicU64::new(0),
            estado: AtomicU8::new(EstadoPipeline::Inactivo as u8),
            parar: AtomicBool::new(false),
            buscar_ms: AtomicU64::new(decodificador::SIN_BUSQUEDA),
            oida_ms: Arc::new(AtomicU64::new(u64::MAX)),
            compartido: Arc::new(Compartido::nuevo(metricas.clone())),
            metricas,
            datos: Mutex::new(Datos::default()),
            frecuencia: AtomicU64::new(0),
            frecuencia_salida: AtomicU64::new(0),
            token_actual: AtomicU64::new(0),
            token_decodificando: AtomicU64::new(0),
            siguiente: Mutex::new(Siguiente::Ninguna),
            empalme: Mutex::new(None),
            generacion_siguiente: AtomicU64::new(0),
            anclas: Mutex::new(VecDeque::new()),
            tempo: Mutex::new(crate::tempo::Ajuste::default()),
            tempo_dicho: Mutex::new(None),
            fronteras: Mutex::new(VecDeque::new()),
            frontera_en: AtomicU64::new(SIN_FRONTERA),
            errores_pistas: Mutex::new(VecDeque::new()),
            transiciones: Mutex::new(VecDeque::new()),
            corte_pendiente: Mutex::new(None),
            aviso: Mutex::new(0),
            aviso_cv: Condvar::new(),
            reposo_tras_ms: AtomicU64::new(REPOSO_SALIDA_TRAS_MS),
            plan: Mutex::new(None),
            plan_pendiente: AtomicBool::new(false),
            espera_plan_ms: AtomicU64::new(ESPERA_PLAN_MS),
            busqueda_estado: AtomicU8::new(BUSQUEDA_NINGUNA),
            busqueda_tiempos: Mutex::new(None),
            mezclador_sesion: AtomicU32::new(0),
            esperando_preparacion: AtomicBool::new(false),
            entrada_con_fundido: AtomicBool::new(false),
            formatos_rechazados: AtomicU32::new(0),
            frecuencias_rechazadas: Mutex::new(Vec::new()),
            eq_pistas: Mutex::new(std::collections::BTreeMap::new()),
            eq_pistas_gen: AtomicU64::new(0),
            eq_pistas_vista: AtomicU64::new(0),
            crossfade_ms: AtomicU32::new(0),
            crossfade_lineal: AtomicBool::new(false),
            en_vivo: AtomicBool::new(false),
            crossfeed: AtomicU32::new(0),
            efectos: AtomicU64::new(0),
            fundido_pausa_ms: AtomicU32::new(0),
            salto: Mutex::new(None),
            #[cfg(test)]
            voz_que_truena: Mutex::new(None),
            en_cruce: Mutex::new(false),
            buscar_cruce: AtomicU64::new(decodificador::SIN_BUSQUEDA),
            mezcla_pista: AtomicU64::new(0),
            comprobado_al_empezar: Mutex::new([0; 3]),
            bitperfect_dicho: Mutex::new((None, None)),
        })
    }

    /// Lo hace el hilo de la sesión cuando el búfer ya tiene suficiente: empieza (o vuelve,
    /// tras una búsqueda) a sonar. Tras una búsqueda entra con un fundido y registra su tiempo.
    fn empezar_a_sonar(&self, ocupado_frames: usize) {
        match self.busqueda_estado.load(Relaxed) {
            // Lo que hay es de antes de la búsqueda: no debe sonar
            BUSQUEDA_PEDIDA => return,
            BUSQUEDA_RELLENANDO => {
                self.busqueda_estado.store(BUSQUEDA_NINGUNA, Relaxed);
                let tiempos = self.busqueda_tiempos.lock().ok().and_then(|mut g| g.take());
                // Se buscó sonando: entra con fundido. En pausa no (como al reanudar).
                let reabierta = self.tomar_entrada_con_fundido();
                if (tiempos.as_ref().is_some_and(|t| t.sonando) || reabierta) && !self.compartido.pausa.load(Relaxed) {
                    self.preparar_entrada(reabierta);
                }
                self.compartido.listo.store(true, Relaxed);
                if let Some(TiemposBusqueda { inicio, posicionada, ms, .. }) = tiempos {
                    let total = inicio.elapsed().as_millis() as u64;
                    let posicionar = posicionada.map(|p| p.duration_since(inicio).as_millis() as u64);
                    let rellenar = posicionada.map(|p| p.elapsed().as_millis() as u64);
                    self.metricas.registrar_busqueda(total);
                    self.evento(Modulo::Motor, Nivel::Info, codigo::BUSQUEDA_COMPLETADA,
                        format!("Búsqueda a {ms} ms lista en {total} ms (posicionar y decodificar {} ms, rellenar el búfer {} ms)",
                            posicionar.map_or("?".into(), |v| v.to_string()), rellenar.map_or("?".into(), |v| v.to_string())),
                        Some(json!({"ms": ms, "ms_total": total, "ms_posicionar": posicionar, "ms_rellenar": rellenar, "bufer_frames": ocupado_frames})));
                }
            }
            _ => {
                self.fundido_si_reabierta();
                self.compartido.listo.store(true, Relaxed);
                self.evento(Modulo::Salida, Nivel::Info, codigo::FLUJO_SALIDA_INICIADO, "Búfer listo: empieza a sonar",
                    Some(json!({"bufer_frames": ocupado_frames})));
            }
        }
        self.pasar_a(if self.compartido.pausa.load(Relaxed) { EstadoPipeline::EnPausa } else { EstadoPipeline::Reproduciendo });
    }

    /// 0.16.0 #4B: guarda (validado) el ecualizador que la petición de la pista trae en `eq`.
    /// Inválido: la pista sonará sin ecualizador y queda el evento EQ_PISTA_INVALIDO.
    pub fn registrar_eq_pista(&self, token: u64, peticion: Option<&crate::replaygain::PeticionGanancia>) {
        let eq = match peticion {
            Some(p) => crate::ecualizador::EqPista::de_peticion(&p.eq, p.eq_perfil.as_deref()),
            None => crate::ecualizador::EqPista::Global,
        };
        self.guardar_eq_pista(token, eq, false);
    }

    fn guardar_eq_pista(&self, token: u64, eq: crate::ecualizador::EqPista, actualizacion: bool) {
        let vivos = self.tokens_vivos();
        if let Ok(mut m) = self.eq_pistas.lock() {
            insertar_eq_pista(&mut m, token, eq.clone(), &vivos);
        }
        self.avisar_eq_pista(token, &eq, actualizacion);
    }

    /// 0.16.0 #4D: las pistas cuyo ecualizador no se puede olvidar: la que suena, la que se
    /// decodifica, las que ya están en el búfer sin oírse y la siguiente (preparando o lista)
    fn tokens_vivos(&self) -> Vec<u64> {
        let mut v = vec![self.token_actual.load(Relaxed), self.token_decodificando.load(Relaxed)];
        if let Ok(sig) = self.siguiente.lock() {
            match &*sig {
                Siguiente::Preparando { token } => v.push(*token),
                Siguiente::Lista(p) => v.push(p.token),
                _ => {}
            }
        }
        if let Ok(f) = self.fronteras.lock() {
            v.extend(f.iter().map(|x| x.token));
        }
        v
    }

    fn avisar_eq_pista(&self, token: u64, eq: &crate::ecualizador::EqPista, actualizacion: bool) {
        if let crate::ecualizador::EqPista::Invalido { codigo: c, mensaje } = eq {
            self.evento_pista(token, Modulo::Motor, Nivel::Advertencia, codigo::EQ_PISTA_INVALIDO,
                format!("El ecualizador de la pista no es válido ({c}: {mensaje}): suena sin ecualizador"),
                Some(json!({"token": token, "codigo": c, "mensaje": mensaje})));
        } else if actualizacion {
            // Qué pista es: la que se decodifica cambia ya; la siguiente empieza con esto
            let cual = if token == self.token_decodificando.load(Relaxed) { "la que suena: cambia ya, con rampa o fundido" }
                else { "la siguiente: empieza con este" };
            self.evento_pista(token, Modulo::Motor, Nivel::Info, codigo::EQ_PISTA_ACTUALIZADO,
                format!("Ecualizador de la pista cambiado en vivo: {} ({cual})", eq.descripcion()),
                Some(json!({"token": token, "eq": eq.a_json()})));
        }
    }

    /// 0.16.0 #4B: la app cambia el ecualizador de una pista ya pedida (la actual o la siguiente).
    /// `texto`: vacío = volver al global; `null` = sin ecualizador; objeto = perfil v1. Devuelve el
    /// estado guardado, o un error si el token no es de esta sesión. Un perfil inválido se guarda
    /// como inválido (la pista sin ecualizador) y se informa en el resultado.
    pub fn fijar_eq_pista(&self, token: u64, texto: &str, hash_app: Option<&str>) -> serde_json::Value {
        let desconocido = || json!({"error": {"codigo": "TOKEN_DESCONOCIDO", "mensaje": format!("La pista {token} no es de esta sesión")}});
        if token == 0 {
            return desconocido();
        }
        let eq = crate::ecualizador::EqPista::de_texto(texto, hash_app);
        let vivos = self.tokens_vivos();
        // #4D: comprobar el token y guardar con el MISMO candado (entre las dos cosas no puede
        // pasar nada: ni olvidarse la pista ni cambiar lo guardado)
        {
            let Ok(mut m) = self.eq_pistas.lock() else { return desconocido() };
            if !m.contains_key(&token) && !vivos.contains(&token) {
                return desconocido();
            }
            insertar_eq_pista(&mut m, token, eq.clone(), &vivos);
        }
        let respuesta = match &eq {
            crate::ecualizador::EqPista::Invalido { codigo: c, mensaje } => json!({"error": {"codigo": c, "mensaje": mensaje}, "token": token, "eq": eq.a_json()}),
            _ => json!({"ok": true, "token": token, "eq": eq.a_json()}),
        };
        self.avisar_eq_pista(token, &eq, true);
        // El hilo de decodificación lo aplica en el siguiente trozo (si es la pista que decodifica)
        self.eq_pistas_gen.fetch_add(1, Relaxed);
        respuesta
    }

    /// El ecualizador pedido para una pista (Global si no se pidió nada)
    pub fn eq_de_pista(&self, token: u64) -> crate::ecualizador::EqPista {
        self.eq_pistas.lock().ok().and_then(|m| m.get(&token).cloned()).unwrap_or(crate::ecualizador::EqPista::Global)
    }

    /// 0.15.0 #3: la próxima vez que empiece a sonar, entra con el fundido de una búsqueda
    /// (la app reabre la canción que sonaba con otra configuración)
    pub fn entrar_con_fundido(&self) {
        self.entrada_con_fundido.store(true, Relaxed);
    }

    fn tomar_entrada_con_fundido(&self) -> bool {
        self.entrada_con_fundido.swap(false, Relaxed)
    }

    /// Al empezar a sonar sin búsqueda: si es una reapertura (y no está en pausa), fundido de entrada
    fn fundido_si_reabierta(&self) {
        if self.tomar_entrada_con_fundido() && !self.compartido.pausa.load(Relaxed) {
            self.preparar_entrada(true);
        }
    }

    /// Entra a media canción. En BitPerfect el callback no funde nada: usa esos mismos milisegundos para buscar dónde entrar
    fn preparar_entrada(&self, reabierta: bool) {
        let frames = self.compartido.fundido_frames.load(Relaxed);
        self.compartido.rampa_entrada.store(frames, Relaxed);
        if !reabierta { return; }
        if self.plan().is_some_and(|p| p.intacta()) {
            self.evento(Modulo::Salida, Nivel::Info, "ENTRADA_SIN_FUNDIDO", "Reapertura: entra sin fundido, en lo más callado", None);
        } else {
            self.evento(Modulo::Salida, Nivel::Info, codigo::ENTRADA_CON_FUNDIDO, "Reapertura: entra con fundido de entrada", Some(json!({"fundido_frames": frames})));
        }
    }

    /// 0.15.0 #3: antes de cerrar la sesión para reabrir la canción con otra configuración.
    /// Igual que una búsqueda: si suena, el callback apaga lo que queda con un fundido corto y
    /// tira el resto; después nada vuelve a sonar en esta sesión (queda como búsqueda pedida
    /// que nunca se atiende). Devuelve la posición (ms, ya contado el fundido) y la pista que
    /// se oye, para que la sesión nueva siga exactamente ahí.
    pub fn apagar_para_reabrir(&self) -> (u64, u64) {
        let sonando = !self.compartido.pausa.load(Relaxed) && self.compartido.listo.load(Relaxed);
        self.busqueda_estado.store(BUSQUEDA_PEDIDA, Relaxed);
        if sonando {
            self.compartido.descartar.store(true, Relaxed);
            // Un callback basta (unos ms); con límite por si la salida ya no pide audio
            let limite = Instant::now() + Duration::from_millis(200);
            while self.compartido.descartar.load(Relaxed) && Instant::now() < limite {
                std::thread::sleep(Duration::from_millis(1));
            }
        }
        let (ms, token) = (self.posicion_ms(), self.token_actual.load(Relaxed));
        self.evento(Modulo::Salida, Nivel::Info, codigo::SALIDA_APAGADA_PARA_REABRIR,
            if sonando { format!("Fundido de salida para reabrir en {ms} ms") } else { format!("En pausa: se reabre en {ms} ms sin fundido") },
            Some(json!({"posicion_ms": ms, "token": token, "sonando": sonando})));
        (ms, token)
    }

    /// ¿Se está rellenando el búfer tras una búsqueda? (umbral de 0.5 s)
    fn rellenando_tras_busqueda(&self) -> bool {
        self.busqueda_estado.load(Relaxed) == BUSQUEDA_RELLENANDO
    }

    /// La app lo mandará con `fijar_plan` (desde su hilo de detección)
    pub fn marcar_plan_pendiente(&self) {
        self.plan_pendiente.store(true, Relaxed);
    }

    /// Lo fija la app antes de arrancar (detector de salida)
    pub fn fijar_plan(&self, plan: Option<PlanSalida>) {
        if let Some(p) = &plan { self.usar_backend(p.backend()); }
        *self.plan.lock().unwrap_or_else(|e| e.into_inner()) = plan;
        self.plan_pendiente.store(false, Relaxed);
        self.despertar();
    }

    pub fn plan(&self) -> Option<PlanSalida> {
        self.plan.lock().unwrap_or_else(|e| e.into_inner()).clone()
    }

    pub fn backend(&self) -> Backend { *self.backend.lock().unwrap_or_else(|e| e.into_inner()) }

    fn usar_backend(&self, b: Backend) { *self.backend.lock().unwrap_or_else(|e| e.into_inner()) = b; }

    /// Ruta activa para la app («Mezclador 48 kHz»)
    pub fn ruta_salida(&self) -> serde_json::Value {
        let plan = self.plan();
        let frecuencia = self.frecuencia_salida.load(Relaxed);
        let (formato, rendimiento, dispositivo_id, hardware) = self
            .con_datos(|d| d.salida.as_ref().map(|i| (i.formato_aceptado.clone(), i.modo_rendimiento.clone(), i.dispositivo_id, Some(i.hardware.clone()))))
            .flatten()
            .unwrap_or_default();
        match plan {
            None => json!({"ruta": "SIN_PLAN", "frecuencia": frecuencia, "formato": formato, "rendimiento": rendimiento}),
            Some(p) => json!({
                "ruta": if p.es_usb() { "USB_EXCLUSIVO" } else { "MEZCLADOR" },
                "nombre": p.nombre(),
                "frecuencia": frecuencia,
                "formato": formato,
                "rendimiento": rendimiento,
                "volumen": p.volumen(),
                "dispositivo": p.dispositivo,
                "dispositivo_id": dispositivo_id,
                // 0.26.0: la app aprende de aquí el formato de cada salida (null = no hay flujo abierto)
                "hardware": hardware,
            }),
        }
    }

    /// Despierta al hilo de la sesión si está esperando (pausa, reanudar, buscar,
    /// detener, pista siguiente lista o cancelada). Nunca lo llama el callback de audio.
    pub fn despertar(&self) {
        if let Ok(mut g) = self.aviso.lock() {
            *g = g.wrapping_add(1);
        }
        self.aviso_cv.notify_all();
    }

    /// Marca del último aviso: se toma ANTES de revisar las condiciones, para que un
    /// aviso que llegue entre la revisión y la espera no se pierda.
    fn marca_aviso(&self) -> u64 {
        self.aviso.lock().map(|g| *g).unwrap_or(0)
    }

    /// Espera hasta un aviso posterior a `marca` o hasta `max`
    fn esperar_aviso(&self, marca: u64, max: Duration) {
        if let Ok(g) = self.aviso.lock() {
            let _ = self.aviso_cv.wait_timeout_while(g, max, |g| *g == marca);
        }
    }

    /// `sonando` si se está reproduciendo; en pausa, una espera larga (despierta un aviso)
    fn espera_en(&self, sonando: Duration) -> Duration {
        if self.compartido.pausa.load(Relaxed) { ESPERA_EN_PAUSA } else { sonando }
    }

    /// Evento sobre una pista concreta
    pub fn evento_pista(&self, pista: u64, modulo: Modulo, nivel: Nivel, codigo: &'static str, texto: impl Into<String>, datos: Option<serde_json::Value>) {
        registro().emitir_pista(self.id, if pista == 0 { None } else { Some(pista) }, modulo, nivel, codigo, texto, datos);
    }

    fn anotar_error_pista(&self, e: ErrorPista) {
        if let Ok(mut l) = self.errores_pistas.lock() {
            if l.len() >= MAX_RECIENTES { l.pop_front(); }
            l.push_back(e);
        }
    }

    /// ¿El decodificador ya va en otra pista que todavía no se oye?
    pub fn transicion_pendiente(&self) -> bool {
        self.frontera_en.load(Relaxed) != SIN_FRONTERA
            || self.token_decodificando.load(Relaxed) != self.token_actual.load(Relaxed)
    }

    /// Prepara la pista siguiente en un hilo aparte (abre el contenedor y el
    /// decodificador). No toca el búfer ni la salida: la cadena la toma al terminar
    /// la pista actual. Una preparación nueva reemplaza (y cancela) la anterior.
    pub fn preparar_siguiente(self: &Arc<Self>, fuente: Fuente) {
        let token = fuente.token;
        self.registrar_eq_pista(token, fuente.ganancia.as_ref());
        let generacion = self.generacion_siguiente.fetch_add(1, Relaxed) + 1;
        self.olvidar_salto();
        if let Ok(mut sig) = self.siguiente.lock() {
            *sig = Siguiente::Preparando { token };
            // Hasta que se abra esta, la que se decodifica no cuenta con ninguna siguiente
            if let Some(e) = self.empalme_actual() { e.sin_siguiente(); }
        }
        self.evento_pista(token, Modulo::Motor, Nivel::Info, codigo::PREPARACION_PISTA_SIGUIENTE,
            "Preparando la pista siguiente en segundo plano", Some(json!({"token": token, "extension": fuente.extension})));
        let s = self.clone();
        let hilo = std::thread::Builder::new().name("nepantla-preparacion".into()).spawn(move || {
            // Prioridad baja: preparar la siguiente nunca le quita CPU a la que suena
            bajar_prioridad();
            let t = Instant::now();
            let vigente = || s.generacion_siguiente.load(Relaxed) == generacion && !s.parar.load(Relaxed);
            // DSD tras DSD: sus filtros siguen con el final de la que se decodifica
            let anterior = s.empalme_actual();
            // Abre y deja decodificado y remuestreado su primer tramo (bloque 7, punto 2)
            let resultado = catch_unwind(AssertUnwindSafe(|| abrir_fuente(fuente).map(|mut a| {
                evento_apertura(&s, token, &a, t.elapsed().as_secs_f64() * 1000.0);
                if let (Some(e), decodificador::Lector::Propio(f)) = (&anterior, &mut a.lector) {
                    f.seguir_a(e);
                }
                // ...y la que se decodifica terminará con el principio de esta. Se avisa ya, sin
                // esperar al primer tramo: puede estar por terminar. Con el candado, para no
                // pisar una cancelación
                if let (Some(e), Some(esta), Ok(_sig)) = (&anterior, &a.empalme, s.siguiente.lock()) {
                    if vigente() { e.sigue(esta); }
                }
                let (previo, m) = preparar_tramo(&s, &mut a, &vigente);
                (a, previo, m)
            })))
                .unwrap_or_else(|_| Err(ErrorMotor::fatal("ERROR_INICIALIZACION_DECODIFICADOR", "Error interno al preparar la pista")));
            let ms = t.elapsed().as_millis() as u64;
            let Ok(mut sig) = s.siguiente.lock() else { return };
            if s.generacion_siguiente.load(Relaxed) != generacion {
                // Cancelada o reemplazada: el archivo se cierra al soltarlo aquí
                return;
            }
            match resultado {
                Ok((abierto, previo, metricas)) => {
                    let f = abierto.info.frecuencia.unwrap_or(0).max(1) as f64;
                    let decodificados = abierto.preludio.as_ref().map_or(0, |p| p.frames());
                    let s_tramo = decodificados as f64 / f;
                    let (estado, que) = match &previo {
                        Some(_) => ("PRIMER_TRAMO_REMUESTREADO", "decodificados y remuestreados"),
                        None => ("PRIMER_TRAMO_DECODIFICADO", "decodificados"),
                    };
                    s.evento_pista(token, Modulo::Decodificador, Nivel::Info, codigo::PREPARACION_PISTA_COMPLETADA,
                        format!("Pista siguiente lista en {ms} ms ({}; {s_tramo:.1} s {que})", abierto.info.codec.clone().unwrap_or_default()),
                        Some(json!({
                            "token": token,
                            "ms_preparacion": ms,
                            "fuente_medicion": "reloj del hilo de preparación",
                            "codec": abierto.info.codec,
                            "frecuencia": abierto.info.frecuencia,
                            "bits": abierto.info.bits,
                            "canales": abierto.info.canales,
                            "estado_decodificador": estado,
                            "frames_tramo": decodificados,
                            "segundos_tramo": s_tramo,
                            "frames_tramo_salida": previo.as_ref().map(|p| p.salida.len() / 2),
                            "frecuencia_tramo_salida": previo.as_ref().map(|p| p.destino),
                            "gapless": datos_gapless(&abierto),
                        })));
                    *sig = Siguiente::Lista(Box::new(PistaLista { token, abierto, ms_preparacion: ms, tramo_previo: previo, metricas_preparacion: Some(metricas), salto_ms: 0, salto_desde: None }));
                    drop(sig);
                    s.despertar();
                }
                Err(e) => {
                    let ep = ErrorPista::de(token, &e, "PREPARACION");
                    s.evento_pista(token, Modulo::Decodificador, Nivel::Error, codigo::PREPARACION_FALLIDA,
                        format!("No se pudo preparar la pista siguiente: {}", e.mensaje),
                        serde_json::to_value(&ep).ok());
                    s.anotar_error_pista(ep.clone());
                    if let Some(e) = &anterior { e.sin_siguiente(); }
                    *sig = Siguiente::Fallida(ep);
                    drop(sig);
                    s.olvidar_salto();
                    s.despertar();
                }
            }
        });
        if let Err(e) = hilo {
            let ep = ErrorPista { token, categoria: "ERROR_INICIALIZACION_DECODIFICADOR", codigo: "HILO_NO_CREADO", mensaje: e.to_string(), fase: "PREPARACION" };
            if let Ok(mut sig) = self.siguiente.lock() { *sig = Siguiente::Fallida(ep.clone()); }
            self.anotar_error_pista(ep);
        }
    }

    fn empalme_actual(&self) -> Option<Arc<crate::dsd::Empalme>> {
        self.empalme.lock().ok().and_then(|e| e.clone())
    }

    /// El decodificador empieza con esta pista
    fn decodifica_a(&self, a: &Abierto) {
        if let Ok(mut e) = self.empalme.lock() { *e = a.empalme.clone(); }
    }

    /// Cancela la pista siguiente. Devuelve false si el decodificador ya entró en
    /// ella (la app debe reiniciar la sesión para cambiarla).
    pub fn cancelar_siguiente(&self) -> bool {
        self.generacion_siguiente.fetch_add(1, Relaxed);
        self.olvidar_salto();
        let previa = self.siguiente.lock().map(|mut s| {
            if let Some(e) = self.empalme_actual() { e.sin_siguiente(); }
            std::mem::replace(&mut *s, Siguiente::Ninguna)
        }).ok();
        let token = match previa {
            Some(Siguiente::Preparando { token }) => Some(token),
            Some(Siguiente::Lista(p)) => Some(p.token),
            Some(Siguiente::Fallida(e)) => Some(e.token),
            _ => None,
        };
        if let Some(t) = token {
            self.evento_pista(t, Modulo::Motor, Nivel::Info, codigo::PREPARACION_CANCELADA, "Preparación de la pista siguiente cancelada", None);
        }
        self.despertar();
        !self.transicion_pendiente()
    }

    /// Pide una búsqueda en la pista que se oye. false si no se puede porque el
    /// decodificador ya va en la pista siguiente.
    pub fn buscar(&self, ms: u64) -> bool {
        if self.estado().es_final() {
            return false;
        }
        // Con el candado: no puede empezar ni terminar una mezcla entre mirar y pedir la búsqueda
        let Ok(en_cruce) = self.en_cruce.lock() else { return false };
        let ms = self.acotar_busqueda(if *en_cruce { &self.token_decodificando } else { &self.token_actual }.load(Relaxed), ms);
        if self.transicion_pendiente() {
            self.evento_pista(self.token_actual.load(Relaxed), Modulo::Motor, Nivel::Info, codigo::BUSQUEDA_RECHAZADA,
                "Búsqueda rechazada: el decodificador ya prepara la pista siguiente", Some(json!({"ms": ms})));
            return false;
        }
        if *en_cruce {
            // La mezcla la atiende sin cortar el fundido
            self.oida_ms.store(self.posicion_ms(), Relaxed);
            self.buscar_cruce.store(ms, Relaxed);
            self.despertar();
            return true;
        }
        self.pedir_busqueda(ms);
        true
    }

    /// Como `buscar`, pero en la pista `token`, que puede ser también la que está entrando con
    /// crossfade y aún no se oye (la interfaz ya está en ella). false: no es ninguna de las dos
    pub fn buscar_en(&self, token: u64, ms: u64) -> bool {
        if self.estado().es_final() || token == 0 {
            return false;
        }
        let ms = self.acotar_busqueda(token, ms);
        {
            let Ok(en_cruce) = self.en_cruce.lock() else { return false };
            if *en_cruce && self.token_decodificando.load(Relaxed) == token {
                self.buscar_cruce.store(ms, Relaxed);
                self.despertar();
                return true;
            }
            // Todavía se prepara: entrará desde ahí
            if let Some(s) = self.salto.lock().ok().as_mut().and_then(|g| g.as_mut()).filter(|s| s.0 == token) {
                s.2 = Some(ms);
                return true;
            }
        }
        self.token_actual.load(Relaxed) == token && self.buscar(ms)
    }

    /// Más allá del final es el final: un ms absurdo desbordaría las cuentas en frames
    fn acotar_busqueda(&self, token: u64, ms: u64) -> u64 {
        let mut dura = None;
        self.con_origen_de(token, |o| dura = o.duracion_ms);
        ms.min(dura.unwrap_or(BUSQUEDA_MAXIMA_MS)).min(BUSQUEDA_MAXIMA_MS)
    }

    /// La búsqueda de siempre: la atiende el decodificador de la pista
    fn pedir_busqueda(&self, ms: u64) {
        // Bloque 7, punto 1: se silencia YA (fundido corto en el callback), se tira lo que
        // había y no se cuenta como corte el silencio mientras el decodificador se posiciona
        // (un bloque APE puede tardar ~1 s) y se rellena el búfer
        if let Ok(mut t) = self.busqueda_tiempos.lock() {
            let sonando = !self.compartido.pausa.load(Relaxed) && self.compartido.listo.load(Relaxed);
            *t = Some(TiemposBusqueda { inicio: Instant::now(), posicionada: None, ms, sonando });
        }
        self.busqueda_estado.store(BUSQUEDA_PEDIDA, Relaxed);
        self.oida_ms.store(self.posicion_ms(), Relaxed);
        self.buscar_ms.store(ms, Relaxed);
        self.compartido.descartar.store(true, Relaxed);
        self.despertar();
    }

    // ---------- Crossfade (0.23.0) ----------

    /// «Siguiente» o «anterior» con crossfade: pasa a la pista preparada (o que se prepara) `token`
    /// en cuanto esté lista, mezclándola con lo que suena durante `ms`. false si no se puede (no es
    /// la preparada, o lo que suena ya está pasando a otra): la app abre una sesión nueva.
    pub fn saltar(&self, token: u64, ms: u32) -> bool {
        if token == 0 || ms == 0 || self.estado().es_final() || self.parar.load(Relaxed) {
            return false;
        }
        let en_cruce = self.en_cruce.lock().map(|e| *e).unwrap_or(false);
        if self.transicion_pendiente() && self.token_decodificando.load(Relaxed) == token {
            // Ya está pasando a ella (el paso automático acaba de empezar): se oye en menos de 1 s
            return true;
        }
        if self.transicion_pendiente() && !en_cruce {
            return false;
        }
        let es_la_preparada = self.siguiente.lock().is_ok_and(|g| match &*g {
            Siguiente::Preparando { token: t } => *t == token,
            Siguiente::Lista(p) => p.token == token,
            _ => false,
        });
        if !es_la_preparada {
            return false;
        }
        if let Ok(mut g) = self.salto.lock() { *g = Some((token, ms, None)); }
        self.despertar();
        true
    }

    fn olvidar_salto(&self) {
        if let Ok(mut g) = self.salto.lock() { *g = None; }
    }

    /// Hay un salto pedido, su pista está lista y lo que suena ya no está pasando a otra
    fn salto_listo(&self) -> Option<(u64, u32)> {
        let (token, ms, _) = (*self.salto.lock().ok()?)?;
        if self.transicion_pendiente() || !self.puede_rehacer() {
            return None;
        }
        let lista = self.siguiente.lock().is_ok_and(|g| matches!(&*g, Siguiente::Lista(p) if p.token == token));
        lista.then_some((token, ms))
    }

    /// Toma la pista del salto si puede mezclarse por la salida abierta. None: no hay, o pide otra
    fn tomar_salto(&self, frecuencia: u32, formato: i32) -> Option<PistaLista> {
        let (token, _) = self.salto_listo()?;
        let cabe = self.siguiente.lock().ok().is_some_and(|g| matches!(&*g, Siguiente::Lista(p) if cruce::misma_salida(self, &p.abierto, frecuencia, formato)));
        if !cabe || !self.entrar_en_cruce(token) {
            return None;
        }
        let mut p = cruce::tomar_preparada(self, token)?;
        (p.salto_ms, p.salto_desde) = self.salto_a(token)?;
        Some(p)
    }

    /// Desde aquí lo que se decodifica es `token` y las búsquedas las atiende la mezcla. false si ya
    /// hay una búsqueda pedida para la que suena: va primero
    fn entrar_en_cruce(&self, token: u64) -> bool {
        let Ok(mut e) = self.en_cruce.lock() else { return false };
        if busqueda_pendiente(self) {
            return false;
        }
        *e = true;
        self.token_decodificando.store(token, Relaxed);
        true
    }

    /// La mezcla no llegó a empezar: se sigue con la que suena
    fn dejar_cruce(&self, token: u64) {
        self.token_decodificando.store(token, Relaxed);
        self.terminar_cruce();
    }

    /// Los ms del salto pedido y desde dónde, si es a esa pista (y se olvida)
    fn salto_a(&self, token: u64) -> Option<(u32, Option<u64>)> {
        let mut g = self.salto.lock().ok()?;
        let (_, ms, desde) = g.filter(|s| s.0 == token)?;
        *g = None;
        Some((ms, desde))
    }

    /// ¿Se puede volver a mezclar ya? No mientras el callback no llegue al corte anterior; en pausa no
    /// llega nunca, pero entonces se tira el búfer
    fn puede_rehacer(&self) -> bool {
        self.compartido.corte_frames.load(Relaxed) == 0 || self.compartido.pausa.load(Relaxed)
    }

    fn tomar_busqueda_cruce(&self) -> Option<u64> {
        Some(self.buscar_cruce.swap(decodificador::SIN_BUSQUEDA, Relaxed)).filter(|ms| *ms != decodificador::SIN_BUSQUEDA)
    }

    /// Desde el frame de salida `en` suena el frame `pista` de `token` (se oiga ya o no), avanzando a
    /// `velocidad`. Sustituye lo que se hubiera dicho de esa pista de ahí en adelante
    fn anclar(&self, token: u64, en: u64, pista: f64, velocidad: f64) {
        let Ok(mut l) = self.anclas.lock() else { return };
        l.retain(|a| a.token != token || a.salida < en);
        l.push_back(crate::tempo::Ancla { salida: en, token, pista, velocidad });
        // Las que ya pasaron: basta la última que se oyó
        let oido = self.compartido.posicion_frames.load(Relaxed);
        if let Some(u) = l.iter().filter(|a| a.token == token && a.salida <= oido).map(|a| a.salida).max() {
            l.retain(|a| a.token != token || a.salida >= u);
        }
    }

    /// Se salta a una pista que pide otra salida: lo que suena se apaga ya, con el fundido corto de
    /// una búsqueda
    fn callar_para_saltar(&self) {
        self.olvidar_salto();
        self.compartido.descartar.store(true, Relaxed);
        let limite = Instant::now() + Duration::from_millis(200);
        while self.compartido.descartar.load(Relaxed) && Instant::now() < limite {
            std::thread::sleep(Duration::from_millis(1));
        }
    }

    /// Terminó la mezcla: una búsqueda que llegó mientras tanto pasa al decodificador de la pista
    fn terminar_cruce(&self) {
        let Ok(mut e) = self.en_cruce.lock() else { return };
        *e = false;
        if let Some(ms) = self.tomar_busqueda_cruce() {
            self.pedir_busqueda(ms);
        }
    }

    /// Hasta qué frame de salida (en la cuenta de `posicion_frames`) hay audio escrito
    fn final_escrito(&self) -> u64 {
        let m = &self.metricas;
        m.frames_escritos_bufer.load(Relaxed)
            .saturating_sub(m.frames_descartados_busqueda.load(Relaxed) + m.frames_rehechos.load(Relaxed))
    }

    /// Frames escritos que faltan por oír, ahora. `ocupacion_frames` se anota justo después de escribir, así que
    /// siempre decía «lleno»; y al detener se quedaba con lo que ya no va a sonar.
    fn por_oir(&self) -> u64 {
        if self.estado().es_final() {
            return 0;
        }
        // Primero la posición: si el callback avanza entre las dos lecturas, sobra un bloque y no falta
        let pos = self.compartido.posicion_frames.load(Relaxed);
        self.final_escrito().saturating_sub(pos)
    }

    /// Con el búfer recién vaciado por una búsqueda: lo escrito termina en lo que se oye. Solo
    /// difiere si se buscó justo cuando el callback iba a saltarse una versión vieja
    fn cuadrar_bufer_vacio(&self) {
        let pos = self.compartido.posicion_frames.load(Relaxed);
        self.metricas.frames_rehechos.fetch_add(self.final_escrito().saturating_sub(pos), Relaxed);
        self.olvidar_corte();
    }

    /// Con el búfer vacío, o en una salida nueva, no queda versión vieja que saltarse
    fn olvidar_corte(&self) {
        self.compartido.corte_frames.store(0, Relaxed);
        self.compartido.corte_en.store(0, Relaxed);
    }

    /// Se buscó en `token`: la posición es ya la nueva, aunque empiece a oírse en `en` (en pausa no se
    /// oye hasta reanudar)
    fn anclar_busqueda(&self, token: u64, en: u64, pista: f64) {
        if let Ok(mut l) = self.anclas.lock() { l.retain(|a| a.token != token); }
        self.anclar(token, en, pista, 1.0);
    }

    // ---------- Velocidad y tono (0.23.0) ----------

    /// Cambia la velocidad y el tono: desde el próximo trozo que se decodifique, con rampa
    pub fn fijar_tempo(&self, a: crate::tempo::Ajuste) {
        let Ok(mut g) = self.tempo.lock() else { return };
        if *g == a {
            return;
        }
        *g = a;
        drop(g);
        self.evento_pista(self.token_actual.load(Relaxed), Modulo::Pcm, Nivel::Info, codigo::TEMPO_CAMBIADO,
            format!("Cambia a {}", a.describir()), Some(json!({"velocidad": a.velocidad, "tono": a.tono, "mantener_tono": a.mantener_tono})));
    }

    fn oido(&self) -> Oido {
        Oido { crossfeed: NivelCrossfeed::desde(self.crossfeed.load(Relaxed)), efectos: AjusteEfectos::desempacar(self.efectos.load(Relaxed)) }
    }

    /// Al pausar se apaga en `ms`, y al reanudar vuelve en lo mismo
    pub fn fijar_fundido_pausa(&self, ms: u32) {
        self.fundido_pausa_ms.store(ms.min(FUNDIDO_PAUSA_MAX_MS), Relaxed);
        self.cuadrar_fundido_pausa();
    }

    /// En frames de la salida, que es lo que cuenta el callback
    fn cuadrar_fundido_pausa(&self) {
        let frames = self.fundido_pausa_ms.load(Relaxed) as u64 * self.frecuencia_salida.load(Relaxed) / 1000;
        self.compartido.fundido_pausa_frames.store(frames as u32, Relaxed);
        self.compartido.breve_frames.store((PAUSA_BREVE_MS * self.frecuencia_salida.load(Relaxed) / 1000) as u32, Relaxed);
    }

    fn ajuste_tempo(&self) -> crate::tempo::Ajuste {
        if self.en_vivo.load(Relaxed) {
            return Default::default();
        }
        self.tempo.lock().map(|a| *a).unwrap_or_default()
    }

    /// La pista pasa por la etapa: su lista de conversiones lo dice y no es bit-perfect
    fn anotar_tempo(&self, token: u64, a: crate::tempo::Ajuste) {
        let Ok(mut g) = self.tempo_dicho.lock() else { return };
        if *g == Some((token, a)) || a.neutro() && g.is_some_and(|x| x.0 == token) {
            return;
        }
        *g = Some((token, a));
        self.metricas.con_tempo.store(true, Relaxed);
        self.con_conversiones_de(token, |c| {
            c.retain(|x| !x.starts_with(crate::tempo::CONVERSION));
            let paso_final = c.iter().position(|x| x.starts_with("Float64 → ")).unwrap_or(c.len());
            c.insert(paso_final, format!("{} en f64: {} (y limitador)", crate::tempo::CONVERSION, a.describir()));
            ya_no_es_exacta(c);
        });
    }

    fn tempo_json(&self) -> serde_json::Value {
        let a = self.ajuste_tempo();
        // Cuántas veces más rápido que el tiempo real va la etapa (null si no se usó)
        let (ns, frames) = (self.metricas.ns_tempo.load(Relaxed), self.metricas.frames_tempo.load(Relaxed));
        let fs = self.frecuencia_salida.load(Relaxed);
        let veces = (ns > 0 && fs > 0).then(|| (frames as f64 / fs as f64 / (ns as f64 / 1e9) * 10.0).round() / 10.0);
        json!({"velocidad": a.velocidad, "tono": a.tono, "mantener_tono": a.mantener_tono, "activo": !a.neutro(), "veces_tiempo_real": veces})
    }

    /// Si lo que se oye ya cruzó a la pista siguiente, la vuelve la actual.
    /// La llama el hilo de la sesión (nunca el callback); barato si no hay frontera.
    pub fn revisar_frontera(&self) {
        self.revisar_corte();
        let en = self.frontera_en.load(Relaxed);
        if en == SIN_FRONTERA {
            return;
        }
        let consumidos = self.compartido.posicion_frames.load(Relaxed);
        if consumidos < en {
            return;
        }
        let Some(f) = self.fronteras.lock().ok().and_then(|mut l| {
            let f = l.pop_front();
            self.frontera_en.store(l.front().map(|x| x.en_frames).unwrap_or(SIN_FRONTERA), Relaxed);
            f
        }) else { return };
        self.token_actual.store(f.token, Relaxed);
        if let Ok(mut l) = self.anclas.lock() { l.retain(|a| a.token != f.token_anterior); }
        self.frecuencia.store(f.frecuencia as u64, Relaxed);
        let sub = self.metricas.subdesbordamientos_motor.load(Relaxed).saturating_sub(f.sub_motor_inicio);
        let resumen = json!({
            "token_anterior": f.token_anterior,
            "token": f.token,
            "tipo": if f.cruce.is_some() { "CROSSFADE" } else { "GAPLESS" },
            "crossfade": f.cruce,
            "continuidad": if sub == 0 { "CONTINUA" } else { "CON_SUBDESBORDAMIENTO" },
            "subdesbordamientos_motor_durante": sub,
            "bufer_frames_al_cambio_de_decodificador": f.bufer_frames_al_cambio,
            "ms_desde_cambio_de_decodificador": f.inicio.elapsed().as_millis() as u64,
            "retraso_deteccion_frames": consumidos - en,
            "bit_perfecta": f.bit_perfecta,
            "salida_reiniciada": false,
            "fuente_medicion": "contadores del callback (frames consumidos y faltantes)",
        });
        self.con_datos(|d| {
            d.origen = Some(f.origen);
            d.pcm = Some(f.pcm);
            d.conversiones = f.conversiones;
            d.remuestreo = Some(f.remuestreo);
            d.gapless = Some(f.gapless);
            self.empieza_a_oirse(d, f.token);
        });
        self.evento_pista(f.token, Modulo::Motor, Nivel::Info, codigo::TRANSICION_COMPLETADA,
            if f.cruce.is_some() { "Crossfade: empieza a oírse la pista nueva".to_string() }
            else if sub == 0 { "Transición gapless: la salida no se interrumpió".to_string() }
            else { format!("Transición con {sub} subdesbordamientos del búfer") },
            Some(resumen.clone()));
        self.anotar_transicion(resumen);
    }

    /// Si se reabrió la salida, mide el corte cuando el callback vuelve a consumir audio
    fn revisar_corte(&self) {
        let Ok(mut g) = self.corte_pendiente.try_lock() else { return };
        let Some(c) = g.as_ref() else { return };
        if self.compartido.posicion_frames.load(Relaxed) <= c.frames_al_abrir {
            return;
        }
        let c = g.take().unwrap();
        drop(g);
        let corte_ms = c.desde.elapsed().as_millis() as u64;
        let resumen = json!({
            "token_anterior": c.token_anterior,
            "token": c.token,
            "tipo": "REINICIALIZACION_BACKEND",
            "continuidad": "INTERRUMPIDA",
            "corte_medido_ms": corte_ms,
            "frecuencia_anterior": c.frecuencia_anterior,
            "frecuencia_nueva": c.frecuencia_nueva,
            "subdesbordamientos_motor_durante": self.metricas.subdesbordamientos_motor.load(Relaxed).saturating_sub(c.sub_inicio),
            "bit_perfecta": c.bit_perfecta,
            "salida_reiniciada": true,
            "fuente_medicion": "reloj del hilo de la sesión hasta el primer frame consumido (resolución ≈ 3 ms; no incluye la latencia del hardware)",
        });
        self.evento_pista(c.token, Modulo::Motor, Nivel::Advertencia, codigo::TRANSICION_COMPLETADA,
            format!("Transición NO gapless: la salida se reabrió y hubo ≈ {corte_ms} ms sin audio"), Some(resumen.clone()));
        self.anotar_transicion(resumen);
    }

    fn anotar_transicion(&self, v: serde_json::Value) {
        if let Ok(mut l) = self.transiciones.lock() {
            if l.len() >= MAX_RECIENTES { l.pop_front(); }
            l.push_back(v);
        }
    }

    pub fn estado(&self) -> EstadoPipeline {
        EstadoPipeline::desde_u8(self.estado.load(Relaxed))
    }

    /// Cambia de estado solo si la transición es válida
    pub fn pasar_a(&self, nuevo: EstadoPipeline) -> bool {
        let actual = self.estado();
        if actual.puede_pasar_a(nuevo) {
            self.estado.store(nuevo as u8, Relaxed);
            if nuevo.es_final() {
                self.fin_ms.store(self.inicio.elapsed().as_millis() as u64, Relaxed);
            }
            true
        } else {
            false
        }
    }

    /// Evento de la sesión; se etiqueta con la pista que se está decodificando
    pub fn evento(&self, modulo: Modulo, nivel: Nivel, codigo: &'static str, texto: impl Into<String>, datos: Option<serde_json::Value>) {
        let t = self.token_decodificando.load(Relaxed);
        registro().emitir_pista(self.id, if t == 0 { None } else { Some(t) }, modulo, nivel, codigo, texto, datos);
    }

    fn con_datos<T>(&self, f: impl FnOnce(&mut Datos) -> T) -> Option<T> {
        self.datos.lock().ok().map(|mut d| f(&mut d))
    }

    fn fallar(&self, error: ErrorMotor) {
        // Su salida no se reutiliza en la sesión siguiente
        self.compartido.reutilizable.store(false, Relaxed);
        let modulo = if error.codigo.contains("FLUJO") || error.codigo.contains("ACEPTAD") || error.codigo.contains("DISPOSITIVO") || error.codigo.contains("AAUDIO") {
            Modulo::Salida
        } else {
            Modulo::Decodificador
        };
        self.metricas.errores_fatales.fetch_add(1, Relaxed);
        self.evento(modulo, Nivel::Error, error.codigo, error.mensaje.clone(), None);
        self.con_datos(|d| {
            d.motivo = Some(error.codigo.to_string());
            d.errores.push(error);
        });
        self.pasar_a(EstadoPipeline::ErrorFatal);
    }

    fn frecuencias(&self) -> (Option<u32>, Option<u32>) {
        let f = self.frecuencia.load(Relaxed) as u32;
        let fs = self.frecuencia_salida.load(Relaxed) as u32;
        (if f == 0 { None } else { Some(f) }, if fs == 0 { None } else { Some(fs) })
    }

    pub fn posicion_ms(&self) -> u64 {
        // La posición se cuenta en frames de SALIDA
        let f = match self.frecuencias() { (_, Some(fs)) => fs, (Some(f), None) => f, _ => 0 };
        // Frames consumidos desde que empezó la pista que se oye
        let total = self.compartido.posicion_frames.load(Relaxed);
        let token = self.token_actual.load(Relaxed);
        // La última ancla que ya se oyó (o la primera, si aún no empieza): con velocidad, los frames de
        // salida no son los de la pista
        let relativos = self.anclas.lock().ok().and_then(|l| {
            let a = l.iter().rev().filter(|a| a.token == token).find(|a| a.salida <= total).or_else(|| l.iter().find(|a| a.token == token)).copied()?;
            Some((a.pista + total.saturating_sub(a.salida) as f64 * a.velocidad).max(0.0) as u64)
        }).unwrap_or(0);
        frames_a_ms(relativos, f).unwrap_or(0)
    }

    /// Qué puede reportar la salida de esta sesión (Ninguno si no llegó a abrirse)
    fn capacidad(&self) -> CapacidadBackend {
        let abierta = self.con_datos(|d| d.salida.is_some()).unwrap_or(false);
        match (abierta, self.backend()) {
            (false, _) => CapacidadBackend::Ninguno,
            (true, Backend::AAudio) => CapacidadBackend::AAudio,
            (true, Backend::AudioTrack) => CapacidadBackend::AudioTrack,
            (true, Backend::Usb) => CapacidadBackend::Usb,
        }
    }

    pub fn duracion_ms(&self) -> Option<u64> {
        self.con_datos(|d| d.origen.as_ref().and_then(|o| o.duracion_ms)).flatten()
    }

    /// Foto rápida para la consola (se pide varias veces por segundo)
    /// Lo que el reproductor necesita en cada sondeo (revisión del motor): sin métricas,
    /// conversiones ni datos de cada etapa. Mientras se graba una sesión la app sigue
    /// pidiendo la foto completa.
    pub fn foto_ligera(&self) -> serde_json::Value {
        let (duracion, ganancia, motivo, eq_adaptativo) = self
            .con_datos(|d| (d.origen.as_ref().and_then(|o| o.duracion_ms), d.remuestreo.as_ref().and_then(|r| r.ganancia.clone()), d.motivo.clone(),
                d.ecualizador.as_ref().map(|e| json!({
                    "pista_token": e["pista_token"], "db": e["preamp_adaptativo_db"],
                    "origen": e["preamp_adaptativo_origen"], "perfil_hash": e["perfil_hash"],
                }))))
            .unwrap_or_default();
        let errores_pistas: Vec<ErrorPista> = self.errores_pistas.lock().map(|l| l.iter().cloned().collect()).unwrap_or_default();
        json!({
            "sesion": self.id,
            "estado": self.estado(),
            "motivo": motivo,
            "posicion_ms": self.posicion_ms(),
            "pista_actual": self.token_actual.load(Relaxed),
            "errores_pistas": errores_pistas,
            // La app espera a que esté lista la pista a la que saltó (0.24.0)
            "siguiente": self.siguiente_json(),
            "salida_desconectada": self.compartido.salida_perdida(),
            "duracion_ms": duracion,
            "ganancia": ganancia,
            "ruta_salida": self.ruta_salida(),
            // Preamp adaptativo del EQ por pista (la app lo recuerda por canción y perfil)
            "eq_adaptativo": eq_adaptativo,
            "cadena": self.cadena(),
            "tempo": self.tempo_json(),
            "ligera": true,
        })
    }

    /// Todo lo que Core le hizo a la pista que suena y cambia sus muestras. Vacío = sale exacta
    fn cambios_de_core(&self, r: &InfoRemuestreo) -> Vec<&'static str> {
        let actual = self.token_actual.load(Relaxed);
        let dsp = self.eq_altero_pista.load(Relaxed);
        [
            (r.estado == "ACTIVO", "REMUESTREO"),
            (r.salida_exacta == Some(false), "FORMATO"),
            (r.rg_altera(), "VOLUMEN_PAREJO"),
            (r.downmix, "CANALES"),
            (dsp && r.crossfeed.is_some(), "CROSSFEED"),
            (dsp && r.efectos.is_some(), "EFECTOS"),
            (dsp && r.crossfeed.is_none() && r.efectos.is_none(), "ECUALIZADOR"),
            // Entró con crossfade: su principio sonó mezclado con otra
            (self.mezcla_pista.load(Relaxed) == actual, "MEZCLA"),
            (!self.tempo_dicho.lock().is_ok_and(|t| t.is_none_or(|t| t.0 != actual)), "VELOCIDAD_Y_TONO"),
        ].into_iter().filter(|x| x.0).map(|x| x.1).collect()
    }

    /// 0.38.0: lo de Core, y lo que hay entre Core y el DAC. Solo se sabe que llega intacta si va directo por USB. None = aún no se sabe
    fn cambios_hasta_el_dac(&self, r: Option<&InfoRemuestreo>, con_salida: bool) -> Option<Vec<&'static str>> {
        let mut v = self.cambios_de_core(r.filter(|_| con_salida)?);
        if self.backend() != Backend::Usb { v.push("ANDROID"); }
        else if crate::usb::exclusivo::activo().is_some_and(|e| e.baja_el_volumen()) { v.push("VOLUMEN"); }
        // Nada de lo de arriba lo explica: es una falla de Nepantla, y se dice
        if v.is_empty() && self.comprobado().is_some_and(|c| c[1] > 0) { v.push("MUESTRAS"); }
        Some(v)
    }

    /// Con BitPerfect encendido, si la canción llega intacta y, si no, por qué. Una vez por canción, y otra si cambia. `ya`: aunque el volumen todavía se mueva, porque la sesión se acaba
    fn anotar_bitperfect(&self, ya: bool) {
        if !self.plan().is_some_and(|p| p.intacta()) || self.backend() != Backend::Usb || !self.compartido.listo.load(Relaxed) { return; }
        // Al encenderlo sube desde abajo en un par de segundos: decir «va por BitperfectXMixed» y enseguida lo contrario solo confunde
        if !ya && crate::usb::exclusivo::activo().is_some_and(|e| e.volumen_se_mueve()) { return; }
        let Some(cambios) = self.con_datos(|d| (d.remuestreo.clone(), d.salida.is_some())).and_then(|(r, con)| self.cambios_hasta_el_dac(r.as_ref(), con)) else { return };
        let ahora = (self.token_actual.load(Relaxed), cambios);
        let Ok(mut dicho) = self.bitperfect_dicho.lock() else { return };
        // Mientras se mueve la barra puede cambiar en cada paso: vale lo que siga igual a la siguiente revisión
        if dicho.0.as_ref() == Some(&ahora) { dicho.1 = None; return; }
        if !ya && dicho.1.as_ref() != Some(&ahora) { dicho.1 = Some(ahora); return; }
        *dicho = (Some(ahora.clone()), None);
        drop(dicho);
        let volumen = crate::usb::exclusivo::activo().map(|e| e.quien_baja());
        let texto = if ahora.1.is_empty() { "BitPerfect: esta canción llega intacta al DAC".to_string() }
            else { format!("Va por BitperfectXMixed, por: {}", ahora.1.join(", ")) };
        let texto = match &volumen { Some(v) => format!("{texto}. Volumen: {v}"), None => texto };
        self.evento_pista(ahora.0, Modulo::Salida, Nivel::Info, "BITPERFECT", texto, Some(json!({"cambios": ahora.1, "volumen": volumen, "comprobado": self.comprobado()})));
    }

    /// BitPerfect, desde que empezó la canción: muestras que se le dieron al USB iguales a las del archivo, distintas, y paquetes que el USB no mandó. None = no se
    /// está comprobando
    fn comprobado(&self) -> Option<[u64; 3]> {
        if self.backend() != Backend::Usb || !self.plan()?.intacta() { return None; }
        let ahora = crate::usb::exclusivo::activo()?.comprobado();
        let antes = *self.comprobado_al_empezar.lock().unwrap_or_else(|e| e.into_inner());
        Some([0, 1, 2].map(|k| ahora[k].saturating_sub(antes[k])))
    }

    /// 0.15.0 #5: la cadena real de la pista que suena, para la pestaña Audio: de dónde viene,
    /// cómo se remuestrea y con qué precisión, y en qué formato se pidió y se entrega la salida.
    /// La interfaz arma sus textos con esto (nada se afirma sin que lo diga el motor).
    pub fn cadena(&self) -> serde_json::Value {
        let (origen, remuestreo, salida) = self
            .con_datos(|d| (d.origen.clone(), d.remuestreo.clone(), d.salida.clone()))
            .unwrap_or_default();
        json!({
            // Todo el procesado de Core es f64; la excepción (SoXR por debajo de Muy alta) va en el remuestreo
            "proceso_bits": 64,
            "fuente": origen.as_ref().map(|o| json!({
                "formato_muestra": o.formato_muestra,
                "bits": o.bits,
                "frecuencia": o.frecuencia,
                "codec": o.codec,
                // Un códec con pérdida, que entrega float de 32 bits
                "codec_float32": o.codec.as_deref().is_some_and(decodificador::codec_con_perdida),
            })),
            "remuestreo": remuestreo.as_ref().map(|r| json!({
                "estado": r.estado,
                "solicitado": r.solicitado,
                "motor": r.motor,
                "entrada_hz": r.entrada_hz,
                "salida_hz": r.salida_hz,
                "bits": (r.estado == "ACTIVO").then(|| bits_de_remuestreo(&r.solicitado, r.motor.as_deref())),
            })),
            // Lo que pidió el plan para esta pista (antes de los respaldos de #4.1 y #6)
            "formato_pedido": remuestreo.as_ref().and_then(|r| r.formato_pedido.clone())
                .or_else(|| self.plan().map(|p| crate::salida::codigos::texto_formato(p.formato()))),
            "formato_entregado": salida.as_ref().and_then(|s| s.formato_aceptado.clone()),
            "frecuencia_pedida": remuestreo.as_ref().and_then(|r| r.frecuencia_pedida),
            "frecuencia_entregada": salida.as_ref().and_then(|s| s.frecuencia_aceptada),
            // 0.34.6: por dónde sale de verdad, y a qué va su mezclador. null = no hay salida abierta
            "backend": salida.as_ref().map(|_| self.backend()),
            "mezclador_hz": salida.as_ref().and_then(|s| s.frecuencia_mezclador_sondeo),
            "salida_exacta": remuestreo.as_ref().and_then(|r| r.salida_exacta),
            "cambios": self.cambios_hasta_el_dac(remuestreo.as_ref(), salida.is_some()),
            // En BitPerfect: lo entregado al USB contra lo leído del archivo. null = no se comprueba
            "comprobado": self.comprobado().filter(|_| salida.is_some()).map(|c| json!({"iguales": c[0], "distintas": c[1], "paquetes_perdidos": c[2]})),
        })
    }

    /// Frames que el decodificador deja en el búfer de `capacidad_frames` (1 s): todo, o con la
    /// pantalla del EQ abierta (aviso vigente), lo del búfer bajo del formato
    fn objetivo_bufer_frames(&self, capacidad_frames: usize) -> usize {
        if !self.ecualizador.pantalla_abierta() {
            return capacidad_frames;
        }
        ((capacidad_frames as u64 * self.bufer_bajo_ms.load(Relaxed) / 1000) as usize).clamp(1, capacidad_frames)
    }

    fn siguiente_json(&self) -> serde_json::Value {
        self.siguiente.lock().map(|s| match &*s {
            Siguiente::Ninguna => json!({"estado": "NINGUNA"}),
            Siguiente::Preparando { token } => json!({"estado": "PREPARANDO", "token": token}),
            Siguiente::Lista(p) => json!({"estado": "LISTA", "token": p.token, "ms_preparacion": p.ms_preparacion}),
            Siguiente::Fallida(e) => json!({"estado": "FALLIDA", "token": e.token, "error": e}),
        }).unwrap_or(serde_json::Value::Null)
    }

    pub fn foto(&self) -> serde_json::Value {
        let (f, fs) = self.frecuencias();
        let (origen, pcm, salida, conversiones, motivo, remuestreo, gapless, ecualizador) = self
            .con_datos(|d| (d.origen.clone(), d.pcm.clone(), d.salida.clone(), d.conversiones.clone(), d.motivo.clone(), d.remuestreo.clone(), d.gapless.clone(), d.ecualizador.clone()))
            .unwrap_or_default();
        let siguiente = self.siguiente_json();
        let errores_pistas: Vec<ErrorPista> = self.errores_pistas.lock().map(|l| l.iter().cloned().collect()).unwrap_or_default();
        let transiciones: Vec<serde_json::Value> = self.transiciones.lock().map(|l| l.iter().cloned().collect()).unwrap_or_default();
        let mut metricas = self.metricas.foto(f, fs, self.capacidad());
        metricas.bufer = metricas.bufer.con_ocupacion(self.por_oir(), fs.or(f));
        let fin = self.fin_ms.load(Relaxed);
        json!({
            "sesion": self.id,
            "backend": self.backend(),
            "estado": self.estado(),
            "motivo": motivo,
            "posicion_ms": self.posicion_ms(),
            // Cadena de pistas: lo que se oye, lo que se decodifica y lo que sigue
            "pista_actual": self.token_actual.load(Relaxed),
            "pista_decodificando": self.token_decodificando.load(Relaxed),
            "transicion_pendiente": self.transicion_pendiente(),
            "siguiente": siguiente,
            "errores_pistas": errores_pistas,
            "transiciones": transiciones,
            "gapless_pista": gapless,
            // El flujo murió (se desconectó, u otro error): la app abre otra sesión en la misma posición
            "salida_desconectada": self.compartido.salida_perdida(),
            "duracion_ms": origen.as_ref().and_then(|o| o.duracion_ms),
            "decodificador": nombre_y_version(origen.as_ref().map(|o| o.decodificador.as_str())),
            "version_motor": env!("CARGO_PKG_VERSION"),
            // Terminada, ya no corre: la app conserva la última sesión, y parecía que seguía trabajando
            "tiempo_sesion_ms": if fin > 0 { fin } else { self.inicio.elapsed().as_millis() as u64 },
            "origen": origen,
            "pcm": pcm,
            "conversiones": conversiones,
            "ganancia": remuestreo.as_ref().and_then(|r| r.ganancia.clone()),
            "remuestreo": remuestreo,
            "dsp": SeccionDsp::de(ecualizador.as_ref(), remuestreo.as_ref().map(|r| r.modulos_dsp()).unwrap_or_default()),
            "ecualizador": ecualizador,
            // Búfer que deja el decodificador (1 s, o el bajo con la pantalla del EQ abierta)
            "tempo": self.tempo_json(),
            "bufer_objetivo_ms": if self.ecualizador.pantalla_abierta() { self.bufer_bajo_ms.load(Relaxed) } else { 1000 },
            "salida": salida,
            // Del momento, no de cuando se abrió la salida: se repite al cambiar de dispositivo (0.25.0)
            "ultimo_sondeo": crate::salida::sondeo_en_cache().map(|x| x.a_json()),
            "ruta_salida": self.ruta_salida(),
            "cadena": self.cadena(),
            // 0.16.0 #4B: el ecualizador pedido para cada pista reciente (por token)
            "eq_pistas": self.eq_pistas.lock().map(|m| m.iter().map(|(t, e)| (t.to_string(), e.a_json())).collect::<serde_json::Map<_, _>>()).unwrap_or_default(),
            // 0.20.0: la pista que se oye es DSD (null si no). El diagnóstico de reproducción de la
            // app se arma con esta foto, no con `informe`
            "dsd": self.seccion_dsd(&metricas),
            "metricas": metricas,
        })
    }

    pub fn informe(&self) -> InformeMotor {
        let (f, fs) = self.frecuencias();
        let d = self.datos.lock().ok();
        let (origen, pcm, salida, conversiones, errores, extra, motivo, remuestreo, ecualizador) = match d {
            Some(d) => (d.origen.clone(), d.pcm.clone(), d.salida.clone(), d.conversiones.clone(), d.errores.clone(), d.limitaciones_extra.clone(), d.motivo.clone(), d.remuestreo.clone(), d.ecualizador.clone()),
            None => (None, None, None, vec![], vec![], vec![], None, None, None),
        };
        // Lo que pase después de Core (Android, el volumen) no cuenta aquí: `cambios_hasta_el_dac` sí lo dice
        let bit_perfecta = remuestreo.as_ref().map(|r| self.cambios_de_core(r).is_empty());
        let dsp = SeccionDsp::de(ecualizador.as_ref(), remuestreo.as_ref().map(|r| r.modulos_dsp()).unwrap_or_default());
        let mut limitaciones = informe::limitaciones_base();
        limitaciones.extend(extra);
        let fin = self.fin_ms.load(Relaxed);
        let metricas = self.metricas.foto(f, fs, self.capacidad());
        let dsd = self.seccion_dsd(&metricas);
        InformeMotor {
            version_esquema: informe::VERSION_ESQUEMA,
            version_motor: env!("CARGO_PKG_VERSION"),
            id_sesion: self.id,
            backend_salida: serde_json::to_value(self.backend()).ok().and_then(|v| v.as_str().map(String::from)).unwrap_or_default(),
            duracion_sesion_ms: if fin > 0 { fin } else { self.inicio.elapsed().as_millis() as u64 },
            estado_final: serde_json::to_value(self.estado()).ok().and_then(|v| v.as_str().map(String::from)).unwrap_or_default(),
            motivo_terminacion: motivo,
            decodificador: SeccionDecodificador { backend: origen.as_ref().map(|o| o.decodificador.clone()), nombre: origen.as_ref().and_then(|o| o.codec.clone()) },
            origen,
            pcm,
            conversiones_aplicadas: conversiones,
            remuestreo,
            dsp,
            ecualizador,
            bit_perfecta,
            salida,
            ultimo_sondeo: crate::salida::sondeo_en_cache().map(|x| x.a_json()),
            metricas,
            eventos: registro().de_sesion(self.id),
            errores,
            limitaciones,
            dsd,
        }
    }
}

/// Vigila los contadores del callback, toma muestras de ocupación cada 250 ms
/// y convierte los cambios en eventos (el callback nunca registra nada)
struct Vigia {
    subdesbordamientos: u64,
    xruns: i32,
    errores_salida: u64,
    ultimo: Instant,
    /// Desde cuándo está en pausa (None = sonando)
    pausa_desde: Option<Instant>,
    /// La salida de Android está detenida por una pausa larga
    reposo: bool,
    /// Android no aceptó pausar la salida: no se reintenta en esta pausa
    reposo_fallido: bool,
    /// Veces que el DAC USB dejó de aceptar música y se siguió. None = aún no se mira
    recuperados: Option<u32>,
    suelto: Option<(bool, u32)>,
    /// Ritmo medido al que la salida consume el búfer (frames/s; 0 = aún no se sabe) y la
    /// última muestra (cuándo, posición): con eso se duerme hasta que quede medio búfer
    ritmo: f64,
    muestra_ritmo: Option<(Instant, u64)>,
    /// La última medición fue en pausa (o llenando): la siguiente tampoco cuenta
    sin_ritmo_desde_pausa: bool,
    ultimo_dormir: Duration,
}

impl Vigia {
    fn nuevo() -> Self {
        Self { subdesbordamientos: 0, xruns: 0, errores_salida: 0, ultimo: Instant::now(), pausa_desde: None, reposo: false, reposo_fallido: false, recuperados: None, suelto: None,
            ritmo: 0.0, muestra_ritmo: None, sin_ritmo_desde_pausa: true, ultimo_dormir: ESPERA_SONANDO }
    }

    /// Cuánto dormir con el búfer lleno: hasta que quede la mitad, al ritmo medido de la
    /// salida (entre 20 y 250 ms, y a lo más el doble que la vez anterior). En pausa, o justo
    /// después, la medición no vale: se vuelve a empezar desde 20 ms.
    fn dormir_con_bufer_lleno(&mut self, s: &Sesion, ocupado_frames: usize, capacidad_frames: usize) -> Duration {
        let ahora = Instant::now();
        let pos = s.compartido.posicion_frames.load(Relaxed);
        let en_pausa = s.compartido.pausa.load(Relaxed) || !s.compartido.listo.load(Relaxed);
        let medible = !en_pausa && !self.sin_ritmo_desde_pausa;
        self.sin_ritmo_desde_pausa = en_pausa;
        match self.muestra_ritmo {
            Some((t, p)) if medible => {
                let dt = ahora.duration_since(t).as_secs_f64();
                if dt < 0.015 {
                    return self.ultimo_dormir;
                }
                if pos > p && dt <= 0.3 {
                    let r = (pos - p) as f64 / dt;
                    self.ritmo = if self.ritmo > 0.0 { 0.7 * self.ritmo + 0.3 * r } else { r };
                } else {
                    self.ritmo = 0.0;
                }
            }
            _ => self.ritmo = 0.0,
        }
        self.muestra_ritmo = Some((ahora, pos));
        let sobra = ocupado_frames.saturating_sub(capacidad_frames / 2) as f64;
        let d = if self.ritmo <= 0.0 {
            ESPERA_SONANDO
        } else {
            Duration::from_secs_f64(sobra / self.ritmo).clamp(ESPERA_SONANDO, ESPERA_BUFER_LLENO_MAX.min(self.ultimo_dormir * 2))
        };
        self.ultimo_dormir = d;
        d
    }

    /// `ocupado_frames`: ocupación actual del búfer (la ve el productor)
    fn revisar(&mut self, s: &Sesion, flujo: Option<&dyn crate::salida::FlujoActivo>, ocupado_frames: u64) {
        if self.ultimo.elapsed() < Duration::from_millis(250) {
            return;
        }
        self.ultimo = Instant::now();
        // En pausa la salida entrega silencio, y con eso no se puede medir
        if (s.compartido.vibracion.activa() || s.compartido.visual.activo()) && s.compartido.listo.load(Relaxed) && !s.compartido.pausa.load(Relaxed) {
            if let Some(ms) = flujo.and_then(|f| f.retraso_ms()) {
                s.compartido.vibracion.medir_retraso(ms);
                s.compartido.visual.medir_retraso(ms);
            }
        }
        let m = &s.metricas;
        // Muestra de ocupación a intervalo fijo, solo mientras suena de verdad
        if s.compartido.listo.load(Relaxed) && !s.compartido.pausa.load(Relaxed) && !s.compartido.sin_mas_audio.load(Relaxed) {
            m.muestrear_ocupacion(ocupado_frames);
        }
        let sub = m.subdesbordamientos_motor.load(Relaxed);
        if sub > self.subdesbordamientos {
            s.evento(Modulo::Bufer, Nivel::Advertencia, codigo::SUBDESBORDAMIENTO_BUFER,
                format!("La salida pidió audio y el búfer no tenía suficiente ({} nuevos)", sub - self.subdesbordamientos),
                Some(json!({"total": sub, "ocupacion_frames": ocupado_frames, "fuente": "callback del motor"})));
            self.subdesbordamientos = sub;
        }
        if let Some(x) = flujo.and_then(|f| f.subdesbordamientos_backend()) {
            m.subdesbordamientos_backend.store(x.max(0) as i64, Relaxed);
            // La cuenta es del flujo: al reabrir la salida empieza otra vez
            if x < self.xruns { self.xruns = 0; }
            if x > self.xruns {
                let (quien, fuente) = s.backend().contador();
                let nuevos = x - self.xruns;
                let corte = flujo.and_then(|f| f.ultimo_corte());
                let texto = match corte {
                    Some(c) => {
                        let dato = |x: Option<u32>| x.map_or("no se sabe".to_string(), |n| n.to_string());
                        format!("El DAC se quedó sin música ({nuevos} {}): Nepantla tardó {} ms en mandarle más, y tenía para {}. Milisegundos sin turno de CPU: {}. Lecturas de memoria: {}",
                            if nuevos == 1 { "vez" } else { "veces" }, c.espera_ms, c.tenia_ms, dato(c.sin_turno_ms), dato(c.lecturas_de_memoria))
                    }
                    None => format!("{quien} reporta {nuevos} subdesbordamientos nuevos"),
                };
                s.evento(Modulo::Salida, Nivel::Advertencia, codigo::SUBDESBORDAMIENTO_SISTEMA, texto, Some(json!({"total": x, "fuente": fuente, "espera_ms": corte.map(|c| c.espera_ms),
                    "sin_turno_ms": corte.and_then(|c| c.sin_turno_ms), "lecturas_de_memoria": corte.and_then(|c| c.lecturas_de_memoria)})));
                self.xruns = x;
                if let Some(b) = flujo.and_then(|f| f.agrandar_bufer()) {
                    let hz = s.frecuencia_salida.load(Relaxed);
                    s.con_datos(|d| if let Some(i) = d.salida.as_mut().filter(|_| hz > 0) {
                        i.latencia_estimada_ms = Some(b.ahora as f64 * 1000.0 / hz as f64);
                    });
                    s.evento(Modulo::Salida, Nivel::Info, codigo::BUFER_SALIDA_AGRANDADO,
                        format!("Búfer de AAudio: {} → {} frames, para que no se repitan los cortes", b.antes, b.ahora),
                        Some(json!({"antes_frames": b.antes, "ahora_frames": b.ahora})));
                }
            }
        }
        s.anotar_bitperfect(false);
        let usb = crate::usb::exclusivo::activo().filter(|_| s.backend() == Backend::Usb);
        if let Some(e) = &usb {
            let n = e.recuperados();
            if n > self.recuperados.unwrap_or(n) {
                s.evento(Modulo::Salida, Nivel::Advertencia, "USB_RECUPERADO", format!("El DAC no aceptó un envío ({}) pero sigue conectado: se puso todo otra vez y la música sigue", e.motivo()), Some(json!({"total": n})));
            }
            self.recuperados = Some(n);
            let ahora = e.suelto();
            if self.suelto.is_some_and(|antes| antes != ahora) {
                let (codigo, texto) = if ahora.0 { ("USB_SUELTO", "El DAC se le devolvió a Android: no suena nada") } else { ("USB_RETOMADO", "Nepantla volvió a tomar el DAC") };
                let espero = Some(e.espero_ms()).filter(|ms| !ahora.0 && *ms > 0);
                let texto = espero.map_or(texto.to_string(), |ms| format!("{texto}, tras esperar {ms} ms a Android"));
                s.evento(Modulo::Salida, Nivel::Info, codigo, texto, Some(json!({"veces": ahora.1, "espero_ms": espero})));
            }
            self.suelto = Some(ahora);
        }
        let err = m.errores_salida.load(Relaxed);
        if err > self.errores_salida {
            let tipo = s.compartido.error_backend.load(Relaxed);
            s.evento(Modulo::Salida, Nivel::Error, codigo::ERROR_SALIDA,
                match tipo {
                    1 => match usb.map(|e| e.motivo()).filter(|x| !x.is_empty()) {
                        Some(motivo) => format!("Se perdió el DAC USB: {motivo}"),
                        None => "El dispositivo de salida se desconectó".to_string(),
                    },
                    crate::salida::ERROR_BACKEND_PANICO => "El callback de audio falló (pánico atrapado): se entregó silencio".to_string(),
                    _ => "El backend de salida reportó un error".to_string(),
                },
                Some(json!({"total": err})));
            self.errores_salida = err;
        }
    }

    /// Pausa larga: tras `reposo_tras_ms` en pausa se detiene la salida de Android (el
    /// callback deja de entregar silencio); al reanudar se vuelve a arrancar. El búfer y
    /// la posición se conservan: lo que sigue sonando es exactamente lo que faltaba.
    fn atender_reposo(&mut self, s: &Sesion, flujo: &dyn crate::salida::FlujoActivo) {
        if s.compartido.pausa.load(Relaxed) {
            let desde = *self.pausa_desde.get_or_insert_with(Instant::now);
            if !self.reposo && !self.reposo_fallido && desde.elapsed() >= Duration::from_millis(s.reposo_tras_ms.load(Relaxed)) {
                match flujo.pausar_salida() {
                    Ok(()) => {
                        self.reposo = true;
                        s.evento(Modulo::Salida, Nivel::Info, codigo::SALIDA_EN_REPOSO,
                            "Pausa larga: la salida de audio se detiene hasta reanudar",
                            Some(json!({"ms_en_pausa": desde.elapsed().as_millis() as u64})));
                    }
                    Err(e) => {
                        // Sin reposo: la salida sigue con silencio, como antes. No se reintenta.
                        self.reposo_fallido = true;
                        s.evento(Modulo::Salida, Nivel::Advertencia, codigo::ERROR_SALIDA,
                            format!("No se pudo poner la salida en reposo: {e}"), None);
                    }
                }
            }
        } else {
            self.pausa_desde = None;
            self.reposo_fallido = false;
            if self.reposo {
                self.despertar_salida(s, flujo);
            }
        }
    }

    /// Vuelve a arrancar la salida en reposo. Si Android no la arranca, se trata como
    /// salida perdida: la app abre una sesión nueva en la misma posición (recuperación).
    fn despertar_salida(&mut self, s: &Sesion, flujo: &dyn crate::salida::FlujoActivo) {
        self.reposo = false;
        match flujo.reanudar_salida() {
            Ok(()) => s.evento(Modulo::Salida, Nivel::Info, codigo::SALIDA_REANUDADA,
                "La salida de audio vuelve a arrancar", None),
            Err(e) => {
                s.metricas.errores_salida.fetch_add(1, Relaxed);
                s.compartido.error_backend.store(1, Relaxed);
                s.evento(Modulo::Salida, Nivel::Error, codigo::ERROR_SALIDA,
                    format!("La salida no volvió a arrancar tras la pausa: {e}"), Some(json!({"salida_desconectada": true})));
            }
        }
    }

    /// Revisión final, sin esperar el intervalo
    fn revisar_ya(&mut self, s: &Sesion, flujo: Option<&dyn crate::salida::FlujoActivo>, ocupado_frames: u64) {
        self.ultimo = Instant::now() - Duration::from_secs(1);
        self.revisar(s, flujo, ocupado_frames);
        s.anotar_bitperfect(true);
    }
}

/// Abre la salida: (petición, consumidor del búfer, estado compartido) → flujo + lo que aceptó.
/// En Android es AAudio o AudioTrack; en las pruebas, una salida simulada.
pub type AbrirSalida<'a> = dyn FnMut(Peticion, Lector, Arc<Compartido>) -> Result<(Box<dyn FlujoActivo>, InfoSalida), ErrorMotor> + 'a;

/// Abre una pista (contenedor + decodificador) sin tocar el búfer ni la salida
pub fn abrir_fuente(fuente: Fuente) -> Result<Abierto, ErrorMotor> {
    let mut a = decodificador::abrir_con(fuente.lector, &fuente.extension, fuente.dsd)?;
    a.peticion_ganancia = fuente.ganancia;
    a.nombre = fuente.nombre;
    if let decodificador::Lector::Propio(f) = &mut a.lector {
        a.empalme = f.empalme().map(Arc::new);
    }
    if a.info.frecuencia.filter(|f| *f > 0).is_none() {
        return Err(ErrorMotor::fatal("FRECUENCIA_DESCONOCIDA", "El archivo no declara su frecuencia de muestreo"));
    }
    if let Some(t) = a.peticion_ganancia.as_ref().and_then(|p| p.tramo) {
        crate::virtuales::aplicar(&mut a, t)?;
    }
    Ok(a)
}

/// Fuente a partir de un archivo (lectura contada en las métricas de la sesión)
pub fn fuente_de_archivo(s: &Sesion, archivo: std::fs::File, extension: String, token: u64) -> Fuente {
    let tamano = archivo.metadata().ok().map(|m| m.len());
    if crate::en_vivo::es_tubo(&archivo) {
        s.en_vivo.store(true, Relaxed);
        let contado = decodificador::LectorContado::nuevo(archivo, None, s.metricas.clone());
        return Fuente { token, lector: Box::new(crate::en_vivo::EnVivo::nuevo(contado)), extension, ganancia: None, nombre: None, dsd: Default::default() };
    }
    let nombre = nombre_de_archivo(&archivo);
    Fuente { token, lector: Box::new(decodificador::LectorContado::nuevo(archivo, tamano, s.metricas.clone())), extension, ganancia: None, nombre, dsd: Default::default() }
}

/// DSD_ABIERTO: lo que el lector DSD dejó al abrir (tasa, canales, frames declarados, retardo)
/// más el archivo y los ms que tardó toda la apertura. Otros formatos no lo emiten.
fn evento_apertura(s: &Sesion, token: u64, a: &Abierto, ms: f64) {
    let Some(mut datos) = a.diagnostico_apertura.clone() else { return };
    datos["archivo"] = json!(a.nombre);
    datos["ms_apertura"] = json!((ms * 10.0).round() / 10.0);
    let texto = format!("{} · {} canales · {} frames declarados a {:.1} kHz · retardo {} frames ({}) · abierto en {:.1} ms · modo {} · {}",
        datos["tasa"].as_str().unwrap_or("DSD"), datos["canales"], datos["frames_total"],
        datos["frecuencia_salida"].as_f64().unwrap_or(0.0) / 1000.0, datos["retardo_frames"], datos["retardo_exacto"], ms,
        datos["modo"].as_str().unwrap_or("normal"), datos["precision"].as_str().unwrap_or("f64"));
    // Para la sección «dsd» del informe (las últimas pistas: la que suena y la siguiente)
    let guardado = datos.clone();
    s.con_datos(|d| {
        d.dsd_pistas.retain(|p| p.token != token);
        d.dsd_pistas.push(PistaDsd { token, abierto: guardado, ritmo: a.ritmo.clone() });
        if d.dsd_pistas.len() > 4 {
            d.dsd_pistas.remove(0);
        }
    });
    s.evento_pista(token, Modulo::Decodificador, Nivel::Info, codigo::DSD_ABIERTO, texto, Some(datos));
}

/// Nombre del archivo detrás del descriptor (la app solo pasa el descriptor): la ruta que da
/// /proc/self/fd (en Android, la de /storage para lo que viene de MediaStore). None si no es
/// un archivo con ruta (una tubería, un descriptor anónimo)
fn nombre_de_archivo(archivo: &std::fs::File) -> Option<String> {
    #[cfg(unix)]
    {
        use std::os::fd::AsRawFd;
        let ruta = std::fs::read_link(format!("/proc/self/fd/{}", archivo.as_raw_fd())).ok()?;
        if !ruta.is_absolute() {
            return None;
        }
        ruta.file_name().map(|n| n.to_string_lossy().into_owned())
    }
    #[cfg(not(unix))]
    {
        let _ = archivo;
        None
    }
}

/// Encoder delay / padding tal como los declara el contenedor (nunca inventados)
pub fn datos_gapless(a: &Abierto) -> serde_json::Value {
    let declarado = !a.retardo_supuesto && (a.retardo_codificador.is_some() || a.relleno_codificador.is_some());
    json!({
        "retardo_codificador_frames": a.retardo_codificador,
        "relleno_codificador_frames": a.relleno_codificador,
        "metadatos_gapless": if declarado { "DECLARADOS_POR_EL_CONTENEDOR" } else if a.retardo_supuesto { "SUPUESTOS_AAC" } else { "NO_DISPONIBLES" },
        "recorte": if declarado { "Symphonia recorta el retardo y el relleno declarados" }
                   else if a.retardo_supuesto { "El contenedor no declara el retardo: se quita el mínimo de un AAC-LC" }
                   else { "Sin recorte: el contenedor no declara retardo ni relleno" },
    })
}

/// Lo que se pide después del ecualizador: el crossfeed y los efectos
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Oido {
    crossfeed: NivelCrossfeed,
    efectos: AjusteEfectos,
}

/// Quienes lo hacen. Los efectos van al final: el balance tiene que mandar sobre todo lo demás
struct Oidos {
    crossfeed: Crossfeed,
    efectos: Efectos,
}

impl Oidos {
    fn nuevos(frecuencia: u32) -> Self { Self { crossfeed: Crossfeed::nuevo(frecuencia), efectos: Efectos::nuevo(frecuencia) } }
    fn altera(&self, o: Oido) -> bool { self.crossfeed.altera(o.crossfeed) || self.efectos.altera(o.efectos) }
    fn reiniciar(&mut self, o: Oido, sonando: bool) {
        self.crossfeed.reiniciar(o.crossfeed);
        self.efectos.reiniciar(o.efectos, sonando);
    }
    fn procesar(&mut self, o: Oido, datos: &mut [f64]) -> bool {
        // Los dos, siempre: con `||` el segundo no correría
        self.crossfeed.procesar(o.crossfeed, datos) | self.efectos.procesar(o.efectos, datos)
    }
}

/// La salida abierta y su búfer: sobreviven entre pistas mientras la frecuencia no cambie
struct SalidaAbierta {
    flujo: Box<dyn FlujoActivo>,
    /// En f64: convierte el callback (salida/bufer.rs)
    productor: Escritor,
    frecuencia: u32,
    /// Formato con que quedó abierta (AAUDIO_FORMAT_*): el del plan o uno de respaldo
    formato: i32,
    /// Ecualizador v1: vive con la salida (misma frecuencia para todas las pistas de la cadena)
    eq: crate::ecualizador::Ecualizador,
    /// Va después del ecualizador, y también vive con la salida
    oidos: Oidos,
    /// Lo último que pasó por el ecualizador, por si hay que volver a mezclarlo (0.23.0)
    historial: cruce::Historial,
    /// Velocidad y tono: None a 1× y tono 0 (la etapa no existe)
    tempo: Option<crate::tempo::Tempo>,
    /// Ya salió audio desde que se abrió o se buscó: encender la etapa entra cruzando desde el original
    sonaba: bool,
}

/// Una pista con su formato de procesamiento decidido
struct PistaConfigurada {
    token: u64,
    abierto: Abierto,
    info: InfoOrigen,
    pcm: DescriptorFlujo,
    conversiones: Vec<String>,
    frecuencia: u32,
    destino: u32,
    convertidor: Option<Box<dyn crate::remuestreo::Convertidor>>,
    remuestreo: InfoRemuestreo,
    gapless: serde_json::Value,
    ganancia: crate::replaygain::InfoGanancia,
    /// Más de 2 canales: downmix ITU a estéreo (bloque 5a)
    downmix: Option<crate::contratos::Downmix>,
    /// Primer tramo ya remuestreado al prepararla (solo la pista siguiente)
    tramo_previo: Option<TramoPrevio>,
    /// Limitador, nivel y paso a 32 bits; puede venir de la pista anterior (gapless)
    nivelador: Option<Nivelador>,
    /// Salida de 16 o de 24 bits con dither
    dither: bool,
    /// La salida es de 16 o de 24 bits (con o sin dither): si el ecualizador altera el audio, hace falta
    salida_corta: bool,
    /// 0.15.0 #4: la salida es float de 32 bits (sin dither)
    salida_flotante: bool,
    /// Formato de salida fijado (AAUDIO_FORMAT_*; 0 = aún no)
    formato: i32,
    /// 0.16.0 #4C: al seguir con el remuestreador de la anterior, frames de salida que aún son de
    /// ella: el ecualizador de esta pista empieza después de esos (la frontera exacta)
    eq_diferido: usize,
    /// Terminó bien y su remuestreador aún guarda la cola del filtro: se vacía cuando se
    /// sepa qué sigue (si la siguiente continúa con el mismo remuestreador, no se vacía)
    vaciado_pendiente: bool,
    /// Frames de salida ya entregados desde el principio de la pista (0.23.0: dice cuánto falta para
    /// su crossfade). Negativo: lo que el remuestreador aún debía de la anterior.
    posicion_salida: i64,
}

impl PistaConfigurada {
    /// Margen efectivo de esta pista (dB); 0 sin remuestreo
    fn margen_efectivo_db(&self) -> f64 {
        self.remuestreo.margen_db.unwrap_or(0.0)
    }

    /// Descripción corta del formato de procesamiento (para ver si cambió)
    fn procesamiento(&self) -> String {
        match &self.convertidor {
            Some(c) => format!("{} → {} Hz ({})", self.frecuencia, self.destino, c.motor()),
            None => format!("{} Hz sin conversión", self.destino),
        }
    }
}

/// Por las posiciones que declara el archivo; si no, la distribución habitual de WAV
fn posiciones_de(abierto: &Abierto, canales: usize) -> Vec<u64> {
    if abierto.posiciones.len() == canales {
        abierto.posiciones.clone()
    } else {
        crate::contratos::posiciones_por_cantidad(canales)
    }
}

/// Frecuencia de salida y remuestreador que usará una pista, sin registrar nada (para
/// preparar la siguiente). None si no habrá remuestreo.
fn ruta_prevista(s: &Sesion, frecuencia: u32, mezclador: Option<u32>) -> Option<(u32, Remuestreador)> {
    let (destino, r) = match s.plan() {
        Some(plan) => (destino_de(s, &plan, frecuencia, mezclador), remuestreador_del_plan(s.remuestreador)),
        None => match crate::remuestreo::decidir(s.remuestreador, frecuencia, mezclador) {
            (d, "ACTIVO") => (d, s.remuestreador),
            _ => return None,
        },
    };
    (destino != frecuencia).then_some((destino, r))
}

/// Segundos de la pista siguiente que se dejan decodificados y remuestreados al prepararla
const TRAMO_PREVIO_S: f64 = 1.5;

/// Hilo de preparación: decodifica el primer tramo y, si se sabe la ruta, lo remuestrea
fn preparar_tramo(s: &Sesion, abierto: &mut Abierto, seguir: &dyn Fn() -> bool) -> (Option<TramoPrevio>, crate::diagnostico::metricas::Metricas) {
    let frecuencia = abierto.info.frecuencia.unwrap_or(0);
    let metricas = decodificador::predecodificar(abierto, (frecuencia as f64 * TRAMO_PREVIO_S) as u64, &s.parar, seguir);
    let mezclador = match s.mezclador_sesion.load(Relaxed) { 0 => None, m => Some(m) };
    let Some((destino, remuestreador)) = ruta_prevista(s, frecuencia, mezclador) else { return (None, metricas) };
    // Misma frecuencia de entrada y de salida que la que suena: seguirá con su remuestreador
    // (frontera continua); su primer tramo solo se deja decodificado
    if s.frecuencia.load(Relaxed) == frecuencia as u64 && s.frecuencia_salida.load(Relaxed) == destino as u64 {
        return (None, metricas);
    }
    let Ok(Some(mut convertidor)) = crate::remuestreo::crear(remuestreador, frecuencia, destino) else { return (None, metricas) };
    let ganancia = crate::replaygain::decidir(&abierto.replaygain, abierto.peticion_ganancia.as_ref());
    let rg = ganancia.factor();
    let (pedido_db, _) = crate::replaygain::etapa_de(abierto.peticion_ganancia.as_ref());
    let margen = crate::remuestreo::factor_db(crate::remuestreo::margen_efectivo(pedido_db, if ganancia.activa() { ganancia.ganancia_db } else { 0.0 }));
    let canales = abierto.info.canales.unwrap_or(2) as usize;
    let downmix = matches!(PoliticaCanales::para(canales), PoliticaCanales::DownmixItu)
        .then(|| crate::contratos::Downmix::para(&posiciones_de(abierto, canales)));
    let t = Instant::now();
    let (mut estereo, mut salida, mut frames_entrada) = (Vec::new(), Vec::new(), 0u64);
    let Some(pre) = abierto.preludio.as_ref() else { return (None, metricas) };
    for (m, c) in &pre.bloques {
        if !seguir() {
            return (None, metricas);
        }
        a_estereo_con_ganancia(m, *c, downmix.as_ref(), rg, margen, &mut estereo);
        frames_entrada += (estereo.len() / 2) as u64;
        if convertidor.procesar(&estereo, &mut salida).is_err() {
            return (None, metricas);
        }
    }
    let ns = t.elapsed().as_nanos() as u64;
    (Some(TramoPrevio { destino, remuestreador, rg: rg.to_bits(), margen: margen.to_bits(), convertidor, salida, frames_entrada, ns }), metricas)
}

fn configurar_pista(s: &Sesion, token: u64, abierto: Abierto, mezclador: Option<u32>) -> PistaConfigurada {
    let info = abierto.info.clone();
    let gapless = datos_gapless(&abierto);
    // ReplayGain: etiquetas del archivo, o el análisis que mandó la app
    let ganancia = crate::replaygain::decidir(&abierto.replaygain, abierto.peticion_ganancia.as_ref());
    s.evento_pista(token, Modulo::Pcm, Nivel::Info, "GANANCIA_APLICADA",
        if ganancia.activa() {
            format!("ReplayGain {:+.2} dB ({}){}", ganancia.ganancia_db, ganancia.describir_origen(),
                if ganancia.limitada_por_pico { ", limitada por el pico" } else { "" })
        } else {
            format!("ReplayGain: ninguna ({})", ganancia.describir_origen())
        },
        serde_json::to_value(&ganancia).ok());
    s.evento(Modulo::Lector, Nivel::Info, codigo::FORMATO_DETECTADO,
        format!("{} · {}", info.contenedor.clone().unwrap_or_else(|| "contenedor desconocido".into()), info.codec.clone().unwrap_or_else(|| "códec desconocido".into())),
        serde_json::to_value(&info).ok());
    s.evento(Modulo::Decodificador, Nivel::Info, codigo::DECODIFICADOR_CREADO,
        format!("Decodificador {} para {}", info.decodificador, info.codec.clone().unwrap_or_else(|| "?".into())), Some(gapless.clone()));
    let frecuencia = info.frecuencia.unwrap_or(0); // abrir_fuente ya garantizó que existe
    let canales_origen = info.canales.unwrap_or(2) as usize;
    let pcm = DescriptorFlujo {
        frecuencia: Some(frecuencia),
        canales: Some(2),
        distribucion: DistribucionCanales::Estereo,
        codificacion: Some(Codificacion::Pcm(FormatoMuestra::F64)),
        entrelazado: Some(Entrelazado::Entrelazado),
        bits_originales: info.bits,
        precision_procesamiento: Some(FormatoMuestra::F64),
        duracion_frames: info.duracion_frames,
    };
    let mut conversiones = vec![info.conversion_pcm.clone().unwrap_or_else(|| "Decodificado a Float64".into())];
    let mut downmix = None;
    match PoliticaCanales::para(canales_origen) {
        PoliticaCanales::MonoDuplicado => conversiones.push("Mono → estéreo (canal duplicado)".into()),
        PoliticaCanales::DownmixItu => {
            let pos = posiciones_de(&abierto, canales_origen);
            let d = crate::contratos::Downmix::para(&pos);
            conversiones.push(d.descripcion.clone());
            s.evento(Modulo::Pcm, Nivel::Info, codigo::DOWNMIX_MULTICANAL, d.descripcion.clone(),
                Some(json!({"canales_origen": canales_origen, "normalizacion_db": d.normalizacion_db,
                    "posiciones": pos.iter().map(|&p| crate::contratos::nombre_posicion(p)).collect::<Vec<_>>()})));
            downmix = Some(d);
        }
        PoliticaCanales::EstereoDirecto => {}
    }
    // El formato de salida lo decide el plan: 16 bits (mezclador de 16), float, entero de 32 o el
    // de la pista (Avanzado); con los respaldos que Android ya pidió en esta sesión
    let previsto = s.plan().map_or(frecuencia, |p| destino_de(s, &p, frecuencia, mezclador));
    let formato_salida = formato_para_pista(s, info.formato_muestra.as_deref(), frecuencia, previsto);
    s.evento(Modulo::Pcm, Nivel::Info, codigo::FORMATO_PCM_ELEGIDO,
        format!("PCM interno: FLOTANTE_64 estéreo entrelazado; salida {}", crate::salida::codigos::texto_formato(formato_salida)),
        serde_json::to_value(&pcm).ok());
    if ganancia.activa() {
        conversiones.push(format!("ReplayGain {:+.2} dB en f64 ({})", ganancia.ganancia_db, ganancia.describir_origen()).replace('-', "−"));
    }
    let (destino, convertidor, mut remuestreo) = preparar_remuestreo(s, frecuencia, mezclador);
    remuestreo.ganancia = Some(ganancia.clone());
    remuestreo.downmix = downmix.is_some();
    let (margen_pedido_db, limitador) = crate::replaygain::etapa_de(abierto.peticion_ganancia.as_ref());
    etapa_de_remuestreo(&mut remuestreo, convertidor.is_some(), margen_pedido_db, limitador, &ganancia);
    // La desviación del remuestreo cuenta desde esta pista y con su razón (bloque 7, punto 7)
    s.metricas.nueva_pista_conversion(convertidor.as_ref().map(|_| destino as f64 / frecuencia as f64));
    if let Some(c) = &convertidor {
        conversiones.extend(textos_etapa(&remuestreo, frecuencia, destino, c.motor()));
    } else if remuestreo.limitador == Some(true) {
        conversiones.push(format!("Limitador suave con anticipación (techo {:.1} dBFS de pico de muestra, sin rodilla): ReplayGain sube la señal y no se conoce su pico",
            crate::limitador::TECHO_DBFS).replace('-', "−"));
    }
    remuestreo.formato_pedido = Some(crate::salida::codigos::texto_formato(formato_pedido(s, info.formato_muestra.as_deref(), frecuencia, previsto)));
    let mut p = PistaConfigurada { token, abierto, info, pcm, conversiones, frecuencia, destino, convertidor, remuestreo, gapless, ganancia, downmix, tramo_previo: None, nivelador: None, vaciado_pendiente: false, dither: false, salida_corta: false, salida_flotante: false, formato: 0, eq_diferido: 0, posicion_salida: 0 };
    fijar_formato(s, &mut p, formato_salida);
    p
}

/// Formato de salida de una pista: cuantización (float, 32 o 16 bits), dither, si las muestras
/// llegan exactas y el último paso de su lista de conversiones. Al configurarla, con el del plan;
/// si la salida abrió en otro (0.15.0 #4.1, respaldo), se vuelve a fijar antes de escribir nada.
fn fijar_formato(_s: &Sesion, p: &mut PistaConfigurada, formato: i32) {
    if p.formato == formato {
        return;
    }
    use crate::salida::codigos::{FORMATO_FLOTANTE, FORMATO_I16, FORMATO_I24};
    let salida_corta = formato == FORMATO_I16 || formato == FORMATO_I24;
    // A 16 y a 24 bits hace falta dither, salvo que el audio ya quepa exacto y nada lo cambie (entonces solo agregaría ruido)
    // El ecualizador NO cuenta aquí (0.16.0 #4D): el Nivelador agrega el dither en cuanto el EQ
    // altera el audio (el global o el de la pista) y lo quita si se apaga
    let cabe = exacta_en_formato(p.info.formato_muestra.as_deref(), p.info.bits, formato);
    let dither = salida_corta && !(cabe && p.convertidor.is_none() && p.downmix.is_none() && !p.ganancia.activa());
    // El último paso de la lista es el de la salida: se reemplaza si ya estaba
    if p.formato != 0 {
        p.conversiones.pop();
    }
    p.conversiones.push(match (formato, dither) {
        (FORMATO_FLOTANTE, _) => CONVERSION_FLOTANTE,
        (FORMATO_I24, false) => CONVERSION_24_EXACTO,
        (FORMATO_I24, true) => CONVERSION_24_DITHER,
        (FORMATO_I16, false) => CONVERSION_16_EXACTO,
        (FORMATO_I16, true) => CONVERSION_16_DITHER,
        _ => "Float64 → Entero 32 (sin dither: error de redondeo ~−186 dBFS)",
    }.into());
    p.remuestreo.salida_exacta = Some(cabe);
    p.remuestreo.formato_salida = Some(crate::salida::codigos::texto_formato(formato));
    p.salida_corta = salida_corta;
    p.salida_flotante = formato == FORMATO_FLOTANTE;
    p.dither = dither;
    p.formato = formato;
}

/// Margen y limitador (corrección 3): con remuestreo. Si ReplayGain ya baja la señal, el margen
/// es lo que falte del pedido (no se suman). Sin remuestreo, el limitador también entra si
/// ReplayGain sube la señal sin pico conocido: puede pasar de 0 dBFS sin que nada lo frene.
fn etapa_de_remuestreo(r: &mut InfoRemuestreo, remuestrea: bool, pedido_db: f64, limitador: bool, g: &crate::replaygain::InfoGanancia) {
    r.margen_pedido_db = Some(pedido_db);
    if remuestrea {
        let rg = if g.activa() { g.ganancia_db } else { 0.0 };
        r.margen_db = Some(crate::remuestreo::margen_efectivo(pedido_db, rg));
        r.limitador = Some(limitador);
    } else {
        r.margen_db = None;
        r.limitador = sube_sin_pico(g).then_some(limitador);
    }
}

/// ReplayGain sube la señal y no se sabe su pico: el limitador tiene que cuidar los 0 dBFS
fn sube_sin_pico(g: &crate::replaygain::InfoGanancia) -> bool {
    g.activa() && g.ganancia_db > 0.0 && g.pico.is_none()
}

/// Las líneas de conversión del remuestreo: margen, SoXR y limitador
fn textos_etapa(r: &InfoRemuestreo, de: u32, a: u32, motor: String) -> Vec<String> {
    let mut v = Vec::new();
    let efectivo = r.margen_db.unwrap_or(0.0);
    let pedido = r.margen_pedido_db.unwrap_or(efectivo);
    v.push(if (efectivo - pedido).abs() > 1e-9 {
        format!("{} (pedido {pedido:.1} dB; ReplayGain ya baja el resto)", crate::remuestreo::texto_margen(efectivo)).replace('-', "−")
    } else {
        crate::remuestreo::texto_margen(efectivo)
    });
    v.push(format!("{de} → {a} Hz ({motor})"));
    if r.limitador == Some(true) {
        v.push(format!("Limitador suave con anticipación (techo {:.1} dBFS de pico de muestra, sin rodilla)", crate::limitador::TECHO_DBFS).replace('-', "−"));
    }
    v
}

/// Abre la salida para `pista` en su frecuencia y su formato (con los respaldos de formato de
/// #4.1). 0.15.0 #6: si Android no abre una frecuencia que no es la del mezclador (fija o la de
/// la pista, en Avanzado), la pista se vuelve a configurar para la del mezclador y se abre ahí,
/// con el evento FRECUENCIA_SALIDA_DEGRADADA; las pistas siguientes a esa frecuencia ya van ahí.
fn abrir_para_pista(s: &Sesion, pista: PistaConfigurada, mezclador: Option<u32>, abrir: &mut AbrirSalida<'_>) -> Result<(PistaConfigurada, SalidaAbierta), ErrorMotor> {
    let mut pista = pista;
    if let Some(e) = no_cabe(s, &pista) { return Err(e); }
    let error = match abrir_salida_para(s, pista.destino, pista.formato, mezclador, abrir) {
        Ok(salida) => {
            fijar_formato(s, &mut pista, salida.formato);
            return Ok((pista, salida));
        }
        Err(e) => e,
    };
    let Some(plan) = s.plan() else { return Err(error) };
    let del_mezclador = plan.destino(mezclador);
    if pista.destino == del_mezclador {
        return Err(error);
    }
    let pedida = pista.destino;
    if let Ok(mut r) = s.frecuencias_rechazadas.lock() {
        r.push(pedida);
    }
    s.evento(Modulo::Salida, Nivel::Advertencia, codigo::FRECUENCIA_SALIDA_DEGRADADA,
        format!("Android no abrió la salida a {pedida} Hz ({}): se entrega a {del_mezclador} Hz, la del mezclador", error.mensaje),
        Some(json!({"pedida": pedida, "entregada": del_mezclador, "error": error.codigo, "mensaje": error.mensaje})));
    // Se vuelve a configurar la pista (remuestreo hacia la frecuencia del mezclador)
    let PistaConfigurada { token, abierto, tramo_previo, .. } = pista;
    let mut pista = configurar_pista(s, token, abierto, mezclador);
    pista.tramo_previo = tramo_previo;
    s.volver_actual(&pista);
    let salida = abrir_salida_para(s, pista.destino, pista.formato, mezclador, abrir)?;
    fijar_formato(s, &mut pista, salida.formato);
    Ok((pista, salida))
}

/// Abre la salida a `destino` Hz con un búfer nuevo de ~1 s. Con plan, el rendimiento lo
/// decide la ruta; si Android rechaza baja latencia se reintenta sin FAST (ruta segura).
fn abrir_salida_para(s: &Sesion, destino: u32, formato: i32, mezclador: Option<u32>, abrir: &mut AbrirSalida<'_>) -> Result<SalidaAbierta, ErrorMotor> {
    // Antes de reservar el búfer (1 s a `destino`): fuera de 8 000–768 000 Hz, error claro
    if !crate::salida::plan::frecuencia_soportada(destino) {
        return Err(crate::salida::plan::frecuencia_no_soportada(destino, "Salida"));
    }
    let capacidad_frames = destino as usize;
    s.metricas.capacidad_frames.store(capacidad_frames as u64, Relaxed);
    s.olvidar_corte();
    s.pasar_a(EstadoPipeline::IniciandoSalida);
    let plan = s.plan();
    s.evento(Modulo::Salida, Nivel::Info, codigo::DISPOSITIVO_SALIDA_ELEGIDO,
        match &plan {
            Some(p) if p.es_usb() => format!("USB directo al DAC a {destino} Hz, sin AAudio ni el mezclador de Android"),
            Some(p) => format!("{} a {destino} Hz con {}", p.en_evento(), s.backend().nombre()),
            None => format!("Salida predeterminada de Android con {}", s.backend().nombre()),
        },
        Some(json!({"frecuencia_mezclador_sondeo": mezclador, "plan": plan,
            "ultimo_sondeo": crate::salida::sondeo_en_cache().map(|x| x.a_json())})));
    // AudioTrack sale por el mezclador normal: no se le pide baja latencia
    let rendimiento = if s.backend() == Backend::AudioTrack { RENDIMIENTO_NINGUNO } else { plan.as_ref().map(|p| p.rendimiento()).unwrap_or(RENDIMIENTO_BAJA_LATENCIA) };
    // Si el flujo de la sesión anterior quedó estacionado y no sirve (otra frecuencia,
    // formato o dispositivo), se cierra ya: la espera de liberación cuenta desde aquí
    let dispositivo = plan.as_ref().and_then(|p| p.dispositivo_id);
    crate::salida::preparar_apertura(&crate::salida::ClaveFlujo::de(&Peticion {
        frecuencia: destino, canales: 2, rendimiento, formato, dispositivo, backend: s.backend(),
    }));
    let intentos: &[i32] = match rendimiento {
        RENDIMIENTO_BAJA_LATENCIA => &[RENDIMIENTO_BAJA_LATENCIA, RENDIMIENTO_NINGUNO],
        _ => &[RENDIMIENTO_NINGUNO],
    };
    // Por USB no hay respaldo: el DAC ya dijo qué acepta, y un tropiezo no debe dejar la sesión en menos bits
    let solo = [formato];
    let formatos: &[i32] = if plan.as_ref().is_some_and(|p| p.es_usb()) { &solo } else { cadena_formatos(formato) };
    // Una frecuencia fija o la de la pista que no abre no se espera: ya hay a dónde bajar (abrir_para_pista)
    let del_mezclador = plan.as_ref().is_none_or(|p| p.destino(mezclador) == destino);
    let esperas = if del_mezclador { ESPERAS_REAPERTURA } else { &[] };
    let mut ronda = 0;
    loop {
        let error = match intentar_abrir(s, destino, formato, formatos, intentos, dispositivo, mezclador, abrir) {
            Ok(salida) => return Ok(salida),
            Err(e) => e,
        };
        // Una frecuencia que no es la del mezclador baja primero a esa (abrir_para_pista), todavía con AudioTrack
        if s.backend() == Backend::AudioTrack && del_mezclador {
            s.usar_backend(Backend::AAudio);
            s.evento(Modulo::Salida, Nivel::Advertencia, codigo::AUDIOTRACK_NO_ABRIO,
                format!("AudioTrack no abrió ({}): se sale por AAudio", error.mensaje),
                Some(json!({"frecuencia": destino, "error": error.codigo, "mensaje": error.mensaje})));
            return abrir_salida_para(s, destino, formato, mezclador, abrir);
        }
        let Some(espera) = esperas.get(ronda).filter(|_| es_pasajero(&error)) else { return Err(error) };
        ronda += 1;
        s.evento(Modulo::Salida, Nivel::Advertencia, "SALIDA_REINTENTO",
            format!("Android no abre ninguna salida ({}): se vuelve a intentar en {} ms", error.mensaje, espera.as_millis()),
            Some(json!({"frecuencia": destino, "error": error.codigo, "intento": ronda, "espera_ms": espera.as_millis() as u64})));
        let limite = Instant::now() + *espera;
        while Instant::now() < limite && !s.parar.load(Relaxed) {
            std::thread::sleep(Duration::from_millis(10));
        }
        if s.parar.load(Relaxed) {
            return Err(error);
        }
    }
}

/// Esperas entre un intento y otro cuando Android no abre nada: mientras cambia de dispositivo o reinicia
/// su servicio de audio falla todo por un momento. Sin esperar, los 3 intentos de la app se gastaban
/// enseguida y la música quedaba en pausa. Suman menos que LIMITE_ATORADA
const ESPERAS_REAPERTURA: &[Duration] = &[Duration::from_millis(250), Duration::from_millis(500), Duration::from_millis(1_000)];

/// ¿Puede abrir en un momento? Lo que abrió con otra configuración va a volver a hacer lo mismo
fn es_pasajero(e: &ErrorMotor) -> bool {
    matches!(e.codigo, "FLUJO_NO_ABIERTO" | "FLUJO_NO_INICIADO" | "AAUDIO_NO_DISPONIBLE")
}

/// Una vuelta por todos los formatos y modos de rendimiento, hasta que uno abra
#[allow(clippy::too_many_arguments)]
fn intentar_abrir(s: &Sesion, destino: u32, formato: i32, formatos: &[i32], intentos: &[i32], dispositivo: Option<i32>, mezclador: Option<u32>,
    abrir: &mut AbrirSalida<'_>) -> Result<SalidaAbierta, ErrorMotor> {
    // Se usa 1 s; el doble de sitio es para volver a mezclar lo que aún no se oye (0.23.0)
    let muestras_bufer = destino as usize * 4;
    let mut ultimo_error = None;
    let mut rechazos: Vec<serde_json::Value> = Vec::new();
    for (i, &fmt) in formatos.iter().enumerate() {
        for (n, &rend) in intentos.iter().enumerate() {
            let (productor, mut consumidor) = bufer::crear(muestras_bufer, destino);
            consumidor.fijar_intacta(s.plan().is_some_and(|p| p.intacta()));
            let peticion = Peticion { frecuencia: destino, canales: 2, rendimiento: rend, formato: fmt, dispositivo, backend: s.backend() };
            match abrir(peticion, consumidor, s.compartido.clone()) {
                Ok((flujo, info_salida)) => {
                    if i > 0 {
                        // 0.15.0 #4.1: Android rechazó el formato del plan; suena en el de respaldo
                        for f in &formatos[..i] {
                            s.formatos_rechazados.fetch_or(1 << *f, Relaxed);
                        }
                        let (pedido, entregado) = (crate::salida::codigos::texto_formato(formato), crate::salida::codigos::texto_formato(fmt));
                        s.evento(Modulo::Salida, Nivel::Advertencia, codigo::FORMATO_SALIDA_DEGRADADO,
                            format!("Android no abrió la salida en {pedido}: se entrega en {entregado}"),
                            Some(json!({"pedido": pedido, "entregado": entregado, "frecuencia": destino, "rechazos": rechazos})));
                    }
                    s.compartido.fundido_frames.store(destino / 1000 * if s.backend() == Backend::Usb { FUNDIDO_BUSQUEDA_USB_MS } else { FUNDIDO_BUSQUEDA_MS }, Relaxed);
                    s.compartido.vibracion.abrir(destino, info_salida.latencia_estimada_ms);
                    s.compartido.visual.abrir(destino, info_salida.latencia_estimada_ms);
                    registrar_salida_abierta(s, destino, mezclador, info_salida);
                    let eq = crate::ecualizador::Ecualizador::nuevo(destino, 2, s.ecualizador.clone());
                    return Ok(SalidaAbierta { flujo, productor, frecuencia: destino, formato: fmt, eq, oidos: Oidos::nuevos(destino), historial: cruce::Historial::nuevo(s.final_escrito(), destino), tempo: None, sonaba: false });
                }
                Err(e) => {
                    if n + 1 < intentos.len() {
                        s.evento(Modulo::Salida, Nivel::Advertencia, "SALIDA_REINTENTO",
                            format!("Android rechazó la salida en {} ({}): se reintenta sin FAST", texto_rendimiento(rend), e.mensaje),
                            Some(json!({"frecuencia": destino, "error": e.codigo})));
                    } else {
                        rechazos.push(json!({"formato": crate::salida::codigos::texto_formato(fmt), "error": e.codigo, "mensaje": e.mensaje}));
                    }
                    ultimo_error = Some(e);
                }
            }
        }
    }
    Err(ultimo_error.unwrap_or_else(|| ErrorMotor::fatal("FLUJO_NO_ABIERTO", "No se pudo abrir la salida")))
}

fn registrar_salida_abierta(s: &Sesion, destino: u32, mezclador: Option<u32>, mut info_salida: InfoSalida) {
    info_salida.frecuencia_mezclador_sondeo = mezclador;
    let aceptada = info_salida.frecuencia_aceptada.map(|f| format!("{f} Hz")).unwrap_or_else(|| "desconocido".into());
    // 0.25.0: lo que usa el hardware, si Android lo dice: así un informe muestra cada cambio de dispositivo
    let h = &info_salida.hardware;
    let hardware = match (h.frecuencia, &h.formato, h.canales) {
        (Some(f), Some(formato), Some(c)) => format!("; hardware: {f} Hz, {formato}, {c} canales"),
        _ => String::new(),
    };
    s.evento(Modulo::Salida, Nivel::Info, codigo::FLUJO_SALIDA_ABIERTO,
        if info_salida.reutilizado {
            format!("Flujo reutilizado de la sesión anterior: {aceptada} (sin cerrar ni esperar a Android){hardware}")
        } else {
            format!("Flujo abierto: pedido {} Hz, aceptado {aceptada}{hardware}", destino)
        },
        serde_json::to_value(&info_salida).ok());
    let compartido_android = info_salida.modo_compartido.as_deref() != Some("EXCLUSIVO");
    // Manda lo que usa el hardware de este flujo: el sondeo es de antes y pudo pasar por otro mezclador
    if let Some(m) = h.frecuencia.or(mezclador) {
        if m != destino && compartido_android {
            s.evento(Modulo::Salida, Nivel::Advertencia, codigo::REMUESTREO_PROBABLE,
                format!("La salida va a {destino} Hz y el mezclador de Android trabaja a {m} Hz: Android probablemente remuestrea"),
                Some(json!({"salida_hz": destino, "mezclador_hz": m, "leido_del_flujo": h.frecuencia.is_some()})));
        }
    }
    s.con_datos(|d| d.salida = Some(info_salida));
    s.frecuencia_salida.store(destino as u64, Relaxed);
    s.cuadrar_fundido_pausa();
}

impl Sesion {
    /// Aplica `f` a los datos de origen de la pista `token`, esté sonando o todavía en la frontera
    fn con_origen_de(&self, token: u64, f: impl FnOnce(&mut InfoOrigen)) {
        if self.token_actual.load(Relaxed) == token {
            self.con_datos(|d| if let Some(o) = d.origen.as_mut() { f(o) });
        } else if let Ok(mut l) = self.fronteras.lock() {
            if let Some(fr) = l.iter_mut().find(|x| x.token == token) { f(&mut fr.origen) }
        }
    }

    /// Lo mismo para la lista de conversiones de la pista `token`
    fn con_conversiones_de(&self, token: u64, f: impl FnOnce(&mut Vec<String>)) {
        if self.token_actual.load(Relaxed) == token {
            self.con_datos(|d| f(&mut d.conversiones));
        } else if let Ok(mut l) = self.fronteras.lock() {
            if let Some(fr) = l.iter_mut().find(|x| x.token == token) { f(&mut fr.conversiones) }
        }
    }

    fn con_remuestreo_de(&self, token: u64, f: impl FnOnce(&mut InfoRemuestreo)) {
        if self.token_actual.load(Relaxed) == token {
            self.con_datos(|d| if let Some(r) = d.remuestreo.as_mut() { f(r) });
        } else if let Ok(mut l) = self.fronteras.lock() {
            if let Some(fr) = l.iter_mut().find(|x| x.token == token) { f(&mut fr.remuestreo) }
        }
    }

    /// La pista configurada pasa a ser la que se oye (inicio o tras reabrir la salida)
    fn volver_actual(&self, p: &PistaConfigurada) {
        if let Ok(mut l) = self.anclas.lock() { l.clear(); }
        self.token_actual.store(p.token, Relaxed);
        self.anclar(p.token, self.compartido.posicion_frames.load(Relaxed), 0.0, 1.0);
        self.frecuencia.store(p.frecuencia as u64, Relaxed);
        self.con_datos(|d| {
            d.origen = Some(p.info.clone());
            d.pcm = Some(p.pcm.clone());
            d.conversiones = p.conversiones.clone();
            d.remuestreo = Some(p.remuestreo.clone());
            d.gapless = Some(p.gapless.clone());
            self.empieza_a_oirse(d, p.token);
        });
    }

    /// Anota los subdesbordamientos que ya había al pasar a esta pista (si es la misma, p. ej. al
    /// reabrir la salida con el formato de respaldo, la cuenta sigue)
    fn empieza_a_oirse(&self, d: &mut Datos, token: u64) {
        if d.sub_al_empezar.is_none_or(|(t, ..)| t != token) {
            let m = &self.metricas;
            if let Some(e) = crate::usb::exclusivo::activo() { *self.comprobado_al_empezar.lock().unwrap_or_else(|x| x.into_inner()) = e.comprobado(); }
            d.sub_al_empezar = Some((token, m.subdesbordamientos_motor.load(Relaxed), m.subdesbordamientos_backend.load(Relaxed).max(0) as u64));
        }
    }

    /// Sección «dsd» de la pista que se oye (None si no es DSD), en cualquier momento de la sesión
    fn seccion_dsd(&self, metricas: &crate::diagnostico::metricas::FotoMetricas) -> Option<informe::SeccionDsd> {
        let token = self.token_actual.load(Relaxed);
        self.con_datos(|d| {
            let p = d.dsd_pistas.iter().rev().find(|p| p.token == token)?;
            let (motor0, backend0) = d.sub_al_empezar.filter(|(t, ..)| *t == token).map_or((0, 0), |(_, m, b)| (m, b));
            // El contador de AAudio es del flujo: si se reabrió empieza de cero y todo es de esta pista
            let backend = metricas.backend.subdesbordamientos.valor.map(|x| if x >= backend0 { x - backend0 } else { x });
            Some(informe::SeccionDsd::de(&p.abierto, &p.ritmo, metricas.salida.subdesbordamientos_motor.saturating_sub(motor0), backend))
        }).flatten()
    }

    /// Error de una pista: se anota con su causa y se avisa (no es error de la sesión)
    fn error_de_pista(&self, token: u64, codigo_motor: &'static str, mensaje: String, fase: &'static str, nivel: Nivel) {
        let ep = ErrorPista { token, categoria: categoria_error(codigo_motor), codigo: codigo_motor, mensaje: mensaje.clone(), fase };
        self.evento_pista(token, Modulo::Decodificador, nivel, codigo::PISTA_CON_ERROR,
            format!("La pista terminó con error ({}): {mensaje}", ep.categoria), serde_json::to_value(&ep).ok());
        self.anotar_error_pista(ep);
    }
}

/// Antes de convertir: a estéreo (downmix ITU o duplicado) y ReplayGain en f64. La usan la
/// sesión y el hilo que prepara la pista siguiente (bloque 7, punto 2): mismo resultado.
/// `margen`: el de antes de remuestrear (1.0 sin remuestreo). ReplayGain y margen van en una
/// sola pasada, en el mismo orden de siempre ((x·rg)·margen: el resultado no cambia)
fn a_estereo_con_ganancia(muestras: &[f64], canales: usize, downmix: Option<&crate::contratos::Downmix>, rg: f64, margen: f64, estereo: &mut Vec<f64>) {
    match downmix {
        Some(d) if canales == d.canales() => d.aplicar(muestras, estereo),
        _ => { a_estereo(muestras, canales, estereo); }
    }
    match (rg != 1.0, margen != 1.0) {
        (true, true) => for v in estereo.iter_mut() { *v = *v * rg * margen; },
        (true, false) => for v in estereo.iter_mut() { *v *= rg; },
        (false, true) => for v in estereo.iter_mut() { *v *= margen; },
        (false, false) => {}
    }
}

/// Audio listo para el búfer, en f64. `dither`: lo lleva si la salida es de 16 o 24 bits (el callback convierte)
struct Trozo<'a> {
    datos: &'a [f64],
    dither: bool,
    /// BitPerfect: estas mismas muestras como salieron del archivo, para comprobar lo que reciba el USB. None = no se comprueba
    originales: Option<&'a [i32]>,
}

/// Después de convertir: limitador suave (con remuestreo), nivel (pico, RMS, saturadas) y si hace falta dither
struct Nivelador {
    limitador: Option<crate::limitador::Limitador>,
    destino: u32,
    token: u64,
    limitado: Vec<f64>,
    saturadas: u64,
    /// Pico de la pista en f64 antes de convertir a 32 bits (solo lectura: no cambia nada)
    pico_pista: f64,
    /// Muestras limitadas antes de la última búsqueda (el limitador se rehace al buscar)
    limitadas_previas: u64,
    limitadas_reportadas: u64,
    pico_previo: f64,
    /// Suma de cuadrados, muestras y muestras a la última publicación (RMS de la pista)
    energia: (f64, u64, u64),
    /// Lo que se escribe lleva dither (salida de 16 o 24 bits, si el audio se procesa)
    dither: bool,
    /// Salida de 16 o 24 bits: si el ecualizador altera el audio se agrega el dither
    salida_corta: bool,
    /// 0.16.0 #4D: el dither está solo por el ecualizador (la pista sin él sería 16 bits exacto):
    /// sale cuando el EQ se apaga, como su limitador
    dither_por_eq: bool,
    /// 0.15.0 #4: salida float de 32 bits (el búfer lleva los bits del f32)
    flotante: bool,
    /// El limitador está solo por el ecualizador (no por el remuestreo): sale si el EQ se apaga
    limitador_por_eq: bool,
    /// La lista de conversiones de la pista ya dice que pasó por el ecualizador
    eq_en_conversiones: bool,
    /// Lo que entra es la mezcla de dos pistas (0.23.0): van el limitador y el dither
    mezclando: bool,
    /// El crossfeed o los efectos cambian lo que entra (igual: limitador y dither), y lo que ya dice la lista de la pista
    cruzado: Option<Oido>,
    oido_dicho: Option<Oido>,
    /// La pista pide el limitador o el dither por sí misma: no salen al acabar el EQ o la mezcla
    limitador_fijo: bool,
    dither_fijo: bool,
    /// Frames de la salida del limitador que ya sonaron (al volver a mezclar)
    saltar_salida: usize,
}

impl Nivelador {
    /// `con_eq`: el ecualizador altera el audio al empezar. Entonces también va el limitador
    /// (sus picos pueden pasar de 0 dBFS aunque el preamp automático los cuide). Si el EQ se
    /// enciende o se apaga a mitad de la pista, `procesar` lo agrega o lo quita en ese momento.
    fn nuevo(p: &PistaConfigurada, con_eq: bool) -> Self {
        // Por el remuestreo o porque ReplayGain sube la señal sin pico conocido (sin remuestreo)
        let por_remuestreo = p.remuestreo.limitador == Some(true) && (p.convertidor.is_some() || sube_sin_pico(&p.ganancia));
        let con_limitador = por_remuestreo || con_eq;
        Self {
            limitador: con_limitador.then(|| crate::limitador::Limitador::nuevo(p.destino)),
            destino: p.destino,
            token: p.token,
            limitado: Vec::with_capacity(if con_limitador { 16384 } else { 0 }),
            saturadas: 0,
            pico_pista: 0.0,
            limitadas_previas: 0,
            limitadas_reportadas: 0,
            pico_previo: 0.0,
            energia: (0.0, 0, 0),
            dither: p.dither || (con_eq && p.salida_corta),
            salida_corta: p.salida_corta,
            dither_por_eq: !p.dither && con_eq && p.salida_corta,
            flotante: p.salida_flotante,
            limitador_por_eq: con_eq && !por_remuestreo,
            eq_en_conversiones: false,
            mezclando: false,
            cruzado: None,
            oido_dicho: None,
            limitador_fijo: por_remuestreo,
            dither_fijo: p.dither,
            saltar_salida: 0,
        }
    }

    /// Las etapas que pide `p` por sí misma
    fn fijar_etapas(&mut self, p: &PistaConfigurada) {
        self.limitador_fijo = p.remuestreo.limitador == Some(true) && (p.convertidor.is_some() || sube_sin_pico(&p.ganancia));
        self.dither_fijo = p.dither;
    }

    /// Sigue en la pista siguiente (gapless con el mismo remuestreador): el limitador conserva
    /// su estado; las cuentas de nivel vuelven a empezar para la pista nueva
    fn continuar_en(&mut self, p: &PistaConfigurada) {
        if let Some(l) = self.limitador.as_ref() {
            self.limitadas_previas = 0u64.wrapping_sub(l.muestras_limitadas);
        }
        self.token = p.token;
        self.saturadas = 0;
        self.pico_pista = 0.0;
        self.limitadas_reportadas = 0;
        self.pico_previo = 0.0;
        self.energia = (0.0, 0, 0);
        self.oido_dicho = None;
    }

    /// Búsqueda: el limitador trae la anticipación de la posición anterior
    fn rehacer_limitador(&mut self) {
        if let Some(l) = self.limitador.as_mut() {
            self.limitadas_previas = self.limitadas_previas.wrapping_add(l.muestras_limitadas);
            *l = crate::limitador::Limitador::nuevo(self.destino);
        }
    }

    /// `datos`: f64 estéreo ya convertido (o sin convertir si no hay remuestreo).
    /// `ultimo`: fin de la pista (el limitador entrega su anticipación).
    /// `ecualizado`: el ecualizador alteró este trozo (a 16 bits hace falta dither desde ahí)
    fn procesar<'a>(&'a mut self, s: &Sesion, datos: &'a [f64], ultimo: bool, ecualizado: bool) -> Trozo<'a> {
        // Una mezcla de dos pistas se trata igual: necesita dither y limitador mientras dure
        let alterado = ecualizado || self.mezclando || self.cruzado.is_some();
        if alterado && self.salida_corta && !self.dither {
            self.dither = true;
            self.dither_por_eq = !self.dither_fijo;
        }
        // La primera vez que el EQ toca esta pista, su lista de conversiones lo dice (y deja de
        // decir «16 bits exacto»: desde aquí va con dither)
        if ecualizado && !self.eq_en_conversiones {
            self.eq_en_conversiones = true;
            let limitador_eq = self.limitador.is_none() || self.limitador_por_eq;
            s.con_conversiones_de(self.token, |c| marcar_ecualizada(c, limitador_eq));
        }
        if self.cruzado != self.oido_dicho {
            self.oido_dicho = self.cruzado;
            let nombre = self.cruzado.and_then(|o| o.crossfeed.nombre());
            let efectos = self.cruzado.and_then(|o| o.efectos.describir());
            if let Some(n) = nombre { s.con_conversiones_de(self.token, |c| marcar_crossfeed(c, n)); }
            if let Some(e) = &efectos { s.con_conversiones_de(self.token, |c| marcar_efectos(c, e)); }
            s.con_remuestreo_de(self.token, |r| { r.crossfeed = nombre; r.efectos = efectos.clone(); });
        }
        // El EQ se encendió a mitad de la pista: el limitador entra ya. En reposo deja pasar las
        // mismas muestras, solo 1.5 ms después: este trozo escribe 1.5 ms menos, pero no se pierde
        // ni se repite ninguna (el búfer va adelantado), así que no hace falta fundido
        if alterado && self.limitador.is_none() {
            self.limitador = Some(crate::limitador::Limitador::nuevo(self.destino));
            self.limitado.reserve(16384);
            self.limitador_por_eq = !self.limitador_fijo;
            s.con_remuestreo_de(self.token, |r| r.limitador = Some(true));
        }
        // El EQ se apagó y el limitador era solo suyo: entrega su anticipación y sale de la cadena
        // (si no, seguiría tocando los picos de una pista que vuelve a ser bit-perfect)
        let mut soltado = false;
        if self.limitador_por_eq && !alterado && !ultimo {
            if let Some(mut l) = self.limitador.take() {
                self.limitadas_previas = self.limitadas_previas.wrapping_add(l.muestras_limitadas);
                l.vaciar(&mut self.limitado);
                self.limitado.extend_from_slice(datos);
                soltado = true;
            }
            self.limitador_por_eq = false;
        }
        let token = self.token;
        let datos: &[f64] = if soltado { &self.limitado } else { match self.limitador.as_mut() {
            Some(l) => {
                let antes = pico_abs(datos);
                l.procesar(datos, &mut self.limitado);
                if self.saltar_salida > 0 {
                    let n = self.saltar_salida.min(self.limitado.len() / 2);
                    self.limitado.drain(..n * 2);
                    self.saltar_salida -= n;
                }
                if ultimo {
                    let mut cola = Vec::new();
                    l.vaciar(&mut cola);
                    self.limitado.extend_from_slice(&cola);
                }
                if antes > self.pico_previo {
                    self.pico_previo = antes;
                    s.con_remuestreo_de(token, |r| r.pico_previo_dbfs = crate::diagnostico::metricas::a_dbfs(antes));
                }
                // (al continuar en otra pista, previas lleva restado lo de la anterior)
                let total = self.limitadas_previas.wrapping_add(l.muestras_limitadas);
                if total != self.limitadas_reportadas {
                    s.metricas.muestras_limitadas.fetch_add(total - self.limitadas_reportadas, Relaxed);
                    self.limitadas_reportadas = total;
                    s.con_remuestreo_de(token, |r| r.muestras_limitadas = total);
                }
                &self.limitado
            }
            None => datos,
        } };
        s.metricas.conversion_salida.fetch_add((datos.len() / 2) as u64, Relaxed);
        let (sat, pico, cuadrados) = crate::contratos::medir_nivel(datos);
        let dither = self.dither;
        // 0.16.0 #4D: el EQ se apagó y el dither era solo suyo: sale DESPUÉS de este trozo (que
        // aún lleva lo último que pasó por el EQ dentro de la anticipación del limitador). Desde el
        // siguiente, la pista de 16 bits vuelve a salir exacta, sin ruido agregado.
        if self.dither_por_eq && !alterado && !self.limitador_por_eq && self.limitador.is_none() {
            self.dither = false;
            self.dither_por_eq = false;
        }
        s.metricas.registrar_nivel(sat, pico);
        s.metricas.registrar_energia(cuadrados, datos.len() as u64);
        self.energia.0 += cuadrados;
        self.energia.1 += datos.len() as u64;
        // El RMS de la pista se publica cada ~medio segundo (un candado por vez) y al final
        if ultimo || self.energia.1 - self.energia.2 >= self.destino as u64 {
            self.energia.2 = self.energia.1;
            let r = crate::diagnostico::metricas::rms_dbfs(self.energia.0, self.energia.1);
            s.con_remuestreo_de(token, |x| x.rms_dbfs = r);
        }
        if sat > 0 || pico > self.pico_pista {
            // Solo cuando cambia (el pico deja de subir pronto): un candado por cambio, no por bloque
            self.saturadas += sat;
            self.pico_pista = self.pico_pista.max(pico);
            let (total, p) = (self.saturadas, self.pico_pista);
            s.con_remuestreo_de(token, |r| {
                r.muestras_saturadas = total;
                r.pico = Some(p);
                r.pico_dbfs = crate::diagnostico::metricas::a_dbfs(p);
            });
        }
        Trozo { datos, dither, originales: None }
    }

    fn cerrar(&self, s: &Sesion) {
        if self.energia.1 > 0 {
            let r = crate::diagnostico::metricas::rms_dbfs(self.energia.0, self.energia.1);
            s.con_remuestreo_de(self.token, |x| x.rms_dbfs = r);
        }
        if self.saturadas > 0 {
            // Pasaban de escala completa (p. ej. un MP3 con picos sobre 0 dBFS): en entero se
            // recortan; en float se entregan así y Android decide
            let n = self.saturadas;
            s.evento_pista(self.token, Modulo::Pcm, Nivel::Advertencia, "MUESTRAS_SATURADAS",
                if self.flotante { format!("{n} muestras pasaban de escala completa; en float se entregan sin recortar (Android las recorta si hace falta)") }
                else { format!("{n} muestras pasaban de escala completa y se recortaron al convertir a entero") },
                Some(json!({"muestras": n, "flotante": self.flotante})));
        }
    }
}

/// Esperando la pista siguiente, con menos de esto en el búfer la cola del remuestreador ya no
/// espera: un cuarto de segundo, o la mitad de lo que se deja con el búfer bajo (si fuera el
/// cuarto de segundo, con 200 ms en el búfer se vaciaría siempre de inmediato y la siguiente
/// ya no podría seguir con el mismo remuestreador)
fn umbral_vaciado_frames(capacidad_frames: usize, objetivo_frames: usize) -> usize {
    (capacidad_frames / 4).min(objetivo_frames / 2)
}

pub(crate) const CONVERSION_16_EXACTO: &str = "Float64 → Entero 16 exacto, sin dither (el audio ya es de 16 bits y no se procesa)";
pub(crate) const CONVERSION_16_DITHER: &str = "Float64 → Entero 16 con dither TPDF y noise shaping (el ruido se lleva a donde menos se oye)";

/// La pista pasó por el ecualizador: su lista de conversiones lo agrega antes del paso a entero
/// y, si decía «16 bits exacto», pasa a decir dither (el nivelador ya lo aplica)
/// Algo cambió las muestras: el último paso lleva dither (el nivelador ya lo pide)
fn ya_no_es_exacta(conversiones: &mut [String]) {
    for c in conversiones.iter_mut() {
        if c == CONVERSION_16_EXACTO { *c = CONVERSION_16_DITHER.into(); } else if c == CONVERSION_24_EXACTO { *c = CONVERSION_24_DITHER.into(); }
    }
}

fn marcar_crossfeed(conversiones: &mut Vec<String>, nivel: &str) {
    conversiones.retain(|c| !c.starts_with("Crossfeed "));
    let final_ = conversiones.iter().position(|c| c.starts_with("Float64 → ")).unwrap_or(conversiones.len());
    conversiones.insert(final_, format!("Crossfeed {nivel} en f64 (lo que es igual en los dos canales no cambia)"));
    ya_no_es_exacta(conversiones);
}

fn marcar_efectos(conversiones: &mut Vec<String>, efectos: &str) {
    conversiones.retain(|c| !c.starts_with("Efectos en f64"));
    let final_ = conversiones.iter().position(|c| c.starts_with("Float64 → ")).unwrap_or(conversiones.len());
    conversiones.insert(final_, format!("Efectos en f64: {efectos}"));
    ya_no_es_exacta(conversiones);
}

fn marcar_ecualizada(conversiones: &mut Vec<String>, con_limitador: bool) {
    if conversiones.iter().any(|c| c.starts_with("Ecualizador v1")) {
        return;
    }
    let paso_a_entero = conversiones.iter().position(|c| c.starts_with("Float64 → Entero")).unwrap_or(conversiones.len());
    let mut nuevas = vec!["Ecualizador v1 en f64 (biquads; preamp automático o manual)".to_string()];
    if con_limitador && !conversiones.iter().any(|c| c.starts_with("Limitador")) {
        nuevas.push("Limitador suave con anticipación por el ecualizador (techo −0.3 dBFS de pico de muestra)".into());
    }
    for (k, n) in nuevas.into_iter().enumerate() {
        conversiones.insert(paso_a_entero + k, n);
    }
    ya_no_es_exacta(conversiones);
}

/// Búfer bajo según el formato: APE y DSD tienen bloques que tardan en decodificarse
fn bufer_bajo_ms_de(codec: Option<&str>) -> u64 {
    match codec {
        Some(c) if c.starts_with("Monkey") || c.starts_with("DSD") => BUFER_BAJO_PESADOS_MS,
        _ => BUFER_BAJO_MS,
    }
}

/// Ecualizador v1 antes del nivelador: devuelve lo que sigue y si se alteró. Cuando aplica un
/// perfil nuevo, su resumen queda en la foto.
/// El crossfeed y los efectos, en el lugar. Lo que devuelve va a `Nivelador::cruzado`
fn cruzar_oidos(s: &Sesion, c: &mut Oidos, datos: &mut [f64]) -> Option<Oido> {
    let pedido = s.oido();
    let altera = c.procesar(pedido, datos);
    if altera { s.eq_altero_pista.store(true, Relaxed); }
    altera.then_some(pedido)
}

fn ecualizar(s: &Sesion, eq: &mut crate::ecualizador::Ecualizador, datos: &mut [f64]) -> bool {
    // 0.16.0 #4C: la app cambió el EQ de una pista: si es la que se decodifica, se aplica aquí
    let g = s.eq_pistas_gen.load(Relaxed);
    if g != s.eq_pistas_vista.load(Relaxed) {
        s.eq_pistas_vista.store(g, Relaxed);
        let token = s.token_decodificando.load(Relaxed);
        let pedido = s.eq_de_pista(token);
        let c = crate::ecualizador::CambioPista::de(&pedido, None, 0);
        // #4D: que la consola diga cuándo se aplicó de verdad (y cómo)
        match eq.actualizar_pista(c.objetivo, c.hash) {
            crate::ecualizador::Actualizacion::Igual => {}
            a => s.evento_pista(token, Modulo::Pcm, Nivel::Info, codigo::EQ_PISTA_EN_VIVO,
                match a {
                    crate::ecualizador::Actualizacion::Programada => format!("Ecualizador en vivo: {}; empieza en la primera muestra de la pista (su frontera aún no llega)", pedido.descripcion()),
                    _ => format!("Ecualizador en vivo: {}; aplicado ya, con rampa o fundido de 30 ms", pedido.descripcion()),
                },
                Some(json!({"token": token, "eq": pedido.a_json(), "programado": a == crate::ecualizador::Actualizacion::Programada}))),
        }
    }
    // Un perfil nuevo o un cambio del preamp adaptativo (el del trozo anterior) va a la foto
    eq.revisar();
    if let Some(mut r) = eq.tomar_cambio() {
        // De qué pista es el preamp adaptativo (la app lo recuerda por canción)
        r["pista_token"] = json!(s.eq_pista.load(Relaxed));
        s.con_datos(|d| d.ecualizador = Some(r));
    }
    // En el lugar: sin copiar el trozo (0.16.0 #4D)
    let ecualizado = eq.procesar_en(datos);
    if ecualizado {
        s.eq_altero_pista.store(true, Relaxed);
    }
    ecualizado
}

/// El ecualizador de la pista que empieza a decodificarse (en la cadena, el de siempre; en un
/// crossfade, uno propio)
fn empezar_eq_de_pista(s: &Sesion, p: &mut PistaConfigurada, ecualizador: &mut crate::ecualizador::Ecualizador) {
    // Otra pista (no una búsqueda, que vuelve a decodificar la misma): lo que la alteró vuelve a
    // contar desde cero y el preamp adaptativo del ecualizador vuelve a 0 dB para medirla
    if s.eq_pista.load(Relaxed) != p.token {
        // Lo último que midió el EQ en la pista anterior va a la foto con su token antes de empezar
        if let Some(mut r) = ecualizador.tomar_cambio() {
            r["pista_token"] = json!(s.eq_pista.load(Relaxed));
            s.con_datos(|d| d.ecualizador = Some(r));
        }
        s.eq_pista.store(p.token, Relaxed);
        s.eq_altero_pista.store(false, Relaxed);
        let memoria = p.abierto.peticion_ganancia.as_ref()
            .and_then(|g| Some((g.eq_adaptativo_db?, g.eq_perfil.clone()?)));
        // 0.16.0 #4C: el EQ de esta pista (el que pidió la app, o el global). Si es el mismo que
        // suena no se toca nada; si cambia, empieza en su primera muestra: después de lo que el
        // remuestreador aún debe de la anterior (`eq_diferido`), con la rampa o el fundido de siempre
        let eq = s.eq_de_pista(p.token);
        let frames = std::mem::take(&mut p.eq_diferido);
        s.eq_pistas_vista.store(s.eq_pistas_gen.load(Relaxed), Relaxed);
        let cambia = ecualizador.empezar_pista(crate::ecualizador::CambioPista::de(&eq, memoria, frames));
        if cambia || eq != crate::ecualizador::EqPista::Global {
            s.evento_pista(p.token, Modulo::Pcm, Nivel::Info, codigo::EQ_PISTA_FRONTERA,
                if cambia { format!("Ecualizador de la pista: {}; cambia {}", eq.descripcion(), if frames > 0 { format!("dentro de {frames} frames (lo que el remuestreador aún debe de la anterior)") } else { "desde su primera muestra".into() }) }
                else { format!("Ecualizador de la pista: {}; el mismo que sonaba, sin cambios", eq.descripcion()) },
                Some(json!({"token": p.token, "eq": eq.a_json(), "cambia": cambia, "frames_diferido": frames})));
        }
    } else if ecualizador.fresco() {
        // La salida se reabrió a mitad de esta pista (p. ej. reaplicar): su ecualizador es nuevo y
        // empezó con el global; si la pista tiene el suyo, va de una (aún no sonó nada por él)
        let eq = s.eq_de_pista(p.token);
        if eq != crate::ecualizador::EqPista::Global {
            s.eq_pistas_vista.store(s.eq_pistas_gen.load(Relaxed), Relaxed);
            ecualizador.empezar_pista(crate::ecualizador::CambioPista::de(&eq, None, 0));
        }
    }
}

/// Primer tramo ya decodificado Y remuestreado al prepararla (bloque 7, punto 2). true si se sabe
/// ya el retardo de su remuestreador
fn usar_tramo_previo(s: &Sesion, p: &mut PistaConfigurada) -> bool {
    let token = p.token;
    let mut retardo_medido = false;
    if let Some(previo) = p.tramo_previo.take() {
        if previo.sirve_para(p, p.ganancia.factor(), crate::remuestreo::factor_db(p.margen_efectivo_db())) {
            p.convertidor = Some(previo.convertidor);
            s.metricas.conversion_entrada.fetch_add(previo.frames_entrada, Relaxed);
            s.metricas.ns_conversion.fetch_add(previo.ns, Relaxed);
            if !previo.salida.is_empty() {
                retardo_medido = true;
                let r = p.convertidor.as_ref().and_then(|c| c.retardo_frames());
                s.con_remuestreo_de(token, |x| x.retardo_frames = r);
            }
            s.evento_pista(token, Modulo::Pcm, Nivel::Depuracion, "TRAMO_PREVIO_USADO",
                format!("Primer tramo ya remuestreado al prepararla: {} frames", previo.salida.len() / 2),
                Some(json!({"frames_salida": previo.salida.len() / 2, "frames_entrada": previo.frames_entrada})));
            // Lo entrega el decodificador (ya con su hilo trabajando en lo que sigue)
            let pre = p.abierto.preludio.get_or_insert_with(Default::default);
            pre.bloques.clear();
            pre.convertido = previo.salida;
        } else {
            s.evento_pista(token, Modulo::Pcm, Nivel::Depuracion, "TRAMO_PREVIO_DESCARTADO",
                "La ruta cambió desde que se preparó: el primer tramo se vuelve a remuestrear", None);
        }
    }
    retardo_medido
}

/// Decodifica UNA pista hacia el búfer (con su remuestreador) y vacía su filtro al final. Si a media
/// pista empieza un crossfade (`pedido`), para ahí y lo decodificado que faltaba queda en su preludio
fn decodificar_pista(s: &Arc<Sesion>, p: &mut PistaConfigurada, salida: &mut SalidaAbierta, vigia: &mut Vigia, umbral: usize, pedido: &mut Option<cruce::Pedido>) -> FinDecodificacion {
    s.bufer_bajo_ms.store(bufer_bajo_ms_de(p.info.codec.as_deref()), Relaxed);
    empezar_eq_de_pista(s, p, &mut salida.eq);
    let mut estereo: Vec<f64> = Vec::with_capacity(8192);
    let mut convertido: Vec<f64> = Vec::with_capacity(16384);
    let mut error_conversion: Option<String> = None;
    // ReplayGain en f64 (antes del margen y del remuestreo); 1.0 = ninguna
    let rg = p.ganancia.factor();
    // Con remuestreo: margen en f64 antes de SoXR para que los picos entre muestras no se recorten
    let margen = crate::remuestreo::factor_db(p.margen_efectivo_db());
    // ...y el limitador suave después, en lugar de recortar en seco al pasar a 32 bits
    let mut nivelador = match p.nivelador.take() {
        Some(n) => n,
        None => Nivelador::nuevo(p, salida.eq.altera() || salida.oidos.altera(s.oido())),
    };
    // El limitador también puede estar por el ecualizador (sin remuestreo): que la pista lo diga
    if nivelador.limitador.is_some() {
        s.con_remuestreo_de(p.token, |r| r.limitador = Some(true));
    }
    // Al buscar se rehace con el MISMO remuestreador que eligió la pista (con plan, el de
    // remuestreador_del_plan)
    let (frecuencia, destino, token, remuestreador) = (p.frecuencia, p.destino, p.token, p.remuestreo.solicitado);

    let mut retardo_medido = usar_tramo_previo(s, p);
    // Dónde va la pista (frames de salida) y cuántos dura, para saber cuándo empieza su crossfade
    let mut posicion = p.posicion_salida;
    let total = cruce::largo_de_salida(&p.abierto, destino);
    let mut resto: Vec<f64> = Vec::new();
    let conservar = AtomicBool::new(false);
    let formato = salida.formato;
    // Lo que Core convierte no se puede comparar con el archivo, y ya se dice por qué
    let comprobar = s.plan().is_some_and(|x| x.intacta()) && p.convertidor.is_none() && p.downmix.is_none() && p.remuestreo.salida_exacta == Some(true);
    let mut originales: Vec<i32> = Vec::new();

    let downmix = p.downmix.as_ref();
    let sesion = s.clone();
    let convertidor = &mut p.convertidor;
    let productor = &mut salida.productor;
    let flujo = salida.flujo.as_ref();
    let eq = &mut salida.eq;
    let oidos = &mut salida.oidos;
    let historial = &mut salida.historial;
    let tempo = &mut salida.tempo;
    let sonaba = &mut salida.sonaba;
    p.abierto.oida_ms = Some(s.oida_ms.clone());
    let fin = decodificador::decodificar_conservando(
        &mut p.abierto,
        &s.metricas,
        &s.parar,
        &s.buscar_ms,
        &conservar,
        |entrega| {
            let audio = match entrega {
                Entrega::Audio(m, c) => Some((m, c)),
                // Primer tramo ya convertido al preparar la pista: solo falta lo de después
                Entrega::Convertido(datos) => {
                    // Viene prestado del preludio: se filtra en una copia (solo el primer tramo)
                    estereo.clear();
                    estereo.extend_from_slice(datos);
                    None
                }
                Entrega::Busqueda { ms, .. } => {
                    // El filtro del remuestreador trae audio de la posición anterior: se rehace
                    if convertidor.is_some() {
                        *convertidor = crate::remuestreo::crear(remuestreador, frecuencia, destino).ok().flatten();
                    }
                    nivelador.rehacer_limitador();
                    // Los filtros del ecualizador también traen la posición anterior
                    eq.reiniciar();
                    oidos.reiniciar(sesion.oido(), !sesion.compartido.pausa.load(Relaxed));
                    // Pedir al callback que tire lo que hay en el búfer y esperar a que lo haga.
                    // En reposo el callback no corre: se arranca la salida (sigue en pausa,
                    // entrega silencio) y la pausa larga vuelve a contar desde ahora.
                    tirar_bufer(&sesion, vigia, flujo);
                    if !sesion.compartido.descartar.load(std::sync::atomic::Ordering::Acquire) { sesion.cuadrar_bufer_vacio(); }
                    historial.reiniciar(sesion.final_escrito());
                    posicion = (ms * destino as u64 / 1000) as i64;
                    // La posición de la pista pasa a ser `ms`
                    sesion.anclar(token, sesion.compartido.posicion_frames.load(Relaxed), posicion as f64, 1.0);
                    if let Some(x) = tempo.as_mut() { x.reiniciar(sesion.ajuste_tempo(), token, posicion as f64); }
                    if sesion.ajuste_tempo().neutro() { *tempo = None; }
                    *sonaba = false;
                    // Ya hay audio de la posición nueva: se rellena el búfer antes de volver a sonar
                    if sesion.busqueda_estado.compare_exchange(BUSQUEDA_PEDIDA, BUSQUEDA_RELLENANDO, Relaxed, Relaxed).is_ok() {
                        if let Ok(mut t) = sesion.busqueda_tiempos.lock() {
                            if let Some(x) = t.as_mut() { x.posicionada = Some(Instant::now()); }
                        }
                    }
                    sesion.evento(Modulo::Motor, Nivel::Info, codigo::BUSQUEDA, format!("Reproducción desde {ms} ms"), Some(json!({"ms": ms})));
                    return true;
                }
            };
            originales.clear();
            // Antes de todo lo demás: si algo de abajo cambiara una muestra, se notaría al salir
            if let Some((muestras, canales)) = audio.filter(|a| comprobar && a.1 > 0) {
                for f in muestras.chunks_exact(canales) { originales.extend([f[0], f[canales.min(2) - 1]].map(|v| (v * 2_147_483_648.0) as i32)); }
            }
            let datos: &mut Vec<f64> = match (audio, convertidor.as_mut()) {
                // Ya venía convertido
                (None, _) => &mut estereo,
                (Some((muestras, canales)), conversor) => {
                    // El margen solo con remuestreo
                    let m = if conversor.is_some() { margen } else { 1.0 };
                    a_estereo_con_ganancia(muestras, canales, downmix, rg, m, &mut estereo);
                    sesion.metricas.conversion_entrada.fetch_add((estereo.len() / 2) as u64, Relaxed);
                    match conversor {
                        Some(c) => {
                            convertido.clear();
                            let t = Instant::now();
                            if let Err(e) = c.procesar(&estereo, &mut convertido) {
                                error_conversion = Some(e);
                                return false;
                            }
                            if !retardo_medido && !convertido.is_empty() {
                                // El retardo real del filtro se conoce cuando ya está trabajando
                                retardo_medido = true;
                                let r = c.retardo_frames();
                                sesion.con_remuestreo_de(token, |x| x.retardo_frames = r);
                            }
                            sesion.metricas.ns_conversion.fetch_add(t.elapsed().as_nanos() as u64, Relaxed);
                            &mut convertido
                        }
                        None => &mut estereo,
                    }
                }
            };
            // ¿Empieza aquí el crossfade con la siguiente? Lo de después lo sigue la mezcla
            if let Some((corte, que)) = cruce::empieza_automatico(&sesion, posicion - tempo.as_ref().map_or(0, |x| x.en_camino() as i64), datos.len() / 2, total, destino, formato) {
                resto = datos.split_off(corte * 2);
                *pedido = Some(que);
            }
            let dados = (datos.len() / 2) as i64;
            nivelador.mezclando = estirar(&sesion, tempo, *sonaba, datos, token, posicion, historial.fin(), destino);
            *sonaba |= dados > 0;
            posicion += dados;
            let ecualizado = ecualizar(&sesion, eq, datos);
            historial.agregar(datos, sesion.crossfade_ms.load(Relaxed) > 0);
            nivelador.cruzado = cruzar_oidos(&sesion, oidos, datos);
            // El limitador las entrega corridas, y estirarlas cambia cuántas son
            let en_su_sitio = tempo.is_none() && nivelador.limitador.is_none();
            let mut trozo = nivelador.procesar(&sesion, datos, false, ecualizado);
            trozo.originales = Some(&originales[..]).filter(|o| comprobar && en_su_sitio && o.len() == trozo.datos.len());
            if !empujar(trozo, productor, &sesion, vigia, flujo, umbral) {
                return false;
            }
            if pedido.is_none() && sesion.salto_listo().is_some() {
                *pedido = Some(cruce::Pedido::Salto);
            }
            conservar.store(pedido.is_some(), Relaxed);
            pedido.is_none()
        },
        |codigo_aviso, nivel, texto| {
            if codigo_aviso == codigo::FORMATO_DECODIFICADO {
                formato_decodificado(&sesion, token, nivel, texto);
            } else {
                sesion.evento(Modulo::Decodificador, nivel, codigo_aviso, texto, None)
            }
        },
    );
    p.posicion_salida = posicion;
    if !resto.is_empty() {
        let pre = p.abierto.preludio.get_or_insert_with(Default::default);
        resto.append(&mut pre.convertido);
        pre.convertido = resto;
    }
    let mut fin = fin;
    if let Some(e) = error_conversion.take() {
        fin = FinDecodificacion::ErrorFatal(format!("Remuestreador: {e}"));
    }
    // El remuestreador guarda audio dentro de su filtro: se entrega cuando se sepa qué sigue
    // (si la siguiente continúa con el mismo remuestreador, no hace falta: revisión, punto 2)
    let termino_bien = matches!(fin, FinDecodificacion::FinNormal | FinDecodificacion::ArchivoIncompleto { .. });
    if p.convertidor.is_some() && !termino_bien && pedido.is_none() {
        s.con_remuestreo_de(token, |r| r.vaciado = Some("NO_EJECUTADO"));
    }
    // Sin remuestreo pero con limitador (por el ecualizador): su anticipación también se entrega
    if termino_bien && (p.convertidor.is_some() || nivelador.limitador.is_some() || salida.tempo.is_some()) {
        p.vaciado_pendiente = true;
    } else if pedido.is_none() {
        nivelador.cerrar(s);
    }
    p.nivelador = Some(nivelador);
    fin
}

/// El formato que entrega el decodificador; si el contenedor no lo declaraba, es el de la pista
fn formato_decodificado(s: &Sesion, token: u64, nivel: Nivel, texto: String) {
    s.con_origen_de(token, |o| {
        if o.formato_muestra.is_none() {
            o.formato_muestra = Some(texto.clone());
            o.conversion_pcm = Some(format!("Decodificado como {texto} → Float64"));
        }
    });
    s.evento_pista(token, Modulo::Decodificador, nivel, codigo::FORMATO_DECODIFICADO, format!("El decodificador entrega muestras {texto}"), Some(json!({"formato": texto})));
}

/// Velocidad y tono: `datos` (de la pista, desde su frame `posicion`) sale estirado. `en`: el frame de
/// salida donde empieza lo que salga. false = la etapa no está: las muestras no se tocan
#[allow(clippy::too_many_arguments)]
fn estirar(s: &Sesion, etapa: &mut Option<crate::tempo::Tempo>, sonaba: bool, datos: &mut Vec<f64>, token: u64, posicion: i64, en: u64, fs: u32) -> bool {
    let ajuste = s.ajuste_tempo();
    if etapa.is_none() {
        if ajuste.neutro() {
            return false;
        }
        *etapa = crate::tempo::Tempo::nuevo(fs, ajuste, sonaba, token, posicion as f64);
    }
    let Some(t) = etapa.as_mut() else { return false };
    s.anotar_tempo(token, ajuste);
    let reloj = Instant::now();
    t.dar(datos, ajuste);
    s.metricas.ns_tempo.fetch_add(reloj.elapsed().as_nanos() as u64, Relaxed);
    datos.clear();
    t.leer(usize::MAX, datos, |a| s.anclar(a.token, en + a.salida, a.pista, a.velocidad));
    s.metricas.frames_tempo.fetch_add((datos.len() / 2) as u64, Relaxed);
    if t.fuera() { *etapa = None; }
    true
}

/// Entrega la cola del remuestreador (y del limitador) de una pista que terminó, si quedó
/// pendiente. Error = el remuestreador falló al vaciarse.
/// `final_`: no viene otra detrás; también sale lo que guarda la etapa de velocidad y tono (si viene
/// otra, sigue con ella sin corte)
fn vaciar_pendiente(s: &Sesion, p: &mut PistaConfigurada, salida: &mut SalidaAbierta, vigia: &mut Vigia, umbral: usize, final_: bool) -> Option<String> {
    if !std::mem::replace(&mut p.vaciado_pendiente, false) {
        return None;
    }
    let token = p.token;
    let mut nivelador = p.nivelador.take().unwrap_or_else(|| Nivelador::nuevo(p, salida.eq.altera() || salida.oidos.altera(s.oido())));
    let mut error = None;
    let mut cola = Vec::new();
    let mut vaciado = false;
    if let Some(c) = p.convertidor.as_mut() {
        let t = Instant::now();
        match c.vaciar(&mut cola) {
            Ok(()) => vaciado = true,
            Err(e) => {
                s.con_remuestreo_de(token, |r| r.vaciado = Some("ERROR"));
                error = Some(format!("Remuestreador: {e}"));
            }
        }
        s.metricas.ns_conversion.fetch_add(t.elapsed().as_nanos() as u64, Relaxed);
    }
    if vaciado || salida.tempo.is_some() || nivelador.limitador.is_some() && error.is_none() {
        let con_tempo = salida.tempo.is_some();
        if let Some(t) = salida.tempo.as_mut() {
            let (ajuste, en) = (s.ajuste_tempo(), salida.historial.fin());
            t.dar(&cola, ajuste);
            if final_ { t.vaciar(ajuste); }
            cola.clear();
            t.leer(usize::MAX, &mut cola, |a| s.anclar(a.token, en + a.salida, a.pista, a.velocidad));
            if t.fuera() { salida.tempo = None; }
        }
        nivelador.mezclando = con_tempo;
        // El limitador guarda su anticipación (1.5 ms): se entrega también
        let ecualizado = !cola.is_empty() && ecualizar(s, &mut salida.eq, &mut cola);
        salida.historial.agregar(&cola, s.crossfade_ms.load(Relaxed) > 0);
        nivelador.cruzado = cruzar_oidos(s, &mut salida.oidos, &mut cola);
        let trozo = nivelador.procesar(s, &cola, true, ecualizado);
        let frames = (trozo.datos.len() / 2) as u64;
        if vaciado {
            s.con_remuestreo_de(token, |r| { r.vaciado = Some("COMPLETO"); r.frames_vaciado = Some(frames); });
            s.evento(Modulo::Pcm, Nivel::Depuracion, "REMUESTREO_VACIADO", format!("Vaciado final del remuestreador: {frames} frames"), None);
        }
        if !trozo.datos.is_empty() {
            empujar(trozo, &mut salida.productor, s, vigia, salida.flujo.as_ref(), umbral);
        }
    }
    nivelador.cerrar(s);
    error
}

/// Gapless con la misma frecuencia de entrada, de salida y el mismo remuestreador: la pista
/// nueva sigue con el remuestreador y el limitador de la anterior, sin vaciarlos. Así la
/// frontera es continua, como si fuera un solo archivo (antes: la anterior terminaba como si
/// siguiera silencio y la nueva empezaba desde silencio). true si continúa.
fn continuar_remuestreo(s: &Sesion, vieja: &mut PistaConfigurada, nueva: &mut PistaConfigurada) -> bool {
    let continua = vieja.vaciado_pendiente && vieja.convertidor.is_some() && nueva.convertidor.is_some()
        && vieja.frecuencia == nueva.frecuencia && vieja.destino == nueva.destino
        && vieja.remuestreo.solicitado == nueva.remuestreo.solicitado
        && vieja.remuestreo.limitador == nueva.remuestreo.limitador;
    if !continua {
        return false;
    }
    vieja.vaciado_pendiente = false;
    nueva.convertidor = vieja.convertidor.take();
    // 0.16.0 #4C: lo que aún sale de la anterior por este remuestreador (dónde empieza la nueva)
    nueva.eq_diferido = nueva.convertidor.as_ref().map_or(0, |c| c.pendientes_salida() as usize);
    nueva.posicion_salida = -(nueva.eq_diferido as i64);
    // Su primer tramo se remuestreó con un filtro nuevo: se usa lo decodificado
    nueva.tramo_previo = None;
    if let Some(mut n) = vieja.nivelador.take() {
        n.cerrar(s);
        n.continuar_en(nueva);
        nueva.nivelador = Some(n);
    }
    s.con_remuestreo_de(vieja.token, |r| r.vaciado = Some("CONTINUA_EN_LA_SIGUIENTE"));
    s.metricas.continuar_conversion_anterior();
    s.evento_pista(nueva.token, Modulo::Pcm, Nivel::Info, "REMUESTREO_CONTINUO",
        format!("El remuestreador y el limitador siguen de una pista a la otra ({} → {} Hz): la frontera es continua", nueva.frecuencia, nueva.destino),
        Some(json!({"token_anterior": vieja.token, "token": nueva.token})));
    true
}

/// Qué pasó mientras se esperaba la pista siguiente
enum Espera {
    /// La pista siguiente está lista para encadenarse
    Siguiente(PistaLista),
    /// Llegó una búsqueda en la pista que se oye (ya decodificada por completo):
    /// hay que volver a decodificarla desde la posición pedida
    Busqueda,
    /// No hay más (o la sesión se detuvo)
    Nada,
}

/// Al terminar de decodificar una pista: espera la siguiente mientras lo escrito sigue
/// sonando, o una búsqueda en la que se oye (p. ej. en pausa, cerca del final).
fn esperar_siguiente(s: &Sesion, pista: &mut PistaConfigurada, salida: &mut SalidaAbierta, vigia: &mut Vigia, umbral: usize) -> Espera {
    let inicio = Instant::now();
    // Al salir (por donde sea) el vigilante vuelve a contar
    struct AlSalir<'a>(&'a AtomicBool);
    impl Drop for AlSalir<'_> {
        fn drop(&mut self) { self.0.store(false, Relaxed); }
    }
    let _al_salir = AlSalir(&s.esperando_preparacion);
    // Una pista más corta que el umbral (o una búsqueda cerca del final) nunca llegó a
    // "listo": que suene lo que hay. Con una búsqueda aún pendiente, no.
    if !s.compartido.listo.load(Relaxed) && !busqueda_pendiente(s) {
        if s.rellenando_tras_busqueda() {
            s.empezar_a_sonar(salida.productor.occupied_len() / 2);
        } else if s.busqueda_estado.load(Relaxed) == BUSQUEDA_NINGUNA {
            s.fundido_si_reabierta();
            s.compartido.listo.store(true, Relaxed);
            s.pasar_a(if s.compartido.pausa.load(Relaxed) { EstadoPipeline::EnPausa } else { EstadoPipeline::Reproduciendo });
        }
    }
    loop {
        let marca = s.marca_aviso();
        s.revisar_frontera();
        vigia.revisar(s, Some(salida.flujo.as_ref()), (salida.productor.occupied_len() / 2) as u64);
        if s.parar.load(Relaxed) {
            return Espera::Nada;
        }
        // Mientras la siguiente no entre al decodificador, la que se oye acepta búsquedas
        if busqueda_pendiente(s) {
            s.compartido.sin_mas_audio.store(false, Relaxed);
            return Espera::Busqueda;
        }
        let tomado = s.siguiente.lock().ok().map(|mut g| match std::mem::replace(&mut *g, Siguiente::Ninguna) {
            Siguiente::Lista(p) => Ok(p),
            otro => {
                let preparando = matches!(otro, Siguiente::Preparando { .. });
                *g = otro;
                Err(preparando)
            }
        });
        match tomado {
            Some(Ok(p)) => {
                s.compartido.sin_mas_audio.store(false, Relaxed);
                return Espera::Siguiente(*p);
            }
            Some(Err(true)) => {
                // Aún se prepara: se espera (si el búfer se vacía antes, eso sí es un corte y se
                // cuenta). El vigilante no cuenta esta espera: tiene su propio límite.
                s.esperando_preparacion.store(true, Relaxed);
                // Si se acaba lo escrito antes de que llegue, la cola del remuestreador va ya
                // (con el búfer bajo, a la mitad de lo que se deja: si no, se vaciaría siempre de
                // inmediato y la pista siguiente ya no podría seguir con el mismo remuestreador)
                let umbral_vaciado = umbral_vaciado_frames(salida.frecuencia as usize, s.objetivo_bufer_frames(salida.frecuencia as usize));
                if pista.vaciado_pendiente && salida.productor.occupied_len() / 2 < umbral_vaciado {
                    if let Some(e) = vaciar_pendiente(s, pista, salida, vigia, umbral, true) {
                        s.evento(Modulo::Pcm, Nivel::Error, codigo::ERROR_DECODIFICADOR, e, None);
                    }
                }
                if inicio.elapsed() > ESPERA_PREPARACION {
                    s.esperando_preparacion.store(false, Relaxed);
                    s.evento(Modulo::Motor, Nivel::Advertencia, codigo::TRANSICION_FALLIDA,
                        format!("La pista siguiente tardó más de {} s en prepararse; la cadena termina", ESPERA_PREPARACION.as_secs()), None);
                    return Espera::Nada;
                }
                vigia.atender_reposo(s, salida.flujo.as_ref());
                s.esperar_aviso(marca, s.espera_en(ESPERA_SONANDO));
                continue;
            }
            _ => {
                // Nada que siga (o su preparación falló): la cola del remuestreador va ya.
                // Lo que falte al final no es subdesbordamiento.
                // La app puede mandar otra mientras esto suena; si el búfer se vacía, termina.
                if pista.vaciado_pendiente {
                    if let Some(e) = vaciar_pendiente(s, pista, salida, vigia, umbral, true) {
                        s.evento(Modulo::Pcm, Nivel::Error, codigo::ERROR_DECODIFICADOR, e, None);
                    }
                }
                s.compartido.sin_mas_audio.store(true, Relaxed);
                if salida.productor.occupied_len() <= 1 && s.frontera_en.load(Relaxed) == SIN_FRONTERA {
                    return Espera::Nada;
                }
            }
        }
        vigia.atender_reposo(s, salida.flujo.as_ref());
        // La pista siguiente lista, una búsqueda o reanudar despiertan antes
        s.esperar_aviso(marca, s.espera_en(ESPERA_SONANDO));
    }
}

/// Espera a que se oiga todo lo escrito (antes de cerrar o reabrir la salida)
fn drenar(s: &Sesion, salida: &mut SalidaAbierta, vigia: &mut Vigia, plazo: Duration) {
    let mut limite = Instant::now() + plazo;
    while (salida.productor.occupied_len() > 1 || s.frontera_en.load(Relaxed) != SIN_FRONTERA)
        && !s.parar.load(Relaxed) && Instant::now() < limite
    {
        let marca = s.marca_aviso();
        if s.compartido.pausa.load(Relaxed) {
            // En pausa el plazo no corre
            limite = Instant::now() + plazo;
        }
        s.revisar_frontera();
        vigia.revisar(s, Some(salida.flujo.as_ref()), (salida.productor.occupied_len() / 2) as u64);
        vigia.atender_reposo(s, salida.flujo.as_ref());
        s.esperar_aviso(marca, s.espera_en(ESPERA_DRENADO));
    }
    s.revisar_frontera();
}

/// Una pista que se acabó antes de lo que dice el archivo: aviso y error de la pista (recuperable)
fn informar_incompleto(s: &Sesion, fin: &FinDecodificacion, pista: &PistaConfigurada) {
    let FinDecodificacion::ArchivoIncompleto { esperados, obtenidos } = fin else { return };
    // Se reprodujo lo legible: es recuperable y la cadena sigue
    s.metricas.errores_recuperables.fetch_add(1, Relaxed);
    let faltan = esperados.saturating_sub(*obtenidos);
    let archivo = pista.abierto.nombre.clone().unwrap_or_else(|| format!("pista {}", pista.token));
    // Frames del origen decodificado (DSD: a 352.8 o 384 kHz): en ms para la interfaz
    let ms_faltan = pista.abierto.info.frecuencia.filter(|f| *f > 0).map(|f| faltan * 1000 / f as u64);
    s.evento_pista(pista.token, Modulo::Lector, Nivel::Advertencia, codigo::ARCHIVO_INCOMPLETO,
        if faltan == 0 { format!("{archivo}: le falta el final (no se sabe cuánto): parece cortado") }
        else { format!("{archivo}: declara {esperados} frames pero solo se pudieron leer {obtenidos} (faltaron {faltan}): parece cortado") },
        Some(json!({"archivo": archivo, "esperados": esperados, "obtenidos": obtenidos, "faltan": faltan, "ms_faltan": ms_faltan})));
    s.error_de_pista(pista.token, "ARCHIVO_INCOMPLETO",
        if faltan == 0 { format!("{archivo}: se reprodujeron {obtenidos} frames; le falta el final") }
        else { format!("{archivo}: se reprodujeron {obtenidos} de {esperados} frames (faltaron {faltan})") }, "DECODIFICACION", Nivel::Advertencia);
}

/// La pista preparada pasa a decodificarse: configurada, con su primer tramo y sus métricas
fn tomar_pista(s: &Sesion, sig: PistaLista, anterior: (u64, Option<String>), mezclador: Option<u32>) -> PistaConfigurada {
    s.decodifica_a(&sig.abierto);
    s.token_decodificando.store(sig.token, Relaxed);
    if let Some(m) = sig.metricas_preparacion.as_ref() {
        s.metricas.sumar_decodificacion(m);
    }
    let mut nueva = configurar_pista(s, sig.token, sig.abierto, mezclador);
    nueva.tramo_previo = sig.tramo_previo;
    s.evento(Modulo::Decodificador, Nivel::Info, codigo::CAMBIO_DECODIFICADOR,
        format!("Decodificador: {} → {}", anterior.1.unwrap_or_else(|| "?".into()), nueva.info.codec.clone().unwrap_or_else(|| "?".into())),
        Some(json!({"token_anterior": anterior.0, "token": nueva.token, "ms_preparacion": sig.ms_preparacion})));
    nueva
}

/// La pista `p` empieza a oírse en el frame de salida `en`
fn marcar_frontera(s: &Sesion, p: &PistaConfigurada, token_anterior: u64, en: u64, bit_perfecta: bool, ocupado: u64, cruce: Option<serde_json::Value>) {
    s.anclar(p.token, en, 0.0, 1.0);
    let Ok(mut l) = s.fronteras.lock() else { return };
    l.push_back(Frontera {
        en_frames: en,
        token: p.token,
        token_anterior,
        origen: p.info.clone(),
        pcm: p.pcm.clone(),
        conversiones: p.conversiones.clone(),
        remuestreo: p.remuestreo.clone(),
        gapless: p.gapless.clone(),
        frecuencia: p.frecuencia,
        inicio: Instant::now(),
        sub_motor_inicio: s.metricas.subdesbordamientos_motor.load(Relaxed),
        bit_perfecta,
        bufer_frames_al_cambio: ocupado,
        cruce,
    });
    if s.frontera_en.load(Relaxed) == SIN_FRONTERA {
        s.frontera_en.store(en, Relaxed);
    }
}

/// Corre la sesión: la primera pista y, encadenadas sin cerrar la salida, las que la
/// app vaya preparando. Solo se reabre la salida si cambia la frecuencia de salida.
pub fn correr_cadena(s: Arc<Sesion>, primera: Fuente, mezclador: &dyn Fn() -> Option<u32>, abrir_salida: &mut AbrirSalida<'_>) {
    s.pasar_a(EstadoPipeline::Inicializando);
    let t0 = Instant::now();
    s.evento(Modulo::Motor, Nivel::Info, codigo::SESION_INICIADA,
        format!("Sesión {} con {}", s.id, s.backend().nombre()),
        Some(json!({"backend": s.backend()})));

    // ---- Primera pista ----
    s.registrar_eq_pista(primera.token, primera.ganancia.as_ref());
    s.pasar_a(EstadoPipeline::Leyendo);
    let token0 = primera.token;
    s.token_actual.store(token0, Relaxed);
    s.token_decodificando.store(token0, Relaxed);
    s.evento(Modulo::Lector, Nivel::Info, codigo::ARCHIVO_ABIERTO, "Archivo abierto",
        Some(json!({"bytes": primera.lector.byte_len(), "extension": primera.extension})));
    let t_apertura = Instant::now();
    let abierto = match abrir_fuente(primera) {
        Ok(a) => {
            evento_apertura(&s, token0, &a, t_apertura.elapsed().as_secs_f64() * 1000.0);
            s.decodifica_a(&a);
            a
        }
        Err(e) => {
            s.anotar_error_pista(ErrorPista::de(token0, &e, "APERTURA"));
            return s.fallar(e);
        }
    };
    // El archivo ya está abierto: si la app sigue detectando la salida, se espera su plan
    esperar_plan(&s);
    // Frecuencia del mezclador: la del plan (caché de la app); si no hay, la del último sondeo.
    // Ya no se sondea en cada canción: solo al cambiar de dispositivo.
    // AudioTrack sale por el mezclador normal, que puede ir a otra que el de baja latencia, medido por la app
    if let Some(hz) = Some(()).filter(|_| s.backend() == Backend::AudioTrack).and_then(|_| crate::salida::mezclador_normal()) {
        if let Some(p) = s.plan.lock().unwrap_or_else(|e| e.into_inner()).as_mut() { p.mezclador_hz = Some(hz); }
    }
    let mezclador = match s.plan().and_then(|p| p.mezclador_hz) {
        Some(m) => Some(m),
        None => mezclador(),
    };
    s.mezclador_sesion.store(mezclador.unwrap_or(0), Relaxed);
    let pista = configurar_pista(&s, token0, abierto, mezclador);
    s.volver_actual(&pista);
    // Le pidieron parar mientras abría el archivo: la salida puede ser ya de otra canción, y abrirla aquí le cambiaría la frecuencia al DAC
    if s.parar.load(Relaxed) {
        s.con_datos(|d| { if d.motivo.is_none() { d.motivo = Some(FinDecodificacion::Detenido.codigo().to_string()); } });
        return terminar_detenida(&s);
    }
    let (mut pista, mut salida) = match abrir_para_pista(&s, pista, mezclador, abrir_salida) {
        Ok(o) => o,
        Err(e) => {
            s.anotar_error_pista(ErrorPista::de(token0, &e, "SALIDA"));
            return s.fallar(e);
        }
    };
    // Si Android rechazó el formato del plan, la pista se entrega en el de respaldo
    fijar_formato(&s, &mut pista, salida.formato);
    // Si bajó a la ruta alterna, la conversión de la pista cambió
    s.volver_actual(&pista);
    s.metricas.ms_inicializacion.store(t0.elapsed().as_millis().max(1) as u64, Relaxed);
    s.pasar_a(EstadoPipeline::LlenandoBufer);
    let mut vigia = Vigia::nuevo();
    // Muestras = medio búfer (0.5 s) antes de empezar a sonar
    let mut umbral = salida.frecuencia as usize;

    // ---- Cadena ----
    // Pista a la que se salta y que necesita otra salida (sin crossfade: se corta y se reabre)
    let mut saltada: Option<PistaLista> = None;
    let fin = loop {
        let mut pedido = None;
        let mut fin = decodificar_pista(&s, &mut pista, &mut salida, &mut vigia, umbral, &mut pedido);
        // ---- Empieza un crossfade a media pista (0.23.0) ----
        if let Some(que) = pedido.filter(|_| !s.parar.load(Relaxed)) {
            let tomada = match que {
                cruce::Pedido::Automatico { token, largo } =>
                    s.entrar_en_cruce(token).then(|| cruce::tomar_preparada(&s, token)).flatten().map(|p| (p, Some(largo))),
                cruce::Pedido::Salto => s.tomar_salto(salida.frecuencia, salida.formato).map(|p| (p, None)),
            };
            if let Some((sig, automatico)) = tomada {
                let partida = cruce::Partida { s: &s, salida: &mut salida, vigia: &mut vigia, umbral, mezclador };
                match cruce::cruzar(partida, pista, sig, false, automatico) {
                    Some(p) => pista = p,
                    None => break FinDecodificacion::Detenido,
                }
                continue;
            }
            s.dejar_cruce(pista.token);
            if que == cruce::Pedido::Salto && !busqueda_pendiente(&s) {
                if let Some(mut p) = s.salto_listo().and_then(|(token, _)| cruce::tomar_preparada(&s, token)) {
                    p.salto_desde = s.salto_a(p.token).and_then(|x| x.1);
                    saltada = Some(p);
                    s.callar_para_saltar();
                    fin = FinDecodificacion::FinNormal;
                }
            }
            if saltada.is_none() {
                // Se canceló, o llegó antes una búsqueda: la pista sigue justo donde iba
                continue;
            }
        }
        match &fin {
            FinDecodificacion::ArchivoIncompleto { .. } => informar_incompleto(&s, &fin, &pista),
            FinDecodificacion::ErrorLectura(m) => {
                s.evento(Modulo::Lector, Nivel::Error, codigo::ERROR_LECTURA, format!("Error al leer el archivo: {m}"), None);
                s.con_datos(|d| d.errores.push(ErrorMotor::fatal("ERROR_LECTURA", m.clone())));
                s.error_de_pista(pista.token, "ERROR_LECTURA", m.clone(), "DECODIFICACION", Nivel::Error);
            }
            FinDecodificacion::ErrorFatal(m) => {
                s.evento(Modulo::Decodificador, Nivel::Error, codigo::ERROR_DECODIFICADOR, format!("Error del decodificador: {m}"), None);
                s.con_datos(|d| d.errores.push(ErrorMotor::fatal("ERROR_DECODIFICADOR", m.clone())));
                s.error_de_pista(pista.token, "ERROR_DECODIFICADOR", m.clone(), "DECODIFICACION", Nivel::Error);
            }
            _ => {}
        }
        if fin == FinDecodificacion::Detenido || s.parar.load(Relaxed) {
            break fin;
        }
        // ---- ¿Hay pista siguiente? ----
        let espera = match saltada.take() {
            Some(p) => Espera::Siguiente(p),
            None => esperar_siguiente(&s, &mut pista, &mut salida, &mut vigia, umbral),
        };
        let sig = match espera {
            Espera::Siguiente(mut p) => {
                // «Siguiente» o «anterior» con crossfade cuando la que suena ya se leyó entera
                if let Some((ms, desde)) = s.salto_a(p.token) {
                    p.salto_desde = desde;
                    if !cruce::misma_salida(&s, &p.abierto, salida.frecuencia, salida.formato) {
                        s.callar_para_saltar();
                        pista.vaciado_pendiente = false;
                    } else if !s.transicion_pendiente() && s.entrar_en_cruce(p.token) {
                        p.salto_ms = ms;
                        let partida = cruce::Partida { s: &s, salida: &mut salida, vigia: &mut vigia, umbral, mezclador };
                        match cruce::cruzar(partida, pista, p, true, None) {
                            Some(p) => pista = p,
                            None => break FinDecodificacion::Detenido,
                        }
                        continue;
                    }
                }
                p
            }
            // Se vuelve a decodificar la misma pista: el decodificador atiende la búsqueda
            // al empezar (reposiciona, rehace el remuestreador y pide tirar el búfer); la
            // cola pendiente del filtro es de la posición anterior y ya no va
            Espera::Busqueda => {
                pista.vaciado_pendiente = false;
                continue;
            }
            Espera::Nada => {
                if let Some(e) = vaciar_pendiente(&s, &mut pista, &mut salida, &mut vigia, umbral, true) {
                    s.evento(Modulo::Pcm, Nivel::Error, codigo::ERROR_DECODIFICADOR, e, None);
                }
                break fin;
            }
        };
        let anterior = (pista.token, pista.procesamiento());
        let salto_desde = sig.salto_desde;
        let mut nueva = tomar_pista(&s, sig, (pista.token, pista.info.codec.clone()), mezclador);
        let procesamiento = nueva.procesamiento();
        if procesamiento != anterior.1 {
            s.evento(Modulo::Pcm, Nivel::Info, codigo::RECONFIGURACION_FORMATO,
                format!("Procesamiento: {} → {procesamiento}", anterior.1),
                Some(json!({"antes": anterior.1, "despues": procesamiento, "remuestreo": nueva.remuestreo.estado})));
        }
        // Misma salida y mismo remuestreo: la nueva sigue con el filtro de la anterior; si no,
        // la cola del filtro de la anterior se entrega antes de marcar la frontera
        // 0.15.0 #6: con «bits de la pista» el formato puede cambiar entre pistas: otra salida
        // Una con la que el DAC no puede no se encadena: al reabrir se detiene (`no_cabe`)
        let misma_salida = nueva.destino == salida.frecuencia && nueva.formato == salida.formato && no_cabe(&s, &nueva).is_none();
        if !(misma_salida && continuar_remuestreo(&s, &mut pista, &mut nueva)) {
            if let Some(e) = vaciar_pendiente(&s, &mut pista, &mut salida, &mut vigia, umbral, !misma_salida) {
                s.evento(Modulo::Pcm, Nivel::Error, codigo::ERROR_DECODIFICADOR, e.clone(), None);
                s.error_de_pista(pista.token, "ERROR_DECODIFICADOR", e, "DECODIFICACION", Nivel::Error);
            }
            // La cola de la anterior ya salió: la desviación de la nueva empieza aquí
            s.metricas.nueva_pista_conversion(nueva.convertidor.as_ref().map(|_| nueva.destino as f64 / nueva.frecuencia as f64));
        }
        let ocupado = (salida.productor.occupied_len() / 2) as u64;
        if misma_salida {
            // ---- GAPLESS: misma salida, mismo búfer; la frontera se marca en frames ----
            // Con velocidad o tono, lo que guarda la etapa todavía es de la anterior
            let en = s.final_escrito() + match salida.tempo.as_mut() {
                Some(t) => {
                    let del_remuestreador = nueva.eq_diferido;
                    nueva.eq_diferido = t.pendientes() as usize + (del_remuestreador as f64 / t.velocidad()) as usize;
                    t.nueva_pista(nueva.token, del_remuestreador as u64);
                    nueva.eq_diferido as u64
                }
                None => 0,
            };
            // Bit-perfect: ni remuestreo ni ecualizador (si el EQ se enciende entre que la pista
            // entra al búfer y se oye, ~1 s, no se refleja aquí)
            let bit_perfecta = nueva.convertidor.is_none() && salida.tempo.is_none() && !salida.eq.altera() && !salida.oidos.altera(s.oido()) && nueva.remuestreo.salida_exacta != Some(false)
                && !nueva.remuestreo.rg_altera() && nueva.downmix.is_none();
            s.evento_pista(nueva.token, Modulo::Motor, Nivel::Info, codigo::TRANSICION_INICIADA,
                "La pista siguiente entra al búfer sin cerrar la salida (gapless)",
                Some(json!({
                    "tipo": "GAPLESS", "token_anterior": anterior.0, "token": nueva.token,
                    "frontera_frames": en, "bufer_frames": ocupado, "frecuencia_salida": salida.frecuencia,
                    "remuestreo_motor": nueva.convertidor.is_some(),
                })));
            marcar_frontera(&s, &nueva, anterior.0, en, bit_perfecta, ocupado, None);
        } else {
            // ---- Otra frecuencia de salida: se reabre la salida (NO gapless) ----
            s.evento_pista(nueva.token, Modulo::Motor, Nivel::Info, codigo::TRANSICION_INICIADA,
                format!("La pista siguiente necesita {} Hz y la salida está a {} Hz: se reabrirá la salida", nueva.destino, salida.frecuencia),
                Some(json!({"tipo": "REINICIALIZACION_BACKEND", "token_anterior": anterior.0, "token": nueva.token,
                    "frecuencia_anterior": salida.frecuencia, "frecuencia_nueva": nueva.destino, "bufer_frames": ocupado})));
            s.compartido.sin_mas_audio.store(true, Relaxed);
            drenar(&s, &mut salida, &mut vigia, Duration::from_secs(3));
            // Una ráfaga para que el último bloque alcance a sonar
            std::thread::sleep(Duration::from_millis(40));
            // Como al empezar: si ya le pidieron parar, no abre otra salida
            if s.parar.load(Relaxed) {
                break FinDecodificacion::Detenido;
            }
            vigia.revisar_ya(&s, Some(salida.flujo.as_ref()), 0);
            let t_cierre = Instant::now();
            let frecuencia_anterior = salida.frecuencia;
            let sub_inicio = s.metricas.subdesbordamientos_motor.load(Relaxed);
            drop(salida);
            s.compartido.listo.store(false, Relaxed);
            s.compartido.sin_mas_audio.store(false, Relaxed);
            let token_nueva = nueva.token;
            (nueva, salida) = match abrir_para_pista(&s, nueva, mezclador, abrir_salida) {
                Ok(o) => o,
                Err(e) => {
                    // Falla de la salida, no de la pista
                    s.anotar_error_pista(ErrorPista::de(token_nueva, &e, "SALIDA"));
                    return s.fallar(e);
                }
            };
            // Flujo nuevo, ya arrancado: sin reposo pendiente
            vigia.reposo = false;
            vigia.pausa_desde = None;
            fijar_formato(&s, &mut nueva, salida.formato);
            s.volver_actual(&nueva);
            s.evento_pista(nueva.token, Modulo::Salida, Nivel::Advertencia, codigo::REINICIALIZACION_BACKEND,
                format!("Salida reabierta: {frecuencia_anterior} → {} Hz (transición no gapless)", nueva.destino),
                Some(json!({"motivo": "FRECUENCIA_DE_SALIDA_DISTINTA", "frecuencia_anterior": frecuencia_anterior,
                    "frecuencia_nueva": nueva.destino, "gapless": false,
                    "ms_reapertura": t_cierre.elapsed().as_millis() as u64, "fuente_medicion": "reloj del hilo de la sesión"})));
            // El corte real se mide cuando el callback empiece a consumir la pista nueva
            if let Ok(mut c) = s.corte_pendiente.lock() {
                *c = Some(CortePendiente {
                    desde: t_cierre, frames_al_abrir: s.compartido.posicion_frames.load(Relaxed),
                    token: nueva.token, token_anterior: anterior.0, frecuencia_anterior,
                    frecuencia_nueva: nueva.destino, sub_inicio, bit_perfecta: nueva.convertidor.is_none() && !salida.eq.altera() && !salida.oidos.altera(s.oido()) && nueva.remuestreo.salida_exacta != Some(false)
                        && !nueva.remuestreo.rg_altera() && nueva.downmix.is_none(),
                });
            }
            // Arranca con menos búfer: el decodificador va muy por delante del tiempo real
            umbral = (nueva.destino as usize / 10) * 2;
        }
        pista = nueva;
        // Se saltó a ella sin poder mezclar y ya se había buscado dentro
        if let Some(ms) = salto_desde { s.pedir_busqueda(ms); }
    };

    // ---- Final ----
    s.compartido.sin_mas_audio.store(true, Relaxed);
    s.compartido.listo.store(true, Relaxed);
    let motivo = fin.codigo();
    if fin != FinDecodificacion::Detenido && !s.parar.load(Relaxed) {
        // Vaciar lo que queda en el búfer antes de cerrar
        s.pasar_a(EstadoPipeline::Vaciando);
        s.evento(Modulo::Bufer, Nivel::Depuracion, codigo::VACIANDO_BUFER, "Vaciando el búfer",
            Some(json!({"frames_restantes": salida.productor.occupied_len() / 2})));
        drenar(&s, &mut salida, &mut vigia, Duration::from_secs(3));
        // Una ráfaga extra para que el último bloque alcance a sonar
        std::thread::sleep(Duration::from_millis(60));
    }
    vigia.revisar_ya(&s, Some(salida.flujo.as_ref()), (salida.productor.occupied_len() / 2) as u64);
    let SalidaAbierta { flujo, productor, .. } = salida;
    drop(flujo);
    // Con la salida cerrada, lo que quede en el búfer ya no va a sonar
    let pendientes = (productor.occupied_len() / 2) as i64;
    s.metricas.frames_pendientes_al_final.store(pendientes, Relaxed);
    s.metricas.actualizar_ocupacion(pendientes as u64);

    s.con_datos(|d| { if d.motivo.is_none() { d.motivo = Some(motivo.to_string()); } });
    let detenido = s.parar.load(Relaxed) || fin == FinDecodificacion::Detenido;
    match fin {
        _ if detenido => terminar_detenida(&s),
        FinDecodificacion::FinNormal | FinDecodificacion::ArchivoIncompleto { .. } => {
            s.pasar_a(EstadoPipeline::Completado);
            s.evento(Modulo::Motor, Nivel::Info, codigo::REPRODUCCION_COMPLETADA, "Reproducción completada",
                Some(json!({"posicion_ms": s.posicion_ms(), "motivo": motivo})));
        }
        _ => {
            // La ÚLTIMA pista terminó con error (su causa quedó en errores_pistas)
            s.metricas.errores_fatales.fetch_add(1, Relaxed);
            s.pasar_a(EstadoPipeline::ErrorFatal);
            s.evento(Modulo::Motor, Nivel::Error, codigo::ERROR_FATAL, "La sesión terminó por un error", Some(json!({"motivo": motivo})));
        }
    }
}

fn terminar_detenida(s: &Sesion) {
    s.pasar_a(EstadoPipeline::Deteniendo);
    s.pasar_a(EstadoPipeline::Detenido);
    s.evento(Modulo::Motor, Nivel::Info, codigo::REPRODUCCION_DETENIDA, "Reproducción detenida", None);
}

/// Corre la sesión en Android
#[cfg(target_os = "android")]
pub fn correr(s: Arc<Sesion>, archivo: std::fs::File, extension: String, token: u64, ganancia: Option<crate::replaygain::PeticionGanancia>,
    dsd: crate::dsd::OpcionesDsd) {
    let fuente = fuente_de_archivo(&s, archivo, extension, token).con_ganancia(ganancia).con_dsd(dsd);
    let mut abrir = |p: Peticion, c: Lector, comp: Arc<Compartido>| crate::salida::abrir(p, c, comp);
    correr_cadena(s, fuente, &crate::salida::mezclador_conocido, &mut abrir);
}

/// Decide la frecuencia de salida y crea el remuestreador (si se pidió y hace falta)
fn preparar_remuestreo(
    s: &Sesion,
    frecuencia: u32,
    mezclador: Option<u32>,
) -> (u32, Option<Box<dyn crate::remuestreo::Convertidor>>, InfoRemuestreo) {
    let r = s.remuestreador;
    let mut info = InfoRemuestreo {
        downmix: false,
        solicitado: r,
        descripcion: r.descripcion(),
        estado: "NO_SOLICITADO",
        motor: None,
        entrada_hz: frecuencia,
        salida_hz: frecuencia,
        retardo_frames: None,
        nota: None,
        vaciado: None,
        frames_vaciado: None,
        margen_db: None,
        margen_pedido_db: None,
        limitador: None,
        crossfeed: None,
        efectos: None,
        muestras_limitadas: 0,
        pico_previo_dbfs: None,
        ganancia: None,
        muestras_saturadas: 0,
        pico: None,
        pico_dbfs: None,
        rms_dbfs: None,
        salida_exacta: None,
        formato_pedido: None,
        formato_salida: None,
        frecuencia_pedida: None,
    };
    if let Some(plan) = s.plan() {
        return remuestreo_del_plan(s, &plan, frecuencia, mezclador, info);
    }
    let (destino, estado) = crate::remuestreo::decidir(r, frecuencia, mezclador);
    match estado {
        "NO_SOLICITADO" => return (frecuencia, None, info),
        "SIN_DESTINO" => {
            info.estado = "SIN_DESTINO";
            info.nota = Some("No se pudo conocer la frecuencia del mezclador de Android: se envía la del archivo".into());
            s.evento(Modulo::Pcm, Nivel::Advertencia, "REMUESTREO_SIN_DESTINO", info.nota.clone().unwrap_or_default(), None);
            return (frecuencia, None, info);
        }
        "NO_NECESARIO" => {
            info.estado = "NO_NECESARIO";
            info.nota = Some(format!("El archivo ya está a {destino} Hz, igual que el mezclador: SoXr/rubato no se activan"));
            s.evento(Modulo::Pcm, Nivel::Info, "REMUESTREO_NO_NECESARIO", info.nota.clone().unwrap_or_default(), None);
            return (frecuencia, None, info);
        }
        _ => {}
    }
    match crate::remuestreo::crear(r, frecuencia, destino) {
        Ok(Some(c)) => {
            info.estado = "ACTIVO";
            info.salida_hz = destino;
            info.motor = Some(c.motor());
            info.retardo_frames = c.retardo_frames();
            s.evento(Modulo::Pcm, Nivel::Info, "REMUESTREO_ACTIVO",
                format!("El motor convierte {frecuencia} → {destino} Hz con {}", r.descripcion()),
                serde_json::to_value(&info).ok());
            (destino, Some(c), info)
        }
        Ok(None) => (frecuencia, None, info),
        Err(e) => {
            info.estado = "ERROR";
            info.nota = Some(e.clone());
            s.evento(Modulo::Pcm, Nivel::Error, "REMUESTREO_ERROR", format!("No se pudo crear el remuestreador: {e}; se envía la frecuencia del archivo"), None);
            (frecuencia, None, info)
        }
    }
}

/// Espera el plan que la app calcula en segundo plano (sin bloquear su interfaz). Si no llega
/// a tiempo, la sesión sigue sin plan (como antes): nunca se queda muda esperando.
fn esperar_plan(s: &Sesion) {
    if !s.plan_pendiente.load(Relaxed) {
        return;
    }
    let t = Instant::now();
    let limite = t + Duration::from_millis(s.espera_plan_ms.load(Relaxed));
    while s.plan_pendiente.load(Relaxed) && !s.parar.load(Relaxed) && Instant::now() < limite {
        let marca = s.marca_aviso();
        if !s.plan_pendiente.load(Relaxed) {
            break;
        }
        s.esperar_aviso(marca, Duration::from_millis(50));
    }
    let ms = t.elapsed().as_millis() as u64;
    if s.plan_pendiente.swap(false, Relaxed) {
        s.evento(Modulo::Salida, Nivel::Advertencia, "PLAN_NO_LLEGO",
            format!("El plan de salida no llegó en {ms} ms: se sigue sin plan (frecuencia del archivo o del mezclador)"),
            Some(json!({"ms": ms})));
    } else {
        s.evento(Modulo::Salida, Nivel::Info, "PLAN_RECIBIDO",
            format!("Plan de salida recibido tras {ms} ms de espera"),
            Some(json!({"ms": ms, "plan": s.plan()})));
    }
}

/// Con plan (0.15.0 #2): se respeta el remuestreador pedido, con su calidad (desde #6 también
/// las de SoXR por debajo de Alta: las ofrece el modo Avanzado; la app limita los demás modos).
/// "Ninguno" no cabe con plan si hay que convertir (frecuencia del mezclador o fija, o la de la
/// pista que Android no abrió): SoXR muy alta, el predeterminado. Con «seguir pista» la
/// frecuencia ya coincide y no se convierte.
pub fn remuestreador_del_plan(r: Remuestreador) -> Remuestreador {
    match r {
        Remuestreador::Soxr { .. } | Remuestreador::RubatoFft | Remuestreador::RubatoSinc { .. } => r,
        Remuestreador::Ninguno => Remuestreador::Soxr { calidad: CalidadSoxr::MuyAlta, fase: FaseSoxr::Lineal, empinado: false },
    }
}

/// El plan fija la frecuencia de salida; el motor convierte a esa frecuencia exacta con el
/// remuestreador pedido (remuestreador_del_plan)
fn remuestreo_del_plan(
    s: &Sesion,
    plan: &PlanSalida,
    frecuencia: u32,
    mezclador: Option<u32>,
    mut info: InfoRemuestreo,
) -> (u32, Option<Box<dyn crate::remuestreo::Convertidor>>, InfoRemuestreo) {
    let destino = destino_de(s, plan, frecuencia, mezclador);
    info.frecuencia_pedida = Some(plan.destino_para(frecuencia, mezclador));
    let r = remuestreador_del_plan(s.remuestreador);
    info.solicitado = r;
    info.descripcion = r.descripcion();
    info.salida_hz = destino;
    if destino == frecuencia {
        info.estado = "NO_NECESARIO";
        info.nota = Some(format!("El archivo ya está a {destino} Hz, la frecuencia {}", if plan.es_usb() { "a la que va el DAC" } else { "de la ruta mezclador" }));
        s.evento(Modulo::Pcm, Nivel::Info, "REMUESTREO_NO_NECESARIO", info.nota.clone().unwrap_or_default(), None);
        return (destino, None, info);
    }
    match crate::remuestreo::crear(r, frecuencia, destino) {
        Ok(Some(c)) => {
            info.estado = "ACTIVO";
            info.motor = Some(c.motor());
            info.retardo_frames = c.retardo_frames();
            s.evento(Modulo::Pcm, Nivel::Info, "REMUESTREO_ACTIVO",
                format!("{}: el motor convierte {frecuencia} → {destino} Hz con {}", plan.en_evento(), r.descripcion()),
                serde_json::to_value(&info).ok());
            (destino, Some(c), info)
        }
        Ok(None) => (destino, None, info),
        Err(e) => {
            info.estado = "ERROR";
            info.salida_hz = frecuencia;
            info.nota = Some(e.clone());
            s.evento(Modulo::Pcm, Nivel::Error, "REMUESTREO_ERROR", format!("No se pudo crear SoXR: {e}; se envía la frecuencia del archivo"), None);
            (frecuencia, None, info)
        }
    }
}

/// Escribe en el búfer circular esperando si está lleno. false si la sesión se detuvo.
fn empujar(
    trozo: Trozo<'_>,
    productor: &mut Escritor,
    sesion: &Sesion,
    vigia: &mut Vigia,
    flujo: &dyn crate::salida::FlujoActivo,
    umbral_inicio: usize,
) -> bool {
    let mut resto = trozo.datos;
    let mut originales = trozo.originales;
    loop {
        let marca = sesion.marca_aviso();
        // Una búsqueda tiene prioridad sobre la espera de espacio: lo que falta por
        // escribir es audio de la posición anterior y ya no debe sonar. Se omite y el
        // decodificador atiende la búsqueda en su siguiente vuelta (también en pausa,
        // cuando el búfer está lleno y el callback no consume).
        // (durante una mezcla, solo cuando ya se puede volver a mezclar lo que se omite)
        if sesion.buscar_ms.load(Relaxed) != decodificador::SIN_BUSQUEDA
            || sesion.buscar_cruce.load(Relaxed) != decodificador::SIN_BUSQUEDA && sesion.puede_rehacer() {
            sesion.metricas.frames_omitidos_busqueda.fetch_add((resto.len() / 2) as u64, Relaxed);
            return true;
        }
        // Con la pantalla del EQ abierta se deja menos en el búfer (siempre frames completos)
        let capacidad = sesion.metricas.capacidad_frames.load(Relaxed) as usize;
        let objetivo = sesion.objetivo_bufer_frames(capacidad) * 2;
        // Lo que el callback se va a saltar no cuenta: ya hay una versión nueva detrás
        let viejos = sesion.compartido.corte_frames.load(Relaxed) as usize * 2;
        let libre = objetivo.saturating_sub(productor.occupied_len().saturating_sub(viejos)).min(productor.vacant_len()) & !1;
        let en = productor.escritas();
        let caben = resto.len().min(libre);
        let n = productor.escribir_con(&resto[..caben], trozo.dither, originales.map(|o| &o[..caben]));
        originales = originales.map(|o| &o[n..]);
        sesion.compartido.vibracion.escrito(&resto[..n], en);
        sesion.compartido.visual.escrito(&resto[..n], en);
        resto = &resto[n..];
        sesion.metricas.frames_escritos_bufer.fetch_add((n / 2) as u64, Relaxed);
        let ocupado = productor.occupied_len().saturating_sub(viejos);
        sesion.metricas.actualizar_ocupacion((ocupado / 2) as u64);
        // Tras una búsqueda se rellena al menos medio búfer (0.5 s) antes de volver a sonar
        let umbral = if sesion.rellenando_tras_busqueda() { umbral_inicio.max(capacidad) } else { umbral_inicio };
        let umbral = umbral.min(objetivo);
        if !sesion.compartido.listo.load(Relaxed) && ocupado >= umbral {
            sesion.empezar_a_sonar(ocupado / 2);
        }
        sesion.revisar_frontera();
        vigia.revisar(sesion, Some(flujo), (ocupado / 2) as u64);
        if resto.is_empty() {
            return true;
        }
        // «Siguiente» con crossfade: esto se vuelve a mezclar con la pista nueva (está en el historial)
        if sesion.salto_listo().is_some() {
            sesion.metricas.frames_omitidos_busqueda.fetch_add((resto.len() / 2) as u64, Relaxed);
            return true;
        }
        if sesion.parar.load(Relaxed) {
            // Lo convertido que ya no entró al búfer se descarta
            sesion.metricas.frames_no_escritos.fetch_add((resto.len() / 2) as u64, Relaxed);
            return false;
        }
        // Búfer lleno: es lo normal (el decodificador va adelantado)
        sesion.metricas.esperas_bufer_lleno.fetch_add(1, Relaxed);
        if !sesion.compartido.listo.load(Relaxed) {
            sesion.empezar_a_sonar(ocupado / 2);
        }
        vigia.atender_reposo(sesion, flujo);
        // Búfer lleno: se duerme hasta que quede la mitad (máximo 250 ms; revisión del motor:
        // antes despertaba cada 20 ms, ~50 veces por segundo); un aviso (pausa, buscar,
        // detener) despierta antes. En pausa no hay nada que llenar hasta un aviso.
        let dormir = vigia.dormir_con_bufer_lleno(sesion, ocupado / 2, objetivo / 2);
        sesion.esperar_aviso(marca, sesion.espera_en(dormir));
    }
}

/// Pide al callback que tire lo que hay en el búfer y espera a que lo haga. En reposo el callback no
/// corre: se arranca la salida (sigue en pausa) y la pausa larga vuelve a contar desde ahora.
fn tirar_bufer(s: &Sesion, vigia: &mut Vigia, flujo: &dyn FlujoActivo) {
    if vigia.reposo {
        vigia.despertar_salida(s, flujo);
        vigia.pausa_desde = Some(Instant::now());
    }
    s.compartido.descartar.store(true, Relaxed);
    let limite = Instant::now() + Duration::from_millis(500);
    while s.compartido.descartar.load(std::sync::atomic::Ordering::Acquire) && Instant::now() < limite {
        std::thread::sleep(Duration::from_millis(1));
    }
}

/// ¿Hay una búsqueda pedida que el decodificador todavía no atiende?
fn busqueda_pendiente(s: &Sesion) -> bool {
    s.buscar_ms.load(Relaxed) != decodificador::SIN_BUSQUEDA || s.buscar_cruce.load(Relaxed) != decodificador::SIN_BUSQUEDA
}

#[cfg(test)]
mod pruebas {
    use super::*;

    #[test]
    fn sesion_respeta_transiciones() {
        let s = Sesion::nueva(Backend::AAudio, Remuestreador::Ninguno);
        assert!(!s.pasar_a(EstadoPipeline::Reproduciendo)); // Inactivo → Reproduciendo no
        assert!(s.pasar_a(EstadoPipeline::Inicializando));
        assert!(s.pasar_a(EstadoPipeline::Reproduciendo));
        assert!(s.pasar_a(EstadoPipeline::Completado));
        assert!(s.fin_ms.load(Relaxed) < 1000);
        assert!(!s.pasar_a(EstadoPipeline::Reproduciendo)); // después de completar, no
    }

    #[test]
    fn bufer_bajo_por_formato_y_umbral_de_vaciado() {
        assert_eq!(bufer_bajo_ms_de(Some("FLAC")), BUFER_BAJO_MS);
        assert_eq!(bufer_bajo_ms_de(None), BUFER_BAJO_MS);
        assert_eq!(bufer_bajo_ms_de(Some("Monkey's Audio")), BUFER_BAJO_PESADOS_MS);
        assert_eq!(bufer_bajo_ms_de(Some("DSD")), BUFER_BAJO_PESADOS_MS);
        // 1 s a 48 kHz: sin pantalla, el cuarto de segundo de siempre
        assert_eq!(umbral_vaciado_frames(48_000, 48_000), 12_000);
        // Búfer bajo (200 ms): la mitad, alcanzable mientras se espera la siguiente
        assert_eq!(umbral_vaciado_frames(48_000, 9_600), 4_800);
        let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, crate::ecualizador::FuentePerfil::nueva());
        assert_eq!(s.objetivo_bufer_frames(48_000), 48_000);
        s.ecualizador.pantalla(true);
        assert_eq!(s.objetivo_bufer_frames(48_000), 9_600);
        s.bufer_bajo_ms.store(BUFER_BAJO_PESADOS_MS, Relaxed);
        assert_eq!(s.objetivo_bufer_frames(48_000), 19_200);
        s.ecualizador.pantalla(false);
        assert_eq!(s.objetivo_bufer_frames(48_000), 48_000);
    }

    /// 0.34.2: si AAudio se queda sin audio, su búfer crece; sin cortes nuevos, no
    #[test]
    fn los_cortes_de_aaudio_agrandan_su_bufer() {
        use std::cell::Cell;
        struct Flujo { cortes: Cell<i32>, bufer: Cell<i32> }
        impl crate::salida::FlujoActivo for Flujo {
            fn subdesbordamientos_backend(&self) -> Option<i32> { Some(self.cortes.get()) }
            fn agrandar_bufer(&self) -> Option<crate::salida::BuferAgrandado> {
                let antes = self.bufer.get();
                let ahora = crate::salida::bufer_agrandado(antes, 96, 384)?;
                self.bufer.set(ahora);
                Some(crate::salida::BuferAgrandado { antes, ahora })
            }
        }
        let s = Sesion::nueva(Backend::AAudio, Remuestreador::Ninguno);
        s.frecuencia_salida.store(48_000, Relaxed);
        s.con_datos(|d| d.salida = Some(InfoSalida::default()));
        let (f, mut v) = (Flujo { cortes: Cell::new(0), bufer: Cell::new(192) }, Vigia::nuevo());
        for (cortes, bufer) in [(0, 192), (1, 288), (1, 288), (5, 384), (9, 384)] {
            f.cortes.set(cortes);
            v.revisar_ya(&s, Some(&f), 0);
            assert_eq!(f.bufer.get(), bufer, "con {cortes} cortes");
        }
        assert_eq!(s.foto()["salida"]["latencia_estimada_ms"], 8.0);
        let n = registro().de_sesion(s.id).iter().filter(|e| e.codigo == codigo::BUFER_SALIDA_AGRANDADO).count();
        assert_eq!(n, 2);
    }

    /// La cuenta es de cada flujo: un corte después de reabrir también se dice, y en USB no se le echa la culpa a AAudio
    #[test]
    fn los_cortes_del_usb_se_dicen_como_son() {
        struct Flujo(i32);
        impl crate::salida::FlujoActivo for Flujo {
            fn subdesbordamientos_backend(&self) -> Option<i32> { Some(self.0) }
            fn ultimo_corte(&self) -> Option<crate::salida::Corte> { Some(crate::salida::Corte { espera_ms: 263, tenia_ms: 55, sin_turno_ms: Some(240), lecturas_de_memoria: None }) }
        }
        let s = Sesion::nueva(Backend::AAudio, Remuestreador::Ninguno);
        s.fijar_plan(Some(PlanSalida { frecuencias_dac: vec![48_000], ..Default::default() }));
        s.con_datos(|d| d.salida = Some(InfoSalida::default()));
        let mut v = Vigia::nuevo();
        for cortes in [2, 2, 0, 1] { v.revisar_ya(&s, Some(&Flujo(cortes)), 0); }
        let textos: Vec<_> = registro().de_sesion(s.id).iter().filter(|e| e.codigo == codigo::SUBDESBORDAMIENTO_SISTEMA).map(|e| e.descripcion.clone()).collect();
        assert_eq!(textos, ["2 veces", "1 vez"].map(|n| format!("El DAC se quedó sin música ({n}): Nepantla tardó 263 ms en mandarle más, y tenía para 55. Milisegundos sin turno de CPU: 240. Lecturas de memoria: no se sabe")));
        let f = s.foto();
        assert_eq!((f["backend"].as_str(), s.ruta_salida()["ruta"].as_str()), (Some("USB_EXCLUSIVO"), Some("USB_EXCLUSIVO")));
        assert!(!f["metricas"].to_string().contains("AAudio"), "{}", f["metricas"]);
    }

    /// 0.28.0: cuándo se espera el análisis de la biblioteca
    #[test]
    fn el_analisis_le_deja_la_cpu_a_lo_que_suena() {
        let s = Sesion::nueva(Backend::AAudio, Remuestreador::Ninguno);
        s.metricas.capacidad_frames.store(48_000, Relaxed);
        s.metricas.actualizar_ocupacion(40_000);
        s.estado.store(EstadoPipeline::Reproduciendo as u8, Relaxed);
        assert!(!s.necesita_la_cpu(), "un FLAC con el búfer lleno deja trabajar");
        s.metricas.actualizar_ocupacion(20_000);
        assert!(s.necesita_la_cpu(), "búfer por debajo de la mitad");
        s.compartido.pausa.store(true, Relaxed);
        assert!(!s.necesita_la_cpu(), "en pausa no suena nada");
        s.compartido.pausa.store(false, Relaxed);
        s.metricas.actualizar_ocupacion(40_000);
        *s.siguiente.lock().unwrap() = Siguiente::Preparando { token: 2 };
        assert!(s.necesita_la_cpu(), "se abre la siguiente");
        *s.siguiente.lock().unwrap() = Siguiente::Ninguna;
        *s.en_cruce.lock().unwrap() = true;
        assert!(s.necesita_la_cpu(), "crossfade");
        *s.en_cruce.lock().unwrap() = false;
        assert!(!s.necesita_la_cpu());
        s.con_datos(|d| d.origen = Some(crate::pruebas_formatos::abrir("ape16.ape").info));
        assert!(s.necesita_la_cpu(), "APE");
    }

    /// El panel de diagnóstico decía «Symphonia» con cualquier formato
    #[test]
    fn la_foto_dice_quien_decodifica_la_pista() {
        let s = Sesion::nueva(Backend::AAudio, Remuestreador::RubatoFft);
        let (nuestra, symphonia) = (crate::codecs::BIBLIOTECA, crate::decodificador::VERSION_SYMPHONIA);
        let nuestra = nuestra.rsplit_once(' ').unwrap();
        for (archivo, nombre, version) in [("cinco1.mp4", nuestra.0, Some(nuestra.1)), ("cinco1.dts", nuestra.0, Some(nuestra.1)), ("flac24.flac", "Symphonia", Some(symphonia)),
            ("opus.opus", "libopus", None), ("ape16.ape", "ape-decoder", Some("0.3")), ("wavpack16.wv", "libwavpack", Some("5.6.0"))] {
            s.con_datos(|d| d.origen = Some(crate::pruebas_formatos::abrir(archivo).info));
            let f = s.foto();
            assert_eq!((f["decodificador"]["nombre"].as_str(), f["decodificador"]["version"].as_str()), (Some(nombre), version), "{archivo}");
        }
        let bits = crate::dsd::pruebas::senal(2_822_400, 0.1, [1000.0, 700.0], 0.4);
        let dsf = crate::decodificador::abrir(crate::pruebas_formatos::lector(crate::dsd::pruebas::dsf(2_822_400, &bits)), "dsf");
        s.con_datos(|d| d.origen = Some(dsf.unwrap_or_else(|e| panic!("{}", e.mensaje)).info));
        assert_eq!(s.foto()["decodificador"], json!({"nombre": "DSD → PCM de Nepantla Core", "version": env!("CARGO_PKG_VERSION")}));
        assert_eq!(nombre_y_version(Some("Decodificador de AAC de Android")), json!({"nombre": "Decodificador de AAC de Android", "version": null}));
        assert_eq!(nombre_y_version(Some("Nepantla Codecs 0.1.0 + DSD → PCM de Nepantla Core (A ×8)")), json!({"nombre": "Nepantla Codecs", "version": "0.1.0"}));
    }

    /// Nepantla Depuración marcaba el búfer al 100 % todo el tiempo, también sin nada en reproducción
    #[test]
    fn la_foto_dice_lo_que_queda_en_el_bufer_y_al_terminar_nada() {
        let s = Sesion::nueva(Backend::AAudio, Remuestreador::Ninguno);
        s.frecuencia_salida.store(48_000, Relaxed);
        s.metricas.capacidad_frames.store(48_000, Relaxed);
        s.metricas.frames_escritos_bufer.store(148_000, Relaxed);
        s.metricas.actualizar_ocupacion(48_000);
        s.estado.store(EstadoPipeline::Reproduciendo as u8, Relaxed);
        s.compartido.posicion_frames.store(100_000, Relaxed);
        let bufer = |s: &Sesion| { let b = s.foto()["metricas"]["bufer"].clone(); (b["ocupado_frames"].as_u64(), b["libre_frames"].as_u64(), b["ocupacion_porcentaje"].as_f64(), b["audio_ms"].as_u64()) };
        assert_eq!(bufer(&s), (Some(48_000), Some(0), Some(100.0), Some(1000)), "recién lleno");
        s.compartido.posicion_frames.store(124_000, Relaxed);
        assert_eq!(bufer(&s), (Some(24_000), Some(24_000), Some(50.0), Some(500)), "sonó medio segundo desde la última escritura");
        s.pasar_a(EstadoPipeline::EnPausa);
        assert_eq!(bufer(&s).2, Some(50.0), "en pausa lo que queda sigue ahí");
        std::thread::sleep(Duration::from_millis(5));
        s.pasar_a(EstadoPipeline::Deteniendo);
        s.pasar_a(EstadoPipeline::Detenido);
        assert_eq!(bufer(&s), (Some(0), Some(48_000), Some(0.0), Some(0)), "detenida, eso ya no va a sonar");
        let tiempo = s.foto()["tiempo_sesion_ms"].clone();
        std::thread::sleep(Duration::from_millis(5));
        assert_eq!(s.foto()["tiempo_sesion_ms"], tiempo, "terminada, su reloj no corre");
    }

    #[test]
    fn foto_e_informe_son_json() {
        let s = Sesion::nueva(Backend::AAudio, Remuestreador::RubatoFft);
        let f = s.foto();
        assert_eq!(f["backend"], "AAUDIO_NATIVO");
        assert_eq!(f["estado"], "INACTIVO");
        assert!(f["origen"].is_null());
        assert_eq!(f["salida_desconectada"], false);
        // Sin una pista abierta no se sabe
        assert!(f["decodificador"]["nombre"].is_null() && f["decodificador"]["version"].is_null());
        let i = serde_json::to_value(s.informe()).unwrap();
        assert_eq!(i["estado_final"], "INACTIVO");
        assert_eq!(i["version_motor"], env!("CARGO_PKG_VERSION"));
    }
}

/// Quién decodifica la pista, de lo que dice `origen.decodificador`: «Nepantla Codecs 0.1.0», «libwavpack 5.6.0 + DSD → PCM…»,
/// «ape-decoder 0.3 (Rust)». Lo que va después es el detalle. Lo de Nepantla Core (DSD) lleva la versión del motor; lo demás, sin
/// número al final, no se sabe. De Symphonia, entre paréntesis va el commit, que es parte de la versión
fn nombre_y_version(quien: Option<&str>) -> serde_json::Value {
    if let Some(version) = quien.and_then(|q| q.strip_prefix("Symphonia ")) {
        return json!({"nombre": "Symphonia", "version": version});
    }
    let corto = quien.map(|q| q.split(" (").next().unwrap_or(q)).map(|q| q.split(" + ").next().unwrap_or(q));
    let (nombre, version) = match corto.and_then(|q| q.rsplit_once(' ')) {
        Some((n, v)) if v.starts_with(|c: char| c.is_ascii_digit()) => (Some(n), Some(v)),
        _ if corto.is_some_and(|q| q.ends_with("Nepantla Core")) => (corto, Some(env!("CARGO_PKG_VERSION"))),
        _ => (corto, None),
    };
    json!({"nombre": nombre, "version": version})
}

/// Prioridad baja para el hilo actual (nice 10 en Android; sin efecto en la PC)
pub fn bajar_prioridad() {
    #[cfg(target_os = "android")]
    unsafe {
        let tid = libc::syscall(libc::SYS_gettid) as libc::id_t;
        libc::setpriority(libc::PRIO_PROCESS, tid, 10);
    }
}

// ---------- Bloque 6, punto 2: sesiones atoradas ----------

/// Sin avance (ni decodificación, ni escritura al búfer, ni audio que suena) durante este
/// tiempo fuera de pausa, la sesión se declara atorada. Mayor que el paquete más lento
/// visto en un teléfono (APE Insane: 1.2 s).
pub const LIMITE_ATORADA: Duration = Duration::from_secs(8);
/// Cuánto se espera, ya decodificada la pista que suena, a que termine de prepararse la siguiente
const ESPERA_PREPARACION: Duration = Duration::from_secs(10);

impl Sesion {
    /// Cambia mientras la sesión avanza
    pub fn huella_avance(&self) -> (u64, u64, u64, u8) {
        (
            self.metricas.frames_decodificados.load(Relaxed),
            self.metricas.frames_escritos_bufer.load(Relaxed),
            self.compartido.posicion_frames.load(Relaxed),
            self.estado.load(Relaxed),
        )
    }

    /// ¿Lo que suena es pesado de decodificar (DSD, APE)? El análisis de sonoridad se espera
    pub fn es_pesada(&self) -> bool {
        self.con_datos(|d| d.origen.as_ref().and_then(|o| o.codec.clone()))
            .flatten()
            .is_some_and(|c| c == "DSD" || c.contains("Monkey"))
    }

    /// ¿Hay que dejarle la CPU? (0.28.0: el análisis de la biblioteca se espera). Mientras suena algo pesado,
    /// mientras se abre la siguiente, durante un crossfade (se decodifican dos) y si el búfer va por la mitad
    pub fn necesita_la_cpu(&self) -> bool {
        if !self.deberia_avanzar() {
            return false;
        }
        let preparando = self.siguiente.lock().is_ok_and(|g| matches!(&*g, Siguiente::Preparando { .. }));
        let en_cruce = self.en_cruce.lock().is_ok_and(|e| *e);
        let capacidad = self.metricas.capacidad_frames.load(Relaxed) as usize;
        let escaso = (self.metricas.ocupacion_frames.load(Relaxed) as usize) < self.objetivo_bufer_frames(capacidad.max(1)) / 2;
        self.es_pesada() || preparando || en_cruce || escaso
    }

    /// ¿Debe estar avanzando? (no en pausa ni terminada)
    pub fn deberia_avanzar(&self) -> bool {
        let e = self.estado();
        !e.es_final() && e != EstadoPipeline::EnPausa && e != EstadoPipeline::Inactivo && !self.compartido.pausa.load(Relaxed)
            // Esperando a que termine de prepararse la siguiente (hasta ESPERA_PREPARACION):
            // antes el vigilante (8 s) la declaraba atorada antes que esa espera (10 s)
            && !self.esperando_preparacion.load(Relaxed)
    }

    /// La declara atorada: SESION_ATORADA en el diagnóstico, error de la pista que suena
    /// (la app la salta con un aviso), su salida no se reutiliza y se detiene
    pub fn declarar_atorada(&self, sin_avance: Duration) {
        let token = self.token_actual.load(Relaxed);
        let ms = sin_avance.as_millis() as u64;
        let mensaje = format!("La sesión no avanzó en {:.1} s (ni decodificación ni audio): se cancela", ms as f64 / 1000.0);
        self.evento(Modulo::Motor, Nivel::Error, codigo::SESION_ATORADA, mensaje.clone(),
            Some(json!({"ms_sin_avance": ms, "estado": self.estado(), "token": token,
                "frames_decodificados": self.metricas.frames_decodificados.load(Relaxed),
                "frames_escritos_bufer": self.metricas.frames_escritos_bufer.load(Relaxed)})));
        self.anotar_error_pista(ErrorPista { token, categoria: "ERROR_DECODIFICACION", codigo: codigo::SESION_ATORADA, mensaje: mensaje.clone(), fase: "DECODIFICACION" });
        self.fallar(ErrorMotor::fatal(codigo::SESION_ATORADA, mensaje));
        self.parar.store(true, Relaxed);
        self.despertar();
    }
}

/// Lo vigila un hilo aparte (no el de la sesión, que es el que puede estar atorado)
#[derive(Default)]
pub struct Vigilante {
    huella: Option<(u64, u64, u64, u8)>,
    desde: Option<Instant>,
}

impl Vigilante {
    /// true si en esta revisión la declaró atorada
    pub fn revisar(&mut self, s: &Sesion, ahora: Instant, limite: Duration) -> bool {
        let h = s.huella_avance();
        if !s.deberia_avanzar() || self.huella != Some(h) {
            self.huella = Some(h);
            self.desde = Some(ahora);
            return false;
        }
        let desde = *self.desde.get_or_insert(ahora);
        if ahora.duration_since(desde) >= limite {
            s.declarar_atorada(ahora.duration_since(desde));
            self.desde = Some(ahora);
            return true;
        }
        false
    }
}
