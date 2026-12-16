package com.project.nepantla.artistas.musicbrainz

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// MusicBrainz permite como máximo una solicitud por segundo. Este limitador es ÚNICO para toda
// la app y serializa las llamadas: entre el inicio de una y el de la siguiente pasa siempre al
// menos `intervaloMs` (por defecto 1,1 s), aunque haya pausas, reanudaciones o pérdidas de red,
// porque guarda cuándo fue la última solicitud, no cuántas hay en cola.
class LimitadorRitmo(
    private val intervaloMs: Long = INTERVALO_MS,
    private val reloj: () -> Long = { System.nanoTime() / 1_000_000L },
    private val espera: suspend (Long) -> Unit = { delay(it) }
) {
    private val candado = Mutex()
    private var ultimo: Long? = null

    suspend fun <T> conRitmo(bloque: suspend () -> T): T = candado.withLock {
        ultimo?.let { u ->
            val falta = intervaloMs - (reloj() - u)
            if (falta > 0) espera(falta)
        }
        ultimo = reloj()
        try {
            bloque()
        } finally {
            // También cuenta desde que terminó: una respuesta lenta no permite ráfagas
            ultimo = reloj()
        }
    }

    companion object { const val INTERVALO_MS = 1_100L }
}

// Toda solicitud al servicio pasa por el limitador, incluidas las de desempate del resolutor
class ClienteLimitado(private val interno: ClienteMusicBrainz, private val limitador: LimitadorRitmo) : ClienteMusicBrainz {
    override suspend fun buscarArtista(nombreNormalizado: String) =
        limitador.conRitmo { interno.buscarArtista(nombreNormalizado) }

    override suspend fun artistasConAlbum(nombreNormalizado: String, album: String) =
        limitador.conRitmo { interno.artistasConAlbum(nombreNormalizado, album) }
}
