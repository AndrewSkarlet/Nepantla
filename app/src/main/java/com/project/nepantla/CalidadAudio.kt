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
    val uri = UrisCanciones.de(id)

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

// ---------- Ruta de salida activa (0.12.0, bloque 3) ----------
//
// La escribe el reproductor con lo que informa Nepantla Core (foto «ruta_salida»).
// null = no se sabe (ExoPlayer, o sin sesión de Core).
object RutaSalidaActual {
    var texto by mutableStateOf<String?>(null)
        private set
    // ReplayGain aplicado a la pista que suena (la píldora muestra «RG»)
    var replayGain by mutableStateOf(false)
        private set
    // Nombre del dispositivo de salida («FiiO KA3», «Audífonos USB»…)
    var dispositivo by mutableStateOf<String?>(null)
        private set

    // dispositivo: nombre para mostrar del detector (si cambia sin reabrir la salida, el de Core queda viejo)
    fun actualizar(ruta: org.json.JSONObject?, ganancia: org.json.JSONObject? = null, dispositivo: String? = null) {
        this.dispositivo = dispositivo ?: ruta?.textoONulo("dispositivo")
        texto = textoRuta(ruta, this.dispositivo)
        replayGain = gananciaActiva(ganancia)
    }

    fun limpiar() { texto = null; replayGain = false; dispositivo = null }
}

// «Directa 384 kHz» / «Mezclador 48 kHz» (+ « · alterna» si Android rechazó la directa)
fun textoRuta(ruta: org.json.JSONObject?, dispositivo: String? = ruta?.textoONulo("dispositivo")): String? {
    if (ruta == null) return null
    val nombre = when (ruta.optString("ruta")) {
        "DIRECTA" -> "Directa"
        "MEZCLADOR" -> "Mezclador"
        else -> return null
    }
    val hz = ruta.optInt("frecuencia")
    return buildString {
        append(nombre)
        if (hz > 0) append(" ").append(textoKhz(hz))
        if (ruta.optBoolean("alterna")) append(" · alterna")
        if (!dispositivo.isNullOrBlank()) append(" · ").append(dispositivo)
    }
}

// ---------- Ajustes del motor de audio ----------
//
// «Salida directa (prueba)» solo cambia el texto de la píldora cuando suena ExoPlayer:
// con Nepantla Core la píldora muestra la ruta real (RutaSalidaActual).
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
        get() = motorEfectivoDe(motor, MotorNepantla.disponible, RESPALDO_EXOPLAYER)
    // Sin librería nativa y sin respaldo con ExoPlayer: no se puede reproducir (hoy siempre false)
    val motorNoDisponible: Boolean
        get() = faltaMotorSinRespaldo(RESPALDO_EXOPLAYER, MotorNepantla.disponible)

    // Remuestreo del motor Nepantla cuando reproduce para toda la app.
    // Predeterminado: SoXr Muy alta, fase lineal. Con el plan de salida siempre es SoXR
    // de calidad alta o muy alta (se elige en Ajustes).
    var remuestreo by mutableStateOf(REMUESTREO_PREDETERMINADO)
        private set

    // «Frecuencia en salida directa»: 384 kHz fijos (predeterminado) o por familia
    var frecuenciaDirecta by mutableStateOf(ReglaSalida.FrecuenciaDirecta.FIJA_384)
        private set
    // Perfil de salida: calidad (predeterminado) o eficiente
    var perfilSalida by mutableStateOf(ReglaSalida.PerfilSalida.CALIDAD)
        private set
    // Calidad de SoXR en la ruta directa (bloque 7): «alta» por defecto
    var calidadDirecta by mutableStateOf(ReglaSalida.CalidadDirecta.ALTA)
        private set

    // ----- ReplayGain (bloque 4) -----
    var modoRg by mutableStateOf(ModoRg.ALBUM)
        private set
    var preampRg by mutableStateOf(0.0)
        private set
    var referenciaRg by mutableStateOf(REFERENCIA_RG_PREDETERMINADA)
        private set

    // ----- Margen antes de remuestrear y limitador (corrección 3) -----
    var margenRemuestreo by mutableStateOf(MARGEN_PREDETERMINADO_DB)
        private set
    var limitadorSuave by mutableStateOf(true)
        private set

    fun cambiarMargenRemuestreo(valor: Double) {
        val v = redondearMargen(valor)
        if (v == margenRemuestreo) return
        margenRemuestreo = v
        prefs?.edit()?.putFloat(CLAVE_MARGEN, v.toFloat())?.apply()
        alCambiarGanancia?.invoke()
    }

    fun cambiarLimitadorSuave(valor: Boolean) {
        if (valor == limitadorSuave) return
        limitadorSuave = valor
        prefs?.edit()?.putBoolean("limitador_suave", valor)?.apply()
        alCambiarGanancia?.invoke()
    }

    // El reproductor se registra para aplicar el cambio en la canción que suena
    var alCambiarGanancia: (() -> Unit)? = null

    fun cambiarModoRg(valor: ModoRg) {
        if (valor == modoRg) return
        modoRg = valor
        prefs?.edit()?.putString("rg_modo", valor.clave)?.apply()
        alCambiarGanancia?.invoke()
    }

    fun cambiarPreampRg(valor: Double) {
        val v = (Math.round(valor * 2) / 2.0).coerceIn(PREAMP_RG_MIN, PREAMP_RG_MAX)
        if (v == preampRg) return
        preampRg = v
        prefs?.edit()?.putFloat("rg_preamp", v.toFloat())?.apply()
        alCambiarGanancia?.invoke()
    }

    fun cambiarReferenciaRg(valor: Double) {
        if (valor == referenciaRg) return
        referenciaRg = valor
        prefs?.edit()?.putFloat("rg_referencia", valor.toFloat())?.apply()
        alCambiarGanancia?.invoke()
    }

    fun cambiarPerfilSalida(valor: ReglaSalida.PerfilSalida) {
        if (valor == perfilSalida) return
        perfilSalida = valor
        prefs?.edit()?.putString(CLAVE_PERFIL_SALIDA, valor.clave)?.apply()
        // Se vuelve a calcular el plan y se reabre en la misma posición
        PropiedadesAudio.refrescar()
    }

    fun cambiarCalidadDirecta(valor: ReglaSalida.CalidadDirecta) {
        if (valor == calidadDirecta) return
        calidadDirecta = valor
        prefs?.edit()?.putString(CLAVE_CALIDAD_DIRECTA, valor.clave)?.apply()
        // Como la frecuencia: se vuelve a calcular el plan y, si cambió, se reabre donde va
        PropiedadesAudio.refrescar()
    }

    fun cambiarFrecuenciaDirecta(valor: ReglaSalida.FrecuenciaDirecta) {
        if (valor == frecuenciaDirecta) return
        frecuenciaDirecta = valor
        prefs?.edit()?.putString(CLAVE_FRECUENCIA_DIRECTA, valor.clave)?.apply()
        // El reproductor vuelve a calcular el plan y, si cambió, reabre en la misma posición
        PropiedadesAudio.refrescar()
    }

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

    // ---------- Ecualizador v1 (0.13.0, bloque 2) ----------
    // Perfil guardado (JSON v1, motor/ECUALIZADOR.md); "" = sin ecualizador. Solo lo aplica Core.
    // Por ahora uno global; el EQ por canción o playlist elegirá cuál mandar sin cambiar el formato.
    var perfilEcualizador by mutableStateOf("")
        private set

    // Lo valida el motor: si lo rechaza, no se guarda y se devuelve el error ({"error": …}).
    // Sin motor (no cargó) se guarda igual para cuando esté. Devuelve la respuesta del motor.
    fun cambiarEcualizador(perfil: String): org.json.JSONObject? {
        val r = MotorNepantla.fijarEcualizador(perfil)
        if (r?.has("error") == true) return r
        perfilEcualizador = perfil
        prefs?.edit()?.putString(CLAVE_ECUALIZADOR, perfil)?.apply()
        return r
    }

    // Manda el perfil guardado al motor (al cargarse el motor o los ajustes; repetirlo no cambia nada)
    fun aplicarEcualizador() {
        if (prefs != null && perfilEcualizador.isNotEmpty()) MotorNepantla.fijarEcualizador(perfilEcualizador)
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
        remuestreo = soxrParaElPlan(leerRemuestreo(
            p.getString("remuestreo_tipo", null), p.getString("remuestreo_calidad", null),
            p.getString("remuestreo_fase", null), p.getBoolean("remuestreo_empinado", false)
        ))
        frecuenciaDirecta = ReglaSalida.FrecuenciaDirecta.desdeClave(p.getString(CLAVE_FRECUENCIA_DIRECTA, null))
        calidadDirecta = ReglaSalida.CalidadDirecta.desdeClave(p.getString(CLAVE_CALIDAD_DIRECTA, null))
        perfilSalida = ReglaSalida.PerfilSalida.desdeClave(p.getString(CLAVE_PERFIL_SALIDA, null))
        modoRg = ModoRg.desdeClave(p.getString("rg_modo", null))
        preampRg = p.getFloat("rg_preamp", 0f).toDouble().coerceIn(PREAMP_RG_MIN, PREAMP_RG_MAX)
        referenciaRg = p.getFloat("rg_referencia", REFERENCIA_RG_PREDETERMINADA.toFloat()).toDouble()
            .takeIf { it in REFERENCIAS_RG } ?: REFERENCIA_RG_PREDETERMINADA
        // Clave nueva: si alguien tenía guardado el margen anterior (−1 dB fijo), pasa a −3 dB
        margenRemuestreo = redondearMargen(p.getFloat(CLAVE_MARGEN, MARGEN_PREDETERMINADO_DB.toFloat()).toDouble())
        limitadorSuave = p.getBoolean("limitador_suave", true)
        opcionesDesarrollador = p.getBoolean("opcionesDesarrollador", false)
        perfilEcualizador = p.getString(CLAVE_ECUALIZADOR, "") ?: ""
        aplicarEcualizador()
    }

    private const val CLAVE_MARGEN = "margen_remuestreo_v2"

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
            // Con Nepantla Core, la ruta real; si no, el texto de prueba del interruptor
            RutaSalidaActual.texto ?: if (salidaDirecta) "BitPerfect" else "BitPerfect × Mixed"
        } else listOfNotNull(info.formato, RutaSalidaActual.dispositivo).filter { it.isNotEmpty() }.joinToString(" · ")
        return unirPildora(inicio, info.detalle, RutaSalidaActual.replayGain)
    }
}

// «BitPerfect · 24 bits / 96 kHz · RG»: «RG» solo con ReplayGain aplicado
fun unirPildora(inicio: String, detalle: String, replayGain: Boolean): String =
    listOf(inicio, detalle, if (replayGain) "RG" else "").filter { it.isNotEmpty() }.joinToString(" · ")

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

    suspend fun de(context: Context, cancion: Cancion): Estado {
        cache[cancion.id]?.let { return it }
        return withContext(lector) {
            cache[cancion.id] ?: run {
                val r = MotorNepantla.advertencia(context, cancion.uri)
                // Sin motor no se guarda: si después carga, se vuelve a intentar
                val estado = deMotor(r?.optString("contenido"))
                if (r != null) cache[cancion.id] = estado
                estado
            }
        }
    }

    // Tras volver a escanear la biblioteca (un archivo pudo cambiar)
    fun olvidar() = cache.clear()
}
