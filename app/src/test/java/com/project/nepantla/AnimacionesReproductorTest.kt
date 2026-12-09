package com.project.nepantla

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

// Bloque 0.11.0 B5: animaciones del reproductor ligadas a la reproducción.
// La insignia de calidad ya no tiene su propia animación infinita: gira con el reloj
// compartido (rememberTiempoActivo), que solo avanza mientras suena la música.

private class AplicadorSinNodos : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) {}
    override fun insertBottomUp(index: Int, instance: Unit) {}
    override fun remove(index: Int, count: Int) {}
    override fun move(from: Int, to: Int, count: Int) {}
    override fun onClear() {}
}

class AnimacionesReproductorTest {

    @Test
    fun la_insignia_da_una_vuelta_cada_24_segundos_como_antes() {
        assertEquals(0f, anguloInsignia(0f), 0.001f)
        assertEquals(90f, anguloInsignia(6f), 0.001f)
        assertEquals(180f, anguloInsignia(12f), 0.001f)
        // Tras vueltas completas sigue en 0..360 (sin saltos al cerrar la vuelta)
        assertEquals(0f, anguloInsignia(24f), 0.001f)
        assertEquals(90f, anguloInsignia(24f * 10 + 6f), 0.01f)
    }

    @Test
    fun el_reloj_compartido_solo_avanza_mientras_suena_la_musica() = runBlocking {
        val reloj = BroadcastFrameClock()
        val recomposer = Recomposer(coroutineContext + reloj)
        launch(reloj) { recomposer.runRecomposeAndApplyChanges() }
        val composicion = Composition(AplicadorSinNodos(), recomposer)

        var sonando by mutableStateOf(true)
        var tiempo: State<Float>? = null
        composicion.setContent { tiempo = rememberTiempoActivo(sonando) }

        var ahoraNs = 0L
        suspend fun cuadros(n: Int, cadaMs: Long) {
            repeat(n) {
                Snapshot.sendApplyNotifications()
                ahoraNs += cadaMs * 1_000_000
                reloj.sendFrame(ahoraNs)
                yield()
            }
        }

        // Sonando: 1 s de cuadros de 10 ms (los primeros solo arrancan el efecto y toman
        // la referencia: tolerancia de unos pocos cuadros)
        cuadros(101, 10L)
        val trasUnSegundo = tiempo!!.value
        assertEquals(1f, trasUnSegundo, 0.05f)

        // En pausa: el cuadro en el que se aplica la pausa aún puede contar (≤ 10 ms);
        // desde ahí, aunque lleguen cuadros (p. ej. por otra animación), no avanza
        sonando = false
        cuadros(1, 10L)
        val alPausar = tiempo!!.value
        assertEquals(trasUnSegundo, alPausar, 0.0101f)
        cuadros(120, 10L)
        assertEquals(alPausar, tiempo!!.value, 0.0001f)
        // Y sin otra animación activa no pide cuadros: no hay quién espere uno
        assertEquals(false, reloj.hasAwaiters)

        // Al reanudar sigue desde donde estaba (la insignia no salta)
        sonando = true
        cuadros(51, 10L)
        assertEquals(alPausar + 0.5f, tiempo!!.value, 0.05f)

        composicion.dispose()
        recomposer.cancel()
    }
}
