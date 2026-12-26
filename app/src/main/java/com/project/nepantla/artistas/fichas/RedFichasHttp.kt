package com.project.nepantla.artistas.fichas

import com.project.nepantla.artistas.musicbrainz.ErrorServidorMB
import com.project.nepantla.artistas.musicbrainz.LimitadorRitmo
import com.project.nepantla.artistas.musicbrainz.LimiteMB
import com.project.nepantla.artistas.musicbrainz.SinConexionMB
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

// Siempre por HTTPS, de una en una a cada servicio y diciendo qué aplicación es, como piden MusicBrainz y Wikimedia
class RedFichasHttp(
    private val userAgent: String,
    private val ritmoMusicBrainz: LimitadorRitmo,   // el mismo de toda la app: una solicitud por segundo
    private val redPermitida: () -> Boolean,
    private val abrir: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection }
) : RedFichas {
    private val ritmoWikimedia = LimitadorRitmo(intervaloMs = 250L)
    private val ritmoPortadas = LimitadorRitmo(intervaloMs = 250L)

    override suspend fun texto(url: String): String? = pedir(url, "application/json", MAX_TEXTO)?.toString(Charsets.UTF_8)
    override suspend fun imagen(url: String): ByteArray? = pedir(url, "image/*", MAX_IMAGEN)?.takeIf { it.isNotEmpty() }

    private suspend fun pedir(url: String, acepta: String, tope: Int): ByteArray? {
        val ritmo = when {
            url.startsWith("https://musicbrainz.org/") -> ritmoMusicBrainz
            url.startsWith("https://coverartarchive.org/") -> ritmoPortadas
            else -> ritmoWikimedia
        }
        return ritmo.conRitmo { withContext(Dispatchers.IO) { bajar(url, acepta, tope) } }
    }

    private fun bajar(url: String, acepta: String, tope: Int): ByteArray? {
        var actual = url
        repeat(MAX_SALTOS) {
            // Entre un salto y otro se pudo pasar de Wi-Fi a datos
            if (!redPermitida()) throw SinConexionMB("Red no permitida")
            require(actual.startsWith("https://")) { "Solo HTTPS" }
            try {
                val con = abrir(actual)
                try {
                    con.instanceFollowRedirects = false
                    con.connectTimeout = 10_000
                    con.readTimeout = 20_000
                    con.setRequestProperty("User-Agent", userAgent)
                    con.setRequestProperty("Accept", acepta)
                    when (val codigo = con.responseCode) {
                        200 -> return con.inputStream.use { leerHasta(it, tope) } ?: throw ErrorServidorMB(codigo, "Respuesta demasiado grande")
                        301, 302, 303, 307, 308 -> {
                            val destino = con.getHeaderField("Location") ?: throw ErrorServidorMB(codigo)
                            // Cover Art Archive manda a archive.org, a veces con http. También responde por https
                            actual = URL(URL(actual), destino).toString().replace(Regex("^http://"), "https://")
                        }
                        404, 410 -> return null
                        429, 503 -> throw LimiteMB((con.getHeaderField("Retry-After")?.toLongOrNull()?.times(1000) ?: 5_000L).coerceIn(1_000L, 300_000L))
                        else -> throw ErrorServidorMB(codigo)
                    }
                } finally {
                    con.disconnect()
                }
            } catch (e: IOException) {
                throw SinConexionMB(listOfNotNull(e.javaClass.simpleName, e.message).joinToString(": "))
            }
        }
        throw ErrorServidorMB(310, "Demasiadas redirecciones")
    }

    companion object {
        private const val MAX_SALTOS = 6
        private const val MAX_TEXTO = 4 * 1024 * 1024
        private const val MAX_IMAGEN = 15 * 1024 * 1024

        // null si pasa del tope: no se llena la memoria con lo que mande un servidor
        internal fun leerHasta(entrada: InputStream, tope: Int): ByteArray? {
            val salida = ByteArrayOutputStream()
            val trozo = ByteArray(16 * 1024)
            while (true) {
                val n = entrada.read(trozo)
                if (n < 0) return salida.toByteArray()
                if (salida.size() + n > tope) return null
                salida.write(trozo, 0, n)
            }
        }
    }
}
