package com.project.nepantla

import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

// ---------- Buscar estaciones en internet (Andrew, 29 dic 2026) ----------
//
// Radio Browser es un directorio abierto y sin cuenta, que hace la gente; sus datos son de dominio público (api.radio-browser.info). Solo
// recibe lo que se escribió, y solo al tocar el botón. No se le dice qué estación se escogió, aunque él lo cuenta si se le dice.

object DirectorioRadio {
    // La primera reparte entre todos; si no responde, los que hay
    private val SERVIDORES = listOf("all.api.radio-browser.info", "de1.api.radio-browser.info", "fi1.api.radio-browser.info")

    // null: no se pudo
    suspend fun buscar(nombre: String): List<Estacion>? = withContext(Dispatchers.IO) {
        SERVIDORES.firstNotNullOfOrNull { s ->
            try {
                estacionesDelDirectorio(textoDeRadio(ConexionRadio(8_000) { }.bajar("https://$s${rutaDelDirectorio(nombre)}", null)))
            } catch (_: IOException) {
                null
            }
        }
    }
}

internal fun rutaDelDirectorio(nombre: String): String =
    "/json/stations/search?name=${URLEncoder.encode(nombre.trim(), "UTF-8")}&hidebroken=true&order=clickcount&reverse=true&limit=40"

// Una fila dañada se salta. null: eso no es una respuesta del directorio
internal fun estacionesDelDirectorio(texto: String): List<Estacion>? {
    val filas = runCatching { JSONArray(texto) }.getOrNull() ?: return null
    return (0 until filas.length()).mapNotNull { i ->
        val f = filas.optJSONObject(i) ?: return@mapNotNull null
        val nombre = f.optString("name").trim().ifEmpty { return@mapNotNull null }
        // La resuelta puede llevar una clave que caduca: la que puso la estación sigue sirviendo mañana
        val enlace = enlaceDeRadio(f.optString("url")) ?: enlaceDeRadio(f.optString("url_resolved")) ?: return@mapNotNull null
        // Windows Media no lo sabe abrir el motor
        if (f.optString("codec").uppercase().startsWith("WMA")) return@mapNotNull null
        val genero = f.optString("tags").split(',').map { it.trim() }.firstOrNull { it.length in 3..24 }?.replaceFirstChar { it.uppercase() }.orEmpty()
        Estacion("rb-" + f.optString("stationuuid").ifEmpty { enlace }, nombre, genero, colorDeEstacion(nombre), enlace, pais = paisDe(f.optString("countrycode")))
    }.distinctBy { it.enlace }.distinctBy { it.id }
}

private fun paisDe(codigo: String): String =
    if (!Regex("[A-Za-z]{2}").matches(codigo)) "" else Locale("", codigo).getDisplayCountry(Locale("es", "MX")).takeIf { it != codigo.uppercase() }.orEmpty()
