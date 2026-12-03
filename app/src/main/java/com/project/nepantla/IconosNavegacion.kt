package com.project.nepantla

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


// ---------- Íconos animados de la barra inferior ----------

@Composable
fun IconoInicioAnimado(
    seleccionado: Boolean,
    color: Color,
    colorPuerta: Color
) {
    val relleno by animateFloatAsState(
        targetValue = if (seleccionado) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow),
        label = "rellenoCasa"
    )
    val escala by animateFloatAsState(
        targetValue = if (seleccionado) 1.08f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "escalaCasa"
    )

    Canvas(
        modifier = Modifier
            .size(24.dp)
            .graphicsLayer(scaleX = escala, scaleY = escala)
    ) {
        val w = size.width
        val h = size.height
        val trazo = 1.9.dp.toPx()

        val casa = Path().apply {
            moveTo(w * 0.5f, h * 0.14f)
            lineTo(w * 0.88f, h * 0.46f)
            lineTo(w * 0.80f, h * 0.46f)
            lineTo(w * 0.80f, h * 0.86f)
            lineTo(w * 0.20f, h * 0.86f)
            lineTo(w * 0.20f, h * 0.46f)
            lineTo(w * 0.12f, h * 0.46f)
            close()
        }

        if (relleno > 0.01f) {
            drawPath(
                path = casa,
                color = color.copy(alpha = relleno),
                style = Fill
            )
        }

        drawPath(
            path = casa,
            color = color,
            style = Stroke(width = trazo, join = StrokeJoin.Round, cap = StrokeCap.Round)
        )

        if (relleno > 0.15f) {
            drawRoundRect(
                color = colorPuerta.copy(alpha = relleno),
                topLeft = Offset(w * 0.42f, h * 0.58f),
                size = Size(w * 0.16f, h * 0.28f),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
        }
    }
}

@Composable
fun IconoBibliotecaAnimado(
    seleccionado: Boolean,
    color: Color
) {
    val caidaAtras = remember { Animatable(0f) }
    val caidaFrente = remember { Animatable(0f) }

    LaunchedEffect(seleccionado) {
        if (seleccionado) {
            caidaAtras.snapTo(-8f)
            caidaFrente.snapTo(-13f)
            launch {
                caidaAtras.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
            launch {
                caidaFrente.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessLow
                    )
                )
            }
        } else {
            caidaAtras.snapTo(0f)
            caidaFrente.snapTo(0f)
        }
    }

    val relleno by animateFloatAsState(
        targetValue = if (seleccionado) 1f else 0f,
        animationSpec = tween(220),
        label = "rellenoBiblio"
    )

    Canvas(modifier = Modifier.size(24.dp)) {
        val w = size.width
        val h = size.height
        val trazo = 1.8.dp.toPx()
        val radio = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())

        drawLine(
            color = color.copy(alpha = 0.65f),
            start = Offset(w * 0.30f, (h * 0.18f) + caidaAtras.value),
            end = Offset(w * 0.70f, (h * 0.18f) + caidaAtras.value),
            strokeWidth = trazo,
            cap = StrokeCap.Round
        )

        drawLine(
            color = color.copy(alpha = 0.85f),
            start = Offset(w * 0.23f, (h * 0.29f) + caidaFrente.value * 0.6f),
            end = Offset(w * 0.77f, (h * 0.29f) + caidaFrente.value * 0.6f),
            strokeWidth = trazo,
            cap = StrokeCap.Round
        )

        val topFrente = (h * 0.40f) + caidaFrente.value
        val altoFrente = h * 0.46f
        val leftFrente = w * 0.16f
        val anchoFrente = w * 0.68f

        if (relleno > 0.01f) {
            drawRoundRect(
                color = color.copy(alpha = relleno * 0.25f),
                topLeft = Offset(leftFrente, topFrente),
                size = Size(anchoFrente, altoFrente),
                cornerRadius = radio,
                style = Fill
            )
        }

        drawRoundRect(
            color = color,
            topLeft = Offset(leftFrente, topFrente),
            size = Size(anchoFrente, altoFrente),
            cornerRadius = radio,
            style = Stroke(width = trazo)
        )

        drawCircle(
            color = color,
            radius = 2.dp.toPx(),
            center = Offset(w * 0.46f, topFrente + altoFrente * 0.66f)
        )
        drawLine(
            color = color,
            start = Offset(w * 0.46f + 1.5.dp.toPx(), topFrente + altoFrente * 0.66f),
            end = Offset(w * 0.46f + 1.5.dp.toPx(), topFrente + altoFrente * 0.30f),
            strokeWidth = 1.6.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun IconoBuscarAnimado(
    seleccionado: Boolean,
    color: Color
) {
    val pintado by animateFloatAsState(
        targetValue = if (seleccionado) 1f else 0f,
        animationSpec = tween(durationMillis = 260),
        label = "pintadoLupa"
    )
    val escala by animateFloatAsState(
        targetValue = if (seleccionado) 1.1f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "escalaLupa"
    )

    Canvas(
        modifier = Modifier
            .size(24.dp)
            .graphicsLayer(scaleX = escala, scaleY = escala)
    ) {
        val w = size.width
        val centro = Offset(w * 0.44f, w * 0.44f)
        val radio = w * 0.28f
        val trazo = 2.dp.toPx()

        if (pintado > 0.01f) {
            drawCircle(
                color = color.copy(alpha = pintado * 0.85f),
                radius = radio,
                center = centro,
                style = Fill
            )
            drawArc(
                color = Color.White.copy(alpha = pintado * 0.55f),
                startAngle = 200f,
                sweepAngle = 70f,
                useCenter = false,
                topLeft = Offset(centro.x - radio * 0.62f, centro.y - radio * 0.62f),
                size = Size(radio * 1.24f, radio * 1.24f),
                style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
            )
        }

        drawCircle(
            color = color,
            radius = radio,
            center = centro,
            style = Stroke(width = trazo)
        )

        drawLine(
            color = color,
            start = Offset(w * 0.65f, w * 0.65f),
            end = Offset(w * 0.86f, w * 0.86f),
            strokeWidth = 2.3.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun IconoAjustesAnimado(
    seleccionado: Boolean,
    color: Color
) {
    val rotacion by animateFloatAsState(
        targetValue = if (seleccionado) 90f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "rotacionEngrane"
    )

    Canvas(modifier = Modifier.size(24.dp)) {
        val centro = Offset(size.width / 2f, size.height / 2f)
        val radioExterior = size.width * 0.31f
        val radioInterior = size.width * 0.13f
        val largoDiente = size.width * 0.11f
        val trazo = 2.dp.toPx()

        rotate(degrees = rotacion, pivot = centro) {
            for (i in 0 until 8) {
                val anguloRad = Math.toRadians((i * 45.0))
                val cosA = cos(anguloRad).toFloat()
                val sinA = sin(anguloRad).toFloat()
                drawLine(
                    color = color,
                    start = Offset(
                        centro.x + radioExterior * cosA,
                        centro.y + radioExterior * sinA
                    ),
                    end = Offset(
                        centro.x + (radioExterior + largoDiente) * cosA,
                        centro.y + (radioExterior + largoDiente) * sinA
                    ),
                    strokeWidth = 2.4.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }

            drawCircle(
                color = color,
                radius = radioExterior,
                center = centro,
                style = Stroke(width = trazo)
            )

            drawCircle(
                color = color,
                radius = radioInterior,
                center = centro,
                style = if (seleccionado) Fill else Stroke(width = 1.6.dp.toPx())
            )
        }
    }
}
