package com.project.nepantla.artistas

import com.project.nepantla.agruparAlbumes
import com.project.nepantla.cancion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImagenesArtistaTest {
    private val lista = listOf(
        cancion(1, "a", "Soda", "Chico", 10, "Soda"),
        cancion(2, "b", "Soda", "Grande", 20, "Soda"),
        cancion(3, "c", "Soda", "Grande", 20, "Soda"),
        cancion(4, "solo", "Sin Disco", "Compilado", 30, "Varios Artistas")
    )
    private val bib = agruparArtistas(lista, agruparAlbumes(lista))
    private val soda get() = bib.artistas.first { it.nombre == "Soda" }
    private val sinDisco get() = bib.artistas.first { it.nombre == "Sin Disco" }

    private fun resolutor(personalizada: Set<String> = emptySet(), portadas: Boolean) =
        resolutorPredeterminado({ it in personalizada }, { portadas })

    @Test fun `la imagen personalizada siempre tiene prioridad`() {
        val r = resolutor(setOf(soda.id), portadas = true).resolver(soda)
        assertEquals(ImagenArtista.Personalizada(soda.id), r)
        val r2 = resolutor(setOf(soda.id), portadas = false).resolver(soda)
        assertEquals(ImagenArtista.Personalizada(soda.id), r2)
    }

    @Test fun `sin personalizada se usa la portada del album con mas pistas si esta habilitado`() {
        val r = resolutor(portadas = true).resolver(soda) as ImagenArtista.PortadaDeAlbum
        assertEquals(2L, r.idCancion) // álbum «Grande» (2 pistas), primera pista
    }

    @Test fun `con el ajuste apagado no se usa la portada y sale el marcador`() {
        assertEquals(ImagenArtista.Marcador, resolutor(portadas = false).resolver(soda))
    }

    @Test fun `un artista sin imagen ni albumes locales usa el marcador`() {
        // Su única canción está en una recopilación y el ajuste está apagado
        assertEquals(ImagenArtista.Marcador, resolutor(portadas = false).resolver(sinDisco))
    }

    @Test fun `un artista solo de recopilaciones usa la portada de esa recopilacion si esta habilitado`() {
        val r = resolutor(portadas = true).resolver(sinDisco) as ImagenArtista.PortadaDeAlbum
        assertEquals(4L, r.idCancion)
    }

    @Test fun `las dos opciones son independientes de la conexion y entre si`() {
        // Con una fuente externa vacía (sin conexión) el resultado no cambia
        val externaSinRed = FuenteFotografiaExterna { null }
        val r = resolutorPredeterminado({ false }, { true }, listOf(externaSinRed)).resolver(soda)
        assertTrue(r is ImagenArtista.PortadaDeAlbum)
    }

    @Test fun `su foto de internet va antes que una portada y despues de la que eligio la persona`() {
        val externa = FuenteFotografiaExterna { ImagenArtista.Externa("Wikimedia Commons", "ref") }
        val conPortada = resolutorPredeterminado({ false }, { true }, listOf(externa)).resolver(soda)
        assertEquals(ImagenArtista.Externa("Wikimedia Commons", "ref"), conPortada)
        val conPropia = resolutorPredeterminado({ true }, { true }, listOf(externa)).resolver(soda)
        assertEquals(ImagenArtista.Personalizada(soda.id), conPropia)
    }
}
