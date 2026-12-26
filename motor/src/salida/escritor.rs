//! 0.34.6: el hilo que alimenta una pista a la que hay que escribirle (AudioTrack). AAudio pide el audio con un
//! callback; aquí es al revés: se prepara un trozo, se escribe y Android hace esperar hasta que haya sitio.
//!
//! El trozo lo llena la misma función que el callback de AAudio (`llenar_crudo`): pausa, búsquedas, fundidos y cuentas son
//! los mismos con las dos salidas. No sabe nada de JNI, así que se prueba en la PC con una pista simulada.

use std::sync::atomic::{AtomicI32, Ordering::Relaxed};
use std::sync::{Arc, Condvar, Mutex, MutexGuard};
use std::time::{Duration, Instant};

use super::bufer::Lector;
use super::codigos::bytes_por_muestra;
use super::{callback_protegido, llenar_crudo, Compartido, ERROR_BACKEND_PANICO};

/// Lo que se le pide a la pista de Android
pub trait Pista {
    /// Memoria del trozo, con sitio para los bytes que dice `correr`
    fn trozo(&self) -> *mut u8;
    /// Escribe `bytes` del trozo a partir de `desde`, y espera a que quepan. Devuelve cuántos aceptó, o un error negativo
    fn escribir(&mut self, desde: usize, bytes: usize) -> i32;
    /// Cortes que cuenta Android. None = no se sabe
    fn cortes(&mut self) -> Option<i32>;
    /// `hasta_el_final`: se deja sonar lo que ya tiene Android; si no, se calla ya
    fn cerrar(&mut self, hasta_el_final: bool);
}

/// El dispositivo o el servicio de audio ya no está (AudioTrack.ERROR_DEAD_OBJECT)
pub const ERROR_OBJETO_MUERTO: i32 = -6;

/// Espera cuando Android no acepta nada sin estar en pausa, y cuántas seguidas se aguantan (~1 s)
const ESPERA_VACIA: Duration = Duration::from_millis(5);
const VACIAS_MAX: u32 = 200;

struct Fuente {
    lector: Lector,
    compartido: Arc<Compartido>,
}

#[derive(Clone, Copy, Default)]
struct Orden {
    pausa: bool,
    /// Some = hay que cerrar; true = dejando sonar lo que falta
    cerrar: Option<bool>,
}

/// Lo que comparten la sesión y el hilo que escribe
pub struct Control {
    fuente: Mutex<Option<Fuente>>,
    orden: Mutex<Orden>,
    aviso: Condvar,
    /// −1 = no se sabe
    cortes: AtomicI32,
}

fn abierto<T>(m: &Mutex<T>) -> MutexGuard<'_, T> { m.lock().unwrap_or_else(|p| p.into_inner()) }

impl Control {
    pub fn nuevo(lector: Lector, compartido: Arc<Compartido>) -> Self {
        Self {
            fuente: Mutex::new(Some(Fuente { lector, compartido })),
            orden: Mutex::new(Orden::default()),
            aviso: Condvar::new(),
            cortes: AtomicI32::new(-1),
        }
    }

    pub fn cortes(&self) -> Option<i32> { Some(self.cortes.load(Relaxed)).filter(|c| *c >= 0) }

    pub fn pausar(&self, pausa: bool) {
        abierto(&self.orden).pausa = pausa;
        self.aviso.notify_all();
    }

    /// La sesión terminó. No espera al hilo: puede estar dentro de Android. Desde aquí ya no toca lo de la sesión. Lo que
    /// aún tiene Android se deja sonar solo si la música llegó a su final
    pub fn cerrar(&self) {
        let final_natural = abierto(&self.fuente).take()
            .is_some_and(|f| f.compartido.sin_mas_audio.load(Relaxed) && f.lector.occupied_len() == 0);
        abierto(&self.orden).cerrar = Some(final_natural);
        self.aviso.notify_all();
    }

    /// Espera mientras haya pausa. Some = toca cerrar
    fn atender(&self) -> Option<bool> {
        let mut o = abierto(&self.orden);
        while o.pausa && o.cerrar.is_none() {
            o = self.aviso.wait(o).unwrap_or_else(|p| p.into_inner());
        }
        o.cerrar
    }

    fn en_pausa(&self) -> bool { abierto(&self.orden).pausa }

    fn fallar(&self, tipo: u64) {
        if let Some(f) = abierto(&self.fuente).as_ref() {
            f.compartido.metricas.errores_salida.fetch_add(1, Relaxed);
            f.compartido.error_backend.store(tipo, Relaxed);
        }
    }
}

/// Alimenta la pista con trozos de `frames` en estéreo hasta que la sesión la cierre o Android falle, y entonces la
/// cierra. Devuelve el error de Android, si fue por eso.
///
/// # Safety
/// `pista.trozo()` debe apuntar a `frames` × 2 muestras escribibles de `formato`, alineadas para su tipo, mientras viva.
pub unsafe fn correr(control: &Control, pista: &mut impl Pista, formato: i32, frames: usize) -> Option<i32> {
    let muestras = frames * 2;
    let bytes = muestras * bytes_por_muestra(formato);
    loop {
        if let Some(hasta_el_final) = control.atender() {
            pista.cerrar(hasta_el_final);
            return None;
        }
        let trozo = pista.trozo();
        let panico = {
            let mut fuente = abierto(&control.fuente);
            let fuente = fuente.as_mut().map(|f| (&mut f.lector, &*f.compartido));
            callback_protegido(trozo, bytes, || llenar_crudo(trozo, muestras, formato, fuente))
        };
        if panico {
            control.fallar(ERROR_BACKEND_PANICO);
            pista.cerrar(false);
            return None;
        }
        // Android puede aceptar solo una parte (al pausar, por ejemplo): lo que falta se escribe después, sin perder nada
        let (mut hecho, mut vacias) = (0, 0);
        while hecho < bytes {
            if let Some(hasta_el_final) = control.atender() {
                pista.cerrar(hasta_el_final);
                return None;
            }
            let r = pista.escribir(hecho, bytes - hecho);
            if r > 0 {
                hecho += (r as usize).min(bytes - hecho);
                vacias = 0;
                continue;
            }
            if r == 0 && vacias < VACIAS_MAX {
                if !control.en_pausa() {
                    vacias += 1;
                    std::thread::sleep(ESPERA_VACIA);
                }
                continue;
            }
            control.fallar(if r == ERROR_OBJETO_MUERTO { 1 } else { 2 });
            pista.cerrar(false);
            return Some(r);
        }
        control.cortes.store(pista.cortes().unwrap_or(-1), Relaxed);
    }
}

/// Tras un fallo sonando, cuánto se sale por AAudio antes de volver a probar AudioTrack
pub const DESCANSO_TRAS_FALLO: Duration = Duration::from_secs(30);

/// Si AudioTrack abre pero falla al sonar, la app vuelve a abrir la salida. Con esto la segunda ya va por AAudio, y la
/// música no se queda dando vueltas
pub fn conviene_descansar(ultimo_fallo: Option<Instant>, ahora: Instant) -> bool {
    ultimo_fallo.is_some_and(|t| ahora.saturating_duration_since(t) < DESCANSO_TRAS_FALLO)
}

#[cfg(test)]
mod pruebas {
    use super::*;
    use crate::diagnostico::metricas::Metricas;
    use crate::salida::{bufer, codigos::FORMATO_I16};

    /// Pista simulada: `respuestas` dice qué contesta cada escritura (None = lo acepta todo)
    struct Simulada<'a> {
        trozo: Vec<i16>,
        oido: Vec<i16>,
        respuestas: std::collections::VecDeque<i32>,
        escrituras: usize,
        cerrada: Option<bool>,
        al_escribir: Box<dyn FnMut(usize) + 'a>,
    }

    impl<'a> Simulada<'a> {
        fn nueva(frames: usize, respuestas: &[i32], al_escribir: impl FnMut(usize) + 'a) -> Self {
            Self { trozo: vec![7; frames * 2], oido: vec![], respuestas: respuestas.iter().copied().collect(), escrituras: 0, cerrada: None, al_escribir: Box::new(al_escribir) }
        }
    }

    impl Pista for Simulada<'_> {
        fn trozo(&self) -> *mut u8 { self.trozo.as_ptr() as *mut u8 }
        fn escribir(&mut self, desde: usize, bytes: usize) -> i32 {
            self.escrituras += 1;
            let r = self.respuestas.pop_front().unwrap_or(bytes as i32).min(bytes as i32);
            if r > 0 { self.oido.extend_from_slice(&self.trozo[desde / 2..(desde + r as usize) / 2]); }
            (self.al_escribir)(self.escrituras);
            r
        }
        fn cortes(&mut self) -> Option<i32> { Some(3) }
        fn cerrar(&mut self, hasta_el_final: bool) { self.cerrada = Some(hasta_el_final); }
    }

    fn control(muestras: usize) -> (Control, Arc<Compartido>, Vec<i16>) {
        let (mut productor, lector) = bufer::crear(muestras.max(2) * 2, 48_000);
        let audio: Vec<i16> = (0..muestras).map(|i| (i as i16 * 37) % 9_000).collect();
        let en_f64: Vec<f64> = audio.iter().map(|v| *v as f64 / 32_768.0).collect();
        assert_eq!(productor.escribir(&en_f64, false), muestras);
        let c = Arc::new(Compartido::nuevo(Arc::new(Metricas::nuevas())));
        c.listo.store(true, Relaxed);
        c.sin_mas_audio.store(true, Relaxed);
        (Control::nuevo(lector, c.clone()), c, audio)
    }

    /// Lo que Android acepta a medias se termina de escribir: ni se pierde ni se repite nada
    #[test]
    fn lo_que_no_cupo_se_escribe_despues() {
        let (control, c, audio) = control(400);
        let mut p = Simulada::nueva(50, &[60, 0, 100, 40, 200, 2], |n| if n == 11 { control.cerrar() });
        // SAFETY: el trozo tiene 50 frames de i16 en estéreo
        assert_eq!(unsafe { correr(&control, &mut p, FORMATO_I16, 50) }, None);
        assert_eq!(p.oido[..400], audio[..]);
        assert!(p.oido[400..].iter().all(|v| *v == 0));
        assert_eq!((c.posicion_frames.load(Relaxed), c.error_backend.load(Relaxed), control.cortes()), (200, 0, Some(3)));
        assert_eq!(p.cerrada, Some(true), "la música acabó: se deja sonar lo que tiene Android");
    }

    /// Detener a media canción calla ya
    #[test]
    fn detener_antes_del_final_no_deja_sonar_lo_que_queda() {
        let (control, _, _) = control(400);
        let mut p = Simulada::nueva(50, &[], |n| if n == 2 { control.cerrar() });
        assert_eq!(unsafe { correr(&control, &mut p, FORMATO_I16, 50) }, None);
        assert_eq!((p.cerrada, p.oido.len()), (Some(false), 200));
    }

    /// Un error de Android se marca para que la app abra otra salida, y el hilo termina
    #[test]
    fn un_error_de_android_se_marca_y_termina() {
        for (error, tipo) in [(ERROR_OBJETO_MUERTO, 1), (-3, 2)] {
            let (control, c, _) = control(400);
            let mut p = Simulada::nueva(50, &[200, error], |_| {});
            assert_eq!(unsafe { correr(&control, &mut p, FORMATO_I16, 50) }, Some(error));
            assert_eq!((c.error_backend.load(Relaxed), c.metricas.errores_salida.load(Relaxed), p.cerrada), (tipo, 1, Some(false)));
            assert!(c.salida_perdida());
        }
    }

    /// Si Android deja de aceptar audio, no se queda dando vueltas para siempre
    #[test]
    fn si_android_no_acepta_nada_se_rinde() {
        let (control, c, _) = control(400);
        let mut p = Simulada::nueva(50, &vec![0; 1_000], |_| {});
        assert_eq!(unsafe { correr(&control, &mut p, FORMATO_I16, 50) }, Some(0));
        assert_eq!((p.escrituras as u32, c.salida_perdida()), (VACIAS_MAX + 1, true));
    }

    /// En pausa larga no se escribe, y al reanudar sigue justo donde iba; cerrar también la despierta
    #[test]
    fn la_pausa_larga_conserva_lo_que_faltaba() {
        let (control, _, audio) = control(400);
        let control = &control;
        std::thread::scope(|alcance| {
            // Android corta la escritura a la mitad al pausar
            let mut p = Simulada::nueva(50, &[100], move |n| match n {
                1 => {
                    control.pausar(true);
                    alcance.spawn(move || { std::thread::sleep(Duration::from_millis(60)); control.pausar(false); });
                }
                5 => {
                    control.pausar(true);
                    alcance.spawn(move || { std::thread::sleep(Duration::from_millis(20)); control.cerrar(); });
                }
                _ => {}
            });
            let t = Instant::now();
            unsafe { correr(control, &mut p, FORMATO_I16, 50) };
            assert!(t.elapsed() >= Duration::from_millis(75), "no esperó: {:?}", t.elapsed());
            assert_eq!(p.oido, audio);
            assert_eq!(p.escrituras, 5);
        });
    }

    #[test]
    fn tras_un_fallo_se_descansa_de_audiotrack() {
        let t = Instant::now();
        assert!(!conviene_descansar(None, t));
        assert!(conviene_descansar(Some(t), t + Duration::from_secs(5)));
        assert!(!conviene_descansar(Some(t), t + DESCANSO_TRAS_FALLO));
    }
}
