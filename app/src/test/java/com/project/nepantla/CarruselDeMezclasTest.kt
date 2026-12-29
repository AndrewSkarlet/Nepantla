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

    // La de enfrente mide 300, la que asoma 48 y entre ellas hay 8
    private fun lugar(p: Float) = lugarDeTarjeta(p, 300f, 48f, 8f)

    @Test fun `quietas, la de enfrente va completa, la siguiente se asoma y las demas no se ven`() {
        assertEquals(LugarDeTarjeta(0f, 300f), lugar(0f))
        assertEquals(LugarDeTarjeta(308f, 48f), lugar(1f))
        assertEquals(0f, lugar(-1f).ancho)
        assertEquals(0f, lugar(2f).ancho)
        assertEquals(0f, lugar(-3f).ancho)
    }

    @Test fun `a medio camino llenan lo mismo, sin encimarse`() {
        for (paso in 1..9) {
            val f = paso / 10f
            val (sale, entra, asoma) = listOf(lugar(-f), lugar(1 - f), lugar(2 - f))
            assertEquals("a $f", entra.x, sale.x + sale.ancho + 8f, 0.01f)
            assertEquals("a $f", asoma.x, entra.x + entra.ancho + 8f, 0.01f)
            if (asoma.ancho > 0) assertEquals("a $f", 356f, asoma.x + asoma.ancho, 0.01f)
        }
    }

    @Test fun `el texto de dos tarjetas no se ve a la vez`() {
        assertEquals(1f, textoVisible(0f))
        for (paso in 0..20) assertTrue(textoVisible(-paso / 20f) * textoVisible(1 - paso / 20f) == 0f)
        assertEquals("quieta, solo la portada", 1f, tiraVisible(1f))
    }

    @Test fun `la mezcla de hoy se puede abrir como lista`() {
        PlaylistsAutomaticas.deHoy = lista(7, 8)
        assertEquals(listOf(7L, 8L), PlaylistsAutomaticas.canciones(LISTA_DE_HOY)!!.map { it.id })
        assertEquals("Mezcla de hoy", tituloDeLista(LISTA_DE_HOY))
        assertEquals("en su orden, no por título", CriterioOrden.PERSONALIZADO, ordenInicialDeAutomatica(LISTA_DE_HOY))
        PlaylistsAutomaticas.deHoy = emptyList()
    }
}
