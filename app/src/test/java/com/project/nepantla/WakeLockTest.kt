package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Bloque 0.13.0 #1.2: el wake lock solo mientras suena y nunca tras liberar
class WakeLockTest {
    @Test
    fun suena_con_sesion_lo_retiene() = assertTrue(debeRetenerWakeLock(playWhenReady = true, sesionPropia = 5, arrancando = false, liberado = false))

    @Test
    fun arrancando_la_sesion_lo_retiene() = assertTrue(debeRetenerWakeLock(true, -1, arrancando = true, liberado = false))

    @Test
    fun en_pausa_lo_suelta() {
        assertFalse(debeRetenerWakeLock(playWhenReady = false, sesionPropia = 5, arrancando = false, liberado = false))
        assertFalse(debeRetenerWakeLock(playWhenReady = false, sesionPropia = -1, arrancando = true, liberado = false))
    }

    @Test
    fun sin_sesion_ni_arranque_lo_suelta_aunque_play_siga_puesto() {
        // Error fatal del motor o cola detenida: play queda en true pero nada suena
        assertFalse(debeRetenerWakeLock(playWhenReady = true, sesionPropia = -1, arrancando = false, liberado = false))
    }

    @Test
    fun liberado_nunca_lo_retiene() = assertFalse(debeRetenerWakeLock(true, 5, true, liberado = true))

    @Test
    fun el_limite_es_mayor_que_el_intervalo_de_renovacion() {
        assertTrue(WAKE_LOCK_LIMITE_MS > WAKE_LOCK_RENOVAR_MS)
        assertEquals(10 * 60_000L, WAKE_LOCK_LIMITE_MS)
    }
}
