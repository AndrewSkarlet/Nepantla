package com.project.nepantla

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ---------- El título se queda arriba y lo demás se mueve, como en Biblioteca (Andrew, 29 dic 2026) ----------

private val ALTO_DEL_FUNDIDO = 20.dp

// Lo que sube se va haciendo transparente bajo el título, en lugar de cortarse. `subido`, en pixeles: en el principio no se toca nada,
// y así tampoco gasta la capa aparte. `falta`: cuánto queda por ver abajo, si ahí también hay algo fijo
fun Modifier.fundirBajoElTitulo(falta: () -> Int = { 0 }, subido: () -> Int): Modifier = this
    .graphicsLayer { compositingStrategy = if (subido() > 0 || falta() > 0) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
    .drawWithContent {
        drawContent()
        val alto = ALTO_DEL_FUNDIDO.toPx()
        val cuanto = (subido() / alto).coerceIn(0f, 1f)
        if (cuanto > 0f) drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 1f - cuanto), 1f to Color.Black, endY = alto), blendMode = BlendMode.DstIn)
        val resto = (falta() / alto).coerceIn(0f, 1f)
        if (resto > 0f) drawRect(Brush.verticalGradient(0f to Color.Black, 1f to Color.Black.copy(alpha = 1f - resto), startY = size.height - alto, endY = size.height), blendMode = BlendMode.DstIn)
    }

// Cuánto se ha subido una lista: pasada la primera fila, da igual cuánto
fun LazyListState.subido(): Int = if (firstVisibleItemIndex > 0) Int.MAX_VALUE else firstVisibleItemScrollOffset

@Composable
fun PaginaFija(
    encabezado: @Composable ColumnScope.() -> Unit, modifier: Modifier = Modifier, scroll: ScrollState = rememberScrollState(), abajo: Dp = EspacioFinal,
    separacion: Dp = 3.dp, contenido: @Composable ColumnScope.() -> Unit
) = Column(modifier.fillMaxSize().statusBarsPadding().padding(top = 24.dp)) {
    encabezado()
    Column(
        Modifier.weight(1f).fillMaxWidth().fundirBajoElTitulo { scroll.value }.verticalScroll(scroll).padding(top = 8.dp, bottom = abajo),
        verticalArrangement = Arrangement.spacedBy(separacion), content = contenido
    )
}
