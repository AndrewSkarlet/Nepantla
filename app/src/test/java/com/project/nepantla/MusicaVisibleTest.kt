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
    fun `el foquito del VU parpadea al pasar de 0, cada canal por su lado y sin ir demasiado rapido`() {
        // Cuántas veces se enciende en 10 segundos, y qué tan fuerte. Con saltos en el volumen, para que entre y salga de la zona roja
        fun destellos(nivel: Float, corta: Boolean = false): Pair<Int, Float> {
            val m = MusicaVisible()
            var veces = 0; var antes = 0f; var fuerte = 0f
            repeat(600) { i ->
                m.avanzar(numeros(if (corta && i / 4 % 2 == 0) 0f else nivel, 0.05f), 1f / 60)
                if (m.luces[0] > antes) veces++
                antes = m.luces[0]; fuerte = maxOf(fuerte, antes)
                assertEquals(0f, m.luces[1], 0f)
            }
            return veces to fuerte
        }
        val alFinal = 10.0.pow(-6 / 20.0).toFloat()
        assertEquals(0, destellos(alFinal * 0.69f).first)
        val (pocas, tenue) = destellos(alFinal * 0.74f)
        val (muchas, fuerte) = destellos(alFinal)
        assertTrue("$pocas $muchas", pocas in 14..18 && muchas in 26..31)
        assertTrue("$tenue $fuerte", fuerte > 0.9f && tenue < 0.6f)
        assertTrue(destellos(1f, corta = true).first <= 31)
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

    @Test
    fun `la imagen sigue lo que se eligio`() {
        // Un segundo flojo y luego sube solo una cosa
        fun sube(f: FuenteVisual, cambia: FloatArray.() -> Unit) = MusicaVisible().run {
            val base = numeros(0.05f, 0.05f, banda = 0.3f)
            repeat(60) { avanzar(base, 1f / 60, null, f) }
            repeat(120) { avanzar(numeros(0.05f, 0.05f, banda = 0.3f).apply { fill(0.8f, 14, 23); this[0] = 0.4f; this[1] = 0.4f }, 1f / 60, null, f) }
            repeat(60) { avanzar(base, 1f / 60, null, f) }
            val antes = empuje
            repeat(12) { avanzar(base.copyOf().apply(cambia), 1f / 60, null, f) }
            empuje - antes
        }
        val graves: FloatArray.() -> Unit = { this[4] = 1f }
        val voz: FloatArray.() -> Unit = { fill(0.8f, 14, 23) }
        val todo: FloatArray.() -> Unit = { this[0] = 0.4f; this[1] = 0.4f }
        for ((f, suya) in listOf(FuenteVisual.GRAVES to graves, FuenteVisual.VOZ to voz, FuenteVisual.GENERAL to todo)) for (c in listOf(graves, voz, todo)) {
            val v = sube(f, c)
            assertTrue("$f: $v", if (c === suya) v > 0.7f else v < 0.05f)
        }
    }

    @Test
    fun `los chorros suben en la parte fuerte y se guardan en silencio`() {
        val m = MusicaVisible()
        m.pasar(4f, numeros(0.3f, 0.3f)); assertTrue(m.chorro > 0.9f)
        m.pasar(4f, numeros(0.12f, 0.12f)); assertTrue("${m.chorro}", m.chorro < 0.15f)
        m.pasar(1.5f, numeros(0.3f, 0.3f)); assertTrue(m.chorro > 0.8f)
        m.pasar(5f, null); assertTrue(m.chorro < 0.01f)
    }

    @Test
    fun `pocas particulas en lo tranquilo, muchas en lo fuerte y ninguna en silencio`() {
        val m = MusicaVisible()
        m.pasar(4f, numeros(0.3f, 0.3f).apply { this[4] = 0.8f }); assertTrue("${m.subida}", m.subida > 0.8f)
        m.pasar(4f, numeros(0.12f, 0.12f).apply { this[4] = 0.2f }); assertTrue("${m.subida}", m.subida in 0.05f..0.35f)
        m.pasar(4f, null); assertTrue(m.subida < 0.01f)
    }

    @Test
    fun `la lluvia cae hasta el piso y ahi salpica, y las chispas solo suben`() {
        val gotas = Particulas()
        repeat(300) {
            gotas.avanzar(TipoParticula.LLUVIA, 1f / 60, 1f, 0f, true, 2.2f)
            for (i in 0 until gotas.vivas) assertTrue(if (gotas.vy[i] > 0f) gotas.edad[i] == 0f else gotas.y[i] in 1.8f..2.2f)
        }
        assertTrue((0 until gotas.vivas).any { gotas.vy[it] == 0f })
        val chispas = Particulas()
        repeat(300) { chispas.avanzar(TipoParticula.CHISPAS, 1f / 60, 1f, 0f, true, 2.2f); for (i in 0 until chispas.vivas) assertTrue(chispas.vy[i] < 0f) }
    }

    @Test
    fun `el retraso entrega lo de hace un momento`() {
        for (hz in listOf(60, 144)) {
            val r = Retardo()
            val n = numeros()
            var dado: Float? = null
            for (i in 1..200) { n[0] = i.toFloat(); dado = r.pasar(n, 1f / hz, 0.4f)?.get(0) }
            assertEquals(200f - 0.4f * hz, dado!!, 1.1f)
            // La pausa también llega tarde, y sin retraso no se toca nada
            assertTrue(r.pasar(null, 1f / hz, 0.4f) != null)
            repeat(hz) { r.pasar(null, 1f / hz, 0.4f) }
            assertNull(r.pasar(null, 1f / hz, 0.4f))
            assertTrue(r.pasar(n, 1f / hz, 0f) === n)
        }
    }

    @Test
    fun `salen mas particulas cuando la musica sube, y nunca de mas`() {
        for (t in TipoParticula.entries - TipoParticula.NINGUNA) {
            fun cuantas(empuje: Float, suena: Boolean = true) = Particulas().run { repeat(60) { avanzar(t, 1f / 60, empuje, 0f, suena, 2.2f) }; vivas }
            assertEquals("$t", 0, cuantas(1f, suena = false))
            assertTrue("$t", cuantas(1f) > cuantas(0f) * 1.8f)
            val p = Particulas()
            repeat(60 * 60) {
                p.avanzar(t, 1f / 60, 1f, 1f, true, 2.2f)
                for (i in 0 until p.vivas) assertTrue("$t", p.x[i].isFinite() && p.y[i] in -0.4f..2.4f && p.edad[i] < 1f)
            }
            assertTrue("$t", p.vivas in 1..PARTICULAS_MAX)
            // Al callarse la música, las que quedan terminan
            repeat(60 * 25) { p.avanzar(t, 1f / 60, 0f, 0f, false, 2.2f) }
            assertEquals("$t", 0, p.vivas)
        }
    }

    // El aro mide 0.92 del radio: los números de las orillas tienen que caber dentro
    @Test
    fun `lo que marca el VU redondo cabe en su caratula`() {
        val (eje, largo) = ejeDeAguja(androidx.compose.ui.geometry.Size(200f, 200f))
        for (a in listOf(anguloDeAguja(0f), 0f, anguloDeAguja(1f))) {
            val r = Math.toRadians(a.toDouble())
            val lejos = kotlin.math.hypot(kotlin.math.sin(r) * largo * 1.17, eje.y - 100 - kotlin.math.cos(r) * largo * 1.17)
            assertTrue("$a: $lejos", lejos < 86)
        }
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
