package com.project.nepantla.artistas.fichas

import java.net.URLEncoder

// Quien sale a internet (RedFichas.kt). null = no existe (404). Los fallos, con las excepciones de MusicBrainz
interface RedFichas {
    suspend fun texto(url: String): String?
    suspend fun imagen(url: String): ByteArray?
}

class ResultadoFicha(val ficha: Ficha, val imagen: ByteArray?)

// Junta la ficha de un artista o un álbum. Si un servicio falla, lanza: no se guarda una ficha a medias
class BuscadorFichas(private val red: RedFichas, private val ahora: () -> Long = { System.currentTimeMillis() }) {

    // `mbid`: el que ya resolvió ResolutorMusicBrainz, con sus reglas para no confundir a dos del mismo nombre
    suspend fun artista(clave: String, mbid: String): ResultadoFicha {
        val nada = Ficha(TipoFicha.ARTISTA, clave, imagenBuscada = true, consultadaMs = ahora())
        val wikidata = red.texto("$MUSICBRAINZ/artist/$mbid?inc=url-rels&fmt=json")?.let(ParseadorFichas::wikidata) ?: return ResultadoFicha(nada, null)
        val conTexto = conTexto(nada, wikidata)
        val archivo = red.texto("$WIKIDATA?action=wbgetclaims&entity=$wikidata&property=P18&$JSON")?.let(ParseadorFichas::archivoDeFoto)
        val foto = archivo?.let {
            red.texto(
                "$COMMONS?action=query&titles=${codificar("File:$it")}&prop=imageinfo&iiprop=${codificar("url|extmetadata")}" +
                    "&iiextmetadatafilter=${codificar("Artist|LicenseShortName|LicenseUrl")}&iiurlwidth=$ANCHO_FOTO&$JSON"
            )
        }?.let(ParseadorFichas::foto)
        val imagen = foto?.let { red.imagen(it.url) }
        return ResultadoFicha(if (imagen == null) conTexto else conTexto.copy(conImagen = true, credito = foto.credito), imagen)
    }

    // `quierePortada`: solo si el álbum no tiene
    suspend fun album(clave: String, artista: String, titulo: String, pistas: Int, quierePortada: Boolean): ResultadoFicha {
        val nada = Ficha(TipoFicha.ALBUM, clave, imagenBuscada = quierePortada, consultadaMs = ahora())
        val consulta = "releasegroup:\"${escapar(tituloSinEdicion(titulo))}\" AND artist:\"${escapar(artista)}\""
        val album = red.texto("$MUSICBRAINZ/release-group/?query=${codificar(consulta)}&fmt=json&limit=15")
            ?.let { elegirAlbum(ParseadorFichas.albumes(it), artista, titulo, pistas) } ?: return ResultadoFicha(nada, null)
        val wikidata = red.texto("$MUSICBRAINZ/release-group/${album.mbid}?inc=url-rels&fmt=json")?.let(ParseadorFichas::wikidata)
        val conTexto = if (wikidata == null) nada else conTexto(nada, wikidata)
        val portada = if (quierePortada) red.imagen("$PORTADAS/release-group/${album.mbid}/front-1200") else null
        return ResultadoFicha(conTexto.copy(conImagen = portada != null), portada)
    }

    private suspend fun conTexto(f: Ficha, wikidata: String): Ficha {
        val sitios = IDIOMAS.joinToString("|") { "${it}wiki" }
        val articulos = red.texto("$WIKIDATA?action=wbgetentities&ids=$wikidata&props=${codificar("sitelinks/urls")}&sitefilter=${codificar(sitios)}&$JSON")
            ?.let { ParseadorFichas.articulos(it, wikidata, IDIOMAS) }.orEmpty()
        for (a in articulos) {
            val texto = red.texto("https://${a.idioma}.wikipedia.org/w/api.php?action=query&prop=extracts&exintro=1&explaintext=1&redirects=1&titles=${codificar(a.titulo)}&$JSON")
                ?.let(ParseadorFichas::extracto) ?: continue
            return f.copy(texto = texto, idioma = a.idioma, urlTexto = a.url ?: "https://${a.idioma}.wikipedia.org/wiki/${codificar(a.titulo.replace(' ', '_'))}")
        }
        return f
    }

    private fun codificar(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun escapar(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

    companion object {
        val IDIOMAS = listOf("es", "en")
        private const val MUSICBRAINZ = "https://musicbrainz.org/ws/2"
        private const val WIKIDATA = "https://www.wikidata.org/w/api.php"
        private const val COMMONS = "https://commons.wikimedia.org/w/api.php"
        private const val PORTADAS = "https://coverartarchive.org"
        private const val JSON = "format=json&formatversion=2"
        // Uno de los anchos que Wikimedia tiene ya hechos: con otro responde 429 más pronto
        private const val ANCHO_FOTO = 960
    }
}
