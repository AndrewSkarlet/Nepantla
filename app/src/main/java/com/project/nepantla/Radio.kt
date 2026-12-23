package com.project.nepantla

import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// ---------- Radio por internet: el contrato (Interfaz 1.2.0 #13) ----------
//
// La app todavía no puede reproducir emisoras: RadioSinMotor no hace nada, el reproductor se queda en «Detenida» y play
// avisa «Próximamente». La pantalla ya dibuja todos los estados; para conectarla basta otra FuenteRadio.

data class Estacion(val nombre: String, val genero: String, val color: Color, val ejemplo: Boolean = false) {
    val detalle: String get() = if (ejemplo) "$genero · ejemplo" else genero
    val letra: String get() = nombre.take(1)
}

enum class EstadoRadio(val texto: String) {
    DETENIDA("Detenida"), CONECTANDO("Conectando…"), EN_VIVO("● En vivo"), SIN_CONEXION("No se pudo conectar");

    // Con play puesto (el botón muestra «detener»)
    val activa: Boolean get() = this == CONECTANDO || this == EN_VIVO
}

// `titulo`: el que manda la estación, si lo manda. `formato`: «MP3 · 128 kbps», cuando se sabe
data class RadioAhora(val estado: EstadoRadio = EstadoRadio.DETENIDA, val titulo: String? = null, val formato: String? = null) {
    // «Está sonando»: solo en vivo y con título; si no, no se muestra
    val sonando: String? get() = titulo?.trim()?.takeIf { it.isNotEmpty() && estado == EstadoRadio.EN_VIVO }
}

interface FuenteRadio {
    // false: aún no existe
    val disponible: Boolean
    val ahora: StateFlow<RadioAhora>
    fun escuchar(estacion: Estacion)
    fun detener()
}

object RadioSinMotor : FuenteRadio {
    override val disponible = false
    override val ahora: StateFlow<RadioAhora> = MutableStateFlow(RadioAhora())
    override fun escuchar(estacion: Estacion) = Unit
    override fun detener() = Unit
}

object Radio {
    val fuente: FuenteRadio = RadioSinMotor

    // De ejemplo, y lo dicen
    val estaciones = listOf(
        Estacion("Radio Bosque", "Indie en español", Color(0xFF5B8C3E), ejemplo = true),
        Estacion("Jazz de Medianoche", "Jazz", Color(0xFF3A6BB0), ejemplo = true),
        Estacion("Onda Tropical", "Cumbia y salsa", Color(0xFFC4492F), ejemplo = true)
    )
}

// La de al lado; después de la última, la primera
fun estacionVecina(estaciones: List<Estacion>, actual: Estacion, paso: Int): Estacion {
    val i = estaciones.indexOf(actual)
    return if (i < 0) actual else estaciones[(i + paso).mod(estaciones.size)]
}
