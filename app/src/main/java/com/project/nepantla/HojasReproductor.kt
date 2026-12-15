package com.project.nepantla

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt

// ---------- Piezas comunes de los submenús ----------

// Color de las tarjetas: un poco más claro que la hoja en ambos modos
@Composable
fun colorTarjeta(): Color {
    val c = MaterialTheme.colorScheme
    return if (c.onSurface.luminance() > 0.5f) c.surfaceContainerHighest else c.surfaceContainerLowest
}

// Forma de una tarjeta dentro de un grupo: exteriores 24 dp, interiores 4 dp
fun formaEnGrupo(i: Int, total: Int, exterior: Dp = 24.dp, interior: Dp = 4.dp): RoundedCornerShape {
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
    ModalBottomSheet(onDismissRequest = onCerrar) {
        BarrasDeHoja()
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
        ) {
            TituloHoja("Salida de audio")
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
}

// ---------- Submenú de opciones de la pista (⋮) ----------

enum class OpcionPista { IR_AL_ALBUM, DETALLES, COMPARTIR, COMPARTIR_LETRA, TEMPORIZADOR, ECUALIZADOR, VELOCIDAD, VOLUMEN }
enum class DialogoReproductor { DETALLES, INFO_AUDIO, TEMPORIZADOR, VELOCIDAD, FILA }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaOpcionesPista(titulo: String, artista: String, onCerrar: () -> Unit, onOpcion: (OpcionPista) -> Unit) {
    ModalBottomSheet(onDismissRequest = onCerrar) {
        BarrasDeHoja()
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
        ) {
            TituloHoja(titulo, artista)
            GrupoTarjetas(
                separacion = 2.dp,
                rellenoVertical = 14.dp,
                opciones = listOf(
                    TarjetaOpcion("Ir al álbum", R.drawable.ic_album) { onOpcion(OpcionPista.IR_AL_ALBUM) },
                    TarjetaOpcion("Detalles", R.drawable.ic_info) { onOpcion(OpcionPista.DETALLES) },
                    TarjetaOpcion("Compartir", R.drawable.ic_share) { onOpcion(OpcionPista.COMPARTIR) },
                    TarjetaOpcion("Compartir letra", R.drawable.ic_lyrics) { onOpcion(OpcionPista.COMPARTIR_LETRA) },
                    TarjetaOpcion("Temporizador de apagado", R.drawable.ic_timer, subtitulo = Temporizador.descripcion()) {
                        onOpcion(OpcionPista.TEMPORIZADOR)
                    },
                    TarjetaOpcion("Ecualizador", R.drawable.ic_equalizer) { onOpcion(OpcionPista.ECUALIZADOR) },
                    // Solo existía con ExoPlayer: vuelve cuando Nepantla Core ajuste velocidad y tono
                    TarjetaOpcion("Velocidad y tono", R.drawable.ic_speed, subtitulo = "Próximamente", iconoFinal = null, habilitada = false) {
                        onOpcion(OpcionPista.VELOCIDAD)
                    },
                    TarjetaOpcion(
                        if (AjustesAudio.volumenVisible) "Ocultar volumen" else "Mostrar volumen",
                        if (AjustesAudio.volumenVisible) R.drawable.ic_volume_off else R.drawable.ic_volume_up
                    ) { onOpcion(OpcionPista.VOLUMEN) }
                )
            )
        }
    }
}

// ---------- Temporizador de apagado ----------

// Pausa la música al acabarse el tiempo, o al terminar la canción actual
object Temporizador {
    var finEnMs by mutableStateOf<Long?>(null)
        private set
    // Id de la canción que sonaba al elegir "Fin de la canción" (null = no aplica)
    var alTerminarCancion by mutableStateOf<Long?>(null)
        private set
    private var trabajo: Job? = null
    private val alcance = CoroutineScope(Dispatchers.Main)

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
        cancelar()
        alTerminarCancion = idActual
    }

    fun cancelar() {
        trabajo?.cancel()
        finEnMs = null
        alTerminarCancion = null
    }

    fun descripcion(): String? {
        val fin = finEnMs
        return when {
            alTerminarCancion != null -> "Al terminar la canción"
            fin != null -> "Quedan unos ${((fin - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0) + 1} min"
            else -> null
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaTemporizador(acciones: AccionesReproductor, estado: EstadoReproductor, onCerrar: () -> Unit) {
    val context = LocalContext.current
    val activo = Temporizador.finEnMs != null || Temporizador.alTerminarCancion != null
    ModalBottomSheet(onDismissRequest = onCerrar) {
        BarrasDeHoja()
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
        ) {
            TituloHoja("Temporizador de apagado", Temporizador.descripcion()?.let { "Activo · $it" })
            val opciones = listOf(15, 30, 45, 60).map { min ->
                TarjetaOpcion("$min minutos", R.drawable.ic_timer, iconoFinal = null) {
                    Temporizador.programar(min) { if (estado.reproduciendo) acciones.pausar() }
                    Toast.makeText(context, "La música se pausará en $min minutos", Toast.LENGTH_SHORT).show()
                    onCerrar()
                }
            } + TarjetaOpcion("Fin de la canción", R.drawable.ic_nota, iconoFinal = null) {
                Temporizador.alFinal(estado.idActual)
                Toast.makeText(context, "La música se pausará al terminar esta canción", Toast.LENGTH_SHORT).show()
                onCerrar()
            } + (if (activo) listOf(
                TarjetaOpcion("Desactivar temporizador", R.drawable.ic_close, iconoFinal = null) {
                    Temporizador.cancelar()
                    onCerrar()
                }
            ) else emptyList())
            GrupoTarjetas(opciones, rellenoVertical = 18.dp)
        }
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
        try {
            mmr.setDataSource(context, cancion.uri)
            fun meta(clave: Int) = try { mmr.extractMetadata(clave)?.trim()?.takeIf { it.isNotEmpty() } } catch (_: Exception) { null }
            filas += "Artista del álbum" to meta(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
            filas += "Género" to meta(MediaMetadataRetriever.METADATA_KEY_GENRE)
            filas += "Compositor" to meta(MediaMetadataRetriever.METADATA_KEY_COMPOSER)
            filas += "Fecha" to (meta(MediaMetadataRetriever.METADATA_KEY_DATE)?.let { formatoFecha(it) } ?: meta(MediaMetadataRetriever.METADATA_KEY_YEAR))
            filas += "Pista #" to meta(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.substringBefore('/')
            filas += "Disco #" to meta(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)?.substringBefore('/')
            filas += "Formato" to info?.formato
            filas += "Códec" to meta(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.substringAfter('/')
            filas += "Frecuencia de muestreo" to info?.tasaHz?.let { textoKhz(it) }
            filas += "Profundidad de bits" to info?.bits?.let { "$it-bit" }
            filas += "Tasa de bits" to meta(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { "${it / 1000} kbps" }
            filas += "Duración" to duracionMs.takeIf { it > 0 }?.let { textoDuracion(it) }
        } catch (_: Exception) {
        } finally {
            try { mmr.release() } catch (_: Exception) {}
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
    ModalBottomSheet(onDismissRequest = onCerrar) {
        BarrasDeHoja()
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
        ) {
            TituloHoja("Detalles", cancion?.let { "${it.titulo} · ${it.artista}" })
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
    ModalBottomSheet(onDismissRequest = onCerrar) {
        BarrasDeHoja()
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
        ) {
            TituloHoja(
                "Información de audio",
                info?.let { listOf(it.formato, it.detalle).filter { t -> t.isNotEmpty() }.joinToString(" · ") }
            )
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
}

// ---------- Velocidad y tono ----------

// Ajustes de velocidad y tono (se conservan mientras la app está abierta)
object AjusteVelocidad {
    var velocidad by mutableFloatStateOf(1f)
    var semitonos by mutableIntStateOf(0)
    var mantenerTono by mutableStateOf(true)

    // Valores que suenan en este momento (la rampa parte de aquí)
    private var velocidadActual = 1f
    private var tonoActual = 1f
    private var rampa: Job? = null
    private val alcance = CoroutineScope(Dispatchers.Main)

    // Tono final: con "Mantener tono" solo cuentan los semitonos; sin él, el tono
    // además sigue a la velocidad (como un disco más rápido o más lento).
    // El cambio no es de golpe: se recorre poco a poco en ~0.5 s.
    fun aplicar(acciones: AccionesReproductor) {
        val factorSemitonos = 2.0.pow(semitonos / 12.0).toFloat()
        val tonoMeta = if (mantenerTono) factorSemitonos else velocidad * factorSemitonos
        val velocidadMeta = velocidad
        val desdeV = velocidadActual
        val desdeT = tonoActual
        rampa?.cancel()
        rampa = alcance.launch {
            val pasos = 16
            for (i in 1..pasos) {
                // Suavizado: arranca y termina despacio
                val f = i / pasos.toFloat()
                val suave = f * f * (3f - 2f * f)
                velocidadActual = desdeV + (velocidadMeta - desdeV) * suave
                tonoActual = desdeT + (tonoMeta - desdeT) * suave
                acciones.fijarVelocidadTono(velocidadActual, tonoActual)
                delay(30)
            }
        }
    }
}

private fun textoVelocidad(v: Float): String {
    val r = (v * 100).roundToInt() / 100f
    val t = if (r == r.toInt().toFloat()) "${r.toInt()}" else String.format(Locale.US, "%.2f", r).trimEnd('0').trimEnd('.')
    return "${t}x"
}

@Composable
private fun ChipValor(texto: String) {
    Box(
        Modifier
            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Text(texto, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaVelocidadTono(acciones: AccionesReproductor, onCerrar: () -> Unit) {
    val ajuste = AjusteVelocidad
    val predefinidas = listOf(0.75f, 1f, 1.25f, 1.5f)
    ModalBottomSheet(onDismissRequest = onCerrar) {
        BarrasDeHoja()
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        ) {
            TituloHoja("Velocidad y tono")
            // Nepantla Core todavía no cambia velocidad ni tono (solo existía con ExoPlayer, que ya no
            // está): la opción del reproductor dice «Próximamente» y, si se llega aquí, los controles
            // se ven atenuados y no responden
            val bloqueado = true
            if (bloqueado) {
                Text(
                    "Próximamente: Nepantla Core aún no ajusta velocidad ni tono.",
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
                            ChipValor(textoVelocidad(ajuste.velocidad))
                        }
                        Spacer(Modifier.height(8.dp))
                        Slider(
                            value = ajuste.velocidad,
                            onValueChange = {
                                ajuste.velocidad = (it * 20).roundToInt() / 20f
                                ajuste.aplicar(acciones)
                            },
                            valueRange = 0.5f..2f,
                            steps = 14
                        )
                        Spacer(Modifier.height(8.dp))
                        GrupoConectado(
                            opciones = predefinidas.map { textoVelocidad(it) },
                            seleccion = predefinidas.indexOfFirst { kotlin.math.abs(it - ajuste.velocidad) < 0.01f },
                            onSeleccion = {
                                ajuste.velocidad = predefinidas[it]
                                ajuste.aplicar(acciones)
                            },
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
                            Switch(
                                checked = ajuste.mantenerTono,
                                onCheckedChange = {
                                    ajuste.mantenerTono = it
                                    ajuste.aplicar(acciones)
                                },
                                thumbContent = if (ajuste.mantenerTono) {
                                    { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(SwitchDefaults.IconSize)) }
                                } else null
                            )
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
                                ChipValor(if (ajuste.semitonos > 0) "+${ajuste.semitonos}" else "${ajuste.semitonos}")
                            }
                            Spacer(Modifier.height(8.dp))
                            Slider(
                                value = ajuste.semitonos.toFloat(),
                                onValueChange = {
                                    ajuste.semitonos = it.roundToInt()
                                    ajuste.aplicar(acciones)
                                },
                                valueRange = -12f..12f,
                                steps = 23
                            )
                        }
                    }

                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                        val porDefecto = ajuste.velocidad == 1f && ajuste.semitonos == 0 && ajuste.mantenerTono
                        TextButton(
                            enabled = !porDefecto,
                            onClick = {
                                ajuste.velocidad = 1f
                                ajuste.semitonos = 0
                                ajuste.mantenerTono = true
                                ajuste.aplicar(acciones)
                            }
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
    val destino = arrastrada?.let { (it + (desplazamiento / altoFilaPx).roundToInt()).coerceIn(0, cola.lastIndex) }

    ModalBottomSheet(onDismissRequest = onCerrar) {
        BarrasDeHoja()
        Column(Modifier.padding(horizontal = 16.dp)) {
            // Encabezado: título + acciones de la fila
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, bottom = 12.dp)) {
                Text("A continuación", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { onAnadirALista(cola.mapNotNull { porId[it] }) }) {
                    Icon(painterResource(R.drawable.ic_playlist_add), "Guardar la fila en una lista")
                }
                BotonAlternable(
                    if (estado.repeticion == 2) R.drawable.ic_repeat_one else R.drawable.ic_repeat,
                    "Repetir", estado.repeticion != 0, acciones.cambiarRepeticion
                )
                BotonAlternable(R.drawable.ic_shuffle, "Reproducción mixta", estado.aleatorio, acciones.alternarAleatorio)
            }
            FilledTonalButton(
                onClick = { acciones.mezclar(canciones) },
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) {
                Icon(painterResource(R.drawable.ic_shuffle), null, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("Mezclar la biblioteca", style = MaterialTheme.typography.titleSmall)
            }
            Spacer(Modifier.height(12.dp))

            LazyColumn(
                state = estadoLista,
                verticalArrangement = Arrangement.spacedBy(3.dp),
                contentPadding = WindowInsets.navigationBars.asPaddingValues(),
                modifier = Modifier.fillMaxHeight(0.62f)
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
                        }
                        Box(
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
                                            val fin = inicio?.let { (it + (desplazamiento / altoFilaPx).roundToInt()).coerceIn(0, cola.lastIndex) }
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

@Composable
private fun BotonAlternable(@DrawableRes icono: Int, descripcion: String, activo: Boolean, onClick: () -> Unit) {
    val fondo by animateColorAsState(if (activo) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, label = "fondoAlternable")
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(containerColor = fondo),
        shape = RoundedCornerShape(16.dp)
    ) {
        Icon(painterResource(icono), descripcion)
    }
}

// ---------- Acciones ----------

fun compartirArchivo(context: Context, cancion: Cancion) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "audio/*"
        putExtra(Intent.EXTRA_STREAM, cancion.uri)
        putExtra(Intent.EXTRA_TITLE, cancion.titulo)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Compartir \"${cancion.titulo}\""))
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
