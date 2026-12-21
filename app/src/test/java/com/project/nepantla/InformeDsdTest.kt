package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.20.0 #4: la sección «dsd» del informe del motor sale en el texto del informe de diagnóstico
class InformeDsdTest {
    @Test
    fun la_seccion_dsd_sale_en_el_texto() {
        val dsd = JSONObject().put("tasa", "DSD128").put("frecuencia_dsd", 5644800).put("frecuencia_salida", 176400)
            .put("modo", "ligero").put("precision", "f32").put("factor_tiempo_real_promedio", 85.5)
            .put("factor_tiempo_real_min", 40.0).put("subdesbordamientos_motor", 0).put("subdesbordamientos_backend", JSONObject.NULL)
        val texto = InformeDiagnostico.aTexto(JSONObject().put("schema_version", 4).put("motor", JSONObject().put("id_sesion", 9).put("dsd", dsd)))
        assertTrue(texto, texto.contains("DSD: DSD128 (5644800 Hz) → 176400 Hz · modo ligero · f32"))
        assertTrue(texto, texto.contains("Tiempo real: prom 85.50× · mín 40.00× · subdesbordamientos motor 0"))
    }

    @Test
    fun sin_dsd_no_hay_linea() {
        val texto = InformeDiagnostico.aTexto(JSONObject().put("schema_version", 4).put("motor", JSONObject().put("id_sesion", 9)))
        assertFalse(texto, texto.contains("DSD:"))
    }
}
