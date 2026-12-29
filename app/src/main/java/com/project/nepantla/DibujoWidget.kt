package com.project.nepantla

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Icon
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.RemoteViews

// ---------- El widget: dibujarlo ----------
//
// Un widget lo pinta la pantalla de inicio, no Nepantla: solo acepta las vistas de res/layout/widget_*.xml y unas cuantas órdenes. Por eso el
// fondo y la portada van como imagen, ya con sus esquinas; con eso se ven igual desde Android 8. Los colores llegan calculados (AspectoWidget.kt).

// Medio millón de píxeles son 2 MB, y pueden ir dos: Android rechaza el widget si sus imágenes pasan de pantalla y media
private const val TOPE_FONDO = 500_000
// Lo que ocupan abajo el título y los botones con la portada completa, en dp
private const val ALTO_DE_TEXTOS = 128f

// Los de noche y los de día. Desde Android 12 van los dos y el teléfono escoge; antes, el que toque al dibujarlo
class Par<T>(val noche: T, val dia: T)

class DatosWidget(
    val titulo: String, val artista: String, val sonando: Boolean, val aspecto: AspectoWidget,
    // `portada`: la que se ve. `detras`: la chica que va difuminada; null = la canción no tiene. `tono`: su color, para el degradado
    val portada: Bitmap, val detras: Bitmap?, val desenfoque: Int, val tono: Int?
)

private val FormaWidget.diseno: Int
    get() = when (this) {
        FormaWidget.CHICA -> R.layout.widget_chica
        FormaWidget.BARRA -> R.layout.widget_barra
        FormaWidget.CUADRO -> R.layout.widget_cuadro
        FormaWidget.ALTA -> R.layout.widget_alta
        FormaWidget.CENTRO -> R.layout.widget_centro
        FormaWidget.LLENA -> R.layout.widget_llena
    }

// `ancho` y `alto`, en dp. `colores`: si los dos son el mismo, no cambia con la luz del teléfono
fun dibujarWidget(context: Context, d: DatosWidget, colores: Par<ColoresWidget>, ancho: Int, alto: Int): RemoteViews {
    val a = d.aspecto
    val forma = formaDeWidget(ancho, alto, a.acomodo)
    val densidad = context.resources.displayMetrics.density
    val rv = RemoteViews(context.packageName, forma.diseno)
    val dos = colores.noche !== colores.dia

    fun color(id: Int, metodo: String, cual: (ColoresWidget) -> Int) {
        if (dos && Build.VERSION.SDK_INT >= 31) rv.setColorInt(id, metodo, cual(colores.dia), cual(colores.noche)) else rv.setInt(id, metodo, cual(colores.noche))
    }
    fun ver(id: Int, si: Boolean) = rv.setViewVisibility(id, if (si) View.VISIBLE else View.GONE)

    val (w, h) = medidaDeFondo(ancho, alto, densidad, TOPE_FONDO)
    fun fondo(c: ColoresWidget, oscuro: Boolean) = fondoDeWidget(w, h, w / ancho.toFloat(), d, c, forma, oscuro)
    if (dos && Build.VERSION.SDK_INT >= 31) rv.setIcon(
        R.id.widget_fondo, "setImageIcon", Icon.createWithBitmap(fondo(colores.dia, false)), Icon.createWithBitmap(fondo(colores.noche, true))
    ) else rv.setImageViewBitmap(R.id.widget_fondo, fondo(colores.noche, luzDe(colores.noche.fondo.first()) < 0.5))

    if (forma != FormaWidget.LLENA) {
        val lado = ladoDePortada(forma, ancho, alto)
        val hay = a.conPortada && lado >= 24
        ver(R.id.widget_portada, hay)
        if (hay) rv.setImageViewBitmap(R.id.widget_portada, conEsquinas(d.portada, (lado * densidad).toInt(), a.esquinasPortada * densidad))
    }

    if (forma != FormaWidget.CHICA) {
        fun letra(t: String): CharSequence = if (a.familia == null) t else SpannableString(t).apply { setSpan(TypefaceSpan(a.familia), 0, length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE) }
        rv.setTextViewText(R.id.widget_titulo, letra(d.titulo))
        rv.setTextViewText(R.id.widget_artista, letra(d.artista))
        rv.setTextViewTextSize(R.id.widget_titulo, TypedValue.COMPLEX_UNIT_SP, 16f * a.escala)
        rv.setTextViewTextSize(R.id.widget_artista, TypedValue.COMPLEX_UNIT_SP, 13f * a.escala)
        color(R.id.widget_titulo, "setTextColor") { it.texto }
        color(R.id.widget_artista, "setTextColor") { it.textoSuave }
        ver(R.id.widget_artista, a.artista && d.artista.isNotEmpty())
        // En la barra y en el cuadro el título va junto a otra cosa: centrado se vería suelto
        val alCentro = forma == FormaWidget.CENTRO || a.centrado && (forma == FormaWidget.ALTA || forma == FormaWidget.LLENA)
        val lado = if (alCentro) Gravity.CENTER_HORIZONTAL else Gravity.START
        rv.setInt(R.id.widget_textos, "setGravity", lado)
        if (forma == FormaWidget.ALTA || forma == FormaWidget.LLENA) rv.setInt(R.id.widget_columna, "setGravity", lado or if (forma == FormaWidget.LLENA) Gravity.BOTTOM else Gravity.CENTER_VERTICAL)
    }

    val sobraLugar = forma != FormaWidget.CHICA && forma != FormaWidget.CUADRO
    ver(R.id.widget_anterior, a.anterior && sobraLugar && (forma != FormaWidget.BARRA || ancho >= 300))
    ver(R.id.widget_siguiente, a.siguiente && sobraLugar)
    rv.setImageViewResource(R.id.widget_principal_icono, if (d.sonando) R.drawable.ic_pause else R.drawable.ic_play)
    rv.setContentDescription(R.id.widget_principal, if (d.sonando) "Pausar" else "Reproducir")
    ver(R.id.widget_principal_fondo, !a.botonSolo)
    color(R.id.widget_principal_fondo, "setColorFilter") { it.principal }
    color(R.id.widget_principal_icono, "setColorFilter") { if (a.botonSolo) it.principal else it.sobrePrincipal }
    for ((atras, icono) in listOf(R.id.widget_anterior_fondo to R.id.widget_anterior_icono, R.id.widget_siguiente_fondo to R.id.widget_siguiente_icono)) {
        ver(atras, !a.sueltos)
        if (!a.sueltos) {
            rv.setImageViewResource(atras, if (a.esquinas < 6) R.drawable.widget_recto else R.drawable.widget_redondo)
            color(atras, "setColorFilter") { it.boton }
        }
        color(icono, "setColorFilter") { if (a.sueltos) it.texto else it.sobreBoton }
    }
    return rv
}

// Los de hardware no se pueden leer ni dibujar en otra imagen
internal fun legible(b: Bitmap): Bitmap = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b

// Que cubra el rectángulo entero, recortando lo que sobre
private fun cubrir(b: Bitmap, w: Int, h: Int) = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
    val escala = maxOf(w.toFloat() / b.width, h.toFloat() / b.height)
    setLocalMatrix(Matrix().apply { setScale(escala, escala); postTranslate((w - b.width * escala) / 2, (h - b.height * escala) / 2) })
}

private fun nuevo(w: Int, h: Int, radio: Float, pinceles: List<Paint>): Bitmap {
    val salida = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val lienzo = Canvas(salida)
    val r = radio.coerceAtMost(minOf(w, h) / 2f)
    pinceles.forEach { lienzo.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, it) }
    return salida
}

private fun pincel(s: Shader) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { shader = s }

private fun conEsquinas(b: Bitmap, lado: Int, radio: Float): Bitmap = nuevo(lado, lado, radio, listOf(pincel(cubrir(legible(b), lado, lado))))

private fun conAlfa(c: Int, alfa: Float) = c and 0xFFFFFF or ((alfa * 255).toInt().coerceIn(0, 255) shl 24)

// `densidad`: la de esta imagen, que puede ser menor que la del teléfono (TOPE_FONDO)
private fun fondoDeWidget(w: Int, h: Int, densidad: Float, d: DatosWidget, c: ColoresWidget, forma: FormaWidget, oscuro: Boolean): Bitmap {
    fun vertical(colores: List<Int>, lugares: FloatArray? = null) =
        pincel(LinearGradient(0f, 0f, 0f, h.toFloat(), if (colores.size > 1) colores.toIntArray() else intArrayOf(colores.first(), colores.first()), lugares, Shader.TileMode.CLAMP))
    val a = d.aspecto
    val capas = mutableListOf(vertical(c.fondo))
    when {
        forma == FormaWidget.LLENA -> {
            // La portada se ve arriba, y se tapa donde van el título y los botones
            capas += pincel(cubrir(legible(d.portada), w, h))
            val desde = (1f - ALTO_DE_TEXTOS * densidad / h).coerceIn(0f, 0.7f)
            val abajo = c.fondo.last()
            capas += if (desde < 0.15f) vertical(listOf(conAlfa(abajo, c.velo)))
            else vertical(listOf(conAlfa(abajo, 0f), conAlfa(abajo, c.velo), conAlfa(abajo, c.velo)), floatArrayOf(0f, desde, 1f))
        }
        a.fondo == FondoReproductorTema.PORTADA && d.detras != null && c.velo < 1f -> {
            val chica = legible(d.detras)
            capas += pincel(cubrir(if (d.desenfoque < 5) chica else desenfocar(chica, d.desenfoque / 12f), w, h))
            capas += vertical(c.fondo.map { conAlfa(it, c.velo) })
        }
        a.fondo == FondoReproductorTema.DEGRADADO && d.tono != null -> {
            val base = c.fondo.first()
            // El de los álbumes y el reproductor: un tono de la portada, solo hasta donde el título se lea encima
            val tono = tonoConTexto(mezclar(d.tono, if (oscuro) NEGRO else BLANCO, 0.25), base, c.textoSuave)
            capas += vertical(listOf(tono, base))
        }
    }
    return nuevo(w, h, a.esquinas * densidad, capas)
}
