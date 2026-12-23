package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Interfaz 1.2.0 #15: Apariencia
class AparienciaTest {
    @Test
    fun lasTresIntensidadesSonEstilosQueYaHabia() {
        assertEquals(0, indiceIntensidad(EstiloColor.TONAL))
        assertEquals(1, indiceIntensidad(EstiloColor.FIEL))
        assertEquals(2, indiceIntensidad(EstiloColor.VIBRANTE))
    }

    @Test
    fun losOtrosEstilosNoMarcanNingunaIntensidad() {
        // Siguen disponibles en «Estilo de color»: nadie pierde el que tenía
        listOf(EstiloColor.CLASICO, EstiloColor.CONTENIDO, EstiloColor.EXPRESIVO).forEach { assertEquals(-1, indiceIntensidad(it)) }
        assertEquals(6, EstiloColor.entries.size)
    }

    @Test
    fun losColoresDelSistemaPidenAndroid12() {
        assertEquals(setOf(OrigenColor.SISTEMA.ordinal), origenesNoDisponibles(30))
        assertTrue(origenesNoDisponibles(31).isEmpty())
    }

    @Test
    fun deFabricaTodoSigueComoEstaba() {
        assertEquals(OrigenColor.PORTADA, PreferenciasVisuales.origenColor)
        assertTrue(PreferenciasVisuales.animaciones && PreferenciasVisuales.ajolote && PreferenciasVisuales.fondoConPortada)
    }

    @Test
    fun animacionesApagadasOComoLasTengaElSistema() {
        assertEquals(0f, escalaDeAnimacion(false, 1f), 0f)
        assertEquals(1f, escalaDeAnimacion(true, 1f), 0f)
        assertEquals(0.5f, escalaDeAnimacion(true, 0.5f), 0f)
        assertEquals(0f, escalaDeAnimacion(true, 0f), 0f) // «Quitar animaciones» de Android manda
    }
}
