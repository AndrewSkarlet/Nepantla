package com.project.nepantla

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Si la app se cierra por un error, guarda la causa completa en un archivo.
// En Ajustes > "Último error" se puede ver y copiar para mandarlo.
object RegistroErrores {
    private const val ARCHIVO = "ultimo_error.txt"
    // El último que cerró la app, aparte: antes lo tapaba el primer aviso de después («no pudo abrir…»)
    private const val CIERRE = "ultimo_cierre.txt"
    private var instalado = false

    // Lo llaman la pantalla y el servicio: la música puede sonar sin que se haya abierto la pantalla
    @Synchronized
    fun instalar(context: Context) {
        if (instalado) return
        instalado = true
        val app = context.applicationContext
        val anterior = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { hilo, error ->
            try {
                val fecha = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val texto =
                    "Nepantla · $fecha\n" +
                        "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n" +
                        "Hilo: ${hilo.name}\n\n" +
                        error.stackTraceToString()
                File(app.filesDir, CIERRE).writeText(texto)
                File(app.filesDir, ARCHIVO).writeText(texto)
            } catch (_: Exception) {
            }
            anterior?.uncaughtException(hilo, error)
        }
    }

    // Anota un error que NO cerró la app (p. ej. el motor no pudo abrir un archivo)
    fun anotar(context: Context, texto: String) {
        try {
            val fecha = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            File(context.applicationContext.filesDir, ARCHIVO).writeText(
                "Nepantla · $fecha\n" +
                    "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n\n" +
                    texto
            )
        } catch (_: Exception) {
        }
    }

    fun leer(context: Context): String? =
        File(context.filesDir, ARCHIVO).takeIf { it.exists() }?.readText()

    fun leerCierre(context: Context): String? =
        File(context.filesDir, CIERRE).takeIf { it.exists() }?.readText()

    fun borrar(context: Context) {
        File(context.filesDir, CIERRE).delete()
        File(context.filesDir, ARCHIVO).delete()
    }
}
