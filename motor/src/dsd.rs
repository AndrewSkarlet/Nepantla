//! DSD (DSF / DFF) → PCM en Core (bloque 5a, paso 3).
//!
//! El flujo de 1 bit se convierte a PCM f64 con un FIR de diezmado de fase lineal:
//! - Salida a 352.8 kHz (DSD64/128/256/512 de la familia de 44.1 kHz) o 384 kHz (familia
//!   de 48 kHz). Después, la cadena de siempre la lleva a la frecuencia del plan (directa
//!   por familia: sin remuestrear; fija a 384 kHz o mezclador: SoXR).
//! - Filtro: ventana de Kaiser (≈110 dB), paso plano hasta 30 kHz y rechazo desde 100 kHz:
//!   quita el ruido ultrasónico que el modulador sigma-delta empuja arriba y evita que el
//!   que queda se pliegue al diezmar. Ganancia 1: 0 dB SACD (modulación del 50 %) = −6 dBFS.
//! - Rápido: el filtro se aplica por bytes con tablas de 256 entradas (8 coeficientes por
//!   consulta), sin multiplicar bit a bit.
//! - DST (DSD comprimido) no se soporta; DoP queda para después.

use std::io::{Read, Seek, SeekFrom};

use symphonia::core::io::MediaSource;

use crate::contratos::ErrorMotor;
use crate::propios::{Descripcion, FuentePropia, Tipo};

/// Byte de silencio DSD (01101001: media cero)
pub const SILENCIO_DSD: u8 = 0x69;
const PASO_HZ: f64 = 30_000.0;
const RECHAZO_HZ: f64 = 100_000.0;
const ATENUACION_DB: f64 = 110.0;

/// Coeficientes del FIR para diezmar `razon` veces a partir de `frecuencia_dsd` (bits/s).
/// Simétricos, suma 1, largo múltiplo de 8.
pub fn coeficientes(frecuencia_dsd: u32, razon: u32) -> Vec<f64> {
    let fs = frecuencia_dsd as f64;
    let delta = 2.0 * std::f64::consts::PI * (RECHAZO_HZ - PASO_HZ) / fs;
    let n_min = ((ATENUACION_DB - 8.0) / (2.285 * delta)).ceil() as usize;
    // Múltiplo de 8 (bytes enteros) y al menos 4 bytes por salida de diezmado
    let n = n_min.div_ceil(8).max(razon as usize / 2) * 8;
    let beta = 0.1102 * (ATENUACION_DB - 8.7);
    let corte = (PASO_HZ + RECHAZO_HZ) / 2.0 / fs; // ciclos por muestra
    let centro = (n as f64 - 1.0) / 2.0;
    let i0_beta = bessel_i0(beta);
    let mut h: Vec<f64> = (0..n).map(|k| {
        let x = k as f64 - centro;
        let sinc = if x.abs() < 1e-12 { 2.0 * corte } else { (2.0 * std::f64::consts::PI * corte * x).sin() / (std::f64::consts::PI * x) };
        let r = x / centro;
        let ventana = bessel_i0(beta * (1.0 - r * r).max(0.0).sqrt()) / i0_beta;
        sinc * ventana
    }).collect();
    let suma: f64 = h.iter().sum();
    for c in &mut h {
        *c /= suma;
    }
    h
}

fn bessel_i0(x: f64) -> f64 {
    let (mut suma, mut termino, mut k) = (1.0, 1.0, 1.0);
    loop {
        termino *= (x / (2.0 * k)) * (x / (2.0 * k));
        suma += termino;
        if termino < suma * 1e-17 {
            return suma;
        }
        k += 1.0;
    }
}

/// Tablas por byte: tabla[j][b] = Σ_t h[8j+t]·(±1 según el bit del instante t)
fn tablas(h: &[f64], lsb_primero: bool) -> Vec<[f64; 256]> {
    h.chunks_exact(8).map(|c| {
        let mut t = [0.0; 256];
        for (b, v) in t.iter_mut().enumerate() {
            *v = (0..8).map(|i| {
                let bit = if lsb_primero { (b >> i) & 1 } else { (b >> (7 - i)) & 1 };
                if bit == 1 { c[i] } else { -c[i] }
            }).sum();
        }
        t
    }).collect()
}

/// Dónde están los bytes de cada canal en el archivo
#[derive(Clone, Copy, Debug)]
enum Disposicion {
    /// DSF: bloques de `bloque` bytes por canal, uno tras otro (LSB primero)
    Bloques { bloque: u64 },
    /// DFF: un byte de cada canal, entrelazado (MSB primero)
    Entrelazada,
}

pub struct Dsd {
    fuente: Box<dyn MediaSource>,
    datos: u64,
    disposicion: Disposicion,
    canales: usize,
    /// Bytes válidos por canal
    bytes_canal: u64,
    /// Bytes de entrada por frame de salida (razón / 8)
    paso: usize,
    tablas: Vec<[f64; 256]>,
    /// Historia por canal (doble para leer la ventana sin módulo)
    historia: Vec<Vec<u8>>,
    pos_historia: usize,
    /// Siguiente byte por canal que se leerá
    siguiente_byte: u64,
    /// Frames de salida que se tiran (retardo del filtro, o hasta el destino de una búsqueda)
    descartar: u64,
    frames_total: u64,
    frames_entregados: u64,
    retardo: u64,
    lectura: Vec<u8>,
    /// Bytes empujados desde el último frame de salida
    cuenta: usize,
    /// Silencio con el orden de bits del formato (la misma secuencia en el tiempo)
    silencio: u8,
}

/// Retardo del filtro en frames de salida
fn retardo_frames(largo: usize, razon: u32) -> u64 {
    (((largo - 1) as f64 / 2.0) / razon as f64).round() as u64
}

impl Dsd {
    fn nuevo(fuente: Box<dyn MediaSource>, datos: u64, disposicion: Disposicion, canales: usize, frecuencia_dsd: u32, bits_canal: u64) -> Result<(Self, u32, u32), ErrorMotor> {
        let (salida, razon) = salida_de(frecuencia_dsd)
            .ok_or_else(|| ErrorMotor::fatal("CODEC_NO_SOPORTADO", format!("Frecuencia DSD no soportada: {frecuencia_dsd} Hz")))?;
        if canales == 0 || canales > 8 {
            return Err(ErrorMotor::fatal("ARCHIVO_CORRUPTO", format!("DSD con {canales} canales")));
        }
        let h = coeficientes(frecuencia_dsd, razon);
        let lsb = matches!(disposicion, Disposicion::Bloques { .. });
        let tablas = tablas(&h, lsb);
        let b = tablas.len();
        let retardo = retardo_frames(h.len(), razon);
        let bytes_canal = bits_canal / 8;
        // 0x69 con MSB primero (DFF) es 0x96 con LSB primero (DSF)
        let silencio = if lsb { SILENCIO_DSD.reverse_bits() } else { SILENCIO_DSD };
        let mut d = Self {
            fuente, datos, disposicion, canales, bytes_canal, paso: (razon / 8) as usize, tablas,
            historia: vec![vec![silencio; 2 * b]; canales], pos_historia: 0,
            siguiente_byte: 0, descartar: retardo, frames_total: bits_canal / razon as u64, frames_entregados: 0,
            retardo, lectura: Vec::new(), cuenta: 0, silencio,
        };
        d.ir_a_byte(0)?;
        Ok((d, salida, razon))
    }

    fn ir_a_byte(&mut self, byte: u64) -> Result<(), ErrorMotor> {
        self.siguiente_byte = byte;
        let pos = match self.disposicion {
            Disposicion::Bloques { bloque } => self.datos + (byte / bloque) * bloque * self.canales as u64,
            Disposicion::Entrelazada => self.datos + byte * self.canales as u64,
        };
        self.fuente.seek(SeekFrom::Start(pos)).map(|_| ())
            .map_err(|e| ErrorMotor::fatal("ERROR_LECTURA", format!("No se pudo leer el DSD: {e}")))
    }

    /// Lee el siguiente tramo: por canal, `cuantos` bytes desde `siguiente_byte`
    fn leer(&mut self, por_canal: &mut [Vec<u8>]) -> Result<usize, String> {
        let restantes = self.bytes_canal.saturating_sub(self.siguiente_byte);
        if restantes == 0 {
            return Ok(0);
        }
        match self.disposicion {
            Disposicion::Bloques { bloque } => {
                // Un grupo de bloques completo (todos los canales); se usa desde el desplazamiento
                let desde = (self.siguiente_byte % bloque) as usize;
                self.lectura.resize(bloque as usize * self.canales, 0);
                leer_todo(&mut *self.fuente, &mut self.lectura).map_err(|e| e.to_string())?;
                let n = ((bloque as usize - desde) as u64).min(restantes) as usize;
                for (c, v) in por_canal.iter_mut().enumerate() {
                    v.clear();
                    let base = c * bloque as usize + desde;
                    v.extend_from_slice(&self.lectura[base..base + n]);
                }
                self.siguiente_byte += n as u64;
                Ok(n)
            }
            Disposicion::Entrelazada => {
                let n = restantes.min(4096) as usize;
                self.lectura.resize(n * self.canales, 0);
                leer_todo(&mut *self.fuente, &mut self.lectura).map_err(|e| e.to_string())?;
                for (c, v) in por_canal.iter_mut().enumerate() {
                    v.clear();
                    v.extend(self.lectura.chunks_exact(self.canales).map(|f| f[c]));
                }
                self.siguiente_byte += n as u64;
                Ok(n)
            }
        }
    }

    /// Mete un byte por canal; cada `paso` bytes sale un frame
    #[inline]
    fn empujar(&mut self, bytes: impl Fn(usize) -> u8, salida: &mut Vec<f64>) {
        let b = self.tablas.len();
        for c in 0..self.canales {
            let v = bytes(c);
            let h = &mut self.historia[c];
            h[self.pos_historia] = v;
            h[self.pos_historia + b] = v;
        }
        self.pos_historia = (self.pos_historia + 1) % b;
        self.cuenta += 1;
        if self.cuenta < self.paso {
            return;
        }
        self.cuenta = 0;
        if self.descartar > 0 {
            self.descartar -= 1;
            return;
        }
        if self.frames_entregados >= self.frames_total {
            return;
        }
        for c in 0..self.canales {
            // La ventana: de lo más viejo a lo más nuevo
            let ventana = &self.historia[c][self.pos_historia..self.pos_historia + b];
            let mut y = 0.0;
            for (t, &byte) in self.tablas.iter().zip(ventana) {
                y += t[byte as usize];
            }
            salida.push(y);
        }
        self.frames_entregados += 1;
    }
}

fn leer_todo(r: &mut dyn MediaSource, b: &mut [u8]) -> std::io::Result<()> {
    let mut n = 0;
    while n < b.len() {
        match r.read(&mut b[n..]) {
            Ok(0) => {
                // Último bloque más corto: se completa con silencio
                b[n..].fill(SILENCIO_DSD);
                return Ok(());
            }
            Ok(k) => n += k,
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => {}
            Err(e) => return Err(e),
        }
    }
    Ok(())
}

/// Frecuencia PCM de salida y razón de diezmado
pub fn salida_de(frecuencia_dsd: u32) -> Option<(u32, u32)> {
    for base in [352_800u32, 384_000] {
        if frecuencia_dsd % base == 0 {
            let r = frecuencia_dsd / base;
            if [8, 16, 32, 64].contains(&r) {
                return Some((base, r));
            }
        }
    }
    None
}

pub fn nombre_dsd(frecuencia_dsd: u32) -> String {
    let multiplo = frecuencia_dsd as f64 / 44_100.0;
    if frecuencia_dsd % 44_100 == 0 {
        format!("DSD{}", multiplo as u32)
    } else {
        format!("DSD{} (familia de 48 kHz)", (frecuencia_dsd / 48_000))
    }
}

impl FuentePropia for Dsd {
    fn siguiente(&mut self, salida: &mut Vec<f64>) -> Result<bool, String> {
        salida.clear();
        if self.frames_entregados >= self.frames_total {
            return Ok(false);
        }
        let mut por_canal = vec![Vec::new(); self.canales];
        let n = self.leer(&mut por_canal)?;
        if n > 0 {
            salida.reserve(n / self.paso * self.canales);
            for i in 0..n {
                self.empujar(|c| por_canal[c][i], salida);
            }
        } else {
            // Fin: el retardo del filtro se vacía empujando silencio
            while self.frames_entregados < self.frames_total {
                let antes = self.frames_entregados;
                for _ in 0..self.paso {
                    let s = self.silencio;
                    self.empujar(|_| s, salida);
                }
                if self.frames_entregados == antes && self.descartar == 0 {
                    break;
                }
            }
        }
        Ok(true)
    }

    fn buscar(&mut self, frame: u64) -> Result<u64, String> {
        let frame = frame.min(self.frames_total);
        // Se arranca antes del destino para llenar el filtro con audio real
        let b = self.tablas.len() as u64;
        let previo = b.div_ceil(self.paso as u64) + self.retardo + 1;
        let desde_frame = frame.saturating_sub(previo);
        let byte = desde_frame * self.paso as u64;
        let s = self.silencio;
        for h in &mut self.historia {
            h.fill(s);
        }
        self.pos_historia = 0;
        self.cuenta = 0;
        self.ir_a_byte(byte).map_err(|e| e.mensaje)?;
        // Con la lectura desde `byte`, el frame k que sale es desde_frame + k − retardo
        self.descartar = (frame - desde_frame) + self.retardo;
        self.frames_entregados = frame;
        // En la disposición por bloques se lee el grupo entero desde su inicio
        Ok(frame)
    }
}

fn error_lectura(e: std::io::Error) -> ErrorMotor {
    ErrorMotor::fatal("ARCHIVO_CORRUPTO", format!("El DSD está dañado o incompleto: {e}"))
}

fn u32_le(r: &mut dyn MediaSource) -> Result<u32, ErrorMotor> {
    let mut b = [0u8; 4];
    r.read_exact(&mut b).map_err(error_lectura)?;
    Ok(u32::from_le_bytes(b))
}

fn u64_le(r: &mut dyn MediaSource) -> Result<u64, ErrorMotor> {
    let mut b = [0u8; 8];
    r.read_exact(&mut b).map_err(error_lectura)?;
    Ok(u64::from_le_bytes(b))
}

fn etiqueta(r: &mut dyn MediaSource) -> Result<[u8; 4], ErrorMotor> {
    let mut b = [0u8; 4];
    r.read_exact(&mut b).map_err(error_lectura)?;
    Ok(b)
}

/// Lo que se lee de la cabecera de un DSD
pub struct CabeceraDsd {
    pub frecuencia: u32,
    pub canales: usize,
    pub bits_canal: u64,
    pub datos: u64,
    /// DSF: posición del ID3v2 (0 = sin etiquetas)
    pub metadatos: u64,
    /// Posiciones de los canales (DSF las declara por tipo); vacío = por cantidad
    pub posiciones: Vec<u64>,
}

pub fn cabecera_dsf(f: &mut dyn MediaSource) -> Result<(CabeceraDsd, u64), ErrorMotor> {
    f.seek(SeekFrom::Start(0)).map_err(error_lectura)?;
    if &etiqueta(f)? != b"DSD " {
        return Err(ErrorMotor::fatal("ARCHIVO_CORRUPTO", "Falta la cabecera DSD de DSF"));
    }
    let tam_dsd = u64_le(f)?;
    let _total = u64_le(f)?;
    let metadatos = u64_le(f)?;
    f.seek(SeekFrom::Start(tam_dsd)).map_err(error_lectura)?;
    if &etiqueta(f)? != b"fmt " {
        return Err(ErrorMotor::fatal("ARCHIVO_CORRUPTO", "Falta el bloque fmt de DSF"));
    }
    let tam_fmt = u64_le(f)?;
    let _version = u32_le(f)?;
    let id_formato = u32_le(f)?;
    let tipo_canales = u32_le(f)?;
    let canales = u32_le(f)? as usize;
    let frecuencia = u32_le(f)?;
    let bits_muestra = u32_le(f)?;
    let muestras = u64_le(f)?;
    let bloque = u32_le(f)? as u64;
    if id_formato != 0 {
        return Err(ErrorMotor::fatal("CODEC_NO_SOPORTADO", "DSF con formato distinto de DSD crudo"));
    }
    if bits_muestra != 1 {
        return Err(ErrorMotor::fatal("CODEC_NO_SOPORTADO", "DSF con bits MSB primero (8 bits por muestra) no soportado"));
    }
    f.seek(SeekFrom::Start(tam_dsd + tam_fmt)).map_err(error_lectura)?;
    if &etiqueta(f)? != b"data" {
        return Err(ErrorMotor::fatal("ARCHIVO_CORRUPTO", "Falta el bloque data de DSF"));
    }
    let _tam_datos = u64_le(f)?;
    let datos = tam_dsd + tam_fmt + 12;
    use crate::contratos::{BL, BR, FC, FL, FR, LFE};
    // Tipos de canal de DSF (especificación de Sony)
    let posiciones = match tipo_canales {
        3 => vec![FL, FR, FC],
        4 => vec![FL, FR, BL, BR],
        5 => vec![FL, FR, FC, LFE],
        6 => vec![FL, FR, FC, BL, BR],
        7 => vec![FL, FR, FC, LFE, BL, BR],
        _ => Vec::new(),
    };
    let posiciones = if posiciones.len() == canales { posiciones } else { Vec::new() };
    Ok((CabeceraDsd { frecuencia, canales, bits_canal: muestras, datos, metadatos, posiciones }, bloque.max(1)))
}

fn u32_be(r: &mut dyn MediaSource) -> Result<u32, ErrorMotor> {
    let mut b = [0u8; 4];
    r.read_exact(&mut b).map_err(error_lectura)?;
    Ok(u32::from_be_bytes(b))
}

fn u64_be(r: &mut dyn MediaSource) -> Result<u64, ErrorMotor> {
    let mut b = [0u8; 8];
    r.read_exact(&mut b).map_err(error_lectura)?;
    Ok(u64::from_be_bytes(b))
}

/// DSDIFF: FRM8 / PROP (FS, CHNL, CMPR) / DSD (datos). Devuelve también dónde está «ID3 »
pub fn cabecera_dff(f: &mut dyn MediaSource) -> Result<(CabeceraDsd, Option<(u64, u64)>), ErrorMotor> {
    f.seek(SeekFrom::Start(0)).map_err(error_lectura)?;
    if &etiqueta(f)? != b"FRM8" {
        return Err(ErrorMotor::fatal("ARCHIVO_CORRUPTO", "Falta la cabecera FRM8 de DSDIFF"));
    }
    let tam_frm = u64_be(f)?;
    if &etiqueta(f)? != b"DSD " {
        return Err(ErrorMotor::fatal("ARCHIVO_CORRUPTO", "DSDIFF sin tipo DSD"));
    }
    let fin = 12 + tam_frm;
    let (mut frecuencia, mut canales, mut datos, mut tam_datos, mut id3) = (0u32, 0usize, 0u64, 0u64, None);
    let mut pos = 16u64;
    while pos + 12 <= fin {
        f.seek(SeekFrom::Start(pos)).map_err(error_lectura)?;
        let id = etiqueta(f)?;
        let tam = u64_be(f)?;
        let contenido = pos + 12;
        match &id {
            b"PROP" => {
                // «SND » y sus sub-bloques
                let mut p = contenido + 4;
                while p + 12 <= contenido + tam {
                    f.seek(SeekFrom::Start(p)).map_err(error_lectura)?;
                    let sid = etiqueta(f)?;
                    let stam = u64_be(f)?;
                    match &sid {
                        b"FS  " => frecuencia = u32_be(f)?,
                        b"CHNL" => {
                            let mut b = [0u8; 2];
                            f.read_exact(&mut b).map_err(error_lectura)?;
                            canales = u16::from_be_bytes(b) as usize;
                        }
                        b"CMPR" => {
                            if &etiqueta(f)? != b"DSD " {
                                return Err(ErrorMotor::fatal("CODEC_NO_SOPORTADO", "DSDIFF comprimido (DST): no soportado"));
                            }
                        }
                        _ => {}
                    }
                    p += 12 + stam + (stam & 1);
                }
            }
            b"DSD " => {
                datos = contenido;
                tam_datos = tam;
            }
            b"DST " => return Err(ErrorMotor::fatal("CODEC_NO_SOPORTADO", "DSDIFF comprimido (DST): no soportado")),
            b"ID3 " => id3 = Some((contenido, tam)),
            _ => {}
        }
        pos = contenido + tam + (tam & 1);
    }
    if frecuencia == 0 || canales == 0 || datos == 0 {
        return Err(ErrorMotor::fatal("ARCHIVO_CORRUPTO", "DSDIFF sin frecuencia, canales o datos"));
    }
    let bits_canal = tam_datos / canales as u64 * 8;
    Ok((CabeceraDsd { frecuencia, canales, bits_canal, datos, metadatos: 0, posiciones: Vec::new() }, id3))
}

pub fn abrir(tipo: Tipo, mut fuente: Box<dyn MediaSource>) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
    let (cab, disposicion, contenedor) = match tipo {
        Tipo::Dsf => {
            let (c, bloque) = cabecera_dsf(&mut *fuente)?;
            (c, Disposicion::Bloques { bloque }, "DSF")
        }
        _ => {
            let (c, _) = cabecera_dff(&mut *fuente)?;
            (c, Disposicion::Entrelazada, "DFF")
        }
    };
    let (d, salida, razon) = Dsd::nuevo(fuente, cab.datos, disposicion, cab.canales, cab.frecuencia, cab.bits_canal)?;
    let largo = d.tablas.len() * 8;
    let frames = d.frames_total;
    let desc = Descripcion {
        contenedor,
        codec: "DSD",
        decodificador: format!("DSD → PCM de Nepantla Core (FIR ×{razon}, {largo} coeficientes, Kaiser {ATENUACION_DB:.0} dB)"),
        frecuencia: salida,
        canales: cab.canales as u16,
        bits: Some(1),
        formato_muestra: format!("{} · 1 bit a {:.4} MHz", nombre_dsd(cab.frecuencia), cab.frecuencia as f64 / 1e6),
        conversion: format!("DSD {:.4} MHz → PCM {:.1} kHz en f64 (diezmado ×{razon}; paso hasta 30 kHz, rechazo desde 100 kHz)",
            cab.frecuencia as f64 / 1e6, salida as f64 / 1000.0),
        duracion_frames: Some(frames),
        posiciones: cab.posiciones.clone(),
    };
    Ok((Box::new(d), desc))
}

#[cfg(test)]
pub mod pruebas {
    use super::*;

    /// Modulador sigma-delta de 2.º orden (≈85 dB de SNR en 20 kHz a DSD64)
    pub fn modular(x: &[f64]) -> Vec<bool> {
        let (mut a, mut b) = (0.0f64, 0.0f64);
        let mut y = 1.0f64;
        x.iter().map(|&v| {
            a += v - y;
            b += a - y;
            y = if b >= 0.0 { 1.0 } else { -1.0 };
            y > 0.0
        }).collect()
    }

    /// Bits por canal → bytes con el orden de bits del formato
    fn empaquetar(bits: &[bool], lsb: bool) -> Vec<u8> {
        bits.chunks(8).map(|c| {
            let mut b = 0u8;
            for (i, &x) in c.iter().enumerate() {
                if x { b |= if lsb { 1 << i } else { 0x80 >> i }; }
            }
            if c.len() < 8 { for i in c.len()..8 { if (SILENCIO_DSD >> (if lsb { i } else { 7 - i })) & 1 == 1 { b |= if lsb { 1 << i } else { 0x80 >> i }; } } }
            b
        }).collect()
    }

    pub fn senal(frecuencia_dsd: u32, segundos: f64, hz: [f64; 2], amplitud: f64) -> [Vec<bool>; 2] {
        let n = (frecuencia_dsd as f64 * segundos) as usize;
        let canal = |f: f64| -> Vec<f64> { (0..n).map(|i| amplitud * (2.0 * std::f64::consts::PI * f * i as f64 / frecuencia_dsd as f64).sin()).collect() };
        [modular(&canal(hz[0])), modular(&canal(hz[1]))]
    }

    pub fn dsf(frecuencia_dsd: u32, canales: &[Vec<bool>]) -> Vec<u8> {
        let bloque = 4096usize;
        let por_canal: Vec<Vec<u8>> = canales.iter().map(|c| empaquetar(c, true)).collect();
        let bytes = por_canal[0].len();
        let grupos = bytes.div_ceil(bloque);
        let mut datos = Vec::new();
        for g in 0..grupos {
            for c in &por_canal {
                let mut b = c[g * bloque..((g + 1) * bloque).min(bytes)].to_vec();
                b.resize(bloque, 0);
                datos.extend_from_slice(&b);
            }
        }
        let mut v = Vec::new();
        let total = 28 + 52 + 12 + datos.len() as u64;
        v.extend_from_slice(b"DSD "); v.extend_from_slice(&28u64.to_le_bytes()); v.extend_from_slice(&total.to_le_bytes()); v.extend_from_slice(&0u64.to_le_bytes());
        v.extend_from_slice(b"fmt "); v.extend_from_slice(&52u64.to_le_bytes());
        for x in [1u32, 0, 2, canales.len() as u32, frecuencia_dsd, 1] { v.extend_from_slice(&x.to_le_bytes()); }
        v.extend_from_slice(&(canales[0].len() as u64).to_le_bytes());
        v.extend_from_slice(&(bloque as u32).to_le_bytes()); v.extend_from_slice(&0u32.to_le_bytes());
        v.extend_from_slice(b"data"); v.extend_from_slice(&(12 + datos.len() as u64).to_le_bytes());
        v.extend_from_slice(&datos);
        v
    }

    pub fn dff(frecuencia_dsd: u32, canales: &[Vec<bool>]) -> Vec<u8> {
        let por_canal: Vec<Vec<u8>> = canales.iter().map(|c| empaquetar(c, false)).collect();
        let mut datos = Vec::new();
        for i in 0..por_canal[0].len() { for c in &por_canal { datos.push(c[i]); } }
        let mut prop = Vec::new();
        prop.extend_from_slice(b"SND ");
        prop.extend_from_slice(b"FS  "); prop.extend_from_slice(&4u64.to_be_bytes()); prop.extend_from_slice(&frecuencia_dsd.to_be_bytes());
        prop.extend_from_slice(b"CHNL"); prop.extend_from_slice(&10u64.to_be_bytes()); prop.extend_from_slice(&(canales.len() as u16).to_be_bytes()); prop.extend_from_slice(b"SLFTSRGT");
        prop.extend_from_slice(b"CMPR"); prop.extend_from_slice(&20u64.to_be_bytes()); prop.extend_from_slice(b"DSD "); prop.push(14); prop.extend_from_slice(b"not compressed"); prop.push(0);
        let mut cuerpo = Vec::new();
        cuerpo.extend_from_slice(b"FVER"); cuerpo.extend_from_slice(&4u64.to_be_bytes()); cuerpo.extend_from_slice(&0x0105_0000u32.to_be_bytes());
        cuerpo.extend_from_slice(b"PROP"); cuerpo.extend_from_slice(&(prop.len() as u64).to_be_bytes()); cuerpo.extend_from_slice(&prop);
        cuerpo.extend_from_slice(b"DSD "); cuerpo.extend_from_slice(&(datos.len() as u64).to_be_bytes()); cuerpo.extend_from_slice(&datos);
        let mut v = Vec::new();
        v.extend_from_slice(b"FRM8"); v.extend_from_slice(&(4 + cuerpo.len() as u64).to_be_bytes()); v.extend_from_slice(b"DSD ");
        v.extend_from_slice(&cuerpo);
        v
    }

    #[test]
    fn filtro_simetrico_de_ganancia_1_y_bytes_enteros() {
        for (f, r) in [(2_822_400u32, 8u32), (5_644_800, 16), (11_289_600, 32), (3_072_000, 8)] {
            let h = coeficientes(f, r);
            assert_eq!(h.len() % 8, 0);
            assert!((h.iter().sum::<f64>() - 1.0).abs() < 1e-12);
            assert!(h.iter().zip(h.iter().rev()).all(|(a, b)| (a - b).abs() < 1e-15), "fase lineal");
            // Respuesta: plana a 20 kHz, −100 dB o menos desde 100 kHz
            let resp = |hz: f64| {
                let w = 2.0 * std::f64::consts::PI * hz / f as f64;
                let (re, im) = h.iter().enumerate().fold((0.0, 0.0), |(a, b), (k, c)| (a + c * (w * k as f64).cos(), b - c * (w * k as f64).sin()));
                20.0 * (re * re + im * im).sqrt().log10()
            };
            assert!(resp(20_000.0).abs() < 0.01, "{f}: 20 kHz {:.4} dB", resp(20_000.0));
            for hz in [100_000.0, 150_000.0, 332_800.0] {
                assert!(resp(hz) < -100.0, "{f}: {hz} Hz {:.1} dB", resp(hz));
            }
        }
        assert_eq!(salida_de(2_822_400), Some((352_800, 8)));
        assert_eq!(salida_de(5_644_800), Some((352_800, 16)));
        assert_eq!(salida_de(3_072_000), Some((384_000, 8)));
        assert_eq!(salida_de(1_000_000), None);
        assert_eq!(nombre_dsd(2_822_400), "DSD64");
        assert_eq!(nombre_dsd(11_289_600), "DSD256");
    }
}
