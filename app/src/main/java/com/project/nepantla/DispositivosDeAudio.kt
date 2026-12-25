package com.project.nepantla

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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

// Se vuelve a mirar mientras se ve: se puede conectar otro
@Composable
fun rememberMisDispositivos(): List<DispositivoAudio> {
    val context = LocalContext.current
    val dispositivos by produceState(emptyList<DispositivoAudio>()) {
        while (true) {
            value = withContext(Dispatchers.IO) {
                val d = PropiedadesAudio.enCache<DetectorSalida.Deteccion>("deteccion")?.takeIf { it.tipoDispositivo != null }
                val nombre = d?.let { DetectorSalida.nombreMostrado(it) }
                misDispositivos(PerfilesSalida.todas(context), claveSalida(d?.tipoDispositivo, nombre), d?.let { nombreDeSalida(it.tipoDispositivo, nombre) })
            }
            delay(2_000)
        }
    }
    return dispositivos
}

// Uno con ecualizador que la libreta ya olvidó (guarda los 40 últimos): lo que diga su clave
fun nombreDeClaveSalida(clave: String): String = when (clave) {
    "ALTAVOZ" -> nombreDeSalida(ReglaSalida.ALTAVOZ, null)
    "AURICULAR" -> nombreDeSalida(ReglaSalida.AURICULAR, null)
    "CABLE" -> nombreDeSalida(ReglaSalida.AUDIFONOS_CABLE, null)
    else -> {
        val tipo = clave.substringBefore('|').let { if (it == "USB") ReglaSalida.USB_DISPOSITIVO else it.toIntOrNull() }
        nombreDeSalida(tipo, clave.substringAfter('|', ""))
    }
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
