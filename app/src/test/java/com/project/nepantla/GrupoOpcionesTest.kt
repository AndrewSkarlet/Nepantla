package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Las píldoras de Ajustes: ninguna se corta
class GrupoOpcionesTest {
    @Test
    fun cadaFilaCabeEntera() {
        assertEquals(listOf(3), repartirEnFilas(listOf(30, 30, 28), 100, 6))
        assertEquals(listOf(2, 1), repartirEnFilas(listOf(30, 30, 29), 100, 6)) // con los huecos ya no caben tres
        assertEquals(listOf(1, 1), repartirEnFilas(listOf(100, 100), 100, 6))
        assertEquals(emptyList<Int>(), repartirEnFilas(emptyList(), 100, 6))
    }

    @Test
    fun noSePierdeNinguna() {
        val anchos = listOf(120, 90, 60, 60, 80, 95, 110, 70, 65, 50)
        val filas = repartirEnFilas(anchos, 330, 6)
        assertEquals(anchos.size, filas.sum())
        var i = 0
        filas.forEach { n -> assertTrue(anchos.subList(i, i + n).sum() + 6 * (n - 1) <= 330); i += n }
    }

    @Test
    fun enUnaFilaTodasMidenLoMismoSiCaben() {
        assertEquals(listOf(48, 48), anchosDeFila(listOf(20, 48), 100, 4))
        // La larga no cabe en la mitad: conserva su ancho y lo que sobra se reparte
        assertEquals(listOf(28, 68), anchosDeFila(listOf(20, 60), 100, 4))
        assertEquals(listOf(100), anchosDeFila(listOf(30), 100, 4))
        assertEquals(emptyList<Int>(), anchosDeFila(emptyList(), 100, 4))
    }
}
