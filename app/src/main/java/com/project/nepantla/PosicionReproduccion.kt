package com.project.nepantla

import kotlin.math.abs

// ---------- Posición mostrada tras una búsqueda ----------
//
// Al soltar la barra, la posición elegida pasa a ser la que se muestra de inmediato.
// El motor tarda unos milisegundos en confirmarla (y un sondeo puede traer todavía la
// posición vieja): mientras tanto se ignoran las posiciones reportadas que no estén
// cerca de la elegida. En cuanto el motor reporta una posición cercana, manda él otra
// vez. Si nunca llega (búsqueda rechazada o fallida), tras `plazoMs` se vuelve a creer
// en lo que reporta, para no quedarse mostrando un valor falso.
class SincronizadorPosicion(
    private val toleranciaMs: Long = 400,
    private val plazoMs: Long = 3_000
) {
    private var objetivoMs: Long? = null
    private var desde = 0L

    val pendiente: Boolean get() = objetivoMs != null

    fun buscar(ms: Long, ahora: Long) {
        objetivoMs = ms.coerceAtLeast(0)
        desde = ahora
    }

    // Se cambió de canción: la búsqueda pendiente ya no aplica
    fun olvidar() {
        objetivoMs = null
    }

    fun posicionVisible(reportadaMs: Long, ahora: Long): Long {
        val objetivo = objetivoMs ?: return reportadaMs
        if (abs(reportadaMs - objetivo) <= toleranciaMs || ahora - desde > plazoMs) {
            objetivoMs = null
            return reportadaMs
        }
        return objetivo
    }
}
