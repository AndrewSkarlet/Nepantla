package com.project.nepantla

import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// La emisión por pedazos, con tonos generados (src/test/resources/hls/LEEME.md)
class FlujoHlsTest {
    private val base = "https://radio.ejemplo/hls/"
    private fun archivo(n: String): ByteArray = javaClass.getResourceAsStream("/hls/$n")?.readBytes() ?: File("src/test/resources/hls/$n").readBytes()
    private fun deArchivos(url: String, rango: LongRange?): ByteArray =
        archivo(url.removePrefix(base)).let { if (rango == null) it else it.copyOfRange(rango.first.toInt(), rango.last.toInt() + 1) }

    private fun flujo(texto: String, titulos: MutableList<String?> = mutableListOf(), pedir: (String, LongRange?) -> ByteArray = ::deArchivos) =
        FlujoHls(texto, base + "lista.m3u8", pedir, { false }) { titulos += it }

    // Lo que sale es, byte por byte, el AAC que se metió
    @Test
    fun saleElMismoAudioDeLosTresContenedores() {
        for (l in listOf("ts.m3u8", "mp4.m3u8", "cifrada.m3u8")) {
            val f = flujo(archivo(l).decodeToString())
            assertEquals(l, "aac", f.extension)
            assertTrue(f.finita)
            assertSinBanderas(l, archivo("tono.aac"), f.readBytes())
        }
        val mp3 = flujo("#EXTM3U\n#EXT-X-TARGETDURATION:3\n#EXTINF:2,\nmp3.ts\n#EXT-X-ENDLIST\n")
        assertEquals("mp3", mp3.extension)
        assertArrayEquals(archivo("tono.mp3"), mp3.readBytes())
    }

    // El margen que anuncia cada cabecera (11 bits) puede cambiar de un programa a otro, y nadie lo usa: lo demás, igual
    private fun assertSinBanderas(que: String, debe: ByteArray, sale: ByteArray) {
        fun limpia(b: ByteArray) = b.copyOf().also { x ->
            var i = 0
            while (i + 7 <= x.size) {
                assertEquals("$que en $i", 0xff, x[i].toInt() and 0xff)
                val n = (x[i + 3].toInt() and 3 shl 11) or (x[i + 4].toInt() and 0xff shl 3) or (x[i + 5].toInt() and 0xff shr 5)
                x[i + 1] = 0; x[i + 3] = (x[i + 3].toInt() and 0xc3).toByte(); x[i + 5] = (x[i + 5].toInt() and 0xe0).toByte(); x[i + 6] = 0
                i += n
            }
        }
        assertArrayEquals(que, limpia(debe), limpia(sale))
    }

    @Test
    fun aacSueltoConSuEtiqueta() {
        val id3 = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0, 0, 0, 0, 5, 1, 2, 3, 4, 5)
        val f = flujo("#EXTM3U\n#EXTINF:3,\na.aac\n#EXT-X-ENDLIST") { _, _ -> id3 + archivo("tono.aac") }
        assertArrayEquals(archivo("tono.aac"), f.readBytes())
    }

    @Test
    fun enVivoSigueLaListaYNoRepite() {
        fun lista(desde: Int, fin: Boolean = false) = "#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:$desde\n" +
            (desde until desde + 4).joinToString("") { "#EXTINF:1.0,Ana - Canción ${it / 3}\n$it.aac\n" } + if (fin) "#EXT-X-ENDLIST\n" else ""
        val pedidos = mutableListOf<String>()
        var listas = 0
        val titulos = mutableListOf<String?>()
        val f = flujo(lista(10), titulos) { u, _ ->
            when {
                // La primera vez no trae nada nuevo, y después se salta lo que ya sonó
                u.endsWith(".m3u8") -> lista(if (++listas == 1) 10 else 12, fin = listas > 1).toByteArray()
                else -> { pedidos += u.removePrefix(base); if (u.endsWith("14.aac")) throw IOException("ya no está"); archivo("tono.aac") }
            }
        }
        assertFalse(f.finita)
        assertEquals(4 * archivo("tono.aac").size, f.readBytes().size)
        // Tres antes del final; uno que falló se salta
        assertEquals(listOf("11.aac", "12.aac", "13.aac", "14.aac", "15.aac"), pedidos)
        assertEquals(listOf<String?>("Ana - Canción 3", "Ana - Canción 4", "Ana - Canción 5"), titulos)
    }

    @Test
    fun escogeElMejorSinVideo() {
        val v = variantesHls(
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=900000,CODECS=\"avc1.4d,mp4a.40.2\",RESOLUTION=640x360\nvideo.m3u8\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=64000,CODECS=\"mp4a.40.5\"\nbaja.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=128000,CODECS=\"mp4a.40.2\"\nalta.m3u8\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=999000,CODECS=\"ec-3\"\notra.m3u8\n", base + "x.m3u8"
        )
        assertEquals(3, v.size)
        assertEquals(base + "alta.m3u8", mejorVariante(v)?.url)
        // Todas con video, pero el audio va aparte
        val aparte = variantesHls(
            "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"Uno, dos\",DEFAULT=YES,URI=\"audio.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=1,CODECS=\"avc1.4d,mp4a.40.2\",AUDIO=\"a\"\nv.m3u8\n", base
        )
        assertEquals(base + "audio.m3u8", mejorVariante(aparte)?.url)
    }

    @Test
    fun rangosLlavesYTitulos() {
        val l = listaHls(
            "#EXT-X-MEDIA-SEQUENCE:7\n#EXT-X-MAP:URI=\"i.mp4\",BYTERANGE=\"100@0\"\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\",IV=0x01\n#EXTINF:4,\n#EXT-X-BYTERANGE:50@200\na\n" +
                "#EXTINF:4,\n#EXT-X-BYTERANGE:60\na\n#EXT-X-KEY:METHOD=NONE\n#EXTINF:4,\nb\n", base
        )
        assertEquals(listOf(200L..249L, 250L..309L, null), l.trozos.map { it.rango })
        assertEquals(listOf(7L, 8L, 9L), l.trozos.map { it.numero })
        assertEquals(0L..99L, l.trozos[0].inicio?.rango)
        assertEquals(1, l.trozos[0].llave?.iv?.last()?.toInt())
        assertNull(l.trozos[2].llave)
        assertEquals("Ana - Hola, tú", tituloHls("title=\"Hola, tú\",artist=\"Ana\""))
        assertNull(tituloHls("no desc"))
        assertNull(tituloHls(""))
    }

    // Lo dañado da un error o menos audio: ni un ciclo sin fin ni otra excepción
    @Test(timeout = 60_000)
    fun aguantaBasura() {
        val azar = java.util.Random(7)
        for (l in listOf("ts.m3u8", "mp4.m3u8")) repeat(400) {
            runCatching {
                flujo(archivo(l).decodeToString()) { u, r ->
                    deArchivos(u, r).also { d -> repeat(1 + azar.nextInt(30)) { d[azar.nextInt(if (azar.nextBoolean()) minOf(700, d.size) else d.size)] = azar.nextInt().toByte() } }
                }.readBytes()
            }.exceptionOrNull()?.let { assertTrue(it.toString(), it is IOException) }
        }
    }

    @Test
    fun loQueNoEsAudioLoDice() {
        val e = assertThrows(ErrorRadio::class.java) { flujo("#EXTM3U\n#EXTINF:3,\na.ts\n") { _, _ -> "<html>no</html>".toByteArray() } }
        assertTrue(e.definitivo && "HLS" in e.motivo)
    }
}
