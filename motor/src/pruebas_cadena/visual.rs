//! Los visualizadores en la cadena completa (0.41.0)

use super::*;

/// Con uno abierto, lo que suena es idéntico y sigue siendo bit perfect
#[test]
fn se_mide_sin_tocar_el_sonido() {
    let a = wav(44_100, 88_200, 0, None);
    let esperado = decodificado(&a, "wav");
    let s = sin_remuestreo();
    s.compartido.visual.activar(true);
    let (reg, h) = arrancar(&s, fuente(1, a, "wav"), Some(48_000));
    esperar_fin(&s, h);
    comparar(&reg.lock().unwrap()[0].consumido, &esperado, "con un visualizador");
    assert_eq!(serde_json::to_value(s.informe()).unwrap()["bit_perfecta"], true);
    let c = s.compartido.visual.en_espera();
    assert!((115..=120).contains(&c.len()), "{} cuadros en 2 s", c.len());
}
