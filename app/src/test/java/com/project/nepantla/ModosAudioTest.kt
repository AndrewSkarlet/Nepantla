package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.15.0 #5: modos de salida y los textos que salen de la cadena real del motor
class ModosAudioTest {
    // Lo que manda el motor en la foto (Sesion::cadena)
    private fun cadena(
        tipo: String = "SOXR", calidad: String? = "MUY_ALTA", bits: Int? = 64, estado: String = "ACTIVO",
        pedido: String = "FLOTANTE_32", entregado: String = "FLOTANTE_32", hz: Int = 48_000,
        longitud: Int? = null, codecFloat32: Boolean = false
    ): CadenaCore = leerCadena(JSONObject("""
        {"proceso_bits":64,
         "fuente":{"formato_muestra":${if (codecFloat32) "null" else "\"ENTERO_16\""},"codec_float32":$codecFloat32},
         "remuestreo":{"estado":"$estado","solicitado":{"tipo":"$tipo"${calidad?.let { ",\"calidad\":\"$it\"" } ?: ""}${longitud?.let { ",\"longitud\":$it" } ?: ""}},
                       "bits":${bits ?: "null"},"entrada_hz":44100,"salida_hz":$hz},
         "formato_pedido":"$pedido","formato_entregado":"$entregado","frecuencia_entregada":$hz}
    """.trimIndent()))!!

    @Test
    fun automatico_el_texto_de_ejemplo_sale_de_la_cadena() {
        assertEquals(
            "Procesado interno a 64 bits · Ajustado al dispositivo · Entregando: 32 float, 48 kHz · Remuestrado por SoXR automático Muy alto",
            textoResumenCadena(ModoAudio.AUTOMATICO, cadena())
        )
    }

    @Test
    fun con_soxr_alta_dice_que_el_remuestreo_es_de_32_bits() {
        val t = textoResumenCadena(ModoAudio.MANUAL, cadena(calidad = "ALTA", bits = 32))!!
        assertTrue(t, t.startsWith("Procesado interno a 64 bits, remuestreo a 32 bits"))
        assertTrue(t, "Remuestrado por SoXR Alto" in t)
        assertFalse("en Manual no dice «ajustado» ni «automático»", "Ajustado" in t || "automático" in t)
    }

    @Test
    fun rubato_sin_remuestreo_y_codec_con_perdida() {
        assertTrue(textoResumenCadena(ModoAudio.MANUAL, cadena(tipo = "RUBATO_FFT", calidad = null))!!.endsWith("Remuestrado por Rubato FFT"))
        assertTrue(textoResumenCadena(ModoAudio.AVANZADO, cadena(tipo = "RUBATO_SINC", calidad = "ALTA", longitud = 512))!!
            .endsWith("Remuestrado por Rubato Sinc Alto · 512 puntos"))
        // 256 puntos es lo normal: no se dice
        assertTrue(textoResumenCadena(ModoAudio.MANUAL, cadena(tipo = "RUBATO_SINC", longitud = 256))!!.endsWith("Rubato Sinc Muy alto"))
        assertTrue(textoResumenCadena(ModoAudio.AUTOMATICO, cadena(estado = "NO_NECESARIO", bits = null))!!
            .endsWith("Sin remuestrear (ya está a 48 kHz)"))
        assertTrue("Fuente en float 32 (códec con pérdida)" in textoResumenCadena(ModoAudio.AUTOMATICO, cadena(codecFloat32 = true))!!)
        // En el G8: 16 bits
        assertTrue("Entregando: 16 bits, 48 kHz" in textoResumenCadena(ModoAudio.AUTOMATICO, cadena(pedido = "ENTERO_16", entregado = "ENTERO_16"))!!)
        // Sin canción: nada que decir
        assertNull(textoResumenCadena(ModoAudio.AUTOMATICO, null))
    }

    // Lo que manda el motor por archivo: lo comprueba allá la_cadena_dice_que_fuentes_tienen_perdida
    @Test
    fun flac_y_alac_no_dicen_con_perdida() {
        val fuentes = JSONObject(java.io.File("../motor/pruebas/diagnostico/fuentes.json").readText())
        for ((archivo, conPerdida) in mapOf("flac10s.flac" to false, "alac24.m4a" to false, "opus.mka" to true, "corto.mp3" to true)) {
            val c = leerCadena(JSONObject().put("proceso_bits", 64).put("fuente", fuentes.getJSONObject(archivo)))
            val t = textoResumenCadena(ModoAudio.AUTOMATICO, c)!!
            assertEquals("$archivo: $t", conPerdida, "con pérdida" in t)
        }
    }

    @Test
    fun panel_sin_diferencias_no_avisa() {
        val p = panelSalida(cadena(), mezcladorDetectado = 48_000, mezclador16 = false, dispositivo = "Altavoz")
        assertEquals(listOf("Formato", "Frecuencia", "Por"), p.filas.map { it.etiqueta })
        assertEquals("32 float", p.filas[0].core!!.texto)
        // El formato del mezclador no se inventa
        assertEquals("No se puede leer sin Shizuku o root", p.filas[0].salida!!.texto)
        assertFalse(p.filas[0].salida!!.detectado)
        // La frecuencia del mezclador la reporta Android: detectada
        assertEquals("48 kHz", p.filas[1].salida!!.texto)
        assertTrue(p.filas[1].salida!!.detectado)
        assertFalse(p.filas[1].core!!.detectado)
        assertEquals("Altavoz", p.filas[2].salida!!.texto)
        assertTrue(p.avisos.isEmpty())
    }

    @Test
    fun panel_avisa_cuando_android_reconvierte() {
        // Core entrega 44.1 kHz y el mezclador está a 48 kHz
        val p = panelSalida(cadena(hz = 44_100), mezcladorDetectado = 48_000, mezclador16 = false, dispositivo = null)
        assertEquals(listOf("44.1 kHz → 48 kHz: Android reconvierte la frecuencia (detectado)"), p.avisos)
        // G8: float hacia un mezclador de 16 bits
        val g8 = panelSalida(cadena(), mezcladorDetectado = 48_000, mezclador16 = true, dispositivo = null)
        assertEquals("16 bits (perfil medido)", g8.filas[0].salida!!.texto)
        assertTrue(g8.filas[0].salida!!.detectado)
        assertTrue(g8.avisos.single().startsWith("32 float → 16 bits"))
        // Lo normal en el G8: 16 → 16, sin aviso
        assertTrue(panelSalida(cadena(pedido = "ENTERO_16", entregado = "ENTERO_16"), 48_000, true, null).avisos.isEmpty())
        // Android no aceptó float (respaldo, #4.1)
        val degradado = panelSalida(cadena(entregado = "ENTERO_32"), 48_000, false, null)
        assertEquals(listOf("Android no aceptó 32 float: Core entrega 32 bits"), degradado.avisos)
        // Sin canción: la columna de Core vacía, la de Android con lo detectado
        val vacio = panelSalida(null, 48_000, false, "Altavoz")
        assertNull(vacio.filas[0].core)
        assertEquals("48 kHz", vacio.filas[1].salida!!.texto)
        assertTrue(vacio.avisos.isEmpty())
    }

    @Test
    fun el_ahorro_solo_baja_soxr_muy_alta() {
        val calido = REMUESTREO_PREDETERMINADO.copy(fase = MotorNepantla.FaseSoxr.MINIMA)
        assertEquals("la fase se queda", calido.copy(calidad = MotorNepantla.CalidadSoxr.ALTA), conAhorro(calido, true))
        assertEquals(calido, conAhorro(calido, false))
        for (otro in listOf(
            calido.copy(calidad = MotorNepantla.CalidadSoxr.MEDIA),
            calido.copy(tipo = MotorNepantla.TipoRemuestreo.RUBATO_SINC), calido.copy(tipo = MotorNepantla.TipoRemuestreo.NINGUNO)
        )) assertEquals(otro, conAhorro(otro, true))
    }

    @Test
    fun remuestreo_segun_el_modo() {
        val elegido = REMUESTREO_PREDETERMINADO.copy(
            tipo = MotorNepantla.TipoRemuestreo.RUBATO_SINC, calidad = MotorNepantla.CalidadSoxr.ALTA, longitudSinc = 512
        )
        // Automático: SoXR Muy alta, sin importar lo elegido
        assertEquals(REMUESTREO_PREDETERMINADO, remuestreoDelModo(ModoAudio.AUTOMATICO, elegido))
        // Manual: el remuestreador y su nivel; Sinc con 256 puntos
        val manual = remuestreoDelModo(ModoAudio.MANUAL, elegido)
        assertEquals(MotorNepantla.TipoRemuestreo.RUBATO_SINC, manual.tipo)
        assertEquals(MotorNepantla.CalidadSoxr.ALTA, manual.calidad)
        assertEquals(256, manual.longitudSinc)
        // Avanzado: todo lo elegido
        assertEquals(512, remuestreoDelModo(ModoAudio.AVANZADO, elegido).longitudSinc)
        // Manual con SoXR: fase y filtro son de Avanzado
        val soxr = REMUESTREO_PREDETERMINADO.copy(calidad = MotorNepantla.CalidadSoxr.ALTA, fase = MotorNepantla.FaseSoxr.MINIMA, empinado = true)
        assertEquals(REMUESTREO_PREDETERMINADO.copy(calidad = MotorNepantla.CalidadSoxr.ALTA), remuestreoDelModo(ModoAudio.MANUAL, soxr))
        assertEquals(soxr, remuestreoDelModo(ModoAudio.AVANZADO, soxr))
    }

    // ---------- #6: Avanzado ----------

    private val planBase = ReglaSalida.plan(48_000, ReglaSalida.ALTAVOZ)

    @Test
    fun bits_y_frecuencia_cambian_el_plan_con_o_sin_opciones_avanzadas() {
        val r = REMUESTREO_PREDETERMINADO
        val av = { b: BitsSalida, hz: Int -> org.json.JSONObject(planDelModo(planBase, b, hz, r).aJson()) }
        // Automáticos: el plan del detector (float fuera del G8)
        assertEquals(planBase, planDelModo(planBase, BitsSalida.AUTOMATICO, FRECUENCIA_AUTOMATICA, r))
        assertTrue(av(BitsSalida.B16, 0).getBoolean("bits_16"))
        av(BitsSalida.B32, 0).let { assertFalse(it.getBoolean("bits_16")); assertFalse(it.getBoolean("flotante")) }
        assertTrue(av(BitsSalida.F32, 0).getBoolean("flotante"))
        assertTrue(av(BitsSalida.PISTA, 0).getBoolean("bits_pista"))
        assertEquals(96_000, av(BitsSalida.AUTOMATICO, 96_000).getInt("frecuencia_fija"))
        assertTrue(av(BitsSalida.AUTOMATICO, FRECUENCIA_PISTA).getBoolean("frecuencia_pista"))
        assertFalse(av(BitsSalida.AUTOMATICO, 0).has("frecuencia_fija"))
        // Cambiar bits o frecuencia obliga a reabrir la salida
        assertFalse(planBase.mismaSalidaQue(planDelModo(planBase, BitsSalida.AUTOMATICO, 96_000, r)))
    }

    // Lo que se ve en Sonido tiene que valer: con el modo de fábrica, elegirlo reabre la salida con lo pedido
    @Test
    fun lo_elegido_vale_en_el_modo_de_fabrica() {
        assertEquals(ModoAudio.AUTOMATICO, AjustesAudio.modoAudio)
        val antes = AjustesAudio.huellaSalida()
        try {
            AjustesAudio.cambiarBitsSalida(BitsSalida.B24)
            AjustesAudio.cambiarFrecuenciaSalida(96_000)
            val p = JSONObject(AjustesAudio.planConAjustes(planBase).aJson())
            assertTrue(p.getBoolean("bits_24"))
            assertEquals(96_000, p.getInt("frecuencia_fija"))
            assertFalse(antes == AjustesAudio.huellaSalida())
        } finally {
            AjustesAudio.cambiarBitsSalida(BitsSalida.AUTOMATICO)
            AjustesAudio.cambiarFrecuenciaSalida(FRECUENCIA_AUTOMATICA)
        }
    }

    @Test
    fun la_fila_de_sonido_dice_lo_elegido() {
        assertEquals("Automáticos", resumenDeBitsYFrecuencia(BitsSalida.AUTOMATICO, FRECUENCIA_AUTOMATICA))
        assertEquals("${BitsSalida.B24.titulo} · 96 kHz", resumenDeBitsYFrecuencia(BitsSalida.B24, 96_000))
        assertEquals("Bits automáticos · la frecuencia de cada pista", resumenDeBitsYFrecuencia(BitsSalida.AUTOMATICO, FRECUENCIA_PISTA))
    }

    // 0.24.0: «24 bits» llega al motor como bits_24, también en un teléfono con mezclador de 16
    @Test
    fun veinticuatro_bits_llegan_al_plan_del_motor() {
        for (base in listOf(planBase, planBase.copy(bits16 = true, flotante = false))) {
            val p = planDelModo(base, BitsSalida.B24, FRECUENCIA_AUTOMATICA, REMUESTREO_PREDETERMINADO)
            val j = JSONObject(p.aJson())
            assertEquals(listOf(true, false, false), listOf("bits_24", "bits_16", "flotante").map { j.getBoolean(it) })
            assertEquals("Entero 24", p.formato)
            assertFalse("cambiar a 24 bits reabre la salida", p.mismaSalidaQue(base))
        }
        assertFalse(JSONObject(planBase.aJson()).has("bits_24"))
        // Lo que dice el motor, y el aviso si Android no lo abre
        val c = leerCadena(JSONObject("""{"proceso_bits":64,"formato_pedido":"ENTERO_24_EMPACADO","formato_entregado":"FLOTANTE_32"}"""))
        assertEquals(listOf("Android no aceptó 24 bits: Core entrega 32 float"), panelSalida(c, 48_000, false, null).avisos)
    }

    @Test
    fun remuestreador_desactivado_sigue_la_frecuencia_de_la_pista() {
        val ninguno = REMUESTREO_PREDETERMINADO.copy(tipo = MotorNepantla.TipoRemuestreo.NINGUNO)
        val p = planDelModo(planBase, BitsSalida.AUTOMATICO, 96_000, ninguno)
        assertTrue("Desactivado gana sobre la frecuencia fija", p.frecuenciaPista)
        // Solo Avanzado lo permite; en Manual pasa a SoXR Muy alta
        assertEquals(MotorNepantla.TipoRemuestreo.NINGUNO, remuestreoParaElPlan(ninguno, avanzado = true).tipo)
        assertEquals(MotorNepantla.TipoRemuestreo.SOXR, remuestreoParaElPlan(ninguno).tipo)
        assertEquals("""{"tipo":"NINGUNO"}""", ninguno.aJson())
        assertEquals(4, REMUESTREADORES_AVANZADO.size)
    }

    @Test
    fun avanzado_permite_todas_las_calidades_de_soxr() {
        val media = REMUESTREO_PREDETERMINADO.copy(calidad = MotorNepantla.CalidadSoxr.MEDIA)
        assertEquals(MotorNepantla.CalidadSoxr.MEDIA, remuestreoDelModo(ModoAudio.AVANZADO, media).calidad)
        assertEquals(MotorNepantla.CalidadSoxr.MUY_ALTA, remuestreoDelModo(ModoAudio.MANUAL, media).calidad)
        assertTrue(textoResumenCadena(ModoAudio.AVANZADO, cadena(calidad = "MEDIA", bits = 32))!!.endsWith("Remuestrado por SoXR Medio"))
    }

    @Test
    fun solo_se_ofrece_lo_que_funciona() {
        // 24 bits: el motor lo entrega desde la 0.24.0
        assertTrue(BitsSalida.B24.disponible)
        assertEquals(BitsSalida.B24, BitsSalida.desdeClave("B24"))
        assertEquals(BitsSalida.F32, BitsSalida.desdeClave("F32"))
        // 0.34.6: las dos salidas. Sin nada guardado, o con algo raro, AAudio
        assertTrue(BackendSalida.entries.all { it.disponible })
        assertEquals(BackendSalida.AUDIOTRACK, BackendSalida.desdeClave("AUDIOTRACK"))
        assertEquals(listOf(BackendSalida.AAUDIO, BackendSalida.AAUDIO), listOf(null, "USB").map(BackendSalida::desdeClave))
        // Frecuencias: las que el motor convierte, hasta 384 kHz
        assertEquals(listOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000, 352_800, 384_000), FRECUENCIAS_AVANZADO)
        assertEquals(FRECUENCIA_AUTOMATICA, frecuenciaValida(12_345))
        assertEquals(FRECUENCIA_PISTA, frecuenciaValida(FRECUENCIA_PISTA))
        assertEquals(96_000, frecuenciaValida(96_000))
    }

    @Test
    fun panel_avisa_si_android_no_abrio_la_frecuencia_pedida() {
        val c = leerCadena(JSONObject("""{"proceso_bits":64,"formato_pedido":"FLOTANTE_32","formato_entregado":"FLOTANTE_32",
            "frecuencia_pedida":384000,"frecuencia_entregada":48000}"""))
        val p = panelSalida(c, 48_000, false, null)
        assertEquals(listOf("Android no abrió 384 kHz: Core entrega a 48 kHz, la del mezclador"), p.avisos)
    }

    @Test
    fun modo_guardado() {
        assertEquals(ModoAudio.MANUAL, ModoAudio.desdeClave("MANUAL"))
        assertNull(ModoAudio.desdeClave(null))
        assertNull(ModoAudio.desdeClave("OTRO"))
        assertEquals(listOf("Automático", "Manual", "Avanzado"), ModoAudio.entries.map { it.titulo })
    }

    // 0.22.0: sin esto un MKA de MediaStore llegaba al motor sin extensión («contenedor desconocido»)
    @Test
    fun matroska_y_webm_tienen_extension() {
        assertEquals("mka", MotorNepantla.extensionDe("x-matroska"))
        assertEquals("webm", MotorNepantla.extensionDe("webm"))
        assertEquals("flac", MotorNepantla.extensionDe("flac"))
        assertEquals("", MotorNepantla.extensionDe("octet-stream"))
    }

    // 0.31.0: MediaStore no da la extensión, y sin ella un .dts cortado a media trama no sonaba
    @Test
    fun los_formatos_nuevos_tienen_extension() {
        for ((mime, extension) in mapOf("vnd.dts" to "dts", "vnd.dts.hd" to "dts", "ac3" to "ac3", "eac3" to "eac3", "eac3-joc" to "eac3", "amr" to "amr", "amr-wb" to "awb"))
            assertEquals(mime, extension, MotorNepantla.extensionDe(mime))
    }
}
