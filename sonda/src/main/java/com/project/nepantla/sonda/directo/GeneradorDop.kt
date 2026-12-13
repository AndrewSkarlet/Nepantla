package com.project.nepantla.sonda.directo

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Señal DoP64 (DSD64 empaquetado en PCM) para el experimento DoP al ES9218P. Kotlin puro (se prueba en la JVM).
 *
 * Cada muestra PCM_32 por canal lleva, de arriba abajo: el marcador DoP (bits 31:24, alterna 0x05 / 0xFA en
 * cada frame), 16 bits DSD (bits 23:8, el más antiguo en el bit 23) y 8 bits en cero. A 176,4 kHz eso son
 * 176 400 × 16 = 2,8224 Mbit/s por canal: DSD64.
 *
 * Silencio: el patrón DSD de reposo 0x69 (cuatro unos y cuatro ceros por byte: promedio cero).
 * Tono: 1 kHz, mismo en los dos canales, con un modulador sigma-delta de 2.º orden, a [NIVEL_DB] respecto al
 * 0 dB DSD (50 % de modulación), con fundido coseno de [FUNDIDO_MS] a la entrada y a la salida.
 *
 * SEGURIDAD: si el chip no reconoce DoP, reproduce estas muestras como PCM: el marcador las deja en unos
 * −27 dBFS, alternando en cada muestra (una onda cuadrada de 88,2 kHz).
 */
object GeneradorDop {
    const val TASA_DOP64 = 176_400
    const val BITS_POR_FRAME = 16
    const val TASA_DSD64 = TASA_DOP64 * BITS_POR_FRAME
    const val MARCADOR_A = 0x05
    const val MARCADOR_B = 0xFA
    const val SILENCIO_DSD = 0x69

    const val TONO_HZ = 1000.0
    /** Respecto al 0 dB DSD (50 % de modulación): amplitud 0,5 × 10^(−40/20) = 0,005 de la modulación completa. */
    const val NIVEL_DB = -40.0
    const val SILENCIO_MS = 500
    const val TONO_MS = 2000
    const val FUNDIDO_MS = 500
    const val DURACION_MS = SILENCIO_MS + TONO_MS + SILENCIO_MS

    /** Amplitud del tono como fracción de la modulación completa (±1). */
    val AMPLITUD: Double = 0.5 * 10.0.pow(NIVEL_DB / 20.0)

    enum class Etapa { SILENCIO, TONO }

    private fun frames(ms: Int) = TASA_DOP64.toLong() * ms / 1000

    /** Palabra PCM_32 de un frame DoP con su marcador y dos bytes DSD. */
    fun palabra(marcador: Int, byte1: Int, byte2: Int): Int =
        ((marcador and 0xFF) shl 24) or ((byte1 and 0xFF) shl 16) or ((byte2 and 0xFF) shl 8)

    /** Marcador del frame [n] (empieza en 0x05). */
    fun marcador(n: Long): Int = if (n % 2 == 0L) MARCADOR_A else MARCADOR_B

    /** Modulador sigma-delta de 2.º orden (realimentación de ±1). */
    private class Modulador {
        private var i1 = 0.0
        private var i2 = 0.0
        private var y = 1.0
        fun bit(x: Double): Int {
            i1 += x - y
            i2 += i1 - y
            y = if (i2 >= 0) 1.0 else -1.0
            return if (y > 0) 1 else 0
        }
    }

    /**
     * La señal completa, estéreo intercalado (L, R): [SILENCIO_MS] de silencio DSD, [TONO_MS] de tono (o de
     * silencio, en la etapa 1) y [SILENCIO_MS] de silencio. Siempre un número par de frames.
     */
    fun senal(etapa: Etapa): IntArray {
        val total = frames(DURACION_MS)
        val inicioTono = frames(SILENCIO_MS)
        val finTono = inicioTono + frames(TONO_MS)
        val fundidoBits = TASA_DSD64.toLong() * FUNDIDO_MS / 1000
        val tonoBits = (finTono - inicioTono) * BITS_POR_FRAME
        val salida = IntArray((total * 2).toInt())
        val mod = Modulador()
        var bitTono = 0L
        for (n in 0 until total) {
            val m = marcador(n)
            val w = if (etapa == Etapa.TONO && n in inicioTono until finTono) {
                var b1 = 0
                var b2 = 0
                for (k in 0 until BITS_POR_FRAME) {
                    val env = when {
                        bitTono < fundidoBits -> 0.5 * (1 - cos(PI * bitTono / fundidoBits))
                        bitTono >= tonoBits - fundidoBits -> 0.5 * (1 - cos(PI * (tonoBits - 1 - bitTono) / fundidoBits))
                        else -> 1.0
                    }
                    val x = AMPLITUD * env * sin(2 * PI * TONO_HZ * bitTono / TASA_DSD64)
                    val bit = mod.bit(x)
                    if (k < 8) b1 = (b1 shl 1) or bit else b2 = (b2 shl 1) or bit
                    bitTono++
                }
                palabra(m, b1, b2)
            } else {
                palabra(m, SILENCIO_DSD, SILENCIO_DSD)
            }
            salida[(2 * n).toInt()] = w
            salida[(2 * n + 1).toInt()] = w
        }
        return salida
    }

    /** Silencio DSD para después de la señal (número par de frames, empieza en 0x05: sigue la alternancia). */
    fun relleno(frames: Int = 4096): IntArray {
        require(frames % 2 == 0)
        return IntArray(frames * 2) { i -> palabra(marcador((i / 2).toLong()), SILENCIO_DSD, SILENCIO_DSD) }
    }
}
