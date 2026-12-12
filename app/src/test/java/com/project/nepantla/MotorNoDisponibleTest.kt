package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Bloque 0.13.0 #1.3: el aviso «motor no disponible» solo existe sin respaldo con ExoPlayer
class MotorNoDisponibleTest {
    @Test
    fun hoy_el_respaldo_sigue_activo() = assertTrue(RESPALDO_EXOPLAYER)

    @Test
    fun con_respaldo_nunca_se_avisa() {
        assertFalse(faltaMotorSinRespaldo(respaldoExoPlayer = true, motorCargado = false))
        assertFalse(faltaMotorSinRespaldo(respaldoExoPlayer = true, motorCargado = true))
    }

    @Test
    fun sin_respaldo_solo_se_avisa_si_el_motor_no_cargo() {
        assertTrue(faltaMotorSinRespaldo(respaldoExoPlayer = false, motorCargado = false))
        assertFalse(faltaMotorSinRespaldo(respaldoExoPlayer = false, motorCargado = true))
    }

    @Test
    fun con_respaldo_y_sin_motor_suena_exoplayer_como_siempre() {
        assertEquals(MotorReproduccion.EXOPLAYER, motorEfectivoDe(MotorReproduccion.NEPANTLA, motorCargado = false, respaldoExoPlayer = true))
        assertEquals(MotorReproduccion.NEPANTLA, motorEfectivoDe(MotorReproduccion.NEPANTLA, motorCargado = true, respaldoExoPlayer = true))
        assertEquals(MotorReproduccion.EXOPLAYER, motorEfectivoDe(MotorReproduccion.EXOPLAYER, motorCargado = true, respaldoExoPlayer = true))
    }

    @Test
    fun sin_respaldo_y_sin_motor_el_servicio_conserva_a_core_como_player() {
        assertEquals(MotorReproduccion.NEPANTLA, motorEfectivoDe(MotorReproduccion.NEPANTLA, motorCargado = false, respaldoExoPlayer = false))
    }
}
