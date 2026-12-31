package com.project.nepantla

import androidx.compose.runtime.LaunchedEffect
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
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.project.nepantla.ui.theme.NepantlaTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Clave de los extras del MediaItem con la identidad del álbum
const val EXTRA_ALBUM = "nepantla.album"
// 0.16.0 #4A: clave de la playlist de origen de la canción (para su EQ)
const val EXTRA_PLAYLIST = "nepantla.playlist"

class MainActivity : ComponentActivity() {

    companion object {
        // La pantalla se está rehaciendo (girar el teléfono): no es entrar ni salir
        private var girando = false

        // Acción del intent de la notificación: abrir el reproductor principal
        const val ACCION_ABRIR_REPRODUCTOR = "com.project.nepantla.ABRIR_REPRODUCTOR"
    }

    // La pantalla no tiene el reproductor: tiene un "control remoto"
    // conectado al PlaybackService, que es donde vive la música.
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    // Conectar teléfonos: Android 17 pide permiso para la red local, y Android 13 para la notificación
    private val pedirPermisosRed = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) {
        Telefonos.red?.alResponderPermiso()
    }

    private val estado = EstadoReproductor()
    // Tras soltar la barra, la posición elegida manda hasta que el motor la confirma
    private val sincronizador = SincronizadorPosicion()

    // Cada vez que algo cambia en el reproductor, actualizamos el estado
    private val escucha = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            actualizarEstado(player)
        }
    }

    private val acciones = AccionesReproductor(
        // Un audiolibro sigue donde se quedó, se abra desde donde se abra
        reproducirDesde = { lista, indice, playlist -> reproducir(lista, indice, playlist, LibrosEnCurso.dondeIba(lista.getOrNull(indice)?.id)) },
        mezclarDesde = { lista, playlist -> mezclar(lista, playlist) },
        alternar = {
            controller?.let { if (sonandoOCargando(it.isPlaying, it.playWhenReady, it.playbackState)) it.pause() else if (motorListo()) it.play() }
        },
        siguiente = { controller?.seekToNextMediaItem() },
        anterior = { controller?.seekToPreviousMediaItem() },
        buscar = { fraccion ->
            controller?.let { c ->
                val duracion = c.duration
                if (duracion > 0L) {
                    val destino = (duracion * fraccion.coerceIn(0f, 1f)).toLong()
                    // Primero la posición visible (sin regresar a la anterior), luego el motor
                    sincronizador.buscar(destino, android.os.SystemClock.elapsedRealtime())
                    estado.progreso = fraccion.coerceIn(0f, 1f)
                    c.seekTo(destino)
                }
            }
        },
        reproducirSiguienteDesde = { lista, playlist -> encolar(lista, despuesDeLaActual = true, playlist) },
        agregarAFilaDesde = { lista, playlist -> encolar(lista, despuesDeLaActual = false, playlist) },
        cerrar = {
            controller?.let {
                it.stop()
                it.clearMediaItems()
            }
            estado.titulo = null
            estado.artista = null
            estado.idActual = null
            estado.idPortada = null
            estado.claveAlbum = null
            estado.reproduciendo = false
            estado.progreso = 0f
            estado.posicionMs = 0L
            estado.duracionMs = 0L
        },
        alternarAleatorio = {
            controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
        },
        pausar = { controller?.pause() },
        saltarA = { i ->
            controller?.let {
                if (motorListo()) {
                    it.seekTo(i, 0L)
                    it.play()
                }
            }
        },
        moverEnCola = { desde, hasta -> controller?.moveMediaItem(desde, hasta) },
        reproducirEnDesde = { lista, i, ms, playlist -> reproducir(lista, i, playlist, ms) },
        // Media3 no conoce los seis: se le dice al reproductor, que vive en este mismo proceso
        cambiarRepeticion = { modo ->
            ReproductorEnUso.actual?.fijarModo(modo)
            estado.repeticion = modo
        },
        alternarCandado = {
            ReproductorEnUso.actual?.let {
                it.alternarCandado()
                estado.bloqueadas = it.bloqueadas
            }
        },
        alternarInfinita = {
            ReproductorEnUso.actual?.let {
                it.fijarInfinita(!it.infinita)
                estado.infinita = it.infinita
            }
        },
        bloqueadas = { estado.bloqueadas }
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        EstadosGlobales.crear()
        // Antes de pintar nada: el tema elegido (día, noche, negro)
        PreferenciasVisuales.iniciar(this)
        super.onCreate(savedInstanceState)
        prepararVentana(this)
        RegistroErrores.instalar(this)
        AjustesAudio.iniciar(this)
        AjustesArtistas.iniciar(this)
        FichasInternet.iniciar(this) // fotos y descripciones ya bajadas; no consulta nada
        PreferenciasBiblioteca.iniciar(this)
        LibrosEnCurso.iniciar(this)
        ImagenesArtistaPropias.iniciar(this)
        PerfilUsuario.iniciar(this)
        MotorNepantla.iniciar(this)
        Sonoridad.iniciar(this) // base de datos del análisis de ReplayGain
        MemoriaAdaptativo.iniciar(this) // preamp adaptativo del EQ recordado por canción
        PrivacidadDispositivos.iniciar(this) // nombres Bluetooth que se quitan al exportar
        Depuracion.iniciar(this)
        Consumo.iniciar(this) // medidor de consumo de Nepantla Depuración
        Telefonos.iniciar(this)
        // El automático que esté atrasado. Sin prisa: que primero se vea la app
        if (savedInstanceState == null) lifecycleScope.launch { kotlinx.coroutines.delay(20_000); RespaldoAutomatico.alAbrir(this@MainActivity) }
        lifecycleScope.launch { WidgetEnUso.seguirElAspecto(applicationContext) }
        // Si la vez anterior se cerró de golpe con el DAC tomado. El detalle queda en Sonido
        val cierre = UsbDac.revisarCierre(this)
        lifecycleScope.launch {
            // Primero se vuelve al modo directo, si se pidió: entonces no hay nada que avisar
            UsbDac.volverAlDirecto(this@MainActivity, girada = savedInstanceState != null)
            if (UsbDac.exclusivo == null) cierre?.let { android.widget.Toast.makeText(this@MainActivity, it, android.widget.Toast.LENGTH_LONG).show() }
        }
        // La barra de notificaciones (y la de navegación) quedan transparentes:
        // el fondo de la app se ve detrás de ellas.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )
        EscalaAnimaciones.leerSistema(this)
        setContent(composicionConEscala(window.decorView, lifecycle)) {
            LaunchedEffect(modoEnUso(), PreferenciasVisuales.amoled, TemasUsuario.elegido) { prepararVentana(this@MainActivity) }
            NepantlaTheme {
                NepantlaApp(estado, acciones)
                CapaCambioDeTema()
            }
        }
        // Abierta desde la notificación (solo la primera vez: no al girar la pantalla)
        if (savedInstanceState == null) atenderIntent(intent)

        // Mientras la app está visible, actualiza la barra de progreso
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    controller?.let { c -> estado.progreso = progresoDe(c); estado.posicionMs = c.currentPosition }
                    delay(250L)
                }
            }
        }
    }

    // Desde ahí se abre el círculo al cambiar de tema
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) CambioDeTema.toque = androidx.compose.ui.geometry.Offset(ev.x, ev.y)
        return super.dispatchTouchEvent(ev)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        atenderIntent(intent)
    }

    private fun atenderIntent(intent: android.content.Intent?) {
        // Un QR de otro teléfono: solo queda pendiente, porque cualquier página puede abrir un enlace así
        intent?.data?.takeIf { it.scheme == "nepantla" }?.let { Telefonos.conexion.recibirEnlace(it.toString()) }
        if (intent?.action == ACCION_ABRIR_REPRODUCTOR) EstadoUI.abrirReproductorPedido = true
    }

    override fun onStart() {
        super.onStart()
        // Para saber si un corte de la música coincide con cambiar de aplicación. Girar el teléfono no cuenta
        if (!girando) DiagnosticoReproduccion.registrar("APP", NivelDiag.INFO, "APP_AL_FRENTE", "Nepantla está en pantalla")
        girando = false
        EscalaAnimaciones.leerSistema(this)
        VideosPortada.alAbrir(this)
        AnalizadorBiblioteca.alAbrir(this) // si se pidió y falta algo, sigue
        Telefonos.red?.alAbrir { pedirPermisosRed.launch(it) }
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener(
            {
                // Si la app pasó a segundo plano antes de conectar, onStop ya la canceló
                if (future.isCancelled) return@addListener
                // El servicio pudo no arrancar: sin control, los botones no hacen nada, pero la app no se cierra. onStart lo vuelve a intentar
                val c = runCatching { future.get() }.onFailure { RegistroErrores.anotar(this, "No se pudo conectar con el reproductor: $it") }.getOrNull() ?: return@addListener
                controller = c
                c.addListener(escucha)
                actualizarEstado(c) // Por si ya había música sonando
            },
            ContextCompat.getMainExecutor(this)
        )
        controllerFuture = future
    }

    override fun onStop() {
        girando = isChangingConfigurations
        if (!girando) DiagnosticoReproduccion.registrar("APP", NivelDiag.INFO, "APP_ATRAS", "Nepantla ya no está en pantalla: otra aplicación, o la pantalla apagada")
        // Solo en depuración (P0): resumen de la instrumentación de portadas en logcat
        if (BuildConfig.DEBUG) DiagnosticoPortadas.resumen("app_en_segundo_plano")
        Telefonos.red?.alCerrar()
        // Soltamos el control remoto; la música sigue en el servicio
        controller?.removeListener(escucha)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
        super.onStop()
    }

    // Progreso (0..1) que se muestra: la posición del motor, o la elegida si aún no la confirma
    private fun progresoDe(player: Player): Float {
        val duracion = player.duration
        if (duracion <= 0L) return 0f
        val posicion = sincronizador.posicionVisible(player.currentPosition, android.os.SystemClock.elapsedRealtime())
        return (posicion.toFloat() / duracion.toFloat()).coerceIn(0f, 1f)
    }

    private fun actualizarEstado(player: Player) {
        estado.titulo = player.mediaMetadata.title?.toString()
        estado.artista = player.mediaMetadata.artist?.toString()
        // Las letras avanzan a la velocidad que suena
        estado.velocidad = player.playbackParameters.speed
        estado.tono = player.playbackParameters.pitch
        estado.reproduciendo = sonandoOCargando(player.isPlaying, player.playWhenReady, player.playbackState)
        val idNuevo = player.currentMediaItem?.mediaId?.toLongOrNull()
        if (idNuevo != estado.idActual) sincronizador.olvidar()
        estado.idActual = idNuevo
        // Mismo álbum que la anterior: la portada en pantalla se conserva
        val metadatos = player.currentMediaItem?.mediaMetadata
        val claveNueva = idNuevo?.let {
            metadatos?.extras?.getString(EXTRA_ALBUM)
                ?: metadatos?.let { m -> identidadAlbum(0L, m.albumTitle?.toString(), m.albumArtist?.toString(), m.artist?.toString()) }
        }
        val portada = PortadaContinua.decidir(estado.idPortada, estado.claveAlbum, idNuevo, claveNueva)
        if (portada.idPortada != estado.idPortada) estado.idPortada = portada.idPortada
        if (portada.claveAlbum != estado.claveAlbum) estado.claveAlbum = portada.claveAlbum
        estado.aleatorio = player.shuffleModeEnabled
        val ids = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).mediaId.toLongOrNull() }
        if (ids != estado.cola) estado.cola = ids
        estado.indiceCola = player.currentMediaItemIndex
        estado.repeticion = ReproductorEnUso.actual?.modo ?: ModoRepeticion.deMedia3(player.repeatMode, estado.repeticion)
        estado.bloqueadas = ReproductorEnUso.actual?.bloqueadas ?: 0
        estado.infinita = ReproductorEnUso.actual?.infinita ?: false
        val duracion = player.duration
        estado.duracionMs = if (duracion > 0L) duracion else 0L
        estado.progreso = progresoDe(player)
        estado.posicionMs = player.currentPosition
        estado.enOtroTelefono = ReproductorEnUso.remoto != null
        // Mientras se controla otro teléfono, la sesión es de reproducción remota y su volumen es el de allá. También con el USB exclusivo:
        // por eso no sirve para saber si la música suena aquí
        val remoto = player.deviceInfo.takeIf { it.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE }
            ?.let { VolumenRemoto(player.deviceVolume, it.maxVolume, ReproductorEnUso::fijarVolumenRemoto) }
        if (remoto != estado.volumenRemoto) estado.volumenRemoto = remoto
    }

    // El mismo MediaItem que arma el servicio al restaurar la cola (Musica.kt)
    private fun aMediaItems(lista: List<Cancion>, playlist: String? = null): List<MediaItem> = lista.map { mediaItemDe(it, playlist) }

    // Manda toda la lista como cola, empezando por la canción tocada.
    // Así funcionan "siguiente" y "anterior" en la notificación.
    private fun reproducir(lista: List<Cancion>, indice: Int, playlist: String? = null, desdeMs: Long = 0L) {
        val c = controller ?: return
        if (!motorListo()) return
        c.shuffleModeEnabled = false
        c.setMediaItems(aMediaItems(lista, playlist), indice, desdeMs)
        c.prepare()
        c.play()
    }

    // Sin la librería nativa no hay con qué reproducir: se muestra el
    // diálogo en vez de mandar la orden
    private fun motorListo(): Boolean {
        if (!AjustesAudio.motorNoDisponible) return true
        EstadoUI.avisoMotorNoDisponible = true
        return false
    }

    // Agrega canciones a la cola sin cortar lo que suena.
    // Si no hay nada en la cola, simplemente empieza a reproducirlas.
    private fun encolar(lista: List<Cancion>, despuesDeLaActual: Boolean, playlist: String? = null) {
        val c = controller ?: return
        if (lista.isEmpty()) return
        if (c.mediaItemCount == 0) {
            reproducir(lista, 0, playlist, LibrosEnCurso.dondeIba(lista.first().id))
            return
        }
        val items = aMediaItems(lista, playlist)
        if (despuesDeLaActual) {
            c.addMediaItems(c.currentMediaItemIndex + 1, items)
        } else {
            c.addMediaItems(items)
        }
    }

    private fun mezclar(lista: List<Cancion>, playlist: String? = null) {
        val c = controller ?: return
        if (lista.isEmpty() || !motorListo()) return
        // Primero el aleatorio: si no, la primera se abriría como parte de su disco (ReplayGain automático)
        c.shuffleModeEnabled = true
        c.setMediaItems(aMediaItems(lista, playlist), lista.indices.random(), 0L)
        c.prepare()
        c.play()
    }
}