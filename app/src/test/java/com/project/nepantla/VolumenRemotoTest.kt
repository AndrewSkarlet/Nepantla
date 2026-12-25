package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

// La barra regresaba: la orden iba por el MediaController, que la descartaba si se conectó antes de empezar a controlar
class VolumenRemotoTest {
    private class Otro : ReproductorConFila {
        val niveles = mutableListOf<Int>()
        override val modo = ModoRepeticion.HASTA_EL_FINAL
        override val bloqueadas = 0
        override val infinita = false
        override fun fijarModo(nuevo: ModoRepeticion) {}
        override fun fijarInfinita(si: Boolean) {}
        override fun alternarCandado() {}
        override fun fijarVolumen(nivel: Int) { niveles += nivel }
    }

    @Test fun `la orden llega directo al reproductor del otro telefono`() {
        val otro = Otro()
        try {
            ReproductorEnUso.remoto = otro
            VolumenRemoto(5, 15, ReproductorEnUso::fijarVolumenRemoto).fijarFraccion(0.8f)
            assertEquals(listOf(12), otro.niveles)
        } finally { ReproductorEnUso.remoto = null }
        // Ya no se controla a nadie: no hace nada
        ReproductorEnUso.fijarVolumenRemoto(3)
        assertEquals(listOf(12), otro.niveles)
    }

    @Test fun `la pantalla no lo manda por el MediaController`() {
        val pantalla = java.io.File("src/main/java/com/project/nepantla/MainActivity.kt").readText()
        assertFalse("setDeviceVolume(" in pantalla)
    }
}
