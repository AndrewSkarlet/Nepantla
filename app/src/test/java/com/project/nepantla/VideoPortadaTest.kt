package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Interfaz 1.2.0 #16: cover.mp4 como portada animada
class VideoPortadaTest {
    @Test
    fun soloCoverMp4() {
        assertTrue(esVideoDePortada("cover.mp4"))
        assertTrue(esVideoDePortada("Cover.MP4"))
        listOf("cover.jpg", "cover.mp4.part", "mi cover.mp4", ".cover.mp4", "01 - cover.mp4").forEach { assertFalse(it, esVideoDePortada(it)) }
        // Y no se confunde con la imagen de la carpeta
        assertEquals("cover.jpg", elegirPortadaDeCarpeta(listOf("cover.mp4", "cover.jpg")))
        assertEquals(null, elegirPortadaDeCarpeta(listOf("cover.mp4")))
    }

    @Test
    fun llenaLaVistaSinDeformarse() {
        // 664×886 en una vista de 1440×1800: sobra alto, así que el ancho queda justo
        val (x, y) = escalaParaLlenar(664, 886, 1440, 1800)
        assertEquals(1f, x, 0.001f)
        assertTrue(y > 1f)
        assertEquals(664f / 886f, 1440 * x / (1800 * y), 0.001f) // conserva la proporción
        // Un cuadrado en una vista vertical: se recortan los lados
        val (a, b) = escalaParaLlenar(500, 500, 1000, 1250)
        assertEquals(1.25f, a, 0.001f)
        assertEquals(1f, b, 0.001f)
        assertEquals(1f to 1f, escalaParaLlenar(0, 0, 100, 100))
    }

    @Test
    fun laPosicionDaLaVuelta() {
        assertEquals(3L, posicionEnBucle(3, 10))
        assertEquals(0L, posicionEnBucle(10, 10))
        assertEquals(7L, posicionEnBucle(37, 10))
        assertEquals(0L, posicionEnBucle(37, 0)) // sin duración conocida todavía
    }

    // Sin esto, los cuadros se formaban mientras la interfaz estaba ocupada y el video se congelaba
    @Test
    fun soloSeMandaUnCuadroCuandoLaVistaYaTomoElAnterior() {
        assertEquals(PasoVideo.ESPERAR, pasoDelCuadro(20, anteriorTomado = true))
        assertEquals(PasoVideo.DIBUJAR, pasoDelCuadro(1, anteriorTomado = true))
        assertEquals(PasoVideo.DIBUJAR, pasoDelCuadro(-100, anteriorTomado = true))
        assertEquals(PasoVideo.ESPERAR, pasoDelCuadro(-10, anteriorTomado = false))
        assertEquals(PasoVideo.SALTAR, pasoDelCuadro(-40, anteriorTomado = false))
    }
}
