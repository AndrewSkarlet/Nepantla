package com.project.nepantla

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

// ---------- Ajustes › Mientras suena ----------

@Composable
internal fun AjustesComportamiento() {
    val v = Vibracion
    SeccionDeFilas("Mientras suena") {
        fila("vibrar") {
            if (!v.puede) FilaAjuste("Vibrar con la música", "Este dispositivo no puede vibrar", icono = R.drawable.ic_vibration, habilitada = false)
            else FilaInterruptor("Vibrar con la música", detalleVibracion(v.conIntensidad), v.encendida, icono = R.drawable.ic_vibration) { v.cambiar(it) }
        }
        if (v.puede && v.encendida) {
            fila("fuente") {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Con qué vibra", style = MaterialTheme.typography.titleLarge)
                    GrupoConectado(
                        opciones = FuenteVibracion.entries.map { it.titulo }, seleccion = v.fuente.ordinal, fondoSinElegir = colorSobreTarjeta(),
                        onSeleccion = { v.ajustar(fuente = FuenteVibracion.entries[it]) }, modifier = Modifier.fillMaxWidth()
                    )
                    Text(v.fuente.ayuda, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            // Sin control de intensidad no haría nada: lo dice el texto de arriba
            if (v.conIntensidad) fila("intensidad") {
                BarraDeVibracion("Intensidad", "${v.intensidad} %", v.intensidad, INTENSIDADES, "Suave", "Fuerte", alSoltar = { v.probar() }) { v.ajustar(intensidad = it) }
            }
            fila("detalle") {
                BarraDeVibracion("Cuánto sigue", textoDetalle(v.detalle), v.detalle, DETALLES, "Poco", "Detallado") { v.ajustar(detalle = it) }
            }
        }
    }
    if (v.puede && v.encendida && !v.deFabrica) BotonReiniciar("Restablecer vibración") {
        v.ajustar(FuenteVibracion.GRAVES, INTENSIDAD_DE_FABRICA, DETALLE_DE_FABRICA)
    }
}

// Como las de «Velocidad y tono»
@Composable
private fun BarraDeVibracion(
    titulo: String, valor: String, actual: Int, rango: IntRange, menos: String, mas: String, alSoltar: () -> Unit = {}, onCambio: (Int) -> Unit
) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(titulo, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            ValorEnPastilla(valor)
        }
        Slider(
            value = actual.toFloat(),
            onValueChange = { val n = (it / PASO).roundToInt() * PASO; if (n != actual) onCambio(n) },
            onValueChangeFinished = alSoltar,
            valueRange = rango.first.toFloat()..rango.last.toFloat(),
            steps = (rango.last - rango.first) / PASO - 1
        )
        Row {
            Text(menos, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(mas, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private const val PASO = 10

fun textoDetalle(detalle: Int): String = when {
    detalle < 20 -> "Lo más marcado"
    detalle < 50 -> "Poco"
    detalle == 50 -> "Normal"
    detalle <= 80 -> "Bastante"
    else -> "Casi todo"
}

fun detalleVibracion(conIntensidad: Boolean): String =
    "El teléfono vibra al ritmo de lo que suena. No cambia el sonido, pero gasta más batería." +
        if (conIntensidad) "" else " El tuyo no puede vibrar más o menos fuerte, así que no hay ajuste de intensidad."
