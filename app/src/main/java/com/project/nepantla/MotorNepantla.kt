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
    // Si no se pudo cargar, por qué
    var errorCarga: String? = null
        private set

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

    // Hora a la que se cargó: sus eventos cuentan los milisegundos desde aquí
    @Volatile var cargadoMs = 0L
        private set

    fun iniciar(context: Context) {
        if (disponible) return
        disponible = try {
            System.loadLibrary("nepantla_motor")
            nativeIniciar(context.applicationContext)
            cargadoMs = System.currentTimeMillis()
            true
        } catch (e: Throwable) {
            Log.w("NepantlaMotor", "Motor nativo no disponible", e)
            errorCarga = "${e.javaClass.simpleName}: ${e.message}"
            false
        }
        // El perfil guardado del ecualizador (si Ajustes ya se cargó; si no, lo aplica Ajustes al cargarse)
        if (disponible) { AjustesAudio.aplicarEcualizador(); AjustesAudio.aplicarCrossfade(); AjustesAudio.aplicarCrossfeed(); AjustesAudio.aplicarEfectos(); AjustesAudio.aplicarTempo(); Vibracion.aplicar() }
    }

    // Empieza una sesión. Devuelve null si arrancó, o el error en texto.
    // La apertura del archivo y de la salida pasa en el hilo del motor:
    // sus resultados se ven después en estado() y en los eventos.
    // Id de la última sesión que arrancó bien (para saber de quién es la sesión actual)
    @Volatile var ultimaSesion: Long = -1
        private set

    fun reproducir(context: Context, cancion: Cancion, remuestreo: ConfigRemuestreo = ConfigRemuestreo(), plan: String = "", ganancia: String = ""): String? =
        reproducirUri(context, cancion.uri, remuestreo, plan = plan, ganancia = ganancia)

    // `token`: número con el que la app reconoce esta pista en la foto del motor (0 = sin token).
    // `plan`: JSON del plan de salida del detector (ReglaSalida.Plan.aJson); vacío = sin plan.
    // `ganancia`: petición de ReplayGain de la pista (Sonoridad.peticion); vacío = sin ReplayGain.
    fun reproducirUri(
        context: Context, uri: android.net.Uri,
        remuestreo: ConfigRemuestreo = ConfigRemuestreo(), token: Long = 0, plan: String = "", ganancia: String = "",
        // 0.15.0 #3: reabre la canción que sonaba con otra configuración: entra con fundido
        fundidoEntrada: Boolean = false
    ): String? {
        if (!disponible) return "El motor no está incluido en esta compilación"
        return try {
            val conversion = remuestreo.aJson()
            val r = JSONObject(conArchivo(context, uri) { fd, extension ->
                mandarOpcionesDsd(context)
                nativeReproducir(fd, extension, conversion, plan, ganancia, token, fundidoEntrada)
            } ?: return "Android no pudo abrir el archivo")
            if (r.has("sesion")) ultimaSesion = r.optLong("sesion")
            r.optJSONObject("error")?.let { "${it.optString("mensaje")} (${it.optString("codigo")})" }
        } catch (e: Throwable) {
            e.message ?: "Error desconocido"
        }
    }

    // La radio: el motor lee de un tubo que la app va llenando. Se queda con `lee`. Devuelve la sesión, o -1 y por qué no
    fun reproducirTubo(context: Context, lee: android.os.ParcelFileDescriptor, extension: String, remuestreo: ConfigRemuestreo, token: Long, plan: String, ganancia: String): Pair<Long, String?> {
        if (!disponible) { lee.close(); return -1L to "El motor no está incluido en esta compilación" }
        return try {
            val r = JSONObject(lee.use {
                mandarOpcionesDsd(context)
                val conversion = remuestreo.aJson()
                nativeReproducir(it.detachFd(), extension, conversion, plan, ganancia, token, false)
            })
            r.optLong("sesion", -1) to r.optJSONObject("error")?.let { "${it.optString("mensaje")} (${it.optString("codigo")})" }
        } catch (e: Throwable) {
            -1L to (e.message ?: "Error desconocido")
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
            val r = JSONObject(conArchivo(context, uri) { fd, extension ->
                mandarOpcionesDsd(context)
                nativePrepararSiguiente(fd, extension, ganancia, token)
            } ?: return "Android no pudo abrir el archivo")
            r.optJSONObject("error")?.let { "${it.optString("mensaje")} (${it.optString("codigo")})" }
        } catch (e: Throwable) {
            e.message ?: "Error desconocido"
        }
    }

    // Los ajustes DSD (ligero, f32) que se usan al abrir la pista que se pide: los dos, los de «Ahorro».
    // Los hilos (0.21.0) no son un ajuste: salen del perfil del teléfono.
    private fun mandarOpcionesDsd(context: Context) {
        runCatching { nativeOpcionesDsd(AjustesAudio.ahorro, AjustesAudio.ahorro) }
        runCatching { nativeHilosDsd(PerfilesAudio.hilosDsdParaElMotor(PerfilesAudio.delDispositivo(context))) }
    }

    // false = el decodificador ya entró en la pista siguiente (hay que reiniciar la sesión)
    fun cancelarSiguiente(): Boolean = !disponible || runCatching { nativeCancelarSiguiente() }.getOrDefault(true)

    // Crossfade de Ajustes (0.23.0): ms (0 = apagado) y si la curva es lineal. Vale para lo que suena y
    // para las sesiones que vengan
    fun crossfade(ms: Int, lineal: Boolean) { if (disponible) runCatching { nativeCrossfade(ms, lineal) } }

    // Crossfeed para audífonos: 0 = apagado, 1 a 3. Lo que suena cambia cuando se acaba lo que ya estaba en el búfer (1 s o menos)
    fun crossfeed(nivel: Int) { if (disponible) runCatching { nativeCrossfeed(nivel) } }

    // Lo que rige (EfectosSonido.kt). Como el crossfeed: se oye cuando se acaba lo que ya estaba en el búfer. El fundido, desde la siguiente pausa
    fun efectos(e: EfectosSonido) {
        if (disponible) runCatching { nativeEfectos(e.balance, e.mono, e.compresor.ordinal, e.ancho, e.sala.ordinal, e.reverberacion, e.extraDecimas, e.fundidoPausa.ms) }
    }

    // Vibrar con la música (Vibracion.kt). Encendido, Core busca los golpes; el sonido no cambia.
    // `fuente`: el orden de FuenteVibracion. `detalle`: de 0 a 100
    fun vibracion(si: Boolean, fuente: Int, detalle: Int) { if (disponible) runCatching { nativeVibracion(si, fuente, detalle) } }

    // Más de 0 = vibra ya, con esa fuerza (1 a 100). Si no, en cuántos ms volver a preguntar, en negativo
    fun siguienteGolpe(adelantoMs: Int): Int = if (!disponible) -100 else runCatching { nativeSiguienteGolpe(adelantoMs) }.getOrDefault(-100)

    // Los visualizadores (MusicaVisible.kt). Encendido, Core mide lo que suena; el sonido no cambia
    // Se cuentan: al pasar del reproductor a la pantalla completa, el que se va no debe apagar al que llega
    fun visual(si: Boolean) {
        val antes = mirando
        mirando = (mirando + if (si) 1 else -1).coerceAtLeast(0)
        if (disponible && (antes > 0) != (mirando > 0)) runCatching { nativeVisual(mirando > 0) }
    }
    private var mirando = 0

    // Llena `destino` (NUMEROS_VISUALES) con lo que se oye ahora. false = no suena nada
    fun cuadroVisual(destino: FloatArray): Boolean = disponible && runCatching { nativeCuadroVisual(destino) }.getOrDefault(false)

    // Velocidad (0.5 a 2) y tono (−12 a 12 semitonos). Lo que suena cambia ya, con rampa; a 1 y 0 vuelve
    // a salir tal cual (0.23.0)
    fun velocidadTono(a: AjusteTempo) { if (disponible) runCatching { nativeVelocidadTono(a.velocidad, a.semitonos, a.mantenerTono) } }

    // «Siguiente» o «anterior» con crossfade a la pista `token`, ya pedida con prepararSiguiente (no
    // hace falta que esté lista). false = no se puede: abrir una sesión nueva
    fun saltar(token: Long, ms: Int): Boolean = disponible && runCatching { nativeSaltar(token, ms) }.getOrDefault(false)

    // Análisis EBU R128 de un archivo sin etiquetas (llamar en un hilo de fondo: decodifica
    // todo el archivo). JSON de replaygain::ResultadoAnalisis o {"error": …}. Nunca escribe.
    // Cancela el análisis en curso (vuelve con ANALISIS_CANCELADO)
    fun cancelarAnalisis() { if (disponible) runCatching { nativeCancelarAnalisis() } }

    fun analizarSonoridad(fd: Int, extension: String): JSONObject? =
        if (!disponible) null else runCatching { JSONObject(nativeAnalizarSonoridad(fd, extension)) }.getOrNull()

    // 0.28.0: decodifica el archivo completo y lo mide todo de una vez (analisis::InformeArchivo). {"error": …}
    // = no se supo nada del archivo. null = Android no lo abrió. Tarda segundos: en un hilo de fondo
    fun analizarArchivo(context: Context, uri: android.net.Uri): JSONObject? = if (!disponible) null else runCatching {
        conArchivo(context, uri) { fd, extension -> nativeAnalizarArchivo(fd, extension) }?.let(::JSONObject)
    }.getOrNull()

    // Solo el de la biblioteca (vuelve con ANALISIS_CANCELADO); el de ReplayGain sigue
    fun cancelarAnalisisBiblioteca() { if (disponible) runCatching { nativeCancelarAnalisisBiblioteca() } }

    // Abre el archivo y se lo da al motor, que se queda con él y lo cierra (detachFd). null = Android no lo abrió
    fun <T> conArchivo(context: Context, uri: android.net.Uri, llamar: (fd: Int, extension: String) -> T): T? =
        soltarA({ extensionDeUri(context, uri) }, { context.contentResolver.openFileDescriptor(uri, "r") }, { it.detachFd() }, llamar)

    // Lo que puede fallar va antes de abrir. Y si falla algo entre abrirlo y soltarlo, se cierra: después de `soltar`, cerrarlo no
    // hace nada, porque ya es del motor
    internal fun <A : java.io.Closeable, P, T> soltarA(preparar: () -> P, abrir: () -> A?, soltar: (A) -> Int, llamar: (fd: Int, P) -> T): T? {
        val preparado = preparar()
        return abrir()?.use { llamar(soltar(it), preparado) }
    }

    private fun extensionDeUri(context: Context, uri: android.net.Uri): String {
        val mime = context.contentResolver.getType(uri)?.substringAfter('/') ?: ""
        return extensionDe(mime).ifEmpty { uri.lastPathSegment?.substringAfterLast('.', "") ?: "" }
    }

    internal fun extensionDe(mime: String) = when (mime) {
        "flac", "x-flac" -> "flac"
        "mpeg", "mp3" -> "mp3"
        "mp4", "x-m4a", "aac", "m4a" -> "m4a"
        "wav", "x-wav", "wave" -> "wav"
        "ogg", "vorbis" -> "ogg"
        "opus" -> "opus"
        "aiff", "x-aiff" -> "aiff"
        "x-matroska", "matroska" -> "mka"
        "webm" -> "webm"
        // Revisión del motor: también los formatos propios (Core además los reconoce por firma)
        "ape", "x-ape", "x-monkeys-audio" -> "ape"
        "wavpack", "x-wavpack" -> "wv"
        "dsf", "x-dsf" -> "dsf"
        "dff", "x-dff" -> "dff"
        // Un .dts cortado a media trama no se reconoce por su firma: sin la extensión se abría como MP1 y no sonaba
        "vnd.dts", "vnd.dts.hd", "x-dts", "dts" -> "dts"
        "ac3", "x-ac3" -> "ac3"
        "eac3", "eac3-joc" -> "eac3"
        "amr" -> "amr"
        "amr-wb" -> "awb"
        "musepack", "x-musepack" -> "mpc"
        "speex", "x-speex" -> "spx"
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

    // Con el fundido que se haya elegido. `deGolpe`: se fueron los audífonos, y lo que falte de fundido saldría por la bocina
    fun pausar(pausa: Boolean, deGolpe: Boolean = false) { if (disponible) runCatching { nativePausar(pausa, deGolpe) } }
    fun detener() { if (disponible) runCatching { nativeDetener() } }
    // false = no se pudo (el decodificador ya va en la pista siguiente)
    fun buscar(ms: Long): Boolean = disponible && runCatching { nativeBuscar(ms) }.getOrDefault(false)

    // Lo mismo en la pista `token`, que puede ser la que está entrando con crossfade y aún no se oye
    // (0.23.0). false = no es ella ni la que suena
    fun buscarEn(token: Long, ms: Long): Boolean = disponible && runCatching { nativeBuscarEn(token, ms) }.getOrDefault(false)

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

    fun version(): String? = if (!disponible) null else runCatching { nativeVersion() }.getOrNull()

    // Detector de salida: abre y cierra un flujo de sondeo en la ruta actual. Trae la frecuencia del
    // mezclador y, desde Android 14, lo que usa el hardware (Sondeo::a_json). null = no se pudo sondear
    fun sondearSalida(): JSONObject? =
        if (!disponible) null else runCatching { JSONObject(nativeSondearSalida()) }.getOrNull()?.takeIf { it.length() > 0 }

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
            conArchivo(context, uri) { fd, extension -> nativeAdvertencia(fd, extension) }?.let(::JSONObject)?.takeIf { !it.has("error") }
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
            conArchivo(context, uri) { fd, extension -> nativeMetadatos(fd, extension) }?.let(::JSONObject)?.takeIf { !it.has("error") }
        } catch (e: Throwable) {
            null
        }
    }

    // Bytes de la portada incrustada (JPEG/PNG) leída por Core; null si no hay
    fun portada(context: Context, uri: android.net.Uri): ByteArray? {
        if (!disponible) return null
        return try {
            conArchivo(context, uri) { fd, extension -> nativePortada(fd, extension) }
        } catch (e: Throwable) {
            null
        }
    }

    // Un DAC USB: sus descriptores y, con la conexión abierta, sus frecuencias y su volumen (UsbDac.kt). Fuera del hilo principal
    fun usbLeer(descriptores: ByteArray, fd: Int = -1): JSONObject? {
        if (!disponible) return null
        return runCatching { JSONObject(nativeUsbLeer(descriptores, fd)) }.getOrNull()
    }

    // USB exclusivo (UsbDac.kt). Entrar y salir hablan con el DAC: fuera del hilo principal
    // `guardado`: RegistroDac.originales, si la app se cerró sin salir; "" si no
    // `soloSalida`: no se tomó la interfaz de control. Core suelta y retoma la de salida según suene o no
    fun usbEntrar(descriptores: ByteArray, fd: Int, guardado: String, soloSalida: Boolean): JSONObject? =
        if (!disponible) null else runCatching { JSONObject(nativeUsbEntrar(descriptores, fd, guardado, soloSalida)) }.getOrNull()
    // Cómo quedó el reloj del DAC; null si no se sabe
    fun usbSalir(): String? = if (!disponible) null else runCatching { nativeUsbSalir() }.getOrNull()?.ifEmpty { null }
    // null = bien; si no, por qué no
    fun usbReiniciar(fd: Int): String? = if (!disponible) "El motor no está disponible" else runCatching { nativeUsbReiniciar(fd) }.getOrElse { it.javaClass.simpleName }.ifEmpty { null }
    fun usbVolumen(centesimas: Int) { if (disponible) runCatching { nativeUsbVolumen(centesimas) } }
    // Prueba: seguir el ritmo de los DAC asíncronos
    fun usbSeguirRetorno(si: Boolean) { if (disponible) runCatching { nativeUsbSeguirRetorno(si) } }
    // Otra app suena por Android: Core espera a que termine antes de retomar el DAC
    fun usbAndroidSuena(si: Boolean) { if (disponible) runCatching { nativeUsbAndroidSuena(si) } }
    fun usbSoltarAlPausar(si: Boolean) { if (disponible) runCatching { nativeUsbSoltarAlPausar(si) } }
    fun usbEstado(): JSONObject? = if (!disponible) null else runCatching { nativeUsbEstado().takeIf { it.isNotEmpty() }?.let(::JSONObject) }.getOrNull()

    @Keep private external fun nativeUsbEntrar(descriptores: ByteArray, fd: Int, guardado: String, soloSalida: Boolean): String
    @Keep private external fun nativeUsbSalir(): String
    @Keep private external fun nativeUsbReiniciar(fd: Int): String
    @Keep private external fun nativeUsbVolumen(centesimas: Int)
    @Keep private external fun nativeUsbSeguirRetorno(si: Boolean)
    @Keep private external fun nativeUsbAndroidSuena(si: Boolean)
    @Keep private external fun nativeUsbSoltarAlPausar(si: Boolean)
    @Keep private external fun nativeUsbEstado(): String
    @Keep private external fun nativeUsbLeer(descriptores: ByteArray, fd: Int): String
    @Keep private external fun nativeMetadatos(fd: Int, extension: String): String
    @Keep private external fun nativePortada(fd: Int, extension: String): ByteArray?
    @Keep private external fun nativeIniciar(contexto: Context)
    @Keep private external fun nativeReproducir(fd: Int, extension: String, remuestreo: String, salida: String, ganancia: String, token: Long, fundidoEntrada: Boolean): String
    @Keep private external fun nativeCerrarParaReabrir(sesion: Long): String
    @Keep private external fun nativeAnalizarSonoridad(fd: Int, extension: String): String
    @Keep private external fun nativeAnalizarArchivo(fd: Int, extension: String): String
    @Keep private external fun nativeCancelarAnalisisBiblioteca()
    @Keep private external fun nativeFormatosSoportados(): String
    @Keep private external fun nativeFijarPlan(sesion: Long, salida: String): Boolean
    @Keep private external fun nativePrepararSiguiente(fd: Int, extension: String, ganancia: String, token: Long): String
    @Keep private external fun nativeCancelarSiguiente(): Boolean
    @Keep private external fun nativeCrossfade(ms: Int, lineal: Boolean)
    @Keep private external fun nativeCrossfeed(nivel: Int)
    @Keep private external fun nativeEfectos(balance: Int, mono: Boolean, compresor: Int, ancho: Int, sala: Int, reverberacion: Int, extraDecimas: Int, fundidoPausaMs: Int)
    @Keep private external fun nativeVibracion(si: Boolean, fuente: Int, detalle: Int)
    @Keep private external fun nativeSiguienteGolpe(adelantoMs: Int): Int
    @Keep private external fun nativeVisual(si: Boolean)
    @Keep private external fun nativeCuadroVisual(destino: FloatArray): Boolean
    @Keep private external fun nativeSaltar(token: Long, ms: Int): Boolean
    @Keep private external fun nativeVelocidadTono(velocidad: Float, semitonos: Float, mantenerTono: Boolean)
    @Keep private external fun nativeOpcionesDsd(ligero: Boolean, f32: Boolean)
    @Keep private external fun nativeHilosDsd(hilos: Int)
    @Keep private external fun nativeFijarEcualizador(perfil: String): String
    @Keep private external fun nativePantallaEcualizador(abierta: Boolean)
    @Keep private external fun nativeRespuestaEcualizador(perfil: String, frecuencia: Int, puntos: Int): String
    @Keep private external fun nativeFijarEcualizadorPista(token: Long, perfil: String, hash: String): String
    @Keep private external fun nativePausar(pausa: Boolean, deGolpe: Boolean)
    @Keep private external fun nativeDetener()
    @Keep private external fun nativeBuscar(ms: Long): Boolean
    @Keep private external fun nativeBuscarEn(token: Long, ms: Long): Boolean
    @Keep private external fun nativeEstado(): String
    @Keep private external fun nativeEstadoLigero(): String
    @Keep private external fun nativeCancelarAnalisis()
    @Keep private external fun nativeEventos(desde: Long): String
    @Keep private external fun nativeInforme(): String
    @Keep private external fun nativeVersion(): String
    @Keep private external fun nativeAdvertencia(fd: Int, extension: String): String
    @Keep private external fun nativeSondearSalida(): String
}

// Lectura cómoda de JSON: null si falta o es null (nunca inventa 0)
fun JSONObject.textoONulo(clave: String): String? = if (isNull(clave)) null else optString(clave)
fun JSONObject.largoONulo(clave: String): Long? = if (isNull(clave)) null else optLong(clave)
fun JSONObject.decimalONulo(clave: String): Double? = if (isNull(clave)) null else optDouble(clave).takeIf { !it.isNaN() }
