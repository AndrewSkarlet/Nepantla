package com.project.nepantla.sonda.informe

import com.project.nepantla.sonda.pruebas.ResultadoPrueba
import com.project.nepantla.sonda.pruebas.Veredicto
import org.json.JSONArray
import org.json.JSONObject

/**
 * Resumen legible de un escenario: qué combinaciones abrieron directo, cuáles cayeron al mezclador
 * y a qué tasa quedó el HAL.
 */
class Resumen(
    val total: Int,
    val abrieron: Int,
    val fallaron: Int,
    val noDisponibles: Int,
    /** veredicto → filas, en el orden de las pruebas. */
    val porVeredicto: Map<String, List<Fila>>,
    /** tasa del HAL → número de pruebas que quedaron ahí. */
    val tasasHal: Map<Int, Int>,
) {
    /** Una línea: "AAudio 384000 Hz I32 EXCLUSIVE LOW_LATENCY" → "DIRECT AudioOut_10D · 384000 Hz · PCM_32_BIT". */
    data class Fila(val indice: Int, val pedido: String, val ruta: String, val tasaHal: Int?)

    val sinMezclador: List<Fila> get() = Veredicto.SIN_MEZCLADOR.flatMap { porVeredicto[it].orEmpty() }.sortedBy { it.indice }
    val mezclador: List<Fila> get() = porVeredicto[Veredicto.MEZCLADOR].orEmpty()

    fun toJson() = JSONObject().apply {
        put("total", total)
        put("abrieron", abrieron)
        put("fallaron", fallaron)
        put("noDisponibles", noDisponibles)
        put("porVeredicto", JSONObject().apply { porVeredicto.forEach { (k, v) -> put(k, v.size) } })
        put("sinMezclador", JSONArray(sinMezclador.map { it.indice }))
        put("mezclador", JSONArray(mezclador.map { it.indice }))
        put("tasasHal", JSONObject().apply { tasasHal.toSortedMap().forEach { (t, n) -> put(t.toString(), n) } })
    }

    companion object {
        /** Orden en pantalla. */
        val ORDEN = listOf(
            Veredicto.DIRECTO, Veredicto.BIT_PERFECT, Veredicto.MMAP, Veredicto.OFFLOAD, Veredicto.MMAP_PROBABLE,
            Veredicto.MEZCLADOR, Veredicto.SIN_DATOS, Veredicto.NO_ABRIO,
        )

        fun titulo(veredicto: String): String = when (veredicto) {
            Veredicto.DIRECTO -> "Directo (hilo DIRECT, sin mezclador)"
            Veredicto.BIT_PERFECT -> "Bit-perfect"
            Veredicto.MMAP -> "MMAP (sin mezclador)"
            Veredicto.OFFLOAD -> "Offload"
            Veredicto.MMAP_PROBABLE -> "MMAP probable (EXCLUSIVE concedido; sin dumpsys para confirmarlo)"
            Veredicto.MEZCLADOR -> "Mezclador del sistema"
            Veredicto.SIN_DATOS -> "Abrió, sin datos de la ruta (se necesita nivel 2 o 3)"
            Veredicto.NO_ABRIO -> "No abrió"
            else -> veredicto
        }

        fun de(pruebas: List<ResultadoPrueba>): Resumen {
            val filas = pruebas.groupBy { it.veredicto }.mapValues { (_, lista) -> lista.map { fila(it) } }
            val ordenadas = linkedMapOf<String, List<Fila>>()
            (ORDEN + filas.keys).distinct().forEach { k -> filas[k]?.let { ordenadas[k] = it } }
            return Resumen(
                total = pruebas.size,
                abrieron = pruebas.count { it.abrio },
                fallaron = pruebas.count { it.resultado == "error" },
                noDisponibles = pruebas.count { it.resultado == "no_disponible" },
                porVeredicto = ordenadas,
                tasasHal = pruebas.mapNotNull { it.hilo?.tasa }.groupingBy { it }.eachCount(),
            )
        }

        private fun fila(r: ResultadoPrueba): Fila {
            val h = r.hilo
            val ruta = when {
                h != null -> listOfNotNull(
                    "${h.tipo} ${h.nombre}" + (h.mixPort?.let { " ($it)" } ?: ""),
                    h.tasa?.let { "$it Hz" },
                    h.formatoHal?.removePrefix("AUDIO_FORMAT_"),
                ).joinToString(" · ")
                !r.abrio -> r.error ?: r.resultado
                else -> r.obtenido?.let { o ->
                    listOfNotNull(
                        o.optInt("tasa").takeIf { it > 0 }?.let { "$it Hz" },
                        o.optString("formato").takeIf { it.isNotEmpty() },
                        o.optString("sharing").takeIf { it.isNotEmpty() },
                    ).joinToString(" · ")
                }.orEmpty()
            }
            return Fila(r.indice, r.combinacion.etiqueta, ruta, h?.tasa)
        }
    }
}
