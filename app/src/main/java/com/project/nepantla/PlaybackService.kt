package com.project.nepantla

import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

// El "corazón" de Nepantla: el reproductor vive aquí, no en la pantalla.
// Así la música sigue aunque cierres la app, y Android muestra
// los controles en la notificación y en la pantalla de bloqueo.
//
// Motores: Nepantla Core (predeterminado) o ExoPlayer. Solo existe UN reproductor
// a la vez: al cambiar, el viejo se detiene y se libera antes de que suene el nuevo.
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var oyente: OyenteReproduccion? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        AjustesAudio.iniciar(this)
        MotorNepantla.iniciar(this)
        DiagnosticoReproduccion.iniciar(this)
        val player = crearReproductor()
        mediaSession = MediaSession.Builder(this, player)
            // Portadas de la notificación: nepantla://portada/<id> se lee de la caché
            // de portadas de la app (sin decodificar dos veces); lo demás, como siempre.
            // CacheBitmapLoader evita repetir la carga de la misma portada.
            .setBitmapLoader(CacheBitmapLoader(CargadorPortadas(this, DataSourceBitmapLoader.Builder(this).setMaximumOutputDimension(CargadorPortadas.TAMANO).build())))
            .build()
        conectarDiagnostico(player)
        AjustesAudio.alCambiarMotor = { cambiarMotor() }
    }

    private fun crearReproductor(): Player =
        if (AjustesAudio.motorEfectivo == MotorReproduccion.NEPANTLA) ReproductorNepantla(this) else crearExo()

    private fun conectarDiagnostico(player: Player) {
        oyente?.let { viejo -> DiagnosticoReproduccion.reproductor?.removeListener(viejo) }
        val nuevo = OyenteReproduccion(player)
        player.addListener(nuevo)
        oyente = nuevo
        DiagnosticoReproduccion.reproductor = player
    }

    // Cambia el motor en vivo conservando la cola, la canción, la posición y el estado
    private fun cambiarMotor() {
        val sesion = mediaSession ?: return
        val viejo = sesion.player
        val quiereNepantla = AjustesAudio.motorEfectivo == MotorReproduccion.NEPANTLA
        if (quiereNepantla == (viejo is ReproductorNepantla)) return
        val items = (0 until viejo.mediaItemCount).map { viejo.getMediaItemAt(it) }
        val indice = viejo.currentMediaItemIndex
        val posicion = viejo.currentPosition
        val sonando = viejo.playWhenReady
        val repeticion = viejo.repeatMode
        val aleatorio = viejo.shuffleModeEnabled
        // Primero se calla el viejo: nunca suenan dos motores a la vez
        viejo.stop()
        oyente?.let { viejo.removeListener(it) }
        val nuevo = crearReproductor()
        sesion.player = nuevo
        viejo.release()
        conectarDiagnostico(nuevo)
        DiagnosticoReproduccion.registrar("MOTOR", NivelDiag.INFO, "CAMBIO_DE_MOTOR",
            "Cambio de motor a ${if (quiereNepantla) "Nepantla Core" else "ExoPlayer"}")
        nuevo.repeatMode = repeticion
        nuevo.shuffleModeEnabled = aleatorio
        if (items.isNotEmpty()) {
            nuevo.setMediaItems(items, indice.coerceAtLeast(0), posicion.coerceAtLeast(0))
            nuevo.playWhenReady = sonando
            nuevo.prepare()
        }
    }

    @OptIn(UnstableApi::class)
    private fun crearExo(): Player {
        DiagnosticoReproduccion.reiniciarDatosExo()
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
            // Solo guarda lo que ExoPlayer informa (barato) y lo pasa a la grabación si hay una
            .also { it.addAnalyticsListener(OyenteExo()) }
    }

    // Las pantallas (y los controles del sistema) se conectan aquí
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        AjustesAudio.alCambiarMotor = null
        DiagnosticoReproduccion.reproductor = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
