package com.project.nepantla.busqueda

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

// ---------- Coordinador de búsqueda ----------
//
// Consulta a varios proveedores a la vez y junta lo que respondan. Hoy solo está conectado el
// proveedor de la biblioteca local; cuando exista otro, basta añadirlo a la lista.
//
//  · Consultas simultáneas, cada proveedor con su PROPIO tiempo de espera.
//  · Si uno falla o tarda, los demás responden igual: los resultados son parciales y el
//    estado de cada proveedor queda a la vista.
//  · Ranking global: la relevancia solo es comparable dentro de un proveedor, así que cada una
//    se lleva a 0–1 respecto a la mejor de ese proveedor; a igualdad, lo local primero.
//  · NO deduplica ni fusiona: lo mismo encontrado por dos proveedores aparece dos veces, cada
//    uno con su proveedor, su identificador y su procedencia.
//  · El local nunca depende de los demás ni de la red.

// Cómo le fue a cada proveedor con la consulta
sealed interface EstadoConsulta {
    val proveedorId: String
    val nombre: String
    data class Respondio(override val proveedorId: String, override val nombre: String, val cantidad: Int, val ms: Long) : EstadoConsulta
    data class Fallo(override val proveedorId: String, override val nombre: String, val error: ErrorBusqueda, val ms: Long) : EstadoConsulta
    data class Pendiente(override val proveedorId: String, override val nombre: String) : EstadoConsulta
}

data class BusquedaFederada(
    val resultados: List<Resultado>,       // ya en orden global
    val estados: List<EstadoConsulta>,     // uno por proveedor, en el orden en que se registraron
    val completa: Boolean                  // false mientras algún proveedor no ha respondido
) {
    val parcial: Boolean get() = estados.any { it is EstadoConsulta.Fallo }
}

class CoordinadorBusqueda(
    private val proveedores: () -> List<SearchProvider>,
    private val tiempoPorProveedorMs: (SearchProvider) -> Long = { PREDETERMINADO_MS }
) {
    constructor(vararg proveedores: SearchProvider, tiempoPorProveedorMs: Long = PREDETERMINADO_MS) :
        this({ proveedores.toList() }, { tiempoPorProveedorMs })

    // Espera a todos (o a sus tiempos) y devuelve el resultado completo
    suspend fun buscar(consulta: Consulta): BusquedaFederada {
        val lista = proveedores()
        val respuestas = coroutineScope {
            lista.map { p -> async { consultar(p, consulta) } }.awaitAll()
        }
        return combinar(lista, respuestas.toMap(), completa = true)
    }

    // Emite cada vez que responde un proveedor: el rápido (el local) se ve sin esperar al lento
    fun buscarProgresivo(consulta: Consulta): Flow<BusquedaFederada> = channelFlow {
        val lista = proveedores()
        val recibidas = ConcurrentHashMap<String, Pair<RespuestaProveedor, Long>>()
        send(combinar(lista, emptyMap(), completa = lista.isEmpty()))
        lista.forEach { p ->
            launch {
                val (_, respuesta) = consultar(p, consulta)
                recibidas[p.id] = respuesta
                send(combinar(lista, recibidas.toMap(), completa = recibidas.size == lista.size))
            }
        }
    }

    private suspend fun consultar(p: SearchProvider, consulta: Consulta): Pair<String, Pair<RespuestaProveedor, Long>> {
        val inicio = System.nanoTime()
        val respuesta = p.buscarSeguro(consulta, tiempoPorProveedorMs(p))
        return p.id to (respuesta to (System.nanoTime() - inicio) / 1_000_000)
    }

    private fun combinar(
        lista: List<SearchProvider>,
        respuestas: Map<String, Pair<RespuestaProveedor, Long>>,
        completa: Boolean
    ): BusquedaFederada {
        val estados = ArrayList<EstadoConsulta>()
        val todos = ArrayList<Resultado>()
        for (p in lista) {
            val r = respuestas[p.id]
            when (val resp = r?.first) {
                null -> estados += EstadoConsulta.Pendiente(p.id, p.nombre)
                is RespuestaProveedor.Fallo -> estados += EstadoConsulta.Fallo(p.id, p.nombre, resp.error, r.second)
                is RespuestaProveedor.Exito -> {
                    estados += EstadoConsulta.Respondio(p.id, p.nombre, resp.resultados.size, r.second)
                    // Su relevancia pasa a 0–1 respecto a la mejor de ese mismo proveedor
                    val mejor = resp.resultados.maxOfOrNull { it.relevancia }?.takeIf { it > 0 } ?: 1.0
                    resp.resultados.forEach { todos += it.copy(relevancia = it.relevancia / mejor) }
                }
            }
        }
        val orden = todos.withIndex().sortedWith(
            compareByDescending<IndexedValue<Resultado>> { it.value.relevancia }
                .thenBy { if (it.value.procedencia is Procedencia.Local) 0 else 1 }
                .thenBy { it.index }
        )
        return BusquedaFederada(orden.map { it.value }, estados, completa)
    }

    companion object {
        const val PREDETERMINADO_MS = 5_000L
    }
}
