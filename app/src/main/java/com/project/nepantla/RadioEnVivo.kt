package com.project.nepantla

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

// ---------- Radio en vivo: el carrusel y el dial (Andrew, 28 dic 2026) ----------
//
// Las estaciones pasan como tarjetas, y el dial de abajo se mueve con ellas: se puede arrastrar cualquiera de los dos. Si ya sonaba la
// radio, soltarlo en otra estación la sintoniza, como en un radio de verdad; en silencio, solo la enseña: mover el dial no gasta datos.

private val LADO_TARJETA = 208.dp
// Las rayitas del dial entre una estación y la siguiente
private const val RAYAS_POR_ESTACION = 12
private val ENTRE_RAYAS = 9.dp

internal fun fondoDeEstacion(e: Estacion): Brush = Brush.linearGradient(listOf(lerp(e.color, Color.White, 0.12f), e.color, lerp(e.color, Color.Black, 0.45f)))

// En cuál se abre: la que suena; si no, la última que se escuchó; si no, la primera
fun estacionDeInicio(dial: List<Estacion>, sonando: String?, recientes: List<String>): Int =
    (listOfNotNull(sonando) + recientes).firstNotNullOfOrNull { id -> dial.indexOfFirst { it.id == id }.takeIf { it >= 0 } } ?: 0

@Composable
internal fun CarruselDeRadio(dial: List<Estacion>, ahora: RadioAhora, onOpciones: (Estacion) -> Unit) {
    val paginas = rememberPagerState(remember { estacionDeInicio(dial, ahora.estacion?.id, Radio.recientes) }) { dial.size }
    val alcance = rememberCoroutineScope()
    val estaciones by rememberUpdatedState(dial)
    val radio by rememberUpdatedState(ahora)
    // Solo lo que mueve la persona sintoniza: al cambiar de género, el carrusel también cambia de lugar
    var movido by remember { mutableStateOf(false) }
    LaunchedEffect(paginas) { paginas.interactionSource.interactions.collect { if (it is DragInteraction.Start) movido = true } }
    LaunchedEffect(paginas) {
        snapshotFlow { paginas.isScrollInProgress to movido }.collectLatest { (moviendo, porLaPersona) ->
            if (moviendo || !porLaPersona) return@collectLatest
            // Se puede estar pasando varias: se espera un momento a que se quede en una
            kotlinx.coroutines.delay(350)
            movido = false
            val e = estaciones.getOrNull(paginas.currentPage) ?: return@collectLatest
            if (radio.estado.activa && radio.estacion?.id != e.id) Radio.fuente.escuchar(e)
        }
    }
    // Se cambió desde la notificación o desde su reproductor
    val sonando = ahora.estacion?.id
    LaunchedEffect(sonando, dial.map { it.id }) {
        val i = dial.indexOfFirst { it.id == sonando }
        if (i >= 0 && !movido && i != paginas.currentPage) paginas.animateScrollToPage(i)
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            HorizontalPager(
                paginas, contentPadding = PaddingValues(horizontal = ((maxWidth - LADO_TARJETA) / 2).coerceAtLeast(0.dp)), pageSize = PageSize.Fixed(LADO_TARJETA),
                pageSpacing = 4.dp, key = { estaciones.getOrNull(it)?.id ?: it }
            ) { i ->
                val e = dial.getOrNull(i) ?: return@HorizontalPager
                TarjetaDeEstacion(
                    e, ahora.de(e),
                    Modifier.graphicsLayer {
                        val lejos = abs(paginas.currentPage - i + paginas.currentPageOffsetFraction).coerceIn(0f, 1f)
                        val z = 1f - 0.16f * lejos
                        scaleX = z; scaleY = z; alpha = 1f - 0.35f * lejos
                    }
                ) { if (i == paginas.currentPage) ponerEstacion(e) else { movido = true; alcance.launch { paginas.animateScrollToPage(i) } } }
            }
        }
        dial.getOrNull(paginas.currentPage)?.let { e ->
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ Radio.alternarFavorita(e) }) {
                    Icon(
                        painterResource(if (e.favorita) R.drawable.ic_favorite else R.drawable.ic_favorite_border),
                        if (e.favorita) "Quitar ${e.nombre} de favoritas" else "Marcar ${e.nombre} como favorita", tint = MaterialTheme.colorScheme.primary
                    )
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(e.nombre, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    val suya = ahora.de(e)
                    Text(
                        if (suya.estado.activa) suya.sonando ?: suya.estado.texto else e.detalle, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton({ onOpciones(e) }) { Icon(painterResource(R.drawable.ic_more_vert), "Opciones de ${e.nombre}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        if (dial.size > 1) Dial(paginas, dial.size) { movido = true }
    }
}

@Composable
private fun TarjetaDeEstacion(e: Estacion, suya: RadioAhora, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.size(LADO_TARJETA).clip(RoundedCornerShape(esquina(48))).background(fondoDeEstacion(e)).clickable(onClickLabel = "Escuchar", onClick = onClick)) {
        Text(e.letra, Modifier.align(Alignment.TopStart).padding(start = 24.dp, top = 14.dp).clearAndSetSemantics { }, color = Color.White.copy(alpha = 0.35f), style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold)
        Text(
            e.nombre, Modifier.align(Alignment.BottomStart).padding(start = 24.dp, end = 76.dp, bottom = 24.dp), color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            maxLines = 3, overflow = TextOverflow.Ellipsis
        )
        FilledIconButton(
            { if (suya.estado.activa) Radio.fuente.pausar() else if (Radio.fuente.disponible) Radio.fuente.escuchar(e) else EstadoUI.avisoMotorNoDisponible = true },
            Modifier.align(Alignment.BottomEnd).padding(16.dp).size(52.dp), shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White, contentColor = lerp(e.color, Color.Black, 0.45f))
        ) { Icon(painterResource(if (suya.estado.activa) R.drawable.ic_stop else R.drawable.ic_play), if (suya.estado.activa) "Detener ${e.nombre}" else "Escuchar ${e.nombre}") }
    }
}

@Composable
private fun Dial(paginas: PagerState, cuantas: Int, onMover: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val alcance = rememberCoroutineScope()
    val porEstacion = with(LocalDensity.current) { ENTRE_RAYAS.toPx() } * RAYAS_POR_ESTACION
    val anchoPagina = with(LocalDensity.current) { (LADO_TARJETA + 4.dp).toPx() }
    // Mover el dial una estación es pasar una tarjeta
    val arrastre = rememberDraggableState { d -> paginas.dispatchRawDelta(-d * anchoPagina / porEstacion) }
    Canvas(
        Modifier.fillMaxWidth().height(56.dp).draggable(
            arrastre, Orientation.Horizontal, onDragStarted = { onMover() }, onDragStopped = { alcance.launch { paginas.animateScrollToPage(paginas.currentPage) } }
        ).clearAndSetSemantics { } // Es otra forma de mover el carrusel, que ya se puede usar con un lector de pantalla
    ) {
        val lugar = (paginas.currentPage + paginas.currentPageOffsetFraction) * RAYAS_POR_ESTACION
        val paso = ENTRE_RAYAS.toPx()
        val medias = size.width / 2 / paso
        for (i in ceil(lugar - medias).toInt()..floor(lugar + medias).toInt()) {
            val x = center.x + (i - lugar) * paso
            val deEstacion = i % RAYAS_POR_ESTACION == 0 && i / RAYAS_POR_ESTACION in 0 until cuantas && i >= 0
            val largo = (if (deEstacion) 30.dp else 16.dp).toPx()
            // Se desvanece hacia las orillas
            val a = 1f - (abs(x - center.x) / (size.width / 2)).let { it * it }
            drawLine(if (deEstacion) c.primary else c.outline, Offset(x, size.height - largo - 6.dp.toPx()), Offset(x, size.height - 6.dp.toPx()), (if (deEstacion) 2.5.dp else 1.5.dp).toPx(), StrokeCap.Round, alpha = a.coerceIn(0f, 1f))
        }
        drawLine(c.primary, Offset(center.x, 6.dp.toPx()), Offset(center.x, size.height - 4.dp.toPx()), 5.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
internal fun EscuchadasHacePoco(estaciones: List<Estacion>, margen: Dp) {
    if (estaciones.isEmpty()) return
    Column {
        Text("Escuchadas hace poco", Modifier.padding(start = margen + 4.dp, bottom = 10.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        LazyRow(contentPadding = PaddingValues(horizontal = margen), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(estaciones, key = { it.id }) { e ->
                Column(Modifier.width(84.dp).clip(RoundedCornerShape(esquina(22))).clickable(onClickLabel = "Escuchar") { ponerEstacion(e) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(esquina(22))).background(fondoDeEstacion(e)), contentAlignment = Alignment.Center) {
                        Text(e.letra, Modifier.clearAndSetSemantics { }, color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(e.nombre, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
