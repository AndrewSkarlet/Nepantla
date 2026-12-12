package com.project.nepantla.sonda

import com.project.nepantla.sonda.informe.MixPortClave
import com.project.nepantla.sonda.mapeo.ParserPolitica
import com.project.nepantla.sonda.pruebas.ApiPrueba
import com.project.nepantla.sonda.pruebas.CapturaDump
import com.project.nepantla.sonda.pruebas.Combinacion
import com.project.nepantla.sonda.pruebas.ExtractorHilos
import com.project.nepantla.sonda.pruebas.FormatoPrueba
import com.project.nepantla.sonda.pruebas.ResultadoPrueba
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unión hilo ↔ mixPort por I/O handle y la sección de dop, hifi_playback y direct_pcm. */
class MixPortsClaveTest {
    private val flinger = javaClass.getResource("/dumpsys/flinger_g8.txt")!!.readText()
    /** Líneas reales de "dumpsys media.audio_policy" del G8 (perfiles cargados y outputs abiertos). */
    private val politicaDump = javaClass.getResource("/dumpsys/policy_g8.txt")!!.readText()
    private val politicas = listOf(
        ParserPolitica({ javaClass.getResource("/politica$it")?.readText() }).parsear("/vendor/etc/audio_policy_configuration.xml"),
    )

    @Test
    fun outputsYPerfilesDeAudioPolicy() {
        val outputs = ExtractorHilos.outputsPolitica(politicaDump)
        assertEquals(listOf(13, 21, 333), outputs.map { it.ioHandle })
        assertEquals("direct_pcm", outputs.last().mixPort)
        assertEquals(listOf("AUDIO_OUTPUT_FLAG_DIRECT", "AUDIO_OUTPUT_FLAG_DEEP_BUFFER"), outputs.last().flags)
        val perfiles = ExtractorHilos.perfilesPolitica(politicaDump).associateBy { it.nombre }
        // El G8 declara dop con DIRECT|DOP, pero Android solo reconoció DIRECT
        assertEquals(listOf("AUDIO_OUTPUT_FLAG_DIRECT"), perfiles.getValue("dop").flags)
        assertTrue(perfiles.getValue("hifi_playback").flags.isEmpty())
    }

    @Test
    fun hiloConSuMixPort() {
        // La captura de cada prueba: audio_flinger + marca + líneas "IOProfile name:" de audio_policy
        val captura = flinger + "\n" + ExtractorHilos.MARCA_POLITICA + "\n" +
            "  4. Port ID: 154; I/O handle: 269; IOProfile name:direct_pcm; Latency: 80; 0x0009 (AUDIO_OUTPUT_FLAG_DIRECT|AUDIO_OUTPUT_FLAG_DEEP_BUFFER)\n" +
            "  1. Port ID: 1; I/O handle: 13; IOProfile name:primary output; Latency: 60; 0x0006 (AUDIO_OUTPUT_FLAG_PRIMARY|AUDIO_OUTPUT_FLAG_FAST)"
        assertEquals("direct_pcm", ExtractorHilos.buscarConMixPort(captura, 833, null)!!.mixPort)
        // El MIXER AudioOut_D tiene I/O handle 13 = "primary output"
        assertEquals("primary output", ExtractorHilos.buscarConMixPort(captura, 841, null)!!.mixPort)
        // Sin la parte de audio_policy: hilo sí, mixPort no
        val sinPolitica = ExtractorHilos.buscarConMixPort(flinger, 833, null)!!
        assertEquals("DIRECT", sinPolitica.tipo)
        assertNull(sinPolitica.mixPort)
    }

    @Test
    fun seccionConPruebasQueLlegan() {
        val directo = prueba(0, ApiPrueba.AAUDIO, 384000, "direct_pcm")
        val track = prueba(1, ApiPrueba.AUDIOTRACK, 96000, "direct_pcm")
        val mezcla = prueba(2, ApiPrueba.AAUDIO, 48000, "primary output")
        val seccion = MixPortClave.de(politicas, politicaDump, listOf(directo, track, mezcla)).associateBy { it.nombre }
        assertEquals(MixPortClave.NOMBRES, seccion.keys.toList())
        val pcm = seccion.getValue("direct_pcm")
        assertTrue(pcm.llego)
        assertEquals(listOf(0, 1), pcm.pruebas.map { it.indice })
        assertEquals(4, pcm.definiciones.single().perfiles.size)
        val json = pcm.toJson()
        assertEquals(1, json.getJSONObject("porApi").getInt("aaudio"))
        assertEquals(1, json.getJSONObject("porApi").getInt("audiotrack"))
    }

    @Test
    fun seccionSinPruebasAnotaLasFlags() {
        val seccion = MixPortClave.de(politicas, politicaDump, listOf(prueba(0, ApiPrueba.AAUDIO, 48000, "deep_buffer")))
            .associateBy { it.nombre }
        val hifi = seccion.getValue("hifi_playback")
        assertFalse(hifi.llego)
        assertTrue(hifi.nota, hifi.nota.contains("sin flags (AUDIO_OUTPUT_FLAG_NONE)"))
        val pcm = seccion.getValue("direct_pcm")
        assertTrue(pcm.nota, pcm.nota.contains("La política pide AUDIO_OUTPUT_FLAG_DIRECT"))
        assertTrue(pcm.nota, pcm.nota.contains("Android lo cargó con AUDIO_OUTPUT_FLAG_DIRECT"))
        // dop no está en la política de ejemplo
        val dop = seccion.getValue("dop")
        assertFalse(dop.toJson().getBoolean("enPolitica"))
        assertEquals("No está en la política de este teléfono.", dop.nota)
    }

    @Test
    fun sinNivel2o3NoSeSabe() {
        val sinDump = ResultadoPrueba(0, Combinacion(ApiPrueba.AAUDIO, 48000, FormatoPrueba.I16, 1, 10), 3, "ok")
        val pcm = MixPortClave.de(politicas, null, listOf(sinDump)).first { it.nombre == "direct_pcm" }
        assertFalse(pcm.conDatos)
        assertNull(pcm.flagsCargadas)
        assertTrue(pcm.nota.startsWith("Sin nivel 2/3"))
    }

    private fun prueba(indice: Int, api: ApiPrueba, tasa: Int, mixPort: String): ResultadoPrueba {
        val hilo = ExtractorHilos.hilos(flinger).first().copy(tasa = tasa, mixPort = mixPort)
        val c = if (api == ApiPrueba.AAUDIO) Combinacion(api, tasa, FormatoPrueba.I32, 1, 10)
        else Combinacion(api, tasa, FormatoPrueba.I32, preferido = true)
        return ResultadoPrueba(
            indice, c, 3, "ok", captura = CapturaDump("", 40, true, true, null), hilo = hilo,
        )
    }
}
