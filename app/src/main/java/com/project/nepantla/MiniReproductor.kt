package com.project.nepantla

import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.ui.layout.onSizeChanged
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

@Composable
fun MiniReproductor(
    estado: EstadoReproductor,
    acciones: AccionesReproductor,
    modifier: Modifier = Modifier
) {
    val titulo = estado.titulo ?: return

    // Deslizar a la derecha o izquierda: se va de lado y se cierra (detiene la música)
    val desplazamiento = remember { Animatable(0f) }
    var ancho by remember { mutableIntStateOf(1) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(titulo) { desplazamiento.snapTo(0f) }

    val anchoPlayPausa by animateDpAsState(
        targetValue = if (estado.reproduciendo) 46.dp else 64.dp,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "anchoPlayPausa"
    )
    val esquinaPlayPausa by animateDpAsState(
        targetValue = if (estado.reproduciendo) 23.dp else 14.dp,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "esquinaPlayPausa"
    )

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = 10.dp,
        shape = RoundedCornerShape(24.dp),
        modifier = modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .onSizeChanged { ancho = it.width.coerceAtLeast(1) }
            .graphicsLayer {
                val fraccion = (abs(desplazamiento.value) / ancho).coerceIn(0f, 1f)
                translationX = desplazamiento.value
                rotationZ = desplazamiento.value / ancho * 4f
                alpha = 1f - fraccion * 0.85f
            }
            .draggable(
                orientation = Orientation.Horizontal,
                state = rememberDraggableState { delta ->
                    scope.launch { desplazamiento.snapTo(desplazamiento.value + delta) }
                },
                onDragStopped = { velocidad ->
                    val lejos = abs(desplazamiento.value) > ancho * 0.35f
                    val rapido = abs(velocidad) > 1800f
                    if (lejos || rapido) {
                        val lado = if (desplazamiento.value + velocidad * 0.05f >= 0f) 1f else -1f
                        desplazamiento.animateTo(lado * ancho * 1.3f, tween(180))
                        acciones.cerrar()
                    } else {
                        desplazamiento.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium))
                    }
                }
            )
    ) {
        Column {
            BarraOndulada(
                progreso = estado.progreso,
                animar = estado.reproduciendo,
                colorActivo = MaterialTheme.colorScheme.primary,
                colorFondo = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, top = 9.dp)
                    .height(10.dp)
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(
                    start = 14.dp,
                    end = 14.dp,
                    top = 6.dp,
                    bottom = 13.dp
                )
            ) {
                Caratula(titulo, tamano = 46.dp, esquinas = 14.dp, id = estado.idActual)

                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                ) {
                    Text(
                        text = titulo,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = estado.artista ?: "",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                FilledIconButton(
                    onClick = acciones.alternar,
                    shape = RoundedCornerShape(esquinaPlayPausa),
                    modifier = Modifier
                        .width(anchoPlayPausa)
                        .height(46.dp)
                ) {
                    Icon(
                        painter = painterResource(
                            if (estado.reproduciendo) R.drawable.ic_pause else R.drawable.ic_play
                        ),
                        contentDescription = if (estado.reproduciendo) "Pausa" else "Reproducir",
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(Modifier.width(8.dp))

                FilledTonalIconButton(
                    onClick = acciones.siguiente,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.size(46.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_next),
                        contentDescription = "Siguiente",
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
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
