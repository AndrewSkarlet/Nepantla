package com.project.nepantla.sonda

import com.project.nepantla.sonda.mapeo.DescriptoresUsb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DescriptoresUsbTest {
    @Test
    fun versionDeUac() {
        assertEquals("UAC1", DescriptoresUsb.versionUac(0x00))
        assertEquals("UAC2", DescriptoresUsb.versionUac(0x20))
        assertEquals("UAC3", DescriptoresUsb.versionUac(0x30))
    }

    @Test
    fun endpointIsocronoAsincrono() {
        // 0x05 = isócrono (01) + asíncrono (01 << 2), uso datos
        val a = DescriptoresUsb.atributosEndpoint(0x05)
        assertEquals("isócrono", a.getString("tipo"))
        assertEquals("asíncrono", a.getString("sincronia"))
        assertEquals("datos", a.getString("uso"))
        // 0x11 = isócrono, sin sincronía, realimentación
        assertEquals("realimentación", DescriptoresUsb.atributosEndpoint(0x11).getString("uso"))
        // 0x0D = isócrono síncrono
        assertEquals("síncrono", DescriptoresUsb.atributosEndpoint(0x0D).getString("sincronia"))
        // bulk: sin sincronía ni uso
        assertFalse(DescriptoresUsb.atributosEndpoint(0x02).has("sincronia"))
    }
}
