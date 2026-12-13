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

    external fun iniciar(handle: Long): Int

    /** [tasa, output, strongCount, bytesEscritos, últimoWrite] */
    external fun info(handle: Long): LongArray

    /** [cierre (0 liberado, 1 fuga), strongCount antes de decStrong, bytesEscritos] */
    external fun cerrar(handle: Long, topeJoinMs: Int): LongArray
}
