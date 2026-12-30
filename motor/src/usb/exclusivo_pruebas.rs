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
    /// Cuántos envíos había en camino después de cada uno
    en_camino: Vec<usize>,
    /// Los que se abrieron
    flujos: usize,
}
struct Falso { visto: Arc<Mutex<Visto>>, obedece: bool, se_va_tras: usize, uac2: bool, reloj: AtomicU32, tropiezos: AtomicU32, traspies: Arc<AtomicU32>, muere_al_cambiar: AtomicBool, muerto: AtomicBool,
    /// Solo la interfaz de salida es de Nepantla: la 0 es de Android. Y si ahora está suelta
    solo: AtomicBool, suelto: AtomicBool,
    /// Android abre su salida con lo último en camino
    roba: Arc<AtomicBool>,
    /// Al fallar, cuántos de los últimos envíos no habían llegado
    pierde: Arc<AtomicU32>,
    /// El reloj no contesta por la interfaz de salida
    mudo_por_ahi: bool,
    /// Lo que contesta por su retorno, si es asíncrono
    pide: Option<[u8; 3]>,
    /// La configuración que le puso Android, y cuántos silencios de Android hay abiertos (menos de cero: no deja abrir)
    configuracion: u8, silencios: Arc<AtomicI32> }
struct Silencio(Arc<AtomicI32>);
impl Drop for Silencio { fn drop(&mut self) { self.0.fetch_sub(1, Relaxed); } }
impl Falso {
    fn permiso(&self, tipo: u8, indice: u16) -> Result<(), String> {
        assert!(!self.suelto.load(Relaxed), "le habla a un DAC que ya soltó");
        if self.solo.load(Relaxed) && tipo & 3 == 1 { assert_eq!(indice & 0xFF, 1, "la interfaz de control no es suya"); if self.mudo_por_ahi { return Err("EPIPE".into()); } }
        Ok(())
    }
}
/// `traspies`: en cuántos envíos más falla uno, sin que el DAC se haya ido (0 = ninguno)
struct Tubo { pide: Option<[u8; 3]>, oye: bool, roba: Arc<AtomicBool>, pierde: Arc<AtomicU32>, enviados: Vec<(Vec<u32>, Vec<u8>)>, rechazado: Option<(Vec<u32>, Vec<u8>)>, traspies: Arc<AtomicU32>, visto: Arc<Mutex<Visto>>, fuera: VecDeque<()>, se_va_tras: usize, ancho: usize }

impl Puerto for Falso {
    fn leer(&self, t: u8, pedido: u8, valor: u16, indice: u16, d: &mut [u8]) -> Result<usize, String> {
        self.permiso(t, indice)?;
        if (t, pedido) == (0x80, 8) { d[0] = self.configuracion; return Ok(1); }
        if valor >> 8 == 2 && matches!(pedido, 1 | 0x81) && self.tropiezos.try_update(Relaxed, Relaxed, |n| n.checked_sub(1)).is_ok() { return Err("ETIMEDOUT".into()); }
        let v = self.visto.lock().unwrap();
        let r: Vec<u8> = match (self.uac2, pedido, valor >> 8, indice >> 8) {
            (false, 0x81, 2, 2) | (true, 1, 2, 2) => v.db[(valor & 3) as usize].to_le_bytes().to_vec(),
            (false, 0x81, 1, 2) => vec![0],
            (false, 0x82, 2, 2) => (-50 * 256i16).to_le_bytes().to_vec(),
            (false, 0x83, 2, 2) => 0i16.to_le_bytes().to_vec(),
            (false, 0x84, 2, 2) => 256i16.to_le_bytes().to_vec(),
            // El reloj de uac2(): el 10, detrás del selector
            (true, 1, 1, 11) => vec![2],
            (true, 1, 1, 10) => self.reloj.load(Relaxed).to_le_bytes().to_vec(),
            (true, 2, 1, 10) => [vec![2, 0], [44_100u32, 44_100, 0, 48_000, 192_000, 0].iter().flat_map(|x| x.to_le_bytes()).collect()].concat(),
            (true, 2, 2, 2) => [1i16, -127 * 256, 0, 128].iter().flat_map(|x| x.to_le_bytes()).collect(),
            _ => return Err("EPIPE".into()),
        };
        let r = &r[..r.len().min(d.len())];
        d[..r.len()].copy_from_slice(r);
        Ok(r.len())
    }
    fn escribir(&self, t: u8, _p: u8, valor: u16, indice: u16, d: &[u8]) -> Result<(), String> {
        self.permiso(t, indice)?;
        let mut v = self.visto.lock().unwrap();
        if t == 0x21 && valor >> 8 == 2 && indice >> 8 == 2 {
            let x = i16::from_le_bytes([d[0], d[1]]);
            if self.obedece { v.db[(valor & 3) as usize] = x; }
            v.hechos.push("volumen".into());
        } else {
            if self.uac2 && indice >> 8 == 10 { self.reloj.store(u32::from_le_bytes(d.try_into().unwrap()), Relaxed); }
            v.hechos.push(format!("escribir {t:02x} {valor:04x} {d:?}"));
        }
        Ok(())
    }
    fn silencio(&self) -> Result<Box<dyn Send>, String> {
        if self.silencios.load(Relaxed) < 0 { return Err("no abrió".into()); }
        assert_eq!(self.silencios.fetch_add(1, Relaxed), 0);
        self.visto.lock().unwrap().hechos.push("silencio".into());
        Ok(Box::new(Silencio(self.silencios.clone())))
    }
    fn soltar(&self, i: u8) -> Result<(), String> { assert!(!self.suelto.swap(true, Relaxed)); self.visto.lock().unwrap().hechos.push(format!("soltar {i}")); Ok(()) }
    fn tomar(&self, i: u8) -> Result<(), String> { assert!(self.suelto.swap(false, Relaxed)); self.visto.lock().unwrap().hechos.push(format!("tomar {i}")); Ok(()) }
    fn alterno(&self, i: u8, a: u8) -> Result<(), String> {
        assert!(!self.suelto.load(Relaxed));
        if self.muere_al_cambiar.load(Relaxed) { self.muerto.store(true, Relaxed); return Err(format!("Alterno {i}.{a}: Protocol error (os error 71)")); }
        let mut v = self.visto.lock().unwrap();
        v.hechos.push(format!("alterno {i}.{a}"));
        // Como un DAC que al cambiar vuelve a su volumen de fábrica
        if a == 0 && self.obedece { v.db = [0; 3]; }
        Ok(())
    }
    fn sigue(&self) -> bool { !self.muerto.load(Relaxed) && self.visto.lock().unwrap().paquetes.len() < self.se_va_tras }
    fn ritmo(&self, _: &Extremo) -> Result<u32, String> { Ok(if self.uac2 { 8_000 } else { 1_000 }) }
    fn flujo(&self, e: &Extremo, r: Option<&Extremo>) -> Box<dyn Isocrono> {
        self.visto.lock().unwrap().flujos += 1;
        // En uac1(), la salida de 16 bits es la de paquetes de 200 bytes
        assert!(r.is_none() || r.unwrap().direccion & 0x80 != 0);
        Box::new(Tubo { pide: self.pide, oye: false, roba: self.roba.clone(), pierde: self.pierde.clone(), enviados: vec![], rechazado: None, traspies: self.traspies.clone(), visto: self.visto.clone(), fuera: VecDeque::new(), se_va_tras: self.se_va_tras, ancho: if self.uac2 { 4 } else if e.max_bytes == 200 { 2 } else { 3 } })
    }
}
impl Isocrono for Tubo {
    fn escuchar(&mut self, si: bool) { assert!(si || self.fuera.is_empty()); self.oye = si; }
    fn retorno(&mut self) -> Option<Vec<u8>> { self.pide.filter(|_| self.oye).map(|b| b.to_vec()) }
    fn enviar(&mut self, paquetes: &[u32], datos: &[u8]) -> Result<(), Perdido> {
        assert_eq!(paquetes.iter().sum::<u32>() as usize, datos.len());
        if self.traspies.try_update(Relaxed, Relaxed, |n| n.checked_sub(1)) == Ok(1) { self.rechazado = Some((paquetes.to_vec(), datos.to_vec())); return Err(Perdido("ENOENT".into())); }
        let mut v = self.visto.lock().unwrap();
        if v.paquetes.len() >= self.se_va_tras { return Err(Perdido("ENODEV".into())); }
        let db = *if self.ancho == 4 { &v.db[..1] } else { &v.db[1..] }.iter().max().unwrap();
        v.paquetes.extend(paquetes);
        for m in datos.chunks_exact(self.ancho) {
            v.muestras.push(match self.ancho { 4 => i32::from_le_bytes(m.try_into().unwrap()), 3 => i32::from_le_bytes([0, m[0], m[1], m[2]]) >> 8, _ => (i16::from_le_bytes(m.try_into().unwrap()) as i32) << 8 });
            v.con_db.push(db);
        }
        self.enviados.push((paquetes.to_vec(), datos.to_vec()));
        self.fuera.push_back(());
        v.en_camino.push(self.fuera.len());
        Ok(())
    }
    fn pendientes(&mut self) -> Pendientes {
        // Los que iban en camino se contaron por perdidos; de esos, no llegaron los últimos
        let contados = self.fuera.iter().count() as u64 * self.enviados.last().map_or(0, |x| x.0.len() as u64);
        let n = self.enviados.len().min(self.pierde.load(Relaxed) as usize).min(self.fuera.len());
        let mut envios = self.enviados.split_off(self.enviados.len() - n);
        let mut v = self.visto.lock().unwrap();
        for (_, d) in &envios { let quedan = v.muestras.len() - d.len() / self.ancho; v.muestras.truncate(quedan); v.con_db.truncate(quedan); }
        envios.extend(self.rechazado.take());
        Pendientes { envios, contados }
    }
    fn esperar(&mut self, _: u32) -> Result<Option<u32>, Perdido> { if self.roba.swap(false, Relaxed) { return Err(Perdido("ENOENT".into())); } std::thread::sleep(Duration::from_micros(300)); Ok(self.fuera.pop_front().map(|_| 0)) }
}

fn falso(obedece: bool, se_va_tras: usize) -> (Arc<Falso>, Arc<Mutex<Visto>>) {
    let visto = Arc::new(Mutex::new(Visto::default()));
    (Arc::new(Falso { visto: visto.clone(), obedece, se_va_tras, uac2: false, reloj: AtomicU32::new(48_000), tropiezos: AtomicU32::new(0), traspies: Default::default(), muere_al_cambiar: Default::default(), muerto: Default::default(), solo: Default::default(), suelto: Default::default(), roba: Default::default(), pierde: Default::default(), mudo_por_ahi: false, pide: None, configuracion: 1, silencios: Default::default() }), visto)
}
const FRECUENCIA: u32 = 48_000;
const PETICION: Peticion = Peticion { frecuencia: FRECUENCIA, canales: 2, rendimiento: 0, formato: codigos::FORMATO_I24, dispositivo: None, backend: crate::salida::Backend::AAudio };
/// Casi a tope, con valores exactos de 24 bits
const FUERTE: i32 = 8_000_000;

/// Sin el silencio que va antes de la música y el que queda detrás
fn sin_silencio(m: &[i32]) -> &[i32] {
    let suena = |x: &i32| *x != 0;
    &m[m.iter().position(suena).unwrap()..=m.iter().rposition(suena).unwrap()]
}

fn sonar(e: &Arc<Exclusivo>, frames: usize) -> Arc<Compartido> { sonar_a(e, PETICION, frames) }
fn sonar_a(e: &Arc<Exclusivo>, peticion: Peticion, frames: usize) -> Arc<Compartido> {
    let (mut p, l) = bufer::crear(frames * 4, peticion.frecuencia);
    p.escribir(&vec![FUERTE as f64 / 8_388_608.0; frames * 2], false);
    let c = Arc::new(Compartido::nuevo(Default::default()));
    c.listo.store(true, Relaxed);
    let (flujo, info) = abrir(e.clone(), peticion, l, c.clone()).unwrap();
    assert_eq!((info.backend.as_str(), info.frecuencia_aceptada), ("USB exclusivo", Some(peticion.frecuencia)));
    let ini = std::time::Instant::now();
    while (c.posicion_frames.load(Relaxed) as usize) < frames && c.error_backend.load(Relaxed) == 0 { assert!(ini.elapsed().as_secs() < 10); std::thread::sleep(Duration::from_millis(1)); }
    drop(flujo);
    c
}

/// Andrew, 29 dic 2026: al subir y bajar se iba perdiendo volumen. Si el DAC no contestaba una vez al bajar y se volvía al nivel de antes, se quedaba bajo
#[test]
fn subir_y_bajar_no_pierde_volumen() {
    let (p, visto) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p.clone(), "").unwrap();
    let quieto = |hasta: i32| { e.fijar_volumen(hasta); for _ in 0..200 { e.ajustar_volumen(); } };
    quieto(-2_000);
    let dac = || visto.lock().unwrap().db[1..].to_vec();
    assert_eq!((dac(), e.baja_el_volumen()), (vec![-20 * 256; 2], false));
    for vuelta in 0..20 {
        // Una tecla abajo, justo cuando el DAC no contesta, y otra arriba
        p.tropiezos.store(4, Relaxed);
        e.fijar_volumen(-2_200);
        e.ajustar_volumen();
        let mientras = f64::from_bits(e.propio.load(Relaxed));
        assert!((mientras - 10f64.powf(-0.1)).abs() < 1e-9, "baja 2 dB, no 22: {mientras}");
        quieto(-2_000);
        assert_eq!((dac(), e.baja_el_volumen()), (vec![-20 * 256; 2], false), "vuelta {vuelta}");
    }
    assert!(e.estado()["volumen_rechazos"].as_u64().unwrap() >= 20);
    // Y todos los niveles, de ida y vuelta, son siempre los mismos
    for db in (0..=30).chain((0..30).rev()) { quieto(-db * 100); assert_eq!((dac(), e.baja_el_volumen()), (vec![-db as i16 * 256; 2], false)); }
}

/// Volumen extra en BitPerfect: solo lo que el DAC dé por encima de 0. Las muestras no se tocan
#[test]
fn el_volumen_extra_es_del_dac() {
    let nivel = |maximo_db: f64| NivelDac { unidad: 2, canal: 0, actual_db: None, minimo_db: -50.0, maximo_db, paso_db: 0.5, silenciado: None };
    let con = |m: f64| Perilla { niveles: vec![nivel(m)], indice: 0 };
    assert_eq!(repartir(Some(&con(4.0)), 600), (Some(4.0), 1.0));
    assert_eq!(repartir(Some(&con(12.0)), 600), (Some(6.0), 1.0));
    assert_eq!(repartir(Some(&con(12.0)), 0), (Some(0.0), 1.0), "sin pedirlo no pasa de 0");
    assert_eq!(repartir(Some(&con(0.0)), 600), (Some(0.0), 1.0), "ya estaba en su máximo");
    assert_eq!(repartir(None, 600), (None, 1.0), "sin volumen propio no hay extra");
    assert_eq!(mover(0, 600), SUBIDA_MAXIMA, "sube poco a poco");
}

/// Cada canción en su frecuencia: se cambia con el DAC callado, y el volumen se pone otra vez antes de la primera muestra
#[test]
fn cada_cancion_en_su_frecuencia() {
    let (p, visto) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
    assert_eq!((e.estado()["frecuencias"].clone(), e.bits), (serde_json::json!([48_000, 96_000]), 24));
    sonar(&e, 5_000);
    // Que acabe la guardia de la primera, que sigue mandando silencio
    { let _espera = Espera::nueva(&e.esperan); drop(e.uno.lock().unwrap()); }
    let antes = { let mut v = visto.lock().unwrap(); v.paquetes.clear(); v.hechos.clear(); v.con_db.clear(); v.db };
    assert_eq!(antes[1], -40 * 256);
    sonar_a(&e, Peticion { frecuencia: 96_000, ..PETICION }, 10_000);
    let v = visto.lock().unwrap();
    assert_eq!(v.hechos, ["alterno 1.0", "alterno 1.2", "escribir 22 0100 [0, 119, 1]", "volumen", "volumen"]);
    assert!(v.paquetes.iter().all(|p| *p == 96 * 6));
    assert!(v.con_db.iter().all(|d| *d <= -40 * 256), "el DAC volvió al máximo al cambiar, y nada sonó así");
    assert_eq!(e.estado()["frecuencia"], 96_000);
}

/// La misma frecuencia no toca el DAC: las canciones seguidas no hacen ruido
#[test]
fn a_la_misma_frecuencia_no_se_toca_nada() {
    let (p, visto) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
    sonar(&e, 2_000);
    let hechos = visto.lock().unwrap().hechos.len();
    sonar(&e, 2_000);
    assert_eq!(visto.lock().unwrap().hechos.len(), hechos);
}

/// Otra apertura cambió la frecuencia antes de que el hilo empezara: la vuelve a poner y suena a la suya. Antes se quedaba quieta, sin error
#[test]
fn si_le_cambian_la_frecuencia_la_vuelve_a_poner() {
    let correr = |hz: u32| {
        let (p, visto) = falso(true, usize::MAX);
        let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
        e.poner(96_000, 24).unwrap();
        let (mut escritor, mut l) = bufer::crear(48_000, FRECUENCIA);
        escritor.escribir(&vec![0.5; 20_000], false);
        let c = Compartido::nuevo(Default::default());
        c.listo.store(true, Relaxed);
        let (parar, quieto) = (AtomicBool::new(false), AtomicBool::new(false));
        std::thread::scope(|h| {
            let hilo = h.spawn(|| sonar_en(&e, e.salida_de(FRECUENCIA, 24).unwrap(), (hz, 24), &mut l, &c, &parar, &quieto, &|| ()));
            let ini = std::time::Instant::now();
            while c.posicion_frames.load(Relaxed) < 10_000 && !hilo.is_finished() && ini.elapsed().as_secs() < 5 { std::thread::sleep(Duration::from_millis(1)); }
            parar.store(true, Relaxed);
        });
        let paquetes = visto.lock().unwrap().paquetes.clone();
        (c.posicion_frames.load(Relaxed), e.hz.load(Relaxed), c.error_backend.load(Relaxed), paquetes)
    };
    let (frames, hz, error, paquetes) = correr(48_000);
    assert!(frames >= 10_000, "no sonó: {frames}");
    assert_eq!((hz, error), (48_000, 0));
    assert!(paquetes.iter().all(|p| *p == 48 * 6), "todo a 48 kHz");
    // Una que el DAC no tiene: se dice, para que la app vuelva a abrir la salida
    let (frames, _, error, paquetes) = correr(44_100);
    assert_eq!((frames, error, paquetes.len()), (0, 2, 0));
}

/// UAC2 a 32 bits y alta velocidad: el reloj se pone en 44.1 kHz, y los paquetes no son todos iguales
#[test]
fn con_reloj_propio_y_32_bits() {
    let visto = Arc::new(Mutex::new(Visto::default()));
    let p = Arc::new(Falso { visto: visto.clone(), obedece: true, se_va_tras: usize::MAX, uac2: true, reloj: AtomicU32::new(96_000), tropiezos: AtomicU32::new(0), traspies: Default::default(), muere_al_cambiar: Default::default(), muerto: Default::default(), solo: Default::default(), suelto: Default::default(), roba: Default::default(), pierde: Default::default(), mudo_por_ahi: false, pide: None, configuracion: 1, silencios: Default::default() });
    let e = Exclusivo::preparar(&super::super::pruebas::uac2(), p.clone(), "").unwrap();
    assert_eq!((e.estado()["frecuencias"].clone(), e.bits, p.reloj.load(Relaxed)), (serde_json::json!([44_100, 48_000, 88_200, 96_000, 176_400, 192_000]), 32, 48_000));
    sonar_a(&e, Peticion { frecuencia: 44_100, formato: codigos::FORMATO_I32, ..PETICION }, 20_000);
    assert_eq!(p.reloj.load(Relaxed), 44_100);
    let v = visto.lock().unwrap();
    assert!(v.paquetes.iter().all(|p| [5 * 8, 6 * 8].contains(p)));
    let en_un_segundo: u32 = v.paquetes.iter().take(800).sum();
    assert_eq!(en_un_segundo / 8, 4_410, "0.1 s");
    assert!(sin_silencio(&v.muestras)[5_000..39_000].iter().all(|m| *m == FUERTE << 8), "exacta");
    assert!(v.con_db.iter().all(|d| *d <= -40 * 256));
}

/// El reloj de un DAC de USB Audio 2 se queda en la última canción: se devuelve al que tenía, con el DAC callado y antes que el volumen
#[test]
fn devuelve_el_reloj_que_tenia() {
    let visto = Arc::new(Mutex::new(Visto::default()));
    let p = Arc::new(Falso { visto: visto.clone(), obedece: true, se_va_tras: usize::MAX, uac2: true, reloj: AtomicU32::new(96_000), tropiezos: AtomicU32::new(0), traspies: Default::default(), muere_al_cambiar: Default::default(), muerto: Default::default(), solo: Default::default(), suelto: Default::default(), roba: Default::default(), pierde: Default::default(), mudo_por_ahi: false, pide: None, configuracion: 1, silencios: Default::default() });
    let e = Exclusivo::preparar(&super::super::pruebas::uac2(), p.clone(), "").unwrap();
    sonar_a(&e, Peticion { frecuencia: 44_100, formato: codigos::FORMATO_I32, ..PETICION }, 2_000);
    assert_eq!(p.reloj.load(Relaxed), 44_100);
    visto.lock().unwrap().hechos.clear();
    assert_eq!(e.devolver(), "Reloj del DAC: se le puso 96000 Hz y quedó en 96000 Hz");
    assert_eq!(p.reloj.load(Relaxed), 96_000);
    let v = visto.lock().unwrap();
    assert_eq!(v.hechos[..3], ["alterno 1.0", "escribir 21 0100 [0, 119, 1, 0]", "volumen"]);
}

/// Un reloj que no dice cuál tenía no se queda en el de la última canción
#[test]
fn un_reloj_que_no_contesta_vuelve_a_48() {
    let visto = Arc::new(Mutex::new(Visto::default()));
    let p = Arc::new(Falso { visto, obedece: true, se_va_tras: usize::MAX, uac2: true, reloj: AtomicU32::new(0), tropiezos: AtomicU32::new(0), traspies: Default::default(), muere_al_cambiar: Default::default(), muerto: Default::default(), solo: Default::default(), suelto: Default::default(), roba: Default::default(), pierde: Default::default(), mudo_por_ahi: false, pide: None, configuracion: 1, silencios: Default::default() });
    let e = Exclusivo::preparar(&super::super::pruebas::uac2(), p.clone(), "").unwrap();
    sonar_a(&e, Peticion { frecuencia: 44_100, formato: codigos::FORMATO_I32, ..PETICION }, 2_000);
    e.devolver();
    assert_eq!(p.reloj.load(Relaxed), 48_000);
}

/// La música va con 200 ms por delante, para que cambiar de aplicación no la corte. El silencio, con 50: la canción que sigue no espera más
#[test]
fn la_musica_va_mas_adelantada_que_el_silencio() {
    let (p, visto) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
    let (mut escritor, l) = bufer::crear(96_000, FRECUENCIA);
    let c = Arc::new(Compartido::nuevo(Default::default()));
    let (flujo, _) = abrir(e, PETICION, l, c.clone()).unwrap();
    let mayor = || visto.lock().unwrap().en_camino.iter().max().copied().unwrap_or(0);
    let esperar_a = |que: &dyn Fn() -> bool| { let ini = std::time::Instant::now(); while !que() { assert!(ini.elapsed().as_secs() < 5); std::thread::sleep(Duration::from_millis(1)); } };
    esperar_a(&|| visto.lock().unwrap().en_camino.len() > 50);
    assert_eq!(mayor(), EN_CAMINO_CALLADO);
    escritor.escribir(&vec![0.5; 48_000], false);
    c.listo.store(true, Relaxed);
    esperar_a(&|| c.posicion_frames.load(Relaxed) >= 24_000);
    assert_eq!((mayor(), BUFER_MS), (EN_CAMINO, 200));
    drop(flujo);
}

/// 100 ms sin turno ya no son un corte, y más de 200 sí. En pausa no se cuenta: no había nada que cortar
#[test]
fn solo_es_un_corte_si_se_acaba_lo_que_iba_en_camino() {
    struct Lento(usize, u64);
    impl Isocrono for Lento {
        fn pendientes(&mut self) -> Pendientes { Pendientes::default() }
        fn enviar(&mut self, _: &[u32], _: &[u8]) -> Result<(), Perdido> { Ok(()) }
        fn esperar(&mut self, _: u32) -> Result<Option<u32>, Perdido> { self.0 += 1; if self.0 == 5 { std::thread::sleep(Duration::from_millis(self.1)); } Ok(Some(0)) }
    }
    for (tarda, con_musica, cortes) in [(100, true, 0), (260, true, 1), (260, false, 0)] {
        let (p, _) = falso(true, usize::MAX);
        let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
        let (mut escritor, mut l) = bufer::crear(96_000, FRECUENCIA);
        escritor.escribir(&vec![0.5; 48_000], false);
        let c = Compartido::nuevo(Default::default());
        c.listo.store(con_musica, Relaxed);
        let (parar, quieto) = (AtomicBool::new(false), AtomicBool::new(false));
        std::thread::scope(|h| {
            h.spawn(|| bombear(&e, e.salida_de(FRECUENCIA, 24).unwrap(), (FRECUENCIA, 24), &mut Lento(0, tarda), (0, 0), &mut VecDeque::new(), &mut l, &c, &parar, &quieto));
            std::thread::sleep(Duration::from_millis(tarda + 50));
            parar.store(true, Relaxed);
        });
        assert_eq!(e.vaciados.load(Relaxed), cortes, "{tarda} ms, con música: {con_musica}");
    }
}

/// Al empezar la música solo van los 50 ms del silencio: una traba de 120 ms ahí sí deja al DAC sin nada, y ya con los 200 ms no
#[test]
fn un_corte_al_empezar_la_musica_tambien_se_cuenta() {
    /// Gasta un envío cada 5 ms, como un DAC. La música empieza en el envío 31, y el `traba` tarda `tarda` ms
    struct Ritmico<'a> { c: &'a Compartido, parar: &'a AtomicBool, traba: usize, tarda: u64, enviados: usize, terminan: VecDeque<Instant>, ultimo: Instant }
    impl Isocrono for Ritmico<'_> {
        fn pendientes(&mut self) -> Pendientes { Pendientes::default() }
        fn enviar(&mut self, _: &[u32], _: &[u8]) -> Result<(), Perdido> {
            self.enviados += 1;
            if self.enviados == self.traba { std::thread::sleep(Duration::from_millis(self.tarda)); }
            self.ultimo = self.ultimo.max(Instant::now()) + Duration::from_millis(ENVIO_MS as u64);
            self.terminan.push_back(self.ultimo);
            if self.enviados == 30 { self.c.listo.store(true, Relaxed); }
            if self.enviados == 100 { self.parar.store(true, Relaxed); }
            Ok(())
        }
        fn esperar(&mut self, _: u32) -> Result<Option<u32>, Perdido> {
            let Some(t) = self.terminan.pop_front() else { return Ok(None) };
            std::thread::sleep(t.saturating_duration_since(Instant::now()));
            Ok(Some(0))
        }
    }
    let casos = [(31, 120, 1), (32, 120, 1), (35, 120, 1), (90, 120, 0), (90, 260, 1), (20, 120, 0)];
    std::thread::scope(|h| for (traba, tarda, cortes) in casos {
        h.spawn(move || {
            let (p, _) = falso(true, usize::MAX);
            let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
            let (mut escritor, mut l) = bufer::crear(96_000, FRECUENCIA);
            escritor.escribir(&vec![0.5; 96_000], false);
            let c = Compartido::nuevo(Default::default());
            let (parar, quieto) = (AtomicBool::new(false), AtomicBool::new(false));
            let mut dac = Ritmico { c: &c, parar: &parar, traba, tarda, enviados: 0, terminan: VecDeque::new(), ultimo: Instant::now() };
            bombear(&e, e.salida_de(FRECUENCIA, 24).unwrap(), (FRECUENCIA, 24), &mut dac, (0, 0), &mut VecDeque::new(), &mut l, &c, &parar, &quieto).unwrap();
            assert_eq!(e.vaciados.load(Relaxed), cortes, "{tarda} ms en el envío {traba}");
            let corte = *e.corte.lock().unwrap();
            assert_eq!(corte.is_some(), cortes > 0);
            if let Some(c) = corte { assert!(c.espera_ms > c.tenia_ms && c.espera_ms as u64 >= tarda && (c.tenia_ms < 100) == (traba < 40), "{c:?}"); }
        });
    });
}

#[test]
fn los_24_bits_van_arriba_en_4_bytes() {
    let mut a = [9u8; 8];
    ensanchar(&[1, 2, 3, 0xFD, 0xFE, 0xFF], &mut a);
    assert_eq!(a, [0, 1, 2, 3, 0, 0xFD, 0xFE, 0xFF]);
}

/// En pausa larga no se manda nada, y al volver entra desde el silencio
#[test]
fn en_pausa_larga_descansa() {
    let (p, visto) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
    let (_, l) = bufer::crear(8, FRECUENCIA);
    let (flujo, _) = abrir(e, PETICION, l, Arc::new(Compartido::nuevo(Default::default()))).unwrap();
    let cuantos = || visto.lock().unwrap().paquetes.len();
    let esperar_a = |que: &dyn Fn() -> bool| { let ini = std::time::Instant::now(); while !que() { assert!(ini.elapsed().as_secs() < 5); std::thread::sleep(Duration::from_millis(1)); } };
    esperar_a(&|| cuantos() > 0);
    flujo.pausar_salida().unwrap();
    std::thread::sleep(Duration::from_millis(100));
    let n = cuantos();
    std::thread::sleep(Duration::from_millis(100));
    assert_eq!(cuantos(), n);
    flujo.reanudar_salida().unwrap();
    esperar_a(&|| cuantos() > n);
}

/// En pausa, corta o larga, se puede elegir otra canción de otra frecuencia: al soltar la anterior, el DAC queda libre enseguida
#[test]
fn en_pausa_se_puede_elegir_otra() {
    for larga in [false, true] {
        let (p, visto) = falso(true, usize::MAX);
        let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
        let (mut escritor, l) = bufer::crear(96_000, FRECUENCIA);
        escritor.escribir(&vec![0.5; 96_000], false);
        let c = Arc::new(Compartido::nuevo(Default::default()));
        c.listo.store(true, Relaxed);
        let (flujo, _) = abrir(e.clone(), PETICION, l, c.clone()).unwrap();
        let ini = Instant::now();
        while c.posicion_frames.load(Relaxed) < 5_000 { assert!(ini.elapsed().as_secs() < 5); std::thread::sleep(Duration::from_millis(1)); }
        c.pausa.store(true, Relaxed);
        if larga { flujo.pausar_salida().unwrap(); }
        std::thread::sleep(Duration::from_millis(100));

        let peticion = Peticion { frecuencia: 96_000, ..PETICION };
        let (mut escritor, l) = bufer::crear(96_000, 96_000);
        escritor.escribir(&vec![0.5; 40_000], false);
        let c = Arc::new(Compartido::nuevo(Default::default()));
        c.listo.store(true, Relaxed);
        let ini = Instant::now();
        drop(flujo);
        let (_flujo, _) = abrir(e, peticion, l, c.clone()).unwrap();
        assert!(ini.elapsed().as_millis() < 500, "larga: {larga}, tardó {:?}", ini.elapsed());
        while c.posicion_frames.load(Relaxed) < 10_000 { assert!(ini.elapsed().as_secs() < 5, "no sonó, larga: {larga}"); std::thread::sleep(Duration::from_millis(1)); }
        assert_eq!((c.error_backend.load(Relaxed), visto.lock().unwrap().paquetes.last().copied()), (0, Some(96 * 6)));
    }
}

#[test]
fn el_volumen_baja_antes_de_que_suene_nada() {
    let (p, visto) = falso(true, usize::MAX);
    assert_eq!(visto.lock().unwrap().db, [0; 3], "al máximo, como lo deja Android");
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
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
    let m = sin_silencio(&v.muestras);
    assert!(v.muestras.len() - m.len() >= 9_600, "y antes, 100 ms de silencio");
    assert!(m[0].abs() < FUERTE / 1_000);
    assert!(m[..4_000].windows(2).all(|w| (w[1] - w[0]).abs() < FUERTE / 1_000));
    assert!(m[5_000..39_000].iter().all(|m| *m == FUERTE));
}

/// Dice que tiene volumen y no lo baja: lo baja Nepantla, desde la primera muestra
#[test]
fn si_el_dac_no_obedece_lo_baja_nepantla() {
    let (p, visto) = falso(false, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
    assert_eq!(e.estado()["volumen_del_dac"], false);
    assert!(e.baja_el_volumen());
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
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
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
    assert!(!e.baja_el_volumen(), "lo baja el DAC");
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
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
    let c = sonar(&e, 48_000);
    assert_eq!(c.error_backend.load(Relaxed), 1, "1 = desconectado");
    let (_, l) = bufer::crear(8, FRECUENCIA);
    let error = abrir(e, PETICION, l, Arc::new(Compartido::nuevo(Default::default()))).err().unwrap();
    assert_eq!(error.codigo, "USB_DESCONECTADO");
}

#[test]
fn entrar_y_salir() {
    let (p, visto) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
    entrar(e.clone());
    assert!(activo().is_some());
    e.fijar_volumen(-2_000);
    std::thread::sleep(Duration::from_millis(200));
    let db = visto.lock().unwrap().db[1];
    assert!(db > -40 * 256 && db < -30 * 256, "va subiendo: {db}");
    salir();
    assert!(activo().is_none());
    {
        let v = visto.lock().unwrap();
        assert_eq!(v.hechos.iter().rfind(|h| h.starts_with("alterno")).unwrap(), "alterno 1.0", "queda callado");
        assert_eq!(v.db, [0; 3], "Android lo recibe con el volumen que tenía");
        let ultimo = |t: &str| v.hechos.iter().rposition(|h| h.starts_with(t)).unwrap();
        assert!(ultimo("alterno") < ultimo("volumen"), "después de callarlo: {:?}", v.hechos);
    }
    salir();
}

/// El volumen que tenía no siempre es el máximo. Y si no se pudo entrar, también se devuelve
#[test]
fn devuelve_el_volumen_que_tenia() {
    let suyo = [0, -3 * 256, -5 * 256];
    let (p, visto) = falso(true, usize::MAX);
    visto.lock().unwrap().db = suyo;
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p.clone(), "").unwrap();
    e.fijar_volumen(-2_400);
    while e.actual.load(Relaxed) != -2_400 { e.ajustar_volumen(); }
    assert_eq!(visto.lock().unwrap().db[1], -24 * 256);
    e.devolver();
    assert_eq!(visto.lock().unwrap().db, suyo);
    // Lo que quedara pendiente ya no lo mueve
    e.fijar_volumen(-1_000);
    e.ajustar_volumen();
    assert_eq!(visto.lock().unwrap().db, suyo);

    // Un paquete tan chico que no caben 48 kHz: no entra
    let mut chico = super::super::pruebas::uac1();
    let extremo = [5u8, 0x01, 0x05, 0x46, 0x02];
    let i = chico.windows(5).position(|w| w == extremo).unwrap();
    chico[i + 3..i + 5].copy_from_slice(&[10, 0]);
    assert!(Exclusivo::preparar(&chico, p, "").err().unwrap().contains("No caben"));
    assert_eq!(visto.lock().unwrap().db, suyo);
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
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
    for mala in [Peticion { formato: codigos::FORMATO_I16, frecuencia: 96_000, ..PETICION }, Peticion { formato: codigos::FORMATO_FLOTANTE, ..PETICION }, Peticion { frecuencia: 44_100, ..PETICION }, Peticion { canales: 1, ..PETICION }] {
        let (_, l) = bufer::crear(8, FRECUENCIA);
        assert_eq!(abrir(e.clone(), mala, l, Arc::new(Compartido::nuevo(Default::default()))).err().unwrap().codigo, "USB_FORMATO");
    }
}

/// 0.38.1: lo que se lee de Linux para decir por qué hubo un corte
#[test]
fn se_lee_por_que_hubo_un_corte() {
    assert_eq!((turno_ms("5000000 241900000 12\n"), turno_ms("0"), turno_ms("")), (Some(241), None, None));
    assert_eq!(lecturas("77 (nepantla (usb) x) S 1 2 3 4 5 6 700 8 91 10 11"), Some(91));
    assert_eq!((lecturas("77 (a) S 1"), lecturas("")), (None, None));
    let mut t = Testigo::nuevo();
    t.antes = (Some(0), None);
    let c = t.corte(263, 200);
    assert_eq!((c.espera_ms, c.tenia_ms, c.lecturas_de_memoria), (263, 200, None));
    #[cfg(target_os = "linux")]
    assert!(t.antes.1.is_some(), "de este hilo sí se puede leer");
}

/// La app se cerró sin salir: el DAC se quedó con el volumen y el reloj de Nepantla. Al volver a entrar se usa lo guardado, y no eso
#[test]
fn tras_un_cierre_de_golpe_se_devuelve_lo_de_antes() {
    let visto = Arc::new(Mutex::new(Visto::default()));
    let p = Arc::new(Falso { visto: visto.clone(), obedece: true, se_va_tras: usize::MAX, uac2: true, reloj: AtomicU32::new(96_000), tropiezos: AtomicU32::new(0), traspies: Default::default(), muere_al_cambiar: Default::default(), muerto: Default::default(), solo: Default::default(), suelto: Default::default(), roba: Default::default(), pierde: Default::default(), mudo_por_ahi: false, pide: None, configuracion: 1, silencios: Default::default() });
    visto.lock().unwrap().db = [-5 * 256; 3];
    let guardado = { let e = Exclusivo::preparar(&super::super::pruebas::uac2(), p.clone(), "").unwrap(); e.originales().to_string() };
    // Aquí se cierra: nadie llamó a `devolver`
    assert_eq!((visto.lock().unwrap().db[0], p.reloj.load(Relaxed)), (-40 * 256, 48_000));
    let e = Exclusivo::preparar(&super::super::pruebas::uac2(), p.clone(), &guardado).unwrap();
    assert_eq!((visto.lock().unwrap().db[0], e.originales().to_string()), (-40 * 256, guardado), "entra bajo, y recuerda lo de antes");
    e.devolver();
    assert_eq!((visto.lock().unwrap().db[0], p.reloj.load(Relaxed)), (-5 * 256, 96_000));
}

/// Un registro dañado, o de otra cosa, no cambia nada ni le manda al DAC pedidos que no eran
#[test]
fn un_registro_malo_no_le_manda_nada_raro() {
    for malo in ["", "{", "[]", "[[33,512]]", "[[33,512,512,[0]]]", "[[161,9999,7,[1,2]]]", "[[33,512,512,[999,0]]]"] {
        let mut o = Originales(vec![(0x21, 512, 512, vec![1, 2])]);
        o.retomar(malo);
        assert_eq!(o.0, [(0x21, 512, 512, vec![1, 2])], "{malo}");
    }
}

// ---------- BitPerfect ----------

use crate::pruebas_cadena::{decodificado, fuente, wav, wav_24};
use crate::salida::plan::PlanSalida;
use crate::sesion::{correr_cadena, Fuente, Sesion};

fn de_24(hz: u32, frames: usize, semilla: usize) -> Vec<u8> {
    // Empieza fuerte: una entrada poco a poco se notaría en la primera muestra
    wav_24(hz, &(0..frames).map(|i| (((i + semilla) * 7_919 + 8_000_000) % 16_777_216) as f64 / 8_388_608.0 - 1.0).collect::<Vec<_>>())
}

/// Las canciones, una tras otra, con la sesión de verdad y un DAC de mentira. `en_medio`: mientras suenan
fn tocar(e: &Arc<Exclusivo>, detener: bool, mut canciones: Vec<Fuente>, en_medio: impl FnOnce(&Sesion)) -> Arc<Sesion> {
    let s = Sesion::nueva(crate::salida::Backend::Usb, crate::remuestreo::Remuestreador::Ninguno);
    let modos: Vec<(u8, u32)> = serde_json::from_value(e.estado()["modos"].clone()).unwrap();
    let frecuencias_dac = serde_json::from_value(e.estado()["frecuencias"].clone()).unwrap();
    s.fijar_plan(Some(PlanSalida { mezclador_hz: Some(48_000), bits_24: true, frecuencias_dac, modos_dac: modos, detener_si_no_cabe: detener, ..Default::default() }));
    let primera = canciones.remove(0);
    if let Some(sig) = canciones.pop() { s.preparar_siguiente(sig); }
    let (s2, e2) = (s.clone(), e.clone());
    let h = std::thread::spawn(move || correr_cadena(s2, primera, &|| None, &mut |p, l, c| abrir(e2.clone(), p, l, c)));
    en_medio(&s);
    let ini = std::time::Instant::now();
    while !h.is_finished() { assert!(ini.elapsed().as_secs() < 30, "no terminó"); std::thread::sleep(Duration::from_millis(2)); }
    h.join().unwrap();
    s
}

/// `v` sin el silencio que manda el DAC antes, después y mientras se reabre
fn contiene(v: &[i32], cancion: &[i32]) -> bool { v.windows(cancion.len()).any(|x| x == cancion) }

/// De la primera muestra a la última: lo que recibe el USB es el archivo, y cada canción va en sus bits y su frecuencia. Y Core lo comprueba solo
#[test]
fn en_bitperfect_el_usb_recibe_el_archivo() {
    let (p, visto) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
    assert_eq!(e.estado()["modos"], serde_json::json!([[24, 48_000], [24, 96_000], [16, 44_100], [16, 48_000]]));
    let (a, b) = (de_24(96_000, 60_000, 0), wav(44_100, 50_000, 5, None));
    let (ea, eb) = (decodificado(&a, "wav"), decodificado(&b, "wav"));
    let s = tocar(&e, false, vec![fuente(1, a, "wav"), fuente(2, b, "wav")], |_| ());
    assert_eq!(s.cadena()["formato_entregado"], "ENTERO_16");
    let v = visto.lock().unwrap();
    assert_eq!(v.hechos.iter().filter(|h| h.starts_with("alterno")).map(String::as_str).collect::<Vec<_>>()[3..], ["alterno 1.0", "alterno 1.2", "alterno 1.0", "alterno 1.1"], "24 bits a 96, y 16 a 44.1");
    let m: Vec<i32> = v.muestras.iter().map(|x| x << 8).collect();
    assert!(contiene(&m, &ea), "la de 24 bits");
    assert!(contiene(&m, &eb), "la de 16");
    let [iguales, distintas, _] = e.comprobado();
    assert_eq!(distintas, 0);
    // Todo, menos el último tramo de cada una, que no se llena
    let enteras = |x: &[i32]| x.len() as u64 / bufer::TRAMO * bufer::TRAMO;
    assert_eq!(iguales, enteras(&ea) + enteras(&eb));
}

/// Dos seguidas con el mismo formato: sin cerrar la salida, sin una muestra de más, y comprobadas también en la unión
#[test]
fn en_bitperfect_sigue_el_gapless() {
    let (p, visto) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
    let (a, b) = (de_24(48_000, 40_001, 0), de_24(48_000, 40_000, 99));
    let juntas = [decodificado(&a, "wav"), decodificado(&b, "wav")].concat();
    tocar(&e, false, vec![fuente(1, a, "wav"), fuente(2, b, "wav")], |_| ());
    assert!(contiene(&visto.lock().unwrap().muestras.iter().map(|x| x << 8).collect::<Vec<_>>(), &juntas));
    assert_eq!(e.comprobado(), [juntas.len() as u64 / bufer::TRAMO * bufer::TRAMO, 0, 0]);
}

/// Al buscar no hay fundidos: todo lo que suena, antes y después, son pedazos del archivo tal cual
#[test]
fn en_bitperfect_buscar_no_cambia_ni_una_muestra() {
    let (p, visto) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
    let a = de_24(48_000, 400_000, 0);
    let original = decodificado(&a, "wav");
    let s = tocar(&e, false, vec![fuente(1, a, "wav")], |s| {
        let ini = std::time::Instant::now();
        while s.posicion_ms() < 300 { assert!(ini.elapsed().as_secs() < 10); std::thread::sleep(Duration::from_millis(1)); }
        assert!(s.buscar(6_000));
    });
    let m: Vec<i32> = visto.lock().unwrap().muestras.iter().map(|x| x << 8).collect();
    let desde = m.iter().position(|x| *x != 0).unwrap();
    let hasta = m[desde..].windows(200).position(|w| w.iter().all(|x| *x == 0)).unwrap() + desde;
    assert_eq!(m[desde..hasta], original[..hasta - desde], "hasta el corte");
    // Entra a lo más 20 ms después de donde se pidió, y llega entera al final
    let fin = m.iter().rposition(|x| *x != 0).unwrap() + 1;
    let otra = fin - m[..fin].iter().rev().zip(original.iter().rev()).take_while(|(x, y)| x == y).count();
    let entro = original.len() - (fin - otra);
    assert!((6 * 96_000..=6 * 96_000 + 20 * 96).contains(&entro), "entró en {entro}");
    assert!(m[hasta..otra].iter().all(|x| *x == 0), "en medio, silencio");
    assert_eq!(e.comprobado()[1], 0);
    assert_eq!(s.cadena()["cambios"], serde_json::json!([]));
}

/// Una muestra cambiada en cualquier parte se nota. Sin esto, «0 distintas» no diría nada
#[test]
fn una_muestra_cambiada_se_nota() {
    let (p, _) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
    let originales: Vec<i32> = (0..20_480).map(|i| (i * 7_919 % 8_000_000) << 8).collect();
    let mut datos: Vec<f64> = originales.iter().map(|x| *x as f64 / 2_147_483_648.0).collect();
    datos[10_000] += 1.0 / 8_388_608.0;
    let (mut w, mut l) = bufer::crear(40_960, FRECUENCIA);
    l.fijar_intacta(true);
    assert_eq!(w.escribir_con(&datos, false, Some(&originales)), 20_480);
    let c = Arc::new(Compartido::nuevo(Default::default()));
    c.listo.store(true, Relaxed);
    let (flujo, _) = abrir(e.clone(), PETICION, l, c.clone()).unwrap();
    while c.posicion_frames.load(Relaxed) < 10_240 { std::thread::sleep(Duration::from_millis(1)); }
    drop(flujo);
    assert_eq!(e.comprobado(), [20_480 - bufer::TRAMO, bufer::TRAMO, 0]);
}

/// Una que el DAC no tiene: se convierte, y no se compara con el archivo; o, si así se pidió, no suena y se dice
#[test]
fn si_el_dac_no_la_acepta() {
    let sonar = |detener: bool, canciones: Vec<Fuente>| {
        let (p, visto) = falso(true, usize::MAX);
        let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
        let s = tocar(&e, detener, canciones, |_| ());
        let suena = visto.lock().unwrap().muestras.iter().filter(|x| **x != 0).count();
        (serde_json::to_value(s.informe()).unwrap(), s.cadena()["cambios"].clone(), e.comprobado(), suena)
    };
    let (_, cambios, comprobado, suena) = sonar(false, vec![fuente(1, de_24(88_200, 30_000, 0), "wav")]);
    assert_eq!((cambios, comprobado), (serde_json::json!(["REMUESTREO"]), [0, 0, 0]));
    assert!(suena > 30_000);
    let (informe, _, _, suena) = sonar(true, vec![fuente(1, de_24(88_200, 30_000, 0), "wav")]);
    assert!(informe.to_string().contains("DAC_NO_ACEPTA") && informe.to_string().contains("El DAC no acepta 88200 Hz"), "{informe}");
    assert_eq!(suena, 0);
    // La que sí cabe suena entera, y se detiene en la otra: por la frecuencia (que se convertiría a la misma) o por los bits
    for otra in [de_24(24_000, 30_000, 0), de_24(44_100, 30_000, 0)] {
        let a = de_24(48_000, 30_000, 0);
        let entera = decodificado(&a, "wav").iter().filter(|x| **x != 0).count();
        let (informe, _, comprobado, suena) = sonar(true, vec![fuente(1, a, "wav"), fuente(2, otra, "wav")]);
        assert!(informe.to_string().contains("DAC_NO_ACEPTA"));
        assert_eq!((suena, comprobado[1]), (entera, 0));
    }
}

/// Al saltar a media canción se callaba de golpe y el DAC se quedaba sin nada: tronaba. Ahora calla en lo más callado de los siguientes 20 ms, sin cambiar una muestra, y
/// el silencio sigue hasta la otra, por el mismo flujo y sin tocar el DAC
#[test]
fn al_saltar_no_se_corta_de_golpe() {
    let onda = |k: usize| ((k / 2) as f64 * std::f64::consts::TAU * 100.0 / FRECUENCIA as f64).cos() * 0.9;
    for (intacta, mayor) in [(true, 0.02), (false, 0.02)] {
        let (p, visto) = falso(true, usize::MAX);
        let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
        let toca = |cuantos: u64| {
            let (mut escritor, mut l) = bufer::crear(192_000, FRECUENCIA);
            l.fijar_intacta(intacta);
            escritor.escribir(&(0..192_000).map(|k| (onda(k) * 8_388_608.0).round() / 8_388_608.0).collect::<Vec<_>>(), false);
            let c = Arc::new(Compartido::nuevo(Default::default()));
            c.listo.store(true, Relaxed);
            let (flujo, _) = abrir(e.clone(), PETICION, l, c.clone()).unwrap();
            while c.posicion_frames.load(Relaxed) < cuantos { std::thread::sleep(Duration::from_millis(1)); }
            drop(flujo);
        };
        toca(20_000);
        let (hechos, primera) = { let v = visto.lock().unwrap(); (v.hechos.len(), v.muestras.len()) };
        toca(20_000);
        let v = visto.lock().unwrap();
        assert_eq!(v.hechos.len(), hechos, "el DAC no se tocó");
        assert_eq!(v.flujos, 1, "la segunda sigue por el flujo de la primera");
        let m = sin_silencio(&v.muestras[..primera]);
        let ultima = m.last().unwrap().abs() as f64 / 8_388_608.0;
        assert!(ultima < mayor, "calló en {ultima}");
        if intacta { assert!(m.iter().enumerate().all(|(k, x)| *x == (onda(k) * 8_388_608.0).round() as i32), "ni una muestra cambiada"); }
        assert!(v.muestras[primera - EN_CAMINO_CALLADO * 480..primera].iter().all(|x| *x == 0), "y detrás, silencio");
    }
}

/// Andrew, 29 dic 2026: «se desconecta» al saltar. Un envío que falla con el DAC todavía ahí no es una desconexión: se pone todo otra vez y sigue
#[test]
fn un_envio_que_falla_no_es_una_desconexion() {
    let (p, visto) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p.clone(), "").unwrap();
    p.traspies.store(30, Relaxed);
    let c = sonar(&e, 48_000);
    assert_eq!((c.error_backend.load(Relaxed), e.recuperados(), e.motivo().as_str()), (0, 1, "ENOENT"));
    assert_eq!(c.posicion_frames.load(Relaxed), 48_000);
    let v = visto.lock().unwrap();
    assert_eq!(v.hechos.iter().filter(|h| *h == "alterno 1.2").count(), 2, "se volvió a poner");
    assert!(v.con_db.iter().all(|d| *d <= -40 * 256), "y el volumen también, antes de sonar");
}

/// Un tropiezo al entrar no deja al DAC sin su volumen toda la sesión: así, BitPerfect nunca era intacto. Y si de verdad no lo tiene, se dice por qué
#[test]
fn un_tropiezo_al_entrar_no_quita_el_volumen_del_dac() {
    let (p, _) = falso(true, usize::MAX);
    // Las dos primeras lecturas del nivel son de la foto; después no contesta dos veces
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p.clone(), "").unwrap();
    let k = e.perilla.as_ref().unwrap();
    p.tropiezos.store(4, Relaxed);
    assert_eq!(k.poner(p.as_ref(), -30.0), Ok(()));
    p.tropiezos.store(u32::MAX, Relaxed);
    assert!(k.poner(p.as_ref(), -30.0).unwrap_err().contains("no contestó"));
    assert!(e.quien_baja().starts_with("el DAC da de -50.0 a 0.0 dB, va en -40.0 y Nepantla baja 0.0 dB"), "{}", e.quien_baja());
    let (p, _) = falso(false, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
    assert!(e.quien_baja().contains("se le pidió -40.0 dB y contestó 0.0"), "{}", e.quien_baja());
}

/// El registro dice, de cada canción, si va intacta y, si no, por qué: todas iban por BitperfectXMixed sin que se supiera el motivo
#[test]
fn el_registro_dice_por_que_no_va_intacta() {
    for (hz, dice) in [(48_000, "BitPerfect: esta canción llega intacta al DAC"), (88_200, "Va por BitperfectXMixed, por: REMUESTREO")] {
        let (p, _) = falso(true, usize::MAX);
        let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p, "").unwrap();
        let s = tocar(&e, false, vec![fuente(1, de_24(hz, 200_000, 0), "wav")], |_| ());
        let informe = serde_json::to_string(&s.informe()).unwrap();
        assert!(informe.contains(dice), "{informe}");
    }
}

/// El Echo-BP, 29 dic 2026: se apagó al cambiarle el alterno. No se prueba otra frecuencia con uno que ya no está, y se dice qué pasó
#[test]
fn si_se_apaga_al_cambiar_se_dice() {
    let (p, _) = falso(true, usize::MAX);
    let e = Exclusivo::preparar(&super::super::pruebas::uac1(), p.clone(), "").unwrap();
    p.muere_al_cambiar.store(true, Relaxed);
    let (_, l) = bufer::crear(8, 96_000);
    let error = abrir(e.clone(), Peticion { frecuencia: 96_000, ..PETICION }, l, Arc::new(Compartido::nuevo(Default::default()))).err().unwrap();
    assert_eq!((error.codigo.as_ref(), &e.estado()["perdido"]), ("USB_DESCONECTADO", &serde_json::json!(true)));
    assert!(e.motivo().contains("Protocol error"));
}

/// Al buscar, lo que sonaba se apaga en 20 ms aunque cada envío sea de 5: antes se apretaba en uno
#[test]
fn al_buscar_se_apaga_en_varios_envios() {
    let (mut escritor, mut l) = bufer::crear(96_000, FRECUENCIA);
    escritor.escribir(&vec![0.5; 48_000], false);
    let c = Compartido::nuevo(Default::default());
    c.listo.store(true, Relaxed);
    c.fundido_frames.store(960, Relaxed);
    let mut todo = vec![];
    let mut pedir = |c: &Compartido| { let mut d = [0i32; 480]; crate::salida::llenar(&mut d, &mut l, c); todo.extend(d); };
    pedir(&c);
    c.descartar.store(true, Relaxed);
    for falta in [true, true, true, false] { pedir(&c); assert_eq!(c.descartar.load(Relaxed), falta); }
    let m = &todo[480..];
    assert!(m.windows(3).all(|w| (0..=(1 << 30) / 500).contains(&(w[0] - w[2]))), "baja parejo");
    assert_eq!((m.last(), c.posicion_frames.load(Relaxed)), (Some(&0), 240 + 960));
}

// ---------- Solo la interfaz de salida: suelta al pausar ----------

fn solo_salida(p: &Arc<Falso>) -> Arc<Exclusivo> {
    p.solo.store(true, Relaxed);
    let e = Exclusivo::preparar_con(&super::super::pruebas::uac1(), p.clone(), "", true).unwrap();
    e.soltar(false);
    e
}
fn hasta(que: &dyn Fn() -> bool) { let ini = Instant::now(); while !que() { assert!(ini.elapsed().as_secs() < 6, "no pasó"); std::thread::sleep(Duration::from_millis(1)); } }
/// Una música en que cada muestra es distinta y ninguna es silencio
fn escalera(n: usize) -> Vec<i32> { (1..=n as i32).collect() }
fn poner_a_sonar(e: &Arc<Exclusivo>, musica: &[i32]) -> (Box<dyn FlujoActivo>, Arc<Compartido>) {
    let (mut w, mut l) = bufer::crear(musica.len() + 2, FRECUENCIA);
    l.fijar_intacta(true);
    w.escribir(&musica.iter().map(|x| *x as f64 / 8_388_608.0).collect::<Vec<_>>(), false);
    let c = Arc::new(Compartido::nuevo(Default::default()));
    c.listo.store(true, Relaxed);
    (abrir(e.clone(), PETICION, l, c.clone()).unwrap().0, c)
}

/// Andrew, 30 dic 2026: al pausar, el DAC vuelve al sistema. Se le devuelve como estaba, no se le habla mientras tanto, y al seguir no falta ni una muestra
#[test]
fn al_pausar_suelta_el_dac() {
    let (p, visto) = falso(true, usize::MAX);
    visto.lock().unwrap().db = [0, -5 * 256, -5 * 256];
    let e = solo_salida(&p);
    assert_eq!((e.estado()["suelto"].clone(), &visto.lock().unwrap().hechos.last().unwrap()[..]), (true.into(), "soltar 1"), "sin música, es de Android");
    let musica = escalera(200_000);
    let (flujo, c) = poner_a_sonar(&e, &musica);
    hasta(&|| c.posicion_frames.load(Relaxed) > 20_000);
    visto.lock().unwrap().hechos.clear();
    c.pausa.store(true, Relaxed);
    hasta(&|| p.suelto.load(Relaxed));
    assert_eq!(visto.lock().unwrap().hechos.last_chunk::<2>().unwrap(), &["alterno 1.0", "soltar 1"]);
    // Suelto, ni el hilo del volumen le habla (el DAC de mentira no lo deja). Lo que se bajó rige desde la primera muestra
    e.fijar_volumen(-4_500);
    e.ajustar_volumen();
    let sonadas = { let mut v = visto.lock().unwrap(); v.hechos.clear(); v.muestras.len() };
    c.pausa.store(false, Relaxed);
    hasta(&|| c.posicion_frames.load(Relaxed) == 100_000);
    drop(flujo);
    let v = visto.lock().unwrap();
    assert_eq!(v.hechos[..3], ["tomar 1", "alterno 1.0", "alterno 1.2"]);
    assert!(v.con_db[sonadas..].iter().all(|d| *d <= -45 * 256));
    assert_eq!(v.muestras.iter().copied().filter(|x| *x != 0).collect::<Vec<_>>(), musica);
    assert_eq!((c.error_backend.load(Relaxed), e.recuperados()), (0, 0));
}

/// Se acabó la música: tras la guardia también se suelta. Y al salir del modo ya no hay nada que devolver
#[test]
fn al_acabar_tambien_lo_suelta() {
    let (p, visto) = falso(true, usize::MAX);
    let e = solo_salida(&p);
    let (flujo, c) = poner_a_sonar(&e, &escalera(20_000));
    hasta(&|| c.posicion_frames.load(Relaxed) == 10_000);
    drop(flujo);
    assert!(!p.suelto.load(Relaxed), "la que sigue no espera a que se vuelva a tomar");
    hasta(&|| p.suelto.load(Relaxed));
    let hechos = visto.lock().unwrap().hechos.len();
    assert_eq!(e.devolver(), "");
    assert_eq!(visto.lock().unwrap().hechos.len(), hechos);
}

/// Otra app suena y Android quita el extremo: lo que iba en camino se repite, en orden, y no cuenta como perdido
#[test]
fn si_android_la_corta_se_repite_lo_que_falto() {
    let (p, visto) = falso(true, usize::MAX);
    let e = solo_salida(&p);
    p.traspies.store(120, Relaxed);
    p.pierde.store(20, Relaxed);
    let musica = escalera(200_000);
    let (flujo, c) = poner_a_sonar(&e, &musica);
    hasta(&|| c.posicion_frames.load(Relaxed) == 100_000);
    drop(flujo);
    assert_eq!((c.error_backend.load(Relaxed), e.recuperados(), e.fallidos.load(Relaxed)), (0, 1, 0));
    assert_eq!(visto.lock().unwrap().muestras.iter().copied().filter(|x| *x != 0).collect::<Vec<_>>(), musica);
}

/// Se pausa porque otra app va a sonar, y Android abre su salida antes de que se suelte: no se le quita
#[test]
fn si_android_ya_lo_usa_no_se_lo_quita() {
    let (p, visto) = falso(true, usize::MAX);
    let e = solo_salida(&p);
    p.pierde.store(5, Relaxed);
    let musica = escalera(200_000);
    let (flujo, c) = poner_a_sonar(&e, &musica);
    hasta(&|| c.posicion_frames.load(Relaxed) > 20_000);
    visto.lock().unwrap().hechos.clear();
    c.pausa.store(true, Relaxed);
    p.roba.store(true, Relaxed);
    hasta(&|| p.suelto.load(Relaxed));
    let robado = !p.roba.load(Relaxed);
    assert!(robado && !visto.lock().unwrap().hechos.iter().any(|h| h.starts_with("alterno")), "{:?}", visto.lock().unwrap().hechos);
    c.pausa.store(false, Relaxed);
    hasta(&|| c.posicion_frames.load(Relaxed) == 100_000);
    drop(flujo);
    assert_eq!(visto.lock().unwrap().muestras.iter().copied().filter(|x| *x != 0).collect::<Vec<_>>(), musica, "sigue donde se quedó");
}

/// Lo mismo en BitperfectXMixed: lo que no llegó era el final del fundido de la pausa. Al seguir no se repite, y la música entra desde el silencio
#[test]
fn si_android_la_corta_al_pausar_no_suena_lo_que_se_apagaba() {
    let (p, visto) = falso(true, usize::MAX);
    let e = solo_salida(&p);
    p.pierde.store(5, Relaxed);
    let (mut w, l) = bufer::crear(200_000, FRECUENCIA);
    w.escribir(&vec![0.5; 200_000], false);
    let c = Arc::new(Compartido::nuevo(Default::default()));
    c.listo.store(true, Relaxed);
    c.fundido_pausa_frames.store(4_800, Relaxed);
    let (flujo, _) = abrir(e.clone(), PETICION, l, c.clone()).unwrap();
    hasta(&|| c.posicion_frames.load(Relaxed) > 20_000);
    c.pausa.store(true, Relaxed);
    // El fundido ya se escribió, y sus últimos envíos siguen en camino
    hasta(&|| c.callado_por_pausa(false));
    p.roba.store(true, Relaxed);
    hasta(&|| p.suelto.load(Relaxed));
    assert!(!p.roba.load(Relaxed));
    let antes = visto.lock().unwrap().muestras.len();
    c.pausa.store(false, Relaxed);
    hasta(&|| c.posicion_frames.load(Relaxed) == 100_000);
    drop(flujo);
    let v = visto.lock().unwrap();
    let vuelta: Vec<i32> = v.muestras[antes..].iter().copied().skip_while(|x| *x == 0).step_by(2).take(4_000).collect();
    // Al volver solo sube: antes empezaba con lo que bajaba
    assert!(vuelta.windows(2).all(|x| x[1] >= x[0] - 2), "{:?}", vuelta.iter().step_by(100).collect::<Vec<_>>());
}

/// Andrew, 30 dic 2026: al volver de otra app se oía una saturación. Android cierra su salida unos 3 s después de su último sonido, y retomar el DAC antes
/// acababa en un corte. Al seguir se espera a que termine, y no falta ni una muestra
#[test]
fn al_volver_de_otra_app_espera_a_android() {
    let (p, visto) = falso(true, usize::MAX);
    let e = solo_salida(&p);
    let musica = escalera(200_000);
    let (flujo, c) = poner_a_sonar(&e, &musica);
    hasta(&|| c.posicion_frames.load(Relaxed) > 20_000);
    assert_eq!(e.espero_ms(), 0, "sin otra app no se espera");
    c.pausa.store(true, Relaxed);
    hasta(&|| p.suelto.load(Relaxed));
    *e.ajeno.lock().unwrap() = Ajeno::Suena;
    c.pausa.store(false, Relaxed);
    std::thread::sleep(Duration::from_millis(200));
    assert!(p.suelto.load(Relaxed), "la otra app sigue sonando");
    let ini = Instant::now();
    *e.ajeno.lock().unwrap() = Ajeno::Callo(ini);
    hasta(&|| !p.suelto.load(Relaxed));
    assert!(ini.elapsed() >= CIERRE_DE_ANDROID && e.espero_ms() >= 3_500, "{:?}", ini.elapsed());
    hasta(&|| c.posicion_frames.load(Relaxed) == 100_000);
    drop(flujo);
    assert_eq!(visto.lock().unwrap().muestras.iter().copied().filter(|x| *x != 0).collect::<Vec<_>>(), musica);
}

/// Una canción nueva con la otra app sonando. Si nunca se calla, tampoco se espera para siempre; y quien la detiene no espera
#[test]
fn si_la_otra_app_no_se_calla_suena_igual() {
    let (p, _) = falso(true, usize::MAX);
    let e = solo_salida(&p);
    *e.ajeno.lock().unwrap() = Ajeno::Suena;
    let musica = escalera(20_000);
    let ini = Instant::now();
    drop(poner_a_sonar(&e, &musica));
    assert!(ini.elapsed() < Duration::from_secs(1) && p.suelto.load(Relaxed));
    let (flujo, _c) = poner_a_sonar(&e, &musica);
    hasta(&|| !p.suelto.load(Relaxed));
    assert!(ini.elapsed() >= ESPERA_A_ANDROID);
    drop(flujo);
}

/// Pedido por Andrew: soltarlo al pausar se puede apagar
#[test]
fn sin_soltar_al_pausar_se_lo_queda() {
    let (p, visto) = falso(true, usize::MAX);
    p.solo.store(true, Relaxed);
    let e = Exclusivo::preparar_con(&super::super::pruebas::uac1(), p.clone(), "", true).unwrap();
    e.suelta.store(false, Relaxed);
    let musica = escalera(200_000);
    let (flujo, c) = poner_a_sonar(&e, &musica);
    hasta(&|| c.posicion_frames.load(Relaxed) > 20_000);
    c.pausa.store(true, Relaxed);
    std::thread::sleep(Duration::from_millis(500));
    // Una vez, al empezar: para ocupar a Android antes de tomarlo. Y ya no
    assert!(!p.suelto.load(Relaxed) && e.suelto() == (false, 1) && p.silencios.load(Relaxed) == 1);
    c.pausa.store(false, Relaxed);
    hasta(&|| c.posicion_frames.load(Relaxed) > 40_000);
    c.pausa.store(true, Relaxed);
    // Encenderlo en pausa rige ya
    e.suelta.store(true, Relaxed);
    hasta(&|| p.suelto.load(Relaxed));
    assert_eq!(p.silencios.load(Relaxed), 0);
    c.pausa.store(false, Relaxed);
    hasta(&|| c.posicion_frames.load(Relaxed) > 60_000);
    // Apagarlo sonando no corta la música: el silencio, desde la siguiente vez que se tome
    e.suelta.store(false, Relaxed);
    hasta(&|| c.posicion_frames.load(Relaxed) == 100_000);
    drop(flujo);
    assert_eq!((e.recuperados(), e.suelto().1, p.silencios.load(Relaxed)), (0, 2, 0));
    assert_eq!(visto.lock().unwrap().muestras.iter().copied().filter(|x| *x != 0).collect::<Vec<_>>(), musica);
}

/// Andrew, 30 dic 2026: apagar la pantalla, encenderla y desbloquear interrumpió la música cuatro veces en nueve segundos, y a la cuarta se daba el DAC por perdido
#[test]
fn varias_interrupciones_de_android_no_lo_pierden() {
    let (p, visto) = falso(true, usize::MAX);
    let e = solo_salida(&p);
    let musica = escalera(1_200_000);
    let (flujo, c) = poner_a_sonar(&e, &musica);
    for n in 1..=8 {
        hasta(&|| c.posicion_frames.load(Relaxed) > 0 && e.recuperados() == n - 1);
        std::thread::sleep(VOLVIO + Duration::from_millis(200));
        p.traspies.store(5, Relaxed);
        hasta(&|| e.recuperados() == n || c.error_backend.load(Relaxed) != 0);
        assert_eq!(c.error_backend.load(Relaxed), 0, "a la {n}");
    }
    c.pausa.store(true, Relaxed);
    drop(flujo);
    assert!(!e.perdido.load(Relaxed));
    let sono: Vec<_> = visto.lock().unwrap().muestras.iter().copied().filter(|x| *x != 0).collect();
    assert!(sono.len() > 10 && sono[..] == musica[..sono.len()], "no falta nada en medio");
}

/// USB Audio 2: el reloj no es de la salida. Si no contesta así, se dice al entrar, y la app toma todo el DAC como antes
#[test]
fn sin_poder_mover_el_reloj_no_entra_asi() {
    for mudo in [true, false] {
        let p = Arc::new(Falso { mudo_por_ahi: mudo, uac2: true, ..Arc::into_inner(falso(true, usize::MAX).0).unwrap() });
        p.solo.store(true, Relaxed);
        let e = Exclusivo::preparar_con(&super::super::pruebas::uac2(), p.clone(), "", true);
        assert_eq!(e.is_err(), mudo);
        assert_eq!(p.reloj.load(Relaxed), 48_000);
    }
}

/// Sin volumen propio, el que baja es Nepantla: moverlo en pausa rige en la primera muestra, aunque el DAC esté suelto
#[test]
fn en_pausa_el_volumen_de_nepantla_se_mueve() {
    let (p, _) = falso(false, usize::MAX);
    let e = solo_salida(&p);
    assert_eq!(e.estado()["volumen_del_dac"], false);
    assert!(e.quien_baja().starts_with("Nepantla baja 40.0 dB") && !e.volumen_se_mueve(), "{}", e.quien_baja());
    e.fijar_volumen(0);
    e.ajustar_volumen();
    assert!(e.volumen_se_mueve());
    for _ in 0..60 { e.ajustar_volumen(); }
    assert!(!e.baja_el_volumen() && !e.volumen_se_mueve() && e.quien_baja().starts_with("al máximo, sin que Nepantla baje nada"));
}

/// Un DAC asíncrono (la salida de 24 bits de `uac1`) que va 1000 partes por millón más rápido. Las muestras son las mismas; solo cambia cuántas van por paquete
#[test]
fn al_asincrono_se_le_sigue_el_ritmo() {
    let pide = |hz: f64| { let b = ((hz / 1000.0 * 16384.0).round() as u32).to_le_bytes(); [b[0], b[1], b[2]] };
    let suena = |pide: Option<[u8; 3]>, seguir: bool| {
        let (p, visto) = falso(true, usize::MAX);
        let p = Arc::new(Falso { pide, visto: visto.clone(), ..Arc::into_inner(p).unwrap() });
        let e = solo_salida(&p);
        e.seguir.store(seguir, Relaxed);
        let musica = escalera(400_000);
        let (flujo, c) = poner_a_sonar(&e, &musica);
        hasta(&|| c.posicion_frames.load(Relaxed) > 100_000);
        // Pausar lo suelta, y al volver lo oye otra vez
        c.pausa.store(true, Relaxed);
        hasta(&|| p.suelto.load(Relaxed));
        c.pausa.store(false, Relaxed);
        hasta(&|| c.posicion_frames.load(Relaxed) == 200_000);
        let ppm = e.estado()["retorno"]["ppm"].as_f64();
        drop(flujo);
        let v = visto.lock().unwrap();
        assert_eq!(v.muestras.iter().copied().filter(|x| *x != 0).collect::<Vec<_>>(), musica);
        (v.paquetes.iter().map(|b| b / 6).collect::<Vec<_>>(), ppm)
    };
    let (paquetes, ppm) = suena(Some(pide(48_048.0)), true);
    assert!((ppm.unwrap() - 1_000.0).abs() < 60.0, "{ppm:?}");
    assert!(paquetes.contains(&49) && paquetes.iter().all(|n| [48, 49].contains(n)));
    // Apagado, o si contesta cualquier cosa, como siempre
    for (pide, seguir) in [(Some(pide(48_048.0)), false), (Some([0xFF; 3]), true), (None, true)] {
        let (paquetes, ppm) = suena(pide, seguir);
        assert!(paquetes.iter().all(|n| *n == 48) && ppm.is_none());
    }
}

/// Con millonésimas salen los mismos paquetes que con la cuenta de antes, en enteros
#[test]
fn el_ritmo_de_los_demas_no_cambia() {
    for hz in descriptores::FRECUENCIAS {
        for por_segundo in [1_000u32, 2_000, 4_000, 8_000] {
            let (mut r, mut resto) = (Ritmo::nuevo(hz, por_segundo), 0u32);
            for _ in 0..20_000 { resto += hz; assert_eq!(r.siguiente(), resto / por_segundo); resto %= por_segundo; }
        }
    }
}

/// Como unos EarPods en un Motorola: la primera configuración es USB Audio 2, y Android usa la segunda, la básica de USB Audio 3. No contesta ni el reloj ni el
/// volumen: va todo a 48 kHz, sin pedirle nada
#[test]
fn en_la_basica_de_usb_audio_3_va_a_48() {
    let mut bytes = super::super::pruebas::uac2();
    bytes[17] = 2;
    let grupo = |perfil: u8| [vec![9, 2, 0, 0, 2, 2, 0, 0x80, 50], vec![8, 11, 0, 3, 1, perfil, 0x30, 0]].concat();
    let resto: Vec<u8> = [
        vec![9, 4, 0, 0, 0, 1, 1, 0x30, 0],
        vec![9, 4, 1, 0, 0, 1, 2, 0x30, 0],
        vec![9, 4, 1, 1, 1, 1, 2, 0x30, 0], vec![7, 5, 0x02, 0x0D, 0x20, 0x01, 1],
        vec![9, 4, 1, 2, 1, 1, 2, 0x30, 0], vec![7, 5, 0x02, 0x0D, 0xC0, 0x00, 1],
        // El micrófono
        vec![9, 4, 2, 1, 1, 1, 2, 0x30, 0], vec![7, 5, 0x83, 0x0D, 0x60, 0x00, 1],
    ].concat();
    let earpods = [bytes.clone(), grupo(0x24), resto.clone()].concat();
    let con = |configuracion: u8| {
        let (p, visto) = falso(true, usize::MAX);
        let p = Arc::new(Falso { mudo_por_ahi: true, uac2: true, configuracion, visto: visto.clone(), ..Arc::into_inner(p).unwrap() });
        p.solo.store(true, Relaxed);
        (p, visto)
    };
    let (p, visto) = con(2);
    let e = Exclusivo::preparar_con(&earpods, p.clone(), "", true).unwrap();
    let j = e.estado();
    assert_eq!((j["modos"].clone(), j["volumen_del_dac"].clone(), j["solo_salida"].clone()), (serde_json::json!([[24, 48_000], [16, 48_000]]), false.into(), true.into()));
    assert!(e.poner(44_100, 24).is_err());
    e.soltar(false);
    let musica = escalera(20_000);
    let (flujo, c) = poner_a_sonar(&e, &musica);
    hasta(&|| c.posicion_frames.load(Relaxed) == 10_000);
    drop(flujo);
    e.devolver();
    let v = visto.lock().unwrap();
    assert!(!v.hechos.iter().any(|h| h.starts_with("escribir") || h == "volumen"), "{:?}", v.hechos);
    // Suenan solo si Android ya estaba ocupado cuando se tomaron
    let en = |que: &str| v.hechos.iter().rposition(|h| h == que).unwrap();
    assert!(en("silencio") < en("tomar 1") && en("tomar 1") < en("alterno 1.1"), "{:?}", v.hechos);
    drop(v);
    // Si usa la primera, es el de siempre; y una que no se conoce no se adivina: se toma entero
    assert!(Exclusivo::preparar_con(&earpods, con(1).0, "", true).is_err());
    assert!(Exclusivo::preparar_con(&earpods, con(3).0, "", true).is_err());
    assert!(Exclusivo::preparar_con(&[bytes, grupo(0x01), resto].concat(), con(2).0, "", true).is_err());
    // Cortada en cualquier sitio, ni se cae ni se inventa otra frecuencia
    for n in 18..earpods.len() { if let Some(d) = descriptores::basica(&earpods[..n], 2) { assert!(d.salidas.iter().all(|s| s.interfaz == 1)); } }
}

/// Unos EarPods solo suenan con un silencio de Android abierto desde antes de tomarlos (Andrew, con la Sonda, 30 dic 2026). Al pausar se cierra, y se sueltan 3.5 s
/// después. Si se sigue antes, no se sueltan; y no falta ni una muestra
#[test]
fn a_los_earpods_se_les_tiene_a_android_ocupado() {
    let (p, visto) = falso(true, usize::MAX);
    let mut e = Arc::into_inner(solo_salida(&p)).unwrap();
    e.pide_silencio = true;
    let e = Arc::new(e);
    let abiertos = || p.silencios.load(Relaxed);
    let musica = escalera(400_000);
    let (flujo, c) = poner_a_sonar(&e, &musica);
    hasta(&|| c.posicion_frames.load(Relaxed) > 20_000);
    assert!(abiertos() == 1 && e.espero_ms() >= 500);
    // Una pausa corta: se vuelve a ocupar, sin soltarlo
    c.pausa.store(true, Relaxed);
    hasta(&|| abiertos() == 0);
    std::thread::sleep(Duration::from_millis(300));
    c.pausa.store(false, Relaxed);
    hasta(&|| abiertos() == 1);
    assert_eq!(e.suelto().1, 1);
    // Una de más de 2 s: Android puede estar cerrando su salida. Se suelta y se empieza de nuevo
    c.pausa.store(true, Relaxed);
    hasta(&|| abiertos() == 0);
    std::thread::sleep(Duration::from_millis(2_300));
    assert!(!p.suelto.load(Relaxed));
    c.pausa.store(false, Relaxed);
    hasta(&|| abiertos() == 1);
    assert_eq!(e.suelto().1, 2);
    hasta(&|| !p.suelto.load(Relaxed));
    // Y una larga
    let ini = Instant::now();
    c.pausa.store(true, Relaxed);
    hasta(&|| p.suelto.load(Relaxed));
    assert!(ini.elapsed() >= CIERRE_DE_ANDROID && abiertos() == 0);
    c.pausa.store(false, Relaxed);
    hasta(&|| c.posicion_frames.load(Relaxed) == 200_000);
    drop(flujo);
    let ini = Instant::now();
    e.devolver();
    assert!(ini.elapsed() >= CIERRE_DE_ANDROID && abiertos() == 0, "al salir, igual");
    assert_eq!(visto.lock().unwrap().muestras.iter().copied().filter(|x| *x != 0).collect::<Vec<_>>(), musica);
}

/// Se acabó la música y nadie sigue; y si Android no deja abrir el silencio, se intenta igual
#[test]
fn los_earpods_se_sueltan_al_acabar_la_musica() {
    for deja in [true, false] {
        let (p, _) = falso(true, usize::MAX);
        let mut e = Arc::into_inner(solo_salida(&p)).unwrap();
        e.pide_silencio = true;
        let e = Arc::new(e);
        if !deja { p.silencios.store(-1, Relaxed); }
        let (flujo, c) = poner_a_sonar(&e, &escalera(20_000));
        hasta(&|| c.posicion_frames.load(Relaxed) == 10_000);
        assert_eq!(e.motivo().is_empty(), deja);
        drop(flujo);
        std::thread::sleep(GUARDIA);
        hasta(&|| p.suelto.load(Relaxed));
        assert_eq!(p.silencios.load(Relaxed), if deja { 0 } else { -1 });
    }
}
