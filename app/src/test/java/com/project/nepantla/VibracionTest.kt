package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Vibrar con la música
class VibracionTest {
    @Test
    fun `solo vibra encendida, con vibrador y mientras suena algo`() {
        assertTrue(debeVibrar(encendida = true, puede = true, musica = true, radio = false))
        assertTrue(debeVibrar(encendida = true, puede = true, musica = false, radio = true))
        assertFalse(debeVibrar(encendida = false, puede = true, musica = true, radio = true))
        assertFalse(debeVibrar(encendida = true, puede = false, musica = true, radio = true))
        // En pausa
        assertFalse(debeVibrar(encendida = true, puede = true, musica = false, radio = false))
    }

    // createOneShot lanza una excepción fuera de 1..255 o sin duración
    @Test
    fun `con control de intensidad la fuerza se nota y siempre es valida`() {
        val pulsos = (-5..200).map { pulsoPara(it, conIntensidad = true)!! }
        assertTrue(pulsos.all { it.amplitud in 1..255 && it.ms in 1..60 })
        assertEquals(255, pulsoPara(100, true)!!.amplitud)
        assertTrue(pulsoPara(20, true)!!.amplitud < pulsoPara(80, true)!!.amplitud)
    }

    @Test
    fun `sin control de intensidad solo los golpes marcados, y mas largos los fuertes`() {
        assertNull(pulsoPara(10, conIntensidad = false))
        assertEquals(-1, pulsoPara(50, false)!!.amplitud)
        assertTrue(pulsoPara(40, false)!!.ms < pulsoPara(100, false)!!.ms)
    }

    // Core deja 120 ms entre golpes: el pulso cabe y el teléfono descansa
    @Test
    fun `un pulso termina antes del siguiente golpe`() =
        listOf(true, false).forEach { assertTrue(pulsoPara(100, it)!!.ms <= 60) }
}
