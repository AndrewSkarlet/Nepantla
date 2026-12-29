package com.project.nepantla

import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable

// ---------- Lo del motor que se ajusta en Sonido ----------
//
// Hasta la interfaz 0.28.1 era una página de Ajustes, «Motor y mezcla». Cada parte va ahora con lo que cambia: la curva, en Cambio de
// canción; el preamp, la referencia y el limitador, en Volumen parejo; lo demás, en Detalles técnicos.

@Composable
internal fun FilasDelMotor() = SeccionDeFilas("Motor") {
    fila("motor") { FilaAjuste("Motor de reproducción", "Nepantla Core: Nepantla Codecs, Symphonia y AAudio", icono = R.drawable.ic_tune) }
    fila("ahorro") {
        FilaInterruptor(
            "Ahorro para teléfonos modestos",
            "Menos trabajo para el procesador: SoXR en Alta aunque esté elegida Muy alta, y DSD a 176.4 / 192 kHz con filtros de 32 bits. " +
                "Apagado, todo va en 64 bits. En DSD se nota en la siguiente canción que abras",
            AjustesAudio.ahorro, icono = R.drawable.ic_speed
        ) { AjustesAudio.cambiarAhorro(it) }
    }
}

@Composable
internal fun CurvaDeMezcla() {
    TituloSeccion("Curva de la mezcla")
    GrupoConectado(
        modifier = Modifier.padding(horizontal = 16.dp),
        fondoSinElegir = colorTarjeta(),
        opciones = listOf("Natural", "Lineal"),
        seleccion = if (AjustesAudio.crossfadeLineal) 1 else 0,
        onSeleccion = { AjustesAudio.cambiarCrossfade(lineal = it == 1) }
    )
    NotaDeSeccion("Natural mantiene el volumen durante la mezcla. Lineal lo baja un poco a la mitad.")
}

@Composable
internal fun MargenAntesDeSaturar() = SeccionDeFilas("Margen") {
    fila("margen") {
        FilaControl(
            "Margen antes de remuestrear",
            "Solo cuando Core remuestrea: baja la señal para que los picos entre muestras no saturen. Si ReplayGain ya la baja, " +
                "se aplica solo lo que falte. Sin remuestreo la salida no se toca.",
            valor = textoMargen(AjustesAudio.margenRemuestreo)
        ) {
            Slider(
                value = AjustesAudio.margenRemuestreo.toFloat(),
                onValueChange = { AjustesAudio.cambiarMargenRemuestreo(it.toDouble()) },
                valueRange = MARGEN_MINIMO_DB.toFloat()..0f,
                steps = 17 // pasos de 0.5 dB
            )
        }
    }
    if (AjustesAudio.margenRemuestreo != MARGEN_PREDETERMINADO_DB) fila("restaurar") {
        FilaAjuste("Restaurar el margen", "−3 dB", icono = R.drawable.ic_restablecer, onClick = { AjustesAudio.cambiarMargenRemuestreo(MARGEN_PREDETERMINADO_DB) })
    }
}

@Composable
internal fun AjusteFinoDeVolumen(avanzado: Boolean) = SeccionDeFilas("Ajuste fino") {
    if (AjustesAudio.modoRg != ModoRg.APAGADO) {
        fila("preamp") {
            val preamp = AjustesAudio.preampRg
            FilaControl("Más o menos fuerte", valor = String.format(java.util.Locale.US, "%+.1f dB", preamp).replace('-', '−')) {
                Slider(
                    value = preamp.toFloat(),
                    onValueChange = { AjustesAudio.cambiarPreampRg(it.toDouble()) },
                    valueRange = PREAMP_RG_MIN.toFloat()..PREAMP_RG_MAX.toFloat(),
                    steps = 23 // pasos de 0.5 dB
                )
            }
        }
        if (avanzado) fila("referencia") {
            FilaControl(
                "Nivel de referencia (LUFS)",
                "−18 LUFS es el de ReplayGain 2.0 (el de las etiquetas). Con la protección de pico, la ganancia nunca hace pasar de 0 dBFS. El volumen del sistema no cambia."
            ) {
                GrupoConectado(
                    fondoSinElegir = colorSobreTarjeta(),
                    opciones = REFERENCIAS_RG.map { String.format(java.util.Locale.US, "%.0f", it).replace('-', '−') },
                    seleccion = REFERENCIAS_RG.indexOf(AjustesAudio.referenciaRg),
                    onSeleccion = { AjustesAudio.cambiarReferenciaRg(REFERENCIAS_RG[it]) }
                )
            }
        }
    }
    fila("limitador") {
        FilaInterruptor(
            "Evitar que se sature", "Un limitador suave: baja lo que pasaría de −0.3 dBFS en lugar de recortarlo",
            AjustesAudio.limitadorSuave, icono = R.drawable.ic_equalizer
        ) { AjustesAudio.cambiarLimitadorSuave(it) }
    }
}
