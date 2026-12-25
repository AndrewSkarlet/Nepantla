package com.project.nepantla

import android.content.Context
import com.project.nepantla.busqueda.local.IndiceLocal
import com.project.nepantla.busqueda.local.ListaBuscable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

// ---------- La biblioteca lista para buscar ----------
//
// El índice se construye UNA vez por lectura de la biblioteca (los datos nuevos son listas
// nuevas) y en segundo plano: lo piden la pantalla al abrirse (para tenerlo listo) y la
// primera búsqueda, que si llega antes espera al mismo trabajo en vez de repetirlo. Los
// metadatos adicionales (género, compositor, año, archivo…) se leen después, aparte, y se
// añaden como capa secundaria sin tocar la principal.

internal class BibliotecaBuscable(
    val indice: IndiceLocal,
    canciones: List<Cancion>,
    albumes: List<GrupoAlbum>,
    artistas: List<Pair<String, List<Cancion>>>
) {
    // Para volver de un resultado (que solo trae identificadores) a lo que la app abre
    val cancionPorId: Map<Long, Cancion> = canciones.associateBy { it.id }
    val albumPorClave: Map<String, GrupoAlbum> = albumes.associateBy { it.clave }
    val artistaPorNombre: Map<String, List<Cancion>> = artistas.toMap()
}

internal object BusquedaLocal {
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private class Entrada(
        val canciones: List<Cancion>,
        val albumes: List<GrupoAlbum>,
        val artistas: List<Pair<String, List<Cancion>>>,
        val lista: Deferred<BibliotecaBuscable>
    )

    @Volatile
    private var actual: Entrada? = null

    // Con `contexto`, además lee los metadatos adicionales (una vez, en segundo plano)
    fun preparar(
        canciones: List<Cancion>,
        albumes: List<GrupoAlbum>,
        artistas: List<Pair<String, List<Cancion>>>,
        contexto: Context? = null
    ): Deferred<BibliotecaBuscable> {
        val entrada = synchronized(this) {
            actual?.takeIf { it.canciones === canciones && it.albumes === albumes && it.artistas === artistas }
                ?: Entrada(
                    canciones, albumes, artistas,
                    alcance.async {
                        BibliotecaBuscable(IndiceLocal.construir(canciones, albumes, artistas), canciones, albumes, artistas)
                    }
                ).also { nueva ->
                    actual = nueva
                    if (contexto != null) {
                        val app = contexto.applicationContext
                        alcance.launch {
                            val biblioteca = nueva.lista.await()
                            val extras = leerExtras(app, canciones.map { it.id })
                            biblioteca.indice.agregarSecundarios(extras.mapValues { IndiceLocal.textosSecundarios(it.value) })
                        }
                    }
                }
        }
        return entrada.lista
    }

    suspend fun de(
        canciones: List<Cancion>,
        albumes: List<GrupoAlbum>,
        artistas: List<Pair<String, List<Cancion>>>
    ): BibliotecaBuscable = preparar(canciones, albumes, artistas).await()
}

internal fun automaticasBuscables(armadas: Map<PlaylistAutomatica, List<Cancion>>): List<ListaBuscable> =
    armadas.map { (p, canciones) -> ListaBuscable(p.clave, p.titulo, true, canciones.size, canciones.firstOrNull()?.id) }

// Lo que se puede encontrar además de canciones, álbumes y artistas: tus listas y las
// automáticas, con la portada de su primera canción
internal fun listasBuscables(
    colecciones: Colecciones, porId: Map<Long, Cancion>, veces: Map<Long, Int>, recientes: List<Long> = emptyList()
): List<ListaBuscable> {
    val favoritas = cancionesDeLista(LISTA_FAVORITAS, porId, colecciones, veces)
    val masEscuchadas = cancionesDeLista(LISTA_MAS_ESCUCHADAS, porId, colecciones, veces)
    return buildList {
        add(ListaBuscable(LISTA_FAVORITAS, tituloDeLista(LISTA_FAVORITAS), true, favoritas.size, favoritas.firstOrNull()?.id))
        add(ListaBuscable(LISTA_MAS_ESCUCHADAS, tituloDeLista(LISTA_MAS_ESCUCHADAS), true, masEscuchadas.size, masEscuchadas.firstOrNull()?.id))
        addAll(automaticasBuscables(PlaylistsAutomaticas.listas))
        colecciones.listas.forEach { (nombre, ids) ->
            val presentes = ids.mapNotNull { porId[it] }
            // La portada es la de la primera canción SEGÚN el orden de la lista, como en Playlist
            val enOrden = ordenarCanciones(presentes, colecciones.orden(nombre), extrasEnCache(ids), veces, recientes)
            add(ListaBuscable(nombre, nombre, false, presentes.size, enOrden.firstOrNull()?.id))
        }
    }
}
