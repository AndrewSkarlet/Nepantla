package com.project.nepantla

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// ---------- Los dibujos de los visualizadores ----------
//
// Todos leen `musica.cuadro` solo al dibujar: en cada cuadro se vuelve a pintar, sin recomponer nada.

// ---------- 1 · Tu imagen, con un VU por canal ----------

private const val COLUMNAS = 4
private const val RENGLONES = BANDAS_VISUALES / COLUMNAS

// Qué banda le da color a cada parte. Revueltas: en orden, los graves quedarían todos en una orilla
internal val BANDA_DE_CADA_PARTE: IntArray = IntArray(BANDAS_VISUALES) { (it * 7 + 3) % BANDAS_VISUALES }

// `espacioAbajo`: lo que ocupan los controles. `encima`: lo que va sobre la imagen, arriba de los VU (la letra)
@Composable
internal fun VisualizadorImagen(musica: MusicaVisible, idCancion: Long?, espacioAbajo: Dp, encima: @Composable () -> Unit) {
    val context = LocalContext.current
    // La que se escogió; sin ella, la portada de la canción que suena
    val imagen by produceState<ImageBitmap?>(null, ImagenVisual.version, idCancion, Caratulas.version) {
        value = withContext(Dispatchers.IO) { ImagenVisual.leer(context)?.asImageBitmap() } ?: idCancion?.let { Caratulas.cargarGrande(context, it) ?: Caratulas.cargar(context, it, 1024) }
    }
    val esquema = MaterialTheme.colorScheme
    // Una canción sin portada: los colores de la app
    val sinPortada = remember(esquema.primary, esquema.tertiary) { Brush.linearGradient(listOf(lerp(Color.Black, esquema.primary, 0.55f), Color.Black, lerp(Color.Black, esquema.tertiary, 0.45f))) }
    // Sin controles, los VU bajan
    val abajo by animateDpAsState(espacioAbajo, tween(450), label = "lugarDelVu")
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Crossfade(imagen, animationSpec = tween(700), label = "imagen") { i -> if (i != null) ImagenConRitmo(i, musica) else Box(Modifier.fillMaxSize().background(sinPortada)) }
        // Oscuro abajo: los VU y los controles se leen con cualquier imagen
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.75f))))
        if (AjustesVisual.particulas != TipoParticula.NINGUNA) CapaDeParticulas(musica, AjustesVisual.particulas)
        Column(Modifier.fillMaxSize().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, top = 96.dp, bottom = abajo), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = BiasAlignment(0f, 0.3f)) { encima() }
            if (AjustesVisual.vu) Row(Modifier.widthIn(max = 208.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                VuDeAguja("L", musica, 0, Modifier.weight(1f))
                VuDeAguja("R", musica, 1, Modifier.weight(1f))
            }
        }
    }
}

// ----- La letra, una línea a la vez -----

private val ENTRA_LINEA = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
// La línea empieza a entrar antes de cantarse, para que se lea a tiempo
private const val ADELANTO_LETRA_MS = 180L

@Composable
internal fun LetraConRitmo(cancion: Cancion?, estado: EstadoReproductor, musica: MusicaVisible) {
    val context = LocalContext.current
    val encontrada by produceState<Letra?>(null, cancion?.id) {
        value = null
        value = cancion?.let { letraRecordada(it.id) ?: buscarLetra(context, it) }?.takeIf { it.sincronizada }
    }
    val letra = encontrada ?: return
    val reloj = remember(letra) { RelojDeVideo() }
    var linea by remember(letra) { mutableIntStateOf(-1) }
    val posicion = remember(letra) { mutableLongStateOf(0L) }
    LaunchedEffect(letra) {
        launch {
            snapshotFlow { Triple(estado.progreso, estado.reproduciendo, estado.velocidad) }.collect { (progreso, sonando, velocidad) ->
                reloj.fijar(tiempoTranscurrido(estado.duracionMs, progreso, estado.posicionMs), velocidad, sonando, SystemClock.elapsedRealtimeNanos())
            }
        }
        while (true) withFrameNanos {
            posicion.longValue = reloj.posicionUs(SystemClock.elapsedRealtimeNanos()) / 1000
            linea = lineaALaVista(letra.lineas, posicion.longValue + ADELANTO_LETRA_MS)
        }
    }
    AnimatedContent(
        linea,
        // Late apenas con la música
        modifier = Modifier.padding(horizontal = 4.dp).graphicsLayer { musica.cuadro; val e = 1f + 0.035f * musica.empuje; scaleX = e; scaleY = e },
        transitionSpec = {
            (fadeIn(tween(380)) + slideInVertically(tween(620, easing = ENTRA_LINEA)) { it * 3 / 4 } + scaleIn(tween(620, easing = ENTRA_LINEA), initialScale = 0.82f)) togetherWith
                (fadeOut(tween(260)) + slideOutVertically(tween(380)) { -it / 2 } + scaleOut(tween(380), targetScale = 1.06f)) using SizeTransform(clip = false)
        },
        contentAlignment = Alignment.Center, label = "letraVisual"
    ) { i ->
        val l = letra.lineas.getOrNull(i)
        val estilo = MaterialTheme.typography.headlineMedium.copy(color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, shadow = SOMBRA_DE_TEXTO)
        if (l != null) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // Con tiempos por palabra se van encendiendo. Solo entonces se lee la posición en cada cuadro
            if (l.palabras.isNotEmpty()) Text(cantado(l.palabras, posicion.longValue, Color.White), style = estilo)
            else if (l.texto.isNotBlank()) Text(l.texto, style = estilo)
            if (l.coros.isNotEmpty()) Text(cantado(l.coros, posicion.longValue, Color.White), style = estilo.copy(fontSize = MaterialTheme.typography.titleMedium.fontSize))
        }
    }
}

// ----- Las partículas -----

// Un punto que se desvanece hacia la orilla: el fuego y la nieve son esto mismo, de otro tamaño y color
private fun puntoSuave(lado: Int = 48): ImageBitmap {
    val pixeles = IntArray(lado * lado) { i ->
        val dx = (i % lado + 0.5f) / lado * 2 - 1
        val dy = (i / lado + 0.5f) / lado * 2 - 1
        val a = (1f - sqrt(dx * dx + dy * dy)).coerceIn(0f, 1f)
        ((a * a * 255).roundToInt() shl 24) or 0xFFFFFF
    }
    return Bitmap.createBitmap(pixeles, lado, lado, Bitmap.Config.ARGB_8888).asImageBitmap()
}

// Un copo de seis brazos, para los que caen cerca
private fun copo(lado: Int = 64): ImageBitmap {
    val b = Bitmap.createBitmap(lado, lado, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(b)
    val pluma = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; strokeWidth = lado * 0.055f; strokeCap = android.graphics.Paint.Cap.ROUND }
    val m = lado / 2f
    repeat(6) {
        c.drawLine(m, m, m, lado * 0.06f, pluma)
        for (s in listOf(-1, 1)) { c.drawLine(m, m - lado * 0.24f, m + s * lado * 0.12f, m - lado * 0.36f, pluma); c.drawLine(m, m - lado * 0.13f, m + s * lado * 0.08f, m - lado * 0.21f, pluma) }
        c.rotate(60f, m, m)
    }
    return b.asImageBitmap()
}

// Del nacimiento al final
private val COLORES_FUEGO = listOf(Color(0xFFFFE9A8), Color(0xFFFFC24A), Color(0xFFFF8A1E), Color(0xFFF2550F), Color(0xFFC22A08), Color(0xFF6E1606))

@Composable
private fun CapaDeParticulas(musica: MusicaVisible, elegido: TipoParticula) {
    // Donde se pueden dibujar llamas, el fuego son llamas y unas chispas; donde no, manchones de luz
    val conLlamas = elegido == TipoParticula.FUEGO && Llamas(musica)
    val tipo = if (conLlamas) TipoParticula.CHISPAS else elegido
    val nieve = remember { copo() }
    val p = remember { Particulas() }
    val punto = remember { puntoSuave() }
    val tintes = remember { COLORES_FUEGO.map { ColorFilter.tint(it) } }
    val antes = remember { doubleArrayOf(musica.tiempo) }
    // Se mueven al dibujar, con el tiempo que pasó desde la vez anterior: así no piden otro reloj
    Canvas(Modifier.fillMaxSize()) {
        musica.cuadro
        val ahora = musica.tiempo
        val dt = (ahora - antes[0]).toFloat()
        antes[0] = ahora
        val ancho = size.width
        p.avanzar(tipo, dt.coerceIn(0f, 0.1f), musica.subida * (if (conLlamas) 0.6f else 1f), musica.golpe * (if (conLlamas) 0.4f else 1f), musica.volumen > 0.01f, size.height / ancho)
        fun manchon(i: Int, lado: Float, alfa: Float, tinte: ColorFilter?, mezcla: BlendMode) {
            val l = (lado * ancho).roundToInt().coerceAtLeast(1)
            drawImage(
                punto, dstOffset = IntOffset((p.x[i] * ancho - l / 2f).roundToInt(), (p.y[i] * ancho - l / 2f).roundToInt()), dstSize = IntSize(l, l),
                alpha = alfa.coerceIn(0f, 1f), colorFilter = tinte, blendMode = mezcla, filterQuality = FilterQuality.Low
            )
        }
        for (i in 0 until p.vivas) {
            val e = p.edad[i].coerceIn(0f, 1f)
            val donde = Offset(p.x[i] * ancho, p.y[i] * ancho)
            when (tipo) {
                TipoParticula.FUEGO -> manchon(i, p.tamano[i] * (1.1f - 0.75f * e), 0.6f * (1 - e), tintes[(e * tintes.size).toInt().coerceAtMost(tintes.lastIndex)], BlendMode.Plus)
                TipoParticula.CHISPAS -> {
                    val color = lerp(Color(0xFFFFF1C4), Color(0xFFFF5A14), e)
                    val tono = Color(0xFFFF5A14)
                    val cola = Offset(p.vx[i], p.vy[i]) * (0.06f * ancho)
                    // La estela, ancha y tenue por fuera y con un filo claro; y en la punta, su brillo
                    drawLine(tono, donde, donde - cola, p.tamano[i] * 2.6f * ancho, StrokeCap.Round, alpha = 0.28f * (1 - e), blendMode = BlendMode.Plus)
                    drawLine(color, donde, donde - cola * 0.6f, p.tamano[i] * 0.8f * ancho, StrokeCap.Round, alpha = 1 - e * e, blendMode = BlendMode.Plus)
                    // Titilan, cada una a su modo
                    val titila = 0.7f + 0.3f * sin(ahora.toFloat() * 14f + i * 2.3f)
                    manchon(i, p.tamano[i] * 14f * titila, 0.75f * (1 - e), tintes[2], BlendMode.Plus)
                    manchon(i, p.tamano[i] * 4f, 1 - e, null, BlendMode.Plus)
                }
                TipoParticula.LLUVIA -> drawLine(Color(0xFFCFE2FF), donde, donde - Offset(p.vx[i], p.vy[i]) * (p.tamano[i] * ancho), 0.0028f * ancho, StrokeCap.Round, alpha = 0.55f)
                TipoParticula.ARENA -> drawCircle(lerp(Color(0xFFE9C98A), Color(0xFFB98945), (i % 7) / 6f), p.tamano[i] * ancho, donde, alpha = 0.9f)
                // Las de cerca se ven como copos que giran; las de lejos, un punto borroso
                TipoParticula.NIEVE -> if (p.tamano[i] < 0.020f) manchon(i, p.tamano[i], 0.8f, null, BlendMode.SrcOver)
                else rotate(p.vy[i] * 1500f + e * 700f * (if (p.vx[i] > 0) 1 else -1), donde) {
                    val l = (p.tamano[i] * 1.5f * ancho).roundToInt().coerceAtLeast(1)
                    drawImage(nieve, dstOffset = IntOffset((donde.x - l / 2f).roundToInt(), (donde.y - l / 2f).roundToInt()), dstSize = IntSize(l, l), alpha = 0.95f, filterQuality = FilterQuality.Low)
                }
                TipoParticula.NINGUNA -> Unit
            }
        }
    }
}

// Lo que ocupan de la pantalla, desde abajo, y cuántos pixeles se dibujan: estirados no se nota, y a tamaño completo calentaría el teléfono
private const val ALTO_LLAMAS = 0.62f
private const val PIXELES_LLAMAS = 420_000f

// false: antes de Android 13, o si el teléfono no pudo preparar el programa. Entonces no dibuja nada
@Composable
private fun Llamas(musica: MusicaVisible): Boolean {
    if (Build.VERSION.SDK_INT < 33) return false
    val context = LocalContext.current
    val programa = remember {
        runCatching { ProgramaLlamas(context.assets.open("visualizadores/fuego.agsl").bufferedReader().use { it.readText() }) }.getOrNull()
    } ?: return false
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.BottomCenter) {
        val alto = maxHeight * ALTO_LLAMAS
        val escala = with(LocalDensity.current) { min(1f, sqrt(PIXELES_LLAMAS / (maxWidth.toPx() * alto.toPx()).coerceAtLeast(1f))) }
        Canvas(
            Modifier.requiredSize(maxWidth * escala, alto * escala)
                .graphicsLayer { scaleX = 1 / escala; scaleY = 1 / escala; transformOrigin = TransformOrigin(0.5f, 1f); compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            musica.cuadro
            drawRect(programa.pincel(size, musica))
        }
    }
    return true
}

@RequiresApi(33)
private class ProgramaLlamas(codigo: String) {
    private val shader = RuntimeShader(codigo)

    fun pincel(size: Size, m: MusicaVisible): Brush {
        shader.setFloatUniform("tam", size.width, size.height)
        // Vuelve a empezar cada 10 minutos: con un número enorme, el teléfono pierde precisión y las llamas darían saltos
        shader.setFloatUniform("tiempo", (m.tiempo % 600.0).toFloat())
        shader.setFloatUniform("fuerza", m.subida)
        shader.setFloatUniform("golpe", m.golpe)
        return ShaderBrush(shader)
    }
}

@Composable
private fun ImagenConRitmo(imagen: ImageBitmap, musica: MusicaVisible) {
    val apagada = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.25f) }) }
    val viva = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(2.1f) }) }
    // Una imagen de 4 × 6 pixeles que se estira: cada pixel es cuánto color lleva esa parte, y al estirarla se funden entre sí
    val partes = remember { Bitmap.createBitmap(COLUMNAS, RENGLONES, Bitmap.Config.ARGB_8888) }
    val partesDibujo = remember { partes.asImageBitmap() }
    val pixeles = remember { IntArray(BANDAS_VISUALES) }
    Canvas(Modifier.fillMaxSize().clipToBounds()) {
        musica.cuadro
        for (i in pixeles.indices) {
            val nivel = musica.bandas[BANDA_DE_CADA_PARTE[i]].pow(1.6f)
            pixeles[i] = (nivel * 255).roundToInt().coerceIn(0, 255) shl 24
        }
        partes.setPixels(pixeles, 0, COLUMNAS, 0, 0, COLUMNAS, RENGLONES)

        val escala = max(size.width / imagen.width, size.height / imagen.height) * (1.02f + 0.16f * musica.empuje)
        val tam = IntSize((imagen.width * escala).roundToInt(), (imagen.height * escala).roundToInt())
        val donde = IntOffset(((size.width - tam.width) / 2).roundToInt(), ((size.height - tam.height) / 2).roundToInt())
        drawImage(imagen, dstOffset = donde, dstSize = tam, colorFilter = apagada, alpha = 0.75f + 0.25f * musica.volumen)
        drawIntoCanvas { c ->
            c.saveLayer(Rect(Offset.Zero, size), Paint())
            drawImage(imagen, dstOffset = donde, dstSize = tam, colorFilter = viva)
            drawImage(partesDibujo, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), blendMode = BlendMode.DstIn, filterQuality = FilterQuality.Low)
            c.restore()
        }
    }
}

private val MARCAS_VU = listOf(-20, -10, -7, -5, -3, -2, -1, 0, 1, 2, 3)
private const val ANGULO_VU = 48f
private val AGUJA_VU = Color(0xFFFFB951)

// Grados desde la vertical para un lugar de 0 a 1
internal fun anguloDeAguja(lugar: Float): Float = -ANGULO_VU + 2 * ANGULO_VU * lugar

@Composable
private fun VuDeAguja(canal: String, musica: MusicaVisible, cual: Int, modifier: Modifier) {
    val texto = rememberTextMeasurer()
    val letra = MaterialTheme.typography.labelSmall
    val tinta = Color(0xFFF3EBDD)
    val rojo = Color(0xFFFF4B3A)
    Box(
        modifier.aspectRatio(1f)
            // La carátula no cambia: se dibuja una vez, y encima solo se mueve la aguja
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache { onDrawBehind { caratula(texto, letra, canal, tinta, rojo) } }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            musica.cuadro
            val r = size.minDimension / 2
            val (eje, largo) = ejeDeAguja(size)
            rotate(anguloDeAguja(musica.agujas[cual]), eje) {
                val punta = Offset(eje.x, eje.y - largo * 0.98f)
                // Pasa un poco del eje, como las de verdad
                val cola = Offset(eje.x, eje.y + r * 0.16f)
                val sombra = Offset(r * 0.03f, r * 0.02f)
                drawLine(Color.Black, cola + sombra, punta + sombra, r * 0.04f)
                drawLine(AGUJA_VU, cola, punta, r * 0.034f, StrokeCap.Round)
            }
            // La tapa del eje, y la luz de que llegó al máximo
            drawCircle(Brush.radialGradient(listOf(Color(0xFF5B5B5F), Color(0xFF1B1B1D)), eje - Offset(r * 0.03f, r * 0.03f), r * 0.12f), r * 0.10f, eje)
            val luz = Offset(center.x + r * 0.46f, center.y + r * 0.52f)
            if (musica.picos[cual]) drawCircle(Brush.radialGradient(listOf(Color(0xAAFF3B2F), Color.Transparent), luz, r * 0.17f), r * 0.17f, luz)
            drawCircle(if (musica.picos[cual]) Color(0xFFFF3B2F) else Color(0xFF4A1A16), r * 0.06f, luz)
        }
    }
}

// Dónde gira la aguja y cuánto mide
internal fun ejeDeAguja(size: Size): Pair<Offset, Float> = (size.minDimension / 2).let { r -> Offset(size.width / 2, size.height / 2 + r * 0.34f) to r * 0.86f }

private fun DrawScope.caratula(texto: TextMeasurer, letra: TextStyle, canal: String, tinta: Color, rojo: Color) {
    val r = size.minDimension / 2
    // El aro: metal, y un filo oscuro por dentro
    drawCircle(Brush.linearGradient(listOf(Color(0xFF6E6E73), Color(0xFF161618), Color(0xFF3A3A3E)), Offset(0f, 0f), Offset(size.width, size.height)), r)
    drawCircle(Color.Black, r * 0.945f)
    // Negra, con apenas luz al centro para que se note que es un reloj
    drawCircle(Brush.radialGradient(listOf(Color(0xFF1C1C1F), Color(0xFF08080A), Color.Black), Offset(center.x, center.y + r * 0.2f), r * 1.1f), r * 0.92f)
    val (eje, largo) = ejeDeAguja(size)
    fun punto(lugar: Float, r: Float): Offset {
        val a = (anguloDeAguja(lugar) - 90f) * PI.toFloat() / 180
        return eje + Offset(cos(a) * r, sin(a) * r)
    }
    val arco = Offset(eje.x - largo, eje.y - largo) to Size(largo * 2, largo * 2)
    val cero = anguloDeAguja(lugarEnVu(0.0))
    drawArc(tinta, -90f - ANGULO_VU, cero + ANGULO_VU, false, arco.first, arco.second, style = Stroke(r * 0.026f))
    drawArc(rojo, -90f + cero, ANGULO_VU - cero, false, arco.first, arco.second, style = Stroke(r * 0.05f))
    fun estilo(alto: Float, color: Color) = letra.copy(fontSize = (r * alto).toSp(), lineHeight = (r * alto).toSp(), fontWeight = FontWeight.SemiBold, color = color)
    MARCAS_VU.forEach { m ->
        val lugar = lugarEnVu(m.toDouble())
        val color = if (m > 0) rojo else tinta
        drawLine(color, punto(lugar, largo), punto(lugar, largo * 1.07f), r * 0.026f)
        // Los de en medio van muy juntos para llevar todos su número
        if (m in setOf(-20, -10, -5, 0, 3)) {
            val t = texto.measure("${if (m < 0) -m else m}", estilo(0.15f, color))
            val p = punto(lugar, largo * 1.17f)
            drawText(t, topLeft = Offset(p.x - t.size.width / 2, p.y - t.size.height / 2))
        }
    }
    val vu = texto.measure("VU", estilo(0.17f, tinta))
    drawText(vu, topLeft = Offset(center.x - vu.size.width / 2, center.y - r * 0.18f))
    val c = texto.measure(canal, estilo(0.19f, tinta))
    drawText(c, topLeft = Offset(center.x - c.size.width / 2, center.y + r * 0.58f))
}

// ---------- 2 · Agujero negro ----------

// Más pixeles que estos no se notan en un dibujo borroso, y en una pantalla de 1440 costaría el doble
private const val PIXELES_AGUJERO = 900_000f

internal fun escalaDelAgujero(ancho: Float, alto: Float): Float = if (ancho * alto <= PIXELES_AGUJERO) 1f else sqrt(PIXELES_AGUJERO / (ancho * alto))

@Composable
internal fun VisualizadorAgujero(musica: MusicaVisible) {
    val context = LocalContext.current
    val esquema = MaterialTheme.colorScheme
    val colores = remember(esquema.primary, esquema.tertiary) { coloresDelAgujero(esquema.primary, esquema.tertiary) }
    // null: antes de Android 13, o si el teléfono no lo pudo preparar. Entonces va el sencillo
    val programa = remember {
        if (Build.VERSION.SDK_INT < 33) null
        else runCatching { ProgramaAgujero(context.assets.open("visualizadores/agujero_negro.agsl").bufferedReader().use { it.readText() }) }.getOrNull()
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (programa == null || Build.VERSION.SDK_INT < 33) AgujeroSencillo(musica, colores)
        else BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
            val escala = with(LocalDensity.current) { escalaDelAgujero(maxWidth.toPx(), maxHeight.toPx()) }
            Canvas(
                // Se dibuja en una capa más chica, y la capa se estira
                Modifier.requiredSize(maxWidth * escala, maxHeight * escala)
                    .graphicsLayer { scaleX = 1 / escala; scaleY = 1 / escala; compositingStrategy = CompositingStrategy.Offscreen }
            ) {
                musica.cuadro
                drawRect(programa.pincel(size, musica, colores))
            }
        }
    }
}

// El disco va dorado, como el de Interstellar, y el fondo tira a frío: de la portada solo llevan un poco
internal fun coloresDelAgujero(primario: Color, terciario: Color): Pair<Color, Color> =
    lerp(Color(0xFFFF8A33), primario.copy(alpha = 1f), 0.12f) to lerp(Color(0xFF7396FF), terciario.copy(alpha = 1f), 0.35f)

@RequiresApi(33)
private class ProgramaAgujero(codigo: String) {
    private val shader = RuntimeShader(codigo)

    // Un pincel nuevo en cada cuadro: uno igual al anterior, Compose no lo volvería a leer
    fun pincel(size: Size, m: MusicaVisible, colores: Pair<Color, Color>): Brush {
        shader.setFloatUniform("tam", size.width, size.height)
        shader.setFloatUniform("avance", m.avance)
        shader.setFloatUniform("giro", m.giro)
        shader.setFloatUniform("graves", m.graves)
        shader.setFloatUniform("volumen", m.volumen)
        shader.setFloatUniform("chorro", m.chorro)
        colores.let { (calido, frio) ->
            shader.setFloatUniform("calido", calido.red, calido.green, calido.blue)
            shader.setFloatUniform("frio", frio.red, frio.green, frio.blue)
        }
        return ShaderBrush(shader)
    }
}

private const val ESTRELLAS = 220

// El mismo dibujo con formas sueltas, para Android 12 y anteriores
@Composable
private fun AgujeroSencillo(musica: MusicaVisible, colores: Pair<Color, Color>) {
    val estrellas = remember { kotlin.random.Random(7).let { r -> Array(ESTRELLAS) { Triple(r.nextFloat() * 2 * PI.toFloat(), r.nextFloat(), r.nextFloat()) } } }
    Canvas(Modifier.fillMaxSize()) {
        musica.cuadro
        val (calido, frio) = colores
        val lado = min(size.width, size.height)
        val radio = lado * 0.135f * (1 + 0.07f * musica.graves)
        val lejos = sqrt(size.width * size.width + size.height * size.height) / 2
        estrellas.forEach { (angulo, sale, tamano) ->
            val z = (sale + musica.avance * 0.16f) % 1f
            val r = radio * 1.2f + (lejos - radio) * z * z
            drawCircle(lerp(Color.White, frio, tamano).copy(alpha = sin(z * PI.toFloat())), (0.5f + 0.7f * z * tamano).dp.toPx(), center + Offset(cos(angulo) * r, sin(angulo) * r))
        }
        val fuerza = (0.65f + 0.35f * musica.graves)
        drawCircle(Brush.radialGradient(listOf(calido.copy(alpha = 0.45f * fuerza), Color.Transparent), center, radio * 3.4f), radio * 3.4f)
        rotate(8f) {
            chorroSencillo(radio, frio, musica.chorro, fuerza)
            rotate(180f) { chorroSencillo(radio, frio, musica.chorro, fuerza) }
            anillos(radio, calido, fuerza, musica.giro, de = 180f)
            // La luz de atrás, doblada por encima
            for (i in 0..5) drawCircle(lerp(Color(0xFFFFF2DC), calido, i / 5f).copy(alpha = (0.55f - i * 0.08f) * fuerza), radio * (1.06f + i * 0.085f), style = Stroke(radio * 0.06f))
            drawCircle(Color.Black, radio)
            anillos(radio, calido, fuerza, musica.giro, de = 0f)
        }
    }
}

// Uno de los dos chorros, hacia arriba: angosto en el agujero y abierto al final
private fun DrawScope.chorroSencillo(radio: Float, frio: Color, alto: Float, fuerza: Float) {
    if (alto < 0.03f) return
    val largo = radio * (1.2f + 7.6f * alto)
    val fin = center.y - largo
    val pincel = Brush.verticalGradient(0f to Color.Transparent, 0.5f to frio.copy(alpha = 0.35f * fuerza), 1f to Color.White.copy(alpha = 0.75f * fuerza), startY = fin, endY = center.y)
    for (ancho in listOf(1f, 0.45f)) drawPath(Path().apply {
        moveTo(center.x - radio * 0.12f * ancho, center.y); lineTo(center.x + radio * 0.12f * ancho, center.y)
        quadraticTo(center.x + radio * 0.2f * ancho, center.y - largo / 2, center.x + radio * 0.8f * ancho * alto, fin)
        lineTo(center.x - radio * 0.8f * ancho * alto, fin)
        quadraticTo(center.x - radio * 0.2f * ancho, center.y - largo / 2, center.x - radio * 0.12f * ancho, center.y)
        close()
    }, pincel)
}

// Media vuelta del disco, casi de canto. `de`: 180 la de atrás, 0 la de enfrente
private fun DrawScope.anillos(radio: Float, calido: Color, fuerza: Float, giro: Float, de: Float) {
    for (i in 0..11) {
        val r = radio * (1.5f + i * 0.23f)
        val brillo = (1f - i / 13f) * (0.6f + 0.4f * sin(i * 2.1f - giro * 5f)) * fuerza
        drawArc(
            lerp(Color(0xFFFFF2DC), calido, i / 7f), de, 180f, false, center - Offset(r, r * 0.17f), Size(r * 2, r * 0.34f),
            alpha = brillo.coerceIn(0f, 1f), style = Stroke(radio * 0.10f)
        )
    }
}

// ---------- 3 · Bandas ----------

@Composable
internal fun VisualizadorBandas(musica: MusicaVisible) {
    val esquema = MaterialTheme.colorScheme
    val colores = remember(esquema.primary, esquema.tertiary) { List(BANDAS_VISUALES) { lerp(esquema.primary, esquema.tertiary, it / (BANDAS_VISUALES - 1f)) } }
    val fondo = remember(esquema.primary) { Brush.verticalGradient(listOf(Color.Black, lerp(Color.Black, esquema.primary, 0.20f), Color.Black)) }
    Canvas(Modifier.fillMaxSize().background(Color.Black)) {
        musica.cuadro
        drawRect(fondo)
        onda(musica, colores[0], alto = size.height * 0.10f, donde = size.height * 0.36f, fase = 0f)
        onda(musica, colores.last(), alto = size.height * 0.07f, donde = size.height * 0.42f, fase = 2f)
        val margen = 14.dp.toPx()
        val paso = (size.width - 2 * margen) / BANDAS_VISUALES
        val ancho = paso * 0.68f
        val piso = size.height * 0.60f
        val alto = size.height * 0.40f
        // Segmentos, como los de un aparato
        val segmento = (alto / 30).coerceAtLeast(4.dp.toPx())
        val lleno = segmento * 0.70f
        for (i in 0 until BANDAS_VISUALES) {
            val x = margen + paso * i + (paso - ancho) / 2
            val cuantos = (musica.bandas[i] * 30).roundToInt()
            for (k in 0 until cuantos) {
                val color = lerp(colores[i], Color.White, (k / 30f).pow(2) * 0.75f)
                drawRoundRect(color, Offset(x, piso - (k + 1) * segmento), Size(ancho, lleno), CornerRadius(lleno / 3))
                // Su reflejo en el piso
                if (k < 12) drawRoundRect(color, Offset(x, piso + 6.dp.toPx() + k * segmento), Size(ancho, lleno), CornerRadius(lleno / 3), alpha = 0.28f * (1 - k / 12f))
            }
            val tope = (musica.topes[i] * 30).roundToInt()
            if (tope > 0) drawRoundRect(Color.White, Offset(x, piso - (tope + 1) * segmento), Size(ancho, lleno * 0.6f), CornerRadius(lleno / 3), alpha = 0.9f)
        }
    }
}

// Una cinta de luz detrás de las barras, que se mueve con la velocidad de la música
private fun DrawScope.onda(musica: MusicaVisible, color: Color, alto: Float, donde: Float, fase: Float) {
    val puntos = 48
    var antes = Offset.Zero
    for (i in 0..puntos) {
        val t = i / puntos.toFloat()
        val y = sin(t * 5f + musica.avance * 1.3f + fase) * 0.6f + sin(t * 9f - musica.avance * 0.8f + fase) * 0.4f
        val p = Offset(t * size.width, donde + y * alto * (0.35f + musica.volumen + 0.4f * musica.graves))
        if (i > 0) {
            drawLine(color, antes, p, 14.dp.toPx(), StrokeCap.Round, alpha = 0.10f)
            drawLine(color, antes, p, 2.dp.toPx(), StrokeCap.Round, alpha = 0.55f)
        }
        antes = p
    }
}
