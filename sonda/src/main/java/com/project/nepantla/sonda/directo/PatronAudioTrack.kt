package com.project.nepantla.sonda.directo

/**
 * Comprueba en el teléfono, leyendo instrucciones arm64 (sin ejecutar nada), cómo crea el propio
 * framework un android::AudioTrack: el tamaño que pide a operator new antes de llamar al constructor
 * vacío, y el desplazamiento en la vtable con que obtiene el subobjeto RefBase antes de incStrong.
 *
 * Patrón (libmedia_jni, Android 14): mov w0,#TAMANO · bl _Znwm@plt · … · bl AudioTrack::AudioTrack()@plt ·
 * … ldur xN,[xN,#DESPLAZAMIENTO] · add x0,… · bl RefBase::incStrong@plt.
 */
object PatronAudioTrack {
    const val NEW = "_Znwm"
    const val CONSTRUCTOR = "_ZN7android10AudioTrackC1Ev"
    const val INC_STRONG = "_ZNK7android7RefBase9incStrongEPKv"

    data class Resultado(
        /** Tamaño pedido a operator new (bytes), si todas las coincidencias dan el mismo. */
        val tamano: Int?,
        /** Desplazamiento (negativo) de la entrada de la vtable con el offset de RefBase. */
        val desplazamientoVbase: Int?,
        val coincidencias: Int,
        val detalle: String,
    ) {
        val valido: Boolean get() = tamano != null && desplazamientoVbase != null
    }

    fun analizar(elf: ElfSimbolos): Resultado {
        if (elf.maquina != ElfSimbolos.EM_AARCH64) return Resultado(null, null, 0, "Solo arm64")
        val texto = elf.seccion(".text") ?: return Resultado(null, null, 0, "Sin sección .text")
        val ranuras = elf.ranurasPlt()
        val cachePlt = HashMap<Long, String?>()
        fun destino(a: Long): String? {
            val i = elf.u32(a) ?: return null
            if (i and 0xFC000000L != 0x94000000L) return null // BL
            val objetivo = a + extender(i and 0x3FFFFFFL, 26) * 4
            return cachePlt.getOrPut(objetivo) { nombrePlt(elf, objetivo, ranuras) }
        }
        val tamanos = mutableSetOf<Int>()
        val desplazamientos = mutableSetOf<Int>()
        var n = 0
        var a = texto.vaddr
        val fin = texto.vaddr + texto.tamano - 4
        while (a < fin) {
            val i = elf.u32(a)
            // mov w0, #imm16 (MOVZ de 32 bits, rd = 0)
            if (i != null && i and 0xFFE0001FL == 0x52800000L && destino(a + 4) == NEW) {
                val tam = ((i ushr 5) and 0xFFFF).toInt()
                val ctor = (1..3).map { a + 4 + 4L * it }.firstOrNull { destino(it) == CONSTRUCTOR }
                if (ctor != null) {
                    n++
                    tamanos += tam
                    // ldur xN, [xN, #imm9] seguido (≤ 3 instrucciones) de bl incStrong
                    for (k in 1..12) {
                        val b = ctor + 4L * k
                        val ins = elf.u32(b) ?: break
                        if (ins and 0xFFE00C00L == 0xF8400000L) {
                            val imm9 = extender((ins ushr 12) and 0x1FF, 9).toInt()
                            if ((1..3).any { destino(b + 4L * it) == INC_STRONG }) { desplazamientos += imm9; break }
                        }
                    }
                }
            }
            a += 4
        }
        return Resultado(
            tamano = tamanos.singleOrNull(),
            desplazamientoVbase = desplazamientos.singleOrNull()?.takeIf { it < 0 && it % 8 == 0 },
            coincidencias = n,
            detalle = "tamaños $tamanos · desplazamientos $desplazamientos",
        )
    }

    /** Nombre del símbolo al que salta un stub de la PLT: adrp x16, página · ldr x17, [x16, #off]. */
    private fun nombrePlt(elf: ElfSimbolos, stub: Long, ranuras: Map<Long, String>): String? {
        val adrp = elf.u32(stub) ?: return null
        val ldr = elf.u32(stub + 4) ?: return null
        if (adrp and 0x9F00001FL != 0x90000010L) return null // adrp x16
        if (ldr and 0xFFC003FFL != 0xF9400211L) return null  // ldr x17, [x16, #imm]
        val immlo = (adrp ushr 29) and 0x3
        val immhi = (adrp ushr 5) and 0x7FFFF
        val pagina = (stub and 0xFFFL.inv()) + (extender((immhi shl 2) or immlo, 21) shl 12)
        val ranura = pagina + ((ldr ushr 10) and 0xFFF) * 8
        return ranuras[ranura]
    }

    private fun extender(v: Long, bits: Int): Long {
        val signo = 1L shl (bits - 1)
        return (v xor signo) - signo
    }
}
