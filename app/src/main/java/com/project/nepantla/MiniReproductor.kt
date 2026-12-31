package com.project.nepantla

import androidx.compose.animation.core.snap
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
//  · Texto: desliza a la izquierda = siguiente pista, a la derecha = anterior.
//  · Tocar la tarjeta: abre el reproductor principal.
//  · Barra ondulada: arrástrala (o tócala) para moverte en la canción.
//
// Los gestos se detectan en una caja que NO se mueve (la de afuera) y lo que se
// mueve es la tarjeta de adentro; así el dedo no "pierde" la tarjeta al arrastrar.

@Composable
fun MiniReproductor(
    estado: EstadoReproductor,
    acciones: AccionesReproductor,
    modifier: Modifier = Modifier,
    estadoDesenfoque: HazeState? = null,
    // Dentro del muelle (BarraDePestanas.kt): sin tarjeta propia, con la barra abajo y más bajo
    enMuelle: Boolean = false,
    onAgregar: () -> Unit = {},
    onAbrir: () -> Unit = {}
) {
    val titulo = estado.titulo ?: return
    // Mientras se arrastra la barra: posición elegida (0..1); null = no se arrastra
    var progresoArrastre by remember { mutableStateOf<Float?>(null) }
    var salidaAbierta by remember { mutableStateOf(false) }
    if (salidaAbierta) HojaSalidaAudio { salidaAbierta = false }

    TarjetaMini(
        clave = titulo,
        onAbrir = onAbrir,
        onCerrar = acciones.cerrar,
        onPaso = { if (it > 0) acciones.siguiente() else acciones.anterior() },
        modifier = modifier,
        estadoDesenfoque = estadoDesenfoque,
        enMuelle = enMuelle,
        barraDelTema = TemasUsuario.elegido?.mini?.barra ?: if (enMuelle) BarraMiniTema.ABAJO else BarraMiniTema.ARRIBA,
        idPortada = estado.idPortada ?: estado.idActual,
        control = { pieza -> ControlDelMini(pieza, estado, acciones, onSalida = { salidaAbierta = true }) { onAgregar() } },
        barra = {
            // ----- Barra para moverse en la canción (componente compartido) -----
            BarraProgreso(
                estado = estado,
                acciones = acciones,
                onArrastre = { progresoArrastre = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, top = if (enMuelle) 0.dp else 6.dp)
                    .height(if (enMuelle) 24.dp else 30.dp)
            )
        },
        caratula = { Caratula(titulo, tamano = ladoDelMini(), esquinas = esquinaDelMini(), id = estado.idPortada ?: estado.idActual) },
        textos = {
            val arrastre = progresoArrastre
            TextosMini(
                titulo,
                if (arrastre != null && estado.duracionMs > 0) {
                    "${textoDuracion((estado.duracionMs * arrastre).toLong())} / ${textoDuracion(estado.duracionMs)}"
                } else {
                    estado.artista ?: ""
                },
                resaltado = arrastre != null
            )
        }
    ) {
        BotonAlternarMini(
            activo = estado.reproduciendo,
            icono = if (estado.reproduciendo) R.drawable.ic_pause else R.drawable.ic_play,
            descripcion = if (estado.reproduciendo) "Pausa" else "Reproducir",
            onClick = acciones.alternar
        )
        Spacer(Modifier.width(8.dp))
        BotonSiguienteMini("Siguiente", onClick = acciones.siguiente)
    }
}

// La radio en el mismo lugar y con los mismos gestos. Sin barra ni tiempos: una emisión en vivo no tiene principio ni final.
// El texto deslizado cambia de estación.
@Composable
fun MiniReproductorRadio(ahora: RadioAhora, modifier: Modifier = Modifier, estadoDesenfoque: HazeState? = null, enMuelle: Boolean = false, onAbrir: (Estacion) -> Unit) {
    val puesta = ahora.estacion ?: return
    // Como está guardada ahora: pudo editarse
    val estacion = Radio.estaciones.find { it.id == puesta.id } ?: puesta
    val fuente = Radio.fuente
    val cambiar = { paso: Int ->
        val otra = estacionVecina(enElDial(Radio.estaciones, null), estacion, paso)
        if (otra.id != estacion.id) fuente.escuchar(otra)
    }
    MaterialTheme(colorScheme = esquemaDeEstacion(estacion)) {
        TarjetaMini(
            clave = estacion.id,
            onAbrir = { onAbrir(estacion) },
            onCerrar = fuente::detener,
            onPaso = cambiar,
            modifier = modifier,
            estadoDesenfoque = estadoDesenfoque,
            enMuelle = enMuelle,
            barra = { Spacer(Modifier.height(12.dp)) },
            caratula = {
                Box(Modifier.size(ladoDelMini()).background(estacion.color, RoundedCornerShape(esquinaDelMini())), contentAlignment = Alignment.Center) {
                    Text(estacion.letra, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                }
            },
            textos = {
                val (arriba, abajo) = ahora.textosMini(estacion)
                TextosMini(arriba, abajo, resaltado = ahora.estado == EstadoRadio.EN_VIVO)
            }
        ) {
            val activa = ahora.estado.activa
            BotonAlternarMini(
                activo = activa,
                icono = if (activa) R.drawable.ic_stop else R.drawable.ic_play,
                descripcion = if (activa) "Detener" else "Escuchar",
                onClick = { if (activa) fuente.pausar() else fuente.escuchar(estacion) }
            )
            if (Radio.estaciones.size > 1) {
                Spacer(Modifier.width(8.dp))
                BotonSiguienteMini("Estación siguiente") { cambiar(1) }
            }
        }
    }
}

@Composable
private fun TextosMini(arriba: String, abajo: String, resaltado: Boolean) {
    Text(
        text = arriba,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        fontWeight = FontWeight.SemiBold,
        style = MaterialTheme.typography.bodyLarge
    )
    Text(
        text = abajo,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodyMedium,
        color = if (resaltado) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

private fun ladoDelMini(): Dp = (TemasUsuario.elegido?.mini?.portada ?: 56).dp

// Una portada chica con la esquina de siempre se vería casi redonda
private fun esquinaDelMini(): Dp = ladoDelMini() * if (TemasUsuario.elegido?.mini?.portada != null) 0.14f else 16f / 56f

// Sobre el color de la portada, todo va del color que se lee ahí
@Composable
private fun ConTintaDe(tonos: TonosDeMezcla?, contenido: @Composable () -> Unit) {
    if (tonos == null) return contenido()
    val c = MaterialTheme.colorScheme
    MaterialTheme(c.copy(onSurface = tonos.texto, onSurfaceVariant = tonos.texto.copy(alpha = 0.78f), primary = tonos.texto, onPrimary = tonos.caja)) {
        CompositionLocalProvider(LocalContentColor provides tonos.texto, content = contenido)
    }
}

// Los botones que un tema puede poner en el mini
@Composable
private fun ControlDelMini(pieza: PiezaMini, estado: EstadoReproductor, acciones: AccionesReproductor, onSalida: () -> Unit, onAgregar: () -> Unit) {
    val sueltos = TemasUsuario.elegido?.mini?.botones == ControlesTema.SUELTOS
    when (pieza) {
        PiezaMini.REPRODUCIR -> Box(Modifier.padding(horizontal = if (sueltos) 0.dp else 4.dp)) {
            BotonAlternarMini(estado.reproduciendo, if (estado.reproduciendo) R.drawable.ic_pause else R.drawable.ic_play, if (estado.reproduciendo) "Pausa" else "Reproducir", acciones.alternar)
        }
        PiezaMini.SIGUIENTE -> BotonSiguienteMini("Siguiente", onClick = acciones.siguiente)
        PiezaMini.ANTERIOR -> BotonSiguienteMini("Anterior", R.drawable.ic_previous, acciones.anterior)
        PiezaMini.SALIDA -> IconButton(onSalida, Modifier.size(44.dp)) { Icon(painterResource(R.drawable.ic_speaker), "Salida de audio", Modifier.size(24.dp)) }
        PiezaMini.FAVORITA -> {
            val colecciones = Colecciones.de(LocalContext.current)
            val id = estado.idActual ?: return
            val es = colecciones.esFavorito(id)
            IconButton({ colecciones.alternarFavorito(id) }, Modifier.size(44.dp)) {
                Icon(
                    painterResource(if (es) R.drawable.ic_favorite else R.drawable.ic_favorite_border), if (es) "Quitar de favoritas" else "Agregar a favoritas", Modifier.size(24.dp),
                    tint = if (es) MaterialTheme.colorScheme.primary else LocalContentColor.current
                )
            }
        }
        PiezaMini.AGREGAR -> IconButton(onAgregar, Modifier.size(44.dp)) { Icon(painterResource(R.drawable.ic_playlist_add), "Agregar a una lista", Modifier.size(24.dp)) }
        // Los pone la tarjeta
        PiezaMini.PORTADA, PiezaMini.TEXTOS, PiezaMini.ESPACIO -> Unit
    }
}

// Más ancho y menos redondo cuando está detenido
@Composable
private fun BotonAlternarMini(activo: Boolean, @DrawableRes icono: Int, descripcion: String, onClick: () -> Unit) {
    if (TemasUsuario.elegido?.mini?.botones == ControlesTema.SUELTOS) {
        IconButton(onClick, Modifier.size(48.dp)) { Icon(painterResource(icono), descripcion, Modifier.size(32.dp)) }
        return
    }
    val ancho by animateDpAsState(
        targetValue = if (activo) 52.dp else 70.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "anchoPlayPausa"
    )
    val esquina by animateDpAsState(
        targetValue = if (activo) 26.dp else 16.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "esquinaPlayPausa"
    )
    FilledIconButton(
        onClick = onClick,
        shape = RoundedCornerShape(esquina),
        modifier = Modifier
            .width(ancho)
            .height(52.dp)
    ) {
        Icon(painterResource(icono), contentDescription = descripcion, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun BotonSiguienteMini(descripcion: String, @DrawableRes icono: Int = R.drawable.ic_next, onClick: () -> Unit) {
    if (TemasUsuario.elegido?.mini?.botones == ControlesTema.SUELTOS) {
        IconButton(onClick, Modifier.size(48.dp)) { Icon(painterResource(icono), descripcion, Modifier.size(28.dp)) }
        return
    }
    FilledTonalIconButton(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.size(52.dp)
    ) {
        Icon(painterResource(icono), contentDescription = descripcion, modifier = Modifier.size(24.dp))
    }
}

// La tarjeta con sus gestos, para la música y para la radio. `clave`: al cambiar, la tarjeta vuelve a su lugar. `onPaso`: 1 =
// siguiente, -1 = anterior
@Composable
private fun TarjetaMini(
    clave: Any,
    onAbrir: () -> Unit,
    onCerrar: () -> Unit,
    onPaso: (Int) -> Unit,
    modifier: Modifier,
    estadoDesenfoque: HazeState?,
    barra: @Composable () -> Unit,
    caratula: @Composable () -> Unit,
    textos: @Composable () -> Unit,
    enMuelle: Boolean = false,
    // La radio no tiene barra: siempre como viene
    barraDelTema: BarraMiniTema = BarraMiniTema.ARRIBA,
    idPortada: Long? = null,
    // Las piezas que escribió el tema. La radio no las usa: sus botones son otros
    control: (@Composable (PiezaMini) -> Unit)? = null,
    controles: @Composable RowScope.() -> Unit
) {
    val delTema = TemasUsuario.elegido?.mini ?: MiniTema()
    val pegado = delTema.estilo == EstiloMiniTema.PEGADO
    val onAbrirActual by rememberUpdatedState(onAbrir)
    val onCerrarActual by rememberUpdatedState(onCerrar)
    val onPasoActual by rememberUpdatedState(onPaso)
    val scope = rememberCoroutineScope()
    val desplazamiento = remember { Animatable(0f) } // Tarjeta completa (cerrar)
    val arrastreTexto = remember { Animatable(0f) }  // Solo el texto (cambiar pista)
    var ancho by remember { mutableIntStateOf(1) }
    var coordsRaiz by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var coordsCaratula by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var coordsTexto by remember { mutableStateOf<LayoutCoordinates?>(null) }

    LaunchedEffect(clave) {
        desplazamiento.snapTo(0f)
        arrastreTexto.snapTo(0f)
    }

    Box(
        modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .padding(horizontal = if (pegado || enMuelle) 0.dp else 12.dp, vertical = if (pegado || enMuelle) 0.dp else 8.dp)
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
                                onCerrarActual()
                            } else {
                                desplazamiento.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium))
                            }
                        } else {
                            // Izquierda = siguiente, derecha = anterior
                            when {
                                total < -umbralTexto || velocidad < -1500f -> onPasoActual(1)
                                total > umbralTexto || velocidad > 1500f -> onPasoActual(-1)
                            }
                            arrastreTexto.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow))
                        }
                    }
                }
            }
    ) {
        Surface(
            color = Color.Transparent,
            // En el muelle, la sombra y el vidrio son del muelle
            shadowElevation = if (enMuelle) 0.dp else 12.dp,
            shape = RoundedCornerShape((delTema.esquinas ?: if (pegado) 0 else 28).dp),
            modifier = Modifier
                .pointerInput(Unit) { detectTapGestures { onAbrirActual() } }
                .graphicsLayer {
                val fraccion = (kotlin.math.abs(desplazamiento.value) / ancho).coerceIn(0f, 1f)
                translationX = desplazamiento.value
                rotationZ = desplazamiento.value / ancho * 4f
                alpha = 1f - fraccion * 0.85f
            }
        ) {
            Box {
                val fondo = delTema.fondo.takeIf { !enMuelle } ?: FondoMiniTema.VIDRIO
                val tonos = if (fondo == FondoMiniTema.PORTADA && idPortada != null) rememberTonos(idPortada, siempreLosSuyos = true) else null
                when {
                    enMuelle -> Unit
                    tonos != null -> Box(Modifier.matchParentSize().background(animateColorAsState(tonos.caja, tween(450), label = "fondoDelMini").value))
                    fondo == FondoMiniTema.LISO -> Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.surfaceContainerHigh))
                    else -> VidrioEsmerilado(estadoDesenfoque, Modifier.matchParentSize())
                }
                ConTintaDe(tonos) {
                val compacto = delTema.portada != null
                val lado = if (compacto) 8.dp else 14.dp
                Column {
                    if (barraDelTema == BarraMiniTema.ARRIBA) barra() else Spacer(Modifier.height(if (compacto) 6.dp else if (barraDelTema == BarraMiniTema.ABAJO) 8.dp else 12.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = lado, end = lado, top = 2.dp, bottom = if (barraDelTema == BarraMiniTema.ABAJO) 0.dp else lado)
                    ) {
                        val orden = delTema.piezas?.takeIf { control != null } ?: listOf(PiezaMini.PORTADA, PiezaMini.TEXTOS)
                        for (pieza in orden) key(pieza) { when (pieza) {
                            PiezaMini.PORTADA -> Box(Modifier.onGloballyPositioned { coordsCaratula = it }) { caratula() }
                            PiezaMini.TEXTOS -> Column(
                                verticalArrangement = Arrangement.spacedBy(if (compacto) 0.dp else 2.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .onGloballyPositioned { coordsTexto = it }
                                    .padding(horizontal = 12.dp)
                                    .graphicsLayer {
                                        translationX = arrastreTexto.value
                                        alpha = 1f - (kotlin.math.abs(arrastreTexto.value) / 220.dp.toPx()).coerceIn(0f, 0.7f)
                                    }
                            ) { textos() }
                            PiezaMini.ESPACIO -> Spacer(Modifier.weight(1f))
                            else -> control?.invoke(pieza)
                        } }
                        if (delTema.piezas == null || control == null) controles()
                    }
                    if (barraDelTema == BarraMiniTema.ABAJO) barra()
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
    val base = if (oscuro && PreferenciasVisuales.amoled) lerp(Color.Black, colores.primary, 0.05f)
    else fondoDeTema(oscuro)?.let { lerp(it, colores.primary, 0.08f) } ?: if (oscuro) lerp(Color(0xFF121215), colores.primary, 0.10f)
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

// ---------- Barra ondulada (un solo componente para todo) ----------
//
// [ tramo avanzado ondulado ]  hueco  |  hueco  [ tramo restante en sombra ]
//
// Se usa en el mini reproductor, en el reproductor principal y, sin onda
// (animar = false), como barra de volumen. Termina limpia: sin punto al final.
@Composable
fun BarraOndulada(
    progreso: Float,
    animar: Boolean,
    colorActivo: Color,
    colorFondo: Color,
    modifier: Modifier = Modifier,
    suavizar: Boolean = true,     // false mientras se arrastra: sigue al dedo sin retraso
    grosor: Dp = 2.8.dp,
    amplitudMax: Dp = 2.8.dp,
    longitudOnda: Dp = 34.dp,
    indicador: IndicadorTema = IndicadorTema.RAYA
) {
    // Fase de la onda: del reloj compartido (no corre en pausa, solo redibuja)
    val reloj = LocalRelojAnimacion.current

    val factorAmplitud by animateFloatAsState(
        targetValue = if (animar) 1f else 0f,
        animationSpec = tween(durationMillis = 300),
        label = "amplitudOnda"
    )

    val progresoSuave by animateFloatAsState(
        targetValue = progreso.coerceIn(0f, 1f),
        animationSpec = if (suavizar) tween(durationMillis = 250, easing = LinearEasing) else snap(),
        label = "progresoSuave"
    )

    Canvas(modifier = modifier) {
        val fase = (reloj.value / 1.1f * 2f * Math.PI.toFloat()) % (2f * Math.PI.toFloat())
        val ancho = size.width
        val alto = size.height
        val centroY = alto / 2f

        val onda = longitudOnda.toPx()
        val amplitud = amplitudMax.toPx() * factorAmplitud
        val trazo = grosor.toPx()
        val trazoIndicador = trazo * 1.4f
        // Sin la raya, los dos tramos se tocan
        val hueco = if (indicador == IndicadorTema.RAYA) 5.dp.toPx() else 0f
        val zonaSuavizado = 14.dp.toPx()

        val inicioX = trazo / 2f
        val finX = (ancho - trazo / 2f).coerceAtLeast(inicioX)
        val indicadorX = inicioX + (finX - inicioX) * progresoSuave

        fun restante() {
            val inicioRestante = indicadorX + hueco
            if (finX - inicioRestante > 0.5f) {
                drawLine(
                    color = colorFondo,
                    start = Offset(inicioRestante, centroY),
                    end = Offset(finX, centroY),
                    strokeWidth = trazo,
                    cap = StrokeCap.Round
                )
            }
        }
        // Debajo del avanzado, para que su punta redonda no lo aclare
        if (indicador != IndicadorTema.RAYA) restante()

        // ----- Tramo avanzado (ondulado) -----
        val finAvance = indicadorX - hueco
        val distanciaAvance = finAvance - inicioX
        if (distanciaAvance > 0.5f) {
            val path = Path()
            path.moveTo(inicioX, centroY)
            val taper = minOf(zonaSuavizado, distanciaAvance * 0.45f)
            val paso = 1.5f
            var x = inicioX + paso
            while (x < finAvance) {
                val distInicio = x - inicioX
                val distFin = finAvance - x
                val tInicio = if (taper > 0f) (distInicio / taper).coerceIn(0f, 1f) else 1f
                val tFin = if (taper > 0f) (distFin / taper).coerceIn(0f, 1f) else 1f
                val envolvente = (tInicio * tInicio * (3f - 2f * tInicio)) * (tFin * tFin * (3f - 2f * tFin))
                val angulo = (distInicio / onda) * 2f * Math.PI.toFloat() - fase
                path.lineTo(x, centroY + (amplitud * envolvente) * sin(angulo))
                x += paso
            }
            path.lineTo(finAvance, centroY)
            drawPath(path, color = colorActivo, style = Stroke(width = trazo, cap = StrokeCap.Round))
        }

        if (indicador == IndicadorTema.PUNTO) drawCircle(colorActivo, (trazo * 1.25f).coerceAtLeast(5.dp.toPx()).coerceAtMost(alto / 2f), Offset(indicadorX, centroY))
        if (indicador != IndicadorTema.RAYA) return@Canvas

        // ----- Indicador vertical | -----
        val medioAlto = ((alto - trazoIndicador) / 2f).coerceAtLeast(trazo)
        drawLine(
            color = colorActivo,
            start = Offset(indicadorX, centroY - medioAlto),
            end = Offset(indicadorX, centroY + medioAlto),
            strokeWidth = trazoIndicador,
            cap = StrokeCap.Round
        )

        // ----- Tramo restante (sombra translúcida, termina redondeado) -----
        restante()
    }
}

// Cómo dibuja el tema puesto las barras de avance y de volumen
@Composable
internal fun tintaDelTema(t: TintaTema?): Color = if (t == TintaTema.TEXTO) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary

internal fun grosorDelTema(normal: Dp, chica: Boolean): Dp = TemasUsuario.elegido?.reproductor?.grosor?.dp?.let { if (chica) minOf(it, 6.dp) else it } ?: normal

// Barra de progreso interactiva (tocar o arrastrar para moverse en la canción).
// La comparten el mini reproductor y el reproductor principal.
@Composable
fun BarraProgreso(
    estado: EstadoReproductor,
    acciones: AccionesReproductor,
    modifier: Modifier = Modifier,
    altoBarra: Dp = 10.dp,
    altoArrastrando: Dp = 14.dp,
    grosor: Dp = 2.8.dp,
    amplitud: Dp = 2.8.dp,
    onArrastre: (Float?) -> Unit = {}
) {
    val accionesActual by rememberUpdatedState(acciones)
    val onArrastreActual by rememberUpdatedState(onArrastre)
    var arrastre by remember { mutableStateOf<Float?>(null) }
    fun fijar(valor: Float?) {
        arrastre = valor
        onArrastreActual(valor)
    }
    val delTema = TemasUsuario.elegido?.reproductor
    val chica = altoBarra < 20.dp
    // En la chica del mini, el punto estorbaría más de lo que ayuda
    val indicador = (delTema?.indicador ?: IndicadorTema.RAYA).let { if (chica && it == IndicadorTema.PUNTO) IndicadorTema.NINGUNO else it }
    val trazo = grosorDelTema(grosor, chica)
    Box(
        modifier
            .pointerInput(Unit) {
                detectTapGestures { o -> accionesActual.buscar((o.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> fijar((o.x / size.width).coerceIn(0f, 1f)) },
                    onHorizontalDrag = { cambio, _ ->
                        cambio.consume()
                        fijar((cambio.position.x / size.width).coerceIn(0f, 1f))
                    },
                    onDragEnd = {
                        arrastre?.let { accionesActual.buscar(it) }
                        fijar(null)
                    },
                    onDragCancel = { fijar(null) }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        BarraOndulada(
            progreso = arrastre ?: estado.progreso,
            animar = estado.reproduciendo && arrastre == null,
            suavizar = arrastre == null,
            colorActivo = tintaDelTema(delTema?.colorBarra),
            colorFondo = colorTramoRestante(),
            // Sin indicador, lo que dice que la agarraste es que engorda
            grosor = if (arrastre != null && indicador == IndicadorTema.NINGUNO) trazo * 1.4f else trazo,
            amplitudMax = if (delTema?.barra == BarraTema.LINEA) 0.dp else amplitud,
            indicador = indicador,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
                .height(if (arrastre != null) altoArrastrando else altoBarra)
        )
    }
}
