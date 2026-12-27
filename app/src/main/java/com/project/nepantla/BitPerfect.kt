package com.project.nepantla

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

// ---------- Bit perfect ----------
//
// Un solo botón: USB exclusivo (UsbDac) y nada que cambie la música (AjustesAudio.bitPerfect). Encenderlo no promete nada: si la
// canción llega intacta al DAC lo dice Core por cada una (`cadena.cambios`), y aquí se explica.

// `titular`: lo importante, en una línea. `intacta`: null = no hay nada sonando que comprobar
data class EstadoBitPerfect(val intacta: Boolean?, val titular: String, val detalle: String? = null)

fun estadoBitPerfect(c: CadenaCore?, dac: String): EstadoBitPerfect {
    // Con la cadena de antes de entrar tampoco se sabe
    val cambios = c?.cambios?.takeIf { c.backend == BACKEND_USB } ?: return EstadoBitPerfect(null, "Listo en $dac", "Pon una canción para comprobarlo. Empieza con el volumen bajo.")
    val formato = listOfNotNull(textoFormatoCorto(c.formatoEntregado), c.frecuenciaEntregada?.takeIf { it > 0 }?.let(::textoKhz)).joinToString(" a ")
    if (cambios.isEmpty()) return EstadoBitPerfect(true, "La música llega intacta", "$dac recibe exactamente lo que trae el archivo: $formato.")
    return EstadoBitPerfect(false, "Esta canción no llega intacta", cambios.joinToString("\n") { motivoDeCambio(it, c, dac) })
}

private fun motivoDeCambio(clave: String, c: CadenaCore, dac: String): String = when (clave) {
    "REMUESTREO" -> {
        val (de, a) = c.entradaHz to (c.salidaHz ?: c.frecuenciaEntregada)
        if (de != null && a != null) "$dac no tiene ${textoKhz(de)}: Nepantla la convierte a ${textoKhz(a)}." else "$dac no tiene la frecuencia de esta canción, y Nepantla la convierte."
    }
    "FORMATO" -> {
        val a = textoFormatoCorto(c.formatoEntregado) ?: "los bits del DAC"
        when {
            c.fuenteCodec?.startsWith("DSD") == true -> "Es DSD: Nepantla la convierte a PCM."
            c.fuenteCodecFloat32 -> "${c.fuenteCodec ?: "El archivo"} es un formato con pérdida: al descomprimirla se redondea a $a."
            c.fuenteBits != null -> "La canción es de ${c.fuenteBits} bits y se redondea a $a, lo que recibe $dac."
            else -> "Se redondea a $a, lo que recibe $dac."
        }
    }
    "VOLUMEN" -> "Este volumen lo baja Nepantla, porque $dac no puede bajarlo solo."
    "CANALES" -> "Tiene más de dos canales: Nepantla los junta en estéreo."
    // Lo demás se apaga con el botón: solo se ve mientras termina de aplicarse
    "VOLUMEN_PAREJO" -> "Todavía lleva el volumen parejo."
    "ECUALIZADOR" -> "Todavía lleva el ecualizador."
    "CROSSFEED" -> "Todavía lleva el crossfeed."
    "MEZCLA" -> "Entró mezclada con la anterior."
    "VELOCIDAD_Y_TONO" -> "Se le cambió la velocidad o el tono."
    "ANDROID" -> "Todavía pasa por Android."
    else -> "Algo la cambia ($clave)."
}

const val QUE_HACE_BIT_PERFECT = "Con un DAC USB, la música le llega directo y sin cambios. Mientras esté encendido no se usan el ecualizador, el volumen parejo, " +
    "las mezclas, el crossfeed, la velocidad ni el tono. Al apagarlo vuelven como los tenías."

@Composable
internal fun TarjetaBitPerfect() {
    val contexto = LocalContext.current
    val alcance = rememberCoroutineScope()
    val encendido = AjustesAudio.bitPerfect
    LaunchedEffect(Unit) { if (UsbDac.quedaMudo) AvisoDac.vigilar() }
    TarjetaFuncion("Bit perfect", if (encendido) null else QUE_HACE_BIT_PERFECT) {
        val e = UsbDac.exclusivo?.takeIf { encendido }?.let { estadoBitPerfect(RutaSalidaActual.cadena, it) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    e?.titular ?: if (UsbDac.ocupado) "Un momento…" else "Apagado", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    color = if (e?.intacta == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                // Apagado: por qué no se pudo encender, o qué falta para que Android use el DAC
                (if (encendido) e?.detalle else UsbDac.aviso)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Interruptor(encendido, { si -> if (si) alcance.launch { UsbDac.encenderBitPerfect(contexto) } else UsbDac.apagarBitPerfect() },
                Modifier.semantics { contentDescription = "Bit perfect" }, enabled = !UsbDac.ocupado)
        }
    }
}
