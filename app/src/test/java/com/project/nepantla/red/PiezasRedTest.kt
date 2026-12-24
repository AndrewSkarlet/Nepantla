package com.project.nepantla.red

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.net.InetAddress

// Nepantla Red #1: lo que no necesita conexión
class PiezasRedTest {
    @Test
    fun una_trama_va_y_vuelve_y_las_malas_se_rechazan() {
        val s = ByteArrayOutputStream()
        Tramas.escribir(s, JSONObject().put("q", "ñ 夜"))
        Tramas.escribir(s, Tramas.DATOS, ByteArray(300) { it.toByte() })
        assertArrayEquals("largo de 4 bytes y tipo", byteArrayOf(0, 0, 0, (s.toByteArray().size - 310).toByte(), 1), s.toByteArray().copyOf(5))
        val e = ByteArrayInputStream(s.toByteArray())
        assertEquals("ñ 夜", Tramas.leerMensaje(e).getString("q"))
        assertEquals(300, Tramas.leer(e).contenido.size)
        assertThrows(EOFException::class.java) { Tramas.leer(e) }

        fun leer(vararg b: Int, limite: Int = Tramas.MAXIMO_JSON) = Tramas.leerMensaje(ByteArrayInputStream(ByteArray(b.size) { b[it].toByte() }), limite)
        // Sin reservar los 2 GB que dice
        assertThrows(ErrorDeProtocolo::class.java) { leer(0x7F, 0xFF, 0xFF, 0xFF, 1) }
        assertThrows(ErrorDeProtocolo::class.java) { leer(0xFF, 0xFF, 0xFF, 0xFF, 1) }
        assertThrows("tipo desconocido", ErrorDeProtocolo::class.java) { leer(0, 0, 0, 1, 9, 0) }
        assertThrows("más de lo que se le permite a un desconocido", ErrorDeProtocolo::class.java) { leer(0, 0, 0x50, 0, 1, limite = 16 * 1024) }
        assertThrows("datos donde iba un mensaje", ErrorDeProtocolo::class.java) { leer(0, 0, 0, 1, 2, 0) }
        for (malo in listOf("", "hola", "[1]", "{\"a\":")) assertThrows(malo, ErrorDeProtocolo::class.java) { Tramas.aMensaje(malo.toByteArray()) }
        assertThrows("anidado sin fin", ErrorDeProtocolo::class.java) { Tramas.aMensaje(("{\"a\":" + "[".repeat(900_000)).toByteArray()) }
    }

    @Test
    fun los_nombres_llegan_limpios() {
        assertEquals("Galaxy de Ana", limpiarNombre("  Galaxy\u0000\n de\u202E \u200BAna "))
        assertEquals("Teléfono", limpiarNombre(null))
        assertEquals("Teléfono", limpiarNombre("\u202E\u0007"))
        assertEquals(40, limpiarNombre("a".repeat(5_000)).length)
        assertFalse(limpiarNombre("a".repeat(39) + "🎵").last().isHighSurrogate())
    }

    @Test
    fun solo_la_red_de_casa() {
        fun ip(t: String) = InetAddress.getByName(t)
        for (si in listOf("192.168.1.5", "10.0.0.2", "172.16.4.4", "169.254.1.1", "fe80::1", "fd00::1")) assertTrue(si, esDeRedLocal(ip(si)))
        for (no in listOf("8.8.8.8", "172.32.0.1", "100.64.0.1", "127.0.0.1", "0.0.0.0", "224.0.0.251", "2001:db8::1")) assertFalse(no, esDeRedLocal(ip(no)))
        assertEquals("192.168.1.5:$PUERTO_RED", direccionDeTexto(" 192.168.1.5 ")?.texto())
        assertEquals("192.168.1.5:5000", direccionDeTexto("192.168.1.5:5000")?.texto())
        for (no in listOf(null, "", "nepantla.com", "8.8.8.8", "192.168.1", "192.168.1.300", "192.168.1.5:80", "192.168.1.5:99999", "192.168.1.5:", "192.168.1.5/x", "1.1.1.1@192.168.1.5"))
            assertNull(no, direccionDeTexto(no))
        assertTrue(esInterfazLocal("wlan0") && esInterfazLocal("ap0") && esInterfazLocal("eth0"))
        assertFalse(esInterfazLocal("tun0") || esInterfazLocal("rmnet_data1") || esInterfazLocal("ccmni0"))
    }

    @Test
    fun el_qr_lleva_todo_y_no_acepta_otra_cosa() {
        val e = EnlaceQr("a".repeat(43), "Teléfono & Ana", direccionesDeTextos(listOf("192.168.1.5:47816", "10.0.0.3")), Permiso.CONTROL, CodigoEmparejar().secretoQr)
        assertEquals(e, EnlaceQr.de(e.texto()))
        val t = e.texto()
        for (malo in listOf(null, "", "https://x?v=1", t.replace("v=1", "v=2"), t.replace("a".repeat(43), "a"), t.replace("control", "todo"), t.replace("&s=", "&s=x"),
            t.replace("192.168.1.5:47816", "8.8.8.8").replace("10.0.0.3", "ejemplo.com"), t + "x".repeat(2_000))) assertNull(malo, EnlaceQr.de(malo))
        // Y se puede leer: el mismo texto, con el lector de ZXing
        val q = CuadrosQr.de(t)
        val p = 4
        val px = IntArray(q.lado * p * q.lado * p) { i -> if (q[i % (q.lado * p) / p, i / (q.lado * p) / p]) 0xFF000000.toInt() else -1 }
        val foto = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(q.lado * p, q.lado * p, px)))
        assertEquals(t, com.google.zxing.qrcode.QRCodeReader().decode(foto).text)
    }

    @Test
    fun el_codigo_se_comprueba_sin_mandarlo() {
        fun probar(deA: String, deB: String, idParaA: String = "B", idParaB: String = "A") {
            val a = IntercambioJpake("A", idParaA, deA); val b = IntercambioJpake("B", idParaB, deB)
            fun viaja(j: JSONObject) = JSONObject(j.toString())
            val (a1, b1) = viaja(a.ronda1()) to viaja(b.ronda1())
            a.recibir1(b1); b.recibir1(a1)
            val (a2, b2) = viaja(a.ronda2()) to viaja(b.ronda2())
            a.recibir2(b2); b.recibir2(a2)
            b.recibir3(viaja(a.ronda3())); a.recibir3(viaja(b.ronda3()))
        }
        repeat(4) { probar("482193", "482193") } // El comprobante es un número con signo: tienen que valer los dos
        assertThrows(CodigoIncorrecto::class.java) { probar("482193", "482194") }
        // Con el código bueno pero otro teléfono en medio (las llaves que ve cada lado no son las del otro)
        assertThrows(CodigoIncorrecto::class.java) { probar("482193", "482193", idParaB = "Intruso") }
        val x = IntercambioJpake("A", "B", "482193").apply { ronda1() }
        for (malo in listOf("{}", """{"gx1":"-1","gx2":"2","p1":["1","1"],"p2":["1","1"]}""", """{"gx1":"${"f".repeat(5000)}","gx2":"2","p1":["1","1"],"p2":["1","1"]}"""))
            assertThrows(malo, ErrorDeProtocolo::class.java) { x.recibir1(JSONObject(malo)) }
        assertThrows("uno no es un secreto", CodigoIncorrecto::class.java) { x.recibir1(JSONObject("""{"gx1":"1","gx2":"1","p1":["1","1"],"p2":["1","1"]}""")) }
    }

    @Test
    fun los_intentos_se_acaban() {
        var ahora = 1_000_000L
        val l = LimiteDeIntentos { ahora }
        repeat(4) { l.fallo(); assertEquals(0, l.esperaMs()) }
        val esperas = List(9) { l.fallo(); (l.esperaMs() / 60_000).also { ahora += l.esperaMs() } }
        assertEquals(listOf(1L, 2, 4, 8, 16, 32, 60, 60, 60), esperas)
        l.acierto(); l.fallo()
        assertEquals(0, l.esperaMs())
        // En un día, a ciegas, con todas las esperas
        val otro = LimiteDeIntentos { ahora }
        val desde = ahora; var n = 0
        while (ahora - desde < 24 * 3_600_000L) { otro.fallo(); n++; ahora += otro.esperaMs() }
        assertTrue("$n intentos", n < 40)
    }

    @Test
    fun lo_guardado_se_lee_igual_y_lo_danado_no_rompe_nada() {
        val d = DatosRed(encendida = false, compartir = true, controlable = false, soloCompartir = true, listOf(
            Emparejado("b".repeat(43), "Sala", setOf(Permiso.BIBLIOTECA), setOf(Permiso.CONTROL), setOf(Permiso.CONTROL, Permiso.BIBLIOTECA), listOf("192.168.1.5:47815"))
        ))
        assertEquals(d, DatosRed.de(d.aJson().toString()))
        for (malo in listOf(null, "", "x", "{}", """{"emparejados":[1,{"id":"corto"},null]}""")) assertEquals(DatosRed(), DatosRed.de(malo))
        assertFalse(d.activo)
        assertTrue(d.copy(encendida = true).activo)
        assertFalse(DatosRed().activo)
        assertTrue("apagada, no se deja nada", d.dejoA(d.emparejados[0]).isEmpty())
        assertEquals(setOf(Permiso.BIBLIOTECA), d.copy(encendida = true).let { it.dejoA(it.emparejados[0]) })
        // «Solo compartir»: lo suyo no se pide, pero se recuerda
        assertEquals(setOf(Permiso.CONTROL), d.quieroDe(d.emparejados[0]))
        assertEquals(2, d.copy(soloCompartir = false).let { it.quieroDe(it.emparejados[0]) }.size)
    }

    @Test
    fun cada_codigo_es_otro() {
        val c = List(50) { CodigoEmparejar() }
        assertTrue(c.all { it.digitos.length == 6 && it.digitos.all { d -> d in '0'..'9' } })
        assertEquals(50, c.map { it.secretoQr }.toSet().size)
        assertNotEquals(c[0].secreto(Metodo.CODIGO), c[0].secreto(Metodo.QR))
    }
}
