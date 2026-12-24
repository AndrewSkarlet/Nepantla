package com.project.nepantla.red

import org.json.JSONObject
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.BitSet

// ---------- Escuchar por la red: el archivo original, por trozos (docs/PROTOCOLO_RED.md, sección 8) ----------
//
// Va por una conexión aparte: una canción que se descarga no hace esperar a un «pausa». Quien escucha pide rangos, los guarda
// en su sitio dentro de una copia y lee de ahí. Al motor le llega un archivo normal: no sabe que viene de otro teléfono.

const val MAXIMO_RANGO = 4L * 1024 * 1024
internal const val TROZO = 256 * 1024          // Lo mínimo que se pide y se guarda
private const val POR_TRAMA = 128 * 1024

// Lo que hace falta para pedir una canción. `version`: tamaño y fecha; si el archivo cambió, es otra
data class PedidoArchivo(val id: String, val tamano: Long, val version: String)

// ---------- Quien manda ----------

interface ArchivoAbierto : Closeable {
    val tamano: Long
    // ¿Se le sigue dejando? Se mira en cada pedido y a mitad de uno
    val vale: Boolean get() = true
    // Desde `posicion`; menos de `n` solo al final. -1 = no hay más
    fun leer(posicion: Long, destino: ByteArray, n: Int): Int
}

// Una conexión de datos, del lado que manda. Atiende pedidos hasta que el otro se va. `abrir`: ErrorRemoto si no se puede
internal class SirveArchivos(private val abrir: (PedidoArchivo) -> ArchivoAbierto) : Closeable {
    private var actual: Pair<PedidoArchivo, ArchivoAbierto>? = null
    private val bufer = ByteArray(POR_TRAMA)

    // Un pedido. Lanza si el archivo se corta a la mitad: ya se dijo cuánto venía, y solo queda cerrar
    fun atender(m: JSONObject, mandarMensaje: (JSONObject) -> Unit, mandarDatos: (ByteArray) -> Unit) {
        val (archivo, desde, hasta) = try {
            if (m.opt("pide") != "archivo") throw ErrorRemoto("DESCONOCIDO")
            val p = PedidoArchivo((m.opt("id") as? String)?.takeIf { it.length <= 20 } ?: throw ErrorRemoto("MAL_ESCRITO"), m.optLong("tamano", -1), (m.opt("version") as? String).orEmpty().take(60))
            val a = actual?.takeIf { it.first == p }?.second ?: run { close(); abrir(p).also { actual = p to it } }
            val desde = m.optLong("desde", -1); val hasta = m.optLong("hasta", -1)
            if (!a.vale) throw ErrorRemoto("SIN_PERMISO")
            if (a.tamano != p.tamano) throw ErrorRemoto("CAMBIO")
            if (desde < 0 || hasta <= desde || hasta > a.tamano || hasta - desde > MAXIMO_RANGO) throw ErrorRemoto("MAL_ESCRITO")
            Triple(a, desde, hasta)
        } catch (e: ErrorRemoto) {
            return mandarMensaje(JSONObject().put("error", e.clave))
        } catch (e: IOException) {
            return mandarMensaje(JSONObject().put("error", "NO_SE_PUEDE"))
        }
        mandarMensaje(JSONObject().put("ok", true).put("bytes", hasta - desde))
        var en = desde
        while (en < hasta) {
            if (!archivo.vale) throw EOFException("Ya no se le deja")
            val n = archivo.leer(en, bufer, minOf(bufer.size.toLong(), hasta - en).toInt())
            if (n <= 0) throw EOFException("El archivo es más corto de lo que decía")
            mandarDatos(if (n == bufer.size) bufer else bufer.copyOf(n))
            en += n
        }
    }

    override fun close() { actual?.second?.let { runCatching { it.close() } }; actual = null }
}

// ---------- Quien escucha ----------

// Una conexión de datos, del lado que pide. De un pedido a la vez
interface CanalDatos : Closeable {
    // Bloqueante. `recibir` va recibiendo los datos en orden. ErrorRemoto si el otro no puede
    fun pedir(p: PedidoArchivo, desde: Long, hasta: Long, recibir: (ByteArray) -> Unit)
}

// La copia de una canción en la carpeta: el archivo, con huecos, y qué trozos ya tiene
class CopiaDeCancion internal constructor(val archivo: File, private val mapa: File, val tamano: Long) : Closeable {
    val trozos = ((tamano + TROZO - 1) / TROZO).toInt()
    private val tiene = BitSet(trozos)
    private val raf: RandomAccessFile

    init {
        // El mapa: qué trozos, un bit por cada uno. Si no cuadra con el archivo, se empieza de cero
        val guardado = runCatching { mapa.readBytes() }.getOrNull()
        if (guardado != null && archivo.length() == tamano) tiene.or(BitSet.valueOf(guardado))
        if (tiene.length() > trozos) tiene.clear()
        raf = RandomAccessFile(archivo, "rw")
        if (raf.length() != tamano) raf.setLength(tamano)
    }

    val completa: Boolean @Synchronized get() = tiene.cardinality() == trozos
    val guardados: Long @Synchronized get() = minOf(tamano, tiene.cardinality().toLong() * TROZO)
    fun trozoDe(posicion: Long): Int = (posicion / TROZO).toInt()
    @Synchronized fun tieneTrozo(i: Int) = tiene.get(i)

    // El primer trozo que falta desde `i`; -1 = de ahí al final está todo
    @Synchronized fun falta(i: Int): Int = tiene.nextClearBit(i).takeIf { it < trozos } ?: -1

    // Cuánto se puede leer desde ahí sin esperar
    @Synchronized fun leer(posicion: Long, destino: ByteArray, en: Int, n: Int): Int {
        if (posicion >= tamano) return -1
        val hastaTrozo = tiene.nextClearBit(trozoDe(posicion))
        val hay = minOf(hastaTrozo.toLong() * TROZO, tamano) - posicion
        if (hay <= 0) return 0
        raf.seek(posicion)
        return raf.read(destino, en, minOf(hay, n.toLong()).toInt())
    }

    @Synchronized fun escribir(posicion: Long, b: ByteArray) { raf.seek(posicion); raf.write(b) }
    // Entero y ya escrito: desde ahora se puede leer
    @Synchronized fun poner(i: Int) { tiene.set(i) }

    // El archivo primero: un mapa que diga de más daría ruido
    @Synchronized fun guardarMapa() { if (tiene.isEmpty) return; runCatching { mapa.writeBytes(tiene.toByteArray()); mapa.setLastModified(System.currentTimeMillis()) } }

    // Sin nada guardado no queda ni el archivo
    @Synchronized override fun close() {
        if (tiene.isEmpty) { archivo.delete(); mapa.delete() } else guardarMapa()
        runCatching { raf.close() }
    }
}

// La carpeta de las canciones escuchadas de otros teléfonos. Al pasar del tope se borra la que hace más que no suena
class CacheDeCanciones(private val carpeta: File, private val maximo: () -> Long) {
    private val enUso = HashMap<String, Int>()

    private fun nombre(telefono: String, p: PedidoArchivo) =
        aBase64(java.security.MessageDigest.getInstance("SHA-256").digest("$telefono/${p.id}/${p.tamano}/${p.version}".toByteArray()))

    @Synchronized fun abrir(telefono: String, p: PedidoArchivo): CopiaDeCancion {
        carpeta.mkdirs()
        val n = nombre(telefono, p)
        hacerSitio(p.tamano, n)
        val c = CopiaDeCancion(File(carpeta, "$n.datos"), File(carpeta, "$n.mapa"), p.tamano)
        enUso.merge(n, 1, Int::plus)
        return c
    }

    @Synchronized fun soltar(telefono: String, p: PedidoArchivo) { nombre(telefono, p).let { n -> enUso.computeIfPresent(n) { _, v -> (v - 1).takeIf { it > 0 } } } }

    private fun ocupa(mapa: File): Long = runCatching {
        val datos = File(carpeta, mapa.name.removeSuffix(".mapa") + ".datos")
        minOf(datos.length(), BitSet.valueOf(mapa.readBytes()).cardinality().toLong() * TROZO)
    }.getOrDefault(0)
    private fun mapas() = carpeta.listFiles { f -> f.name.endsWith(".mapa") }.orEmpty()

    @Synchronized fun usado(): Long = mapas().sumOf(::ocupa)

    private fun borrar(nombre: String) { File(carpeta, "$nombre.datos").delete(); File(carpeta, "$nombre.mapa").delete() }

    private fun hacerSitio(para: Long, salvo: String?) {
        val todos = mapas().sortedBy { it.lastModified() }
        var usado = todos.sumOf(::ocupa)
        val tope = maximo()
        // Restos de una que no llegó a bajar nada
        for (m in todos) m.name.removeSuffix(".mapa").let { n -> if (m.length() == 0L && n != salvo && n !in enUso) borrar(n) }
        for (m in todos) {
            if (usado + para <= tope) return
            val n = m.name.removeSuffix(".mapa")
            if (n == salvo || n in enUso) continue
            usado -= ocupa(m)
            borrar(n)
        }
    }

    // Ya está guardada en otro sitio: aquí sobra (si no está sonando)
    // false = se está usando
    @Synchronized fun quitar(telefono: String, p: PedidoArchivo): Boolean = nombre(telefono, p).let { n -> (n !in enUso).also { if (it) borrar(n) } }

    // Tras bajar el tope
    @Synchronized fun recortar() = hacerSitio(0, null)

    // Las que suenan se quedan
    @Synchronized fun vaciar() { carpeta.listFiles().orEmpty().forEach { f -> if (f.name.substringBeforeLast('.') !in enUso) f.delete() } }
}

// Una canción que se está escuchando: descarga por adelantado y da lo que se le pide. La comparten todos los que la leen a la
// vez (el motor, la letra, el análisis de volumen)
class CancionRemota(
    private val copia: CopiaDeCancion, private val pedido: PedidoArchivo, private val abrirCanal: () -> CanalDatos,
    // ¿Sigue estando ese teléfono? Si no, no se espera
    private val esta: () -> Boolean, private val ventana: Long = VENTANA
) : Closeable {
    private val candado = Object()
    private var lectura = 0L
    private var cerrada = false
    private var fallo: String? = null       // uno que no se arregla esperando
    private var fallosSeguidos = 0
    // Lo último que salió mal, para decirlo
    @Volatile var motivo: String? = null
        private set
    private val hilo = Thread(::descargar, "nepantla-red-descarga").apply { isDaemon = true }

    val tamano: Long get() = copia.tamano
    // No va a llegar aunque se espere: por qué
    val sinArreglo: String? get() = synchronized(candado) { fallo }
    init { if (!copia.completa) hilo.start() }

    // Bloqueante. -1 = se acabó. IOException si pasan `esperaMs` sin que llegue nada
    fun leer(posicion: Long, destino: ByteArray, en: Int, n: Int, esperaMs: Long = ESPERA_LECTURA_MS): Int {
        val limite = System.nanoTime() + esperaMs * 1_000_000
        while (true) {
            synchronized(candado) {
                if (cerrada) throw IOException("Cerrada")
                lectura = posicion
                candado.notifyAll()
            }
            copia.leer(posicion, destino, en, n).let { if (it != 0) return it }
            synchronized(candado) {
                if (copia.tieneTrozo(copia.trozoDe(posicion))) return@synchronized
                fallo?.let { throw IOException(it) }
                if (fallosSeguidos >= 2 && !esta()) throw IOException("El otro teléfono ya no está")
                val falta = (limite - System.nanoTime()) / 1_000_000
                if (falta <= 0) throw IOException("Tardó demasiado")
                candado.wait(minOf(falta, 500))
            }
        }
    }

    private fun descargar() {
        var canal: CanalDatos? = null
        var seguidos = 1
        var anterior = -1
        try {
            while (true) {
                val i = synchronized(candado) {
                    var x: Int
                    while (true) {
                        if (cerrada || copia.completa || fallo != null) return
                        // Desde donde se lee; si de ahí al final está todo, lo que quedó atrás
                        val desde = copia.trozoDe(lectura.coerceIn(0, copia.tamano - 1))
                        x = copia.falta(desde).takeIf { it >= 0 } ?: copia.falta(0)
                        // Bastante adelantada: que no se baje entera una enorme que quizá se salte
                        if (x < desde || x.toLong() * TROZO - lectura < ventana) break
                        candado.wait(1_000)
                    }
                    x
                }
                // Tras un salto, un trozo para contestar pronto; si va seguido, de a más
                seguidos = if (i == anterior) minOf(seguidos * 2, (MAXIMO_RANGO / TROZO).toInt() / 2) else 1
                var hasta = i + 1
                while (hasta < copia.trozos && hasta - i < seguidos && !copia.tieneTrozo(hasta)) hasta++
                try {
                    val c = canal ?: abrirCanal().also { canal = it }
                    bajar(c, i, hasta)
                    anterior = hasta
                    synchronized(candado) { fallosSeguidos = 0 }
                } catch (e: ErrorRemoto) {
                    motivo = e.clave
                    // El archivo ya no es ese, o no hay permiso: esperar no lo arregla
                    synchronized(candado) { if (e.clave == "OCUPADO") fallosSeguidos++ else fallo = e.clave; candado.notifyAll(); if (fallo == null) candado.wait(500) }
                } catch (e: Exception) {
                    motivo = "${e.javaClass.simpleName}: ${e.message}"
                    canal?.let { runCatching { it.close() } }; canal = null
                    synchronized(candado) { fallosSeguidos++; candado.notifyAll(); if (!cerrada) candado.wait((250L shl fallosSeguidos.coerceAtMost(4)).coerceAtMost(3_000)) }
                }
            }
        } catch (e: InterruptedException) {
            // Cerrada
        } finally {
            canal?.let { runCatching { it.close() } }
            copia.guardarMapa()
        }
    }

    private fun bajar(c: CanalDatos, desdeTrozo: Int, hastaTrozo: Int) {
        val desde = desdeTrozo.toLong() * TROZO
        val hasta = minOf(hastaTrozo.toLong() * TROZO, copia.tamano)
        var en = desde
        c.pedir(pedido, desde, hasta) { b ->
            if (en + b.size > hasta) throw ErrorDeProtocolo("Llegó más de lo pedido")
            val antes = en
            copia.escribir(en, b)
            en += b.size
            // Cada trozo vale en cuanto está entero
            for (t in copia.trozoDe(antes)..copia.trozoDe(en - 1)) if (minOf((t + 1L) * TROZO, copia.tamano) <= en) copia.poner(t)
            synchronized(candado) { if (cerrada) throw IOException("Cerrada"); candado.notifyAll() }
        }
        if (en != hasta) throw ErrorDeProtocolo("Llegó menos de lo pedido")
    }

    override fun close() { synchronized(candado) { if (cerrada) return; cerrada = true; candado.notifyAll() } }

    companion object {
        // El motor da por atorada una lectura de 8 s: antes, un error, y el reproductor vuelve a intentar
        const val ESPERA_LECTURA_MS = 6_000L
        const val VENTANA = 48L * 1024 * 1024
    }
}
