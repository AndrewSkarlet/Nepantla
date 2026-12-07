package com.project.nepantla

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

// El "corazón" de Nepantla: el reproductor vive aquí, no en la pantalla.
// Así la música sigue aunque cierres la app, y Android muestra
// los controles en la notificación y en la pantalla de bloqueo.
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        AjustesAudio.iniciar(this)
        MotorNepantla.iniciar(this)
        val player = if (AjustesAudio.motorNepantla && MotorNepantla.disponible) ReproductorNepantla(this) else crearExo()
        mediaSession = MediaSession.Builder(this, player).build()
        AjustesAudio.alCambiarMotor = { cambiarMotor() }
    }

    // Cambia el motor en vivo conservando la cola, la canción, la posición y el estado
    private fun cambiarMotor() {
        val sesion = mediaSession ?: return
        val viejo = sesion.player
        val quiereNepantla = AjustesAudio.motorNepantla && MotorNepantla.disponible
        if (quiereNepantla == (viejo is ReproductorNepantla)) return
        val items = (0 until viejo.mediaItemCount).map { viejo.getMediaItemAt(it) }
        val indice = viejo.currentMediaItemIndex
        val posicion = viejo.currentPosition
        val sonando = viejo.playWhenReady
        val repeticion = viejo.repeatMode
        val aleatorio = viejo.shuffleModeEnabled
        viejo.stop()
        val nuevo: Player = if (quiereNepantla) ReproductorNepantla(this) else crearExo()
        sesion.player = nuevo
        viejo.release()
        nuevo.repeatMode = repeticion
        nuevo.shuffleModeEnabled = aleatorio
        if (items.isNotEmpty()) {
            nuevo.setMediaItems(items, indice.coerceAtLeast(0), posicion.coerceAtLeast(0))
            nuevo.playWhenReady = sonando
            nuevo.prepare()
        }
    }

    private fun crearExo(): Player {
        return ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true // Pausa si entra una llamada u otra app reproduce
            )
            .setHandleAudioBecomingNoisy(true) // Pausa al desconectar los audífonos
            .build()
    }

    // Las pantallas (y los controles del sistema) se conectan aquí
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        AjustesAudio.alCambiarMotor = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
