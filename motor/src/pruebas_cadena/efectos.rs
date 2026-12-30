//! Los efectos y el fundido de la pausa en la cadena completa (0.42.0)

use super::*;
use crate::efectos::{Ajuste, Compresor, Efectos, Sala};

fn con(s: Arc<Sesion>, a: Ajuste) -> Arc<Sesion> {
    s.efectos.store(a.empacar(), Relaxed);
    s
}

fn todo() -> Ajuste { Ajuste { balance: 40, mono: false, compresor: Compresor::Medio, ancho: 60, sala: Sala::Sala, reverberacion: 40, extra: 60 } }

fn tono(frames: u32, hz: f64) -> Vec<u8> {
    let mut v = wav(48_000, frames, 0, None);
    for (i, f) in v[44..].chunks_exact_mut(4).enumerate() {
        let x = 0.3 * (std::f64::consts::TAU * hz * i as f64 / 48_000.0).sin();
        f[..2].copy_from_slice(&((x * 32_767.0).round() as i16).to_le_bytes());
        f[2..].copy_from_slice(&((x * 16_000.0).round() as i16).to_le_bytes());
    }
    v
}

fn partes(x: &[i32]) -> Vec<f64> { x.iter().map(|v| *v as f64 / 2f64.powi(31)).collect() }
fn rms(x: &[f64]) -> f64 { (x.iter().map(|v| v * v).sum::<f64>() / x.len() as f64).sqrt() }

/// Dos pistas seguidas salen como si fueran una: la cola de la reverberación y la ganancia del compresor cruzan la frontera
#[test]
fn siguen_sin_cortes_entre_pistas() {
    let (a, b) = (tono(60_000, 300.0), tono(50_000, 300.0));
    let mut junto = [decodificado_f64(&a, "wav"), decodificado_f64(&b, "wav")].concat();
    Efectos::nuevo(48_000).procesar(todo(), &mut junto);
    // El limitador va detrás, y aquí no tiene nada que hacer
    assert!(junto.iter().all(|x| x.abs() < 0.9));

    let s = con(sin_remuestreo(), todo());
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    let r = reg.lock().unwrap();
    assert_eq!(r.len(), 1, "no reabre la salida");
    comparar(&r[0].consumido, &a_enteros(&junto), "A+B con efectos");
    let f = s.foto();
    let dice = "compresor medio, sonido más abierto 60 %, reverberación de sala 40 %, balance 40 % a la derecha";
    assert!(f["dsp"]["modulos"].to_string().contains(dice), "{}", f["dsp"]);
    assert_eq!(f["conversiones"].to_string().matches("Efectos en f64").count(), 1, "{}", f["conversiones"]);
    assert_eq!(serde_json::to_value(s.informe()).unwrap()["bit_perfecta"], false);
    let cambios = f["cadena"].to_string();
    assert!(cambios.contains("EFECTOS") && !cambios.contains("ECUALIZADOR"), "{cambios}");
}

/// «Siguiente» con crossfade vuelve a mezclar lo ya escrito: los efectos retroceden también, o habría un escalón
#[test]
fn saltar_con_crossfade_no_deja_costura() {
    let s = con(sin_remuestreo(), Ajuste { sala: Sala::Catedral, reverberacion: 100, ..todo() });
    s.crossfade_ms.store(1000, Relaxed);
    let (reg, h) = arrancar(&s, fuente(1, tono(480_000, 200.0), "wav"), Some(48_000));
    esperar(|| s.metricas.frames_escritos_bufer.load(Relaxed) > 170_000, "A con el búfer lleno");
    s.preparar_siguiente(cruce::entra(2, tono(240_000, 200.0), "wav", 0));
    esperar(|| s.foto()["siguiente"]["estado"] == "LISTA", "B preparada");
    assert!(s.saltar(2, 1000));
    esperar_fin(&s, h);
    assert!(s.metricas.frames_rehechos.load(Relaxed) > 0, "se volvió a mezclar");
    let sono = cruce::sonado(&reg);
    let normal = mayor_salto(&sono[96_000..240_000]);
    let salto = mayor_salto(&sono[96_000..]);
    assert!(salto < normal * 1.6, "escalón de {salto}, contra {normal}");
}

/// Encenderlos y apagarlos mientras suena: después vuelve a ser la pista exacta
#[test]
fn se_apagan_y_vuelve_a_ser_exacta() {
    let a = tono(480_000, 100.0);
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, fuente(1, a.clone(), "wav"), Some(48_000));
    esperar(|| s.compartido.posicion_frames.load(Relaxed) > 40_000, "que empiece");
    con(s.clone(), todo());
    esperar(|| s.compartido.posicion_frames.load(Relaxed) > 160_000, "con efectos");
    s.efectos.store(0, Relaxed);
    esperar_fin(&s, h);
    let (sono, original) = (reg.lock().unwrap()[0].consumido.clone(), decodificado(&a, "wav"));
    assert_eq!(sono.len(), original.len(), "ni se pierde ni se repite nada");
    comparar(&sono[..40_000 * 2], &original[..40_000 * 2], "antes de encenderlos");
    assert!(sono[140_000 * 2..140_100 * 2] != original[140_000 * 2..140_100 * 2]);
    comparar(&sono[400_000 * 2..], &original[400_000 * 2..], "después de apagarlos");
    assert!(!s.foto()["dsp"]["modulos"].to_string().contains("Efectos"));
}

/// Al pausar se apaga poco a poco y se detiene; al reanudar sigue donde iba, sin perder ni repetir nada
#[test]
fn pausar_y_reanudar_con_fundido() {
    let a = tono(480_000, 100.0);
    let original = partes(&decodificado(&a, "wav"));
    let s = sin_remuestreo();
    s.fijar_fundido_pausa(250);
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar(|| s.compartido.posicion_frames.load(Relaxed) > 48_000, "que suene");
    let (al_pedir, largo) = (consumidos(&reg), 12_000);
    pausar(&s, true);
    std::thread::sleep(Duration::from_millis(400));
    let al_callar = consumidos(&reg);
    assert!((al_pedir + largo..al_pedir + largo + 6_000).contains(&al_callar), "{al_pedir} → {al_callar}");
    assert_eq!(s.compartido.posicion_frames.load(Relaxed) as usize, al_callar, "la posición cuenta lo que sonó");
    std::thread::sleep(Duration::from_millis(50));
    assert_eq!(consumidos(&reg), al_callar, "ya no avanza");
    pausar(&s, false);
    esperar_fin(&s, h);

    let sono = partes(&reg.lock().unwrap()[0].consumido);
    assert_eq!(sono.len(), original.len(), "ni se pierde ni se repite nada");
    let nivel = |desde: usize, n: usize| rms(&sono[desde * 2..(desde + n) * 2]) / rms(&original[desde * 2..(desde + n) * 2]);
    let empieza = al_callar - largo;
    assert_eq!(sono[..empieza * 2], original[..empieza * 2], "antes de la pausa, exacta");
    assert!((nivel(empieza + 5_760, 480) - 0.5).abs() < 0.05, "a la mitad del fundido, a la mitad");
    assert!(nivel(al_callar - 480, 480) < 0.01, "termina en silencio");
    assert!(nivel(al_callar, 480) < 0.01, "y vuelve desde el silencio");
    assert!((nivel(al_callar + 5_760, 480) - 0.5).abs() < 0.05);
    assert_eq!(sono[(al_callar + largo) * 2..], original[(al_callar + largo) * 2..], "después, exacta otra vez");
    assert!(mayor_salto(&reg.lock().unwrap()[0].consumido) < 0.005, "sin chasquidos");
    assert_eq!(s.metricas.subdesbordamientos_motor.load(Relaxed), 0);
}

/// Arrepentirse a medio fundido: sube desde donde iba. Y con los audífonos fuera, se calla de una vez
#[test]
fn a_medio_fundido_y_de_golpe() {
    let s = sin_remuestreo();
    s.fijar_fundido_pausa(1_000);
    let (reg, h) = arrancar(&s, fuente(1, tono(480_000, 100.0), "wav"), Some(48_000));
    esperar(|| s.compartido.posicion_frames.load(Relaxed) > 24_000, "que suene");
    let desde = consumidos(&reg);
    pausar(&s, true);
    esperar(|| consumidos(&reg) > desde + 19_200, "a medio apagar");
    pausar(&s, false);
    esperar(|| consumidos(&reg) > desde + 120_000, "a su volumen");
    assert!(mayor_salto(&reg.lock().unwrap()[0].consumido) < 0.005, "sin escalón al arrepentirse");

    s.compartido.pausa_de_golpe.store(true, Relaxed);
    let antes = consumidos(&reg);
    pausar(&s, true);
    std::thread::sleep(Duration::from_millis(60));
    assert!(consumidos(&reg) <= antes + 960, "como mucho, el callback que ya iba");
    s.parar.store(true, Relaxed);
    s.despertar();
    h.join().unwrap();
}

/// Entra una llamada con el fundido en «Largo»: se calla en 30 ms y sin chasquido. Al volver, entra poco a poco como siempre
#[test]
fn una_llamada_no_espera_al_fundido_largo() {
    let s = sin_remuestreo();
    s.fijar_fundido_pausa(800);
    let (reg, h) = arrancar(&s, fuente(1, tono(480_000, 100.0), "wav"), Some(48_000));
    esperar(|| s.compartido.posicion_frames.load(Relaxed) > 24_000, "que suene");
    let antes = consumidos(&reg);
    s.compartido.pausa_breve.store(true, Relaxed);
    pausar(&s, true);
    std::thread::sleep(Duration::from_millis(150));
    let callo = consumidos(&reg);
    assert!(callo <= antes + 1_440 + 1_920, "{} frames después de la pausa", callo - antes);
    s.compartido.pausa_breve.store(false, Relaxed);
    pausar(&s, false);
    esperar(|| consumidos(&reg) > callo + 60_000, "a su volumen");
    assert!(mayor_salto(&reg.lock().unwrap()[0].consumido) < 0.02, "sin chasquidos: {}", mayor_salto(&reg.lock().unwrap()[0].consumido));
    s.parar.store(true, Relaxed);
    s.despertar();
    h.join().unwrap();
}

/// Una sesión que se abre en pausa no suena ni un instante, y buscar en pausa tampoco se oye
#[test]
fn en_pausa_no_se_escapa_nada() {
    let s = sin_remuestreo();
    s.fijar_fundido_pausa(500);
    s.compartido.pausa.store(true, Relaxed);
    let (reg, h) = arrancar(&s, fuente(1, tono(480_000, 100.0), "wav"), Some(48_000));
    esperar(|| s.compartido.listo.load(Relaxed), "búfer lleno");
    std::thread::sleep(Duration::from_millis(50));
    assert_eq!(consumidos(&reg), 0);
    assert!(s.buscar(5_000));
    esperar(|| s.posicion_ms() == 5_000, "posición nueva");
    std::thread::sleep(Duration::from_millis(50));
    assert_eq!(consumidos(&reg), 0);
    pausar(&s, false);
    esperar_fin(&s, h);
    assert_eq!(consumidos(&reg), 240_000, "desde los 5 s hasta el final");
}
