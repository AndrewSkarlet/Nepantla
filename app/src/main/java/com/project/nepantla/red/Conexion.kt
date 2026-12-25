package com.project.nepantla.red

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocket

// ---------- Una conexión ya autorizada ----------
//
// Los dos lados pueden pedir a la vez por la misma conexión; cada respuesta lleva el número de su pedido.
//   {"t":"pedido","n":7,"q":"…","d":{…}}   {"t":"respuesta","n":7,"d":{…}}   {"t":"error","n":7,"e":"CLAVE"}   {"t":"aviso","q":"…","d":{…}}
// Lo que se manda pasa por una fila con su propio hilo: quien llama nunca espera a la red.

// La respuesta fue un error; `clave` es de la lista de docs/PROTOCOLO_RED.md
class ErrorRemoto(val clave: String) : Exception(clave)

interface OyenteConexion {
    // En un hilo cualquiera. Lanzar ErrorRemoto para contestar con un error
    fun alPedir(c: Conexion, que: String, datos: JSONObject): JSONObject = throw ErrorRemoto("DESCONOCIDO")
    // En orden, en el hilo que lee: no se puede esperar una respuesta aquí
    fun alAviso(c: Conexion, que: String, datos: JSONObject)
    fun alCerrar(c: Conexion)
}

class Conexion(
    private val crudo: Socket, private val tls: SSLSocket, val idRemoto: String, val saliente: Boolean,
    private val hilos: Executor, private val oyente: OyenteConexion, private val reloj: () -> Long
) {
    val desdeMs: Long = reloj()
    private val numeros = AtomicInteger()
    private val esperando = ConcurrentHashMap<Int, CompletableFuture<JSONObject>>()
    private val porMandar = LinkedBlockingQueue<ByteArray>(MAXIMO_POR_MANDAR)
    private val bytesPorMandar = AtomicLong()
    private val atendiendo = AtomicInteger()
    private val cerrada = AtomicBoolean()
    private val ultimoRecibido = AtomicLong(desdeMs)
    private val ultimoMandado = AtomicLong(desdeMs)
    val viva: Boolean get() = !cerrada.get()

    // La IP desde la que habla
    val ip: java.net.InetAddress? = crudo.inetAddress
    val local: java.net.InetAddress? = crudo.localAddress

    fun empezar() {
        crudo.soTimeout = 0 // Del silencio se ocupa revisar()
        hilos.execute { runCatching(::leer) }
        hilos.execute { runCatching(::mandar) }
    }

    fun avisar(que: String, datos: JSONObject = JSONObject()) = poner(JSONObject().put("t", "aviso").put("q", que).put("d", datos))

    // Bloqueante. ErrorRemoto si contestó con un error; otra excepción si no contestó
    fun pedir(que: String, datos: JSONObject = JSONObject(), esperaMs: Long = 10_000): JSONObject {
        val n = numeros.incrementAndGet()
        val f = CompletableFuture<JSONObject>()
        esperando[n] = f
        try {
            if (!viva) throw ErrorDeProtocolo("Conexión cerrada")
            poner(JSONObject().put("t", "pedido").put("n", n).put("q", que).put("d", datos))
            return f.get(esperaMs, TimeUnit.MILLISECONDS)
        } catch (e: java.util.concurrent.ExecutionException) {
            throw e.cause ?: e
        } finally {
            esperando.remove(n)
        }
    }

    // De vez en cuando: un teléfono que se fue del Wi-Fi no avisa. Con un latido cada 4 s, 12 s de silencio es que ya no está
    fun revisar() {
        val ahora = reloj()
        if (ahora - ultimoRecibido.get() > SILENCIO_MS) cerrar()
        else if (ahora - ultimoMandado.get() > LATIDO_MS) avisar("latido")
    }

    // Lo que ya estaba en la fila alcanza a salir (un «olvidar»), si la red lo permite
    fun cerrarAlTerminar() { if (!porMandar.offer(FIN)) cerrar() }

    fun cerrar() {
        if (!cerrada.compareAndSet(false, true)) return
        // El de abajo primero: cerrar el de TLS puede esperar a una escritura atascada
        runCatching { crudo.close() }
        runCatching { tls.close() }
        porMandar.clear()
        porMandar.offer(FIN)
        val e = ErrorDeProtocolo("Conexión cerrada")
        esperando.values.forEach { it.completeExceptionally(e) }
        oyente.alCerrar(this)
    }

    private fun poner(m: JSONObject) {
        val bytes = m.toString().toByteArray()
        require(bytes.size <= Tramas.MAXIMO_JSON) { "Mensaje demasiado grande" }
        // Llena: el otro no lee. Se corta en lugar de juntar memoria
        if (!viva) return
        if (bytesPorMandar.addAndGet(bytes.size.toLong()) > MAXIMO_BYTES_POR_MANDAR || !porMandar.offer(bytes)) cerrar()
    }

    private fun mandar() {
        try {
            val salida = tls.outputStream
            while (viva) {
                val b = porMandar.take()
                if (b === FIN) break
                bytesPorMandar.addAndGet(-b.size.toLong())
                Tramas.escribir(salida, Tramas.JSON, b)
                ultimoMandado.set(reloj())
            }
        } catch (e: Exception) {
            // Se cortó: abajo
        }
        cerrar()
    }

    private fun leer() {
        try {
            val entrada = DataInputStream(BufferedInputStream(tls.inputStream, 16 * 1024))
            while (viva) {
                val m = Tramas.leerMensaje(entrada)
                ultimoRecibido.set(reloj())
                atender(m)
            }
        } catch (e: Throwable) {
            // Se cortó, o mandó algo que no se entiende: en los dos casos se cierra
        }
        cerrar()
    }

    private fun atender(m: JSONObject) {
        val datos = m.optJSONObject("d") ?: JSONObject()
        val que = (m.opt("q") as? String).orEmpty()
        val n = m.optInt("n", -1)
        when (m.opt("t")) {
            "aviso" -> if (que != "latido") oyente.alAviso(this, que, datos)
            "respuesta" -> esperando[n]?.complete(datos)
            "error" -> esperando[n]?.completeExceptionally(ErrorRemoto((m.opt("e") as? String).orEmpty().take(40)))
            "pedido" -> {
                fun contestar(r: JSONObject) = poner(r.put("n", n))
                if (atendiendo.incrementAndGet() > MAXIMO_A_LA_VEZ) {
                    atendiendo.decrementAndGet()
                    return contestar(JSONObject().put("t", "error").put("e", "OCUPADO"))
                }
                hilos.execute {
                    try {
                        contestar(JSONObject().put("t", "respuesta").put("d", oyente.alPedir(this, que, datos)))
                    } catch (e: ErrorRemoto) {
                        contestar(JSONObject().put("t", "error").put("e", e.clave))
                    } catch (e: Throwable) {
                        contestar(JSONObject().put("t", "error").put("e", "FALLO"))
                    } finally {
                        atendiendo.decrementAndGet()
                    }
                }
            }
            else -> throw ErrorDeProtocolo("Mensaje de tipo desconocido")
        }
    }

    companion object {
        const val LATIDO_MS = 4_000L
        const val SILENCIO_MS = 12_000L
        private const val MAXIMO_POR_MANDAR = 256
        // Un mensaje puede pesar casi 1 MB: contarlos no basta. La fila de 20 000 canciones ocupa unos 6
        private const val MAXIMO_BYTES_POR_MANDAR = 16L * 1024 * 1024
        private const val MAXIMO_A_LA_VEZ = 16
        private val FIN = ByteArray(0)
    }
}
