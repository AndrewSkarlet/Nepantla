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

    @Test
    fun lineaDeBitacoraLlevaHoraYDatosClave() {
        val e = org.json.JSONObject()
            .put("ms", 1_765_367_229_188L).put("evento", "ABIERTO").put("origen", "CORE")
            .put("apertura", 3).put("frecuencia", 384_000).put("dispositivo_id", 12).put("sesion", 1361)
            .put("frames_por_rafaga", 3840)
        val (hora, texto) = ExperimentoSalida.lineaBitacora(e)
        assertTrue(hora, Regex("""\d\d:\d\d:\d\d\.\d{3}""").matches(hora))
        assertEquals("ABIERTO · #3 · 384 kHz · disp 12 · sesión 1361 · ráfaga 3840", texto)
        val espera = org.json.JSONObject().put("ms", 0L).put("evento", "ESPERA").put("origen", "CORE")
            .put("apertura", 4).put("espera_ms", 950).put("frecuencia", 384_000)
        assertEquals("ESPERA · #4 · 384 kHz · espera 950 ms", ExperimentoSalida.lineaBitacora(espera).second)
    }

    // Bloque 3c: nivel antes de convertir a 32 bits (Laboratorio e informe)
    @Test
    fun textosDeNivelAntesDe32Bits() {
        assertEquals("−0.71 dBFS", textoDbfs(-0.7123))
        assertEquals("+0.83 dBFS", textoDbfs(0.828))
        assertEquals("sin audio aún", textoDbfs(null))
        val pista = org.json.JSONObject().put("estado", "ACTIVO").put("muestras_saturadas", 12).put("pico_dbfs", -0.71)
        val sesion = org.json.JSONObject().put("muestras_saturadas", 40).put("pico_dbfs", 0.5)
        assertEquals("Pista: 12 · Sesión: 40", textoMuestrasSaturadas(pista, sesion))
        assertEquals("Pista: −0.71 dBFS · Sesión: +0.50 dBFS", textoPicoSalida(pista, sesion))
        assertEquals("Pico tras remuestreo", etiquetaPicoSalida(pista))
        assertEquals("Pico (sin remuestreo)", etiquetaPicoSalida(org.json.JSONObject().put("estado", "NO_NECESARIO")))
        val sinAudio = org.json.JSONObject().put("estado", "ACTIVO").put("muestras_saturadas", 0).put("pico_dbfs", org.json.JSONObject.NULL)
        assertEquals("Pista: sin audio aún · Sesión: sin audio aún", textoPicoSalida(sinAudio, null))
        assertEquals("Pista: 0 · Sesión: 0", textoMuestrasSaturadas(sinAudio, null))
    }
}
