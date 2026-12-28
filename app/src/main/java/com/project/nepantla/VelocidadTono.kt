package com.project.nepantla

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow

// ---------- Velocidad y tono (0.23.0) ----------
//
// Lo hace el motor (Signalsmith Stretch, motor/src/tempo.rs). Aquí, los límites, los textos y lo que ve
// Media3. Lógica pura: la prueban las pruebas unitarias.

const val VELOCIDAD_MINIMA = 0.5f
const val VELOCIDAD_MAXIMA = 2f
const val SEMITONOS_MAXIMO = 12

data class AjusteTempo(
    val velocidad: Float = 1f,
    val semitonos: Float = 0f,
    // false: el tono sube y baja con la velocidad, como un disco
    val mantenerTono: Boolean = true
) {
    val neutro: Boolean get() = velocidad == 1f && semitonos == 0f

    // El tono que se oye, como lo dice Media3 (1 = igual, 2 = una octava arriba)
    val factorTono: Float get() = 2.0.pow(semitonos / 12.0).toFloat() * (if (mantenerTono) 1f else velocidad)

    fun acotado(): AjusteTempo = copy(
        velocidad = (Math.round((if (velocidad.isFinite()) velocidad else 1f) * 100) / 100f).coerceIn(VELOCIDAD_MINIMA, VELOCIDAD_MAXIMA),
        semitonos = (Math.round((if (semitonos.isFinite()) semitonos else 0f) * 100) / 100f).coerceIn(-SEMITONOS_MAXIMO.toFloat(), SEMITONOS_MAXIMO.toFloat())
    )
}

// ----- Por pulsos por minuto (BPM). `base`: los de la canción a 1x -----

fun bpmConVelocidad(base: Double, velocidad: Float): Int = Math.round(base * velocidad).toInt()

// Un pulso más o menos. La velocidad va de centésima en centésima, y en una canción rápida una centésima es más de un pulso: entonces
// pasa al siguiente que sí se puede
fun velocidadConUnPulso(base: Double, velocidad: Float, haciaArriba: Boolean): Float {
    val centesima = Math.round(velocidad * 100)
    val pedida = Math.round((bpmConVelocidad(base, velocidad) + if (haciaArriba) 1 else -1) / base * 100).toInt()
    val v = if (haciaArriba) maxOf(pedida, centesima + 1) else minOf(pedida, centesima - 1)
    return (v / 100f).coerceIn(VELOCIDAD_MINIMA, VELOCIDAD_MAXIMA)
}

const val TOQUES_PARA_CONTAR = 4
private const val PAUSA_ENTRE_TOQUES_MS = 2_500L

// Los últimos 8 toques. Tras una pausa se empieza de nuevo
fun conToque(toques: List<Long>, ahora: Long): List<Long> =
    ((if (toques.isNotEmpty() && ahora - toques.last() > PAUSA_ENTRE_TOQUES_MS) emptyList() else toques) + ahora).takeLast(8)

// null: aún no alcanzan para decir un ritmo
fun bpmDeToques(toques: List<Long>): Double? {
    if (toques.size < TOQUES_PARA_CONTAR || toques.last() <= toques.first()) return null
    return 60_000.0 * (toques.size - 1) / (toques.last() - toques.first())
}

// La velocidad con la que la canción va a ese ritmo. Quien toca cada dos pulsos, o dos por pulso, quiere lo mismo: se busca la más
// cercana a la normal
fun velocidadAlRitmo(base: Double, tocado: Double): Float {
    if (!(base > 0) || !(tocado > 0) || !base.isFinite() || !tocado.isFinite()) return 1f
    var v = tocado / base
    while (v > 1.5) v /= 2
    while (v < 0.75) v *= 2
    return (Math.round(v * 100) / 100f).coerceIn(VELOCIDAD_MINIMA, VELOCIDAD_MAXIMA)
}

// Lo que rige: con BitPerfect no se tocan las muestras, así que ni velocidad ni tono
fun tempoVigente(pedido: AjusteTempo, bitPerfect: Boolean): AjusteTempo = if (bitPerfect) AjusteTempo() else pedido.acotado()

// Lo que pide Media3 (la app, otro control): el tono viene como factor y ya completo, con el de la velocidad
// dentro si va como un disco. setPlaybackSpeed manda la velocidad nueva con el factor que se le publicó: ahí
// solo cambia la velocidad. `actual`: lo que rige; el modo (mantener el tono o no) lo elige la persona en la app
fun tempoDeMedia3(velocidad: Float, factorTono: Float, actual: AjusteTempo = AjusteTempo()): AjusteTempo {
    val semitonos = when {
        !(factorTono > 0f) || abs(factorTono - actual.factorTono) < 1e-4f * actual.factorTono -> actual.semitonos
        actual.mantenerTono || !(velocidad > 0f) -> 12f * log2(factorTono)
        else -> 12f * log2(factorTono / velocidad)
    }
    return AjusteTempo(velocidad, semitonos, actual.mantenerTono).acotado()
}

// «Seguir pista» existe para no tocar el audio. Con velocidad o tono ya se toca: se sale a la frecuencia
// y en el formato del mezclador (y se evita estirar a 192 kHz o más)
fun planConTempo(plan: ReglaSalida.Plan, tempo: AjusteTempo): ReglaSalida.Plan =
    if (tempo.neutro) plan else plan.copy(frecuenciaPista = false, bitsPista = false)

// «+2», «−3», «0»
fun textoTono(s: Float): String = if (s == 0f) "0" else textoSemitonos(s).substringBefore(' ')

// Para el menú del reproductor: «1.25x · +2 semitonos»; null = normal
fun textoResumenTempo(a: AjusteTempo): String? =
    listOfNotNull(textoVelocidad(a.velocidad).takeIf { a.velocidad != 1f }, textoSemitonos(a.semitonos).takeIf { a.semitonos != 0f })
        .joinToString(" · ").ifEmpty { null }

fun textoSemitonos(s: Float): String {
    val n = if (s == s.toInt().toFloat()) "${kotlin.math.abs(s.toInt())}" else String.format(java.util.Locale.US, "%.1f", kotlin.math.abs(s))
    return when {
        s == 0f -> "Normal"
        else -> (if (s > 0) "+" else "−") + n + if (n == "1") " semitono" else " semitonos"
    }
}

// Línea del informe: «velocidad_y_tono: 1.25x · tono +2 semitonos · Signalsmith Stretch · 24.5 veces el tiempo real»
fun textoTempo(j: org.json.JSONObject): String {
    val partes = mutableListOf(textoVelocidad(j.optDouble("velocidad", 1.0).toFloat()), "tono " + textoSemitonos(j.optDouble("tono", 0.0).toFloat()).lowercase())
    if (!j.optBoolean("mantener_tono", true)) partes += "el tono sigue a la velocidad"
    partes += "Signalsmith Stretch"
    if (!j.isNull("veces_tiempo_real")) partes += String.format(java.util.Locale.US, "%.1f veces el tiempo real", j.optDouble("veces_tiempo_real"))
    return "velocidad_y_tono: " + partes.joinToString(" · ")
}
