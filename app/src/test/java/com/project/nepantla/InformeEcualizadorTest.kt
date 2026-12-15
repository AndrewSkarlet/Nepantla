package com.project.nepantla

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Bloque 0.13.0 #2.12: el informe muestra el ecualizador y lee los del esquema 3
class InformeEcualizadorTest {
    private fun eqActivo() = JSONObject()
        .put("activo", true).put("plano", false).put("modo", "PARAMETRICO").put("bandas", 2)
        .put("preamp_automatico", true).put("preamp_db", -6.0).put("pico_db", 6.0)
        .put("detalle", JSONArray()
            .put(JSONObject().put("tipo", "SHELF_BAJO").put("frecuencia_hz", 120.0).put("q", 0.71).put("pendiente", JSONObject.NULL).put("ganancia_db", 6.0))
            .put(JSONObject().put("tipo", "PASO_ALTO").put("frecuencia_hz", 25.0).put("q", 0.71).put("pendiente", JSONObject.NULL).put("ganancia_db", 0.0)))

    @Test
    fun ecualizador_activo_con_preamp_y_perfil() {
        val l = lineasEcualizador(eqActivo())
        assertEquals("Activo · modo paramétrico · 2 bandas", l[0])
        assertEquals("Preamp efectivo −6.00 dB · headroom automático: sí · pico de la respuesta +6.00 dB", l[1])
        assertEquals("Perfil: SHELF_BAJO 120 Hz Q 0.71 +6.00 dB; PASO_ALTO 25 Hz Q 0.71", l[2])
    }

    @Test
    fun apagado_plano_y_esquema_viejo() {
        assertEquals(listOf("Apagado"), lineasEcualizador(JSONObject().put("activo", false)))
        assertTrue(lineasEcualizador(JSONObject().put("activo", true).put("plano", true))[0].startsWith("Plano"))
        assertTrue(lineasEcualizador(null)[0].startsWith("No informado"))
    }

    @Test
    fun bit_perfecta_y_esquema_viejo() {
        assertTrue(textoBitPerfecta(JSONObject().put("bit_perfecta", true)).startsWith("sí"))
        assertTrue(textoBitPerfecta(JSONObject().put("bit_perfecta", false)).startsWith("no ("))
        assertTrue(textoBitPerfecta(JSONObject()).startsWith("no informado"))
    }

    @Test
    fun etiqueta_del_pico_con_ecualizador() {
        val sinRem = JSONObject().put("estado", "NO_NECESARIO")
        assertEquals("Pico tras el ecualizador", etiquetaPicoSalida(sinRem, eqActivo()))
        assertEquals("Pico tras remuestreo y ecualizador", etiquetaPicoSalida(JSONObject().put("estado", "ACTIVO"), eqActivo()))
        assertEquals("Pico (sin remuestreo)", etiquetaPicoSalida(sinRem, JSONObject().put("activo", true).put("plano", true)))
    }

    @Test
    fun un_informe_del_esquema_3_se_sigue_leyendo() {
        val viejo = JSONObject().put("schema_version", 3).put("motor", JSONObject().put("id_sesion", 3))
        val texto = InformeDiagnostico.aTexto(viejo)
        assertTrue(texto.contains("Ecualizador:"))
        assertTrue(texto.contains("No informado"))
        assertTrue(texto.contains("Bit-perfect: no informado"))
    }

    @Test
    fun preamp_adaptativo_y_su_origen() {
        val eq = eqActivo().put("preamp_adaptativo_db", -1.97).put("preamp_adaptativo_origen", "MEDICION").put("preamp_total_db", -7.97)
        assertEquals("Preamp adaptativo −1.97 dB (medido en esta pista) · total −7.97 dB", lineasEcualizador(eq)[2])
        val memoria = eqActivo().put("preamp_adaptativo_db", -3.0).put("preamp_adaptativo_origen", "MEMORIA").put("preamp_total_db", -9.0)
        assertTrue(lineasEcualizador(memoria)[2].contains("de memoria"))
        // El perfil banda por banda sigue al final
        assertTrue(lineasEcualizador(eq).last().startsWith("Perfil:"))
        // Sin el campo (antes del #2.14): no se agrega la línea
        assertEquals(3, lineasEcualizador(eqActivo()).size)
    }
}
