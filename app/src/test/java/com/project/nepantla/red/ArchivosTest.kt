package com.project.nepantla.red

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random

// Nepantla Red #4: escuchar por la red
class ArchivosTest {
    private val dir = File.createTempFile("canciones", "").apply { delete(); mkdirs() }
    private val red = RedDePrueba()
    private val abiertos = ArrayList<AutoCloseable>()
    @After fun cerrar() { abiertos.forEach { it.close() }; dir.deleteRecursively() }

    private fun datos(n: Int, semilla: Int = 1) = Random(semilla).nextBytes(n)
    private class EnMemoria(val b: ByteArray, override val tamano: Long = b.size.toLong(), val alValer: () -> Boolean = { true }, val alCerrar: () -> Unit = {}) : ArchivoAbierto {
        override fun leer(posicion: Long, destino: ByteArray, n: Int): Int {
            if (posicion >= b.size) return -1
            val k = minOf(n, b.size - posicion.toInt()); b.copyInto(destino, 0, posicion.toInt(), posicion.toInt() + k); return k
        }
        override val vale get() = alValer()
        override fun close() = alCerrar()
    }
    private fun CancionRemota.todo(desde: Long = 0, paso: Int = 50_000): ByteArray {
        val s = java.io.ByteArrayOutputStream(); val b = ByteArray(paso); var p = desde
        while (true) { val n = leer(p, b, 0, paso); if (n < 0) return s.toByteArray(); s.write(b, 0, n); p += n }
    }

    // Un canal sin red, para lo que la red haría difícil de repetir
    private inner class CanalFalso(val b: ByteArray, val pedidos: MutableList<LongRange> = CopyOnWriteArrayList(), val antes: (LongRange) -> Unit = {}) : CanalDatos {
        override fun pedir(p: PedidoArchivo, desde: Long, hasta: Long, recibir: (ByteArray) -> Unit) {
            pedidos += desde until hasta
            antes(desde until hasta)
            for (i in desde until hasta step 100_000) recibir(b.copyOfRange(i.toInt(), minOf(i + 100_000, hasta).toInt()))
        }
        override fun close() = Unit
    }
    private fun pedido(b: ByteArray, id: String = "1") = PedidoArchivo(id, b.size.toLong(), "9")
    private fun cache(maximo: Long = 1L shl 30) = CacheDeCanciones(dir) { maximo }

    @Test
    fun llega_igual_por_la_red_de_verdad_y_se_puede_saltar() {
        val a = TelefonoDePrueba(red, "Sala").also { abiertos += it }; val b = TelefonoDePrueba(red, "Cocina").also { abiertos += it }
        val cancion = datos(9_000_123)
        var cerradas = 0
        a.nodo.alPedirArchivo = { id, p ->
            if (p.id != "1" || p.version != "9") throw ErrorRemoto("CAMBIO")
            EnMemoria(cancion, alValer = { Permiso.BIBLIOTECA in a.nodo.leDejo(id) }) { cerradas++ }
        }
        a.nodo.compartir(true)
        b.nodo.emparejar(Destino.En(a.foto.direcciones.single()), Permiso.BIBLIOTECA, a.foto.codigos.getValue(Permiso.BIBLIOTECA))
        esperar("conectados") { a.conectadoA(b) && b.conectadoA(a) }
        val p = pedido(cancion)
        val c = CancionRemota(cache().abrir(a.id, p), p, { b.nodo.abrirCanal(a.id) }, { true })
        // Como un motor: el principio, el final, y el resto
        val cola = c.todo(9_000_000)
        assertArrayEquals(cancion.copyOfRange(9_000_000, 9_000_123), cola)
        assertArrayEquals(cancion, c.todo())
        c.close()
        // Otra versión, otro id, o un rango imposible
        b.nodo.abrirCanal(a.id).use { canal ->
            fun error(q: PedidoArchivo, d: Long, h: Long) = assertThrows(ErrorRemoto::class.java) { canal.pedir(q, d, h) {} }.clave
            assertEquals("CAMBIO", error(p.copy(version = "8"), 0, 10))
            assertEquals("CAMBIO", error(p.copy(id = "../1"), 0, 10))
            assertEquals("CAMBIO", error(p.copy(tamano = 50), 0, 10))
            for ((d, h) in listOf(-1L to 5L, 5L to 5L, 0L to 9_000_124L, 0L to MAXIMO_RANGO + 1)) assertEquals("MAL_ESCRITO", error(p, d, h))
            var n = 0L; canal.pedir(p, 5, 300_005) { n += it.size }; assertEquals("y la conexión sigue sirviendo", 300_000L, n)
            // Al dejar de compartir, ni una más
            a.nodo.compartir(false)
            assertTrue(runCatching { canal.pedir(p, 0, 10) {} }.isFailure)
        }
        esperar("lo abierto se cierra") { cerradas > 0 }
        assertTrue(runCatching { b.nodo.abrirCanal(a.id) }.isFailure)
    }

    @Test
    fun el_que_no_puede_llamar_le_pide_al_otro_que_llame() {
        val a = TelefonoDePrueba(red, "Motorola").also { abiertos += it }; val b = TelefonoDePrueba(red, "LG").also { abiertos += it }
        val cancion = datos(2_000_000)
        val quien = CopyOnWriteArrayList<String>()
        a.nodo.alPedirArchivo = { id, _ -> quien += id; EnMemoria(cancion, alValer = { Permiso.BIBLIOTECA in a.nodo.leDejo(id) }) }
        a.nodo.compartir(true)
        b.nodo.emparejar(Destino.En(a.foto.direcciones.single()), Permiso.BIBLIOTECA, a.foto.codigos.getValue(Permiso.BIBLIOTECA))
        esperar("conectados") { a.conectadoA(b) && b.conectadoA(a) }
        b.sinSalida = true
        val p = pedido(cancion)
        val c = CancionRemota(cache().abrir(a.id, p), p, { b.nodo.abrirCanal(a.id) }, { true })
        assertArrayEquals(cancion, c.todo())
        c.close()
        assertEquals("lo manda el mismo, a quien se le deja", listOf(b.id), quien.toList())
        // La segunda ya no pierde el tiempo intentándolo
        val antes = b.intentosDeSalir
        b.nodo.abrirCanal(a.id).use { k -> var n = 0; k.pedir(p, 0, 1_000) { n += it.size }; assertEquals(1_000, n) }
        assertEquals(antes, b.intentosDeSalir)
        // Sin permiso, tampoco al revés; y nadie se cuela con una «vez» inventada
        a.nodo.compartir(false)
        assertTrue(runCatching { b.nodo.abrirCanal(a.id) }.isFailure)
        a.nodo.compartir(true)
        esperar("otra vez") { b.foto.conectados[a.id]?.deja?.isNotEmpty() == true }
        assertEquals("NO_LLEGO", assertThrows(ErrorRemoto::class.java) { b.nodo.pedir(a.id, "datos.llama", JSONObject().put("vez", "inventada")) }.clave)
    }

    @Test
    fun un_salto_se_atiende_antes_que_lo_que_iba() {
        val cancion = datos(40 * TROZO + 77)
        val canal = CanalFalso(cancion) { Thread.sleep(20) }
        val p = pedido(cancion)
        val c = CancionRemota(cache().abrir("t", p), p, { canal }, { true })
        val b = ByteArray(1_000)
        assertEquals(1_000, c.leer(0, b, 0, 1_000))
        val en = 30L * TROZO + 5
        assertEquals(1_000, c.leer(en, b, 0, 1_000))
        assertArrayEquals(cancion.copyOfRange(en.toInt(), en.toInt() + 1_000), b)
        val i = canal.pedidos.indexOfFirst { en in it }
        assertTrue("a los pocos pedidos: $i", i in 1..5)
        assertTrue("y uno corto", canal.pedidos[i].let { it.last - it.first } <= TROZO)
        assertArrayEquals(cancion, c.todo())
        assertEquals("nada se pide dos veces", cancion.size.toLong(), canal.pedidos.sumOf { it.last - it.first + 1 })
        c.close()
    }

    @Test
    fun lo_ya_escuchado_no_se_vuelve_a_pedir() {
        val cancion = datos(5 * TROZO + 1)
        val p = pedido(cancion)
        var veces = 0
        val k = cache()
        // Se corta a la mitad
        val media = CancionRemota(k.abrir("t", p), p, { CanalFalso(cancion) { r -> if (r.first >= 3L * TROZO) throw IOException("corte") } }, { false })
        assertThrows(IOException::class.java) { media.todo() }
        media.close(); k.soltar("t", p)
        val pedidos = CopyOnWriteArrayList<LongRange>()
        esperar("se guardó hasta ahí") { k.usado() == 3L * TROZO }
        val copia = k.abrir("t", p)
        val otra = CancionRemota(copia, p, { veces++; CanalFalso(cancion, pedidos) }, { true })
        assertArrayEquals(cancion, otra.todo())
        assertEquals("solo lo que faltaba", 3L * TROZO, pedidos.minOf { it.first })
        esperar("entera") { copia.completa }
        otra.close(); copia.close(); k.soltar("t", p)
        // Entera: ni una conexión
        val sinRed = CancionRemota(k.abrir("t", p), p, { throw AssertionError("no hacía falta") }, { false })
        assertArrayEquals(cancion, sinRed.todo())
        assertEquals(1, veces)
        // Si el archivo cambió allá, es otra copia
        assertFalse(k.abrir("t", p.copy(version = "10")).tieneTrozo(0))
    }

    @Test
    fun un_corte_corto_se_espera_y_uno_largo_da_error() {
        val cancion = datos(6 * TROZO)
        val p = pedido(cancion)
        var cortes = 3
        val c = CancionRemota(cache().abrir("t", p), p, { if (cortes-- > 0) throw IOException("sin red") else CanalFalso(cancion) }, { true })
        assertArrayEquals("se reintenta solo", cancion, c.todo())
        c.close()
        val q = pedido(cancion, "2")
        fun mide(que: () -> Unit) = System.nanoTime().let { t -> que(); (System.nanoTime() - t) / 1_000_000 }
        val lenta = CancionRemota(cache().abrir("t", q), q, { throw IOException("sin red") }, { true })
        val ms = mide { assertThrows(IOException::class.java) { lenta.leer(0, ByteArray(9), 0, 9, 1_500) } }
        assertTrue("$ms ms", ms in 1_400..2_500)
        lenta.close()
        val ido = CancionRemota(cache().abrir("t", q), q, { throw IOException("sin red") }, { false })
        assertTrue("si se fue, no se espera", mide { assertThrows(IOException::class.java) { ido.leer(0, ByteArray(9), 0, 9) } } < 3_000)
        ido.close()
        val sinPermiso = CancionRemota(cache().abrir("t", q), q, { throw ErrorRemoto("SIN_PERMISO") }, { true })
        assertTrue(mide { assertEquals("SIN_PERMISO", assertThrows(IOException::class.java) { sinPermiso.leer(0, ByteArray(9), 0, 9) }.message) } < 1_000)
        sinPermiso.close()
        // Un emparejado que manda de más o de menos no ensucia la copia
        val raro = object : CanalDatos {
            override fun pedir(p: PedidoArchivo, desde: Long, hasta: Long, recibir: (ByteArray) -> Unit) = recibir(ByteArray((hasta - desde).toInt() + 1))
            override fun close() = Unit
        }
        val copia = cache().abrir("t", pedido(cancion, "3"))
        val mala = CancionRemota(copia, pedido(cancion, "3"), { raro }, { true })
        assertThrows(IOException::class.java) { mala.leer(0, ByteArray(9), 0, 9, 700) }
        assertEquals(0L, copia.guardados)
        mala.close()
    }

    @Test
    fun una_enorme_no_se_baja_entera_por_si_se_salta() {
        val cancion = datos(20 * TROZO)
        val p = pedido(cancion)
        val copia = cache().abrir("t", p)
        val c = CancionRemota(copia, p, { CanalFalso(cancion) }, { true }, ventana = 4L * TROZO)
        c.leer(0, ByteArray(9), 0, 9)
        Thread.sleep(300)
        assertTrue("${copia.guardados / TROZO}", copia.guardados in 4L * TROZO..9L * TROZO)
        c.leer(8L * TROZO, ByteArray(9), 0, 9)
        esperar("al avanzar, sigue") { copia.guardados >= 12L * TROZO }
        c.close()
    }

    @Test
    fun la_cache_respeta_su_tope_y_lo_que_suena() {
        var tope = 10L * TROZO
        val k = CacheDeCanciones(dir) { tope }
        fun bajar(id: String): PedidoArchivo {
            val b = datos(3 * TROZO, id.hashCode()); val p = pedido(b, id); val copia = k.abrir("t", p)
            CancionRemota(copia, p, { CanalFalso(b) }, { true }).let { c -> assertArrayEquals(b, c.todo()); esperar("entera") { copia.completa }; c.close() }
            copia.close(); Thread.sleep(15)
            return p
        }
        val (a, b, c) = listOf("a", "b", "c").map(::bajar)
        k.soltar("t", b); k.soltar("t", c) // «a» sigue sonando
        assertEquals(9L * TROZO, k.usado())
        val d = bajar("d"); k.soltar("t", d)
        assertTrue("se fue la más vieja que no suena", k.usado() == 9L * TROZO && k.abrir("t", a).completa && !k.abrir("t", b).completa)
        k.soltar("t", b); k.soltar("t", a)
        tope = 0; k.recortar()
        assertTrue("la que suena se queda", k.abrir("t", a).completa); k.soltar("t", a)
        k.vaciar()
        assertTrue(k.abrir("t", a).completa); k.soltar("t", a); k.soltar("t", a)
        k.vaciar()
        assertEquals(0L, k.usado())
        // Un mapa que no cuadra con el archivo no vale
        val p = bajar("z"); k.soltar("t", p); k.soltar("t", p)
        dir.listFiles()!!.first { it.name.endsWith(".datos") }.writeBytes(ByteArray(5))
        assertFalse(k.abrir("t", p).tieneTrozo(0))
    }

    @Test
    fun la_ficha_lleva_lo_necesario_para_pedirla() {
        val f = FichaBiblioteca(Ficha("5", "x", "y", "z", null, 1), tamano = 77, modificado = 12, extension = "flac")
        val v = FichaBiblioteca.de(JSONObject(f.aJson().toString()))!!
        assertEquals(PedidoArchivo("5", 77, "12"), v.pedido)
        assertEquals("flac", v.extension)
        assertEquals(null, FichaBiblioteca.de(JSONObject("""{"id":"5","ex":"../x"}"""))!!.let { it.pedido ?: it.extension })
    }
}
