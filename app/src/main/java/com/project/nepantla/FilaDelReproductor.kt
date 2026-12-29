package com.project.nepantla

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.rectangle
import androidx.graphics.shapes.toPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// ---------- La fila, al deslizar el reproductor hacia arriba (Andrew, 28 dic 2026) ----------
//
// El reproductor se encoge en una tarjeta con la portada en galleta, y «A continuación» sube con el dedo. Bajando desde la tarjeta, o
// desde el principio de la lista, vuelve a ser el de siempre. El botón de la fila abre lo mismo.

// ¿Se queda abierta al soltar? Manda hacia dónde iba el dedo; si iba despacio, cuánto se movió. `velocidad` en dp por segundo: negativa, hacia arriba
fun quedaAbierta(avance: Float, velocidad: Float, estabaAbierta: Boolean): Boolean = when {
    velocidad < -500f -> true
    velocidad > 500f -> false
    else -> avance > if (estabaAbierta) 0.78f else 0.22f
}

@Stable
class EstadoDeFila(private val alcance: CoroutineScope) {
    private val animado = Animatable(0f)
    // 0, el reproductor de siempre; 1, la fila abierta
    val avance: Float get() = animado.value
    // Lo que recorre el dedo de una a la otra
    var recorridoPx = 1f
    // Aparte de `animado`: entre un movimiento del dedo y el siguiente, la animación puede no haberse enterado
    private var lugar = 0f
    private var estabaAbierta = false
    val seVe by derivedStateOf { animado.value > 0f }
    val completa by derivedStateOf { animado.value >= 1f }

    fun empezar() { lugar = animado.value; estabaAbierta = lugar > 0.5f }

    // Hacia arriba es negativo. Devuelve lo que sí se movió
    fun mover(dy: Float): Float {
        val nuevo = (lugar - dy / recorridoPx).coerceIn(0f, 1f)
        val movido = (lugar - nuevo) * recorridoPx
        lugar = nuevo
        alcance.launch { animado.snapTo(nuevo) }
        return movido
    }

    fun soltar(velocidad: Float) = ir(quedaAbierta(lugar, velocidad, estabaAbierta))

    fun ir(abierta: Boolean) {
        lugar = if (abierta) 1f else 0f
        alcance.launch { animado.animateTo(lugar, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)) }
    }
}

@Composable
fun rememberEstadoDeFila(): EstadoDeFila {
    val alcance = rememberCoroutineScope()
    return remember { EstadoDeFila(alcance) }
}

private val ALTO_BARRA = 60.dp   // La de «Cerrar» y «Más opciones»
private val ALTO_TARJETA = 104.dp
private val LADO_GALLETA = 80.dp

// De portada cuadrada a galleta
private class PortadaAGalleta(private val avance: () -> Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val trazo = CAMBIO_DE_FORMA.toPath(avance().coerceIn(0f, 1f)).asComposePath()
        trazo.transform(Matrix().apply { scale(size.width, size.height) })
        return Outline.Generic(trazo)
    }
}

private val CAMBIO_DE_FORMA by lazy { Morph(RoundedPolygon.rectangle(width = 1f, height = 1f, centerX = 0.5f, centerY = 0.5f), GALLETA_7) }

// ---------- La portada se encoge ella misma ----------
//
// Antes se dibujaba otra encima: al empezar tapaba el velo y el título de golpe, y al cambiar de tamaño volvía a leer la imagen, que se veía
// como si la carátula se actualizara (Andrew, 29 dic 2026). Ahora es la del reproductor, con la misma imagen todo el camino.

// De borde a borde (0) a su lugar en la tarjeta (1)
@Composable
fun Modifier.portadaConFila(fila: EstadoDeFila): Modifier {
    val arribaDeTodo = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val forma = remember(fila) { PortadaAGalleta { fila.avance } }
    return layout { medible, limites ->
        val p = fila.avance
        val ancho = limites.maxWidth.toFloat()
        val w = entre(ancho, LADO_GALLETA.toPx(), p).roundToInt()
        val h = entre(ancho / 0.80f, LADO_GALLETA.toPx(), p).roundToInt()
        val dentro = medible.measure(Constraints.fixed(w, h))
        val margen = (ALTO_TARJETA - LADO_GALLETA) / 2
        layout(limites.maxWidth, h) {
            dentro.placeWithLayer(entre(0f, (16.dp + margen).toPx(), p).roundToInt(), entre(0f, (arribaDeTodo + ALTO_BARRA + margen).toPx(), p).roundToInt()) {
                clip = p > 0f
                if (p > 0f) shape = forma
            }
        }
    }
}

// Lo del reproductor que se va al abrir la fila. Abierta del todo, TalkBack ya no lo lee
fun Modifier.seVaConFila(fila: EstadoDeFila): Modifier =
    graphicsLayer { alpha = 1f - (fila.avance * 2.2f).coerceAtMost(1f) }.then(if (fila.completa) Modifier.clearAndSetSemantics {} else Modifier)

// Detrás de la portada: el fondo del reproductor se queda, un poco más liso para leer la lista, y la tarjeta aparece
@Composable
fun FondoDeFila(fila: EstadoDeFila, fondo: Color, conPortadaDetras: Boolean) {
    if (!fila.seVe) return
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = (fila.avance * 2.2f).coerceAtMost(1f) }.background(if (conPortadaDetras) fondo.copy(alpha = 0.72f) else fondo))
    Box(
        Modifier.statusBarsPadding().padding(top = ALTO_BARRA).deLaTarjeta(fila).padding(horizontal = 16.dp).fillMaxWidth().height(ALTO_TARJETA)
            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(esquina(32)))
    )
}

// Llega desde donde está el título
private fun Modifier.deLaTarjeta(fila: EstadoDeFila) = graphicsLayer {
    alpha = aparece(fila.avance)
    translationY = (1f - fila.avance) * 48.dp.toPx()
}

@Composable
fun FilaDelReproductor(
    fila: EstadoDeFila, estado: EstadoReproductor, acciones: AccionesReproductor, canciones: List<Cancion>, porId: Map<Long, Cancion>,
    idPortada: Long?,
    // La portada va de borde a borde: se encoge ella (portadaConFila). Con la letra, un video o en una tarjeta, aquí aparece la galleta
    desdePortada: Boolean,
    onAnadirALista: (List<Cancion>) -> Unit, onMas: () -> Unit
) {
    if (!fila.seVe) return
    BackHandler { fila.ir(false) }
    val c = MaterialTheme.colorScheme
    var eligiendoRepeticion by remember { mutableStateOf(false) }
    if (eligiendoRepeticion) HojaRepeticion(estado.repeticion, acciones.cambiarRepeticion) { eligiendoRepeticion = false }
    // En el principio de la lista, seguir bajando encoge la fila; y mientras no esté entera, subir la termina de abrir
    val densidad = LocalDensity.current.density
    val conexion = remember(fila, densidad) { DeLaListaALaFila(fila, densidad) }
    // Vacío a propósito: no deja pasar los toques a los controles que quedaron detrás, y el arrastre sí llega a la hoja
    Box(Modifier.fillMaxSize().pointerInput(Unit) {}) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().graphicsLayer { alpha = aparece(fila.avance) }.padding(horizontal = 8.dp, vertical = 6.dp).height(ALTO_BARRA - 12.dp),
                Arrangement.SpaceBetween, Alignment.CenterVertically
            ) {
                IconButton({ fila.ir(false) }) { Icon(painterResource(R.drawable.ic_expand_more), "Volver al reproductor", Modifier.size(30.dp), tint = c.onSurface) }
                IconButton(onMas) { Icon(painterResource(R.drawable.ic_more_vert), "Más opciones", tint = c.onSurface) }
            }
            TarjetaDeLoQueSuena(estado, acciones, Modifier.deLaTarjeta(fila), Modifier.graphicsLayer { alpha = libreDePortada(fila.avance) })
            ContenidoDeFila(
                estado, acciones, canciones, porId, onAnadirALista, onElegirRepeticion = { eligiendoRepeticion = true },
                Modifier.weight(1f).graphicsLayer { translationY = (1f - fila.avance) * fila.recorridoPx }.nestedScroll(conexion).padding(top = 20.dp, start = 16.dp, end = 16.dp)
            )
        }
        if (!desdePortada) Box(
            Modifier.statusBarsPadding().padding(start = 16.dp + (ALTO_TARJETA - LADO_GALLETA) / 2, top = ALTO_BARRA + (ALTO_TARJETA - LADO_GALLETA) / 2)
                .deLaTarjeta(fila).size(LADO_GALLETA)
        ) { Caratula(estado.titulo ?: "", LADO_GALLETA, 0.dp, forma = GalletaDePortada, id = idPortada) }
    }
}

private val GalletaDePortada = PortadaAGalleta { 1f }

private class DeLaListaALaFila(private val fila: EstadoDeFila, private val densidad: Float) : NestedScrollConnection {
    private var moviendo = false

    private fun mover(dy: Float): Offset {
        if (!moviendo) { moviendo = true; fila.empezar() }
        return Offset(0f, fila.mover(dy))
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
        if (source == NestedScrollSource.UserInput && moviendo && available.y < 0f) mover(available.y) else Offset.Zero

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (source == NestedScrollSource.UserInput && available.y > 0f) mover(available.y) else Offset.Zero

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!moviendo) return Velocity.Zero
        moviendo = false
        fila.soltar(available.y / densidad)
        return available
    }
}

private fun entre(a: Float, b: Float, p: Float) = a + (b - a) * p

// Nada hasta que el reproductor ya casi no se ve
private fun aparece(avance: Float) = ((avance - 0.3f) / 0.4f).coerceIn(0f, 1f)

// Los textos esperan a que la portada se quite de su lugar: antes se escribían encima de ella
private fun libreDePortada(avance: Float) = ((avance - 0.88f) / 0.12f).coerceIn(0f, 1f)

@Composable
private fun TarjetaDeLoQueSuena(estado: EstadoReproductor, acciones: AccionesReproductor, modifier: Modifier, deLosTextos: Modifier) {
    val c = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.padding(horizontal = 16.dp).fillMaxWidth().height(ALTO_TARJETA).padding(start = 12.dp, end = 16.dp)
    ) {
        Spacer(Modifier.width(LADO_GALLETA + 16.dp))
        // La onda y los textos, del color que se lee sobre el de la tarjeta
        MaterialTheme(colorScheme = c.copy(primary = c.onPrimary, onPrimary = c.primary, onSurface = c.onPrimary, onSurfaceVariant = c.onPrimary.copy(alpha = 0.8f))) {
            CompositionLocalProvider(LocalContentColor provides c.onPrimary) {
                Column(deLosTextos.weight(1f)) {
                    Text(estado.titulo ?: "", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(estado.artista ?: "", style = MaterialTheme.typography.bodyMedium, color = c.onPrimary.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BarraProgreso(estado, acciones, Modifier.fillMaxWidth().height(28.dp))
                }
                Spacer(Modifier.width(12.dp))
                BotonControl(
                    if (estado.reproduciendo) R.drawable.ic_pause else R.drawable.ic_play, if (estado.reproduciendo) "Pausa" else "Reproducir",
                    primario = true, onClick = acciones.alternar, modifier = Modifier.size(52.dp), pildora = estado.reproduciendo
                )
            }
        }
    }
}
