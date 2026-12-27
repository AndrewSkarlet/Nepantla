package com.project.nepantla

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// ---------- Lo que se elige de los visualizadores ----------
//
// Pedido de Andrew, 27 de diciembre de 2026, después de verlos en su teléfono.

// Qué parte de la música mueve la imagen y las partículas
enum class FuenteVisual(val titulo: String, val ayuda: String) {
    GRAVES("Graves", "Con el bombo y el bajo."),
    VOZ("Voz", "Con los tonos donde suele estar la voz. Es aproximado: ahí también suenan guitarras y teclados."),
    GENERAL("General", "Con todo lo que suena.")
}

enum class TipoParticula(val titulo: String) { NINGUNA("Ninguna"), FUEGO("Fuego"), CHISPAS("Chispas"), LLUVIA("Lluvia"), ARENA("Arena"), NIEVE("Nieve") }

val RETRASOS_VISUALES = 0..400

object AjustesVisual {
    const val CLAVE_FUENTE = "visual_fuente"
    const val CLAVE_PARTICULAS = "visual_particulas"
    const val CLAVE_LETRA = "visual_letra"
    const val CLAVE_VU = "visual_vu"
    const val CLAVE_RETRASO = "visual_retraso"
    const val CLAVE_SIEMPRE = "visual_siempre"
    const val CLAVE_ULTIMO = "visual_ultimo"

    var fuente by mutableStateOf(FuenteVisual.GRAVES)
        private set
    var particulas by mutableStateOf(TipoParticula.NINGUNA)
        private set
    var letra by mutableStateOf(true)
        private set
    var vu by mutableStateOf(true)
        private set
    // Lo que se espera antes de dibujar. Core ya descuenta lo que dice Android, pero unos audífonos o un DAC pueden tardar más y no decirlo
    var retrasoMs by mutableIntStateOf(0)
        private set

    // Se ve también en el reproductor, detrás de los controles
    var siempre by mutableStateOf(false)
        private set
    private var ultimo by mutableStateOf<String?>(null)
    // El último que se vio. null = no hay ninguno encendido
    val elegido: Visualizador? get() = Extensiones.visualizadores.let { v -> v.firstOrNull { it.clave == ultimo } ?: v.firstOrNull() }

    private var prefs: SharedPreferences? = null

    fun iniciar(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("nepantla_ajustes", Context.MODE_PRIVATE)
        prefs = p
        fuente = FuenteVisual.entries.firstOrNull { it.name == p.getString(CLAVE_FUENTE, null) } ?: FuenteVisual.GRAVES
        particulas = TipoParticula.entries.firstOrNull { it.name == p.getString(CLAVE_PARTICULAS, null) } ?: TipoParticula.NINGUNA
        letra = p.getBoolean(CLAVE_LETRA, true)
        vu = p.getBoolean(CLAVE_VU, true)
        siempre = p.getBoolean(CLAVE_SIEMPRE, false)
        ultimo = p.getString(CLAVE_ULTIMO, null)
        retrasoMs = p.getInt(CLAVE_RETRASO, 0).coerceIn(RETRASOS_VISUALES)
    }

    fun cambiarFuente(f: FuenteVisual) { fuente = f; prefs?.edit()?.putString(CLAVE_FUENTE, f.name)?.apply() }
    fun cambiarParticulas(t: TipoParticula) { particulas = t; prefs?.edit()?.putString(CLAVE_PARTICULAS, t.name)?.apply() }
    fun cambiarLetra(si: Boolean) { letra = si; prefs?.edit()?.putBoolean(CLAVE_LETRA, si)?.apply() }
    fun cambiarVu(si: Boolean) { vu = si; prefs?.edit()?.putBoolean(CLAVE_VU, si)?.apply() }
    fun cambiarSiempre(si: Boolean) { siempre = si; prefs?.edit()?.putBoolean(CLAVE_SIEMPRE, si)?.apply() }
    fun elegir(v: Visualizador) { if (v.clave != ultimo) { ultimo = v.clave; prefs?.edit()?.putString(CLAVE_ULTIMO, v.clave)?.apply() } }
    fun cambiarRetraso(ms: Int) { retrasoMs = ms.coerceIn(RETRASOS_VISUALES); prefs?.edit()?.putInt(CLAVE_RETRASO, retrasoMs)?.apply() }
}
