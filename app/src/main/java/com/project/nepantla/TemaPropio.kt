package com.project.nepantla

import kotlin.math.pow

// ---------- Temas hechos por cualquiera (.neptema) ----------
//
// Un .neptema es texto con la forma del CSS: partes de la app y sus propiedades. Aquí va lo que no toca Android (con pruebas en
// TemaPropioTest): leerlo, escribirlo y sacar de él colores que se puedan leer. El formato, en docs/FORMATO_NEPTEMA.md.
//
// El archivo puede venir de cualquiera: solo se aceptan colores, números y nombres de una lista. No hay enlaces, imágenes ni código,
// y lo que no se conoce se salta y se avisa.

const val EXTENSION_TEMA = ".neptema"
const val VERSION_TEMA = 1
// De sobra para uno escrito a mano; más grande, se eligió otro archivo por error
internal const val MAXIMO_TEMA = 64_000
private const val MAXIMO_NOMBRE_TEMA = 40
private const val MAXIMO_COLORES_DEGRADADO = 4

enum class LetraTema(val clave: String, val titulo: String) {
    SISTEMA("sistema", "Sistema"), SERIFA("serifa", "Serifa"), MAQUINA("maquina", "Máquina"), CURSIVA("cursiva", "Cursiva")
}

// Colores 0xFFRRGGBB; null (o vacío): el que ya tendría la app. `fondo`: uno, o varios de arriba abajo
data class PaletaTema(
    val acento: Int? = null, val secundario: Int? = null, val terciario: Int? = null,
    val fondo: List<Int> = emptyList(), val tarjetas: Int? = null, val texto: Int? = null
) {
    val tieneSuperficies: Boolean get() = fondo.isNotEmpty() || tarjetas != null || texto != null
}

data class TemaPropio(
    val nombre: String, val autor: String = "",
    // Los acentos de los dos modos; `noche` y `dia` mandan sobre él
    val color: PaletaTema = PaletaTema(), val noche: PaletaTema = PaletaTema(), val dia: PaletaTema = PaletaTema(),
    val letra: LetraTema? = null, val tamano: Int? = null, val esquinas: Int? = null, val velo: Int? = null, val desenfoque: Int? = null
) {
    fun paleta(oscuro: Boolean): PaletaTema = (if (oscuro) noche else dia).let {
        it.copy(acento = it.acento ?: color.acento, secundario = it.secundario ?: color.secundario, terciario = it.terciario ?: color.terciario)
    }

    // Dos con el mismo nombre son el mismo: abrir uno otra vez lo actualiza
    val clave: String get() = nombre.lowercase()

    fun aTexto(): String = buildString {
        fun bloque(nombre: String, vararg valores: Pair<String, String?>) {
            val hay = valores.filter { it.second != null }
            if (hay.isNotEmpty()) append(nombre).append(" {\n").append(hay.joinToString("") { (k, v) -> "  $k: $v;\n" }).append("}\n")
        }
        fun paleta(nombre: String, p: PaletaTema) = bloque(
            nombre, "acento" to p.acento?.let(::hexDe), "secundario" to p.secundario?.let(::hexDe), "terciario" to p.terciario?.let(::hexDe),
            "fondo" to p.fondo.map(::hexDe).let { l -> if (l.size > 1) "degradado(${l.joinToString(", ")})" else l.firstOrNull() },
            "tarjetas" to p.tarjetas?.let(::hexDe), "texto" to p.texto?.let(::hexDe)
        )
        bloque("tema", "version" to "$VERSION_TEMA", "nombre" to "\"${limpiarNombreTema(nombre)}\"", "autor" to limpiarNombreTema(autor).ifEmpty { null }?.let { "\"$it\"" })
        paleta("color", color)
        paleta("noche", noche)
        paleta("dia", dia)
        bloque("letra", "tipo" to letra?.clave, "tamano" to tamano?.let { "$it%" })
        bloque("formas", "esquinas" to esquinas?.toString())
        bloque("portada", "velo" to velo?.let { "$it%" }, "desenfoque" to desenfoque?.toString())
    }
}

fun hexDe(c: Int): String = "#%06X".format(java.util.Locale.ROOT, c and 0xFFFFFF)

// #RGB o #RRGGBB; null = no es un color
fun colorDeHex(t: String): Int? {
    val h = t.trim().removePrefix("#")
    if (h.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
    val largo = when (h.length) { 3 -> h.map { "$it$it" }.joinToString(""); 6 -> h; else -> return null }
    return largo.toInt(16) or (0xFF shl 24)
}

// Sin saltos, marcas que voltean el texto ni comillas: el nombre sale en la pantalla y en el archivo
fun limpiarNombreTema(t: String): String {
    val limpio = t.filter { c ->
        c != '"' && c != '\\' && c.category !in setOf(CharCategory.CONTROL, CharCategory.FORMAT, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR)
    }.trim().take(MAXIMO_NOMBRE_TEMA)
    // Un emoji cortado a la mitad
    return (if (limpio.lastOrNull()?.isHighSurrogate() == true) limpio.dropLast(1) else limpio).trim()
}

// ---------- Leerlo ----------

sealed interface LecturaTema {
    // `saltado`: lo que esta versión no conoce o no entiende
    class Bien(val tema: TemaPropio, val saltado: List<String>) : LecturaTema
    class Mal(val porQue: String) : LecturaTema
}

private class Tropiezo(val linea: Int, mensaje: String) : Exception(mensaje)

fun leerTema(texto: String): LecturaTema {
    if (texto.length > MAXIMO_TEMA) return LecturaTema.Mal("Ese archivo es demasiado grande para ser un tema")
    val bloques = try { bloquesDe(texto.removePrefix("\uFEFF")) } catch (e: Tropiezo) { return LecturaTema.Mal("Línea ${e.linea}: ${e.message}") }
    val datos = bloques.filter { it.first == "tema" }.flatMap { it.second }.toMap()
    if (datos.isEmpty()) return LecturaTema.Mal("Ese archivo no es un tema de Nepantla")
    val version = datos["version"]?.toIntOrNull() ?: return LecturaTema.Mal("Al tema le falta su versión: «version: $VERSION_TEMA;»")
    if (version > VERSION_TEMA) return LecturaTema.Mal("Ese tema es de una versión más nueva de Nepantla. Actualiza la app y vuelve a intentarlo")

    var t = TemaPropio(limpiarNombreTema(datos["nombre"].orEmpty()).ifEmpty { "Tema sin nombre" }, limpiarNombreTema(datos["autor"].orEmpty()))
    val saltado = LinkedHashSet<String>()
    for ((parte, valores) in bloques) for ((propiedad, valor) in valores) {
        val nuevo: TemaPropio? = when (parte) {
            "tema" -> if (propiedad in setOf("version", "nombre", "autor")) t else null
            "color" -> if (propiedad in setOf("acento", "secundario", "terciario")) conColor(t.color, propiedad, valor)?.let { t.copy(color = it) } else null
            "noche" -> conColor(t.noche, propiedad, valor)?.let { t.copy(noche = it) }
            "dia", "día" -> conColor(t.dia, propiedad, valor)?.let { t.copy(dia = it) }
            "letra" -> when (propiedad) {
                "tipo" -> LetraTema.entries.firstOrNull { it.clave == valor.lowercase() }?.let { t.copy(letra = it) }
                "tamano", "tamaño" -> numero(valor, TAMANOS_TEMA)?.let { t.copy(tamano = it) }
                else -> null
            }
            "formas" -> if (propiedad == "esquinas") numero(valor, ESQUINAS_TEMA)?.let { t.copy(esquinas = it) } else null
            "portada" -> when (propiedad) {
                "velo" -> numero(valor, VELOS_TEMA)?.let { t.copy(velo = it) }
                "desenfoque" -> numero(valor, DESENFOQUES_TEMA)?.let { t.copy(desenfoque = it) }
                else -> null
            }
            else -> null
        }
        if (nuevo != null) t = nuevo else limpiarNombreTema("$parte › $propiedad").let(saltado::add)
    }
    return LecturaTema.Bien(t, saltado.toList())
}

val TAMANOS_TEMA = 90..115
val ESQUINAS_TEMA = 0..32
val VELOS_TEMA = 40..95
val DESENFOQUES_TEMA = 0..100

// Fuera de los límites, el más cercano. Admite «24», «24dp», «24px» y «24%»
private fun numero(v: String, limites: IntRange): Int? =
    Regex("""(-?\d{1,6})(?:\.\d{1,6})?\s*(?:%|dp|px)?""").matchEntire(v.lowercase())?.groupValues?.get(1)?.toInt()?.coerceIn(limites.first, limites.last)

private fun conColor(p: PaletaTema, propiedad: String, valor: String): PaletaTema? {
    if (propiedad == "fondo") {
        val colores = Regex("""(?i)degradado\s*\(([^()]*)\)""").matchEntire(valor)?.groupValues?.get(1)?.split(',') ?: listOf(valor)
        if (colores.size > MAXIMO_COLORES_DEGRADADO) return null
        val leidos = colores.mapNotNull(::colorConGato)
        return if (leidos.size == colores.size) p.copy(fondo = leidos) else null
    }
    val c = colorConGato(valor) ?: return null
    return when (propiedad) {
        "acento" -> p.copy(acento = c)
        "secundario" -> p.copy(secundario = c)
        "terciario" -> p.copy(terciario = c)
        "tarjetas" -> p.copy(tarjetas = c)
        "texto" -> p.copy(texto = c)
        else -> null
    }
}

private fun colorConGato(t: String): Int? = t.trim().takeIf { it.startsWith("#") }?.let(::colorDeHex)

// «parte { propiedad: valor; … }», sin nada dentro de otra cosa. De una pasada: un archivo hecho a propósito no la alarga
private fun bloquesDe(texto: String): List<Pair<String, List<Pair<String, String>>>> {
    var i = 0
    var linea = 1
    fun avanzar(): Char = texto[i++].also { if (it == '\n') linea++ }
    // Hasta uno de `finales`, que también se consume. Los comentarios se saltan y lo que va entre comillas se deja como está
    fun hasta(finales: String): Pair<String, Char?> {
        val s = StringBuilder()
        while (i < texto.length) {
            if (texto.startsWith("/*", i)) {
                val desde = linea
                val fin = texto.indexOf("*/", i + 2)
                if (fin < 0) throw Tropiezo(desde, "un comentario no se cierra con */")
                while (i < fin + 2) avanzar()
                s.append(' ')
                continue
            }
            val c = avanzar()
            if (c == '"') {
                val desde = linea
                while (true) {
                    if (i >= texto.length) throw Tropiezo(desde, "faltan unas comillas para cerrar")
                    val d = avanzar()
                    if (d == '"') break
                    if (d == '\n') throw Tropiezo(desde, "faltan unas comillas para cerrar")
                    s.append(d)
                }
                continue
            }
            if (c in finales) return s.toString().trim() to c
            s.append(c)
        }
        return s.toString().trim() to null
    }

    val bloques = mutableListOf<Pair<String, List<Pair<String, String>>>>()
    while (true) {
        val (parte, abre) = hasta("{}")
        if (abre == null) { if (parte.isEmpty()) return bloques else throw Tropiezo(linea, "falta un «{»") }
        if (abre == '}') throw Tropiezo(linea, "sobra un «}»")
        val valores = mutableListOf<Pair<String, String>>()
        while (true) {
            val (propiedad, dos) = hasta(":;{}")
            if (dos == '}' && propiedad.isEmpty()) break
            if (dos == ';' && propiedad.isEmpty()) continue
            if (dos == null) throw Tropiezo(linea, "falta un «}»")
            if (dos != ':') throw Tropiezo(linea, "falta «:» después de «${limpiarNombreTema(propiedad)}»")
            val (valor, fin) = hasta(";{}")
            if (fin == null) throw Tropiezo(linea, "falta un «}»")
            if (fin == '{') throw Tropiezo(linea, "falta un «;» o un «}» antes de «{»")
            valores += propiedad.lowercase() to valor
            if (fin == '}') break
        }
        bloques += parte.lowercase() to valores
    }
}

// ---------- Que siempre se pueda leer ----------

private fun canal(c: Int, corrimiento: Int) = c shr corrimiento and 0xFF

internal fun luzDe(c: Int): Double {
    fun lineal(v: Int) = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
    return 0.2126 * lineal(canal(c, 16)) + 0.7152 * lineal(canal(c, 8)) + 0.0722 * lineal(canal(c, 0))
}

// El de WCAG: de 1 (iguales) a 21 (negro y blanco)
internal fun contraste(a: Int, b: Int): Double { val (x, y) = luzDe(a) to luzDe(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

internal fun mezclar(a: Int, b: Int, cuanto: Double): Int {
    fun m(s: Int) = (canal(a, s) + (canal(b, s) - canal(a, s)) * cuanto).toInt().coerceIn(0, 255) shl s
    return (0xFF shl 24) or m(16) or m(8) or m(0)
}

internal const val BLANCO = -1
internal const val NEGRO = 0xFF shl 24
// WCAG: para texto normal, y para lo grande y los íconos
internal const val CONTRASTE_TEXTO = 4.5
internal const val CONTRASTE_ACENTO = 3.0
// La app decide si está de noche por qué tan claro es su fondo: uno que se saliera de aquí la confundiría, y ningún texto se leería
private const val LUZ_MAXIMA_NOCHE = 0.10
private const val LUZ_MINIMA_DIA = 0.70
private const val LUZ_MINIMA_TEXTO_NOCHE = 0.52
private const val LUZ_MAXIMA_TEXTO_DIA = 0.45

private inline fun acercar(c: Int, a: Int, bien: (Int) -> Boolean): Int {
    for (paso in 0..20) { val n = mezclar(c, a, paso / 20.0); if (bien(n)) return n }
    return a
}

internal fun superficieLegible(c: Int, oscuro: Boolean): Int =
    if (oscuro) acercar(c, NEGRO) { luzDe(it) <= LUZ_MAXIMA_NOCHE } else acercar(c, BLANCO) { luzDe(it) >= LUZ_MINIMA_DIA }

// El mismo color, aclarado de noche u oscurecido de día solo hasta que se distinga de todos los fondos
internal fun legibleSobre(c: Int, fondos: List<Int>, oscuro: Boolean, minimo: Double): Int =
    acercar(c, if (oscuro) BLANCO else NEGRO) { n -> fondos.all { contraste(n, it) >= minimo } }

internal fun textoSobre(c: Int): Int = if (contraste(BLANCO, c) >= contraste(NEGRO, c)) BLANCO else NEGRO

// Los colores lisos que salen de la paleta. `sobreTarjeta`: los botones sin elegir dentro de una tarjeta
class SuperficiesTema(
    val fondo: List<Int>, val hundida: Int, val baja: Int, val media: Int, val alta: Int, val masAlta: Int, val brillante: Int,
    val texto: Int, val textoSuave: Int, val borde: Int, val bordeSuave: Int
) {
    val todas: List<Int> get() = fondo + listOf(hundida, baja, media, alta, masAlta, brillante)
}

// `fondoBase` y `textoBase`: los que tendría la app, para lo que el tema no dice. null = no cambia ninguno
fun superficiesDe(p: PaletaTema, fondoBase: Int, textoBase: Int, oscuro: Boolean): SuperficiesTema? {
    if (!p.tieneSuperficies) return null
    val fondos = p.fondo.ifEmpty { listOf(fondoBase) }.map { superficieLegible(it, oscuro) }
    val fondo = fondos.first()
    val pedido = p.texto ?: textoBase
    val tarjeta = superficieLegible(p.tarjetas ?: mezclar(fondo, pedido, 0.09), oscuro)
    // La tarjeta de la app es la superficie más alta de noche, y la penúltima de día (colorTarjeta)
    val alta = if (oscuro) mezclar(tarjeta, fondo, 0.4) else tarjeta
    val masAlta = if (oscuro) tarjeta else mezclar(tarjeta, pedido, 0.04)
    val s = SuperficiesTema(
        fondos, mezclar(fondo, if (oscuro) NEGRO else BLANCO, 0.4), mezclar(tarjeta, fondo, 0.75), mezclar(tarjeta, fondo, 0.6), alta, masAlta,
        mezclar(tarjeta, pedido, 0.08), 0, 0, 0, 0
    )
    // Muchas pantallas deciden si es de noche por el texto: un ámbar medio sobre negro se lee, pero las pintaría de día
    val claro = acercar(pedido, if (oscuro) BLANCO else NEGRO) { if (oscuro) luzDe(it) >= LUZ_MINIMA_TEXTO_NOCHE else luzDe(it) <= LUZ_MAXIMA_TEXTO_DIA }
    val texto = legibleSobre(claro, s.todas, oscuro, CONTRASTE_TEXTO)
    return SuperficiesTema(
        s.fondo, s.hundida, s.baja, s.media, s.alta, s.masAlta, s.brillante, texto,
        legibleSobre(mezclar(texto, tarjeta, 0.25), s.todas, oscuro, CONTRASTE_TEXTO), mezclar(texto, fondo, 0.45), mezclar(texto, fondo, 0.75)
    )
}

// Qué tan tapada va la portada de fondo (0 a 1): lo que pida el tema, y más si con una portada blanca (o negra, de día) no se leería
fun veloLegible(pedido: Float, fondos: List<Int>, texto: Int, oscuro: Boolean): Float {
    val peor = if (oscuro) BLANCO else NEGRO
    var velo = pedido
    while (velo < 0.95f && fondos.any { contraste(texto, mezclar(peor, it, velo.toDouble())) < CONTRASTE_TEXTO }) velo += 0.05f
    return velo.coerceAtMost(0.95f)
}

// ---------- De muestra ----------

// Van escritos como los haría cualquiera: también sirven de ejemplo al compartirlos
val TEMAS_DE_MUESTRA: List<TemaPropio> by lazy {
    listOf(
        """tema { version: 1; nombre: "Xochimilco"; autor: "Nepantla" }
           color { acento: #FF9EB5; secundario: #7FD6B8; terciario: #FFD27A }
           noche { fondo: degradado(#0B2A2B, #0A1B1F); tarjetas: #14393A; texto: #E6F5EF }
           dia { acento: #B4235A; secundario: #1F6F5C; terciario: #8A5A00; fondo: degradado(#E3F6EF, #FBEFF3); tarjetas: #D2EBE2; texto: #0F2E2A }""",
        """tema { version: 1; nombre: "Cempasúchil"; autor: "Nepantla" }
           color { acento: #FF9A1F; secundario: #C77DFF; terciario: #FFD166 }
           noche { fondo: degradado(#1F0D2B, #120816); tarjetas: #33183F; texto: #FFEBD2 }
           dia { acento: #B34700; secundario: #7B2FA8; fondo: #FFF3DF; tarjetas: #FFE3B8; texto: #341A05 }""",
        """tema { version: 1; nombre: "Talavera"; autor: "Nepantla" }
           color { acento: #8FB8FF; secundario: #F2C14E }
           noche { fondo: #0A1633; tarjetas: #152752; texto: #EAF1FF }
           dia { acento: #1D4ED8; secundario: #8A6100; fondo: #F7FAFF; tarjetas: #DFEAFF; texto: #0B1B45 }
           letra { tipo: serifa }
           formas { esquinas: 10 }""",
        """tema { version: 1; nombre: "Terminal"; autor: "Nepantla" }
           color { acento: #39FF6A }
           noche { fondo: #000000; tarjetas: #0D140E; texto: #C9F7D3 }
           dia { acento: #006B24; fondo: #F2F6F0; tarjetas: #DDE8DA; texto: #0C1F10 }
           letra { tipo: maquina; tamano: 95% }
           formas { esquinas: 0 }
           portada { velo: 85%; desenfoque: 20 }""",
        // Sin acento: lo sigue poniendo la portada
        """tema { version: 1; nombre: "Obsidiana"; autor: "Nepantla" }
           noche { fondo: degradado(#17141C, #08070A); tarjetas: #231F2B; texto: #EFEAF7 }
           dia { fondo: #F3F1F6; tarjetas: #E3DFEA; texto: #1C1824 }
           formas { esquinas: 30 }"""
    ).mapNotNull { (leerTema(it.trimIndent()) as? LecturaTema.Bien)?.tema }
}
