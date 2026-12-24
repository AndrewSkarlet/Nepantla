//! Crossfeed para audífonos en la cadena completa (0.32.0)

use super::*;
use crate::crossfeed::{Crossfeed, Nivel};

/// Estéreo de 16 bits con un tono solo en el izquierdo: lo que más cambia el crossfeed
fn a_la_izquierda(frames: u32, hz: f64, desde: u32) -> Vec<u8> {
    let mut v = wav(48_000, frames, 0, None);
    for (i, f) in v[44..].chunks_exact_mut(4).enumerate() {
        let x = 0.3 * (std::f64::consts::TAU * hz * (i as f64 + desde as f64) / 48_000.0).sin();
        f[..2].copy_from_slice(&((x * 32_767.0).round() as i16).to_le_bytes());
        f[2..].copy_from_slice(&[0, 0]);
    }
    v
}

fn con_nivel(s: Arc<Sesion>, nivel: Nivel) -> Arc<Sesion> {
    s.crossfeed.store(nivel as u32, Relaxed);
    s
}

/// Dos pistas seguidas salen como si fueran una sola: su estado cruza la frontera, y no es bit-perfect
#[test]
fn sigue_sin_cortes_entre_pistas() {
    let (a, b) = (wav(44_100, 30_000, 1, None), wav(44_100, 25_000, 777, None));
    let mut junto = [decodificado_f64(&a, "wav"), decodificado_f64(&b, "wav")].concat();
    Crossfeed::nuevo(44_100).procesar(Nivel::Medio, &mut junto);

    let s = con_nivel(sin_remuestreo(), Nivel::Medio);
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "no reabre la salida");
    comparar(&r[0].consumido, &a_enteros(&junto), "A+B con crossfeed");
    assert_eq!(s.transiciones.lock().unwrap()[0]["bit_perfecta"], false);
    let f = s.foto();
    assert!(f["dsp"]["modulos"].to_string().contains("Crossfeed medio"), "{}", f["dsp"]);
    assert_eq!(f["conversiones"].to_string().matches("Crossfeed medio").count(), 1, "{}", f["conversiones"]);
    assert_eq!(serde_json::to_value(s.informe()).unwrap()["bit_perfecta"], false);
}

/// A 16 bits, un archivo de 16 deja de ser exacto: lleva dither, una vez
#[test]
fn a_16_bits_lleva_dither() {
    let a = a_la_izquierda(48_000, 100.0, 0);
    let s = con_nivel(con_plan(plan_16()), Nivel::Fuerte);
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    let mut esperado = decodificado_f64(&a, "wav");
    Crossfeed::nuevo(48_000).procesar(Nivel::Fuerte, &mut esperado);
    let sono = reg.lock().unwrap()[0].consumido.clone();
    let e: Vec<f64> = sono.iter().zip(&esperado).map(|(x, y)| *x as f64 / 65_536.0 - y * 32_768.0).collect();
    assert!(e.iter().all(|x| x.abs() <= 1.5 + 1e-6));
    let varianza = e.iter().map(|x| x * x).sum::<f64>() / e.len() as f64;
    assert!((0.24..0.26).contains(&varianza), "un solo TPDF: {varianza}");
    assert!(s.foto()["conversiones"].to_string().contains("dither TPDF"));
}

/// «Siguiente» con crossfade vuelve a mezclar lo que ya estaba escrito: el filtro tiene que volver también, o hay un escalón
#[test]
fn saltar_con_crossfade_no_deja_costura() {
    let (a, b) = (a_la_izquierda(480_000, 200.0, 0), a_la_izquierda(240_000, 200.0, 100));
    let s = con_nivel(sin_remuestreo(), Nivel::Fuerte);
    s.crossfade_ms.store(1000, Relaxed);
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 120_000, "A con el búfer lleno");
    s.preparar_siguiente(cruce::entra(2, b, "wav", 0));
    esperar(|| s.foto()["siguiente"]["estado"] == "LISTA", "B preparada");
    assert!(s.saltar(2, 1000));
    esperar_fin(&s, h);
    assert!(s.metricas.frames_rehechos.load(Relaxed) > 0, "se volvió a mezclar");
    let sono = cruce::sonado(&reg);
    // El tono se mueve 0.0079 por muestra; dos sumados con potencia constante, 0.0111
    let salto = mayor_salto(&sono[4_800..]);
    assert!(salto < 0.012, "escalón de {salto}");
    let der = sono.iter().skip(1).step_by(2).map(|x| (*x as f64 / 2f64.powi(31)).abs()).fold(0.0, f64::max);
    assert!(der > 0.08, "el derecho suena: {der}");
}

/// Encenderlo y apagarlo mientras suena: entra y sale sin escalón, y después vuelve a ser exacto
#[test]
fn se_cambia_mientras_suena() {
    let a = a_la_izquierda(480_000, 100.0, 0);
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar(|| s.compartido.posicion_frames.load(Relaxed) > 40_000, "que empiece");
    s.crossfeed.store(Nivel::Medio as u32, Relaxed);
    esperar(|| s.compartido.posicion_frames.load(Relaxed) > 200_000, "con crossfeed");
    s.crossfeed.store(0, Relaxed);
    esperar_fin(&s, h);
    let (sono, original) = (reg.lock().unwrap()[0].consumido.clone(), decodificado(&a, "wav"));
    assert_eq!(sono.len(), original.len(), "ni se pierde ni se repite nada");
    comparar(&sono[..40_000 * 2], &original[..40_000 * 2], "antes de encenderlo");
    assert!(sono[150_000 * 2..150_100 * 2] != original[150_000 * 2..150_100 * 2]);
    comparar(&sono[400_000 * 2..], &original[400_000 * 2..], "después de apagarlo");
    assert!(mayor_salto(&sono) < 0.0045);
    assert!(!s.foto()["dsp"]["modulos"].to_string().contains("Crossfeed"));
}
