package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Una canción con los campos que `cancion` no pone
internal fun pista(
    id: Long, titulo: String, album: String, minutos: Int = 3, tipo: String? = null, medio: String? = null, disco: Int = 0, pista: Int = 0, albumId: Long = 7,
    artista: String = "Ana"
): Cancion = cancion(id, titulo, artista, album, albumId).also { c ->
    for ((k, v) in mapOf("duracionMs" to minutos * 60_000L, "tipoLanzamiento" to tipo, "medio" to medio, "disco" to disco, "pista" to pista))
        Cancion::class.java.getDeclaredField(k).apply { isAccessible = true }.set(c, v)
}

class MarcasAlbumTest {
    private fun disco(cuantas: Int, minutos: Int = 3, tipo: String? = null, album: String = "Luz") =
        (1..cuantas).map { pista(it.toLong(), "c$it", album, minutos, tipo) }

    private fun tipo(pistas: List<Cancion>) = tipoDeDisco(pistas.first().album, pistas)

    @Test fun `la etiqueta del archivo manda`() {
        assertEquals(TipoDisco.ALBUM, tipo(disco(2, tipo = "album")))
        assertEquals(TipoDisco.ALBUM, tipo(disco(2, tipo = "Album; Live")))
        assertEquals(TipoDisco.SINGLE, tipo(disco(12, tipo = "single")))
        assertEquals(TipoDisco.EP, tipo(disco(9, tipo = "EP")))
        assertEquals("también sobre el nombre", TipoDisco.ALBUM, tipo(disco(2, tipo = "album", album = "Luz - Single")))
        assertEquals("y sobre «Canción»", TipoDisco.SINGLE, tipo(listOf(pista(1, "Luz", "Luz", tipo = "single"))))
        // Le falta a una: vale la de las demás
        assertEquals(TipoDisco.EP, tipo(listOf(pista(1, "a", "Luz"), pista(2, "b", "Luz", tipo = "ep"))))
    }

    @Test fun `una etiqueta que no dice cual es no cuenta`() {
        assertNull(tipoDeEtiqueta("compilation"))
        assertNull(tipoDeEtiqueta(""))
        assertNull(tipoDeEtiqueta(null))
        assertEquals(TipoDisco.EP, tipo(disco(5, tipo = "soundtrack")))
    }

    @Test fun `cancion es la que no tiene album o la unica de uno que se llama como ella`() {
        assertEquals(TipoDisco.CANCION, tipo(disco(1, album = "")))
        assertEquals(TipoDisco.CANCION, tipo(disco(20, album = "Álbum desconocido")))
        assertEquals(TipoDisco.CANCION, tipo(listOf(pista(1, "Quién", "quien "))))
        assertEquals(TipoDisco.SINGLE, tipo(listOf(pista(1, "Quién", "Otro"))))
        assertEquals("con dos ya no es una canción", TipoDisco.SINGLE, tipo(listOf(pista(1, "Luz", "Luz"), pista(2, "Luz (remix)", "Luz"))))
    }

    @Test fun `por cantidad y duracion`() {
        assertEquals(TipoDisco.SINGLE, tipo(disco(1)))
        assertEquals(TipoDisco.SINGLE, tipo(disco(3)))
        assertEquals(TipoDisco.EP, tipo(disco(4)))
        assertEquals(TipoDisco.EP, tipo(disco(6)))
        assertEquals(TipoDisco.ALBUM, tipo(disco(7)))
        assertEquals("media hora justa ya es un álbum", TipoDisco.ALBUM, tipo(disco(3, minutos = 10)))
        assertEquals(TipoDisco.ALBUM, tipo(disco(5, minutos = 6)))
        assertEquals(TipoDisco.SINGLE, tipo(disco(1, minutos = 29)))
    }

    @Test fun `en la cuadricula solo se marca lo que no es un album`() {
        assertEquals("Single", MarcasAlbum(TipoDisco.SINGLE).sobrePortada)
        assertEquals("EP", MarcasAlbum(TipoDisco.EP).sobrePortada)
        assertNull(MarcasAlbum(TipoDisco.ALBUM).sobrePortada)
        assertNull(MarcasAlbum(TipoDisco.CANCION).sobrePortada)
    }

    @Test fun `el album en comun de lo elegido`() {
        val a = pista(1, "a", "Luz", albumId = 1); val b = pista(2, "b", "Luz", albumId = 1); val c = pista(3, "c", "Luz", albumId = 2)
        assertEquals(a.identidadAlbum, albumEnComun(listOf(a, b)))
        assertNull("mismo nombre, otro álbum", albumEnComun(listOf(a, c)))
        assertNull(albumEnComun(emptyList()))
    }
}
