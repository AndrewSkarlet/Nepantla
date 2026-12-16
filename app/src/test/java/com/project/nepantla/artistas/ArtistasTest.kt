package com.project.nepantla.artistas

import com.project.nepantla.agruparAlbumes
import com.project.nepantla.cancion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistasTest {

    private var siguiente = 1L

    private fun c(titulo: String, artista: String, album: String, albumId: Long, artistaAlbum: String? = null) =
        cancion(siguiente++, titulo, artista, album, albumId = albumId, artistaAlbum = artistaAlbum)

    private fun agrupar(canciones: List<com.project.nepantla.Cancion>, correcciones: CorreccionesArtistas = SinCorrecciones) =
        agruparArtistas(canciones, agruparAlbumes(canciones), correcciones)

    private fun BibliotecaArtistas.nombres() = artistas.map { it.nombre }
    private fun BibliotecaArtistas.por(nombre: String) =
        artistas.firstOrNull { it.clave == NombresArtista.clave(nombre) }
    private fun Artista.idsCanciones() = canciones.map { it.id }.sorted()

    @Test fun `canciones del mismo artista se agrupan en una sola entrada`() {
        val lista = listOf(
            c("A", "Queen", "Uno", 1), c("B", "Queen", "Uno", 1), c("C", "Queen", "Dos", 2)
        )
        val bib = agrupar(lista)
        assertEquals(listOf("Queen"), bib.nombres())
        assertEquals(3, bib.por("Queen")!!.canciones.size)
    }

    @Test fun `mayusculas y acentos no duplican al artista`() {
        val lista = listOf(
            c("A", "Beyoncé", "Lemonade", 1), c("B", "BEYONCÉ", "Lemonade", 1),
            c("C", "beyonce", "Renaissance", 2), c("D", "Beyoncé", "Renaissance", 2)
        )
        val bib = agrupar(lista)
        assertEquals(1, bib.artistas.size)
        // Se muestra la grafía más frecuente
        assertEquals("Beyoncé", bib.artistas.single().nombre)
        assertEquals(4, bib.artistas.single().canciones.size)
    }

    @Test fun `los albumes se agrupan por Album Artist y las pistas conservan su crédito`() {
        val lista = listOf(
            c("Intro", "Queen", "Jazz", 1, artistaAlbum = "Queen"),
            c("Don't Stop Me Now", "Queen", "Jazz", 1, artistaAlbum = "Queen"),
            c("Duo", "Queen & David Bowie", "Jazz", 1, artistaAlbum = "Queen")
        )
        val queen = agrupar(lista).por("Queen")!!
        assertEquals(1, queen.albumes.size)
        assertEquals(3, queen.canciones.size)
        // La colaboración no crea artistas nuevos
        assertEquals(1, agrupar(lista).artistas.size)
    }

    @Test fun `el album pertenece al Album Artist aunque cada pista tenga otro Artist`() {
        val lista = listOf(
            c("A", "Daft Punk", "Random Access Memories", 1, artistaAlbum = "Daft Punk"),
            c("B", "Daft Punk feat. Pharrell Williams", "Random Access Memories", 1, artistaAlbum = "Daft Punk"),
            c("Otra", "Pharrell Williams", "In My Mind", 2)
        )
        val bib = agrupar(lista)
        val daft = bib.por("Daft Punk")!!
        assertEquals(1, daft.albumes.size)
        assertEquals(2, daft.canciones.size)
        assertEquals(2, bib.artistas.size)
    }

    @Test fun `un artista invitado conocido recibe la cancion en Aparece en sin duplicarse`() {
        val lista = listOf(
            c("Hit", "Drake feat. Rihanna", "Take Care", 1, artistaAlbum = "Drake"),
            c("Otra", "Drake", "Take Care", 1, artistaAlbum = "Drake"),
            c("Diamonds", "Rihanna", "Unapologetic", 2)
        )
        val bib = agrupar(lista)
        val rihanna = bib.por("Rihanna")!!
        val drake = bib.por("Drake")!!
        assertEquals(2, drake.canciones.size)
        // Rihanna encuentra en su perfil su canción propia y también la de Drake (tiene crédito en ella)
        assertEquals(2, rihanna.canciones.size)
        assertEquals(1, rihanna.apareceEn.size)
        assertEquals("Hit", rihanna.apareceEn.single().titulo)
        assertEquals(listOf("Drake", "Rihanna"), bib.nombres())
        assertNull(bib.por("Drake feat. Rihanna"))
    }

    @Test fun `un invitado desconocido no crea un artista nuevo`() {
        val lista = listOf(
            c("Hit", "Solista feat. Alguien Raro", "Disco", 1, artistaAlbum = "Solista"),
            c("Otra", "Solista", "Disco", 1, artistaAlbum = "Solista")
        )
        val bib = agrupar(lista)
        assertEquals(listOf("Solista"), bib.nombres())
        assertEquals(2, bib.por("Solista")!!.canciones.size)
    }

    @Test fun `no se parten nombres con comas o ampersand cuando son un solo artista`() {
        val lista = listOf(
            c("Boogie", "Earth, Wind & Fire", "That's the Way", 1, artistaAlbum = "Earth, Wind & Fire"),
            c("September", "Earth, Wind & Fire", "That's the Way", 1, artistaAlbum = "Earth, Wind & Fire"),
            c("Yonkers", "Tyler, The Creator", "Goblin", 2, artistaAlbum = "Tyler, The Creator"),
            // Existen artistas llamados como sus fragmentos: igual no deben absorber al grupo
            c("Solo", "Fire", "Otro", 3), c("Solo2", "Earth", "Otro", 3), c("Solo3", "Wind", "Otro", 3)
        )
        val bib = agrupar(lista)
        val tyler = bib.por("Tyler, The Creator")
        assertNotNull(tyler)
        assertEquals(1, tyler!!.canciones.size)
        assertNull(bib.por("Tyler"))
        assertNull(bib.por("The Creator"))
        val ewf = bib.por("Earth, Wind & Fire")!!
        assertEquals(2, ewf.canciones.size)
        // Los otros artistas no heredan sus canciones
        val deFire = (bib.por("Fire")!!.canciones + bib.por("Fire")!!.apareceEn).map { it.titulo }
        assertFalse("Boogie" in deFire || "September" in deFire)
        assertEquals(listOf("Solo"), bib.por("Fire")!!.canciones.map { it.titulo })
    }

    @Test fun `Various Artists no es un artista y sus pistas cuelgan de cada interprete`() {
        val lista = listOf(
            c("Uno", "Artista A", "Éxitos 2020", 1, artistaAlbum = "Various Artists"),
            c("Dos", "Artista B", "Éxitos 2020", 1, artistaAlbum = "Various Artists"),
            c("Tres", "Artista A", "Mi disco", 2, artistaAlbum = "Artista A")
        )
        val bib = agrupar(lista)
        assertEquals(listOf("Artista A", "Artista B"), bib.nombres())
        assertNull(bib.por("Various Artists"))
        val a = bib.por("Artista A")!!
        assertEquals(2, a.canciones.size)
        assertEquals(1, a.albumes.size)               // solo su disco; la recopilación no es suya
        assertEquals(listOf("Uno"), a.apareceEn.map { it.titulo })
        assertEquals(listOf("Dos"), bib.por("Artista B")!!.apareceEn.map { it.titulo })
        assertTrue(bib.por("Artista B")!!.albumes.isEmpty())
    }

    @Test fun `variantes de Various Artists y pistas acreditadas a Varios no crean artistas`() {
        val lista = listOf(
            c("Uno", "Varios Artistas", "Mix", 1, artistaAlbum = "Varios Artistas"),
            c("Dos", "VA", "Mix2", 2, artistaAlbum = "V.A."),
            c("Tres", "Real", "Mix", 1, artistaAlbum = "Varios Artistas")
        )
        val bib = agrupar(lista)
        assertEquals(listOf("Real"), bib.nombres())
    }

    @Test fun `un album sin Album Artist de varios interpretes es una recopilacion`() {
        val lista = listOf(
            c("Uno", "Alfa", "Compilado", 1), c("Dos", "Beta", "Compilado", 1)
        )
        val bib = agrupar(lista)
        assertTrue(bib.por("Alfa")!!.albumes.isEmpty())
        assertTrue(bib.por("Beta")!!.albumes.isEmpty())
        assertEquals(1, bib.por("Alfa")!!.apareceEn.size)
    }

    @Test fun `un album sin Album Artist de un solo interprete es de ese interprete`() {
        val lista = listOf(c("Uno", "Alfa", "Disco", 1), c("Dos", "Alfa", "Disco", 1))
        val alfa = agrupar(lista).por("Alfa")!!
        assertEquals(1, alfa.albumes.size)
        assertTrue(alfa.apareceEn.isEmpty())
    }

    @Test fun `nombres parecidos no se fusionan`() {
        val lista = listOf(
            c("A", "Bob Marley", "X", 1), c("B", "Bob Marly", "Y", 2),
            c("C", "Muse", "Z", 3), c("D", "Muses", "W", 4),
            c("E", "King of Leon", "V", 5), c("F", "Kings of Leon", "U", 6),
            c("G", "The Weeknd", "T", 7), c("H", "Weeknd", "S", 8)
        )
        assertEquals(8, agrupar(lista).artistas.size)
    }

    @Test fun `un artista con varios albumes los lista todos y ordenados`() {
        val lista = listOf(
            c("a", "Soda Stereo", "Signos", 3, "Soda Stereo"),
            c("b", "Soda Stereo", "Canción Animal", 1, "Soda Stereo"),
            c("c", "Soda Stereo", "Dynamo", 2, "Soda Stereo"),
            c("d", "Soda Stereo", "Dynamo", 2, "Soda Stereo")
        )
        val soda = agrupar(lista).por("Soda Stereo")!!
        assertEquals(listOf("Canción Animal", "Dynamo", "Signos"), soda.albumes.map { it.nombre })
        assertEquals(4, soda.canciones.size)
    }

    @Test fun `el orden es alfabetico sin importar acentos ni mayusculas`() {
        val lista = listOf(
            c("a", "zeta", "A", 1), c("b", "Álvaro", "B", 2), c("c", "beta", "C", 3), c("d", "Ñandú", "D", 4)
        )
        assertEquals(listOf("Álvaro", "beta", "Ñandú", "zeta"), agrupar(lista).nombres())
    }

    @Test fun `una correccion manual une dos grafias distintas del mismo artista`() {
        val lista = listOf(c("a", "Soda", "A", 1), c("b", "S. Stereo", "B", 2))
        val sin = agrupar(lista)
        assertEquals(2, sin.artistas.size) // nunca se fusiona solo
        val con = agrupar(lista, CorreccionesEnMemoria(mapOf("s stereo" to "soda")))
        assertEquals(1, con.artistas.size)
        assertEquals(2, con.artistas.single().canciones.size)
    }

    @Test fun `el id es estable y no cambia con mayusculas o acentos`() {
        val a = agrupar(listOf(c("a", "Beyoncé", "A", 1))).artistas.single().id
        val b = agrupar(listOf(c("a", "BEYONCE", "A", 1))).artistas.single().id
        assertEquals(a, b)
        assertFalse(a.isEmpty())
    }

    @Test fun `una biblioteca vacia no produce artistas`() {
        assertTrue(agrupar(emptyList()).artistas.isEmpty())
    }
}
