package com.project.nepantla.red

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import kotlin.random.Random

// Nepantla Red #6: la misma canción en varios teléfonos
class RepetidasTest {
    private fun f(id: String, titulo: String = "Uno", artista: String = "Ana", album: String = "Luz", ms: Long = 200_000, formato: String = "FLAC", hz: Int = 44_100, bits: Int = 16, tamano: Long = 30_000_000L + id.hashCode(), ab: String? = "a-$album", pista: Int = 0, aa: String? = null) =
        FichaBiblioteca(Ficha(id, titulo, artista, album, aa, ms, pista), album = ab, formato = formato, frecuencia = hz, bits = bits, tamano = tamano, extension = formato.lowercase())
    private fun r(t: String, f: FichaBiblioteca) = CopiaRemota(t, f)
    private val huellas = HashMap<Pair<String?, String>, IntArray>()
    private fun juntar(propias: List<FichaBiblioteca>, vararg remotas: CopiaRemota) = juntarRepetidas(propias, remotas.toList()) { t, x -> huellas[t to x.id] }
    private fun huella(semilla: Int, ruido: Float = 0f): IntArray { val b = Random(semilla); val n = Random(99); return IntArray(900) { var v = b.nextInt(); for (i in 0 until 32) if (n.nextFloat() < ruido) v = v xor (1 shl i); v } }

    // Los ejemplos de las pruebas de Chromaprint
    @Test
    fun la_huella_se_descomprime_como_en_chromaprint() {
        fun leer(vararg b: Int) = HuellaDeAudio.leer(Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(b.size) { b[it].toByte() }))
        assertArrayEquals(intArrayOf(1), leer(0, 0, 0, 1, 1))
        assertArrayEquals(intArrayOf(7), leer(0, 0, 0, 1, 73, 0))
        assertArrayEquals(intArrayOf(1 shl 6), leer(0, 0, 0, 1, 7, 0))
        assertArrayEquals(intArrayOf(1 shl 8), leer(0, 0, 0, 1, 7, 2))
        assertArrayEquals(intArrayOf(1, 0), leer(0, 0, 0, 2, 65, 0))
        assertArrayEquals(intArrayOf(1, 1), leer(0, 0, 0, 2, 1, 0))
        for (malo in listOf(null, "", "@@", "AAAA", Base64.getUrlEncoder().encodeToString(byteArrayOf(0, 100, 0, 0, 1)))) assertNull(malo, HuellaDeAudio.leer(malo))
    }

    @Test
    fun la_misma_grabacion_se_reconoce_y_otra_no() {
        val a = huella(1)
        assertEquals(1f, HuellaDeAudio.parecido(a, a))
        assertTrue("en MP3", HuellaDeAudio.parecido(a, huella(1, 0.08f)) > HuellaDeAudio.IGUAL)
        assertTrue("con medio segundo de silencio delante", HuellaDeAudio.parecido(a, IntArray(4) + a) > HuellaDeAudio.IGUAL)
        assertTrue("otra", HuellaDeAudio.parecido(a, huella(2)) < HuellaDeAudio.DISTINTA)
        assertEquals("muy corta: no dice nada", 0f, HuellaDeAudio.parecido(a, IntArray(10)))
    }

    @Test
    fun en_el_mismo_album_sale_una_vez_y_suena_la_de_aqui() {
        val mia = f("1", formato = "MP3", tamano = 8_000_000)
        val suya = r("t", f("9", artista = "ANA", album = "Luz - Single", ms = 201_000, bits = 24, hz = 96_000))
        val p = juntar(listOf(mia), suya)
        assertEquals(1, p.juntas.size)
        assertEquals("1", p.ocultas["t" to "9"]?.propia?.id)
        val j = p.juntas[0]
        assertNull(elegirCopia(j, setOf("t"), bluetooth = false, preferirMejor = false))
        assertNull("sin confirmar no se cambia, ni prefiriendo la mejor", elegirCopia(j, setOf("t"), false, true))
        assertEquals("Disponible: FLAC 24/96", "Disponible: " + textoDeCalidad(mejorDisponible(j, setOf("t"))!!.ficha))
        assertNull("si no está conectado, no se ofrece", mejorDisponible(j, emptySet()))
        assertEquals(listOf("1" to "9"), p.dudosas.map { it.first.id to it.second.ficha.id })
        // Con la huella ya es seguro
        huellas[null to "1"] = huella(1); huellas["t" to "9"] = huella(1, 0.05f)
        val seguro = juntar(listOf(mia), suya)
        assertTrue(seguro.dudosas.isEmpty())
        assertEquals("también por Bluetooth: gana la calidad", "9", elegirCopia(seguro.juntas[0], setOf("t"), true, true)?.ficha?.id)
        assertNull("sin el ajuste, la de aquí", elegirCopia(seguro.juntas[0], setOf("t"), true, false))
        // Y si la huella dice que no, son dos
        huellas["t" to "9"] = huella(2)
        assertEquals(2, juntar(listOf(mia), suya).juntas.size)
    }

    @Test
    fun lo_que_solo_se_parece_no_se_junta() {
        val mia = f("1")
        assertEquals("otra duración", 2, juntar(listOf(mia), r("t", f("9", ms = 230_000))).juntas.size)
        assertEquals("sin duración y en otro álbum no se sabe", 0, juntar(listOf(mia), r("t", f("9", album = "Sol", ms = 0))).juntas[0].copias.size)
        assertEquals("otro título", 2, juntar(listOf(mia), r("t", f("9", titulo = "Uno (En vivo)"))).juntas.size)
        assertEquals("el invitado puede ir en cualquier lado", 1, juntar(listOf(f("1", titulo = "Uno (feat. Sol)")), r("t", f("9", artista = "Ana, Sol"))).juntas.size)
        assertEquals("el mismo archivo, sin huella: seguro", true, juntar(listOf(mia), r("t", mia.copy(ficha = mia.ficha.copy(id = "9")))).juntas[0].copias[0].segura)
        // En otro álbum salen las dos, pero se sabe que hay otra copia
        val otro = juntar(listOf(f("1", formato = "MP3", tamano = 8_000_000)), r("t", f("9", album = "Grandes éxitos")))
        assertEquals(2 to 0, otro.juntas.size to otro.ocultas.size)
        assertEquals(1, otro.juntas[0].copias.size)
        assertNull("sin confirmar y en otro álbum, no se ofrece", mejorDisponible(otro.juntas[0], setOf("t")))
        // Dos del mismo teléfono no se tocan
        assertEquals(2, juntar(emptyList(), r("t", f("8")), r("t", f("9"))).juntas.size)
    }

    // Andrew, 27 dic 2026: tenía el álbum y le salían las del otro teléfono
    @Test
    fun el_mismo_album_con_otras_etiquetas_sale_una_vez() {
        fun una(que: String, a: FichaBiblioteca, b: FichaBiblioteca) = juntar(listOf(a), r("t", b)).let { p -> assertEquals(que, 1 to setOf("t" to "9"), p.juntas.size to p.ocultas.keys) }
        fun dos(que: String, a: FichaBiblioteca, b: FichaBiblioteca) = assertEquals(que, 2, juntar(listOf(a), r("t", b)).juntas.size)
        una("acentos", f("1", "Canción", "Ánima", "Corazón"), f("9", "Cancion", "Anima", "Corazon"))
        una("signos", f("1", "Don’t Stop…"), f("9", "Don't stop"))
        una("otra edición", f("1", "Uno (2011 Remaster)", album = "Luz (Deluxe Edition)"), f("9", "Uno - Remastered 2011"))
        una("el número en el título", f("1", pista = 3), f("9", "03 - Uno", pista = 3))
        una("un artista por canción y el otro por álbum", f("1", artista = "Ana y Sol", aa = "Varios"), f("9", artista = "Varios"))
        una("sin artista", f("1"), f("9", artista = "<unknown>"))
        una("sin duración", f("1"), f("9", ms = 0))
        una("la misma pista, con otro silencio al final", f("1", pista = 3), f("9", ms = 207_000, pista = 3))
        huellas[null to "1"] = huella(1); huellas["t" to "9"] = huella(2)
        una("la misma pista con otra masterización", f("1", pista = 3), f("9", pista = 3))
        huellas.clear()
        dos("en vivo es otra", f("1"), f("9", "Uno (Live, 2011 Remaster)"))
        dos("otra pista con el mismo título", f("1", pista = 1), f("9", ms = 207_000, pista = 9))
        dos("otro artista con el mismo álbum y título", f("1"), f("9", artista = "Luis"))
        dos("un título que empieza con número", f("1", "99 Globos"), f("9", "Globos"))
        dos("en otros idiomas, las marcas cuentan", f("1", "か"), f("9", "が"))
        assertEquals("un título de solo signos", 2, juntar(listOf(f("1", "÷")), r("t", f("9", "×"))).juntas.size)
    }

    @Test
    fun un_disco_en_un_solo_archivo_no_sale_si_aqui_esta_en_canciones() {
        val aqui = (1..10).map { f("$it", "Canción $it", ms = 240_000, pista = it) }
        val disco = f("9", "Luz", ms = 2_403_000)
        val p = juntar(aqui, r("t", disco))
        assertEquals(setOf("t" to "9") to 10, p.discos to p.juntas.size)
        assertEquals("si aquí falta una, sí sale", 10, juntar(aqui.drop(1), r("t", disco)).juntas.size)
        assertEquals("aunque aquí esté también el archivo entero", 11, juntar(aqui + f("20", "Luz", ms = 2_403_000), r("t", disco)).juntas.size)
        assertTrue("una canción larga cualquiera", juntar(aqui, r("t", f("9", "Larga", album = "Sol", ms = 2_403_000))).discos.isEmpty())
    }

    @Test
    fun de_un_album_incompleto_solo_sale_lo_que_falta() {
        val alla = (1..5).map { r("t", f("x$it", "Canción $it", album = "Luz [Deluxe]", ab = "5", pista = it)) }.toTypedArray()
        val p = juntar(listOf(f("1", "Cancion 1", ab = "77", pista = 1), f("2", "Cancion 2", ab = "77", pista = 2)), *alla)
        assertEquals(listOf("x3", "x4", "x5"), p.juntas.mapNotNull { it.principal?.ficha?.id })
        assertEquals("y van en el álbum de aquí", mapOf(("t" to "5") to "77"), albumesDeAqui(p))
    }

    @Test
    fun entre_copias_de_otros_telefonos() {
        val flac = r("sala", f("1", bits = 24, hz = 96_000, tamano = 90_000_000)); val mp3 = r("cocina", f("2", formato = "MP3", tamano = 8_000_000))
        huellas["sala" to "1"] = huella(1); huellas["cocina" to "2"] = huella(1, 0.05f)
        val p = juntar(emptyList(), mp3, flac)
        val j = p.juntas.single()
        assertEquals("se muestra la mejor", flac, j.principal)
        assertEquals(j, p.ocultas["cocina" to "2"])
        val todos = setOf("sala", "cocina")
        assertEquals(flac, elegirCopia(j, todos, bluetooth = false, preferirMejor = false))
        assertEquals("por Bluetooth, la ligera", mp3, elegirCopia(j, todos, true, false))
        assertEquals("salvo si se prefiere la mejor", flac, elegirCopia(j, todos, true, true))
        assertEquals("si la ligera se fue, la que haya", flac, elegirCopia(j, setOf("sala"), true, false))
        assertEquals(mp3, elegirCopia(j, setOf("cocina"), false, true))
    }

    @Test
    fun cual_es_mejor() {
        val dsd = f("1", formato = "DSD", bits = 1, hz = 352_800, tamano = 200_000_000); val hr = f("2", bits = 24, hz = 96_000); val cd = f("3")
        val m320 = f("4", formato = "MP3", tamano = 8_000_000); val m128 = f("5", formato = "MP3", tamano = 3_200_000); val m300 = f("6", formato = "MP3", tamano = 7_500_000)
        assertEquals(listOf("1", "2", "3", "4", "5"), listOf(m128, cd, dsd, m320, hr).sortedByDescending { it.calidad() }.map { it.id })
        assertTrue(!esMejor(m320, m300) && esMejor(m320, m128) && !esMejor(cd, cd))
        assertTrue("un FLAC pesado no es mejor que otro igual", !esMejor(cd.copy(tamano = 60_000_000), cd))
        assertEquals(listOf("DSD", "FLAC 24/96", "FLAC 16/44.1", "MP3"), listOf(dsd, hr, cd, m320).map(::textoDeCalidad))
    }

    @Test
    fun las_que_faltan_van_en_el_album_de_aqui() {
        val aqui = listOf(f("1", "Uno", ab = "77"), f("2", "Dos", ab = "77"))
        val alla = arrayOf(r("t", f("8", "Uno", ab = "5")), r("t", f("9", "Tres", ab = "5")), r("t", f("10", "Otra", album = "Sol", ab = "6")))
        assertEquals(mapOf(("t" to "5") to "77"), albumesDeAqui(juntar(aqui, *alla)))
        assertEquals("sin canciones en común, por el nombre", mapOf(("t" to "5") to "77"), albumesDeAqui(juntar(aqui, alla[1])))
        assertTrue("dos con ese nombre: no se adivina", albumesDeAqui(juntar(aqui + f("3", "Cuatro", ab = "78"), alla[1])).isEmpty())
    }

    @Test
    fun miles_de_canciones_en_un_momento() {
        val a = (1..5_000).map { f("$it", "Canción $it") }; val b = (1..5_000).map { r("t", f("x$it", "Canción ${it + 2_500}")) }
        val t = System.nanoTime(); val p = juntarRepetidas(a, b) { _, _ -> null }
        assertEquals(2_500 to 7_500, p.ocultas.size to p.juntas.size)
        assertTrue("${(System.nanoTime() - t) / 1_000_000} ms", System.nanoTime() - t < 3_000_000_000)
    }
}
