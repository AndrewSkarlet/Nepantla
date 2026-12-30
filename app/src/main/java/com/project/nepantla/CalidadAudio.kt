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

    // De otro teléfono (Nepantla Red): él ya dijo cómo es, y abrirla sería empezar a bajarla
    if (com.project.nepantla.red.esUriRemota(uri)) {
        val f = runCatching { Telefonos.red?.biblioteca?.ficha(uri) }.getOrNull() ?: return@withContext null
        return@withContext infoDe(f.formato ?: formatoDeArchivo(f.extension.orEmpty(), null), f.bits.takeIf { it > 1 }, f.frecuencia.takeIf { it > 0 })
    }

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
    infoDe(formato, bits, tasa)
        .also { cacheInfo[id] = it }
}

// Con el formato como lo dice formatoDeArchivo
internal fun infoDe(formato: String, bits: Int?, tasa: Int?): InfoAudio {
    val perdida = formato in setOf("MP3", "AAC", "OGG", "Opus")
    val categoria = when {
        formato == "WavPack" -> CategoriaCalidad.WV
        formato == "DSD" -> CategoriaCalidad.DSD
        perdida -> CategoriaCalidad.LOSSY
        (bits ?: 16) >= 24 || (tasa ?: 0) > 48_000 -> CategoriaCalidad.HR
        else -> CategoriaCalidad.SQ
    }
    // En formatos con pérdida la "profundidad de bits" no significa nada: no se muestra
    return InfoAudio(formato, if (perdida) null else bits, tasa?.takeIf { it > 0 }, categoria)
}

// ---------- Ruta de salida activa (0.12.0, bloque 3) ----------
//
// La escribe el reproductor con lo que informa Nepantla Core (foto «ruta_salida»).
// null = no se sabe (sin sesión de Core).
object RutaSalidaActual {
    var texto by mutableStateOf<String?>(null)
        private set
    // ReplayGain aplicado a la pista que suena (la píldora muestra «RG»)
    var replayGain by mutableStateOf(false)
        private set
    // Nombre del dispositivo de salida («FiiO KA3», «Audífonos USB»…)
    var dispositivo by mutableStateOf<String?>(null)
        private set

    // 0.15.0 #5: la cadena real de la pista que suena (pestaña Audio)
    var cadena by mutableStateOf<CadenaCore?>(null)
        private set

    // dispositivo: nombre para mostrar del detector (si cambia sin reabrir la salida, el de Core queda viejo)
    fun actualizar(ruta: org.json.JSONObject?, ganancia: org.json.JSONObject? = null, dispositivo: String? = null, cadena: org.json.JSONObject? = null) {
        this.dispositivo = dispositivo ?: ruta?.textoONulo("dispositivo")
        texto = textoRuta(ruta, this.dispositivo)
        replayGain = gananciaActiva(ganancia)
        leerCadena(cadena)?.let { if (it != this.cadena) this.cadena = it }
    }

    fun limpiar() { texto = null; replayGain = false; dispositivo = null; cadena = null }
}

// «Mezclador 48 kHz · Audífonos con cable». null = no se sabe por dónde sale
fun textoRuta(ruta: org.json.JSONObject?, dispositivo: String? = ruta?.textoONulo("dispositivo")): String? {
    if (ruta == null) return null
    val nombre = when (ruta.optString("ruta")) {
        "MEZCLADOR" -> "Mezclador"
        "USB_EXCLUSIVO" -> "USB directo"
        else -> return null
    }
    val hz = ruta.optInt("frecuencia")
    return buildString {
        append(nombre)
        if (hz > 0) append(" ").append(textoKhz(hz))
        if (!dispositivo.isNullOrBlank()) append(" · ").append(dispositivo)
    }
}

// ---------- Ajustes del motor de audio ----------
//
// La píldora del reproductor muestra la ruta real de Nepantla Core (RutaSalidaActual).
object AjustesAudio {
    // La píldora del reproductor muestra la ruta de salida completa, con el mezclador, y no solo el dispositivo.
    // (0.15.0 #5: antes `modoAvanzado`; chocaba con el modo de salida Avanzado. Misma preferencia.)
    var pildoraMuestraRuta by mutableStateOf(false)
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

    // Sin la librería nativa no se puede reproducir (Nepantla Core es el único motor)
    val motorNoDisponible: Boolean
        get() = faltaMotor(MotorNepantla.disponible)

    // ----- Modo de salida (0.15.0 #5): Automático (predeterminado), Manual o Avanzado -----
    var modoAudio by mutableStateOf(ModoAudio.AUTOMATICO)
        private set

    // Lo que el usuario eligió en Manual o Avanzado (se conserva al pasar a Automático)
    var remuestreoElegido by mutableStateOf(REMUESTREO_PREDETERMINADO)
        private set

    // Remuestreo que usa el motor: el del modo (remuestreoDelModo). En Automático, SoXR Muy alta.
    var remuestreo by mutableStateOf(REMUESTREO_PREDETERMINADO)
        private set

    // ----- ReplayGain (bloque 4) -----
    var modoRg by mutableStateOf(ModoRg.AUTOMATICO)
        private set
    var preampRg by mutableStateOf(0.0)
        private set
    var referenciaRg by mutableStateOf(REFERENCIA_RG_PREDETERMINADA)
        private set

    // ----- «Ahorro para teléfonos modestos» (0.32.0) -----
    // Apagado de fábrica: todo en 64 bits y con lo mejor. Encendido, solo lo que de verdad ahorra: SoXR Alta en vez
    // de Muy alta, y DSD ligero con sus filtros en 32 bits. El remuestreo cambia en la canción que suena; lo de DSD, en
    // la siguiente que se abra.
    var ahorro by mutableStateOf(false)
        private set
    // El que se manda al motor
    val remuestreoDelMotor: MotorNepantla.ConfigRemuestreo get() = conAhorro(remuestreo, ahorro)

    fun cambiarAhorro(valor: Boolean) {
        val antes = remuestreoDelMotor
        ahorro = valor
        prefs?.edit()?.putBoolean(CLAVE_AHORRO, valor)?.apply()
        if (remuestreoDelMotor != antes) alCambiarRemuestreo?.invoke()
    }

    // ----- TEMPORAL (0.23.0): crossfade, para probarlo en el teléfono (Andrew lo rediseña) -----
    // Segundos de 0 (apagado) a 12; curva; y si se respetan las pistas seguidas de un álbum
    var crossfadeS by mutableStateOf(0)
        private set
    var crossfadeLineal by mutableStateOf(false)
        private set
    var crossfadeRespetaAlbumes by mutableStateOf(true)
        private set
    // ----- BitPerfect (BitPerfect.kt) -----
    // Encendido, nada cambia las muestras: ni ecualizador, ni volumen parejo, ni crossfade, crossfeed, efectos, velocidad o tono. Los ajustes
    // no se tocan, solo no rigen: al apagarlo vuelven como estaban. Empieza apagado, salvo con `recordarDirecto`
    var bitPerfect by mutableStateOf(false)
        private set
    // Una canción que el DAC no acepta sigue sonando, convertida (Andrew, 29 dic 2026: así de fábrica). Apagado, se detiene y lo dice
    var seguirSiNoCabe by mutableStateOf(true)
        private set
    fun cambiarSeguirSiNoCabe(valor: Boolean) {
        if (valor == seguirSiNoCabe) return
        seguirSiNoCabe = valor
        prefs?.edit()?.putBoolean(CLAVE_SEGUIR_SI_NO_CABE, valor)?.apply()
        UsbDac.alCambiarAjuste(deBitPerfect = true)
    }
    // BitperfectXMixed: todas las canciones a la misma frecuencia. null = cada una a la suya. Si el DAC no la tiene, no rige
    var frecuenciaXMixed by mutableStateOf<Int?>(null)
        private set
    fun cambiarFrecuenciaXMixed(hz: Int?) {
        if (hz == frecuenciaXMixed) return
        frecuenciaXMixed = hz
        prefs?.edit()?.putInt(CLAVE_FRECUENCIA_XMIXED, hz ?: 0)?.apply()
        UsbDac.alCambiarAjuste(deBitPerfect = false)
    }

    // Volver al abrir a BitPerfect o BitperfectXMixed (pedido por Andrew, 26 dic 2026). Apagado de fábrica
    var recordarDirecto by mutableStateOf(false)
        private set
    fun cambiarRecordarDirecto(valor: Boolean) {
        recordarDirecto = valor
        prefs?.edit()?.putBoolean(CLAVE_DIRECTO_RECORDAR, valor)?.apply()
    }

    // Devolverle el DAC a Android al pausar. Encendido de fábrica; Andrew pidió que se pueda apagar (30 dic 2026)
    var soltarAlPausar by mutableStateOf(true)
        private set
    fun cambiarSoltarAlPausar(valor: Boolean) {
        soltarAlPausar = valor
        prefs?.edit()?.putBoolean(CLAVE_DIRECTO_SOLTAR, valor)?.apply()
        UsbDac.aplicarSoltarAlPausar()
    }

    // El que dejó encendido quien usa la app; null = ninguno. Que se vaya el DAC o se cierre la app no lo cambia
    var directoElegido: ModoDirecto?
        get() = ModoDirecto.entries.firstOrNull { it.name == prefs?.getString(CLAVE_DIRECTO_MODO, null) }
        set(valor) { prefs?.edit()?.putString(CLAVE_DIRECTO_MODO, valor?.name)?.apply() }

    // Los DAC, por fabricante y modelo, en que se aceptó que BitPerfect salga al máximo porque no dejan mover su volumen
    var dacsAlMaximo: Set<String>
        get() = prefs?.getStringSet(CLAVE_DIRECTO_AL_MAXIMO, null)?.toSet().orEmpty()
        set(valor) { prefs?.edit()?.putStringSet(CLAVE_DIRECTO_AL_MAXIMO, valor)?.apply() }

    // Se marca antes de volver a él y se quita después: si sigue marcado, volver cerró la app, y no se repite. Con commit, para que quede aunque se cierre
    var directoSinTerminar: Boolean
        get() = prefs?.getBoolean(CLAVE_DIRECTO_SIN_TERMINAR, false) == true
        set(valor) { prefs?.edit()?.putBoolean(CLAVE_DIRECTO_SIN_TERMINAR, valor)?.commit() }

    // El volumen parejo que rige en lo que no viene de una lista con el suyo
    val modoRgVigente: ModoRg get() = modoRgDe(SonidoDeLista.GENERAL)
    // Cada canción lleva el suyo en su petición, así que se pregunta por su lista y no por la que suena
    fun modoRgDe(sonido: SonidoDeLista): ModoRg = if (bitPerfect) ModoRg.APAGADO else sonido.modoRg ?: modoRg

    // ----- El sonido propio de la lista que suena (SonidoDeLista.kt) -----
    // Lo pone el reproductor al empezar cada canción. No se guarda aquí, y los ajustes generales no se tocan
    var listaQueSuena by mutableStateOf<String?>(null)
        private set
    var sonidoDeLista by mutableStateOf(SonidoDeLista.GENERAL)
        private set
    // Velocidad y tono movidos mientras rigen los de una lista: son los de ella (el reproductor los guarda)
    var alCambiarTempoDeLista: ((lista: String, tempo: AjusteTempo) -> Unit)? = null

    // La canción que suena, si la velocidad y el tono que rigen son los suyos («Recordar para esta canción»)
    var cancionConTempo by mutableStateOf<Long?>(null)
        private set
    var alCambiarTempoDeCancion: ((id: Long, tempo: AjusteTempo?) -> Unit)? = null

    // `cancionConTempo`: `sonido` ya trae el tempo de esa canción
    fun fijarSonidoDeLista(lista: String?, sonido: SonidoDeLista, cancionConTempo: Long? = null) {
        if (lista == listaQueSuena && sonido == sonidoDeLista && cancionConTempo == this.cancionConTempo) return
        listaQueSuena = lista
        this.cancionConTempo = cancionConTempo
        sonidoDeLista = sonido
        aplicarCrossfade()
        aplicarTempo()
    }

    // Lo llama UsbDac, que después reabre la canción: ahí entran el volumen parejo y el ecualizador de cada una
    fun fijarBitPerfect(valor: Boolean) {
        if (valor == bitPerfect) return
        bitPerfect = valor
        MotorNepantla.fijarEcualizador(ecualizadorVigente())
        aplicarCrossfade()
        aplicarCrossfeed()
        aplicarEfectos()
        aplicarTempo()
    }
    private fun ecualizadorVigente() = if (bitPerfect) "" else perfilEcualizador

    // Lo que rige ahora, en ms
    val crossfadeMs: Int get() = crossfadeVigenteMs(sonidoDeLista.crossfadeS ?: crossfadeS, bitPerfect)
    // El reproductor vuelve a pedir la siguiente (su crossfade va en la petición)
    var alCambiarCrossfade: (() -> Unit)? = null

    fun cambiarCrossfade(segundos: Int = crossfadeS, lineal: Boolean = crossfadeLineal, respetaAlbumes: Boolean = crossfadeRespetaAlbumes) {
        crossfadeS = segundos.coerceIn(0, CROSSFADE_MAXIMO_S)
        crossfadeLineal = lineal
        crossfadeRespetaAlbumes = respetaAlbumes
        prefs?.edit()?.putInt(CLAVE_CROSSFADE, crossfadeS)?.putBoolean(CLAVE_CROSSFADE_LINEAL, lineal)
            ?.putBoolean(CLAVE_CROSSFADE_ALBUMES, respetaAlbumes)?.apply()
        aplicarCrossfade()
        alCambiarCrossfade?.invoke()
    }

    fun aplicarCrossfade() = MotorNepantla.crossfade(crossfadeMs, crossfadeLineal)

    // ----- Crossfeed para audífonos (0.32.0; Crossfeed.kt) -----
    var crossfeed by mutableStateOf(NivelCrossfeed.APAGADO)
        private set

    fun cambiarCrossfeed(nivel: NivelCrossfeed) {
        crossfeed = nivel
        prefs?.edit()?.putString(CLAVE_CROSSFEED, nivel.name)?.apply()
        aplicarCrossfeed()
    }

    // También cada vez que se detecta la salida (DetectorSalida.detectar): al pasar de los audífonos a la bocina se quita solo
    fun aplicarCrossfeed(deteccion: DetectorSalida.Deteccion? = PropiedadesAudio.enCache("deteccion")) {
        val clave = Audifonos.salidaActual(deteccion)?.first
        MotorNepantla.crossfeed(crossfeedVigente(crossfeed, clave, Audifonos.marca(clave), bitPerfect).ordinal)
    }

    // ----- Fundido al pausar, balance, mono, compresor, sonido más abierto y reverberación (EfectosSonido.kt) -----
    var efectos by mutableStateOf(EfectosSonido())
        private set

    fun cambiarEfectos(e: EfectosSonido) {
        efectos = e.acotado()
        prefs?.edit()?.putString(CLAVE_FUNDIDO_PAUSA, efectos.fundidoPausa.name)?.putInt(CLAVE_BALANCE, efectos.balance)?.putBoolean(CLAVE_MONO, efectos.mono)
            ?.putString(CLAVE_COMPRESOR, efectos.compresor.name)?.putInt(CLAVE_ANCHO, efectos.ancho)
            ?.putString(CLAVE_SALA, efectos.sala.name)?.putInt(CLAVE_REVERBERACION, efectos.reverberacion)?.apply()
        aplicarEfectos()
    }

    fun aplicarEfectos() = MotorNepantla.efectos(efectosVigentes(efectos, bitPerfect, UsbDac.extraDeNepantla()))

    // Directo al DAC: hasta dónde llega la barra de volumen (VolumenDelDac.kt)
    var topeVolumen by mutableStateOf(TOPE_DE_FABRICA)
        private set
    fun cambiarTopeVolumen(tope: Int) {
        val v = acotarTope(tope)
        if (v == topeVolumen) return
        topeVolumen = v
        prefs?.edit()?.putInt(CLAVE_TOPE_VOLUMEN, v)?.apply()
        // Si iba más arriba, baja al tope nuevo
        ReproductorEnUso.fijarVolumenDelDac()
    }

    // ----- Velocidad y tono (0.23.0): la hoja del reproductor (HojaVelocidadTono) -----
    var tempoPedido by mutableStateOf(AjusteTempo())
        private set
    // El de la canción, el de la lista que suena o el general
    val tempoElegido: AjusteTempo get() = sonidoDeLista.tempo ?: tempoPedido
    // Lo que rige ahora (con BitPerfect, normal)
    val tempo: AjusteTempo get() = tempoVigente(tempoElegido, bitPerfect)
    // El que regirá al sonar una canción con ese sonido
    fun tempoDe(sonido: SonidoDeLista): AjusteTempo = tempoVigente(sonido.tempo ?: tempoPedido, bitPerfect)
    // El reproductor: velocidad que ve Media3 y, si cambia si la hay o no, el plan de salida
    var alCambiarTempo: ((antes: AjusteTempo, ahora: AjusteTempo) -> Unit)? = null
    private var tempoAplicado = AjusteTempo()

    fun cambiarTempo(a: AjusteTempo) {
        cancionConTempo?.let { alCambiarTempoDeCancion?.invoke(it, a.acotado()); return }
        val lista = listaQueSuena
        // El general no se oiría: manda el de la lista
        if (lista != null && sonidoDeLista.tempo != null) { alCambiarTempoDeLista?.invoke(lista, a.acotado()); return }
        cambiarTempoGeneral(a)
    }

    // «Recordar para esta canción». Al encenderlo, lo movido pasa a ser solo de ella: el general, si de ahí salía, vuelve a la normal
    fun recordarTempo(id: Long, si: Boolean) {
        if (!si) { alCambiarTempoDeCancion?.invoke(id, null); return }
        val suyo = tempoElegido
        val eraElGeneral = sonidoDeLista.tempo == null
        // Antes de tocar el general, para que lo que suena no cambie ni un momento
        fijarSonidoDeLista(listaQueSuena, sonidoDeLista.copy(tempo = suyo), id)
        alCambiarTempoDeCancion?.invoke(id, suyo)
        if (eraElGeneral) cambiarTempoGeneral(AjusteTempo())
    }

    // El general, aunque ahora mande otro
    fun cambiarTempoGeneral(a: AjusteTempo) {
        tempoPedido = a.acotado()
        prefs?.edit()?.putFloat(CLAVE_VELOCIDAD, tempoPedido.velocidad)?.putFloat(CLAVE_SEMITONOS, tempoPedido.semitonos)
            ?.putBoolean(CLAVE_MANTENER_TONO, tempoPedido.mantenerTono)?.apply()
        aplicarTempo()
    }

    fun aplicarTempo() {
        val (antes, ahora) = tempoAplicado to tempo
        MotorNepantla.velocidadTono(ahora)
        if (antes == ahora) return
        tempoAplicado = ahora
        alCambiarTempo?.invoke(antes, ahora)
    }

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
        prefs?.edit()?.putString(CLAVE_RG_MODO, valor.clave)?.apply()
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

    // Lo elegido en Manual o Avanzado. En Automático no cambia lo que suena.
    fun cambiarRemuestreo(pedido: MotorNepantla.ConfigRemuestreo) {
        val elegido = remuestreoParaElPlan(pedido, avanzado = modoAudio == ModoAudio.AVANZADO)
        if (elegido == remuestreoElegido) return
        remuestreoElegido = elegido
        prefs?.edit()
            ?.putString("remuestreo_tipo", elegido.tipo.name)
            ?.putString("remuestreo_calidad", elegido.calidad.name)
            ?.putString("remuestreo_fase", elegido.fase.name)
            ?.putBoolean("remuestreo_empinado", elegido.empinado)
            ?.putInt("remuestreo_longitud_sinc", elegido.longitudSinc)
            ?.apply()
        actualizarRemuestreo()
    }

    // «A tu gusto»: se guarda lo elegido y, si estaba en Automático, se pasa a Manual, de una vez
    fun elegirRemuestreo(pedido: MotorNepantla.ConfigRemuestreo) {
        cambiarRemuestreo(pedido)
        if (modoAudio == ModoAudio.AUTOMATICO) cambiarModoAudio(ModoAudio.MANUAL)
    }

    fun elegirEstilo(estilo: EstiloSonido) {
        if (estilo.modo == ModoAudio.MANUAL) elegirRemuestreo(estilo.remuestreo) else cambiarModoAudio(estilo.modo)
    }

    // Lo del remuestreo y la salida, como de fábrica. Avanzado sigue en Avanzado
    fun reiniciarSalida() {
        cambiarRemuestreo(REMUESTREO_PREDETERMINADO)
        cambiarBitsSalida(BitsSalida.AUTOMATICO)
        cambiarFrecuenciaSalida(FRECUENCIA_AUTOMATICA)
        cambiarBackendSalida(BackendSalida.AAUDIO)
        if (modoAudio == ModoAudio.MANUAL) cambiarModoAudio(ModoAudio.AUTOMATICO)
    }

    // Todo lo de la página Audio, como de fábrica. No toca el ecualizador, el margen ni los ajustes DSD
    fun reiniciarAudio() {
        reiniciarSalida()
        cambiarCrossfade(segundos = 0, lineal = false, respetaAlbumes = true)
        cambiarModoRg(ModoRg.AUTOMATICO)
        // Los de debajo del ecualizador se quedan, como él
        cambiarEfectos(efectos.copy(fundidoPausa = FundidoPausa.CORTO, balance = 0, mono = false))
        cambiarPildoraMuestraRuta(false)
        cambiarRecordarDirecto(false)
        cambiarSoltarAlPausar(true)
        cambiarSeguirSiNoCabe(true)
        cambiarFrecuenciaXMixed(null)
        cambiarTopeVolumen(TOPE_DE_FABRICA)
    }

    // Avanzado → Simple: si no se tocó el remuestreo, el automático; si se tocó, sigue lo elegido
    fun modoAlSalirDeAvanzado(): ModoAudio = if (remuestreoElegido == REMUESTREO_PREDETERMINADO) ModoAudio.AUTOMATICO else ModoAudio.MANUAL

    fun cambiarModoAudio(modo: ModoAudio) {
        if (modo == modoAudio) return
        val antes = huellaSalida()
        modoAudio = modo
        prefs?.edit()?.putString("modo_audio", modo.name)?.apply()
        // Lo elegido se vuelve a ajustar a lo que permite el modo nuevo
        remuestreoElegido = remuestreoParaElPlan(remuestreoElegido, avanzado = modo == ModoAudio.AVANZADO)
        actualizarRemuestreo()
        avisarSalida(antes)
    }

    // ----- Avanzado: bits, frecuencia (0.15.0 #6). Solo cambian algo en modo Avanzado -----
    var bitsSalida by mutableStateOf(BitsSalida.AUTOMATICO)
        private set
    // FRECUENCIA_AUTOMATICA, FRECUENCIA_PISTA o Hz
    var frecuenciaSalida by mutableStateOf(FRECUENCIA_AUTOMATICA)
        private set

    fun cambiarBitsSalida(bits: BitsSalida) {
        if (!bits.disponible || bits == bitsSalida) return
        val antes = huellaSalida()
        bitsSalida = bits
        prefs?.edit()?.putString("bits_salida", bits.name)?.apply()
        avisarSalida(antes)
    }

    fun cambiarFrecuenciaSalida(hz: Int) {
        val valida = frecuenciaValida(hz)
        if (valida == frecuenciaSalida) return
        val antes = huellaSalida()
        frecuenciaSalida = valida
        prefs?.edit()?.putInt("frecuencia_salida", valida)?.apply()
        avisarSalida(antes)
    }

    // 0.34.6: AAudio o AudioTrack. Vale en todos los modos
    var backendSalida by mutableStateOf(BackendSalida.AAUDIO)
        private set

    fun cambiarBackendSalida(b: BackendSalida) {
        if (!b.disponible || b == backendSalida) return
        val antes = huellaSalida()
        backendSalida = b
        prefs?.edit()?.putString("backend_salida", b.name)?.apply()
        avisarSalida(antes)
    }

    // El plan del detector con los bits y la frecuencia elegidos (lo usa el reproductor)
    fun planConAjustes(plan: ReglaSalida.Plan): ReglaSalida.Plan = UsbDac.plan() ?:
        planConTempo(planDelModo(plan, bitsSalida, frecuenciaSalida, remuestreo), tempo).copy(audioTrack = backendSalida == BackendSalida.AUDIOTRACK)

    // Lo que cambia el plan: si cambió, la canción que suena se reabre con el plan nuevo
    internal fun huellaSalida(): Any? = Triple(backendSalida, bitsSalida, frecuenciaSalida)

    private fun avisarSalida(antes: Any?) {
        if (huellaSalida() != antes) alCambiarSalida?.invoke()
    }

    // El reproductor se registra para reaplicar bits y frecuencia en la canción que suena
    var alCambiarSalida: (() -> Unit)? = null

    // El remuestreo efectivo; si cambió, se oye ya (0.15.0 #3: reaplicarConfiguracion, agrupado)
    private fun actualizarRemuestreo() {
        val efectivo = remuestreoDelModo(modoAudio, remuestreoElegido)
        if (efectivo == remuestreo) return
        remuestreo = efectivo
        alCambiarRemuestreo?.invoke()
    }

    // El reproductor se registra para reaplicar el remuestreo en la canción que suena
    var alCambiarRemuestreo: (() -> Unit)? = null

    // ---------- Ecualizador v1 (0.13.0, bloque 2) ----------
    // Perfil guardado (JSON v1, motor/ECUALIZADOR.md); "" = sin ecualizador. Solo lo aplica Core.
    // Desde 0.16.0 #4D es el texto del perfil GLOBAL (el asignado en nepantla_eq.db, o su borrador): lo
    // que Core usa en lo que no trae su propio EQ. Las
    // canciones del reproductor llevan cada una el suyo (EqPorPista.kt).
    var perfilEcualizador by mutableStateOf("")
        private set

    // El global que suena: el perfil asignado o lo que se está moviendo sin guardar (AlmacenEq). Lo valida el motor: si lo
    // rechaza, no cambia nada y se devuelve el error ({"error": …}). Sin motor se guarda igual, para cuando esté
    fun fijarEcualizadorGlobal(perfil: String): org.json.JSONObject? {
        val r = MotorNepantla.fijarEcualizador(perfil)
        if (r?.has("error") == true) return r
        perfilEcualizador = perfil
        // Se guarda, pero no suena mientras dure
        if (bitPerfect) MotorNepantla.fijarEcualizador("")
        prefs?.edit()?.putString(CLAVE_ECUALIZADOR, perfil)?.apply()
        return r
    }

    // Manda el perfil guardado al motor (al cargarse el motor o los ajustes; repetirlo no cambia nada)
    fun aplicarEcualizador() {
        if (prefs != null && ecualizadorVigente().isNotEmpty()) MotorNepantla.fijarEcualizador(ecualizadorVigente())
    }

    private var prefs: SharedPreferences? = null

    fun iniciar(context: Context) {
        if (prefs != null) return
        val p = context.getSharedPreferences("nepantla_ajustes", Context.MODE_PRIVATE)
        prefs = p
        pildoraMuestraRuta = p.getBoolean("audioAvanzado", false)
        volumenVisible = p.getBoolean("volumenVisible", true)
        portadaLigera = p.getBoolean("portadaLigera", false)
        // Sin modo guardado: Automático
        modoAudio = ModoAudio.desdeClave(p.getString("modo_audio", null)) ?: ModoAudio.AUTOMATICO
        remuestreoElegido = remuestreoParaElPlan(leerRemuestreo(
            p.getString("remuestreo_tipo", null), p.getString("remuestreo_calidad", null),
            p.getString("remuestreo_fase", null), p.getBoolean("remuestreo_empinado", false),
            p.getInt("remuestreo_longitud_sinc", LONGITUD_SINC_PREDETERMINADA)
        ), avanzado = modoAudio == ModoAudio.AVANZADO)
        remuestreo = remuestreoDelModo(modoAudio, remuestreoElegido)
        bitsSalida = BitsSalida.desdeClave(p.getString("bits_salida", null))
        frecuenciaSalida = frecuenciaValida(p.getInt("frecuencia_salida", FRECUENCIA_AUTOMATICA))
        backendSalida = BackendSalida.desdeClave(p.getString("backend_salida", null))
        modoRg = ModoRg.desdeClave(p.getString(CLAVE_RG_MODO, null))
        preampRg = p.getFloat("rg_preamp", 0f).toDouble().coerceIn(PREAMP_RG_MIN, PREAMP_RG_MAX)
        referenciaRg = p.getFloat("rg_referencia", REFERENCIA_RG_PREDETERMINADA.toFloat()).toDouble()
            .takeIf { it in REFERENCIAS_RG } ?: REFERENCIA_RG_PREDETERMINADA
        margenRemuestreo = redondearMargen(p.getFloat(CLAVE_MARGEN, MARGEN_PREDETERMINADO_DB.toFloat()).toDouble())
        limitadorSuave = p.getBoolean("limitador_suave", true)
        ahorro = p.getBoolean(CLAVE_AHORRO, false)
        recordarDirecto = p.getBoolean(CLAVE_DIRECTO_RECORDAR, false)
        soltarAlPausar = p.getBoolean(CLAVE_DIRECTO_SOLTAR, true)
        topeVolumen = acotarTope(p.getInt(CLAVE_TOPE_VOLUMEN, TOPE_DE_FABRICA))
        seguirSiNoCabe = p.getBoolean(CLAVE_SEGUIR_SI_NO_CABE, true)
        frecuenciaXMixed = p.getInt(CLAVE_FRECUENCIA_XMIXED, 0).takeIf { it > 0 }
        Audifonos.iniciar(context)
        crossfeed = NivelCrossfeed.desdeClave(p.getString(CLAVE_CROSSFEED, null))
        efectos = EfectosSonido(
            FundidoPausa.desdeClave(p.getString(CLAVE_FUNDIDO_PAUSA, null)), p.getInt(CLAVE_BALANCE, 0), p.getBoolean(CLAVE_MONO, false),
            NivelCompresor.desdeClave(p.getString(CLAVE_COMPRESOR, null)), p.getInt(CLAVE_ANCHO, 0),
            TipoSala.desdeClave(p.getString(CLAVE_SALA, null)), p.getInt(CLAVE_REVERBERACION, REVERBERACION_DE_FABRICA)
        ).acotado()
        crossfadeS = p.getInt(CLAVE_CROSSFADE, 0).coerceIn(0, CROSSFADE_MAXIMO_S) // TEMPORAL (0.23.0)
        crossfadeLineal = p.getBoolean(CLAVE_CROSSFADE_LINEAL, false)
        crossfadeRespetaAlbumes = p.getBoolean(CLAVE_CROSSFADE_ALBUMES, true)
        perfilEcualizador = p.getString(CLAVE_ECUALIZADOR, "") ?: ""
        tempoPedido = AjusteTempo(p.getFloat(CLAVE_VELOCIDAD, 1f), p.getFloat(CLAVE_SEMITONOS, 0f), p.getBoolean(CLAVE_MANTENER_TONO, true)).acotado()
        aplicarEcualizador()
        aplicarCrossfade()
        aplicarCrossfeed()
        aplicarEfectos()
        aplicarTempo()
        Vibracion.iniciar(context)
        Extensiones.iniciar(context)
        AjustesVisual.iniciar(context)
    }

    private const val CLAVE_MARGEN = "margen_remuestreo"
    const val CLAVE_AHORRO = "ahorro_modesto"
    const val CLAVE_DIRECTO_RECORDAR = "directo_recordar"
    const val CLAVE_DIRECTO_SOLTAR = "directo_soltar_al_pausar"
    const val CLAVE_SEGUIR_SI_NO_CABE = "bitperfect_seguir"
    const val CLAVE_FRECUENCIA_XMIXED = "xmixed_frecuencia"
    const val CLAVE_TOPE_VOLUMEN = "directo_tope_volumen"
    const val CLAVE_DIRECTO_MODO = "directo_modo"
    const val CLAVE_DIRECTO_AL_MAXIMO = "directo_al_maximo"
    const val CLAVE_DIRECTO_SIN_TERMINAR = "directo_sin_terminar"
    const val CLAVE_CROSSFEED = "crossfeed"
    const val CLAVE_FUNDIDO_PAUSA = "fundido_pausa"
    const val CLAVE_BALANCE = "balance"
    const val CLAVE_MONO = "mono"
    const val CLAVE_COMPRESOR = "compresor"
    const val CLAVE_ANCHO = "sonido_abierto"
    const val CLAVE_SALA = "reverberacion_sala"
    const val CLAVE_REVERBERACION = "reverberacion"
    // TEMPORAL (0.23.0): crossfade
    const val CLAVE_CROSSFADE = "crossfade_s"
    const val CLAVE_CROSSFADE_LINEAL = "crossfade_lineal"
    const val CLAVE_RG_MODO = "replaygain_modo"
    const val CLAVE_CROSSFADE_ALBUMES = "crossfade_respeta_albumes"
    // Velocidad y tono (0.23.0)
    const val CLAVE_VELOCIDAD = "velocidad"
    const val CLAVE_SEMITONOS = "tono_semitonos"
    const val CLAVE_MANTENER_TONO = "mantener_tono"

    fun cambiarVolumenVisible(valor: Boolean) {
        volumenVisible = valor
        prefs?.edit()?.putBoolean("volumenVisible", valor)?.apply()
    }

    fun cambiarPildoraMuestraRuta(valor: Boolean) {
        pildoraMuestraRuta = valor
        prefs?.edit()?.putBoolean("audioAvanzado", valor)?.apply()
    }

    // Texto de la píldora central del reproductor
    fun textoPildora(info: InfoAudio): String {
        val ruta = RutaSalidaActual
        val salida = if (pildoraMuestraRuta) ruta.texto ?: ruta.dispositivo else ruta.dispositivo
        return textoPildora(info, modoDirecto(ruta.cadena, UsbDac.exclusivo != null, bitPerfect)?.titulo, salida, ruta.replayGain)
    }

    // El color de la píldora. null = el de siempre
    fun modoEnPildora(): ModoDeSalida? = modoDirecto(RutaSalidaActual.cadena, UsbDac.exclusivo != null, bitPerfect)
}

// Cómo va directo al DAC. Lo dice Core de la canción que suena, no el botón: con BitPerfect encendido, una que no
// llega intacta va por BitperfectXMixed: a esa solo la procesó Nepantla. null = no se sabe, o no va directo
fun modoDirecto(cadena: CadenaCore?, exclusivo: Boolean, bitPerfect: Boolean): ModoDeSalida? = when {
    !exclusivo || cadena == null || cadena.backend != BACKEND_USB -> null
    !bitPerfect -> ModoDeSalida.XMIXED
    cadena.cambios == null || "ANDROID" in cadena.cambios -> null
    cadena.cambios.isEmpty() -> ModoDeSalida.BITPERFECT
    else -> ModoDeSalida.XMIXED
}

// Como la pidió Andrew: por dónde sale y los números del archivo, sin su formato (26 dic 2026). Directo al DAC, solo el nombre del modo (29 dic 2026)
fun textoPildora(info: InfoAudio, modo: String?, salida: String?, replayGain: Boolean): String =
    (modo ?: unirPildora(salida.orEmpty(), info.detalle, replayGain))
        // Sin nada que decir quedaría vacía
        .ifEmpty { info.formato }

// «EarPods · 24-bit · 96 kHz · RG»: «RG» solo con ReplayGain aplicado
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
