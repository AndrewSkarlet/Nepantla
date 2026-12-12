//! Espera a que Android libere una salida directa antes de abrir otra.
//!
//! Android libera la salida DIRECT después de que el flujo AAudio se cierra: en el G8
//! el hilo DIRECT se cerró 614 ms después de pedir la apertura siguiente. Como
//! `direct_pcm` admite una sola salida abierta, abrir antes manda el flujo nuevo al
//! mezclador. Lo comparten el motor y el experimento del Laboratorio (un cierre en
//! uno cuenta para la apertura del otro).

use std::sync::Mutex;
use std::time::{Duration, Instant};

/// Margen sobre lo medido (614 ms)
pub const ESPERA_LIBERACION_MS: u64 = 1_000;
/// Por encima de esto Android busca salida directa sin pedir el flag DIRECT
pub const MAX_SIN_DIRECTA: u32 = 192_000;

static ULTIMO_CIERRE: Mutex<Option<(Instant, u32)>> = Mutex::new(None);

/// Cuánto esperar antes de abrir: solo si el flujo anterior Y el nuevo pasan de 192 kHz
/// (el anterior pudo ocupar la salida directa que el nuevo necesita) y el cierre fue hace
/// menos de la espera. Pasar de directa a mezclador, o al revés, no espera.
pub fn espera_necesaria(ms_desde_cierre: Option<u64>, frecuencia_anterior: u32, frecuencia_nueva: u32) -> u64 {
    let Some(desde) = ms_desde_cierre else { return 0 };
    let directa = frecuencia_anterior > MAX_SIN_DIRECTA && frecuencia_nueva > MAX_SIN_DIRECTA;
    if directa && desde < ESPERA_LIBERACION_MS { ESPERA_LIBERACION_MS - desde } else { 0 }
}

/// Lo llama quien cierra un flujo (al soltarlo)
pub fn registrar_cierre(frecuencia: u32) {
    *ULTIMO_CIERRE.lock().unwrap_or_else(|e| e.into_inner()) = Some((Instant::now(), frecuencia));
}

/// Cuánto habría que esperar ahora para abrir a `frecuencia_nueva` (sin esperar)
pub fn pendiente_para(frecuencia_nueva: u32) -> u64 {
    let cierre = *ULTIMO_CIERRE.lock().unwrap_or_else(|e| e.into_inner());
    espera_necesaria(
        cierre.map(|(t, _)| t.elapsed().as_millis() as u64),
        cierre.map(|(_, f)| f).unwrap_or(0),
        frecuencia_nueva,
    )
}

/// Espera lo necesario antes de abrir a `frecuencia_nueva`. Devuelve los ms esperados.
pub fn esperar_antes_de_abrir(frecuencia_nueva: u32) -> u64 {
    let ms = pendiente_para(frecuencia_nueva);
    if ms > 0 {
        std::thread::sleep(Duration::from_millis(ms));
    }
    ms
}

#[cfg(test)]
mod pruebas {
    use super::*;

    #[test]
    fn espera_solo_tras_cerrar_una_salida_que_puede_ser_directa() {
        assert_eq!(espera_necesaria(None, 0, 384_000), 0);
        // Caso del G8: 352.8 kHz cerrado hace 50 ms y se pide 384 kHz
        assert_eq!(espera_necesaria(Some(50), 352_800, 384_000), ESPERA_LIBERACION_MS - 50);
        // Del mezclador a la directa, o de la directa al mezclador: no compiten por la salida
        assert_eq!(espera_necesaria(Some(200), 48_000, 384_000), 0);
        assert_eq!(espera_necesaria(Some(100), 384_000, 48_000), 0);
        assert_eq!(espera_necesaria(Some(1_500), 384_000, 384_000), 0);
        assert_eq!(espera_necesaria(Some(10), 48_000, 96_000), 0);
    }
}
