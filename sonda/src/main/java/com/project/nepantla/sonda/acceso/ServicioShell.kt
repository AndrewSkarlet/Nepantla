package com.project.nepantla.sonda.acceso

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.annotation.Keep
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * UserService de Shizuku: corre en un proceso aparte con el usuario de Shizuku (shell, o root si
 * Shizuku se inició con root). Se usa en lugar de Shizuku.newProcess, que está obsoleto.
 */
@Keep
class ServicioShell() : IServicioShell.Stub() {

    /** Shizuku 13 pasa un Context cuando puede; no se necesita. */
    @Keep
    @Suppress("UNUSED_PARAMETER")
    constructor(contexto: Context) : this()

    override fun destroy() {
        exitProcess(0)
    }

    override fun ejecutar(comando: String): ParcelFileDescriptor {
        val (lectura, escritura) = ParcelFileDescriptor.createPipe()
        val proceso = ProcessBuilder("sh", "-c", comando).redirectErrorStream(true).start()
        runCatching { proceso.outputStream.close() } // sin entrada
        thread(name = "sonda-shell", isDaemon = true) {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(escritura).use { salida ->
                    proceso.inputStream.use { it.copyTo(salida, 64 * 1024) }
                }
            } catch (_: Exception) {
                // El lector cerró el tubo (tope de tiempo): se termina el proceso
            } finally {
                runCatching { proceso.destroy() }
            }
        }
        return lectura
    }
}
