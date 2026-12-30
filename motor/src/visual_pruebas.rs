use super::*;

const HZ: u32 = 48_000;

fn tono(hz: u32, segundos: f64, de: f64, izquierda: f64, derecha: f64) -> Vec<f64> {
    (0..(hz as f64 * segundos) as usize).flat_map(|i| {
        let v = (std::f64::consts::TAU * de * i as f64 / hz as f64).sin();
        [v * izquierda, v * derecha]
    }).collect()
}

/// Un golpe cada `60 / bpm`: 60 Hz y ruido que se apagan
fn ritmo(hz: u32, segundos: f64, bpm: f64) -> Vec<f64> {
    let mut azar = 1u32;
    (0..(hz as f64 * segundos) as usize).flat_map(|i| {
        azar = azar.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
        let t = (i as f64 / hz as f64) % (60.0 / bpm);
        let v = (-t * 20.0).exp() * ((std::f64::consts::TAU * 60.0 * t).sin() * 0.6 + (azar as f64 / u32::MAX as f64 - 0.5) * 0.3);
        [v, v]
    }).collect()
}

fn cuadros(datos: &[f64], hz: u32) -> Vec<Cuadro> {
    let mut c = vec![];
    let mut a = Analizador::nuevo(hz, 0);
    // En trozos disparejos, como los escribe la sesión
    for t in datos.chunks(1_722) { a.mirar(t, |x| c.push(x)); }
    c
}

#[test]
fn cada_canal_dice_su_volumen() {
    for hz in [8_000, 44_100, 48_000, 192_000, 384_000] {
        let c = *cuadros(&tono(hz, 0.5, 1_000.0, 0.5, 0.125), hz).last().unwrap();
        let medio = 0.5f32 * std::f32::consts::FRAC_1_SQRT_2;
        assert!((c.medio[0] - medio).abs() < 0.01 && (c.medio[1] - medio / 4.0).abs() < 0.01, "{hz}: {c:?}");
        assert!((c.maximo[0] - 0.5).abs() < 0.02 && (c.maximo[1] - 0.125).abs() < 0.02, "{hz}: {c:?}");
    }
}

/// Cada tono enciende su banda, y no otra lejos de ella, a cualquier frecuencia de salida
#[test]
fn un_tono_sale_en_su_banda() {
    for hz in [44_100, 48_000, 96_000, 192_000, 384_000] {
        for de in [60.0f32, 200.0, 1_000.0, 5_000.0, 12_000.0] {
            let c = *cuadros(&tono(hz, 0.3, de as f64, 0.5, 0.5), hz).last().unwrap();
            let toca = ((de / GRAVE_HZ).ln() / (AGUDO_HZ / GRAVE_HZ).ln() * BANDAS as f32) as usize;
            let mayor = (0..BANDAS).max_by(|a, b| c.bandas[*a].total_cmp(&c.bandas[*b])).unwrap();
            assert!(mayor.abs_diff(toca) <= 1, "{de} Hz a {hz}: banda {mayor} y no {toca}: {:?}", c.bandas);
            assert!(c.bandas[mayor] > 0.8, "{de} Hz a {hz}: {:?}", c.bandas);
            for (i, b) in c.bandas.iter().enumerate() { assert!(i.abs_diff(toca) <= 5 || *b < 0.1, "{de} Hz a {hz}, banda {i}: {b}"); }
        }
    }
}

#[test]
fn la_velocidad_sale_de_los_golpes() {
    for bpm in [75.0, 100.0, 128.0, 150.0] {
        let v = cuadros(&ritmo(HZ, 10.0, bpm), HZ).last().unwrap().bpm.expect("sin velocidad") as f64;
        assert!((v - bpm).abs() < bpm * 0.03, "{bpm}: {v}");
    }
}

/// Lo que no se sabe es None, y nada de esto da un número que no sea válido
#[test]
fn sin_ritmo_no_se_inventa_una_velocidad() {
    for a in [vec![0.0; 960_000], tono(HZ, 10.0, 440.0, 0.5, 0.5), vec![f64::NAN; 960_000], vec![f64::INFINITY; 960_000]] {
        for c in cuadros(&a, HZ) {
            assert!(c.graves.is_finite() && c.bandas.iter().chain(&c.medio).chain(&c.maximo).all(|v| v.is_finite()));
        }
        assert_eq!(cuadros(&a, HZ).last().unwrap().bpm, None);
    }
}

#[test]
fn los_graves_suben_con_el_golpe_y_bajan_despues() {
    for nivel in [0.05, 0.9] {
        let a: Vec<f64> = ritmo(HZ, 6.0, 120.0).iter().map(|v| v * nivel).collect();
        let c = cuadros(&a, HZ);
        let segundo = &c[240..300];
        let mayor = segundo.iter().map(|c| c.graves).fold(0.0, f32::max);
        let menor = segundo.iter().map(|c| c.graves).fold(1.0, f32::min);
        assert!(mayor > 0.9 && menor < 0.3, "a {nivel}: de {menor} a {mayor}");
    }
}

/// Ver un golpe antes de oírlo se nota más que verlo después
#[test]
fn ningun_golpe_se_dibuja_antes_de_oirse() {
    for hz in [44_100, 48_000, 192_000] {
        let c = cuadros(&ritmo(hz, 8.0, 90.0), hz);
        for golpe in 6..10 {
            let ms = |c: &Cuadro| c.en as f64 * 500.0 / hz as f64 - golpe as f64 * 60_000.0 / 90.0;
            let antes = c.iter().filter(|c| (-100.0..0.0).contains(&ms(c))).map(|c| c.graves.max(c.medio[0])).fold(0.0, f32::max);
            assert!(antes < 0.1, "{hz}, golpe {golpe}: {antes} antes de oírse");
            assert!(c.iter().any(|c| (0.0..40.0).contains(&ms(c)) && c.graves > 0.8), "{hz}, golpe {golpe}: llega tarde");
        }
    }
}

fn muestras(ms: u64) -> u64 { ms * HZ as u64 / 500 }

/// Se dibuja lo que se oye, no lo que se escribe ni lo que se entrega
#[test]
fn el_cuadro_es_el_de_lo_que_se_oye() {
    let v = Visual::nuevo();
    v.activar(true);
    v.abrir(HZ, Some(200.0));
    v.escrito(&tono(HZ, 1.0, 1_000.0, 0.5, 0.5), 0);
    v.reloj.entregado(muestras(600), false, 1_000_000);
    let c = v.en(1_000_000).unwrap();
    assert!(c.en.abs_diff(muestras(400)) <= muestras(17), "{}", c.en);
    assert_eq!(v.en(1_000_000), Some(c), "preguntar otra vez da el mismo");
    assert!(v.en(1_050_000).unwrap().en.abs_diff(muestras(450)) <= muestras(17), "entre entregas la música sigue");
}

#[test]
fn en_pausa_y_apagado_no_hay_cuadro() {
    let v = Visual::nuevo();
    v.abrir(HZ, None);
    let a = tono(HZ, 1.0, 1_000.0, 0.5, 0.5);
    v.escrito(&a, 0);
    v.entregado(5_000, false);
    assert!(v.cuentas().is_none() && v.en_espera().is_empty() && v.reloj.entregadas() == 0);
    assert_eq!(v.ahora(), None);

    v.activar(true);
    v.escrito(&a, 0);
    v.reloj.entregado(muestras(500), false, 1_000_000);
    assert!(v.en(1_000_000).is_some());
    v.reloj.entregado(muestras(500), true, 1_005_000);
    assert_eq!(v.en(1_005_000), None);
    v.activar(false);
    assert!(v.en_espera().is_empty());
}

#[test]
fn los_numeros_van_en_el_orden_de_la_app() {
    let c = Cuadro { en: 9, medio: [0.1, 0.2], maximo: [0.3, 0.4], graves: 0.5, bpm: None, bandas: [0.7; BANDAS] };
    let n = c.numeros();
    assert_eq!((n.len(), &n[..5], n[6], n[29]), (30, &[0.1, 0.2, 0.3, 0.4, 0.5][..], 0.7, 0.7));
    assert!(n[5].is_nan());
}

/// cargo test --release --lib costo_de_los_visualizadores -- --ignored --nocapture
#[test]
#[ignore]
fn costo_de_los_visualizadores() {
    for hz in [48_000, 192_000] {
        let a = ritmo(hz, 60.0, 120.0);
        let t = std::time::Instant::now();
        let n = cuadros(std::hint::black_box(&a), hz).len();
        println!("{hz} Hz: {:.1} ms por minuto de música, {n} cuadros", t.elapsed().as_secs_f64() * 1_000.0);
    }
}

/// Al empezar una canción la sesión escribe de una vez todo el búfer: la pantalla no espera a que se terminen las cuentas
#[test]
fn la_pantalla_no_espera_a_las_cuentas() {
    let v = std::sync::Arc::new(Visual::nuevo());
    v.activar(true);
    v.abrir(HZ, None);
    let datos = tono(HZ, 60.0, 440.0, 0.5, 0.5);
    let (sesion, termino) = (v.clone(), std::sync::Arc::new(AtomicBool::new(false)));
    let fin = termino.clone();
    let hilo = std::thread::spawn(move || { let t = std::time::Instant::now(); sesion.escrito(&datos, 0); fin.store(true, Relaxed); t.elapsed() });
    let mut peor = std::time::Duration::ZERO;
    while !termino.load(Relaxed) {
        let t = std::time::Instant::now();
        v.ahora();
        peor = peor.max(t.elapsed());
        std::thread::sleep(std::time::Duration::from_micros(200));
    }
    let todo = hilo.join().unwrap();
    assert!(peor < todo / 3, "la pantalla esperó {peor:?} de {todo:?}");
    assert!(!v.en_espera().is_empty());
    // Al cerrarlo no queda nada
    v.activar(false);
    assert!(v.en_espera().is_empty() && v.cuentas().is_none());
}
