package com.project.nepantla

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.16.0 #2 y #2c: precedencia de EQ de playlist, canción, álbum y global, guardada en SQLite
class PrecedenciaEqTest {
    // Perfiles: 1 global, 2 playlist, 3 canción, 4 álbum
    private val todo = AsignacionesEq(global = 1, playlist = 2, cancion = 3, album = 4)
    private val desdeLaPlaylist = ContextoEq(mediaId = 10, album = "nombre:álbum|artista", playlist = "Rock")
    private val desdeLaBiblioteca = ContextoEq(mediaId = 10, album = "nombre:álbum|artista")
    private fun ef(c: ContextoEq, a: AsignacionesEq = todo) = perfilEfectivo(c, a)

    // ----- Cada nivel -----

    @Test
    fun nivel_1_la_playlist_de_origen_con_eq_gana_a_todo() =
        assertEquals(EqEfectivo(FuenteEq.PLAYLIST, 2), ef(desdeLaPlaylist))

    @Test
    fun nivel_2_la_cancion() {
        assertEquals(EqEfectivo(FuenteEq.CANCION, 3), ef(desdeLaBiblioteca))
        // Viene de una playlist SIN EQ: no se salta nada, manda la canción
        assertEquals(EqEfectivo(FuenteEq.CANCION, 3), ef(desdeLaPlaylist, todo.copy(playlist = null)))
    }

    @Test
    fun nivel_3_el_album() {
        assertEquals(EqEfectivo(FuenteEq.ALBUM, 4), ef(desdeLaBiblioteca, todo.copy(cancion = null)))
        assertEquals(EqEfectivo(FuenteEq.ALBUM, 4), ef(desdeLaPlaylist, todo.copy(playlist = null, cancion = null)))
    }

    @Test
    fun nivel_4_el_global() {
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, 1), ef(desdeLaBiblioteca, AsignacionesEq(global = 1)))
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, 1), ef(desdeLaPlaylist, AsignacionesEq(global = 1)))
    }

    @Test
    fun nivel_5_ninguno() {
        assertEquals(EqEfectivo(FuenteEq.NINGUNO, null), ef(desdeLaPlaylist, AsignacionesEq()))
        assertEquals(EqEfectivo(FuenteEq.NINGUNO, null), ef(ContextoEq(null), AsignacionesEq()))
    }

    @Test
    fun el_dispositivo_va_en_lugar_del_global_y_debajo_de_lo_demas() {
        val a = AsignacionesEq(global = 1, dispositivo = 5)
        val enAudifonos = desdeLaBiblioteca.copy(dispositivo = "8|audífonos")
        assertEquals(EqEfectivo(FuenteEq.DISPOSITIVO, 5), ef(enAudifonos, a))
        assertEquals("sin saber por dónde suena, el global", EqEfectivo(FuenteEq.GLOBAL, 1), ef(desdeLaBiblioteca, a))
        assertEquals("si se borró el perfil, el global", EqEfectivo(FuenteEq.GLOBAL, 1), perfilEfectivo(enAudifonos, a) { it != 5L })
        for (b in listOf(a.copy(album = 4), a.copy(cancion = 3))) assertTrue(ef(enAudifonos, b).fuente in setOf(FuenteEq.ALBUM, FuenteEq.CANCION))
        assertEquals(FuenteEq.PLAYLIST, ef(desdeLaPlaylist.copy(dispositivo = "8|audífonos"), a.copy(playlist = 2)).fuente)
    }

    // ----- Todas las combinaciones: 16 asignaciones × 3 orígenes -----

    @Test
    fun cada_combinacion_sigue_el_orden() {
        val contextos = mapOf(
            "playlist con su clave" to desdeLaPlaylist,
            "biblioteca" to desdeLaBiblioteca,
            "otra playlist" to desdeLaPlaylist.copy(playlist = "Jazz")
        )
        for (mascara in 0 until 16) {
            val a = AsignacionesEq(
                global = 1L.takeIf { mascara and 1 != 0 }, playlist = 2L.takeIf { mascara and 2 != 0 },
                cancion = 3L.takeIf { mascara and 4 != 0 }, album = 4L.takeIf { mascara and 8 != 0 }
            )
            for ((nombre, c) in contextos) {
                // La lista numerada de la regla, tal cual. (La asignación de playlist es la de
                // la playlist del contexto: con «otra playlist» se leería la de «Jazz», que aquí
                // se representa con la misma `a.playlist`.)
                val esperado = when {
                    c.playlist != null && a.playlist != null -> EqEfectivo(FuenteEq.PLAYLIST, 2)
                    a.cancion != null -> EqEfectivo(FuenteEq.CANCION, 3)
                    a.album != null -> EqEfectivo(FuenteEq.ALBUM, 4)
                    a.global != null -> EqEfectivo(FuenteEq.GLOBAL, 1)
                    else -> EqEfectivo(FuenteEq.NINGUNO, null)
                }
                assertEquals("$nombre, máscara $mascara", esperado, ef(c, a))
            }
        }
    }

    // ----- El origen solo importa para la playlist -----

    @Test
    fun album_y_artista_no_son_un_origen_especial() {
        // Biblioteca, álbum, artista o búsqueda: el mismo contexto (sin playlist)
        val desdeElAlbum = ContextoEq(10, "nombre:álbum|artista")
        assertEquals(ef(desdeLaBiblioteca), ef(desdeElAlbum))
        assertEquals(EqEfectivo(FuenteEq.CANCION, 3), ef(desdeElAlbum))
    }

    @Test
    fun el_eq_de_playlist_deja_de_aplicar_fuera_de_ella() {
        // Misma canción, ya no viene de la playlist: canción, álbum o global
        assertEquals(EqEfectivo(FuenteEq.CANCION, 3), ef(desdeLaPlaylist.copy(playlist = null)))
        assertEquals(EqEfectivo(FuenteEq.ALBUM, 4), ef(desdeLaPlaylist.copy(playlist = null), todo.copy(cancion = null)))
    }

    @Test
    fun mezclar_se_evalua_por_cancion() {
        // Una cola mezclada: canciones de la playlist «Rock» (con EQ), una agregada desde la
        // búsqueda, otra de un álbum con EQ y otra sin nada propio
        val asignadas = mapOf(
            "Rock" to 2L,
            "cancion:30" to 3L,
            "album:nombre:con eq|x" to 4L
        )
        fun asignaciones(c: ContextoEq) = AsignacionesEq(
            global = 1,
            playlist = c.playlist?.let { asignadas[it] },
            cancion = c.mediaId?.let { asignadas["cancion:$it"] },
            album = c.album?.let { asignadas["album:$it"] }
        )
        val cola = listOf(
            ContextoEq(10, "nombre:con eq|x", "Rock"),   // de la playlist: playlist (aunque el álbum tenga EQ)
            ContextoEq(30, "nombre:otro|y"),             // desde la búsqueda: su EQ de canción
            ContextoEq(11, "nombre:otro|y", "Rock"),     // de la playlist
            ContextoEq(40, "nombre:con eq|x"),           // desde la biblioteca: el del álbum
            ContextoEq(50, "nombre:otro|y")              // nada propio: el global
        )
        val esperado = listOf(FuenteEq.PLAYLIST, FuenteEq.CANCION, FuenteEq.PLAYLIST, FuenteEq.ALBUM, FuenteEq.GLOBAL)
        // En cualquier orden (mezclar no cambia el resultado de cada canción)
        for (orden in listOf(listOf(0, 1, 2, 3, 4), listOf(3, 0, 4, 2, 1), listOf(4, 3, 2, 1, 0))) {
            for (i in orden) assertEquals("canción $i", esperado[i], perfilEfectivo(cola[i], asignaciones(cola[i])).fuente)
        }
    }

    @Test
    fun un_perfil_que_ya_no_existe_se_salta() {
        val existe = { id: Long -> id != 2L && id != 3L }
        assertEquals(EqEfectivo(FuenteEq.ALBUM, 4), perfilEfectivo(desdeLaPlaylist, todo, existe))
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, 1), perfilEfectivo(desdeLaPlaylist, todo) { it == 1L })
    }

    @Test
    fun la_clave_del_album_es_la_identidad_por_nombre() {
        // Nunca «id:<ALBUM_ID>» (de MediaStore, no se guarda): el nombre y el artista del álbum,
        // igual que la identidad de respaldo de IdentidadAlbum.kt
        assertEquals("nombre:álbum|artista del álbum", claveAlbumEq("Álbum", "Artista del álbum", "Artista"))
        assertEquals("nombre:álbum|artista", claveAlbumEq(" Álbum ", null, "ARTISTA"))
        assertEquals("nombre:álbum|artista", claveAlbumEq("Álbum", " ", "Artista"))
        assertEquals(identidadAlbum(0L, "Álbum", "Artista del álbum", "Artista"), claveAlbumEq("Álbum", "Artista del álbum", "Artista"))
        assertFalse(claveAlbumEq("Álbum", null, "A").startsWith("id:"))
    }

    // ----- Guardado en SQLite (el SQL real, por JDBC) -----
    private val base = BaseSqlPrueba()
    private val perfiles = PerfilesEq(base)
    private val asig = AsignacionesEqSql(base)
    private fun nuevo(nombre: String) = perfiles.crear(nombre, PerfilEq()).valor!!.id

    @After fun cerrar() = base.close()

    @Test
    fun cada_nivel_desde_la_base() {
        val g = nuevo("Global"); val p = nuevo("Playlist"); val c = nuevo("Canción"); val a = nuevo("Álbum")
        assertEquals(FuenteEq.NINGUNO, asig.efectivo(desdeLaPlaylist).fuente)
        assertTrue(asig.fijarGlobal(g).ok)
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, g), asig.efectivo(desdeLaPlaylist))
        assertTrue(asig.fijarAlbum("nombre:álbum|artista", a).ok)
        assertEquals(EqEfectivo(FuenteEq.ALBUM, a), asig.efectivo(desdeLaPlaylist))
        assertTrue(asig.fijarCancion(10, c).ok)
        assertEquals(EqEfectivo(FuenteEq.CANCION, c), asig.efectivo(desdeLaPlaylist), "playlist sin EQ: canción")
        assertTrue(asig.fijarPlaylist("Rock", p).ok)
        assertEquals(EqEfectivo(FuenteEq.PLAYLIST, p), asig.efectivo(desdeLaPlaylist))
        assertEquals(EqEfectivo(FuenteEq.CANCION, c), asig.efectivo(desdeLaBiblioteca))
        assertEquals(EqEfectivo(FuenteEq.CANCION, c), asig.efectivo(desdeLaPlaylist.copy(playlist = "Jazz")))
        // Otra canción del mismo álbum
        assertEquals(EqEfectivo(FuenteEq.ALBUM, a), asig.efectivo(desdeLaBiblioteca.copy(mediaId = 11)))
        // Quitar de arriba hacia abajo
        asig.fijarPlaylist("Rock", null)
        asig.fijarCancion(10, null)
        assertEquals(EqEfectivo(FuenteEq.ALBUM, a), asig.efectivo(desdeLaPlaylist))
        asig.fijarAlbum("nombre:álbum|artista", null)
        assertNull(asig.deAlbum("nombre:álbum|artista"))
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, g), asig.efectivo(desdeLaPlaylist))
        asig.fijarGlobal(null)
        assertEquals(FuenteEq.NINGUNO, asig.efectivo(desdeLaPlaylist).fuente)
    }

    private fun assertEquals(esperado: Any?, real: Any?, mensaje: String) = org.junit.Assert.assertEquals(mensaje, esperado, real)

    @Test
    fun no_se_asigna_un_perfil_que_no_existe() {
        for (r in listOf(asig.fijarGlobal(99), asig.fijarPlaylist("Rock", 99), asig.fijarCancion(10, 99), asig.fijarAlbum("a", 99))) {
            assertEquals("PERFIL_INEXISTENTE", r.errores.single().codigo)
        }
        assertNull(asig.global())
        assertNull(asig.deAlbum("a"))
    }

    @Test
    fun borrar_el_perfil_quita_sus_asignaciones() {
        val g = nuevo("Global")
        val x = nuevo("X")
        asig.fijarGlobal(g)
        asig.fijarPlaylist("Rock", x)
        asig.fijarCancion(10, x)
        asig.fijarAlbum("nombre:álbum|artista", x)
        assertEquals(UsosEq(false, listOf("Rock"), listOf(10L), listOf("nombre:álbum|artista")), asig.usosDe(x))
        assertTrue(perfiles.borrar(x))
        assertFalse(asig.usosDe(x).enUso)
        assertEquals(EqEfectivo(FuenteEq.GLOBAL, g), asig.efectivo(desdeLaPlaylist))
        perfiles.borrar(g)
        assertEquals(FuenteEq.NINGUNO, asig.efectivo(desdeLaPlaylist).fuente)
    }

    @Test
    fun la_playlist_renombrada_conserva_su_eq_y_la_borrada_lo_pierde() {
        val p = nuevo("P")
        asig.fijarPlaylist("Rock", p)
        asig.renombrarPlaylist("Rock", "Rock clásico")
        assertNull(asig.dePlaylist("Rock"))
        assertEquals(p, asig.dePlaylist("Rock clásico"))
        asig.borrarPlaylist("Rock clásico")
        assertNull(asig.dePlaylist("Rock clásico"))
    }

    @Test
    fun cambiar_la_asignacion_reemplaza_y_persiste() {
        val a = nuevo("A")
        val b = nuevo("B")
        asig.fijarAlbum("x", a)
        asig.fijarAlbum("x", b)
        assertEquals(b, asig.deAlbum("x"))
        assertEquals(b, AsignacionesEqSql(base).deAlbum("x"))
        assertFalse(asig.usosDe(a).enUso)
    }

    @Test
    fun migra_del_esquema_2_al_3_sin_perder_nada() {
        BaseSqlPrueba().use { vieja ->
            // Una base como la dejó 0.16.0 #2 (esquema 2: sin eq_album)
            vieja.ejecutar("CREATE TABLE perfiles_eq (id INTEGER PRIMARY KEY AUTOINCREMENT, nombre TEXT NOT NULL, nombre_clave TEXT NOT NULL UNIQUE, perfil TEXT NOT NULL, creado INTEGER NOT NULL, modificado INTEGER NOT NULL)")
            vieja.ejecutar("CREATE TABLE eq_global (id INTEGER PRIMARY KEY CHECK (id = 1), perfil_id INTEGER NOT NULL)")
            vieja.ejecutar("CREATE TABLE eq_playlist (playlist TEXT PRIMARY KEY, perfil_id INTEGER NOT NULL)")
            vieja.ejecutar("CREATE TABLE eq_cancion (media_id INTEGER PRIMARY KEY, perfil_id INTEGER NOT NULL)")
            vieja.ejecutar("INSERT INTO perfiles_eq (nombre, nombre_clave, perfil, creado, modificado) VALUES ('G', 'g', ?, 1, 1)", PerfilEq().aJson())
            vieja.ejecutar("INSERT INTO eq_global (id, perfil_id) VALUES (1, 1)")
            vieja.ejecutar("INSERT INTO eq_playlist (playlist, perfil_id) VALUES ('Rock', 1)")
            vieja.ejecutar("INSERT INTO eq_cancion (media_id, perfil_id) VALUES (10, 1)")
            assertTrue(vieja.consultar("SELECT name FROM sqlite_master WHERE name = 'eq_album'").isEmpty())
            EsquemaEq.migrar(vieja, anterior = 2)
            assertFalse(vieja.consultar("SELECT name FROM sqlite_master WHERE name = 'eq_album'").isEmpty())
            val a = AsignacionesEqSql(vieja)
            assertEquals(1L, a.global())
            assertEquals(1L, a.dePlaylist("Rock"))
            assertEquals(1L, a.deCancion(10))
            assertEquals("G", PerfilesEq(vieja).obtener(1)!!.nombre)
            assertTrue(a.fijarAlbum("nombre:álbum|artista", 1).ok)
            // Migrar otra vez no rompe nada
            EsquemaEq.migrar(vieja, anterior = 2)
            assertEquals(1L, a.deAlbum("nombre:álbum|artista"))
            assertEquals(4, EsquemaEq.VERSION) // #4D: 4 agrega eq_migraciones (EqPorPistaTest)
        }
    }
}
