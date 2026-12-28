package com.project.nepantla

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Pausa la música al acabarse el tiempo, o al terminar la canción actual
object Temporizador {
    var finEnMs by mutableStateOf<Long?>(null)
        private set
    // Cuántos se pidieron, para marcar cuál está puesto
    var minutosPuestos by mutableStateOf<Int?>(null)
        private set
    // Id de la canción que sonaba al elegir "Fin de la canción" (null = no aplica)
    var alTerminarCancion by mutableStateOf<Long?>(null)
        private set
    // El reproductor: la siguiente entra sin crossfade mientras esté puesto (y con él al quitarlo)
    var alCambiarFinal: (() -> Unit)? = null
    // La pone el servicio. No es la de la pantalla: con el teléfono bloqueado la pantalla suelta su control y no pausaba nada
    var pausarMusica: (() -> Unit)? = null
    private var trabajo: Job? = null
    private val alcance = CoroutineScope(Dispatchers.Main)

    private fun marcar(id: Long?) {
        if (id == alTerminarCancion) return
        alTerminarCancion = id
        alCambiarFinal?.invoke()
    }

    fun programar(minutos: Int, pausar: () -> Unit) {
        cancelar()
        finEnMs = System.currentTimeMillis() + minutos * 60_000L
        minutosPuestos = minutos
        trabajo = alcance.launch {
            delay(minutos * 60_000L)
            pausar()
            finEnMs = null
            minutosPuestos = null
        }
    }

    fun alFinal(idActual: Long?) {
        trabajo?.cancel()
        finEnMs = null
        minutosPuestos = null
        marcar(idActual)
    }

    fun cancelar() = alFinal(null)

    fun descripcion(): String? {
        val fin = finEnMs
        return when {
            alTerminarCancion != null -> "Al terminar la canción"
            fin != null -> "Quedan unos ${((fin - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0) + 1} min"
            else -> null
        }
    }

    // Desde el servicio, cada vez que la sesión pasa a otra canción (`nueva` null = la fila se vació)
    fun alCambiarDeCancion(nueva: Long?, motivo: Int, remoto: Boolean) {
        when (alCambiarConTemporizador(alTerminarCancion, nueva, motivo, remoto)) {
            CambioConTemporizador.NADA -> {}
            CambioConTemporizador.PAUSAR -> { pausarMusica?.invoke(); cancelar() }
            CambioConTemporizador.SEGUIR_A_LA_NUEVA -> marcar(nueva)
        }
    }
}

internal enum class CambioConTemporizador { NADA, PAUSAR, SEGUIR_A_LA_NUEVA }

// En «Fin de la canción», al pasar a otra. Este teléfono para solo al terminar la marcada (ReproductorNepantla.avanzar), así que
// aquí llega si la persona escogió otra: entonces vale para esa. El otro teléfono no sabe del temporizador: si pasó solo, se pausa
internal fun alCambiarConTemporizador(marcada: Long?, nueva: Long?, motivo: Int, remoto: Boolean): CambioConTemporizador = when {
    marcada == null || nueva == marcada -> CambioConTemporizador.NADA
    motivo == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> CambioConTemporizador.PAUSAR
    remoto && motivo != Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> CambioConTemporizador.PAUSAR
    else -> CambioConTemporizador.SEGUIR_A_LA_NUEVA
}
