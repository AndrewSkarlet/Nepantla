package com.project.nepantla

import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.staticCompositionLocalOf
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.shadow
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import kotlin.math.cos
import kotlin.math.sin


// ---------- Componentes compartidos ----------

@Composable
fun Caratula(
    texto: String,
    tamano: Dp,
    esquinas: Dp,
    rellenar: Boolean = false,
    forma: Shape? = null, // Si se da, reemplaza las esquinas redondeadas (p. ej. formas Expressive)
    id: Long? = null,     // Id de la canción para cargar su portada real
    resolucionMax: Int = 1024 // Tope en px: listas 144, cuadrículas 256 (scroll fluido)
) {
    val context = LocalContext.current
    // Tamaño real en pantalla (px): con él se pide la portada a la resolución justa.
    // Con `rellenar` el real solo se conoce al medir; mientras tanto se estima con
    // `tamano` (M4b) para mirar la RAM YA en la composición: si la portada está en
    // memoria se ve desde el primer fotograma, sin pasar por la inicial.
    val densidad = LocalDensity.current
    val pxEstimado = with(densidad) { tamano.roundToPx() }
    var pxMedido by remember { mutableIntStateOf(if (rellenar) 0 else pxEstimado) }
    val medido = pxMedido > 0
    val px = if (medido) pxMedido else pxEstimado
    val cubeta = if (px > 0) minOf(Caratulas.cubeta(px), Caratulas.cubeta(resolucionMax)) else 0
    // La inicial solo aparece cuando ya se buscó la portada y no hay: mientras carga se
    // ve el color liso, sin letras que parpadeen
    val version = Caratulas.version
    var intentada by remember(id, cubeta, version) {
        mutableStateOf(id == null || cubeta <= 0 || Caratulas.enMemoria(id, cubeta) != null)
    }
    val portada by produceState(
        initialValue = if (id != null && cubeta > 0) Caratulas.enMemoria(id, cubeta) else null,
        id, cubeta, medido, version
    ) {
        if (id == null || cubeta <= 0) { value = null; return@produceState }
        // Ya en RAM (esta cubeta o una mayor): se usa sin pasar por el hilo de lectura
        val enRam = Caratulas.enMemoria(id, cubeta)
        if (enRam != null) {
            value = enRam
            intentada = true
            // P0: un acierto por petición real (la estimada sin medir no cuenta)
            if (BuildConfig.DEBUG && medido) DiagnosticoPortadas.acierto(DiagnosticoPortadas.VIA_CARGAR, cubeta)
            return@produceState
        }
        // Otra canción: nunca se queda la imagen de la anterior
        value = null
        // No está: con `rellenar` se lee solo con el tamaño real (la cubeta estimada
        // puede no ser la buena y sería una lectura de más)
        if (medido) {
            value = Caratulas.cargar(context, id, cubeta)
            intentada = true
        }
    }
    val fondo = colorSinPortada(texto)
    Box(
        modifier = (if (rellenar) Modifier.fillMaxSize() else Modifier.size(tamano))
            .onSizeChanged { pxMedido = maxOf(it.width, it.height) }
            .clip(forma ?: RoundedCornerShape(esquinas))
            .background(fondo),
        contentAlignment = Alignment.Center
    ) {
        val imagen = portada
        if (imagen != null) {
            // Si ya estaba en memoria aparece de golpe; si hay que leerla, con un fundido
            val opacidad by animateFloatAsState(1f, tween(220), label = "opacidadPortada")
            Image(
                bitmap = imagen,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = opacidad }
            )
        } else if (intentada) {
            // Sin portada: la inicial sobre su color
            Text(
                inicialSinPortada(texto),
                color = Color.White,
                style = if (tamano > 80.dp) MaterialTheme.typography.displayMedium
                else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}


// true mientras se hace la PRIMERA lectura de la biblioteca (aún no hay datos): una
// lista vacía todavía no significa "no hay música". Lo provee NepantlaApp.
val LocalCargandoBiblioteca = compositionLocalOf { false }

@Composable
fun MensajeVacio() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            // Desplazable: así también se puede arrastrar para actualizar la biblioteca
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        val leyendo = LocalCargandoBiblioteca.current
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (PreferenciasVisuales.ajolote) Dibujo(if (leyendo) AJOLOTE_TRABAJA else AJOLOTE_DORMIDO, Modifier.width(144.dp))
            Text(if (leyendo) "Leyendo tu biblioteca…" else "Aún no hay música", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (!leyendo) Text(
                "No encontré música, o falta el permiso para leerla. Copia canciones a tu teléfono, o escoge una carpeta en Ajustes, Biblioteca.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
            )
        }
    }
}

// ---------- Material Expressive: formas, grupo conectado y presión ----------

// Convierte un polígono de graphics-shapes en una forma que Compose puede usar
// para recortar (clip) o como fondo de un Surface.
class FormaPoligono(private val poligono: RoundedPolygon) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val camino = poligono.toPath() // Coordenadas de 0 a 1 (polígono normalizado)
        val escala = android.graphics.Matrix().apply { setScale(size.width, size.height) }
        camino.transform(escala)
        return Outline.Generic(camino.asComposePath())
    }
}

// Formas al estilo Material 3 Expressive
val FormasExpresivas: List<Shape> by lazy {
    listOf(
        // Galleta de 9 lados
        RoundedPolygon.star(
            numVerticesPerRadius = 9,
            innerRadius = 0.8f,
            rounding = CornerRounding(0.2f)
        ),
        // Trébol de 4 hojas
        RoundedPolygon.star(
            numVerticesPerRadius = 4,
            innerRadius = 0.45f,
            rounding = CornerRounding(0.42f)
        ),
        // Flor de 8 pétalos
        RoundedPolygon.star(
            numVerticesPerRadius = 8,
            innerRadius = 0.72f,
            rounding = CornerRounding(0.16f)
        ),
        // Sol de 12 puntas suaves
        RoundedPolygon.star(
            numVerticesPerRadius = 12,
            innerRadius = 0.86f,
            rounding = CornerRounding(0.1f)
        ),
        // Pentágono redondeado
        RoundedPolygon(
            numVertices = 5,
            rounding = CornerRounding(0.3f)
        )
    ).map { FormaPoligono(it.normalized()) }
}

// Forma de las imágenes de artista en toda la app: galleta de 9 lados
val FormaArtista: Shape get() = FormasExpresivas[0]

// "Apachurrón" Expressive: al presionar, el elemento se encoge con resorte
// y regresa con un pequeño rebote. Conserva el efecto de onda (ripple).
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.presionable(
    onClick: () -> Unit,
    escalaPresion: Float = 0.94f,
    interaccion: MutableInteractionSource = remember { MutableInteractionSource() },
    forma: Shape? = null,
    onLongClick: (() -> Unit)? = null
): Modifier {
    val presionado by interaccion.collectIsPressedAsState()
    val escala by animateFloatAsState(
        targetValue = if (presionado) escalaPresion else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
        label = "escalaPresion"
    )
    return this
        // Escala y recorte en una sola capa: algunos GPU con Android 12 (como el LG G8)
        // dibujan mal cuando se combinan dos capas separadas.
        .graphicsLayer {
            scaleX = escala
            scaleY = escala
            if (forma != null) {
                shape = forma
                clip = true
            }
        }
        .combinedClickable(
            interactionSource = interaccion,
            indication = ripple(),
            onClick = onClick,
            onLongClick = onLongClick
        )
}

// Botones conectados (Expressive): el seleccionado se vuelve píldora y se ensancha;
// los demás quedan más cuadrados en los lados donde se tocan.
@Composable
fun GrupoConectado(
    opciones: List<String>,
    seleccion: Int,
    onSeleccion: (Int) -> Unit,
    modifier: Modifier = Modifier,
    // Flotante: cada píldora lleva sombra para despegarse del contenido que pasa detrás
    flotante: Boolean = false,
    // Opciones visibles que todavía no se pueden elegir
    deshabilitadas: Set<Int> = emptySet(),
    // Color de las opciones sin elegir, cuando el selector va encima de una tarjeta
    fondoSinElegir: Color? = null
) {
    val colores = MaterialTheme.colorScheme
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
    ) {
        opciones.forEachIndexed { i, texto ->
            val seleccionado = i == seleccion
            val resorte = spring<Dp>(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow)

            val izquierda by animateDpAsState(
                targetValue = esquina(if (seleccionado || i == 0) 23 else 7),
                animationSpec = resorte,
                label = "izq$i"
            )
            val derecha by animateDpAsState(
                targetValue = esquina(if (seleccionado || i == opciones.lastIndex) 23 else 7),
                animationSpec = resorte,
                label = "der$i"
            )
            val ancho by animateFloatAsState(
                targetValue = if (seleccionado) 1.3f else 1f,
                animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow),
                label = "ancho$i"
            )
            val fondo by animateColorAsState(
                if (seleccionado) colores.primary else fondoSinElegir
                    // Lo flotante pasa por encima de la lista: ahí un velo dejaría ver las letras
                    ?: if (flotante) colores.surfaceContainerHigh else sobreFondo(colores),
                label = "fondo$i"
            )
            val colorTexto by animateColorAsState(
                if (seleccionado) colores.onPrimary else colores.onSurfaceVariant,
                label = "texto$i"
            )
            val forma = RoundedCornerShape(
                topStart = izquierda.coerceAtLeast(0.dp), bottomStart = izquierda.coerceAtLeast(0.dp), // el rebote pasa de 0 con un tema sin esquinas
                topEnd = derecha.coerceAtLeast(0.dp), bottomEnd = derecha.coerceAtLeast(0.dp)
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(ancho)
                    .fillMaxHeight()
                    .then(
                        if (i in deshabilitadas) Modifier.alpha(0.45f)
                        else Modifier.presionable(onClick = { onSeleccion(i) }, escalaPresion = 0.92f, forma = forma)
                    )
                    .then(if (flotante) Modifier.shadow(6.dp, forma) else Modifier)
                    .background(fondo, forma)
            ) {
                Text(
                    texto,
                    color = colorTexto,
                    fontWeight = if (seleccionado) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    // En pantallas angostas la letra se achica: «Mes pasado» se cortaba
                    autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = androidx.compose.material3.LocalTextStyle.current.fontSize),
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
            }
        }
    }
}


// ---------- Botones e interacción ----------

// Encabezado de página con la burbuja de atrás y el título grande (Inicio › Ver todo, Audiolibros, Perfil)
@Composable
fun EncabezadoDePagina(titulo: String, onAtras: () -> Unit, modifier: Modifier = Modifier, atras: String = "Atrás", derecha: @Composable RowScope.() -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        // La flecha sola, sin burbuja (rediseño, interfaz 0.35.0). Corrida: así su dibujo queda en el margen, y no su espacio para el dedo
        Box(Modifier.offset(x = (-8).dp)) { IconoDeEncabezado(R.drawable.ic_back, atras, onClick = onAtras) }
        Text(titulo, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        derecha()
    }
}

@Composable
fun BotonBurbuja(
    @DrawableRes icono: Int,
    descripcion: String,
    flotante: Boolean = false,
    onClick: () -> Unit
) {
    FilledTonalIconButton(
        onClick = onClick,
        shape = CircleShape,
        modifier = Modifier
            .then(if (flotante) Modifier.shadow(6.dp, CircleShape) else Modifier)
            .size(44.dp)
    ) {
        // El ícono cambia con un pequeño giro de escala al alternar
        AnimatedContent(
            targetState = icono,
            transitionSpec = { (scaleIn() + fadeIn()) togetherWith (scaleOut() + fadeOut()) },
            label = "iconoBurbuja"
        ) { id ->
            Icon(painterResource(id), contentDescription = descripcion, modifier = Modifier.size(22.dp))
        }
    }
}


// Elemento tocable con "apachurrón": escala todo el elemento, pero la onda (ripple)
// solo aparece donde se use Modifier.ondaEn(...) con la misma interacción.
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.tocable(
    interaccion: MutableInteractionSource,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    escalaPresion: Float = 0.95f
): Modifier {
    val presionado by interaccion.collectIsPressedAsState()
    val escala by animateFloatAsState(
        targetValue = if (presionado) escalaPresion else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
        label = "escalaTocable"
    )
    return this
        .graphicsLayer {
            scaleX = escala
            scaleY = escala
        }
        .combinedClickable(
            interactionSource = interaccion,
            indication = null,
            onClick = onClick,
            onLongClick = onLongClick
        )
}

// Dibuja la onda del toque recortada a una forma (p. ej. solo la portada)
@Composable
fun Modifier.ondaEn(interaccion: MutableInteractionSource, forma: Shape): Modifier =
    this
        .clip(forma)
        .indication(interaccion, ripple())

// ---------- Estado del reproductor disponible en toda la interfaz ----------

// Así cualquier pantalla sabe qué canción suena sin pasarlo de función en función
val LocalEstadoReproductor = staticCompositionLocalOf<EstadoReproductor?> { null }

// ---------- Barras que "bailan" (indicador de reproducción) ----------

// Mientras suena, las barras suben y bajan; en pausa se quedan quietas
// como indicador de que esa es la canción o álbum actual.
@Composable
fun BarrasEcualizador(
    animando: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    // Pasa suave de quietas a bailando y al revés
    val activo by animateFloatAsState(if (animando) 1f else 0f, tween(300), label = "barrasActivas")
    val reloj = LocalRelojAnimacion.current
    val quietas = floatArrayOf(0.55f, 0.9f, 0.4f)

    Canvas(modifier) {
        // Cada barra oscila a su propio ritmo con el MISMO reloj compartido
        val t = reloj.value
        val moviendo = floatArrayOf(
            0.625f + 0.375f * kotlin.math.sin(t * 7.5f),
            0.65f + 0.35f * kotlin.math.sin(t * 5.6f + 1.3f),
            0.675f + 0.275f * kotlin.math.sin(t * 9.2f + 2.1f)
        )
        val ancho = size.width / 5f
        for (i in 0 until 3) {
            val proporcion = quietas[i] + (moviendo[i] - quietas[i]) * activo
            val alto = size.height * proporcion
            drawRoundRect(
                color = color,
                topLeft = Offset(i * 2f * ancho, size.height - alto),
                size = Size(ancho, alto),
                cornerRadius = CornerRadius(ancho / 2f, ancho / 2f)
            )
        }
    }
}

// ---------- Indicador de contenido explícito ----------

// true solo cuando las etiquetas del archivo dicen «explícito» (ver ContenidoExplicito)
@Composable
fun rememberExplicito(cancion: Cancion?): Boolean {
    val context = LocalContext.current
    val estado by produceState(
        initialValue = cancion?.let { ContenidoExplicito.enMemoria(it.id) },
        cancion?.id
    ) {
        value = cancion?.let { ContenidoExplicito.de(context, it) }
    }
    return estado == ContenidoExplicito.Estado.EXPLICITO
}

// Pequeña «E» junto al título (discreta: mismo color que el texto secundario)
@Composable
fun EtiquetaExplicito(color: Color = MaterialTheme.colorScheme.onSurfaceVariant, modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(start = 6.dp)
            .size(16.dp)
            .background(color.copy(alpha = 0.22f), RoundedCornerShape(4.dp))
            .semantics { contentDescription = "Contenido explícito" },
        contentAlignment = Alignment.Center
    ) {
        Text(
            "E",
            color = color,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 10.sp),
            modifier = Modifier.clearAndSetSemantics { }
        )
    }
}

// Título de una canción con la «E» cuando corresponde (el título se corta, la E no)
@Composable
fun TituloConExplicito(
    cancion: Cancion?,
    titulo: String,
    style: androidx.compose.ui.text.TextStyle,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    maxLines: Int = 1,
    colorEtiqueta: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    // Hasta cuánto se achica para que quepa entero; null: se corta con «…»
    minimo: androidx.compose.ui.unit.TextUnit? = null
) {
    val explicito = rememberExplicito(cancion)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            titulo,
            style = style,
            color = color,
            fontWeight = fontWeight,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            autoSize = minimo?.let { androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = it, maxFontSize = style.fontSize, stepSize = 1.sp) },
            modifier = Modifier.weight(1f, fill = false)
        )
        if (explicito) EtiquetaExplicito(colorEtiqueta)
    }
}
