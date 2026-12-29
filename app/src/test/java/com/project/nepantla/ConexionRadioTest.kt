package com.project.nepantla

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// La conexión con una estación, contra un servidor de mentira en la misma PC
class ConexionRadioTest {
    private val servidor = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
    private val base = "http://127.0.0.1:${servidor.localPort}"
    private val respuestas = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
    private val pedidos = java.util.concurrent.CopyOnWriteArrayList<String>()
    // Rutas que mandan lo suyo y se quedan calladas sin colgar
    private val calladas = setOf("/callada")

    init {
        thread(isDaemon = true) {
            while (true) {
                val s = runCatching { servidor.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        s.use {
                            val pedido = StringBuilder()
                            val entrada = it.getInputStream()
                            while (!pedido.endsWith("\r\n\r\n")) { val c = entrada.read(); if (c < 0) return@use; pedido.append(c.toChar()) }
                            pedidos += pedido.toString()
                            val ruta = pedido.split(' ')[1]
                            it.getOutputStream().apply { write(respuestas[ruta] ?: "HTTP/1.0 404 No\r\n\r\n".toByteArray()); flush() }
                            if (ruta in calladas) Thread.sleep(20_000)
                        }
                    }
                }
            }
        }
    }

    @After fun cerrar() = servidor.close()

    private fun pone(ruta: String, cabeceras: String, cuerpo: ByteArray = ByteArray(0), codigo: String = "200 OK") {
        respuestas[ruta] = "HTTP/1.0 $codigo\r\n${cabeceras.trim().lines().joinToString("") { "${it.trim()}\r\n" }}\r\n".toByteArray() + cuerpo
    }

    private fun titulos(vararg t: String): ByteArray = ByteArrayOutputStream().apply {
        for (x in t) { val b = x.toByteArray(); val n = (b.size + 15) / 16; write(n); write(b.copyOf(n * 16)) }
    }.toByteArray()

    private fun falla(ruta: String): ErrorRadio = assertThrows(ErrorRadio::class.java) { ConexionRadio { }.abrir("$base$ruta") }

    @Test
    fun separaElAudioDeLosTitulos() {
        val audio = ByteArray(30) { it.toByte() }
        val cuerpo = audio.copyOfRange(0, 10) + titulos("StreamTitle='Ana's Band - Canción';StreamUrl='';") +
            audio.copyOfRange(10, 20) + byteArrayOf(0) + audio.copyOfRange(20, 30) + titulos("StreamTitle='';")
        pone("/vivo", "Content-Type: audio/mpeg\nicy-metaint: 10\nicy-br: 128,128", cuerpo)
        val dichos = mutableListOf<String?>()
        val e = ConexionRadio { dichos += it }.abrir("$base/vivo")
        assertArrayEquals(audio, e.flujo.readBytes())
        assertEquals(listOf("Ana's Band - Canción", null), dichos)
        assertEquals("mp3", e.extension)
        assertEquals("MP3 · 128 kbps", e.formato)
        assertFalse(e.finita)
        assertTrue(pedidos.single().contains("Icy-MetaData: 1", ignoreCase = true))
    }

    // Un corte dentro del título es el final, no un ciclo ni basura en el audio
    @Test
    fun unTituloCortadoEsElFinal() {
        val flujo = SinTitulos(ByteArrayInputStream(byteArrayOf(1, 2, 5, 65, 66)), 2) { }
        assertArrayEquals(byteArrayOf(1, 2), flujo.readBytes())
    }

    @Test
    fun sigueRedireccionesYNoSeQuedaDandoVueltas() {
        pone("/a", "Location: /b", codigo = "302 Found")
        pone("/b", "Content-Type: audio/aacp\nContent-Length: 3", byteArrayOf(1, 2, 3))
        val e = ConexionRadio { }.abrir("$base/a")
        assertEquals("aac", e.extension)
        assertArrayEquals(byteArrayOf(1, 2, 3), e.flujo.readBytes())
        assertTrue("dice cuánto mide y no es una estación: es un archivo", e.finita)
        pone("/vueltas", "Location: /vueltas", codigo = "301 Moved")
        assertTrue(falla("/vueltas").definitivo)
        pone("/archivo", "Location: file:///etc/hosts", codigo = "302 Found")
        assertTrue(falla("/archivo").definitivo)
    }

    @Test
    fun deUnaListaSacaLaPrimeraQueResponda() {
        pone("/lista.pls", "Content-Type: audio/x-scpls", "[playlist]\nNumberOfEntries=2\nFile1=$base/no\nTitle1=Una\nFile2=$base/vivo\nLength2=-1\n".toByteArray())
        pone("/vivo", "Content-Type: application/ogg\nContent-Length: 999\nicy-name: Una", byteArrayOf(7))
        val e = ConexionRadio { }.abrir("$base/lista.pls")
        assertEquals("ogg", e.extension)
        assertFalse("una estación con un largo inventado sigue siendo una estación", e.finita)
        // Una lista que se nombra a sí misma se acaba
        pone("/yo.m3u", "Content-Type: audio/x-mpegurl", "#EXTM3U\nyo.m3u\n".toByteArray())
        assertTrue(falla("/yo.m3u").definitivo)
    }

    @Test
    fun diceQueEsLoQueNoPuede() {
        // Protegido, y con un códec que no es AAC ni MP3
        pone("/hls.m3u8", "Content-Type: application/vnd.apple.mpegurl", "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"k\"\n#EXTINF:6,\nparte1.ts\n".toByteArray())
        assertTrue(falla("/hls.m3u8").let { it.definitivo && "HLS" in it.motivo })
        pone("/pagina", "Content-Type: text/html; charset=utf-8", "<html>".toByteArray())
        assertTrue(falla("/pagina").let { it.definitivo && "página" in it.motivo })
        assertTrue(falla("/no-existe").let { it.definitivo && "404" in it.motivo })
        pone("/llena", "", codigo = "503 Full")
        assertFalse("una estación llena puede tener sitio en un rato", falla("/llena").definitivo)
    }

    // Detener no espera a que la estación diga algo
    @Test
    fun cerrarSueltaUnaLecturaQueEspera() {
        pone("/callada", "Content-Type: audio/mpeg", byteArrayOf(1))
        val c = ConexionRadio { }
        val e = c.abrir("$base/callada")
        assertEquals(1, e.flujo.read())
        val lectura = java.util.concurrent.CompletableFuture.runAsync { runCatching { while (e.flujo.read() >= 0) Unit } }
        Thread.sleep(200)
        val desde = System.nanoTime()
        c.cerrar()
        lectura.get(5, TimeUnit.SECONDS)
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - desde) < 5)
        assertThrows(IOException::class.java) { c.abrir("$base/callada") }
    }

    @Test
    fun leeLosTextosComoVengan() {
        assertEquals("Canción", textoDeRadio("Canción".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("Canción", textoDeRadio("Canción".toByteArray()))
        assertEquals("Ana - Una", tituloDeRadio("StreamTitle='Ana - Una'"))
        assertNull(tituloDeRadio("StreamTitle=' - ';"))
        assertNull(tituloDeRadio("StreamUrl='x';"))
        assertEquals(listOf("http://a.example/x", "http://b.example/otra"), enlacesDeLista("\uFEFF#EXTM3U\r\n#EXTINF:-1,Una\r\nhttp://a.example/x\r\n/otra\r\nhttp://a.example/x\r\n", "http://b.example/l/lista.m3u"))
        assertEquals("", extensionDeRadio("application/octet-stream", "/stream"))
        assertEquals("aac", extensionDeRadio("application/octet-stream", "/stream.aac"))
    }
}
