package com.project.nepantla.sonda

import com.project.nepantla.sonda.directo.GeneradorDop
import com.project.nepantla.sonda.directo.GeneradorDop.Etapa
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Convierte la señal DoP de vuelta a PCM (bits DSD → ±1, paso bajo CIC de orden 5 con promedios de
 * 64 muestras y diezmado ×64 → 44,1 kHz) y mide lo que quedó.
 */
class GeneradorDopTest {
    private val tasaPcm = GeneradorDop.TASA_DSD64 / 64 // 44 100

    /** Canal izquierdo: comprueba los marcadores y devuelve los bits DSD como ±1. */
    private fun bitsDsd(senal: IntArray): DoubleArray {
        val frames = senal.size / 2
        val out = DoubleArray(frames * 16)
        for (n in 0 until frames) {
            val w = senal[2 * n]
            assertEquals("marcador del frame $n", GeneradorDop.marcador(n.toLong()), (w ushr 24) and 0xFF)
            assertEquals("bits 7:0 en cero", 0, w and 0xFF)
            assertEquals("L = R", w, senal[2 * n + 1])
            val dsd = (w ushr 8) and 0xFFFF
            for (k in 0 until 16) out[n * 16 + k] = if ((dsd shr (15 - k)) and 1 == 1) 1.0 else -1.0
        }
        return out
    }

    /** Paso bajo + diezmado: promedio móvil de 64 bits cinco veces, una muestra cada 64 bits. */
    private fun aPcm(bits: DoubleArray): DoubleArray {
        fun promedio(x: DoubleArray): DoubleArray {
            val y = DoubleArray(x.size)
            var s = 0.0
            for (i in x.indices) {
                s += x[i]
                if (i >= 64) s -= x[i - 64]
                y[i] = s / 64
            }
            return y
        }
        // Cinco promedios en cascada (filtro CIC de orden 5): rechaza el ruido de cuantización que el
        // modulador empuja hacia arriba antes de diezmar
        var f = bits
        repeat(5) { f = promedio(f) }
        return DoubleArray(f.size / 64) { f[it * 64 + 63] }
    }

    /** Amplitud de la componente a [hz] (DFT sobre un número entero de ciclos). */
    private fun amplitud(x: DoubleArray, desde: Int, n: Int, hz: Double): Double {
        var re = 0.0
        var im = 0.0
        for (i in 0 until n) {
            val a = 2 * PI * hz * (desde + i) / tasaPcm
            re += x[desde + i] * cos(a)
            im += x[desde + i] * sin(a)
        }
        return 2 * sqrt(re * re + im * im) / n
    }

    @Test
    fun tonoDe1kHzAMenos40dB() {
        val pcm = aPcm(bitsDsd(GeneradorDop.senal(Etapa.TONO)))
        // Tramo estable: entre 1,0 y 2,0 s (el tono va de 0,5 a 2,5 s con fundidos de 0,5 s): 1000 ciclos
        val desde = tasaPcm
        val n = tasaPcm
        val a = amplitud(pcm, desde, n, 1000.0)
        val db = 20 * log10(a / 0.5) // respecto al 0 dB DSD (50 % de modulación)
        assertEquals("nivel respecto al 0 dB DSD", -40.0, db, 0.3)
        // La frecuencia: el pico entre 900 y 1100 Hz está en 1000 Hz
        val pico = (900..1100 step 10).maxByOrNull { amplitud(pcm, desde, n, it.toDouble()) }
        assertEquals(1000, pico)
        // Ruido en banda de audio muy por debajo del tono: residuo tras quitar el seno a 1 kHz
        var re = 0.0; var im = 0.0
        for (i in 0 until n) { val ang = 2 * PI * 1000.0 * (desde + i) / tasaPcm; re += pcm[desde + i] * cos(ang); im += pcm[desde + i] * sin(ang) }
        re = 2 * re / n; im = 2 * im / n
        var residuo = 0.0
        for (i in 0 until n) { val ang = 2 * PI * 1000.0 * (desde + i) / tasaPcm; val e = pcm[desde + i] - (re * cos(ang) + im * sin(ang)); residuo += e * e }
        val snr = 20 * log10((a / sqrt(2.0)) / sqrt(residuo / n))
        println("SNR en banda: $snr dB")
        assertTrue("SNR $snr dB", snr > 30)
    }

    @Test
    fun silencioDsdDaSilencio() {
        val pcm = aPcm(bitsDsd(GeneradorDop.senal(Etapa.SILENCIO)))
        // Después del arranque del filtro, todo es cero exacto (0x69 tiene promedio cero en cada byte)
        val max = pcm.copyOfRange(6, pcm.size).maxOf { abs(it) }
        assertEquals(0.0, max, 1e-12)
        // Y en la etapa con tono, los tramos de silencio también
        val conTono = aPcm(bitsDsd(GeneradorDop.senal(Etapa.TONO)))
        assertEquals(0.0, conTono.copyOfRange(6, tasaPcm / 2 - 6).maxOf { abs(it) }, 1e-12)
    }

    @Test
    fun rellenoSigueLaAlternancia() {
        val s = GeneradorDop.senal(Etapa.SILENCIO)
        assertEquals(0, (s.size / 2) % 2)
        val r = GeneradorDop.relleno()
        assertEquals(GeneradorDop.MARCADOR_A, (r[0] ushr 24) and 0xFF)
        assertEquals(GeneradorDop.MARCADOR_B, (r[2] ushr 24) and 0xFF)
        assertEquals(GeneradorDop.palabra(0x05, 0x69, 0x69), r[0])
    }
}
