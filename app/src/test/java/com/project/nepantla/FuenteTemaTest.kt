package com.project.nepantla

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

// Las fuentes de prueba se arman aquí: las de verdad son de alguien
class FuenteTemaTest {

    private fun tabla(largo: Int, llenar: ByteBuffer.() -> Unit = {}): ByteArray = ByteBuffer.allocate(largo).apply(llenar).array()

    // Tres letras de 4 bytes cada una
    private val tablas = linkedMapOf(
        "head" to tabla(54) { putInt(12, 0x5F0F3CF5); putShort(18, 1000); putShort(50, 0) },
        "hhea" to tabla(36) { putShort(34, 3) },
        "maxp" to tabla(32) { putInt(0, 0x00010000); putShort(4, 3) },
        "hmtx" to tabla(12),
        "cmap" to tabla(5),
        "loca" to tabla(8) { putShort(0, 0); putShort(2, 2); putShort(4, 4); putShort(6, 6) },
        "glyf" to tabla(12)
    )

    private fun fuente(t: Map<String, ByteArray> = tablas, firma: Int = 0x00010000): ByteArray {
        val s = ByteArrayOutputStream()
        s.write(ByteBuffer.allocate(12).putInt(firma).putShort(t.size.toShort()).array())
        var sitio = 12 + t.size * 16
        for ((n, d) in t) { s.write(n.toByteArray()); s.write(ByteBuffer.allocate(12).putInt(0).putInt(sitio).putInt(d.size).array()); sitio += d.size }
        t.values.forEach(s::write)
        return s.toByteArray()
    }

    private fun bien(b: ByteArray) = (revisarFuente(b) as LecturaFuente.Bien).datos
    private fun mal(b: ByteArray) = (revisarFuente(b) as LecturaFuente.Mal).porQue
    private fun con(n: String, d: ByteArray?) = fuente(LinkedHashMap(tablas).apply { if (d == null) remove(n) else put(n, d) })

    @Test
    fun una_buena_se_queda_solo_con_lo_necesario() {
        val b = bien(con("SVG ", ByteArray(100) { 7 }))
        assertEquals(tablas.size, ByteBuffer.wrap(b).getShort(4).toInt())
        assertTrue("SVG " !in String(b, Charsets.ISO_8859_1))
        assertArrayEquals(b, bien(b)) // revisar la ya revisada no la cambia: su huella es siempre la misma
        assertArrayEquals(b, bien(fuente()))
        assertEquals(0, b.size % 4)
    }

    @Test
    fun una_mala_dice_por_que() {
        assertTrue("no es una fuente" in mal(ByteArray(0)))
        assertTrue("no es una fuente" in mal("<html>hola, no soy una fuente</html>".toByteArray()))
        assertTrue(".ttc" in mal(fuente(firma = 0x74746366)))
        assertTrue(".woff" in mal(fuente(firma = 0x774F4632)))
        assertTrue("pesa demasiado" in mal(ByteArray(MAXIMO_FUENTE + 1)))
        assertTrue("no trae letras" in mal(con("glyf", null)))
        for (n in listOf("cmap", "head", "hhea", "hmtx", "maxp")) assertTrue(n, "dañada" in mal(con(n, null)))
        assertTrue("dañada" in mal(con("loca", tabla(6))))
        assertTrue("dañada" in mal(con("loca", tabla(8) { putShort(6, 900) }))) // una letra fuera del archivo
        assertTrue("dañada" in mal(con("hmtx", tabla(11))))
        assertTrue("dañada" in mal(fuente().copyOf(200)))
        // Una tabla que dice estar más allá de los 4 GB
        assertTrue("dañada" in mal(fuente().also { ByteBuffer.wrap(it).putInt(12 + 8, -1).putInt(12 + 12, -1) }))
    }

    @Test(timeout = 60_000)
    fun la_basura_nunca_falla() {
        val azar = Random(5)
        val buena = fuente()
        repeat(100_000) {
            val b = buena.copyOf(if (azar.nextInt(4) == 0) azar.nextInt(buena.size + 1) else buena.size)
            repeat(1 + azar.nextInt(4)) { if (b.isNotEmpty()) b[azar.nextInt(b.size)] = azar.nextInt().toByte() }
            revisarFuente(b)
            leerPaquete(b)
        }
    }

    // ---------- El archivo ----------

    private fun zip(vararg e: Pair<String, ByteArray>) =
        ByteArrayOutputStream().also { s -> ZipOutputStream(s).use { z -> for ((n, b) in e) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } } }.toByteArray()

    @Test
    fun el_tema_viaja_con_su_fuente() {
        val texto = TEMA_ZOE.aTexto()
        fun ida(f: ByteArray?) = leerPaquete(ByteArrayOutputStream().also { escribirPaquete(it, texto, f) }.toByteArray().inputStream())!!
        assertEquals(texto, ida(null).texto)
        assertNull(ida(null).fuente)
        assertEquals(texto, ida(fuente()).texto)
        assertArrayEquals(fuente(), ida(fuente()).fuente)
    }

    @Test
    fun un_paquete_raro_no_se_abre() {
        assertNull(leerPaquete(zip("otra.txt" to ByteArray(3))))
        assertNull(leerPaquete(zip("tema.css" to ByteArray(3), "../fuente.ttf" to ByteArray(3))))
        // Pocos bytes que al abrirse son muchos
        assertNull(leerPaquete(zip("tema.css" to ByteArray(3), "fuente.ttf" to ByteArray(MAXIMO_FUENTE + 1))))
        assertNull(leerPaquete(zip("tema.css" to ByteArray(MAXIMO_TEMA * 4 + 1))))
        assertNull(leerPaquete(ByteArray(MAXIMO_TEMA * 4 + 1)))
        assertNotNull(leerPaquete(zip("tema.css" to ByteArray(3))))
        assertNull(leerPaquete(zip("tema.css" to ByteArray(300)).copyOf(40)))
    }

    @Test
    fun la_huella_es_la_de_siempre() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", huellaDe(ByteArray(0)))
        assertTrue(esHuella(huellaDe(ByteArray(0))))
    }
}
