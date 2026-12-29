package com.project.nepantla

import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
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

// Si onAtras es null no hay botón de atrás y el título sale grande, como
// encabezado principal de una pestaña (por ejemplo, Playlist).
@Composable
internal fun EncabezadoConAtras(titulo: String, onAtras: (() -> Unit)?, derecha: @Composable () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            // Con atrás, a la misma altura y con la misma flecha que las páginas de Ajustes
            .padding(
                start = if (onAtras != null) 16.dp else 20.dp,
                end = 16.dp,
                top = if (onAtras != null) 32.dp else 20.dp,
                bottom = 8.dp
            )
    ) {
        if (onAtras != null) {
            Box(Modifier.offset(x = (-8).dp)) { IconoDeEncabezado(R.drawable.ic_back, "Atrás", onClick = onAtras) }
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
            MensajeSuave(vacio, AJOLOTE_DORMIDO)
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
                        onMantener = { onMantener(c) },
                        onAlternar = acciones.alternar
                    )
                }
            }
        }
    }
}

// La sección «Listas» de Biblioteca (hasta la interfaz 0.28.1 era una pestaña, «Playlist»)
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VistaListas(
    colecciones: Colecciones,
    porId: Map<Long, Cancion>,
    acciones: AccionesReproductor,
    onAbrir: (String) -> Unit,
    onNueva: () -> Unit,
    // Selección múltiple: pulsación larga en una lista. La barra va aparte, sobre el título (ListasElegidas)
    elegidas: Set<String>,
    onElegidas: (Set<String>) -> Unit,
    estado: LazyListState = rememberLazyListState()
) {
    val context = LocalContext.current
    val seleccionando = elegidas.isNotEmpty()
    val nombres = colecciones.listas.keys.sortedBy { it.lowercase() }
    val veces = remember { Historial.veces(context) }
    // Arriba, las que siempre están; las que arma la app (PlaylistsAutomaticas) van al final, para no revolverlas con las tuyas
    val fijas = listasFijas(colecciones.formaDePuntuar)
    val automaticas = remember(porId, colecciones.favoritos, colecciones.estrellas, fijas) {
        fijas.map { it to cancionesDeLista(it, porId, colecciones, veces) }
    }
    val eqDeListas = rememberEqDeListas()
    fun personalizada(clave: String) = esPersonalizada(clave in colecciones.avanzadas, eqDeListas?.de(clave) != null)
    // Las que arma la app, abajo: al entrar aquí sin pasar por Inicio todavía no están
    LaunchedEffect(porId) { if (PlaylistsAutomaticas.listas.isEmpty()) PlaylistsAutomaticas.actualizar(context) }
    fun alternar(clave: String) = onElegidas(if (clave in elegidas) elegidas - clave else elegidas + clave)

    AtrasEnPestana(enabled = seleccionando) { onElegidas(emptySet()) }
    // Si una lista elegida se borra o cambia de nombre, sale de la selección
    LaunchedEffect(nombres) { if (elegidas.isNotEmpty()) onElegidas(elegidas.filter { it.startsWith(PREFIJO_AUTO) || it in nombres }.toSet()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(), state = estado,
        contentPadding = rellenoDeLista(fin = 0.dp, abajo = EspacioFinal), verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        itemsIndexed(automaticas, key = { _, a -> a.first }) { i, (clave, pistas) ->
            FilaDeColeccion(
                nombre = tituloDeLista(clave), detalle = textoDeLista(pistas), posicion = i, total = automaticas.size, personalizada = personalizada(clave),
                portadas = remember(pistas) { portadasDeLista(pistas) },
                icono = when (clave) { LISTA_FAVORITAS -> R.drawable.ic_favorite; LISTA_PREFERENTES -> R.drawable.ic_estrella; else -> R.drawable.ic_stats },
                seleccionando = seleccionando, seleccionada = clave in elegidas,
                onClick = { if (seleccionando) alternar(clave) else onAbrir(clave) }, onMantener = { alternar(clave) }, modifier = Modifier.animateItem()
            )
        }
        item(key = "titulo:tuyas") { TituloDeInicio("Tuyas") }
        if (nombres.isEmpty()) item(key = "nueva") {
            FilaDeColeccion(
                "Nueva lista", "Todavía no tienes ninguna", 0, 1, false, emptyList(), R.drawable.ic_add, seleccionando = false, seleccionada = false,
                onClick = { if (!seleccionando) onNueva() }, onMantener = null
            )
        }
        itemsIndexed(nombres, key = { _, n -> "tuya:$n" }) { i, nombre ->
            val ids = colecciones.listas[nombre] ?: emptyList()
            FilaDeColeccion(
                nombre = nombre, detalle = remember(ids, porId) { textoDeLista(ids.mapNotNull { porId[it] }) }, posicion = i, total = nombres.size, personalizada = personalizada(nombre),
                portadas = rememberPortadasDeLista(nombre, ids, porId, colecciones.orden(nombre)),
                icono = R.drawable.ic_playlist, propia = rememberPortadaLista(nombre),
                seleccionando = seleccionando, seleccionada = nombre in elegidas,
                onClick = { if (seleccionando) alternar(nombre) else onAbrir(nombre) }, onMantener = { alternar(nombre) }, modifier = Modifier.animateItem()
            )
        }
        if (PlaylistsAutomaticas.listas.isNotEmpty()) item(key = "hechas") {
            FilaDePlaylists(PlaylistsAutomaticas.listas) { if (!seleccionando) onAbrir(it) }
        }
    }
}

// La barra de las listas elegidas y lo que abre. La pone Biblioteca encima de todo, como la de las canciones
@Composable
internal fun BoxScope.ListasElegidas(elegidas: Set<String>, onElegidas: (Set<String>) -> Unit, porId: Map<Long, Cancion>, colecciones: Colecciones, acciones: AccionesReproductor) {
    val context = LocalContext.current
    var borrando by remember { mutableStateOf<List<String>?>(null) }
    var editando by remember { mutableStateOf<String?>(null) }
    fun cancionesElegidas(): List<Cancion> {
        val veces = Historial.veces(context)
        return elegidas.flatMap { cancionesDeLista(it, porId, colecciones, veces) }.distinctBy { it.id }
    }
        androidx.compose.animation.AnimatedVisibility(
            visible = elegidas.isNotEmpty(),
            enter = androidx.compose.animation.slideInVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { -it } + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.slideOutVertically { -it } + androidx.compose.animation.fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            val propias = elegidas.filter { !it.startsWith(PREFIJO_AUTO) }
            val ecualizar = LocalEcualizar.current
            BarraDeListas(
                cantidad = elegidas.size,
                onSalir = { onElegidas(emptySet()) },
                onSeleccionarTodo = { onElegidas((listasFijas(colecciones.formaDePuntuar) + colecciones.listas.keys).toSet()) },
                onReproducir = { cancionesElegidas().let { if (it.isNotEmpty()) acciones.desdePlaylist(elegidas.singleOrNull()).reproducir(it, 0) }; onElegidas(emptySet()) },
                onReproducirSiguiente = {
                    acciones.desdePlaylist(elegidas.singleOrNull()).reproducirSiguiente(cancionesElegidas())
                    Toast.makeText(context, acciones.avisoDeSiguiente(varias = true), Toast.LENGTH_SHORT).show()
                    onElegidas(emptySet())
                },
                onAgregarAFila = {
                    acciones.desdePlaylist(elegidas.singleOrNull()).agregarAFila(cancionesElegidas())
                    Toast.makeText(context, "Agregadas a la fila", Toast.LENGTH_SHORT).show()
                    onElegidas(emptySet())
                },
                onEditar = propias.singleOrNull()?.takeIf { elegidas.size == 1 }?.let { n -> { editando = n } },
                onEcualizar = propias.singleOrNull()?.takeIf { elegidas.size == 1 }?.let { n -> { onElegidas(emptySet()); ecualizar(DestinoEq.lista(n)) } },
                borrables = propias.size,
                onBorrar = { borrando = propias }
            )
        }

    editando?.let { nombre ->
        EditarLista(nombre, porId, colecciones, onRenombrada = {}, onCerrar = { editando = null; onElegidas(emptySet()) })
    }
    borrando?.let { aBorrar ->
        DialogoPregunta(
            if (aBorrar.size == 1) "¿Borrar «${aBorrar.first()}»?" else "¿Borrar ${aBorrar.size} listas?",
            "Las canciones no se borran del teléfono, solo la lista.",
            "Borrar", "Cancelar", peligro = true, onRechazar = { borrando = null }
        ) {
            aBorrar.forEach { colecciones.borrarLista(it); PortadasListas.borrar(context, it); PlaylistsEnCola.borrada(context, it) }
            borrando = null
            onElegidas(emptySet())
        }
    }
}

// Listas que se arman solas. La clave empieza con «auto:» para no chocar con las tuyas
internal const val PREFIJO_AUTO = "auto:"
internal const val LISTA_FAVORITAS = "auto:favoritas"
internal const val LISTA_PREFERENTES = "auto:preferentes"
internal const val LISTA_MAS_ESCUCHADAS = "auto:escuchadas"
internal const val LISTA_DE_HOY = "auto:hoy" // la primera del cuadro de Inicio: cambia cada día y no sale en Biblioteca

// Las que siempre están, antes de las tuyas. Preferentes son las de 4 estrellas: sin estrellas no hay de dónde sacarlas
internal fun listasFijas(forma: FormaDePuntuar): List<String> =
    if (forma == FormaDePuntuar.ESTRELLAS) listOf(LISTA_FAVORITAS, LISTA_PREFERENTES, LISTA_MAS_ESCUCHADAS) else listOf(LISTA_FAVORITAS, LISTA_MAS_ESCUCHADAS)

internal fun tituloDeLista(clave: String) = when (clave) {
    LISTA_FAVORITAS -> "Favoritas"
    LISTA_PREFERENTES -> "Preferentes"
    LISTA_MAS_ESCUCHADAS -> "Más escuchadas"
    LISTA_DE_HOY -> "Mezcla de hoy"
    else -> PlaylistAutomatica.deClave(clave)?.titulo ?: clave
}

@DrawableRes
internal fun iconoDeAutomatica(playlist: PlaylistAutomatica): Int = when (playlist) {
    PlaylistAutomatica.TU_MEZCLA -> R.drawable.ic_sparkle
    PlaylistAutomatica.EN_REPETICION -> R.drawable.ic_repeat
    PlaylistAutomatica.REDESCUBRE -> R.drawable.ic_restablecer
    PlaylistAutomatica.SIN_ESCUCHAR -> R.drawable.ic_headphones
    PlaylistAutomatica.CON_ENERGIA -> R.drawable.ic_waveform
    PlaylistAutomatica.TRANQUILAS -> R.drawable.ic_moon
    PlaylistAutomatica.PARA_CORRER -> R.drawable.ic_speed
}

// Con qué orden se abre una automática. Las armadas ya vienen en el suyo (encadenadas, o de más a menos): ordenarlas
// por título lo perdería
internal fun ordenInicialDeAutomatica(clave: String): CriterioOrden = when {
    clave == LISTA_MAS_ESCUCHADAS -> CriterioOrden.MAS_REPRODUCIDAS
    clave == LISTA_DE_HOY || PlaylistAutomatica.deClave(clave) != null -> CriterioOrden.PERSONALIZADO
    else -> CriterioOrden.TITULO
}

internal fun cancionesDeLista(
    clave: String, porId: Map<Long, Cancion>, colecciones: Colecciones, veces: Map<Long, Int>
): List<Cancion> = when (clave) {
    LISTA_FAVORITAS -> colecciones.favoritos.mapNotNull { porId[it] }.sortedBy { it.titulo.lowercase() }
    LISTA_PREFERENTES -> colecciones.preferentes.mapNotNull { porId[it] }.sortedBy { it.titulo.lowercase() }
    LISTA_MAS_ESCUCHADAS -> veces.entries.sortedByDescending { it.value }.mapNotNull { porId[it.key] }.take(50)
    // Por `porId`: se armó antes, y desde entonces pudo borrarse alguna
    else -> PlaylistsAutomaticas.canciones(clave)?.mapNotNull { porId[it.id] } ?: (colecciones.listas[clave] ?: emptyList()).mapNotNull { porId[it] }
}

// Las portadas de la lista siguen el orden que tiene
@Composable
private fun rememberPortadasDeLista(nombre: String, ids: List<Long>, porId: Map<Long, Cancion>, orden: CriterioOrden): List<ParteDePortada> {
    val context = LocalContext.current
    val pistas = remember(ids, porId) { ids.mapNotNull { porId[it] } }
    if (orden == CriterioOrden.PERSONALIZADO) return remember(pistas) { portadasDeLista(pistas) }
    val veces = remember(nombre, ids) { Historial.veces(context) }
    val recientes = remember(nombre, ids) { Historial.recientes(context) }
    val extras by produceState(emptyMap<Long, ExtrasCancion>(), pistas, orden) {
        value = if (orden.necesitaExtras) leerExtras(context, pistas.map { it.id }) else emptyMap()
    }
    return remember(pistas, orden, extras) { portadasDeLista(ordenarCanciones(pistas, orden, extras, veces, recientes)) }
}

// «14 canciones · 54 min». Vacía, solo la cuenta
internal fun textoDeLista(pistas: List<Cancion>): String =
    if (pistas.isEmpty()) textoCanciones(0) else "${textoCanciones(pistas.size)} · ${textoDuracionTotal(pistas.sumOf { it.duracionMs })}"

// Una lista, como fila pegada a las demás: su portada (o las cuatro), cuántas canciones y cuánto dura
@Composable
private fun FilaDeColeccion(
    nombre: String, detalle: String, posicion: Int, total: Int, personalizada: Boolean, portadas: List<ParteDePortada>, @DrawableRes icono: Int,
    seleccionando: Boolean, seleccionada: Boolean, onClick: () -> Unit, onMantener: (() -> Unit)?, modifier: Modifier = Modifier, propia: ImageBitmap? = null
) {
    val c = MaterialTheme.colorScheme
    val forma = RoundedCornerShape(esquina(12))
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .presionable(onClick = onClick, escalaPresion = 0.97f, forma = formaDeFila(false, posicion, total), onLongClick = onMantener)
            .background(fondoDeFila(false, seleccionada, c.surfaceContainer)).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(52.dp).clip(forma), contentAlignment = Alignment.Center) {
            if (propia != null) Image(propia, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else if (portadas.isNotEmpty()) PortadaDeLista(nombre, portadas, 52.dp, esquina(12), resolucionMax = 144)
            else Box(Modifier.fillMaxSize().background(c.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(painterResource(icono), null, Modifier.size(24.dp), tint = c.onPrimaryContainer)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(nombre, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detalle, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Solo si la lista cambia algo del sonido: decir «Simple» en las demás no servía de nada
            if (personalizada) EtiquetaLista(true, Modifier.padding(top = 4.dp))
        }
        if (seleccionando) CirculoDeEleccion(seleccionada)
        else Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.onSurfaceVariant)
    }
}

// «Exportar como .m3u8»: Android pregunta dónde guardarla
@Composable
private fun rememberExportarLista(nombre: String): (List<Cancion>) -> Unit {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    var pendiente by remember { mutableStateOf<List<Cancion>>(emptyList()) }
    // Con un tipo conocido, Android le agregaría otra extensión
    val elegir = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val canciones = pendiente
        if (uri != null) alcance.launch {
            val bien = canciones.isNotEmpty() && withContext(Dispatchers.IO) { exportarLista(context, uri, canciones) }
            Toast.makeText(context, if (bien) "«$nombre» exportada: ${textoCanciones(canciones.size)}" else "No se pudo guardar la lista", Toast.LENGTH_LONG).show()
        }
    }
    return { canciones -> pendiente = canciones; elegir.launch(archivoDeLista(nombre)) }
}

// «Importar .m3u8 / .m3u»: crea la lista con lo que haya en la biblioteca y dice cuántas no encontró
@Composable
internal fun rememberImportarLista(porId: Map<Long, Cancion>, colecciones: Colecciones): () -> Unit {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    val elegir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) alcance.launch {
            val leida = withContext(Dispatchers.IO) { importarLista(context, uri, porId.values) }
            val aviso = if (leida == null) "No se pudo leer el archivo" else {
                val (archivo, union) = leida
                val nombre = nombreDeListaLibre(archivo, colecciones.listas.keys)
                if (union.ids.isNotEmpty()) { colecciones.crearLista(nombre); colecciones.fijarLista(nombre, union.ids) }
                textoDeImportacion(nombre, union.ids.size, union.faltan)
            }
            Toast.makeText(context, aviso, Toast.LENGTH_LONG).show()
        }
    }
    // Cada app de archivos llama distinto al tipo de un .m3u: con uno fijo, a veces no se podría elegir
    return { elegir.launch(arrayOf("*/*")) }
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
    // 0.16.0 #4A: lo que se reproduzca o encole desde aquí viene de esta playlist
    val acciones = remember(acciones, clave) { acciones.desdePlaylist(clave) }
    val automatica = clave.startsWith(PREFIJO_AUTO)
    var editando by remember { mutableStateOf(false) }
    val propia = if (automatica) null else rememberPortadaLista(clave)
    var eligiendoOrden by remember { mutableStateOf(false) }
    // Las automáticas recuerdan el orden solo mientras la pantalla está abierta
    var ordenAuto by remember(clave) { mutableStateOf(ordenInicialDeAutomatica(clave)) }
    val orden = if (automatica) ordenAuto else colecciones.orden(clave)
    // Si Android cerró la app con una de estas abierta, al volver aún no está armada
    val armada = PlaylistAutomatica.deClave(clave)
    LaunchedEffect(clave) { if (armada != null && PlaylistsAutomaticas.listas.isEmpty()) PlaylistsAutomaticas.actualizar(context) }
    val armadas = if (armada != null) PlaylistsAutomaticas.listas else if (clave == LISTA_DE_HOY) PlaylistsAutomaticas.deHoy else null
    val basePistas = remember(clave, colecciones.listas, colecciones.favoritos, colecciones.estrellas, porId, armadas) {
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
                LISTA_FAVORITAS -> if (colecciones.formaDePuntuar == FormaDePuntuar.ESTRELLAS) "Aquí van las canciones con 5 estrellas" else "Toca dos veces una portada en el reproductor para marcarla como favorita"
                LISTA_PREFERENTES -> "Aquí van las canciones con 4 estrellas"
                LISTA_MAS_ESCUCHADAS -> "Aquí aparecerá lo que más escuches"
                else -> if (armada != null) "Se arma sola con lo que escuchas y con el análisis de tu música" else "Mantén presionada cualquier canción en Biblioteca para agregarla a esta lista"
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
            sonidoDeLista = if (automatica) null else resumenDeSonido(rememberEqDeListas()?.de(clave)?.nombre, colecciones.sonido(clave)),
            subtituloLista = armada?.detalle ?: if (clave == LISTA_DE_HOY) "Con lo que más escuchas. Mañana hay otra" else if (automatica) "Lista automática" else "Lista",
            listaPropia = clave.takeUnless { automatica },
            onPedirOrden = { eligiendoOrden = true },
            onQuitarDeLista = if (automatica) null else ({ quitadas -> quitarConAviso(colecciones, clave, quitadas.map { it.id }) }),
            portadaPropia = propia,
            onExportar = rememberExportarLista(tituloDeLista(clave)),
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

// ---------- Diálogo de lista nueva ----------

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
                shape = CircleShape
            )
        },
        confirmButton = {
            TextButton(onClick = { onCrear(nombre) }, enabled = nombre.isNotBlank()) { Text("Crear") }
        },
        dismissButton = { TextButton(onClick = onCerrar) { Text("Cancelar") } }
    )
}
