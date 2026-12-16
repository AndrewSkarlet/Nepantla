package com.project.nepantla

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.15.0 #1: transición de estados IDLE / BUFFERING / READY / ENDED que ve Media3
class EstadoBufferingTest {
    private fun estado(
        hayCola: Boolean = true, terminado: Boolean = false, preparado: Boolean = true,
        arrancando: Boolean = false, motor: String? = null, busqueda: Boolean = false
    ) = estadoReproduccion(hayCola, terminado, preparado, arrancando, motor, busqueda)

    @Test
    fun sin_cola_o_sin_preparar_es_idle() {
        assertEquals(Player.STATE_IDLE, estado(hayCola = false))
        assertEquals(Player.STATE_IDLE, estado(preparado = false))
        // Aunque algo cargue, sin preparar o sin cola manda IDLE
        assertEquals(Player.STATE_IDLE, estado(preparado = false, arrancando = true))
        assertEquals(Player.STATE_IDLE, estado(hayCola = false, motor = "LLENANDO_BUFER"))
    }

    @Test
    fun terminado_es_ended_aunque_quede_estado_de_carga() {
        assertEquals(Player.STATE_ENDED, estado(terminado = true))
        assertEquals(Player.STATE_ENDED, estado(terminado = true, motor = "LLENANDO_BUFER", busqueda = true))
    }

    @Test
    fun empezar_cancion_buffering_mientras_se_abre_la_sesion() =
        assertEquals(Player.STATE_BUFFERING, estado(arrancando = true))

    @Test
    fun llenando_bufer_es_buffering() =
        assertEquals(Player.STATE_BUFFERING, estado(motor = "LLENANDO_BUFER"))

    @Test
    fun toda_la_fase_de_carga_del_motor_es_buffering() {
        for (m in listOf("INICIALIZANDO", "LEYENDO", "DECODIFICANDO", "PROCESANDO", "LLENANDO_BUFER", "INICIANDO_SALIDA"))
            assertEquals(m, Player.STATE_BUFFERING, estado(motor = m))
    }

    @Test
    fun sonando_o_en_pausa_es_ready() {
        assertEquals(Player.STATE_READY, estado(motor = "REPRODUCIENDO"))
        assertEquals(Player.STATE_READY, estado(motor = "EN_PAUSA"))
    }

    @Test
    fun fin_y_errores_del_motor_no_son_buffering() {
        for (m in listOf("VACIANDO", "COMPLETADO", "DETENIENDO", "DETENIDO", "ERROR_RECUPERABLE", "ERROR_FATAL"))
            assertEquals(m, Player.STATE_READY, estado(motor = m))
    }

    @Test
    fun cola_restaurada_sin_sesion_sigue_ready() =
        assertEquals(Player.STATE_READY, estado(motor = null))

    @Test
    fun seek_con_sesion_viva_es_buffering_hasta_que_el_motor_confirma() {
        // El motor sigue en REPRODUCIENDO durante el seek: lo delata la búsqueda pendiente
        assertEquals(Player.STATE_BUFFERING, estado(motor = "REPRODUCIENDO", busqueda = true))
        assertEquals(Player.STATE_BUFFERING, estado(motor = "EN_PAUSA", busqueda = true))
        assertEquals(Player.STATE_READY, estado(motor = "REPRODUCIENDO", busqueda = false))
    }

    @Test
    fun secuencia_completa_empezar_buscar_saltar() {
        val pasos = listOf(
            // pedir canción → sesión abriéndose
            estado(arrancando = true) to Player.STATE_BUFFERING,
            // sesión abierta, antes del primer sondeo
            estado(motor = "INICIALIZANDO") to Player.STATE_BUFFERING,
            estado(motor = "LLENANDO_BUFER") to Player.STATE_BUFFERING,
            estado(motor = "REPRODUCIENDO") to Player.STATE_READY,
            // seek
            estado(motor = "REPRODUCIENDO", busqueda = true) to Player.STATE_BUFFERING,
            estado(motor = "REPRODUCIENDO") to Player.STATE_READY,
            // saltar a otra canción: la sesión se cierra y se pide otra
            estado(arrancando = true, motor = null) to Player.STATE_BUFFERING,
            estado(motor = "REPRODUCIENDO") to Player.STATE_READY,
            // fin de la cola
            estado(terminado = true) to Player.STATE_ENDED,
        )
        pasos.forEachIndexed { i, (obtenido, esperado) -> assertEquals("paso $i", esperado, obtenido) }
    }

    @Test
    fun el_boton_muestra_pausa_mientras_carga_si_se_pidio_reproducir() {
        assertTrue(sonandoOCargando(isPlaying = false, playWhenReady = true, playbackState = Player.STATE_BUFFERING))
        assertTrue(sonandoOCargando(isPlaying = true, playWhenReady = true, playbackState = Player.STATE_READY))
        assertFalse(sonandoOCargando(isPlaying = false, playWhenReady = false, playbackState = Player.STATE_BUFFERING))
        assertFalse(sonandoOCargando(isPlaying = false, playWhenReady = true, playbackState = Player.STATE_ENDED))
        assertFalse(sonandoOCargando(isPlaying = false, playWhenReady = false, playbackState = Player.STATE_READY))
    }
}
