//! Vibrar con la música en la cadena completa (0.39.0)

use super::*;

/// Un bombo cada medio segundo, a 44.1 kHz
fn bombos(frames: u32) -> Vec<u8> {
    let mut v = wav(44_100, frames, 0, None);
    for (i, f) in v[44..].chunks_exact_mut(4).enumerate() {
        let t = (i as f64 / 44_100.0) % 0.5;
        let x = (0.8 * 32_767.0 * (-t * 18.0).exp() * (std::f64::consts::TAU * 55.0 * t).sin()) as i16;
        f[..2].copy_from_slice(&x.to_le_bytes());
        f[2..].copy_from_slice(&x.to_le_bytes());
    }
    v
}

/// Encendida, lo que suena es idéntico y sigue siendo bit perfect; y los golpes salen en su sitio, también en la pista que sigue
#[test]
fn encuentra_los_golpes_y_no_toca_el_sonido() {
    let (a, b) = (bombos(88_200), bombos(88_200));
    let esperado = [decodificado(&a, "wav"), decodificado(&b, "wav")].concat();
    let s = sin_remuestreo();
    s.compartido.vibracion.activar(true, crate::vibracion::Ajuste::default());
    s.preparar_siguiente(fuente(2, b, "wav"));
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    comparar(&reg.lock().unwrap()[0].consumido, &esperado, "A+B vibrando");
    assert_eq!(serde_json::to_value(s.informe()).unwrap()["bit_perfecta"], true);
    let g = s.compartido.vibracion.en_espera();
    assert_eq!(g.len(), 8, "{g:?}");
    for (i, g) in g.iter().enumerate() {
        let tarde = g.en as f64 / 88.2 - i as f64 * 500.0;
        assert!((-5.0..15.0).contains(&tarde), "golpe {i}: {tarde} ms tarde");
    }
}
