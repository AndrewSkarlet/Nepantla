package com.project.nepantla.artistas

import com.project.nepantla.Cancion
import com.project.nepantla.GrupoAlbum
import com.project.nepantla.TipoDisco
import com.project.nepantla.busqueda.Normalizacion
import com.project.nepantla.tipoDeDisco
import com.project.nepantla.tipoPorCantidad

// ---------- Discografía y canciones populares (sin Android) ----------

enum class TipoLanzamiento(val plural: String) {
    ALBUM("Álbumes"), EP("EP"), SENCILLO("Sencillos")
}

class Discografia(
    val albumes: List<GrupoAlbum>,
    val eps: List<GrupoAlbum>,
    val sencillos: List<GrupoAlbum>
) {
    fun de(tipo: TipoLanzamiento) = when (tipo) {
        TipoLanzamiento.ALBUM -> albumes
        TipoLanzamiento.EP -> eps
        TipoLanzamiento.SENCILLO -> sencillos
    }
    val total: Int get() = albumes.size + eps.size + sencillos.size
}

// Ordena por `primero` y desempata por el texto normalizado, que se calcula una sola vez por
// elemento (compareBy { normalizar(…) } lo recalcularía en cada comparación). Orden estable.
private fun <T> List<T>.ordenarYLuegoPor(primero: Comparator<in T>, texto: (T) -> String): List<T> =
    map { it to Normalizacion.normalizar(texto(it)) }
        .sortedWith { a, b -> primero.compare(a.first, b.first).takeIf { it != 0 } ?: a.second.compareTo(b.second) }
        .map { it.first }

object ClasificadorLanzamientos {
    // La misma regla que las etiquetas (MarcasAlbum.kt). Una canción suelta va con los sencillos; el montón de
    // las que no tienen álbum, según cuántas son
    fun tipo(album: GrupoAlbum): TipoLanzamiento {
        val tipo = tipoDeDisco(album.nombre, album.pistas)
        return when (if (tipo == TipoDisco.CANCION) tipoPorCantidad(album.pistas) else tipo) {
            TipoDisco.ALBUM -> TipoLanzamiento.ALBUM
            TipoDisco.EP -> TipoLanzamiento.EP
            TipoDisco.SINGLE, TipoDisco.CANCION -> TipoLanzamiento.SENCILLO
        }
    }

    fun clasificar(albumes: List<GrupoAlbum>): Discografia {
        val porTipo = albumes.groupBy { tipo(it) }
        // Primero lo más reciente (por fecha de agregado), después por nombre
        val orden = compareByDescending<GrupoAlbum> { g -> g.pistas.maxOfOrNull { it.fechaAgregada } ?: 0L }
        return Discografia(
            albumes = porTipo[TipoLanzamiento.ALBUM].orEmpty().ordenarYLuegoPor(orden) { it.nombre },
            eps = porTipo[TipoLanzamiento.EP].orEmpty().ordenarYLuegoPor(orden) { it.nombre },
            sencillos = porTipo[TipoLanzamiento.SENCILLO].orEmpty().ordenarYLuegoPor(orden) { it.nombre }
        )
    }
}

// «Aparece en»: los álbumes (o recopilaciones) donde el artista figura sin ser su dueño
fun agruparApareceEn(canciones: List<Cancion>): List<GrupoAlbum> =
    com.project.nepantla.agruparAlbumes(canciones)

class Populares(
    val canciones: List<Cancion>,
    // true = hay reproducciones reales; false = es solo un orden de la biblioteca (no se llama «popular»)
    val conReproducciones: Boolean
)

object CancionesPopulares {
    // Con historial: las más reproducidas (solo las que tienen reproducciones). Sin historial
    // NO se inventa popularidad: se ofrece un orden razonable de la biblioteca, que se rotula
    // como «Canciones»: primero las pistas iniciales de sus álbumes y después por título.
    fun de(canciones: List<Cancion>, veces: Map<Long, Int>, limite: Int = 5): Populares {
        val conDatos = canciones.filter { (veces[it.id] ?: 0) > 0 }
        if (conDatos.isNotEmpty()) {
            val orden = conDatos
                .ordenarYLuegoPor(compareByDescending { veces[it.id] ?: 0 }) { it.titulo }
                .take(limite)
            return Populares(orden, true)
        }
        val razonable = canciones
            .ordenarYLuegoPor(compareBy { if (it.pista > 0) it.pista else Int.MAX_VALUE }) { it.titulo }
            .take(limite)
        return Populares(razonable, false)
    }
}
