package com.project.nepantla

import com.project.nepantla.ReglaSalida.Perfil
import com.project.nepantla.ReglaSalida.Ruta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Nepantla 0.12.0 · bloque 2: regla del detector de salida, con los perfiles que
// anuncian los teléfonos medidos (docs/DumpsAudio)
class DetectorSalidaTest {
    private val estereo = listOf(0xC)
    private val mp3 = 9
    private val aacLc = 10

    // G8 con audífonos: direct_pcm + dop + offload + voip_rx (Android los entrega mezclados)
    private val g8 = listOf(
        Perfil(ReglaSalida.PCM_16, listOf(32_000, 48_000, 64_000, 88_200, 96_000, 128_000, 176_400, 192_000), estereo),
        Perfil(ReglaSalida.PCM_24_EMPACADO, listOf(32_000, 44_100, 48_000, 64_000, 88_200, 96_000, 128_000, 176_400, 192_000, 352_800, 384_000), estereo),
        Perfil(ReglaSalida.PCM_32, listOf(32_000, 44_100, 48_000, 64_000, 88_200, 96_000, 128_000, 176_400, 192_000, 352_800, 384_000), estereo),
        Perfil(ReglaSalida.PCM_32, listOf(176_400, 352_800), estereo), // dop
        Perfil(mp3, listOf(32_000, 44_100, 48_000), estereo),
        Perfil(ReglaSalida.PCM_16, listOf(8_000, 16_000, 32_000, 48_000), listOf(0x4, 0xC)) // voip_rx
    )

    // Motorola con EarPods USB: solo compress_offload es DIRECT (sin PCM)
    private val moto = listOf(
        Perfil(mp3, listOf(8_000, 44_100, 48_000), estereo),
        Perfil(aacLc, listOf(44_100, 48_000, 96_000), estereo)
    )

    @Test
    fun familiaPorFrecuenciaDelArchivo() {
        listOf(22_050, 44_100, 88_200, 176_400, 352_800).forEach { assertTrue("$it", ReglaSalida.esFamilia44(it)) }
        listOf(32_000, 48_000, 96_000, 192_000, 384_000).forEach { assertFalse("$it", ReglaSalida.esFamilia44(it)) }
    }

    // ---------- Bloque 3: plan para el motor ----------

    @Test
    fun planDirectaParaAudifonosConLasFrecuenciasAltasDelPerfil() {
        val p = ReglaSalida.plan(g8, 48_000, ReglaSalida.AUDIFONOS_CABLE, ReglaSalida.FrecuenciaDirecta.FIJA_384, "AUDIFONOS_CABLE")
        assertEquals(Ruta.DIRECTA, p.ruta)
        assertEquals(listOf(352_800, 384_000), p.directas)
        val j = org.json.JSONObject(p.aJson())
        assertEquals("DIRECTA", j.getString("ruta"))
        assertEquals("FIJA_384", j.getString("frecuencia_directa"))
        assertEquals(2, j.getJSONArray("directas").length())
        assertEquals(48_000, j.getInt("mezclador_hz"))
        assertEquals("AUDIFONOS_CABLE", j.getString("dispositivo"))
    }

    @Test
    fun planMezcladorEnAltavozYEnMotorola() {
        val altavoz = ReglaSalida.plan(g8, 48_000, ReglaSalida.ALTAVOZ, ReglaSalida.FrecuenciaDirecta.FIJA_384)
        assertEquals(Ruta.MEZCLADOR, altavoz.ruta)
        assertTrue(altavoz.directas.isEmpty())
        assertTrue(altavoz.motivo, "altavoz" in altavoz.motivo)
        val moto = ReglaSalida.plan(moto, 48_000, ReglaSalida.USB_DIADEMA, ReglaSalida.FrecuenciaDirecta.POR_FAMILIA)
        assertEquals(Ruta.MEZCLADOR, moto.ruta)
        assertEquals("POR_FAMILIA", org.json.JSONObject(moto.aJson()).getString("frecuencia_directa"))
        assertTrue(org.json.JSONObject(ReglaSalida.plan(null, null, null, ReglaSalida.FrecuenciaDirecta.FIJA_384).aJson()).isNull("mezclador_hz"))
    }

    @Test
    fun mismaSalidaIgnoraElNombreDelDispositivo() {
        val f = ReglaSalida.FrecuenciaDirecta.FIJA_384
        val a = ReglaSalida.plan(moto, 48_000, ReglaSalida.USB_DIADEMA, f, "USB_DIADEMA")
        val b = ReglaSalida.plan(moto, 48_000, ReglaSalida.ALTAVOZ, f, "BOCINA_INTERNA")
        assertTrue("mezclador a 48 kHz en los dos: no hace falta reabrir", a.mismaSalidaQue(b))
        val directa = ReglaSalida.plan(g8, 48_000, ReglaSalida.AUDIFONOS_CABLE, f)
        assertFalse(directa.mismaSalidaQue(ReglaSalida.plan(g8, 48_000, ReglaSalida.ALTAVOZ, f)))
        assertFalse(directa.mismaSalidaQue(ReglaSalida.plan(g8, 48_000, ReglaSalida.AUDIFONOS_CABLE, ReglaSalida.FrecuenciaDirecta.POR_FAMILIA)))
        assertFalse(directa.mismaSalidaQue(null))
    }

    @Test
    fun textoDeLaRutaActiva() {
        fun ruta(r: String, hz: Int, alterna: Boolean = false) =
            org.json.JSONObject().put("ruta", r).put("frecuencia", hz).put("alterna", alterna)
        assertEquals("Directa 384 kHz", textoRuta(ruta("DIRECTA", 384_000)))
        assertEquals("Directa 352.8 kHz", textoRuta(ruta("DIRECTA", 352_800)))
        assertEquals("Mezclador 48 kHz", textoRuta(ruta("MEZCLADOR", 48_000)))
        assertEquals("Mezclador 48 kHz · alterna", textoRuta(ruta("MEZCLADOR", 48_000, alterna = true)))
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
