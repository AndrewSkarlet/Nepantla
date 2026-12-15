package com.project.nepantla

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

// El "corazón" de Nepantla: el reproductor vive aquí, no en la pantalla.
// Así la música sigue aunque cierres la app, y Android muestra
// los controles en la notificación y en la pantalla de bloqueo.
//
// Motor: Nepantla Core, el único (0.13.0). Sin la librería nativa el reproductor sigue siendo un
// Player válido, en pausa, y la app avisa «motor no disponible».
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var oyente: OyenteReproduccion? = null
    private var cargadorPortadas: CargadorPortadas? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        // Bloque 7, punto 3: en depuración, el modo estricto avisa (logcat) de disco o red en
        // el hilo principal
        if (BuildConfig.DEBUG) {
            android.os.StrictMode.setThreadPolicy(android.os.StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
        }
        AjustesAudio.iniciar(this)
        MotorNepantla.iniciar(this)
        Sonoridad.iniciar(this) // base de datos del análisis de ReplayGain
        MemoriaAdaptativo.iniciar(this) // preamp adaptativo del EQ recordado por canción
        PrivacidadDispositivos.iniciar(this) // nombres Bluetooth que se quitan al exportar
        DiagnosticoReproduccion.iniciar(this)
        val player = crearReproductor()
        mediaSession = MediaSession.Builder(this, player)
            // Portadas de la notificación: nepantla://portada/<id> se lee de la caché
            // de portadas de la app (sin decodificar dos veces); lo demás, con BitmapFactory.
            // CacheBitmapLoader evita repetir la carga de la misma portada.
            .setBitmapLoader(CacheBitmapLoader(CargadorPortadas(this).also { cargadorPortadas = it }))
            // Tocar la notificación (o el acceso desde la pantalla de bloqueo) abre la app
            // con el reproductor principal. Los botones de la notificación NO usan esto:
            // Media3 los manda directo al servicio, sin abrir la app.
            .setSessionActivity(intentAbrirReproductor())
            .build()
        conectarDiagnostico(player)
        player.addListener(Historial.oyente(this, player))
    }

    private fun intentAbrirReproductor(): android.app.PendingIntent {
        val intent = android.content.Intent(this, MainActivity::class.java)
            .setAction(MainActivity.ACCION_ABRIR_REPRODUCTOR)
            // Si la app ya está abierta, se reutiliza (onNewIntent) en vez de crear otra
            .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return android.app.PendingIntent.getActivity(
            this, 0, intent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun crearReproductor(): Player = ReproductorNepantla(this)

    private fun conectarDiagnostico(player: Player) {
        oyente?.let { viejo -> DiagnosticoReproduccion.reproductor?.removeListener(viejo) }
        val nuevo = OyenteReproduccion(player)
        player.addListener(nuevo)
        oyente = nuevo
        DiagnosticoReproduccion.reproductor = player
    }

    // Las pantallas (y los controles del sistema) se conectan aquí
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        DiagnosticoReproduccion.reproductor = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        cargadorPortadas?.liberar()
        cargadorPortadas = null
        super.onDestroy()
    }
}
