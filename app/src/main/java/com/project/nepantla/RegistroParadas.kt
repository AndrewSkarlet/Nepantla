package com.project.nepantla

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- Por qué se detuvo la música ----------
//
// Que se detenga sola pasa de vez en cuando, y casi nunca con una grabación puesta. Aquí queda siempre la hora y el motivo de
// las últimas veces, sin canciones, y sale en «Exportar reporte». Se guarda en un archivo: la app pudo cerrarse después.
object RegistroParadas {
    private const val ARCHIVO = "paradas.txt"
    private const val MAXIMO = 40
    private val hilo = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "nepantla-paradas") }

    fun anotar(context: Context, motivo: String, pantallaApagada: Boolean) {
        val app = context.applicationContext
        val linea = lineaDeParada(System.currentTimeMillis(), motivo, pantallaApagada)
        runCatching {
            hilo.execute { runCatching { File(app.filesDir, ARCHIVO).let { it.writeText(conParada(lineas(it), linea, MAXIMO).joinToString("\n")) } } }
        }
    }

    // Fuera del hilo principal
    fun leer(context: Context): List<String> = runCatching { lineas(File(context.applicationContext.filesDir, ARCHIVO)) }.getOrDefault(emptyList())

    private fun lineas(f: File): List<String> = if (f.exists()) f.readLines().filter { it.isNotBlank() } else emptyList()
}

internal fun lineaDeParada(ms: Long, motivo: String, pantallaApagada: Boolean): String =
    "${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))} · pantalla ${if (pantallaApagada) "apagada" else "encendida"} · ${motivo.replace('\n', ' ')}"

// Las últimas `maximo`, la más nueva al final
internal fun conParada(antes: List<String>, nueva: String, maximo: Int): List<String> = (antes + nueva).takeLast(maximo)
