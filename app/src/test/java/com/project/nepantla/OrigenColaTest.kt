package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.16.0 #4A: la playlist de origen de cada canción de la cola, y su persistencia
class OrigenColaTest {
    private val estado = EstadoCola(VERSION_COLA_GUARDADA, indice = 1, mediaIdActual = 20, posicionMs = 1234, repeticion = 2, aleatorio = true)

    // ----- SQLite real (JDBC) -----

    @Test
    fun una_base_de_otra_version_se_hace_de_nuevo() {
        BaseSqlPrueba().use { b ->
            b.ejecutar("CREATE TABLE cola (pos INTEGER PRIMARY KEY, media_id INTEGER NOT NULL)")
            b.ejecutar("CREATE TABLE sobra (id INTEGER PRIMARY KEY AUTOINCREMENT)") // AUTOINCREMENT crea sqlite_sequence, que no se puede borrar
            b.ejecutar("INSERT INTO cola VALUES (0, 10)")
            desdeCero(b, TablasCola::crear)
            assertTrue(b.consultar("SELECT name FROM sqlite_master WHERE name = 'sobra'").isEmpty())
            val t = TablasCola(b)
            assertTrue(t.leer().first.isEmpty())
            val filas = listOf(FilaCola(10, null, null, "Rock"))
            t.escribir(filas, estado, firmaCola(filas), ahora = 1)
            assertEquals(filas, t.leer().first)
        }
    }

    @Test
    fun guarda_y_lee_la_playlist_de_cada_cancion() {
        BaseSqlPrueba().use { b ->
            TablasCola.crear(b)
            val t = TablasCola(b)
            val filas = listOf(FilaCola(10, null, null, "Rock"), FilaCola(20, null, null, null), FilaCola(30, null, null, "★ Favoritas"))
            t.escribir(filas, estado.copy(aleatorio = false), firmaCola(filas), ahora = 1)
            assertEquals(filas, t.leer().first)
            // Solo el estado: la cola se conserva
            t.escribir(null, estado.copy(indice = 2), firmaCola(filas), ahora = 2)
            assertEquals(filas, t.leer().first)
            assertEquals(2, t.leer().second!!.indice)
            t.escribirPosicion(5_000, ahora = 3)
            assertEquals(5_000L, t.leer().second!!.posicionMs)
        }
    }

    @Test
    fun la_firma_cambia_con_el_origen_y_no_sin_el() {
        val sin = listOf(FilaCola(10, null, null), FilaCola(20, null, 0))
        assertEquals(firmaCola(sin), firmaCola(sin.map { it.copy(playlist = null) }))
        val con = sin.map { it.copy(playlist = "Rock") }
        assertNotEquals(firmaCola(sin), firmaCola(con))
        assertNotEquals(firmaCola(con), firmaCola(sin.map { it.copy(playlist = "Jazz") }))
    }

    // ----- Las acciones llevan el origen -----

    private val registro = mutableListOf<String>()
    private val acciones = AccionesReproductor(
        reproducirDesde = { l, i, p -> registro += "reproducir ${l.size} $i $p" },
        mezclarDesde = { l, p -> registro += "mezclar ${l.size} $p" },
        alternar = {}, siguiente = {}, anterior = {}, buscar = {},
        reproducirSiguienteDesde = { l, p -> registro += "siguiente ${l.size} $p" },
        agregarAFilaDesde = { l, p -> registro += "fila ${l.size} $p" },
        cerrar = {}, alternarAleatorio = {}, cambiarRepeticion = {}, pausar = {}, saltarA = {},
        moverEnCola = { _, _ -> }
    )

    @Test
    fun desde_una_playlist_todo_lo_que_se_encola_lleva_su_clave() {
        val rock = acciones.desdePlaylist("Rock")
        rock.reproducir(emptyList(), 3)
        rock.mezclar(emptyList())
        rock.reproducirSiguiente(emptyList())
        rock.agregarAFila(emptyList())
        acciones.reproducir(emptyList(), 0)
        assertEquals(listOf("reproducir 0 3 Rock", "mezclar 0 Rock", "siguiente 0 Rock", "fila 0 Rock", "reproducir 0 0 null"), registro)
        assertEquals("Rock", rock.playlist)
        assertNull(acciones.playlist)
        assertSame("la misma clave no crea otra", rock, rock.desdePlaylist("Rock"))
        assertNull(rock.desdePlaylist(null).playlist)
    }
}
