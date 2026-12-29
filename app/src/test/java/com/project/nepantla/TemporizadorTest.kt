package com.project.nepantla

import androidx.media3.common.Player
import com.project.nepantla.red.Orden
import com.project.nepantla.red.cambiaDeCancion
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TemporizadorTest {
    private var pausas = 0

    @After
    fun limpiar() {
        Temporizador.cancelar()
        Temporizador.pausarMusica = null
    }

    private fun ponerEn(id: Long) {
        Temporizador.pausarMusica = { pausas++ }
        Temporizador.alFinal(id)
    }

    // Lo cumplía la pantalla, que con el teléfono bloqueado ya no recibe los cambios de canción: la música no paraba nunca
    @Test
    fun alPasarSolaALaSiguienteSePausaSinLaPantalla() {
        ponerEn(7)
        Temporizador.alCambiarDeCancion(8, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, remoto = false)
        assertEquals(1, pausas)
        assertNull(Temporizador.alTerminarCancion)
    }

    // Escoger otra canción la pausaba en cuanto empezaba
    @Test
    fun siLaPersonaEscogeOtraValeParaEsa() {
        ponerEn(7)
        Temporizador.alCambiarDeCancion(8, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK, remoto = false)
        Temporizador.alCambiarDeCancion(9, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED, remoto = false)
        assertEquals(0, pausas)
        assertEquals(9L, Temporizador.alTerminarCancion)
        // Fila vacía: ya no hay nada que terminar
        Temporizador.alCambiarDeCancion(null, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED, remoto = false)
        assertNull(Temporizador.alTerminarCancion)
    }

    // El otro teléfono pasa de canción por su cuenta, y Media3 no siempre lo ve como automático
    @Test
    fun controlandoOtroTelefonoTambienSePausa() {
        ponerEn(7)
        Temporizador.alCambiarDeCancion(8, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED, remoto = true)
        assertEquals(1, pausas)
    }

    // Pero si aquí se escogió otro álbum para el otro teléfono, vale para la canción nueva: antes la pausaba en cuanto empezaba
    @Test
    fun controlandoOtroTelefonoEscogerOtraLaSigue() {
        ponerEn(7)
        Temporizador.alCambiarDeCancion(8, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED, remoto = true, pedidoAqui = true)
        assertEquals(0, pausas)
        assertEquals(8L, Temporizador.alTerminarCancion)
        // Y al terminar esa, el otro pasa solo: ahora sí
        Temporizador.alCambiarDeCancion(9, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED, remoto = true)
        assertEquals(1, pausas)
    }

    @Test
    fun soloCuentanLasOrdenesQueCambianDeCancion() {
        assertEquals(listOf(true, true, true, false, false, false), listOf(
            Orden.Poner(emptyList(), 0, 0), Orden.Siguiente, Orden.Ir(3, 0, 1), Orden.Pausar, Orden.Volumen(4), Orden.Mover(0, 1, 2, 1)
        ).map(::cambiaDeCancion))
    }

    // El teléfono se durmió 20 minutos a la mitad, con la música en pausa: esos minutos también cuentan
    @Test
    fun losMinutosCuentanAunqueElTelefonoDuerma() = kotlinx.coroutines.runBlocking {
        var ahora = 1_000L
        var despierto = 0L
        esperarDeVerdad(30 * 60_000L, reloj = { ahora }) { ms ->
            despierto += ms
            ahora += ms
            if (despierto == 5 * 60_000L) ahora += 20 * 60_000L
        }
        assertEquals("acaba a los 30 minutos de reloj", 1_000L + 30 * 60_000L, ahora)
        assertEquals("despierto pasó solo 10", 10 * 60_000L, despierto)
    }

    @Test
    fun sinPonerloNoPasaNada() {
        Temporizador.pausarMusica = { pausas++ }
        Temporizador.alCambiarDeCancion(8, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, remoto = false)
        assertEquals(0, pausas)
    }

    @Test
    fun losMinutosSeLeenBien() {
        assertEquals(listOf("5 min", "1 h", "1 h 35 min", "3 h"), listOf(5, 60, 95, 180).map(::textoMinutos))
    }
}
