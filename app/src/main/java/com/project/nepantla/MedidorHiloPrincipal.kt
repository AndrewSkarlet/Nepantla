package com.project.nepantla

// Bloque 7, punto 3: cuánto tarda el hilo principal en cada orden del reproductor (cambiar
// de pista, reproducir/pausar, sondear el motor). Cada medición deja una traza (Perfetto /
// systrace: «nepantla:<nombre>») y, si pasa del límite, un evento en el diagnóstico.
object MedidorHiloPrincipal {
    // Más que esto ya se nota (un cuadro a 60 Hz son 16.7 ms)
    const val LIMITE_MS = 32L

    data class Medida(val veces: Long, val ultimaMs: Double, val maxMs: Double)

    private val medidas = HashMap<String, Medida>()

    // Lo que se reportó como lento (para no repetir el mismo evento sin parar)
    var alPasarDelLimite: ((nombre: String, ms: Double) -> Unit)? = null

    @Synchronized
    fun anotar(nombre: String, ms: Double) {
        val m = medidas[nombre]
        medidas[nombre] = Medida((m?.veces ?: 0) + 1, ms, maxOf(m?.maxMs ?: 0.0, ms))
    }

    @Synchronized
    fun medida(nombre: String): Medida? = medidas[nombre]

    @Synchronized
    fun todas(): Map<String, Medida> = HashMap(medidas)

    @Synchronized
    fun olvidar() = medidas.clear()

    inline fun <T> medir(nombre: String, bloque: () -> T): T {
        android.os.Trace.beginSection("nepantla:$nombre")
        val t = System.nanoTime()
        try {
            return bloque()
        } finally {
            val ms = (System.nanoTime() - t) / 1e6
            android.os.Trace.endSection()
            anotar(nombre, ms)
            if (ms > LIMITE_MS) alPasarDelLimite?.invoke(nombre, ms)
        }
    }

    // Resumen para el informe: «handleSeek 12× · máx 4.1 ms · última 0.8 ms; …»
    fun resumen(): String {
        val t = todas()
        if (t.isEmpty()) return "Sin mediciones"
        return t.entries.sortedByDescending { it.value.maxMs }.joinToString("; ") { (n, m) ->
            "$n ${m.veces}× · máx ${"%.1f".format(java.util.Locale.ROOT, m.maxMs)} ms · última ${"%.1f".format(java.util.Locale.ROOT, m.ultimaMs)} ms"
        }
    }
}
