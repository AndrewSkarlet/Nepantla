package com.project.nepantla

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

// ---------- El video de una canción (Interfaz 0.22.0) ----------
//
// Un video junto a la canción y con su mismo nombre («Artista - Título.opus» y «Artista - Título.mp4») es suyo: el reproductor lo
// muestra mientras suena. El sonido sigue saliendo de la canción por Core, intacto, y del video solo se ven los cuadros: por eso
// no importa si trae audio o no. Lo decodifica el mismo de cover.mp4 (VideoPortada.kt), que aquí sigue a la música en vez de dar vueltas.

val EXTENSIONES_VIDEO = listOf("mp4", "webm", "mkv", "m4v")

// `cancion` y `nombre` son nombres de archivo. Una canción que ya es un video (mp4 con audio) no es su propio video
fun esVideoDeCancion(nombre: String, cancion: String): Boolean {
    val base = cancion.substringBeforeLast('.', "")
    return base.isNotEmpty() && extensionDeNombre(nombre) in EXTENSIONES_VIDEO && !nombre.equals(cancion, ignoreCase = true) &&
        nombre.substringBeforeLast('.').equals(base, ignoreCase = true) && !esVideoDePortada(nombre)
}

object VideosCancion {
    private val conocidos = ConcurrentHashMap<Long, Uri>()

    // Bloqueante (IO). Una pista de un .cue o de una ISO no tiene archivo propio, así que tampoco video
    fun de(context: Context, id: Long): Uri? = if (UrisCanciones.archivoDe(id) != id) null else
        conocidos.getOrPut(id) { PortadaCarpeta.videoDeCancion(context, id, UrisCanciones.de(id)) ?: Uri.EMPTY }.takeIf { it != Uri.EMPTY }

    fun olvidar() = conocidos.clear()
}

// El de la canción que suena. null también mientras se controla otro teléfono: la canción está allá
@Composable
fun rememberVideoDeCancion(estado: EstadoReproductor): Uri? {
    val context = LocalContext.current
    val id = estado.idActual.takeIf { estado.volumenRemoto == null }
    val video by produceState<Uri?>(null, id, VideosPortada.version) {
        value = null
        value = id?.let { withContext(Dispatchers.IO) { VideosCancion.de(context, it) } }
    }
    return video
}

// Por dónde va la música, para el hilo del video. La posición llega cuatro veces por segundo y con algo de vaivén: entre una y otra se
// calcula, y las diferencias chicas se corrigen de a poco para que el video no dé tirones.
class RelojDeVideo {
    private class Ancla(val us: Long, val ns: Long, val velocidad: Float, val sonando: Boolean)
    @Volatile private var ancla = Ancla(0, 0, 1f, false)

    val velocidad get() = ancla.velocidad

    fun posicionUs(ahoraNs: Long): Long = ancla.let { a ->
        if (!a.sonando) a.us
        // Con tope: si dejan de llegar posiciones, el video se detiene en vez de seguir solo
        else a.us + ((ahoraNs - a.ns).coerceIn(0, SIN_NOTICIAS_NS) / 1000 * a.velocidad).toLong()
    }

    fun fijar(posicionMs: Long, velocidad: Float, sonando: Boolean, ahoraNs: Long) {
        val dicha = posicionMs * 1000
        val prevista = posicionUs(ahoraNs)
        val sigueIgual = ancla.sonando && sonando && ancla.velocidad == velocidad
        val us = if (sigueIgual && abs(dicha - prevista) < VAIVEN_US) prevista + (dicha - prevista) / 8 else dicha
        ancla = Ancla(us, ahoraNs, velocidad, sonando)
    }

    private companion object {
        const val SIN_NOTICIAS_NS = 1_000_000_000L
        const val VAIVEN_US = 80_000L
    }
}

// Si conviene saltar a `pos` en vez de esperar o de correr para alcanzarla. `visto`: el último cuadro decodificado
fun hayQueSaltar(posUs: Long, vistoUs: Long, desdeElSaltoNs: Long): Boolean =
    // Atrás no se puede ir sin saltar. Adelante, primero se deja que alcance: un salto cae en el cuadro clave anterior y también hay que correr
    posUs < vistoUs - 500_000 || posUs > vistoUs + 1_500_000 && desdeElSaltoNs > 2_000_000_000L

// Cuánto se encoge el video (ya deformado al tamaño de la vista) para que se vea entero, sin deformarse
fun escalaParaCaber(ancho: Int, alto: Int, anchoVista: Int, altoVista: Int): Pair<Float, Float> {
    if (ancho <= 0 || alto <= 0 || anchoVista <= 0 || altoVista <= 0) return 1f to 1f
    val escala = minOf(anchoVista.toFloat() / ancho, altoVista.toFloat() / alto)
    return ancho * escala / anchoVista to alto * escala / altoVista
}

// Uno vertical llena la pantalla aunque pierda un poco de las orillas; si se perdería mucho (uno horizontal), se ve entero
fun escalaDeVideoMusical(ancho: Int, alto: Int, anchoVista: Int, altoVista: Int): Pair<Float, Float> {
    val lleno = escalaParaLlenar(ancho, alto, anchoVista, altoVista)
    return if (maxOf(lleno.first, lleno.second) <= RECORTE_MAXIMO) lleno else escalaParaCaber(ancho, alto, anchoVista, altoVista)
}

// Se ve al menos el 70 % del video: uno de 9:16 cabe así en cualquier teléfono de hoy
private const val RECORTE_MAXIMO = 1f / 0.7f

@Composable
fun VideoDeCancion(video: Uri, estado: EstadoReproductor, modifier: Modifier = Modifier, alMedir: (IntSize) -> Unit) {
    val reloj = remember(video) { RelojDeVideo() }
    LaunchedEffect(reloj) {
        snapshotFlow { Triple(estado.progreso, estado.reproduciendo, estado.velocidad) }.collect { (progreso, sonando, velocidad) ->
            reloj.fijar(tiempoTranscurrido(estado.duracionMs, progreso, estado.posicionMs), velocidad, sonando, SystemClock.elapsedRealtimeNanos())
        }
    }
    VideoDePortada(video, modifier.fillMaxSize(), reloj = reloj, alMedir = alMedir)
}
