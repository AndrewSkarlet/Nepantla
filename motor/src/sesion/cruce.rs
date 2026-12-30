//! Crossfade (0.23.0): la pista que sale y la que entra suenan a la vez en la MISMA salida.
//!
//! - Cada una es una `Voz`: su hilo la decodifica, le aplica su ReplayGain y la lleva a la
//!   frecuencia de salida; aquí pasa por SU ecualizador y se guarda en su historial.
//! - El hilo de la sesión suma las voces con su ganancia (en f64) y sigue por el nivelador de
//!   siempre: la suma puede pasar de 0 dBFS, así que durante la mezcla va el limitador, y a 16
//!   bits el dither. Al terminar salen los dos si la pista no los pedía.
//! - Todo se cuenta en frames de salida absolutos (los de `Compartido::posicion_frames`): la
//!   ganancia de cada voz solo depende del frame, así que se puede volver a mezclar.
//! - Automático: empieza en el frame donde a la que sale le quedan los segundos pedidos.
//! - «Siguiente» y «anterior»: el búfer ya lleva ~1 s de la que suena. Se vuelve a mezclar desde
//!   lo que está por oírse (con el historial) y el callback se salta la versión vieja
//!   (`Compartido::corte_en`): el fundido empieza al momento y sin costura.
//! - Buscar durante el fundido: igual. La que sale sigue bajando como iba y la que entra vuelve a entrar
//!   desde abajo en la posición nueva, en 2 s y siempre por debajo de su curva normal; lo de la posición
//!   vieja se apaga en 50 ms. Mientras la nueva se decodifica sigue sonando la vieja (0.24.0). Si la otra ya acabó, termina de subir igual. La mezcla no se da por
//!   terminada hasta que todo eso se OYE, no solo hasta que está escrito.

use super::*;

/// Lo más corto que vale la pena mezclar; con menos, gapless
pub const CRUCE_MINIMO_MS: u64 = 500;
/// El máximo de Ajustes (12 s)
pub const CRUCE_MAXIMO_MS: u32 = 12_000;
/// Frames que se mezclan por vuelta (ms)
const BLOQUE_MS: u64 = 20;
/// Al saltar, la mezcla nueva empieza esto después de lo que se oye (que dé tiempo a escribirla)
const MARGEN_SALTO_MS: u64 = 60;
/// Si en esta sesión alguna mezcla rehecha llegó tarde, el margen crece lo que faltó, hasta esto
const MARGEN_EXTRA_MAX_MS: u64 = 300;
/// Al buscar en la que entra, la mezcla se rehace cuando la posición nueva ya tiene este audio listo
const LISTO_AL_BUSCAR_MS: u64 = 400;
/// Lo que se deja en el búfer mientras tanto: lo escrito se va a volver a mezclar
const BUFER_AL_BUSCAR_MS: u64 = 300;
/// Lo que oye el limitador antes del corte, para llegar a él con la ganancia que ya llevaba
const CALENTAR_LIMITADOR_MS: u64 = 300;
const CALENTAR_MAX_FRAMES: u64 = 96_000;
/// Audio que cada voz tiene convertido por adelantado (ms)
const ADELANTO_VOZ_MS: u64 = 2_000;
/// Lo que se recuerda de lo ya mezclado: el búfer (1 s), el margen y el calentamiento
const HISTORIAL_MS: u64 = 2_900;
/// Al buscar durante el fundido: en cuánto se apaga la posición vieja de la misma canción
const RELEVO_MS: u64 = 50;
/// ...y en cuánto vuelve a subir en la nueva. Con su misma subida aparecía de golpe, casi al nivel de la
/// que sale, y sonaba cargado
const SUBIDA_TRAS_BUSCAR_MS: u64 = 2_000;

/// Por qué se dejó de decodificar la pista: empieza una mezcla
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(super) enum Pedido {
    /// A la que suena le quedan `largo` frames de salida
    Automatico { token: u64, largo: u64 },
    /// «Siguiente» o «anterior»
    Salto,
}

// ---------- Ganancias ----------

/// Ganancias (la que sale, la que entra) con el fundido en `t` (0 a 1). Potencia constante: dos
/// canciones distintas suman el mismo nivel todo el rato. Lineal: nunca suma más de 1, pero a la
/// mitad el nivel baja 3 dB.
pub(super) fn ganancias(t: f64, lineal: bool) -> (f64, f64) {
    let t = t.clamp(0.0, 1.0);
    if t == 0.0 || t == 1.0 {
        return (1.0 - t, t);
    }
    if lineal {
        return (1.0 - t, t);
    }
    let (s, c) = (t * std::f64::consts::FRAC_PI_2).sin_cos();
    (c, s)
}

/// Los fundidos de una voz: (primer frame, largo)
#[derive(Clone, Copy, Debug, Default)]
pub(super) struct Fundidos {
    pub entrada: Option<(u64, u64)>,
    pub salida: Option<(u64, u64)>,
    /// Entró por una búsqueda: sube otra vez desde cero, sobre `entrada`, que sigue donde iba (así nunca
    /// pasa de su curva normal)
    pub relevo: Option<(u64, u64)>,
}

impl Fundidos {
    pub fn ganancia(&self, n: u64, lineal: bool) -> f64 {
        let t = |(desde, largo): (u64, u64)| (n as f64 - desde as f64) / largo.max(1) as f64;
        let entra = self.entrada.map_or(1.0, |f| ganancias(t(f), lineal).1);
        let sale = self.salida.map_or(1.0, |f| ganancias(t(f), lineal).0);
        // Empieza y termina suave: al principio sube poco
        entra * sale * self.relevo.map_or(1.0, |f| (t(f).clamp(0.0, 1.0) * std::f64::consts::FRAC_PI_2).sin().powi(2))
    }
    /// El frame donde acaba el último de sus fundidos
    fn fin(&self) -> u64 {
        [self.entrada, self.salida, self.relevo].iter().flatten().map(|(d, l)| d + l).max().unwrap_or(0)
    }
    fn callada(&self, n: u64) -> bool {
        self.salida.is_some_and(|(desde, largo)| n >= desde + largo)
    }
}

// ---------- Historial ----------

/// Lo último que pasó por el ecualizador (f64 estéreo), numerado en frames de salida. Con el
/// crossfade apagado solo cuenta, no guarda nada.
pub(super) struct Historial {
    /// Número del frame que sigue
    fin: u64,
    tope: usize,
    datos: VecDeque<f64>,
}

impl Historial {
    pub fn nuevo(fin: u64, frecuencia: u32) -> Self {
        Self { fin, tope: (frecuencia as u64 * HISTORIAL_MS / 1000) as usize * 2, datos: VecDeque::new() }
    }
    pub fn fin(&self) -> u64 { self.fin }
    /// Primer frame que se recuerda
    pub fn desde(&self) -> u64 { self.fin - (self.datos.len() / 2) as u64 }
    pub fn agregar(&mut self, datos: &[f64], guardar: bool) {
        self.fin += (datos.len() / 2) as u64;
        if !guardar {
            self.datos = VecDeque::new();
            return;
        }
        self.datos.extend(datos);
        let sobran = self.datos.len().saturating_sub(self.tope);
        self.datos.drain(..sobran);
    }
    /// Búsqueda o salida nueva: lo de antes ya no sigue
    pub fn reiniciar(&mut self, fin: u64) {
        self.datos.clear();
        self.fin = fin;
    }
    /// Copia `frames` frames desde `n`; los que no recuerde van en silencio
    fn leer(&self, n: u64, frames: usize, a: &mut Vec<f64>) {
        a.clear();
        let olvidados = (self.desde().saturating_sub(n) as usize).min(frames);
        a.resize(olvidados * 2, 0.0);
        if olvidados == frames {
            return;
        }
        let i = (n + olvidados as u64 - self.desde()) as usize * 2;
        a.extend(self.datos.range(i.min(self.datos.len())..(i + (frames - olvidados) * 2).min(self.datos.len())));
        a.resize(frames * 2, 0.0);
    }
}

// ---------- El hilo de cada voz ----------

#[derive(Default)]
struct EstadoLinea {
    /// f64 estéreo a la frecuencia de salida, antes del ecualizador
    cola: VecDeque<f64>,
    /// No llegará más
    terminada: bool,
    /// Buscar en la pista (ms): el hilo lo atiende y empieza de nuevo desde ahí
    buscar: Option<u64>,
    /// Dónde cayó la búsqueda de verdad (ms)
    cayo_en: Option<u64>,
    /// El hilo tronó: aunque se busque en ella, no llegará más
    caida: bool,
}

struct Canal {
    estado: Mutex<EstadoLinea>,
    senal: Condvar,
    parar: AtomicBool,
    /// La que sale: al llegar a su final entrega también la cola del remuestreador
    vaciar: AtomicBool,
    /// Terminó de salir: lo que quede no va a sonar
    descartada: AtomicBool,
}

struct Linea {
    canal: Arc<Canal>,
    hilo: Option<std::thread::JoinHandle<PistaConfigurada>>,
}

impl Linea {
    /// `decodificada`: la pista ya se decodificó entera (solo puede faltar vaciar su filtro)
    fn nueva(s: &Arc<Sesion>, pista: PistaConfigurada, saliente: bool, decodificada: bool) -> std::io::Result<Self> {
        let canal = Arc::new(Canal { estado: Default::default(), senal: Condvar::new(), parar: AtomicBool::new(false), vaciar: AtomicBool::new(saliente), descartada: AtomicBool::new(false) });
        let (s, c) = (s.clone(), canal.clone());
        let hilo = std::thread::Builder::new().name("nepantla-cruce".into()).spawn(move || trabajar_protegido(&s, pista, &c, decodificada))?;
        Ok(Self { canal, hilo: Some(hilo) })
    }

    /// Saca `frames` frames (o los que queden si ya terminó, y completa con silencio) y dice cuántos eran
    /// suyos. None si aún no están: espera un poco y se vuelve a preguntar
    fn sacar(&self, frames: usize, a: &mut Vec<f64>) -> Option<usize> {
        a.clear();
        let mut e = self.canal.estado.lock().unwrap_or_else(|p| p.into_inner());
        if e.cola.len() < frames * 2 && !e.terminada {
            let _ = self.canal.senal.wait_timeout(e, Duration::from_millis(20));
            return None;
        }
        let n = e.cola.len().min(frames * 2);
        a.extend(e.cola.drain(..n));
        a.resize(frames * 2, 0.0);
        self.canal.senal.notify_all();
        Some(n / 2)
    }

    /// La pista pasa a sonar desde `ms`. Devuelve una línea con lo que ya estaba convertido de la
    /// posición vieja, para que esa se apague sin corte
    fn buscar(&self, ms: u64) -> Linea {
        let mut e = self.canal.estado.lock().unwrap_or_else(|p| p.into_inner());
        let cola = std::mem::take(&mut e.cola);
        e.terminada = e.caida;
        e.cayo_en = None;
        e.buscar = Some(ms);
        self.canal.senal.notify_all();
        let canal = Canal { estado: Mutex::new(EstadoLinea { cola, terminada: true, ..Default::default() }), senal: Condvar::new(), parar: AtomicBool::new(true),
            vaciar: AtomicBool::new(false), descartada: AtomicBool::new(false) };
        Linea { canal: Arc::new(canal), hilo: None }
    }

    /// ¿Tiene listos `frames` frames, o ya no llegará más?
    fn lista(&self, frames: u64) -> bool {
        let e = self.canal.estado.lock().unwrap_or_else(|p| p.into_inner());
        e.buscar.is_none() && (e.terminada || (e.cola.len() / 2) as u64 >= frames)
    }

    /// Duerme hasta que el hilo entregue algo (o 10 ms)
    fn esperar(&self) {
        let e = self.canal.estado.lock().unwrap_or_else(|p| p.into_inner());
        let _ = self.canal.senal.wait_timeout(e, Duration::from_millis(10));
    }

    fn cayo_en(&self) -> Option<u64> {
        self.canal.estado.lock().unwrap_or_else(|p| p.into_inner()).cayo_en.take()
    }

    /// Se decodificó hasta el final
    fn terminada(&self) -> bool {
        self.canal.estado.lock().unwrap_or_else(|p| p.into_inner()).terminada
    }

    /// La que entraba pasa a salir: si ya se acabó, falta la cola de su filtro
    fn vaciar(&self) {
        let mut e = self.canal.estado.lock().unwrap_or_else(|p| p.into_inner());
        if !self.canal.vaciar.swap(true, Relaxed) {
            e.terminada = e.caida;
        }
        self.canal.senal.notify_all();
    }

    /// Para el hilo y devuelve la pista donde iba: lo convertido y no sacado queda en su preludio
    fn recuperar(mut self) -> Option<PistaConfigurada> {
        self.canal.parar.store(true, Relaxed);
        self.canal.senal.notify_all();
        let mut p = self.hilo.take()?.join().ok()?;
        let mut e = self.canal.estado.lock().unwrap_or_else(|p| p.into_inner());
        let pre = p.abierto.preludio.get_or_insert_with(Default::default);
        let mut convertido: Vec<f64> = e.cola.drain(..).collect();
        convertido.append(&mut pre.convertido);
        pre.convertido = convertido;
        Some(p)
    }
}

impl Drop for Linea {
    /// La que terminó de salir: su hilo acaba solo (no se le espera: puede ir a media de un bloque lento)
    fn drop(&mut self) {
        self.canal.descartada.store(self.hilo.is_some(), Relaxed);
        self.canal.parar.store(true, Relaxed);
        self.canal.senal.notify_all();
    }
}

/// Un pánico en el hilo de una voz no puede dejar a la mezcla esperando ni parecer que se detuvo la sesión:
/// esa pista termina con error y lo demás sigue
fn trabajar_protegido(s: &Arc<Sesion>, mut p: PistaConfigurada, canal: &Canal, decodificada: bool) -> PistaConfigurada {
    let Err(panico) = catch_unwind(AssertUnwindSafe(|| trabajar(s, &mut p, canal, decodificada))) else { return p };
    let texto = format!("Error interno en el hilo de la mezcla: {}", decodificador::texto_de_panico(&*panico));
    if canal.vaciar.load(Relaxed) {
        s.evento_pista(p.token, Modulo::Decodificador, Nivel::Advertencia, codigo::ERROR_DECODIFICADOR, format!("La pista que salía terminó antes: {texto}"), None);
    } else {
        // Lo informa la cadena cuando la siga, como cualquier error de esa pista
        p.abierto.preludio = Some(decodificador::Preludio { fin: Some(FinDecodificacion::ErrorFatal(texto)), ..Default::default() });
    }
    let mut e = canal.estado.lock().unwrap_or_else(|p| p.into_inner());
    (e.terminada, e.caida) = (true, true);
    canal.senal.notify_all();
    drop(e);
    p
}

fn trabajar(s: &Arc<Sesion>, p: &mut PistaConfigurada, canal: &Canal, mut decodificada: bool) {
    let (token, destino) = (p.token, p.destino);
    let rg = p.ganancia.factor();
    let margen = if p.convertidor.is_some() { crate::remuestreo::factor_db(p.margen_efectivo_db()) } else { 1.0 };
    let tope = (destino as u64 * ADELANTO_VOZ_MS / 1000) as usize * 2;
    let trozo = p.frecuencia as u64 / 4;
    let bloque = |e| -> std::sync::MutexGuard<'_, EstadoLinea> { canal.senal.wait_timeout(e, Duration::from_millis(250)).map(|r| r.0).unwrap_or_else(|p| p.into_inner().0) };
    // Si ya venía decodificada, su filtro pudo haberse vaciado también
    let mut falta_vaciar = !decodificada || p.vaciado_pendiente;
    let mut vaciada = false;
    let mut listo: Vec<f64> = Vec::new();
    // Búfer de paso de convertir(), reutilizado: un Vec nuevo por bloque era una asignación por bloque
    let mut estereo: Vec<f64> = Vec::new();
    // Cada vuelta del decodificador vuelve a decir el formato: solo cuenta la primera, y la que ya
    // sonaba ya lo dijo
    let mut formato_dicho = canal.vaciar.load(Relaxed);
    let mut avisar = |c: &'static str, n: Nivel, t: String| {
        if c == codigo::FORMATO_DECODIFICADO {
            if !std::mem::replace(&mut formato_dicho, true) { formato_decodificado(s, token, n, t); }
        } else {
            s.evento_pista(token, Modulo::Decodificador, n, c, t, None);
        }
    };
    p.abierto.oida_ms = Some(s.oida_ms.clone());
    loop {
        let buscar;
        {
            // Con suficiente por adelantado se espera
            let mut e = canal.estado.lock().unwrap_or_else(|p| p.into_inner());
            if e.buscar.is_some() {
                // Lo que se convertía era de la posición vieja
                listo.clear();
            } else if !listo.is_empty() {
                e.cola.extend(listo.drain(..));
                canal.senal.notify_all();
            }
            if e.buscar.is_none() && decodificada && (vaciada || !canal.vaciar.load(Relaxed)) && !e.terminada {
                e.terminada = true;
                canal.senal.notify_all();
            }
            while !canal.parar.load(Relaxed) && e.buscar.is_none() && (e.cola.len() >= tope || e.terminada) {
                e = bloque(e);
            }
            buscar = e.buscar.take();
        }
        if canal.parar.load(Relaxed) {
            break;
        }
        #[cfg(test)]
        if let Some((_, vueltas)) = s.voz_que_truena.lock().unwrap_or_else(|p| p.into_inner()).as_mut().filter(|v| v.0 == token) {
            if *vueltas == 0 { panic!("a propósito"); }
            *vueltas -= 1;
        }
        if buscar.is_some() {
            // Desde cero: ni lo adelantado, ni el filtro del remuestreador, ni un final ya visto valen
            if let Some(pre) = p.abierto.preludio.take() {
                s.metricas.frames_adelanto_descartados.fetch_add(pre.frames(), Relaxed);
            }
            if p.convertidor.is_some() {
                p.convertidor = crate::remuestreo::crear(p.remuestreo.solicitado, p.frecuencia, p.destino).ok().flatten();
            }
            (decodificada, vaciada, falta_vaciar) = (false, false, true);
        }
        if decodificada {
            vaciada = true;
            if let Some(c) = p.convertidor.as_mut().filter(|_| falta_vaciar) {
                if let Err(e) = c.vaciar(&mut listo) {
                    s.evento_pista(token, Modulo::Pcm, Nivel::Error, codigo::ERROR_DECODIFICADOR, format!("Remuestreador: {e}"), None);
                }
            }
            continue;
        }
        let mut pre = p.abierto.preludio.take().unwrap_or_default();
        for (c, n, t) in pre.avisos.drain(..) {
            avisar(c, n, t);
        }
        let mut fin = None;
        let mut error = None;
        if !pre.convertido.is_empty() {
            listo.append(&mut pre.convertido);
            p.abierto.preludio = Some(pre);
        } else if !pre.bloques.is_empty() {
            let (m, c) = pre.bloques.remove(0);
            p.abierto.preludio = Some(pre);
            error = convertir(s, p, &m, c, rg, margen, &mut estereo, &mut listo);
        } else if pre.fin.is_some() {
            fin = pre.fin.take();
        } else {
            let mut bloques: Vec<(Vec<f64>, usize)> = Vec::new();
            fin = catch_unwind(AssertUnwindSafe(|| decodificador::avanzar(&mut p.abierto, trozo, buscar, &s.metricas, &canal.parar,
                |e| match e {
                    Entrega::Audio(m, c) => bloques.push((m.to_vec(), c)),
                    Entrega::Busqueda { ms, .. } => {
                        let mut e = canal.estado.lock().unwrap_or_else(|p| p.into_inner());
                        // (si ya se pidió otra, esa manda)
                        if e.buscar.is_none() { e.cayo_en = Some(ms); }
                    }
                    Entrega::Convertido(_) => {}
                },
                &mut avisar)))
                .unwrap_or_else(|_| Some(FinDecodificacion::ErrorFatal("Error interno del decodificador".into())));
            for (m, c) in &bloques {
                error = error.or(convertir(s, p, m, *c, rg, margen, &mut estereo, &mut listo));
            }
        }
        if let Some(e) = error {
            fin = Some(FinDecodificacion::ErrorFatal(format!("Remuestreador: {e}")));
        }
        match fin {
            None | Some(FinDecodificacion::Detenido) => {}
            Some(f) => {
                decodificada = true;
                if canal.vaciar.load(Relaxed) {
                    // La que sale: un archivo cortado se avisa; un error ya no cambia nada (la otra suena)
                    match &f {
                        FinDecodificacion::ArchivoIncompleto { .. } => informar_incompleto(s, &f, p),
                        FinDecodificacion::ErrorFatal(m) | FinDecodificacion::ErrorLectura(m) =>
                            s.evento_pista(token, Modulo::Decodificador, Nivel::Advertencia, codigo::ERROR_DECODIFICADOR,
                                format!("La pista que salía terminó antes: {m}"), None),
                        _ => {}
                    }
                } else {
                    // La que entra: lo informa la cadena cuando la siga (sin volver a leer el archivo: tras
                    // buscar más allá del final, el lector no está al final)
                    p.abierto.preludio.get_or_insert_with(Default::default).fin = Some(f);
                }
            }
        }
    }
    // Lo decodificado que no se convirtió, si la pista ya no sigue
    let sobra = p.abierto.preludio.as_ref().map_or(0, |x| x.frames());
    if sobra > 0 && canal.descartada.load(Relaxed) {
        s.metricas.frames_adelanto_descartados.fetch_add(sobra, Relaxed);
    }
    if !listo.is_empty() {
        canal.estado.lock().unwrap_or_else(|p| p.into_inner()).cola.extend(listo);
    }
}

/// Un bloque decodificado → estéreo con su ganancia → frecuencia de salida. Some = error
/// (`estereo` es solo de paso: llega con lo que sea y se reescribe)
#[allow(clippy::too_many_arguments)]
fn convertir(s: &Sesion, p: &mut PistaConfigurada, m: &[f64], canales: usize, rg: f64, margen: f64, estereo: &mut Vec<f64>, a: &mut Vec<f64>) -> Option<String> {
    a_estereo_con_ganancia(m, canales, p.downmix.as_ref(), rg, margen, estereo);
    s.metricas.conversion_entrada.fetch_add((estereo.len() / 2) as u64, Relaxed);
    match p.convertidor.as_mut() {
        Some(c) => {
            let t = Instant::now();
            let r = c.procesar(estereo, a);
            s.metricas.ns_conversion.fetch_add(t.elapsed().as_nanos() as u64, Relaxed);
            r.err()
        }
        None => { a.append(estereo); None }
    }
}

// ---------- Cuándo empieza ----------

/// ¿La pista preparada sale por la salida que ya está abierta? Con otra frecuencia u otro formato
/// (solo «Seguir pista») hay que reabrirla: no se puede mezclar
pub(super) fn misma_salida(s: &Sesion, a: &Abierto, frecuencia: u32, formato: i32) -> bool {
    let mezclador = match s.mezclador_sesion.load(Relaxed) { 0 => None, m => Some(m) };
    let f = a.info.frecuencia.unwrap_or(0);
    let destino = ruta_prevista(s, f, mezclador).map_or(f, |(d, _)| d);
    destino == frecuencia && formato_para_pista(s, a.info.formato_muestra.as_deref(), f, destino) == formato
}

/// Los frames de salida que dura una pista (None = el archivo no lo dice)
pub(super) fn largo_de_salida(a: &Abierto, destino: u32) -> Option<u64> {
    let f = a.info.frecuencia.filter(|f| *f > 0)? as u64;
    a.frames_totales().map(|n| (n as u128 * destino as u128 / f as u128) as u64)
}

/// En un trozo de `frames` frames que empieza en `pos` de una pista que dura `total`: ¿empieza aquí
/// el crossfade automático con la preparada? Devuelve en qué frame del trozo, y el pedido.
pub(super) fn empieza_automatico(s: &Sesion, pos: i64, frames: usize, total: Option<u64>, frecuencia: u32, formato: i32) -> Option<(usize, Pedido)> {
    let total = total? as i64;
    // Los segundos son los que se oyen: a 2× ocupan el doble de canción
    let velocidad = s.ajuste_tempo().velocidad;
    let ms = |x: u64| ((x * frecuencia as u64 / 1000) as f64 * velocidad) as i64;
    // Antes de sus últimos 12 s no hay nada que mirar
    if pos + (frames as i64) < total - ms(CRUCE_MAXIMO_MS as u64) {
        return None;
    }
    let sig = s.siguiente.lock().ok()?;
    let Siguiente::Lista(p) = &*sig else { return None };
    let pedido = p.abierto.peticion_ganancia.as_ref().map_or(0, |g| g.crossfade_ms).min(CRUCE_MAXIMO_MS);
    if pedido == 0 || !misma_salida(s, &p.abierto, frecuencia, formato) {
        return None;
    }
    // Como mucho la mitad de la más corta
    let mitad = largo_de_salida(&p.abierto, frecuencia).map_or(i64::MAX, |n| n as i64 / 2).min(total / 2);
    let inicio = (total - ms(pedido as u64).min(mitad)).max(pos).max(0);
    let largo = total - inicio;
    if largo < ms(CRUCE_MINIMO_MS) || inicio >= pos + frames as i64 {
        return None;
    }
    Some(((inicio - pos).max(0) as usize, Pedido::Automatico { token: p.token, largo: (largo as f64 / velocidad).round() as u64 }))
}

/// Saca la pista preparada si es la que se pidió (pudo cancelarse entretanto)
pub(super) fn tomar_preparada(s: &Sesion, token: u64) -> Option<PistaLista> {
    let mut g = s.siguiente.lock().ok()?;
    match std::mem::replace(&mut *g, Siguiente::Ninguna) {
        Siguiente::Lista(p) if p.token == token => Some(*p),
        otro => { *g = otro; None }
    }
}

// ---------- La mezcla ----------

struct Voz {
    token: u64,
    linea: Linea,
    /// Su velocidad y tono, y cuántos frames suyos salieron ya de `linea` (contados desde su principio)
    tempo: Option<crate::tempo::Tempo>,
    entrada: i64,
    /// Frames de silencio que se le han puesto detrás: ya se acabó (`entrada` es su final) y el fundido no
    silencio: i64,
    /// La interfaz ya tiene su posición parada en el final
    parada: bool,
    /// Ya salió audio suyo: encender la etapa entra cruzando desde el original
    sonaba: bool,
    eq: crate::ecualizador::Ecualizador,
    historial: Historial,
    fundidos: Fundidos,
    fs: u32,
}

impl Voz {
    /// ¿Hay audio suyo hasta el frame `n` (o ya no habrá más)?
    fn alcanza(&self, n: u64) -> bool {
        let e = self.linea.canal.estado.lock().unwrap_or_else(|p| p.into_inner());
        let en_cola = (e.cola.len() / 2) as f64 / self.tempo.as_ref().map_or(1.0, |t| t.velocidad());
        e.terminada || self.historial.fin() + self.tempo.as_ref().map_or(0, |t| t.pendientes()) + en_cola as u64 >= n
    }

    /// Frames de salida que le quedan desde `n`, si ya se decodificó entera (None = aún no se sabe)
    fn quedan(&self, n: u64) -> Option<u64> {
        let e = self.linea.canal.estado.lock().unwrap_or_else(|p| p.into_inner());
        e.terminada.then(|| {
            let sin_salir = match &self.tempo {
                Some(t) => t.pendientes() + ((e.cola.len() / 2) as f64 / t.velocidad()) as u64,
                None => (e.cola.len() / 2) as u64,
            };
            (self.historial.fin() + sin_salir).saturating_sub(n)
        })
    }

    /// Su frame que toca en `historial.fin()`
    fn posicion(&self) -> i64 { (self.entrada + self.silencio - self.tempo.as_ref().map_or(0, |t| t.en_camino() as i64)).min(self.entrada) }

    /// Pasa a sonar desde otro sitio: el frame suyo que toca
    fn mover(&mut self, entrada: i64) {
        (self.entrada, self.silencio, self.parada, self.sonaba) = (entrada, 0, false, false);
    }

    /// Salieron de la línea `frames` frames, `suyos` de ellos con audio
    fn contar(&mut self, frames: usize, suyos: usize) {
        self.entrada += suyos as i64;
        self.silencio += (frames - suyos) as i64;
    }

    /// Deja en el historial audio suyo hasta el frame `hasta`. None = aún no llega; si no, si el
    /// ecualizador lo cambió. `es_la_nueva`: su EQ y su posición son los que ve la interfaz
    fn traer(&mut self, s: &Sesion, hasta: u64, es_la_nueva: bool, trozo: &mut Vec<f64>) -> Option<bool> {
        let mut ecualizado = false;
        while self.historial.fin() < hasta {
            let ajuste = s.ajuste_tempo();
            let en = self.historial.fin();
            let faltan = (hasta - en) as usize;
            if self.tempo.is_none() && ajuste.neutro() {
                let suyos = self.linea.sacar(faltan, trozo)?;
                self.contar(faltan, suyos);
                if suyos < faltan && es_la_nueva && !std::mem::replace(&mut self.parada, true) {
                    s.anclar(self.token, en + suyos as u64, self.entrada as f64, 0.0);
                }
            } else {
                if self.tempo.is_none() {
                    self.tempo = crate::tempo::Tempo::nuevo(self.fs, ajuste, self.sonaba, self.token, self.entrada as f64);
                }
                let t = self.tempo.as_mut()?;
                if es_la_nueva { s.anotar_tempo(self.token, ajuste); }
                if t.listos() == 0 {
                    if t.fuera() { self.tempo = None; continue; }
                    // De 20 en 20 ms
                    let n = self.fs as usize / 50;
                    let suyos = self.linea.sacar(n, trozo)?;
                    self.contar(n, suyos);
                    let t = self.tempo.as_mut()?;
                    let (reloj, habia) = (Instant::now(), t.listos());
                    t.dar(trozo, ajuste);
                    s.metricas.ns_tempo.fetch_add(reloj.elapsed().as_nanos() as u64, Relaxed);
                    s.metricas.frames_tempo.fetch_add((t.listos() - habia) as u64, Relaxed);
                    continue;
                }
                trozo.clear();
                let parada = self.parada;
                t.leer(faltan, trozo, |a| if es_la_nueva && !parada { s.anclar(a.token, en + a.salida, a.pista, a.velocidad) });
                let pasados = t.posicion().1 - self.entrada as f64;
                if es_la_nueva && !parada && self.silencio > 0 && pasados >= 0.0 {
                    self.parada = true;
                    s.anclar(self.token, en + (trozo.len() / 2) as u64 - ((pasados / t.velocidad()) as u64).min(trozo.len() as u64 / 2), self.entrada as f64, 0.0);
                }
            }
            self.sonaba = true;
            if es_la_nueva { ecualizado |= ecualizar(s, &mut self.eq, trozo); } else { self.eq.procesar_en(trozo); }
            self.historial.agregar(trozo, true);
        }
        Some(ecualizado)
    }
}

/// Lo que la mezcla necesita de la salida y de la pista que suena
pub(super) struct Partida<'a> {
    pub s: &'a Arc<Sesion>,
    pub salida: &'a mut SalidaAbierta,
    pub vigia: &'a mut Vigia,
    pub umbral: usize,
    pub mezclador: Option<u32>,
}

/// Mezcla `vieja` (la que suena) con `nueva` y sigue hasta que solo quede la nueva y el fundido ya se
/// haya oído; la devuelve para que la cadena la siga decodificando (None = la sesión se detuvo). Si su hilo
/// tronó vuelve con el error en el preludio: la cadena lo informa y pasa a la siguiente.
/// `decodificada`: la vieja ya se leyó entera. `automatico`: los frames que dura; None = un salto (se
/// rehace lo que está en el búfer).
pub(super) fn cruzar(m: Partida<'_>, mut vieja: PistaConfigurada, nueva: PistaLista, decodificada: bool, automatico: Option<u64>) -> Option<PistaConfigurada> {
    let Partida { s, salida, vigia, umbral, mezclador } = m;
    let fs = salida.frecuencia;
    let en_frames = |ms: u64| fs as u64 * ms / 1000;
    let mut nivelador = vieja.nivelador.take().unwrap_or_else(|| Nivelador::nuevo(&vieja, salida.eq.altera() || salida.oidos.altera(s.oido())));
    // Pase lo que pase, al salir las búsquedas vuelven a ser del decodificador de la pista
    struct AlSalir<'a>(&'a Sesion);
    impl Drop for AlSalir<'_> {
        fn drop(&mut self) { self.0.terminar_cruce(); }
    }
    let _al_salir = AlSalir(s);

    let eq_viejo = std::mem::replace(&mut salida.eq, crate::ecualizador::Ecualizador::nuevo(fs, 2, s.ecualizador.clone()));
    let historial = std::mem::replace(&mut salida.historial, Historial::nuevo(0, fs));
    let mut anterior = (vieja.token, vieja.info.codec.clone());
    let entrada = vieja.posicion_salida;
    let Ok(linea) = Linea::nueva(s, vieja, true, decodificada) else {
        s.fallar(ErrorMotor::fatal("HILO_NO_CREADO", "No se pudo crear el hilo de la mezcla"));
        return None;
    };
    let mut voces = vec![Voz { token: anterior.0, linea, tempo: salida.tempo.take(), entrada, silencio: 0, parada: false, sonaba: salida.sonaba, eq: eq_viejo, historial, fundidos: Fundidos::default(), fs }];
    // Frame que sigue por mezclar
    let mut n = voces[0].historial.fin();
    let mut pendiente = Some((nueva, automatico));
    // De la que entró: su token, lo que dura, y dónde se buscó en ella (frame de salida, frame suyo)
    let (mut token, mut total, mut buscado) = (0u64, None, (n, 0u64));
    // Búsqueda pedida, y la que está por oírse (cuándo se pidió, a qué ms, desde qué frame)
    let mut buscada: Option<u64> = None;
    let mut por_oirse: Option<(Instant, u64, u64)> = None;
    // Se buscó en la que entra y su posición nueva aún se decodifica (un bloque de APE tarda ~1 s): sigue
    // sonando la vieja. (Cuándo se pidió, a qué ms, su hilo)
    let mut buscando: Option<(Instant, u64, Linea)> = None;
    let (mut mezcla, mut trozo) = (Vec::new(), Vec::new());
    loop {
        if let Some((mut preparada, automatico)) = pendiente.take() {
            let largo = match automatico {
                Some(l) => l,
                None => {
                    n = rehacer_desde(s, &voces, n, &mut nivelador, &mut salida.oidos, vigia, salida.flujo.as_ref(), margen(s, fs));
                    let pedido = en_frames(preparada.salto_ms.min(CRUCE_MAXIMO_MS) as u64);
                    let velocidad = s.ajuste_tempo().velocidad;
                    largo_de_salida(&preparada.abierto, fs).map_or(pedido, |t| pedido.min((t as f64 / velocidad) as u64 / 2)).max(en_frames(100))
                }
            };
            for v in voces.iter_mut() {
                v.fundidos.salida.get_or_insert((n, largo));
                v.linea.vaciar();
            }
            (token, total) = (preparada.token, largo_de_salida(&preparada.abierto, fs));
            // Se buscó en ella antes de que entrara
            buscada = preparada.salto_desde.take();
            por_oirse = None;
            let siguiente_de = (preparada.token, preparada.abierto.info.codec.clone());
            voces.push(entrar(s, preparada, std::mem::replace(&mut anterior, siguiente_de), n, largo, automatico.is_none(), fs, mezclador, &mut nivelador)?);
        }
        s.revisar_frontera();
        vigia.revisar(s, Some(salida.flujo.as_ref()), (salida.productor.occupied_len() / 2) as u64);
        if s.parar.load(Relaxed) {
            return None;
        }
        // ---- Buscar en la que entra: la otra ni se entera ----
        if s.puede_rehacer() {
            buscada = s.tomar_busqueda_cruce().or(buscada);
            let oido = s.compartido.posicion_frames.load(Relaxed);
            // De la posición vieja tiene que haber para el cruce corto (casi siempre ya lo hay)
            let hace_falta = margen(s, fs) + en_frames(RELEVO_MS);
            if let Some(b) = buscando.as_mut() {
                // Otra búsqueda antes de que empezara a oírse la anterior: la sustituye
                if let Some(ms) = buscada.take() {
                    b.2.buscar(ms);
                    (b.0, b.1) = (Instant::now(), ms);
                }
            } else if let Some(ms) = buscada.take_if(|_| voces.last().is_some_and(|v| v.alcanza(oido + hace_falta))) {
                // La voz se queda con lo que ya tenía convertido, y su hilo se va a la posición nueva
                buscando = voces.last_mut().map(|v| {
                    let resto = v.linea.buscar(ms);
                    (Instant::now(), ms, std::mem::replace(&mut v.linea, resto))
                });
            }
            // En cuanto la nueva tiene audio se rehace la mezcla; o si a la vieja ya casi no le queda
            let lista = |b: &mut (Instant, u64, Linea)| b.2.lista(en_frames(LISTO_AL_BUSCAR_MS))
                || voces.last().and_then(|v| v.quedan(oido)).is_none_or(|q| q < hace_falta + en_frames(BLOQUE_MS));
            if let Some((pedida, ms, linea)) = buscando.take_if(lista) {
                n = rehacer_desde(s, &voces, n, &mut nivelador, &mut salida.oidos, vigia, salida.flujo.as_ref(), margen(s, fs));
                relevar(s, &mut voces, token, ms, n, fs, linea);
                buscado = (n, en_frames(ms));
                s.anclar_busqueda(token, n, buscado.1 as f64);
                por_oirse = Some((pedida, ms, n));
            }
        }
        if let Some((_, _, linea)) = &buscando {
            // Sin escribir de más, y nunca en pausa (el búfer no baja y la búsqueda se quedaría esperando)
            let sin_oir = s.final_escrito().saturating_sub(s.compartido.posicion_frames.load(Relaxed));
            if s.compartido.pausa.load(Relaxed) || sin_oir >= en_frames(BUFER_AL_BUSCAR_MS) || voces.last().and_then(|v| v.quedan(n)) == Some(0) {
                linea.esperar();
                continue;
            }
        }
        if let Some(ms) = voces.last().and_then(|v| v.linea.cayo_en()) {
            // Casi siempre es lo pedido, salvo menos de 1 ms
            let corrido = en_frames(ms) as i64 - buscado.1 as i64;
            if let Some(v) = voces.last_mut().filter(|_| corrido != 0) {
                v.entrada += corrido;
                if let Some(t) = v.tempo.as_mut() { t.corregir(corrido as f64); }
                if v.historial.fin() == buscado.0 { s.anclar_busqueda(token, buscado.0, en_frames(ms) as f64); }
            }
        }
        // ---- Otro salto: lo que se mezcla ahora pasa a salir junto (en cuanto se oiga la que entró) ----
        // (tras la búsqueda, si hay una a medias: la voz tiene solo lo que le quedaba)
        if let Some(p) = buscando.is_none().then(|| s.tomar_salto(fs, salida.formato)).flatten() {
            pendiente = Some((p, None));
            continue;
        }
        if buscando.is_none() && s.salto_listo().is_some() && !busqueda_pendiente(s) {
            // Pide otra salida: esta mezcla se corta y la cadena la abre
            break;
        }
        // Las que ya terminaron de salir se sueltan cuando se han OÍDO: hasta entonces se puede volver
        // a mezclar
        let oido = s.compartido.posicion_frames.load(Relaxed);
        voces.retain(|v| !v.fundidos.callada(oido));
        let fin = voces.iter().map(|v| v.fundidos.fin()).max().unwrap_or(0);
        let mut hasta = n + en_frames(BLOQUE_MS);
        if n >= fin {
            // Ya solo se escribe la nueva. Se queda aquí hasta que el fundido se oiga, salvo que se
            // acabe o le toque ya su propio crossfade
            let pos = voces.last().map_or(0, |v| v.posicion());
            let le_toca = empieza_automatico(s, pos, (hasta - n) as usize, total, fs, salida.formato).is_some();
            if buscando.is_none() && (oido >= fin || le_toca || voces.last().is_none_or(|v| v.linea.terminada())) {
                break;
            }
        }
        // La que entró se acaba antes de terminar de subir (se buscó cerca de su final) y ya no hay otra
        // sonando: solo lo que le queda, sin silencio detrás
        let ultima = voces.len() - 1;
        if voces[ultima].fundidos.relevo.is_some() && voces[..ultima].iter().all(|v| v.fundidos.callada(n)) {
            if let Some(quedan) = voces[ultima].quedan(n) {
                if quedan == 0 {
                    break;
                }
                hasta = hasta.min(n + quedan);
            }
        }
        // Un bloque, sin pasarse del final de ningún fundido
        for (d, l) in voces.iter().flat_map(|v| [v.fundidos.entrada, v.fundidos.salida, v.fundidos.relevo]).flatten() {
            if d + l > n { hasta = hasta.min(d + l); }
        }
        let frames = (hasta - n) as usize;
        let mut esperando = false;
        let (mut ecualizado, mut con_tempo) = (false, false);
        for (k, v) in voces.iter_mut().enumerate().filter(|(_, v)| !v.fundidos.callada(n)) {
            con_tempo |= v.tempo.is_some();
            match v.traer(s, hasta, k == ultima, &mut trozo) {
                Some(e) => ecualizado |= e,
                None => esperando = true,
            }
            con_tempo |= v.tempo.is_some();
        }
        if esperando {
            continue;
        }
        mezclar(&voces, n, frames, s.crossfade_lineal.load(Relaxed), &mut mezcla, &mut trozo);
        nivelador.mezclando = n < fin || con_tempo;
        nivelador.cruzado = cruzar_oidos(s, &mut salida.oidos, &mut mezcla);
        n = hasta;
        let trozo = nivelador.procesar(s, &mezcla, false, ecualizado || voces[ultima].eq.altera());
        if !empujar(trozo, &mut salida.productor, s, vigia, salida.flujo.as_ref(), umbral) {
            return None;
        }
        if let Some((pedida, ms, desde)) = por_oirse.take() {
            let total = pedida.elapsed().as_millis() as u64;
            s.metricas.registrar_busqueda(total);
            s.evento_pista(token, Modulo::Motor, Nivel::Info, codigo::BUSQUEDA_COMPLETADA,
                format!("Búsqueda a {ms} ms lista en {total} ms sin cortar el crossfade: la anterior sigue saliendo y la nueva vuelve a entrar"),
                Some(json!({"token": token, "ms": ms, "ms_total": total, "en_crossfade": true, "desde_frame": desde})));
        }
    }
    let v = voces.pop()?;
    let mut p = v.linea.recuperar()?;
    salida.eq = v.eq;
    salida.historial = v.historial;
    salida.tempo = v.tempo;
    salida.sonaba = true;
    p.posicion_salida = v.entrada;
    // Convertidos que aún no salen: los de la cola y los que siguen dentro del filtro
    let adelantados = p.abierto.preludio.as_ref().map_or(0, |x| x.convertido.len() / 2) as u64 + p.convertidor.as_ref().map_or(0, |c| c.pendientes_salida());
    s.metricas.conversion_desde_aqui(p.convertidor.as_ref().map(|_| p.destino as f64 / p.frecuencia as f64), adelantados);
    nivelador.mezclando = false;
    p.nivelador = Some(nivelador);
    Some(p)
}

/// Cuánto después de lo que se oye empieza una mezcla rehecha: 60 ms, y más si en esta sesión ya llegó
/// tarde alguna
fn margen(s: &Sesion, fs: u32) -> u64 {
    let ms = |x: u64| fs as u64 * x / 1000;
    let tarde = s.metricas.corte_tarde_max.load(Relaxed);
    ms(MARGEN_SALTO_MS) + (tarde + tarde / 2).min(ms(MARGEN_EXTRA_MAX_MS))
}

/// Se vuelve a mezclar lo que aún no se oye. Devuelve desde qué frame.
fn rehacer_desde(s: &Sesion, voces: &[Voz], n: u64, nivelador: &mut Nivelador, oidos: &mut Oidos, vigia: &mut Vigia, flujo: &dyn FlujoActivo, margen: u64) -> u64 {
    if s.compartido.corte_frames.load(Relaxed) > 0 {
        // En pausa el callback no llega al corte anterior: se tira el búfer, que no se está oyendo
        tirar_bufer(s, vigia, flujo);
        s.cuadrar_bufer_vacio();
    }
    let (desde, viejos) = retroceder(s, voces, margen);
    if viejos > 0 {
        // El callback se los salta al llegar a `desde`, cuando ya esté lo nuevo detrás
        s.metricas.frames_rehechos.fetch_add(viejos, Relaxed);
        s.compartido.corte_en.store(desde, Relaxed);
        s.compartido.corte_frames.store(viejos, std::sync::atomic::Ordering::Release);
    }
    if desde < n {
        let o = s.oido();
        // Vacía: enseguida vuelve a oír lo mismo
        oidos.reiniciar(o, false);
        // La reverberación tiene que oír más. Con tope, porque se hace antes de que toque sonar
        let fs = s.frecuencia_salida.load(Relaxed);
        let calentar = (fs * CALENTAR_LIMITADOR_MS / 1000).max((fs * Efectos::calentar_ms(o.efectos) / 1000).min(CALENTAR_MAX_FRAMES));
        nivelador.volver_a(s, oidos, voces, desde, calentar, s.crossfade_lineal.load(Relaxed));
    }
    desde
}

/// La que entra pasa a `ms` en el frame `n`: su posición vieja se apaga enseguida y la nueva vuelve a
/// subir desde cero, sin pasar de su curva. Otra búsqueda empieza la subida de nuevo. Las demás no se
/// tocan. `nueva`: su hilo, que ya está en la posición pedida.
fn relevar(s: &Sesion, voces: &mut Vec<Voz>, token: u64, ms: u64, n: u64, fs: u32, nueva: Linea) {
    let k = voces.len() - 1;
    let corto = fs as u64 * RELEVO_MS / 1000;
    // Ya sola y a su volumen (el fundido acaba de terminar): basta el cruce corto, como en una búsqueda
    // normal
    let sola = voces[k].fundidos.ganancia(n, false) >= 0.999 && voces[..k].iter().all(|v| v.token == token || v.fundidos.callada(n));
    let subida = if sola { corto } else { fs as u64 * SUBIDA_TRAS_BUSCAR_MS / 1000 };
    if k > 0 && voces[k].fundidos.relevo.is_some_and(|(desde, _)| desde >= n) {
        // La búsqueda anterior no llegó a oírse (en pausa): esta la sustituye, y releva a la misma
        voces[k - 1].fundidos.salida = Some((n, corto));
        voces[k].linea = nueva;
        voces[k].tempo = None;
        voces[k].mover((ms * fs as u64 / 1000) as i64);
        voces[k].eq.reiniciar();
        voces[k].historial.reiniciar(n);
        voces[k].fundidos.relevo = Some((n, subida));
        avisar_relevo(s, token, ms, n);
        return;
    }
    let v = &mut voces[k];
    // Su ecualizador también empieza de cero ahí, con el preamp adaptativo que ya llevaba
    let mut eq = crate::ecualizador::Ecualizador::nuevo(fs, 2, s.ecualizador.clone());
    let db = v.eq.preamp_adaptativo_db();
    let memoria = v.eq.resumen()["perfil_hash"].as_str().filter(|_| db < 0.0).map(|h| (db, h.to_string()));
    eq.empezar_pista(crate::ecualizador::CambioPista::de(&s.eq_de_pista(token), memoria, 0));
    let vieja = Voz {
        token,
        fs,
        tempo: v.tempo.take(),
        entrada: v.entrada,
        silencio: v.silencio,
        parada: v.parada,
        sonaba: v.sonaba,
        linea: std::mem::replace(&mut v.linea, nueva),
        eq: std::mem::replace(&mut v.eq, eq),
        historial: std::mem::replace(&mut v.historial, Historial::nuevo(n, fs)),
        fundidos: Fundidos { salida: Some((n, corto)), ..v.fundidos },
    };
    v.mover((ms * fs as u64 / 1000) as i64);
    v.fundidos.relevo = Some((n, subida));
    voces.insert(k, vieja);
    avisar_relevo(s, token, ms, n);
}

fn avisar_relevo(s: &Sesion, token: u64, ms: u64, n: u64) {
    s.evento_pista(token, Modulo::Motor, Nivel::Info, codigo::BUSQUEDA, format!("Reproducción desde {ms} ms, durante el crossfade"),
        Some(json!({"token": token, "ms": ms, "en_crossfade": true, "desde_frame": n})));
}

/// La suma de las voces en los frames `n..n+frames`
fn mezclar(voces: &[Voz], n: u64, frames: usize, lineal: bool, mezcla: &mut Vec<f64>, trozo: &mut Vec<f64>) {
    mezcla.clear();
    mezcla.resize(frames * 2, 0.0);
    for v in voces.iter().filter(|v| !v.fundidos.callada(n)) {
        v.historial.leer(n, frames, trozo);
        for (i, (m, x)) in mezcla.chunks_exact_mut(2).zip(trozo.chunks_exact(2)).enumerate() {
            let g = v.fundidos.ganancia(n + i as u64, lineal);
            m[0] += x[0] * g;
            m[1] += x[1] * g;
        }
    }
}

/// Desde qué frame se rehace la mezcla al saltar y cuántos frames viejos hay ya en el búfer desde
/// ahí. Nunca después de lo último escrito: lo que se mezcló y no llegó al búfer se vuelve a hacer.
fn retroceder(s: &Sesion, voces: &[Voz], margen: u64) -> (u64, u64) {
    let escrito = s.final_escrito();
    let recordado = voces.iter().map(|v| v.historial.desde()).max().unwrap_or(0);
    let desde = (s.compartido.posicion_frames.load(Relaxed) + margen).max(recordado).min(escrito);
    (desde, escrito - desde)
}

/// La pista nueva entra a la mezcla en el frame `n`
#[allow(clippy::too_many_arguments)]
fn entrar(s: &Arc<Sesion>, sig: PistaLista, anterior: (u64, Option<String>), n: u64, largo: u64, salto: bool, fs: u32, mezclador: Option<u32>, nivelador: &mut Nivelador) -> Option<Voz> {
    let token_anterior = anterior.0;
    let mut p = tomar_pista(s, sig, anterior, mezclador);
    let ms = largo * 1000 / fs as u64;
    let lineal = s.crossfade_lineal.load(Relaxed);
    usar_tramo_previo(s, &mut p);
    p.conversiones.insert(p.conversiones.len().saturating_sub(1), format!("Crossfade de {:.1} s con la pista anterior ({}), con limitador",
        ms as f64 / 1000.0, if lineal { "lineal" } else { "potencia constante" }));
    let mut eq = crate::ecualizador::Ecualizador::nuevo(fs, 2, s.ecualizador.clone());
    empezar_eq_de_pista(s, &mut p, &mut eq);
    s.mezcla_pista.store(p.token, Relaxed);
    nivelador.pasar_a_mezcla(s, &p);
    s.evento_pista(p.token, Modulo::Motor, Nivel::Info, codigo::TRANSICION_INICIADA,
        format!("Crossfade de {ms} ms: la pista nueva entra mientras sale la anterior"),
        Some(json!({"tipo": "CROSSFADE", "token_anterior": token_anterior, "token": p.token, "ms": ms, "salto": salto, "curva": if lineal { "LINEAL" } else { "POTENCIA_CONSTANTE" },
            "frontera_frames": n, "frecuencia_salida": fs, "remuestreo_motor": p.convertidor.is_some()})));
    marcar_frontera(s, &p, token_anterior, n, false, 0, Some(json!({"ms": ms, "salto": salto})));
    let token = p.token;
    let linea = match Linea::nueva(s, p, false, false) {
        Ok(l) => l,
        Err(e) => {
            s.fallar(ErrorMotor::fatal("HILO_NO_CREADO", format!("No se pudo crear el hilo de la mezcla: {e}")));
            return None;
        }
    };
    Some(Voz { token, fs, tempo: None, entrada: 0, silencio: 0, parada: false, sonaba: false, linea, eq, historial: Historial::nuevo(n, fs), fundidos: Fundidos { entrada: Some((n, largo)), ..Default::default() } })
}

impl Nivelador {
    /// La pista nueva empieza a mezclarse: las cuentas son suyas y, mientras dure, van el limitador
    /// (la suma pasa de 0 dBFS) y el dither a 16 bits
    fn pasar_a_mezcla(&mut self, s: &Sesion, p: &PistaConfigurada) {
        self.cerrar(s);
        self.continuar_en(p);
        self.eq_en_conversiones = false;
        self.oido_dicho = None;
        self.mezclando = true;
        self.fijar_etapas(p);
        self.limitador_por_eq = self.limitador.is_some() && !self.limitador_fijo;
        self.dither_por_eq = self.dither && !self.dither_fijo;
    }

    /// Se vuelve a mezclar desde el frame `desde`: el limitador se rehace y oye un poco de lo
    /// anterior, para que en ese frame lleve la ganancia que ya llevaba (sin costura). El crossfeed y los efectos, igual
    fn volver_a(&mut self, s: &Sesion, oidos: &mut Oidos, voces: &[Voz], desde: u64, calentar: u64, lineal: bool) {
        self.rehacer_limitador();
        self.saltar_salida = 0;
        let recordado = voces.iter().map(|v| v.historial.desde()).max().unwrap_or(desde);
        let inicio = desde.saturating_sub(calentar).max(recordado).min(desde);
        let (mut mezcla, mut trozo, mut fuera) = (Vec::new(), Vec::new(), Vec::new());
        mezclar(voces, inicio, (desde - inicio) as usize, lineal, &mut mezcla, &mut trozo);
        oidos.procesar(s.oido(), &mut mezcla);
        let Some(l) = self.limitador.as_mut() else { return };
        l.procesar(&mezcla, &mut fuera);
        // Lo que aún tiene dentro es de antes de `desde`: ya sonó
        self.saltar_salida = (mezcla.len() - fuera.len()) / 2;
    }
}
