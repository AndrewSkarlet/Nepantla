package com.project.nepantla.sonda.pruebas

import org.json.JSONObject

/**
 * Registros del ES9218P (Quad DAC del LG G8) leídos de /sys/kernel/es9218_dac/registers (nivel 3).
 *
 * SOLO LECTURA: la Sonda solo hace `cat` de ese archivo; nunca escribe en ningún nodo de
 * /sys/kernel/es9218_dac (el driver acepta escrituras en `registers`, que cambiarían el chip).
 *
 * Significado de los bits, según el driver de LineageOS (techpack/audio/asoc/codecs/es9218p.c, lineage-21):
 * - #01 bits 7:6: formato serie; 0x00 = 16 bits, 0x80 = 24/32 bits (es9218p_set_bit_width).
 * - #06 bit 3 (0x08): DoP (DOP_EN_MASK). En PCM el driver escribe 0x44 si el kernel le dio 48 kHz y 0x43 con
 *   cualquier otra tasa (es9218p_set_volume_rate); en DoP, 0x4a. Es la única pista de la tasa en los registros.
 * - #07 bit 0: mute (el driver hace reg | 0x01 para mutear); bits 7:5, filtro; bit 3, modo de 384 kHz.
 * - #64 bits 7:4: identificador del chip (0xD0 = ES9218P). El bit 0 no lo define el driver.
 * - #66–69: número del DPLL (#69 es el byte alto). NO da la tasa: en el G8 vale 0x0116A4EC tanto con el bus a
 *   48 kHz como a 192 kHz (probablemente por el clock gearing automático, #29 = 0x06; inferencia). Se guarda
 *   crudo y solo indica si hay señal (≠ 0).
 * - #27 y #72: el driver no define sus bits; se guardan crudos.
 * En reposo (bypass) el chip no responde por I2C y todos los registros se leen 0x95.
 */
object RegistrosEss {
    const val MARCA = "@@SONDA_ES9218_REGS@@"
    const val COMANDO = "cat /sys/kernel/es9218_dac/registers 2>/dev/null"

    private const val SIN_RESPUESTA = 0x95

    private val LINEA = Regex("""<#(\d+)>=\s*0x([0-9A-Fa-f]{1,2})""")

    class Lectura(val registros: Map<Int, Int>) {
        /** El chip respondió (no está en bypass). */
        val valida: Boolean get() = registros.isNotEmpty() && registros.values.any { it != SIN_RESPUESTA }
        private fun r(n: Int) = registros[n]
        val dpll: Long?
            get() {
                val b = listOf(66, 67, 68, 69).map { r(it) ?: return null }
                return b[0].toLong() or (b[1].toLong() shl 8) or (b[2].toLong() shl 16) or (b[3].toLong() shl 24)
            }
        /** Según el valor que el driver escribe en #06 en PCM: "48 kHz", "otra" (≠ 48 kHz), "DoP" o el valor crudo. */
        val tasaSegunDriver: String?
            get() = r(6)?.takeIf { valida }?.let {
                when (it) { 0x44 -> "48 kHz"; 0x43 -> "otra"; 0x4A -> "DoP"; else -> "0x%02X".format(it) }
            }
        val mute: Boolean? get() = r(7)?.takeIf { valida }?.let { it and 0x01 != 0 }
        val dop: Boolean? get() = r(6)?.takeIf { valida }?.let { it and 0x08 != 0 }
        val formatoSerie: String?
            get() = r(1)?.takeIf { valida }?.let {
                when (it and 0xC0) { 0x00 -> "16 bits"; 0x80 -> "24/32 bits"; else -> "0x%02X".format(it and 0xC0) }
            }
        val chip: String? get() = r(64)?.takeIf { valida }?.let { if (it and 0xF0 == 0xD0) "ES9218P" else "0x%02X".format(it and 0xF0) }

        fun toJson() = JSONObject().apply {
            put("valida", valida)
            put("dpll", dpll?.let { "0x%08X".format(it) } ?: JSONObject.NULL)
            put("tasaSegunDriver", tasaSegunDriver ?: JSONObject.NULL)
            put("dpllActivo", (dpll ?: 0L) > 0 && valida)
            put("mute", mute ?: JSONObject.NULL)
            put("dop", dop ?: JSONObject.NULL)
            put("formatoSerie", formatoSerie ?: JSONObject.NULL)
            put("chip", chip ?: JSONObject.NULL)
            put("chipStatusBit0", r(64)?.takeIf { valida }?.let { it and 0x01 } ?: JSONObject.NULL)
            put("registros", JSONObject().apply { registros.toSortedMap().forEach { (k, v) -> put("%02d".format(k), "0x%02X".format(v)) } })
        }
    }

    /** null si el texto no trae registros (otro teléfono, sin root o el nodo no existe). */
    fun parsear(texto: String): Lectura? {
        val m = LINEA.findAll(texto).associate { it.groupValues[1].toInt() to it.groupValues[2].toInt(16) }
        return if (m.isEmpty()) null else Lectura(m)
    }
}
