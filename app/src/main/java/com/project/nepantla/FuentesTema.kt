package com.project.nepantla

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.util.Log
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// ---------- Las fuentes de los temas, en el teléfono ----------

object FuentesTema {
    private const val TAG = "NepantlaFuentes"
    private const val SIN_USAR_MS = 86_400_000L
    private var carpeta: File? = null
    private val listas = ConcurrentHashMap<String, FontFamily>()

    fun carpeta(c: Context) = File(c.filesDir, "temas_fuentes")
    fun iniciar(c: Context) { carpeta = carpeta(c) }

    fun archivo(huella: String?): File? = huella?.takeIf(::esHuella)?.let { h -> carpeta?.let { File(it, "$h.ttf") } }?.takeIf { it.isFile }

    // null = no la tiene, o Android no la entiende
    fun familia(huella: String?): FontFamily? {
        listas[huella ?: return null]?.let { return it }
        val f = archivo(huella) ?: return null
        return if (abre(f)) FontFamily(Font(f)).also { listas[huella] = it } else null
    }

    private fun abre(f: File) = runCatching { Typeface.Builder(f).build() != null }.getOrDefault(false)

    // Ya revisada y armada de nuevo. Devuelve su huella; null = Android no la entiende o no se pudo guardar
    fun guardar(datos: ByteArray): String? {
        val dir = carpeta ?: return null
        val huella = huellaDe(datos)
        val f = File(dir, "$huella.ttf")
        if (f.isFile) { f.setLastModified(System.currentTimeMillis()); return huella }
        val nueva = File(dir, "$huella.tmp")
        return try {
            dir.mkdirs()
            nueva.writeBytes(datos)
            if (abre(nueva) && nueva.renameTo(f)) huella else null
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo guardar la fuente", e)
            null
        } finally { nueva.delete() }
    }

    // La que se eligió para un tema: su huella, o por qué no
    suspend fun elegir(c: Context, uri: Uri): Pair<String?, String> = withContext(Dispatchers.IO) {
        try {
            val b = c.contentResolver.openInputStream(uri)!!.use { leerHasta(it, MAXIMO_FUENTE + 1) }
                ?: return@withContext null to "Esa fuente pesa demasiado: el tope es de ${MAXIMO_FUENTE / 1_000_000} MB"
            when (val l = revisarFuente(b)) {
                is LecturaFuente.Mal -> null to l.porQue
                is LecturaFuente.Bien -> guardar(l.datos).let { it to if (it == null) "Android no pudo abrir esa fuente" else "" }
            }
        } catch (e: Exception) { null to "No se pudo leer ese archivo" }
    }

    // Las que ya no usa ningún tema. Las de hoy se dejan: puede ser la de uno que se está editando
    fun limpiar(enUso: Set<String>) {
        val limite = System.currentTimeMillis() - SIN_USAR_MS
        carpeta?.listFiles().orEmpty().forEach { if (it.nameWithoutExtension !in enUso && it.lastModified() < limite) it.delete() }
    }
}
