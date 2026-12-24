package com.project.nepantla

// ---------- Cola guardada: lógica pura (0.14.0 #4) ----------
//
// Si Android mata el proceso, la cola, la canción y la posición se recuperan al volver a
// arrancar el servicio (en pausa: nunca empieza a sonar sola). Aquí va lo que se puede probar
// sin Android: qué se restaura cuando faltan canciones, el orden original del aleatorio, la
// firma de la cola y cuándo escribir. El almacén (SQLite) y la lectura de MediaStore están en
// AlmacenCola.kt.

// Versión del formato guardado; una desconocida no se restaura (tampoco se borra)
const val VERSION_COLA_GUARDADA = 1

// Cada cuánto se guarda la posición mientras suena (lo demás se guarda al cambiar)
const val INTERVALO_GUARDAR_POSICION_MS = 30_000L

// Espera antes de reescribir la cola tras un cambio: junta las ráfagas (arrastrar, agregar varias)
const val ESPERA_GUARDAR_COLA_MS = 2_000L

// Cuántos ids caben en cada consulta «_id IN (…)» a MediaStore
const val TANDA_CONSULTA_COLA = 500

// Una fila de la cola, en el orden en que suena. `uri` solo en las canciones propias (id < 0):
// su id es un hash del URI y no se puede deshacer; en las de un .cue, con PREFIJO_CUE. `posOriginal`: su lugar en el orden original
// (solo con el aleatorio encendido). `playlist` (0.16.0 #4A): la clave de la playlist desde la que se
// eligió (para su EQ) u ORIGEN_CANCIONES; null = de ninguna de las dos (y todas las colas guardadas antes).
data class FilaCola(val mediaId: Long, val uri: String?, val posOriginal: Int?, val playlist: String? = null)

// La fila única de estado
data class EstadoCola(
    val version: Int,
    val indice: Int,
    val mediaIdActual: Long?,
    val posicionMs: Long,
    val repeticion: Int, // ModoRepeticion.codigo
    val aleatorio: Boolean,
    val bloqueadas: Int = 0, // Las siguientes con candado (0.30.0 #1)
    val infinita: Boolean = false // ∞ (0.30.0 #2)
)

// Lo que se aplica al reproductor: índices (sobre las filas que se conservan) y posición
data class PlanRestauracion(
    // Índices de las filas guardadas que se conservan, en el orden en que suenan
    val conservadas: List<Int>,
    // Índice de la actual dentro de `conservadas`
    val indice: Int,
    val posicionMs: Long,
    val repeticion: Int,
    // Orden original como índices dentro de `conservadas` (null = sin aleatorio)
    val ordenOriginal: List<Int>?,
    val bloqueadas: Int = 0,
    val infinita: Boolean = false
)

// Decide qué restaurar. `existe(i)` dice si la fila i sigue existiendo. null = nada que restaurar
// (cola vacía, ninguna canción existe o versión desconocida): en ese caso no se borra lo guardado.
fun planRestauracion(filas: List<FilaCola>, estado: EstadoCola?, existe: (Int) -> Boolean): PlanRestauracion? {
    if (estado == null || estado.version != VERSION_COLA_GUARDADA || filas.isEmpty()) return null
    val conservadas = filas.indices.filter(existe)
    if (conservadas.isEmpty()) return null
    val guardada = indiceGuardado(filas, estado)
    // La actual sigue: su lugar entre las conservadas y su posición. Si no: la siguiente que exista
    // (o la anterior, si no hay siguiente), desde el principio.
    val (indice, posicion) = when {
        guardada in conservadas -> conservadas.indexOf(guardada) to estado.posicionMs.coerceAtLeast(0)
        conservadas.any { it > guardada } -> conservadas.indexOfFirst { it > guardada } to 0L
        else -> conservadas.lastIndex to 0L
    }
    return PlanRestauracion(
        conservadas = conservadas,
        indice = indice,
        posicionMs = posicion,
        repeticion = ModoRepeticion.deCodigo(estado.repeticion).codigo,
        ordenOriginal = if (estado.aleatorio) ordenOriginalDe(filas, conservadas) else null,
        // Las que siguen ahí, detrás de la que queda como actual
        bloqueadas = conservadas.drop(indice + 1).count { it in guardada + 1..guardada + estado.bloqueadas },
        infinita = estado.infinita
    )
}

// El índice guardado, comprobado contra el id de la actual. Si no coinciden (no debería pasar),
// la fila más cercana con ese id; si no hay, el índice tal cual (acotado).
internal fun indiceGuardado(filas: List<FilaCola>, estado: EstadoCola): Int {
    val i = estado.indice.coerceIn(0, filas.lastIndex)
    val id = estado.mediaIdActual ?: return i
    if (filas[i].mediaId == id) return i
    return filas.indices.filter { filas[it].mediaId == id }.minByOrNull { kotlin.math.abs(it - i) } ?: i
}

// Orden original de las conservadas (índices dentro de `conservadas`). Si las posiciones
// guardadas no están completas o se repiten, null: se restaura sin aleatorio (el orden en que
// sonaba se conserva).
internal fun ordenOriginalDe(filas: List<FilaCola>, conservadas: List<Int>): List<Int>? {
    val pos = conservadas.map { filas[it].posOriginal ?: return null }
    if (pos.toSet().size != pos.size) return null
    return conservadas.indices.sortedBy { pos[it] }
}

// Firma de la cola (orden en que suena y orden original): si no cambió, no se reescribe.
// FNV-1a de 64 bits sobre los ids y las posiciones originales.
fun firmaCola(filas: List<FilaCola>): Long {
    var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
    fun mezclar(v: Long) {
        var x = v
        repeat(8) {
            h = h xor (x and 0xff)
            h *= 0x100000001b3L
            x = x ushr 8
        }
    }
    mezclar(filas.size.toLong())
    for (f in filas) {
        mezclar(f.mediaId)
        mezclar((f.posOriginal ?: -1).toLong())
        // Solo si hay playlist: una cola sin origen da la misma firma que antes de 0.16.0
        f.playlist?.let { p -> mezclar(p.length.toLong()); p.forEach { mezclar(it.code.toLong()) } }
    }
    return h
}

// Posiciones originales para guardar: para cada elemento en el orden en que suena, su lugar en
// el original. `ordenOriginal` son índices de la lista en el orden original (null = sin aleatorio).
fun posicionesOriginales(total: Int, ordenOriginal: List<Int>?): List<Int?> {
    if (ordenOriginal == null || ordenOriginal.size != total) return List(total) { null }
    val pos = arrayOfNulls<Int>(total)
    ordenOriginal.forEachIndexed { lugar, i -> if (i in 0 until total) pos[i] = lugar }
    return if (pos.any { it == null }) List(total) { null } else pos.toList()
}

// ¿Toca guardar la posición? Solo sonando y si pasó el intervalo desde la última vez.
fun debeGuardarPosicion(sonando: Boolean, ultimaMs: Long, ahoraMs: Long, intervaloMs: Long = INTERVALO_GUARDAR_POSICION_MS): Boolean =
    sonando && ahoraMs - ultimaMs >= intervaloMs

// Tandas para las consultas «IN (…)» a MediaStore
fun <T> enTandas(lista: List<T>, tamano: Int = TANDA_CONSULTA_COLA): List<List<T>> = lista.chunked(tamano.coerceAtLeast(1))
