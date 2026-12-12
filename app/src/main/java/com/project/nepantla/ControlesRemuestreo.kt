package com.project.nepantla

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

// ---------- Controles del remuestreador ----------
//
// Compartidos por Ajustes (reproducción normal) y el Laboratorio (pruebas).
// Solo dibujan la configuración; cada pantalla decide dónde la guarda.
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlesRemuestreo(
    config: MotorNepantla.ConfigRemuestreo,
    onTipo: (MotorNepantla.TipoRemuestreo) -> Unit,
    onCalidad: (MotorNepantla.CalidadSoxr) -> Unit,
    onFase: (MotorNepantla.FaseSoxr) -> Unit,
    onEmpinado: (Boolean) -> Unit,
    onLongitud: (Int) -> Unit,
    activo: Boolean,
    tipos: List<MotorNepantla.TipoRemuestreo> = MotorNepantla.TipoRemuestreo.entries,
    titulo: String = "Remuestreo del motor",
    calidades: List<MotorNepantla.CalidadSoxr> = MotorNepantla.CalidadSoxr.entries,
    // Reemplaza la explicación de a dónde convierte (p. ej. en Ajustes, con el plan de salida)
    destino: String = "Convierte a la frecuencia del mezclador de Android"
) {
    Text(titulo, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
    if (tipos.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        tipos.forEach { t ->
            FilterChip(selected = config.tipo == t, onClick = { onTipo(t) }, label = { Text(t.nombre) })
        }
    }
    Text(
        config.tipo.descripcion + (if (config.tipo != MotorNepantla.TipoRemuestreo.NINGUNO) ". $destino" else "") +
            if (activo) " · aplica al reiniciar" else "",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 4.dp, bottom = 6.dp)
    )
    when (config.tipo) {
        MotorNepantla.TipoRemuestreo.SOXR -> {
            Text("Calidad", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                calidades.forEach { q ->
                    FilterChip(selected = config.calidad == q, onClick = { onCalidad(q) }, label = { Text(q.nombre) })
                }
            }
            Text("Fase del filtro", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MotorNepantla.FaseSoxr.entries.forEach { f ->
                    FilterChip(selected = config.fase == f, onClick = { onFase(f) }, label = { Text(f.nombre) })
                }
            }
            Text(
                when (config.fase) {
                    MotorNepantla.FaseSoxr.LINEAL -> "Sin distorsión de fase; un pequeño eco antes de los golpes (pre-ringing)"
                    MotorNepantla.FaseSoxr.INTERMEDIA -> "Punto medio entre lineal y mínima"
                    MotorNepantla.FaseSoxr.MINIMA -> "Sin eco previo a los golpes; desplaza la fase en agudos"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp)
            )
            Row(
                Modifier
                    .padding(top = 8.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(colorTarjeta())
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Filtro empinado", style = MaterialTheme.typography.bodyLarge)
                    Text("Conserva más agudos cerca del límite; un poco más de CPU", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = config.empinado, onCheckedChange = onEmpinado)
            }
        }
        MotorNepantla.TipoRemuestreo.RUBATO_SINC -> {
            Text("Largo del filtro", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(64, 128, 256, 512).forEach { n ->
                    FilterChip(selected = config.longitudSinc == n, onClick = { onLongitud(n) }, label = { Text("$n") })
                }
            }
            Text("Más largo = más fiel en agudos y más CPU", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp))
        }
        else -> {}
    }
}

