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
import androidx.compose.foundation.combinedClickable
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
    colecciones: Colecciones
) {
    // Inicio ⇄ Perfil (con transición suave)
    var enPerfil by rememberSaveable { mutableStateOf(false) }
    // Guardados aquí: al volver de Perfil o de una lista, Inicio sigue donde estaba
    val estadoInicio = androidx.compose.foundation.lazy.rememberLazyListState()
    var verTodo by rememberSaveable { mutableStateOf<ListaInicio?>(null) }
    AlReseleccionar {
        when {
            enPerfil -> enPerfil = false
            verTodo != null -> verTodo = null
            else -> estadoInicio.animateScrollToItem(0)
        }
    }
    AnimatedContent(
        targetState = enPerfil,
        transitionSpec = {
            (fadeIn(tween(220)) + scaleIn(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.96f)) togetherWith
                fadeOut(tween(120))
        },
        label = "inicioPerfil"
    ) { perfil ->
        if (perfil) {
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                PantallaPerfil(canciones, colecciones, onAtras = { enPerfil = false })
            }
        } else {
            // Arrastrar hacia abajo desde el saludo: actualiza la biblioteca
            ActualizarAlArrastrar(Modifier.fillMaxSize()) {
                ContenidoInicio(canciones, acciones, colecciones, estadoInicio, verTodo, { verTodo = it }, onPerfil = { enPerfil = true })
            }
        }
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

private enum class ListaInicio(val titulo: String) { VUELVE("Vuelve a escuchar"), NUEVAS("Recién agregadas") }

@Composable
private fun ContenidoInicio(
    canciones: List<Cancion>,
    acciones: AccionesReproductor,
    colecciones: Colecciones,
    estado: androidx.compose.foundation.lazy.LazyListState,
    verTodo: ListaInicio?,
    onVerTodo: (ListaInicio?) -> Unit,
    onPerfil: () -> Unit
) {
    if (canciones.isEmpty()) {
        MensajeVacio()
        return
    }
    val context = LocalContext.current
    val actual = LocalEstadoReproductor.current?.idActual
    val saludo = remember { saludosDe(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)).random() }
    val dia = remember { System.currentTimeMillis().let { (it + java.util.TimeZone.getDefault().getOffset(it)) / 86_400_000L } }
    // El historial se vuelve a leer al cambiar de canción; la mezcla solo cambia cada día
    val recientesIds = remember(actual) { Historial.recientes(context) }
    val mezcla = remember(canciones, dia) { mezclaDelDia(canciones, Historial.veces(context), colecciones.favoritos, dia) }
    val hayHistorial = recientesIds.isNotEmpty()
    val vuelve = remember(canciones, recientesIds) {
        val porId = canciones.associateBy { it.id }
        recientesIds.mapNotNull { porId[it] }.distinctBy { it.identidadAlbum }.take(20)
    }
    val nuevas = remember(canciones) {
        canciones.sortedByDescending { it.fechaAgregada }.distinctBy { it.identidadAlbum }.take(20)
    }
    // Pulsación larga en una canción: el menú contextual
    var delMenu by remember { mutableStateOf<Cancion?>(null) }
    delMenu?.let { MenuCancion(it, colecciones, listaActual = null, acciones = acciones) { delMenu = null } }
    val abrirMenu: (Cancion) -> Unit = { delMenu = it }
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
    if (abierta != null) {
        ListaCompletaInicio(abierta.titulo, if (abierta == ListaInicio.VUELVE) vuelve else nuevas, acciones, abrirMenu) { onVerTodo(null) }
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
                Column(Modifier.weight(1f)) {
                    // Una sola línea: si no cabe, la letra se achica
                    BasicText(
                        saludo,
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1,
                        autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = 28.sp)
                    )
                    Text(
                        "${PerfilUsuario.nombre} · tu música, sin conexión",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        item(key = "mezcla") {
            Box(Modifier.animateItem()) {
                androidx.compose.animation.Crossfade(mezcla, animationSpec = tween(450), label = "mezcla") { actualMezcla ->
                    TarjetaMezcla(actualMezcla, hayHistorial, acciones, onMezclarTodo = { acciones.mezclar(canciones) })
                }
            }
        }
        if (vuelve.isNotEmpty()) {
            item(key = "vuelve") {
                Box(Modifier.animateItem(fadeInSpec = tween(450))) {
                    FilaDeCanciones(ListaInicio.VUELVE.titulo, vuelve, acciones, abrirMenu) { onVerTodo(ListaInicio.VUELVE) }
                }
            }
        }
        item(key = "nuevas") {
            Box(Modifier.animateItem(fadeInSpec = tween(450))) {
                FilaDeCanciones(ListaInicio.NUEVAS.titulo, nuevas, acciones, abrirMenu) { onVerTodo(ListaInicio.NUEVAS) }
            }
        }
    }
    }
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

@Composable
private fun FilaDeCanciones(
    titulo: String, lista: List<Cancion>, acciones: AccionesReproductor,
    onMantener: (Cancion) -> Unit, onVerTodo: () -> Unit
) {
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
                Column(
                    Modifier
                        .animateItem(fadeInSpec = tween(500), placementSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow))
                        .width(132.dp)
                ) {
                    // Solo el cuadrado de la portada se oprime y se ilumina; el texto no
                    Box(
                        Modifier.presionable(
                            onClick = { acciones.reproducir(lista, i) }, interaccion = toque,
                            forma = RoundedCornerShape(20.dp), onLongClick = { onMantener(c) }
                        )
                    ) {
                        Caratula(texto = c.titulo, tamano = 132.dp, esquinas = 20.dp, id = c.id, resolucionMax = 256)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(c.titulo, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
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
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun ListaCompletaInicio(
    titulo: String, lista: List<Cancion>, acciones: AccionesReproductor,
    onMantener: (Cancion) -> Unit, onAtras: () -> Unit
) {
    AtrasEnPestana(onBack = onAtras)
    LazyColumn(
        contentPadding = PaddingValues(
            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 24.dp,
            bottom = EspacioFinal, start = 16.dp, end = 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
                BotonBurbuja(icono = R.drawable.ic_back, descripcion = "Atrás", onClick = onAtras)
                Spacer(Modifier.width(14.dp))
                Text(titulo, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        itemsIndexed(lista, key = { _, c -> c.id }) { i, c ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(formaEnGrupo(i, lista.size))
                    .background(colorTarjeta())
                    .combinedClickable(onClick = { acciones.reproducir(lista, i) }, onLongClick = { onMantener(c) })
                    .padding(12.dp)
            ) {
                Caratula(texto = c.titulo, tamano = 52.dp, esquinas = 14.dp, id = c.id, resolucionMax = 144)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.titulo, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        c.artista, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(painterResource(R.drawable.ic_play), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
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
