package com.project.nepantla

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star

// ---------- Actualizar la biblioteca arrastrando hacia abajo ----------
//
// Inicio y Biblioteca: al arrastrar desde arriba (cerca del saludo o del encabezado)
// aparece una estrella que gira con el gesto; al soltar pasado el umbral se vuelve a
// leer la biblioteca con el MISMO mecanismo de siempre (EstadoUI.versionBiblioteca →
// NepantlaApp → escanearMusica, fuera del hilo principal). Un segundo gesto mientras
// se actualiza no lanza otro escaneo.

// Estrella de 8 puntas suaves (familia de las formas Expressive de Componentes.kt)
private val FormaEstrella: Shape by lazy {
    FormaPoligono(
        RoundedPolygon.star(
            numVerticesPerRadius = 8,
            innerRadius = 0.62f,
            rounding = CornerRounding(0.22f),
            innerRounding = CornerRounding(0.12f)
        ).normalized()
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActualizarAlArrastrar(modifier: Modifier = Modifier, contenido: @Composable BoxScope.() -> Unit) {
    val estado = rememberPullToRefreshState()
    val actualizando = EstadoUI.actualizandoBiblioteca
    PullToRefreshBox(
        isRefreshing = actualizando,
        onRefresh = { EstadoUI.pedirActualizacion() },
        state = estado,
        modifier = modifier,
        indicator = {
            IndicadorEstrella(
                fraccion = if (actualizando) 1f else estado.distanceFraction,
                girando = actualizando,
                modifier = Modifier.align(Alignment.TopCenter)
            )
        },
        content = contenido
    )
}

@Composable
private fun IndicadorEstrella(fraccion: Float, girando: Boolean, modifier: Modifier) {
    // NaN (umbral aún sin medir) o sin arrastre: no se dibuja nada
    if (fraccion.isNaN() || (fraccion <= 0f && !girando)) return
    val colores = MaterialTheme.colorScheme
    val giro = rememberInfiniteTransition(label = "giroEstrella")
    val vuelta by giro.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1_100, easing = LinearEasing), RepeatMode.Restart),
        label = "vueltaEstrella"
    )
    val f = fraccion.coerceIn(0f, 1.4f)
    Box(
        modifier
            .padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp)
            .graphicsLayer {
                // Baja con el dedo, crece y gira; al pasar el umbral queda completa
                translationY = (f * 56.dp.toPx()) - 32.dp.toPx()
                val escala = (0.5f + 0.5f * f.coerceAtMost(1f))
                scaleX = escala
                scaleY = escala
                alpha = f.coerceIn(0f, 1f)
                rotationZ = if (girando) vuelta else f * 220f
            }
            .size(44.dp)
            .shadow(6.dp, FormaEstrella)
            .background(colores.surfaceContainerHigh, FormaEstrella)
            .semantics { contentDescription = if (girando) "Actualizando biblioteca" else "Arrastra para actualizar" },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(22.dp)
                .background(if (fraccion >= 1f || girando) colores.primary else colores.onSurfaceVariant, FormaEstrella)
        )
    }
}

// Texto del resultado de una actualización (null = no hay nada que avisar)
fun textoResultadoActualizacion(antes: Set<Long>, despues: Set<Long>): String {
    val nuevas = (despues - antes).size
    val quitadas = (antes - despues).size
    if (nuevas == 0 && quitadas == 0) return "Biblioteca al día"
    val partes = mutableListOf<String>()
    if (nuevas > 0) partes += "$nuevas ${if (nuevas == 1) "canción nueva" else "canciones nuevas"}"
    if (quitadas > 0) partes += "$quitadas ${if (quitadas == 1) "ya no está" else "ya no están"}"
    return partes.joinToString(" · ")
}
