package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarruselDeMezclasTest {
    private fun lista(vararg ids: Long) = ids.map { cancion(it, "T$it", "Artista $it", "Álbum $it") }
    private val todas = PlaylistAutomatica.entries.associateWith { lista(it.ordinal * 10L + 1, it.ordinal * 10L + 2) }

    @Test fun `la de hoy va primero y detras las que se arman solas`() {
        val m = mezclasDeInicio(lista(100, 101), todas, dia = 0)
        assertEquals("Mezcla de hoy", m.first().titulo)
        assertEquals(5, m.size)
        assertEquals("sin repetir", 5, m.map { it.clave }.toSet().size)
    }

    @Test fun `con poca musica queda solo la de hoy, y sin musica ninguna`() {
        assertEquals(listOf(LISTA_DE_HOY), mezclasDeInicio(lista(1), emptyMap(), 5).map { it.clave })
        assertTrue(mezclasDeInicio(emptyList(), emptyMap(), 5).isEmpty())
    }

    @Test fun `cada dia empiezan por otra, tambien con una fecha negativa`() {
        val hoy = lista(100)
        assertNotEquals(mezclasDeInicio(hoy, todas, 1)[1].clave, mezclasDeInicio(hoy, todas, 2)[1].clave)
        assertEquals(5, mezclasDeInicio(hoy, todas, -3).size)
    }

    @Test fun `los artistas, sin repetirlos`() {
        assertEquals("Artista 1", artistasDeMezcla(lista(1, 1)))
        assertEquals("Artista 1, Artista 2", artistasDeMezcla(lista(1, 2)))
        assertEquals("Artista 1, Artista 2 y más", artistasDeMezcla(lista(1, 2, 3)))
    }

    @Test fun `la muesca conserva su medida con cualquier ancho`() {
        assertTrue(trazoConMuesca(296f).startsWith("M28 0H268.00A28 28 0 0 1 296.00 28V145.85A10 10 0 0 1 281.96 155A47 47 0 0 0 219.60 216.1"))
        assertTrue(trazoConMuesca(340f).contains("A10 10 0 0 1 254.40 230H28"))
    }

    @Test fun `la mezcla de hoy se puede abrir como lista`() {
        PlaylistsAutomaticas.deHoy = lista(7, 8)
        assertEquals(listOf(7L, 8L), PlaylistsAutomaticas.canciones(LISTA_DE_HOY)!!.map { it.id })
        assertEquals("Mezcla de hoy", tituloDeLista(LISTA_DE_HOY))
        assertEquals("en su orden, no por título", CriterioOrden.PERSONALIZADO, ordenInicialDeAutomatica(LISTA_DE_HOY))
        PlaylistsAutomaticas.deHoy = emptyList()
    }
}
