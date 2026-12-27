package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Test

// Bloque 6, punto 9: aviso de formato no compatible
class FormatoNoCompatibleTest {
    @Test
    fun texto_del_aviso() {
        assertEquals("Formato no compatible: E-AC-3 (Dolby Digital Plus)", textoFormatoNoCompatible("Formato no compatible: E-AC-3 (Dolby Digital Plus)"))
        assertEquals("Formato no compatible", textoFormatoNoCompatible("otro error"))
    }
}

// Bloque 6, punto 12: nivel RMS
class NivelRmsTest {
    @Test
    fun texto_del_rms() {
        val p = org.json.JSONObject().put("rms_dbfs", -15.05)
        val s = org.json.JSONObject().put("rms_dbfs", -18.2)
        assertEquals("Pista: −15.05 dBFS · Sesión: −18.20 dBFS", textoRmsSalida(p, s))
        assertEquals("Pista: sin audio aún · Sesión: sin audio aún", textoRmsSalida(null, null))
    }
}
