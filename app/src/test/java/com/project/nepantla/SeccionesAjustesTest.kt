package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Interfaz 1.2.0 #17: el inicio de Ajustes
class SeccionesAjustesTest {
    private fun titulos(avanzado: Boolean, depuracion: Boolean = false) = gruposDeAjustes(avanzado, depuracion)

    @Test
    fun simpleMuestraLasSeccionesDelDiseño() {
        val g = titulos(avanzado = false)
        assertEquals(listOf("Tú", "Sonido", "Entre teléfonos", "Tu app", "Información"), g.map { it.first })
        assertEquals(listOf(SeccionAjustes.AUDIO, SeccionAjustes.ECUALIZADOR), g[1].second)
        assertEquals(listOf(SeccionAjustes.BIBLIOTECA, SeccionAjustes.APARIENCIA, SeccionAjustes.COMPORTAMIENTO, SeccionAjustes.RESPALDO, SeccionAjustes.EXTENSIONES), g[3].second)
    }

    @Test
    fun avanzadoAgregaMotorYTemas() {
        val todas = titulos(avanzado = true).flatMap { it.second }
        assertTrue(SeccionAjustes.MOTOR in todas && SeccionAjustes.TEMAS in todas)
        assertEquals(2, todas.size - titulos(avanzado = false).flatMap { it.second }.size)
    }

    @Test
    fun depuracionSoloSiSeActivo() {
        assertFalse(SeccionAjustes.DEPURACION in titulos(true).flatMap { it.second })
        assertTrue(SeccionAjustes.DEPURACION in titulos(false, depuracion = true).flatMap { it.second })
    }

    @Test
    fun cadaPaginaSeAlcanzaDesdeElInicio() {
        val inicio = titulos(avanzado = true, depuracion = true).flatMap { it.second }.toSet()
        SeccionAjustes.entries.forEach { s -> assertTrue("$s", s in inicio || s.padre in inicio) }
        assertNull(SeccionAjustes.AUDIO.padre)
        assertTrue(SeccionAjustes.ANALIZADOR.nivel > SeccionAjustes.BIBLIOTECA.nivel) // atrás desliza al revés
    }
}
