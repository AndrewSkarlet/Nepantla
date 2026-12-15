package com.project.nepantla.artistas.musicbrainz

import com.project.nepantla.busqueda.Normalizacion

// Decide si lo que respondió MusicBrainz es de fiar. Reglas (todas deben cumplirse):
//  · puntaje del servicio ≥ 95
//  · el nombre normalizado del candidato, o uno de sus alias, es IGUAL al del artista
// Con un único candidato así: resuelto. Con varios: se desempata con títulos de álbum de la
// biblioteca (solo aquí se envían títulos de álbum). Si aun así no queda uno solo: AMBIGUO,
// y no se elige ninguno. Nunca se fusiona ni se renombra nada.
class ResolutorMusicBrainz(
    private val cliente: ClienteMusicBrainz,
    private val puntajeMinimo: Int = 95,
    private val maxAlbumesParaDesempatar: Int = 3,
    private val reintentoSinCoincidenciaMs: Long = TREINTA_DIAS_MS
) {
    suspend fun resolver(clave: String, albumes: List<String>, ahora: Long, intentosPrevios: Int = 0): EntradaMB {
        val candidatos = cliente.buscarArtista(clave)
        val buenos = candidatos
            .filter { it.puntaje >= puntajeMinimo && coincide(it, clave) }
            .distinctBy { it.mbid }
        val intentos = intentosPrevios + 1
        val proximo = ahora + reintentoSinCoincidenciaMs
        return when {
            buenos.isEmpty() -> EntradaMB(clave, EstadoMB.SIN_COINCIDENCIA, intentos = intentos, proximoIntentoMs = proximo, consultadoMs = ahora)
            buenos.size == 1 -> resuelto(clave, buenos.first(), intentos, ahora)
            else -> desempatar(clave, buenos, albumes, intentos, ahora, proximo)
        }
    }

    private suspend fun desempatar(
        clave: String, buenos: List<CandidatoMB>, albumes: List<String>,
        intentos: Int, ahora: Long, proximo: Long
    ): EntradaMB {
        var restantes = buenos
        for (album in albumes.filter { it.isNotBlank() }.distinct().take(maxAlbumesParaDesempatar)) {
            val ids = cliente.artistasConAlbum(clave, album)
            val confirmados = restantes.filter { it.mbid in ids }
            if (confirmados.size == 1) return resuelto(clave, confirmados.first(), intentos, ahora)
            if (confirmados.isNotEmpty()) restantes = confirmados
        }
        return EntradaMB(
            clave, EstadoMB.AMBIGUO, candidatos = restantes.map { it.mbid },
            intentos = intentos, proximoIntentoMs = proximo, consultadoMs = ahora
        )
    }

    private fun resuelto(clave: String, c: CandidatoMB, intentos: Int, ahora: Long) = EntradaMB(
        clave, EstadoMB.RESUELTO, mbid = c.mbid, nombre = c.nombre, alias = c.alias, tipo = c.tipo,
        pais = c.pais, inicio = c.inicio, intentos = intentos, proximoIntentoMs = 0L, consultadoMs = ahora
    )

    private fun coincide(c: CandidatoMB, clave: String): Boolean =
        Normalizacion.normalizar(c.nombre) == clave || c.alias.any { Normalizacion.normalizar(it) == clave }

    companion object { const val TREINTA_DIAS_MS = 30L * 24 * 60 * 60 * 1000 }
}
