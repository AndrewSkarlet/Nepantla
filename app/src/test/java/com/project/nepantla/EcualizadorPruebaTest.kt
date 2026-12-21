package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Bloque 0.13.0 #2.13: el perfil que arma la pantalla temporal del EQ (PantallaEqPrueba.kt)
class EcualizadorPruebaTest {
    @Test
    fun perfil_con_headroom_automatico() {
        val j = JSONObject(EstadoEqPrueba(ganancias = List(10) { if (it == 0) 6.2f else 0f }).aPerfil())
        assertEquals(1, j.getInt("version"))
        assertEquals("GRAFICO", j.getString("modo"))
        assertEquals("AUTOMATICO", j.getJSONObject("preamp").getString("modo"))
        assertFalse(j.getJSONObject("preamp").has("db"))
        assertEquals(6.0, j.getJSONObject("grafico").getJSONArray("ganancias_db").getDouble(0), 1e-9)
        assertEquals(10, j.getJSONObject("grafico").getJSONArray("ganancias_db").length())
    }

    @Test
    fun perfil_con_preamp_manual_y_apagado() {
        val j = JSONObject(EstadoEqPrueba(activo = false, headroomAutomatico = false, preampDb = -3.3f).aPerfil())
        assertFalse(j.getBoolean("activo"))
        assertEquals("MANUAL", j.getJSONObject("preamp").getString("modo"))
        assertEquals(-3.5, j.getJSONObject("preamp").getDouble("db"), 1e-9)
    }

    @Test
    fun ida_y_vuelta_y_perfiles_que_no_son_graficos() {
        val e = EstadoEqPrueba(headroomAutomatico = false, preampDb = -6f, ganancias = List(10) { it.toFloat() - 5f })
        assertEquals(e, EstadoEqPrueba.desdePerfil(e.aPerfil()))
        assertEquals(EstadoEqPrueba(), EstadoEqPrueba.desdePerfil(""))
        assertEquals(EstadoEqPrueba(), EstadoEqPrueba.desdePerfil("""{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[]}}"""))
        assertTrue(EstadoEqPrueba.desdePerfil("""{"version":1,"activo":false,"modo":"GRAFICO","grafico":{"ganancias_db":[0,0,0,0,0,0,0,0,0,0]}}""").let { !it.activo })
    }
}
