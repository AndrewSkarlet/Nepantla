package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.pow

// Lo que ven los visualizadores
class MusicaVisibleTest {
    private fun numeros(izquierda: Float = 0f, derecha: Float = 0f, pico: Float = 0f, graves: Float = 0f, bpm: Float = Float.NaN, banda: Float = 0f) =
        FloatArray(NUMEROS_VISUALES) { banda }.also { it[0] = izquierda; it[1] = derecha; it[2] = pico; it[3] = 0f; it[4] = graves; it[5] = bpm }

    private fun MusicaVisible.pasar(segundos: Float, n: FloatArray?, porSegundo: Int = 60, bpm: Float? = null) =
        repeat((segundos * porSegundo).toInt()) { avanzar(n, 1f / porSegundo, bpm) }

    private fun dbfs(db: Double) = 10.0.pow(db / 20).toFloat()

    @Test
    fun `cada aguja sigue a su canal y marca lo que toca`() {
        val m = MusicaVisible()
        m.pasar(1f, numeros(izquierda = dbfs(-9.0), derecha = dbfs(-19.0)))
        assertEquals(lugarEnVu(0.0), m.agujas[0], 0.005f)
        assertEquals(lugarEnVu(-10.0), m.agujas[1], 0.005f)
        assertTrue(lugarEnVu(-20.0) > 0f && lugarEnVu(3.0) == 1f)
        assertTrue(anguloDeAguja(0f) == -anguloDeAguja(1f) && anguloDeAguja(0.5f) == 0f)
        // Lo más fuerte no la saca de la carátula
        m.pasar(1f, numeros(1f, 1f))
        assertTrue(m.agujas[0] <= 1.07f)
    }

    @Test
    fun `una aguja llega en unos 300 ms, a cualquier velocidad de pantalla`() {
        val lugares = listOf(60, 90, 120).map { hz -> MusicaVisible().apply { pasar(0.3f, numeros(dbfs(-9.0)), hz) }.agujas[0] / lugarEnVu(0.0) }
        lugares.forEach { assertTrue("$it", it in 0.97f..1f) }
    }

    @Test
    fun `la luz del pico se queda un momento y solo en su canal`() {
        val m = MusicaVisible()
        m.avanzar(numeros(pico = 1f), 0.016f)
        assertTrue(m.picos[0]); assertFalse(m.picos[1])
        m.pasar(0.2f, numeros()); assertTrue(m.picos[0])
        m.pasar(0.5f, numeros()); assertFalse(m.picos[0])
    }

    @Test
    fun `las bandas suben rapido, bajan despacio, y su tope cae al final`() {
        val m = MusicaVisible()
        m.pasar(0.1f, numeros(banda = 0.8f))
        assertTrue(m.bandas.all { it > 0.75f })
        m.pasar(0.2f, null)
        assertTrue(m.bandas.all { it in 0.4f..0.6f } && m.topes.all { it > 0.75f })
        m.pasar(3f, null)
        assertTrue(m.bandas.all { it == 0f } && m.topes.all { it == 0f })
    }

    @Test
    fun `el agujero avanza mas con musica rapida, y en silencio casi se detiene`() {
        fun recorrido(bpm: Float?, n: FloatArray?) = MusicaVisible().run { pasar(3f, n, bpm = bpm); val a = avance; pasar(5f, n, bpm = bpm); avance - a }
        val suena = numeros(0.2f, 0.2f)
        val (lenta, media, rapida) = listOf(70f, 110f, 170f).map { recorrido(it, suena) }
        assertTrue("$lenta $media $rapida", lenta * 1.5f < media && media * 1.5f < rapida)
        assertTrue(recorrido(170f, null) < lenta / 3)
        assertTrue(recorrido(170f, numeros()) < lenta / 3)
    }

    @Test
    fun `manda el BPM de la biblioteca, y sin el, el que estima Core`() {
        val m = MusicaVisible()
        m.avanzar(numeros(0.2f, bpm = 90f), 0.016f, 128f); assertEquals(128f, m.bpm)
        m.avanzar(numeros(0.2f, bpm = 90f), 0.016f); assertEquals(90f, m.bpm)
        m.avanzar(numeros(0.2f), 0.016f); assertNull(m.bpm)
        for (raro in listOf(null, Float.NaN, 0f, -5f, 1e9f)) assertTrue(rapidezDe(raro) in 0.25f..3f)
    }

    // Volver de otra app deja un hueco grande entre dos cuadros
    @Test
    fun `un hueco largo no da un salto`() {
        val m = MusicaVisible()
        m.pasar(1f, numeros(0.3f, 0.3f), bpm = 180f)
        val antes = m.avance
        m.avanzar(numeros(0.3f, 0.3f), 600f, 180f)
        assertTrue(m.avance - antes < 0.5f)
    }

    @Test
    fun `cada parte de la imagen lleva su banda`() = assertEquals((0 until BANDAS_VISUALES).toList(), BANDA_DE_CADA_PARTE.sorted())

    @Test
    fun `el agujero no dibuja pixeles de mas`() {
        assertEquals(1f, escalaDelAgujero(720f, 1200f))
        val e = escalaDelAgujero(1440f, 3120f)
        assertEquals(900_000f, 1440f * e * 3120f * e, 5_000f)
    }

    // Los dos lados se ponen de acuerdo a mano: si Core cambia cuántas bandas manda, aquí se nota
    @Test
    fun `Core manda lo que la app espera`() {
        val core = File("../motor/src/visual.rs").readText()
        fun numero(n: String) = Regex("""const $n: usize = (\d+);""").find(core)!!.groupValues[1].toInt()
        assertEquals(BANDAS_VISUALES, numero("BANDAS"))
        assertEquals(NUMEROS_VISUALES, numero("SUELTOS") + numero("BANDAS"))
    }

    @Test
    fun `cada uniforme que pone la app esta en el programa del agujero`() {
        val programa = File("src/main/assets/visualizadores/agujero_negro.agsl").readText()
        val declarados = Regex("""uniform float\d? (\w+);""").findAll(programa).map { it.groupValues[1] }.toSet()
        val puestos = Regex("""setFloatUniform\("(\w+)"""").findAll(File("src/main/java/com/project/nepantla/Visualizadores.kt").readText()).map { it.groupValues[1] }.toSet()
        assertEquals(declarados, puestos)
    }
}
