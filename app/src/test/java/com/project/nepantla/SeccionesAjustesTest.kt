package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// El inicio de Ajustes (interfaz 0.29.0: lo del audio pasó a la pestaña Sonido)
class SeccionesAjustesTest {
    private fun grupos(depuracion: Boolean = false) = gruposDeAjustes(depuracion)

    @Test
    fun muestraLasSeccionesDelDiseño() {
        val g = grupos()
        assertEquals(listOf("", "Tu app", "Nepantla"), g.map { it.first })
        assertEquals(listOf(SeccionAjustes.PERFIL), g[0].second)
        assertEquals(
            listOf(SeccionAjustes.APARIENCIA, SeccionAjustes.COMPORTAMIENTO, SeccionAjustes.BIBLIOTECA, SeccionAjustes.CONECTAR, SeccionAjustes.RESPALDO, SeccionAjustes.EXTENSIONES),
            g[1].second
        )
        assertEquals(listOf(SeccionAjustes.ACERCA), g[2].second)
    }

    @Test
    fun elUltimoRespaldoSeCuentaPorFecha() {
        val mx = java.util.TimeZone.getTimeZone("GMT-6")
        val anoche = java.util.GregorianCalendar(mx).apply { set(2026, 11, 28, 23, 30, 0) }.timeInMillis
        val h = 3_600_000L
        assertEquals("hoy", haceCuantosDias(anoche, anoche + h / 4, mx))
        assertEquals("ayer", haceCuantosDias(anoche, anoche + h, mx))
        assertEquals("hace 3 días", haceCuantosDias(anoche, anoche + 72 * h, mx))
        assertEquals("hoy", haceCuantosDias(anoche, anoche - 72 * h, mx)) // reloj atrasado
    }

    @Test
    fun depuracionSoloSiSeActivo() {
        assertFalse(SeccionAjustes.DEPURACION in grupos().flatMap { it.second })
        assertTrue(SeccionAjustes.DEPURACION in grupos(depuracion = true).flatMap { it.second })
    }

    @Test
    fun cadaPaginaSeAlcanzaDesdeElInicio() {
        val inicio = grupos(depuracion = true).flatMap { it.second }.toSet()
        SeccionAjustes.entries.forEach { s -> assertTrue("$s", s in inicio || s.padre in inicio) }
        assertNull(SeccionAjustes.BIBLIOTECA.padre)
        assertTrue(SeccionAjustes.ANALIZADOR.nivel > SeccionAjustes.BIBLIOTECA.nivel) // atrás desliza al revés
    }
}
