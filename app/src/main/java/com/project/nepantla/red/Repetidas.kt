package com.project.nepantla.red

import java.text.Normalizer
import java.util.Base64
import kotlin.math.abs

// ---------- La misma canción en varios teléfonos ----------
//
// Se buscan por título, artista y duración, y se confirman con la huella de audio (o si son el mismo archivo). Sin huella
// todavía, se juntan igual, porque suena la de aquí; pero nunca se cambia una por otra sin estar seguros.
//
// - En el mismo álbum: sale una sola vez, aunque las etiquetas no estén escritas igual.
// - En otro álbum (un sencillo, un recopilatorio): salen las dos, para no dejar huecos, y cada una sabe que existe la otra.

// ----- La huella (Chromaprint) -----

object HuellaDeAudio {
    // Como la da el motor: comprimida y en base64. null = no se entiende
    fun leer(texto: String?): IntArray? {
        val b = runCatching { Base64.getUrlDecoder().decode(texto!!) }.getOrNull()?.takeIf { it.size > 4 } ?: return null
        val n = (b[1].toInt() and 0xFF shl 16) or (b[2].toInt() and 0xFF shl 8) or (b[3].toInt() and 0xFF)
        if (n !in 1..20_000) return null
        var bit = 32
        fun leerBits(k: Int): Int {
            var v = 0
            for (i in 0 until k) { val o = bit ushr 3; if (o >= b.size) return -1; v = v or ((b[o].toInt() ushr (bit and 7) and 1) shl i); bit++ }
            return v
        }
        // Las distancias entre los bits encendidos, de 3 en 3; un 0 termina cada valor
        val distancias = ArrayList<Int>(n * 6)
        var ceros = 0
        while (ceros < n) { val v = leerBits(3); if (v < 0) return null; distancias += v; if (v == 0) ceros++ }
        bit = (bit + 7) / 8 * 8
        // Las que no cabían, aparte
        for (i in distancias.indices) if (distancias[i] == 7) { val v = leerBits(5); if (v < 0) return null; distancias[i] = 7 + v }
        val salida = IntArray(n)
        var i = 0; var valor = 0; var ultimo = 0
        for (d in distancias) if (d == 0) { salida[i] = valor xor (if (i > 0) salida[i - 1] else 0); i++; valor = 0; ultimo = 0 } else { ultimo += d; if (ultimo > 32) return null; valor = valor or (1 shl (ultimo - 1)) }
        return salida
    }

    // De 0 a 1: qué parte de los bits coincide, con el mejor desfase. Dos canciones cualesquiera rondan 0.5
    fun parecido(a: IntArray, b: IntArray): Float {
        var mejor = 0f
        // Un codificador puede agregar silencio al principio: hasta unos 5 s
        for (d in -40..40) {
            val desde = maxOf(0, d); val hasta = minOf(a.size, b.size + d)
            if (hasta - desde < 40) continue
            var malos = 0
            for (i in desde until hasta) malos += Integer.bitCount(a[i] xor b[i - d])
            mejor = maxOf(mejor, 1f - malos / (32f * (hasta - desde)))
        }
        return mejor
    }

    const val IGUAL = 0.80f
    const val DISTINTA = 0.68f
}

// ----- La calidad -----

private val CON_PERDIDA = setOf("MP3", "AAC", "OGG", "Opus", "AC3", "M4A", "WMA", "Musepack", "Speex", "AMR")
val FichaBiblioteca.conPerdida: Boolean get() = formato in CON_PERDIDA || formato == null && extension in setOf("mp3", "aac", "ogg", "oga", "opus", "m4a")
private val FichaBiblioteca.bitsPorSegundo: Long get() = if (ficha.duracionMs > 0) tamano * 8_000 / ficha.duracionMs else 0

// Para comparar dos copias: DSD, después sin pérdida (por su resolución) y después con pérdida (por su tasa)
fun FichaBiblioteca.calidad(): Long = when {
    formato == "DSD" -> 3_000_000_000_000L + bitsPorSegundo
    !conPerdida -> 2_000_000_000_000L + frecuencia.coerceAtLeast(44_100).toLong() * (if (bits > 1) bits else 16)
    else -> bitsPorSegundo
}

// Entre dos con pérdida, una diferencia pequeña no es mejor
fun esMejor(a: FichaBiblioteca, b: FichaBiblioteca): Boolean =
    if (a.conPerdida && b.conPerdida) a.calidad() > b.calidad() * 5 / 4 else a.calidad() > b.calidad()

// «FLAC 24/96», «DSD», «MP3»
fun textoDeCalidad(f: FichaBiblioteca): String {
    val nombre = f.formato ?: f.extension?.uppercase() ?: "otra calidad"
    if (f.conPerdida || f.formato == "DSD" || f.bits <= 1 || f.frecuencia <= 0) return nombre
    val khz = if (f.frecuencia % 1000 == 0) "${f.frecuencia / 1000}" else String.format(java.util.Locale.US, "%.1f", f.frecuencia / 1000f)
    return "$nombre ${f.bits}/$khz"
}

// ----- Juntar -----

data class CopiaRemota(val telefono: String, val ficha: FichaBiblioteca)
// `segura`: comprobada (el mismo archivo, o la misma huella)
data class Copia(val remota: CopiaRemota, val segura: Boolean)

// Una canción de la lista. `propia` null = solo está en otros teléfonos; entonces `principal` es la que se muestra
class Junta(val propia: FichaBiblioteca?, val principal: CopiaRemota?, val copias: List<Copia>)

class PlanDeRepetidas(
    val juntas: List<Junta>,
    // Las que no salen en la lista, y la canción que ocupa su lugar
    val ocultas: Map<Pair<String, String>, Junta>,
    // De qué falta la huella para estar seguros: la de aquí y la del otro
    val dudosas: List<Pair<FichaBiblioteca, CopiaRemota>>,
    // Discos en un solo archivo que aquí ya están en canciones: tampoco salen, y no hay una canción que ocupe su lugar
    val discos: Set<Pair<String, String>> = emptySet()
)

private fun plano(t: String) = Normalizer.normalize(t, Normalizer.Form.NFKC).lowercase().trim().replace(ESPACIOS, " ")
private val ESPACIOS = Regex("\\s+")
private val INVITADO = Regex("""\s*[(\[]\s*(feat|ft|con|with)\b[^)\]]*[)\]]""")
private val OTROS_ARTISTAS = Regex("""\s*(,|;|/|&|\bfeat\b|\bft\b|\bx\b|\bcon\b|\by\b).*""")
private val DE_SENCILLO = Regex("""\s*-\s*(single|ep)$""")
private val ACENTOS = Regex("[\\u0300-\\u036f'’‘`´]")
private val SIGNOS = Regex("[^\\p{L}\\p{M}\\p{N}]+")

// Cada programa escribe las etiquetas a su modo: sin acentos ni signos se comparan igual. Solo signos («÷»): se dejan
private fun suelto(plano: String) =
    Normalizer.normalize(plano, Normalizer.Form.NFKD).replace(ACENTOS, "").replace(SIGNOS, " ").trim().ifEmpty { plano }

// «(2011 Remaster)», «- Remasterizado»… entre paréntesis o tras un guion. Un «en vivo» no es otra edición: es otra grabación
private const val OTRA_GRABACION = """(?![^()\[\]]*\b(live|en vivo|directo|demo|ac[uú]stic[ao]?|acoustic|instrumental|mix|remix|mono)\b)"""
private fun adorno(palabras: String) = Regex("""\s*[(\[]$OTRA_GRABACION[^()\[\]]*\b($palabras)[^()\[\]]*[)\]]|\s+-\s+$OTRA_GRABACION[^()\[\]]*\b($palabras)[^()\[\]]*$""")
private val DE_TITULO = adorno("""remaster|album version|versi[oó]n (?:del )?[aá]lbum|explicit|bonus track""")
private val DE_ALBUM = adorno("""remaster|deluxe|edition|edici[oó]n|expanded|anniversary|aniversario|bonus|explicit|(?:cd|dis[ck]|disco) ?\d""")
private val NUMERADO = Regex("""^(\d{1,3})\s*[-._)]\s*(?=\S)|^(0\d)\s+(?=\S)""")

internal fun claveDeTitulo(t: String) = plano(t).let { p -> suelto(p.replace(INVITADO, "").ifEmpty { p }) }
internal fun claveDeArtista(t: String) = plano(t).let { suelto(it.replace(OTROS_ARTISTAS, "").trim().ifEmpty { it }) }.removePrefix("the ")
internal fun claveDeAlbum(t: String) = plano(t).let { p -> p.replace(DE_SENCILLO, "").replace(DE_ALBUM, "").trim().ifEmpty { p } }.let(::suelto)

// Dentro del mismo álbum ya casi no hay dudas: tampoco cuentan el número escrito en el título ni la edición
private fun tituloEnAlbum(f: Ficha): String {
    val p = plano(f.titulo)
    val n = NUMERADO.find(p)?.takeIf { m -> f.pista > 0 && m.value.takeWhile(Char::isDigit).toInt() == f.pista }
    val sin = (if (n == null) p else p.substring(n.range.last + 1)).replace(DE_TITULO, "")
    return claveDeTitulo(sin.ifEmpty { p })
}

private const val DIFERENCIA_MS = 2_000L
private const val DIFERENCIA_EN_ALBUM_MS = 10_000L  // otra edición, con más o menos silencio al final
private const val DISCO_ENTERO_MS = 10 * 60_000L
private val SIN_ARTISTA = setOf("", "unknown", "<unknown>", "artista desconocido", "unknown artist")

// Lo que se compara de cada una, calculado una vez
private class Claves(val f: FichaBiblioteca) {
    val general = claveDeTitulo(f.ficha.titulo) + "\u0000" + claveDeArtista(f.ficha.artista)
    val album = claveDeAlbum(f.ficha.album)
    val enAlbum = album + "\u0000" + tituloEnAlbum(f.ficha)
    val artistas = listOfNotNull(f.ficha.artista, f.ficha.artistaAlbum).map(::claveDeArtista).filterTo(HashSet()) { it !in SIN_ARTISTA }
    fun mismoArtista(o: Claves) = artistas.isEmpty() || o.artistas.isEmpty() || artistas.any { it in o.artistas }
}

private fun mismaDuracion(a: FichaBiblioteca, b: FichaBiblioteca, margen: Long = DIFERENCIA_MS) = a.ficha.duracionMs > 0 && b.ficha.duracionMs > 0 && abs(a.ficha.duracionMs - b.ficha.duracionMs) <= margen
private fun mismoAlbum(a: FichaBiblioteca, b: FichaBiblioteca) = claveDeAlbum(a.ficha.album) == claveDeAlbum(b.ficha.album)
// null = alguna no dice su número. Sin disco es el primero
private fun mismaPista(a: Ficha, b: Ficha): Boolean? = if (a.pista <= 0 || b.pista <= 0) null else a.pista == b.pista && maxOf(a.disco, 1) == maxOf(b.disco, 1)

// `huella`: la de una canción, ya leída; `telefono` null = la de aquí
fun juntarRepetidas(propias: List<FichaBiblioteca>, remotas: List<CopiaRemota>, huella: (telefono: String?, f: FichaBiblioteca) -> IntArray?): PlanDeRepetidas {
    // null = suenan distinto; false = no se sabe; true = seguro
    fun suenaIgual(a: FichaBiblioteca, deA: String?, b: CopiaRemota): Boolean? {
        if (a.tamano > 0 && a.tamano == b.ficha.tamano && a.extension == b.ficha.extension) return true
        val (x, y) = (huella(deA, a) ?: return false) to (huella(b.telefono, b.ficha) ?: return false)
        val p = HuellaDeAudio.parecido(x, y)
        return if (p >= HuellaDeAudio.IGUAL) true else if (p < HuellaDeAudio.DISTINTA) null else false
    }

    // Con el mismo álbum y el mismo título (Claves.enAlbum). null = son otra cosa; true = además, seguro
    fun mismaEnAlbum(a: Claves, deA: String?, b: Claves, telefono: String): Boolean? {
        if (!a.mismoArtista(b)) return null
        val pista = mismaPista(a.f.ficha, b.f.ficha)
        val dura = when {
            mismaDuracion(a.f, b.f) -> true
            a.f.ficha.duracionMs <= 0 || b.f.ficha.duracionMs <= 0 -> pista != false
            else -> pista == true && mismaDuracion(a.f, b.f, DIFERENCIA_EN_ALBUM_MS)
        }
        if (!dura) return null
        // Otra masterización puede dar otra huella: si además es la misma pista, sigue siendo la misma canción
        return suenaIgual(a.f, deA, CopiaRemota(telefono, b.f)) ?: if (pista == true) false else null
    }

    val aqui = propias.map(::Claves)
    val deAqui = aqui.groupBy { it.general }
    val deAquiEnAlbum = aqui.filter { it.album.isNotEmpty() }.groupBy { it.enAlbum }
    val porAlbum = aqui.filter { it.album.isNotEmpty() }.groupBy { it.album }
    val copias = HashMap<String, ArrayList<Copia>>()                 // por id de aquí
    val lugar = HashMap<Pair<String, String>, String>()              // la remota → la de aquí que ocupa su lugar
    val dudosas = ArrayList<Pair<FichaBiblioteca, CopiaRemota>>()
    val solas = ArrayList<Pair<CopiaRemota, Claves>>()
    val discos = HashSet<Pair<String, String>>()

    // El disco en un solo archivo, y aquí está en canciones: ninguna se llama como él, pero juntas duran lo mismo
    fun esDiscoDeAqui(c: Claves): Boolean {
        val ms = c.f.ficha.duracionMs
        if (ms < DISCO_ENTERO_MS) return false
        val pistas = porAlbum[c.album].orEmpty().filter { it.f.ficha.duracionMs in 1..ms * 9 / 10 && it.mismoArtista(c) }
        fun suman(l: List<Claves>) = l.size >= 2 && abs(l.sumOf { it.f.ficha.duracionMs } - ms) <= 15_000 + ms / 100
        return suman(pistas) || pistas.groupBy { it.f.ficha.disco }.values.any(::suman)
    }

    for (r in remotas) {
        val c = Claves(r.ficha)
        val delAlbum = deAquiEnAlbum[c.enAlbum].orEmpty().mapNotNull { p -> mismaEnAlbum(p, null, c, r.telefono)?.let { p.f to it } }
        val ya = delAlbum.mapTo(HashSet()) { it.first.id }
        val otras = deAqui[c.general].orEmpty().filter { it.f.id !in ya && it.enAlbum != c.enAlbum && mismaDuracion(it.f, r.ficha) }.mapNotNull { p -> suenaIgual(p.f, null, r)?.let { p.f to it } }
        for ((p, segura) in delAlbum + otras) {
            copias.getOrPut(p.id) { ArrayList() } += Copia(r, segura)
            if (!segura) dudosas += p to r
        }
        val gemela = delAlbum.minByOrNull { (p, segura) -> (if (segura) 0 else 10_000) + abs(p.ficha.duracionMs - r.ficha.ficha.duracionMs) }?.first
        if (gemela != null) lugar[r.telefono to r.ficha.id] = gemela.id
        else if (esDiscoDeAqui(c)) discos += r.telefono to r.ficha.id
        else solas += r to c
    }

    // Las que no están aquí, repetidas entre varios teléfonos: se muestra la mejor. Dentro de un mismo teléfono no se toca nada
    class Grupo(val copias: ArrayList<CopiaRemota>, val claves: Claves)
    val grupos = ArrayList<Grupo>()
    if (solas.mapTo(HashSet()) { it.first.telefono }.size < 2) solas.forEach { (r, c) -> grupos += Grupo(arrayListOf(r), c) } else {
        val porClave = HashMap<String, ArrayList<Grupo>>()
        for ((r, c) in solas) {
            val cerca = porClave.getOrPut(c.enAlbum) { ArrayList() }
            val g = cerca.firstOrNull { g -> g.copias.none { it.telefono == r.telefono } && mismaEnAlbum(g.claves, g.copias[0].telefono, c, r.telefono) != null }
            if (g != null) g.copias += r else Grupo(arrayListOf(r), c).let { grupos += it; cerca += it }
        }
    }

    val ocultas = HashMap<Pair<String, String>, Junta>()
    val juntasDeAqui = propias.map { p -> Junta(p, null, copias[p.id].orEmpty()) }
    val porId = juntasDeAqui.associateBy { it.propia!!.id }
    for ((remota, id) in lugar) ocultas[remota] = porId.getValue(id)
    val juntasRemotas = grupos.map { g ->
        val principal = g.copias.reduce { a, b -> if (esMejor(b.ficha, a.ficha)) b else a }
        Junta(null, principal, g.copias.map { Copia(it, it === principal || suenaIgual(principal.ficha, principal.telefono, it) == true) })
            .also { j -> g.copias.forEach { if (it !== principal) ocultas[it.telefono to it.ficha.id] = j } }
    }
    return PlanDeRepetidas(juntasDeAqui + juntasRemotas, ocultas, dudosas, discos)
}

// ----- Cuál suena -----

// null = la de aquí. Solo entre las que están conectadas ahora
fun elegirCopia(j: Junta, conectados: Set<String>, bluetooth: Boolean, preferirMejor: Boolean): CopiaRemota? {
    val hay = j.copias.filter { it.remota.telefono in conectados }
    fun mejor(l: List<Copia>) = l.map { it.remota }.reduceOrNull { a, b -> if (esMejor(b.ficha, a.ficha)) b else a }
    if (j.propia != null) return if (preferirMejor) mejor(hay.filter { it.segura })?.takeIf { esMejor(it.ficha, j.propia) } else null
    val seguras = hay.filter { it.segura }
    // Por Bluetooth se vuelve a comprimir: la más ligera llega antes y suena igual
    return if (bluetooth && !preferirMejor) seguras.minByOrNull { it.remota.ficha.tamano.takeIf { t -> t > 0 } ?: Long.MAX_VALUE }?.remota else mejor(seguras) ?: j.principal
}

// La copia mejor que la de aquí, para decir «disponible en FLAC»
fun mejorDisponible(j: Junta, conectados: Set<String>): CopiaRemota? {
    val propia = j.propia ?: return null
    return j.copias.filter { it.remota.telefono in conectados && (it.segura || mismoAlbum(propia, it.remota.ficha)) && esMejor(it.remota.ficha, propia) }
        .map { it.remota }.reduceOrNull { a, b -> if (esMejor(b.ficha, a.ficha)) b else a }
}

// El álbum de otro teléfono que aquí ya existe: sus canciones que faltan van con él. (teléfono, álbum de allá) → álbum de aquí
fun albumesDeAqui(plan: PlanDeRepetidas): Map<Pair<String, String>, String> {
    val votos = HashMap<Pair<String, String>, HashMap<String, Int>>()
    for ((remota, j) in plan.ocultas) {
        val aqui = j.propia?.album ?: continue
        val alla = j.copias.firstOrNull { it.remota.telefono == remota.first && it.remota.ficha.id == remota.second }?.remota?.ficha?.album ?: continue
        votos.getOrPut(remota.first to alla) { HashMap() }.merge(aqui, 1, Int::plus)
    }
    val salida = votos.mapValuesTo(HashMap()) { (_, v) -> v.maxByOrNull { it.value }!!.key }
    // Sin ninguna canción en común, por el nombre y el artista, si aquí hay uno solo así
    fun nombre(f: FichaBiblioteca) = claveDeAlbum(f.ficha.album).takeIf { it.isNotEmpty() }?.let { it to claveDeArtista(f.ficha.artistaAlbum ?: f.ficha.artista) }
    val porNombre = plan.juntas.mapNotNull { it.propia }.filter { it.album != null }.groupBy(::nombre).mapValues { (_, l) -> l.mapTo(HashSet()) { it.album!! } }
    for (j in plan.juntas) {
        val r = j.principal ?: continue
        val k = r.telefono to (r.ficha.album ?: continue)
        if (k !in salida) nombre(r.ficha)?.let { porNombre[it] }?.singleOrNull()?.let { salida[k] = it }
    }
    return salida
}
