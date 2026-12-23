package com.project.nepantla.artistas.musicbrainz

import java.util.Locale

// Texto discreto para la página del artista: «Grupo · Reino Unido · desde 1970».
// Solo con datos ya guardados de MusicBrainz; nada de biografías.
object InfoMusicBrainz {
    private val TIPOS = mapOf(
        "person" to "Solista", "group" to "Grupo", "orchestra" to "Orquesta",
        "choir" to "Coro", "character" to "Personaje", "other" to "Otro"
    )

    fun texto(e: EntradaMB?, idioma: Locale = Locale.forLanguageTag("es")): String? {
        if (e == null || e.estado != EstadoMB.RESUELTO) return null
        val partes = ArrayList<String>(3)
        e.tipo?.let { t -> partes += TIPOS[t.lowercase()] ?: t }
        e.pais?.takeIf { it.length == 2 }?.let { codigo ->
            // Locale.Builder en lugar del constructor obsoleto; un código que no sea de letras no da país
            runCatching { Locale.Builder().setRegion(codigo.uppercase()).build() }.getOrNull()
                ?.getDisplayCountry(idioma)?.takeIf { it.isNotBlank() }?.let { partes += it }
        }
        e.inicio?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) }?.let { partes += "desde $it" }
        return partes.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}
