package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.27.0: el número de disco, en el orden del álbum y en el crossfade
class DiscoTest {
    @Test
    fun un_album_de_varios_discos_va_por_disco() {
        fun c(id: Long, disco: Int, pista: Int) = cancion(id, "c$id", "Ana", "Doble", 7).also {
            for ((k, v) in mapOf("disco" to disco, "pista" to pista)) Cancion::class.java.getDeclaredField(k).apply { isAccessible = true }.set(it, v)
        }
        val album = listOf(c(1, 2, 1), c(2, 1, 2), c(3, 1, 1), c(4, 2, 2), c(5, 0, 3), c(6, 1, 0))
        // Sin disco cuenta como el primero; sin número, al final de su disco
        assertEquals(listOf(3L, 2L, 5L, 6L, 1L, 4L), ordenarPistasDeAlbum(album).map { it.id })
        assertEquals(listOf(3L, 2L, 5L, 6L, 1L, 4L), ordenarCanciones(album, CriterioOrden.ORIGINAL_ALBUM, emptyMap(), emptyMap(), emptyList()).map { it.id })
    }

    @Test
    fun al_pasar_de_disco_tampoco_hay_crossfade() {
        fun lugar(disco: Int, pista: Int) = LugarEnAlbum("id:7", lugarEnDisco(disco, pista))
        assertTrue(sonSeguidasDeAlbum(lugar(1, 12), lugar(2, 1)))
        assertTrue(sonSeguidasDeAlbum(lugar(2, 1), lugar(2, 2)))
        assertTrue("a una le falta el disco", sonSeguidasDeAlbum(lugar(0, 3), lugar(1, 4)))
        assertFalse(sonSeguidasDeAlbum(lugar(1, 3), lugar(2, 4)))
        assertFalse(sonSeguidasDeAlbum(lugar(1, 12), lugar(3, 1)))
        assertFalse(sonSeguidasDeAlbum(lugar(1, 0), lugar(1, 1)))
    }
}
