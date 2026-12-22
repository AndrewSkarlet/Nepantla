package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.26.0: qué formato se entrega según lo que se leyó del hardware de cada salida
class PerfilSalidaTest {
    private val g8 = PerfilAudio("g8", "LG G8 con LineageOS", "LM-G820", "lineage", mezcladorBits = 16)

    private fun hardware(formato: String?, id: Int? = 3, canales: Int? = 2) = leerHardware(JSONObject()
        .put("dispositivo_id", id ?: JSONObject.NULL)
        .put("hardware", JSONObject().put("frecuencia", 48_000).put("formato", formato ?: JSONObject.NULL).put("canales", canales ?: JSONObject.NULL)))

    private fun deteccion(sondeo: LecturaHardware?, telefono: PerfilAudio? = null, tipo: Int = ReglaSalida.USB_DIADEMA, nombre: String = "FiiO KA3", id: Int = 3, hz: Int = 48_000) =
        DetectorSalida.Deteccion(36, JSONObject().put("id", id).put("nombre_mostrado", nombre).put("tipo_codigo", tipo), tipo, 48_000, hz, 192, telefono, sondeo)

    @Test
    fun una_salida_de_16_bits_lleva_dither_aunque_el_telefono_no_tenga_perfil() {
        val p = DetectorSalida.planDe(deteccion(hardware("ENTERO_16")))
        assertTrue(p.bits16)
        assertFalse(p.flotante)
        assertTrue(p.motivo, "16 bits (leído del sondeo)" in p.motivo)
    }

    @Test
    fun las_demas_van_en_float() {
        for (f in listOf("ENTERO_24_O_8_24", "ENTERO_32", "FLOTANTE_32")) {
            val p = DetectorSalida.planDe(deteccion(hardware(f)))
            assertTrue(f, p.flotante && !p.bits16 && !p.bits24)
        }
    }

    // El perfil del G8 dice 16 bits para todo el teléfono: un DAC USB que abre a 32 va en float
    @Test
    fun lo_leido_gana_sobre_el_perfil_del_telefono() {
        assertTrue(DetectorSalida.planDe(deteccion(hardware("ENTERO_32"), g8)).flotante)
        assertTrue(DetectorSalida.planDe(deteccion(hardware("ENTERO_16"), g8)).bits16)
    }

    // Android 13 o anterior, un formato que AAudio no reconoce o un sondeo que no abrió: como hasta ahora
    @Test
    fun sin_lectura_vale_el_perfil_del_telefono_y_si_no_hay_float() {
        for (sondeo in listOf(null, hardware(null, canales = null), hardware("NO_RECONOCIDO_POR_AAUDIO"))) {
            assertTrue(DetectorSalida.planDe(deteccion(sondeo, g8)).bits16)
            assertEquals(OrigenFormato.PERFIL_TELEFONO, DetectorSalida.formatoDe(deteccion(sondeo, g8)).origen)
            assertTrue(DetectorSalida.planDe(deteccion(sondeo)).flotante)
            assertEquals(FormatoHardware(null, OrigenFormato.SIN_DATO), DetectorSalida.formatoDe(deteccion(sondeo)))
        }
    }

    // Al cambiar de dispositivo el sondeo pudo ir todavía por el anterior: no dice nada de este
    @Test
    fun un_sondeo_de_otro_dispositivo_no_cuenta() {
        assertNull(deteccion(hardware("ENTERO_16", id = 9)).formatoSondeo)
        assertEquals("ENTERO_16", deteccion(hardware("ENTERO_16", id = 0)).formatoSondeo)
        assertEquals("ENTERO_16", deteccion(hardware("ENTERO_16", id = null)).formatoSondeo)
    }

    // Lo elegido en Avanzado manda, y la frecuencia es siempre la del sondeo
    @Test
    fun avanzado_manda_y_la_frecuencia_es_la_leida() {
        val plan = DetectorSalida.planDe(deteccion(hardware("ENTERO_16"), hz = 96_000))
        assertEquals(96_000, plan.mezcladorHz)
        assertNull(plan.frecuenciaFija)
        fun con(b: BitsSalida, modo: ModoAudio = ModoAudio.AVANZADO) = planDelModo(plan, modo, b, FRECUENCIA_AUTOMATICA, REMUESTREO_PREDETERMINADO)
        assertTrue(con(BitsSalida.AUTOMATICO).bits16)
        assertTrue(con(BitsSalida.F32).flotante)
        assertTrue(con(BitsSalida.B24).bits24)
        assertTrue("fuera de Avanzado no cuenta lo elegido ahí", con(BitsSalida.F32, ModoAudio.AUTOMATICO).bits16)
    }
}
