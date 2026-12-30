package com.project.nepantla

import androidx.compose.foundation.border
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.statusBarsPadding
import android.widget.Toast
import androidx.compose.animation.togetherWith
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedContent
import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star
import androidx.graphics.shapes.toPath
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin


// ---------- Inicio ----------

@Composable
fun PantallaInicio(
    canciones: List<Cancion>,
    porId: Map<Long, Cancion>,
    audiolibros: List<Cancion>,
    acciones: AccionesReproductor,
    colecciones: Colecciones,
    onBuscar: () -> Unit,
    onAjustes: () -> Unit = {}
) {
    // Las que arma la app: al entrar, y otra vez si cambia la biblioteca o termina el análisis
    val context = LocalContext.current
    val analizando = AnalizadorBiblioteca.avance?.corriendo == true
    LaunchedEffect(porId, analizando) { PlaylistsAutomaticas.actualizar(context) }
    val dia = remember { System.currentTimeMillis().let { (it + java.util.TimeZone.getDefault().getOffset(it)) / 86_400_000L } }
    // La de hoy solo cambia cada día, aunque se siga escuchando. Aquí y no en el contenido: si Android cerró la app con ella abierta, al volver hace falta
    val deHoy = remember(canciones, dia, Historial.enMemoria) {
        if (!Historial.enMemoria) emptyList()
        else mezclaDelDia(canciones.filter { it.id !in colecciones.noGustan }, Historial.veces(context), colecciones.favoritos + colecciones.preferentes, dia)
    }
    LaunchedEffect(deHoy) { PlaylistsAutomaticas.deHoy = deHoy }
    val mezclas = remember(deHoy, PlaylistsAutomaticas.listas, dia) { mezclasDeInicio(deHoy, PlaylistsAutomaticas.listas, dia) }
    // La clave de la playlist abierta
    var playlist by rememberSaveable { mutableStateOf<String?>(null) }
    var menuCancion by remember { mutableStateOf<Cancion?>(null) }
    var anadiendo by remember { mutableStateOf<List<Cancion>?>(null) }
    AtrasEnPestana(enabled = playlist != null) { playlist = null }
    // «Juntos» (PantallaConectar.kt): también está en Ajustes
    var enJuntos by rememberSaveable { mutableStateOf(false) }
    AtrasEnPestana(enabled = enJuntos) { enJuntos = false }
    // Inicio ⇄ Perfil, Juntos o una playlist (con transición suave)
    var enPerfil by rememberSaveable { mutableStateOf(false) }
    // Guardados aquí: al volver de Perfil o de una lista, Inicio sigue donde estaba
    val estadoInicio = androidx.compose.foundation.lazy.rememberLazyListState()
    var verTodo by rememberSaveable { mutableStateOf<ListaInicio?>(null) }
    AlReseleccionar {
        when {
            enPerfil -> enPerfil = false
            enJuntos -> enJuntos = false
            playlist != null -> playlist = null
            verTodo != null -> verTodo = null
            else -> estadoInicio.animateScrollToItem(0)
        }
    }
    AnimatedContent(
        targetState = Triple(enPerfil, enJuntos, playlist),
        transitionSpec = {
            (fadeIn(tween(220)) + scaleIn(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.96f)) togetherWith
                fadeOut(tween(120))
        },
        label = "inicioPerfil"
    ) { (perfil, juntos, abierta) ->
        if (juntos) {
            var pagina by rememberSaveable { mutableStateOf(PaginaJuntos.INICIO) }
            PaginaConTitulo(pagina.titulo, onAtras = { if (pagina == PaginaJuntos.INICIO) enJuntos = false else pagina = PaginaJuntos.INICIO }) { AjustesConectar(pagina) { pagina = it } }
        }
        else if (perfil) {
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                PantallaPerfil(canciones, colecciones, onAtras = { enPerfil = false })
            }
        } else if (abierta != null) {
            VistaDeLista(
                clave = abierta, porId = porId, colecciones = colecciones, acciones = acciones,
                onAtras = { playlist = null }, onAnadirALista = { anadiendo = it }, onMantener = { menuCancion = it }
            )
        } else {
            // Arrastrar hacia abajo desde el saludo: actualiza la biblioteca
            ActualizarAlArrastrar(Modifier.fillMaxSize()) {
                // El historial llega del disco mientras se lee la biblioteca (NepantlaApp): se espera, en vez de
                // pintar Inicio sin él y cambiarlo enseguida
                if (Historial.enMemoria) ContenidoInicio(canciones, audiolibros, mezclas, acciones, colecciones, estadoInicio, verTodo, { verTodo = it }, onPlaylist = { playlist = it }, onPerfil = { enPerfil = true }, onJuntos = { enJuntos = true }, onBuscar = onBuscar, onAjustes = onAjustes)
            }
        }
    }
    anadiendo?.let { grupo -> AnadirALista(grupo, colecciones) { anadiendo = null } }
    menuCancion?.let { c ->
        MenuCancion(cancion = c, colecciones = colecciones, listaActual = null, acciones = acciones.desdePlaylist(playlist), onCerrar = { menuCancion = null })
    }
}

// Saludos cortos (caben en una línea) según la hora; cada vez que se entra toca uno
internal fun saludosDe(hora: Int): List<String> = when (hora) {
    in 0..4 -> listOf("¿Trasnochando?", "Modo desvelo", "La noche es joven")
    in 5..11 -> listOf("Buenos días", "Arriba con ritmo", "¿Café y música?")
    in 12..16 -> listOf("Buenas tardes", "Pausa musical", "¿Qué suena hoy?")
    in 17..19 -> listOf("Hora dorada", "Cae la tarde", "Buen atardecer")
    else -> listOf("Buenas noches", "Modo nocturno", "Para cerrar el día")
}

// Mezcla del día: lo más escuchado y las favoritas, completado con canciones que
// cambian cada día
internal fun mezclaDelDia(
    canciones: List<Cancion>, veces: Map<Long, Int>, favoritos: Set<Long>, dia: Long, total: Int = 25
): List<Cancion> {
    val azar = canciones.shuffled(java.util.Random(dia))
    val escuchadas = azar.filter { (veces[it.id] ?: 0) > 0 }.sortedByDescending { veces[it.id] }.take(total / 2)
    val queridas = azar.filter { it.id in favoritos }.take(total / 4)
    return (escuchadas + queridas + azar).distinctBy { it.id }.take(total).shuffled(java.util.Random(dia))
}

// Un disco de «Recién agregadas»: todas sus pistas en la biblioteca y qué es
private class DiscoNuevo(val pistas: List<Cancion>, val tipo: TipoDisco) {
    val esCancion get() = tipo == TipoDisco.CANCION
}

private enum class ListaInicio(val titulo: String) { VUELVE("Vuelve a escuchar"), NUEVAS("Recién agregadas"), AUDIOLIBROS("Audiolibros") }

@Composable
private fun ContenidoInicio(
    canciones: List<Cancion>,
    audiolibros: List<Cancion>,
    mezclas: List<MezclaDeInicio>,
    acciones: AccionesReproductor,
    colecciones: Colecciones,
    estado: androidx.compose.foundation.lazy.LazyListState,
    verTodo: ListaInicio?,
    onVerTodo: (ListaInicio?) -> Unit,
    onPlaylist: (String) -> Unit,
    onPerfil: () -> Unit,
    onJuntos: () -> Unit,
    onBuscar: () -> Unit,
    onAjustes: () -> Unit
) {
    val tema = TemasUsuario.elegido
    if (canciones.isEmpty() && audiolibros.isEmpty()) {
        MensajeVacio()
        // Sin música también hay que poder llegar a Ajustes, si el tema lo dejó solo aquí
        if (PiezaEncabezado.AJUSTES in encabezadoDeInicio(tema)) Box(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), contentAlignment = Alignment.TopEnd) {
            IconButton(onAjustes) { Icon(painterResource(R.drawable.ic_tune), "Ajustes") }
        }
        return
    }
    val context = LocalContext.current
    val irAlAlbum = LocalIrAlAlbum.current
    val actual = LocalEstadoReproductor.current?.idActual
    val saludo = remember { saludosDe(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)).random() }
    // El historial se vuelve a leer al cambiar de canción
    val recientesIds = remember(actual) { Historial.recientes(context) }
    val vuelve = remember(canciones, recientesIds) {
        val porId = canciones.associateBy { it.id }
        recientesIds.mapNotNull { porId[it] }.distinctBy { it.identidadAlbum }.take(20)
    }
    val nuevas = remember(canciones) {
        canciones.sortedByDescending { it.fechaAgregada }.distinctBy { it.identidadAlbum }.take(20)
    }
    // Qué es cada una de las recién agregadas: con todo su álbum, no solo con la canción que se ve
    val discosNuevos = remember(canciones, nuevas) {
        val claves = nuevas.mapTo(HashSet()) { it.identidadAlbum }
        canciones.filter { it.identidadAlbum in claves }.groupBy { it.identidadAlbum }
            .mapValues { (_, pistas) -> DiscoNuevo(pistas, tipoDeDisco(pistas.first().album, pistas)) }
    }
    // Pulsación larga en una canción: selección múltiple, con el mismo panel que en Biblioteca
    val seleccion = remember { SeleccionBiblioteca() }
    var anadiendo by remember { mutableStateOf<List<Cancion>?>(null) }
    val eliminar = rememberEliminador { seleccion.salir() }
    LaunchedEffect(seleccion.activa) {
        EstadoUI.seleccionActiva = seleccion.activa
    }
    DisposableEffect(Unit) { onDispose { EstadoUI.seleccionActiva = false } }
    fun elegidas() = (canciones + audiolibros).filter { seleccion.contiene(claveCancion(it)) }
    // Lo que «Seleccionar todo» abarca: la lista abierta o las filas que se ven
    fun clavesVisibles(): List<String> = when (verTodo) {
        ListaInicio.VUELVE -> vuelve.map { claveCancion(it) }
        ListaInicio.NUEVAS -> nuevas.map { claveCancion(it) }
        ListaInicio.AUDIOLIBROS -> seleccion.alcance
        null -> (vuelve + audiolibros + nuevas).map { claveCancion(it) }
    }

    // Arriba, el fondo toma un poco del color de la mezcla que está enfrente (video de Andrew, 29 dic 2026)
    var enfrente by remember { mutableStateOf<Long?>(null) }
    val tono by animateColorAsState(rememberTonos(enfrente).caja, tween(450), label = "fondoDeMezcla")
    Box(Modifier.fillMaxSize()) {
    // Sin el carrusel no hay ninguna enfrente, aunque la hubiera con el tema de antes
    val conCarrusel = SeccionDeInicio.MEZCLAS in seccionesDeInicio(tema) && tema?.inicio?.mezclas != MezclasTema.TARJETAS
    if (enfrente != null && conCarrusel && verTodo == null) Box(
        Modifier.fillMaxWidth().height(420.dp)
            .graphicsLayer { alpha = if (estado.firstVisibleItemIndex > 1) 0f else 1f - (estado.firstVisibleItemScrollOffset + estado.firstVisibleItemIndex * 200f).div(600f).coerceIn(0f, 1f) }
            .drawBehind { drawRect(Brush.verticalGradient(listOf(tono.copy(alpha = 0.55f), tono.copy(alpha = 0f)))) }
    )
    Box {
    // La lista completa entra con un acercamiento suave; al volver, al revés
    AnimatedContent(
        targetState = verTodo,
        transitionSpec = {
            val entra = targetState != null
            (fadeIn(tween(320, delayMillis = 60)) + scaleIn(tween(380, delayMillis = 60), initialScale = if (entra) 0.90f else 1.06f)) togetherWith
                (fadeOut(tween(180)) + androidx.compose.animation.scaleOut(tween(260), targetScale = if (entra) 1.06f else 0.90f))
        },
        label = "inicioLista"
    ) { abierta ->
    if (abierta == ListaInicio.AUDIOLIBROS) {
        ListaDeAudiolibros(audiolibros, acciones, colecciones, seleccion) { onVerTodo(null) }
    } else if (abierta != null) {
        val esNuevas = abierta == ListaInicio.NUEVAS
        ListaCompletaInicio(
            abierta.titulo, if (esNuevas) nuevas else vuelve, acciones, colecciones, seleccion, if (esNuevas) discosNuevos else emptyMap()
        ) { onVerTodo(null) }
    } else
    LazyColumn(
        state = estado,
        // Arriba: el saludo deja libre la barra de estado; abajo: pasa detrás del
        // mini reproductor y la barra de pestañas
        contentPadding = PaddingValues(
            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 20.dp,
            bottom = EspacioFinal
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Con una selección abierta no se sale de Inicio
        val sinElegir = { accion: () -> Unit -> { if (!seleccion.activa) accion() } }
        for (seccion in seccionesDeInicio(tema)) when (seccion) {
            SeccionDeInicio.ENCABEZADO -> item(key = "encabezado") {
                EncabezadoDeInicio(
                    encabezadoDeInicio(tema), if (tema?.inicio?.saludo == SaludoTema.NOMBRE) nombreDePestana(tema, PiezaNavegacion.INICIO) else saludo, onPerfil,
                    onJuntos = sinElegir(onJuntos), onBuscar = sinElegir(onBuscar), onAjustes = sinElegir(onAjustes)
                )
            }
            SeccionDeInicio.ACCESOS -> item(key = "accesos") {
                Box(Modifier.animateItem(fadeInSpec = tween(450))) {
                    AccesosDeInicio(vuelve, onFavoritas = sinElegir { onPlaylist(LISTA_FAVORITAS) }) { album -> if (!seleccion.activa) irAlAlbum(album) }
                }
            }
            SeccionDeInicio.MEZCLAS -> if (mezclas.isNotEmpty()) item(key = "mezcla") {
                Box(Modifier.animateItem()) {
                    if (tema?.inicio?.mezclas == MezclasTema.TARJETAS) FilaDeMezclas(mezclas) { if (!seleccion.activa) onPlaylist(it.clave) }
                    else CarruselDeMezclas(
                        mezclas, onReproducir = { acciones.desdePlaylist(it.clave).reproducir(it.canciones, 0) },
                        onEnfrente = { enfrente = it.canciones.firstOrNull()?.id }
                    ) { if (!seleccion.activa) onPlaylist(it.clave) }
                }
            }
            SeccionDeInicio.HECHAS -> if (PlaylistsAutomaticas.listas.isNotEmpty()) item(key = "playlists") {
                Box(Modifier.animateItem(fadeInSpec = tween(450))) { FilaDePlaylists(PlaylistsAutomaticas.listas) { if (!seleccion.activa) onPlaylist(it) } }
            }
            SeccionDeInicio.AUDIOLIBROS -> if (audiolibros.isNotEmpty()) item(key = "audiolibros") {
                Box(Modifier.animateItem(fadeInSpec = tween(450))) {
                    FilaDeAudiolibros(
                        audiolibros, acciones, seleccion,
                        onVerTodo = { onVerTodo(ListaInicio.AUDIOLIBROS) }
                    )
                }
            }
            SeccionDeInicio.VUELVE -> if (vuelve.isNotEmpty()) item(key = "vuelve") {
                Box(Modifier.animateItem(fadeInSpec = tween(450))) {
                    FilaDeCanciones(ListaInicio.VUELVE.titulo, vuelve, acciones, seleccion) { onVerTodo(ListaInicio.VUELVE) }
                }
            }
            SeccionDeInicio.NUEVAS -> item(key = "nuevas") {
                Box(Modifier.animateItem(fadeInSpec = tween(450))) {
                    FilaDeCanciones(ListaInicio.NUEVAS.titulo, nuevas, acciones, seleccion, discosNuevos) { onVerTodo(ListaInicio.NUEVAS) }
                }
            }
        }
    }
    }
    }

    PanelSeleccionCanciones(
        seleccion = seleccion,
        elegidas = ::elegidas,
        acciones = acciones,
        colecciones = colecciones,
        onSeleccionarTodo = { seleccion.elegirTodos(clavesVisibles()) },
        onAnadirALista = { anadiendo = it },
        onEliminar = { eliminar(elegidas()) },
        onIrAlAlbum = irAlAlbumDeLaSeleccion(seleccion, ::elegidas) { irAlAlbum(it) },
        onEcualizar = ecualizarLaSeleccion(seleccion, ::elegidas),
        dependeDe = arrayOf(canciones, audiolibros)
    )
    }
    AtrasEnPestana(enabled = seleccion.activa) { seleccion.salir() }
    anadiendo?.let { grupo -> AnadirALista(grupo, colecciones) { anadiendo = null } }
}

// Lo de arriba: las piezas que diga el tema, en su orden
@Composable
private fun EncabezadoDeInicio(
    piezas: List<PiezaEncabezado>, saludo: String, onPerfil: () -> Unit, onJuntos: () -> Unit, onBuscar: () -> Unit, onAjustes: () -> Unit
) {
    if (piezas.isEmpty()) return
    val c = MaterialTheme.colorScheme
    val grande = TemasUsuario.elegido?.inicio?.titulos == TitulosInicioTema.GRANDES
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = if (piezas.first() == PiezaEncabezado.SALUDO) 20.dp else 16.dp, end = 4.dp)) {
        piezas.forEach { p ->
            when (p) {
                PiezaEncabezado.PERFIL -> Box(Modifier.padding(end = if (p == piezas.last()) 12.dp else 14.dp)) { AvatarPerfil(if (p == piezas.first()) 48.dp else 40.dp, onClick = onPerfil) }
                // Una sola línea: si no cabe, la letra se achica
                PiezaEncabezado.SALUDO -> BasicText(
                    saludo,
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold, color = c.onSurface),
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = if (grande) 34.sp else 28.sp),
                    modifier = Modifier.weight(1f)
                )
                PiezaEncabezado.AJOLOTE -> {
                    if (PreferenciasVisuales.ajolote) Dibujo(AJOLOTE_FELIZ, Modifier.padding(start = 8.dp).width(44.dp))
                    Spacer(Modifier.width(8.dp))
                }
                PiezaEncabezado.JUNTOS -> IconButton(onJuntos) { Icon(painterResource(R.drawable.ic_conectar), "Juntos: otros teléfonos y modo fiesta") }
                PiezaEncabezado.BUSCAR -> IconButton(onBuscar) { Icon(painterResource(R.drawable.ic_search), "Buscar en tu música") }
                PiezaEncabezado.AJUSTES -> IconButton(onAjustes) { Icon(painterResource(R.drawable.ic_tune), "Ajustes") }
                PiezaEncabezado.ESPACIO -> Spacer(Modifier.weight(1f))
            }
        }
    }
}

// Cuántos discos acompañan a Favoritas en los accesos: con ella, cuatro renglones de dos
private const val ACCESOS = 7

// Tarjetas bajas de dos en dos: Favoritas y los últimos discos que se oyeron
@Composable
private fun AccesosDeInicio(vuelve: List<Cancion>, onFavoritas: () -> Unit, onAlbum: (String) -> Unit) {
    val discos = vuelve.take(ACCESOS).let { if (it.size % 2 == 0) it.dropLast(1) else it }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        (listOf<Cancion?>(null) + discos).chunked(2).forEach { dos ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                dos.forEach { c -> Acceso(c, Modifier.weight(1f)) { if (c == null) onFavoritas() else onAlbum(c.identidadAlbum) } }
            }
        }
    }
}

// null: Favoritas
@Composable
private fun Acceso(c: Cancion?, modifier: Modifier, onClick: () -> Unit) {
    val colores = MaterialTheme.colorScheme
    val forma = RoundedCornerShape(esquina(12).coerceAtMost(20.dp))
    Row(
        modifier.height(56.dp).presionable(onClick = onClick, interaccion = remember { MutableInteractionSource() }, forma = forma).background(colores.surfaceContainerHigh),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (c != null) Caratula(c.album, tamano = 56.dp, esquinas = 0.dp, id = c.id, resolucionMax = 144)
        else Box(Modifier.size(56.dp).background(colores.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_favorite), null, Modifier.size(24.dp), tint = colores.onPrimaryContainer)
        }
        Text(
            c?.album ?: "Favoritas", Modifier.padding(horizontal = 10.dp).weight(1f), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = colores.onSurface,
            maxLines = 2, overflow = TextOverflow.Ellipsis
        )
    }
}

// Las mezclas en tarjetas quietas, en vez del carrusel
@Composable
private fun FilaDeMezclas(mezclas: List<MezclaDeInicio>, onAbrir: (MezclaDeInicio) -> Unit) {
    val lado = ladoDeInicio()
    Column {
        TituloDeInicio("Tus mezclas")
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(mezclas, key = { it.clave }) { m ->
                Column(Modifier.width(lado)) {
                    Box(Modifier.presionable(onClick = { onAbrir(m) }, interaccion = remember { MutableInteractionSource() }, forma = RoundedCornerShape(esquina(24)))) {
                        PortadaDeLista(m.titulo, remember(m.canciones) { portadasDeLista(m.canciones) }, lado, esquina(24), resolucionMax = 256)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(m.titulo, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                    Text(
                        artistasDeMezcla(m.canciones), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, minLines = 2, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp)
                    )
                }
            }
        }
    }
}

// Lo que miden las portadas de las filas de Inicio
private fun ladoDeInicio() = (TemasUsuario.elegido?.inicio?.portadas ?: 132).dp

// El título de una sección, chico y del color del tema (o grande y del color del texto, si un tema lo pide), con «Ver todo» del otro lado
@Composable
internal fun TituloDeInicio(titulo: String, onVerTodo: (() -> Unit)? = null) {
    val c = MaterialTheme.colorScheme
    val grande = TemasUsuario.elegido?.inicio?.titulos == TitulosInicioTema.GRANDES
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = if (grande) 20.dp else 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            titulo, Modifier.weight(1f), style = if (grande) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
            fontWeight = if (grande) FontWeight.Bold else FontWeight.SemiBold, color = if (grande) c.onSurface else c.primary
        )
        if (onVerTodo != null) TextButton(onClick = onVerTodo) { Text("Ver todo", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
    }
}

// Las que arma la app con el análisis y el historial. Con cuatro portadas, como las demás listas
@Composable
internal fun FilaDePlaylists(armadas: Map<PlaylistAutomatica, List<Cancion>>, onAbrir: (String) -> Unit) {
    val lado = ladoDeInicio()
    Column {
        TituloDeInicio("Hechas para ti")
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(armadas.entries.toList(), key = { it.key.clave }) { (playlist, canciones) ->
                Column(Modifier.animateItem().width(lado)) {
                    Box(
                        Modifier.presionable(
                            onClick = { onAbrir(playlist.clave) }, interaccion = remember { MutableInteractionSource() }, forma = RoundedCornerShape(esquina(24))
                        )
                    ) {
                        Box(Modifier.size(lado)) { PortadaDeLista(playlist.titulo, remember(canciones) { portadasDeLista(canciones) }, lado, esquina(24), resolucionMax = 256) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(playlist.titulo, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                    Text(
                        playlist.detalle, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FilaDeCanciones(
    titulo: String, lista: List<Cancion>, acciones: AccionesReproductor,
    seleccion: SeleccionBiblioteca,
    // Con discos (por identidad de álbum): cada portada dice qué es y, si no es una canción, lleva el nombre del
    // disco y tocarla lo abre
    discos: Map<String, DiscoNuevo> = emptyMap(),
    onVerTodo: () -> Unit
) {
    val irAlAlbum = LocalIrAlAlbum.current
    val lado = ladoDeInicio()
    Column {
        TituloDeInicio(titulo, onVerTodo)
        val fila = androidx.compose.foundation.lazy.rememberLazyListState()
        // Lo nuevo entra por la izquierda: si la fila estaba al principio, se ve llegar
        LaunchedEffect(lista.firstOrNull()?.id) { if (fila.firstVisibleItemIndex <= 1) fila.animateScrollToItem(0) }
        LazyRow(
            state = fila,
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(lista, key = { _, c -> c.id }) { i, c ->
                val toque = remember { MutableInteractionSource() }
                val clave = claveCancion(c)
                val disco = discos[c.identidadAlbum]
                val elegido = seleccion.activa && seleccion.contiene(clave)
                val escala by animateFloatAsState(if (elegido) 0.88f else 1f, label = "escalaElegidaInicio")
                Column(
                    Modifier
                        .animateItem(fadeInSpec = tween(500), placementSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow))
                        .width(lado)
                ) {
                    // Solo el cuadrado de la portada se oprime y se ilumina; el texto no
                    Box(
                        Modifier
                            .graphicsLayer { scaleX = escala; scaleY = escala }
                            .presionable(
                                onClick = {
                                    when {
                                        seleccion.activa -> seleccion.alternar(clave)
                                        disco == null || disco.esCancion -> acciones.reproducir(lista, i)
                                        else -> irAlAlbum(c.identidadAlbum)
                                    }
                                },
                                interaccion = toque,
                                forma = RoundedCornerShape(esquina(24)),
                                onLongClick = { seleccion.mantener(clave) }
                            )
                    ) {
                        Caratula(texto = c.titulo, tamano = lado, esquinas = esquina(24), id = c.id, resolucionMax = 256)
                        disco?.let { EtiquetaPortada(it.tipo.etiqueta, Modifier.align(Alignment.TopStart).padding(8.dp)) }
                        MarcaSeleccion(elegido, Modifier.align(Alignment.TopEnd).padding(6.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(if (disco == null || disco.esCancion) c.titulo else c.album, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                    Text(
                        c.artista, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ListaCompletaInicio(
    titulo: String, lista: List<Cancion>, acciones: AccionesReproductor,
    colecciones: Colecciones, seleccion: SeleccionBiblioteca, discos: Map<String, DiscoNuevo>, onAtras: () -> Unit
) {
    val irAlAlbum = LocalIrAlAlbum.current
    // Con una selección abierta, «atrás» la cierra antes que la lista
    AtrasEnPestana(enabled = !seleccion.activa, onBack = onAtras)
    val filas = androidx.compose.foundation.lazy.rememberLazyListState()
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = 24.dp)) {
    EncabezadoDePagina(titulo, onAtras, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    LazyColumn(
        state = filas, contentPadding = PaddingValues(top = 8.dp, bottom = EspacioFinal), verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.weight(1f).fillMaxWidth().fundirBajoElTitulo { filas.subido() }
    ) {
        itemsIndexed(lista, key = { _, c -> c.id }) { i, c ->
            val clave = claveCancion(c)
            val disco = discos[c.identidadAlbum]?.takeUnless { it.esCancion }
            if (disco != null) FilaAlbumAgrupada(
                GrupoAlbum(c.identidadAlbum, c.album, disco.pistas), posicion = i, total = lista.size,
                seleccionado = seleccion.activa && seleccion.contiene(clave),
                onClick = { if (seleccion.activa) seleccion.alternar(clave) else irAlAlbum(c.identidadAlbum) },
                onMantener = { seleccion.mantener(clave) },
                tipo = disco.tipo.etiqueta
            ) else FilaCancionAgrupada(
                c, posicion = i, total = lista.size,
                favorito = colecciones.esFavorito(c.id),
                seleccionado = seleccion.activa && seleccion.contiene(clave),
                onClick = { if (seleccion.activa) seleccion.alternar(clave) else acciones.reproducir(lista, i) },
                onMantener = { seleccion.mantener(clave) },
                onAlternar = acciones.alternar
            )
        }
    }
    }
}
