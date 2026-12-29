package com.project.nepantla

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.project.nepantla.red.CuadrosQr
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// ---------- La fiesta, dibujada ----------
//
// El ajolote que baila, el confeti y la invitación. Con el Canvas de Android y no el de Compose, porque lo mismo se dibuja en la
// pantalla y en la imagen que se comparte. Todo depende solo del tiempo (en segundos) y se repite cada VUELTA_FIESTA: así el GIF no
// da un brinco al volver a empezar.

const val VUELTA_FIESTA = 3f
private const val DOS_PI = (2 * PI).toFloat()

internal val COLORES_CONFETI = intArrayOf(0xFF4FC3F7.toInt(), 0xFFFFC83D.toInt(), 0xFFB8E0A0.toInt(), 0xFFFF6B7A.toInt(), 0xFFFFE08A.toInt(), 0xFFEFB8C8.toInt())

private class Trazo(val camino: Path, val color: Int)

// Los dibujos de pixeles solo usan M, h, v y z
private fun caminoDe(trazo: String): Path {
    val p = Path()
    Regex("([Mhvz])([^Mhvz]*)").findAll(trazo).forEach { m ->
        val n = m.groupValues[2].trim().split(' ', ',').mapNotNull { it.toFloatOrNull() }
        when (m.groupValues[1]) { "M" -> p.moveTo(n[0], n[1]); "h" -> p.rLineTo(n[0], 0f); "v" -> p.rLineTo(0f, n[0]); else -> p.close() }
    }
    return p
}

class PintorFiesta {
    private val pincel = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cuerpo = Trazo(caminoDe(CUERPO), 0xFFED93B0.toInt())
    private val izquierda = listOf(Trazo(caminoDe(TALLOS_IZQUIERDA), COLOR_TALLOS.toInt()), Trazo(caminoDe(FLECO_IZQUIERDA), COLOR_FLECO.toInt()))
    private val derecha = listOf(Trazo(caminoDe(TALLOS_DERECHA), COLOR_TALLOS.toInt()), Trazo(caminoDe(FLECO_DERECHA), COLOR_FLECO.toInt()))
    private val feliz = caminoDe(CARA_FELIZ)
    private val normal = caminoDe(CARA)
    private val dormida = caminoDe(CARA_DORMIDA)
    private val gorro = listOf(
        Trazo(caminoDe("M6 -5h2v1h-2z"), 0xFFFFE08A.toInt()), Trazo(caminoDe("M6 -4h2v1h-2zM5 -2h4v1h-4z"), 0xFF4FC3F7.toInt()),
        Trazo(caminoDe("M5 -3h4v1h-4zM4 -1h6v1h-6z"), 0xFFFFC83D.toInt())
    )

    private fun Canvas.pinta(p: Path, color: Int) { pincel.shader = null; pincel.color = color; drawPath(p, pincel) }

    // `x`, `y`: donde pisa, en medio. `lado`: lo que mide un pixel del dibujo. `brinco`: de 0 a 1, cuánto va en el aire
    fun ajolote(c: Canvas, x: Float, y: Float, lado: Float, t: Float, dormido: Boolean = false, brinco: Float = 0f) {
        val a = if (dormido) 0f else t * DOS_PI
        c.save()
        c.translate(x, y - brinco * lado * 5)
        c.scale(lado, lado)
        if (dormido) c.scale(1f, 1f + 0.02f * sin(t * DOS_PI / VUELTA_FIESTA)) // Respira
        else {
            c.rotate(5f * sin(a) + brinco * 14f * sin(a * 2))
            c.translate(0f, -0.5f * abs(sin(a)))
            val aplasta = 0.05f * cos(a * 2)
            c.scale(1f + aplasta, 1f - aplasta)
        }
        c.translate(-7f, -8f)
        val aletea = if (dormido) 0f else 9f * sin(a * 2)
        c.save(); c.rotate(aletea, 3f, 2.5f); izquierda.forEach { c.pinta(it.camino, it.color) }; c.restore()
        c.save(); c.rotate(-aletea, 11f, 2.5f); derecha.forEach { c.pinta(it.camino, it.color) }; c.restore()
        c.pinta(cuerpo.camino, cuerpo.color)
        val vuelta = t % VUELTA_FIESTA
        val cara = when { dormido || vuelta in 1.4f..1.5f -> dormida; brinco > 0f || t % 1f < 0.5f -> feliz; else -> normal }
        c.pinta(cara, 0xFF2B2B2B.toInt())
        c.translate(0f, if (dormido) 0f else -0.6f * abs(sin(a)) - brinco)
        c.rotate(if (dormido) 0f else 4f * sin(a + 0.6f), 7f, 0f)
        gorro.forEach { g -> c.save(); c.translate(0f, 1f); c.pinta(g.camino, g.color); c.restore() }
        c.restore()
    }

    // Cae sin fin. Cada papelito, siempre por el mismo camino
    fun confeti(c: Canvas, ancho: Float, alto: Float, t: Float, cuantos: Int = 34, lado: Float = ancho / 60) {
        val fase = t / VUELTA_FIESTA
        for (i in 0 until cuantos) {
            val azar = (i * 0.61803f) % 1f
            val y = ((i * 0.7548f) % 1f + fase) % 1f * (alto + 4 * lado) - 2 * lado
            val x = azar * ancho + sin((fase * 2 + azar) * DOS_PI) * lado * 1.5f
            papel(c, x, y, lado * (0.8f + (i % 3) * 0.25f), (fase * (1 + i % 2) + azar) * 360f, COLORES_CONFETI[i % COLORES_CONFETI.size])
        }
    }

    // Un estallido desde un punto. `s`: segundos desde que empezó; dura ESTALLIDO
    fun estallido(c: Canvas, x: Float, y: Float, alcance: Float, s: Float, cuantos: Int = 40) {
        if (s !in 0f..ESTALLIDO) return
        val lado = alcance / 28
        for (i in 0 until cuantos) {
            val angulo = -PI.toFloat() * (0.08f + 0.84f * ((i * 0.61803f) % 1f))
            val fuerza = alcance * (0.6f + 0.9f * ((i * 0.7548f) % 1f))
            val px = x + cos(angulo) * fuerza * s
            val py = y + sin(angulo) * fuerza * s * 1.6f + alcance * 1.1f * s * s
            papel(c, px, py, lado, s * 500f + i * 40, COLORES_CONFETI[i % COLORES_CONFETI.size], ((ESTALLIDO - s) / 0.5f).coerceIn(0f, 1f))
        }
    }

    private fun papel(c: Canvas, x: Float, y: Float, lado: Float, giro: Float, color: Int, opaco: Float = 1f) {
        c.save(); c.translate(x, y); c.rotate(giro)
        // Como si girara de canto
        c.scale(1f, 0.35f + 0.65f * abs(cos(giro * PI.toFloat() / 180)))
        pincel.shader = null; pincel.color = color; pincel.alpha = (255 * opaco).toInt()
        c.drawRect(-lado / 2, -lado / 3, lado / 2, lado / 3, pincel)
        pincel.alpha = 255
        c.restore()
    }

    // ----- La invitación -----

    private val fondo = Paint()
    private val letra = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    private fun Canvas.texto(t: String, y: Float, tamano: Float, color: Int, fuerte: Boolean, espacio: Float = 0f) {
        letra.typeface = if (fuerte) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        letra.textSize = tamano; letra.color = color; letra.letterSpacing = espacio
        // Un nombre largo se achica; no se sale
        val ancho = letra.measureText(t)
        if (ancho > INVITACION_ANCHO - 72) letra.textSize = tamano * (INVITACION_ANCHO - 72) / ancho
        drawText(t, INVITACION_ANCHO / 2f, y, letra)
    }

    // En un espacio de INVITACION_ANCHO × INVITACION_ALTO. `qr` null = se está preparando
    fun invitacion(c: Canvas, t: Float, nombre: String, codigo: String?, qr: CuadrosQr?) {
        val w = INVITACION_ANCHO.toFloat(); val h = INVITACION_ALTO.toFloat()
        fondo.shader = null; fondo.color = 0xFF1D1210.toInt(); c.drawRect(0f, 0f, w, h, fondo)
        fondo.shader = RadialGradient(w / 2, 0f, h * 0.75f, 0xFF7A3A22.toInt(), 0x007A3A22, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w, h, fondo)
        fondo.shader = LinearGradient(w * 0.35f, h * 0.45f, w, h, 0x004A1F3D, 0xFF4A1F3D.toInt(), Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w, h, fondo)
        confeti(c, w, h, t)
        ajolote(c, w / 2, 236f, 15f, t)
        c.texto("¡Fiesta en Nepantla!", 306f, 56f, 0xFFFFE8DE.toInt(), true)
        c.texto("$nombre te invita a poner la música", 352f, 28f, 0xFFE8C9BC.toInt(), false)
        // El QR, quieto y sobre blanco: con el confeti encima no se podría leer
        val lado = 300f
        val marco = RectF((w - lado) / 2, 382f, (w + lado) / 2, 382f + lado)
        fondo.shader = null; fondo.color = -1; fondo.isAntiAlias = true
        c.drawRoundRect(marco, 28f, 28f, fondo)
        if (qr != null) {
            // Cuadros de pixeles enteros: a medias se ven grises
            val cuadro = (lado / qr.lado).toInt().coerceAtLeast(1).toFloat()
            val x0 = marco.centerX() - cuadro * qr.lado / 2; val y0 = marco.centerY() - cuadro * qr.lado / 2
            fondo.color = 0xFF000000.toInt(); fondo.isAntiAlias = false
            for (y in 0 until qr.lado) for (x in 0 until qr.lado) if (qr[x, y]) c.drawRect(x0 + x * cuadro, y0 + y * cuadro, x0 + (x + 1) * cuadro, y0 + (y + 1) * cuadro, fondo)
        }
        c.texto(textoCodigo(codigo), 744f, 54f, 0xFFFFE8DE.toInt(), true, 0.08f)
        c.texto("Conéctate a mi Wi-Fi y léelo con Nepantla", 790f, 25f, 0xFFE8C9BC.toInt(), false)
        c.texto("Nepantla · Una app de México para el mundo", 860f, 21f, 0xFFB08F84.toInt(), false)
    }

    companion object {
        const val ESTALLIDO = 1.8f
        const val INVITACION_ANCHO = 720
        const val INVITACION_ALTO = 900
        private const val CUADROS = 30
    }

    // Las dos tardan: fuera del hilo principal
    fun invitacionPng(nombre: String, codigo: String?, qr: CuadrosQr): ByteArray {
        val b = Bitmap.createBitmap(INVITACION_ANCHO * 2, INVITACION_ALTO * 2, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { scale(2f, 2f); invitacion(this, 0.25f, nombre, codigo, qr) }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray().also { b.recycle() }
    }

    fun invitacionGif(nombre: String, codigo: String?, qr: CuadrosQr): ByteArray {
        val b = Bitmap.createBitmap(INVITACION_ANCHO, INVITACION_ALTO, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val pixeles = IntArray(INVITACION_ANCHO * INVITACION_ALTO)
        return GifAnimado.hacer(INVITACION_ANCHO, INVITACION_ALTO, CUADROS, (VUELTA_FIESTA * 1000 / CUADROS).toInt(), listOf(0xFFFFFF, 0x000000)) { i ->
            invitacion(c, i * VUELTA_FIESTA / CUADROS, nombre, codigo, qr)
            b.getPixels(pixeles, 0, INVITACION_ANCHO, 0, 0, INVITACION_ANCHO, INVITACION_ALTO)
            pixeles
        }.also { b.recycle() }
    }
}
