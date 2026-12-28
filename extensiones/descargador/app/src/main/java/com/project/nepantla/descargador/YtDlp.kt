package com.project.nepantla.descargador

import android.content.Context
import androidx.annotation.Keep
import com.chaquo.python.Kwarg
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import org.json.JSONObject
import java.io.File

/** Lo que se encontró en un enlace. El título y el artista se pueden corregir antes de bajar. */
data class Hallazgo(
    val url: String, val titulo: String, val artista: String, val album: String, val segundos: Int?,
    val portada: String, val formato: String, val fuente: String, val conVideo: Boolean,
)

/** Lo que no salió bien, dicho para quien usa la app. */
class Fallo(mensaje: String) : Exception(mensaje)

/**
 * El único sitio que habla con Python (carpeta `src/main/python/descargador`). Se intercambian textos y JSON, nada más.
 * Todo tarda: se llama fuera del hilo de la pantalla.
 */
class YtDlp private constructor(contexto: Context) {
    private val carpeta = File(contexto.filesDir, "yt-dlp").path
    private val python = Python.getInstance()

    /** La versión de yt-dlp en uso. Prepararla va primero: decide cuál se carga. */
    val version: String = python.getModule("descargador.actualizar").callAttr("preparar", carpeta).toString()

    private val descarga: PyObject = python.getModule("descargador.descarga")

    // El programa que se instaló junto con la app: ver quickjs.sh
    private val js: String? = File(contexto.applicationInfo.nativeLibraryDir, "libqjs.so").takeIf { it.exists() }?.path

    /** null si no se puede ejecutar: YouTube fallaría, y otros sitios no. */
    val quickjs: String? = js?.let { descarga.callAttr("quickjs", it)?.toString() }

    /** Python avisa por aquí cómo va, y pregunta si tiene que parar. */
    @Keep
    interface Oyente {
        fun cancelada(): Boolean
        fun avance(que: String, van: Double, total: Double)
    }

    fun mirar(texto: String): Hallazgo {
        val j = leer(descarga.callAttr("mirar", texto, js))
        return Hallazgo(
            url = j.getString("url"), titulo = j.texto("titulo"), artista = j.texto("artista"), album = j.texto("album"),
            segundos = j.optInt("segundos").takeIf { it > 0 }, portada = j.texto("portada"), formato = j.texto("formato"),
            fuente = j.texto("fuente").takeIf { it != "Generic" }.orEmpty(), conVideo = j.getBoolean("con_video"),
        )
    }

    /** El audio, su video si se pidió y se pudo, y un aviso si algo faltó. null si se canceló. */
    fun bajar(h: Hallazgo, conVideo: Boolean, destino: File, oyente: Oyente): Pair<List<File>, String?>? {
        val j = leer(
            descarga.callAttr(
                "bajar", h.url, destino.path, h.titulo, h.artista,
                Kwarg("album", h.album), Kwarg("portada", h.portada), Kwarg("con_video", conVideo), Kwarg("js", js), Kwarg("oyente", oyente),
            )
        )
        if (j.optBoolean("cancelada")) return null
        val archivos = j.getJSONArray("archivos")
        return List(archivos.length()) { File(archivos.getString(it)) } to j.texto("aviso").ifEmpty { null }
    }

    /** La versión nueva si la había, o null. Se usa al volver a abrir la app. */
    fun actualizar(): String? {
        val j = leer(python.getModule("descargador.actualizar").callAttr("buscar", carpeta, version))
        return if (j.getBoolean("nueva")) j.getString("version") else null
    }

    private fun leer(respuesta: PyObject): JSONObject {
        val j = JSONObject(respuesta.toString())
        if (j.has("error")) throw Fallo(j.getString("error"))
        return j
    }

    private fun JSONObject.texto(clave: String) = if (isNull(clave)) "" else getString(clave)

    companion object {
        @Volatile private var unico: YtDlp? = null

        /** La primera vez tarda unos segundos. */
        fun de(contexto: Context): YtDlp = unico ?: synchronized(this) { unico ?: YtDlp(contexto.applicationContext).also { unico = it } }
    }
}
