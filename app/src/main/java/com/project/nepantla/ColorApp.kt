package com.project.nepantla

import android.content.Context
import android.os.Build
import androidx.compose.ui.graphics.Color

// ---------- De dónde salen los colores y con qué intensidad (Interfaz 1.2.0 #15) ----------

// Solo estas tres (Andrew, 27 dic 2026). La primera es la de fábrica
enum class ColorApp(val titulo: String, val ayuda: String) {
    CLASICO("Clásico", "El de siempre: un color de la portada, ajustado para que todo se lea bien."),
    VIBRANTE("Vibrante", "Los colores de la portada con el método de Material You: más llamativos."),
    SISTEMA("Sistema", "Los colores de tu teléfono, que salen de tu fondo de pantalla.")
}

enum class IntensidadColor(val titulo: String) { SUAVE("Suave"), FIEL("Fiel"), VIVO("Vivo") }

// Los colores del fondo de pantalla existen desde Android 12
fun coloresNoDisponibles(sdk: Int): Set<Int> = if (sdk >= 31) emptySet() else setOf(ColorApp.SISTEMA.ordinal)

// Clásico: cuánta saturación llevan los acentos. «Fiel» es como ha sido siempre
internal fun saturacionClasica(s: Float, intensidad: IntensidadColor): Float = when (intensidad) {
    IntensidadColor.SUAVE -> (s * 0.55f).coerceIn(0.20f, 0.45f)
    IntensidadColor.FIEL -> s.coerceIn(0.35f, 0.85f) // Evita colores muy grises o muy chillones
    IntensidadColor.VIVO -> (s * 1.3f).coerceIn(0.65f, 1f)
}

val AMBAR_NEPANTLA = Color(0xFFFFB951)

fun semillaDelSistema(context: Context): Color? = if (Build.VERSION.SDK_INT >= 31) Color(context.getColor(android.R.color.system_accent1_500)) else null
