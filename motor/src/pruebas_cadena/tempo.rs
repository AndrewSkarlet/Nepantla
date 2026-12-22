//! Velocidad y tono (0.23.0) en la cadena completa: duración, posición, gapless, crossfade, búsquedas
//! y cambios en vivo.

use super::*;
use super::cruce::{arrancar_con_lista, entra, evento_de, sonado};
use crate::tempo::Ajuste;

const FS: usize = 48_000;

fn con_tempo(velocidad: f64, tono: f64) -> Arc<Sesion> {
    let s = sin_remuestreo();
    s.fijar_tempo(Ajuste::valido(velocidad, tono, true));
    s
}

fn tono(hz: f64, frames: usize) -> Vec<u8> { wav_24(48_000, &seno(48_000, hz, 0, frames)) }

/// Frecuencia por cruces por cero en unos frames
fn hz(v: &[i32]) -> f64 {
    let l: Vec<i32> = v.chunks_exact(2).map(|f| f[0]).collect();
    l.windows(2).filter(|w| w[0] < 0 && w[1] >= 0).count() as f64 * FS as f64 / l.len() as f64
}

fn cerca(a: usize, b: usize, margen: usize, que: &str) { assert!(a.abs_diff(b) <= margen, "{que}: {a}, no {b}") }

#[test]
fn a_velocidad_normal_no_se_toca_ni_un_bit() {
    let a = wav(48_000, 96_000, 1, None);
    let s = con_tempo(1.0, 0.0);
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar_fin(&s, h);
    comparar(&sonado(&reg), &decodificado(&a, "wav"), "1×");
    assert_eq!(s.informe().bit_perfecta, Some(true));
    assert_eq!(s.foto()["tempo"]["activo"], false);
}

#[test]
fn mas_rapido_dura_menos_y_la_posicion_es_la_de_la_pista() {
    for (v, semis) in [(1.5, 0.0), (0.75, 0.0), (1.25, -3.0)] {
        let s = con_tempo(v, semis);
        let (reg, h) = arrancar(&s, fuente(1, tono(440.0, 288_000), "wav"), Some(48_000));
        esperar(|| s.compartido.posicion_frames.load(Relaxed) > 96_000, "sonando");
        let (antes, ms, despues) = (s.compartido.posicion_frames.load(Relaxed), s.posicion_ms(), s.compartido.posicion_frames.load(Relaxed));
        let de = |f: u64| (f as f64 * v / 48.0) as u64;
        assert!(ms + 1 >= de(antes) && ms <= de(despues) + 1, "a {v}×: {ms} ms, entre {} y {}", de(antes), de(despues));
        esperar_fin(&s, h);
        let sono = sonado(&reg);
        cerca(sono.len() / 2, (288_000.0 / v) as usize, 2, "duración");
        assert!((hz(&sono[48_000 * 2..144_000 * 2]) / (440.0 * 2f64.powf(semis / 12.0)) - 1.0).abs() < 0.01);
        cerca(s.posicion_ms() as usize, 6_000, 2, "al final, la duración del archivo");
        assert_eq!(s.informe().bit_perfecta, Some(false));
        let c = s.foto();
        assert!(c["conversiones"].to_string().contains("Signalsmith Stretch"), "{}", c["conversiones"]);
        assert!(c["tempo"]["veces_tiempo_real"].as_f64().unwrap() > 1.0, "{}", c["tempo"]);
        assert_eq!((&c["metricas"]["cierre"]["cuadra_bufer"], &c["metricas"]["cierre"]["cuadra_decodificacion"]), (&true.into(), &true.into()));
        assert_eq!(subdesbordamientos(&s), 0);
    }
}

/// Encender, cambiar y apagar mientras suena: sin chasquidos, y de vuelta a 1× otra vez bit a bit
#[test]
fn cambiar_en_vivo() {
    let s = sin_remuestreo();
    let a = tono(300.0, 960_000);
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    let en = |f: u64| { let s = s.clone(); esperar(move || s.metricas.frames_escritos_bufer.load(Relaxed) >= f, "avance") };
    en(96_000);
    s.fijar_tempo(Ajuste::valido(1.5, 0.0, true));
    en(200_000);
    s.fijar_tempo(Ajuste::valido(0.8, 2.0, true));
    en(320_000);
    s.fijar_tempo(Ajuste::default());
    esperar_fin(&s, h);
    let (sono, d) = (sonado(&reg), decodificado(&a, "wav"));
    let salto = salto_maximo(&sono);
    // Un seno de 300 Hz a 0.5 salta 0.0196; con dos semitonos más y los cruces, menos del doble
    assert!(salto < 0.04, "{salto}");
    comparar(&sono[sono.len() - 200_000..], &d[d.len() - 200_000..], "de vuelta a 1×");
    comparar(&sono[..90_000 * 2], &d[..90_000 * 2], "antes de encenderla");
    assert_eq!(s.posicion_ms(), 20_000, "la posición no se corrió");
    assert_eq!(subdesbordamientos(&s), 0);
}

/// Gapless a otra velocidad: dos pistas que son un solo sonido partido en dos, sin corte entre ellas
#[test]
fn gapless_con_velocidad() {
    let entero = seno(48_000, 300.0, 0, 288_000);
    for fs in [48_000, 44_100] {
        let (a, b) = (wav_24(fs, &entero[..150_000]), wav_24(fs, &entero[150_000..]));
        let s = Sesion::nueva(Backend::AAudio, SOXR);
        s.fijar_tempo(Ajuste::valido(1.25, 0.0, true));
        let (reg, h) = arrancar_con_lista(&s, fuente(1, a, "wav"), entra(2, b, "wav", 0));
        esperar(|| s.token_actual.load(Relaxed) == 2, "que se oiga la segunda");
        let en = evento_de(&s, "TRANSICION_INICIADA", 2)["frontera_frames"].as_u64().unwrap() as usize;
        let (antes, ms, despues) = (s.compartido.posicion_frames.load(Relaxed) as usize, s.posicion_ms() as usize, s.compartido.posicion_frames.load(Relaxed) as usize);
        let de = |f: usize| (f - en) * 5 / 4 / 48;
        assert!(ms + 3 >= de(antes) && ms <= de(despues) + 3, "la segunda cuenta desde su principio: {ms}, no {}", de(antes));
        esperar_fin(&s, h);
        let sono = sonado(&reg);
        let r = 48_000.0 / fs as f64 / 1.25;
        cerca(sono.len() / 2, (288_000.0 * r) as usize, 3, "duración de las dos");
        cerca(en, (150_000.0 * r) as usize, 100, "la frontera");
        let salto = salto_maximo(&sono);
        assert!(salto < 0.5 * std::f64::consts::TAU * 300.0 / 44_100.0 * 1.3, "{fs}: {salto}");
        cerca(s.posicion_ms() as usize, 138_000 * 1000 / fs as usize, 3, "al final");
    }
}

/// Crossfade a otra velocidad: dura los segundos pedidos (los que se oyen) y las dos van estiradas
#[test]
fn crossfade_con_velocidad() {
    for v in [1.5, 0.75] {
        let s = con_tempo(v, 0.0);
        s.crossfade_ms.store(1000, Relaxed);
        let (reg, h) = arrancar_con_lista(&s, fuente(1, tono(300.0, 288_000), "wav"), entra(2, tono(300.0, 288_000), "wav", 1000));
        esperar_fin(&s, h);
        let t = evento_de(&s, "TRANSICION_INICIADA", 2);
        assert_eq!((t["tipo"].as_str(), t["ms"].as_u64()), (Some("CROSSFADE"), Some(1000)));
        let sono = sonado(&reg);
        cerca(sono.len() / 2, (2.0 * 288_000.0 / v) as usize - FS, 600, "duración");
        assert!(salto_maximo(&sono) < 0.06, "{}", salto_maximo(&sono));
        cerca(s.posicion_ms() as usize, 6_000, 3, "al final");
        assert_eq!(subdesbordamientos(&s), 0);
    }
}

#[test]
fn buscar_con_velocidad() {
    let s = con_tempo(1.5, 0.0);
    let (reg, h) = arrancar(&s, fuente(1, tono(300.0, 960_000), "wav"), Some(48_000));
    esperar(|| s.compartido.posicion_frames.load(Relaxed) > 48_000, "sonando");
    assert!(s.buscar(15_000));
    esperar(|| s.metricas.busquedas.load(Relaxed) == 1, "atendida");
    let ms = s.posicion_ms();
    assert!((14_900..15_600).contains(&ms), "{ms}");
    let antes = s.compartido.posicion_frames.load(Relaxed) as usize;
    esperar_fin(&s, h);
    let quedaban = sonado(&reg).len() / 2 - antes;
    assert!(quedaban <= 5 * FS * 2 / 3 + 10 && quedaban > 5 * FS * 2 / 3 - 24_000, "{quedaban}");
    cerca(s.posicion_ms() as usize, 20_000, 2, "al final");
}

/// Buscar y saltar durante un crossfade estirado: ni chasquidos ni cuelgues, y la posición cuadra
#[test]
fn buscar_y_saltar_en_un_crossfade_estirado() {
    let s = con_tempo(1.25, 0.0);
    s.crossfade_ms.store(2000, Relaxed);
    let suave = |hz: f64, frames: usize| wav_24(48_000, &seno(48_000, hz, 0, frames).iter().map(|x| x * 0.3).collect::<Vec<_>>());
    let (reg, h) = arrancar(&s, fuente(1, suave(200.0, 960_000), "wav"), Some(48_000));
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 96_000, "A sonando");
    s.preparar_siguiente(entra(2, suave(250.0, 960_000), "wav", 0));
    assert!(s.saltar(2, 2000));
    esperar(|| s.token_actual.load(Relaxed) == 2, "que se oiga B");
    assert!(s.buscar(12_000));
    esperar(|| s.metricas.busquedas.load(Relaxed) == 1, "atendida en el fundido");
    let ms = s.posicion_ms();
    assert!((11_900..12_800).contains(&ms), "{ms}");
    s.preparar_siguiente(entra(3, suave(300.0, 240_000), "wav", 0));
    assert!(s.saltar(3, 2000));
    esperar_fin(&s, h);
    let sono = sonado(&reg);
    assert!(salto_maximo(&sono) < 4.0 * 0.15 * std::f64::consts::TAU * 300.0 / 48_000.0, "{}", salto_maximo(&sono));
    cerca(s.posicion_ms() as usize, 5_000, 3, "al final de la tercera");
    assert_eq!((s.token_actual.load(Relaxed), s.estado(), subdesbordamientos(&s)), (3, EstadoPipeline::Completado, 0));
}

/// A 16 bits hace falta dither mientras se estira, y el EQ va después: actúa en lo que se oye
#[test]
fn con_16_bits_ecualizador_y_dsd() {
    let s = con_plan(plan_16());
    s.fijar_tempo(Ajuste::valido(1.25, 0.0, true));
    let (reg, h) = arrancar(&s, fuente(1, wav(48_000, 96_000, 1, None), "wav"), Some(48_000));
    esperar_fin(&s, h);
    assert!(s.foto()["conversiones"].to_string().contains("dither TPDF"));
    cerca(sonado(&reg).len() / 2, 76_800, 2, "16 bits");
    // Un tono de 750 Hz subido una octava cae en el corte de 1500 Hz del EQ
    let nivel = |semis: f64| {
        let s = con_tempo(1.0, semis);
        let mut f = fuente(1, tono(750.0, 144_000), "wav");
        f.ganancia = Some(peticion_eq(Some(EQ_CORTE_MEDIOS)));
        let (reg, h) = arrancar(&s, f, Some(48_000));
        esperar_fin(&s, h);
        let v: Vec<f64> = sonado(&reg)[48_000 * 2..96_000 * 2].iter().map(|&x| x as f64 / 2f64.powi(31)).collect();
        10.0 * (v.iter().map(|x| x * x).sum::<f64>() / v.len() as f64).log10()
    };
    let (quieto, subido) = (nivel(0.0), nivel(12.0));
    assert!(quieto - subido > 4.0, "a 750 Hz {quieto:.1} dB; subido a 1500, {subido:.1}");
    // DSD: ya es PCM a la frecuencia de salida cuando llega aquí
    let f = 2_822_400;
    let dsf = crate::dsd::pruebas::dsf(f, &crate::dsd::pruebas::senal(f, 1.0, [1_000.0, 1_000.0], 0.4));
    let s = con_plan(plan_mezclador());
    s.fijar_tempo(Ajuste::valido(1.25, 0.0, true));
    let (reg, h) = arrancar(&s, fuente(1, dsf, "dsf"), Some(48_000));
    esperar_fin(&s, h);
    cerca(sonado(&reg).len() / 2, 38_400, 4, "DSD");
}
