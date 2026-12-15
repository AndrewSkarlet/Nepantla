package com.project.nepantla.artistas.musicbrainz

// ---------- MusicBrainz: modelo y contrato (sin Android) ----------
//
// MusicBrainz es un servicio OPCIONAL que solo identifica artistas (MBID, tipo, país, año de
// inicio y alias). No da fotografías (Cover Art Archive trae carátulas de lanzamientos).
// Nada de esto es necesario para que la biblioteca funcione.

data class CandidatoMB(
    val mbid: String,
    val nombre: String,
    val puntaje: Int,           // 0–100 que da el propio servicio
    val tipo: String?,          // Person, Group, Orchestra, Choir, Character, Other
    val pais: String?,          // código ISO, p. ej. «GB»
    val inicio: String?,        // fecha de inicio de actividad («1970» o «1970-04-10»)
    val alias: List<String>
)

class SinConexionMB(mensaje: String? = null) : Exception(mensaje)
class LimiteMB(val esperaMs: Long) : Exception("MusicBrainz pidió esperar")
class ErrorServidorMB(val codigo: Int, mensaje: String? = null) : Exception(mensaje ?: "HTTP $codigo")
class RespuestaInvalidaMB(mensaje: String) : Exception(mensaje)

interface ClienteMusicBrainz {
    // Primera consulta: SOLO el nombre normalizado del artista
    suspend fun buscarArtista(nombreNormalizado: String): List<CandidatoMB>

    // Solo para desempatar candidatos ambiguos: los MBID de artistas que tienen ese álbum
    suspend fun artistasConAlbum(nombreNormalizado: String, album: String): Set<String>
}

enum class EstadoMB { RESUELTO, AMBIGUO, SIN_COINCIDENCIA, ERROR }

// Lo que se guarda por artista para no repetir consultas
data class EntradaMB(
    val clave: String,                 // nombre normalizado del artista de la biblioteca
    val estado: EstadoMB,
    val mbid: String? = null,
    val nombre: String? = null,        // el nombre canónico de MusicBrainz
    val alias: List<String> = emptyList(),
    val tipo: String? = null,
    val pais: String? = null,
    val inicio: String? = null,
    val candidatos: List<String> = emptyList(), // MBID de los candidatos si quedó ambiguo
    val intentos: Int = 1,
    val proximoIntentoMs: Long = 0L,   // antes de esto no se vuelve a consultar (0 = nunca, si está resuelto)
    val consultadoMs: Long = 0L
)
