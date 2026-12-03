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


// ---------- Inicio ----------

@Composable
fun PantallaInicio(
    canciones: List<Cancion>,
    acciones: AccionesReproductor,
    onIrABiblioteca: () -> Unit,
    onIrAAjustes: () -> Unit
) {
    if (canciones.isEmpty()) {
        MensajeVacio()
        return
    }

    val saludo = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "Buenos días, AndrewDev"
            in 12..16 -> "Buenas tardes, AndrewDev"
            in 17..19 -> "Hora dorada, AndrewDev"
            else -> "Buenas noches, AndrewDev"
        }
    }

    val quickPlay = remember(canciones) {
        canciones.sortedByDescending { it.fechaAgregada }.take(18)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Adapta columnas según el ancho disponible: 3 en vertical, hasta 6 en horizontal/ventana ancha
        val columnas = remember(maxWidth) {
            (maxWidth / 115.dp).toInt().coerceIn(3, 6)
        }
        val filasQuickPlay = remember(quickPlay, columnas) {
            quickPlay.chunked(columnas)
        }

        LazyColumn(
            // Arriba: el saludo deja libre la barra de estado; abajo: pasa detrás del
            // mini reproductor y la barra de pestañas
            contentPadding = PaddingValues(
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 20.dp,
                bottom = EspacioFinal,
                start = 16.dp,
                end = 16.dp
            ),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item {
                Text(
                    text = saludo,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Accesos directos",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TarjetaAccesoDirecto(
                            titulo = "Mezclar la biblioteca",
                            icono = R.drawable.ic_shuffle,
                            destacado = true,
                            onClick = { acciones.mezclar(canciones) },
                            modifier = Modifier.weight(1f)
                        )
                        TarjetaAccesoDirecto(
                            titulo = "Equalizer",
                            icono = R.drawable.ic_equalizer,
                            destacado = false,
                            onClick = onIrAAjustes,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TarjetaAccesoDirecto(
                            titulo = "Estadísticas de escucha",
                            icono = R.drawable.ic_stats,
                            destacado = false,
                            onClick = { /* Próximamente */ },
                            modifier = Modifier.weight(1f)
                        )
                        TarjetaAccesoDirecto(
                            titulo = "Artistas",
                            icono = R.drawable.ic_artist,
                            destacado = false,
                            onClick = onIrABiblioteca,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            item {
                Text(
                    text = "Quick play",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }

            itemsIndexed(filasQuickPlay) { indiceFila, fila ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    fila.forEachIndexed { indiceColumna, cancion ->
                        val indiceReal = indiceFila * columnas + indiceColumna
                        TarjetaQuickPlay(
                            cancion = cancion,
                            onClick = { acciones.reproducir(quickPlay, indiceReal) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat(columnas - fila.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }

            item {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 12.dp)
                ) {
                    FilledTonalButton(
                        onClick = { /* Sin acción por ahora */ },
                        shape = CircleShape
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_edit),
                            contentDescription = "Editar inicio",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Personalizar inicio")
                    }
                }
            }
        }
    }
}

@Composable
fun TarjetaAccesoDirecto(
    titulo: String,
    @DrawableRes icono: Int,
    destacado: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fondo = if (destacado) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val colorTexto = if (destacado) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val fondoCirculo = if (destacado) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val colorIcono = if (destacado) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }

    // Al presionar: se encoge con resorte y sus esquinas se redondean más
    val interaccion = remember { MutableInteractionSource() }
    val presionado by interaccion.collectIsPressedAsState()
    val esquinas by animateDpAsState(
        targetValue = if (presionado) 34.dp else 22.dp,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium),
        label = "esquinasAcceso"
    )

    Surface(
        color = fondo,
        shape = RoundedCornerShape(esquinas),
        modifier = modifier
            .height(108.dp)
            .presionable(onClick = onClick, interaccion = interaccion, forma = RoundedCornerShape(esquinas))
    ) {
        Column(
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.padding(14.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(fondoCirculo)
            ) {
                Icon(
                    painter = painterResource(icono),
                    contentDescription = null,
                    tint = colorIcono,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = titulo,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = colorTexto,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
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
            id = cancion.id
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
