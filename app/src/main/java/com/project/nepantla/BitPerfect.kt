package com.project.nepantla

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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

// En dorado (el ámbar de Nepantla) mientras está encendido, en claro y en oscuro
private val TINTA_SOBRE_DORADO = Color(0xFF2B1D00)

@Composable
internal fun TarjetaBitPerfect() {
    val contexto = LocalContext.current
    val alcance = rememberCoroutineScope()
    val encendido = AjustesAudio.bitPerfect
    LaunchedEffect(Unit) { if (UsbDac.quedaMudo) AvisoDac.vigilar() }
    val c = MaterialTheme.colorScheme
    val fondo by animateColorAsState(if (encendido) AMBAR_NEPANTLA else colorTarjeta(), tween(450), label = "fondoBitPerfect")
    val tinta by animateColorAsState(if (encendido) TINTA_SOBRE_DORADO else c.onSurface, tween(450), label = "tintaBitPerfect")
    val e = UsbDac.exclusivo?.takeIf { encendido }?.let { estadoBitPerfect(RutaSalidaActual.cadena, it) }
    // Apagado: por qué no se pudo encender, o qué falta para que Android use el DAC
    val detalle = if (encendido) e?.detalle else UsbDac.aviso
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = MARGEN_DE_BLOQUE).fillMaxWidth().background(fondo, RoundedCornerShape(esquina(24))).padding(16.dp)
    ) {
        Text("Bit perfect", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = if (encendido) tinta else c.primary)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(e?.titular ?: if (UsbDac.ocupado) "Un momento…" else "Apagado", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = tinta)
                detalle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = tinta) }
            }
            // El interruptor toma sus colores del tema: aquí, los de la tarjeta
            MaterialTheme(colorScheme = if (encendido) c.copy(primary = TINTA_SOBRE_DORADO, onPrimary = AMBAR_NEPANTLA, onPrimaryContainer = TINTA_SOBRE_DORADO) else c, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes) {
                Interruptor(encendido, { si -> if (si) alcance.launch { UsbDac.encenderBitPerfect(contexto) } else UsbDac.apagarBitPerfect() },
                    Modifier.semantics { contentDescription = "Bit perfect" }, enabled = !UsbDac.ocupado)
            }
        }
        if (!encendido) Text(QUE_HACE_BIT_PERFECT, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
    }
}

// Pedidas por Andrew (26 dic 2026) para los teléfonos con un DAC interno dedicado. Se ven, y todavía no hacen nada
val SALIDAS_POR_VENIR = listOf("BitperfectXMixed", "Nativo")

@Composable
internal fun SalidasPorVenir() = GrupoDeFilas {
    SALIDAS_POR_VENIR.forEach { nombre ->
        fila(nombre) { FilaAjuste(nombre, "Próximamente. Para teléfonos con un DAC interno dedicado", icono = R.drawable.ic_waveform, habilitada = false) }
    }
}
