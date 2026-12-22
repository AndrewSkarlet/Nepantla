package com.project.nepantla

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// ---------- Pestaña «Audio» de Ajustes (0.15.0 #5) ----------
//
// FUNCIONAL Y TEMPORAL, sin diseño: la interfaz la rediseña. Modo de salida (Automático, Manual,
// Avanzado), la cadena real de la pista que suena y el panel «Nepantla Core» → «Salida de audio».
// Todo cambio se oye ya (reaplicarConfiguracion, agrupado). Avanzado se completa en #6.

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AjustesAudioPestana() {
    val modo = AjustesAudio.modoAudio
    // Lo detectado de Android (del caché del detector; se vuelve a leer al cambiar de dispositivo)
    var mezcladorHz by remember { mutableStateOf<Int?>(null) }
    val contexto = LocalContext.current
    val perfil = remember { PerfilesAudio.delDispositivo(contexto) }
    // Formato de la salida actual y su nombre («Audífonos USB · FiiO KA3»)
    var formato by remember { mutableStateOf(formatoDelHardware(null, null, perfil)) }
    var salida by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            PropiedadesAudio.enCache<DetectorSalida.Deteccion>("deteccion").let { d ->
                mezcladorHz = d?.mezcladorHz
                if (d != null) formato = DetectorSalida.formatoDe(d)
                salida = d?.takeIf { it.tipoDispositivo != null }?.let { nombreDeSalida(it.tipoDispositivo, DetectorSalida.nombreMostrado(it)) }
            }
            delay(1_000)
        }
    }
    val leido = formato.formato.takeIf { formato.origen == OrigenFormato.FLUJO || formato.origen == OrigenFormato.SONDEO }
    val cadena = RutaSalidaActual.cadena

    SeccionDeFilas("Modo de salida") {
        fila("modo") {
            FilaControl("Modo", modo.descripcion) {
                GrupoConectado(
                    fondoSinElegir = colorSobreTarjeta(),
                    opciones = ModoAudio.entries.map { it.titulo },
                    seleccion = modo.ordinal,
                    onSeleccion = { AjustesAudio.cambiarModoAudio(ModoAudio.entries[it]) }
                )
            }
        }
    }

    SeccionDeFilas("Ahora") {
        fila("resumen") {
            FilaAjuste(
                "Cadena",
                textoResumenCadena(modo, cadena) ?: "Reproduce una canción para ver la cadena real"
            )
        }
        fila("panel") { PanelCoreSalida(panelSalida(cadena, mezcladorHz, formato.bits16, RutaSalidaActual.dispositivo, leido)) }
        fila("perfil_salida") {
            FilaAjuste(
                "Perfil de la salida",
                textoPerfilSalida(salida ?: "Salida actual", formato) +
                    (quienBajaLosBits(cadena?.formatoEntregado, formato)?.let { "\nBaja los bits: $it" } ?: "")
            )
        }
    }

    if (!MotorNepantla.disponible || modo == ModoAudio.AUTOMATICO) return

    // ----- Manual (y Avanzado): remuestreador y su nivel -----
    val r = AjustesAudio.remuestreoElegido
    val calidades = listOf(MotorNepantla.CalidadSoxr.ALTA, MotorNepantla.CalidadSoxr.MUY_ALTA)
    val esSoxr = r.tipo == MotorNepantla.TipoRemuestreo.SOXR
    val esSinc = r.tipo == MotorNepantla.TipoRemuestreo.RUBATO_SINC
    val avanzado = modo == ModoAudio.AVANZADO
    val tipos = if (avanzado) REMUESTREADORES_AVANZADO else REMUESTREADORES_REPRODUCTOR
    val desactivado = r.tipo == MotorNepantla.TipoRemuestreo.NINGUNO
    SeccionDeFilas("Remuestreo") {
        fila("remuestreador") {
            FilaControl(
                "Remuestreador",
                if (desactivado) "Core no convierte: la salida sigue la frecuencia de cada canción y Android reconvierte si hace falta"
                else r.tipo.descripcion
            ) {
                GrupoConectado(
                    fondoSinElegir = colorSobreTarjeta(),
                    opciones = tipos.map { if (it == MotorNepantla.TipoRemuestreo.NINGUNO) "Desactivado" else it.nombre },
                    seleccion = tipos.indexOf(r.tipo),
                    onSeleccion = { AjustesAudio.cambiarRemuestreo(r.copy(tipo = tipos[it])) }
                )
            }
        }
        // Avanzado: todas las calidades de SoXR
        if (avanzado && esSoxr) fila("nivel_soxr") {
            val todas = MotorNepantla.CalidadSoxr.entries
            FilaControl(
                "Calidad de SoXR",
                when (r.calidad) {
                    MotorNepantla.CalidadSoxr.MUY_ALTA -> "Muy alta: 28 bits, doble precisión (64 bits)"
                    MotorNepantla.CalidadSoxr.ALTA -> "Alta: 20 bits; el remuestreo trabaja a 32 bits"
                    MotorNepantla.CalidadSoxr.MEDIA -> "Media: 16 bits; el remuestreo trabaja a 32 bits"
                    MotorNepantla.CalidadSoxr.BAJA -> "Baja: 16 bits, filtro más corto; 32 bits"
                    MotorNepantla.CalidadSoxr.RAPIDA -> "Rápida: la de menos CPU y menos calidad; 32 bits"
                }
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    todas.forEach { q ->
                        FilterChip(selected = r.calidad == q, onClick = { AjustesAudio.cambiarRemuestreo(r.copy(calidad = q)) }, label = { Text(q.nombre) })
                    }
                }
            }
        }
        if ((esSoxr && !avanzado) || esSinc) fila("nivel") {
            FilaControl(
                "Nivel",
                when {
                    esSinc -> "Alto: interpolación cuadrática · Muy alto: cúbica (${r.longitudSinc} puntos)"
                    r.calidad == MotorNepantla.CalidadSoxr.ALTA -> "Alto: el remuestreo de SoXR trabaja a 32 bits"
                    else -> "Muy alto: SoXR en doble precisión (64 bits)"
                }
            ) {
                GrupoConectado(
                    fondoSinElegir = colorSobreTarjeta(),
                    opciones = listOf("Alto", "Muy alto"),
                    seleccion = calidades.indexOf(r.calidad),
                    onSeleccion = { AjustesAudio.cambiarRemuestreo(r.copy(calidad = calidades[it])) }
                )
            }
        }
        if (r.tipo == MotorNepantla.TipoRemuestreo.RUBATO_FFT) fila("fft") {
            FilaAjuste("Nivel", "Rubato FFT tiene un solo nivel")
        }
        // ----- Solo Avanzado (lo que ya existía; #6 agrega bits, frecuencia y salida) -----
        if (avanzado && esSoxr) fila("fase") {
            val fases = MotorNepantla.FaseSoxr.entries
            FilaControl(
                "Fase del filtro",
                when (r.fase) {
                    MotorNepantla.FaseSoxr.LINEAL -> "Sin distorsión de fase; un pequeño eco antes de los golpes (pre-ringing)"
                    MotorNepantla.FaseSoxr.INTERMEDIA -> "Punto medio entre lineal y mínima"
                    MotorNepantla.FaseSoxr.MINIMA -> "Sin eco previo a los golpes; desplaza la fase en agudos"
                }
            ) {
                GrupoConectado(
                    fondoSinElegir = colorSobreTarjeta(),
                    opciones = fases.map { it.nombre },
                    seleccion = fases.indexOf(r.fase),
                    onSeleccion = { AjustesAudio.cambiarRemuestreo(r.copy(fase = fases[it])) }
                )
            }
        }
        if (avanzado && esSoxr) fila("empinado") {
            FilaInterruptor("Filtro empinado", "Conserva más agudos cerca del límite; un poco más de CPU", r.empinado) {
                AjustesAudio.cambiarRemuestreo(r.copy(empinado = it))
            }
        }
        if (avanzado && esSinc) fila("longitud_sinc") {
            FilaControl(
                "Longitud del filtro (Sinc)",
                when {
                    r.longitudSinc >= 512 -> "512 puntos: el filtro más empinado; casi el doble de CPU que 256"
                    r.longitudSinc >= 256 -> "256 puntos (predeterminado): plano hasta 20 kHz"
                    else -> "${r.longitudSinc} puntos: menos CPU, pero recorta agudos cerca de 20 kHz y deja pasar más alias"
                }
            ) {
                GrupoConectado(
                    fondoSinElegir = colorSobreTarjeta(),
                    opciones = LONGITUDES_SINC_AVANZADO.map { "$it" },
                    seleccion = LONGITUDES_SINC_AVANZADO.indexOf(r.longitudSinc),
                    onSeleccion = { AjustesAudio.cambiarRemuestreo(r.copy(longitudSinc = LONGITUDES_SINC_AVANZADO[it])) }
                )
            }
        }
        if (r != REMUESTREO_PREDETERMINADO) fila("restaurar") {
            FilaAjuste(
                "Restaurar el remuestreo", "SoXR Muy alto, fase lineal", icono = R.drawable.ic_restablecer,
                onClick = { AjustesAudio.cambiarRemuestreo(REMUESTREO_PREDETERMINADO) }
            )
        }
    }

    if (!avanzado) return
    // ----- Solo Avanzado (0.15.0 #6): bits, frecuencia y salida. TEMPORAL, sin diseño -----
    val bits = AjustesAudio.bitsSalida
    val hz = AjustesAudio.frecuenciaSalida
    SeccionDeFilas("Salida · Avanzado") {
        fila("bits") {
            FilaControl("Bits del motor", detalleBits(bits, perfil, formato)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BitsSalida.entries.forEach { b ->
                        FilterChip(
                            selected = bits == b, enabled = b.disponible,
                            onClick = { AjustesAudio.cambiarBitsSalida(b) },
                            label = { Text(if (b.disponible) b.titulo else "${b.titulo} · próximamente") }
                        )
                    }
                }
            }
        }
        fila("frecuencia") {
            FilaControl(
                "Frecuencia de muestreo",
                when {
                    desactivado -> "Seguir pista: con el remuestreador desactivado, Core no puede convertir"
                    hz == FRECUENCIA_AUTOMATICA -> "Automática: la del mezclador de Android (detectada)"
                    hz == FRECUENCIA_PISTA -> "Seguir pista: sin remuestreo de Core; Android reconvierte si su mezclador va a otra. Si cambia entre canciones, la salida se reabre (sin gapless)"
                    else -> "Core convierte a ${textoKhz(hz)}. Si el mezclador va a otra, Android vuelve a convertir; si Android no abre ${textoKhz(hz)}, se usa la del mezclador. El panel lo avisa"
                }
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val opciones = listOf(FRECUENCIA_AUTOMATICA to "Automática", FRECUENCIA_PISTA to "Seguir pista") +
                        FRECUENCIAS_AVANZADO.map { it to textoKhz(it) }
                    opciones.forEach { (valor, texto) ->
                        FilterChip(
                            selected = if (desactivado) valor == FRECUENCIA_PISTA else hz == valor,
                            enabled = !desactivado,
                            onClick = { AjustesAudio.cambiarFrecuenciaSalida(valor) },
                            label = { Text(texto) }
                        )
                    }
                }
            }
        }
        fila("backend") {
            FilaControl("Salida", "AAudio nativo; AudioTrack, próximamente") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BackendSalida.entries.forEach { b ->
                        FilterChip(
                            selected = b == BackendSalida.AAUDIO, enabled = b.disponible, onClick = {},
                            label = { Text(if (b.disponible) b.titulo else "${b.titulo} · próximamente") }
                        )
                    }
                }
            }
        }
        if (bits != BitsSalida.AUTOMATICO || hz != FRECUENCIA_AUTOMATICA) fila("restaurar_salida") {
            FilaAjuste(
                "Restaurar bits y frecuencia", "Automáticos: los del mezclador", icono = R.drawable.ic_restablecer,
                onClick = {
                    AjustesAudio.cambiarBitsSalida(BitsSalida.AUTOMATICO)
                    AjustesAudio.cambiarFrecuenciaSalida(FRECUENCIA_AUTOMATICA)
                }
            )
        }
    }
}

// Dos columnas: «Nepantla Core» → «Salida de audio», y los avisos si difieren
@Composable
private fun PanelCoreSalida(p: PanelSalida) {
    val colores = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Nepantla Core", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(24.dp))
            Text("Salida de audio", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        }
        p.filas.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                CeldaPanel(f.etiqueta, f.core, Modifier.weight(1f))
                Text("→", color = colores.onSurfaceVariant, modifier = Modifier.width(24.dp))
                CeldaPanel(f.etiqueta, f.salida, Modifier.weight(1f))
            }
        }
        p.avisos.forEach { Text("⚠ $it", style = MaterialTheme.typography.bodyMedium, color = colores.error) }
        Text(
            "«detectado»: lo dice Android o un perfil medido; sin Shizuku o root no se puede verificar en el hardware",
            style = MaterialTheme.typography.bodySmall, color = colores.onSurfaceVariant
        )
    }
}

@Composable
private fun CeldaPanel(etiqueta: String, valor: ValorPanel?, modifier: Modifier) {
    Column(modifier) {
        Text(etiqueta, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(valor?.texto ?: "—", style = MaterialTheme.typography.bodyLarge)
        if (valor?.detectado == true) {
            Text("detectado", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
        }
    }
}
