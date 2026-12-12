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

// Con el plan de salida (0.12.0) el motor siempre remuestrea con SoXR de calidad alta o muy
// alta a la frecuencia de la ruta. Lo guardado de antes (Ninguno, Rubato, otra calidad) se
// lleva a SoXR muy alta conservando fase y filtro.
fun soxrParaElPlan(c: MotorNepantla.ConfigRemuestreo): MotorNepantla.ConfigRemuestreo {
    val calidades = setOf(MotorNepantla.CalidadSoxr.ALTA, MotorNepantla.CalidadSoxr.MUY_ALTA)
    return c.copy(
        tipo = MotorNepantla.TipoRemuestreo.SOXR,
        calidad = if (c.tipo == MotorNepantla.TipoRemuestreo.SOXR && c.calidad in calidades) c.calidad else MotorNepantla.CalidadSoxr.MUY_ALTA
    )
}

internal const val CLAVE_FRECUENCIA_DIRECTA = "frecuencia_salida_directa"
internal const val CLAVE_CALIDAD_DIRECTA = "calidad_soxr_directa"
internal const val CLAVE_PERFIL_SALIDA = "perfil_salida"
