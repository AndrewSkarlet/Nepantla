package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// BitPerfect: solo se afirma lo que dice Core, y cada motivo se explica
class BitPerfectTest {
    private fun cadena(cambios: String?, fuente: String = """{"codec":"FLAC","bits":24}""", backend: String = "USB_EXCLUSIVO", formato: String = "ENTERO_24_EMPACADO", comprobado: String = "null") = leerCadena(JSONObject(
        """{"backend":"$backend","formato_entregado":"$formato","frecuencia_entregada":96000,"fuente":$fuente,"comprobado":$comprobado,
            "remuestreo":{"estado":"ACTIVO","entrada_hz":192000,"salida_hz":96000}${cambios?.let { ""","cambios":$it""" } ?: ""}}"""
    ))
    private fun motivo(cambios: String, fuente: String = """{"codec":"FLAC","bits":24}""", formato: String = "ENTERO_24_EMPACADO") =
        estadoBitPerfect(cadena(cambios, fuente, formato = formato), "KT").also { assertEquals(false, it.intacta) }.detalle

    @Test fun `intacta solo si Core lo dice y va por USB`() {
        val e = estadoBitPerfect(cadena("[]"), "KT")
        assertEquals(true, e.intacta)
        assertEquals("Va tal cual a KT: 24 bits a 96 kHz. Comprobando…", e.detalle)
        // Lo que Core comparó: 83 s en estéreo a 96 kHz
        val c = cadena("[]", comprobado = """{"iguales":${83L * 96_000 * 2},"distintas":0,"paquetes_perdidos":0}""")
        assertEquals(Comprobado(83, 0), c!!.comprobado)
        assertEquals("Va tal cual a KT: 24 bits a 96 kHz. Comprobado en 1 min 23 s: lo que Nepantla le entregó por USB es igual, muestra por muestra, a lo que se lee del archivo.", estadoBitPerfect(c, "KT").detalle)
        // Si el USB perdió algo, o una muestra salió distinta, no se afirma
        val perdidos = estadoBitPerfect(cadena("[]", comprobado = """{"iguales":1,"distintas":0,"paquetes_perdidos":4}"""), "KT")
        assertEquals(false, perdidos.intacta); assertTrue("4 paquetes" in perdidos.detalle!!)
        assertTrue("falla de Nepantla" in motivo("""["MUESTRAS"]""")!!)
        // Sin canción, sin el dato (o null) o con la cadena de antes de entrar, no se afirma nada
        for (c in listOf(null, cadena(null), cadena("null"), cadena("[]", backend = "AAUDIO_NATIVO"))) assertNull(estadoBitPerfect(c, "KT").intacta)
    }

    @Test fun `XMixed dice que solo la procesa Nepantla, y no que llegue intacta`() {
        val e = estadoXMixed(cadena("""["ECUALIZADOR","VOLUMEN_PAREJO"]"""), "KT")
        assertTrue(e.afirma)
        assertEquals("Va directo a KT, a 24 bits y 96 kHz. Nepantla tiene tomado el DAC: nada más puede sonar por ahí. Nepantla le aplica: ecualizador, volumen parejo.", e.detalle)
        assertTrue("no le cambia nada" in estadoXMixed(cadena("[]"), "KT").detalle)
        assertTrue("No se sabe" in estadoXMixed(cadena(null), "KT").detalle)
        // Sin canción, o por Android, no se afirma
        for (c in listOf(null, cadena("[]", backend = "AAUDIO_NATIVO"))) assertEquals(false, estadoXMixed(c, "KT").afirma)
    }

    @Test fun `la burbuja del reproductor`() {
        val flac = InfoAudio("FLAC", 24, 48_000, CategoriaCalidad.HR)
        assertEquals("EarPods · 24-bit · 48 kHz", textoPildora(flac, null, "EarPods", false))
        assertEquals("EarPods · 24-bit · 48 kHz · RG", textoPildora(flac, null, "EarPods", true))
        assertEquals("24-bit · 48 kHz", textoPildora(flac, null, null, false))
        assertEquals("MP3", textoPildora(InfoAudio("MP3", null, null, CategoriaCalidad.LOSSY), null, null, false))
        assertEquals("BitPerfect", textoPildora(flac, modoDirecto(cadena("[]"), true, true)?.titulo, "KT", false))
        assertEquals("BitperfectXMixed", textoPildora(flac, modoDirecto(cadena("""["ECUALIZADOR"]"""), true, false)?.titulo, "KT", true))
        // BitPerfect encendido y esta no llega intacta: es una de BitperfectXMixed
        assertEquals(ModoDeSalida.XMIXED, modoDirecto(cadena("""["REMUESTREO"]"""), true, true))
        // No se sabe o todavía va por Android: no se afirma
        for (c in listOf(null, cadena(null), cadena("""["ANDROID"]"""), cadena("[]", backend = "AAUDIO_NATIVO"))) assertNull(modoDirecto(c, true, true))
        assertNull(modoDirecto(cadena("[]"), false, false))
    }

    @Test fun `dice por qué no`() {
        assertEquals("KT no tiene 192 kHz: Nepantla la convierte a 96 kHz.\nLa siguiente que acepte KT vuelve a BitPerfect.", motivo("""["REMUESTREO"]"""))
        assertEquals("La canción es de 24 bits y se redondea a 16 bits, lo que recibe KT.\nLa siguiente que acepte KT vuelve a BitPerfect.", motivo("""["FORMATO"]""", formato = "ENTERO_16"))
        assertEquals("MP3 es un formato con pérdida: al descomprimirla se redondea a 24 bits.", motivo("""["FORMATO"]""", """{"codec":"MP3","codec_float32":true}"""))
        assertEquals("Es DSD: Nepantla la convierte a PCM.", motivo("""["FORMATO"]""", """{"codec":"DSD64","bits":1}"""))
        assertEquals(3, motivo("""["REMUESTREO","VOLUMEN"]""")!!.lines().size)
        assertTrue("NUEVO" in motivo("""["NUEVO"]""")!!)
    }

    @Test fun `perder el DAC no es siempre una desconexión`() {
        assertEquals("Ya no está conectado (enviar: No such device)", textoPerdida(false, "enviar: No such device"))
        assertTrue(textoPerdida(true, null).startsWith(SIGUE_CONECTADO))
    }

    @Test fun `avisa solo si es cosa del DAC`() {
        assertEquals("Tu DAC no acepta 192 kHz: esta canción va por BitperfectXMixed, a 96 kHz", avisoPorElDac(cadena("""["REMUESTREO"]""")!!))
        assertEquals("Tu DAC no acepta los 24 bits de esta canción: va por BitperfectXMixed", avisoPorElDac(cadena("""["FORMATO"]""")!!))
        assertTrue(porElDac(cadena("""["FORMATO"]""")))
        for (c in listOf(null, cadena("[]"), cadena(null), cadena("""["VOLUMEN"]"""), cadena("""["REMUESTREO"]""", backend = "AAUDIO_NATIVO"),
            cadena("""["FORMATO"]""", """{"codec":"MP3","codec_float32":true}"""), cadena("""["FORMATO"]""", """{"codec":"DSD64","bits":1}"""))) assertEquals(false, porElDac(c))
    }
}
