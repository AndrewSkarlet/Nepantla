package com.project.nepantla

// ---------- Preferencias del motor (lógica pura, probada con pruebas unitarias) ----------

// Nepantla Core es el único motor (0.13.0: ExoPlayer se retiró). La preferencia vieja
// «motor_reproduccion» (Core o ExoPlayer) se ignora si quedó guardada.

// Perfil del ecualizador v1 (JSON); la versión va también dentro del perfil
internal const val CLAVE_ECUALIZADOR = "ecualizador_perfil_v1"

// Sin la librería nativa (libnepantla_motor.so, solo arm64-v8a) no hay con qué reproducir: el
// servicio sigue vivo con un Player válido en pausa, al tocar play sale el diálogo «motor no
// disponible» y Ajustes lo dice en una línea
internal fun faltaMotor(motorCargado: Boolean): Boolean = !motorCargado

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
