package com.project.nepantla

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// ---------- Biblioteca propia (0.12.0, bloque 5b) ----------
//
// MediaStore no indexa APE, WavPack ni DSD (y a veces tampoco Opus o Matroska): con solo
// MediaStore esos archivos nunca aparecerían aunque Core los decodifique. La app recorre
// además las carpetas de música:
//  · las que el usuario elige con el selector de Android (SAF, permiso persistente);
//  · las predeterminadas (Música y Descargas), si Android deja leerlas directamente
//    (Android 12 o anterior; en Android 13+ solo se ven ahí los archivos que Android
//    ya considera audio: para APE/WavPack/DSD hay que elegir la carpeta).
// Solo se agregan archivos con extensiones que Core lee y que MediaStore no tiene
// (mismo nombre y tamaño = el mismo archivo: se queda el de MediaStore). Los metadatos y
// portadas los lee Core (Vorbis comments, APEv2, ID3 de DSF/DFF) y se guardan en caché.
// Nunca se escribe en los archivos del usuario.

// Id estable y negativo para un archivo fuera de MediaStore (los de MediaStore son
// positivos): FNV-1a de 64 bits de su URI. Estable entre ejecuciones (favoritos, cola).
fun idArchivoPropio(clave: String): Long {
    var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
    for (b in clave.toByteArray(Charsets.UTF_8)) {
        h = h xor (b.toLong() and 0xff)
        h *= 0x100000001b3L
    }
    // Siempre negativo y distinto de 0 y de Long.MIN_VALUE
    return -((h and Long.MAX_VALUE) % (Long.MAX_VALUE - 1)) - 1
}

// Mismo archivo en MediaStore y en el escaneo: nombre (sin mayúsculas) y tamaño
fun claveArchivo(nombre: String, tamano: Long): String = "${nombre.lowercase()}|$tamano"

fun extensionDeNombre(nombre: String): String = nombre.substringAfterLast('.', "").lowercase()

// Un archivo encontrado en una carpeta (`uri` en texto: content://… o file://…)
// `arbol`: la carpeta elegida en la que está; `documento`: su id en ella («primary:Music/a.ape»)
data class ArchivoEncontrado(
    val uri: String, val nombre: String, val tamano: Long, val modificadoMs: Long, val arbol: String = "", val documento: String? = null
)

// Cuáles se agregan: extensión que Core lee y que MediaStore no tenga ya
fun archivosNuevos(encontrados: List<ArchivoEncontrado>, soportadas: Set<String>, enMediaStore: Set<String>): List<ArchivoEncontrado> =
    encontrados.filter { extensionDeNombre(it.nombre) in soportadas && claveArchivo(it.nombre, it.tamano) !in enMediaStore }
        .distinctBy { claveArchivo(it.nombre, it.tamano) } // la misma carpeta elegida dos veces

// Lo que se sabe de la canción a partir de lo que leyó Core (sin etiquetas: el nombre del archivo)
data class DatosPropios(
    val id: Long, val titulo: String, val artista: String, val album: String, val fechaAgregada: Long,
    val duracionMs: Long, val pista: Int, val artistaAlbum: String?
)

fun datosPropios(a: ArchivoEncontrado, meta: JSONObject?): DatosPropios {
    fun texto(k: String) = meta?.takeIf { !it.isNull(k) }?.optString(k)?.takeIf { it.isNotBlank() }
    return DatosPropios(
        id = idArchivoPropio(a.uri),
        titulo = texto("titulo") ?: a.nombre.substringBeforeLast('.'),
        artista = texto("artista") ?: "Artista desconocido",
        album = texto("album") ?: "Álbum desconocido",
        fechaAgregada = a.modificadoMs / 1000,
        duracionMs = meta?.takeIf { !it.isNull("duracion_ms") }?.optLong("duracion_ms") ?: 0L,
        pista = meta?.takeIf { !it.isNull("pista") }?.optInt("pista") ?: 0,
        artistaAlbum = texto("artista_album")
    )
}

fun cancionPropia(a: ArchivoEncontrado, meta: JSONObject?): Cancion = datosPropios(a, meta).let { d ->
    Cancion(
        id = d.id, titulo = d.titulo, artista = d.artista, album = d.album, fechaAgregada = d.fechaAgregada,
        uri = Uri.parse(a.uri), duracionMs = d.duracionMs, pista = d.pista, albumId = 0L, artistaAlbum = d.artistaAlbum
    )
}

// El URI de una canción por su id: los de MediaStore se arman; los propios, del registro
object UrisCanciones {
    private val propios = ConcurrentHashMap<Long, Uri>()

    fun registrar(id: Long, uri: Uri) { propios[id] = uri }

    fun de(id: Long): Uri =
        if (id < 0) propios[id] ?: Uri.EMPTY
        else ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)

    fun esPropia(id: Long) = id < 0
    fun conoce(id: Long) = propios.containsKey(id)
}

// Carpetas elegidas por el usuario (árboles de SAF con permiso persistente)
object CarpetasMusica {
    private const val PREFS = "nepantla_carpetas"
    private const val CLAVE = "arboles"

    fun lista(context: Context): List<Uri> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(CLAVE, emptySet()).orEmpty()
            .map(Uri::parse).sortedBy { it.toString() }

    fun agregar(context: Context, arbol: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(arbol, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        guardar(context, lista(context).map { it.toString() }.toSet() + arbol.toString())
    }

    fun quitar(context: Context, arbol: Uri) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(arbol, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        guardar(context, lista(context).map { it.toString() }.toSet() - arbol.toString())
    }

    // «Solo estas carpetas» (bloque 6): la biblioteca no incluye nada de fuera de ellas
    fun soloEstas(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("solo_estas", false)

    fun fijarSoloEstas(context: Context, valor: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("solo_estas", valor).apply()

    // No mostrar lo que hay en las carpetas donde el teléfono guarda sus grabaciones
    fun omitirGrabaciones(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("omitir_grabaciones", true)

    fun fijarOmitirGrabaciones(context: Context, valor: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("omitir_grabaciones", valor).apply()

    fun idsDeArboles(context: Context): List<String> =
        lista(context).mapNotNull { runCatching { DocumentsContract.getTreeDocumentId(it) }.getOrNull() }

    private fun guardar(context: Context, s: Set<String>) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(CLAVE, s).apply()

    // «Música» para «primary:Music», «Tarjeta SD › Música» para otros volúmenes
    fun nombre(arbol: Uri): String = nombreCarpeta(runCatching { DocumentsContract.getTreeDocumentId(arbol) }.getOrNull())
}

// ¿Un archivo de MediaStore (volumen y ruta relativa) está dentro del árbol de SAF `idArbol`
// («primary:Music/Hi-Res»)? El volumen principal es «external_primary» en MediaStore y
// «primary» en SAF; las tarjetas usan su id en minúsculas («1234-abcd») en MediaStore.
fun dentroDeArbol(volumen: String?, rutaRelativa: String?, idArbol: String): Boolean {
    val volArbol = idArbol.substringBefore(':')
    val rutaArbol = idArbol.substringAfter(':', "").trim('/')
    val v = volumen?.lowercase()
    val vol = when (v) {
        null, "external", "external_primary" -> "primary"
        else -> v
    }
    if (!vol.equals(volArbol, ignoreCase = true)) return false
    if (rutaArbol.isEmpty()) return true
    val ruta = (rutaRelativa ?: "").trim('/') + "/"
    return ruta.startsWith("$rutaArbol/", ignoreCase = true)
}

fun nombreCarpeta(idDocumento: String?): String {
    if (idDocumento == null) return "Carpeta"
    val volumen = idDocumento.substringBefore(':')
    val ruta = idDocumento.substringAfter(':', "").trimEnd('/')
    val base = if (volumen == "primary") "Memoria interna" else "Tarjeta SD"
    return if (ruta.isEmpty()) base else "$base › ${ruta.replace("/", " › ")}"
}

// Los archivos cuyos metadatos se guardaron sin duración: se borran para que Core los vuelva a leer
internal const val OLVIDAR_SIN_DURACION =
    "DELETE FROM archivos WHERE meta IS NULL OR meta LIKE '%\"duracion_ms\":null%' OR meta LIKE '%\"duracion_ms\":0,%' OR meta LIKE '%\"duracion_ms\":0}%'"

object EscaneoPropio {
    private const val MAX_ARCHIVOS = 50_000
    private const val MAX_PROFUNDIDAD = 16

    @Volatile var ultimoResumen: String = "Sin escanear"

    // `incompletos`: los árboles que no se pudieron leer enteros (tarjeta fuera, permiso retirado): que falte un
    // archivo ahí no quiere decir que se borrara
    class Recorrido(val archivos: List<ArchivoEncontrado>, val incompletos: Set<String>)

    // Solo lista los archivos: no abre ninguno. Bloqueante (E/S)
    fun recorrer(context: Context, predeterminadas: Boolean): Recorrido {
        val encontrados = mutableListOf<ArchivoEncontrado>()
        val incompletos = HashSet<String>()
        CarpetasMusica.lista(context).forEach { arbol ->
            val id = runCatching { DocumentsContract.getTreeDocumentId(arbol) }.getOrNull() ?: return@forEach
            val antes = encontrados.size
            val entero = runCatching { recorrerArbol(context, arbol, id, encontrados) }.getOrDefault(false)
            // Un árbol vacío puede ser una tarjeta que ya no está
            if (!entero || encontrados.size == antes) incompletos += id
        }
        // Con «Solo estas carpetas», las predeterminadas no cuentan
        if (predeterminadas) carpetasPredeterminadas().forEach { runCatching { recorrerArchivos(it, 0, encontrados) }.onFailure { incompletos += ARBOL_PREDETERMINADO } }
        if (encontrados.size >= MAX_ARCHIVOS) { incompletos += CarpetasMusica.idsDeArboles(context); incompletos += ARBOL_PREDETERMINADO }
        return Recorrido(encontrados, incompletos)
    }

    private fun carpetasPredeterminadas(): List<File> = listOf(Environment.DIRECTORY_MUSIC, Environment.DIRECTORY_DOWNLOADS)
        .mapNotNull { runCatching { Environment.getExternalStoragePublicDirectory(it) }.getOrNull() }
        .filter { it.canRead() }

    private fun recorrerArchivos(dir: File, profundidad: Int, salida: MutableList<ArchivoEncontrado>) {
        if (profundidad > MAX_PROFUNDIDAD || salida.size >= MAX_ARCHIVOS) return
        for (f in dir.listFiles().orEmpty()) {
            if (f.name.startsWith(".")) continue
            if (f.isDirectory) recorrerArchivos(f, profundidad + 1, salida)
            else if (f.canRead()) salida += ArchivoEncontrado(Uri.fromFile(f).toString(), f.name, f.length(), f.lastModified(), ARBOL_PREDETERMINADO)
        }
    }

    // false = alguna carpeta no se pudo leer
    private fun recorrerArbol(context: Context, arbol: Uri, raiz: String, salida: MutableList<ArchivoEncontrado>): Boolean {
        var entero = true
        val pendientes = ArrayDeque(listOf(raiz to 0))
        val columnas = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        while (pendientes.isNotEmpty() && salida.size < MAX_ARCHIVOS) {
            val (doc, profundidad) = pendientes.removeFirst()
            val hijos = DocumentsContract.buildChildDocumentsUriUsingTree(arbol, doc)
            val cursor = runCatching { context.contentResolver.query(hijos, columnas, null, null, null) }.getOrNull()
            if (cursor == null) entero = false
            cursor?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val nombre = c.getString(1) ?: continue
                    if (nombre.startsWith(".")) continue
                    if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (profundidad < MAX_PROFUNDIDAD) pendientes.addLast(id to profundidad + 1)
                    } else {
                        salida += ArchivoEncontrado(
                            DocumentsContract.buildDocumentUriUsingTree(arbol, id).toString(), nombre,
                            if (c.isNull(3)) -1L else c.getLong(3), if (c.isNull(4)) 0L else c.getLong(4), raiz, id
                        )
                    }
                }
            }
        }
        return entero
    }

    // Cola guardada (0.14.0 #4): la canción propia de un URI guardado, si el archivo sigue ahí y se
    // puede leer (permiso de la carpeta incluido). Metadatos de la caché; si el archivo cambió, los
    // lee Core. null = ya no existe. Bloqueante (IO).
    fun cancionGuardada(context: Context, uri: String): Cancion? {
        val a = archivoDe(context, uri) ?: return null
        return BibliotecaCompartida.fuente(context).propia(a)
            ?: cancionPropia(a, MotorNepantla.metadatos(context, Uri.parse(uri))).also { UrisCanciones.registrar(it.id, it.uri) }
    }

    private fun archivoDe(context: Context, uri: String): ArchivoEncontrado? = runCatching {
        val u = Uri.parse(uri)
        if (u.scheme == "file") {
            val f = File(u.path ?: return null)
            if (f.isFile && f.canRead()) ArchivoEncontrado(uri, f.name, f.length(), f.lastModified()) else null
        } else {
            val columnas = arrayOf(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )
            context.contentResolver.query(u, columnas, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return null
                val nombre = c.getString(0) ?: return null
                ArchivoEncontrado(uri, nombre, if (c.isNull(1)) -1L else c.getLong(1), if (c.isNull(2)) 0L else c.getLong(2))
            }
        }
    }.getOrNull()
}

// Las de MediaStore primero (por título, como siempre); las propias, mezcladas por título
fun unirConPropias(mediaStore: List<Cancion>, propias: List<Cancion>): List<Cancion> =
    if (propias.isEmpty()) mediaStore
    else (mediaStore + propias).sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.titulo })

// Un archivo elegido a mano (Laboratorio › Abrir archivo): canción temporal, con lo que lea Core
fun cancionDeUri(context: Context, uri: Uri): Cancion {
    var nombre = uri.lastPathSegment?.substringAfterLast('/') ?: "Archivo"
    var tamano = -1L
    runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.let { nombre = it }
                if (!c.isNull(1)) tamano = c.getLong(1)
            }
        }
    }
    val a = ArchivoEncontrado(uri.toString(), nombre, tamano, System.currentTimeMillis())
    return cancionPropia(a, MotorNepantla.metadatos(context, uri)).also { UrisCanciones.registrar(it.id, it.uri) }
}
