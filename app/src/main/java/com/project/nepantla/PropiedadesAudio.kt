package com.project.nepantla

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

// ---------- Consultas de salida a Android, con caché (0.12.0) ----------
//
// AudioManager.getProperty(OUTPUT_SAMPLE_RATE / FRAMES_PER_BUFFER) y
// AudioTrack.isDirectPlaybackSupported son llamadas binder a AudioFlinger /
// AudioPolicy (getPrimaryOutputSamplingRate, getPrimaryOutputFrameCount,
// isDirectOutputSupported). Antes se repetían en cada recomposición y en cada
// vuelta del sondeo del Laboratorio. Ahora se consultan una vez y solo se
// vuelven a pedir al abrir una pantalla que las muestra (refrescar()) o cuando
// cambia un dispositivo de salida.
object PropiedadesAudio {
    data class Mezclador(val hz: Int?, val framesPorBufer: Int?)

    // Consultas que llegaron de verdad a Android (para verificar en el Laboratorio)
    private val consultas = AtomicLong(0)
    fun consultasReales(): Long = consultas.get()

    // Sube cada vez que cambia un dispositivo de salida (las pantallas la observan)
    private val _generacion = MutableStateFlow(0)
    val generacion: StateFlow<Int> = _generacion

    @Volatile private var mezclador: Mezclador? = null
    private val cache = ConcurrentHashMap<String, Any>()
    private var vigilando = false

    private val callback = object : AudioDeviceCallback() {
        // Al registrarse, Android avisa de los dispositivos que ya estaban: eso no es un cambio
        private var primera = true
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            if (primera) { primera = false; return }
            cambio(added)
        }
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = cambio(removed)
        private fun cambio(lista: Array<out AudioDeviceInfo>) {
            if (lista.any { it.isSink }) refrescar()
        }
    }

    @Synchronized
    private fun vigilar(context: Context) {
        if (vigilando) return
        context.applicationContext.getSystemService(AudioManager::class.java)
            ?.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        vigilando = true
    }

    // Olvida lo consultado: lo siguiente que se pida va a Android
    fun refrescar() {
        mezclador = null
        cache.clear()
        _generacion.value = _generacion.value + 1
    }

    fun mezclador(context: Context): Mezclador {
        mezclador?.let { return it }
        vigilar(context)
        val am = context.getSystemService(AudioManager::class.java)
        consultas.addAndGet(2)
        return Mezclador(
            hz = am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull(),
            framesPorBufer = am?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()
        ).also { mezclador = it }
    }

    // Lo ya consultado, sin preguntar a Android (null = hay que consultar). Seguro en el hilo principal.
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> enCache(clave: String): T? = cache[clave] as? T

    // Cualquier otra consulta a Android con su clave (p. ej. soporte directo de un formato)
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> recordar(context: Context, clave: String, consultar: () -> T): T {
        cache[clave]?.let { return it as T }
        vigilar(context)
        consultas.incrementAndGet()
        return consultar().also { cache[clave] = it }
    }
}
