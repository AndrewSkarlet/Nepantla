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

    @Test
    fun `una extensión se acepta con su firma, y con otra se vuelve a preguntar`() {
        val aceptadas = leerAceptadas(setOf("org.ejemplo.a=AA11", "roto"))
        assertEquals(mapOf("org.ejemplo.a" to "AA11"), aceptadas)
        assertEquals(Confianza.ACEPTADA, confianzaEn(aceptadas["org.ejemplo.a"], "AA11"))
        assertEquals(Confianza.OTRA_FIRMA, confianzaEn(aceptadas["org.ejemplo.a"], "BB22"))
        // Si ya no se puede leer la firma, tampoco vale lo aceptado
        assertEquals(Confianza.OTRA_FIRMA, confianzaEn(aceptadas["org.ejemplo.a"], null))
        assertEquals(Confianza.NUEVA, confianzaEn(aceptadas["org.ejemplo.b"], "AA11"))
        assertEquals(Confianza.NUEVA, confianzaEn(null, null))
        // La insignia pide la misma firma, y sin poder leerlas no se pone
        assertTrue(mismaFirma("AA11", "AA11"))
        assertTrue(!mismaFirma("AA11", "BB22") && !mismaFirma(null, null))
    }

    @Test
    fun `la firma se lee sin tropezar con lo que escriba su autor`() {
        assertEquals("Ana (Taller, S.A.)", autorDe("""CN=Ana,OU=x,O=Taller\, S.A.,C=MX"""))
        assertEquals("Ana", autorDe("CN=Ana,O=Ana"))
        assertEquals("Taller", autorDe("CN=Unknown,O=Taller"))
        assertEquals(null, autorDe("C=MX"))
        assertEquals("BA78 16BF 8F01 CFEA 4141", huellaCorta(huellaDeFirma("abc".toByteArray())))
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
