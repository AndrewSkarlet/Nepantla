package com.project.nepantla

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.File

// Bloque 7, punto 8: portada de la carpeta (cover.jpg, folder.jpg…) cuando el archivo no
// trae una incrustada. Solo lee: nunca escribe en las carpetas del usuario.
//
// Se ve lo que la app puede listar: las carpetas elegidas en Ajustes (SAF), las carpetas de
// archivos visibles y, para canciones de MediaStore, la carpeta elegida que las contiene
// (con el permiso de audio, Android no muestra las imágenes por ruta de archivo).

// Nombres habituales, en orden de preferencia (sin distinguir mayúsculas)
val NOMBRES_PORTADA = listOf("cover", "folder", "front", "album", "albumart", "albumartlarge", "thumb")
val EXTENSIONES_PORTADA = listOf("jpg", "jpeg", "png", "webp")

// El archivo de portada de una carpeta, por nombre; null si no hay ninguno conocido
fun elegirPortadaDeCarpeta(nombres: List<String>): String? {
    fun rango(n: String): Int? {
        val base = n.substringBeforeLast('.', "").lowercase()
        val ext = n.substringAfterLast('.', "").lowercase()
        if (ext !in EXTENSIONES_PORTADA) return null
        val i = NOMBRES_PORTADA.indexOf(base)
        return if (i >= 0) i * EXTENSIONES_PORTADA.size + EXTENSIONES_PORTADA.indexOf(ext) else null
    }
    return nombres.filter { !it.startsWith(".") }.mapNotNull { n -> rango(n)?.let { n to it } }.minByOrNull { it.second }?.first
}

// «primary:Música/Álbum/01.ape» → «primary:Música/Álbum»; en la raíz, «primary:»
fun carpetaPadre(idDocumento: String): String {
    val vol = idDocumento.substringBefore(':')
    val ruta = idDocumento.substringAfter(':', "")
    return if ('/' in ruta) "$vol:${ruta.substringBeforeLast('/')}" else "$vol:"
}

object PortadaCarpeta {
    private const val MAX_BYTES = 20L * 1024 * 1024

    // Bytes de la portada de la carpeta de la canción (null si no hay o no se puede ver)
    fun leer(context: Context, id: Long, uri: Uri): ByteArray? = runCatching {
        when {
            uri.scheme == "file" -> deArchivo(uri)
            DocumentsContract.isDocumentUri(context, uri) && esDeArbol(uri) -> deArbol(context, uri, carpetaPadre(DocumentsContract.getDocumentId(uri)))
            !UrisCanciones.esPropia(id) -> deMediaStore(context, uri)
            else -> null
        }
    }.getOrNull()

    // El cover.mp4 de la carpeta de la canción (VideoPortada.kt), con el mismo alcance
    fun video(context: Context, id: Long, uri: Uri): Uri? = runCatching {
        fun deCarpeta(arbol: Uri, carpeta: String): Uri? = hijos(context, arbol, carpeta).entries.firstOrNull { esVideoDePortada(it.key) }
            ?.let { DocumentsContract.buildDocumentUriUsingTree(arbol, it.value) }
        when {
            uri.scheme == "file" -> uri.path?.let { File(it).parentFile }?.listFiles()?.firstOrNull { esVideoDePortada(it.name) }?.let(Uri::fromFile)
            DocumentsContract.isDocumentUri(context, uri) && esDeArbol(uri) -> deCarpeta(uri, carpetaPadre(DocumentsContract.getDocumentId(uri)))
            !UrisCanciones.esPropia(id) -> carpetaDeMediaStore(context, uri)?.let { (arbol, carpeta) -> deCarpeta(arbol, carpeta) } ?: videoDeMediaStore(context, uri)
            else -> null
        }
    }.getOrNull()

    // Fuera de las carpetas elegidas: lo que Android indexó junto a la canción (desde Android 13, con su permiso)
    private fun videoDeMediaStore(context: Context, uri: Uri): Uri? {
        if (android.os.Build.VERSION.SDK_INT < 29) {
            @Suppress("DEPRECATION")
            val ruta = context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return null
            return File(ruta).parentFile?.listFiles()?.firstOrNull { esVideoDePortada(it.name) }?.let(Uri::fromFile)
        }
        val (volumen, ruta) = lugarDe(context, uri) ?: return null
        val videos = MediaStore.Video.Media.getContentUri(volumen ?: MediaStore.VOLUME_EXTERNAL)
        return context.contentResolver.query(
            videos, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ? COLLATE NOCASE", arrayOf(ruta ?: "", NOMBRE_VIDEO_PORTADA), null
        )?.use { if (it.moveToFirst()) android.content.ContentUris.withAppendedId(videos, it.getLong(0)) else null }
    }

    private fun esDeArbol(uri: Uri) = uri.pathSegments.firstOrNull() == "tree"

    private fun deArchivo(uri: Uri): ByteArray? {
        val dir = File(uri.path ?: return null).parentFile ?: return null
        val nombre = elegirPortadaDeCarpeta(dir.list()?.toList().orEmpty()) ?: return null
        val f = File(dir, nombre)
        return if (f.length() in 1..MAX_BYTES) f.readBytes() else null
    }

    // Hijos de `carpeta` (nombre → documento) vistos a través del árbol de `uriArbol` (cualquier URI de ese árbol)
    private fun hijos(context: Context, uriArbol: Uri, carpeta: String): Map<String, String> {
        val hijos = DocumentsContract.buildChildDocumentsUriUsingTree(uriArbol, carpeta)
        val encontrados = mutableMapOf<String, String>()
        context.contentResolver.query(hijos, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val idHijo = c.getString(0) ?: continue
                c.getString(1)?.let { encontrados[it] = idHijo }
            }
        }
        return encontrados
    }

    private fun deArbol(context: Context, uriArbol: Uri, carpeta: String): ByteArray? {
        val encontrados = hijos(context, uriArbol, carpeta)
        val nombre = elegirPortadaDeCarpeta(encontrados.keys.toList()) ?: return null
        val doc = DocumentsContract.buildDocumentUriUsingTree(uriArbol, encontrados.getValue(nombre))
        return context.contentResolver.openInputStream(doc)?.use { e ->
            val b = e.readBytes()
            b.takeIf { it.isNotEmpty() && it.size <= MAX_BYTES }
        }
    }

    // Canción de MediaStore: su carpeta, si cae dentro de una carpeta elegida en Ajustes
    private fun deMediaStore(context: Context, uri: Uri): ByteArray? =
        carpetaDeMediaStore(context, uri)?.let { (arbol, carpeta) -> deArbol(context, arbol, carpeta) }
            // Lo que escribió esta misma app se ve por su ruta (lo recibido de otro teléfono)
            ?: rutaDeMediaStore(context, uri)?.let { deArchivo(Uri.fromFile(File(it))) }

    private fun rutaDeMediaStore(context: Context, uri: Uri): String? = @Suppress("DEPRECATION")
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }

    // Todo lo que se ve en la carpeta de una canción, por nombre: para enviarla con lo suyo (Nepantla Red #5)
    fun junto(context: Context, id: Long, uri: Uri): Map<String, Uri> = buildMap {
        fun deRuta(ruta: String?) { ruta?.let { File(it).parentFile }?.listFiles()?.forEach { if (it.isFile) put(it.name, Uri.fromFile(it)) } }
        fun deArbol(arbol: Uri, carpeta: String) { hijos(context, arbol, carpeta).forEach { (n, doc) -> put(n, DocumentsContract.buildDocumentUriUsingTree(arbol, doc)) } }
        runCatching {
            when {
                uri.scheme == "file" -> deRuta(uri.path)
                DocumentsContract.isDocumentUri(context, uri) && esDeArbol(uri) -> deArbol(uri, carpetaPadre(DocumentsContract.getDocumentId(uri)))
                !UrisCanciones.esPropia(id) -> {
                    deRuta(rutaDeMediaStore(context, uri))
                    video(context, id, uri)?.let { if (keys.none(::esVideoDePortada)) put(NOMBRE_VIDEO_PORTADA, it) }
                    carpetaDeMediaStore(context, uri)?.let { (arbol, carpeta) -> deArbol(arbol, carpeta) }
                }
            }
        }
    }

    // Volumen y carpeta de una canción de MediaStore
    @androidx.annotation.RequiresApi(29)
    private fun lugarDe(context: Context, uri: Uri): Pair<String?, String?>? = context.contentResolver.query(uri,
        arrayOf(MediaStore.MediaColumns.VOLUME_NAME, MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) to c.getString(1) else null
    }

    private fun carpetaDeMediaStore(context: Context, uri: Uri): Pair<Uri, String>? {
        if (android.os.Build.VERSION.SDK_INT < 29) return null
        val (volumen, ruta) = lugarDe(context, uri) ?: return null
        val arbol = CarpetasMusica.lista(context).firstOrNull { a ->
            runCatching { dentroDeArbol(volumen, ruta, DocumentsContract.getTreeDocumentId(a)) }.getOrDefault(false)
        } ?: return null
        val volArbol = DocumentsContract.getTreeDocumentId(arbol).substringBefore(':')
        return arbol to "$volArbol:${(ruta ?: "").trim('/')}"
    }
}
