package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.13.0, punto C: memoria del preamp adaptativo por canción y perfil
class MemoriaAdaptativoTest {
    @Test
    fun el_hash_es_el_mismo_que_en_core() {
        // Mismos vectores que ecualizador::pruebas::hash_del_perfil_fnv1a_64_igual_que_en_la_app
        assertEquals("cbf29ce484222325", MemoriaAdaptativo.hashPerfil(""))
        assertEquals("af63dc4c8601ec8c", MemoriaAdaptativo.hashPerfil("a"))
        assertEquals("0ac1ff07b717f539", MemoriaAdaptativo.hashPerfil("ñ"))
    }

    @Test
    fun solo_se_guarda_una_bajada_mas_baja() {
        assertTrue(MemoriaAdaptativo.debeGuardar(null, -2.0))
        assertTrue(MemoriaAdaptativo.debeGuardar(-2.0, -2.5))
        assertFalse(MemoriaAdaptativo.debeGuardar(-2.0, -1.5))
        assertFalse(MemoriaAdaptativo.debeGuardar(-2.0, -2.005))
        assertFalse(MemoriaAdaptativo.debeGuardar(null, 0.0))
        assertFalse(MemoriaAdaptativo.debeGuardar(null, Double.NaN))
    }

    @Test
    fun la_peticion_lleva_lo_recordado() {
        val j = JSONObject(MemoriaAdaptativo.conMemoria("""{"modo":"PISTA","preamp_db":0}""", -2.5, "af63dc4c8601ec8c"))
        assertEquals("PISTA", j.getString("modo"))
        assertEquals(-2.5, j.getDouble("eq_adaptativo_db"), 1e-9)
        assertEquals("af63dc4c8601ec8c", j.getString("eq_perfil"))
        assertEquals(-1.0, JSONObject(MemoriaAdaptativo.conMemoria("", -1.0, "x")).getDouble("eq_adaptativo_db"), 1e-9)
    }

    @Test
    fun se_guarda_solo_una_medicion_con_su_pista_y_perfil() {
        val ligera = JSONObject().put("eq_adaptativo", JSONObject().put("pista_token", 7).put("db", -1.97)
            .put("origen", "MEDICION").put("perfil_hash", "af63dc4c8601ec8c"))
        assertEquals(Triple(7L, -1.97, "af63dc4c8601ec8c"), MemoriaAdaptativo.medicionDe(ligera))
        val completa = JSONObject().put("ecualizador", JSONObject().put("pista_token", 3).put("preamp_adaptativo_db", -4.0)
            .put("preamp_adaptativo_origen", "MEDICION").put("perfil_hash", "cbf29ce484222325"))
        assertEquals(Triple(3L, -4.0, "cbf29ce484222325"), MemoriaAdaptativo.medicionDe(completa))
        // Lo que vino de memoria o no bajó no se vuelve a guardar
        assertNull(MemoriaAdaptativo.medicionDe(JSONObject().put("eq_adaptativo", JSONObject().put("pista_token", 7).put("db", -1.0).put("origen", "MEMORIA").put("perfil_hash", "af63dc4c8601ec8c"))))
        assertNull(MemoriaAdaptativo.medicionDe(JSONObject().put("eq_adaptativo", JSONObject().put("pista_token", 7).put("db", 0.0).put("origen", "NINGUNO").put("perfil_hash", "af63dc4c8601ec8c"))))
        assertNull(MemoriaAdaptativo.medicionDe(JSONObject()))
    }
}
