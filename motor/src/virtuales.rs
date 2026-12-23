//! Pistas virtuales (0.30.0 #4): una canción que es un trozo de un archivo, como las de una hoja .cue.
//!
//! La app manda el trozo en la petición de la pista (`tramo`, en cuadros de CD: 75 por segundo, exactos en
//! frames a cualquier frecuencia de música). Desde ahí la pista es como un archivo aparte: su posición, su
//! duración y sus búsquedas empiezan en 0. Dos trozos seguidos se encadenan sin perder ni repetir un frame.
//!
//! Va por encima del decodificador, así que vale para todos los formatos: se busca un poco antes del principio
//! y se recorta por frames, y al llegar al final del trozo se deja de leer.

use std::cell::Cell;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::Relaxed};
use std::sync::Arc;

use serde::{Deserialize, Serialize};

use crate::contratos::ErrorMotor;
use crate::decodificador::{decodificar_entero, Abierto, Entrega, FinDecodificacion, SIN_BUSQUEDA};
use crate::diagnostico::eventos::{codigo, Nivel};
use crate::diagnostico::metricas::Metricas;

pub const CUADROS_POR_SEGUNDO: u64 = 75;

/// Lo que pide la app, en cuadros. Sin `fin`, hasta el final del archivo
#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
pub struct TramoPedido {
    pub inicio: u64,
    #[serde(default)]
    pub fin: Option<u64>,
}

/// El trozo dentro del archivo abierto, en frames
pub struct Tramo {
    inicio: u64,
    /// u64::MAX = hasta el final del archivo
    fin: u64,
    /// Cuántos frames dura; None = el archivo no dice cuánto dura
    pub largo: Option<u64>,
    /// La duración del archivo entero (frames, ms): la que necesita el decodificador
    entero: (Option<u64>, Option<u64>),
    /// Ya se buscó el principio
    colocado: bool,
    /// Ya se entregó todo
    terminado: bool,
}

/// Deja `a` como si fuera solo ese trozo
pub fn aplicar(a: &mut Abierto, pedido: TramoPedido) -> Result<(), ErrorMotor> {
    let f = a.info.frecuencia.unwrap_or(0) as u64;
    let en_frames = |cuadros: u64| cuadros.saturating_mul(f) / CUADROS_POR_SEGUNDO;
    let total = a.frames_totales();
    let inicio = en_frames(pedido.inicio);
    let fin = pedido.fin.map(en_frames).filter(|x| total.is_none_or(|t| *x < t));
    if inicio >= fin.or(total).unwrap_or(u64::MAX) {
        return Err(ErrorMotor::fatal("ARCHIVO_INCOMPLETO", "La pista del .cue empieza después del final del archivo"));
    }
    if inicio == 0 && fin.is_none() {
        return Ok(());
    }
    let largo = fin.or(total).map(|x| x - inicio);
    let entero = (a.info.duracion_frames, a.info.duracion_ms);
    a.info.duracion_ms = largo.map(|n| n * 1000 / f.max(1)).or(a.info.duracion_ms.map(|ms| ms.saturating_sub(inicio * 1000 / f.max(1))));
    a.info.duracion_frames = largo;
    // Los extremos que unen dos archivos DSD no son los de este trozo
    a.empalme = None;
    a.tramo = Some(Tramo { inicio, fin: fin.unwrap_or(u64::MAX), largo, entero, colocado: false, terminado: false });
    Ok(())
}

/// La decodificación de una pista con `tramo`: la del archivo, contada desde su principio
pub(crate) fn decodificar(
    abierto: &mut Abierto,
    metricas: &Metricas,
    parar: &AtomicBool,
    buscar: &AtomicU64,
    mut entregar: impl FnMut(Entrega<'_>) -> bool,
    mut aviso: impl FnMut(&'static str, Nivel, String),
) -> FinDecodificacion {
    let Some(mut t) = abierto.tramo.take() else { return decodificar_entero(abierto, metricas, parar, buscar, entregar, aviso) };
    let f = abierto.info.frecuencia.unwrap_or(0).max(1) as u64;
    let (inicio, fin) = (t.inicio, t.fin);
    let a_ms = |frame: u64| frame.saturating_mul(1000) / f;
    let final_ = t.largo.map_or(fin, |n| inicio + n);

    // Dentro, el archivo entero: sus duraciones, y lo que se oía contado desde su principio
    let visibles = std::mem::replace(&mut abierto.info.duracion_frames, t.entero.0);
    let visible_ms = std::mem::replace(&mut abierto.info.duracion_ms, t.entero.1);
    let oida = abierto.oida_ms.take();
    let oida_archivo = Arc::new(AtomicU64::new(0));
    abierto.oida_ms = oida.as_ref().map(|_| oida_archivo.clone());

    let interno = AtomicU64::new(SIN_BUSQUEDA);
    // El frame que se está buscando, y si es el principio de la pista (de eso no se entera la sesión)
    let objetivo: Cell<Option<u64>> = Cell::new(None);
    let propia = Cell::new(false);
    let ir_a = |frame: u64| {
        objetivo.set(Some(frame));
        // Un poco antes: el ms no cae justo en el frame, y lo que sobra se recorta
        interno.store(a_ms(frame).saturating_sub(1), Relaxed);
    };
    // Pasa la búsqueda de la sesión al archivo. false = es el final de la pista: no hay nada que decodificar
    let pasar_busqueda = || {
        let ms = buscar.swap(SIN_BUSQUEDA, Relaxed);
        if ms == SIN_BUSQUEDA {
            return true;
        }
        let frame = inicio.saturating_add(ms.saturating_mul(f) / 1000);
        if frame >= final_ {
            return false;
        }
        oida_archivo.store(oida.as_ref().map_or(0, |o| o.load(Relaxed)).saturating_add(a_ms(inicio)), Relaxed);
        propia.set(false);
        ir_a(frame);
        true
    };
    let marca_del_final = || Entrega::Busqueda { ms: a_ms(final_ - inicio), frame: final_ - inicio };

    let mut detenido = false;
    let resultado = if !pasar_busqueda() {
        t.terminado = true;
        detenido = !entregar(marca_del_final());
        FinDecodificacion::FinNormal
    } else {
        if objetivo.get().is_some() {
            t.terminado = false;
        } else if !t.colocado && inicio > 0 {
            propia.set(true);
            ir_a(inicio);
        }
        t.colocado = true;
        if t.terminado {
            FinDecodificacion::FinNormal
        } else {
            // El frame del archivo que se entrega ahora, y desde cuál cuenta
            let mut pos = abierto.posicion;
            let mut desde = inicio;
            let terminado = &mut t.terminado;
            decodificar_entero(abierto, metricas, parar, &interno, |e| {
                let sigue = match e {
                    Entrega::Busqueda { frame, .. } => {
                        pos = frame;
                        let pedido = objetivo.take().unwrap_or(frame);
                        // Si cayó lejos es que falló y volvió a donde iba
                        let cerca = frame <= pedido && pedido - frame <= f / 50;
                        desde = if cerca || propia.get() { pedido } else { frame.max(inicio) };
                        if propia.replace(false) {
                            true
                        } else {
                            let en = desde.max(frame).min(final_) - inicio;
                            entregar(Entrega::Busqueda { ms: a_ms(en), frame: en })
                        }
                    }
                    Entrega::Audio(m, c) => {
                        let n = (m.len() / c.max(1)) as u64;
                        let quitar = desde.saturating_sub(pos).min(n);
                        let hasta = fin.saturating_sub(pos).min(n);
                        pos += n;
                        metricas.frames_recortados_busqueda.fetch_add(quitar + (n - hasta), Relaxed);
                        *terminado = pos >= fin;
                        quitar >= hasta || entregar(Entrega::Audio(&m[quitar as usize * c..hasta as usize * c], c))
                    }
                    // El decodificador en línea nunca lo entrega
                    Entrega::Convertido(_) => true,
                };
                detenido = !sigue;
                if !sigue || *terminado {
                    return false;
                }
                if !pasar_busqueda() {
                    *terminado = true;
                    detenido = !entregar(marca_del_final());
                    return false;
                }
                true
            }, |c, n, texto| {
                if !(propia.get() && c == codigo::BUSQUEDA) { aviso(c, n, texto) }
            })
        }
    };

    abierto.info.duracion_frames = visibles;
    abierto.info.duracion_ms = visible_ms;
    abierto.oida_ms = oida;
    let (terminado, largo) = (t.terminado, t.largo);
    abierto.tramo = Some(t);
    match resultado {
        _ if detenido => FinDecodificacion::Detenido,
        _ if terminado => FinDecodificacion::FinNormal,
        // El archivo está cortado antes del final de esta pista
        FinDecodificacion::ArchivoIncompleto { esperados, obtenidos } => {
            FinDecodificacion::ArchivoIncompleto { esperados: largo.unwrap_or(esperados.saturating_sub(inicio)), obtenidos: obtenidos.saturating_sub(inicio) }
        }
        otro => otro,
    }
}
