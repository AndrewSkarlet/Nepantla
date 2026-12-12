package com.project.nepantla.sonda.informe

/**
 * Privacidad del informe. No se recolectan IMEI, número de serie ni cuentas; además, las
 * direcciones MAC (Bluetooth) se enmascaran: solo quedan los dos últimos bytes.
 */
object Privacidad {
    // Los ":" van como \x3A: en Android (ICU) "[:" y ":]" dentro de una clase son sintaxis de propiedades
    private val MAC = Regex("""(?<![0-9A-Fa-f\x3A])([0-9A-Fa-f]{2}[\x3A-]){5}([0-9A-Fa-f]{2})(?![0-9A-Fa-f\x3A])""")

    /** "AA:BB:CC:DD:EE:FF" → "XX:XX:XX:XX:EE:FF". */
    fun enmascararMac(texto: String): String = MAC.replace(texto) { m ->
        val sep = if (m.value.contains('-')) "-" else ":"
        val partes = m.value.split(':', '-')
        List(4) { "XX" }.plus(partes.takeLast(2)).joinToString(sep)
    }
}
