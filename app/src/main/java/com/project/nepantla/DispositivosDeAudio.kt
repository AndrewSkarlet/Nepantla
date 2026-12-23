package com.project.nepantla

import androidx.annotation.DrawableRes

// ---------- Perfil › Mis dispositivos (Interfaz 1.2.0 #17) ----------
//
// Las salidas por las que ya sonó música: las recuerda la app sola (LibretaSalidas). No salen del teléfono.

data class DispositivoAudio(val clave: String, val nombre: String, val formato: String?, val enUso: Boolean)

// La de ahora primero, aunque todavía no haya sonado nada; luego las demás, de la más reciente a la más vieja
fun misDispositivos(recordadas: List<PerfilSalida>, claveActual: String?, nombreActual: String?): List<DispositivoAudio> {
    val todas = recordadas.sortedByDescending { it.aprendidoMs }.map { DispositivoAudio(it.clave, it.salida, textoFormatoHardware(it.formato), it.clave == claveActual) }
    val actual = todas.firstOrNull { it.enUso } ?: claveActual?.let { DispositivoAudio(it, nombreActual ?: "Salida actual", null, true) }
    return listOfNotNull(actual) + todas.filter { !it.enUso }
}

@DrawableRes
fun iconoDeSalida(clave: String): Int = when {
    clave == "ALTAVOZ" -> R.drawable.ic_speaker
    clave == "AURICULAR" -> R.drawable.ic_smartphone
    clave == "CABLE" -> R.drawable.ic_headphones
    clave.startsWith("USB|") -> R.drawable.ic_usb
    // SCO, A2DP, y BLE
    clave.substringBefore('|') in setOf("7", "8", "26", "27", "30") -> R.drawable.ic_bluetooth
    else -> R.drawable.ic_speaker
}
