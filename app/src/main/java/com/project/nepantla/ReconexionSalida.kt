package com.project.nepantla

// Pruebas de la #7.20 (Motorola): el puerto USB-C perdió el contacto con los EarPods sin que
// nadie los tocara; Android los quitó y Nepantla pausó. Si el MISMO dispositivo (nombre y
// tipo) vuelve antes de 30 s, se reabre la salida en él, se avisa «Reconectado: …» y, si la
// pausa fue por la desconexión, sigue sonando. Si el usuario da play estando en el altavoz
// por una desconexión reciente, se avisa «Sonando por el altavoz».
class ReconexionSalida(
    private val ventanaReconexionMs: Long = 30_000,
    private val ventanaAvisoAltavozMs: Long = 10 * 60_000
) {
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

    // Llegó un dispositivo: ¿es el mismo que se fue, a tiempo? Lo consume (solo una vez)
    fun reconectado(nombre: String?, tipo: Int?, ahoraMs: Long): Boolean {
        val i = ido ?: return false
        val mismo = nombre == i.nombre && tipo == i.tipo && ahoraMs - i.cuandoMs <= ventanaReconexionMs
        if (mismo) ido = null
        return mismo
    }

    // Al dar play: ¿suena por el altavoz por una desconexión reciente? (avisa una vez)
    fun avisarAltavoz(tipoActual: Int?, ahoraMs: Long): Boolean {
        val i = ido ?: return false
        if (tipoActual != ReglaSalida.ALTAVOZ || ahoraMs - i.cuandoMs > ventanaAvisoAltavozMs) return false
        ido = null
        return true
    }
}
