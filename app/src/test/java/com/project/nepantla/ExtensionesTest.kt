package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExtensionesTest {
    @Test
    fun `el nombre de otra app no desacomoda la lista`() {
        assertEquals("Mi extensión", Extensiones.recortar("  Mi\n\n extensión ", 60))
        assertEquals(60, Extensiones.recortar("a".repeat(500), 60).length)
        assertEquals("a".repeat(60), Extensiones.recortar("a".repeat(60), 60))
    }

    // Sin esto en el manifiesto, desde Android 11 la lista saldría siempre vacía
    @Test
    fun `Android deja ver las extensiones instaladas`() {
        val manifiesto = File("src/main/AndroidManifest.xml").readText()
        assertTrue("\"$ACCION_EXTENSION\"" in manifiesto.substringAfter("<queries>").substringBefore("</queries>"))
    }

    @Test
    fun `las claves guardadas no se repiten`() = assertEquals(Visualizador.entries.size, Visualizador.entries.map { it.clave }.toSet().size)
}
