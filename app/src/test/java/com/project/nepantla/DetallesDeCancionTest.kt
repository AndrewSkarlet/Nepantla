package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DetallesDeCancionTest {
    @Test
    fun `la fecha se lee en palabras`() {
        assertEquals("7 ago 2026", fechaEnPalabras("20260807T000000.000Z"))
        assertEquals("7 ago 2026", fechaEnPalabras("2026-08-07"))
        assertEquals("2026", fechaEnPalabras("2026"))
        // Hay archivos que ponen ceros donde no saben el mes
        assertEquals("1999", fechaEnPalabras("19990000"))
        assertEquals("Verano del 98", fechaEnPalabras("Verano del 98"))
    }

    @Test
    fun `lo que no se sabe no sale, y un grupo vacio tampoco`() {
        val g = grupoDeDatos("Canción", listOf(dato("Género", null), dato("Ritmo", "96 BPM")), listOf(dato("Compositor", " ")))!!
        assertEquals(listOf(listOf(DatoDeCancion("Ritmo", "96 BPM"))), g.filas)
        assertNull(grupoDeDatos("Lanzamiento", listOf(dato("Fecha", null))))
    }
}
