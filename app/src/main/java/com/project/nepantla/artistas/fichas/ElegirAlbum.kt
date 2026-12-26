package com.project.nepantla.artistas.fichas

import com.project.nepantla.busqueda.Normalizacion

// Lo que MusicBrainz llama «release group»: el álbum, sin distinguir sus ediciones
data class AlbumMB(
    val mbid: String,
    val titulo: String,
    val tipo: String?,                 // Album, EP, Single, Broadcast, Other
    val secundarios: List<String>,     // Live, Compilation, Remix…
    val artistas: List<String>         // los nombres acreditados, y el crédito completo
)

private val EDICION = Regex(
    """\b(deluxe|remaster(ed)?|remasterizad[oa]|edition|edici[oó]n|expanded|anniversary|aniversario|bonus|explicit|reissue|""" +
        """dis[ck] ?\d+|disco ?\d+|cd ?\d+|sacd|dsd ?\d*|hi-?res|flac|\d+ ?bits?|mono|stereo|est[eé]reo|vinyl( rip)?|vinilo|single|ep)\b""",
    RegexOption.IGNORE_CASE
)
private val ENTRE_PARENTESIS = Regex("""\s*[(\[]([^()\[\]]*)[)\]]""")
private val FINAL = Regex("""\s+-\s+(single|ep)$|\s+(cd|dis[ck]|disco) ?\d+$""", RegexOption.IGNORE_CASE)
private val DICE_SENCILLO = Regex("""\bsingle\b|\bsencillo\b""", RegexOption.IGNORE_CASE)
private val DICE_EP = Regex("""\bEP\b""")

// «Álbum (Deluxe Edition) [SACD]» → «Álbum». Un paréntesis que no habla de la edición es parte del nombre
fun tituloSinEdicion(titulo: String): String {
    val sin = ENTRE_PARENTESIS.replace(titulo) { if (EDICION.containsMatchIn(it.groupValues[1])) "" else it.value }.trim().replace(FINAL, "").trim()
    return sin.ifEmpty { titulo.trim() }
}

// Solo se elige si no queda duda: mejor sin descripción que con la de otro disco
fun elegirAlbum(candidatos: List<AlbumMB>, artista: String, titulo: String, pistas: Int): AlbumMB? {
    fun n(s: String) = Normalizacion.normalizar(s)
    val nombres = setOf(n(titulo), n(tituloSinEdicion(titulo))) - ""
    val quien = n(artista)
    if (nombres.isEmpty() || quien.isEmpty()) return null
    val iguales = candidatos.filter { c -> (n(c.titulo) in nombres || n(tituloSinEdicion(c.titulo)) in nombres) && c.artistas.any { n(it) == quien } }
        .distinctBy { it.mbid }
    // El sencillo que da nombre al disco no es el disco
    val pedido = when {
        DICE_SENCILLO.containsMatchIn(titulo) -> "Single"
        DICE_EP.containsMatchIn(titulo) -> "EP"
        pistas >= 7 -> "Album"
        else -> null
    }
    val posibles = if (pistas >= 7) iguales.filter { it.tipo != "Single" } else iguales
    posibles.singleOrNull()?.let { return it }
    // En vivo, recopilaciones y remezclas con el mismo nombre: primero el original
    val originales = posibles.filter { it.secundarios.isEmpty() }.ifEmpty { posibles }
    return originales.singleOrNull() ?: pedido?.let { p -> originales.singleOrNull { it.tipo == p } }
}
