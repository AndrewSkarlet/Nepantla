package com.project.nepantla.red

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.project.nepantla.ModoRepeticion
import com.project.nepantla.ReproductorConFila
import com.project.nepantla.comandosDelReproductor

// ---------- El reproductor de otro teléfono, visto desde este ----------
//
// Es un Player de Media3 como cualquiera, pero no suena: cada orden viaja al anfitrión y lo que muestra es lo que el
// anfitrión contesta. Mientras una orden va y viene, SimpleBasePlayer ya enseña cómo va a quedar.

// Lo que se muestra: el estado y su fila, con cada canción ya buscada en esta biblioteca. `fichas`: las del anfitrión
class VistaControl(val foto: FotoControl, val items: List<MediaItem>)

// Las órdenes con las que este teléfono puede dejar sonando otra canción en el anfitrión
internal fun cambiaDeCancion(o: Orden): Boolean = when (o) {
    is Orden.Poner, is Orden.Ir, is Orden.Quitar, Orden.Siguiente, Orden.Anterior, Orden.Parar -> true
    else -> false
}

@OptIn(UnstableApi::class)
class ReproductorRemoto(
    // Manda la orden y llama a `alTerminar` en el hilo principal, con la vista nueva ya puesta. false = no se hizo
    private val mandar: (Orden, alTerminar: (Boolean) -> Unit) -> Unit
) : SimpleBasePlayer(Looper.getMainLooper()), ReproductorConFila {
    private var vista: VistaControl? = null
    private var datosFila: List<MediaItemData> = emptyList()
    // Se cortó y puede volver: se queda quieto, cargando
    private var sinConexion = false
    private val enPrincipal = Handler(Looper.getMainLooper())

    private val estado: EstadoControl get() = vista?.foto?.estado ?: EstadoControl()

    fun poner(v: VistaControl) {
        if (v.items !== vista?.items) datosFila = datosDe(v)
        vista = v
        sinConexion = false
        candadoPedido = null
        invalidateState()
    }

    fun seCorto() { sinConexion = true; invalidateState() }

    // La identidad de cada fila: la canción y cuántas veces va. Así, mover una no parece cambiarlas todas
    private fun datosDe(v: VistaControl): List<MediaItemData> {
        val veces = HashMap<String, Int>()
        return v.items.mapIndexed { i, item ->
            val ms = v.foto.fila[i].duracionMs
            MediaItemData.Builder(item.mediaId + "#" + veces.merge(item.mediaId, 1, Int::plus)).setMediaItem(item)
                .setDurationUs(if (ms > 0) ms * 1000 else C.TIME_UNSET).setIsSeekable(true).build()
        }
    }

    override fun getState(): State {
        val e = estado
        val alMs = vista?.foto?.alMs ?: 0
        val carga = when {
            datosFila.isEmpty() -> Player.STATE_IDLE
            sinConexion -> Player.STATE_BUFFERING
            else -> when (e.carga) { Carga.NADA -> Player.STATE_IDLE; Carga.CARGANDO -> Player.STATE_BUFFERING; Carga.LISTO -> Player.STATE_READY; Carga.FIN -> Player.STATE_ENDED }
        }
        val avanza = e.sonando && carga == Player.STATE_READY
        val pasado = if (avanza) ((SystemClock.elapsedRealtime() - alMs).coerceAtLeast(0) * e.velocidad).toLong() else 0
        val ms = (e.posicionMs + pasado).let { if (e.duracionMs > 0) it.coerceAtMost(e.duracionMs) else it }
        return State.Builder()
            .setAvailableCommands(
                Player.Commands.Builder().addAll(*comandosDelReproductor(bitPerfect = true)) // Sin velocidad: es la del anfitrión
                    .addAll(Player.COMMAND_GET_DEVICE_VOLUME, Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS).build()
            )
            .setPlaylist(datosFila)
            .setCurrentMediaItemIndex(if (datosFila.isEmpty()) C.INDEX_UNSET else e.indice.coerceIn(0, datosFila.lastIndex))
            .setPlayWhenReady(e.sonando, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
            .setPlaybackState(carga)
            .setRepeatMode(modo.media3)
            .setShuffleModeEnabled(e.mixta)
            .setPlaybackParameters(PlaybackParameters(e.velocidad))
            .setContentPositionMs(if (avanza) PositionSupplier.getExtrapolating(ms, e.velocidad) else PositionSupplier.getConstant(ms))
            // Remoto: las teclas de volumen de este teléfono mueven el del anfitrión
            .setDeviceInfo(DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMaxVolume(e.volumenMaximo).build())
            .setDeviceVolume(e.volumen)
            .build()
    }

    // ----- Las órdenes -----

    // Cuántas órdenes que cambian de canción siguen en camino. Se avisa del cambio dos veces: al pedirlo, como va a quedar, y al contestar el
    // anfitrión. Por eso se descuenta después de que Media3 avisó de lo segundo, y no al llegar la respuesta
    private var cambiosEnCamino = 0
    val cambioPedidoAqui: Boolean get() = cambiosEnCamino > 0

    private fun pedir(o: Orden): ListenableFuture<*> {
        val f = SettableFuture.create<Boolean>()
        val cambia = cambiaDeCancion(o)
        if (cambia) cambiosEnCamino++
        mandar(o) {
            f.set(it)
            if (cambia) enPrincipal.post { cambiosEnCamino-- }
        }
        return f
    }

    // La ficha de cada una: la del anfitrión si está en su fila (con su id), o lo que dice de sí misma
    private fun fichas(l: List<MediaItem>): List<Ficha> {
        val v = vista
        val deLaFila = if (v == null) emptyMap() else v.items.indices.associate { v.items[it].mediaId to v.foto.fila[it] }
        return l.take(MAXIMO_FILA).map { i ->
            deLaFila[i.mediaId] ?: i.mediaMetadata.let { m ->
                Ficha(null, limpiarTexto(m.title?.toString()), limpiarTexto(m.artist?.toString()), limpiarTexto(m.albumTitle?.toString()), m.albumArtist?.let { limpiarTexto(it.toString()) }, m.durationMs ?: 0, aqui = i.mediaId)
            }
        }
    }

    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture() // Lo hace el anfitrión al tocar
    override fun handleSetPlayWhenReady(playWhenReady: Boolean) = pedir(if (playWhenReady) Orden.Tocar else Orden.Pausar)

    override fun handleSetMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> =
        if (mediaItems.isEmpty()) pedir(Orden.Parar)
        else pedir(Orden.Poner(fichas(mediaItems), startIndex.coerceIn(0, mediaItems.lastIndex), if (startPositionMs == C.TIME_UNSET) 0 else startPositionMs))
    override fun handleAddMediaItems(index: Int, mediaItems: MutableList<MediaItem>) = pedir(Orden.Agregar(fichas(mediaItems), index, estado.version))
    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int) = pedir(Orden.Mover(fromIndex, toIndex, newIndex, estado.version))
    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int) =
        pedir(if (fromIndex == 0 && toIndex >= datosFila.size) Orden.Parar else Orden.Quitar(fromIndex, toIndex, estado.version))

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> = when {
        seekCommand == Player.COMMAND_SEEK_TO_NEXT || seekCommand == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> pedir(Orden.Siguiente)
        seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> pedir(Orden.Anterior)
        mediaItemIndex == C.INDEX_UNSET -> Futures.immediateVoidFuture()
        else -> pedir(Orden.Ir(mediaItemIndex, if (positionMs == C.TIME_UNSET) 0 else positionMs, estado.version))
    }

    override fun handleStop() = pedir(Orden.Pausar)
    override fun handleSetRepeatMode(repeatMode: Int) = pedir(Orden.Modo(ModoRepeticion.deMedia3(repeatMode, modo).name.lowercase()))
    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean) = pedir(Orden.Mixta(shuffleModeEnabled))
    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int) = pedir(Orden.Volumen(deviceVolume.coerceIn(0, estado.volumenMaximo)))
    override fun handleIncreaseDeviceVolume(flags: Int) = handleSetDeviceVolume(deviceVolume + 1, flags)
    override fun handleDecreaseDeviceVolume(flags: Int) = handleSetDeviceVolume(deviceVolume - 1, flags)
    override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()

    // ----- Lo que Media3 no conoce -----

    private var candadoPedido: Boolean? = null
    override val modo: ModoRepeticion get() = modoDe(estado.modo) ?: ModoRepeticion.HASTA_EL_FINAL
    override val infinita: Boolean get() = estado.infinita
    // La pantalla lo mira justo después de tocarlo, antes de que el anfitrión conteste
    override val bloqueadas: Int get() = when (candadoPedido) {
        true -> (datosFila.size - 1 - estado.indice).coerceAtLeast(0)
        false -> 0
        null -> estado.bloqueadas
    }
    override fun fijarModo(nuevo: ModoRepeticion) { pedir(Orden.Modo(nuevo.name.lowercase())) }
    override fun fijarVolumen(nivel: Int) = setDeviceVolume(nivel, 0)
    override fun fijarInfinita(si: Boolean) { pedir(Orden.Infinita(si)) }
    override fun alternarCandado() {
        val si = bloqueadas == 0
        candadoPedido = si
        pedir(Orden.Candado(si))
    }
}
