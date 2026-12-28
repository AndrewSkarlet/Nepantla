package com.project.nepantla

// ---------- Bit perfect ----------
//
// Un solo botón: USB exclusivo (UsbDac) y nada que cambie la música (AjustesAudio.bitPerfect). Encenderlo no promete nada: si la
// canción llega intacta al DAC lo dice Core por cada una (`cadena.cambios`), y aquí se explica.

// `titular`: lo importante, en una línea. `intacta`: null = no hay nada sonando que comprobar
data class EstadoBitPerfect(val intacta: Boolean?, val titular: String, val detalle: String? = null)

fun estadoBitPerfect(c: CadenaCore?, dac: String): EstadoBitPerfect {
    // Con la cadena de antes de entrar tampoco se sabe
    val cambios = c?.cambios?.takeIf { c.backend == BACKEND_USB } ?: return EstadoBitPerfect(null, "Listo en $dac", "Pon una canción para comprobarlo. Empieza con el volumen bajo.")
    val formato = listOfNotNull(textoFormatoCorto(c.formatoEntregado), c.frecuenciaEntregada?.takeIf { it > 0 }?.let(::textoKhz)).joinToString(" a ")
    if (cambios.isEmpty()) return EstadoBitPerfect(true, "La música llega intacta", "$dac recibe exactamente lo que trae el archivo: $formato.")
    return EstadoBitPerfect(false, "Esta canción no llega intacta", cambios.joinToString("\n") { motivoDeCambio(it, c, dac) })
}

private fun motivoDeCambio(clave: String, c: CadenaCore, dac: String): String = when (clave) {
    "REMUESTREO" -> {
        val (de, a) = c.entradaHz to (c.salidaHz ?: c.frecuenciaEntregada)
        if (de != null && a != null) "$dac no tiene ${textoKhz(de)}: Nepantla la convierte a ${textoKhz(a)}." else "$dac no tiene la frecuencia de esta canción, y Nepantla la convierte."
    }
    "FORMATO" -> {
        val a = textoFormatoCorto(c.formatoEntregado) ?: "los bits del DAC"
        when {
            c.fuenteCodec?.startsWith("DSD") == true -> "Es DSD: Nepantla la convierte a PCM."
            c.fuenteCodecFloat32 -> "${c.fuenteCodec ?: "El archivo"} es un formato con pérdida: al descomprimirla se redondea a $a."
            c.fuenteBits != null -> "La canción es de ${c.fuenteBits} bits y se redondea a $a, lo que recibe $dac."
            else -> "Se redondea a $a, lo que recibe $dac."
        }
    }
    "VOLUMEN" -> "Este volumen lo baja Nepantla, porque $dac no puede bajarlo solo."
    "CANALES" -> "Tiene más de dos canales: Nepantla los junta en estéreo."
    // Lo demás se apaga con el botón: solo se ve mientras termina de aplicarse
    "VOLUMEN_PAREJO" -> "Todavía lleva el volumen parejo."
    "ECUALIZADOR" -> "Todavía lleva el ecualizador."
    "CROSSFEED" -> "Todavía lleva el crossfeed."
    "EFECTOS" -> "Todavía lleva algún efecto de sonido."
    "MEZCLA" -> "Entró mezclada con la anterior."
    "VELOCIDAD_Y_TONO" -> "Se le cambió la velocidad o el tono."
    "ANDROID" -> "Todavía pasa por Android."
    else -> "Algo la cambia ($clave)."
}

const val QUE_HACE_BIT_PERFECT = "Con un DAC USB, la música le llega directo y sin cambios. Mientras esté encendido no se usan el ecualizador, el volumen parejo, " +
    "las mezclas, el crossfeed, los efectos, el fundido al pausar, la velocidad ni el tono. Al apagarlo vuelven como los tenías."

// ---------- BitperfectXMixed ----------
//
// Lo que pidió Andrew (26 dic 2026): directo al DAC, con todos los ajustes. No dice que la música llegue intacta: dice que solo la procesó
// Nepantla. `afirma`: solo con una canción que de verdad va por USB
data class EstadoXMixed(val afirma: Boolean, val titular: String, val detalle: String)

fun estadoXMixed(c: CadenaCore?, dac: String): EstadoXMixed {
    if (c == null || c.backend != BACKEND_USB) return EstadoXMixed(false, "Listo en $dac", "Pon una canción para comprobarlo. Empieza con el volumen bajo.")
    val cambios = c.cambios
    return EstadoXMixed(true, "Solo la procesa Nepantla", "Va directo a $dac, sin pasar por el audio de Android. " + when {
        cambios == null -> "No se sabe qué le cambia Nepantla a esta canción."
        cambios.isEmpty() -> "Ahora mismo Nepantla no le cambia nada."
        else -> "Nepantla le aplica: ${cambios.joinToString(", ", transform = ::nombreDeCambio)}."
    })
}

internal fun nombreDeCambio(clave: String): String = when (clave) {
    "REMUESTREO" -> "cambio de frecuencia"
    "FORMATO" -> "ajuste a los bits del DAC"
    "VOLUMEN" -> "volumen"
    "CANALES" -> "mezcla a estéreo"
    "VOLUMEN_PAREJO" -> "volumen parejo"
    "ECUALIZADOR" -> "ecualizador"
    "CROSSFEED" -> "crossfeed"
    "EFECTOS" -> "efectos de sonido"
    "MEZCLA" -> "mezcla con la anterior"
    "VELOCIDAD_Y_TONO" -> "velocidad o tono"
    else -> clave
}

const val QUE_HACE_XMIXED = "Con un DAC USB, la música le llega directo y solo la procesa Nepantla. Puedes usar el ecualizador, el volumen parejo y todos tus ajustes, " +
    "así que puede llegar cambiada. Para que llegue tal cual, usa BitPerfect."
