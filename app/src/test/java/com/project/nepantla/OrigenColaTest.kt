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

    // ----- SQLite real (JDBC): migración de la cola guardada -----

    @Test
    fun migra_una_cola_v1_sin_perderla() {
        BaseSqlPrueba().use { b ->
            // Como la dejó 0.14.0 (versión 1 de nepantla_cola.db, sin `playlist`)
            b.ejecutar("CREATE TABLE cola (pos INTEGER PRIMARY KEY, media_id INTEGER NOT NULL, uri TEXT, pos_original INTEGER)")
            b.ejecutar("CREATE TABLE estado (id INTEGER PRIMARY KEY CHECK (id = 1), version INTEGER NOT NULL, indice INTEGER NOT NULL, media_id INTEGER, posicion_ms INTEGER NOT NULL, repeticion INTEGER NOT NULL, aleatorio INTEGER NOT NULL, firma INTEGER, guardado_ms INTEGER NOT NULL)")
            b.ejecutar("INSERT INTO cola VALUES (0, 10, NULL, 1), (1, 20, NULL, 0), (2, -5, 'content://propia/5', 2)")
            val viejas = listOf(FilaCola(10, null, 1), FilaCola(20, null, 0), FilaCola(-5, "content://propia/5", 2))
            b.ejecutar("INSERT INTO estado VALUES (1, 1, 1, 20, 1234, 2, 1, ?, 99)", firmaCola(viejas))
            TablasCola.migrar(b, anterior = 1)
            val (filas, e, firma) = TablasCola(b).leer()
            // Las colas viejas: sin playlist, igual que antes
            assertEquals(viejas, filas)
            assertTrue(filas.all { it.playlist == null })
            assertEquals(estado, e)
            // La firma de una cola sin origen no cambió: no se reescribe por la migración
            assertEquals(firmaCola(viejas), firma)
            assertEquals(firmaCola(filas), firma)
            // Y se restaura como siempre
            val plan = planRestauracion(filas, e) { true }!!
            assertEquals(1, plan.indice)
            // Migrar dos veces no rompe
            TablasCola.migrar(b, anterior = 1)
            assertEquals(viejas, TablasCola(b).leer().first)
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
            assertEquals(2, TablasCola.VERSION)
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
        moverEnCola = { _, _ -> }, fijarVelocidadTono = { _, _ -> }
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
