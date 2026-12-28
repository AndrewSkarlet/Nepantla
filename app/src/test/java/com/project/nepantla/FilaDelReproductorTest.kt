package com.project.nepantla

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilaDelReproductorTest {
    @Test
    fun `un gesto rapido manda aunque se haya movido poco`() {
        assertTrue(quedaAbierta(0.05f, velocidad = -900f, estabaAbierta = false))
        assertFalse(quedaAbierta(0.95f, velocidad = 900f, estabaAbierta = true))
    }

    @Test
    fun `despacio manda cuanto se movio, y arrepentirse la deja como estaba`() {
        assertTrue(quedaAbierta(0.4f, 0f, estabaAbierta = false))
        assertFalse(quedaAbierta(0.1f, 0f, estabaAbierta = false))
        assertFalse(quedaAbierta(0.6f, 0f, estabaAbierta = true))
        assertTrue(quedaAbierta(0.9f, 0f, estabaAbierta = true))
    }
}
