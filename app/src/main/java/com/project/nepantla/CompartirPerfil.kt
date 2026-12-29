package com.project.nepantla

import androidx.annotation.DrawableRes
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- Compartir el perfil como imagen (Andrew, 28 dic 2026) ----------
//
// Se escoge qué enseñar. Como con la letra, lo de arriba es la misma imagen que se guarda, y nada sale del teléfono hasta que la
// persona elige con qué compartirla.

enum class ParteDelPerfil(val titulo: String, @param:DrawableRes val icono: Int) {
    NOMBRE("Nombre y foto", R.drawable.ic_artist), CIFRAS("Cifras", R.drawable.ic_stats), CANCIONES("Canciones", R.drawable.ic_nota),
    ARTISTAS("Artistas", R.drawable.ic_favorite), ALBUMES("Álbumes", R.drawable.ic_album), BIBLIOTECA("Tu biblioteca", R.drawable.ic_folder)
}

// Lo que se puede enseñar, ya en palabras. Una parte sin nada que decir no se ofrece
class PerfilParaImagen(
    val nombre: String, val periodo: String, val cifras: CifrasDeEscucha?, val canciones: List<MasEscuchado>, val artistas: List<MasEscuchado>, val albumes: List<MasEscuchado>,
    val biblioteca: String
) {
    fun tiene(p: ParteDelPerfil): Boolean = when (p) {
        ParteDelPerfil.NOMBRE, ParteDelPerfil.BIBLIOTECA -> true
        ParteDelPerfil.CIFRAS -> cifras != null
        ParteDelPerfil.CANCIONES -> canciones.isNotEmpty()
        ParteDelPerfil.ARTISTAS -> artistas.isNotEmpty()
        ParteDelPerfil.ALBUMES -> albumes.isNotEmpty()
    }
}

// Toca una: entra o sale. Siempre queda una
fun conParte(puestas: Set<ParteDelPerfil>, p: ParteDelPerfil): Set<ParteDelPerfil> = if (p !in puestas) puestas + p else if (puestas.size == 1) puestas else puestas - p

private val DE_INICIO = setOf(ParteDelPerfil.NOMBRE, ParteDelPerfil.CIFRAS, ParteDelPerfil.CANCIONES, ParteDelPerfil.ARTISTAS)

// Una parte ya medida: cuánto ocupa y cómo se pinta desde (0, 0)
private class Bloque(val alto: Float, val pintar: DrawScope.() -> Unit)

private const val FOTO = 300f

private fun bloques(
    p: PerfilParaImagen, puestas: Set<ParteDelPerfil>, forma: FormaDeImagen, ancho: Float, foto: ImageBitmap?, tinta: Color, tenue: Color, acento: Color, pastilla: Color,
    galleta: Path, medidor: TextMeasurer, letra: TextStyle
): List<Bloque> {
    fun medir(texto: String, px: Float, peso: FontWeight, color: Color, maximo: Float) = medidor.measure(
        texto, letra.merge(TextStyle(color = color, fontSize = px.sp, lineHeight = (px * 1.2f).sp, fontWeight = peso, letterSpacing = 0.sp)),
        overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = maximo.toInt().coerceAtLeast(1)), density = UNO_A_UNO
    )
    fun DrawScope.enMedio(t: TextLayoutResult, centro: Float, y: Float) = drawText(t, topLeft = Offset(centro - t.size.width / 2, y))
    val cuadrada = forma == FormaDeImagen.CUADRADA
    val lista = ArrayList<Bloque>()

    fun DrawScope.retrato(lado: Float) {
        // Quietas: la foto de un momento de música
        inset(0f, 0f, size.width - lado, size.height - lado) {
            barrasAlrededor(lado * 0.33f, lado * 0.15f, lado * 0.02f, tinta, tenue) { 0.25f + 0.75f * kotlin.math.abs(kotlin.math.sin(it * 1.7f + it * it * 0.31f)) }
        }
        val dentro = FOTO * 0.58f
        translate((lado - dentro * lado / FOTO) / 2, (lado - dentro * lado / FOTO) / 2) {
            scale(lado / FOTO, Offset.Zero) {
                clipPath(galleta) {
                    drawRect(acento, size = Size(dentro, dentro))
                    if (foto != null) {
                        // Al centro y sin deformarla
                        val l = minOf(foto.width, foto.height)
                        drawImage(foto, IntOffset((foto.width - l) / 2, (foto.height - l) / 2), IntSize(l, l), dstSize = IntSize(dentro.toInt(), dentro.toInt()), filterQuality = FilterQuality.High)
                    } else {
                        val t = medir(p.nombre.take(1).uppercase(), 84f, FontWeight.Bold, sobreElAcento(acento), dentro)
                        drawText(t, topLeft = Offset((dentro - t.size.width) / 2, (dentro - t.size.height) / 2))
                    }
                }
            }
        }
    }

    if (ParteDelPerfil.NOMBRE in puestas) {
        if (cuadrada) {
            val lado = 220f
            val nombre = medir(p.nombre, 60f, FontWeight.Bold, tinta, ancho - lado - 28f)
            val periodo = medir(p.periodo, 34f, FontWeight.Medium, tenue, ancho - lado - 28f)
            lista += Bloque(lado) {
                retrato(lado)
                val y = (lado - nombre.size.height - periodo.size.height) / 2
                drawText(nombre, topLeft = Offset(lado + 28f, y)); drawText(periodo, topLeft = Offset(lado + 28f, y + nombre.size.height))
            }
        } else {
            val lado = 460f
            val nombre = medir(p.nombre, 84f, FontWeight.Bold, tinta, ancho)
            val periodo = medir(p.periodo, 40f, FontWeight.Medium, tenue, ancho)
            lista += Bloque(lado + 12f + nombre.size.height + periodo.size.height) {
                translate((ancho - lado) / 2, 0f) { retrato(lado) }
                enMedio(nombre, ancho / 2, lado + 12f); enMedio(periodo, ancho / 2, lado + 12f + nombre.size.height)
            }
        }
    } else medir(p.periodo, 48f, FontWeight.Bold, tinta, ancho).let { t -> lista += Bloque(t.size.height.toFloat()) { if (cuadrada) drawText(t) else enMedio(t, ancho / 2, 0f) } }

    if (ParteDelPerfil.CIFRAS in puestas) p.cifras?.let { c ->
        val hueco = 16f
        val cada = (ancho - hueco * 2) / 3
        val pares = listOf("${c.minutos}" to "minutos", "${c.reproducciones}" to "reproducciones", "${c.canciones}" to "canciones")
            .map { (n, r) -> medir(n, 68f, FontWeight.Bold, tinta, cada - 24f) to medir(r, 32f, FontWeight.Medium, tenue, cada - 24f) }
        val alto = 24f + pares.maxOf { it.first.size.height + it.second.size.height } + 24f
        lista += Bloque(alto) {
            pares.forEachIndexed { i, (n, r) ->
                val x = i * (cada + hueco)
                drawRoundRect(pastilla, Offset(x, 0f), Size(cada, alto), CornerRadius(44f))
                enMedio(n, x + cada / 2, 24f); enMedio(r, x + cada / 2, 24f + n.size.height)
            }
        }
    }

    val tops = listOf(ParteDelPerfil.CANCIONES to p.canciones, ParteDelPerfil.ARTISTAS to p.artistas, ParteDelPerfil.ALBUMES to p.albumes).filter { (q, l) -> q in puestas && l.isNotEmpty() }
    // Acostada una junto a otra en la cuadrada; una bajo otra en la historia
    fun top(titulo: String, l: List<MasEscuchado>, w: Float): Bloque {
        val t = medir(titulo, 36f, FontWeight.Bold, tenue, w - 56f)
        val filas = l.take(3).mapIndexed { i, m ->
            val veces = if (w > 600f) medir(if (m.veces == 1) "1 vez" else "${m.veces} veces", 34f, FontWeight.Medium, tenue, w / 3) else null
            medir("${i + 1}  ${m.nombre}", 42f, FontWeight.Bold, tinta, w - 56f - (veces?.size?.width?.plus(20) ?: 0)) to veces
        }
        val alto = 24f + t.size.height + 8f + filas.sumOf { it.first.size.height + 10 } + 18f
        return Bloque(alto) {
            drawRoundRect(pastilla, size = Size(w, alto), cornerRadius = CornerRadius(44f))
            drawText(t, topLeft = Offset(28f, 24f))
            var y = 24f + t.size.height + 8f
            filas.forEach { (n, v) ->
                drawText(n, topLeft = Offset(28f, y))
                v?.let { drawText(it, topLeft = Offset(w - 28f - it.size.width, y + (n.size.height - it.size.height) / 2)) }
                y += n.size.height + 10
            }
        }
    }
    if (tops.isNotEmpty()) {
        if (cuadrada) {
            val cada = (ancho - 16f * (tops.size - 1)) / tops.size
            val b = tops.map { (q, l) -> top(q.titulo, l, cada) }
            lista += Bloque(b.maxOf { it.alto }) { b.forEachIndexed { i, x -> translate(i * (cada + 16f), 0f) { x.pintar(this) } } }
        } else tops.forEach { (q, l) -> lista += top(q.titulo, l, ancho) }
    }

    if (ParteDelPerfil.BIBLIOTECA in puestas) {
        val a = medir("Mi biblioteca", 34f, FontWeight.Bold, tenue, ancho)
        val b = medir(p.biblioteca, 38f, FontWeight.Bold, tinta, ancho)
        lista += Bloque(a.size.height + b.size.height + 4f) {
            if (cuadrada) { drawText(a); drawText(b, topLeft = Offset(0f, a.size.height + 4f)) } else { enMedio(a, ancho / 2, 0f); enMedio(b, ancho / 2, a.size.height + 4f) }
        }
    }
    return lista
}

private const val ENTRE_BLOQUES = 28f

// Con mucho que enseñar, todo se achica igual para que quepa
fun escalaQueCabe(altos: List<Float>, entre: Float, espacio: Float): Float {
    val total = altos.sum() + entre * (altos.size - 1).coerceAtLeast(0)
    return if (total <= 0f || total <= espacio) 1f else espacio / total
}

@Composable
internal fun PantallaCompartirPerfil(p: PerfilParaImagen, onCerrar: () -> Unit) = PantallaCompleta(onCerrar) { cerrar ->
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    val c = MaterialTheme.colorScheme
    var puestas by remember { mutableStateOf(DE_INICIO.filterTo(LinkedHashSet(), p::tiene).toSet()) }
    var pestana by rememberSaveable { mutableIntStateOf(0) }
    var forma by rememberSaveable { mutableStateOf(FormaDeImagen.HISTORIA) }
    var fondo by rememberSaveable { mutableStateOf(FondoDeImagen.PORTADA) }
    var haciendo by remember { mutableStateOf(false) }
    // De fondo, la portada de lo que más escuchó
    val portada by produceState<PortadaParaImagen?>(null, p) { value = p.canciones.firstOrNull()?.let { portadaParaImagen(context, it.id) } }
    val foto by produceState<ImageBitmap?>(null, PerfilUsuario.versionFoto) {
        value = withContext(Dispatchers.IO) { PerfilUsuario.archivoFoto(context).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() } }
    }
    val medidor = rememberTextMeasurer()
    val letra = LocalTextStyle.current
    val acento = c.primary
    val ajolote = remember { trazosDe(AJOLOTE) }
    val galleta = remember { Path().apply { addOutline(FormaArtista.createOutline(Size(FOTO * 0.58f, FOTO * 0.58f), LayoutDirection.Ltr, UNO_A_UNO)) } }

    val margen = if (forma == FormaDeImagen.HISTORIA) 90f else 64f
    val (tinta, tenue) = tintasDe(fondo, sobreElAcento(acento))
    val armados = remember(p, puestas, forma, fondo, foto, acento, letra) {
        bloques(p, puestas, forma, forma.ancho - margen * 2, foto, tinta, tenue, acento, pastillaDe(fondo), galleta, medidor, letra)
    }
    val marca = remember(tinta, letra) {
        medidor.measure("Nepantla", letra.merge(TextStyle(color = tinta, fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold)), maxLines = 1, density = UNO_A_UNO)
    }
    val dibujo: DrawScope.() -> Unit = {
        val (w, h) = Size(forma.ancho.toFloat(), forma.alto.toFloat())
        fondoDeImagen(fondo, portada, acento, Size(w, h))
        val alto = h - margen * 2 - ALTO_MARCA - ENTRE_BLOQUES
        val z = escalaQueCabe(armados.map { it.alto }, ENTRE_BLOQUES, alto)
        val ocupa = (armados.sumOf { it.alto.toDouble() }.toFloat() + ENTRE_BLOQUES * (armados.size - 1)) * z
        // Achicado, sigue al centro
        translate(margen + (w - margen * 2) * (1 - z) / 2, margen + (alto - ocupa) / 2) {
            scale(z, Offset.Zero) {
                var y = 0f
                armados.forEach { b -> translate(0f, y) { b.pintar(this) }; y += b.alto + ENTRE_BLOQUES }
            }
        }
        marcaDeNepantla(marca, ajolote, pastillaDe(fondo), w, h - margen - ALTO_MARCA, null)
    }
    fun hacer(que: suspend (ByteArray) -> Unit) {
        if (haciendo) return
        haciendo = true
        alcance.launch {
            runCatching { que(pngDe(forma.ancho, forma.alto, dibujo)) }.onFailure {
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

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        EncabezadoDePagina("Compartir perfil", cerrar, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                Canvas(
                    Modifier.aspectRatio(forma.ancho.toFloat() / forma.alto, matchHeightConstraintsFirst = forma == FormaDeImagen.HISTORIA).clip(RoundedCornerShape(24.dp))
                        .semantics { contentDescription = "Así queda la imagen" }
                ) { scale(size.width / forma.ancho, Offset.Zero) { dibujo() } }
            }
            // En dos partes, como la letra: así cada una cabe sin deslizar en un teléfono normal
            GrupoConectado(listOf("Qué enseñar", "Estilo"), pestana, { pestana = it }, Modifier.padding(vertical = 8.dp), fondoSinElegir = colorTarjeta())
            Box(Modifier.fillMaxWidth().height(208.dp)) {
                if (pestana == 0) OpcionesDeImagen {
                    EtiquetaDeOpcion("Toca lo que quieres que salga")
                    ParteDelPerfil.entries.filter(p::tiene).chunked(2).forEach { fila ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            fila.forEach { q ->
                                FilterChip(
                                    q in puestas, { puestas = conParte(puestas, q) }, { Text(q.titulo, maxLines = 1, overflow = TextOverflow.Ellipsis) }, Modifier.weight(1f).height(48.dp),
                                    // La palomita dice cuáles salen: el puro color no se entendía (Andrew, 29 dic 2026)
                                    leadingIcon = { Icon(painterResource(if (q in puestas) R.drawable.ic_check else q.icono), null, Modifier.size(20.dp)) },
                                    shape = RoundedCornerShape(if (q in puestas) 24.dp else 12.dp)
                                )
                            }
                        }
                    }
                } else OpcionesDeImagen {
                    EtiquetaDeOpcion("Forma de la imagen")
                    GrupoConectado(listOf("Historia", "Cuadrada"), if (forma == FormaDeImagen.CUADRADA) 1 else 0, { forma = if (it == 1) FormaDeImagen.CUADRADA else FormaDeImagen.HISTORIA }, fondoSinElegir = colorTarjeta())
                    EtiquetaDeOpcion("Fondo")
                    MuestrasDeFondo(fondo, acento) { fondo = it }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 12.dp)) {
                BotonDeCompartir("Guardar", R.drawable.ic_file_download, !haciendo, Modifier.weight(1f)) { guardar.launch("${nombreDeArchivo(p.nombre)} - perfil.png") }
                Button(
                    { hacer { compartirImagen(context, it, "Perfil en Nepantla", "Compartir tu perfil") } }, Modifier.weight(1f).height(56.dp), enabled = !haciendo,
                    contentPadding = ButtonDefaults.TextButtonContentPadding
                ) {
                    Icon(painterResource(R.drawable.ic_share), null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                    Text("Compartir", fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
}
