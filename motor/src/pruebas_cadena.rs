//! Pruebas de integración de la cadena de pistas (gapless) en la PC.
//!
//! La salida de Android se sustituye por una salida SIMULADA: un hilo que llama al
//! mismo `llenar()` del callback real a ritmo constante y guarda exactamente los
//! frames que consumió. Así se comprueba la continuidad muestra por muestra:
//! lo que "sonó" debe ser A seguido de B, sin ceros agregados, sin pérdidas ni
//! duplicados, y sin reabrir la salida cuando no hace falta.

use std::io::Cursor;
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;
use std::time::{Duration, Instant};

use crate::contratos::{EstadoPipeline, ErrorMotor, InfoSalida};
use crate::decodificador::{self, Entrega, LectorContado};
use crate::diagnostico::eventos::registro;
use crate::diagnostico::metricas::Metricas;
use crate::remuestreo::{CalidadSoxr, FaseSoxr, Remuestreador};
use crate::salida::{llenar, Backend, Compartido, FlujoActivo, Peticion};
use crate::sesion::{correr_cadena, Fuente, Sesion};

mod crossfeed;
mod cruce;
mod efectos;
mod tempo;
mod vibracion;
mod visual;
mod virtuales;

// ---------- Archivos de prueba ----------

/// WAV PCM 16 bits estéreo. Cada frame es distinto (patrón con semilla) para que
/// un hueco, una pérdida o una repetición se noten al comparar.
pub(crate) fn wav(frecuencia: u32, frames: u32, semilla: i32, frames_declarados: Option<u32>) -> Vec<u8> {
    let declarados = frames_declarados.unwrap_or(frames);
    let mut v = Vec::new();
    v.extend_from_slice(b"RIFF");
    v.extend_from_slice(&(36 + declarados * 4).to_le_bytes());
    v.extend_from_slice(b"WAVEfmt ");
    v.extend_from_slice(&16u32.to_le_bytes());
    v.extend_from_slice(&1u16.to_le_bytes());
    v.extend_from_slice(&2u16.to_le_bytes());
    v.extend_from_slice(&frecuencia.to_le_bytes());
    v.extend_from_slice(&(frecuencia * 4).to_le_bytes());
    v.extend_from_slice(&4u16.to_le_bytes());
    v.extend_from_slice(&16u16.to_le_bytes());
    v.extend_from_slice(b"data");
    v.extend_from_slice(&(declarados * 4).to_le_bytes());
    for i in 0..frames as i32 {
        // Nunca cero: un cero en la salida solo puede venir de un hueco
        let l = ((i.wrapping_mul(37).wrapping_add(semilla)) % 20000 + 1000) as i16;
        let r = -l;
        v.extend_from_slice(&l.to_le_bytes());
        v.extend_from_slice(&r.to_le_bytes());
    }
    v
}

pub(crate) fn fuente(token: u64, bytes: Vec<u8>, extension: &str) -> Fuente {
    let tam = bytes.len() as u64;
    Fuente { token, lector: Box::new(LectorContado::nuevo(Cursor::new(bytes), Some(tam), Arc::new(Metricas::nuevas()))), extension: extension.into(), ganancia: None, nombre: None, dsd: Default::default() }
}

/// Lo que entrega el decodificador para un archivo (f64 estéreo, antes de cuantizar)
fn decodificado_f64(bytes: &[u8], extension: &str) -> Vec<f64> {
    let f = fuente(0, bytes.to_vec(), extension);
    let mut a = decodificador::abrir(f.lector, extension).unwrap();
    let (m, parar, buscar) = (Metricas::nuevas(), AtomicBool::new(false), std::sync::atomic::AtomicU64::new(decodificador::SIN_BUSQUEDA));
    let mut salida = Vec::new();
    decodificador::decodificar(&mut a, &m, &parar, &buscar, |e| {
        if let Entrega::Audio(x, c) = e {
            let mut est = Vec::new();
            crate::contratos::a_estereo(x, c, &mut est);
            salida.extend_from_slice(&est);
        }
        true
    }, |_, _, _| {});
    salida
}

/// La conversión del callback a entero de 32 bits, para comparar
fn a_enteros(v: &[f64]) -> Vec<i32> { v.iter().map(|x| crate::contratos::a_i32(*x)).collect() }

/// La referencia: lo decodificado convertido a entero de 32 bits como lo hace el motor
pub(crate) fn decodificado(bytes: &[u8], extension: &str) -> Vec<i32> {
    a_enteros(&decodificado_f64(bytes, extension))
}

/// Lo que produce el remuestreador para una pista completa (con su vaciado), en 32 bits.
/// Como la sesión: con el margen predeterminado (−3 dB) antes de remuestrear y el limitador después.
fn remuestreado(pcm: &[f64], r: Remuestreador, de: u32, a: u32) -> Vec<i32> {
    remuestreado_con(pcm, r, de, a, crate::remuestreo::MARGEN_PREDETERMINADO_DB)
}

fn remuestreado_con(pcm: &[f64], r: Remuestreador, de: u32, a: u32, margen_db: f64) -> Vec<i32> {
    let mut c = crate::remuestreo::crear(r, de, a).unwrap().unwrap();
    let margen = crate::remuestreo::factor_db(margen_db);
    let con_margen: Vec<f64> = pcm.iter().map(|v| v * margen).collect();
    let mut out = Vec::new();
    for bloque in con_margen.chunks(4096) {
        c.procesar(bloque, &mut out).unwrap();
    }
    c.vaciar(&mut out).unwrap();
    let mut l = crate::limitador::Limitador::nuevo(a);
    let (mut limitado, mut cola) = (Vec::new(), Vec::new());
    l.procesar(&out, &mut limitado);
    l.vaciar(&mut cola);
    limitado.extend_from_slice(&cola);
    a_enteros(&limitado)
}

// ---------- Salida simulada ----------

/// Una apertura de la salida y lo que consumió
struct Apertura {
    frecuencia: u32,
    /// AAUDIO_PERFORMANCE_MODE_* que pidió la sesión
    rendimiento: i32,
    /// AAUDIO_FORMAT_* que pidió la sesión
    formato: i32,
    consumido: Vec<i32>,
    /// Veces que la sesión puso la salida en reposo / la volvió a arrancar
    reposos: usize,
    reanudaciones: usize,
}

type Registro = Arc<Mutex<Vec<Apertura>>>;

struct FlujoSimulado {
    parar: Arc<AtomicBool>,
    hilo: Option<JoinHandle<()>>,
    /// En reposo: como AAudio pausado, no hay callbacks
    pausada: Arc<AtomicBool>,
    /// Simula que Android no vuelve a arrancar la salida
    fallar_reanudar: Arc<AtomicBool>,
    reg: Registro,
    indice: usize,
}

impl FlujoActivo for FlujoSimulado {
    fn subdesbordamientos_backend(&self) -> Option<i32> { None }
    fn pausar_salida(&self) -> Result<(), String> {
        self.pausada.store(true, Relaxed);
        self.reg.lock().unwrap()[self.indice].reposos += 1;
        Ok(())
    }
    fn reanudar_salida(&self) -> Result<(), String> {
        if self.fallar_reanudar.load(Relaxed) {
            return Err("simulado: la salida no arranca".into());
        }
        self.reg.lock().unwrap()[self.indice].reanudaciones += 1;
        self.pausada.store(false, Relaxed);
        Ok(())
    }
}

impl Drop for FlujoSimulado {
    fn drop(&mut self) {
        self.parar.store(true, Relaxed);
        if let Some(h) = self.hilo.take() { let _ = h.join(); }
    }
}

/// Callbacks de 480 frames cada 2 ms (≈ 5 veces el tiempo real a 48 kHz)
/// `rechazar`: simula que Android rechaza esa petición (p. ej. la ruta directa)
fn abrir_simulada(reg: Registro, fallar_reanudar: Arc<AtomicBool>, rechazar: fn(&Peticion) -> bool) -> impl FnMut(Peticion, crate::salida::bufer::Lector, Arc<Compartido>) -> Result<(Box<dyn FlujoActivo>, InfoSalida), ErrorMotor> {
    move |p: Peticion, mut cons: crate::salida::bufer::Lector, comp: Arc<Compartido>| {
        if rechazar(&p) {
            return Err(ErrorMotor::fatal("FLUJO_NO_ABIERTO", format!("simulado: Android rechazó {} Hz", p.frecuencia)));
        }
        let indice = {
            let mut r = reg.lock().unwrap();
            r.push(Apertura { frecuencia: p.frecuencia, rendimiento: p.rendimiento, formato: p.formato, consumido: Vec::new(), reposos: 0, reanudaciones: 0 });
            r.len() - 1
        };
        let parar = Arc::new(AtomicBool::new(false));
        let pausada = Arc::new(AtomicBool::new(false));
        let (parar_h, reg_h, pausada_h) = (parar.clone(), reg.clone(), pausada.clone());
        // Como el callback de AAudio, en el formato pedido. Lo consumido en float se guarda en sus bits
        let flotante = p.formato == crate::salida::codigos::FORMATO_FLOTANTE;
        let hilo = std::thread::spawn(move || {
            let mut d = vec![0i32; 480 * 2];
            let mut f = vec![crate::salida::F32Crudo(0.0); 480 * 2];
            // Lo de 16 y 24 bits se guarda en la parte alta de cada i32
            let mut en_16 = vec![0i16; 480 * 2];
            let en_24 = p.formato == crate::salida::codigos::FORMATO_I24;
            let mut crudo = vec![0u8; 480 * 2 * 3];
            while !parar_h.load(Relaxed) {
                if pausada_h.load(Relaxed) {
                    std::thread::sleep(Duration::from_millis(2));
                    continue;
                }
                let antes = comp.posicion_frames.load(Relaxed);
                if flotante {
                    llenar(&mut f, &mut cons, &comp);
                    for (x, y) in d.iter_mut().zip(&f) { *x = y.0.to_bits() as i32; }
                } else if en_24 {
                    // SAFETY: caben 960 muestras de 3 bytes
                    unsafe { crate::salida::llenar_crudo(crudo.as_mut_ptr(), d.len(), p.formato, Some((&mut cons, &comp))) };
                    for (x, b) in d.iter_mut().zip(crudo.chunks_exact(3)) { *x = i32::from_le_bytes([0, b[0], b[1], b[2]]); }
                } else if p.formato == crate::salida::codigos::FORMATO_I16 {
                    llenar(&mut en_16, &mut cons, &comp);
                    for (x, y) in d.iter_mut().zip(&en_16) { *x = (*y as i32) << 16; }
                } else {
                    llenar(&mut d, &mut cons, &comp);
                }
                let leidos = (comp.posicion_frames.load(Relaxed) - antes) as usize;
                if leidos > 0 {
                    reg_h.lock().unwrap()[indice].consumido.extend_from_slice(&d[..leidos * 2]);
                }
                std::thread::sleep(Duration::from_millis(2));
            }
        });
        let info = InfoSalida {
            backend: "SIMULADA".into(),
            frecuencia_solicitada: Some(p.frecuencia),
            frecuencia_aceptada: Some(p.frecuencia),
            formato_solicitado: Some(crate::salida::codigos::texto_formato(p.formato)),
            formato_aceptado: Some(crate::salida::codigos::texto_formato(p.formato)),
            modo_compartido: Some("COMPARTIDO".into()),
            hardware: crate::contratos::InfoHardware { frecuencia: Some(48_000), formato: Some("ENTERO_16".into()), canales: Some(2) },
            ..Default::default()
        };
        let flujo = FlujoSimulado { parar, hilo: Some(hilo), pausada, fallar_reanudar: fallar_reanudar.clone(), reg: reg.clone(), indice };
        Ok((Box::new(flujo) as Box<dyn FlujoActivo>, info))
    }
}

/// Corre la sesión en un hilo con la salida simulada
fn arrancar(s: &Arc<Sesion>, primera: Fuente, mezclador: Option<u32>) -> (Registro, JoinHandle<()>) {
    arrancar_con(s, primera, mezclador, Arc::new(AtomicBool::new(false)))
}

fn arrancar_con(s: &Arc<Sesion>, primera: Fuente, mezclador: Option<u32>, fallar_reanudar: Arc<AtomicBool>) -> (Registro, JoinHandle<()>) {
    arrancar_simulada(s, primera, mezclador, fallar_reanudar, |_| false)
}

fn arrancar_rechazando(s: &Arc<Sesion>, primera: Fuente, mezclador: Option<u32>, rechazar: fn(&Peticion) -> bool) -> (Registro, JoinHandle<()>) {
    arrancar_simulada(s, primera, mezclador, Arc::new(AtomicBool::new(false)), rechazar)
}

fn arrancar_simulada(s: &Arc<Sesion>, primera: Fuente, mezclador: Option<u32>, fallar_reanudar: Arc<AtomicBool>, rechazar: fn(&Peticion) -> bool) -> (Registro, JoinHandle<()>) {
    let reg: Registro = Arc::new(Mutex::new(Vec::new()));
    let (s2, reg2) = (s.clone(), reg.clone());
    let h = std::thread::spawn(move || {
        let mut abrir = abrir_simulada(reg2, fallar_reanudar, rechazar);
        correr_cadena(s2, primera, &move || mezclador, &mut abrir);
    });
    (reg, h)
}

fn esperar_fin(s: &Sesion, h: JoinHandle<()>) {
    let limite = Instant::now() + Duration::from_secs(60);
    while !s.estado().es_final() {
        assert!(Instant::now() < limite, "la sesión no terminó (¿bloqueo?): estado {:?}", s.estado());
        std::thread::sleep(Duration::from_millis(5));
    }
    h.join().unwrap();
}

fn esperar(cond: impl Fn() -> bool, que: &str) {
    let limite = Instant::now() + Duration::from_secs(20);
    while !cond() {
        assert!(Instant::now() < limite, "tiempo agotado esperando: {que}");
        std::thread::sleep(Duration::from_millis(1));
    }
}

fn codigos(s: &Sesion) -> Vec<&'static str> {
    registro().de_sesion(s.id).iter().map(|e| e.codigo).collect()
}

fn sin_remuestreo() -> Arc<Sesion> {
    Sesion::nueva(Backend::AAudio, Remuestreador::Ninguno)
}

const SOXR: Remuestreador = Remuestreador::Soxr { calidad: CalidadSoxr::MuyAlta, fase: FaseSoxr::Lineal, empinado: false };

fn comparar(obtenido: &[i32], esperado: &[i32], que: &str) {
    assert_eq!(obtenido.len(), esperado.len(), "{que}: {} frames obtenidos, {} esperados", obtenido.len() / 2, esperado.len() / 2);
    if let Some(i) = obtenido.iter().zip(esperado).position(|(a, b)| a != b) {
        panic!("{que}: difiere en la muestra {i} (frame {}): {} ≠ {}", i / 2, obtenido[i], esperado[i]);
    }
}

// ---------- Pruebas ----------

#[test]
fn gapless_misma_frecuencia_es_continuo_muestra_por_muestra() {
    let (a, b) = (wav(44_100, 30_000, 1, None), wav(44_100, 25_000, 777, None));
    let esperado = [decodificado(&a, "wav"), decodificado(&b, "wav")].concat();
    let s = sin_remuestreo();
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);

    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "la salida se abrió más de una vez");
    assert_eq!(r[0].frecuencia, 44_100);
    comparar(&r[0].consumido, &esperado, "A+B");
    // Ningún cero: el patrón nunca vale 0, así que no hubo silencio agregado
    assert!(r[0].consumido.iter().all(|x| *x != 0));
    assert_eq!(s.metricas.subdesbordamientos_motor.load(Relaxed), 0);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    assert_eq!(s.token_actual.load(Relaxed), 2);
    let t = s.transiciones.lock().unwrap();
    assert_eq!(t.len(), 1);
    assert_eq!(t[0]["tipo"], "GAPLESS");
    assert_eq!(t[0]["continuidad"], "CONTINUA");
    assert_eq!(t[0]["bit_perfecta"], true);
    let c = codigos(&s);
    for e in ["PREPARACION_PISTA_SIGUIENTE", "PREPARACION_PISTA_COMPLETADA", "TRANSICION_INICIADA", "CAMBIO_DECODIFICADOR", "TRANSICION_COMPLETADA"] {
        assert!(c.contains(&e), "falta el evento {e}");
    }
    assert!(!c.contains(&"REINICIALIZACION_BACKEND"));
}

#[test]
fn tres_pistas_cortas_seguidas_sin_huecos() {
    // Pistas más cortas que el búfer: varias fronteras pendientes a la vez
    let pistas: Vec<Vec<u8>> = (0..3).map(|i| wav(48_000, 9_000 + i * 1_000, i as i32 * 101, None)).collect();
    let esperado: Vec<i32> = pistas.iter().flat_map(|p| decodificado(p, "wav")).collect();
    let s = sin_remuestreo();
    s.preparar_siguiente(fuente(2, pistas[1].clone(), "wav"));
    let (reg, h) = arrancar(&s, fuente(1, pistas[0].clone(), "wav"), Some(48_000));
    // La "app" prepara la tercera cuando el decodificador toma la segunda
    esperar(|| s.token_decodificando.load(Relaxed) == 2, "decodificador en la pista 2");
    s.preparar_siguiente(fuente(3, pistas[2].clone(), "wav"));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1);
    comparar(&r[0].consumido, &esperado, "A+B+C");
    assert_eq!(s.metricas.subdesbordamientos_motor.load(Relaxed), 0);
    assert_eq!(s.token_actual.load(Relaxed), 3);
    assert_eq!(s.transiciones.lock().unwrap().len(), 2);
}

#[test]
fn otra_frecuencia_sin_remuestreo_reabre_la_salida_y_no_lo_llama_gapless() {
    let (a, b) = (wav(44_100, 30_000, 5, None), wav(48_000, 20_000, 9, None));
    let (ea, eb) = (decodificado(&a, "wav"), decodificado(&b, "wav"));
    let s = sin_remuestreo();
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.iter().map(|x| x.frecuencia).collect::<Vec<_>>(), vec![44_100, 48_000]);
    // Cada pista completa y sin tocar (bit a bit), cada una en su salida
    comparar(&r[0].consumido, &ea, "A a 44.1 kHz");
    comparar(&r[1].consumido, &eb, "B a 48 kHz");
    assert!(codigos(&s).contains(&"REINICIALIZACION_BACKEND"));
    let t = s.transiciones.lock().unwrap();
    assert_eq!(t[0]["tipo"], "REINICIALIZACION_BACKEND");
    assert_eq!(t[0]["continuidad"], "INTERRUMPIDA");
    assert_eq!(t[0]["bit_perfecta"], true);
    assert!(t[0]["corte_medido_ms"].is_u64());
    assert_eq!(s.estado(), EstadoPipeline::Completado);
}

#[test]
fn con_remuestreo_las_frecuencias_distintas_siguen_siendo_gapless() {
    // A ya está a 48 kHz (no se convierte); B está a 44.1 kHz y SoXr la lleva a 48 kHz
    let (a, b) = (wav(48_000, 30_000, 3, None), wav(44_100, 30_000, 4, None));
    let ea = decodificado(&a, "wav");
    let eb = remuestreado(&decodificado_f64(&b, "wav"), SOXR, 44_100, 48_000);
    let s = Sesion::nueva(Backend::AAudio, SOXR);
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "con remuestreo no hace falta reabrir la salida");
    assert_eq!(r[0].frecuencia, 48_000);
    // A intacta, y B exactamente lo que da SoXr para ella sola (sin pérdidas ni duplicados)
    comparar(&r[0].consumido[..ea.len()], &ea, "A sin convertir");
    comparar(&r[0].consumido[ea.len()..], &eb, "B convertida");
    assert_eq!(s.metricas.subdesbordamientos_motor.load(Relaxed), 0);
    let t = s.transiciones.lock().unwrap();
    assert_eq!(t[0]["tipo"], "GAPLESS");
    assert_eq!(t[0]["bit_perfecta"], false, "una pista remuestreada no puede declararse bit-perfect");
    assert!(codigos(&s).contains(&"RECONFIGURACION_FORMATO"));
}

#[test]
fn cancelar_la_siguiente_termina_con_la_actual() {
    let (a, b) = (wav(44_100, 30_000, 1, None), wav(44_100, 30_000, 2, None));
    let ea = decodificado(&a, "wav");
    let s = sin_remuestreo();
    s.preparar_siguiente(fuente(2, b, "wav"));
    assert!(s.cancelar_siguiente());
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    comparar(&reg.lock().unwrap()[0].consumido, &ea, "solo A");
    assert_eq!(s.token_actual.load(Relaxed), 1);
    assert!(codigos(&s).contains(&"PREPARACION_CANCELADA"));
    assert_eq!(s.estado(), EstadoPipeline::Completado);
}

#[test]
fn reemplazar_la_siguiente_usa_la_nueva() {
    let (a, b, c) = (wav(44_100, 30_000, 1, None), wav(44_100, 10_000, 2, None), wav(44_100, 12_000, 3, None));
    let esperado = [decodificado(&a, "wav"), decodificado(&c, "wav")].concat();
    let s = sin_remuestreo();
    s.preparar_siguiente(fuente(2, b, "wav"));
    s.preparar_siguiente(fuente(3, c, "wav")); // la cola cambió
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    comparar(&reg.lock().unwrap()[0].consumido, &esperado, "A+C");
    assert_eq!(s.token_actual.load(Relaxed), 3);
}

/// Descriptores abiertos del proceso (Linux): para ver que no se quedan archivos abiertos
fn descriptores_abiertos() -> usize {
    std::fs::read_dir("/proc/self/fd").map(|d| d.count()).unwrap_or(0)
}

#[test]
fn codec_no_soportado_falla_claro_y_la_cadena_sigue() {
    // TrueHD en Matroska: Symphonia lo demultiplexa pero nadie lo decodifica (AC-3 ya sí, 0.29.0)
    let truehd = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/tono_truehd.mka");
    assert!(truehd.exists(), "falta pruebas/tono_truehd.mka (TrueHD válido hecho con ffmpeg)");
    let (a, c) = (wav(44_100, 88_200, 1, None), wav(44_100, 20_000, 3, None));
    let esperado = [decodificado(&a, "wav"), decodificado(&c, "wav")].concat();
    let s = sin_remuestreo();
    let fds_antes = descriptores_abiertos();
    let archivo = std::fs::File::open(&truehd).unwrap();
    s.preparar_siguiente(crate::sesion::fuente_de_archivo(&s, archivo, "mka".into(), 2));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    // 1) Se detecta y se clasifica sin bloquear nada
    esperar(|| s.foto()["siguiente"]["estado"] == "FALLIDA", "preparación del TrueHD fallida");
    let f = s.foto();
    assert_eq!(f["siguiente"]["error"]["categoria"], "CODEC_NO_SOPORTADO");
    assert_eq!(f["siguiente"]["error"]["fase"], "PREPARACION");
    assert_eq!(f["siguiente"]["error"]["mensaje"], "Formato aún no compatible: Dolby TrueHD", "lo que la app muestra");
    // 2) Los recursos se liberaron (el archivo ya está cerrado)
    assert!(descriptores_abiertos() <= fds_antes + 1, "quedó un descriptor abierto");
    // 3) La "app" salta la pista y prepara la que sigue
    s.preparar_siguiente(fuente(3, c, "wav"));
    esperar_fin(&s, h);
    comparar(&reg.lock().unwrap()[0].consumido, &esperado, "A + C (el TrueHD se saltó)");
    assert_eq!(s.token_actual.load(Relaxed), 3);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let errores = s.errores_pistas.lock().unwrap();
    assert!(errores.iter().any(|e| e.token == 2 && e.categoria == "CODEC_NO_SOPORTADO"));
    assert!(codigos(&s).contains(&"PREPARACION_FALLIDA"));
}

#[test]
fn codec_no_soportado_como_primera_pista_falla_sin_abrir_la_salida() {
    let bytes = std::fs::read(std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/tono_truehd.mka")).unwrap();
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, fuente(1, bytes, "mka"), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::ErrorFatal);
    assert!(reg.lock().unwrap().is_empty(), "no debió abrir la salida");
    let e = s.errores_pistas.lock().unwrap();
    assert_eq!(e[0].categoria, "CODEC_NO_SOPORTADO");
    assert_eq!(e[0].fase, "APERTURA");
    // Mensaje que muestra la app (0.13.0: los formatos que solo leía ExoPlayer los cubrirá FFmpeg)
    assert!(e[0].mensaje.starts_with("Formato aún no compatible: Dolby TrueHD"), "{}", e[0].mensaje);
}

#[test]
fn pista_truncada_suena_lo_legible_y_la_cadena_sigue() {
    // B declara 30 000 frames pero solo trae 20 000
    let (a, b, c) = (wav(44_100, 30_000, 1, None), wav(44_100, 20_000, 2, Some(30_000)), wav(44_100, 15_000, 3, None));
    let esperado = [decodificado(&a, "wav"), decodificado(&b, "wav"), decodificado(&c, "wav")].concat();
    let s = sin_remuestreo();
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar(|| s.token_decodificando.load(Relaxed) == 2, "decodificador en la pista 2");
    s.preparar_siguiente(fuente(3, c, "wav"));
    esperar_fin(&s, h);
    comparar(&reg.lock().unwrap()[0].consumido, &esperado, "A + B (lo legible) + C");
    let e = s.errores_pistas.lock().unwrap();
    assert!(e.iter().any(|x| x.token == 2 && x.categoria == "ARCHIVO_CORRUPTO" && x.fase == "DECODIFICACION"));
    assert_eq!(s.estado(), EstadoPipeline::Completado, "un archivo truncado no es un error fatal");
}

#[test]
fn busqueda_durante_la_transicion_se_rechaza_y_dentro_de_la_pista_funciona() {
    let (a, b) = (wav(44_100, 88_200, 1, None), wav(44_100, 30_000, 2, None));
    let s = sin_remuestreo();
    let (_reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    // Dentro de la pista: se acepta
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    assert!(s.buscar(500));
    esperar(|| s.buscar_ms.load(Relaxed) == decodificador::SIN_BUSQUEDA, "búsqueda atendida");
    esperar(|| s.posicion_ms() >= 500, "posición después de buscar");
    // Con la siguiente ya en el decodificador: se rechaza (la app reinicia la sesión)
    s.preparar_siguiente(fuente(2, b, "wav"));
    esperar(|| s.transicion_pendiente(), "transición pendiente");
    assert!(!s.buscar(100));
    assert!(codigos(&s).contains(&"BUSQUEDA_RECHAZADA"));
    esperar_fin(&s, h);
    assert_eq!(s.token_actual.load(Relaxed), 2);
}

#[test]
fn detener_a_media_preparacion_no_bloquea() {
    let (a, b) = (wav(44_100, 88_200, 1, None), wav(44_100, 30_000, 2, None));
    let s = sin_remuestreo();
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (_reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    s.parar.store(true, Relaxed);
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Detenido);
}

#[test]
fn mp3_con_encabezado_lame_respeta_retardo_y_relleno() {
    // 1 s a 44.1 kHz codificado con LAME (ffmpeg/libmp3lame): el contenedor declara
    // retardo y relleno, y Symphonia los recorta. No se inventa nada.
    let bytes = std::fs::read(std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/tono-lame.mp3")).unwrap();
    let f = fuente(1, bytes.clone(), "mp3");
    let a = decodificador::abrir(f.lector, "mp3").unwrap();
    assert!(a.retardo_codificador.is_some(), "el MP3 de LAME declara retardo");
    let g = crate::sesion::datos_gapless(&a);
    assert_eq!(g["metadatos_gapless"], "DECLARADOS_POR_EL_CONTENEDOR");
    let frames = decodificado(&bytes, "mp3").len() / 2;
    assert_eq!(frames, 44_100, "con el recorte quedan exactamente los frames originales");
}

#[test]
fn wav_no_declara_metadatos_gapless() {
    let f = fuente(1, wav(44_100, 1_000, 1, None), "wav");
    let a = decodificador::abrir(f.lector, "wav").unwrap();
    assert_eq!(crate::sesion::datos_gapless(&a)["metadatos_gapless"], "NO_DISPONIBLES");
}

// ---------- Búsquedas con el búfer lleno (en pausa) ----------

/// Frames consumidos hasta ahora en la primera apertura de la salida
fn consumidos(reg: &Registro) -> usize {
    reg.lock().unwrap().first().map(|a| a.consumido.len() / 2).unwrap_or(0)
}

/// Pausa y espera a que el callback deje de consumir y el búfer se llene
fn pausar_con_bufer_lleno(s: &Sesion, reg: &Registro) -> usize {
    s.compartido.pausa.store(true, Relaxed);
    // Un par de callbacks para que el que estaba en curso termine
    std::thread::sleep(Duration::from_millis(10));
    let esperas = s.metricas.esperas_bufer_lleno.load(Relaxed);
    esperar(|| s.metricas.esperas_bufer_lleno.load(Relaxed) > esperas, "decodificador esperando con el búfer lleno");
    consumidos(reg)
}

#[test]
fn busqueda_en_pausa_con_bufer_lleno_se_atiende_sin_reanudar() {
    let a = wav(44_100, 441_000, 3, None); // 10 s
    let referencia = decodificado(&a, "wav");
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(44_100));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    let al_pausar = pausar_con_bufer_lleno(&s, &reg);

    assert!(s.buscar(6_000));
    // En pausa: la búsqueda se atiende y la posición ya es la nueva, sin que suene nada
    esperar(|| s.buscar_ms.load(Relaxed) == decodificador::SIN_BUSQUEDA, "búsqueda atendida en pausa");
    esperar(|| s.posicion_ms() == 6_000, "posición nueva en pausa");
    std::thread::sleep(Duration::from_millis(30));
    assert_eq!(consumidos(&reg), al_pausar, "en pausa no debe sonar nada");
    assert_eq!(s.posicion_ms(), 6_000, "la posición se conserva en pausa");
    assert!(s.metricas.frames_omitidos_busqueda.load(Relaxed) > 0, "el bloque viejo pendiente se omitió");

    // Al reanudar suena exactamente desde 6 s: sin muestras viejas ni duplicadas
    s.compartido.pausa.store(false, Relaxed);
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    comparar(&r[0].consumido[al_pausar * 2..], &referencia[264_600 * 2..], "audio tras buscar en pausa");
    assert_eq!(r.len(), 1, "buscar no reabre la salida");
}

#[test]
fn busquedas_repetidas_en_pausa_gana_la_ultima() {
    let a = wav(44_100, 441_000, 4, None);
    let referencia = decodificado(&a, "wav");
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(44_100));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    let al_pausar = pausar_con_bufer_lleno(&s, &reg);

    for ms in [1_000u64, 8_000, 3_000, 2_500] {
        assert!(s.buscar(ms));
        std::thread::sleep(Duration::from_millis(3));
    }
    esperar(|| s.buscar_ms.load(Relaxed) == decodificador::SIN_BUSQUEDA && s.posicion_ms() == 2_500, "última búsqueda");
    // El decodificador vuelve a llenar el búfer y espera, sin consumir CPU de más
    let esperas = s.metricas.esperas_bufer_lleno.load(Relaxed);
    esperar(|| s.metricas.esperas_bufer_lleno.load(Relaxed) > esperas, "búfer lleno otra vez");
    assert_eq!(consumidos(&reg), al_pausar);

    s.compartido.pausa.store(false, Relaxed);
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    comparar(&r[0].consumido[al_pausar * 2..], &referencia[110_250 * 2..], "audio tras búsquedas repetidas");
}

#[test]
fn busqueda_en_pausa_con_la_siguiente_preparada_conserva_gapless() {
    let (a, b) = (wav(44_100, 441_000, 5, None), wav(44_100, 30_000, 99, None));
    let (ref_a, ref_b) = (decodificado(&a, "wav"), decodificado(&b, "wav"));
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(44_100));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    let al_pausar = pausar_con_bufer_lleno(&s, &reg);
    // La siguiente se prepara mientras la actual sigue en el decodificador
    s.preparar_siguiente(fuente(2, b, "wav"));
    esperar(|| matches!(*s.siguiente.lock().unwrap(), crate::sesion::Siguiente::Lista(_)), "siguiente lista");
    assert!(!s.transicion_pendiente(), "la actual sigue decodificándose");

    assert!(s.buscar(9_000));
    esperar(|| s.posicion_ms() == 9_000, "posición nueva");
    s.compartido.pausa.store(false, Relaxed);
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "sigue siendo gapless (una sola salida)");
    let esperado = [&ref_a[396_900 * 2..], &ref_b[..]].concat();
    comparar(&r[0].consumido[al_pausar * 2..], &esperado, "A desde 9 s y luego B sin hueco");
    assert_eq!(s.token_actual.load(Relaxed), 2);
}

#[test]
fn busqueda_en_pausa_con_la_pista_ya_decodificada_vuelve_a_decodificarla() {
    // 0.8 s: cabe completa en el búfer (1 s), así que el decodificador ya terminó
    let a = wav(44_100, 35_280, 6, None);
    let referencia = decodificado(&a, "wav");
    let s = sin_remuestreo();
    s.compartido.pausa.store(true, Relaxed);
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(44_100));
    esperar(|| s.compartido.sin_mas_audio.load(Relaxed), "pista decodificada por completo");
    assert_eq!(consumidos(&reg), 0);

    assert!(s.buscar(400));
    esperar(|| s.buscar_ms.load(Relaxed) == decodificador::SIN_BUSQUEDA && s.posicion_ms() == 400, "búsqueda atendida");
    s.compartido.pausa.store(false, Relaxed);
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    comparar(&r[0].consumido, &referencia[17_640 * 2..], "desde 400 ms hasta el final");
}

#[test]
fn busqueda_reproduciendo_sigue_igual() {
    let a = wav(44_100, 441_000, 7, None);
    let referencia = decodificado(&a, "wav");
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(44_100));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    assert!(s.buscar(7_000));
    esperar(|| s.buscar_ms.load(Relaxed) == decodificador::SIN_BUSQUEDA, "búsqueda atendida");
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    // Lo último que sonó es el final del archivo, sin duplicados (desde 7 s exactos).
    // Bloque 7: los primeros 8 ms (352 frames) entran con fundido, después es exacto.
    let n = referencia.len() - 308_700 * 2;
    let total = r[0].consumido.len();
    let cola = &r[0].consumido[total - n..];
    let fundido = 352 * 2;
    comparar(&cola[fundido..], &referencia[308_700 * 2 + fundido..], "cola tras buscar sonando");
    for (i, (o, e)) in cola[..fundido].iter().zip(&referencia[308_700 * 2..]).enumerate() {
        let g = (i / 2 + 1) as f64 / 352.0;
        assert!((*o as f64 - *e as f64 * g).abs() <= 1.0, "fundido de entrada, muestra {i}: {o} vs {e}·{g}");
    }
}


/// 0.21.0: una búsqueda más allá del final no deja la sesión muda esperando una marca: la pista
/// termina ahí y la siguiente suena completa; sin siguiente, la sesión se completa
#[test]
fn busqueda_mas_alla_del_final_pasa_a_la_siguiente() {
    let flac = std::fs::read(crate::pruebas_formatos::ruta("flac10s.flac")).unwrap();
    let b = wav(44_100, 44_100, 12, None);
    let ref_b = decodificado(&b, "wav");
    for con_siguiente in [true, false] {
        let s = sin_remuestreo();
        let (reg, h) = arrancar(&s, fuente(1, flac.clone(), "flac"), Some(44_100));
        esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
        if con_siguiente {
            s.preparar_siguiente(fuente(2, b.clone(), "wav"));
        }
        assert!(s.buscar(12_000));
        esperar_fin(&s, h);
        assert_eq!(s.estado(), EstadoPipeline::Completado);
        assert!(codigos(&s).contains(&"BUSQUEDA_FALLIDA"));
        assert!(codigos(&s).contains(&"BUSQUEDA_COMPLETADA"), "la búsqueda no queda pendiente");
        if con_siguiente {
            assert_eq!(s.token_actual.load(Relaxed), 2);
            let r = reg.lock().unwrap();
            let cola = &r[0].consumido[r[0].consumido.len() - ref_b.len()..];
            let fundido = 352 * 2; // entra con el fundido de una búsqueda sonando
            comparar(&cola[fundido..], &ref_b[fundido..], "la siguiente suena completa");
        }
    }
}

/// 0.24.0: con un ms enorme se busca en el final de la pista que suena, y sigue la siguiente
#[test]
fn buscar_un_ms_enorme_es_ir_al_final() {
    let b = wav(44_100, 44_100, 12, None);
    let s = sin_remuestreo();
    let (_, h) = arrancar(&s, fuente(1, wav(44_100, 441_000, 11, None), "wav"), Some(44_100));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    s.preparar_siguiente(fuente(2, b, "wav"));
    assert!(s.buscar(u64::MAX / 2));
    esperar_fin(&s, h);
    assert_eq!((s.estado(), s.token_actual.load(Relaxed)), (EstadoPipeline::Completado, 2));
    assert!(s.errores_pistas.lock().unwrap().is_empty());
}

// ---------- Pausa larga (0.4.2): esperas con condición y salida en reposo ----------

/// Pausa como lo hace la app (nativePausar): marca y despierta al hilo
fn pausar(s: &Sesion, pausa: bool) {
    s.compartido.pausa.store(pausa, Relaxed);
    s.despertar();
}

fn reposos(reg: &Registro) -> (usize, usize) {
    let r = reg.lock().unwrap();
    (r[0].reposos, r[0].reanudaciones)
}

#[test]
fn en_pausa_el_hilo_de_la_sesion_casi_no_despierta() {
    // Antes: con el búfer lleno en pausa, el hilo despertaba cada 3 ms (~330 veces/s)
    let a = wav(44_100, 441_000, 21, None);
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(44_100));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    pausar_con_bufer_lleno(&s, &reg);
    let antes = s.metricas.esperas_bufer_lleno.load(Relaxed);
    std::thread::sleep(Duration::from_millis(1_000));
    let en_un_segundo = s.metricas.esperas_bufer_lleno.load(Relaxed) - antes;
    assert!(en_un_segundo <= 6, "en 1 s de pausa el hilo despertó {en_un_segundo} veces");
    s.parar.store(true, Relaxed);
    s.despertar();
    h.join().unwrap();
}

#[test]
fn pausa_larga_pone_la_salida_en_reposo_y_al_reanudar_sigue_exacta() {
    let (a, b) = (wav(44_100, 150_000, 22, None), wav(44_100, 60_000, 23, None));
    let esperado = [decodificado(&a, "wav"), decodificado(&b, "wav")].concat();
    let s = sin_remuestreo();
    s.reposo_tras_ms.store(150, Relaxed);
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(44_100));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    pausar(&s, true);
    esperar(|| reposos(&reg).0 == 1, "la salida entra en reposo");
    let al_reposar = consumidos(&reg);
    std::thread::sleep(Duration::from_millis(200));
    assert_eq!(consumidos(&reg), al_reposar, "en reposo no hay callbacks");
    assert!(codigos(&s).contains(&"SALIDA_EN_REPOSO"));

    pausar(&s, false);
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "reanudar no reabre la salida");
    assert_eq!((r[0].reposos, r[0].reanudaciones), (1, 1));
    // Exactamente A seguido de B: nada perdido ni repetido por el reposo, gapless intacto
    comparar(&r[0].consumido, &esperado, "A+B con una pausa larga");
    assert_eq!(s.metricas.subdesbordamientos_motor.load(Relaxed), 0);
    assert_eq!(s.transiciones.lock().unwrap()[0]["tipo"], "GAPLESS");
    assert!(codigos(&s).contains(&"SALIDA_REANUDADA"));
}

#[test]
fn pausa_corta_no_toca_la_salida() {
    let a = wav(44_100, 60_000, 24, None);
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(44_100));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    pausar(&s, true);
    std::thread::sleep(Duration::from_millis(300)); // reposo predeterminado: 10 s
    pausar(&s, false);
    esperar_fin(&s, h);
    assert_eq!(reposos(&reg), (0, 0));
}

#[test]
fn busqueda_en_reposo_tira_el_bufer_y_suena_desde_la_posicion_nueva() {
    let a = wav(44_100, 441_000, 25, None); // 10 s
    let referencia = decodificado(&a, "wav");
    let s = sin_remuestreo();
    s.reposo_tras_ms.store(150, Relaxed);
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(44_100));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    pausar(&s, true);
    esperar(|| reposos(&reg).0 == 1, "la salida entra en reposo");
    let al_reposar = consumidos(&reg);

    assert!(s.buscar(6_000));
    esperar(|| s.buscar_ms.load(Relaxed) == decodificador::SIN_BUSQUEDA, "búsqueda atendida en reposo");
    esperar(|| s.posicion_ms() == 6_000, "posición nueva");
    assert_eq!(consumidos(&reg), al_reposar, "buscar en pausa no hace sonar nada");
    // Tras buscar, la pausa sigue y la salida vuelve al reposo
    esperar(|| reposos(&reg).0 == 2, "vuelve al reposo");

    pausar(&s, false);
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    comparar(&r[0].consumido[al_reposar * 2..], &referencia[264_600 * 2..], "audio tras buscar en reposo");
}

#[test]
fn detener_en_reposo_termina_enseguida() {
    let a = wav(44_100, 441_000, 26, None);
    let s = sin_remuestreo();
    s.reposo_tras_ms.store(100, Relaxed);
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(44_100));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    pausar(&s, true);
    esperar(|| reposos(&reg).0 == 1, "la salida entra en reposo");
    let t = Instant::now();
    s.parar.store(true, Relaxed);
    s.despertar();
    h.join().unwrap();
    assert!(t.elapsed() < Duration::from_millis(200), "tardó {:?} en detenerse", t.elapsed());
}

#[test]
fn si_la_salida_no_vuelve_a_arrancar_se_marca_desconectada() {
    let a = wav(44_100, 441_000, 27, None);
    let s = sin_remuestreo();
    s.reposo_tras_ms.store(100, Relaxed);
    let fallar = Arc::new(AtomicBool::new(false));
    let (reg, h) = arrancar_con(&s, fuente(1, a, "wav"), Some(44_100), fallar.clone());
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    pausar(&s, true);
    esperar(|| reposos(&reg).0 == 1, "la salida entra en reposo");
    fallar.store(true, Relaxed);
    pausar(&s, false);
    // La app ve salida_desconectada y abre una sesión nueva en la misma posición
    esperar(|| s.foto()["salida_desconectada"] == true, "salida marcada desconectada");
    assert!(s.metricas.errores_salida.load(Relaxed) >= 1);
    s.parar.store(true, Relaxed);
    s.despertar();
    h.join().unwrap();
}

/// 0.34.2: con cualquier error de AAudio, o si falla el callback, el flujo ya no suena. Antes solo contaba
/// la desconexión: con los otros, 8 s de silencio y se saltaba la canción
#[test]
fn cualquier_error_de_la_salida_pide_abrir_otra() {
    for error in [1, 2, crate::salida::ERROR_BACKEND_PANICO] {
        let s = sin_remuestreo();
        assert_eq!(s.foto()["salida_desconectada"], false);
        s.compartido.error_backend.store(error, Relaxed);
        assert_eq!(s.foto()["salida_desconectada"], true, "foto, error {error}");
        assert_eq!(s.foto_ligera()["salida_desconectada"], true, "foto ligera, error {error}");
    }
}

/// 0.34.2: mientras Android reinicia su audio no abre nada; al volver, la canción suena entera y en el
/// formato que tocaba
#[test]
fn si_android_no_abre_nada_por_un_momento_se_espera() {
    use crate::salida::codigos::FORMATO_FLOTANTE;
    static PETICIONES: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
    let a = wav(48_000, 20_000, 28, None);
    let s = con_plan(plan_flotante());
    // Las dos primeras vueltas fallan enteras: 3 formatos, con y sin FAST
    let (reg, h) = arrancar_rechazando(&s, fuente(1, a, "wav"), Some(48_000), |_| PETICIONES.fetch_add(1, Relaxed) < 12);
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    assert_eq!((r.len(), r[0].formato, r[0].consumido.len()), (1, FORMATO_FLOTANTE, 40_000));
    assert!(!codigos(&s).contains(&"FORMATO_SALIDA_DEGRADADO"));
}

/// Detener mientras se espera a Android no aguarda a que acaben los intentos
#[test]
fn detener_mientras_se_espera_a_android() {
    let s = con_plan(plan_mezclador());
    let (_, h) = arrancar_rechazando(&s, fuente(1, wav(48_000, 20_000, 29, None), "wav"), Some(48_000), |_| true);
    let espera = |s: &Sesion| registro().de_sesion(s.id).iter().any(|e| e.datos.as_ref().is_some_and(|d| d["espera_ms"] == 1_000));
    esperar(|| espera(&s), "la espera más larga");
    let t = Instant::now();
    s.parar.store(true, Relaxed);
    s.despertar();
    h.join().unwrap();
    assert!(t.elapsed() < Duration::from_millis(500), "tardó {:?}", t.elapsed());
}

// ---------- Plan de salida (0.12.0, bloque 3; desde 0.13.0 solo el mezclador) ----------

use crate::salida::codigos::{RENDIMIENTO_BAJA_LATENCIA, RENDIMIENTO_NINGUNO};
use crate::salida::plan::PlanSalida;

/// El mezclador a 48 kHz (lo más común en Android)
fn plan_mezclador() -> PlanSalida {
    PlanSalida { mezclador_hz: Some(48_000), dispositivo: Some("ALTAVOZ".into()), dispositivo_id: Some(2), ..Default::default() }
}

/// El mezclador a otra frecuencia: p. ej. 96 kHz, un DAC USB que sigue la tasa de lo que
/// recibe. Lo usan las pruebas que necesitan más trabajo de SoXR que 44.1 → 48 kHz.
fn plan_mezclador_a(hz: u32) -> PlanSalida {
    PlanSalida { mezclador_hz: Some(hz), dispositivo: Some("USB".into()), dispositivo_id: Some(22), ..plan_mezclador() }
}

/// Mezclador de 16 bits (teléfono con perfil medido de 16 bits): salida en entero de 16 con dither TPDF
fn plan_16() -> PlanSalida {
    PlanSalida { bits_16: true, ..plan_mezclador() }
}

fn con_plan(plan: PlanSalida) -> Arc<Sesion> {
    // La app manda «Ninguno»: con plan el motor usa SoXR muy alta de todos modos
    let s = Sesion::nueva(Backend::AAudio, Remuestreador::Ninguno);
    s.fijar_plan(Some(plan));
    s
}

/// Con el mezclador las dos familias (44.1 y 48 kHz) van a la misma frecuencia: nunca se
/// reabre y el paso es gapless
#[test]
fn el_mezclador_es_gapless_entre_familias() {
    let (a, b) = (wav(44_100, 20_000, 5, None), wav(88_200, 20_000, 909, None));
    let esperado = [
        remuestreado(&decodificado_f64(&a, "wav"), SOXR, 44_100, 48_000),
        remuestreado(&decodificado_f64(&b, "wav"), SOXR, 88_200, 48_000),
    ].concat();
    let s = con_plan(plan_mezclador());
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "con el mezclador nunca se reabre");
    assert_eq!(r[0].frecuencia, 48_000);
    assert_eq!(r[0].rendimiento, RENDIMIENTO_BAJA_LATENCIA, "el mezclador va por FAST");
    comparar(&r[0].consumido, &esperado, "A (44.1→48) + B (88.2→48)");
    assert_eq!(s.transiciones.lock().unwrap()[0]["tipo"], "GAPLESS");
    assert!(!codigos(&s).contains(&"REINICIALIZACION_BACKEND"));
    let ruta = s.ruta_salida();
    assert_eq!(ruta["ruta"], "MEZCLADOR");
    assert_eq!(ruta["frecuencia"], 48_000);
    assert_eq!(ruta["volumen"], "SISTEMA_EN_EL_MEZCLADOR");
    assert!(ruta.get("alterna").is_none() && ruta.get("frecuencia_directa").is_none());
}

/// Tres familias seguidas (44.1, 88.2 y 48 kHz): la misma salida para todas, sin reabrir
#[test]
fn el_mezclador_no_reabre_al_cambiar_de_familia() {
    let (a, b, c) = (wav(44_100, 15_000, 1, None), wav(88_200, 15_000, 2, None), wav(48_000, 15_000, 3, None));
    let s = con_plan(plan_mezclador());
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar(|| s.token_decodificando.load(Relaxed) == 2, "decodificando B");
    s.preparar_siguiente(fuente(3, c, "wav"));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    assert_eq!(r.iter().map(|x| x.frecuencia).collect::<Vec<_>>(), vec![48_000]);
    assert!(s.transiciones.lock().unwrap().iter().all(|t| t["tipo"] == "GAPLESS"));
    assert!(!codigos(&s).contains(&"REINICIALIZACION_BACKEND"));
}

#[test]
fn baja_latencia_rechazada_reintenta_sin_fast() {
    let a = wav(48_000, 10_000, 11, None);
    let s = con_plan(plan_mezclador());
    let (reg, h) = arrancar_rechazando(&s, fuente(1, a.clone(), "wav"), Some(48_000), |p| p.rendimiento == RENDIMIENTO_BAJA_LATENCIA);
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1);
    assert_eq!(r[0].rendimiento, RENDIMIENTO_NINGUNO);
    // 48 kHz al mezclador de 48 kHz: sin conversión
    comparar(&r[0].consumido, &decodificado(&a, "wav"), "A sin convertir");
    assert!(codigos(&s).contains(&"SALIDA_REINTENTO"));
}

/// AudioTrack elegido: se abre una vez, sin pedir baja latencia, y el motor dice por dónde sale
#[test]
fn audiotrack_elegido_sale_por_el() {
    let a = wav(48_000, 10_000, 11, None);
    let s = con_plan(PlanSalida { audiotrack: true, ..plan_mezclador() });
    let (reg, h) = arrancar_rechazando(&s, fuente(1, a.clone(), "wav"), Some(48_000), |p| p.backend != Backend::AudioTrack);
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    assert_eq!((r.len(), r[0].rendimiento), (1, RENDIMIENTO_NINGUNO));
    comparar(&r[0].consumido, &decodificado(&a, "wav"), "igual que por AAudio");
    assert_eq!(s.foto()["backend"], "AUDIOTRACK");
    let c = &s.foto_ligera()["cadena"];
    assert_eq!((c["backend"].as_str(), c["mezclador_hz"].as_u64()), (Some("AUDIOTRACK"), Some(48_000)));
}

/// Si AudioTrack no abre, suena por AAudio, con baja latencia, sin esperar y diciéndolo
#[test]
fn si_audiotrack_no_abre_se_sale_por_aaudio() {
    let a = wav(48_000, 10_000, 11, None);
    let s = con_plan(PlanSalida { audiotrack: true, ..plan_flotante() });
    let (reg, h) = arrancar_rechazando(&s, fuente(1, a, "wav"), Some(48_000), |p| p.backend == Backend::AudioTrack);
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    assert_eq!((r.len(), r[0].rendimiento, r[0].formato), (1, RENDIMIENTO_BAJA_LATENCIA, crate::salida::codigos::FORMATO_FLOTANTE));
    let c = codigos(&s);
    assert_eq!(c.iter().filter(|x| **x == "AUDIOTRACK_NO_ABRIO").count(), 1);
    assert!(!c.contains(&"FORMATO_SALIDA_DEGRADADO") && !c.contains(&"SALIDA_REINTENTO"));
    assert_eq!(s.foto()["backend"], "AAUDIO_NATIVO");
}

/// Una frecuencia que AudioTrack no admite (no pasa de 192 kHz) baja a la del mezclador, sin dejar AudioTrack
#[test]
fn audiotrack_sin_esa_frecuencia_va_a_la_del_mezclador() {
    let s = con_plan(PlanSalida { audiotrack: true, frecuencia_fija: Some(384_000), ..plan_mezclador() });
    let (reg, h) = arrancar_rechazando(&s, fuente(1, wav(48_000, 10_000, 11, None), "wav"), Some(48_000),
        |p| p.backend != Backend::AudioTrack || p.frecuencia > 192_000);
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    assert_eq!(reg.lock().unwrap()[0].frecuencia, 48_000);
    let c = codigos(&s);
    assert!(c.contains(&"FRECUENCIA_SALIDA_DEGRADADA") && !c.contains(&"AUDIOTRACK_NO_ABRIO"));
}

#[test]
fn mezclador_siempre_a_su_frecuencia() {
    let (a, b) = (wav(96_000, 20_000, 21, None), wav(44_100, 10_000, 22, None));
    let esperado = [
        remuestreado(&decodificado_f64(&a, "wav"), SOXR, 96_000, 48_000),
        remuestreado(&decodificado_f64(&b, "wav"), SOXR, 44_100, 48_000),
    ].concat();
    let s = con_plan(plan_mezclador());
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(44_100));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "misma frecuencia de salida: gapless");
    assert_eq!(r[0].frecuencia, 48_000, "la del plan, no la del sondeo de la sesión");
    comparar(&r[0].consumido, &esperado, "A (96→48) + B (44.1→48)");
    assert_eq!(s.ruta_salida()["volumen"], "SISTEMA_EN_EL_MEZCLADOR");
}

/// WAV PCM 16 bits estéreo con una onda cuadrada a escala completa (±32767): al
/// remuestrearla aparecen picos entre muestras sobre 0 dBFS (Gibbs, ~+0.8 dB)
fn wav_cuadrada(frecuencia: u32, frames: u32, periodo: u32) -> Vec<u8> {
    let mut v = Vec::new();
    v.extend_from_slice(b"RIFF");
    v.extend_from_slice(&(36 + frames * 4).to_le_bytes());
    v.extend_from_slice(b"WAVEfmt ");
    v.extend_from_slice(&16u32.to_le_bytes());
    v.extend_from_slice(&1u16.to_le_bytes());
    v.extend_from_slice(&2u16.to_le_bytes());
    v.extend_from_slice(&frecuencia.to_le_bytes());
    v.extend_from_slice(&(frecuencia * 4).to_le_bytes());
    v.extend_from_slice(&4u16.to_le_bytes());
    v.extend_from_slice(&16u16.to_le_bytes());
    v.extend_from_slice(b"data");
    v.extend_from_slice(&(frames * 4).to_le_bytes());
    for i in 0..frames {
        let x: i16 = if (i / (periodo / 2)) % 2 == 0 { 32_767 } else { -32_767 };
        v.extend_from_slice(&x.to_le_bytes());
        v.extend_from_slice(&x.to_le_bytes());
    }
    v
}

/// WAV PCM 24 bits estéreo a partir de muestras f64 (mismo valor en los dos canales)
pub(crate) fn wav_24(frecuencia: u32, muestras: &[f64]) -> Vec<u8> {
    let frames = muestras.len() as u32;
    let mut v = Vec::new();
    v.extend_from_slice(b"RIFF");
    v.extend_from_slice(&(36 + frames * 6).to_le_bytes());
    v.extend_from_slice(b"WAVEfmt ");
    v.extend_from_slice(&16u32.to_le_bytes());
    v.extend_from_slice(&1u16.to_le_bytes());
    v.extend_from_slice(&2u16.to_le_bytes());
    v.extend_from_slice(&frecuencia.to_le_bytes());
    v.extend_from_slice(&(frecuencia * 6).to_le_bytes());
    v.extend_from_slice(&6u16.to_le_bytes());
    v.extend_from_slice(&24u16.to_le_bytes());
    v.extend_from_slice(b"data");
    v.extend_from_slice(&(frames * 6).to_le_bytes());
    for x in muestras {
        let n = (x * 8_388_607.0).round() as i32;
        for _ in 0..2 { v.extend_from_slice(&n.to_le_bytes()[..3]); }
    }
    v
}

/// Pico (valor absoluto máximo) tras remuestrear SIN margen
fn pico_sin_margen(pcm: &[f64], de: u32, a: u32) -> f64 {
    let mut c = crate::remuestreo::crear(SOXR, de, a).unwrap().unwrap();
    let mut out = Vec::new();
    c.procesar(pcm, &mut out).unwrap();
    c.vaciar(&mut out).unwrap();
    out.iter().fold(0f64, |m, v| m.max(v.abs()))
}

#[test]
fn margen_predeterminado_evita_recortar_los_picos_entre_muestras() {
    // Cuadrada de 1 kHz limitada en banda (armónicos impares bajo 20 kHz) normalizada a un
    // pico de muestra de −0.01 dBFS: como un master muy comprimido. Entre muestras pasa de 0 dBFS.
    let fs = 44_100u32;
    let crudo: Vec<f64> = (0..20_000).map(|i| {
        let t = i as f64 / fs as f64;
        (1..20).step_by(2).map(|k| (2.0 * std::f64::consts::PI * 1_000.0 * k as f64 * t).sin() / k as f64).sum::<f64>()
    }).collect();
    let max = crudo.iter().fold(0f64, |m, v| m.max(v.abs()));
    let senal: Vec<f64> = crudo.iter().map(|v| v / max * 0.998_85).collect();
    let a = wav_24(fs, &senal);
    let pcm = decodificado_f64(&a, "wav");
    let pico = pico_sin_margen(&pcm, fs, 96_000);
    eprintln!("Pico entre muestras sin margen: {:+.2} dBFS", 20.0 * pico.log10());
    assert!(pico > 1.0, "la prueba necesita picos sobre 0 dBFS (pico {pico})");
    assert!(pico < 10f64.powf(1.0 / 20.0), "el margen de 1 dB debe alcanzar (pico {pico})");
    // Con el margen de la sesión (mezclador a 96 kHz: a 48 kHz casi no se ven los picos entre
    // muestras de esta señal): nada se recorta
    let s = con_plan(plan_mezclador_a(96_000));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert!(!codigos(&s).contains(&"MUESTRAS_SATURADAS"), "con −3 dB no debe recortarse");
    comparar(&reg.lock().unwrap()[0].consumido, &remuestreado(&pcm, SOXR, fs, 96_000), "con margen");
    let foto = s.foto();
    assert_eq!(foto["remuestreo"]["margen_db"], -3.0);
    assert_eq!(foto["remuestreo"]["margen_pedido_db"], -3.0);
    assert_eq!(foto["remuestreo"]["limitador"], true);
    assert_eq!(foto["remuestreo"]["muestras_limitadas"], 0, "bajo el techo el limitador no toca nada");
    // Pico medido en f64 tras SoXR y el margen: el de antes menos 3 dB, sin recortes
    let esperado_db = 20.0 * pico.log10() - 3.0;
    let medido = foto["remuestreo"]["pico_dbfs"].as_f64().unwrap();
    assert!((medido - esperado_db).abs() < 0.01, "pico {medido:.3} dBFS, se esperaba {esperado_db:.3}");
    assert!(medido < 0.0);
    assert_eq!(foto["remuestreo"]["muestras_saturadas"], 0);
    assert_eq!(foto["metricas"]["nivel"]["muestras_saturadas"], 0);
    assert!((foto["metricas"]["nivel"]["pico_dbfs"].as_f64().unwrap() - medido).abs() < 1e-9, "una sola pista: sesión = pista");
    let conv = foto["conversiones"].as_array().unwrap().iter().map(|c| c.as_str().unwrap().to_string()).collect::<Vec<_>>();
    assert!(conv.iter().any(|c| c.starts_with("Margen de −3.0 dB")), "{conv:?}");
    assert!(conv.iter().any(|c| c.starts_with("Limitador suave con anticipación")), "{conv:?}");
}

#[test]
fn el_limitador_evita_recortar_el_peor_caso() {
    // Cuadrada SIN limitar en banda a escala completa: el peor caso sintético (+3 dBFS
    // entre muestras). El margen de −3 dB no alcanza del todo: el limitador baja lo que
    // pasa del techo, sin recortar.
    let a = wav_cuadrada(44_100, 20_000, 44);
    let pico = pico_sin_margen(&decodificado_f64(&a, "wav"), 44_100, 48_000);
    eprintln!("Pico de la cuadrada sin limitar: {:+.2} dBFS", 20.0 * pico.log10());
    assert!(20.0 * pico.log10() - 3.0 > crate::limitador::TECHO_DBFS, "con el margen aún pasa del techo");
    let s = con_plan(plan_mezclador());
    let (_reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert!(!codigos(&s).contains(&"MUESTRAS_SATURADAS"));
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let foto = s.foto();
    assert_eq!(foto["remuestreo"]["muestras_saturadas"], 0);
    let limitadas = foto["remuestreo"]["muestras_limitadas"].as_u64().unwrap();
    assert!(limitadas > 0);
    assert_eq!(foto["metricas"]["nivel"]["muestras_limitadas"].as_u64().unwrap(), limitadas);
    let pico_db = foto["remuestreo"]["pico_dbfs"].as_f64().unwrap();
    assert!(pico_db <= crate::limitador::TECHO_DBFS + 1e-6, "pico final {pico_db:.2} dBFS");
    let previo = foto["remuestreo"]["pico_previo_dbfs"].as_f64().unwrap();
    assert!((previo - (20.0 * pico.log10() - 3.0)).abs() < 0.01, "pico antes del limitador {previo:.2} dBFS");
}

#[test]
fn sin_limitador_ni_margen_el_recorte_queda_registrado() {
    let a = wav_cuadrada(44_100, 20_000, 45);
    let pico = pico_sin_margen(&decodificado_f64(&a, "wav"), 44_100, 48_000);
    let s = con_plan(plan_mezclador());
    let mut p = pedir_rg(ModoRg::Apagado, None).unwrap();
    p.margen_db = 0.0;
    p.limitador = false;
    let (_reg, h) = arrancar(&s, fuente(1, a, "wav").con_ganancia(Some(p)), Some(48_000));
    esperar_fin(&s, h);
    assert!(codigos(&s).contains(&"MUESTRAS_SATURADAS"));
    assert_eq!(s.estado(), EstadoPipeline::Completado, "recortar no interrumpe la reproducción");
    let foto = s.foto();
    assert_eq!(foto["remuestreo"]["margen_db"], 0.0);
    assert_eq!(foto["remuestreo"]["limitador"], false);
    assert!(foto["remuestreo"]["muestras_saturadas"].as_u64().unwrap() > 0);
    assert_eq!(foto["remuestreo"]["muestras_limitadas"], 0);
    let pico_db = foto["remuestreo"]["pico_dbfs"].as_f64().unwrap();
    assert!((pico_db - 20.0 * pico.log10()).abs() < 0.01, "pico {pico_db:.2} dBFS");
}

// ---------- Plan calculado en segundo plano (la app no bloquea su interfaz) ----------

#[test]
fn plan_pendiente_se_espera_antes_de_abrir_la_salida() {
    let a = wav(44_100, 10_000, 31, None);
    let s = Sesion::nueva(Backend::AAudio, Remuestreador::Ninguno);
    s.marcar_plan_pendiente();
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(44_100));
    std::thread::sleep(Duration::from_millis(150));
    assert!(reg.lock().unwrap().is_empty(), "sin plan todavía: la salida no se abre");
    s.fijar_plan(Some(plan_mezclador()));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1);
    assert_eq!(r[0].frecuencia, 48_000, "la del plan que llegó tarde, no la del archivo");
    comparar(&r[0].consumido, &remuestreado(&decodificado_f64(&a, "wav"), SOXR, 44_100, 48_000), "A al mezclador");
    assert!(codigos(&s).contains(&"PLAN_RECIBIDO"));
}

#[test]
fn si_el_plan_no_llega_sigue_sin_plan() {
    let a = wav(44_100, 10_000, 32, None);
    let s = Sesion::nueva(Backend::AAudio, Remuestreador::Ninguno);
    s.espera_plan_ms.store(100, Relaxed);
    s.marcar_plan_pendiente();
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    assert_eq!(r[0].frecuencia, 44_100, "sin plan ni remuestreo: la frecuencia del archivo");
    comparar(&r[0].consumido, &decodificado(&a, "wav"), "A sin convertir");
    assert!(codigos(&s).contains(&"PLAN_NO_LLEGO"));
    assert_eq!(s.ruta_salida()["ruta"], "SIN_PLAN");
}

// ---------- ReplayGain (bloque 4) ----------

use crate::replaygain::{Analisis, ModoRg, PeticionGanancia};

fn archivo_rg(nombre: &str) -> Vec<u8> {
    std::fs::read(format!("{}/pruebas/replaygain/{nombre}", env!("CARGO_MANIFEST_DIR"))).unwrap()
}

fn pedir_rg(modo: ModoRg, analisis: Option<Analisis>) -> Option<PeticionGanancia> {
    Some(PeticionGanancia { modo, preamp_db: 0.0, referencia_lufs: -18.0, analisis, margen_db: -3.0, limitador: true, eq_adaptativo_db: None, eq_perfil: None, eq: None, crossfade_ms: 0, tramo: None })
}

/// Lo decodificado con una ganancia en f64 y convertido a 32 bits (sin remuestreo)
fn con_ganancia(pcm: &[f64], db: f64) -> Vec<i32> {
    let f = 10f64.powf(db / 20.0);
    a_enteros(&pcm.iter().map(|x| x * f).collect::<Vec<_>>())
}

fn sonar(bytes: Vec<u8>, ext: &str, ganancia: Option<PeticionGanancia>) -> (Arc<Sesion>, Vec<i32>) {
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, fuente(1, bytes, ext).con_ganancia(ganancia), Some(44_100));
    esperar_fin(&s, h);
    let consumido = reg.lock().unwrap()[0].consumido.clone();
    (s, consumido)
}

/// ReplayGain sube la señal y no se conoce su pico (R128 de Opus, +6 dB y +5 dB más por pasar
/// de −23 a −18 LUFS, sobre un tono a −0.5 dBFS): sin remuestreo ni EQ el limitador entra, la
/// lista de conversiones lo dice y ninguna muestra satura, en entero 16, entero 32 y float
#[test]
fn rg_positivo_sin_pico_no_satura_en_16_32_ni_float() {
    let bytes = archivo_rg("r128_positivo.opus");
    let techo = 10f64.powf(crate::limitador::TECHO_DBFS / 20.0);
    for (plan, salida) in [(plan_16(), "entero 16"), (plan_mezclador(), "entero 32"), (plan_flotante(), "float")] {
        let flotante = plan.flotante;
        let s = con_plan(plan);
        let (reg, h) = arrancar(&s, fuente(1, bytes.clone(), "opus").con_ganancia(pedir_rg(ModoRg::Pista, None)), Some(48_000));
        esperar_fin(&s, h);
        let consumido = reg.lock().unwrap()[0].consumido.clone();
        assert!(consumido.len() > 48_000, "{salida}");
        let pico = if flotante {
            flotantes(&consumido).iter().fold(0f64, |m, v| m.max(v.abs() as f64))
        } else {
            consumido.iter().fold(0f64, |m, v| m.max((*v as f64).abs() / 2_147_483_648.0))
        };
        // Bajo la escala completa. A 16 bits, el dither con noise shaping mueve cada muestra 8 LSB como mucho: 1.5 · (1 + Σ|c|)
        let margen = if salida == "entero 16" { 8.0 / 32_768.0 } else { 1e-4 };
        assert!(pico < techo + margen, "{salida}: pico {pico:.6} ({:.2} dBFS)", 20.0 * pico.log10());
        let foto = s.foto();
        let g = &foto["ganancia"];
        assert!(g["ganancia_db"].as_f64().unwrap() > 10.0, "{salida}: {g}");
        assert!(g["pico"].is_null(), "{salida}");
        assert_eq!(foto["remuestreo"]["muestras_saturadas"], 0, "{salida}");
        assert!(foto["remuestreo"]["muestras_limitadas"].as_u64().unwrap() > 0, "{salida}: el limitador trabajó");
        let conversiones = foto["origen"]["conversiones"].to_string() + &foto["conversiones"].to_string();
        assert!(conversiones.contains("Limitador suave") && conversiones.contains("no se conoce su pico"), "{salida}: {conversiones}");
    }
}

#[test]
fn rg_etiquetas_de_album_y_de_pista() {
    let flac = archivo_rg("rg.flac");
    let pcm = decodificado_f64(&flac, "flac");
    let (s, sono) = sonar(flac.clone(), "flac", pedir_rg(ModoRg::Album, None));
    comparar(&sono, &con_ganancia(&pcm, -7.5), "álbum −7.5 dB");
    let g = &s.foto()["ganancia"];
    assert_eq!(g["origen"], "ETIQUETA_ALBUM");
    assert_eq!(g["tiene_etiquetas"], true);
    assert!(codigos(&s).contains(&"GANANCIA_APLICADA"));
    let (s, sono) = sonar(flac, "flac", pedir_rg(ModoRg::Pista, None));
    comparar(&sono, &con_ganancia(&pcm, -6.2), "pista −6.2 dB");
    assert_eq!(s.foto()["ganancia"]["origen"], "ETIQUETA_PISTA");
    assert!(s.foto()["conversiones"].as_array().unwrap().iter().any(|c| c.as_str().unwrap().starts_with("ReplayGain −6.20 dB")));
}

#[test]
fn rg_sin_etiquetas_ni_analisis_no_cambia_nada() {
    let flac = archivo_rg("sin_rg.flac");
    let (s, sono) = sonar(flac.clone(), "flac", pedir_rg(ModoRg::Album, None));
    comparar(&sono, &decodificado(&flac, "flac"), "sin cambios");
    let g = &s.foto()["ganancia"];
    assert_eq!(g["origen"], "NINGUNO");
    assert_eq!(g["tiene_etiquetas"], false, "la app debe pedir el análisis");
    // Apagado: tampoco con etiquetas
    let (s, sono) = sonar(archivo_rg("rg.flac"), "flac", pedir_rg(ModoRg::Apagado, None));
    comparar(&sono, &decodificado(&archivo_rg("rg.flac"), "flac"), "apagado");
    assert_eq!(s.foto()["ganancia"]["origen"], "APAGADO");
}

#[test]
fn rg_sin_etiquetas_usa_el_analisis_guardado() {
    let flac = archivo_rg("sin_rg.flac");
    let analisis = Analisis { pista_lufs: -12.0, pista_pico: Some(0.51), album_lufs: None, album_pico: None };
    let (s, sono) = sonar(flac.clone(), "flac", pedir_rg(ModoRg::Album, Some(analisis)));
    comparar(&sono, &con_ganancia(&decodificado_f64(&flac, "flac"), -6.0), "análisis −6 dB");
    assert_eq!(s.foto()["ganancia"]["origen"], "ANALISIS_PISTA");
}

#[test]
fn rg_proteccion_de_pico_en_la_sesion() {
    // Patrón con pico de muestra 0.6408 y un análisis que pide +22 dB: se limita a +3.86 dB
    let a = wav(44_100, 15_000, 3, None);
    let pcm = decodificado_f64(&a, "wav");
    let pico = pcm.iter().fold(0f64, |m, v| m.max(v.abs()));
    let analisis = Analisis { pista_lufs: -40.0, pista_pico: Some(pico), album_lufs: None, album_pico: None };
    let (s, sono) = sonar(a, "wav", pedir_rg(ModoRg::Pista, Some(analisis)));
    let g = s.foto()["ganancia"].clone();
    assert_eq!(g["limitada_por_pico"], true);
    let db = g["ganancia_db"].as_f64().unwrap();
    assert!((db - (-20.0 * pico.log10())).abs() < 1e-9, "ganancia {db}");
    comparar(&sono, &con_ganancia(&pcm, db), "limitada por el pico");
    assert!(!codigos(&s).contains(&"MUESTRAS_SATURADAS"), "con el pico conocido no se recorta");
    let pico_salida = s.foto()["metricas"]["nivel"]["pico"].as_f64().unwrap();
    assert!(pico_salida <= 1.0 + 1e-12, "pico de salida {pico_salida}");
}

#[test]
fn rg_va_antes_del_margen_y_del_remuestreo() {
    let a = wav(44_100, 12_000, 8, None);
    let pcm = decodificado_f64(&a, "wav");
    let rg = 10f64.powf(-4.0 / 20.0);
    let con_rg: Vec<f64> = pcm.iter().map(|v| v * rg).collect();
    let s = con_plan(plan_mezclador());
    let analisis = Analisis { pista_lufs: -14.0, pista_pico: Some(0.7), album_lufs: None, album_pico: None };
    let (reg, h) = arrancar(&s, fuente(1, a, "wav").con_ganancia(pedir_rg(ModoRg::Pista, Some(analisis))), Some(48_000));
    esperar_fin(&s, h);
    // ReplayGain −4 dB → margen (−3 pedido: ReplayGain ya baja más, queda 0) → SoXR → limitador → 32 bits
    comparar(&reg.lock().unwrap()[0].consumido, &remuestreado_con(&con_rg, SOXR, 44_100, 48_000, 0.0), "RG antes del margen y de SoXR");
    assert_eq!(s.foto()["remuestreo"]["margen_db"], 0.0, "ReplayGain −4 dB ya cubre el margen de −3");
    let c = s.foto()["conversiones"].clone();
    let textos: Vec<&str> = c.as_array().unwrap().iter().map(|x| x.as_str().unwrap()).collect();
    let i_rg = textos.iter().position(|t| t.starts_with("ReplayGain")).unwrap();
    let i_margen = textos.iter().position(|t| t.starts_with("Margen")).unwrap();
    assert!(i_rg < i_margen, "{textos:?}");
}

/// Corrección 1 (0.12.0): con plan, la frecuencia del mezclador es la del plan (caché de la
/// app) y el motor no sondea; sin plan, usa el último sondeo una sola vez por sesión.
#[test]
fn con_plan_no_se_sondea_el_mezclador() {
    use std::sync::atomic::AtomicUsize;
    for (s, esperados) in [(con_plan(plan_mezclador()), 0), (Sesion::nueva(Backend::AAudio, SOXR), 1)] {
        let sondeos = Arc::new(AtomicUsize::new(0));
        let (s2, n) = (s.clone(), sondeos.clone());
        let reg: Registro = Arc::new(Mutex::new(Vec::new()));
        let reg2 = reg.clone();
        let a = wav(44_100, 4_000, 31, None);
        let h = std::thread::spawn(move || {
            let mut abrir = abrir_simulada(reg2, Arc::new(AtomicBool::new(false)), |_| false);
            let sondear = move || { n.fetch_add(1, Relaxed); Some(48_000) };
            correr_cadena(s2, fuente(1, a, "wav"), &sondear, &mut abrir);
        });
        esperar_fin(&s, h);
        assert_eq!(sondeos.load(Relaxed), esperados);
        assert_eq!(reg.lock().unwrap()[0].frecuencia, 48_000);
    }
}

/// Le pidieron parar mientras abría el archivo, y la salida puede ser ya de otra canción: no la abre, y termina como detenida
#[test]
fn si_ya_le_pidieron_parar_no_abre_la_salida() {
    let s = sin_remuestreo();
    s.parar.store(true, Relaxed);
    let (reg, h) = arrancar(&s, fuente(1, wav(44_100, 4_000, 31, None), "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(reg.lock().unwrap().len(), 0, "abrió la salida");
    assert_eq!(s.estado(), EstadoPipeline::Detenido);
    assert!(codigos(&s).contains(&"REPRODUCCION_DETENIDA"));
}

/// Lo mismo entre dos canciones de distinta frecuencia: si se detiene mientras acaba la primera, no abre la salida de la segunda
#[test]
fn detener_entre_dos_frecuencias_no_abre_la_segunda() {
    let s = sin_remuestreo();
    s.preparar_siguiente(fuente(2, wav(48_000, 20_000, 7, None), "wav"));
    let (reg, h) = arrancar(&s, fuente(1, wav(44_100, 40_000, 31, None), "wav"), Some(48_000));
    esperar(|| codigos(&s).contains(&"TRANSICION_INICIADA"), "la transición");
    s.parar.store(true, Relaxed);
    esperar_fin(&s, h);
    assert_eq!(reg.lock().unwrap().len(), 1, "abrió la salida de la segunda");
    assert_eq!(s.estado(), EstadoPipeline::Detenido);
}

/// Bloque 5a: Opus ya suena en la cadena completa (libopus), a 48 kHz sin remuestreo
#[test]
fn opus_suena_en_la_sesion() {
    let bytes = std::fs::read(std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/formatos/opus.opus")).unwrap();
    let esperado = decodificado(&bytes, "opus");
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, fuente(1, bytes, "opus"), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    assert_eq!(r[0].frecuencia, 48_000);
    comparar(&r[0].consumido, &esperado, "Opus");
    assert!(s.foto()["origen"]["decodificador"].as_str().unwrap().contains("libopus"));
}

/// Bloque 5a: APE y WavPack (decodificadores propios) en la cadena completa, encadenados sin cortes
#[test]
fn ape_y_wavpack_suenan_en_la_sesion_y_encadenan() {
    let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/formatos");
    let (ape, wv) = (std::fs::read(base.join("ape16.ape")).unwrap(), std::fs::read(base.join("wavpack16.wv")).unwrap());
    let esperado = [decodificado(&ape, "ape"), decodificado(&wv, "wv")].concat();
    let s = sin_remuestreo();
    s.preparar_siguiente(fuente(2, wv, "wv"));
    let (reg, h) = arrancar(&s, fuente(1, ape, "ape"), Some(44_100));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "misma frecuencia: gapless en la misma salida");
    comparar(&r[0].consumido, &esperado, "APE + WavPack");
    assert!(s.foto()["origen"]["decodificador"].as_str().unwrap().starts_with("libwavpack"));
}

/// Bloque 5a: DSD sigue el plan: SoXR 352.8 kHz → la frecuencia del mezclador (48 kHz, o
/// 96 kHz con un DAC USB que sigue la tasa).
#[test]
fn dsd_va_a_la_frecuencia_del_plan() {
    let f = 2_822_400;
    let bits = crate::dsd::pruebas::senal(f, 0.2, [1_000.0, 1_000.0], 0.4);
    let dsf = crate::dsd::pruebas::dsf(f, &bits);
    for (plan, salida, remuestrea) in [
        (plan_mezclador(), 48_000, true),
        (plan_mezclador_a(96_000), 96_000, true),
    ] {
        let s = con_plan(plan);
        let (reg, h) = arrancar(&s, fuente(1, dsf.clone(), "dsf"), Some(48_000));
        esperar_fin(&s, h);
        assert_eq!(s.estado(), EstadoPipeline::Completado);
        assert_eq!(reg.lock().unwrap()[0].frecuencia, salida);
        let foto = s.foto();
        assert_eq!(foto["remuestreo"]["estado"] == "ACTIVO", remuestrea, "{salida} Hz");
        assert_eq!(foto["origen"]["frecuencia"], 352_800);
        assert!(foto["origen"]["formato_muestra"].as_str().unwrap().starts_with("DSD64"));
    }
}

/// Amplitud del tono `hz` en un canal de una salida estéreo i32
fn amplitud_tono(consumido: &[i32], canal: usize, frecuencia: u32, hz: f64) -> f64 {
    let v: Vec<f64> = consumido.chunks_exact(2).map(|f| f[canal] as f64 / 2_147_483_648.0).collect();
    let v = &v[v.len() / 10..v.len() * 9 / 10];
    let w = 2.0 * std::f64::consts::PI * hz / frecuencia as f64;
    let (s, c) = v.iter().enumerate().fold((0.0, 0.0), |(s, c), (i, x)| (s + x * (w * i as f64).sin(), c + x * (w * i as f64).cos()));
    2.0 * (s * s + c * c).sqrt() / v.len() as f64
}

/// Bloque 5a: 5.1 → estéreo con coeficientes ITU según las posiciones del archivo
/// (FLAC 5.1(side): FL 200 Hz, FR 300, FC 400, LFE 50, SL 600, SR 700; seno de 1/8)
#[test]
fn downmix_itu_de_5_1_por_posiciones() {
    let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/formatos");
    let n = 1.0 + std::f64::consts::SQRT_2; // 1 + √½ + √½
    let (a, r) = (0.125, std::f64::consts::FRAC_1_SQRT_2);
    for (archivo, tolerancia) in [("cinco1.flac", 0.002), ("cinco1.ogg", 0.006)] {
        let ext = archivo.rsplit('.').next().unwrap();
        let s = sin_remuestreo();
        let (reg, h) = arrancar(&s, fuente(1, std::fs::read(base.join(archivo)).unwrap(), ext), Some(48_000));
        esperar_fin(&s, h);
        let foto = s.foto();
        let conv = foto["conversiones"].to_string();
        // FLAC y Vorbis declaran 5.1 con envolventes traseros (BL BR): mismo coeficiente que los laterales
        assert!(conv.contains("5.1 (FL FR FC LFE BL BR) → estéreo: downmix ITU-R BS.775"), "{archivo}: {conv}");
        assert!(conv.contains("LFE descartado") && conv.contains("normalizado −7.66 dB"), "{conv}");
        assert!(codigos(&s).contains(&"DOWNMIX_MULTICANAL"));
        assert_eq!(foto["origen"]["posiciones_canales"], "FL FR FC LFE BL BR");
        let c = &reg.lock().unwrap()[0].consumido;
        let medir = |canal, hz| amplitud_tono(c, canal, 48_000, hz);
        // Izquierda: FL + √½·FC + √½·SL; derecha: FR + √½·FC + √½·SR; LFE en ninguna
        for (canal, propio, envolvente, ajeno, ajeno_env) in [(0, 200.0, 600.0, 300.0, 700.0), (1, 300.0, 700.0, 200.0, 600.0)] {
            assert!((medir(canal, propio) - a / n).abs() < tolerancia, "{archivo} {canal}: frontal {:.4}", medir(canal, propio));
            assert!((medir(canal, 400.0) - a * r / n).abs() < tolerancia, "{archivo} {canal}: centro {:.4}", medir(canal, 400.0));
            assert!((medir(canal, envolvente) - a * r / n).abs() < tolerancia, "{archivo} {canal}: envolvente {:.4}", medir(canal, envolvente));
            assert!(medir(canal, ajeno) < tolerancia && medir(canal, ajeno_env) < tolerancia, "{archivo} {canal}: el otro lado se cuela");
            assert!(medir(canal, 50.0) < tolerancia, "{archivo} {canal}: LFE {:.4}", medir(canal, 50.0));
        }
    }
}

/// Bloque 5a: ReplayGain de los formatos nuevos en la sesión: APEv2 de WavPack (modo
/// álbum) y R128 de Opus (referencia −23 LUFS llevada a la de RG 2.0, −18)
#[test]
fn rg_de_wavpack_y_opus_en_la_sesion() {
    let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/replaygain");
    let s = sin_remuestreo();
    let (_reg, h) = arrancar(&s, fuente(1, std::fs::read(base.join("rg.wv")).unwrap(), "wv").con_ganancia(pedir_rg(ModoRg::Album, None)), Some(44_100));
    esperar_fin(&s, h);
    let g = &s.foto()["ganancia"];
    assert_eq!(g["origen"], "ETIQUETA_ALBUM");
    assert!((g["ganancia_db"].as_f64().unwrap() + 7.5).abs() < 1e-9);
    let s = sin_remuestreo();
    let (_reg, h) = arrancar(&s, fuente(1, std::fs::read(base.join("r128.opus")).unwrap(), "opus").con_ganancia(pedir_rg(ModoRg::Pista, None)), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado, "el Opus ya suena");
    let g = &s.foto()["ganancia"];
    assert_eq!(g["origen"], "ETIQUETA_PISTA");
    // R128_TRACK_GAIN −1587/256 dB a −23 LUFS → a −18 LUFS: +5 dB
    let esperado = -1587.0 / 256.0 + 5.0;
    assert!((g["ganancia_db"].as_f64().unwrap() - esperado).abs() < 1e-9, "{}", g["ganancia_db"]);
}

// ---------- Bloque 6, punto 1: paquetes enormes y lentos ----------

/// Subdesbordamientos del motor de una sesión terminada
fn subdesbordamientos(s: &Sesion) -> u64 {
    s.foto()["metricas"]["salida"]["subdesbordamientos_motor"].as_u64().unwrap_or(u64::MAX)
}

/// Paquetes de 400 000 frames (8.3 s a 48 kHz) que tardan 300 ms cada uno: sin adelanto,
/// el búfer (1 s; 0.2 s a la velocidad de la salida simulada) se vaciaba en cada paquete
#[test]
fn paquetes_enormes_y_lentos_a_48_khz_sin_cortes() {
    let lenta = crate::propios::pruebas::archivo_lento(48_000, 400_000, 3, 300);
    let s = con_plan(plan_mezclador());
    let (reg, h) = arrancar(&s, fuente(1, lenta, "prueba"), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    assert_eq!(r[0].frecuencia, 48_000);
    assert_eq!(r[0].consumido.len(), 1_200_000 * 2, "todo el audio, sin perder nada");
    assert_eq!(subdesbordamientos(&s), 0, "sin cortes");
}

/// Mezclador a 96 kHz: un paquete de 50 000 frames a 44.1 kHz da 108 843 frames al
/// remuestrear (más que el búfer de 96 000): antes se atoraba; ahora va en trozos
#[test]
fn paquete_mayor_que_el_bufer_sin_atorarse() {
    let lenta = crate::propios::pruebas::archivo_lento(44_100, 50_000, 3, 200);
    let s = con_plan(plan_mezclador_a(96_000));
    let (reg, h) = arrancar(&s, fuente(1, lenta, "prueba"), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    assert_eq!(r[0].frecuencia, 96_000);
    let esperados = (150_000f64 * 96_000.0 / 44_100.0) as i64;
    assert!((r[0].consumido.len() as i64 / 2 - esperados).abs() < 64, "{} frames", r[0].consumido.len() / 2);
    assert_eq!(subdesbordamientos(&s), 0, "sin cortes");
}

/// APE Extra High e Insane (Monkey's Audio c4000 / c5000) con el mezclador a 48 y a 96 kHz
#[test]
fn ape_extra_high_e_insane_sin_cortes_en_48_y_96_khz() {
    let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/formatos");
    for nombre in ["ape_extra.ape", "ape_insane.ape"] {
        let bytes = std::fs::read(base.join(nombre)).unwrap();
        for (plan, salida) in [(plan_mezclador(), 48_000), (plan_mezclador_a(96_000), 96_000)] {
            let s = con_plan(plan);
            let (reg, h) = arrancar(&s, fuente(1, bytes.clone(), "ape"), Some(48_000));
            esperar_fin(&s, h);
            assert_eq!(s.estado(), EstadoPipeline::Completado, "{nombre} a {salida}");
            assert_eq!(reg.lock().unwrap()[0].frecuencia, salida);
            assert_eq!(subdesbordamientos(&s), 0, "{nombre} a {salida} Hz");
        }
    }
}

// ---------- Bloque 6, punto 2: sesión atorada ----------

/// Una sesión que se atora (su primer paquete tarda 4 s; nada avanza) la cancela el
/// vigilante: SESION_ATORADA, error de la pista y estado final. Después, una sesión
/// normal suena completa.
#[test]
fn sesion_atorada_se_cancela_y_la_siguiente_suena() {
    let atorada = crate::propios::pruebas::archivo_lento(48_000, 48_000, 2, 4_000);
    let s = con_plan(plan_mezclador());
    let (_reg, h) = arrancar(&s, fuente(7, atorada, "prueba"), Some(48_000));
    let vigilada = s.clone();
    let vigia = std::thread::spawn(move || {
        let mut v = crate::sesion::Vigilante::default();
        let t0 = Instant::now();
        while t0.elapsed() < Duration::from_secs(10) {
            if v.revisar(&vigilada, Instant::now(), Duration::from_millis(800)) {
                return Some(t0.elapsed());
            }
            std::thread::sleep(Duration::from_millis(50));
        }
        None
    });
    let cuando = vigia.join().unwrap().expect("el vigilante debió declararla atorada");
    assert!(cuando < Duration::from_secs(3), "tardó {cuando:?}");
    assert_eq!(s.estado(), EstadoPipeline::ErrorFatal);
    assert!(codigos(&s).contains(&"SESION_ATORADA"));
    {
        let e = s.errores_pistas.lock().unwrap();
        assert!(e.iter().any(|x| x.token == 7 && x.codigo == "SESION_ATORADA" && x.categoria == "ERROR_DECODIFICACION"));
    }
    assert!(!s.compartido.reutilizable.load(Relaxed), "su salida no se reutiliza");
    esperar_fin(&s, h);
    // La siguiente, normal, suena completa
    let a = wav(48_000, 30_000, 8, None);
    let esperado = decodificado(&a, "wav");
    let s2 = sin_remuestreo();
    let (reg2, h2) = arrancar(&s2, fuente(8, a, "wav"), Some(48_000));
    esperar_fin(&s2, h2);
    assert_eq!(s2.estado(), EstadoPipeline::Completado);
    comparar(&reg2.lock().unwrap()[0].consumido, &esperado, "la sesión siguiente");
}

/// En pausa no avanza nada y no es estar atorada
#[test]
fn en_pausa_no_se_declara_atorada() {
    let s = sin_remuestreo();
    let a = wav(48_000, 200_000, 9, None);
    let (_reg, h) = arrancar(&s, fuente(9, a, "wav"), Some(48_000));
    esperar(|| s.estado() == EstadoPipeline::Reproduciendo, "suena");
    s.compartido.pausa.store(true, Relaxed);
    s.despertar();
    let mut v = crate::sesion::Vigilante::default();
    let t0 = Instant::now();
    while t0.elapsed() < Duration::from_millis(1_200) {
        assert!(!v.revisar(&s, Instant::now(), Duration::from_millis(300)));
        std::thread::sleep(Duration::from_millis(50));
    }
    s.parar.store(true, Relaxed);
    s.despertar();
    esperar_fin(&s, h);
    assert!(!codigos(&s).contains(&"SESION_ATORADA"));
}

/// Bloque 6, punto 11: DECODIFICADOR_CREADO dice quién decodifica de verdad
#[test]
fn el_evento_del_decodificador_dice_cual_es() {
    let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/formatos");
    let f = 2_822_400;
    let dsf = crate::dsd::pruebas::dsf(f, &crate::dsd::pruebas::senal(f, 0.05, [1_000.0, 1_000.0], 0.4));
    for (bytes, ext, esperado) in [
        (std::fs::read(base.join("ape16.ape")).unwrap(), "ape", "ape-decoder"),
        (dsf, "dsf", "DSD → PCM de Nepantla Core"),
        (std::fs::read(base.join("wavpack16.wv")).unwrap(), "wv", "libwavpack"),
        (std::fs::read(base.join("opus.opus")).unwrap(), "opus", "libopus"),
        (std::fs::read(base.join("alac16.m4a")).unwrap(), "m4a", "Symphonia"),
    ] {
        let s = sin_remuestreo();
        let (_reg, h) = arrancar(&s, fuente(1, bytes, ext), Some(48_000));
        esperar_fin(&s, h);
        let texto = registro().de_sesion(s.id).iter()
            .find(|e| e.codigo == crate::diagnostico::eventos::codigo::DECODIFICADOR_CREADO)
            .map(|e| e.descripcion.clone()).unwrap_or_default();
        assert!(texto.starts_with(&format!("Decodificador {esperado}")), "{ext}: {texto}");
        // APE, DSD y WavPack no pasan por Symphonia (Opus sí, con el adaptador de libopus)
        if matches!(ext, "ape" | "dsf" | "wv") {
            assert!(!texto.contains("Symphonia"), "{ext}: {texto}");
        }
    }
}

/// Bloque 6, punto 12: nivel RMS de la salida (pista y sesión), además del pico
#[test]
fn nivel_rms_de_la_salida() {
    // Seno de 1 kHz a 0.25 (−12.04 dBFS de pico): RMS = 0.25/√2 → −15.05 dBFS
    let s = sin_remuestreo();
    let (_reg, h) = arrancar(&s, fuente(1, crate::propios::pruebas::archivo_lento(48_000, 48_000, 2, 0), "prueba"), Some(48_000));
    esperar_fin(&s, h);
    let f = s.foto();
    let esperado = 20.0 * (0.25f64 / 2f64.sqrt()).log10();
    let pista = f["remuestreo"]["rms_dbfs"].as_f64().unwrap();
    let sesion = f["metricas"]["nivel"]["rms_dbfs"].as_f64().unwrap();
    assert!((pista - esperado).abs() < 0.01, "pista {pista:.3}");
    assert!((sesion - esperado).abs() < 0.01, "sesión {sesion:.3}");
    assert!((f["remuestreo"]["pico_dbfs"].as_f64().unwrap() - 20.0 * 0.25f64.log10()).abs() < 0.01);
    assert_eq!(crate::diagnostico::metricas::rms_dbfs(0.0, 10), None, "silencio");
}

// ---------- Bloque 7, punto 1: búsqueda con fundidos y sin cortes ----------

/// Mayor salto entre frames consecutivos de un canal (fracción de escala completa)
fn mayor_salto(consumido: &[i32]) -> f64 {
    let mut max = 0f64;
    for canal in 0..2 {
        let v: Vec<f64> = consumido.iter().skip(canal).step_by(2).map(|&x| x as f64 / 2_147_483_648.0).collect();
        for w in v.windows(2) {
            max = max.max((w[1] - w[0]).abs());
        }
    }
    max
}

/// Bloques de 200 000 frames (4.5 s a 44.1 kHz) que tardan 150 ms en decodificarse y el
/// mezclador a 96 kHz (×2.18 con SoXR): cada búsqueda obliga a decodificar un bloque
/// completo. Antes: el búfer se vaciaba de golpe y sonaban cortes (subdesbordamientos).
/// Ahora: fundido de salida, silencio, búfer relleno y fundido de entrada.
#[test]
fn busqueda_en_bloques_grandes_a_96_khz_sin_cortes_ni_escalones() {
    let lenta = crate::propios::pruebas::archivo_lento(44_100, 200_000, 10, 150);
    let s = con_plan(plan_mezclador_a(96_000));
    let (reg, h) = arrancar(&s, fuente(1, lenta, "prueba"), Some(48_000));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    let completadas = |s: &Sesion| codigos(s).iter().filter(|c| **c == "BUSQUEDA_COMPLETADA").count();
    for (n, ms) in [20_000u64, 5_000, 31_000, 44_000].into_iter().enumerate() {
        std::thread::sleep(Duration::from_millis(250));
        assert!(s.buscar(ms));
        esperar(|| completadas(&s) == n + 1, "búsqueda completada");
        // La fuente de prueba se posiciona al inicio de su bloque (4.5 s)
        let p = s.posicion_ms();
        assert!(p + 4_600 >= ms && p < ms + 1_000, "posición {p} tras buscar {ms}");
    }
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    assert_eq!(subdesbordamientos(&s), 0, "sin cortes al buscar");
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "la salida no se reabre");
    // El paso natural del tono de 1 kHz entre muestras a 96 kHz es ~0.012 (amplitud 0.25 con el
    // margen de −3 dB): un escalón (chasquido) sería varias veces eso
    let salto = mayor_salto(&r[0].consumido);
    assert!(salto < 0.03, "escalón de {salto:.4} (chasquido)");
    // Tras cada búsqueda sigue siendo el tono de 1 kHz remuestreado (no el PCM de 44.1 kHz sin
    // convertir, que sonaría a 2.18 kHz): antes el remuestreador se rehacía con el de la sesión
    let ultimos = &r[0].consumido[r[0].consumido.len() - 96_000..r[0].consumido.len() - 24_000];
    assert!(amplitud_tono(ultimos, 0, 96_000, 1_000.0) > 0.1, "tono de 1 kHz tras buscar");
    assert!(amplitud_tono(ultimos, 0, 96_000, 96_000.0 / 44_100.0 * 1_000.0) < 0.01, "sin el tono a 2.18 kHz");
    let b = &s.foto()["metricas"]["busquedas"];
    assert_eq!(b["cantidad"], 4);
    assert!(b["ms_max"].as_u64().unwrap() >= 150, "incluye decodificar el bloque: {b}");
    let ev = registro().de_sesion(s.id);
    let e = ev.iter().find(|e| e.codigo == "BUSQUEDA_COMPLETADA").unwrap();
    assert!(e.descripcion.contains("lista en"), "{}", e.descripcion);
}

/// En pausa: la búsqueda se atiende, no hay fundido de entrada y al reanudar suena exacto
#[test]
fn busqueda_en_pausa_registra_su_tiempo_sin_fundido() {
    let a = wav(44_100, 220_500, 3, None);
    let referencia = decodificado(&a, "wav");
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(44_100));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    pausar(&s, true);
    std::thread::sleep(Duration::from_millis(20));
    let antes = consumidos(&reg);
    assert!(s.buscar(2_000));
    esperar(|| codigos(&s).contains(&"BUSQUEDA_COMPLETADA"), "búsqueda completada en pausa");
    assert_eq!(s.compartido.rampa_entrada.load(Relaxed), 0);
    pausar(&s, false);
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    comparar(&r[0].consumido[antes * 2..], &referencia[88_200 * 2..], "desde 2 s exactos");
    assert_eq!(subdesbordamientos(&s), 0);
}

// ---------- Bloque 7, punto 2: la pista siguiente llega con su primer tramo listo ----------

/// Lo que entrega la fuente lenta de prueba: tono de 1 kHz a 0.25 en los dos canales
fn pcm_lenta(frecuencia: u32, frames: usize) -> Vec<f64> {
    let w = 2.0 * std::f64::consts::PI * 1000.0 / frecuencia as f64;
    (0..frames).flat_map(|i| { let v = 0.25 * (w * i as f64).sin(); [v, v] }).collect()
}

/// A (WAV) → B (bloques de 120 000 frames que tardan 0.6 s en decodificarse, más que el
/// búfer: 96 000 frames, 0.4 s de la salida simulada) con el mezclador a 96 kHz. Antes: al entrar B, su primer bloque tardaba más que lo que había en
/// el búfer y sonaban cortes. Ahora el hilo de preparación deja su primer tramo decodificado
/// y remuestreado; el remuestreador sigue después con el mismo estado (exacto).
#[test]
fn la_siguiente_llega_decodificada_y_remuestreada_sin_cortes() {
    // B a otra frecuencia que A (si fuera la misma, seguiría con el remuestreador de A). La
    // salida simulada consume 240 000 frames por segundo a cualquier frecuencia: A dura 6 s
    // (~2.4 s de prueba) y cada bloque de B da 240 000 frames (1 s), más que lo que tarda
    let a = wav(44_100, 264_600, 5, None);
    let b = crate::propios::pruebas::archivo_lento(48_000, 120_000, 2, 600);
    let s = con_plan(plan_mezclador_a(96_000));
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    s.preparar_siguiente(fuente(2, b, "prueba"));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    assert_eq!(subdesbordamientos(&s), 0, "sin cortes al entrar la pista lenta");
    let ev = registro().de_sesion(s.id);
    let lista = ev.iter().find(|e| e.codigo == "PREPARACION_PISTA_COMPLETADA").unwrap();
    let d = lista.datos.as_ref().unwrap();
    assert_eq!(d["estado_decodificador"], "PRIMER_TRAMO_REMUESTREADO", "{d}");
    assert!(d["segundos_tramo"].as_f64().unwrap() >= 1.0, "{d}");
    assert_eq!(d["frecuencia_tramo_salida"], 96_000);
    assert!(ev.iter().any(|e| e.codigo == "TRAMO_PREVIO_USADO"));
    // B suena exacto: como si se hubiera remuestreado de corrido
    let esperado_b = remuestreado(&pcm_lenta(48_000, 240_000), SOXR, 48_000, 96_000);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "gapless");
    let total = r[0].consumido.len();
    comparar(&r[0].consumido[total - esperado_b.len()..], &esperado_b, "B tras el tramo previo");
    let esperado_a = remuestreado(&decodificado_f64(&a, "wav"), SOXR, 44_100, 96_000);
    comparar(&r[0].consumido[..total - esperado_b.len()], &esperado_a, "A");
    // Lo decodificado al prepararla cuadra con lo que pasó por la conversión
    let f = s.foto();
    assert_eq!(f["metricas"]["cierre"]["cuadra_decodificacion"], true, "{}", f["metricas"]["cierre"]);
    assert_eq!(f["metricas"]["cierre"]["cuadra_bufer"], true);
}

/// Si la ruta cambia entre la preparación y la transición, el tramo previo se descarta y
/// el primer tramo (ya decodificado) se remuestrea de nuevo: igual de exacto
#[test]
fn tramo_previo_de_otra_ruta_se_descarta() {
    // A se decodifica despacio: la ruta cambia cuando B ya está preparada y A aún no termina
    let a = crate::propios::pruebas::archivo_lento(44_100, 20_000, 2, 400);
    let b = crate::propios::pruebas::archivo_lento(32_000, 70_000, 1, 10);
    let s = con_plan(plan_mezclador_a(96_000));
    let (reg, h) = arrancar(&s, fuente(1, a, "prueba"), Some(48_000));
    // Preparada para 96 kHz (DAC USB); antes de la transición la salida pasa al mezclador de 48 kHz
    s.preparar_siguiente(fuente(2, b, "prueba"));
    esperar(|| codigos(&s).contains(&"PREPARACION_PISTA_COMPLETADA"), "preparada");
    s.fijar_plan(Some(plan_mezclador()));
    esperar_fin(&s, h);
    assert!(codigos(&s).contains(&"TRAMO_PREVIO_DESCARTADO"));
    let r = reg.lock().unwrap();
    let ultima = r.last().unwrap();
    assert_eq!(ultima.frecuencia, 48_000);
    let esperado_b = remuestreado(&pcm_lenta(32_000, 70_000), SOXR, 32_000, 48_000);
    comparar(&ultima.consumido[ultima.consumido.len() - esperado_b.len()..], &esperado_b, "B a 48 kHz");
}

// ---------- Con plan, SoXR de la app (mínimo «alta») ----------

/// Con plan, el mezclador usa el SoXR que pide la app: «alta» si pide «alta»; «muy alta» si
/// pide «ninguno» u otra calidad menor
#[test]
fn con_plan_el_mezclador_usa_el_soxr_de_la_app() {
    let a = wav(44_100, 22_050, 3, None);
    let alta = Remuestreador::Soxr { calidad: crate::remuestreo::CalidadSoxr::Alta, fase: FaseSoxr::Lineal, empinado: false };
    let s = Sesion::nueva(Backend::AAudio, alta);
    s.fijar_plan(Some(plan_mezclador()));
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    comparar(&reg.lock().unwrap()[0].consumido, &remuestreado(&decodificado_f64(&a, "wav"), alta, 44_100, 48_000), "alta");
    assert!(s.foto()["remuestreo"]["descripcion"].as_str().unwrap().contains("alta (20 bits)"), "{}", s.foto()["remuestreo"]);
    let s = con_plan(plan_mezclador());
    let (_, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert!(s.foto()["remuestreo"]["descripcion"].as_str().unwrap().contains("muy alta"));
}

// ---------- Bloque 7, punto 7: desviación del remuestreo por pista ----------

/// 48 kHz → 96 (×2) y luego 44.1 kHz → 96 (×2.18) sin cerrar la salida: al terminar, la
/// desviación es la de la última pista (unos frames), no la entrada de toda la sesión por
/// la razón nueva (antes: cientos de miles)
#[test]
fn la_desviacion_del_remuestreo_es_de_la_pista() {
    let a = wav(48_000, 48_000, 3, None);
    let b = wav(44_100, 44_100, 5, None);
    let s = con_plan(plan_mezclador_a(96_000));
    let (_, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    s.preparar_siguiente(fuente(2, b, "wav"));
    esperar_fin(&s, h);
    assert!(codigos(&s).contains(&"TRANSICION_COMPLETADA"));
    let r = &s.foto()["metricas"]["remuestreo"];
    let d = r["desviacion_frames"].as_i64().unwrap();
    assert!(d.abs() <= 2, "desviación {d} ({r})");
    assert_eq!(r["frames_entrada_pista"], 44_100);
}

// ---------- Revisión del motor, punto 3: vigilante y espera de la siguiente ----------

/// La pista que suena ya se decodificó y la siguiente tarda en prepararse (más que el límite
/// del vigilante): no es una sesión atorada. La siguiente llega y suena.
#[test]
fn esperar_la_preparacion_no_es_estar_atorada() {
    let a = wav(48_000, 4_800, 3, None);
    // Su primer bloque tarda 1.5 s (la preparación lo predecodifica); el vigilante de la
    // prueba usa 0.6 s
    let b = crate::propios::pruebas::archivo_lento(48_000, 48_000, 1, 1_500);
    let s = con_plan(plan_mezclador());
    let (_reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    s.preparar_siguiente(fuente(2, b, "prueba"));
    let vigilada = s.clone();
    let vigia = std::thread::spawn(move || {
        let mut v = crate::sesion::Vigilante::default();
        while !vigilada.estado().es_final() {
            if v.revisar(&vigilada, Instant::now(), Duration::from_millis(600)) {
                return true;
            }
            std::thread::sleep(Duration::from_millis(20));
        }
        false
    });
    esperar_fin(&s, h);
    assert!(!vigia.join().unwrap(), "se declaró atorada esperando la preparación");
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    assert!(!codigos(&s).contains(&"SESION_ATORADA"));
    assert!(codigos(&s).contains(&"TRANSICION_COMPLETADA") || codigos(&s).contains(&"TRANSICION_INICIADA"));
}

// ---------- Revisión del motor, punto 2: frontera continua con el mismo remuestreo ----------

/// Dos pistas a 44.1 kHz por el mezclador de 48 kHz: la segunda sigue con el remuestreador y el
/// limitador de la primera. Lo que suena es exactamente A y B remuestreados de corrido, como
/// un solo archivo (antes: A terminaba como si siguiera silencio y B empezaba desde silencio)
#[test]
fn misma_frecuencia_sigue_con_el_mismo_remuestreador() {
    let a = wav(44_100, 30_000, 5, None);
    let b = wav(44_100, 25_000, 9, None);
    let s = con_plan(plan_mezclador());
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    s.preparar_siguiente(fuente(2, b.clone(), "wav"));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    assert!(codigos(&s).contains(&"REMUESTREO_CONTINUO"));
    let mut juntos = decodificado_f64(&a, "wav");
    juntos.extend(decodificado_f64(&b, "wav"));
    let esperado = remuestreado(&juntos, SOXR, 44_100, 48_000);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1);
    comparar(&r[0].consumido, &esperado, "A y B de corrido");
    // La desviación sigue contando de corrido: al final, unos frames
    let d = s.foto()["metricas"]["remuestreo"]["desviacion_frames"].as_i64().unwrap();
    assert!(d.abs() <= 2, "desviación {d}");
    let f = s.foto();
    assert_eq!(f["metricas"]["cierre"]["cuadra_decodificacion"], true);
}

// ---------- Mezclador de 16 bits (plan con bits_16) ----------

/// Con un mezclador de 16 bits la salida va en entero de 16 a la frecuencia del mezclador, en
/// baja latencia; un archivo de 16 bits a esa frecuencia, sin procesar, sale exacto
#[test]
fn con_16_bits_la_salida_va_en_entero_16_a_la_frecuencia_del_mezclador() {
    use crate::salida::codigos::FORMATO_I16;
    let a = wav(48_000, 30_000, 3, None);
    let s = con_plan(plan_16());
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!((r[0].frecuencia, r[0].rendimiento, r[0].formato), (48_000, RENDIMIENTO_BAJA_LATENCIA, FORMATO_I16));
    comparar(&r[0].consumido, &decodificado(&a, "wav"), "sin procesar");
    assert!(codigos(&s).contains(&"REMUESTREO_NO_NECESARIO"));
}

/// Revisión del motor: la foto ligera del sondeo lleva lo que usa el reproductor, sin métricas
#[test]
fn foto_ligera_para_el_sondeo() {
    let a = wav(44_100, 4_410, 3, None);
    let s = con_plan(plan_mezclador());
    let (_, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    let l = s.foto_ligera();
    for k in ["sesion", "estado", "posicion_ms", "pista_actual", "errores_pistas", "salida_desconectada", "duracion_ms", "ganancia", "ruta_salida"] {
        assert!(l.get(k).is_some(), "falta {k}");
        assert_eq!(l[k], s.foto()[k], "{k} igual que en la foto completa");
    }
    assert!(l.get("metricas").is_none());
    assert!(l.to_string().len() * 4 < s.foto().to_string().len(), "mucho más chica");
}

/// 0.24.0: el sondeo ve si la siguiente aún se prepara (un APE o un DSD tarda): la app espera el salto a ella
#[test]
fn la_foto_ligera_dice_como_va_la_siguiente() {
    let s = con_plan(plan_mezclador());
    let (_, h) = arrancar(&s, fuente(1, wav(48_000, 480_000, 3, None), "wav"), Some(48_000));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    s.preparar_siguiente(fuente(7, crate::propios::pruebas::archivo_lento(48_000, 48_000, 2, 300), "prueba"));
    let l = s.foto_ligera()["siguiente"].clone();
    assert_eq!((l["estado"].as_str(), l["token"].as_u64()), (Some("PREPARANDO"), Some(7)));
    esperar(|| s.foto_ligera()["siguiente"]["estado"] == "LISTA", "la siguiente lista");
    detener(&s, h);
}

/// Pruebas de la #7.20: con salida de 16 bits, lo que se procesa o tiene más de 16 bits pasa
/// a 16 bits con dither TPDF; un archivo de 16 bits sin procesar queda exacto
#[test]
fn a_16_bits_con_dither_tpdf() {
    // 24 bits: con dither
    let muestras: Vec<f64> = (0..48_000).map(|i| 0.4 * (i as f64 * 0.05).sin() + 1e-6).collect();
    let a = wav_24(48_000, &muestras);
    let s = con_plan(plan_16());
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    let c = &reg.lock().unwrap()[0].consumido;
    assert!(c.iter().all(|v| v % 65_536 == 0), "en la rejilla de 16 bits");
    let redondeo_simple: Vec<i32> = muestras.iter().flat_map(|v| { let q = ((v * 32_768.0).round() as i32) << 16; [q, q] }).collect();
    let distintas = c.iter().zip(&redondeo_simple).filter(|(a, b)| a != b).count();
    assert!(distintas > c.len() / 10, "el dither cambia el redondeo ({distintas} de {})", c.len());
    let conv = s.foto()["conversiones"].to_string();
    assert!(conv.contains("Entero 16 con dither TPDF"), "{conv}");
    assert!(!conv.contains("Entero 32"), "{conv}");
    // 16 bits sin procesar: exacto, sin dither
    let b = wav(48_000, 20_000, 7, None);
    let s = con_plan(plan_16());
    let (reg, h) = arrancar(&s, fuente(1, b.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    comparar(&reg.lock().unwrap()[0].consumido, &decodificado(&b, "wav"), "16 bits exacto");
    assert!(s.foto()["conversiones"].to_string().contains("Entero 16 exacto"));
}

// ---------- Ecualizador v1 (0.13.0, bloque 2) ----------

fn con_ecualizador(perfil: &str) -> (Arc<Sesion>, Arc<crate::ecualizador::FuentePerfil>) {
    let fuente_eq = crate::ecualizador::FuentePerfil::nueva();
    fuente_eq.fijar(crate::ecualizador::leer_perfil(perfil).unwrap());
    (Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, fuente_eq.clone()), fuente_eq)
}

const EQ_PLANO: &str = r#"{"version":1,"modo":"GRAFICO","grafico":{"ganancias_db":[0,0,0,0,0,0,0,0,0,0,0,0]}}"#;
const EQ_CORTE: &str = r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":1000,"q":1,"ganancia_db":-6}]}}"#;

#[test]
fn ecualizador_plano_deja_la_cadena_bit_perfecta() {
    let (a, b) = (wav(44_100, 30_000, 1, None), wav(44_100, 25_000, 777, None));
    let esperado = [decodificado(&a, "wav"), decodificado(&b, "wav")].concat();
    let (s, _) = con_ecualizador(EQ_PLANO);
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    comparar(&r[0].consumido, &esperado, "A+B con el ecualizador plano");
    assert_eq!(s.transiciones.lock().unwrap()[0]["bit_perfecta"], true);
    assert_eq!(s.foto()["ecualizador"]["activo"], true);
    assert_eq!(s.foto()["ecualizador"]["plano"], true);
}

#[test]
fn ecualizador_activo_sigue_sin_cortes_entre_pistas_y_no_es_bit_perfecto() {
    let (a, b) = (wav(44_100, 30_000, 1, None), wav(44_100, 25_000, 777, None));
    // Referencia: el ecualizador sobre A+B como UNA señal (su estado cruza la frontera)
    let continuo = [decodificado_f64(&a, "wav"), decodificado_f64(&b, "wav")].concat();
    let fuente_ref = crate::ecualizador::FuentePerfil::nueva();
    fuente_ref.fijar(crate::ecualizador::leer_perfil(EQ_CORTE).unwrap());
    let mut eq = crate::ecualizador::Ecualizador::nuevo(44_100, 2, fuente_ref);
    let mut ecualizado = Vec::new();
    for t in continuo.chunks(4096) {
        ecualizado.extend_from_slice(eq.procesar(t));
    }
    let esperado = a_enteros(&ecualizado);

    let (s, _) = con_ecualizador(EQ_CORTE);
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "el ecualizador no reabre la salida");
    // Igual muestra por muestra: ni clic ni hueco en la frontera, y la anticipación del
    // limitador (que va con el ecualizador) se entrega completa al final de cada pista
    comparar(&r[0].consumido, &esperado, "A+B ecualizadas");
    assert_eq!(s.metricas.muestras_limitadas.load(Relaxed), 0, "un corte de −6 dB no llega al techo");
    {
        let t = s.transiciones.lock().unwrap();
        assert_eq!(t[0]["tipo"], "GAPLESS");
        assert_eq!(t[0]["continuidad"], "CONTINUA");
        assert_eq!(t[0]["bit_perfecta"], false, "con el ecualizador activo no hay bit-perfect");
    }
    let f = s.foto();
    assert_eq!(f["ecualizador"]["activo"], true);
    assert_eq!(f["ecualizador"]["plano"], false);
    assert_eq!(f["ecualizador"]["modo"], "PARAMETRICO");
}

#[test]
fn sin_perfil_la_foto_dice_que_no_hay_ecualizador() {
    let a = wav(48_000, 9_000, 3, None);
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, crate::ecualizador::FuentePerfil::nueva());
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    comparar(&reg.lock().unwrap()[0].consumido, &decodificado(&a, "wav"), "sin ecualizador");
    assert_eq!(s.foto()["ecualizador"]["activo"], false);
}

// ---------- Búfer adaptable (0.13.0, bloque 2) ----------

/// Con la pantalla del EQ abierta el decodificador deja ~200 ms en el búfer y el gapless con
/// remuestreo sigue siendo continuo: B sigue con el remuestreador de A (umbral de vaciado
/// ajustado al búfer bajo). Determinista: arranca en pausa (el consumidor simulado no consume),
/// así que el productor se detiene exactamente en el objetivo, y se reanuda cuando B ya está
/// lista (que B llegue a tiempo no depende de la velocidad de la PC)
#[test]
fn bufer_bajo_conserva_el_gapless_con_remuestreo() {
    let a = wav(44_100, 30_000, 5, None);
    let b = wav(44_100, 25_000, 9, None);
    let fuente_eq = crate::ecualizador::FuentePerfil::nueva();
    fuente_eq.pantalla(true);
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, fuente_eq);
    s.fijar_plan(Some(plan_mezclador()));
    s.compartido.pausa.store(true, Relaxed);
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    s.preparar_siguiente(fuente(2, b.clone(), "wav"));
    // 200 ms a 48 kHz: 9 600 frames. En pausa el productor llega justo ahí y se detiene
    // (ocupación actual: se actualiza en cada escritura; la máxima solo se muestrea sonando)
    esperar(|| s.metricas.ocupacion_frames.load(Relaxed) >= 9_600, "búfer lleno hasta el objetivo bajo");
    esperar(|| s.foto()["siguiente"]["estado"] == "LISTA", "pista siguiente lista");
    std::thread::sleep(Duration::from_millis(50));
    assert_eq!(s.metricas.ocupacion_frames.load(Relaxed), 9_600, "el productor pasó del objetivo bajo");
    assert_eq!(s.foto()["bufer_objetivo_ms"], 200);
    s.compartido.pausa.store(false, Relaxed);
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    assert!(codigos(&s).contains(&"REMUESTREO_CONTINUO"), "con el búfer bajo se perdió la frontera continua");
    let mut juntos = decodificado_f64(&a, "wav");
    juntos.extend(decodificado_f64(&b, "wav"));
    let esperado = remuestreado(&juntos, SOXR, 44_100, 48_000);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1);
    // La salida simulada solo guarda lo que leyó del búfer: un subdesbordamiento (depende de la
    // velocidad de la PC con 200 ms de búfer, no se comprueba aquí) no cambiaría lo que sonó
    comparar(&r[0].consumido, &esperado, "A y B de corrido con el búfer bajo");
    // Sonando, el límite al escribir tampoco deja pasar de 200 ms (la máxima se muestrea: nunca
    // pasa de la ocupación real, así que esta cota no depende de las velocidades)
    assert!(s.metricas.ocupacion_max.load(Relaxed) <= 9_600);
}

/// Sin el aviso, el decodificador llena el segundo completo. Determinista: en pausa el
/// consumidor simulado no consume y el productor llena hasta el objetivo
#[test]
fn sin_aviso_de_pantalla_el_bufer_es_de_un_segundo() {
    let a = wav(48_000, 96_000, 2, None);
    let fuente_eq = crate::ecualizador::FuentePerfil::nueva();
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, fuente_eq);
    s.compartido.pausa.store(true, Relaxed);
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    // 1 s a 48 kHz: 48 000 frames (más que los 9 600 del búfer bajo)
    esperar(|| s.metricas.ocupacion_frames.load(Relaxed) >= 48_000, "búfer lleno hasta 1 s");
    assert_eq!(s.metricas.ocupacion_frames.load(Relaxed), 48_000);
    assert_eq!(s.foto()["metricas"]["bufer"]["ocupacion_porcentaje"], 100.0, "en pausa sigue lleno");
    assert_eq!(s.foto()["bufer_objetivo_ms"], 1000);
    s.compartido.pausa.store(false, Relaxed);
    esperar_fin(&s, h);
    comparar(&reg.lock().unwrap()[0].consumido, &decodificado(&a, "wav"), "pista");
}

/// Detenida con el búfer lleno, la foto ya no lo cuenta; el cierre sí dice cuánto se quedó sin sonar
#[test]
fn detenida_en_pausa_la_foto_no_deja_el_bufer_lleno() {
    let s = sin_remuestreo();
    s.compartido.pausa.store(true, Relaxed);
    let (_reg, h) = arrancar(&s, fuente(1, wav(48_000, 96_000, 2, None), "wav"), Some(48_000));
    esperar(|| s.metricas.ocupacion_frames.load(Relaxed) >= 48_000, "búfer lleno");
    s.parar.store(true, Relaxed);
    s.despertar();
    esperar_fin(&s, h);
    let f = s.foto();
    assert_eq!(f["estado"], "DETENIDO");
    assert_eq!(f["metricas"]["bufer"]["ocupacion_porcentaje"], 0.0);
    assert_eq!(f["metricas"]["cierre"]["frames_pendientes_al_final"], 48_000);
}

// ---------- Limitador del EQ a mitad de pista (0.13.0, #2.6) ----------

/// WAV estéreo de 16 bits fuerte: picos cerca de escala completa (nunca cero)
fn wav_fuerte(frecuencia: u32, frames: u32) -> Vec<u8> {
    let mut v = wav(frecuencia, frames, 0, None);
    let datos = v.len() - frames as usize * 4;
    for i in 0..frames as usize {
        let x = ((i as i64 * 7919) % 65_000 - 32_500) as i16;
        let x = if x == 0 { 1 } else { x };
        v[datos + i * 4..datos + i * 4 + 2].copy_from_slice(&x.to_le_bytes());
        v[datos + i * 4 + 2..datos + i * 4 + 4].copy_from_slice(&(-x).to_le_bytes());
    }
    v
}

const EQ_REALCE: &str = r#"{"version":1,"modo":"PARAMETRICO","preamp":{"modo":"MANUAL","db":0},"parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":1000,"q":1,"ganancia_db":6}]}}"#;

#[test]
fn encender_el_eq_a_mitad_de_pista_trae_el_limitador_ya() {
    let a = wav_fuerte(48_000, 480_000);
    let esperado = decodificado(&a, "wav");
    let fuente_eq = crate::ecualizador::FuentePerfil::nueva();
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, fuente_eq.clone());
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    // A media decodificación: +6 dB sin preamp (pasa de escala completa)
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 60_000, "decodificación a medias");
    fuente_eq.fijar(crate::ecualizador::leer_perfil(EQ_REALCE).unwrap());
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    // Ni una muestra perdida ni repetida (el retardo del limitador no abre hueco)
    assert_eq!(r[0].consumido.len(), esperado.len());
    // Antes del cambio, intacta
    comparar(&r[0].consumido[..60_000 * 2], &esperado[..60_000 * 2], "antes de encender el EQ");
    assert!(s.metricas.muestras_limitadas.load(Relaxed) > 0, "el limitador no actuó");
    assert!(!codigos(&s).contains(&"MUESTRAS_SATURADAS"), "se recortó en seco: el limitador no entró a tiempo");
}

#[test]
fn apagar_el_eq_a_mitad_de_pista_saca_su_limitador() {
    let a = wav_fuerte(48_000, 480_000);
    let esperado = decodificado(&a, "wav");
    let (s, fuente_eq) = con_ecualizador(EQ_CORTE);
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 60_000, "decodificación a medias");
    fuente_eq.fijar(None);
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r[0].consumido.len(), esperado.len(), "la anticipación del limitador se entregó completa");
    // El final vuelve a ser bit-perfect: los picos cerca de 0 dBFS ya no pasan por el limitador
    let n = esperado.len();
    comparar(&r[0].consumido[n - 100_000..], &esperado[n - 100_000..], "después de apagar el EQ");
}

/// 0.16.0 #4D: con salida de 16 bits el EQ agrega dither; al apagarlo sale también el dither (no
/// solo el limitador): el resto de la canción vuelve a ser 16 bits exacto, sin ruido agregado
#[test]
fn apagar_el_eq_a_mitad_de_pista_saca_su_dither_en_16_bits() {
    let a = wav_fuerte(48_000, 480_000);
    let esperado = decodificado(&a, "wav");
    let fuente_eq = crate::ecualizador::FuentePerfil::nueva();
    fuente_eq.fijar(crate::ecualizador::leer_perfil(EQ_CORTE).unwrap());
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, fuente_eq.clone());
    s.fijar_plan(Some(plan_16()));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 60_000, "decodificación a medias");
    fuente_eq.fijar(None);
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    let c = &r[0].consumido;
    assert_eq!(c.len(), esperado.len(), "la anticipación del limitador se entregó completa");
    assert!(c.iter().all(|v| v % 65_536 == 0), "en la rejilla de 16 bits");
    // Al principio con EQ (y dither): distinto
    assert_ne!(&c[..20_000], &esperado[..20_000]);
    // Después de apagarlo: exacto, ni limitador ni dither
    let n = esperado.len();
    comparar(&c[n - 100_000..], &esperado[n - 100_000..], "16 bits después de apagar el EQ");
}


// ---------- Cierre: el adelanto del decodificador que se tira cuenta (0.13.0, #2.9) ----------

/// El decodificador mantiene ≥ 2 s decodificados por adelantado. Al detener a media pista,
/// eso se tira: no es una pérdida y el cierre debe cuadrar (antes: «NO CUADRA»)
#[test]
fn detener_a_media_pista_cuadra_con_el_adelanto_descartado() {
    let a = wav(48_000, 480_000, 4, None); // 10 s
    let s = sin_remuestreo();
    let (_reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar(|| s.compartido.posicion_frames.load(Relaxed) > 48_000, "suena 1 s");
    s.parar.store(true, Relaxed);
    s.despertar();
    esperar_fin(&s, h);
    let f = s.foto();
    let cierre = &f["metricas"]["cierre"];
    assert!(cierre["frames_adelanto_descartados"].as_u64().unwrap() > 0, "{cierre}");
    assert_eq!(cierre["cuadra_decodificacion"], true, "{cierre}");
}

/// Buscar a media pista tira lo decodificado de la posición anterior: también cuenta
#[test]
fn buscar_a_media_pista_cuadra_con_el_adelanto_descartado() {
    let a = wav(48_000, 480_000, 6, None); // 10 s
    let s = sin_remuestreo();
    let (_reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar(|| s.compartido.posicion_frames.load(Relaxed) > 48_000, "suena 1 s");
    assert!(s.buscar(8_000));
    esperar_fin(&s, h);
    let f = s.foto();
    let cierre = &f["metricas"]["cierre"];
    assert_eq!(cierre["cuadra_decodificacion"], true, "{cierre}");
    assert_eq!(cierre["cuadra_bufer"], true, "{cierre}");
}

// ---------- Cambios de perfil seguidos con señal fuerte (0.13.0, #2.10) ----------

/// Señal casi a escala completa por SoXR (44.1 → 48 kHz), cambiando de perfil de prueba
/// varias veces a media pista: el preamp automático acompaña cada cambio y nada pasa de 0 dBFS
/// antes del limitador (con una señal no recortada; ver ECUALIZADOR.md sobre los masters recortados)
#[test]
fn cambios_de_perfil_seguidos_con_senal_fuerte_no_saturan() {
    let a = wav_fuerte(44_100, 441_000);
    let fuente_eq = crate::ecualizador::FuentePerfil::nueva();
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, fuente_eq.clone());
    s.fijar_plan(Some(plan_mezclador()));
    let perfiles = [
        r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"SHELF_BAJO","frecuencia_hz":120,"q":0.7071,"ganancia_db":6}]}}"#,
        r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":1500,"q":1,"ganancia_db":-9}]}}"#,
        r#"{"version":1,"modo":"GRAFICO","grafico":{"ganancias_db":[6,6,3,0,0,0,0,0,0,0,3,6]}}"#,
    ];
    fuente_eq.fijar(crate::ecualizador::leer_perfil(perfiles[0]).unwrap());
    let (_reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    for k in 1..9u64 {
        esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > k * 50_000, "avance");
        fuente_eq.fijar(crate::ecualizador::leer_perfil(perfiles[k as usize % 3]).unwrap());
    }
    esperar_fin(&s, h);
    let r = &s.foto()["remuestreo"];
    let pico_previo = r["pico_previo_dbfs"].as_f64().unwrap();
    assert!(pico_previo <= 0.0, "pico antes del limitador {pico_previo:+.2} dBFS: {r}");
    assert_eq!(s.metricas.muestras_limitadas.load(Relaxed), 0);
    assert!(!codigos(&s).contains(&"MUESTRAS_SATURADAS"));
}

// ---------- Lo que usa el hardware (0.25.0) ----------

/// Va aparte de lo pedido y lo aceptado, en la foto y en el informe, y no cambia la salida: la pista
/// sigue saliendo a los 44.1 kHz y en los 32 bits del plan aunque el hardware vaya a 48 y a 16
#[test]
fn la_foto_y_el_informe_dicen_lo_que_usa_el_hardware() {
    let a = wav(44_100, 30_000, 7, None);
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), None);
    esperar_fin(&s, h);
    let hardware = serde_json::json!({"frecuencia": 48_000, "formato": "ENTERO_16", "canales": 2});
    for salida in [&s.foto()["salida"], &serde_json::to_value(s.informe()).unwrap()["salida"]] {
        assert_eq!(salida["hardware"], hardware);
        assert_eq!(salida["frecuencia_solicitada"], 44_100);
        assert_eq!(salida["frecuencia_aceptada"], 44_100);
        assert_eq!(salida["formato_solicitado"], "ENTERO_32");
        assert_eq!(salida["formato_aceptado"], "ENTERO_32");
    }
    let r = reg.lock().unwrap();
    assert_eq!((r.len(), r[0].frecuencia, r[0].formato), (1, 44_100, crate::salida::codigos::FORMATO_I32));
}

/// 0.26.0: la foto ligera también lo lleva (de ahí la app aprende el perfil de la salida); null antes de
/// que haya flujo
#[test]
fn la_foto_ligera_dice_el_hardware_del_flujo_que_suena() {
    let s = con_plan(plan_mezclador());
    assert!(s.foto_ligera()["ruta_salida"]["hardware"].is_null());
    let (_reg, h) = arrancar(&s, fuente(1, wav(48_000, 30_000, 7, None), "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.foto_ligera()["ruta_salida"]["hardware"], serde_json::json!({"frecuencia": 48_000, "formato": "ENTERO_16", "canales": 2}));
}

// ---------- Informe del motor con el ecualizador (0.13.0, #2.11) ----------

#[test]
fn el_informe_dice_el_ecualizador_dsp_y_bit_perfecta() {
    let a = wav(48_000, 30_000, 7, None);
    let (s, _) = con_ecualizador(EQ_CORTE);
    let (_reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    let i = serde_json::to_value(s.informe()).unwrap();
    assert_eq!(i["version_esquema"], crate::diagnostico::informe::VERSION_ESQUEMA);
    assert_eq!(i["ecualizador"]["activo"], true);
    assert_eq!(i["ecualizador"]["plano"], false);
    assert_eq!(i["ecualizador"]["detalle"][0]["tipo"], "PICO");
    assert_eq!(i["dsp"]["estado"], "ACTIVO");
    assert_eq!(i["bit_perfecta"], false);
    // El limitador está por el ecualizador (sin remuestreo): la pista lo dice
    assert_eq!(i["remuestreo"]["limitador"], true);
    assert!(i["limitaciones"].as_array().unwrap().iter().all(|l| !l.as_str().unwrap().contains("sin ecualizador")));

    let (s, _) = con_ecualizador(EQ_PLANO);
    let (_reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    let i = serde_json::to_value(s.informe()).unwrap();
    assert_eq!(i["ecualizador"]["plano"], true);
    assert_eq!(i["dsp"]["estado"], "INACTIVO");
    assert_eq!(i["bit_perfecta"], true);
    assert!(i["remuestreo"]["limitador"].is_null());
}

// ---------- Preamp adaptativo (0.13.0, #2.14) ----------

/// WAV de 16 bits de un master «ladrillo»: ruido con mucho grave recortado a escala completa
fn wav_ladrillo(frecuencia: u32, frames: u32) -> Vec<u8> {
    let mut v = wav(frecuencia, frames, 0, None);
    let datos = v.len() - frames as usize * 4;
    let mut x: u64 = 0x2545_F491_4F6C_DD1D;
    let (mut b1, mut b2) = (0.0f64, 0.0f64);
    let crudo: Vec<f64> = (0..frames).map(|_| {
        x ^= x << 13; x ^= x >> 7; x ^= x << 17;
        let w = (x as f64 / u64::MAX as f64) * 2.0 - 1.0;
        b1 = 0.995 * b1 + 0.05 * w;
        b2 = 0.9 * b2 + 0.1 * w;
        3.0 * b1 + 1.5 * b2 + 0.3 * w
    }).collect();
    let pk = crudo.iter().fold(0f64, |m, a| m.max(a.abs()));
    for (i, a) in crudo.iter().enumerate() {
        let y = ((a / pk * 4.0).clamp(-1.0, 1.0) * 32_767.0) as i16;
        let y = if y == 0 { 1 } else { y };
        v[datos + i * 4..datos + i * 4 + 2].copy_from_slice(&y.to_le_bytes());
        v[datos + i * 4 + 2..datos + i * 4 + 4].copy_from_slice(&y.to_le_bytes());
    }
    v
}

const EQ_CORTE_MEDIOS: &str = r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":1500,"q":1,"ganancia_db":-9}]}}"#;

/// Sin remuestreo (sin margen) y un corte de medios con headroom automático sobre un master
/// recortado (como el ajuste «Supersonic»). El adaptativo baja el preamp tras el primer
/// exceso: el limitador casi no trabaja (antes: decenas de % de las muestras)
#[test]
fn el_preamp_adaptativo_le_quita_el_trabajo_al_limitador() {
    let a = wav_ladrillo(48_000, 240_000);
    let (s, _) = con_ecualizador(EQ_CORTE_MEDIOS);
    let (_reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    let limitadas = s.metricas.muestras_limitadas.load(Relaxed) as f64;
    assert!(limitadas / 480_000.0 < 0.005, "limitadas {limitadas} de 480000 muestras");
    // El exceso se ve venir dentro del trozo: el pico antes del limitador no pasa del techo
    let previo = s.foto()["remuestreo"]["pico_previo_dbfs"].as_f64().unwrap();
    assert!(previo <= crate::limitador::TECHO_DBFS + 1e-6, "pico antes del limitador {previo:+.2} dBFS");
    let eq = &s.foto()["ecualizador"];
    assert_eq!(eq["preamp_adaptativo_origen"], "MEDICION", "{eq}");
    let db = eq["preamp_adaptativo_db"].as_f64().unwrap();
    assert!((-12.0..0.0).contains(&db), "{db}");
    assert!((eq["preamp_total_db"].as_f64().unwrap() - (eq["preamp_db"].as_f64().unwrap() + db)).abs() < 0.02);
}

// ---------- Dither a 16 bits con el ecualizador (0.13.0, #2.15) ----------

/// Mezclador de 16 bits (salida de 16 bits), FLAC de 16 bits sin remuestreo y el
/// EQ activo. El audio se procesa, así que no es «16 bits exacto»: va con dither TPDF y la
/// lista de conversiones lo dice (y dice el ecualizador)
#[test]
fn con_el_eq_activo_un_archivo_de_16_bits_lleva_dither() {
    let b = wav(48_000, 40_000, 7, None);
    let fuente_eq = crate::ecualizador::FuentePerfil::nueva();
    fuente_eq.fijar(crate::ecualizador::leer_perfil(EQ_CORTE).unwrap());
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, fuente_eq);
    s.fijar_plan(Some(plan_16()));
    let (reg, h) = arrancar(&s, fuente(1, b.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    // Referencia sin dither: el EQ sobre lo decodificado, redondeado a 16 bits
    let fuente_ref = crate::ecualizador::FuentePerfil::nueva();
    fuente_ref.fijar(crate::ecualizador::leer_perfil(EQ_CORTE).unwrap());
    let mut eq = crate::ecualizador::Ecualizador::nuevo(48_000, 2, fuente_ref);
    let ecualizado: Vec<f64> = decodificado_f64(&b, "wav").chunks(4096).flat_map(|t| eq.procesar(t).to_vec()).collect();
    let sin_dither: Vec<i32> = ecualizado.iter().map(|v| ((v * 32_768.0).round() as i32) << 16).collect();
    let c = &reg.lock().unwrap()[0].consumido;
    assert!(c.iter().all(|v| v % 65_536 == 0), "en la rejilla de 16 bits");
    let distintas = c.iter().zip(&sin_dither).filter(|(a, b)| a != b).count();
    assert!(distintas > c.len() / 10, "el dither cambia el redondeo ({distintas} de {})", c.len());
    let conv = s.foto()["conversiones"].to_string();
    assert!(conv.contains("Entero 16 con dither TPDF"), "{conv}");
    assert!(!conv.contains("Entero 16 exacto"), "{conv}");
    assert!(conv.contains("Ecualizador v1"), "{conv}");
}

/// Error de cada redondeo de una salida de 16 bits a 48 kHz frente a la misma cadena en 32 (sin dither), en LSB de 16: (máximo,
/// varianza). Se deshace el noise shaping; el principio no cuenta, por si el trozo empieza a media pista
fn error_en_lsb(de_16: &[i32], de_32: &[i32]) -> (f64, f64) {
    assert_eq!(de_16.len(), de_32.len());
    let error: Vec<f64> = de_16.iter().zip(de_32).map(|(a, b)| (*a as f64 - *b as f64) / 65_536.0).collect();
    let e: Vec<f64> = (0..2).flat_map(|c| crate::salida::ruido::blanquear(error.iter().skip(c).step_by(2).copied(), 48_000).split_off(2_000)).collect();
    let media = e.iter().sum::<f64>() / e.len() as f64;
    (e.iter().fold(0f64, |m, v| m.max(v.abs())), e.iter().map(|v| (v - media).powi(2)).sum::<f64>() / e.len() as f64)
}

/// 0.26.0: con el EQ activo y salida de 16 bits el dither se aplica una sola vez, lo pida la pista (24
/// bits o remuestreo), el EQ (16 bits) o los dos. Un TPDF y su redondeo dan un error de ¼ LSB² y nunca
/// más de 1.5 LSB. Con dos, la varianza sería de 0.42 (sumados antes de redondear) o 0.5 (uno tras otro)
#[test]
fn con_el_eq_activo_el_dither_se_aplica_una_sola_vez() {
    let una_vez = |de_16: &[i32], de_32: &[i32], que: &str| {
        let (maximo, varianza) = error_en_lsb(de_16, de_32);
        assert!(maximo <= 1.5 + 1e-3, "{que}: error máximo {maximo} LSB");
        assert!((0.24..0.26).contains(&varianza), "{que}: varianza {varianza} LSB²");
    };
    let tono: Vec<f64> = (0..60_000).map(|i| 0.4 * (i as f64 * 0.0517).sin()).collect();
    let casos = [
        ("24 bits: lo piden la pista y el EQ", wav_24(48_000, &tono)),
        ("24 bits remuestreada", wav_24(44_100, &tono)),
        ("16 bits: solo lo pide el EQ", wav(48_000, 60_000, 7, None)),
    ];
    for (que, archivo) in casos {
        let correr = |plan: PlanSalida| {
            let (s, _eq) = con_ecualizador(EQ_CORTE);
            s.fijar_plan(Some(plan));
            let (reg, h) = arrancar(&s, fuente(1, archivo.clone(), "wav"), Some(48_000));
            esperar_fin(&s, h);
            let conv = s.foto()["conversiones"].to_string();
            let salida = reg.lock().unwrap()[0].consumido.clone();
            (salida, conv.matches("dither TPDF").count())
        };
        let (de_16, veces) = correr(plan_16());
        let (de_32, _) = correr(plan_mezclador());
        una_vez(&de_16, &de_32, que);
        assert_eq!(veces, 1, "{que}: la lista de conversiones lo dice una vez");
    }
    // El EQ se enciende a mitad de una pista de 24 bits, que ya llevaba dither: sigue siendo uno
    let archivo = wav_24(48_000, &(0..480_000).map(|i| 0.4 * (i as f64 * 0.0517).sin()).collect::<Vec<f64>>());
    let correr = |plan: PlanSalida, desde_el_principio: bool| {
        let (s, eq) = con_ecualizador(EQ_CORTE);
        if !desde_el_principio { eq.fijar(None); }
        s.fijar_plan(Some(plan));
        let (reg, h) = arrancar(&s, fuente(1, archivo.clone(), "wav"), Some(48_000));
        if !desde_el_principio {
            esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 60_000, "decodificación a medias");
            eq.fijar(crate::ecualizador::leer_perfil(EQ_CORTE).unwrap());
        }
        esperar_fin(&s, h);
        let salida = reg.lock().unwrap()[0].consumido.clone();
        salida
    };
    let (de_16, de_32) = (correr(plan_16(), false), correr(plan_mezclador(), true));
    // El final, cuando el filtro recién encendido ya da lo mismo que el que venía desde el principio
    let n = de_16.len() - 200_000;
    una_vez(&de_16[n..], &de_32[n..], "24 bits, EQ encendido a mitad");
}

/// El EQ se enciende a mitad de una pista que empezó «16 bits exacto»: desde ahí va con dither
/// y la lista de conversiones se corrige
#[test]
fn encender_el_eq_a_mitad_corrige_la_lista_de_conversiones() {
    let b = wav(48_000, 480_000, 9, None);
    let fuente_eq = crate::ecualizador::FuentePerfil::nueva();
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, fuente_eq.clone());
    s.fijar_plan(Some(plan_16()));
    let (_reg, h) = arrancar(&s, fuente(1, b, "wav"), Some(48_000));
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 50_000, "decodificación a medias");
    assert!(s.foto()["conversiones"].to_string().contains("Entero 16 exacto"));
    fuente_eq.fijar(crate::ecualizador::leer_perfil(EQ_CORTE).unwrap());
    esperar_fin(&s, h);
    let conv = s.foto()["conversiones"].to_string();
    assert!(conv.contains("Entero 16 con dither TPDF"), "{conv}");
    assert!(!conv.contains("Entero 16 exacto"), "{conv}");
    assert!(conv.contains("Ecualizador v1"), "{conv}");
}

// ---------- Memoria del preamp adaptativo (0.13.0, #3.7) ----------

/// La app manda lo que recuerda para la canción con el perfil vigente: la pista arranca ya con
/// ese preamp, sin el primer exceso ni la bajada audible
#[test]
fn con_memoria_la_pista_arranca_ya_con_el_preamp_recordado() {
    let a = wav_ladrillo(48_000, 240_000);
    let fuente_eq = crate::ecualizador::FuentePerfil::nueva();
    fuente_eq.fijar_con_texto(crate::ecualizador::leer_perfil(EQ_CORTE_MEDIOS).unwrap(), EQ_CORTE_MEDIOS);
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, fuente_eq);
    let hash = crate::ecualizador::texto_hash(crate::ecualizador::hash_perfil(EQ_CORTE_MEDIOS));
    let mut f = fuente(1, a, "wav");
    f.ganancia = Some(crate::replaygain::PeticionGanancia {
        modo: crate::replaygain::ModoRg::Apagado, preamp_db: 0.0, referencia_lufs: -18.0, analisis: None,
        margen_db: -3.0, limitador: true, eq_adaptativo_db: Some(-2.5), eq_perfil: Some(hash.clone()), eq: None, crossfade_ms: 0, tramo: None,
    });
    let (_reg, h) = arrancar(&s, f, Some(48_000));
    esperar_fin(&s, h);
    let ligera = s.foto_ligera();
    assert_eq!(ligera["eq_adaptativo"]["origen"], "MEMORIA", "{}", ligera["eq_adaptativo"]);
    assert_eq!(ligera["eq_adaptativo"]["pista_token"], 1);
    assert_eq!(ligera["eq_adaptativo"]["perfil_hash"], hash.as_str());
    // Sin el primer exceso: nada llegó al limitador sobre el techo
    let previo = s.foto()["remuestreo"]["pico_previo_dbfs"].as_f64().unwrap();
    assert!(previo <= crate::limitador::TECHO_DBFS + 1e-6, "{previo}");
    assert_eq!(s.metricas.muestras_limitadas.load(Relaxed), 0);
}

// ---------- Remuestreador elegido con plan (0.15.0 #2) ----------
// Antes, con plan, el motor cambiaba cualquier petición por SoXR. Ahora Rubato FFT y Rubato
// Sinc suenan en la ruta AAudio; "Ninguno" sigue siendo SoXR muy alta (el predeterminado).

const RUBATO_FFT: Remuestreador = Remuestreador::RubatoFft;
const RUBATO_SINC: Remuestreador = Remuestreador::RubatoSinc { longitud: 256, calidad: CalidadSoxr::MuyAlta };
const SOXR_ALTA: Remuestreador = Remuestreador::Soxr { calidad: CalidadSoxr::Alta, fase: FaseSoxr::Minima, empinado: true };

fn con_plan_y(r: Remuestreador) -> Arc<Sesion> {
    let s = Sesion::nueva(Backend::AAudio, r);
    s.fijar_plan(Some(plan_mezclador()));
    s
}

/// Seno de `hz` a amplitud 0.5 con la fase que sigue tras `desde` frames (para pegar pistas
/// sin salto de fase: juntas son un seno continuo)
fn seno(frecuencia: u32, hz: f64, desde: usize, frames: usize) -> Vec<f64> {
    (desde..desde + frames).map(|i| 0.5 * (2.0 * std::f64::consts::PI * hz * i as f64 / frecuencia as f64).sin()).collect()
}

/// Salto máximo entre muestras consecutivas del canal izquierdo (fracción de escala completa).
/// Un clic es un salto mucho mayor que el que permite la señal. Sin el primer y el último
/// tramo: ahí el seno empieza o termina de golpe (el filtro rebota) y no es una frontera.
fn salto_maximo(v: &[i32]) -> f64 {
    let l: Vec<f64> = v.chunks(2).map(|f| f[0] as f64 / 2_147_483_648.0).collect();
    let (inicio, fin) = (1_000, l.len().saturating_sub(2_000));
    l[inicio..fin].windows(2).map(|w| (w[1] - w[0]).abs()).fold(0.0, f64::max)
}

#[test]
fn con_plan_el_remuestreador_es_el_pedido() {
    use crate::sesion::remuestreador_del_plan;
    assert_eq!(remuestreador_del_plan(RUBATO_FFT), RUBATO_FFT);
    assert_eq!(remuestreador_del_plan(RUBATO_SINC), RUBATO_SINC);
    assert_eq!(remuestreador_del_plan(SOXR_ALTA), SOXR_ALTA);
    // "Ninguno" pasa a SoXR muy alta (con plan puede hacer falta convertir)
    assert_eq!(remuestreador_del_plan(Remuestreador::Ninguno), SOXR);
    // Desde #6 la calidad de SoXR se respeta (Avanzado ofrece todas; la app limita los demás modos)
    let media = Remuestreador::Soxr { calidad: CalidadSoxr::Media, fase: FaseSoxr::Minima, empinado: true };
    assert_eq!(remuestreador_del_plan(media), media);
}

/// Cada remuestreador, con plan, suena exactamente como él mismo convierte la pista sola
#[test]
fn con_plan_cada_remuestreador_suena_el_suyo() {
    for (r, motor) in [(SOXR, "libsoxr"), (SOXR_ALTA, "libsoxr"), (RUBATO_FFT, "rubato 5.1.1 · FFT"), (RUBATO_SINC, "rubato 5.1.1 · Sinc")] {
        let a = wav(44_100, 30_000, 5, None);
        let esperado = remuestreado(&decodificado_f64(&a, "wav"), r, 44_100, 48_000);
        let s = con_plan_y(r);
        let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
        esperar_fin(&s, h);
        assert_eq!(s.estado(), EstadoPipeline::Completado);
        let rem = &s.foto()["remuestreo"];
        assert_eq!(rem["estado"], "ACTIVO", "{r:?}");
        assert!(rem["motor"].as_str().unwrap_or("").contains(motor), "{r:?}: {}", rem["motor"]);
        comparar(&reg.lock().unwrap()[0].consumido, &esperado, &format!("{r:?} con plan"));
    }
}

/// Gapless con la misma frecuencia: Rubato pasa de A a B sin vaciarse (continuar_remuestreo).
/// Lo que suena es A+B convertidos de corrido, como un solo archivo
#[test]
fn rubato_misma_frecuencia_sigue_con_el_mismo_remuestreador() {
    for r in [RUBATO_FFT, RUBATO_SINC] {
        // A de 3 s: tiempo para preparar B en modo debug (ver rubato_sin_clics_en_las_fronteras)
        let (a, b) = (wav(44_100, 132_300, 5, None), wav(44_100, 25_000, 9, None));
        let s = con_plan_y(r);
        s.preparar_siguiente(fuente(2, b.clone(), "wav"));
        let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
        esperar_fin(&s, h);
        assert!(codigos(&s).contains(&"REMUESTREO_CONTINUO"), "{r:?}");
        let mut juntos = decodificado_f64(&a, "wav");
        juntos.extend(decodificado_f64(&b, "wav"));
        let r_ = reg.lock().unwrap();
        assert_eq!(r_.len(), 1);
        comparar(&r_[0].consumido, &remuestreado(&juntos, r, 44_100, 48_000), &format!("{r:?}: A+B de corrido"));
        assert_eq!(s.transiciones.lock().unwrap()[0]["tipo"], "GAPLESS");
    }
}

/// Gapless entre familias (44.1 → 88.2 kHz): A se vacía, B llega con su primer tramo ya
/// convertido por Rubato en la preparación (tramo previo) y sigue con ese mismo convertidor
#[test]
fn rubato_gapless_entre_familias_con_tramo_previo() {
    for r in [RUBATO_FFT, RUBATO_SINC] {
        // B más larga que el tramo previo (1.5 s): se usa el tramo y luego sigue convirtiendo
        let (a, b) = (wav(44_100, 30_000, 5, None), wav(88_200, 200_000, 909, None));
        let esperado = [
            remuestreado(&decodificado_f64(&a, "wav"), r, 44_100, 48_000),
            remuestreado(&decodificado_f64(&b, "wav"), r, 88_200, 48_000),
        ].concat();
        let s = con_plan_y(r);
        s.preparar_siguiente(fuente(2, b, "wav"));
        let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
        esperar_fin(&s, h);
        let c = codigos(&s);
        assert!(c.contains(&"TRAMO_PREVIO_USADO"), "{r:?}: no usó el tramo previo");
        assert!(c.contains(&"REMUESTREO_VACIADO"), "{r:?}: A no se vació");
        let r_ = reg.lock().unwrap();
        assert_eq!(r_.len(), 1, "{r:?}: con el mezclador nunca se reabre");
        comparar(&r_[0].consumido, &esperado, &format!("{r:?}: A (44.1→48) + B (88.2→48)"));
    }
}

/// Sin clics en las fronteras: un seno continuo partido en pistas suena continuo. Con la misma
/// frecuencia el salto máximo es el del seno; entre familias Rubato no es peor que SoXR
#[test]
fn rubato_sin_clics_en_las_fronteras() {
    // Lo que puede saltar un seno de 1 kHz a 0.5 con el margen de −3 dB, a 48 kHz
    let limite_seno = 0.5 * crate::remuestreo::factor_db(-3.0) * 2.0 * std::f64::consts::PI * 1_000.0 / 48_000.0;
    let mut entre_familias = Vec::new();
    for r in [SOXR, RUBATO_FFT, RUBATO_SINC] {
        // Misma frecuencia: continuar_remuestreo. A dura 3 s (0.6 s en la salida simulada): en
        // modo debug preparar el primer tramo de B con Sinc tarda; si no llega, el motor vacía A
        // a propósito (para no cortar) y la frontera deja de ser continua
        let (a, b) = (wav_24(44_100, &seno(44_100, 1_000.0, 0, 132_300)), wav_24(44_100, &seno(44_100, 1_000.0, 132_300, 30_000)));
        let s = con_plan_y(r);
        // B preparada antes de arrancar: que llegue a tiempo no depende de la carga de la PC
        s.preparar_siguiente(fuente(2, b, "wav"));
        let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
        esperar_fin(&s, h);
        let salto = salto_maximo(&reg.lock().unwrap()[0].consumido);
        assert!(salto <= limite_seno * 1.05, "{r:?}: clic en la frontera continua ({salto:.4} > {limite_seno:.4})");
        // Entre familias: la anterior se vacía y la nueva arranca con su filtro
        let (a, b) = (wav_24(44_100, &seno(44_100, 1_000.0, 0, 30_000)), wav_24(88_200, &seno(88_200, 1_000.0, 60_000, 60_000)));
        let s = con_plan_y(r);
        s.preparar_siguiente(fuente(2, b, "wav"));
        let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
        esperar_fin(&s, h);
        entre_familias.push((r, salto_maximo(&reg.lock().unwrap()[0].consumido)));
    }
    // Entre familias hay un transitorio en la frontera con TODOS (A termina como si siguiera
    // silencio y B empieza desde silencio: no hay continuar_remuestreo con otra frecuencia).
    // SoXR ≈ 0.11 y FFT igual. Sinc ≈ 0.27: recorta los bordes en otro punto (el último frame
    // de A cae a 0.12 y B empieza en 0.35). CASO CONOCIDO (0.15.0 #2), pendiente de decidir;
    // aquí solo se acota para que no empeore.
    let soxr = entre_familias[0].1;
    for (r, salto) in &entre_familias {
        println!("salto máximo entre familias {r:?}: {salto:.4} (seno: {limite_seno:.4})");
        let tope = if *r == RUBATO_SINC { 0.30 } else { soxr * 1.25 };
        assert!(*salto <= tope, "{r:?}: {salto:.4} (tope {tope:.4}; SoXR {soxr:.4})");
    }
}

/// Búsqueda sonando con Rubato: el convertidor se rehace en la posición nueva. Lo que suena
/// después es exactamente la pista convertida desde ahí (sin duplicados ni pérdidas, tras el
/// fundido de entrada), y el salto en la búsqueda no es peor que con SoXR
#[test]
fn rubato_busqueda_sonando_sin_clics() {
    let pcm = seno(44_100, 1_000.0, 0, 110_250); // 2.5 s
    let a = wav_24(44_100, &pcm);
    let desde = 66_150; // 1.5 s
    let mut saltos = Vec::new();
    for r in [SOXR, RUBATO_FFT, RUBATO_SINC] {
        let referencia = remuestreado(&decodificado_f64(&a, "wav")[desde * 2..], r, 44_100, 48_000);
        let s = con_plan_y(r);
        let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
        esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
        assert!(s.buscar(1_500));
        esperar(|| s.buscar_ms.load(Relaxed) == decodificador::SIN_BUSQUEDA, "búsqueda atendida");
        esperar_fin(&s, h);
        let r_ = reg.lock().unwrap();
        let total = r_[0].consumido.len();
        let cola = &r_[0].consumido[total - referencia.len()..];
        // Tras el fundido (8 ms) es exacto
        let fundido = 1_000 * 2;
        comparar(&cola[fundido..], &referencia[fundido..], &format!("{r:?}: desde 1.5 s"));
        saltos.push((r, salto_maximo(&r_[0].consumido)));
    }
    let soxr = saltos[0].1;
    for (r, salto) in &saltos {
        println!("salto máximo con búsqueda {r:?}: {salto:.4}");
        assert!(*salto <= soxr * 1.25 + 1e-3, "{r:?}: {salto:.4} contra SoXR {soxr:.4}");
    }
}

// ---------- Reaplicar la configuración sobre la canción que suena (0.15.0 #3) ----------
// La app cierra la sesión con apagar_para_reabrir (fundido de salida, como una búsqueda) y
// abre otra con la configuración nueva en esa posición, con fundido de entrada.

fn detener(s: &Arc<Sesion>, h: JoinHandle<()>) {
    s.parar.store(true, Relaxed);
    s.despertar();
    h.join().unwrap();
}

/// Como lo hace la app al reaplicar: sesión nueva con su remuestreador, fundido de entrada y
/// búsqueda a `ms` pedida en cuanto arranca
fn reabrir(r: Remuestreador, archivo: Vec<u8>, ms: u64, token: u64, pausa: bool) -> (Arc<Sesion>, Registro, JoinHandle<()>) {
    let s = con_plan_y(r);
    s.entrar_con_fundido();
    if pausa {
        s.compartido.pausa.store(true, Relaxed);
    }
    let (reg, h) = arrancar(&s, fuente(token, archivo, "wav"), Some(48_000));
    if ms > 0 {
        assert!(s.buscar(ms));
    }
    (s, reg, h)
}

/// Lo que sonó en la sesión nueva coincide con la pista convertida desde `ms` (el decodificador
/// redondea la posición a un frame): devuelve el frame de inicio que coincide
fn coincide_desde(consumido: &[i32], pcm: &[f64], r: Remuestreador, ms: u64, saltar: usize) -> usize {
    let base = (ms * 44_100 / 1000) as usize;
    for f in base.saturating_sub(1)..=base + 1 {
        let referencia = remuestreado(&pcm[f * 2..], r, 44_100, 48_000);
        if consumido.len() == referencia.len() && consumido[saltar..] == referencia[saltar..] {
            return f;
        }
    }
    panic!("lo que sonó tras reabrir no es la pista desde {ms} ms ({} frames)", consumido.len() / 2);
}

/// Sonando: sin clic en el punto de reinicio (fundido de salida y de entrada) y la posición
/// sigue donde iba (lo que sonó en la primera sesión cuadra con donde empieza la segunda)
#[test]
fn reaplicar_sonando_sin_clic_y_con_la_posicion_continua() {
    let limite_seno = 0.5 * crate::remuestreo::factor_db(-3.0) * 2.0 * std::f64::consts::PI * 1_000.0 / 48_000.0;
    let pcm_mono = seno(44_100, 1_000.0, 0, 176_400); // 4 s
    let a = wav_24(44_100, &pcm_mono);
    let pcm = decodificado_f64(&a, "wav");
    for nuevo in [RUBATO_FFT, RUBATO_SINC, SOXR_ALTA] {
        let s1 = con_plan_y(SOXR);
        let (reg1, h1) = arrancar(&s1, fuente(1, a.clone(), "wav"), Some(48_000));
        esperar(|| s1.compartido.listo.load(Relaxed), "empieza a sonar");
        std::thread::sleep(Duration::from_millis(120));
        let (ms, token) = s1.apagar_para_reabrir();
        assert_eq!(token, 1);
        // Después del fundido no vuelve a sonar nada en esta sesión (aunque el hilo siga)
        let sonado = consumidos(&reg1);
        std::thread::sleep(Duration::from_millis(60));
        assert_eq!(consumidos(&reg1), sonado, "{nuevo:?}: sonó algo después de apagar");
        detener(&s1, h1);
        assert!(codigos(&s1).contains(&"SALIDA_APAGADA_PARA_REABRIR"));
        // La posición que se reporta es la de lo que sonó (al ms)
        let sonado_ms = sonado as f64 * 1000.0 / 48_000.0;
        assert!((sonado_ms - ms as f64).abs() <= 1.0, "{nuevo:?}: sonó {sonado_ms:.2} ms, reporta {ms}");

        let (s2, reg2, h2) = reabrir(nuevo, a.clone(), ms, token, false);
        esperar_fin(&s2, h2);
        assert!(codigos(&s2).contains(&"ENTRADA_CON_FUNDIDO"), "{nuevo:?}: sin fundido de entrada");
        let r2 = reg2.lock().unwrap();
        // Tras el fundido (8 ms = 384 frames) es exactamente la pista desde esa posición
        coincide_desde(&r2[0].consumido, &pcm, nuevo, ms, 400 * 2);
        // Sin clic: lo de antes y lo de después pegados, salto máximo del seno
        let juntos = [reg1.lock().unwrap()[0].consumido.clone(), r2[0].consumido.clone()].concat();
        let salto = salto_maximo(&juntos);
        assert!(salto <= limite_seno * 1.05, "{nuevo:?}: clic al reabrir ({salto:.4} > {limite_seno:.4})");
    }
}

/// En pausa: se aplica sin sonar nada, sigue en pausa y al reanudar suena exacto desde ahí
#[test]
fn reaplicar_en_pausa_sigue_en_pausa() {
    let pcm_mono = seno(44_100, 1_000.0, 0, 132_300); // 3 s
    let a = wav_24(44_100, &pcm_mono);
    let pcm = decodificado_f64(&a, "wav");
    let s1 = con_plan_y(SOXR);
    let (reg1, h1) = arrancar(&s1, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar(|| s1.compartido.listo.load(Relaxed), "empieza a sonar");
    std::thread::sleep(Duration::from_millis(100));
    pausar(&s1, true);
    std::thread::sleep(Duration::from_millis(20));
    let sonado = consumidos(&reg1);
    let t = Instant::now();
    let (ms, token) = s1.apagar_para_reabrir();
    assert!(t.elapsed() < Duration::from_millis(50), "en pausa no espera al callback");
    detener(&s1, h1);
    assert!((sonado as f64 * 1000.0 / 48_000.0 - ms as f64).abs() <= 1.0);

    let (s2, reg2, h2) = reabrir(RUBATO_FFT, a.clone(), ms, token, true);
    esperar(|| s2.estado() == EstadoPipeline::EnPausa, "la sesión nueva queda en pausa");
    std::thread::sleep(Duration::from_millis(100));
    assert_eq!(consumidos(&reg2), 0, "no debe sonar nada en pausa");
    pausar(&s2, false);
    esperar_fin(&s2, h2);
    // Como al reanudar una pausa: sin fundido, exacto desde el primer frame
    assert!(!codigos(&s2).contains(&"ENTRADA_CON_FUNDIDO"));
    coincide_desde(&reg2.lock().unwrap()[0].consumido, &pcm, RUBATO_FFT, ms, 0);
}

/// La canción precargada para gapless: la sesión nueva la vuelve a preparar (lo hace la app) y
/// suena con la configuración nueva; la preparación vieja se pierde con su sesión
#[test]
fn reaplicar_vuelve_a_preparar_la_siguiente_con_la_configuracion_nueva() {
    let a = wav(44_100, 132_300, 5, None); // 3 s
    let b = wav(88_200, 44_100, 909, None);
    let s1 = con_plan_y(SOXR);
    s1.preparar_siguiente(fuente(2, b.clone(), "wav"));
    let (_reg1, h1) = arrancar(&s1, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar(|| s1.compartido.listo.load(Relaxed), "empieza a sonar");
    esperar(|| s1.foto()["siguiente"]["estado"] == "LISTA", "B preparada con SoXR");
    let (ms, token) = s1.apagar_para_reabrir();
    detener(&s1, h1);
    assert_eq!(s1.token_actual.load(Relaxed), 1, "B nunca sonó en la sesión vieja");

    let (s2, reg2, h2) = reabrir(RUBATO_SINC, a.clone(), ms, token, false);
    s2.preparar_siguiente(fuente(2, b.clone(), "wav"));
    esperar_fin(&s2, h2);
    assert_eq!(s2.token_actual.load(Relaxed), 2);
    assert_eq!(s2.transiciones.lock().unwrap()[0]["tipo"], "GAPLESS");
    let rem = &s2.foto()["remuestreo"];
    assert!(rem["motor"].as_str().unwrap_or("").contains("Sinc"), "B con el remuestreador nuevo: {}", rem["motor"]);
    // B completa y exacta con Rubato Sinc al final de lo que sonó
    let eb = remuestreado(&decodificado_f64(&b, "wav"), RUBATO_SINC, 88_200, 48_000);
    let r = reg2.lock().unwrap();
    comparar(&r[0].consumido[r[0].consumido.len() - eb.len()..], &eb, "B con Rubato Sinc");
}

/// Cambios rápidos: apagar dos veces, o antes de que suene, no espera ni falla; la última
/// sesión es la que suena
#[test]
fn reaplicar_con_cambios_rapidos() {
    let a = wav_24(44_100, &seno(44_100, 1_000.0, 0, 88_200));
    let pcm = decodificado_f64(&a, "wav");
    // Antes de sonar: no hay nada que fundir, posición 0
    let s1 = con_plan_y(SOXR);
    s1.compartido.pausa.store(false, Relaxed);
    let (reg1, h1) = arrancar(&s1, fuente(1, a.clone(), "wav"), Some(48_000));
    let t = Instant::now();
    let (ms, _) = s1.apagar_para_reabrir();
    let (ms2, _) = s1.apagar_para_reabrir();
    assert!(t.elapsed() < Duration::from_millis(250));
    assert_eq!(ms, ms2);
    detener(&s1, h1);
    // Una sesión que se cerró antes de sonar no sonó (o solo hasta donde reporta)
    assert!((consumidos(&reg1) as f64 * 1000.0 / 48_000.0 - ms as f64).abs() <= 1.0);
    // Tres reaperturas seguidas, cada una con otro remuestreador
    let mut pos = ms;
    for r in [RUBATO_FFT, RUBATO_SINC] {
        let (s, _reg, h) = reabrir(r, a.clone(), pos, 1, false);
        std::thread::sleep(Duration::from_millis(30));
        pos = s.apagar_para_reabrir().0;
        detener(&s, h);
    }
    let (s, reg, h) = reabrir(SOXR_ALTA, a.clone(), pos, 1, false);
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    if pos > 0 {
        coincide_desde(&reg.lock().unwrap()[0].consumido, &pcm, SOXR_ALTA, pos, 400 * 2);
    }
}

// ---------- Salida float (0.15.0 #4) ----------
// Regla: entregar en el formato del mezclador. Float → float sin dither; 16 bits → 16 con dither.

fn plan_flotante() -> PlanSalida {
    PlanSalida { flotante: true, ..plan_mezclador() }
}

/// Lo que consumió una salida float: el búfer lleva los bits del f32
fn flotantes(consumido: &[i32]) -> Vec<f32> {
    consumido.iter().map(|&v| f32::from_bits(v as u32)).collect()
}

/// Lo que produce el remuestreador con margen y limitador, en f64 (antes de cuantizar)
fn remuestreado_f64(pcm: &[f64], r: Remuestreador, de: u32, a: u32) -> Vec<f64> {
    let mut c = crate::remuestreo::crear(r, de, a).unwrap().unwrap();
    let margen = crate::remuestreo::factor_db(crate::remuestreo::MARGEN_PREDETERMINADO_DB);
    let con_margen: Vec<f64> = pcm.iter().map(|v| v * margen).collect();
    let mut out = Vec::new();
    for bloque in con_margen.chunks(4096) {
        c.procesar(bloque, &mut out).unwrap();
    }
    c.vaciar(&mut out).unwrap();
    let mut l = crate::limitador::Limitador::nuevo(a);
    let (mut limitado, mut cola) = (Vec::new(), Vec::new());
    l.procesar(&out, &mut limitado);
    l.vaciar(&mut cola);
    limitado.extend_from_slice(&cola);
    limitado
}

/// Sin procesar: la salida es float y cada muestra es exactamente la del archivo (16 bits
/// caben exactos en un float de 32), sin dither; la pista es bit-perfect
#[test]
fn con_float_la_salida_va_en_float_sin_dither() {
    use crate::salida::codigos::FORMATO_FLOTANTE;
    let a = wav(48_000, 30_000, 3, None);
    let s = con_plan(plan_flotante());
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!((r[0].frecuencia, r[0].formato), (48_000, FORMATO_FLOTANTE));
    let esperado: Vec<f32> = decodificado_f64(&a, "wav").iter().map(|&v| v as f32).collect();
    assert_eq!(flotantes(&r[0].consumido), esperado, "float exacto, sin dither");
    let conv = s.foto()["conversiones"].to_string();
    assert!(conv.contains("Float 32"), "{conv}");
    assert!(!conv.contains("dither TPDF"), "{conv}");
    assert!(codigos(&s).contains(&"FORMATO_PCM_ELEGIDO"));
    assert_eq!(s.informe().bit_perfecta, Some(true));
}

/// Con remuestreo: lo que sale es lo que da la cadena en f64 pasado a f32 (sin dither, sin
/// pasar por entero), con cada remuestreador
#[test]
fn con_float_y_remuestreo_sale_la_cadena_f64_en_f32() {
    let a = wav(44_100, 30_000, 5, None);
    let pcm = decodificado_f64(&a, "wav");
    for r in [SOXR, RUBATO_FFT, RUBATO_SINC] {
        let s = Sesion::nueva(Backend::AAudio, r);
        s.fijar_plan(Some(plan_flotante()));
        let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
        esperar_fin(&s, h);
        let esperado: Vec<f32> = remuestreado_f64(&pcm, r, 44_100, 48_000).iter().map(|&v| v as f32).collect();
        assert_eq!(flotantes(&reg.lock().unwrap()[0].consumido), esperado, "{r:?}");
        assert_eq!(s.informe().bit_perfecta, Some(false), "remuestreada no es bit-perfect");
    }
}

/// Gapless y búsqueda con float: el fundido de entrada y la continuidad funcionan igual
#[test]
fn con_float_el_gapless_y_la_busqueda_siguen_igual() {
    let (a, b) = (wav(44_100, 30_000, 5, None), wav(44_100, 25_000, 9, None));
    let s = con_plan(plan_flotante());
    s.preparar_siguiente(fuente(2, b.clone(), "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert!(codigos(&s).contains(&"REMUESTREO_CONTINUO"));
    let mut juntos = decodificado_f64(&a, "wav");
    juntos.extend(decodificado_f64(&b, "wav"));
    let esperado: Vec<f32> = remuestreado_f64(&juntos, SOXR, 44_100, 48_000).iter().map(|&v| v as f32).collect();
    assert_eq!(flotantes(&reg.lock().unwrap()[0].consumido), esperado, "A+B de corrido en float");
    // Búsqueda sonando: sin escalones (el fundido escala floats igual que enteros)
    let pcm = seno(44_100, 1_000.0, 0, 110_250);
    let c = wav_24(44_100, &pcm);
    let s = con_plan(plan_flotante());
    let (reg, h) = arrancar(&s, fuente(1, c, "wav"), Some(48_000));
    esperar(|| s.compartido.listo.load(Relaxed), "empieza a sonar");
    assert!(s.buscar(1_500));
    esperar_fin(&s, h);
    let v: Vec<f64> = flotantes(&reg.lock().unwrap()[0].consumido).chunks(2).map(|f| f[0] as f64).collect();
    let salto = v[1_000..v.len() - 2_000].windows(2).map(|w| (w[1] - w[0]).abs()).fold(0.0, f64::max);
    let limite_seno = 0.5 * crate::remuestreo::factor_db(-3.0) * 2.0 * std::f64::consts::PI * 1_000.0 / 48_000.0;
    assert!(salto <= limite_seno * 1.05, "escalón de {salto:.4} con float");
}

#[test]
fn exactitud_segun_el_formato_de_salida() {
    use crate::salida::codigos::{FORMATO_FLOTANTE, FORMATO_I16, FORMATO_I32};
    use crate::sesion::exacta_en_formato as e;
    // Float de 32: enteros hasta 24 bits, float de 32 y lo que llega de un códec con pérdida
    assert!(e(Some("ENTERO_16"), Some(16), FORMATO_FLOTANTE));
    assert!(e(Some("ENTERO_24"), Some(24), FORMATO_FLOTANTE));
    assert!(e(Some("FLOTANTE_32"), Some(32), FORMATO_FLOTANTE));
    assert!(e(None, None, FORMATO_FLOTANTE));
    assert!(!e(Some("ENTERO_32"), Some(32), FORMATO_FLOTANTE));
    assert!(!e(Some("FLOTANTE_64"), Some(64), FORMATO_FLOTANTE));
    assert!(!e(None, Some(32), FORMATO_FLOTANTE));
    // Entero de 16: solo 16 bits o menos
    assert!(e(Some("ENTERO_16"), Some(16), FORMATO_I16));
    assert!(e(Some("SIN_SIGNO_8"), Some(8), FORMATO_I16));
    assert!(!e(Some("ENTERO_24"), Some(24), FORMATO_I16));
    assert!(!e(None, None, FORMATO_I16));
    // Entero de 32: solo enteros (0.19.0: float de 32 y lo que entrega un códec con pérdida se
    // redondean al pasar a entero)
    assert!(e(Some("ENTERO_32"), Some(32), FORMATO_I32));
    assert!(e(Some("ENTERO_24"), Some(24), FORMATO_I32));
    assert!(e(None, Some(24), FORMATO_I32));
    assert!(!e(Some("FLOTANTE_32"), Some(32), FORMATO_I32));
    assert!(!e(Some("FLOTANTE_64"), Some(64), FORMATO_I32));
    assert!(!e(None, None, FORMATO_I32));
}

/// 0.19.0 #7: ReplayGain y el downmix cambian la señal: no es bit-perfect y «dsp» los dice
/// (antes solo miraba el EQ); el limitador también va en «dsp»
#[test]
fn replaygain_y_downmix_no_son_bit_perfect_y_van_en_dsp() {
    let flac = archivo_rg("rg.flac");
    // Con ReplayGain de pista (−6.2 dB), sin remuestreo
    let (s, _) = sonar(flac.clone(), "flac", pedir_rg(ModoRg::Pista, None));
    let i = serde_json::to_value(s.informe()).unwrap();
    assert_eq!(i["bit_perfecta"], false, "ReplayGain cambia la señal");
    assert_eq!(i["dsp"]["activo"], true);
    assert!(i["dsp"]["modulos"].to_string().contains("ReplayGain"), "{}", i["dsp"]);
    assert_eq!(s.foto()["dsp"]["activo"], true);
    // Sin ReplayGain el mismo archivo sí es bit-perfect y sin DSP
    let (s, _) = sonar(flac.clone(), "flac", None);
    let i = serde_json::to_value(s.informe()).unwrap();
    assert_eq!(i["bit_perfecta"], true);
    assert_eq!(i["dsp"]["activo"], false);
    // 5.1 → estéreo
    let cinco1 = std::fs::read(std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/formatos/cinco1.flac")).unwrap();
    let s = sin_remuestreo();
    let (_reg, h) = arrancar(&s, fuente(1, cinco1, "flac"), Some(48_000));
    esperar_fin(&s, h);
    let i = serde_json::to_value(s.informe()).unwrap();
    assert_eq!(i["bit_perfecta"], false, "el downmix cambia la señal");
    assert!(i["dsp"]["modulos"].to_string().contains("Downmix"), "{}", i["dsp"]);
    // El limitador (ReplayGain que sube sin pico conocido)
    let s = con_plan(plan_mezclador());
    let (_reg, h) = arrancar(&s, fuente(1, archivo_rg("r128_positivo.opus"), "opus").con_ganancia(pedir_rg(ModoRg::Pista, None)), Some(48_000));
    esperar_fin(&s, h);
    let i = serde_json::to_value(s.informe()).unwrap();
    assert!(i["dsp"]["modulos"].to_string().contains("Limitador"), "{}", i["dsp"]);
    // En la transición gapless a una pista con ReplayGain tampoco es bit-perfect
    let s = sin_remuestreo();
    s.preparar_siguiente(fuente(2, flac.clone(), "flac").con_ganancia(pedir_rg(ModoRg::Pista, None)));
    let (_reg, h) = arrancar(&s, fuente(1, flac, "flac").con_ganancia(pedir_rg(ModoRg::Pista, None)), Some(44_100));
    esperar_fin(&s, h);
    let t = s.transiciones.lock().unwrap();
    assert_eq!(t[0]["bit_perfecta"], false, "{}", t[0]);
}

/// Un archivo de enteros de 32 bits sin procesar ya no es bit-perfect con salida float
#[test]
fn entero_32_con_float_no_es_bit_perfect() {
    let muestras: Vec<f64> = (0..20_000).map(|i| ((i * 7919) % 2001) as f64 / 1000.0 - 1.0).collect();
    let mut v = Vec::new();
    let frames = muestras.len() as u32;
    v.extend_from_slice(b"RIFF");
    v.extend_from_slice(&(36 + frames * 8).to_le_bytes());
    v.extend_from_slice(b"WAVEfmt ");
    v.extend_from_slice(&16u32.to_le_bytes());
    v.extend_from_slice(&1u16.to_le_bytes());
    v.extend_from_slice(&2u16.to_le_bytes());
    v.extend_from_slice(&48_000u32.to_le_bytes());
    v.extend_from_slice(&(48_000u32 * 8).to_le_bytes());
    v.extend_from_slice(&8u16.to_le_bytes());
    v.extend_from_slice(&32u16.to_le_bytes());
    v.extend_from_slice(b"data");
    v.extend_from_slice(&(frames * 8).to_le_bytes());
    for x in &muestras {
        let n = (x * 2_147_483_000.0) as i32 | 1;
        v.extend_from_slice(&n.to_le_bytes());
        v.extend_from_slice(&n.to_le_bytes());
    }
    let s = con_plan(plan_flotante());
    let (_reg, h) = arrancar(&s, fuente(1, v.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.informe().bit_perfecta, Some(false));
    // Con entero de 32 sí lo es
    let s = con_plan(plan_mezclador());
    let (_reg, h) = arrancar(&s, fuente(1, v, "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.informe().bit_perfecta, Some(true));
}

// ---------- Salida de 24 bits (0.24.0) ----------

fn plan_24() -> PlanSalida {
    PlanSalida { bits_24: true, ..plan_mezclador() }
}

/// Los archivos de 24 y de 16 bits llegan a la salida exactos, con la pista siguiente pegada; un float
/// se redondea y no se dice exacto
#[test]
fn a_24_bits_los_archivos_de_24_y_16_salen_exactos() {
    let de_24 = wav_24(48_000, &(0..60_000).map(|i| ((i * 7_919) % 16_777_216) as f64 / 8_388_608.0 - 1.0).collect::<Vec<_>>());
    let de_16 = wav(48_000, 48_000, 77, None);
    let (r24, r16) = (decodificado(&de_24, "wav"), decodificado(&de_16, "wav"));
    assert!(r24.iter().any(|x| x & 0xFF00 != 0) && r24.iter().all(|x| x & 0xFF == 0), "de verdad son 24 bits");
    let s = con_plan(plan_24());
    s.preparar_siguiente(fuente(2, de_16, "wav"));
    let (reg, h) = arrancar(&s, fuente(1, de_24, "wav"), Some(48_000));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!((r.len(), r[0].formato), (1, crate::salida::codigos::FORMATO_I24));
    comparar(&r[0].consumido, &[r24, r16].concat(), "exacto y gapless");
    let i = serde_json::to_value(s.informe()).unwrap();
    assert_eq!(i["bit_perfecta"], true);
    let foto = s.foto();
    assert_eq!((foto["cadena"]["formato_pedido"].as_str(), foto["cadena"]["formato_entregado"].as_str()), (Some("ENTERO_24_EMPACADO"), Some("ENTERO_24_EMPACADO")));
    assert!(foto["conversiones"].to_string().contains("Entero 24 exacto"), "{}", foto["conversiones"]);
    assert_eq!(subdesbordamientos(&s), 0);

    use crate::sesion::exacta_en_formato;
    let en_24 = |f: Option<&str>, bits| exacta_en_formato(f, bits, crate::salida::codigos::FORMATO_I24);
    assert!(en_24(Some("ENTERO_24"), Some(24)) && en_24(Some("SIN_SIGNO_8"), Some(8)) && en_24(None, Some(16)));
    assert!(!en_24(Some("ENTERO_32"), Some(32)) && !en_24(Some("FLOTANTE_32"), Some(32)) && !en_24(None, None) && !en_24(None, Some(32)));
}

/// Con el ecualizador encendido y todo en 0 dB, al DAC por USB le llega lo mismo que hay en el archivo. Un preamp distinto de 0 sí cuenta
#[test]
fn por_usb_un_ecualizador_encendido_y_plano_no_toca_nada() {
    let a = wav_24(48_000, &(0..60_000).map(|i| ((i * 7_919) % 16_777_216) as f64 / 8_388_608.0 - 1.0).collect::<Vec<_>>());
    let esperado = decodificado(&a, "wav");
    for (preamp, exacta) in [(r#"{"modo":"AUTOMATICO"}"#, true), (r#"{"modo":"MANUAL","db":-3}"#, false)] {
        let eq = format!(r#"{{"version":1,"activo":true,"modo":"PARAMETRICO","preamp":{preamp},"parametrico":{{"bandas":[{{"tipo":"PICO","frecuencia_hz":1000,"ganancia_db":0,"q":1}}]}}}}"#);
        let perfiles = crate::ecualizador::FuentePerfil::nueva();
        perfiles.fijar(crate::ecualizador::leer_perfil(&eq).unwrap());
        let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, perfiles);
        s.fijar_plan(Some(PlanSalida { frecuencias_dac: vec![48_000], ..plan_24() }));
        let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
        esperar_fin(&s, h);
        assert_eq!(reg.lock().unwrap()[0].consumido == esperado, exacta, "{preamp}");
        assert_eq!(s.informe().bit_perfecta, Some(exacta), "{preamp}");
        assert_eq!(s.cadena()["cambios"], if exacta { serde_json::json!([]) } else { serde_json::json!(["ECUALIZADOR"]) });
    }
}

/// Se dice todo lo que la cambia, y por el mezclador de Android no se afirma que llegue intacta aunque Core no la toque
#[test]
fn se_dice_por_que_no_llega_intacta() {
    let cambios = |hz: u32, bits_24: bool, plan: PlanSalida, rg: &str| {
        let a = if bits_24 { wav_24(hz, &(0..40_000).map(|i| ((i * 7_919) % 16_777_216) as f64 / 33_554_432.0).collect::<Vec<_>>()) } else { wav(hz, 40_000, 5, None) };
        let s = con_plan(plan);
        let mut f = fuente(1, a, "wav");
        f.ganancia = Some(peticion_con_eq(rg));
        let (_, h) = arrancar(&s, f, Some(48_000));
        esperar_fin(&s, h);
        s.cadena()["cambios"].clone()
    };
    let usb = |plan: PlanSalida| PlanSalida { frecuencias_dac: vec![48_000], ..plan };
    let sin = r#"{"modo":"APAGADO","preamp_db":-3}"#;
    assert_eq!(cambios(48_000, true, usb(plan_24()), sin), serde_json::json!([]));
    assert_eq!(cambios(48_000, true, plan_24(), sin), serde_json::json!(["ANDROID"]));
    assert_eq!(cambios(44_100, false, usb(plan_24()), sin), serde_json::json!(["REMUESTREO"]));
    let medida = r#"{"modo":"PISTA","analisis":{"pista_lufs":-8,"pista_pico":0.9}}"#;
    assert_eq!(cambios(48_000, false, usb(plan_24()), medida), serde_json::json!(["VOLUMEN_PAREJO"]));
    assert_eq!(cambios(48_000, true, usb(PlanSalida { bits_24: false, bits_16: true, ..plan_24() }), sin), serde_json::json!(["FORMATO"]));
}

/// Remuestreada (y con la siguiente, otra familia), sale lo mismo que a 32 bits con un solo dither TPDF. La mezcla
/// de un crossfade también
#[test]
fn a_24_bits_lo_procesado_sale_redondeado() {
    let (a, b) = (wav(44_100, 60_000, 5, None), wav(88_200, 60_000, 9, None));
    let sonar = |plan: PlanSalida, crossfade: u32| {
        let s = con_plan(plan);
        s.crossfade_ms.store(crossfade, Relaxed);
        s.preparar_siguiente(if crossfade > 0 { cruce::entra(2, b.clone(), "wav", crossfade) } else { fuente(2, b.clone(), "wav") });
        esperar(|| s.foto()["siguiente"]["estado"] == "LISTA", "la siguiente lista");
        let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
        esperar_fin(&s, h);
        assert_eq!(subdesbordamientos(&s), 0);
        let c = reg.lock().unwrap()[0].consumido.clone();
        c
    };
    for crossfade in [0, 500] {
        let (en_24, en_32) = (sonar(plan_24(), crossfade), sonar(plan_mezclador(), crossfade));
        assert_eq!(en_24.len(), en_32.len());
        // Paso y medio de 24 bits son 384 pasos de 32, y medio más del redondeo de la referencia
        assert!(en_24.iter().zip(&en_32).all(|(a, b)| a & 0xFF == 0 && a.abs_diff(*b) <= 385), "24 bits = 32 con dither");
        let varianza = en_24.iter().zip(&en_32).map(|(a, b)| ((*a as f64 - *b as f64) / 256.0).powi(2)).sum::<f64>() / en_24.len() as f64;
        assert!((0.23..0.26).contains(&varianza), "un solo TPDF: {varianza}");
        assert!(en_32.iter().any(|x| x & 0xFF != 0), "la de 32 llevaba más");
    }
}

/// Antes de Android 12 no hay salida de 24 ni de 32: suena en float. Si solo falta la de 24, en 32, exacto
#[test]
fn si_android_rechaza_24_bits() {
    use crate::salida::codigos::{FORMATO_FLOTANTE, FORMATO_I24, FORMATO_I32};
    let a = wav(48_000, 20_000, 3, None);
    for (rechazar, queda, texto) in [
        ((|p| p.formato == FORMATO_I24) as fn(&Peticion) -> bool, FORMATO_I32, "ENTERO_32"),
        (|p| p.formato == FORMATO_I24 || p.formato == FORMATO_I32, FORMATO_FLOTANTE, "FLOTANTE_32"),
    ] {
        let s = con_plan(plan_24());
        let (reg, h) = arrancar_rechazando(&s, fuente(1, a.clone(), "wav"), Some(48_000), rechazar);
        esperar_fin(&s, h);
        assert_eq!((s.estado(), reg.lock().unwrap()[0].formato), (EstadoPipeline::Completado, queda));
        let ev = registro().de_sesion(s.id);
        let d = ev.iter().find(|e| e.codigo == "FORMATO_SALIDA_DEGRADADO").unwrap().datos.clone().unwrap();
        assert_eq!((d["pedido"].as_str(), d["entregado"].as_str()), (Some("ENTERO_24_EMPACADO"), Some(texto)));
        assert_eq!(serde_json::to_value(s.informe()).unwrap()["bit_perfecta"], true, "{texto}: un archivo de 16 cabe exacto");
    }
}

// ---------- Respaldo de formato (0.15.0 #4.1) ----------
// Si Android rechaza el formato del plan: float → entero 32 → entero 16, con un evento. Solo
// falla si ninguno abre.

/// Android rechaza float: suena en entero de 32, exacto, y lo dice el diagnóstico
#[test]
fn si_android_rechaza_float_se_entrega_en_entero_32() {
    use crate::salida::codigos::{FORMATO_FLOTANTE, FORMATO_I32};
    let a = wav(48_000, 20_000, 3, None);
    let s = con_plan(plan_flotante());
    let (reg, h) = arrancar_rechazando(&s, fuente(1, a.clone(), "wav"), Some(48_000), |p| p.formato == FORMATO_FLOTANTE);
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1);
    assert_eq!(r[0].formato, FORMATO_I32);
    comparar(&r[0].consumido, &decodificado(&a, "wav"), "en entero de 32, exacto");
    let ev = registro().de_sesion(s.id);
    let d = ev.iter().find(|e| e.codigo == "FORMATO_SALIDA_DEGRADADO").expect("evento de respaldo").datos.clone().unwrap();
    assert_eq!(d["pedido"], "FLOTANTE_32");
    assert_eq!(d["entregado"], "ENTERO_32");
    assert_eq!(d["rechazos"].as_array().unwrap().len(), 1);
    let conv = s.foto()["conversiones"].to_string();
    assert!(conv.contains("Entero 32") && !conv.contains("Float 32"), "{conv}");
    // Primero se intentó float en FAST y sin FAST; después entero de 32
    assert!(codigos(&s).contains(&"SALIDA_REINTENTO"));
}

/// Rechaza float y entero de 32: entero de 16 con dither (la pista se remuestrea)
#[test]
fn si_android_rechaza_float_y_32_se_entrega_en_16_con_dither() {
    use crate::salida::codigos::{FORMATO_FLOTANTE, FORMATO_I16, FORMATO_I32};
    let a = wav(44_100, 20_000, 3, None);
    let s = con_plan(plan_flotante());
    let (reg, h) = arrancar_rechazando(&s, fuente(1, a, "wav"), Some(48_000), |p| p.formato == FORMATO_FLOTANTE || p.formato == FORMATO_I32);
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    assert_eq!(r[0].formato, FORMATO_I16);
    assert!(r[0].consumido.iter().all(|v| v & 0xFFFF == 0), "solo valores de 16 bits");
    let ev = registro().de_sesion(s.id);
    let d = ev.iter().find(|e| e.codigo == "FORMATO_SALIDA_DEGRADADO").unwrap().datos.clone().unwrap();
    assert_eq!((d["pedido"].as_str(), d["entregado"].as_str()), (Some("FLOTANTE_32"), Some("ENTERO_16")));
    assert_eq!(d["rechazos"].as_array().unwrap().len(), 2);
    assert!(s.foto()["conversiones"].to_string().contains("dither TPDF"));
}

/// La segunda pista de la sesión ya se configura en el formato de respaldo (gapless intacto)
#[test]
fn el_respaldo_vale_para_toda_la_cadena() {
    use crate::salida::codigos::{FORMATO_FLOTANTE, FORMATO_I32};
    let (a, b) = (wav(44_100, 30_000, 5, None), wav(88_200, 20_000, 9, None));
    let esperado = [
        remuestreado(&decodificado_f64(&a, "wav"), SOXR, 44_100, 48_000),
        remuestreado(&decodificado_f64(&b, "wav"), SOXR, 88_200, 48_000),
    ].concat();
    let s = con_plan(plan_flotante());
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (reg, h) = arrancar_rechazando(&s, fuente(1, a, "wav"), Some(48_000), |p| p.formato == FORMATO_FLOTANTE);
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "gapless");
    assert_eq!(r[0].formato, FORMATO_I32);
    comparar(&r[0].consumido, &esperado, "A y B en entero de 32");
}

/// Si ningún formato abre, la sesión falla (como antes) con el error de la salida
#[test]
fn si_ningun_formato_abre_falla() {
    let a = wav(48_000, 20_000, 3, None);
    let s = con_plan(plan_flotante());
    let (reg, h) = arrancar_rechazando(&s, fuente(1, a, "wav"), Some(48_000), |_| true);
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::ErrorFatal);
    assert!(reg.lock().unwrap().is_empty());
    assert!(codigos(&s).contains(&"FLUJO_NO_ABIERTO"));
    assert!(!codigos(&s).contains(&"FORMATO_SALIDA_DEGRADADO"));
}

#[test]
fn cadena_de_formatos() {
    use crate::salida::codigos::{FORMATO_FLOTANTE, FORMATO_I16, FORMATO_I32};
    use crate::sesion::cadena_formatos;
    assert_eq!(cadena_formatos(FORMATO_FLOTANTE), &[FORMATO_FLOTANTE, FORMATO_I32, FORMATO_I16]);
    assert_eq!(cadena_formatos(FORMATO_I32), &[FORMATO_I32, FORMATO_I16]);
    // Con un mezclador de 16 bits se piden 16: no hay a dónde bajar
    assert_eq!(cadena_formatos(FORMATO_I16), &[FORMATO_I16]);
}

// ---------- La siguiente no llega a tiempo (0.15.0 #4.1) ----------

/// Canción muy corta (0.3 s) y la siguiente tarda en prepararse (su primer bloque tarda 0.6 s
/// en decodificarse). Lo que pasa: A suena completa; con el búfer casi vacío la cola de su
/// remuestreador se entrega (no se puede esperar más para continuar con el mismo); el búfer se
/// vacía y hay un HUECO de silencio, que se cuenta como corte; cuando B llega, suena completa en
/// la misma salida. No se pierde ni se repite ninguna muestra y la sesión no se atora.
#[test]
fn si_la_siguiente_no_llega_a_tiempo_hay_un_hueco_y_nada_se_pierde() {
    let a = wav(44_100, 13_230, 5, None); // 0.3 s
    let b = crate::propios::pruebas::archivo_lento(48_000, 48_000, 2, 600);
    let s = con_plan(plan_mezclador());
    s.preparar_siguiente(fuente(2, b, "prueba"));
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    assert_eq!(s.token_actual.load(Relaxed), 2, "B sonó");
    let c = codigos(&s);
    assert!(c.contains(&"REMUESTREO_VACIADO"), "la cola de A se entregó sin esperar a B");
    assert!(!c.contains(&"REMUESTREO_CONTINUO"));
    assert!(!c.contains(&"TRANSICION_FALLIDA"));
    assert!(subdesbordamientos(&s) > 0, "el hueco se cuenta como corte");
    // Lo que sonó: A completa y B completa, sin pérdidas ni duplicados (el silencio del hueco
    // no es audio del búfer)
    let esperado = [
        remuestreado(&decodificado_f64(&a, "wav"), SOXR, 44_100, 48_000),
        a_enteros(&pcm_lenta(48_000, 96_000)),
    ].concat();
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "la misma salida");
    comparar(&r[0].consumido, &esperado, "A + B");
    let t = s.transiciones.lock().unwrap();
    assert_eq!(t[0]["tipo"], "GAPLESS");
}

/// Tabla para CI (release, PC de GitHub): cuánto tarda en prepararse la pista siguiente (abrir,
/// decodificar y remuestrear su primer tramo de 1.5 s) con cada remuestreador. Si tarda más que
/// lo que queda de la actual, hay un hueco (ver la prueba de arriba).
#[test]
#[ignore = "tabla: cargo test --release tabla_preparacion -- --ignored --nocapture"]
fn tabla_preparacion() {
    let casos = [(44_100u32, "44.1 kHz"), (96_000, "96 kHz")];
    let rs = [("SoXR Muy alta", SOXR), ("SoXR Alta", Remuestreador::Soxr { calidad: CalidadSoxr::Alta, fase: FaseSoxr::Lineal, empinado: false }),
        ("Rubato FFT", RUBATO_FFT), ("Rubato Sinc Alta", Remuestreador::RubatoSinc { longitud: 256, calidad: CalidadSoxr::Alta }), ("Rubato Sinc Muy alta", RUBATO_SINC),
        ("Rubato Sinc 512", Remuestreador::RubatoSinc { longitud: 512, calidad: CalidadSoxr::MuyAlta })];
    println!("| Preparar la siguiente (1.5 s, PC, release) | {} |", casos.map(|c| c.1).join(" | "));
    println!("|---|{}", "---|".repeat(casos.len()));
    for (nombre, r) in rs {
        let mut celdas = Vec::new();
        for (hz, _) in casos {
            let mut ms = Vec::new();
            for _ in 0..3 {
                let s = con_plan_y(r);
                s.compartido.pausa.store(true, Relaxed);
                let (_reg, h) = arrancar(&s, fuente(1, wav(48_000, 96_000, 1, None), "wav"), Some(48_000));
                s.preparar_siguiente(fuente(2, wav(hz, hz * 4, 2, None), "wav"));
                esperar(|| codigos(&s).contains(&"PREPARACION_PISTA_COMPLETADA"), "preparada");
                let ev = registro().de_sesion(s.id);
                let e = ev.iter().find(|e| e.codigo == "PREPARACION_PISTA_COMPLETADA").unwrap();
                ms.push(e.datos.as_ref().unwrap()["ms_preparacion"].as_u64().unwrap());
                detener(&s, h);
            }
            ms.sort();
            celdas.push(format!("{} ms", ms[1]));
        }
        println!("| {nombre} | {} |", celdas.join(" | "));
    }
}

// ---------- La cadena real para la pestaña Audio (0.15.0 #5) ----------

/// La foto ligera dice la precisión real: 64 bits en todos los remuestreadores. Y el formato pedido y el entregado
#[test]
fn la_cadena_dice_la_precision_y_el_formato_reales() {
    let a = wav(44_100, 8_820, 5, None);
    for (r, bits) in [(SOXR, 64), (SOXR_ALTA, 64), (RUBATO_FFT, 64), (RUBATO_SINC, 64)] {
        let s = Sesion::nueva(Backend::AAudio, r);
        s.fijar_plan(Some(plan_flotante()));
        let (_reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
        esperar_fin(&s, h);
        let c = &s.foto_ligera()["cadena"];
        assert_eq!(c["proceso_bits"], 64);
        assert_eq!(c["remuestreo"]["estado"], "ACTIVO", "{r:?}");
        assert_eq!(c["remuestreo"]["bits"], bits, "{r:?}: {c}");
        assert_eq!(c["remuestreo"]["entrada_hz"], 44_100);
        assert_eq!(c["remuestreo"]["salida_hz"], 48_000);
        assert_eq!(c["formato_pedido"], "FLOTANTE_32");
        assert_eq!(c["formato_entregado"], "FLOTANTE_32");
        assert_eq!(c["frecuencia_entregada"], 48_000);
        assert_eq!(c["fuente"]["formato_muestra"], "ENTERO_16");
        assert_eq!(c["fuente"]["codec_float32"], false);
    }
    // Sin remuestreo (el archivo ya está a la frecuencia del mezclador): sin bits de remuestreo
    let s = con_plan(plan_flotante());
    let (_reg, h) = arrancar(&s, fuente(1, wav(48_000, 4_800, 1, None), "wav"), Some(48_000));
    esperar_fin(&s, h);
    let c = &s.foto_ligera()["cadena"];
    assert_eq!(c["remuestreo"]["estado"], "NO_NECESARIO");
    assert!(c["remuestreo"]["bits"].is_null());
    assert_eq!(c["salida_exacta"], true);
    // Con respaldo de formato: lo pedido y lo entregado difieren
    let s = con_plan(plan_flotante());
    let (_reg, h) = arrancar_rechazando(&s, fuente(1, wav(48_000, 4_800, 1, None), "wav"), Some(48_000),
        |p| p.formato == crate::salida::codigos::FORMATO_FLOTANTE);
    esperar_fin(&s, h);
    let c = &s.foto_ligera()["cadena"];
    assert_eq!((c["formato_pedido"].as_str(), c["formato_entregado"].as_str()), (Some("FLOTANTE_32"), Some("ENTERO_32")));
}

#[test]
fn bits_de_cada_remuestreador() {
    use crate::sesion::bits_de_remuestreo as b;
    assert_eq!(b(&SOXR, Some("libsoxr 0.1.3 (cr64)")), 64);
    // Lo que diga libsoxr manda
    assert_eq!(b(&SOXR, Some("libsoxr 0.1.3 (cr32)")), 32);
    assert_eq!(b(&SOXR_ALTA, None), 64);
    assert_eq!(b(&RUBATO_FFT, None), 64);
    assert_eq!(b(&RUBATO_SINC, None), 64);
}

// ---------- Modo Avanzado: frecuencia y bits (0.15.0 #6) ----------

/// Frecuencia fija: la salida va a 96 kHz aunque el mezclador sea de 48; cada pista se convierte ahí
#[test]
fn frecuencia_fija_convierte_a_esa_frecuencia() {
    let a = wav(44_100, 20_000, 5, None);
    let s = con_plan(PlanSalida { frecuencia_fija: Some(96_000), ..plan_flotante() });
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r[0].frecuencia, 96_000);
    let esperado: Vec<f32> = remuestreado_f64(&decodificado_f64(&a, "wav"), SOXR, 44_100, 96_000).iter().map(|&v| v as f32).collect();
    assert_eq!(flotantes(&r[0].consumido), esperado);
    let c = &s.foto_ligera()["cadena"];
    assert_eq!((c["frecuencia_pedida"].as_u64(), c["frecuencia_entregada"].as_u64()), (Some(96_000), Some(96_000)));
}

/// Seguir pista: sin remuestreo de Core; cambiar de frecuencia entre pistas reabre la salida
/// (no es gapless, como antes sin plan) y cada pista sale exacta
#[test]
fn seguir_pista_sin_remuestreo_y_reabre_al_cambiar_de_frecuencia() {
    let (a, b) = (wav(44_100, 20_000, 5, None), wav(96_000, 20_000, 9, None));
    let s = con_plan(PlanSalida { frecuencia_pista: true, ..plan_mezclador() });
    s.preparar_siguiente(fuente(2, b.clone(), "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.iter().map(|x| x.frecuencia).collect::<Vec<_>>(), vec![44_100, 96_000]);
    comparar(&r[0].consumido, &decodificado(&a, "wav"), "A sin convertir");
    comparar(&r[1].consumido, &decodificado(&b, "wav"), "B sin convertir");
    assert!(codigos(&s).contains(&"REMUESTREO_NO_NECESARIO"));
    assert!(!codigos(&s).contains(&"REMUESTREO_ACTIVO"));
    assert_eq!(s.transiciones.lock().unwrap()[0]["tipo"], "REINICIALIZACION_BACKEND");
    assert_eq!(s.informe().bit_perfecta, Some(true));
}

/// Si Android no abre la frecuencia pedida, la pista va a la del mezclador (convertida) y se
/// avisa; las pistas siguientes a esa frecuencia ya van ahí sin volver a intentar
#[test]
fn si_android_no_abre_la_frecuencia_va_a_la_del_mezclador() {
    let (a, b) = (wav(44_100, 20_000, 5, None), wav(44_100, 20_000, 9, None));
    let s = con_plan(PlanSalida { frecuencia_fija: Some(384_000), ..plan_mezclador() });
    s.preparar_siguiente(fuente(2, b.clone(), "wav"));
    let (reg, h) = arrancar_rechazando(&s, fuente(1, a.clone(), "wav"), Some(48_000), |p| p.frecuencia == 384_000);
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "una sola salida, a 48 kHz; B ya no intenta 384");
    assert_eq!(r[0].frecuencia, 48_000);
    let mut juntos = decodificado_f64(&a, "wav");
    juntos.extend(decodificado_f64(&b, "wav"));
    comparar(&r[0].consumido, &remuestreado(&juntos, SOXR, 44_100, 48_000), "A+B a 48 kHz, gapless");
    let ev = registro().de_sesion(s.id);
    let d = ev.iter().find(|e| e.codigo == "FRECUENCIA_SALIDA_DEGRADADA").expect("aviso").datos.clone().unwrap();
    assert_eq!((d["pedida"].as_u64(), d["entregada"].as_u64()), (Some(384_000), Some(48_000)));
    assert_eq!(ev.iter().filter(|e| e.codigo == "FRECUENCIA_SALIDA_DEGRADADA").count(), 1);
    let c = &s.foto_ligera()["cadena"];
    assert_eq!((c["frecuencia_pedida"].as_u64(), c["frecuencia_entregada"].as_u64()), (Some(384_000), Some(48_000)));
}

/// Bits de la pista: una de 16 bits sale en entero 16 exacto; la siguiente de 24 bits, en entero
/// 32: el formato cambia y la salida se reabre (misma frecuencia)
#[test]
fn bits_de_la_pista_cambia_el_formato_y_reabre() {
    use crate::salida::codigos::{FORMATO_I16, FORMATO_I32};
    let a = wav(48_000, 20_000, 3, None);
    let pcm_b: Vec<f64> = (0..20_000).map(|i| ((i * 7) % 1000) as f64 / 2000.0 - 0.25).collect();
    let b = wav_24(48_000, &pcm_b);
    let s = con_plan(PlanSalida { bits_pista: true, ..plan_flotante() });
    s.preparar_siguiente(fuente(2, b.clone(), "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.iter().map(|x| x.formato).collect::<Vec<_>>(), vec![FORMATO_I16, FORMATO_I32]);
    comparar(&r[0].consumido, &decodificado(&a, "wav"), "A en 16 exacto (sin dither)");
    comparar(&r[1].consumido, &decodificado(&b, "wav"), "B de 24 bits en entero 32, exacta");
    assert_eq!(s.transiciones.lock().unwrap()[0]["tipo"], "REINICIALIZACION_BACKEND");
}

/// Avanzado: SoXR de calidad media suena con esa calidad (antes se subía a muy alta)
#[test]
fn soxr_de_calidad_baja_se_respeta() {
    let a = wav(44_100, 20_000, 5, None);
    let media = Remuestreador::Soxr { calidad: CalidadSoxr::Media, fase: FaseSoxr::Lineal, empinado: false };
    let s = Sesion::nueva(Backend::AAudio, media);
    s.fijar_plan(Some(plan_mezclador()));
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    comparar(&reg.lock().unwrap()[0].consumido, &remuestreado(&decodificado_f64(&a, "wav"), media, 44_100, 48_000), "media");
    assert_eq!(s.foto_ligera()["cadena"]["remuestreo"]["bits"], 64);
}

// ---------- Ecualizador por pista: API (0.16.0 #4B) ----------
// En #4B el perfil de cada pista se recibe, se valida y se guarda por token. Desde #4C además
// suena (ver «el EQ de cada pista en la frontera», más abajo).

const EQ_PISTA: &str = r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":1000,"q":1.0,"ganancia_db":4.0}]}}"#;

fn peticion_con_eq(json: &str) -> PeticionGanancia {
    serde_json::from_str(json).unwrap()
}

#[test]
fn el_campo_eq_tiene_tres_estados() {
    use crate::ecualizador::EqPista;
    let ausente = peticion_con_eq(r#"{"modo":"APAGADO"}"#);
    assert_eq!(ausente.eq, None);
    assert_eq!(EqPista::de_peticion(&ausente.eq, None), EqPista::Global);
    let nulo = peticion_con_eq(r#"{"modo":"APAGADO","eq":null}"#);
    assert_eq!(nulo.eq, Some(None));
    assert_eq!(EqPista::de_peticion(&nulo.eq, None), EqPista::Ninguno);
    let objeto = peticion_con_eq(&format!(r#"{{"modo":"APAGADO","eq":{EQ_PISTA},"eq_perfil":"00000000000000ab"}}"#));
    let e = EqPista::de_peticion(&objeto.eq, objeto.eq_perfil.as_deref());
    assert_eq!(e.estado(), "PERFIL");
    assert_eq!(e.hash(), Some("00000000000000ab"), "el hash de la app (el mismo que usa su memoria)");
    // Sin hash de la app: el del texto del perfil
    let sin_hash = EqPista::de_peticion(&objeto.eq, None);
    assert_eq!(sin_hash.hash().unwrap().len(), 16);
    // Ida y vuelta: ausente no se escribe; null y objeto sí
    assert!(!serde_json::to_string(&ausente).unwrap().contains("\"eq\""));
    let vuelta: PeticionGanancia = serde_json::from_str(&serde_json::to_string(&nulo).unwrap()).unwrap();
    assert_eq!(vuelta.eq, Some(None));
    let vuelta: PeticionGanancia = serde_json::from_str(&serde_json::to_string(&objeto).unwrap()).unwrap();
    assert_eq!(vuelta, objeto);
}

#[test]
fn eq_invalido_o_que_no_es_objeto() {
    use crate::ecualizador::EqPista;
    let fuera = r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":5,"q":1}]}}"#;
    assert!(matches!(EqPista::de_texto(fuera, None), EqPista::Invalido { codigo: "FUERA_DE_RANGO", .. }));
    assert!(matches!(EqPista::de_texto("[1,2]", None), EqPista::Invalido { codigo: "PERFIL_INVALIDO", .. }));
    assert!(matches!(EqPista::de_texto("{", None), EqPista::Invalido { codigo: "JSON_INVALIDO", .. }));
    assert_eq!(EqPista::de_texto("", None), EqPista::Global);
    assert_eq!(EqPista::de_texto("null", None), EqPista::Ninguno);
    assert_eq!(EqPista::de_texto(EQ_PISTA, None).estado(), "PERFIL");
}

/// Ausente, null, objeto e inválido en la sesión: se guardan por token; la pista inválida suena
/// (sin fallar) y queda EQ_PISTA_INVALIDO. Sin EQ global, ausente, null e inválido salen tal
/// cual; desde #4C el perfil suena
#[test]
fn la_sesion_guarda_el_eq_de_cada_pista() {
    let a = wav(48_000, 9_600, 3, None);
    let referencia = decodificado(&a, "wav");
    let casos = [
        ("ausente", r#"{"modo":"APAGADO"}"#.to_string(), "GLOBAL"),
        ("null", r#"{"modo":"APAGADO","eq":null}"#.to_string(), "NINGUNO"),
        ("objeto", format!(r#"{{"modo":"APAGADO","eq":{EQ_PISTA}}}"#), "PERFIL"),
        ("inválido", r#"{"modo":"APAGADO","eq":{"version":1,"modo":"GRAFICO","grafico":{"ganancias_db":[1]}}}"#.to_string(), "INVALIDO"),
    ];
    for (nombre, peticion, estado) in casos {
        let s = con_plan(plan_mezclador());
        let mut f = fuente(7, a.clone(), "wav");
        f.ganancia = Some(peticion_con_eq(&peticion));
        let (reg, h) = arrancar(&s, f, Some(48_000));
        esperar_fin(&s, h);
        assert_eq!(s.estado(), EstadoPipeline::Completado, "{nombre}: la pista nunca falla");
        assert_eq!(s.eq_de_pista(7).estado(), estado, "{nombre}");
        assert_eq!(s.foto()["eq_pistas"]["7"]["estado"], estado, "{nombre}");
        if estado == "PERFIL" {
            // #4C: con su perfil (+4 dB a 1 kHz) ya no sale tal cual
            assert_ne!(reg.lock().unwrap()[0].consumido, referencia, "{nombre}: el perfil de la pista suena");
            assert_eq!(s.foto()["ecualizador"]["origen"], "PISTA");
        } else {
            comparar(&reg.lock().unwrap()[0].consumido, &referencia, nombre);
        }
        assert_eq!(codigos(&s).contains(&"EQ_PISTA_INVALIDO"), estado == "INVALIDO", "{nombre}");
    }
    // Sin petición de ganancia: global
    let s = con_plan(plan_mezclador());
    let (_reg, h) = arrancar(&s, fuente(9, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.eq_de_pista(9), crate::ecualizador::EqPista::Global);
}

/// La app cambia el EQ de la actual y de la siguiente por su token; un token ajeno se rechaza
#[test]
fn se_actualiza_el_eq_de_la_actual_y_de_la_siguiente_por_token() {
    use crate::ecualizador::EqPista;
    let (a, b) = (wav(48_000, 144_000, 3, None), wav(48_000, 9_600, 4, None));
    let s = con_plan(plan_mezclador());
    s.compartido.pausa.store(true, Relaxed);
    let mut fa = fuente(1, a, "wav");
    fa.ganancia = Some(peticion_con_eq(r#"{"modo":"APAGADO"}"#));
    let mut fb = fuente(2, b, "wav");
    fb.ganancia = Some(peticion_con_eq(r#"{"modo":"APAGADO","eq":null}"#));
    let (_reg, h) = arrancar(&s, fa, Some(48_000));
    s.preparar_siguiente(fb);
    esperar(|| s.token_actual.load(Relaxed) == 1, "suena A");
    assert_eq!(s.eq_de_pista(1), EqPista::Global);
    assert_eq!(s.eq_de_pista(2), EqPista::Ninguno);
    // La actual: perfil, con el hash de la app
    let r = s.fijar_eq_pista(1, EQ_PISTA, Some("00000000000000cd"));
    assert_eq!(r["ok"], true, "{r}");
    assert_eq!(r["eq"]["estado"], "PERFIL");
    assert_eq!(s.eq_de_pista(1).hash(), Some("00000000000000cd"));
    // La siguiente: perfil, luego volver al global, luego sin EQ
    assert_eq!(s.fijar_eq_pista(2, EQ_PISTA, None)["eq"]["estado"], "PERFIL");
    assert_eq!(s.fijar_eq_pista(2, "", None)["eq"]["estado"], "GLOBAL");
    assert_eq!(s.fijar_eq_pista(2, "null", None)["eq"]["estado"], "NINGUNO");
    // Inválido: se guarda como inválido (sin EQ) y se informa
    let r = s.fijar_eq_pista(2, r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":1000,"q":50}]}}"#, None);
    assert_eq!(r["error"]["codigo"], "FUERA_DE_RANGO");
    assert_eq!(s.eq_de_pista(2).estado(), "INVALIDO");
    // Un token que no es de esta sesión: error y nada guardado
    assert_eq!(s.fijar_eq_pista(99, EQ_PISTA, None)["error"]["codigo"], "TOKEN_DESCONOCIDO");
    assert_eq!(s.eq_de_pista(99), EqPista::Global);
    assert_eq!(s.fijar_eq_pista(0, EQ_PISTA, None)["error"]["codigo"], "TOKEN_DESCONOCIDO");
    let c = codigos(&s);
    assert_eq!(c.iter().filter(|x| **x == "EQ_PISTA_ACTUALIZADO").count(), 4);
    assert_eq!(c.iter().filter(|x| **x == "EQ_PISTA_INVALIDO").count(), 1);
    s.compartido.pausa.store(false, Relaxed);
    s.despertar();
    esperar_fin(&s, h);
}

/// Se recuerdan solo las pistas recientes
#[test]
fn el_eq_de_las_pistas_viejas_se_olvida() {
    let s = Sesion::nueva(Backend::AAudio, SOXR);
    let p = peticion_con_eq(r#"{"modo":"APAGADO","eq":null}"#);
    for t in 1..=20 { s.registrar_eq_pista(t, Some(&p)); }
    assert_eq!(s.eq_de_pista(20).estado(), "NINGUNO");
    assert_eq!(s.eq_de_pista(13).estado(), "NINGUNO");
    assert_eq!(s.eq_de_pista(12).estado(), "GLOBAL", "olvidada: como si no se hubiera pedido");
}

// ---------- 0.16.0 #4C: el EQ de cada pista en la frontera ----------
// El perfil de B empieza exactamente en su primera muestra de salida: si el remuestreador sigue
// de A a B, después de lo que aún debía de A. Mismo perfil: nada se toca (idéntico bit a bit).

/// Otra estructura que EQ_CORTE (dos bandas): cambia con fundido cruzado de 30 ms
const EQ_DOS: &str = r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":3000,"q":2,"ganancia_db":-4},{"tipo":"PICO","frecuencia_hz":200,"q":1,"ganancia_db":-3}]}}"#;
/// La misma estructura que EQ_CORTE (un pico): cambia con rampa de parámetros de 30 ms
const EQ_OTRO_PICO: &str = r#"{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":2500,"q":1.5,"ganancia_db":-5}]}}"#;

/// Cómo pasa la cadena de A a B
#[derive(Clone, Copy, Debug)]
enum Ruta {
    /// 48 kHz → 48 kHz sin plan: ni remuestreo ni limitador por remuestreo
    SinRemuestreo,
    /// 44.1 → 48 kHz las dos: el remuestreador sigue de A a B (continuar_remuestreo)
    Sigue(Remuestreador),
    /// A a 44.1 (SoXR, se vacía al final) y B a 48 kHz (sin remuestreo)
    Vaciado,
}

const RUTAS: [Ruta; 6] = [Ruta::SinRemuestreo, Ruta::Sigue(SOXR), Ruta::Sigue(SOXR_ALTA), Ruta::Sigue(RUBATO_FFT), Ruta::Sigue(RUBATO_SINC), Ruta::Vaciado];

fn nombre_ruta(r: Ruta) -> &'static str {
    match r {
        Ruta::SinRemuestreo => "sin remuestreo",
        Ruta::Sigue(SOXR) => "SoXR muy alta (sigue)",
        Ruta::Sigue(SOXR_ALTA) => "SoXR alta (sigue)",
        Ruta::Sigue(RUBATO_FFT) => "Rubato FFT (sigue)",
        Ruta::Sigue(RUBATO_SINC) => "Rubato Sinc 256 (sigue)",
        Ruta::Sigue(_) => "otro (sigue)",
        Ruta::Vaciado => "SoXR vaciado (A 44.1 → B 48)",
    }
}

/// Frames de entrada de A y B para cada ruta (A de 3 s con remuestreo: tiempo para preparar B en
/// debug) y la frecuencia de cada una. Largos impares para que la frontera no caiga redonda.
fn largos(r: Ruta) -> ((u32, usize), (u32, usize)) {
    match r {
        Ruta::SinRemuestreo => ((48_000, 60_017), (48_000, 40_000)),
        Ruta::Sigue(_) => ((44_100, 132_337), (44_100, 30_000)),
        Ruta::Vaciado => ((44_100, 132_337), (48_000, 40_000)),
    }
}

/// Primer frame de salida de B, calculado aparte (no con lo que usa el motor)
fn frontera_esperada(r: Ruta, a: &[u8]) -> usize {
    let ((fa, na), _) = largos(r);
    match r {
        Ruta::SinRemuestreo => na,
        // A+B convertidas de corrido: B empieza en el instante na/fa, en la salida round(na·48/44.1)
        Ruta::Sigue(_) => (na as f64 * 48_000.0 / fa as f64).round() as usize,
        // A sola, convertida y vaciada
        Ruta::Vaciado => remuestreado(&decodificado_f64(a, "wav"), SOXR, 44_100, 48_000).len() / 2,
    }
}

fn pistas_patron(r: Ruta) -> (Vec<u8>, Vec<u8>) {
    let ((fa, na), (fb, nb)) = largos(r);
    (wav(fa, na as u32, 1, None), wav(fb, nb as u32, 777, None))
}

/// Seno de 1 kHz continuo partido en A y B (la fase sigue en B)
fn pistas_seno(r: Ruta) -> (Vec<u8>, Vec<u8>) {
    let ((fa, na), (fb, nb)) = largos(r);
    let desde_b = (na as f64 * fb as f64 / fa as f64).round() as usize;
    (wav_24(fa, &seno(fa, 1_000.0, 0, na)), wav_24(fb, &seno(fb, 1_000.0, desde_b, nb)))
}

fn peticion_eq(eq: Option<&str>) -> PeticionGanancia {
    peticion_con_eq(&match eq {
        None => r#"{"modo":"APAGADO"}"#.to_string(),
        Some(t) => format!(r#"{{"modo":"APAGADO","eq":{t}}}"#),
    })
}

/// A y B (B preparada antes de arrancar) con el EQ global `global` y el de cada pista
/// (None = no se manda el campo; Some("null") = sin EQ; Some(perfil))
fn correr_con_eq(ruta: Ruta, global: Option<&str>, a: &[u8], eq_a: Option<&str>, b: &[u8], eq_b: Option<&str>) -> (Arc<Sesion>, Vec<i32>) {
    let fuente_eq = crate::ecualizador::FuentePerfil::nueva();
    if let Some(g) = global {
        fuente_eq.fijar(crate::ecualizador::leer_perfil(g).unwrap());
    }
    let r = match ruta { Ruta::Sigue(r) => r, Ruta::Vaciado => SOXR, Ruta::SinRemuestreo => Remuestreador::Ninguno };
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, r, fuente_eq);
    if !matches!(ruta, Ruta::SinRemuestreo) {
        s.fijar_plan(Some(plan_mezclador()));
    }
    let mut fa = fuente(1, a.to_vec(), "wav");
    fa.ganancia = Some(peticion_eq(eq_a));
    let mut fb = fuente(2, b.to_vec(), "wav");
    fb.ganancia = Some(peticion_eq(eq_b));
    s.preparar_siguiente(fb);
    let (reg, h) = arrancar(&s, fa, Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let c = codigos(&s);
    match ruta {
        Ruta::Sigue(r) => assert!(c.contains(&"REMUESTREO_CONTINUO"), "{r:?}: B no siguió con el remuestreador de A"),
        Ruta::Vaciado => assert!(c.contains(&"REMUESTREO_VACIADO"), "A no se vació"),
        Ruta::SinRemuestreo => {}
    }
    let r_ = reg.lock().unwrap();
    assert_eq!(r_.len(), 1, "{}: la salida no se reabre", nombre_ruta(ruta));
    (s.clone(), r_[0].consumido.clone())
}

/// Primer frame en que difieren (None si son iguales)
fn primera_diferencia(x: &[i32], y: &[i32]) -> Option<usize> {
    x.iter().zip(y).position(|(a, b)| a != b).map(|i| i / 2).or((x.len() != y.len()).then(|| x.len().min(y.len()) / 2))
}

/// Lo que dijo el motor en la frontera de B
fn frontera_de_b(s: &Sesion) -> serde_json::Value {
    registro().de_sesion(s.id).iter().rev()
        .find(|e| e.codigo == "EQ_PISTA_FRONTERA" && e.datos.as_ref().is_some_and(|d| d["token"] == 2))
        .and_then(|e| e.datos.clone())
        .unwrap_or(serde_json::Value::Null)
}

/// Mismo perfil (global o de la pista, aunque llegue por otro camino): idéntico bit a bit al
/// EQ global de siempre, por cada ruta. Sin rampa, sin fundido, sin reiniciar filtros.
#[test]
fn eq_de_pista_igual_al_que_suena_es_identico_bit_a_bit() {
    for ruta in RUTAS {
        let n = nombre_ruta(ruta);
        let (a, b) = pistas_patron(ruta);
        let referencia = correr_con_eq(ruta, Some(EQ_CORTE), &a, None, &b, None).1;
        let casos: [(&str, Option<&str>, Option<&str>, Option<&str>); 4] = [
            ("las dos con su perfil (= global)", Some(EQ_CORTE), Some(EQ_CORTE), Some(EQ_CORTE)),
            ("sin global, las dos con el perfil", None, Some(EQ_CORTE), Some(EQ_CORTE)),
            ("A con el global, B con el mismo como suyo", Some(EQ_CORTE), None, Some(EQ_CORTE)),
            // La primera pista toma el suyo de una, sin fundido desde el global (nada sonó aún)
            ("global distinto, las dos con el perfil", Some(EQ_DOS), Some(EQ_CORTE), Some(EQ_CORTE)),
        ];
        for (caso, global, eq_a, eq_b) in casos {
            let (s, x) = correr_con_eq(ruta, global, &a, eq_a, &b, eq_b);
            comparar(&x, &referencia, &format!("{n}: {caso}"));
            if eq_b.is_some() {
                let f = frontera_de_b(&s);
                assert_eq!(f["cambia"], false, "{n}: {caso}: {f}");
            }
        }
        // Sin EQ por pista (null) = sin EQ: bit-perfect como sin ecualizador
        let sin_eq = correr_con_eq(ruta, None, &a, None, &b, None).1;
        let (_, x) = correr_con_eq(ruta, Some(EQ_CORTE), &a, Some("null"), &b, Some("null"));
        comparar(&x, &sin_eq, &format!("{n}: las dos sin EQ (null) con un global puesto"));
        println!("{n}: idéntico bit a bit en los 5 casos ({} frames)", x.len() / 2);
    }
}

/// Perfil distinto en B: lo de antes de la frontera es exactamente lo de A con su perfil, y el
/// primer frame distinto es justo el primero de B (calculado aparte), con cada remuestreador
#[test]
fn eq_de_pista_cambia_exactamente_en_la_primera_muestra_de_b() {
    for ruta in RUTAS {
        let n = nombre_ruta(ruta);
        let (a, b) = pistas_patron(ruta);
        let frontera = frontera_esperada(ruta, &a);
        let con_a = correr_con_eq(ruta, Some(EQ_CORTE), &a, None, &b, None).1;
        let sin_eq = correr_con_eq(ruta, None, &a, None, &b, None).1;
        for (caso, eq_b) in [("fundido (otra estructura)", EQ_DOS), ("rampa (misma estructura)", EQ_OTRO_PICO), ("sin EQ (null)", "null")] {
            let (s, x) = correr_con_eq(ruta, Some(EQ_CORTE), &a, None, &b, Some(eq_b));
            assert_eq!(x.len(), con_a.len(), "{n}: {caso}: ni hueco ni frames de más");
            let primera = primera_diferencia(&x, &con_a);
            let f = frontera_de_b(&s);
            println!("{n} · {caso}: frontera {frontera}, primer frame distinto {primera:?}, diferido {} frames", f["frames_diferido"]);
            assert_eq!(primera, Some(frontera), "{n}: {caso}: el cambio no empieza en la primera muestra de B");
            assert_eq!(f["cambia"], true, "{n}: {caso}");
            let diferido = f["frames_diferido"].as_u64().unwrap();
            assert_eq!(diferido > 0, matches!(ruta, Ruta::Sigue(_)), "{n}: {caso}: solo se difiere si el remuestreador sigue");
            if eq_b == "null" {
                // Tras el fundido B sale tal cual, igual que sin ecualizador
                let desde = (frontera + 1_440 + 16_384) * 2;
                comparar(&x[desde..], &sin_eq[desde..], &format!("{n}: B sin EQ tras el fundido"));
            }
        }
    }
}

/// Sin chasquido: un seno continuo partido en A y B; el cambio de perfil en la frontera no salta
/// más que las propias señales (con un 5 % de tolerancia). Un cambio de golpe saltaría mucho más.
#[test]
fn eq_de_pista_sin_chasquido_en_la_frontera() {
    for ruta in RUTAS {
        let n = nombre_ruta(ruta);
        let (a, b) = pistas_seno(ruta);
        let frontera = frontera_esperada(ruta, &a);
        let con_a = correr_con_eq(ruta, Some(EQ_CORTE), &a, None, &b, None).1;
        for (caso, eq_b) in [("fundido", EQ_DOS), ("rampa", EQ_OTRO_PICO), ("sin EQ", "null")] {
            let global_b = (eq_b != "null").then_some(eq_b);
            let con_b = correr_con_eq(ruta, global_b, &a, None, &b, None).1;
            let (_, x) = correr_con_eq(ruta, Some(EQ_CORTE), &a, None, &b, Some(eq_b));
            let tope = salto_maximo(&con_a).max(salto_maximo(&con_b));
            let salto = salto_maximo(&x);
            // Lo que saltaría si se cambiara de golpe en la frontera (de una señal a la otra)
            let de_golpe = (frontera..frontera + 48).map(|k| (con_a[k * 2] as f64 - con_b[k * 2] as f64).abs() / 2_147_483_648.0).fold(0.0, f64::max);
            println!("{n} · {caso}: salto máximo {salto:.5} (referencias {tope:.5}; de golpe sería ≈ {:.5})", tope + de_golpe);
            assert!(salto <= tope * 1.05, "{n}: {caso}: chasquido en la frontera ({salto:.5} > {tope:.5})");
        }
    }
}

/// Búsqueda dentro de B: sigue con el perfil de B (se rehace con el suyo, no con el global)
#[test]
fn busqueda_en_b_sigue_con_su_eq() {
    let (a, b) = (wav(44_100, 132_300, 1, None), wav(44_100, 441_000, 777, None));
    let fuente_eq = crate::ecualizador::FuentePerfil::nueva();
    fuente_eq.fijar(crate::ecualizador::leer_perfil(EQ_CORTE).unwrap());
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, SOXR, fuente_eq);
    s.fijar_plan(Some(plan_mezclador()));
    let mut fb = fuente(2, b, "wav");
    fb.ganancia = Some(peticion_eq(Some(EQ_DOS)));
    s.preparar_siguiente(fb);
    let (_reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar(|| s.token_actual.load(Relaxed) == 2, "suena B");
    assert!(s.buscar(5_000));
    esperar_fin(&s, h);
    assert!(codigos(&s).contains(&"BUSQUEDA"));
    let eq = &s.foto()["ecualizador"];
    assert_eq!(eq["bandas"], 2, "{eq}");
    assert_eq!(eq["origen"], "PISTA", "{eq}");
}

/// Cambios en vivo por token: la actual cambia ya (con fundido), la siguiente empieza con el
/// nuevo; el global no toca a una pista con EQ propio
#[test]
fn eq_de_pista_en_vivo_para_la_actual_y_la_siguiente() {
    // A de 10 s: el búfer no alcanza a tenerla entera mientras está en pausa
    let (a, b) = (wav(48_000, 480_000, 3, None), wav(48_000, 48_000, 4, None));
    let decodificada_a = decodificado(&a, "wav");
    let fuente_eq = crate::ecualizador::FuentePerfil::nueva();
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, fuente_eq.clone());
    s.compartido.pausa.store(true, Relaxed);
    let mut fa = fuente(1, a, "wav");
    fa.ganancia = Some(peticion_eq(Some("null")));
    let mut fb = fuente(2, b, "wav");
    fb.ganancia = Some(peticion_eq(Some("null")));
    let (reg, h) = arrancar(&s, fa, Some(48_000));
    s.preparar_siguiente(fb);
    esperar(|| s.token_actual.load(Relaxed) == 1, "suena A");
    // Que ya haya audio de A en el búfer (si no, A tomaría el cambio desde su primera muestra)
    esperar(|| s.metricas.conversion_salida.load(Relaxed) >= 48_000, "A en el búfer");
    assert_eq!(s.fijar_eq_pista(1, EQ_DOS, None)["ok"], true);
    assert_eq!(s.fijar_eq_pista(2, EQ_OTRO_PICO, Some("00000000000000ef"))["ok"], true);
    // El global cambia: ninguna de las dos lo sigue (tienen el suyo)
    fuente_eq.fijar(crate::ecualizador::leer_perfil(EQ_CORTE).unwrap());
    s.compartido.pausa.store(false, Relaxed);
    s.despertar();
    esperar_fin(&s, h);
    let consumido = reg.lock().unwrap()[0].consumido.clone();
    // A: empezó tal cual (null) y desde el cambio en vivo va ecualizada; nunca vuelve a ser tal cual
    let primera = primera_diferencia(&consumido[..decodificada_a.len()], &decodificada_a).expect("A nunca se ecualizó");
    assert!(primera > 0 && primera < 480_000, "{primera}");
    assert_ne!(&consumido[decodificada_a.len() - 2_000..decodificada_a.len()], &decodificada_a[decodificada_a.len() - 2_000..]);
    // B: su perfil actualizado (una banda a 2.5 kHz), con el hash de la app
    let eq = &s.foto()["ecualizador"];
    assert_eq!(eq["origen"], "PISTA", "{eq}");
    assert_eq!(eq["detalle"][0]["frecuencia_hz"], 2500.0, "{eq}");
    assert_eq!(eq["perfil_hash"], "00000000000000ef", "{eq}");
}

/// La memoria del preamp adaptativo se compara con el hash del perfil de la pista
#[test]
fn memoria_del_preamp_con_el_perfil_de_la_pista() {
    let a = wav_ladrillo(48_000, 240_000);
    // El global es otro: la memoria vale por el de la pista
    let fuente_eq = crate::ecualizador::FuentePerfil::nueva();
    fuente_eq.fijar_con_texto(crate::ecualizador::leer_perfil(EQ_CORTE).unwrap(), EQ_CORTE);
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, fuente_eq);
    let hash = crate::ecualizador::texto_hash(crate::ecualizador::hash_perfil(EQ_CORTE_MEDIOS));
    let mut f = fuente(1, a, "wav");
    let mut p = peticion_eq(Some(EQ_CORTE_MEDIOS));
    p.eq_adaptativo_db = Some(-2.5);
    p.eq_perfil = Some(hash.clone());
    f.ganancia = Some(p);
    let (_reg, h) = arrancar(&s, f, Some(48_000));
    esperar_fin(&s, h);
    let ligera = s.foto_ligera();
    assert_eq!(ligera["eq_adaptativo"]["origen"], "MEMORIA", "{}", ligera["eq_adaptativo"]);
    assert_eq!(ligera["eq_adaptativo"]["perfil_hash"], hash.as_str());
    assert_eq!(s.metricas.muestras_limitadas.load(Relaxed), 0);
}

/// Sin el campo eq en ninguna pista: el global sigue mandando en vivo, como antes del #4
#[test]
fn sin_eq_por_pista_el_global_sigue_en_vivo() {
    let (a, b) = (wav(48_000, 96_000, 3, None), wav(48_000, 48_000, 4, None));
    let fuente_eq = crate::ecualizador::FuentePerfil::nueva();
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, fuente_eq.clone());
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (_reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar(|| s.token_actual.load(Relaxed) == 1, "suena A");
    fuente_eq.fijar(crate::ecualizador::leer_perfil(EQ_DOS).unwrap());
    esperar_fin(&s, h);
    let eq = &s.foto()["ecualizador"];
    assert_eq!(eq["bandas"], 2, "{eq}");
    assert_eq!(eq["origen"], "GLOBAL", "{eq}");
    assert!(!codigos(&s).contains(&"EQ_PISTA_FRONTERA"), "sin EQ por pista no hay nada que decir");
}

// ---------- 0.16.0 #4D: correcciones ----------

/// Preparar la siguiente 10 veces (más que EQ_PISTAS_MAX) no olvida el EQ de la que suena ni el
/// de la siguiente vigente; y fijar el EQ de la actual sigue funcionando
#[test]
fn diez_preparaciones_no_olvidan_el_eq_de_la_que_suena() {
    use crate::ecualizador::EqPista;
    let a = wav(48_000, 480_000, 3, None);
    let s = con_plan(plan_mezclador());
    s.compartido.pausa.store(true, Relaxed);
    let mut fa = fuente(1, a, "wav");
    fa.ganancia = Some(peticion_eq(Some(EQ_CORTE)));
    let (_reg, h) = arrancar(&s, fa, Some(48_000));
    esperar(|| s.token_actual.load(Relaxed) == 1, "suena A");
    for t in 2..=11 {
        let mut f = fuente(t, wav(48_000, 4_800, t as i32, None), "wav");
        f.ganancia = Some(peticion_eq(Some("null")));
        s.preparar_siguiente(f);
    }
    assert_eq!(s.eq_de_pista(1).estado(), "PERFIL", "la que suena conserva su EQ");
    assert_eq!(s.eq_de_pista(11), EqPista::Ninguno, "la siguiente vigente también");
    // Las preparaciones viejas (reemplazadas) sí se olvidan: el mapa no crece sin límite
    assert_eq!(s.eq_de_pista(2), EqPista::Global);
    assert_eq!(s.foto()["eq_pistas"].as_object().unwrap().len(), 8);
    // La actual se sigue pudiendo cambiar por su token
    assert_eq!(s.fijar_eq_pista(1, EQ_DOS, None)["ok"], true);
    assert_eq!(s.eq_de_pista(1).estado(), "PERFIL");
    s.compartido.pausa.store(false, Relaxed);
    s.despertar();
    s.parar.store(true, Relaxed);
    s.despertar();
    esperar_fin(&s, h);
}

/// La consola dice qué perfil (nombre y nivel que manda la app) entra en la frontera, cuándo la
/// app lo cambia en vivo y cuándo el cambio ya se aplicó
#[test]
fn la_consola_dice_el_nombre_y_cuando_se_aplica_el_cambio_en_vivo() {
    let con_nombre = |perfil: &str, nombre: &str, nivel: &str| {
        let mut v: serde_json::Value = serde_json::from_str(perfil).unwrap();
        v["nombre"] = nombre.into();
        v["nivel"] = nivel.into();
        v.to_string()
    };
    let a = wav(48_000, 480_000, 3, None);
    let s = Sesion::nueva_con_ecualizador(Backend::AAudio, Remuestreador::Ninguno, crate::ecualizador::FuentePerfil::nueva());
    s.compartido.pausa.store(true, Relaxed);
    let mut fa = fuente(1, a, "wav");
    fa.ganancia = Some(peticion_eq(Some(&con_nombre(EQ_CORTE, "Rock", "PLAYLIST"))));
    let (_reg, h) = arrancar(&s, fa, Some(48_000));
    esperar(|| s.metricas.conversion_salida.load(Relaxed) >= 48_000, "A en el búfer");
    let r = s.fijar_eq_pista(1, &con_nombre(EQ_DOS, "Jazz", "CANCION"), Some("00000000000000aa"));
    assert_eq!(r["eq"]["nombre"], "Jazz");
    assert_eq!(r["eq"]["nivel"], "CANCION");
    s.compartido.pausa.store(false, Relaxed);
    s.despertar();
    esperar_fin(&s, h);
    let ev = registro().de_sesion(s.id);
    let texto = |c: &str| ev.iter().filter(|e| e.codigo == c).map(|e| e.descripcion.clone()).collect::<Vec<_>>();
    let frontera = texto("EQ_PISTA_FRONTERA");
    assert!(frontera.iter().any(|m| m.contains("«Rock» (playlist)")), "{frontera:?}");
    let actualizado = texto("EQ_PISTA_ACTUALIZADO");
    assert!(actualizado.iter().any(|m| m.contains("«Jazz» (canción)") && m.contains("la que suena")), "{actualizado:?}");
    let en_vivo = texto("EQ_PISTA_EN_VIVO");
    assert!(en_vivo.iter().any(|m| m.contains("«Jazz» (canción)") && m.contains("aplicado ya")), "{en_vivo:?}");
    // El nombre no cambia el sonido: lo que se aplicó es el perfil de dos bandas
    assert_eq!(s.foto()["ecualizador"]["bandas"], 2);
}

// ---------- DSD cortado: el aviso de la sesión (0.18.0, punto 4) ----------

/// Un DSD cortado deja ARCHIVO_INCOMPLETO en los eventos con el nombre del archivo y los frames
/// que faltaron; el mismo archivo completo no lo deja
#[test]
fn dsd_cortado_avisa_con_el_nombre_y_lo_que_falto() {
    let f = 2_822_400;
    let dsf = crate::dsd::pruebas::dsf(f, &crate::dsd::pruebas::senal(f, 0.5, [1_000.0, 1_000.0], 0.4));
    let dir = std::env::temp_dir().join(format!("nepantla-dsd-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    for (nombre, bytes, cortado) in [("completo.dsf", dsf.clone(), false), ("cortado a la mitad.dsf", dsf[..dsf.len() / 2].to_vec(), true)] {
        let ruta = dir.join(nombre);
        std::fs::write(&ruta, &bytes).unwrap();
        let s = sin_remuestreo();
        let fuente = crate::sesion::fuente_de_archivo(&s, std::fs::File::open(&ruta).unwrap(), "dsf".into(), 7);
        let (_reg, h) = arrancar(&s, fuente, Some(48_000));
        esperar_fin(&s, h);
        let eventos = registro().de_sesion(s.id);
        let aviso = eventos.iter().find(|e| e.codigo == "ARCHIVO_INCOMPLETO");
        if !cortado {
            assert!(aviso.is_none(), "un archivo completo no avisa: {:?}", aviso.map(|e| &e.descripcion));
            continue;
        }
        let aviso = aviso.expect("falta ARCHIVO_INCOMPLETO");
        assert!(aviso.descripcion.contains(nombre), "{}", aviso.descripcion);
        let datos = aviso.datos.as_ref().unwrap();
        assert_eq!(datos["archivo"], nombre);
        assert_eq!(datos["esperados"], 176_400);
        let faltan = datos["faltan"].as_u64().unwrap();
        assert!((80_000..96_000).contains(&faltan), "faltaron {faltan}");
        assert!(aviso.descripcion.contains(&format!("faltaron {faltan}")), "{}", aviso.descripcion);
        assert_eq!(datos["ms_faltan"], faltan * 1000 / 352_800);
    }
    let _ = std::fs::remove_dir_all(&dir);
}

/// DSD_ABIERTO en la consola de eventos: tasa, canales, frames declarados, retardo y ms de
/// apertura, de la primera pista y de la siguiente (gapless)
#[test]
fn dsd_abierto_deja_su_diagnostico_en_los_eventos() {
    let s = sin_remuestreo();
    let (a, b) = (2_822_400u32, 11_289_600u32);
    s.preparar_siguiente(fuente(2, crate::dsd::pruebas::dff(b, &crate::dsd::pruebas::senal(b, 0.1, [1_000.0, 1_000.0], 0.4)), "dff"));
    let (_reg, h) = arrancar(&s, fuente(1, crate::dsd::pruebas::dsf(a, &crate::dsd::pruebas::senal(a, 0.2, [1_000.0, 1_000.0], 0.4)), "dsf"), Some(48_000));
    esperar_fin(&s, h);
    let eventos = registro().de_sesion(s.id);
    let abiertos: Vec<_> = eventos.iter().filter(|e| e.codigo == "DSD_ABIERTO").collect();
    assert_eq!(abiertos.len(), 2, "uno por pista");
    // La siguiente se prepara en su propio hilo: el orden entre las dos no está fijo
    for (token, tasa, frames, contenedor) in [(1u64, "DSD64", 70_560u64, "DSF"), (2, "DSD256", 35_280, "DFF")] {
        let e = abiertos.iter().find(|e| e.pista == Some(token)).unwrap_or_else(|| panic!("falta DSD_ABIERTO de la pista {token}"));
        let d = e.datos.as_ref().unwrap();
        assert_eq!(d["tasa"], tasa);
        assert_eq!(d["contenedor"], contenedor);
        assert_eq!(d["canales"], 2);
        assert_eq!(d["frames_total"], frames);
        let p = crate::dsd::plan(d["frecuencia_dsd"].as_u64().unwrap() as u32).unwrap();
        assert_eq!(d["retardo_frames"], p.retardo());
        assert!((d["retardo_exacto"].as_f64().unwrap() - p.retardo_exacto()).abs() < 1e-4);
        assert!(d["ms_apertura"].as_f64().unwrap() >= 0.0);
        assert!(e.descripcion.starts_with(&format!("{tasa} · 2 canales · {frames} frames declarados")), "{}", e.descripcion);
        assert!(e.descripcion.contains("abierto en"), "{}", e.descripcion);
    }
}

/// 0.20.0 #3: DSD_ABIERTO dice el modo y la precisión, y el informe trae la sección «dsd» de la
/// pista que se oye (frecuencia DSD, modo, precisión, ritmo del decodificador, subdesbordamientos).
/// Un archivo que no es DSD no la tiene.
#[test]
fn dsd_modo_y_precision_en_el_evento_y_en_el_informe() {
    let f = 5_644_800u32;
    let bytes = crate::dsd::pruebas::dsf(f, &crate::dsd::pruebas::senal(f, 0.2, [1_000.0, 1_000.0], 0.4));
    for (ligero, en_f32, salida, modo, precision) in [(false, false, 352_800u64, "normal", "f64"), (true, true, 176_400, "ligero", "f32"),
        (true, false, 176_400, "ligero", "f64"), (false, true, 352_800, "normal", "f32")] {
        let s = sin_remuestreo();
        let o = crate::dsd::OpcionesDsd { ligero, en_f32 };
        let (_reg, h) = arrancar(&s, fuente(7, bytes.clone(), "dsf").con_dsd(o), Some(48_000));
        esperar_fin(&s, h);
        let eventos = registro().de_sesion(s.id);
        let e = eventos.iter().find(|e| e.codigo == "DSD_ABIERTO").expect("falta DSD_ABIERTO");
        let d = e.datos.as_ref().unwrap();
        assert_eq!(d["modo"], modo);
        assert_eq!(d["precision"], precision);
        assert_eq!(d["frecuencia_salida"], salida);
        assert!(e.descripcion.contains(&format!("modo {modo} · {precision}")), "{}", e.descripcion);
        let informe = serde_json::to_value(s.informe()).unwrap();
        let x = &informe["dsd"];
        assert_eq!(x["tasa"], "DSD128", "{o:?}: {x}");
        assert_eq!(x["frecuencia_dsd"], f);
        assert_eq!(x["frecuencia_salida"], salida);
        assert_eq!(x["modo"], modo);
        assert_eq!(x["precision"], precision);
        assert!(x["factor_tiempo_real_promedio"].as_f64().is_some_and(|v| v > 0.0), "{x}");
        assert!(x["subdesbordamientos_motor"].is_u64(), "{x}");
        assert!(informe["origen"]["conversion_pcm"].as_str().unwrap().contains(&format!("en {precision}")), "{}", informe["origen"]["conversion_pcm"]);
    }
    // Sin DSD no hay sección
    let s = sin_remuestreo();
    let (_reg, h) = arrancar(&s, fuente(8, wav(44_100, 4_410, 2, None), "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert!(serde_json::to_value(s.informe()).unwrap().get("dsd").is_none());
}

/// La foto (nativeEstado: de ahí arma la app el informe que se exporta) trae la sección «dsd» con
/// la sesión todavía sonando, y sus cifras son de la pista que se oye, no de la sesión. Los campos
/// son los de pruebas/diagnostico/foto_dsd.json, que también usa la prueba de la app.
#[test]
fn dsd_en_la_foto_mientras_suena_y_por_pista() {
    let contrato: serde_json::Value = serde_json::from_str(include_str!("../pruebas/diagnostico/foto_dsd.json")).unwrap();
    let claves = |v: &serde_json::Value| { let mut k: Vec<String> = v["dsd"].as_object().expect("falta la sección dsd").keys().cloned().collect(); k.sort(); k };
    let (a, b) = (5_644_800u32, 2_822_400u32);
    let dsf = |f: u32| crate::dsd::pruebas::dsf(f, &crate::dsd::pruebas::senal(f, 1.5, [1_000.0, 1_000.0], 0.4));
    let s = sin_remuestreo();
    // Lo que la sesión ya contaba antes de la pista no es suyo
    s.metricas.subdesbordamientos_motor.store(5, Relaxed);
    s.preparar_siguiente(fuente(2, dsf(b), "dsf"));
    let (_reg, h) = arrancar(&s, fuente(1, dsf(a), "dsf").con_dsd(crate::dsd::OpcionesDsd { ligero: false, en_f32: true }), Some(48_000));
    esperar(|| s.estado() == EstadoPipeline::Reproduciendo && s.compartido.posicion_frames.load(Relaxed) > 0, "la primera suena");
    // El mínimo es por ventanas de 1 s de audio: sale con el primer segundo decodificado
    esperar(|| !s.foto()["dsd"]["factor_tiempo_real_min"].is_null(), "el primer segundo decodificado");
    assert_eq!(s.token_actual.load(Relaxed), 1);
    s.compartido.pausa.store(true, Relaxed);
    let foto = s.foto();
    assert!(!s.estado().es_final(), "la sesión sigue viva");
    assert_eq!(claves(&foto), claves(&contrato));
    let x = &foto["dsd"];
    assert_eq!((x["tasa"].as_str(), x["modo"].as_str(), x["precision"].as_str()), (Some("DSD128"), Some("normal"), Some("f32")), "{x}");
    assert!(x["factor_tiempo_real_promedio"].as_f64().is_some_and(|v| v > 0.0), "{x}");
    assert!(x["factor_tiempo_real_min"].as_f64().is_some_and(|v| v > 0.0), "{x}");
    let antes = x["subdesbordamientos_motor"].as_u64().unwrap();
    assert!(antes < 5, "los 5 de antes no son de esta pista: {x}");
    // Los que haya mientras suena sí
    s.metricas.subdesbordamientos_motor.fetch_add(3, Relaxed);
    assert_eq!(s.foto()["dsd"]["subdesbordamientos_motor"].as_u64(), Some(antes + 3));
    assert_eq!(serde_json::to_value(s.informe()).unwrap()["dsd"], s.foto()["dsd"], "el informe y la foto dicen lo mismo");
    s.compartido.pausa.store(false, Relaxed);
    // La siguiente (gapless) trae lo suyo: sus ajustes y su cuenta desde cero
    esperar(|| s.token_actual.load(Relaxed) == 2, "la segunda pista");
    let x = s.foto()["dsd"].clone();
    assert_eq!((x["tasa"].as_str(), x["precision"].as_str()), (Some("DSD64"), Some("f64")), "{x}");
    assert!(x["subdesbordamientos_motor"].as_u64().unwrap() < 3, "los de la pista anterior no cuentan: {x}");
    esperar_fin(&s, h);
    assert!(s.foto()["dsd"].is_object(), "al terminar sigue la última pista");

    // Una pista que no es DSD: null
    let s = sin_remuestreo();
    let (_reg, h) = arrancar(&s, fuente(3, wav(44_100, 4_410, 2, None), "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert!(s.foto()["dsd"].is_null());
}

/// Gapless entre dos DSD que son un mismo flujo (un disco en vivo): lo que sale por la salida es
/// idéntico al flujo entero, muestra por muestra. Si la siguiente se cancela, la pista termina
/// como si no la hubiera habido.
#[test]
fn dsd_gapless_es_continuo_muestra_por_muestra() {
    let f = 2_822_400u32;
    let bits = crate::dsd::pruebas::senal(f, 3.0, [1_000.0, 997.0], 0.4);
    // A 2.70025 s: en el pico del seno, donde el corte se notaba más. La primera es más larga
    // que el búfer: se sigue decodificando mientras se prepara la siguiente
    let corte = (f as f64 * 2.70025) as usize / 64 * 64;
    let parte = |r: std::ops::Range<usize>| crate::dsd::pruebas::dsf(f, &[bits[0][r.clone()].to_vec(), bits[1][r].to_vec()]);
    let (a, b) = (parte(0..corte), parte(corte..bits[0].len()));
    let correr = |cancelar: bool| {
        let s = sin_remuestreo();
        let (reg, h) = arrancar(&s, fuente(1, a.clone(), "dsf"), Some(48_000));
        // Como la app: se prepara con la primera ya sonando
        esperar(|| s.estado() == EstadoPipeline::Reproduciendo, "la primera suena");
        s.preparar_siguiente(fuente(2, b.clone(), "dsf"));
        esperar(|| s.foto()["siguiente"]["estado"] == "LISTA", "la siguiente lista");
        assert_eq!(s.token_decodificando.load(Relaxed), 1, "la primera se sigue decodificando");
        if cancelar {
            assert!(s.cancelar_siguiente());
        }
        esperar_fin(&s, h);
        let mut r = reg.lock().unwrap();
        assert_eq!(r.len(), 1, "una sola salida");
        std::mem::take(&mut r[0].consumido)
    };
    let (junto, cancelada) = std::thread::scope(|x| {
        let c = x.spawn(|| correr(true));
        (correr(false), c.join().unwrap())
    });
    comparar(&junto, &decodificado(&parte(0..bits[0].len()), "dsf"), "A+B contra el flujo entero");
    comparar(&cancelada, &decodificado(&a, "dsf"), "A con la siguiente cancelada");
}

// ---------- Frecuencia de salida 8 000–768 000 Hz (0.19.0, punto 3) ----------

/// WAV de 44.1 kHz con otra frecuencia declarada en la cabecera (y su byte rate, si cabe)
fn wav_que_declara(frecuencia: u32) -> Vec<u8> {
    let mut v = wav(44_100, 4_000, 3, None);
    v[24..28].copy_from_slice(&frecuencia.to_le_bytes());
    v[28..32].copy_from_slice(&frecuencia.saturating_mul(4).to_le_bytes());
    v
}

/// El último error de pista que anotó la sesión (código)
fn error_final(s: &Sesion) -> Option<&'static str> {
    s.errores_pistas.lock().unwrap().back().map(|e| e.codigo)
}

/// Un WAV que declara 4 000 000 000 Hz: error claro al abrir (antes pedía un búfer de 32 GB),
/// sin plan y con un plan que sigue la frecuencia de la pista
#[test]
fn wav_de_4_000_000_000_hz_da_frecuencia_no_soportada() {
    let bytes = wav_que_declara(4_000_000_000);
    for s in [sin_remuestreo(), con_plan(PlanSalida { frecuencia_pista: true, ..plan_mezclador() })] {
        let (reg, h) = arrancar(&s, fuente(1, bytes.clone(), "wav"), Some(48_000));
        esperar_fin(&s, h);
        assert_eq!(s.estado(), EstadoPipeline::ErrorFatal);
        assert_eq!(error_final(&s), Some("FRECUENCIA_NO_SOPORTADA"));
        assert!(reg.lock().unwrap().is_empty(), "no se abrió ninguna salida");
        assert_eq!(crate::contratos::categoria_error("FRECUENCIA_NO_SOPORTADA"), "CODEC_NO_SOPORTADO");
    }
}

/// De 1 a 999 Hz tampoco es audio: el mismo error al sonar, como siguiente y al analizar, y también en un Matroska. Desde
/// 1000 se convierte
#[test]
fn una_frecuencia_de_archivo_imposible_no_se_abre() {
    let mka = |hz: f64| {
        let mut b = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/pruebas/formatos/flac_sin_cues.mka")).unwrap();
        // SamplingFrequency, en coma flotante de 8 bytes
        let en = b.windows(3).position(|w| w == [0xb5, 0x88, 0x40]).unwrap();
        b[en + 2..en + 10].copy_from_slice(&hz.to_be_bytes());
        b
    };
    let analizar = |b: Vec<u8>, ext: &str| crate::analisis::analizar(Box::new(std::io::Cursor::new(b)), ext, &AtomicBool::new(false), &|| false);
    for (bytes, ext) in [(wav_que_declara(1), "wav"), (wav_que_declara(10), "wav"), (wav_que_declara(999), "wav"), (wav_que_declara(768_001), "wav"),
        (mka(1.0), "mka"), (mka(4e9), "mka")] {
        let s = con_plan(plan_mezclador());
        let (reg, h) = arrancar(&s, fuente(1, bytes.clone(), ext), Some(48_000));
        esperar_fin(&s, h);
        assert_eq!((s.estado(), error_final(&s)), (EstadoPipeline::ErrorFatal, Some("FRECUENCIA_NO_SOPORTADA")));
        assert!(reg.lock().unwrap().is_empty());
        // Como siguiente: la que suena termina bien
        let s = con_plan(plan_mezclador());
        let (_, h) = arrancar(&s, fuente(1, wav(44_100, 44_100, 5, None), "wav"), Some(48_000));
        s.preparar_siguiente(fuente(2, bytes.clone(), ext));
        esperar_fin(&s, h);
        assert_eq!((s.estado(), error_final(&s)), (EstadoPipeline::Completado, Some("FRECUENCIA_NO_SOPORTADA")));
        let i = analizar(bytes, ext).unwrap();
        assert!(i.estado == crate::analisis::EstadoArchivo::Danado && i.lufs.is_none());
    }
    for hz in [1_000, 7_999, 8_000] {
        let s = con_plan(plan_mezclador());
        let (_, h) = arrancar(&s, fuente(1, wav_que_declara(hz), "wav"), Some(48_000));
        esperar_fin(&s, h);
        assert_eq!(s.estado(), EstadoPipeline::Completado, "{hz}");
    }
}

/// Un archivo de 5 kHz sin plan saldría tal cual a 5 kHz: error al abrir la salida, antes de
/// reservar el búfer. Con el plan (mezclador a 48 kHz) se convierte y suena.
#[test]
fn salida_por_debajo_de_8_khz_da_frecuencia_no_soportada() {
    let bytes = wav_que_declara(5_000);
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, fuente(1, bytes.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::ErrorFatal);
    assert_eq!(error_final(&s), Some("FRECUENCIA_NO_SOPORTADA"));
    assert!(reg.lock().unwrap().is_empty());
    let s = con_plan(plan_mezclador());
    let (reg, h) = arrancar(&s, fuente(1, bytes, "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    assert_eq!(reg.lock().unwrap()[0].frecuencia, 48_000);
}

/// Una frecuencia fija imposible en el plan (900 kHz) no reserva nada: la pista va a la del
/// mezclador, como cuando Android rechaza una frecuencia
#[test]
fn frecuencia_fija_fuera_de_rango_va_a_la_del_mezclador() {
    let s = con_plan(PlanSalida { frecuencia_fija: Some(900_000), ..plan_mezclador() });
    let (reg, h) = arrancar(&s, fuente(1, wav(44_100, 20_000, 5, None), "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert_eq!(s.estado(), EstadoPipeline::Completado);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1);
    assert_eq!(r[0].frecuencia, 48_000);
    let ev = registro().de_sesion(s.id);
    let d = ev.iter().find(|e| e.codigo == "FRECUENCIA_SALIDA_DEGRADADA").expect("aviso").datos.clone().unwrap();
    assert_eq!((d["pedida"].as_u64(), d["entregada"].as_u64()), (Some(900_000), Some(48_000)));
}

#[test]
fn rango_de_frecuencias_de_salida() {
    use crate::salida::plan::frecuencia_soportada;
    assert!(frecuencia_soportada(8_000) && frecuencia_soportada(768_000) && frecuencia_soportada(44_100));
    assert!(!frecuencia_soportada(7_999) && !frecuencia_soportada(768_001) && !frecuencia_soportada(4_000_000_000));
}

// ---------- NaN e infinito (0.19.0, punto 4) ----------

/// WAV float32 estéreo a 48 kHz: tono a 0.5 con 10 NaN, 5 +∞ y 5 −∞ repartidos
fn wav_float_no_finito() -> (Vec<u8>, u64) {
    let frames = 24_000usize;
    let mut m: Vec<f32> = (0..frames * 2).map(|i| 0.5 * (2.0 * std::f32::consts::PI * 997.0 * (i / 2) as f32 / 48_000.0).sin()).collect();
    for k in 0..10 { m[1_000 + k * 997] = f32::NAN; }
    for k in 0..5 { m[20_000 + k * 101] = f32::INFINITY; m[30_000 + k * 103] = f32::NEG_INFINITY; }
    let datos: Vec<u8> = m.iter().flat_map(|x| x.to_le_bytes()).collect();
    let mut v = b"RIFF".to_vec();
    v.extend_from_slice(&(36 + datos.len() as u32).to_le_bytes());
    v.extend_from_slice(b"WAVEfmt ");
    v.extend_from_slice(&16u32.to_le_bytes());
    v.extend_from_slice(&3u16.to_le_bytes()); // IEEE float
    v.extend_from_slice(&2u16.to_le_bytes());
    v.extend_from_slice(&48_000u32.to_le_bytes());
    v.extend_from_slice(&(48_000u32 * 8).to_le_bytes());
    v.extend_from_slice(&8u16.to_le_bytes());
    v.extend_from_slice(&32u16.to_le_bytes());
    v.extend_from_slice(b"data");
    v.extend_from_slice(&(datos.len() as u32).to_le_bytes());
    v.extend_from_slice(&datos);
    (v, 20)
}

/// Al pasar a f64: NaN → 0, ±∞ → ±1; se cuentan y hay un solo MUESTRAS_NO_FINITAS por pista
#[test]
fn no_finitas_se_limpian_y_se_cuentan_al_decodificar() {
    let (bytes, esperadas) = wav_float_no_finito();
    let mut a = decodificador::abrir(fuente(0, bytes, "wav").lector, "wav").unwrap();
    let (m, parar, buscar) = (Metricas::nuevas(), AtomicBool::new(false), std::sync::atomic::AtomicU64::new(decodificador::SIN_BUSQUEDA));
    let mut todas = Vec::new();
    let mut avisos = Vec::new();
    decodificador::decodificar(&mut a, &m, &parar, &buscar, |e| {
        if let Entrega::Audio(x, _) = e { todas.extend_from_slice(x); }
        true
    }, |c, _, t| avisos.push((c, t)));
    assert!(todas.iter().all(|x| x.is_finite()));
    assert_eq!(todas.iter().filter(|x| **x == 1.0).count(), 5, "+∞ → 1");
    assert_eq!(todas.iter().filter(|x| **x == -1.0).count(), 5, "−∞ → −1");
    assert_eq!(m.muestras_no_finitas.load(Relaxed), esperadas);
    assert_eq!(a.no_finitas, esperadas);
    assert_eq!(avisos.iter().filter(|(c, _)| *c == "MUESTRAS_NO_FINITAS").count(), 1, "una vez por pista");
}

/// Por la cadena completa con salida float: ninguna muestra NaN y el RMS de la pista finito
#[test]
fn no_finitas_no_llegan_a_la_salida_float_y_el_rms_es_finito() {
    let (bytes, esperadas) = wav_float_no_finito();
    let s = con_plan(plan_flotante());
    let (reg, h) = arrancar(&s, fuente(1, bytes, "wav"), Some(48_000));
    esperar_fin(&s, h);
    let consumido = reg.lock().unwrap()[0].consumido.clone();
    assert!(!consumido.is_empty());
    assert!(flotantes(&consumido).iter().all(|x| x.is_finite()), "la salida float no lleva NaN ni infinito");
    let foto = s.foto();
    let rms = foto["remuestreo"]["rms_dbfs"].as_f64().expect("RMS");
    assert!(rms.is_finite(), "RMS {rms}");
    assert_eq!(foto["metricas"]["decodificacion"]["muestras_no_finitas"], esperadas);
    assert_eq!(codigos(&s).iter().filter(|c| **c == "MUESTRAS_NO_FINITAS").count(), 1);
}

/// 0.22.0: si una búsqueda falla (más allá de donde se corta el archivo), la pista sigue en lo que se
/// oía. Antes se adelantaba hasta donde iba el decodificador, 2 o 3 s
#[test]
fn una_busqueda_que_falla_sigue_en_lo_que_se_oia() {
    let flac = std::fs::read(crate::pruebas_formatos::ruta("flac10s.flac")).unwrap();
    let cortado = flac[..flac.len() * 6 / 10].to_vec();
    let s = sin_remuestreo();
    let (_reg, h) = arrancar(&s, fuente(1, cortado, "flac"), Some(44_100));
    esperar(|| s.posicion_ms() > 300, "suena");
    s.compartido.pausa.store(true, Relaxed);
    std::thread::sleep(std::time::Duration::from_millis(50));
    let oida = s.posicion_ms();
    assert!(s.buscar(9_000));
    esperar(|| codigos(&s).contains(&"BUSQUEDA_FALLIDA") && s.buscar_ms.load(Relaxed) == crate::decodificador::SIN_BUSQUEDA, "falla");
    esperar(|| codigos(&s).contains(&"BUSQUEDA"), "vuelve a sonar");
    std::thread::sleep(std::time::Duration::from_millis(50));
    assert!(s.posicion_ms().abs_diff(oida) <= 1, "se oía {oida} ms y sigue en {} ms", s.posicion_ms());
    detener(&s, h);
}

/// 0.21.0: la pestaña Audio dice «códec con pérdida» por el códec, no porque falte el formato: un
/// FLAC y un ALAC son enteros. fuentes.json también lo usa la prueba de la app
#[test]
fn la_cadena_dice_que_fuentes_tienen_perdida() {
    let contrato: serde_json::Value = serde_json::from_str(include_str!("../pruebas/diagnostico/fuentes.json")).unwrap();
    for (nombre, esperada) in contrato.as_object().unwrap() {
        let bytes = std::fs::read(crate::pruebas_formatos::ruta(nombre)).unwrap();
        let s = sin_remuestreo();
        let (_reg, h) = arrancar(&s, fuente(1, bytes, nombre.rsplit('.').next().unwrap()), None);
        esperar(|| codigos(&s).contains(&"FORMATO_DECODIFICADO"), "decodifica");
        assert_eq!(&s.cadena()["fuente"], esperada, "{nombre}");
        detener(&s, h);
    }
}

/// Radio: la app escribe en un tubo lo que manda la estación. Suena entero, a velocidad normal aunque la música vaya más
/// rápido, y al cerrarlo la sesión termina
#[cfg(unix)]
#[test]
fn una_emision_en_vivo_llega_por_un_tubo() {
    use std::io::Write;
    let bytes = std::fs::read(crate::pruebas_formatos::ruta("flac10s.flac")).unwrap();
    let esperado = decodificado(&bytes, "flac");
    let (lee, mut escribe) = std::io::pipe().unwrap();
    let lee = std::fs::File::from(std::os::fd::OwnedFd::from(lee));
    let emisora = std::thread::spawn(move || {
        for trozo in bytes.chunks(3_000) {
            if escribe.write_all(trozo).is_err() {
                return;
            }
        }
    });
    let s = sin_remuestreo();
    s.fijar_tempo(crate::tempo::Ajuste { velocidad: 1.5, ..Default::default() });
    let (reg, h) = arrancar(&s, crate::sesion::fuente_de_archivo(&s, lee, "flac".into(), 5), Some(44_100));
    esperar_fin(&s, h);
    emisora.join().unwrap();
    comparar(&reg.lock().unwrap()[0].consumido, &esperado, "la emisión");
    assert_eq!(s.estado(), EstadoPipeline::Completado);
}

/// Radio: lo que llega por el tubo pasa por el remuestreador y el ecualizador elegidos, igual que una canción
#[cfg(unix)]
#[test]
fn una_emision_en_vivo_pasa_por_el_remuestreador_y_el_ecualizador() {
    use std::io::Write;
    let bytes = std::fs::read(crate::pruebas_formatos::ruta("flac10s.flac")).unwrap();
    let sonar = |remuestreador: Remuestreador, perfil: Option<&str>, tubo: bool| {
        let s = match perfil {
            Some(p) => {
                let f = crate::ecualizador::FuentePerfil::nueva();
                f.fijar(crate::ecualizador::leer_perfil(p).unwrap());
                Sesion::nueva_con_ecualizador(Backend::AAudio, remuestreador, f)
            }
            None => Sesion::nueva(Backend::AAudio, remuestreador),
        };
        let (primera, emisora) = if tubo {
            let (lee, mut escribe) = std::io::pipe().unwrap();
            let lee = std::fs::File::from(std::os::fd::OwnedFd::from(lee));
            let b = bytes.clone();
            (crate::sesion::fuente_de_archivo(&s, lee, "flac".into(), 1), Some(std::thread::spawn(move || drop(escribe.write_all(&b)))))
        } else {
            (fuente(1, bytes.clone(), "flac"), None)
        };
        let (reg, h) = arrancar(&s, primera, Some(48_000));
        esperar_fin(&s, h);
        if let Some(e) = emisora {
            e.join().unwrap();
        }
        assert_eq!(s.estado(), EstadoPipeline::Completado);
        let r = reg.lock().unwrap();
        r[0].consumido.clone()
    };
    let soxr = sonar(SOXR, None, true);
    comparar(&soxr, &sonar(SOXR, None, false), "la emisión con SoXR");
    let rubato = sonar(RUBATO_SINC, None, true);
    comparar(&rubato, &sonar(RUBATO_SINC, None, false), "la emisión con Rubato");
    assert_ne!(soxr, rubato, "el remuestreador elegido no cambia nada");
    let con_eq = sonar(SOXR, Some(EQ_CORTE), true);
    comparar(&con_eq, &sonar(SOXR, Some(EQ_CORTE), false), "la emisión con ecualizador");
    assert_ne!(soxr, con_eq, "el ecualizador no cambia nada");
}
