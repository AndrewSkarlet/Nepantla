package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCancionTest {
    private val s = 1_000_000_000L

    @Test
    fun esDeLaCancionElQueSeLlamaIgual() {
        listOf("Ana - Sol.mp4", "ana - sol.WEBM", "Ana - Sol.mkv").forEach { assertTrue(it, esVideoDeCancion(it, "Ana - Sol.opus")) }
        listOf("Ana - Sol.jpg", "Ana - Sol 2.mp4", "Sol.mp4", "Ana - Sol", ".mp4").forEach { assertFalse(it, esVideoDeCancion(it, "Ana - Sol.opus")) }
        // Con puntos en el nombre, solo cuenta el último
        assertTrue(esVideoDeCancion("01. Sr. Sol.mp4", "01. Sr. Sol.flac"))
        // Ni ella misma ni la portada animada del disco
        assertFalse(esVideoDeCancion("Sol.mp4", "Sol.mp4"))
        assertFalse(esVideoDeCancion("cover.mp4", "cover.mp3"))
        assertFalse(esVideoDeCancion(".mp4", ".opus"))
    }

    @Test
    fun elRelojSigueALaMusicaEntreUnaPosicionYOtra() {
        val r = RelojDeVideo()
        r.fijar(10_000, 1f, sonando = true, ahoraNs = 0)
        assertEquals(10_200_000, r.posicionUs(s / 5))
        // Una diferencia chica se corrige de a poco
        r.fijar(10_290, 1f, sonando = true, ahoraNs = s / 4)
        assertEquals(10_255_000, r.posicionUs(s / 4))
        // Mover la barra es de golpe, hacia adelante y hacia atrás
        r.fijar(60_000, 1f, sonando = true, ahoraNs = s / 2)
        assertEquals(60_000_000, r.posicionUs(s / 2))
        r.fijar(5_000, 1f, sonando = true, ahoraNs = s)
        assertEquals(5_000_000, r.posicionUs(s))
    }

    @Test
    fun elRelojRespetaLaVelocidadLaPausaYElSilencio() {
        val r = RelojDeVideo()
        r.fijar(1_000, 1.5f, sonando = true, ahoraNs = 0)
        assertEquals(1_750_000, r.posicionUs(s / 2))
        // Sin noticias no sigue solo
        assertEquals(2_500_000, r.posicionUs(20 * s))
        r.fijar(1_700, 1.5f, sonando = false, ahoraNs = s / 2)
        assertEquals(1_700_000, r.posicionUs(9 * s))
    }

    @Test
    fun saltaSoloCuandoNoAlcanzaDeOtraForma() {
        assertFalse(hayQueSaltar(10_000_000, 10_040_000, 9 * s))
        assertTrue(hayQueSaltar(3_000_000, 10_000_000, 0))
        assertFalse(hayQueSaltar(11_000_000, 10_000_000, 9 * s))
        assertTrue(hayQueSaltar(60_000_000, 10_000_000, 9 * s))
        // Recién saltó y viene corriendo desde el cuadro clave: si saltara otra vez, no llegaría nunca
        assertFalse(hayQueSaltar(60_000_000, 55_000_000, s))
    }

    @Test
    fun elVerticalLlenaYElHorizontalSeVeEntero() {
        val (x, y) = escalaDeVideoMusical(1080, 1920, 1080, 2400) // 9:16 en un teléfono de 9:20
        assertEquals(1f, y, 0.001f)
        assertEquals(1.25f, x, 0.001f)
        val (a, b) = escalaDeVideoMusical(1920, 1080, 1080, 2400)
        assertEquals(1f, a, 0.001f)
        assertEquals(607.5f / 2400, b, 0.001f)
        // En una pantalla acostada, al revés
        assertEquals(1f, escalaDeVideoMusical(1080, 1920, 2400, 1080).second, 0.001f)
        assertEquals(1f to 1f, escalaDeVideoMusical(0, 0, 100, 100))
    }
}
