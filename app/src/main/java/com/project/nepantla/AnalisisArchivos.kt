package com.project.nepantla

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

// ---------- Análisis de archivos para los filtros avanzados ----------
//
// MediaStore no da el formato real, la frecuencia de muestreo ni si hay portada. Estos filtros
// los leen de los archivos, UNA vez, en segundo plano, y lo guardan en el teléfono. Solo lectura.
// Un archivo cambiado después conserva lo anotado hasta «Volver a analizar».
object AnalisisArchivos {
    private val cache = ConcurrentHashMap<Long, PerfilArchivo>()
    private var cargado = false

    // Cambia cada tanto mientras se analiza: las pantallas vuelven a filtrar
    var version by mutableIntStateOf(0)
        private set
    // (hechos, total) mientras se analiza; null si no hay análisis en curso
    var progreso by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    fun perfiles(): Map<Long, PerfilArchivo> = cache

    private fun archivo(context: Context) = File(context.filesDir, "analisis_biblioteca.tsv")

    @Synchronized
    private fun cargar(context: Context) {
        if (cargado) return
        cargado = true
        runCatching {
            archivo(context).takeIf { it.exists() }?.forEachLine { l ->
                val c = l.split('\t')
                if (c.size >= 4) {
                    val id = c[0].toLongOrNull() ?: return@forEachLine
                    cache[id] = PerfilArchivo(c[1], c[2].toIntOrNull() ?: 0, c[3] == "1")
                }
            }
        }
        version++
    }

    private fun guardar(context: Context) {
        runCatching {
            val tmp = File(context.filesDir, "analisis_biblioteca.tsv.tmp")
            tmp.writeText(cache.entries.joinToString("\n") { (id, p) ->
                "$id\t${p.formato}\t${p.tasaHz}\t${if (p.conPortada) 1 else 0}"
            })
            if (!tmp.renameTo(archivo(context))) { archivo(context).delete(); tmp.renameTo(archivo(context)) }
        }
    }

    fun olvidar(context: Context) {
        cache.clear(); archivo(context).delete(); version++
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun analizar(context: Context, ids: List<Long>) {
        val app = context.applicationContext
        cargar(app)
        val faltan = ids.filter { !cache.containsKey(it) && !UrisCanciones.esPropia(it) }
        if (faltan.isEmpty()) { progreso = null; return }
        progreso = 0 to faltan.size
        try {
            withContext(Dispatchers.IO) {
                faltan.forEachIndexed { i, id ->
                    coroutineContext.ensureActive()
                    val info = infoDeAudio(app, id)
                    val portada = runCatching { Caratulas.cargar(app, id, 96) != null }.getOrDefault(false)
                    if (info != null) cache[id] = PerfilArchivo(info.formato, info.tasaHz ?: 0, portada)
                    if ((i + 1) % 25 == 0) { progreso = (i + 1) to faltan.size; version++ }
                    if ((i + 1) % 150 == 0) guardar(app)
                }
            }
        } finally {
            guardar(app)
            progreso = null
            version++
        }
    }
}
