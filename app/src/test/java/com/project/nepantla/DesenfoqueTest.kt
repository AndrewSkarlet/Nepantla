package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// El fondo borroso detrás de cover.mp4: se calcula una vez en la miniatura
class DesenfoqueTest {
    private fun gris(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    @Test
    fun unColorParejoNoCambia() {
        val p = IntArray(20 * 10) { gris(120) }
        desenfocarPixeles(p, 20, 10, 3)
        assertTrue(p.all { it == gris(120) }) // tampoco en las orillas
    }

    @Test
    fun repartePorIgualEnLasDosDirecciones() {
        val n = 21
        val p = IntArray(n * n) { gris(0) }.also { it[10 * n + 10] = gris(255) }
        desenfocarPixeles(p, n, n, 1)
        fun v(x: Int, y: Int) = p[y * n + x] and 0xFF
        assertTrue(v(10, 10) in 1..80)
        assertEquals(v(9, 10), v(11, 10)); assertEquals(v(10, 9), v(10, 11)); assertEquals(v(9, 10), v(10, 9))
        assertEquals(0, v(0, 0))
    }

    @Test
    fun elRadioCreceConLaDesviacion() {
        assertEquals(1, radioDePasada(0f))
        assertTrue(radioDePasada(3.6f) in 3..4)
        assertTrue(radioDePasada(8f) > radioDePasada(4f))
    }
}
