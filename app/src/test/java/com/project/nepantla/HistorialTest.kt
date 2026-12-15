package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Test

class HistorialTest {
    @Test
    fun recientesSinRepetir() {
        assertEquals(listOf(2L, 1L, 3L), Historial.conNueva(listOf(1L, 2L, 3L), 2L))
    }

    @Test
    fun mesIdaYVueltaYSuma() {
        val mes = mapOf(5L to Escucha(2, 300), 9L to Escucha(1, 0))
        assertEquals(mes, Historial.leerMes(Historial.escribirMes(mes)))
        assertEquals(Escucha(4, 600), Historial.sumar(listOf(mes, mes))[5L])
        assertEquals(emptyMap<Long, Escucha>(), Historial.leerMes(""))
    }
}
