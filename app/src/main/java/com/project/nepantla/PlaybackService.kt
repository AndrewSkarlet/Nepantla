package com.project.nepantla

import androidx.annotation.OptIn
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

// El "corazón" de Nepantla: el reproductor vive aquí, no en la pantalla.
// Así la música sigue aunque cierres la app, y Android muestra
// los controles en la notificación y en la pantalla de bloqueo.
//
// Motor: Nepantla Core, el único (0.13.0). Sin la librería nativa el reproductor sigue siendo un
// Player válido, en pausa, y la app avisa «motor no disponible».
//
// Cola guardada (0.14.0 #4): al arrancar se restaura la última cola, en pausa (AlmacenCola.kt), y
// desde ahí se guarda cuando cambia. Si llega un «play» con la cola vacía (por ejemplo, de unos
// audífonos Bluetooth antes de que termine la restauración), Media3 pide onPlaybackResumption.
//
// Botón de los audífonos con el proceso muerto (0.14.0 #4b): MediaButtonReceiver (manifiesto)
// arranca este servicio y le entrega la tecla. onCreate empieza la restauración y el «play» llega
// con la cola vacía, así que entra por onPlaybackResumption, que espera esa misma lectura.
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var oyente: OyenteReproduccion? = null
    private var cargadorPortadas: CargadorPortadas? = null
    private var reproductor: ReproductorNepantla? = null
    private var guardado: GuardadoCola? = null
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // Por dónde va el audiolibro
    private var apuntador: ApuntadorDeLibros? = null
    // La radio, con su propia notificación. Solo mientras está puesta
    private var sesionRadio: MediaSession? = null
    // La cola guardada, leída y comprobada en AlmacenCola.hilo (null = nada que restaurar)
    private val restauracion: SettableFuture<ColaRestaurada?> = SettableFuture.create()

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        // Bloque 7, punto 3: en depuración, el modo estricto avisa (logcat) de disco o red en
        // el hilo principal
        if (BuildConfig.DEBUG) {
            android.os.StrictMode.setThreadPolicy(android.os.StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
        }
        RegistroErrores.instalar(this)
        AjustesAudio.iniciar(this)
        PreferenciasVisuales.iniciar(this) // el tema también dice qué botones lleva la notificación
        MotorNepantla.iniciar(this)
        Sonoridad.iniciar(this) // base de datos del análisis de ReplayGain
        MemoriaAdaptativo.iniciar(this) // preamp adaptativo del EQ recordado por canción
        PrivacidadDispositivos.iniciar(this) // nombres Bluetooth que se quitan al exportar
        Depuracion.iniciar(this)
        DiagnosticoReproduccion.iniciar(this)
        val player = crearReproductor()
        reproductor = player
        mediaSession = MediaSession.Builder(this, player)
            // Portadas de la notificación: nepantla://portada/<id> se lee de la caché
            // de portadas de la app (sin decodificar dos veces); lo demás, con BitmapFactory.
            // CacheBitmapLoader evita repetir la carga de la misma portada.
            .setBitmapLoader(CacheBitmapLoader(CargadorPortadas(this).also { cargadorPortadas = it }))
            // Tocar la notificación (o el acceso desde la pantalla de bloqueo) abre la app
            // con el reproductor principal. Los botones de la notificación NO usan esto:
            // Media3 los manda directo al servicio, sin abrir la app.
            .setSessionActivity(intentAbrirReproductor())
            .setCallback(LlamadasSesion())
            .build()
        vivo = this
        // Sin primer plano, Android detiene la música en un rato: que quede dicho
        setListener(object : MediaSessionService.Listener {
            override fun onForegroundServiceStartNotAllowedException() =
                RegistroParadas.anotar(this@PlaybackService, "Android no dejó poner la música en primer plano: puede detenerla en cualquier momento", player.pantallaApagada)
        })
        // Cada sesión, su notificación: con el mismo número la de la radio reemplazaba a la de la música
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this)
            .setNotificationIdProvider { if (it.id == ID_RADIO) NOTIFICACION_RADIO else DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID }.build())
        Radio.iniciar(this)
        RadioNucleo.iniciar(this)
        RadioNucleo.alCambiar = ::revisarRadio
        ponerReproductor()
        conectarDiagnostico(player)
        player.addListener(Historial.oyente(this, player))
        LibrosEnCurso.iniciar(this)
        player.addListener(ApuntadorDeLibros(player).also { apuntador = it })
        player.addListener(object : Player.Listener { override fun onIsPlayingChanged(isPlaying: Boolean) = Vibracion.suenaMusica(isPlaying) })
        player.addListener(VigiaTemporizador(remoto = null))
        player.addListener(AvisoAlWidget)
        seguirElTema()
        Temporizador.pausarMusica = { mediaSession?.player?.let { if (it.playWhenReady) it.pause() } }
        restaurarCola(player)
    }

    // «Fin de la canción», aquí y no en la pantalla: con el teléfono bloqueado la pantalla no se entera de nada
    private class VigiaTemporizador(private val remoto: com.project.nepantla.red.ReproductorRemoto?) : Player.Listener {
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) =
            Temporizador.alCambiarDeCancion(mediaItem?.mediaId?.toLongOrNull(), reason, remoto != null, remoto?.cambioPedidoAqui == true)
    }

    // Quien cambia lo que se ve en el widget: el reproductor de este teléfono, o el que refleja a otro
    private object AvisoAlWidget : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { vivo?.avisarAlWidget(); vivo?.ponerBotones() }
    }

    private fun avisarAlWidget() {
        val radio = RadioNucleo.ahora.value
        val estacion = radio.estacion?.takeIf { radio.estado.activa || radio.enPausa }
        if (estacion != null) {
            val (titulo, detalle) = radio.textosMini(estacion)
            return WidgetEnUso.publicar(this, EstadoWidget(titulo, detalle, null, radio.estado.activa))
        }
        val p = mediaSession?.player ?: return
        val cancion = p.currentMediaItem
        // Mientras se lee la fila guardada no hay canción, pero la va a haber: se deja lo que ya decía
        if (cancion == null && !restauracion.isDone) return
        WidgetEnUso.publicar(
            this, if (cancion == null) EstadoWidget() else EstadoWidget(
                p.mediaMetadata.title?.toString() ?: "Sin título", p.mediaMetadata.artist?.toString(), cancion.mediaId.toLongOrNull(),
                sonandoOCargando(p.isPlaying, p.playWhenReady, p.playbackState)
            )
        )
    }

    // Los botones que pide el tema (NotificacionDeTema.kt). Media3 no avisa a nadie si son los mismos que ya tiene
    @OptIn(UnstableApi::class)
    private fun ponerBotones() {
        val sesion = mediaSession ?: return
        val nuevos = botonesDeAviso(TemasUsuario.elegido, sesion.player, Colecciones.de(this).favoritos, remoto != null)
        if (nuevos != sesion.mediaButtonPreferences) sesion.setMediaButtonPreferences(nuevos)
    }

    // Otro tema, o una favorita marcada desde la app
    private fun seguirElTema() {
        val colecciones = Colecciones.de(this)
        alcance.launch { snapshotFlow { TemasUsuario.elegido?.notificacion to colecciones.favoritos }.collect { ponerBotones() } }
    }

    @OptIn(UnstableApi::class)
    private fun revisarRadio() {
        val ahora = RadioNucleo.ahora.value
        Vibracion.suenaRadio(ahora.estado == EstadoRadio.EN_VIVO)
        if (ahora.estado.activa || ahora.enPausa) {
            val sesion = sesionRadio ?: MediaSession.Builder(this, ReproductorDeRadio()).setId(ID_RADIO)
                .setSessionActivity(android.app.PendingIntent.getActivity(
                    this, 1, android.content.Intent(this, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                )).build().also { sesionRadio = it; addSession(it) }
            (sesion.player as? ReproductorDeRadio)?.actualizar()
        } else quitarRadio()
        avisarAlWidget()
    }

    private fun quitarRadio() {
        val sesion = sesionRadio ?: return
        sesionRadio = null
        removeSession(sesion)
        sesion.player.release()
        sesion.release()
    }

    // Lee la cola guardada en segundo plano y la aplica en pausa si la cola sigue vacía. Después
    // (haya restaurado o no) empieza a guardar.
    @OptIn(UnstableApi::class)
    private fun restaurarCola(player: ReproductorNepantla) {
        val guardar = GuardadoCola(applicationContext, player).also { guardado = it }
        player.addListener(guardar)
        val app = applicationContext
        runCatching {
            AlmacenCola.hilo.execute {
                restauracion.set(runCatching { AlmacenCola.restaurar(app) }.getOrNull())
            }
        }.onFailure { restauracion.set(null) }
        restauracion.addListener({
            if (reproductor !== player) return@addListener // el servicio ya se cerró
            runCatching { restauracion.get() }.getOrNull()?.let { player.restaurarCola(it) }
            guardar.activar()
            avisarAlWidget()
        }, ContextCompat.getMainExecutor(this))
    }

    // Llamadas de la sesión de Media3
    @OptIn(UnstableApi::class)
    private inner class LlamadasSesion : MediaSession.Callback {
        // La notificación y la app pueden usar los botones del tema; a los demás, lo de siempre
        override fun onConnectAsync(session: MediaSession, controller: MediaSession.ControllerInfo): ListenableFuture<MediaSession.ConnectionResult> {
            if (!session.isMediaNotificationController(controller) && controller.packageName != packageName) return super.onConnectAsync(session, controller)
            val base = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller).build()
            val comandos = base.availableSessionCommands.buildUpon().apply { COMANDOS_DE_AVISO.forEach { add(it) } }.build()
            return Futures.immediateFuture(MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller).setAvailableSessionCommands(comandos).build())
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: android.os.Bundle
        ): ListenableFuture<SessionResult> {
            val boton = botonDeComando(customCommand) ?: return super.onCustomCommand(session, controller, customCommand, args)
            hacerDesdeAviso(boton, session.player, Colecciones.de(this@PlaybackService), remoto != null)
            // Con la app cerrada nadie más avisa que cambió
            ponerBotones()
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        // «Play» con la cola vacía: la cola guardada (la misma lectura que la restauración). Se
        // aplica aquí si aún no se aplicó y se devuelve tal cual está en el reproductor; la sesión la
        // vuelve a mandar y el reproductor reconoce que es la misma (no la rehace ni la baraja).
        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            // Controlando otro teléfono: la fila es la suya
            if (remoto != null) return Futures.immediateFuture(sinCola())
            val player = reproductor ?: return Futures.immediateFuture(sinCola())
            return Futures.transform(restauracion, { r ->
                r?.let { player.restaurarCola(it) }
                val items = player.itemsCola()
                if (items.isEmpty()) return@transform sinCola()
                if (isForPlayback) player.esperarReanudacion()
                MediaSession.MediaItemsWithStartPosition(items, player.indiceCola, player.currentPosition)
            }, ContextCompat.getMainExecutor(this@PlaybackService))
        }
    }

    @OptIn(UnstableApi::class)
    private fun sinCola() = MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L)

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

    // El que ven la pantalla, la notificación y los audífonos: el de este teléfono, o el que refleja al que se controla
    @OptIn(UnstableApi::class)
    private fun ponerReproductor() {
        val sesion = mediaSession ?: return
        val propio = reproductor ?: return
        val toca = remoto ?: propio
        if (sesion.player === toca) return
        // Al empezar a controlar, lo de aquí se calla; al dejarlo, su fila sigue donde estaba, en pausa
        if (toca !== propio) propio.pause()
        sesion.player = toca
        avisarAlWidget()
        ponerBotones()
    }

    companion object {
        private const val ID_RADIO = "radio"
        private const val NOTIFICACION_RADIO = 1002
        private var vivo: PlaybackService? = null
        private var remoto: Player? = null

        // Quién dio la orden que se está atendiendo: la app, el sistema, los audífonos Bluetooth… null = no se sabe
        internal fun quienPide(): String? = vivo?.mediaSession?.controllerForCurrentRequest?.packageName

        // Lo que se tocó en el widget, para la radio si está puesta. false = no hay servicio, o todavía no tiene fila
        @OptIn(UnstableApi::class)
        internal fun ordenDelWidget(orden: OrdenWidget): Boolean {
            val p = vivo?.let { it.sesionRadio?.player ?: it.mediaSession?.player } ?: return false
            if (p.mediaItemCount == 0) return false
            when (orden) {
                OrdenWidget.ANTERIOR -> p.seekToPreviousMediaItem()
                OrdenWidget.SIGUIENTE -> p.seekToNextMediaItem()
                OrdenWidget.ALTERNAR ->
                    if (sonandoOCargando(p.isPlaying, p.playWhenReady, p.playbackState)) p.pause() else androidx.media3.common.util.Util.handlePlayButtonAction(p)
            }
            return true
        }

        // null = volver al de este teléfono. En el hilo principal
        internal fun usarRemoto(p: Player?) {
            p?.addListener(VigiaTemporizador(remoto = p as? com.project.nepantla.red.ReproductorRemoto))
            p?.addListener(AvisoAlWidget)
            remoto = p
            vivo?.ponerReproductor()
        }
    }

    private fun crearReproductor(): ReproductorNepantla = ReproductorNepantla(this)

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
        // El widget se queda en la pantalla de inicio: que no diga que sigue sonando
        WidgetEnUso.publicar(this, WidgetEnUso.leer(this).copy(sonando = false))
        // Lo último de la cola, antes de soltar el reproductor
        alcance.cancel()
        guardado?.cerrar()
        guardado = null
        apuntador?.cerrar()
        apuntador = null
        RadioNucleo.alCambiar = null
        RadioNucleo.detener()
        quitarRadio()
        Vibracion.suenaMusica(false)
        Vibracion.suenaRadio(false)
        if (vivo === this) { vivo = null; Temporizador.pausarMusica = null; Temporizador.cancelar() }
        DiagnosticoReproduccion.reproductor = null
        // El de este teléfono; el que refleja a otro (Nepantla Red) sigue hasta que se deja de controlar
        reproductor?.release()
        reproductor = null
        mediaSession?.release()
        mediaSession = null
        cargadorPortadas?.liberar()
        cargadorPortadas = null
        super.onDestroy()
    }
}
