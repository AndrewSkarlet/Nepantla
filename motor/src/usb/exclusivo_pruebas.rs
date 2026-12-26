//! Un DAC de mentira que anota todo lo que recibe

use super::*;
use crate::salida::bufer;
use std::collections::VecDeque;

#[derive(Default)]
struct Visto {
    /// Lo que pasó, en orden
    hechos: Vec<String>,
    /// El volumen de cada canal, en 1/256 dB
    db: [i16; 3],
    muestras: Vec<i32>,
    /// El volumen que había al llegar cada muestra (el más alto de los dos)
    con_db: Vec<i16>,
    paquetes: Vec<u32>,
}
struct Falso { visto: Arc<Mutex<Visto>>, obedece: bool, se_va_tras: usize, uac2: bool }
struct Tubo { visto: Arc<Mutex<Visto>>, fuera: VecDeque<()>, se_va_tras: usize }

impl Puerto for Falso {
    fn leer(&self, _t: u8, pedido: u8, valor: u16, indice: u16, d: &mut [u8]) -> Result<usize, String> {
        let v = self.visto.lock().unwrap();
        let r: Vec<u8> = match (self.uac2, pedido, valor >> 8, indice >> 8) {
            (false, 0x81, 2, 2) | (true, 1, 2, 2) => v.db[(valor & 3) as usize].to_le_bytes().to_vec(),
            (false, 0x82, 2, 2) => (-50 * 256i16).to_le_bytes().to_vec(),
            (false, 0x83, 2, 2) => 0i16.to_le_bytes().to_vec(),
            (false, 0x84, 2, 2) => 256i16.to_le_bytes().to_vec(),
            _ => return Err("EPIPE".into()),
        };
        d[..r.len()].copy_from_slice(&r);
        Ok(r.len())
    }
    fn escribir(&self, t: u8, _p: u8, valor: u16, indice: u16, d: &[u8]) -> Result<(), String> {
        let mut v = self.visto.lock().unwrap();
        if t == 0x21 && valor >> 8 == 2 && indice >> 8 == 2 {
            let x = i16::from_le_bytes([d[0], d[1]]);
            if self.obedece { v.db[(valor & 3) as usize] = x; }
            v.hechos.push("volumen".into());
        } else { v.hechos.push(format!("escribir {t:02x} {valor:04x} {d:?}")); }
        Ok(())
    }
    fn alterno(&self, i: u8, a: u8) -> Result<(), String> { self.visto.lock().unwrap().hechos.push(format!("alterno {i}.{a}")); Ok(()) }
    fn ritmo(&self, _: &Extremo) -> Result<u32, String> { Ok(1_000) }
    fn flujo(&self, _: &Extremo) -> Box<dyn Isocrono> { Box::new(Tubo { visto: self.visto.clone(), fuera: VecDeque::new(), se_va_tras: self.se_va_tras }) }
}
impl Isocrono for Tubo {
    fn enviar(&mut self, paquetes: &[u32], datos: &[u8]) -> Result<(), Perdido> {
        assert_eq!(paquetes.iter().sum::<u32>() as usize, datos.len());
        let mut v = self.visto.lock().unwrap();
        if v.paquetes.len() >= self.se_va_tras { return Err(Perdido("ENODEV".into())); }
        let db = v.db[1].max(v.db[2]);
        v.paquetes.extend(paquetes);
        for m in datos.chunks_exact(3) { v.muestras.push(i32::from_le_bytes([0, m[0], m[1], m[2]]) >> 8); v.con_db.push(db); }
        self.fuera.push_back(());
        Ok(())
    }
    fn esperar(&mut self, _: u32) -> Result<Option<u32>, Perdido> { std::thread::sleep(Duration::from_micros(300)); Ok(self.fuera.pop_front().map(|_| 0)) }
}

fn falso(obedece: bool, se_va_tras: usize) -> (Arc<Falso>, Arc<Mutex<Visto>>) {
    let visto = Arc::new(Mutex::new(Visto::default()));
    (Arc::new(Falso { visto: visto.clone(), obedece, se_va_tras, uac2: false }), visto)
}
const PETICION: Peticion = Peticion { frecuencia: FRECUENCIA, canales: 2, rendimiento: 0, formato: codigos::FORMATO_I24, dispositivo: None, backend: crate::salida::Backend::AAudio };
/// Casi a tope, con valores exactos de 24 bits
const FUERTE: i32 = 8_000_000;

fn sonar(e: &Arc<Exclusivo>, frames: usize) -> Arc<Compartido> {
    let (mut p, l) = bufer::crear(frames * 4, FRECUENCIA);
    p.escribir(&vec![FUERTE as f64 / 8_388_608.0; frames * 2], false);
    let c = Arc::new(Compartido::nuevo(Default::default()));
    c.listo.store(true, Relaxed);
    let (flujo, info) = abrir(e.clone(), PETICION, l, c.clone()).unwrap();
    assert_eq!(info.backend, "USB exclusivo");
    let ini = std::time::Instant::now();
    while (c.posicion_frames.load(Relaxed) as usize) < frames && c.error_backend.load(Relaxed) == 0 { assert!(ini.elapsed().as_secs() < 10); std::thread::sleep(Duration::from_millis(1)); }
    drop(flujo);
    c
}

#[test]
fn el_volumen_baja_antes_de_que_suene_nada() {
    let (p, visto) = falso(true, usize::MAX);
    assert_eq!(visto.lock().unwrap().db, [0; 3], "al máximo, como lo deja Android");
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p).unwrap();
    {
        let v = visto.lock().unwrap();
        assert_eq!(v.db[1..], [-40 * 256; 2]);
        let donde = |t: &str| v.hechos.iter().position(|h| h.starts_with(t)).unwrap();
        assert!(donde("volumen") < donde("alterno 1.2"), "antes de abrir la salida: {:?}", v.hechos);
        assert!(v.hechos.contains(&"escribir 22 0100 [128, 187, 0]".to_string()), "48 kHz: {:?}", v.hechos);
        assert!(v.muestras.is_empty());
    }
    sonar(&e, 20_000);
    let v = visto.lock().unwrap();
    assert!(v.con_db.iter().all(|d| *d <= -40 * 256), "ninguna muestra con el DAC más arriba");
    assert!(v.paquetes.iter().all(|p| *p == 48 * 6));
    // Entra desde el silencio, en 50 ms, y después sale exacta: el que baja es el DAC
    assert!(v.muestras[0].abs() < FUERTE / 1_000);
    assert!(v.muestras[..4_000].windows(2).all(|w| (w[1] - w[0]).abs() < FUERTE / 1_000));
    assert!(v.muestras[5_000..39_000].iter().all(|m| *m == FUERTE));
}

/// Dice que tiene volumen y no lo baja: lo baja Nepantla, desde la primera muestra
#[test]
fn si_el_dac_no_obedece_lo_baja_nepantla() {
    let (p, visto) = falso(false, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p).unwrap();
    assert_eq!(e.estado()["volumen_del_dac"], false);
    sonar(&e, 20_000);
    let v = visto.lock().unwrap();
    let tope = v.muestras.iter().map(|m| m.abs()).max().unwrap();
    assert!((FUERTE / 101..=FUERTE / 99).contains(&tope), "a −40 dB: {tope}");
}

#[test]
fn sube_despacio_y_baja_de_golpe() {
    assert_eq!(mover(-4_000, 0), -4_000 + SUBIDA_MAXIMA);
    assert_eq!(mover(-50, 0), 0);
    assert_eq!(mover(0, -6_000), -6_000);
    assert_eq!(mover(-1_000, MUDO), MUDO);
    assert_eq!(mover(MUDO, 0), PISO + SUBIDA_MAXIMA);
    let (p, visto) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p).unwrap();
    e.fijar_volumen(500);
    let mut pasos = 0;
    while e.actual.load(Relaxed) != 0 {
        let antes = visto.lock().unwrap().db[1];
        e.ajustar_volumen();
        let ahora = visto.lock().unwrap().db[1];
        assert!(ahora - antes <= 256 && ahora <= 0, "{antes} → {ahora}");
        pasos += 1;
    }
    assert_eq!(pasos, 40, "de −40 a 0: 1.6 segundos, y nunca más de 0");
    e.fijar_volumen(MUDO);
    e.ajustar_volumen();
    assert_eq!((visto.lock().unwrap().db[1], f64::from_bits(e.propio.load(Relaxed))), (-50 * 256, 0.0));
    // Más abajo de lo que puede el DAC: el resto lo pone Nepantla
    e.fijar_volumen(-7_000);
    e.actual.store(-7_000, Relaxed); e.objetivo.store(-7_001, Relaxed); e.ajustar_volumen();
    assert!((f64::from_bits(e.propio.load(Relaxed)) - 0.1).abs() < 0.001, "−70 = −50 del DAC y −20 de aquí");
}

#[test]
fn si_se_desconecta_se_dice_y_no_hay_otra_salida() {
    let (p, _) = falso(true, 200);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p).unwrap();
    let c = sonar(&e, 48_000);
    assert_eq!(c.error_backend.load(Relaxed), 1, "1 = desconectado");
    let (_, l) = bufer::crear(8, FRECUENCIA);
    let error = abrir(e, PETICION, l, Arc::new(Compartido::nuevo(Default::default()))).err().unwrap();
    assert_eq!(error.codigo, "USB_DESCONECTADO");
}

#[test]
fn entrar_y_salir() {
    let (p, visto) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p).unwrap();
    entrar(e.clone());
    assert!(activo().is_some());
    e.fijar_volumen(-2_000);
    std::thread::sleep(Duration::from_millis(200));
    let db = visto.lock().unwrap().db[1];
    assert!(db > -40 * 256 && db < -30 * 256, "va subiendo: {db}");
    salir();
    assert!(activo().is_none());
    assert_eq!(visto.lock().unwrap().hechos.last().unwrap(), "alterno 1.0", "queda callado");
    salir();
}

#[test]
fn el_ritmo_de_los_paquetes() {
    for (hz, por_segundo) in [(48_000, 1_000), (44_100, 1_000), (48_000, 8_000), (44_100, 8_000)] {
        let mut r = Ritmo::nuevo(hz, por_segundo);
        let l: Vec<u32> = (0..por_segundo).map(|_| r.siguiente()).collect();
        assert_eq!(l.iter().sum::<u32>(), hz, "justo un segundo");
        assert!(l.iter().all(|n| *n == hz / por_segundo || *n == r.mayor()));
    }
}

/// Otro formato no se convierte a escondidas ni se manda
#[test]
fn solo_el_formato_del_dac() {
    let (p, _) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p).unwrap();
    for mala in [Peticion { formato: codigos::FORMATO_I16, ..PETICION }, Peticion { frecuencia: 44_100, ..PETICION }] {
        let (_, l) = bufer::crear(8, FRECUENCIA);
        assert_eq!(abrir(e.clone(), mala, l, Arc::new(Compartido::nuevo(Default::default()))).err().unwrap().codigo, "USB_FORMATO");
    }
}
