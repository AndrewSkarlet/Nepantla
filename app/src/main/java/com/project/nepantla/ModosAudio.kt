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
    // Manual: fase y filtro de SoXR son de Avanzado; aquí, los predeterminados. Solo «Cálido» lleva fase mínima
    ModoAudio.MANUAL -> remuestreoParaElPlan(
        if (esCalido(elegido)) elegido else elegido.copy(fase = MotorNepantla.FaseSoxr.LINEAL, empinado = false)
    )
    ModoAudio.AVANZADO -> remuestreoParaElPlan(elegido, avanzado = true)
}

// El estilo «Cálido» (EstilosSonido.kt), exactamente: SoXR Muy alta con fase mínima
fun esCalido(c: MotorNepantla.ConfigRemuestreo): Boolean =
    c.tipo == MotorNepantla.TipoRemuestreo.SOXR && c.calidad == MotorNepantla.CalidadSoxr.MUY_ALTA &&
        c.fase == MotorNepantla.FaseSoxr.MINIMA && !c.empinado

// Lo que el motor dice de la pista que suena (objeto «cadena»; motor/src/sesion.rs, Sesion::cadena)
data class CadenaCore(
    val procesoBits: Int,
    val remuestreoEstado: String?,
    // 64 en todos desde la 0.32.0 (32 si libsoxr dijera otra cosa); null si no remuestrea
    val remuestreoBits: Int?,
    val remuestreadorTipo: String?,
    val remuestreadorCalidad: String?,
    val longitudSinc: Int?,
    val entradaHz: Int?,
    val salidaHz: Int?,
    val formatoPedido: String?,
    val formatoEntregado: String?,
    // Lo que pidió el plan para la pista (#6: fija o la de la pista); difiere si Android no la abrió
    val frecuenciaPedida: Int?,
    val frecuenciaEntregada: Int?,
    // El códec con pérdida entrega float de 32 bits (MP3, AAC, Vorbis, Opus)
    val fuenteCodecFloat32: Boolean,
    // Por dónde sale (AAUDIO_NATIVO, AUDIOTRACK, USB_EXCLUSIVO) y a qué va el mezclador que le tocó (0.34.6)
    val backend: String? = null,
    val mezcladorHz: Int? = null,
    // Lo que cambia la música antes de llegar al DAC (0.38.0). Vacío = llega intacta; null = no se sabe
    val cambios: List<String>? = null,
    val fuenteCodec: String? = null,
    val fuenteBits: Int? = null,
    // BitPerfect: lo entregado al USB contra lo leído del archivo (0.44.0). null = no se comprueba
    val comprobado: Comprobado? = null
)

// `segundos`: música entregada que salió igual a la del archivo. En segundos y no en muestras: así la pantalla no se dibuja de nuevo en cada consulta
data class Comprobado(val segundos: Int, val paquetesPerdidos: Long)

private fun leerComprobado(j: JSONObject): Comprobado? {
    val c = j.optJSONObject("comprobado") ?: return null
    val hz = j.entero("frecuencia_entregada")?.takeIf { it > 0 } ?: return null
    return Comprobado((c.optLong("iguales") / (hz * 2L)).toInt(), c.optLong("paquetes_perdidos"))
}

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
        frecuenciaPedida = j.entero("frecuencia_pedida"),
        frecuenciaEntregada = j.entero("frecuencia_entregada"),
        fuenteCodecFloat32 = j.optJSONObject("fuente")?.optBoolean("codec_float32") == true,
        backend = j.textoONulo("backend"),
        mezcladorHz = j.entero("mezclador_hz"),
        cambios = j.optJSONArray("cambios")?.let { l -> (0 until l.length()).map(l::getString) },
        fuenteCodec = j.optJSONObject("fuente")?.textoONulo("codec"),
        fuenteBits = j.optJSONObject("fuente")?.entero("bits"),
        comprobado = leerComprobado(j)
    )
}

// «32 float», «32 bits», «16 bits»
fun textoFormatoCorto(clave: String?): String? = when (clave) {
    "FLOTANTE_32" -> "32 float"
    "ENTERO_32" -> "32 bits"
    "ENTERO_24", "ENTERO_24_EMPACADO" -> "24 bits"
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
            "MEDIA" -> "Medio"
            "BAJA" -> "Bajo"
            "RAPIDA" -> "Rápido"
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
// dice algo, esa parte no aparece. Si el remuestreo fuera de 32 bits, se dice.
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
 * Izquierda: lo que entrega Nepantla Core (lo aceptó Android: verificado). Derecha: lo que reporta
 * Android de su salida. La frecuencia del mezclador la reporta Android (propiedad y sondeo de
 * AAudio), pero el hilo real no se puede leer sin Shizuku o root: «detectado». El formato se lee
 * desde Android 14 (`leido`, 0.26.0) o sale del perfil medido del teléfono (assets/perfiles_audio.json,
 * ver PerfilesAudio); si no, no se inventa.
 */
fun panelSalida(c: CadenaCore?, mezcladorDetectado: Int?, mezclador16: Boolean, dispositivo: String?, leido: String? = null): PanelSalida {
    if (c?.backend == BACKEND_USB) {
        // No pasa por Android: el DAC recibe tal cual lo que entrega Core, y lo que diga el mezclador no cuenta
        val formato = textoFormatoCorto(c.formatoEntregado)?.let { ValorPanel(it) }
        val hz = c.frecuenciaEntregada?.takeIf { it > 0 }?.let { ValorPanel(textoKhz(it)) }
        return PanelSalida(listOf(
            FilaPanel("Formato", formato, formato), FilaPanel("Frecuencia", hz, hz),
            FilaPanel("Por", ValorPanel("USB directo"), dispositivo?.takeIf { it.isNotBlank() }?.let { ValorPanel(it) })
        ), emptyList())
    }
    // AudioTrack puede ir por otro mezclador que el que midió la app, y ese lo dice el motor
    val mezcladorHz = c?.mezcladorHz?.takeIf { c.backend == BackendSalida.AUDIOTRACK.name } ?: mezcladorDetectado
    val formatoCore = textoFormatoCorto(c?.formatoEntregado)?.let { ValorPanel(it) }
    val hzCore = c?.frecuenciaEntregada?.takeIf { it > 0 }
    val formatoMezclador = if (leido != null) ValorPanel(textoFormatoHardware(leido) ?: leido, detectado = true)
    else if (mezclador16) ValorPanel("16 bits (perfil medido)", detectado = true)
    else ValorPanel("No se puede leer sin Shizuku o root")
    val filas = listOf(
        FilaPanel("Formato", formatoCore, formatoMezclador),
        FilaPanel("Frecuencia", hzCore?.let { ValorPanel(textoKhz(it)) }, mezcladorHz?.takeIf { it > 0 }?.let { ValorPanel(textoKhz(it), detectado = true) }),
        FilaPanel("Por", c?.let { ValorPanel(textoBackend(it.backend) ?: "AAudio") }, dispositivo?.takeIf { it.isNotBlank() }?.let { ValorPanel(it) })
    )
    val avisos = mutableListOf<String>()
    if (c != null) {
        if (c.formatoPedido != null && c.formatoEntregado != null && c.formatoPedido != c.formatoEntregado) {
            avisos += "Android no aceptó ${textoFormatoCorto(c.formatoPedido)}: Core entrega ${textoFormatoCorto(c.formatoEntregado)}"
        }
        val pedida = c.frecuenciaPedida?.takeIf { it > 0 }
        if (pedida != null && hzCore != null && pedida != hzCore) {
            avisos += "Android no abrió ${textoKhz(pedida)}: Core entrega a ${textoKhz(hzCore)}, la del mezclador"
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

// ---------- Modo Avanzado: bits, frecuencia y salida (0.15.0 #6) ----------
// Cambian la salida en todos los modos. Lo que el motor no hace todavía se ve como «Próximamente».

enum class BitsSalida(val titulo: String, val disponible: Boolean = true, val detalle: String) {
    AUTOMATICO("Automático", detalle = "El de la salida: 16 bits con dither si trabaja a 16; si no, float"),
    PISTA("Seguir pista", detalle = "16 bits para archivos de 16; 32 bits para 24 y 32; float para float, DSD y MP3/AAC/Opus. Si cambia entre canciones, la salida se reabre (sin gapless)"),
    B16("16 bits", detalle = "Entero de 16 bits con dither y noise shaping (exacto, sin nada de eso, para archivos de 16 bits sin procesar)"),
    B24("24 bits", detalle = "Entero de 24 bits con dither (exacto, sin dither, para archivos de 16 y 24 bits sin procesar). Desde Android 12; antes, Core entrega 32 float"),
    B32("32 bits", detalle = "Entero de 32 bits"),
    F32("32 float", detalle = "Float de 32 bits, sin dither");

    companion object {
        fun desdeClave(clave: String?): BitsSalida = entries.firstOrNull { it.name == clave && it.disponible } ?: AUTOMATICO
    }
}

// El detalle de los bits elegidos. «Automático» depende de lo leído de la salida (0.26.0) y, si Android no
// lo dice, del perfil que aplique a este teléfono.
fun detalleBits(bits: BitsSalida, perfil: PerfilAudio?, salida: FormatoHardware? = null): String = when {
    bits != BitsSalida.AUTOMATICO -> bits.detalle
    salida?.origen == OrigenFormato.FLUJO || salida?.origen == OrigenFormato.SONDEO ->
        if (salida.bits16) "16 bits con dither: la salida es de 16 bits (${salida.origen.texto})"
        else "32 float: la salida es de ${textoFormatoHardware(salida.formato)} (${salida.origen.texto})"
    perfil?.mezcladorDe16Bits == true -> "El formato del mezclador: 16 bits con dither (perfil medido: ${perfil.nombre})"
    perfil?.mezcladorBits != null -> "El formato del mezclador: ${perfil.mezcladorBits} bits (perfil medido: ${perfil.nombre}); Core entrega float"
    else -> "El formato del mezclador: float (sin perfil medido para este teléfono)"
}

// Frecuencia: automática (la del mezclador), seguir la pista o una fija (Hz)
const val FRECUENCIA_AUTOMATICA = 0
const val FRECUENCIA_PISTA = -1
// Todas las que el motor convierte (SoXR y Rubato); hasta 384 kHz
val FRECUENCIAS_AVANZADO = listOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000, 352_800, 384_000)

fun frecuenciaValida(hz: Int): Int = if (hz == FRECUENCIA_PISTA || hz in FRECUENCIAS_AVANZADO) hz else FRECUENCIA_AUTOMATICA

// Salida de audio (0.34.6). Vale en todos los modos. Si AudioTrack no abre, el motor sale por AAudio
enum class BackendSalida(val titulo: String, val disponible: Boolean, val detalle: String) {
    AAUDIO("AAudio", true, "La salida nativa, con baja latencia. Es la recomendada."),
    AUDIOTRACK("AudioTrack", true, "La salida clásica de Android. Pruébala si AAudio falla en tu teléfono o si quieres los efectos de sonido del sistema. La música es la misma, y pausar o saltar tarda un poco más en oírse. Si no abre, se usa AAudio.");

    companion object {
        fun desdeClave(clave: String?): BackendSalida = entries.firstOrNull { it.name == clave && it.disponible } ?: AAUDIO
    }
}

const val BACKEND_USB = "USB_EXCLUSIVO"

// Lo que dice el motor («backend» de la cadena); null si nada suena
fun textoBackend(clave: String?): String? = when (clave) {
    null -> null
    "AUDIOTRACK" -> "AudioTrack"
    BACKEND_USB -> "USB directo"
    else -> "AAudio"
}

// El plan del detector con los bits y la frecuencia elegidos. Desde la 0.30.0 valen con o sin opciones avanzadas,
// porque siempre están a la vista en Sonido; en automático no cambian nada.
// Remuestreador «Desactivado» obliga a seguir la frecuencia de la pista (sin convertir).
fun planDelModo(
    plan: ReglaSalida.Plan, bits: BitsSalida, frecuencia: Int, remuestreo: MotorNepantla.ConfigRemuestreo
): ReglaSalida.Plan {
    val conBits = when (bits) {
        BitsSalida.AUTOMATICO -> plan
        BitsSalida.PISTA -> plan.copy(bitsPista = true)
        BitsSalida.B16 -> plan.copy(bits16 = true, flotante = false)
        BitsSalida.B24 -> plan.copy(bits16 = false, bits24 = true, flotante = false)
        BitsSalida.B32 -> plan.copy(bits16 = false, flotante = false)
        BitsSalida.F32 -> plan.copy(bits16 = false, flotante = true)
    }
    return when {
        frecuencia == FRECUENCIA_PISTA || remuestreo.tipo == MotorNepantla.TipoRemuestreo.NINGUNO -> conBits.copy(frecuenciaPista = true)
        frecuencia > 0 -> conBits.copy(frecuenciaFija = frecuencia)
        else -> conBits
    }
}

// «Automáticos», o lo elegido: «24 bits · 96 kHz». Para la fila de Sonido
fun resumenDeBitsYFrecuencia(bits: BitsSalida, frecuencia: Int): String {
    if (bits == BitsSalida.AUTOMATICO && frecuencia == FRECUENCIA_AUTOMATICA) return "Automáticos"
    val hz = when (frecuencia) {
        FRECUENCIA_AUTOMATICA -> "frecuencia automática"
        FRECUENCIA_PISTA -> "la frecuencia de cada pista"
        else -> textoKhz(frecuencia)
    }
    return "${if (bits == BitsSalida.AUTOMATICO) "Bits automáticos" else bits.titulo} · $hz"
}
