package com.project.nepantla

import android.widget.Toast
import androidx.compose.animation.togetherWith
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.ui.layout.onSizeChanged
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaRouter2
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.flow.collectLatest
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star
import androidx.graphics.shapes.toPath

// ---------- Reproductor principal ("Reproduciendo ahora") ----------
//
// Portada de borde a borde arriba (se difumina hacia abajo), fondo con la misma
// portada muy borrosa, título + insignia de calidad, barra ondulada compartida,
// píldora de formato / ruta de salida, controles, volumen y fila inferior.
// Se abre al tocar el mini reproductor; se cierra con la flecha, con "atrás"
// o deslizando hacia abajo.

@Composable
fun PantallaReproductor(
    estado: EstadoReproductor,
    acciones: AccionesReproductor,
    cancionActual: Cancion?,
    colecciones: Colecciones,
    onCerrar: () -> Unit,
    onIrAlAlbum: (String) -> Unit = {},
    canciones: List<Cancion> = emptyList(),
    porId: Map<Long, Cancion>  // Índice de la biblioteca (para la fila de reproducción)
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val id = estado.idActual
    // Portada: dentro del mismo álbum se conserva la que ya está en pantalla
    val idPortada = estado.idPortada ?: id
    BackHandler(onBack = onCerrar)

    val info by produceState<InfoAudio?>(initialValue = null, id) {
        value = id?.let { infoDeAudio(context, it) }
    }
    var arrastreProgreso by remember { mutableStateOf<Float?>(null) }
    var menuAbierto by remember { mutableStateOf(false) }
    val eliminar = rememberEliminador()
    var eligiendoRepeticion by remember { mutableStateOf(false) }
    var salidaAbierta by remember { mutableStateOf(false) }
    var diagnosticoAbierto by remember { mutableStateOf(false) }
    var asignandoEq by remember { mutableStateOf<Cancion?>(null) }
    var compartiendoLetra by remember { mutableStateOf<Cancion?>(null) }
    var dialogo by remember { mutableStateOf<DialogoReproductor?>(null) }
    var anadiendoALista by remember { mutableStateOf<List<Cancion>?>(null) }
    var verLetras by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val fila = rememberEstadoDeFila()
    var altoControles by remember { mutableIntStateOf(0) }
    // Lo que cambia el tema puesto. Vacío: Nepantla Expresive
    val delTema = TemasUsuario.elegido?.reproductor ?: ReproductorTema()
    // El video de la canción, si tiene uno, ocupa el lugar de la portada con cualquier tema
    val videoCancion = rememberVideoDeCancion(estado)
    val conVideo = videoCancion != null && PreferenciasVisuales.videoCancion
    var tamanoVideo by remember(videoCancion) { mutableStateOf<IntSize?>(null) }
    // «Siempre activado»: el visualizador va en ese mismo lugar. Si la canción tiene video, manda el video
    val visual = AjustesVisual.elegido.takeIf { AjustesVisual.siempre && !conVideo && !estado.enOtroTelefono && id != null }
    val conFondoVivo = conVideo || visual != null
    // Solo el video o el visualizador, sin nada encima
    var soloVideo by remember(conFondoVivo) { mutableStateOf(false) }
    BackHandler(enabled = soloVideo) { soloVideo = false }
    val enTarjeta = delTema.portada == PortadaTema.TARJETA && !conFondoVivo

    // Esquema del reproductor: el color de la portada en la versión del tema actual.
    // Oscuro: igual que siempre. Claro: superficies blancas teñidas, textos oscuros.
    // Sobre un video, siempre oscuro: es lo que se lee con cualquier imagen detrás
    val temaOscuro = conFondoVivo || MaterialTheme.colorScheme.onSurface.luminance() > 0.5f
    // Sin portada, su cuadro de color hace de portada: imagen, fondo y colores
    val tituloMarcador = estado.titulo ?: ""
    val marcador by produceState<ImageBitmap?>(initialValue = null, idPortada, tituloMarcador) {
        value = if (idPortada != null && Caratulas.cargarMiniatura(context, idPortada) == null) {
            withContext(Dispatchers.Default) { imagenSinPortada(tituloMarcador) }
        } else null
    }
    val semillaPortada = rememberSemillaPortada(idPortada)
    // cover.mp4, si el álbum lo trae
    val video = rememberVideoPortada(idPortada)
    var videoCubre by remember { mutableStateOf(false) }
    val semilla = if (marcador != null && PreferenciasVisuales.color != ColorApp.SISTEMA && acentoDeTema(temaOscuro) == null) colorSinPortada(tituloMarcador) else semillaPortada
    val primarioTema = MaterialTheme.colorScheme.primary
    val esquema = remember(semilla, primarioTema, temaOscuro, PreferenciasVisuales.amoled, TemasUsuario.elegido) {
        esquemaDesdeSemilla(
            semilla ?: primarioTema,
            if (temaOscuro) darkColorScheme() else lightColorScheme(),
            oscuro = temaOscuro
        )
    }
    // Superficie clara teñida ~13 % con el color de la portada (solo modo claro)
    val superficieClara = remember(semilla, primarioTema) {
        lerp(Color.White, semilla ?: primarioTema, 0.13f)
    }
    // Sin la portada detrás, el encabezado va del color del texto: también los íconos del sistema
    DisposableEffect(verLetras, temaOscuro, enTarjeta) {
        EstadoUI.reproductorIconosOscuros = (verLetras || enTarjeta) && !temaOscuro
        onDispose { EstadoUI.reproductorIconosOscuros = false }
    }
    // El texto sin color propio usa el de la app, que de día es negro: sobre un video no se leería
    TemaDelReproductor(esquema, if (conFondoVivo) esquema.onSurface else LocalContentColor.current) {

    // Color de la parte de abajo del reproductor: con él se pinta un fondo que se
    // extiende por DEBAJO del borde inferior. Cuando el resorte rebota hacia arriba
    // (al abrir), lo que asoma es la misma superficie y no la pantalla de atrás.
    val conPortada = PreferenciasVisuales.fondoConPortada
    val negro = fondoNegroPuro(temaOscuro, PreferenciasVisuales.amoled, conPortada)
    // El fondo liso o degradado de un tema. null: la portada, como siempre
    val liso = if (conFondoVivo || (delTema.fondo ?: FondoReproductorTema.PORTADA) == FondoReproductorTema.PORTADA) null
        else if (negro) Color.Black else (fondoDeTema(temaOscuro) ?: esquema.surface).copy(alpha = 1f)
    val fondoInferior = when {
        conFondoVivo -> Color.Black
        liso != null -> liso
        !temaOscuro -> superficieClara
        negro -> Color.Black
        AjustesAudio.portadaLigera -> lerp(semilla ?: primarioTema, Color.Black, 0.72f)
        // Base oscura + velo inferior (0.65) del modo normal
        else -> lerp(lerp(semilla ?: primarioTema, Color.Black, 0.82f), Color.Black, 0.65f)
    }
    // Con «Siempre activado», 5 segundos sin tocar nada y se queda solo el visualizador. En pausa, con la letra o con algo abierto, no
    val toques = remember { mutableIntStateOf(0) }
    val ocupado = verLetras || menuAbierto || salidaAbierta || diagnosticoAbierto || asignandoEq != null || compartiendoLetra != null || eligiendoRepeticion || dialogo != null || anadiendoALista != null || arrastreProgreso != null || fila.seVe
    LaunchedEffect(visual != null, soloVideo, ocupado, estado.reproduciendo) {
        // Con TalkBack los controles se buscan sin tocarlos
        val conTalkBack = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
        if (visual != null && !soloVideo && !ocupado && estado.reproduciendo && !conTalkBack) snapshotFlow { toques.intValue }.collectLatest { delay(SOLO_VISUAL_MS); soloVideo = true }
    }
    val desdePortada = !verLetras && !enTarjeta && !conFondoVivo
    val fondoDeFila: @Composable () -> Unit = { FondoDeFila(fila, fondoInferior, liso == null && !negro && !conFondoVivo && conPortada) }
    HojaDeslizable(fondoInferior, onCerrar, Modifier.pointerInput(Unit) {
        // Solo mira que se tocó: no le quita el toque a nadie
        awaitPointerEventScope { while (true) { awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); toques.intValue++ } }
    }, fila = fila, encima = {
        FilaDelReproductor(
            fila, estado, acciones, canciones, porId, idPortada, desdePortada = desdePortada,
            onAnadirALista = { anadiendoALista = it }, onMas = { menuAbierto = true }
        )
    }) {
        // Dos estilos de portada (Ajustes > Portada del reproductor):
        //  · Normal: fondo con la portada desenfocada + portada que se desvanece.
        //  · Ligera: una sola imagen + degradados (para teléfonos con GPU modesta).
        // Mostrar u ocultar la letra: la portada y la letra se cruzan con suavidad
        val entraLetra = fadeIn(tween(420, delayMillis = 90)) + slideInVertically(tween(480, delayMillis = 90)) { it / 12 }
        val saleLetra = fadeOut(tween(220)) + slideOutVertically(tween(260)) { it / 14 }
        val entraPortada = fadeIn(tween(420, delayMillis = 90)) + scaleIn(tween(480, delayMillis = 90), initialScale = 0.96f)
        val salePortada = fadeOut(tween(260)) + scaleOut(tween(300), targetScale = 0.96f)
        if (conVideo) {
            FondoDeVideo(videoCancion!!, estado, idPortada, marcador, tamanoVideo, altoControles, soloVideo, verLetras) { tamanoVideo = it }
            fondoDeFila()
        } else if (visual != null) {
            // A pantalla completa hay otro encima: dos a la vez solo gastan
            FondoVisual(visual.takeIf { dialogo != DialogoReproductor.VISUALIZADOR && !fila.completa }, estado, cancionActual, altoControles, soloVideo, verLetras)
            fondoDeFila()
        } else if (AjustesAudio.portadaLigera && !enTarjeta) {
            // ----- Fondo liso (una sola capa de imagen en toda la pantalla) -----
            // El color de abajo sale del borde inferior de la portada, oscurecido; así la
            // portada se funde con el fondo sin costuras. En modo claro: blanco teñido.
            val tonos by produceState<TonosPortada?>(initialValue = null, idPortada) {
                value = idPortada?.let { tonosDePortada(context, it) }
            }
            val fondoReproductor = liso ?: if (negro) Color.Black else if (temaOscuro) {
                lerp(tonos?.inferior ?: (semilla ?: primarioTema), Color.Black, 0.72f)
            } else superficieClara
            // Tono del encabezado: el borde superior de la portada, oscurecido (texto blanco legible)
            val colorSuperior = lerp(tonos?.superior ?: (semilla ?: primarioTema), Color.Black, 0.45f)
            Box(Modifier.fillMaxSize().background(fondoReproductor))
            fondoDeFila()

            AnimatedVisibility(
                visible = !verLetras, enter = entraPortada, exit = salePortada,
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                PortadaReproductor(
                    id = idPortada,
                    colorSuperior = colorSuperior,
                    colorFondo = fondoReproductor,
                    respaldo = marcador,
                    video = video,
                    modifier = Modifier.portadaConFila(fila),
                    encogida = { fila.avance }
                )
            }
        } else {
            if (liso != null) FondoDeTema(idPortada, liso, delTema.fondo == FondoReproductorTema.DEGRADADO, temaOscuro)
            else {
            // ----- Base opaca: si la canción no tiene portada, el desenfoque no dibuja
            // nada y sin esta capa se vería la biblioteca a través del reproductor -----
            Box(
                Modifier
                    .fillMaxSize()
                    .background(if (negro) Color.Black else if (temaOscuro) lerp(semilla ?: primarioTema, Color.Black, 0.82f) else superficieClara)
            )
            // ----- Fondo: portada diminuta muy borrosa + velo (oscuro o claro) -----
            if (conPortada && !AjustesAudio.portadaLigera) PortadaDesenfocada(idPortada, Modifier.fillMaxSize(), radioBlur = 70.dp, respaldo = marcador, conMovimiento = video != null)
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        // Con la portada en una tarjeta, el encabezado va directo sobre esto: tiene que leerse ahí también
                        if (enTarjeta) SolidColor(if (temaOscuro) Color.Black.copy(alpha = 0.58f) else superficieClara.copy(alpha = 0.66f))
                        else if (temaOscuro) {
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.25f),
                                0.6f to Color.Black.copy(alpha = 0.45f),
                                1f to Color.Black.copy(alpha = 0.65f)
                            )
                        } else {
                            // Igual que en oscuro, la portada borrosa se sigue viendo detrás de los controles
                            Brush.verticalGradient(
                                0f to superficieClara.copy(alpha = 0.10f),
                                0.45f to superficieClara.copy(alpha = 0.45f),
                                0.62f to superficieClara.copy(alpha = 0.50f),
                                1f to superficieClara.copy(alpha = 0.65f)
                            )
                        }
                    )
            )

            }
            fondoDeFila()

            if (enTarjeta) {
                // ----- Portada en una tarjeta, entre la barra superior y los controles -----
                AnimatedVisibility(visible = !verLetras && altoControles > 0, enter = entraPortada, exit = salePortada, modifier = Modifier.seVaConFila(fila)) {
                    PortadaEnTarjeta(
                        idPortada, marcador, video, encogida = delTema.pausa == PausaTema.ENCOGE && !estado.reproduciendo,
                        modifier = Modifier.fillMaxSize().statusBarsPadding()
                            .padding(top = if (delTema.encabezado?.isEmpty() == true) 8.dp else 62.dp, bottom = with(androidx.compose.ui.platform.LocalDensity.current) { altoControles.toDp() })
                            .padding(horizontal = (delTema.margen ?: 24).dp, vertical = 14.dp)
                    )
                }
            } else {
            // ----- Portada de borde a borde que se desvanece hacia abajo -----
            // Sin la portada nítida: un velo parejo para que la letra se lea
            AnimatedVisibility(visible = verLetras && liso == null, enter = fadeIn(tween(420)), exit = fadeOut(tween(420)), modifier = Modifier.seVaConFila(fila)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(if (temaOscuro) Color.Black.copy(alpha = 0.20f) else superficieClara.copy(alpha = 0.55f))
                )
            }
            AnimatedVisibility(
                visible = !verLetras, enter = entraPortada, exit = salePortada,
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Box(Modifier.portadaConFila(fila)) {
                    PortadaBordeABorde(idPortada, Modifier.fillMaxSize().salvo { videoCubre }, respaldo = marcador) { fila.avance }
                    video?.let { VideoDePortada(it, Modifier.fillMaxSize().desvanecerAbajo { fila.avance }) { cubre -> videoCubre = cubre } }
                }
            }

            // ----- Velo superior: hora, batería y "Reproduciendo ahora" siempre legibles -----
            AnimatedVisibility(visible = !verLetras, enter = fadeIn(tween(420)), exit = fadeOut(tween(420)), modifier = Modifier.seVaConFila(fila)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(110.dp + WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.55f),
                            1f to Color.Transparent
                        )
                    )
            )
            }
            }
        }

        // ----- Doble toque en la portada: favorita / quitar de favoritas -----
        // Va encima de la portada y debajo de la barra superior y los controles, así
        // que no les quita sus toques. Solo reconoce el doble toque (un toque simple
        // no hace nada) y no consume el arrastre de "bajar para cerrar".
        if (!verLetras) ZonaFavoritoPortada(
            id = id,
            colecciones = colecciones,
            alTocar = if (conFondoVivo) ({ soloVideo = true }) else null,
            modifier = (if (enTarjeta || conFondoVivo) Modifier.fillMaxSize().padding(bottom = with(androidx.compose.ui.platform.LocalDensity.current) { altoControles.toDp() })
                else Modifier.fillMaxWidth().aspectRatio(0.80f))
                .align(Alignment.TopCenter)
        )

        // ----- Letra: entre la barra superior y el título -----
        AnimatedVisibility(visible = verLetras, enter = entraLetra, exit = saleLetra, modifier = Modifier.seVaConFila(fila)) {
            // Otra canción: la letra anterior se va hacia arriba y la nueva llega desde abajo
            AnimatedContent(
                targetState = cancionActual,
                transitionSpec = {
                    (fadeIn(tween(450, delayMillis = 160)) + slideInVertically(tween(550, delayMillis = 160)) { it / 8 }) togetherWith
                        (fadeOut(tween(240)) + slideOutVertically(tween(320)) { -it / 10 })
                },
                contentKey = { it?.id },
                label = "letraDeCancion",
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(top = 60.dp, bottom = with(androidx.compose.ui.platform.LocalDensity.current) { altoControles.toDp() })
            ) { cancion ->
                VistaLetras(
                    cancion = cancion,
                    activa = cancion?.id == cancionActual?.id,
                    estado = estado,
                    acciones = acciones,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // Con «solo video», la barra y los controles se desvanecen
        val visible = animateFloatAsState(if (soloVideo) 0f else 1f, tween(300), label = "controlesSobreVideo")
        // ----- Barra superior: título centrado a la mitad exacta de la pantalla -----
        // (blanca sobre la portada; con las letras toma el color de texto del tema)
        val colorBarra by androidx.compose.animation.animateColorAsState(
            if (verLetras || enTarjeta) MaterialTheme.colorScheme.onSurface else Color.White, tween(420), label = "colorBarra"
        )
        // Qué hace cada botón que ponga un tema (PiezasReproductor.kt)
        val piezas = DatosDePiezas(
            estado, acciones, delTema, cancionActual, colecciones, info, verLetras, arrastre = { arrastreProgreso }, onArrastre = { arrastreProgreso = it },
            onAlbum = { cancionActual?.let { onIrAlAlbum(it.identidadAlbum) } }, onElegirRepeticion = { eligiendoRepeticion = true }
        ) { pieza ->
            when (pieza) {
                PiezaReproductor.CERRAR -> onCerrar()
                PiezaReproductor.FILA -> fila.ir(true)
                PiezaReproductor.MAS -> menuAbierto = true
                PiezaReproductor.LETRA -> verLetras = !verLetras
                PiezaReproductor.SALIDA -> salidaAbierta = true
                PiezaReproductor.CALIDAD -> diagnosticoAbierto = true
                PiezaReproductor.INSIGNIA -> dialogo = DialogoReproductor.INFO_AUDIO
                PiezaReproductor.AGREGAR -> cancionActual?.let { anadiendoALista = listOf(it) }
                PiezaReproductor.COMPARTIR -> cancionActual?.let { compartirArchivo(context, it) }
                PiezaReproductor.TEMPORIZADOR -> dialogo = DialogoReproductor.TEMPORIZADOR
                PiezaReproductor.ECUALIZADOR -> asignandoEq = cancionActual
                PiezaReproductor.VELOCIDAD -> dialogo = DialogoReproductor.VELOCIDAD
                PiezaReproductor.VISUALIZADOR -> dialogo = DialogoReproductor.VISUALIZADOR
                PiezaReproductor.DETALLES -> dialogo = DialogoReproductor.DETALLES
                else -> Unit
            }
        }
        val deArriba = delTema.encabezado
        if (deArriba != null) EncabezadoDelReproductor(
            deArriba, piezas, colorBarra,
            Modifier.fillMaxWidth().seVaConFila(fila).graphicsLayer { alpha = visible.value }.statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp).height(48.dp)
        )
        else Box(
            Modifier
                .fillMaxWidth()
                .seVaConFila(fila)
                .graphicsLayer { alpha = visible.value }
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .height(48.dp)
        ) {
            IconButton(onClick = onCerrar, modifier = Modifier.align(Alignment.CenterStart)) {
                Icon(painterResource(R.drawable.ic_expand_more), "Cerrar", tint = colorBarra, modifier = Modifier.size(30.dp))
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 88.dp) // 96 dp desde el borde contando el padding de 8 dp
            ) {
                Text(
                    "Reproduciendo",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colorBarra,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "ahora",
                    style = MaterialTheme.typography.bodySmall,
                    color = colorBarra.copy(alpha = 0.70f),
                    maxLines = 1
                )
            }
            Row(Modifier.align(Alignment.CenterEnd)) {
                IconButton(onClick = { fila.ir(true) }) {
                    Icon(painterResource(R.drawable.ic_queue_add), "Fila", tint = colorBarra)
                }
                IconButton(onClick = { menuAbierto = true }) {
                    Icon(painterResource(R.drawable.ic_more_vert), "Más opciones", tint = colorBarra)
                }
            }
        }

        // ----- Ver el video o la portada: solo si la canción tiene uno -----
        if (videoCancion != null) FilledTonalIconButton(
            { PreferenciasVisuales.cambiarVideoCancion(!conVideo) },
            Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 62.dp, end = 12.dp).seVaConFila(fila).graphicsLayer { alpha = visible.value }
        ) { Icon(painterResource(if (conVideo) R.drawable.ic_image else R.drawable.ic_movie), if (conVideo) "Ver la portada" else "Ver el video") }

        // ----- Contenido de abajo -----
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onSizeChanged { altoControles = it.height }
                .seVaConFila(fila)
                .graphicsLayer { alpha = visible.value }
                .navigationBarsPadding()
                .padding(start = (delTema.margen ?: 20).dp, end = (delTema.margen ?: 20).dp, bottom = 12.dp)
        ) {
            val acomodo = delTema.acomodo
            if (acomodo != null) {
                // Las estrellas y los dos pulgares son de quien los encendió en Ajustes, no del tema
                if (id != null) PuntuacionDeCancion(id, colecciones, Modifier.padding(bottom = 8.dp))
                RenglonesDelReproductor(acomodo, piezas)
                return@Column
            }
            // Título + artista a la izquierda, insignia de calidad a la derecha
            // Encima del título: la puntuación (Puntuar.kt), o el corazón mientras la canción es favorita
            if (id != null) PuntuacionDeCancion(id, colecciones)
            val esFavorita = id != null && colecciones.formaDePuntuar == FormaDePuntuar.FAVORITAS && colecciones.esFavorito(id)
            AnimatedVisibility(
                visible = esFavorita,
                enter = androidx.compose.animation.scaleIn(spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium)) + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.scaleOut(tween(160)) + androidx.compose.animation.fadeOut(tween(160))
            ) {
                Icon(
                    painterResource(R.drawable.ic_favorite),
                    contentDescription = "Favorita",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 6.dp, bottom = 6.dp).size(22.dp)
                )
            }
            // Al cambiar de canción solo se desvanece lo que cambia (la portada se queda)
            val centrado = delTema.titulo == TituloTema.CENTRO
            val conInsignia = delTema.insignia != false
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 6.dp)) {
                // Lo mismo que ocupa la insignia del otro lado, para que el título quede en el centro de verdad
                if (centrado && conInsignia && info?.categoria != null) Spacer(Modifier.width(70.dp))
                TitulosDeCancion(
                    estado, cancionActual, centrado,
                    // Con un título de dos renglones, la «E» a su lado queda suelta: en estos acomodos va con el artista
                    conArtista = enTarjeta || centrado, Modifier.weight(1f)
                )
                Crossfade(targetState = info?.categoria?.takeIf { conInsignia }, animationSpec = tween(220), label = "insigniaCalidad") { categoria ->
                    if (categoria != null) {
                        Row {
                            Spacer(Modifier.width(12.dp))
                            InsigniaCalidad(
                                categoria,
                                Modifier
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .clickable(onClickLabel = "Ver la calidad del audio") {
                                        dialogo = DialogoReproductor.INFO_AUDIO
                                    }
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Barra ondulada (el mismo componente del mini reproductor)
            BarraProgreso(
                estado = estado,
                acciones = acciones,
                altoBarra = 20.dp,
                altoArrastrando = 26.dp,
                grosor = 4.dp,
                amplitud = 3.6.dp,
                onArrastre = { arrastreProgreso = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
            )

            Spacer(Modifier.height(14.dp))

            // Tiempo · píldora central · duración
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp)
            ) {
                TextoTiempoTranscurrido(estado) { arrastreProgreso }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    info?.let {
                        PildoraFormato(AjustesAudio.textoPildora(it), AjustesAudio.modoEnPildora(), grabando = Depuracion.grabacion && DiagnosticoReproduccion.grabando) {
                            diagnosticoAbierto = true
                        }
                    }
                }
                Text(
                    if (estado.duracionMs > 0) textoDuracion(estado.duracionMs) else "–:––",
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    modifier = Modifier.width(52.dp)
                )
            }

            Spacer(Modifier.height(22.dp))

            val sueltos = delTema.controles == ControlesTema.SUELTOS
            val juntos = sueltos && delTema.aleatorio == AleatorioTema.JUNTO
            if (sueltos) ControlesSueltos(estado, acciones, delTema, juntos, onMantenerRepetir = { eligiendoRepeticion = true })
            else {
            // Controles: anterior · play/pausa · siguiente. Grupo conectado Expressive:
            // el botón presionado crece con rebote y los vecinos le ceden espacio.
            val toqueAnterior = remember { MutableInteractionSource() }
            val toquePlay = remember { MutableInteractionSource() }
            val toqueSiguiente = remember { MutableInteractionSource() }
            val anteriorPresionado by toqueAnterior.collectIsPressedAsState()
            val playPresionado by toquePlay.collectIsPressedAsState()
            val siguientePresionado by toqueSiguiente.collectIsPressedAsState()
            val rebote = spring<Float>(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
            val pesoAnterior by animateFloatAsState(
                when { anteriorPresionado -> 1.30f; playPresionado -> 0.85f; else -> 1f }, rebote, label = "pesoAnterior"
            )
            val pesoPlay by animateFloatAsState(
                when { playPresionado -> 1.85f; anteriorPresionado || siguientePresionado -> 1.25f; else -> 1.55f }, rebote, label = "pesoPlay"
            )
            val pesoSiguiente by animateFloatAsState(
                when { siguientePresionado -> 1.30f; playPresionado -> 0.85f; else -> 1f }, rebote, label = "pesoSiguiente"
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
            ) {
                BotonControl(
                    R.drawable.ic_previous, "Anterior", primario = false, onClick = acciones.anterior,
                    interaccion = toqueAnterior, modifier = Modifier.weight(pesoAnterior)
                )
                BotonControl(
                    icono = if (estado.reproduciendo) R.drawable.ic_pause else R.drawable.ic_play,
                    descripcion = if (estado.reproduciendo) "Pausa" else "Reproducir",
                    primario = true,
                    pildora = estado.reproduciendo,
                    onClick = acciones.alternar,
                    interaccion = toquePlay,
                    modifier = Modifier.weight(pesoPlay)
                )
                BotonControl(
                    R.drawable.ic_next, "Siguiente", primario = false, onClick = acciones.siguiente,
                    interaccion = toqueSiguiente, modifier = Modifier.weight(pesoSiguiente)
                )
            }
            }

            Spacer(Modifier.height(20.dp))
            AnimatedVisibility(visible = AjustesAudio.volumenVisible) {
                Column {
                    ControlVolumen()
                    Spacer(Modifier.height(18.dp))
                }
            }

            // Fila inferior: letras · [mezclar | repetir] · salida de audio
            if (sueltos) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                BotonSuelto(R.drawable.ic_lyrics, "Letras", verLetras) { verLetras = !verLetras }
                if (!juntos) {
                    BotonAleatorio(estado, acciones)
                    BotonRepetir(estado, acciones) { eligiendoRepeticion = true }
                }
                BotonSuelto(R.drawable.ic_speaker, "Salida de audio", false) { salidaAbierta = true }
            }
            else Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                BotonCuadro(R.drawable.ic_lyrics, "Letras", activo = verLetras) {
                    verLetras = !verLetras
                }
                Spacer(Modifier.weight(1f))
                val colores = MaterialTheme.colorScheme
                PildoraDividida(
                    izquierda = MitadPildora(
                        R.drawable.ic_shuffle, "Reproducción mixta",
                        activo = estado.aleatorio, onClick = acciones.alternarAleatorio
                    ),
                    derecha = MitadPildora(
                        estado.repeticion.icono, "Repetición: ${estado.repeticion.titulo}",
                        activo = estado.repeticion != ModoRepeticion.HASTA_EL_FINAL,
                        onMantener = { eligiendoRepeticion = true },
                        onClick = { pasarRepeticion(context, estado, acciones) }
                    ),
                    anchoMitad = 72.dp, alto = 60.dp, tamanoIcono = 26.dp,
                    // Los mismos colores que los botones de letras y salida
                    fondo = if (colores.onSurface.luminance() > 0.5f) colores.onSurface.copy(alpha = 0.10f)
                    else colores.secondaryContainer.copy(alpha = 0.75f),
                    tinta = colores.onSurface
                )
                Spacer(Modifier.weight(1f))
                BotonCuadro(R.drawable.ic_speaker, "Salida de audio", activo = false) {
                    salidaAbierta = true
                }
            }
        }
        // Encima de todo, para que no se toque un control que no se ve
        if (soloVideo) Box(
            Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Ver los controles") { soloVideo = false }
        )
    }

    if (eligiendoRepeticion) HojaRepeticion(estado.repeticion, acciones.cambiarRepeticion) { eligiendoRepeticion = false }
    if (salidaAbierta) {
        HojaSalidaAudio(onCerrar = { salidaAbierta = false })
    }
    if (diagnosticoAbierto) {
        HojaDiagnostico(onCerrar = { diagnosticoAbierto = false })
    }
    asignandoEq?.let { c -> PantallaEqCompleta(DestinoEq.cancion(c)) { asignandoEq = null } }
    compartiendoLetra?.let { c -> PantallaCompartirLetra(c) { compartiendoLetra = null } }
    if (menuAbierto) {
        HojaOpcionesPista(
            titulo = estado.titulo ?: "",
            artista = estado.artista ?: "",
            cancion = cancionActual,
            favorita = cancionActual?.let { colecciones.esFavorito(it.id) } == true,
            enReproductor = true,
            onCerrar = { menuAbierto = false },
            deRed = cancionActual?.let { c -> tarjetasDeRed(listOf(c)) { menuAbierto = false } }.orEmpty(),
            puntuacion = if (id == null || colecciones.formaDePuntuar == FormaDePuntuar.FAVORITAS) null else ({ TarjetaDePuntuacion(id, colecciones) }),
            onOpcion = { opcion ->
                menuAbierto = false
                when (opcion) {
                    OpcionPista.IR_AL_ALBUM -> cancionActual?.let { onIrAlAlbum(it.identidadAlbum) }
                    OpcionPista.DETALLES -> dialogo = DialogoReproductor.DETALLES
                    OpcionPista.COMPARTIR -> cancionActual?.let { compartirArchivo(context, it) }
                    OpcionPista.COMPARTIR_LETRA -> compartiendoLetra = cancionActual
                    OpcionPista.TEMPORIZADOR -> dialogo = DialogoReproductor.TEMPORIZADOR
                    OpcionPista.EQ_DE_CANCION -> asignandoEq = cancionActual
                    OpcionPista.VELOCIDAD -> dialogo = DialogoReproductor.VELOCIDAD
                    OpcionPista.MARCAS_DE_LIBRO -> dialogo = DialogoReproductor.MARCAS_DE_LIBRO
                    OpcionPista.VISUALIZADOR -> dialogo = DialogoReproductor.VISUALIZADOR
                    OpcionPista.VOLUMEN -> AjustesAudio.cambiarVolumenVisible(!AjustesAudio.volumenVisible)
                    OpcionPista.FAVORITA -> cancionActual?.let { colecciones.alternarFavorito(it.id) }
                    OpcionPista.ANADIR_A_LISTA -> cancionActual?.let { anadiendoALista = listOf(it) }
                    OpcionPista.REPRODUCIR_SIGUIENTE -> cancionActual?.let {
                        acciones.reproducirSiguiente(listOf(it))
                        Toast.makeText(context, acciones.avisoDeSiguiente(varias = false), Toast.LENGTH_SHORT).show()
                    }
                    OpcionPista.AGREGAR_A_FILA -> cancionActual?.let {
                        acciones.agregarAFila(listOf(it))
                        Toast.makeText(context, "Agregada a la fila", Toast.LENGTH_SHORT).show()
                    }
                    OpcionPista.AUDIOLIBRO -> cancionActual?.let { marcarAudiolibro(context, it) {} }
                    OpcionPista.BORRAR -> cancionActual?.let { eliminar(listOf(it)) }
                    // No se ofrece en el reproductor
                    OpcionPista.QUITAR_DE_LISTA -> Unit
                }
            }
        )
    }
    when (dialogo) {
        DialogoReproductor.INFO_AUDIO -> HojaRevisionCalidad(cancionActual, info, estado.duracionMs) { dialogo = null }
        DialogoReproductor.DETALLES -> HojaDetalles(cancionActual, info, estado.duracionMs, onIrAlAlbum) { dialogo = null }
        DialogoReproductor.TEMPORIZADOR -> HojaTemporizador(estado.idActual) { dialogo = null }
        DialogoReproductor.VELOCIDAD -> HojaVelocidadTono(cancionActual?.takeUnless { com.project.nepantla.red.esUriRemota(it.uri) }?.id) { dialogo = null }
        DialogoReproductor.VISUALIZADOR -> PantallaVisualizador(estado, acciones, cancionActual) { dialogo = null }
        DialogoReproductor.MARCAS_DE_LIBRO -> cancionActual?.let { c ->
            val libro = remember(c.id) {
                librosDe(MarcasAudiolibro.ids.mapNotNull { porId[it] }, MarcasAudiolibro.carpetas(context)).firstOrNull { l -> l.pistas.any { it.id == c.id } }
            }
            libro?.let { HojaMarcasDeLibro(it, PuntoSonando(c.id, tiempoTranscurrido(estado.duracionMs, estado.progreso, estado.posicionMs)), acciones) { dialogo = null } }
        }
        null -> {}
    }
    // Guardar la fila (o la canción actual) en una lista
    anadiendoALista?.let { grupo ->
        AnadirALista(grupo, colecciones) { anadiendoALista = null }
    }
    }
}

// ---------- Piezas del reproductor ----------

@Composable
private fun TemaDelReproductor(esquema: ColorScheme, texto: Color, contenido: @Composable () -> Unit) =
    MaterialTheme(colorScheme = esquema) { CompositionLocalProvider(LocalContentColor provides texto, content = contenido) }

// Zona transparente sobre la portada: doble toque = favorita (o quitarla), con un
// corazón que late sobre la portada. El estado vive en Colecciones (se guarda en el
// teléfono y lo ven la biblioteca y la lista de favoritos al instante).
// El tiempo transcurrido en su propio composable: es lo único que lee el progreso (cambia 4 veces por
// segundo) y así solo se vuelve a dibujar este texto, no toda la pantalla del reproductor
@Composable
internal fun TextoTiempoTranscurrido(estado: EstadoReproductor, arrastre: () -> Float?) {
    val fraccion = arrastre() ?: estado.progreso
    Text(
        textoDuracion(tiempoTranscurrido(estado.duracionMs, fraccion, estado.posicionMs)),
        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.width(52.dp)
    )
}

@Composable
private fun ZonaFavoritoPortada(id: Long?, colecciones: Colecciones, alTocar: (() -> Unit)?, modifier: Modifier) {
    val tocar by rememberUpdatedState(alTocar)
    val idActual by rememberUpdatedState(id)
    val haptica = androidx.compose.ui.platform.LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val escala = remember { Animatable(0f) }
    val opacidad = remember { Animatable(0f) }
    var agregada by remember { mutableStateOf(true) }

    fun alternar() {
        val cancion = idActual ?: return
        colecciones.alternarFavorito(cancion)
        agregada = colecciones.esFavorito(cancion)
        haptica.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        // Una animación nueva reemplaza a la que esté en curso (dobles toques seguidos)
        scope.launch {
            escala.snapTo(0.4f)
            opacidad.snapTo(1f)
            launch { escala.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow)) }
            delay(450)
            opacidad.animateTo(0f, tween(260))
        }
    }

    Box(
        modifier
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { alternar() }, onTap = { tocar?.invoke() }) }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(
                        if (idActual != null && colecciones.esFavorito(idActual!!)) "Quitar de favoritas" else "Agregar a favoritas"
                    ) { alternar(); true }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        if (opacidad.value > 0f) {
            // Con «Me gusta» o estrellas, lo que se acaba de poner
            val corazon = painterResource(when (colecciones.formaDePuntuar) {
                FormaDePuntuar.FAVORITAS -> if (agregada) R.drawable.ic_favorite else R.drawable.ic_favorite_border
                FormaDePuntuar.ESTRELLAS -> if (agregada) R.drawable.ic_estrella else R.drawable.ic_estrella_borde
                FormaDePuntuar.ME_GUSTA -> if (agregada) R.drawable.ic_me_gusta else R.drawable.ic_favorite_border
            })
            // La sombra es el mismo corazón en negro translúcido, desplazado hacia abajo:
            // sigue la silueta real (shadowElevation sin forma usaba el rectángulo del
            // ícono y se veía un recuadro). Sin desenfoque ni capas extra de GPU.
            Box(
                Modifier
                    .size(110.dp)
                    .graphicsLayer {
                        scaleX = escala.value
                        scaleY = escala.value
                        alpha = opacidad.value
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(corazon, null, tint = Color.Black.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxSize().offset(y = 5.dp).scale(1.04f))
                Icon(corazon, null, tint = Color.Black.copy(alpha = 0.22f),
                    modifier = Modifier.fillMaxSize().offset(y = 2.dp))
                Icon(corazon, contentDescription = null, tint = Color.White, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

// Galleta de 7 lados (equivalente a MaterialShapes.Cookie7Sided de Expressive),
// construida con RoundedPolygon de graphics-shapes (FormaPoligono está en Componentes)
internal val GALLETA_7 by lazy {
    RoundedPolygon.star(
        numVerticesPerRadius = 7,
        innerRadius = 0.75f,
        rounding = CornerRounding(0.5f),
        innerRounding = CornerRounding(0.5f)
    ).normalized()
}
internal val FormaGalleta7: Shape by lazy { FormaPoligono(GALLETA_7) }

// Una pantalla que sube sobre la app y se cierra deslizándola hacia abajo: el reproductor y el de radio. El gesto vive en la
// caja de afuera (no se mueve) y lo que baja es la de adentro. `fondoInferior` se extiende por DEBAJO del borde: es lo que
// asoma si el resorte rebota al abrir.
@Composable
internal fun HojaDeslizable(
    fondoInferior: Color, onCerrar: () -> Unit, modifier: Modifier = Modifier,
    // Lo que sale al deslizar hacia arriba, y lo que se dibuja encima con eso (FilaDelReproductor.kt)
    fila: EstadoDeFila? = null, encima: @Composable BoxScope.() -> Unit = {},
    contenido: @Composable BoxScope.() -> Unit
) {
    val scope = rememberCoroutineScope()
    val bajada = remember { Animatable(0f) }
    val onCerrarActual by rememberUpdatedState(onCerrar)
    Box(
        modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(fondoInferior, topLeft = Offset(0f, size.height * 0.5f), size = Size(size.width, size.height))
            }
            .pointerInput(Unit) {
                var total = 0f
                // Un mismo gesto mueve la hoja o la fila, según hacia dónde empezó: así bajar la fila de golpe no cierra el reproductor
                var conFila: Boolean? = null
                val velocidad = VelocityTracker()
                detectVerticalDragGestures(
                    onDragStart = { total = 0f; conFila = null; velocidad.resetTracking() },
                    onVerticalDrag = { cambio, dy ->
                        cambio.consume()
                        velocidad.addPosition(cambio.uptimeMillis, cambio.position)
                        if (conFila == null) conFila = fila != null && (fila.seVe || dy < 0f)
                        if (conFila == true && fila != null) {
                            if (total == 0f) { fila.empezar(); total = 1f }
                            fila.mover(dy)
                        } else {
                            total = (total + dy).coerceAtLeast(0f)
                            scope.launch { bajada.snapTo(total) }
                        }
                    },
                    onDragEnd = {
                        if (conFila == true) fila?.soltar(velocidad.calculateVelocity().y / density)
                        else scope.launch {
                            if (total > 160.dp.toPx()) {
                                onCerrarActual()
                            } else {
                                bajada.animateTo(0f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium))
                            }
                        }
                    },
                    onDragCancel = { if (conFila == true) fila?.soltar(0f) else scope.launch { bajada.animateTo(0f) } }
                )
            }
            .onSizeChanged { fila?.recorridoPx = (it.height * 0.7f).coerceAtLeast(1f) }
    ) {
        // Estilo Apple Music: en cuanto empieza a bajar, las esquinas de arriba se
        // redondean (0 → 32 dp en los primeros ~48 dp de arrastre) y se recorta TODO,
        // portada incluida, para que no se vea un corte recto.
        // `bajada` cambia en cada cuadro del gesto: se lee SOLO dentro de graphicsLayer
        // (desplazamiento y forma), así el reproductor no se recompone mientras se arrastra.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    // Al regresar tras bajar un poco, el rebote no sube la hoja por
                    // encima de su lugar: abajo nunca queda un hueco
                    // Pixeles enteros: a la mitad de uno, la orilla de arriba se mezcla con lo de atrás y se ve una línea
                    translationY = kotlin.math.round(bajada.value.coerceAtLeast(0f))
                    val radioEsquinas = radioEsquinasHoja(bajada.value, 48.dp.toPx())
                    shape = RoundedCornerShape(topStart = radioEsquinas, topEnd = radioEsquinas)
                    clip = true
                }
        ) {
            Box(Modifier.fillMaxSize(), content = contenido)
            encima()
        }
    }
}

// Radio de las esquinas de arriba al bajar el reproductor: 0 → 32 dp durante los primeros
// 48 dp del arrastre (`umbralPx` = 48 dp en píxeles)
internal fun radioEsquinasHoja(bajadaPx: Float, umbralPx: Float): Dp =
    32.dp * (bajadaPx / umbralPx).coerceIn(0f, 1f)

// Una vuelta completa cada 24 s de música sonando
internal const val SEGUNDOS_POR_VUELTA_INSIGNIA = 24f

// Ángulo (0..360) de la insignia según el reloj compartido (segundos de música sonando)
internal fun anguloInsignia(segundos: Float): Float =
    (segundos / SEGUNDOS_POR_VUELTA_INSIGNIA * 360f) % 360f

// Insignia de calidad con forma de galleta festoneada (Material 3 Expressive).
// Se tiñe con el color de la portada (primary) y gira muy despacio.
// Gira con el reloj compartido (RelojAnimacion.kt), como las ondas y las barritas: solo
// mientras suena la música. En pausa (o con la app en segundo plano) no pide fotogramas.
// El reloj se lee dentro de graphicsLayer: redibuja sin recomponer.
@Composable
fun InsigniaCalidad(categoria: CategoriaCalidad, modifier: Modifier = Modifier) {
    val forma = FormaGalleta7
    val reloj = LocalRelojAnimacion.current
    Box(modifier.size(58.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { rotationZ = anguloInsignia(reloj.value) }
                .background(MaterialTheme.colorScheme.primary, forma)
        )
        Text(
            categoria.insignia,
            color = MaterialTheme.colorScheme.onPrimary,
            fontWeight = FontWeight.Black,
            style = if (categoria.insignia.length >= 4) {
                MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp)
            } else {
                MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp)
            }
        )
    }
}

@Composable
internal fun PildoraFormato(texto: String, modo: ModoDeSalida?, grabando: Boolean = false, onClick: () -> Unit = {}) {
    val oscuro = MaterialTheme.colorScheme.onSurface.luminance() > 0.5f
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(CircleShape)
            // Toque: abre la cadena de audio
            .clickable(onClickLabel = "Cadena de audio", onClick = onClick)
            // Directo al DAC, el color de su modo: dorado, o el RGB de BitperfectXMixed
            .then(
                if (modo != null) Modifier.fondoDeModo(modo, CircleShape)
                else Modifier.background(
                    if (oscuro) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
                    else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                    CircleShape
                )
            )
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        // Mientras se graba un diagnóstico, un punto rojo sustituye al ícono
        if (grabando) Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) { PuntoGrabando(10.dp) }
        else Icon(
            painterResource(R.drawable.ic_waveform),
            contentDescription = null,
            tint = modo?.tinta() ?: if (oscuro) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            texto,
            color = modo?.tinta() ?: MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// Botón grande de control. Al presionarlo sus esquinas se aprietan (Expressive);
// el de play/pausa se vuelve píldora mientras suena.
@Composable
internal fun BotonControl(
    @DrawableRes icono: Int,
    descripcion: String,
    primario: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    pildora: Boolean = false,
    interaccion: MutableInteractionSource = remember { MutableInteractionSource() }
) {
    val presionado by interaccion.collectIsPressedAsState()
    val esquina by animateDpAsState(
        targetValue = when {
            presionado -> 18.dp
            pildora -> 46.dp
            else -> 32.dp
        },
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow),
        label = "esquinaControl"
    )
    val colores = MaterialTheme.colorScheme
    val oscuro = colores.onSurface.luminance() > 0.5f
    // Secundarios: tonal translúcido en oscuro; tonal suave (secondaryContainer) en claro
    val fondoSecundario = if (oscuro) colores.onSurface.copy(alpha = 0.12f) else colores.secondaryContainer.copy(alpha = 0.75f)
    Button(
        onClick = onClick,
        interactionSource = interaccion,
        shape = RoundedCornerShape(esquina),
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (primario) colores.primary else fondoSecundario,
            contentColor = if (primario) colores.onPrimary else colores.onSurface
        ),
        modifier = modifier.fillMaxHeight()
    ) {
        Icon(painterResource(icono), contentDescription = descripcion, modifier = Modifier.size(if (primario) 38.dp else 30.dp))
    }
}

@Composable
internal fun BotonCuadro(
    @DrawableRes icono: Int,
    descripcion: String,
    activo: Boolean,
    forma: Shape = RoundedCornerShape(26.dp),
    modifier: Modifier = Modifier.size(width = 72.dp, height = 60.dp),
    onClick: () -> Unit
) {
    val colores = MaterialTheme.colorScheme
    val oscuro = colores.onSurface.luminance() > 0.5f
    val fondo by animateColorAsState(
        if (activo) colores.primary
        else if (oscuro) colores.onSurface.copy(alpha = 0.10f)
        else colores.secondaryContainer.copy(alpha = 0.75f),
        label = "fondoBotonCuadro"
    )
    val tinta by animateColorAsState(
        if (activo) colores.onPrimary else colores.onSurface,
        label = "tintaBotonCuadro"
    )
    FilledTonalIconButton(
        onClick = onClick,
        shape = forma,
        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = fondo, contentColor = tinta),
        modifier = modifier
    ) {
        Icon(painterResource(icono), contentDescription = descripcion, modifier = Modifier.size(26.dp))
    }
}

// Volumen de música del teléfono, con la misma barra (sin onda) que el progreso
@Composable
internal fun ControlVolumen() {
    // Controlando otro teléfono, el que cuenta es el suyo
    LocalEstadoReproductor.current?.volumenRemoto?.let { return ControlVolumenRemoto(it) }
    val context = LocalContext.current
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maximo = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var volumen by remember { mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC) / maximo.toFloat()) }
    var arrastrando by remember { mutableStateOf(false) }

    // Si cambias el volumen con los botones físicos, la barra lo refleja. Solo con la app
    // a la vista: en segundo plano no se consulta (al volver se refresca al instante)
    val ciclo = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ciclo) {
        sondearMientrasVisible(ciclo, 400) {
            if (!arrastrando) volumen = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / maximo.toFloat()
        }
    }
    fun fijar(f: Float) {
        volumen = f.coerceIn(0f, 1f)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (volumen * maximo).roundToInt(), 0)
    }

    BarraVolumen(volumen, arrastrando, remember { { f: Float -> fijar(f) } }) { arrastrando = it }
}

// El volumen del teléfono que se controla. Mientras se arrastra manda el dedo: la confirmación tarda lo que la red
@Composable
internal fun ControlVolumenRemoto(volumen: VolumenRemoto) {
    var elegido by remember { mutableStateOf<Float?>(null) }
    var arrastrando by remember { mutableStateOf(false) }
    val actual by rememberUpdatedState(volumen)
    LaunchedEffect(volumen, arrastrando) { if (!arrastrando) { kotlinx.coroutines.delay(600); elegido = null } }
    BarraVolumen(elegido ?: volumen.fraccion, arrastrando, remember { { f: Float ->
        val v = f.coerceIn(0f, 1f)
        // Una orden por paso de volumen, no por cada movimiento del dedo
        if (Math.round(v * actual.maximo) != Math.round((elegido ?: actual.fraccion) * actual.maximo)) actual.fijarFraccion(v)
        elegido = v
    } }) { arrastrando = it }
}

@Composable
private fun BarraVolumen(volumen: Float, arrastrando: Boolean, onFijar: (Float) -> Unit, onArrastre: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Icon(
            painterResource(R.drawable.ic_volume_down), null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 6.dp).size(22.dp)
        )
        Box(
            Modifier
                .weight(1f)
                .height(36.dp)
                .padding(horizontal = 10.dp)
                .pointerInput(onFijar) {
                    detectTapGestures { o -> onFijar(o.x / size.width) }
                }
                .pointerInput(onFijar) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> onArrastre(true); onFijar(o.x / size.width) },
                        onHorizontalDrag = { cambio, _ -> cambio.consume(); onFijar(cambio.position.x / size.width) },
                        onDragEnd = { onArrastre(false) },
                        onDragCancel = { onArrastre(false) }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            BarraOndulada(
                progreso = volumen,
                animar = false,
                suavizar = !arrastrando,
                colorActivo = tintaDelTema(TemasUsuario.elegido?.reproductor?.colorBarra),
                colorFondo = colorTramoRestante(),
                grosor = grosorDelTema(4.dp, chica = false),
                indicador = TemasUsuario.elegido?.reproductor?.indicador ?: IndicadorTema.RAYA,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
            )
        }
        Icon(
            painterResource(R.drawable.ic_volume_up), null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 6.dp).size(22.dp)
        )
    }
}

// ---------- Lo que solo se ve con un tema (`reproductor` de un .neptema) ----------

// Liso, o con un tono de la portada arriba que baja hasta el liso. El tono se ajusta hasta que el encabezado se lea
// También el de un álbum. `corrido`: cuánto subió la lista (px); el tono sube con ella
@Composable
internal fun FondoDeTema(id: Long?, liso: Color, degradado: Boolean, oscuro: Boolean, respaldo: ImageBitmap? = null, hasta: Float = 0.72f, corrido: () -> Float = { 0f }) {
    val context = LocalContext.current
    val tonos by produceState<TonosPortada?>(null, id, degradado, respaldo) {
        value = if (!degradado) null else if (respaldo != null) tonosDe(respaldo) else id?.let { tonosDePortada(context, it) }
    }
    val texto = MaterialTheme.colorScheme.onSurface.toArgb()
    val tono by animateColorAsState(
        tonos?.let { Color(tonoConTexto(lerp(it.superior, if (oscuro) Color.Black else Color.White, 0.25f).toArgb(), liso.toArgb(), texto)) } ?: liso, tween(500), label = "tonoDePortada"
    )
    Box(Modifier.fillMaxSize().drawBehind {
        drawRect(liso)
        val fin = size.height * hasta
        val y = corrido()
        if (y < fin) drawRect(Brush.verticalGradient(listOf(tono, liso), startY = -y, endY = fin - y))
    })
}

private const val SOLO_VISUAL_MS = 5_000L

// El visualizador detrás de los controles, y a pantalla completa cuando se van. `cual` null: solo el fondo negro
@Composable
private fun FondoVisual(cual: Visualizador?, estado: EstadoReproductor, cancion: Cancion?, altoControles: Int, solo: Boolean, conLetra: Boolean) {
    PantallaDeSoloVer(solo && estado.reproduciendo, sinBarras = solo)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (cual != null) {
            val musica = rememberMusicaVisible(estado)
            val abajo = with(androidx.compose.ui.platform.LocalDensity.current) { altoControles.toDp() }
            when (cual) {
                Visualizador.IMAGEN -> VisualizadorImagen(musica, estado.idActual, if (solo) VU_SOLO else abajo) { if (AjustesVisual.letra && !conLetra) LetraConRitmo(cancion, estado, musica) }
                Visualizador.AGUJERO -> VisualizadorAgujero(musica)
                Visualizador.BANDAS -> VisualizadorBandas(musica)
            }
        }
        VeloDeControles(solo, conLetra)
    }
}

// Que no se apague la pantalla y, si se pide, sin las barras de Android
@Composable
private fun PantallaDeSoloVer(encendida: Boolean, sinBarras: Boolean) {
    val vista = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(vista, encendida) {
        vista.keepScreenOn = encendida
        onDispose { vista.keepScreenOn = false }
    }
    // También al volver a la app: Android las deja puestas
    if (sinBarras) DisposableEffect(vista, androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused) {
        val barras = (vista.context as? android.app.Activity)?.window?.let { androidx.core.view.WindowCompat.getInsetsController(it, vista) }
        barras?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        barras?.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        onDispose { barras?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }
}

// Oscuro donde van la barra y los controles, para que se lean con cualquier imagen detrás
@Composable
private fun VeloDeControles(solo: Boolean, conLetra: Boolean) {
    val velo by animateFloatAsState(if (solo) 0f else 1f, tween(300), label = "veloDeControles")
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = velo }.background(
            if (conLetra) SolidColor(Color.Black.copy(alpha = 0.62f))
            else Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.5f), 0.16f to Color.Transparent, 0.48f to Color.Transparent, 0.72f to Color.Black.copy(alpha = 0.6f), 1f to Color.Black.copy(alpha = 0.82f))
        )
    )
}

// Uno vertical llena la pantalla; uno horizontal va entero, arriba de los controles, sobre la portada difuminada
@Composable
private fun FondoDeVideo(
    video: android.net.Uri, estado: EstadoReproductor, idPortada: Long?, respaldo: ImageBitmap?, tamano: IntSize?, altoControles: Int,
    solo: Boolean, conLetra: Boolean, alMedir: (IntSize) -> Unit
) {
    // Sin los controles se está viendo el video: que no se apague la pantalla
    PantallaDeSoloVer(solo && estado.reproduciendo, sinBarras = false)
    val vertical = tamano == null || tamano.height > tamano.width
    val abajo = with(androidx.compose.ui.platform.LocalDensity.current) { altoControles.toDp() }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        PortadaDesenfocada(idPortada, Modifier.fillMaxSize(), radioBlur = 70.dp, respaldo = respaldo, conMovimiento = true)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
        // El hueco cambia de golpe y no animado: cada paso obligaría a acomodar otra vez el video
        VideoDeCancion(video, estado, if (vertical || solo) Modifier else Modifier.statusBarsPadding().padding(top = 54.dp, bottom = abajo), alMedir)
        VeloDeControles(solo, conLetra)
    }
}

@Composable
private fun PortadaEnTarjeta(id: Long?, respaldo: ImageBitmap?, video: android.net.Uri?, encogida: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val imagen by produceState<ImageBitmap?>(null, id, Caratulas.version) {
        if (id == null) { value = null; return@produceState }
        if (value == null) value = Caratulas.cargarMiniatura(context, id)
        value = Caratulas.cargarGrande(context, id) ?: Caratulas.cargarMiniatura(context, id)
    }
    val vista = imagen ?: respaldo
    // Una muy ancha o muy alta se recorta un poco, en vez de quedar como una tira
    val proporcion = (vista?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: 1f).coerceIn(0.75f, 1.8f)
    val escala by animateFloatAsState(if (encogida) 0.80f else 1f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow), label = "portadaEnPausa")
    val forma = RoundedCornerShape(TemasUsuario.elegido?.reproductor?.esquinas?.dp ?: esquina(20))
    var videoCubre by remember { mutableStateOf(false) }
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier.aspectRatio(proporcion).graphicsLayer { scaleX = escala; scaleY = escala }
                .shadow(18.dp, forma).clip(forma).background(MaterialTheme.colorScheme.surfaceContainerHigh)
        ) {
            Crossfade(vista, Modifier.fillMaxSize().salvo { videoCubre }, tween(350), label = "portadaEnTarjeta") { img ->
                if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            video?.let { VideoDePortada(it, Modifier.fillMaxSize()) { cubre -> videoCubre = cubre } }
        }
    }
}

@Composable
private fun ControlesSueltos(estado: EstadoReproductor, acciones: AccionesReproductor, delTema: ReproductorTema, juntos: Boolean, onMantenerRepetir: () -> Unit) {
    val colores = MaterialTheme.colorScheme
    val fuerte = tintaDelTema(delTema.colorBoton)
    val icono = if (estado.reproduciendo) R.drawable.ic_pause else R.drawable.ic_play
    val descripcion = if (estado.reproduciendo) "Pausa" else "Reproducir"
    Row(Modifier.fillMaxWidth().height(80.dp), if (juntos) Arrangement.SpaceBetween else Arrangement.SpaceEvenly, Alignment.CenterVertically) {
        if (juntos) BotonAleatorio(estado, acciones)
        IconButton(acciones.anterior, Modifier.size(64.dp)) { Icon(painterResource(R.drawable.ic_previous), "Anterior", Modifier.size(42.dp), tint = colores.onSurface) }
        if (delTema.boton == BotonTema.SOLO) IconButton(acciones.alternar, Modifier.size(80.dp)) { Icon(painterResource(icono), descripcion, Modifier.size(62.dp), tint = fuerte) }
        else FilledIconButton(
            acciones.alternar, Modifier.size(74.dp), shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = fuerte, contentColor = Color(textoSobre(fuerte.copy(alpha = 1f).toArgb())))
        ) { Icon(painterResource(icono), descripcion, Modifier.size(38.dp)) }
        IconButton(acciones.siguiente, Modifier.size(64.dp)) { Icon(painterResource(R.drawable.ic_next), "Siguiente", Modifier.size(42.dp), tint = colores.onSurface) }
        if (juntos) BotonRepetir(estado, acciones, onMantenerRepetir)
    }
}

@Composable
private fun BotonAleatorio(estado: EstadoReproductor, acciones: AccionesReproductor) =
    BotonSuelto(R.drawable.ic_shuffle, "Reproducción mixta", estado.aleatorio, onClick = acciones.alternarAleatorio)

@Composable
private fun BotonRepetir(estado: EstadoReproductor, acciones: AccionesReproductor, onMantener: () -> Unit) {
    val context = LocalContext.current
    BotonSuelto(estado.repeticion.icono, "Repetición: ${estado.repeticion.titulo}", estado.repeticion != ModoRepeticion.HASTA_EL_FINAL, onMantener) { pasarRepeticion(context, estado, acciones) }
}

// Solo el ícono. Encendido lleva además un punto debajo: el acento de un tema puede parecerse al texto
@Composable
internal fun BotonSuelto(
    @DrawableRes icono: Int, descripcion: String, activo: Boolean, onMantener: (() -> Unit)? = null, tamano: Dp = 52.dp, normal: Color = Color.Unspecified, conPunto: Boolean = true,
    onClick: () -> Unit
) {
    val colores = MaterialTheme.colorScheme
    val tinta by animateColorAsState(
        if (normal != Color.Unspecified) normal else if (activo) colores.primary else colores.onSurface, label = "tintaSuelto"
    )
    Box(
        Modifier.size(tamano).clip(CircleShape).combinedClickable(
            role = Role.Button, onLongClickLabel = if (onMantener != null) "Elegir" else null, onLongClick = onMantener, onClick = onClick
        ).semantics { selected = activo },
        contentAlignment = Alignment.Center
    ) {
        Icon(painterResource(icono), descripcion, Modifier.size(tamano * 0.54f), tint = tinta)
        if (activo && conPunto) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp).size(4.dp).background(tinta, CircleShape))
    }
}

// ---------- Portada del reproductor (versión ligera para la GPU) ----------
//
// Una sola imagen + dos degradados simples. Sin capas offscreen, sin máscaras
// DstIn y sin una segunda imagen borrosa detrás.
//  · Cuadrada o vertical (≤ 1.15): de borde a borde desde arriba, recortada al centro.
//  · Panorámica (> 1.15, p. ej. 16:9): a todo lo ancho SIN recortar los lados,
//    centrada debajo del encabezado, sobre el tono superior de la propia portada.
//  · Degradado de arriba (encabezado legible) y de abajo (se funde con el fondo).
@Composable
private fun PortadaReproductor(
    id: Long?, colorSuperior: Color, colorFondo: Color, modifier: Modifier, respaldo: ImageBitmap? = null, video: android.net.Uri? = null,
    // De 0 a 1 al volverse galleta (FilaDelReproductor.kt): ahí ya no hay fondo con el cual fundirse
    encogida: () -> Float = { 0f }
) {
    val context = LocalContext.current
    val imagen by produceState<ImageBitmap?>(initialValue = null, id) {
        value = id?.let { Caratulas.cargarGrande(context, it) } // Alta resolución, caché propia
    }
    val proporcion = imagen?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: 1f
    val panoramica = proporcion > 1.15f

    Box(
        modifier.background(
            if (panoramica) Brush.verticalGradient(0f to colorSuperior, 1f to colorFondo)
            else Brush.verticalGradient(0f to colorSuperior, 1f to colorSuperior)
        )
    ) {
        var videoCubre by remember { mutableStateOf(false) }
        Crossfade(targetState = imagen ?: respaldo, animationSpec = tween(350), label = "portadaGrande", modifier = Modifier.salvo { videoCubre }) { img ->
            if (img != null) {
                if (img.width.toFloat() / img.height.coerceAtLeast(1) > 1.15f) {
                    TarjetaPanoramica(img)
                } else {
                    Image(
                        bitmap = img,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
        video?.let { VideoDePortada(it, Modifier.fillMaxSize()) { cubre -> videoCubre = cubre } }
        // Degradado superior: del tono del encabezado (opaco) a transparente
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .graphicsLayer { alpha = 1f - encogida() }
                .fillMaxWidth()
                .fillMaxHeight(if (panoramica) 0.42f else 0.32f)
                .background(
                    Brush.verticalGradient(
                        0f to colorSuperior.copy(alpha = 0.92f),
                        0.3f to colorSuperior.copy(alpha = 0.62f),
                        0.65f to colorSuperior.copy(alpha = 0.22f),
                        1f to Color.Transparent
                    )
                )
        )
        // Degradado inferior: de transparente (~60 %) al color exacto del fondo,
        // sobresaliendo 2 dp para que nunca quede una línea de 1 píxel
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .graphicsLayer { alpha = 1f - encogida() }
                .offset(y = 2.dp)
                .fillMaxWidth()
                .fillMaxHeight(0.42f)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.9f to colorFondo, 1f to colorFondo))
        )
    }
}

// Portada panorámica como tarjeta: completa, centrada bajo el encabezado, con
// esquinas redondeadas, margen a los lados y una sombra suave
@Composable
private fun TarjetaPanoramica(img: ImageBitmap) {
    val forma = RoundedCornerShape(28.dp)
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 64.dp))
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(
                bitmap = img,
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .shadow(18.dp, forma)
                    .clip(forma)
            )
        }
    }
}

// Tonos promedio de las orillas de arriba y de abajo de la portada (miniatura de 80 px)
private class TonosPortada(val superior: Color, val inferior: Color)

private suspend fun tonosDePortada(context: Context, id: Long): TonosPortada? {
    return tonosDe(Caratulas.cargarMiniatura(context, id) ?: return null)
}

private suspend fun tonosDe(mini: ImageBitmap): TonosPortada? {
    return withContext(Dispatchers.Default) {
        try {
            var bmp = mini.asAndroidBitmap()
            if (bmp.config == android.graphics.Bitmap.Config.HARDWARE) {
                bmp = bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            }
            fun promedio(desdeFila: Int, hastaFila: Int): Color {
                var r = 0L; var g = 0L; var b = 0L; var n = 0L
                for (y in desdeFila until hastaFila) for (x in 0 until bmp.width) {
                    val p = bmp.getPixel(x, y)
                    r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF; n++
                }
                n = n.coerceAtLeast(1)
                return Color((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
            }
            val franja = (bmp.height * 0.12f).toInt().coerceAtLeast(1)
            TonosPortada(promedio(0, franja), promedio(bmp.height - franja, bmp.height))
        } catch (e: Exception) {
            null
        }
    }
}

// Portada grande arriba, con fundido hacia abajo (máscara DstIn)
@Composable
internal fun PortadaBordeABorde(id: Long?, modifier: Modifier, respaldo: ImageBitmap? = null, encogida: () -> Float = { 0f }) {
    val context = LocalContext.current
    val imagen by produceState<ImageBitmap?>(initialValue = null, id, Caratulas.version) {
        if (id == null) { value = null; return@produceState }
        // La miniatura rápida solo si no hay nada en pantalla: al cambiar de álbum se
        // pasa directo de la portada anterior a la nueva (sin paso borroso intermedio)
        if (value == null) value = Caratulas.cargarMiniatura(context, id)
        value = Caratulas.cargarGrande(context, id) ?: Caratulas.cargarMiniatura(context, id)
    }
    Crossfade(targetState = imagen ?: respaldo, animationSpec = tween(350), label = "portadaGrande", modifier = modifier) { img ->
        if (img != null && img.width.toFloat() / img.height.coerceAtLeast(1) > 1.15f) {
            // Panorámica (16:9…): completa, como tarjeta redondeada con margen y sombra,
            // flotando sobre el fondo desenfocado (sin recortar los lados)
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - (encogida() * 3f).coerceAtMost(1f) }) { TarjetaPanoramica(img) }
            Image(img, null, Modifier.fillMaxSize().graphicsLayer { alpha = (encogida() * 3f).coerceAtMost(1f) }, contentScale = ContentScale.Crop)
        } else if (img != null) {
            Image(
                bitmap = img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .desvanecerAbajo(encogida = encogida)
            )
        }
    }
}

// Portada en baja resolución (80 px) muy desenfocada, para fondos. Agrandada
// 1.25× para que el blur no deje bordes oscuros en las esquinas. En Android 11
// o menos (sin blur por GPU) se reduce aún más y se estira: se ve borrosa igual.
@Composable
fun PortadaDesenfocada(
    idPortada: Long?, modifier: Modifier, radioBlur: Dp = 80.dp, respaldo: ImageBitmap? = null,
    // Con algo moviéndose encima (cover.mp4), el desenfoque de la GPU se repetiría en cada cuadro: se hace una sola vez,
    // en la miniatura, y se ve igual
    conMovimiento: Boolean = false
) {
    val context = LocalContext.current
    val desenfoqueNativo = Build.VERSION.SDK_INT >= 31 && !conMovimiento
    val altoVentana = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height
    // El mismo radio, en pixeles de la miniatura (Compose usa una desviación de 0.577 × radio)
    val porcion = with(androidx.compose.ui.platform.LocalDensity.current) { radioBlur.toPx() } * 0.577f / altoVentana.coerceAtLeast(1)
    val imagen by produceState<ImageBitmap?>(initialValue = null, idPortada, desenfoqueNativo, Caratulas.version) {
        val mini = idPortada?.let { Caratulas.cargarMiniatura(context, it) }
        value = if (mini == null || desenfoqueNativo) mini else withContext(Dispatchers.Default) {
            try {
                var bmp = mini.asAndroidBitmap()
                if (bmp.config == android.graphics.Bitmap.Config.HARDWARE) {
                    bmp = bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                }
                if (conMovimiento) desenfocar(bmp, porcion * bmp.height).asImageBitmap()
                else android.graphics.Bitmap.createScaledBitmap(bmp, 12, 12, true).asImageBitmap()
            } catch (e: Exception) {
                mini
            }
        }
    }
    Box(modifier.clipToBounds()) {
        Crossfade(targetState = imagen ?: respaldo, animationSpec = tween(400), label = "portadaDesenfocada") { img ->
            if (img != null) {
                Image(
                    bitmap = img,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = 1.25f
                            scaleY = 1.25f
                        }
                        .then(if (desenfoqueNativo) Modifier.blur(radioBlur) else Modifier)
                )
            }
        }
    }
}

// Selector de salida del sistema (Android 14+); si no, ajustes de Bluetooth
internal fun abrirSalidaDeAudio(context: Context) {
    val abierto = if (Build.VERSION.SDK_INT >= 34) {
        try {
            MediaRouter2.getInstance(context).showSystemOutputSwitcher()
        } catch (e: Exception) {
            false
        }
    } else false
    if (!abierto) {
        try {
            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
        }
    }
}

// Tramo restante de las barras: sombra translúcida (más suave sobre fondo claro)
@Composable
fun colorTramoRestante(): Color {
    val c = MaterialTheme.colorScheme
    return c.onSurface.copy(alpha = if (c.onSurface.luminance() > 0.5f) 0.25f else 0.16f)
}
