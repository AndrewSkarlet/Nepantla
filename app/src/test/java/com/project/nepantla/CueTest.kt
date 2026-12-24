package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.30.0 #4: hojas .cue como pistas virtuales
class CueTest {
    private val texto = """
        REM GENRE Rock
        REM DISCNUMBER 2
        PERFORMER "Ana"
        TITLE "Luz"
        FILE "Ana - Luz.wav" WAVE
          TRACK 01 AUDIO
            TITLE "Uno"
            INDEX 00 00:00:00
            INDEX 01 00:00:32
          TRACK 02 AUDIO
            TITLE "La "otra" noche"
            PERFORMER "Ana y Sol"
            INDEX 00 03:10:00
            INDEX 01 03:12:40
          TRACK 03 AUDIO
            INDEX 01 101:00:74
    """.trimIndent()

    private fun hoja(ruta: String, texto: String = this.texto) = HojaGuardada("content://$ruta", ruta, "primary:Music", "1,1", texto)
    private fun flac(id: Long, ruta: String, minutos: Int = 120) = pista(id, "Ana - Luz", "Álbum desconocido", minutos, albumId = 9, artista = "Artista desconocido", ruta = ruta)

    @Test
    fun lee_la_hoja() {
        val h = leerCue("\uFEFF" + texto.replace("\n", "\r\n"))
        assertEquals(listOf("Luz", "Ana", 2), listOf(h.titulo, h.artista, h.disco))
        assertEquals("Ana - Luz.wav", h.archivos.single().nombre)
        val otra = (3 * 60 + 12) * 75 + 40
        val ultima = 101 * 60 * 75 + 74
        assertEquals(
            listOf(
                PistaDeHoja(1, "Uno", null, TramoCue(32, otra)), // la pausa de la 2 suena al final de la 1
                PistaDeHoja(2, "La \"otra\" noche", "Ana y Sol", TramoCue(otra, ultima)),
                PistaDeHoja(3, null, null, TramoCue(ultima))
            ), h.archivos.single().pistas
        )
    }

    @Test
    fun las_raras_no_rompen_nada() {
        for (malo in listOf("", "cualquier cosa", "TRACK\nINDEX\nFILE", "INDEX 01 00:00:00", "FILE \"a.wav\" WAVE\nTRACK 01 AUDIO\nINDEX 01 aa:bb:cc\nINDEX 01 00:61:00"))
            assertTrue(malo, leerCue(malo).archivos.all { it.pistas.isEmpty() })
        // Sin comillas, en minúsculas y con una pista de datos
        val h = leerCue("file mi disco.wav WAVE\ntrack 1 MODE1/2352\nindex 1 00:00:00\ntrack 2 audio\ntitle Hola mundo\nindex 1 00:10:00")
        assertEquals("mi disco.wav", h.archivos.single().nombre)
        assertEquals(listOf(PistaDeHoja(2, "Hola mundo", null, TramoCue(750))), h.archivos.single().pistas)
    }

    @Test
    fun la_pausa_en_el_archivo_anterior_no_mueve_la_pista() {
        // Un archivo por canción, con la pausa al final del de antes
        val h = leerCue("FILE \"1.wav\" WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nINDEX 00 03:00:00\nFILE \"2.wav\" WAVE\nINDEX 01 00:00:00")
        assertEquals(listOf(listOf(TramoCue(0)), listOf(TramoCue(0))), h.archivos.map { a -> a.pistas.map { it.tramo } })
        // Esas ya son canciones: la hoja no cambia nada
        val canciones = listOf(flac(1, "/storage/emulated/0/Music/1.wav"), flac(2, "/storage/emulated/0/Music/2.wav"))
        assertTrue(unirCue(listOf(hoja("/storage/emulated/0/Music/x.cue", "FILE \"1.wav\" WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:00\nFILE \"2.wav\" WAVE\nTRACK 02 AUDIO\nINDEX 01 00:00:00")), canciones).isEmpty())
    }

    @Test
    fun une_cada_hoja_con_su_archivo() {
        val h = hoja("/storage/emulated/0/Music/Luz/disco.cue")
        fun archivo(vararg rutas: String) = unirCue(listOf(h), rutas.mapIndexed { i, r -> flac(i + 1L, r) }).singleOrNull()?.first?.id
        assertEquals("el que dice", 2L, archivo("/storage/emulated/0/Music/Luz/Ana - Luz.flac", "/storage/emulated/0/Music/Luz/ANA - LUZ.WAV"))
        assertEquals("con otra extensión, y de una carpeta elegida", 1L, archivo("primary:Music/Luz/Ana - Luz.ape"))
        assertEquals("con el nombre de la hoja", 2L, archivo("/storage/emulated/0/Music/Luz/otro.flac", "/storage/emulated/0/Music/Luz/Disco.flac"))
        assertNull("en otra carpeta no", archivo("/storage/emulated/0/Music/Ana - Luz.wav"))
        assertNull(archivo("/storage/emulated/0/Music/Luz/otro.flac"))
        assertEquals("/storage/emulated/0/Music/Año + 1/a.cue", rutaLegible("file:///storage/emulated/0/Music/A%C3%B1o%20+%201/a.cue"))
        // Dos hojas del mismo archivo: una sola
        assertEquals(1, unirCue(listOf(h, h.copy(uri = "content://b", ruta = "/storage/emulated/0/Music/Luz/b.cue")), listOf(flac(1, "/storage/emulated/0/Music/Luz/Ana - Luz.flac"))).size)
    }

    @Test
    fun cada_pista_es_una_cancion() {
        val archivo = flac(7, "/storage/emulated/0/Music/Luz/Ana - Luz.flac")
        val (de, pistas) = unirCue(listOf(hoja("/storage/emulated/0/Music/Luz/Ana - Luz.cue")), listOf(archivo)).single()
        assertSame(archivo, de)
        assertEquals(listOf("Uno", "La \"otra\" noche", "Pista 3"), pistas.map { it.titulo })
        assertEquals(listOf("Ana", "Ana y Sol", "Ana"), pistas.map { it.artista })
        assertTrue(pistas.all { it.album == "Luz" && it.artistaAlbum == "Ana" && it.disco == 2 })
        assertEquals("todo el archivo menos los 32 cuadros del principio", 120 * 60_000L - 426, pistas.sumOf { it.duracionMs })
        // Negativos: «Eliminar» nunca borra el archivo entero por una de sus pistas
        assertTrue(pistas.all { it.id < 0 && UrisCanciones.esPropia(it.id) } && pistas.map { it.id }.toSet().size == 3)
        // Aunque Android le dé otro id al archivo
        assertEquals(pistas, unirCue(listOf(hoja("/storage/emulated/0/Music/Luz/x.cue")), listOf(flac(99, archivo.ruta!!))).single().second)
        // La hoja habla de más tiempo del que hay
        assertEquals(2, unirCue(listOf(hoja("/storage/emulated/0/Music/Luz/x.cue")), listOf(flac(7, archivo.ruta!!, minutos = 60))).single().second.size)
    }

    @Test
    fun en_la_biblioteca_toman_el_lugar_del_archivo() {
        val (a, b, c) = listOf(cancion(1, "a", "x", "y"), cancion(2, "b", "x", "y"), cancion(3, "c", "x", "y"))
        val pistas = listOf(cancion(-1, "p1", "x", "y"), cancion(-2, "p2", "x", "y"))
        val cue = listOf(DiscoDeCue(b, pistas))
        assertEquals(listOf(a, *pistas.toTypedArray(), c).map { it.id }, conPistasDeCue(listOf(a, b, c), cue).map { it.id })
        // Sin conectar: las listas no cambian, pero la pista se puede reproducir y mostrar por su id
        val datos = DatosBiblioteca.desde(listOf(a, b, c), emptyList(), cue)
        assertEquals(3, datos.canciones.size)
        assertSame(pistas[1], datos.porId[-2L])
        assertSame(b, datos.porId[2L])
    }

    @Test
    fun solo_se_abren_las_hojas_nuevas_o_cambiadas() {
        val abiertas = ArrayList<String>()
        fun archivo(n: String, tamano: Long = 5, arbol: String = "primary:Music") = ArchivoEncontrado("content://$n", n, tamano, 1, arbol, "$arbol/$n")
        fun leer(antes: List<HojaGuardada>, vararg a: ArchivoEncontrado, incompletos: Set<String> = emptySet()): List<HojaGuardada> {
            abiertas.clear()
            return hojasAlDia(antes, a.toList(), incompletos) { abiertas += it; "TITLE x".toByteArray() }
        }
        val v1 = leer(emptyList(), archivo("a.cue"), archivo("B.CUE"), archivo("c.flac"), archivo("enorme.cue", tamano = 50_000_000))
        assertEquals(listOf("content://a.cue", "content://B.CUE"), abiertas)
        assertEquals("/storage/emulated/0/Music/a.cue", v1[0].ruta)
        val v2 = leer(v1, archivo("a.cue"), archivo("B.CUE", tamano = 6))
        assertEquals(listOf("content://B.CUE"), abiertas)
        assertEquals("la que se borró se olvida", listOf("content://a.cue"), leer(v2, archivo("a.cue")).map { it.uri })
        assertEquals("salvo si la carpeta no se pudo leer", v2, leer(v2, incompletos = setOf("primary:Music")))
        BaseSqlPrueba().use { b ->
            val t = TablasBiblioteca(b)
            t.ponerHojas(v1); t.ponerHojas(v2)
            assertEquals(v2.toSet(), t.hojas().toSet())
            t.vaciar()
            assertTrue(t.hojas().isEmpty())
        }
    }

    @Test
    fun gana_la_codificacion_con_la_que_existe_el_archivo() {
        val sjis = charset("windows-31j")
        fun hoja(archivo: String, titulo: String) = "TITLE \"$titulo\"\nFILE \"$archivo\" WAVE\nTRACK 01 AUDIO\nTITLE \"$titulo\"\nINDEX 01 00:00:00"
        fun leida(texto: String, codificacion: java.nio.charset.Charset, vararg cerca: String) = textoDeCue(texto.toByteArray(codificacion), cerca.toList())
        val japonesa = hoja("夜想曲.wav", "夜")
        assertEquals("existe tal cual", japonesa, leida(japonesa, sjis, "otra.flac", "夜想曲.wav"))
        assertEquals("con otra extensión", japonesa, leida(japonesa, sjis, "夜想曲.flac"))
        // Los mismos bytes son texto en las dos: decide el archivo
        val francesa = hoja("Météo.wav", "Météo")
        assertEquals(francesa, leida(francesa, charset("windows-1252"), "Météo.flac"))
        val comoJaponesa = String(francesa.toByteArray(charset("windows-1252")), sjis)
        assertTrue(comoJaponesa != francesa)
        assertEquals(comoJaponesa, leida(francesa, charset("windows-1252"), leerCue(comoJaponesa).archivos.single().nombre))
        // El nombre no lo dice: por cómo se ve
        for (t in listOf("さくら", "メモリー", "東京物語")) assertEquals(hoja("disco.wav", t), leida(hoja("disco.wav", t), sjis, "disco.wav"))
        for (t in listOf("Canción del niño", "Météo d'été", "Ângela à noite", "Straße")) assertEquals(hoja("disco.wav", t), leida(hoja("disco.wav", t), charset("windows-1252")))
        // Sin duda posible
        for (c in listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE)) assertEquals(japonesa, leida(japonesa, c))
        for (c in listOf(Charsets.UTF_16LE, Charsets.UTF_16BE)) assertEquals(japonesa, leida("\uFEFF" + japonesa, c))
        for (raro in listOf(byteArrayOf(), byteArrayOf(-1), byteArrayOf(-126), byteArrayOf(0, 0))) textoDeCue(raro, emptyList())
    }

    @Test
    fun las_hojas_de_antes_se_vuelven_a_abrir_una_vez() {
        val bytes = "FILE \"夜想曲.wav\" WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:00".toByteArray(charset("windows-31j"))
        fun archivo(n: String) = ArchivoEncontrado("content://$n", n, 5, 1, "primary:Music", "primary:Music/$n")
        val archivos = listOf(archivo("a.cue"), archivo("夜想曲.wav"))
        val vieja = HojaGuardada("content://a.cue", "/storage/emulated/0/Music/a.cue", "primary:Music", "5,1", "ilegible")
        var veces = 0
        val v = hojasAlDia(listOf(vieja), archivos, emptySet()) { veces++; bytes }
        assertEquals("夜想曲.wav", leerCue(v.single().texto).archivos.single().nombre)
        assertEquals(v, hojasAlDia(v, archivos, emptySet()) { veces++; bytes })
        assertEquals(1, veces)
    }

    @Test
    fun el_trozo_viaja_a_core_y_a_la_cola() {
        for (t in listOf(TramoCue(0, 32), TramoCue(75))) assertEquals(t, TramoCue.deTexto(t.texto()))
        for (malo in listOf(null, "", "a-b", "5", "5-x", "-5-6")) assertNull(malo, TramoCue.deTexto(malo))
        val p = JSONObject(peticionConCrossfade(peticionConTramo("""{"modo":"PISTA"}""", TramoCue(61, 90)), 2000))
        assertEquals("""{"inicio":61,"fin":90}""", p.getJSONObject("tramo").let { """{"inicio":${it.getInt("inicio")},"fin":${it.getInt("fin")}}""" })
        assertEquals("PISTA" to 2000, p.getString("modo") to p.getInt("crossfade_ms"))
        assertTrue(!JSONObject(peticionConTramo("", TramoCue(61))).getJSONObject("tramo").has("fin"))
        assertEquals("sin trozo, la de siempre", "x", peticionConTramo("x", null))
    }
}
