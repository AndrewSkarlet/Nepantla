package com.project.nepantla

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.project.nepantla.busqueda.Normalizacion
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

// ---------- Listas en .m3u8 y .m3u (Interfaz 1.2.0 #9) ----------
//
// Escribir, leer y unir con la biblioteca son funciones puras (ListasM3uTest). Al final, lo que toca archivos.

private fun Char.esSalto() = this == '\n' || this == '\r'
private fun unaLinea(t: String) = t.map { if (it.esSalto()) ' ' else it }.joinToString("").trim()

// «carpeta»: donde se guarda el archivo; con ella las rutas van relativas. null = no se sabe
fun escribirM3u(canciones: List<Cancion>, carpeta: String?): String = buildString {
    append("#EXTM3U\n")
    for (c in canciones) {
        val segundos = if (c.duracionMs > 0) Math.round(c.duracionMs / 1000.0) else -1
        val nombre = unaLinea(if (c.artista == "Artista desconocido") c.titulo else "${c.artista} - ${c.titulo}")
        append("#EXTINF:").append(segundos).append(',').append(nombre).append('\n')
        // Sin ruta (una carpeta de la nube): su nombre, para reconocerla al importar
        append(rutaDeArchivo(c.ruta)?.let { rutaParaLista(it, carpeta) } ?: nombre).append('\n')
    }
}

// La memoria interna o la tarjeta: «/storage/emulated/0», «/storage/1A2B-3C4D»
private fun volumenDe(ruta: String): String? =
    Regex("""^/storage/(emulated/\d+|[^/]+)""").find(ruta)?.value

// Relativa a la carpeta si están en la misma memoria; si no, la absoluta
fun rutaParaLista(ruta: String, carpeta: String?): String {
    val volumen = volumenDe(ruta)
    if (carpeta == null || volumen == null || volumenDe(carpeta) != volumen) return ruta
    val a = carpeta.trimEnd('/').split('/'); val b = ruta.split('/')
    val comunes = a.zip(b.dropLast(1)).takeWhile { (x, y) -> x == y }.size
    val relativa = "../".repeat(a.size - comunes) + b.drop(comunes).joinToString("/")
    return if (relativa.startsWith("#")) "./$relativa" else relativa // «#» al principio sería un comentario
}

data class LineaM3u(val ruta: String, val artista: String? = null, val titulo: String? = null)

// UTF-8 (con o sin marca); si no lo es, windows-1252, como los .m3u de antes
fun textoDeM3u(bytes: ByteArray): String = try {
    Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) {
    String(bytes, Charset.forName("windows-1252"))
}.removePrefix("\uFEFF")

fun leerM3u(texto: String): List<LineaM3u> {
    val lineas = ArrayList<LineaM3u>()
    var artista: String? = null; var titulo: String? = null
    for (l in texto.split('\n', '\r').map { it.trim() }) when {
        l.isEmpty() -> {}
        l.startsWith("#EXTINF:", ignoreCase = true) -> {
            // Lo que hay tras la primera coma que no va entre comillas (algunos agregan atributos)
            var comillas = false
            val coma = l.indices.firstOrNull { i -> if (l[i] == '"') comillas = !comillas; l[i] == ',' && !comillas }
            val nombre = coma?.let { l.substring(it + 1).trim() }.orEmpty()
            artista = nombre.substringBefore(" - ", "").trim().ifEmpty { null }
            titulo = nombre.substringAfter(" - ").trim().ifEmpty { null }
        }
        l.startsWith("#") -> {}
        else -> { lineas += LineaM3u(l, artista, titulo); artista = null; titulo = null }
    }
    return lineas
}

// «a/./b/../c» → «a/c». También las de Windows y file://
private fun rutaLimpia(ruta: String, carpeta: String?): String {
    var r = ruta
    if (r.startsWith("file://", ignoreCase = true)) r = runCatching { URLDecoder.decode(r.substring(7).replace("+", "%2B"), "UTF-8") }.getOrDefault(r.substring(7))
    r = r.replace('\\', '/')
    if (!r.startsWith("/") && !Regex("^[A-Za-z]:/.*").matches(r) && carpeta != null) r = "$carpeta/$r"
    val partes = ArrayList<String>()
    for (p in r.split('/')) when (p) { "", "." -> {}; ".." -> partes.removeLastOrNull(); else -> partes += p }
    // Otros nombres de la memoria interna
    val junta = "/" + partes.joinToString("/")
    return Regex("^/(sdcard|mnt/sdcard|storage/self/primary)(?=/)").replace(junta, "/storage/emulated/0")
}

class UnionM3u(val ids: List<Long>, val faltan: Int)

// Cada línea con su canción: por la ruta; si no, por el nombre del archivo; si no, por artista y título
fun unirM3u(lineas: List<LineaM3u>, carpeta: String?, canciones: Collection<Cancion>): UnionM3u {
    // Android no distingue mayúsculas en los nombres de archivo
    fun clave(ruta: String) = java.text.Normalizer.normalize(ruta, java.text.Normalizer.Form.NFC).lowercase()
    val conRuta = canciones.mapNotNull { c -> rutaDeArchivo(c.ruta)?.let { clave(it) to c } }
    val porRuta = conRuta.toMap()
    val porArchivo = conRuta.groupBy { it.first.substringAfterLast('/') }
    fun nombre(artista: String, titulo: String) = Normalizacion.normalizar(artista) + "|" + Normalizacion.normalizar(titulo)
    val porNombre = canciones.groupBy { nombre(it.artista, it.titulo) }
    val porTitulo = canciones.groupBy { Normalizacion.normalizar(it.titulo) }

    fun buscar(l: LineaM3u): Cancion? {
        val ruta = clave(rutaLimpia(l.ruta, carpeta))
        porRuta[ruta]?.let { return it }
        // «01 Intro.flac» puede haber muchas: la que comparte más carpetas; con empate, la que se llama igual
        val partes = ruta.split('/').asReversed()
        porArchivo[partes.first()]?.let { candidatas ->
            return candidatas.maxWith(compareBy(
                { (r, _) -> r.split('/').asReversed().zip(partes).takeWhile { (a, b) -> a == b }.size },
                { (_, c) -> if (l.artista != null && l.titulo != null && nombre(c.artista, c.titulo) == nombre(l.artista, l.titulo)) 1 else 0 }
            )).second
        }
        val titulo = l.titulo ?: return null
        // Sin artista, solo si el título no deja dudas
        return if (l.artista != null) porNombre[nombre(l.artista, titulo)]?.first() else porTitulo[Normalizacion.normalizar(titulo)]?.singleOrNull()
    }
    val encontradas = lineas.map { buscar(it) }
    return UnionM3u(encontradas.mapNotNull { it?.id }.distinct(), encontradas.count { it == null })
}

// «Rock»; si ya hay una, «Rock (2)»
fun nombreDeListaLibre(archivo: String, existentes: Set<String>): String {
    // Con «auto:» se confundiría con las automáticas
    val base = archivo.trim().replace(Regex("""\.m3u8?$""", RegexOption.IGNORE_CASE), "").removePrefix(PREFIJO_AUTO).trim().ifEmpty { "Lista importada" }
    return if (base !in existentes) base else generateSequence(2) { it + 1 }.map { "$base ($it)" }.first { it !in existentes }
}

fun archivoDeLista(nombre: String): String = nombre.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim().ifEmpty { "Lista" } + ".m3u8"

fun textoDeImportacion(nombre: String, encontradas: Int, faltan: Int): String = when {
    encontradas == 0 && faltan == 0 -> "Ese archivo no tiene canciones"
    encontradas == 0 -> "No encontré ninguna de sus canciones en tu biblioteca"
    else -> "«$nombre»: " + (if (encontradas == 1) "1 canción" else "$encontradas canciones") +
        (if (faltan == 0) "" else if (faltan == 1) ". No encontré 1" else ". No encontré $faltan")
}

// ---------- Archivos (fuera del hilo principal) ----------

// La carpeta de un archivo elegido con el selector de Android; null si no está en la memoria del teléfono
private fun carpetaDe(context: Context, uri: Uri): String? = runCatching {
    val id = DocumentsContract.getDocumentId(uri)
    val ruta = when {
        id.startsWith("raw:") -> id.removePrefix("raw:")
        uri.authority == "com.android.externalstorage.documents" -> rutaDeArchivo(id)
        // Descargas y medios dan el número del archivo en MediaStore
        else -> id.substringAfter(':').toLongOrNull()?.let { n ->
            context.contentResolver.query(
                MediaStore.Files.getContentUri("external"), arrayOf(MediaStore.MediaColumns.DATA), "${MediaStore.MediaColumns._ID} = ?", arrayOf("$n"), null
            )?.use { if (it.moveToFirst()) it.getString(0) else null }
        }
    }
    ruta?.substringBeforeLast('/')?.takeIf { it.startsWith("/") }
}.getOrNull()

fun exportarLista(context: Context, uri: Uri, canciones: List<Cancion>): Boolean = runCatching {
    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(escribirM3u(canciones, carpetaDe(context, uri)).toByteArray()) }
}.isSuccess

// El nombre del archivo y lo que se encontró; null = no se pudo leer
fun importarLista(context: Context, uri: Uri, canciones: Collection<Cancion>): Pair<String, UnionM3u>? = runCatching {
    val nombre = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    // Una lista de verdad no pasa de unos MB: así un archivo elegido por error no llena la memoria
    val bytes = context.contentResolver.openInputStream(uri)!!.use { e ->
        java.io.ByteArrayOutputStream().also { s ->
            val b = ByteArray(65_536)
            while (s.size() < 8_000_000) { val n = e.read(b); if (n < 0) break; s.write(b, 0, n) }
        }.toByteArray()
    }
    (nombre ?: "Lista importada") to unirM3u(leerM3u(textoDeM3u(bytes)), carpetaDe(context, uri), canciones)
}.getOrNull()
