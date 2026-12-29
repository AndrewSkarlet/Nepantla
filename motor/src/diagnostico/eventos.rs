//! Eventos estructurados del motor.
//!
//! Regla de tiempo real: el callback de audio NUNCA llama aquí (ni registra,
//! ni bloquea). Solo incrementa contadores atómicos; el hilo de la sesión los
//! revisa y convierte los cambios en eventos.

use serde::Serialize;
use std::collections::VecDeque;
use std::sync::atomic::{AtomicU64, AtomicU8, Ordering};
use std::sync::{Mutex, OnceLock};
use std::time::Instant;

/// Máximo de eventos guardados en memoria (los más viejos se descartan)
pub const CAPACIDAD_EVENTOS: usize = 1500;

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Serialize)]
#[repr(u8)]
pub enum Nivel {
    #[serde(rename = "RASTREO")] Rastreo = 0,
    #[serde(rename = "DEPURACION")] Depuracion = 1,
    #[serde(rename = "INFO")] Info = 2,
    #[serde(rename = "ADVERTENCIA")] Advertencia = 3,
    #[serde(rename = "ERROR")] Error = 4,
}

impl Nivel {
    pub fn desde_u8(v: u8) -> Self {
        match v {
            0 => Self::Rastreo,
            1 => Self::Depuracion,
            2 => Self::Info,
            3 => Self::Advertencia,
            _ => Self::Error,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum Modulo {
    #[serde(rename = "MOTOR")] Motor,
    #[serde(rename = "LECTOR")] Lector,
    #[serde(rename = "DECODIFICADOR")] Decodificador,
    #[serde(rename = "PCM")] Pcm,
    #[serde(rename = "BUFER")] Bufer,
    #[serde(rename = "SALIDA")] Salida,
    #[serde(rename = "JNI")] Jni,
}

/// Códigos estables (no cambian entre versiones; la interfaz los traduce)
pub mod codigo {
    pub const MOTOR_INICIADO: &str = "MOTOR_INICIADO";
    pub const SESION_INICIADA: &str = "SESION_INICIADA";
    pub const ARCHIVO_ABIERTO: &str = "ARCHIVO_ABIERTO";
    pub const FORMATO_DETECTADO: &str = "FORMATO_DETECTADO";
    pub const DECODIFICADOR_CREADO: &str = "DECODIFICADOR_CREADO";
    /// Formato real de las muestras que entrega el decodificador (descripción = nombre)
    pub const FORMATO_DECODIFICADO: &str = "FORMATO_DECODIFICADO";
    pub const BUSQUEDA: &str = "BUSQUEDA";
    pub const BUSQUEDA_FALLIDA: &str = "BUSQUEDA_FALLIDA";
    /// Bloque 7: la búsqueda terminó y vuelve a sonar (con su tiempo)
    pub const BUSQUEDA_COMPLETADA: &str = "BUSQUEDA_COMPLETADA";
    /// 0.15.0 #3: reabrir la canción con otra configuración (fundidos como una búsqueda)
    pub const SALIDA_APAGADA_PARA_REABRIR: &str = "SALIDA_APAGADA_PARA_REABRIR";
    pub const ENTRADA_CON_FUNDIDO: &str = "ENTRADA_CON_FUNDIDO";
    /// 0.44.0: BitPerfect con «detenerse», y el DAC no tiene la frecuencia o los bits de la canción
    pub const DAC_NO_ACEPTA: &str = "DAC_NO_ACEPTA";
    /// 0.15.0 #4.1: Android rechazó el formato del plan y la salida abrió en uno de respaldo
    pub const FORMATO_SALIDA_DEGRADADO: &str = "FORMATO_SALIDA_DEGRADADO";
    /// 0.15.0 #6: Android no abrió la frecuencia pedida (fija o la de la pista): va a la del mezclador
    pub const FRECUENCIA_SALIDA_DEGRADADA: &str = "FRECUENCIA_SALIDA_DEGRADADA";
    /// 0.16.0 #4B: el ecualizador que pidió la app para una pista no es válido: suena sin EQ
    pub const EQ_PISTA_INVALIDO: &str = "EQ_PISTA_INVALIDO";
    /// 0.16.0 #4B: la app cambió el ecualizador de una pista (nativeFijarEcualizadorPista)
    pub const EQ_PISTA_ACTUALIZADO: &str = "EQ_PISTA_ACTUALIZADO";
    /// 0.16.0 #4C: el ecualizador de una pista en su frontera (si cambia y dónde)
    pub const EQ_PISTA_FRONTERA: &str = "EQ_PISTA_FRONTERA";
    /// 0.16.0 #4D: un cambio en vivo del EQ de la pista que se decodifica ya se aplicó (o quedó
    /// para su frontera)
    pub const EQ_PISTA_EN_VIVO: &str = "EQ_PISTA_EN_VIVO";
    /// 0.23.0: la app cambió la velocidad o el tono
    pub const TEMPO_CAMBIADO: &str = "TEMPO_CAMBIADO";
    pub const FORMATO_PCM_ELEGIDO: &str = "FORMATO_PCM_ELEGIDO";
    /// Más de 2 canales: downmix ITU-R BS.775 a estéreo en f64 (bloque 5a)
    pub const DOWNMIX_MULTICANAL: &str = "DOWNMIX_MULTICANAL";
    /// Bloque 6: la sesión no avanzó en LIMITE_ATORADA (se cancela y se salta la pista)
    pub const SESION_ATORADA: &str = "SESION_ATORADA";
    /// Bloque 6: el hilo de una sesión no terminó a tiempo al detenerla
    pub const HILO_NO_TERMINO: &str = "HILO_NO_TERMINO";
    pub const DISPOSITIVO_SALIDA_ELEGIDO: &str = "DISPOSITIVO_SALIDA_ELEGIDO";
    pub const FLUJO_SALIDA_ABIERTO: &str = "FLUJO_SALIDA_ABIERTO";
    pub const FLUJO_SALIDA_INICIADO: &str = "FLUJO_SALIDA_INICIADO";
    pub const REMUESTREO_PROBABLE: &str = "REMUESTREO_PROBABLE_ANDROID";
    pub const FRECUENCIA_NO_ACEPTADA: &str = "FRECUENCIA_NO_ACEPTADA";
    pub const FORMATO_SALIDA_NO_ACEPTADO: &str = "FORMATO_SALIDA_NO_ACEPTADO";
    pub const SUBDESBORDAMIENTO_BUFER: &str = "SUBDESBORDAMIENTO_BUFER";
    pub const SUBDESBORDAMIENTO_SISTEMA: &str = "SUBDESBORDAMIENTO_SISTEMA";
    /// 0.34.2: tras esos cortes, el búfer de AAudio creció una ráfaga
    pub const BUFER_SALIDA_AGRANDADO: &str = "BUFER_SALIDA_AGRANDADO";
    /// 0.34.6: AudioTrack no abrió y la sesión sale por AAudio
    pub const AUDIOTRACK_NO_ABRIO: &str = "AUDIOTRACK_NO_ABRIO";
    pub const BUFER_LLENO: &str = "BUFER_LLENO";
    pub const PAQUETE_DANADO: &str = "PAQUETE_DANADO";
    /// La pista trae muestras NaN o infinitas (se cambian: NaN → 0, ±infinito → ±1); una vez por pista
    pub const MUESTRAS_NO_FINITAS: &str = "MUESTRAS_NO_FINITAS";
    pub const DECODIFICADOR_REINICIADO: &str = "DECODIFICADOR_REINICIADO";
    pub const ERROR_DECODIFICADOR: &str = "ERROR_DECODIFICADOR";
    pub const ERROR_LECTURA: &str = "ERROR_LECTURA";
    pub const ARCHIVO_INCOMPLETO: &str = "ARCHIVO_INCOMPLETO";
    /// Un DSD abierto: tasa, canales, frames declarados, retardo y ms de apertura (diagnóstico)
    pub const DSD_ABIERTO: &str = "DSD_ABIERTO";
    pub const ERROR_SALIDA: &str = "ERROR_SALIDA";
    pub const REPRODUCCION_PAUSADA: &str = "REPRODUCCION_PAUSADA";
    pub const REPRODUCCION_REANUDADA: &str = "REPRODUCCION_REANUDADA";
    pub const VACIANDO_BUFER: &str = "VACIANDO_BUFER";
    pub const REPRODUCCION_COMPLETADA: &str = "REPRODUCCION_COMPLETADA";
    pub const REPRODUCCION_DETENIDA: &str = "REPRODUCCION_DETENIDA";
    pub const ERROR_FATAL: &str = "ERROR_FATAL";
    pub const PANICO_ATRAPADO: &str = "PANICO_ATRAPADO";
    // ---- Gapless: preparación y transición entre pistas ----
    pub const PREPARACION_PISTA_SIGUIENTE: &str = "PREPARACION_PISTA_SIGUIENTE";
    pub const PREPARACION_PISTA_COMPLETADA: &str = "PREPARACION_PISTA_COMPLETADA";
    pub const PREPARACION_FALLIDA: &str = "PREPARACION_FALLIDA";
    pub const PREPARACION_CANCELADA: &str = "PREPARACION_CANCELADA";
    /// El decodificador pasó a la pista siguiente (lo que se oye aún es la anterior)
    pub const TRANSICION_INICIADA: &str = "TRANSICION_INICIADA";
    /// Lo que se oye ya es la pista nueva
    pub const TRANSICION_COMPLETADA: &str = "TRANSICION_COMPLETADA";
    pub const TRANSICION_FALLIDA: &str = "TRANSICION_FALLIDA";
    pub const CAMBIO_DECODIFICADOR: &str = "CAMBIO_DECODIFICADOR";
    pub const RECONFIGURACION_FORMATO: &str = "RECONFIGURACION_FORMATO";
    /// La salida se cerró y se reabrió (otra frecuencia): transición NO gapless
    pub const REINICIALIZACION_BACKEND: &str = "REINICIALIZACION_BACKEND";
    /// Una pista terminó con error; la cadena sigue si hay siguiente
    pub const PISTA_CON_ERROR: &str = "PISTA_CON_ERROR";
    /// Búsqueda rechazada: el decodificador ya va en la pista siguiente
    pub const BUSQUEDA_RECHAZADA: &str = "BUSQUEDA_RECHAZADA";
    // ---- Pausa larga (0.4.2) ----
    /// Tras unos segundos en pausa se detiene la salida de Android (sin callbacks)
    pub const SALIDA_EN_REPOSO: &str = "SALIDA_EN_REPOSO";
    /// La salida en reposo vuelve a arrancar (reanudar o buscar)
    pub const SALIDA_REANUDADA: &str = "SALIDA_REANUDADA";
}

#[derive(Clone, Debug, Serialize)]
pub struct Evento {
    pub id: u64,
    pub sesion: u64,
    /// Pista (token que dio la app) a la que se refiere el evento, si aplica
    #[serde(skip_serializing_if = "Option::is_none")]
    pub pista: Option<u64>,
    /// Milisegundos monotónicos desde que se cargó el motor
    pub t_ms: u64,
    pub modulo: Modulo,
    pub nivel: Nivel,
    pub codigo: &'static str,
    pub descripcion: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub datos: Option<serde_json::Value>,
}

pub struct Registro {
    eventos: Mutex<VecDeque<Evento>>,
    siguiente_id: AtomicU64,
    nivel_minimo: AtomicU8,
    inicio: Instant,
}

impl Registro {
    pub fn nuevo() -> Self {
        Self {
            eventos: Mutex::new(VecDeque::with_capacity(CAPACIDAD_EVENTOS)),
            siguiente_id: AtomicU64::new(1),
            nivel_minimo: AtomicU8::new(Nivel::Depuracion as u8),
            inicio: Instant::now(),
        }
    }

    pub fn ms(&self) -> u64 {
        self.inicio.elapsed().as_millis() as u64
    }

    #[cfg(test)]
    pub fn fijar_nivel_minimo(&self, nivel: Nivel) {
        self.nivel_minimo.store(nivel as u8, Ordering::Relaxed);
    }

    pub fn nivel_minimo(&self) -> Nivel {
        Nivel::desde_u8(self.nivel_minimo.load(Ordering::Relaxed))
    }

    /// Registra un evento (solo desde hilos que NO son de tiempo real)
    pub fn emitir(
        &self,
        sesion: u64,
        modulo: Modulo,
        nivel: Nivel,
        codigo: &'static str,
        descripcion: impl Into<String>,
        datos: Option<serde_json::Value>,
    ) {
        self.emitir_pista(sesion, None, modulo, nivel, codigo, descripcion, datos)
    }

    /// Igual que `emitir`, indicando la pista (token de la app)
    #[allow(clippy::too_many_arguments)]
    pub fn emitir_pista(
        &self,
        sesion: u64,
        pista: Option<u64>,
        modulo: Modulo,
        nivel: Nivel,
        codigo: &'static str,
        descripcion: impl Into<String>,
        datos: Option<serde_json::Value>,
    ) {
        if nivel < self.nivel_minimo() {
            return;
        }
        let evento = Evento {
            id: self.siguiente_id.fetch_add(1, Ordering::Relaxed),
            sesion,
            pista,
            t_ms: self.ms(),
            modulo,
            nivel,
            codigo,
            descripcion: descripcion.into(),
            datos,
        };
        if let Ok(mut cola) = self.eventos.lock() {
            if cola.len() >= CAPACIDAD_EVENTOS {
                cola.pop_front();
            }
            cola.push_back(evento);
        }
    }

    /// Eventos con id mayor a `desde` (para que la consola pida solo lo nuevo)
    pub fn desde(&self, desde: u64) -> Vec<Evento> {
        self.eventos.lock().map(|c| c.iter().filter(|e| e.id > desde).cloned().collect()).unwrap_or_default()
    }

    /// Todos los eventos de una sesión (para el informe)
    pub fn de_sesion(&self, sesion: u64) -> Vec<Evento> {
        self.eventos.lock().map(|c| c.iter().filter(|e| e.sesion == sesion).cloned().collect()).unwrap_or_default()
    }
}

static REGISTRO: OnceLock<Registro> = OnceLock::new();

pub fn registro() -> &'static Registro {
    REGISTRO.get_or_init(Registro::nuevo)
}

#[cfg(test)]
mod pruebas {
    use super::*;

    #[test]
    fn respeta_nivel_minimo_y_capacidad() {
        let r = Registro::nuevo();
        r.fijar_nivel_minimo(Nivel::Info);
        r.emitir(1, Modulo::Motor, Nivel::Depuracion, codigo::MOTOR_INICIADO, "no debe quedar", None);
        r.emitir(1, Modulo::Motor, Nivel::Info, codigo::MOTOR_INICIADO, "sí queda", None);
        assert_eq!(r.desde(0).len(), 1);
        for _ in 0..(CAPACIDAD_EVENTOS + 50) {
            r.emitir(2, Modulo::Bufer, Nivel::Advertencia, codigo::SUBDESBORDAMIENTO_BUFER, "x", None);
        }
        assert_eq!(r.desde(0).len(), CAPACIDAD_EVENTOS);
    }

    #[test]
    fn ids_crecientes_y_filtro_por_sesion() {
        let r = Registro::nuevo();
        r.emitir(7, Modulo::Lector, Nivel::Info, codigo::ARCHIVO_ABIERTO, "a", None);
        r.emitir(8, Modulo::Lector, Nivel::Info, codigo::ARCHIVO_ABIERTO, "b", None);
        let todos = r.desde(0);
        assert!(todos[0].id < todos[1].id);
        assert_eq!(r.de_sesion(7).len(), 1);
        assert_eq!(r.desde(todos[0].id).len(), 1);
    }

    #[test]
    fn evento_se_serializa_con_codigos_en_espanol() {
        let r = Registro::nuevo();
        r.emitir(1, Modulo::Salida, Nivel::Advertencia, codigo::REMUESTREO_PROBABLE, "d", None);
        let json = serde_json::to_string(&r.desde(0)).unwrap();
        assert!(json.contains("\"ADVERTENCIA\""));
        assert!(json.contains("\"SALIDA\""));
        assert!(json.contains("REMUESTREO_PROBABLE_ANDROID"));
        assert!(!json.contains("\"datos\"")); // None no aparece
    }
}
