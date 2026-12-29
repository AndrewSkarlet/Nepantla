package com.project.nepantla

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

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
private val ASOMA = 56.dp
private val ENTRE = 8.dp
private val BOTON = 78.dp

// La tarjeta con una muesca abajo a la derecha, donde va el botón. Las medidas son las de la propuesta, para cualquier ancho
internal fun trazoConMuesca(ancho: Float): String {
    fun x(desdeLaDerecha: Float) = String.format(Locale.ROOT, "%.2f", ancho - desdeLaDerecha)
    return "M28 0H${x(28f)}A28 28 0 0 1 ${x(0f)} 28V145.85A10 10 0 0 1 ${x(14.04f)} 155A47 47 0 0 0 ${x(76.4f)} 216.1A10 10 0 0 1 ${x(85.6f)} 230H28A28 28 0 0 1 0 202V28A28 28 0 0 1 28 0Z"
}

private object FormaConMuesca : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val camino = PathParser().parsePathString(trazoConMuesca(size.width / density.density)).toPath().asAndroidPath()
        camino.transform(android.graphics.Matrix().apply { setScale(density.density, density.density) })
        return Outline.Generic(camino.asComposePath())
    }
}

@Composable
internal fun CarruselDeMezclas(mezclas: List<MezclaDeInicio>, onReproducir: (MezclaDeInicio) -> Unit, onAbrir: (MezclaDeInicio) -> Unit) {
    if (mezclas.isEmpty()) return
    val alcance = rememberCoroutineScope()
    // Con varias da la vuelta: detrás de la última siempre asoma otra. Si cambia cuántas hay, vuelve a la de hoy
    key(mezclas.size) {
        val varias = mezclas.size > 1
        val paginas = rememberPagerState(initialPage = if (varias) mezclas.size * VUELTAS / 2 else 0) { if (varias) mezclas.size * VUELTAS else 1 }
        HorizontalPager(
            paginas, Modifier.height(ALTO + 8.dp),
            contentPadding = PaddingValues(start = 16.dp, end = if (varias) 16.dp + ASOMA + ENTRE else 16.dp), pageSpacing = ENTRE, verticalAlignment = Alignment.Top
        ) { i ->
            val mezcla = mezclas[i % mezclas.size]
            Box(Modifier.fillMaxSize()) {
                // Lejos de su sitio solo se ve su portada, en la tira que asoma
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - lejos(paginas, i) }) {
                    TarjetaDeMezcla(mezcla, activa = paginas.settledPage == i, onReproducir = { onReproducir(mezcla) }, onAbrir = { onAbrir(mezcla) })
                }
                if (varias && paginas.settledPage != i || paginas.isScrollInProgress && varias) Box(
                    Modifier.width(ASOMA).height(ALTO).graphicsLayer { alpha = lejos(paginas, i) }.clip(RoundedCornerShape(esquina(28)))
                        .then(
                            if (paginas.settledPage == i) Modifier
                            else Modifier.clickable(onClickLabel = "Ver esta mezcla") { alcance.launch { paginas.animateScrollToPage(i) } }
                                .semantics { contentDescription = mezcla.titulo }
                        )
                ) { Caratula(mezcla.titulo, tamano = ALTO, esquinas = 0.dp, rellenar = true, id = mezcla.canciones.firstOrNull()?.id, resolucionMax = 512) }
            }
        }
    }
}

private const val VUELTAS = 1000

private fun lejos(paginas: PagerState, i: Int): Float = abs(paginas.currentPage - i + paginas.currentPageOffsetFraction).coerceIn(0f, 1f)

@Composable
private fun TarjetaDeMezcla(mezcla: MezclaDeInicio, activa: Boolean, onReproducir: () -> Unit, onAbrir: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val portadas = remember(mezcla.canciones) { portadasDeMezcla(mezcla.canciones) }
    Box(
        Modifier.fillMaxWidth().height(ALTO).clip(FormaConMuesca)
            .background(Brush.verticalGradient(listOf(c.primaryContainer, lerp(c.primaryContainer, c.background, 0.35f))))
            .then(if (activa) Modifier.clickable(onClickLabel = "Abrir ${mezcla.titulo}", onClick = onAbrir) else Modifier)
    ) {
        // Las chicas van contra la orilla derecha, y la grande ocupa lo que queda: así cabe en cualquier ancho
        Box(Modifier.fillMaxWidth().padding(end = 91.dp).height(162.dp), contentAlignment = Alignment.TopCenter) {
            Portada(portadas.getOrNull(0), Modifier.offset(y = (-3).dp).size(164.dp), FormaArtista)
        }
        portadas.getOrNull(1)?.let { Portada(it, Modifier.align(Alignment.TopEnd).offset(x = (-17).dp, y = (-14).dp).size(74.dp), FormasExpresivas[1]) }
        portadas.getOrNull(2)?.let { Portada(it, Modifier.align(Alignment.TopEnd).offset(x = (-13).dp, y = 72.dp).size(74.dp), FormasExpresivas[1]) }
        Column(Modifier.align(Alignment.TopStart).padding(start = 18.dp, end = 92.dp, top = 172.dp).fillMaxWidth()) {
            Text(mezcla.titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = c.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(artistasDeMezcla(mezcla.canciones), style = MaterialTheme.typography.bodyMedium, color = c.onPrimaryContainer.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    Box(Modifier.fillMaxWidth().fillMaxHeight()) {
        // Fuera del recorte de la tarjeta: sobresale un poco de la muesca
        Box(
            Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = 159.dp).size(BOTON)
                .presionable(onClick = { if (activa) onReproducir() }, interaccion = remember { MutableInteractionSource() }, forma = FormaArtista)
                .background(c.primary),
            contentAlignment = Alignment.Center
        ) { Icon(painterResource(R.drawable.ic_play), "Reproducir ${mezcla.titulo}", Modifier.size(28.dp), tint = c.onPrimary) }
    }
}

@Composable
private fun Portada(c: Cancion?, modifier: Modifier, forma: Shape) {
    if (c != null) Box(modifier) { Caratula(c.titulo, tamano = 164.dp, esquinas = 0.dp, rellenar = true, forma = forma, id = c.id, resolucionMax = 512) }
}
