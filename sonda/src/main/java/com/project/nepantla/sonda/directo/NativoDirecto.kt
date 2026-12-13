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

    /** Con [tono] (solo PCM_32 estéreo): 1 kHz a −40 dBFS, 2 s con fundidos, luego ceros. Sin tono: ceros. */
    external fun iniciar(handle: Long, tono: Boolean, tasa: Int, bytesFrame: Int): Int

    /** [tasa, output, strongCount, bytesEscritos, últimoWrite, framesTono, pico] */
    external fun info(handle: Long): LongArray

    /** [cierre (0 liberado, 1 fuga), strongCount antes de decStrong, bytesEscritos] */
    external fun cerrar(handle: Long, topeJoinMs: Int): LongArray
}
