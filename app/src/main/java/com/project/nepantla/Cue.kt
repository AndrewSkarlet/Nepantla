package com.project.nepantla

import androidx.media3.common.MediaItem
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.Charset

// ---------- Hojas .cue como pistas virtuales (0.30.0 #4) ----------
//
// Un disco entero en un solo archivo, con una hoja .cue al lado que dice dónde empieza cada canción. Cada una es una
// Cancion normal con el `uri` del archivo y su `tramo`: se reproduce, se encola y se guarda en listas como las demás, y
// Core toca solo ese trozo (motor/src/virtuales.rs), sin cortes entre una y la siguiente. Los archivos no se tocan.
//
// - Las hojas se leen en las carpetas elegidas, como los .lrc: Android no deja verlas en otro sitio.
// - En las listas de la biblioteca cada disco sale separado en sus pistas (conPistasDeCue). El archivo entero sigue en
//   DatosBiblioteca.cue y en `porId`: puede estar en una lista o en la fila de antes.
// - Un archivo por canción no necesita pistas virtuales: esa hoja no cambia nada.
// - La ISO de un SACD trae su propio índice, que lee Core (motor/src/sacd.rs): desde ahí es igual que una hoja (IndiceDeDisco).
// - Un FLAC puede llevar la hoja dentro, en la etiqueta CUESHEET. También la lee Core, y va por el mismo camino.

const val CUADROS_POR_SEGUNDO = 75 // Los del CD: la hoja cuenta así, y son frames exactos

// Un trozo de un archivo, en cuadros. `fin` null = hasta el final
data class TramoCue(val inicio: Int, val fin: Int? = null) {
    fun texto(): String = "$inicio-${fin ?: ""}"

    companion object {
        fun deTexto(texto: String?): TramoCue? {
            val p = texto?.split('-')?.takeIf { it.size == 2 } ?: return null
            return TramoCue(p[0].toIntOrNull() ?: return null, p[1].ifEmpty { null }?.let { it.toIntOrNull() ?: return null })
        }
    }
}

// ---------- Leer la hoja ----------

data class PistaDeHoja(val numero: Int, val titulo: String?, val artista: String?, val tramo: TramoCue)
data class ArchivoDeHoja(val nombre: String, val pistas: List<PistaDeHoja>)
data class HojaCue(val titulo: String?, val artista: String?, val disco: Int, val archivos: List<ArchivoDeHoja>)

// El texto de una línea: entre la primera y la última comilla (un título puede llevar otras dentro), o tal cual
private fun textoDeLinea(resto: String): String? =
    (if (resto.startsWith('"')) resto.drop(1).let { if ('"' in it) it.substringBeforeLast('"') else it } else resto).trim().ifEmpty { null }

// «mm:ss:cc»; los minutos pueden pasar de 99
private fun cuadros(t: String): Int? {
    val p = t.split(':').map { it.toIntOrNull() ?: return null }
    if (p.size != 3 || p.any { it < 0 } || p[1] > 59 || p[2] >= CUADROS_POR_SEGUNDO) return null
    return ((p[0].toLong() * 60 + p[1]) * CUADROS_POR_SEGUNDO + p[2]).takeIf { it <= Int.MAX_VALUE }?.toInt()
}

// Cada canción va de su INDEX 01 al de la siguiente: la pausa (INDEX 00) suena al final de la anterior, como en un
// reproductor de CD. Lo que no se entiende se salta
fun leerCue(texto: String): HojaCue {
    class Pista(val numero: Int, val audio: Boolean) { var titulo: String? = null; var artista: String? = null; var archivo = -1; var inicio = -1 }
    var titulo: String? = null; var artista: String? = null; var disco = 0
    val archivos = ArrayList<String>()
    val pistas = ArrayList<Pista>()
    for (l in texto.removePrefix("\uFEFF").lineSequence().map { it.trim() }) {
        val resto = l.substringAfter(' ', "").trim()
        val partes = resto.split(' ', '\t').filter { it.isNotEmpty() }
        val pista = pistas.lastOrNull()
        when (l.substringBefore(' ').uppercase()) {
            // Sin comillas, lo último es el tipo (WAVE)
            "FILE" -> archivos += textoDeLinea(if (resto.startsWith('"')) resto else resto.substringBeforeLast(' ')).orEmpty()
            "TRACK" -> pistas += Pista(partes.getOrNull(0)?.toIntOrNull() ?: (pistas.size + 1), partes.getOrNull(1)?.equals("AUDIO", true) != false)
            "TITLE" -> textoDeLinea(resto).let { if (pista == null) titulo = it else pista.titulo = it }
            "PERFORMER" -> textoDeLinea(resto).let { if (pista == null) artista = it else pista.artista = it }
            "INDEX" -> if (partes.getOrNull(0)?.toIntOrNull() == 1) cuadros(partes.getOrNull(1).orEmpty())?.let { pista?.archivo = archivos.lastIndex; pista?.inicio = it }
            "REM" -> if (partes.getOrNull(0).equals("DISCNUMBER", true)) disco = partes.getOrNull(1)?.toIntOrNull() ?: 0
        }
    }
    return HojaCue(titulo, artista, disco, archivos.mapIndexed { i, nombre ->
        val suyas = pistas.filter { it.archivo == i && it.inicio >= 0 }.sortedBy { it.inicio }
        ArchivoDeHoja(nombre, suyas.mapIndexedNotNull { k, x ->
            val fin = suyas.getOrNull(k + 1)?.inicio
            if (!x.audio || fin == x.inicio) null else PistaDeHoja(x.numero, x.titulo, x.artista, TramoCue(x.inicio, fin))
        })
    })
}

// ---------- En qué codificación está ----------
//
// Una hoja no lo dice. Con marca (BOM), o si es UTF-8 válido, no hay duda. Las antiguas están en la del Windows de quien la
// hizo, y los mismos bytes se leen de las dos formas: gana aquella con la que existe el archivo que nombra.

private val SHIFT_JIS: Charset? = runCatching { charset("windows-31j") }.getOrElse { runCatching { charset("Shift_JIS") }.getOrNull() }

private fun Charset.leer(bytes: ByteArray): String? = runCatching { newDecoder().decode(ByteBuffer.wrap(bytes)).toString() }.getOrNull()

// ¿Parece japonés? Los bytes que empiezan un kana son «‚» y «ƒ» en Windows-1252, que casi no se escriben. Sin kana, dos
// kanji cuyo segundo byte tampoco es una letra: en español o francés, una letra con acento va seguida de una sin él
private fun pareceShiftJis(bytes: ByteArray): Boolean {
    var kana = 0; var kanji = 0; var i = 0
    while (i < bytes.size - 1) {
        val a = bytes[i].toInt() and 0xFF
        val b = bytes[i + 1].toInt() and 0xFF
        val doble = a in 0x81..0x9F || a in 0xE0..0xFC
        if (doble && (a == 0x82 && b >= 0x9F || a == 0x83)) kana++
        if (doble && (a in 0x88..0x9F || a in 0xE0..0xEA) && b >= 0x80) kanji++
        i += if (doble) 2 else 1
    }
    return kana > 0 || kanji > 1
}

// `cerca`: los nombres de los archivos de su carpeta
fun textoDeCue(bytes: ByteArray, cerca: Collection<String>): String {
    val conMarca = bytes.size > 1 && (bytes[0].toInt() and 0xFF).let { it == 0xFF || it == 0xFE } && (bytes[0] + bytes[1]) == -3
    if (conMarca) return textoDeBytes(bytes)
    // UTF-16 sin marca: el texto de una hoja es casi todo ASCII, así que la mitad de los bytes son cero
    if (bytes.size > 1 && bytes[0].toInt() == 0) return String(bytes, Charsets.UTF_16BE)
    if (bytes.size > 1 && bytes[1].toInt() == 0) return String(bytes, Charsets.UTF_16LE)
    Charsets.UTF_8.leer(bytes)?.let { return it }
    val occidental = textoDeBytes(bytes)
    val japones = SHIFT_JIS?.leer(bytes) ?: return occidental
    val nombres = cerca.mapTo(HashSet(), ::nombreDeAudio)
    val bases = nombres.mapTo(HashSet()) { it.substringBeforeLast('.') }
    fun existe(texto: String, en: Set<String>, nombre: (String) -> String) = leerCue(texto).archivos.any { nombre(nombreDeAudio(it.nombre)) in en }
    // Primero el nombre completo; después, con otra extensión (como en unirCue)
    for ((en, nombre) in listOf<Pair<Set<String>, (String) -> String>>(nombres to { it }, bases to { it.substringBeforeLast('.') })) {
        val (o, j) = existe(occidental, en, nombre) to existe(japones, en, nombre)
        if (o != j) return if (j) japones else occidental
    }
    // El nombre no lo aclara (es ASCII, o el archivo no está)
    return if (pareceShiftJis(bytes)) japones else occidental
}

// Para comparar nombres: sin la ruta, sin mayúsculas y con los acentos escritos de una sola forma
private fun nombreDeAudio(ruta: String) =
    java.text.Normalizer.normalize(ruta.replace('\\', '/').substringAfterLast('/'), java.text.Normalizer.Form.NFC).lowercase()

// ---------- Unirla con la biblioteca ----------

// Una hoja como está en la base
data class HojaGuardada(val uri: String, val ruta: String, val arbol: String, val firma: String, val texto: String)

// Las hojas que hay ahora en las carpetas. Solo se abren las nuevas y las que cambiaron; las de una carpeta que no se pudo
// leer entera se conservan. `leer`: lo que hay en un uri, o null
fun hojasAlDia(guardadas: List<HojaGuardada>, archivos: List<ArchivoEncontrado>, incompletos: Set<String>, leer: (String) -> ByteArray?): List<HojaGuardada> {
    val antes = guardadas.associateBy { it.uri }
    fun carpeta(a: ArchivoEncontrado) = (a.documento ?: a.uri).substringBeforeLast('/')
    val porCarpeta by lazy { archivos.groupBy(::carpeta) { it.nombre } }
    val ahora = archivos.filter { extensionDeNombre(it.nombre) == "cue" && it.tamano <= MAXIMO_CUE }.distinctBy { it.uri }.mapNotNull { a ->
        val firma = "${a.tamano},${a.modificadoMs},$LECTOR_CUE"
        antes[a.uri]?.takeIf { it.firma == firma } ?: rutaLegible(a.documento ?: a.uri)?.let { ruta ->
            leer(a.uri)?.let { HojaGuardada(a.uri, ruta, a.arbol, firma, textoDeCue(it, porCarpeta[carpeta(a)].orEmpty())) }
        }
    }
    val vistas = ahora.mapTo(HashSet()) { it.uri }
    return ahora + guardadas.filter { it.uri !in vistas && it.arbol in incompletos }
}

const val MAXIMO_CUE = 1024 * 1024 // Una hoja no pasa de unos KB
private const val LECTOR_CUE = 2 // Al cambiar cómo se leen, sube: las guardadas se vuelven a abrir. 2: Shift-JIS

data class PistaVirtual(
    val id: Long, val titulo: String, val artista: String, val album: String, val artistaAlbum: String?,
    val pista: Int, val disco: Int, val duracionMs: Long, val tramo: TramoCue
)

// `archivo`: la canción que es el disco entero
class DiscoDeCue(val archivo: Cancion, val pistas: List<Cancion>)

// La ruta tal como se escribe: la de un «file://» viene codificada
fun rutaLegible(ruta: String?): String? = rutaDeArchivo(ruta)?.let {
    if (ruta!!.startsWith("file://")) runCatching { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrDefault(it) else it
}

// Cada hoja con su archivo, en la misma carpeta: el que dice; si no, el mismo nombre con otra extensión (se copió a .wav
// y se guardó en .flac); si no, el que se llama como la hoja
fun unirCue(hojas: List<HojaGuardada>, canciones: Collection<Cancion>): List<Pair<Cancion, List<PistaVirtual>>> {
    if (hojas.isEmpty()) return emptyList()
    fun carpeta(ruta: String) = ruta.substringBeforeLast('/').lowercase()
    fun nombre(ruta: String) = nombreDeAudio(ruta)
    fun base(nombre: String) = nombre.substringBeforeLast('.')
    val conHoja = hojas.mapTo(HashSet()) { carpeta(it.ruta) }
    val porCarpeta = canciones.mapNotNull { c -> rutaLegible(c.ruta)?.let { it to c } }.filter { carpeta(it.first) in conHoja }
        .groupBy({ carpeta(it.first) }) { nombre(it.first) to it.second }
    val usados = HashSet<Long>()
    return hojas.sortedBy { it.ruta }.flatMap { h ->
        val aqui = porCarpeta[carpeta(h.ruta)] ?: return@flatMap emptyList()
        val hoja = leerCue(h.texto)
        hoja.archivos.filter { a -> a.pistas.size > 1 || a.pistas.any { it.tramo.inicio > 0 } }.mapNotNull { a ->
            val pedido = nombre(a.nombre)
            val archivo = (aqui.firstOrNull { it.first == pedido } ?: aqui.firstOrNull { base(it.first) == base(pedido) }
                ?: aqui.firstOrNull { hoja.archivos.size == 1 && base(it.first) == base(nombre(h.ruta)) })?.second
            if (archivo == null || !usados.add(archivo.id)) null else archivo to virtuales(hoja, a, archivo)
        }
    }
}

private fun virtuales(hoja: HojaCue, a: ArchivoDeHoja, archivo: Cancion): List<PistaVirtual> {
    fun ms(cuadros: Int) = cuadros * 1000L / CUADROS_POR_SEGUNDO
    // Sin nombre de álbum, el del archivo: en «Álbum desconocido» se mezclarían las pistas de todos los discos así
    val album = hoja.titulo ?: archivo.album.takeUnless(::esAlbumDesconocido) ?: archivo.titulo
    // Sin artista del álbum, cada artista de un disco de varios saldría como un álbum aparte
    val artistaAlbum = hoja.artista ?: archivo.artistaAlbum ?: a.pistas.mapTo(HashSet()) { it.artista ?: archivo.artista }.let { it.singleOrNull() ?: "Varios artistas" }
    return a.pistas.mapNotNull { p ->
        val desde = ms(p.tramo.inicio)
        val hasta = p.tramo.fin?.let(::ms) ?: archivo.duracionMs
        // Más allá del archivo: la hoja no es de este
        if (archivo.duracionMs in 1..desde) return@mapNotNull null
        PistaVirtual(
            // Por la ruta y no por el id del archivo, que cambia si Android rehace su base
            id = idArchivoPropio("cue:${rutaLegible(archivo.ruta)?.lowercase()}#${p.numero}"),
            titulo = p.titulo ?: "Pista ${p.numero}", artista = p.artista ?: hoja.artista ?: archivo.artista,
            album = album, artistaAlbum = artistaAlbum,
            pista = p.numero, disco = if (hoja.disco > 0) hoja.disco else archivo.disco, duracionMs = (hasta - desde).coerceAtLeast(0), tramo = p.tramo
        )
    }
}

// ---------- El índice que trae el propio archivo ----------

// Como está en la base. `texto` es lo que dijo Core: de un SACD, un arreglo JSON; de un FLAC, su hoja. Vacío si no trae pistas
data class IndiceDeDisco(val id: Long, val firma: String, val texto: String)

const val LECTOR_INDICE = 1 // Al cambiar cómo se leen, sube: se vuelven a abrir

fun firmaDeIndice(f: FilaArchivo) = "${f.tamano},${f.modificado},$LECTOR_INDICE"

// Los archivos que pueden traer índice. De los FLAC, solo los que duran como un disco: para saberlo hay que abrirlos, y casi
// toda la biblioteca son FLAC de una canción
fun llevaIndice(f: FilaArchivo) = f.presente && f.musica && when (extensionDeNombre(f.nombre)) {
    "iso" -> true
    "flac" -> f.duracionMs >= DISCO_MINIMO_MS
    else -> false
}

private const val DISCO_MINIMO_MS = 10 * 60_000L

// Lo que se guarda de lo que leyó Core
fun textoDeIndice(m: JSONObject): String = m.optJSONArray("pistas")?.toString() ?: m.textoONulo("cue").orEmpty()

fun pistasDeIndice(texto: String): List<PistaDeHoja> {
    val l = runCatching { JSONArray(texto) }.getOrNull() ?: return emptyList()
    return (0 until l.length()).mapNotNull { i ->
        val p = l.optJSONObject(i) ?: return@mapNotNull null
        val (inicio, fin) = p.optInt("inicio", -1) to p.optInt("fin", -1)
        if (inicio < 0 || fin <= inicio) null else PistaDeHoja(p.optInt("numero", i + 1), p.textoONulo("titulo"), p.textoONulo("artista"), TramoCue(inicio, fin))
    }
}

fun unirIndices(indices: Collection<IndiceDeDisco>, canciones: Collection<Cancion>): List<Pair<Cancion, List<PistaVirtual>>> {
    if (indices.isEmpty()) return emptyList()
    val porId = indices.associateBy { it.id }
    return canciones.mapNotNull { c ->
        val texto = porId[c.id]?.texto.orEmpty()
        val hoja = if (texto.startsWith('[')) HojaCue(null, null, 0, listOf(ArchivoDeHoja("", pistasDeIndice(texto)))) else hojaDeDentro(texto, c)
        val archivo = hoja?.archivos?.singleOrNull()
        if (archivo == null || archivo.pistas.size < 2) null else c to virtuales(hoja, archivo, c)
    }
}

// Al separar un disco, algunos programas copian la hoja entera a cada canción: si la última pista empieza después de que
// el archivo termina, no es la suya. El nombre que dice no importa: es el que tenía cuando se guardó
private fun hojaDeDentro(texto: String, c: Cancion): HojaCue? = leerCue(texto).takeIf { h ->
    val ultima = h.archivos.singleOrNull()?.pistas?.lastOrNull()?.tramo?.inicio ?: return@takeIf false
    c.duracionMs <= 0 || ultima * 1000L / CUADROS_POR_SEGUNDO < c.duracionMs
}

// Un álbum de varios discos, cada uno en su archivo y sin decir su número: sus pistas saldrían mezcladas (1, 1, 2, 2…). Se numeran
// por su nombre. Si las pistas no se repiten (la cara A y la cara B de un vinilo), es un solo disco y no se tocan
fun numerarDiscos(discos: List<Pair<Cancion, List<PistaVirtual>>>): List<Pair<Cancion, List<PistaVirtual>>> {
    val numeros = HashMap<Long, Int>()
    for (l in discos.filter { it.second.isNotEmpty() }.groupBy { (_, p) -> identidadAlbum(0, p[0].album, p[0].artistaAlbum, null) }.values) {
        val pistas = l.flatMap { it.second }
        if (l.size < 2 || pistas.any { it.disco > 0 } || pistas.distinctBy { it.pista }.size == pistas.size) continue
        // «CD10» después de «CD2»
        l.sortedBy { (c, _) -> (rutaLegible(c.ruta) ?: c.titulo).lowercase().replace(Regex("\\d+")) { it.value.padStart(12, '0') } }.forEachIndexed { i, (c, _) -> numeros[c.id] = i + 1 }
    }
    return if (numeros.isEmpty()) discos else discos.map { (c, p) -> c to (numeros[c.id]?.let { n -> p.map { it.copy(disco = n) } } ?: p) }
}

// Las hojas y los índices. Si el archivo tiene además su hoja aparte, manda ella: alguien la escribió, y se puede corregir
fun discosEnPistas(hojas: List<HojaGuardada>, indices: Collection<IndiceDeDisco>, canciones: Collection<Cancion>): List<Pair<Cancion, List<PistaVirtual>>> {
    val conHoja = unirCue(hojas, canciones)
    val ids = conHoja.filter { it.second.isNotEmpty() }.mapTo(HashSet()) { it.first.id }
    return numerarDiscos(conHoja.filter { it.first.id in ids } + unirIndices(indices.filter { it.id !in ids }, canciones))
}

fun discosDeCue(hojas: List<HojaGuardada>, indices: Collection<IndiceDeDisco>, canciones: Collection<Cancion>): List<DiscoDeCue> = discosEnPistas(hojas, indices, canciones).map { (archivo, pistas) ->
    DiscoDeCue(archivo, pistas.map { p ->
        UrisCanciones.registrarVirtual(p.id, archivo.id, archivo.uri)
        // Sin el ALBUM_ID del archivo: el álbum es el que dice la hoja
        archivo.copy(
            id = p.id, titulo = p.titulo, artista = p.artista, album = p.album, artistaAlbum = p.artistaAlbum, albumId = 0,
            pista = p.pista, disco = p.disco, duracionMs = p.duracionMs, tramo = p.tramo
        )
    })
}

// La biblioteca con cada disco cambiado por sus pistas, en el mismo lugar
fun conPistasDeCue(canciones: List<Cancion>, cue: List<DiscoDeCue>): List<Cancion> {
    if (cue.isEmpty()) return canciones
    val porArchivo = cue.associateBy { it.archivo.id }
    return canciones.flatMap { c -> porArchivo[c.id]?.pistas?.ifEmpty { null } ?: listOf(c) }
}

// ---------- Hacia Core y la cola ----------

const val EXTRA_TRAMO = "nepantla.tramo"

val MediaItem.tramoCue: TramoCue? get() = TramoCue.deTexto(mediaMetadata.extras?.getString(EXTRA_TRAMO))

// El trozo que toca Core va en la petición de la pista (campo `tramo`)
fun peticionConTramo(peticion: String, tramo: TramoCue?): String {
    if (tramo == null) return peticion
    return (runCatching { JSONObject(peticion) }.getOrNull() ?: JSONObject())
        .put("tramo", JSONObject().put("inicio", tramo.inicio).apply { tramo.fin?.let { put("fin", it) } }).toString()
}

// En la cola guardada, el uri de una pista virtual: con él no se confunde con el archivo entero
const val PREFIJO_CUE = "cue:"
