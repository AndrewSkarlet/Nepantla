package com.project.nepantla

import android.os.Build
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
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
// Y sin ellos
internal val VU_SOLO = 36.dp

private const val CONTROLES_VISIBLES_MS = 4_000L
private const val AVISO_MS = 3_500L
private const val SEGUNDO_ATRAS_MS = 2_500L
private const val PARA_SALIR = "Para salir, presiona atrás dos veces"
// Un texto blanco sobre cualquier imagen
internal val SOMBRA_DE_TEXTO = Shadow(Color.Black.copy(alpha = 0.85f), blurRadius = 18f)

@Composable
fun PantallaVisualizador(estado: EstadoReproductor, acciones: AccionesReproductor, cancion: Cancion?, onCerrar: () -> Unit) {
    val cuales = Extensiones.visualizadores
    if (cuales.isEmpty()) return
    // Atrás dos veces: con una sola es fácil salir sin querer al esconder las barras de Android
    var ultimoAtras by remember { mutableLongStateOf(-SEGUNDO_ATRAS_MS) }
    var avisos by remember { mutableIntStateOf(0) }
    var aviso by remember {
        mutableStateOf<String?>(if (estado.enOtroTelefono) "La música suena en el otro teléfono: aquí no se mueve.\n$PARA_SALIR" else PARA_SALIR)
    }
    // Se quita solo: que quede nada más la imagen
    LaunchedEffect(avisos) { delay(AVISO_MS); aviso = null }
    fun atras() {
        val ahora = SystemClock.elapsedRealtime()
        if (ahora - ultimoAtras < SEGUNDO_ATRAS_MS) return onCerrar()
        ultimoAtras = ahora
        aviso = "Presiona atrás otra vez para salir"
        avisos++
    }
    Dialog(onDismissRequest = { atras() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        PantallaLimpiaYEncendida()
        val musica = rememberMusicaVisible(estado)
        // Aquí y no en la barra: la barra se esconde sola, y con ella se perdía la imagen escogida
        val elegirImagen = rememberSelectorDeImagen()
        val context = LocalContext.current
        var opciones by remember { mutableStateOf(false) }
        val paginas = rememberPagerState(cuales.indexOf(AjustesVisual.elegido).coerceAtLeast(0)) { cuales.size }
        LaunchedEffect(paginas.settledPage) { cuales.getOrNull(paginas.settledPage)?.let(AjustesVisual::elegir) }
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
                    Visualizador.IMAGEN -> VisualizadorImagen(musica, estado.idActual, if (controles) ESPACIO_CONTROLES else VU_SOLO) {
                        if (AjustesVisual.letra && aviso == null) LetraConRitmo(cancion, estado, musica)
                    }
                    Visualizador.AGUJERO -> VisualizadorAgujero(musica)
                    Visualizador.BANDAS -> VisualizadorBandas(musica)
                }
            }
            AnimatedVisibility(controles, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
                val actual = cuales[paginas.currentPage.coerceAtMost(cuales.lastIndex)]
                BarraDeArriba(actual, onCerrar, onImagen = { toques++; elegirImagen() }, onOpciones = { toques++; opciones = true })
            }
            AnimatedVisibility(controles, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
                Controles(estado, acciones, cuales.size, paginas.currentPage) { toques++ }
            }
            var ultimoAviso by remember { mutableStateOf("") }
            aviso?.let { ultimoAviso = it }
            AnimatedVisibility(aviso != null, enter = fadeIn(), exit = fadeOut(tween(700)), modifier = Modifier.align(Alignment.Center).padding(40.dp)) {
                Text(ultimoAviso, color = Color.White, style = MaterialTheme.typography.titleMedium.copy(shadow = SOMBRA_DE_TEXTO), textAlign = TextAlign.Center)
            }
        }
        if (opciones) {
            val actual = cuales[paginas.currentPage.coerceAtMost(cuales.lastIndex)]
            HojaConTitulo(actual.titulo, onCerrar = { opciones = false }) {
                GrupoDeFilas(lados = 0.dp) {
                    if (actual == Visualizador.IMAGEN) opcionesDeImagen(context, elegirImagen)
                    opcionesDeTodos()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BarraDeArriba(actual: Visualizador, onCerrar: () -> Unit, onImagen: () -> Unit, onOpciones: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent)))
            // Con las barras escondidas, su espacio vale 0: los botones quedaban a la altura de la cámara y de las esquinas
            .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val imagen = actual == Visualizador.IMAGEN
        IconButton(onCerrar) { Icon(painterResource(R.drawable.ic_close), "Cerrar el visualizador", tint = Color.White) }
        // Del otro lado puede haber dos botones: sin este hueco el título quedaría corrido
        if (imagen) Spacer(Modifier.size(48.dp))
        Text(actual.titulo, color = Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        if (imagen) IconButton(onImagen) { Icon(painterResource(R.drawable.ic_image), "Escoger la imagen", tint = Color.White) }
        IconButton(onOpciones) { Icon(painterResource(R.drawable.ic_tune), "Opciones del visualizador", tint = Color.White) }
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
        // También debajo de la cámara. Desde Android 15 ya es así; antes quedaba una franja negra
        if (Build.VERSION.SDK_INT >= 28) ventana?.attributes = ventana.attributes.apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        onDispose { vista.keepScreenOn = false }
    }
    // Al volver de las fotos o de cerrar la hoja de opciones, Android las deja puestas: se esconden cada vez que esta ventana vuelve a estar al frente
    val alFrente = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(vista, alFrente) {
        val ventana = generateSequence(vista.parent) { it.parent }.filterIsInstance<DialogWindowProvider>().firstOrNull()?.window
        if (alFrente && ventana != null) WindowCompat.getInsetsController(ventana, vista).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

// Mide mientras se ve: con la app detrás o la pantalla apagada, Core no analiza nada
@Composable
internal fun rememberMusicaVisible(estado: EstadoReproductor): MusicaVisible {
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
            val retardo = Retardo()
            MotorNepantla.visual(true)
            try {
                var antes = withFrameNanos { it }
                while (true) withFrameNanos { ahora ->
                    val n = if (MotorNepantla.cuadroVisual(numeros)) numeros else null
                    val segundos = (ahora - antes) / 1e9f
                    musica.avanzar(retardo.pasar(n, segundos, AjustesVisual.retrasoMs / 1000f), segundos, sabido?.let { it * AjustesAudio.tempo.velocidad }, AjustesVisual.fuente)
                    antes = ahora
                }
            } finally { MotorNepantla.visual(false) }
        }
    }
    return musica
}
