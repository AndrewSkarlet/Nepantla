//! Un DFF con DST, el DSD comprimido de los SACD (0.36.0). Las tramas las descomprime Nepantla Codecs y, puestas una tras otra,
//! son como los datos de un DFF normal: las convierte `dsd`, igual que las de un SACD.
//!
//! Dentro del bloque `DST ` va cada trama en su `DSTF`, a veces con su comprobación (`DSTC`) detrás. No todas miden lo mismo: para
//! saltar hace falta el índice (`DSTI`), que es opcional, o recorrer las cabeceras.

use std::io::{Error, ErrorKind, Read, Seek, SeekFrom};
use std::sync::atomic::{AtomicU32, Ordering::Relaxed};
use std::sync::Arc;

use nepantla_codecs::dst;
use symphonia::core::io::MediaSource;

use crate::contratos::ErrorMotor;
use crate::decodificador::AUN_NO_COMPATIBLE;
use crate::dsd::{corrupto, error_lectura, CabeceraDsd, OpcionesDsd, SILENCIO_DSD};
use crate::propios::{Descripcion, DsdConDanos, FuentePropia};

/// Dónde están las tramas, según la cabecera
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Donde {
    pub tramas: u32,
    pub por_segundo: u16,
    /// El primer bloque después de FRTE, y donde acaban
    pub inicio: u64,
    pub fin: u64,
    /// El contenido de DSTI y su tamaño
    pub indice: Option<(u64, u64)>,
}

impl Donde {
    /// Los de cada canal en una trama ya descomprimida: 4704 en un SACD
    pub fn bytes_por_trama(&self, frecuencia: u32) -> Result<usize, ErrorMotor> {
        let bits = self.por_segundo as u32 * 8;
        if bits == 0 || !frecuencia.is_multiple_of(bits) || !(1..=TRAMA_MAX).contains(&(frecuencia / bits)) {
            return Err(corrupto(format!("DSDIFF con DST de {} tramas por segundo a {frecuencia} Hz", self.por_segundo)));
        }
        Ok((frecuencia / bits) as usize)
    }
}

/// Bytes por canal de una trama de DSD512: más no lo escribe nadie
const TRAMA_MAX: u32 = 8 * 4704;
/// Bloques que no son una trama, entre una y otra. Lo normal es uno
const OTROS_SEGUIDOS_MAX: usize = 16;
/// Cabeceras dañadas que se aguantan: buscar tras cada una cuesta
const DANADAS_MAX: usize = 1_000;
/// Hasta dónde se busca la trama que sigue a una cabecera dañada
const BUSCAR_MAX: usize = 1 << 20;

pub fn abrir(mut fuente: Box<dyn MediaSource>, cab: &CabeceraDsd, opciones: OpcionesDsd) -> Result<(Box<dyn FuentePropia>, Descripcion), ErrorMotor> {
    let donde = cab.dst.ok_or_else(|| corrupto("DSDIFF sin DST"))?;
    let bytes = donde.bytes_por_trama(cab.frecuencia)?;
    let largo = fuente.seek(SeekFrom::End(0)).map_err(error_lectura)?;
    let danos = Arc::new(AtomicU32::new(0));
    let mut flujo = Flujo {
        archivo: Tramas { fuente, sigue: donde.inicio, fin: donde.fin.min(largo), leidas: Vec::new(), acabo: false, danadas: 0, maximo: bytes * cab.canales * 2 + 64, indice: None, trozo: None },
        dst: dst::Decoder::new(cab.canales, bytes), tamano: bytes * cab.canales, hay: donde.tramas as u64, pos: 0, trama: None, danos: danos.clone(),
    };
    flujo.archivo.usar_indice(&donde).map_err(error_lectura)?;
    let final_a_mano = flujo.archivo.indice.is_some();
    // Las que no se saben descomprimir no deben sonar a silencio, sino decirlo. Con índice se mira también la de en medio
    for n in [Some(0), final_a_mano.then_some(flujo.hay / 2)].into_iter().flatten() {
        if let Some(datos) = flujo.archivo.leer(n).map_err(error_lectura)? {
            if let Err(e @ nepantla_codecs::Error::Unsupported(_)) = flujo.dst.decode(&datos) {
                return Err(ErrorMotor::fatal("CODEC_NO_SOPORTADO", format!("{AUN_NO_COMPATIBLE}: DSDIFF con un DST que no se sabe leer ({e})")));
            }
        }
    }
    if !final_a_mano && flujo.archivo.leidas.is_empty() {
        return Err(corrupto("DSDIFF con DST sin ninguna trama"));
    }
    let (dsd, mut d) = crate::dsd::abrir_flujo(Box::new(flujo), cab, "DFF", opciones)?;
    d.decodificador = format!("{} (DST) + {}", crate::codecs::BIBLIOTECA, d.decodificador);
    Ok((Box::new(DsdConDanos { dsd, danos, final_a_mano }), d))
}

/// Dónde empiezan los datos de una trama y cuánto miden. 0 bytes: su cabecera está dañada
type Lugar = (u64, u32);

/// Las tramas como están en el archivo
struct Tramas {
    fuente: Box<dyn MediaSource>,
    /// Dónde buscar la primera que falta en `leidas`
    sigue: u64,
    fin: u64,
    /// Las que ya se encontraron, desde la primera y sin huecos
    leidas: Vec<Lugar>,
    /// Ya no hay más
    acabo: bool,
    /// Cabeceras dañadas
    danadas: usize,
    /// Una trama más larga que esto no es una trama
    maximo: usize,
    /// Dónde está el índice, y lo que hay que restar a lo que dice para llegar a la cabecera de la trama
    indice: Option<(u64, u64)>,
    /// Lo último que se recorrió desde en medio del archivo, porque ahí el índice estaba dañado
    trozo: Option<Trozo>,
}

/// Tramas seguidas, desde la `primera`. Los demás, como en `Tramas`
#[derive(Default)]
struct Trozo { primera: u64, sigue: u64, leidas: Vec<Lugar>, acabo: bool, danadas: usize }

/// Hasta cuántas entradas atrás se busca una buena, con una parte del índice dañada
const ATRAS_MAX: u64 = 4_096;
/// Un poco más allá del trozo se sigue por él; más lejos, seguro que hay una buena más cerca
const TROZO_SIGUE: u64 = 64;
/// Cuántas entradas repartidas por el índice se miran al abrir
const MUESTRAS_INDICE: u64 = 16;

impl Tramas {
    fn en<const N: usize>(&mut self, pos: u64) -> std::io::Result<Option<[u8; N]>> {
        let mut b = [0; N];
        self.fuente.seek(SeekFrom::Start(pos))?;
        match self.fuente.read_exact(&mut b) {
            Ok(()) => Ok(Some(b)),
            Err(e) if e.kind() == ErrorKind::UnexpectedEof => Ok(None),
            Err(e) => Err(e),
        }
    }

    /// El nombre y el tamaño del bloque que hay ahí
    fn cabecera(&mut self, pos: u64) -> std::io::Result<Option<([u8; 4], u64)>> {
        Ok(self.en::<12>(pos)?.map(|b| (std::array::from_fn(|i| b[i]), u64::from_be_bytes(std::array::from_fn(|i| b[4 + i])))))
    }

    /// El índice sirve si es del tamaño justo y casi todo lo que se mira de él apunta a una trama. Lo que apunta puede ser la cabecera de la trama o sus datos:
    /// se mira cuál. Con unas entradas dañadas sigue sirviendo: antes bastaba la primera o la última para recorrer el archivo entero en cada salto
    fn usar_indice(&mut self, donde: &Donde) -> std::io::Result<()> {
        let Some((pos, _)) = donde.indice.filter(|(_, tam)| donde.tramas > 0 && *tam == donde.tramas as u64 * 12) else { return Ok(()) };
        self.lugar(0)?;
        let Some(primera) = self.leidas.first().map(|l| l.0) else { return Ok(()) };
        let ultima = donde.tramas as u64 - 1;
        let mut miradas: Vec<u64> = (0..=MUESTRAS_INDICE).map(|k| ultima * k / MUESTRAS_INDICE).collect();
        miradas.dedup();
        for resta in [12, 0] {
            self.indice = Some((pos, resta));
            let (mut buenas, mut antes, mut en_orden) = (0, 0, true);
            for n in &miradas {
                let Some(l) = self.por_indice(*n)? else { continue };
                // La primera, si se lee, es la primera; y las demás van una detrás de otra
                en_orden &= l.0 > antes && l.0 >= primera && (*n > 0 || l.0 == primera);
                (buenas, antes) = (buenas + 1, l.0);
            }
            if en_orden && buenas * 4 >= miradas.len() * 3 { return Ok(()); }
        }
        self.indice = None;
        Ok(())
    }

    /// La trama `n` según el índice, si de verdad hay una ahí
    fn por_indice(&mut self, n: u64) -> std::io::Result<Option<Lugar>> {
        let Some((indice, resta)) = self.indice else { return Ok(None) };
        let Some(b) = self.en::<8>(indice + n * 12)? else { return Ok(None) };
        let Some(pos) = u64::from_be_bytes(b).checked_sub(resta).filter(|p| *p < self.fin) else { return Ok(None) };
        Ok(match self.cabecera(pos)? {
            Some((id, tam)) if self.es_trama(pos, &id, tam) => Some((pos + 12, tam as u32)),
            _ => None,
        })
    }

    fn es_trama(&self, pos: u64, id: &[u8; 4], tam: u64) -> bool {
        id == b"DSTF" && tam > 0 && tam <= self.maximo as u64 && pos + 12 + tam <= self.fin
    }

    /// Dónde está la trama `n`. None: el archivo se acaba antes
    fn lugar(&mut self, n: u64) -> std::io::Result<Option<Lugar>> {
        if let Some(l) = self.por_indice(n)? {
            return Ok(Some(l));
        }
        if self.indice.is_some() && self.leidas.len() as u64 <= n && self.desde_cerca(n)? {
            return Ok(self.trozo.as_ref().and_then(|t| t.leidas.get((n - t.primera) as usize)).copied());
        }
        while self.leidas.len() as u64 <= n && !self.acabo {
            self.avanzar()?;
        }
        Ok(self.leidas.get(n as usize).copied())
    }

    /// El índice no sirve justo ahí: se recorre desde la última entrada buena, no desde el principio. false: no hay ninguna cerca
    fn desde_cerca(&mut self, n: u64) -> std::io::Result<bool> {
        let sirve = |t: &Trozo| t.primera <= n && n - t.primera < t.leidas.len() as u64 + TROZO_SIGUE;
        if !self.trozo.as_ref().is_some_and(sirve) {
            let mut buena = None;
            for m in (n.saturating_sub(ATRAS_MAX)..n).rev() {
                if let Some(l) = self.por_indice(m)? { buena = Some((m, l)); break; }
            }
            let Some((primera, l)) = buena else { return Ok(false) };
            self.trozo = Some(Trozo { primera, sigue: l.0 - 12, ..Trozo::default() });
        }
        let Some(mut t) = self.trozo.take() else { return Ok(false) };
        self.cambiar_por(&mut t);
        let mut fallo = Ok(());
        while fallo.is_ok() && self.leidas.len() as u64 <= n - t.primera && !self.acabo { fallo = self.avanzar(); }
        self.cambiar_por(&mut t);
        self.trozo = Some(t);
        fallo.map(|()| true)
    }

    /// `avanzar` trabaja sobre lo de aquí: se le presta el trozo
    fn cambiar_por(&mut self, t: &mut Trozo) {
        std::mem::swap(&mut self.sigue, &mut t.sigue);
        std::mem::swap(&mut self.leidas, &mut t.leidas);
        std::mem::swap(&mut self.acabo, &mut t.acabo);
        std::mem::swap(&mut self.danadas, &mut t.danadas);
    }

    /// Hasta qué trama hay, cuando ya se llegó a donde se corta
    fn hasta(&self) -> u64 {
        self.trozo.as_ref().filter(|t| t.acabo).map_or(self.leidas.len() as u64, |t| t.primera + t.leidas.len() as u64)
    }

    /// Encuentra una trama más
    fn avanzar(&mut self) -> std::io::Result<()> {
        for _ in 0..OTROS_SEGUIDOS_MAX {
            let pos = self.sigue;
            let Some((id, tam)) = self.cabecera(pos)?.filter(|_| pos + 12 <= self.fin) else { break };
            let sigue = tam.checked_add(pos + 12 + (tam & 1));
            if self.es_trama(pos, &id, tam) {
                self.leidas.push((pos + 12, tam as u32));
                self.sigue = pos + 12 + tam + (tam & 1);
                return Ok(());
            }
            match sigue.filter(|s| *s <= self.fin) {
                Some(s) if id != *b"DSTF" && id.iter().all(|c| (b' '..=b'~').contains(c)) => self.sigue = s,
                // Dañada, o la última de un archivo cortado
                _ => return self.recuperar(pos),
            }
        }
        self.acabo = true;
        Ok(())
    }

    /// Ahí debía haber una trama y su cabecera no se entiende: cuenta como dañada, y sigue la primera que se encuentre
    fn recuperar(&mut self, pos: u64) -> std::io::Result<()> {
        self.danadas += 1;
        if self.danadas > DANADAS_MAX {
            self.acabo = true;
            return Ok(());
        }
        let mut b = Vec::new();
        self.fuente.seek(SeekFrom::Start(pos + 4))?;
        (&mut self.fuente).take(BUSCAR_MAX as u64).read_to_end(&mut b)?;
        for (i, _) in b.windows(4).enumerate().filter(|(_, w)| w == b"DSTF") {
            let otra = pos + 4 + i as u64;
            if self.cabecera(otra)?.is_some_and(|(id, tam)| self.es_trama(otra, &id, tam)) {
                self.leidas.push((pos, 0));
                self.sigue = otra;
                return Ok(());
            }
        }
        self.acabo = true;
        Ok(())
    }

    /// Lo que hay en la trama `n`; vacío si está dañada. None: el archivo se acaba antes
    fn leer(&mut self, n: u64) -> std::io::Result<Option<Vec<u8>>> {
        let Some((pos, tam)) = self.lugar(n)? else { return Ok(None) };
        let mut datos = vec![0; tam as usize];
        self.fuente.seek(SeekFrom::Start(pos))?;
        self.fuente.read_exact(&mut datos)?;
        Ok(Some(datos))
    }
}

/// Las tramas ya descomprimidas, como un solo archivo de datos DSD
struct Flujo {
    archivo: Tramas,
    dst: dst::Decoder,
    /// Bytes de una trama descomprimida, con todos los canales
    tamano: usize,
    /// Las que dice el archivo, o las que hay, cuando se llega a donde se corta
    hay: u64,
    pos: u64,
    /// La que se está leyendo
    trama: Option<(u64, Vec<u8>)>,
    danos: Arc<AtomicU32>,
}

impl Flujo {
    /// Deja lista la trama `n`. Una dañada va en silencio, para que las demás suenen en su sitio. false: ya no hay
    fn preparar(&mut self, n: u64) -> std::io::Result<bool> {
        if self.trama.as_ref().is_some_and(|t| t.0 == n) {
            return Ok(true);
        }
        let Some(datos) = self.archivo.leer(n)? else {
            self.hay = self.archivo.hasta();
            return Ok(false);
        };
        let datos = match self.dst.decode(&datos) {
            Ok(d) => d.to_vec(),
            Err(_) => {
                self.danos.fetch_add(1, Relaxed);
                vec![SILENCIO_DSD; self.tamano]
            }
        };
        self.trama = Some((n, datos));
        Ok(true)
    }
}

impl Read for Flujo {
    fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> {
        let (n, desde) = (self.pos / self.tamano as u64, (self.pos % self.tamano as u64) as usize);
        if n >= self.hay || b.is_empty() || !self.preparar(n)? {
            return Ok(0);
        }
        let trama = self.trama.as_ref().map_or(&[][..], |t| &t.1[desde..]);
        let cuantos = trama.len().min(b.len());
        b[..cuantos].copy_from_slice(&trama[..cuantos]);
        self.pos += cuantos as u64;
        Ok(cuantos)
    }
}

impl Seek for Flujo {
    fn seek(&mut self, a: SeekFrom) -> std::io::Result<u64> {
        let pos = match a {
            SeekFrom::Start(p) => Some(p),
            SeekFrom::Current(d) => self.pos.checked_add_signed(d),
            SeekFrom::End(d) => (self.hay * self.tamano as u64).checked_add_signed(d),
        };
        self.pos = pos.ok_or(Error::from(ErrorKind::InvalidInput))?;
        Ok(self.pos)
    }
}

impl MediaSource for Flujo {
    fn is_seekable(&self) -> bool { true }
    fn byte_len(&self) -> Option<u64> { Some(self.hay * self.tamano as u64) }
}

#[cfg(test)]
mod pruebas {
    use crate::decodificador::{FinDecodificacion, SIN_BUSQUEDA};
    use crate::dsd::pruebas_hostiles::{abrir_hostil, bloque_dff, frm8, prop};
    use crate::pruebas_formatos::{abrir_bytes, correr, lector};
    use crate::sacd::pruebas::{a_dst, senal_dff};

    const FRECUENCIA: u32 = 2_822_400;
    const TRAMA: usize = 2 * 4704;

    /// Cómo escribir el archivo: lo que varía de un programa a otro
    #[derive(Clone, Copy, Default)]
    struct Como {
        /// Con índice, y lo que apunta desde el principio de la trama: 0, su cabecera; 12, sus datos
        indice: Option<u64>,
        comprobacion: bool,
    }

    /// El DFF, y dónde empieza la cabecera de cada trama
    fn dff_dst(tramas: &[Vec<u8>], como: Como) -> (Vec<u8>, Vec<usize>) {
        let mut p = prop(FRECUENCIA, 2, 4, &[]);
        let en = p.windows(4).position(|w| w == b"CMPR").unwrap() + 12;
        p[en..en + 4].copy_from_slice(b"DST ");
        let mut cuerpo = bloque_dff(b"FVER", 4, &0x0105_0000u32.to_be_bytes());
        cuerpo.extend(bloque_dff(b"PROP", p.len() as u64, &p));
        let mut dst = bloque_dff(b"FRTE", 6, &[&(tramas.len() as u32).to_be_bytes()[..], &75u16.to_be_bytes()].concat());
        let antes = 16 + cuerpo.len() + 12;
        let mut donde = Vec::new();
        for t in tramas {
            donde.push(antes + dst.len());
            dst.extend(bloque_dff(b"DSTF", t.len() as u64, t));
            dst.extend(std::iter::repeat_n(0, t.len() % 2));
            if como.comprobacion {
                dst.extend(bloque_dff(b"DSTC", 4, &[1, 2, 3, 4]));
            }
        }
        cuerpo.extend(bloque_dff(b"DST ", dst.len() as u64, &dst));
        if let Some(mas) = como.indice {
            let i: Vec<u8> = donde.iter().zip(tramas).flat_map(|(d, t)| [&(*d as u64 + mas).to_be_bytes()[..], &(t.len() as u32).to_be_bytes()].concat()).collect();
            cuerpo.extend(bloque_dff(b"DSTI", i.len() as u64, &i));
        }
        (frm8(&cuerpo, None), donde)
    }

    fn comprimidas(datos: &[u8]) -> Vec<Vec<u8>> {
        datos.chunks_exact(TRAMA).map(a_dst).collect()
    }

    #[test]
    fn suena_lo_mismo_que_el_dff_sin_comprimir() {
        let (llano, datos) = senal_dff(0.8);
        let mut tramas = comprimidas(&datos);
        // Una de tamaño impar lleva un byte de relleno detrás
        if tramas.iter().all(|t| t.len() % 2 == 0) {
            tramas[3].push(0);
        }
        // Y una sin comprimir
        tramas[7] = [&[0], &datos[7 * TRAMA..8 * TRAMA]].concat();
        let esperado = correr(&mut abrir_bytes(llano.clone(), "dff"), SIN_BUSQUEDA);
        for (indice, comprobacion) in [(None, false), (None, true), (Some(0), false), (Some(12), true), (Some(5), false)] {
            let (v, _) = dff_dst(&tramas, Como { indice, comprobacion });
            let mut a = abrir_bytes(v.clone(), "dff");
            assert_eq!((a.info.contenedor.as_deref(), a.info.codec.as_deref(), a.info.duracion_ms), (Some("DFF"), Some("DSD"), Some(800)));
            assert!(a.info.decodificador.contains("(DST)"));
            // Sin un índice que sirva no se va al final al abrir: habría que recorrer el archivo
            let (mut directo, _) = crate::propios::abrir(crate::propios::Tipo::Dff, lector(v.clone())).unwrap_or_else(|e| panic!("{}", e.mensaje));
            assert_eq!(directo.empalme().is_some(), matches!(indice, Some(0 | 12)), "{indice:?}");
            let c = correr(&mut a, SIN_BUSQUEDA);
            assert!(c.fin == FinDecodificacion::FinNormal && c.salida == esperado.salida, "{indice:?} {comprobacion}");
            for ms in [1, 300, 777, 40] {
                let (c, e) = (correr(&mut abrir_bytes(v.clone(), "dff"), ms), correr(&mut abrir_bytes(llano.clone(), "dff"), ms));
                assert!(c.salida == e.salida && c.ms == e.ms, "{indice:?}, a {ms} ms");
            }
            let m = crate::metadatos::leer(lector(v), "dff");
            assert_eq!((m.codec.as_deref(), m.duracion_ms, m.canales, m.frecuencia), (Some("DSD"), Some(800), Some(2), Some(352_800)));
        }
    }

    #[test]
    fn lo_danado_va_en_silencio_y_lo_demas_en_su_sitio() {
        let (llano, datos) = senal_dff(1.6);
        let esperado = correr(&mut abrir_bytes(llano, "dff"), SIN_BUSQUEDA);
        let tramas = comprimidas(&datos);
        for indice in [None, Some(12)] {
            let (bueno, donde) = dff_dst(&tramas, Como { indice, comprobacion: false });
            // En los datos de la 20; en el nombre de la 40; y en el tamaño de la 60, que diría que llega más allá del final
            let mut v = bueno.clone();
            v[donde[20] + 12] = 0x7f;
            v[donde[40]] = 0;
            v[donde[60] + 4] = 0xff;
            let c = correr(&mut abrir_bytes(v, "dff"), SIN_BUSQUEDA);
            assert_eq!((c.fin, c.salida.len()), (FinDecodificacion::FinNormal, esperado.salida.len()), "{indice:?}");
            // 4704 muestras de cada canal en 1/75 s. Alrededor de cada una, lo que duran los filtros
            let trama = 352_800 / 75 * 2;
            for n in (0..120).filter(|n| ![19, 20, 21, 39, 40, 41, 59, 60, 61].contains(n)) {
                assert!(c.salida[n * trama..(n + 1) * trama] == esperado.salida[n * trama..(n + 1) * trama], "{indice:?}: la trama {n}");
            }
            // Cortado, suena hasta la última entera y lo dice. El índice, que va al final, ya no está
            let c = correr(&mut abrir_bytes(bueno[..donde[90] + 100].to_vec(), "dff"), SIN_BUSQUEDA);
            assert!(matches!(c.fin, FinDecodificacion::ArchivoIncompleto { .. }), "{:?}", c.fin);
            let iguales = 89 * trama;
            assert!(c.salida.len() <= 90 * trama + 2 && c.salida[..iguales] == esperado.salida[..iguales], "{}", c.salida.len());
        }
    }

    #[test]
    fn los_hostiles_no_abren_o_acaban_enseguida() {
        let (_, datos) = senal_dff(0.2);
        let tramas = comprimidas(&datos);
        let (bueno, donde) = dff_dst(&tramas, Como { indice: Some(12), comprobacion: true });
        let en = |que: &[u8]| bueno.windows(4).position(|w| w == que).unwrap();
        let con = |pos: usize, que: &[u8]| {
            let mut v = bueno.clone();
            v[pos..pos + que.len()].copy_from_slice(que);
            v
        };
        const C: Option<&str> = Some("ARCHIVO_CORRUPTO");
        let frte = en(b"FRTE");
        for (nombre, v, esperado) in [
            ("sin FRTE", con(frte, b"NADA"), C),
            ("FRTE de un tamaño imposible", con(frte + 4, &[0xff; 8]), C),
            ("cero tramas", con(frte + 12, &[0; 4]), C),
            ("cero por segundo", con(frte + 16, &[0; 2]), C),
            ("una por segundo", con(frte + 16, &[0, 1]), C),
            ("DST más largo que el archivo", con(frte - 8, &[0x7f; 8]), C),
            ("todas las tramas del mundo", con(frte + 12, &[0xff; 4]), None),
            ("sin nada tras FRTE", bueno[..donde[0]].to_vec(), C),
            ("índice con basura", con(en(b"DSTI") + 12, &[0xff; 24]), None),
            ("índice que apunta al principio", con(en(b"DSTI") + 12, &[0; 24]), None),
        ] {
            let (codigo, tardo) = abrir_hostil(&v, "dff");
            assert_eq!(codigo, esperado, "{nombre}");
            assert!(tardo.as_secs() < 2, "{nombre}: {tardo:?}");
            if codigo.is_none() {
                let mut a = abrir_bytes(v, "dff");
                correr(&mut a, 100);
            }
        }
        // Miles de cabeceras malas seguidas
        let malas: Vec<Vec<u8>> = (0..5_000).map(|i| if i % 2 == 0 { Vec::new() } else { vec![0x80] }).collect();
        let t = std::time::Instant::now();
        correr(&mut abrir_bytes(dff_dst(&malas, Como::default()).0, "dff"), SIN_BUSQUEDA);
        assert!(t.elapsed().as_secs() < 20, "{:?}", t.elapsed());
    }

    /// Andrew, 29 dic 2026: con el índice dañado, adelantar tardaba. Con unas entradas malas se recorre desde la buena más cercana, y suena lo mismo
    #[test]
    fn con_parte_del_indice_danada_no_se_recorre_desde_el_principio() {
        use super::*;
        struct Cuenta(std::io::Cursor<Vec<u8>>, Arc<AtomicU32>);
        impl Read for Cuenta { fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> { self.1.fetch_add(1, Relaxed); self.0.read(b) } }
        impl Seek for Cuenta { fn seek(&mut self, a: SeekFrom) -> std::io::Result<u64> { self.0.seek(a) } }
        impl MediaSource for Cuenta { fn is_seekable(&self) -> bool { true } fn byte_len(&self) -> Option<u64> { None } }
        let tramas: Vec<Vec<u8>> = (0..5_000usize).map(|i| vec![0x80; 20 + i % 7]).collect();
        let (bueno, donde) = dff_dst(&tramas, Como { indice: Some(12), comprobacion: true });
        let indice = bueno.windows(4).position(|w| w == b"DSTI").unwrap() + 12;
        let abrir = |v: Vec<u8>| {
            let (leidas, fin) = (Arc::new(AtomicU32::new(0)), v.len() as u64);
            let mut t = Tramas { fuente: Box::new(Cuenta(std::io::Cursor::new(v), leidas.clone())), sigue: donde[0] as u64, fin, leidas: vec![], acabo: false, danadas: 0, maximo: 1_000, indice: None, trozo: None };
            t.usar_indice(&Donde { tramas: 5_000, por_segundo: 75, inicio: donde[0] as u64, fin, indice: Some((indice as u64, 60_000)) }).unwrap();
            (t, leidas)
        };
        // La primera, la última, un trozo de 50 en medio, y una más
        let mut v = bueno.clone();
        for n in (0..1).chain(3_000..3_050).chain([4_200, 4_999]) { v[indice + n * 12..indice + n * 12 + 8].fill(0xff); }
        let (mut t, leidas) = abrir(v);
        assert!(t.indice.is_some(), "unas entradas malas no tiran el índice");
        leidas.store(0, Relaxed);
        for n in [3_049u64, 3_000, 4_200, 4_999, 2_000, 3_020, 0] { assert_eq!(t.lugar(n).unwrap().unwrap().0, donde[n as usize] as u64 + 12, "la {n}"); }
        assert!(leidas.load(Relaxed) < 600, "{} lecturas", leidas.load(Relaxed));
        // Pasado el final, dice cuántas hay
        assert_eq!((t.lugar(5_000).unwrap(), t.hasta()), (None, 5_000));
        // De otro archivo: no apunta a tramas, y no se usa
        let mut v = bueno;
        for n in 0..5_000 { v[indice + n * 12 + 7] ^= 0x55; }
        let (mut t, _) = abrir(v);
        assert!(t.indice.is_none());
        assert_eq!(t.lugar(3_000).unwrap().unwrap().0, donde[3_000] as u64 + 12);
    }

    /// Para comparar con ffmpeg como programa aparte: deja el mismo sonido con DST y sin él en la carpeta de NEPANTLA_DST
    #[test]
    #[ignore]
    fn escribir_para_ffmpeg() {
        let carpeta = std::path::PathBuf::from(std::env::var("NEPANTLA_DST").unwrap());
        let (llano, datos) = senal_dff(1.6);
        std::fs::write(carpeta.join("llano.dff"), llano).unwrap();
        for (nombre, indice) in [("dst.dff", None), ("dst_indice.dff", Some(12))] {
            std::fs::write(carpeta.join(nombre), dff_dst(&comprimidas(&datos), Como { indice, comprobacion: true }).0).unwrap();
        }
    }
}
