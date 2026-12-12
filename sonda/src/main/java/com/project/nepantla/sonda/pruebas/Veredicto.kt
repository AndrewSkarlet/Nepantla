package com.project.nepantla.sonda.pruebas

/** Cómo terminó la ruta de un stream, según el hilo de audio_flinger que lo atendió. */
object Veredicto {
    const val DIRECTO = "directo"
    const val MEZCLADOR = "mezclador"
    const val OFFLOAD = "offload"
    const val MMAP = "mmap"
    const val BIT_PERFECT = "bit_perfect"
    const val MMAP_PROBABLE = "mmap_probable"
    const val SIN_DATOS = "sin_datos"
    const val NO_ABRIO = "no_abrio"

    /** Veredictos en los que el stream no pasó por el mezclador del sistema. */
    val SIN_MEZCLADOR = setOf(DIRECTO, OFFLOAD, MMAP, BIT_PERFECT)

    fun de(abrio: Boolean, hilo: HiloAudio?, sharingObtenido: String?): String = when {
        !abrio -> NO_ABRIO
        hilo != null -> when {
            hilo.tipo == "DIRECT" -> DIRECTO
            hilo.tipo == "OFFLOAD" -> OFFLOAD
            hilo.tipo.startsWith("MMAP") -> MMAP
            hilo.tipo == "BIT_PERFECT" -> BIT_PERFECT
            else -> MEZCLADOR // MIXER, DUPLICATING, SPATIALIZER
        }
        // Sin dumpsys: AAudio EXCLUSIVE concedido implica MMAP
        sharingObtenido == "EXCLUSIVE" -> MMAP_PROBABLE
        else -> SIN_DATOS
    }
}
