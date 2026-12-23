package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Una canción con los campos que `cancion` no pone
internal fun pista(
    id: Long, titulo: String, album: String, minutos: Int = 3, tipo: String? = null, medio: String? = null, disco: Int = 0, pista: Int = 0, albumId: Long = 7,
    artista: String = "Ana", ruta: String? = null
): Cancion = cancion(id, titulo, artista, album, albumId).also { c ->
    for ((k, v) in mapOf("duracionMs" to minutos * 60_000L, "tipoLanzamiento" to tipo, "medio" to medio, "disco" to disco, "pista" to pista, "ruta" to ruta))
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
        // Android llama al álbum como la carpeta si el archivo no trae etiquetas
        fun suelta(artista: String) = pista(1, "tono", "Download", artista = artista, ruta = "/storage/emulated/0/Download/tono.mp3")
        assertEquals(TipoDisco.CANCION, tipo(listOf(suelta("Artista desconocido"), suelta("Artista desconocido"))))
        assertEquals(TipoDisco.SINGLE, tipo(listOf(suelta("Ana"))))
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

    // ---------- #3: vinilo, lados y discos ----------

    @Test fun `vinilo por la etiqueta o por los nombres`() {
        fun vinilo(medio: String? = null, album: String = "Luz", ruta: String? = "/storage/emulated/0/Music/Ana/Luz/01 c.flac") =
            esVinilo(album, listOf(pista(1, "c", album, medio = medio, ruta = ruta)))
        assertTrue(vinilo(medio = "12\" Vinyl"))
        assertTrue(vinilo(medio = "Vinilo"))
        assertTrue(vinilo(album = "Luz (VinylRip)"))
        assertTrue(vinilo(album = "Luz [LP Rip]"))
        assertTrue(vinilo(ruta = "/storage/emulated/0/Music/Luz [Vinilo]/01 c.flac"))
        assertTrue("la carpeta de arriba", vinilo(ruta = "/storage/emulated/0/Music/Luz needledrop/Lado A/01 c.flac"))
        assertTrue(vinilo(ruta = "primary:Music/Luz/01 c vinyl rip.ape"))
        assertFalse(vinilo())
        assertFalse(vinilo(medio = "CD"))
        assertFalse("«help ripe» no es «LP rip»", vinilo(album = "Help ripe"))
        assertFalse(vinilo(ruta = null))
        assertFalse("sin álbum, el nombre de una no marca al montón", vinilo(album = "Álbum desconocido", ruta = "/a/vinyl.mp3"))
    }

    @Test fun `la ruta de un archivo de una carpeta elegida`() {
        assertEquals("/storage/emulated/0/Music/a.ape", rutaDeArchivo("primary:Music/a.ape"))
        assertEquals("/storage/1A2B-3C4D/Music/a.ape", rutaDeArchivo("1A2B-3C4D:Music/a.ape"))
        assertEquals("/storage/emulated/0/a.mp3", rutaDeArchivo("/storage/emulated/0/a.mp3"))
        assertNull(rutaDeArchivo("content://x/y"))
        assertNull(rutaDeArchivo(null))
    }

    private fun titulos(t: List<TramoAlbum>) = t.map { it.titulo to it.pistas.map { c -> c.id } }

    @Test fun `con mas de un disco se agrupa por disco`() {
        val l = listOf(pista(1, "a", "Luz", disco = 2, pista = 1), pista(2, "b", "Luz", disco = 1, pista = 2), pista(3, "c", "Luz", pista = 1))
        assertEquals("sin número es el primero", listOf("Disco 1" to listOf(3L, 2L), "Disco 2" to listOf(1L)), titulos(tramosDeAlbum(l, false)))
        assertEquals(2, cuantosDiscos(l, false))
        assertEquals(listOf(3L, 2L, 1L), pistasEnOrden(l, false).map { it.id })
        assertTrue(tramosDeAlbum(l.filter { it.disco != 2 }, false).isEmpty())
        assertEquals(1, cuantosDiscos(l.filter { it.disco != 2 }, false))
    }

    @Test fun `un vinilo se agrupa por lado`() {
        val uno = listOf(pista(1, "B1 Fin", "Luz"), pista(2, "A2 - Dos", "Luz"), pista(3, "A1", "Luz"))
        assertEquals(listOf("Lado A" to listOf(3L, 2L), "Lado B" to listOf(1L)), titulos(tramosDeAlbum(uno, true)))
        assertEquals(1, cuantosDiscos(uno, true))
        assertTrue("si no es vinilo, no", tramosDeAlbum(uno, false).isEmpty())
        // Por el nombre del archivo, y dos discos por la letra
        val dos = listOf("A1", "A10", "A2", "B1", "C1").mapIndexed { i, n -> pista(i + 1L, "tema $i", "Luz", ruta = "/m/Luz/$n. tema.flac") }
        assertEquals(
            listOf("Disco 1 · Lado A" to listOf(1L, 3L, 2L), "Disco 1 · Lado B" to listOf(4L), "Disco 2 · Lado C" to listOf(5L)), titulos(tramosDeAlbum(dos, true))
        )
        assertEquals(2, cuantosDiscos(dos, true))
    }

    @Test fun `en un vinilo manda el disco del archivo, y sin todos los lados se agrupa por disco`() {
        val l = listOf(pista(1, "A1", "Luz", disco = 1), pista(2, "B1", "Luz", disco = 1), pista(3, "A1", "Luz", disco = 2), pista(4, "B1", "Luz", disco = 2))
        assertEquals(listOf("Disco 1 · Lado A", "Disco 1 · Lado B", "Disco 2 · Lado A", "Disco 2 · Lado B"), tramosDeAlbum(l, true).map { it.titulo })
        val mezcla = l + pista(5, "Extra", "Luz", disco = 2)
        assertEquals(listOf("Disco 1", "Disco 2"), tramosDeAlbum(mezcla, true).map { it.titulo })
        assertNull(lugarEnVinilo(pista(9, "Amanecer", "Luz")))
        assertNull(lugarEnVinilo(pista(9, "A100", "Luz")))
    }

    @Test fun `el separador lleva el icono de lo que es`() {
        assertEquals(R.drawable.ic_album, iconoDeDisco(vinilo = false))
        assertEquals(R.drawable.ic_vinyl, iconoDeDisco(vinilo = true))
    }
}
