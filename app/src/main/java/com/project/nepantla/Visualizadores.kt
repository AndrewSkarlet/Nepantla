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
import kotlin.math.atan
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

// Un punto que se desvanece hacia la orilla: las chispas y la nieve son esto mismo, de otro tamaño y color
private fun puntoSuave(lado: Int = 48): ImageBitmap {
    val pixeles = IntArray(lado * lado) { i ->
        val dx = (i % lado + 0.5f) / lado * 2 - 1
        val dy = (i / lado + 0.5f) / lado * 2 - 1
        val a = (1f - sqrt(dx * dx + dy * dy)).coerceIn(0f, 1f)
        ((a * a * 255).roundToInt() shl 24) or 0xFFFFFF
    }
    return Bitmap.createBitmap(pixeles, lado, lado, Bitmap.Config.ARGB_8888).asImageBitmap()
}

// Una gota que cae: angosta, sin orillas, y más clara hacia la punta
private fun gota(ancho: Int = 12, alto: Int = 96): ImageBitmap {
    val pixeles = IntArray(ancho * alto) { i ->
        val dx = (i % ancho + 0.5f) / ancho * 2 - 1
        val t = (i / ancho + 0.5f) / alto
        // Se apaga también en la mera punta, para que no se vea cortada
        val a = (1 - dx * dx) * t.pow(1.8f) * ((1 - t) * 14f).coerceAtMost(1f)
        ((a * 255).roundToInt() shl 24) or 0xE4EEFF
    }
    return Bitmap.createBitmap(pixeles, ancho, alto, Bitmap.Config.ARGB_8888).asImageBitmap()
}

private val TINTE_CHISPA = ColorFilter.tint(Color(0xFFFF9A3C))
private val TINTE_PEDAZO = ColorFilter.tint(Color(0xFFFFC46B))
private const val PEDAZOS = 4

@Composable
private fun CapaDeParticulas(musica: MusicaVisible, tipo: TipoParticula) {
    val p = remember { Particulas() }
    val punto = remember { puntoSuave() }
    val gota = remember { gota() }
    val ladeo = remember { atan(VIENTO_LLUVIA) * 180 / PI.toFloat() }
    val antes = remember { doubleArrayOf(musica.tiempo) }
    // Se mueven al dibujar, con el tiempo que pasó desde la vez anterior: así no piden otro reloj
    Canvas(Modifier.fillMaxSize()) {
        musica.cuadro
        val ahora = musica.tiempo
        val dt = (ahora - antes[0]).toFloat()
        antes[0] = ahora
        val ancho = size.width
        p.avanzar(tipo, dt.coerceIn(0f, 0.1f), musica.subida, musica.golpe, musica.volumen > 0.01f, size.height / ancho)
        fun manchon(i: Int, lado: Float, alfa: Float, tinte: ColorFilter?, mezcla: BlendMode, dx: Float = 0f, dy: Float = 0f) {
            val l = (lado * ancho).roundToInt().coerceAtLeast(1)
            drawImage(
                punto, dstOffset = IntOffset(((p.x[i] + dx) * ancho - l / 2f).roundToInt(), ((p.y[i] + dy) * ancho - l / 2f).roundToInt()), dstSize = IntSize(l, l),
                alpha = alfa.coerceIn(0f, 1f), colorFilter = tinte, blendMode = mezcla, filterQuality = FilterQuality.Low
            )
        }
        for (i in 0 until p.vivas) {
            val e = p.edad[i].coerceIn(0f, 1f)
            val donde = Offset(p.x[i] * ancho, p.y[i] * ancho)
            when (tipo) {
                TipoParticula.CHISPAS -> {
                    // Primero sube entera, con su brillo; a media vida empieza a deshacerse en pedazos que se separan y se apagan
                    val rota = ((e - 0.45f) / 0.55f).coerceIn(0f, 1f)
                    val entera = (1 - rota) * (e * 12f).coerceAtMost(1f)
                    val titila = 0.75f + 0.25f * sin(ahora.toFloat() * 11f + p.sena[i] * 60f)
                    val cola = Offset(p.vx[i], p.vy[i]) * (0.05f * ancho * entera)
                    drawLine(Color(0xFFFFB45A), donde, donde - cola, p.tamano[i] * ancho * entera, StrokeCap.Round, alpha = 0.55f * entera, blendMode = BlendMode.Plus)
                    manchon(i, p.tamano[i] * 13f * titila, 0.55f * entera, TINTE_CHISPA, BlendMode.Plus)
                    manchon(i, p.tamano[i] * 4f, entera, null, BlendMode.Plus)
                    if (rota > 0f) for (k in 0 until PEDAZOS) {
                        val hacia = p.sena[i] * 50f + k * 2f * PI.toFloat() / PEDAZOS + rota
                        val lejos = p.tamano[i] * (1.5f + 7f * sqrt(rota)) * (0.6f + 0.4f * sin(p.sena[i] * 90f + k * 3f))
                        manchon(i, p.tamano[i] * (3f - 1.6f * rota), (1 - rota) * titila, TINTE_PEDAZO, BlendMode.Plus, cos(hacia) * lejos, sin(hacia) * lejos - 0.012f * rota)
                    }
                }
                TipoParticula.LLUVIA -> {
                    val cerca = p.tamano[i]
                    val claro = 0.25f + 0.50f * cerca
                    if (p.vy[i] > 0f) rotate(ladeo, donde) {
                        // Con el ladeo, la gota baja derecho por su propio eje: `donde` es su punta
                        val l = IntSize(((0.004f + 0.005f * cerca) * ancho).roundToInt().coerceAtLeast(2), ((0.05f + 0.13f * cerca) * ancho).roundToInt())
                        drawImage(gota, dstOffset = IntOffset((donde.x - l.width / 2f).roundToInt(), donde.y.roundToInt() - l.height), dstSize = l, alpha = claro, filterQuality = FilterQuality.Low)
                    } else {
                        // Al llegar abajo: una onda chata que se abre, y dos gotitas que saltan
                        val r = (0.006f + 0.022f * e) * (0.5f + 0.5f * cerca) * ancho
                        drawOval(Color(0xFFDCE8FF), donde - Offset(r, r * 0.28f), Size(r * 2, r * 0.56f), alpha = claro * (1 - e), style = Stroke(0.0018f * ancho))
                        for (s in intArrayOf(-1, 1)) drawCircle(Color(0xFFDCE8FF), 0.0022f * ancho * (0.5f + 0.5f * cerca), donde + Offset(s * r * 0.9f, -4f * e * (1 - e) * 0.022f * ancho * (0.4f + 0.6f * p.sena[i])), alpha = claro * (1 - e))
                    }
                }
                TipoParticula.ARENA -> drawCircle(lerp(Color(0xFFE9C98A), Color(0xFFB98945), (i % 7) / 6f), p.tamano[i] * ancho, donde, alpha = 0.9f)
                TipoParticula.NIEVE -> manchon(i, p.tamano[i], 0.95f, null, BlendMode.SrcOver)
                TipoParticula.NINGUNA -> Unit
            }
        }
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
            // La tapa del eje, y el foquito de que pasó de 0
            drawCircle(Brush.radialGradient(listOf(Color(0xFF5B5B5F), Color(0xFF1B1B1D)), eje - Offset(r * 0.03f, r * 0.03f), r * 0.12f), r * 0.10f, eje)
            val luz = Offset(center.x + r * 0.46f, center.y + r * 0.52f)
            val prendida = musica.luces[cual]
            if (prendida > 0f) drawCircle(Brush.radialGradient(listOf(Color(0xCCFF3B2F), Color.Transparent), luz, r * 0.24f), r * 0.24f, luz, alpha = prendida)
            drawCircle(lerp(Color(0xFF4A1A16), Color(0xFFFF5244), prendida), r * 0.06f, luz)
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
