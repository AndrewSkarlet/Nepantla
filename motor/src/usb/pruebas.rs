//! DAC de mentira: descriptores armados aquí con la especificación, no copiados de un aparato.

use super::{consulta::*, descriptores::*};

fn con_largo(d: &[u8]) -> Vec<u8> { let mut v = vec![d.len() as u8 + 1]; v.extend(d); v }
fn aparato(usb: u16, partes: &[Vec<u8>]) -> Vec<u8> {
    let mut v = con_largo(&[1, usb as u8, (usb >> 8) as u8, 0, 0, 0, 64, 0x34, 0x12, 0x78, 0x56, 0, 1, 0, 0, 0, 1]);
    let total = 9 + partes.iter().map(|p| p.len()).sum::<usize>();
    v.extend(con_largo(&[2, total as u8, (total >> 8) as u8, 2, 1, 0, 0x80, 50]));
    partes.iter().for_each(|p| v.extend(p));
    v
}
fn interfaz(n: u8, alterno: u8, extremos: u8, subclase: u8, protocolo: u8) -> Vec<u8> { con_largo(&[4, n, alterno, extremos, 1, subclase, protocolo, 0]) }
fn hz(f: u32) -> [u8; 3] { let b = f.to_le_bytes(); [b[0], b[1], b[2]] }

/// UAC1: 16 y 24 bits, con micrófono, como unos audífonos USB
pub(super) fn uac1() -> Vec<u8> {
    let formato = |bytes: u8, bits: u8, l: &[u32]| { let mut v = vec![0x24, 2, 1, 2, bytes, bits, l.len() as u8]; l.iter().for_each(|f| v.extend(hz(*f))); con_largo(&v) };
    let mut mic = vec![0x24, 2, 1, 1, 2, 16, 1]; mic.extend(hz(48_000));
    aparato(0x0110, &[
        interfaz(0, 0, 0, 1, 0),
        con_largo(&[0x24, 1, 0, 1, 40, 0, 2, 1, 2]),
        con_largo(&[0x24, 2, 1, 1, 1, 0, 2, 3, 0, 0, 0]),         // entra por USB
        con_largo(&[0x24, 6, 2, 1, 1, 0x01, 0x02, 0x02, 0]),      // silencio para todos, volumen en cada canal
        con_largo(&[0x24, 3, 3, 2, 3, 0, 2, 0]),                  // sale a los audífonos
        con_largo(&[0x24, 2, 4, 1, 2, 0, 1, 0, 0, 0, 0]),         // micrófono
        con_largo(&[0x24, 6, 5, 4, 1, 0x03, 0]),
        con_largo(&[0x24, 3, 6, 1, 1, 0, 5, 0]),                  // y sale por USB
        interfaz(1, 0, 0, 2, 0),
        interfaz(1, 1, 1, 2, 0),
        con_largo(&[0x24, 1, 1, 1, 1, 0]), formato(2, 16, &[44_100, 48_000]),
        con_largo(&[5, 0x01, 0x09, 200, 0, 1, 0, 0]),
        interfaz(1, 2, 2, 2, 0),
        con_largo(&[0x24, 1, 1, 1, 1, 0]), formato(3, 24, &[48_000, 96_000]),
        con_largo(&[5, 0x01, 0x05, 0x46, 0x02, 1, 0, 0x81]), con_largo(&[5, 0x81, 0x01, 3, 0, 1, 2, 0]),
        interfaz(2, 0, 0, 2, 0),
        interfaz(2, 1, 1, 2, 0),
        con_largo(&[0x24, 1, 6, 1, 1, 0]), con_largo(&mic),
        con_largo(&[5, 0x82, 0x05, 100, 0, 1, 0, 0]),
    ])
}

/// UAC2: 32 bits y DSD, con selector de reloj
pub(super) fn uac2() -> Vec<u8> {
    let general = |formatos: u32| { let f = formatos.to_le_bytes(); con_largo(&[0x24, 1, 1, 0, 1, f[0], f[1], f[2], f[3], 2, 3, 0, 0, 0, 0]) };
    let extremos = || [con_largo(&[5, 0x01, 0x05, 0x00, 0x0C, 1]), con_largo(&[5, 0x81, 0x11, 4, 0, 4])].concat();
    aparato(0x0200, &[
        interfaz(0, 0, 0, 1, 0x20),
        con_largo(&[0x24, 1, 0, 2, 1, 60, 0, 0]),
        con_largo(&[0x24, 0x0A, 9, 3, 7, 0, 0]), con_largo(&[0x24, 0x0A, 10, 3, 7, 0, 0]),
        con_largo(&[0x24, 0x0B, 11, 2, 9, 10, 3, 0]),
        con_largo(&[0x24, 2, 1, 1, 1, 0, 11, 2, 3, 0, 0, 0, 0, 0, 0, 0]),
        con_largo(&[0x24, 6, 2, 1, 0x0F, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]),
        con_largo(&[0x24, 3, 3, 2, 3, 0, 2, 11, 0, 0, 0]),
        interfaz(1, 0, 0, 2, 0x20),
        interfaz(1, 1, 2, 2, 0x20), general(1), con_largo(&[0x24, 2, 1, 4, 32]), extremos(),
        interfaz(1, 2, 2, 2, 0x20), general(1 << 31), con_largo(&[0x24, 2, 1, 4, 32]), extremos(),
    ])
}

/// Contesta como el aparato; anota lo que se le pidió
struct DacDeMentira { uac2: bool, frecuencias: Vec<(u32, u32, u32)>, pedidos: Vec<(u8, u8, u16, u16)>, mudo: bool }

impl Control for DacDeMentira {
    fn leer(&mut self, tipo: u8, pedido: u8, valor: u16, indice: u16, donde: &mut [u8]) -> Result<usize, String> {
        self.pedidos.push((tipo, pedido, valor, indice));
        if self.mudo { return Err("EBUSY".into()); }
        let r: Vec<u8> = match (self.uac2, pedido, valor >> 8, indice >> 8) {
            (true, 1, 1, 11) => vec![2],
            (true, 1, 1, 10) => 48_000u32.to_le_bytes().to_vec(),
            (true, 2, 1, 10) => [(self.frecuencias.len() as u16).to_le_bytes().to_vec(), self.frecuencias.iter().flat_map(|r| [r.0, r.1, r.2]).flat_map(u32::to_le_bytes).collect()].concat(),
            (true, 1, 2, 2) => (-20 * 256i16).to_le_bytes().to_vec(),
            (true, 2, 2, 2) => [1i16, -127 * 256, 0, 128].iter().flat_map(|v| v.to_le_bytes()).collect(),
            (true, 1, 1, 2) => vec![0],
            (false, 0x81, 2, 2) => i16::MIN.to_le_bytes().to_vec(),
            (false, 0x82, 2, 2) => (-60 * 256i16).to_le_bytes().to_vec(),
            (false, 0x83, 2, 2) => (6 * 256i16).to_le_bytes().to_vec(),
            (false, 0x84, 2, 2) => 256i16.to_le_bytes().to_vec(),
            _ => return Err("EPIPE".into()),
        };
        let n = r.len().min(donde.len());
        donde[..n].copy_from_slice(&r[..n]);
        Ok(n)
    }
}
fn dac(uac2: bool) -> DacDeMentira { DacDeMentira { uac2, frecuencias: vec![(44_100, 44_100, 0), (48_000, 48_000, 0), (96_000, 384_000, 0)], pedidos: vec![], mudo: false } }

#[test]
fn uno_de_clase_1() {
    let d = leer(&uac1()).unwrap();
    assert_eq!((d.fabricante, d.producto, d.usb, d.clase, d.interfaz_control, d.graba), (0x1234, 0x5678, 0x0110, Clase::Uac1, 0, true));
    assert_eq!(d.salidas.iter().map(|s| (s.alterno, s.bits, s.bytes_por_muestra)).collect::<Vec<_>>(), [(1, 16, 2), (2, 24, 3)], "sin el alterno vacío ni el micrófono");
    let s = &d.salidas[1];
    assert_eq!((s.canales, s.formato, &s.frecuencias), (2, Formato::Pcm, &Frecuencias::Lista(vec![48_000, 96_000])));
    assert_eq!((s.extremo.direccion, s.extremo.sincronia, s.extremo.max_bytes), (1, Sincronia::Asincrono, 0x246));
    assert_eq!(s.retorno.map(|r| r.direccion), Some(0x81));
    assert_eq!(s.volumen, [Volumen { unidad: 2, canales: vec![1, 2], silencio: vec![0] }], "el del micrófono no");
    assert_eq!(compatible(&d, None), Compatible { si: Some(true), motivo: "24 bits, estéreo, a 48, 96 kHz".into(), frecuencias: vec![48_000, 96_000] });
    let c = consultar(&d, &mut dac(false));
    assert_eq!(c.volumen[0], NivelDac { unidad: 2, canal: 1, actual_db: None, minimo_db: -60.0, maximo_db: 6.0, paso_db: 1.0, silenciado: None });
    assert_eq!((c.volumen.len(), c.errores.len()), (2, 0));
}

#[test]
fn uno_de_clase_2() {
    let d = leer(&uac2()).unwrap();
    assert_eq!((d.clase, d.graba, d.salidas.len()), (Clase::Uac2, false, 2));
    assert_eq!((d.salidas[0].formato, d.salidas[1].formato), (Formato::Pcm, Formato::Dsd));
    assert_eq!(d.salidas[0].frecuencias, Frecuencias::DelReloj(11));
    assert_eq!(d.salidas[0].extremo.max_bytes, 1024 * 2, "dos transacciones por microtrama");
    assert_eq!(compatible(&d, None).si, None, "no se inventa: falta preguntar");
    let mut m = dac(true);
    let c = consultar(&d, &mut m);
    let r = &c.relojes[&11];
    assert_eq!((r.actual, r.rangos.len()), (Some(48_000), 3));
    assert!(r.acepta(48_000) && r.acepta(192_000) && !r.acepta(88_200));
    assert_eq!(c.volumen, [NivelDac { unidad: 2, canal: 0, actual_db: Some(-20.0), minimo_db: -127.0, maximo_db: 0.0, paso_db: 0.5, silenciado: Some(false) }]);
    assert_eq!(compatible(&d, Some(&c)).si, Some(true));
    assert!(m.pedidos.iter().all(|p| p.0 == 0xA1), "solo lecturas");
    m.frecuencias = vec![(44_100, 44_100, 0)];
    assert_eq!(compatible(&d, Some(&consultar(&d, &mut m))).frecuencias, [44_100]);
    m.frecuencias = vec![(8_000, 16_000, 0)];
    assert_eq!(compatible(&d, Some(&consultar(&d, &mut m))).si, Some(false));
}

/// Los dos DAC de Andrew, como dicen sus lecturas (docs/ESTADO-usb.md), y los casos en que hay que escoger
#[test]
fn en_que_bits_y_a_que_frecuencias() {
    let base = leer(&uac1()).unwrap();
    let con = |l: &[(u8, u8, &[u32])]| {
        let mut d = base.clone();
        d.salidas = l.iter().map(|(bits, bytes, hz)| Salida { bits: *bits, bytes_por_muestra: *bytes, frecuencias: Frecuencias::Lista(hz.to_vec()), ..base.salidas[1].clone() }).collect();
        let (b, m) = modos(&d, None);
        (b, m.iter().map(|m| (m.hz, m.salida)).collect::<Vec<_>>())
    };
    assert_eq!(con(&[(24, 3, &[44_100, 48_000]), (16, 2, &[44_100, 48_000])]), (24, vec![(44_100, 0), (48_000, 0)]));
    assert_eq!(con(&[(16, 2, &[44_100, 48_000, 96_000]), (24, 3, &[44_100, 48_000, 96_000])]), (24, vec![(44_100, 1), (48_000, 1), (96_000, 1)]));
    assert_eq!(con(&[(24, 4, &[48_000, 96_000]), (32, 4, &[48_000, 96_000])]).0, 32, "empatan: los mayores");
    assert_eq!(con(&[(24, 4, &[48_000, 96_000]), (32, 4, &[48_000])]), (24, vec![(48_000, 0), (96_000, 0)]), "el que tiene más frecuencias");
    assert_eq!(con(&[(16, 2, &[48_000])]), (16, vec![(48_000, 0)]), "solo 16");
    assert_eq!(con(&[(20, 3, &[48_000])]).1, [], "no se sabe mandar");
}

#[test]
fn si_no_contesta_se_dice() {
    let d = leer(&uac2()).unwrap();
    let c = consultar(&d, &mut DacDeMentira { mudo: true, ..dac(true) });
    assert!(c.relojes.is_empty() && c.volumen.is_empty() && c.errores.iter().all(|e| e.contains("EBUSY")) && c.errores.len() == 2);
    assert_eq!(compatible(&d, Some(&c)).si, None);
}

/// Lo que manda el aparato no es de fiar: cortado en cualquier byte, o con cualquiera cambiado
#[test]
fn lo_roto_no_truena() {
    for bueno in [uac1(), uac2()] {
        for n in 0..bueno.len() { let _ = leer(&bueno[..n]); }
        for i in 0..bueno.len() {
            for x in [0, 1, 2, 9, 0x24, 0x7F, 0xFF] {
                let mut b = bueno.clone();
                b[i] = x;
                if let Ok(d) = leer(&b) { let c = consultar(&d, &mut dac(true)); compatible(&d, Some(&c)); }
            }
        }
    }
    assert!(leer(&[]).is_err());
}

/// Los nombres que lee UsbDac.kt
#[test]
fn el_json_que_lee_la_app() {
    let j = super::leer(&uac1());
    let s = &j["dac"]["salidas"][1];
    assert_eq!((s["formato"].as_str(), s["extremo"]["sincronia"].as_str()), (Some("PCM"), Some("ASINCRONO")));
    assert_eq!(s["frecuencias"]["LISTA"], serde_json::json!([48_000, 96_000]));
    assert_eq!((j["dac"]["clase"].as_str(), j["compatible"]["si"].as_bool(), s["volumen"][0]["canales"][0].as_u64()), (Some("Uac1"), Some(true), Some(1)));
    let j = super::consultar(&uac2(), &mut dac(true));
    assert_eq!(j["dac"]["salidas"][0]["frecuencias"]["DEL_RELOJ"], 11);
    assert_eq!(j["consulta"]["relojes"]["11"]["rangos"][2], serde_json::json!([96_000, 384_000, 0]));
    assert_eq!(j["consulta"]["volumen"][0]["actual_db"], -20.0);
    assert!(super::leer(&uac2())["compatible"]["si"].is_null());
    assert_eq!(super::leer(&[1, 2, 3])["error"]["codigo"], "USB_DESCRIPTORES");
}
