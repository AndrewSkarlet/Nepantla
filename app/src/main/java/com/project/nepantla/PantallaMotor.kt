package com.project.nepantla

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

// ---------- Ajustes › Motor y mezcla (Interfaz 1.2.0 #17; antes «Sonido») ----------
//
// Solo en Avanzado. La duración de la mezcla y ReplayGain son los mismos ajustes que «Cambio de canción» y «Volumen parejo»
// de la página Audio.

@Composable
internal fun AjustesMotor() {
    SeccionDeFilas("Motor") {
        fila("motor") {
            FilaAjuste(
                "Motor de reproducción",
                if (AjustesAudio.motorNoDisponible) "Nepantla Core no se pudo cargar: no se puede reproducir música en este dispositivo (el motor solo existe para arm64)" +
                    (MotorNepantla.errorCarga?.let { ". $it" } ?: "")
                else "Nepantla Core: Nepantla Codecs, Symphonia y AAudio",
                icono = R.drawable.ic_tune
            )
        }
        if (MotorNepantla.disponible) {
            fila("dsd_ligero") {
                FilaInterruptor(
                    "DSD ligero",
                    "Convierte DSD a 176.4 / 192 kHz en vez de 352.8 / 384 kHz: menos trabajo para el procesador. Se aplica a la siguiente canción que abras",
                    AjustesAudio.dsdLigero, icono = R.drawable.ic_speed
                ) { AjustesAudio.cambiarDsdLigero(it) }
            }
            fila("dsd_f32") {
                FilaInterruptor(
                    "DSD en f32",
                    "Las dos últimas etapas de la conversión DSD en precisión simple (diferencia bajo −130 dBFS). Se aplica a la siguiente canción que abras",
                    AjustesAudio.dsdF32, icono = R.drawable.ic_waveform
                ) { AjustesAudio.cambiarDsdF32(it) }
            }
        }
    }
    if (!MotorNepantla.disponible) return

    SeccionDeFilas("Crossfade") {
        fila("crossfade") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                DuracionDeMezcla(
                    "Duración",
                    "Mezcla el final de una canción con el principio de la otra, también con «siguiente» y «anterior». " +
                        "En 0 s, gapless. Como mucho dura la mitad de la canción más corta."
                )
            }
        }
        fila("crossfade_curva") {
            FilaControl("Curva", "Natural mantiene el volumen durante la mezcla. Lineal lo baja un poco a la mitad.") {
                GrupoConectado(
                    fondoSinElegir = colorSobreTarjeta(),
                    opciones = listOf("Natural", "Lineal"),
                    seleccion = if (AjustesAudio.crossfadeLineal) 1 else 0,
                    onSeleccion = { AjustesAudio.cambiarCrossfade(lineal = it == 1) }
                )
            }
        }
        fila("crossfade_albumes") {
            FilaInterruptor(
                "Respetar álbumes",
                "Entre pistas seguidas de un mismo álbum, gapless. Con «siguiente» y «anterior» sí hay crossfade",
                AjustesAudio.crossfadeRespetaAlbumes, icono = R.drawable.ic_album
            ) { AjustesAudio.cambiarCrossfade(respetaAlbumes = it) }
        }
        fila("bitperfect_prueba") {
            FilaInterruptor(
                "Regla de BitPerfect (prueba)",
                "Anula el crossfade (solo gapless), la velocidad y el tono. No cambia nada más de la salida",
                AjustesAudio.bitPerfectPrueba, icono = R.drawable.ic_check
            ) { AjustesAudio.cambiarCrossfade(bitPerfect = it) }
        }
    }

    SeccionDeFilas("Margen y limitador") {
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
        fila("limitador") {
            FilaInterruptor(
                "Limitador suave de picos",
                "Después del remuestreo, baja con suavidad lo que pasaría de −0.3 dBFS en lugar de recortarlo",
                AjustesAudio.limitadorSuave, icono = R.drawable.ic_equalizer
            ) { AjustesAudio.cambiarLimitadorSuave(it) }
        }
        if (AjustesAudio.margenRemuestreo != MARGEN_PREDETERMINADO_DB || !AjustesAudio.limitadorSuave) fila("restaurar") {
            FilaAjuste(
                "Restaurar margen y limitador", "−3 dB con el limitador encendido", icono = R.drawable.ic_restablecer,
                onClick = {
                    AjustesAudio.cambiarMargenRemuestreo(MARGEN_PREDETERMINADO_DB)
                    AjustesAudio.cambiarLimitadorSuave(true)
                }
            )
        }
    }

    SeccionDeFilas("ReplayGain") {
        val modos = ModoRg.entries
        fila("modo") {
            FilaControl(
                "Modo",
                when (AjustesAudio.modoRg) {
                    ModoRg.ALBUM -> "Ganancia del álbum (si falta, la de la pista): respeta las diferencias entre canciones"
                    ModoRg.PISTA -> "Ganancia de cada pista: todas suenan parejo"
                    ModoRg.APAGADO -> "Sin ReplayGain: Core no aplica ninguna ganancia"
                } + ". Sin etiquetas, Core mide la sonoridad (EBU R128) en segundo plano y la usa desde la siguiente reproducción; nunca se escribe en tus archivos."
            ) {
                GrupoConectado(
                    fondoSinElegir = colorSobreTarjeta(),
                    opciones = modos.map { it.nombre },
                    seleccion = modos.indexOf(AjustesAudio.modoRg),
                    onSeleccion = { AjustesAudio.cambiarModoRg(modos[it]) }
                )
            }
        }
        if (AjustesAudio.modoRg != ModoRg.APAGADO) {
            fila("preamp") {
                val preamp = AjustesAudio.preampRg
                FilaControl("Preamp", valor = String.format(java.util.Locale.US, "%+.1f dB", preamp).replace('-', '−')) {
                    Slider(
                        value = preamp.toFloat(),
                        onValueChange = { AjustesAudio.cambiarPreampRg(it.toDouble()) },
                        valueRange = PREAMP_RG_MIN.toFloat()..PREAMP_RG_MAX.toFloat(),
                        steps = 23 // pasos de 0.5 dB
                    )
                }
            }
            fila("referencia") {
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
    }
}
