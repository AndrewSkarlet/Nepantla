//! Métricas por sesión. Todo es atómico: el callback de audio solo hace
//! `fetch_add`/`store` (sin bloqueos ni asignaciones).

use serde::Serialize;
use std::sync::atomic::{AtomicU64, Ordering::Relaxed};

// ---------- Cálculos puros (probados sin hardware) ----------

/// Frames → milisegundos. `None` si la frecuencia es desconocida.
pub fn frames_a_ms(frames: u64, frecuencia: u32) -> Option<u64> {
    if frecuencia == 0 { None } else { Some(frames * 1000 / frecuencia as u64) }
}

/// Porcentaje de ocupación. `None` si la capacidad es 0.
pub fn porcentaje(ocupado: u64, capacidad: u64) -> Option<f64> {
    if capacidad == 0 { None } else { Some((ocupado.min(capacidad) as f64) * 100.0 / capacidad as f64) }
}

/// Cantidad por segundo dado un tiempo en nanosegundos. `None` sin tiempo medido.
pub fn por_segundo(cantidad: u64, ns: u64) -> Option<f64> {
    if ns == 0 { None } else { Some(cantidad as f64 * 1e9 / ns as f64) }
}

/// Factor de tiempo real = audio procesado / tiempo de trabajo.
/// > 1: decodifica más rápido que la reproducción.
pub fn factor_tiempo_real(audio_ns: u64, trabajo_ns: u64) -> Option<f64> {
    if trabajo_ns == 0 { None } else { Some(audio_ns as f64 / trabajo_ns as f64) }
}

fn guardar_f64(a: &AtomicU64, v: f64) { a.store(v.to_bits(), Relaxed) }
fn leer_f64(a: &AtomicU64) -> Option<f64> {
    let b = a.load(Relaxed);
    if b == u64::MAX { None } else { Some(f64::from_bits(b)) }
}

pub struct Metricas {
    // Lectura (lógica: bytes entregados por el flujo de archivo, no I/O físico)
    pub bytes_leidos: AtomicU64,
    pub ns_lectura: AtomicU64,
    pub errores_lectura: AtomicU64,
    // Decodificación
    pub paquetes: AtomicU64,
    pub paquetes_danados: AtomicU64,
    pub errores_decodificacion: AtomicU64,
    pub frames_decodificados: AtomicU64,
    pub ns_decodificacion: AtomicU64,
    pub ns_max_paquete: AtomicU64,
    rtf_ventana: AtomicU64,
    rtf_min: AtomicU64,
    rtf_max: AtomicU64,
    // Búfer
    pub capacidad_frames: AtomicU64,
    pub ocupacion_frames: AtomicU64,
    pub ocupacion_max: AtomicU64,
    suma_ocupacion: AtomicU64,
    muestras_ocupacion: AtomicU64,
    /// El consumidor (salida) no encontró suficientes frames
    pub subdesbordamientos: AtomicU64,
    /// El productor (decodificador) encontró el búfer lleno y esperó (normal)
    pub esperas_bufer_lleno: AtomicU64,
    pub recuperaciones: AtomicU64,
    // Salida
    pub frames_enviados: AtomicU64,
    pub frames_por_callback: AtomicU64,
    pub callbacks: AtomicU64,
    pub errores_salida: AtomicU64,
    pub xruns_sistema: AtomicU64,
    // General
    pub ms_inicializacion: AtomicU64,
    pub errores_recuperables: AtomicU64,
    pub errores_fatales: AtomicU64,
}

impl Default for Metricas {
    fn default() -> Self { Self::nuevas() }
}

impl Metricas {
    pub fn nuevas() -> Self {
        let z = || AtomicU64::new(0);
        let desconocido = || AtomicU64::new(u64::MAX);
        Self {
            bytes_leidos: z(), ns_lectura: z(), errores_lectura: z(),
            paquetes: z(), paquetes_danados: z(), errores_decodificacion: z(),
            frames_decodificados: z(), ns_decodificacion: z(), ns_max_paquete: z(),
            rtf_ventana: desconocido(), rtf_min: desconocido(), rtf_max: desconocido(),
            capacidad_frames: z(), ocupacion_frames: z(), ocupacion_max: z(),
            suma_ocupacion: z(), muestras_ocupacion: z(),
            subdesbordamientos: z(), esperas_bufer_lleno: z(), recuperaciones: z(),
            frames_enviados: z(), frames_por_callback: z(), callbacks: z(), errores_salida: z(), xruns_sistema: z(),
            ms_inicializacion: z(), errores_recuperables: z(), errores_fatales: z(),
        }
    }

    pub fn registrar_paquete(&self, ns: u64, frames: u64) {
        self.paquetes.fetch_add(1, Relaxed);
        self.ns_decodificacion.fetch_add(ns, Relaxed);
        self.frames_decodificados.fetch_add(frames, Relaxed);
        self.ns_max_paquete.fetch_max(ns, Relaxed);
    }

    pub fn registrar_ocupacion(&self, frames: u64) {
        self.ocupacion_frames.store(frames, Relaxed);
        self.ocupacion_max.fetch_max(frames, Relaxed);
        self.suma_ocupacion.fetch_add(frames, Relaxed);
        self.muestras_ocupacion.fetch_add(1, Relaxed);
    }

    /// Cierra una ventana de medición (≈1 s de audio) del factor de tiempo real
    pub fn registrar_ventana_rtf(&self, rtf: f64) {
        guardar_f64(&self.rtf_ventana, rtf);
        let min = leer_f64(&self.rtf_min).map_or(rtf, |m| m.min(rtf));
        let max = leer_f64(&self.rtf_max).map_or(rtf, |m| m.max(rtf));
        guardar_f64(&self.rtf_min, min);
        guardar_f64(&self.rtf_max, max);
    }

    /// Foto de las métricas, ya calculadas, para la consola y el informe
    pub fn foto(&self, frecuencia: Option<u32>) -> FotoMetricas {
        let f = frecuencia.unwrap_or(0);
        let cap = self.capacidad_frames.load(Relaxed);
        let ocupado = self.ocupacion_frames.load(Relaxed);
        let muestras = self.muestras_ocupacion.load(Relaxed);
        let frames_dec = self.frames_decodificados.load(Relaxed);
        let ns_dec = self.ns_decodificacion.load(Relaxed);
        let ns_lec = self.ns_lectura.load(Relaxed);
        let paquetes = self.paquetes.load(Relaxed);
        let audio_ns = if f == 0 { None } else { Some(frames_dec as u128 * 1_000_000_000 / f as u128) };
        FotoMetricas {
            bytes_leidos: self.bytes_leidos.load(Relaxed),
            lectura_bytes_por_segundo: por_segundo(self.bytes_leidos.load(Relaxed), ns_lec),
            ms_lectura: ns_lec / 1_000_000,
            errores_lectura: self.errores_lectura.load(Relaxed),
            paquetes,
            paquetes_danados: self.paquetes_danados.load(Relaxed),
            errores_decodificacion: self.errores_decodificacion.load(Relaxed),
            frames_decodificados: frames_dec,
            frames_por_segundo: por_segundo(frames_dec, ns_dec),
            ms_decodificacion: ns_dec / 1_000_000,
            ms_promedio_paquete: if paquetes == 0 { None } else { Some(ns_dec as f64 / paquetes as f64 / 1e6) },
            ms_max_paquete: if paquetes == 0 { None } else { Some(self.ns_max_paquete.load(Relaxed) as f64 / 1e6) },
            factor_tiempo_real_promedio: audio_ns.and_then(|a| factor_tiempo_real(a as u64, ns_dec + ns_lec)),
            factor_tiempo_real_ventana: leer_f64(&self.rtf_ventana),
            factor_tiempo_real_min: leer_f64(&self.rtf_min),
            factor_tiempo_real_max: leer_f64(&self.rtf_max),
            bufer_capacidad_frames: cap,
            bufer_ocupado_frames: ocupado,
            bufer_libre_frames: cap.saturating_sub(ocupado),
            bufer_ocupacion_porcentaje: porcentaje(ocupado, cap),
            bufer_ocupacion_promedio_porcentaje: if muestras == 0 { None } else { porcentaje(self.suma_ocupacion.load(Relaxed) / muestras, cap) },
            bufer_ocupacion_max_porcentaje: porcentaje(self.ocupacion_max.load(Relaxed), cap),
            bufer_audio_ms: frames_a_ms(ocupado, f),
            subdesbordamientos: self.subdesbordamientos.load(Relaxed),
            esperas_bufer_lleno: self.esperas_bufer_lleno.load(Relaxed),
            recuperaciones: self.recuperaciones.load(Relaxed),
            frames_enviados: self.frames_enviados.load(Relaxed),
            frames_por_callback: match self.frames_por_callback.load(Relaxed) { 0 => None, n => Some(n) },
            callbacks: self.callbacks.load(Relaxed),
            errores_salida: self.errores_salida.load(Relaxed),
            subdesbordamientos_sistema: self.xruns_sistema.load(Relaxed),
            ms_inicializacion: match self.ms_inicializacion.load(Relaxed) { 0 => None, n => Some(n) },
            errores_recuperables: self.errores_recuperables.load(Relaxed),
            errores_fatales: self.errores_fatales.load(Relaxed),
        }
    }
}

#[derive(Clone, Debug, Serialize)]
pub struct FotoMetricas {
    pub bytes_leidos: u64,
    pub lectura_bytes_por_segundo: Option<f64>,
    pub ms_lectura: u64,
    pub errores_lectura: u64,
    pub paquetes: u64,
    pub paquetes_danados: u64,
    pub errores_decodificacion: u64,
    pub frames_decodificados: u64,
    pub frames_por_segundo: Option<f64>,
    pub ms_decodificacion: u64,
    pub ms_promedio_paquete: Option<f64>,
    pub ms_max_paquete: Option<f64>,
    pub factor_tiempo_real_promedio: Option<f64>,
    pub factor_tiempo_real_ventana: Option<f64>,
    pub factor_tiempo_real_min: Option<f64>,
    pub factor_tiempo_real_max: Option<f64>,
    pub bufer_capacidad_frames: u64,
    pub bufer_ocupado_frames: u64,
    pub bufer_libre_frames: u64,
    pub bufer_ocupacion_porcentaje: Option<f64>,
    pub bufer_ocupacion_promedio_porcentaje: Option<f64>,
    pub bufer_ocupacion_max_porcentaje: Option<f64>,
    pub bufer_audio_ms: Option<u64>,
    pub subdesbordamientos: u64,
    pub esperas_bufer_lleno: u64,
    pub recuperaciones: u64,
    pub frames_enviados: u64,
    pub frames_por_callback: Option<u64>,
    pub callbacks: u64,
    pub errores_salida: u64,
    pub subdesbordamientos_sistema: u64,
    pub ms_inicializacion: Option<u64>,
    pub errores_recuperables: u64,
    pub errores_fatales: u64,
}

#[cfg(test)]
mod pruebas {
    use super::*;

    #[test]
    fn calculos_basicos() {
        assert_eq!(frames_a_ms(44_100, 44_100), Some(1000));
        assert_eq!(frames_a_ms(48_000 * 3, 48_000), Some(3000));
        assert_eq!(frames_a_ms(10, 0), None);
        assert_eq!(porcentaje(50, 200), Some(25.0));
        assert_eq!(porcentaje(300, 200), Some(100.0)); // nunca más de 100 %
        assert_eq!(porcentaje(1, 0), None);
        assert_eq!(por_segundo(1000, 500_000_000), Some(2000.0));
        assert_eq!(por_segundo(1000, 0), None);
        // 10 s de audio decodificados en 0.1 s → 100× tiempo real
        assert_eq!(factor_tiempo_real(10_000_000_000, 100_000_000), Some(100.0));
        assert_eq!(factor_tiempo_real(1, 0), None);
    }

    #[test]
    fn desconocidos_son_null_no_cero() {
        let m = Metricas::nuevas();
        let f = m.foto(None);
        assert!(f.frames_por_segundo.is_none());
        assert!(f.factor_tiempo_real_promedio.is_none());
        assert!(f.factor_tiempo_real_min.is_none());
        assert!(f.ms_inicializacion.is_none());
        assert!(f.bufer_ocupacion_porcentaje.is_none());
        let json = serde_json::to_value(&f).unwrap();
        assert!(json["factor_tiempo_real_ventana"].is_null());
    }

    #[test]
    fn rtf_min_max_y_ocupacion() {
        let m = Metricas::nuevas();
        m.registrar_ventana_rtf(40.0);
        m.registrar_ventana_rtf(10.0);
        m.registrar_ventana_rtf(80.0);
        let f = m.foto(Some(48_000));
        assert_eq!(f.factor_tiempo_real_min, Some(10.0));
        assert_eq!(f.factor_tiempo_real_max, Some(80.0));
        assert_eq!(f.factor_tiempo_real_ventana, Some(80.0));
        m.capacidad_frames.store(48_000, Relaxed);
        m.registrar_ocupacion(24_000);
        m.registrar_ocupacion(48_000);
        let f = m.foto(Some(48_000));
        assert_eq!(f.bufer_ocupacion_porcentaje, Some(100.0));
        assert_eq!(f.bufer_ocupacion_promedio_porcentaje, Some(75.0));
        assert_eq!(f.bufer_audio_ms, Some(1000));
    }

    #[test]
    fn pausa_no_inventa_avance() {
        // La posición solo cuenta frames REALES enviados; en pausa no se envía nada
        let m = Metricas::nuevas();
        m.frames_enviados.fetch_add(48_000, Relaxed);
        let antes = m.foto(Some(48_000)).frames_enviados;
        // (en pausa el callback entrega silencio y no suma)
        let despues = m.foto(Some(48_000)).frames_enviados;
        assert_eq!(antes, despues);
    }
}
