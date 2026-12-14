package com.project.nepantla

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Bloque 0.13.0: Nepantla Core es el único motor. Sin la librería nativa se avisa «motor no
// disponible» (ya no hay respaldo con ExoPlayer)
class MotorNoDisponibleTest {
    @Test
    fun sin_libreria_se_avisa() = assertTrue(faltaMotor(motorCargado = false))

    @Test
    fun con_libreria_no_hay_aviso() = assertFalse(faltaMotor(motorCargado = true))
}
