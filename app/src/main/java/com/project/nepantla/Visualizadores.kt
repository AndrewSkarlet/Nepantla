package com.project.nepantla

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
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

@Composable
internal fun VisualizadorImagen(musica: MusicaVisible, idPortada: Long?) {
    val context = LocalContext.current
    val imagen by produceState<ImageBitmap?>(null, ImagenVisual.version, idPortada) {
        value = withContext(Dispatchers.IO) { ImagenVisual.leer(context)?.asImageBitmap() } ?: idPortada?.let { Caratulas.cargar(context, it, 1024) }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        imagen?.let { ImagenConRitmo(it, musica) }
        // Oscuro abajo: los VU y los controles se leen con cualquier imagen
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.75f))))
        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = ESPACIO_CONTROLES).widthIn(max = 560.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            VuDeAguja("L", musica, 0, Modifier.weight(1f))
            VuDeAguja("R", musica, 1, Modifier.weight(1f))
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

        val escala = max(size.width / imagen.width, size.height / imagen.height) * (1.02f + 0.16f * musica.graves)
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

// Grados desde la vertical para un lugar de 0 a 1
internal fun anguloDeAguja(lugar: Float): Float = -ANGULO_VU + 2 * ANGULO_VU * lugar

@Composable
private fun VuDeAguja(canal: String, musica: MusicaVisible, cual: Int, modifier: Modifier) {
    val texto = rememberTextMeasurer()
    val letra = MaterialTheme.typography.labelSmall
    val marfil = Color(0xFFF6E7C3)
    val tinta = Color(0xFF2A2118)
    val rojo = Color(0xFFC0291E)
    Box(
        modifier.aspectRatio(1.55f)
            // La carátula no cambia: se dibuja una vez, y encima solo se mueve la aguja
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache { onDrawBehind { caratula(texto, letra, canal, marfil, tinta, rojo) } }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            musica.cuadro
            val (eje, largo) = ejeDeAguja(size)
            rotate(anguloDeAguja(musica.agujas[cual]), eje) {
                drawLine(tinta.copy(alpha = 0.25f), eje + Offset(3.dp.toPx(), 0f), Offset(eje.x + 3.dp.toPx(), eje.y - largo * 0.98f), 2.dp.toPx())
                drawLine(tinta, eje, Offset(eje.x, eje.y - largo * 0.98f), 1.6.dp.toPx(), StrokeCap.Round)
            }
            // La tapa del eje, y la luz de que llegó al máximo
            drawRoundRect(tinta, Offset(size.width * 0.30f, size.height * 0.88f), Size(size.width * 0.40f, size.height * 0.12f), CornerRadius(size.height * 0.05f))
            drawCircle(if (musica.picos[cual]) Color(0xFFFF3B2F) else Color(0xFF6B2A24), size.height * 0.032f, Offset(size.width * 0.91f, size.height * 0.88f))
        }
    }
}

private fun ejeDeAguja(size: Size): Pair<Offset, Float> = Offset(size.width / 2, size.height * 1.02f) to size.height * 0.72f

private fun DrawScope.caratula(texto: TextMeasurer, letra: TextStyle, canal: String, marfil: Color, tinta: Color, rojo: Color) {
    val esquina = CornerRadius(size.height * 0.10f)
    drawRoundRect(Color(0xFF15120F), cornerRadius = esquina)
    val orilla = size.height * 0.035f
    drawRoundRect(
        Brush.radialGradient(listOf(Color(0xFFFFF6DC), marfil, Color(0xFFD8BE86)), Offset(size.width / 2, size.height), size.width * 0.75f),
        Offset(orilla, orilla), Size(size.width - 2 * orilla, size.height - 2 * orilla), CornerRadius(esquina.x - orilla)
    )
    val (eje, largo) = ejeDeAguja(size)
    fun punto(lugar: Float, r: Float): Offset {
        val a = (anguloDeAguja(lugar) - 90f) * PI.toFloat() / 180
        return eje + Offset(cos(a) * r, sin(a) * r)
    }
    val arco = Offset(eje.x - largo, eje.y - largo) to Size(largo * 2, largo * 2)
    val cero = anguloDeAguja(lugarEnVu(0.0))
    drawArc(tinta, -90f - ANGULO_VU, cero + ANGULO_VU, false, arco.first, arco.second, style = Stroke(1.5.dp.toPx()))
    drawArc(rojo, -90f + cero, ANGULO_VU - cero, false, arco.first, arco.second, style = Stroke(4.dp.toPx()))
    val estilo = letra.copy(fontSize = (size.height * 0.085f).toSp(), lineHeight = (size.height * 0.085f).toSp(), fontWeight = FontWeight.SemiBold)
    MARCAS_VU.forEach { m ->
        val lugar = lugarEnVu(m.toDouble())
        val color = if (m > 0) rojo else tinta
        drawLine(color, punto(lugar, largo), punto(lugar, largo * 1.07f), 1.5.dp.toPx())
        // Los de en medio van muy juntos para llevar todos su número
        if (m in setOf(-20, -10, -5, -3, 0, 3)) {
            val t = texto.measure("${if (m < 0) -m else m}", estilo.copy(color = color))
            val p = punto(lugar, largo * 1.17f)
            drawText(t, topLeft = Offset(p.x - t.size.width / 2, p.y - t.size.height / 2))
        }
    }
    val vu = texto.measure("VU", estilo.copy(color = tinta, fontSize = (size.height * 0.13f).toSp(), lineHeight = (size.height * 0.13f).toSp()))
    drawText(vu, topLeft = Offset((size.width - vu.size.width) / 2, size.height * 0.56f))
    val c = texto.measure(canal, estilo.copy(color = tinta, fontSize = (size.height * 0.11f).toSp(), lineHeight = (size.height * 0.11f).toSp()))
    drawText(c, topLeft = Offset(size.width * 0.075f, size.height * 0.80f))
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

// El disco siempre tira a cálido y el fondo a frío: con el color de la portada tal cual, una portada gris lo dejaría sin vida
internal fun coloresDelAgujero(primario: Color, terciario: Color): Pair<Color, Color> =
    lerp(Color(0xFFFF8A33), primario.copy(alpha = 1f), 0.45f) to lerp(Color(0xFF7396FF), terciario.copy(alpha = 1f), 0.35f)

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
        colores.let { (calido, frio) ->
            shader.setFloatUniform("calido", calido.red, calido.green, calido.blue)
            shader.setFloatUniform("frio", frio.red, frio.green, frio.blue)
        }
        return ShaderBrush(shader)
    }
}

private const val ESTRELLAS = 140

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
            drawCircle(lerp(Color.White, frio, tamano).copy(alpha = sin(z * PI.toFloat())), (0.6f + 1.8f * z * tamano).dp.toPx(), center + Offset(cos(angulo) * r, sin(angulo) * r))
        }
        val fuerza = (0.65f + 0.35f * musica.graves)
        drawCircle(Brush.radialGradient(listOf(calido.copy(alpha = 0.45f * fuerza), Color.Transparent), center, radio * 3.4f), radio * 3.4f)
        rotate(15f) {
            anillos(radio, calido, fuerza, musica.giro, de = 180f)
            // La luz de atrás, doblada por encima
            for (i in 0..5) drawCircle(lerp(Color(0xFFFFF2DC), calido, i / 5f).copy(alpha = (0.55f - i * 0.08f) * fuerza), radio * (1.06f + i * 0.085f), style = Stroke(radio * 0.06f))
            drawCircle(Color.Black, radio)
            anillos(radio, calido, fuerza, musica.giro, de = 0f)
        }
    }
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
