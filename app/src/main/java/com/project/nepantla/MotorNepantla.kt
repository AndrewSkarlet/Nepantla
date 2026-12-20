package com.project.nepantla

import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import org.json.JSONArray
import org.json.JSONObject

// ---------- Puente con el motor de audio nativo (Rust) ----------
//
// La librería libnepantla_motor.so la compila GitHub Actions desde la carpeta
// motor/. Si la app se compiló sin ella (p. ej. en una PC sin Rust), el motor
// no está disponible y la app no puede reproducir (avisa «motor no disponible»).
// @Keep: el optimizador (R8) no debe renombrar esta clase ni sus funciones
// "external", porque el motor las busca por su nombre exacto.
//
// El motor responde en JSON. Lo desconocido llega como null (nunca como 0).
@Keep
object MotorNepantla {
    var disponible = false
        private set
    // Si no se pudo cargar, por qué (se muestra en el Laboratorio)
    var errorCarga: String? = null
        private set

    // Backends de salida (deben coincidir con Backend::desde_entero en Rust)
    enum class Backend(val valor: Int, val nombre: String, val descripcion: String) {
        AAUDIO(0, "AAudio nativo", "Consulta lo que Android aceptó de verdad"),
        CPAL(1, "cpal / Oboe", "Más simple; no expone lo que aceptó Android")
    }

    // ---------- Remuestreo (debe coincidir con remuestreo::Remuestreador en Rust) ----------
    enum class TipoRemuestreo(val clave: String, val nombre: String, val descripcion: String) {
        NINGUNO("NINGUNO", "Ninguno", "El motor no convierte; Android lo hace si hace falta"),
        SOXR("SOXR", "SoXr", "Referencia de calidad: de 16 a 28 bits, fase y filtro ajustables"),
        RUBATO_FFT("RUBATO_FFT", "Rubato FFT", "Rust puro, razón fija: muy rápido y de máxima calidad"),
        RUBATO_SINC("RUBATO_SINC", "Rubato Sinc", "Rust puro, razón ajustable en vivo (base para deriva y velocidad)")
    }
    enum class CalidadSoxr(val clave: String, val nombre: String) {
        RAPIDA("RAPIDA", "Rápida"), BAJA("BAJA", "Baja"), MEDIA("MEDIA", "Media"),
        ALTA("ALTA", "Alta"), MUY_ALTA("MUY_ALTA", "Muy alta")
    }
    enum class FaseSoxr(val clave: String, val nombre: String) {
        LINEAL("LINEAL", "Lineal"), INTERMEDIA("INTERMEDIA", "Intermedia"), MINIMA("MINIMA", "Mínima")
    }

    data class ConfigRemuestreo(
        val tipo: TipoRemuestreo = TipoRemuestreo.NINGUNO,
        val calidad: CalidadSoxr = CalidadSoxr.MUY_ALTA,
        val fase: FaseSoxr = FaseSoxr.LINEAL,
        val empinado: Boolean = false,
        val longitudSinc: Int = 256
    ) {
        fun aJson(): String = JSONObject().apply {
            put("tipo", tipo.clave)
            when (tipo) {
                TipoRemuestreo.SOXR -> { put("calidad", calidad.clave); put("fase", fase.clave); put("empinado", empinado) }
                // 0.15.0 #4: los mismos niveles que SoXR (Alta = cuadrático, Muy alta = cúbico)
                TipoRemuestreo.RUBATO_SINC -> { put("longitud", longitudSinc); put("calidad", calidad.clave) }
                else -> {}
            }
        }.toString()
    }

    fun iniciar(context: Context) {
        if (disponible) return
        disponible = try {
            System.loadLibrary("nepantla_motor")
            nativeIniciar(context.applicationContext)
            true
        } catch (e: Throwable) {
            Log.w("NepantlaMotor", "Motor nativo no disponible", e)
            errorCarga = "${e.javaClass.simpleName}: ${e.message}"
            false
        }
        // El perfil guardado del ecualizador (si Ajustes ya se cargó; si no, lo aplica Ajustes al cargarse)
        if (disponible) AjustesAudio.aplicarEcualizador()
    }

    // Empieza una sesión. Devuelve null si arrancó, o el error en texto.
    // La apertura del archivo y de la salida pasa en el hilo del motor:
    // sus resultados se ven después en estado() y en los eventos.
    // Id de la última sesión que arrancó bien (para saber de quién es la sesión actual)
    @Volatile var ultimaSesion: Long = -1
        private set

    fun reproducir(context: Context, cancion: Cancion, backend: Backend, remuestreo: ConfigRemuestreo = ConfigRemuestreo(), plan: String = "", ganancia: String = ""): String? =
        reproducirUri(context, cancion.uri, backend, remuestreo, plan = plan, ganancia = ganancia)

    // `token`: número con el que la app reconoce esta pista en la foto del motor (0 = sin token).
    // `plan`: JSON del plan de salida del detector (ReglaSalida.Plan.aJson); vacío = sin plan.
    // `ganancia`: petición de ReplayGain de la pista (Sonoridad.peticion); vacío = sin ReplayGain.
    fun reproducirUri(
        context: Context, uri: android.net.Uri, backend: Backend,
        remuestreo: ConfigRemuestreo = ConfigRemuestreo(), token: Long = 0, plan: String = "", ganancia: String = "",
        // 0.15.0 #3: reabre la canción que sonaba con otra configuración: entra con fundido
        fundidoEntrada: Boolean = false
    ): String? {
        if (!disponible) return "El motor no está incluido en esta compilación"
        return try {
            val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
                ?: return "Android no pudo abrir el archivo"
            val extension = extensionDeUri(context, uri)
            // detachFd: el motor se queda con el archivo y lo cierra al terminar
            val r = JSONObject(nativeReproducir(descriptor.detachFd(), extension, backend.valor, remuestreo.aJson(), plan, ganancia, token, fundidoEntrada))
            if (r.has("sesion")) ultimaSesion = r.optLong("sesion")
            r.optJSONObject("error")?.let { "${it.optString("mensaje")} (${it.optString("codigo")})" }
        } catch (e: Throwable) {
            e.message ?: "Error desconocido"
        }
    }

    // Plan de salida que se manda después (lo calcula un hilo aparte): la sesión lo espera antes
    // de abrir la salida, sin bloquear la interfaz
    const val PLAN_PENDIENTE = "PENDIENTE"

    // Entrega el plan a la sesión `sesion` (si sigue siendo la actual). "" = sin plan.
    fun fijarPlan(sesion: Long, plan: String): Boolean =
        disponible && runCatching { nativeFijarPlan(sesion, plan) }.getOrDefault(false)

    // Gapless: el motor abre la pista siguiente en segundo plano mientras suena la actual.
    // Devuelve null si se pidió, o el motivo si no se pudo ni pedir.
    fun prepararSiguiente(context: Context, uri: android.net.Uri, token: Long, ganancia: String = ""): String? {
        if (!disponible) return "El motor no está incluido en esta compilación"
        return try {
            val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
                ?: return "Android no pudo abrir el archivo"
            val r = JSONObject(nativePrepararSiguiente(descriptor.detachFd(), extensionDeUri(context, uri), ganancia, token))
            r.optJSONObject("error")?.let { "${it.optString("mensaje")} (${it.optString("codigo")})" }
        } catch (e: Throwable) {
            e.message ?: "Error desconocido"
        }
    }

    // false = el decodificador ya entró en la pista siguiente (hay que reiniciar la sesión)
    fun cancelarSiguiente(): Boolean = !disponible || runCatching { nativeCancelarSiguiente() }.getOrDefault(true)

    // Análisis EBU R128 de un archivo sin etiquetas (llamar en un hilo de fondo: decodifica
    // todo el archivo). JSON de replaygain::ResultadoAnalisis o {"error": …}. Nunca escribe.
    // Cancela el análisis en curso (vuelve con ANALISIS_CANCELADO)
    fun cancelarAnalisis() { if (disponible) runCatching { nativeCancelarAnalisis() } }

    fun analizarSonoridad(fd: Int, extension: String): JSONObject? =
        if (!disponible) null else runCatching { JSONObject(nativeAnalizarSonoridad(fd, extension)) }.getOrNull()

    fun extensionDeArchivo(context: Context, uri: android.net.Uri): String = extensionDeUri(context, uri)

    private fun extensionDeUri(context: Context, uri: android.net.Uri): String {
        val mime = context.contentResolver.getType(uri)?.substringAfter('/') ?: ""
        return extensionDe(mime).ifEmpty { uri.lastPathSegment?.substringAfterLast('.', "") ?: "" }
    }

    private fun extensionDe(mime: String) = when (mime) {
        "flac", "x-flac" -> "flac"
        "mpeg", "mp3" -> "mp3"
        "mp4", "x-m4a", "aac", "m4a" -> "m4a"
        "wav", "x-wav", "wave" -> "wav"
        "ogg", "vorbis" -> "ogg"
        "opus" -> "opus"
        "aiff", "x-aiff" -> "aiff"
        // Revisión del motor: también los formatos propios (Core además los reconoce por firma)
        "ape", "x-ape", "x-monkeys-audio" -> "ape"
        "wavpack", "x-wavpack" -> "wv"
        "dsf", "x-dsf" -> "dsf"
        "dff", "x-dff" -> "dff"
        else -> ""
    }

    // ---------- Ecualizador v1 (0.13.0, bloque 2) ----------
    // `perfil`: JSON v1 (motor/ECUALIZADOR.md); "" = sin ecualizador. Se aplica a lo que suena y a
    // las sesiones que vengan. Devuelve {"ok": true, "ecualizador": {…}} o {"error": {…}} (con
    // error no cambia nada); null sin motor.
    fun fijarEcualizador(perfil: String): JSONObject? =
        if (!disponible) null else runCatching { JSONObject(nativeFijarEcualizador(perfil)) }.getOrNull()

    // 0.16.0 #2b: curva de respuesta de un perfil a la frecuencia de salida (solo análisis: los
    // mismos coeficientes que suenan). Llamar fuera del hilo principal si son muchos puntos.
    fun respuestaEcualizador(perfil: String, frecuencia: Int = 48_000, puntos: Int = 256): ResultadoEq<CurvaEq> {
        if (!disponible) return ResultadoEq.error(ErrorEq("MOTOR_NO_DISPONIBLE", "Nepantla Core no está disponible"))
        val j = runCatching { JSONObject(nativeRespuestaEcualizador(perfil, frecuencia, puntos)) }.getOrNull()
            ?: return ResultadoEq.error(ErrorEq("ERROR_INTERNO", "El motor no respondió"))
        return CurvaEq.desdeJson(j)
    }

    // Valores especiales de `perfil` en fijarEcualizadorPista (0.16.0 #4D): «sin EQ» es el TEXTO
    // "null" (no un null de Java, que Core rechaza con ARGUMENTO_INVALIDO); "" = volver al global
    const val EQ_PISTA_GLOBAL = ""
    const val EQ_PISTA_SIN_EQ = "null"

    // 0.16.0 #4B: cambia el ecualizador de una pista ya pedida (la actual o la siguiente) por su
    // token. `perfil`: EQ_PISTA_GLOBAL (""); EQ_PISTA_SIN_EQ (el texto "null"); o el texto de un
    // perfil v1 (puede traer "nombre" y "nivel": Core los muestra en sus eventos, no suenan).
    // `hash`: el de la memoria del preamp adaptativo ("" = el del texto). {"ok", "token", "eq"} o
    // {"error": {codigo, mensaje}} (TOKEN_DESCONOCIDO, SIN_SESION o el del perfil); null sin motor.
    // Desde #4C se aplica: la pista que se decodifica cambia ya (rampa o fundido); la siguiente
    // empieza con lo nuevo en su primera muestra.
    fun fijarEcualizadorPista(token: Long, perfil: String, hash: String = ""): JSONObject? =
        if (!disponible) null else runCatching { JSONObject(nativeFijarEcualizadorPista(token, perfil, hash)) }.getOrNull()

    // La pantalla del ecualizador se abrió (true) o se cerró (false): mientras está abierta el motor
    // baja el búfer a 200 ms (400 con APE y DSD) para que un ajuste se oiga pronto. El aviso vale
    // 30 s: renovarlo mientras siga abierta (cada 10 s) y llamar con false al cerrar.
    fun pantallaEcualizador(abierta: Boolean) { if (disponible) runCatching { nativePantallaEcualizador(abierta) } }

    fun pausar(pausa: Boolean) { if (disponible) runCatching { nativePausar(pausa) } }
    fun detener() { if (disponible) runCatching { nativeDetener() } }
    // false = no se pudo (el decodificador ya va en la pista siguiente)
    fun buscar(ms: Long): Boolean = disponible && runCatching { nativeBuscar(ms) }.getOrDefault(false)

    // 0.15.0 #3: cierra la sesión `sesion` (si es la actual) con el fundido de salida de una
    // búsqueda, para reabrir la canción con otra configuración. Devuelve dónde debe seguir la
    // sesión nueva ({"posicion_ms", "token"}) o null si ya no era la actual.
    fun cerrarParaReabrir(sesion: Long): JSONObject? =
        if (!disponible || sesion < 0) null
        else runCatching { JSONObject(nativeCerrarParaReabrir(sesion)) }.getOrNull()?.takeIf { it.has("posicion_ms") }

    // Detiene la sesión actual solo si es la indicada (no la de otro, p. ej. el reproductor)
    fun detenerSi(sesion: Long) {
        if (sesion >= 0 && estadoLigero()?.optLong("sesion", -1) == sesion) detener()
    }

    fun estado(): JSONObject? =
        if (!disponible) null else runCatching { JSONObject(nativeEstado()) }.getOrNull()

    // Lo que usa el sondeo del reproductor, sin métricas (revisión del motor): mucho menos
    // que serializar y leer. Mientras se graba una sesión se sigue usando estado().
    fun estadoLigero(): JSONObject? =
        if (!disponible) null else runCatching { JSONObject(nativeEstadoLigero()) }.getOrNull()

    fun eventos(desde: Long): JSONArray =
        if (!disponible) JSONArray() else runCatching { JSONArray(nativeEventos(desde)) }.getOrDefault(JSONArray())

    fun informe(): JSONObject? =
        if (!disponible) null else runCatching { nativeInforme().takeIf { it != "null" }?.let(::JSONObject) }.getOrNull()

    // Nivel mínimo que el motor guarda: 0 rastreo, 1 depuración, 2 info, 3 advertencia, 4 error
    fun nivelMinimo(nivel: Int) { if (disponible) runCatching { nativeNivelMinimo(nivel) } }

    // ---------- Archivos de prueba (PCM16 / PCM24 / Float32, 44.1 kHz, 30 s) ----------
    // Se escriben en Música/Nepantla/Pruebas para que aparezcan en la biblioteca.
    fun generarPruebas(context: Context): String {
        return generarArchivos(context, listOf(0 to "test_pcm16.wav", 1 to "test_pcm24.wav", 2 to "test_float32.wav"))
    }

    // Segunda batería: PCM 24 bits a 44.1 / 48 / 96 / 192 kHz (misma señal completa)
    fun generarPruebasFrecuencia(context: Context): String =
        generarArchivos(context, listOf(10 to "test_44100.wav", 11 to "test_48000.wav", 12 to "test_96000.wav", 13 to "test_192000.wav"))

    private fun generarArchivos(context: Context, lista: List<Pair<Int, String>>): String {
        if (!disponible) return "El motor no está incluido en esta compilación"
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return "Requiere Android 10 o superior"
        val resolver = context.contentResolver
        val coleccion = android.provider.MediaStore.Audio.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val ruta = "Music/Nepantla/Pruebas/"
        val resultados = mutableListOf<String>()
        lista.forEach { (formato, nombre) ->
            try {
                // Si ya existe (de una vez anterior), se reemplaza
                resolver.delete(coleccion,
                    "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${android.provider.MediaStore.MediaColumns.RELATIVE_PATH}=?",
                    arrayOf(nombre, ruta))
                val valores = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, nombre)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "audio/wav")
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, ruta)
                    put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(coleccion, valores) ?: error("Android no creó el archivo")
                val fd = resolver.openFileDescriptor(uri, "w")?.detachFd() ?: error("No se pudo abrir para escribir")
                val r = JSONObject(nativeGenerarPrueba(fd, formato))
                r.optJSONObject("error")?.let { error(it.optString("mensaje")) }
                resolver.update(uri, android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null)
                resultados += "$nombre ✓"
            } catch (e: Throwable) {
                resultados += "$nombre: ${e.message}"
            }
        }
        return resultados.joinToString("\n") + "\nEn Música/Nepantla/Pruebas. Si no aparecen en la biblioteca, vuelve a abrir la app."
    }

    fun version(): String? = if (!disponible) null else runCatching { nativeVersion() }.getOrNull()

    // Detector de salida (bloque 2): frecuencia del mezclador de la ruta actual (sondeo AAudio). null = desconocida
    fun sondearMezclador(): Int? =
        if (!disponible) null else runCatching { nativeSondearMezclador() }.getOrNull()?.takeIf { it > 0 }

    // Extensiones que Core sabe leer (bloque 5a) → descripción. Vacío si no hay motor.
    val formatosSoportados: Map<String, String> by lazy {
        if (!disponible) emptyMap() else runCatching {
            val a = org.json.JSONArray(nativeFormatosSoportados())
            (0 until a.length()).associate { i -> a.getJSONObject(i).let { it.getString("extension") to it.getString("descripcion") } }
        }.getOrDefault(emptyMap())
    }

    // Advertencia de contenido (explícito) leída por Symphonia, sin decodificar audio.
    // null = el motor no está disponible o Android no abrió el archivo (no se sabe).
    // Llamar fuera del hilo principal: lee el contenedor del archivo.
    fun advertencia(context: Context, uri: android.net.Uri): JSONObject? {
        if (!disponible) return null
        return try {
            val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
            JSONObject(nativeAdvertencia(descriptor.detachFd(), extensionDeUri(context, uri)))
                .takeIf { !it.has("error") }
        } catch (e: Throwable) {
            null
        }
    }

    // Metadatos para la biblioteca propia (bloque 5b): título, artista, álbum, pista,
    // disco, año, género, duración, formato y si hay portada. Lee etiquetas que
    // MediaStore no ve (APEv2, ID3 de DSF/DFF). Llamar fuera del hilo principal.
    fun metadatos(context: Context, uri: android.net.Uri): JSONObject? {
        if (!disponible) return null
        return try {
            val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
            JSONObject(nativeMetadatos(descriptor.detachFd(), extensionDeUri(context, uri))).takeIf { !it.has("error") }
        } catch (e: Throwable) {
            null
        }
    }

    // Bytes de la portada incrustada (JPEG/PNG) leída por Core; null si no hay
    fun portada(context: Context, uri: android.net.Uri): ByteArray? {
        if (!disponible) return null
        return try {
            val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
            nativePortada(descriptor.detachFd(), extensionDeUri(context, uri))
        } catch (e: Throwable) {
            null
        }
    }

    @Keep private external fun nativeMetadatos(fd: Int, extension: String): String
    @Keep private external fun nativePortada(fd: Int, extension: String): ByteArray?
    @Keep private external fun nativeIniciar(contexto: Context)
    @Keep private external fun nativeReproducir(fd: Int, extension: String, backend: Int, remuestreo: String, salida: String, ganancia: String, token: Long, fundidoEntrada: Boolean): String
    @Keep private external fun nativeCerrarParaReabrir(sesion: Long): String
    @Keep private external fun nativeAnalizarSonoridad(fd: Int, extension: String): String
    @Keep private external fun nativeFormatosSoportados(): String
    @Keep private external fun nativeFijarPlan(sesion: Long, salida: String): Boolean
    @Keep private external fun nativePrepararSiguiente(fd: Int, extension: String, ganancia: String, token: Long): String
    @Keep private external fun nativeCancelarSiguiente(): Boolean
    @Keep private external fun nativeFijarEcualizador(perfil: String): String
    @Keep private external fun nativePantallaEcualizador(abierta: Boolean)
    @Keep private external fun nativeRespuestaEcualizador(perfil: String, frecuencia: Int, puntos: Int): String
    @Keep private external fun nativeFijarEcualizadorPista(token: Long, perfil: String, hash: String): String
    @Keep private external fun nativePausar(pausa: Boolean)
    @Keep private external fun nativeDetener()
    @Keep private external fun nativeBuscar(ms: Long): Boolean
    @Keep private external fun nativeEstado(): String
    @Keep private external fun nativeEstadoLigero(): String
    @Keep private external fun nativeCancelarAnalisis()
    @Keep private external fun nativeEventos(desde: Long): String
    @Keep private external fun nativeInforme(): String
    @Keep private external fun nativeNivelMinimo(nivel: Int)
    @Keep private external fun nativeVersion(): String
    @Keep private external fun nativeGenerarPrueba(fd: Int, formato: Int): String
    @Keep private external fun nativeAdvertencia(fd: Int, extension: String): String
    @Keep private external fun nativeSondearMezclador(): Int
}

// Lectura cómoda de JSON: null si falta o es null (nunca inventa 0)
fun JSONObject.textoONulo(clave: String): String? = if (isNull(clave)) null else optString(clave)
fun JSONObject.largoONulo(clave: String): Long? = if (isNull(clave)) null else optLong(clave)
fun JSONObject.decimalONulo(clave: String): Double? = if (isNull(clave)) null else optDouble(clave).takeIf { !it.isNaN() }
