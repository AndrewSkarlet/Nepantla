package com.project.nepantla.busqueda

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

// ---------- Contrato de los proveedores de búsqueda ----------
//
// Cada fuente de contenido (la biblioteca local hoy; otras fuentes en el futuro) implementa
// SearchProvider. El motor central no sabe de dónde vienen los datos; los proveedores no
// saben nada unos de otros.

enum class EstadoProveedor {
    INICIALIZANDO,   // preparándose (p. ej. construyendo su índice)
    DISPONIBLE,
    DEGRADADO,       // responde, pero con limitaciones (lento, datos parciales)
    NO_DISPONIBLE    // no se le consulta (sin conexión, sin sesión…)
}

sealed interface ErrorBusqueda {
    data object TiempoAgotado : ErrorBusqueda
    data class NoDisponible(val motivo: String) : ErrorBusqueda
    data class Interno(val causa: Throwable?) : ErrorBusqueda
}

sealed interface RespuestaProveedor {
    data class Exito(val resultados: List<Resultado>) : RespuestaProveedor
    data class Fallo(val error: ErrorBusqueda) : RespuestaProveedor
}

interface SearchProvider {
    val id: String                         // estable: se guarda en cada resultado
    val nombre: String                     // para mostrar
    val procedencia: Procedencia
    val tiposSoportados: Set<TipoContenido>
    val capacidades: Set<Capacidad>        // lo más que puede ofrecer; cada resultado precisa las suyas
    val estado: StateFlow<EstadoProveedor>

    // Debe devolver Fallo en vez de lanzar excepciones esperables. Los proveedores que hacen
    // red o disco trabajan fuera del hilo principal y respetan la cancelación.
    suspend fun buscar(consulta: Consulta): RespuestaProveedor
}

// Consulta a un proveedor sin que nada suyo pueda romper a quien llama:
//  · con tiempo máximo propio (cada proveedor el suyo),
//  · sin consultarlo si está NO_DISPONIBLE,
//  · cualquier excepción del proveedor se vuelve un Fallo,
//  · la cancelación de quien llama sí se respeta.
suspend fun SearchProvider.buscarSeguro(consulta: Consulta, tiempoMaximoMs: Long): RespuestaProveedor {
    if (estado.value == EstadoProveedor.NO_DISPONIBLE) {
        return RespuestaProveedor.Fallo(ErrorBusqueda.NoDisponible("$nombre no está disponible"))
    }
    return try {
        withTimeoutOrNull(tiempoMaximoMs) { buscar(consulta) }
            ?: RespuestaProveedor.Fallo(ErrorBusqueda.TiempoAgotado)
    } catch (e: CancellationException) {
        // Si quien llama fue cancelado, se propaga. Si un proveedor lanzó una cancelación por
        // su cuenta, es un fallo suyo y no debe arrastrar a los demás.
        currentCoroutineContext().ensureActive()
        RespuestaProveedor.Fallo(ErrorBusqueda.Interno(e))
    } catch (e: Throwable) {
        RespuestaProveedor.Fallo(ErrorBusqueda.Interno(e))
    }
}
