package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Interfaz 1.2.0 #17: Exacto, Cálido y Flexible
class EstilosSonidoTest {
    private val soxr = REMUESTREO_PREDETERMINADO

    // Lo que usa el motor al elegir cada uno
    private fun efectivo(e: EstiloSonido) = remuestreoDelModo(e.modo, e.remuestreo)

    @Test
    fun cadaEstiloSeReconocePorLoQueUsaElMotor() {
        EstiloSonido.entries.forEach { assertEquals(it, EstiloSonido.de(efectivo(it))) }
        assertEquals(MotorNepantla.FaseSoxr.LINEAL, efectivo(EstiloSonido.EXACTO).fase)
        assertEquals(MotorNepantla.TipoRemuestreo.RUBATO_SINC, efectivo(EstiloSonido.FLEXIBLE).tipo)
    }

    @Test
    fun calidoUsaFaseMinimaEnManual() {
        assertEquals(MotorNepantla.FaseSoxr.MINIMA, efectivo(EstiloSonido.CALIDO).fase)
        assertEquals(MotorNepantla.CalidadSoxr.MUY_ALTA, efectivo(EstiloSonido.CALIDO).calidad)
    }

    @Test
    fun loDemasSigueLinealEnManual() {
        val minima = soxr.copy(fase = MotorNepantla.FaseSoxr.MINIMA)
        listOf(
            minima.copy(calidad = MotorNepantla.CalidadSoxr.ALTA), minima.copy(empinado = true), soxr.copy(fase = MotorNepantla.FaseSoxr.INTERMEDIA)
        ).forEach {
            val r = remuestreoDelModo(ModoAudio.MANUAL, it)
            assertEquals("$it", MotorNepantla.FaseSoxr.LINEAL, r.fase)
            assertFalse(r.empinado)
        }
        // Automático no cambia aunque «Cálido» se haya elegido antes
        assertEquals(soxr, remuestreoDelModo(ModoAudio.AUTOMATICO, minima))
    }

    @Test
    fun loQueNoEsUnEstiloEsATuGusto() {
        assertNull(EstiloSonido.de(soxr.copy(tipo = MotorNepantla.TipoRemuestreo.RUBATO_FFT)))
        assertNull(EstiloSonido.de(soxr.copy(calidad = MotorNepantla.CalidadSoxr.ALTA)))
    }

    @Test
    fun avisaSiSeConvierteDosVeces() {
        assertTrue(conversionDoble(96_000, 96_000, 48_000))
        assertFalse(conversionDoble(48_000, 48_000, 48_000))
        assertFalse(conversionDoble(96_000, 48_000, 48_000)) // Android no la abrió: Core ya entrega la del mezclador
        assertFalse(conversionDoble(FRECUENCIA_AUTOMATICA, 48_000, 48_000))
        assertFalse(conversionDoble(FRECUENCIA_PISTA, 44_100, 48_000))
        assertFalse(conversionDoble(96_000, 96_000, null)) // no se sabe: no se avisa
    }

    @Test
    fun laCalidadEnPalabras() {
        assertEquals("Canción en calidad CD", textoCalidadSimple(InfoAudio("FLAC", 16, 44_100, CategoriaCalidad.SQ)))
        assertEquals("Canción en MP3", textoCalidadSimple(InfoAudio("MP3", null, 44_100, CategoriaCalidad.LOSSY)))
        assertNull(textoCalidadSimple(null))
    }
}
