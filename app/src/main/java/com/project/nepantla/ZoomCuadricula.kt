package com.project.nepantla

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalHapticFeedback

// Zoom de dos dedos en las cuadrículas: separar los dedos agranda las portadas (menos columnas,
// hasta 2); juntarlos las achica (más columnas, hasta 5; en álbumes, hasta 4). Con un dedo el desplazamiento sigue igual.
// Cada gesto cambia UN solo paso y se bloquea hasta soltar los dedos: así la cuadrícula no «baila»
// yendo y viniendo mientras los dedos se mueven. Para otro paso, se vuelve a hacer el gesto.
// Se mira en la pasada inicial para que, mientras haya dos dedos, la lista no se desplace.
@Composable
internal fun Modifier.zoomDeCuadricula(columnas: Int, onColumnas: (Int) -> Unit, maximo: Int = COLUMNAS_MAX): Modifier {
    val actual by rememberUpdatedState(columnas)
    val tope by rememberUpdatedState(maximo)
    val alCambiar by rememberUpdatedState(onColumnas)
    val haptico = LocalHapticFeedback.current
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var acumulado = 1f
            var aplicado = false
            do {
                val evento = awaitPointerEvent(PointerEventPass.Initial)
                if (evento.changes.count { it.pressed } >= 2) {
                    if (!aplicado) {
                        acumulado *= evento.calculateZoom()
                        if (acumulado > UMBRAL_ZOOM && actual > COLUMNAS_MIN) {
                            alCambiar(actual - 1); aplicado = true
                            haptico.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        } else if (acumulado < 1f / UMBRAL_ZOOM && actual < tope) {
                            alCambiar(actual + 1); aplicado = true
                            haptico.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                    evento.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            } while (evento.changes.any { it.pressed })
        }
    }
}

private const val UMBRAL_ZOOM = 1.25f
