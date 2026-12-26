package com.project.nepantla.artistas.musicbrainz

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// Qué consultar de cada artista de la biblioteca
class TrabajoMB(val clave: String, val albumes: List<String>)

// SIN_RESPUESTA: la red está y se permite, pero MusicBrainz no contesta (DNS, certificado, tiempo agotado)
// OCUPADO: contestó, y pidió esperar (429/503). No tiene que ver con el Wi-Fi
enum class FaseCola { INACTIVA, EJECUTANDO, PAUSADA, ESPERANDO_RED, SIN_RESPUESTA, OCUPADO, TERMINADA }

class EstadoCola(
    val fase: FaseCola = FaseCola.INACTIVA,
    val actual: String? = null,        // artista que se está consultando
    val hechosEstaVez: Int = 0,        // consultas terminadas desde que se inició
    val totalEstaVez: Int = 0,         // consultas pendientes cuando se inició
    val motivo: String? = null         // con SIN_RESPUESTA: el error de la conexión, para saber qué falla
)

// Recorre los artistas pendientes de uno en uno. Iniciar, pausar y reanudar son seguros en
// cualquier momento. No repite lo resuelto (el almacén lo recuerda). El ritmo de solicitudes lo
// impone el cliente limitado (ClienteLimitado), que es único para toda la app, así que pausar,
// reanudar o perder la red no permite ráfagas.
//  · Sin conexión (o red no permitida): espera y vuelve a mirar; no gasta intentos ni guarda errores.
//  · El servicio pide esperar (429/503): espera lo que pida y reintenta el mismo artista.
//  · Error del servidor o respuesta inválida: se guarda como ERROR con espera creciente y sigue.
class ColaEnriquecimiento(
    private val resolutor: ResolutorMusicBrainz,
    private val almacen: AlmacenMusicBrainz,
    private val redPermitida: () -> Boolean,
    private val ahora: () -> Long = { System.currentTimeMillis() },
    private val esperar: suspend (Long) -> Unit = { delay(it) },
    private val esperaRedMs: Long = 15_000L
) {
    private val _estado = MutableStateFlow(EstadoCola())
    val estado: StateFlow<EstadoCola> = _estado
    private val pausada = MutableStateFlow(false)
    private var trabajo: Job? = null

    @Synchronized
    fun iniciar(alcance: CoroutineScope, trabajos: List<TrabajoMB>) {
        if (trabajo?.isActive == true) return
        val t0 = ahora()
        val pendientes = trabajos.filter { almacen.pendiente(it.clave, t0) }
        pausada.value = false
        if (pendientes.isEmpty()) { _estado.value = EstadoCola(FaseCola.TERMINADA); return }
        _estado.value = EstadoCola(FaseCola.EJECUTANDO, null, 0, pendientes.size)
        trabajo = alcance.launch { recorrer(pendientes) }
    }

    fun pausar() {
        if (trabajo?.isActive != true) return
        pausada.value = true
        _estado.value = EstadoCola(FaseCola.PAUSADA, _estado.value.actual, _estado.value.hechosEstaVez, _estado.value.totalEstaVez)
    }

    fun reanudar() {
        if (trabajo?.isActive != true) return
        pausada.value = false
    }

    @Synchronized
    fun detener() {
        trabajo?.cancel()
        trabajo = null
        pausada.value = false
        _estado.value = EstadoCola()
    }

    private fun fase(f: FaseCola, actual: String?, hechos: Int, total: Int, motivo: String? = null) {
        _estado.value = EstadoCola(f, actual, hechos, total, motivo)
    }

    private suspend fun recorrer(pendientes: List<TrabajoMB>) {
        val total = pendientes.size
        var hechos = 0
        try {
            for (t in pendientes) {
                if (!almacen.pendiente(t.clave, ahora())) { hechos++; continue }
                consultar(t, hechos, total)
                hechos++
            }
            fase(FaseCola.TERMINADA, null, hechos, total)
        } catch (e: CancellationException) {
            throw e
        }
    }

    private suspend fun consultar(t: TrabajoMB, hechos: Int, total: Int) {
        val previo = almacen[t.clave]
        // Al reintentar se sigue diciendo por qué se espera, hasta que algo salga bien: si no, el texto parpadea con cada intento
        var esperando = false
        while (true) {
            if (pausada.value) {
                fase(FaseCola.PAUSADA, t.clave, hechos, total)
                pausada.first { !it }
                esperando = false
            }
            if (!redPermitida()) {
                fase(FaseCola.ESPERANDO_RED, t.clave, hechos, total)
                esperando = true
                // Mirar si hay red no la gasta: se nota enseguida cuando vuelve
                esperar(minOf(esperaRedMs, 3_000L))
                continue
            }
            if (!esperando) fase(FaseCola.EJECUTANDO, t.clave, hechos, total)
            try {
                val e = resolutor.resolver(t.clave, t.albumes, ahora(), previo?.intentos ?: 0)
                almacen.guardar(e)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: SinConexionMB) {
                esperando = true
                // Con la red permitida no es «esperando Wi-Fi»: MusicBrainz no respondió. Se dice y se reintenta igual
                if (redPermitida()) fase(FaseCola.SIN_RESPUESTA, t.clave, hechos, total, e.message)
                else fase(FaseCola.ESPERANDO_RED, t.clave, hechos, total)
                esperar(esperaRedMs)
            } catch (e: LimiteMB) {
                esperando = true
                fase(FaseCola.OCUPADO, t.clave, hechos, total)
                esperar(e.esperaMs)
            } catch (e: Exception) {
                val intentos = (previo?.intentos ?: 0) + 1
                val t1 = ahora()
                almacen.guardar(
                    EntradaMB(t.clave, EstadoMB.ERROR, intentos = intentos, consultadoMs = t1, proximoIntentoMs = t1 + esperaTrasError(intentos))
                )
                return
            }
        }
    }

    companion object {
        // 1 h, 6 h, 24 h y a partir de ahí cada 24 h
        fun esperaTrasError(intentos: Int): Long = when (intentos) {
            1 -> 1L; 2 -> 6L; else -> 24L
        } * 60 * 60 * 1000
    }
}
