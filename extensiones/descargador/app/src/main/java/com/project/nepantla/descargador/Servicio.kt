package com.project.nepantla.descargador

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.concurrent.Executors

/** Una canción pedida, y cómo va. La pantalla lo lee directo. */
class Descarga(val hallazgo: Hallazgo, val conVideo: Boolean) {
    enum class Paso { ESPERA, AUDIO, VIDEO, LISTA, FALLO, CANCELADA }

    var paso by mutableStateOf(Paso.ESPERA)
    /** De 0 a 1; null si la fuente no dice cuánto falta. */
    var avance by mutableStateOf<Float?>(null)
    /** El nombre con que quedó, el aviso o el motivo del fallo. */
    var nota by mutableStateOf("")
    @Volatile var parar = false

    val activa get() = paso == Paso.ESPERA || paso == Paso.AUDIO || paso == Paso.VIDEO
}

/** Baja una por una, y sigue aunque se salga de la app: por eso es un servicio con su notificación. */
class Servicio : Service() {
    private val hilo = Executors.newSingleThreadExecutor()
    private val pantalla = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CANAL, "Descargas", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, aviso("Preparando…", null))
        val nuevas = pendientes.toList()
        pendientes.clear()
        nuevas.forEach { d ->
            hilo.execute { bajar(d) }
        }
        // Después de la última: el número dice si mientras llegó otra
        hilo.execute { pantalla.post { if (stopSelfResult(startId)) stopForeground(STOP_FOREGROUND_REMOVE) } }
        return START_NOT_STICKY
    }

    /** Desde Android 15 hay un tope de 6 horas al día. Sin parar aquí, Android cerraría la app. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        lista.filter { it.activa }.forEach { it.parar = true }
        stopSelf()
    }

    override fun onDestroy() {
        hilo.shutdown()
        super.onDestroy()
    }

    private fun bajar(d: Descarga) {
        if (d.parar) return cambiar { d.paso = Descarga.Paso.CANCELADA }
        val temporal = File(cacheDir, "bajando").apply { deleteRecursively(); mkdirs() }
        val h = d.hallazgo
        cambiar { d.paso = Descarga.Paso.AUDIO }
        avisar(h.titulo, null)
        try {
            var ultimo = 0L
            val oyente = object : YtDlp.Oyente {
                override fun cancelada() = d.parar
                override fun avance(que: String, van: Double, total: Double) {
                    // yt-dlp avisa muchas veces por segundo, y Android descarta notificaciones si llegan tantas
                    val ahora = System.currentTimeMillis()
                    if (ahora - ultimo < 400) return
                    ultimo = ahora
                    val parte = if (total > 0) (van / total).toFloat().coerceIn(0f, 1f) else null
                    cambiar {
                        d.paso = if (que == "video") Descarga.Paso.VIDEO else Descarga.Paso.AUDIO
                        d.avance = parte
                    }
                    avisar(h.titulo, parte)
                }
            }
            val bajado = YtDlp.de(this).bajar(h, d.conVideo, temporal, oyente) ?: return cambiar { d.paso = Descarga.Paso.CANCELADA }
            val quedo = Guardar.todo(this, bajado.first, Guardar.nombre(h.artista, h.titulo))
            cambiar { d.nota = bajado.second ?: quedo; d.paso = Descarga.Paso.LISTA }
        } catch (e: Exception) {
            cambiar { d.nota = e.message ?: "No se pudo"; d.paso = Descarga.Paso.FALLO }
        } finally {
            temporal.deleteRecursively()
        }
    }

    private fun cambiar(que: () -> Unit) { pantalla.post(que) }

    private fun avisar(titulo: String, avance: Float?) = getSystemService(NotificationManager::class.java).notify(1, aviso(titulo, avance))

    private fun aviso(titulo: String, avance: Float?): Notification = Notification.Builder(this, CANAL)
        .setSmallIcon(R.drawable.ic_bajar)
        .setContentTitle(titulo)
        .setProgress(100, ((avance ?: 0f) * 100).toInt(), avance == null)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, PantallaDescargador::class.java), PendingIntent.FLAG_IMMUTABLE))
        .build()

    companion object {
        private const val CANAL = "descargas"

        /** Las de esta sesión, la más nueva primero. Solo se cambia desde el hilo de la pantalla. */
        val lista = mutableStateListOf<Descarga>()
        private val pendientes = mutableListOf<Descarga>()

        fun pedir(contexto: Context, h: Hallazgo, conVideo: Boolean) {
            val d = Descarga(h, conVideo)
            lista.add(0, d)
            pendientes += d
            contexto.startForegroundService(Intent(contexto, Servicio::class.java))
        }
    }
}
