package com.project.nepantla

import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

// ---------- Sondeos que solo corren con la app a la vista ----------
//
// Algunas pantallas consultan algo cada cierto tiempo solo para MOSTRARLO (el volumen,
// la instantánea del diagnóstico, el reloj de la grabación). Antes seguían consultando
// con la app en segundo plano mientras su pantalla estuviera abierta.
//
// Ejecuta `paso` en cuanto el ciclo de vida llega a STARTED (app visible) y luego cada
// `cadaMs`. Al bajar de STARTED (segundo plano) el bucle se cancela; al volver, empieza
// otra vez con una consulta inmediata (el dato se refresca al instante).
// `alDejarDeVerse`: al pasar a segundo plano y al cerrar la pantalla, si se estaba viendo.
// No depende de Dispatchers.Main: corre en la corrutina de quien lo llame.
internal suspend fun sondearMientrasVisible(ciclo: Lifecycle, cadaMs: Long, alDejarDeVerse: () -> Unit = {}, paso: suspend () -> Unit) {
    ciclo.currentStateFlow
        .map { it.isAtLeast(Lifecycle.State.STARTED) }
        .distinctUntilChanged()
        .collectLatest { visible ->
            if (visible) {
                try {
                    while (true) {
                        paso()
                        delay(cadaMs)
                    }
                } finally {
                    alDejarDeVerse()
                }
            }
        }
}
