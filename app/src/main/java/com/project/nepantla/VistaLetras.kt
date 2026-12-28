package com.project.nepantla

import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Animatable
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private const val DURACION_CASCADA = 900f

// Lo ya cantado se ve pleno y lo que falta, tenue; la palabra en curso se va encendiendo
internal fun cantado(palabras: List<Palabra>, posicionMs: Long, color: Color): AnnotatedString = buildAnnotatedString {
    palabras.forEach { p ->
        withStyle(SpanStyle(color = color.copy(alpha = 0.35f + 0.65f * avancePalabra(p, posicionMs)))) { append(p.texto) }
    }
}

private class EstadoLetra(val cargando: Boolean, val letra: Letra?)

// Letra de la canción actual. Ocupa el lugar de la portada; arriba y abajo el texto
// se desvanece para que no se vea cortado.
@Composable
fun VistaLetras(
    cancion: Cancion?,
    estado: EstadoReproductor,
    acciones: AccionesReproductor,
    modifier: Modifier = Modifier,
    // false mientras se va (ya suena otra): se queda quieta y no sigue la posición nueva
    activa: Boolean = true
) {
    val sigueActiva by rememberUpdatedState(activa)
    val context = LocalContext.current
    var intento by remember { mutableIntStateOf(0) }
    val guardada = letraRecordada(cancion?.id)
    val carga by produceState(EstadoLetra(guardada == null, guardada), cancion?.id, intento) {
        value = letraRecordada(cancion?.id).let { EstadoLetra(it == null, it) }
        value = EstadoLetra(false, cancion?.let { buscarLetra(context, it) })
    }
    // Carpeta que se autoriza para leer los .lrc (la misma lista de Ajustes > Biblioteca)
    val elegir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { arbol ->
        if (arbol != null) {
            CarpetasMusica.agregar(context, arbol)
            BibliotecaCompartida.de(context).actualizar()
            Toast.makeText(context, "Carpeta agregada", Toast.LENGTH_SHORT).show()
            intento++
        }
    }

    val fundido = modifier
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            drawRect(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.16f to Color.Black,
                    0.80f to Color.Black,
                    1f to Color.Transparent
                ),
                blendMode = BlendMode.DstIn
            )
        }

    val letra = carga.letra
    if (letra == null) {
        Column(
            modifier.padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (carga.cargando) {
                CircularProgressIndicator()
            } else {
                Text("Sin letra", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "No hay un archivo .lrc o .ttml ni letra incrustada. Para leerlos, autoriza la carpeta donde está tu música.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(16.dp))
                FilledTonalButton(onClick = { runCatching { elegir.launch(null) } }) { Text("Elegir carpeta") }
            }
        }
        return
    }

    val lista = remember(letra) { androidx.compose.foundation.lazy.LazyListState() }
    // Solo se recompone cuando cambia la línea, no en cada sondeo de posición
    val actual by remember(letra) {
        var ultima = -1
        derivedStateOf {
            if (sigueActiva && letra.sincronizada) {
                ultima = lineaActual(letra.lineas, (estado.progreso * estado.duracionMs).toLong() + 200)
            }
            ultima
        }
    }
    // Al cambiar de línea, la lista salta a su sitio y cada línea «alcanza» ese salto
    // con un pequeño retraso según su distancia: suben en cascada.
    val reloj = remember(letra) { Animatable(DURACION_CASCADA) }
    var salto by remember(letra) { mutableFloatStateOf(0f) }
    // Palabra por palabra necesita la posición en cada cuadro: entre un sondeo y el
    // siguiente (250 ms) se avanza con el reloj de la pantalla
    var colocada by remember(letra) { mutableStateOf(false) }
    val porPalabra = remember(letra) { letra.lineas.any { it.palabras.isNotEmpty() || it.coros.isNotEmpty() } }
    val posicion = remember(letra) { mutableLongStateOf((estado.progreso * estado.duracionMs).toLong()) }
    if (porPalabra) {
        LaunchedEffect(letra, estado.progreso, estado.reproduciendo) {
            val base = (estado.progreso * estado.duracionMs).toLong()
            posicion.longValue = base
            if (!estado.reproduciendo) return@LaunchedEffect
            val inicio = withFrameMillis { it }
            while (true) {
                withFrameMillis { posicion.longValue = base + ((it - inicio) * estado.velocidad).toLong().coerceAtMost(500) }
            }
        }
    }
    val hayDueto = remember(letra) { letra.lineas.any { it.voz == 2 } }
    // Hasta que la línea actual está en su sitio no se muestra (evita el salto inicial)
    val aparicion by animateFloatAsState(
        if (colocada || !letra.sincronizada) 1f else 0f, tween(300), label = "aparicionLetra"
    )
    BoxWithConstraints(fundido.graphicsLayer { alpha = aparicion }) {
        // Media altura libre arriba y abajo: la primera y la última también quedan al centro
        val medio = maxHeight / 2
        LaunchedEffect(letra, actual, maxHeight) {
            if (!letra.sincronizada || (colocada && lista.isScrollInProgress)) return@LaunchedEffect
            val destino = actual.coerceAtLeast(0)
            fun distanciaAlCentro(): Float? {
                val info = lista.layoutInfo
                val item = info.visibleItemsInfo.firstOrNull { it.index == destino } ?: return null
                return item.offset + item.size / 2f - (info.viewportStartOffset + info.viewportEndOffset) / 2f
            }
            val delta = distanciaAlCentro()
            if (!colocada || delta == null) {
                // Primera vez o salto lejano: se coloca sin cascada
                lista.scrollToItem(destino)
                withFrameNanos { }
                distanciaAlCentro()?.let { lista.scrollBy(it) }
                colocada = true
            } else {
                reloj.snapTo(0f)
                salto = lista.scrollBy(delta)
                reloj.animateTo(DURACION_CASCADA, tween(DURACION_CASCADA.toInt(), easing = LinearEasing))
            }
        }
        LazyColumn(
            state = lista,
            contentPadding = PaddingValues(
                top = if (letra.sincronizada) medio else 48.dp,
                bottom = if (letra.sincronizada) medio else 72.dp
            ),
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(letra.lineas) { i, linea ->
                val color by animateColorAsState(
                    MaterialTheme.colorScheme.onSurface.copy(
                        alpha = when {
                            !letra.sincronizada -> 0.9f
                            i == actual -> 1f
                            i < actual -> 0.25f
                            else -> 0.55f
                        }
                    ),
                    tween(250), label = "lineaLetra"
                )
                // La línea que suena crece un poco
                val escala by animateFloatAsState(
                    if (!letra.sincronizada || i == actual) 1f else 0.93f,
                    spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow), label = "escalaLetra"
                )
                val suena = letra.sincronizada && i == actual
                val derecha = linea.voz == 2
                val base = MaterialTheme.colorScheme.onSurface
                Column(
                    horizontalAlignment = if (derecha) Alignment.End else Alignment.Start,
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val retraso = (i - actual + 2).coerceIn(0, 8) * 45f
                            val f = ((reloj.value - retraso) / 520f).coerceIn(0f, 1f)
                            translationY = salto * (1f - FastOutSlowInEasing.transform(f))
                            scaleX = escala
                            scaleY = escala
                            transformOrigin = TransformOrigin(if (derecha) 1f else 0f, 0.5f)
                        }
                        .clickable(enabled = letra.sincronizada && estado.duracionMs > 0) {
                            acciones.buscar((linea.tiempoMs.toFloat() / estado.duracionMs).coerceIn(0f, 1f))
                        }
                        // En un dueto cada voz deja libre el lado de la otra
                        .padding(
                            start = if (hayDueto && derecha) 64.dp else 24.dp,
                            end = if (hayDueto && !derecha) 64.dp else 24.dp,
                            top = if (letra.sincronizada) 14.dp else 6.dp,
                            bottom = if (letra.sincronizada) 14.dp else 6.dp
                        )
                ) {
                    Text(
                        // Línea vacía con tiempo = pausa instrumental
                        if (suena && linea.palabras.isNotEmpty()) cantado(linea.palabras, posicion.longValue, base)
                        else AnnotatedString(linea.texto.ifEmpty { if (letra.sincronizada) "♪" else "" }),
                        style = if (letra.sincronizada) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = color,
                        textAlign = if (derecha) TextAlign.End else TextAlign.Start
                    )
                    if (linea.coros.isNotEmpty()) {
                        Text(
                            if (suena) cantado(linea.coros, posicion.longValue, base)
                            else AnnotatedString(linea.coros.joinToString("") { it.texto }),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = color.copy(alpha = color.alpha * 0.8f),
                            textAlign = if (derecha) TextAlign.End else TextAlign.Start,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
        }
    }
}
