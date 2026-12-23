package com.project.nepantla

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "NepantlaAnalisis"

// ---------- Solo mientras carga: un trabajo de Android ----------
//
// Empieza solo al cargar, aunque la app esté cerrada. Android lo corta cada 10 a 30 minutos y lo vuelve a lanzar.
// Tras reiniciar el teléfono hay que abrir la app una vez.
@SuppressLint("SpecifyJobSchedulerIdRange") // No hay WorkManager con quien chocar
class TrabajoAnalisis : JobService() {
    // De cada vez que arranca: la anterior puede estar todavía soltando su canción
    private var parar = AtomicBoolean()

    override fun onStartJob(p: JobParameters): Boolean {
        MotorNepantla.iniciar(this)
        val mia = AtomicBoolean().also { parar = it }
        Thread({
            val termino = runCatching { AnalizadorBiblioteca.correr(this) { !mia.get() } }
                .onFailure { Log.w(TAG, "Se detuvo el análisis", it) }.getOrDefault(false)
            if (!mia.get()) jobFinished(p, !termino && AnalizadorBiblioteca.activo(this))
        }, "nepantla-analisis").start()
        return true
    }

    // Se desconectó el cargador o se acabó el tiempo. true = volver a lanzarlo cuando se pueda
    override fun onStopJob(p: JobParameters): Boolean {
        parar.set(true)
        MotorNepantla.cancelarAnalisisBiblioteca()
        return AnalizadorBiblioteca.activo(this)
    }

    companion object {
        private const val ID = 2800

        fun programar(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(ID) != null) return
            val trabajo = JobInfo.Builder(ID, ComponentName(c, TrabajoAnalisis::class.java))
                .setRequiresCharging(true)
                .setBackoffCriteria(60_000, JobInfo.BACKOFF_POLICY_LINEAR)
                .build()
            if (js.schedule(trabajo) != JobScheduler.RESULT_SUCCESS) Log.w(TAG, "Android no aceptó el trabajo")
        }

        fun quitar(c: Context) { c.getSystemService(JobScheduler::class.java)?.cancel(ID) }
    }
}

// ---------- El servicio con notificación ----------

// Los dos van en el manifiesto, cada uno con su permiso. `mediaProcessing` existe desde Android 15
fun tipoDeServicio(sdk: Int): Int =
    if (sdk >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC

class ServicioAnalisis : Service() {
    @Volatile private var parar = false
    private var hilo: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null

    // Con «solo mientras carga», al desconectar para; lo que falte lo sigue el trabajo de Android
    private val alDesconectar = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // El del informe es corto: se termina
            if (AnalizadorBiblioteca.soloCargando(c) && AnalizadorBiblioteca.informe !is EstadoInforme.Haciendo) terminar()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        MotorNepantla.iniciar(this)
        ContextCompat.registerReceiver(this, alDesconectar, IntentFilter(Intent.ACTION_POWER_DISCONNECTED), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Siempre primero: Android cierra la app si tarda en ponerse en primer plano
        val puesto = runCatching {
            // Sin ServiceCompat: borra los tipos posteriores a Android 14, y Android 15 no deja empezar sin tipo
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID_NOTIFICACION, notificacion(), tipoDeServicio(Build.VERSION.SDK_INT))
            else startForeground(ID_NOTIFICACION, notificacion())
        }.onFailure { Log.w(TAG, "Android no dejó empezar el servicio", it) }.isSuccess
        when {
            intent?.action == ACCION_PAUSAR -> { AnalizadorBiblioteca.pausar(this); terminar() }
            !puesto -> terminar()
            hilo == null -> empezar()
        }
        return START_NOT_STICKY
    }

    private fun empezar() {
        wakeLock = getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Nepantla:analisis")
            ?.apply { acquire(6 * 60 * 60_000L) }
        hilo = Thread({
            runCatching { AnalizadorBiblioteca.correr(this, todo = { AnalizadorBiblioteca.tocaTodo(this) }, alAvanzar = ::avisar) { !parar } }.onFailure { Log.w(TAG, "Se detuvo el análisis", it) }
            android.os.Handler(mainLooper).post { terminar() }
        }, "nepantla-analisis").apply { start() }
    }

    private fun terminar() {
        if (!parar) { parar = true; MotorNepantla.cancelarAnalisisBiblioteca() }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // Android 15 o posterior: 6 horas al día como mucho. Se puede seguir al abrir la app otra vez
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.i(TAG, "Android cortó el servicio: pasó de su tiempo")
        terminar()
    }

    override fun onDestroy() {
        parar = true
        runCatching { unregisterReceiver(alDesconectar) }
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        super.onDestroy()
    }

    private var ultimoAviso = 0L
    private fun avisar() {
        val ahora = android.os.SystemClock.elapsedRealtime()
        if (parar || ahora - ultimoAviso < 2_000) return
        ultimoAviso = ahora
        // Sin permiso de notificaciones Android la descarta: el análisis sigue igual
        runCatching { getSystemService(NotificationManager::class.java)?.notify(ID_NOTIFICACION, notificacion()) }
    }

    private fun notificacion(): Notification {
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CANAL, "Análisis de la biblioteca", NotificationManager.IMPORTANCE_LOW)
        )
        val a = AnalizadorBiblioteca.avance
        val informe = AnalizadorBiblioteca.informe as? EstadoInforme.Haciendo
        val abrir = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val pausar = PendingIntent.getService(this, 1, Intent(this, ServicioAnalisis::class.java).setAction(ACCION_PAUSAR), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(R.drawable.ic_waveform)
            .setContentTitle("Analizando tu música")
            .setContentText(informe?.let { "Informe: faltan ${it.faltan} de ${it.ids.size}" } ?: a?.let(::textoAvance))
            .setProgress(informe?.ids?.size ?: a?.total ?: 0, informe?.let { it.ids.size - it.faltan } ?: a?.hechas ?: 0, a == null)
            .setContentIntent(abrir)
            .addAction(R.drawable.ic_pause, "Pausar", pausar)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .build()
    }

    companion object {
        private const val CANAL = "analisis"
        private const val ID_NOTIFICACION = 2801
        private const val ACCION_PAUSAR = "com.project.nepantla.PAUSAR_ANALISIS"

        fun empezar(c: Context) {
            runCatching { ContextCompat.startForegroundService(c, Intent(c, ServicioAnalisis::class.java)) }
                .onFailure { Log.w(TAG, "Android no dejó empezar el servicio", it) }
        }

        fun detener(c: Context) { runCatching { c.stopService(Intent(c, ServicioAnalisis::class.java)) } }
    }
}
