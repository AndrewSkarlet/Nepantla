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

use super::*;

/// Lo más corto que vale la pena mezclar; con menos, gapless
pub const CRUCE_MINIMO_MS: u64 = 500;
/// El máximo de Ajustes (12 s)
pub const CRUCE_MAXIMO_MS: u32 = 12_000;
/// Frames que se mezclan por vuelta (ms)
const BLOQUE_MS: u64 = 20;
/// Al saltar, la mezcla nueva empieza esto después de lo que se oye (que dé tiempo a escribirla)
const MARGEN_SALTO_MS: u64 = 60;
/// Lo que oye el limitador antes del corte, para llegar a él con la ganancia que ya llevaba
const CALENTAR_LIMITADOR_MS: u64 = 300;
/// Audio que cada voz tiene convertido por adelantado (ms)
const ADELANTO_VOZ_MS: u64 = 2_000;
/// Lo que se recuerda de lo ya mezclado: el búfer (1 s), el margen y el calentamiento
const HISTORIAL_MS: u64 = 1_700;

/// Por qué se dejó de decodificar la pista: empieza una mezcla
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(super) enum Pedido {
    /// A la que suena le quedan `largo` frames de salida
    Automatico { token: u64, largo: u64 },
    /// «Siguiente» o «anterior»
    Salto,
}

/// Cómo terminó la mezcla
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(super) enum FinCruce {
    Completo,
    /// Buscaron en la pista nueva: la sigue atendiendo su decodificador
    Busqueda,
    Detenido,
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
}

impl Fundidos {
    pub fn ganancia(&self, n: u64, lineal: bool) -> f64 {
        let t = |(desde, largo): (u64, u64)| (n as f64 - desde as f64) / largo.max(1) as f64;
        let entra = self.entrada.map_or(1.0, |f| ganancias(t(f), lineal).1);
        let sale = self.salida.map_or(1.0, |f| ganancias(t(f), lineal).0);
        entra * sale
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
        let hilo = std::thread::Builder::new().name("nepantla-cruce".into()).spawn(move || trabajar(&s, pista, &c, decodificada))?;
        Ok(Self { canal, hilo: Some(hilo) })
    }

    /// Saca `frames` frames (o los que queden si ya terminó, y completa con silencio). false si aún
    /// no están: espera un poco y se vuelve a preguntar
    fn sacar(&self, frames: usize, a: &mut Vec<f64>) -> bool {
        a.clear();
        let mut e = self.canal.estado.lock().unwrap_or_else(|p| p.into_inner());
        if e.cola.len() < frames * 2 && !e.terminada {
            let _ = self.canal.senal.wait_timeout(e, Duration::from_millis(20));
            return false;
        }
        let n = e.cola.len().min(frames * 2);
        a.extend(e.cola.drain(..n));
        a.resize(frames * 2, 0.0);
        self.canal.senal.notify_all();
        true
    }

    /// La que entraba pasa a salir: si ya se acabó, falta la cola de su filtro
    fn vaciar(&self) {
        let mut e = self.canal.estado.lock().unwrap_or_else(|p| p.into_inner());
        if !self.canal.vaciar.swap(true, Relaxed) {
            e.terminada = false;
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

fn trabajar(s: &Arc<Sesion>, mut p: PistaConfigurada, canal: &Canal, mut decodificada: bool) -> PistaConfigurada {
    let (token, destino) = (p.token, p.destino);
    let rg = p.ganancia.factor();
    let margen = if p.convertidor.is_some() { crate::remuestreo::factor_db(p.margen_efectivo_db()) } else { 1.0 };
    let tope = (destino as u64 * ADELANTO_VOZ_MS / 1000) as usize * 2;
    let trozo = p.frecuencia as u64 / 4;
    let bloque = |e| -> std::sync::MutexGuard<'_, EstadoLinea> { canal.senal.wait_timeout(e, Duration::from_millis(250)).map(|r| r.0).unwrap_or_else(|p| p.into_inner().0) };
    // Si ya venía decodificada, su filtro pudo haberse vaciado también
    let falta_vaciar = !decodificada || p.vaciado_pendiente;
    let mut vaciada = false;
    let mut listo: Vec<f64> = Vec::new();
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
    loop {
        {
            // Con suficiente por adelantado se espera
            let mut e = canal.estado.lock().unwrap_or_else(|p| p.into_inner());
            if !listo.is_empty() {
                e.cola.extend(listo.drain(..));
                canal.senal.notify_all();
            }
            if decodificada && (vaciada || !canal.vaciar.load(Relaxed)) && !e.terminada {
                e.terminada = true;
                canal.senal.notify_all();
            }
            while !canal.parar.load(Relaxed) && (e.cola.len() >= tope || e.terminada) {
                e = bloque(e);
            }
        }
        if canal.parar.load(Relaxed) {
            break;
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
            error = convertir(s, &mut p, &m, c, rg, margen, &mut listo);
        } else if pre.fin.is_some() {
            fin = pre.fin.take();
        } else {
            let mut bloques: Vec<(Vec<f64>, usize)> = Vec::new();
            fin = catch_unwind(AssertUnwindSafe(|| decodificador::avanzar(&mut p.abierto, trozo, &s.metricas, &canal.parar,
                |m, c| bloques.push((m.to_vec(), c)),
                &mut avisar)))
                .unwrap_or_else(|_| Some(FinDecodificacion::ErrorFatal("Error interno del decodificador".into())));
            for (m, c) in &bloques {
                error = error.or(convertir(s, &mut p, m, *c, rg, margen, &mut listo));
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
                        FinDecodificacion::ArchivoIncompleto { .. } => informar_incompleto(s, &f, &p),
                        FinDecodificacion::ErrorFatal(m) | FinDecodificacion::ErrorLectura(m) =>
                            s.evento_pista(token, Modulo::Decodificador, Nivel::Advertencia, codigo::ERROR_DECODIFICADOR,
                                format!("La pista que salía terminó antes: {m}"), None),
                        _ => {}
                    }
                } else if matches!(f, FinDecodificacion::ErrorFatal(_) | FinDecodificacion::ErrorLectura(_)) {
                    // La que entra: lo informa la cadena cuando la siga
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
    p
}

/// Un bloque decodificado → estéreo con su ganancia → frecuencia de salida. Some = error
fn convertir(s: &Sesion, p: &mut PistaConfigurada, m: &[f64], canales: usize, rg: f64, margen: f64, a: &mut Vec<f64>) -> Option<String> {
    let mut estereo = Vec::new();
    a_estereo_con_ganancia(m, canales, p.downmix.as_ref(), rg, margen, &mut estereo);
    s.metricas.conversion_entrada.fetch_add((estereo.len() / 2) as u64, Relaxed);
    match p.convertidor.as_mut() {
        Some(c) => {
            let t = Instant::now();
            let r = c.procesar(&estereo, a);
            s.metricas.ns_conversion.fetch_add(t.elapsed().as_nanos() as u64, Relaxed);
            r.err()
        }
        None => { a.append(&mut estereo); None }
    }
}

// ---------- Cuándo empieza ----------

/// ¿La pista preparada sale por la salida que ya está abierta? Con otra frecuencia u otro formato
/// (solo «Seguir pista») hay que reabrirla: no se puede mezclar
pub(super) fn misma_salida(s: &Sesion, a: &Abierto, frecuencia: u32, formato: i32) -> bool {
    let mezclador = match s.mezclador_sesion.load(Relaxed) { 0 => None, m => Some(m) };
    let f = a.info.frecuencia.unwrap_or(0);
    ruta_prevista(s, f, mezclador).map_or(f, |(d, _)| d) == frecuencia && formato_para_pista(s, a.info.formato_muestra.as_deref()) == formato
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
    let ms = |x: u64| (x * frecuencia as u64 / 1000) as i64;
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
    Some(((inicio - pos).max(0) as usize, Pedido::Automatico { token: p.token, largo: largo as u64 }))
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
    linea: Linea,
    eq: crate::ecualizador::Ecualizador,
    historial: Historial,
    fundidos: Fundidos,
}

/// Lo que la mezcla necesita de la salida y de la pista que suena
pub(super) struct Partida<'a> {
    pub s: &'a Arc<Sesion>,
    pub salida: &'a mut SalidaAbierta,
    pub vigia: &'a mut Vigia,
    pub umbral: usize,
    pub mezclador: Option<u32>,
}

/// Mezcla `vieja` (la que suena) con `nueva` y sigue hasta que solo quede la nueva, que se
/// devuelve para que la cadena la siga decodificando. `decodificada`: la vieja ya se leyó entera.
/// `automatico`: los frames que dura; None = un salto (se rehace lo que está en el búfer).
pub(super) fn cruzar(m: Partida<'_>, mut vieja: PistaConfigurada, nueva: PistaLista, decodificada: bool, automatico: Option<u64>) -> (Option<PistaConfigurada>, FinCruce) {
    let Partida { s, salida, vigia, umbral, mezclador } = m;
    let fs = salida.frecuencia;
    let en_frames = |ms: u64| fs as u64 * ms / 1000;
    let mut nivelador = vieja.nivelador.take().unwrap_or_else(|| Nivelador::nuevo(&vieja, salida.eq.altera()));
    // Pase lo que pase, al salir las búsquedas vuelven a ser del decodificador de la pista
    struct AlSalir<'a>(&'a Sesion);
    impl Drop for AlSalir<'_> {
        fn drop(&mut self) { self.0.terminar_cruce(); }
    }
    let _al_salir = AlSalir(s);

    let eq_viejo = std::mem::replace(&mut salida.eq, crate::ecualizador::Ecualizador::nuevo(fs, 2, s.ecualizador.clone()));
    let historial = std::mem::replace(&mut salida.historial, Historial::nuevo(0, fs));
    let de_que_viene = (vieja.token, vieja.info.codec.clone());
    let Ok(linea) = Linea::nueva(s, vieja, true, decodificada) else {
        s.fallar(ErrorMotor::fatal("HILO_NO_CREADO", "No se pudo crear el hilo de la mezcla"));
        return (None, FinCruce::Detenido);
    };
    let mut voces = vec![Voz { linea, eq: eq_viejo, historial, fundidos: Fundidos::default() }];
    // Frame que sigue por mezclar
    let mut n = voces[0].historial.fin();
    let mut anterior = de_que_viene;
    let mut pendiente = Some((nueva, automatico));
    // Dónde empezó la más nueva
    let mut inicio = n;
    let (mut mezcla, mut trozo) = (Vec::new(), Vec::new());
    loop {
        if let Some((preparada, automatico)) = pendiente.take() {
            let largo = match automatico {
                Some(l) => l,
                None => {
                    // Se vuelve a mezclar lo que aún no se oye
                    let (desde, viejos) = retroceder(s, &voces, en_frames(MARGEN_SALTO_MS));
                    if viejos > 0 {
                        // El callback se los salta al llegar a `desde`, cuando ya esté lo nuevo detrás
                        s.metricas.frames_rehechos.fetch_add(viejos, Relaxed);
                        s.compartido.corte_en.store(desde, Relaxed);
                        s.compartido.corte_frames.store(viejos, std::sync::atomic::Ordering::Release);
                    }
                    if desde < n {
                        nivelador.volver_a(&voces, desde, en_frames(CALENTAR_LIMITADOR_MS), s.crossfade_lineal.load(Relaxed));
                        n = desde;
                    }
                    let pedido = en_frames(preparada.salto_ms.min(CRUCE_MAXIMO_MS) as u64);
                    largo_de_salida(&preparada.abierto, fs).map_or(pedido, |t| pedido.min(t / 2)).max(en_frames(100))
                }
            };
            inicio = n;
            for v in voces.iter_mut() {
                v.fundidos.salida.get_or_insert((n, largo));
                v.linea.vaciar();
            }
            let siguiente_de = (preparada.token, preparada.abierto.info.codec.clone());
            let Some(voz) = entrar(s, preparada, std::mem::replace(&mut anterior, siguiente_de), n, largo, automatico.is_none(), fs, mezclador, &mut nivelador) else {
                return (None, FinCruce::Detenido);
            };
            voces.push(voz);
        }
        s.revisar_frontera();
        vigia.revisar(s, Some(salida.flujo.as_ref()), (salida.productor.occupied_len() / 2) as u64);
        if s.parar.load(Relaxed) {
            return (None, FinCruce::Detenido);
        }
        if busqueda_pendiente(s) {
            // En la que entró: la otra se calla ya y su decodificador la atiende
            let v = voces.pop().expect("siempre queda la que entra");
            let mut p = v.linea.recuperar();
            if let Some(p) = p.as_mut() {
                if let Some(pre) = p.abierto.preludio.as_mut() { pre.convertido.clear(); }
                nivelador.mezclando = false;
                p.nivelador = Some(nivelador);
            }
            salida.eq = v.eq;
            salida.historial = v.historial;
            let fin = if p.is_some() { FinCruce::Busqueda } else { FinCruce::Detenido };
            return (p, fin);
        }
        // Otro salto: lo que se mezcla ahora pasa a salir junto (en cuanto se oiga la que entró)
        // (si necesita otra salida, espera: la cadena la abre al terminar esta mezcla)
        if let Some(p) = s.tomar_salto(fs, salida.formato) {
            pendiente = Some((p, None));
            continue;
        }
        if s.salto_listo().is_some() && !busqueda_pendiente(s) {
            // Pide otra salida: esta mezcla se corta y la cadena la abre
            break;
        }
        voces.retain(|v| !v.fundidos.callada(n));
        let entrada = voces.last().and_then(|v| v.fundidos.entrada).map_or(0, |(d, l)| d + l);
        if voces.len() == 1 && n >= entrada {
            break;
        }
        // Un bloque, sin pasarse del final de ningún fundido
        let mut hasta = n + en_frames(BLOQUE_MS);
        for (d, l) in voces.iter().flat_map(|v| [v.fundidos.entrada, v.fundidos.salida]).flatten() {
            if d + l > n { hasta = hasta.min(d + l); }
        }
        let frames = (hasta - n) as usize;
        let mut esperando = false;
        let mut ecualizado = false;
        let ultima = voces.len() - 1;
        for (k, v) in voces.iter_mut().enumerate() {
            while v.historial.fin() < hasta {
                if !v.linea.sacar((hasta - v.historial.fin()) as usize, &mut trozo) {
                    esperando = true;
                    break;
                }
                if k == ultima { ecualizado |= ecualizar(s, &mut v.eq, &mut trozo); } else { v.eq.procesar_en(&mut trozo); }
                v.historial.agregar(&trozo, true);
            }
        }
        if esperando {
            continue;
        }
        mezclar(&voces, n, frames, s.crossfade_lineal.load(Relaxed), &mut mezcla, &mut trozo);
        n = hasta;
        let enteros = nivelador.procesar(s, &mezcla, false, ecualizado || voces[ultima].eq.altera());
        if !empujar(enteros, &mut salida.productor, s, vigia, salida.flujo.as_ref(), umbral) {
            return (None, FinCruce::Detenido);
        }
    }
    let v = voces.pop().expect("siempre queda la que entra");
    let Some(mut p) = v.linea.recuperar() else { return (None, FinCruce::Detenido) };
    salida.eq = v.eq;
    salida.historial = v.historial;
    p.posicion_salida = (n - inicio) as i64;
    // Convertidos que aún no salen: los de la cola y los que siguen dentro del filtro
    let adelantados = p.abierto.preludio.as_ref().map_or(0, |x| x.convertido.len() / 2) as u64 + p.convertidor.as_ref().map_or(0, |c| c.pendientes_salida());
    s.metricas.conversion_desde_aqui(p.convertidor.as_ref().map(|_| p.destino as f64 / p.frecuencia as f64), adelantados);
    nivelador.mezclando = false;
    p.nivelador = Some(nivelador);
    (Some(p), FinCruce::Completo)
}

/// La suma de las voces en los frames `n..n+frames`
fn mezclar(voces: &[Voz], n: u64, frames: usize, lineal: bool, mezcla: &mut Vec<f64>, trozo: &mut Vec<f64>) {
    mezcla.clear();
    mezcla.resize(frames * 2, 0.0);
    for v in voces {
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
    let linea = match Linea::nueva(s, p, false, false) {
        Ok(l) => l,
        Err(e) => {
            s.fallar(ErrorMotor::fatal("HILO_NO_CREADO", format!("No se pudo crear el hilo de la mezcla: {e}")));
            return None;
        }
    };
    Some(Voz { linea, eq, historial: Historial::nuevo(n, fs), fundidos: Fundidos { entrada: Some((n, largo)), salida: None } })
}

impl Nivelador {
    /// La pista nueva empieza a mezclarse: las cuentas son suyas y, mientras dure, van el limitador
    /// (la suma pasa de 0 dBFS) y el dither a 16 bits
    fn pasar_a_mezcla(&mut self, s: &Sesion, p: &PistaConfigurada) {
        self.cerrar(s);
        self.continuar_en(p);
        self.eq_en_conversiones = false;
        self.mezclando = true;
        self.fijar_etapas(p);
        self.limitador_por_eq = self.limitador.is_some() && !self.limitador_fijo;
        self.dither_por_eq = self.dither.is_some() && !self.dither_fijo;
    }

    /// Se vuelve a mezclar desde el frame `desde`: el limitador se rehace y oye un poco de lo
    /// anterior, para que en ese frame lleve la ganancia que ya llevaba (sin costura)
    fn volver_a(&mut self, voces: &[Voz], desde: u64, calentar: u64, lineal: bool) {
        self.rehacer_limitador();
        self.saltar_salida = 0;
        let Some(l) = self.limitador.as_mut() else { return };
        let recordado = voces.iter().map(|v| v.historial.desde()).max().unwrap_or(desde);
        let inicio = desde.saturating_sub(calentar).max(recordado).min(desde);
        let (mut mezcla, mut trozo, mut fuera) = (Vec::new(), Vec::new(), Vec::new());
        mezclar(voces, inicio, (desde - inicio) as usize, lineal, &mut mezcla, &mut trozo);
        l.procesar(&mezcla, &mut fuera);
        // Lo que aún tiene dentro es de antes de `desde`: ya sonó
        self.saltar_salida = (mezcla.len() - fuera.len()) / 2;
    }
}
