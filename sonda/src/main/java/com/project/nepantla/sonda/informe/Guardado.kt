package com.project.nepantla.sonda.informe

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.project.nepantla.sonda.Sesion
import com.project.nepantla.sonda.acceso.Acceso
import java.io.File
import java.io.OutputStream
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Un informe guardado: los archivos en la caché (para compartir) y dónde quedó en Descargas. */
class InformeGuardado(
    val json: File,
    val zip: File,
    val carpetaDescargas: String,
    /** Escenarios + corridas del experimento directo cuando se guardó (si cambia, hay que volver a guardar). */
    val escenarios: Int,
)

/**
 * Guarda sonda-<modelo>-<fecha>.json y .zip en Descargas/Nepantla Sonda (MediaStore, sin
 * permisos) y deja una copia en la caché para compartir con FileProvider.
 */
object Guardado {
    const val CARPETA = "Nepantla Sonda"

    fun guardar(contexto: Context): InformeGuardado {
        val generado = OffsetDateTime.now()
        val modelo = Build.MODEL.replace(Regex("[^A-Za-z0-9_-]+"), "_")
        val base = "sonda-$modelo-${generado.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))}"
        val datos = InformeJson.Datos(
            fecha = Sesion.fecha,
            generado = generado,
            nivelUsado = Sesion.nivelUsado,
            detectados = Acceso.detectados,
            nivelCapturas = Sesion.nivelCapturas,
            nivelForzado = Acceso.forzado,
            uidShizuku = Acceso.uidShizuku,
            sistema = Sesion.sistema,
            politica = Sesion.politica,
            capturas = Sesion.capturas,
            escenarios = Sesion.escenarios.toList(),
            nombreZip = "$base.zip",
            directo = Sesion.directo.toList(),
        )
        val textoJson = InformeJson.armar(datos).toString(2)

        val carpeta = File(contexto.cacheDir, "informes").apply { deleteRecursively(); mkdirs() }
        val json = File(carpeta, "$base.json").apply { writeText(textoJson) }
        val zip = File(carpeta, "$base.zip")
        zip.outputStream().use { escribirZip(it, datos, "$base.json", textoJson) }

        copiarADescargas(contexto, json, "application/json")
        copiarADescargas(contexto, zip, "application/zip")
        return InformeGuardado(json, zip, "${Environment.DIRECTORY_DOWNLOADS}/$CARPETA", datos.escenarios.size + datos.directo.size)
    }

    /** ZIP: el mismo JSON, los XML copiados tal cual, las capturas E y el texto del hilo de cada prueba. */
    private fun escribirZip(salida: OutputStream, d: InformeJson.Datos, nombreJson: String, textoJson: String) {
        ZipOutputStream(salida.buffered()).use { z ->
            fun entrada(ruta: String, bytes: ByteArray) {
                z.putNextEntry(ZipEntry(ruta))
                z.write(bytes)
                z.closeEntry()
            }
            entrada(nombreJson, textoJson.toByteArray())
            d.politica?.archivos?.forEach { entrada(it.rutaZip.removePrefix("/"), it.bytes) }
            d.capturas?.forEach { entrada(it.rutaZip, it.texto.toByteArray()) }
            d.escenarios.forEach { e ->
                e.pruebas.forEach { p ->
                    p.textoZip?.let { entrada(InformeJson.rutaHilo(e.id, p.indice), it.toByteArray()) }
                }
            }
            // Experimento directo: dumpsys con el stream abierto y registro del HAL de cada prueba
            d.directo.forEach { c -> c.archivos.forEach { (ruta, texto) -> entrada(ruta, texto.toByteArray()) } }
            // «Observar otra app»: la captura cruda de cada muestra
            d.escenarios.forEach { e ->
                e.observacion?.let { o -> o.muestras.forEach { m -> entrada(o.rutaZip(e.id, m.indice), m.textoZip.toByteArray()) } }
            }
        }
    }

    private fun copiarADescargas(contexto: Context, archivo: File, tipo: String): Uri? {
        val resolver = contexto.contentResolver
        val valores = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, archivo.name)
            put(MediaStore.Downloads.MIME_TYPE, tipo)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$CARPETA")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, valores)
            ?: throw IllegalStateException("MediaStore no creó ${archivo.name}")
        try {
            resolver.openOutputStream(uri)!!.use { out -> archivo.inputStream().use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    /** Abre el selector para compartir el JSON y el ZIP. */
    fun compartir(contexto: Context, g: InformeGuardado) {
        val autoridad = "${contexto.packageName}.archivos"
        val uris = arrayListOf(
            FileProvider.getUriForFile(contexto, autoridad, g.json),
            FileProvider.getUriForFile(contexto, autoridad, g.zip),
        )
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, g.json.nameWithoutExtension)
            clipData = ClipData.newUri(contexto.contentResolver, g.json.name, uris[0]).apply { addItem(ClipData.Item(uris[1])) }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        contexto.startActivity(Intent.createChooser(intent, "Compartir informe de la Sonda"))
    }
}
