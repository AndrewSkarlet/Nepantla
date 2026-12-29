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
    // El que refleja a otro teléfono, y el de aquí en USB exclusivo. Lo demás es de Android
    fun fijarVolumen(nivel: Int) {}
}

object ReproductorEnUso {
    // El de otro teléfono, mientras se controla. Solo en el hilo principal
    internal var remoto: ReproductorConFila? = null
    val actual: ReproductorConFila? get() = remoto ?: ReproductorNepantla.activo?.get()

    // Directo, y no por el MediaController: si se conectó antes de empezar a controlar, Media3 no le cuenta que el reproductor nuevo acepta
    // órdenes de volumen, y las descarta sin avisar
    fun fijarVolumenRemoto(nivel: Int) { actual?.fijarVolumen(nivel) }

    // Cambió el tope: el DAC de este teléfono se queda dentro, y la barra se entera
    fun fijarVolumenDelDac() { if (UsbDac.exclusivo != null) ReproductorNepantla.activo?.get()?.fijarVolumen(UsbDac.volumen) }
}
