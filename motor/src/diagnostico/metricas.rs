//! Métricas por sesión. Todo es atómico: el callback de audio solo hace
//! `fetch_add`/`fetch_min`/`fetch_max`/`store` (sin bloqueos ni asignaciones).
//!
//! Tres tipos de dato, nunca mezclados:
//! - MEDIDO: contado directamente por el motor o leído de la API del backend.
//! - ESTIMADO: calculado a partir de datos medidos (p. ej. latencia).
//! - NO_DISPONIBLE / NO_APLICA: el backend no lo expone → null, nunca 0.

use serde::Serialize;
use std::sync::atomic::{AtomicI64, AtomicU64, Ordering::Relaxed};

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

/// Ritmo del decodificador de UNA pista (0.20.0). Las métricas de la sesión mezclan todas las
/// pistas de una cadena gapless; esto va con la pista (Abierto::ritmo) y sale en la sección «dsd».
pub struct RitmoPista {
    frames: AtomicU64,
    ns: AtomicU64,
    min: AtomicU64,
}

impl Default for RitmoPista {
    fn default() -> Self {
        Self { frames: AtomicU64::new(0), ns: AtomicU64::new(0), min: AtomicU64::new(u64::MAX) }
    }
}

impl RitmoPista {
    /// Un bloque decodificado: `ns` incluye leerlo del archivo y convertirlo
    pub fn registrar(&self, frames: u64, ns: u64) {
        self.frames.fetch_add(frames, Relaxed);
        self.ns.fetch_add(ns, Relaxed);
    }
    /// Veces tiempo real de una ventana de ~1 s de audio
    pub fn registrar_ventana(&self, rtf: f64) {
        guardar_f64(&self.min, leer_f64(&self.min).map_or(rtf, |m| m.min(rtf)));
    }
    /// Veces tiempo real de lo decodificado hasta ahora (None si aún no hay nada)
    pub fn promedio(&self, frecuencia: u64) -> Option<f64> {
        let frames = self.frames.load(Relaxed);
        if frecuencia == 0 || frames == 0 {
            return None;
        }
        factor_tiempo_real((frames as u128 * 1_000_000_000 / frecuencia as u128) as u64, self.ns.load(Relaxed))
    }
    pub fn minimo(&self) -> Option<f64> {
        leer_f64(&self.min)
    }
}

/// AtomicI64 con -1 = desconocido
fn leer_opcional(a: &AtomicI64) -> Option<u64> {
    let v = a.load(Relaxed);
    if v < 0 { None } else { Some(v as u64) }
}

/// Un dato con su procedencia (para lo que depende del backend)
#[derive(Clone, Debug, PartialEq, Serialize)]
pub struct Medicion {
    pub valor: Option<u64>,
    /// MEDIDO | NO_DISPONIBLE | NO_APLICA
    pub tipo: &'static str,
    pub fuente: &'static str,
}

/// Qué expone cada backend (para no inventar datos)
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum CapacidadBackend {
    AAudio,
    AudioTrack,
    Usb,
    Ninguno,
}

pub struct Metricas {
    // Lectura (lógica: bytes entregados por el flujo de archivo, no I/O físico)
    pub bytes_leidos: AtomicU64,
    pub ns_lectura: AtomicU64,
    pub errores_lectura: AtomicU64,
    // Decodificación
    pub paquetes: AtomicU64,
    pub paquetes_danados: AtomicU64,
    /// Muestras NaN o infinitas que trajo el archivo (se cambiaron al pasar a f64)
    pub muestras_no_finitas: AtomicU64,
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
    pub(crate) ocupacion_max: AtomicU64,
    suma_ocupacion: AtomicU64,
    muestras_ocupacion: AtomicU64,
    /// Frames que el decodificador escribió en el búfer circular
    pub frames_escritos_bufer: AtomicU64,
    /// Frames decodificados que nunca entraron al búfer (sesión detenida a medio bloque)
    pub frames_no_escritos: AtomicU64,
    /// El decodificador encontró el búfer lleno y esperó (normal: va adelantado)
    pub esperas_bufer_lleno: AtomicU64,
    pub recuperaciones: AtomicU64,
    /// Frames que el callback tiró del búfer al buscar otra posición
    pub frames_descartados_busqueda: AtomicU64,
    /// 0.23.0: frames del búfer que se volvieron a mezclar antes de oírse (crossfade al saltar): el
    /// callback se salta la versión vieja
    pub frames_rehechos: AtomicU64,
    /// 0.24.0: lo más tarde (en frames) que el callback cambió a la versión nueva de una mezcla rehecha.
    /// 0 = siempre a tiempo
    pub corte_tarde_max: AtomicU64,
    /// Frames decodificados antes de la posición pedida (búsqueda precisa)
    pub frames_recortados_busqueda: AtomicU64,
    /// Frames ya convertidos de la posición anterior que no entraron al búfer porque
    /// llegó una búsqueda mientras el decodificador esperaba espacio (búfer lleno)
    pub frames_omitidos_busqueda: AtomicU64,
    /// Decodificados por adelantado (≥ 2 s) que no llegaron a entregarse: al detener o al
    /// buscar se tiran (no es pérdida: es audio que no tocaba sonar)
    pub frames_adelanto_descartados: AtomicU64,
    // Conversión de frecuencia (o paso directo si no hay remuestreador)
    /// Frames que entraron a la etapa de conversión (frecuencia de origen)
    pub conversion_entrada: AtomicU64,
    /// Frames que salieron de la conversión (frecuencia de salida)
    pub conversion_salida: AtomicU64,
    pub ns_conversion: AtomicU64,
    /// Razón salida/entrada (f64 en bits; u64::MAX = sin remuestreador)
    razon_conversion: AtomicU64,
    /// Entrada y salida de la conversión al empezar la pista que se convierte (bloque 7:
    /// la desviación se cuenta por pista, con la razón de esa pista)
    base_conversion_entrada: AtomicU64,
    base_conversion_salida: AtomicU64,
    /// La base y la razón de antes de la última `nueva_pista_conversion`
    base_previa: std::sync::Mutex<(u64, u64, u64)>,
    /// Alguna pista pasó por la etapa de velocidad y tono: salen más o menos frames de los que entran
    /// y la desviación del remuestreo no dice nada
    pub con_tempo: std::sync::atomic::AtomicBool,
    /// Lo que costó esa etapa y los frames que entregó
    pub ns_tempo: AtomicU64,
    pub frames_tempo: AtomicU64,
    // Callback de salida (contado por el motor en cada llamada)
    pub callbacks: AtomicU64,
    pub callbacks_en_silencio: AtomicU64,
    /// Frames que el backend pidió (suma real de cada callback)
    pub frames_solicitados: AtomicU64,
    /// Frames de audio que el callback sacó del búfer (= lo que sonó)
    pub frames_consumidos: AtomicU64,
    callback_min: AtomicU64,
    callback_max: AtomicU64,
    /// El callback pidió audio y el búfer no tenía suficiente (fuera de pausa/llenado/final)
    pub subdesbordamientos_motor: AtomicU64,
    pub errores_salida: AtomicU64,
    // Backend (-1 = no disponible)
    pub subdesbordamientos_backend: AtomicI64,
    // Cierre (-1 = la sesión no ha terminado)
    pub frames_pendientes_al_final: AtomicI64,
    // General
    pub ms_inicializacion: AtomicU64,
    pub errores_recuperables: AtomicU64,
    pub errores_fatales: AtomicU64,
    // Nivel antes de convertir a entero de 32 bits (toda la sesión)
    pub muestras_saturadas: AtomicU64,
    /// Muestras a las que el limitador suave bajó la ganancia (corrección 3)
    pub muestras_limitadas: AtomicU64,
    /// Pico absoluto en f64 (bits de un f64 positivo: su orden como entero es el mismo)
    pub pico_salida_bits: AtomicU64,
    /// Suma de cuadrados (bits de un f64) y muestras, para el nivel RMS de la sesión
    pub suma_cuadrados_bits: AtomicU64,
    pub muestras_nivel: AtomicU64,
    /// Búsquedas completadas y lo que tardaron (de pedirla a volver a sonar)
    pub busquedas: AtomicU64,
    pub ms_busqueda_total: AtomicU64,
    pub ms_busqueda_max: AtomicU64,
    pub ms_busqueda_ultima: AtomicU64,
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
            paquetes: z(), paquetes_danados: z(), muestras_no_finitas: z(), errores_decodificacion: z(),
            frames_decodificados: z(), ns_decodificacion: z(), ns_max_paquete: z(),
            rtf_ventana: desconocido(), rtf_min: desconocido(), rtf_max: desconocido(),
            capacidad_frames: z(), ocupacion_frames: z(), ocupacion_max: z(),
            suma_ocupacion: z(), muestras_ocupacion: z(),
            frames_escritos_bufer: z(), frames_no_escritos: z(), esperas_bufer_lleno: z(), recuperaciones: z(),
            frames_descartados_busqueda: z(), frames_rehechos: z(), corte_tarde_max: z(), frames_recortados_busqueda: z(), frames_omitidos_busqueda: z(), frames_adelanto_descartados: z(),
            conversion_entrada: z(), conversion_salida: z(), ns_conversion: z(), razon_conversion: desconocido(),
            base_conversion_entrada: z(), base_conversion_salida: z(), base_previa: std::sync::Mutex::new((0, 0, u64::MAX)),
            con_tempo: std::sync::atomic::AtomicBool::new(false), ns_tempo: z(), frames_tempo: z(),
            callbacks: z(), callbacks_en_silencio: z(), frames_solicitados: z(), frames_consumidos: z(),
            callback_min: desconocido(), callback_max: z(),
            subdesbordamientos_motor: z(), errores_salida: z(),
            subdesbordamientos_backend: AtomicI64::new(-1),
            frames_pendientes_al_final: AtomicI64::new(-1),
            ms_inicializacion: z(), errores_recuperables: z(), errores_fatales: z(),
            muestras_saturadas: z(), muestras_limitadas: z(), pico_salida_bits: z(),
            suma_cuadrados_bits: z(), muestras_nivel: z(),
            busquedas: z(), ms_busqueda_total: z(), ms_busqueda_max: z(), ms_busqueda_ultima: z(),
        }
    }

    /// Lo medido en un bloque justo antes de convertir a 32 bits
    pub fn registrar_nivel(&self, saturadas: u64, pico: f64) {
        if saturadas > 0 {
            self.muestras_saturadas.fetch_add(saturadas, Relaxed);
        }
        if pico.is_finite() && pico > 0.0 {
            self.pico_salida_bits.fetch_max(pico.to_bits(), Relaxed);
        }
    }

    /// Energía de un bloque (suma de cuadrados de `muestras` muestras) para el RMS
    pub fn registrar_energia(&self, suma: f64, muestras: u64) {
        if muestras == 0 || !suma.is_finite() {
            return;
        }
        // Suma atómica de un f64 guardado como bits (lo mismo que hacía fetch_update, que Rust va a retirar)
        let mut actual = self.suma_cuadrados_bits.load(Relaxed);
        loop {
            let nuevo = (f64::from_bits(actual) + suma).to_bits();
            match self.suma_cuadrados_bits.compare_exchange_weak(actual, nuevo, Relaxed, Relaxed) {
                Ok(_) => break,
                Err(visto) => actual = visto,
            }
        }
        self.muestras_nivel.fetch_add(muestras, Relaxed);
    }

    /// Una búsqueda completada: `ms` desde que se pidió hasta que volvió a sonar
    pub fn registrar_busqueda(&self, ms: u64) {
        self.busquedas.fetch_add(1, Relaxed);
        self.ms_busqueda_total.fetch_add(ms, Relaxed);
        self.ms_busqueda_max.fetch_max(ms, Relaxed);
        self.ms_busqueda_ultima.store(ms, Relaxed);
    }

    /// Lo decodificado en otro hilo con sus propias métricas (el primer tramo de la pista
    /// siguiente): se suma al usarlo, para que lo decodificado siga cuadrando
    pub fn sumar_decodificacion(&self, otra: &Metricas) {
        self.paquetes.fetch_add(otra.paquetes.load(Relaxed), Relaxed);
        self.paquetes_danados.fetch_add(otra.paquetes_danados.load(Relaxed), Relaxed);
        self.muestras_no_finitas.fetch_add(otra.muestras_no_finitas.load(Relaxed), Relaxed);
        self.frames_decodificados.fetch_add(otra.frames_decodificados.load(Relaxed), Relaxed);
        self.ns_decodificacion.fetch_add(otra.ns_decodificacion.load(Relaxed), Relaxed);
        self.ns_max_paquete.fetch_max(otra.ns_max_paquete.load(Relaxed), Relaxed);
        self.recuperaciones.fetch_add(otra.recuperaciones.load(Relaxed), Relaxed);
    }

    /// La pista nueva sigue con el remuestreador de la anterior (misma razón): la desviación
    /// sigue contando desde la anterior (la cola del filtro de aquella sale en esta)
    pub fn continuar_conversion_anterior(&self) {
        if let Ok(b) = self.base_previa.lock() {
            self.base_conversion_entrada.store(b.0, Relaxed);
            self.base_conversion_salida.store(b.1, Relaxed);
            self.razon_conversion.store(b.2, Relaxed);
        }
    }

    pub fn registrar_paquete(&self, ns: u64, frames: u64) {
        self.paquetes.fetch_add(1, Relaxed);
        self.ns_decodificacion.fetch_add(ns, Relaxed);
        self.frames_decodificados.fetch_add(frames, Relaxed);
        self.ns_max_paquete.fetch_max(ns, Relaxed);
    }

    /// Una llamada del backend (tiempo real: solo atómicos). `solicitados` es el
    /// tamaño REAL de esta llamada; puede variar de una a otra.
    pub fn registrar_callback(&self, solicitados: u64, consumidos: u64) {
        self.callbacks.fetch_add(1, Relaxed);
        self.frames_solicitados.fetch_add(solicitados, Relaxed);
        self.frames_consumidos.fetch_add(consumidos, Relaxed);
        self.callback_min.fetch_min(solicitados, Relaxed);
        self.callback_max.fetch_max(solicitados, Relaxed);
        if consumidos == 0 {
            self.callbacks_en_silencio.fetch_add(1, Relaxed);
        }
    }

    /// Marca que hay remuestreador activo con esta razón (salida/entrada)
    #[cfg(test)]
    pub fn fijar_razon_conversion(&self, razon: f64) { guardar_f64(&self.razon_conversion, razon) }

    /// Empieza la conversión de otra pista (con su razón, o sin remuestreo): la desviación
    /// vuelve a contar desde aquí. Antes se calculaba con la entrada de toda la sesión y la
    /// razón de la última pista: al pasar de 48 → 384 kHz (×8) a DSD 352.8 → 384 kHz daba
    /// −491 004 622 frames.
    pub fn nueva_pista_conversion(&self, razon: Option<f64>) {
        if let Ok(mut b) = self.base_previa.lock() {
            *b = (self.base_conversion_entrada.load(Relaxed), self.base_conversion_salida.load(Relaxed), self.razon_conversion.load(Relaxed));
        }
        self.base_conversion_entrada.store(self.conversion_entrada.load(Relaxed), Relaxed);
        self.base_conversion_salida.store(self.conversion_salida.load(Relaxed), Relaxed);
        match razon {
            Some(r) => guardar_f64(&self.razon_conversion, r),
            None => self.razon_conversion.store(u64::MAX, Relaxed),
        }
    }

    /// 0.23.0: terminó un crossfade y la pista sigue sola: su desviación cuenta desde aquí. Tiene
    /// `adelantados` frames ya convertidos (contados en la entrada) que aún no salen.
    pub fn conversion_desde_aqui(&self, razon: Option<f64>, adelantados: u64) {
        self.nueva_pista_conversion(razon);
        self.base_conversion_salida.fetch_add(adelantados, Relaxed);
    }

    /// Ocupación actual (se actualiza en cada escritura; no entra al promedio)
    pub fn actualizar_ocupacion(&self, frames: u64) {
        self.ocupacion_frames.store(frames, Relaxed);
    }

    /// Muestra periódica de la ocupación (a intervalos fijos, mientras suena)
    pub fn muestrear_ocupacion(&self, frames: u64) {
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
    /// `frecuencia`: la del archivo (decodificación); `frecuencia_salida`: la que llega al
    /// búfer y a la salida (distinta si hay remuestreador)
    pub fn foto(&self, frecuencia: Option<u32>, frecuencia_salida: Option<u32>, backend: CapacidadBackend) -> FotoMetricas {
        let f = frecuencia.unwrap_or(0);
        let fs = frecuencia_salida.or(frecuencia).unwrap_or(0);
        let cap = self.capacidad_frames.load(Relaxed);
        let ocupado = self.ocupacion_frames.load(Relaxed);
        let muestras = self.muestras_ocupacion.load(Relaxed);
        let frames_dec = self.frames_decodificados.load(Relaxed);
        let ns_dec = self.ns_decodificacion.load(Relaxed);
        let ns_lec = self.ns_lectura.load(Relaxed);
        let paquetes = self.paquetes.load(Relaxed);
        let audio_ns = if f == 0 { None } else { Some((frames_dec as u128 * 1_000_000_000 / f as u128) as u64) };
        let callbacks = self.callbacks.load(Relaxed);
        let solicitados = self.frames_solicitados.load(Relaxed);
        let consumidos = self.frames_consumidos.load(Relaxed);
        let escritos_bufer = self.frames_escritos_bufer.load(Relaxed);
        let no_escritos = self.frames_no_escritos.load(Relaxed);
        let pendientes = leer_opcional(&self.frames_pendientes_al_final);
        let conv_in = self.conversion_entrada.load(Relaxed);
        let conv_out = self.conversion_salida.load(Relaxed);
        let ns_conv = self.ns_conversion.load(Relaxed);
        let razon = leer_f64(&self.razon_conversion);
        let desc_busq = self.frames_descartados_busqueda.load(Relaxed);
        let rehechos = self.frames_rehechos.load(Relaxed);
        let recort = self.frames_recortados_busqueda.load(Relaxed);
        let omit_busq = self.frames_omitidos_busqueda.load(Relaxed);
        let adelanto = self.frames_adelanto_descartados.load(Relaxed);
        let audio_salida_ns = if fs == 0 { None } else { Some((conv_out as u128 * 1_000_000_000 / fs as u128) as u64) };

        let (sub_backend, desb_backend) = match backend {
            CapacidadBackend::AAudio | CapacidadBackend::AudioTrack | CapacidadBackend::Usb => (
                Medicion {
                    valor: leer_opcional(&self.subdesbordamientos_backend),
                    tipo: if leer_opcional(&self.subdesbordamientos_backend).is_some() { "MEDIDO" } else { "NO_DISPONIBLE" },
                    fuente: match backend {
                        CapacidadBackend::AudioTrack => "AudioTrack.getUnderrunCount",
                        CapacidadBackend::Usb => "Envíos de Nepantla al DAC USB que llegaron tarde",
                        _ => "AAudioStream_getXRunCount (AAudio nativo)",
                    },
                },
                Medicion { valor: None, tipo: "NO_APLICA", fuente: "Un flujo de SALIDA solo reporta subdesbordamientos" },
            ),
            CapacidadBackend::Ninguno => (
                Medicion { valor: None, tipo: "NO_DISPONIBLE", fuente: "Sin salida abierta" },
                Medicion { valor: None, tipo: "NO_DISPONIBLE", fuente: "Sin salida abierta" },
            ),
        };

        FotoMetricas {
            lectura: FotoLectura {
                bytes_leidos: self.bytes_leidos.load(Relaxed),
                bytes_por_segundo: por_segundo(self.bytes_leidos.load(Relaxed), ns_lec),
                ms: ns_lec / 1_000_000,
                errores: self.errores_lectura.load(Relaxed),
            },
            decodificacion: FotoDecodificacion {
                paquetes,
                paquetes_danados: self.paquetes_danados.load(Relaxed),
                muestras_no_finitas: self.muestras_no_finitas.load(Relaxed),
                errores: self.errores_decodificacion.load(Relaxed),
                frames_decodificados: frames_dec,
                frames_por_segundo: por_segundo(frames_dec, ns_dec),
                ms: ns_dec / 1_000_000,
                ms_promedio_paquete: if paquetes == 0 { None } else { Some(ns_dec as f64 / paquetes as f64 / 1e6) },
                ms_max_paquete: if paquetes == 0 { None } else { Some(self.ns_max_paquete.load(Relaxed) as f64 / 1e6) },
                factor_tiempo_real_promedio: audio_ns.and_then(|a| factor_tiempo_real(a, ns_dec + ns_lec)),
                factor_tiempo_real_ventana: leer_f64(&self.rtf_ventana),
                factor_tiempo_real_min: leer_f64(&self.rtf_min),
                factor_tiempo_real_max: leer_f64(&self.rtf_max),
            },
            bufer: FotoBufer {
                capacidad_frames: cap,
                ocupado_frames: ocupado,
                libre_frames: cap.saturating_sub(ocupado),
                ocupacion_porcentaje: porcentaje(ocupado, cap),
                ocupacion_promedio_porcentaje: self.suma_ocupacion.load(Relaxed).checked_div(muestras).and_then(|p| porcentaje(p, cap)),
                ocupacion_max_porcentaje: if muestras == 0 { None } else { porcentaje(self.ocupacion_max.load(Relaxed), cap) },
                muestras_ocupacion: muestras,
                audio_ms: frames_a_ms(ocupado, fs),
                frames_escritos: escritos_bufer,
                esperas_bufer_lleno: self.esperas_bufer_lleno.load(Relaxed),
                recuperaciones: self.recuperaciones.load(Relaxed),
            },
            salida: FotoSalida {
                callbacks,
                callbacks_en_silencio: self.callbacks_en_silencio.load(Relaxed),
                frames_solicitados: solicitados,
                // El callback siempre llena todo lo que se pide (audio + silencio)
                frames_escritos: solicitados,
                frames_consumidos: consumidos,
                frames_silencio: solicitados.saturating_sub(consumidos),
                frames_por_callback_min: if callbacks == 0 { None } else { Some(self.callback_min.load(Relaxed)) },
                frames_por_callback_max: if callbacks == 0 { None } else { Some(self.callback_max.load(Relaxed)) },
                frames_por_callback_promedio: if callbacks == 0 { None } else { Some(solicitados as f64 / callbacks as f64) },
                subdesbordamientos_motor: self.subdesbordamientos_motor.load(Relaxed),
                errores: self.errores_salida.load(Relaxed),
            },
            remuestreo: FotoRemuestreo {
                activo: razon.is_some(),
                razon,
                frames_entrada: conv_in,
                frames_salida: conv_out,
                frames_entrada_pista: conv_in.saturating_sub(self.base_conversion_entrada.load(Relaxed)),
                frames_salida_pista: conv_out.saturating_sub(self.base_conversion_salida.load(Relaxed)),
                ms: ns_conv / 1_000_000,
                // Cuántas veces más rápido que el tiempo real convierte (solo si está activo)
                factor_tiempo_real: if razon.is_some() { audio_salida_ns.and_then(|a| factor_tiempo_real(a, ns_conv)) } else { None },
                // Diferencia entre lo producido y lo ideal (entrada × razón) en la pista que se
                // convierte; útil al terminarla (a media pista falta el retardo del filtro)
                desviacion_frames: razon.filter(|_| !self.con_tempo.load(Relaxed)).map(|r| {
                    let (e, s) = (conv_in.saturating_sub(self.base_conversion_entrada.load(Relaxed)), conv_out.saturating_sub(self.base_conversion_salida.load(Relaxed)));
                    s as i64 - (e as f64 * r).round() as i64
                }),
            },
            backend: FotoBackend { subdesbordamientos: sub_backend, desbordamientos: desb_backend },
            cierre: FotoCierre {
                frames_pendientes_al_final: pendientes,
                frames_no_escritos: no_escritos,
                frames_descartados: pendientes.map(|p| p + no_escritos + desc_busq + omit_busq),
                frames_descartados_busqueda: desc_busq,
                frames_omitidos_busqueda: omit_busq,
                frames_rehechos: rehechos,
                corte_tarde_max_frames: self.corte_tarde_max.load(Relaxed),
                frames_adelanto_descartados: adelanto,
                frames_recortados_busqueda: recort,
                // Búfer SPSC: todo lo escrito se consumió, se tiró al buscar o quedó pendiente
                cuadra_bufer: pendientes.map(|p| escritos_bufer == consumidos + p + desc_busq + rehechos),
                // Todo lo decodificado (menos lo recortado al buscar y el adelanto que se tiró al
                // detener o buscar) pasó por la conversión, y lo convertido entró al búfer o se
                // descartó antes
                cuadra_decodificacion: pendientes.map(|_| frames_dec == conv_in + recort + adelanto && conv_out == escritos_bufer + no_escritos + omit_busq),
            },
            general: FotoGeneral {
                ms_inicializacion: match self.ms_inicializacion.load(Relaxed) { 0 => None, n => Some(n) },
                errores_recuperables: self.errores_recuperables.load(Relaxed),
                errores_fatales: self.errores_fatales.load(Relaxed),
            },
            busquedas: {
                let n = self.busquedas.load(Relaxed);
                FotoBusquedas {
                    cantidad: n,
                    ms_ultima: (n > 0).then(|| self.ms_busqueda_ultima.load(Relaxed)),
                    ms_max: (n > 0).then(|| self.ms_busqueda_max.load(Relaxed)),
                    ms_promedio: self.ms_busqueda_total.load(Relaxed).checked_div(n),
                }
            },
            nivel: {
                let pico = f64::from_bits(self.pico_salida_bits.load(Relaxed));
                FotoNivel {
                    muestras_saturadas: self.muestras_saturadas.load(Relaxed),
                    muestras_limitadas: self.muestras_limitadas.load(Relaxed),
                    pico: if pico > 0.0 { Some(pico) } else { None },
                    pico_dbfs: a_dbfs(pico),
                    rms_dbfs: rms_dbfs(f64::from_bits(self.suma_cuadrados_bits.load(Relaxed)), self.muestras_nivel.load(Relaxed)),
                }
            },
        }
    }
}

#[derive(Clone, Debug, Serialize)]
pub struct FotoMetricas {
    pub lectura: FotoLectura,
    pub decodificacion: FotoDecodificacion,
    pub bufer: FotoBufer,
    pub salida: FotoSalida,
    pub remuestreo: FotoRemuestreo,
    pub backend: FotoBackend,
    pub cierre: FotoCierre,
    pub general: FotoGeneral,
    pub nivel: FotoNivel,
    pub busquedas: FotoBusquedas,
}

/// Búsquedas de la sesión: de pedirla a volver a sonar (fundido, vaciado, decodificar
/// desde la posición nueva, rellenar el búfer). Bloque 7, punto 1.
#[derive(Clone, Debug, Serialize)]
pub struct FotoBusquedas {
    pub cantidad: u64,
    pub ms_ultima: Option<u64>,
    pub ms_max: Option<u64>,
    pub ms_promedio: Option<u64>,
}

/// Nivel justo antes de convertir a entero de 32 bits (después de SoXR y del margen si hay
/// remuestreo). Toda la sesión; lo de la pista que suena va en `remuestreo`.
#[derive(Clone, Debug, Serialize)]
pub struct FotoNivel {
    pub muestras_saturadas: u64,
    /// Muestras que bajó el limitador suave (no se recortaron)
    pub muestras_limitadas: u64,
    /// Pico absoluto (1.0 = escala completa); null si aún no hay audio
    pub pico: Option<f64>,
    pub pico_dbfs: Option<f64>,
    /// Nivel RMS (10·log10 de la media de los cuadrados; un seno a escala completa da −3.01)
    pub rms_dbfs: Option<f64>,
}

/// Nivel RMS en dBFS a partir de la suma de cuadrados; None sin audio o en silencio
pub fn rms_dbfs(suma: f64, muestras: u64) -> Option<f64> {
    if muestras == 0 || suma.is_nan() || suma <= 0.0 { None } else { Some(10.0 * (suma / muestras as f64).log10()) }
}

/// 20·log10(pico); None si no hay pico (silencio o sin audio todavía)
pub fn a_dbfs(pico: f64) -> Option<f64> {
    if pico.is_finite() && pico > 0.0 { Some(20.0 * pico.log10()) } else { None }
}

#[derive(Clone, Debug, Serialize)]
pub struct FotoLectura {
    pub bytes_leidos: u64,
    pub bytes_por_segundo: Option<f64>,
    pub ms: u64,
    pub errores: u64,
}

#[derive(Clone, Debug, Serialize)]
pub struct FotoDecodificacion {
    pub paquetes: u64,
    pub paquetes_danados: u64,
    pub muestras_no_finitas: u64,
    pub errores: u64,
    pub frames_decodificados: u64,
    pub frames_por_segundo: Option<f64>,
    pub ms: u64,
    pub ms_promedio_paquete: Option<f64>,
    pub ms_max_paquete: Option<f64>,
    pub factor_tiempo_real_promedio: Option<f64>,
    pub factor_tiempo_real_ventana: Option<f64>,
    pub factor_tiempo_real_min: Option<f64>,
    pub factor_tiempo_real_max: Option<f64>,
}

#[derive(Clone, Debug, Serialize)]
pub struct FotoBufer {
    pub capacidad_frames: u64,
    pub ocupado_frames: u64,
    pub libre_frames: u64,
    pub ocupacion_porcentaje: Option<f64>,
    /// Promedio de muestras tomadas cada 250 ms mientras suena
    pub ocupacion_promedio_porcentaje: Option<f64>,
    pub ocupacion_max_porcentaje: Option<f64>,
    pub muestras_ocupacion: u64,
    pub audio_ms: Option<u64>,
    pub frames_escritos: u64,
    pub esperas_bufer_lleno: u64,
    pub recuperaciones: u64,
}

impl FotoBufer {
    /// La misma foto con lo que queda por oír en este momento
    pub fn con_ocupacion(mut self, frames: u64, frecuencia_salida: Option<u32>) -> Self {
        self.ocupado_frames = frames.min(self.capacidad_frames);
        self.libre_frames = self.capacidad_frames - self.ocupado_frames;
        self.ocupacion_porcentaje = porcentaje(self.ocupado_frames, self.capacidad_frames);
        self.audio_ms = frames_a_ms(self.ocupado_frames, frecuencia_salida.unwrap_or(0));
        self
    }
}

#[derive(Clone, Debug, Serialize)]
pub struct FotoSalida {
    pub callbacks: u64,
    pub callbacks_en_silencio: u64,
    pub frames_solicitados: u64,
    pub frames_escritos: u64,
    pub frames_consumidos: u64,
    pub frames_silencio: u64,
    pub frames_por_callback_min: Option<u64>,
    pub frames_por_callback_max: Option<u64>,
    pub frames_por_callback_promedio: Option<f64>,
    pub subdesbordamientos_motor: u64,
    pub errores: u64,
}

#[derive(Clone, Debug, Serialize)]
pub struct FotoRemuestreo {
    pub activo: bool,
    pub razon: Option<f64>,
    /// Toda la sesión
    pub frames_entrada: u64,
    pub frames_salida: u64,
    /// La pista que se convierte (desde que entró al decodificador)
    pub frames_entrada_pista: u64,
    pub frames_salida_pista: u64,
    pub ms: u64,
    pub factor_tiempo_real: Option<f64>,
    /// Por pista (bloque 7)
    pub desviacion_frames: Option<i64>,
}

#[derive(Clone, Debug, Serialize)]
pub struct FotoBackend {
    pub subdesbordamientos: Medicion,
    pub desbordamientos: Medicion,
}

#[derive(Clone, Debug, Serialize)]
pub struct FotoCierre {
    /// Frames que quedaron en el búfer al cerrar la salida (null: aún no termina)
    pub frames_pendientes_al_final: Option<u64>,
    pub frames_no_escritos: u64,
    pub frames_descartados: Option<u64>,
    pub frames_descartados_busqueda: u64,
    pub frames_recortados_busqueda: u64,
    pub frames_omitidos_busqueda: u64,
    /// 0.23.0: vueltos a mezclar antes de oírse (crossfade al saltar)
    pub frames_rehechos: u64,
    /// Lo más tarde que se oyó una mezcla rehecha (0 = a tiempo)
    pub corte_tarde_max_frames: u64,
    /// Decodificados por adelantado que se tiraron al detener o buscar (no llegaron a convertirse)
    pub frames_adelanto_descartados: u64,
    pub cuadra_bufer: Option<bool>,
    pub cuadra_decodificacion: Option<bool>,
}

#[derive(Clone, Debug, Serialize)]
pub struct FotoGeneral {
    pub ms_inicializacion: Option<u64>,
    pub errores_recuperables: u64,
    pub errores_fatales: u64,
}

#[cfg(test)]
mod pruebas {
    use super::*;

    fn foto(m: &Metricas) -> FotoMetricas { m.foto(Some(48_000), None, CapacidadBackend::AAudio) }

    #[test]
    fn nivel_acumula_saturadas_y_guarda_el_pico_maximo() {
        let m = Metricas::nuevas();
        assert_eq!(foto(&m).nivel.pico, None);
        assert_eq!(foto(&m).nivel.pico_dbfs, None);
        m.registrar_nivel(0, 0.5);
        m.registrar_nivel(3, 1.1);
        m.registrar_nivel(2, 0.9);
        let n = foto(&m).nivel;
        assert_eq!(n.muestras_saturadas, 5);
        assert_eq!(n.pico, Some(1.1));
        assert!((n.pico_dbfs.unwrap() - 0.8279).abs() < 1e-3);
        assert!((a_dbfs(0.5).unwrap() + 6.0206).abs() < 1e-3);
    }

    #[test]
    fn calculos_basicos() {
        assert_eq!(frames_a_ms(44_100, 44_100), Some(1000));
        assert_eq!(frames_a_ms(10, 0), None);
        assert_eq!(porcentaje(50, 200), Some(25.0));
        assert_eq!(porcentaje(300, 200), Some(100.0));
        assert_eq!(porcentaje(1, 0), None);
        assert_eq!(por_segundo(1000, 500_000_000), Some(2000.0));
        assert_eq!(factor_tiempo_real(10_000_000_000, 100_000_000), Some(100.0));
        assert_eq!(factor_tiempo_real(1, 0), None);
    }

    #[test]
    fn callbacks_de_tamano_variable_y_promedio_real() {
        // El tamaño del callback cambia de una llamada a otra
        let m = Metricas::nuevas();
        for s in [192u64, 2004, 960, 192, 1152] {
            m.registrar_callback(s, s);
        }
        let f = foto(&m).salida;
        assert_eq!(f.callbacks, 5);
        assert_eq!(f.frames_solicitados, 4500);
        assert_eq!(f.frames_por_callback_min, Some(192));
        assert_eq!(f.frames_por_callback_max, Some(2004));
        assert_eq!(f.frames_por_callback_promedio, Some(900.0)); // no 2004 (el último o el mayor)
        // callbacks × promedio = solicitados (siempre cuadra)
        assert_eq!(f.callbacks as f64 * f.frames_por_callback_promedio.unwrap(), f.frames_solicitados as f64);
    }

    #[test]
    fn solicitados_escritos_y_consumidos_son_independientes() {
        let m = Metricas::nuevas();
        m.registrar_callback(256, 0); // llenando búfer: silencio
        m.registrar_callback(256, 256);
        m.registrar_callback(256, 100); // faltó audio
        let f = foto(&m).salida;
        assert_eq!(f.frames_solicitados, 768);
        assert_eq!(f.frames_escritos, 768);
        assert_eq!(f.frames_consumidos, 356);
        assert_eq!(f.frames_silencio, 412);
        assert_eq!(f.callbacks_en_silencio, 1);
    }

    #[test]
    fn datos_no_disponibles_son_null() {
        let m = Metricas::nuevas();
        let f = m.foto(None, None, CapacidadBackend::Ninguno);
        assert!(f.decodificacion.frames_por_segundo.is_none());
        assert!(f.decodificacion.factor_tiempo_real_min.is_none());
        assert!(f.salida.frames_por_callback_promedio.is_none());
        assert!(f.salida.frames_por_callback_min.is_none());
        assert!(f.bufer.ocupacion_promedio_porcentaje.is_none());
        assert!(f.general.ms_inicializacion.is_none());
        assert!(f.cierre.frames_pendientes_al_final.is_none());
        assert_eq!(f.backend.subdesbordamientos.valor, None);
        assert_eq!(f.backend.subdesbordamientos.tipo, "NO_DISPONIBLE");
        let json = serde_json::to_value(&f).unwrap();
        assert!(json["backend"]["subdesbordamientos"]["valor"].is_null());
    }

    #[test]
    fn aaudio_reporta_su_propio_contador() {
        let m = Metricas::nuevas();
        assert_eq!(foto(&m).backend.subdesbordamientos.tipo, "NO_DISPONIBLE");
        m.subdesbordamientos_backend.store(3, Relaxed);
        m.subdesbordamientos_motor.fetch_add(1, Relaxed);
        let f = foto(&m);
        assert_eq!(f.backend.subdesbordamientos.valor, Some(3));
        assert_eq!(f.backend.subdesbordamientos.tipo, "MEDIDO");
        assert_eq!(f.salida.subdesbordamientos_motor, 1); // no se mezclan
        assert_eq!(f.backend.desbordamientos.tipo, "NO_APLICA");
    }

    #[test]
    fn producidos_frente_a_consumidos_y_cierre_con_pendientes() {
        let m = Metricas::nuevas();
        m.registrar_paquete(1000, 10_000);
        m.conversion_entrada.fetch_add(10_000, Relaxed);
        m.conversion_salida.fetch_add(10_000, Relaxed);
        m.frames_escritos_bufer.fetch_add(9_000, Relaxed);
        m.frames_no_escritos.fetch_add(1_000, Relaxed); // se detuvo a medio bloque
        m.registrar_callback(6_000, 6_000);
        // Aún no termina: el cierre es desconocido
        assert!(foto(&m).cierre.cuadra_bufer.is_none());
        m.frames_pendientes_al_final.store(3_000, Relaxed);
        let c = foto(&m).cierre;
        assert_eq!(c.frames_pendientes_al_final, Some(3_000));
        assert_eq!(c.frames_descartados, Some(4_000));
        assert_eq!(c.cuadra_bufer, Some(true));
        assert_eq!(c.cuadra_decodificacion, Some(true));
    }

    #[test]
    fn detecta_contadores_que_no_cuadran() {
        let m = Metricas::nuevas();
        m.frames_escritos_bufer.fetch_add(100, Relaxed);
        m.registrar_callback(50, 50);
        m.frames_pendientes_al_final.store(10, Relaxed); // faltan 40
        assert_eq!(foto(&m).cierre.cuadra_bufer, Some(false));
    }

    #[test]
    fn rtf_y_ocupacion_por_muestras() {
        let m = Metricas::nuevas();
        m.registrar_ventana_rtf(40.0);
        m.registrar_ventana_rtf(10.0);
        m.registrar_ventana_rtf(80.0);
        m.capacidad_frames.store(48_000, Relaxed);
        m.actualizar_ocupacion(48_000); // no entra al promedio
        m.muestrear_ocupacion(24_000);
        m.muestrear_ocupacion(12_000);
        let f = foto(&m);
        assert_eq!(f.decodificacion.factor_tiempo_real_min, Some(10.0));
        assert_eq!(f.decodificacion.factor_tiempo_real_max, Some(80.0));
        assert_eq!(f.bufer.ocupacion_porcentaje, Some(100.0));
        assert_eq!(f.bufer.ocupacion_promedio_porcentaje, Some(37.5));
        assert_eq!(f.bufer.ocupacion_max_porcentaje, Some(50.0));
        assert_eq!(f.bufer.muestras_ocupacion, 2);
    }

    #[test]
    fn remuestreo_cuadra_con_frecuencias_distintas() {
        // 44.1 kHz → 48 kHz: 44100 frames decodificados se vuelven 48000 en el búfer
        let m = Metricas::nuevas();
        m.fijar_razon_conversion(48_000.0 / 44_100.0);
        m.registrar_paquete(1_000, 44_100);
        m.conversion_entrada.fetch_add(44_100, Relaxed);
        m.conversion_salida.fetch_add(48_000, Relaxed);
        m.ns_conversion.fetch_add(10_000_000, Relaxed); // 10 ms para 1 s de audio
        m.frames_escritos_bufer.fetch_add(48_000, Relaxed);
        m.registrar_callback(48_000, 48_000);
        m.frames_pendientes_al_final.store(0, Relaxed);
        let f = m.foto(Some(44_100), Some(48_000), CapacidadBackend::AAudio);
        assert!(f.remuestreo.activo);
        assert_eq!(f.remuestreo.desviacion_frames, Some(0));
        assert_eq!(f.remuestreo.factor_tiempo_real, Some(100.0));
        assert_eq!(f.cierre.cuadra_decodificacion, Some(true));
        assert_eq!(f.cierre.cuadra_bufer, Some(true));
        // Sin remuestreador no hay razón ni factor
        let sin = Metricas::nuevas().foto(Some(48_000), None, CapacidadBackend::AAudio);
        assert!(!sin.remuestreo.activo);
        assert!(sin.remuestreo.factor_tiempo_real.is_none());
    }

    /// Bloque 7, punto 7: la desviación se cuenta por pista. Antes, al pasar de 48 → 384 kHz
    /// a 352.8 → 384 kHz, toda la entrada de la sesión se multiplicaba por la razón nueva.
    #[test]
    fn la_desviacion_se_reinicia_en_cada_pista() {
        let m = Metricas::nuevas();
        // Pista 1: 48 → 384 kHz, 10 s
        m.nueva_pista_conversion(Some(8.0));
        m.conversion_entrada.fetch_add(480_000, Relaxed);
        m.conversion_salida.fetch_add(3_840_000, Relaxed);
        assert_eq!(m.foto(None, None, CapacidadBackend::AAudio).remuestreo.desviacion_frames, Some(0));
        // Pista 2: DSD → 352.8 → 384 kHz, 10 s, con 37 frames de menos (retardo)
        m.nueva_pista_conversion(Some(384_000.0 / 352_800.0));
        m.conversion_entrada.fetch_add(3_528_000, Relaxed);
        m.conversion_salida.fetch_add(3_840_000 - 37, Relaxed);
        let f = m.foto(None, None, CapacidadBackend::AAudio).remuestreo;
        assert_eq!(f.desviacion_frames, Some(-37), "por pista, no −28 millones");
        assert_eq!(f.frames_entrada_pista, 3_528_000);
        assert_eq!(f.frames_entrada, 4_008_000, "el total de la sesión sigue");
        // Pista 3 sin remuestreo: no hay desviación que medir
        m.nueva_pista_conversion(None);
        m.conversion_entrada.fetch_add(1000, Relaxed);
        m.conversion_salida.fetch_add(1000, Relaxed);
        let f = m.foto(None, None, CapacidadBackend::AAudio).remuestreo;
        assert!(!f.activo);
        assert_eq!(f.desviacion_frames, None);
    }
}
