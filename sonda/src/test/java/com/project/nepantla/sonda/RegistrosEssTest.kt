package com.project.nepantla.sonda

import com.project.nepantla.sonda.pruebas.RegistrosEss
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Registros reales del ES9218P del G8 (/sys/kernel/es9218_dac/registers), leídos según la hoja de datos. */
class RegistrosEssTest {
    private fun recurso(n: String) = javaClass.getResource("/dumpsys/$n")!!.readText()

    @Test
    fun a96kHzConElBusEn24Bits() {
        // TERT_MI2S_RX en S24_LE / KHZ_96 (bind); el kernel le dio 24 bits / 96 kHz al chip
        val l = RegistrosEss.parsear(recurso("es9218_registros_g8_96k.txt"))!!
        assertTrue(l.valida)
        assertEquals(2, l.divisorReloj)
        assertEquals(true, l.enganchado)
        assertEquals(96_000.0, l.tasaMedidaHz!!.toDouble(), 5.0)
        assertEquals("32 bits", l.palabraSerie)
        assertEquals(false, l.dop)
        assertEquals(false, l.dopValido)
        assertEquals(true, l.i2sValido)
        assertEquals(false, l.maestro)
        assertEquals(false, l.mute)
        assertEquals("ES9218P", l.chip)
    }

    @Test
    fun a44k1() {
        val l = RegistrosEss.parsear(recurso("es9218_registros_g8_44k1.txt"))!!
        assertEquals(4, l.divisorReloj)
        assertEquals(44_100.0, l.tasaMedidaHz!!.toDouble(), 5.0)
    }

    @Test
    fun sinElRegistro65NoHayTasa() {
        // Lectura parcial (sin #65): no se adivina el divisor
        val l = RegistrosEss.parsear(recurso("es9218_registros_g8.txt"))!!
        assertTrue(l.valida)
        assertNull(l.tasaMedidaHz)
        assertEquals("otra", l.tasaSegunDriver)
    }

    @Test
    fun enReposoNoResponde() {
        val l = RegistrosEss.parsear(recurso("es9218_registros_g8_reposo.txt"))!!
        assertFalse(l.valida)
        assertNull(l.tasaMedidaHz)
        assertNull(l.mute)
        assertEquals(73, l.registros.size)
    }

    @Test
    fun sinNodo() {
        assertNull(RegistrosEss.parsear(""))
    }
}
