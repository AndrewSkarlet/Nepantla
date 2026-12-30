package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// USB exclusivo, bloque 1: cómo se cuenta lo que Core leyó del DAC
class UsbDacTest {
    private fun salida(alterno: Int, bits: Int, frecuencias: String, volumen: String = "[]") =
        """{"interfaz":1,"alterno":$alterno,"canales":2,"bits":$bits,"bytes_por_muestra":4,"formato":"PCM","frecuencias":$frecuencias,"extremo":{"direccion":1,"sincronia":"ASINCRONO","max_bytes":588,"intervalo":1},"retorno":{"direccion":129},"volumen":$volumen}"""
    private fun dac(clase: String, salidas: String, si: String, extra: String = "") =
        JSONObject("""{"dac":{"fabricante":4660,"producto":22136,"clase":"$clase","graba":false,"interfaz_control":0,"salidas":[$salidas]},"compatible":{"si":$si,"motivo":"porque sí","con":null}$extra}""")

    @Test fun `lo que declara`() {
        val t = textoDac("KT", dac("Uac1", salida(1, 16, """{"LISTA":[44100,48000]}""") + "," + salida(2, 24, """{"RANGO":{"minima":8000,"maxima":96000}}"""), "true"))
        assertEquals("KT · USB Audio 1 · 1234:5678", t[0])
        assertEquals("Sirve para el modo exclusivo: porque sí", t[1])
        assertEquals("Salida 1.1: 16 bits, 2 canales, 44.1 kHz, 48 kHz; el DAC lleva el ritmo", t[2])
        assertTrue("de 8 kHz a 96 kHz" in t[3])
        assertEquals("Sin volumen propio: lo bajaría Nepantla", t.last())
    }

    @Test fun `lo que hay que preguntarle`() {
        val s = salida(1, 32, """{"DEL_RELOJ":11}""", """[{"unidad":2,"canales":[0],"silencio":[]}]""")
        val antes = textoDac("KT", dac("Uac2", s, "null"))
        assertTrue(antes[1].startsWith("Todavía no se sabe") && "por saber" in antes[2] && antes.last() == "Tiene su propio volumen")
        val despues = textoDac("KT", dac("Uac2", s, "true", ""","consulta":{"relojes":{"11":{"actual":48000,"rangos":[[44100,44100,0],[48000,192000,0]]}},"volumen":[{"unidad":2,"canal":0,"actual_db":-20.0,"minimo_db":-127.0,"maximo_db":0.0,"paso_db":0.5,"silenciado":null}],"errores":["Volumen 2 canal 1: EPIPE"]}"""))
        assertTrue("44.1 kHz, de 48 kHz a 192 kHz" in despues[2])
        assertEquals("Volumen de todos los canales: en −20.0 dB, de −127.0 dB a 0.0 dB", despues[3])
        assertEquals("No contestó: Volumen 2 canal 1: EPIPE", despues.last())
    }

    @Test fun `con una sola salida basta con tomar esa`() {
        val una = salida(1, 16, "\"NO_DICE\"") + "," + salida(2, 24, "\"NO_DICE\"")
        assertEquals(1, salidaUnica(dac("Uac1", una, "true")))
        assertEquals("con dos se toma entero", null, salidaUnica(dac("Uac1", una + "," + una.replace("\"interfaz\":1", "\"interfaz\":2"), "true")))
        assertEquals(null, salidaUnica(JSONObject("{}")))
    }

    // 1 = música, 5 = notificación, 13 = los toques de la pantalla
    @Test fun `los toques de la pantalla no hacen esperar`() {
        assertTrue(suenaEnAndroid(listOf(13, 1)))
        assertTrue(suenaEnAndroid(listOf(5)))
        assertTrue(!suenaEnAndroid(listOf(13)))
        assertTrue(!suenaEnAndroid(emptyList()))
    }

    @Test fun `al pausar solo se avisa si la salida tarda en soltarse`() {
        fun tarda(silencio: Boolean = true, soltar: Boolean = true, suelto: Boolean = false, perdido: Boolean = false) =
            tardaEnSoltarse(JSONObject().put("con_silencio", silencio).put("soltar_al_pausar", soltar).put("suelto", suelto).put("perdido", perdido))
        assertTrue(tarda())
        assertTrue("suena sin el silencio", !tarda(silencio = false))
        assertTrue("no se suelta al pausar", !tarda(soltar = false))
        assertTrue("Android ya lo tiene", !tarda(suelto = true))
        assertTrue("se desconectó", !tarda(perdido = true))
        assertTrue("un motor que no lo dice", !tardaEnSoltarse(JSONObject("{}")))
    }

    @Test fun `en pausa se dice que esta suelto`() {
        val e = """{"frecuencia":null,"bits":24,"bufer_ms":200,"suelto":%s,"solo_salida":true,"veces_suelto":3}"""
        assertTrue(textoAhoraDac(JSONObject(e.format("true"))).let { it.startsWith("En pausa: ahora lo puede usar Android") && "se soltó 3 veces" in it })
        assertTrue(textoAhoraDac(JSONObject(e.format("false"))).startsWith("Sin frecuencia puesta"))
    }

    @Test fun `el ritmo de un DAC asincrono se dice solo si se sigue`() {
        val e = """{"frecuencia":48000,"bits":24,"retorno":%s}"""
        assertTrue("sigue el ritmo del DAC (+23 partes por millón)" in textoAhoraDac(JSONObject(e.format("""{"ppm":23.4,"raros":0}"""))))
        assertTrue("el DAC no dice su ritmo · 5 respuestas sin sentido" in textoAhoraDac(JSONObject(e.format("""{"ppm":null,"raros":5}"""))))
        assertTrue("ritmo" !in textoAhoraDac(JSONObject(e.format("null"))))
    }

    @Test fun `lo guardado recuerda si se tomo entero`() {
        val a = DacEnUso("x", 1, 2, 3, "[]", entero = false)
        assertEquals(a, leerDacEnUso(a.aJson()))
        assertEquals("de una versión anterior, siempre entero", true, leerDacEnUso(a.aJson().replace(",\"entero\":false", "").replace("\"entero\":false,", ""))!!.entero)
    }

    @Test fun `primero la de control, y todas`() = assertEquals(listOf(2, 0, 1, 3), ordenDeToma(listOf(0, 1, 1, 3, 2, 2), 2))

    @Test fun `el volumen empieza bajo, y nunca pasa de 0 dB`() {
        assertEquals("el mismo en Core", -4_000, centesimasDe(VOLUMEN_INICIAL))
        assertTrue("VOLUMEN_INICIAL: i32 = -4_000" in java.io.File("../motor/src/usb/exclusivo.rs").readText())
        assertEquals(listOf(Int.MIN_VALUE, -5_800, 0, 0), listOf(0, 1, PASOS_VOLUMEN, 99).map { centesimasDe(it) })
        assertEquals(listOf("Mudo", "−40 dB", "100 (0 dB)"), listOf(0, 10, 30).map(::textoVolumen))
        assertEquals("apagado, no hay plan ni volumen que mover", null, UsbDac.plan())
        UsbDac.fijarVolumen(30); assertEquals(VOLUMEN_INICIAL, UsbDac.volumen)
    }

    // Core escoge la frecuencia de cada canción entre estas (motor/src/salida/plan.rs)
    @Test fun `el plan lleva las frecuencias del DAC`() {
        val f = formatoDe(JSONObject("""{"bits":24,"frecuencias":[44100,48000,96000],"frecuencia":48000}"""))!!
        assertEquals("24 bits, a 44.1 kHz, 48 kHz, 96 kHz", textoFormatoDac(f))
        val plan = planDelDac("KT", f)
        val j = JSONObject(plan.aJson())
        assertEquals("[44100,48000,96000]", j.getJSONArray("frecuencias_dac").toString())
        assertEquals(listOf(48_000, true, false, false), listOf(j.getInt("mezclador_hz"), j.getBoolean("bits_24"), j.getBoolean("bits_16"), j.getBoolean("flotante")))
        assertTrue(plan.mismaSalidaQue(planDelDac("KT", f)) && !plan.mismaSalidaQue(planDelDac("KT", f.copy(frecuencias = listOf(48_000)))))
        assertEquals("sin 48 kHz, la primera", 44_100, planDelDac("X", FormatoDac(16, listOf(44_100))).mezcladorHz)
        assertEquals(null, formatoDe(JSONObject("""{"bits":24,"frecuencias":[]}""")))
        assertEquals(null, formatoDe(JSONObject("""{"error":{"mensaje":"no"}}""")))
    }

    // Motor 0.44.0: en BitPerfect, los bits del DAC en cada frecuencia, sin cambiarlos entre canciones (0.44.2); en BitperfectXMixed, la salida fija si la tiene
    @Test fun `el plan de cada modo directo`() {
        val f = formatoDe(JSONObject("""{"bits":24,"frecuencias":[44100,48000],"modos":[[24,44100],[24,48000],[16,44100],[16,96000]]}"""))!!
        val mixed = planDelDac("KT", f)
        assertTrue(mixed.modosDac.isEmpty() && "modos_dac" !in mixed.aJson() && "detener_si_no_cabe" !in mixed.aJson())
        val bit = planDelDac("KT", f, bitPerfect = true, fija = 48_000)
        assertEquals("16 bits solo donde no hay 24", "[[24,44100],[24,48000],[16,96000]]", JSONObject(bit.aJson()).getJSONArray("modos_dac").toString())
        val directo = planDelDac("KT", f, bitPerfect = true, bitsDelArchivo = true)
        assertEquals("con USB Exclusive Directo, los de cada canción", "[[24,44100],[24,48000],[16,44100],[16,96000]]", JSONObject(directo.aJson()).getJSONArray("modos_dac").toString())
        assertTrue("solo en BitPerfect", planDelDac("KT", f, bitsDelArchivo = true).modosDac.isEmpty())
        assertEquals("la fija es solo de BitperfectXMixed", listOf(44_100, 48_000), bit.frecuenciasDac)
        val detener = planDelDac("KT", f, bitPerfect = true, seguir = false)
        assertTrue(JSONObject(detener.aJson()).getBoolean("detener_si_no_cabe"))
        assertTrue(!bit.mismaSalidaQue(mixed) && !bit.mismaSalidaQue(detener))
        assertEquals(listOf(48_000), planDelDac("KT", f, fija = 48_000).frecuenciasDac)
        assertEquals("el DAC no la tiene", f.frecuencias, planDelDac("KT", f, fija = 192_000).frecuenciasDac)
        // Core viejo, sin `modos`: los de siempre
        assertEquals(listOf(24 to 48_000), formatoDe(JSONObject("""{"bits":24,"frecuencias":[48000]}"""))!!.modos)
    }

    @Test fun `lo guardado del DAC solo vale para la misma conexion`() {
        val a = DacEnUso("/dev/bus/usb/001/005", 0x1234, 0x5678, 40, "[[33,512,512,[0,251]]]")
        assertEquals(a, leerDacEnUso(a.aJson()))
        assertTrue(a.esLaMismaConexion(a.copy(originales = "[]")))
        // Reconectado, otro DAC, u otro encendido del teléfono
        for (o in listOf(a.copy(nombre = "/dev/bus/usb/001/006"), a.copy(fabricante = 1), a.copy(producto = 1), a.copy(encendido = 41))) assertTrue("$o", !a.esLaMismaConexion(o))
        for (malo in listOf("", "{", "{}", """{"nombre":"x","fabricante":1,"producto":2,"encendido":3}""")) assertEquals(null, leerDacEnUso(malo))
    }

    @Test fun `al abrir no corta la musica ni repite un cierre`() {
        assertEquals(null, porQueNoVolver(sinTerminar = false, suena = false))
        assertTrue("había música" in porQueNoVolver(sinTerminar = false, suena = true)!!)
        assertTrue("se cerró" in porQueNoVolver(sinTerminar = true, suena = false)!!)
    }

    @Test fun `tras un cierre de golpe se dice que hacer`() {
        assertTrue(RECONECTAR in textoCierre(mudo = true, sinCable = false))
        assertTrue("reconéctalo" in textoCierre(mudo = true, sinCable = true))
        assertTrue("más fuerte" in textoCierre(mudo = false, sinCable = true))
    }

    @Test fun `solo se pide reconectar donde hace falta`() {
        assertTrue(quedaMudoAlSalir("mt6878", "Mediatek") && quedaMudoAlSalir("mt6878", null) && quedaMudoAlSalir("algo", "MediaTek"))
        assertTrue(listOf("qcom" to "QTI", "qcom" to null, "alphaplus" to null, null to null, "mtp" to null).none { quedaMudoAlSalir(it.first, it.second) })
    }

    private val salida = ExtremoDac(0x4000000, "card=1;device=0", "USB-Audio - KT USB Audio", false)
    private val microfono = ExtremoDac(0x82000000.toInt(), "card=1;device=0", "USB-Audio - KT USB Audio", true)

    @Test fun `se avisa del DAC que se tomó, y de ningún otro`() {
        assertEquals(listOf(salida, microfono), delDac(listOf(microfono, salida, salida), "KT USB Audio"))
        val otro = salida.copy(direccion = "card=2;device=0", nombre = "USB-Audio - Otro")
        assertEquals(listOf(salida), delDac(listOf(otro, salida), "KT USB Audio"))
        assertEquals("con dos y sin saber cuál, ninguno", emptyList<ExtremoDac>(), delDac(listOf(otro, salida), "Desconocido"))
        assertEquals("con uno solo, es ese", listOf(otro), delDac(listOf(otro), "Desconocido"))
        assertEquals(emptyList<ExtremoDac>(), delDac(emptyList(), "KT"))
        // Los números que tiene Android por dentro: el micrófono, con el primer bit
        assertEquals(listOf(salida.tipo, microfono.tipo, null), listOf(tipoDeAndroid(22, false), tipoDeAndroid(22, true), tipoDeAndroid(2, false)))
    }

    @Test fun `se van los dos, se espera, y vuelven los dos`() {
        val pasos = mutableListOf<String>()
        fun ciclo(sigue: Boolean = true, falla: (ExtremoDac, Int) -> Boolean = { _, _ -> false }): String? {
            pasos.clear()
            return irseYVolver(listOf(salida, microfono), { e, n -> pasos += (if (e.graba) "mic" else "sal") + n; if (falla(e, n)) throw SecurityException() }, { pasos += "$it" }, { sigue })
        }
        assertEquals(null, ciclo())
        assertEquals(listOf("sal0", "100", "mic0", "600", "sal1", "100", "mic1"), pasos)
        // Lo que se quitó se devuelve aunque algo falle, y se dice
        assertTrue("SecurityException" in ciclo { e, n -> e.graba && n == 0 }!!)
        assertEquals(listOf("sal0", "100", "mic0", "600", "sal1", "100", "mic1"), pasos)
        assertTrue(ciclo { e, n -> !e.graba && n == 1 } != null)
        assertEquals(listOf("sal0", "100", "mic0", "600", "sal1", "200", "sal1", "100", "mic1"), pasos)
        // Sin el DAC no se dice que volvió
        assertEquals("El DAC se desconectó", ciclo(sigue = false))
        assertTrue(pasos.none { it.endsWith("1") })
    }

    @Test fun `lo que mide mientras suena`() {
        fun estado(extra: String) = JSONObject("""{"bits":24,"frecuencia":44100,"bufer_ms":200,"paquetes":9000,"peor_espera_ms":7,"volumen_del_dac":true,$extra}""")
        assertEquals("24 bits a 44.1 kHz · búfer de 200 ms · sin cortes · lo más que tardó un envío: 7 ms · el volumen lo baja el DAC", textoAhoraDac(estado(""""vaciados":0,"fallidos":0""")))
        assertTrue("7 ms · prioridad -19 · " in textoAhoraDac(estado(""""vaciados":0,"prioridad":-19""")))
        assertTrue("cortes: 2 por tardar, 3 paquetes perdidos de 9000" in textoAhoraDac(estado(""""vaciados":2,"fallidos":3""")))
    }

    @Test fun `si no se pudo leer, no se inventa nada`() = assertTrue(textoDac("X", JSONObject("""{"error":{"codigo":"USB_DESCRIPTORES","mensaje":"No tiene audio"}}""")).isEmpty())
}
