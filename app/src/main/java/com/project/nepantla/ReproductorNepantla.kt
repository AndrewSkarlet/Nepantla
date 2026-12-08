package com.project.nepantla

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

// ---------- Reproductor de Media3 con el motor Nepantla (experimental) ----------
//
// Implementa la interfaz Player de Media3 sobre el motor en Rust, para que la
// sesión, la notificación, la pantalla de bloqueo y la app funcionen igual que
// con ExoPlayer. Cada canción es una sesión del motor (puede haber un pequeño
// silencio entre canciones). Velocidad y tono no están disponibles (la hoja de
// Velocidad y tono lo avisa: «Disponible con ExoPlayer»).
// Si el dispositivo de salida desaparece (USB, audífonos, Bluetooth), el flujo de
// AAudio muere: el reproductor abre una sesión nueva en la misma posición.
class ReproductorNepantla(private val context: Context) : SimpleBasePlayer(Looper.getMainLooper()) {

    private class Elemento(val item: MediaItem, var duracionMs: Long = C.TIME_UNSET) {
        val uid = Any() // único por elemento (lo exige Media3)
    }

    private val lista = mutableListOf<Elemento>()
    private var indice = 0
    private var playWhenReady = false
    private var preparado = false
    private var terminado = false
    private var repeticion = Player.REPEAT_MODE_OFF
    private var aleatorio = false
    private var posicionMs = 0L
    // Sesión del motor que pertenece a este reproductor (-1 = ninguna)
    private var sesionPropia = -1L

    private val principal = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(AudioManager::class.java)

    // ----- Configuración del motor (Ajustes) -----
    private fun configRemuestreo() = AjustesAudio.remuestreo

    // Recuperaciones por salida perdida en los últimos segundos (para no entrar en bucle)
    private val recuperaciones = ArrayDeque<Long>()

    // ----- Foco de audio y audífonos desconectados -----
    private val alCambiarFoco = AudioManager.OnAudioFocusChangeListener { cambio ->
        if (cambio == AudioManager.AUDIOFOCUS_LOSS || cambio == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            principal.post { pausarInterno() }
        }
    }
    private val solicitudFoco = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        .setOnAudioFocusChangeListener(alCambiarFoco)
        .build()
    private val receptorRuido = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) pausarInterno()
        }
    }

    // ----- Sondeo del motor (4 veces por segundo) -----
    private val sondeo: Runnable = object : Runnable {
        override fun run() {
            revisarMotor()
            principal.postDelayed(this, 250)
        }
    }

    init {
        ContextCompat.registerReceiver(
            context, receptorRuido, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        principal.post(sondeo)
    }

    private fun revisarMotor() {
        if (sesionPropia < 0) return
        // Solo mientras se graba un diagnóstico (si no, no cuesta nada)
        DiagnosticoReproduccion.reenviarEventosMotor()
        val e = MotorNepantla.estado() ?: return
        val sesion = e.optLong("sesion", -1)
        if (sesion != sesionPropia) {
            // Otra parte de la app (p. ej. el Laboratorio) tomó el motor
            sesionPropia = -1
            if (playWhenReady) { playWhenReady = false; invalidateState() }
            return
        }
        posicionMs = e.optLong("posicion_ms", posicionMs)
        val dur = e.largoONulo("duracion_ms")
        lista.getOrNull(indice)?.let { if (dur != null && it.duracionMs != dur) it.duracionMs = dur }
        when (e.optString("estado")) {
            "COMPLETADO" -> {
                DiagnosticoReproduccion.resumenSesionNepantla(e, "FIN_DE_CANCION")
                avanzar()
            }
            "ERROR_FATAL" -> {
                RegistroErrores.anotar(context, "Motor Nepantla: ${e.optString("motivo")} en «${lista.getOrNull(indice)?.item?.mediaMetadata?.title}»")
                DiagnosticoReproduccion.registrar("MOTOR", NivelDiag.ERROR, "ERROR_FATAL_MOTOR",
                    "El motor no pudo seguir: ${e.optString("motivo")}", OrigenDiag.NEPANTLA_CORE)
                DiagnosticoReproduccion.resumenSesionNepantla(e, "ERROR_FATAL")
                avanzar()
            }
            else -> if (e.optBoolean("salida_desconectada")) recuperarSalida(e)
        }
        invalidateState()
    }

    // El dispositivo de salida se fue (o cambió): sesión nueva en la misma posición,
    // respetando si estaba en pausa. Máximo 3 intentos en 10 s; después se pausa.
    private fun recuperarSalida(e: org.json.JSONObject) {
        val ahora = android.os.SystemClock.elapsedRealtime()
        while (recuperaciones.isNotEmpty() && ahora - recuperaciones.first() > 10_000) recuperaciones.removeFirst()
        DiagnosticoReproduccion.resumenSesionNepantla(e, "SALIDA_DESCONECTADA")
        if (recuperaciones.size >= 3) {
            DiagnosticoReproduccion.registrar("SALIDA", NivelDiag.ERROR, "RECUPERACION_FALLIDA",
                "La salida se perdió varias veces seguidas; se pausa la reproducción", OrigenDiag.NEPANTLA_CORE)
            RegistroErrores.anotar(context, "Motor Nepantla: la salida de audio se perdió varias veces seguidas")
            MotorNepantla.detenerSi(sesionPropia)
            sesionPropia = -1
            playWhenReady = false
            return
        }
        recuperaciones.addLast(ahora)
        DiagnosticoReproduccion.registrar("SALIDA", NivelDiag.ADVERTENCIA, "RECUPERACION_SALIDA",
            "La salida de audio se desconectó; se reabre en ${posicionMs} ms", OrigenDiag.NEPANTLA_CORE,
            org.json.JSONObject().put("posicion_ms", posicionMs).put("sesion_anterior", sesionPropia))
        MotorNepantla.detenerSi(sesionPropia)
        sesionPropia = -1
        arrancar(posicionMs)
    }

    // Cierra la sesión propia (con su resumen si se está grabando un diagnóstico)
    private fun cerrarSesion(motivo: String) {
        if (sesionPropia >= 0 && DiagnosticoReproduccion.activo) {
            MotorNepantla.estado()?.takeIf { it.optLong("sesion", -1) == sesionPropia }
                ?.let { DiagnosticoReproduccion.resumenSesionNepantla(it, motivo) }
        }
        MotorNepantla.detenerSi(sesionPropia)
        sesionPropia = -1
    }

    private fun avanzar() {
        sesionPropia = -1
        val siguiente = if (repeticion == Player.REPEAT_MODE_ONE) indice else nextMediaItemIndex
        if (siguiente == C.INDEX_UNSET) {
            terminado = true
            playWhenReady = false
            posicionMs = 0
        } else {
            indice = siguiente
            posicionMs = 0
            arrancar(0)
        }
    }

    // ----- Motor -----
    private fun arrancar(desdeMs: Long) {
        val el = lista.getOrNull(indice) ?: return
        val uri = el.item.localConfiguration?.uri ?: return
        terminado = false
        val error = MotorNepantla.reproducirUri(context, uri, MotorNepantla.Backend.AAUDIO, exclusivo = false, remuestreo = configRemuestreo())
        if (error != null) {
            RegistroErrores.anotar(context, "Motor Nepantla no pudo abrir «${el.item.mediaMetadata.title}»: $error")
            DiagnosticoReproduccion.registrar("MOTOR", NivelDiag.ERROR, "APERTURA_FALLIDA", "El motor no pudo abrir la canción: $error", OrigenDiag.NEPANTLA_CORE)
            sesionPropia = -1
            return
        }
        sesionPropia = MotorNepantla.ultimaSesion
        if (desdeMs > 0) MotorNepantla.buscar(desdeMs)
        if (!playWhenReady) MotorNepantla.pausar(true) else pedirFoco()
        posicionMs = desdeMs
    }

    private fun sesionViva(): Boolean {
        if (sesionPropia < 0) return false
        val e = MotorNepantla.estado() ?: return false
        return e.optLong("sesion", -1) == sesionPropia &&
            e.optString("estado") !in setOf("COMPLETADO", "DETENIDO", "ERROR_FATAL", "VACIANDO")
    }

    private fun pausarInterno() {
        if (!playWhenReady) return
        playWhenReady = false
        MotorNepantla.pausar(true)
        invalidateState()
    }

    private fun pedirFoco() { audioManager?.requestAudioFocus(solicitudFoco) }

    // ----- Estado para Media3 -----
    override fun getState(): State {
        val comandos = Player.Commands.Builder().addAll(
            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP, Player.COMMAND_RELEASE,
            Player.COMMAND_SEEK_TO_DEFAULT_POSITION, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_MEDIA_ITEM,
            Player.COMMAND_SET_REPEAT_MODE, Player.COMMAND_SET_SHUFFLE_MODE,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_METADATA,
            Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_GET_AUDIO_ATTRIBUTES
        ).build()
        val playlist = lista.map {
            MediaItemData.Builder(it.uid)
                .setMediaItem(it.item)
                .setDurationUs(if (it.duracionMs == C.TIME_UNSET) C.TIME_UNSET else it.duracionMs * 1000)
                .setIsSeekable(true)
                .build()
        }
        val estado = when {
            lista.isEmpty() -> Player.STATE_IDLE
            terminado -> Player.STATE_ENDED
            !preparado -> Player.STATE_IDLE
            else -> Player.STATE_READY
        }
        val sonando = playWhenReady && estado == Player.STATE_READY
        return State.Builder()
            .setAvailableCommands(comandos)
            .setPlaylist(playlist)
            .setCurrentMediaItemIndex(if (lista.isEmpty()) C.INDEX_UNSET else indice.coerceIn(0, lista.size - 1))
            .setPlayWhenReady(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(estado)
            .setRepeatMode(repeticion)
            .setShuffleModeEnabled(aleatorio)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build())
            .setContentPositionMs(
                if (sonando) PositionSupplier.getExtrapolating(posicionMs, 1f) else PositionSupplier.getConstant(posicionMs)
            )
            .build()
    }

    // ----- Órdenes de Media3 -----
    override fun handleSetMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        cerrarSesion("COLA_NUEVA")
        lista.clear()
        lista.addAll(mediaItems.map { Elemento(it) })
        indice = if (startIndex == C.INDEX_UNSET) 0 else startIndex.coerceIn(0, (lista.size - 1).coerceAtLeast(0))
        posicionMs = if (startPositionMs == C.TIME_UNSET) 0 else startPositionMs
        terminado = false
        if (preparado && lista.isNotEmpty()) arrancar(posicionMs)
        return Futures.immediateVoidFuture()
    }

    override fun handleAddMediaItems(index: Int, mediaItems: MutableList<MediaItem>): ListenableFuture<*> {
        lista.addAll(index, mediaItems.map { Elemento(it) })
        if (index <= indice && lista.size > mediaItems.size) indice += mediaItems.size
        return Futures.immediateVoidFuture()
    }

    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> {
        val actual = lista.getOrNull(indice)
        val movidos = lista.subList(fromIndex, toIndex).toList()
        repeat(toIndex - fromIndex) { lista.removeAt(fromIndex) }
        lista.addAll(newIndex.coerceAtMost(lista.size), movidos)
        actual?.let { indice = lista.indexOf(it).coerceAtLeast(0) }
        return Futures.immediateVoidFuture()
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
        val actual = lista.getOrNull(indice)
        val quitaActual = indice in fromIndex until toIndex
        repeat(toIndex - fromIndex) { lista.removeAt(fromIndex) }
        if (lista.isEmpty()) {
            cerrarSesion("COLA_VACIA"); indice = 0
        } else if (quitaActual) {
            indice = fromIndex.coerceAtMost(lista.size - 1)
            posicionMs = 0
            if (preparado) arrancar(0)
        } else {
            actual?.let { indice = lista.indexOf(it).coerceAtLeast(0) }
        }
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        preparado = true
        if (lista.isNotEmpty() && !sesionViva()) arrancar(posicionMs)
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        this.playWhenReady = playWhenReady
        if (playWhenReady) {
            if (terminado) { indice = 0; posicionMs = 0; terminado = false }
            if (preparado && sesionViva()) { MotorNepantla.pausar(false); pedirFoco() }
            else if (preparado && lista.isNotEmpty()) arrancar(posicionMs)
        } else {
            MotorNepantla.pausar(true)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val destino = if (positionMs == C.TIME_UNSET) 0 else positionMs
        if (mediaItemIndex == indice && sesionViva()) {
            MotorNepantla.buscar(destino)
            posicionMs = destino
        } else {
            cerrarSesion("CAMBIO_DE_CANCION")
            indice = mediaItemIndex.coerceIn(0, (lista.size - 1).coerceAtLeast(0))
            posicionMs = destino
            if (preparado) arrancar(destino)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        repeticion = repeatMode
        return Futures.immediateVoidFuture()
    }

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        aleatorio = shuffleModeEnabled
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        cerrarSesion("DETENIDO")
        preparado = false
        playWhenReady = false
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        principal.removeCallbacks(sondeo)
        cerrarSesion("LIBERADO")
        runCatching { context.unregisterReceiver(receptorRuido) }
        audioManager?.abandonAudioFocusRequest(solicitudFoco)
        return Futures.immediateVoidFuture()
    }
}
