package com.project.nepantla

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// ---------- Vibrar con la música ----------
//
// Pedido de Andrew, 26 de diciembre de 2026. Core encuentra los golpes en una copia de lo que va a sonar y dice cuándo se
// oyen (motor/src/vibracion.rs); aquí se vibra. Nada de esto toca el sonido, así que también vale con bit perfect.
//
// Apagado no hay hilo ni análisis. Encendido, el hilo vive solo mientras suena algo en este teléfono.

// Lo que tarda en sentirse el motor de vibración de un teléfono. Supuesto, sin medir: cambia con cada modelo
private const val ADELANTO_MS = 20

// El orden es el de Core
enum class FuenteVibracion(val titulo: String, val ayuda: String) {
    GRAVES("Graves", "Vibra con el bombo y el bajo."),
    VOZ("Voz", "Vibra con los tonos donde suele estar la voz. Es aproximado: en esos tonos también suenan guitarras, teclados y parte de la batería."),
    GENERAL("General", "Vibra con todo lo que suena, sea grave o agudo.");

    companion object { fun desdeClave(clave: String?) = entries.firstOrNull { it.name == clave } ?: GRAVES }
}

// De fábrica, como la primera versión, que a Andrew le gustó
const val INTENSIDAD_DE_FABRICA = 100
const val DETALLE_DE_FABRICA = 50
val INTENSIDADES = 10..150
val DETALLES = 0..100

// Sin control de intensidad todos los golpes se sienten igual: los flojos se callan, menos cuanto más detalle se pide
fun fuerzaMinimaSencilla(detalle: Int): Int = if (detalle <= 50) 60 - detalle * 30 / 50 else 30 - (detalle - 50) * 25 / 50

data class Pulso(val ms: Long, val amplitud: Int)

// `fuerza`: de 1 a 100. null = no vale la pena vibrar. Pasando de 100 la intensidad también alarga: la amplitud de Android tiene tope
fun pulsoPara(fuerza: Int, conIntensidad: Boolean, intensidad: Int = INTENSIDAD_DE_FABRICA, detalle: Int = DETALLE_DE_FABRICA): Pulso? {
    val i = intensidad.coerceIn(INTENSIDADES)
    val f = fuerza.coerceIn(1, 100)
    return when {
        conIntensidad -> Pulso((25L + f * 35 / 100) * (200 + maxOf(i - 100, 0)) / 200, ((60 + f * 195 / 100) * i / 100).coerceIn(1, 255))
        f < fuerzaMinimaSencilla(detalle.coerceIn(DETALLES)) -> null
        // Aquí la fuerza solo se puede decir con la duración
        else -> Pulso(15L + f * 30 / 100, VibrationEffect.DEFAULT_AMPLITUDE)
    }
}

fun debeVibrar(encendida: Boolean, puede: Boolean, musica: Boolean, radio: Boolean): Boolean = encendida && puede && (musica || radio)

object Vibracion {
    const val CLAVE = "vibrar_con_musica"
    const val CLAVE_FUENTE = "vibrar_fuente"
    const val CLAVE_INTENSIDAD = "vibrar_intensidad"
    const val CLAVE_DETALLE = "vibrar_detalle"

    var encendida by mutableStateOf(false)
        private set
    var fuente by mutableStateOf(FuenteVibracion.GRAVES)
        private set
    var intensidad by mutableStateOf(INTENSIDAD_DE_FABRICA)
        private set
    var detalle by mutableStateOf(DETALLE_DE_FABRICA)
        private set
    val deFabrica: Boolean get() = fuente == FuenteVibracion.GRAVES && intensidad == INTENSIDAD_DE_FABRICA && detalle == DETALLE_DE_FABRICA
    // El teléfono tiene con qué (una tableta puede no tener), y puede vibrar más o menos fuerte
    var puede = false
        private set
    var conIntensidad = false
        private set

    private var prefs: SharedPreferences? = null
    private var vibrador: Vibrator? = null
    private var musica = false
    private var radio = false
    private var hilo: Hilo? = null

    fun iniciar(context: Context) {
        if (prefs != null) return
        val app = context.applicationContext
        val p = app.getSharedPreferences("nepantla_ajustes", Context.MODE_PRIVATE)
        prefs = p
        vibrador = runCatching {
            if (Build.VERSION.SDK_INT >= 31) app.getSystemService(VibratorManager::class.java)?.defaultVibrator
            else app.getSystemService(Vibrator::class.java)
        }.getOrNull()
        puede = vibrador?.hasVibrator() == true
        conIntensidad = puede && vibrador?.hasAmplitudeControl() == true
        encendida = p.getBoolean(CLAVE, false)
        fuente = FuenteVibracion.desdeClave(p.getString(CLAVE_FUENTE, null))
        intensidad = p.getInt(CLAVE_INTENSIDAD, INTENSIDAD_DE_FABRICA).coerceIn(INTENSIDADES)
        detalle = p.getInt(CLAVE_DETALLE, DETALLE_DE_FABRICA).coerceIn(DETALLES)
        aplicar()
    }

    fun cambiar(si: Boolean) {
        encendida = si
        prefs?.edit()?.putBoolean(CLAVE, si)?.apply()
        aplicar()
        // Al encender se siente una vez: si no, es Android quien no deja vibrar
        if (si) vibrar(80)
    }

    // Se siente en 1 s o menos: Core va por delante de lo que se oye
    fun ajustar(fuente: FuenteVibracion = this.fuente, intensidad: Int = this.intensidad, detalle: Int = this.detalle) {
        this.fuente = fuente
        this.intensidad = intensidad.coerceIn(INTENSIDADES)
        this.detalle = detalle.coerceIn(DETALLES)
        prefs?.edit()?.putString(CLAVE_FUENTE, fuente.name)?.putInt(CLAVE_INTENSIDAD, this.intensidad)?.putInt(CLAVE_DETALLE, this.detalle)?.apply()
        aplicar()
    }

    // Al soltar la barra de intensidad, para sentir cómo queda
    fun probar() = vibrar(80)

    // Lo que suena en este teléfono, desde el servicio
    @Synchronized fun suenaMusica(si: Boolean) { musica = si; revisar() }
    @Synchronized fun suenaRadio(si: Boolean) { radio = si; revisar() }

    // También al cargarse el motor: los ajustes se leen antes
    @Synchronized fun aplicar() {
        MotorNepantla.vibracion(encendida && puede, fuente.ordinal, detalle)
        revisar()
    }

    private fun revisar() {
        val debe = debeVibrar(encendida, puede, musica, radio)
        if (debe == (hilo != null)) return
        if (debe) hilo = Hilo().also { it.start() }
        else {
            hilo?.terminar()
            hilo = null
            runCatching { vibrador?.cancel() }
        }
    }

    private class Hilo : Thread("nepantla-vibrar") {
        @Volatile private var sigue = true

        fun terminar() { sigue = false; interrupt() }

        override fun run() {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY)
            try {
                while (sigue) {
                    val r = MotorNepantla.siguienteGolpe(ADELANTO_MS)
                    if (r > 0) { if (sigue) vibrar(r) } else sleep((-r).coerceIn(1, 100).toLong())
                }
            } catch (_: InterruptedException) {
                // Pausa o apagado
            }
        }
    }

    // Como vibración de multimedia: así valen los ajustes de Android para ella
    private fun vibrar(fuerza: Int) {
        val v = vibrador ?: return
        val p = pulsoPara(fuerza, conIntensidad, intensidad, detalle) ?: return
        runCatching {
            val efecto = VibrationEffect.createOneShot(p.ms, p.amplitud)
            if (Build.VERSION.SDK_INT >= 33) v.vibrate(efecto, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA))
            else @Suppress("DEPRECATION") v.vibrate(efecto, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        }
    }
}
