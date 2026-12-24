package com.project.nepantla

// ---------- Lo del reproductor que Media3 no conoce ----------
//
// Los seis modos, el candado y ∞. Lo tienen el de este teléfono (ReproductorNepantla) y el que refleja a otro mientras se
// controla (red/ReproductorRemoto): la pantalla le habla al que toque.
interface ReproductorConFila {
    val modo: ModoRepeticion
    val bloqueadas: Int
    val infinita: Boolean
    fun fijarModo(nuevo: ModoRepeticion)
    fun fijarInfinita(si: Boolean)
    fun alternarCandado()
}

object ReproductorEnUso {
    // El de otro teléfono, mientras se controla. Solo en el hilo principal
    internal var remoto: ReproductorConFila? = null
    val actual: ReproductorConFila? get() = remoto ?: ReproductorNepantla.activo?.get()
}
