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
// hasta 2); juntarlos las achica (más columnas, hasta 5). Con un dedo el desplazamiento sigue igual.
// Se mira en la pasada inicial para que, mientras haya dos dedos, la lista no se desplace.
@Composable
internal fun Modifier.zoomDeCuadricula(columnas: Int, onColumnas: (Int) -> Unit): Modifier {
    val actual by rememberUpdatedState(columnas)
    val alCambiar by rememberUpdatedState(onColumnas)
    val haptico = LocalHapticFeedback.current
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var acumulado = 1f
            do {
                val evento = awaitPointerEvent(PointerEventPass.Initial)
                if (evento.changes.count { it.pressed } >= 2) {
                    acumulado *= evento.calculateZoom()
                    if (acumulado > UMBRAL_ZOOM && actual > COLUMNAS_MIN) {
                        alCambiar(actual - 1); acumulado = 1f
                        haptico.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    } else if (acumulado < 1f / UMBRAL_ZOOM && actual < COLUMNAS_MAX) {
                        alCambiar(actual + 1); acumulado = 1f
                        haptico.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    evento.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            } while (evento.changes.any { it.pressed })
        }
    }
}

private const val UMBRAL_ZOOM = 1.3f
