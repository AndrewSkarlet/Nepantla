package com.project.nepantla

import androidx.compose.runtime.Composable

// ---------- Ajustes › Comportamiento ----------

@Composable
internal fun AjustesComportamiento() {
    SeccionDeFilas("Mientras suena") {
        fila("vibrar") {
            if (!Vibracion.puede) FilaAjuste("Vibrar con la música", "Este dispositivo no puede vibrar", icono = R.drawable.ic_vibration, habilitada = false)
            else FilaInterruptor("Vibrar con la música", detalleVibracion(Vibracion.conIntensidad), Vibracion.encendida, icono = R.drawable.ic_vibration) { Vibracion.cambiar(it) }
        }
    }
}

fun detalleVibracion(conIntensidad: Boolean): String =
    "El teléfono vibra con los golpes graves de lo que suena. No cambia el sonido, pero gasta más batería." +
        if (conIntensidad) "" else " El tuyo no puede vibrar más o menos fuerte: solo se sienten los golpes marcados."
