package com.project.nepantla.sonda.directo

import org.json.JSONObject

/**
 * Lo que dejó en logcat cada prueba de la vía directa (nivel 2 o 3, solo lectura): qué le pidió AudioFlinger al
 * HAL, si el HAL lo rechazó, con qué usecase lo abrió, con qué formato se configuró el DAC (ES9218 en el G8) y
 * cuánto tardaron el HAL y el ESS en cada paso, contado desde el set() de la Sonda.
 */
object RegistroHal {
    private const val PATRON =
        "SondaDirecto: (set|Cerrado)|AudioFlinger: openOutput\\(\\) this|adev_open_output_stream: Unsupported|" +
            "createTrack_l\\(\\): mismatch|start_output_stream: (enter|exit)|es9218_startup\\(\\): entry|" +
            "bypass2hifi\\(\\): exit|es9218_pcm_hw_params\\(\\): entry|es9218_mute\\(\\): entry|(DOP|PCM) Format Running|" +
            "out_standby: enter: .*compress-offload|es9218_shutdown\\(\\): entry"

    /** Registro desde [desdeEpochMs] (hora de pared), solo las líneas que interesan. */
    fun comando(desdeEpochMs: Long): String =
        "logcat -d -v epoch -T ${desdeEpochMs / 1000}.%03d | grep -E '$PATRON'".format(desdeEpochMs % 1000)

    private class Linea(val ms: Long, val texto: String)

    private val LINEA = Regex("""^\s*(\d+)\.(\d{3})\s+\S+\s+\S+\s+\S\s+(.*)$""")
    private val OPEN_OUTPUT = Regex("""SamplingRate (\d+), Format (0x[0-9a-fA-F]+), Channels (0x[0-9a-fA-F]+), flags (0x[0-9a-fA-F]+)""")
    private val USECASE = Regex("""usecase\(\d+: ([^)]+)\)""")
    private val HW_PARAMS = Regex("""bps : (\d+) , rate : (\d+)""")
    private val MISMATCH = Regex("""requested flags \((\w+)\) and output flags \((\w+)\)""")

    fun analizar(texto: String): JSONObject {
        val lineas = texto.lineSequence().mapNotNull { l ->
            LINEA.find(l)?.let { Linea(it.groupValues[1].toLong() * 1000 + it.groupValues[2].toLong(), it.groupValues[3]) }
        }.toList()
        val iSet = lineas.indexOfFirst { "SondaDirecto: set()" in it.texto }
        if (iSet < 0) return JSONObject().put("resultado", "sin_datos")
        val base = lineas[iSet].ms
        // Lo de esta prueba: desde 1 s antes del set() hasta el set() de la prueba siguiente
        val siguiente = lineas.drop(iSet + 1).indexOfFirst { "SondaDirecto: set()" in it.texto }
            .let { if (it < 0) lineas.size else iSet + 1 + it }
        val antes = lineas.subList(0, iSet).filter { it.ms >= base - 1_000 }
        val despues = lineas.subList(iSet + 1, siguiente)
        val iCierre = despues.indexOfFirst { "SondaDirecto: Cerrado" in it.texto }
        val abierta = if (iCierre < 0) despues else despues.subList(0, iCierre)
        val cerrada = if (iCierre < 0) emptyList() else despues.subList(iCierre, despues.size)

        fun primera(l: List<Linea>, f: (String) -> Boolean) = l.firstOrNull { f(it.texto) }
        fun ms(l: Linea?) = l?.let { it.ms - base } ?: JSONObject.NULL

        val r = JSONObject().put("resultado", "ok")
        antes.lastOrNull { "openOutput() this" in it.texto }?.let { l ->
            OPEN_OUTPUT.find(l.texto)?.let {
                r.put("pedidoAlHal", JSONObject().put("tasa", it.groupValues[1].toInt()).put("formato", it.groupValues[2])
                    .put("canales", it.groupValues[3]).put("flags", it.groupValues[4]))
            }
        }
        r.put("errorHal", antes.lastOrNull { "adev_open_output_stream: Unsupported" in it.texto }
            ?.texto?.substringAfter("adev_open_output_stream: ") ?: JSONObject.NULL)
        r.put("flagsDistintas", antes.lastOrNull { "createTrack_l(): mismatch" in it.texto }?.let { l ->
            MISMATCH.find(l.texto)?.let { JSONObject().put("pedidas", it.groupValues[1]).put("salida", it.groupValues[2]) }
        } ?: JSONObject.NULL)
        val inicio = primera(abierta) { "start_output_stream: enter" in it }
        r.put("usecase", inicio?.let { USECASE.find(it.texto)?.groupValues?.get(1) } ?: JSONObject.NULL)
        val hw = primera(abierta) { "es9218_pcm_hw_params(): entry" in it }
        // Modo en que el driver del ES9218P configuró el chip al recibir el formato del bus
        r.put("modoDriver", when {
            primera(abierta) { "DOP Format Running" in it } != null -> "DoP"
            primera(abierta) { "PCM Format Running" in it } != null -> "PCM"
            else -> JSONObject.NULL
        })
        r.put("dac", hw?.let { l ->
            HW_PARAMS.find(l.texto)?.let { JSONObject().put("bits", it.groupValues[1].toInt()).put("tasa", it.groupValues[2].toInt()) }
        } ?: JSONObject.NULL)
        r.put("tiemposMs", JSONObject()
            .put("halInicio", ms(inicio))
            .put("essEncendido", ms(primera(abierta) { "es9218_startup(): entry" in it }))
            .put("essHifi", ms(primera(abierta) { "bypass2hifi(): exit" in it }))
            .put("essFormato", ms(hw))
            .put("essSinMute", ms(primera(abierta) { "mute_state = 0" in it }))
            .put("halListo", ms(primera(abierta) { "start_output_stream: exit" in it }))
            .put("sondaCierra", ms(if (iCierre < 0) null else despues[iCierre]))
            .put("halStandby", ms(primera(cerrada) { "out_standby: enter" in it }))
            .put("essMute", ms(primera(cerrada) { "mute_state = 1" in it }))
            .put("essApagado", ms(primera(cerrada) { "es9218_shutdown(): entry" in it })))
        return r
    }
}
