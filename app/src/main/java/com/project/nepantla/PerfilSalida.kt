package com.project.nepantla

import org.json.JSONObject

// ---------- Formato de la salida según el hardware (0.26.0) ----------
//
// Core entrega 16 bits con dither si la salida trabaja a 16; si no, float: Android mezcla en float y
// al bajar a 16 redondea sin dither. Desde Android 14 el formato se lee (AAudioStream_getHardware*);
// antes, o si Android no lo dice, vale el perfil medido del teléfono (PerfilesAudio). La frecuencia no
// se decide aquí: es la del sondeo, que se repite en cada cambio de salida.

// Lo que se leyó del hardware con un flujo: el que suena (`ruta_salida` del motor) o el sondeo
data class LecturaHardware(val formato: String?, val canales: Int?, val dispositivoId: Int?) {
    // ¿Se leyó en el dispositivo `id`? Sin id en alguno de los dos no se puede contradecir
    fun esDe(id: Int?): Boolean = dispositivoId == null || dispositivoId <= 0 || id == null || dispositivoId == id
}

fun leerHardware(flujo: JSONObject?): LecturaHardware? {
    val h = flujo?.optJSONObject("hardware") ?: return null
    return LecturaHardware(
        // AAudio contesta que no lo reconoce: es como no saberlo
        formato = h.textoONulo("formato")?.takeIf { it != "NO_RECONOCIDO_POR_AAUDIO" },
        canales = h.largoONulo("canales")?.toInt(),
        dispositivoId = flujo.largoONulo("dispositivo_id")?.toInt()
    )
}

enum class OrigenFormato(val texto: String) {
    FLUJO("leído del flujo que suena"),
    SONDEO("leído del sondeo"),
    PERFIL_TELEFONO("perfil medido del teléfono"),
    SIN_DATO("Android no lo dice")
}

// `formato`: clave del motor (ENTERO_16, ENTERO_24_O_8_24, ENTERO_32, FLOTANTE_32) o null si no se sabe
data class FormatoHardware(val formato: String?, val origen: OrigenFormato) {
    val bits16: Boolean get() = formato == "ENTERO_16"
}

// Lo leído gana sobre el perfil medido del teléfono, que vale para todas sus salidas por igual
fun formatoDelHardware(sondeo: String?, telefono: PerfilAudio?): FormatoHardware = when {
    sondeo != null -> FormatoHardware(sondeo, OrigenFormato.SONDEO)
    telefono?.mezcladorBits != null -> FormatoHardware("ENTERO_${telefono.mezcladorBits}", OrigenFormato.PERFIL_TELEFONO)
    else -> FormatoHardware(null, OrigenFormato.SIN_DATO)
}
