package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Plan de salida para Core: desde 0.13.0 siempre el mezclador a su frecuencia, con el
// dispositivo actual (la ruta directa a 352.8/384 kHz se retiró)
class DetectorSalidaTest {
    @Test
    fun planDelMezcladorConSuFrecuenciaYElDispositivo() {
        val p = ReglaSalida.plan(48_000, ReglaSalida.AUDIFONOS_CABLE, "Audífonos con cable", dispositivoId = 4)
        val j = org.json.JSONObject(p.aJson())
        assertEquals(48_000, j.getInt("mezclador_hz"))
        assertEquals("Audífonos con cable", j.getString("dispositivo"))
        assertEquals(4, j.getInt("dispositivo_id"))
        // Lo que se retiró ya no viaja
        listOf("ruta", "frecuencia_directa", "calidad_directa", "perfil", "directas").forEach { assertFalse(it, j.has(it)) }
        assertTrue(p.motivo, "48 kHz" in p.motivo && "audífonos con cable" in p.motivo)
    }

    @Test
    fun sinFrecuenciaDelMezcladorLaDecideCore() {
        val p = ReglaSalida.plan(null, null)
        assertTrue(org.json.JSONObject(p.aJson()).isNull("mezclador_hz"))
        assertTrue(org.json.JSONObject(p.aJson()).isNull("dispositivo_id"))
        assertTrue(p.motivo, "desconocida" in p.motivo)
    }

    @Test
    fun mismaSalidaIgnoraElNombreDelDispositivo() {
        val a = ReglaSalida.plan(48_000, ReglaSalida.USB_DIADEMA, "USB_DIADEMA", dispositivoId = 22)
        val b = ReglaSalida.plan(48_000, ReglaSalida.USB_DIADEMA, "EarPods", dispositivoId = 22)
        assertTrue("mismo mezclador y dispositivo: no hace falta reabrir", a.mismaSalidaQue(b))
        assertFalse("otro dispositivo reabre", a.mismaSalidaQue(ReglaSalida.plan(48_000, ReglaSalida.ALTAVOZ, dispositivoId = 2)))
        assertFalse("otra frecuencia del mezclador reabre", a.mismaSalidaQue(ReglaSalida.plan(96_000, ReglaSalida.USB_DIADEMA, dispositivoId = 22)))
        assertFalse(a.mismaSalidaQue(null))
    }

    @Test
    fun textoDeLaRutaActiva() {
        fun ruta(r: String, hz: Int) = org.json.JSONObject().put("ruta", r).put("frecuencia", hz)
        assertEquals("Mezclador 48 kHz", textoRuta(ruta("MEZCLADOR", 48_000)))
        // Informes viejos con la ruta directa se siguen leyendo
        assertEquals("Directa 384 kHz", textoRuta(ruta("DIRECTA", 384_000)))
        assertEquals("Mezclador 48 kHz", textoRuta(ruta("MEZCLADOR", 48_000).put("alterna", true)))
        assertEquals(null, textoRuta(ruta("SIN_PLAN", 44_100)))
        assertEquals(null, textoRuta(null))
    }

    @Test
    fun remuestreoGuardadoSeLlevaASoxrAltaOMuyAlta() {
        val base = REMUESTREO_PREDETERMINADO
        assertEquals(base, soxrParaElPlan(base))
        val alta = base.copy(calidad = MotorNepantla.CalidadSoxr.ALTA, fase = MotorNepantla.FaseSoxr.MINIMA)
        assertEquals(alta, soxrParaElPlan(alta))
        val media = soxrParaElPlan(base.copy(calidad = MotorNepantla.CalidadSoxr.MEDIA, empinado = true))
        assertEquals(MotorNepantla.CalidadSoxr.MUY_ALTA, media.calidad)
        assertTrue(media.empinado)
        val ninguno = soxrParaElPlan(base.copy(tipo = MotorNepantla.TipoRemuestreo.NINGUNO, calidad = MotorNepantla.CalidadSoxr.ALTA))
        assertEquals(MotorNepantla.TipoRemuestreo.SOXR, ninguno.tipo)
        assertEquals(MotorNepantla.CalidadSoxr.MUY_ALTA, ninguno.calidad)
    }
}
