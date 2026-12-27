use super::*;

const HZ: u32 = 48_000;

/// Un bombo cada `cada_ms`: 55 Hz que se apaga
fn bombos(hz: u32, segundos: f64, cada_ms: f64, nivel: f64) -> Vec<f64> {
    let f = hz as f64;
    (0..(f * segundos) as usize).flat_map(|i| {
        let t = (i as f64 / f) % (cada_ms / 1_000.0);
        let v = nivel * (-t * 18.0).exp() * (std::f64::consts::TAU * 55.0 * t).sin();
        [v, v]
    }).collect()
}

fn tono(hz: u32, segundos: f64, de: f64, nivel: f64) -> Vec<f64> {
    (0..(hz as f64 * segundos) as usize).flat_map(|i| { let v = nivel * (std::f64::consts::TAU * de * i as f64 / hz as f64).sin(); [v, v] }).collect()
}

fn golpes(datos: &[f64], hz: u32) -> Vec<Golpe> {
    let mut g = vec![];
    let mut d = Detector::nuevo(hz, 0);
    // En trozos disparejos, como los escribe la sesión
    for t in datos.chunks(1_722) { d.mirar(t, |x| g.push(x)); }
    g
}

#[test]
fn encuentra_cada_bombo_en_su_sitio_a_cualquier_frecuencia_y_volumen() {
    for hz in [8_000, 44_100, 48_000, 192_000, 384_000] {
        for nivel in [0.02, 0.9] {
            let g = golpes(&bombos(hz, 5.0, 500.0, nivel), hz);
            assert_eq!(g.len(), 10, "{hz} Hz a {nivel}: {g:?}");
            for (i, g) in g.iter().enumerate() {
                let tarde = g.en as f64 * 500.0 / hz as f64 - i as f64 * 500.0;
                assert!((-5.0..15.0).contains(&tarde), "{hz} Hz, golpe {i}: {tarde} ms tarde");
                assert!(g.fuerza > 70, "{g:?}");
            }
        }
    }
}

#[test]
fn los_flojos_salen_con_menos_fuerza() {
    let mut a = bombos(HZ, 4.0, 500.0, 0.8);
    let uno = HZ as usize; // medio segundo en estéreo
    for (i, t) in a.chunks_mut(uno).enumerate() { if i % 2 == 1 { t.iter_mut().for_each(|v| *v *= 0.4); } }
    let g = golpes(&a, HZ);
    assert_eq!(g.len(), 8);
    assert!(g[2].fuerza > g[3].fuerza + 30, "{g:?}");
}

/// Lo que no es un golpe no hace vibrar: silencio, una nota sostenida, ni algo sin graves
#[test]
fn lo_sostenido_y_lo_agudo_no_son_golpes() {
    assert!(golpes(&vec![0.0; 96_000], HZ).is_empty());
    for hz in [30.0, 45.0, 80.0] { assert!(golpes(&tono(HZ, 4.0, hz, 0.7), HZ).len() <= 1, "{hz} Hz"); }
    // Entrando y saliendo, con lo agudo diez veces por encima del corte
    let mut agudo = tono(HZ, 4.0, 1_000.0, 0.7);
    for (i, t) in agudo.chunks_mut(24_000).enumerate() { if i % 2 == 1 { t.fill(0.0); } }
    assert!(golpes(&agudo, HZ).is_empty());
    assert!(golpes(&vec![f64::NAN; 96_000], HZ).is_empty());
}

fn lista(hz: u32, retraso: Option<f64>, golpes: &[(f64, u8)]) -> Vibracion {
    let v = Vibracion::nueva();
    v.activar(true);
    v.abrir(hz, retraso);
    v.interior().golpes.extend(golpes.iter().map(|(ms, fuerza)| Golpe { en: (ms * hz as f64 / 500.0) as u64, fuerza: *fuerza }));
    v
}
fn muestras(ms: u64) -> u64 { ms * HZ as u64 / 500 }

/// El golpe a los 300 ms de la música se oye 200 ms después de entregarlo: ni al escribirlo ni al entregarlo
#[test]
fn vibra_cuando_se_oye_y_no_cuando_se_entrega() {
    for (retraso, adelanto) in [(10.0, 0.0), (200.0, 0.0), (200.0, 25.0), (350.0, 25.0)] {
        let v = lista(HZ, Some(retraso), &[(300.0, 80)]);
        // Entregas de 5 ms, y la app durmiendo lo que se le dice
        let (mut ms, mut otra) = (0u64, 0u64);
        let cuando = loop {
            assert!(ms < 2_000, "no vibró");
            if ms % 5 == 0 { v.entregado_en(muestras(ms), false, ms * 1_000); }
            if ms >= otra {
                let r = v.siguiente_en(adelanto, ms * 1_000);
                if r > 0 { assert_eq!(r, 80); break ms as f64; }
                otra = ms + r.unsigned_abs() as u64;
            }
            ms += 1;
        };
        assert!((cuando - (300.0 + retraso - adelanto)).abs() <= 6.0, "con {retraso} ms de retraso vibró a los {cuando}");
        assert_eq!(v.siguiente_en(adelanto, ms * 1_000), -100, "una sola vez");
    }
}

/// En pausa, tras una búsqueda o un corte, lo que ya iba en camino no vibra al seguir
#[test]
fn un_salto_olvida_lo_que_iba_en_camino() {
    let v = lista(HZ, Some(200.0), &[(300.0, 80), (900.0, 60)]);
    v.entregado_en(muestras(400), false, 400_000);
    assert!(v.siguiente_en(0.0, 400_000) < 0);
    v.entregado_en(muestras(400), true, 405_000);
    assert_eq!(v.siguiente_en(0.0, 500_000), -100);
    assert_eq!(v.interior().golpes.len(), 1, "el de más adelante sigue");
}

/// Si la salida deja de pedir música, la cuenta no sigue sola hasta el golpe
#[test]
fn sin_entregas_no_vibra() {
    let v = lista(HZ, Some(20.0), &[(500.0, 80)]);
    v.entregado_en(muestras(300), false, 300_000);
    for ms in (300..5_000).step_by(50) { assert!(v.siguiente_en(0.0, ms * 1_000) <= 0, "vibró a los {ms}"); }
}

#[test]
fn lo_muy_atrasado_se_tira() {
    let v = lista(HZ, Some(0.0), &[(100.0, 80), (980.0, 70)]);
    v.entregado_en(muestras(1_000), false, 1_000_000);
    assert_eq!(v.siguiente_en(0.0, 1_000_000), 70);
}

#[test]
fn el_retraso_se_cuenta_desde_la_entrega_y_no_baila() {
    let v = lista(HZ, Some(20.0), &[]);
    v.entregado_en(0, false, 1_000_000);
    v.medir_en(200.0, 1_010_000);
    assert_eq!(v.retraso_us.load(Relaxed), 210_000, "otro dispositivo entra de una vez");
    v.medir_en(194.0, 1_010_000);
    assert_eq!(v.retraso_us.load(Relaxed), 208_500);
    for malo in [f64::NAN, -5.0, 90_000.0] { v.medir_en(malo, 1_010_000); }
    assert_eq!(v.retraso_us.load(Relaxed), 208_500);
}

/// Apagada no guarda nada, y al encenderla a media canción lo que ya sonaba no cuenta como golpe
#[test]
fn apagada_no_trabaja_y_se_enciende_a_media_cancion() {
    let v = Vibracion::nueva();
    v.abrir(HZ, None);
    let a = bombos(HZ, 2.0, 500.0, 0.8);
    v.escrito(&a, 0);
    v.entregado(5_000, false);
    assert!(v.interior().detector.is_none() && v.interior().golpes.is_empty());
    assert_eq!((v.entregadas.load(Relaxed), v.siguiente(0.0)), (0, -100));

    v.activar(true);
    v.escrito(&tono(HZ, 0.5, 50.0, 0.7), a.len() as u64);
    assert!(v.interior().golpes.is_empty());
    v.escrito(&a, a.len() as u64 + HZ as u64);
    assert!(v.interior().golpes.len() >= 3);
    v.activar(false);
    assert!(v.interior().golpes.is_empty());
}

/// cargo test --release --lib costo_de_vibrar -- --ignored --nocapture
#[test]
#[ignore]
fn costo_de_vibrar() {
    for hz in [48_000, 192_000] {
        let a = bombos(hz, 60.0, 500.0, 0.8);
        let t = Instant::now();
        let n = golpes(std::hint::black_box(&a), hz).len();
        println!("{hz} Hz: {:.1} ms por minuto de música, {n} golpes", t.elapsed().as_secs_f64() * 1_000.0);
    }
}
