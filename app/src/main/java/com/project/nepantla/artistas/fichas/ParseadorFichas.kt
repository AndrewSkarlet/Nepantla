package com.project.nepantla.artistas.fichas

import com.project.nepantla.artistas.musicbrainz.MiniJson
import com.project.nepantla.artistas.musicbrainz.RespuestaInvalidaMB

// Lee las respuestas de cada servicio (sin red). Lo que falta es null; lo que no es JSON, RespuestaInvalidaMB
object ParseadorFichas {
    class Articulo(val idioma: String, val titulo: String, val url: String?)
    class Foto(val url: String, val credito: CreditoImagen)

    private fun raiz(json: String): Map<String, Any?> {
        val o = try { MiniJson.objeto(MiniJson.leer(json)) } catch (e: MiniJson.ErrorJson) { throw RespuestaInvalidaMB(e.message ?: "JSON inválido") }
            ?: throw RespuestaInvalidaMB("Se esperaba un objeto")
        // MediaWiki contesta 200 también cuando falla
        MiniJson.objeto(o["error"])?.let { throw RespuestaInvalidaMB("El servicio respondió: ${it["code"]}") }
        return o
    }
    private fun Map<String, Any?>.objeto(k: String) = MiniJson.objeto(this[k])
    private fun Map<String, Any?>.lista(k: String) = MiniJson.lista(this[k]).mapNotNull { MiniJson.objeto(it) }
    private fun Map<String, Any?>.texto(k: String) = (this[k] as? String)?.takeIf { it.isNotBlank() }

    fun albumes(json: String): List<AlbumMB> = raiz(json).lista("release-groups").mapNotNull { g ->
        val creditos = g.lista("artist-credit")
        AlbumMB(
            mbid = g.texto("id") ?: return@mapNotNull null, titulo = g.texto("title") ?: return@mapNotNull null,
            tipo = g.texto("primary-type"), secundarios = MiniJson.lista(g["secondary-types"]).filterIsInstance<String>(),
            artistas = creditos.flatMap { c -> listOfNotNull(c.texto("name"), c.objeto("artist")?.texto("name")) } +
                creditos.joinToString("") { c -> (c.texto("name") ?: c.objeto("artist")?.texto("name") ?: "") + (c["joinphrase"] as? String ?: "") }
        )
    }

    // «https://www.wikidata.org/wiki/Q2306» → «Q2306»
    fun wikidata(json: String): String? = raiz(json).lista("relations").filter { it.texto("type") == "wikidata" }
        .firstNotNullOfOrNull { r -> r.objeto("url")?.texto("resource")?.let { ID_WIKIDATA.find(it)?.groupValues?.get(1) } }
    private val ID_WIKIDATA = Regex("""^https?://www\.wikidata\.org/(?:wiki|entity)/(Q\d+)$""")

    // En el orden de `idiomas`: primero en español
    fun articulos(json: String, id: String, idiomas: List<String>): List<Articulo> {
        val sitios = raiz(json).objeto("entities")?.objeto(id)?.objeto("sitelinks") ?: return emptyList()
        return idiomas.mapNotNull { i ->
            val s = sitios.objeto("${i}wiki") ?: return@mapNotNull null
            Articulo(i, s.texto("title") ?: return@mapNotNull null, s.texto("url")?.takeIf { it.startsWith("https://") })
        }
    }

    // El archivo de su imagen (P18): la preferida si la hay, y nunca una descartada
    fun archivoDeFoto(json: String): String? {
        val dichos = raiz(json).objeto("claims")?.lista("P18").orEmpty().filter { it.texto("rank") != "deprecated" }
        return dichos.sortedBy { if (it.texto("rank") == "preferred") 0 else 1 }
            .firstNotNullOfOrNull { it.objeto("mainsnak")?.objeto("datavalue")?.texto("value") }
    }

    fun extracto(json: String): String? = raiz(json).objeto("query")?.lista("pages")?.firstOrNull()?.texto("extract")?.let(::limpiarExtracto)

    // Sin licencia conocida no se usa
    fun foto(json: String): Foto? {
        val info = raiz(json).objeto("query")?.lista("pages")?.firstOrNull()?.lista("imageinfo")?.firstOrNull() ?: return null
        val datos = info.objeto("extmetadata") ?: return null
        fun dato(k: String) = datos.objeto(k)?.texto("value")?.let(::sinHtml)?.takeIf { it.isNotEmpty() }
        return Foto(
            url = (info.texto("thumburl") ?: info.texto("url"))?.takeIf { it.startsWith("https://") } ?: return null,
            credito = CreditoImagen(
                autor = dato("Artist")?.take(120), licencia = dato("LicenseShortName") ?: return null,
                urlLicencia = dato("LicenseUrl")?.replace(Regex("^(http:)?//"), "https://")?.takeIf { it.startsWith("https://") },
                url = info.texto("descriptionurl") ?: return null
            )
        )
    }

    fun sinHtml(s: String): String = s.replace(Regex("<[^>]*>"), "")
        .replace("&nbsp;", " ").replace("&quot;", "\"").replace("&#39;", "'").replace("&#039;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
        .replace(Regex("""\s+"""), " ").trim()

    // Los párrafos, sin los huecos que dejan las pronunciaciones y las notas quitadas. Con un tope, por si el artículo no tiene secciones
    fun limpiarExtracto(s: String): String? {
        val limpio = s.replace(Regex("""\(\s*[,;]?\s*\)"""), "").replace(Regex("""[ \t\u00A0]+"""), " ").replace(Regex(""" +([,.;:)])"""), "$1")
            .lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")
        if (limpio.length < MIN_TEXTO) return null
        if (limpio.length <= MAX_TEXTO) return limpio
        return limpio.take(MAX_TEXTO).substringBeforeLast(' ') + "…"
    }
    private const val MIN_TEXTO = 40
    private const val MAX_TEXTO = 4000
}
