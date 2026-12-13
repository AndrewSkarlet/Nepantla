package com.project.nepantla.sonda.directo

import android.app.ActivityManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Proceso aislado («:directo») del experimento con android::AudioTrack nativo. Si algo de la vía
 * privada tumba el proceso, la Sonda sigue viva y anota cómo terminó. El proceso se termina a sí
 * mismo al desconectarse, para que cada corrida empiece limpia.
 */
class ServicioDirecto : Service() {
    private lateinit var hilo: HandlerThread
    private lateinit var manejador: Handler
    private lateinit var mensajero: Messenger

    // Una pista abierta a la vez (una prueba por proceso)
    private var handle = 0L
    private var iniciado = false
    private var abiertoEn = 0L
    private var cierre: JSONObject? = null
    private val cierreAutomatico = Runnable { cerrarPista("automatico") }

    override fun onCreate() {
        super.onCreate()
        hilo = HandlerThread("sonda-directo").apply { start() }
        manejador = object : Handler(hilo.looper) {
            override fun handleMessage(msg: Message) {
                val responder = msg.replyTo ?: return
                val respuesta = runCatching {
                    when (msg.what) {
                        MSG_SIMBOLOS -> SimbolosDirecto.resolver()
                        MSG_ABRIR -> abrir(msg.data)
                        MSG_CERRAR -> cerrarPista("pedido")
                        else -> JSONObject().put("resultado", "error").put("error", "Mensaje desconocido ${msg.what}")
                    }
                }.getOrElse { JSONObject().put("resultado", "error").put("error", it.toString()) }
                val m = Message.obtain(null, msg.what).apply { data = Bundle().apply { putString(CLAVE_JSON, respuesta.toString()) } }
                runCatching { responder.send(m) }
            }
        }
        mensajero = Messenger(manejador)
    }

    /**
     * Abre el android::AudioTrack nativo con los parámetros de [datos] y lo deja escribiendo ceros.
     * Se cierra solo a los [TOPE_ABIERTO_MS] aunque nadie lo pida.
     */
    private fun abrir(datos: Bundle): JSONObject {
        val r = JSONObject().put("pid", Process.myPid())
        val simbolos = SimbolosDirecto.resolver()
        val direcciones = SimbolosDirecto.direcciones(simbolos)
            ?: return r.put("resultado", "no_disponible").put("error", "Faltan símbolos o no se verificaron")
                .put("simbolos", simbolos)
        // Tamaño del objeto y desplazamiento de RefBase: los del propio framework en este teléfono
        val patron = runCatching {
            PatronAudioTrack.analizar(ElfSimbolos.leer(java.io.File(LIBMEDIA_JNI).readBytes()))
        }.getOrElse { return r.put("resultado", "no_disponible").put("error", "No se pudo leer $LIBMEDIA_JNI: $it") }
        r.put("verificacion", JSONObject().put("tamanoObjeto", patron.tamano ?: JSONObject.NULL)
            .put("desplazamientoVtable", patron.desplazamientoVbase ?: JSONObject.NULL)
            .put("coincidencias", patron.coincidencias).put("detalle", patron.detalle))
        if (!patron.valido) {
            return r.put("resultado", "no_disponible").put("error", "No se encontró el patrón new AudioTrack() en $LIBMEDIA_JNI")
        }
        if (!NativoDirecto.configurar(direcciones)) {
            return r.put("resultado", "error").put("error", "No se pudieron configurar las funciones")
        }
        val a = NativoDirecto.abrir(
            tasa = datos.getInt("tasa"), formato = datos.getInt("formato"), bytesFrame = datos.getInt("bytesFrame"),
            mascara = datos.getInt("mascara"), flags = datos.getInt("flags"), sesion = datos.getInt("sesion"),
            uid = Process.myUid(), pid = Process.myPid(), dispositivo = datos.getInt("dispositivo"),
            conAtributos = datos.getBoolean("conAtributos"), tamanoObjeto = patron.tamano!!,
            desplazamientoVtable = patron.desplazamientoVbase!!,
        )
        val estadoSet = a[0].toInt()
        r.put("estadoSet", estadoSet).put("strongCountTrasInc", a[2]).put("desplazamientoRefBase", a[3])
        if (a[4] == 1L) {
            return r.put("resultado", "error").put("error", "La vtable no dio un desplazamiento de RefBase válido")
                .put("cierre", "fuga")
        }
        handle = a[1]
        iniciado = false
        abiertoEn = System.nanoTime()
        cierre = null
        if (estadoSet != 0) {
            // set() falló: se libera la única referencia sin haber iniciado nada
            return r.put("resultado", "error").put("error", "AudioTrack::set() = $estadoSet").put("cierreDetalle", cerrarPista("fallo_set"))
        }
        val tono = datos.getBoolean("tono")
        // Experimento DoP: 1 = etapa 1 (solo silencio DSD), 2 = etapa 2 (tono DSD). Solo 176,4 kHz PCM_32.
        val dop = datos.getInt("dop")
        if (dop > 0) {
            if (datos.getInt("tasa") != GeneradorDop.TASA_DOP64 || datos.getInt("formato") != 0x3) {
                return r.put("resultado", "error").put("error", "DoP solo a 176,4 kHz PCM_32")
                    .put("cierreDetalle", cerrarPista("fallo_dop"))
            }
            val etapa = if (dop == 2) GeneradorDop.Etapa.TONO else GeneradorDop.Etapa.SILENCIO
            val c = NativoDirecto.cargarSenal(handle, GeneradorDop.senal(etapa), GeneradorDop.relleno(), datos.getInt("bytesFrame"))
            if (c != 0) {
                return r.put("resultado", "error").put("error", "No se pudo cargar la señal DoP ($c)")
                    .put("cierreDetalle", cerrarPista("fallo_dop"))
            }
        }
        val estadoStart = NativoDirecto.iniciar(
            handle, tono, datos.getInt("tasa"), datos.getInt("bytesFrame"),
            datos.getInt("fundidoMs"), datos.getInt("cerosAntesMs"), datos.getInt("cerosDespuesMs"),
        )
        if (estadoStart != 0) {
            return r.put("resultado", "error").put("error", "AudioTrack::start() = $estadoStart").put("cierreDetalle", cerrarPista("fallo_start"))
        }
        iniciado = true
        // Con tono, el tope sube a lo que dura la señal más margen (nunca más de TOPE_ABIERTO_TONO_MS)
        val conSenal = tono || dop > 0
        val tope = if (conSenal) datos.getLong("topeMs", TOPE_ABIERTO_MS).coerceIn(TOPE_ABIERTO_MS, TOPE_ABIERTO_TONO_MS) else TOPE_ABIERTO_MS
        manejador.postDelayed(cierreAutomatico, tope)
        val i = NativoDirecto.info(handle)
        return r.put("resultado", "abierto").put("tasa", i[0]).put("output", i[1]).put("strongCount", i[2])
    }

    /** stop() → join del hilo de escritura (tope 1 s) → decStrong solo si terminó. Idempotente. */
    private fun cerrarPista(motivo: String): JSONObject {
        cierre?.let { return it }
        if (handle == 0L) return JSONObject().put("resultado", "error").put("error", "No hay pista abierta")
        manejador.removeCallbacks(cierreAutomatico)
        // getSampleRate/getOutput solo si el track arrancó
        val info = if (iniciado) NativoDirecto.info(handle) else LongArray(7)
        val detalle = if (iniciado) NativoDirecto.detalleTono(handle) else LongArray(25)
        val c = NativoDirecto.cerrar(handle, TOPE_JOIN_MS)
        val abiertoMs = (System.nanoTime() - abiertoEn) / 1_000_000
        handle = 0L
        return JSONObject().put("resultado", "cerrado").put("motivo", motivo)
            .put("cierre", if (c[0] == 0L) "liberado" else "fuga")
            .put("strongCountAntesDecStrong", c[1]).put("bytesEscritos", c[2])
            .put("tasaAlCerrar", info[0]).put("outputAlCerrar", info[1]).put("abiertoMs", abiertoMs)
            .put("framesTono", info[5]).put("picoTono", info[6])
            .put("inicioEpochMs", detalle[0]).put("msFinCerosAntes", detalle[1]).put("msFinTono", detalle[2])
            .put("msFinCerosDespues", detalle[3]).put("framesFundido", detalle[4])
            .put("envolventeInicio", org.json.JSONArray((5 until 15).map { detalle[it] }))
            .put("envolventeFinal", org.json.JSONArray((15 until 25).map { detalle[it] }))
            .also { cierre = it }
    }

    override fun onBind(intent: Intent?): IBinder = mensajero.binder

    override fun onUnbind(intent: Intent?): Boolean {
        // Proceso nuevo en cada corrida: nada de lo que dejó la vía privada sobrevive
        Process.killProcess(Process.myPid())
        return false
    }

    companion object {
        const val MSG_SIMBOLOS = 1
        const val MSG_ABRIR = 2
        const val MSG_CERRAR = 3
        /** Ningún stream de la vía privada vive más de esto. */
        const val TOPE_ABIERTO_MS = 3_000L
        const val TOPE_JOIN_MS = 1_000
        /** Solo la prueba con señal: ceros + tono + ceros (3 s) más margen. */
        const val TOPE_ABIERTO_TONO_MS = 4_000L
        private const val LIBMEDIA_JNI = "/system/lib64/libmedia_jni.so"
        const val CLAVE_JSON = "json"
        const val SUFIJO_PROCESO = ":directo"
    }
}

/**
 * Una conexión con el proceso «:directo» para una prueba (abrir → capturar → cerrar). Al cerrarla el
 * proceso se termina. Bloquea: usar fuera del hilo principal.
 */
class SesionDirecta private constructor(
    private val app: Context,
    private val conexion: ServiceConnection,
    private val servicio: Messenger,
    private val hiloRespuestas: HandlerThread,
    private val receptor: Messenger,
    private val estado: Estado,
    private val inicio: Long,
) : AutoCloseable {
    class Estado {
        @Volatile var murio = false
        var latch = CountDownLatch(1)
        @Volatile var respuesta: JSONObject? = null
    }

    /** Manda [que] con [datos] y espera la respuesta hasta [topeMs]. */
    fun pedir(que: Int, datos: Bundle = Bundle(), topeMs: Long): JSONObject {
        if (estado.murio) return terminado()
        estado.latch = CountDownLatch(1)
        estado.respuesta = null
        runCatching { servicio.send(Message.obtain(null, que).apply { data = datos; replyTo = receptor }) }
            .onFailure { return terminado() }
        val aTiempo = estado.latch.await(topeMs, TimeUnit.MILLISECONDS)
        return when {
            estado.murio -> terminado()
            !aTiempo -> JSONObject().put("resultado", "error").put("error", "Sin respuesta en $topeMs ms")
            else -> estado.respuesta ?: JSONObject().put("resultado", "error").put("error", "Respuesta ilegible")
        }
    }

    private fun terminado() = JSONObject().put("resultado", "proceso_terminado")
        .put("salida", ClienteDirecto.motivoSalida(app, inicio) ?: JSONObject.NULL)

    override fun close() {
        runCatching { app.unbindService(conexion) }
        hiloRespuestas.quitSafely()
    }

    companion object {
        /** Arranca el proceso :directo y se conecta; null si no se pudo en 5 s. */
        fun abrir(contexto: Context): SesionDirecta? {
            val app = contexto.applicationContext
            val estado = Estado()
            val conectado = CountDownLatch(1)
            var servicio: Messenger? = null
            val hilo = HandlerThread("sonda-directo-sesion").apply { start() }
            val receptor = Messenger(object : Handler(hilo.looper) {
                override fun handleMessage(msg: Message) {
                    estado.respuesta = msg.data.getString(ServicioDirecto.CLAVE_JSON)?.let { runCatching { JSONObject(it) }.getOrNull() }
                    estado.latch.countDown()
                }
            })
            val conexion = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    servicio = Messenger(binder)
                    conectado.countDown()
                }
                override fun onServiceDisconnected(name: ComponentName?) {
                    estado.murio = true
                    estado.latch.countDown()
                }
            }
            val inicio = System.currentTimeMillis()
            if (!app.bindService(Intent(app, ServicioDirecto::class.java), conexion, Context.BIND_AUTO_CREATE) ||
                !conectado.await(5, TimeUnit.SECONDS)
            ) {
                runCatching { app.unbindService(conexion) }
                hilo.quitSafely()
                return null
            }
            return SesionDirecta(app, conexion, servicio!!, hilo, receptor, estado, inicio)
        }
    }
}

/** Habla con [ServicioDirecto] desde el proceso principal. Bloquea: usar fuera del hilo principal. */
object ClienteDirecto {

    /** Manda [que] y espera la respuesta hasta [topeMs]. Si el proceso muere, anota el motivo. */
    fun pedir(contexto: Context, que: Int, topeMs: Long): JSONObject {
        val app = contexto.applicationContext
        val inicio = System.currentTimeMillis()
        val conectado = CountDownLatch(1)
        val respondio = CountDownLatch(1)
        var servicio: Messenger? = null
        var respuesta: JSONObject? = null
        var murio = false
        val hiloRespuestas = HandlerThread("sonda-directo-cliente").apply { start() }
        val receptor = Messenger(object : Handler(hiloRespuestas.looper) {
            override fun handleMessage(msg: Message) {
                respuesta = msg.data.getString(ServicioDirecto.CLAVE_JSON)?.let { runCatching { JSONObject(it) }.getOrNull() }
                respondio.countDown()
            }
        })
        val conexion = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                servicio = Messenger(binder)
                conectado.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                // El proceso :directo murió con la conexión abierta
                murio = true
                respondio.countDown()
            }
        }
        try {
            val intent = Intent(app, ServicioDirecto::class.java)
            if (!app.bindService(intent, conexion, Context.BIND_AUTO_CREATE)) {
                return JSONObject().put("resultado", "error").put("error", "No se pudo iniciar el proceso :directo")
            }
            if (!conectado.await(5, TimeUnit.SECONDS)) {
                return JSONObject().put("resultado", "error").put("error", "El proceso :directo no respondió al conectar")
            }
            servicio!!.send(Message.obtain(null, que).apply { replyTo = receptor })
            val aTiempo = respondio.await(topeMs, TimeUnit.MILLISECONDS)
            return when {
                murio -> JSONObject().put("resultado", "proceso_terminado")
                    .put("salida", motivoSalida(app, inicio) ?: JSONObject.NULL)
                !aTiempo -> JSONObject().put("resultado", "error").put("error", "Sin respuesta en $topeMs ms")
                else -> respuesta ?: JSONObject().put("resultado", "error").put("error", "Respuesta ilegible")
            }
        } finally {
            runCatching { app.unbindService(conexion) }
            hiloRespuestas.quitSafely()
        }
    }

    /** Por qué terminó el proceso :directo (API 30+): motivo, señal o código y descripción. */
    fun motivoSalida(contexto: Context, desde: Long): JSONObject? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        // El sistema tarda un momento en registrar la salida
        Thread.sleep(500)
        val am = contexto.getSystemService(ActivityManager::class.java)
        val info = runCatching { am.getHistoricalProcessExitReasons(contexto.packageName, 0, 10) }.getOrNull()
            ?.firstOrNull { it.processName.endsWith(ServicioDirecto.SUFIJO_PROCESO) && it.timestamp >= desde }
            ?: return null
        return JSONObject().put("motivo", info.reason).put("estado", info.status)
            .put("descripcion", info.description ?: JSONObject.NULL)
    }

    /** Para la interfaz: corre [pedir] en un hilo y entrega el resultado en el hilo principal. */
    fun pedirEnSegundoPlano(contexto: Context, que: Int, topeMs: Long, alTerminar: (JSONObject) -> Unit) {
        val principal = Handler(Looper.getMainLooper())
        thread(name = "sonda-directo-pedido") {
            val r = runCatching { pedir(contexto, que, topeMs) }
                .getOrElse { JSONObject().put("resultado", "error").put("error", it.toString()) }
            principal.post { alTerminar(r) }
        }
    }
}
