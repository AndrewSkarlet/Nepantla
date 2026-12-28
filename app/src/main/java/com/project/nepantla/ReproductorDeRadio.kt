package com.project.nepantla

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

// La radio como la ven la notificación, la pantalla de bloqueo y los audífonos: la lista de estaciones en vivo. Va en su propia
// sesión, así que la cola de la música no se entera. Pausar es dejar de recibir, y seguir es volver a lo que suene entonces
@OptIn(UnstableApi::class)
class ReproductorDeRadio : SimpleBasePlayer(Looper.getMainLooper()) {
    fun actualizar() = invalidateState()

    // Con la que suena aunque se acabe de quitar de la lista
    private fun estaciones(ahora: RadioAhora): List<Estacion> =
        ahora.estacion?.let { e -> enElDial(Radio.estaciones, null).takeIf { l -> l.any { it.id == e.id } } ?: listOf(e) }.orEmpty()

    override fun getState(): State {
        val ahora = RadioNucleo.ahora.value
        val lista = estaciones(ahora)
        return State.Builder()
            .setAvailableCommands(COMANDOS)
            .setPlaylist(lista.map { e ->
                val suya = e.id == ahora.estacion?.id
                val datos = MediaMetadata.Builder().setTitle(ahora.sonando?.takeIf { suya } ?: e.nombre)
                    .setArtist(if (suya && ahora.sonando != null) e.nombre else e.detalle).setStation(e.nombre)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION).build()
                MediaItemData.Builder(e.id)
                    .setMediaItem(MediaItem.Builder().setMediaId(e.id).setMediaMetadata(datos).build())
                    .setLiveConfiguration(MediaItem.LiveConfiguration.UNSET)
                    .setIsDynamic(true)
                    .build()
            })
            .setCurrentMediaItemIndex(if (lista.isEmpty()) C.INDEX_UNSET else lista.indexOfFirst { it.id == ahora.estacion?.id }.coerceAtLeast(0))
            .setPlayWhenReady(ahora.estado.activa, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(when {
                lista.isEmpty() -> Player.STATE_IDLE
                ahora.estado == EstadoRadio.CONECTANDO -> Player.STATE_BUFFERING
                ahora.estado == EstadoRadio.EN_VIVO || ahora.enPausa -> Player.STATE_READY
                else -> Player.STATE_IDLE
            })
            // Después de la última, la primera
            .setRepeatMode(Player.REPEAT_MODE_ALL)
            .setContentPositionMs(0L)
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (!playWhenReady) RadioNucleo.pausar()
        else RadioNucleo.ahora.value.let { a -> if (!a.estado.activa) a.estacion?.let(RadioNucleo::escuchar) }
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleStop(): ListenableFuture<*> {
        RadioNucleo.detener()
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val ahora = RadioNucleo.ahora.value
        estaciones(ahora).getOrNull(mediaItemIndex)?.takeIf { it.id != ahora.estacion?.id }?.let(RadioNucleo::escuchar)
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()

    private companion object {
        val COMANDOS: Player.Commands = Player.Commands.Builder().addAll(
            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP, Player.COMMAND_RELEASE,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_METADATA
        ).build()
    }
}
