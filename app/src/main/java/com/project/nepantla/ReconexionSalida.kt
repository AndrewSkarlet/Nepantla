package com.project.nepantla

// Pruebas de la #7.20 (Motorola): el puerto USB-C perdió el contacto con los EarPods sin que
// nadie los tocara; Android los quitó y Nepantla pausó. Si el MISMO dispositivo (nombre y
// tipo) vuelve, se reabre la salida en él y se avisa «Reconectado: …»:
// - en RECONEXION_MICROCORTE_MS o menos (un microcorte) sigue sonando, si la pausa fue por
//   la desconexión;
// - hasta RECONEXION_MAXIMA_MS, se queda en pausa.
// Si el usuario da play estando en el altavoz por una desconexión de hace menos de
// AVISO_ALTAVOZ_MS, se avisa «Sonando por el altavoz».
const val RECONEXION_MICROCORTE_MS = 5_000L
const val RECONEXION_MAXIMA_MS = 30_000L
const val AVISO_ALTAVOZ_MS = 10 * 60_000L

class ReconexionSalida(
    private val microcorteMs: Long = RECONEXION_MICROCORTE_MS,
    private val ventanaReconexionMs: Long = RECONEXION_MAXIMA_MS,
    private val ventanaAvisoAltavozMs: Long = AVISO_ALTAVOZ_MS
) {
    enum class Reconexion {
        // No es el que se fue (u otro, o tarde)
        NO,
        // Microcorte: reabrir y seguir sonando (si la pausa fue por la desconexión)
        SEGUIR,
        // Reabrir en él, pero en pausa
        EN_PAUSA
    }

    data class Ido(val nombre: String, val tipo: Int, val cuandoMs: Long)

    var ido: Ido? = null
        private set
    // La pausa vino de la desconexión (no del usuario)
    var pausaPorDesconexion = false
        private set

    // Se fue el dispositivo que sonaba (ACTION_AUDIO_BECOMING_NOISY)
    fun desconectado(nombre: String?, tipo: Int?, ahoraMs: Long) {
        if (nombre.isNullOrBlank() || tipo == null || tipo == ReglaSalida.ALTAVOZ) return
        ido = Ido(nombre, tipo, ahoraMs)
        pausaPorDesconexion = true
    }

    // El usuario tocó reproducir o pausar: la pausa ya no es «por la desconexión»
    fun ordenDelUsuario() {
        pausaPorDesconexion = false
    }

    // Llegó un dispositivo: ¿es el mismo que se fue, y a tiempo? Lo consume (solo una vez)
    fun reconectado(nombre: String?, tipo: Int?, ahoraMs: Long): Reconexion {
        val i = ido ?: return Reconexion.NO
        val pasado = ahoraMs - i.cuandoMs
        if (nombre != i.nombre || tipo != i.tipo || pasado > ventanaReconexionMs) return Reconexion.NO
        ido = null
        return if (pasado <= microcorteMs && pausaPorDesconexion) Reconexion.SEGUIR else Reconexion.EN_PAUSA
    }

    // Al dar play: ¿suena por el altavoz por una desconexión reciente? (avisa una vez)
    fun avisarAltavoz(tipoActual: Int?, ahoraMs: Long): Boolean {
        val i = ido ?: return false
        if (tipoActual != ReglaSalida.ALTAVOZ || ahoraMs - i.cuandoMs > ventanaAvisoAltavozMs) return false
        ido = null
        return true
    }
}
