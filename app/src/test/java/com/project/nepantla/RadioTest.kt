package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Interfaz 1.2.0 #13: la radio, solo la interfaz
class RadioTest {
    @Test
    fun todasLasEstacionesDicenQueSonDeEjemplo() {
        assertTrue(Radio.estaciones.isNotEmpty())
        assertTrue(Radio.estaciones.all { it.ejemplo && it.detalle.endsWith("· ejemplo") })
        assertEquals("Jazz", Estacion("X", "Jazz", androidx.compose.ui.graphics.Color.Red).detalle)
    }

    @Test
    fun sinMotorSeQuedaDetenida() {
        Radio.fuente.escuchar(Radio.estaciones.first())
        assertFalse(Radio.fuente.disponible)
        assertEquals(RadioAhora(EstadoRadio.DETENIDA, null, null), Radio.fuente.ahora.value)
        assertEquals("Detenida", Radio.fuente.ahora.value.estado.texto)
    }

    @Test
    fun estaSonandoSoloEnVivoYConTitulo() {
        assertEquals("Una · Otra", RadioAhora(EstadoRadio.EN_VIVO, " Una · Otra ").sonando)
        assertNull(RadioAhora(EstadoRadio.EN_VIVO, null).sonando)
        assertNull(RadioAhora(EstadoRadio.EN_VIVO, "  ").sonando)
        assertNull(RadioAhora(EstadoRadio.CONECTANDO, "Una").sonando)
        assertNull(RadioAhora(EstadoRadio.DETENIDA, "Una").sonando)
    }

    @Test
    fun elBotonDetieneSoloSiEstaActiva() {
        assertEquals(listOf(EstadoRadio.CONECTANDO, EstadoRadio.EN_VIVO), EstadoRadio.entries.filter { it.activa })
        assertEquals("No se pudo conectar", EstadoRadio.SIN_CONEXION.texto)
    }

    @Test
    fun anteriorYSiguienteDanLaVuelta() {
        val (a, b, c) = Radio.estaciones
        assertEquals(b, estacionVecina(Radio.estaciones, a, 1))
        assertEquals(a, estacionVecina(Radio.estaciones, c, 1))
        assertEquals(c, estacionVecina(Radio.estaciones, a, -1))
        assertEquals(a, estacionVecina(listOf(b), a, 1)) // ya no está en la lista
    }
}
