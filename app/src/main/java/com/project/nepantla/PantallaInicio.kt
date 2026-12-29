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
    onBuscar: () -> Unit
) {
    // Las que arma la app: al entrar, y otra vez si cambia la biblioteca o termina el análisis
    val context = LocalContext.current
    val analizando = AnalizadorBiblioteca.avance?.corriendo == true
    LaunchedEffect(porId, analizando) { PlaylistsAutomaticas.actualizar(context) }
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
        if (juntos) PaginaConTitulo("Juntos", onAtras = { enJuntos = false }) { AjustesConectar() }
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
                if (Historial.enMemoria) ContenidoInicio(canciones, audiolibros, acciones, colecciones, estadoInicio, verTodo, { verTodo = it }, onPlaylist = { playlist = it }, onPerfil = { enPerfil = true }, onJuntos = { enJuntos = true }, onBuscar = onBuscar)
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
    acciones: AccionesReproductor,
    colecciones: Colecciones,
    estado: androidx.compose.foundation.lazy.LazyListState,
    verTodo: ListaInicio?,
    onVerTodo: (ListaInicio?) -> Unit,
    onPlaylist: (String) -> Unit,
    onPerfil: () -> Unit,
    onJuntos: () -> Unit,
    onBuscar: () -> Unit
) {
    if (canciones.isEmpty() && audiolibros.isEmpty()) {
        MensajeVacio()
        return
    }
    val context = LocalContext.current
    val irAlAlbum = LocalIrAlAlbum.current
    val actual = LocalEstadoReproductor.current?.idActual
    val saludo = remember { saludosDe(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)).random() }
    val dia = remember { System.currentTimeMillis().let { (it + java.util.TimeZone.getDefault().getOffset(it)) / 86_400_000L } }
    // El historial se vuelve a leer al cambiar de canción; la mezcla solo cambia cada día
    val recientesIds = remember(actual) { Historial.recientes(context) }
    val mezcla = remember(canciones, dia) { mezclaDelDia(canciones.filter { it.id !in colecciones.noGustan }, Historial.veces(context), colecciones.favoritos + colecciones.preferentes, dia) }
    val hayHistorial = recientesIds.isNotEmpty()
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
    var panelExpandido by remember { mutableStateOf(true) }
    var altoPanel by remember { mutableIntStateOf(0) }
    var anadiendo by remember { mutableStateOf<List<Cancion>?>(null) }
    val colapsarAlDesplazar = rememberColapsarAlDesplazar(seleccion.activa) { panelExpandido = false }
    val eliminar = rememberEliminador { seleccion.salir() }
    LaunchedEffect(seleccion.activa) {
        if (seleccion.activa) panelExpandido = true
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
    val espacioInferior = if (seleccion.activa) with(LocalDensity.current) { altoPanel.toDp() } + 12.dp else EspacioFinal

    Box(Modifier.fillMaxSize().nestedScroll(colapsarAlDesplazar)) {
    CompositionLocalProvider(LocalEspacioInferior provides espacioInferior) {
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
        verticalArrangement = Arrangement.spacedBy(20.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 20.dp)) {
                AvatarPerfil(52.dp, onClick = onPerfil)
                Spacer(Modifier.width(14.dp))
                // Una sola línea: si no cabe, la letra se achica
                BasicText(
                    saludo,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface
                    ),
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = 28.sp),
                    modifier = Modifier.weight(1f)
                )
                if (PreferenciasVisuales.ajolote) Dibujo(AJOLOTE_FELIZ, Modifier.padding(start = 8.dp).width(44.dp))
                Spacer(Modifier.width(8.dp))
                // Con una selección abierta no se sale de Inicio
                PildoraDividida(
                    izquierda = MitadPildora(R.drawable.ic_conectar, "Juntos: otros teléfonos y modo fiesta", onClick = { if (!seleccion.activa) onJuntos() }),
                    derecha = MitadPildora(R.drawable.ic_search, "Buscar en tu música", onClick = { if (!seleccion.activa) onBuscar() }),
                    anchoMitad = 44.dp
                )
            }
        }
        item(key = "mezcla") {
            Box(Modifier.animateItem()) {
                androidx.compose.animation.Crossfade(mezcla, animationSpec = tween(450), label = "mezcla") { actualMezcla ->
                    TarjetaMezcla(actualMezcla, hayHistorial, acciones, onMezclarTodo = { acciones.mezclar(canciones) })
                }
            }
        }
        if (PlaylistsAutomaticas.listas.isNotEmpty()) {
            item(key = "playlists") {
                Box(Modifier.animateItem(fadeInSpec = tween(450))) {
                    // Con una selección abierta no se sale de Inicio
                    FilaDePlaylists(PlaylistsAutomaticas.listas) { if (!seleccion.activa) onPlaylist(it) }
                }
            }
        }
        if (audiolibros.isNotEmpty()) {
            item(key = "audiolibros") {
                Box(Modifier.animateItem(fadeInSpec = tween(450))) {
                    FilaDeAudiolibros(
                        audiolibros, acciones, seleccion,
                        onVerTodo = { onVerTodo(ListaInicio.AUDIOLIBROS) }
                    )
                }
            }
        }
        if (vuelve.isNotEmpty()) {
            item(key = "vuelve") {
                Box(Modifier.animateItem(fadeInSpec = tween(450))) {
                    FilaDeCanciones(ListaInicio.VUELVE.titulo, vuelve, acciones, seleccion) { onVerTodo(ListaInicio.VUELVE) }
                }
            }
        }
        item(key = "nuevas") {
            Box(Modifier.animateItem(fadeInSpec = tween(450))) {
                FilaDeCanciones(ListaInicio.NUEVAS.titulo, nuevas, acciones, seleccion, discosNuevos) { onVerTodo(ListaInicio.NUEVAS) }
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
        expandido = panelExpandido,
        onCambiarExpandido = { panelExpandido = it },
        onAlto = { altoPanel = it },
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

@Composable
private fun TarjetaMezcla(
    mezcla: List<Cancion>, hayHistorial: Boolean, acciones: AccionesReproductor, onMezclarTodo: () -> Unit
) {
    val primera = mezcla.firstOrNull() ?: return
    // Dos portadas distintas asoman a la derecha
    val portadas = mezcla.distinctBy { it.identidadAlbum }.take(2)
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(32.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
    ) {
        Box(Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).size(width = 132.dp, height = 190.dp)) {
            portadas.forEachIndexed { i, c ->
                Box(
                    Modifier
                        .align(if (i == 0) Alignment.TopCenter else Alignment.BottomEnd)
                        .graphicsLayer { rotationZ = if (i == 0) 12f else -10f }
                        // Borde: una canción sin portada no se pierde contra la tarjeta
                        .border(2.dp, MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.30f), RoundedCornerShape(20.dp))
                ) {
                    Caratula(texto = c.titulo, tamano = 100.dp, esquinas = 20.dp, id = c.id, resolucionMax = 256)
                }
            }
        }
        Column(Modifier.padding(20.dp).padding(end = 124.dp)) {
            val color = MaterialTheme.colorScheme.onPrimaryContainer
            Text("MEZCLA DE HOY", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = color.copy(alpha = 0.7f))
            Spacer(Modifier.height(8.dp))
            Text(
                if (mezcla.size > 1) "${primera.titulo} y ${mezcla.size - 1} más" else primera.titulo,
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = color,
                maxLines = 3, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (hayHistorial) "Hecha en tu teléfono con lo que más escuchas" else "Hecha en tu teléfono con tu música",
                style = MaterialTheme.typography.bodySmall, color = color.copy(alpha = 0.8f)
            )
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { acciones.reproducir(mezcla, 0) }) {
                    Icon(painterResource(R.drawable.ic_play), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Reproducir")
                }
                FilledIconButton(
                    onClick = onMezclarTodo,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = color.copy(alpha = 0.16f), contentColor = color),
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(painterResource(R.drawable.ic_shuffle), "Mezclar toda la biblioteca", Modifier.size(22.dp))
                }
            }
        }
    }
}

// Las que arma la app con el análisis y el historial. Muchas portadas se repiten entre ellas: el icono las distingue
@Composable
private fun FilaDePlaylists(armadas: Map<PlaylistAutomatica, List<Cancion>>, onAbrir: (String) -> Unit) {
    Column {
        Text(
            "Hechas para ti", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
        )
        Spacer(Modifier.height(8.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(armadas.entries.toList(), key = { it.key.clave }) { (playlist, canciones) ->
                Column(Modifier.animateItem().width(132.dp)) {
                    Box(
                        Modifier.presionable(
                            onClick = { onAbrir(playlist.clave) }, interaccion = remember { MutableInteractionSource() }, forma = RoundedCornerShape(20.dp)
                        )
                    ) {
                        Caratula(texto = playlist.titulo, tamano = 132.dp, esquinas = 20.dp, id = canciones.firstOrNull()?.id, resolucionMax = 256)
                        Box(
                            Modifier.align(Alignment.BottomEnd).padding(8.dp).size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(painterResource(iconoDeAutomatica(playlist)), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(playlist.titulo, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                    Text(
                        textoCanciones(canciones.size), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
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
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .clip(CircleShape)
                .clickable(onClickLabel = "Ver todo", onClick = onVerTodo)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text(titulo, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Icon(painterResource(R.drawable.ic_chevron_right), null)
        }
        Spacer(Modifier.height(8.dp))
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
                        .width(132.dp)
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
                                forma = RoundedCornerShape(20.dp),
                                onLongClick = { seleccion.mantener(clave) }
                            )
                    ) {
                        Caratula(texto = c.titulo, tamano = 132.dp, esquinas = 20.dp, id = c.id, resolucionMax = 256)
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
    LazyColumn(
        contentPadding = PaddingValues(
            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 24.dp,
            bottom = EspacioFinal
        ),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            EncabezadoBurbuja(titulo, onAtras, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp))
        }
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

@Composable
fun TarjetaQuickPlay(
    cancion: Cancion,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaccion = remember { MutableInteractionSource() }
    val presionado by interaccion.collectIsPressedAsState()
    val esquinas by animateDpAsState(
        targetValue = if (presionado) 30.dp else 16.dp,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium),
        label = "esquinasQuickPlay"
    )

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .presionable(onClick = onClick, interaccion = interaccion, forma = RoundedCornerShape(esquinas))
    ) {
        Caratula(
            texto = cancion.titulo,
            tamano = 120.dp,
            esquinas = esquinas,
            rellenar = true,
            id = cancion.id,
            // Como las cuadrículas: la tarjeta mide ~358 px (3 columnas a 2,81x). Sin tope
            // pedía la cubeta 512 y las 18 portadas (~38 MB) no cabían en la caché (P0, M4).
            resolucionMax = 256
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)),
                        startY = 80f
                    )
                )
        )

        Text(
            text = cancion.titulo,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(8.dp)
        )
    }
}
