package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class LetrasTest {
    private fun bytes(armar: ByteArrayOutputStream.() -> Unit) = ByteArrayOutputStream().apply(armar).toByteArray()
    private fun ByteArrayOutputStream.texto(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))
    private fun ByteArrayOutputStream.be(v: Int, n: Int) { for (i in n - 1 downTo 0) write(v shr (8 * i)) }
    private fun ByteArrayOutputStream.le(v: Int) { for (i in 0..3) write(v shr (8 * i)) }
    private fun leer(b: ByteArray) = letraIncrustada(b.inputStream())
    private fun comentarios(campo: String) = bytes {
        le(0); le(1)
        val c = campo.toByteArray()
        le(c.size); write(c)
    }

    @Test
    fun lrcConVariasMarcasYDesfase() {
        val letra = interpretarLetra("[ar:X]\n[offset:500]\n[00:10.50][01:00]Coro\n[00:05.000]<00:05.10>Uno")!!
        assertTrue(letra.sincronizada)
        assertEquals(listOf(4500L, 10_000L, 59_500L), letra.lineas.map { it.tiempoMs })
        assertEquals(listOf("Uno", "Coro", "Coro"), letra.lineas.map { it.texto })
        assertEquals(-1, lineaActual(letra.lineas, 0))
        assertEquals(1, lineaActual(letra.lineas, 20_000))
    }

    @Test
    fun palabraPorPalabraDuetoYCoros() {
        val letra = interpretarLetra(
            "[00:01.00]v1: <00:01.00>Ho<00:01.50>la <00:02.00>\n[bg: <00:02.10>eh<00:02.40>]\n[00:03.00]v2: <00:03.00>Adiós"
        )!!
        val (a, b) = letra.lineas
        assertEquals("Hola", a.texto)
        assertEquals(listOf("Ho", "la "), a.palabras.map { it.texto })
        assertEquals(listOf(1500L, 2000L), a.palabras.map { it.finMs })
        assertEquals(1, a.voz)
        assertEquals(listOf("eh"), a.coros.map { it.texto })
        assertEquals(2, b.voz)
        assertEquals(5000L, b.palabras.single().finMs)
        assertEquals(0.5f, avancePalabra(a.palabras[0], 1250), 0.001f)
    }

    @Test
    fun ttmlConPalabrasDuetoYCoros() {
        val letra = interpretarLetra(
            """<?xml version="1.0"?><tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
            <head><metadata><ttm:agent type="person" xml:id="v1"/><ttm:agent type="person" xml:id="v2"/></metadata></head>
            <body><div>
            <p begin="1.0" end="2.5" ttm:agent="v1"><span begin="1.0" end="1.5">Ho</span><span begin="1.5" end="2.0">la</span> <span begin="2.0" end="2.4">tú</span><span ttm:role="x-bg"><span begin="2.1" end="2.4">(eh)</span></span><span ttm:role="x-translation">Hi</span></p>
            <p begin="1:03.000" end="1:05" ttm:agent="v2">Adiós</p>
            </div></body></tt>"""
        )!!
        val (a, b) = letra.lineas
        assertEquals("Hola tú", a.texto)
        assertEquals(listOf("Ho", "la ", "tú"), a.palabras.map { it.texto })
        assertEquals(listOf("(eh)"), a.coros.map { it.texto })
        assertEquals(1, a.voz)
        assertEquals(63_000L, b.tiempoMs)
        assertEquals(2, b.voz)
    }

    @Test
    fun ttmlRotoOConEntidadesNoFalla() {
        assertNull(interpretarLetra("<tt><body><p begin='1'>"))
        assertNull(interpretarLetra("<!DOCTYPE tt [<!ENTITY a 'x'>]><tt><body><p begin='1'>&a;</p></body></tt>"))
        assertEquals(3_723_500L, tiempoTtml("01:02:03.500"))
    }

    @Test
    fun textoSinTiempos() {
        val letra = interpretarLetra("\nHola\n\nAdiós\n")!!
        assertFalse(letra.sincronizada)
        assertEquals(3, letra.lineas.size)
        assertNull(interpretarLetra("  \n "))
    }

    @Test
    fun textoEnLatin1() {
        assertEquals("canción", textoDeBytes("canción".toByteArray(charset("windows-1252"))))
        assertEquals("canción", textoDeBytes("canción".toByteArray()))
    }

    @Test
    fun incrustadaEnFlac() {
        val c = comentarios("lyrics=[00:01.00]Hola")
        val archivo = bytes {
            texto("fLaC")
            write(0); be(4, 3); be(0, 4)
            write(0x84); be(c.size, 3); write(c)
        }
        assertEquals("[00:01.00]Hola", leer(archivo))
    }

    @Test
    fun incrustadaEnId3() {
        val marco = bytes { write(3); texto("spa"); write(0); write("Canción".toByteArray()) }
        val archivo = bytes {
            texto("ID3"); write(3); write(0); write(0)
            be(marco.size + 10, 4) // menor que 128: igual como entero «synchsafe»
            texto("USLT"); be(marco.size, 4); be(0, 2); write(marco)
        }
        assertEquals("Canción", leer(archivo))
    }

    @Test
    fun incrustadaEnMp4() {
        fun atomo(nombre: String, cuerpo: ByteArray) = bytes { be(cuerpo.size + 8, 4); texto(nombre); write(cuerpo) }
        val data = atomo("data", bytes { be(1, 4); be(0, 4); texto("Hola") })
        val meta = atomo("meta", bytes { be(0, 4); write(atomo("ilst", atomo("©lyr", data))) })
        val archivo = atomo("ftyp", ByteArray(8)) + atomo("moov", atomo("udta", meta))
        assertEquals("Hola", leer(archivo))
    }

    @Test
    fun incrustadaEnOpus() {
        fun pagina(paquete: ByteArray) = bytes {
            texto("OggS"); write(ByteArray(22)); write(1); write(paquete.size); write(paquete)
        }
        val etiquetas = bytes { texto("OpusTags"); write(comentarios("LYRICS=Hola")) }
        assertEquals("Hola", leer(pagina(ByteArray(19)) + pagina(etiquetas)))
    }

    @Test
    fun archivoRotoNoFalla() {
        assertNull(leer(ByteArray(2)))
        assertNull(leer("fLaC".toByteArray()))
        assertNull(leer("RIFF0000WAVE".toByteArray()))
    }

    @Test
    fun rutasDeCarpetas() {
        assertEquals("primary:Music/a.flac", idDocumentoDeRuta("/storage/emulated/0/Music/a.flac"))
        assertEquals("1A2B-3C4D:x/a.flac", idDocumentoDeRuta("/storage/1A2B-3C4D/x/a.flac"))
        assertTrue(estaEnArbol("primary:Music/a.flac", "primary:Music"))
        assertFalse(estaEnArbol("primary:Musica/a.flac", "primary:Music"))
    }

    @Test
    fun la_letra_se_comparte_sin_tiempos_y_con_su_cancion() {
        val l = interpretarLetra("[00:01.00]Uno\n[00:02.00]\n[00:03.00]\n[00:04.00]\n[00:05.00]Dos\n")!!
        assertEquals("Prueba — Alguien\n\nUno\n\nDos", textoParaCompartir("Prueba", "Alguien", l))
        val coros = Letra(listOf(LineaLetra(0, "Hola", coros = listOf(Palabra(0, 1, "eco "), Palabra(1, 2, "eco")))), true)
        assertEquals("Prueba\n\nHola\n(eco eco)", textoParaCompartir("Prueba", "", coros))
        assertEquals(null, textoParaCompartir("Prueba", "Alguien", Letra(listOf(LineaLetra(0, "")), true)))
    }

    @Test
    fun `una sola linea a la vista, y se quita en un solo largo`() {
        val lineas = interpretarLetra("[00:05.00]Uno\n[00:08.00]Dos\n[01:00.00]Tres")!!.lineas
        assertEquals(listOf(-1, 0, 1, 1, -1, 2, -1), listOf(4_000L, 5_000L, 8_000L, 19_000L, 21_000L, 60_000L, 90_000L).map { lineaALaVista(lineas, it) })
        assertEquals(-1, lineaALaVista(emptyList(), 0))
    }
}
