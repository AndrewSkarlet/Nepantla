package com.project.nepantla

import org.json.JSONObject

// ---------- Modos de salida (0.15.0 #5) ----------
//
// Automático (predeterminado): la cadena se ajusta sola; SoXR Muy alta, sin elegir nada.
// Manual: solo el remuestreador (SoXR, Rubato FFT, Rubato Sinc) y su nivel (Alta o Muy alta).
// Avanzado: todos los ajustes (bloque #6). Los textos de la pestaña Audio salen de la cadena REAL
// que reporta el motor (objeto «cadena» de la foto): nada se afirma sin que Core lo diga.
// Lógica pura: la prueban las pruebas unitarias.

enum class ModoAudio(val titulo: String, val descripcion: String) {
    AUTOMATICO("Automático", "La cadena se ajusta sola al dispositivo. SoXR en nivel Muy alto."),
    MANUAL("Manual", "Eliges el remuestreador y su nivel. Lo demás se ajusta solo."),
    AVANZADO("Avanzado", "Todos los ajustes del motor.");

    companion object {
        fun desdeClave(clave: String?): ModoAudio? = entries.firstOrNull { it.name == clave }
    }
}

// Remuestreo que usa el motor según el modo. Lo elegido en Manual o Avanzado se conserva aunque
// se pase a Automático (al volver, sigue ahí).
fun remuestreoDelModo(modo: ModoAudio, elegido: MotorNepantla.ConfigRemuestreo): MotorNepantla.ConfigRemuestreo = when (modo) {
    ModoAudio.AUTOMATICO -> REMUESTREO_PREDETERMINADO
    // Manual: fase y filtro de SoXR son de Avanzado; aquí, los predeterminados
    ModoAudio.MANUAL -> remuestreoParaElPlan(elegido.copy(fase = MotorNepantla.FaseSoxr.LINEAL, empinado = false))
    ModoAudio.AVANZADO -> remuestreoParaElPlan(elegido, avanzado = true)
}

// Lo que el motor dice de la pista que suena (objeto «cadena»; motor/src/sesion.rs, Sesion::cadena)
data class CadenaCore(
    val procesoBits: Int,
    val remuestreoEstado: String?,
    // 64 o 32 (SoXR por debajo de Muy alta); null si no remuestrea
    val remuestreoBits: Int?,
    val remuestreadorTipo: String?,
    val remuestreadorCalidad: String?,
    val longitudSinc: Int?,
    val entradaHz: Int?,
    val salidaHz: Int?,
    val formatoPedido: String?,
    val formatoEntregado: String?,
    val frecuenciaEntregada: Int?,
    // El códec con pérdida entrega float de 32 bits (MP3, AAC, Vorbis, Opus)
    val fuenteCodecFloat32: Boolean
)

private fun JSONObject.entero(clave: String): Int? = if (has(clave) && !isNull(clave)) optInt(clave) else null

fun leerCadena(j: JSONObject?): CadenaCore? {
    if (j == null) return null
    val rem = j.optJSONObject("remuestreo")
    val sol = rem?.optJSONObject("solicitado")
    return CadenaCore(
        procesoBits = j.optInt("proceso_bits", 64),
        remuestreoEstado = rem?.textoONulo("estado"),
        remuestreoBits = rem?.entero("bits"),
        remuestreadorTipo = sol?.textoONulo("tipo"),
        remuestreadorCalidad = sol?.textoONulo("calidad"),
        longitudSinc = sol?.entero("longitud"),
        entradaHz = rem?.entero("entrada_hz"),
        salidaHz = rem?.entero("salida_hz"),
        formatoPedido = j.textoONulo("formato_pedido"),
        formatoEntregado = j.textoONulo("formato_entregado"),
        frecuenciaEntregada = j.entero("frecuencia_entregada"),
        fuenteCodecFloat32 = j.optJSONObject("fuente")?.optBoolean("codec_float32") == true
    )
}

// «32 float», «32 bits», «16 bits»
fun textoFormatoCorto(clave: String?): String? = when (clave) {
    "FLOTANTE_32" -> "32 float"
    "ENTERO_32" -> "32 bits"
    "ENTERO_24" -> "24 bits"
    "ENTERO_16" -> "16 bits"
    null -> null
    else -> clave
}

// «SoXR automático Muy alto», «Rubato Sinc Alto · 512 puntos», «Rubato FFT»
fun textoRemuestreador(c: CadenaCore, modo: ModoAudio): String? {
    val nombre = when (c.remuestreadorTipo) {
        "SOXR" -> "SoXR"
        "RUBATO_FFT" -> "Rubato FFT"
        "RUBATO_SINC" -> "Rubato Sinc"
        else -> return null
    }
    val nivel = when (c.remuestreadorTipo) {
        "RUBATO_FFT" -> null
        else -> when (c.remuestreadorCalidad) {
            "MUY_ALTA" -> "Muy alto"
            "ALTA" -> "Alto"
            null -> null
            else -> c.remuestreadorCalidad.lowercase()
        }
    }
    return buildString {
        append(nombre)
        if (modo == ModoAudio.AUTOMATICO) append(" automático")
        nivel?.let { append(" ").append(it) }
        c.longitudSinc?.takeIf { c.remuestreadorTipo == "RUBATO_SINC" && it != LONGITUD_SINC_PREDETERMINADA }?.let { append(" · $it puntos") }
    }
}

// «Procesado interno a 64 bits · Ajustado al dispositivo · Entregando: 32 float, 48 kHz ·
// Remuestrado por SoXR automático Muy alto». Cada parte sale de la cadena real; si el motor no
// dice algo, esa parte no aparece. Con SoXR Alta el remuestreo es de 32 bits y se dice.
fun textoResumenCadena(modo: ModoAudio, c: CadenaCore?): String? {
    if (c == null) return null
    val partes = mutableListOf<String>()
    partes += if (c.remuestreoBits == 32) "Procesado interno a ${c.procesoBits} bits, remuestreo a 32 bits"
    else "Procesado interno a ${c.procesoBits} bits"
    if (c.fuenteCodecFloat32) partes += "Fuente en float 32 (códec con pérdida)"
    if (modo == ModoAudio.AUTOMATICO) partes += "Ajustado al dispositivo"
    val formato = textoFormatoCorto(c.formatoEntregado)
    val hz = c.frecuenciaEntregada?.takeIf { it > 0 }?.let(::textoKhz)
    if (formato != null || hz != null) partes += "Entregando: " + listOfNotNull(formato, hz).joinToString(", ")
    when (c.remuestreoEstado) {
        "ACTIVO" -> textoRemuestreador(c, modo)?.let { partes += "Remuestrado por $it" }
        "NO_NECESARIO" -> partes += "Sin remuestrear" + (c.salidaHz?.takeIf { it > 0 }?.let { " (ya está a ${textoKhz(it)})" } ?: "")
    }
    return partes.joinToString(" · ")
}

// ---------- Panel «Nepantla Core» → «Salida de audio» ----------

// Un valor del panel; `detectado`: Android no deja verificarlo sin Shizuku o root
data class ValorPanel(val texto: String, val detectado: Boolean = false)

data class FilaPanel(val etiqueta: String, val core: ValorPanel?, val salida: ValorPanel?)

data class PanelSalida(val filas: List<FilaPanel>, val avisos: List<String>)

/**
 * Izquierda: lo que entrega Nepantla Core (lo aceptó AAudio: verificado). Derecha: lo que reporta
 * Android de su salida. La frecuencia del mezclador la reporta Android (propiedad y sondeo de
 * AAudio), pero el hilo real no se puede leer sin Shizuku o root: «detectado». El formato del
 * mezclador solo se conoce por un perfil medido con la Sonda (hoy el G8 con LineageOS); si no,
 * no se inventa.
 */
fun panelSalida(c: CadenaCore?, mezcladorHz: Int?, mezclador16: Boolean, dispositivo: String?): PanelSalida {
    val formatoCore = textoFormatoCorto(c?.formatoEntregado)?.let { ValorPanel(it) }
    val hzCore = c?.frecuenciaEntregada?.takeIf { it > 0 }
    val formatoMezclador = if (mezclador16) ValorPanel("16 bits (perfil medido)", detectado = true)
    else ValorPanel("No se puede leer sin Shizuku o root")
    val filas = listOf(
        FilaPanel("Formato", formatoCore, formatoMezclador),
        FilaPanel("Frecuencia", hzCore?.let { ValorPanel(textoKhz(it)) }, mezcladorHz?.takeIf { it > 0 }?.let { ValorPanel(textoKhz(it), detectado = true) }),
        FilaPanel("Por", c?.let { ValorPanel("AAudio") }, dispositivo?.takeIf { it.isNotBlank() }?.let { ValorPanel(it) })
    )
    val avisos = mutableListOf<String>()
    if (c != null) {
        if (c.formatoPedido != null && c.formatoEntregado != null && c.formatoPedido != c.formatoEntregado) {
            avisos += "Android no aceptó ${textoFormatoCorto(c.formatoPedido)}: Core entrega ${textoFormatoCorto(c.formatoEntregado)}"
        }
        if (hzCore != null && mezcladorHz != null && mezcladorHz > 0 && hzCore != mezcladorHz) {
            avisos += "${textoKhz(hzCore)} → ${textoKhz(mezcladorHz)}: Android reconvierte la frecuencia (detectado)"
        }
        if (mezclador16 && c.formatoEntregado != null && c.formatoEntregado != "ENTERO_16") {
            avisos += "${textoFormatoCorto(c.formatoEntregado)} → 16 bits: Android reduce los bits sin el dither de Core (detectado)"
        }
    }
    return PanelSalida(filas, avisos)
}
