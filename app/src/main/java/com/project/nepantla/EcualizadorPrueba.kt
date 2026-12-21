package com.project.nepantla

import org.json.JSONArray
import org.json.JSONObject

// ---------- Pantalla temporal del ecualizador (0.13.0, bloque 2; solo pruebas) ----------
//
// Lógica pura de la pantalla temporal del EQ (PantallaEqPrueba.kt): el estado de los controles y el
// perfil v1 que se manda a Core (modo gráfico, 10 bandas). No es el diseño final.

const val BANDAS_EQ_PRUEBA = 10
const val GANANCIA_EQ_PRUEBA_DB = 12f
const val PREAMP_EQ_MIN_DB = -24f
const val PREAMP_EQ_MAX_DB = 12f

// Centros del gráfico de Core (1000 · 2^k Hz), para las etiquetas
val CENTROS_EQ_PRUEBA = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

data class EstadoEqPrueba(
    val activo: Boolean = true,
    val headroomAutomatico: Boolean = true,
    val preampDb: Float = 0f,
    val ganancias: List<Float> = List(BANDAS_EQ_PRUEBA) { 0f }
) {
    // Perfil v1 (motor/ECUALIZADOR.md). Con headroom automático el preamp manual no viaja.
    fun aPerfil(): String = JSONObject().apply {
        put("version", 1)
        put("activo", activo)
        put("modo", "GRAFICO")
        put("preamp", if (headroomAutomatico) JSONObject().put("modo", "AUTOMATICO")
            else JSONObject().put("modo", "MANUAL").put("db", redondearMedio(preampDb).toDouble()))
        put("grafico", JSONObject().put("ganancias_db", JSONArray().apply { ganancias.forEach { put(redondearMedio(it).toDouble()) } }))
    }.toString()

    companion object {
        // Del perfil guardado; si no es un gráfico de 10 bandas (u otro formato), los valores de partida
        fun desdePerfil(perfil: String): EstadoEqPrueba {
            val j = runCatching { JSONObject(perfil) }.getOrNull() ?: return EstadoEqPrueba()
            val g = j.optJSONObject("grafico")?.optJSONArray("ganancias_db")
            val ganancias = if (j.optString("modo") == "GRAFICO" && g != null && g.length() == BANDAS_EQ_PRUEBA)
                List(BANDAS_EQ_PRUEBA) { g.optDouble(it, 0.0).toFloat().coerceIn(-GANANCIA_EQ_PRUEBA_DB, GANANCIA_EQ_PRUEBA_DB) }
            else List(BANDAS_EQ_PRUEBA) { 0f }
            val preamp = j.optJSONObject("preamp")
            val manual = preamp?.optString("modo") == "MANUAL"
            return EstadoEqPrueba(
                activo = j.optBoolean("activo", true),
                headroomAutomatico = !manual,
                preampDb = if (manual) preamp!!.optDouble("db", 0.0).toFloat().coerceIn(PREAMP_EQ_MIN_DB, PREAMP_EQ_MAX_DB) else 0f,
                ganancias = ganancias
            )
        }

        // Pasos de 0.5 dB (los deslizadores no mandan 3.1416 dB)
        fun redondearMedio(x: Float): Float = Math.round(x * 2f) / 2f
    }
}

// «−6.00 dB» con el signo tipográfico
fun textoDbEq(x: Double?): String =
    x?.let { String.format(java.util.Locale.US, "%+.2f dB", it).replace('-', '−') } ?: "—"
