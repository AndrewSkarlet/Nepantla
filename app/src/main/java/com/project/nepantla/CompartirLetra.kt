package com.project.nepantla

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- Compartir la letra como imagen (Andrew, 28 dic 2026) ----------
//
// Se escogen hasta 5 líneas y cómo se ve. Lo de arriba no es un ejemplo: es la misma imagen que se guarda o se comparte, dibujada más
// chica. Nada sale del teléfono hasta que la persona elige con qué compartirla.

const val LINEAS_MAXIMO = 5

// Abre la pantalla desde cualquier menú: la hoja de donde sale ya se cerró
val LocalCompartirLetra = staticCompositionLocalOf<(Cancion) -> Unit> { {} }

// Las que tienen algo escrito, con sus coros
fun lineasParaCompartir(letra: Letra): List<LineaLetra> = letra.lineas.filter { it.texto.isNotBlank() }

// Se toca una línea: entra o sale. Llenas las 5, no entra otra
fun conLinea(elegidas: List<Int>, i: Int): List<Int> = when {
    i in elegidas -> elegidas - i
    elegidas.size >= LINEAS_MAXIMO -> elegidas
    else -> (elegidas + i).sorted()
}

// Con las que se empieza: la que suena y las dos que siguen; si no se sabe, las tres primeras
fun lineasDeInicio(lineas: List<LineaLetra>, posicionMs: Long?): List<Int> {
    val desde = posicionMs?.let { p -> lineas.indexOfLast { it.tiempoMs <= p } }?.coerceAtLeast(0) ?: 0
    return (desde until minOf(desde + 3, lineas.size)).toList()
}

// El tamaño más grande, desde `inicial` hacia abajo, con el que cabe
fun tamanoQueCabe(inicial: Float, minimo: Float, cabe: (Float) -> Boolean): Float {
    var z = inicial
    while (z > minimo && !cabe(z)) z -= 2f
    return maxOf(z, minimo)
}

enum class FormaDeImagen(val titulo: String, val ancho: Int, val alto: Int) {
    HISTORIA("Historia", 1080, 1920), CUADRADA("Cuadrada", 1080, 1080), ANCHA("Ancha", 1920, 1080)
}

enum class FondoDeImagen(val titulo: String) { PORTADA("Portada"), COLOR("Color"), OSCURO("Oscuro"), CLARO("Claro") }

private val TAMANOS = listOf("Chica", "Automática", "Grande")

internal class PortadaParaImagen(val nitida: ImageBitmap, val borrosa: ImageBitmap)

private class DisenoDeImagen(
    val titulo: String, val artista: String, val lineas: List<String>, val portada: PortadaParaImagen?,
    val forma: FormaDeImagen, val fondo: FondoDeImagen, val tamano: Int, val alCentro: Boolean, val acento: Color, val sobreAcento: Color, val letra: TextStyle
)

// Todo ya medido, en los píxeles de la imagen final
private class ImagenArmada(val d: DisenoDeImagen, val titulo: TextLayoutResult, val artista: TextLayoutResult, val lineas: List<TextLayoutResult>, val marca: TextLayoutResult, val tinta: Color, val tenue: Color)

internal val UNO_A_UNO = Density(1f, 1f)
private const val ENTRE_LINEAS = 0.28f

// Con qué se escribe encima de cada fondo: lo principal y lo secundario
internal fun tintasDe(fondo: FondoDeImagen, sobreAcento: Color): Pair<Color, Color> = when (fondo) {
    FondoDeImagen.PORTADA, FondoDeImagen.OSCURO -> Color.White to Color.White.copy(alpha = 0.74f)
    FondoDeImagen.COLOR -> sobreAcento to sobreAcento.copy(alpha = 0.78f)
    FondoDeImagen.CLARO -> Color(0xFF1B1517) to Color(0xFF5E5356)
}

internal fun sobreElAcento(acento: Color): Color = if (acento.luminance() > 0.45f) Color(0xFF1B1517) else Color.White

private fun armar(d: DisenoDeImagen, medidor: TextMeasurer): ImagenArmada {
    val (tinta, tenue) = tintasDe(d.fondo, d.sobreAcento)
    val (anchoTexto, altoTexto) = when (d.forma) { FormaDeImagen.HISTORIA -> 776 to 980f; FormaDeImagen.CUADRADA -> 912 to 600f; FormaDeImagen.ANCHA -> 1700 to 600f }
    val tamanos = when (d.forma) { FormaDeImagen.HISTORIA -> listOf(56f, 78f, 104f); FormaDeImagen.CUADRADA -> listOf(56f, 78f, 104f); FormaDeImagen.ANCHA -> listOf(68f, 92f, 120f) }
    val lado = if (d.alCentro) TextAlign.Center else TextAlign.Start
    // La letra de la app, en píxeles justos: la del teléfono puede estar agrandada y aquí descuadraría la imagen
    fun medir(texto: String, px: Float, peso: FontWeight, color: Color, renglones: Int = Int.MAX_VALUE, ancho: Int = anchoTexto) = medidor.measure(
        texto, d.letra.merge(TextStyle(color = color, fontSize = px.sp, lineHeight = (px * 1.22f).sp, fontWeight = peso, textAlign = lado, letterSpacing = 0.sp)),
        overflow = TextOverflow.Ellipsis, maxLines = renglones, constraints = Constraints(maxWidth = ancho), density = UNO_A_UNO
    )
    fun lineas(px: Float) = d.lineas.map { medir(it, px, FontWeight.Bold, tinta) }
    fun alto(l: List<TextLayoutResult>, px: Float) = l.sumOf { it.size.height } + px * ENTRE_LINEAS * (l.size - 1)
    val px = tamanoQueCabe(tamanos[d.tamano], 28f) { z -> alto(lineas(z), z) <= altoTexto }
    val anchoCabeza = if (d.alCentro) anchoTexto else anchoTexto - LADO_PORTADA.toInt() - 32
    return ImagenArmada(
        d, medir(d.titulo, 42f, FontWeight.Bold, tinta, 1, anchoCabeza), medir(d.artista, 34f, FontWeight.Medium, tenue, 1, anchoCabeza), lineas(px),
        medir("Nepantla", 34f, FontWeight.Bold, tinta, 1), tinta, tenue
    )
}

private const val LADO_PORTADA = 128f

internal fun DrawScope.fondoDeImagen(fondo: FondoDeImagen, portada: PortadaParaImagen?, acento: Color, todo: Size) {
    val (w, h) = todo
    when (fondo) {
        FondoDeImagen.PORTADA -> {
            val lado = maxOf(w, h).toInt()
            if (portada != null) drawImage(
                portada.borrosa, dstOffset = IntOffset(((w - lado) / 2).toInt(), ((h - lado) / 2).toInt()), dstSize = IntSize(lado, lado), filterQuality = FilterQuality.High
            ) else drawRect(acento, size = todo)
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.42f), Color.Black.copy(alpha = 0.6f)), 0f, h), size = todo)
        }
        FondoDeImagen.COLOR -> drawRect(Brush.linearGradient(listOf(acento, lerp(acento, Color.Black, 0.35f)), Offset.Zero, Offset(w, h)), size = todo)
        FondoDeImagen.OSCURO -> drawRect(Brush.verticalGradient(listOf(Color(0xFF2A2629), Color(0xFF100E10)), 0f, h), size = todo)
        FondoDeImagen.CLARO -> drawRect(Brush.verticalGradient(listOf(Color.White, Color(0xFFEEE7E4)), 0f, h), size = todo)
    }
}

internal fun pastillaDe(fondo: FondoDeImagen): Color = if (fondo == FondoDeImagen.CLARO) Color(0x14000000) else Color.White.copy(alpha = 0.14f)

internal const val ALTO_MARCA = 84f

// El ajolote y «Nepantla». `x` null: al centro de `ancho`
internal fun DrawScope.marcaDeNepantla(texto: TextLayoutResult, ajolote: List<Pair<Path, CapaPixel>>, pastilla: Color, ancho: Float, y: Float, x: Float?) {
    val anchoDibujo = 62f
    val suyo = 28f + anchoDibujo + 18f + texto.size.width + 36f
    val desde = x ?: ((ancho - suyo) / 2)
    drawRoundRect(pastilla, Offset(desde, y), Size(suyo, ALTO_MARCA), CornerRadius(ALTO_MARCA / 2))
    translate(desde + 28f, y + (ALTO_MARCA - anchoDibujo * AJOLOTE.alto / AJOLOTE.ancho) / 2) { dibujoPixel(AJOLOTE, ajolote, anchoDibujo) }
    drawText(texto, topLeft = Offset(desde + 28f + anchoDibujo + 18f, y + (ALTO_MARCA - texto.size.height) / 2))
}

// La misma que se ve, en los píxeles de la imagen final
internal suspend fun pngDe(ancho: Int, alto: Int, dibujo: DrawScope.() -> Unit): ByteArray {
    val imagen = ImageBitmap(ancho, alto)
    CanvasDrawScope().draw(UNO_A_UNO, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(imagen), Size(ancho.toFloat(), alto.toFloat()), dibujo)
    return withContext(Dispatchers.Default) { ByteArrayOutputStream().also { imagen.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() }
}

private fun DrawScope.imagenDeLetra(a: ImagenArmada, ajolote: List<Pair<Path, CapaPixel>>, galleta: Path) {
    val d = a.d
    val (w, h) = d.forma.ancho.toFloat() to d.forma.alto.toFloat()
    val todo = Size(w, h)
    fondoDeImagen(d.fondo, d.portada, d.acento, todo)
    val historia = d.forma == FormaDeImagen.HISTORIA
    val margen = when (d.forma) { FormaDeImagen.HISTORIA -> 80f; FormaDeImagen.CUADRADA -> 84f; FormaDeImagen.ANCHA -> 110f }
    val dentro = margen + if (historia) 72f else 0f
    val pastilla = pastillaDe(d.fondo)
    val altoNombres = a.titulo.size.height + a.artista.size.height + 4f
    val altoCabeza = if (d.alCentro) LADO_PORTADA + 24f + altoNombres else maxOf(LADO_PORTADA, altoNombres)
    val hueco = (a.lineas.firstOrNull()?.layoutInput?.style?.fontSize?.value ?: 0f) * ENTRE_LINEAS
    val altoLetra = a.lineas.sumOf { it.size.height } + hueco * (a.lineas.size - 1).coerceAtLeast(0)
    val altoMarca = ALTO_MARCA

    fun texto(t: TextLayoutResult, y: Float, x: Float = dentro) = drawText(t, topLeft = Offset(if (d.alCentro) (w - t.size.width) / 2 else x, y))
    fun cabeza(y: Float) {
        translate(if (d.alCentro) (w - LADO_PORTADA) / 2 else dentro, y + if (d.alCentro) 0f else (altoCabeza - LADO_PORTADA) / 2) {
            clipPath(galleta) {
                if (d.portada != null) drawImage(d.portada.nitida, dstSize = IntSize(LADO_PORTADA.toInt(), LADO_PORTADA.toInt()), filterQuality = FilterQuality.High)
                else drawRect(pastilla, size = Size(LADO_PORTADA, LADO_PORTADA))
            }
        }
        val yNombres = if (d.alCentro) y + LADO_PORTADA + 24f else y + (altoCabeza - altoNombres) / 2
        val x = dentro + LADO_PORTADA + 32f
        texto(a.titulo, yNombres, x); texto(a.artista, yNombres + a.titulo.size.height + 4f, x)
    }
    fun letra(desde: Float) { var y = desde; a.lineas.forEach { texto(it, y); y += it.size.height + hueco } }
    fun marca(y: Float, centrada: Boolean) = marcaDeNepantla(a.marca, ajolote, pastilla, w, y, margen.takeUnless { centrada })

    if (historia) {
        val altoTarjeta = 72f + altoCabeza + 48f + altoLetra + 72f
        val y = (h - altoTarjeta - 56f - altoMarca) / 2
        drawRoundRect(if (d.fondo == FondoDeImagen.PORTADA) Color.Black.copy(alpha = 0.34f) else pastilla, Offset(margen, y), Size(w - margen * 2, altoTarjeta), CornerRadius(96f))
        cabeza(y + 72f); letra(y + 72f + altoCabeza + 48f); marca(y + altoTarjeta + 56f, centrada = true)
    } else {
        val (arriba, abajo) = margen to h - margen - altoMarca
        cabeza(arriba); marca(abajo, centrada = d.alCentro)
        letra((arriba + altoCabeza + abajo - altoLetra) / 2)
    }
}

// Borrosa sin depender del desenfoque del teléfono (Android 12 o más): el promedio de los vecinos, por filas y por columnas. Tres pasadas
// ya se parecen a un desenfoque de verdad. Antes se achicaba a 10 × 10 y se agrandaba, y se notaban los cuadros (Andrew, 29 dic 2026)
fun desenfocar(pixeles: IntArray, lado: Int, radio: Int, pasadas: Int = 3): IntArray {
    var de = pixeles.copyOf()
    var a = IntArray(pixeles.size)
    val cuantos = 2 * radio + 1
    // Cada vuelta recorre filas y escribe columnas: con dos, la imagen queda otra vez derecha
    repeat(pasadas * 2) {
        for (y in 0 until lado) {
            // En la orilla se repite el último pixel: con negro, saldría un marco oscuro
            fun en(x: Int) = de[y * lado + x.coerceIn(0, lado - 1)]
            var r = 0; var g = 0; var b = 0
            for (x in -radio..radio) { val p = en(x); r += p shr 16 and 255; g += p shr 8 and 255; b += p and 255 }
            for (x in 0 until lado) {
                val m = cuantos / 2
                a[x * lado + y] = (255 shl 24) or ((r + m) / cuantos shl 16) or ((g + m) / cuantos shl 8) or ((b + m) / cuantos)
                val entra = en(x + radio + 1); val sale = en(x - radio)
                r += (entra shr 16 and 255) - (sale shr 16 and 255); g += (entra shr 8 and 255) - (sale shr 8 and 255); b += (entra and 255) - (sale and 255)
            }
        }
        val t = de; de = a; a = t
    }
    return de
}

private const val LADO_BORROSA = 360

internal suspend fun portadaParaImagen(context: Context, id: Long): PortadaParaImagen? = withContext(Dispatchers.IO) {
    val original = (Caratulas.cargar(context, id) ?: return@withContext null).asAndroidBitmap()
    // Uno de la GPU no se puede pintar en una imagen
    val nitida = if (original.config == Bitmap.Config.ARGB_8888) original else original.copy(Bitmap.Config.ARGB_8888, false) ?: return@withContext null
    val chica = Bitmap.createScaledBitmap(nitida, LADO_BORROSA, LADO_BORROSA, true)
    val pixeles = IntArray(LADO_BORROSA * LADO_BORROSA).also { chica.getPixels(it, 0, LADO_BORROSA, 0, 0, LADO_BORROSA, LADO_BORROSA) }
    val borrosa = Bitmap.createBitmap(desenfocar(pixeles, LADO_BORROSA, LADO_BORROSA / 14), LADO_BORROSA, LADO_BORROSA, Bitmap.Config.ARGB_8888)
    PortadaParaImagen(nitida.asImageBitmap(), borrosa.asImageBitmap())
}

@Composable
fun PantallaCompartirLetra(cancion: Cancion, onCerrar: () -> Unit) = PantallaCompleta(onCerrar) { cerrar ->
    val context = LocalContext.current
    val sonando = LocalEstadoReproductor.current?.takeIf { it.idActual == cancion.id }
    // null: buscando. Vacía: no tiene
    val letra by produceState<Letra?>(null, cancion.id) { value = letraRecordada(cancion.id) ?: buscarLetra(context, cancion) ?: Letra(emptyList(), false) }
    val lineas = remember(letra) { letra?.let(::lineasParaCompartir) }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        EncabezadoDePagina("Compartir la letra", cerrar, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        when {
            lineas == null -> Aviso("Buscando la letra…")
            lineas.isEmpty() -> Aviso("No se encontró la letra de esta canción")
            else -> EditorDeImagen(cancion, letra!!, lineas, sonando)
        }
    }
}

@Composable
private fun Aviso(texto: String) = Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
    Text(texto, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun EditorDeImagen(cancion: Cancion, letra: Letra, lineas: List<LineaLetra>, sonando: EstadoReproductor?) {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    val c = MaterialTheme.colorScheme
    val inicio = remember(lineas) { lineasDeInicio(lineas, sonando?.posicionMs?.takeIf { letra.sincronizada }) }
    var elegidas by remember(lineas) { mutableStateOf(inicio) }
    var pestana by rememberSaveable { mutableIntStateOf(0) }
    var forma by rememberSaveable { mutableStateOf(FormaDeImagen.HISTORIA) }
    var fondo by rememberSaveable { mutableStateOf(FondoDeImagen.PORTADA) }
    var tamano by rememberSaveable { mutableIntStateOf(1) }
    var alCentro by rememberSaveable { mutableStateOf(false) }
    var haciendo by remember { mutableStateOf(false) }
    val portada by produceState<PortadaParaImagen?>(null, cancion.id) { value = portadaParaImagen(context, cancion.id) }

    val medidor = rememberTextMeasurer()
    val estilo = LocalTextStyle.current
    val acento = rememberSemillaPortada(cancion.id) ?: c.primary
    val ajolote = remember { trazosDe(AJOLOTE) }
    val galleta = remember { Path().apply { addOutline(FormaGalleta7.createOutline(Size(LADO_PORTADA, LADO_PORTADA), LayoutDirection.Ltr, UNO_A_UNO)) } }
    val armada = remember(cancion, lineas, elegidas, portada, forma, fondo, tamano, alCentro, acento, estilo) {
        armar(
            DisenoDeImagen(
                cancion.titulo, cancion.artista, elegidas.map { lineas[it].texto.trim() }, portada, forma, fondo, tamano, alCentro,
                acento, sobreElAcento(acento), estilo
            ), medidor
        )
    }
    suspend fun png(): ByteArray = pngDe(forma.ancho, forma.alto) { imagenDeLetra(armada, ajolote, galleta) }
    fun hacer(que: suspend (ByteArray) -> Unit) {
        if (haciendo) return
        haciendo = true
        alcance.launch {
            runCatching { que(png()) }.onFailure {
                // Cerrar la pantalla a la mitad no es un fallo
                if (it is CancellationException) throw it
                Toast.makeText(context, "No se pudo hacer la imagen", Toast.LENGTH_SHORT).show()
            }
            haciendo = false
        }
    }
    val guardar = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) hacer { datos ->
            withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(datos) } }
            Toast.makeText(context, "Imagen guardada", Toast.LENGTH_SHORT).show()
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            Canvas(
                Modifier.aspectRatio(forma.ancho.toFloat() / forma.alto, matchHeightConstraintsFirst = forma == FormaDeImagen.HISTORIA).clip(RoundedCornerShape(24.dp))
                    .semantics { contentDescription = "Así queda la imagen" }
            ) { scale(size.width / forma.ancho, Offset.Zero) { imagenDeLetra(armada, ajolote, galleta) } }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            GrupoConectado(listOf("Letra", "Estilo"), pestana, { pestana = it }, Modifier.weight(1f), fondoSinElegir = colorTarjeta())
            Text(
                "${elegidas.size} de $LINEAS_MAXIMO", Modifier.background(c.primaryContainer, CircleShape).padding(horizontal = 14.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge, color = c.onPrimaryContainer, fontWeight = FontWeight.Bold
            )
        }
        Box(Modifier.fillMaxWidth().height(236.dp)) {
            if (pestana == 0) ListaDeLineas(lineas, elegidas, inicio.firstOrNull() ?: 0) { elegidas = conLinea(elegidas, it) }
            else OpcionesDeImagen {
                EtiquetaDeOpcion("Fondo")
                MuestrasDeFondo(fondo, acento) { fondo = it }
                EtiquetaDeOpcion("Forma de la imagen")
                GrupoConectado(FormaDeImagen.entries.map { it.titulo }, forma.ordinal, { forma = FormaDeImagen.entries[it] }, fondoSinElegir = colorTarjeta())
                EtiquetaDeOpcion("Tamaño de la letra")
                GrupoConectado(TAMANOS, tamano, { tamano = it }, fondoSinElegir = colorTarjeta())
                EtiquetaDeOpcion("Posición del texto")
                GrupoConectado(listOf("A un lado", "Al centro"), if (alCentro) 1 else 0, { alCentro = it == 1 }, fondoSinElegir = colorTarjeta())
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 12.dp)) {
            val listo = elegidas.isNotEmpty() && !haciendo
            BotonDeCompartir("Guardar", R.drawable.ic_file_download, listo, Modifier.weight(1f)) { guardar.launch("${nombreDeArchivo(cancion.titulo)} - letra.png") }
            // La letra completa, como se compartía antes
            BotonDeCompartir("Texto", R.drawable.ic_content_copy, true, Modifier.weight(0.85f)) { compartirTextoDeLetra(context, cancion, letra) }
            Button(
                { hacer { compartirImagen(context, it, "Letra en Nepantla", "Compartir la letra de «${cancion.titulo}»") } }, Modifier.weight(1.25f).height(56.dp), enabled = listo, contentPadding = ButtonDefaults.TextButtonContentPadding
            ) {
                Icon(painterResource(R.drawable.ic_share), null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                Text("Compartir", fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

// Lo que se ajusta, bajo la imagen. Se desvanece arriba y abajo en lugar de cortarse, y así se nota que hay más
@Composable
internal fun OpcionesDeImagen(contenido: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxSize().fundirBajoElTitulo({ scroll.maxValue - scroll.value }) { scroll.value }.verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = contenido
    )
}

@Composable
internal fun EtiquetaDeOpcion(texto: String) = Text(
    texto, Modifier.padding(start = 12.dp, top = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary
)

@Composable
internal fun BotonDeCompartir(texto: String, icono: Int, habilitado: Boolean, modifier: Modifier, onClick: () -> Unit) =
    FilledTonalButton(onClick, modifier.height(56.dp), enabled = habilitado, contentPadding = ButtonDefaults.TextButtonContentPadding) {
        Icon(painterResource(icono), null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
        Text(texto, fontWeight = FontWeight.Bold, maxLines = 1)
    }

@Composable
private fun ListaDeLineas(lineas: List<LineaLetra>, elegidas: List<Int>, primera: Int, onTocar: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    LazyColumn(state = rememberLazyListState(primera), verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(esquina(24)))) {
        itemsIndexed(lineas) { i, l ->
            val puesta = i in elegidas
            val cabe = puesta || elegidas.size < LINEAS_MAXIMO
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(if (puesta) RoundedCornerShape(esquina(24)) else formaEnGrupo(i, lineas.size))
                    .background(if (puesta) c.primaryContainer else colorTarjeta()).toggleable(puesta, enabled = cabe, role = Role.Checkbox) { onTocar(i) }
                    .alpha(if (cabe) 1f else 0.45f).padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Checkbox(puesta, null)
                Spacer(Modifier.width(14.dp))
                Text(l.texto.trim(), style = MaterialTheme.typography.bodyLarge, color = if (puesta) c.onPrimaryContainer else c.onSurface)
            }
        }
    }
}

@Composable
internal fun MuestrasDeFondo(elegido: FondoDeImagen, acento: Color, onElegir: (FondoDeImagen) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth()) {
        FondoDeImagen.entries.forEach { f ->
            val puesto = f == elegido
            val color = when (f) { FondoDeImagen.PORTADA -> lerp(acento, Color.Black, 0.4f); FondoDeImagen.COLOR -> acento; FondoDeImagen.OSCURO -> Color(0xFF1C191B); FondoDeImagen.CLARO -> Color(0xFFF7F2F0) }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).selectable(puesto, role = Role.RadioButton) { onElegir(f) }.padding(vertical = 6.dp).animateContentSize()
            ) {
                val esquinas = RoundedCornerShape(if (puesto) 16.dp else 24.dp)
                Box(
                    Modifier.size(48.dp).border(3.dp, if (puesto) c.primary else Color.Transparent, esquinas).padding(6.dp).clip(esquinas).background(color).border(1.dp, c.outlineVariant, esquinas),
                    contentAlignment = Alignment.Center
                ) { if (f == FondoDeImagen.PORTADA) Icon(painterResource(R.drawable.ic_image), null, Modifier.size(18.dp), tint = Color.White) }
                Text(f.titulo, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

// Hay títulos con «/» o «?», que no caben en un nombre de archivo
internal fun nombreDeArchivo(titulo: String): String =
    titulo.map { if (it.isISOControl() || it in "\\/:*?\"<>|") ' ' else it }.joinToString("").trim().take(80).ifEmpty { "Canción" }

internal suspend fun compartirImagen(context: Context, datos: ByteArray, nombre: String, pregunta: String) {
    val archivo = withContext(Dispatchers.IO) { ContextoInforme.copiaTemporal(context, "$nombre ${System.currentTimeMillis()}.png", datos) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.archivos", archivo)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, pregunta))
}

private fun compartirTextoDeLetra(context: Context, cancion: Cancion, letra: Letra) {
    val texto = textoParaCompartir(cancion.titulo, cancion.artista, letra) ?: return
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texto).putExtra(Intent.EXTRA_SUBJECT, cancion.titulo)
    context.startActivity(Intent.createChooser(intent, "Compartir la letra de «${cancion.titulo}»"))
}
