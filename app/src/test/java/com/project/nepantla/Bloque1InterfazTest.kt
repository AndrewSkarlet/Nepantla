package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Bloque 1 (Interfaz 0.10.0): barra de tiempo y portada continua por álbum
class SincronizadorPosicionTest {

    @Test
    fun sin_busqueda_manda_lo_reportado() {
        val s = SincronizadorPosicion()
        assertEquals(1234L, s.posicionVisible(1234, ahora = 0))
    }

    @Test
    fun la_posicion_vieja_no_revierte_la_elegida() {
        val s = SincronizadorPosicion()
        s.buscar(60_000, ahora = 1_000)
        // El sondeo todavía trae la posición anterior: se sigue mostrando la elegida
        assertEquals(60_000L, s.posicionVisible(12_000, ahora = 1_100))
        assertEquals(60_000L, s.posicionVisible(12_250, ahora = 1_350))
        assertTrue(s.pendiente)
    }

    @Test
    fun cuando_el_motor_confirma_vuelve_a_mandar_el() {
        val s = SincronizadorPosicion()
        s.buscar(60_000, ahora = 0)
        assertEquals(60_120L, s.posicionVisible(60_120, ahora = 300))
        assertFalse(s.pendiente)
        // Ya confirmada: lo reportado manda aunque se aleje (la canción avanza)
        assertEquals(61_000L, s.posicionVisible(61_000, ahora = 1_300))
    }

    @Test
    fun en_pausa_conserva_la_posicion_hasta_que_llega() {
        val s = SincronizadorPosicion()
        s.buscar(30_000, ahora = 0)
        repeat(5) { i -> assertEquals(30_000L, s.posicionVisible(5_000, ahora = 250L * i)) }
        assertEquals(30_000L, s.posicionVisible(30_000, ahora = 1_500))
        assertFalse(s.pendiente)
    }

    @Test
    fun si_nunca_llega_se_rinde_tras_el_plazo() {
        val s = SincronizadorPosicion(plazoMs = 3_000)
        s.buscar(90_000, ahora = 0)
        assertEquals(90_000L, s.posicionVisible(10_000, ahora = 2_900))
        assertEquals(10_000L, s.posicionVisible(10_000, ahora = 3_100))
    }

    @Test
    fun busquedas_repetidas_gana_la_ultima() {
        val s = SincronizadorPosicion()
        s.buscar(10_000, ahora = 0)
        s.buscar(80_000, ahora = 50)
        assertEquals(80_000L, s.posicionVisible(10_000, ahora = 100))
    }

    @Test
    fun cambiar_de_cancion_olvida_la_busqueda() {
        val s = SincronizadorPosicion()
        s.buscar(80_000, ahora = 0)
        s.olvidar()
        assertEquals(0L, s.posicionVisible(0, ahora = 10))
    }
}

class IdentidadAlbumTest {

    @Test
    fun con_album_id_la_identidad_no_depende_del_nombre() {
        assertEquals(identidadAlbum(7, "Greatest Hits", null, "A"), identidadAlbum(7, "greatest hits (remaster)", null, "B"))
        assertNotEquals(identidadAlbum(7, "Greatest Hits", null, "A"), identidadAlbum(8, "Greatest Hits", null, "A"))
    }

    @Test
    fun sin_album_id_usa_nombre_y_artista_del_album() {
        val a = identidadAlbum(0, "Greatest Hits", "Queen", "Freddie")
        val b = identidadAlbum(-1, "greatest hits ", "QUEEN", "Brian")
        assertEquals(a, b)
        // Mismo nombre, otro artista: álbumes distintos
        assertNotEquals(a, identidadAlbum(0, "Greatest Hits", "ABBA", null))
    }

    @Test
    fun sin_artista_del_album_usa_el_de_la_pista() {
        assertEquals(identidadAlbum(0, "X", null, "Ana"), identidadAlbum(0, "X", "  ", "ana"))
        assertNotEquals(identidadAlbum(0, "X", null, "Ana"), identidadAlbum(0, "X", null, "Beto"))
    }

    @Test
    fun el_respaldo_nunca_choca_con_un_id() {
        assertNotEquals(identidadAlbum(5, null, null, null), identidadAlbum(0, "5", null, null))
    }
}

class PortadaContinuaTest {

    @Test
    fun mismo_album_conserva_la_portada_en_pantalla() {
        val d = PortadaContinua.decidir(idPortadaPrevio = 10, clavePrevia = "id:3", idNuevo = 11, claveNueva = "id:3")
        assertEquals(10L, d.idPortada)
        assertEquals("id:3", d.claveAlbum)
    }

    @Test
    fun otro_album_usa_la_portada_nueva() {
        val d = PortadaContinua.decidir(10, "id:3", 20, "id:4")
        assertEquals(20L, d.idPortada)
        assertEquals("id:4", d.claveAlbum)
    }

    @Test
    fun album_desconocido_no_conserva_nada() {
        assertEquals(11L, PortadaContinua.decidir(10, "id:3", 11, null).idPortada)
        assertEquals(11L, PortadaContinua.decidir(10, null, 11, null).idPortada)
    }

    @Test
    fun sin_cancion_no_hay_portada() {
        val d = PortadaContinua.decidir(10, "id:3", null, null)
        assertNull(d.idPortada)
        assertNull(d.claveAlbum)
    }

    @Test
    fun primera_cancion_toma_su_portada() {
        assertEquals(5L, PortadaContinua.decidir(null, null, 5, "id:1").idPortada)
    }
}
