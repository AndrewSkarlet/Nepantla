package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// El inicio de Ajustes (interfaz 0.29.0: lo del audio pasó a la pestaña Sonido)
class SeccionesAjustesTest {
    private fun grupos(avanzado: Boolean, depuracion: Boolean = false) = gruposDeAjustes(avanzado, depuracion)

    @Test
    fun muestraLasSeccionesDelDiseño() {
        val g = grupos(avanzado = false)
        assertEquals(listOf("", "Tu app", "Nepantla"), g.map { it.first })
        assertEquals(listOf(SeccionAjustes.PERFIL), g[0].second)
        assertEquals(
            listOf(SeccionAjustes.APARIENCIA, SeccionAjustes.COMPORTAMIENTO, SeccionAjustes.BIBLIOTECA, SeccionAjustes.CONECTAR, SeccionAjustes.RESPALDO, SeccionAjustes.EXTENSIONES),
            g[1].second
        )
        assertEquals(listOf(SeccionAjustes.ACERCA), g[2].second)
    }

    @Test
    fun lasOpcionesAvanzadasSoloAgreganTemas() {
        val simple = grupos(avanzado = false).flatMap { it.second }
        assertEquals(listOf(SeccionAjustes.TEMAS), grupos(avanzado = true).flatMap { it.second } - simple.toSet())
    }

    @Test
    fun depuracionSoloSiSeActivo() {
        assertFalse(SeccionAjustes.DEPURACION in grupos(true).flatMap { it.second })
        assertTrue(SeccionAjustes.DEPURACION in grupos(false, depuracion = true).flatMap { it.second })
    }

    @Test
    fun cadaPaginaSeAlcanzaDesdeElInicio() {
        val inicio = grupos(avanzado = true, depuracion = true).flatMap { it.second }.toSet()
        SeccionAjustes.entries.forEach { s -> assertTrue("$s", s in inicio || s.padre in inicio) }
        assertNull(SeccionAjustes.BIBLIOTECA.padre)
        assertTrue(SeccionAjustes.ANALIZADOR.nivel > SeccionAjustes.BIBLIOTECA.nivel) // atrás desliza al revés
    }
}
