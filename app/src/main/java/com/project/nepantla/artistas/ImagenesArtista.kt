package com.project.nepantla.artistas

// ---------- Imagen de un artista (sin Android) ----------
//
// Qué imagen se muestra se decide recorriendo fuentes EN ORDEN DE PRIORIDAD:
//   1. Imagen personalizada (siempre gana).
//   2. Portada de uno de sus álbumes locales (solo si el ajuste está activado).
//   3. Fuentes externas de fotografías: hueco para el futuro (hoy no hay ninguna).
//   4. Marcador con la inicial.
//
// MusicBrainz identifica artistas (MBID) pero NO da retratos; Cover Art Archive da
// carátulas de lanzamientos, no fotos de artistas. Por eso no son fuentes de imagen.

sealed interface ImagenArtista {
    // Archivo guardado por el usuario en el almacenamiento de la app
    data class Personalizada(val artistaId: String) : ImagenArtista
    // La portada de esta canción (la de su álbum)
    data class PortadaDeAlbum(val idCancion: Long, val albumClave: String) : ImagenArtista
    // Fotografía de una fuente externa ya guardada en caché (futuro)
    data class Externa(val fuente: String, val referencia: String) : ImagenArtista
    data object Marcador : ImagenArtista
}

fun interface FuenteImagenArtista {
    fun imagen(artista: Artista): ImagenArtista?
}

class ResolutorImagenArtista(private val fuentes: List<FuenteImagenArtista>) {
    fun resolver(artista: Artista): ImagenArtista =
        fuentes.firstNotNullOfOrNull { it.imagen(artista) } ?: ImagenArtista.Marcador
}

class FuenteImagenPersonalizada(private val tiene: (String) -> Boolean) : FuenteImagenArtista {
    override fun imagen(artista: Artista): ImagenArtista? =
        if (tiene(artista.id)) ImagenArtista.Personalizada(artista.id) else null
}

class FuentePortadaDeAlbum(private val habilitada: () -> Boolean) : FuenteImagenArtista {
    override fun imagen(artista: Artista): ImagenArtista? {
        if (!habilitada()) return null
        return elegirPortada(artista)
    }

    companion object {
        // De sus álbumes (los suyos primero; si no tiene, los de sus canciones): el que más
        // pistas tiene, y a igualdad el más reciente. La portada es la de su primera pista.
        fun elegirPortada(artista: Artista): ImagenArtista.PortadaDeAlbum? {
            val propios = artista.albumes.filter { it.pistas.isNotEmpty() }
            val candidatos = if (propios.isNotEmpty()) propios
            else com.project.nepantla.agruparAlbumes(artista.canciones)
            val mejor = candidatos.sortedWith(
                compareByDescending<com.project.nepantla.GrupoAlbum> { it.pistas.size }
                    .thenByDescending { g -> g.pistas.maxOf { it.fechaAgregada } }
                    .thenBy { it.clave }
            ).firstOrNull() ?: return null
            val pista = mejor.pistas.minWith(compareBy({ if (it.pista > 0) it.pista else Int.MAX_VALUE }, { it.id }))
            return ImagenArtista.PortadaDeAlbum(pista.id, mejor.clave)
        }
    }
}

// Punto de extensión para fotografías de fuentes externas guardadas en caché.
// Hoy no hay ninguna implementación: la biblioteca funciona sin conexión.
fun interface FuenteFotografiaExterna : FuenteImagenArtista

fun resolutorPredeterminado(
    tienePersonalizada: (String) -> Boolean,
    usarPortadasDeAlbum: () -> Boolean,
    externas: List<FuenteFotografiaExterna> = emptyList()
) = ResolutorImagenArtista(
    listOf(FuenteImagenPersonalizada(tienePersonalizada), FuentePortadaDeAlbum(usarPortadasDeAlbum)) + externas
)
