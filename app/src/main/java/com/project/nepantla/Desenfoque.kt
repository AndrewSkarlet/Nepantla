package com.project.nepantla

import android.graphics.Bitmap
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ---------- Desenfoque de una miniatura, por software ----------
//
// Tres pasadas de promedio se parecen a un desenfoque gaussiano. En una miniatura de 80 px tarda menos de un milisegundo y
// al estirarla queda como el de la GPU, pero sin repetirse en cada cuadro.

// Radio de cada pasada para que las tres juntas tengan la desviación `sigma`
fun radioDePasada(sigma: Float): Int = ((sqrt(4f * sigma * sigma + 1f) - 1f) / 2f).roundToInt().coerceAtLeast(1)

fun desenfocar(origen: Bitmap, sigma: Float): Bitmap {
    val (w, h) = origen.width to origen.height
    val pixeles = IntArray(w * h).also { origen.getPixels(it, 0, w, 0, 0, w, h) }
    desenfocarPixeles(pixeles, w, h, radioDePasada(sigma))
    return Bitmap.createBitmap(pixeles, w, h, Bitmap.Config.ARGB_8888)
}

// En el mismo arreglo. En las orillas se repite el último pixel: no entran bordes oscuros
fun desenfocarPixeles(p: IntArray, w: Int, h: Int, radio: Int) {
    val aux = IntArray(p.size)
    repeat(3) {
        promediar(p, aux, w, h, 1, w, radio)
        promediar(aux, p, h, w, w, 1, radio)
    }
}

// `n` pixeles por línea, separados `paso`; las líneas, separadas `salto`
private fun promediar(de: IntArray, a: IntArray, n: Int, lineas: Int, paso: Int, salto: Int, radio: Int) {
    val total = radio * 2 + 1
    for (l in 0 until lineas) {
        val base = l * salto
        var r = 0; var g = 0; var b = 0
        fun sumar(i: Int, signo: Int) {
            val c = de[base + i.coerceIn(0, n - 1) * paso]
            r += signo * (c shr 16 and 0xFF); g += signo * (c shr 8 and 0xFF); b += signo * (c and 0xFF)
        }
        for (i in -radio..radio) sumar(i, 1)
        for (i in 0 until n) {
            a[base + i * paso] = (0xFF shl 24) or (r / total shl 16) or (g / total shl 8) or (b / total)
            sumar(i - radio, -1); sumar(i + radio + 1, 1)
        }
    }
}
