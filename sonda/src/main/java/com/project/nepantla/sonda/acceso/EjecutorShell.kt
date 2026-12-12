package com.project.nepantla.sonda.acceso

import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.concurrent.thread

/** Nivel de acceso con el que corre la Sonda. El informe indica cuál se usó. */
enum class NivelAcceso(val numero: Int, val clave: String, val nombre: String) {
    SIN_PERMISOS(1, "sin_permisos", "Sin permisos"),
    SHIZUKU(2, "shizuku", "Shizuku"),
    ROOT(3, "root", "Root"),
}

/** Resultado de un comando: la salida (stdout y stderr), cuánto tardó y si terminó antes del tope. */
data class ResultadoComando(
    val salida: String,
    val ms: Long,
    val completo: Boolean,
    val error: String? = null,
)

/** Corre comandos como shell (Shizuku) o root (su). Las llamadas bloquean: usar fuera del hilo principal. */
interface EjecutorShell {
    val nivel: NivelAcceso
    fun ejecutar(comando: String, topeMs: Long): ResultadoComando
}

/**
 * Lee todo un flujo con un tope de tiempo. Si se acaba el tiempo, devuelve lo leído hasta entonces
 * y cierra el flujo (el hilo lector termina solo cuando el proceso del otro lado cierra).
 */
internal fun leerConTope(entrada: InputStream, topeMs: Long): Pair<String, Boolean> {
    val bufer = ByteArrayOutputStream(256 * 1024)
    val lector = thread(name = "sonda-lector", isDaemon = true) {
        val trozo = ByteArray(64 * 1024)
        try {
            while (true) {
                val n = entrada.read(trozo)
                if (n < 0) break
                synchronized(bufer) { bufer.write(trozo, 0, n) }
            }
        } catch (_: Exception) {
        }
    }
    lector.join(topeMs.coerceAtLeast(1))
    val completo = !lector.isAlive
    if (!completo) runCatching { entrada.close() }
    val texto = synchronized(bufer) { bufer.toString(Charsets.UTF_8.name()) }
    return texto to completo
}
