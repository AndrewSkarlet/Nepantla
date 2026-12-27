package com.project.nepantla.red

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.project.nepantla.MainActivity
import com.project.nepantla.R
import com.project.nepantla.Telefonos

private const val TAG = "NepantlaRed"

// ---------- El servicio mientras algo está encendido ----------
//
// Mantiene viva la app para que el otro teléfono la encuentre. Tipo connectedDevice: no tiene el límite de 6 horas de
// dataSync. Se empieza con la app a la vista: en Android 17, si no, lo que pida el otro teléfono no podría sonar.
class ServicioRed : Service() {
    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var dicho: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Telefonos.iniciar(this)
        val puesto = runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, notificacion(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(ID, notificacion())
        }.onFailure { Log.w(TAG, "Android no dejó empezar el servicio", it) }.isSuccess
        if (intent?.action == APAGAR) Telefonos.conexion.encender(false)
        actual = this
        // Pudo apagarse mientras empezaba
        if (!puesto || intent?.action == APAGAR || Telefonos.red?.debeSeguir != true) terminar() else refrescar()
        // Sin START_STICKY: si Android cierra la app, se sigue al abrirla. Desde el fondo no podría hacer sonar nada
        return START_NOT_STICKY
    }

    // Mientras esto vive, ni la CPU ni el Wi-Fi se duermen. También sin nadie conectado: dormido no alcanza a contestar al que vuelve, y la
    // canción no sale. No es para siempre: tras unos minutos sin nadie, Nodo descansa y se sueltan. El servicio
    // sigue, porque sin él Android le quita la red a la app con la pantalla apagada, y una llamada no llegaría.
    // Desde Android 14 el del Wi-Fi solo vale con la pantalla encendida, y no hay otro: ahí queda el de la CPU
    private fun refrescar() {
        if (Telefonos.red?.enReposo == true) soltar() else sostener()
        val texto = Telefonos.red?.textoNotificacion
        if (texto == dicho) return
        dicho = texto
        runCatching { getSystemService(NotificationManager::class.java)?.notify(ID, notificacion()) }
    }

    private fun sostener() {
        if (cpu == null) cpu = getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Nepantla:red")?.apply { setReferenceCounted(false); acquire() }
        @Suppress("DEPRECATION")
        if (wifi == null) wifi = applicationContext.getSystemService(WifiManager::class.java)
            ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Nepantla:red")?.apply { setReferenceCounted(false); acquire() }
    }

    private fun soltar() {
        runCatching { cpu?.release() }; cpu = null
        runCatching { wifi?.release() }; wifi = null
    }

    private fun terminar() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (actual === this) actual = null
        soltar()
        super.onDestroy()
    }

    private fun notificacion(): Notification {
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(NotificationChannel(CANAL, "Conectar teléfonos", NotificationManager.IMPORTANCE_LOW))
        val abrir = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val apagar = PendingIntent.getService(this, 1, Intent(this, ServicioRed::class.java).setAction(APAGAR), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(R.drawable.ic_conectar)
            .setContentTitle("Conectar teléfonos")
            .setContentText(Telefonos.red?.textoNotificacion)
            .setContentIntent(abrir)
            .addAction(0, "Apagar", apagar)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .build()
    }

    companion object {
        private const val CANAL = "red"
        private const val ID = 4781
        private const val APAGAR = "com.project.nepantla.APAGAR_RED"

        // Solo en el hilo principal
        private var actual: ServicioRed? = null
        val vivo: Boolean get() = actual != null

        fun empezar(c: Context) {
            runCatching { ContextCompat.startForegroundService(c, Intent(c, ServicioRed::class.java)) }.onFailure { Log.w(TAG, "Android no dejó empezar el servicio", it) }
        }
        fun actualizar() { actual?.refrescar() }
        // No con stopService: si aún no alcanzó a ponerse en primer plano, Android cierra la app. Ese se da cuenta solo (debeSeguir)
        fun detener() { actual?.terminar() }
    }
}
