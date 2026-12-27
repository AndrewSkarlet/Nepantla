package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier

// 0.34.6: la salida por AudioTrack
class SalidaAudioTrackTest {
    // Una firma que no coincide compila en los dos lados y solo falla en el teléfono
    @Test
    fun las_firmas_que_usa_el_motor_son_las_de_la_clase() {
        val rust = File("../motor/src/salida/audiotrack.rs").readText()
        val pedidas = Regex("""jni_str!\("(\w+)"\),\s*jni_sig!\("([^"]+)"\)""").findAll(rust).map { it.groupValues[1] to it.groupValues[2] }.toSet()
        val clase = SalidaAudioTrack::class.java
        val hay = clase.declaredMethods.filter { Modifier.isPublic(it.modifiers) }.associate { it.name to it.parameterTypes.joinToString("", "(", ")") { p -> firma(p) } + firma(it.returnType) }
        assertEquals(setOf("abrir", "error", "datos", "trozo", "escribir", "cortes", "retraso", "pausar", "cerrar"), pedidas.map { it.first }.toSet())
        for ((nombre, firma) in pedidas) assertEquals(nombre, firma, hay[nombre])
        assertTrue(Modifier.isStatic(clase.getMethod("abrir", Int::class.java, Int::class.java, Int::class.java).modifiers))
        assertTrue("\"${clase.name.replace('.', '/')}\"" in rust)
    }

    private fun firma(c: Class<*>): String = when (c) {
        Void.TYPE -> "V"
        Int::class.java -> "I"
        Boolean::class.java -> "Z"
        else -> if (c.isArray) c.name.replace('.', '/') else "L${c.name.replace('.', '/')};"
    }

    @Test
    fun el_bufer_cabe_en_frames_completos_y_respeta_el_minimo_de_android() {
        // 120 ms a 48 kHz en float estéreo
        assertEquals(5_760 * 8, SalidaAudioTrack.bytesDeBufer(1_000, 48_000, 2))
        assertEquals(60_000, SalidaAudioTrack.bytesDeBufer(60_000, 48_000, 2))
        // 24 bits empacados: 6 bytes por frame
        assertEquals(40_002, SalidaAudioTrack.bytesDeBufer(40_000, 48_000, 3))
    }

    @Test
    fun los_enteros_de_24_y_32_bits_son_de_android_12() {
        assertEquals(listOf(true, true, false, false), (1..4).map { SalidaAudioTrack.codificacion(it, api = 30) != null })
        assertTrue((1..4).all { SalidaAudioTrack.codificacion(it, api = 31) != null })
        assertEquals(null, SalidaAudioTrack.codificacion(5, api = 36))
    }

    @Test
    fun el_plan_lleva_la_salida_y_cambiarla_obliga_a_reabrir() {
        val aaudio = ReglaSalida.plan(48_000, null)
        val clasica = aaudio.copy(audioTrack = true)
        assertFalse("audiotrack" in aaudio.aJson())
        assertTrue(JSONObject(clasica.aJson()).getBoolean("audiotrack"))
        assertFalse(clasica.mismaSalidaQue(aaudio))
    }

    // Lo que se ve es por donde sale de verdad, no lo elegido
    @Test
    fun el_panel_dice_por_donde_sale_y_usa_su_mezclador() {
        fun cadena(backend: String) = leerCadena(JSONObject("""{"backend": "$backend", "mezclador_hz": 44100, "frecuencia_entregada": 44100, "formato_entregado": "FLOTANTE_32"}"""))
        fun por(p: PanelSalida) = p.filas.first { it.etiqueta == "Por" }.core?.texto
        val clasica = panelSalida(cadena("AUDIOTRACK"), 48_000, false, null)
        assertEquals("AudioTrack", por(clasica))
        assertTrue(clasica.avisos.isEmpty())
        val nativa = panelSalida(cadena("AAUDIO_NATIVO"), 48_000, false, null)
        assertEquals("AAudio", por(nativa))
        assertTrue(nativa.avisos.single().contains("Android reconvierte"))
        // Directo al DAC: el mezclador de Android no convierte nada
        val usb = panelSalida(cadena("USB_EXCLUSIVO"), 48_000, true, "KT (USB exclusivo)")
        assertEquals("USB directo", por(usb))
        assertTrue(usb.avisos.isEmpty())
        assertEquals("44.1 kHz", usb.filas.first { it.etiqueta == "Frecuencia" }.salida?.texto)
        assertEquals("USB directo 96 kHz · KT", textoRuta(JSONObject().put("ruta", "USB_EXCLUSIVO").put("frecuencia", 96_000).put("dispositivo", "KT")))
    }
}
