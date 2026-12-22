//! Crossfade (0.23.0): lo que suena se compara muestra por muestra con A·salida + B·entrada, y
//! fuera del fundido tiene que ser exactamente la pista sola.

use super::*;
use crate::sesion::CRUCE_MAXIMO_MS;

const FS: usize = 48_000;

/// Sesión sin remuestreo con el crossfade de Ajustes en `ms`
fn con_cruce(ms: u32) -> Arc<Sesion> {
    let s = sin_remuestreo();
    s.crossfade_ms.store(ms, Relaxed);
    s
}

/// Fuente que pide entrar con `ms` de crossfade
pub(super) fn entra(token: u64, bytes: Vec<u8>, ext: &str, ms: u32) -> Fuente {
    let mut f = fuente(token, bytes, ext);
    f.ganancia = Some(serde_json::from_value(serde_json::json!({"modo": "APAGADO", "crossfade_ms": ms})).unwrap());
    f
}

/// Prepara la siguiente ANTES de arrancar: así el fundido siempre empieza donde toca (la salida
/// simulada va mucho más rápido que el tiempo real)
pub(super) fn arrancar_con_lista(s: &Arc<Sesion>, a: Fuente, b: Fuente) -> (Registro, JoinHandle<()>) {
    s.preparar_siguiente(b);
    esperar(|| s.foto()["siguiente"]["estado"] == "LISTA", "la siguiente lista");
    arrancar(s, a, Some(48_000))
}

fn a_f64(v: &[i32]) -> Vec<f64> { v.iter().map(|&x| x as f64 / 2f64.powi(31)).collect() }

pub(super) fn sonado(reg: &Registro) -> Vec<i32> { reg.lock().unwrap()[0].consumido.clone() }

/// A y B con potencia constante, empezando en el frame `inicio` de A, durante `largo`
fn mezcla_esperada(a: &[f64], b: &[f64], inicio: usize, largo: usize) -> Vec<f64> {
    (0..largo).flat_map(|i| {
        let t = i as f64 / largo as f64 * std::f64::consts::FRAC_PI_2;
        let en = |v: &[f64], k: usize| v.get(k).copied().unwrap_or(0.0);
        [0, 1].map(|c| en(a, (inicio + i) * 2 + c) * t.cos() + en(b, i * 2 + c) * t.sin())
    }).collect()
}

/// Lo que sonó debe ser A hasta `inicio`, la mezcla y B desde donde termina
fn comprobar(sono: &[i32], a: &[i32], b: &[i32], inicio: usize, largo: usize) {
    comparar(&sono[..inicio * 2], &a[..inicio * 2], "A antes del fundido");
    let esperado = mezcla_esperada(&a_f64(a), &a_f64(b), inicio, largo);
    let mezcla = a_f64(&sono[inicio * 2..(inicio + largo) * 2]);
    let peor = mezcla.iter().zip(&esperado).map(|(x, y)| (x - y).abs()).fold(0.0, f64::max);
    assert!(peor < 1e-8, "la mezcla difiere en {peor}");
    comparar(&sono[(inicio + largo) * 2..], &b[largo * 2..], "B después del fundido");
}

fn cuadra(s: &Sesion) {
    let c = s.foto()["metricas"]["cierre"].clone();
    assert_eq!(c["cuadra_bufer"], true, "{c}");
    assert_eq!(c["cuadra_decodificacion"], true, "{c}");
    assert_eq!(subdesbordamientos(s), 0);
}

pub(super) fn evento_de(s: &Sesion, codigo: &str, token: u64) -> serde_json::Value {
    registro().de_sesion(s.id).iter().rev().filter(|e| e.codigo == codigo).filter_map(|e| e.datos.clone())
        .find(|d| d["token"] == token).unwrap_or_else(|| panic!("sin {codigo} de {token}"))
}

#[test]
fn automatico_suma_las_dos_y_fuera_del_fundido_no_toca_nada() {
    let (a, b) = (wav(48_000, 144_000, 1, None), wav(48_000, 120_000, 9_000, None));
    let s = con_cruce(1000);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, a.clone(), "wav"), entra(2, b.clone(), "wav", 1000));
    esperar_fin(&s, h);
    let sono = sonado(&reg);
    assert_eq!(sono.len() / 2, 144_000 + 120_000 - FS, "una canción entra {FS} frames antes de que acabe la otra");
    comprobar(&sono, &decodificado(&a, "wav"), &decodificado(&b, "wav"), 144_000 - FS, FS);
    assert_eq!(reg.lock().unwrap().len(), 1, "la misma salida");
    cuadra(&s);
    let t = evento_de(&s, "TRANSICION_COMPLETADA", 2);
    assert_eq!((t["tipo"].as_str(), t["crossfade"]["ms"].as_u64()), (Some("CROSSFADE"), Some(1000)));
    assert_eq!(s.posicion_ms(), 2500, "B cuenta desde que empieza a entrar");
    assert_eq!(s.informe().bit_perfecta, Some(false));
    assert!(s.foto()["conversiones"].to_string().contains("Crossfade de 1.0 s"));
    // El limitador era de la mezcla: ya no está
    assert_eq!(s.metricas.muestras_limitadas.load(Relaxed), 0);
}

#[test]
fn con_curva_lineal() {
    let (a, b) = (wav(48_000, 96_000, 1, None), wav(48_000, 96_000, 9_000, None));
    let s = con_cruce(1000);
    s.crossfade_lineal.store(true, Relaxed);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, a.clone(), "wav"), entra(2, b.clone(), "wav", 1000));
    esperar_fin(&s, h);
    let (sono, a, b) = (a_f64(&sonado(&reg)), a_f64(&decodificado(&a, "wav")), a_f64(&decodificado(&b, "wav")));
    for i in (0..FS).step_by(37) {
        let t = i as f64 / FS as f64;
        let x = a[(48_000 + i) * 2] * (1.0 - t) + b[i * 2] * t;
        assert!((sono[(48_000 + i) * 2] - x).abs() < 1e-8, "frame {i}");
    }
}

/// En cero (o sin pedirlo para esa pista) es el gapless de siempre
#[test]
fn en_cero_es_gapless() {
    let (a, b) = (wav(48_000, 96_000, 1, None), wav(48_000, 60_000, 9_000, None));
    let s = con_cruce(6000);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, a.clone(), "wav"), entra(2, b.clone(), "wav", 0));
    esperar_fin(&s, h);
    comparar(&sonado(&reg), &[decodificado(&a, "wav"), decodificado(&b, "wav")].concat(), "gapless");
    assert_eq!(evento_de(&s, "TRANSICION_COMPLETADA", 2)["tipo"], "GAPLESS");
    cuadra(&s);
}

/// Más segundos que canción: como mucho la mitad de la más corta; y con casi nada, gapless
#[test]
fn canciones_cortas() {
    let (a, b) = (wav(48_000, 96_000, 1, None), wav(48_000, 72_000, 9_000, None));
    let s = con_cruce(CRUCE_MAXIMO_MS);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, a.clone(), "wav"), entra(2, b.clone(), "wav", CRUCE_MAXIMO_MS));
    esperar_fin(&s, h);
    comprobar(&sonado(&reg), &decodificado(&a, "wav"), &decodificado(&b, "wav"), 96_000 - 36_000, 36_000);
    cuadra(&s);

    let corta = wav(48_000, 40_000, 9_000, None);
    let s = con_cruce(2000);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, a.clone(), "wav"), entra(2, corta.clone(), "wav", 2000));
    esperar_fin(&s, h);
    comparar(&sonado(&reg), &[decodificado(&a, "wav"), decodificado(&corta, "wav")].concat(), "menos de medio segundo de fundido");
}

/// Tres seguidas, dos fundidos
#[test]
fn encadenadas() {
    let p: Vec<Vec<u8>> = [(120_000, 1), (120_000, 7_000), (100_000, 13_000)].iter().map(|&(n, k)| wav(48_000, n, k, None)).collect();
    let s = con_cruce(1000);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, p[0].clone(), "wav"), entra(2, p[1].clone(), "wav", 1000));
    esperar(|| s.token_actual.load(Relaxed) == 2, "que se oiga B");
    s.preparar_siguiente(entra(3, p[2].clone(), "wav", 1000));
    esperar_fin(&s, h);
    let d: Vec<Vec<i32>> = p.iter().map(|x| decodificado(x, "wav")).collect();
    let sono = sonado(&reg);
    comprobar(&sono[..(72_000 + 72_000) * 2], &d[0], &d[1][..72_000 * 2 + 72_000 * 2 - 72_000 * 2], 72_000, FS);
    comprobar(&sono[72_000 * 2..], &d[1].iter().enumerate().map(|(i, &x)| if i < FS * 2 { sono[72_000 * 2 + i] } else { x }).collect::<Vec<_>>(), &d[2], 72_000, FS);
    cuadra(&s);
}

/// Cada una con su remuestreo (44.1 y 96 → 48 kHz): la nueva suena igual que sola
#[test]
fn entre_frecuencias_distintas_con_remuestreo() {
    let (a, b) = (wav(44_100, 110_250, 1, None), wav(96_000, 240_000, 9_000, None));
    let s = Sesion::nueva(Backend::AAudio, SOXR);
    s.crossfade_ms.store(1000, Relaxed);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, a.clone(), "wav"), entra(2, b.clone(), "wav", 1000));
    esperar_fin(&s, h);
    let (ra, rb) = (remuestreado(&decodificado_f64(&a, "wav"), SOXR, 44_100, 48_000), remuestreado(&decodificado_f64(&b, "wav"), SOXR, 96_000, 48_000));
    let sono = sonado(&reg);
    assert_eq!(sono.len() / 2, 120_000 + 120_000 - FS);
    let cerca = |x: &[i32], y: &[i32], que: &str| {
        let peor = x.iter().zip(y).map(|(a, b)| (*a as i64 - *b as i64).abs()).max().unwrap();
        assert!(peor <= 2, "{que}: {peor}");
    };
    cerca(&sono[..72_000 * 2], &ra[..72_000 * 2], "A");
    cerca(&sono[120_000 * 2..], &rb[FS * 2..], "B sola");
    let esperado = mezcla_esperada(&a_f64(&ra), &a_f64(&rb), 72_000, FS);
    let peor = a_f64(&sono[72_000 * 2..120_000 * 2]).iter().zip(&esperado).map(|(x, y)| (x - y).abs()).fold(0.0, f64::max);
    assert!(peor < 1e-8, "{peor}");
    cuadra(&s);
    let r = &s.foto()["metricas"]["remuestreo"];
    assert!(r["desviacion_frames"].as_i64().unwrap().abs() <= 100, "{r}");
}

/// La suma de dos fuertes pasa de 0 dBFS: la frena el limitador, no se recorta
#[test]
fn dos_fuertes_no_saturan() {
    let (a, b) = (wav_fuerte(48_000, 96_000), wav_fuerte(48_000, 96_000));
    let s = con_cruce(1000);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, a, "wav"), entra(2, b.clone(), "wav", 1000));
    esperar_fin(&s, h);
    let sono = sonado(&reg);
    assert!(s.metricas.muestras_limitadas.load(Relaxed) > 0, "la misma señal sumada pasa de 0 dBFS");
    let pico = a_f64(&sono[48_000 * 2..96_000 * 2]).iter().fold(0f64, |m, x| m.max(x.abs()));
    assert!(pico < 1.0, "{pico}");
    // Ya sola (y con el limitador fuera) vuelve a ser la del archivo
    let d = decodificado(&b, "wav");
    comparar(&sono[96_000 * 2 + 9_600..], &d[FS * 2 + 9_600..], "B sola");
}

/// A 16 bits: dither solo mientras se mezcla
#[test]
fn a_16_bits_el_dither_es_solo_de_la_mezcla() {
    let (a, b) = (wav(48_000, 96_000, 1, None), wav(48_000, 96_000, 9_000, None));
    let s = con_plan(plan_16());
    s.crossfade_ms.store(1000, Relaxed);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, a.clone(), "wav"), entra(2, b.clone(), "wav", 1000));
    esperar_fin(&s, h);
    let (sono, a, b) = (sonado(&reg), decodificado(&a, "wav"), decodificado(&b, "wav"));
    comparar(&sono[..48_000 * 2], &a[..48_000 * 2], "A, 16 bits exactos");
    // El primer trozo sin mezcla aún lleva lo que quedaba en el limitador
    comparar(&sono[(96_000 + 4_096) * 2..], &b[(48_000 + 4_096) * 2..], "B, 16 bits exactos");
    let pasos = sono[48_000 * 2..96_000 * 2].iter().filter(|x| **x & 0xffff != 0).count();
    assert_eq!(pasos, 0, "la mezcla también va en 16 bits");
}

/// Cada una con su EQ: la nueva, ya sola, suena igual que si se hubiera tocado sola con el suyo
#[test]
fn cada_pista_con_su_ecualizador_y_su_ganancia() {
    let (a, b) = (wav(48_000, 96_000, 1, None), wav(48_000, 120_000, 9_000, None));
    let eq: serde_json::Value = serde_json::from_str(EQ_CORTE_MEDIOS).unwrap();
    let pedir = |eq: serde_json::Value, ms: u32| -> Option<PeticionGanancia> { Some(serde_json::from_value(serde_json::json!({"modo": "APAGADO", "eq": eq, "crossfade_ms": ms})).unwrap()) };
    let sola = {
        let s = con_cruce(0);
        let mut f = fuente(2, b.clone(), "wav");
        f.ganancia = pedir(eq.clone(), 0);
        let (reg, h) = arrancar(&s, f, Some(48_000));
        esperar_fin(&s, h);
        sonado(&reg)
    };
    let s = con_cruce(1000);
    let mut fa = fuente(1, a.clone(), "wav");
    fa.ganancia = pedir(serde_json::Value::Null, 0);
    let mut fb = fuente(2, b, "wav");
    fb.ganancia = pedir(eq, 1000);
    let (reg, h) = arrancar_con_lista(&s, fa, fb);
    esperar_fin(&s, h);
    let sono = sonado(&reg);
    comparar(&sono[..48_000 * 2], &decodificado(&a, "wav")[..48_000 * 2], "A sin EQ");
    let peor = sono[96_000 * 2..].iter().zip(&sola[48_000 * 2..]).map(|(x, y)| (*x as i64 - *y as i64).abs()).max().unwrap();
    assert!(peor <= 1, "B con su EQ: {peor}");
    assert_eq!(s.foto()["ecualizador"]["pista_token"], 2);
}

// ---------- «Siguiente» y «anterior» ----------

#[test]
fn saltar_mezcla_ya_sin_esperar_al_bufer() {
    let (a, b) = (wav(48_000, 960_000, 1, None), wav(48_000, 144_000, 9_000, None));
    let s = con_cruce(1000);
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 120_000, "A sonando con el búfer lleno");
    s.preparar_siguiente(entra(2, b.clone(), "wav", 0));
    esperar(|| s.foto()["siguiente"]["estado"] == "LISTA", "B preparada");
    let pos = s.compartido.posicion_frames.load(Relaxed) as usize;
    assert!(s.saltar(2, 1000));
    esperar_fin(&s, h);
    let inicio = evento_de(&s, "TRANSICION_INICIADA", 2)["frontera_frames"].as_u64().unwrap() as usize;
    // La salida simulada va ~5 veces más rápido que el tiempo real
    assert!(inicio - pos < 24_000, "empieza {} frames después de pedirlo (en el búfer había 48 000)", inicio - pos);
    let sono = sonado(&reg);
    comprobar(&sono, &decodificado(&a, "wav"), &decodificado(&b, "wav"), inicio, FS);
    assert_eq!(sono.len() / 2, inicio + 144_000);
    assert!(s.metricas.frames_rehechos.load(Relaxed) > 0);
    assert_eq!(evento_de(&s, "TRANSICION_COMPLETADA", 2)["crossfade"]["salto"], true);
    cuadra(&s);
}

/// Con remuestreo el limitador ya iba: se rehace sin costura (la señal es un seno: un salto se nota)
#[test]
fn saltar_con_remuestreo_no_deja_costura() {
    let seno16 = |fs: u32, hz: f64, frames: usize| wav_24(fs, &seno(fs, hz, 0, frames));
    let (a, b) = (seno16(44_100, 220.0, 882_000), seno16(44_100, 330.0, 132_300));
    let s = Sesion::nueva(Backend::AAudio, SOXR);
    s.crossfade_ms.store(1000, Relaxed);
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 120_000, "A con el búfer lleno");
    s.preparar_siguiente(entra(2, b, "wav", 0));
    assert!(s.saltar(2, 1000), "aunque aún se prepare");
    esperar_fin(&s, h);
    let sono = sonado(&reg);
    let limpio = salto_maximo(&sono[..24_000]);
    let todo = salto_maximo(&sono[..sono.len() - 9_600]);
    assert!(todo < limpio * 2.5, "salto de {todo} contra {limpio} de un seno solo");
    cuadra(&s);
}

/// «Siguiente» otra vez a media mezcla: las tres suenan sin corte y queda la última
#[test]
fn saltar_otra_vez_durante_la_mezcla() {
    let tono = |hz: f64, frames: usize| wav_24(48_000, &seno(48_000, hz, 0, frames).iter().map(|x| x * 0.4).collect::<Vec<_>>());
    let c = tono(440.0, 192_000);
    let s = con_cruce(2000);
    let (reg, h) = arrancar(&s, fuente(1, tono(220.0, 960_000), "wav"), Some(48_000));
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 96_000, "A sonando");
    s.preparar_siguiente(entra(2, tono(330.0, 960_000), "wav", 0));
    assert!(s.saltar(2, 2000));
    esperar(|| s.token_actual.load(Relaxed) == 2, "que se oiga B");
    s.preparar_siguiente(entra(3, c.clone(), "wav", 0));
    assert!(s.saltar(3, 2000), "a media mezcla también");
    esperar_fin(&s, h);
    let sono = sonado(&reg);
    let en = |t: u64| evento_de(&s, "TRANSICION_INICIADA", t)["frontera_frames"].as_u64().unwrap() as usize;
    assert!(en(3) < en(2) + 96_000, "empezó antes de que acabara la primera");
    comparar(&sono[(en(3) + 96_000) * 2..], &decodificado(&c, "wav")[96_000 * 2..], "C sola");
    // El seno más agudo a 0.4 salta como mucho 0.4·2π·440/48000; tres a la vez, menos de 3 veces eso
    let maximo = 3.0 * 0.4 * std::f64::consts::TAU * 440.0 / 48_000.0;
    let salto = salto_maximo(&sono);
    assert!(salto < maximo, "{salto} contra {maximo}");
    assert_eq!(s.token_actual.load(Relaxed), 3);
    cuadra(&s);
}

/// Después de un salto la cuenta de frames sigue bien: el gapless que viene cae en su sitio
#[test]
fn tras_un_salto_el_gapless_sigue_exacto() {
    let (b, c) = (wav(48_000, 200_000, 9_000, None), wav(48_000, 96_000, 5, None));
    let s = con_cruce(1000);
    let (reg, h) = arrancar(&s, fuente(1, wav(48_000, 960_000, 1, None), "wav"), Some(48_000));
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 96_000, "A sonando");
    s.preparar_siguiente(entra(2, b.clone(), "wav", 0));
    assert!(s.saltar(2, 1000));
    esperar(|| s.token_actual.load(Relaxed) == 2, "que se oiga B");
    s.preparar_siguiente(entra(3, c.clone(), "wav", 0));
    esperar_fin(&s, h);
    let sono = sonado(&reg);
    let desde = |t: u64, codigo: &str| evento_de(&s, codigo, t)["frontera_frames"].as_u64().unwrap() as usize;
    let (en_b, en_c) = (desde(2, "TRANSICION_INICIADA"), desde(3, "TRANSICION_INICIADA"));
    assert_eq!(en_c - en_b, 200_000, "C empieza justo al acabar B");
    comparar(&sono[(en_b + FS) * 2..], &[&decodificado(&b, "wav")[FS * 2..], &decodificado(&c, "wav")].concat(), "B y C");
    assert_eq!(s.posicion_ms(), 2000);
    cuadra(&s);
}

/// Muchos «siguiente» seguidos en cualquier momento: nunca se cuelga, ni se corta, ni chasquea
#[test]
fn saltar_muchas_veces_seguidas() {
    let tono = |k: u64| wav_24(48_000, &seno(48_000, 200.0 + 20.0 * k as f64, 0, 480_000).iter().map(|x| x * 0.1).collect::<Vec<_>>());
    let s = con_cruce(3000);
    let (reg, h) = arrancar(&s, fuente(1, tono(0), "wav"), Some(48_000));
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 60_000, "A sonando");
    for k in 2..10u64 {
        s.preparar_siguiente(entra(k, tono(k), "wav", 0));
        assert!(s.saltar(k, 3000), "salto {k}");
        std::thread::sleep(Duration::from_millis([3, 20, 45, 90][k as usize % 4]));
        esperar(|| s.token_actual.load(Relaxed) == k, "que se oiga");
    }
    detener(&s, h);
    let sono = sonado(&reg);
    // Ocho tonos de hasta 380 Hz a 0.1 a la vez no saltan más que esto
    let maximo = 8.0 * 0.1 * std::f64::consts::TAU * 380.0 / 48_000.0;
    assert!(salto_maximo(&sono) < maximo, "{}", salto_maximo(&sono));
    assert_eq!(subdesbordamientos(&s), 0);
}

/// La que suena ya se leyó entera (cerca del final) y se toca «siguiente»
#[test]
fn saltar_con_la_pista_ya_decodificada() {
    let (a, b) = (wav(48_000, 60_000, 1, None), wav(48_000, 144_000, 9_000, None));
    let s = con_cruce(1000);
    s.compartido.pausa.store(true, Relaxed);
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar(|| s.compartido.listo.load(Relaxed), "A lista");
    pausar(&s, false);
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) >= 60_000, "A entera en el búfer");
    // (en pausa mientras se prepara: la salida simulada se acabaría la pista en 200 ms)
    pausar(&s, true);
    s.preparar_siguiente(entra(2, b.clone(), "wav", 0));
    s.saltar(2, 1000);
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) >= 90_000, "que entre B");
    pausar(&s, false);
    esperar_fin(&s, h);
    let sono = sonado(&reg);
    let t = evento_de(&s, "TRANSICION_COMPLETADA", 2);
    if t["tipo"] == "CROSSFADE" {
        let inicio = evento_de(&s, "TRANSICION_INICIADA", 2)["frontera_frames"].as_u64().unwrap() as usize;
        comprobar(&sono, &decodificado(&a, "wav"), &decodificado(&b, "wav"), inicio, FS);
    } else {
        comparar(&sono, &[decodificado(&a, "wav"), decodificado(&b, "wav")].concat(), "gapless: ya no quedaba nada que mezclar");
    }
    cuadra(&s);
}

/// «Seguir pista»: la otra pide otra frecuencia. Por ahora se corta con el fundido corto y se reabre
#[test]
fn saltar_a_otra_salida_la_reabre() {
    let (a, b) = (wav(48_000, 960_000, 1, None), wav(44_100, 88_200, 9_000, None));
    let s = con_cruce(2000);
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), None);
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 96_000, "A sonando");
    s.preparar_siguiente(entra(2, b.clone(), "wav", 0));
    assert!(s.saltar(2, 2000));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.iter().map(|x| x.frecuencia).collect::<Vec<_>>(), [48_000, 44_100]);
    comparar(&r[1].consumido, &decodificado(&b, "wav"), "B entera en su frecuencia");
    assert!(r[0].consumido.len() / 2 < 400_000, "A se cortó al saltar");
}

/// Lo que no se puede: otra pista, 0 ms, o lo que suena ya pasa a la siguiente (gapless)
#[test]
fn saltos_que_no_van() {
    let s = con_cruce(1000);
    let (_reg, h) = arrancar(&s, fuente(1, wav(48_000, 960_000, 1, None), "wav"), Some(48_000));
    esperar(|| s.compartido.listo.load(Relaxed), "A sonando");
    assert!(!s.saltar(2, 1000), "nadie preparó la 2");
    s.preparar_siguiente(entra(2, wav(48_000, 96_000, 5, None), "wav", 0));
    assert!(!s.saltar(3, 1000));
    assert!(!s.saltar(2, 0));
    assert!(s.saltar(2, 1000));
    s.cancelar_siguiente();
    // Cancelada antes de empezar, o ya mezclándose: en los dos casos sigue sonando sin colgarse
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 200_000, "sigue");
    detener(&s, h);
}

// ---------- Buscar, pausar, detener y archivos raros ----------

/// Lo que tiene que sonar con `buscadas` = (desde qué frame de salida, a qué frame de B): A sigue
/// saliendo como si nada; la posición vieja de B se apaga en 50 ms y la nueva sube desde cero en 2 s
/// sobre la curva de siempre
fn mezcla_con_busquedas(a: &[f64], b: &[f64], inicio: usize, largo: usize, buscadas: &[(usize, usize)], hasta: usize) -> Vec<f64> {
    const CORTO: usize = 2_400;
    let en = |v: &[f64], k: usize| v.get(k).copied().unwrap_or(0.0);
    let curva = |n: usize, desde: usize, largo: usize| (((n.saturating_sub(desde)) as f64 / largo as f64).min(1.0) * std::f64::consts::FRAC_PI_2).sin_cos();
    // Tramos de B: (frame de salida, frame de B)
    let mut tramos = vec![(inicio, 0)];
    for &b in buscadas {
        // Una búsqueda que no llegó a oírse (en pausa) la sustituye la siguiente
        while tramos.len() > 1 && tramos.last().is_some_and(|t| t.0 >= b.0) { tramos.pop(); }
        tramos.push(b);
    }
    (inicio..hasta).flat_map(|n| {
        let (sube, baja) = curva(n, inicio, largo);
        let baja = if n >= inicio + largo { 0.0 } else { baja };
        [0, 1].map(|c| {
            let mut x = en(a, n * 2 + c) * baja;
            for (k, &(desde, frame)) in tramos.iter().enumerate().filter(|(_, t)| t.0 <= n) {
                let entra = if k == 0 { 1.0 } else { curva(n, desde, 2 * FS).0.powi(2) };
                let sale = match tramos.get(k + 1) { Some(s) if n >= s.0 + CORTO => 0.0, Some(s) if n >= s.0 => curva(n, s.0, CORTO).1, _ => 1.0 };
                x += en(b, (frame + n - desde) * 2 + c) * sube * entra * sale;
            }
            x
        })
    }).collect()
}

/// Dónde cayó cada búsqueda hecha durante la mezcla: (frame de salida, frame de la pista)
fn buscadas(s: &Sesion) -> Vec<(usize, usize)> {
    registro().de_sesion(s.id).iter().filter(|e| e.codigo == "BUSQUEDA").filter_map(|e| e.datos.clone()).filter(|d| d["en_crossfade"] == true)
        .map(|d| (d["desde_frame"].as_u64().unwrap() as usize, d["ms"].as_u64().unwrap() as usize * FS / 1000)).collect()
}

/// Como `wav` pero sin pasar de 0.25: al buscar suenan tres a la vez y el limitador no debe entrar
fn suave(frames: usize, semilla: usize) -> Vec<u8> {
    wav_24(48_000, &(0..frames).map(|i| ((i * 37 + semilla) % 20_000 + 1_000) as f64 / 84_000.0).collect::<Vec<_>>())
}

fn iguales(sono: &[f64], esperado: &[f64], que: &str) {
    let (i, peor) = sono.iter().zip(esperado).map(|(x, y)| (x - y).abs()).enumerate().fold((0, 0.0), |m, x| if x.1 > m.1 { x } else { m });
    assert!(peor < 1e-8, "{que}: difiere en {peor} en el frame {}", i / 2);
}

/// Buscar durante el fundido no lo corta: A termina de bajar y B vuelve a entrar en la otra posición.
/// Muestra por muestra, así que ni un salto de volumen. También cuando la mezcla ya está escrita
/// entera pero aún se oye.
#[test]
fn buscar_durante_el_fundido_no_lo_corta() {
    let (a, b) = (suave(240_000, 1), suave(480_000, 9_000));
    let (da, db) = (decodificado(&a, "wav"), decodificado(&b, "wav"));
    // Al empezar a oírse, a la mitad y con todo el fundido ya en el búfer
    for espera in [0, 48_000, 80_000] {
        let s = con_cruce(2000);
        let (reg, h) = arrancar_con_lista(&s, fuente(1, a.clone(), "wav"), entra(2, b.clone(), "wav", 2000));
        esperar(|| s.compartido.posicion_frames.load(Relaxed) >= 144_000 + espera, "que se oiga el fundido");
        s.revisar_frontera();
        assert!(s.buscar(6_000), "la que se oye es B");
        esperar(|| !buscadas(&s).is_empty(), "que la atienda la mezcla");
        let ms = s.posicion_ms();
        assert!((5_900..6_400).contains(&ms), "la posición es la nueva: {ms}");
        esperar_fin(&s, h);
        let sono = sonado(&reg);
        let cayeron = buscadas(&s);
        let (desde, frame) = cayeron[0];
        assert_eq!(frame, 6 * FS);
        assert!(desde < 240_000, "aún dentro del fundido: {desde}");
        assert_eq!(sono.len() / 2, desde + 480_000 - frame, "nada se perdió ni sobró");
        comparar(&sono[..144_000 * 2], &da[..144_000 * 2], "A antes del fundido");
        iguales(&a_f64(&sono[144_000 * 2..]), &mezcla_con_busquedas(&a_f64(&da), &a_f64(&db), 144_000, 96_000, &cayeron, sono.len() / 2), "el fundido");
        assert_eq!(s.posicion_ms(), 10_000);
        assert_eq!(s.metricas.busquedas.load(Relaxed), 1);
        cuadra(&s);
    }
}

/// Tras buscar, B vuelve a entrar desde abajo y sube en 2 s, sin pasar nunca de su curva normal; otra
/// búsqueda empieza la subida de nuevo, y si A ya acabó B termina de subir igual. (A es silencio y B un
/// nivel constante: lo que suena ES la ganancia de B)
#[test]
fn tras_buscar_la_nueva_vuelve_a_subir_desde_abajo() {
    let nivel = |x: f64, frames: usize| wav_24(48_000, &vec![x; frames]);
    let (inicio, largo) = (240_000 - 96_000, 96_000);
    let normal = |n: usize| (((n - inicio) as f64 / largo as f64).min(1.0) * std::f64::consts::FRAC_PI_2).sin();
    // Una sola, con el fundido avanzado (a A le queda poco), y tres seguidas
    for (espera, busquedas) in [(60_000, vec![5_000u64]), (24_000, vec![3_000, 8_000, 1_000])] {
        let s = con_cruce(2000);
        let (reg, h) = arrancar_con_lista(&s, fuente(1, nivel(0.0, 240_000), "wav"), entra(2, nivel(0.25, 960_000), "wav", 2000));
        esperar(|| s.compartido.posicion_frames.load(Relaxed) >= (inicio + espera) as u64, "a medio fundido");
        for (k, ms) in busquedas.iter().enumerate() {
            s.revisar_frontera();
            assert!(s.buscar(*ms));
            esperar(|| buscadas(&s).len() == k + 1, "que la atienda la mezcla");
            let oirla = buscadas(&s)[k].0 as u64 + 7_200;
            esperar(|| s.compartido.posicion_frames.load(Relaxed) >= oirla, "que se oiga un poco");
        }
        esperar_fin(&s, h);
        let g: Vec<f64> = a_f64(&sonado(&reg)).chunks_exact(2).map(|f| f[0] / 0.25).collect();
        let cayeron = buscadas(&s);
        for n in inicio..cayeron[0].0 { assert!((g[n] - normal(n)).abs() < 1e-6, "antes de buscar no cambia nada: frame {n}"); }
        for n in inicio..g.len() - 10 { assert!(g[n] <= normal(n) + 1e-6, "nunca pasa de su curva: {} en el frame {n}, no más de {}", g[n], normal(n)); }
        for (k, &(desde, _)) in cayeron.iter().enumerate() {
            // Apagada la posición vieja, la nueva va muy baja; un cuarto de la subida después, aún baja
            assert!(g[desde + 2_400] < 0.01, "búsqueda {k}: empieza en {}", g[desde + 2_400]);
            let hasta = cayeron.get(k + 1).map_or(desde + 96_000, |c| c.0);
            assert!(g[desde + 2_400..hasta].windows(2).all(|w| w[1] >= w[0] - 1e-7), "búsqueda {k}: siempre sube");
        }
        let ultima = cayeron.last().unwrap().0;
        assert!(g[ultima + 24_000] < 0.16 && g[ultima + 48_000] < 0.51, "sube despacio: {} y {}", g[ultima + 24_000], g[ultima + 48_000]);
        assert!(ultima + 96_000 > 240_000, "A acaba antes que la subida de B");
        assert!((g[240_000] - 1.0).abs() > 0.05, "cuando A acaba, B aún va subiendo: {}", g[240_000]);
        for n in ultima + 96_000..g.len() - 10 { assert!((g[n] - 1.0).abs() < 1e-6, "y llega a su volumen"); }
        assert_eq!(subdesbordamientos(&s), 0);
    }
}

/// Arrastrar la barra: varias búsquedas seguidas en el mismo fundido
#[test]
fn varias_busquedas_en_el_mismo_fundido() {
    let (a, b) = (suave(432_000, 1), suave(480_000, 9_000));
    let s = con_cruce(4000);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, a.clone(), "wav"), entra(2, b.clone(), "wav", 4000));
    esperar(|| s.token_actual.load(Relaxed) == 2, "que se oiga B");
    for (k, ms) in [3_000, 7_000, 1_000].into_iter().enumerate() {
        assert!(s.buscar(ms));
        esperar(|| buscadas(&s).len() == k + 1, "que la atienda");
        // Más que el cruce corto entre posiciones
        let desde = buscadas(&s)[k].0 as u64 + 4_800;
        esperar(|| s.compartido.posicion_frames.load(Relaxed) >= desde, "que se oiga");
    }
    esperar_fin(&s, h);
    let (sono, cayeron) = (sonado(&reg), buscadas(&s));
    let (da, db) = (a_f64(&decodificado(&a, "wav")), a_f64(&decodificado(&b, "wav")));
    assert!(cayeron.iter().all(|c| c.0 < 432_000), "{cayeron:?}");
    iguales(&a_f64(&sono[240_000 * 2..]), &mezcla_con_busquedas(&da, &db, 240_000, 192_000, &cayeron, sono.len() / 2), "el fundido");
    assert_eq!(sono.len() / 2, cayeron[2].0 + 480_000 - FS);
    cuadra(&s);
}

/// Buscar en pausa durante el fundido, y dos veces: al reanudar sigue donde iba, desde la última
#[test]
fn buscar_en_pausa_durante_el_fundido() {
    let (a, b) = (suave(240_000, 1), suave(480_000, 9_000));
    let s = con_cruce(2000);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, a.clone(), "wav"), entra(2, b.clone(), "wav", 2000));
    esperar(|| s.compartido.posicion_frames.load(Relaxed) >= 170_000, "a medio fundido");
    pausar(&s, true);
    std::thread::sleep(Duration::from_millis(20));
    let parado = s.compartido.posicion_frames.load(Relaxed) as usize;
    for (k, ms) in [4_000, 6_000].into_iter().enumerate() {
        s.revisar_frontera();
        assert!(s.buscar(ms));
        esperar(|| buscadas(&s).len() == k + 1, "que la atienda en pausa");
    }
    std::thread::sleep(Duration::from_millis(50));
    assert_eq!(s.compartido.posicion_frames.load(Relaxed) as usize, parado, "sigue en pausa");
    pausar(&s, false);
    esperar_fin(&s, h);
    let (sono, cayeron) = (sonado(&reg), buscadas(&s));
    let (da, db) = (a_f64(&decodificado(&a, "wav")), a_f64(&decodificado(&b, "wav")));
    iguales(&a_f64(&sono[144_000 * 2..]), &mezcla_con_busquedas(&da, &db, 144_000, 96_000, &cayeron, sono.len() / 2), "el fundido");
    assert_eq!(s.posicion_ms(), 10_000);
    cuadra(&s);
}

/// «Siguiente» y arrastrar la barra enseguida: la nueva aún no se oye (o ni está lista) y entra desde
/// ahí, con todo su fundido
#[test]
fn buscar_en_la_que_aun_no_se_oye() {
    let (a, b) = (suave(960_000, 1), suave(480_000, 9_000));
    let s = con_cruce(2000);
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 96_000, "A sonando");
    s.preparar_siguiente(entra(2, b.clone(), "wav", 0));
    assert!(s.saltar(2, 2000));
    assert!(s.buscar_en(2, 5_000), "aunque aún no se oiga");
    assert!(!s.buscar_en(9, 5_000), "esa no es de aquí");
    esperar(|| s.token_actual.load(Relaxed) == 2, "que se oiga B");
    esperar(|| s.posicion_ms() >= 4_900, "en su posición");
    assert!(s.posicion_ms() < 7_000);
    esperar_fin(&s, h);
    let (sono, cayeron) = (sonado(&reg), buscadas(&s));
    let inicio = evento_de(&s, "TRANSICION_INICIADA", 2)["frontera_frames"].as_u64().unwrap() as usize;
    let (da, db) = (a_f64(&decodificado(&a, "wav")), a_f64(&decodificado(&b, "wav")));
    iguales(&a_f64(&sono[inicio * 2..]), &mezcla_con_busquedas(&da, &db, inicio, 96_000, &cayeron, sono.len() / 2), "el fundido");
    assert_eq!(s.posicion_ms(), 10_000);
    cuadra(&s);
}

/// Con remuestreo y ecualizador por medio, y buscando más allá del final
#[test]
fn buscar_en_el_fundido_con_remuestreo_y_al_final() {
    let tono = |hz: f64, frames: usize| wav_24(44_100, &seno(44_100, hz, 0, frames).iter().map(|x| x * 0.4).collect::<Vec<_>>());
    for ms in [3_000, 60_000] {
        let s = Sesion::nueva(Backend::AAudio, SOXR);
        s.crossfade_ms.store(2000, Relaxed);
        let mut fb = entra(2, tono(330.0, 441_000), "wav", 2000);
        fb.ganancia = Some(serde_json::from_value(serde_json::json!({"modo": "APAGADO", "crossfade_ms": 2000, "eq": serde_json::from_str::<serde_json::Value>(EQ_CORTE_MEDIOS).unwrap()})).unwrap());
        let (reg, h) = arrancar_con_lista(&s, fuente(1, tono(220.0, 220_500), "wav"), fb);
        esperar(|| s.compartido.posicion_frames.load(Relaxed) >= 170_000, "a medio fundido");
        s.revisar_frontera();
        assert!(s.buscar(ms));
        esperar_fin(&s, h);
        let sono = sonado(&reg);
        // Tres senos a la vez a 0.4 (el más agudo de 330 Hz) no saltan más que esto
        let salto = salto_maximo(&sono);
let esperados = if ms == 3_000 { buscadas(&s)[0].0 + 480_000 - 3 * FS } else { 240_000 };
        assert!((sono.len() / 2).abs_diff(esperados) <= 960, "búsqueda a {ms}: {} frames, no {esperados}", sono.len() / 2);
        assert!(salto < 3.0 * 0.4 * std::f64::consts::TAU * 330.0 / 48_000.0, "búsqueda a {ms}: {salto}");
        assert_eq!(s.estado(), EstadoPipeline::Completado);
        cuadra(&s);
    }
}

#[test]
fn pausar_durante_la_mezcla_no_cambia_nada() {
    let (a, b) = (wav(48_000, 144_000, 1, None), wav(48_000, 144_000, 9_000, None));
    let s = con_cruce(2000);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, a.clone(), "wav"), entra(2, b.clone(), "wav", 1500));
    esperar(|| s.token_actual.load(Relaxed) == 2, "que empiece a oírse B");
    pausar(&s, true);
    std::thread::sleep(Duration::from_millis(60));
    pausar(&s, false);
    esperar_fin(&s, h);
    comprobar(&sonado(&reg), &decodificado(&a, "wav"), &decodificado(&b, "wav"), 72_000, 72_000);
    cuadra(&s);
}

#[test]
fn detener_durante_la_mezcla() {
    let s = con_cruce(3000);
    let (_reg, h) = arrancar_con_lista(&s, fuente(1, wav(48_000, 288_000, 1, None), "wav"), entra(2, wav(48_000, 480_000, 5, None), "wav", 3000));
    esperar(|| s.token_decodificando.load(Relaxed) == 2, "mezclando");
    let t = Instant::now();
    detener(&s, h);
    assert!(t.elapsed() < Duration::from_secs(1));
}

/// A dice durar más de lo que trae: se acaba antes de su fundido y pasa a gapless, con su aviso
#[test]
fn si_la_que_sale_esta_cortada_se_avisa_y_sigue() {
    let (a, b) = (wav(48_000, 100_000, 1, Some(300_000)), wav(48_000, 96_000, 9_000, None));
    let s = con_cruce(1000);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, a.clone(), "wav"), entra(2, b.clone(), "wav", 1000));
    esperar_fin(&s, h);
    comparar(&sonado(&reg), &[decodificado(&a, "wav"), decodificado(&b, "wav")].concat(), "gapless");
    assert!(codigos(&s).contains(&"ARCHIVO_INCOMPLETO"));
    // Cortada dentro del fundido: B termina de entrar sola
    let a = wav(48_000, 130_000, 1, Some(144_000));
    let s = con_cruce(1000);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, a.clone(), "wav"), entra(2, b.clone(), "wav", 1000));
    esperar_fin(&s, h);
    comprobar(&sonado(&reg), &decodificado(&a, "wav"), &decodificado(&b, "wav"), 96_000, FS);
    assert!(codigos(&s).contains(&"ARCHIVO_INCOMPLETO"));
    assert_eq!(s.estado(), EstadoPipeline::Completado);
}

/// Un MP3 sin Xing solo estima su duración: no se sabe cuándo acaba, así que va gapless. La de los
/// demás tiene que cuadrar con lo que se entrega (con el retardo y el relleno del codificador fuera)
#[test]
fn solo_con_duracion_fiable() {
    let abrir = |n: &str| {
        let ext = n.rsplit('.').next().unwrap();
        let datos = std::fs::read(std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/formatos").join(n)).unwrap();
        let f = fuente(0, datos.clone(), ext);
        (decodificador::abrir(f.lector, ext).unwrap(), decodificado_f64(&datos, ext).len() / 2)
    };
    assert_eq!(abrir("vbr_sin_xing_fuerte.mp3").0.frames_totales(), None, "solo es una estimación");
    assert_eq!(abrir("opus_sin_cues.webm").0.frames_totales(), None);
    for n in ["flac24.flac", "aac_lc.m4a", "alac16.m4a", "opus.opus", "vorbis.ogg", "ape16.ape", "wavpack16.wv", "flac10s_mkvmerge.mka", "opus_mkvmerge.webm"] {
        let (a, entregados) = abrir(n);
        let dice = a.frames_totales().unwrap_or_else(|| panic!("{n} dice cuánto dura"));
        let f = a.info.frecuencia.unwrap() as u64;
        assert!(dice.abs_diff(entregados as u64) * 1000 / f <= 20, "{n}: dice {dice} y entrega {entregados}");
    }
}

/// DSD, WavPack y APE también se mezclan
#[test]
fn dsd_wavpack_y_ape() {
    let leer = |n: &str| std::fs::read(std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("pruebas/formatos").join(n)).unwrap();
    let f = 2_822_400;
    let dsf = crate::dsd::pruebas::dsf(f, &crate::dsd::pruebas::senal(f, 1.5, [1_000.0, 1_000.0], 0.4));
    let s = con_plan(plan_mezclador());
    s.crossfade_ms.store(500, Relaxed);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, dsf, "dsf"), entra(2, leer("wavpack16.wv"), "wv", 500));
    esperar(|| s.token_decodificando.load(Relaxed) == 2, "que entre la 2");
    s.preparar_siguiente(entra(3, leer("ape16.ape"), "ape", 500));
    esperar_fin(&s, h);
    let frames = sonado(&reg).len() / 2;
    assert!(frames.abs_diff(72_000 + 48_000 + 48_000 - 2 * 24_000) <= 8, "{frames}");
    assert_eq!((s.token_actual.load(Relaxed), s.estado()), (3, EstadoPipeline::Completado));
    // Sin optimizar (cargo test), convertir DSD no alcanza a la salida simulada, que va a 5 veces el
    // tiempo real: tampoco sola. Los cortes solo se miran con el motor optimizado
    if cfg!(debug_assertions) {
        let c = s.foto()["metricas"]["cierre"].clone();
        assert_eq!((&c["cuadra_bufer"], &c["cuadra_decodificacion"]), (&true.into(), &true.into()), "{c}");
    } else {
        cuadra(&s);
    }
}

/// 0.24.0: buscar en un ms enorme durante el fundido es ir al final de la que entra
#[test]
fn buscar_un_ms_enorme_durante_el_fundido() {
    for ms in [u64::MAX / 2, u64::MAX / 48_000] {
        let s = con_cruce(4_000);
        let (_, h) = arrancar_con_lista(&s, fuente(1, suave(FS * 6, 1), "wav"), entra(2, suave(FS * 8, 2), "wav", 2_000));
        esperar(|| s.foto()["pista_actual"] == 2, "entra la nueva");
        s.buscar_en(2, ms);
        esperar_fin(&s, h);
        assert_eq!(s.estado(), EstadoPipeline::Completado);
        assert!(s.errores_pistas.lock().unwrap().is_empty());
    }
}

/// 0.24.0: si la que entra está cortada y se acaba dentro del fundido, su posición se queda en su final:
/// el silencio que completa la mezcla no es suyo. Con velocidad, igual
#[test]
fn la_posicion_no_pasa_del_final_de_una_cortada() {
    for velocidad in [1.0, 1.5, 0.75] {
        let s = con_cruce(1000);
        s.fijar_tempo(crate::tempo::Ajuste { velocidad, ..Default::default() });
        // Declara 200 000 frames y trae 30 000: 625 ms
        let b = wav(48_000, 30_000, 9_000, Some(200_000));
        let (_, h) = arrancar_con_lista(&s, fuente(1, wav(48_000, 144_000, 1, None), "wav"), entra(2, b, "wav", 1000));
        let mut mayor = 0;
        while !s.estado().es_final() {
            s.revisar_frontera();
            if s.token_actual.load(Relaxed) == 2 { mayor = mayor.max(s.posicion_ms()); }
            std::thread::sleep(Duration::from_millis(1));
        }
        esperar_fin(&s, h);
        s.revisar_frontera();
        assert_eq!(s.token_actual.load(Relaxed), 2);
        let final_ = s.posicion_ms();
        assert!(mayor <= 625 && (620..=625).contains(&final_), "a {velocidad}×: llega a {mayor} ms y termina en {final_}");
        assert_eq!(s.errores_pistas.lock().unwrap().iter().map(|e| (e.token, e.codigo)).collect::<Vec<_>>(), [(2, "ARCHIVO_INCOMPLETO")]);
    }
}

/// 0.24.0: si truena el hilo de la que entra, su pista termina con error y la cadena sigue con la
/// siguiente. Antes la sesión se quedaba esperándolo, o se daba por detenida
#[test]
fn un_panico_en_la_que_entra_es_un_error_de_su_pista() {
    // Al empezar, y con audio suyo ya sonando; en el fundido automático y con una búsqueda después
    for (vueltas, buscar) in [(0, false), (3, false), (3, true)] {
        let s = con_cruce(1000);
        *s.voz_que_truena.lock().unwrap() = Some((2, vueltas));
        let c = wav(48_000, 48_000, 30_000, None);
        let (reg, h) = arrancar_con_lista(&s, fuente(1, wav(48_000, 144_000, 1, None), "wav"), entra(2, suave(FS * 8, 2), "wav", 1000));
        esperar(|| s.token_decodificando.load(Relaxed) == 2, "que empiece el fundido");
        if buscar { s.buscar_en(2, 4_000); }
        s.preparar_siguiente(fuente(3, c.clone(), "wav"));
        esperar_fin(&s, h);
        s.revisar_frontera();
        assert_eq!((s.estado(), s.token_actual.load(Relaxed)), (EstadoPipeline::Completado, 3), "vueltas {vueltas}, buscar {buscar}");
        assert_eq!(s.errores_pistas.lock().unwrap().iter().map(|e| (e.token, e.codigo)).collect::<Vec<_>>(), [(2, "ERROR_DECODIFICADOR")]);
        let (sono, c) = (sonado(&reg), decodificado(&c, "wav"));
        comparar(&sono[sono.len() - c.len()..], &c, "la siguiente suena entera");
    }
}

/// 0.24.0: si truena el hilo de la que sale, se avisa y la que entra sigue como si nada
#[test]
fn un_panico_en_la_que_sale_no_corta_a_la_que_entra() {
    let s = con_cruce(1000);
    *s.voz_que_truena.lock().unwrap() = Some((1, 0));
    let b = wav(48_000, 144_000, 9_000, None);
    let (reg, h) = arrancar_con_lista(&s, fuente(1, wav(48_000, 480_000, 1, None), "wav"), entra(2, b.clone(), "wav", 1000));
    esperar_fin(&s, h);
    s.revisar_frontera();
    assert_eq!((s.estado(), s.token_actual.load(Relaxed)), (EstadoPipeline::Completado, 2));
    assert!(s.errores_pistas.lock().unwrap().is_empty());
    let (sono, b) = (sonado(&reg), decodificado(&b, "wav"));
    comparar(&sono[sono.len() - 96_000 * 2..], &b[48_000 * 2..], "la que entra, tras el fundido");
}

/// 0.24.0: buscar en la que entra cuando decodificar la posición nueva tarda (un bloque de APE: ~1 s). La
/// vieja sigue hasta que la nueva está lista, y el cambio cae en su frame. Antes el cambio llegaba tarde lo
/// que tardara en decodificarse (aquí ~32 000 frames), de golpe
#[test]
fn buscar_en_una_lenta_durante_el_fundido_llega_a_tiempo() {
    for en_pausa in [false, true] {
        let s = con_cruce(4_000);
        // Bloques de 4 s que tardan 150 ms: 750 ms de audio, con la salida simulada a 5 veces el tiempo real
        let b = crate::propios::pruebas::archivo_lento(48_000, 192_000, 5, 150);
        let (_, h) = arrancar_con_lista(&s, fuente(1, suave(240_000, 1), "wav"), entra(2, b, "prueba", 2_000));
        esperar(|| s.compartido.posicion_frames.load(Relaxed) >= 144_000, "que se oiga el fundido");
        s.revisar_frontera();
        if en_pausa { pausar(&s, true); }
        // Dos seguidas: vale la última
        assert!(s.buscar(6_000));
        std::thread::sleep(Duration::from_millis(20));
        assert!(s.buscar(9_000));
        esperar(|| !buscadas(&s).is_empty(), "que la atienda la mezcla");
        if en_pausa { pausar(&s, false); }
        esperar(|| s.compartido.corte_frames.load(Relaxed) == 0, "que se oiga la nueva");
        let tarde = s.metricas.corte_tarde_max.load(Relaxed);
        assert!(tarde < 12_000, "tarde {tarde} frames (en pausa: {en_pausa})");
        assert_eq!(buscadas(&s).last().unwrap().1, 9 * FS);
        esperar_fin(&s, h);
        assert_eq!((s.estado(), s.posicion_ms()), (EstadoPipeline::Completado, 20_000));
        cuadra(&s);
    }
}
