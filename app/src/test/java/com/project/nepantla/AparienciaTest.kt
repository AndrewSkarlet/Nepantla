package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Interfaz 1.2.0 #15: Apariencia
class AparienciaTest {
    @Test
    fun soloHayTresColoresYTresIntensidades() {
        assertEquals(listOf("Clásico", "Vibrante", "Sistema"), ColorApp.entries.map { it.titulo })
        assertEquals(listOf("Suave", "Fiel", "Vivo"), IntensidadColor.entries.map { it.titulo })
    }

    @Test
    fun enClasicoCadaIntensidadLlevaMasColor() {
        for (s in listOf(0.06f, 0.3f, 0.5f, 0.8f, 1f)) {
            val (suave, fiel, vivo) = IntensidadColor.entries.map { saturacionClasica(s, it) }
            assertTrue("$s: $suave $fiel $vivo", suave < fiel && fiel < vivo && vivo <= 1f)
            assertEquals(s.coerceIn(0.35f, 0.85f), fiel, 0f) // como era antes de haber intensidades
        }
    }

    @Test
    fun losColoresDelSistemaPidenAndroid12() {
        assertEquals(setOf(ColorApp.SISTEMA.ordinal), coloresNoDisponibles(30))
        assertTrue(coloresNoDisponibles(31).isEmpty())
    }

    @Test
    fun deFabricaTodoSigueComoEstaba() {
        assertEquals(ColorApp.CLASICO to IntensidadColor.FIEL, PreferenciasVisuales.color to PreferenciasVisuales.intensidad)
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
