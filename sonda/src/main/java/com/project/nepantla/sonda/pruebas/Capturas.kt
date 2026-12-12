package com.project.nepantla.sonda.pruebas

import com.project.nepantla.sonda.acceso.EjecutorShell
import com.project.nepantla.sonda.informe.Privacidad
import org.json.JSONObject

/** E) Una captura completa de dumpsys, en reposo (ningún stream de la Sonda abierto). */
class CapturaCompleta(
    val clave: String,
    val comando: String,
    val texto: String,
    val ms: Long,
    val completo: Boolean,
    val error: String?,
) {
    val rutaZip: String get() = "capturas/$clave.txt"

    fun toJson() = JSONObject().apply {
        put("comando", comando)
        put("zip", rutaZip)
        put("bytes", texto.toByteArray().size)
        put("ms", ms)
        put("completo", completo)
        put("error", error ?: JSONObject.NULL)
    }
}

object Capturas {
    private val COMANDOS = listOf(
        "audio_flinger" to "dumpsys media.audio_flinger",
        "audio_policy" to "dumpsys media.audio_policy",
        "audio" to "dumpsys audio",
    )

    /** Captura las tres, una sola vez. Las MAC se enmascaran. */
    fun capturar(ejecutor: EjecutorShell): List<CapturaCompleta> = COMANDOS.map { (clave, comando) ->
        val r = ejecutor.ejecutar(comando, 20_000)
        CapturaCompleta(clave, comando, Privacidad.enmascararMac(r.salida), r.ms, r.completo, r.error)
    }
}
