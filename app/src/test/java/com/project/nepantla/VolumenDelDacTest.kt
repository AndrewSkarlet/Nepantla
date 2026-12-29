package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Directo al DAC: de 100 a 120, primero el DAC y luego Nepantla
class VolumenDelDacTest {
    private val sinSobra = 0.0

    @Test fun `el tope decide hasta donde llegan la barra y las teclas`() {
        assertEquals(listOf(30, 35, 40, 40), listOf(100, 110, 120, 900).map { pasosMaximos(it, false, sinSobra) })
        // En BitPerfect, solo lo que dé el DAC: con 4 dB de sobra caben 6 pasos de 0.6 dB
        assertEquals(listOf(30, 30, 36, 40), listOf(null, sinSobra, 4.0, 12.0).map { pasosMaximos(120, true, it) })
        assertEquals(listOf(100, 100, 104, 120), listOf(0, 101, 105, 400).map(::acotarTope))
    }

    @Test fun `primero sube el DAC y lo que falta lo pone Nepantla`() {
        for (maximo in listOf(null, sinSobra)) {
            assertEquals(0, centesimasDe(40, maximo))
            assertEquals(60, extraDeNepantla(40, false, maximo))
        }
        assertEquals(400 to 20, centesimasDe(40, 4.0) to extraDeNepantla(40, false, 4.0))
        assertEquals(600 to 0, centesimasDe(40, 12.0) to extraDeNepantla(40, false, 12.0))
        assertEquals("BitPerfect no toca la música", 0, extraDeNepantla(40, true, sinSobra))
        // De 100 para abajo, nada cambia
        for (paso in 0..PASOS_VOLUMEN) { assertEquals(centesimasDe(paso), centesimasDe(paso, 12.0)); assertEquals(0, extraDeNepantla(paso, false, sinSobra)) }
        assertTrue("EXTRA_MAXIMO: u8 = ${extraDeNepantla(40, false, null)}" in File("../motor/src/efectos.rs").readText())
        assertEquals(6, efectosVigentes(EfectosSonido(), false, 6).extraDecimas)
        assertEquals(0, efectosVigentes(EfectosSonido(), true, 6).extraDecimas)
    }

    @Test fun `no ofrece un extra que no existe`() {
        assertTrue(sinVolumenDeSobra(true, true, sinSobra) && sinVolumenDeSobra(true, true, null))
        assertFalse(sinVolumenDeSobra(true, true, 4.0) || sinVolumenDeSobra(true, false, sinSobra) || sinVolumenDeSobra(false, true, null))
        assertTrue("ya da su máximo" in ayudaDelTope(true, true, sinSobra))
        assertEquals(listOf("Mudo", "−2 dB", "100 (0 dB)", "102 (+0.6 dB)", "120 (+6.0 dB)"), listOf(0, 29, 30, 31, 40).map(::textoVolumen))
    }
}
