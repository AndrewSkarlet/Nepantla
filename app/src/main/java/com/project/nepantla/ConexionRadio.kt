package com.project.nepantla

import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

// ---------- La conexión con una estación (Icecast y Shoutcast) ----------
//
// Sigue redirecciones y listas (.pls, .m3u; las de HLS, en FlujoHls.kt), y separa el audio de los títulos que van entre medias. No sabe del motor ni de
// Android: se prueba en la PC con un servidor de mentira.

// `definitivo`: volver a intentarlo daría lo mismo
class ErrorRadio(val motivo: String, val definitivo: Boolean) : IOException(motivo)

// `extension`: la que entiende el motor; "" = que lo averigüe él. `finita`: es un archivo, no una emisión: al acabar, acabó
class EmisionRadio(val flujo: InputStream, val extension: String, val kbps: Int?, val finita: Boolean) {
    val formato: String? get() = listOfNotNull(
        when (extension) { "mp3" -> "MP3"; "aac" -> "AAC"; "ogg" -> "Ogg"; "flac" -> "FLAC"; else -> null }, kbps?.let { "$it kbps" }
    ).joinToString(" · ").ifEmpty { null }
}

class ConexionRadio(private val esperaMs: Int = 10_000, private val alTitulo: (String?) -> Unit) {
    @Volatile private var http: HttpURLConnection? = null
    @Volatile var cerrada = false
        private set

    fun abrir(enlace: String): EmisionRadio = abrir(enlace, 0)

    // Desde otro hilo (nunca el principal): suelta también una lectura que esté esperando
    fun cerrar() {
        cerrada = true
        runCatching { http?.disconnect() }
    }

    private fun abrir(enlace: String, listas: Int): EmisionRadio = conectar(enlace).let { (c, url) -> responder(c, url, listas) }

    // Ya con respuesta buena, y el enlace al que se llegó
    private fun conectar(enlace: String, rango: LongRange? = null): Pair<HttpURLConnection, String> {
        var url = enlaceDeRadio(enlace) ?: throw ErrorRadio("El enlace no es de una estación", true)
        // A mano: Java no pasa solo de http a https
        repeat(REDIRECCIONES) {
            if (cerrada) throw IOException("cerrada")
            val c = URL(url).openConnection() as HttpURLConnection
            http = c
            c.connectTimeout = esperaMs
            c.readTimeout = esperaMs
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.setRequestProperty("User-Agent", "Nepantla (Android)")
            c.setRequestProperty("Icy-MetaData", "1")
            // Comprimido no se puede ir leyendo
            c.setRequestProperty("Accept-Encoding", "identity")
            if (rango != null) c.setRequestProperty("Range", "bytes=${rango.first}-${rango.last}")
            val codigo = c.responseCode
            if (codigo in 300..399) {
                val a = c.getHeaderField("Location") ?: throw ErrorRadio("La estación no dice a dónde se mudó", true)
                url = runCatching { URL(URL(url), a).toString() }.getOrNull()?.let(::enlaceDeRadio) ?: throw ErrorRadio("La estación manda a un enlace que no sirve", true)
                c.disconnect()
                return@repeat
            }
            if (codigo != 200 && !(codigo == 206 && rango != null)) throw ErrorRadio(
                if (codigo == 404 || codigo == 410) "Ese enlace ya no existe ($codigo)" else "La estación respondió con un error ($codigo)", codigo in 400..499 && codigo != 429
            )
            return c to url
        }
        throw ErrorRadio("El enlace da demasiadas vueltas", true)
    }

    private fun responder(c: HttpURLConnection, url: String, listas: Int): EmisionRadio {
        val tipo = c.contentType.orEmpty().substringBefore(';').trim().lowercase()
        val ruta = runCatching { URL(url).path.lowercase() }.getOrDefault("")
        if (esLista(tipo, ruta)) {
            val texto = leerLista(c.inputStream)
            c.disconnect()
            if (texto.lineSequence().any { it.startsWith("#EXT-X-") }) {
                val hls = FlujoHls(texto, url, ::bajar, { cerrada }, alTitulo)
                return EmisionRadio(hls, hls.extension, hls.kbps, hls.finita)
            }
            val enlaces = enlacesDeLista(texto, url)
            if (enlaces.isEmpty() || listas >= LISTAS) throw ErrorRadio("La lista no trae ninguna estación", true)
            var error: IOException? = null
            for (e in enlaces.take(ENLACES_POR_LISTA)) {
                try { return abrir(e, listas + 1) } catch (x: IOException) { if (cerrada) throw x; error = x }
            }
            throw error ?: ErrorRadio("La lista no trae ninguna estación", true)
        }
        if (tipo == "text/html" || tipo == "application/xhtml+xml") throw ErrorRadio("Ese enlace es de una página web. Hace falta el de la emisión", true)
        val cada = c.getHeaderField("icy-metaint")?.trim()?.toIntOrNull() ?: 0
        val flujo = if (cada > 0) SinTitulos(c.inputStream, cada, alTitulo) else c.inputStream
        // «128» o, en algunas, «128,128»
        val kbps = c.getHeaderField("icy-br")?.substringBefore(',')?.trim()?.toIntOrNull()?.takeIf { it in 8..10_000 }
        // Algunas estaciones dicen un largo inventado
        val esEstacion = c.headerFields.keys.any { it != null && it.startsWith("icy-", ignoreCase = true) }
        return EmisionRadio(flujo, extensionDeRadio(tipo, ruta), kbps, finita = c.contentLengthLong > 0 && !esEstacion)
    }

    // Algo entero: un pedazo de una emisión HLS, su lista, su llave, o la respuesta del directorio
    internal fun bajar(enlace: String, rango: LongRange?): ByteArray {
        val (c, _) = conectar(enlace, rango)
        val todo = ByteArrayOutputStream()
        val b = ByteArray(32 shl 10)
        c.inputStream.use { f ->
            while (true) {
                val n = f.read(b)
                if (n < 0) break
                if (todo.size() + n > PEDAZO_MAXIMO) throw ErrorRadio("La estación manda pedazos demasiado grandes", true)
                todo.write(b, 0, n)
            }
        }
        val datos = todo.toByteArray()
        // No todos los servidores saben mandar solo una parte
        return if (rango != null && c.responseCode == 200) datos.copyOfRange(minOf(rango.first, datos.size.toLong()).toInt(), minOf(rango.last + 1, datos.size.toLong()).toInt()) else datos
    }

    private companion object {
        const val PEDAZO_MAXIMO = 32 shl 20
        const val REDIRECCIONES = 6
        const val LISTAS = 2
        const val ENLACES_POR_LISTA = 5
    }
}

private fun esLista(tipo: String, ruta: String): Boolean =
    tipo in setOf("audio/x-scpls", "audio/scpls", "application/pls+xml", "audio/x-mpegurl", "audio/mpegurl", "application/x-mpegurl", "application/vnd.apple.mpegurl", "application/mpegurl") ||
        // Con un tipo de audio es la emisión, aunque el enlace acabe en .m3u
        !tipo.startsWith("audio/") && tipo != "application/ogg" && (ruta.endsWith(".pls") || ruta.endsWith(".m3u") || ruta.endsWith(".m3u8"))

internal fun extensionDeRadio(tipo: String, ruta: String): String = when (tipo) {
    "audio/mpeg", "audio/mp3", "audio/x-mpeg", "audio/mpeg3", "audio/x-mp3" -> "mp3"
    "audio/aac", "audio/aacp", "audio/x-aac", "audio/x-aacp", "audio/aac-adts" -> "aac"
    "audio/ogg", "application/ogg", "audio/opus", "audio/x-ogg", "audio/vorbis" -> "ogg"
    "audio/flac", "audio/x-flac" -> "flac"
    else -> ruta.substringAfterLast('.', "").takeIf { it in setOf("mp3", "aac", "ogg", "flac") } ?: if (ruta.endsWith(".opus")) "ogg" else ""
}

// Una lista de verdad ocupa unas líneas: si no se acaba, no es una lista. Las de HLS que dejan volver atrás horas sí son largas
private fun leerLista(f: InputStream): String {
    var b = ByteArray(64 shl 10)
    var n = 0
    while (n < b.size) {
        val k = f.read(b, n, b.size - n)
        if (k < 0) break
        n += k
        if (n == b.size && n < 2 shl 20 && String(b, 0, 10, Charsets.ISO_8859_1).contains("#EXTM3U")) b = b.copyOf(n * 2)
    }
    return textoDeRadio(b.copyOf(n))
}

// De un .pls («File1=…») o un .m3u (una por línea, también relativa)
internal fun enlacesDeLista(texto: String, base: String): List<String> = texto.lineSequence().map { it.trim().removePrefix("\uFEFF") }
    .mapNotNull { l ->
        when {
            l.isEmpty() || l.startsWith("#") || l.startsWith("[") -> null
            Regex("(?i)file\\d*\\s*=.*").matches(l) -> l.substringAfter('=').trim()
            '=' in l.substringBefore("://") -> null // «Title1=…», «NumberOfEntries=…»
            else -> l
        }
    }.mapNotNull { l -> runCatching { URL(URL(base), l).toString() }.getOrNull()?.let(::enlaceDeRadio) }.distinct().toList()

// UTF-8 si lo es; si no, Latin-1, que es lo que manda Shoutcast
internal fun textoDeRadio(b: ByteArray): String = try {
    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString()
} catch (_: CharacterCodingException) {
    String(b, Charsets.ISO_8859_1)
}

// «StreamTitle='Artista - Canción';StreamUrl='…';». El título puede llevar apóstrofos: acaba en «';». null = no lo dice
internal fun tituloDeRadio(datos: String): String? {
    val desde = datos.indexOf("StreamTitle='").takeIf { it >= 0 }?.plus(13) ?: return null
    val hasta = datos.indexOf("';", desde).takeIf { it >= 0 } ?: datos.trimEnd('\u0000', ' ').removeSuffix("'").length
    return datos.substring(desde, maxOf(desde, hasta)).trim().trim('-').trim().ifEmpty { null }
}

// Cada `cada` bytes de audio viene un byte con el largo del título (entre 16) y el título. Se quitan, y salen por `alTitulo`
internal class SinTitulos(flujo: InputStream, private val cada: Int, private val alTitulo: (String?) -> Unit) : FilterInputStream(flujo) {
    private var quedan = cada

    override fun read(): Int {
        val b = ByteArray(1)
        return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (quedan == 0) {
            if (!leerTitulo()) return -1
            quedan = cada
        }
        val n = `in`.read(b, off, minOf(len, quedan))
        if (n > 0) quedan -= n
        return n
    }

    private fun leerTitulo(): Boolean {
        val largo = `in`.read()
        if (largo < 0) return false
        if (largo == 0) return true // el mismo de antes
        val datos = ByteArrayOutputStream()
        val b = ByteArray(largo * 16)
        while (datos.size() < largo * 16) {
            val n = `in`.read(b, 0, largo * 16 - datos.size())
            if (n < 0) return false
            datos.write(b, 0, n)
        }
        // Sin «StreamTitle» no dice nada nuevo; vacío, que ya no hay título
        val texto = textoDeRadio(datos.toByteArray())
        if ("StreamTitle='" in texto) alTitulo(tituloDeRadio(texto))
        return true
    }

    // Saltar no quitaría los títulos
    override fun skip(n: Long): Long = 0
    override fun available(): Int = 0
    override fun markSupported(): Boolean = false
}
