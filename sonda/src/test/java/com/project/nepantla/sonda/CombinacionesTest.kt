package com.project.nepantla.sonda

import com.project.nepantla.sonda.pruebas.ApiPrueba
import com.project.nepantla.sonda.pruebas.Combinacion
import com.project.nepantla.sonda.pruebas.Control
import com.project.nepantla.sonda.pruebas.Combinaciones
import com.project.nepantla.sonda.pruebas.FormatoPrueba
import com.project.nepantla.sonda.pruebas.Modo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CombinacionesTest {
    @Test
    fun modoRapido() {
        val aaudio = Combinaciones.aaudio(Modo.RAPIDO)
        val track = Combinaciones.audioTrack(Modo.RAPIDO)
        // 6 tasas × {I16, FLOAT} + I32 a 384 kHz, en (EXCLUSIVE+LOW_LATENCY) y (SHARED+NONE)
        assertEquals(26, aaudio.size)
        assertEquals(13, track.size)
        // Incluye las tasas que en el G8 llegan a direct_pcm
        assertTrue(aaudio.any { it.tasa == 352800 } && aaudio.any { it.tasa == 384000 })
        assertEquals(2, aaudio.count { it.formato == FormatoPrueba.I32 && it.tasa == 384000 })
        assertEquals(1, track.count { it.formato == FormatoPrueba.I32 && it.tasa == 384000 })
        assertTrue(track.all { it.preferido == true })
    }

    @Test
    fun modoCompleto() {
        val todas = Combinaciones.de(Modo.COMPLETO)
        // AAudio: 8 tasas × 4 formatos × 2 sharing × 2 performance; AudioTrack: 8 × 4 × con/sin preferido; más los 2 controles
        assertEquals(128, todas.count { it.api == ApiPrueba.AAUDIO && it.control == null })
        assertEquals(64, todas.count { it.api == ApiPrueba.AUDIOTRACK && it.control == null })
        assertEquals(194, todas.size)
        assertEquals(41, Combinaciones.de(Modo.RAPIDO).size)
        assertEquals(todas.size, todas.toSet().size)
    }

    @Test
    fun pruebasDeControl() {
        val controles = Combinaciones.controles()
        // Lo mismo que pide Poweramp (96 kHz, 32 bits), menos la flag DIRECT
        assertTrue(controles.all { it.tasa == 96000 && it.formato == FormatoPrueba.I32 })
        val at = controles.single { it.control == Control.AT_CT_UNKNOWN_BUFER_CORTO }
        assertEquals(ApiPrueba.AUDIOTRACK, at.api)
        assertEquals("UNKNOWN", at.toJson(247).getString("contenido"))
        val aa = controles.single { it.control == Control.AAUDIO_SIN_CONTENIDO }
        assertEquals(Combinacion.SHARING_SHARED, aa.sharing)
        assertEquals(Combinacion.PERF_NONE, aa.performance)
        assertEquals("sin fijar", aa.toJson(247).getString("contenido"))
        assertEquals("aaudio_sin_contenido", aa.toJson(247).getString("control"))
        // Las controles están en los dos modos
        Modo.entries.forEach { m -> assertTrue(Combinaciones.de(m).containsAll(controles)) }
    }
}
