package com.project.nepantla.red

import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.project.nepantla.BibliotecaCompartida
import com.project.nepantla.Cancion
import com.project.nepantla.Caratulas
import com.project.nepantla.DatosBiblioteca
import com.project.nepantla.ModoRepeticion
import com.project.nepantla.PlaybackService
import com.project.nepantla.ReproductorNepantla
import com.project.nepantla.bibliotecaCargada
import com.project.nepantla.mediaItemDe
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

internal fun fichaDe(c: Cancion, conId: Boolean) =
    Ficha(if (conId) c.id.toString() else null, c.titulo, c.artista, c.album, c.artistaAlbum, c.duracionMs, c.pista, c.disco)

// ---------- El anfitrión: el reproductor de este teléfono, manejado desde otro ----------
//
// Siempre el de este teléfono (ReproductorNepantla), aunque a su vez esté controlando a un tercero.
class TocadorAndroid(private val app: Context, private val temporales: TemporalesRed, private val alCambiar: () -> Unit) : Tocador {
    private val principal = Handler(Looper.getMainLooper())
    private val audio = app.getSystemService(AudioManager::class.java)

    // ----- Mientras alguien controla: el servicio vivo y pendientes de lo que cambia. En el hilo principal -----

    private var enlace: ListenableFuture<MediaController>? = null
    private var oido: ReproductorNepantla? = null
    private val oyente = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = alCambiar()
    }
    private val alCambiarModo: () -> Unit = { alCambiar() }
    private var volumenAntes = -1
    private val oyenteVolumen = object : ContentObserver(principal) {
        override fun onChange(propio: Boolean) { volumen().let { if (it != volumenAntes) { volumenAntes = it; alCambiar() } } }
    }

    fun sostener(si: Boolean) = principal.post {
        if (si == (enlace != null)) return@post
        if (si) {
            // Conectado a la sesión, Android no cierra PlaybackService aunque esté en pausa y la app no se vea
            enlace = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync().also { it.addListener({ alCambiar() }, ContextCompat.getMainExecutor(app)) }
            runCatching { app.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, oyenteVolumen) }
        } else {
            enlace?.let { MediaController.releaseFuture(it) }
            enlace = null
            soltar()
            runCatching { app.contentResolver.unregisterContentObserver(oyenteVolumen) }
        }
    }

    private fun soltar() { oido?.let { it.removeListener(oyente); it.alCambiarModo -= alCambiarModo }; oido = null }

    // En el hilo principal, con el reproductor. Recién abierto el servicio puede tardar un poco en existir
    internal fun <T> enPrincipal(que: (ReproductorNepantla) -> T): T {
        val limite = System.nanoTime() + 5_000_000_000
        while (true) {
            val f = CompletableFuture<Result<T>?>()
            principal.post {
                val r = ReproductorNepantla.activo?.get()
                if (r != null && r !== oido && enlace != null) { soltar(); oido = r; r.addListener(oyente); r.alCambiarModo += alCambiarModo }
                f.complete(r?.let { runCatching { que(it) } })
            }
            f.get(5, TimeUnit.SECONDS)?.let { return it.getOrThrow() }
            if (System.nanoTime() > limite) throw ErrorRemoto("SIN_REPRODUCTOR")
            Thread.sleep(100)
        }
    }

    // ----- La fila y su versión -----

    private var version = 0
    private var ids: List<String> = emptyList()

    private fun versionDe(r: ReproductorNepantla): Int {
        val ahora = r.itemsCola().map { it.mediaId }
        if (ahora != ids || version == 0) { ids = ahora; version++ }
        return version
    }

    override fun fila(): Pair<Int, List<Ficha>> = enPrincipal { r ->
        versionDe(r) to r.itemsCola().map { i ->
            val m = i.mediaMetadata
            Ficha(i.mediaId, limpiarTexto(m.title?.toString()), limpiarTexto(m.artist?.toString()), limpiarTexto(m.albumTitle?.toString()), m.albumArtist?.let { limpiarTexto(it.toString()) }, m.durationMs ?: 0, temporal = i.mediaId.toLongOrNull()?.let(temporales::esTemporal) == true)
        }
    }

    private fun volumen() = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0

    override fun estado(): EstadoControl = enPrincipal { r ->
        EstadoControl(
            version = versionDe(r), indice = r.currentMediaItemIndex.coerceAtLeast(0), posicionMs = r.currentPosition.coerceAtLeast(0), duracionMs = r.duration.coerceAtLeast(0),
            sonando = r.playWhenReady && r.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE,
            carga = when (r.playbackState) { Player.STATE_BUFFERING -> Carga.CARGANDO; Player.STATE_READY -> Carga.LISTO; Player.STATE_ENDED -> Carga.FIN; else -> Carga.NADA },
            modo = r.modo.name.lowercase(), mixta = r.shuffleModeEnabled, bloqueadas = r.bloqueadas, infinita = r.infinita,
            velocidad = r.playbackParameters.speed, volumen = volumen(), volumenMaximo = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0
        )
    }

    // ----- Las órdenes -----

    @Volatile private var indice: Pair<DatosBiblioteca, MismaCancion<Cancion>>? = null
    internal fun buscador(): MismaCancion<Cancion> {
        val datos = runBlocking { bibliotecaCargada(app) }
        // Solo cambia cuando cambia la biblioteca
        indice?.takeIf { it.first.porIdPropias === datos.porIdPropias }?.let { return it.second }
        // También las que comparte otro teléfono: suenan por la red. Las de aquí, primero
        return MismaCancion(datos.porIdPropias.values.sortedBy { it.id in datos.remotas }.map { it to fichaDe(it, conId = true) }).also { indice = datos to it }
    }

    override fun hacer(o: Orden, de: String): Int {
        if (o is Orden.Volumen) { cambiarVolumen(o.nivel); return 0 }
        val pedidas = when (o) { is Orden.Poner -> o.canciones; is Orden.Agregar -> o.canciones; else -> null }
        val halladas = pedidas?.let { p -> buscador().let { b -> p.map { b.buscar(it, conId = true) ?: it.id?.toLongOrNull()?.let(temporales::cancion) } } }?.let { l ->
            // Las que no están: prestadas, si el control las ofreció
            val faltan = l.indices.filter { l[it] == null && pedidas[it].presta != null }
            if (faltan.isEmpty()) l else temporales.tomar(de, faltan.map { pedidas[it].presta }).let { t -> l.toMutableList().also { m -> faltan.forEachIndexed { k, i -> m[i] = t[k] } } }
        }
        val items = halladas?.filterNotNull()?.map { mediaItemDe(it) }.orEmpty()
        if (o is Orden.Poner && halladas?.getOrNull(o.indice) == null || pedidas != null && items.isEmpty()) throw ErrorRemoto("NO_ESTA")
        enPrincipal { r ->
            fun misma(v: Int) { if (v != versionDe(r)) throw ErrorRemoto("CAMBIO") }
            val n = r.mediaItemCount
            when (o) {
                Orden.Tocar -> if (n > 0) { if (r.playbackState == Player.STATE_IDLE) r.prepare(); r.play() }
                Orden.Pausar -> r.pause()
                Orden.Parar -> { r.stop(); r.clearMediaItems() }
                Orden.Siguiente -> r.seekToNextMediaItem()
                Orden.Anterior -> r.seekToPreviousMediaItem()
                is Orden.Ir -> { misma(o.version); if (o.indice < n) r.seekTo(o.indice, o.ms) }
                is Orden.Poner -> { r.setMediaItems(items, halladas!!.take(o.indice).count { it != null }, o.ms); r.prepare() }
                is Orden.Agregar -> { misma(o.version); r.addMediaItems(o.en.coerceAtMost(n), items) }
                is Orden.Mover -> { misma(o.version); if (o.desde < o.hasta && o.hasta <= n && o.a <= n - (o.hasta - o.desde)) r.moveMediaItems(o.desde, o.hasta, o.a) }
                is Orden.Quitar -> { misma(o.version); if (o.desde < o.hasta && o.desde < n) r.removeMediaItems(o.desde, o.hasta.coerceAtMost(n)) }
                is Orden.Modo -> modoDe(o.modo)?.let(r::fijarModo)
                is Orden.Mixta -> r.shuffleModeEnabled = o.si
                is Orden.Infinita -> r.fijarInfinita(o.si)
                is Orden.Candado -> if ((r.bloqueadas > 0) != o.si) r.alternarCandado()
                is Orden.Volumen -> Unit // Arriba: no necesita el reproductor
            }
        }
        return (pedidas?.size ?: 0) - items.size
    }

    // Android puede no hacer caso y no decir nada: un volumen fijo, el límite para audífonos o, desde el 17, una app en segundo plano cuyo
    // servicio no empezó con ella a la vista. Se comprueba, para que el otro teléfono lo diga en vez de regresar la barra
    private fun cambiarVolumen(nivel: Int) {
        val a = audio ?: throw ErrorRemoto("VOLUMEN")
        val pedido = nivel.coerceAtMost(a.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        val obedecio = volumenObedecido(pedido, ::volumen, { a.setStreamVolume(AudioManager.STREAM_MUSIC, pedido, 0) }, Thread::sleep)
        Log.i("NepantlaRed", "Volumen pedido $pedido, quedó en ${volumen()}")
        if (!obedecio) {
            Log.w("NepantlaRed", "Android no cambió el volumen: pedido $pedido, sigue en ${volumen()}; fijo: ${a.isVolumeFixed}, servicio: ${ServicioRed.vivo}")
            throw ErrorRemoto("VOLUMEN")
        }
    }

    override fun portada(id: String): ByteArray? {
        val n = id.toLongOrNull() ?: return null
        // Solo de canciones de la biblioteca o de la fila
        if (n !in runBlocking { bibliotecaCargada(app) }.porIdPropias && enPrincipal { r -> r.itemsCola().none { it.mediaId == id } }) return null
        return portadaJpeg(app, n, 512)
    }
}

// Pone el volumen y mira si cambió. Aunque se quede a medio camino (el límite para audífonos), algo hizo
internal fun volumenObedecido(pedido: Int, leer: () -> Int, poner: () -> Unit, dormir: (Long) -> Unit): Boolean {
    val antes = leer()
    if (antes == pedido) return true
    poner()
    repeat(6) { if (leer() != antes) return true; dormir(50) }
    return leer() != antes
}

internal fun portadaJpeg(app: Context, id: Long, lado: Int): ByteArray? {
    val imagen = runBlocking { Caratulas.cargar(app, id, lado) }?.asAndroidBitmap() ?: return null
    return ByteArrayOutputStream().also { imagen.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
}

internal fun modoDe(clave: String): ModoRepeticion? = ModoRepeticion.entries.firstOrNull { it.name.lowercase() == clave }
