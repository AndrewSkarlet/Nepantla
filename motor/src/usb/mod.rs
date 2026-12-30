//! USB exclusivo (rama motor/usb-exclusivo): Nepantla habla con el DAC sin pasar por el mezclador de Android.
//!
//! Código nuestro, con la especificación pública de USB Audio Class 1 y 2 y la interfaz usbfs de Linux. Sin libusb (LGPL).
//! Bloque 1: leer qué es el DAC y qué acepta. Bloque 2: sonar, a 24 bits y 48 kHz (exclusivo.rs).

pub mod consulta;
pub mod descriptores;
pub mod exclusivo;
pub mod retorno;
#[cfg(target_os = "android")]
pub mod usbfs;
#[cfg(test)]
mod pruebas;

use serde_json::json;

/// Lo que se ve sin tocar el DAC: solo sus descriptores
pub fn leer(bytes: &[u8]) -> serde_json::Value {
    match descriptores::leer(bytes) {
        Ok(d) => json!({"dac": d, "compatible": descriptores::compatible(&d, None)}),
        Err(e) => json!({"error": {"codigo": "USB_DESCRIPTORES", "mensaje": e}}),
    }
}

/// Lo mismo, preguntándole además sus frecuencias y su volumen. Solo lee: no cambia nada en el DAC
pub fn consultar(bytes: &[u8], con: &mut dyn consulta::Control) -> serde_json::Value {
    match descriptores::leer(bytes) {
        Ok(d) => {
            let c = consulta::consultar(&d, con);
            json!({"dac": d, "compatible": descriptores::compatible(&d, Some(&c)), "consulta": c})
        }
        Err(e) => json!({"error": {"codigo": "USB_DESCRIPTORES", "mensaje": e}}),
    }
}
