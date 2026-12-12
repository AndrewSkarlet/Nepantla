package com.project.nepantla.sonda

import com.project.nepantla.sonda.informe.Privacidad
import com.project.nepantla.sonda.mapeo.Sistema
import org.junit.Assert.assertEquals
import org.junit.Test

class SistemaYPrivacidadTest {

    @Test
    fun getpropSoloLasPropiedadesDeAudio() {
        val texto = """
            [af.fast_track_multiplier]: [1]
            [persist.vendor.audio.hifi.enabled]: [true]
            [ro.board.platform]: [msmnile]
            [ro.serialno]: [LMG820UMd9c3ede2]
            [ro.vendor.audio.sdk.fluencetype]: [fluence]
            [ro.audio.monitorRotation]: [true]
            [vendor.audio.offload.buffer.size.kb]: [32]
            [ro.product.model]: [LM-G820]
            [ro.vendor.audiox.no]: [x]
        """.trimIndent()
        val filtradas = Sistema.filtrar(Sistema.parsearGetprop(texto))
        assertEquals(
            setOf(
                "af.fast_track_multiplier", "persist.vendor.audio.hifi.enabled", "ro.board.platform",
                "ro.vendor.audio.sdk.fluencetype", "ro.audio.monitorRotation", "vendor.audio.offload.buffer.size.kb",
            ),
            filtradas.keys,
        )
        assertEquals("msmnile", filtradas["ro.board.platform"])
    }

    @Test
    fun macEnmascarada() {
        assertEquals("XX:XX:XX:XX:EE:FF", Privacidad.enmascararMac("AA:BB:CC:DD:EE:FF"))
        assertEquals(
            "device: 0x80 addr XX:XX:XX:XX:9a:0b, name Audífonos",
            Privacidad.enmascararMac("device: 0x80 addr 00:1a:7d:da:9a:0b, name Audífonos"),
        )
        // Horas y números que no son MAC no se tocan
        assertEquals("12-10 09:33:57.229 0x8", Privacidad.enmascararMac("12-10 09:33:57.229 0x8"))
        assertEquals("XX-XX-XX-XX-EE-FF", Privacidad.enmascararMac("AA-BB-CC-DD-EE-FF"))
    }
}
