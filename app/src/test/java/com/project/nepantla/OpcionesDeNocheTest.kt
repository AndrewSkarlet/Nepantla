package com.project.nepantla

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Las opciones sin elegir se distinguen de la tarjeta en la que van (Andrew, 28 dic 2026: en oscuro no se veían)
class OpcionesDeNocheTest {
    private val semillas = listOf(Color(0xFFE0A030), Color(0xFF2050C0), Color(0xFFB03050), Color(0xFF308040), Color(0xFF808080))

    private fun paletas(): List<Pair<String, ColorScheme>> = semillas.flatMap { s ->
        IntensidadColor.entries.map { i -> "$i ${hexDe(s.toArgb())}" to esquemaHct(s, darkColorScheme(), true, i) }
    } + ("de fábrica" to darkColorScheme())

    private fun comprobar(que: String, c: ColorScheme) {
        val tarjeta = c.surfaceContainerHighest.compositeOver(c.background)
        val boton = sobreTarjeta(c).compositeOver(tarjeta)
        assertTrue("$que: ${contraste(boton.toArgb(), tarjeta.toArgb())}", contraste(boton.toArgb(), tarjeta.toArgb()) >= 1.25)
        assertTrue("$que: el texto", contraste(c.onSurfaceVariant.toArgb(), boton.toArgb()) >= 4.5)
        val suelto = sobreFondo(c).compositeOver(c.background)
        assertTrue("$que, suelto", contraste(suelto.toArgb(), c.background.toArgb()) >= 1.25)
    }

    @Test fun `de noche se ven con cualquier color, tambien en negro AMOLED`() {
        for ((que, c) in paletas()) {
            comprobar(que, c)
            comprobar("$que en AMOLED", negroPuro(c))
        }
    }

    @Test fun `de noche se ven con la portada detras`() {
        // Las superficies van translúcidas (TemaDinamico.kt)
        for ((que, c) in paletas()) comprobar(que, c.copy(surfaceContainerHighest = c.surfaceContainerHighest.copy(alpha = 0.75f)))
    }

    @Test fun `de dia siguen como estaban`() {
        val c = lightColorScheme()
        assertEquals(c.surfaceContainerLowest, sobreTarjeta(c))
        assertEquals(c.surfaceContainerHigh, sobreFondo(c))
    }

    @Test fun `Sonido va en medio de la barra`() {
        assertEquals(Pestana.SONIDO, Pestana.entries[Pestana.entries.size / 2])
        assertEquals(listOf("Inicio", "Biblioteca", "Sonido", "Radio", "Ajustes"), Pestana.entries.map { it.titulo })
    }
}
