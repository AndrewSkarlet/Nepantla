package com.project.nepantla.sonda.acceso

import java.io.File
import java.io.OutputStream
import java.util.UUID
import kotlin.concurrent.thread

/** Estado del acceso root. */
enum class EstadoRoot(val texto: String) {
    NO_ENCONTRADO("No se encontró «su»"),
    PRESENTE("«su» presente, sin pedir"),
    PIDIENDO("Esperando respuesta de «su»…"),
    CONCEDIDO("Concedido"),
    DENEGADO("Denegado o sin respuesta"),
}

/**
 * Nivel 3: root. Mantiene un solo proceso «su» abierto y le manda los comandos por la entrada,
 * así el gestor de root no muestra un aviso por cada dumpsys. Si un comando pasa su tope, el
 * proceso se cierra y se abre otro en la siguiente llamada.
 */
class AccesoRoot : EjecutorShell {
    override val nivel = NivelAcceso.ROOT

    @Volatile var estado: EstadoRoot = if (suPresente()) EstadoRoot.PRESENTE else EstadoRoot.NO_ENCONTRADO
        private set

    private val candado = Any()
    private var proceso: Process? = null
    private var entrada: OutputStream? = null
    // Lo que el proceso va escribiendo; lo llena un hilo lector
    private val bufer = Bufer()

    /** Pide root: abre «su» y comprueba que responde como uid 0. Bloquea mientras el usuario decide. */
    fun pedir(topeMs: Long = 20_000): Boolean {
        estado = EstadoRoot.PIDIENDO
        val r = synchronized(candado) {
            cerrarProceso()
            ejecutarSinCandado("id", topeMs)
        }
        estado = if (r.completo && r.salida.contains("uid=0")) EstadoRoot.CONCEDIDO else {
            synchronized(candado) { cerrarProceso() }
            if (suPresente()) EstadoRoot.DENEGADO else EstadoRoot.NO_ENCONTRADO
        }
        return estado == EstadoRoot.CONCEDIDO
    }

    override fun ejecutar(comando: String, topeMs: Long): ResultadoComando = synchronized(candado) {
        ejecutarSinCandado(comando, topeMs)
    }

    private fun ejecutarSinCandado(comando: String, topeMs: Long): ResultadoComando {
        val inicio = System.nanoTime()
        fun ms() = (System.nanoTime() - inicio) / 1_000_000
        try {
            if (proceso?.isAlive != true) abrirProceso()
            val marca = "__SONDA_FIN_${UUID.randomUUID().toString().replace("-", "")}__"
            bufer.limpiar()
            val linea = "( $comando ) </dev/null 2>&1; echo; echo $marca\n"
            entrada!!.apply { write(linea.toByteArray()); flush() }
            val texto = bufer.esperarMarca(marca.toByteArray(), topeMs)
            if (texto == null) {
                // Pasó el tope: lo parcial se devuelve y el proceso se descarta
                val parcial = bufer.texto()
                cerrarProceso()
                return ResultadoComando(parcial, ms(), false, if (bufer.cerrado) "«su» terminó" else null)
            }
            // Quita el salto de línea que agrega el "echo" antes de la marca
            return ResultadoComando(texto.removeSuffix("\n"), ms(), true)
        } catch (e: Exception) {
            cerrarProceso()
            return ResultadoComando("", ms(), false, e.toString())
        }
    }

    private fun abrirProceso() {
        val p = ProcessBuilder("su").redirectErrorStream(true).start()
        proceso = p
        entrada = p.outputStream
        bufer.reiniciar()
        val propio = bufer
        thread(name = "sonda-su", isDaemon = true) {
            val trozo = ByteArray(64 * 1024)
            try {
                p.inputStream.use { flujo ->
                    while (true) {
                        val n = flujo.read(trozo)
                        if (n < 0) break
                        propio.agregar(trozo, n)
                    }
                }
            } catch (_: Exception) {
            } finally {
                propio.marcarCerrado()
            }
        }
    }

    private fun cerrarProceso() {
        runCatching { entrada?.close() }
        runCatching { proceso?.destroy() }
        proceso = null
        entrada = null
    }

    fun cerrar() = synchronized(candado) { cerrarProceso() }

    /** Bytes acumulados del proceso, con espera hasta que aparece una marca. */
    private class Bufer {
        private val candado = Object()
        private var datos = ByteArray(256 * 1024)
        private var largo = 0
        @Volatile var cerrado = false
            private set

        fun reiniciar() = synchronized(candado) { largo = 0; cerrado = false }
        fun limpiar() = synchronized(candado) { largo = 0 }
        fun marcarCerrado() = synchronized(candado) { cerrado = true; candado.notifyAll() }
        fun texto(): String = synchronized(candado) { String(datos, 0, largo, Charsets.UTF_8) }

        fun agregar(trozo: ByteArray, n: Int) = synchronized(candado) {
            if (largo + n > datos.size) datos = datos.copyOf(maxOf(datos.size * 2, largo + n))
            System.arraycopy(trozo, 0, datos, largo, n)
            largo += n
            candado.notifyAll()
        }

        /** Espera la marca; devuelve el texto anterior a ella, o null si se acabó el tiempo. */
        fun esperarMarca(marca: ByteArray, topeMs: Long): String? {
            synchronized(candado) {
                val limite = System.currentTimeMillis() + topeMs
                var desde = 0
                var resta = topeMs
                do {
                    val i = buscar(marca, desde)
                    if (i >= 0) return String(datos, 0, i, Charsets.UTF_8)
                    desde = maxOf(0, largo - marca.size + 1)
                    if (cerrado) return null
                    candado.wait(resta.coerceAtLeast(1))
                    resta = limite - System.currentTimeMillis()
                } while (resta > 0)
                val i = buscar(marca, desde)
                return if (i >= 0) String(datos, 0, i, Charsets.UTF_8) else null
            }
        }

        private fun buscar(marca: ByteArray, desde: Int): Int {
            var i = desde
            while (i + marca.size <= largo) {
                var j = 0
                while (j < marca.size && datos[i + j] == marca[j]) j++
                if (j == marca.size) return i
                i++
            }
            return -1
        }
    }

    companion object {
        private val RUTAS_SU = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/product/bin/su",
            "/debug_ramdisk/su", "/su/bin/su", "/system/sbin/su", "/vendor/bin/su",
        )

        /** ¿Hay un «su» a la vista? (No lo ejecuta: eso puede mostrar el aviso del gestor de root.) */
        fun suPresente(): Boolean {
            val enRuta = (System.getenv("PATH") ?: "").split(':').map { "$it/su" }
            return (RUTAS_SU + enRuta).any { runCatching { File(it).exists() }.getOrDefault(false) }
        }
    }
}
