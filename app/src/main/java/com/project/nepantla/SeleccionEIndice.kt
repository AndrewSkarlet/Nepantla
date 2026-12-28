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

// Panel inferior Expressive. No bloquea la lista: solo ocupa su propio espacio.
//
// Dos estados:
//  · Expandido: encabezado + 4 píldoras + botón rojo Eliminar.
//  · Colapsado: tarjeta flotante compacta (solo encabezado). Pasa a este estado al
//    hacer scroll en la lista o al deslizar el panel hacia abajo; se vuelve a abrir
//    tocándolo o deslizándolo hacia arriba. Solo la X (o Atrás) cancela la selección.
@Composable
fun PanelSeleccion(
    cantidad: Int,
    singular: String,             // "pista" / "álbum"
    plural: String,               // "pistas" / "álbumes"
    expandido: Boolean,
    onCambiarExpandido: (Boolean) -> Unit,
    onSalir: () -> Unit,
    onSeleccionarTodo: () -> Unit,
    onAnadirALista: () -> Unit,
    onReproducirSiguiente: () -> Unit,
    onAgregarAFila: () -> Unit,
    todosFavoritos: Boolean,
    onFavoritos: () -> Unit,
    // null: sin botón final. En una lista no se borran archivos: la etiqueta cambia a «Quitar de la lista»
    onEliminar: (() -> Unit)?,
    modifier: Modifier = Modifier,
    etiquetaEliminar: ((Int) -> String)? = null,
    audiolibro: AccionAudiolibro? = null,
    // null: lo elegido es de varios álbumes, o ya se está en el suyo
    onIrAlAlbum: (() -> Unit)? = null,
    // null: hay más de una canción elegida
    onEcualizar: (() -> Unit)? = null,
    // PRUEBA (23 dic): Detalles y Compartir del menú de canción, con una sola elegida. null = no se muestran
    onDetalles: (() -> Unit)? = null,
    onCompartir: (() -> Unit)? = null,
    // null: no hay otro teléfono con quien enviar o guardar
    onOtroTelefono: (() -> Unit)? = null
) {
    val onCambiarActual by rememberUpdatedState(onCambiarExpandido)

    // Colapsar NO cambia su tamaño ni lo hace flotar: la hoja sigue de ancho completo,
    // pegada abajo y pasando por detrás de la barra de gestos; solo se esconden las
    // opciones, así que el encabezado "baja" y queda a la vista con aire abajo.
    Box(modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 16.dp,
            modifier = Modifier
                .fillMaxWidth()
                // Deslizar hacia abajo colapsa; hacia arriba expande
                .pointerInput(Unit) {
                    var total = 0f
                    detectVerticalDragGestures(
                        onDragStart = { total = 0f },
                        onVerticalDrag = { cambio, dy -> total += dy; cambio.consume() },
                        onDragEnd = {
                            if (total > 30f) onCambiarActual(false)
                            else if (total < -30f) onCambiarActual(true)
                        }
                    )
                }
                // Colapsado: tocar la tarjeta la vuelve a abrir
                .then(
                    if (!expandido) Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onCambiarActual(true) } else Modifier
                )
        ) {
            Column(
                Modifier
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp)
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
                    FilledTonalIconButton(onClick = onSalir, shape = CircleShape, modifier = Modifier.size(40.dp)) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Salir de la selección", modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    // weight(1f): se mide al final, así el botón de la derecha siempre cabe completo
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
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onSeleccionarTodo, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Icon(painterResource(R.drawable.ic_select_all), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Seleccionar todo", maxLines = 1, softWrap = false)
                    }
                }

                AnimatedVisibility(
                    visible = expandido,
                    enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                    exit = shrinkVertically(spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)) + fadeOut()
                ) {
                    Column {
                        Spacer(Modifier.height(16.dp))
                        // Acciones en cuadrícula 2×2 de píldoras tonales
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PildoraAccion("Agregar a la lista", R.drawable.ic_playlist_add, onAnadirALista, Modifier.weight(1f))
                            PildoraAccion("Reproducir siguiente", R.drawable.ic_play_next, onReproducirSiguiente, Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PildoraAccion("Agregar a la fila", R.drawable.ic_queue_add, onAgregarAFila, Modifier.weight(1f))
                            PildoraAccion(
                                if (todosFavoritos) "Quitar de favoritos" else "Agregar a favoritos",
                                if (todosFavoritos) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
                                onFavoritos,
                                Modifier.weight(1f)
                            )
                        }
                        if (onIrAlAlbum != null) {
                            Spacer(Modifier.height(10.dp))
                            PildoraAccion("Ir al álbum", R.drawable.ic_album, onIrAlAlbum, Modifier.fillMaxWidth())
                        }
                        if (onEcualizar != null) {
                            Spacer(Modifier.height(10.dp))
                            PildoraAccion(ASIGNAR_EQ, R.drawable.ic_equalizer, onEcualizar, Modifier.fillMaxWidth())
                        }
                        if (onOtroTelefono != null) {
                            Spacer(Modifier.height(10.dp))
                            PildoraAccion("Enviar o guardar", R.drawable.ic_conectar, onOtroTelefono, Modifier.fillMaxWidth())
                        }
                        // PRUEBA (23 dic): lo que el menú de canción tenía y el panel no
                        if (onDetalles != null) {
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                PildoraAccion("Detalles", R.drawable.ic_info, onDetalles, Modifier.weight(1f))
                                if (onCompartir != null) PildoraAccion("Compartir", R.drawable.ic_share, onCompartir, Modifier.weight(1f))
                            }
                        }
                        if (audiolibro != null) {
                            Spacer(Modifier.height(10.dp))
                            PildoraAccion(
                                if (audiolibro.quitar) "Quitar de audiolibros" else "Marcar como audiolibro",
                                R.drawable.ic_audiobook, audiolibro.alPulsar, Modifier.fillMaxWidth()
                            )
                        }
                        if (onEliminar != null) {
                            Spacer(Modifier.height(12.dp))
                            // Acción destructiva: rojo intenso
                            Button(
                                onClick = onEliminar,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                            ) {
                                Icon(painterResource(R.drawable.ic_delete), contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    etiquetaEliminar?.invoke(cantidad) ?: "Eliminar $cantidad ${if (cantidad == 1) singular else plural}",
                                    maxLines = 1,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PildoraAccion(texto: String, @DrawableRes icono: Int, onClick: () -> Unit, modifier: Modifier, habilitada: Boolean = true) {
    FilledTonalButton(
        onClick = onClick,
        enabled = habilitada,
        shape = CircleShape,
        contentPadding = PaddingValues(horizontal = 12.dp),
        modifier = modifier.height(52.dp)
    ) {
        Icon(painterResource(icono), contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(texto, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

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
    expandido: Boolean,
    onCambiarExpandido: (Boolean) -> Unit,
    onAlto: (Int) -> Unit,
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
        enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .onSizeChanged { onAlto(it.height) }
    ) {
        PanelSeleccion(
            cantidad = seleccion.cantidad,
            singular = singular,
            plural = plural,
            expandido = expandido,
            onCambiarExpandido = onCambiarExpandido,
            onSalir = { seleccion.salir() },
            onSeleccionarTodo = onSeleccionarTodo,
            onAnadirALista = {
                onAnadirALista(elegidas())
                seleccion.salir()
            },
            onReproducirSiguiente = {
                val lista = elegidas()
                acciones.reproducirSiguiente(lista)
                Toast.makeText(context, acciones.avisoDeSiguiente(varias = lista.size > 1), Toast.LENGTH_SHORT).show()
                seleccion.salir()
            },
            onAgregarAFila = {
                val lista = elegidas()
                acciones.agregarAFila(lista)
                Toast.makeText(context, if (lista.size == 1) "Agregada a la fila" else "Agregadas a la fila", Toast.LENGTH_SHORT).show()
                seleccion.salir()
            },
            todosFavoritos = todosFavoritos,
            onFavoritos = {
                val lista = elegidas()
                val quitar = lista.all { colecciones.esFavorito(it.id) }
                colecciones.fijarFavoritos(lista.map { it.id }, favorito = !quitar)
                Toast.makeText(context, (if (quitar) "Quitada" else "Agregada") + (if (lista.size == 1) "" else "s") + if (quitar) " de favoritos" else " a favoritos", Toast.LENGTH_SHORT).show()
                seleccion.salir()
            },
            // Los archivos de otro teléfono no se borran desde aquí; quitar de una lista sí se puede
            onEliminar = onEliminar.takeUnless { todasDeOtro && etiquetaEliminar == null },
            etiquetaEliminar = etiquetaEliminar,
            onOtroTelefono = if (hayOtroTelefono) ({ enviando = elegidas(); seleccion.salir() }) else null,
            onIrAlAlbum = onIrAlAlbum,
            onEcualizar = onEcualizar,
            onDetalles = sola?.takeIf { singular == "pista" }?.let { c -> { detallesDe = c; seleccion.salir() } },
            onCompartir = sola?.takeIf { singular == "pista" && !todasDeOtro }?.let { c -> { compartirArchivo(context, c); seleccion.salir() } },
            audiolibro = accionAudiolibro(context, sonAudiolibros, elegidas) { seleccion.salir() }
        )
    }
}

// Al hacer scroll en la lista de fondo, el panel se colapsa (no se cancela la selección)
@Composable
fun rememberColapsarAlDesplazar(activo: Boolean, onColapsar: () -> Unit): androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
    val activoActual by rememberUpdatedState(activo)
    val onColapsarActual by rememberUpdatedState(onColapsar)
    return remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                if (activoActual && kotlin.math.abs(available.y) > 2f) onColapsarActual()
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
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
