package com.project.nepantla

import androidx.compose.runtime.produceState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.HorizontalDivider
import android.widget.Toast
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import kotlin.math.roundToInt
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// ---------- Burbujas y botones ----------

@Composable
fun BurbujaColeccion(
    titulo: String,
    detalle: String,
    @DrawableRes icono: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colores = MaterialTheme.colorScheme
    Surface(
        color = colores.secondaryContainer,
        shape = CircleShape,
        modifier = modifier
            .height(56.dp)
            .presionable(onClick = onClick, forma = CircleShape)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Surface(color = colores.secondary, shape = CircleShape, modifier = Modifier.size(40.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painterResource(icono),
                        contentDescription = null,
                        tint = colores.onSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column {
                // Tres burbujas en una fila: una sola línea, con puntos suspensivos si no cabe
                Text(titulo, fontWeight = FontWeight.SemiBold, color = colores.onSecondaryContainer,
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(
                    detalle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colores.onSecondaryContainer.copy(alpha = 0.75f),
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }
        }
    }
}

// Si onAtras es null no hay botón de atrás y el título sale grande, como
// encabezado principal de una pestaña (por ejemplo, Playlist).
@Composable
internal fun EncabezadoConAtras(titulo: String, onAtras: (() -> Unit)?, derecha: @Composable () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(
                start = if (onAtras != null) 8.dp else 20.dp,
                end = 16.dp,
                top = if (onAtras != null) 16.dp else 20.dp,
                bottom = 8.dp
            )
    ) {
        if (onAtras != null) {
            IconButton(onClick = onAtras) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = "Atrás")
            }
        }
        Text(
            titulo,
            style = if (onAtras != null) MaterialTheme.typography.headlineMedium
            else MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        derecha()
    }
}

// ---------- Sub-vistas: favoritos, listas y una lista ----------

@Composable
fun VistaCanciones(
    titulo: String,
    lista: List<Cancion>,
    vacio: String,
    acciones: AccionesReproductor,
    onAtras: () -> Unit,
    onMantener: (Cancion) -> Unit,
    accionExtra: (@Composable () -> Unit)? = null
) {
    Column(Modifier.fillMaxSize()) {
        EncabezadoConAtras(titulo, onAtras) {
            accionExtra?.invoke()
            if (lista.isNotEmpty()) {
                BotonBurbuja(R.drawable.ic_shuffle, "Reproducción mixta") { acciones.mezclar(lista) }
            }
        }
        if (lista.isEmpty()) {
            MensajeSuave(vacio)
        } else {
            LazyColumn(
                contentPadding = PaddingValues(top = 4.dp, bottom = EspacioFinal),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                itemsIndexed(lista, key = { _, c -> c.id }) { i, c ->
                    FilaCancionAgrupada(
                        c,
                        posicion = i,
                        total = lista.size,
                        favorito = false,
                        onClick = { acciones.reproducir(lista, i) },
                        onMantener = { onMantener(c) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VistaListas(
    colecciones: Colecciones,
    porId: Map<Long, Cancion>,
    acciones: AccionesReproductor,
    onAbrir: (String) -> Unit,
    onNueva: () -> Unit,
    onAtras: (() -> Unit)?,
    titulo: String = "Listas",
    estado: androidx.compose.foundation.lazy.grid.LazyGridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
) {
    val context = LocalContext.current
    var borrando by remember { mutableStateOf<List<String>?>(null) }
    var editando by remember { mutableStateOf<String?>(null) }
    // Selección múltiple: pulsación larga en una lista
    var elegidas by remember { mutableStateOf(setOf<String>()) }
    val seleccionando = elegidas.isNotEmpty()
    val nombres = colecciones.listas.keys.sortedBy { it.lowercase() }
    val veces = remember { Historial.veces(context) }
    val automaticas = remember(porId, colecciones.favoritos) {
        listOf(LISTA_FAVORITAS, LISTA_MAS_ESCUCHADAS).map { it to cancionesDeLista(it, porId, colecciones, veces) }
    }
    val todas = remember(nombres) { listOf(LISTA_FAVORITAS, LISTA_MAS_ESCUCHADAS) + nombres }
    fun cancionesElegidas() = elegidas.flatMap { cancionesDeLista(it, porId, colecciones, veces) }.distinctBy { it.id }
    fun alternar(clave: String) { elegidas = if (clave in elegidas) elegidas - clave else elegidas + clave }

    // Con la selección activa se esconden el mini reproductor y la barra, como en Biblioteca
    LaunchedEffect(seleccionando) { EstadoUI.seleccionActiva = seleccionando }
    DisposableEffect(Unit) { onDispose { EstadoUI.seleccionActiva = false } }
    AtrasEnPestana(enabled = seleccionando) { elegidas = emptySet() }
    // Si una lista elegida se borra o cambia de nombre, sale de la selección
    LaunchedEffect(nombres) { elegidas = elegidas.filter { it.startsWith(PREFIJO_AUTO) || it in nombres }.toSet() }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            EncabezadoConAtras(titulo, onAtras)
            LazyVerticalGrid(
                state = estado,
                columns = GridCells.Fixed(2),
                // Abajo queda sitio para el botón flotante o para el panel de selección
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = if (seleccionando) 330.dp else EspacioFinal + 80.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                items(automaticas, key = { it.first }) { (clave, pistas) ->
                    CuadroLista(
                        nombre = tituloDeLista(clave),
                        detalle = "Automática · ${pistas.size}",
                        idPortada = pistas.firstOrNull()?.id,
                        icono = if (clave == LISTA_FAVORITAS) R.drawable.ic_favorite else R.drawable.ic_stats,
                        seleccionando = seleccionando,
                        seleccionada = clave in elegidas,
                        onClick = { if (seleccionando) alternar(clave) else onAbrir(clave) },
                        onMantener = { alternar(clave) },
                        modifier = Modifier.animateItem()
                    )
                }
                items(nombres, key = { it }) { nombre ->
                    val ids = colecciones.listas[nombre] ?: emptyList()
                    CuadroLista(
                        nombre = nombre,
                        detalle = "${ids.size} canciones",
                        idPortada = rememberPrimeraDeLista(nombre, ids, porId, colecciones.orden(nombre)),
                        icono = R.drawable.ic_playlist,
                        propia = rememberPortadaLista(nombre),
                        seleccionando = seleccionando,
                        seleccionada = nombre in elegidas,
                        onClick = { if (seleccionando) alternar(nombre) else onAbrir(nombre) },
                        onMantener = { alternar(nombre) },
                        modifier = Modifier.animateItem()
                    )
                }
            }
        }
        // Flotante: por encima del mini reproductor y de la barra de navegación
        androidx.compose.animation.AnimatedVisibility(
            visible = !seleccionando,
            enter = androidx.compose.animation.scaleIn() + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.scaleOut() + androidx.compose.animation.fadeOut(),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = EspacioFinal + 8.dp)
        ) {
            androidx.compose.material3.FloatingActionButton(onClick = onNueva, shape = CircleShape) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = "Nueva lista")
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = seleccionando,
            enter = androidx.compose.animation.slideInVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { it } + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.slideOutVertically { it } + androidx.compose.animation.fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            val propias = elegidas.filter { !it.startsWith(PREFIJO_AUTO) }
            PanelListas(
                cantidad = elegidas.size,
                onSalir = { elegidas = emptySet() },
                onSeleccionarTodo = { elegidas = todas.toSet() },
                onReproducir = { cancionesElegidas().let { if (it.isNotEmpty()) acciones.reproducir(it, 0) }; elegidas = emptySet() },
                onReproducirSiguiente = {
                    acciones.reproducirSiguiente(cancionesElegidas())
                    Toast.makeText(context, "Sonarán después de la canción actual", Toast.LENGTH_SHORT).show()
                    elegidas = emptySet()
                },
                onAgregarAFila = {
                    acciones.agregarAFila(cancionesElegidas())
                    Toast.makeText(context, "Agregadas a la fila", Toast.LENGTH_SHORT).show()
                    elegidas = emptySet()
                },
                onEditar = propias.singleOrNull()?.takeIf { elegidas.size == 1 }?.let { n -> { editando = n } },
                borrables = propias.size,
                onBorrar = { borrando = propias }
            )
        }
    }

    editando?.let { nombre ->
        EditarLista(nombre, porId, colecciones, onRenombrada = {}, onCerrar = { editando = null; elegidas = emptySet() })
    }
    borrando?.let { aBorrar ->
        AlertDialog(
            onDismissRequest = { borrando = null },
            title = { BarrasDeHoja(ajustarBordes = false); Text(if (aBorrar.size == 1) "¿Borrar \"${aBorrar.first()}\"?" else "¿Borrar ${aBorrar.size} listas?") },
            text = { Text("Las canciones no se borran del teléfono, solo la lista.") },
            confirmButton = {
                TextButton(onClick = {
                    aBorrar.forEach { colecciones.borrarLista(it); PortadasListas.borrar(context, it) }
                    borrando = null
                    elegidas = emptySet()
                }) { Text("Borrar") }
            },
            dismissButton = { TextButton(onClick = { borrando = null }) { Text("Cancelar") } }
        )
    }
}

// Listas que se arman solas. La clave empieza con «auto:» para no chocar con las tuyas
internal const val PREFIJO_AUTO = "auto:"
internal const val LISTA_FAVORITAS = "auto:favoritas"
internal const val LISTA_MAS_ESCUCHADAS = "auto:escuchadas"

internal fun tituloDeLista(clave: String) = when (clave) {
    LISTA_FAVORITAS -> "Favoritas"
    LISTA_MAS_ESCUCHADAS -> "Más escuchadas"
    else -> clave
}

internal fun cancionesDeLista(
    clave: String, porId: Map<Long, Cancion>, colecciones: Colecciones, veces: Map<Long, Int>
): List<Cancion> = when (clave) {
    LISTA_FAVORITAS -> colecciones.favoritos.mapNotNull { porId[it] }.sortedBy { it.titulo.lowercase() }
    LISTA_MAS_ESCUCHADAS -> veces.entries.sortedByDescending { it.value }.mapNotNull { porId[it.key] }.take(50)
    else -> (colecciones.listas[clave] ?: emptyList()).mapNotNull { porId[it] }
}

// La primera canción de la lista según el orden que tiene (la portada sigue a ese orden)
@Composable
private fun rememberPrimeraDeLista(nombre: String, ids: List<Long>, porId: Map<Long, Cancion>, orden: CriterioOrden): Long? {
    val context = LocalContext.current
    val pistas = remember(ids, porId) { ids.mapNotNull { porId[it] } }
    if (orden == CriterioOrden.PERSONALIZADO) return pistas.firstOrNull()?.id
    val veces = remember(nombre, ids) { Historial.veces(context) }
    val recientes = remember(nombre, ids) { Historial.recientes(context) }
    val extras by produceState(emptyMap<Long, ExtrasCancion>(), pistas, orden) {
        value = if (orden.necesitaExtras) leerExtras(context, pistas.map { it.id }) else emptyMap()
    }
    return remember(pistas, orden, extras) { ordenarCanciones(pistas, orden, extras, veces, recientes).firstOrNull()?.id }
}

// Cuadro de una lista, igual que los álbumes de la cuadrícula
@Composable
private fun CuadroLista(
    nombre: String,
    detalle: String,
    idPortada: Long?,
    @DrawableRes icono: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onMantener: (() -> Unit)? = null,
    propia: ImageBitmap? = null,
    seleccionando: Boolean = false,
    seleccionada: Boolean = false
) {
    val interaccion = remember { MutableInteractionSource() }
    val esquinas = esquinasAlPresionar(interaccion, normal = if (seleccionada) 30.dp else 18.dp, presionado = 36.dp)
    val escala by animateFloatAsState(if (seleccionada) 0.9f else 1f, label = "escalaListaElegida")
    Column(modifier.tocable(interaccion, onClick = onClick, onLongClick = onMantener)) {
        Box(
            Modifier
                .aspectRatio(1f)
                .graphicsLayer { scaleX = escala; scaleY = escala }
                .ondaEn(interaccion, RoundedCornerShape(esquinas))
        ) {
            if (propia != null) {
                Image(propia, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(esquinas)))
            } else if (idPortada != null) {
                Caratula(nombre, tamano = 160.dp, esquinas = esquinas, rellenar = true, id = idPortada, resolucionMax = 256)
            } else {
                Box(
                    Modifier.fillMaxSize().clip(RoundedCornerShape(esquinas)).background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(painterResource(icono), null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
            MarcaSeleccion(seleccionada, Modifier.align(Alignment.TopEnd).padding(8.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(nombre, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
        Text(detalle, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// Una lista abierta se ve como un álbum
@Composable
fun VistaDeLista(
    clave: String,
    porId: Map<Long, Cancion>,
    colecciones: Colecciones,
    acciones: AccionesReproductor,
    onAtras: () -> Unit,
    onAnadirALista: (List<Cancion>) -> Unit,
    onMantener: (Cancion) -> Unit,
    onRenombrada: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val automatica = clave.startsWith(PREFIJO_AUTO)
    var editando by remember { mutableStateOf(false) }
    val propia = if (automatica) null else rememberPortadaLista(clave)
    var eligiendoOrden by remember { mutableStateOf(false) }
    // Las automáticas recuerdan el orden solo mientras la pantalla está abierta
    var ordenAuto by remember(clave) { mutableStateOf(if (clave == LISTA_MAS_ESCUCHADAS) CriterioOrden.MAS_REPRODUCIDAS else CriterioOrden.TITULO) }
    val orden = if (automatica) ordenAuto else colecciones.orden(clave)
    val basePistas = remember(clave, colecciones.listas, colecciones.favoritos, porId) {
        cancionesDeLista(clave, porId, colecciones, Historial.veces(context))
    }
    val veces = remember(clave, basePistas) { Historial.veces(context) }
    val recientes = remember(clave, basePistas) { Historial.recientes(context) }
    val extras by produceState(emptyMap<Long, ExtrasCancion>(), basePistas, orden) {
        value = if (orden.necesitaExtras) leerExtras(context, basePistas.map { it.id }) else emptyMap()
    }
    val pistas = remember(basePistas, orden, extras) { ordenarCanciones(basePistas, orden, extras, veces, recientes) }
    if (pistas.isEmpty()) {
        VistaCanciones(
            titulo = tituloDeLista(clave),
            lista = pistas,
            vacio = when (clave) {
                LISTA_FAVORITAS -> "Toca dos veces una portada en el reproductor para marcarla como favorita"
                LISTA_MAS_ESCUCHADAS -> "Aquí aparecerá lo que más escuches"
                else -> "Mantén presionada cualquier canción en Biblioteca para agregarla a esta lista"
            },
            acciones = acciones,
            onAtras = onAtras,
            onMantener = onMantener,
            accionExtra = if (automatica) null else ({
                BotonBurbuja(R.drawable.ic_edit, "Editar lista") { editando = true }
            })
        )
    } else {
        PantallaAlbum(
            album = tituloDeLista(clave),
            pistas = pistas,
            acciones = acciones,
            onAtras = onAtras,
            onAnadirALista = onAnadirALista,
            colecciones = colecciones,
            subtituloLista = if (automatica) "Lista automática" else "Lista",
            onPedirOrden = { eligiendoOrden = true },
            onQuitarDeLista = if (automatica) null else ({ quitadas -> colecciones.quitarDeLista(clave, quitadas.map { it.id }) }),
            portadaPropia = propia,
            // Las automáticas no se editan ni reciben canciones
            onEditar = if (automatica) null else ({ editando = true })
        )
    }
    if (editando) EditarLista(clave, porId, colecciones, onRenombrada = onRenombrada, onCerrar = { editando = false })
    if (eligiendoOrden) {
        HojaOrdenLista(
            actual = orden,
            subtitulo = tituloDeLista(clave),
            onElegir = { if (automatica) ordenAuto = it else colecciones.fijarOrden(clave, it) },
            onCerrar = { eligiendoOrden = false }
        )
    }
}

// ---------- Menú de canción y diálogo de lista nueva ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MenuCancion(
    cancion: Cancion,
    colecciones: Colecciones,
    listaActual: String?,
    onCerrar: () -> Unit,
    onNuevaLista: () -> Unit,
    onAgregado: (String) -> Unit,
    acciones: AccionesReproductor? = null
) {
    val context = LocalContext.current
    val esFav = colecciones.esFavorito(cancion.id)

    // Los íconos del menú se pintan con el color de la portada de la canción
    val base = MaterialTheme.colorScheme
    val oscuro = base.onSurface.luminance() > 0.5f
    val semilla = rememberSemillaPortada(cancion.id)
    val tinte = remember(semilla, base, oscuro) {
        semilla?.let { esquemaDesdeSemilla(it, base, oscuro).primary } ?: base.primary
    }

    ModalBottomSheet(onDismissRequest = onCerrar) {
        BarrasDeHoja()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Caratula(cancion.titulo, tamano = 56.dp, esquinas = 16.dp, id = cancion.id)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(cancion.titulo, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    cancion.artista,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (acciones != null) {
            HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            OpcionMenu("Reproducir siguiente", R.drawable.ic_play_next, tinte) {
                acciones.reproducirSiguiente(listOf(cancion))
                Toast.makeText(context, "Sonará después de la canción actual", Toast.LENGTH_SHORT).show()
                onCerrar()
            }
            OpcionMenu("Agregar a la fila", R.drawable.ic_queue_add, tinte) {
                acciones.agregarAFila(listOf(cancion))
                Toast.makeText(context, "Agregada a la fila", Toast.LENGTH_SHORT).show()
                onCerrar()
            }
        }

        HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        OpcionMenu(
            texto = if (esFav) "Quitar de favoritos" else "Agregar a favoritos",
            icono = if (esFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
            tinte = tinte
        ) {
            colecciones.alternarFavorito(cancion.id)
            onCerrar()
        }

        if (listaActual != null) {
            OpcionMenu("Quitar de \"$listaActual\"", R.drawable.ic_playlist, tinte) {
                colecciones.quitarDeLista(listaActual, cancion.id)
                onCerrar()
            }
        }

        HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        Text(
            "Añadir a la lista",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 4.dp)
        )
        colecciones.listas.keys.sortedBy { it.lowercase() }
            .filter { it != listaActual }
            .forEach { nombre ->
                OpcionMenu(nombre, R.drawable.ic_playlist_add, tinte) {
                    colecciones.agregarALista(nombre, cancion.id)
                    onAgregado(nombre)
                    onCerrar()
                }
            }
        OpcionMenu("Nueva lista…", R.drawable.ic_add, tinte, onClick = onNuevaLista)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun OpcionMenu(
    texto: String,
    @DrawableRes icono: Int,
    tinte: Color = Color.Unspecified,
    onClick: () -> Unit
) {
    ListItem(
        headlineContent = { Text(texto) },
        leadingContent = {
            Icon(
                painterResource(icono),
                contentDescription = null,
                tint = if (tinte == Color.Unspecified) LocalContentColor.current else tinte
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick)
    )
}

@Composable
fun DialogoNuevaLista(onCerrar: () -> Unit, onCrear: (String) -> Unit) {
    var nombre by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { BarrasDeHoja(ajustarBordes = false); Text("Nueva lista") },
        text = {
            OutlinedTextField(
                value = nombre,
                onValueChange = { nombre = it },
                placeholder = { Text("Nombre de la lista") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp)
            )
        },
        confirmButton = {
            TextButton(onClick = { onCrear(nombre) }, enabled = nombre.isNotBlank()) { Text("Crear") }
        },
        dismissButton = { TextButton(onClick = onCerrar) { Text("Cancelar") } }
    )
}
