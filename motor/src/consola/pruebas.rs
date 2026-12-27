//! La consola en la PC, con tonos generados: el callback se llama a mano

use std::f64::consts::{FRAC_1_SQRT_2, TAU};
use std::io::Cursor;
use std::sync::atomic::{AtomicBool, AtomicU8};
use std::sync::Arc;

use super::cancion::{self, Cancion};
use super::mezclador::{Mezclador, Orden};
use super::plato::{Plato, Tabla};
use super::ritmo::{desfase, ritmos, Rejilla, RITMOS};
use super::{candado, igualar, sonidos, Consola, Puesta};

const FS: u32 = 48_000;

fn tono(hz: f64, segundos: f64, nivel: f64) -> Vec<f64> {
    (0..(segundos * FS as f64) as usize).flat_map(|i| [(TAU * hz * i as f64 / FS as f64).sin() * nivel; 2]).collect()
}
fn cancion(hz: f64, segundos: f64) -> Arc<Cancion> { Arc::new(Cancion::de_muestras(&tono(hz, segundos, 0.5), FS)) }
fn correr(m: &mut Mezclador, segundos: f64) -> Vec<f32> {
    let mut v = vec![0.0; (segundos * FS as f64) as usize * 2];
    // Ráfagas como las de un teléfono
    for t in v.chunks_mut(192 * 2) { m.llenar(t); }
    v
}
fn izquierda(v: &[f32]) -> Vec<f64> { v.chunks(2).map(|x| x[0] as f64).collect() }
/// Amplitud de `hz` en la señal
fn nivel(v: &[f64], hz: f64) -> f64 {
    let (mut s, mut c, mut w) = (0.0, 0.0, 0.0);
    for (i, x) in v.iter().enumerate() {
        let h = 0.5 - 0.5 * (TAU * i as f64 / v.len() as f64).cos();
        let (a, b) = (TAU * hz * i as f64 / FS as f64).sin_cos();
        s += x * a * h; c += x * b * h; w += h;
    }
    2.0 * s.hypot(c) / w
}
fn db(x: f64) -> f64 { 20.0 * x.max(1e-12).log10() }
fn con(hz: f64) -> (Arc<Consola>, Mezclador) {
    let (c, m) = Consola::nueva(FS);
    c.ordenar(Orden::Cargar(0, cancion(hz, 6.0)));
    c.mandar("general", 0, 1.0);
    c.mandar("cruce", 0, -1.0);
    (c, m)
}

#[test]
fn a_velocidad_normal_sale_la_cancion_igual() {
    let c = cancion(1_000.0, 1.0);
    let t = Tabla::nueva();
    for i in [100i64, 101, 20_000] {
        let x = t.leer(&c, i as f64, 1.0);
        assert!((x[0] - c.frame(i).0 as f64).abs() < 1e-7, "{i}");
    }
}

#[test]
fn entre_dos_muestras_tambien_suena_bien() {
    let t = Tabla::nueva();
    for hz in [100.0, 1_000.0, 10_000.0, 15_000.0] {
        let c = cancion(hz, 0.5);
        let peor = (0..2_000).map(|i| {
            let pos = 5_000.0 + i as f64 * 0.37;
            (t.leer(&c, pos, 0.37)[0] - (TAU * hz * pos / FS as f64).sin() * 0.5).abs()
        }).fold(0.0, f64::max);
        assert!(db(peor / 0.5) < -65.0, "{hz} Hz: {} dB", db(peor / 0.5));
    }
}

/// A 3×, un tono de 12 kHz sería de 36: no cabe, y sin filtro se oiría como uno de 12
#[test]
fn al_ir_rapido_los_agudos_no_se_doblan() {
    let c = cancion(12_000.0, 2.0);
    let t = Tabla::nueva();
    let v: Vec<f64> = (0..9_600).map(|i| t.leer(&c, 1_000.0 + i as f64 * 3.0, 3.0)[0]).collect();
    let pico = v.iter().fold(0.0f64, |a, x| a.max(x.abs()));
    assert!(db(pico / 0.5) < -60.0, "{} dB", db(pico / 0.5));
}

#[test]
fn la_velocidad_cambia_el_tono() {
    let (c, mut m) = con(1_000.0);
    c.mandar("velocidad", 0, 1.1);
    c.mandar("sonar", 0, 1.0);
    correr(&mut m, 0.5);
    let v = izquierda(&correr(&mut m, 0.5));
    assert!((nivel(&v, 1_100.0) - 0.5).abs() < 0.01, "{}", nivel(&v, 1_100.0));
    assert!(nivel(&v, 1_000.0) < 0.001);
}

/// La mano avanza y vuelve: el disco la sigue, en los dos sentidos, y al soltarlo recupera su velocidad
#[test]
fn el_scratch_sigue_a_la_mano() {
    let (c, mut m) = con(500.0);
    c.mandar("saltar", 0, 2.0);
    c.mandar("sonar", 0, 1.0);
    correr(&mut m, 0.5);
    c.mandar("tocar", 0, 1.0);
    correr(&mut m, 0.2);
    let antes = c.estado()["platos"][0]["posicion"].as_f64().unwrap();
    assert!(correr(&mut m, 0.1).iter().all(|x| x.abs() < 1e-3), "sin mover la mano no suena");
    // 0.3 s de canción hacia atrás en 0.2 s
    let mut v = Vec::new();
    for _ in 0..20 { c.mandar("girar", 0, -0.015); v.extend(correr(&mut m, 0.01)); }
    assert!(c.estado()["platos"][0]["giro"].as_f64().unwrap() < -1.0);
    // 500 Hz a 1.5×, ya sin los primeros 80 ms, en los que alcanza a la mano
    let v = izquierda(&v[(0.08 * FS as f64) as usize * 2..]);
    assert!(nivel(&v, 750.0) > 0.4, "{}", nivel(&v, 750.0));
    correr(&mut m, 0.3);
    let despues = c.estado()["platos"][0]["posicion"].as_f64().unwrap();
    assert!((antes - 0.3 - despues).abs() < 1e-3, "{antes} {despues}");
    c.mandar("tocar", 0, 0.0);
    correr(&mut m, 0.5);
    assert_eq!(c.estado()["platos"][0]["giro"], 1.0);
}

#[test]
fn parar_saltar_y_cambiar_no_dan_chasquidos() {
    let (c, mut m) = con(200.0);
    c.mandar("sonar", 0, 1.0);
    let mut v = correr(&mut m, 0.3);
    for (que, x) in [("saltar", 3.1013), ("sonar", 0.0), ("sonar", 1.0), ("volumen", 0.0), ("volumen", 1.0), ("cruce", 1.0), ("cruce", -1.0), ("filtro", -0.5), ("filtro", 0.0), ("graves", 0.0), ("graves", 1.0)] {
        c.mandar(que, 0, x);
        v.extend(correr(&mut m, 0.2));
    }
    c.ordenar(Orden::Cargar(0, cancion(300.0, 1.0)));
    v.extend(correr(&mut m, 0.2));
    let v = izquierda(&v);
    // 200 Hz a 0.5 cambia como mucho 0.013 por muestra; un corte seco, hasta 0.5
    let salto = v.windows(2).map(|w| (w[1] - w[0]).abs()).fold(0.0, f64::max);
    assert!(salto < 0.03, "{salto}");
}

#[test]
fn las_bandas_al_centro_no_cambian_el_nivel_y_en_cero_quitan_lo_suyo() {
    for (hz, banda) in [(60.0, "graves"), (250.0, ""), (800.0, "medios"), (2_500.0, ""), (9_000.0, "agudos")] {
        let (c, mut m) = con(hz);
        c.mandar("sonar", 0, 1.0);
        correr(&mut m, 0.5);
        let n = nivel(&izquierda(&correr(&mut m, 0.5)), hz);
        assert!(db(n / 0.5).abs() < 0.1, "{hz} Hz: {} dB", db(n / 0.5));
        if !banda.is_empty() {
            c.mandar(banda, 0, 0.0);
            correr(&mut m, 0.5);
            let n = nivel(&izquierda(&correr(&mut m, 0.5)), hz);
            // A 800 Hz ya se cuela un poco de cada vecina
            assert!(db(n / 0.5) < -30.0, "{hz} Hz sin {banda}: {} dB", db(n / 0.5));
        }
    }
}

#[test]
fn el_filtro_quita_un_lado_u_otro() {
    for (hz, perilla, pasa) in [(8_000.0, -0.7, false), (60.0, -0.7, true), (60.0, 0.7, false), (8_000.0, 0.7, true)] {
        let (c, mut m) = con(hz);
        c.mandar("filtro", 0, perilla);
        c.mandar("sonar", 0, 1.0);
        correr(&mut m, 0.5);
        let n = db(nivel(&izquierda(&correr(&mut m, 0.5)), hz) / 0.5);
        assert!(if pasa { n.abs() < 1.5 } else { n < -30.0 }, "{hz} Hz con {perilla}: {n} dB");
    }
}

#[test]
fn el_crossfader_reparte_y_a_la_mitad_no_baja() {
    let (c, mut m) = con(500.0);
    c.ordenar(Orden::Cargar(1, cancion(900.0, 6.0)));
    c.mandar("sonar", 0, 1.0);
    c.mandar("sonar", 1, 1.0);
    for (x, corte, a, b) in [(-1.0, 0.0, 1.0, 0.0), (0.0, 0.0, FRAC_1_SQRT_2, FRAC_1_SQRT_2), (1.0, 0.0, 0.0, 1.0), (0.0, 1.0, 1.0, 1.0), (1.0, 1.0, 0.0, 1.0)] {
        // A la mitad del volumen general, para que el limitador no intervenga
        c.mandar("general", 0, 0.5);
        c.mandar("cruce", 0, x);
        c.mandar("cruce_corte", 0, corte);
        correr(&mut m, 0.2);
        let v = izquierda(&correr(&mut m, 0.4));
        assert!((nivel(&v, 500.0) / 0.25 - a).abs() < 0.01 && (nivel(&v, 900.0) / 0.25 - b).abs() < 0.01, "{x} {corte}");
    }
}

#[test]
fn el_eco_repite_a_tiempo_y_se_acaba() {
    let (c, mut m) = Consola::nueva(FS);
    // Un golpe de 10 ms y silencio
    let mut d = tono(1_000.0, 0.01, 0.5);
    d.resize(FS as usize * 2, 0.0);
    c.ordenar(Orden::Cargar(0, Arc::new(Cancion::de_muestras(&d, FS))));
    c.mandar("general", 0, 1.0);
    c.mandar("cruce", 0, -1.0);
    c.mandar("eco_tiempo", 0, 0.5);
    c.mandar("eco", 0, 1.0);
    correr(&mut m, 1.0);
    c.mandar("saltar", 0, 0.0);
    // El arranque suave se comería un golpe tan corto: se pone con la mano fuera y ya girando
    c.mandar("sonar", 0, 1.0);
    let v = izquierda(&correr(&mut m, 1.4));
    let pico = |a: f64, b: f64| v[(a * FS as f64) as usize..(b * FS as f64) as usize].iter().fold(0.0f64, |x, y| x.max(y.abs()));
    let golpe = pico(0.0, 0.05);
    assert!(golpe > 0.01);
    assert!((pico(0.5, 0.55) / golpe - 1.0).abs() < 0.1, "{}", pico(0.5, 0.55) / golpe);
    assert!((pico(1.0, 1.05) / golpe - 0.55).abs() < 0.1);
    assert!(pico(0.2, 0.45) < golpe / 100.0);
    c.mandar("eco", 0, 0.0);
    correr(&mut m, 45.0);
    assert!(correr(&mut m, 1.0).iter().all(|x| *x == 0.0), "al final no queda nada");
}

#[test]
fn nunca_pasa_del_techo_aunque_suene_todo() {
    let (c, mut m) = Consola::nueva(FS);
    for p in 0..2 {
        c.ordenar(Orden::Cargar(p, Arc::new(Cancion::de_muestras(&tono(110.0 * (p + 1) as f64, 4.0, 1.0), FS))));
        c.mandar("graves", p, 2.0);
        c.mandar("eco", p, 1.0);
        c.mandar("sonar", p, 1.0);
    }
    c.mandar("general", 0, 1.0);
    for s in 0..8 { c.mandar("sonido", 0, s as f64); }
    let v = correr(&mut m, 3.0);
    let techo = 10f32.powf(-0.3 / 20.0) + 1e-6;
    assert!(v.iter().all(|x| x.abs() <= techo));
    assert!(c.estado()["limitadas"].as_u64().unwrap() > 0);
}

#[test]
fn los_sonidos_suenan_empiezan_y_terminan_en_cero() {
    for fs in [8_000, 44_100, 48_000, 192_000] {
        for (s, n) in sonidos::todos(fs).iter().zip(sonidos::NOMBRES) {
            assert!(s.iter().all(|x| x.is_finite() && x.abs() <= 0.6001), "{n} a {fs}");
            assert!(s.iter().any(|x| x.abs() > 0.55), "{n} a {fs}");
            assert!(s[0].abs() < 0.01 && s[s.len() - 1].abs() < 0.01, "{n} a {fs}");
        }
    }
}

#[test]
fn al_terminar_se_para_y_no_se_sale_de_la_cancion() {
    let (c, mut m) = Consola::nueva(FS);
    c.ordenar(Orden::Cargar(0, cancion(500.0, 0.5)));
    c.mandar("sonar", 0, 1.0);
    correr(&mut m, 1.0);
    let e = c.estado();
    assert_eq!(e["platos"][0]["sonando"], false);
    assert_eq!(e["platos"][0]["posicion"], 0.5);
    c.mandar("tocar", 0, 1.0);
    for x in [-9e9, 9e9, -1.0] { c.mandar("girar", 0, x); correr(&mut m, 0.3); }
    let p = c.estado()["platos"][0]["posicion"].as_f64().unwrap();
    assert!((0.0..=0.5).contains(&p));
}

#[test]
fn las_ordenes_raras_no_hacen_nada() {
    let (c, mut m) = Consola::nueva(FS);
    assert!(!c.mandar("sonar", 2, 1.0) && !c.mandar("girar", 0, f64::NAN) && !c.mandar("sonido", 0, 12.0) && !c.mandar("sonido", 0, -1.0) && !c.mandar("otra", 0, 0.0));
    for q in ["sonar", "tocar", "girar", "saltar"] { assert!(c.mandar(q, 0, 1.0), "{q} sin canción"); }
    assert!(correr(&mut m, 0.1).iter().all(|x| *x == 0.0));
}

/// Cambiar muchas veces de canción no junta memoria: las quitadas vuelven y se sueltan en `estado`
#[test]
fn las_canciones_quitadas_se_sueltan() {
    let (c, mut m) = Consola::nueva(FS);
    let todas: Vec<_> = (0..40).map(|i| cancion(100.0 + i as f64, 0.1)).collect();
    for (i, s) in todas.iter().enumerate() {
        c.ordenar(Orden::Cargar(i % 2, s.clone()));
        if i % 3 != 0 { correr(&mut m, 0.02); }
        c.estado();
    }
    correr(&mut m, 0.05);
    c.estado();
    assert_eq!(todas.iter().filter(|s| Arc::strong_count(s) > 1).count(), 2, "solo las dos puestas");
}

#[test]
fn igualar_el_ritmo() {
    assert!((igualar(120.0, 128.0, 1.0).unwrap() - 128.0 / 120.0).abs() < 1e-12);
    // Con el otro ya acelerado
    assert!((igualar(120.0, 120.0, 1.1).unwrap() - 1.1).abs() < 1e-12);
    // Una medida al doble o a la mitad
    assert!((igualar(87.5, 170.0, 1.0).unwrap() - 170.0 / 175.0).abs() < 1e-12);
    assert!((igualar(170.0, 87.5, 1.0).unwrap() - 175.0 / 170.0).abs() < 1e-12);
    assert_eq!(igualar(100.0, 140.0, 1.0), None);
    for x in [0.0, -1.0, f64::NAN, f64::INFINITY] { assert_eq!(igualar(x, 100.0, 1.0), None); }
}

#[test]
fn lee_un_archivo_y_lo_convierte() {
    use crate::generador::{generar_wav_con, senal_canal, FormatoPrueba};
    let wav = generar_wav_con(FormatoPrueba::Pcm24, 44_100, 3);
    let (c, mut m) = Consola::nueva(FS);
    let r = c.cargar(0, Box::new(Cursor::new(wav.clone())), "wav").unwrap();
    assert!((r["segundos"].as_f64().unwrap() - 3.0).abs() < 0.001, "{r}");
    assert_eq!(r["onda"].as_array().unwrap().len(), cancion::PUNTOS_ONDA);
    correr(&mut m, 0.01);
    assert!(c.cargar(2, Box::new(Cursor::new(wav.clone())), "wav").is_err());
    // Sin conversión: la muestra del archivo, a 16 bits
    let l = cancion::leer(Box::new(Cursor::new(wav.clone())), "wav", 44_100, &AtomicBool::new(false), &AtomicU8::new(0)).unwrap();
    for i in [5_000u64, 60_000] { for canal in 0..2 {
        let f = l.frame(i as i64);
        assert!(([f.0, f.1][canal as usize] as f64 - senal_canal(i, canal, 44_100)).abs() < 3e-5);
    } }
    let e = cancion::leer(Box::new(Cursor::new(wav)), "wav", FS, &AtomicBool::new(true), &AtomicU8::new(0)).err().unwrap();
    assert_eq!(e.codigo, "CARGA_CANCELADA");
    assert!(cancion::leer(Box::new(Cursor::new(vec![7u8; 5_000])), "mp3", FS, &AtomicBool::new(false), &AtomicU8::new(0)).is_err());
}

/// Órdenes al azar: ni `panic` ni un número que no lo sea
#[test]
fn aguanta_cualquier_cosa() {
    let (c, mut m) = Consola::nueva(FS);
    for p in 0..2 { poner(&c, p, &tono(440.0, 1.5, 0.5), Rejilla::nueva(0.1, 0.4 + 0.1 * p as f64, 1.0)); }
    let ordenes = ["sonar", "saltar", "tocar", "girar", "velocidad", "volumen", "graves", "medios", "agudos", "filtro", "eco", "eco_tiempo", "cruce", "cruce_corte", "general", "sonido", "sonidos_nivel", "bucle", "alinear", "rejilla_mover", "rejilla_golpes", "rejilla_aqui", "rejilla_cada", "parar_todo"];
    let mut x = 88_172_645_463_325_252u64;
    let mut azar = |n: usize| { x ^= x << 13; x ^= x >> 7; x ^= x << 17; (x % n as u64) as usize };
    for _ in 0..4_000 {
        let v = [0.0, 1.0, -1.0, 0.3, -0.02, 1e12, -1e12, 5.0][azar(8)];
        c.mandar(ordenes[azar(ordenes.len())], azar(2), v);
        let mut s = vec![0f32; (azar(300) + 1) * 2];
        m.llenar(&mut s);
        assert!(s.iter().all(|x| x.is_finite() && x.abs() <= 1.0));
    }
}

/// En el callback, pedir memoria puede cortar el audio
#[test]
fn mientras_suena_no_se_pide_memoria() {
    let (c, mut m) = con(440.0);
    c.ordenar(Orden::Cargar(1, cancion(300.0, 1.0)));
    let nueva = cancion(200.0, 1.0);
    let mut s = vec![0f32; 480 * 2];
    let ordenes = [("sonar", 1.0), ("eco", 1.0), ("filtro", 0.5), ("sonido", 0.0), ("sonido", 5.0), ("bucle", 9.0), ("graves", 2.0), ("tocar", 1.0), ("girar", -0.2), ("tocar", 0.0), ("saltar", 0.5), ("velocidad", 1.2)];
    for (q, v) in ordenes {
        for p in 0..2 { c.mandar(q, p, v); }
        let (_, mayor) = crate::memoria_pruebas::mayor_reserva(|| for _ in 0..20 { m.llenar(&mut s) });
        assert_eq!(mayor, 0, "{q}");
    }
    for _ in 0..3 { c.ordenar(Orden::Cargar(0, nueva.clone())); }
    let (_, mayor) = crate::memoria_pruebas::mayor_reserva(|| for _ in 0..20 { m.llenar(&mut s) });
    assert_eq!(mayor, 0, "cambiar de canción");
}

/// El tamaño de la ráfaga lo escoge el teléfono: no puede cambiar lo que suena
#[test]
fn una_rafaga_enorme_da_lo_mismo_que_muchas_chicas() {
    let sacar = |n: usize| {
        let (c, mut m) = con(440.0);
        c.mandar("sonar", 0, 1.0);
        let mut v = vec![0f32; 24_000];
        for t in v.chunks_mut(n * 2) { m.llenar(t); }
        v
    };
    assert_eq!(sacar(12_000), sacar(96));
}

/// Cuánto tarda y una mezcla para oír: `cargo test --release consola::pruebas::demostracion -- --ignored --nocapture`
/// La escribe donde diga NEPANTLA_DEMO
#[test]
#[ignore]
fn demostracion() {
    let (c, mut m) = Consola::nueva(FS);
    for (p, (bpm, raiz)) in [(124.0, 55.0), (118.0, 41.2)].into_iter().enumerate() {
        c.ordenar(Orden::Cargar(p, Arc::new(Cancion::de_muestras(&ritmo(bpm, raiz), FS))));
        c.mandar("eco_tiempo", p, 60.0 / 124.0 * 0.75);
    }
    let mut v = Vec::new();
    let mut pon = |ordenes: &[(&str, usize, f64)], s: f64| {
        for (q, p, x) in ordenes { assert!(c.mandar(q, *p, *x)); }
        v.extend(correr(&mut m, s));
    };
    let compas = 60.0 / 124.0 * 4.0;
    pon(&[("cruce", 0, -1.0), ("sonar", 0, 1.0)], compas * 2.0);
    // Scratch: la mano va y viene
    pon(&[("tocar", 0, 1.0)], 0.0);
    for i in 0..240 { pon(&[("girar", 0, (i as f64 * 0.01 * TAU * 2.6).cos() * 0.022)], 0.01); }
    pon(&[("tocar", 0, 0.0), ("saltar", 0, 0.0)], compas * 2.0);
    // Entra el segundo, a la misma velocidad que el primero
    pon(&[("velocidad", 1, igualar(118.0, 124.0, 1.0).unwrap()), ("graves", 1, 0.0), ("saltar", 0, 0.0), ("sonar", 1, 1.0), ("sonido", 0, 3.0)], 0.0);
    for i in 0..200 { pon(&[("cruce", 0, -1.0 + i as f64 / 200.0)], compas * 2.0 / 200.0); }
    pon(&[("graves", 0, 0.0), ("graves", 1, 1.0), ("eco", 0, 0.7)], compas);
    for i in 0..200 { pon(&[("filtro", 0, i as f64 / 230.0), ("cruce", 0, i as f64 / 200.0)], compas * 2.0 / 200.0); }
    pon(&[("sonar", 0, 0.0), ("sonido", 0, 0.0)], compas * 2.0);
    for i in 0..100 { pon(&[("filtro", 1, -(i as f64) / 110.0)], compas / 100.0); }
    pon(&[("filtro", 1, 0.0), ("sonido", 0, 4.0)], compas * 2.0);
    pon(&[("eco", 1, 1.0)], compas / 2.0);
    pon(&[("sonar", 1, 0.0)], 4.0);
    // Dembow: la canción sola, aplausos, y la ráfaga antes de volver a empezar
    let aplauso = sonido("Aplauso");
    poner(&c, 0, &ritmo(118.0, 49.0), Rejilla::nueva(0.0, 60.0 / 118.0, 1.0));
    let compas = 60.0 / 118.0 * 4.0;
    for p in [("graves", 1.0), ("filtro", 0.0), ("eco", 0.0), ("velocidad", 1.0)] { c.mandar(p.0, 0, p.1); }
    let mut pon = |ordenes: &[(&str, usize, f64)], s: f64| {
        for (q, p, x) in ordenes { assert!(c.mandar(q, *p, *x)); }
        v.extend(correr(&mut m, s));
    };
    pon(&[("cruce", 0, -1.0), ("sonar", 0, 1.0)], compas * 2.0);
    for r in ["Dembow", "Dembow doble", "Ráfaga"] { pon(&[("bucle", aplauso, ritmo_de(r))], compas * if r == "Ráfaga" { 2.0 } else { 4.0 }); }
    pon(&[("bucle", aplauso, ritmo_de("Dembow")), ("bucle", sonido("Timbal"), ritmo_de("Contratiempo")), ("velocidad", 0, 1.08)], compas * 4.0);
    pon(&[("bucle", aplauso, -1.0), ("bucle", sonido("Timbal"), -1.0), ("sonar", 0, 0.0)], 1.0);
    // Lo más caro: los dos platos muy rápido, con todo encendido
    let t = std::time::Instant::now();
    for p in 0..2 { c.mandar("tocar", p, 1.0); c.mandar("eco", p, 1.0); c.mandar("filtro", p, 0.3); }
    for i in 0..100 { for p in 0..2 { c.mandar("girar", p, if i % 20 < 10 { 0.05 } else { -0.05 }); } correr(&mut m, 0.01); }
    println!("1 s de scratch en los dos platos: {:.1} ms", t.elapsed().as_secs_f64() * 1000.0);
    if let Ok(ruta) = std::env::var("NEPANTLA_DEMO") {
        std::fs::write(ruta, v.iter().flat_map(|x| x.to_le_bytes()).collect::<Vec<u8>>()).unwrap();
    }
}

/// 24 compases inventados: bombo, palmada, platillo y bajo
fn ritmo(bpm: f64, raiz: f64) -> Vec<f64> {
    let golpe = 60.0 / bpm;
    let mut r = 1u64;
    (0..(golpe * 96.0 * FS as f64) as usize).flat_map(|i| {
        let t = i as f64 / FS as f64;
        let (n, g) = ((t / golpe) as usize, t % golpe);
        r = r.wrapping_mul(6_364_136_223_846_793_005).wrapping_add(1_442_695_040_888_963_407);
        let ruido = (r >> 40) as f64 / (1u64 << 23) as f64 - 1.0;
        let bombo = (TAU * (45.0 * g + 5.0 * (1.0 - (-g * 30.0).exp()))).sin() * (-g * 8.0).exp() * 0.45;
        let palmada = if n % 2 == 1 { ruido * (-g * 25.0).exp() * 0.18 } else { 0.0 };
        let medio = (g + golpe / 2.0) % golpe;
        let platillo = ruido * (-medio * 70.0).exp() * 0.10;
        let hz = raiz * [1.0, 1.0, 1.5, 1.2][n / 4 % 4];
        let bajo = ((TAU * hz * 2.0 * t).sin() + 0.4 * (TAU * hz * 4.0 * t).sin()) * 0.12 * (1.0 - (-medio * 40.0).exp());
        let nota = (TAU * hz * 8.0 * [1.0, 1.2, 1.5, 2.0][(t / golpe * 4.0) as usize % 4] * t).sin() * (-(t % (golpe / 4.0)) * 14.0).exp() * 0.09;
        [bombo + palmada + platillo + bajo + nota, bombo + palmada + platillo + bajo - nota * 0.6]
    }).collect()
}

/// Un plato suelto y vacío es silencio
#[test]
fn un_plato_vacio_es_silencio() {
    let mut p = Plato::nuevo(FS as f64);
    p.sonando = true;
    let t = Tabla::nueva();
    assert!((0..1_000).all(|_| p.siguiente(&t, &mut |_| {}) == [0.0; 2]));
}

// ---------- Golpes y bucles ----------

/// Como `cargar` y `golpes`, con la rejilla ya sabida
fn poner(c: &Consola, plato: usize, datos: &[f64], rejilla: Option<Rejilla>) {
    let cancion = Arc::new(Cancion::de_muestras(datos, FS));
    candado(&c.puestas)[plato] = Some(Puesta { cancion: cancion.clone(), rejilla, quitada: Arc::default() });
    c.ordenar(Orden::Cargar(plato, cancion));
    c.ordenar(Orden::Rejilla(plato, rejilla));
}
fn sonido(nombre: &str) -> usize { sonidos::NOMBRES.iter().position(|n| *n == nombre).unwrap() }
fn ritmo_de(nombre: &str) -> f64 { RITMOS.iter().position(|n| *n == nombre).unwrap() as f64 }
/// Los segundos en que empieza algo, tras al menos 15 ms de silencio
fn empieza(v: &[f32]) -> Vec<f64> {
    let mut callado = FS;
    izquierda(v).iter().enumerate().filter_map(|(i, x)| {
        let suena = x.abs() > 1e-3;
        let nuevo = suena && callado > FS * 15 / 1000;
        callado = if suena { 0 } else { callado + 1 };
        nuevo.then_some(i as f64 / FS as f64)
    // Lo que ya venía sonando no empieza aquí
    }).filter(|t| *t > 0.005).collect()
}
fn cerca(a: &[f64], b: &[f64]) -> bool { a.len() == b.len() && a.iter().zip(b).all(|(a, b)| (a - b).abs() < 0.003) }

/// 120 BPM y primer golpe a los 0.2 s. El dembow cae en 0.75, 1.5, 2.75 y 3.5 golpes, también a otra velocidad
#[test]
fn el_bucle_cae_en_los_golpes_de_la_cancion() {
    for v in [1.0, 1.2] {
        let (c, mut m) = Consola::nueva(FS);
        poner(&c, 0, &vec![0.0; FS as usize * 20], Rejilla::nueva(0.2, 0.5, 1.0));
        c.mandar("velocidad", 0, v);
        c.mandar("sonar", 0, 1.0);
        correr(&mut m, 0.5);
        c.mandar("bucle", sonido("Platillo"), ritmo_de("Dembow"));
        // Al principio de un compás: 2.2 s de canción
        c.mandar("saltar", 0, 2.2);
        correr(&mut m, 0.01);
        let va = c.estado()["platos"][0]["posicion"].as_f64().unwrap();
        let a = empieza(&correr(&mut m, 3.6 / v));
        let b: Vec<f64> = [0.75, 1.5, 2.75, 3.5, 4.75, 5.5, 6.75].iter().map(|g| (2.2 + g * 0.5 - va) / v).collect();
        assert!(cerca(&a, &b), "{v}: {a:?} {b:?}");
    }
}

/// Con la mano en el disco los aplausos siguen a su paso; al parar todo, se callan
#[test]
fn el_scratch_no_se_lleva_el_bucle() {
    let (c, mut m) = Consola::nueva(FS);
    poner(&c, 0, &vec![0.0; FS as usize * 20], Rejilla::nueva(0.0, 0.5, 1.0));
    c.mandar("bucle", sonido("Platillo"), ritmo_de("Cada golpe"));
    c.mandar("sonar", 0, 1.0);
    correr(&mut m, 1.1);
    c.mandar("tocar", 0, 1.0);
    c.mandar("girar", 0, -0.7);
    let t = empieza(&correr(&mut m, 2.0));
    assert!(t.len() == 4 && t.windows(2).all(|w| (w[1] - w[0] - 0.5).abs() < 1e-3), "{t:?}");
    assert_eq!(c.estado()["bucles"][sonido("Platillo")], ritmo_de("Cada golpe") as i64);
    c.mandar("parar_todo", 0, 0.0);
    correr(&mut m, 0.2);
    assert!(correr(&mut m, 2.0).iter().all(|x| *x == 0.0));
    assert!(c.estado()["bucles"].as_array().unwrap().iter().all(|b| *b == -1));
}

#[test]
fn los_ritmos_son_distintos_y_la_rafaga_se_aprieta() {
    let r = ritmos();
    for (i, a) in r.iter().enumerate() {
        assert!(a.iter().any(|x| *x > 0.0) && r[..i].iter().all(|b| a != b), "{}", RITMOS[i]);
    }
    let golpes = |cual: &str| -> Vec<usize> { r[ritmo_de(cual) as usize].iter().enumerate().filter(|(_, x)| **x > 0.0).map(|(i, _)| i).collect() };
    assert_eq!(golpes("Dembow"), [36, 72, 132, 168]);
    let d: Vec<_> = golpes("Ráfaga").windows(2).map(|w| w[1] - w[0]).collect();
    assert!(d.windows(2).all(|w| w[1] <= w[0]) && d[0] == 12 && *d.last().unwrap() == 3, "{d:?}");
}

/// Muy juntos, cada uno apaga al de antes: ni chasquidos ni montones de voces
#[test]
fn la_rafaga_mas_rapida_no_se_amontona() {
    let (c, mut m) = Consola::nueva(FS);
    c.mandar("general", 0, 1.0);
    c.mandar("bucle", sonido("Bombo"), ritmo_de("1/16"));
    let v = correr(&mut m, 2.0);
    assert!(v.iter().all(|x| x.abs() < 0.9));
    assert_eq!(c.estado()["limitadas"], 0);
}

#[test]
fn alinear_junta_los_golpes() {
    let r = |p, c| Rejilla::nueva(p, c, 1.0).unwrap();
    // El plato va 0.1 s atrasado; y con el otro al doble, basta con caer en cualquiera de los suyos
    assert!((desfase((r(0.0, 0.5), 1.0, 1.0), (r(0.0, 0.5), 1.1, 1.0)) - 0.1).abs() < 1e-9);
    assert!((desfase((r(0.0, 1.0), 1.0, 1.0), (r(0.0, 0.5), 0.6, 1.0)) - 0.1).abs() < 1e-9);
    let (c, mut m) = Consola::nueva(FS);
    poner(&c, 0, &tono(200.0, 20.0, 0.1), Rejilla::nueva(0.13, 60.0 / 124.0, 1.0));
    poner(&c, 1, &tono(300.0, 20.0, 0.1), Rejilla::nueva(0.31, 60.0 / 118.0, 1.0));
    c.mandar("sonar", 0, 1.0);
    correr(&mut m, 1.234);
    c.mandar("sonar", 1, 1.0);
    c.mandar("velocidad", 1, igualar(118.0, 124.0, 1.0).unwrap());
    correr(&mut m, 0.5);
    c.mandar("alinear", 1, 0.0);
    correr(&mut m, 5.0);
    let e = c.estado();
    let fase = |p: usize, r: Rejilla| r.golpe(e["platos"][p]["posicion"].as_f64().unwrap()).rem_euclid(1.0);
    let d = fase(0, r(0.13, 60.0 / 124.0)) - fase(1, r(0.31, 60.0 / 118.0));
    assert!((d - d.round()).abs() < 0.004, "{d} golpes");
}

#[test]
fn encuentra_los_golpes_y_se_corrigen_a_mano() {
    let (c, mut m) = Consola::nueva(FS);
    assert!(c.golpes(0, None).is_err() && !c.mandar("rejilla_mover", 0, 0.1));
    poner(&c, 0, &ritmo(124.0, 55.0), None);
    for bpm in [Some(124.3), None, Some(f64::NAN)] {
        let r = c.golpes(0, bpm).unwrap();
        let cada = r["cada"].as_f64().unwrap();
        // Al doble, a la mitad o medio golpe corrida también vale: para eso están los botones
        let veces = 60.0 / 124.0 / cada;
        assert!([0.5, 1.0, 2.0].iter().any(|v| (veces / v - 1.0).abs() < 0.001), "{r}");
        let fase = r["primero"].as_f64().unwrap() / (30.0 / 124.0);
        assert!((fase - fase.round()).abs() < 0.1, "{r}");
    }
    let ve = |c: &Consola, que: &str| c.estado()["platos"][0]["rejilla"][que].as_f64().unwrap();
    let (primero, cada) = (ve(&c, "primero"), ve(&c, "cada"));
    assert!(c.mandar("rejilla_golpes", 0, 1.0));
    assert_eq!(ve(&c, "confianza"), 1.0);
    assert!((ve(&c, "primero") - (primero + cada).rem_euclid(cada * 4.0)).abs() < 1e-9);
    assert!(c.mandar("rejilla_cada", 0, 0.5) && (ve(&c, "cada") - cada / 2.0).abs() < 1e-9);
    c.mandar("saltar", 0, 0.7);
    correr(&mut m, 0.05);
    assert!(c.mandar("rejilla_aqui", 0, 0.0) && (ve(&c, "primero") - 0.7).abs() < 1e-3);
    // Más rápido ya no es un ritmo: se queda como estaba
    assert!(!c.mandar("rejilla_cada", 0, 0.01) && !c.mandar("rejilla_cada", 0, 0.0));
}

#[test]
fn la_onda_de_cerca_dice_donde_esta_cada_cosa() {
    let mut d = vec![0.0; FS as usize * 2];
    d.extend(tono(60.0, 1.0, 0.5));
    d.extend(tono(5_000.0, 1.0, 0.5));
    let c = Cancion::de_muestras(&d, FS);
    let (todo, graves) = c.detalle();
    let n = c.puntos_por_segundo();
    assert!(n == 150.0 && todo.len() == 450 && graves.len() == 450);
    let en = |s: &str, t: f64| (s.as_bytes()[(t * n) as usize] - b'(') as f64 / 50.0;
    assert_eq!((en(&todo, 0.5), en(&graves, 0.5)), (0.0, 0.0));
    assert!((en(&todo, 2.5) - 0.5).abs() < 0.03 && en(&graves, 1.5) > 0.3 && en(&graves, 2.5) < 0.03);
}

/// Android puede llamar al callback después de cerrar la salida, cuando el mezclador ya pasó a otra
#[test]
fn un_callback_atrasado_encuentra_silencio() {
    let (c, m) = con(440.0);
    c.mandar("sonar", 0, 1.0);
    let datos = Arc::new(super::datos::Datos::nuevos(m));
    let (atrasado, parar) = (datos.clone(), Arc::new(AtomicBool::new(false)));
    let (mut antes, p) = (vec![1.0f32; 48_000], parar.clone());
    datos.llenar(&mut antes);
    assert!(antes.iter().any(|x| x.abs() > 0.1) && !datos.fallo());
    let hilo = std::thread::spawn(move || {
        let mut v = vec![1.0f32; 384];
        while !p.load(std::sync::atomic::Ordering::Relaxed) { atrasado.llenar(&mut v); }
        v.fill(1.0);
        atrasado.llenar(&mut v);
        v
    });
    // Se quita mientras el otro hilo lo está usando, y sigue sirviendo para otra salida
    std::thread::sleep(std::time::Duration::from_millis(20));
    let mut m = datos.quitar().unwrap();
    assert!(datos.quitar().is_none());
    parar.store(true, std::sync::atomic::Ordering::Relaxed);
    assert!(hilo.join().unwrap().iter().all(|x| *x == 0.0));
    // El otro hilo pide sin pausa: en una PC cargada, los 20 ms alcanzan para acabarse la canción
    c.mandar("saltar", 0, 0.0);
    c.mandar("sonar", 0, 1.0);
    assert!(correr(&mut m, 0.1).iter().any(|x| x.abs() > 0.1));

    // Con la salida caída también es silencio
    let datos = super::datos::Datos::nuevos(m);
    datos.marcar_fallo();
    let mut v = vec![1.0f32; 384];
    datos.llenar(&mut v);
    assert!(datos.fallo() && v.iter().all(|x| *x == 0.0));
}
