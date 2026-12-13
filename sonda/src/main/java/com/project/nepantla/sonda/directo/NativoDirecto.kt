package com.project.nepantla.sonda.directo

/** Puente con sonda_directo.cpp. Solo se carga en el proceso «:directo». */
object NativoDirecto {
    init {
        System.loadLibrary("sonda_directo")
    }

    /** [new, ctor, set, start, write, stop, getSampleRate, getOutput, incStrong, decStrong, getStrongCount] */
    external fun configurar(direcciones: LongArray): Boolean

    /** [estadoSet, handle, strongCount, desplazamientoRefBase, codigo (0 = creado, 1 = vtable inválida)] */
    external fun abrir(
        tasa: Int, formato: Int, bytesFrame: Int, mascara: Int, flags: Int, sesion: Int, uid: Int, pid: Int,
        dispositivo: Int, conAtributos: Boolean, tamanoObjeto: Int, desplazamientoVtable: Int,
    ): LongArray

    /**
     * Con [tono] (solo PCM_32 estéreo): [cerosAntesMs] de ceros, 1 kHz a −40 dBFS durante 2 s con fundido coseno de
     * [fundidoMs] a la entrada y a la salida, [cerosDespuesMs] de ceros y luego ceros hasta cerrar. Sin tono: ceros.
     */
    external fun iniciar(handle: Long, tono: Boolean, tasa: Int, bytesFrame: Int, fundidoMs: Int, cerosAntesMs: Int, cerosDespuesMs: Int): Int

    /**
     * Precarga una señal PCM_32 estéreo intercalada (experimento DoP) y el relleno que se repite después, hasta
     * cerrar. Antes de [iniciar]. 0 o −22 (EINVAL).
     */
    external fun cargarSenal(handle: Long, senal: IntArray, relleno: IntArray, bytesFrame: Int): Int

    /** [inicioEpochMs, msFinAntes, msFinTono, msFinDespues, framesFundido, envolvente×20 (10 al inicio, 10 al final)] */
    external fun detalleTono(handle: Long): LongArray

    /** [tasa, output, strongCount, bytesEscritos, últimoWrite, framesTono, pico] */
    external fun info(handle: Long): LongArray

    /** [cierre (0 liberado, 1 fuga), strongCount antes de decStrong, bytesEscritos] */
    external fun cerrar(handle: Long, topeJoinMs: Int): LongArray
}
