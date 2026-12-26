package com.project.nepantla.artistas.fichas

import com.project.nepantla.artistas.musicbrainz.LimiteMB
import com.project.nepantla.artistas.musicbrainz.SinConexionMB
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class AvisoDescarga { SIN_RED, SIN_RESPUESTA, OCUPADO }

class EstadoFichas(
    val activa: Boolean = false, val hechos: Int = 0, val total: Int = 0, val conError: Int = 0,
    val aviso: AvisoDescarga? = null   // por qué está esperando. Solo se quita cuando algo vuelve a salir bien
)

// Baja muchas fichas, unas pocas a la vez. No es para mandar más solicitudes a un servicio (eso lo cuida LimitadorRitmo, de una en una):
// es para que mientras MusicBrainz obliga a esperar su segundo, Wikipedia vaya contestando lo de otro artista
class DescargaFichas(
    private val redPermitida: () -> Boolean,
    private val esperar: suspend (Long) -> Unit = { delay(it) },
    private val aLaVez: Int = 3,
    private val alCambiar: (EstadoFichas) -> Unit
) {
    private var siguiente = 0
    private var hechos = 0
    private var errores = 0
    private var aviso: AvisoDescarga? = null

    suspend fun correr(trabajos: List<suspend () -> Unit>) {
        fun avisar() = alCambiar(EstadoFichas(true, hechos, trabajos.size, errores, aviso))
        fun esperando(por: AvisoDescarga) = synchronized(this) { if (aviso != por) { aviso = por; avisar() } }
        fun terminado(bien: Boolean) = synchronized(this) {
            hechos++
            if (bien) aviso = null else errores++
            avisar()
        }
        synchronized(this) { avisar() }
        coroutineScope {
            repeat(aLaVez) {
                launch {
                    while (true) {
                        val i = synchronized(this@DescargaFichas) { siguiente++ }
                        hacer(trabajos.getOrNull(i) ?: break, ::esperando, ::terminado)
                    }
                }
            }
        }
        alCambiar(EstadoFichas(false, hechos, trabajos.size, errores))
    }

    private suspend fun hacer(trabajo: suspend () -> Unit, esperando: (AvisoDescarga) -> Unit, terminado: (Boolean) -> Unit) {
        var sinRespuesta = 0
        while (true) {
            // Mirar si hay Wi-Fi no gasta red: se nota enseguida cuando vuelve
            while (!redPermitida()) { esperando(AvisoDescarga.SIN_RED); esperar(3_000) }
            try {
                trabajo()
                return terminado(true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: SinConexionMB) {
                // El Wi-Fi se fue a la mitad: no cuenta como intento
                if (!redPermitida()) continue
                // Con red y sin respuesta tres veces, este se deja y se sigue con el próximo
                if (++sinRespuesta >= 3) return terminado(false)
                esperando(AvisoDescarga.SIN_RESPUESTA)
                esperar(15_000)
            } catch (e: LimiteMB) {
                esperando(AvisoDescarga.OCUPADO)
                esperar(e.esperaMs)
            } catch (_: Exception) {
                return terminado(false)
            }
        }
    }
}
