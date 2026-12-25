package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Crossfeed para audífonos (0.32.0): en qué salidas y qué se manda a Core
class CrossfeedTest {
    private val medio = NivelCrossfeed.MEDIO
    private fun clave(tipo: Int?, nombre: String? = null) = claveSalida(tipo, nombre)

    @Test fun `con cable y USB se aplica, y en lo demas solo si se marca`() {
        for (tipo in listOf(ReglaSalida.DIADEMA_CABLE, ReglaSalida.AUDIFONOS_CABLE, ReglaSalida.USB_DIADEMA, ReglaSalida.USB_DISPOSITIVO))
            assertEquals(medio, crossfeedVigente(medio, clave(tipo, "KT"), null, false))
        // Altavoz, auricular, Bluetooth (A2DP y BLE), HDMI y lo que no se sabe
        for (tipo in listOf(ReglaSalida.ALTAVOZ, ReglaSalida.AURICULAR, 8, 26, 9, null)) assertEquals("$tipo", NivelCrossfeed.APAGADO, crossfeedVigente(medio, clave(tipo, "X"), null, false))
        assertEquals("Bluetooth marcado", medio, crossfeedVigente(medio, clave(8, "WH-1000XM4"), true, false))
        assertEquals("un DAC con bocinas", NivelCrossfeed.APAGADO, crossfeedVigente(medio, clave(11, "KT"), false, false))
        assertEquals("sin salida no vale ni marcada", NivelCrossfeed.APAGADO, crossfeedVigente(medio, null, true, false))
        assertEquals("BitPerfect no toca las muestras", NivelCrossfeed.APAGADO, crossfeedVigente(medio, clave(4), null, true))
    }

    @Test fun `apagado de fabrica, y el orden es el de Core`() {
        assertEquals(NivelCrossfeed.APAGADO, NivelCrossfeed.desdeClave(null))
        assertEquals(NivelCrossfeed.APAGADO, NivelCrossfeed.desdeClave("OTRO"))
        val motor = java.io.File("../motor/src/crossfeed.rs").readText()
        assertTrue("match n { 1 => Self::Suave, 2 => Self::Medio, 3 => Self::Fuerte, _ => Self::Apagado }" in motor)
        assertEquals(listOf("APAGADO", "SUAVE", "MEDIO", "FUERTE"), NivelCrossfeed.entries.map { it.name })
    }

    @Test fun `las marcas se guardan, y volver a lo de fabrica la quita`() {
        var guardado = ""
        val m = MarcasAudifonos { guardado = it }
        val bt = clave(8, "Bocina")!!
        m.fijar(bt, true); m.fijar("CABLE", false)
        val otra = MarcasAudifonos(guardado)
        assertEquals(listOf(true, false), listOf(otra.de(bt), otra.de("CABLE")))
        m.fijar(bt, false)
        assertNull(MarcasAudifonos(guardado).de(bt))
        assertNull(MarcasAudifonos("{roto").de(bt))
        assertNull(m.de(null))
    }

    @Test fun `se dice por que suena o no`() {
        assertNull(textoCrossfeed(NivelCrossfeed.APAGADO, "Altavoz", "ALTAVOZ", null, false))
        assertTrue(textoCrossfeed(medio, "Altavoz", "ALTAVOZ", null, false)!!.startsWith("No se aplica en Altavoz"))
        assertEquals("Se aplica ahora en Audífonos con cable.", textoCrossfeed(medio, "Audífonos con cable", "CABLE", null, false))
        assertFalse(esAudifonos("ALTAVOZ", null))
    }
}
