package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Nepantla 0.12.0 · corrección 5: al exportar, los nombres Bluetooth se cambian por el tipo
class PrivacidadDispositivosTest {
    private val nombres = mapOf("Audífonos de Ana" to "Bluetooth", "Ana \"Buds\"" to "Bluetooth")

    @Test
    fun cambia_el_nombre_en_texto_y_en_json() {
        assertEquals("Salida: Bluetooth (Android: «Bluetooth», tipo A2DP 8)",
            anonimizarNombres("Salida: Audífonos de Ana (Android: «Audífonos de Ana», tipo A2DP 8)", nombres))
        val j = JSONObject().put("nombre", "Ana \"Buds\"").put("mensaje", "Ana \"Buds\" conectado")
        val limpio = JSONObject(anonimizarNombres(j.toString(), nombres))
        assertEquals("Bluetooth", limpio.getString("nombre"))
        assertEquals("Bluetooth conectado", limpio.getString("mensaje"))
    }

    @Test
    fun los_nombres_usb_se_quedan() {
        val t = "FiiO KA3 · USB_DIADEMA · Android: «USB-Audio - EarPods»"
        assertEquals(t, anonimizarNombres(t, nombres))
    }

    @Test
    fun solo_los_tipos_bluetooth_y_protesis_son_personales() {
        assertTrue(8 in PrivacidadDispositivos.TIPOS_PERSONALES)   // A2DP
        assertTrue(26 in PrivacidadDispositivos.TIPOS_PERSONALES)  // BLE_HEADSET
        assertTrue(23 in PrivacidadDispositivos.TIPOS_PERSONALES)  // HEARING_AID
        assertFalse(ReglaSalida.USB_DIADEMA in PrivacidadDispositivos.TIPOS_PERSONALES)
        assertFalse(ReglaSalida.AUDIFONOS_CABLE in PrivacidadDispositivos.TIPOS_PERSONALES)
    }

    @Test
    fun sin_nombres_conocidos_el_informe_no_cambia() {
        val j = JSONObject().put("dispositivo", "FiiO KA3 · USB_DIADEMA (id 12)")
        assertEquals(j.toString(), PrivacidadDispositivos.json(j).toString())
    }
}
