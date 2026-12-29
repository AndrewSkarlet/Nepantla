package com.project.nepantla

import java.text.Normalizer

// ---------- Qué es un audiolibro (sin Android) ----------
//
// Manda lo que marques a mano. Si no, basta UNA de estas:
//   · archivo .m4b
//   · Android lo marca como audiolibro
//   · género de audiolibro
//   · está en una carpeta de audiolibros o de libros, o en la que elegiste para ellos
// o, juntas, durar 20 minutos o más Y tener género hablado («Speech», «Spoken Word»).
// Nunca cuentan solos el .m4a ni la duración, y lo que está en una carpeta de grabaciones
// nunca se clasifica solo.
//
// Géneros y carpetas se comparan sin mayúsculas, acentos, plurales ni guiones.
// (Los capítulos se leerán cuando exista el reproductor de audiolibros.)

private const val MINUTOS_LARGO = 20

object ReglasAudiolibro {

    // En singular: [clave] quita los plurales antes de comparar
    private val NOMBRES = setOf(
        "audiolibro", "audio libro", "audiobook", "audio book", "libro hablado",
        "horbuch", "hoerbuch", "audiolivro", "audiolibri", "livre audio"
    )
    private val CARPETAS = NOMBRES + "libro"
    private val HABLADO = setOf("speech", "spoken word", "spoken")
    private val GRABACIONES = setOf(
        "record", "recording", "call recording", "recorder", "voice recorder", "sound recorder",
        "grabacion", "grabadora"
    )

    // Compiladas una vez: en Android compilar una cuesta mucho más que usarla, y se usan por cada carpeta
    private val MARCAS = Regex("\\p{M}+")
    private val SEPARADORES = Regex("[\\s_\\-.]+")

    // Sin mayúsculas ni acentos, guiones como espacios y cada palabra en singular
    fun clave(texto: String): String =
        Normalizer.normalize(texto, Normalizer.Form.NFD)
            .replace(MARCAS, "")
            .lowercase()
            .split(SEPARADORES)
            .filter { it.isNotEmpty() }
            .joinToString(" ") { singular(it) }

    private fun singular(palabra: String): String = when {
        // «Hörbücher» → «horbuch»
        palabra.endsWith("bucher") -> palabra.dropLast(2)
        palabra.endsWith("buecher") -> palabra.dropLast(7) + "buch"
        palabra.endsWith("ones") && palabra.length > 5 -> palabra.dropLast(2) // grabaciones
        palabra.endsWith("s") && palabra.length > 3 -> palabra.dropLast(1)
        else -> palabra
    }

    // `clave`: para una biblioteca entera, una que recuerde lo ya calculado (las carpetas se repiten)
    fun esAutomatico(
        ruta: String?, genero: String?, duracionMs: Long, marcadoPorAndroid: Boolean, clave: (String) -> String = ::clave
    ): Boolean {
        fun generos(texto: String?): List<String> = texto?.split(';', ',', '/')?.map { clave(it) }?.filter { it.isNotEmpty() } ?: emptyList()
        val partes = ruta?.split('/', ':')?.filter { it.isNotEmpty() } ?: emptyList()
        val carpetas = partes.dropLast(1).map { clave(it) }
        if (carpetas.any { it in GRABACIONES }) return false
        if (partes.lastOrNull()?.endsWith(".m4b", ignoreCase = true) == true) return true
        if (marcadoPorAndroid) return true
        val propios = generos(genero)
        if (propios.any { it in NOMBRES }) return true
        if (carpetas.any { it in CARPETAS }) return true
        return duracionMs >= MINUTOS_LARGO * 60_000L && propios.any { it in HABLADO }
    }
}

// Lo que se sabe de un archivo para clasificarlo
class DatosDeArchivo(val ruta: String?, val genero: String?)

// Reparte en (música, audiolibros). Las marcas a mano mandan sobre lo automático.
fun separarAudiolibros(
    canciones: List<Cancion>,
    deAndroid: List<Cancion>,               // las que Android marca como audiolibro
    archivos: Map<Long, DatosDeArchivo>,
    marcados: Set<Long>,
    quitados: Set<Long>,
    deCarpeta: Set<Long> = emptySet()      // las que están en una carpeta de audiolibros elegida
): Pair<List<Cancion>, List<Cancion>> {
    val idsDeAndroid = deAndroid.mapTo(HashSet()) { it.id }
    val presentes = canciones.mapTo(HashSet()) { it.id }
    val todas = canciones + deAndroid.filter { it.id !in presentes }
    val claves = HashMap<String, String>()
    val clave = { t: String -> claves.getOrPut(t) { ReglasAudiolibro.clave(t) } }
    val (libros, musica) = todas.partition { c ->
        when (c.id) {
            in marcados -> true
            in quitados -> false
            in deCarpeta -> true
            else -> ReglasAudiolibro.esAutomatico(
                archivos[c.id]?.ruta, archivos[c.id]?.genero, c.duracionMs, c.id in idsDeAndroid, clave
            )
        }
    }
    return musica to libros.sortedBy { it.titulo.lowercase() }
}
