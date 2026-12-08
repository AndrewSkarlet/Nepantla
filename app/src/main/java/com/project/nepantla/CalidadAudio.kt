package com.project.nepantla

import android.content.ContentUris
import android.content.Context
import android.content.SharedPreferences
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

// ---------- Calidad del archivo de audio ----------
//
// Lo que muestran la insignia (LOSSY / SQ / HR / WV / DSD) y la píldora central
// del reproductor ("FLAC · 16-bit · 44.1 kHz").

enum class CategoriaCalidad(val insignia: String) {
    LOSSY("LOSSY"),   // MP3, AAC, OGG, Opus
    SQ("SQ"),         // Lossless estándar: 16-bit / 44.1–48 kHz
    HR("HR"),         // Hi-Res: >= 24-bit o > 48 kHz
    WV("WV"),         // WavPack
    DSD("DSD")        // DSD nativo (.dsf / .dff)
}

data class InfoAudio(
    val formato: String,     // "FLAC", "MP3", "AAC"…
    val bits: Int?,          // null si Android no lo reporta (o es lossy)
    val tasaHz: Int?,
    val categoria: CategoriaCalidad
) {
    // "16-bit · 44.1 kHz" (solo lo que se sepa)
    val detalle: String
        get() = listOfNotNull(
            bits?.let { "$it-bit" },
            tasaHz?.let { textoKhz(it) }
        ).joinToString(" · ")
}

fun textoKhz(hz: Int): String =
    if (hz % 1000 == 0) "${hz / 1000} kHz" else String.format(Locale.US, "%.1f kHz", hz / 1000f)

private val cacheInfo = java.util.concurrent.ConcurrentHashMap<Long, InfoAudio>()

suspend fun infoDeAudio(context: Context, id: Long): InfoAudio? = withContext(Dispatchers.IO) {
    cacheInfo[id]?.let { return@withContext it }
    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)

    // Extensión del archivo (para WavPack / DSD, que Android no sabe abrir)
    val nombre = try {
        context.contentResolver.query(uri, arrayOf(MediaStore.Audio.Media.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (e: Exception) { null }
    val extension = nombre?.substringAfterLast('.', "")?.lowercase(Locale.ROOT) ?: ""

    // Códec y frecuencia, leídos del propio archivo
    var mime: String? = null
    var tasa: Int? = null
    try {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) {
                    mime = m
                    if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) tasa = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    break
                }
            }
        } finally {
            extractor.release()
        }
    } catch (e: Exception) { }

    // Profundidad de bits (Android 12+)
    var bits: Int? = null
    if (Build.VERSION.SDK_INT >= 31) {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, uri)
            bits = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull()?.takeIf { it > 0 }
            if (tasa == null) tasa = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull()
        } catch (e: Exception) {
        } finally {
            mmr.release()
        }
    }

    // Primero la extensión: en algunos Android el lector de FLAC entrega el audio ya
    // decodificado ("audio/raw") y por el códec parecería WAV
    val formato = when {
        extension == "wv" -> "WavPack"
        extension == "dsf" || extension == "dff" -> "DSD"
        extension == "flac" || mime == "audio/flac" -> "FLAC"
        extension == "ape" -> "APE"
        extension == "aif" || extension == "aiff" -> "AIFF"
        extension == "mp3" -> "MP3"
        extension == "opus" -> "Opus"
        extension == "ogg" || extension == "oga" -> if (mime == "audio/opus") "Opus" else "OGG"
        mime == "audio/alac" -> "ALAC"
        extension == "wav" || mime == "audio/raw" -> "WAV"
        mime == "audio/mpeg" -> "MP3"
        mime == "audio/mp4a-latm" -> "AAC"
        mime == "audio/vorbis" -> "OGG"
        mime == "audio/opus" -> "Opus"
        extension.isNotEmpty() -> extension.uppercase(Locale.ROOT)
        else -> "Audio"
    }
    val perdida = formato in setOf("MP3", "AAC", "OGG", "Opus")
    val categoria = when {
        formato == "WavPack" -> CategoriaCalidad.WV
        formato == "DSD" -> CategoriaCalidad.DSD
        perdida -> CategoriaCalidad.LOSSY
        (bits ?: 16) >= 24 || (tasa ?: 0) > 48_000 -> CategoriaCalidad.HR
        else -> CategoriaCalidad.SQ
    }
    // En formatos con pérdida la "profundidad de bits" no significa nada: no se muestra
    InfoAudio(formato, if (perdida) null else bits, tasa?.takeIf { it > 0 }, categoria)
        .also { cacheInfo[id] = it }
}

// ---------- Ajustes del motor de audio ----------
//
// Por ahora se cambian a mano en Ajustes para probar la interfaz. Cuando exista
// el motor (decodificador propio), él escribirá salidaDirecta según la ruta real.
object AjustesAudio {
    // Muestra la ruta de salida (BitPerfect…) en vez del formato del archivo
    var modoAvanzado by mutableStateOf(false)
        private set
    // true = sale directo al DAC sin remuestreo; false = pasa por el mezclador de Android
    var salidaDirecta by mutableStateOf(false)
        private set

    // Portada del reproductor: false = normal (con fondo desenfocado), true = ligera
    var portadaLigera by mutableStateOf(false)
        private set

    fun cambiarPortadaLigera(valor: Boolean) {
        portadaLigera = valor
        prefs?.edit()?.putBoolean("portadaLigera", valor)?.apply()
    }

    // Barra de volumen visible en el reproductor
    var volumenVisible by mutableStateOf(true)
        private set

    // Motor de reproducción de toda la app. Nepantla Core es el predeterminado;
    // ExoPlayer (Media3) queda como alternativa. Si el motor no se pudo cargar,
    // el servicio usa ExoPlayer aunque esto diga Nepantla.
    var motor by mutableStateOf(MotorReproduccion.NEPANTLA)
        private set
    val motorNepantla: Boolean get() = motor == MotorReproduccion.NEPANTLA
    // Motor que de verdad suena (el elegido, salvo que el nativo no esté)
    val motorEfectivo: MotorReproduccion
        get() = if (motor == MotorReproduccion.NEPANTLA && MotorNepantla.disponible) MotorReproduccion.NEPANTLA else MotorReproduccion.EXOPLAYER

    // Remuestreo del motor Nepantla cuando reproduce para toda la app.
    // Predeterminado: SoXr Muy alta, fase lineal (se puede cambiar en Ajustes).
    var remuestreo by mutableStateOf(REMUESTREO_PREDETERMINADO)
        private set
    val remuestreoGlobal: MotorNepantla.TipoRemuestreo get() = remuestreo.tipo

    // Opciones de desarrollador (dan acceso al Laboratorio)
    var opcionesDesarrollador by mutableStateOf(false)
        private set

    // El servicio de reproducción se registra aquí para cambiar de motor en vivo
    var alCambiarMotor: (() -> Unit)? = null

    fun cambiarMotor(valor: MotorReproduccion) {
        if (valor == motor) return
        motor = valor
        prefs?.edit()?.putString(CLAVE_MOTOR, valor.clave)?.apply()
        alCambiarMotor?.invoke()
    }

    fun cambiarMotorNepantla(valor: Boolean) =
        cambiarMotor(if (valor) MotorReproduccion.NEPANTLA else MotorReproduccion.EXOPLAYER)

    fun cambiarRemuestreo(config: MotorNepantla.ConfigRemuestreo) {
        remuestreo = config
        prefs?.edit()
            ?.putString("remuestreo_tipo", config.tipo.name)
            ?.putString("remuestreo_calidad", config.calidad.name)
            ?.putString("remuestreo_fase", config.fase.name)
            ?.putBoolean("remuestreo_empinado", config.empinado)
            ?.apply()
    }

    fun cambiarOpcionesDesarrollador(valor: Boolean) {
        opcionesDesarrollador = valor
        prefs?.edit()?.putBoolean("opcionesDesarrollador", valor)?.apply()
    }

    private var prefs: SharedPreferences? = null

    fun iniciar(context: Context) {
        if (prefs != null) return
        val p = context.getSharedPreferences("nepantla_ajustes", Context.MODE_PRIVATE)
        prefs = p
        modoAvanzado = p.getBoolean("audioAvanzado", false)
        salidaDirecta = p.getBoolean("salidaDirecta", false)
        volumenVisible = p.getBoolean("volumenVisible", true)
        portadaLigera = p.getBoolean("portadaLigera", false)
        // Clave nueva a propósito: la elección vieja (interruptor experimental, apagado
        // por defecto) no se arrastra; ahora el predeterminado es Nepantla Core.
        motor = MotorReproduccion.desdeClave(p.getString(CLAVE_MOTOR, null))
        remuestreo = leerRemuestreo(
            p.getString("remuestreo_tipo", null), p.getString("remuestreo_calidad", null),
            p.getString("remuestreo_fase", null), p.getBoolean("remuestreo_empinado", false)
        )
        opcionesDesarrollador = p.getBoolean("opcionesDesarrollador", false)
    }

    fun cambiarVolumenVisible(valor: Boolean) {
        volumenVisible = valor
        prefs?.edit()?.putBoolean("volumenVisible", valor)?.apply()
    }

    fun cambiarModoAvanzado(valor: Boolean) {
        modoAvanzado = valor
        prefs?.edit()?.putBoolean("audioAvanzado", valor)?.apply()
    }

    fun cambiarSalidaDirecta(valor: Boolean) {
        salidaDirecta = valor
        prefs?.edit()?.putBoolean("salidaDirecta", valor)?.apply()
    }

    // Texto de la píldora central del reproductor
    fun textoPildora(info: InfoAudio): String {
        val inicio = if (modoAvanzado) {
            if (salidaDirecta) "BitPerfect" else "BitPerfect × Mixed"
        } else info.formato
        return listOf(inicio, info.detalle).filter { it.isNotEmpty() }.joinToString(" · ")
    }
}

// ---------- Calidad de un álbum o sencillo ----------
//
// Se revisan TODAS las pistas (no solo la primera). Si coinciden en códec, profundidad
// de bits y frecuencia, se muestra esa calidad; si alguna difiere, «Mixta». Nunca se
// sustituye por la calidad máxima ni se supone uniforme. El reproductor sigue
// mostrando la calidad real de la pista que suena (infoDeAudio de esa pista).
sealed interface CalidadAlbum {
    data class Uniforme(val info: InfoAudio) : CalidadAlbum
    data object Mixta : CalidadAlbum
    data object Desconocida : CalidadAlbum
}

// Lo que se compara entre pistas (el formato de muestra no se expone todavía: ver limitaciones)
private fun firmaCalidad(i: InfoAudio) = Triple(i.formato, i.bits, i.tasaHz)

fun calidadDeAlbum(infos: List<InfoAudio?>): CalidadAlbum {
    val conocidas = infos.filterNotNull()
    if (conocidas.isEmpty()) return CalidadAlbum.Desconocida
    val firmas = conocidas.map(::firmaCalidad).distinct()
    return when {
        firmas.size > 1 -> CalidadAlbum.Mixta
        // Alguna pista no se pudo leer: no se afirma que todo el álbum sea igual
        conocidas.size < infos.size -> CalidadAlbum.Desconocida
        else -> CalidadAlbum.Uniforme(conocidas.first())
    }
}

// "FLAC · 24-bit · 96 kHz", "Mixta" o null
fun textoCalidadAlbum(c: CalidadAlbum): String? = when (c) {
    is CalidadAlbum.Uniforme -> listOfNotNull(c.info.formato, c.info.detalle.takeIf { it.isNotEmpty() }).joinToString(" · ")
    CalidadAlbum.Mixta -> "Mixta"
    CalidadAlbum.Desconocida -> null
}

// ---------- Contenido explícito ----------
//
// Lo lee Nepantla Core (Symphonia) de las etiquetas del archivo: ITUNESADVISORY,
// EXPLICIT o rtng. Nunca del título. Si el motor no está o no hay etiqueta, no se
// muestra nada. Una sola lectura por canción (caché en memoria), fuera del hilo
// principal y con pocas lecturas a la vez para no trabar el scroll.
object ContenidoExplicito {
    enum class Estado { EXPLICITO, NO_EXPLICITO, CENSURADO, SIN_DATO }

    private val cache = java.util.concurrent.ConcurrentHashMap<Long, Estado>()
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val lector = Dispatchers.IO.limitedParallelism(2)

    fun enMemoria(id: Long): Estado? = cache[id]

    // Traduce el "contenido" normalizado del motor
    fun deMotor(contenido: String?): Estado = when (contenido) {
        "EXPLICITO" -> Estado.EXPLICITO
        "NO_EXPLICITO" -> Estado.NO_EXPLICITO
        "CENSURADO" -> Estado.CENSURADO
        // NO_RECONOCIDO, SIN_ETIQUETA, NO_DISPONIBLE o sin motor: no hay dato fiable
        else -> Estado.SIN_DATO
    }

    // Protección ante un cierre nativo (fuera del alcance de try/catch): antes de leer
    // se anota qué archivo se lee y se borra al terminar. Si la app se cerró a medio
    // leer, al abrirla de nuevo ese archivo queda en la lista de omitidos (no se vuelve
    // a leer) y se registra en "Último error" para saber cuál fue.
    private const val PREFS = "contenido_explicito"
    private const val LEYENDO = "leyendo"
    private const val OMITIDOS = "omitidos"
    @Volatile private var omitidos: Set<String> = emptySet()

    fun revisarCaida(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pendientes = prefs.getStringSet(LEYENDO, emptySet()).orEmpty()
        val previos = prefs.getStringSet(OMITIDOS, emptySet()).orEmpty()
        if (pendientes.isNotEmpty()) {
            RegistroErrores.anotar(context, "La app se cerró leyendo la etiqueta de contenido explícito de:\n" +
                pendientes.joinToString("\n") + "\n\nEse archivo ya no se vuelve a leer.")
            prefs.edit().putStringSet(OMITIDOS, previos + pendientes).remove(LEYENDO).commit()
        }
        omitidos = previos + pendientes
    }

    private val enLectura = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    suspend fun de(context: Context, cancion: Cancion): Estado {
        cache[cancion.id]?.let { return it }
        return withContext(lector) {
            cache[cancion.id] ?: run {
                val clave = cancion.uri.toString()
                val estado = if (clave in omitidos) Estado.SIN_DATO else {
                    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    enLectura.add(clave)
                    prefs.edit().putStringSet(LEYENDO, HashSet(enLectura)).commit()
                    val r = try { MotorNepantla.advertencia(context, cancion.uri) } catch (e: Throwable) { null }
                    enLectura.remove(clave)
                    prefs.edit().putStringSet(LEYENDO, HashSet(enLectura)).apply()
                    deMotor(r?.optString("contenido"))
                }
                // Se guarda siempre (también "sin dato"): cada canción se lee una sola vez
                // por sesión, aunque se vuelva a dibujar al navegar
                cache[cancion.id] = estado
                estado
            }
        }
    }

    // Tras volver a escanear la biblioteca (un archivo pudo cambiar)
    fun olvidar() = cache.clear()
}
