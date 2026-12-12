package com.project.nepantla.sonda.acceso

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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

    /**
     * Nivel elegido a mano en Inicio (null = automático). Sirve, por ejemplo, para probar Shizuku
     * en un teléfono que también tiene root. Si el nivel forzado deja de estar disponible, se usa el automático.
     */
    var forzado by mutableStateOf<NivelAcceso?>(null)

    /** Nivel que se usaría sin forzar: root si «su» responde, si no Shizuku, si no sin permisos. */
    val nivelAutomatico: NivelAcceso
        get() = when {
            root.estado == EstadoRoot.CONCEDIDO -> NivelAcceso.ROOT
            iniciado && shizuku.estado == EstadoShizuku.LISTO -> NivelAcceso.SHIZUKU
            else -> NivelAcceso.SIN_PERMISOS
        }

    fun disponible(n: NivelAcceso): Boolean = when (n) {
        NivelAcceso.SIN_PERMISOS -> true
        NivelAcceso.SHIZUKU -> iniciado && shizuku.estado == EstadoShizuku.LISTO
        NivelAcceso.ROOT -> root.estado == EstadoRoot.CONCEDIDO
    }

    /** Nivel con que corre la sonda: el forzado si está disponible, si no el automático. */
    val nivel: NivelAcceso
        get() = forzado?.takeIf { disponible(it) } ?: nivelAutomatico

    /** true si el nivel actual es uno forzado a mano. */
    val esForzado: Boolean get() = forzado != null && forzado == nivel

    /** uid con que corre Shizuku (2000 = shell por adb, 0 = iniciado con root), o null. */
    val uidShizuku: Int?
        get() = if (iniciado && shizuku.estado == EstadoShizuku.LISTO) shizuku.uid.takeIf { it >= 0 } else null

    /** Niveles detectados (para el informe). */
    val detectados: List<NivelAcceso>
        get() = NivelAcceso.entries.filter { disponible(it) }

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
