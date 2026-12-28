package com.project.nepantla

import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.sin
import androidx.lifecycle.compose.LifecycleStartEffect


// Estructura de la app: pestañas (Inicio, Biblioteca, Radio, Playlist, Ajustes) que se eligen
// en la barra de navegación (con íconos animados), y el mini reproductor flotante.
// Solo la pestaña elegida está compuesta; el estado de las demás se guarda (NavegacionPestanas.kt).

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
    // Biblioteca: vive en el repositorio (no en la Activity). Al recrearse la pantalla,
    // collectAsState entrega desde el primer cuadro los datos ya leídos
    val repositorio = remember { BibliotecaCompartida.de(context) }
    val estadoBiblioteca by repositorio.estado.collectAsState()
    val datosBiblioteca = estadoBiblioteca.datos
    val canciones = datosBiblioteca.canciones
    val colecciones = remember { Colecciones.de(context) } // Favoritos y listas
    LaunchedEffect(Unit) { Historial.cargar(context) }

    // Pestaña elegida: una sola fuente para la barra (y para una futura navegación lateral)
    var pestana by rememberSaveable { mutableStateOf(Pestana.INICIO) }
    AtrasDeLaApp(pestana) { pestana = it }
    // Lo que se ve detrás del mini reproductor (se desenfoca en él)
    val estadoDesenfoque = rememberHazeState()
    // Si se cambia de pestaña, termina la selección de Biblioteca
    LaunchedEffect(pestana) {
        if (pestana != Pestana.BIBLIOTECA) EstadoUI.seleccionActiva = false
    }
    val telefonos by Telefonos.conexion.estado.collectAsState()
    // Alturas medidas (px) de la barra de pestañas y del mini reproductor
    var altoBarra by remember { mutableIntStateOf(0) }
    var altoMini by remember { mutableIntStateOf(0) }
    var reproductorAbierto by rememberSaveable { mutableStateOf(false) }
    // La radio ocupa el lugar de la música en el mini reproductor hasta que se quita
    val radio by Radio.fuente.ahora.collectAsState()
    val hayMini = estado.titulo != null || radio.enMini
    // «Establecer EQ para esta canción», desde cualquier menú
    var eqDeCancion by remember { mutableStateOf<Cancion?>(null) }
    // Desde la notificación: abre el reproductor principal (si hay algo sonando)
    LaunchedEffect(EstadoUI.abrirReproductorPedido) {
        if (EstadoUI.abrirReproductorPedido) {
            reproductorAbierto = true
            EstadoUI.abrirReproductorPedido = false
        }
    }

    // Sin motor de audio (sin la librería nativa): diálogo corto al tocar reproducir
    if (EstadoUI.avisoMotorNoDisponible) {
        AlertDialog(
            onDismissRequest = { EstadoUI.avisoMotorNoDisponible = false },
            title = { Text("Motor no disponible") },
            text = {
                Text(
                    "Nepantla Core no se pudo cargar en este dispositivo, así que no puede reproducir música. " +
                        "El motor solo está compilado para teléfonos arm64." +
                        (MotorNepantla.errorCarga?.let { "\n\nDetalle: $it" } ?: "")
                )
            },
            confirmButton = { TextButton(onClick = { EstadoUI.avisoMotorNoDisponible = false }) { Text("Entendido") } }
        )
    }

    // Íconos de la barra de notificaciones y de gestos: oscuros en modo día, claros
    // en modo noche y siempre claros con el reproductor abierto (su fondo es oscuro)
    val vista = LocalView.current
    val temaOscuro = MaterialTheme.colorScheme.onSurface.luminance() > 0.5f
    val iconosClaros = when {
        reproductorAbierto && estado.titulo != null -> !EstadoUI.reproductorIconosOscuros
        EstadoUI.estacionAbierta != null -> true // El color de la estación, siempre oscuro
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

    // La lectura de MediaStore nunca corre aquí: el repositorio la hace en segundo plano
    // y la interfaz se pinta mientras tanto. Si ya hay datos (Activity recreada), no se lee.
    val pedirPermiso = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { concedido ->
        if (concedido) repositorio.cargarSiHaceFalta()
    }
    LaunchedEffect(Unit) {
        pedirPermiso.launch(permisoMusica())
    }
    // Con el permiso ya concedido se empieza a leer sin esperar la respuesta del diálogo. Se mira cada vez que se vuelve a la app:
    // si se había negado y se dio en los ajustes del teléfono, el diálogo ya no contesta y la biblioteca seguía vacía
    LifecycleStartEffect(repositorio) {
        if (ContextCompat.checkSelfPermission(context, permisoMusica()) == PackageManager.PERMISSION_GRANTED) repositorio.cargarSiHaceFalta()
        onStopOrDispose { }
    }
    // De qué álbum es cada canción, para las portadas bajadas de internet
    LaunchedEffect(estadoBiblioteca.datos.albumes) { FichasInternet.biblioteca(estadoBiblioteca.datos.albumes) }
    // Tras eliminar archivos o con el gesto de actualizar, se vuelve a leer la biblioteca.
    // Cada pedido se atiende una sola vez (al recrearse la Activity no se repite)
    LaunchedEffect(EstadoUI.versionBiblioteca) {
        if (EstadoUI.tomarPedidoBiblioteca()) {
            val pedida = EstadoUI.actualizacionPedida
            val antes = repositorio.estado.value.datos.canciones.mapTo(HashSet()) { it.id }
            val inicio = android.os.SystemClock.elapsedRealtime()
            try {
                repositorio.actualizar().join()
                // Un archivo pudo cambiar de etiquetas: se vuelven a leer cuando se vean
                Caratulas.olvidarLasQueFaltan()
                ContenidoExplicito.olvidar()
                VideosPortada.olvidar()
                if (pedida) {
                    // La estrella se ve al menos un momento (el escaneo suele ser instantáneo)
                    val resto = 600 - (android.os.SystemClock.elapsedRealtime() - inicio)
                    if (resto > 0) kotlinx.coroutines.delay(resto)
                    android.widget.Toast.makeText(context, textoResultadoActualizacion(antes, repositorio.estado.value), android.widget.Toast.LENGTH_SHORT).show()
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
    // Aquí y no en las pestañas: la fila del reproductor también dice de qué teléfono es cada canción
    CompositionLocalProvider(
        LocalEstadoReproductor provides estado,
        LocalOrigenes provides telefonos.origenes,
        LocalMarcasRed provides remember(telefonos.temporales, telefonos.prestadas, telefonos.disponibles) {
            MarcasRed(telefonos.temporales + telefonos.prestadas, telefonos.disponibles)
        }
    ) {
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
            (altoBarra + if (hayMini) altoMini else 0).toDp()
        } + 12.dp
        Box(
            Modifier
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .fillMaxSize()
        ) {
            CompositionLocalProvider(
                LocalEspacioInferior provides espacioInferior,
                LocalEcualizarCancion provides remember { { c: Cancion -> eqDeCancion = c } },
                // Desde el menú de una canción fuera de Biblioteca: cambia de pestaña y abre el álbum
                LocalIrAlAlbum provides remember {
                    { album: String ->
                        EstadoUI.albumPorAbrir = album
                        pestana = Pestana.BIBLIOTECA
                    }
                },
                // Primera lectura en curso: las pantallas vacías dicen "leyendo", no "no hay música"
                LocalCargandoBiblioteca provides (estadoBiblioteca.cargando && !estadoBiblioteca.cargada)
            ) {
            // Las pestañas solo cambian tocando la barra de abajo (sin gesto horizontal que
            // choque con el Atrás de Android). Una sola fuente de Haze para TODAS: envuelve el
            // contenedor externo, así el vidrio no parpadea ni duplica contenido en la transición
            ContenedorPestanas(
                pestana = pestana,
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(estadoDesenfoque)
            ) { p ->
                Box(Modifier.fillMaxSize()) {
                    when (p) {
                        Pestana.INICIO -> PantallaInicio(
                            canciones = canciones,
                            porId = datosBiblioteca.porId,
                            audiolibros = datosBiblioteca.audiolibros,
                            acciones = acciones,
                            colecciones = colecciones
                        )
                        Pestana.BIBLIOTECA -> PantallaBiblioteca(datosBiblioteca, acciones, colecciones)
                        Pestana.RADIO -> PantallaRadio()
                        Pestana.PLAYLIST -> PantallaPlaylist(datosBiblioteca.porId, acciones, colecciones)
                        Pestana.AJUSTES -> PantallaAjustes(acciones, canciones, colecciones)
                    }
                }
            }

            }

            // Mientras Biblioteca está en modo selección, mini reproductor y pestañas
            // se esconden hacia abajo para dejarle lugar al panel de acciones
            // También con el reproductor principal abierto: queda tapado por completo y
            // así no se calcula el blur del vidrio (Haze) detrás de él
            val ocultarBarras = EstadoUI.seleccionActiva || (reproductorAbierto && estado.titulo != null) || EstadoUI.estacionAbierta != null
            AnimatedVisibility(
                visible = !ocultarBarras,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                val lugar = Modifier
                    .padding(bottom = with(densidad) { altoBarra.toDp() })
                    .onSizeChanged { altoMini = it.height }
                if (radio.enMini) MiniReproductorRadio(radio, lugar, estadoDesenfoque) { EstadoUI.estacionAbierta = it }
                else MiniReproductor(
                    estado = estado,
                    acciones = acciones,
                    estadoDesenfoque = estadoDesenfoque,
                    modifier = lugar,
                    onAbrir = { reproductorAbierto = true }
                )
            }

            // Mientras llega la música de otro teléfono, o se le maneja (ConectarTelefonos.kt)
            if (!ocultarBarras) Column(
                Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp)
                    .padding(bottom = with(densidad) { (altoBarra + if (hayMini) altoMini else 0).toDp() } + 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AvisoSincronizando(telefonos.sincronizacion)
                telefonos.controlando?.let { t -> AvisoControlando(t.nombre) { Telefonos.conexion.dejarDeControlar() } }
            }

            // Barra de pestañas de vidrio: desenfoca en tiempo real lo que pasa por
            // detrás (mismo efecto que el mini reproductor). Su padding interno de
            // navigationBars evita que los íconos choquen con la barra de gestos.
            AnimatedVisibility(
                visible = !ocultarBarras,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
            val delTema = TemasUsuario.elegido?.navegacion ?: NavegacionTema()
            val flotante = delTema.estilo == EstiloNavegacionTema.FLOTANTE
            val conEtiquetas = delTema.etiquetas != false
            NavigationBar(
                containerColor = Color.Transparent,
                tonalElevation = 0.dp,
                windowInsets = if (flotante) WindowInsets(0) else WindowInsets.navigationBars,
                modifier = Modifier
                    .onSizeChanged { altoBarra = it.height }
                    .then(
                        if (flotante) Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 8.dp).widthIn(max = 560.dp).height(68.dp).clip(CircleShape)
                        else Modifier
                    )
                    .vidrioEsmerilado(estadoDesenfoque)
            ) {
                Pestana.entries.forEach { p ->
                    val seleccionado = pestana == p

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
                            tintaDelTema(delTema.color)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(durationMillis = 220),
                        label = "colorTexto"
                    )

                    val colorIcono by animateColorAsState(
                        targetValue = if (seleccionado) {
                            tintaDelTema(delTema.color)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(durationMillis = 220),
                        label = "colorIcono"
                    )

                    NavigationBarItem(
                        selected = seleccionado,
                        onClick = { if (pestana == p) EstadoUI.reseleccion++ else pestana = p },
                        colors = NavigationBarItemDefaults.colors(
                            // Tono neutro translúcido: no choca con el color de ningún álbum
                            indicatorColor = if (delTema.indicador == false) Color.Transparent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                        ),
                        // Sin su nombre a la vista, TalkBack lo sigue diciendo
                        modifier = if (conEtiquetas) Modifier else Modifier.semantics { contentDescription = p.titulo },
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
                        label = if (!conEtiquetas) null else {
                            {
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
                        }
                    )
                }
            }
            }

            CapaFiesta()

            // Se leyó o se abrió un QR: nunca se conecta solo, porque cualquier página puede traer un enlace así
            telefonos.enlacePendiente?.let { e ->
                DialogoPregunta(
                    if (e.permiso == com.project.nepantla.red.Permiso.FIESTA) "¿Entrar a la fiesta de ${e.nombre}?" else "¿Conectar con ${e.nombre}?",
                    textoAlConectar(e.permiso, telefonos.soloCompartir),
                    if (e.permiso == com.project.nepantla.red.Permiso.FIESTA) "Entrar" else "Conectar", "Cancelar", onRechazar = { Telefonos.conexion.responderEnlace(false) }
                ) { Telefonos.conexion.responderEnlace(true) }
            }

            eqDeCancion?.let { c -> PantallaEqCompleta(DestinoEq.cancion(c)) { eqDeCancion = null } }

            // ----- Reproductor de radio: sube igual que el principal -----
            // La última se conserva para verla mientras baja
            var estacion by remember { mutableStateOf(EstadoUI.estacionAbierta) }
            LaunchedEffect(EstadoUI.estacionAbierta) { EstadoUI.estacionAbierta?.let { estacion = it } }
            AnimatedVisibility(
                visible = EstadoUI.estacionAbierta != null,
                enter = slideInVertically(spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow)) { it },
                exit = slideOutVertically(tween(280, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it }
            ) {
                (EstadoUI.estacionAbierta ?: estacion)?.let { e ->
                    PantallaReproductorRadio(e, onEstacion = { EstadoUI.estacionAbierta = it }, onCerrar = { EstadoUI.estacionAbierta = null })
                }
            }

            // ----- Reproductor principal: sube desde abajo sobre toda la app -----
            AnimatedVisibility(
                visible = reproductorAbierto && estado.titulo != null,
                // Sin fundido: el reproductor es una superficie opaca que sube y baja
                // entera. Con fundido, a medio camino se veían a través de él el mini
                // reproductor, las pestañas y la pantalla de atrás. Se conservan el
                // resorte con rebote al abrir y el deslizamiento al cerrar; el rebote lo
                // cubre el fondo extendido de PantallaReproductor
                enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { it },
                exit = slideOutVertically(tween(280, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it }
            ) {
                PantallaReproductor(
                    estado = estado,
                    acciones = acciones,
                    // Índice del repositorio: sin recorrer toda la biblioteca en cada recomposición
                    cancionActual = estado.idActual?.let { datosBiblioteca.porId[it] },
                    colecciones = colecciones,
                    onCerrar = { reproductorAbierto = false },
                    canciones = canciones,
                    porId = datosBiblioteca.porId,
                    onIrAlAlbum = { album ->
                        reproductorAbierto = false
                        // Biblioteca (compuesta al elegirla) abre este álbum en cuanto aparece
                        EstadoUI.albumPorAbrir = album
                        pestana = Pestana.BIBLIOTECA
                    }
                )
            }
        }
    }
    }
    }
    }
}
