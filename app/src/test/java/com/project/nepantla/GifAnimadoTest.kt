package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.AlphaComposite
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.math.abs

class GifAnimadoTest {
    // Lee cada cuadro con el lector de Java, y los pone uno sobre otro como hace quien lo muestra
    private fun leer(gif: ByteArray, ancho: Int, alto: Int): List<BufferedImage> {
        val lector = ImageIO.getImageReadersByFormatName("gif").next()
        lector.input = ImageIO.createImageInputStream(ByteArrayInputStream(gif))
        val lienzo = BufferedImage(ancho, alto, BufferedImage.TYPE_INT_ARGB)
        return (0 until lector.getNumImages(true)).map { i ->
            val d = lector.getImageMetadata(i).getAsTree("javax_imageio_gif_image_1.0").childNodes.item(0).attributes
            val g = lienzo.createGraphics().apply { composite = AlphaComposite.SrcOver }
            g.drawImage(lector.read(i), d.getNamedItem("imageLeftPosition").nodeValue.toInt(), d.getNamedItem("imageTopPosition").nodeValue.toInt(), null)
            g.dispose()
            BufferedImage(ancho, alto, BufferedImage.TYPE_INT_ARGB).also { c -> c.createGraphics().apply { drawImage(lienzo, 0, 0, null); dispose() } }
        }
    }

    @Test fun seLeeIgualYElBlancoYElNegroSonExactos() {
        val w = 97; val h = 61
        val azar = java.util.Random(5)
        val ruido = IntArray(w * h) { azar.nextInt(0x1000000) }
        // Un degradado, una esquina en blanco y negro como un QR, y una franja de ruido que obliga a vaciar la tabla
        fun cuadro(i: Int) = IntArray(w * h) { k ->
            val x = k % w; val y = k / w
            when {
                x < 20 && y < 20 -> if ((x + y) % 2 == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
                y > 40 -> ruido[k] or (0xFF shl 24)
                x in i * 10 + 22..i * 10 + 28 -> 0xFFED93B0.toInt()
                else -> (0xFF shl 24) or (x * 2 shl 16) or (y * 3 shl 8) or 40
            }
        }
        val gif = GifAnimado.hacer(w, h, 5, 100, listOf(0xFFFFFF, 0), ::cuadro)
        val l = leer(gif, w, h)
        assertEquals(5, l.size)
        for (i in 0 until 5) {
            val c = cuadro(i); var peor = 0
            for (k in c.indices) {
                val x = k % w; val y = k / w; val p = l[i].getRGB(x, y)
                if (x < 20 && y < 20) assertEquals(c[k], p)
                else if (y <= 40) peor = maxOf(peor, abs((p shr 16 and 255) - (c[k] shr 16 and 255)), abs((p shr 8 and 255) - (c[k] shr 8 and 255)))
            }
            assertTrue("Cuadro $i: $peor", peor < 70)
        }
    }

    @Test fun loQueNoCambiaNoPesa() {
        val w = 300; val h = 300; val azar = java.util.Random(1)
        val fondo = IntArray(w * h) { azar.nextInt(0x1000000) }
        fun peso(n: Int) = GifAnimado.hacer(w, h, n, 80) { fondo }.size
        assertTrue(peso(10) - peso(1) < 500)
    }
}
