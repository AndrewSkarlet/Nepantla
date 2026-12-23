package com.project.nepantla

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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

class DibujoPixel(val ancho: Int, val alto: Int, val descripcion: String, val capas: List<CapaPixel>)

private val ROSA = Color(0xFFED93B0)
private val BRANQUIAS = Color(0xFFD4537E)
private val OJOS = Color(0xFF2B2B2B)
private val CLARO = Color(0xFFF0E0CF)
private val PANTALLA = Color(0xFF52422A)
private val AMBAR = Color(0xFFFFB951)

private const val CUERPO = "M3 1h8v1h1v4h-1v1h-1v1h-2v-1h-2v1h-2v-1h-1v-1h-1v-4h1z"
private const val PLUMAS = "M1 0h1v1h-1zM12 0h1v1h-1zM0 1h1v1h-1zM2 1h1v1h-1zM11 1h1v1h-1zM13 1h1v1h-1zM1 2h1v1h-1zM12 2h1v1h-1zM0 3h1v1h-1zM13 3h1v1h-1z"
private const val CARA = "M4 3h1v2h-1zM9 3h1v2h-1zM6 5h2v1h-2z"

private fun ajolote(x: Float = 0f) = listOf(CapaPixel(CUERPO, ROSA, x), CapaPixel(PLUMAS, BRANQUIAS, x), CapaPixel(CARA, OJOS, x))

// El teléfono que lleva el de la izquierda, con sus manos, y la señal
private val TELEFONO_EN_MANO = listOf(
    CapaPixel("M12 4h4v6h-4z", CLARO), CapaPixel("M12.5 4.5h3v4.5h-3z", PANTALLA),
    CapaPixel("M12 7h1v1h-1zM16 7h1v1h-1z", BRANQUIAS), CapaPixel("M18 5h1v1h-1zM20 5h1v1h-1z", AMBAR)
)

val AJOLOTES_COMPARTEN = DibujoPixel(
    40, 10, "Dos ajolotes con teléfonos en la mano",
    ajolote() + TELEFONO_EN_MANO + ajolote(26f) + listOf(
        CapaPixel("M24 4h4v6h-4z", CLARO), CapaPixel("M24.5 4.5h3v4.5h-3z", PANTALLA), CapaPixel("M23 7h1v1h-1zM28 7h1v1h-1z", BRANQUIAS)
    )
)

val AJOLOTE_CONTROLA = DibujoPixel(
    40, 10, "Un ajolote controla la música de otro teléfono",
    ajolote() + TELEFONO_EN_MANO + listOf(
        CapaPixel("M26 0h9v10h-9z", CLARO), CapaPixel("M27 1h7v7h-7z", Color(0xFF2B241C)),
        CapaPixel("M29 2h1v5h-1zM30 2.8h1v3.4h-1zM31 3.6h1v1.8h-1z", AMBAR), CapaPixel("M30 8.7h1v.8h-1z", PANTALLA)
    )
)

@Composable
fun Dibujo(dibujo: DibujoPixel, modifier: Modifier = Modifier) {
    val trazos = remember(dibujo) { dibujo.capas.map { PathParser().parsePathString(it.trazo).toPath() to it } }
    Canvas(modifier.aspectRatio(dibujo.ancho.toFloat() / dibujo.alto).semantics { contentDescription = dibujo.descripcion; role = Role.Image }) {
        scale(size.width / dibujo.ancho, Offset.Zero) {
            trazos.forEach { (trazo, capa) -> translate(capa.x) { drawPath(trazo, capa.color) } }
        }
    }
}
