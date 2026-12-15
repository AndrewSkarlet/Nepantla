package com.project.nepantla

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb

// ---------- Canciones sin portada ----------
//
// Su «portada» es un cuadro de color con la inicial. El color depende solo de la
// inicial: la misma canción se ve igual en las listas, el mini reproductor y el
// reproductor, donde además tiñe el fondo y los controles como cualquier portada.

private val COLORES_SIN_PORTADA = listOf(
    Color(0xFF8E3B46), Color(0xFF9A5B22), Color(0xFF6E6A1F), Color(0xFF2F6B3F),
    Color(0xFF1F6A6E), Color(0xFF2F5A8F), Color(0xFF574A96), Color(0xFF86407A)
)

fun inicialSinPortada(texto: String): String = texto.trim().firstOrNull()?.uppercase() ?: "♪"

fun colorSinPortada(texto: String): Color =
    COLORES_SIN_PORTADA[Math.floorMod(inicialSinPortada(texto).hashCode(), COLORES_SIN_PORTADA.size)]

// El cuadro como imagen, para pintarlo con los mismos efectos que una portada
fun imagenSinPortada(texto: String, lado: Int = 1024): ImageBitmap {
    val mapa = Bitmap.createBitmap(lado, lado, Bitmap.Config.ARGB_8888)
    val lienzo = Canvas(mapa)
    lienzo.drawColor(colorSinPortada(texto).toArgb())
    val pincel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        alpha = 235
        textAlign = Paint.Align.CENTER
        textSize = lado * 0.42f
        typeface = Typeface.DEFAULT_BOLD
    }
    val letra = pincel.fontMetrics
    lienzo.drawText(inicialSinPortada(texto), lado / 2f, lado / 2f - (letra.ascent + letra.descent) / 2f, pincel)
    return mapa.asImageBitmap()
}
