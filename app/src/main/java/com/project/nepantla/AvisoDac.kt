package com.project.nepantla

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.annotation.Keep
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import rikka.shizuku.Shizuku
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.system.exitProcess

// ---------- Decirle a Android que el DAC se fue y volvió ----------
//
// En los teléfonos con MediaTek, el DAC devuelto se queda mudo hasta que Android lo vuelve a ver conectarse (docs/ESTADO-usb.md). Ese aviso
// pide un permiso que tiene adb y no una app: lo da Shizuku, si la persona lo instaló, lo inició y dejó que Nepantla lo use. Sin él, se
// reconecta el cable, como siempre.
//
// La app tampoco puede ver si después suena. Lo más cerca: mandarle al DAC un silencio, como cualquier app, y leer con Shizuku si el camino de
// MediaTek volvió a quejarse (ResultadoSonda). La secuencia es la que pidió probar Andrew el 29 de diciembre de 2026.

enum class EstadoShizuku(val texto: String) {
    APAGADO("Con Shizuku iniciado, Nepantla puede avisarle a Android y no hay que tocar el cable. Sin él, se reconecta el DAC"),
    SIN_PERMISO("Shizuku está iniciado. Toca para dejar que Nepantla lo use"),
    NEGADO("No le diste permiso a Nepantla. Puedes dárselo dentro de Shizuku"),
    VIEJO("Tu Shizuku es muy viejo: actualízalo"),
    LISTO("Listo: al apagar el modo exclusivo, Nepantla le avisa a Android. La bocina se enciende un momento, con todo en pausa")
}

object AvisoDac {
    var estado by mutableStateOf(EstadoShizuku.APAGADO)
        private set
    private var vigilando = false

    // Al abrir la pantalla. En el hilo principal, donde también avisa Shizuku
    fun vigilar() {
        if (!vigilando) {
            vigilando = true
            runCatching {
                Shizuku.addBinderReceivedListener { mirar() }
                Shizuku.addBinderDeadListener { mirar() }
                Shizuku.addRequestPermissionResultListener { _, _ -> mirar() }
            }
        }
        mirar()
    }

    private fun mirar() { estado = leer() }

    private fun leer(): EstadoShizuku = runCatching {
        when {
            !Shizuku.pingBinder() -> EstadoShizuku.APAGADO
            Shizuku.isPreV11() -> EstadoShizuku.VIEJO
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> EstadoShizuku.LISTO
            Shizuku.shouldShowRequestPermissionRationale() -> EstadoShizuku.NEGADO
            else -> EstadoShizuku.SIN_PERMISO
        }
    }.getOrDefault(EstadoShizuku.APAGADO)

    // Se le pregunta a Shizuku: pudo cerrarse o perder el permiso sin que se abriera la pantalla
    fun listo(): Boolean = leer() == EstadoShizuku.LISTO

    fun pedirPermiso() { runCatching { Shizuku.requestPermission(0) } }

    // Lo último que juntó para el reporte del teléfono; null = nunca se intentó
    @Volatile var ultimosDatos: String? = null
        private set

    // Tarda, hasta unos 10 s: fuera del hilo principal. `provocar`: prueba de Depuración (ESPERAS_DE_PRUEBA)
    fun avisar(app: Context, nombre: String, ruta: String, provocar: Boolean = false): ResultadoAviso {
        // La forma de pedirlo es la de Android 13 en adelante; en otra no se ha probado
        if (Build.VERSION.SDK_INT < 33) return ResultadoAviso("Hace falta Android 13 o más nuevo")
        val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return ResultadoAviso("Android no dice qué hay conectado")
        val pasos = ArrayList<String>()
        fun anotar(texto: String) { pasos += texto; DiagnosticoReproduccion.registrar("USB", NivelDiag.INFO, "USB_AVISO", texto) }
        // La dirección cambia al reconectar: se lee cada vez
        fun ahora() = delDac(audio.getDevices(AudioManager.GET_DEVICES_ALL).mapNotNull(::extremoDe), nombre)
        val r = conShizuku(app) { s ->
            val sonda = { sondear(s, audio, nombre) }
            if (provocar) anotar("Antes de avisar: ${sonda().texto}")
            intentarAviso(if (provocar) ESPERAS_DE_PRUEBA else ESPERAS_AVISO, { espera ->
                val extremos = ahora()
                val salida = extremos.firstOrNull { !it.graba }
                if (salida == null) "Android no tiene ese DAC como salida"
                else s.avisar(extremos.map { it.tipo }.toIntArray(), extremos.map { it.direccion }.toTypedArray(), extremos.map { it.nombre }.toTypedArray(), ruta, espera)
                    ?: if (esperarA(2_000) { salida in ahora() }) null else "Android no volvió a ver el DAC"
            }, sonda, ::anotar).also {
                runCatching { ultimosDatos = (pasos + "" + s.datos()).joinToString("\n") }
            }
        }
        return r.getOrElse { ResultadoAviso(it.message ?: "Shizuku falló") }
    }

    // Para el reporte, sin tocar el DAC. null = no se pudo leer. Fuera del hilo principal
    fun leerDatos(app: Context): String? = ultimosDatos ?: if (listo()) conShizuku(app) { it.datos() }.getOrNull() else null

    private class SinShizuku(que: String) : Exception(que)

    private fun <T> conShizuku(app: Context, hacer: (IAvisoDac) -> T): Result<T> {
        val args = Shizuku.UserServiceArgs(ComponentName(app.packageName, ServicioAvisoDac::class.java.name))
            .daemon(false).processNameSuffix("dac").debuggable(BuildConfig.DEBUG).version(BuildConfig.VERSION_CODE)
        val llego = CountDownLatch(1)
        val servicio = AtomicReference<IAvisoDac?>()
        val conexion = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName?, b: IBinder?) { servicio.set(b?.let { IAvisoDac.Stub.asInterface(it) }); llego.countDown() }
            override fun onServiceDisconnected(n: ComponentName?) {}
        }
        return try {
            Shizuku.bindUserService(args, conexion)
            llego.await(10, TimeUnit.SECONDS)
            servicio.get()?.let { Result.success(hacer(it)) } ?: Result.failure(SinShizuku("Shizuku no contestó"))
        } catch (e: Exception) {
            Result.failure(SinShizuku("Shizuku falló (${e.javaClass.simpleName})"))
        } finally {
            // Solo vive mientras hace falta
            runCatching { Shizuku.unbindUserService(args, conexion, true) }
        }
    }

    private fun esperarA(ms: Long, que: () -> Boolean): Boolean {
        repeat((ms / 100).toInt()) { if (que()) return true; Thread.sleep(100) }
        return que()
    }

    // Un silencio por el DAC, y qué dijo el teléfono mientras tanto
    private fun sondear(s: IAvisoDac, audio: AudioManager, nombre: String): ResultadoSonda {
        val marca = "sonda ${System.nanoTime()}"
        s.marcar(marca)
        val desvio = runCatching { silencioPorElDac(audio, nombre) }.getOrElse { "Android no dejó abrir la prueba (${it.javaClass.simpleName})" }
        // El registro llega un poco después
        Thread.sleep(200)
        return leerSonda(s.registro().orEmpty(), marca, desvio)
    }

    // null = salió por el DAC. Por la bocina no diría nada: el camino que falla es el del USB
    private fun silencioPorElDac(audio: AudioManager, nombre: String): String? {
        val salida = delDac(audio.getDevices(AudioManager.GET_DEVICES_ALL).mapNotNull(::extremoDe), nombre).firstOrNull { !it.graba } ?: return "Android no tiene ese DAC como salida"
        val dispositivo = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { extremoDe(it) == salida } ?: return "Android no tiene ese DAC como salida"
        val hz = 48_000
        val formato = AudioFormat.Builder().setSampleRate(hz).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val pista = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(formato).setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(hz, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT), hz * 4 / 5)).build()
        try {
            if (!pista.setPreferredDevice(dispositivo)) return "Android no dejó escoger el DAC"
            pista.play()
            // Con 100 ms no se sabe si dio tiempo de abrir la salida: van 400. Sin bloquear, por si la salida se quedó trabada
            val silencio = ByteArray(hz * 4 / 50)
            var por: AudioDeviceInfo? = null
            repeat(20) {
                pista.write(silencio, 0, silencio.size, AudioTrack.WRITE_NON_BLOCKING)
                Thread.sleep(20)
                por = pista.routedDevice ?: por
            }
            val fue = por ?: return "no se supo por dónde salió"
            return if (extremoDe(fue)?.direccion == salida.direccion) null else "Android la mandó por otra salida"
        } finally {
            runCatching { pista.stop() }
            pista.release()
        }
    }

    private fun extremoDe(d: AudioDeviceInfo): ExtremoDac? {
        val tipo = tipoDeAndroid(d.type, d.isSource) ?: return null
        return if (Build.VERSION.SDK_INT < 28 || d.address.isEmpty()) null else ExtremoDac(tipo, d.address, d.productName?.toString().orEmpty(), d.isSource)
    }
}

// ---------- Qué se vio ----------

// Lo que dijo el teléfono después de la sonda. Que no salga el error no prueba que suene: eso solo lo sabe quien escucha
sealed interface ResultadoSonda {
    val texto: String
    data class ConError(val linea: String) : ResultadoSonda { override val texto get() = "la prueba en silencio dio error: $linea" }
    // `lineas`: lo que sí dijo el camino de MediaTek. Con 0 quizá ni se usó
    data class SinError(val lineas: Int, val ultima: String?) : ResultadoSonda {
        override val texto get() = "la prueba en silencio no dio error" + if (ultima == null) " (el teléfono no anotó nada)" else " ($lineas líneas; la última: $ultima)"
    }
    data class NoSeSabe(val porQue: String) : ResultadoSonda { override val texto get() = "no se pudo comprobar: $porQue" }
}

private val ERROR_OFFLOAD = Regex("enable playback fail|errno 14\\b", RegexOption.IGNORE_CASE)

// `desvio`: por qué el silencio no llegó al DAC; null = llegó. Sin la marca no se leyó lo que hacía falta, y callar no es que esté bien
fun leerSonda(registro: String, marca: String, desvio: String?): ResultadoSonda {
    val lineas = registro.lines()
    val desde = lineas.indexOfLast { marca in it }
    if (desde < 0) return ResultadoSonda.NoSeSabe("no se pudo leer el registro de Android")
    val suyas = lineas.drop(desde + 1).filter { ETIQUETA_OFFLOAD in it }.map { it.substring(it.indexOf(ETIQUETA_OFFLOAD)).trim() }
    suyas.firstOrNull { ERROR_OFFLOAD.containsMatchIn(it) }?.let { return ResultadoSonda.ConError(it) }
    if (desvio != null) return ResultadoSonda.NoSeSabe(desvio)
    return ResultadoSonda.SinError(suyas.size, suyas.lastOrNull())
}

// `queja`: null = Android volvió a ver el DAC, y la prueba no dio error si `comprobado`
data class ResultadoAviso(val queja: String?, val comprobado: Boolean = false)

// Cuánto se deja quitado el DAC en cada intento. Con unos 400 ms bastó una vez (visto en un Motorola)
val ESPERAS_AVISO = listOf(600L, 1_000L, 1_500L)
// Para ver si la app se da cuenta del fallo: casi sin espera la primera vez
val ESPERAS_DE_PRUEBA = listOf(50L) + ESPERAS_AVISO

// Solo se repite si se vio el error: sin poder comprobarlo, repetir encendería la bocina otra vez para nada
fun intentarAviso(esperas: List<Long>, avisar: (Long) -> String?, sonda: () -> ResultadoSonda, anotar: (String) -> Unit): ResultadoAviso {
    esperas.forEachIndexed { i, espera ->
        val que = "Intento ${i + 1}, con $espera ms"
        avisar(espera)?.let { anotar("$que: $it"); return ResultadoAviso(it) }
        val r = sonda()
        anotar("$que: ${r.texto}")
        when (r) {
            is ResultadoSonda.ConError -> Unit
            is ResultadoSonda.SinError -> return ResultadoAviso(null, comprobado = true)
            is ResultadoSonda.NoSeSabe -> return ResultadoAviso(null)
        }
    }
    return ResultadoAviso("Android sigue sin poder usar el DAC después de ${esperas.size} intentos")
}

// Como lo tiene Android: el tipo es el número de dentro (AudioSystem), no el de AudioDeviceInfo
data class ExtremoDac(val tipo: Int, val direccion: String, val nombre: String, val graba: Boolean)

fun tipoDeAndroid(tipo: Int, graba: Boolean): Int? = when (tipo) {
    AudioDeviceInfo.TYPE_USB_HEADSET -> if (graba) 0x82000000.toInt() else 0x4000000
    AudioDeviceInfo.TYPE_USB_DEVICE -> if (graba) 0x80001000.toInt() else 0x4000
    else -> null
}

// Los del DAC que se tomó, la salida antes que el micrófono. Con dos DAC y sin saber cuál es, ninguno: no se toca el que no es
fun delDac(todos: List<ExtremoDac>, nombre: String): List<ExtremoDac> {
    val unicos = todos.distinct()
    val suyos = unicos.filter { nombre.isNotBlank() && nombre in it.nombre }.ifEmpty { unicos }
    // «card=1;device=0»: la salida y el micrófono de un mismo DAC comparten la tarjeta
    if (suyos.map { tarjetaDe(it.direccion) }.distinct().size != 1) return emptyList()
    return suyos.sortedBy { it.graba }
}

fun tarjetaDe(direccion: String): String? = Regex("card=(\\d+)").find(direccion)?.groupValues?.get(1)

// 0 = se fue, 1 = volvió. Lo que se haya quitado se intenta devolver siempre, salvo que el DAC ya no esté: Android creería que hay uno.
// `espera`: lo que tiene el camino de MediaTek para cerrarse
fun irseYVolver(extremos: List<ExtremoDac>, espera: Long, mandar: (ExtremoDac, Int) -> Unit, esperar: (Long) -> Unit, sigue: () -> Boolean): String? {
    var queja: String? = null
    fun probar(e: ExtremoDac, estado: Int): Boolean = try { mandar(e, estado); true } catch (x: Exception) {
        val causa = (x as? InvocationTargetException)?.targetException ?: x
        if (queja == null) queja = "Android no aceptó el aviso (${causa.javaClass.simpleName})"
        false
    }
    val idos = ArrayList<ExtremoDac>()
    for (e in extremos) {
        if (idos.isNotEmpty()) esperar(100)
        // Aunque falle, pudo llegar
        idos += e
        if (!probar(e, 0)) break
    }
    esperar(espera)
    if (!sigue()) return "El DAC se desconectó"
    idos.forEachIndexed { i, e ->
        if (i > 0) esperar(100)
        if (!probar(e, 1)) { esperar(200); probar(e, 1) }
    }
    return queja
}

// La lista de Linux: « 1 [Audio          ]: USB-Audio - …»
fun tarjetaEnLista(lista: String, numero: String): Boolean = Regex("^\\s*${Regex.escape(numero)}\\s+\\[", RegexOption.MULTILINE).containsMatchIn(lista)

private const val ETIQUETA_OFFLOAD = "AudioUSBOffload"
private const val ETIQUETA_MARCA = "NepantlaDac"

// Shizuku lo corre en otro proceso, con la cuenta de adb. Solo sabe hacer esto. Lo que no es público de Android se busca por su nombre
@Keep
class ServicioAvisoDac : IAvisoDac.Stub() {
    // Cerrarse a la mitad dejaría el DAC quitado
    @Synchronized
    override fun destroy() { exitProcess(0) }

    @Synchronized
    override fun avisar(tipos: IntArray, direcciones: Array<String>, nombres: Array<String>, ruta: String, espera: Long): String? = try {
        val extremos = tipos.indices.map { ExtremoDac(tipos[it], direcciones[it], nombres[it], tipos[it] < 0) }
        val atributos = Class.forName("android.media.AudioDeviceAttributes")
        val nuevo = atributos.getConstructor(Int::class.javaPrimitiveType, String::class.java, String::class.java)
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "audio") as IBinder
        val audio = Class.forName("android.media.IAudioService\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        val fijar = Class.forName("android.media.IAudioService").getMethod("setWiredDeviceConnectionState", atributos, Int::class.javaPrimitiveType, String::class.java)
        // Linux tarda un poco en recuperar la tarjeta, y otro poco en tenerla lista. Si se puede ver la lista y no vuelve, avisar no serviría
        val numero = extremos.firstOrNull()?.let { tarjetaDe(it.direccion) }
        val tarjeta = numero?.let { File("/proc/asound/card$it") }
        val esta = { numero == null || leerArchivo(TARJETAS)?.let { tarjetaEnLista(it, numero) } ?: tarjeta!!.exists() }
        for (i in 0 until 20) { if (esta()) break; Thread.sleep(100) }
        if (!esta() && leerArchivo(TARJETAS) != null) "Linux no recuperó el DAC"
        else {
            Thread.sleep(250)
            // Las dos señas de que el DAC está. Lo que este proceso no alcance a ver no cuenta
            val senas = listOfNotNull(tarjeta, File(ruta)).filter { it.exists() }
            irseYVolver(extremos, espera, { e, estado -> fijar.invoke(audio, nuevo.newInstance(e.tipo, e.direccion, e.nombre), estado, "com.android.shell") }, Thread::sleep) { senas.all { it.exists() } }
        }
    } catch (e: ReflectiveOperationException) {
        "Este Android no tiene ese aviso (${e.javaClass.simpleName})"
    } catch (e: RuntimeException) {
        "Android no dejó dar el aviso (${e.javaClass.simpleName})"
    }

    @Volatile private var desde = ""

    override fun marcar(marca: String) {
        desde = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date(System.currentTimeMillis() - 100))
        Log.i(ETIQUETA_MARCA, marca)
    }

    // Por hora y no por número de líneas: logcat las cuenta antes de escoger las etiquetas, y las de otras apps taparían el error
    override fun registro(): String = correr("logcat", "-d", "-v", "threadtime", "-T", desde, "-s", ETIQUETA_OFFLOAD, ETIQUETA_MARCA)

    // Solo lo del audio USB: el registro entero lleva cosas de otras apps
    override fun datos(): String = listOf(
        "Tarjetas de sonido" to leerArchivo(TARJETAS).orEmpty(),
        "Propiedades" to correr("getprop").lines().filter { PROPIEDADES_USB.containsMatchIn(it) }.joinToString("\n"),
        "Registro de Android" to correr("logcat", "-d", "-v", "threadtime", "-s", *ETIQUETAS_USB).lines().takeLast(200).joinToString("\n")
    ).joinToString("\n\n") { (titulo, texto) -> "== $titulo ==\n${texto.trim().ifEmpty { "Nada, o no se pudo leer" }}" }

    private fun leerArchivo(ruta: String): String? = runCatching { File(ruta).readText() }.getOrNull()

    // Con tope: un programa que no termine dejaría la app esperando
    private fun correr(vararg orden: String): String = runCatching {
        val p = ProcessBuilder(*orden).redirectErrorStream(true).start()
        thread(isDaemon = true) { if (!p.waitFor(4, TimeUnit.SECONDS)) p.destroyForcibly() }
        p.inputStream.bufferedReader().use { it.readText() }
    }.getOrDefault("")

    private companion object {
        const val TARJETAS = "/proc/asound/cards"
        val PROPIEDADES_USB = Regex("usb.*offload|offload.*usb|audio.*offload", RegexOption.IGNORE_CASE)
        val ETIQUETAS_USB = arrayOf(ETIQUETA_OFFLOAD, ETIQUETA_MARCA, "UsbAlsaManager", "UsbAlsaDevice", "UsbAlsaJackDetector")
    }
}
