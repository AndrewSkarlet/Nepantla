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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

// Progreso del gesto válido y acotado: NaN/infinito (p. ej. umbral aún sin medir)
// cuenta como "sin arrastre"; el resto se limita a 0..1.4
internal fun progresoSeguro(f: Float): Float = if (f.isFinite()) f.coerceIn(0f, 1.4f) else 0f

// Por debajo de esto no se compone nada (el estado puede quedar en 0.0000x al soltar)
private const val UMBRAL_VISIBLE = 0.02f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActualizarAlArrastrar(modifier: Modifier = Modifier, contenido: @Composable BoxScope.() -> Unit) {
    val estado = rememberPullToRefreshState()
    val actualizando = EstadoUI.actualizandoBiblioteca
    // Solo la pantalla donde se hizo el gesto anima la estrella (Inicio o Biblioteca).
    // Guardable: si se cambia de pestaña a media actualización y se regresa, la estrella
    // sigue girando hasta que termina
    var pedidoAqui by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(actualizando) { if (!actualizando) pedidoAqui = false }
    PullToRefreshBox(
        isRefreshing = actualizando,
        onRefresh = {
            // pedirActualizacion() ignora el pedido si ya hay una actualización en curso
            if (!EstadoUI.actualizandoBiblioteca) pedidoAqui = true
            EstadoUI.pedirActualizacion()
        },
        state = estado,
        modifier = modifier,
        indicator = {
            val alinear = Modifier.align(Alignment.TopCenter)
            if (actualizando && pedidoAqui) {
                // La única animación infinita: existe solo mientras se actualiza
                EstrellaGirando(alinear)
            } else if (!actualizando) {
                // Durante el arrastre: la fracción se lee dentro de graphicsLayer (sin
                // recomponer en cada cuadro) y no hay rotación ni sombra
                val visible by remember(estado) {
                    derivedStateOf { progresoSeguro(estado.distanceFraction) > UMBRAL_VISIBLE }
                }
                if (visible) EstrellaArrastre({ progresoSeguro(estado.distanceFraction) }, alinear)
            }
        },
        content = contenido
    )
}

// Margen superior común (debajo de la barra de estado)
@Composable
private fun Modifier.posicionIndicador(): Modifier =
    padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp)

// Estrella que baja, crece y aparece con el dedo. Solo traslación, escala y opacidad
@Composable
private fun EstrellaArrastre(progreso: () -> Float, modifier: Modifier) {
    val colores = MaterialTheme.colorScheme
    Box(
        modifier
            .posicionIndicador()
            .graphicsLayer {
                val f = progreso()
                translationY = (f * 56.dp.toPx()) - 32.dp.toPx()
                val escala = 0.5f + 0.5f * f.coerceAtMost(1f)
                scaleX = escala
                scaleY = escala
                alpha = f.coerceAtMost(1f)
            }
            .size(44.dp)
            .background(colores.surfaceContainerHigh, FormaEstrella)
            .semantics { contentDescription = "Arrastra para actualizar" },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(22.dp).background(colores.primary, FormaEstrella))
    }
}

// Estrella girando mientras se actualiza. Se crea al empezar y se destruye al
// terminar (con ella, su animación infinita). Sin sombra
@Composable
private fun EstrellaGirando(modifier: Modifier) {
    val colores = MaterialTheme.colorScheme
    val giro = rememberInfiniteTransition(label = "giroEstrella")
    val vuelta by giro.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1_100, easing = LinearEasing), RepeatMode.Restart),
        label = "vueltaEstrella"
    )
    Box(
        modifier
            .posicionIndicador()
            .graphicsLayer {
                translationY = 24.dp.toPx()
                rotationZ = vuelta
            }
            .size(44.dp)
            .background(colores.surfaceContainerHigh, FormaEstrella)
            .semantics { contentDescription = "Actualizando biblioteca" },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(22.dp).background(colores.primary, FormaEstrella))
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
