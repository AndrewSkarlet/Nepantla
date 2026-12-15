package com.project.nepantla.artistas

import com.project.nepantla.agruparAlbumes
import com.project.nepantla.cancion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscografiaTest {
    private var n = 1L
    private fun pistas(album: String, albumId: Long, cuantas: Int, artista: String = "X", dueno: String? = "X") =
        (1..cuantas).map { cancion(n++, "$album $it", artista, album, albumId, dueno) }

    private fun grupos(vararg lotes: List<com.project.nepantla.Cancion>) = agruparAlbumes(lotes.toList().flatten())

    @Test fun `el nombre manda sobre la cantidad de pistas`() {
        val g = grupos(
            pistas("Hit - Single", 1, 5), pistas("Mini EP", 2, 2), pistas("Disco (Single)", 3, 12),
            pistas("Algo [EP]", 4, 9)
        )
        val tipos = g.associate { it.nombre to ClasificadorLanzamientos.tipo(it) }
        assertEquals(TipoLanzamiento.SENCILLO, tipos["Hit - Single"])
        assertEquals(TipoLanzamiento.EP, tipos["Mini EP"])
        assertEquals(TipoLanzamiento.SENCILLO, tipos["Disco (Single)"])
        assertEquals(TipoLanzamiento.EP, tipos["Algo [EP]"])
    }

    @Test fun `sin pistas en el nombre se infiere por cantidad`() {
        val g = grupos(pistas("Uno", 1, 1), pistas("Tres", 2, 3), pistas("Cuatro", 3, 4), pistas("Siete", 4, 7), pistas("Ocho", 5, 8))
        val t = g.associate { it.nombre to ClasificadorLanzamientos.tipo(it) }
        assertEquals(TipoLanzamiento.SENCILLO, t["Uno"])
        assertEquals(TipoLanzamiento.SENCILLO, t["Tres"])
        assertEquals(TipoLanzamiento.EP, t["Cuatro"])
        assertEquals(TipoLanzamiento.EP, t["Siete"])
        assertEquals(TipoLanzamiento.ALBUM, t["Ocho"])
    }

    @Test fun `una palabra que contiene ep o single no se confunde con la marca`() {
        val g = grupos(pistas("Deep Purple", 1, 10), pistas("Singles Going Steady", 2, 10), pistas("Sleep", 3, 10))
        assertTrue(g.all { ClasificadorLanzamientos.tipo(it) == TipoLanzamiento.ALBUM })
    }

    @Test fun `la discografia separa y ordena por tipo`() {
        val g = grupos(pistas("Beta", 1, 10), pistas("Alfa", 2, 10), pistas("Sencillo - Single", 3, 1), pistas("Corto", 4, 5))
        val d = ClasificadorLanzamientos.clasificar(g)
        assertEquals(listOf("Alfa", "Beta"), d.albumes.map { it.nombre })
        assertEquals(listOf("Corto"), d.eps.map { it.nombre })
        assertEquals(listOf("Sencillo - Single"), d.sencillos.map { it.nombre })
        assertEquals(4, d.total)
    }

    @Test fun `sin reproducciones no se inventa popularidad`() {
        val lista = listOf(
            cancion(1, "Zeta", "X", "A", 1), cancion(2, "Alfa", "X", "A", 1), cancion(3, "Medio", "X", "A", 1)
        )
        val p = CancionesPopulares.de(lista, emptyMap())
        assertFalse(p.conReproducciones)
        assertEquals(listOf("Alfa", "Medio", "Zeta"), p.canciones.map { it.titulo }) // orden de la biblioteca
    }

    @Test fun `con reproducciones se ordena por veces y solo entran las escuchadas`() {
        val lista = (1L..8L).map { cancion(it, "T$it", "X", "A", 1) }
        val p = CancionesPopulares.de(lista, mapOf(3L to 10, 5L to 7, 1L to 7, 2L to 0), limite = 3)
        assertTrue(p.conReproducciones)
        assertEquals(listOf(3L, 1L, 5L), p.canciones.map { it.id }) // 7 contra 7: por título T1 antes que T5
    }

    @Test fun `una lista vacia no falla`() {
        assertTrue(CancionesPopulares.de(emptyList(), emptyMap()).canciones.isEmpty())
        assertEquals(0, ClasificadorLanzamientos.clasificar(emptyList()).total)
    }
}
