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
import androidx.compose.material3.Button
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
    "EFECTOS" -> "Todavía lleva algún efecto de sonido."
    "MEZCLA" -> "Entró mezclada con la anterior."
    "VELOCIDAD_Y_TONO" -> "Se le cambió la velocidad o el tono."
    "ANDROID" -> "Todavía pasa por Android."
    else -> "Algo la cambia ($clave)."
}

const val QUE_HACE_BIT_PERFECT = "Con un DAC USB, la música le llega directo y sin cambios. Mientras esté encendido no se usan el ecualizador, el volumen parejo, " +
    "las mezclas, el crossfeed, los efectos, el fundido al pausar, la velocidad ni el tono. Al apagarlo vuelven como los tenías."

// ---------- BitperfectXMixed ----------
//
// Lo que pidió Andrew (26 dic 2026): directo al DAC, con todos los ajustes. No dice que la música llegue intacta: dice que solo la procesó
// Nepantla. `afirma`: solo con una canción que de verdad va por USB
data class EstadoXMixed(val afirma: Boolean, val titular: String, val detalle: String)

fun estadoXMixed(c: CadenaCore?, dac: String): EstadoXMixed {
    if (c == null || c.backend != BACKEND_USB) return EstadoXMixed(false, "Listo en $dac", "Pon una canción para comprobarlo. Empieza con el volumen bajo.")
    val cambios = c.cambios
    return EstadoXMixed(true, "Solo la procesa Nepantla", "Va directo a $dac, sin pasar por el audio de Android. " + when {
        cambios == null -> "No se sabe qué le cambia Nepantla a esta canción."
        cambios.isEmpty() -> "Ahora mismo Nepantla no le cambia nada."
        else -> "Nepantla le aplica: ${cambios.joinToString(", ", transform = ::nombreDeCambio)}."
    })
}

private fun nombreDeCambio(clave: String): String = when (clave) {
    "REMUESTREO" -> "cambio de frecuencia"
    "FORMATO" -> "ajuste a los bits del DAC"
    "VOLUMEN" -> "volumen"
    "CANALES" -> "mezcla a estéreo"
    "VOLUMEN_PAREJO" -> "volumen parejo"
    "ECUALIZADOR" -> "ecualizador"
    "CROSSFEED" -> "crossfeed"
    "EFECTOS" -> "efectos de sonido"
    "MEZCLA" -> "mezcla con la anterior"
    "VELOCIDAD_Y_TONO" -> "velocidad o tono"
    else -> clave
}

const val QUE_HACE_XMIXED = "Con un DAC USB, la música le llega directo y solo la procesa Nepantla. Puedes usar el ecualizador, el volumen parejo y todos tus ajustes, " +
    "así que puede llegar cambiada. Para que llegue tal cual, usa Bit perfect."

// ---------- Las tarjetas ----------

// Bit perfect, en dorado (el ámbar de Nepantla) mientras está encendido, en claro y en oscuro
private val TINTA_SOBRE_DORADO = Color(0xFF2B1D00)

// Las dos usan el mismo DAC: solo una puede estar encendida, y pasar de una a otra no lo suelta
@Composable
internal fun SalidasDirectas() {
    val contexto = LocalContext.current
    val alcance = rememberCoroutineScope()
    LaunchedEffect(Unit) { if (UsbDac.quedaMudo) AvisoDac.vigilar() }
    val c = MaterialTheme.colorScheme
    val dac = UsbDac.exclusivo
    val perfecto = AjustesAudio.bitPerfect
    val e = dac?.takeIf { perfecto }?.let { estadoBitPerfect(RutaSalidaActual.cadena, it) }
    TarjetaSalidaDirecta("Bit perfect", perfecto, e?.titular, e?.detalle, QUE_HACE_BIT_PERFECT, AMBAR_NEPANTLA, TINTA_SOBRE_DORADO) { si ->
        if (si) alcance.launch { UsbDac.encenderBitPerfect(contexto) } else UsbDac.apagarBitPerfect()
    }
    val x = dac?.takeIf { !perfecto }?.let { estadoXMixed(RutaSalidaActual.cadena, it) }
    TarjetaSalidaDirecta("BitperfectXMixed", x != null, x?.titular, x?.detalle, QUE_HACE_XMIXED, c.primaryContainer, c.onPrimaryContainer) { si ->
        if (si) alcance.launch { UsbDac.encenderXMixed(contexto) } else UsbDac.apagarDirecto()
    }
    // Por qué no se pudo encender, o qué falta para que Android use el DAC
    if (dac == null) UsbDac.aviso?.let {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = c.onSurface, modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp))
    }
    // En MediaTek, sin Shizuku solo sirve el cable, y con él el DAC vuelve a lo suyo
    if (dac == null && UsbDac.porDevolver && (!UsbDac.quedaMudo || AvisoDac.estado == EstadoShizuku.LISTO)) {
        Button({ alcance.launch { UsbDac.devolver(contexto) } }, Modifier.padding(horizontal = 32.dp, vertical = 4.dp), enabled = !UsbDac.ocupado) { Text("Devolver el DAC") }
    }
    // Para los teléfonos con un DAC interno dedicado. Se ve, y todavía no hace nada
    GrupoDeFilas {
        fila("recordar-directo") {
            FilaInterruptor(
                "Recordar al abrir", "Al abrir Nepantla con el DAC conectado, vuelve a Bit perfect o a BitperfectXMixed, el que hayas dejado. Empieza con el volumen bajo",
                AjustesAudio.recordarDirecto, icono = R.drawable.ic_usb
            ) { AjustesAudio.cambiarRecordarDirecto(it) }
        }
        fila("nativo") { FilaAjuste("Nativo", "Próximamente. Para teléfonos con un DAC interno dedicado", icono = R.drawable.ic_waveform, habilitada = false) }
    }
}

@Composable
private fun TarjetaSalidaDirecta(
    nombre: String, encendida: Boolean, titular: String?, detalle: String?, queHace: String, fondoEncendida: Color, tintaEncendida: Color, onCambio: (Boolean) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val fondo by animateColorAsState(if (encendida) fondoEncendida else colorTarjeta(), tween(450), label = "fondo $nombre")
    val tinta by animateColorAsState(if (encendida) tintaEncendida else c.onSurface, tween(450), label = "tinta $nombre")
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = MARGEN_DE_BLOQUE).fillMaxWidth().background(fondo, RoundedCornerShape(esquina(24))).padding(16.dp)
    ) {
        Text(nombre, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = if (encendida) tinta else c.primary)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(titular ?: if (UsbDac.ocupado) "Un momento…" else "Apagado", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = tinta)
                detalle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = tinta) }
            }
            // El interruptor toma sus colores del tema: aquí, los de la tarjeta
            MaterialTheme(
                colorScheme = if (encendida) c.copy(primary = tintaEncendida, onPrimary = fondoEncendida, onPrimaryContainer = tintaEncendida) else c,
                typography = MaterialTheme.typography, shapes = MaterialTheme.shapes
            ) { Interruptor(encendida, onCambio, Modifier.semantics { contentDescription = nombre }, enabled = !UsbDac.ocupado) }
        }
        if (!encendida) Text(queHace, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
    }
}
