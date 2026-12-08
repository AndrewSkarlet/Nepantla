package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Test

// Bloque 5 (Interfaz 0.10.0): resultado de actualizar la biblioteca con el gesto
class ResultadoActualizacionTest {
    @Test
    fun sin_cambios() {
        assertEquals("Biblioteca al día", textoResultadoActualizacion(setOf(1, 2, 3), setOf(3, 2, 1)))
    }

    @Test
    fun nuevas_y_quitadas_en_singular_y_plural() {
        assertEquals("1 canción nueva", textoResultadoActualizacion(setOf(1L), setOf(1L, 2L)))
        assertEquals("2 canciones nuevas · 1 ya no está", textoResultadoActualizacion(setOf(1L, 9L), setOf(1L, 2L, 3L)))
        assertEquals("2 ya no están", textoResultadoActualizacion(setOf(1L, 2L, 3L), setOf(1L)))
    }
}
