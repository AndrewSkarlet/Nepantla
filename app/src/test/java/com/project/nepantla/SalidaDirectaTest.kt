package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

// Nepantla 0.12.0 · bloque 1: el tono del experimento de salida directa (vía AudioTrack)
// debe ser el mismo que genera Core (experimento_salida.rs)
class SalidaDirectaTest {

    @Test
    fun entero32EscalaYSatura() {
        assertEquals(0, ExperimentoSalida.aEntero32(0.0))
        assertEquals(Int.MAX_VALUE, ExperimentoSalida.aEntero32(1.0))
        assertEquals(Int.MIN_VALUE, ExperimentoSalida.aEntero32(-1.0))
        assertEquals(Int.MAX_VALUE, ExperimentoSalida.aEntero32(2.0))
        assertEquals(1 shl 30, ExperimentoSalida.aEntero32(0.5))
    }

    @Test
    fun tonoDe440HzAMenos20Dbfs() {
        val fs = 44_100
        val t = ExperimentoSalida.Tono(fs)
        val m = DoubleArray(fs) { t.siguiente() }
        val cruces = (1 until fs).count { m[it - 1] < 0.0 && m[it] >= 0.0 }
        assertTrue("cruces: $cruces", abs(cruces - 440) <= 1)
        val pico = m.drop(fs / 2).maxOf { abs(it) }
        assertEquals(0.1, pico, 1e-6)
    }

    @Test
    fun subeSuaveAlEmpezar() {
        val t = ExperimentoSalida.Tono(96_000)
        // Primeros 5 ms (de 50 ms de rampa): muy por debajo del nivel final
        val pico = (0 until 480).maxOf { abs(t.siguiente()) }
        assertTrue("pico: $pico", pico < 0.011)
    }

    @Test
    fun enteroYFlotanteDanLaMismaSenalEnAmbosCanales() {
        val a = ExperimentoSalida.Tono(96_000)
        val b = ExperimentoSalida.Tono(96_000)
        val enteros = IntArray(2000)
        val flotantes = FloatArray(2000)
        a.llenarEntero32(enteros)
        b.llenarFlotante(flotantes)
        for (i in enteros.indices step 2) {
            assertEquals(enteros[i], enteros[i + 1])
            assertEquals(flotantes[i], flotantes[i + 1], 0f)
            assertEquals(flotantes[i].toDouble(), enteros[i] / 2_147_483_648.0, 1e-6)
        }
    }
}
