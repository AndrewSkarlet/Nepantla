package com.project.nepantla

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ---------- El cuadro de arriba de Inicio: varias mezclas que se deslizan (Andrew, 28 dic 2026) ----------

data class MezclaDeInicio(val clave: String, val titulo: String, val canciones: List<Cancion>)

// Cuántas acompañan a la de hoy. Las demás siguen abajo, en «Hechas para ti»
private const val ACOMPANANTES = 4

// La de hoy primero, y detrás unas cuantas de las que se arman solas. Cada día empiezan por otra, para que no sean siempre las mismas
fun mezclasDeInicio(deHoy: List<Cancion>, armadas: Map<PlaylistAutomatica, List<Cancion>>, dia: Long): List<MezclaDeInicio> {
    val otras = armadas.entries.map { MezclaDeInicio(it.key.clave, it.key.titulo, it.value) }.filter { it.canciones.isNotEmpty() }
    val desde = if (otras.isEmpty()) 0 else Math.floorMod(dia, otras.size.toLong()).toInt()
    return buildList {
        if (deHoy.isNotEmpty()) add(MezclaDeInicio(LISTA_DE_HOY, tituloDeLista(LISTA_DE_HOY), deHoy))
        addAll((otras.drop(desde) + otras.take(desde)).take(ACOMPANANTES))
    }
}

// «Luna de Barro, Milpa y más»
fun artistasDeMezcla(canciones: List<Cancion>): String {
    val artistas = canciones.map { it.artista }.distinct()
    return artistas.take(2).joinToString(", ") + if (artistas.size > 2) " y más" else ""
}

// Tres portadas de álbumes distintos: la grande y las dos chicas
internal fun portadasDeMezcla(canciones: List<Cancion>): List<Cancion> = canciones.distinctBy { it.identidadAlbum }.take(3)

private val ALTO = 230.dp
private val ASOMA = 48.dp
private val ENTRE = 8.dp
private val LADOS = 16.dp
private val BOTON = 78.dp
// El centro del botón y de su muesca, desde la esquina de abajo a la derecha de la tarjeta de enfrente
private val BOTON_X = 33.dp
private val BOTON_Y = 32.dp

// ---------- La animación (video de Andrew, 29 dic 2026) ----------
//
// Las tarjetas no se recorren: la de enfrente se encoge contra la orilla mientras la que asoma crece y ocupa su lugar. El botón no se mueve de
// su sitio y toma el color de la que llega; el texto se desvanece y aparece.

internal data class LugarDeTarjeta(val x: Float, val ancho: Float)

// `p`: 0 es la de enfrente, 1 la que asoma, -1 la que ya se fue. Un número entre dos es a medio camino
internal fun lugarDeTarjeta(p: Float, frente: Float, asoma: Float, entre: Float): LugarDeTarjeta {
    val (x, ancho) = when {
        p <= 0f -> 0f to (frente + entre) * (1f + p) - entre
        p <= 1f -> (frente + entre) * p to frente + (asoma - frente) * p
        else -> frente + entre + (asoma + entre) * (p - 1f) to asoma - (asoma + entre) * (p - 1f)
    }
    return LugarDeTarjeta(x, ancho.coerceAtLeast(0f))
}

// Cuánto se ve el texto: se va en el primer tercio, y el de la otra llega en el último
internal fun textoVisible(p: Float): Float = (1f - abs(p) * 2.6f).coerceIn(0f, 1f)

private fun posicion(paginas: PagerState, i: Int): Float = i - paginas.currentPage - paginas.currentPageOffsetFraction

// Una tarjeta redondeada con la muesca del botón. `desdeLaDerecha`: del centro de la muesca a la orilla de ESTA tarjeta, porque el botón no se
// mueve con ella. `abierta`: de 0 (sin muesca) a 1. Los tres arcos se tocan sin picos con cualquier medida
private class FormaDeTarjeta(private val desdeLaDerecha: Float, private val abierta: Float, private val esquina: Float, private val dp: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val (a, h) = size
        val r = min(esquina, min(a, h) / 2).coerceAtLeast(0.01f)
        val camino = Path()
        fun arco(x: Float, y: Float, radio: Float, desde: Float, giro: Float) = camino.arcTo(Rect(Offset(x, y), radio), desde, giro, false)
        fun grados(y: Float, x: Float) = Math.toDegrees(atan2(y.toDouble(), x.toDouble())).toFloat()
        camino.moveTo(r, 0f)
        arco(a - r, r, r, -90f, 90f)
        val f = 10f * dp
        val radio = (33f + 14f * abierta) * dp
        val cx = a - desdeLaDerecha
        val cy = h - BOTON_Y.value * dp
        val alto = (radio + f).let { it * it } - (desdeLaDerecha - f).let { it * it }
        val largo = sqrt((radio + f).let { it * it } - (h - f - cy).let { it * it })
        if (abierta > 0f && alto > 0f && cx - largo > r && cy - sqrt(alto) > r) {
            val dy = sqrt(alto)
            val entra = grados(dy, cx - (a - f))
            arco(a - f, cy - dy, f, 0f, entra)
            val sale = grados(h - f - cy, -largo)
            arco(cx, cy, radio, entra - 180f, sale - 360f - (entra - 180f))
            arco(cx - largo, h - f, f, sale - 180f, 90f - (sale - 180f))
        } else arco(a - r, h - r, r, 0f, 90f)
        arco(r, h - r, r, 90f, 90f)
        arco(r, r, r, 180f, 90f)
        camino.close()
        return Outline.Generic(camino)
    }
}

// Los colores de cada tarjeta salen de su portada
internal class TonosDeMezcla(val caja: Color, val texto: Color, val boton: Color, val enBoton: Color)

@Composable
internal fun rememberTonos(id: Long?, siempreLosSuyos: Boolean = false): TonosDeMezcla {
    val c = MaterialTheme.colorScheme
    val base = LocalFondoBase.current ?: c.background
    val semilla = rememberSemillaPortada(id, siempreLosSuyos)
    return remember(semilla, c, base, siempreLosSuyos) {
        // Sin portada, un gris: el acento del tema parecería el color de una
        if (semilla == null && siempreLosSuyos) return@remember TonosDeMezcla(c.surfaceContainerHigh, c.onSurface, c.primary, c.onPrimary)
        val e = semilla?.let { esquemaDeColor(it, c.copy(background = base), c.onSurface.luminance() > 0.5f) } ?: c
        TonosDeMezcla(e.primaryContainer, e.onPrimaryContainer, e.primary, e.onPrimary)
    }
}

@Composable
internal fun CarruselDeMezclas(
    mezclas: List<MezclaDeInicio>, onReproducir: (MezclaDeInicio) -> Unit, onEnfrente: (MezclaDeInicio) -> Unit = {}, onAbrir: (MezclaDeInicio) -> Unit
) {
    if (mezclas.isEmpty()) return
    val alcance = rememberCoroutineScope()
    val dp = LocalDensity.current.density
    val redondeo = esquina(28).value * dp
    // Con varias da la vuelta: detrás de la última siempre asoma otra. Si cambia cuántas hay, vuelve a la de hoy
    key(mezclas.size) {
        val varias = mezclas.size > 1
        val paginas = rememberPagerState(initialPage = if (varias) mezclas.size * VUELTAS / 2 else 0) { if (varias) mezclas.size * VUELTAS else 1 }
        val deEnfrente = mezclas[Math.floorMod(paginas.currentPage, mezclas.size)]
        LaunchedEffect(deEnfrente) { onEnfrente(deEnfrente) }
        val asoma = if (varias) ASOMA else 0.dp
        val entre = if (varias) ENTRE else 0.dp
        BoxWithConstraints(Modifier.fillMaxWidth().height(ALTO + 8.dp)) {
            val frente = maxWidth - LADOS * 2 - asoma - entre
            val frentePx = frente.value * dp
            HorizontalPager(
                paginas, Modifier.fillMaxSize(), contentPadding = PaddingValues(start = LADOS, end = LADOS + asoma + entre), pageSpacing = entre,
                // La tercera ya se asoma mientras la segunda crece
                beyondViewportPageCount = if (varias) 2 else 0, verticalAlignment = Alignment.Top
            ) { i ->
                val mezcla = mezclas[i % mezclas.size]
                val enfrente = paginas.settledPage == i
                fun lugar() = lugarDeTarjeta(posicion(paginas, i), frentePx, asoma.value * dp, entre.value * dp)
                // Se mide siempre a lo ancho y se recorta al dibujar: así el contenido no se vuelve a acomodar en cada cuadro
                Box(
                    Modifier.fillMaxWidth().height(ALTO)
                        .layout { medible, limites ->
                            val l = lugar()
                            val hijo = medible.measure(limites.copy(minWidth = l.ancho.roundToInt(), maxWidth = l.ancho.roundToInt()))
                            layout(limites.maxWidth, hijo.height) { hijo.place((l.x - posicion(paginas, i) * (frentePx + entre.value * dp)).roundToInt(), 0) }
                        }
                        .graphicsLayer {
                            val p = posicion(paginas, i)
                            val l = lugar()
                            alpha = if (l.ancho < 1f) 0f else 1f
                            clip = true
                            // La muesca se cierra en cuanto la tarjeta deja de estar enfrente
                            shape = FormaDeTarjeta(l.x + l.ancho - frentePx + BOTON_X.value * dp, (1f - abs(p) * 6f).coerceIn(0f, 1f), redondeo, dp)
                        }
                        .clickable(onClickLabel = if (enfrente) "Abrir ${mezcla.titulo}" else "Ver esta mezcla") {
                            if (enfrente) onAbrir(mezcla) else alcance.launch { paginas.animateScrollToPage(i, animationSpec = tween(450, easing = FastOutSlowInEasing)) }
                        }
                        .semantics { contentDescription = mezcla.titulo }
                ) { Box(Modifier.requiredWidth(frente).height(ALTO)) { TarjetaDeMezcla(mezcla) { posicion(paginas, i) } } }
            }
            BotonDelCarrusel(
                deEnfrente,
                Modifier.offset(x = LADOS + frente - BOTON_X - BOTON / 2, y = ALTO - BOTON_Y - BOTON / 2)
                    // Está encima de las tarjetas: sin esto, deslizar empezando en el botón no movía nada
                    .scrollable(paginas, Orientation.Horizontal, enabled = varias, reverseDirection = true, flingBehavior = PagerDefaults.flingBehavior(paginas))
            ) { onReproducir(deEnfrente) }
        }
    }
}

private const val VUELTAS = 1000

@Composable
private fun BotonDelCarrusel(mezcla: MezclaDeInicio, modifier: Modifier, onClick: () -> Unit) {
    val t = rememberTonos(mezcla.canciones.firstOrNull()?.id)
    val fondo by animateColorAsState(t.boton, tween(260), label = "botonMezcla")
    val icono by animateColorAsState(t.enBoton, tween(260), label = "iconoMezcla")
    Box(
        modifier.size(BOTON).presionable(onClick = onClick, interaccion = remember { MutableInteractionSource() }, forma = FormaArtista).drawBehind { drawRect(fondo) },
        contentAlignment = Alignment.Center
    ) { Icon(painterResource(R.drawable.ic_play), "Reproducir ${mezcla.titulo}", Modifier.size(28.dp), tint = icono) }
}

@Composable
private fun TarjetaDeMezcla(mezcla: MezclaDeInicio, p: () -> Float) {
    val base = LocalFondoBase.current ?: MaterialTheme.colorScheme.background
    val portadas = remember(mezcla.canciones) { portadasDeMezcla(mezcla.canciones) }
    val t = rememberTonos(portadas.firstOrNull()?.id)
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(t.caja, lerp(t.caja, base, 0.35f))))) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - tiraVisible(p()) }) {
            // Las chicas van contra la orilla derecha, y la grande ocupa lo que queda: así cabe en cualquier ancho
            Box(Modifier.fillMaxWidth().padding(end = 91.dp).height(162.dp), contentAlignment = Alignment.TopCenter) {
                Portada(portadas.getOrNull(0), Modifier.offset(y = (-3).dp).size(164.dp), FormaArtista)
            }
            portadas.getOrNull(1)?.let { Portada(it, Modifier.align(Alignment.TopEnd).offset(x = (-17).dp, y = (-14).dp).size(74.dp), FormasExpresivas[1]) }
            portadas.getOrNull(2)?.let { Portada(it, Modifier.align(Alignment.TopEnd).offset(x = (-13).dp, y = 72.dp).size(74.dp), FormasExpresivas[1]) }
        }
        // Encogida no caben las formas: queda su portada de lado a lado
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = tiraVisible(p()) }) {
            Caratula(mezcla.titulo, tamano = ALTO, esquinas = 0.dp, rellenar = true, forma = RectangleShape, id = mezcla.canciones.firstOrNull()?.id, resolucionMax = 512)
        }
        Column(Modifier.graphicsLayer { alpha = textoVisible(p()) }.padding(start = 18.dp, end = 92.dp, top = 172.dp).fillMaxWidth()) {
            Text(mezcla.titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = t.texto, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(artistasDeMezcla(mezcla.canciones), style = MaterialTheme.typography.bodyMedium, color = t.texto.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// De 0 (la tarjeta con sus formas) a 1 (solo la portada), a la mitad del camino
internal fun tiraVisible(p: Float): Float = ((abs(p) - 0.35f) / 0.4f).coerceIn(0f, 1f)

@Composable
private fun Portada(c: Cancion?, modifier: Modifier, forma: Shape) {
    if (c != null) Box(modifier) { Caratula(c.titulo, tamano = 164.dp, esquinas = 0.dp, rellenar = true, forma = forma, id = c.id, resolucionMax = 512) }
}
