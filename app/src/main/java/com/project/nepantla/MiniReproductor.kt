package com.project.nepantla

import androidx.compose.ui.graphics.lerp
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.HazeState
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.blur
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.input.pointer.pointerInput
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


// ---------- Mini reproductor Expressive ----------
//
// Gestos:
//  · Carátula: arrástrala a un lado y la tarjeta se va volando y se cierra.
//  · Texto: desliza a la izquierda = pista anterior, a la derecha = siguiente.
//  · Barra ondulada: arrástrala (o tócala) para moverte en la canción.
//
// Los gestos se detectan en una caja que NO se mueve (la de afuera) y lo que se
// mueve es la tarjeta de adentro; así el dedo no "pierde" la tarjeta al arrastrar.

@Composable
fun MiniReproductor(
    estado: EstadoReproductor,
    acciones: AccionesReproductor,
    modifier: Modifier = Modifier,
    estadoDesenfoque: HazeState? = null
) {
    val titulo = estado.titulo ?: return

    val scope = rememberCoroutineScope()
    val accionesActual by rememberUpdatedState(acciones)
    val desplazamiento = remember { Animatable(0f) } // Tarjeta completa (cerrar)
    val arrastreTexto = remember { Animatable(0f) }  // Solo el texto (cambiar pista)
    var ancho by remember { mutableIntStateOf(1) }
    var coordsRaiz by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var coordsCaratula by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var coordsTexto by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // Mientras se arrastra la barra: posición elegida (0..1); null = no se arrastra
    var progresoArrastre by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(titulo) {
        desplazamiento.snapTo(0f)
        arrastreTexto.snapTo(0f)
    }

    val anchoPlayPausa by animateDpAsState(
        targetValue = if (estado.reproduciendo) 52.dp else 70.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "anchoPlayPausa"
    )
    val esquinaPlayPausa by animateDpAsState(
        targetValue = if (estado.reproduciendo) 26.dp else 16.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "esquinaPlayPausa"
    )

    Box(
        modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .onGloballyPositioned {
                coordsRaiz = it
                ancho = it.size.width.coerceAtLeast(1)
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val abajo = awaitFirstDown(requireUnconsumed = false)
                    val raiz = coordsRaiz ?: return@awaitEachGesture
                    fun dentro(c: LayoutCoordinates?) =
                        c != null && c.isAttached && raiz.localBoundingBoxOf(c).contains(abajo.position)
                    val zona = when {
                        dentro(coordsCaratula) -> 1
                        dentro(coordsTexto) -> 2
                        else -> return@awaitEachGesture
                    }

                    var total = 0f
                    val rastreador = VelocityTracker()
                    rastreador.addPosition(abajo.uptimeMillis, abajo.position)
                    fun mover() {
                        scope.launch {
                            if (zona == 1) desplazamiento.snapTo(total)
                            else arrastreTexto.snapTo(total * 0.45f) // El texto se resiste un poco
                        }
                    }

                    val inicio = awaitHorizontalTouchSlopOrCancellation(abajo.id) { cambio, sobrante ->
                        cambio.consume()
                        total += sobrante
                    } ?: return@awaitEachGesture
                    mover()
                    horizontalDrag(inicio.id) { cambio ->
                        total += cambio.positionChange().x
                        rastreador.addPosition(cambio.uptimeMillis, cambio.position)
                        cambio.consume()
                        mover()
                    }

                    val velocidad = rastreador.calculateVelocity().x
                    val umbralTexto = 70.dp.toPx()
                    scope.launch {
                        if (zona == 1) {
                            val lejos = kotlin.math.abs(total) > ancho * 0.35f
                            val rapido = kotlin.math.abs(velocidad) > 1500f && (velocidad > 0) == (total > 0)
                            if (lejos || rapido) {
                                val lado = if (total >= 0f) 1f else -1f
                                desplazamiento.animateTo(lado * ancho * 1.3f, tween(200))
                                accionesActual.cerrar()
                            } else {
                                desplazamiento.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium))
                            }
                        } else {
                            when {
                                total < -umbralTexto || velocidad < -1500f -> accionesActual.anterior()
                                total > umbralTexto || velocidad > 1500f -> accionesActual.siguiente()
                            }
                            arrastreTexto.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow))
                        }
                    }
                }
            }
    ) {
        Surface(
            color = Color.Transparent,
            shadowElevation = 12.dp,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.graphicsLayer {
                val fraccion = (kotlin.math.abs(desplazamiento.value) / ancho).coerceIn(0f, 1f)
                translationX = desplazamiento.value
                rotationZ = desplazamiento.value / ancho * 4f
                alpha = 1f - fraccion * 0.85f
            }
        ) {
            Box {
                VidrioEsmerilado(estadoDesenfoque, Modifier.matchParentSize())

                Column {
                    // ----- Barra para moverse en la canción -----
                    val progresoVisible = progresoArrastre ?: estado.progreso
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 10.dp, top = 6.dp)
                            .height(30.dp)
                            .pointerInput(Unit) {
                                detectTapGestures { o ->
                                    val f = (o.x / size.width).coerceIn(0f, 1f)
                                    accionesActual.buscar(f)
                                }
                            }
                            .pointerInput(Unit) {
                                detectHorizontalDragGestures(
                                    onDragStart = { o -> progresoArrastre = (o.x / size.width).coerceIn(0f, 1f) },
                                    onHorizontalDrag = { cambio, _ ->
                                        cambio.consume()
                                        progresoArrastre = (cambio.position.x / size.width).coerceIn(0f, 1f)
                                    },
                                    onDragEnd = {
                                        progresoArrastre?.let { accionesActual.buscar(it) }
                                        progresoArrastre = null
                                    },
                                    onDragCancel = { progresoArrastre = null }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        BarraOndulada(
                            progreso = progresoVisible,
                            animar = estado.reproduciendo && progresoArrastre == null,
                            colorActivo = MaterialTheme.colorScheme.primary,
                            colorFondo = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp)
                                .height(if (progresoArrastre != null) 14.dp else 10.dp)
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 14.dp)
                    ) {
                        Box(Modifier.onGloballyPositioned { coordsCaratula = it }) {
                            Caratula(titulo, tamano = 56.dp, esquinas = 16.dp, id = estado.idActual)
                        }

                        Column(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier
                                .weight(1f)
                                .onGloballyPositioned { coordsTexto = it }
                                .padding(horizontal = 12.dp)
                                .graphicsLayer {
                                    translationX = arrastreTexto.value
                                    alpha = 1f - (kotlin.math.abs(arrastreTexto.value) / 220.dp.toPx()).coerceIn(0f, 0.7f)
                                }
                        ) {
                            Text(
                                text = titulo,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodyLarge
                            )
                            val arrastre = progresoArrastre
                            Text(
                                text = if (arrastre != null && estado.duracionMs > 0) {
                                    "${textoDuracion((estado.duracionMs * arrastre).toLong())} / ${textoDuracion(estado.duracionMs)}"
                                } else {
                                    estado.artista ?: ""
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (arrastre != null) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        FilledIconButton(
                            onClick = acciones.alternar,
                            shape = RoundedCornerShape(esquinaPlayPausa),
                            modifier = Modifier
                                .width(anchoPlayPausa)
                                .height(52.dp)
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (estado.reproduciendo) R.drawable.ic_pause else R.drawable.ic_play
                                ),
                                contentDescription = if (estado.reproduciendo) "Pausa" else "Reproducir",
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        Spacer(Modifier.width(8.dp))

                        FilledTonalIconButton(
                            onClick = acciones.siguiente,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.size(52.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_next),
                                contentDescription = "Siguiente",
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

// Fondo del mini reproductor: vidrio esmerilado. No usa la carátula: desenfoca
// lo que está DETRÁS en la pantalla (listas, portadas, fondo) y le pone encima un
// tinte muy oscuro con un toque del color de la canción, nunca negro puro.
@Composable
private fun VidrioEsmerilado(estado: HazeState?, modifier: Modifier) {
    Box(modifier.vidrioEsmerilado(estado))
}

// Efecto cristal reutilizable (mini reproductor y barra de pestañas): blur en tiempo
// real de lo que pasa por detrás + tinte oscuro translúcido para buen contraste.
@Composable
fun Modifier.vidrioEsmerilado(estado: HazeState?): Modifier {
    val colores = MaterialTheme.colorScheme
    val oscuro = colores.onSurface.luminance() > 0.5f
    val base = if (oscuro) lerp(Color(0xFF121215), colores.primary, 0.10f)
    else lerp(Color(0xFFF4F3F6), colores.primary, 0.06f)
    return this.then(
        if (estado != null) {
            Modifier.hazeEffect(state = estado) {
                blurRadius = 26.dp
                backgroundColor = base
                tints = listOf(HazeTint(base.copy(alpha = if (oscuro) 0.55f else 0.6f)))
                noiseFactor = 0.04f
                // Android 11 o menos no tiene blur por GPU: tinte casi sólido
                fallbackTint = HazeTint(base.copy(alpha = 0.94f))
            }
        } else {
            Modifier.background(base.copy(alpha = 0.94f))
        }
    )
}

@Composable
fun BarraOndulada(
    progreso: Float,
    animar: Boolean,
    colorActivo: Color,
    colorFondo: Color,
    modifier: Modifier = Modifier
) {
    val transicion = rememberInfiniteTransition(label = "flujoOnda")
    val fase by transicion.animateFloat(
        initialValue = 0f,
        targetValue = (2f * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "faseOnda"
    )

    val factorAmplitud by animateFloatAsState(
        targetValue = if (animar) 1f else 0f,
        animationSpec = tween(durationMillis = 300),
        label = "amplitudOnda"
    )

    val progresoSuave by animateFloatAsState(
        targetValue = progreso.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 250, easing = LinearEasing),
        label = "progresoSuave"
    )

    Canvas(modifier = modifier) {
        val ancho = size.width
        val alto = size.height
        val centroY = alto / 2f

        val longitudOnda = 34.dp.toPx()
        val amplitud = 2.8.dp.toPx() * factorAmplitud
        val grosorTrazo = 2.8.dp.toPx()
        val espacioMuerto = 5.dp.toPx()
        val radioPunto = 2.6.dp.toPx()
        val radioBrillo = 7.5.dp.toPx()
        val zonaSuavizado = 14.dp.toPx()
        val zonaDesvanecimiento = 14.dp.toPx()

        val inicioX = grosorTrazo / 2f
        val finTotal = (ancho - radioBrillo).coerceAtLeast(inicioX)
        val recorridoTotal = (finTotal - inicioX).coerceAtLeast(0f)
        val distanciaAvance = recorridoTotal * progresoSuave
        val limiteX = inicioX + distanciaAvance

        if (distanciaAvance > 0.5f) {
            val path = Path()
            path.moveTo(inicioX, centroY)

            val taper = minOf(zonaSuavizado, distanciaAvance * 0.45f)
            val paso = 1.5f
            var x = inicioX + paso

            while (x < limiteX) {
                val distInicio = x - inicioX
                val distFin = limiteX - x

                val tInicio = if (taper > 0f) (distInicio / taper).coerceIn(0f, 1f) else 1f
                val tFin = if (taper > 0f) (distFin / taper).coerceIn(0f, 1f) else 1f

                val suaveInicio = tInicio * tInicio * (3f - 2f * tInicio)
                val suaveFin = tFin * tFin * (3f - 2f * tFin)
                val envolvente = suaveInicio * suaveFin

                val angulo = (distInicio / longitudOnda) * 2f * Math.PI.toFloat() - fase
                val y = centroY + (amplitud * envolvente) * sin(angulo)
                path.lineTo(x, y)
                x += paso
            }

            path.lineTo(limiteX, centroY)

            drawPath(
                path = path,
                color = colorActivo,
                style = Stroke(width = grosorTrazo, cap = StrokeCap.Round)
            )
        }

        val huecoActual = if (distanciaAvance > 0.5f) espacioMuerto else 0f
        val inicioRestante = limiteX + huecoActual
        val finRestante = finTotal - (radioPunto * 2.5f)
        val longitudRestante = finRestante - inicioRestante

        if (longitudRestante > 0f) {
            val alphaRestante = (longitudRestante / zonaDesvanecimiento).coerceIn(0f, 1f)
            drawLine(
                color = colorFondo.copy(alpha = colorFondo.alpha * alphaRestante),
                start = Offset(inicioRestante, centroY),
                end = Offset(finRestante, centroY),
                strokeWidth = grosorTrazo,
                cap = StrokeCap.Round
            )
        }

        val centroPunto = Offset(finTotal, centroY)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(colorActivo.copy(alpha = 0.6f), Color.Transparent),
                center = centroPunto,
                radius = radioBrillo
            ),
            radius = radioBrillo,
            center = centroPunto
        )
        drawCircle(
            color = colorActivo,
            radius = radioPunto,
            center = centroPunto
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.85f),
            radius = radioPunto * 0.45f,
            center = centroPunto
        )
    }
}
