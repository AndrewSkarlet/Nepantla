package com.project.nepantla

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// ---------- El visualizador, a pantalla completa ----------
//
// Se abre desde los tres puntos del reproductor. Tocar enseña o esconde los controles; deslizar cambia de visualizador.

// Lo que ocupan los controles de abajo: lo que un visualizador ponga ahí va encima de ellos
internal val ESPACIO_CONTROLES = 176.dp

private const val CONTROLES_VISIBLES_MS = 4_000L

@Composable
fun PantallaVisualizador(estado: EstadoReproductor, acciones: AccionesReproductor, onCerrar: () -> Unit) {
    val cuales = Extensiones.visualizadores
    if (cuales.isEmpty()) return
    Dialog(onDismissRequest = onCerrar, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        PantallaLimpiaYEncendida()
        val musica = rememberMusicaVisible(estado)
        val paginas = rememberPagerState { cuales.size }
        var controles by remember { mutableStateOf(true) }
        // Cada toque en un control vuelve a contar
        var toques by remember { mutableIntStateOf(0) }
        LaunchedEffect(controles, toques, estado.reproduciendo) {
            // En pausa se quedan: es lo que se busca al volver
            if (controles && estado.reproduciendo) { delay(CONTROLES_VISIBLES_MS); controles = false }
        }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(
                paginas, key = { cuales[it].clave },
                modifier = Modifier.fillMaxSize().clickable(
                    remember { MutableInteractionSource() }, indication = null, onClickLabel = if (controles) "Esconder los controles" else "Ver los controles"
                ) { controles = !controles }
            ) { i ->
                when (cuales[i]) {
                    Visualizador.IMAGEN -> VisualizadorImagen(musica, estado.idPortada ?: estado.idActual)
                    Visualizador.AGUJERO -> VisualizadorAgujero(musica)
                    Visualizador.BANDAS -> VisualizadorBandas(musica)
                }
            }
            AnimatedVisibility(controles, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
                val actual = cuales[paginas.currentPage.coerceAtMost(cuales.lastIndex)]
                BarraDeArriba(actual, onCerrar, onToque = { toques++ })
            }
            AnimatedVisibility(controles, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
                Controles(estado, acciones, cuales.size, paginas.currentPage) { toques++ }
            }
            // Se controla otro teléfono: la música no pasa por este
            if (estado.volumenRemoto != null) Text(
                "La música suena en el otro teléfono: aquí no hay nada que medir.",
                color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(40.dp)
            )
        }
    }
}

@Composable
private fun BarraDeArriba(actual: Visualizador, onCerrar: () -> Unit, onToque: () -> Unit) {
    val elegirImagen = rememberSelectorDeImagen()
    Row(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent))).statusBarsPadding().padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onCerrar) { Icon(painterResource(R.drawable.ic_close), "Cerrar el visualizador", tint = Color.White) }
        Text(actual.titulo, color = Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        // Del otro lado hay un botón: sin este hueco el título quedaría corrido
        if (actual == Visualizador.IMAGEN) IconButton({ onToque(); elegirImagen() }) { Icon(painterResource(R.drawable.ic_image), "Escoger la imagen", tint = Color.White) }
        else Box(Modifier.size(48.dp))
    }
}

@Composable
private fun Controles(estado: EstadoReproductor, acciones: AccionesReproductor, paginas: Int, pagina: Int, onToque: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(estado.titulo ?: "", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(estado.artista ?: "", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            BotonVisual(R.drawable.ic_previous, "Anterior", 32) { onToque(); acciones.anterior() }
            BotonVisual(if (estado.reproduciendo) R.drawable.ic_pause else R.drawable.ic_play, if (estado.reproduciendo) "Pausa" else "Reproducir", 44) { onToque(); acciones.alternar() }
            BotonVisual(R.drawable.ic_next, "Siguiente", 32) { onToque(); acciones.siguiente() }
        }
        if (paginas > 1) Text("${pagina + 1} de $paginas · desliza para cambiar", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun BotonVisual(icono: Int, descripcion: String, lado: Int, onClick: () -> Unit) =
    IconButton(onClick, Modifier.size(64.dp)) { Icon(painterResource(icono), descripcion, tint = Color.White, modifier = Modifier.size(lado.dp)) }

// Sin barras de Android, y sin que se apague la pantalla mientras está abierto
@Composable
private fun PantallaLimpiaYEncendida() {
    val vista = LocalView.current
    DisposableEffect(vista) {
        vista.keepScreenOn = true
        val ventana = generateSequence(vista.parent) { it.parent }.filterIsInstance<DialogWindowProvider>().firstOrNull()?.window
        ventana?.setDimAmount(0f)
        ventana?.let {
            WindowCompat.getInsetsController(it, vista).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { vista.keepScreenOn = false }
    }
}

// Mide mientras se ve: con la app detrás o la pantalla apagada, Core no analiza nada
@Composable
private fun rememberMusicaVisible(estado: EstadoReproductor): MusicaVisible {
    val context = LocalContext.current
    val musica = remember { MusicaVisible() }
    val id = estado.idActual
    val bpm by produceState<Float?>(null, id) {
        // Mientras se lee, el de la canción anterior no sirve
        value = null
        value = id?.let { withContext(Dispatchers.IO) { runCatching { perfilMusicalDe(context, it).bpm?.valor?.toFloat() }.getOrNull() } }
    }
    val sabido by rememberUpdatedState(bpm)
    val ciclo = LocalLifecycleOwner.current
    LaunchedEffect(ciclo) {
        ciclo.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val numeros = FloatArray(NUMEROS_VISUALES)
            MotorNepantla.visual(true)
            try {
                var antes = withFrameNanos { it }
                while (true) withFrameNanos { ahora ->
                    val n = if (MotorNepantla.cuadroVisual(numeros)) numeros else null
                    musica.avanzar(n, (ahora - antes) / 1e9f, sabido?.let { it * AjustesAudio.tempo.velocidad })
                    antes = ahora
                }
            } finally { MotorNepantla.visual(false) }
        }
    }
    return musica
}
