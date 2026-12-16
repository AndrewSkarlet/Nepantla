package com.project.nepantla.artistas.musicbrainz

import java.util.concurrent.atomic.AtomicInteger

// Cliente falso: responde con lo que se le programa y apunta cada solicitud con su hora
class ClienteFalso(
    var artistas: (String) -> List<CandidatoMB> = { emptyList() },
    var albumes: (String, String) -> Set<String> = { _, _ -> emptySet() },
    private val reloj: () -> Long = { 0L }
) : ClienteMusicBrainz {
    val solicitudes = ArrayList<String>()      // «artista:nombre» o «album:nombre|album»
    val horas = ArrayList<Long>()
    val total = AtomicInteger(0)
    @Volatile var antes: suspend () -> Unit = {}

    override suspend fun buscarArtista(nombreNormalizado: String): List<CandidatoMB> {
        antes()
        synchronized(this) { solicitudes += "artista:$nombreNormalizado"; horas += reloj() }
        total.incrementAndGet()
        return artistas(nombreNormalizado)
    }

    override suspend fun artistasConAlbum(nombreNormalizado: String, album: String): Set<String> {
        antes()
        synchronized(this) { solicitudes += "album:$nombreNormalizado|$album"; horas += reloj() }
        total.incrementAndGet()
        return albumes(nombreNormalizado, album)
    }
}

fun candidato(
    mbid: String, nombre: String, puntaje: Int = 100, alias: List<String> = emptyList(),
    tipo: String? = "Group", pais: String? = "GB", inicio: String? = "1970"
) = CandidatoMB(mbid, nombre, puntaje, tipo, pais, inicio, alias)

// Reloj y espera simulados: «esperar» avanza el reloj sin dormir
class TiempoFalso {
    @Volatile var ms = 1_000_000L
    val esperas = ArrayList<Long>()
    val reloj: () -> Long = { ms }
    val espera: suspend (Long) -> Unit = { d -> synchronized(esperas) { esperas += d }; ms += d }
}
