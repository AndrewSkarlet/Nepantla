package com.project.nepantla

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import androidx.annotation.Keep
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import rikka.shizuku.Shizuku
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.system.exitProcess

// ---------- Decirle a Android que el DAC se fue y volvió ----------
//
// En los teléfonos con MediaTek, el DAC devuelto se queda mudo hasta que Android lo vuelve a ver conectarse (docs/ESTADO-usb.md). Ese aviso
// pide un permiso que tiene adb y no una app: lo da Shizuku, si la persona lo instaló, lo inició y dejó que Nepantla lo use. Sin él, se
// reconecta el cable, como siempre.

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

    // null = Android volvió a ver el DAC. Que suene no se puede saber desde aquí. Tarda: fuera del hilo principal
    fun avisar(app: Context, nombre: String, ruta: String): String? {
        // La forma de pedirlo es la de Android 13 en adelante; en otra no se ha probado
        if (Build.VERSION.SDK_INT < 33) return "Hace falta Android 13 o más nuevo"
        val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "Android no dice qué hay conectado"
        // La dirección cambia al reconectar: se lee cada vez
        fun ahora() = delDac(audio.getDevices(AudioManager.GET_DEVICES_ALL).mapNotNull(::extremoDe), nombre)
        val extremos = ahora()
        val salida = extremos.firstOrNull { !it.graba } ?: return "Android no tiene ese DAC como salida"
        val args = Shizuku.UserServiceArgs(ComponentName(app.packageName, ServicioAvisoDac::class.java.name))
            .daemon(false).processNameSuffix("dac").debuggable(BuildConfig.DEBUG).version(BuildConfig.VERSION_CODE)
        val llego = CountDownLatch(1)
        val servicio = AtomicReference<IAvisoDac?>()
        val conexion = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName?, b: IBinder?) { servicio.set(b?.let { IAvisoDac.Stub.asInterface(it) }); llego.countDown() }
            override fun onServiceDisconnected(n: ComponentName?) {}
        }
        try {
            Shizuku.bindUserService(args, conexion)
            if (!llego.await(10, TimeUnit.SECONDS)) return "Shizuku no contestó"
            val s = servicio.get() ?: return "Shizuku no contestó"
            s.avisar(extremos.map { it.tipo }.toIntArray(), extremos.map { it.direccion }.toTypedArray(), extremos.map { it.nombre }.toTypedArray(), ruta)?.let { return it }
        } catch (e: Exception) {
            return "Shizuku falló (${e.javaClass.simpleName})"
        } finally {
            // Solo vive mientras hace falta
            runCatching { Shizuku.unbindUserService(args, conexion, true) }
        }
        repeat(20) {
            if (salida in ahora()) return null
            Thread.sleep(100)
        }
        return "Android no volvió a ver el DAC"
    }

    private fun extremoDe(d: AudioDeviceInfo): ExtremoDac? {
        val tipo = tipoDeAndroid(d.type, d.isSource) ?: return null
        return if (Build.VERSION.SDK_INT < 28 || d.address.isEmpty()) null else ExtremoDac(tipo, d.address, d.productName?.toString().orEmpty(), d.isSource)
    }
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
// La espera es la que necesita el camino de MediaTek para cerrarse; con unos 0,4 s bastó (visto en un Motorola)
fun irseYVolver(extremos: List<ExtremoDac>, mandar: (ExtremoDac, Int) -> Unit, esperar: (Long) -> Unit, sigue: () -> Boolean): String? {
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
    esperar(600)
    if (!sigue()) return "El DAC se desconectó"
    idos.forEachIndexed { i, e ->
        if (i > 0) esperar(100)
        if (!probar(e, 1)) { esperar(200); probar(e, 1) }
    }
    return queja
}

// Shizuku lo corre en otro proceso, con la cuenta de adb. Solo sabe hacer esto. Lo que no es público de Android se busca por su nombre
@Keep
class ServicioAvisoDac : IAvisoDac.Stub() {
    // Cerrarse a la mitad dejaría el DAC quitado
    @Synchronized
    override fun destroy() { exitProcess(0) }

    @Synchronized
    override fun avisar(tipos: IntArray, direcciones: Array<String>, nombres: Array<String>, ruta: String): String? = try {
        val extremos = tipos.indices.map { ExtremoDac(tipos[it], direcciones[it], nombres[it], tipos[it] < 0) }
        val atributos = Class.forName("android.media.AudioDeviceAttributes")
        val nuevo = atributos.getConstructor(Int::class.javaPrimitiveType, String::class.java, String::class.java)
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "audio") as IBinder
        val audio = Class.forName("android.media.IAudioService\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        val fijar = Class.forName("android.media.IAudioService").getMethod("setWiredDeviceConnectionState", atributos, Int::class.javaPrimitiveType, String::class.java)
        // Las dos señas de que el DAC está. Lo que este proceso no alcance a ver no cuenta
        val tarjeta = extremos.firstOrNull()?.let { tarjetaDe(it.direccion) }?.let { File("/proc/asound/card$it") }
        // Linux tarda un poco en recuperar la tarjeta
        for (i in 0 until 15) { if (tarjeta == null || tarjeta.exists()) break; Thread.sleep(100) }
        val senas = listOfNotNull(tarjeta, File(ruta)).filter { it.exists() }
        irseYVolver(extremos, { e, estado -> fijar.invoke(audio, nuevo.newInstance(e.tipo, e.direccion, e.nombre), estado, "com.android.shell") }, Thread::sleep) { senas.all { it.exists() } }
    } catch (e: ReflectiveOperationException) {
        "Este Android no tiene ese aviso (${e.javaClass.simpleName})"
    } catch (e: RuntimeException) {
        "Android no dejó dar el aviso (${e.javaClass.simpleName})"
    }
}
