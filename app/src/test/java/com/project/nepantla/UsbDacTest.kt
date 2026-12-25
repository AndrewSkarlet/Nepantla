package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// USB exclusivo, bloque 1: cómo se cuenta lo que Core leyó del DAC, y en qué orden se toma
class UsbDacTest {
    private fun salida(alterno: Int, bits: Int, frecuencias: String, volumen: String = "[]") =
        """{"interfaz":1,"alterno":$alterno,"canales":2,"bits":$bits,"bytes_por_muestra":4,"formato":"PCM","frecuencias":$frecuencias,"extremo":{"direccion":1,"sincronia":"ASINCRONO","max_bytes":588,"intervalo":1},"retorno":{"direccion":129},"volumen":$volumen}"""
    private fun dac(clase: String, salidas: String, si: String, extra: String = "") =
        JSONObject("""{"dac":{"fabricante":4660,"producto":22136,"clase":"$clase","graba":false,"interfaz_control":0,"salidas":[$salidas]},"compatible":{"si":$si,"motivo":"porque sí","con":null}$extra}""")

    @Test fun `primero la de control, y todas`() = assertEquals(listOf(2, 0, 1, 3), ordenDeToma(listOf(0, 1, 1, 3, 2, 2), 2))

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
        assertTrue(antes[1].startsWith("Todavía no se sabe") && "por preguntar" in antes[2] && antes.last() == "Tiene su propio volumen")
        val despues = textoDac("KT", dac("Uac2", s, "true", ""","consulta":{"relojes":{"11":{"actual":48000,"rangos":[[44100,44100,0],[48000,192000,0]]}},"volumen":[{"unidad":2,"canal":0,"actual_db":-20.0,"minimo_db":-127.0,"maximo_db":0.0,"paso_db":0.5,"silenciado":null}],"errores":["Volumen 2 canal 1: EPIPE"]}"""))
        assertTrue("44.1 kHz, de 48 kHz a 192 kHz" in despues[2])
        assertEquals("Volumen de todos los canales: en −20.0 dB, de −127.0 dB a 0.0 dB", despues[3])
        assertEquals("No contestó: Volumen 2 canal 1: EPIPE", despues.last())
    }

    // Antes bastaba con soltarlo, y la música ya no se oía por él
    @Test fun `devuelto es que Android lo tomo otra vez`() {
        fun j(t: String) = JSONObject(t)
        val bien = j("""{"controlador":"snd-usb-audio","sueltas":[],"intentos":2,"error":null}""")
        assertTrue(devueltoBien(bien))
        assertEquals(listOf("Al devolverlo: snd-usb-audio · 2 intentos · Android lo ve"), textoVuelta(bien, true))
        val mal = j("""{"controlador":null,"sueltas":[0,1],"intentos":15,"error":"EIO"}""")
        assertEquals(listOf("Al devolverlo: sin controlador · libres: 0, 1 · 15 intentos · EIO · Android no lo ve"), textoVuelta(mal, false))
        // Con el reinicio del puerto, que es lo que despierta el audio de MediaTek
        assertEquals(listOf("Al devolverlo: reiniciado · snd-usb-audio · Android lo ve"), textoVuelta(j("""{"reinicio":"HECHO","controlador":"snd-usb-audio","sueltas":[],"intentos":0,"error":null}"""), true))
        assertEquals(listOf("Al devolverlo: no se pudo reiniciar (EPERM) · snd-usb-audio · Android lo ve"), textoVuelta(j("""{"reinicio":{"FALLO":"EPERM"},"controlador":"snd-usb-audio","sueltas":[],"intentos":0,"error":null}"""), true))
        val otro = j("""{"reinicio":"RECONECTADO","controlador":null,"sueltas":[],"intentos":0,"error":null}""")
        assertTrue(devueltoBien(otro))
        assertEquals(listOf("Al devolverlo: se volvió a conectar · Android lo ve"), textoVuelta(otro, true))
        val medias = j("""{"controlador":"snd-usb-audio","sueltas":[1],"intentos":0,"error":null}""")
        assertTrue(listOf(mal, medias, null).none(::devueltoBien))
    }

    @Test fun `si no se pudo leer, no se inventa nada`() = assertTrue(textoDac("X", JSONObject("""{"error":{"codigo":"USB_DESCRIPTORES","mensaje":"No tiene audio"}}""")).isEmpty())
}
