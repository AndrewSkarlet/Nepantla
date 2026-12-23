package com.project.nepantla.busqueda

// ---------- Modelo común de resultados ----------
//
// Lo que cualquier proveedor devuelve, local o remoto. No se asume que todos ofrezcan los
// mismos metadatos ni las mismas capacidades: lo que falta es null, y lo que se puede hacer
// con el resultado (abrir, reproducir…) lo dice `capacidades` y `acceso`.
//
// Esta fase NO deduplica ni fusiona resultados de distintos proveedores: cada uno conserva su
// proveedor, su identificador original y su procedencia.

// LETRA: una canción encontrada por lo que dice su letra (con la línea en `detalle`)
enum class TipoContenido { CANCION, ALBUM, ARTISTA, LISTA, LETRA }

// De dónde viene un resultado (para mostrarlo claramente en la interfaz)
sealed interface Procedencia {
    val nombre: String
    data object Local : Procedencia { override val nombre = "En tu teléfono" }
    data class Remota(override val nombre: String) : Procedencia
}

enum class Capacidad { REPRODUCIR, ABRIR, AGREGAR_A_LA_FILA }

// Lo necesario para abrir o reproducir el resultado; cada proveedor lo entiende a su manera
sealed interface Acceso {
    // Algo de la biblioteca local: la clave es la que usa la app (id de canción, identidad
    // de álbum, nombre de artista o de lista)
    data class Local(val tipo: TipoContenido, val clave: String) : Acceso

    // Algo que vive fuera: dirección y datos que el proveedor necesite para resolverlo
    data class Remoto(val direccion: String, val datos: Map<String, String> = emptyMap()) : Acceso

    data object Ninguno : Acceso
}

data class Resultado(
    val proveedorId: String,            // quién lo encontró
    val idOriginal: String,             // identificador del elemento en ese proveedor
    val tipo: TipoContenido,
    val titulo: String,
    val artista: String? = null,
    val album: String? = null,
    val duracionMs: Long? = null,       // cuando el proveedor la conoce
    val procedencia: Procedencia,
    val relevancia: Double,             // solo comparable con resultados del mismo proveedor
    val acceso: Acceso = Acceso.Ninguno,
    val capacidades: Set<Capacidad> = emptySet(),
    val detalle: String? = null,        // LETRA: la línea encontrada
    val posicionMs: Long? = null        // LETRA: dónde se canta; null = la letra no está sincronizada
)

data class Consulta(
    val texto: String,
    val limite: Int = 50,                                  // por tipo de contenido
    val tipos: Set<TipoContenido> = TipoContenido.entries.toSet()
)
