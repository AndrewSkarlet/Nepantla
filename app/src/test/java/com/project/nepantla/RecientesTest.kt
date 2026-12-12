package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Test

// Bloque 6, punto 7: «Recién agregados»
class RecientesTest {
    private fun conFecha(id: Long, titulo: String, fecha: Long): Cancion = cancion(id, titulo, "A", "X").also {
        Cancion::class.java.getDeclaredField("fechaAgregada").apply { isAccessible = true }.set(it, fecha)
    }

    @Test
    fun la_mas_nueva_primero() {
        val l = listOf(conFecha(1, "b", 100), conFecha(2, "a", 300), conFecha(3, "c", 200), conFecha(4, "A2", 300))
        assertEquals(listOf(2L, 4L, 3L, 1L), recienAgregadas(l).map { it.id })
    }

    @Test
    fun cuenta_las_de_los_ultimos_dias() {
        val ahora = 10_000_000L
        val l = listOf(conFecha(1, "a", ahora - 86_400), conFecha(2, "b", ahora - 40 * 86_400), conFecha(3, "c", ahora))
        assertEquals(2, agregadasEnDias(l, 30, ahora))
    }
}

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
