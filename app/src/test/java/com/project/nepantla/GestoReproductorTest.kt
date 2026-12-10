package com.project.nepantla

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

// Bloque 0.11.0 C2: el radio de las esquinas del reproductor al bajarlo se calcula ahora
// dentro de graphicsLayer (sin recomponer). Debe ser exactamente el de antes.
class GestoReproductorTest {

    // La fórmula de antes, tal cual estaba en PantallaReproductor (d65ce9d…e8faba1)
    private fun radioAntes(densidad: Density, bajada: Float): Dp = with(densidad) {
        val progreso = (bajada / 48.dp.toPx()).coerceIn(0f, 1f)
        (32.dp * progreso)
    }

    @Test
    fun el_radio_es_identico_al_de_antes_en_todo_el_recorrido() {
        for (d in listOf(1f, 2f, 2.625f, 2.75f, 3f, 3.5f)) {
            val densidad = Density(d)
            val umbral = with(densidad) { 48.dp.toPx() }
            var bajada = -200f // el resorte puede pasar por negativos al volver
            while (bajada <= 2000f) {
                assertEquals("densidad=$d bajada=$bajada", radioAntes(densidad, bajada), radioEsquinasHoja(bajada, umbral))
                bajada += 0.73f
            }
        }
    }

    @Test
    fun limites_del_radio() {
        val umbral = 132f // 48 dp a densidad 2.75
        assertEquals(0.dp, radioEsquinasHoja(0f, umbral))
        assertEquals(0.dp, radioEsquinasHoja(-50f, umbral))
        assertEquals(16.dp, radioEsquinasHoja(66f, umbral))
        assertEquals(32.dp, radioEsquinasHoja(132f, umbral))
        assertEquals(32.dp, radioEsquinasHoja(900f, umbral))
    }
}
