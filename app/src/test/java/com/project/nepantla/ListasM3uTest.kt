package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.charset.Charset

class ListasM3uTest {
    private val I = "/storage/emulated/0/Music"
    private fun c(id: Long, titulo: String, ruta: String?, artista: String = "Ana", ms: Long = 180_400) = pista(id, titulo, "Luz", artista = artista, ruta = ruta).also {
        Cancion::class.java.getDeclaredField("duracionMs").apply { isAccessible = true }.set(it, ms)
    }
    private val a = c(1, "Uno", "$I/Ana/Luz/01 Uno.flac")
    private val b = c(2, "Dos", "$I/Ana/Sol/01 Uno.flac")
    private val ape = c(-3, "Año", "primary:Music/dsd/año.ape", artista = "Artista desconocido", ms = 0)
    private val sd = c(4, "Cuatro", "/storage/1A2B-3C4D/m/4.mp3")
    private val todas = listOf(a, b, ape, sd)

    @Test fun `escribe el formato con rutas relativas`() {
        assertEquals(
            "#EXTM3U\n#EXTINF:180,Ana - Uno\n../Ana/Luz/01 Uno.flac\n#EXTINF:-1,Año\n../dsd/año.ape\n#EXTINF:180,Ana - Cuatro\n/storage/1A2B-3C4D/m/4.mp3\n",
            escribirM3u(listOf(a, ape, sd), "$I/Listas")
        )
        assertEquals("sin saber la carpeta, absolutas", "#EXTM3U\n#EXTINF:180,Ana - Uno\n$I/Ana/Luz/01 Uno.flac\n", escribirM3u(listOf(a), null))
        assertEquals("un salto de línea en el título no rompe la lista", "#EXTINF:180,Ana - Mal título", escribirM3u(listOf(c(9, "Mal\ntítulo", "$I/x.mp3")), null).lines()[1])
        assertEquals("sin ruta, su nombre", "Ana - Nube", escribirM3u(listOf(c(9, "Nube", "content://x/1")), null).lines()[2])
    }

    @Test fun `rutas relativas`() {
        assertEquals("a.mp3", rutaParaLista("$I/a.mp3", I))
        assertEquals("Ana/a.mp3", rutaParaLista("$I/Ana/a.mp3", "$I/"))
        assertEquals("../../Download/a.mp3", rutaParaLista("/storage/emulated/0/Download/a.mp3", "$I/Listas"))
        assertEquals("./#1.mp3", rutaParaLista("$I/#1.mp3", I))
        assertEquals("de otra memoria, absoluta", "/storage/1A2B-3C4D/a.mp3", rutaParaLista("/storage/1A2B-3C4D/a.mp3", I))
    }

    @Test fun `lee con y sin EXTINF`() {
        val l = leerM3u("#EXTM3U\r\n#EXTINF:12,Ana - Uno - En vivo\r\na.mp3\r\n\r\n# nota\r\nb.mp3\r\n#EXTINF:-1 tvg-name=\"x, y\",Solo título\nc.mp3")
        assertEquals(listOf(LineaM3u("a.mp3", "Ana", "Uno - En vivo"), LineaM3u("b.mp3"), LineaM3u("c.mp3", null, "Solo título")), l)
        assertEquals(emptyList<LineaM3u>(), leerM3u("#EXTM3U\n"))
    }

    @Test fun `utf-8, con marca, y windows-1252`() {
        assertEquals("año", textoDeM3u("año".toByteArray()))
        assertEquals("#EXTM3U", textoDeM3u("\uFEFF#EXTM3U".toByteArray()))
        assertEquals("año “x”", textoDeM3u("año “x”".toByteArray(Charset.forName("windows-1252"))))
    }

    private fun une(texto: String, carpeta: String? = "$I/Listas") = unirM3u(leerM3u(texto), carpeta, todas).let { it.ids to it.faltan }

    @Test fun `une por ruta`() {
        assertEquals(listOf(2L, 1L, -3L) to 0, une("../Ana/Sol/01 Uno.flac\n$I/ana/luz/01 uno.FLAC\n./../dsd/../dsd/año.ape"))
        assertEquals("otros nombres de la memoria", listOf(1L) to 0, une("/sdcard/Music/Ana/Luz/01 Uno.flac"))
        assertEquals("file:// con espacios", listOf(1L) to 0, une("file://$I/Ana/Luz/01%20Uno.flac"))
    }

    @Test fun `si no, por nombre de archivo, y luego por artista y titulo`() {
        assertEquals("de otra PC: la que comparte carpetas", listOf(2L) to 0, une("D:\\Musica\\Ana\\Sol\\01 Uno.flac"))
        assertEquals("empatadas: la del título", listOf(2L) to 0, une("#EXTINF:1,Ana - Dos\nX:\\01 Uno.flac"))
        assertEquals(listOf(4L) to 0, une("#EXTINF:1,ANA - cuatro\notra/cosa.ogg"))
        assertEquals("sin artista, por título si es único", listOf(-3L) to 0, une("#EXTINF:1,ano\notra/cosa.ogg"))
        assertEquals("lo que no está se cuenta; repetidas, una vez", listOf(1L) to 2, une("../Ana/Luz/01 Uno.flac\nnada.mp3\n#EXTINF:1,Eva - Nada\nx.mp3\n../Ana/Luz/01 Uno.flac"))
    }

    @Test fun `lo exportado se vuelve a importar igual`() {
        val ids = todas.map { it.id }
        for (carpeta in listOf("$I/Listas", "/storage/1A2B-3C4D", null)) assertEquals(ids to 0, une(escribirM3u(todas, carpeta), carpeta))
        // Sin saber de qué carpeta venía, por el nombre
        assertEquals(ids to 0, une(escribirM3u(todas, "$I/Listas"), null))
    }

    @Test fun `el nombre de la lista`() {
        assertEquals("Rock", nombreDeListaLibre("Rock.m3u8", emptySet()))
        assertEquals("Rock (2)", nombreDeListaLibre("Rock.M3U", setOf("Rock")))
        assertEquals("Rock (3)", nombreDeListaLibre("Rock.m3u", setOf("Rock", "Rock (2)")))
        assertEquals("no se confunde con una automática", "favoritas", nombreDeListaLibre("auto:favoritas.m3u", emptySet()))
        assertEquals("AC_DC.m3u8", archivoDeLista("AC/DC"))
        assertEquals("«Rock»: 12 canciones. No encontré 3", textoDeImportacion("Rock", 12, 3))
        assertEquals("«Rock»: 1 canción", textoDeImportacion("Rock", 1, 0))
        assertNull(rutaDeArchivo("content://x"))
    }
}
