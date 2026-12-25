//! Lo que hay que preguntarle al DAC: sus frecuencias (UAC2) y su volumen. Son pedidos de lectura: no cambian nada.

use std::collections::{BTreeMap, HashSet};

use serde::Serialize;

use super::descriptores::{Clase, Dac, Frecuencias};

/// Un pedido de control: `tipo` (bmRequestType), `pedido` (bRequest), `valor` e `indice`. Devuelve cuántos bytes llegaron
pub trait Control {
    fn leer(&mut self, tipo: u8, pedido: u8, valor: u16, indice: u16, donde: &mut [u8]) -> Result<usize, String>;
}

/// Lectura, de clase, a una interfaz
const LECTURA: u8 = 0xA1;
const CUR: u8 = 0x01;
const RANGE: u8 = 0x02;
/// Un DAC mal hecho no debe pedir memoria sin fin
const MAXIMO_RANGOS: usize = 64;

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize)]
pub struct Reloj {
    /// La de ahora
    pub actual: Option<u32>,
    /// (mínima, máxima, paso). Con mínima = máxima es una sola
    pub rangos: Vec<(u32, u32, u32)>,
}

impl Reloj {
    pub fn acepta(&self, hz: u32) -> bool {
        self.rangos.iter().any(|&(a, b, paso)| (a..=b).contains(&hz) && (paso == 0 || (hz - a).is_multiple_of(paso)))
    }
}

/// En dB, de un canal (0 = todos)
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct NivelDac { pub unidad: u8, pub canal: u8, pub actual_db: Option<f64>, pub minimo_db: f64, pub maximo_db: f64, pub paso_db: f64, pub silenciado: Option<bool> }

#[derive(Debug, Clone, Default, PartialEq, Serialize)]
pub struct Consulta {
    pub relojes: BTreeMap<u8, Reloj>,
    pub volumen: Vec<NivelDac>,
    /// Lo que no contestó
    pub errores: Vec<String>,
}

/// En pasos de 1/256 dB. 0x8000 es silencio total
fn db(v: i16) -> Option<f64> { (v != i16::MIN).then(|| v as f64 / 256.0) }

pub fn consultar(d: &Dac, con: &mut dyn Control) -> Consulta {
    let mut c = Consulta::default();
    if d.clase == Clase::Uac3 { return c; }
    let uac2 = d.clase == Clase::Uac2;
    let indice = |unidad: u8| (unidad as u16) << 8 | d.interfaz_control as u16;
    // Varias salidas comparten reloj y volumen: a cada uno se le pregunta una vez, conteste o no
    let (mut relojes, mut niveles) = (HashSet::new(), HashSet::new());
    for s in &d.salidas {
        if let Frecuencias::DelReloj(r) = s.frecuencias {
            if relojes.insert(r) { match reloj(d, con, r, &indice) { Ok(v) => { c.relojes.insert(r, v); } Err(e) => c.errores.push(format!("Reloj {r}: {e}")) } }
        }
        for v in &s.volumen {
            for &canal in &v.canales {
                if !niveles.insert((v.unidad, canal)) { continue; }
                match nivel(con, uac2, 2 << 8 | canal as u16, indice(v.unidad)) {
                    Ok((actual, minimo, maximo, paso)) => {
                        let mut b = [0u8; 1];
                        let callado = v.silencio.contains(&canal)
                            .then(|| con.leer(LECTURA, if uac2 { CUR } else { 0x81 }, 1 << 8 | canal as u16, indice(v.unidad), &mut b).ok().filter(|n| *n == 1).map(|_| b[0] != 0)).flatten();
                        c.volumen.push(NivelDac { unidad: v.unidad, canal, actual_db: db(actual), minimo_db: minimo as f64 / 256.0, maximo_db: maximo as f64 / 256.0, paso_db: paso as f64 / 256.0, silenciado: callado });
                    }
                    Err(e) => c.errores.push(format!("Volumen {} canal {canal}: {e}", v.unidad)),
                }
            }
        }
    }
    c
}

fn exacto(con: &mut dyn Control, pedido: u8, valor: u16, indice: u16, donde: &mut [u8]) -> Result<(), String> {
    let n = con.leer(LECTURA, pedido, valor, indice, donde)?;
    if n == donde.len() { Ok(()) } else { Err(format!("contestó {n} bytes de {}", donde.len())) }
}

/// Los rangos: cuántos son (2 bytes) y, de cada uno, mínimo, máximo y paso, de `ancho` bytes
fn rangos(con: &mut dyn Control, valor: u16, indice: u16, ancho: usize) -> Result<Vec<u8>, String> {
    let mut b = [0u8; 2];
    exacto(con, RANGE, valor, indice, &mut b)?;
    let n = (u16::from_le_bytes(b) as usize).min(MAXIMO_RANGOS);
    if n == 0 { return Err("no dio ningún rango".into()); }
    let mut todo = vec![0u8; 2 + n * ancho * 3];
    let llegaron = con.leer(LECTURA, RANGE, valor, indice, &mut todo)?.min(todo.len());
    // Los que hayan llegado enteros
    todo.truncate(llegaron);
    if todo.len() < 2 + ancho * 3 { return Err("los rangos llegaron a medias".into()); }
    Ok(todo.split_off(2))
}

/// Con un selector en medio, el reloj es el que tenga puesto
pub fn reloj_puesto(d: &Dac, con: &mut dyn Control, id: u8) -> Result<u8, String> {
    let mut id = id;
    for _ in 0..4 {
        let Some(entradas) = d.selectores.get(&id) else { break };
        let mut b = [1u8; 1];
        if entradas.len() > 1 { exacto(con, CUR, 1 << 8, (id as u16) << 8 | d.interfaz_control as u16, &mut b)?; }
        id = *entradas.get((b[0] as usize).wrapping_sub(1)).ok_or("el selector de reloj no apunta a ninguno")?;
    }
    Ok(id)
}

fn reloj(d: &Dac, con: &mut dyn Control, id: u8, indice: &dyn Fn(u8) -> u16) -> Result<Reloj, String> {
    let id = reloj_puesto(d, con, id)?;
    let mut b = [0u8; 4];
    let actual = exacto(con, CUR, 1 << 8, indice(id), &mut b).ok().map(|_| u32::from_le_bytes(b)).filter(|f| *f > 0);
    let todo = rangos(con, 1 << 8, indice(id), 4)?;
    let en = |c: &[u8], i: usize| u32::from_le_bytes([c[i], c[i + 1], c[i + 2], c[i + 3]]);
    Ok(Reloj { actual, rangos: todo.chunks_exact(12).map(|c| (en(c, 0), en(c, 4), en(c, 8))).collect() })
}

/// (actual, mínimo, máximo, paso), en 1/256 dB
fn nivel(con: &mut dyn Control, uac2: bool, valor: u16, indice: u16) -> Result<(i16, i16, i16, i16), String> {
    let mut pedir = |p: u8| { let mut b = [0u8; 2]; exacto(con, p, valor, indice, &mut b).map(|_| i16::from_le_bytes(b)) };
    if !uac2 { return Ok((pedir(0x81)?, pedir(0x82)?, pedir(0x83)?, pedir(0x84).unwrap_or(0))); }
    let actual = pedir(CUR)?;
    let todo = rangos(con, valor, indice, 2)?;
    let en = |c: &[u8], i: usize| i16::from_le_bytes([c[i], c[i + 1]]);
    let l: Vec<_> = todo.chunks_exact(6).map(|c| (en(c, 0), en(c, 2), en(c, 4))).collect();
    Ok((actual, l.iter().map(|r| r.0).min().unwrap_or(0), l.iter().map(|r| r.1).max().unwrap_or(0), l[0].2))
}
