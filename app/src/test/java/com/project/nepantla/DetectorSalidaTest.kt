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
        assertEquals(base, remuestreoParaElPlan(base))
        val alta = base.copy(calidad = MotorNepantla.CalidadSoxr.ALTA, fase = MotorNepantla.FaseSoxr.MINIMA)
        assertEquals(alta, remuestreoParaElPlan(alta))
        val media = remuestreoParaElPlan(base.copy(calidad = MotorNepantla.CalidadSoxr.MEDIA, empinado = true))
        assertEquals(MotorNepantla.CalidadSoxr.MUY_ALTA, media.calidad)
        assertTrue(media.empinado)
        val ninguno = remuestreoParaElPlan(base.copy(tipo = MotorNepantla.TipoRemuestreo.NINGUNO, calidad = MotorNepantla.CalidadSoxr.ALTA))
        assertEquals(MotorNepantla.TipoRemuestreo.SOXR, ninguno.tipo)
        assertEquals(MotorNepantla.CalidadSoxr.MUY_ALTA, ninguno.calidad)
    }

    // 0.15.0 #2: Rubato se respeta con plan (antes se cambiaba por SoXR)
    @Test
    fun rubatoSeRespetaConElPlan() {
        val fft = REMUESTREO_PREDETERMINADO.copy(tipo = MotorNepantla.TipoRemuestreo.RUBATO_FFT)
        assertEquals(fft, remuestreoParaElPlan(fft))
        val sinc = REMUESTREO_PREDETERMINADO.copy(tipo = MotorNepantla.TipoRemuestreo.RUBATO_SINC)
        assertEquals(sinc, remuestreoParaElPlan(sinc))
        assertEquals("""{"tipo":"RUBATO_FFT"}""", fft.aJson())
        assertEquals("""{"tipo":"RUBATO_SINC","longitud":256,"calidad":"MUY_ALTA"}""", sinc.aJson())
        // Lo guardado se lee igual
        assertEquals(MotorNepantla.TipoRemuestreo.RUBATO_SINC, leerRemuestreo("RUBATO_SINC", "MUY_ALTA", "LINEAL", false).tipo)
        // El predeterminado no cambia: SoXR muy alta, fase lineal
        assertEquals(MotorNepantla.TipoRemuestreo.SOXR, REMUESTREO_PREDETERMINADO.tipo)
        assertEquals(REMUESTREO_PREDETERMINADO, remuestreoParaElPlan(leerRemuestreo(null, null, null, false)))
        // El selector temporal ofrece los tres
        assertEquals(3, REMUESTREADORES_REPRODUCTOR.size)
    }

    // 0.15.0 #4: Sinc con los niveles de SoXR y 256 puntos (512 solo en Avanzado)
    @Test
    fun sincUsaLosNivelesDeSoxrY256Puntos() {
        val base = REMUESTREO_PREDETERMINADO.copy(tipo = MotorNepantla.TipoRemuestreo.RUBATO_SINC)
        val alta = remuestreoParaElPlan(base.copy(calidad = MotorNepantla.CalidadSoxr.ALTA, longitudSinc = 512))
        assertEquals(MotorNepantla.CalidadSoxr.ALTA, alta.calidad)
        assertEquals(256, alta.longitudSinc)
        assertEquals("""{"tipo":"RUBATO_SINC","longitud":256,"calidad":"ALTA"}""", alta.aJson())
        // Otra calidad (de SoXR) sube a muy alta
        assertEquals(MotorNepantla.CalidadSoxr.MUY_ALTA, remuestreoParaElPlan(base.copy(calidad = MotorNepantla.CalidadSoxr.MEDIA)).calidad)
        assertEquals(256, LONGITUD_SINC_PREDETERMINADA)
    }

    // 0.15.0 #4.2: la longitud de Sinc solo se respeta en la vista Avanzado
    @Test
    fun longitudDeSincSoloEnAvanzado() {
        val sinc512 = REMUESTREO_PREDETERMINADO.copy(tipo = MotorNepantla.TipoRemuestreo.RUBATO_SINC, longitudSinc = 512)
        assertEquals(256, remuestreoParaElPlan(sinc512).longitudSinc)
        assertEquals(512, remuestreoParaElPlan(sinc512, avanzado = true).longitudSinc)
        assertEquals(64, remuestreoParaElPlan(sinc512.copy(longitudSinc = 64), avanzado = true).longitudSinc)
        // Una longitud que no se ofrece vuelve a 256
        assertEquals(256, remuestreoParaElPlan(sinc512.copy(longitudSinc = 300), avanzado = true).longitudSinc)
        // Lo guardado se lee con su longitud
        assertEquals(512, leerRemuestreo("RUBATO_SINC", "MUY_ALTA", "LINEAL", false, 512).longitudSinc)
        assertEquals(256, leerRemuestreo("RUBATO_SINC", "MUY_ALTA", "LINEAL", false, 1000).longitudSinc)
        assertEquals(listOf(64, 128, 256, 512), LONGITUDES_SINC_AVANZADO)
    }

    // 0.15.0 #4: formato de salida. Solo el G8 con LineageOS mezcla en 16 bits (medido con la Sonda)
    @Test
    fun formatoDelMezclador() {
        assertTrue(ReglaSalida.mezcladorDe16Bits("LM-G820", "lineage_alphaplus-userdebug 14 AP2A.240905.003 e06c967f7b"))
        assertTrue(ReglaSalida.mezcladorDe16Bits("LM-G820N", "lineage_alphaplus-userdebug 14"))
        // El G8 con otra ROM no se midió: regla general (float)
        assertFalse(ReglaSalida.mezcladorDe16Bits("LM-G820", "QKQ1.200216.002"))
        // Los demás teléfonos, nunca
        assertFalse(ReglaSalida.mezcladorDe16Bits("motorola edge 60 fusion", "A171VCH.41-15"))
        assertFalse(ReglaSalida.mezcladorDe16Bits("Pixel 8", "lineage_shiba-userdebug 15"))
        assertFalse(ReglaSalida.mezcladorDe16Bits(null, null))
        // El plan lo lleva al motor: 16 bits en el G8, float en los demás
        val g8 = org.json.JSONObject(ReglaSalida.plan(48_000, ReglaSalida.AUDIFONOS_CABLE, mezclador16 = true).aJson())
        assertTrue(g8.getBoolean("bits_16"))
        assertFalse(g8.getBoolean("flotante"))
        val moto = ReglaSalida.plan(48_000, ReglaSalida.ALTAVOZ)
        val j = org.json.JSONObject(moto.aJson())
        assertFalse(j.getBoolean("bits_16"))
        assertTrue(j.getBoolean("flotante"))
        assertEquals("Float 32", moto.formato)
        // Cambiar de formato obliga a reabrir la salida
        assertFalse(moto.mismaSalidaQue(ReglaSalida.plan(48_000, ReglaSalida.ALTAVOZ, mezclador16 = true)))
    }
}
