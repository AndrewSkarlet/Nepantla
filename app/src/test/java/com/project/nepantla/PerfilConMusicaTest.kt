package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PerfilConMusicaTest {
    @Test
    fun `las barras son iguales de los dos lados`() {
        val n = BANDAS_VISUALES * 2
        (0 until n).forEach { assertEquals(bandaDeBarra(it), bandaDeBarra(n - 1 - it)) }
        assertEquals((0 until BANDAS_VISUALES).toSet(), (0 until n).map(::bandaDeBarra).toSet())
    }

    @Test
    fun `las cifras no cuentan como cancion la que ya no esta`() {
        val c = cifrasDe(mapOf(1L to Escucha(3, 100), 2L to Escucha(1, 50), 9L to Escucha(2, 30)), setOf(1, 2, 3))
        assertEquals(CifrasDeEscucha(3, 6, 2), c)
    }

    @Test
    fun `el color sube contra el mejor mes`() {
        assertEquals(0.5f, llenoContra(10, 20), 0f)
        assertEquals(1f, llenoContra(20, 20), 0f)
        assertEquals(0f, llenoContra(0, 0), 0f)
        val meses = listOf(CifrasDeEscucha(10, 1, 1), CifrasDeEscucha(20, 1, 1))
        assertEquals("Es tu mejor mes hasta ahora.", textoDeMejorMes(meses[1], meses, 0))
        assertEquals("El color sube conforme te acercas a tu mejor mes.", textoDeMejorMes(meses[0], meses, 1))
        // Con un solo mes, o con «Todo», no hay contra qué
        assertNull(textoDeMejorMes(meses[0], meses.take(1), 0))
        assertNull(textoDeMejorMes(meses[1], meses, 2))
    }

    @Test
    fun `la imagen dice de que mes es`() {
        assertEquals("Diciembre de 2026", textoDePeriodo(0, "2026-12"))
        assertEquals("Desde que uso Nepantla", textoDePeriodo(2, "2026-12"))
    }

    @Test
    fun `siempre queda algo que enseñar, y lo que no cabe se achica`() {
        val una = setOf(ParteDelPerfil.CIFRAS)
        assertEquals(una, conParte(una, ParteDelPerfil.CIFRAS))
        assertEquals(una, conParte(una + ParteDelPerfil.NOMBRE, ParteDelPerfil.NOMBRE))
        assertEquals(1f, escalaQueCabe(listOf(100f, 100f), 10f, 300f), 0f)
        assertEquals(0.5f, escalaQueCabe(listOf(100f, 100f), 200f, 200f), 1e-6f)
    }
}
