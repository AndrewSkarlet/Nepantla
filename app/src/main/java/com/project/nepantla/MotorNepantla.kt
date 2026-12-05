package com.project.nepantla

import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import org.json.JSONObject

// ---------- Puente con el motor de audio nativo (Rust) ----------
//
// La librería libnepantla_motor.so la compila GitHub Actions desde la carpeta
// motor/. Si la app se compiló sin ella (p. ej. en una PC sin Rust), el motor
// simplemente no está disponible y todo sigue funcionando con ExoPlayer.
// @Keep: el optimizador (R8) no debe renombrar esta clase ni sus funciones
// "external", porque el motor las busca por su nombre exacto
// (Java_com_project_nepantla_MotorNepantla_...).
@Keep
object MotorNepantla {
    var disponible = false
        private set
    // Si no se pudo cargar, por qué (se muestra en el Laboratorio)
    var errorCarga: String? = null
        private set

    fun iniciar(context: Context) {
        if (disponible) return
        disponible = try {
            System.loadLibrary("nepantla_motor")
            nativeIniciar(context.applicationContext)
            true
        } catch (e: Throwable) {
            Log.w("NepantlaMotor", "Motor nativo no disponible", e)
            errorCarga = "${e.javaClass.simpleName}: ${e.message}"
            false
        }
    }

    data class InfoMotor(
        val codec: String,
        val frecuencia: Int,
        val bits: Int,
        val canales: Int,
        val duracionMs: Long,
        val error: String? = null
    )

    // Reproduce una canción con el motor Nepantla (Symphonia + AAudio)
    fun reproducir(context: Context, cancion: Cancion): InfoMotor {
        if (!disponible) return InfoMotor("", 0, 0, 0, 0, "El motor no está incluido en esta compilación")
        return try {
            val descriptor = context.contentResolver.openFileDescriptor(cancion.uri, "r")
                ?: return InfoMotor("", 0, 0, 0, 0, "No se pudo abrir el archivo")
            val extension = context.contentResolver.getType(cancion.uri)?.substringAfter('/') ?: ""
            // detachFd: el motor se queda con el archivo y lo cierra al terminar
            val json = JSONObject(nativeReproducir(descriptor.detachFd(), extensionDe(extension)))
            if (json.has("error")) {
                InfoMotor("", 0, 0, 0, 0, json.getString("error"))
            } else {
                InfoMotor(
                    codec = json.getString("codec"),
                    frecuencia = json.getInt("frecuencia"),
                    bits = json.getInt("bits"),
                    canales = json.getInt("canales"),
                    duracionMs = json.getLong("duracionMs")
                )
            }
        } catch (e: Throwable) {
            InfoMotor("", 0, 0, 0, 0, e.message ?: "Error desconocido")
        }
    }

    private fun extensionDe(mime: String) = when (mime) {
        "flac", "x-flac" -> "flac"
        "mpeg" -> "mp3"
        "mp4", "x-m4a", "aac" -> "m4a"
        "wav", "x-wav" -> "wav"
        "ogg" -> "ogg"
        else -> mime
    }

    fun pausar(pausa: Boolean) { if (disponible) nativePausar(pausa) }
    fun detener() { if (disponible) nativeDetener() }
    fun posicionMs(): Long = if (disponible) nativePosicionMs() else 0
    fun duracionMs(): Long = if (disponible) nativeDuracionMs() else 0
    fun terminado(): Boolean = !disponible || nativeTerminado()

    @Keep private external fun nativeIniciar(contexto: Context)
    @Keep private external fun nativeReproducir(fd: Int, extension: String): String
    @Keep private external fun nativePausar(pausa: Boolean)
    @Keep private external fun nativeDetener()
    @Keep private external fun nativePosicionMs(): Long
    @Keep private external fun nativeDuracionMs(): Long
    @Keep private external fun nativeTerminado(): Boolean
}
