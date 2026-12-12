package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Nepantla 0.12.0 · corrección 3: margen ajustable antes de remuestrear y limitador suave
class MargenLimitadorTest {
    @Test
    fun margen_en_pasos_de_medio_db_entre_0_y_menos_9() {
        assertEquals(-3.0, redondearMargen(-3.2), 1e-9)
        assertEquals(-3.5, redondearMargen(-3.3), 1e-9)
        assertEquals(-9.0, redondearMargen(-12.0), 1e-9)
        assertEquals(0.0, redondearMargen(1.0), 1e-9)
        assertEquals("−3.0 dB", textoMargen(-3.0))
        assertEquals("0 dB (sin margen)", textoMargen(0.0))
    }

    @Test
    fun la_peticion_lleva_margen_y_limitador() {
        val j = JSONObject(peticionGanancia(ModoRg.APAGADO, 0.0, -18.0, null, -4.5, false))
        assertEquals(-4.5, j.getDouble("margen_db"), 1e-9)
        assertFalse(j.getBoolean("limitador"))
        // Predeterminados: −3 dB con limitador
        val d = JSONObject(peticionGanancia(ModoRg.ALBUM, 0.0, -18.0, null))
        assertEquals(MARGEN_PREDETERMINADO_DB, d.getDouble("margen_db"), 1e-9)
        assertTrue(d.getBoolean("limitador"))
        // Acotado
        assertEquals(-9.0, JSONObject(peticionGanancia(ModoRg.ALBUM, 0.0, -18.0, null, -20.0)).getDouble("margen_db"), 1e-9)
    }

    @Test
    fun textos_del_limitador_y_del_margen() {
        assertEquals("Sin limitador (sin remuestreo ni ecualizador)", textoMuestrasLimitadas(JSONObject().put("limitador", JSONObject.NULL), null))
        // Esquema 3 con el limitador del ecualizador: la pista no lo marcaba pero sí contaba
        assertEquals("Pista: 0 · Sesión: 5202906 · pico antes del limitador +4.47 dBFS",
            textoMuestrasLimitadas(JSONObject().put("limitador", JSONObject.NULL).put("pico_previo_dbfs", 4.472), JSONObject().put("muestras_limitadas", 5202906)))
        assertEquals("Limitador apagado", textoMuestrasLimitadas(JSONObject().put("limitador", false), null))
        val pista = JSONObject().put("limitador", true).put("muestras_limitadas", 2384).put("pico_previo_dbfs", 1.73)
        assertEquals("Pista: 2384 · Sesión: 3000 · pico antes del limitador +1.73 dBFS",
            textoMuestrasLimitadas(pista, JSONObject().put("muestras_limitadas", 3000)))
        assertEquals("Sin remuestreo: sin margen", textoMargenAplicado(JSONObject()))
        assertEquals("−3.00 dB antes de SoXR", textoMargenAplicado(JSONObject().put("margen_db", -3.0).put("margen_pedido_db", -3.0)))
        assertEquals("−2.00 dB antes de SoXR (pedido −3.00 dB; ReplayGain ya baja el resto)",
            textoMargenAplicado(JSONObject().put("margen_db", -2.0).put("margen_pedido_db", -3.0)))
    }
}
