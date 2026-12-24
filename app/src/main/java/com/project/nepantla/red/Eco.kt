package com.project.nepantla.red

import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface

// ---------- La búsqueda propia ----------
//
// mDNS lo hace Android, y muchos teléfonos no lo pasan por su propia zona Wi-Fi (AP). Esta es más simple: quien busca
// pregunta por UDP a toda la red y a la puerta de enlace (el teléfono que da el AP), y contesta quien está anunciado.
// Igual que en mDNS, lo que se contesta es una pista: al llamar se comprueba la llave.

class Eco(private val entorno: Entorno, private val puerto: Int = PUERTO_RED, private val pasoMs: Long = 2_000) : Descubridor {
    @Volatile private var anuncio: Anuncio? = null
    private var oido: DatagramSocket? = null
    private var busqueda: Busqueda? = null

    // ----- Contestar -----

    @Synchronized override fun anunciar(a: Anuncio) {
        anuncio = a
        if (oido != null) return
        val s = runCatching { DatagramSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(puerto)) } }.getOrNull() ?: return
        oido = s
        hilo("eco") { contestar(s) }
    }

    @Synchronized override fun dejarDeAnunciar() { anuncio = null; oido?.close(); oido = null }

    private fun contestar(s: DatagramSocket) {
        val p = DatagramPacket(ByteArray(MAXIMO), MAXIMO)
        var segundo = 0L; var cuantas = 0
        while (!s.isClosed) {
            p.length = MAXIMO
            try { s.receive(p) } catch (e: Exception) { if (s.isClosed) return; Thread.sleep(200); continue }
            val ahora = System.nanoTime() / 1_000_000_000
            if (ahora != segundo) { segundo = ahora; cuantas = 0 }
            // Una pregunta más larga que la respuesta: no sirve para mandarle a otro más de lo que se recibe
            if (++cuantas > POR_SEGUNDO || p.length < PREGUNTA || !entorno.permitida(p.address)) continue
            if (leer(p)?.opt("hacer") != "buscar") continue
            val a = anuncio ?: continue
            val r = JSONObject().put("nepantla", VERSION_PROTOCOLO).put("id", a.id).put("n", a.nombre).put("p", a.puerto).put("e", a.abierto).toString().toByteArray()
            // Por un socket nuevo: en Android tiene que salir por el mismo Wi-Fi por el que llegó
            runCatching { entorno.datagrama(p.address).use { it.send(DatagramPacket(r, r.size, p.address, p.port)) } }
        }
    }

    // ----- Preguntar -----

    @Synchronized override fun buscar(alVer: (Visto) -> Unit, alPerder: (String) -> Unit) {
        busqueda?.parada = true
        busqueda = Busqueda(alVer, alPerder).also { b -> hilo("eco-buscar", b::correr) }
    }

    @Synchronized override fun dejarDeBuscar() { busqueda?.parada = true; busqueda = null }
    @Synchronized override fun insistir() { busqueda?.vuelta = 0 }

    private inner class Busqueda(val alVer: (Visto) -> Unit, val alPerder: (String) -> Unit) {
        @Volatile var parada = false
        @Volatile var vuelta = 0
        private val calladas = HashMap<String, Int>()

        fun correr() {
            while (!parada) {
                val v = runCatching(::preguntar).getOrDefault(emptyList())
                if (parada) return
                val claves = v.mapTo(HashSet()) { it.clave }
                v.forEach { calladas[it.clave] = 0; alVer(it) }
                for (c in calladas.keys.toList()) if (c !in claves && calladas.merge(c, 1, Int::plus)!! >= VECES_CALLADO) { calladas.remove(c); alPerder(c) }
                // Seguido al principio (alguien está mirando la pantalla); después, de vez en cuando
                val hecha = ++vuelta
                val fin = System.nanoTime() + (if (hecha < VUELTAS_SEGUIDAS) pasoMs else pasoMs * 15) * 1_000_000
                while (!parada && vuelta == hecha && System.nanoTime() < fin) Thread.sleep(50)
            }
        }

        private fun preguntar(): List<Visto> {
            val pregunta = JSONObject().put("nepantla", VERSION_PROTOCOLO).put("hacer", "buscar").toString().padEnd(PREGUNTA).toByteArray()
            val sockets = entorno.aQuienPreguntar().take(MAXIMO_DESTINOS).mapNotNull { a ->
                runCatching {
                    entorno.datagrama(a).also { s ->
                        try { s.broadcast = true; s.send(DatagramPacket(pregunta, pregunta.size, a, puerto)) } catch (e: Exception) { s.close(); throw e }
                    }
                }.getOrNull()
            }
            val vistos = LinkedHashMap<String, Visto>()
            val p = DatagramPacket(ByteArray(MAXIMO), MAXIMO)
            val fin = System.nanoTime() + ESPERA_MS * 1_000_000
            try {
                for (s in sockets) while (!parada && vistos.size < 50) {
                    // Al menos un vistazo a cada uno, aunque el primero gastara el tiempo
                    s.soTimeout = ((fin - System.nanoTime()) / 1_000_000).toInt().coerceAtLeast(20)
                    p.length = MAXIMO
                    if (runCatching { s.receive(p) }.isFailure) break
                    visto(p)?.let { vistos[it.clave] = it }
                }
            } finally {
                sockets.forEach { it.close() }
            }
            return vistos.values.toList()
        }
    }

    // La dirección es de donde llegó, no la que diga. Lo demás lo limpia Nodo.visto
    private fun visto(p: DatagramPacket): Visto? {
        val j = leer(p) ?: return null
        val id = (j.opt("id") as? String)?.takeIf(::esIdDeTelefono) ?: return null
        val puerto = j.optInt("p").takeIf(::esPuerto) ?: return null
        return Visto("eco:$id", id, (j.opt("n") as? String).orEmpty(), listOf(Direccion(p.address, puerto)), j.optBoolean("e"))
    }

    private fun leer(p: DatagramPacket): JSONObject? =
        runCatching { Tramas.aMensaje(p.data.copyOf(p.length)) }.getOrNull()?.takeIf { it.optInt("nepantla") == VERSION_PROTOCOLO }

    private fun hilo(nombre: String, que: () -> Unit) { Thread({ runCatching(que) }, "nepantla-red-$nombre").apply { isDaemon = true }.start() }

    private companion object {
        const val PREGUNTA = 512
        const val MAXIMO = 1024
        const val POR_SEGUNDO = 20
        const val ESPERA_MS = 700L
        const val VUELTAS_SEGUIDAS = 15
        const val VECES_CALLADO = 3
        const val MAXIMO_DESTINOS = 8
    }
}

// Las dos a la vez. Que una falle no estorba a la otra
class VariosDescubridores(private vararg val todos: Descubridor) : Descubridor {
    override fun anunciar(a: Anuncio) = todos.forEach { it.anunciar(a) }
    override fun dejarDeAnunciar() = todos.forEach { it.dejarDeAnunciar() }
    override fun buscar(alVer: (Visto) -> Unit, alPerder: (String) -> Unit) = todos.forEach { it.buscar(alVer, alPerder) }
    override fun dejarDeBuscar() = todos.forEach { it.dejarDeBuscar() }
    override fun insistir() = todos.forEach { it.insistir() }
}

// Las direcciones «para todos» de las redes locales de este aparato, también la de su propio AP
fun direccionesParaTodos(): List<InetAddress> = runCatching {
    NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().filter(::esLocalYActiva).flatMap { it.interfaceAddresses }
        .filter { it.address is Inet4Address && it.address.isSiteLocalAddress }.mapNotNull { it.broadcast }.distinct()
}.getOrDefault(emptyList())
