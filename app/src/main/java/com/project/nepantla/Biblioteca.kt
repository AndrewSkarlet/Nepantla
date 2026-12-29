package com.project.nepantla

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.collectAsState
import com.project.nepantla.artistas.Artista
import com.project.nepantla.artistas.BibliotecaArtistas
import androidx.compose.foundation.background
import kotlinx.coroutines.launch
import com.project.nepantla.busqueda.local.ListaBuscable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.constrainHeight
import kotlin.math.roundToInt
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf

// Álbumes va primero porque es la vista principal
enum class SeccionBiblioteca(val titulo: String) {
    ALBUMES("Álbumes"),
    CANCIONES("Canciones"),
    ARTISTAS("Artistas"),
    LISTAS("Listas")
}

// Espacio al final de las listas para que nada quede debajo del mini reproductor
// (alto de la barra de pestañas + mini reproductor; lo calcula NepantlaApp)
internal val LocalEspacioInferior = compositionLocalOf { 160.dp }
internal val EspacioFinal: Dp
    @Composable get() = LocalEspacioInferior.current

// Alto de la barra de búsqueda flotante (48 dp + 8 dp arriba y abajo)
internal val AltoBarraBusqueda = 64.dp

// Alto de la fila flotante [Álbumes · Canciones · Artistas] [vista | mezclar]
// (46 dp de las píldoras + 8 dp abajo; arriba ya las separa la barra de búsqueda)
internal val AltoFilaFlotante = 54.dp

// Los filtros puestos, debajo de esa fila cuando hay alguno
internal val AltoEtiquetas = 48.dp

// Espacio extra arriba que deben dejar las listas para que su primer elemento
// no quede tapado por algo que flota encima (como las píldoras de sección).
// Es una función, no un valor: en Biblioteca cambia con cada cuadro mientras el
// encabezado se pliega, y así se lee al MEDIR la lista (no al componer). El valor
// provisto es siempre el mismo objeto, de modo que las listas no se recomponen.
internal val LocalEspacioSuperior = compositionLocalOf<() -> Dp> { { 0.dp } }

// Margen superior que la barra de estado le cede a la fila de píldoras a medida que el
// encabezado se pliega (0 = encabezado completo, altoBarraEstado = plegado del todo)
internal fun reservaSuperior(altoBarraEstado: Dp, plegado: Float, alturaEncabezado: Int): Dp {
    val fraccionPlegado = if (alturaEncabezado > 0) (-plegado / alturaEncabezado).coerceIn(0f, 1f) else 0f
    return altoBarraEstado * fraccionPlegado
}

// Relleno de una lista con el margen de arriba calculado al medir. Mismo resultado que
// PaddingValues(start, top, end, bottom), pero `arriba` se evalúa en cada medición
// (LazyColumn/LazyVerticalGrid leen el contentPadding en su política de medida)
@Stable
internal class RellenoConArribaVariable(
    private val inicio: Dp,
    private val fin: Dp,
    private val abajo: Dp,
    private val arriba: () -> Dp
) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection) =
        if (layoutDirection == LayoutDirection.Ltr) inicio else fin
    override fun calculateTopPadding() = arriba()
    override fun calculateRightPadding(layoutDirection: LayoutDirection) =
        if (layoutDirection == LayoutDirection.Ltr) fin else inicio
    override fun calculateBottomPadding() = abajo
}

// Relleno de una lista que deja libre el espacio superior (LocalEspacioSuperior + 4 dp)
@Composable
internal fun rellenoDeLista(inicio: Dp = 0.dp, fin: Dp, abajo: Dp): PaddingValues {
    val espacioSuperior = LocalEspacioSuperior.current
    return remember(inicio, fin, abajo, espacioSuperior) {
        RellenoConArribaVariable(inicio, fin, abajo) { espacioSuperior() + 4.dp }
    }
}

// Equivale a Modifier.padding(top = arriba()), pero `arriba` se lee al medir: si cambia,
// solo se vuelve a medir y colocar este elemento (no se recompone)
internal fun Modifier.rellenoSuperiorVariable(arriba: Density.() -> Dp): Modifier =
    layout { medible, restricciones ->
        val t = arriba().roundToPx().coerceAtLeast(0)
        val p = medible.measure(restricciones.offset(vertical = -t))
        layout(p.width, restricciones.constrainHeight(p.height + t)) { p.placeRelative(0, t) }
    }

internal const val PREFIJO_LISTA = "lista:"
internal const val PREFIJO_ALBUM = "album:"

internal const val PREFIJO_ARTISTA = "artista:"
internal const val PREFIJO_CARPETA = "carpeta:" // Con la ruta; sin ella, el principio (Carpetas.kt)
internal const val PREFIJO_CANCIONES_ARTISTA = "cancionesArtista:"

// Pila de sub-vistas de la Biblioteca (lógica pura, probada en NavegacionBibliotecaTest)
object NavegacionBiblioteca {
    // Abre `nueva` recordando la actual (si había una)
    fun abrir(actual: String?, pila: List<String>, nueva: String): Pair<String?, List<String>> =
        nueva to (if (actual != null && actual != nueva) pila + actual else pila)

    // Regresa a la anterior; sin anterior, a la vista principal (null)
    fun regresar(pila: List<String>): Pair<String?, List<String>> =
        pila.lastOrNull() to pila.dropLast(1)
}

@Composable
fun PantallaBiblioteca(
    datos: DatosBiblioteca,
    acciones: AccionesReproductor,
    colecciones: Colecciones
) {
    // Todo llega ya calculado del repositorio (una vez por lectura, fuera del hilo
    // principal): aquí no se agrupa ni se consulta MediaStore.
    // Ids únicos garantizados (las claves de las listas nunca se repiten)
    val canciones = datos.unicas

    // Estados de scroll de cada pestaña, guardados AQUÍ (no en la vista que se
    // destruye al abrir un álbum): al regresar, cada lista sigue donde estaba.
    val listaAlbumes = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val listaCanciones = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val listaArtistas = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val gridAlbumes = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    val gridCanciones = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    val gridArtistas = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    val gridListas = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    val estadosListas = remember {
        EstadosListasBiblioteca(listaAlbumes, listaCanciones, listaArtistas, gridAlbumes, gridCanciones, gridArtistas)
    }
    // Cuánto está plegado el encabezado (también se conserva al volver)
    val plegadoEncabezado = rememberSaveable(
        saver = Saver<MutableFloatState, Float>(save = { it.floatValue }, restore = { mutableFloatStateOf(it) })
    ) { mutableFloatStateOf(0f) }

    // Selección múltiple (pulsación larga en Canciones o Álbumes)
    val seleccion = remember { SeleccionBiblioteca() }
    var panelExpandido by remember { mutableStateOf(true) }
    LaunchedEffect(seleccion.activa) { if (seleccion.activa) panelExpandido = true }
    val colapsarAlDesplazar = rememberColapsarAlDesplazar(seleccion.activa) { panelExpandido = false }
    val eliminar = rememberEliminador { seleccion.salir() }
    var seccion by rememberSaveable { mutableStateOf(SeccionBiblioteca.ALBUMES) }
    // Cuadrícula o lista, por sección. Canciones empieza en lista compacta (los cuadros
    // ocupaban demasiado) y Artistas también en lista (tarjetas por letra); Álbumes en cuadrícula.
    var cuadriculaAlbumes by rememberSaveable { mutableStateOf(true) }
    var cuadriculaCanciones by rememberSaveable { mutableStateOf(false) }
    var cuadriculaArtistas by rememberSaveable { mutableStateOf(false) }
    val enCuadricula = when (seccion) {
        SeccionBiblioteca.ALBUMES -> cuadriculaAlbumes
        SeccionBiblioteca.CANCIONES -> cuadriculaCanciones
        SeccionBiblioteca.ARTISTAS -> cuadriculaArtistas
        SeccionBiblioteca.LISTAS -> false
    }
    var buscando by rememberSaveable { mutableStateOf(false) }
    var consulta by rememberSaveable { mutableStateOf("") }
    // null = vista principal; si no: favoritos, listas, una lista, un álbum o un artista
    var subVista by rememberSaveable { mutableStateOf<String?>(null) }
    // De dónde se llegó (artista → álbum, búsqueda → artista → álbum…): "atrás" regresa ahí
    var pilaVistas by rememberSaveable { mutableStateOf(listOf<String>()) }
    fun abrirVista(v: String) {
        val (actual, pila) = NavegacionBiblioteca.abrir(subVista, pilaVistas, v)
        subVista = actual; pilaVistas = pila
    }
    fun regresar() {
        val (actual, pila) = NavegacionBiblioteca.regresar(pilaVistas)
        subVista = actual; pilaVistas = pila
    }
    // Canción a la que se le hizo pulsación larga (abre el menú de abajo)
    var menuCancion by remember { mutableStateOf<Cancion?>(null) }
    // Dónde iba cada página de artista abierta (se olvida al salir de ella)
    val desplazamientoArtistas = remember { HashMap<String, LazyListState>() }
    var listaDelMenu by remember { mutableStateOf<String?>(null) }
    val importarLista = rememberImportarLista(datos.porId, colecciones)
    var creandoLista by remember { mutableStateOf(false) }
    // Canciones (por ejemplo, un álbum completo) que se van a mandar a una lista
    var anadiendoALista by remember { mutableStateOf<List<Cancion>?>(null) }

    val focusManager = LocalFocusManager.current
    val context = LocalContext.current

    val porId = datos.porId
    val audiolibros = datos.audiolibros
    // Vacíos hasta que el historial llega del disco (no se espera por él en el hilo principal)
    val conHistorial = Historial.enMemoria
    val veces = remember(canciones, conHistorial) { if (conHistorial) Historial.veces(context) else emptyMap() }
    val recientes = remember(canciones, conHistorial) { if (conHistorial) Historial.recientes(context) else emptyList() }
    // Lo que además se puede encontrar al buscar: tus listas y las automáticas
    LaunchedEffect(buscando) { if (buscando && PlaylistsAutomaticas.listas.isEmpty()) PlaylistsAutomaticas.actualizar(context) }
    val listasBuscables = remember(colecciones.listas, colecciones.favoritos, colecciones.estrellas, colecciones.formaDePuntuar, colecciones.ordenes, porId, conHistorial, PlaylistsAutomaticas.listas) {
        if (conHistorial) listasBuscables(colecciones, porId, Historial.veces(context), Historial.recientes(context))
        else listasBuscables(colecciones, porId, emptyMap(), emptyList())
    }
    // Agrupados por identidad (ALBUM_ID), no por nombre: dos álbumes homónimos no se mezclan
    val albumes = datos.albumes
    // Los artistas salen de la lectura de la biblioteca y, si MusicBrainz confirmó a alguien que estaba
    // sin resolver, se vuelven a relacionar con sus canciones y álbumes (solo cuando eso cambia)
    val almacenMbGlobal = remember { EnriquecimientoArtistas.almacen(context) }
    val versionMbGlobal by almacenMbGlobal.version.collectAsState()
    val firmaMb = remember(versionMbGlobal) { EnriquecimientoArtistas.firma(context) }
    val artistas = remember(datos, firmaMb) { EnriquecimientoArtistas.resolver(context, datos) }
    val artistasBusqueda = remember(artistas) { if (artistas === datos.artistas) datos.artistasParaBusqueda else artistasParaBusqueda(artistas) }
    // Los audiolibros van aparte: solo se ven con su filtro
    val albumesLibros = remember(audiolibros) { agruparAlbumes(audiolibros) }
    val artistasLibros = remember(albumesLibros) { com.project.nepantla.artistas.agruparArtistas(audiolibros, albumesLibros) }
    val todasLasPistas = remember(canciones, audiolibros) { canciones + audiolibros }

    // ----- Orden y filtros de Biblioteca -----
    var filtros by remember { mutableStateOf(FiltrosAvanzados()) }
    var hojaFiltros by remember { mutableStateOf(false) }
    // Sobre qué se ordena y se filtra
    val cancionesBase = if (filtros.soloAudiolibros) audiolibros else canciones
    val albumesBase = if (filtros.soloAudiolibros) albumesLibros else albumes
    val artistasBase = if (filtros.soloAudiolibros) artistasLibros else artistas
    var extras by remember { mutableStateOf<Map<Long, ExtrasCancion>>(emptyMap()) }
    LaunchedEffect(todasLasPistas) { extras = leerExtras(context, todasLasPistas.map { it.id }) }
    // Formato, frecuencia y portada: lo que Core ya leyó de los archivos (sigue llegando mientras lee)
    val versionAnalisis = AnalisisArchivos.version
    val origenes = LocalOrigenes.current
    val contextoFiltro = remember(extras, versionAnalisis, colecciones.favoritos, albumesBase, artistasBase, filtros.artistaId, origenes, colecciones.estrellas) {
        ContextoFiltro(
            extras, AnalisisArchivos.perfiles(), { colecciones.esFavorito(it) }, tiposDeAlbumes(albumesBase),
            filtros.artistaId?.let { id -> artistasBase.porId[id]?.canciones?.map { it.id }?.toSet() }, origenes, { colecciones.estrellasDe(it) }
        )
    }
    // Del álbum completo: un filtro que esconde pistas no lo vuelve single
    val marcasAlbumes = remember(albumesBase) { marcasDeAlbumes(albumesBase) }
    val cancionesFiltradas = remember(cancionesBase, filtros, contextoFiltro) { filtrarCanciones(cancionesBase, filtros, contextoFiltro) }
    val albumesFiltrados = remember(albumesBase, filtros, contextoFiltro) { filtrarAlbumes(albumesBase, filtros, contextoFiltro) }
    val artistasFiltrados = remember(artistas, filtros, cancionesFiltradas, albumesFiltrados) {
        if (!filtros.activo) artistas.artistas else com.project.nepantla.artistas.agruparArtistas(cancionesFiltradas, albumesFiltrados).artistas
    }
    val ordenAlbumes = PreferenciasBiblioteca.orden(SeccionBiblioteca.ALBUMES)
    val ordenCanciones = PreferenciasBiblioteca.orden(SeccionBiblioteca.CANCIONES)
    val ordenArtistas = PreferenciasBiblioteca.orden(SeccionBiblioteca.ARTISTAS)
    val albumesVisibles = remember(albumesFiltrados, ordenAlbumes, extras, veces, recientes) {
        ordenarBiblioteca(albumesFiltrados, ordenAlbumes) { metricasAlbum(it, extras, veces, recientes) }
    }
    val cancionesVisibles = remember(cancionesFiltradas, ordenCanciones, extras, veces, recientes, colecciones.estrellas, colecciones.favoritos) {
        ordenarBiblioteca(cancionesFiltradas, ordenCanciones) { metricasCancion(it, extras, veces, recientes, colecciones::estrellasDe) }
    }
    val artistasVisibles = remember(artistasFiltrados, ordenArtistas, extras, veces, recientes) {
        ordenarBiblioteca(artistasFiltrados, ordenArtistas) { metricasArtista(it, extras, veces, recientes) }
    }
    // Géneros que hay en la biblioteca, con cuántas canciones tiene cada uno
    val generosDisponibles = remember(extras) { contarGeneros(extras.values) }
    // Al pulsar «Biblioteca» estando en ella el contenido se desvanece, sube y reaparece
    val alfaContenido = remember { androidx.compose.animation.core.Animatable(1f) }

    AlReseleccionar {
        when {
            seleccion.activa -> seleccion.salir()
            subVista != null -> { subVista = null; pilaVistas = emptyList() }
            buscando -> { buscando = false; consulta = "" }
            else -> kotlinx.coroutines.coroutineScope {
                // El encabezado vuelve a desplegarse con suavidad, no de golpe
                this.launch {
                    androidx.compose.animation.core.animate(
                        plegadoEncabezado.floatValue, 0f, animationSpec = androidx.compose.animation.core.tween(280)
                    ) { v, _ -> plegadoEncabezado.floatValue = v }
                }
                // Primero se leen las portadas de arriba: así al llegar ya están
                Caratulas.precargar(
                    context,
                    when (seccion) {
                        SeccionBiblioteca.ALBUMES -> albumes.take(24).mapNotNull { it.pistas.firstOrNull()?.id }
                        SeccionBiblioteca.CANCIONES -> canciones.take(30).map { it.id }
                        SeccionBiblioteca.ARTISTAS -> artistas.artistas.take(24).mapNotNull { it.canciones.firstOrNull()?.id }
                        SeccionBiblioteca.LISTAS -> emptyList()
                    }
                )
                // Desde muy abajo se salta directo (animar cientos de filas sale caro)
                // (el salto se tapa con un desvanecido: nada aparece de golpe)
                suspend fun desvanecer(salto: suspend () -> Unit) {
                    alfaContenido.animateTo(0f, androidx.compose.animation.core.tween(150))
                    salto()
                    alfaContenido.animateTo(1f, androidx.compose.animation.core.tween(280))
                }
                suspend fun subir(l: LazyListState) = if (l.firstVisibleItemIndex > 12) desvanecer { l.scrollToItem(0) } else l.animateScrollToItem(0)
                suspend fun subir(g: LazyGridState) = if (g.firstVisibleItemIndex > 12) desvanecer { g.scrollToItem(0) } else g.animateScrollToItem(0)
                when (seccion) {
                    SeccionBiblioteca.ALBUMES -> if (cuadriculaAlbumes) subir(gridAlbumes) else subir(listaAlbumes)
                    SeccionBiblioteca.CANCIONES -> if (cuadriculaCanciones) subir(gridCanciones) else subir(listaCanciones)
                    SeccionBiblioteca.ARTISTAS -> if (cuadriculaArtistas) subir(gridArtistas) else subir(listaArtistas)
                    SeccionBiblioteca.LISTAS -> subir(gridListas)
                }
            }
        }
    }

    // El índice de búsqueda se prepara en segundo plano en cuanto hay biblioteca, no al teclear
    LaunchedEffect(canciones, albumes, artistasBusqueda) {
        BusquedaLocal.preparar(canciones, albumes, artistasBusqueda, context)
    }

    val cancelarBusqueda = {
        buscando = false
        consulta = ""
        focusManager.clearFocus()
    }

    // "Ir al álbum" desde el reproductor
    LaunchedEffect(EstadoUI.albumPorAbrir) {
        EstadoUI.albumPorAbrir?.let {
            buscando = false
            pilaVistas = emptyList()
            subVista = PREFIJO_ALBUM + it
            EstadoUI.albumPorAbrir = null
        }
    }

    // La lupa de Inicio
    LaunchedEffect(EstadoUI.buscarPedido) {
        if (EstadoUI.buscarPedido) {
            EstadoUI.buscarPedido = false
            pilaVistas = emptyList()
            subVista = null
            buscando = true
        }
    }

    // La selección se cancela al cambiar de sección, de vista o al buscar
    LaunchedEffect(seccion, subVista, buscando) { seleccion.salir() }
    // Avisa a la app para esconder mini reproductor y pestañas mientras se selecciona
    LaunchedEffect(seleccion.activa) { EstadoUI.seleccionActiva = seleccion.activa }
    DisposableEffect(Unit) { onDispose { EstadoUI.seleccionActiva = false } }
    // Si la app ya no está en Biblioteca (se cambió de pestaña), se sale de la selección
    LaunchedEffect(EstadoUI.seleccionActiva) { if (!EstadoUI.seleccionActiva && seleccion.activa) seleccion.salir() }

    // Atrás: primero sale de la selección, luego cierra la búsqueda, luego la sub-vista
    // Solo en la pestaña activa: una Biblioteca que no se ve no se queda con el Atrás
    AtrasEnPestana(enabled = buscando) { cancelarBusqueda() }
    // Con una sub-vista abierta, "atrás" la cierra primero (aunque se haya abierto desde
    // la búsqueda: al volver, la búsqueda sigue con sus resultados)
    AtrasEnPestana(enabled = subVista != null) {
        regresar()
    }
    // Va después de los anteriores: con una selección abierta, «atrás» la cierra primero
    AtrasEnPestana(enabled = seleccion.activa) { seleccion.salir() }
    // Al seleccionar desde la búsqueda, el teclado no debe tapar el panel
    LaunchedEffect(seleccion.activa) { if (seleccion.activa && buscando) focusManager.clearFocus() }

    val abrirMenu: (Cancion, String?) -> Unit = { cancion, lista ->
        menuCancion = cancion
        listaDelMenu = lista
    }
    // 0.16.0 #4A: la playlist (también las automáticas) desde la que se abrió el menú
    var playlistDelMenu by remember { mutableStateOf<String?>(null) }

    // Canciones de lo seleccionado (álbumes completos o canciones sueltas), en orden
    fun cancionesSeleccionadas(): List<Cancion> {
        val resultado = mutableListOf<Cancion>()
        albumesBase.forEach { a -> if (seleccion.contiene(claveAlbum(a.clave))) resultado += a.pistas }
        todasLasPistas.forEach { if (seleccion.contiene(claveCancion(it))) resultado += it }
        return resultado.distinctBy { it.id }
    }

    var altoPanel by remember { mutableIntStateOf(0) }
    val densidad = LocalDensity.current
    val espacioInferior = if (seleccion.activa) with(densidad) { altoPanel.toDp() } + 12.dp else EspacioFinal

    Box(Modifier.fillMaxSize().nestedScroll(colapsarAlDesplazar)) {
    CompositionLocalProvider(
        LocalEspacioInferior provides espacioInferior,
        // Desde aquí el álbum se apila: «Atrás» regresa a donde estabas
        LocalIrAlAlbum provides { album -> abrirVista(PREFIJO_ALBUM + album) }
    ) {
    // Transición suave al entrar o salir de Favoritos / Listas
    AnimatedContent(
        targetState = subVista,
        transitionSpec = {
            (fadeIn(tween(220)) +
                scaleIn(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.96f)) togetherWith
                fadeOut(tween(120))
        },
        label = "subVistaBiblioteca"
    ) { vista ->
    // Todas las vistas respetan la barra de notificaciones, menos la del álbum,
    // que dibuja su fondo detrás de ella (de borde a borde)
    Box(Modifier.fillMaxSize()) {
    when {
        vista != null && vista.startsWith(PREFIJO_ALBUM) -> {
            val clave = vista.removePrefix(PREFIJO_ALBUM)
            val grupo = albumesBase.firstOrNull { it.clave == clave }
                ?: albumes.firstOrNull { it.clave == clave } ?: albumesLibros.firstOrNull { it.clave == clave }
            val pistas = grupo?.pistas ?: emptyList()
            PantallaAlbum(
                album = grupo?.nombre ?: "",
                pistas = pistas,
                acciones = acciones,
                onAtras = { regresar() },
                onAnadirALista = { anadiendoALista = it },
                colecciones = colecciones,
                grupo = grupo
            )
        }

        vista != null && vista.startsWith(PREFIJO_CARPETA) -> VistaDeCarpetas(
            canciones, vista.removePrefix(PREFIJO_CARPETA), acciones, colecciones, seleccion, onAbrir = { abrirVista(PREFIJO_CARPETA + it) }, onAtras = { regresar() }
        )

        vista != null && vista.startsWith(PREFIJO_CANCIONES_ARTISTA) -> {
            val id = vista.removePrefix(PREFIJO_CANCIONES_ARTISTA)
            PantallaCancionesDeArtista(
                artista = artistasBase.porId[id] ?: artistas.porId[id] ?: artistasLibros.porId[id],
                acciones = acciones,
                colecciones = colecciones,
                seleccion = seleccion,
                onAtras = { regresar() }
            )
        }

        vista != null && vista.startsWith(PREFIJO_ARTISTA) -> {
            // Se abre por identidad (no por nombre): dos grafías del mismo artista son uno solo
            val idArtista = vista.removePrefix(PREFIJO_ARTISTA)
            val artista = artistasBase.porId[idArtista] ?: artistas.porId[idArtista] ?: artistasLibros.porId[idArtista]
            // Datos de MusicBrainz ya guardados (si los hay): tipo, país y año de inicio
            val almacenMb = remember { EnriquecimientoArtistas.almacen(context) }
            val versionMb by almacenMb.version.collectAsState()
            val infoMb = remember(artista, versionMb) { artista?.let { EnriquecimientoArtistas.info(context, it) } }
            PantallaArtista(
                artista = artista,
                infoExtra = infoMb,
                acciones = acciones,
                colecciones = colecciones,
                onAtras = { desplazamientoArtistas.remove(idArtista); regresar() },
                onAbrirAlbum = { abrirVista(PREFIJO_ALBUM + it) },
                seleccion = seleccion,
                estadoLista = desplazamientoArtistas.getOrPut(idArtista) { LazyListState() },
                onVerCanciones = { abrirVista(PREFIJO_CANCIONES_ARTISTA + idArtista) }
            )
        }

        vista != null && vista.startsWith(PREFIJO_LISTA) -> {
            val nombre = vista.removePrefix(PREFIJO_LISTA)
            VistaDeLista(
                clave = nombre,
                porId = porId,
                colecciones = colecciones,
                acciones = acciones,
                onAtras = { regresar() },
                onAnadirALista = { anadiendoALista = it },
                onMantener = { playlistDelMenu = nombre; abrirMenu(it, nombre.takeUnless { n -> n.startsWith(PREFIJO_AUTO) }) },
                onRenombrada = { subVista = PREFIJO_LISTA + it }
            )
        }

        // Arrastrar hacia abajo desde el encabezado: actualiza la biblioteca
        else -> ActualizarAlArrastrar(Modifier.fillMaxSize()) {
            VistaPrincipalBiblioteca(
                canciones = canciones,
                albumes = albumes,
                artistas = artistas,
                artistasBusqueda = artistasBusqueda,
                cancionesVisibles = cancionesVisibles,
                albumesVisibles = albumesVisibles,
                marcasAlbumes = marcasAlbumes,
                artistasVisibles = artistasVisibles,
                orden = PreferenciasBiblioteca.orden(seccion),
                filtrosActivos = filtros.activo || !PreferenciasBiblioteca.orden(seccion).esPredeterminado,
                onAbrirFiltros = { hojaFiltros = true },
                filtros = filtros,
                onFiltros = { filtros = it },
                onAbrirCarpetas = { abrirVista(PREFIJO_CARPETA) },
                columnas = PreferenciasBiblioteca.columnas(seccion),
                onColumnas = { PreferenciasBiblioteca.fijarColumnas(seccion, it) },
                alfaContenido = alfaContenido,
                colecciones = colecciones,
                acciones = acciones,
                seccion = seccion,
                onSeccion = { seccion = it },
                enCuadricula = enCuadricula,
                onAlternarVista = {
                    when (seccion) {
                        SeccionBiblioteca.ALBUMES -> cuadriculaAlbumes = !cuadriculaAlbumes
                        SeccionBiblioteca.CANCIONES -> cuadriculaCanciones = !cuadriculaCanciones
                        SeccionBiblioteca.ARTISTAS -> cuadriculaArtistas = !cuadriculaArtistas
                        SeccionBiblioteca.LISTAS -> {}
                    }
                },
                buscando = buscando,
                consulta = consulta,
                onConsulta = { consulta = it },
                onActivarBusqueda = { buscando = true },
                onCancelarBusqueda = cancelarBusqueda,
                onAbrirAlbum = { abrirVista(PREFIJO_ALBUM + it) },
                onAbrirArtista = { abrirVista(PREFIJO_ARTISTA + it) },
                // Como álbumes y artistas: desde la búsqueda, «atrás» vuelve a los resultados
                listasBuscables = listasBuscables,
                onAbrirLista = { abrirVista(PREFIJO_LISTA + it) },
                onMantener = { abrirMenu(it, null) },
                estadosListas = estadosListas,
                estadoPlegado = plegadoEncabezado,
                seleccion = seleccion,
                onImportarLista = importarLista
            ) {
                VistaListas(
                    colecciones = colecciones, porId = porId, acciones = acciones,
                    onAbrir = { abrirVista(PREFIJO_LISTA + it) }, onNueva = { creandoLista = true }, estado = gridListas
                )
            }
        }
    }
    }
    }
    }

    // ---------- Orden y filtros ----------
    if (hojaFiltros) {
        HojaFiltrosBiblioteca(
            seccion = seccion,
            orden = PreferenciasBiblioteca.orden(seccion),
            onOrden = { PreferenciasBiblioteca.fijarOrden(seccion, it) },
            filtros = filtros,
            onFiltros = { filtros = it },
            generos = generosDisponibles,
            artistas = artistas.artistas,
            progresoAnalisis = AnalisisArchivos.progreso,
            audiolibros = audiolibros.size,
            conEstrellas = colecciones.formaDePuntuar == FormaDePuntuar.ESTRELLAS,
            onCerrar = { hojaFiltros = false }
        )
    }

    // ---------- Panel de selección múltiple ----------
    // En la búsqueda o en un artista se eligen canciones, aunque la sección sea Álbumes
    val fueraDeSecciones = buscando || subVista != null
    val sonAlbumes = seccion == SeccionBiblioteca.ALBUMES && !fueraDeSecciones
    PanelSeleccionCanciones(
        seleccion = seleccion,
        elegidas = ::cancionesSeleccionadas,
        acciones = acciones,
        colecciones = colecciones,
        expandido = panelExpandido,
        onCambiarExpandido = { panelExpandido = it },
        onAlto = { altoPanel = it },
        singular = if (sonAlbumes) "álbum" else "pista",
        plural = if (sonAlbumes) "álbumes" else "pistas",
        albumCompleto = sonAlbumes,
        onSeleccionarTodo = {
            seleccion.elegirTodos(
                when {
                    fueraDeSecciones -> seleccion.alcance
                    sonAlbumes -> albumesBase.map { claveAlbum(it.clave) }
                    else -> cancionesBase.map { claveCancion(it) }
                }
            )
        },
        onAnadirALista = { anadiendoALista = it },
        onEliminar = { eliminar(cancionesSeleccionadas()) },
        onIrAlAlbum = irAlAlbumDeLaSeleccion(seleccion, ::cancionesSeleccionadas) { abrirVista(PREFIJO_ALBUM + it) },
        onEcualizar = ecualizarLaSeleccion(seleccion, ::cancionesSeleccionadas, sonAlbumes),
        dependeDe = arrayOf(albumesBase, todasLasPistas)
    )
    }

    // ---------- Menú de una canción (pulsación larga) ----------
    menuCancion?.let { cancion ->
        // Desde aquí el álbum se apila: «Atrás» regresa a donde estabas
        CompositionLocalProvider(LocalIrAlAlbum provides { album -> abrirVista(PREFIJO_ALBUM + album) }) {
            MenuCancion(
                cancion = cancion,
                colecciones = colecciones,
                listaActual = listaDelMenu,
                acciones = acciones.desdePlaylist(playlistDelMenu),
                onCerrar = { menuCancion = null; playlistDelMenu = null }
            )
        }
    }

    anadiendoALista?.let { grupo ->
        AnadirALista(grupo, colecciones) { anadiendoALista = null }
    }

    if (creandoLista) DialogoNuevaLista(onCerrar = { creandoLista = false }) { nombre ->
        if (!colecciones.crearLista(nombre)) android.widget.Toast.makeText(context, "Ya existe una lista con ese nombre", android.widget.Toast.LENGTH_SHORT).show()
        creandoLista = false
    }
}

// ---------- Vista principal de la Biblioteca ----------

// El título queda fijo arriba. La búsqueda, el filtro y los botones de sección flotan sobre la
// lista, que se desvanece al acercarse al título para que no se vea cortada.
@Composable
fun VistaPrincipalBiblioteca(
    canciones: List<Cancion>,
    albumes: List<GrupoAlbum>,
    artistas: BibliotecaArtistas,
    artistasBusqueda: List<Pair<String, List<Cancion>>>,
    // Lo que se ve en cada sección: ya filtrado y ordenado
    cancionesVisibles: List<Cancion>,
    albumesVisibles: List<GrupoAlbum>,
    marcasAlbumes: Map<String, MarcasAlbum>,
    artistasVisibles: List<Artista>,
    orden: OrdenBiblioteca,
    filtrosActivos: Boolean,
    onAbrirFiltros: () -> Unit,
    filtros: FiltrosAvanzados,
    onFiltros: (FiltrosAvanzados) -> Unit,
    onAbrirCarpetas: () -> Unit,
    columnas: Int,
    onColumnas: (Int) -> Unit,
    alfaContenido: androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    colecciones: Colecciones,
    acciones: AccionesReproductor,
    seccion: SeccionBiblioteca,
    onSeccion: (SeccionBiblioteca) -> Unit,
    enCuadricula: Boolean,
    onAlternarVista: () -> Unit,
    buscando: Boolean,
    consulta: String,
    onConsulta: (String) -> Unit,
    onActivarBusqueda: () -> Unit,
    onCancelarBusqueda: () -> Unit,
    onAbrirAlbum: (String) -> Unit,
    onAbrirArtista: (String) -> Unit, // identidad del artista
    listasBuscables: List<ListaBuscable>,
    onAbrirLista: (String) -> Unit,
    onMantener: (Cancion) -> Unit,
    estadosListas: EstadosListasBiblioteca,
    estadoPlegado: MutableFloatState,
    seleccion: SeleccionBiblioteca,
    onImportarLista: () -> Unit,
    listas: @Composable () -> Unit
) {
    // La fila que sale de Canciones sigue en el orden de Canciones (modos Continua y Bucle)
    val accionesCanciones = remember(acciones) { acciones.desdePlaylist(ORIGEN_CANCIONES) }
    // Cuánto del encabezado está escondido: 0 = completo, -alto = escondido
    val alturaEncabezadoState = remember { mutableIntStateOf(0) }
    var alturaEncabezado by alturaEncabezadoState
    var plegado by estadoPlegado
    // Al cambiar de columnas la cuadrícula «se asienta»: arranca un poco más chica y vuelve con un muelle
    // (las celdas, además, se deslizan a su nuevo lugar con animateItem)
    val asentado = remember { androidx.compose.animation.core.Animatable(1f) }
    var primeraVez by remember { mutableStateOf(true) }
    LaunchedEffect(columnas) {
        if (primeraVez) { primeraVez = false; return@LaunchedEffect }
        // Álbumes no «rebota»: se desvanece y aparece (CuadriculaAlbumes)
        if (seccion == SeccionBiblioteca.ALBUMES) { asentado.snapTo(1f); return@LaunchedEffect }
        asentado.snapTo(0.955f)
        asentado.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow))
    }

    // Al buscar, el encabezado siempre se muestra completo
    LaunchedEffect(buscando) { if (buscando) plegado = 0f }

    // Borde a borde: la barra de estado la reserva el encabezado; al plegarlo, la
    // reservan las píldoras y la lista pasa por detrás de la barra transparente.
    // `plegado` cambia en cada cuadro del desplazamiento: se lee al MEDIR (dentro de
    // estas funciones), no aquí, para que la pantalla no se recomponga en cada cuadro.
    val altoBarraEstado = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val reservaArriba: () -> Dp = remember(altoBarraEstado) {
        { reservaSuperior(altoBarraEstado, estadoPlegado.floatValue, alturaEncabezadoState.intValue) }
    }
    // Las listas no se filtran
    val etiquetas = remember(filtros, seccion) { if (seccion == SeccionBiblioteca.LISTAS) emptyList() else etiquetasDe(filtros) }
    val altoFlotante = AltoFilaFlotante + if (etiquetas.isEmpty()) 0.dp else AltoEtiquetas
    val espacioSuperior: () -> Dp = remember(reservaArriba, altoFlotante) { { AltoBarraBusqueda + altoFlotante + reservaArriba() } }
    Column(
        Modifier
            .fillMaxSize()
    ) {
        // ----- Encabezado fijo -----
        Column {
            Spacer(Modifier.statusBarsPadding())
            // El título grande se oculta al buscar, como en Apple Music
            AnimatedVisibility(visible = !buscando) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 20.dp, bottom = 4.dp)) {
                    Text(
                        "Biblioteca",
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    // Aquí y no junto a las secciones: con «Listas» son cuatro, y necesitan todo el ancho
                    if (seccion == SeccionBiblioteca.LISTAS) BotonBurbuja(R.drawable.ic_file_download, "Importar .m3u8 / .m3u", onClick = onImportarLista)
                    if (seccion == SeccionBiblioteca.CANCIONES && canciones.isNotEmpty()) {
                        BotonBurbuja(R.drawable.ic_folder, "Ver por carpetas", onClick = onAbrirCarpetas)
                        Spacer(Modifier.width(8.dp))
                    }
                    if (seccion != SeccionBiblioteca.LISTAS && canciones.isNotEmpty()) PildoraDividida(
                        izquierda = MitadPildora(
                            if (enCuadricula) R.drawable.ic_view_list else R.drawable.ic_grid,
                            if (enCuadricula) "Ver como lista" else "Ver como cuadrícula",
                            onClick = onAlternarVista
                        ),
                        derecha = MitadPildora(
                            R.drawable.ic_shuffle, "Reproducción mixta",
                            onClick = { accionesCanciones.mezclar(cancionesVisibles) }
                        ),
                        anchoMitad = 44.dp
                    )
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                buscando -> Column(Modifier.fillMaxSize().rellenoSuperiorVariable { AltoBarraBusqueda + reservaArriba() }) {
                    ResultadosBusqueda(
                        canciones, albumes, artistasBusqueda, consulta, acciones, seleccion = seleccion,
                        bibliotecaArtistas = artistas,
                        onAbrirAlbum = onAbrirAlbum, onAbrirArtista = onAbrirArtista, colecciones = colecciones,
                        listas = listasBuscables, onAbrirLista = onAbrirLista
                    )
                }

                canciones.isEmpty() -> Box(Modifier.fillMaxSize().rellenoSuperiorVariable { AltoBarraBusqueda + reservaArriba() }) {
                    MensajeVacio()
                }

                else -> Box(Modifier.fillMaxSize()) {
                    // El contenido ocupa todo el espacio y se desliza POR DEBAJO de las
                    // píldoras; solo deja un hueco arriba para que el primer elemento se vea.
                    CompositionLocalProvider(LocalEspacioSuperior provides espacioSuperior) {
                        // ----- Contenido con animación al cambiar de sección o de vista -----
                        AnimatedContent(
                            targetState = seccion to enCuadricula,
                            transitionSpec = {
                                val dir = targetState.first.ordinal.compareTo(initialState.first.ordinal)
                                if (dir != 0) {
                                    // Cambio de sección: se desliza hacia el lado elegido
                                    (slideInHorizontally(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { it * dir / 6 } +
                                        fadeIn(tween(220))) togetherWith
                                        (slideOutHorizontally(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { -it * dir / 6 } +
                                            fadeOut(tween(150)))
                                } else {
                                    // Lista <-> cuadrícula: aparece creciendo con un pequeño rebote
                                    (fadeIn(tween(220)) +
                                        scaleIn(spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.94f)) togetherWith
                                        fadeOut(tween(120))
                                }
                            },
                            label = "vistaBiblioteca",
                            modifier = Modifier
                                .fillMaxSize()
                                .desvanecerArriba(AltoBarraBusqueda)
                                .graphicsLayer {
                                    alpha = alfaContenido.value
                                    scaleX = asentado.value; scaleY = asentado.value
                                }
                                // Dos dedos: más o menos columnas (2 a 5) en las cuadrículas
                                .then(
                                if (enCuadricula) Modifier.zoomDeCuadricula(
                                    columnas, onColumnas,
                                    maximo = if (seccion == SeccionBiblioteca.ALBUMES) COLUMNAS_MAX_ALBUMES else COLUMNAS_MAX
                                ) else Modifier
                            )
                        ) { (s, cuadricula) ->
                            when (s) {
                                SeccionBiblioteca.ALBUMES ->
                                    if (cuadricula) CuadriculaAlbumes(albumesVisibles, acciones, onAbrirAlbum, estadosListas.gridAlbumes, seleccion, columnas = columnas, marcas = marcasAlbumes)
                                    else ListaAlbumes(albumesVisibles, acciones, onAbrirAlbum, estadosListas.listaAlbumes, seleccion, marcasAlbumes)

                                SeccionBiblioteca.CANCIONES ->
                                    if (cuadricula) CuadriculaCanciones(cancionesVisibles, accionesCanciones, onMantener, estadosListas.gridCanciones, seleccion, columnas = columnas)
                                    else ListaCanciones(cancionesVisibles, accionesCanciones, colecciones, onMantener, estadosListas.listaCanciones, seleccion)

                                SeccionBiblioteca.ARTISTAS ->
                                    if (cuadricula) CuadriculaArtistas(artistasVisibles, estadosListas.gridArtistas, columnas, onAbrirArtista)
                                    else ListaArtistas(artistasVisibles, estadosListas.listaArtistas, onAbrirArtista)

                                SeccionBiblioteca.LISTAS -> listas()
                            }
                        }
                        // Con filtros que no dejan nada
                        val sinResultados = when (seccion) {
                            SeccionBiblioteca.ALBUMES -> albumesVisibles.isEmpty()
                            SeccionBiblioteca.CANCIONES -> cancionesVisibles.isEmpty()
                            SeccionBiblioteca.ARTISTAS -> artistasVisibles.isEmpty()
                            SeccionBiblioteca.LISTAS -> false // Favoritas siempre está
                        }
                        // Debajo de la búsqueda y las píldoras, que flotan encima
                        if (sinResultados) Box(Modifier.fillMaxSize().rellenoSuperiorVariable { espacioSuperior() }) {
                            MensajeSuave("Nada coincide con los filtros. Cámbialos desde el botón de arriba.")
                        }
                    }

                    // ----- Índice A–Z en el borde derecho -----
                    // Solo con orden por título o artista; con otro orden se desvanece
                    val primeras: Map<Char, Int>? = remember(seccion, orden, cancionesVisibles, albumesVisibles, artistasVisibles) {
                        // Sin nada que mostrar, el índice tampoco
                        val vacia = when (seccion) {
                            SeccionBiblioteca.ALBUMES -> albumesVisibles.isEmpty()
                            SeccionBiblioteca.CANCIONES -> cancionesVisibles.isEmpty()
                            SeccionBiblioteca.ARTISTAS -> artistasVisibles.isEmpty()
                            SeccionBiblioteca.LISTAS -> true
                        }
                        if (!orden.criterio.alfabetico || vacia) null
                        else primerasPosiciones(
                            when (seccion) {
                                SeccionBiblioteca.ALBUMES -> albumesVisibles.map { if (orden.criterio == CriterioBiblioteca.ARTISTA) it.artista else it.nombre }
                                SeccionBiblioteca.CANCIONES -> cancionesVisibles.map { if (orden.criterio == CriterioBiblioteca.ARTISTA) it.artista else it.titulo }
                                SeccionBiblioteca.ARTISTAS -> artistasVisibles.map { it.nombre }
                                SeccionBiblioteca.LISTAS -> emptyList()
                            }
                        )
                    }
                    val primerasMostradas = remember { mutableStateOf<Map<Char, Int>>(emptyMap()) }
                    if (primeras != null) primerasMostradas.value = primeras
                    androidx.compose.animation.AnimatedVisibility(
                        visible = primeras != null,
                        enter = fadeIn(tween(220)),
                        exit = fadeOut(tween(160)),
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(bottom = EspacioFinal + 8.dp, end = 2.dp)
                            .rellenoSuperiorVariable { AltoBarraBusqueda + altoFlotante + reservaArriba() + 8.dp }
                            .fillMaxHeight()
                    ) {
                    IndiceAlfabetico(
                        primeras = primerasMostradas.value,
                        onSalto = { i ->
                            when (seccion) {
                                SeccionBiblioteca.ALBUMES ->
                                    if (enCuadricula) estadosListas.gridAlbumes.scrollToItem(i) else estadosListas.listaAlbumes.scrollToItem(i)
                                SeccionBiblioteca.CANCIONES ->
                                    if (enCuadricula) estadosListas.gridCanciones.scrollToItem(i) else estadosListas.listaCanciones.scrollToItem(i)
                                SeccionBiblioteca.ARTISTAS ->
                                    if (enCuadricula) estadosListas.gridArtistas.scrollToItem(i) else estadosListas.listaArtistas.scrollToItem(i)
                                SeccionBiblioteca.LISTAS -> {}
                            }
                        },
                        modifier = Modifier.fillMaxHeight()
                    )
                    }
                }
            }

            // ----- Flotan sobre el contenido: [búsqueda] [filtro] y, debajo, las píldoras -----
            // Sin fondo propio: entre y detrás de las píldoras se ve el contenido. Suben y bajan
            // juntas con el título.
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .rellenoSuperiorVariable { reservaArriba() }
            ) {
                BarraBusqueda(
                    consulta = consulta,
                    onConsulta = onConsulta,
                    buscando = buscando,
                    onActivar = onActivarBusqueda,
                    onCancelar = onCancelarBusqueda,
                    flotante = !buscando,
                    // Botón de orden y filtros, a un lado de la búsqueda; el punto avisa que hay algo distinto al predeterminado
                    acciones = {
                        // Las listas van siempre por nombre
                        if (seccion != SeccionBiblioteca.LISTAS) Box {
                            FilledTonalIconButton(
                                onClick = onAbrirFiltros,
                                shape = CircleShape,
                                modifier = Modifier.shadow(6.dp, CircleShape).size(48.dp)
                            ) {
                                Icon(painterResource(R.drawable.ic_sort), contentDescription = "Ordenar y filtrar", modifier = Modifier.size(22.dp))
                            }
                            if (filtrosActivos) {
                                Box(
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 2.dp, end = 2.dp)
                                        .size(12.dp)
                                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                                )
                            }
                        }
                    }
                )
                if (!buscando && canciones.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                    ) {
                        GrupoConectado(
                            opciones = SeccionBiblioteca.entries.map { it.titulo },
                            seleccion = seccion.ordinal,
                            onSeleccion = { onSeccion(SeccionBiblioteca.entries[it]) },
                            flotante = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (etiquetas.isNotEmpty()) EtiquetasDeFiltros(
                        etiquetas,
                        when (seccion) {
                            SeccionBiblioteca.ALBUMES -> albumesVisibles.size
                            SeccionBiblioteca.CANCIONES -> cancionesVisibles.size
                            else -> artistasVisibles.size
                        }, onFiltros
                    )
                }
            }
        }
    }
}

// Los filtros puestos, cada uno con su equis: se ve qué falta de la biblioteca sin abrir la hoja
@Composable
private fun EtiquetasDeFiltros(etiquetas: List<Pair<String, FiltrosAvanzados>>, quedan: Int, onFiltros: (FiltrosAvanzados) -> Unit) {
    val c = MaterialTheme.colorScheme
    LazyRow(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.fillMaxWidth().height(AltoEtiquetas).padding(bottom = 8.dp)
    ) {
        item { PildoraFlotante("Quedan $quedan", c.primary, c.onPrimary) }
        items(etiquetas) { (nombre, sinEl) -> PildoraFlotante(nombre, c.secondaryContainer, c.onSecondaryContainer, "Quitar $nombre") { onFiltros(sinEl) } }
        if (etiquetas.size > 1) item { PildoraFlotante("Quitar todos", c.surfaceContainerHigh, c.onSurface, "Quitar todos los filtros") { onFiltros(FiltrosAvanzados()) } }
    }
}

@Composable
private fun PildoraFlotante(texto: String, fondo: Color, tinta: Color, descripcion: String? = null, onClick: (() -> Unit)? = null) = Row(
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    modifier = Modifier.shadow(3.dp, CircleShape).background(fondo.copy(alpha = 1f), CircleShape)
        .then(if (onClick == null) Modifier else Modifier.clickable(onClickLabel = descripcion, role = Role.Button, onClick = onClick)).height(40.dp).padding(horizontal = 14.dp)
) {
    Text(texto, color = tinta, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    if (onClick != null) Icon(painterResource(R.drawable.ic_close), null, Modifier.size(16.dp), tint = tinta)
}

// Lo que pasa por los primeros `alto` se va haciendo transparente (sirve sobre cualquier fondo)
private fun Modifier.desvanecerArriba(alto: Dp): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                0f to androidx.compose.ui.graphics.Color.Transparent,
                1f to androidx.compose.ui.graphics.Color.Black,
                endY = alto.toPx()
            ),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
        )
    }

// Estados de scroll de las seis vistas de Biblioteca (lista y cuadrícula por pestaña)
@Stable
class EstadosListasBiblioteca(
    val listaAlbumes: LazyListState,
    val listaCanciones: LazyListState,
    val listaArtistas: LazyListState,
    val gridAlbumes: LazyGridState,
    val gridCanciones: LazyGridState,
    val gridArtistas: LazyGridState
)
