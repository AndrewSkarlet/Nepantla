package com.project.nepantla.artistas.musicbrainz

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

// Cliente real de MusicBrainz por HTTPS. Sin dependencias: HttpURLConnection.
// MusicBrainz exige un User-Agent que identifique la aplicación y cómo contactar: aquí van el
// nombre y la versión de Nepantla y la URL pública del proyecto (nunca un correo personal).
class ClienteMusicBrainzHttp(
    private val userAgent: String,
    private val base: String = "https://musicbrainz.org/ws/2",
    private val abrir: (String) -> HttpURLConnection = { (URL(it).openConnection() as HttpURLConnection) }
) : ClienteMusicBrainz {

    override suspend fun buscarArtista(nombreNormalizado: String): List<CandidatoMB> {
        val consulta = "artist:\"${escapar(nombreNormalizado)}\""
        return ParseadorMB.artistas(obtener("/artist/?query=${codificar(consulta)}&fmt=json&limit=5"))
    }

    override suspend fun artistasConAlbum(nombreNormalizado: String, album: String): Set<String> {
        val consulta = "releasegroup:\"${escapar(album)}\" AND artist:\"${escapar(nombreNormalizado)}\""
        return ParseadorMB.artistasDeLanzamientos(obtener("/release-group/?query=${codificar(consulta)}&fmt=json&limit=10"))
    }

    private suspend fun obtener(ruta: String): String = withContext(Dispatchers.IO) {
        require(base.startsWith("https://")) { "MusicBrainz solo se consulta por HTTPS" }
        val con = abrir(base + ruta)
        try {
            con.requestMethod = "GET"
            con.connectTimeout = 10_000
            con.readTimeout = 15_000
            con.setRequestProperty("User-Agent", userAgent)
            con.setRequestProperty("Accept", "application/json")
            val codigo = con.responseCode
            when (codigo) {
                200 -> con.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                429, 503 -> {
                    val espera = con.getHeaderField("Retry-After")?.toLongOrNull()?.times(1000) ?: 5_000L
                    throw LimiteMB(espera.coerceIn(1_000L, 300_000L))
                }
                else -> throw ErrorServidorMB(codigo)
            }
        } catch (e: IOException) {
            throw SinConexionMB(listOfNotNull(e.javaClass.simpleName, e.message).joinToString(": "))
        } finally {
            con.disconnect()
        }
    }

    private fun codificar(s: String) = URLEncoder.encode(s, "UTF-8")
    // Comillas y barras dentro de una frase entre comillas de la sintaxis de búsqueda
    private fun escapar(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

    companion object {
        fun agente(version: String) = "Nepantla/$version ( https://github.com/AndrewSkarlet/Nepantla )"
    }
}
