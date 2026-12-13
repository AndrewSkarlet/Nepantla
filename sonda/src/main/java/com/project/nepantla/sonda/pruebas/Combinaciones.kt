package com.project.nepantla.sonda.pruebas

import org.json.JSONObject

enum class Modo(val clave: String, val nombre: String) {
    RAPIDO("rapido", "Rápido"),
    COMPLETO("completo", "Completo"),
}

enum class ApiPrueba(val clave: String, val nombre: String) {
    AAUDIO("aaudio", "AAudio"),
    AUDIOTRACK("audiotrack", "AudioTrack"),
}

/** Formatos que se prueban. Los de 24 y 32 bits enteros necesitan API 31 en AAudio y AudioTrack. */
enum class FormatoPrueba(val nombre: String, val aaudio: Int, val encoding: Int, val apiMinima: Int) {
    I16("I16", 1, 2 /* ENCODING_PCM_16BIT */, 1),
    I24_PACKED("I24_PACKED", 3, 21 /* ENCODING_PCM_24BIT_PACKED */, 31),
    I32("I32", 4, 22 /* ENCODING_PCM_32BIT */, 31),
    FLOAT("FLOAT", 2, 4 /* ENCODING_PCM_FLOAT */, 1);

    /** Nombre en AudioTrack (AudioFormat.ENCODING_*). */
    val nombreEncoding: String
        get() = when (this) {
            I16 -> "PCM_16BIT"; I24_PACKED -> "PCM_24BIT_PACKED"; I32 -> "PCM_32BIT"; FLOAT -> "PCM_FLOAT"
        }
}

/**
 * Pruebas de control con API pública: cambian solo lo que distingue a Poweramp de la Sonda, salvo
 * la flag DIRECT (que no se puede pedir con API pública), para comprobar que la flag es la única causa.
 */
enum class Control(val clave: String, val texto: String) {
    /** AudioTrack con CONTENT_TYPE_UNKNOWN y búfer < 100 ms (sin el ahorro de energía → sin DEEP_BUFFER). */
    AT_CT_UNKNOWN_BUFER_CORTO("at_ct_unknown_bufer_corto", "control: CT UNKNOWN, búfer < 100 ms"),
    /** AAudio sin setContentType (usage MEDIA sí). */
    AAUDIO_SIN_CONTENIDO("aaudio_sin_contenido", "control: sin content type"),
}

/** Una combinación pedida. sharing/performance solo en AAudio; preferido solo en AudioTrack. */
data class Combinacion(
    val api: ApiPrueba,
    val tasa: Int,
    val formato: FormatoPrueba,
    val sharing: Int? = null,
    val performance: Int? = null,
    val preferido: Boolean? = null,
    val control: Control? = null,
) {
    fun toJson(deviceId: Int) = JSONObject().apply {
        put("tasa", tasa)
        put("formato", if (api == ApiPrueba.AAUDIO) formato.nombre else formato.nombreEncoding)
        put("canales", 2)
        sharing?.let { put("sharing", if (it == SHARING_EXCLUSIVE) "EXCLUSIVE" else "SHARED") }
        performance?.let { put("performance", if (it == PERF_LOW_LATENCY) "LOW_LATENCY" else "NONE") }
        preferido?.let { put("preferido", it) }
        if (api == ApiPrueba.AAUDIO || preferido == true) put("deviceId", deviceId)
        put("contenido", when {
            control == Control.AT_CT_UNKNOWN_BUFER_CORTO -> "UNKNOWN"
            control == Control.AAUDIO_SIN_CONTENIDO -> "sin fijar"
            else -> "MUSIC"
        })
        control?.let { put("control", it.clave) }
    }

    /** Texto corto para la pantalla: "AAudio 96000 Hz FLOAT EXCLUSIVE LOW_LATENCY". */
    val etiqueta: String
        get() = buildString {
            append(api.nombre).append(' ').append(tasa).append(" Hz ")
            append(if (api == ApiPrueba.AAUDIO) formato.nombre else formato.nombreEncoding)
            sharing?.let { append(if (it == SHARING_EXCLUSIVE) " EXCLUSIVE" else " SHARED") }
            performance?.let { append(if (it == PERF_LOW_LATENCY) " LOW_LATENCY" else " NONE") }
            preferido?.let { append(if (it) " con preferido" else " sin preferido") }
            control?.let { append(" · ").append(it.texto) }
        }

    companion object {
        const val SHARING_EXCLUSIVE = 0
        const val SHARING_SHARED = 1
        const val PERF_NONE = 10
        const val PERF_LOW_LATENCY = 12
    }
}

object Combinaciones {
    val TASAS_COMPLETO = listOf(44100, 48000, 88200, 96000, 176400, 192000, 352800, 384000)
    /** En el G8 solo lo que supera 192 kHz llega a direct_pcm: el modo rápido incluye 352,8 y 384 kHz. */
    val TASAS_RAPIDO = listOf(44100, 48000, 96000, 192000, 352800, 384000)

    fun de(modo: Modo): List<Combinacion> = aaudio(modo) + audioTrack(modo) + controles()

    /** Las dos pruebas de control, a 96 kHz (como Poweramp), en los dos modos. */
    fun controles(): List<Combinacion> = listOf(
        Combinacion(ApiPrueba.AUDIOTRACK, 96000, FormatoPrueba.I32, preferido = true, control = Control.AT_CT_UNKNOWN_BUFER_CORTO),
        Combinacion(ApiPrueba.AAUDIO, 96000, FormatoPrueba.I32, Combinacion.SHARING_SHARED, Combinacion.PERF_NONE,
            control = Control.AAUDIO_SIN_CONTENIDO),
    )

    fun aaudio(modo: Modo): List<Combinacion> = when (modo) {
        Modo.RAPIDO -> {
            val pares = listOf(
                Combinacion.SHARING_EXCLUSIVE to Combinacion.PERF_LOW_LATENCY,
                Combinacion.SHARING_SHARED to Combinacion.PERF_NONE,
            )
            val base = TASAS_RAPIDO.flatMap { t -> listOf(FormatoPrueba.I16, FormatoPrueba.FLOAT).map { t to it } } +
                (384000 to FormatoPrueba.I32)
            base.flatMap { (t, f) -> pares.map { (s, p) -> Combinacion(ApiPrueba.AAUDIO, t, f, s, p) } }
        }
        Modo.COMPLETO -> TASAS_COMPLETO.flatMap { t ->
            FormatoPrueba.entries.flatMap { f ->
                listOf(Combinacion.SHARING_EXCLUSIVE, Combinacion.SHARING_SHARED).flatMap { s ->
                    listOf(Combinacion.PERF_NONE, Combinacion.PERF_LOW_LATENCY).map { p ->
                        Combinacion(ApiPrueba.AAUDIO, t, f, s, p)
                    }
                }
            }
        }
    }

    fun audioTrack(modo: Modo): List<Combinacion> = when (modo) {
        Modo.RAPIDO -> (TASAS_RAPIDO.flatMap { t -> listOf(FormatoPrueba.I16, FormatoPrueba.FLOAT).map { t to it } } +
            (384000 to FormatoPrueba.I32)).map { (t, f) -> Combinacion(ApiPrueba.AUDIOTRACK, t, f, preferido = true) }
        Modo.COMPLETO -> TASAS_COMPLETO.flatMap { t ->
            FormatoPrueba.entries.flatMap { f ->
                listOf(true, false).map { Combinacion(ApiPrueba.AUDIOTRACK, t, f, preferido = it) }
            }
        }
    }
}
