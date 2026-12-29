package com.project.nepantla

import java.util.Locale

// ---------- El volumen, directo al DAC ----------
//
// De 0 a 100 son los 30 pasos de siempre, de 2 dB. Lo pidió Andrew (29 dic 2026): que se pueda llegar hasta 120, con 100 de fábrica y en pasos pequeños.
// Pasando de 100 sube primero el DAC, si le queda volumen; lo que falte lo pone Nepantla con su limitador, y solo en BitperfectXMixed: en BitPerfect no
// se tocan las muestras, así que ahí la barra acaba donde acaba el DAC.

const val PASOS_VOLUMEN = 30
// −40 dB: el mismo con el que Core deja el DAC al entrar
const val VOLUMEN_INICIAL = 10
const val TOPE_DE_FABRICA = 100
const val TOPE_MAXIMO = 120
// Pasando de 100, cada paso son 2 puntos: 0.6 dB. Los 20 son 6 dB, el doble de señal
const val PUNTOS_POR_PASO = 2
private const val DECIMAS_POR_PASO = 6

fun acotarTope(tope: Int): Int = tope.coerceIn(TOPE_DE_FABRICA, TOPE_MAXIMO) / PUNTOS_POR_PASO * PUNTOS_POR_PASO

// Lo que el DAC da por encima de 0 dB, en décimas. `maximoDb`: null = no tiene volumen propio
private fun sobraDelDac(maximoDb: Double?): Int = ((maximoDb ?: 0.0) * 10).toInt().coerceAtLeast(0)

// Hasta dónde llegan la barra y las teclas
fun pasosMaximos(tope: Int, bitPerfect: Boolean, maximoDb: Double?): Int {
    val pedidos = (acotarTope(tope) - 100) / PUNTOS_POR_PASO
    return PASOS_VOLUMEN + if (bitPerfect) minOf(pedidos, sobraDelDac(maximoDb) / DECIMAS_POR_PASO) else pedidos
}

private fun extra(paso: Int): Int = (paso - PASOS_VOLUMEN).coerceAtLeast(0) * DECIMAS_POR_PASO

// Lo que se le pide al DAC, en centésimas de dB
fun centesimasDe(paso: Int, maximoDb: Double? = null): Int =
    if (paso <= 0) Int.MIN_VALUE else (paso.coerceAtMost(PASOS_VOLUMEN) - PASOS_VOLUMEN) * 200 + minOf(extra(paso), sobraDelDac(maximoDb)) * 10

// Lo que falta y pone Nepantla, en décimas de dB
fun extraDeNepantla(paso: Int, bitPerfect: Boolean, maximoDb: Double?): Int = if (bitPerfect) 0 else (extra(paso) - sobraDelDac(maximoDb)).coerceAtLeast(0)

fun textoVolumen(paso: Int): String = when {
    paso <= 0 -> "Mudo"
    paso < PASOS_VOLUMEN -> "−${(PASOS_VOLUMEN - paso) * 2} dB"
    paso == PASOS_VOLUMEN -> "100 (0 dB)"
    else -> "${100 + (paso - PASOS_VOLUMEN) * PUNTOS_POR_PASO} (+${String.format(Locale.US, "%.1f", extra(paso) / 10.0)} dB)"
}

// En BitPerfect, con este DAC, no hay de dónde sacar más: no se ofrece
fun sinVolumenDeSobra(conDac: Boolean, bitPerfect: Boolean, maximoDb: Double?): Boolean = conDac && bitPerfect && pasosMaximos(TOPE_MAXIMO, true, maximoDb) == PASOS_VOLUMEN

fun ayudaDelTope(conDac: Boolean, bitPerfect: Boolean, maximoDb: Double?): String = when {
    sinVolumenDeSobra(conDac, bitPerfect, maximoDb) ->
        if (maximoDb == null) "En BitPerfect no hay más: tu DAC no tiene volumen propio, y Nepantla no toca la música." else "En BitPerfect no hay más: en 100 tu DAC ya da su máximo, y Nepantla no toca la música."
    bitPerfect && conDac -> "Pasando de 100 solo sube tu DAC, hasta donde dé. La música no se toca."
    else -> "Pasando de 100 sube primero tu DAC, si le queda volumen. Lo que falte lo pone Nepantla en BitperfectXMixed, con un limitador que evita la distorsión."
}
