package com.project.nepantla.red

import org.json.JSONObject
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.EnumMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket

// ---------- Un teléfono en la red ----------
//
// Escucha, llama, empareja y mantiene las conexiones. No sabe nada de canciones ni del reproductor.
//
// - Con todo apagado (DatosRed.activo) no hay puerto abierto, ni anuncio, ni búsqueda (salvo con la pantalla abierta).
// - Tras un rato sin nadie conectado descansa: ni busca, ni se anuncia, ni pide que el teléfono siga despierto. Solo queda abierto el puerto, por
//   si llama uno ya emparejado. Vuelve con esa llamada, al cambiar de red o al abrir la app (despertar).
// - De un teléfono sin emparejar solo se atiende «emparejar», de uno en uno y con límite de tiempo.
// - Por cada teléfono hay una conexión, la abra quien la abra: los dos lados piden por ella.

class FotoRed(
    val datos: DatosRed = DatosRed(),
    val conectados: Map<String, Conectado> = emptyMap(),
    // Los que se pueden emparejar ahora
    val cercanos: List<Visto> = emptyList(),
    val codigos: Map<Permiso, String> = emptyMap(),
    val enlaces: Map<Permiso, EnlaceQr> = emptyMap(),
    val direcciones: List<Direccion> = emptyList(),
    val emparejando: Boolean = false,
    val esperaMs: Long = 0,        // tras muchos códigos malos
    val escuchando: Boolean = false,
    // Escucha sin buscar ni anunciarse, y el teléfono puede dormirse
    val enReposo: Boolean = false
) {
    // `quiere`: lo que usa de este; `deja`: lo que deja usar. `dicho` false = acaba de conectarse y aún no lo dice
    class Conectado(val nombre: String, val quiere: Set<Permiso>, val deja: Set<Permiso>, val dicho: Boolean = true)
}

sealed interface Resultado {
    data class Listo(val nombre: String) : Resultado
    data object NoAparece : Resultado
    data class Fallo(val motivo: String) : Resultado // contestó, pero la conexión se rompió
    data object CodigoMal : Resultado
    data object Cerrado : Resultado          // no está compartiendo (o no se deja controlar)
    data object OtraVersion : Resultado
    data class Espera(val segundos: Int) : Resultado
}

sealed interface Destino {
    data class Cercano(val clave: String) : Destino
    data class En(val direccion: Direccion) : Destino
    data class Qr(val enlace: EnlaceQr) : Destino
    data object Cualquiera : Destino         // solo se sabe el código: se prueba con los cercanos
}

const val VERSION_PROTOCOLO = 1

class Nodo(
    private val identidad: Identidad, private val entorno: Entorno, private val almacen: AlmacenRed, private val descubridor: Descubridor,
    // `alCambiar`: en un hilo cualquiera, y sin llamar desde ahí a este Nodo
    private val reloj: () -> Long, private val alCambiar: (FotoRed) -> Unit
) {
    private class Remoto(val conexion: Conexion) { var quiere: Set<Permiso>? = null; var deja: Set<Permiso> = emptySet() }
    private class Reintento(var espera: Long = 0, var cuando: Long = 0, var llamando: Boolean = false)

    private val cuenta = AtomicInteger()
    private val hilos = Executors.newCachedThreadPool { Thread(it, "nepantla-red-${cuenta.incrementAndGet()}").apply { isDaemon = true } }
    // Un error sin atrapar en un hilo cierra la app: aquí se quedan todos
    private fun correr(que: () -> Unit) { runCatching { hilos.execute { runCatching(que) } } }
    private val agenda = Executors.newSingleThreadScheduledExecutor { Thread(it, "nepantla-red-agenda").apply { isDaemon = true } }
    // Las conexiones que aún no dicen quiénes son, por aparato: uno solo no puede ocupar todos los lugares
    private val sinAutorizar = HashMap<java.net.InetAddress, Int>()
    private fun entrar(ip: java.net.InetAddress): Boolean = synchronized(sinAutorizar) {
        val suyas = sinAutorizar[ip] ?: 0
        (suyas < MAXIMO_POR_APARATO && sinAutorizar.values.sum() < MAXIMO_SIN_AUTORIZAR).also { if (it) sinAutorizar[ip] = suyas + 1 }
    }
    private fun salir(ip: java.net.InetAddress) = synchronized(sinAutorizar) { sinAutorizar.computeIfPresent(ip) { _, n -> (n - 1).takeIf { it > 0 } } }
    private val unoEmparejando = Semaphore(1)
    private val limite = LimiteDeIntentos(reloj)

    // Todo lo de abajo, con el candado de `this`; la red, siempre fuera de él
    private var datos = almacen.leer()
    private val conectados = HashMap<String, Remoto>()
    private val reintentos = HashMap<String, Reintento>()
    private val porRegistrar = HashSet<String>()
    private val vistos = LinkedHashMap<String, Visto>()
    private val codigos = EnumMap<Permiso, CodigoEmparejar>(Permiso::class.java)
    private var servidor: ServerSocket? = null
    private var anunciado: Anuncio? = null
    private var buscando = false
    private var mirando = false
    // Sin nadie desde cuándo, y si ya se cansó de esperar. No se guarda: al abrir la app se empieza otra vez
    private var sinNadieDesde = reloj()
    private var descansa = false
    private var paciencia = SIN_NADIE_MS
    // Con qué direcciones se durmió: solo despierta una red distinta
    private var alDescansar: Set<java.net.InetAddress> = emptySet()
    // Los que usan algo de este, y a los que por eso no se llama: al abrir la app se les toca, por si descansan. Cuántas veces queda por probar
    private val porTocar = HashMap<String, Int>()
    // El último se fue a propósito, no por un corte
    private var seDespidio = false
    private val cortados = HashMap<String, Long>()
    private var emparejando = 0
    private var cerrado = false

    // Lo pone quien atiende las funciones (control, biblioteca, archivos). Solo le llegan pedidos con permiso
    @Volatile var alPedir: (id: String, permisos: Set<Permiso>, que: String, datos: JSONObject) -> JSONObject = { _, _, _, _ -> throw ErrorRemoto("DESCONOCIDO") }

    // Los avisos de las funciones («control.estado»…), en el orden en que llegan. No esperar aquí una respuesta
    @Volatile var alAvisar: (id: String, que: String, datos: JSONObject) -> Unit = { _, _, _ -> }

    // Un archivo que pide otro, por la conexión de datos. ErrorRemoto si no puede ser
    @Volatile var alPedirArchivo: (id: String, p: PedidoArchivo) -> ArchivoAbierto = { _, _ -> throw ErrorRemoto("DESCONOCIDO") }

    // ¿Se le prestó alguna canción? (Controlarlo no le da permiso para nada más)
    @Volatile var presta: (id: String) -> Boolean = { false }

    // Lo que ese teléfono dijo la última vez que deja hacer a este
    fun meDeja(id: String): Set<Permiso> = synchronized(this) { datos[id]?.meDeja }.orEmpty()

    // ¿Puede mandar archivos a este? Lo decide este teléfono, y además el otro tiene que dejar ver su biblioteca
    fun recibeDe(id: String): Boolean = synchronized(this) { datos[id]?.let { datos.recibeDe(it) && Permiso.BIBLIOTECA in it.meDeja } == true }

    fun hayConectados(): Boolean = synchronized(this) { conectados.isNotEmpty() }
    fun conectadoA(id: String): Boolean = synchronized(this) { id in conectados }

    // Lo que ese teléfono puede hacer con este ahora mismo
    fun leDejo(id: String): Set<Permiso> = synchronized(this) { datos[id]?.let(datos::dejoA) }.orEmpty()

    init { agenda.scheduleWithFixedDelay({ runCatching(::revisar) }, PASO_MS, PASO_MS, TimeUnit.MILLISECONDS) }

    // ---------- Órdenes ----------

    fun empezar() = ajustar()

    // La app está a la vista: se busca otra vez, y a los que se esperaba se les llama ya
    fun despertar() = ajustar { despierta(); llamarYa() }

    private fun despierta(cuanto: Long = SIN_NADIE_MS) { descansa = false; seDespidio = false; sinNadieDesde = reloj(); paciencia = cuanto }

    private fun llamarYa() {
        reintentos.values.forEach { it.espera = 0; it.cuando = 0 }
        datos.emparejados.forEach { if (it.id !in conectados && datos.quieroDe(it).isEmpty() && datos.dejoA(it).isNotEmpty()) porTocar[it.id] = VECES_QUE_TOCA }
    }

    // La pantalla de conectar se ve: se busca aunque todo esté apagado
    fun mirar(si: Boolean) {
        ajustar { mirando = si; if (si) despierta() else sinNadieDesde = reloj() }
        if (si) descubridor.insistir()
    }

    // El interruptor de todo. Apagado no se olvida nada: al encenderlo, cada uno vuelve a su papel
    fun encender(si: Boolean) {
        if (!si) terminarFiesta()
        ajustar { despierta(); datos = datos.copy(encendida = si) }
    }
    fun compartir(si: Boolean) = ajustar { despierta(); datos = datos.copy(compartir = si, encendida = datos.encendida || si) }
    fun dejarControlar(si: Boolean) = ajustar { despierta(); datos = datos.copy(controlable = si, encendida = datos.encendida || si) }
    fun soloCompartir(si: Boolean) = ajustar { datos = datos.copy(soloCompartir = si) }

    // ----- La fiesta (Fiesta.kt) -----

    // A los que sacó el anfitrión: con el mismo código no vuelven a entrar a esta
    private val sacados = HashSet<String>()

    fun empezarFiesta() = ajustar { despierta(); sacados.clear(); datos = datos.copy(fiesta = true, encendida = true) }

    fun terminarFiesta() {
        if (synchronized(this) { !datos.fiesta }) return
        decirATodos("fiesta_fin") { Permiso.FIESTA in it.leDejo }
        ajustar { datos = datos.copy(fiesta = false).sinInvitados() }
    }

    fun sacarDeFiesta(id: String) {
        decirATodos("fiesta_fin") { it.id == id }
        ajustar { sacados += id; datos = datos.sinInvitados { it.id == id } }
    }

    // El invitado se va
    fun salirDeFiesta() {
        decirATodos("fiesta_salgo") { Permiso.FIESTA in it.quiero }
        ajustar { datos = datos.sinAnfitriones() }
    }

    private fun decirATodos(que: String, cuales: (Emparejado) -> Boolean) =
        synchronized(this) { conectados.filterKeys { id -> datos[id]?.let(cuales) == true }.values.map { it.conexion } }.forEach { it.avisar(que) }

    // Ya no le dejo
    fun quitar(id: String, p: Permiso) = ajustar { datos = datos.cambiar(id) { it.copy(leDejo = it.leDejo - p) } }

    // Ya no lo uso, de nadie. Sigue emparejado
    fun dejar(p: Permiso) = ajustar { datos = datos.copy(emparejados = datos.emparejados.map { it.copy(quiero = it.quiero - p) }) }

    // Otra vez, sin código: ya está emparejado y me dejaba. false = hace falta el código
    fun retomar(id: String, p: Permiso): Boolean {
        synchronized(this) { if (datos[id]?.meDeja?.contains(p) != true) return false }
        ajustar { despierta(); querer(id, p); datos = datos.copy(encendida = true); reintentos.remove(id) }
        return true
    }

    fun olvidar(id: String) {
        val c = synchronized(this) { conectados[id]?.conexion }
        c?.avisar("olvidar")
        ajustar { datos = datos.sin(id); reintentos.remove(id); if (c != null) seDespidio = true }
        c?.cerrarAlTerminar()
    }

    // Cambió el Wi-Fi: lo abierto puede estar muerto y lo que no se encontraba puede estar aquí
    fun cambioLaRed() {
        val muertas = synchronized(this) {
            reintentos.clear(); vistos.clear(); sinSalida.clear()
            val mias = entorno.direcciones()
            conectados.values.map { it.conexion }.filter { c -> mias.isEmpty() || c.local !in mias }
        }
        muertas.forEach { it.cerrar() }
        synchronized(this) { canales.map { it.first } }.forEach { runCatching { it.close() } }
        ajustar {
            // En reposo se despierta un momento: llegó a casa, y con otra dirección nadie sabría dónde está. Sin red, o en la misma, sigue dormido
            val mias = entorno.direcciones().toSet()
            if (descansa && mias.isNotEmpty() && mias != alDescansar) { entorno.despiertoUnRato(TRAS_CAMBIAR_DE_RED_MS); despierta(TRAS_CAMBIAR_DE_RED_MS); llamarYa() }
            anunciado = null; if (buscando) { buscando = false; descubridor.dejarDeBuscar() }
        }
    }

    fun cerrar() {
        synchronized(this) { cerrado = true }
        ajustar()
        agenda.shutdownNow()
        hilos.shutdown()
    }

    fun pedir(id: String, que: String, d: JSONObject = JSONObject(), esperaMs: Long = 10_000): JSONObject =
        (synchronized(this) { conectados[id]?.conexion } ?: throw ErrorDeProtocolo("No está conectado")).pedir(que, d, esperaMs)

    // Si no está conectado, se pierde: al volver se manda todo otra vez
    fun avisar(id: String, que: String, d: JSONObject) { synchronized(this) { conectados[id]?.conexion }?.avisar(que, d) }

    // Tras un error que dejó a los dos distintos: se corta, y la reconexión empieza de cero
    fun cortar(id: String) { synchronized(this) { conectados[id]?.conexion }?.cerrar() }

    // ---------- Poner todo como dicen los datos ----------

    private fun ajustar(cambio: () -> Unit = {}) {
        val sobran = ArrayList<Conexion>()
        val canalesQueSobran: List<Socket>
        synchronized(this) {
            cambio()
            almacen.guardar(datos)
            val activo = datos.activo && !cerrado && !descansa
            // En reposo, solo si hay alguien que pueda volver
            val abierto = activo || descansa && datos.activo && !cerrado && datos.emparejados.isNotEmpty()
            if (abierto && servidor == null) escuchar() else if (!abierto) { servidor?.let { runCatching { it.close() } }; servidor = null }
            for ((p, si) in listOf(Permiso.BIBLIOTECA to datos.compartir, Permiso.CONTROL to datos.controlable, Permiso.FIESTA to datos.fiesta).map { it.first to (it.second && activo) })
                if (!si) codigos.remove(p) else if (p !in codigos) codigos[p] = CodigoEmparejar()
            val anuncio = servidor?.takeIf { activo }?.let { Anuncio(identidad.id, limpiarNombre(entorno.nombre()), it.localPort, codigos.isNotEmpty()) }
            if (anuncio != anunciado) {
                anunciado = anuncio
                if (anuncio == null) descubridor.dejarDeAnunciar() else descubridor.anunciar(anuncio)
            }
            val buscar = (activo || mirando) && !cerrado
            if (buscar != buscando) {
                buscando = buscar
                if (buscar) descubridor.buscar(::visto, ::perdido) else { descubridor.dejarDeBuscar(); vistos.clear() }
            }
            for ((id, r) in conectados) {
                val e = datos[id]
                val quiere = r.quiere
                // Nada que hacer juntos, o ya no está emparejado
                if (!activo || e == null || quiere != null && (datos.quieroDe(e) intersect r.deja).isEmpty() && (datos.dejoA(e) intersect quiere).isEmpty()) {
                    sobran += r.conexion
                    seDespidio = true
                    // Que sepa que fue a propósito, y no un corte: así tampoco se queda esperando
                    if (e != null && datos.encendida) decirEstado(r.conexion, e)
                    // Que no la vuelva a abrir enseguida
                    if (e != null) reintentos[id] = Reintento(ESPERA_MAXIMA_MS / 5, reloj() + ESPERA_MAXIMA_MS / 5)
                } else decirEstado(r.conexion, e)
            }
            canalesQueSobran = canales.filter { (_, id) -> !activo || datos[id] == null }.map { it.first }
        }
        canalesQueSobran.forEach { runCatching { it.close() } }
        sobran.forEach { it.cerrarAlTerminar() }
        publicar()
        agenda.runCatching { execute { runCatching(::revisar) } }
    }

    private var serie = 0L
    private var publicada = 0L
    private val entrega = Any()

    private fun publicar() {
        var n = 0L
        val f = synchronized(this) {
            n = ++serie
            val puerto = servidor?.localPort
            val mias = if (puerto == null) emptyList() else entorno.direcciones().map { Direccion(it, puerto) }
            FotoRed(
                datos = datos,
                conectados = conectados.mapValues { (id, r) -> FotoRed.Conectado(datos[id]?.nombre ?: "", r.quiere.orEmpty(), r.deja, r.quiere != null) },
                cercanos = vistos.values.filter { it.abierto && it.id != identidad.id && it.id !in conectados }.distinctBy { it.id ?: it.clave },
                codigos = codigos.mapValues { it.value.digitos },
                enlaces = if (mias.isEmpty()) emptyMap() else codigos.mapValues { (p, c) -> EnlaceQr(identidad.id, limpiarNombre(entorno.nombre()), mias, p, c.secretoQr) },
                direcciones = mias, emparejando = emparejando > 0, esperaMs = limite.esperaMs(), escuchando = servidor != null, enReposo = descansa && servidor != null
            )
        }
        // Dos hilos pueden llegar aquí en desorden: una foto vieja nunca tapa a otra más nueva
        synchronized(entrega) { if (n > publicada) { publicada = n; alCambiar(f) } }
    }

    private fun querer(id: String, p: Permiso) {
        // Se controla un solo teléfono a la vez
        if (p == Permiso.CONTROL) datos = datos.copy(emparejados = datos.emparejados.map { it.copy(quiero = it.quiero - p) })
        // Y se está en una sola fiesta
        if (p == Permiso.FIESTA) datos = datos.sinAnfitriones { it.id != id }
        datos = datos.cambiar(id) { it.copy(quiero = it.quiero + p) }
    }

    private val dichos = java.util.WeakHashMap<Conexion, String>()
    private fun decirEstado(c: Conexion, e: Emparejado) {
        val j = JSONObject().put("nombre", limpiarNombre(entorno.nombre())).put("puerto", servidor?.localPort ?: 0)
            .put("quiero", DatosRed.aJson(datos.quieroDe(e))).put("dejo", DatosRed.aJson(datos.dejoA(e)))
        if (dichos.put(c, j.toString()) != j.toString()) c.avisar("estado", j)
    }

    // ---------- La búsqueda ----------

    private fun visto(v: Visto) {
        val bien = v.copy(id = v.id?.takeIf(::esIdDeTelefono), nombre = limpiarNombre(v.nombre), direcciones = v.direcciones.filter { entorno.permitida(it.ip) && esPuerto(it.puerto) }.take(8))
        if (bien.id == identidad.id || bien.direcciones.isEmpty()) return
        synchronized(this) {
            if (!buscando || vistos.size >= MAXIMO_VISTOS && v.clave !in vistos) return
            // El mismo teléfono se anuncia con otro nombre cuando algo cambia: vale el último
            if (bien.id != null) vistos.values.removeAll { it.id == bien.id && it.clave != v.clave }
            if (vistos.put(v.clave, bien) != bien) bien.id?.let { reintentos.remove(it) } // Acaba de aparecer: se le llama ya
        }
        publicar()
        agenda.runCatching { execute { runCatching(::revisar) } }
    }

    private fun perdido(clave: String) {
        if (synchronized(this) { vistos.remove(clave) } != null) publicar()
    }

    // ---------- Cada par de segundos ----------

    // Buscar sin fin a quien ya se fue gasta batería en los dos. Si se despidió y no se espera a ningún otro, se deja casi enseguida
    private fun yaEsperoBastante(): Boolean {
        // Una fiesta espera invitados hasta que la terminan (ControlFiesta la termina si no viene nadie en horas)
        if (descansa || cerrado || !datos.activo || datos.fiesta || mirando || emparejando > 0 || conectados.isNotEmpty()) return false
        val limite = if (seDespidio && datos.emparejados.none { datos.quieroDe(it).isNotEmpty() }) minOf(TRAS_DESPEDIRSE_MS, paciencia) else paciencia
        return reloj() - sinNadieDesde > limite
    }

    private var misDirecciones: Set<java.net.InetAddress>? = null

    private fun revisar() {
        // Descansando no se mira ni la red: de un cambio avisa Android (cambioLaRed)
        if (synchronized(this) { descansa && !mirando }) return
        if (synchronized(this) { yaEsperoBastante().also { if (it) { descansa = true; alDescansar = entorno.direcciones().toSet(); porTocar.clear() } } }) return ajustar()
        // Android no avisa al encender el AP de este teléfono: se nota porque hay una dirección nueva
        val ahora = entorno.direcciones().toSet()
        val cambio = synchronized(this) {
            val antes = misDirecciones
            misDirecciones = ahora
            antes != null && antes != ahora && !cerrado && (datos.activo || mirando)
        }
        if (cambio) cambioLaRed()
        val (abiertas, llamar) = synchronized(this) {
            if (cerrado) return
            val ahora = reloj()
            val hayRed = entorno.direcciones().isNotEmpty()
            conectados.values.map { it.conexion } to if (!hayRed) emptyList() else datos.emparejados.filter { e ->
                if (datos.quieroDe(e).isEmpty() && e.id !in porTocar || e.id in conectados || e.id in porRegistrar) return@filter false
                val r = reintentos.getOrPut(e.id) { Reintento() }
                (!r.llamando && ahora >= r.cuando).also { if (it) r.llamando = true }
            }
        }
        abiertas.forEach { it.revisar() }
        for (e in llamar) correr {
            val lista = runCatching { llamar(e) }.getOrDefault(false)
            synchronized(this) {
                porTocar.computeIfPresent(e.id) { _, n -> (n - 1).takeIf { it > 0 && !lista } }
                reintentos[e.id]?.let { r ->
                    r.llamando = false
                    // Cada vez se espera el doble: fuera de casa no debe gastar batería. Al aparecer en la búsqueda, o al cambiar de red, empieza de nuevo
                    // Sin nadie conectado la espera ya tiene fin (SIN_NADIE_MS): mientras dura, seguido, o el que acaba de cortarse tardaría minutos
                    r.espera = if (lista) 0 else (r.espera * 2).coerceIn(PASO_MS, if (conectados.isEmpty()) ESPERA_CORTA_MS else ESPERA_MAXIMA_MS)
                    if (!lista) r.cuando = reloj() + r.espera
                }
            }
        }
    }

    // ---------- Llamar ----------

    private fun donde(e: Emparejado): List<Direccion> = synchronized(this) {
        (vistos.values.filter { it.id == e.id }.flatMap { it.direcciones } + direccionesDeTextos(e.direcciones, entorno::permitida)).distinct()
    }

    private class Abierta(val crudo: Socket, val tls: SSLSocket, val id: String) {
        val entrada = DataInputStream(tls.inputStream)
        fun mandar(j: JSONObject) = Tramas.escribir(tls.outputStream, j)
        fun leer(): JSONObject = Tramas.leerMensaje(entrada, MAXIMO_SIN_CONFIANZA)
    }

    private class NoContesta : java.io.IOException()

    // Con un tiempo límite para todo: un aparato lento a propósito no deja el hilo ocupado
    private fun <T> conLimite(crudo: Socket, ms: Long, que: () -> T): T {
        val corte = agenda.schedule({ runCatching { crudo.close() } }, ms, TimeUnit.MILLISECONDS)
        try { return que() } finally { corte.cancel(false) }
    }

    private fun <T> conSocket(d: Direccion, idEsperado: String?, que: (Abierta) -> T): T {
        if (!entorno.permitida(d.ip)) throw ErrorDeProtocolo("Fuera de la red local")
        val crudo = entorno.socket(d.ip)
        try {
            try { crudo.connect(InetSocketAddress(d.ip, d.puerto), ESPERA_CONECTAR_MS) } catch (e: java.io.IOException) { throw NoContesta() }
            return conLimite(crudo, ESPERA_SALUDO_MS) { que(tls(crudo, idEsperado, comoServidor = false)) }
        } catch (e: Throwable) {
            runCatching { crudo.close() }
            throw e
        }
    }

    private fun tls(crudo: Socket, idEsperado: String?, comoServidor: Boolean): Abierta {
        crudo.soTimeout = ESPERA_SALUDO_MS.toInt()
        crudo.tcpNoDelay = true
        val s = identidad.contexto(idEsperado).socketFactory.createSocket(crudo, crudo.inetAddress.hostAddress, crudo.port, true) as SSLSocket
        s.exigirTls13(comoServidor)
        s.startHandshake()
        val id = s.idDelOtro()
        if (id == identidad.id) throw ErrorDeProtocolo("Es este mismo teléfono")
        return Abierta(crudo, s, id)
    }

    // A uno emparejado. false = no contestó
    private fun llamar(e: Emparejado): Boolean {
        for (d in donde(e)) {
            val r = runCatching {
                conSocket(d, e.id) { a ->
                    a.mandar(JSONObject().put("hacer", "seguir").put("version", VERSION_PROTOCOLO))
                    val r = a.leer()
                    when {
                        r.optBoolean("ok") -> { registrar(a, saliente = true, d); true }
                        // Lo dice él mismo, con su llave: ya me olvidó
                        r.opt("error") == "SIN_EMPAREJAR" -> { ajustar { datos = datos.sin(e.id) }; a.crudo.close(); false }
                        else -> { a.crudo.close(); false }
                    }
                }
            }
            if (r.getOrDefault(false)) return true
        }
        return false
    }

    // Bloqueante (varios segundos). Empareja con lo escrito, o con lo que dice el QR
    fun emparejar(destino: Destino, permiso: Permiso, codigo: String): Resultado {
        ajustar { emparejando++; despierta() }
        try {
            val (metodo, sitios) = synchronized(this) {
                when (destino) {
                    is Destino.En -> Metodo.CODIGO to listOf(listOf(destino.direccion) to null)
                    is Destino.Qr -> Metodo.QR to listOf(destino.enlace.direcciones to destino.enlace.id)
                    is Destino.Cercano -> Metodo.CODIGO to (vistos[destino.clave]?.let { listOf(it.direcciones to null) }
                        // Uno ya emparejado, para darle otro permiso: donde esté, y con su llave
                        ?: listOfNotNull(datos[destino.clave]).map { donde(it) to it.id })
                    // También la puerta de enlace: si la red es el AP del otro teléfono, es él, aunque no aparezca
                    Destino.Cualquiera -> {
                        val cerca = vistos.values.filter { it.abierto }.take(MAXIMO_A_PROBAR).map { it.direcciones }
                        val puertas = entorno.puertas().filter { p -> entorno.permitida(p) && cerca.none { d -> d.any { it.ip == p } } }.map { listOf(Direccion(it, PUERTO_RED)) }
                        Metodo.CODIGO to (cerca + puertas).map { it to null }
                    }
                }
            }
            var peor: Resultado = Resultado.NoAparece
            for ((direcciones, id) in sitios) {
                val r = emparejarCon(direcciones, id, permiso, metodo, codigo)
                if (r is Resultado.Listo) return r
                if (importancia(r) > importancia(peor)) peor = r
            }
            return peor
        } finally {
            synchronized(this) { emparejando--; sinNadieDesde = reloj() }
            publicar()
        }
    }

    private fun importancia(r: Resultado) = when (r) {
        is Resultado.Listo -> 6; Resultado.CodigoMal -> 5; is Resultado.Espera -> 4; Resultado.OtraVersion -> 3; Resultado.Cerrado -> 2; is Resultado.Fallo -> 1; Resultado.NoAparece -> 0
    }

    private fun emparejarCon(direcciones: List<Direccion>, id: String?, permiso: Permiso, metodo: Metodo, codigo: String): Resultado {
        var fallo: Resultado = Resultado.NoAparece
        for (d in direcciones) {
            val r = runCatching { conSocket(d, id) { a -> emparejarComoCliente(a, d, permiso, metodo, codigo).also { if (it !is Resultado.Listo) a.crudo.close() } } }
            r.getOrNull()?.let { return it }
            // Esa dirección no contestó, o se rompió a medias: la siguiente
            when (val e = r.exceptionOrNull()) {
                is CodigoIncorrecto -> return Resultado.CodigoMal
                is NoContesta, null -> Unit
                else -> fallo = Resultado.Fallo(e.javaClass.simpleName)
            }
        }
        return fallo
    }

    private fun emparejarComoCliente(a: Abierta, d: Direccion, permiso: Permiso, metodo: Metodo, codigo: String): Resultado {
        fun error(j: JSONObject): Resultado? = when (j.opt("error")) {
            null -> null
            "CODIGO" -> Resultado.CodigoMal
            "ESPERA" -> Resultado.Espera(j.optInt("segundos", 60).coerceIn(1, 3600))
            "VERSION" -> Resultado.OtraVersion
            "OCUPADO" -> Resultado.Espera(5)
            else -> Resultado.Cerrado
        }
        a.mandar(
            JSONObject().put("hacer", "emparejar").put("version", VERSION_PROTOCOLO).put("permiso", permiso.clave).put("metodo", metodo.clave)
                .put("nombre", limpiarNombre(entorno.nombre()))
        )
        val r1 = a.leer()
        error(r1)?.let { return it }
        val x = IntercambioJpake(identidad.id, a.id, codigo)
        val mia1 = x.ronda1()
        x.recibir1(r1.getJSONObject("r1"))
        a.mandar(JSONObject().put("r1", mia1).put("r2", x.ronda2()))
        val r2 = a.leer()
        error(r2)?.let { return it }
        x.recibir2(r2.getJSONObject("r2"))
        a.mandar(JSONObject().put("r3", x.ronda3()))
        val r3 = a.leer()
        error(r3)?.let { return it }
        x.recibir3(r3.getJSONObject("r3"))
        val nombre = limpiarNombre(r1.optString("nombre"))
        ajustar { guardarPar(a.id, nombre, permiso, yoLlame = true) }
        registrar(a, saliente = true, d)
        return Resultado.Listo(nombre)
    }

    // Emparejar para la biblioteca es en los dos sentidos: cada uno la comparte y la ve (salvo «Solo compartir»). Para el
    // control, no: manda quien escribió el código
    private fun guardarPar(id: String, nombre: String, permiso: Permiso, yoLlame: Boolean) {
        val e = (datos[id] ?: Emparejado(id, nombre)).copy(nombre = nombre)
        val ambos = permiso == Permiso.BIBLIOTECA
        datos = datos.con(
            e.copy(
                leDejo = if (ambos || !yoLlame) e.leDejo + permiso else e.leDejo,
                meDeja = if (ambos || yoLlame) e.meDeja + permiso else e.meDeja
            )
        )
        datos = datos.copy(compartir = datos.compartir || ambos, encendida = true)
        if (ambos || yoLlame) querer(id, permiso)
        // Se sigue por esta misma conexión: que nadie abra otra mientras se registra
        porRegistrar += id
    }

    // ---------- Escuchar ----------

    private fun escuchar() {
        val s = (0 until PUERTOS_A_PROBAR).firstNotNullOfOrNull { i -> abrir(PUERTO_RED + i) } ?: abrir(0) ?: return
        servidor = s
        correr {
            while (true) {
                val crudo = try { s.accept() } catch (e: Exception) { if (s.isClosed) break else { Thread.sleep(200); continue } }
                val bien = entorno.permitida(crudo.inetAddress) && crudo.localAddress in entorno.direcciones() && entrar(crudo.inetAddress)
                if (!bien) { runCatching { crudo.close() }; continue }
                // Con el teléfono dormido, la llamada lo despierta apenas un instante: que alcance a contestar
                if (synchronized(this) { descansa }) entorno.despiertoUnRato(ESPERA_SALUDO_MS)
                correr {
                    try { conLimite(crudo, ESPERA_SALUDO_MS) { atender(crudo) } }
                    catch (e: Throwable) { runCatching { crudo.close() } }
                    finally { salir(crudo.inetAddress) }
                }
            }
        }
    }

    private fun abrir(puerto: Int): ServerSocket? = runCatching { ServerSocket().apply { reuseAddress = true; try { bind(InetSocketAddress(puerto), 16) } catch (e: Exception) { close(); throw e } } }.getOrNull()

    private fun atender(crudo: Socket) {
        val a = tls(crudo, null, comoServidor = true)
        fun no(clave: String, segundos: Int? = null) {
            a.mandar(JSONObject().put("error", clave).apply { segundos?.let { put("segundos", it) } })
            cerrarBien(a)
        }
        val m = a.leer()
        if (m.optInt("version") != VERSION_PROTOCOLO) return no("VERSION")
        when (m.opt("hacer")) {
            "seguir" -> {
                if (synchronized(this) { datos[a.id] } == null) return no("SIN_EMPAREJAR")
                a.mandar(JSONObject().put("ok", true))
                registrar(a, saliente = false, null)
            }
            "datos" -> {
                if (synchronized(this) { datos[a.id] } == null) return no("SIN_EMPAREJAR")
                if (synchronized(this) { canales.count { it.second == a.id } } >= MAXIMO_CANALES) return no("OCUPADO")
                // La que este teléfono pidió que le abrieran (abrirAlReves): aquí se pide, no se sirve
                (m.opt("vez") as? String)?.let { vez ->
                    val espera = synchronized(this) { esperadas[vez]?.takeIf { it.first == a.id }?.also { esperadas -= vez } } ?: return no("DESCONOCIDO")
                    a.mandar(JSONObject().put("ok", true))
                    if (!espera.second.complete(a)) a.crudo.close()
                    return
                }
                if (leDejo(a.id).isEmpty() && !presta(a.id)) return no("SIN_PERMISO")
                a.mandar(JSONObject().put("ok", true))
                servir(a)
            }
            "emparejar" -> {
                val permiso = Permiso.de(m.opt("permiso") as? String) ?: return no("CERRADO")
                val metodo = Metodo.de(m.opt("metodo") as? String) ?: return no("CERRADO")
                // Solo para el código de seis números. El secreto del QR es de 128 bits: no se puede adivinar
                if (metodo == Metodo.CODIGO) limite.esperaMs().let { if (it > 0) return no("ESPERA", (it / 1000).toInt() + 1) }
                if (!unoEmparejando.tryAcquire()) return no("OCUPADO")
                try { emparejarComoServidor(a, m, permiso, metodo, ::no) } finally { unoEmparejando.release() }
            }
            else -> no("DESCONOCIDO")
        }
    }

    // ---------- Conexiones de datos ----------

    // Las abiertas, de los dos lados, con el teléfono de cada una
    private val canales = ArrayList<Pair<Socket, String>>()
    private fun anotar(s: Socket, id: String) { synchronized(this) { canales += s to id } }
    private fun quitarCanal(s: Socket) { synchronized(this) { canales.removeAll { it.first === s } }; runCatching { s.close() } }

    // En su propio hilo, y ya fuera del límite de los que no están autorizados
    private fun servir(a: Abierta) {
        anotar(a.crudo, a.id)
        correr {
            val sirve = SirveArchivos { p -> alPedirArchivo(a.id, p) }
            try {
                a.crudo.soTimeout = ESPERA_CANAL_MS
                while (true) sirve.atender(a.leer(), a::mandar) { b -> Tramas.escribir(a.tls.outputStream, Tramas.DATOS, b) }
            } finally {
                sirve.close()
                quitarCanal(a.crudo)
            }
        }
    }

    // Los que no se pudieron llamar desde aquí, y hasta cuándo no se vuelve a probar
    private val sinSalida = HashMap<String, Long>()
    private val esperadas = HashMap<String, Pair<String, java.util.concurrent.CompletableFuture<Abierta>>>()

    // Bloqueante. Una conexión de datos a un emparejado. Hay teléfonos que reciben llamadas pero no pueden hacerlas (una VPN
    // que lo tapa todo, un AP): entonces se le pide al otro que llame él
    fun abrirCanal(id: String): CanalDatos {
        esperarSiVuelve(id)
        if (synchronized(this) { (sinSalida[id] ?: 0) } > reloj()) return abrirAlReves(id)
        return try { abrirDirecto(id) } catch (e: ErrorRemoto) { throw e } catch (e: Exception) {
            if (!conectadoA(id)) throw e
            abrirAlReves(id).also { synchronized(this) { sinSalida[id] = reloj() + ESPERA_MAXIMA_MS } }
        }
    }

    // Se cortó hace un momento y se le pide una canción: se le llama ya, en lugar de fallar y saltarla
    private fun esperarSiVuelve(id: String) {
        val fin = synchronized(this) {
            if (id in conectados || descansa) return
            ((cortados[id] ?: return) + RECIEN_CORTADO_MS).also {
                if (reloj() > it) return
                reintentos[id]?.let { r -> r.espera = 0; r.cuando = 0 }
            }
        }
        agenda.runCatching { execute { runCatching(::revisar) } }
        val tope = minOf(fin, reloj() + ESPERA_VOLVER_MS)
        while (reloj() < tope && !conectadoA(id)) Thread.sleep(50)
    }

    private fun abrirAlReves(id: String): CanalDatos {
        val vez = java.util.UUID.randomUUID().toString()
        val f = java.util.concurrent.CompletableFuture<Abierta>()
        synchronized(this) { esperadas[vez] = id to f }
        try {
            pedir(id, "datos.llama", JSONObject().put("vez", vez), 12_000)
            val a = f.get(3, TimeUnit.SECONDS)
            anotar(a.crudo, id)
            return Canal(a)
        } catch (e: Exception) {
            f.cancel(false)
            throw e
        } finally { synchronized(this) { esperadas -= vez } }
    }

    // El otro no puede llamar: se le llama, y por esa conexión pide él
    private fun llamarParaDatos(id: String, vez: String) {
        if (leDejo(id).isEmpty() && !presta(id)) throw ErrorRemoto("SIN_PERMISO")
        val e = synchronized(this) { if (canales.count { it.second == id } >= MAXIMO_CANALES) throw ErrorRemoto("OCUPADO"); datos[id] } ?: throw ErrorRemoto("SIN_EMPAREJAR")
        for (d in donde(e)) {
            val lista = runCatching {
                conSocket(d, id) { a ->
                    a.mandar(JSONObject().put("hacer", "datos").put("version", VERSION_PROTOCOLO).put("vez", vez))
                    if (!a.leer().optBoolean("ok")) throw ErrorDeProtocolo("No la esperaba")
                    servir(a)
                }
            }.isSuccess
            if (lista) return
        }
        throw ErrorRemoto("NO_LLEGO")
    }

    private fun abrirDirecto(id: String): CanalDatos {
        val (e, ip) = synchronized(this) { datos[id] to conectados[id]?.conexion?.ip }
        if (e == null || ip == null) throw ErrorDeProtocolo("No está conectado")
        var error: Exception = ErrorDeProtocolo("No contesta")
        // Por donde ya se habla con él: probar otras gastaría el tiempo de llamar al revés
        for (d in donde(e).let { todas -> todas.filter { it.ip == ip }.take(1).ifEmpty { todas.take(1) } }) {
            try {
                return conSocket(d, id) { a ->
                    a.mandar(JSONObject().put("hacer", "datos").put("version", VERSION_PROTOCOLO))
                    a.leer().let { r -> if (!r.optBoolean("ok")) throw ErrorRemoto((r.opt("error") as? String).orEmpty().take(40)) }
                    anotar(a.crudo, id)
                    Canal(a)
                }
            } catch (e: ErrorRemoto) { throw e } catch (e: Exception) { error = e }
        }
        throw error
    }

    private inner class Canal(private val a: Abierta) : CanalDatos {
        init { a.crudo.soTimeout = ESPERA_DATOS_MS }

        override fun pedir(p: PedidoArchivo, desde: Long, hasta: Long, recibir: (ByteArray) -> Unit) {
            a.mandar(JSONObject().put("pide", "archivo").put("id", p.id).put("tamano", p.tamano).put("version", p.version).put("desde", desde).put("hasta", hasta))
            val r = a.leer()
            if (!r.optBoolean("ok")) throw ErrorRemoto((r.opt("error") as? String).orEmpty().take(40))
            var faltan = hasta - desde
            if (r.optLong("bytes") != faltan) throw ErrorDeProtocolo("Otro rango")
            while (faltan > 0) {
                val t = Tramas.leer(a.entrada)
                if (t.tipo != Tramas.DATOS || t.contenido.isEmpty() || t.contenido.size > faltan) throw ErrorDeProtocolo("Datos que no son los pedidos")
                recibir(t.contenido)
                faltan -= t.contenido.size
            }
        }

        override fun close() = quitarCanal(a.crudo)
    }

    // Deja que lea el motivo antes de cortar
    private fun cerrarBien(a: Abierta) {
        runCatching { a.tls.shutdownOutput(); a.crudo.soTimeout = 1_000; a.entrada.read() }
        runCatching { a.crudo.close() }
    }

    private fun emparejarComoServidor(a: Abierta, m: JSONObject, permiso: Permiso, metodo: Metodo, no: (String, Int?) -> Unit) {
        val codigo = synchronized(this) {
            if (datos[a.id] == null && datos.emparejados.size >= DatosRed.MAXIMO_EMPAREJADOS || permiso == Permiso.FIESTA && a.id in sacados) null else codigos[permiso]
        } ?: return no("CERRADO", null)
        val x = IntercambioJpake(identidad.id, a.id, codigo.secreto(metodo))
        a.mandar(JSONObject().put("ok", true).put("nombre", limpiarNombre(entorno.nombre())).put("r1", x.ronda1()))
        try {
            val r12 = a.leer()
            x.recibir1(r12.getJSONObject("r1"))
            val mia2 = x.ronda2()
            x.recibir2(r12.getJSONObject("r2"))
            a.mandar(JSONObject().put("r2", mia2))
            // Él lo demuestra primero: si no lo sabe, de aquí no sale nada que le diga si se acercó
            x.recibir3(a.leer().getJSONObject("r3"))
        } catch (e: CodigoIncorrecto) {
            // Con un QR equivocado no se gasta: si no, bastaría uno viejo para cambiar el código que se está escribiendo
            if (metodo == Metodo.CODIGO) { limite.fallo(); gastar(permiso, codigo) }
            return no("CODIGO", null)
        }
        // Mientras tanto se apagó, o se gastó en otro intento
        if (synchronized(this) { codigos[permiso] } !== codigo) return no("CERRADO", null)
        if (metodo == Metodo.CODIGO) limite.acierto()
        a.mandar(JSONObject().put("r3", x.ronda3()))
        gastar(permiso, codigo)
        ajustar { guardarPar(a.id, limpiarNombre(m.opt("nombre") as? String), permiso, yoLlame = false) }
        registrar(a, saliente = false, null)
    }

    // Un código sirve para un intento, salga bien o mal. Un QR, hasta que alguien se conecta.
    // El de una fiesta es para todos los invitados y dura lo que ella: si cambiara, la invitación que ya se mandó no serviría. Adivinarlo sigue
    // costando lo mismo, porque los intentos están contados (LimiteDeIntentos)
    private fun gastar(p: Permiso, usado: CodigoEmparejar) = ajustar { if (p != Permiso.FIESTA && codigos[p] === usado) codigos[p] = CodigoEmparejar() }

    // ---------- Conectados ----------

    private val oyente = object : OyenteConexion {
        override fun alPedir(c: Conexion, que: String, datos: JSONObject): JSONObject {
            val permisos = synchronized(this@Nodo) {
                val d = this@Nodo.datos
                if (conectados[c.idRemoto]?.conexion !== c) null else d[c.idRemoto]?.let(d::dejoA)
            } ?: throw ErrorRemoto("SIN_PERMISO")
            if (que == "datos.llama") { llamarParaDatos(c.idRemoto, (datos.opt("vez") as? String).orEmpty().take(60)); return JSONObject() }
            return this@Nodo.alPedir(c.idRemoto, permisos, que, datos)
        }

        override fun alAviso(c: Conexion, que: String, datos: JSONObject) {
            if (synchronized(this@Nodo) { conectados[c.idRemoto]?.conexion } !== c) return
            when (que) {
                "estado" -> recibirEstado(c, datos)
                "olvidar" -> { ajustar { this@Nodo.datos = this@Nodo.datos.sin(c.idRemoto) }; c.cerrar() }
                // La fiesta de ese teléfono terminó (o me sacó), o se va un invitado de la de aquí
                "fiesta_fin" -> ajustar { this@Nodo.datos = this@Nodo.datos.sinAnfitriones { it.id == c.idRemoto } }
                "fiesta_salgo" -> ajustar { this@Nodo.datos = this@Nodo.datos.sinInvitados { it.id == c.idRemoto } }
                // Los de las funciones llevan un punto: «control.estado»
                else -> if ('.' in que) this@Nodo.alAvisar(c.idRemoto, que, datos)
            }
        }

        override fun alCerrar(c: Conexion) {
            synchronized(this@Nodo) {
                if (conectados[c.idRemoto]?.conexion !== c) return
                conectados.remove(c.idRemoto)
                sinNadieDesde = reloj()
                cortados[c.idRemoto] = sinNadieDesde
            }
            publicar()
        }
    }

    private fun recibirEstado(c: Conexion, j: JSONObject) = ajustar {
        val r = conectados[c.idRemoto]
        if (r?.conexion === c) {
            r.quiere = DatosRed.permisos(j, "quiero")
            r.deja = DatosRed.permisos(j, "dejo")
            val puerto = j.optInt("puerto")
            val sitio = c.ip?.takeIf { esPuerto(puerto) }?.let { Direccion(it, puerto).texto() }
            datos = datos.cambiar(c.idRemoto) { e ->
                e.copy(nombre = limpiarNombre(j.opt("nombre") as? String, e.nombre), meDeja = r.deja, direcciones = (listOfNotNull(sitio) + e.direcciones).distinct().take(4))
            }
            // Su fiesta terminó mientras este no estaba
            if (Permiso.FIESTA !in r.deja) datos = datos.sinAnfitriones { it.id == c.idRemoto }
        }
    }

    private fun registrar(a: Abierta, saliente: Boolean, d: Direccion?) {
        val c = Conexion(a.crudo, a.tls, a.id, saliente, hilos, oyente, reloj)
        val sobra = synchronized(this) {
            porRegistrar -= a.id
            val antes = conectados[a.id]?.conexion?.takeIf { it.viva }
            // Los dos llamaron a la vez: queda la que abrió el de id menor, y así los dos cierran la misma. Si la que había ya
            // llevaba un rato, es que se cortó y el otro lo notó antes
            val menor = if (identidad.id < a.id) identidad.id else a.id
            fun laAbrio(x: Conexion) = if (x.saliente) identidad.id else a.id
            val gana = antes == null || antes.saliente == saliente || reloj() - antes.desdeMs > A_LA_VEZ_MS || laAbrio(c) == menor
            if (cerrado || datos[a.id] == null || !gana) c else { conectados[a.id] = Remoto(c); despierta(); porTocar -= a.id; antes }
        }
        if (sobra !== c) {
            d?.let { s -> synchronized(this) { datos = datos.cambiar(a.id) { e -> e.copy(direcciones = (listOf(s.texto()) + e.direcciones).distinct().take(4)) } } }
            c.empezar()
        }
        sobra?.cerrar()
        ajustar()
    }

    companion object {
        private const val PASO_MS = 2_000L
        private const val ESPERA_MAXIMA_MS = 300_000L
        private const val ESPERA_CORTA_MS = 15_000L
        // Cuánto se espera sin nadie conectado antes de descansar
        const val SIN_NADIE_MS = 300_000L
        const val TRAS_DESPEDIRSE_MS = 30_000L
        // Despierto por otra red: lo que tardan mDNS y unas llamadas
        const val TRAS_CAMBIAR_DE_RED_MS = 30_000L
        private const val VECES_QUE_TOCA = 3
        private const val RECIEN_CORTADO_MS = 15_000L
        private const val ESPERA_VOLVER_MS = 3_000L // el motor espera 6 s por los datos
        private const val ESPERA_CONECTAR_MS = 3_000
        private const val ESPERA_SALUDO_MS = 20_000L
        private const val ESPERA_CANAL_MS = 120_000 // sin pedidos: se cierra
        private const val ESPERA_DATOS_MS = 5_000   // a mitad de un pedido
        private const val MAXIMO_CANALES = 6
        private const val A_LA_VEZ_MS = 5_000L
        private const val MAXIMO_SIN_AUTORIZAR = 16
        private const val MAXIMO_POR_APARATO = 4
        private const val MAXIMO_SIN_CONFIANZA = 16 * 1024
        private const val MAXIMO_VISTOS = 50
        private const val MAXIMO_A_PROBAR = 5
    }
}
