package com.project.nepantla

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// ---------- Pestaña «Audio» de Ajustes (0.15.0 #5) ----------
//
// FUNCIONAL Y TEMPORAL, sin diseño: la interfaz la rediseña. Modo de salida (Automático, Manual,
// Avanzado), la cadena real de la pista que suena y el panel «Nepantla Core» → «Salida de audio».
// Todo cambio se oye ya (reaplicarConfiguracion, agrupado). Avanzado se completa en #6.

@Composable
fun AjustesAudioPestana() {
    val modo = AjustesAudio.modoAudio
    // Lo detectado de Android (del caché del detector; se vuelve a leer al cambiar de dispositivo)
    var mezcladorHz by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            mezcladorHz = PropiedadesAudio.enCache<DetectorSalida.Deteccion>("deteccion")?.mezcladorHz
            delay(1_000)
        }
    }
    val mezclador16 = remember { ReglaSalida.mezcladorDe16Bits(Build.MODEL, Build.DISPLAY) }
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
        fila("panel") { PanelCoreSalida(panelSalida(cadena, mezcladorHz, mezclador16, RutaSalidaActual.dispositivo)) }
    }

    if (!MotorNepantla.disponible || modo == ModoAudio.AUTOMATICO) return

    // ----- Manual (y Avanzado): remuestreador y su nivel -----
    val r = AjustesAudio.remuestreoElegido
    val calidades = listOf(MotorNepantla.CalidadSoxr.ALTA, MotorNepantla.CalidadSoxr.MUY_ALTA)
    val esSoxr = r.tipo == MotorNepantla.TipoRemuestreo.SOXR
    val esSinc = r.tipo == MotorNepantla.TipoRemuestreo.RUBATO_SINC
    val avanzado = modo == ModoAudio.AVANZADO
    SeccionDeFilas("Remuestreo") {
        fila("remuestreador") {
            FilaControl("Remuestreador", r.tipo.descripcion) {
                GrupoConectado(
                    fondoSinElegir = colorSobreTarjeta(),
                    opciones = REMUESTREADORES_REPRODUCTOR.map { it.nombre },
                    seleccion = REMUESTREADORES_REPRODUCTOR.indexOf(r.tipo),
                    onSeleccion = { AjustesAudio.cambiarRemuestreo(r.copy(tipo = REMUESTREADORES_REPRODUCTOR[it])) }
                )
            }
        }
        if (esSoxr || esSinc) fila("nivel") {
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
