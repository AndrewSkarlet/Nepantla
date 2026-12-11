package com.project.nepantla

import android.content.ClipData
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.roundToLong
import kotlin.math.sin

// ---------- Nepantla 0.12.0 · bloque 1: experimento de salida directa ----------
//
// Abre una salida APARTE del motor de reproducción (no lo toca) con un tono de
// prueba, siempre con USAGE_MEDIA (contenido MUSIC o UNKNOWN), para ver con
// dumpsys si Android la manda a una salida DIRECT o al mezclador. Dos vías:
//  - AAudio (en Nepantla Core, Rust): PCM_I32 o flotante.
//  - AudioTrack (aquí, Kotlin): ENCODING_PCM_32BIT o flotante.
// Sin alternativas automáticas: si Android rechaza algo, se muestra tal cual.

object ExperimentoSalida {
    enum class Via(val nombre: String) { AAUDIO("AAudio (Core)"), AUDIOTRACK("AudioTrack") }

    // aaudio: AAUDIO_FORMAT_*; codificacion: AudioFormat.ENCODING_*
    enum class Formato(val nombre: String, val aaudio: Int, val codificacion: Int) {
        ENTERO_32("Entero 32", 4, 22 /* ENCODING_PCM_32BIT, API 31 */),
        FLOTANTE("Flotante 32", 2, AudioFormat.ENCODING_PCM_FLOAT)
    }

    // aaudio: AAUDIO_PERFORMANCE_MODE_*; pista: AudioTrack.PERFORMANCE_MODE_*
    enum class Rendimiento(val nombre: String, val aaudio: Int, val pista: Int) {
        NINGUNO("Ninguno", 10, AudioTrack.PERFORMANCE_MODE_NONE),
        BAJA_LATENCIA("Baja latencia", 12, AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
    }

    // aaudio: AAUDIO_CONTENT_TYPE_* (0 = no fijarlo: AAudio no tiene UNKNOWN y usa MUSIC);
    // pista: AudioAttributes.CONTENT_TYPE_*
    enum class Contenido(val nombre: String, val aaudio: Int, val pista: Int) {
        MUSICA("MUSIC", 2, AudioAttributes.CONTENT_TYPE_MUSIC),
        DESCONOCIDO("UNKNOWN", 0, AudioAttributes.CONTENT_TYPE_UNKNOWN)
    }

    // Solo AAudio: AAUDIO_SHARING_MODE_* (exclusivo = MMAP si Android lo concede)
    enum class Compartido(val nombre: String, val aaudio: Int) {
        COMPARTIDO("Compartido", 1),
        EXCLUSIVO("Exclusivo (MMAP)", 0)
    }

    // Por encima de 192 kHz la política de Android busca una salida directa aunque no
    // se pida el flag DIRECT (AudioPolicyManager::openDirectOutput, SAMPLE_RATE_HZ_MAX)
    val FRECUENCIAS = listOf(44_100, 48_000, 96_000, 192_000, 352_800, 384_000)

    // Seguridad: el tono no suena para siempre si uno se olvida
    const val SEGUNDOS_MAXIMOS = 180.0

    private const val TONO_HZ = 440.0
    private const val AMPLITUD = 0.1 // −20 dBFS
    private const val RAMPA_MS = 50.0

    // Mismo tono que en Core (experimento_salida.rs): f64, subida suave de 50 ms
    class Tono(frecuencia: Int) {
        private val paso = 2 * PI * TONO_HZ / frecuencia.coerceAtLeast(1)
        private val rampaTotal = (RAMPA_MS / 1000.0 * frecuencia).toLong().coerceAtLeast(1)
        private var rampaHecha = 0L
        private var fase = 0.0

        fun siguiente(): Double {
            val ganancia = if (rampaHecha < rampaTotal) { rampaHecha++; rampaHecha.toDouble() / rampaTotal } else 1.0
            val v = AMPLITUD * ganancia * sin(fase)
            fase += paso
            if (fase >= 2 * PI) fase -= 2 * PI
            return v
        }

        fun llenarEntero32(destino: IntArray, canales: Int = 2) {
            var i = 0
            while (i + canales <= destino.size) {
                val v = aEntero32(siguiente())
                for (c in 0 until canales) destino[i + c] = v
                i += canales
            }
        }

        fun llenarFlotante(destino: FloatArray, canales: Int = 2) {
            var i = 0
            while (i + canales <= destino.size) {
                val v = siguiente().toFloat()
                for (c in 0 until canales) destino[i + c] = v
                i += canales
            }
        }
    }

    // A 32 bits el redondeo queda ~−186 dBFS: no hace falta dither
    fun aEntero32(v: Double): Int =
        (v * 2_147_483_648.0).roundToLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

    // ---------- Vía AudioTrack ----------

    private class PistaPrueba(val pista: AudioTrack, val codificacion: Int, val frecuencia: Int, val info: JSONObject) {
        @Volatile var sigue = true
        @Volatile var pausado = false
        @Volatile var error: String? = null
        // Lo avisa Android al enrutar (no se consulta en cada sondeo)
        @Volatile var dispositivo: JSONObject? = null
        val frames = AtomicLong(0)
        val inicio = System.nanoTime()
        val hilo = Thread({ bucle() }, "NepantlaExperimentoSalida")

        private fun bucle() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val tono = Tono(frecuencia)
            val bloque = 1024 // frames por escritura
            try {
                if (codificacion == AudioFormat.ENCODING_PCM_FLOAT) {
                    val datos = FloatArray(bloque * 2)
                    while (sigue) {
                        if (pausado) { Thread.sleep(20); continue } // sin escribir mientras está en pausa
                        tono.llenarFlotante(datos)
                        val n = pista.write(datos, 0, datos.size, AudioTrack.WRITE_BLOCKING)
                        if (n < 0) { error = "write() devolvió $n"; break }
                        frames.addAndGet(n / 2L)
                    }
                } else {
                    val enteros = IntArray(bloque * 2)
                    val bytes = ByteBuffer.allocateDirect(enteros.size * 4).order(ByteOrder.nativeOrder())
                    while (sigue) {
                        if (pausado) { Thread.sleep(20); continue }
                        tono.llenarEntero32(enteros)
                        bytes.clear()
                        bytes.asIntBuffer().put(enteros)
                        while (sigue && bytes.hasRemaining()) {
                            val n = pista.write(bytes, bytes.remaining(), AudioTrack.WRITE_BLOCKING)
                            if (n < 0) { error = "write() devolvió $n"; sigue = false; break }
                            frames.addAndGet(n / 8L)
                        }
                    }
                }
            } catch (e: Throwable) {
                error = "${e.javaClass.simpleName}: ${e.message}"
            }
        }

        fun cerrar() {
            sigue = false
            val t = System.nanoTime()
            val sesion = runCatching { pista.audioSessionId }.getOrDefault(0)
            // pause/stop interrumpen el write() bloqueado; flush tira lo pendiente (silencio inmediato)
            runCatching { pista.pause(); pista.flush(); pista.stop() }
            hilo.join(1000)
            pista.release()
            anotar("CERRADO", JSONObject().put("api", "AUDIOTRACK").put("frecuencia", frecuencia).put("sesion", sesion)
                .put("ms_cerrar", (System.nanoTime() - t) / 1_000_000))
        }
    }

    @Volatile private var pistaActual: PistaPrueba? = null

    // ---------- Bitácora (bloque 2b): lo que pide la app y lo que pasa con AudioTrack ----------
    // Se junta con la de Core (aperturas AAudio) ordenada por hora.
    private val bitacoraApp = ArrayDeque<JSONObject>()
    private const val MAX_BITACORA = 120

    fun anotar(evento: String, datos: JSONObject = JSONObject()) {
        datos.put("ms", System.currentTimeMillis()).put("evento", evento).put("origen", "APP")
        synchronized(bitacoraApp) {
            bitacoraApp.addLast(datos)
            while (bitacoraApp.size > MAX_BITACORA) bitacoraApp.removeFirst()
        }
    }

    fun bitacora(): List<JSONObject> {
        val nativa = MotorNepantla.experimentoBitacora()
        val todas = (0 until nativa.length()).mapNotNull { nativa.optJSONObject(it) } +
            synchronized(bitacoraApp) { bitacoraApp.toList() }
        return todas.sortedBy { it.optLong("ms") }
    }

    // Un toque mientras otra apertura sigue en curso se ignora (antes se encolaba y reabría)
    private val abriendo = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun error(codigo: String, mensaje: String) =
        JSONObject().put("error", JSONObject().put("codigo", codigo).put("mensaje", mensaje))

    private fun atributos(contenido: Contenido) = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(contenido.pista)
        .build()

    private fun formatoAndroid(frecuencia: Int, codificacion: Int) = AudioFormat.Builder()
        .setEncoding(codificacion)
        .setSampleRate(frecuencia)
        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
        .build()

    fun iniciar(
        context: Context, via: Via, frecuencia: Int, formato: Formato, rendimiento: Rendimiento,
        contenido: Contenido, compartido: Compartido, origenPedido: String
    ): JSONObject {
        val pedido = JSONObject().put("pedido_por", origenPedido).put("via", via.name).put("frecuencia", frecuencia)
            .put("formato", formato.name).put("rendimiento", rendimiento.name)
        if (!abriendo.compareAndSet(false, true)) {
            anotar("PEDIDO_IGNORADO", pedido.put("motivo", "ya hay una apertura en curso"))
            return error("APERTURA_EN_CURSO", "Ya había una apertura en curso: se ignoró este toque")
        }
        anotar("PEDIDO", pedido)
        try {
            return synchronized(this) { iniciarSinProteger(context, via, frecuencia, formato, rendimiento, contenido, compartido) }
        } finally {
            abriendo.set(false)
        }
    }

    private fun iniciarSinProteger(
        context: Context, via: Via, frecuencia: Int, formato: Formato, rendimiento: Rendimiento,
        contenido: Contenido, compartido: Compartido
    ): JSONObject {
        detener()
        val r = when (via) {
            Via.AAUDIO -> MotorNepantla.experimentoSalida(frecuencia, formato.aaudio, rendimiento.aaudio, contenido.aaudio, compartido.aaudio)
            Via.AUDIOTRACK -> iniciarAudioTrack(frecuencia, formato, rendimiento, contenido)
        }
        r.put("via", via.name)
        r.put("pistas_android", pistasAndroid(context, frecuencia, formato.codificacion, contenido))
        r.put("consultas_a_android", PropiedadesAudio.consultasReales())
        r.put("telefono", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        if (via == Via.AUDIOTRACK) r.optJSONObject("error")?.let {
            anotar("RECHAZADO", JSONObject().put("api", "AUDIOTRACK").put("frecuencia", frecuencia).put("detalle", it.optString("mensaje")))
        }
        return r
    }

    private fun iniciarAudioTrack(frecuencia: Int, formato: Formato, rendimiento: Rendimiento, contenido: Contenido): JSONObject {
        if (formato == Formato.ENTERO_32 && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return error("REQUIERE_ANDROID_12", "ENCODING_PCM_32BIT existe desde Android 12")
        }
        val cod = formato.codificacion
        val minimo = AudioTrack.getMinBufferSize(frecuencia, AudioFormat.CHANNEL_OUT_STEREO, cod)
        // Al menos 200 ms (8 bytes por frame en ambos formatos)
        val bytes = maxOf(if (minimo > 0) minimo * 2 else 0, frecuencia / 5 * 8)
        val pista = try {
            AudioTrack.Builder()
                .setAudioAttributes(atributos(contenido))
                .setAudioFormat(formatoAndroid(frecuencia, cod))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(bytes)
                .setPerformanceMode(rendimiento.pista)
                .build()
        } catch (e: Throwable) {
            return error("PISTA_NO_CREADA", "Android rechazó ${formato.nombre} a $frecuencia Hz: ${e.javaClass.simpleName}: ${e.message}")
        }
        if (pista.state != AudioTrack.STATE_INITIALIZED) {
            pista.release()
            return error("PISTA_NO_INICIALIZADA", "La pista quedó en estado ${pista.state}")
        }
        val info = JSONObject().apply {
            put("api", "AUDIOTRACK")
            put("pid", Process.myPid())
            put("solicitado", JSONObject().apply {
                put("frecuencia", frecuencia)
                put("formato", ContextoInforme.nombreCodificacion(cod))
                put("canales", 2)
                put("rendimiento", rendimiento.name)
                put("uso", "MEDIA")
                put("contenido", contenido.nombre)
                put("bufer_bytes", bytes)
                put("bufer_minimo_bytes", minimo)
            })
            put("aceptado", JSONObject().apply {
                put("frecuencia", pista.sampleRate)
                put("formato", ContextoInforme.nombreCodificacion(pista.audioFormat))
                put("canales", pista.channelCount)
                put("rendimiento", when (pista.performanceMode) {
                    AudioTrack.PERFORMANCE_MODE_NONE -> "NINGUNO"
                    AudioTrack.PERFORMANCE_MODE_LOW_LATENCY -> "BAJA_LATENCIA"
                    AudioTrack.PERFORMANCE_MODE_POWER_SAVING -> "AHORRO_DE_ENERGIA"
                    else -> "DESCONOCIDO_${pista.performanceMode}"
                })
                put("sesion_audio", pista.audioSessionId)
                put("tamano_bufer_frames", pista.bufferSizeInFrames)
                put("capacidad_bufer_frames", pista.bufferCapacityInFrames)
            })
            put("senal", JSONObject().put("tono_hz", TONO_HZ).put("nivel_dbfs", -20.0))
        }
        val prueba = PistaPrueba(pista, cod, pista.sampleRate, info)
        pista.addOnRoutingChangedListener(
            android.media.AudioRouting.OnRoutingChangedListener { r ->
                prueba.dispositivo = r.routedDevice?.let(::describir)
                anotar("RUTA", JSONObject().put("api", "AUDIOTRACK").put("frecuencia", prueba.frecuencia)
                    .put("dispositivo_id", r.routedDevice?.id ?: JSONObject.NULL))
            },
            android.os.Handler(android.os.Looper.getMainLooper())
        )
        try {
            pista.play()
        } catch (e: Throwable) {
            pista.release()
            return error("PISTA_NO_INICIADA", "play() falló: ${e.message}")
        }
        prueba.hilo.start()
        // Una lectura inicial; los cambios llegan por el listener de enrutamiento
        if (prueba.dispositivo == null) prueba.dispositivo = runCatching { pista.routedDevice?.let(::describir) }.getOrNull()
        pistaActual = prueba
        anotar("ABIERTO", JSONObject().put("api", "AUDIOTRACK").put("frecuencia", pista.sampleRate)
            .put("sesion", pista.audioSessionId).put("dispositivo_id", prueba.dispositivo?.optInt("id") ?: JSONObject.NULL))
        return JSONObject(info.toString())
    }

    // Pausa o reanuda la prueba que esté sonando (AudioTrack aquí, AAudio en Core)
    @Synchronized
    fun pausar(pausa: Boolean): Boolean {
        pistaActual?.let { p ->
            return runCatching {
                if (pausa) p.pista.pause() else p.pista.play()
                p.pausado = pausa
                anotar(if (pausa) "PAUSA" else "REANUDA", JSONObject().put("api", "AUDIOTRACK").put("frecuencia", p.frecuencia))
                true
            }.getOrDefault(false)
        }
        return MotorNepantla.experimentoPausar(pausa)
    }

    @Synchronized
    fun detener() {
        pistaActual?.cerrar()
        pistaActual = null
        MotorNepantla.experimentoDetener()
    }

    // Foto en vivo de la prueba que esté sonando (null = ninguna). Nunca lanza:
    // la pista puede liberarse desde otro hilo mientras se lee.
    fun estado(context: Context): JSONObject? = runCatching { estadoSinProteger(context) }.getOrNull()

    private fun estadoSinProteger(context: Context): JSONObject? {
        pistaActual?.let { p ->
            return JSONObject().apply {
                put("activo", true)
                put("pausado", p.pausado)
                put("segundos", (System.nanoTime() - p.inicio) / 1e9)
                put("frames", p.frames.get())
                put("subdesbordamientos", p.pista.underrunCount)
                put("dispositivo", p.dispositivo ?: JSONObject.NULL)
                put("error", p.error ?: JSONObject.NULL)
            }
        }
        val nativo = MotorNepantla.experimentoEstado() ?: return null
        if (!nativo.optBoolean("activo")) return null
        // La descripción del dispositivo se pide a Android una vez por id (y otra si cambia un dispositivo)
        nativo.optInt("dispositivo_id").takeIf { it > 0 }?.let { id ->
            val d = PropiedadesAudio.recordar(context, "dispositivo:$id") {
                context.getSystemService(AudioManager::class.java)?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    ?.firstOrNull { it.id == id }?.let(::describir)?.toString() ?: ""
            }
            if (d.isNotEmpty()) nativo.put("dispositivo", JSONObject(d))
        }
        return nativo
    }

    private fun describir(d: AudioDeviceInfo) = JSONObject().apply {
        put("id", d.id)
        put("tipo", ContextoInforme.tipoDispositivo(d.type))
        put("tipo_codigo", d.type)
        put("nombre", d.productName?.toString() ?: JSONObject.NULL)
        put("nombre_mostrado", ContextoInforme.nombreMostrado(d))
        put("frecuencias", d.sampleRates.joinToString { it.toString() }.ifEmpty { "cualquiera" })
        put("codificaciones", d.encodings.joinToString { ContextoInforme.nombreCodificacion(it) }.ifEmpty { "cualquiera" })
    }

    // Lo que Android dice ANTES de abrir (sirve para el detector del bloque 2;
    // la prueba real es el dump)
    private fun pistasAndroid(context: Context, frecuencia: Int, codificacion: Int, contenido: Contenido) = JSONObject().apply {
        // Todo sale del caché: a Android solo se le pregunta la primera vez por cada
        // configuración, y otra vez si cambia un dispositivo de salida
        val mezclador = PropiedadesAudio.mezclador(context)
        put("mezclador_hz", mezclador.hz ?: JSONObject.NULL)
        put("mezclador_frames_por_bufer", mezclador.framesPorBufer ?: JSONObject.NULL)
        val utilizable = codificacion != 22 || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val clave = "$frecuencia/$codificacion/${contenido.name}"
        if (utilizable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put("is_direct_playback_supported", PropiedadesAudio.recordar(context, "directo:$clave") {
                @Suppress("DEPRECATION")
                runCatching { AudioTrack.isDirectPlaybackSupported(formatoAndroid(frecuencia, codificacion), atributos(contenido)).toString() }
                    .getOrDefault("ERROR")
            })
        } else put("is_direct_playback_supported", JSONObject.NULL)
        if (utilizable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            put("get_direct_playback_support", PropiedadesAudio.recordar(context, "soporte:$clave") {
                runCatching { textoSoporteDirecto(AudioManager.getDirectPlaybackSupport(formatoAndroid(frecuencia, codificacion), atributos(contenido))) }
                    .getOrDefault("ERROR")
            })
        } else put("get_direct_playback_support", JSONObject.NULL)
    }

    private val formatoHora = ThreadLocal.withInitial { java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US) }

    // "11:47:09.188" to "ABIERTO · #3 · 384 kHz · disp 12 · sesión 1361 · …" (hora local, como dumpsys)
    fun lineaBitacora(e: JSONObject): Pair<String, String> {
        val hora = formatoHora.get()!!.format(java.util.Date(e.optLong("ms")))
        val partes = mutableListOf(e.optString("evento"))
        if (e.optString("origen") == "APP" && e.has("api")) partes += e.optString("api")
        if (e.has("pedido_por")) partes += "pedido por ${e.optString("pedido_por")}"
        if (e.has("apertura")) partes += "#${e.optLong("apertura")}"
        if (e.has("cierra_apertura")) partes += "cierra #${e.optLong("cierra_apertura")}"
        if (e.has("frecuencia")) partes += textoKhz(e.optInt("frecuencia"))
        if (e.has("formato")) partes += e.optString("formato")
        if (e.has("rendimiento")) partes += e.optString("rendimiento")
        if (e.has("dispositivo_id") && !e.isNull("dispositivo_id")) partes += "disp ${e.optInt("dispositivo_id")}"
        if (e.has("sesion") && !e.isNull("sesion")) partes += "sesión ${e.optInt("sesion")}"
        if (e.has("frames_por_rafaga")) partes += "ráfaga ${e.optInt("frames_por_rafaga")}"
        if (e.has("espera_ms")) partes += "espera ${e.optLong("espera_ms")} ms"
        if (e.has("ms_cerrar")) partes += "cerró en ${e.optLong("ms_cerrar")} ms"
        if (e.has("detalle")) partes += e.optString("detalle")
        if (e.has("motivo")) partes += e.optString("motivo")
        return hora to partes.joinToString(" · ")
    }

    fun textoSoporteDirecto(v: Int): String {
        if (v == AudioManager.DIRECT_PLAYBACK_NOT_SUPPORTED) return "NO_ADMITIDO"
        return buildList {
            if (v and AudioManager.DIRECT_PLAYBACK_OFFLOAD_SUPPORTED != 0) add("OFFLOAD")
            if (v and AudioManager.DIRECT_PLAYBACK_OFFLOAD_GAPLESS_SUPPORTED == AudioManager.DIRECT_PLAYBACK_OFFLOAD_GAPLESS_SUPPORTED) add("OFFLOAD_GAPLESS")
            if (v and AudioManager.DIRECT_PLAYBACK_BITSTREAM_SUPPORTED != 0) add("BITSTREAM")
        }.ifEmpty { listOf("VALOR_$v") }.joinToString("+")
    }

    // Comando para comprobar la ruta: en el propio teléfono (toybox grep), así sirve igual en Windows
    fun comandoFlinger() =
        "adb shell \"dumpsys media.audio_flinger | grep -E 'Output thread|Standby:|Sample rate:|HAL format:|AudioStreamOut:| Type +Id|^ +[A-Z0-9]* +[0-9]+ +yes '\""

    fun comandoPolicy() =
        "adb shell \"dumpsys media.audio_policy | sed -n '/ Outputs (/,/ Inputs (/p' | grep -E 'IOProfile name|AUDIO_FORMAT|Session ID|Attributes'\""
}

// ---------- Pestaña del Laboratorio ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
// vivo: la foto del experimento que lee el Laboratorio (la barra inferior lo pausa y lo detiene).
// antesDeProbar (hilo principal) y detenerLoQueSuena (fuera de él, antes de abrir): un solo flujo a la vez.
fun PestanaSalidaDirecta(
    frecuenciaArchivo: Int?,
    vivo: JSONObject?,
    antesDeProbar: () -> Unit,
    detenerLoQueSuena: () -> Unit
) {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    var via by rememberSaveable { mutableStateOf(ExperimentoSalida.Via.AAUDIO) }
    var formato by rememberSaveable { mutableStateOf(ExperimentoSalida.Formato.ENTERO_32) }
    var rendimiento by rememberSaveable { mutableStateOf(ExperimentoSalida.Rendimiento.NINGUNO) }
    var frecuencia by rememberSaveable { mutableIntStateOf(96_000) }
    var contenido by rememberSaveable { mutableStateOf(ExperimentoSalida.Contenido.MUSICA) }
    var compartido by rememberSaveable { mutableStateOf(ExperimentoSalida.Compartido.COMPARTIDO) }
    var resultado by remember { mutableStateOf<JSONObject?>(null) }
    var trabajando by remember { mutableStateOf(false) }
    var bitacora by remember { mutableStateOf<List<JSONObject>>(emptyList()) }

    // La bitácora se lee dos veces por segundo mientras la pestaña está abierta
    LaunchedEffect(Unit) {
        while (true) {
            bitacora = withContext(Dispatchers.Default) { ExperimentoSalida.bitacora() }
            delay(500)
        }
    }
    val activo = vivo != null
    // Al abrir la pestaña se vuelve a preguntar a Android (una vez, antes de leer); después, solo si cambia un dispositivo
    remember { PropiedadesAudio.refrescar(); true }
    val generacion by PropiedadesAudio.generacion.collectAsState()

    // ---------- Detector (bloque 2): decide antes de abrir ----------
    var familia44 by rememberSaveable(frecuenciaArchivo) {
        mutableStateOf(frecuenciaArchivo?.let(ReglaSalida::esFamilia44) ?: false)
    }
    val deteccion by produceState<DetectorSalida.Deteccion?>(null, generacion) {
        value = withContext(Dispatchers.IO) { runCatching { DetectorSalida.detectar(context) }.getOrNull() }
    }
    val propuesta = deteccion?.let { ReglaSalida.proponer(it.perfiles, it.mezcladorHz, familia44, it.tipoDispositivo) }
    val consultas = remember(generacion, resultado, deteccion) { PropiedadesAudio.consultasReales() }
    SeccionDetector(
        deteccion = deteccion, propuesta = propuesta,
        familia44 = familia44, onFamilia = { familia44 = it }, frecuenciaArchivo = frecuenciaArchivo,
        habilitado = !trabajando && MotorNepantla.disponible,
        onProbar = {
            // El botón se deshabilita al recomponer: un segundo toque antes de eso no abre otra vez
            if (trabajando) return@SeccionDetector
            val d = deteccion ?: return@SeccionDetector
            val p = propuesta ?: return@SeccionDetector
            // La prueba usa exactamente la propuesta (y deja los selectores de abajo igual, para repetirla a mano)
            via = ExperimentoSalida.Via.AAUDIO
            formato = p.formato
            rendimiento = p.rendimiento
            frecuencia = p.frecuencia
            contenido = ExperimentoSalida.Contenido.MUSICA
            compartido = ExperimentoSalida.Compartido.COMPARTIDO
            antesDeProbar()
            trabajando = true
            alcance.launch {
                resultado = withContext(Dispatchers.IO) {
                    // Lo que esté sonando se detiene antes (el experimento anterior, con la espera de liberación DIRECT)
                    detenerLoQueSuena()
                    ExperimentoSalida.iniciar(context, ExperimentoSalida.Via.AAUDIO, p.frecuencia, p.formato, p.rendimiento,
                        ExperimentoSalida.Contenido.MUSICA, ExperimentoSalida.Compartido.COMPARTIDO, "PROPUESTA")
                        .put("detector", DetectorSalida.aJson(d, p))
                }
                trabajando = false
            }
        }
    )
    Text("Prueba manual", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 6.dp, top = 20.dp, bottom = 4.dp))
    Text(
        "La propuesta y la prueba manual usan el mismo flujo: se pausa y se detiene con la barra de abajo.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, bottom = 4.dp)
    )

    Text(
        "Abre una salida aparte del motor (no lo toca) con un tono de 440 Hz a −20 dBFS y uso MEDIA. " +
            "Mientras suena, corre el comando de abajo para ver si Android la mandó a DIRECT o al mezclador.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, bottom = 10.dp)
    )
    Selector("Vía", ExperimentoSalida.Via.entries, via, { via = it }) { it.nombre }
    Selector("Formato", ExperimentoSalida.Formato.entries, formato, { formato = it }) { it.nombre }
    Selector("Rendimiento", ExperimentoSalida.Rendimiento.entries, rendimiento, { rendimiento = it }) { it.nombre }
    Text(
        "Ninguno: sin flag FAST, como Poweramp cuando cae en DIRECT. Baja latencia pide FAST (control: debería ir al mezclador).",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 6.dp)
    )
    Selector("Contenido", ExperimentoSalida.Contenido.entries, contenido, { contenido = it }) { it.nombre }
    if (via == ExperimentoSalida.Via.AAUDIO) {
        if (contenido == ExperimentoSalida.Contenido.DESCONOCIDO) Text(
            "AAudio no tiene UNKNOWN: se deja sin fijar y Android usa MUSIC.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 6.dp, top = 6.dp)
        )
        Selector("Modo (solo AAudio)", ExperimentoSalida.Compartido.entries, compartido, { compartido = it }) { it.nombre }
        if (compartido == ExperimentoSalida.Compartido.EXCLUSIVO) Text(
            "MMAP exclusivo solo se concede con Baja latencia y suele estar fijo en 48 kHz / 16 bits.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 6.dp, top = 6.dp)
        )
    }
    Text("Frecuencia", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 4.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExperimentoSalida.FRECUENCIAS.forEach { f ->
            FilterChip(selected = frecuencia == f, onClick = { frecuencia = f }, label = { Text(textoKhz(f)) })
        }
    }
    if (frecuencia == 352_800) Text(
        "Ojo en el G8 con audífonos: el perfil «dop» también acepta PCM 32 bits a 352.8 kHz. " +
            "En AOSP gana el primer perfil compatible (direct_pcm va antes), pero empieza con volumen bajo.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(start = 6.dp, top = 6.dp)
    )
    Text(
        "Consultas a Android desde que abrió la app: $consultas (frecuencia y búfer del mezclador, soporte directo, dispositivo). " +
            "Solo suben al abrir esta pestaña, al probar una configuración nueva o al cambiar de dispositivo.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 8.dp)
    )
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            enabled = !trabajando && (via == ExperimentoSalida.Via.AUDIOTRACK || MotorNepantla.disponible),
            onClick = {
                if (trabajando) return@Button
                antesDeProbar()
                trabajando = true
                alcance.launch {
                    resultado = withContext(Dispatchers.IO) {
                        detenerLoQueSuena()
                        ExperimentoSalida.iniciar(context, via, frecuencia, formato, rendimiento, contenido, compartido, "MANUAL")
                    }
                    trabajando = false
                }
            }
        ) { Text(if (activo) "Reiniciar" else "Probar") }
        resultado?.let { r ->
            CopiarTexto("Copiar resultado", JSONObject(r.toString()).apply {
                vivo?.let { put("en_vivo", it) }
                put("bitacora", org.json.JSONArray(bitacora))
            }.toString(2))
        }
    }

    resultado?.let { r ->
        r.optJSONObject("error")?.let { e ->
            FilasExperimento("Android rechazó la prueba", listOf("Código" to e.optString("codigo"), "Detalle" to e.optString("mensaje")))
        }
        r.optJSONObject("solicitado")?.let { s -> FilasExperimento("Pedido", filasDe(s)) }
        r.optJSONObject("aceptado")?.let { a -> FilasExperimento("Aceptado por Android", filasDe(a)) }
        r.optJSONArray("notas")?.takeIf { it.length() > 0 }?.let { n ->
            FilasExperimento("Notas", (0 until n.length()).map { "${it + 1}" to n.getString(it) })
        }
        r.optJSONObject("pistas_android")?.let { p -> FilasExperimento("Lo que Android anuncia (pistas, no prueba)", filasDe(p)) }
    }
    vivo?.let { v ->
        val d = v.optJSONObject("dispositivo")
        FilasExperimento("Sonando", listOfNotNull(
            "Tiempo" to String.format(java.util.Locale.US, "%.0f s de %.0f", v.optDouble("segundos"), ExperimentoSalida.SEGUNDOS_MAXIMOS),
            "Frames" to v.optLong("frames").toString(),
            "Subdesbordamientos" to v.optLong("subdesbordamientos").toString(),
            "Dispositivo" to (d?.let(::textoDispositivo) ?: "Desconocido"),
            d?.let { "Frecuencias del dispositivo" to it.optString("frecuencias") },
            d?.let { "Codificaciones" to it.optString("codificaciones") },
            v.textoONulo("error")?.let { "Error" to it }
        ))
    }

    if (bitacora.isNotEmpty()) {
        FilasExperimento(
            "Bitácora de aperturas (últimos ${minOf(bitacora.size, 30)} de ${bitacora.size})",
            bitacora.takeLast(30).map { ExperimentoSalida.lineaBitacora(it) }
        )
        CopiarTexto("Copiar bitácora", bitacora.joinToString("\n") { e -> ExperimentoSalida.lineaBitacora(e).let { "${it.first}  ${it.second}" } })
    }

    val pid = resultado?.optInt("pid")?.takeIf { it > 0 }
    val sesion = resultado?.optJSONObject("aceptado")?.optInt("sesion_audio")?.takeIf { it > 0 }
    Text("Comprobar en la PC (con la prueba sonando)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, top = 16.dp, bottom = 4.dp))
    Text(
        "Busca la pista activa (columna Active = yes) con Client = ${pid ?: "el PID de Nepantla"}" +
            (sesion?.let { " y Session = $it" } ?: "") +
            ". Está en DIRECT si su hilo dice «type 1 (DIRECT)», «AudioStreamOut … AUDIO_OUTPUT_FLAG_DIRECT», " +
            "y Sample rate / HAL format iguales a lo pedido (p. ej. 96000 Hz y AUDIO_FORMAT_PCM_32_BIT). " +
            "Si cae en «type 0 (MIXER)» a 48000 Hz, Android la remuestrea.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, bottom = 6.dp)
    )
    BloqueComando(ExperimentoSalida.comandoFlinger())
    Text(
        "Confirmación en la política: el perfil (IOProfile name, p. ej. direct_pcm) que tiene a la sesión" + (sesion?.let { " $it" } ?: "") + ".",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 8.dp, bottom = 6.dp)
    )
    BloqueComando(ExperimentoSalida.comandoPolicy())
    Spacer(Modifier.height(24.dp))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeccionDetector(
    deteccion: DetectorSalida.Deteccion?,
    propuesta: ReglaSalida.Propuesta?,
    familia44: Boolean,
    onFamilia: (Boolean) -> Unit,
    frecuenciaArchivo: Int?,
    habilitado: Boolean,
    onProbar: () -> Unit
) {
    Text("Detector de salida", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 6.dp, bottom = 4.dp))
    Text(
        "Decide antes de abrir: abrir a más de 192 kHz no garantiza DIRECT. Se actualiza al cambiar de dispositivo.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, bottom = 4.dp)
    )
    if (deteccion == null) {
        Text("Consultando a Android…", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
        return
    }
    val d = deteccion.dispositivo
    FilasExperimento("Dispositivo actual (MEDIA)", listOf(
        "Dispositivo" to (d?.let(::textoDispositivo) ?: "Desconocido (requiere Android 13)"),
        "Android" to "SDK ${deteccion.sdk}"
    ))
    val perfiles = deteccion.perfiles
    FilasExperimento(
        "Perfiles directos (getDirectProfilesForAttributes · MEDIA/MUSIC)",
        when {
            perfiles == null -> listOf("—" to "No disponible: requiere Android 13")
            perfiles.isEmpty() -> listOf("—" to "Ninguno")
            else -> perfiles.map { ContextoInforme.nombreCodificacion(it.codificacion) to ReglaSalida.textoPerfil(it) }
        }
    )
    FilasExperimento("Mezclador", listOfNotNull(
        "Ruta actual (sondeo AAudio)" to (deteccion.mezcladorSondeoHz?.let { textoKhz(it) } ?: "Desconocido"),
        "Primario (propiedad)" to (deteccion.mezcladorPropiedadHz?.let { textoKhz(it) } ?: "Desconocido"),
        "Frames por búfer" to (deteccion.framesPorBufer?.toString() ?: "Desconocido"),
        "Formato" to "No se puede consultar con API pública (salvo USB en Android 14+)",
        deteccion.mezclaUsb?.let { "Mezclas USB (API 34)" to it.joinToString("\n").ifEmpty { "Ninguna" } }
    ))
    Text("Familia del archivo", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 4.dp))
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf(true to "44.1 kHz", false to "48 kHz").forEachIndexed { i, (valor, nombre) ->
            SegmentedButton(selected = familia44 == valor, onClick = { onFamilia(valor) }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(nombre) }
        }
    }
    Text(
        frecuenciaArchivo?.let { "Canción actual: ${textoKhz(it)}" } ?: "Sin canción actual: elige la familia",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 6.dp)
    )
    propuesta?.let { p ->
        FilasExperimento("Salida óptima propuesta", listOf(
            "Ruta" to if (p.ruta == ReglaSalida.Ruta.DIRECTA) "Directa (direct_pcm u otra salida DIRECT)" else "Mezclador de Android",
            "Abrir" to "AAudio · ${p.formato.nombre} · ${textoKhz(p.frecuencia)} · rendimiento ${p.rendimiento.nombre}",
            "Uso" to "MEDIA / MUSIC",
            "Volumen" to if (p.volumenEnCore) "En Core" else "Hardware (sin volumen digital en Core)"
        ))
        FilasExperimento("Por qué", p.motivos.mapIndexed { i, m -> "${i + 1}" to m })
        if (p.advertencias.isNotEmpty()) FilasExperimento("Advertencias", p.advertencias.mapIndexed { i, m -> "${i + 1}" to m })
        Text(
            "La prueba suena con el tono a esa frecuencia; el sobremuestreo con SoXR y el volumen en Core entran al motor en los bloques siguientes.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 6.dp, top = 8.dp)
        )
        Button(enabled = habilitado, onClick = onProbar, modifier = Modifier.padding(top = 10.dp)) { Text("Probar la propuesta") }
    }
}

private fun filasDe(o: JSONObject): List<Pair<String, String>> =
    o.keys().asSequence().map { k -> k.replace('_', ' ').replaceFirstChar { it.uppercase() } to (o.textoONulo(k) ?: "Desconocido") }.toList()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Selector(titulo: String, opciones: List<T>, elegido: T, onElegir: (T) -> Unit, nombre: (T) -> String) {
    Text(titulo, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 4.dp))
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        opciones.forEachIndexed { i, o ->
            SegmentedButton(
                selected = o == elegido,
                onClick = { onElegir(o) },
                shape = SegmentedButtonDefaults.itemShape(i, opciones.size)
            ) { Text(nombre(o)) }
        }
    }
}

@Composable
private fun FilasExperimento(titulo: String, filas: List<Pair<String, String>>) {
    Text(titulo, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 6.dp))
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            filas.forEachIndexed { i, (k, v) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(formaEnGrupo(i, filas.size))
                        .background(colorTarjeta())
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Text(k, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(150.dp))
                    Text(v, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun BloqueComando(comando: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colorTarjeta())
            .padding(12.dp)
    ) {
        SelectionContainer {
            Text(comando, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        CopiarTexto("Copiar comando", comando)
    }
}

@Composable
private fun CopiarTexto(texto: String, contenido: String) {
    val context = LocalContext.current
    val portapapeles = LocalClipboard.current
    val alcance = rememberCoroutineScope()
    TextButton(onClick = {
        // Lo copiado sale de la app: sin nombres Bluetooth (corrección 5)
        alcance.launch { portapapeles.setClipEntry(ClipEntry(ClipData.newPlainText("Nepantla", PrivacidadDispositivos.texto(contenido)))) }
        Toast.makeText(context, "Copiado", Toast.LENGTH_SHORT).show()
    }) { Text(texto) }
}

// «Audífonos USB · USB_DIADEMA · Android: «USB-Audio - Generic» (id 12)»
fun textoDispositivo(d: JSONObject): String {
    val crudo = d.textoONulo("nombre").orEmpty()
    val mostrado = d.textoONulo("nombre_mostrado") ?: crudo.ifEmpty { "?" }
    return "$mostrado · ${d.optString("tipo")} · Android: «$crudo» (id ${d.optInt("id")})"
}
