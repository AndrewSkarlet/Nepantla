package com.project.nepantla

import android.content.Context
import android.os.Build
import androidx.compose.ui.graphics.Color

// ---------- De dónde salen los colores y con qué intensidad (Interfaz 1.2.0 #15) ----------

enum class OrigenColor(val titulo: String, val ayuda: String) {
    PORTADA("Portada", "Nepantla Adaptativo: toma el color de la portada."),
    SISTEMA("Sistema", "Usa los colores de tu fondo de pantalla."),
    NEPANTLA("Nepantla", "El ámbar de Nepantla, siempre igual.")
}

// Los tres del diseño son tres de los estilos que ya había; los demás siguen en «Estilo de color»
enum class IntensidadColor(val titulo: String, val estilo: EstiloColor) {
    SUAVE("Suave", EstiloColor.TONAL), FIEL("Fiel", EstiloColor.FIEL), VIVO("Vivo", EstiloColor.VIBRANTE)
}

// -1: un estilo que no es ninguna de las tres
fun indiceIntensidad(estilo: EstiloColor): Int = IntensidadColor.entries.indexOfFirst { it.estilo == estilo }

// Los colores del fondo de pantalla existen desde Android 12
fun origenesNoDisponibles(sdk: Int): Set<Int> = if (sdk >= 31) emptySet() else setOf(OrigenColor.SISTEMA.ordinal)

val AMBAR_NEPANTLA = Color(0xFFFFB951)

// El color fijo del que sale todo el esquema; null: el de cada portada (o, sin Android 12, el del tema)
fun semillaFija(context: Context, origen: OrigenColor): Color? = when (origen) {
    OrigenColor.PORTADA -> null
    OrigenColor.SISTEMA -> if (Build.VERSION.SDK_INT >= 31) Color(context.getColor(android.R.color.system_accent1_500)) else null
    OrigenColor.NEPANTLA -> AMBAR_NEPANTLA
}
