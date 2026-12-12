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

// Bloque 5a: formatos de la biblioteca frente a lo que lee Core
class FormatosBibliotecaTest {
    @Test
    fun cuenta_por_extension_y_marca_los_que_faltan() {
        val filas = resumenFormatos(
            listOf("a.flac", "b.FLAC", "c.dsf", "d.mp3", "e.ape", "f.dsf", "sin_extension"),
            setOf("flac", "mp3")
        )
        assertEquals(listOf("dsf", "(sin extensión)", "ape", "flac", "mp3"), filas.map { it.extension })
        assertEquals(FilaFormato("dsf", 2, false), filas[0])
        assertEquals(FilaFormato("flac", 2, true), filas.first { it.extension == "flac" })
        assertTrue(filas.first { it.extension == "mp3" }.soportado)
    }
}

// 0.12.0: el uso con que Android registró la pista (en el G8, las FAST quedan GAME)
class UsoAndroidTest {
    @Test
    fun texto_del_uso_reportado() {
        val g8 = JSONObject().put("uso", nombreUso(14)).put("contenido", nombreContenido(2)).put("dispositivo_id", 12)
        assertEquals("GAME / MUSIC (esta salida, id 12)", textoUsoAndroid(listOf(g8), 12))
        val otra = JSONObject().put("uso", nombreUso(1)).put("contenido", nombreContenido(2)).put("dispositivo_id", JSONObject.NULL)
        assertEquals("GAME / MUSIC (id 12) · MEDIA / MUSIC", textoUsoAndroid(listOf(g8, otra), 3))
        assertEquals("Sin reproducciones activas (en pausa o detenido)", textoUsoAndroid(emptyList(), null))
        assertEquals("USAGE_99", nombreUso(99))
    }
}
