package com.project.nepantla

import java.util.Locale

// ---------- Identidad de un álbum ----------
//
// Un álbum se reconoce por el ALBUM_ID de MediaStore, no por su nombre: así dos
// álbumes que se llaman igual («Greatest Hits», «Álbum desconocido») no se mezclan.
//
// El ALBUM_ID solo vale dentro de este teléfono y de esta base de MediaStore (puede
// cambiar si Android la reconstruye), por eso nunca se guarda: se usa en memoria para
// agrupar y para saber si dos canciones seguidas son del mismo álbum.
// Si falta o no es válido (≤ 0), la identidad de respaldo es nombre del álbum +
// artista del álbum (o, sin él, el artista de la pista), sin distinguir mayúsculas.

private const val PREFIJO_ID = "id:"
private const val PREFIJO_NOMBRE = "nombre:"

fun identidadAlbum(albumId: Long, album: String?, artistaAlbum: String?, artista: String?): String =
    if (albumId > 0) PREFIJO_ID + albumId
    else PREFIJO_NOMBRE + normalizar(album) + "|" + normalizar(artistaAlbum?.takeIf { it.isNotBlank() } ?: artista)

private fun normalizar(texto: String?): String = texto?.trim()?.lowercase(Locale.ROOT) ?: ""

// La identidad de una canción de la biblioteca
val Cancion.identidadAlbum: String
    get() = identidadAlbum(albumId, album, artistaAlbum, artista)

// Un álbum de la biblioteca: su identidad, el nombre que se muestra y sus pistas.
// (Clase normal, no data class: así component1/2 dan (nombre, pistas) sin chocar)
class GrupoAlbum(val clave: String, val nombre: String, val pistas: List<Cancion>) {
    // Para desestructurar como antes: (nombre, pistas)
    operator fun component1() = nombre
    operator fun component2() = pistas
    val artista: String get() = pistas.firstOrNull()?.let { it.artistaAlbum?.takeIf { a -> a.isNotBlank() } ?: it.artista } ?: ""
}

// Agrupa por identidad (no por nombre) y ordena por nombre y luego por artista
fun agruparAlbumes(canciones: List<Cancion>): List<GrupoAlbum> =
    canciones.groupBy { it.identidadAlbum }
        .map { (clave, pistas) -> GrupoAlbum(clave, pistas.first().album, pistas) }
        .sortedWith(compareBy({ it.nombre.lowercase(Locale.ROOT) }, { it.artista.lowercase(Locale.ROOT) }))

// ---------- Portada del reproductor entre canciones ----------
//
// La portada que se muestra se identifica por el id de la canción de la que se lee.
// Si la canción nueva es del MISMO álbum que la anterior, se conserva la portada que
// ya está en pantalla (sin recargar ni repetir su animación). Si cambia el álbum, o no
// se sabe de qué álbum es, se usa la portada de la canción nueva.
object PortadaContinua {
    data class Decision(val idPortada: Long?, val claveAlbum: String?)

    fun decidir(idPortadaPrevio: Long?, clavePrevia: String?, idNuevo: Long?, claveNueva: String?): Decision = when {
        idNuevo == null -> Decision(null, null)
        idPortadaPrevio != null && claveNueva != null && claveNueva == clavePrevia -> Decision(idPortadaPrevio, clavePrevia)
        else -> Decision(idNuevo, claveNueva)
    }
}
