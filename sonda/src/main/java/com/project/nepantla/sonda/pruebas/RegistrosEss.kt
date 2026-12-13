package com.project.nepantla.sonda.pruebas

import org.json.JSONObject

/**
 * Registros del ES9218P (Quad DAC del LG G8) leídos de /sys/kernel/es9218_dac/registers (nivel 3).
 *
 * SOLO LECTURA: la Sonda solo hace `cat` de ese archivo; nunca escribe en ningún nodo de
 * /sys/kernel/es9218_dac (el driver acepta escrituras en `registers`, que cambiarían el chip).
 *
 * Significado de los bits según la hoja de datos del ES9218P (v2.0, ESS):
 * - #01 INPUT SELECTION: [7:6] SERIAL_LENGTH (pulsos de DATA_CLK por palabra: 00 = 16, 01 = 24, 1x = 32),
 *   [5:4] SERIAL_MODE (00 I2S, 01 LJ, 1x RJ), [3:2] AUTO_SELECT, [1:0] INPUT_SELECT (00 serie, 01 DSD).
 * - #06: [3] DOP_ENABLE (la lógica DoP está habilitada), [2:0] VOLUME_RATE. El driver de LineageOS escribe
 *   0x44 a 48 kHz y 0x43 a otras tasas (en PCM), 0x4a en DoP.
 * - #07: [7:5] FILTER_SHAPE, [3] BYPASS_OSF (salta el filtro de sobremuestreo interno), [0] MUTE.
 * - #10: [7] MASTER_MODE (el chip saca DATA_CLK y DATA1, los relojes de bit y de trama), [6:5] MASTER_DIV.
 * - #29: [2] AUTO_CLK_GEAR, [1:0] MAX_CLK_GEAR.
 * - #64 CHIP ID AND ACTIVE STATUS: [7:2] CHIP_ID (0b11010x = ES9218P), [1] AUTOMUTE_STATUS, [0] LOCK_STATUS
 *   (DPLL enganchado a la tasa de entrada, o 1 si el chip es maestro).
 * - #65: [3:2] CLK_GEAR_R (CLK = XI(MCLK) / 1, 2, 4, 8, manual o automático).
 * - #66–69 DPLL_NUM (#66 es el byte bajo): razón entre la tasa de audio y CLK, por 2³².
 *   Tasa = DPLL × (XI ÷ divisor) / 2³². En el G8, XI = [MCLK_G8_HZ]: con ese valor la fórmula da la tasa que el
 *   kernel le dio al chip a 44,1, 48, 96 y 192 kHz.
 * - #72: [5:4] AUTOMUTE_STATUS (canal 2, canal 1), [3] DOP_VALID (el decodificador DoP detectó una señal DoP
 *   válida), [1] I2S_SELECT (marco y reloj de bits I2S válidos), [0] DSD_SELECT (respaldo DSD en uso).
 * En reposo (bypass) el chip no responde por I2C y todos los registros se leen 0x95.
 */
object RegistrosEss {
    const val MARCA = "@@SONDA_ES9218_REGS@@"
    const val COMANDO = "cat /sys/kernel/es9218_dac/registers 2>/dev/null"

    /** Reloj XI del ES9218P en el G8 (deducido de DPLL, #65 y la tasa del kernel; el driver declara 49,152 MHz). */
    const val MCLK_G8_HZ = 45_158_400L
    private const val SIN_RESPUESTA = 0x95

    private val LINEA = Regex("""<#(\d+)>=\s*0x([0-9A-Fa-f]{1,2})""")
    private val FILTROS = listOf(
        "fase lineal, caída rápida", "fase lineal, caída lenta", "fase mínima, caída rápida", "fase mínima, caída lenta",
        "apodizante rápido 1", "apodizante rápido 2", "híbrido rápido", "brick wall",
    )

    class Lectura(val registros: Map<Int, Int>) {
        /** El chip respondió (no está en bypass). */
        val valida: Boolean get() = registros.isNotEmpty() && registros.values.any { it != SIN_RESPUESTA }
        private fun r(n: Int) = registros[n]?.takeIf { valida }
        private fun bit(n: Int, b: Int) = r(n)?.let { (it shr b) and 1 == 1 }

        val dpll: Long?
            get() {
                val b = listOf(66, 67, 68, 69).map { registros[it] ?: return null }
                return b[0].toLong() or (b[1].toLong() shl 8) or (b[2].toLong() shl 16) or (b[3].toLong() shl 24)
            }
        /** Divisor de CLK que está usando el chip (#65 [3:2]): 1, 2, 4 u 8. */
        val divisorReloj: Int? get() = r(65)?.let { 1 shl ((it shr 2) and 3) }
        /** DPLL enganchado (#64 [0]); también 1 si el chip es maestro. */
        val enganchado: Boolean? get() = bit(64, 0)
        /** Tasa de entrada medida por el chip: DPLL × (XI ÷ divisor) / 2³², solo con el DPLL enganchado. */
        val tasaMedidaHz: Long?
            get() {
                val d = dpll ?: return null
                val div = divisorReloj ?: return null
                if (d <= 0 || enganchado != true) return null
                return Math.round(d * (MCLK_G8_HZ.toDouble() / div) / 4294967296.0)
            }
        val mute: Boolean? get() = bit(7, 0)
        val dop: Boolean? get() = bit(6, 3)
        val dopValido: Boolean? get() = bit(72, 3)
        val i2sValido: Boolean? get() = bit(72, 1)
        val maestro: Boolean? get() = bit(10, 7)
        val palabraSerie: String?
            get() = r(1)?.let { when ((it shr 6) and 3) { 0 -> "16 bits"; 1 -> "24 bits"; else -> "32 bits" } }
        val chip: String? get() = r(64)?.let { if (it and 0xF8 == 0xD0) "ES9218P" else "0x%02X".format(it and 0xFC) }
        /** Según el valor que el driver escribe en #06 en PCM: "48 kHz", "otra", "DoP" o el valor crudo. */
        val tasaSegunDriver: String?
            get() = r(6)?.let { when (it) { 0x44 -> "48 kHz"; 0x43 -> "otra"; 0x4A -> "DoP"; else -> "0x%02X".format(it) } }

        fun toJson() = JSONObject().apply {
            fun put2(k: String, v: Any?) = put(k, v ?: JSONObject.NULL)
            put("valida", valida)
            put2("dpll", dpll?.let { "0x%08X".format(it) })
            put2("divisorReloj", divisorReloj)
            put2("tasaMedidaHz", tasaMedidaHz)
            put("mclkHz", MCLK_G8_HZ)
            put2("enganchado", enganchado)
            put2("automute", bit(64, 1))
            put2("mute", mute)
            put2("dop", dop)
            put2("dopValido", dopValido)
            put2("i2sValido", i2sValido)
            put2("dsdRespaldo", bit(72, 0))
            put2("maestro", maestro)
            put2("palabraSerie", palabraSerie)
            put2("filtro", r(7)?.let { FILTROS[(it shr 5) and 7] })
            put2("bypassOsf", bit(7, 3))
            put2("autoClockGear", bit(29, 2))
            put2("chip", chip)
            put2("tasaSegunDriver", tasaSegunDriver)
            put("registros", JSONObject().apply { registros.toSortedMap().forEach { (k, v) -> put("%02d".format(k), "0x%02X".format(v)) } })
        }
    }

    /** null si el texto no trae registros (otro teléfono, sin root o el nodo no existe). */
    fun parsear(texto: String): Lectura? {
        val m = LINEA.findAll(texto).associate { it.groupValues[1].toInt() to it.groupValues[2].toInt(16) }
        return if (m.isEmpty()) null else Lectura(m)
    }
}
