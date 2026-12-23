package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Interfaz 1.2.0 #17: Analizar mi música
class AnalizadorPantallaTest {
    private fun a(hechas: Int, total: Int = 10, corriendo: Boolean = false) = AvanceAnalisis(corriendo, hechas, total, 0)

    @Test
    fun enQueVa() {
        assertEquals(MomentoAnalisis.SIN_EMPEZAR, momentoDelAnalisis(null, activo = false, soloCargando = true))
        assertEquals(MomentoAnalisis.SIN_EMPEZAR, momentoDelAnalisis(a(0), activo = false, soloCargando = true))
        assertEquals(MomentoAnalisis.PAUSADO, momentoDelAnalisis(a(4), activo = false, soloCargando = false))
        assertEquals(MomentoAnalisis.ESPERANDO_CARGADOR, momentoDelAnalisis(a(4), activo = true, soloCargando = true))
        assertEquals(MomentoAnalisis.REVISANDO, momentoDelAnalisis(a(4), activo = true, soloCargando = false))
        assertEquals(MomentoAnalisis.REVISANDO, momentoDelAnalisis(a(4, corriendo = true), activo = true, soloCargando = true))
        assertEquals(MomentoAnalisis.TERMINADO, momentoDelAnalisis(a(10), activo = true, soloCargando = true))
        // Sin música no hay nada terminado
        assertEquals(MomentoAnalisis.SIN_EMPEZAR, momentoDelAnalisis(a(0, total = 0), activo = false, soloCargando = false))
    }

    @Test
    fun laTonalidadEnPalabras() {
        assertEquals("La menor", tonalidadEnPalabras(Tonalidad.deTexto("Am")!!))
        assertEquals("Fa sostenido mayor", tonalidadEnPalabras(Tonalidad.deTexto("F#")!!))
        assertEquals("Si bemol menor", tonalidadEnPalabras(Tonalidad.deTexto("Bbm")!!))
        assertEquals(24, Tonalidad.TODAS.map(::tonalidadEnPalabras).distinct().size)
    }

    @Test
    fun loDetectadoSeMuestraComoDudoso() {
        assertTrue("puede fallar" in origenEnPalabras(OrigenDato.DETECTADO))
        assertTrue(listOf(OrigenDato.MANO, OrigenDato.ETIQUETA).none { "fallar" in origenEnPalabras(it) })
    }

    @Test
    fun lasPlaylistsAvisanCuandoYaHayConQue() {
        assertTrue("está lista" in avisoDePlaylists(MomentoAnalisis.TERMINADO))
        assertTrue(MomentoAnalisis.entries.filter { it != MomentoAnalisis.TERMINADO }.all { "Al terminar" in avisoDePlaylists(it) })
    }
}
