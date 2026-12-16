package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReglasAudiolibroTest {
    private val media = "/storage/emulated/0/Music"

    private fun es(ruta: String? = "$media/a.flac", genero: String? = null, minutos: Int = 3, android: Boolean = false) =
        ReglasAudiolibro.esAutomatico(ruta, genero, minutos * 60_000L, android)

    @Test fun `un m4b o la marca de Android bastan`() {
        assertTrue(es("$media/libro.M4B"))
        assertTrue(es(android = true))
    }

    @Test fun `genero sin importar mayusculas, acentos, plurales ni guiones`() {
        for (g in listOf("Audiolibro", "AUDIOLIBROS", "audio libro", "Audio-Libros", "Audiobooks", "Audio Book",
            "Hörbuch", "Hörbücher", "Libro hablado", "Libros Hablados", "Fiction; Audiobook")) {
            assertTrue(g, es(genero = g))
        }
    }

    @Test fun `carpetas de audiolibros o de libros en cualquier nivel`() {
        for (c in listOf("Audiolibros", "audio books", "Libros", "HÖRBÜCHER")) {
            assertTrue(c, es("$media/$c/Autor/01.mp3"))
        }
        assertTrue(es("primary:Audiobooks/01.ape"))
        // El nombre del archivo no cuenta como carpeta
        assertFalse(es("$media/Libros.mp3"))
        assertFalse(es("$media/Libreta/01.mp3"))
    }

    @Test fun `duracion y genero hablado solo juntos`() {
        assertTrue(es(genero = "Speech", minutos = 25))
        assertTrue(es(genero = "Spoken Word", minutos = 20))
        assertFalse(es(genero = "Speech", minutos = 19))
        assertFalse(es(genero = "Rock", minutos = 45))
        assertFalse(es("$media/mezcla.m4a", minutos = 90))
        assertFalse(es("$media/cancion.m4a"))
    }

    @Test fun `las grabaciones nunca se clasifican solas`() {
        assertFalse(es("$media/Recorder/records/nota.m4a", genero = "Speech", minutos = 40))
        assertFalse(es("$media/Recordings/libro.m4b"))
        assertFalse(es("$media/Grabaciones/audiolibros/1.mp3"))
    }

    @Test fun `lo marcado a mano manda sobre lo automatico`() {
        val a = cancion(1, "A", "X", "Y")
        val b = cancion(2, "B", "X", "Y")
        val c = cancion(3, "C", "X", "Y")
        val archivos = mapOf(2L to DatosDeArchivo("$media/b.m4b", null))
        val (musica, libros) = separarAudiolibros(listOf(a, b), listOf(c), archivos, marcados = setOf(1), quitados = setOf(2))
        assertEquals(listOf(2L), musica.map { it.id })
        assertEquals(listOf(1L, 3L), libros.map { it.id })
    }
}
