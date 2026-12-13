package com.project.nepantla.sonda.pruebas

/** Puente con sonda_aaudio.cpp. El callback nativo solo escribe ceros. */
object AAudioNativo {
    init {
        System.loadLibrary("sonda_aaudio")
    }

    /** [resultado, handle]; resultado < 0 es un código de error de AAudio. */
    external fun abrir(
        tasa: Int, formato: Int, sharing: Int, performance: Int, deviceId: Int, canales: Int, fijarContenido: Boolean,
    ): LongArray

    /** Ver el orden en [Info.desde]. */
    external fun info(handle: Long): IntArray
    external fun iniciar(handle: Long): Int
    external fun cerrar(handle: Long)
    external fun textoResultado(codigo: Int): String

    /** Lo que concedió AAudio al abrir. */
    data class Info(
        val tasa: Int, val formato: Int, val canales: Int, val sharing: Int, val performance: Int,
        val deviceId: Int, val framesPerBurst: Int, val bufferCapacity: Int, val bufferSize: Int,
        val sessionId: Int, val estado: Int, val error: Int, val callbacks: Int,
    ) {
        companion object {
            fun desde(v: IntArray) = Info(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11], v[12])
        }
    }
}
