package com.project.nepantla.sonda

import com.project.nepantla.sonda.pruebas.RegistrosEss
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Registros reales del ES9218P del G8 (/sys/kernel/es9218_dac/registers). */
class RegistrosEssTest {
    private fun recurso(n: String) = javaClass.getResource("/dumpsys/$n")!!.readText()

    @Test
    fun conStreamAbierto() {
        // Vía privada a 192 kHz, con TERT_MI2S_RX en S24_LE / KHZ_192
        val l = RegistrosEss.parsear(recurso("es9218_registros_g8.txt"))!!
        assertTrue(l.valida)
        assertEquals(0x0116A4ECL, l.dpll)
        // A 192 kHz el driver escribe 0x43 en #06 ("otra tasa"); el DPLL no da la tasa
        assertEquals("otra", l.tasaSegunDriver)
        assertEquals(false, l.mute)
        assertEquals(false, l.dop)
        assertEquals("24/32 bits", l.formatoSerie)
        assertEquals("ES9218P", l.chip)
        assertEquals("0x80", l.toJson().getJSONObject("registros").getString("01"))
    }

    @Test
    fun enReposoNoResponde() {
        val l = RegistrosEss.parsear(recurso("es9218_registros_g8_reposo.txt"))!!
        assertFalse(l.valida)
        assertNull(l.tasaSegunDriver)
        assertNull(l.mute)
        assertEquals(73, l.registros.size)
    }

    @Test
    fun sinNodo() {
        assertNull(RegistrosEss.parsear(""))
    }
}
