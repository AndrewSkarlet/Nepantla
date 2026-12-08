package com.project.nepantla

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalView
import android.app.Activity
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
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


// Estructura de la app: pestañas (Inicio, Biblioteca, Radio, Playlist, Ajustes) con deslizamiento,
// barra de navegación con íconos animados y el mini reproductor flotante.

enum class Pestana(val titulo: String) {
    INICIO("Inicio"),
    BIBLIOTECA("Biblioteca"),
    RADIO("Radio"),
    PLAYLIST("Playlist"),
    AJUSTES("Ajustes")
}

@Composable
fun NepantlaApp(estado: EstadoReproductor, acciones: AccionesReproductor) {
    val context = LocalContext.current
    var canciones by remember { mutableStateOf(emptyList<Cancion>()) }
    val colecciones = remember { Colecciones(context) } // Favoritos y listas

    val pagerState = rememberPagerState(pageCount = { Pestana.entries.size })
    // Lo que se ve detrás del mini reproductor (se desenfoca en él)
    val estadoHaze = rememberHazeState()
    // Con los desenfoques apagados no se graba la fuente ni se aplica el vidrio
    val estadoDesenfoque = if (AjustesAudio.efectosDesenfoque) estadoHaze else null
    // Temporizador "Fin de la canción": al pasar a otra canción, pausa
    LaunchedEffect(estado.idActual) {
        val marcada = Temporizador.alTerminarCancion
        if (marcada != null && estado.idActual != marcada) {
            acciones.pausar()
            Temporizador.cancelar()
        }
    }

    // Si se cambia de pestaña, termina la selección de Biblioteca
    LaunchedEffect(pagerState.currentPage) {
        RegistroEventos.anotar("NAVEGA", "pestaña ${Pestana.entries.getOrNull(pagerState.currentPage) ?: pagerState.currentPage}")
        if (pagerState.currentPage != Pestana.BIBLIOTECA.ordinal) EstadoUI.seleccionActiva = false
    }
    // Alturas medidas (px) de la barra de pestañas y del mini reproductor
    var altoBarra by remember { mutableIntStateOf(0) }
    var altoMini by remember { mutableIntStateOf(0) }
    var reproductorAbierto by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(reproductorAbierto) { RegistroEventos.anotar("NAVEGA", if (reproductorAbierto) "reproductor abierto" else "reproductor cerrado") }
    // Desde la notificación: abre el reproductor principal (si hay algo sonando)
    LaunchedEffect(EstadoUI.abrirReproductorPedido) {
        if (EstadoUI.abrirReproductorPedido) {
            reproductorAbierto = true
            EstadoUI.abrirReproductorPedido = false
        }
    }

    // Íconos de la barra de notificaciones y de gestos: oscuros en modo día, claros
    // en modo noche y siempre claros con el reproductor abierto (su fondo es oscuro)
    val vista = LocalView.current
    val temaOscuro = MaterialTheme.colorScheme.onSurface.luminance() > 0.5f
    val iconosClaros = when {
        reproductorAbierto && estado.titulo != null -> true
        else -> EstadoUI.iconosClarosPedidos ?: temaOscuro // La pantalla actual puede pedir otros
    }
    if (!vista.isInEditMode) {
        SideEffect {
            val ventana = (vista.context as? Activity)?.window ?: return@SideEffect
            EstadoUI.iconosClarosActuales = iconosClaros
            WindowCompat.getInsetsController(ventana, vista).apply {
                isAppearanceLightStatusBars = !iconosClaros
                isAppearanceLightNavigationBars = !iconosClaros
            }
        }
    }
    val scope = rememberCoroutineScope()

    val permiso = if (Build.VERSION.SDK_INT >= 33) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    val pedirPermiso = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { concedido ->
        if (concedido) canciones = escanearMusica(context)
    }
    LaunchedEffect(Unit) { pedirPermiso.launch(permiso) }
    // Tras eliminar archivos (u otro cambio), se vuelve a leer la biblioteca
    LaunchedEffect(EstadoUI.versionBiblioteca) {
        if (EstadoUI.versionBiblioteca > 0) {
            val pedida = EstadoUI.actualizacionPedida
            val antes = canciones.map { it.id }.toSet()
            val inicio = android.os.SystemClock.elapsedRealtime()
            try {
                RegistroEventos.anotar("BIBLIOTECA", "escaneando (${if (pedida) "gesto" else "automático"})")
                val nuevas = withContext(Dispatchers.IO) { escanearMusica(context) }
                RegistroEventos.anotar("BIBLIOTECA", "escaneo listo: ${nuevas.size} canciones en ${android.os.SystemClock.elapsedRealtime() - inicio} ms")
                // Un archivo pudo cambiar de etiquetas: se vuelven a leer cuando se vean
                ContenidoExplicito.olvidar()
                canciones = nuevas
                if (pedida) {
                    // La estrella se ve al menos un momento (el escaneo suele ser instantáneo)
                    val resto = 600 - (android.os.SystemClock.elapsedRealtime() - inicio)
                    if (resto > 0) kotlinx.coroutines.delay(resto)
                    android.widget.Toast.makeText(context, textoResultadoActualizacion(antes, nuevas.map { it.id }.toSet()), android.widget.Toast.LENGTH_SHORT).show()
                }
            } finally {
                if (pedida) EstadoUI.terminarActualizacion()
            }
        }
    }

    // Los colores de toda la interfaz se toman de la portada de la canción actual,
    // y el estado del reproductor queda disponible para cualquier pantalla.
    // Con la portada del álbum (no cambia entre pistas del mismo álbum: sin destellos de color)
    TemaDesdePortada(estado.idPortada ?: estado.idActual) {
    CompositionLocalProvider(LocalEstadoReproductor provides estado) {
    // Un solo reloj para ondas y barritas: solo avanza mientras suena la música
    ProveerRelojAnimacion(activo = estado.reproduciendo) {
    Scaffold(
        containerColor = Color.Transparent, // El fondo lo pinta TemaDesdePortada (animado)
        // Sin insets: los fondos llegan de borde a borde; cada pantalla se acomoda sola
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { _ ->
        // El contenido ocupa TODA la pantalla: las listas pasan por detrás del mini
        // reproductor y de la barra de pestañas (y dejan espacio al final para verse completas).
        val densidad = LocalDensity.current
        val espacioInferior = with(densidad) {
            (altoBarra + if (estado.titulo != null) altoMini else 0).toDp()
        } + 12.dp
        Box(
            Modifier
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .fillMaxSize()
                .registrarGestos()
        ) {
            CompositionLocalProvider(LocalEspacioInferior provides espacioInferior) {
            HorizontalPager(
                // Las pestañas solo cambian tocando la barra de abajo (sin deslizar)
                userScrollEnabled = false,
                state = pagerState,
                beyondViewportPageCount = 4,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (estadoDesenfoque != null) Modifier.hazeSource(estadoDesenfoque) else Modifier)
            ) { pagina ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val desplazamiento = abs(pagerState.getOffsetDistanceInPages(pagina)).coerceIn(0f, 1f)
                            val escalaPagina = 1f - (0.03f * desplazamiento)
                            scaleX = escalaPagina
                            scaleY = escalaPagina
                            // Sin alpha: una opacidad parcial obligaba a dibujar cada página
                            // completa fuera de pantalla (con sus desenfoques) en cada cuadro
                        }
                ) {
                    when (Pestana.entries[pagina]) {
                        Pestana.INICIO -> PantallaInicio(
                            canciones = canciones,
                            acciones = acciones,
                            colecciones = colecciones
                        )
                        Pestana.BIBLIOTECA -> PantallaBiblioteca(canciones, acciones, colecciones)
                        Pestana.RADIO -> PantallaRadio()
                        Pestana.PLAYLIST -> PantallaPlaylist(canciones, acciones, colecciones)
                        Pestana.AJUSTES -> PantallaAjustes(acciones, canciones)
                    }
                }
            }

            }

            // Mientras Biblioteca está en modo selección, mini reproductor y pestañas
            // se esconden hacia abajo para dejarle lugar al panel de acciones
            // También con el reproductor principal abierto: queda tapado por completo y
            // así no se calcula el blur del vidrio (Haze) detrás de él
            val ocultarBarras = EstadoUI.seleccionActiva || (reproductorAbierto && estado.titulo != null)
            // Solo se deslizan (sin fundido): el vidrio de Haze no se lleva bien con la
            // opacidad parcial de su capa y parpadeaba al reaparecer. Mini reproductor y
            // pestañas usan el MISMO resorte y bajan hasta salir de la pantalla, así
            // se mueven juntos y nunca queda uno a medias sobre el otro.
            val resorteBarras = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.92f, stiffness = Spring.StiffnessMediumLow)
            AnimatedVisibility(
                visible = !ocultarBarras,
                enter = slideInVertically(resorteBarras) { it + altoBarra },
                exit = slideOutVertically(resorteBarras) { it + altoBarra },
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                MiniReproductor(
                    estado = estado,
                    acciones = acciones,
                    estadoDesenfoque = estadoDesenfoque,
                    modifier = Modifier
                        .padding(bottom = with(densidad) { altoBarra.toDp() })
                        .onSizeChanged { altoMini = it.height },
                    onAbrir = { reproductorAbierto = true }
                )
            }

            // Barra de pestañas de vidrio: desenfoca en tiempo real lo que pasa por
            // detrás (mismo efecto que el mini reproductor). Su padding interno de
            // navigationBars evita que los íconos choquen con la barra de gestos.
            AnimatedVisibility(
                visible = !ocultarBarras,
                enter = slideInVertically(resorteBarras) { it },
                exit = slideOutVertically(resorteBarras) { it },
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
            NavigationBar(
                containerColor = Color.Transparent,
                tonalElevation = 0.dp,
                windowInsets = WindowInsets.navigationBars,
                modifier = Modifier
                    .onSizeChanged { altoBarra = it.height }
                    .vidrioEsmerilado(estadoDesenfoque)
            ) {
                Pestana.entries.forEachIndexed { index, p ->
                    val seleccionado = pagerState.targetPage == index

                    val escalaTexto by animateFloatAsState(
                        targetValue = if (seleccionado) 1.08f else 1.0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "escalaTexto"
                    )

                    val colorTexto by animateColorAsState(
                        targetValue = if (seleccionado) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(durationMillis = 220),
                        label = "colorTexto"
                    )

                    val colorIcono by animateColorAsState(
                        targetValue = if (seleccionado) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(durationMillis = 220),
                        label = "colorIcono"
                    )

                    NavigationBarItem(
                        selected = seleccionado,
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage(
                                    page = index,
                                    animationSpec = spring(
                                        dampingRatio = 0.88f,
                                        stiffness = Spring.StiffnessMedium
                                    )
                                )
                            }
                        },
                        colors = NavigationBarItemDefaults.colors(
                            // Tono neutro translúcido: no choca con el color de ningún álbum
                            indicatorColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                        ),
                        icon = {
                            when (p) {
                                Pestana.INICIO -> IconoInicioAnimado(
                                    seleccionado = seleccionado,
                                    color = colorIcono,
                                    colorPuerta = MaterialTheme.colorScheme.secondaryContainer
                                )
                                Pestana.BIBLIOTECA -> IconoBibliotecaAnimado(
                                    seleccionado = seleccionado,
                                    color = colorIcono
                                )
                                Pestana.RADIO -> IconoRadioAnimado(
                                    seleccionado = seleccionado,
                                    color = colorIcono
                                )
                                Pestana.PLAYLIST -> IconoPlaylistAnimado(
                                    seleccionado = seleccionado,
                                    color = colorIcono
                                )
                                Pestana.AJUSTES -> IconoAjustesAnimado(
                                    seleccionado = seleccionado,
                                    color = colorIcono
                                )
                            }
                        },
                        label = {
                            Text(
                                text = p.titulo,
                                color = colorTexto,
                                fontWeight = if (seleccionado) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                modifier = Modifier.graphicsLayer(
                                    scaleX = escalaTexto,
                                    scaleY = escalaTexto
                                )
                            )
                        }
                    )
                }
            }
            }

            // ----- Reproductor principal: sube desde abajo sobre toda la app -----
            // Sin fundido: el reproductor es una superficie opaca que sube y baja entera
            // (un fundido dejaba ver la app a través). Su rebote al abrir lo cubre el
            // fondo extendido de PantallaReproductor (nunca se ve un hueco abajo).
            AnimatedVisibility(
                visible = reproductorAbierto && estado.titulo != null,
                enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { it },
                exit = slideOutVertically(tween(280, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it }
            ) {
                PantallaReproductor(
                    estado = estado,
                    acciones = acciones,
                    cancionActual = canciones.firstOrNull { it.id == estado.idActual },
                    colecciones = colecciones,
                    onCerrar = { reproductorAbierto = false },
                    canciones = canciones,
                    onIrAlAlbum = { album ->
                        reproductorAbierto = false
                        EstadoUI.albumPorAbrir = album
                        scope.launch { pagerState.animateScrollToPage(Pestana.BIBLIOTECA.ordinal) }
                    }
                )
            }
        }
    }
    }
    }
    }
}
