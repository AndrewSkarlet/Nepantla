package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Bit perfect: solo se afirma lo que dice Core, y cada motivo se explica
class BitPerfectTest {
    private fun cadena(cambios: String?, fuente: String = """{"codec":"FLAC","bits":24}""", backend: String = "USB_EXCLUSIVO", formato: String = "ENTERO_24_EMPACADO") = leerCadena(JSONObject(
        """{"backend":"$backend","formato_entregado":"$formato","frecuencia_entregada":96000,"fuente":$fuente,
            "remuestreo":{"estado":"ACTIVO","entrada_hz":192000,"salida_hz":96000}${cambios?.let { ""","cambios":$it""" } ?: ""}}"""
    ))
    private fun motivo(cambios: String, fuente: String = """{"codec":"FLAC","bits":24}""", formato: String = "ENTERO_24_EMPACADO") =
        estadoBitPerfect(cadena(cambios, fuente, formato = formato), "KT").also { assertEquals(false, it.intacta) }.detalle

    @Test fun `intacta solo si Core lo dice y va por USB`() {
        val e = estadoBitPerfect(cadena("[]"), "KT")
        assertEquals(true, e.intacta)
        assertEquals("KT recibe exactamente lo que trae el archivo: 24 bits a 96 kHz.", e.detalle)
        // Sin canción, sin el dato (o null) o con la cadena de antes de entrar, no se afirma nada
        for (c in listOf(null, cadena(null), cadena("null"), cadena("[]", backend = "AAUDIO_NATIVO"))) assertNull(estadoBitPerfect(c, "KT").intacta)
    }

    @Test fun `XMixed dice que solo la procesa Nepantla, y no que llegue intacta`() {
        val e = estadoXMixed(cadena("""["ECUALIZADOR","VOLUMEN_PAREJO"]"""), "KT")
        assertTrue(e.afirma)
        assertEquals("Va directo a KT, sin pasar por el audio de Android. Nepantla le aplica: ecualizador, volumen parejo.", e.detalle)
        assertTrue("no le cambia nada" in estadoXMixed(cadena("[]"), "KT").detalle)
        assertTrue("No se sabe" in estadoXMixed(cadena(null), "KT").detalle)
        // Sin canción, o por Android, no se afirma
        for (c in listOf(null, cadena("[]", backend = "AAUDIO_NATIVO"))) assertEquals(false, estadoXMixed(c, "KT").afirma)
    }

    @Test fun `dice por qué no`() {
        assertEquals("KT no tiene 192 kHz: Nepantla la convierte a 96 kHz.", motivo("""["REMUESTREO"]"""))
        assertEquals("La canción es de 24 bits y se redondea a 16 bits, lo que recibe KT.", motivo("""["FORMATO"]""", formato = "ENTERO_16"))
        assertEquals("MP3 es un formato con pérdida: al descomprimirla se redondea a 24 bits.", motivo("""["FORMATO"]""", """{"codec":"MP3","codec_float32":true}"""))
        assertEquals("Es DSD: Nepantla la convierte a PCM.", motivo("""["FORMATO"]""", """{"codec":"DSD64","bits":1}"""))
        assertEquals(2, motivo("""["REMUESTREO","VOLUMEN"]""")!!.lines().size)
        assertTrue("NUEVO" in motivo("""["NUEVO"]""")!!)
    }
}
