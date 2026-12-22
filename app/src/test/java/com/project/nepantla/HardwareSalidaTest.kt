package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.25.0: lo que usa el hardware (Android 14 o posterior), aparte de lo pedido y lo aceptado, del
// flujo que suena y del sondeo. Las fotos son como las de Sesion::foto y Sondeo::a_json del motor.
class HardwareSalidaTest {
    private fun foto(hardware: String, hardwareSondeo: String) = JSONObject("""
        {"sesion": 7, "estado": "REPRODUCIENDO",
         "salida": {"backend": "AAudio nativo", "dispositivo_id": 3, "frecuencia_solicitada": 44100, "frecuencia_aceptada": 44100,
                    "formato_solicitado": "FLOTANTE_32", "formato_aceptado": "FLOTANTE_32", "canales_aceptados": 2,
                    "modo_rendimiento": "BAJA_LATENCIA", "hardware": $hardware},
         "ultimo_sondeo": {"frecuencia": 48000, "modo_rendimiento": "NINGUNO", "dispositivo_id": 3, "hardware": $hardwareSondeo}}
    """.trimIndent())

    private val android14 = foto("""{"frecuencia": 48000, "formato": "ENTERO_16", "canales": 2}""",
        """{"frecuencia": 96000, "formato": "ENTERO_24_O_8_24", "canales": 2}""")
    private val android13 = """{"frecuencia": null, "formato": null, "canales": null}""".let { foto(it, it) }

    private fun instantanea(foto: JSONObject?) = InstantaneaAudio.desdeNepantla(foto, "1.0.0", null) { if (it == 3) "Altavoz" else null }

    @Test
    fun el_panel_separa_lo_pedido_lo_aceptado_y_el_hardware() {
        val i = instantanea(android14)
        val salida = i.getJSONObject("salida")
        assertEquals(44100, salida.getInt("frecuencia_solicitada_hz"))
        assertEquals(44100, salida.getInt("frecuencia_aceptada_hz"))
        assertEquals("FLOTANTE_32", salida.getString("formato_aceptado"))
        assertEquals(listOf("Frecuencia" to "48 kHz (48000 Hz)", "Formato" to "ENTERO_16", "Canales" to "2",
            "Rendimiento del flujo" to "BAJA_LATENCIA", "Dispositivo" to "Altavoz (id 3)"), filasHardware(i.getJSONObject("hardware")))
        assertEquals(listOf("Frecuencia" to "96 kHz (96000 Hz)", "Formato" to "ENTERO_24_O_8_24", "Canales" to "2",
            "Rendimiento del flujo" to "NINGUNO", "Dispositivo" to "Altavoz (id 3)"), filasHardware(i.getJSONObject("hardware_sondeo")))
    }

    @Test
    fun antes_de_android_14_dice_no_disponible() {
        val i = instantanea(android13)
        for (seccion in listOf("hardware", "hardware_sondeo")) {
            val filas = filasHardware(i.getJSONObject(seccion)).toMap()
            for (fila in listOf("Frecuencia", "Formato", "Canales")) assertEquals("$seccion: $fila", "No disponible", filas[fila])
        }
        // Lo demás de la salida no depende de esto
        assertEquals(44100, i.getJSONObject("salida").getInt("frecuencia_aceptada_hz"))
        assertTrue(filasHardware(instantanea(null).getJSONObject("hardware")).all { it.second == "No disponible" })
    }

    @Test
    fun sin_sesion_se_ve_el_sondeo() {
        val sinSesion = JSONObject().put("estado", "INACTIVO").put("ultimo_sondeo", android14.getJSONObject("ultimo_sondeo"))
        assertEquals(96000, instantanea(sinSesion).getJSONObject("hardware_sondeo").getInt("frecuencia_hz"))
    }

    @Test
    fun la_grabacion_exportada_lo_trae_en_el_json_y_en_el_texto() {
        val informe = InformeReproduccion.ensamblar(JSONObject(), instantanea(android13), emptySequence(), instantanea(android14), JSONObject())
        val j = InformeReproduccion.paraCompartir(InformeReproduccion.migrar(JSONObject(informe.toString(2))), incluirNombres = false)
        assertEquals("ENTERO_16", j.getJSONObject("instantanea_final").getJSONObject("hardware").getString("formato"))
        val lineas = InformeReproduccion.aTexto(j).lines()
        val delFlujo = lineas.filter { it.startsWith("hardware: ") }
        assertEquals(2, delFlujo.size)
        assertTrue(delFlujo[0], delFlujo[0].contains("frecuencia_hz=No disponible"))
        assertTrue(delFlujo[1], delFlujo[1].contains("frecuencia_hz=48000") && delFlujo[1].contains("formato=ENTERO_16"))
        assertEquals(2, lineas.count { it.startsWith("hardware_sondeo: ") })
    }

    @Test
    fun el_informe_del_motor_tambien() {
        fun texto(foto: JSONObject) = InformeDiagnostico.aTexto(JSONObject().put("motor", foto))
        val nuevo = texto(android14)
        assertTrue(nuevo, nuevo.contains("  Frecuencia pedida 44100 Hz · aceptada 44100 Hz\n"))
        assertTrue(nuevo, nuevo.contains("  Flujo que suena: 48000 Hz · ENTERO_16 · 2 canales (rendimiento BAJA_LATENCIA, dispositivo 3)\n"))
        assertTrue(nuevo, nuevo.contains("  Sondeo: 96000 Hz · ENTERO_24_O_8_24 · 2 canales (rendimiento NINGUNO, dispositivo 3)\n"))
        val viejo = texto(android13)
        assertTrue(viejo, viejo.contains("  Flujo que suena: No disponible\n") && viejo.contains("  Sondeo: No disponible\n"))
        // Un informe de antes de la 0.25.0 no trae nada de esto y se lee igual
        val antiguo = texto(JSONObject().put("salida", JSONObject().put("backend", "AAudio nativo")))
        assertTrue(antiguo, antiguo.contains("  Flujo que suena: No disponible\n"))
        assertFalse(antiguo.contains("null"))
    }
}
