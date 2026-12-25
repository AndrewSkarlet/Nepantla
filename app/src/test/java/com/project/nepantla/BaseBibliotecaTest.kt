package com.project.nepantla

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.27.0: la biblioteca guardada (el SQL real, por JDBC), qué se lee al actualizar y cómo se arma lo que se ve
class BaseBibliotecaTest {
    private val base = BaseSqlPrueba()
    private val tablas = TablasBiblioteca(base)

    @After fun cerrar() = base.close()

    private fun fila(id: Long, titulo: String = "T$id", tamano: Long = 100, modificado: Long = 5, volumen: String? = "external_primary", ruta: String = "/storage/emulated/0/Music/$titulo.flac", musica: Boolean = true) =
        FilaArchivo(
            id, OrigenArchivo.MEDIASTORE, null, ruta, volumen, "Music/", null, "$titulo.flac", tamano, modificado, 9, musica, false, titulo, "Ana", "Álbum",
            "Varios", 7, 3, 2, "Bolero", 1_000
        )

    private fun propia(uri: String, nombre: String, tamano: Long = 50, arbol: String = "primary:Hi") =
        filaPropia(ArchivoEncontrado(uri, nombre, tamano, 1_000, arbol, "$arbol/$nombre"), null)

    private fun guardar(vararg f: FilaArchivo) = tablas.aplicar(CambiosBiblioteca(poner = f.toList()))

    private fun aCancion(f: FilaArchivo) = cancion(f.id, f.titulo, f.artista, f.album, f.albumId, f.artistaAlbum)

    // ----- Un video sin audio no es una canción (0.28.0) -----

    @Test
    fun un_video_sin_audio_no_es_cancion_ni_danado() {
        val e = ArchivoEncontrado("content://x/cover.mp4", "cover.mp4", 50, 1_000, "primary:Hi", "primary:Hi/cover.mp4")
        val antes = filaPropia(e, null) // como se guardaba: una canción sin duración
        val otra = propia("content://x/a.ape", "a.ape")
        guardar(antes, otra)
        val danado = "${EstadoArchivo.DANADO};NO_ABRE;false;0\nEl archivo no tiene pista de audio"
        for (f in listOf(antes, otra)) tablas.guardarAnalisis(f, mapOf(ClaseAnalisis.DANADO to danado), 9)
        assertEquals(2, tablas.cuantasDanadas())

        // Se vuelve a mirar aunque el archivo no cambiara, y solo hasta saberlo
        assertTrue(faltaVerSiTieneAudio(antes))
        val ahora = filaPropia(e, org.json.JSONObject("""{"sin_audio":true,"duracion_ms":null}"""))
        assertFalse(faltaVerSiTieneAudio(ahora))
        assertFalse("un video con audio ya leído", faltaVerSiTieneAudio(filaPropia(e, org.json.JSONObject("""{"sin_audio":false,"duracion_ms":1000}"""))))
        assertFalse("otro formato", faltaVerSiTieneAudio(otra))

        val cambios = compararBiblioteca(listOf(antes, otra), listOf(ahora, otra), setOf(ahora.id, otra.id)) { true }
        assertEquals(listOf(ahora.id), cambios.poner.map { it.id })
        tablas.aplicar(cambios)
        assertEquals("solo la que sí es una canción", listOf(otra.id), tablas.danados().map { it.first.id })
        assertEquals(1, tablas.cuantasDanadas())
        val (musica, libros) = armarBiblioteca(tablas.archivos(), AjustesDeLectura(arboles = listOf("primary:Hi")), ::aCancion)
        assertEquals(listOf(otra.id) to 0, musica.map { it.id } to libros.size)
    }

    // ----- Guardar y leer -----

    @Test
    fun lo_guardado_se_lee_igual() {
        val filas = listOf(fila(1), fila(2).copy(genero = null, presente = false, artistaAlbum = null), propia("content://x/a.ape", "a.ape"))
        guardar(*filas.toTypedArray())
        assertEquals(filas.sortedBy { it.id }, tablas.archivos())
        assertEquals("un archivo propio conserva su id de siempre", idArchivoPropio("content://x/a.ape"), tablas.archivos().first().id)
        assertEquals(filas[0], tablas.igual(1, 100, 5))
        assertNull(tablas.igual(1, 101, 5))
    }

    @Test
    fun lo_que_lee_core_solo_se_guarda_si_el_archivo_no_cambio() {
        guardar(fila(1), fila(2))
        val e = EtiquetasArchivo(disco = 2, tipoLanzamiento = "album; live", medio = "CD", formato = "FLAC", frecuencia = 96_000, bits = 24, canales = 2, portada = true)
        val letra = LetraGuardada(1, false, "0\thola")
        // La 2 cambió mientras Core la leía
        assertEquals(setOf(1L), tablas.guardarLecturas(listOf(LecturaArchivo(fila(1), e, letra), LecturaArchivo(fila(2, tamano = 99), e, null)), 1))
        assertEquals(mapOf(1L to e), tablas.etiquetas())
        assertEquals(listOf(1, 0), tablas.archivos().map { it.lector })
        assertEquals(listOf(letra), tablas.letras())
    }

    // ----- Actualizar solo lo que cambió -----

    @Test
    fun solo_cambia_lo_nuevo_lo_distinto_y_lo_borrado() {
        val leido = fila(1).copy(lector = 1)
        val guardadas = listOf(leido, fila(2).copy(lector = 1), fila(3).copy(lector = 1))
        // La 1 sigue igual; la 2 cambió de tamaño; la 3 ya no está; la 4 es nueva
        val c = compararBiblioteca(guardadas, listOf(fila(1), fila(2, tamano = 200), fila(4)), setOf(1, 2, 4)) { true }
        assertEquals(listOf(2L, 4L), c.poner.map { it.id })
        assertTrue("hay que volver a leerlas", c.poner.all { it.lector == 0 })
        assertEquals(setOf(3L), c.borrar)
        // Otro título sin tocar el archivo: se guarda, pero Core no lo abre otra vez
        val otro = compararBiblioteca(listOf(leido), listOf(fila(1).copy(titulo = "Otro")), setOf(1)) { true }
        assertEquals(1, otro.poner.single().lector)
        // Si nada cambió no se escribe nada
        assertTrue(compararBiblioteca(listOf(leido), emptyList(), setOf(1)) { true }.vacio)
    }

    @Test
    fun con_la_tarjeta_fuera_se_oculta_y_al_volver_sigue_igual() {
        val sd = fila(2, volumen = "1234-abcd").copy(lector = 1)
        val sinTarjeta = compararBiblioteca(listOf(fila(1), sd), emptyList(), setOf(1)) { it.volumen == "external_primary" }
        assertEquals(setOf(2L), sinTarjeta.ocultar)
        assertTrue(sinTarjeta.borrar.isEmpty())
        val oculta = sd.copy(presente = false)
        assertTrue("ya estaba oculta", compararBiblioteca(listOf(oculta), emptyList(), emptySet()) { false }.vacio)
        // Vuelve sin que MediaStore diga que cambió: Core no la lee otra vez
        assertEquals(listOf(sd), compararBiblioteca(listOf(oculta), emptyList(), setOf(2)) { true }.poner)
        assertTrue(sinNada(listOf(sd), emptySet()))
        assertFalse(sinNada(emptyList(), emptySet()))
    }

    @Test
    fun los_analisis_se_quedan_mientras_el_archivo_sea_el_mismo() {
        fun analizar(id: Long) = base.ejecutar("INSERT INTO analisis VALUES (?, 'BPM', '120', 1, 100, 5, 0)", id)
        fun analizados() = base.consultar("SELECT id FROM analisis ORDER BY id").map { it[0] }
        guardar(fila(1), fila(2), fila(3)); (1L..3L).forEach(::analizar)
        guardar(fila(1).copy(titulo = "Otro"), fila(2, modificado = 6))
        assertEquals("la 2 cambió", listOf(1L, 3L), analizados())
        // Reconstruir no los borra; al volver, solo se tira el del archivo que ya no está
        tablas.vaciar()
        assertEquals(listOf(1L, 3L), analizados())
        guardar(fila(1)); tablas.olvidarAnalisisSueltos()
        assertEquals(listOf(1L), analizados())
    }

    // ----- Reconstruir -----

    // En la app cada cosa está en su archivo; aquí comparten uno a propósito: ni así las toca
    @Test
    fun reconstruir_no_toca_ecualizadores_ni_cola_y_los_ids_no_cambian() {
        val perfiles = PerfilesEq(base) { 1L }
        val eq = AsignacionesEqSql(base)
        val rock = perfiles.crear("Rock", PerfilEq()).valor!!
        eq.fijarCancion(1, rock.id); eq.fijarPlaylist("Mi lista", rock.id)
        TablasCola.crear(base)
        base.ejecutar("INSERT INTO cola (pos, media_id, uri, pos_original, playlist) VALUES (0, 1, NULL, 0, 'Mi lista')")
        guardar(fila(1), propia("content://x/a.ape", "a.ape"))
        tablas.ponerLetra(1, FuenteLetra.INCRUSTADA, LetraGuardada(1, false, "0\thola"), null)
        tablas.ponerEstado(mapOf("completa" to "1"))
        val mias = setOf("archivos", "etiquetas", "letras", "analisis", "estado", "desaparecidos", "mudanzas")
        fun ajenas() = base.consultar("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name").map { it[0] as String }
            .filter { it !in mias && !it.startsWith("sqlite_") }.associateWith { base.consultar("SELECT * FROM $it") }
        val antes = ajenas()
        val ids = tablas.archivos().map { it.id }
        assertTrue(antes.values.count { it.isNotEmpty() } >= 4)

        tablas.vaciar()
        assertTrue(tablas.archivos().isEmpty() && tablas.letras().isEmpty())
        assertNull(tablas.estado("completa"))
        assertEquals(antes, ajenas())
        // Vueltos a leer, los mismos archivos tienen los mismos ids: todo sigue apuntando a su canción
        guardar(fila(1), propia("content://x/a.ape", "a.ape"))
        assertEquals(ids, tablas.archivos().map { it.id })
    }

    // ----- Lo que se ve -----

    @Test
    fun arma_la_biblioteca_como_antes() {
        val filas = listOf(
            fila(1, "beta"), fila(2, "Alfa"), fila(3, "tono", musica = false), fila(4, "oculta").copy(presente = false),
            fila(5, "nota", ruta = "/storage/emulated/0/recordings/nota.m4a"),
            fila(6, "capitulo", ruta = "/storage/emulated/0/Audiobooks/capitulo.mp3"),
            propia("content://x/Cosa.ape", "Cosa.ape"),
            // El mismo archivo que ya tiene Android
            propia("content://x/beta.flac", "beta.flac", tamano = 100)
        )
        val a = AjustesDeLectura(arboles = listOf("primary:Hi"))
        val (musica, libros) = armarBiblioteca(filas, a, ::aCancion)
        assertEquals(listOf("Alfa", "beta", "Cosa"), musica.map { it.titulo })
        assertEquals(listOf("capitulo"), libros.map { it.titulo })
        fun titulos(x: AjustesDeLectura) = armarBiblioteca(filas, x, ::aCancion).first.map { it.titulo }
        assertEquals(listOf("Alfa", "beta", "Cosa", "nota"), titulos(a.copy(omitirGrabaciones = false)))
        assertEquals("carpeta quitada", listOf("Alfa", "beta"), titulos(AjustesDeLectura()))
        assertEquals("solo estas carpetas", listOf("Cosa"), titulos(a.copy(soloEstas = true)))
        assertEquals("marcada a mano", listOf("Alfa", "Cosa"), titulos(a.copy(marcados = setOf(1))))
    }

    @Test
    fun formato_por_extension_y_codec() {
        val casos = mapOf(
            ("flac" to "flac") to "FLAC", ("m4a" to "alac") to "ALAC", ("m4a" to "aac") to "AAC", ("ogg" to "opus") to "Opus", ("ogg" to "vorbis") to "OGG",
            ("mp3" to "mp3") to "MP3", ("wav" to "pcm_s16le") to "WAV", ("aiff" to "pcm_s16be") to "AIFF", ("wv" to "WavPack") to "WavPack",
            ("dsf" to "DSD") to "DSD", ("ape" to "Monkey's Audio") to "APE", ("mka" to "flac") to "FLAC", ("xyz" to null) to "XYZ"
        )
        casos.forEach { (k, v) -> assertEquals("$k", v, formatoDeArchivo(k.first, k.second)) }
    }

    // ----- Al abrir: la vista guardada -----

    @Test
    fun la_vista_da_lo_mismo_que_volver_a_decidir_y_deja_de_valer_si_algo_cambia() {
        val filas = listOf(
            fila(1, "beta"), fila(2, "Alfa"), fila(3, "tono", musica = false), fila(4, "oculta").copy(presente = false),
            fila(6, "capitulo", ruta = "/storage/emulated/0/Audiobooks/capitulo.mp3"), propia("content://x/Cosa.ape", "Cosa.ape"), fila(7, "sin disco").copy(disco = 0)
        )
        guardar(*filas.toTypedArray())
        tablas.guardarLecturas(listOf(LecturaArchivo(fila(7, "sin disco"), EtiquetasArchivo(disco = 3, tipoLanzamiento = "ep", medio = "CD"), null)), 1)
        val a = AjustesDeLectura(arboles = listOf("primary:Hi"))
        val (musica, libros) = armarBiblioteca(tablas.archivos(), a, ::aCancion)
        assertNull("aún no se guardó", tablas.vista(a.firma()))
        tablas.ponerVista(a.firma(), musica.map { it.id }, libros.map { it.id })

        val vista = tablas.vista(a.firma())!!
        assertEquals(musica.map { it.id }, vista.filter { !it.libro }.map { it.id })
        assertEquals(libros.map { it.id }, vista.filter { it.libro }.map { it.id })
        val porId = tablas.archivos().associateBy { it.id }
        for (v in vista) porId.getValue(v.id).let { f ->
            assertEquals(listOf(f.uri, f.titulo, f.artista, f.album, f.artistaAlbum, f.albumId, f.pista, f.duracionMs, f.agregado),
                listOf(v.uri, v.titulo, v.artista, v.album, v.artistaAlbum, v.albumId, v.pista, v.duracionMs, v.agregado))
        }
        // El disco de Android y, si no lo sabe, el que leyó Core
        assertEquals(mapOf(1L to 2, 7L to 3), vista.filter { it.id in setOf(1L, 7L) }.associate { it.id to it.disco })
        assertEquals("ep" to "CD", vista.single { it.id == 7L }.let { it.tipoLanzamiento to it.medio })

        assertNull("otros ajustes", tablas.vista(a.copy(soloEstas = true).firma()))
        assertNull("una marca a mano", tablas.vista(a.copy(marcados = setOf(1)).firma()))
        // Cualquier cambio en los archivos la invalida, aunque la app se cierre antes de guardar otra
        guardar(fila(8, "nueva"))
        assertNull(tablas.vista(a.firma()))
        tablas.ponerVista(a.firma(), listOf(1), emptyList())
        tablas.vaciar()
        assertNull(tablas.vista(a.firma()))
    }

    // Las expresiones se compilan una vez y las carpetas repetidas se recuerdan: el resultado es el de siempre
    @Test
    fun las_reglas_de_audiolibro_dan_lo_mismo_que_antes() {
        fun singular(p: String) = when {
            p.endsWith("bucher") -> p.dropLast(2)
            p.endsWith("buecher") -> p.dropLast(7) + "buch"
            p.endsWith("ones") && p.length > 5 -> p.dropLast(2)
            p.endsWith("s") && p.length > 3 -> p.dropLast(1)
            else -> p
        }
        fun antes(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
            .split(Regex("[\\s_\\-.]+")).filter { it.isNotEmpty() }.joinToString(" ") { singular(it) }
        val azar = kotlin.random.Random(27)
        val trozos = listOf("Audio", "libros", "Hörbücher", " ", "_", "-", ".", "Grabación", "es", "ñ", "É", "日本", "Libros", "Records", "s")
        repeat(2_000) {
            val t = (0..azar.nextInt(6)).joinToString("") { trozos[azar.nextInt(trozos.size)] }
            assertEquals(t, antes(t), ReglasAudiolibro.clave(t))
        }
    }

    @Test
    fun la_firma_de_las_letras_solo_cambia_si_cambia_alguna() {
        guardar(fila(1), fila(2))
        val letra = LetraGuardada(1, false, "0\thola")
        val vacia = tablas.firmaDeLetras()
        fun leer(l: LetraGuardada?) = tablas.guardarLecturas(listOf(LecturaArchivo(fila(1), EtiquetasArchivo(), l)), 1)
        leer(null)
        assertEquals("sin letra no hay nada que rehacer", vacia, tablas.firmaDeLetras())
        leer(letra)
        val una = tablas.firmaDeLetras()
        assertTrue(una != vacia)
        leer(letra)
        assertEquals("la misma letra otra vez", una, tablas.firmaDeLetras())
        guardar(fila(3))
        assertEquals("una canción nueva", una, tablas.firmaDeLetras())
        tablas.aplicar(CambiosBiblioteca(borrar = setOf(1)))
        assertTrue(tablas.firmaDeLetras() != una)
    }
}
