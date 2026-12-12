package com.project.nepantla.sonda

import com.project.nepantla.sonda.mapeo.ParserPolitica
import com.project.nepantla.sonda.mapeo.PoliticaParseada
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserPoliticaTest {

    /** Lee "/vendor/etc/x.xml" desde src/test/resources/politica/vendor/etc/x.xml. */
    private fun leer(ruta: String): String? =
        javaClass.getResource("/politica$ruta")?.readText()

    private fun parsear(ruta: String = "/vendor/etc/audio_policy_configuration.xml"): PoliticaParseada =
        ParserPolitica(::leer).parsear(ruta)

    @Test
    fun modulosDelArchivoYDeLosIncludes() {
        val p = parsear()
        assertEquals("1.0", p.version)
        assertEquals(listOf("primary", "a2dp", "bluetooth", "r_submix"), p.modulos.map { it.nombre })
        // Cada módulo recuerda el archivo donde está declarado
        assertEquals("/vendor/etc/audio_policy_configuration.xml", p.modulos[0].archivo)
        assertEquals("/vendor/etc/a2dp_audio_policy_configuration.xml", p.modulos[1].archivo)
        assertEquals("/odm/etc/bluetooth_audio_policy_configuration.xml", p.modulos[2].archivo)
        assertEquals("/vendor/etc/r_submix_audio_policy_configuration.xml", p.modulos[3].archivo)
    }

    @Test
    fun includesRelativoAbsolutoAlternoYFaltante() {
        val p = parsear()
        val porHref = p.includes.associateBy { it.href }
        assertEquals("/vendor/etc/a2dp_audio_policy_configuration.xml", porHref.getValue("a2dp_audio_policy_configuration.xml").ruta)
        // No está junto al archivo principal: se encontró en /odm/etc
        assertEquals("/odm/etc/bluetooth_audio_policy_configuration.xml", porHref.getValue("bluetooth_audio_policy_configuration.xml").ruta)
        assertEquals("/vendor/etc/r_submix_audio_policy_configuration.xml", porHref.getValue("/vendor/etc/r_submix_audio_policy_configuration.xml").ruta)
        assertTrue(porHref.getValue("/vendor/etc/audio_policy_volumes.xml").leido)
        val faltante = porHref.getValue("usb_no_existe_audio_policy_configuration.xml")
        assertFalse(faltante.leido)
        assertNull(faltante.ruta)
        assertTrue(p.errores.any { it.contains("usb_no_existe") })
        assertEquals(
            setOf(
                "/vendor/etc/a2dp_audio_policy_configuration.xml",
                "/odm/etc/bluetooth_audio_policy_configuration.xml",
                "/vendor/etc/r_submix_audio_policy_configuration.xml",
                "/vendor/etc/audio_policy_volumes.xml",
            ),
            ParserPolitica(::leer).archivosIncluidos(p).toSet(),
        )
    }

    @Test
    fun mixPortDirectConVariosPerfiles() {
        val primary = parsear().modulos.first { it.nombre == "primary" }
        val direct = primary.mixPorts.first { it.nombre == "direct_pcm" }
        assertEquals("source", direct.role)
        assertEquals(listOf("AUDIO_OUTPUT_FLAG_DIRECT"), direct.flags)
        assertEquals(
            listOf("AUDIO_FORMAT_PCM_16_BIT", "AUDIO_FORMAT_PCM_8_24_BIT", "AUDIO_FORMAT_PCM_24_BIT_PACKED", "AUDIO_FORMAT_PCM_32_BIT"),
            direct.perfiles.map { it.formato },
        )
        // Espacios después de las comas
        assertEquals(listOf(32000, 44100, 48000, 64000, 88200, 96000, 128000, 176400, 192000), direct.perfiles[0].tasas)
        assertEquals(384000, direct.perfiles[3].tasas.last())
        assertEquals(listOf("AUDIO_CHANNEL_OUT_MONO", "AUDIO_CHANNEL_OUT_STEREO"), direct.perfiles[3].mascarasCanal)
    }

    @Test
    fun flagsSinFlagsYPerfilesDinamicos() {
        val primary = parsear().modulos.first { it.nombre == "primary" }
        val porNombre = primary.mixPorts.associateBy { it.nombre }
        assertEquals(listOf("AUDIO_OUTPUT_FLAG_FAST", "AUDIO_OUTPUT_FLAG_PRIMARY"), porNombre.getValue("primary output").flags)
        // Flags con espacios alrededor del "|"
        assertEquals(listOf("AUDIO_OUTPUT_FLAG_DIRECT", "AUDIO_OUTPUT_FLAG_MMAP_NOIRQ"), porNombre.getValue("mmap_no_irq_out").flags)
        // hifi_playback (la ruta del Quad DAC en el G8) no tiene flags ni perfiles
        assertTrue(porNombre.getValue("hifi_playback").flags.isEmpty())
        assertTrue(porNombre.getValue("hifi_playback").perfiles.isEmpty())
        // Perfil sin formato = dinámico
        val offload = porNombre.getValue("compress_passthrough")
        assertTrue(offload.perfiles.single().dinamico)
        assertTrue("AUDIO_OUTPUT_FLAG_COMPRESS_OFFLOAD" in offload.flags)
        // El mixPort comentado no aparece
        assertFalse("desactivado" in porNombre)
        val entrada = porNombre.getValue("primary input")
        assertEquals("sink", entrada.role)
        assertEquals(2, entrada.maxOpenCount)
        assertEquals(1, entrada.maxActiveCount)
    }

    @Test
    fun devicePortsRutasYConfiguracion() {
        val p = parsear()
        assertEquals("true", p.configuracionGlobal["speaker_drc_enabled"])
        val primary = p.modulos.first { it.nombre == "primary" }
        assertEquals(listOf("Earpiece", "Speaker"), primary.attachedDevices)
        assertEquals("Speaker", primary.defaultOutputDevice)
        val hdmi = primary.devicePorts.first { it.tagName == "HDMI" }
        assertEquals("AUDIO_DEVICE_OUT_AUX_DIGITAL", hdmi.tipo)
        assertEquals(listOf("AUDIO_FORMAT_AC3", "AUDIO_FORMAT_E_AC3"), hdmi.formatosCodificados)
        assertNull(primary.devicePorts.first { it.tagName == "Speaker" }.direccion)
        val audifonos = primary.rutas.first { it.sink == "Wired Headphones" }
        assertEquals("mix", audifonos.tipo)
        assertEquals(listOf("primary output", "deep_buffer", "direct_pcm", "hifi_playback", "mmap_no_irq_out"), audifonos.sources)
        val a2dp = p.modulos.first { it.nombre == "a2dp" }
        assertEquals("lhdc_a2dp", a2dp.devicePorts.single().direccion)
    }

    @Test
    fun xmlRotoNoTumbaElParser() {
        val p = parsear("/vendor/etc/roto_audio_policy_configuration.xml")
        assertTrue(p.modulos.isEmpty())
        assertTrue(p.errores.single().contains("XML inválido"))
        val faltante = parsear("/vendor/etc/no_existe.xml")
        assertTrue(faltante.errores.single().contains("no se pudo leer"))
    }

    @Test
    fun includeCiclicoNoSeRepite() {
        val archivos = mapOf(
            "/vendor/etc/a.xml" to """<audioPolicyConfiguration xmlns:xi="http://www.w3.org/2001/XInclude"><modules><xi:include href="b.xml"/></modules></audioPolicyConfiguration>""",
            "/vendor/etc/b.xml" to """<modules xmlns:xi="http://www.w3.org/2001/XInclude"><module name="b"/><xi:include href="a.xml"/></modules>""",
        )
        val p = ParserPolitica({ archivos[it] }).parsear("/vendor/etc/a.xml")
        assertEquals(listOf("b"), p.modulos.map { it.nombre })
    }

    @Test
    fun aJson() {
        val json = parsear().toJson()
        val direct = json.getJSONArray("modulos").getJSONObject(0).getJSONArray("mixPorts")
            .let { arr -> (0 until arr.length()).map { arr.getJSONObject(it) } }.first { it.getString("nombre") == "direct_pcm" }
        assertEquals(4, direct.getJSONArray("perfiles").length())
        assertNotNull(json.getJSONArray("modulos").getJSONObject(0).getJSONArray("routes"))
    }

    @Test
    fun normalizarRutas() {
        assertEquals("/vendor/etc/x.xml", ParserPolitica.normalizar("/vendor/etc/audio/../x.xml"))
        assertEquals("/vendor/etc/x.xml", ParserPolitica.normalizar("/vendor/etc/./x.xml"))
    }
}
