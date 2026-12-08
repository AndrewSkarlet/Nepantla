package com.project.nepantla

import androidx.media3.common.PlaybackParameters
import androidx.activity.SystemBarStyle
import android.content.ComponentName
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.project.nepantla.ui.theme.NepantlaTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    // La pantalla no tiene el reproductor: tiene un "control remoto"
    // conectado al PlaybackService, que es donde vive la música.
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private val estado = EstadoReproductor()

    // Cada vez que algo cambia en el reproductor, actualizamos el estado
    private val escucha = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            actualizarEstado(player)
        }
    }

    private val acciones = AccionesReproductor(
        reproducir = { lista, indice -> reproducir(lista, indice) },
        mezclar = { lista -> mezclar(lista) },
        alternar = {
            controller?.let { if (it.isPlaying) it.pause() else it.play() }
        },
        siguiente = { controller?.seekToNextMediaItem() },
        anterior = { controller?.seekToPreviousMediaItem() },
        buscar = { fraccion ->
            controller?.let { c ->
                val duracion = c.duration
                if (duracion > 0L) {
                    c.seekTo((duracion * fraccion).toLong())
                    estado.progreso = fraccion
                }
            }
        },
        reproducirSiguiente = { lista -> encolar(lista, despuesDeLaActual = true) },
        agregarAFila = { lista -> encolar(lista, despuesDeLaActual = false) },
        cerrar = {
            controller?.let {
                it.stop()
                it.clearMediaItems()
            }
            estado.titulo = null
            estado.artista = null
            estado.idActual = null
            estado.reproduciendo = false
            estado.progreso = 0f
            estado.duracionMs = 0L
        },
        alternarAleatorio = {
            controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
        },
        pausar = { controller?.pause() },
        saltarA = { i ->
            controller?.let {
                it.seekTo(i, 0L)
                it.play()
            }
        },
        moverEnCola = { desde, hasta -> controller?.moveMediaItem(desde, hasta) },
        fijarVelocidadTono = { v, t ->
            controller?.setPlaybackParameters(PlaybackParameters(v, t))
            estado.velocidad = v
            estado.tono = t
        },
        cambiarRepeticion = {
            controller?.let {
                it.repeatMode = when (it.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
            }
        }
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RegistroErrores.instalar(this)
        AjustesAudio.iniciar(this)
        PerfilUsuario.iniciar(this)
        MotorNepantla.iniciar(this)
        // La barra de notificaciones (y la de navegación) quedan transparentes:
        // el fondo de la app se ve detrás de ellas.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )
        setContent {
            NepantlaTheme {
                NepantlaApp(estado, acciones)
            }
        }

        // Mientras la app está visible, actualiza la barra de progreso
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    controller?.let { c ->
                        val duracion = c.duration
                        estado.progreso = if (duracion > 0L) {
                            (c.currentPosition.toFloat() / duracion.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                    }
                    delay(250L)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener(
            {
                val c = future.get()
                controller = c
                c.addListener(escucha)
                actualizarEstado(c) // Por si ya había música sonando
            },
            ContextCompat.getMainExecutor(this)
        )
        controllerFuture = future
    }

    override fun onStop() {
        // Soltamos el control remoto; la música sigue en el servicio
        controller?.removeListener(escucha)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
        super.onStop()
    }

    private fun actualizarEstado(player: Player) {
        estado.titulo = player.mediaMetadata.title?.toString()
        estado.artista = player.mediaMetadata.artist?.toString()
        estado.reproduciendo = player.isPlaying
        estado.idActual = player.currentMediaItem?.mediaId?.toLongOrNull()
        estado.aleatorio = player.shuffleModeEnabled
        val ids = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).mediaId.toLongOrNull() }
        if (ids != estado.cola) estado.cola = ids
        estado.indiceCola = player.currentMediaItemIndex
        estado.repeticion = when (player.repeatMode) {
            Player.REPEAT_MODE_ALL -> 1
            Player.REPEAT_MODE_ONE -> 2
            else -> 0
        }
        val duracion = player.duration
        estado.duracionMs = if (duracion > 0L) duracion else 0L
        estado.progreso = if (duracion > 0L) {
            (player.currentPosition.toFloat() / duracion.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
    }

    private fun aMediaItems(lista: List<Cancion>): List<MediaItem> = lista.map { cancion ->
        MediaItem.Builder()
            .setMediaId(cancion.id.toString())
            .setUri(cancion.uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(cancion.titulo)
                    .setArtist(cancion.artista)
                    .setAlbumTitle(cancion.album)
                    // La portada la carga CargadorPortadas (notificación y pantalla de bloqueo)
                    .setArtworkUri(CargadorPortadas.uriDe(cancion.id))
                    .build()
            )
            .build()
    }

    // Manda toda la lista como cola, empezando por la canción tocada.
    // Así funcionan "siguiente" y "anterior" en la notificación.
    private fun reproducir(lista: List<Cancion>, indice: Int) {
        val c = controller ?: return
        c.shuffleModeEnabled = false
        c.setMediaItems(aMediaItems(lista), indice, 0L)
        c.prepare()
        c.play()
    }

    // Agrega canciones a la cola sin cortar lo que suena.
    // Si no hay nada en la cola, simplemente empieza a reproducirlas.
    private fun encolar(lista: List<Cancion>, despuesDeLaActual: Boolean) {
        val c = controller ?: return
        if (lista.isEmpty()) return
        if (c.mediaItemCount == 0) {
            reproducir(lista, 0)
            return
        }
        val items = aMediaItems(lista)
        if (despuesDeLaActual) {
            c.addMediaItems(c.currentMediaItemIndex + 1, items)
        } else {
            c.addMediaItems(items)
        }
    }

    private fun mezclar(lista: List<Cancion>) {
        val c = controller ?: return
        if (lista.isEmpty()) return
        c.setMediaItems(aMediaItems(lista), lista.indices.random(), 0L)
        c.shuffleModeEnabled = true
        c.prepare()
        c.play()
    }
}