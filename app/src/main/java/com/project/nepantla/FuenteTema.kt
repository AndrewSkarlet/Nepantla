package com.project.nepantla

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// ---------- La fuente propia de un tema ----------
//
// Una fuente la abre código de Android escrito en C++, y esta puede venir de cualquiera. Por eso no se guarda la que llega: se
// revisa y se arma otra solo con las tablas que hacen falta para dibujar letras. Sin lo demás (dibujos, SVG, datos sueltos) hay
// menos dónde esconder algo. No es una garantía: por eso además se quita sola si la app no logra abrir con ella (TemasUsuario).
//
// En el tema va su huella (SHA-256), y el archivo se llama igual: así no puede señalar a otro archivo del teléfono.

const val MAXIMO_FUENTE = 5_000_000
private const val MAXIMO_PAQUETE = MAXIMO_FUENTE + 1_000_000
private const val ENTRADA_TEMA = "tema.css"
private const val ENTRADA_FUENTE = "fuente.ttf"
private const val MAXIMO_ENTRADAS = 8

private val HUELLA = Regex("[0-9a-f]{64}")
fun esHuella(t: String): Boolean = HUELLA.matches(t)
fun huellaDe(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

private val OBLIGATORIAS = listOf("cmap", "head", "hhea", "hmtx", "maxp")
private val PERMITIDAS = OBLIGATORIAS + listOf("name", "OS/2", "post", "glyf", "loca", "CFF ", "GSUB", "GPOS", "GDEF", "kern", "cvt ", "fpgm", "prep")

sealed interface LecturaFuente {
    class Bien(val datos: ByteArray) : LecturaFuente
    class Mal(val porQue: String) : LecturaFuente
}

private fun ByteArray.u16(i: Int) = (this[i].toInt() and 0xFF shl 8) or (this[i + 1].toInt() and 0xFF)
private fun ByteArray.u32(i: Int) = (u16(i).toLong() shl 16) or u16(i + 2).toLong()

fun revisarFuente(b: ByteArray): LecturaFuente {
    fun mal(t: String) = LecturaFuente.Mal(t)
    val noEs = mal("Ese archivo no es una fuente .ttf u .otf")
    val danada = mal("Esa fuente está dañada o incompleta")
    if (b.size > MAXIMO_FUENTE) return mal("Esa fuente pesa demasiado: el tope es de ${MAXIMO_FUENTE / 1_000_000} MB")
    if (b.size < 12) return noEs
    val firma = b.u32(0)
    if (firma == 0x74746366L) return mal("Ese archivo trae varias fuentes juntas (.ttc). Usa una sola, en .ttf u .otf")
    if (firma == 0x774F4646L || firma == 0x774F4632L) return mal("Esa fuente es para páginas web (.woff). Usa la versión .ttf u .otf")
    if (firma != 0x00010000L && firma != 0x74727565L && firma != 0x4F54544FL) return noEs
    val cuantas = b.u16(4)
    if (cuantas !in 1..64 || 12 + cuantas * 16 > b.size) return danada

    // Nombre → dónde empieza y cuánto mide
    val tablas = HashMap<String, Pair<Int, Int>>()
    for (i in 0 until cuantas) {
        val f = 12 + i * 16
        val nombre = String(b, f, 4, Charsets.ISO_8859_1)
        val desde = b.u32(f + 8)
        val largo = b.u32(f + 12)
        if (desde + largo > b.size) return danada
        if (nombre in PERMITIDAS && tablas.put(nombre, desde.toInt() to largo.toInt()) != null) return danada
    }
    fun largo(t: String) = tablas[t]?.second ?: 0
    fun desde(t: String) = tablas.getValue(t).first
    if (OBLIGATORIAS.any { it !in tablas } || largo("head") < 54 || largo("hhea") < 36 || largo("maxp") < 6 || largo("cmap") < 4) return danada
    val head = desde("head")
    if (b.u32(head + 12) != 0x5F0F3CF5L || b.u16(head + 18) !in 16..16_384) return danada
    val letras = b.u16(desde("maxp") + 4)
    val anchos = b.u16(desde("hhea") + 34)
    if (letras == 0 || anchos !in 1..letras || largo("hmtx") < anchos * 4 + (letras - anchos) * 2) return danada
    val conGlyf = "glyf" in tablas && "loca" in tablas
    // Las de solo dibujos (emojis) no traen contornos
    if (!conGlyf && "CFF " !in tablas) return mal("Esa fuente no trae letras que Nepantla pueda usar")
    if (conGlyf) {
        val formato = b.u16(head + 50)
        if (formato > 1 || largo("loca").toLong() < (letras + 1L) * (if (formato == 0) 2 else 4)) return danada
        val loca = desde("loca")
        var antes = 0L
        for (i in 0..letras) {
            val v = if (formato == 0) b.u16(loca + i * 2) * 2L else b.u32(loca + i * 4)
            if (v < antes || v > largo("glyf")) return danada
            antes = v
        }
    }

    val orden = tablas.keys.sorted()
    // Dos tablas que señalan a los mismos datos harían crecer la copia
    if (orden.sumOf { (largo(it) + 3L) / 4 * 4 } + 12 + orden.size * 16 > MAXIMO_FUENTE + 2_000L) return danada
    val salida = ByteArrayOutputStream(b.size)
    fun w16(v: Int) { salida.write(v ushr 8); salida.write(v) }
    fun w32(v: Long) { w16((v ushr 16).toInt() and 0xFFFF); w16(v.toInt() and 0xFFFF) }
    val potencia = 31 - Integer.numberOfLeadingZeros(orden.size)
    w32(if (conGlyf) 0x00010000L else 0x4F54544FL)
    w16(orden.size); w16(16 shl potencia); w16(potencia); w16(orden.size * 16 - (16 shl potencia))
    var sitio = 12 + orden.size * 16
    for (t in orden) {
        var suma = 0L
        for (i in 0 until largo(t)) suma += (b[desde(t) + i].toLong() and 0xFF) shl (24 - i % 4 * 8)
        salida.write(t.toByteArray(Charsets.ISO_8859_1))
        w32(suma and 0xFFFFFFFFL); w32(sitio.toLong()); w32(largo(t).toLong())
        sitio += (largo(t) + 3) / 4 * 4
    }
    for (t in orden) {
        salida.write(b, desde(t), largo(t))
        repeat((4 - largo(t) % 4) % 4) { salida.write(0) }
    }
    return LecturaFuente.Bien(salida.toByteArray())
}

// ---------- El archivo .neptema ----------
//
// Sin fuente es su texto. Con ella, un ZIP con el texto y la fuente.

class PaqueteTema(val texto: String, val fuente: ByteArray?)

fun escribirPaquete(salida: OutputStream, texto: String, fuente: ByteArray?) {
    if (fuente == null) { salida.write(texto.toByteArray()); return }
    ZipOutputStream(salida).use { z ->
        for ((nombre, datos) in listOf(ENTRADA_TEMA to texto.toByteArray(), ENTRADA_FUENTE to fuente)) { z.putNextEntry(ZipEntry(nombre)); z.write(datos); z.closeEntry() }
    }
}

// null = no es un tema, o es demasiado grande
fun leerPaquete(b: ByteArray): PaqueteTema? {
    // Cuatro bytes por letra como mucho
    if (b.size < 4 || b.u32(0) != 0x504B0304L) return if (b.size > MAXIMO_TEMA * 4) null else PaqueteTema(b.toString(Charsets.UTF_8), null)
    var texto: String? = null
    var fuente: ByteArray? = null
    try {
        ZipInputStream(ByteArrayInputStream(b)).use { z ->
            // Solo se descomprime lo que se conoce, y nunca más de su tope: un ZIP chico puede traer gigas
            for (i in 0 until MAXIMO_ENTRADAS) {
                val e = z.nextEntry ?: break
                when (e.name) {
                    ENTRADA_TEMA -> texto = leerHasta(z, MAXIMO_TEMA * 4)?.toString(Charsets.UTF_8) ?: return null
                    ENTRADA_FUENTE -> fuente = leerHasta(z, MAXIMO_FUENTE) ?: return null
                    // Pasar a la siguiente obligaría a descomprimirla entera
                    else -> return null
                }
            }
        }
    } catch (e: IOException) { return null } catch (e: IllegalArgumentException) { return null }
    return texto?.let { PaqueteTema(it, fuente) }
}

// null = pasa de `maximo`
fun leerHasta(e: java.io.InputStream, maximo: Int): ByteArray? {
    val s = ByteArrayOutputStream()
    val trozo = ByteArray(8_192)
    while (true) {
        val n = e.read(trozo)
        if (n < 0) return s.toByteArray()
        if (s.size() + n > maximo) return null
        s.write(trozo, 0, n)
    }
}

fun leerPaquete(e: java.io.InputStream): PaqueteTema? = leerHasta(e, MAXIMO_PAQUETE)?.let { leerPaquete(it) }
