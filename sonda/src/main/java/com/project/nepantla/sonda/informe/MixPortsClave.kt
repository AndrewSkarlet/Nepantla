package com.project.nepantla.sonda.informe

import com.project.nepantla.sonda.mapeo.PerfilPolitica
import com.project.nepantla.sonda.mapeo.PoliticaParseada
import com.project.nepantla.sonda.pruebas.ApiPrueba
import com.project.nepantla.sonda.pruebas.ExtractorHilos
import com.project.nepantla.sonda.pruebas.ResultadoPrueba
import org.json.JSONArray
import org.json.JSONObject

/**
 * Los mixPorts que importan para la salida directa del G8 (dop, hifi_playback, direct_pcm): cómo
 * están declarados, qué flags les reconoció Android y qué pruebas terminaron en un hilo de ellos.
 */
class MixPortClave(
    val nombre: String,
    /** Cada declaración del mixPort en las políticas (puede estar en más de un archivo). */
    val definiciones: List<Definicion>,
    /** Flags con que audio_policy cargó el perfil (de la captura E); null sin nivel 2/3. */
    val flagsCargadas: List<String>?,
    /** Pruebas que terminaron en un hilo abierto con este mixPort. */
    val pruebas: List<ResultadoPrueba>,
    /** Se pudo saber el mixPort de cada hilo (nivel 2/3 con audio_policy). */
    val conDatos: Boolean,
) {
    class Definicion(val archivo: String, val modulo: String, val flags: List<String>, val perfiles: List<PerfilPolitica>)

    val llego: Boolean get() = pruebas.isNotEmpty()

    /** Texto para la pantalla y para el JSON cuando ninguna prueba llegó. */
    val nota: String
        get() = when {
            definiciones.isEmpty() -> "No está en la política de este teléfono."
            llego -> "${pruebas.size} pruebas llegaron a $nombre."
            !conDatos -> "Sin nivel 2/3 no se puede saber qué mixPort atendió cada prueba."
            else -> {
                val pide = definiciones.joinToString("; ") { d ->
                    (if (d.flags.isEmpty()) "sin flags (AUDIO_OUTPUT_FLAG_NONE)" else d.flags.joinToString("|")) +
                        " en ${d.archivo.substringAfterLast('/')}"
                }
                "Ninguna prueba llegó a $nombre. La política pide $pide." +
                    (flagsCargadas?.let { f ->
                        " Android lo cargó con " + (if (f.isEmpty()) "AUDIO_OUTPUT_FLAG_NONE" else f.joinToString("|")) + "."
                    } ?: "")
            }
        }

    fun toJson() = JSONObject().apply {
        put("nombre", nombre)
        put("enPolitica", definiciones.isNotEmpty())
        put("definiciones", JSONArray(definiciones.map { d ->
            JSONObject().apply {
                put("archivo", d.archivo)
                put("modulo", d.modulo)
                put("flags", JSONArray(d.flags))
                put("perfiles", JSONArray(d.perfiles.map { it.toJson() }))
            }
        }))
        put("flagsCargadas", flagsCargadas?.let { JSONArray(it) } ?: JSONObject.NULL)
        put("conDatos", conDatos)
        put("llego", llego)
        put("pruebas", JSONArray(pruebas.map { it.indice }))
        put("porApi", JSONObject().apply {
            ApiPrueba.entries.forEach { api -> put(api.clave, pruebas.count { it.combinacion.api == api }) }
        })
        put("nota", nota)
    }

    companion object {
        val NOMBRES = listOf("dop", "hifi_playback", "direct_pcm")

        /**
         * @param politicas las políticas parseadas (B).
         * @param capturaPolitica texto de "dumpsys media.audio_policy" (E), o null.
         * @param pruebas las pruebas de un escenario.
         */
        fun de(politicas: List<PoliticaParseada>, capturaPolitica: String?, pruebas: List<ResultadoPrueba>): List<MixPortClave> {
            val cargados = capturaPolitica?.let { ExtractorHilos.perfilesPolitica(it) }
            val conDatos = pruebas.any { it.captura != null }
            return NOMBRES.map { nombre ->
                MixPortClave(
                    nombre = nombre,
                    definiciones = politicas.flatMap { p ->
                        p.modulos.flatMap { m ->
                            m.mixPorts.filter { it.nombre == nombre }.map { Definicion(m.archivo, m.nombre, it.flags, it.perfiles) }
                        }
                    },
                    flagsCargadas = cargados?.firstOrNull { it.nombre == nombre }?.flags,
                    pruebas = pruebas.filter { it.hilo?.mixPort == nombre },
                    conDatos = conDatos,
                )
            }
        }
    }
}
