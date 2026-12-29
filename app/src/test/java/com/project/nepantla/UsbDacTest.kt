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

    @Test fun `primero la de control, y todas`() = assertEquals(listOf(2, 0, 1, 3), ordenDeToma(listOf(0, 1, 1, 3, 2, 2), 2))

    @Test fun `el volumen empieza bajo, y nunca pasa de 0 dB`() {
        assertEquals("el mismo en Core", -4_000, centesimasDe(VOLUMEN_INICIAL))
        assertTrue("VOLUMEN_INICIAL: i32 = -4_000" in java.io.File("../motor/src/usb/exclusivo.rs").readText())
        assertEquals(listOf(Int.MIN_VALUE, -5_800, 0, 0), listOf(0, 1, PASOS_VOLUMEN, 99).map(::centesimasDe))
        assertEquals(listOf("Mudo", "−40 dB", "0 dB, el máximo"), listOf(0, 10, 30).map(::textoVolumen))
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
            return irseYVolver(listOf(salida, microfono), 600, { e, n -> pasos += (if (e.graba) "mic" else "sal") + n; if (falla(e, n)) throw SecurityException() }, { pasos += "$it" }, { sigue })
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

    @Test fun `la sonda solo dice lo que vio`() {
        val error = "12-29 15:00:01.000  900  901 E AudioUSBOffload: enableUSBStream(), ioctl enable playback fail! ret -1 errno 14"
        val marca = "12-29 15:00:00.500 4000 4000 I NepantlaDac: sonda 7"
        val bien = "12-29 15:00:01.000  900  901 D AudioUSBOffload: enableUSBStream() ok"
        assertTrue(leerSonda("$marca\n$error", "sonda 7", null) is ResultadoSonda.ConError)
        assertEquals(ResultadoSonda.SinError(1, "AudioUSBOffload: enableUSBStream() ok"), leerSonda("$marca\n$bien", "sonda 7", null))
        // Un error de antes de la marca es del intento anterior
        assertEquals(ResultadoSonda.SinError(0, null), leerSonda("$error\n$marca", "sonda 7", null))
        // Sin la marca, o si el silencio se fue a la bocina, no se afirma nada
        for (x in listOf("", bien, error)) assertTrue(leerSonda(x, "sonda 7", null) is ResultadoSonda.NoSeSabe)
        assertEquals(ResultadoSonda.NoSeSabe("otra salida"), leerSonda("$marca\n$bien", "sonda 7", "otra salida"))
        assertTrue(leerSonda("$marca\n$error", "sonda 7", "otra salida") is ResultadoSonda.ConError)
    }

    @Test fun `se repite el aviso solo si se vio el error`() {
        val esperas = mutableListOf<Long>()
        val notas = mutableListOf<String>()
        fun probar(vararg sondas: ResultadoSonda, queja: String? = null, lista: List<Long> = ESPERAS_AVISO): ResultadoAviso {
            esperas.clear(); notas.clear()
            val quedan = sondas.toMutableList()
            return intentarAviso(lista, { esperas += it; queja }, { quedan.removeAt(0) }, { notas += it })
        }
        val mal = ResultadoSonda.ConError("errno 14")
        val bien = ResultadoSonda.SinError(1, "ok")
        assertEquals(ResultadoAviso(null, true), probar(bien)); assertEquals(listOf(600L), esperas)
        assertEquals(ResultadoAviso(null, true), probar(mal, bien)); assertEquals(listOf(600L, 1_000L), esperas)
        assertEquals(ResultadoAviso(null, true), probar(mal, bien, lista = ESPERAS_DE_PRUEBA)); assertEquals(listOf(50L, 600L), esperas)
        assertTrue("3 intentos" in probar(mal, mal, mal).queja!!); assertEquals(3, notas.size)
        assertEquals(ResultadoAviso(null, false), probar(ResultadoSonda.NoSeSabe("x"))); assertEquals(1, esperas.size)
        assertEquals(ResultadoAviso("no"), probar(queja = "no")); assertEquals(1, esperas.size)
    }

    @Test fun `la tarjeta en la lista de Linux`() {
        val lista = " 0 [mt6878         ]: mt6878 - mt6878\n                      mt6878\n 1 [Audio          ]: USB-Audio - KT USB Audio\n"
        assertTrue(tarjetaEnLista(lista, "1") && tarjetaEnLista(lista, "0"))
        assertTrue(!tarjetaEnLista(lista, "2") && !tarjetaEnLista("--- no soundcards ---", "1"))
    }

    @Test fun `el reporte para el fabricante dice si faltan datos`() {
        assertTrue("hacen falta Shizuku" in reporteDelTelefono(listOf("Moto"), emptyList(), null))
        assertTrue(reporteDelTelefono(listOf("Moto"), listOf("KT"), "== Tarjetas ==").endsWith("== Tarjetas =="))
    }

    @Test fun `lo que mide mientras suena`() {
        fun estado(extra: String) = JSONObject("""{"bits":24,"frecuencia":44100,"bufer_ms":200,"paquetes":9000,"peor_espera_ms":7,"volumen_del_dac":true,$extra}""")
        assertEquals("24 bits a 44.1 kHz · búfer de 200 ms · sin cortes · lo más que tardó un envío: 7 ms · el volumen lo baja el DAC", textoAhoraDac(estado(""""vaciados":0,"fallidos":0""")))
        assertTrue("7 ms · prioridad -19 · " in textoAhoraDac(estado(""""vaciados":0,"prioridad":-19""")))
        assertTrue("cortes: 2 por tardar, 3 paquetes perdidos de 9000" in textoAhoraDac(estado(""""vaciados":2,"fallidos":3""")))
    }

    @Test fun `si no se pudo leer, no se inventa nada`() = assertTrue(textoDac("X", JSONObject("""{"error":{"codigo":"USB_DESCRIPTORES","mensaje":"No tiene audio"}}""")).isEmpty())
}
