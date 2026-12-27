package com.project.nepantla.descargador

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

/**
 * Pasa lo bajado a Descargas/Nepantla, donde lo ven Nepantla y las demás apps, y donde sigue si se quita esta.
 *
 * El video queda con el mismo nombre que su canción y a su lado: así sabe Nepantla que es suyo. En Descargas y no en Música porque Android no deja
 * guardar videos ahí.
 */
object Guardar {
    val CARPETA = "${Environment.DIRECTORY_DOWNLOADS}/Nepantla"

    /** Un nombre que valga en cualquier memoria, también en una tarjeta SD. */
    fun nombre(artista: String, titulo: String): String =
        listOf(artista, titulo).filter { it.isNotBlank() }.joinToString(" - ")
            .replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").trim().trimStart('.').take(120).trim().ifEmpty { "Sin título" }

    /** `archivos`: la canción y, si hay, su video. Devuelve el nombre con que quedó la canción. */
    fun todo(contexto: Context, archivos: List<File>, nombre: String): String {
        val cancion = uno(contexto, archivos.first(), nombre)
        // Si ya había una igual, Android le agrega un número: el video se llama como quedó ella
        archivos.drop(1).forEach { uno(contexto, it, cancion.substringBeforeLast('.')) }
        return cancion
    }

    private fun uno(contexto: Context, archivo: File, nombre: String): String {
        val r = contexto.contentResolver
        val datos = ContentValues().apply {
            // Sin decir el tipo: Android lo saca de la extensión, y si no coincidieran le agregaría otra
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$nombre.${archivo.extension}")
            put(MediaStore.MediaColumns.RELATIVE_PATH, CARPETA)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, datos) ?: throw IOException("Android no dejó guardar")
        try {
            (r.openOutputStream(uri) ?: throw IOException("Android no dejó escribir")).use { s -> archivo.inputStream().use { it.copyTo(s) } }
            // Ya está entera: que la vean las demás
            r.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return nombreDe(contexto, uri) ?: "$nombre.${archivo.extension}"
        } catch (e: Exception) {
            r.delete(uri, null, null)
            throw e
        }
    }

    private fun nombreDe(contexto: Context, uri: Uri): String? =
        contexto.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
}
