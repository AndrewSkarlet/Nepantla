package com.project.nepantla

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.Normalizer
import kotlin.math.roundToInt

// ---------- Selección múltiple en Biblioteca ----------
//
// Claves: "c<id>" para canciones y "a<nombre>" para álbumes.
@Stable
class SeleccionBiblioteca {
    val elegidos = mutableStateMapOf<String, Boolean>()
    var activa by mutableStateOf(false)
        private set

    fun contiene(clave: String) = elegidos.containsKey(clave)
    val cantidad: Int get() = elegidos.size

    fun empezar(clave: String) {
        elegidos.clear()
        elegidos[clave] = true
        activa = true
    }

    fun alternar(clave: String) {
        if (contiene(clave)) elegidos.remove(clave) else elegidos[clave] = true
        if (elegidos.isEmpty()) salir()
    }

    fun elegirTodos(claves: List<String>) {
        claves.forEach { elegidos[it] = true }
    }

    fun salir() {
        activa = false
        elegidos.clear()
    }
}

fun claveCancion(c: Cancion) = "c${c.id}"
fun claveAlbum(nombre: String) = "a$nombre"

// Panel inferior Expressive. No bloquea la lista: solo ocupa su propio espacio.
@Composable
fun PanelSeleccion(
    cantidad: Int,
    onSalir: () -> Unit,
    onSeleccionarTodo: () -> Unit,
    onAnadirALista: () -> Unit,
    onReproducirSiguiente: () -> Unit,
    onAgregarAFila: () -> Unit,
    onAutenticidad: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 16.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            Modifier
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp)
        ) {
            // Barrita
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 36.dp, height = 4.dp)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape)
            )
            Spacer(Modifier.height(12.dp))

            // Encabezado: X · "N seleccionado(s)" · Seleccionar todo
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(onClick = onSalir, shape = CircleShape, modifier = Modifier.size(44.dp)) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Salir de la selección")
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "$cantidad ${if (cantidad == 1) "seleccionado" else "seleccionados"}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "Toca para seleccionar",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onSeleccionarTodo, contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Text("Seleccionar todo", maxLines = 1, softWrap = false)
                }
            }

            Spacer(Modifier.height(14.dp))

            // Acciones en cuadrícula 2×2 de píldoras tonales
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PildoraAccion("Añadir a la lista", R.drawable.ic_playlist_add, onAnadirALista, Modifier.weight(1f))
                PildoraAccion("Reproducir siguiente", R.drawable.ic_play_next, onReproducirSiguiente, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PildoraAccion("Agregar a la fila", R.drawable.ic_queue_add, onAgregarAFila, Modifier.weight(1f))
                PildoraAccion("Authenticity", R.drawable.ic_verified, onAutenticidad, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PildoraAccion(texto: String, @DrawableRes icono: Int, onClick: () -> Unit, modifier: Modifier) {
    FilledTonalButton(
        onClick = onClick,
        shape = CircleShape,
        contentPadding = PaddingValues(horizontal = 14.dp),
        modifier = modifier.height(54.dp)
    ) {
        Icon(painterResource(icono), contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(texto, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
    }
}

// ---------- Índice alfabético A–Z ----------

private const val LETRAS = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ"

// Letra con la que se indexa un nombre: sin acentos, en mayúscula; lo que no
// empiece con letra (números, símbolos) va en "#"
fun letraIndice(nombre: String): Char {
    val c = nombre.trimStart().firstOrNull() ?: return '#'
    val base = Normalizer.normalize(c.toString(), Normalizer.Form.NFD).firstOrNull()?.uppercaseChar() ?: return '#'
    return if (base in 'A'..'Z') base else '#'
}

// Primera posición de cada letra (se calcula una vez por lista)
fun primerasPosiciones(nombres: List<String>): Map<Char, Int> {
    val mapa = HashMap<Char, Int>()
    nombres.forEachIndexed { i, n -> mapa.putIfAbsent(letraIndice(n), i) }
    return mapa
}

// Barra lateral A–Z: toque o arrastre vertical continuo; salta al instante, vibra
// suave al cambiar de letra y muestra una burbuja con la letra junto al dedo.
@Composable
fun IndiceAlfabetico(
    primeras: Map<Char, Int>,
    onSalto: suspend (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val hapticos = LocalHapticFeedback.current
    val densidad = LocalDensity.current
    val primerasActual by rememberUpdatedState(primeras)
    val onSaltoActual by rememberUpdatedState(onSalto)
    var alto by remember { mutableIntStateOf(1) }
    var letra by remember { mutableStateOf<Char?>(null) }
    var ultimaLetra by remember { mutableStateOf('A') } // La burbuja la sigue mostrando al desvanecerse
    var dedoY by remember { mutableFloatStateOf(0f) }

    // Índice para una letra; si no hay nada con esa letra, la siguiente que exista
    fun destino(l: Char): Int? {
        val desde = LETRAS.indexOf(l)
        for (k in desde until LETRAS.length) primerasActual[LETRAS[k]]?.let { return it }
        for (k in desde downTo 0) primerasActual[LETRAS[k]]?.let { return it }
        return null
    }

    fun tocar(y: Float) {
        dedoY = y.coerceIn(0f, alto.toFloat())
        val i = ((dedoY / alto) * LETRAS.length).toInt().coerceIn(0, LETRAS.length - 1)
        val nueva = LETRAS[i]
        if (nueva != letra) {
            letra = nueva
            ultimaLetra = nueva
            hapticos.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            destino(nueva)?.let { scope.launch { onSaltoActual(it) } }
        }
    }

    val fondoAlfa by animateFloatAsState(if (letra != null) 0.85f else 0f, label = "fondoIndice")

    Box(modifier) {
        Column(
            verticalArrangement = Arrangement.SpaceEvenly,
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxHeight()
                .width(24.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = fondoAlfa), CircleShape)
                .onSizeChanged { alto = it.height.coerceAtLeast(1) }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val abajo = awaitFirstDown()
                        abajo.consume()
                        tocar(abajo.position.y)
                        while (true) {
                            val evento = awaitPointerEvent()
                            val cambio = evento.changes.firstOrNull { it.id == abajo.id } ?: break
                            if (!cambio.pressed) break
                            cambio.consume()
                            tocar(cambio.position.y)
                        }
                        letra = null
                    }
                }
        ) {
            LETRAS.forEach { l ->
                Text(
                    l.toString(),
                    fontSize = 10.sp,
                    lineHeight = 10.sp,
                    fontWeight = if (l == letra) FontWeight.Black else FontWeight.SemiBold,
                    color = if (l == letra) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (primeras.containsKey(l)) 0.9f else 0.35f)
                )
            }
        }

        // Burbuja Expressive con la letra, a la izquierda del dedo
        val tamanoBurbuja = 60.dp
        AnimatedVisibility(
            visible = letra != null,
            enter = scaleIn(spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)) + fadeIn(),
            exit = scaleOut() + fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset {
                    val b = with(densidad) { tamanoBurbuja.toPx() }
                    IntOffset(
                        x = -with(densidad) { (24.dp + 18.dp).roundToPx() },
                        y = (dedoY - b / 2f).roundToInt()
                    )
                }
        ) {
            Box(
                Modifier
                    .size(tamanoBurbuja)
                    .graphicsLayer { shadowElevation = 8f; shape = FormaGalleta7; clip = false }
                    .background(MaterialTheme.colorScheme.primaryContainer, FormaGalleta7),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    ultimaLetra.toString(),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}
