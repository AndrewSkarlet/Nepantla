package com.project.nepantla

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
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
    val context = LocalContext.current
    val elegirImagen = rememberSelectorDeImagen()
    var opciones by remember { mutableStateOf(false) }
    TituloSeccion("Visualizador")
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Visualizador.entries.forEach { MiniaturaDeVisualizador(it, Modifier.weight(1f)) } }
    Text(
        if (Extensiones.visualizadores.isEmpty()) "Toca uno para encenderlo." else "Se abren en el reproductor, en sus tres puntos. Desliza a los lados para pasar de uno a otro. No cambian cómo suena, pero gastan más batería.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 6.dp)
    )
    if (Extensiones.visualizadores.isNotEmpty()) GrupoDeFilas {
        opcionesDeTodos()
        if (Extensiones.encendida(Visualizador.IMAGEN)) fila("imagen") {
            FilaAjuste("Tu imagen", "Partículas, letra y medidores", onClick = { opciones = true }) { ValorYFlecha(AjustesVisual.particulas.titulo) }
        }
    }
    if (opciones) HojaConTitulo("Tu imagen", onCerrar = { opciones = false }, completa = true) { GrupoDeFilas(lados = 0.dp) { opcionesDeImagen(context, elegirImagen) } }

    val permisoDeVideo = rememberPermisoDeVideo()
    SeccionDeFilas("Video") {
        fila("video") {
            FilaInterruptor("Video en el reproductor", "Si junto a la canción hay un video con su mismo nombre, se ve mientras suena", PreferenciasVisuales.videoCancion, icono = R.drawable.ic_movie) {
                PreferenciasVisuales.cambiarVideoCancion(it)
            }
        }
        // Solo mientras falte el permiso: sin él se ven los de las carpetas elegidas, y en lo demás la portada normal
        if (permisoDeVideo != null && (PreferenciasVisuales.videoCancion || PreferenciasVisuales.animaciones)) fila("permiso") {
            FilaQueAbre("Permitir portadas animadas", "Y los videos de tus canciones. Android pide un permiso para verlos: el cover.mp4 que haya junto a tu música, y los que se llamen como la canción", R.drawable.ic_shield, permisoDeVideo)
        }
    }

    SeccionDeFilas("Vibración") {
        fila("vibrar") {
            if (!v.puede) FilaAjuste("Vibrar con la música", "Este dispositivo no puede vibrar", icono = R.drawable.ic_vibration, habilitada = false)
            else FilaInterruptor("Vibrar con la música", detalleVibracion(v.conIntensidad), v.encendida, icono = R.drawable.ic_vibration) { v.cambiar(it) }
        }
        if (v.puede && v.encendida) {
            fila("fuente") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Con qué vibra", style = MaterialTheme.typography.bodyLarge)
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
    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(titulo, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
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
