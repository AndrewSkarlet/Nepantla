package com.project.nepantla

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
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

        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true // Pausa si entra una llamada u otra app reproduce
            )
            .setHandleAudioBecomingNoisy(true) // Pausa al desconectar los audífonos
            .build()

        mediaSession = MediaSession.Builder(this, player).build()
    }

    // Las pantallas (y los controles del sistema) se conectan aquí
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
