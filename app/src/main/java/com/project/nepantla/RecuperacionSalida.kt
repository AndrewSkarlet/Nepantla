package com.project.nepantla

// ---------- Cuánto insistir cuando la salida de audio se pierde ----------
//
// Al conectar unos audífonos Bluetooth, Android puede cambiar de salida varias veces en unos segundos. Antes, a la cuarta en 10 s
// la música quedaba en pausa para siempre. Ahora las primeras se reabren ya, y después se espera cada vez más, un minuto en total.
// Solo cuentan las seguidas: si la salida aguantó, se empieza de nuevo.
class RecuperacionSalida(
    private val inmediatas: Int = 3,
    private val esperasMs: List<Long> = listOf(2_000, 4_000, 8_000, 16_000, 30_000),
    private val aguantoMs: Long = 10_000
) {
    private var seguidas = 0
    // Cuándo se iba a abrir la última
    private var abiertaEn = 0L

    // Cuántos ms esperar antes de abrir otra (0 = ya); null = no más
    fun perdida(ahoraMs: Long): Long? {
        if (ahoraMs - abiertaEn > aguantoMs) seguidas = 0
        seguidas++
        val espera = if (seguidas <= inmediatas) 0L else esperasMs.getOrNull(seguidas - inmediatas - 1)
        if (espera == null) seguidas = 0 // El siguiente play empieza de cero
        else abiertaEn = ahoraMs + espera
        return espera
    }
}
