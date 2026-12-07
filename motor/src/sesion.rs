//! Una sesión = una reproducción, de abrir el archivo hasta que termina.
//! El hilo de la sesión decodifica, llena el búfer, vigila los contadores del
//! callback y los convierte en eventos (el callback nunca registra nada).

use std::sync::atomic::{AtomicBool, AtomicU64, AtomicU8, Ordering::Relaxed};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use ringbuf::traits::{Observer, Producer, Split};
use ringbuf::HeapRb;
use serde::Serialize;
use serde_json::json;

use crate::contratos::*;
use crate::decodificador::{self, FinDecodificacion, LectorContado};
use crate::diagnostico::eventos::{codigo, registro, Modulo, Nivel};
use crate::diagnostico::informe::{self, InformeMotor, SeccionDecodificador, SeccionDsp};
use crate::diagnostico::metricas::{frames_a_ms, CapacidadBackend, Metricas};
use crate::salida::{Backend, Compartido};

pub static SIGUIENTE_SESION: AtomicU64 = AtomicU64::new(1);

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
}

pub struct Sesion {
    pub id: u64,
    pub backend: Backend,
    pub exclusivo: bool,
    pub inicio: Instant,
    pub fin_ms: AtomicU64,
    pub estado: AtomicU8,
    pub parar: AtomicBool,
    pub compartido: Arc<Compartido>,
    pub metricas: Arc<Metricas>,
    pub datos: Mutex<Datos>,
    pub frecuencia: AtomicU64,
}

impl Sesion {
    pub fn nueva(backend: Backend, exclusivo: bool) -> Arc<Self> {
        let metricas = Arc::new(Metricas::nuevas());
        Arc::new(Self {
            id: SIGUIENTE_SESION.fetch_add(1, Relaxed),
            backend,
            exclusivo,
            inicio: Instant::now(),
            fin_ms: AtomicU64::new(0),
            estado: AtomicU8::new(EstadoPipeline::Inactivo as u8),
            parar: AtomicBool::new(false),
            compartido: Arc::new(Compartido::nuevo(metricas.clone())),
            metricas,
            datos: Mutex::new(Datos::default()),
            frecuencia: AtomicU64::new(0),
        })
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

    pub fn evento(&self, modulo: Modulo, nivel: Nivel, codigo: &'static str, texto: impl Into<String>, datos: Option<serde_json::Value>) {
        registro().emitir(self.id, modulo, nivel, codigo, texto, datos);
    }

    fn con_datos<T>(&self, f: impl FnOnce(&mut Datos) -> T) -> Option<T> {
        self.datos.lock().ok().map(|mut d| f(&mut d))
    }

    fn fallar(&self, error: ErrorMotor) {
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

    pub fn posicion_ms(&self) -> u64 {
        let f = self.frecuencia.load(Relaxed) as u32;
        frames_a_ms(self.metricas.frames_consumidos.load(Relaxed), f).unwrap_or(0)
    }

    /// Qué puede reportar la salida de esta sesión (Ninguno si no llegó a abrirse)
    fn capacidad(&self) -> CapacidadBackend {
        let abierta = self.con_datos(|d| d.salida.is_some()).unwrap_or(false);
        match (abierta, self.backend) {
            (false, _) => CapacidadBackend::Ninguno,
            (true, Backend::AAudio) => CapacidadBackend::AAudio,
            (true, Backend::Cpal) => CapacidadBackend::Cpal,
        }
    }

    pub fn duracion_ms(&self) -> Option<u64> {
        self.con_datos(|d| d.origen.as_ref().and_then(|o| o.duracion_ms)).flatten()
    }

    /// Foto rápida para la consola (se pide varias veces por segundo)
    pub fn foto(&self) -> serde_json::Value {
        let f = self.frecuencia.load(Relaxed) as u32;
        let (origen, pcm, salida, conversiones, motivo) = self
            .con_datos(|d| (d.origen.clone(), d.pcm.clone(), d.salida.clone(), d.conversiones.clone(), d.motivo.clone()))
            .unwrap_or_default();
        json!({
            "sesion": self.id,
            "backend": self.backend,
            "exclusivo_pedido": self.exclusivo,
            "estado": self.estado(),
            "motivo": motivo,
            "posicion_ms": self.posicion_ms(),
            "duracion_ms": origen.as_ref().and_then(|o| o.duracion_ms),
            "tiempo_sesion_ms": self.inicio.elapsed().as_millis() as u64,
            "origen": origen,
            "pcm": pcm,
            "conversiones": conversiones,
            "dsp": SeccionDsp::no_implementado(),
            "salida": salida,
            "metricas": self.metricas.foto(if f == 0 { None } else { Some(f) }, self.capacidad()),
        })
    }

    pub fn informe(&self) -> InformeMotor {
        let f = self.frecuencia.load(Relaxed) as u32;
        let d = self.datos.lock().ok();
        let (origen, pcm, salida, conversiones, errores, extra, motivo) = match d {
            Some(d) => (d.origen.clone(), d.pcm.clone(), d.salida.clone(), d.conversiones.clone(), d.errores.clone(), d.limitaciones_extra.clone(), d.motivo.clone()),
            None => (None, None, None, vec![], vec![], vec![], None),
        };
        let mut limitaciones = informe::limitaciones_base();
        limitaciones.extend(extra);
        let fin = self.fin_ms.load(Relaxed);
        InformeMotor {
            version_esquema: informe::VERSION_ESQUEMA,
            version_motor: env!("CARGO_PKG_VERSION"),
            id_sesion: self.id,
            backend_salida: serde_json::to_value(self.backend).ok().and_then(|v| v.as_str().map(String::from)).unwrap_or_default(),
            exclusivo_pedido: self.exclusivo,
            duracion_sesion_ms: if fin > 0 { fin } else { self.inicio.elapsed().as_millis() as u64 },
            estado_final: serde_json::to_value(self.estado()).ok().and_then(|v| v.as_str().map(String::from)).unwrap_or_default(),
            motivo_terminacion: motivo,
            decodificador: SeccionDecodificador { backend: "symphonia", nombre: origen.as_ref().and_then(|o| o.codec.clone()) },
            origen,
            pcm,
            conversiones_aplicadas: conversiones,
            dsp: SeccionDsp::no_implementado(),
            salida,
            metricas: self.metricas.foto(if f == 0 { None } else { Some(f) }, self.capacidad()),
            eventos: registro().de_sesion(self.id),
            errores,
            limitaciones,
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
}

impl Vigia {
    fn nuevo() -> Self {
        Self { subdesbordamientos: 0, xruns: 0, errores_salida: 0, ultimo: Instant::now() }
    }

    /// `ocupado_frames`: ocupación actual del búfer (la ve el productor)
    fn revisar(&mut self, s: &Sesion, flujo: Option<&dyn crate::salida::FlujoActivo>, ocupado_frames: u64) {
        if self.ultimo.elapsed() < Duration::from_millis(250) {
            return;
        }
        self.ultimo = Instant::now();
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
            if x > self.xruns {
                s.evento(Modulo::Salida, Nivel::Advertencia, codigo::SUBDESBORDAMIENTO_SISTEMA,
                    format!("AAudio reporta {} subdesbordamientos nuevos", x - self.xruns),
                    Some(json!({"total": x, "fuente": "AAudioStream_getXRunCount"})));
                self.xruns = x;
            }
        }
        let err = m.errores_salida.load(Relaxed);
        if err > self.errores_salida {
            let desconectado = s.compartido.error_backend.load(Relaxed) == 1;
            s.evento(Modulo::Salida, Nivel::Error, codigo::ERROR_SALIDA,
                if desconectado { "El dispositivo de salida se desconectó".to_string() } else { "El backend de salida reportó un error".to_string() },
                Some(json!({"total": err})));
            self.errores_salida = err;
        }
    }

    /// Revisión final, sin esperar el intervalo
    fn revisar_ya(&mut self, s: &Sesion, flujo: Option<&dyn crate::salida::FlujoActivo>, ocupado_frames: u64) {
        self.ultimo = Instant::now() - Duration::from_secs(1);
        self.revisar(s, flujo, ocupado_frames);
    }
}

/// Corre la sesión completa (en su propio hilo)
#[cfg(target_os = "android")]
pub fn correr(s: Arc<Sesion>, archivo: std::fs::File, extension: String) {
    use crate::salida::{self, Peticion};

    s.pasar_a(EstadoPipeline::Inicializando);
    let t0 = Instant::now();
    s.evento(Modulo::Motor, Nivel::Info, codigo::SESION_INICIADA,
        format!("Sesión {} con {}", s.id, s.backend.nombre()),
        Some(json!({"backend": s.backend, "exclusivo_pedido": s.exclusivo})));

    // ---- Lectura y detección ----
    s.pasar_a(EstadoPipeline::Leyendo);
    let tamano = archivo.metadata().ok().map(|m| m.len());
    s.evento(Modulo::Lector, Nivel::Info, codigo::ARCHIVO_ABIERTO, "Archivo abierto desde el descriptor de Android",
        Some(json!({"bytes": tamano, "extension": extension})));
    let fuente = LectorContado::nuevo(archivo, tamano, s.metricas.clone());
    let mut abierto = match decodificador::abrir(Box::new(fuente), &extension) {
        Ok(a) => a,
        Err(e) => return s.fallar(e),
    };
    let info = abierto.info.clone();
    s.evento(Modulo::Lector, Nivel::Info, codigo::FORMATO_DETECTADO,
        format!("{} · {}", info.contenedor.clone().unwrap_or_else(|| "contenedor desconocido".into()), info.codec.clone().unwrap_or_else(|| "códec desconocido".into())),
        serde_json::to_value(&info).ok());
    s.evento(Modulo::Decodificador, Nivel::Info, codigo::DECODIFICADOR_CREADO,
        format!("Decodificador de Symphonia para {}", info.codec.clone().unwrap_or_else(|| "?".into())), None);

    let Some(frecuencia) = info.frecuencia.filter(|f| *f > 0) else {
        return s.fallar(ErrorMotor::fatal("FRECUENCIA_DESCONOCIDA", "El archivo no declara su frecuencia de muestreo"));
    };
    s.frecuencia.store(frecuencia as u64, Relaxed);
    let canales_origen = info.canales.unwrap_or(2) as usize;
    let politica = PoliticaCanales::para(canales_origen);

    let pcm = DescriptorFlujo {
        frecuencia: Some(frecuencia),
        canales: Some(2),
        distribucion: DistribucionCanales::Estereo,
        codificacion: Some(Codificacion::Pcm(FormatoMuestra::F32)),
        entrelazado: Some(Entrelazado::Entrelazado),
        bits_originales: info.bits,
        precision_procesamiento: Some(FormatoMuestra::F32),
        duracion_frames: info.duracion_frames,
    };
    let mut conversiones = vec![format!("{} → FLOTANTE_32 (decodificación de Symphonia)", info.bits.map(|b| format!("{b} bits")).unwrap_or_else(|| "formato del códec".into()))];
    match politica {
        PoliticaCanales::MonoDuplicado => conversiones.push("Mono → estéreo (canal duplicado)".into()),
        PoliticaCanales::MulticanalReducido => {
            conversiones.push(format!("{canales_origen} canales → 2 (solo los 2 primeros, sin downmix)"));
            s.evento(Modulo::Pcm, Nivel::Advertencia, codigo::MULTICANAL_REDUCIDO,
                format!("El archivo tiene {canales_origen} canales; se reproducen solo los 2 primeros (sin downmix). Puede faltar audio de los demás canales."),
                Some(json!({"canales_origen": canales_origen})));
            s.con_datos(|d| d.limitaciones_extra.push(format!("Esta sesión descartó {} canales del archivo", canales_origen - 2)));
        }
        PoliticaCanales::EstereoDirecto => {}
    }
    s.evento(Modulo::Pcm, Nivel::Info, codigo::FORMATO_PCM_ELEGIDO, "PCM interno: FLOTANTE_32 estéreo entrelazado",
        serde_json::to_value(&pcm).ok());
    s.con_datos(|d| {
        d.origen = Some(info.clone());
        d.pcm = Some(pcm);
        d.conversiones = conversiones;
    });

    // ---- Búfer (≈1 s de audio) ----
    let capacidad_frames = frecuencia as usize;
    let (mut productor, consumidor) = HeapRb::<f32>::new(capacidad_frames * 2).split();
    s.metricas.capacidad_frames.store(capacidad_frames as u64, Relaxed);

    // ---- Salida ----
    s.pasar_a(EstadoPipeline::IniciandoSalida);
    let mezclador = salida::sondear_mezclador();
    s.evento(Modulo::Salida, Nivel::Info, codigo::DISPOSITIVO_SALIDA_ELEGIDO,
        format!("Salida predeterminada de Android con {}", s.backend.nombre()),
        Some(json!({"frecuencia_mezclador_sondeo": mezclador})));
    let peticion = Peticion { frecuencia, canales: 2, exclusivo: s.exclusivo };
    let (flujo, mut info_salida) = match salida::abrir(s.backend, peticion, consumidor, s.compartido.clone()) {
        Ok(r) => r,
        Err(e) => return s.fallar(e),
    };
    info_salida.frecuencia_mezclador_sondeo = mezclador;
    s.evento(Modulo::Salida, Nivel::Info, codigo::FLUJO_SALIDA_ABIERTO,
        format!("Flujo abierto: pedido {} Hz, aceptado {}", frecuencia, info_salida.frecuencia_aceptada.map(|f| format!("{f} Hz")).unwrap_or_else(|| "desconocido".into())),
        serde_json::to_value(&info_salida).ok());
    let compartido_android = info_salida.modo_compartido.as_deref() != Some("EXCLUSIVO");
    if let Some(m) = mezclador {
        if m != frecuencia && compartido_android {
            s.evento(Modulo::Salida, Nivel::Advertencia, codigo::REMUESTREO_PROBABLE,
                format!("El archivo es de {frecuencia} Hz y el mezclador de Android trabaja a {m} Hz: Android probablemente remuestrea"),
                Some(json!({"origen_hz": frecuencia, "mezclador_hz": m})));
        }
    }
    if s.backend == Backend::Cpal {
        s.con_datos(|d| d.limitaciones_extra.push("cpal/Oboe no expone subdesbordamientos ni desbordamientos del sistema: solo se cuentan los del motor".into()));
    }
    s.con_datos(|d| d.salida = Some(info_salida));
    s.metricas.ms_inicializacion.store(t0.elapsed().as_millis().max(1) as u64, Relaxed);

    // ---- Decodificación ----
    s.pasar_a(EstadoPipeline::LlenandoBufer);
    let mut vigia = Vigia::nuevo();
    let mut estereo: Vec<f32> = Vec::with_capacity(8192);
    let umbral_inicio = capacidad_frames; // muestras = medio búfer
    let sesion = s.clone();
    let fin = decodificador::decodificar(
        &mut abierto,
        &s.metricas,
        &s.parar,
        |muestras, canales| {
            a_estereo(muestras, canales, &mut estereo);
            let mut resto: &[f32] = &estereo;
            loop {
                let n = productor.push_slice(resto);
                resto = &resto[n..];
                sesion.metricas.frames_escritos_bufer.fetch_add((n / 2) as u64, Relaxed);
                let ocupado = productor.occupied_len();
                sesion.metricas.actualizar_ocupacion((ocupado / 2) as u64);
                if !sesion.compartido.listo.load(Relaxed) && ocupado >= umbral_inicio {
                    sesion.compartido.listo.store(true, Relaxed);
                    sesion.pasar_a(if sesion.compartido.pausa.load(Relaxed) { EstadoPipeline::EnPausa } else { EstadoPipeline::Reproduciendo });
                    sesion.evento(Modulo::Salida, Nivel::Info, codigo::FLUJO_SALIDA_INICIADO, "Búfer listo: empieza a sonar",
                        Some(json!({"bufer_frames": ocupado / 2})));
                }
                vigia.revisar(&sesion, Some(flujo.as_ref()), (ocupado / 2) as u64);
                if resto.is_empty() {
                    return true;
                }
                if sesion.parar.load(Relaxed) {
                    // Lo decodificado que ya no entró al búfer se descarta
                    sesion.metricas.frames_no_escritos.fetch_add((resto.len() / 2) as u64, Relaxed);
                    return false;
                }
                // Búfer lleno: es lo normal (el decodificador va adelantado)
                sesion.metricas.esperas_bufer_lleno.fetch_add(1, Relaxed);
                if !sesion.compartido.listo.load(Relaxed) {
                    // Archivo más corto que el umbral o búfer lleno: arrancar ya
                    sesion.compartido.listo.store(true, Relaxed);
                    sesion.pasar_a(EstadoPipeline::Reproduciendo);
                }
                std::thread::sleep(Duration::from_millis(3));
            }
        },
        |codigo, nivel, texto| sesion.evento(Modulo::Decodificador, nivel, codigo, texto, None),
    );

    // ---- Final ----
    s.compartido.sin_mas_audio.store(true, Relaxed);
    s.compartido.listo.store(true, Relaxed);
    let motivo = fin.codigo();
    match &fin {
        FinDecodificacion::ArchivoIncompleto { esperados, obtenidos } => {
            s.metricas.errores_recuperables.fetch_add(1, Relaxed);
            s.evento(Modulo::Lector, Nivel::Advertencia, codigo::ARCHIVO_INCOMPLETO,
                format!("El archivo declara {esperados} frames pero solo se pudieron leer {obtenidos}: parece truncado"),
                Some(json!({"esperados": esperados, "obtenidos": obtenidos})));
        }
        FinDecodificacion::ErrorLectura(m) => {
            s.evento(Modulo::Lector, Nivel::Error, codigo::ERROR_LECTURA, format!("Error al leer el archivo: {m}"), None);
            s.con_datos(|d| d.errores.push(ErrorMotor::fatal("ERROR_LECTURA", m.clone())));
        }
        FinDecodificacion::ErrorFatal(m) => {
            s.evento(Modulo::Decodificador, Nivel::Error, codigo::ERROR_DECODIFICADOR, format!("Error del decodificador: {m}"), None);
            s.con_datos(|d| d.errores.push(ErrorMotor::fatal("ERROR_DECODIFICADOR", m.clone())));
        }
        _ => {}
    }

    if fin != FinDecodificacion::Detenido {
        // Vaciar lo que queda en el búfer antes de cerrar
        s.pasar_a(EstadoPipeline::Vaciando);
        s.evento(Modulo::Bufer, Nivel::Depuracion, codigo::VACIANDO_BUFER, "Vaciando el búfer",
            Some(json!({"frames_restantes": productor.occupied_len() / 2})));
        let mut limite = Instant::now() + Duration::from_secs(3);
        while productor.occupied_len() > 1 && !s.parar.load(Relaxed) && Instant::now() < limite {
            if s.compartido.pausa.load(Relaxed) {
                // En pausa el plazo no corre
                limite = Instant::now() + Duration::from_secs(3);
            }
            vigia.revisar(&s, Some(flujo.as_ref()), (productor.occupied_len() / 2) as u64);
            std::thread::sleep(Duration::from_millis(10));
        }
        // Una ráfaga extra para que el último bloque alcance a sonar
        std::thread::sleep(Duration::from_millis(60));
    }
    vigia.revisar_ya(&s, Some(flujo.as_ref()), (productor.occupied_len() / 2) as u64);
    drop(flujo);
    // Con la salida cerrada, lo que quede en el búfer ya no va a sonar
    let pendientes = (productor.occupied_len() / 2) as i64;
    s.metricas.frames_pendientes_al_final.store(pendientes, Relaxed);
    s.metricas.actualizar_ocupacion(pendientes as u64);

    s.con_datos(|d| { if d.motivo.is_none() { d.motivo = Some(motivo.to_string()); } });
    let detenido = s.parar.load(Relaxed) || fin == FinDecodificacion::Detenido;
    match fin {
        _ if detenido => {
            s.pasar_a(EstadoPipeline::Deteniendo);
            s.pasar_a(EstadoPipeline::Detenido);
            s.evento(Modulo::Motor, Nivel::Info, codigo::REPRODUCCION_DETENIDA, "Reproducción detenida", None);
        }
        FinDecodificacion::FinNormal | FinDecodificacion::ArchivoIncompleto { .. } => {
            s.pasar_a(EstadoPipeline::Completado);
            s.evento(Modulo::Motor, Nivel::Info, codigo::REPRODUCCION_COMPLETADA, "Reproducción completada",
                Some(json!({"posicion_ms": s.posicion_ms(), "motivo": motivo})));
        }
        _ => {
            s.metricas.errores_fatales.fetch_add(1, Relaxed);
            s.pasar_a(EstadoPipeline::ErrorFatal);
            s.evento(Modulo::Motor, Nivel::Error, codigo::ERROR_FATAL, "La sesión terminó por un error", Some(json!({"motivo": motivo})));
        }
    }
}

#[derive(Serialize)]
pub struct SinSesion {
    pub estado: EstadoPipeline,
}

#[cfg(test)]
mod pruebas {
    use super::*;

    #[test]
    fn sesion_respeta_transiciones() {
        let s = Sesion::nueva(Backend::AAudio, false);
        assert!(!s.pasar_a(EstadoPipeline::Reproduciendo)); // Inactivo → Reproduciendo no
        assert!(s.pasar_a(EstadoPipeline::Inicializando));
        assert!(s.pasar_a(EstadoPipeline::Reproduciendo));
        assert!(s.pasar_a(EstadoPipeline::Completado));
        assert!(s.fin_ms.load(Relaxed) < 1000);
        assert!(!s.pasar_a(EstadoPipeline::Reproduciendo)); // después de completar, no
    }

    #[test]
    fn foto_e_informe_son_json() {
        let s = Sesion::nueva(Backend::Cpal, false);
        let f = s.foto();
        assert_eq!(f["backend"], "CPAL_OBOE");
        assert_eq!(f["estado"], "INACTIVO");
        assert!(f["origen"].is_null());
        let i = serde_json::to_value(s.informe()).unwrap();
        assert_eq!(i["estado_final"], "INACTIVO");
        assert_eq!(i["version_motor"], env!("CARGO_PKG_VERSION"));
    }
}
