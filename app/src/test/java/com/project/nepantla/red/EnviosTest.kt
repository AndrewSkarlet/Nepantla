package com.project.nepantla.red

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random

// Nepantla Red #5: enviar canciones y álbumes
class EnviosTest {
    private val dir = File.createTempFile("envios", "").apply { delete(); mkdirs() }
    @After fun cerrar() { dir.deleteRecursively() }

    // Los archivos del que envía, por id
    private val alla = LinkedHashMap<String, Pair<String, ByteArray>>()
    private var conRed = true
    private var pedidos = 0L
    private fun plan() = PlanDeEnvio("Ana", "Luz", alla.map { (id, a) -> ArchivoDeEnvio(PedidoArchivo(id, a.second.size.toLong(), "1"), a.first) })

    private inner class Destino(var libre: Long = 1L shl 40) : DestinoDeEnvios {
        val raiz = File(dir, "Nepantla")
        var terminados = 0
        val enOtraCarpeta = HashSet<String>()
        override fun yaEnLaBiblioteca(nombre: String, tamano: Long) = nombre in enOtraCarpeta
        fun de(c: List<String>, n: String) = File(raiz, (c + n).joinToString("/"))
        override fun espacio() = libre
        override fun yaEsta(carpetas: List<String>, nombre: String, tamano: Long) = de(carpetas, nombre).length() == tamano
        override fun guardar(carpetas: List<String>, nombre: String, datos: File) { datos.copyTo(de(carpetas, nombre).also { it.parentFile!!.mkdirs() }, overwrite = true) }
        override fun alTerminar() { terminados++ }
        fun todo() = raiz.walk().filter { it.isFile }.map { it.relativeTo(raiz).path }.sorted().toList()
    }
    private val destino = Destino()
    private val vistos = CopyOnWriteArrayList<Envio>()
    private val cache = CacheDeCanciones(File(dir, "cache")) { 1L shl 40 }
    private fun recibe(lento: Long = 0, esperaMaxima: Long = 60_000) = RecibeEnvios(
        { _, ids, _ -> if (!conRed) throw IOException("corte"); PlanDeEnvio.de(JSONObject(plan().aJson().toString())).let { p -> PlanDeEnvio(p.artista, p.album, p.archivos.filter { it.pedido.id.startsWith("x") || it.pedido.id in ids }).aJson() } },
        { if (!conRed) throw IOException("corte")
            object : CanalDatos {
                override fun pedir(p: PedidoArchivo, desde: Long, hasta: Long, recibir: (ByteArray) -> Unit) {
                    if (!conRed) throw IOException("corte")
                    Thread.sleep(lento); pedidos += hasta - desde
                    recibir((alla[p.id] ?: throw ErrorRemoto("NO_ESTA")).second.copyOfRange(desde.toInt(), hasta.toInt()))
                }
                override fun close() = Unit
            } },
        { conRed }, cache, destino, { System.nanoTime() / 1_000_000 }, esperaMaxima
    ) { vistos += it }
    private fun fin(id: String = "envio-00") = vistos.lastOrNull { it.id == id }?.takeIf { it.estado.terminado }

    private fun album() {
        alla["1"] = "01 - Uno.flac" to Random(1).nextBytes(900_000); alla["2"] = "02 - Dos.flac" to Random(2).nextBytes(300_000)
        alla["xAAAAAAAAAAAAAAAA"] = "01 - Uno.lrc" to "[00:01.00]hola".toByteArray(); alla["xBBBBBBBBBBBBBBBB"] = "cover.jpg" to Random(3).nextBytes(5_000)
    }

    @Test
    fun un_album_llega_entero_con_lo_que_lo_acompana() {
        album()
        recibe().poner("envio-00", "t", "Luz", listOf("1", "2"), true)
        esperar("llega") { fin() != null }
        assertEquals(EstadoEnvio.LISTO, fin()!!.estado)
        assertEquals(listOf("Ana/Luz/01 - Uno.flac", "Ana/Luz/01 - Uno.lrc", "Ana/Luz/02 - Dos.flac", "Ana/Luz/cover.jpg"), destino.todo())
        for ((nombre, b) in alla.values) assertArrayEquals(nombre, b, File(destino.raiz, "Ana/Luz/$nombre").readBytes())
        assertEquals(Triple(4, 4, 1f), fin()!!.let { Triple(it.hechos, it.total, it.avance) })
        assertEquals("solo sube", vistos.map { it.avance }.sorted(), vistos.map { it.avance })
        assertEquals(1, destino.terminados)
        assertEquals("no ocupa el doble", 0L, cache.usado())
        // Otra vez: no se baja nada, ni se duplica
        val antes = pedidos
        recibe().poner("envio-01", "t", "Luz", listOf("1", "2"), true)
        esperar("ya estaba") { fin("envio-01")?.estado == EstadoEnvio.LISTO }
        assertEquals(antes, pedidos); assertEquals(4, destino.todo().size)
        assertEquals("YA_ESTABA", fin("envio-01")!!.motivo)
    }

    @Test
    fun lo_que_ya_tiene_en_otra_carpeta_no_se_duplica() {
        album()
        // Como el LG, que ya tenía el álbum en su tarjeta
        destino.enOtraCarpeta += "01 - Uno.flac"
        recibe().poner("envio-00", "t", "Luz", listOf("1", "2"), true)
        esperar("llega") { fin() != null }
        assertEquals("solo la que falta, y sin la letra de la otra", listOf("Ana/Luz/02 - Dos.flac", "Ana/Luz/cover.jpg"), destino.todo())
        assertEquals(1f, fin()!!.avance)
        destino.enOtraCarpeta += "02 - Dos.flac"; destino.raiz.deleteRecursively()
        recibe().poner("envio-01", "t", "Luz", listOf("1", "2"), true)
        esperar("nada que hacer") { fin("envio-01") != null }
        assertEquals(EstadoEnvio.LISTO to "YA_ESTABA", fin("envio-01")!!.let { it.estado to it.motivo })
        assertTrue("ni la portada suelta", destino.todo().isEmpty())
        assertTrue("ya estaba" in textoDelFinal(fin("envio-01")!!)!!)
    }

    @Test
    fun un_corte_espera_y_sigue_donde_iba() {
        alla["1"] = "a.flac" to Random(1).nextBytes(12 * TROZO)
        recibe(lento = 250).poner("envio-00", "t", "Uno", listOf("1"), false)
        esperar("va a la mitad") { vistos.last().avance > 0.2f }
        conRed = false
        esperar("espera") { vistos.last().estado == EstadoEnvio.ESPERANDO }
        Thread.sleep(300)
        conRed = true
        esperar("termina") { fin()?.estado == EstadoEnvio.LISTO }
        assertTrue("no repite lo que ya tenía: $pedidos", pedidos <= 12L * TROZO + MAXIMO_RANGO)
        assertArrayEquals(alla["1"]!!.second, File(destino.raiz, "Ana/Luz/a.flac").readBytes())
    }

    @Test
    fun lo_que_no_puede_ser_lo_dice() {
        album()
        fun con(id: String, que: () -> Unit = {}, r: RecibeEnvios = recibe(), ids: List<String> = listOf("1", "2")): Envio {
            que(); r.poner(id, "t", "Luz", ids, true); esperar(id) { fin(id) != null }; return fin(id)!!
        }
        assertEquals("SIN_ESPACIO", con("sin-espacio", { destino.libre = 1_000_000 }).motivo)
        assertTrue("ni empieza", destino.todo().isEmpty())
        destino.libre = 1L shl 40
        conRed = false
        assertEquals("SE_FUE", con("se-fue-00", r = recibe(esperaMaxima = 700)).motivo)
        conRed = true
        val r = recibe(lento = 50); alla["1"] = "01 - Uno.flac" to Random(1).nextBytes(20 * TROZO)
        r.poner("cancelado", "t", "Luz", listOf("1"), true)
        esperar("empieza") { vistos.any { it.id == "cancelado" && it.bytes > 0 } }
        r.cancelar("cancelado")
        esperar("se cancela") { fin("cancelado") != null }
        assertEquals(EstadoEnvio.CANCELADO, fin("cancelado")!!.estado)
        assertFalse("nada a medias a la vista", destino.todo().any { "Uno.flac" in it })
    }

    @Test
    fun ningun_nombre_sale_de_su_carpeta() {
        assertEquals("AC_DC", limpiarNombreDeArchivo("AC/DC", "x"))
        assertEquals("x", limpiarNombreDeArchivo("..", "x")); assertEquals("x", limpiarNombreDeArchivo(" . . ", "x")); assertEquals("x", limpiarNombreDeArchivo(null, "x"))
        assertEquals("_.._etc", limpiarNombreDeArchivo("../../etc", "x").let { if (it.startsWith("_")) it else "mal: $it" })
        assertEquals("a_b", limpiarNombreDeArchivo("a\u0000b\u202E", "x"))
        assertEquals("nomedia", limpiarNombreDeArchivo(".nomedia", "x"))
        assertEquals(80, limpiarNombreDeArchivo("ñ".repeat(500), "x").length)
        assertEquals("passwd.lrc", nombreDeArchivoRecibido("../../etc/passwd.lrc"))
        assertEquals("a.b.FLAC".lowercase(), nombreDeArchivoRecibido("C:\\Music\\a.b.FLAC"))
        assertEquals("Canción.mp3", nombreDeArchivoRecibido(".mp3"))
        for (no in listOf(null, "", "virus.apk", "x.exe", "x.flac.sh", "sin extension", "x.html", "x.")) assertNull(no, nombreDeArchivoRecibido(no))
        val raro = JSONObject().put("artista", "../..").put("album", 7).put("archivos", JSONArray()
            .put(JSONObject("""{"id":"1","tamano":5,"nombre":"a.flac","carpeta":"../../x"}""")).put(JSONObject("""{"id":"1","tamano":5,"nombre":"A.FLAC","carpeta":"../../x"}"""))
            .put(JSONObject("""{"id":"/etc/passwd","tamano":5,"nombre":"a.flac"}""")).put(JSONObject("""{"id":"2","tamano":-1,"nombre":"b.flac"}""")).put(3))
        val p = PlanDeEnvio.de(raro)
        assertEquals(1, p.archivos.size)
        assertTrue(p.carpetas(p.archivos[0]).toString(), p.carpetas(p.archivos[0]).all { '/' !in it && it != ".." && it.isNotEmpty() && !it.startsWith(".") })
    }

    @Test
    fun con_cada_cancion_va_lo_suyo() {
        val carpeta = listOf("01 Uno.flac", "01 uno.LRC", "01 Uno.ttml", "02 Dos.lrc", "Folder.JPG", "cover.png", "back.jpg", ".oculta.jpg", "canvas.mp4", "video.mp4", "Luz.cue", "notas.txt")
        assertEquals("solo lo de esa canción", setOf("01 uno.LRC", "01 Uno.ttml", "cover.png", "canvas.mp4"), acompanantesDe(carpeta, listOf("01 Uno.flac"), false).toSet())
        assertEquals("el álbum completo", setOf("01 uno.LRC", "01 Uno.ttml", "02 Dos.lrc", "Folder.JPG", "cover.png", "back.jpg", "canvas.mp4", "Luz.cue"),
            acompanantesDe(carpeta, listOf("01 Uno.flac", "02 Dos.flac"), true).toSet())
        assertEquals("si hay los dos videos, cover.mp4", listOf("Cover.MP4"), acompanantesDe(listOf("canvas.mp4", "Cover.MP4"), listOf("a.flac"), false))
        assertTrue(acompanantesDe(emptyList(), listOf("a.flac"), true).isEmpty())
        assertEquals("Llegó «Luz»", textoDelFinal(Envio("envio-00", "Sala", true, "Luz", EstadoEnvio.LISTO)))
        assertEquals("«Luz» ya está en Sala", textoDelFinal(Envio("envio-00", "Sala", false, "Luz", EstadoEnvio.LISTO)))
        assertTrue("espacio" in textoDelFinal(Envio("envio-00", "Sala", true, "Luz", EstadoEnvio.FALLO, motivo = "SIN_ESPACIO"))!!)
        assertNull(textoDelFinal(Envio("envio-00", "Sala", true, "Luz", EstadoEnvio.PASANDO)))
    }

    @Test
    fun lo_recibido_se_ve_siempre_y_encuentra_su_letra() {
        assertTrue(com.project.nepantla.esRecibido("/storage/emulated/0/Download/Nepantla/Ana/Luz/a.flac") && com.project.nepantla.esRecibido("file:///storage/emulated/0/Download/Nepantla/Ana/a%20b.dsf"))
        assertFalse(com.project.nepantla.esRecibido("/storage/emulated/0/Download/a.flac") || com.project.nepantla.esRecibido(null))
        val base = "file:///storage/emulated/0/Download/Nepantla/Ana/Luz"
        val letra = com.project.nepantla.ArchivoEncontrado("$base/01%20Uno.lrc", "01 Uno.lrc", 9, 1, com.project.nepantla.ARBOL_PREDETERMINADO)
        fun fila(id: Long, ruta: String, origen: com.project.nepantla.OrigenArchivo, arbol: String?) = com.project.nepantla.FilaArchivo(id, origen, null, ruta, null, null, arbol, "x", 1, 1, 1, true, false, "t", "a", "b", null, 0, 1, 0, null, 1)
        val canciones = listOf(
            fila(1, "/storage/emulated/0/Download/Nepantla/Ana/Luz/01 Uno.flac", com.project.nepantla.OrigenArchivo.MEDIASTORE, null),
            fila(-2, "$base/01%20Uno.dsf", com.project.nepantla.OrigenArchivo.CARPETA, com.project.nepantla.ARBOL_PREDETERMINADO),
            fila(3, "/storage/emulated/0/Music/01 Uno.flac", com.project.nepantla.OrigenArchivo.MEDIASTORE, null)
        )
        assertEquals(listOf(1L, -2L), com.project.nepantla.letrasQueCambiaron(canciones, listOf(letra), emptyList(), emptyMap()).map { it.id })
    }

    @Test
    fun el_avance_viaja_al_que_envia() {
        val e = Envio("envio-00", "t", recibo = true, titulo = "Luz", estado = EstadoEnvio.PASANDO, hechos = 1, total = 4, bytes = 25, bytesTotal = 100)
        val alla = Envio("envio-00", "yo", recibo = false, titulo = "Luz").con(JSONObject(e.aJson().toString()))
        assertEquals(e.copy(telefono = "yo", recibo = false), alla)
        assertEquals(0.25f, alla.avance)
        assertEquals(EstadoEnvio.PASANDO, alla.con(JSONObject("""{"estado":"?","hechos":-5}""")).estado)
        assertTrue(Envio.esId("envio-00") && !Envio.esId("../x") && !Envio.esId(null))
    }
}
