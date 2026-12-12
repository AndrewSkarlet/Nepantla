package com.project.nepantla.sonda.acceso

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlin.concurrent.thread

/**
 * Decide el nivel de acceso: root si «su» responde, si no Shizuku si está listo, si no sin permisos.
 * La interfaz observa [cambios] para redibujarse.
 */
object Acceso {
    /** Sube cada vez que cambia algo; la interfaz lo lee para redibujarse. */
    var cambios by mutableIntStateOf(0)
        private set

    val root = AccesoRoot()
    lateinit var shizuku: AccesoShizuku
        private set
    private var iniciado = false

    private fun avisar() {
        cambios++
    }

    fun iniciar(contexto: Context) {
        if (iniciado) return
        iniciado = true
        val app = contexto.applicationContext
        shizuku = AccesoShizuku { avisar() }
        runCatching { shizuku.iniciar(app) }
        // Si el usuario ya concedió root antes, se vuelve a abrir «su» sin preguntar
        if (preferencias(app).getBoolean(CLAVE_ROOT, false) && AccesoRoot.suPresente()) {
            thread(name = "sonda-root", isDaemon = true) {
                root.pedir(5_000)
                avisar()
            }
        }
    }

    fun revisar(contexto: Context) {
        if (!iniciado) return
        runCatching { shizuku.revisar(contexto.applicationContext) }
        avisar()
    }

    val nivel: NivelAcceso
        get() = when {
            root.estado == EstadoRoot.CONCEDIDO -> NivelAcceso.ROOT
            iniciado && shizuku.estado == EstadoShizuku.LISTO -> NivelAcceso.SHIZUKU
            else -> NivelAcceso.SIN_PERMISOS
        }

    /** Niveles detectados (para el informe). */
    val detectados: List<NivelAcceso>
        get() = buildList {
            add(NivelAcceso.SIN_PERMISOS)
            if (iniciado && shizuku.estado == EstadoShizuku.LISTO) add(NivelAcceso.SHIZUKU)
            if (root.estado == EstadoRoot.CONCEDIDO) add(NivelAcceso.ROOT)
        }

    /** Ejecutor para el nivel actual, o null en el nivel 1. */
    val ejecutor: EjecutorShell?
        get() = when (nivel) {
            NivelAcceso.ROOT -> root
            NivelAcceso.SHIZUKU -> shizuku
            NivelAcceso.SIN_PERMISOS -> null
        }

    fun pedirShizuku() {
        if (!iniciado) return
        runCatching { shizuku.pedirPermiso() }
        avisar()
    }

    fun pedirRoot(contexto: Context) {
        val app = contexto.applicationContext
        avisar()
        thread(name = "sonda-root", isDaemon = true) {
            val ok = root.pedir()
            preferencias(app).edit().putBoolean(CLAVE_ROOT, ok).apply()
            avisar()
        }
        avisar()
    }

    private fun preferencias(contexto: Context) =
        contexto.getSharedPreferences("sonda", Context.MODE_PRIVATE)

    private const val CLAVE_ROOT = "root_concedido"
}
