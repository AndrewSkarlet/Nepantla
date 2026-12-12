package com.project.nepantla.sonda.informe

/**
 * Privacidad del informe. No se recolectan IMEI, número de serie ni cuentas; además, las
 * direcciones MAC (Bluetooth) se enmascaran: solo quedan los dos últimos bytes.
 */
object Privacidad {
    private val MAC = Regex("""(?<![0-9A-Fa-f:])([0-9A-Fa-f]{2}[:-]){5}([0-9A-Fa-f]{2})(?![0-9A-Fa-f:])""")

    /** "AA:BB:CC:DD:EE:FF" → "XX:XX:XX:XX:EE:FF". */
    fun enmascararMac(texto: String): String = MAC.replace(texto) { m ->
        val sep = if (m.value.contains('-')) "-" else ":"
        val partes = m.value.split(':', '-')
        List(4) { "XX" }.plus(partes.takeLast(2)).joinToString(sep)
    }
}
