package com.project.nepantla.sonda

import com.project.nepantla.sonda.directo.RegistroHal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Registros reales del G8 (logcat -v epoch filtrado con el mismo patrón que usa la Sonda). */
class RegistroHalTest {
    private fun recurso(n: String) = javaClass.getResource("/dumpsys/$n")!!.readText()

    @Test
    fun tonoPorLaViaDirecta() {
        val r = RegistroHal.analizar(recurso("registro_g8_tono.txt"))
        val p = r.getJSONObject("pedidoAlHal")
        assertEquals(44100, p.getInt("tasa"))
        assertEquals("0x000003", p.getString("formato"))
        assertEquals("0x1", p.getString("flags"))
        assertTrue(r.isNull("errorHal"))
        assertEquals("compress-offload-playback2", r.getString("usecase"))
        // El DAC se configura a 16 bits / 48 kHz aunque el stream es 44,1 kHz PCM_32
        assertEquals(16, r.getJSONObject("dac").getInt("bits"))
        assertEquals(48000, r.getJSONObject("dac").getInt("tasa"))
        val t = r.getJSONObject("tiemposMs")
        assertEquals(153L, t.getLong("halInicio"))
        assertEquals(184L, t.getLong("essHifi"))
        assertEquals(223L, t.getLong("essSinMute"))
        assertEquals(2766L, t.getLong("sondaCierra"))
        // El out_standby previo al set() (el HAL lo llama al abrir) no cuenta como cierre
        assertEquals(3148L, t.getLong("halStandby"))
        assertEquals(3181L, t.getLong("essApagado"))
    }

    @Test
    fun pcm16a441SeVaAlMezcladorPorIncallMusic() {
        val r = RegistroHal.analizar(recurso("registro_g8_pcm16.txt"))
        assertEquals("0x10001", r.getJSONObject("pedidoAlHal").getString("flags"))
        assertEquals("Unsupported sampling rate 44100 for Incall Music", r.getString("errorHal"))
        assertEquals("00000006", r.getJSONObject("flagsDistintas").getString("salida"))
        assertEquals("low-latency-playback", r.getString("usecase"))
    }

    @Test
    fun comandoDesdeLaHora() {
        assertTrue(RegistroHal.comando(1797125138225).startsWith("logcat -d -v epoch -T 1797125138.225 | grep -E '"))
    }

    @Test
    fun modoDelDriver() {
        fun registro(modo: String) = """
            1797125138.225 14357 14375 I SondaDirecto: set() = 0, strongCount = 1
            1797125138.429     0     0 I es9218_pcm_hw_params(): entry , bps : 24 , rate : 176400
            1797125138.430     0     0 I es9218_pcm_hw_params(): $modo Format Running
        """.trimIndent()
        val dop = RegistroHal.analizar(registro("DOP"))
        assertEquals("DoP", dop.getString("modoDriver"))
        assertEquals(176400, dop.getJSONObject("dac").getInt("tasa"))
        assertEquals("PCM", RegistroHal.analizar(registro("PCM")).getString("modoDriver"))
    }

    @Test
    fun sinSetNoHayDatos() {
        assertEquals("sin_datos", RegistroHal.analizar("nada").getString("resultado"))
    }
}
