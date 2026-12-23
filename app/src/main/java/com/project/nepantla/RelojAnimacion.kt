package com.project.nepantla

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos

// ---------- Un solo reloj para todas las animaciones "vivas" ----------
//
// Antes, cada barra ondulada y cada juego de barritas del ecualizador tenía su
// propia animación infinita, y seguían corriendo aunque la música estuviera en
// pausa. Ahora todas leen ESTE reloj (segundos transcurridos):
//  · Solo avanza mientras suena la música; en pausa no se pide ningún fotograma.
//  · Se lee dentro del dibujo (Canvas), así que solo se redibuja: no recompone.

val LocalRelojAnimacion = staticCompositionLocalOf<State<Float>> { mutableFloatStateOf(0f) }

// Tiempo (segundos) que solo avanza mientras `activo` es true
@Composable
fun rememberTiempoActivo(pedido: Boolean): State<Float> {
    // Con «Animaciones» apagadas no avanza
    val activo = pedido && PreferenciasVisuales.animaciones
    val tiempo = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(activo) {
        if (!activo) return@LaunchedEffect
        var anterior = withFrameNanos { it }
        while (true) {
            withFrameNanos { ahora ->
                tiempo.floatValue += (ahora - anterior) / 1_000_000_000f
                anterior = ahora
            }
        }
    }
    return tiempo
}

@Composable
fun ProveerRelojAnimacion(activo: Boolean, contenido: @Composable () -> Unit) {
    val tiempo = rememberTiempoActivo(activo)
    CompositionLocalProvider(LocalRelojAnimacion provides tiempo, content = contenido)
}
