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
    private lateinit var mensajero: Messenger

    override fun onCreate() {
        super.onCreate()
        hilo = HandlerThread("sonda-directo").apply { start() }
        mensajero = Messenger(object : Handler(hilo.looper) {
            override fun handleMessage(msg: Message) {
                val responder = msg.replyTo ?: return
                val respuesta = when (msg.what) {
                    MSG_SIMBOLOS -> runCatching { SimbolosDirecto.resolver() }
                        .getOrElse { JSONObject().put("resultado", "error").put("error", it.toString()) }
                    else -> JSONObject().put("resultado", "error").put("error", "Mensaje desconocido ${msg.what}")
                }
                val m = Message.obtain(null, msg.what).apply { data = Bundle().apply { putString(CLAVE_JSON, respuesta.toString()) } }
                runCatching { responder.send(m) }
            }
        })
    }

    override fun onBind(intent: Intent?): IBinder = mensajero.binder

    override fun onUnbind(intent: Intent?): Boolean {
        // Proceso nuevo en cada corrida: nada de lo que dejó la vía privada sobrevive
        Process.killProcess(Process.myPid())
        return false
    }

    companion object {
        const val MSG_SIMBOLOS = 1
        const val CLAVE_JSON = "json"
        const val SUFIJO_PROCESO = ":directo"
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
    private fun motivoSalida(contexto: Context, desde: Long): JSONObject? {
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
