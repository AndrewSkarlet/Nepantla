package com.project.nepantla

import kotlin.math.abs

// ---------- Lo último que se le dijo a Media3 (0.34.1) ----------
//
// Avisarle rehace la fila entera, y se hacía en cada sondeo (una vez por segundo, o cuatro) aunque nada cambiara: con miles de
// canciones, el hilo principal trabajaba toda la música para nada. La posición no hace falta repetirla: avanza sola.

// Más que esto entre la posición que avanza sola y la del motor, y se corrige. Menos es lo que tarda en llegar el sondeo
internal const val DERIVA_MAXIMA_MS = 50L

internal class LoDicho<E : Any>(private val cancion: (E) -> Any, private val duracion: (E) -> Long) {
    private var elementos = arrayOfNulls<Any>(0)
    private var canciones = arrayOfNulls<Any>(0)
    private var duraciones = LongArray(0)
    private var resto: List<Any?>? = null // null = todavía no se dijo nada
    private var posicionMs = 0L
    private var velocidad = 0f
    private var cuando = 0L

    // `velocidad`: 0 = quieta. `resto`: todo lo demás que ve Media3
    fun anotar(lista: List<E>, resto: List<Any?>, posicionMs: Long, velocidad: Float, ahora: Long) {
        // Los mismos arreglos mientras la fila no cambie de largo: esto pasa muchas veces
        if (elementos.size != lista.size) { elementos = arrayOfNulls(lista.size); canciones = arrayOfNulls(lista.size); duraciones = LongArray(lista.size) }
        lista.forEachIndexed { i, e -> elementos[i] = e; canciones[i] = cancion(e); duraciones[i] = duracion(e) }
        this.resto = resto
        this.posicionMs = posicionMs
        this.velocidad = velocidad
        cuando = ahora
    }

    fun cambio(lista: List<E>, resto: List<Any?>, posicionMs: Long, velocidad: Float, ahora: Long): Boolean {
        if (this.resto != resto || this.velocidad != velocidad || lista.size != elementos.size) return true
        if (abs(this.posicionMs + ((ahora - cuando) * velocidad).toLong() - posicionMs) > DERIVA_MAXIMA_MS) return true
        // La misma instancia: una canción repetida en la fila es otro elemento
        return lista.indices.any { i -> lista[i].let { elementos[i] !== it || canciones[i] !== cancion(it) || duraciones[i] != duracion(it) } }
    }
}
