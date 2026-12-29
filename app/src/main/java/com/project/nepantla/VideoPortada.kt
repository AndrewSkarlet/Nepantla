package com.project.nepantla

import androidx.compose.ui.draw.clipToBounds
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.mutableIntStateOf
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

// ---------- cover.mp4: la portada animada (Interfaz 1.2.0 #16) ----------
//
// Si en la carpeta del álbum hay un cover.mp4, el Álbum y el Reproductor lo muestran en bucle en lugar de la portada; si
// no, o con «Animaciones» apagadas, la portada de siempre.
//
// Se decodifica SOLO la pista de video, a mano: MediaPlayer abriría también una salida de audio, y eso puede cambiarle la
// ruta o la frecuencia a la música. Hay un único decodificador para toda la app: dibuja en la última pantalla que lo pidió
// y al cerrarla vuelve a la anterior sin perder el punto, así que Álbum y Reproductor van a la par.

const val NOMBRE_VIDEO_PORTADA = "cover.mp4"

fun esVideoDePortada(nombre: String): Boolean = nombre.equals(NOMBRE_VIDEO_PORTADA, ignoreCase = true)

// Cuánto se estira el video (ya deformado al tamaño de la vista) para llenarla sin deformarse: recorta lo que sobra
fun escalaParaLlenar(ancho: Int, alto: Int, anchoVista: Int, altoVista: Int): Pair<Float, Float> {
    if (ancho <= 0 || alto <= 0 || anchoVista <= 0 || altoVista <= 0) return 1f to 1f
    val escala = maxOf(anchoVista.toFloat() / ancho, altoVista.toFloat() / alto)
    return ancho * escala / anchoVista to alto * escala / altoVista
}

// Qué hacer con el cuadro que ya está decodificado
enum class PasoVideo { ESPERAR, DIBUJAR, SALTAR }

// La vista toma UN cuadro cada vez que se dibuja. Si la interfaz se atora (al poner una canción cambian los colores, aparece
// el mini reproductor…) y se le siguen mandando, se quedan formados, el decodificador se queda sin dónde escribir y el video
// se congela. Por eso el siguiente solo se manda cuando ya tomó el anterior; si no llega a tiempo, se salta.
fun pasoDelCuadro(faltaMs: Long, anteriorTomado: Boolean): PasoVideo = when {
    faltaMs > 2 -> PasoVideo.ESPERAR
    anteriorTomado -> PasoVideo.DIBUJAR
    faltaMs > -ESPERA_POR_LA_VISTA_MS -> PasoVideo.ESPERAR
    else -> PasoVideo.SALTAR
}

// Más o menos un cuadro de un video de 30 por segundo
private const val ESPERA_POR_LA_VISTA_MS = 30L

// Los tiempos siguen creciendo de una vuelta a otra; dentro del video, la posición es el resto
fun posicionEnBucle(tiempoUs: Long, duracionUs: Long): Long = if (duracionUs <= 0) 0 else tiempoUs.mod(duracionUs)

// Desde Android 13 los videos tienen su propio permiso; antes basta con el de almacenamiento, que ya se pide
fun faltaPermisoDeVideo(context: Context): Boolean = Build.VERSION.SDK_INT >= 33 &&
    context.checkSelfPermission(android.Manifest.permission.READ_MEDIA_VIDEO) != PackageManager.PERMISSION_GRANTED

// Dónde está el video de cada canción. Se recuerda también que no hay (hasta que se actualice la biblioteca)
object VideosPortada {
    private val conocidos = ConcurrentHashMap<Long, Uri>()
    // Cambia cuando hay que volver a buscar
    var version by mutableIntStateOf(0)
        private set
    private var conPermiso: Boolean? = null

    // Al volver a la app: el permiso se pudo dar o quitar en los ajustes de Android
    fun alAbrir(context: Context) {
        val ahora = !faltaPermisoDeVideo(context)
        if (conPermiso != null && conPermiso != ahora) olvidar()
        conPermiso = ahora
    }

    fun enMemoria(id: Long): Uri? = conocidos[UrisCanciones.archivoDe(id)]?.takeIf { it != Uri.EMPTY }

    // Bloqueante (IO)
    fun de(context: Context, id: Long): Uri? = UrisCanciones.archivoDe(id).let { de ->
        conocidos.getOrPut(de) { PortadaCarpeta.video(context, de, UrisCanciones.de(de)) ?: Uri.EMPTY }.takeIf { it != Uri.EMPTY }
    }

    fun olvidar() { conocidos.clear(); VideosCancion.olvidar(); version++ }
}

@Composable
fun rememberVideoPortada(id: Long?): Uri? {
    val context = LocalContext.current
    val animar = PreferenciasVisuales.animaciones && EscalaAnimaciones.scaleFactor > 0f
    val video by produceState(id?.let { VideosPortada.enMemoria(it) }, id, VideosPortada.version) {
        value = id?.let { withContext(Dispatchers.IO) { VideosPortada.de(context, it) } }
    }
    return video.takeIf { animar }
}

// Transparente hasta que hay un cuadro: debajo va la portada. Con la app fuera de la vista no se decodifica nada.
// `alCubrir`: true cuando ya tapa por completo lo de abajo, que entonces no hace falta dibujar (Modifier.salvo)
// `reloj`: con él sigue a la música (VideoCancion.kt); sin él, da vueltas
@Composable
fun VideoDePortada(video: Uri, modifier: Modifier = Modifier, reloj: RelojDeVideo? = null, alMedir: (IntSize) -> Unit = {}, alCubrir: (Boolean) -> Unit = {}) {
    val estado by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    if (!estado.isAtLeast(Lifecycle.State.STARTED)) return
    key(video) {
        var tamano by remember { mutableStateOf<IntSize?>(null) }
        val avisar by rememberUpdatedState(alCubrir)
        val medir by rememberUpdatedState(alMedir)
        val opacidad by animateFloatAsState(if (tamano != null) 1f else 0f, tween(350), label = "videoPortada") { if (it == 1f) avisar(true) }
        DisposableEffect(Unit) { onDispose { avisar(false) } }
        AndroidView(
            factory = { c -> VistaDeVideo(c, video, reloj) { ancho, alto -> IntSize(ancho, alto).let { tamano = it; medir(it) } } },
            // Lo que sobra al llenar la vista se recorta: la TextureView lo dibujaría por fuera
            modifier = modifier.clipToBounds().graphicsLayer { alpha = opacidad }
        )
    }
}

// La portada que está debajo del video deja de dibujarse cuando ya no se ve: su orilla asomaba arriba como una línea clara
// al mover la pantalla
fun Modifier.salvo(tapada: () -> Boolean): Modifier = drawWithContent { if (!tapada()) drawContent() }

// Se funde con el fondo hacia abajo, como la portada del reproductor
// `encogida`, de 0 a 1: al volverse galleta en la fila ya no hay fondo con el cual fundirse, y la orilla se vuelve a ver entera
fun Modifier.desvanecerAbajo(desde: Float = 0.62f, hasta: Float = 1f, encogida: () -> Float = { 0f }): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(Brush.verticalGradient(0f to Color.Black, desde to Color.Black, hasta to Color.Black.copy(alpha = encogida().coerceIn(0f, 1f))), blendMode = BlendMode.DstIn)
    }

private class VistaDeVideo(context: Context, private val video: Uri, private val reloj: RelojDeVideo?, private val alVerse: (Int, Int) -> Unit) :
    TextureView(context), TextureView.SurfaceTextureListener {
    private var surface: Surface? = null
    private var ancho = 0
    private var alto = 0

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    private fun ajustar() {
        val (x, y) = if (reloj != null) escalaDeVideoMusical(ancho, alto, width, height) else escalaParaLlenar(ancho, alto, width, height)
        // Un poco más grande: la última fila de pixeles de un video se mezcla con lo de afuera y se ve como una línea
        setTransform(Matrix().apply { setScale(x * SOBRANTE, y * SOBRANTE, width / 2f, height / 2f) })
    }

    override fun onSurfaceTextureAvailable(textura: SurfaceTexture, w: Int, h: Int) {
        val s = Surface(textura).also { surface = it }
        MotorVideoPortada.mostrar(context, video, s, reloj) { a, b ->
            // Llega del hilo del video
            post { ancho = a; alto = b; ajustar(); alVerse(a, b) }
        }
    }

    override fun onSurfaceTextureSizeChanged(textura: SurfaceTexture, w: Int, h: Int) = ajustar()
    override fun onSurfaceTextureUpdated(textura: SurfaceTexture) { surface?.let(MotorVideoPortada::tomado) }

    // Se libera cuando el decodificador ya no la usa
    override fun onSurfaceTextureDestroyed(textura: SurfaceTexture): Boolean {
        val s = surface ?: return true
        surface = null
        MotorVideoPortada.soltar(s) { s.release(); textura.release() }
        return false
    }

    private companion object { const val SOBRANTE = 1.01f }
}

// El único decodificador. Todo pasa en su hilo: no hace falta ningún candado
private object MotorVideoPortada {
    private class Salida(val video: Uri, val surface: Surface, val reloj: RelojDeVideo?, val alPrimerCuadro: (Int, Int) -> Unit) { var avisada = false }

    private val manos by lazy { Handler(HandlerThread("nepantla-video", Process.THREAD_PRIORITY_DISPLAY).apply { start() }.looper) }
    private lateinit var app: Context
    private val salidas = ArrayList<Salida>() // la última es la que se ve encima
    private var actual: DecodificadorVideo? = null
    private val puntos = HashMap<Uri, Long>() // dónde se quedó cada video
    private var fallos = 0
    private const val INTENTOS = 3

    fun mostrar(context: Context, video: Uri, surface: Surface, reloj: RelojDeVideo?, alPrimerCuadro: (Int, Int) -> Unit) {
        val aplicacion = context.applicationContext
        manos.post { app = aplicacion; fallos = 0; salidas += Salida(video, surface, reloj, alPrimerCuadro); acomodar() }
    }

    // La vista ya tomó el último cuadro
    fun tomado(surface: Surface) { manos.post { actual?.takeIf { it.surface === surface }?.tomado() } }

    fun soltar(surface: Surface, despues: () -> Unit) {
        manos.post { salidas.removeAll { it.surface === surface }; acomodar(); despues() }
    }

    private fun acomodar() {
        val arriba = salidas.lastOrNull()
        val d = actual
        if (d != null && d.video == arriba?.video && d.reloj === arriba.reloj) {
            if (d.surface === arriba.surface || d.cambiarSalida(arriba.surface)) return
        }
        cerrar()
        if (arriba == null) return
        // Un archivo que no se puede abrir deja la portada normal, que está debajo
        actual = runCatching { DecodificadorVideo(app, arriba.video, arriba.surface, if (arriba.reloj != null) 0L else puntos[arriba.video] ?: 0L, arriba.reloj) }
            .onFailure { android.util.Log.w("NepantlaVideo", "No se pudo abrir el video", it) }.getOrNull()
        if (actual != null) manos.post(paso)
    }

    private fun cerrar() {
        manos.removeCallbacks(paso)
        actual?.let {
            if (puntos.size > 50) puntos.clear()
            puntos[it.video] = it.posicionUs
            it.cerrar()
        }
        actual = null
    }

    private val paso: Runnable = object : Runnable {
        override fun run() {
            val d = actual ?: return
            val espera = runCatching { d.paso() }.getOrElse {
                android.util.Log.w("NepantlaVideo", "Se detuvo el video", it)
                cerrar()
                // Android le puede quitar el decodificador a una app: se vuelve a abrir donde iba
                if (fallos++ < INTENTOS) manos.postDelayed({ if (actual == null) acomodar() }, 500)
                return
            }
            if (d.dibujados > 0) salidas.lastOrNull()?.takeIf { !it.avisada && it.surface === d.surface }?.let { it.avisada = true; it.alPrimerCuadro(d.ancho, d.alto) }
            manos.postDelayed(this, espera)
        }
    }
}

// Un video sobre una Surface, de un solo hilo. Sin reloj: en bucle, desde `desdeUs`. Con él: el cuadro que toque a lo que suena
private class DecodificadorVideo(context: Context, val video: Uri, surface: Surface, private val desdeUs: Long, val reloj: RelojDeVideo?) {
    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var duracionUs = 0L
    private var ultimoUs = 0L          // el tiempo más alto de esta vuelta
    private var vueltasUs = 0L         // lo que suman las vueltas anteriores
    private var pendiente = -1         // un cuadro ya decodificado al que aún no le toca
    private var inicioNs = 0L          // reloj − tiempo del video; 0 = se fija con el próximo cuadro
    private var mandadoNs = 0L         // cuándo se mandó el último cuadro
    private var tomado = true          // si la vista ya lo tomó
    private var insistio = false       // sin respuesta en un segundo se manda uno más, y ya
    // Solo con reloj
    private var vistoUs = 0L           // el último cuadro decodificado
    private var saltoNs = 0L           // cuándo se saltó por última vez
    private var fin = false            // ya se le dio todo el archivo

    var surface: Surface = surface
        private set
    var ancho = 0
        private set
    var alto = 0
        private set
    // En esta salida
    var dibujados = 0
        private set
    var posicionUs = desdeUs
        private set

    init {
        var creado: MediaCodec? = null
        try {
            extractor.setDataSource(context, video, null)
            val pista = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            extractor.selectTrack(pista)
            val formato = extractor.getTrackFormat(pista)
            duracionUs = if (formato.containsKey(MediaFormat.KEY_DURATION)) formato.getLong(MediaFormat.KEY_DURATION) else 0L
            val acostado = formato.containsKey(MediaFormat.KEY_ROTATION) && formato.getInteger(MediaFormat.KEY_ROTATION) % 180 != 0
            val (w, h) = formato.getInteger(MediaFormat.KEY_WIDTH) to formato.getInteger(MediaFormat.KEY_HEIGHT)
            ancho = if (acostado) h else w
            alto = if (acostado) w else h
            if (reloj != null) {
                saltoNs = SystemClock.elapsedRealtimeNanos()
                vistoUs = reloj.posicionUs(saltoNs)
            }
            maxOf(desdeUs, vistoUs).let { if (it > 0) extractor.seekTo(it, MediaExtractor.SEEK_TO_PREVIOUS_SYNC) }
            creado = MediaCodec.createDecoderByType(formato.getString(MediaFormat.KEY_MIME)!!)
            creado.configure(formato, surface, null, 0)
            creado.start()
            codec = creado
        } catch (e: Throwable) {
            creado?.release()
            extractor.release()
            throw e
        }
    }

    fun cambiarSalida(nueva: Surface): Boolean = runCatching { codec.setOutputSurface(nueva); surface = nueva; dibujados = 0; tomado() }.isSuccess

    fun tomado() { tomado = true; insistio = false }

    // Hace lo que toque ahora y devuelve en cuántos ms volver
    fun paso(): Long {
        if (reloj != null) return pasoConReloj(reloj)
        while (alimentar()) Unit
        if (pendiente < 0) pendiente = codec.dequeueOutputBuffer(info, 0)
        if (pendiente < 0) return 5
        // Al reanudar se decodifica desde el cuadro clave anterior: lo de antes del punto no se dibuja
        if (info.presentationTimeUs < desdeUs) { entregar(null); return 0 }
        val ahora = SystemClock.elapsedRealtimeNanos()
        val tiempoNs = info.presentationTimeUs * 1000
        // Primer cuadro, o se quedó muy atrás (el teléfono estuvo ocupado): se sigue desde aquí, sin correr para alcanzar
        if (inicioNs == 0L || ahora - (inicioNs + tiempoNs) > ATRASO_MAXIMO_NS) inicioNs = ahora - tiempoNs
        val falta = (inicioNs + tiempoNs - ahora) / 1_000_000
        insistir(ahora)
        when (pasoDelCuadro(falta, tomado)) {
            PasoVideo.ESPERAR -> return falta.coerceAtLeast(3)
            PasoVideo.SALTAR -> entregar(null)
            PasoVideo.DIBUJAR -> dibujar(ahora)
        }
        posicionUs = posicionEnBucle(tiempoNs / 1000, duracionUs)
        return 1
    }

    private fun insistir(ahora: Long) { if (!tomado && !insistio && ahora - mandadoNs > SIN_RESPUESTA_NS) { tomado = true; insistio = true } }
    private fun dibujar(ahora: Long) { entregar(System.nanoTime()); dibujados++; tomado = false; mandadoNs = ahora }

    // En pausa el reloj no avanza, y el siguiente cuadro espera. Nunca más de un momento: pueden mover la barra
    private fun pasoConReloj(reloj: RelojDeVideo): Long {
        val ahora = SystemClock.elapsedRealtimeNanos()
        // El video puede durar menos que la canción: se queda en su último cuadro
        val pos = reloj.posicionUs(ahora).let { if (duracionUs > 0) it.coerceAtMost(duracionUs - 2 * CUADRO_US) else it }.coerceAtLeast(0)
        if (hayQueSaltar(pos, vistoUs, ahora - saltoNs)) {
            pendiente = -1
            codec.flush() // devuelve también el cuadro que estaba pendiente
            extractor.seekTo(pos, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            fin = false; tomado = true; insistio = false
            vistoUs = pos; saltoNs = ahora
        }
        while (!fin && alimentar()) Unit
        if (pendiente < 0) {
            pendiente = codec.dequeueOutputBuffer(info, 0)
            if (pendiente < 0) return if (fin) ESPERA_MAXIMA_MS else 5
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { entregar(null); return ESPERA_MAXIMA_MS }
            vistoUs = info.presentationTimeUs
        }
        val falta = ((info.presentationTimeUs - pos) / 1000 / reloj.velocidad).toLong()
        // Después de saltar llegan primero los del cuadro clave para acá: se pasan sin verse
        if (falta < -ATRASO_VISIBLE_MS) { entregar(null); return 0 }
        insistir(ahora)
        when (pasoDelCuadro(falta, tomado)) {
            PasoVideo.ESPERAR -> return falta.coerceIn(3, ESPERA_MAXIMA_MS)
            PasoVideo.SALTAR -> entregar(null)
            PasoVideo.DIBUJAR -> dibujar(ahora)
        }
        return 1
    }

    private fun entregar(cuandoNs: Long?) {
        if (cuandoNs == null) codec.releaseOutputBuffer(pendiente, false) else codec.releaseOutputBuffer(pendiente, cuandoNs)
        pendiente = -1
    }

    // Al llegar al final se sigue por el principio con los tiempos corridos: el bucle no tiene corte
    private fun alimentar(): Boolean {
        val i = codec.dequeueInputBuffer(0)
        if (i < 0) return false
        val bufer = codec.getInputBuffer(i)!!
        var n = extractor.readSampleData(bufer, 0)
        if (n < 0 && reloj != null) {
            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            fin = true
            return false
        }
        if (n < 0) {
            if (duracionUs <= ultimoUs) duracionUs = ultimoUs + CUADRO_US
            vueltasUs += duracionUs
            extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            n = extractor.readSampleData(bufer, 0)
            check(n >= 0) { "sin cuadros" }
        }
        ultimoUs = maxOf(ultimoUs, extractor.sampleTime)
        codec.queueInputBuffer(i, 0, n, vueltasUs + extractor.sampleTime, 0)
        extractor.advance()
        return true
    }

    fun cerrar() {
        runCatching { codec.stop() }
        codec.release()
        extractor.release()
    }

    private companion object {
        const val CUADRO_US = 33_333L
        const val ATRASO_MAXIMO_NS = 150_000_000L
        const val SIN_RESPUESTA_NS = 1_000_000_000L
        const val ESPERA_MAXIMA_MS = 40L
        const val ATRASO_VISIBLE_MS = 100L
    }
}
