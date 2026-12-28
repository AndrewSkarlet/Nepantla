package com.project.nepantla

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

// ---------- Letras ----------
//
// Primero el archivo .ttml o .lrc que está junto a la canción (mismo nombre); si no hay, la
// letra incrustada en las etiquetas (FLAC, MP3, M4A, OGG/Opus). Solo lectura.

// Palabra con su tramo (LRC «mejorado»: <mm:ss.xx>palabra)
data class Palabra(val inicioMs: Long, val finMs: Long, val texto: String)

data class LineaLetra(
    val tiempoMs: Long,
    val texto: String,
    val palabras: List<Palabra> = emptyList(), // vacía = solo se sabe el tiempo de la línea
    val voz: Int = 1,                          // 2 = la segunda voz de un dueto (a la derecha)
    val coros: List<Palabra> = emptyList()     // [bg: …] bajo la línea
)

// sincronizada = false: texto sin tiempos (tiempoMs no significa nada)
data class Letra(val lineas: List<LineaLetra>, val sincronizada: Boolean)

private val MARCA_TIEMPO = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
private val MARCA_PALABRA = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
private val LINEA_COROS = Regex("""^\[bg:(.*)]$""", RegexOption.IGNORE_CASE)
// «v1:» / «v2:» (como en Apple Music) o «M:» / «F:» / «D:» (hombre, mujer, dúo)
private val MARCA_VOZ = Regex("""^(v\d|M|F|D):\s*""")

private fun milisegundos(m: MatchResult): Long {
    val (min, seg, frac) = m.destructured
    return min.toLong() * 60_000 + seg.toLong() * 1000 + (if (frac.isEmpty()) 0L else frac.padEnd(3, '0').toLong())
}

// Parte «<t>Ho<t>la <t>» en palabras. Una marca sin texto después solo cierra la anterior.
// fin = 0 significa «hasta lo que siga» (se completa al final)
private fun palabrasDe(texto: String, inicioLinea: Long): List<Palabra> {
    val marcas = MARCA_PALABRA.findAll(texto).toList()
    if (marcas.isEmpty()) return emptyList()
    val salida = mutableListOf<Palabra>()
    val antes = texto.substring(0, marcas.first().range.first)
    if (antes.isNotBlank()) salida += Palabra(inicioLinea, milisegundos(marcas.first()), antes.trimStart())
    marcas.forEachIndexed { i, m ->
        val siguiente = marcas.getOrNull(i + 1)
        val trozo = texto.substring(m.range.last + 1, siguiente?.range?.first ?: texto.length)
        if (trozo.isNotBlank()) {
            salida += Palabra(milisegundos(m), siguiente?.let { milisegundos(it) } ?: 0L, trozo)
        }
    }
    return salida
}
private val ETIQUETA_LRC = Regex("""^\[(ar|ti|al|au|by|re|ve|length|offset|la):(.*)]$""", RegexOption.IGNORE_CASE)
private val ESPACIOS_REPETIDOS = Regex("\\s{2,}")

fun interpretarLetra(texto: String): Letra? {
    if (esTtml(texto)) return interpretarTtml(texto) // También puede venir incrustada
    val conTiempo = mutableListOf<LineaLetra>()
    val sueltas = mutableListOf<String>()
    var desfase = 0L
    for (cruda in texto.lineSequence()) {
        var resto = cruda.trim().removePrefix("\uFEFF")
        val etiqueta = ETIQUETA_LRC.find(resto)
        if (etiqueta != null) {
            // [offset:+500] adelanta la letra medio segundo
            if (etiqueta.groupValues[1].equals("offset", true)) desfase = etiqueta.groupValues[2].trim().toLongOrNull() ?: 0L
            continue
        }
        val coros = LINEA_COROS.find(resto)
        if (coros != null) {
            // Acompañan a la línea anterior del archivo
            val anterior = conTiempo.removeLastOrNull() ?: continue
            conTiempo += anterior.copy(coros = palabrasDe(coros.groupValues[1].trim(), anterior.tiempoMs))
            continue
        }
        val tiempos = mutableListOf<Long>()
        while (true) {
            val m = MARCA_TIEMPO.find(resto)?.takeIf { it.range.first == 0 } ?: break
            tiempos += milisegundos(m)
            resto = resto.substring(m.range.last + 1).trimStart()
        }
        var voz = 1
        MARCA_VOZ.find(resto)?.let {
            val marca = it.groupValues[1]
            if (marca == "F" || (marca.startsWith("v") && marca != "v1")) voz = 2
            resto = resto.substring(it.range.last + 1)
        }
        val limpio = resto.replace(MARCA_PALABRA, "").replace(ESPACIOS_REPETIDOS, " ").trim()
        if (tiempos.isEmpty()) sueltas += limpio
        else tiempos.forEach {
            // Con varias marcas de línea los tiempos por palabra solo valdrían para una
            val palabras = if (tiempos.size == 1) palabrasDe(resto, it) else emptyList()
            conTiempo += LineaLetra(it, limpio, palabras, voz)
        }
    }
    if (conTiempo.isNotEmpty()) {
        fun mover(t: Long) = (t - desfase).coerceAtLeast(0)
        val ordenadas = conTiempo.sortedBy { it.tiempoMs }
        val lineas = ordenadas.mapIndexed { i, linea ->
            val tope = ordenadas.getOrNull(i + 1)?.tiempoMs ?: (linea.tiempoMs + 5_000)
            fun completar(p: List<Palabra>) = p.map {
                val fin = if (it.finMs > it.inicioMs) it.finMs else maxOf(it.inicioMs + 300, minOf(tope, it.inicioMs + 2_000))
                Palabra(mover(it.inicioMs), mover(fin), it.texto)
            }
            linea.copy(tiempoMs = mover(linea.tiempoMs), palabras = completar(linea.palabras), coros = completar(linea.coros))
        }
        return if (lineas.any { it.texto.isNotEmpty() }) Letra(lineas, true) else null
    }
    val planas = sueltas.dropWhile { it.isEmpty() }.dropLastWhile { it.isEmpty() }
    return if (planas.isEmpty()) null else Letra(planas.map { LineaLetra(0, it) }, false)
}

// ----- La letra guardada en la base (0.27.0) -----

// Más que esto no es una letra (y una fila así no cabe en el cursor de Android)
private const val MAXIMO_LETRA = 500_000

// Una línea por renglón, «ms<tab>texto»: sin marcas ni tiempos por palabra. Los coros van en su propio
// renglón, con el tiempo de su línea
fun letraParaGuardar(id: Long, letra: Letra): LetraGuardada? {
    fun limpio(t: String) = t.replace('\n', ' ').replace('\t', ' ').trim()
    val texto = letra.lineas.flatMap { l ->
        listOf(l.texto, l.coros.joinToString("") { it.texto }).mapIndexedNotNull { i, t ->
            limpio(t).takeIf { it.isNotEmpty() || i == 0 }?.let { "${l.tiempoMs}\t$it" }
        }
    }.joinToString("\n")
    return if (texto.length > MAXIMO_LETRA) null else LetraGuardada(id, letra.sincronizada, texto)
}

// Para compartirla: título, artista y los renglones, sin tiempos. Los coros van entre paréntesis bajo su línea.
// null si no hay nada que leer (solo tiempos, o vacía)
fun textoParaCompartir(titulo: String, artista: String, letra: Letra): String? {
    val renglones = letra.lineas.flatMap { l ->
        listOfNotNull(l.texto.trim(), l.coros.joinToString("") { it.texto }.trim().takeIf { it.isNotEmpty() }?.let { "($it)" })
    }
    if (renglones.all { it.isEmpty() }) return null
    // Las pausas de una letra sincronizada son renglones vacíos: con uno basta
    val cuerpo = renglones.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim('\n')
    // Un texto enorme no cabe en lo que Android pasa de una app a otra, y la cerraría
    return (listOf(titulo, artista).filter { it.isNotBlank() }.joinToString(" — ") + "\n\n" + cuerpo).trim().take(MAXIMO_COMPARTIR)
}

private const val MAXIMO_COMPARTIR = 100_000

// (ms, texto) de cada renglón
fun lineasGuardadas(lineas: String): List<Pair<Long, String>> = lineas.split('\n').map { r ->
    (r.substringBefore('\t').toLongOrNull() ?: 0L) to r.substringAfter('\t', "")
}

// Línea que suena en `posicionMs` (-1 antes de la primera)
fun lineaActual(lineas: List<LineaLetra>, posicionMs: Long): Int = lineas.indexOfLast { it.tiempoMs <= posicionMs }

// Para enseñar una sola línea: la que va, o −1 si aún no empieza o si ya pasó hace mucho (un solo, o el final)
fun lineaALaVista(lineas: List<LineaLetra>, posicionMs: Long): Int {
    val i = lineaActual(lineas, posicionMs)
    val linea = lineas.getOrNull(i) ?: return -1
    val acaba = maxOf(linea.tiempoMs + LINEA_A_LA_VISTA_MS, linea.palabras.lastOrNull()?.finMs ?: 0L)
    return if (posicionMs > acaba) -1 else i
}
private const val LINEA_A_LA_VISTA_MS = 12_000L

fun textoDeBytes(bytes: ByteArray): String {
    fun b(i: Int) = bytes.getOrNull(i)?.toInt()?.and(0xFF)
    if (b(0) == 0xFF && b(1) == 0xFE) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
    if (b(0) == 0xFE && b(1) == 0xFF) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
    return try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        String(bytes, charset("windows-1252")) // .lrc antiguos
    }
}

// Cuánto se ha cantado de una palabra (0 a 1)
fun avancePalabra(p: Palabra, posicionMs: Long): Float =
    ((posicionMs - p.inicioMs).toFloat() / (p.finMs - p.inicioMs).coerceAtLeast(1)).coerceIn(0f, 1f)

// ----- Letra incrustada -----

private const val MAXIMO_BLOQUE = 24 * 1024 * 1024
private val CLAVES_VORBIS = listOf("SYNCEDLYRICS", "LYRICS", "UNSYNCEDLYRICS", "UNSYNCED LYRICS")

private fun InputStream.leer(n: Int): ByteArray? {
    if (n < 0 || n > MAXIMO_BLOQUE) return null
    val destino = ByteArray(n)
    var hecho = 0
    while (hecho < n) {
        val r = read(destino, hecho, n - hecho)
        if (r < 0) return null
        hecho += r
    }
    return destino
}

private fun InputStream.saltar(n: Long): Boolean {
    var falta = n
    while (falta > 0) {
        val s = skip(falta)
        if (s > 0) falta -= s
        else {
            if (read() < 0) return false
            falta--
        }
    }
    return true
}

private fun ByteArray.enteroBE(desde: Int, n: Int): Long {
    var v = 0L
    for (i in desde until desde + n) v = (v shl 8) or (this[i].toLong() and 0xFF)
    return v
}

private fun ByteArray.enteroLE(desde: Int): Long {
    var v = 0L
    for (i in desde + 3 downTo desde) v = (v shl 8) or (this[i].toLong() and 0xFF)
    return v
}

fun letraIncrustada(entrada: InputStream): String? {
    val inicio = entrada.leer(4) ?: return null
    return when {
        String(inicio, 0, 3, Charsets.ISO_8859_1) == "ID3" -> deId3(entrada, inicio[3].toInt())
        String(inicio, Charsets.ISO_8859_1) == "fLaC" -> deFlac(entrada)
        String(inicio, Charsets.ISO_8859_1) == "OggS" -> deOgg(entrada)
        else -> {
            // MP4: los primeros 4 bytes son el tamaño del átomo «ftyp»
            val tipo = entrada.leer(4) ?: return null
            if (String(tipo, Charsets.ISO_8859_1) != "ftyp") return null
            if (!entrada.saltar(inicio.enteroBE(0, 4) - 8)) return null
            deMp4(entrada)
        }
    }
}

private fun deFlac(e: InputStream): String? {
    while (true) {
        val cabeza = e.leer(4) ?: return null
        val tipo = cabeza[0].toInt() and 0x7F
        val largo = cabeza.enteroBE(1, 3).toInt()
        if (tipo == 4) return e.leer(largo)?.let { deVorbis(it, 0) }
        if (cabeza[0].toInt() and 0x80 != 0 || !e.saltar(largo.toLong())) return null
    }
}

private fun deVorbis(b: ByteArray, desde: Int): String? {
    var p = desde
    fun numero(): Int? {
        if (p + 4 > b.size) return null
        val v = b.enteroLE(p)
        p += 4
        return if (v > b.size) null else v.toInt()
    }
    val proveedor = numero() ?: return null
    p += proveedor
    if (p + 4 > b.size) return null
    val total = b.enteroLE(p)
    p += 4
    val halladas = HashMap<String, String>()
    var i = 0L
    while (i++ < total) {
        val largo = numero() ?: break
        if (p + largo > b.size) break
        val campo = String(b, p, largo, Charsets.UTF_8)
        p += largo
        val clave = campo.substringBefore('=').uppercase()
        if (clave in CLAVES_VORBIS) halladas[clave] = campo.substringAfter('=')
    }
    return CLAVES_VORBIS.firstNotNullOfOrNull { c -> halladas[c]?.takeIf { it.isNotBlank() } }
}

// OGG Vorbis y Opus: las etiquetas son el segundo paquete, repartido en páginas
private fun deOgg(e: InputStream): String? {
    val paquete = ByteArrayOutputStream()
    var numeroPaquete = 0
    var primera = true
    while (true) {
        // La firma «OggS» de la primera página ya se leyó
        if (!primera && e.leer(4) == null) return null
        primera = false
        val cabeza = e.leer(23) ?: return null
        val tabla = e.leer(cabeza[22].toInt() and 0xFF) ?: return null
        for (s in tabla) {
            val largo = s.toInt() and 0xFF
            val trozo = e.leer(largo) ?: return null
            if (numeroPaquete == 1) paquete.write(trozo)
            if (paquete.size() > MAXIMO_BLOQUE) return null
            if (largo < 255) {
                if (numeroPaquete == 1) {
                    val b = paquete.toByteArray()
                    val cabecera = String(b, 0, minOf(8, b.size), Charsets.ISO_8859_1)
                    return when {
                        cabecera == "OpusTags" -> deVorbis(b, 8)
                        cabecera.startsWith("\u0003vorbis") -> deVorbis(b, 7)
                        else -> null
                    }
                }
                numeroPaquete++
            }
        }
    }
}

// MP3 (ID3v2.2 a 2.4): marco USLT, o un TXXX llamado LYRICS
private fun deId3(e: InputStream, version: Int): String? {
    if (version !in 2..4) return null
    val cabeza = e.leer(6) ?: return null // revisión, banderas y tamaño
    val banderas = cabeza[1].toInt()
    fun seguro(b: ByteArray, d: Int) = (0 until 4).fold(0) { v, i -> (v shl 7) or (b[d + i].toInt() and 0x7F) }
    var datos = e.leer(seguro(cabeza, 2)) ?: return null
    if (banderas and 0x80 != 0 && version < 4) datos = sinDesincronizar(datos)
    var p = 0
    if (banderas and 0x40 != 0 && version >= 3 && datos.size >= 4) {
        p = if (version == 4) seguro(datos, 0) else datos.enteroBE(0, 4).toInt() + 4
    }
    val largoId = if (version == 2) 3 else 4
    val largoCabecera = if (version == 2) 6 else 10
    var alterna: String? = null
    while (p >= 0 && p + largoCabecera <= datos.size) {
        val id = String(datos, p, largoId, Charsets.ISO_8859_1)
        if (id[0] == '\u0000') break
        val largo = when (version) {
            2 -> datos.enteroBE(p + 3, 3).toInt()
            3 -> datos.enteroBE(p + 4, 4).toInt()
            else -> seguro(datos, p + 4)
        }
        p += largoCabecera
        if (largo <= 0 || largo > datos.size - p) break
        if (id == "USLT" || id == "ULT" || id == "TXXX" || id == "TXX") {
            var marco = datos.copyOfRange(p, p + largo)
            if (version == 4 && datos[p - 1].toInt() and 0x02 != 0) marco = sinDesincronizar(marco)
            val codificacion = marco[0].toInt()
            val conIdioma = id.startsWith("U")
            val cuerpo = marco.copyOfRange(minOf(if (conIdioma) 4 else 1, marco.size), marco.size)
            val partes = textoId3(cuerpo, codificacion).split('\u0000', limit = 2)
            val valor = partes.getOrNull(1)?.trimEnd('\u0000')?.removePrefix("﻿")
            if (!valor.isNullOrBlank()) {
                if (conIdioma) return valor
                if (partes[0].removePrefix("﻿").uppercase() in CLAVES_VORBIS) alterna = valor
            }
        }
        p += largo
    }
    return alterna
}

private fun textoId3(b: ByteArray, codificacion: Int): String = String(
    b,
    when (codificacion) {
        1 -> Charsets.UTF_16
        2 -> Charsets.UTF_16BE
        3 -> Charsets.UTF_8
        else -> charset("windows-1252")
    }
)

private fun sinDesincronizar(b: ByteArray): ByteArray {
    val salida = ByteArrayOutputStream(b.size)
    var i = 0
    while (i < b.size) {
        salida.write(b[i].toInt())
        if (b[i] == 0xFF.toByte() && i + 1 < b.size && b[i + 1] == 0.toByte()) i++
        i++
    }
    return salida.toByteArray()
}

// M4A: moov › udta › meta › ilst › ©lyr › data
private fun deMp4(e: InputStream): String? {
    while (true) {
        val cabeza = e.leer(8) ?: return null
        var largo = cabeza.enteroBE(0, 4)
        var usado = 8L
        if (largo == 1L) {
            largo = (e.leer(8) ?: return null).enteroBE(0, 8)
            usado = 16L
        }
        if (largo < usado) return null
        if (String(cabeza, 4, 4, Charsets.ISO_8859_1) == "moov") {
            val moov = e.leer((largo - usado).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) ?: return null
            return atomo(moov, 0, moov.size, listOf("udta", "meta", "ilst", "©lyr", "data"))
        }
        if (!e.saltar(largo - usado)) return null
    }
}

private fun atomo(b: ByteArray, desde: Int, hasta: Int, ruta: List<String>): String? {
    var p = desde
    while (p + 8 <= hasta) {
        val largo = b.enteroBE(p, 4)
        if (largo < 8 || largo > hasta - p) return null
        if (String(b, p + 4, 4, Charsets.ISO_8859_1) == ruta.first()) {
            val fin = p + largo.toInt()
            return when {
                ruta.size > 1 -> atomo(b, p + 8 + (if (ruta.first() == "meta") 4 else 0), fin, ruta.drop(1))
                fin - p > 16 -> String(b, p + 16, fin - p - 16, Charsets.UTF_8).takeIf { it.isNotBlank() }
                else -> null
            }
        }
        p += largo.toInt()
    }
    return null
}

// ----- Búsqueda en el teléfono -----

private val RUTA_INTERNA = Regex("^/storage/emulated/\\d+/(.+)$")
private val RUTA_EXTERNA = Regex("^/storage/([^/]+)/(.+)$")

// «/storage/emulated/0/Music/a.flac» → «primary:Music/a.flac» (como lo nombra el selector de carpetas)
fun idDocumentoDeRuta(ruta: String): String? {
    RUTA_INTERNA.find(ruta)?.let { return "primary:" + it.groupValues[1] }
    return RUTA_EXTERNA.find(ruta)?.let { "${it.groupValues[1]}:${it.groupValues[2]}" }
}

fun estaEnArbol(idDocumento: String, idArbol: String): Boolean {
    val base = idArbol.trimEnd('/')
    return idDocumento.substringBefore(':').equals(base.substringBefore(':'), true) &&
        (base.endsWith(":") || idDocumento.startsWith("$base/", true))
}

private fun idDocumentoDeCancion(context: Context, uri: Uri): String? {
    if (DocumentsContract.isDocumentUri(context, uri)) return DocumentsContract.getDocumentId(uri)
    if (uri.scheme == "file") return uri.path?.let(::idDocumentoDeRuta)
    return context.contentResolver.query(uri, arrayOf(MediaStore.Audio.Media.DATA), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
        ?.let { idDocumentoDeRuta(it) }
}

private fun letraDeArchivoLrc(context: Context, cancion: Cancion): Letra? {
    val id = runCatching { idDocumentoDeCancion(context, cancion.uri) }.getOrNull() ?: return null
    val sinExtension = id.substringBeforeLast('.')
    for (arbol in CarpetasMusica.lista(context)) {
        val idArbol = runCatching { DocumentsContract.getTreeDocumentId(arbol) }.getOrNull() ?: continue
        if (!estaEnArbol(id, idArbol)) continue
        for (extension in listOf(".ttml", ".TTML", ".lrc", ".LRC")) {
            val letra = runCatching {
                val documento = DocumentsContract.buildDocumentUriUsingTree(arbol, sinExtension + extension)
                leerArchivoDeLetra(context, documento)
            }.getOrNull()
            if (letra != null) return letra
        }
    }
    // La que llegó de otro teléfono: la escribió esta app, y la puede leer sin que se elija la carpeta
    return rutaDeArchivo(sinExtension)?.let { base ->
        listOf(".ttml", ".lrc").firstNotNullOfOrNull { e -> java.io.File(base + e).takeIf { it.canRead() }?.let { leerArchivoDeLetra(context, Uri.fromFile(it)) } }
    }
}

// Un .ttml o .lrc; null si no se puede abrir o no trae una letra que se entienda
fun leerArchivoDeLetra(context: Context, documento: Uri): Letra? = runCatching {
    context.contentResolver.openInputStream(documento)?.use { it.readNBytesCompat(1024 * 1024) }?.let { interpretarLetra(textoDeBytes(it)) }
}.getOrNull()

private fun InputStream.readNBytesCompat(maximo: Int): ByteArray {
    val salida = ByteArrayOutputStream()
    val bloque = ByteArray(8192)
    while (salida.size() < maximo) {
        val n = read(bloque)
        if (n < 0) break
        salida.write(bloque, 0, n)
    }
    return salida.toByteArray()
}

@Volatile
private var ultima: Pair<Long, Letra>? = null

fun letraRecordada(id: Long?): Letra? = ultima?.takeIf { it.first == id }?.second

suspend fun buscarLetra(context: Context, cancion: Cancion): Letra? = withContext(Dispatchers.IO) {
    val deArchivo = letraDeArchivoLrc(context, cancion)
    // La búsqueda se entera ya si el .ttml o el .lrc cambió
    runCatching { BibliotecaCompartida.fuente(context).corregirLetra(cancion.id, deArchivo) }
    val letra = deArchivo ?: runCatching {
        context.contentResolver.openInputStream(cancion.uri)?.buffered()?.use { letraIncrustada(it) }
            ?.let { interpretarLetra(it) }
    }.getOrNull()
    if (letra != null) ultima = cancion.id to letra
    letra
}
