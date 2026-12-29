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

// Cuál se busca primero, si la de la carpeta o la que trae la canción. La otra solo se lee si falta esa
fun <T : Any> primeraPortada(carpetaPrimero: Boolean, deCarpeta: () -> T?, delArchivo: () -> T?): T? =
    if (carpetaPrimero) deCarpeta() ?: delArchivo() else delArchivo() ?: deCarpeta()

// ----- Un disco en un solo archivo -----
//
// La ISO de un SACD nunca trae portada, y la imagen que la acompaña casi nunca se llama «cover»: «Artista - Álbum.jpg», o dentro de
// una carpeta de escaneos. Como todo lo que hay ahí es de ese disco, se puede buscar con menos cuidado que entre canciones sueltas.

private val CARPETAS_DE_IMAGENES = setOf("scans", "scan", "artwork", "art", "covers", "cover", "booklet", "images", "portada", "portadas", "caratula", "carátula", "imagenes", "imágenes")
private val DE_FRENTE = Regex("""cover|front|portada|car[aá]tula|frente""", RegexOption.IGNORE_CASE)
private val DE_OTRO_LADO = Regex("""back|rear|inside|inlay|tray|booklet|obi|trasera|contraportada|interior|reverso""", RegexOption.IGNORE_CASE)

fun esDiscoEnUnArchivo(archivo: String?, nombres: Collection<String>): Boolean =
    archivo != null && extensionDeNombre(archivo) == "iso" || nombres.any { extensionDeNombre(it) == "cue" }

// `archivo`: el nombre del disco. null = se está mirando una carpeta de escaneos
fun elegirPortadaDeDisco(nombres: List<String>, archivo: String?): String? {
    val imagenes = nombres.filter { !it.startsWith(".") && extensionDeNombre(it) in EXTENSIONES_PORTADA }
    fun base(n: String) = n.substringBeforeLast('.').lowercase()
    if (archivo != null) imagenes.firstOrNull { base(it) == base(archivo) }?.let { return it }
    elegirPortadaDeCarpeta(nombres)?.let { return it }
    // Con varios discos en la misma carpeta no se sabe de cuál es: mejor ninguna que la de otro
    if (archivo != null && nombres.count { extensionDeNombre(it) == extensionDeNombre(archivo) } > 1) return null
    return imagenes.sorted().firstOrNull { DE_FRENTE.containsMatchIn(it) && !DE_OTRO_LADO.containsMatchIn(it) } ?: imagenes.singleOrNull()
}

// La imagen, y en qué carpeta de imágenes está (null = junto al disco). `dentroDe`: lo que hay en una de esas carpetas
fun buscarPortada(nombres: List<String>, archivo: String?, dentroDe: (String) -> List<String>): Pair<String?, String>? {
    if (!esDiscoEnUnArchivo(archivo, nombres)) return elegirPortadaDeCarpeta(nombres)?.let { null to it }
    elegirPortadaDeDisco(nombres, archivo)?.let { return null to it }
    if (archivo != null && nombres.count { extensionDeNombre(it) == extensionDeNombre(archivo) } > 1) return null
    return nombres.filter { it.lowercase() in CARPETAS_DE_IMAGENES }.sorted().firstNotNullOfOrNull { c -> elegirPortadaDeDisco(dentroDe(c), null)?.let { c to it } }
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
            DocumentsContract.isDocumentUri(context, uri) && esDeArbol(uri) -> DocumentsContract.getDocumentId(uri).let { deArbol(context, uri, carpetaPadre(it), it.substringAfter(':').substringAfterLast('/')) }
            !UrisCanciones.esPropia(id) -> deMediaStore(context, uri)
            else -> null
        }
    }.getOrNull()

    // El cover.mp4 de la carpeta de la canción (VideoPortada.kt), con el mismo alcance
    fun video(context: Context, id: Long, uri: Uri): Uri? = buscarVideo(context, id, uri, listOf(NOMBRE_VIDEO_PORTADA), ::esVideoDePortada)

    // El que se llama como la canción (VideoCancion.kt)
    fun videoDeCancion(context: Context, id: Long, uri: Uri): Uri? = runCatching {
        val nombre = when {
            uri.scheme == "file" -> uri.lastPathSegment
            DocumentsContract.isDocumentUri(context, uri) -> DocumentsContract.getDocumentId(uri).substringAfter(':').substringAfterLast('/')
            else -> nombreDeMediaStore(context, uri)
        } ?: return@runCatching null
        // Una canción que es un .mp4 no se busca a sí misma
        val posibles = EXTENSIONES_VIDEO.map { "${nombre.substringBeforeLast('.')}.$it" }.filter { esVideoDeCancion(it, nombre) }
        buscarVideo(context, id, uri, posibles) { esVideoDeCancion(it, nombre) }
    }.getOrNull()

    // `nombres` y `es` dicen lo mismo: uno para preguntarle a Android, y el otro para lo que se lista
    private fun buscarVideo(context: Context, id: Long, uri: Uri, nombres: List<String>, es: (String) -> Boolean): Uri? = runCatching {
        fun deCarpeta(arbol: Uri, carpeta: String): Uri? = hijos(context, arbol, carpeta).entries.firstOrNull { es(it.key) }
            ?.let { DocumentsContract.buildDocumentUriUsingTree(arbol, it.value) }
        when {
            uri.scheme == "file" -> uri.path?.let { File(it).parentFile }?.listFiles()?.firstOrNull { es(it.name) }?.let(Uri::fromFile)
            DocumentsContract.isDocumentUri(context, uri) && esDeArbol(uri) -> deCarpeta(uri, carpetaPadre(DocumentsContract.getDocumentId(uri)))
            !UrisCanciones.esPropia(id) -> carpetaDeMediaStore(context, uri)?.let { (arbol, carpeta) -> deCarpeta(arbol, carpeta) } ?: videoDeMediaStore(context, uri, nombres, es)
            else -> null
        }
    }.getOrNull()

    // Fuera de las carpetas elegidas: lo que Android indexó junto a la canción (desde Android 13, con su permiso)
    private fun videoDeMediaStore(context: Context, uri: Uri, nombres: List<String>, es: (String) -> Boolean): Uri? {
        if (android.os.Build.VERSION.SDK_INT < 29) {
            @Suppress("DEPRECATION")
            val ruta = context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return null
            return File(ruta).parentFile?.listFiles()?.firstOrNull { es(it.name) }?.let(Uri::fromFile)
        }
        val (volumen, ruta) = lugarDe(context, uri) ?: return null
        val videos = MediaStore.Video.Media.getContentUri(volumen ?: MediaStore.VOLUME_EXTERNAL)
        return context.contentResolver.query(
            videos, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} COLLATE NOCASE IN (${nombres.joinToString { "?" }})",
            arrayOf(ruta ?: "", *nombres.toTypedArray()), null
        )?.use { if (it.moveToFirst()) android.content.ContentUris.withAppendedId(videos, it.getLong(0)) else null }
    }

    private fun esDeArbol(uri: Uri) = uri.pathSegments.firstOrNull() == "tree"

    private fun deArchivo(uri: Uri): ByteArray? {
        val cancion = File(uri.path ?: return null)
        val dir = cancion.parentFile ?: return null
        val (dentro, nombre) = buscarPortada(dir.list()?.toList().orEmpty(), cancion.name) { File(dir, it).list()?.toList().orEmpty() } ?: return null
        val f = File(if (dentro == null) dir else File(dir, dentro), nombre)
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

    private fun deArbol(context: Context, uriArbol: Uri, carpeta: String, archivo: String?): ByteArray? {
        val encontrados = hijos(context, uriArbol, carpeta)
        val imagenes = HashMap<String, Map<String, String>>()
        val (dentro, nombre) = buscarPortada(encontrados.keys.toList(), archivo) { c ->
            hijos(context, uriArbol, encontrados.getValue(c)).also { imagenes[c] = it }.keys.toList()
        } ?: return null
        val doc = DocumentsContract.buildDocumentUriUsingTree(uriArbol, (if (dentro == null) encontrados else imagenes.getValue(dentro)).getValue(nombre))
        return context.contentResolver.openInputStream(doc)?.use { e ->
            val b = e.readBytes()
            b.takeIf { it.isNotEmpty() && it.size <= MAX_BYTES }
        }
    }

    // Canción de MediaStore: su carpeta, si cae dentro de una carpeta elegida en Ajustes
    private fun deMediaStore(context: Context, uri: Uri): ByteArray? =
        carpetaDeMediaStore(context, uri)?.let { (arbol, carpeta) -> deArbol(context, arbol, carpeta, nombreDeMediaStore(context, uri)) }
            // Lo que escribió esta misma app se ve por su ruta (lo recibido de otro teléfono)
            ?: rutaDeMediaStore(context, uri)?.let { deArchivo(Uri.fromFile(File(it))) }

    private fun nombreDeMediaStore(context: Context, uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }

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
