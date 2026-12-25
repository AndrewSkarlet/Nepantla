package com.project.nepantla

import android.content.SharedPreferences

// ---------- Preferencias del motor (lógica pura, probada con pruebas unitarias) ----------

// Nepantla Core es el único motor (0.13.0: ExoPlayer se retiró). La preferencia vieja
// «motor_reproduccion» (Core o ExoPlayer) se borra la primera vez que se cargan los ajustes;
// después ya no existe y no se vuelve a escribir. Devuelve true si la borró.
internal const val CLAVE_MOTOR_VIEJA = "motor_reproduccion"

internal fun borrarPreferenciaMotorVieja(p: SharedPreferences): Boolean {
    if (!p.contains(CLAVE_MOTOR_VIEJA)) return false
    p.edit().remove(CLAVE_MOTOR_VIEJA).apply()
    return true
}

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
fun leerRemuestreo(tipo: String?, calidad: String?, fase: String?, empinado: Boolean, longitudSinc: Int = LONGITUD_SINC_PREDETERMINADA): MotorNepantla.ConfigRemuestreo {
    val d = REMUESTREO_PREDETERMINADO
    return MotorNepantla.ConfigRemuestreo(
        tipo = MotorNepantla.TipoRemuestreo.entries.firstOrNull { it.name == tipo } ?: d.tipo,
        calidad = MotorNepantla.CalidadSoxr.entries.firstOrNull { it.name == calidad } ?: d.calidad,
        fase = MotorNepantla.FaseSoxr.entries.firstOrNull { it.name == fase } ?: d.fase,
        empinado = empinado,
        longitudSinc = longitudSinc.takeIf { it in LONGITUDES_SINC_AVANZADO } ?: LONGITUD_SINC_PREDETERMINADA
    )
}

// Con el plan de salida (0.12.0) el motor remuestrea a la frecuencia de la ruta. Desde 0.15.0 #2
// respeta el remuestreador elegido: Rubato FFT y Rubato Sinc tal cual; SoXR en calidad alta o
// muy alta (otra calidad sube a muy alta). «Ninguno» no cabe con plan: SoXR muy alta, conservando
// fase y filtro. Igual que remuestreador_del_plan en el motor (sesion.rs).
// Rubato Sinc (0.15.0 #4): los mismos niveles Alta y Muy alta que SoXR, con 256 puntos. Con
// `avanzado` (vista Avanzado de Ajustes) se respeta la longitud elegida: 64, 128, 256 o 512.
fun remuestreoParaElPlan(c: MotorNepantla.ConfigRemuestreo, avanzado: Boolean = false): MotorNepantla.ConfigRemuestreo {
    val calidades = setOf(MotorNepantla.CalidadSoxr.ALTA, MotorNepantla.CalidadSoxr.MUY_ALTA)
    return when (c.tipo) {
        MotorNepantla.TipoRemuestreo.RUBATO_FFT -> c
        MotorNepantla.TipoRemuestreo.RUBATO_SINC -> c.copy(
            calidad = if (c.calidad in calidades) c.calidad else MotorNepantla.CalidadSoxr.MUY_ALTA,
            longitudSinc = if (avanzado && c.longitudSinc in LONGITUDES_SINC_AVANZADO) c.longitudSinc else LONGITUD_SINC_PREDETERMINADA
        )
        // 0.15.0 #6: Desactivado solo en Avanzado (la salida sigue la frecuencia de la pista)
        MotorNepantla.TipoRemuestreo.NINGUNO -> if (avanzado) c else c.copy(tipo = MotorNepantla.TipoRemuestreo.SOXR, calidad = MotorNepantla.CalidadSoxr.MUY_ALTA)
        // SoXR: Alta o Muy alta; en Avanzado, todas sus calidades
        else -> c.copy(
            tipo = MotorNepantla.TipoRemuestreo.SOXR,
            calidad = if (avanzado || c.calidad in calidades) c.calidad else MotorNepantla.CalidadSoxr.MUY_ALTA
        )
    }
}

// «Ahorro para teléfonos modestos»: SoXR Alta en vez de Muy alta. Lo elegido no cambia, solo lo que se manda al motor
fun conAhorro(c: MotorNepantla.ConfigRemuestreo, ahorro: Boolean): MotorNepantla.ConfigRemuestreo =
    if (ahorro && c.tipo == MotorNepantla.TipoRemuestreo.SOXR && c.calidad == MotorNepantla.CalidadSoxr.MUY_ALTA)
        c.copy(calidad = MotorNepantla.CalidadSoxr.ALTA) else c

// Longitud del filtro de Rubato Sinc (puntos): 256 por defecto; 512 solo en Avanzado
const val LONGITUD_SINC_PREDETERMINADA = 256

// Longitudes que ofrece Avanzado
val LONGITUDES_SINC_AVANZADO = listOf(64, 128, 256, 512)

// Avanzado (0.15.0 #6): los tres y «Desactivado» (NINGUNO)
val REMUESTREADORES_AVANZADO = listOf(
    MotorNepantla.TipoRemuestreo.SOXR, MotorNepantla.TipoRemuestreo.RUBATO_FFT,
    MotorNepantla.TipoRemuestreo.RUBATO_SINC, MotorNepantla.TipoRemuestreo.NINGUNO
)

// Remuestreadores que se pueden elegir para el reproductor (Manual; 0.15.0 #2)
val REMUESTREADORES_REPRODUCTOR = listOf(
    MotorNepantla.TipoRemuestreo.SOXR, MotorNepantla.TipoRemuestreo.RUBATO_FFT, MotorNepantla.TipoRemuestreo.RUBATO_SINC
)

