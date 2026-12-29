package com.project.nepantla

import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.ui.platform.LocalContext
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

    // En la búsqueda y en la página del artista: lo que abarca «Seleccionar todo»
    var alcance: List<String> = emptyList()

    fun contiene(clave: String) = elegidos.containsKey(clave)
    val cantidad: Int get() = elegidos.size

    fun empezar(clave: String) {
        elegidos.clear()
        elegidos[clave] = true
        activa = true
    }

    // Mantener presionado: empieza la selección con esa, o la agrega o quita si ya hay una
    fun mantener(clave: String) {
        if (activa) alternar(clave) else empezar(clave)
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

class AccionDeSeleccion(@param:DrawableRes val icono: Int, val texto: String, val onClick: () -> Unit)

// Arriba, encima del título (rediseño, interfaz 0.35.0): cuántas van y lo que más se usa. Lo demás, en los tres puntos. Antes era un panel
// abajo que tapaba media pantalla y escondía el reproductor
@Composable
fun BarraDeSeleccion(titulo: String, acciones: List<AccionDeSeleccion>, mas: List<List<TarjetaOpcion>>, onSalir: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    var abierto by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(esquina(28)), color = c.primaryContainer, contentColor = c.onPrimaryContainer, shadowElevation = 6.dp,
        modifier = modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(60.dp).padding(horizontal = 6.dp)) {
            IconButton(onClick = onSalir) { Icon(painterResource(R.drawable.ic_close), "Dejar de elegir") }
            Text(
                titulo, Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            acciones.forEach { a -> IconButton(onClick = a.onClick) { Icon(painterResource(a.icono), a.texto) } }
            if (mas.any { it.isNotEmpty() }) IconButton(onClick = { abierto = true }) { Icon(painterResource(R.drawable.ic_more_vert), "Más opciones") }
        }
    }
    if (abierto) HojaDeOpciones(titulo, null, mas.map { g -> g.map { o -> o.copy(onClick = { abierto = false; o.onClick() }) } }, onCerrar = { abierto = false })
}

// «3 elegidas»; los álbumes, «3 elegidos»
internal fun textoDeElegidas(n: Int, masculino: Boolean = false) = "$n elegid${if (masculino) "o" else "a"}${if (n == 1) "" else "s"}"

// «Ir al álbum» del panel: solo si todo lo elegido es del mismo
@Composable
fun irAlAlbumDeLaSeleccion(seleccion: SeleccionBiblioteca, elegidas: () -> List<Cancion>, abrir: (String) -> Unit): (() -> Unit)? {
    val elegidasActual by rememberUpdatedState(elegidas)
    val album by remember(seleccion) { derivedStateOf { if (seleccion.activa) albumEnComun(elegidasActual()) else null } }
    return album?.let { clave -> { seleccion.salir(); abrir(clave) } }
}

// «Asignar EQ a esta canción»: solo con una canción elegida (un álbum de una pista no cuenta: se eligió el álbum)
@Composable
fun ecualizarLaSeleccion(seleccion: SeleccionBiblioteca, elegidas: () -> List<Cancion>, sonAlbumes: Boolean = false): (() -> Unit)? {
    val elegidasActual by rememberUpdatedState(elegidas)
    val abrir = LocalEcualizar.current
    val cancion by remember(seleccion) { derivedStateOf { if (seleccion.activa && seleccion.cantidad == 1) elegidasActual().singleOrNull() else null } }
    return cancion?.takeIf { !sonAlbumes }?.let { c -> { seleccion.salir(); abrir(DestinoEq.cancion(c)) } }
}

// El panel de selección de canciones con su animación y lo que hace igual en Inicio, Biblioteca y
// Álbum (reproducir después, a la fila, favoritos, audiolibro). Cada pantalla pone lo que cambia:
// qué se elige, «Seleccionar todo», a qué lista se añade, el botón rojo, ir al álbum y el EQ.
// Lo que recorre toda la selección se recalcula solo cuando cambia la selección o las marcas.
@Composable
fun BoxScope.PanelSeleccionCanciones(
    seleccion: SeleccionBiblioteca,
    elegidas: () -> List<Cancion>,
    acciones: AccionesReproductor,
    colecciones: Colecciones,
    onSeleccionarTodo: () -> Unit,
    onAnadirALista: (List<Cancion>) -> Unit,
    onEliminar: (() -> Unit)?,
    onIrAlAlbum: (() -> Unit)?,
    onEcualizar: (() -> Unit)?,
    singular: String = "pista",
    plural: String = "pistas",
    etiquetaEliminar: ((Int) -> String)? = null,
    // Se eligieron álbumes enteros: al enviarlos van también todas sus imágenes y las hojas .cue
    albumCompleto: Boolean = false,
    // De qué listas sale `elegidas`: si cambian, se recalcula aunque la selección sea la misma
    dependeDe: Array<out Any?> = emptyArray()
) {
    val context = LocalContext.current
    val elegidasActual by rememberUpdatedState(elegidas)
    val todosFavoritos by remember(seleccion, *dependeDe) {
        derivedStateOf { seleccion.activa && elegidasActual().let { l -> l.isNotEmpty() && l.all { colecciones.esFavorito(it.id) } } }
    }
    val sonAudiolibros by remember(seleccion, *dependeDe) { derivedStateOf { seleccion.activa && sonTodasAudiolibros(elegidasActual()) } }
    // PRUEBA (23 dic): Detalles y Compartir, solo con una canción elegida (un álbum de una pista no cuenta)
    val sola by remember(seleccion, *dependeDe) {
        derivedStateOf { if (seleccion.activa && seleccion.cantidad == 1) elegidasActual().singleOrNull() else null }
    }
    // Nepantla Red: qué se puede hacer con lo elegido entre los dos teléfonos, y si todo está en el otro
    val red = Telefonos.conexion.estado.collectAsState()
    val hayOtroTelefono by remember(seleccion, *dependeDe) { derivedStateOf { seleccion.activa && opcionesDeRed(elegidasActual(), red.value).isNotEmpty() } }
    val todasDeOtro by remember(seleccion, *dependeDe) {
        derivedStateOf { seleccion.activa && elegidasActual().let { l -> l.isNotEmpty() && l.all { com.project.nepantla.red.esUriRemota(it.uri) } } }
    }
    var enviando by remember { mutableStateOf<List<Cancion>?>(null) }
    enviando?.let { l -> HojaOtroTelefono(l, l.singleOrNull()?.titulo ?: textoPistas(l.size), albumCompleto) { enviando = null } }
    var detallesDe by remember { mutableStateOf<Cancion?>(null) }
    detallesDe?.let { c -> HojaDetalles(c, info = null, duracionMs = c.duracionMs) { detallesDe = null } }
    AnimatedVisibility(
        visible = seleccion.activa,
        enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = Modifier.align(Alignment.TopCenter)
    ) {
        val cuantas = seleccion.cantidad
        val masculino = singular == "álbum"
        // Los archivos de otro teléfono no se borran desde aquí; quitar de una lista sí se puede
        val borrar = onEliminar.takeUnless { todasDeOtro && etiquetaEliminar == null }
        BarraDeSeleccion(
            titulo = textoDeElegidas(cuantas, masculino),
            acciones = buildList {
                add(AccionDeSeleccion(R.drawable.ic_queue_add, "Agregar a la fila") {
                    val lista = elegidas()
                    acciones.agregarAFila(lista)
                    Toast.makeText(context, if (lista.size == 1) "Agregada a la fila" else "Agregadas a la fila", Toast.LENGTH_SHORT).show()
                    seleccion.salir()
                })
                add(AccionDeSeleccion(R.drawable.ic_playlist_add, "Agregar a una lista") { onAnadirALista(elegidas()); seleccion.salir() })
                if (borrar != null) add(AccionDeSeleccion(R.drawable.ic_delete, etiquetaEliminar?.invoke(cuantas) ?: "Eliminar $cuantas ${if (cuantas == 1) singular else plural}", borrar))
            },
            mas = listOf(
                listOf(
                    TarjetaOpcion("Elegir todo", R.drawable.ic_select_all, iconoFinal = null, onClick = onSeleccionarTodo),
                    TarjetaOpcion("Reproducir siguiente", R.drawable.ic_play_next, iconoFinal = null) {
                        val lista = elegidas()
                        acciones.reproducirSiguiente(lista)
                        Toast.makeText(context, acciones.avisoDeSiguiente(varias = lista.size > 1), Toast.LENGTH_SHORT).show()
                        seleccion.salir()
                    },
                    TarjetaOpcion(
                        if (todosFavoritos) "Quitar de favoritas" else "Agregar a favoritas",
                        if (todosFavoritos) R.drawable.ic_favorite else R.drawable.ic_favorite_border, iconoFinal = null
                    ) {
                        val lista = elegidas()
                        val quitar = lista.all { colecciones.esFavorito(it.id) }
                        colecciones.fijarFavoritos(lista.map { it.id }, favorito = !quitar)
                        Toast.makeText(context, (if (quitar) "Quitada" else "Agregada") + (if (lista.size == 1) "" else "s") + if (quitar) " de favoritas" else " a favoritas", Toast.LENGTH_SHORT).show()
                        seleccion.salir()
                    }
                ),
                buildList {
                    onIrAlAlbum?.let { add(TarjetaOpcion("Ir al álbum", R.drawable.ic_album, onClick = it)) }
                    onEcualizar?.let { add(TarjetaOpcion(ASIGNAR_EQ, R.drawable.ic_equalizer, onClick = it)) }
                    // Nepantla Red: solo con otro teléfono conectado
                    if (hayOtroTelefono) add(TarjetaOpcion("Enviar o guardar", R.drawable.ic_conectar) { enviando = elegidas(); seleccion.salir() })
                    // Con una sola: lo que trae el menú de una canción
                    sola?.takeIf { !masculino }?.let { c ->
                        add(TarjetaOpcion("Detalles", R.drawable.ic_info) { detallesDe = c; seleccion.salir() })
                        if (!todasDeOtro) add(TarjetaOpcion("Compartir", R.drawable.ic_share) { compartirArchivo(context, c); seleccion.salir() })
                    }
                    val libro = accionAudiolibro(context, sonAudiolibros, elegidas) { seleccion.salir() }
                    add(TarjetaOpcion(if (libro.quitar) "Quitar de audiolibros" else "Marcar como audiolibro", R.drawable.ic_audiobook, iconoFinal = null, onClick = libro.alPulsar))
                }
            ),
            onSalir = { seleccion.salir() }
        )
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
    // Al manipularlo la barra se ensancha y las letras cercanas al dedo crecen y se acercan (efecto «lupa»)
    val ancho by animateDpAsState(if (letra != null) 36.dp else 24.dp, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium), label = "anchoIndice")
    val posicionDedo = (dedoY / alto) * LETRAS.length - 0.5f
    // Además se despega de la orilla hacia el centro, con un pequeño rebote, para manipularla con comodidad
    val separacion by animateDpAsState(if (letra != null) 16.dp else 0.dp, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow), label = "separacionIndice")

    Box(modifier) {
        Column(
            verticalArrangement = Arrangement.SpaceEvenly,
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .offset { IntOffset(-separacion.roundToPx(), 0) }
                .fillMaxHeight()
                .width(ancho)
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
            LETRAS.forEachIndexed { indice, l ->
                // 0 lejos del dedo … 1 justo debajo
                val cercania = if (letra == null) 0f else (1f - kotlin.math.abs(indice - posicionDedo) / 3.5f).coerceIn(0f, 1f)
                val crecimiento by animateFloatAsState(cercania, spring(stiffness = Spring.StiffnessMedium), label = "lupaLetra")
                Text(
                    l.toString(),
                    fontSize = 10.sp,
                    lineHeight = 10.sp,
                    modifier = Modifier.graphicsLayer {
                        val e = 1f + 0.9f * crecimiento
                        scaleX = e; scaleY = e
                        translationX = -9.dp.toPx() * crecimiento
                    },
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
                        x = -with(densidad) { (ancho + separacion + 18.dp).roundToPx() },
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
