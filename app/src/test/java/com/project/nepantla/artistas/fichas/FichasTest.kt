package com.project.nepantla.artistas.fichas

import com.project.nepantla.artistas.musicbrainz.ErrorServidorMB
import com.project.nepantla.artistas.musicbrainz.LimitadorRitmo
import com.project.nepantla.artistas.musicbrainz.LimiteMB
import com.project.nepantla.artistas.musicbrainz.MiniJson
import com.project.nepantla.artistas.musicbrainz.RespuestaInvalidaMB
import com.project.nepantla.artistas.musicbrainz.SinConexionMB
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

// Las respuestas son inventadas, con la forma que documenta cada servicio
class FichasTest {
    private class RedFalsa(val textos: Map<String, String?>, val imagenes: Map<String, ByteArray?> = emptyMap()) : RedFichas {
        val pedidas = ArrayList<String>()
        private fun <T> de(mapa: Map<String, T?>, url: String): T? {
            val clara = URLDecoder.decode(url, "UTF-8"); pedidas += clara
            return mapa.entries.firstOrNull { it.key in clara }?.value
        }
        override suspend fun texto(url: String) = de(textos, url)
        override suspend fun imagen(url: String) = de(imagenes, url)
    }

    private val relaciones = """{"relations":[{"type":"discogs","url":{"resource":"https://www.discogs.com/artist/1"}},
        {"type":"wikidata","url":{"resource":"https://www.wikidata.org/wiki/Q77"}}]}"""
    private val sitios = """{"entities":{"Q77":{"sitelinks":{"enwiki":{"title":"Los Ejemplos","url":"https://en.wikipedia.org/wiki/Los_Ejemplos"},
        "eswiki":{"title":"Los Ejemplos (banda)","url":"https://es.wikipedia.org/wiki/Los_Ejemplos_(banda)"}}}},"success":1}"""
    private val descartada = """{"claims":{"P18":[{"rank":"deprecated","mainsnak":{"datavalue":{"value":"Vieja.jpg"}}},
        {"rank":"normal","mainsnak":{"datavalue":{"value":"Otra.jpg"}}},{"rank":"preferred","mainsnak":{"datavalue":{"value":"Los Ejemplos 2020.jpg"}}}]}}"""
    private val commons = """{"query":{"pages":[{"imageinfo":[{"thumburl":"https://upload.wikimedia.org/960px-x.jpg","url":"https://upload.wikimedia.org/x.jpg",
        "descriptionurl":"https://commons.wikimedia.org/wiki/File:X.jpg","extmetadata":{"Artist":{"value":"<a href=\"//x\">Ana &amp; Luis</a>"},
        "LicenseShortName":{"value":"CC BY-SA 4.0"},"LicenseUrl":{"value":"http://creativecommons.org/licenses/by-sa/4.0"}}}]}]}}"""
    private fun extracto(t: String) = """{"query":{"pages":[{"title":"x","extract":"$t"}]}}"""
    private val largo = "Los Ejemplos son una banda inventada para estas pruebas."

    private fun artista(red: RedFichas) = runBlocking { BuscadorFichas(red) { 5L }.artista("los ejemplos", "id-1") }

    @Test fun `un artista sale con su texto en espanol y su foto con autor y licencia`() {
        val red = RedFalsa(
            mapOf("/artist/id-1" to relaciones, "wbgetentities" to sitios, "es.wikipedia.org" to extracto(largo), "wbgetclaims" to descartada, "commons.wikimedia.org" to commons),
            mapOf("960px-x.jpg" to byteArrayOf(1, 2))
        )
        val r = artista(red)
        assertEquals(largo, r.ficha.texto)
        assertEquals("es", r.ficha.idioma)
        assertEquals("https://es.wikipedia.org/wiki/Los_Ejemplos_(banda)", r.ficha.urlTexto)
        assertEquals(CreditoImagen("Ana & Luis", "CC BY-SA 4.0", "https://creativecommons.org/licenses/by-sa/4.0", "https://commons.wikimedia.org/wiki/File:X.jpg"), r.ficha.credito)
        assertTrue(r.ficha.conImagen)
        assertArrayEquals(byteArrayOf(1, 2), r.imagen)
        assertTrue(red.pedidas.any { "titles=File:Los Ejemplos 2020.jpg" in it })
        assertFalse("en inglés no hacía falta", red.pedidas.any { "en.wikipedia.org" in it })
        assertTrue(red.pedidas.all { it.startsWith("https://") })
    }

    @Test fun `si en espanol no dice nada se usa el ingles`() {
        val f = artista(RedFalsa(mapOf("/artist/" to relaciones, "wbgetentities" to sitios, "es.wikipedia.org" to extracto(""), "en.wikipedia.org" to extracto(largo)))).ficha
        assertEquals("en", f.idioma)
        assertEquals("https://en.wikipedia.org/wiki/Los_Ejemplos", f.urlTexto)
        assertFalse(f.conImagen)
    }

    @Test fun `una foto sin licencia no se usa`() {
        val sinLicencia = commons.replace("LicenseShortName", "Otra")
        val red = RedFalsa(mapOf("/artist/" to relaciones, "wbgetclaims" to descartada, "commons.wikimedia.org" to sinLicencia), mapOf("960px" to byteArrayOf(1)))
        val r = artista(red)
        assertTrue(r.ficha.vacia)
        assertNull(r.imagen)
        assertFalse(red.pedidas.any { "upload.wikimedia.org" in it })
    }

    @Test fun `sin wikidata no se pregunta a nadie mas`() {
        val red = RedFalsa(mapOf("/artist/" to """{"relations":[]}"""))
        assertTrue(artista(red).ficha.vacia)
        assertEquals(1, red.pedidas.size)
    }

    @Test fun `un error de MediaWiki no se confunde con que no haya nada`() {
        val red = RedFalsa(mapOf("/artist/" to relaciones, "wbgetentities" to """{"error":{"code":"ratelimited"}}"""))
        assertThrows(RespuestaInvalidaMB::class.java) { artista(red) }
        assertThrows(RespuestaInvalidaMB::class.java) { ParseadorFichas.wikidata("<html>") }
    }

    // ----- Álbumes -----

    private fun grupo(id: String, titulo: String, tipo: String = "Album", secundarios: String = "", artista: String = "Los Ejemplos") =
        """{"id":"$id","title":"$titulo","primary-type":"$tipo","secondary-types":[$secundarios],"artist-credit":[{"name":"$artista","artist":{"id":"a","name":"$artista"}}]}"""
    private fun grupos(vararg g: String) = """{"release-groups":[${g.joinToString(",")}]}"""

    @Test fun `la portada solo se pide si el album no tiene`() = runBlocking {
        val textos = mapOf("release-group/?query" to grupos(grupo("rg", "Uno")), "release-group/rg" to relaciones, "wbgetentities" to sitios, "es.wikipedia.org" to extracto(largo))
        val con = RedFalsa(textos, mapOf("coverartarchive.org/release-group/rg/front" to byteArrayOf(9)))
        val r = BuscadorFichas(con).album("k", "Los Ejemplos", "Uno (Deluxe Edition)", 12, quierePortada = true)
        assertTrue(r.ficha.conImagen && r.ficha.imagenBuscada)
        assertEquals(largo, r.ficha.texto)
        assertTrue("releasegroup:\"Uno\" AND artist:\"Los Ejemplos\"" in con.pedidas.first())
        val sin = RedFalsa(textos)
        val r2 = BuscadorFichas(sin).album("k", "Los Ejemplos", "Uno", 12, quierePortada = false)
        assertFalse(r2.ficha.conImagen || r2.ficha.imagenBuscada)
        assertFalse(sin.pedidas.any { "coverartarchive" in it })
    }

    private fun elegir(titulo: String, pistas: Int, vararg g: String, artista: String = "Los Ejemplos") =
        elegirAlbum(ParseadorFichas.albumes(grupos(*g)), artista, titulo, pistas)?.mbid

    @Test fun `se elige el album y solo si no hay duda`() {
        assertEquals("a", elegir("UNO [SACD]", 9, grupo("a", "Uno"), grupo("b", "Uno más")))
        assertEquals("el sencillo no es el disco", "a", elegir("Uno", 9, grupo("s", "Uno", "Single"), grupo("a", "Uno")))
        assertEquals("s", elegir("Uno - Single", 1, grupo("s", "Uno", "Single"), grupo("a", "Uno")))
        assertEquals("a", elegir("Uno", 9, grupo("v", "Uno", secundarios = "\"Live\""), grupo("a", "Uno")))
        assertNull("dos discos iguales", elegir("Uno", 9, grupo("a", "Uno"), grupo("b", "Uno")))
        assertNull("una canción suelta no dice si es el disco o el sencillo", elegir("Uno", 1, grupo("s", "Uno", "Single"), grupo("a", "Uno")))
        assertNull("solo hay un sencillo", elegir("Uno", 9, grupo("s", "Uno", "Single")))
        assertNull("de otro artista", elegir("Uno", 9, grupo("a", "Uno", artista = "Otros")))
        assertNull(elegir("Uno", 9))
        assertNull(elegir("???", 9, grupo("a", "!!!")))
    }

    @Test fun `un credito de varios vale completo`() {
        val dos = """{"id":"d","title":"Uno","primary-type":"Album","artist-credit":[{"name":"Ana","joinphrase":" & "},{"name":"Luis"}]}"""
        assertEquals("d", elegir("Uno", 9, dos, artista = "Ana & Luis"))
        assertEquals("d", elegir("Uno", 9, dos, artista = "Ana"))
    }

    @Test fun `del titulo solo se quita lo de la edicion`() {
        assertEquals("Uno", tituloSinEdicion("Uno (2011 Remaster) [Hi-Res]"))
        assertEquals("Uno", tituloSinEdicion("Uno CD2"))
        assertEquals("Uno (Parte Dos)", tituloSinEdicion("Uno (Parte Dos)"))
        assertEquals("(Deluxe)", tituloSinEdicion("(Deluxe)"))
        assertEquals("Uno Mono", tituloSinEdicion("Uno Mono"))
    }

    // ----- Guardar -----

    @Test fun `una ficha se guarda y se lee igual`() {
        val f = Ficha(TipoFicha.ALBUM, "a|b", "Línea\n\n«dos» \"tres\"", "en", "https://x", true, CreditoImagen(null, "CC0", null, "https://y"), true, 99L)
        assertEquals(f, CodecFicha.deJson(CodecFicha.aJson(f)))
        val vacia = Ficha(TipoFicha.ARTISTA, "a")
        assertEquals(vacia, CodecFicha.deJson(CodecFicha.aJson(vacia)))
        listOf("", "{}", "{\"tipo\":\"X\",\"clave\":\"a\"}", CodecFicha.aJson(f).dropLast(9)).forEach { assertNull(CodecFicha.deJson(it)) }
    }

    @Test fun `lo encontrado no se repite y lo que faltaba se busca al mes`() {
        val mes = 31L * 24 * 60 * 60 * 1000
        assertTrue(hayQueConsultar(null, false, 0))
        val vacia = Ficha(TipoFicha.ALBUM, "a", consultadaMs = 0)
        assertFalse(hayQueConsultar(vacia, false, 1000))
        assertTrue(hayQueConsultar(vacia, false, mes))
        assertFalse(hayQueConsultar(vacia.copy(texto = "x"), false, mes))
        assertTrue("perdió su portada", hayQueConsultar(vacia.copy(texto = "x"), true, 1000))
        assertFalse(hayQueConsultar(vacia.copy(texto = "x", imagenBuscada = true), true, mes))
    }

    @Test fun `el extracto queda sin huecos y con tope`() {
        assertEquals("Los Ejemplos, una banda inventada en 1990 para pruebas.\n\nSiguen.", ParseadorFichas.limpiarExtracto("Los Ejemplos ( ), una banda  inventada en 1990 para pruebas.\n\n\nSiguen.\n"))
        assertNull(ParseadorFichas.limpiarExtracto("Corto."))
        assertTrue(ParseadorFichas.limpiarExtracto("palabra ".repeat(2000))!!.let { it.length <= 4001 && it.endsWith("palabra…") })
    }

    @Test fun `un JSON con miles de niveles no acaba con la pila`() {
        assertThrows(MiniJson.ErrorJson::class.java) { MiniJson.leer("[".repeat(500_000)) }
        assertThrows(MiniJson.ErrorJson::class.java) { MiniJson.leer("{\"a\":".repeat(500_000)) }
        assertNotNull(MiniJson.leer("[" + "[1],".repeat(5000) + "[1]]"))
    }

    // ----- La conexión -----

    private class Falsa(url: String, val codigo: Int, val cabeceras: Map<String, String> = emptyMap(), val cuerpo: ByteArray = ByteArray(0)) : HttpURLConnection(URL(url)) {
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun getResponseCode() = codigo
        override fun getHeaderField(n: String?) = cabeceras[n]
        override fun getInputStream() = cuerpo.inputStream()
    }

    private fun red(permitida: Boolean = true, abrir: (String) -> HttpURLConnection) =
        RedFichasHttp("Prueba", LimitadorRitmo(0L), { permitida }, abrir)

    @Test fun `una redireccion a http se sigue por https`() = runBlocking {
        val abiertas = ArrayList<String>()
        val r = red { u ->
            abiertas += u
            if (abiertas.size == 1) Falsa(u, 307, mapOf("Location" to "http://archive.org/a.jpg")) else Falsa(u, 200, cuerpo = byteArrayOf(7))
        }
        assertArrayEquals(byteArrayOf(7), r.imagen("https://coverartarchive.org/x"))
        assertEquals(listOf("https://coverartarchive.org/x", "https://archive.org/a.jpg"), abiertas)
    }

    @Test fun `cada fallo se distingue`() {
        fun con(codigo: Int, cab: Map<String, String> = emptyMap()) = red { Falsa(it, codigo, cab) }
        assertNull(runBlocking { con(404).imagen("https://x.org/a") })
        assertEquals(7000L, assertThrows(LimiteMB::class.java) { runBlocking { con(429, mapOf("Retry-After" to "7")).texto("https://x.org/a") } }.esperaMs)
        assertThrows(ErrorServidorMB::class.java) { runBlocking { con(500).texto("https://x.org/a") } }
        assertThrows("un ciclo de redirecciones termina", ErrorServidorMB::class.java) { runBlocking { con(302, mapOf("Location" to "/a")).texto("https://x.org/a") } }
        assertThrows(SinConexionMB::class.java) { runBlocking { red { throw java.io.IOException("x") }.texto("https://x.org/a") } }
        assertThrows("con datos sin permiso no se abre nada", SinConexionMB::class.java) { runBlocking { red(false) { error("se abrió") }.texto("https://x.org/a") } }
    }

    @Test fun `una respuesta enorme se corta`() {
        assertNull(RedFichasHttp.leerHasta(ByteArray(100).inputStream(), 99))
        assertEquals(100, RedFichasHttp.leerHasta(ByteArray(100).inputStream(), 100)!!.size)
    }

    // ----- Descargar todas -----

    @Test fun `la descarga hace todos los trabajos, cuenta los fallos y no parpadea al reintentar`() = runBlocking {
        val estados = java.util.Collections.synchronizedList(ArrayList<EstadoFichas>())
        val hechos = java.util.Collections.synchronizedList(ArrayList<Int>())
        var intentos = 0
        val trabajos = List<suspend () -> Unit>(20) { i ->
            {
                if (i == 5) throw RespuestaInvalidaMB("x")
                if (i == 7) throw SinConexionMB("no contesta")
                if (i == 0 && intentos++ < 4) throw LimiteMB(10)
                hechos += i
            }
        }
        DescargaFichas({ true }, { }, aLaVez = 1) { estados += it }.correr(trabajos)
        assertEquals((0 until 20) - setOf(5, 7), hechos)
        assertEquals("cuatro esperas seguidas son un solo cambio", listOf(null, AvisoDescarga.OCUPADO, null), estados.take(3).map { it.aviso })
        assertEquals(listOf(false, 20, 20, 2), estados.last().let { listOf(it.activa, it.hechos, it.total, it.conError) })
    }

    @Test fun `sin wifi no se intenta nada y al volver se termina`() = runBlocking {
        var vueltas = 0
        var hecho = 0
        val avisos = ArrayList<AvisoDescarga?>()
        DescargaFichas({ vueltas >= 5 }, { vueltas++ }, aLaVez = 1) { avisos += it.aviso }.correr(listOf(suspend { assertTrue(vueltas >= 5); hecho++; Unit }))
        assertEquals(1, hecho)
        assertEquals(listOf(null, AvisoDescarga.SIN_RED, null, null), avisos)
    }

    @Test fun `varias a la vez no repiten ni se saltan ninguna`() = runBlocking {
        val hechos = java.util.concurrent.ConcurrentLinkedQueue<Int>()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            DescargaFichas({ true }) { }.correr(List(500) { i -> { kotlinx.coroutines.yield(); hechos += i } })
        }
        assertEquals((0 until 500).toList(), hechos.sorted())
    }
}
