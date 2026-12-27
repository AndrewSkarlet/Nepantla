package com.project.nepantla

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.text.style.TextAlign
import android.media.MediaFormat
import android.media.MediaExtractor
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

// ---------- Piezas comunes de los submenús ----------

// Color de las tarjetas, distinto del fondo en los dos modos: de noche, más claro; de día,
// más oscuro (en blanco sobre un fondo casi blanco no se veían)
@Composable
fun colorTarjeta(): Color {
    val c = MaterialTheme.colorScheme
    return if (c.onSurface.luminance() > 0.5f) c.surfaceContainerHighest else c.surfaceContainerHigh
}

// Lo que va encima de una tarjeta (p. ej. las opciones sin elegir de un selector)
@Composable
fun colorSobreTarjeta(): Color {
    val c = MaterialTheme.colorScheme
    return if (c.onSurface.luminance() > 0.5f) c.surfaceContainerHigh else c.surfaceContainerLowest
}

// Forma de una tarjeta dentro de un grupo: exteriores 24 dp, interiores 4 dp, o lo que diga el tema
fun formaEnGrupo(i: Int, total: Int, exterior: Dp = esquina(24), interior: Dp = esquina(4)): RoundedCornerShape {
    val arriba = if (i == 0) exterior else interior
    val abajo = if (i == total - 1) exterior else interior
    return RoundedCornerShape(topStart = arriba, topEnd = arriba, bottomStart = abajo, bottomEnd = abajo)
}

@Composable
fun TituloHoja(titulo: String, subtitulo: String? = null) {
    Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 14.dp)) {
        Text(titulo, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        subtitulo?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---------- Tarjetas agrupadas Expressive ----------

data class TarjetaOpcion(
    val texto: String,
    @param:DrawableRes val icono: Int,
    val subtitulo: String? = null,
    @param:DrawableRes val iconoFinal: Int? = R.drawable.ic_chevron_right,
    // false: se ve atenuada y no responde (p. ej. «Próximamente»)
    val habilitada: Boolean = true,
    val onClick: () -> Unit
)

@Composable
fun GrupoTarjetas(
    opciones: List<TarjetaOpcion>,
    separacion: Dp = 3.dp,
    rellenoVertical: Dp = 16.dp
) {
    Column(verticalArrangement = Arrangement.spacedBy(separacion)) {
        opciones.forEachIndexed { i, o ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(formaEnGrupo(i, opciones.size))
                    .background(colorTarjeta())
                    .clickable(enabled = o.habilitada, onClick = o.onClick)
                    .graphicsLayer { alpha = if (o.habilitada) 1f else 0.38f }
                    .padding(horizontal = 18.dp, vertical = rellenoVertical)
            ) {
                Icon(painterResource(o.icono), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Text(o.texto, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    o.subtitulo?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                o.iconoFinal?.let {
                    Spacer(Modifier.width(8.dp))
                    Icon(painterResource(it), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

// ---------- Submenú "Salida de audio" ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaSalidaAudio(onCerrar: () -> Unit) {
    val context = LocalContext.current
    HojaConTitulo("Salida de audio", onCerrar = onCerrar) {
        GrupoTarjetas(
            listOf(
                TarjetaOpcion("Este dispositivo y Bluetooth", R.drawable.ic_smartphone) {
                    onCerrar()
                    abrirSalidaDeAudio(context)
                },
                TarjetaOpcion("Transmitir a TV", R.drawable.ic_cast, subtitulo = "Dispositivos Google Cast en la misma red Wi-Fi") {
                    onCerrar()
                    try {
                        context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e: Exception) {
                        Toast.makeText(context, "Tu teléfono no tiene ajustes de transmisión", Toast.LENGTH_SHORT).show()
                    }
                },
                TarjetaOpcion("Otras TV y bocinas", R.drawable.ic_speaker, subtitulo = "Dispositivos DLNA y FCast en la misma red Wi-Fi") {
                    onCerrar()
                    Toast.makeText(context, "La transmisión DLNA y FCast llegará pronto", Toast.LENGTH_SHORT).show()
                }
            )
        )
    }
}

enum class DialogoReproductor { DETALLES, INFO_AUDIO, TEMPORIZADOR, VELOCIDAD, FILA }

// ---------- Temporizador de apagado ----------

// Pausa la música al acabarse el tiempo, o al terminar la canción actual
object Temporizador {
    var finEnMs by mutableStateOf<Long?>(null)
        private set
    // Id de la canción que sonaba al elegir "Fin de la canción" (null = no aplica)
    var alTerminarCancion by mutableStateOf<Long?>(null)
        private set
    // El reproductor: la siguiente entra sin crossfade mientras esté puesto (y con él al quitarlo)
    var alCambiarFinal: (() -> Unit)? = null
    private var trabajo: Job? = null
    private val alcance = CoroutineScope(Dispatchers.Main)

    private fun marcar(id: Long?) {
        if (id == alTerminarCancion) return
        alTerminarCancion = id
        alCambiarFinal?.invoke()
    }

    fun programar(minutos: Int, pausar: () -> Unit) {
        cancelar()
        finEnMs = System.currentTimeMillis() + minutos * 60_000L
        trabajo = alcance.launch {
            delay(minutos * 60_000L)
            pausar()
            finEnMs = null
        }
    }

    fun alFinal(idActual: Long?) {
        trabajo?.cancel()
        finEnMs = null
        marcar(idActual)
    }

    fun cancelar() = alFinal(null)

    fun descripcion(): String? {
        val fin = finEnMs
        return when {
            alTerminarCancion != null -> "Al terminar la canción"
            fin != null -> "Quedan unos ${((fin - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0) + 1} min"
            else -> null
        }
    }
}

// Calla lo que suene al cumplirse, sea la música o la radio. `idActual` null = suena la radio, que no tiene «fin de la canción»
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaTemporizador(idActual: Long?, pausarMusica: () -> Unit, onCerrar: () -> Unit) {
    val context = LocalContext.current
    val activo = Temporizador.finEnMs != null || Temporizador.alTerminarCancion != null
    HojaConTitulo("Temporizador de apagado", Temporizador.descripcion()?.let { "Activo · $it" }, onCerrar = onCerrar) {
        val opciones = listOf(15, 30, 45, 60).map { min ->
            TarjetaOpcion("$min minutos", R.drawable.ic_timer, iconoFinal = null) {
                Temporizador.programar(min) { pausarMusica(); if (Radio.fuente.ahora.value.estado.activa) Radio.fuente.pausar() }
                Toast.makeText(context, "${if (idActual == null) "La radio" else "La música"} se pausará en $min minutos", Toast.LENGTH_SHORT).show()
                onCerrar()
            }
        } + (if (idActual != null) listOf(TarjetaOpcion("Fin de la canción", R.drawable.ic_nota, iconoFinal = null) {
            Temporizador.alFinal(idActual)
            Toast.makeText(context, "La música se pausará al terminar esta canción", Toast.LENGTH_SHORT).show()
            onCerrar()
        }) else emptyList()) + (if (activo) listOf(
            TarjetaOpcion("Desactivar temporizador", R.drawable.ic_close, iconoFinal = null) {
                Temporizador.cancelar()
                onCerrar()
            }
        ) else emptyList())
        GrupoTarjetas(opciones, rellenoVertical = 18.dp)
    }
}

// ---------- Detalles ----------

// Todo lo que Android sabe del archivo (lo que no venga en las etiquetas no se muestra)
private suspend fun leerDetalles(context: Context, cancion: Cancion, info: InfoAudio?, duracionMs: Long): List<Pair<String, String>> =
    withContext(Dispatchers.IO) {
        val filas = mutableListOf<Pair<String, String?>>()
        filas += "Título" to cancion.titulo
        filas += "Artista" to cancion.artista
        filas += "Álbum" to cancion.album
        val mmr = MediaMetadataRetriever()
        var loAbreAndroid = false
        try {
            mmr.setDataSource(context, cancion.uri)
            loAbreAndroid = true
            fun meta(clave: Int) = try { mmr.extractMetadata(clave)?.trim()?.takeIf { it.isNotEmpty() } } catch (_: Exception) { null }
            filas += "Artista del álbum" to meta(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
            filas += "Género" to meta(MediaMetadataRetriever.METADATA_KEY_GENRE)
            filas += "Compositor" to meta(MediaMetadataRetriever.METADATA_KEY_COMPOSER)
            filas += "Fecha" to (meta(MediaMetadataRetriever.METADATA_KEY_DATE)?.let { formatoFecha(it) } ?: meta(MediaMetadataRetriever.METADATA_KEY_YEAR))
            // Las de un disco en un solo archivo van abajo: las del archivo son de todo el disco
            if (cancion.tramo == null) {
                filas += "Pista #" to meta(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.substringBefore('/')
                filas += "Disco #" to meta(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)?.substringBefore('/')
            }
            filas += "Formato" to info?.formato
            filas += "Códec" to meta(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.substringAfter('/')
            filas += "Frecuencia de muestreo" to info?.tasaHz?.let { textoKhz(it) }
            filas += "Profundidad de bits" to info?.bits?.let { "$it-bit" }
            filas += "Tasa de bits" to meta(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { "${it / 1000} kbps" }
            if (cancion.tramo == null) filas += "Duración" to duracionMs.takeIf { it > 0 }?.let { textoDuracion(it) }
        } catch (_: Exception) {
        } finally {
            try { mmr.release() } catch (_: Exception) {}
        }
        // La ISO de un SACD, DSD, APE…: Android no sabe abrirlos, y lo que dicen lo lee Core
        if (!loAbreAndroid) MotorNepantla.metadatos(context, cancion.uri)?.let { m ->
            filas += "Artista del álbum" to m.textoONulo("artista_album")
            filas += "Género" to m.textoONulo("genero")
            filas += "Fecha" to m.textoONulo("anio")
            if (cancion.tramo == null) {
                filas += "Pista #" to m.largoONulo("pista")?.toString()
                filas += "Disco #" to m.largoONulo("disco")?.toString()
            }
            filas += "Medio" to m.textoONulo("medio")
            filas += "Formato" to (info?.formato ?: m.textoONulo("codec"))
            filas += "Canales" to m.largoONulo("canales")?.let { when (it) { 1L -> "Mono"; 2L -> "Estéreo"; else -> "$it canales" } }
            if (cancion.tramo == null) filas += "Duración" to duracionMs.takeIf { it > 0 }?.let { textoDuracion(it) }
        }
        if (cancion.tramo != null) {
            filas += "Pista #" to cancion.pista.takeIf { it > 0 }?.toString()
            filas += "Disco #" to cancion.disco.takeIf { it > 0 }?.toString()
            filas += "Duración" to duracionMs.takeIf { it > 0 }?.let { textoDuracion(it) }
            filas += "Archivo" to "El disco entero está en un solo archivo" + rutaLegible(cancion.ruta)?.let { ": ${it.substringAfterLast('/')}" }.orEmpty()
        }
        // Tamaño y ubicación, desde la biblioteca de Android
        try {
            val uri = cancion.uri
            context.contentResolver.query(uri, arrayOf(MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATA), null, null, null)?.use {
                if (it.moveToFirst()) {
                    val bytes = it.getLong(0)
                    if (bytes > 0) filas += "Tamaño" to String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
                    filas += "Ubicación" to it.getString(1)
                }
            }
        } catch (_: Exception) {
        }
        filas.mapNotNull { (k, v) -> v?.let { k to it } }
    }

private fun formatoFecha(crudo: String): String {
    // Android suele dar "20261008T000000.000Z": se muestra como 2026-10-08
    val digitos = crudo.takeWhile { it.isDigit() }
    return if (digitos.length >= 8) "${digitos.substring(0, 4)}-${digitos.substring(4, 6)}-${digitos.substring(6, 8)}" else crudo
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaDetalles(cancion: Cancion?, info: InfoAudio?, duracionMs: Long, onCerrar: () -> Unit) {
    val context = LocalContext.current
    val filas by produceState(initialValue = emptyList<Pair<String, String>>(), cancion?.id) {
        value = cancion?.let { leerDetalles(context, it, info, duracionMs) } ?: emptyList()
    }
    HojaConTitulo("Detalles", cancion?.let { "${it.titulo} · ${it.artista}" }, onCerrar = onCerrar) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            filas.forEachIndexed { i, (etiqueta, valor) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(formaEnGrupo(i, filas.size))
                        .background(colorTarjeta())
                        .padding(horizontal = 18.dp, vertical = 16.dp)
                ) {
                    Text(
                        etiqueta,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(120.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(valor, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

// ---------- Información de audio (se abre al tocar la insignia de calidad) ----------

private class SeccionInfo(val titulo: String, val filas: List<Pair<String, String>>)

private suspend fun leerInfoAudio(context: Context, cancion: Cancion, info: InfoAudio, duracionMs: Long): List<SeccionInfo> =
    withContext(Dispatchers.IO) {
        var canales: Int? = null
        try {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, cancion.uri, null)
                for (i in 0 until extractor.trackCount) {
                    val f = extractor.getTrackFormat(i)
                    if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") != true) continue
                    if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) canales = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    break
                }
            } finally {
                extractor.release()
            }
        } catch (_: Exception) {
        }
        var bitsPorSegundo: Long? = null
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, cancion.uri)
            bitsPorSegundo = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
        } catch (_: Exception) {
        } finally {
            try { mmr.release() } catch (_: Exception) {}
        }
        var bytes = 0L
        var carpeta: String? = null
        try {
            context.contentResolver.query(cancion.uri, arrayOf(MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATA), null, null, null)?.use {
                if (it.moveToFirst()) {
                    bytes = it.getLong(0)
                    carpeta = it.getString(1)?.substringBeforeLast('/')
                        ?.replace(Regex("^/storage/emulated/\\d+"), "Almacenamiento interno")
                }
            }
        } catch (_: Exception) {
        }
        // WavPack y DSD: Android no los abre, la tasa sale del tamaño y la duración
        if (bitsPorSegundo == null && bytes > 0 && duracionMs > 0) bitsPorSegundo = bytes * 8_000 / duracionMs

        val bits = info.bits
        val tasa = info.tasaHz
        // Tasa del audio sin comprimir (solo sin pérdida y con datos completos; en DSD no aplica)
        val sinComprimir = if (bits != null && tasa != null && canales != null && info.categoria != CategoriaCalidad.DSD) {
            tasa.toLong() * bits * canales!!
        } else null
        fun kbps(v: Long) = String.format(Locale.US, "%,d kbps", v / 1000)
        val calidad = when (info.categoria) {
            CategoriaCalidad.LOSSY -> "Con pérdida"
            CategoriaCalidad.SQ -> "Sin pérdida de calidad"
            CategoriaCalidad.HR -> "Alta resolución sin pérdida"
            CategoriaCalidad.WV -> "WavPack"
            CategoriaCalidad.DSD -> "DSD"
        }
        val archivo = listOf(
            "Calidad" to calidad,
            "Formato" to info.formato,
            "Frecuencia de muestreo" to tasa?.let { textoKhz(it) },
            "Profundidad de bits" to bits?.let { "$it-bit" },
            "Canales" to canales?.let { when (it) { 1 -> "Mono"; 2 -> "Estéreo"; else -> "$it canales" } },
            "Tasa de bits" to bitsPorSegundo?.let { kbps(it) },
            "Duración" to duracionMs.takeIf { it > 0 }?.let { textoDuracion(it) },
            "Tamaño" to bytes.takeIf { it > 0 }?.let { String.format(Locale.US, "%.1f MB", it / 1_048_576.0) },
            "Compresión" to sinComprimir?.let { total -> bitsPorSegundo?.let { "${it * 100 / total} % del original" } },
            "Ubicación" to carpeta
        )
        val senal = listOf(
            "Tasa sin comprimir" to sinComprimir?.let { kbps(it) },
            "Rango de frecuencia" to tasa?.takeIf { info.categoria != CategoriaCalidad.DSD }
                ?.let { "Hasta ${String.format(Locale.US, "%.2f", it / 2000f).trimEnd('0').trimEnd('.')} kHz (Nyquist)" },
            "Rango dinámico teórico" to bits?.takeIf { it in 8..24 && info.categoria != CategoriaCalidad.DSD }
                ?.let { "${(it * 6.02).roundToInt()} dB" }
        )
        fun conDatos(l: List<Pair<String, String?>>) = l.mapNotNull { (k, v) -> v?.let { k to it } }
        listOf(SeccionInfo("Archivo original", conDatos(archivo)), SeccionInfo("Señal", conDatos(senal)))
            .filter { it.filas.isNotEmpty() }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaInfoAudio(cancion: Cancion?, info: InfoAudio?, duracionMs: Long, onCerrar: () -> Unit) {
    val context = LocalContext.current
    val secciones by produceState(initialValue = emptyList<SeccionInfo>(), cancion?.id, info) {
        value = if (cancion != null && info != null) leerInfoAudio(context, cancion, info, duracionMs) else emptyList()
    }
    HojaConTitulo("Información de audio", info?.let { listOf(it.formato, it.detalle).filter { t -> t.isNotEmpty() }.joinToString(" · ") }, onCerrar = onCerrar) {
        secciones.forEach { seccion ->
            Text(
                seccion.titulo,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 10.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                seccion.filas.forEachIndexed { i, (etiqueta, valor) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(formaEnGrupo(i, seccion.filas.size))
                            .background(colorTarjeta())
                            .padding(horizontal = 18.dp, vertical = 16.dp)
                    ) {
                        Text(etiqueta, style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.width(16.dp))
                        Text(
                            valor,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (etiqueta == "Calidad") MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

// ---------- Velocidad y tono ----------

internal fun textoVelocidad(v: Float): String {
    val r = (v * 100).roundToInt() / 100f
    val t = if (r == r.toInt().toFloat()) "${r.toInt()}" else String.format(Locale.US, "%.2f", r).trimEnd('0').trimEnd('.')
    return "${t}x"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaVelocidadTono(onCerrar: () -> Unit) {
    // El motor cambia al momento, con su propia rampa, y queda guardado (AjustesAudio)
    val ajuste = AjustesAudio.tempoElegido
    val cambiar = AjustesAudio::cambiarTempo
    // Mientras se ve, el motor deja menos audio en el búfer: un cambio se oye en ~0.2 s y no en 1 s (el
    // mismo aviso que la pantalla del ecualizador; vale 30 s). En segundo plano, el búfer de siempre
    val ciclo = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ciclo) {
        sondearMientrasVisible(ciclo, 10_000, alDejarDeVerse = { MotorNepantla.pantallaEcualizador(false) }) { MotorNepantla.pantallaEcualizador(true) }
    }
    HojaConTitulo("Velocidad y tono", onCerrar = onCerrar, abajo = 12.dp) {
        // Con BitPerfect las muestras no se tocan: los controles se ven atenuados y no responden
        val bloqueado = AjustesAudio.bitPerfect
        if (bloqueado) {
            Text(
                "Con bit perfect encendido la música sale sin tocar: no se aplican ni la velocidad ni el tono.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            )
        }
        AjustesAudio.listaQueSuena?.takeIf { AjustesAudio.sonidoDeLista.tempo != null }?.let {
            Text(
                "Suena la lista «${tituloDeLista(it)}», que tiene su propia velocidad y tono: lo que muevas aquí se guarda en ella.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp)
            )
        }
        ControlesVelocidadTono(ajuste, bloqueado, cambiar)
    }
}

// También en Editar lista, para la velocidad y el tono de una lista
@Composable
internal fun ControlesVelocidadTono(ajuste: AjusteTempo, bloqueado: Boolean, cambiar: (AjusteTempo) -> Unit) {
    val predefinidas = listOf(0.75f, 1f, 1.25f, 1.5f)
    Box {
        Column(Modifier.graphicsLayer { alpha = if (bloqueado) 0.38f else 1f }) {

            // ----- Velocidad -----
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(colorTarjeta())
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Velocidad", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    ValorEnPastilla(textoVelocidad(ajuste.velocidad))
                }
                Spacer(Modifier.height(8.dp))
                Slider(
                    value = ajuste.velocidad,
                    onValueChange = {
                        val v = (it * 20).roundToInt() / 20f
                        if (v != ajuste.velocidad) cambiar(ajuste.copy(velocidad = v))
                    },
                    valueRange = VELOCIDAD_MINIMA..VELOCIDAD_MAXIMA,
                    steps = 29 // de 0.05 en 0.05
                )
                Spacer(Modifier.height(8.dp))
                GrupoConectado(
                    opciones = predefinidas.map { textoVelocidad(it) },
                    seleccion = predefinidas.indexOfFirst { kotlin.math.abs(it - ajuste.velocidad) < 0.01f },
                    onSeleccion = { cambiar(ajuste.copy(velocidad = predefinidas[it])) },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(14.dp))

            // ----- Mantener tono + Tono (grupo de dos tarjetas) -----
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(formaEnGrupo(0, 2))
                        .background(colorTarjeta())
                        .alternable(ajuste.mantenerTono) { cambiar(ajuste.copy(mantenerTono = it)) }
                        .padding(horizontal = 20.dp, vertical = 18.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Mantener tono", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Apagado, el tono sigue a la velocidad, como un disco tocado más rápido o más lento",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Interruptor(ajuste.mantenerTono, null)
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(formaEnGrupo(1, 2))
                        .background(colorTarjeta())
                        .padding(horizontal = 20.dp, vertical = 18.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Tono", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        ValorEnPastilla(textoTono(ajuste.semitonos))
                    }
                    Spacer(Modifier.height(8.dp))
                    Slider(
                        value = ajuste.semitonos,
                        onValueChange = {
                            val s = it.roundToInt().toFloat()
                            if (s != ajuste.semitonos) cambiar(ajuste.copy(semitonos = s))
                        },
                        valueRange = -SEMITONOS_MAXIMO.toFloat()..SEMITONOS_MAXIMO.toFloat(),
                        steps = 2 * SEMITONOS_MAXIMO - 1
                    )
                }
            }

            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                TextButton(
                    enabled = ajuste != AjusteTempo(),
                    onClick = { cambiar(AjusteTempo()) }
                ) {
                    Icon(painterResource(R.drawable.ic_restablecer), null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Restablecer")
                }
            }
        }
        if (bloqueado) Box(
            Modifier
                .matchParentSize()
                .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {}
        )
    }
}

// ---------- Fila de reproducción ("A continuación") ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaFila(
    estado: EstadoReproductor,
    acciones: AccionesReproductor,
    canciones: List<Cancion>,
    porId: Map<Long, Cancion>,   // Índice de la biblioteca (del repositorio: no se reconstruye al abrir la hoja)
    onAnadirALista: (List<Cancion>) -> Unit,
    onCerrar: () -> Unit
) {
    val cola = estado.cola
    var eligiendoRepeticion by remember { mutableStateOf(false) }
    if (eligiendoRepeticion) HojaRepeticion(estado.repeticion, acciones.cambiarRepeticion) { eligiendoRepeticion = false }
    val densidad = LocalDensity.current
    val altoFila = 76.dp
    val altoFilaPx = with(densidad) { (altoFila + 3.dp).toPx() }
    val estadoLista = rememberLazyListState(initialFirstVisibleItemIndex = (estado.indiceCola - 1).coerceAtLeast(0))
    // Claves estables: al mover una canción, las demás filas no se destruyen ni se vuelven a
    // crear (antes la clave llevaba la posición y cambiaba para todas las del tramo movido)
    val claves = remember(cola) { clavesCola(cola) }
    ConservarPosicionPorIndice(estadoLista, cola)

    // Reordenar arrastrando el ícono ═ de la derecha
    var arrastrada by remember { mutableStateOf<Int?>(null) }
    var desplazamiento by remember { mutableFloatStateOf(0f) }
    fun destinoDe(i: Int) = (i + (desplazamiento / altoFilaPx).roundToInt()).coerceIn(lugaresAlArrastrar(i, estado.indiceCola, estado.bloqueadas, cola.size))
    val destino = arrastrada?.let(::destinoDe)

    // La fila trae su propia lista desplazable: ocupa lo que quede dentro del tope de la solapa
    Solapa(onCerrar, desplazable = false) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            EncabezadoFila(estado, acciones, onGuardar = { onAnadirALista(cola.mapNotNull { porId[it] }) }, onElegirRepeticion = { eligiendoRepeticion = true })
            FilledTonalButton(onClick = { acciones.mezclar(canciones) }, shape = CircleShape, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Icon(painterResource(R.drawable.ic_shuffle), null, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("Mezclar la biblioteca", style = MaterialTheme.typography.titleSmall)
            }
            Spacer(Modifier.height(12.dp))

            LazyColumn(
                state = estadoLista,
                verticalArrangement = Arrangement.spacedBy(3.dp),
                contentPadding = WindowInsets.navigationBars.asPaddingValues(),
                modifier = Modifier.weight(1f, fill = false)
            ) {
                itemsIndexed(cola, key = { i, _ -> claves[i] }) { i, id ->
                    val c = porId[id]
                    val actual = i == estado.indiceCola
                    val desde = arrastrada
                    val esArrastrada = desde == i
                    // Las demás filas se hacen a un lado mientras se arrastra una
                    val corrimiento = when {
                        desde == null || destino == null || esArrastrada -> 0f
                        i in (desde + 1)..destino -> -altoFilaPx
                        i in destino until desde -> altoFilaPx
                        else -> 0f
                    }
                    val forma = formaEnGrupo(i, cola.size)
                    val fondo by animateColorAsState(
                        if (actual) MaterialTheme.colorScheme.primaryContainer else colorTarjeta(),
                        label = "fondoCola"
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .zIndex(if (esArrastrada) 1f else 0f)
                            .graphicsLayer {
                                translationY = if (esArrastrada) desplazamiento else corrimiento
                                shadowElevation = if (esArrastrada) 12f else 0f
                                shape = forma
                            }
                            .fillMaxWidth()
                            .height(altoFila)
                            .clip(forma)
                            .background(fondo)
                            .clickable { acciones.saltarA(i) }
                            .padding(start = 16.dp, end = 4.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Caratula(c?.titulo ?: "", tamano = 52.dp, esquinas = 12.dp, forma = if (actual) CircleShape else null, id = id, resolucionMax = 144)
                            if (actual) {
                                Box(Modifier.size(52.dp).background(Color.Black.copy(alpha = 0.35f), CircleShape))
                                BarrasEcualizador(animando = estado.reproduciendo, color = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                c?.titulo ?: "Pista desconocida",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = if (actual) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (actual) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                c?.artista ?: "",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            EtiquetaDeRed(listOf(id))
                        }
                        if (i in estado.indiceCola + 1..estado.indiceCola + estado.bloqueadas) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_lock), "Bloqueada", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else Box(
                            Modifier
                                .size(48.dp)
                                .pointerInput(i, cola.size) {
                                    detectDragGestures(
                                        onDragStart = {
                                            arrastrada = i
                                            desplazamiento = 0f
                                        },
                                        onDrag = { cambio, d ->
                                            cambio.consume()
                                            desplazamiento += d.y
                                        },
                                        onDragEnd = {
                                            val inicio = arrastrada
                                            val fin = inicio?.let(::destinoDe)
                                            if (inicio != null && fin != null && inicio != fin) acciones.moverEnCola(inicio, fin)
                                            arrastrada = null
                                            desplazamiento = 0f
                                        },
                                        onDragCancel = {
                                            arrastrada = null
                                            desplazamiento = 0f
                                        }
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(painterResource(R.drawable.ic_drag), "Arrastrar para reordenar", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

// El título y los cinco botones en un renglón; si no caben (pantalla angosta o letra grande), los botones bajan juntos
@Composable
internal fun EncabezadoFila(estado: EstadoReproductor, acciones: AccionesReproductor, onGuardar: () -> Unit, onElegirRepeticion: () -> Unit) {
    val context = LocalContext.current
    FlowRow(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 12.dp)) {
        Text(
            "A continuación", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.CenterVertically)
        )
        Row {
            val conCandado = estado.bloqueadas > 0
            BotonAlternable(
                if (conCandado) R.drawable.ic_lock else R.drawable.ic_lock_open,
                if (conCandado) "Soltar las siguientes" else "Bloquear las siguientes", conCandado
            ) {
                acciones.alternarCandado()
                avisarBreve(context, avisoDeCandado(if (conCandado) 1 else 0, estado.bloqueadas))
            }
            BotonAlternable(R.drawable.ic_all_inclusive, "Seguir con canciones parecidas", estado.infinita) {
                acciones.alternarInfinita()
                avisarBreve(context, avisoDeInfinita(estado.infinita, estado.repeticion))
            }
            BotonAlternable(R.drawable.ic_playlist_add, "Guardar la fila en una lista", activo = false, onClick = onGuardar)
            BotonAlternable(
                estado.repeticion.icono, "Repetición: ${estado.repeticion.titulo}", estado.repeticion != ModoRepeticion.HASTA_EL_FINAL,
                onMantener = onElegirRepeticion
            ) { pasarRepeticion(context, estado, acciones) }
            BotonAlternable(R.drawable.ic_shuffle, "Reproducción mixta", estado.aleatorio, onClick = acciones.alternarAleatorio)
        }
    }
}

// De 40 dp justos (1 de aire por lado), sin el margen de 48: así caben los cinco junto al título
@Composable
private fun BotonAlternable(@DrawableRes icono: Int, descripcion: String, activo: Boolean, onMantener: (() -> Unit)? = null, onClick: () -> Unit) {
    val fondo by animateColorAsState(if (activo) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, label = "fondoAlternable")
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(40.dp).padding(1.dp).clip(RoundedCornerShape(16.dp)).background(fondo).combinedClickable(
            role = androidx.compose.ui.semantics.Role.Button, onLongClickLabel = if (onMantener != null) "Elegir" else null, onLongClick = onMantener, onClick = onClick
        )
    ) {
        Icon(painterResource(icono), descripcion)
    }
}

// ---------- Modos de repetición (1.2.0 #6) ----------

// Un toque pasa al siguiente y dice cuál quedó
fun pasarRepeticion(context: Context, estado: EstadoReproductor, acciones: AccionesReproductor) {
    val modo = estado.repeticion.siguiente()
    acciones.cambiarRepeticion(modo)
    avisarBreve(context, modo.titulo)
}

// Uno solo a la vez: tocar varias veces no los deja en fila
private fun avisarBreve(context: Context, texto: String) {
    avisoBreve?.cancel()
    avisoBreve = Toast.makeText(context, texto, Toast.LENGTH_SHORT).also { it.show() }
}

private var avisoBreve: Toast? = null

// Al mantener el botón: los seis, con lo que hace cada uno
@Composable
fun HojaRepeticion(actual: ModoRepeticion, onElegir: (ModoRepeticion) -> Unit, onCerrar: () -> Unit) {
    HojaConTitulo("Repetición", onCerrar = onCerrar, completa = true) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            ModoRepeticion.entries.forEachIndexed { i, m ->
                val elegido = m == actual
                val color = if (elegido) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(formaEnGrupo(i, ModoRepeticion.entries.size))
                        .background(if (elegido) MaterialTheme.colorScheme.primaryContainer else colorTarjeta())
                        .selectable(selected = elegido, role = androidx.compose.ui.semantics.Role.RadioButton) { onElegir(m); onCerrar() }
                        .padding(horizontal = 18.dp, vertical = 13.dp)
                ) {
                    Icon(painterResource(m.icono), null, tint = color, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(18.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.titulo, style = MaterialTheme.typography.titleMedium, color = color)
                        Text(m.detalle, style = MaterialTheme.typography.bodySmall, color = if (elegido) color else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (elegido) Icon(painterResource(R.drawable.ic_check), null, tint = color, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

// ---------- Acciones ----------

fun compartirArchivo(context: Context, cancion: Cancion) {
    // Es de otro teléfono (Nepantla Red): aquí no hay un archivo que dar
    if (com.project.nepantla.red.esUriRemota(cancion.uri)) {
        android.widget.Toast.makeText(context, "Esta canción está en el otro teléfono", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    // No hay un archivo de esa sola pista
    if (cancion.tramo != null) android.widget.Toast.makeText(context, "Se comparte el disco completo: está en un solo archivo", android.widget.Toast.LENGTH_LONG).show()
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "audio/*"
        putExtra(Intent.EXTRA_STREAM, cancion.uri)
        putExtra(Intent.EXTRA_TITLE, cancion.titulo)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Compartir \"${cancion.titulo}\""))
}

// La letra como texto, para pegarla o mandarla. La misma que se ve en el reproductor; si no hay, se dice
suspend fun compartirLetra(context: Context, cancion: Cancion) {
    val texto = (letraRecordada(cancion.id) ?: buscarLetra(context, cancion))?.let { textoParaCompartir(cancion.titulo, cancion.artista, it) }
    if (texto == null) {
        android.widget.Toast.makeText(context, "No se encontró la letra de esta canción", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texto).putExtra(Intent.EXTRA_SUBJECT, cancion.titulo)
    context.startActivity(Intent.createChooser(intent, "Compartir la letra de «${cancion.titulo}»"))
}

// ---------- Claves de la fila de reproducción ----------

// Una clave por elemento que NO depende de su posición: el id de la canción y, si la
// misma canción está varias veces en la fila, qué aparición es (1.ª, 2.ª…). Así, al
// reordenar, cada fila conserva su clave (y su estado: portada cargada, color animado).
internal fun clavesCola(cola: List<Long>): List<String> {
    val vistas = HashMap<Long, Int>(cola.size)
    return cola.map { id ->
        val n = vistas.getOrDefault(id, 0)
        vistas[id] = n + 1
        "$id#$n"
    }
}

// Con claves estables, LazyColumn mantiene a la vista la fila que estaba arriba aunque se
// mueva a otra posición (la lista "la seguiría"). Para no cambiar el comportamiento, cuando
// la fila cambia se conserva la posición por índice, como antes. Corre en SideEffect: después
// de aplicar el cambio y antes de medir la lista en ese mismo cuadro. Si el usuario está
// desplazando la lista no se interviene (requestScrollToItem cancelaría su desplazamiento).
@Composable
internal fun ConservarPosicionPorIndice(estadoLista: LazyListState, datos: Any) {
    val ultimos = remember { arrayOf(datos) }
    SideEffect {
        if (ultimos[0] !== datos) {
            ultimos[0] = datos
            if (!estadoLista.isScrollInProgress) {
                estadoLista.requestScrollToItem(estadoLista.firstVisibleItemIndex, estadoLista.firstVisibleItemScrollOffset)
            }
        }
    }
}
