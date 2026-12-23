package com.project.nepantla.busqueda.local

import com.project.nepantla.busqueda.Acceso
import com.project.nepantla.busqueda.Buscador
import com.project.nepantla.busqueda.Campo
import com.project.nepantla.busqueda.Capacidad
import com.project.nepantla.busqueda.Consulta
import com.project.nepantla.busqueda.Documento
import com.project.nepantla.busqueda.ErrorBusqueda
import com.project.nepantla.busqueda.EstadoProveedor
import com.project.nepantla.busqueda.IndiceBusqueda
import com.project.nepantla.busqueda.Procedencia
import com.project.nepantla.busqueda.RespuestaProveedor
import com.project.nepantla.busqueda.Resultado
import com.project.nepantla.busqueda.SearchProvider
import com.project.nepantla.busqueda.TipoCampo
import com.project.nepantla.busqueda.TipoContenido
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

// Una lista de reproducción que se puede encontrar (tuya o automática)
data class ListaBuscable(
    val clave: String,
    val titulo: String,
    val automatica: Boolean = false,
    val cantidad: Int = 0,
    val idPortada: Long? = null   // para pintar su portada en los resultados
)

// Las letras de la biblioteca: su índice y de dónde sacar la línea tal como está escrita
class LetrasBuscables(
    val indice: IndiceLetras,
    // ids → línea encontrada de cada una: el texto y cuándo se canta (null = sin sincronizar)
    val lineas: (List<AciertoLetra>) -> Map<Long, LineaEncontrada>
)

class LineaEncontrada(val texto: String, val tiempoMs: Long?)

// ---------- Proveedor de la biblioteca local ----------
//
// Funciona sin conexión y no depende de ningún otro proveedor. Consulta el índice ya
// construido (IndiceLocal); las listas son pocas y su pequeño índice se rehace solo cuando
// cambian, nunca en cada consulta.
class ProveedorLocal(
    private val indice: IndiceLocal,
    private val listas: () -> List<ListaBuscable> = { emptyList() },
    private val calculo: CoroutineDispatcher = Dispatchers.Default,
    // null: aún no se leen (se buscan canciones, álbumes… igual)
    private val letras: () -> LetrasBuscables? = { null }
) : SearchProvider {

    override val id: String = ID
    override val nombre: String = "Tu teléfono"
    override val procedencia: Procedencia = Procedencia.Local
    override val tiposSoportados: Set<TipoContenido> = TipoContenido.entries.toSet()
    override val capacidades: Set<Capacidad> = setOf(Capacidad.REPRODUCIR, Capacidad.ABRIR, Capacidad.AGREGAR_A_LA_FILA)
    private val _estado = MutableStateFlow(EstadoProveedor.DISPONIBLE)
    override val estado: StateFlow<EstadoProveedor> = _estado.asStateFlow()

    private class IndiceListas(val listas: List<ListaBuscable>, val indice: IndiceBusqueda)

    private val cancionPorId by lazy { indice.canciones.associateBy { it.id } }

    @Volatile
    private var cacheListas: IndiceListas? = null

    private fun indiceDeListas(): IndiceListas {
        val actuales = listas()
        cacheListas?.let { if (it.listas == actuales) return it }
        return IndiceListas(
            actuales,
            IndiceBusqueda.construir(actuales.map { Documento(listOf(Campo(TipoCampo.TITULO, it.titulo))) })
        ).also { cacheListas = it }
    }

    override suspend fun buscar(consulta: Consulta): RespuestaProveedor = withContext(calculo) {
        try {
            val salida = ArrayList<Resultado>()
            val limite = consulta.limite

            if (TipoContenido.CANCION in consulta.tipos) {
                for (m in Buscador.buscar(consulta.texto, indice.capasCanciones(), limite)) {
                    val c = indice.canciones[m.documento]
                    salida += Resultado(
                        proveedorId = ID, idOriginal = c.id.toString(), tipo = TipoContenido.CANCION,
                        titulo = c.titulo, artista = c.artista, album = c.album, duracionMs = c.duracionMs.takeIf { it > 0 },
                        procedencia = procedencia, relevancia = m.relevancia,
                        acceso = Acceso.Local(TipoContenido.CANCION, c.id.toString()),
                        capacidades = setOf(Capacidad.REPRODUCIR, Capacidad.AGREGAR_A_LA_FILA)
                    )
                }
            }
            currentCoroutineContext().ensureActive()
            if (TipoContenido.ALBUM in consulta.tipos) {
                for (m in Buscador.buscar(consulta.texto, listOf(indice.indiceAlbumes), limite)) {
                    val a = indice.albumes[m.documento]
                    salida += Resultado(
                        proveedorId = ID, idOriginal = a.clave, tipo = TipoContenido.ALBUM,
                        titulo = a.nombre, artista = a.artista.ifBlank { null }, album = a.nombre,
                        procedencia = procedencia, relevancia = m.relevancia,
                        acceso = Acceso.Local(TipoContenido.ALBUM, a.clave),
                        capacidades = setOf(Capacidad.ABRIR, Capacidad.REPRODUCIR)
                    )
                }
            }
            currentCoroutineContext().ensureActive()
            if (TipoContenido.ARTISTA in consulta.tipos) {
                for (m in Buscador.buscar(consulta.texto, listOf(indice.indiceArtistas), limite)) {
                    val nombreArtista = indice.artistas[m.documento].first
                    salida += Resultado(
                        proveedorId = ID, idOriginal = nombreArtista, tipo = TipoContenido.ARTISTA,
                        titulo = nombreArtista, artista = nombreArtista,
                        procedencia = procedencia, relevancia = m.relevancia,
                        acceso = Acceso.Local(TipoContenido.ARTISTA, nombreArtista),
                        capacidades = setOf(Capacidad.ABRIR, Capacidad.REPRODUCIR)
                    )
                }
            }
            currentCoroutineContext().ensureActive()
            if (TipoContenido.LISTA in consulta.tipos) {
                val del = indiceDeListas()
                for (m in Buscador.buscar(consulta.texto, listOf(del.indice), limite)) {
                    val l = del.listas[m.documento]
                    salida += Resultado(
                        proveedorId = ID, idOriginal = l.clave, tipo = TipoContenido.LISTA,
                        titulo = l.titulo, procedencia = procedencia, relevancia = m.relevancia,
                        acceso = Acceso.Local(TipoContenido.LISTA, l.clave),
                        capacidades = setOf(Capacidad.ABRIR, Capacidad.REPRODUCIR)
                    )
                }
            }
            currentCoroutineContext().ensureActive()
            if (TipoContenido.LETRA in consulta.tipos) letras()?.let { l ->
                val contexto = currentCoroutineContext()
                // A igual coincidencia, por título; solo las canciones que están en la biblioteca
                val aciertos = l.indice.buscar(consulta.texto, { it in cancionPorId }) { contexto.ensureActive() }
                    .sortedWith(compareByDescending<AciertoLetra> { it.relevancia }.thenBy { cancionPorId.getValue(it.id).titulo })
                    .take(minOf(limite, LIMITE_LETRAS))
                val lineas = l.lineas(aciertos)
                for (a in aciertos) {
                    val c = cancionPorId.getValue(a.id)
                    val linea = lineas[a.id] ?: continue // la letra cambió entre medias
                    salida += Resultado(
                        proveedorId = ID, idOriginal = c.id.toString(), tipo = TipoContenido.LETRA,
                        titulo = c.titulo, artista = c.artista, album = c.album, duracionMs = c.duracionMs.takeIf { it > 0 },
                        procedencia = procedencia, relevancia = a.relevancia,
                        acceso = Acceso.Local(TipoContenido.CANCION, c.id.toString()),
                        capacidades = setOf(Capacidad.REPRODUCIR, Capacidad.AGREGAR_A_LA_FILA),
                        detalle = linea.texto, posicionMs = linea.tiempoMs
                    )
                }
            }
            salida.sortByDescending { it.relevancia }
            RespuestaProveedor.Exito(salida)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            RespuestaProveedor.Fallo(ErrorBusqueda.Interno(e))
        }
    }

    companion object {
        const val ID = "local"
        // «amor» está en cientos de letras: más allá de esto conviene escribir más
        const val LIMITE_LETRAS = 50
    }
}
