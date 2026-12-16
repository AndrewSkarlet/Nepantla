package com.project.nepantla.busqueda.local

import com.project.nepantla.Cancion
import com.project.nepantla.ExtrasCancion
import com.project.nepantla.GrupoAlbum
import com.project.nepantla.busqueda.Campo
import com.project.nepantla.busqueda.Documento
import com.project.nepantla.busqueda.IndiceBusqueda
import com.project.nepantla.busqueda.TipoCampo

// ---------- Índice de la biblioteca local ----------
//
// Se construye UNA vez cada vez que se lee la biblioteca (fuera del hilo principal) a partir
// de lo que ya entrega MediaStore: título, artista, álbum y artista del álbum. Los metadatos
// adicionales (género, compositor, año, archivo, carpeta) llegan después, en una capa aparte
// que se añade sin reconstruir la principal: nunca retrasan la primera búsqueda.
class IndiceLocal private constructor(
    val canciones: List<Cancion>,
    val albumes: List<GrupoAlbum>,
    val artistas: List<Pair<String, List<Cancion>>>,
    internal val indiceCanciones: IndiceBusqueda,
    internal val indiceAlbumes: IndiceBusqueda,
    internal val indiceArtistas: IndiceBusqueda
) {
    @Volatile
    private var secundarias: IndiceBusqueda? = null

    // Capas de canciones a consultar: la principal y, si ya llegó, la secundaria
    internal fun capasCanciones(): List<IndiceBusqueda> = listOfNotNull(indiceCanciones, secundarias)

    val tieneMetadatosSecundarios: Boolean get() = secundarias != null

    // Añade (una sola vez por lectura) los metadatos adicionales: id de canción → textos
    fun agregarSecundarios(textos: Map<Long, List<String>>) {
        secundarias = IndiceBusqueda.construir(
            canciones.map { c -> Documento((textos[c.id] ?: emptyList()).map { Campo(TipoCampo.SECUNDARIO, it) }) }
        )
    }

    fun estimarBytes(): Long =
        indiceCanciones.estimarBytes() + indiceAlbumes.estimarBytes() + indiceArtistas.estimarBytes() +
            (secundarias?.estimarBytes() ?: 0L)

    companion object {
        fun construir(
            canciones: List<Cancion>,
            albumes: List<GrupoAlbum>,
            artistas: List<Pair<String, List<Cancion>>>
        ): IndiceLocal = IndiceLocal(
            canciones, albumes, artistas,
            indiceCanciones = IndiceBusqueda.construir(canciones.map { c ->
                Documento(
                    listOfNotNull(
                        Campo(TipoCampo.TITULO, c.titulo),
                        Campo(TipoCampo.ARTISTA, c.artista),
                        Campo(TipoCampo.ALBUM, c.album),
                        c.artistaAlbum?.takeIf { it != c.artista }?.let { Campo(TipoCampo.ARTISTA_ALBUM, it) }
                    )
                )
            }),
            indiceAlbumes = IndiceBusqueda.construir(albumes.map { a ->
                Documento(listOf(Campo(TipoCampo.TITULO, a.nombre), Campo(TipoCampo.ARTISTA, a.artista)))
            }),
            indiceArtistas = IndiceBusqueda.construir(artistas.map { (nombre, _) ->
                Documento(listOf(Campo(TipoCampo.TITULO, nombre)))
            })
        )

        // Los textos que aporta un ExtrasCancion (lo que lee MediaStore en segundo plano)
        fun textosSecundarios(e: ExtrasCancion): List<String> = listOfNotNull(
            e.genero,
            e.compositor,
            e.anio.takeIf { it > 0 }?.toString(),
            e.archivo?.substringBeforeLast('.'),
            e.carpeta?.substringAfterLast('/')
        )
    }
}
