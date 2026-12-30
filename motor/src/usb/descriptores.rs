//! Los descriptores del DAC: qué formatos acepta, por dónde se le manda el audio y dónde está su volumen.
//!
//! Vienen del aparato, así que no son de fiar: todo se lee con su largo comprobado, y lo que no se entiende se salta.

use std::collections::{BTreeMap, HashSet};

use serde::Serialize;

use super::consulta::Consulta;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum Clase { Uac1, Uac2, Uac3 }

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Formato { Pcm, Flotante, Dsd, Otro }

/// Quién lleva el ritmo. ASINCRONO: el DAC, con su propio reloj (lo mejor)
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Sincronia { Ninguna, Asincrono, Adaptativo, Sincrono }

/// Por dónde pasan los datos
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub struct Extremo {
    pub direccion: u8,
    pub sincronia: Sincronia,
    /// Bytes por paquete, contando las transacciones extra de alta velocidad
    pub max_bytes: u32,
    pub intervalo: u8,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Frecuencias {
    Lista(Vec<u32>),
    Rango { minima: u32, maxima: u32 },
    /// UAC2: hay que preguntarle a este reloj
    DelReloj(u8),
    NoDice,
}

/// Una forma de mandarle audio (un «alternate setting»)
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Salida {
    pub interfaz: u8,
    pub alterno: u8,
    pub canales: u8,
    pub bits: u8,
    pub bytes_por_muestra: u8,
    pub formato: Formato,
    pub frecuencias: Frecuencias,
    pub extremo: Extremo,
    /// Por donde el DAC dice si va más rápido o más lento
    pub retorno: Option<Extremo>,
    /// Los controles de volumen por los que pasa este audio
    pub volumen: Vec<Volumen>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Volumen {
    pub unidad: u8,
    /// Canales con volumen que se puede cambiar. 0 = todos a la vez
    pub canales: Vec<u8>,
    /// Los que se pueden silenciar
    pub silencio: Vec<u8>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Dac {
    pub fabricante: u16,
    pub producto: u16,
    /// En decimal codificado: 0x0200 = USB 2.0
    pub usb: u16,
    pub clase: Clase,
    pub configuracion: u8,
    pub interfaz_control: u8,
    pub salidas: Vec<Salida>,
    /// También graba (micrófono): Android avisa de ello al dar el permiso
    pub graba: bool,
    /// UAC2: selector de reloj → sus entradas; y multiplicador → la suya
    pub selectores: BTreeMap<u8, Vec<u8>>,
}

fn u16_en(d: &[u8], i: usize) -> Option<u16> { Some(u16::from_le_bytes([*d.get(i)?, *d.get(i + 1)?])) }
fn u24_en(d: &[u8], i: usize) -> Option<u32> { Some(u32::from_le_bytes([*d.get(i)?, *d.get(i + 1)?, *d.get(i + 2)?, 0])) }
fn u32_en(d: &[u8], i: usize) -> Option<u32> { Some(u32::from_le_bytes([*d.get(i)?, *d.get(i + 1)?, *d.get(i + 2)?, *d.get(i + 3)?])) }

/// Lo que hay en el DAC entre la entrada (USB) y la salida (los audífonos)
#[derive(Default)]
struct Mapa {
    /// Terminal de entrada → (tipo, reloj)
    entradas: BTreeMap<u8, (u16, Option<u8>)>,
    /// Terminal de salida → (tipo, de dónde viene)
    salidas: BTreeMap<u8, (u16, u8)>,
    /// Unidad → de dónde viene
    unidades: BTreeMap<u8, Vec<u8>>,
    volumen: BTreeMap<u8, Volumen>,
    selectores: BTreeMap<u8, Vec<u8>>,
}

const TERMINAL_USB: u16 = 0x0101;

impl Mapa {
    fn agregar(&mut self, d: &[u8], uac2: bool) -> Option<()> {
        let id = *d.get(3)?;
        match (d[2], uac2) {
            (0x02, _) => { self.entradas.insert(id, (u16_en(d, 4)?, if uac2 { d.get(7).copied() } else { None })); }
            (0x03, _) => { self.salidas.insert(id, (u16_en(d, 4)?, *d.get(7)?)); }
            // Mezclador, selector y, en los dos, las de proceso: cuántas entradas y cuáles
            (0x04 | 0x05, _) => { let n = *d.get(4)? as usize; self.unidades.insert(id, d.get(5..5 + n)?.to_vec()); }
            (0x06, _) => {
                self.unidades.insert(id, vec![*d.get(4)?]);
                // Un grupo de controles por canal; el primero es de todos. UAC1: bit 0 silencio, bit 1 volumen. UAC2: dos bits cada uno, 3 = se puede cambiar
                let controles: Vec<u32> = if uac2 {
                    d.get(5..d.len().saturating_sub(1))?.chunks_exact(4).filter_map(|c| u32_en(c, 0)).collect()
                } else {
                    let n = *d.get(5)? as usize;
                    if n == 0 { return None; }
                    d.get(6..d.len().saturating_sub(1))?.chunks_exact(n).map(|c| c[0] as u32).collect()
                };
                let con = |hay: &dyn Fn(u32) -> bool| (0u8..).zip(&controles).filter(|(_, c)| hay(**c)).map(|(i, _)| i).collect::<Vec<u8>>();
                let v = Volumen {
                    unidad: id,
                    canales: if uac2 { con(&|c| c >> 2 & 3 == 3) } else { con(&|c| c & 2 != 0) },
                    silencio: if uac2 { con(&|c| c & 3 == 3) } else { con(&|c| c & 1 != 0) },
                };
                if !v.canales.is_empty() || !v.silencio.is_empty() { self.volumen.insert(id, v); }
            }
            (0x07, true) | (0x07 | 0x08, false) | (0x08 | 0x09, true) => {
                let n = *d.get(6)? as usize;
                self.unidades.insert(id, d.get(7..7 + n)?.to_vec());
            }
            (0x0B, true) => { let n = *d.get(4)? as usize; self.selectores.insert(id, d.get(5..5 + n)?.to_vec()); }
            (0x0C, true) => { self.selectores.insert(id, vec![*d.get(4)?]); }
            _ => {}
        }
        Some(())
    }

    /// Las unidades con volumen entre este terminal USB y las salidas de verdad
    fn volumen_de(&self, terminal: u8) -> Vec<Volumen> {
        let mut encontrados = Vec::new();
        for &(tipo, origen) in self.salidas.values() {
            if tipo == TERMINAL_USB { continue; }
            let mut vistos = HashSet::new();
            let camino = self.camino(origen, terminal, &mut vistos).unwrap_or_default();
            encontrados.extend(camino.iter().filter_map(|u| self.volumen.get(u)).cloned());
        }
        encontrados.sort_by_key(|v| v.unidad);
        encontrados.dedup();
        encontrados
    }

    /// `vistos`: un DAC mal hecho puede dar un círculo
    fn camino(&self, id: u8, hasta: u8, vistos: &mut HashSet<u8>) -> Option<Vec<u8>> {
        if id == hasta { return Some(Vec::new()); }
        if !vistos.insert(id) { return None; }
        self.unidades.get(&id)?.iter().find_map(|&o| self.camino(o, hasta, vistos)).map(|mut c| { c.push(id); c })
    }
}

/// Una interfaz de audio a medio leer
struct Alterno { interfaz: u8, alterno: u8, terminal: Option<u8>, formatos: u32, canales: u8, bytes: u8, bits: u8, tipo: u8, frecuencias: Frecuencias, extremos: Vec<(Extremo, u8)> }

pub fn leer(bytes: &[u8]) -> Result<Dac, String> {
    if bytes.len() < 18 || bytes[0] < 18 || bytes[1] != 1 { return Err("No es un descriptor de USB".into()); }
    let (usb, fabricante, producto) = (u16_en(bytes, 2).unwrap_or(0), u16_en(bytes, 8).unwrap_or(0), u16_en(bytes, 10).unwrap_or(0));
    let (mut configuracion, mut configuraciones) = (0u8, 0);
    let mut clase = None;
    let mut interfaz_control = 0u8;
    let mut mapa = Mapa::default();
    let mut alternos: Vec<Alterno> = Vec::new();
    // Dónde se está: la clase, la subclase y el protocolo de la interfaz
    let mut en = (0u8, 0u8, 0u8);
    let mut resto = bytes.get(bytes[0] as usize..).unwrap_or_default();
    while resto.len() >= 2 {
        let largo = resto[0] as usize;
        if largo < 2 || largo > resto.len() { break; }
        let d = &resto[..largo];
        resto = &resto[largo..];
        match d[1] {
            2 => {
                // Solo la primera: es la que Android suele activar. La otra, en `basica`
                configuraciones += 1;
                if configuraciones > 1 { break; }
                configuracion = d.get(5).copied().unwrap_or(1);
            }
            4 if largo >= 9 => {
                en = (d[5], d[6], d[7]);
                if en.0 == 1 && en.1 == 1 {
                    clase = Some(match en.2 { 0x20 => Clase::Uac2, 0x30 => Clase::Uac3, _ => Clase::Uac1 });
                    interfaz_control = d[2];
                }
                if en.0 == 1 && en.1 == 2 {
                    alternos.push(Alterno { interfaz: d[2], alterno: d[3], terminal: None, formatos: 0, canales: 0, bytes: 0, bits: 0, tipo: 0, frecuencias: Frecuencias::NoDice, extremos: Vec::new() });
                }
            }
            0x24 if largo >= 4 && en.0 == 1 && en.1 == 1 => { mapa.agregar(d, en.2 == 0x20); }
            0x24 if largo >= 4 && en.0 == 1 && en.1 == 2 => {
                if let Some(a) = alternos.last_mut() { de_audio(a, d, en.2 == 0x20); }
            }
            5 if largo >= 7 && en.0 == 1 && en.1 == 2 && d[3] & 3 == 1 => {
                let w = u16_en(d, 4).unwrap_or(0) as u32;
                let sincronia = match d[3] >> 2 & 3 { 1 => Sincronia::Asincrono, 2 => Sincronia::Adaptativo, 3 => Sincronia::Sincrono, _ => Sincronia::Ninguna };
                let e = Extremo { direccion: d[2], sincronia, max_bytes: (w & 0x7FF) * ((w >> 11 & 3) + 1), intervalo: d[6] };
                if let Some(a) = alternos.last_mut() { a.extremos.push((e, d[3] >> 4 & 3)); }
            }
            _ => {}
        }
    }
    let clase = clase.ok_or("No tiene audio")?;
    let graba = alternos.iter().any(|a| a.extremos.iter().any(|(e, uso)| e.direccion & 0x80 != 0 && *uso != 1 && a.extremos.iter().all(|(o, _)| o.direccion & 0x80 != 0)));
    // Los de USB Audio 3 son otros, y leídos como los del 1 dirían cualquier cosa
    let salidas = if clase == Clase::Uac3 { Vec::new() } else { alternos.into_iter().filter_map(|a| salida(a, &mapa, clase)).collect() };
    Ok(Dac { fabricante, producto, usb, clase, configuracion, interfaz_control, salidas, graba, selectores: mapa.selectores })
}

/// Un DAC puede traer varias configuraciones, y Android elegir otra que la primera. Solo se sabe usar la «básica» de USB Audio 3 (BADD): no describe sus
/// formatos porque la norma los fija, siempre a 48 kHz, y los bits salen del tamaño del paquete. None = es otra cosa.
/// Medido con unos EarPods en un Motorola: 8000 paquetes sin error así, tomando solo la salida (Sonda, 30 dic 2026)
pub fn basica(bytes: &[u8], cual: u8) -> Option<Dac> {
    let (usb, fabricante, producto) = (u16_en(bytes, 2)?, u16_en(bytes, 8)?, u16_en(bytes, 10)?);
    let mut resto = bytes.get(bytes[0] as usize..)?;
    let (mut esta, mut perfil, mut control, mut audio, mut graba) = (false, false, None, None, false);
    let mut salidas = Vec::new();
    while resto.len() >= 2 {
        let largo = resto[0] as usize;
        if largo < 2 || largo > resto.len() { break; }
        let d = &resto[..largo];
        resto = &resto[largo..];
        if d[1] == 2 { esta = d.get(5) == Some(&cual); continue; }
        if !esta { continue; }
        match d[1] {
            // El grupo de interfaces dice el perfil: audífonos, bocina, diadema…
            11 if largo >= 8 && d[4] == 1 => perfil = (0x20..=0x26).contains(&d[5]) && d[6] == 0x30,
            4 if largo >= 9 => {
                audio = (d[5] == 1 && d[6] == 2 && d[7] == 0x30).then_some((d[2], d[3]));
                if (d[5], d[6], d[7]) == (1, 1, 0x30) { control = Some(d[2]); }
            }
            5 if largo >= 7 && d[3] & 3 == 1 => {
                let Some((interfaz, alterno)) = audio else { continue };
                if d[2] & 0x80 != 0 { graba |= d[3] >> 4 & 3 != 1; continue; }
                let max_bytes = u16_en(d, 4)? as u32 & 0x7FF;
                let sincronia = match d[3] >> 2 & 3 { 1 => Sincronia::Asincrono, 2 => Sincronia::Adaptativo, 3 => Sincronia::Sincrono, _ => Sincronia::Ninguna };
                // 48 muestras estéreo por milisegundo; el que lleva su propio ritmo deja sitio para una más
                let bytes_por_muestra = match max_bytes { 192 | 196 => 2, 288 | 294 => 3, _ => continue };
                salidas.push(Salida { interfaz, alterno, canales: 2, bits: bytes_por_muestra * 8, bytes_por_muestra, formato: Formato::Pcm, frecuencias: Frecuencias::Lista(vec![48_000]),
                    extremo: Extremo { direccion: d[2], sincronia, max_bytes, intervalo: d[6] }, retorno: None, volumen: Vec::new() });
            }
            _ => {}
        }
    }
    let interfaz_control = control.filter(|_| perfil && !salidas.is_empty())?;
    Some(Dac { fabricante, producto, usb, clase: Clase::Uac3, configuracion: cual, interfaz_control, salidas, graba, selectores: BTreeMap::new() })
}

/// AS_GENERAL (1) y FORMAT_TYPE (2) de una interfaz de audio
fn de_audio(a: &mut Alterno, d: &[u8], uac2: bool) -> Option<()> {
    match (d[2], uac2) {
        (1, false) => { a.terminal = Some(d[3]); a.formatos = match u16_en(d, 5)? { 1 => 1, 3 => 4, _ => 0 }; }
        (1, true) => { a.terminal = Some(d[3]); a.formatos = u32_en(d, 6)?; a.canales = *d.get(10)?; }
        (2, false) => {
            (a.tipo, a.canales, a.bytes, a.bits) = (d[3], *d.get(4)?, *d.get(5)?, *d.get(6)?);
            a.frecuencias = match *d.get(7)? as usize {
                0 => Frecuencias::Rango { minima: u24_en(d, 8)?, maxima: u24_en(d, 11)? },
                n => Frecuencias::Lista((0..n).filter_map(|i| u24_en(d, 8 + i * 3)).filter(|f| *f > 0).collect()),
            };
        }
        (2, true) => { (a.tipo, a.bytes, a.bits) = (d[3], *d.get(4)?, *d.get(5)?); }
        _ => {}
    }
    Some(())
}

/// None = no es para sonar (el alterno 0, que está vacío, o un micrófono)
fn salida(a: Alterno, mapa: &Mapa, clase: Clase) -> Option<Salida> {
    let extremo = a.extremos.iter().find(|(e, uso)| e.direccion & 0x80 == 0 && *uso != 1)?.0;
    // En UAC1 el de retorno no siempre dice que lo es: es el que va en sentido contrario
    let retorno = a.extremos.iter().find(|(e, _)| e.direccion & 0x80 != 0).map(|(e, _)| *e);
    let terminal = a.terminal?;
    let frecuencias = match (clase, a.frecuencias) {
        (Clase::Uac2, _) => mapa.entradas.get(&terminal).and_then(|e| e.1).filter(|r| *r != 0).map_or(Frecuencias::NoDice, Frecuencias::DelReloj),
        (_, f) => f,
    };
    let formato = match (a.tipo, a.formatos) { (1, f) if f & 1 != 0 => Formato::Pcm, (1, f) if f & 4 != 0 => Formato::Flotante, (1, f) if f >> 31 == 1 => Formato::Dsd, _ => Formato::Otro };
    Some(Salida { interfaz: a.interfaz, alterno: a.alterno, canales: a.canales, bits: a.bits, bytes_por_muestra: a.bytes, formato, frecuencias, extremo, retorno, volumen: mapa.volumen_de(terminal) })
}

/// Las que se le buscan a cada DAC: las de la música que hay. Lo de otra frecuencia lo convierte Core
pub const FRECUENCIAS: [u32; 10] = [44_100, 48_000, 88_200, 96_000, 176_400, 192_000, 352_800, 384_000, 705_600, 768_000];

/// Una frecuencia del DAC, en cuántos bits, y por cuál de sus salidas (su lugar en `Dac::salidas`)
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub struct Modo { pub hz: u32, pub bits: u8, pub salida: usize }

/// 16, 24 o 32: los bits en que Core le entrega la música a esa salida. None = no se sabe mandar así
pub fn entrega(s: &Salida) -> Option<u8> {
    if s.formato != Formato::Pcm || s.canales != 2 { return None; }
    match (s.bits, s.bytes_por_muestra) { (16, 2) => Some(16), (24, 3 | 4) => Some(24), (32, 4) => Some(32), _ => None }
}

/// None = falta preguntarle al reloj
fn acepta(s: &Salida, c: Option<&Consulta>, hz: u32) -> Option<bool> {
    match &s.frecuencias {
        Frecuencias::Lista(l) => Some(l.contains(&hz)),
        Frecuencias::Rango { minima, maxima } => Some((*minima..=*maxima).contains(&hz)),
        Frecuencias::DelReloj(r) => c.and_then(|c| c.relojes.get(r)).map(|r| r.acepta(hz)),
        Frecuencias::NoDice => None,
    }
}

/// Las frecuencias que se le pueden mandar, de menor a mayor, y en cuántos bits. Todas con los mismos bits y el mismo volumen: así, al cambiar de
/// canción solo cambia la frecuencia. Ganan los bits con más frecuencias y, si empatan, los mayores; 16, solo si no hay más
pub fn modos(d: &Dac, c: Option<&Consulta>) -> (u8, Vec<Modo>) {
    let de = |bits: u8| -> Vec<Modo> {
        let Some(primera) = d.salidas.iter().find(|s| entrega(s) == Some(bits) && FRECUENCIAS.iter().any(|f| acepta(s, c, *f) == Some(true))) else { return Vec::new() };
        FRECUENCIAS.iter().filter_map(|&hz| {
            d.salidas.iter().position(|s| entrega(s) == Some(bits) && s.interfaz == primera.interfaz && s.volumen == primera.volumen && acepta(s, c, hz) == Some(true)).map(|salida| Modo { hz, bits, salida })
        }).collect()
    };
    let (de_24, de_32) = (de(24), de(32));
    if de_32.len() >= de_24.len() && !de_32.is_empty() { (32, de_32) } else if !de_24.is_empty() { (24, de_24) } else { (16, de(16)) }
}

/// Todas las formas de mandarle música, en 16, 24 y 32 bits: para BitPerfect, que le da a cada canción los suyos. Por la misma interfaz y con el mismo
/// volumen que las de `modos`, que van primero
pub fn todos_los_modos(d: &Dac, c: Option<&Consulta>) -> (u8, Vec<Modo>) {
    let (bits, mut todos) = modos(d, c);
    let Some(primera) = todos.first().and_then(|m| d.salidas.get(m.salida)) else { return (bits, todos) };
    for otros in [16, 24, 32].into_iter().filter(|b| *b != bits) {
        todos.extend(FRECUENCIAS.iter().filter_map(|&hz| {
            d.salidas.iter().position(|s| entrega(s) == Some(otros) && s.interfaz == primera.interfaz && s.volumen == primera.volumen && acepta(s, c, hz) == Some(true))
                .map(|salida| Modo { hz, bits: otros, salida })
        }));
    }
    (bits, todos)
}

/// ¿Sirve para el modo exclusivo? Si no, por qué
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Compatible {
    /// null = falta preguntarle sus frecuencias
    pub si: Option<bool>,
    pub motivo: String,
    pub frecuencias: Vec<u32>,
}

pub fn compatible(d: &Dac, c: Option<&Consulta>) -> Compatible {
    let no = |m: &str| Compatible { si: Some(false), motivo: m.into(), frecuencias: Vec::new() };
    if d.clase == Clase::Uac3 { return no("Es USB Audio 3, que todavía no se sabe leer"); }
    if d.salidas.is_empty() { return no("No tiene por dónde sonar"); }
    if !d.salidas.iter().any(|s| s.formato == Formato::Pcm && s.canales == 2) { return no("No tiene una salida PCM estéreo"); }
    let sirven: Vec<&Salida> = d.salidas.iter().filter(|s| entrega(s).is_some()).collect();
    if sirven.is_empty() { return no("No recibe 16, 24 ni 32 bits de una forma conocida"); }
    let (bits, l) = modos(d, c);
    if !l.is_empty() {
        let khz = l.iter().map(|m| (m.hz as f64 / 1000.0).to_string()).collect::<Vec<_>>().join(", ");
        return Compatible { si: Some(true), motivo: format!("{bits} bits, estéreo, a {khz} kHz"), frecuencias: l.iter().map(|m| m.hz).collect() };
    }
    if sirven.iter().any(|s| acepta(s, c, FRECUENCIAS[0]).is_none()) {
        return Compatible { si: None, motivo: "Sus frecuencias se sabrán al entrar al modo exclusivo".into(), frecuencias: Vec::new() };
    }
    no("No acepta ninguna frecuencia de música")
}
