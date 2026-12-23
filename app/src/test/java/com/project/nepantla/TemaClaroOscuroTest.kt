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
}
