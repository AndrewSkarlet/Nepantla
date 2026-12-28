package com.project.nepantla

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics

// ---------- El ajolote, la mascota ----------
//
// Dibujos de pixeles de docs/diseno: cada capa es un trazo SVG de rectángulos y su color.

class CapaPixel(val trazo: String, val color: Color, val x: Float = 0f)

// `x0`, `y0`: dónde empieza el dibujo (los sombreros y las sombrillas quedan por encima de 0)
class DibujoPixel(val ancho: Int, val alto: Int, val descripcion: String, val capas: List<CapaPixel>, val x0: Int = 0, val y0: Int = 0)

private val ROSA = Color(0xFFED93B0)
private val BRANQUIAS = Color(0xFFD4537E) // Las manos
internal const val COLOR_TALLOS = 0xFFB83B6A
internal const val COLOR_FLECO = 0xFFF0719C
private val OJOS = Color(0xFF2B2B2B)
private val CLARO = Color(0xFFF0E0CF)
private val PANTALLA = Color(0xFF52422A)
private val AMBAR = Color(0xFFFFB951)

internal const val CUERPO = "M3 1h8v1h1v4h-1v1h-1v1h-2v-1h-2v1h-2v-1h-1v-1h-1v-4h1z"
// Tres ramas de cada lado, a medio pixel: un tallo oscuro y su fleco claro. Izquierda y derecha van aparte para que el
// modo fiesta las mueva
internal const val TALLOS_IZQUIERDA =
    "M0.5 -0.5h1v0.5h-1zM1 0h1.5v0.5h-1.5zM1.5 0.5h1.5v0.5h-1.5zM2 1h1v0.5h-1zM-0.5 1.5h1.5v0.5h-1.5zM2 1.5h1v0.5h-1zM0 2h3v0.5h-3zM1.5 2.5h1.5v0.5h-1.5zM2 3h1v0.5h-1zM1 3.5h2v0.5h-2zM0 4h2.5v0.5h-2.5zM-0.5 4.5h1v0.5h-1z"
internal const val TALLOS_DERECHA =
    "M12.5 -0.5h1v0.5h-1zM11.5 0h1.5v0.5h-1.5zM11 0.5h1.5v0.5h-1.5zM11 1h1v0.5h-1zM13 1.5h1.5v0.5h-1.5zM11 1.5h1v0.5h-1zM11 2h3v0.5h-3zM11 2.5h1.5v0.5h-1.5zM11 3h1v0.5h-1zM11 3.5h2v0.5h-2zM11.5 4h2.5v0.5h-2.5zM13.5 4.5h1v0.5h-1z"
internal const val FLECO_IZQUIERDA =
    "M0 -1h1v0.5h-1zM0 -0.5h0.5v0.5h-0.5zM0.5 0h0.5v0.5h-0.5zM-1 0.5h0.5v0.5h-0.5zM1 0.5h0.5v0.5h-0.5zM-1 1h1v0.5h-1zM1.5 1h0.5v0.5h-0.5zM-1 1.5h0.5v0.5h-0.5zM-0.5 2h0.5v0.5h-0.5zM0 2.5h0.5v0.5h-0.5zM1 2.5h0.5v0.5h-0.5zM0.5 3.5h0.5v0.5h-0.5zM-0.5 4h0.5v0.5h-0.5zM-1 4.5h0.5v0.5h-0.5zM0.5 4.5h1v0.5h-1zM-1 5h1v0.5h-1z"
internal const val FLECO_DERECHA =
    "M13 -1h1v0.5h-1zM13.5 -0.5h0.5v0.5h-0.5zM13 0h0.5v0.5h-0.5zM14.5 0.5h0.5v0.5h-0.5zM12.5 0.5h0.5v0.5h-0.5zM14 1h1v0.5h-1zM12 1h0.5v0.5h-0.5zM14.5 1.5h0.5v0.5h-0.5zM14 2h0.5v0.5h-0.5zM13.5 2.5h0.5v0.5h-0.5zM12.5 2.5h0.5v0.5h-0.5zM13 3.5h0.5v0.5h-0.5zM14 4h0.5v0.5h-0.5zM14.5 4.5h0.5v0.5h-0.5zM12.5 4.5h1v0.5h-1zM14 5h1v0.5h-1z"
internal const val CARA = "M4 3h1v2h-1zM9 3h1v2h-1zM6 5h2v1h-2z"

// Las branquias salen de detrás de la cabeza: van antes que el cuerpo. Ocupan un pixel más de cada lado y uno arriba
private fun ajolote(x: Float = 0f, cara: String = CARA) = listOf(
    CapaPixel(TALLOS_IZQUIERDA + TALLOS_DERECHA, Color(COLOR_TALLOS), x), CapaPixel(FLECO_IZQUIERDA + FLECO_DERECHA, Color(COLOR_FLECO), x),
    CapaPixel(CUERPO, ROSA, x), CapaPixel(cara, OJOS, x)
)

// El teléfono que lleva el de la izquierda, con sus manos, y la señal
private val TELEFONO_EN_MANO = listOf(
    CapaPixel("M12 4h4v6h-4z", CLARO), CapaPixel("M12.5 4.5h3v4.5h-3z", PANTALLA),
    CapaPixel("M12 7h1v1h-1zM16 7h1v1h-1z", BRANQUIAS), CapaPixel("M18 5h1v1h-1zM20 5h1v1h-1z", AMBAR)
)

val AJOLOTES_COMPARTEN = DibujoPixel(
    42, 11, "Dos ajolotes con teléfonos en la mano",
    ajolote() + TELEFONO_EN_MANO + ajolote(26f) + listOf(
        CapaPixel("M24 4h4v6h-4z", CLARO), CapaPixel("M24.5 4.5h3v4.5h-3z", PANTALLA), CapaPixel("M23 7h1v1h-1zM28 7h1v1h-1z", BRANQUIAS)
    ), x0 = -1, y0 = -1
)

val AJOLOTE_CONTROLA = DibujoPixel(
    42, 11, "Un ajolote controla la música de otro teléfono",
    ajolote() + TELEFONO_EN_MANO + listOf(
        CapaPixel("M26 0h9v10h-9z", CLARO), CapaPixel("M27 1h7v7h-7z", Color(0xFF2B241C)),
        CapaPixel("M29 2h1v5h-1zM30 2.8h1v3.4h-1zM31 3.6h1v1.8h-1z", AMBAR), CapaPixel("M30 8.7h1v.8h-1z", PANTALLA)
    ), x0 = -1, y0 = -1
)

internal const val CARA_FELIZ = "M4 3h1v1h-1zM3 4h1v1h-1zM5 4h1v1h-1zM9 3h1v1h-1zM8 4h1v1h-1zM10 4h1v1h-1zM6 5h2v2h-2z"
internal const val CARA_DORMIDA = "M3 4h2v1h-2zM9 4h2v1h-2zM6 5h1v1h-1z"
internal const val CARA_SORPRENDIDA = "M3 2h2v2h-2zM9 2h2v2h-2zM6 5h2v2h-2z"

val AJOLOTE = DibujoPixel(16, 9, "Ajolote de Nepantla", ajolote(), x0 = -1, y0 = -1)
val AJOLOTE_FELIZ = DibujoPixel(16, 9, "Ajolote feliz", ajolote(cara = CARA_FELIZ), x0 = -1, y0 = -1)
val AJOLOTE_DORMIDO = DibujoPixel(16, 9, "Ajolote dormido", ajolote(cara = CARA_DORMIDA), x0 = -1, y0 = -1)
val AJOLOTE_SORPRENDIDO = DibujoPixel(16, 9, "Ajolote sorprendido", ajolote(cara = CARA_SORPRENDIDA), x0 = -1, y0 = -1)

val AJOLOTE_TRABAJA = DibujoPixel(
    22, 13, "Ajolote trabajando con casco y una caja",
    ajolote() + listOf(
        CapaPixel("M5 -2h4v1h1v1h1v1h1v1h-10v-1h1v-1h1v-1h1z", Color(0xFFFFC83D)), CapaPixel("M6 -2h2v3h-2z", Color(0xFFFFE08A)),
        CapaPixel("M14 4h5v5h-5z", Color(0xFFB98550)), CapaPixel("M16 4h1v5h-1z", Color(0xFFE8C48F)), CapaPixel("M12 6h2v1h-2z", ROSA)
    ), x0 = -2, y0 = -3
)

val AJOLOTE_DE_VACACIONES = DibujoPixel(
    24, 16, "Ajolote de vacaciones, con lentes y sombrilla",
    listOf(
        CapaPixel("M19 0h2v1h1v2h-1v1h-2v-1h-1v-2h1z", Color(0xFFFFC83D)), CapaPixel("M-2 8h24v1h-24z", Color(0xFFD9B77A)),
        CapaPixel("M16 -3h1v11h-1z", Color(0xFFC9AB80)), CapaPixel("M5 -6h8v1h3v1h2v1h1v1h-20v-1h1v-1h2v-1h3z", Color(0xFFFF7A59)),
        CapaPixel("M7 -6h4v1h1v3h-6v-3h1z", Color(0xFFFFF1DC)), *ajolote().dropLast(1).toTypedArray(),
        CapaPixel("M3 3h3v2h-3zM8 3h3v2h-3zM6 3h2v1h-2zM2 3h1v1h-1zM11 3h1v1h-1z", Color(0xFF15151A)),
        CapaPixel("M3 3h1v1h-1zM8 3h1v1h-1z", Color(0xFF9FD8FF)), CapaPixel("M5 6h4v1h-4z", OJOS)
    ), x0 = -2, y0 = -7
)

val AJOLOTE_DETECTIVE = DibujoPixel(
    30, 13, "Ajolote detective examinando un cuadro con una lupa",
    ajolote() + listOf(
        CapaPixel("M5 -2h4v1h1v1h1v2h-8v-2h1v-1h1z", Color(0xFF8A5A34)), CapaPixel("M2 1h10v1h-10z", Color(0xFF6B4226)),
        CapaPixel("M6 -2h1v3h-1zM9 -1h1v1h-1zM4 0h1v1h-1z", Color(0xFFB98550)), CapaPixel("M7 -3h1v1h-1z", Color(0xFF6B4226)),
        CapaPixel("M20 -1h9v9h-9z", Color(0xFFC99A3F)), CapaPixel("M21 0h7v7h-7z", CLARO),
        CapaPixel("M25 1h1v4h-1zM26 1h1v1h-1zM23 4h2v2h-2z", OJOS), CapaPixel("M22 8h1v1h-1zM26 8h1v1h-1z", Color(0xFF8A5A34)),
        CapaPixel("M16 1h3v1h-3zM15 2h1v3h-1zM19 2h1v3h-1zM16 5h3v1h-3z", Color(0xFFFFC83D)), CapaPixel("M16 2h3v3h-3z", Color(0xFFBFE3FF)),
        CapaPixel("M15 5h1v1h-1zM14 6h1v1h-1z", Color(0xFFB98550)), CapaPixel("M13 6h1v2h-1zM12 7h1v1h-1z", BRANQUIAS)
    ), x0 = -1, y0 = -3
)

val AJOLOTE_MEXICANO = DibujoPixel(
    22, 11, "Ajolote con sombrero y banderita de México",
    ajolote() + listOf(
        CapaPixel("M5 -2h4v2h-4z", Color(0xFFD9A441)), CapaPixel("M5 -0.6h4v0.6h-4z", Color(0xFF8A4B2A)),
        CapaPixel("M1 0h12v1h-12zM0 -1h1v1h-1zM13 -1h1v1h-1z", Color(0xFFF2C35B)), CapaPixel("M15 -1h0.6v9h-0.6z", Color(0xFFB98550)),
        CapaPixel("M15.6 -1h1.8v4h-1.8z", Color(0xFF0B7A4B)), CapaPixel("M17.4 -1h1.8v4h-1.8z", Color(0xFFF5F1E8)),
        CapaPixel("M19.2 -1h1.8v4h-1.8z", Color(0xFFC8313A)), CapaPixel("M14 4h1.6v1h-1.6z", ROSA)
    ), x0 = -1, y0 = -3
)

val AJOLOTE_CON_CORAZON = DibujoPixel(
    21, 12, "Ajolote con un corazón",
    ajolote() + CapaPixel("M14 -4h1v1h-1zM16 -4h1v1h-1zM13 -3h5v1h-5zM14 -2h3v1h-3zM15 -1h1v1h-1z", Color(0xFFFF6B7A), 1f), x0 = -1, y0 = -4
)

@Composable
fun Dibujo(dibujo: DibujoPixel, modifier: Modifier = Modifier) {
    val trazos = remember(dibujo) { trazosDe(dibujo) }
    Canvas(modifier.aspectRatio(dibujo.ancho.toFloat() / dibujo.alto).semantics { contentDescription = dibujo.descripcion; role = Role.Image }) {
        dibujoPixel(dibujo, trazos, size.width)
    }
}

internal fun trazosDe(dibujo: DibujoPixel) = dibujo.capas.map { PathParser().parsePathString(it.trazo).toPath() to it }

internal fun DrawScope.dibujoPixel(dibujo: DibujoPixel, trazos: List<Pair<Path, CapaPixel>>, ancho: Float) = scale(ancho / dibujo.ancho, Offset.Zero) {
    trazos.forEach { (trazo, capa) -> translate(capa.x - dibujo.x0, -dibujo.y0.toFloat()) { drawPath(trazo, capa.color) } }
}
