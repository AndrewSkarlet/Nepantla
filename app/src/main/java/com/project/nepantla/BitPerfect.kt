package com.project.nepantla

// ---------- BitPerfect ----------
//
// Un solo botón: USB exclusivo (UsbDac) y nada que cambie la música (AjustesAudio.bitPerfect). Encenderlo no promete nada: si la
// canción llega intacta al DAC lo dice Core por cada una (`cadena.cambios`), y aquí se explica.

// `titular`: lo importante, en una línea. `intacta`: null = no hay nada sonando que comprobar
data class EstadoBitPerfect(val intacta: Boolean?, val titular: String, val detalle: String? = null)

fun estadoBitPerfect(c: CadenaCore?, dac: String): EstadoBitPerfect {
    // Con la cadena de antes de entrar tampoco se sabe
    val cambios = c?.cambios?.takeIf { c.backend == BACKEND_USB } ?: return EstadoBitPerfect(null, "Listo en $dac", "Pon una canción para comprobarlo. Empieza con el volumen bajo.")
    val formato = listOfNotNull(textoFormatoCorto(c.formatoEntregado), c.frecuenciaEntregada?.takeIf { it > 0 }?.let(::textoKhz)).joinToString(" a ")
    if (cambios.isEmpty()) {
        val c2 = c.comprobado
        val detalle = "Va tal cual a $dac: $formato. " + when {
            c2 == null || c2.segundos <= 0 -> "Comprobando…"
            else -> "Comprobado en ${textoDuracion(c2.segundos)}: lo que Nepantla le entregó por USB es igual, muestra por muestra, a lo que se lee del archivo."
        }
        // Son las mismas muestras, pero no llegaron todas
        val perdidos = c2?.paquetesPerdidos ?: 0
        if (perdidos > 0) return EstadoBitPerfect(false, "Se perdió algo en el USB", "$detalle Pero el USB no mandó $perdidos paquetes: ahí faltó música.")
        return EstadoBitPerfect(true, "La música llega intacta al DAC", detalle)
    }
    if (porElDac(c)) return EstadoBitPerfect(false, "Esta canción va por BitperfectXMixed", cambios.joinToString("\n") { motivoDeCambio(it, c, dac) } + "\nLa siguiente que acepte $dac vuelve a BitPerfect.")
    return EstadoBitPerfect(false, "Esta canción no llega intacta", cambios.joinToString("\n") { motivoDeCambio(it, c, dac) })
}

private fun textoDuracion(s: Int) = if (s < 60) "$s s" else "${s / 60} min ${s % 60} s"

// No llega intacta porque el DAC no tiene su frecuencia o sus bits. Una con pérdida o en DSD no es cosa del DAC
fun porElDac(c: CadenaCore?): Boolean = c?.backend == BACKEND_USB && c.cambios.orEmpty().let { l ->
    val entera = !c.fuenteCodecFloat32 && c.fuenteCodec?.startsWith("DSD") != true && c.fuenteBits != null
    "REMUESTREO" in l || "FORMATO" in l && entera
}

// Lo que se avisa al llegar a una así, una vez por canción
fun avisoPorElDac(c: CadenaCore): String {
    val de = c.entradaHz
    val a = c.salidaHz ?: c.frecuenciaEntregada
    return if (c.cambios.orEmpty().contains("REMUESTREO") && de != null && a != null) "Tu DAC no acepta ${textoKhz(de)}: esta canción va por BitperfectXMixed, a ${textoKhz(a)}"
    else "Tu DAC no acepta los ${c.fuenteBits} bits de esta canción: va por BitperfectXMixed"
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
    "VOLUMEN" -> "El volumen lo baja Nepantla, porque $dac no lo baja tanto o no deja cambiar el suyo. En 100 llegaría intacta, pero puede sonar muy fuerte: quítate los audífonos antes de probar."
    "CANALES" -> "Tiene más de dos canales: Nepantla los junta en estéreo."
    // Lo demás se apaga con el botón: solo se ve mientras termina de aplicarse
    "VOLUMEN_PAREJO" -> "Todavía lleva el volumen parejo."
    "ECUALIZADOR" -> "Todavía lleva el ecualizador."
    "CROSSFEED" -> "Todavía lleva el crossfeed."
    "EFECTOS" -> "Todavía lleva algún efecto de sonido."
    "MEZCLA" -> "Entró mezclada con la anterior."
    "VELOCIDAD_Y_TONO" -> "Se le cambió la velocidad o el tono."
    "ANDROID" -> "Todavía pasa por Android."
    "MUESTRAS" -> "Lo entregado al DAC no es igual al archivo, y no debería pasar: es una falla de Nepantla. Manda el reporte de Depuración."
    else -> "Algo la cambia ($clave)."
}

fun avisoAlMaximo(dac: String) = "$dac no deja que Nepantla mueva su volumen. Para no tocar la música, en BitPerfect siempre sonará al máximo, y las teclas de volumen no harán nada.\n\n" +
    "Puede sonar muy fuerte: quítate los audífonos antes de probar. Si quieres controlar el volumen, usa BitperfectXMixed."

const val QUE_HACE_BIT_PERFECT = "Con un DAC USB, el archivo le llega tal cual: con su frecuencia, sus bits y sin cambiar nada. Mientras esté encendido no se usan el ecualizador, el volumen parejo, " +
    "las mezclas, el crossfeed, los efectos, el fundido al pausar, la velocidad ni el tono. Al apagarlo vuelven como los tenías."

// ---------- BitperfectXMixed ----------
//
// Lo que pidió Andrew (26 dic 2026): directo al DAC, con todos los ajustes. No dice que la música llegue intacta: dice que solo la procesó
// Nepantla. `afirma`: solo con una canción que de verdad va por USB
data class EstadoXMixed(val afirma: Boolean, val titular: String, val detalle: String)

fun estadoXMixed(c: CadenaCore?, dac: String): EstadoXMixed {
    if (c == null || c.backend != BACKEND_USB) return EstadoXMixed(false, "Listo en $dac", "Pon una canción para comprobarlo. Empieza con el volumen bajo.")
    val cambios = c.cambios
    return EstadoXMixed(true, "Solo la procesa Nepantla", "Va directo a $dac, a ${listOfNotNull(textoFormatoCorto(c.formatoEntregado), c.frecuenciaEntregada?.takeIf { it > 0 }?.let(::textoKhz)).joinToString(" y ")}. Mientras suena, nada más puede sonar por ahí. " + when {
        cambios == null -> "No se sabe qué le cambia Nepantla a esta canción."
        cambios.isEmpty() -> "Ahora mismo Nepantla no le cambia nada."
        else -> "Nepantla le aplica: ${cambios.joinToString(", ", transform = ::nombreDeCambio)}."
    })
}

internal fun nombreDeCambio(clave: String): String = when (clave) {
    "REMUESTREO" -> "cambio de frecuencia"
    "MUESTRAS" -> "un cambio que no debería"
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
