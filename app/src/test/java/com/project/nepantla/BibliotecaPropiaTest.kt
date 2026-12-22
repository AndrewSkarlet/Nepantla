package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Nepantla 0.12.0 · bloque 5b: archivos que MediaStore no indexa (APE, WavPack, DSD…)
class BibliotecaPropiaTest {
    private val soportadas = setOf("flac", "mp3", "ape", "wv", "dsf", "dff", "opus")

    @Test
    fun ids_estables_negativos_y_distintos() {
        val a = idArchivoPropio("content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2Fa.dsf")
        assertEquals(a, idArchivoPropio("content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2Fa.dsf"))
        assertTrue(a < 0)
        assertNotEquals(a, idArchivoPropio("content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2Fb.dsf"))
        // Muchos archivos: sin choques y nunca 0 ni positivos
        val ids = (0 until 20_000).map { idArchivoPropio("file:///storage/emulated/0/Music/pista$it.wv") }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { it < 0 })
    }

    @Test
    fun solo_lo_que_core_lee_y_mediastore_no_tiene() {
        val enMediaStore = setOf(claveArchivo("Cancion.FLAC", 1000), claveArchivo("otra.mp3", 50))
        val encontrados = listOf(
            ArchivoEncontrado("u1", "Cancion.flac", 1000, 0),   // ya está en MediaStore (mismo nombre y tamaño)
            ArchivoEncontrado("u2", "Cancion.flac", 999, 0),    // otro archivo con el mismo nombre
            ArchivoEncontrado("u3", "disco.dsf", 5000, 0),
            ArchivoEncontrado("u4", "disco.DFF", 6000, 0),
            ArchivoEncontrado("u5", "portada.jpg", 100, 0),     // no es audio de Core
            ArchivoEncontrado("u6", "Live.ape", 7000, 0),
            ArchivoEncontrado("u7", "Live.ape", 7000, 0),       // la misma carpeta elegida dos veces
            ArchivoEncontrado("u8", "sin_extension", 10, 0),
        )
        assertEquals(listOf("u2", "u3", "u4", "u6"), archivosNuevos(encontrados, soportadas, enMediaStore).map { it.uri })
    }

    @Test
    fun datos_de_la_cancion_desde_core_o_desde_el_nombre() {
        val a = ArchivoEncontrado("content://x/1", "03 - Tímida.dsf", 1, 1_700_000_000_000)
        val meta = JSONObject().put("titulo", "Tímida, santa y peligrosa").put("artista", "Artista Ñ").put("album", "Álbum")
            .put("artista_album", "Varios").put("pista", 3).put("duracion_ms", 215_000)
        val d = datosPropios(a, meta)
        assertEquals("Tímida, santa y peligrosa", d.titulo)
        assertEquals("Varios", d.artistaAlbum)
        assertEquals(3, d.pista)
        assertEquals(215_000L, d.duracionMs)
        assertEquals(1_700_000_000L, d.fechaAgregada)
        assertEquals(idArchivoPropio("content://x/1"), d.id)
        // Sin etiquetas (o Core no disponible): el nombre del archivo
        val sin = datosPropios(a, JSONObject().put("titulo", JSONObject.NULL).put("pista", JSONObject.NULL))
        assertEquals("03 - Tímida", sin.titulo)
        assertEquals("Artista desconocido", sin.artista)
        assertEquals("Álbum desconocido", sin.album)
        assertEquals(0, sin.pista)
        assertEquals(null, datosPropios(a, null).artistaAlbum)
    }

    @Test
    fun nombres_de_carpetas() {
        assertEquals("Memoria interna › Music › Hi-Res", nombreCarpeta("primary:Music/Hi-Res"))
        assertEquals("Memoria interna", nombreCarpeta("primary:"))
        assertEquals("Tarjeta SD › DSD", nombreCarpeta("1234-ABCD:DSD"))
        assertEquals("Carpeta", nombreCarpeta(null))
        assertEquals("dsf", extensionDeNombre("Disco.DSF"))
        assertEquals("", extensionDeNombre("sin_extension"))
    }

    @Test
    fun las_propias_se_mezclan_por_titulo() {
        val ms = listOf(cancion(1, "Amor", "A", "X"), cancion(2, "Zeta", "B", "Y"))
        assertEquals(ms, unirConPropias(ms, emptyList()))
        val unidas = unirConPropias(ms, listOf(cancion(-5, "medio", "C", "Z")))
        assertEquals(listOf(1L, -5L, 2L), unidas.map { it.id })
    }
}

// 0.22.0: Core ya da la duración de MKA y WebM; lo que se guardó sin ella se vuelve a leer
class DuracionSinSaberTest {
    @Test
    fun se_olvida_solo_lo_que_no_tenia_duracion() {
        BaseSqlPrueba().use { b ->
            b.ejecutar("CREATE TABLE archivos (uri TEXT PRIMARY KEY, tamano INTEGER NOT NULL, modificado INTEGER NOT NULL, meta TEXT)")
            fun meta(duracion: Any?) = org.json.JSONObject().put("titulo", "t").put("duracion_ms", duracion ?: org.json.JSONObject.NULL).put("pista", 1).toString()
            listOf("buena.dsf" to meta(200_000), "sin.webm" to meta(null), "cero.m4a" to meta(0), "corta.wv" to meta(10),
                "solo.mka" to org.json.JSONObject().put("duracion_ms", 0).toString(), "nada.ape" to null)
                .forEach { (uri, m) -> b.ejecutar("INSERT INTO archivos VALUES (?, 1, 1, ?)", uri, m) }
            b.ejecutar(OLVIDAR_SIN_DURACION)
            assertEquals(listOf(listOf<Any?>("buena.dsf"), listOf<Any?>("corta.wv")), b.consultar("SELECT uri FROM archivos ORDER BY uri"))
        }
    }

    @Test
    fun sin_duracion_el_tiempo_sigue_avanzando() {
        assertEquals(30_000L, tiempoTranscurrido(60_000, 0.5f, 12_345))
        assertEquals(12_345L, tiempoTranscurrido(0, 0f, 12_345))
        assertEquals(0L, tiempoTranscurrido(0, 0f, -1))
    }

    @Test
    fun una_duracion_de_cero_no_borra_la_de_android() {
        assertEquals(200_000L, duracionConocida(200_000, 0))
        assertEquals(200_000L, duracionConocida(200_000, null))
        assertEquals(180_000L, duracionConocida(200_000, 180_000))
    }
}

// Bloque 6, punto 6: «Solo estas carpetas»
class CarpetasTest {
    @Test
    fun dentro_de_la_carpeta_elegida() {
        assertTrue(dentroDeArbol("external_primary", "Music/Hi-Res/Álbum/", "primary:Music/Hi-Res"))
        assertTrue(dentroDeArbol("external_primary", "music/hi-res/", "primary:Music/Hi-Res"))
        assertTrue("otra carpeta con el mismo inicio", !dentroDeArbol("external_primary", "Music/Hi-ResOtra/", "primary:Music/Hi-Res"))
        assertTrue(!dentroDeArbol("external_primary", "WhatsApp/Media/Audio/", "primary:Music"))
        assertTrue("raíz del volumen", dentroDeArbol("external_primary", "Download/", "primary:"))
        assertTrue("tarjeta SD", dentroDeArbol("1234-abcd", "Music/", "1234-ABCD:Music"))
        assertTrue("otro volumen", !dentroDeArbol("1234-abcd", "Music/", "primary:Music"))
        assertTrue(!dentroDeArbol("external_primary", null, "primary:Music"))
    }
}
