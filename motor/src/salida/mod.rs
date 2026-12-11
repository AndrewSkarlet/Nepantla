//! Salida de audio. Dos backends intercambiables para compararlos:
//! - AAudio directo (crate `ndk`): pide y CONSULTA la configuración aceptada.
//! - cpal (Oboe por dentro): más simple, pero no expone lo que aceptó Android.
//!
//! Ambos usan el mismo `llenar()` en su callback de tiempo real: sin bloqueos,
//! sin asignar memoria, sin registrar, sin JNI. Solo atómicos y el búfer SPSC.

use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::Relaxed};
use std::sync::Arc;

use ringbuf::traits::{Consumer, Observer};
use ringbuf::HeapCons;
use serde::Serialize;

use crate::contratos::{ErrorMotor, InfoSalida};
use crate::diagnostico::metricas::Metricas;

pub mod codigos;
pub mod liberacion;
pub mod plan;
#[cfg(target_os = "android")]
pub mod aaudio_ffi;
#[cfg(target_os = "android")]
pub mod aaudio;
#[cfg(target_os = "android")]
pub mod cpal_oboe;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum Backend {
    #[serde(rename = "AAUDIO_DIRECTO")] AAudio,
    #[serde(rename = "CPAL_OBOE")] Cpal,
}

impl Backend {
    pub fn desde_entero(v: i32) -> Self {
        if v == 1 { Self::Cpal } else { Self::AAudio }
    }
    pub fn nombre(self) -> &'static str {
        match self {
            Self::AAudio => "AAudio directo",
            Self::Cpal => "cpal / Oboe",
        }
    }
}

/// Estado que comparten la sesión y el callback (solo atómicos)
pub struct Compartido {
    pub pausa: AtomicBool,
    /// false mientras se llena el búfer al inicio: se entrega silencio sin contar faltantes
    pub listo: AtomicBool,
    /// true cuando ya no llegará más audio: lo que falte es fin, no subdesbordamiento
    pub sin_mas_audio: AtomicBool,
    pub metricas: Arc<Metricas>,
    /// Último error reportado por el backend (código numérico; 0 = ninguno)
    pub error_backend: AtomicU64,
    /// La sesión pidió tirar lo que hay en el búfer (búsqueda). El callback lo baja a false.
    pub descartar: AtomicBool,
    /// Posición de reproducción en frames de salida (la ajusta una búsqueda)
    pub posicion_frames: AtomicU64,
}

impl Compartido {
    pub fn nuevo(metricas: Arc<Metricas>) -> Self {
        Self {
            pausa: AtomicBool::new(false),
            listo: AtomicBool::new(false),
            sin_mas_audio: AtomicBool::new(false),
            metricas,
            error_backend: AtomicU64::new(0),
            descartar: AtomicBool::new(false),
            posicion_frames: AtomicU64::new(0),
        }
    }
}

/// Tipo de muestra que pide un backend. El búfer del motor siempre lleva entero de 32
/// bits (0.12.0): AAudio lo recibe tal cual; cpal/Oboe (float) lo convierte aquí.
pub trait MuestraSalida: Copy {
    const SILENCIO: Self;
    fn desde_i32(v: i32) -> Self;
}

impl MuestraSalida for i32 {
    const SILENCIO: Self = 0;
    #[inline]
    fn desde_i32(v: i32) -> Self { v }
}

impl MuestraSalida for f32 {
    const SILENCIO: Self = 0.0;
    #[inline]
    fn desde_i32(v: i32) -> Self { v as f32 / 2_147_483_648.0 }
}

/// Copia del búfer al destino convirtiendo por tramos (sin asignar memoria). Devuelve las muestras copiadas.
#[inline]
fn copiar<T: MuestraSalida>(destino: &mut [T], consumidor: &mut HeapCons<i32>) -> usize {
    let mut tramo = [0i32; 256];
    let mut hechas = 0;
    while hechas < destino.len() {
        let n = (destino.len() - hechas).min(tramo.len());
        let leidas = consumidor.pop_slice(&mut tramo[..n]);
        for (d, v) in destino[hechas..hechas + leidas].iter_mut().zip(&tramo[..leidas]) {
            *d = T::desde_i32(*v);
        }
        hechas += leidas;
        if leidas < n {
            break;
        }
    }
    hechas
}

/// Corazón del callback (estéreo entrelazado). Seguro para tiempo real.
/// `destino.len() / 2` es el tamaño REAL de esta llamada (puede variar).
pub fn llenar<T: MuestraSalida>(destino: &mut [T], consumidor: &mut HeapCons<i32>, c: &Compartido) {
    let m = &c.metricas;
    let solicitados = (destino.len() / 2) as u64;
    if c.descartar.load(Relaxed) {
        // Búsqueda: lo que quedaba en el búfer ya no corresponde a la nueva posición
        let tirados = consumidor.skip(consumidor.occupied_len() & !1);
        m.frames_descartados_busqueda.fetch_add((tirados / 2) as u64, Relaxed);
        c.descartar.store(false, Relaxed);
        destino.fill(T::SILENCIO);
        m.registrar_callback(solicitados, 0);
        return;
    }
    if c.pausa.load(Relaxed) || !c.listo.load(Relaxed) {
        // En pausa o llenando: silencio, sin consumir y sin avanzar la posición
        destino.fill(T::SILENCIO);
        m.registrar_callback(solicitados, 0);
        return;
    }
    // Solo frames completos (nunca dejar un canal a medias)
    let disponibles = consumidor.occupied_len() & !1;
    let a_leer = disponibles.min(destino.len() & !1);
    let leidos = copiar(&mut destino[..a_leer], consumidor);
    if leidos < destino.len() {
        destino[leidos..].fill(T::SILENCIO);
        if !c.sin_mas_audio.load(Relaxed) {
            m.subdesbordamientos_motor.fetch_add(1, Relaxed);
        }
    }
    m.registrar_callback(solicitados, (leidos / 2) as u64);
    c.posicion_frames.fetch_add((leidos / 2) as u64, Relaxed);
}

/// Petición de salida
#[derive(Clone, Copy, Debug)]
pub struct Peticion {
    pub frecuencia: u32,
    pub canales: u16,
    /// Solo AAudio: pedir modo exclusivo (Android puede negarlo)
    pub exclusivo: bool,
    /// Solo AAudio: AAUDIO_PERFORMANCE_MODE_* (lo decide el plan de salida)
    pub rendimiento: i32,
}

/// Flujo abierto y sonando. Se cierra al soltarlo (Drop).
pub trait FlujoActivo {
    /// Subdesbordamientos que reporta el sistema (AAudio). None si no se puede consultar.
    fn subdesbordamientos_backend(&self) -> Option<i32>;
    /// Pausa larga: detiene la salida de Android (deja de pedir audio) sin cerrarla.
    /// Lo que hay en el búfer se conserva. Lo llama solo el hilo de la sesión.
    fn pausar_salida(&self) -> Result<(), String> { Ok(()) }
    /// Vuelve a arrancar una salida pausada con `pausar_salida`
    fn reanudar_salida(&self) -> Result<(), String> { Ok(()) }
}

#[cfg(target_os = "android")]
pub fn abrir(
    backend: Backend,
    peticion: Peticion,
    consumidor: HeapCons<i32>,
    compartido: Arc<Compartido>,
) -> Result<(Box<dyn FlujoActivo>, InfoSalida), ErrorMotor> {
    match backend {
        Backend::AAudio => aaudio::abrir(peticion, consumidor, compartido),
        Backend::Cpal => cpal_oboe::abrir(peticion, consumidor, compartido),
    }
}

/// Último sondeo del mezclador (0.12.0): se sondea al cambiar de dispositivo (la app lo
/// pide al detectar) y no en cada canción. Cada sondeo abre un flujo que nunca arranca.
static MEZCLADOR_EN_CACHE: std::sync::Mutex<Option<Sondeo>> = std::sync::Mutex::new(None);

/// Resultado de un sondeo: frecuencia y el uso / contenido con que quedó el flujo
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Sondeo {
    pub frecuencia: u32,
    pub uso: Option<i32>,
    pub contenido: Option<i32>,
}

impl Sondeo {
    /// Para la bitácora: confirma que el sondeo también fue MEDIA / MÚSICA
    pub fn a_json(&self) -> serde_json::Value {
        serde_json::json!({
            "frecuencia": self.frecuencia,
            "uso": self.uso.map(codigos::texto_uso),
            "contenido": self.contenido.map(codigos::texto_contenido),
        })
    }
}

pub fn guardar_sondeo(s: Option<Sondeo>) {
    if let Ok(mut g) = MEZCLADOR_EN_CACHE.lock() {
        *g = s;
    }
}

pub fn sondeo_en_cache() -> Option<Sondeo> {
    MEZCLADOR_EN_CACHE.lock().ok().and_then(|g| *g)
}

/// Frecuencia nativa del mezclador de Android: abre un flujo de sondeo (sin frecuencia
/// pedida, MEDIA / MÚSICA) y guarda el resultado. Solo al detectar (cambio de dispositivo).
#[cfg(target_os = "android")]
pub fn sondear_mezclador() -> Option<Sondeo> {
    let s = aaudio::sondear_mezclador();
    guardar_sondeo(s);
    s
}

/// Lo del caché; si nunca se sondeó en este proceso, se sondea una vez
#[cfg(target_os = "android")]
pub fn mezclador_conocido() -> Option<u32> {
    sondeo_en_cache().or_else(sondear_mezclador).map(|s| s.frecuencia)
}

#[cfg(test)]
mod pruebas {
    use super::*;
    use ringbuf::traits::{Producer, Split};
    use ringbuf::HeapRb;

    fn preparar(cap: usize) -> (ringbuf::HeapProd<i32>, HeapCons<i32>, Compartido) {
        let (p, c) = HeapRb::<i32>::new(cap).split();
        (p, c, Compartido::nuevo(Arc::new(Metricas::nuevas())))
    }

    #[test]
    fn llenando_entrega_silencio_sin_contar() {
        let (mut p, mut c, comp) = preparar(64);
        p.push_slice(&[5; 8]);
        let mut d = [1i32; 8];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(d, [0; 8]);
        assert_eq!(comp.metricas.frames_consumidos.load(Relaxed), 0);
        assert_eq!(comp.metricas.subdesbordamientos_motor.load(Relaxed), 0);
        assert_eq!(c.occupied_len(), 8); // no consumió
    }

    #[test]
    fn pausa_no_avanza() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        comp.pausa.store(true, Relaxed);
        p.push_slice(&[5; 8]);
        let mut d = [1i32; 8];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(d, [0; 8]);
        assert_eq!(comp.metricas.frames_consumidos.load(Relaxed), 0);
    }

    #[test]
    fn faltante_cuenta_subdesbordamiento_y_completa_con_ceros() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        p.push_slice(&[5; 4]);
        let mut d = [1i32; 8];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(&d[..4], &[5; 4]);
        assert_eq!(&d[4..], &[0; 4]);
        assert_eq!(comp.metricas.frames_consumidos.load(Relaxed), 2);
        assert_eq!(comp.metricas.subdesbordamientos_motor.load(Relaxed), 1);
    }

    #[test]
    fn al_final_lo_faltante_no_es_subdesbordamiento() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        comp.sin_mas_audio.store(true, Relaxed);
        p.push_slice(&[5; 2]);
        let mut d = [1i32; 8];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(comp.metricas.subdesbordamientos_motor.load(Relaxed), 0);
        assert_eq!(comp.metricas.frames_consumidos.load(Relaxed), 1);
    }

    #[test]
    fn nunca_lee_medio_frame() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        p.push_slice(&[5; 3]); // 1.5 frames
        let mut d = [1i32; 4];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(c.occupied_len(), 1);
        assert_eq!(comp.metricas.frames_consumidos.load(Relaxed), 1);
    }

    #[test]
    fn callbacks_variables_se_cuentan_uno_por_uno() {
        let (mut p, mut c, comp) = preparar(8192);
        comp.listo.store(true, Relaxed);
        p.push_slice(&[1; 4000]);
        for frames in [192usize, 960, 2004] {
            let mut d = vec![0i32; frames * 2];
            llenar(&mut d, &mut c, &comp);
        }
        let f = comp.metricas.foto(Some(48_000), None, crate::diagnostico::metricas::CapacidadBackend::Cpal).salida;
        assert_eq!(f.callbacks, 3);
        assert_eq!(f.frames_solicitados, 3156);
        assert_eq!(f.frames_consumidos, 2000); // solo había 2000 frames
        assert_eq!(f.frames_por_callback_min, Some(192));
        assert_eq!(f.frames_por_callback_max, Some(2004));
        assert_eq!(f.subdesbordamientos_motor, 1);
    }

    #[test]
    fn descartar_vacia_el_bufer_una_vez() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        p.push_slice(&[5; 20]);
        comp.descartar.store(true, Relaxed);
        let mut d = [1i32; 8];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(d, [0; 8]);
        assert_eq!(c.occupied_len(), 0);
        assert!(!comp.descartar.load(Relaxed));
        assert_eq!(comp.metricas.frames_descartados_busqueda.load(Relaxed), 10);
        assert_eq!(comp.posicion_frames.load(Relaxed), 0);
        p.push_slice(&[3; 8]);
        llenar(&mut d, &mut c, &comp);
        assert_eq!(comp.posicion_frames.load(Relaxed), 4);
    }

    #[test]
    fn copia_en_tramos_largos_sin_perder_orden() {
        // Más de un tramo interno (256): el orden y los valores se conservan
        let (mut p, mut c, comp) = preparar(4096);
        comp.listo.store(true, Relaxed);
        let datos: Vec<i32> = (0..1000).map(|i| i * 7 - 3000).collect();
        p.push_slice(&datos);
        let mut d = vec![0i32; 1000];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(d, datos);
    }

    #[test]
    fn cpal_recibe_float_escalado() {
        let (mut p, mut c, comp) = preparar(64);
        comp.listo.store(true, Relaxed);
        p.push_slice(&[1 << 30, -(1 << 30), i32::MAX, i32::MIN]);
        let mut d = [9.0f32; 4];
        llenar(&mut d, &mut c, &comp);
        assert_eq!(d, [0.5, -0.5, 1.0, -1.0]);
    }
}
