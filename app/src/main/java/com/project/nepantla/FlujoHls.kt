package com.project.nepantla

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

// ---------- HLS: la emisión en pedacitos (Andrew, 29 dic 2026) ----------
//
// La estación da una lista .m3u8 con los últimos segundos en archivos sueltos, y la renueva. Aquí se bajan en orden y sale un AAC o un MP3
// seguido, como el de cualquier otra estación: el motor no se entera. Escrito desde la RFC 8216 y las normas de MPEG-TS (ISO 13818-1) y de
// MP4 por fragmentos, sin mirar otro reproductor. No sabe de Android: se prueba en la PC.

internal class VarianteHls(val url: String, val ancho: Long, val soloAudio: Boolean)
internal class LlaveHls(val url: String, val iv: ByteArray?)
internal class TrozoHls(
    val numero: Long, val url: String, val segundos: Double, val titulo: String?, val rango: LongRange?, val llave: LlaveHls?, val inicio: InicioHls?
)
// Lo que va antes de los fragmentos de MP4: dice qué códec es
internal data class InicioHls(val url: String, val rango: LongRange?)
internal class ListaHls(val trozos: List<TrozoHls>, val objetivo: Double, val acabada: Boolean)

private const val NO_SE_ENTIENDE = "La estación usa un formato de HLS que Nepantla no sabe oír"
private fun mal(que: String): Nothing = throw ErrorRadio("$NO_SE_ENTIENDE ($que)", true)

// «BANDWIDTH=64000,CODECS="mp4a.40.2,avc1"»: las comas dentro de comillas no separan
internal fun atributosHls(t: String): Map<String, String> =
    Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""").findAll(t).associate { it.groupValues[1] to it.groupValues[2].trim('"') }

private fun juntar(base: String, relativo: String): String? = runCatching { URL(URL(base), relativo).toString() }.getOrNull()?.let(::enlaceDeRadio)

// La lista de calidades. Vacía: no es una de esas
internal fun variantesHls(texto: String, base: String): List<VarianteHls> {
    val lineas = texto.lines().map { it.trim() }
    // El audio puede ir aparte del video
    val aparte = lineas.filter { it.startsWith("#EXT-X-MEDIA:") }.map { atributosHls(it) }.filter { it["TYPE"] == "AUDIO" && it["URI"] != null }
        .sortedByDescending { it["DEFAULT"] == "YES" }.distinctBy { it["GROUP-ID"] }.associate { it["GROUP-ID"] to it["URI"] }
    return lineas.mapIndexedNotNull { i, l ->
        if (!l.startsWith("#EXT-X-STREAM-INF:")) return@mapIndexedNotNull null
        val a = atributosHls(l)
        val suyo = a["AUDIO"]?.let(aparte::get)
        val url = suyo ?: lineas.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return@mapIndexedNotNull null
        val codecs = a["CODECS"].orEmpty().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val conVideo = suyo == null && (a["RESOLUTION"] != null || codecs.any { c -> VIDEO.any(c::startsWith) })
        // Dice sus códecs y ninguno es AAC o MP3: no se podría oír
        if (codecs.isNotEmpty() && codecs.none { it.startsWith("mp4a") }) return@mapIndexedNotNull null
        VarianteHls(juntar(base, url) ?: return@mapIndexedNotNull null, a["BANDWIDTH"]?.toLongOrNull() ?: 0L, !conVideo)
    }
}

private val VIDEO = listOf("avc", "hvc", "hev", "av01", "vp0", "dvh")

// La de mejor sonido que no traiga video; si todas lo traen, la que menos gasta
internal fun mejorVariante(v: List<VarianteHls>): VarianteHls? =
    v.filter { it.soloAudio }.maxByOrNull { it.ancho } ?: v.minByOrNull { it.ancho }

internal fun listaHls(texto: String, base: String): ListaHls {
    var numero = 0L
    var objetivo = 6.0
    var acabada = false
    var segundos = 0.0
    var titulo: String? = null
    var rango: LongRange? = null
    // Un rango sin principio sigue donde acabó el anterior
    var sigue = 0L
    var llave: LlaveHls? = null
    var inicio: InicioHls? = null
    val trozos = mutableListOf<TrozoHls>()
    fun rangoDe(t: String): LongRange? {
        val largo = t.substringBefore('@').trim().toLongOrNull()?.takeIf { it > 0 } ?: return null
        val desde = t.substringAfter('@', "").trim().toLongOrNull() ?: sigue
        if (desde < 0 || desde > Long.MAX_VALUE - largo) return null
        sigue = desde + largo
        return desde until sigue
    }
    for (l in texto.lineSequence().map { it.trim() }) {
        val valor = l.substringAfter(':', "")
        when {
            l.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> numero = valor.toLongOrNull()?.takeIf { it >= 0 } ?: 0L
            l.startsWith("#EXT-X-TARGETDURATION:") -> objetivo = valor.toDoubleOrNull()?.takeIf { it in 0.5..120.0 } ?: objetivo
            l.startsWith("#EXT-X-ENDLIST") -> acabada = true
            l.startsWith("#EXTINF:") -> { segundos = valor.substringBefore(',').toDoubleOrNull() ?: 0.0; titulo = tituloHls(valor.substringAfter(',', "")) }
            l.startsWith("#EXT-X-BYTERANGE:") -> rango = rangoDe(valor)
            l.startsWith("#EXT-X-MAP:") -> atributosHls(valor).let { a -> inicio = a["URI"]?.let { juntar(base, it) }?.let { InicioHls(it, a["BYTERANGE"]?.let(::rangoDe)) } }
            l.startsWith("#EXT-X-KEY:") -> {
                val a = atributosHls(valor)
                llave = when (a["METHOD"]) {
                    null, "NONE" -> null
                    "AES-128" -> {
                        if ((a["KEYFORMAT"] ?: "identity") != "identity") mal("protegido")
                        LlaveHls(a["URI"]?.let { juntar(base, it) } ?: mal("sin llave"), a["IV"]?.let(::ivDe))
                    }
                    else -> mal("protegido")
                }
            }
            l.isEmpty() || l.startsWith("#") -> Unit
            else -> {
                juntar(base, l)?.let { trozos += TrozoHls(numero, it, segundos, titulo, rango, llave, inicio) }
                numero++; segundos = 0.0; titulo = null; rango = null
            }
        }
    }
    return ListaHls(trozos, objetivo, acabada)
}

private fun ivDe(t: String): ByteArray? {
    val h = t.removePrefix("0x").removePrefix("0X").padStart(32, '0')
    return if (h.length != 32) null else runCatching { ByteArray(16) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }.getOrNull()
}

// Lo que va tras la duración: a veces la canción («Artista - Canción», o title="…",artist="…"), y a veces cualquier cosa
internal fun tituloHls(t: String): String? {
    fun dato(n: String) = Regex("""(?i)\b$n="([^"]*)"""").find(t)?.groupValues?.get(1)?.trim()?.ifEmpty { null }
    val cancion = dato("title")
    if (cancion != null) return listOfNotNull(dato("artist"), cancion).joinToString(" - ")
    return t.trim().takeIf { " - " in it && "=\"" !in it && "://" !in it }
}

// `pedir`: baja eso entero, o ese pedazo. Lanza IOException si no pudo
internal class FlujoHls(
    texto: String, url: String, private val pedir: (String, LongRange?) -> ByteArray, private val cerrada: () -> Boolean, private val alTitulo: (String?) -> Unit
) : InputStream() {
    private val direccion: String
    private var lista: ListaHls
    private val pendientes = ArrayDeque<TrozoHls>()
    private var ultimo = -1L
    private var listo = ByteArray(0)
    private var pos = 0
    private val ts = AudioDeTs()
    private var mp4: Pair<InicioHls, AudioDeMp4>? = null
    private var llave: Pair<String, ByteArray>? = null
    private var titulo: String? = null
    private var fallos = 0

    // "aac" o "mp3", por lo que trae el primer trozo
    var extension = ""
        private set
    var kbps: Int? = null
        private set
    val finita: Boolean

    init {
        val calidades = variantesHls(texto, url)
        if (calidades.isEmpty() && texto.contains("#EXT-X-STREAM-INF:")) mal("otro códec")
        val elegida = mejorVariante(calidades)
        direccion = elegida?.url ?: url
        lista = listaHls(if (elegida == null) texto else textoDeRadio(pedir(direccion, null)), direccion)
        if (lista.trozos.isEmpty()) throw ErrorRadio("La lista no trae ninguna estación", !lista.acabada && elegida == null)
        finita = lista.acabada
        // En vivo se empieza tres trozos antes del final, como pide la norma: así siempre hay otro listo
        pendientes += if (finita) lista.trozos else lista.trozos.takeLast(3)
        val primero = pendientes.first()
        if (!cargar()) throw IOException("vacía")
        if (primero.segundos > 0.5) kbps = (listo.size * 8 / primero.segundos / 1000).toInt().takeIf { it in 8..10_000 }
    }

    override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (pos >= listo.size) if (!cargar()) return -1
        val n = minOf(len, listo.size - pos)
        listo.copyInto(b, off, pos, pos + n)
        pos += n
        return n
    }

    // El que sigue. false: no hay más
    private fun cargar(): Boolean {
        while (true) {
            if (cerrada()) throw IOException("cerrada")
            val t = pendientes.removeFirstOrNull()
            if (t == null) {
                if (lista.acabada) return false
                renovar()
                continue
            }
            ultimo = t.numero
            val audio = try {
                audioDe(t)
            } catch (e: ErrorRadio) {
                // Uno que ya se borró no es el fin de la estación
                if (e.motivo.startsWith(NO_SE_ENTIENDE) || ++fallos >= FALLOS) throw e
                continue
            } catch (e: IOException) {
                if (cerrada() || ++fallos >= FALLOS) throw e
                continue
            }
            if (audio.isEmpty()) { if (++fallos >= FALLOS) mal("sin audio"); continue }
            fallos = 0
            listo = audio
            pos = 0
            t.titulo?.takeIf { it != titulo }?.let { titulo = it; alTitulo(it) }
            return true
        }
    }

    // Espera a que la estación agregue algo a su lista
    private fun renovar() {
        val hasta = System.nanoTime() + TimeUnit.SECONDS.toNanos((lista.objetivo * 6).toLong().coerceAtLeast(20))
        var malas = 0
        while (true) {
            try {
                val nueva = listaHls(textoDeRadio(pedir(direccion, null)), direccion)
                malas = 0
                lista = nueva
                val nuevos = nueva.trozos.filter { it.numero > ultimo }
                if (nuevos.isNotEmpty()) {
                    // Nos quedamos muy atrás (o es una pausa larga de la red): se vuelve a lo que suena ahora
                    pendientes += if (nueva.acabada || nuevos.size <= 6) nuevos else nuevos.takeLast(3)
                    return
                }
                // La estación volvió a empezar a contar
                nueva.trozos.lastOrNull()?.let { if (it.numero < ultimo - 1) { pendientes += nueva.trozos.takeLast(3); return } }
                if (nueva.acabada) return
            } catch (e: IOException) {
                if (cerrada() || ++malas >= FALLOS) throw e
            }
            if (System.nanoTime() > hasta) throw IOException("la lista no avanza")
            esperar((lista.objetivo * 500).toLong().coerceIn(500, 5_000))
        }
    }

    private fun esperar(ms: Long) {
        val hasta = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms)
        while (System.nanoTime() < hasta) { if (cerrada()) throw IOException("cerrada"); Thread.sleep(50) }
    }

    private fun audioDe(t: TrozoHls): ByteArray {
        val datos = pedir(t.url, t.rango).let { if (t.llave == null) it else descifrar(it, t.llave, t.numero) }
        val (audio, es) = if (t.inicio != null) {
            val m = mp4?.takeIf { it.first == t.inicio }?.second ?: AudioDeMp4(pedir(t.inicio.url, t.inicio.rango)).also { mp4 = t.inicio to it }
            m.audio(datos) to "aac"
        } else {
            val desde = trasId3(datos)
            when {
                datos.size - desde < 4 -> ByteArray(0) to extension
                esTs(datos, desde) -> ts.audio(datos, desde) to ts.extension
                byte(datos, desde) == 0xff && byte(datos, desde + 1) and 0xf6 == 0xf0 -> datos.copyOfRange(desde, datos.size) to "aac"
                byte(datos, desde) == 0xff && byte(datos, desde + 1) and 0xe0 == 0xe0 -> datos.copyOfRange(desde, datos.size) to "mp3"
                else -> mal("otro contenedor")
            }
        }
        if (audio.isNotEmpty()) {
            // El motor ya abrió un formato: con otro hay que volver a conectarse
            if (extension.isNotEmpty() && es != extension) throw IOException("cambió de formato")
            extension = es
        }
        return audio
    }

    private fun descifrar(datos: ByteArray, l: LlaveHls, numero: Long): ByteArray {
        val k = llave?.takeIf { it.first == l.url }?.second ?: pedir(l.url, null).also { llave = l.url to it }
        if (k.size != 16) mal("la llave no sirve")
        val iv = l.iv ?: ByteArray(16) { i -> if (i < 8) 0 else (numero shr (8 * (15 - i))).toByte() }
        return try {
            Cipher.getInstance("AES/CBC/PKCS5Padding").run { init(Cipher.DECRYPT_MODE, SecretKeySpec(k, "AES"), IvParameterSpec(iv)); doFinal(datos) }
        } catch (e: java.security.GeneralSecurityException) {
            throw IOException("no se pudo descifrar", e)
        }
    }

    private companion object { const val FALLOS = 3 }
}

private fun byte(d: ByteArray, i: Int): Int = if (i in d.indices) d[i].toInt() and 0xff else 0
private fun corto(d: ByteArray, i: Int): Int = byte(d, i) shl 8 or byte(d, i + 1)
private fun entero(d: ByteArray, i: Int): Long = corto(d, i).toLong() shl 16 or corto(d, i + 2).toLong()

// El AAC suelto empieza con una etiqueta que dice a qué hora va
private fun trasId3(d: ByteArray): Int {
    var i = 0
    while (byte(d, i) == 'I'.code && byte(d, i + 1) == 'D'.code && byte(d, i + 2) == '3'.code) {
        val largo = (6..9).fold(0) { n, k -> n shl 7 or (byte(d, i + k) and 0x7f) }
        i += 10 + largo + if (byte(d, i + 5) and 0x10 != 0) 10 else 0
        if (i >= d.size) return d.size
    }
    return i
}

private const val PAQUETE = 188
private fun esTs(d: ByteArray, desde: Int) = byte(d, desde) == 0x47 && (d.size - desde < PAQUETE * 2 || byte(d, desde + PAQUETE) == 0x47)

// ---------- MPEG-TS: paquetes de 188 bytes con el audio y lo demás mezclado ----------
internal class AudioDeTs {
    private var pidTabla = -1
    private var pidAudio = -1
    var extension = ""
        private set

    fun audio(d: ByteArray, desde: Int = 0): ByteArray {
        val sale = ByteArrayOutputStream(d.size)
        var otro: Int? = null
        var i = desde
        while (i + PAQUETE <= d.size) {
            if (byte(d, i) != 0x47) { i++; continue }
            val fin = i + PAQUETE
            val pid = corto(d, i + 1) and 0x1fff
            val empieza = byte(d, i + 1) and 0x40 != 0
            val control = byte(d, i + 3) shr 4 and 3
            var p = i + 4
            if (control and 2 != 0) p += 1 + byte(d, p)
            i = fin
            if (control and 1 == 0 || p >= fin) continue
            when (pid) {
                0 -> if (empieza) seccion(d, p, fin, 0)?.let { (s, hasta) ->
                    var k = s + 8
                    while (k + 4 <= hasta) { if (corto(d, k) != 0) { pidTabla = corto(d, k + 2) and 0x1fff; break }; k += 4 }
                }
                pidTabla -> if (empieza) seccion(d, p, fin, 2)?.let { (s, hasta) ->
                    var k = s + 12 + (corto(d, s + 10) and 0xfff)
                    var hallado = -1
                    while (k + 5 <= hasta && hallado < 0) {
                        when (val tipo = byte(d, k)) {
                            0x0f -> { hallado = corto(d, k + 1) and 0x1fff; extension = "aac" }
                            0x03, 0x04 -> { hallado = corto(d, k + 1) and 0x1fff; extension = "mp3" }
                            0x11, 0x81, 0x87, 0x06 -> otro = tipo
                        }
                        k += 5 + (corto(d, k + 3) and 0xfff)
                    }
                    if (hallado >= 0) pidAudio = hallado
                }
                pidAudio -> {
                    // El principio de un tramo lleva su cabecera
                    if (empieza) { if (byte(d, p) != 0 || byte(d, p + 1) != 0 || byte(d, p + 2) != 1) continue; p += 9 + byte(d, p + 8) }
                    if (p < fin) sale.write(d, p, fin - p)
                }
            }
        }
        if (pidAudio < 0 && otro != null) mal("otro códec")
        return sale.toByteArray()
    }

    // Dónde empieza y acaba una tabla de este tipo, sin su suma de comprobación
    private fun seccion(d: ByteArray, p: Int, fin: Int, tipo: Int): Pair<Int, Int>? {
        val s = p + 1 + byte(d, p)
        if (s + 3 > fin || byte(d, s) != tipo) return null
        return s to minOf(fin, s + 3 + (corto(d, s + 1) and 0xfff) - 4)
    }
}

// ---------- MP4 por fragmentos: a cada trama de AAC se le pone su cabecera (ADTS) ----------
internal class AudioDeMp4(inicio: ByteArray) {
    private var pista = -1L
    private var perfil = 0
    private var frecuencia = 0
    private var canales = 0
    private var tamanoDeTodas = 0L

    init {
        for ((moov, finMoov) in cajas(inicio, 0, inicio.size, "moov")) {
            for ((trak, finTrak) in cajas(inicio, moov, finMoov, "trak")) {
                val id = cajas(inicio, trak, finTrak, "tkhd").firstOrNull()?.let { (t, _) -> entero(inicio, t + if (byte(inicio, t) == 1) 20 else 12) } ?: continue
                val stsd = cajas(inicio, trak, finTrak, "mdia").firstOrNull()?.let { (a, b) -> cajas(inicio, a, b, "minf").firstOrNull() }
                    ?.let { (a, b) -> cajas(inicio, a, b, "stbl").firstOrNull() }?.let { (a, b) -> cajas(inicio, a, b, "stsd").firstOrNull() } ?: continue
                val (mp4a, finMp4a) = cajas(inicio, stsd.first + 8, stsd.second, "mp4a").firstOrNull() ?: continue
                val (esds, finEsds) = cajas(inicio, mp4a + 28, finMp4a, "esds").firstOrNull() ?: continue
                configurar(inicio, esds + 4, finEsds)
                pista = id
                break
            }
            for ((mvex, fin) in cajas(inicio, moov, finMoov, "mvex")) for ((t, _) in cajas(inicio, mvex, fin, "trex"))
                if (entero(inicio, t + 4) == pista) tamanoDeTodas = entero(inicio, t + 16)
        }
        if (pista < 0) mal("otro códec")
    }

    // Los descriptores van uno dentro de otro; el 5 es la configuración del AAC
    private fun configurar(d: ByteArray, desde: Int, fin: Int) {
        var i = desde
        while (i < fin) {
            val clase = byte(d, i++)
            var largo = 0
            for (k in 0 until 4) { val b = byte(d, i++); largo = largo shl 7 or (b and 0x7f); if (b and 0x80 == 0) break }
            when (clase) {
                3 -> { val f = byte(d, i + 2); i += 3 + (if (f and 0x80 != 0) 2 else 0) + (if (f and 0x40 != 0) 1 + byte(d, i + 3) else 0) + (if (f and 0x20 != 0) 2 else 0) }
                4 -> i += 13
                5 -> { leerConfiguracion(d, i); return }
                else -> i += largo
            }
        }
        mal("otro códec")
    }

    private fun leerConfiguracion(d: ByteArray, desde: Int) {
        var bit = desde * 8
        fun bits(n: Int): Int { var v = 0; repeat(n) { v = v shl 1 or (byte(d, bit shr 3) shr (7 - (bit and 7)) and 1); bit++ }; return v }
        perfil = bits(5)
        frecuencia = bits(4)
        canales = bits(4)
        // HE-AAC: la cabecera dice lo de adentro, y el decodificador encuentra lo demás
        if (perfil == 5 || perfil == 29) { if (bits(4) == 15) bits(24); perfil = bits(5) }
        if (perfil !in 1..4 || frecuencia > 12 || canales !in 1..7) mal("otro códec")
    }

    fun audio(d: ByteArray): ByteArray {
        val sale = ByteArrayOutputStream(d.size)
        for ((moof, finMoof) in cajas(d, 0, d.size, "moof")) for ((traf, finTraf) in cajas(d, moof, finMoof, "traf")) {
            val (tfhd, _) = cajas(d, traf, finTraf, "tfhd").firstOrNull() ?: continue
            if (entero(d, tfhd + 4) != pista) continue
            val banderas = entero(d, tfhd).toInt() and 0xffffff
            var k = tfhd + 8 + (if (banderas and 1 != 0) 8 else 0) + (if (banderas and 2 != 0) 4 else 0) + (if (banderas and 8 != 0) 4 else 0)
            val deTodas = if (banderas and 0x10 != 0) entero(d, k) else tamanoDeTodas
            // Sin decir dónde, sigue donde acabó el anterior
            var dato = finMoof.toLong() + 8
            for ((trun, finTrun) in cajas(d, traf, finTraf, "trun")) {
                val b = entero(d, trun).toInt() and 0xffffff
                val cuantas = entero(d, trun + 4)
                k = trun + 8
                if (b and 1 != 0) { dato = moof - 8L + entero(d, k).toInt(); k += 4 }
                if (b and 4 != 0) k += 4
                val paso = 4 * Integer.bitCount(b and 0xf00)
                var n = 0L
                while (n < cuantas) {
                    val propio = b and 0x200 != 0
                    if (paso > 0 && k + paso > finTrun) break
                    val largo = if (propio) entero(d, k + if (b and 0x100 != 0) 4 else 0) else deTodas
                    if (largo <= 0 || largo > 8184 || dato < 0 || dato + largo > d.size) break
                    cabecera(sale, largo.toInt() + 7)
                    sale.write(d, dato.toInt(), largo.toInt())
                    dato += largo
                    k += paso
                    n++
                }
            }
        }
        return sale.toByteArray()
    }

    private fun cabecera(s: ByteArrayOutputStream, largo: Int) {
        s.write(0xff); s.write(0xf1)
        s.write(perfil - 1 shl 6 or (frecuencia shl 2) or (canales shr 2))
        s.write(canales and 3 shl 6 or (largo shr 11))
        s.write(largo shr 3 and 0xff)
        s.write(largo and 7 shl 5 or 0x1f); s.write(0xfc)
    }

    // Lo de adentro de cada caja con ese nombre: dónde empieza y dónde acaba
    private fun cajas(d: ByteArray, desde: Int, hasta: Int, nombre: String): List<Pair<Int, Int>> {
        val sale = mutableListOf<Pair<Int, Int>>()
        var i = desde
        while (i + 8 <= hasta) {
            val largo = entero(d, i)
            val fin = if (largo == 0L) hasta.toLong() else i + largo
            // De más de 4 GB no viene ninguna; una que se sale de la que la trae está cortada
            if (fin < i + 8 || fin > hasta) break
            if ((0..3).all { byte(d, i + 4 + it) == nombre[it].code }) sale += i + 8 to fin.toInt()
            i = fin.toInt()
        }
        return sale
    }
}
