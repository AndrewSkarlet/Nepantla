package com.project.nepantla.artistas.fichas

import com.project.nepantla.busqueda.Normalizacion
import org.json.JSONObject

// ---------- Foto y descripción de un artista o un álbum (sin Android) ----------
//
// Se bajan de internet solo si la persona lo activa, y se guardan en el teléfono:
//   · MusicBrainz dice quién es (y nada más: no da fotos ni textos)
//   · Wikidata lleva de ahí a su artículo y a su fotografía
//   · Wikipedia da el texto; Wikimedia Commons, la fotografía con su autor y su licencia
//   · Cover Art Archive da la portada, solo para los álbumes que no tienen
// La biblioteca nunca espera a nada de esto.

enum class TipoFicha { ARTISTA, ALBUM }

// Quién hizo la fotografía y con qué licencia: sin esto no se puede mostrar
data class CreditoImagen(val autor: String?, val licencia: String, val urlLicencia: String?, val url: String)

data class Ficha(
    val tipo: TipoFicha,
    val clave: String,                 // claveFichaArtista o claveFichaAlbum
    val texto: String? = null,
    val idioma: String? = null,        // «es» o «en»
    val urlTexto: String? = null,      // el artículo de Wikipedia
    val conImagen: Boolean = false,    // hay un archivo con su foto o su portada
    val credito: CreditoImagen? = null,
    // Un álbum con portada propia no pide otra. Si después la pierde, hay que buscarla
    val imagenBuscada: Boolean = false,
    val consultadaMs: Long = 0L
) {
    val vacia: Boolean get() = texto == null && !conImagen
}

// ¿Hay que consultarla? Lo que no se encontró se vuelve a buscar al mes: MusicBrainz y Wikipedia crecen
fun hayQueConsultar(f: Ficha?, quiereImagen: Boolean, ahora: Long): Boolean = when {
    f == null -> true
    quiereImagen && !f.imagenBuscada -> true
    else -> f.vacia && ahora - f.consultadaMs >= TREINTA_DIAS_MS
}

private const val TREINTA_DIAS_MS = 30L * 24 * 60 * 60 * 1000

// Por nombres y no por el id del álbum de Android, que cambia al mover los archivos
fun claveFichaAlbum(artista: String, album: String): String =
    Normalizacion.normalizar(artista) + "|" + Normalizacion.normalizar(album)

object CodecFicha {
    fun aJson(f: Ficha): String = JSONObject().apply {
        put("tipo", f.tipo.name)
        put("clave", f.clave)
        putOpt("texto", f.texto)
        putOpt("idioma", f.idioma)
        putOpt("urlTexto", f.urlTexto)
        put("conImagen", f.conImagen)
        put("imagenBuscada", f.imagenBuscada)
        put("consultadaMs", f.consultadaMs)
        f.credito?.let { c ->
            put("credito", JSONObject().apply {
                putOpt("autor", c.autor)
                put("licencia", c.licencia)
                putOpt("urlLicencia", c.urlLicencia)
                put("url", c.url)
            })
        }
    }.toString()

    // null si el archivo está dañado: se vuelve a consultar
    fun deJson(texto: String): Ficha? = runCatching {
        val o = JSONObject(texto)
        fun JSONObject.opcional(k: String): String? = if (isNull(k)) null else getString(k)
        Ficha(
            tipo = TipoFicha.valueOf(o.getString("tipo")), clave = o.getString("clave"),
            texto = o.opcional("texto"), idioma = o.opcional("idioma"), urlTexto = o.opcional("urlTexto"),
            conImagen = o.optBoolean("conImagen"), imagenBuscada = o.optBoolean("imagenBuscada"), consultadaMs = o.optLong("consultadaMs"),
            credito = o.optJSONObject("credito")?.let {
                CreditoImagen(it.opcional("autor"), it.getString("licencia"), it.opcional("urlLicencia"), it.getString("url"))
            }
        )
    }.getOrNull()
}
