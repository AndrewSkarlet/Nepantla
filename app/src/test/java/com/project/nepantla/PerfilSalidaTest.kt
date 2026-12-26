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

    // 0.34.4: el mezclador cambió de frecuencia después del sondeo
    @Test
    fun una_frecuencia_vieja_pide_otro_sondeo() {
        val plan = DetectorSalida.planDe(deteccion(null, hz = 48_000))
        assertEquals(48_000, hardware("ENTERO_16")!!.frecuenciaHz)
        assertTrue(frecuenciaVieja(plan, 96_000))
        assertTrue(frecuenciaVieja(plan, 44_100))
        assertFalse("ya coincide", frecuenciaVieja(plan, 48_000))
        assertFalse("Android 13 o anterior no lo dice", frecuenciaVieja(plan, null))
        assertFalse("una llamada", frecuenciaVieja(plan, 16_000))
        assertFalse("elegida a mano", frecuenciaVieja(plan.copy(frecuenciaFija = 44_100), 96_000))
        assertFalse("la de cada pista", frecuenciaVieja(plan.copy(frecuenciaPista = true), 96_000))
        assertFalse(frecuenciaVieja(null, 96_000))
    }

    // ----- El perfil por salida -----

    private val sistema = "16 · BP2A.250605"
    private fun formato(l: LibretaSalidas, d: DetectorSalida.Deteccion) =
        formatoDelHardware(l.de(d.tipoDispositivo, DetectorSalida.nombreMostrado(d)), d.formatoSondeo, d.perfil)

    // El sondeo pasó por otro mezclador (32 bits) y el flujo que suena va a 16: la siguiente apertura, a 16
    @Test
    fun el_flujo_real_corrige_al_sondeo() {
        val l = LibretaSalidas(sistema)
        val d = deteccion(hardware("ENTERO_32"))
        assertEquals(FormatoHardware("ENTERO_32", OrigenFormato.SONDEO), formato(l, d))
        val p = l.aprender(d, hardware("ENTERO_16"), 1_000)!!
        assertEquals("Audífonos USB · FiiO KA3", p.salida)
        assertEquals(FormatoHardware("ENTERO_16", OrigenFormato.FLUJO), formato(l, d))
        // Lo mismo otra vez no es noticia
        assertNull(l.aprender(d, hardware("ENTERO_16"), 2_000))
    }

    // Otro códec Bluetooth con el mismo nombre: el sondeo ya no dice lo de entonces, así que manda
    @Test
    fun si_el_sondeo_dice_otra_cosa_lo_aprendido_no_vale() {
        val l = LibretaSalidas(sistema)
        val bt = 8
        l.aprender(deteccion(hardware("ENTERO_32"), tipo = bt, nombre = "WH-1000XM4"), hardware("ENTERO_32"), 1)
        val ahora = deteccion(hardware("ENTERO_16"), tipo = bt, nombre = "WH-1000XM4")
        assertEquals(FormatoHardware("ENTERO_16", OrigenFormato.SONDEO), formato(l, ahora))
        // Sin sondeo sí vale lo último aprendido
        assertEquals(FormatoHardware("ENTERO_32", OrigenFormato.FLUJO), formato(l, deteccion(null, tipo = bt, nombre = "WH-1000XM4")))
    }

    @Test
    fun cada_salida_tiene_el_suyo() {
        val l = LibretaSalidas(sistema)
        l.aprender(deteccion(hardware("ENTERO_32")), hardware("ENTERO_16"), 1)
        assertNull(l.de(ReglaSalida.USB_DIADEMA, "EarPods"))
        assertNull(l.de(ReglaSalida.ALTAVOZ, "Altavoz"))
        assertNull(l.de(null, null))
        // El mismo DAC como dispositivo o como diadema
        assertEquals("ENTERO_16", l.de(ReglaSalida.USB_DISPOSITIVO, "FiiO KA3")!!.formato)
        // En cable y altavoz el nombre no cuenta
        assertEquals(claveSalida(ReglaSalida.DIADEMA_CABLE, "a"), claveSalida(ReglaSalida.AUDIFONOS_CABLE, null))
        assertEquals("Altavoz", nombreDeSalida(ReglaSalida.ALTAVOZ, "Altavoz"))
    }

    @Test
    fun no_aprende_de_un_flujo_que_no_dice_nada_de_esta_salida() {
        val l = LibretaSalidas(sistema)
        val d = deteccion(hardware("ENTERO_16"))
        assertNull(l.aprender(d, null, 1))
        assertNull(l.aprender(d, hardware(null), 1))
        assertNull(l.aprender(d, hardware("NO_RECONOCIDO_POR_AAUDIO"), 1))
        assertNull("todavía suena por el anterior", l.aprender(d, hardware("ENTERO_32", id = 9), 1))
        assertNull(l.de(d.tipoDispositivo, "FiiO KA3"))
    }

    @Test
    fun se_guarda_sin_frecuencia_y_otra_version_de_android_aprende_de_nuevo() {
        var archivo = ""
        val d = deteccion(hardware("ENTERO_32"))
        LibretaSalidas(sistema) { archivo = it }.aprender(d, hardware("ENTERO_16"), 7)
        assertFalse(archivo, "frecuencia" in archivo || "48000" in archivo)
        assertEquals("ENTERO_16", LibretaSalidas(sistema, archivo).de(d.tipoDispositivo, "FiiO KA3")!!.formato)
        val actualizado = LibretaSalidas("17 · otra", archivo)
        assertEquals(OrigenFormato.SONDEO, formato(actualizado, d).origen)
        assertEquals("se aprende otra vez aunque diga lo mismo", "17 · otra", actualizado.aprender(d, hardware("ENTERO_16"), 8)!!.sistema)
        // Un archivo dañado es como no tener ninguno
        for (malo in listOf(null, "", "no es json", "{}", "[]", """{"salidas":[null,{"clave":"x"},3]}""")) assertNull(LibretaSalidas(sistema, malo).de(d.tipoDispositivo, "FiiO KA3"))
    }

    @Test
    fun la_libreta_no_crece_sin_fin() {
        val l = LibretaSalidas(sistema)
        for (i in 0..LibretaSalidas.MAXIMO) l.aprender(deteccion(null, nombre = "DAC $i"), hardware("ENTERO_24_O_8_24"), i.toLong())
        assertNull("sale el más viejo", l.de(ReglaSalida.USB_DIADEMA, "DAC 0"))
        assertEquals(1L, l.de(ReglaSalida.USB_DIADEMA, "DAC 1")!!.aprendidoMs)
        assertEquals("ENTERO_24_O_8_24", l.de(ReglaSalida.USB_DIADEMA, "DAC ${LibretaSalidas.MAXIMO}")!!.formato)
    }

    // ----- Lo que se muestra -----

    @Test
    fun dice_quien_baja_los_bits() {
        fun h(f: String?) = FormatoHardware(f, OrigenFormato.FLUJO)
        assertTrue(quienBajaLosBits("ENTERO_16", h("ENTERO_16"))!!.startsWith("Core, a 16 bits: con dither"))
        for (f in listOf("FLOTANTE_32", "ENTERO_32", "ENTERO_24_EMPACADO")) assertEquals("Android, a 16 bits y sin dither", quienBajaLosBits(f, h("ENTERO_16")))
        assertEquals("Android, a 24 bits", quienBajaLosBits("FLOTANTE_32", h("ENTERO_24_O_8_24")))
        assertEquals("Nadie: la salida es de 24 bits", quienBajaLosBits("ENTERO_24_EMPACADO", h("ENTERO_24_O_8_24")))
        assertEquals("Nadie: la salida es de 32 bits", quienBajaLosBits("FLOTANTE_32", h("ENTERO_32")))
        assertNull("no se inventa", quienBajaLosBits("FLOTANTE_32", h(null)))
        assertNull("nada suena", quienBajaLosBits(null, h("ENTERO_16")))
    }

    @Test
    fun la_pestana_audio_muestra_lo_leido() {
        val p = panelSalida(null, 48_000, false, "FiiO KA3", leido = "ENTERO_24_O_8_24")
        assertEquals(ValorPanel("24 bits", detectado = true), p.filas[0].salida)
        // Avanzado con float en una salida de 16: se respeta y se avisa
        val cadena = leerCadena(JSONObject("""{"formato_pedido": "FLOTANTE_32", "formato_entregado": "FLOTANTE_32"}"""))
        assertTrue(panelSalida(cadena, 48_000, true, null, leido = "ENTERO_16").avisos.single().startsWith("32 float → 16 bits: Android reduce los bits sin el dither"))
        assertEquals("16 bits con dither: la salida es de 16 bits (leído del flujo que suena)",
            detalleBits(BitsSalida.AUTOMATICO, null, FormatoHardware("ENTERO_16", OrigenFormato.FLUJO)))
        assertEquals("32 float: la salida es de 32 bits (leído del sondeo)",
            detalleBits(BitsSalida.AUTOMATICO, g8, FormatoHardware("ENTERO_32", OrigenFormato.SONDEO)))
        assertEquals("Altavoz · 16 bits, leído del sondeo", textoPerfilSalida("Altavoz", FormatoHardware("ENTERO_16", OrigenFormato.SONDEO)))
        assertEquals("Altavoz · formato desconocido: Android no lo dice", textoPerfilSalida("Altavoz", FormatoHardware(null, OrigenFormato.SIN_DATO)))
    }

    @Test
    fun el_panel_y_los_informes_llevan_el_perfil() {
        val d = deteccion(hardware("ENTERO_32"), tipo = 8, nombre = "Audífonos de Ana")
        val p = jsonPerfilSalida(d, LibretaSalidas(sistema).aprender(d, hardware("ENTERO_16"), 1), "ENTERO_16")
        assertEquals(listOf("Bluetooth · Audífonos de Ana", "ENTERO_16", "leído del flujo que suena", "ENTERO_16", "ENTERO_32", "ENTERO_16"),
            filasPerfilSalida(p).take(6).map { it.second })
        assertTrue(filasPerfilSalida(null).all { it.second == "No disponible" })
        assertTrue(filasPerfilSalida(jsonPerfilSalida(null, null, null)).all { it.second == "No disponible" })
        val informe = InformeDiagnostico.aTexto(JSONObject().put("motor", JSONObject()).put("perfil_salida", p))
        assertTrue(informe, "Perfil de la salida: Bluetooth · Audífonos de Ana · ENTERO_16 (leído del flujo que suena)" in informe)
        assertTrue(informe, "  Baja los bits: Core, a 16 bits" in informe)
        // Al compartir, el nombre Bluetooth se cambia como en el resto del informe
        val oculto = anonimizarNombres(p.toString(), mapOf("Audífonos de Ana" to "Bluetooth"))
        assertFalse(oculto, "ana" in oculto.lowercase())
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
