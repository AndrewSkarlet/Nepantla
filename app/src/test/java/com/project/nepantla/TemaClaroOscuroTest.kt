package com.project.nepantla

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TemaClaroOscuroTest {
    @Test fun `automatico sigue al sistema y los otros no`() {
        for (sistema in listOf(true, false)) {
            assertFalse(ModoTema.DIA.oscuro(sistema))
            assertTrue(ModoTema.NOCHE.oscuro(sistema))
            assertEquals(sistema, ModoTema.AUTOMATICO.oscuro(sistema))
        }
        assertEquals(listOf("Día", "Noche", "Automático"), ModoTema.entries.map { it.titulo })
    }

    @Test fun `un tema que es siempre de noche manda, hasta encender su modo claro`() {
        val fy = VARIANTES.single { it.nombre == "NepantlaFy" }
        for (elegido in ModoTema.entries) {
            assertEquals(ModoTema.NOCHE, modoConTema(elegido, fy, claro = false))
            assertEquals(ModoTema.DIA, modoConTema(elegido, fy, claro = true))
            // Los demás temas, y la app sin tema, siguen a Apariencia
            for (t in TEMAS_INCLUIDOS.filter { it != fy } + null) for (claro in listOf(true, false)) assertEquals(elegido, modoConTema(elegido, t, claro))
        }
    }

    @Test fun `negro AMOLED solo toca las superficies, y solo de noche`() {
        val oscuro = darkColorScheme(primary = Color.Red)
        val negro = conNegro(oscuro, oscuro = true, amoled = true)
        assertEquals(Color.Black, negro.background)
        assertEquals(Color.Black, negro.surface)
        assertEquals("el color de la portada se queda", Color.Red, negro.primary)
        assertNotEquals("una tarjeta se distingue del fondo", negro.background, negro.surfaceContainerHighest)
        assertSame(oscuro, conNegro(oscuro, oscuro = true, amoled = false))
        val claro = lightColorScheme()
        assertSame(claro, conNegro(claro, oscuro = false, amoled = true))
    }

    @Test fun `el fondo solo es negro puro de noche, con AMOLED y sin portada`() {
        for (oscuro in listOf(true, false)) for (amoled in listOf(true, false)) for (portada in listOf(true, false))
            assertEquals("$oscuro $amoled $portada", oscuro && amoled && !portada, fondoNegroPuro(oscuro, amoled, portada))
        assertTrue(PreferenciasVisuales.fondoConPortada) // de fábrica, con portada
    }

    @Test fun `el texto de negro AMOLED solo promete negro puro si lo hay`() {
        assertTrue(detalleNegroAmoled(conPortada = false).startsWith("Fondo negro puro"))
        assertTrue(detalleNegroAmoled(conPortada = true).startsWith("Tarjetas y listas en negro, con la portada detrás"))
    }
}
