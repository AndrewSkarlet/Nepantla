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
        PrivacidadDispositivos.iniciar(this) // nombres Bluetooth que se quitan al exportar
        DiagnosticoReproduccion.iniciar(this)
        val player = crearReproductor()
        mediaSession = MediaSession.Builder(this, player)
            // Portadas de la notificación: nepantla://portada/<id> se lee de la caché
            // de portadas de la app (sin decodificar dos veces); lo demás, como siempre.
            // CacheBitmapLoader evita repetir la carga de la misma portada.
            .setBitmapLoader(CacheBitmapLoader(CargadorPortadas(this, DataSourceBitmapLoader.Builder(this).setMaximumOutputDimension(CargadorPortadas.TAMANO).build()).also { cargadorPortadas = it }))
            // Tocar la notificación (o el acceso desde la pantalla de bloqueo) abre la app
            // con el reproductor principal. Los botones de la notificación NO usan esto:
            // Media3 los manda directo al servicio, sin abrir la app.
            .setSessionActivity(intentAbrirReproductor())
            .build()
        conectarDiagnostico(player)
        if (RESPALDO_EXOPLAYER && AjustesAudio.motor == MotorReproduccion.NEPANTLA && !MotorNepantla.disponible) {
            // Se eligió Nepantla Core pero el motor nativo no cargó: suena ExoPlayer
            DiagnosticoReproduccion.registrar("MOTOR", NivelDiag.ADVERTENCIA, "CAMBIO_MOTOR_AUTOMATICO",
                "Nepantla Core no está disponible; se usa ExoPlayer", OrigenDiag.AUTOMATICO, motor = MotoresDiag.EXOPLAYER)
        }
        AjustesAudio.alCambiarMotor = { cambiarMotor() }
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
        // Solo se llega aquí desde Ajustes: lo pidió el usuario
        DiagnosticoReproduccion.registrar("MOTOR", NivelDiag.INFO, "CAMBIO_MOTOR_USUARIO",
            "Cambio de motor a ${if (quiereNepantla) "Nepantla Core" else "ExoPlayer"}", OrigenDiag.USUARIO,
            motor = if (quiereNepantla) MotoresDiag.NEPANTLA else MotoresDiag.EXOPLAYER)
        // El cambio de cola que sigue lo hace la app, no es una elección de pista
        DiagnosticoReproduccion.marcarTransicionInterna("CAMBIO_DE_MOTOR", "COLA_TRANSFERIDA", OrigenDiag.APLICACION)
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
            .also {
                it.addAnalyticsListener(OyenteExo())
                it.addListener(RecuperacionExo(it))
            }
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
        cargadorPortadas?.liberar()
        cargadorPortadas = null
        super.onDestroy()
    }
}

// ---------- Errores de pista con ExoPlayer: mismas reglas que con Nepantla Core ----------
// ExoPlayer se detiene ante un error; aquí se decide como con el motor propio:
// saltar sin reintentar (códec, dañado, decodificador), un reintento si es de lectura
// y reabrir (preparar otra vez) si es de la salida. La cola solo termina si todas las
// que quedan fallaron.
private class RecuperacionExo(private val player: ExoPlayer) : Player.Listener {
    private val fallidas = mutableSetOf<Int>()
    private val intentos = mutableMapOf<Int, Int>()
    private var reaperturasSalida = 0

    override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
        // Una pista que terminó bien reinicia la cuenta de la vuelta
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) { fallidas.clear(); intentos.clear(); reaperturasSalida = 0 }
    }

    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
        val i = player.currentMediaItemIndex
        val causa = CausasError.deExoPlayer(error.errorCode)
        val previos = if (causa == CausasError.ERROR_SALIDA_AUDIO) reaperturasSalida else intentos[i] ?: 0
        val datos = org.json.JSONObject().put("causa", causa).put("intentos_previos", previos).put("codigo_exoplayer", error.errorCodeName)
        val d = DiagnosticoReproduccion
        when (PoliticaErrores.decidir(causa, previos)) {
            AccionRecuperacion.REINTENTO -> {
                intentos[i] = previos + 1
                d.registrar("RECUPERACION", NivelDiag.ADVERTENCIA, "REINTENTO", "Se reintenta la pista", OrigenDiag.AUTOMATICO, datos, motor = MotoresDiag.EXOPLAYER)
                player.prepare()
            }
            AccionRecuperacion.REABRIR_SALIDA -> {
                if (reaperturasSalida >= 2) {
                    d.registrar("RECUPERACION", NivelDiag.ERROR, "ERROR_FATAL_MOTOR", "La salida de ExoPlayer falló varias veces; se detiene", OrigenDiag.AUTOMATICO, datos, motor = MotoresDiag.EXOPLAYER)
                    return
                }
                reaperturasSalida++
                d.registrar("RECUPERACION", NivelDiag.ADVERTENCIA, "REAPERTURA_SALIDA", "Error de la salida de audio: se prepara otra vez", OrigenDiag.AUTOMATICO, datos, motor = MotoresDiag.EXOPLAYER)
                player.prepare()
            }
            AccionRecuperacion.SALTO_DE_PISTA -> {
                fallidas += i
                d.registrar("RECUPERACION", NivelDiag.ADVERTENCIA, "SALTO_AUTOMATICO_POR_ERROR", "Se salta la pista ($causa)", OrigenDiag.AUTOMATICO, datos, motor = MotoresDiag.EXOPLAYER)
                val t = player.currentTimeline
                val siguiente = PoliticaErrores.siguienteSinFallar(i, player.mediaItemCount, fallidas) { x ->
                    t.getNextWindowIndex(x, player.repeatMode.let { if (it == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_ALL else it }, player.shuffleModeEnabled)
                        .takeIf { it != C.INDEX_UNSET }
                }
                if (siguiente == null) {
                    d.registrar("RECUPERACION", NivelDiag.ERROR, "COLA_DETENIDA", "Ninguna de las pistas que quedan se pudo reproducir",
                        OrigenDiag.AUTOMATICO, org.json.JSONObject().put("pistas_fallidas", fallidas.size), motor = MotoresDiag.EXOPLAYER)
                    return
                }
                d.registrar("RECUPERACION", NivelDiag.INFO, "CONTINUACION_COLA", "La cola sigue con la pista ${siguiente + 1}", OrigenDiag.AUTOMATICO, motor = MotoresDiag.EXOPLAYER)
                d.marcarTransicionInterna("SALTO_POR_ERROR", "SALTO_AUTOMATICO_POR_ERROR")
                player.seekToDefaultPosition(siguiente)
                player.prepare()
            }
        }
    }
}
