package com.project.nepantla

// ---------- Preferencias del motor (lógica pura, probada con pruebas unitarias) ----------

// Motor que reproduce la música de toda la app
enum class MotorReproduccion(val clave: String, val nombre: String) {
    NEPANTLA("NEPANTLA", "Nepantla Core"),
    EXOPLAYER("EXOPLAYER", "ExoPlayer");

    companion object {
        // Sin valor guardado (o uno desconocido) = Nepantla Core
        fun desdeClave(clave: String?): MotorReproduccion = entries.firstOrNull { it.clave == clave } ?: NEPANTLA
    }
}

internal const val CLAVE_MOTOR = "motor_reproduccion"

val REMUESTREO_PREDETERMINADO = MotorNepantla.ConfigRemuestreo(
    tipo = MotorNepantla.TipoRemuestreo.SOXR,
    calidad = MotorNepantla.CalidadSoxr.MUY_ALTA,
    fase = MotorNepantla.FaseSoxr.LINEAL,
    empinado = false
)

// Lee la configuración guardada; lo que falte o no se reconozca toma el predeterminado
fun leerRemuestreo(tipo: String?, calidad: String?, fase: String?, empinado: Boolean): MotorNepantla.ConfigRemuestreo {
    val d = REMUESTREO_PREDETERMINADO
    return MotorNepantla.ConfigRemuestreo(
        tipo = MotorNepantla.TipoRemuestreo.entries.firstOrNull { it.name == tipo } ?: d.tipo,
        calidad = MotorNepantla.CalidadSoxr.entries.firstOrNull { it.name == calidad } ?: d.calidad,
        fase = MotorNepantla.FaseSoxr.entries.firstOrNull { it.name == fase } ?: d.fase,
        empinado = empinado
    )
}
