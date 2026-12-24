//! Pistas virtuales (0.30.0 #4): trozos de un archivo que suenan como canciones aparte.
use super::*;
use crate::decodificador::{Abierto, FinDecodificacion, SIN_BUSQUEDA};
use crate::pruebas_formatos::{lector, ruta};
use crate::virtuales::{aplicar, TramoPedido};
use std::sync::atomic::AtomicU64;

fn tramo(inicio: u64, fin: Option<u64>) -> TramoPedido { TramoPedido { inicio, fin } }

fn abrir(bytes: &[u8], ext: &str, t: Option<TramoPedido>) -> Abierto {
    let mut a = decodificador::abrir(lector(bytes.to_vec()), ext).unwrap_or_else(|e| panic!("{ext}: {}", e.mensaje));
    if let Some(t) = t { aplicar(&mut a, t).unwrap_or_else(|e| panic!("{ext}: {}", e.mensaje)); }
    a
}

/// Lo que entrega, cómo termina y los ms que informa cada búsqueda (lo de antes de buscar se tira)
fn correr(a: &mut Abierto, buscar: u64) -> (Vec<f64>, FinDecodificacion, Vec<u64>) {
    let (m, parar, buscar) = (Metricas::nuevas(), AtomicBool::new(false), AtomicU64::new(buscar));
    let (mut salida, mut busquedas) = (Vec::new(), Vec::new());
    let fin = decodificador::decodificar(a, &m, &parar, &buscar, |e| {
        match e {
            Entrega::Audio(x, _) => salida.extend_from_slice(x),
            Entrega::Busqueda { ms, .. } => { busquedas.push(ms); salida.clear(); }
            Entrega::Convertido(_) => {}
        }
        true
    }, |_, _, _| {});
    (salida, fin, busquedas)
}

fn archivos() -> Vec<(String, Vec<u8>, bool)> {
    let mut v: Vec<_> = [("flac10s.flac", true), ("flac24.flac", true), ("fuente16.wav", true), ("aiff16.aiff", true), ("alac16.m4a", true), ("ape16.ape", true),
        ("wavpack16.wv", true), ("flac12s.mka", true), ("pcm44.mka", true), ("vorbis6s.ogg", false), ("opus6s.opus", false), ("aac_lc.m4a", false), ("vbr_sin_xing_fuerte.mp3", false),
        ("adpcm_ima.wav", true), ("cinco1.ac3", false), ("cinco1.dts", false), ("musepack.mpc", false)]
        .iter().map(|(n, exacto)| (n.to_string(), std::fs::read(ruta(n)).unwrap(), *exacto)).collect();
    let bits = crate::dsd::pruebas::senal(2_822_400, 0.6, [1000.0, 700.0], 0.4);
    v.push(("generado.dsf".into(), crate::dsd::pruebas::dsf(2_822_400, &bits), true));
    v
}

/// Con principios que no caen en un ms ni en un bloque
#[test]
fn los_trozos_seguidos_dan_el_archivo_entero() {
    for (nombre, bytes, exacto) in archivos() {
        let ext = nombre.rsplit('.').next().unwrap();
        let mut entero = abrir(&bytes, ext, None);
        let canales = entero.info.canales.unwrap() as usize;
        let f = entero.info.frecuencia.unwrap() as usize;
        let (todo, _, _) = correr(&mut entero, SIN_BUSQUEDA);
        // Lo que ya se equivoca el propio archivo al decir cuánto dura (Opus: 13 ms)
        let desvio = entero.frames_totales().map_or(0, |n| (todo.len() / canales).abs_diff(n as usize));
        assert!(desvio <= f / 50, "{nombre}: {desvio}");
        let cuadros = (todo.len() / canales * 75 / f) as u64;
        let (x, y) = (cuadros / 3 + 1, cuadros * 2 / 3 + 1);
        let mut junto = Vec::new();
        for t in [tramo(0, Some(x)), tramo(x, Some(y)), tramo(y, None)] {
            let mut a = abrir(&bytes, ext, Some(t));
            let (audio, fin, busquedas) = correr(&mut a, SIN_BUSQUEDA);
            assert_eq!((fin, busquedas.len()), (FinDecodificacion::FinNormal, 0), "{nombre} {t:?}");
            if let Some(n) = a.frames_totales() {
                assert!((audio.len() / canales).abs_diff(n as usize) <= desvio + 2 * f / 1000, "{nombre} {t:?}: {} frames, dice {n}", audio.len() / canales);
            }
            if t.fin.is_some() { assert_eq!(audio.len() / canales, ((t.fin.unwrap() - t.inicio) as usize * f) / 75, "{nombre} {t:?}"); }
            junto.extend(audio);
        }
        // Matroska redondea al ms dónde empieza cada bloque: la unión puede perder o repetir hasta 1 ms
        if ext == "mka" {
            assert!(junto.len().abs_diff(todo.len()) / canales <= 2 * f / 1000, "{nombre}: {} y {}", junto.len(), todo.len());
            continue;
        }
        assert_eq!(junto.len(), todo.len(), "{nombre}: largo");
        let error = junto.iter().zip(&todo).map(|(a, b)| (a - b).abs()).fold(0.0, f64::max);
        assert!(error <= if exacto { 0.0 } else { 2e-3 }, "{nombre}: difiere en {error}");
    }
}

#[test]
fn se_busca_dentro_del_trozo_desde_su_principio() {
    let bytes = std::fs::read(ruta("flac10s.flac")).unwrap();
    let (todo, _, _) = correr(&mut abrir(&bytes, "flac", None), SIN_BUSQUEDA);
    let f = 44_100usize;
    let c = todo.len() / (f * 10);
    // De 2.0133 s a 6 s
    let t = tramo(151, Some(450));
    let (inicio, fin) = (151 * f / 75, 6 * f);
    let mut a = abrir(&bytes, "flac", Some(t));
    assert_eq!(a.info.duracion_ms, Some(3_986));
    let (audio, como, busquedas) = correr(&mut a, 1_500);
    assert_eq!((como, busquedas), (FinDecodificacion::FinNormal, vec![1_500]));
    assert!(audio == todo[(inicio + f * 3 / 2) * c..fin * c], "desde 1.5 s");
    // Ya terminada: vuelve al principio, que no es el del archivo
    let (audio, _, busquedas) = correr(&mut a, 0);
    assert_eq!(busquedas, [0]);
    assert!(audio == todo[inicio * c..fin * c], "desde el principio");
    // Más allá del final es el final, aunque el archivo siga
    let (audio, como, busquedas) = correr(&mut a, 5_000);
    assert_eq!((audio.len(), como, busquedas), (0, FinDecodificacion::FinNormal, vec![3_986]));
    assert_eq!(correr(&mut a, SIN_BUSQUEDA).0.len(), 0, "y ahí se queda");
    assert_eq!(a.info.duracion_ms, Some(3_986), "la duración que se ve no cambia al decodificar");
}

#[test]
fn un_trozo_imposible_da_error_y_uno_entero_no_cambia_nada() {
    let bytes = wav(44_100, 44_100, 3, None);
    let mut a = decodificador::abrir(lector(bytes.clone()), "wav").unwrap();
    assert_eq!(aplicar(&mut a, tramo(75, None)).unwrap_err().codigo, "ARCHIVO_INCOMPLETO");
    assert!(aplicar(&mut a, tramo(30, Some(30))).is_err());
    aplicar(&mut a, tramo(0, None)).unwrap();
    aplicar(&mut a, tramo(0, Some(900))).unwrap();
    assert!(a.tramo.is_none());
    // Termina después del archivo: hasta donde haya
    assert_eq!(abrir(&bytes, "wav", Some(tramo(15, Some(900)))).frames_totales(), Some(44_100 - 8_820));
}

#[test]
fn un_archivo_cortado_antes_del_final_del_trozo_se_dice() {
    let bytes = wav(44_100, 44_100, 3, Some(88_200)); // dice 2 s, tiene 1
    let (audio, fin, _) = correr(&mut abrir(&bytes, "wav", Some(tramo(15, Some(60)))), SIN_BUSQUEDA);
    assert_eq!((audio.len() / 2, fin), (26_460, FinDecodificacion::FinNormal), "el trozo está entero");
    let (audio, fin, _) = correr(&mut abrir(&bytes, "wav", Some(tramo(45, Some(120)))), SIN_BUSQUEDA);
    assert_eq!((audio.len() / 2, fin), (17_640, FinDecodificacion::ArchivoIncompleto { esperados: 44_100, obtenidos: 17_640 }));
}

fn con_tramo(token: u64, bytes: &[u8], t: serde_json::Value) -> Fuente {
    fuente(token, bytes.to_vec(), "wav").con_ganancia(Some(serde_json::from_value(serde_json::json!({"modo": "APAGADO", "margen_db": 0.0, "tramo": t})).unwrap()))
}

/// Lo que de verdad importa de un .cue: un disco sin pausas suena sin pausas
#[test]
fn dos_pistas_seguidas_suenan_como_el_archivo_sin_cortes() {
    let bytes = wav(44_100, 88_200, 7, None);
    for (s, frecuencia) in [(sin_remuestreo(), 44_100), (con_plan(plan_mezclador()), 48_000)] {
        s.preparar_siguiente(con_tramo(2, &bytes, serde_json::json!({"inicio": 61})));
        let (reg, h) = arrancar(&s, con_tramo(1, &bytes, serde_json::json!({"inicio": 0, "fin": 61})), Some(frecuencia));
        esperar_fin(&s, h);
        assert_eq!(s.token_actual.load(Relaxed), 2);
        assert_eq!(s.duracion_ms(), Some(1_186), "la de la pista, no la del archivo");
        let r = reg.lock().unwrap();
        assert_eq!(r.len(), 1, "la salida no se reabre");
        let entero = if frecuencia == 44_100 { decodificado(&bytes, "wav") } else { remuestreado_con(&decodificado_f64(&bytes, "wav"), SOXR, 44_100, 48_000, 0.0) };
        comparar(&r[0].consumido, &entero, &format!("a {frecuencia} Hz"));
    }
}

#[test]
fn se_busca_sonando_dentro_de_la_pista() {
    let bytes = wav(44_100, 44_100 * 6, 7, None);
    let s = sin_remuestreo();
    let (reg, h) = arrancar(&s, con_tramo(1, &bytes, serde_json::json!({"inicio": 75, "fin": 375})), Some(44_100));
    esperar(|| s.posicion_ms() > 100, "que suene");
    assert!(s.buscar(3_000));
    esperar_fin(&s, h);
    let entero = decodificado(&bytes, "wav");
    let consumido = reg.lock().unwrap()[0].consumido.clone();
    let final_ = &entero[5 * 44_100 * 2 - 40_000..5 * 44_100 * 2];
    comparar(&consumido[consumido.len() - 40_000..], final_, "el final de la pista");
    assert!(s.posicion_ms().abs_diff(4_000) < 50, "{}", s.posicion_ms());
}
