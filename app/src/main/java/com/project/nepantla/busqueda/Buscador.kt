package com.project.nepantla.busqueda

import kotlin.math.min

// ---------- Buscador ----------
//
// Recibe la consulta y una o varias CAPAS de índice (todas con los mismos documentos y en el
// mismo orden). Una capa principal (metadatos de MediaStore) y, cuando llegan, otra
// secundaria: se consultan juntas sin reconstruir nada ni retrasar la primera búsqueda.
//
// Cómo se decide si un documento coincide y cuánto:
//  1. La consulta se normaliza y se parte en palabras.
//  2. Cada palabra de la consulta se compara con cada palabra DISTINTA del vocabulario
//     (idéntica, comienzo, dentro, o con erratas) y toma su mejor coincidencia en el documento.
//  3. Coincide si el promedio de calidad llega a 0.6, o —con dos palabras o más— a 0.5 siempre
//     que alguna palabra coincida con fuerza (≥ 0.9): una coincidencia sólida compensa una
//     palabra con errata o que no está.
//  4. Lo que cubre todas las palabras va siempre por encima de lo que compensó alguna.
//     Dentro de cada grupo, la relevancia pondera cada coincidencia por el campo donde ocurrió (título > artista >
//     álbum > secundarios) y suma bonos por frase exacta o comienzo del título.
class Coincidencia(val documento: Int, val relevancia: Double) {
    // ¿Están todas las palabras de la consulta?
    val completa: Boolean get() = relevancia >= Buscador.ESCALON_COMPLETA
}

object Buscador {
    private const val UMBRAL_PROMEDIO = 0.6f
    private const val UMBRAL_COMPENSADO = 0.5f
    private const val CALIDAD_FUERTE = 0.9f
    private const val EPS = 1e-4f
    internal const val ESCALON_COMPLETA = 2.0   // mayor que cualquier suma de pesos y bonos

    fun buscar(consulta: String, capas: List<IndiceBusqueda>, limite: Int = 100): List<Coincidencia> {
        if (capas.isEmpty() || limite <= 0) return emptyList()
        val total = capas[0].numDocumentos
        require(capas.all { it.numDocumentos == total }) { "Las capas del índice deben tener los mismos documentos" }
        val q = Normalizacion.normalizar(consulta)
        val palabras = Normalizacion.palabras(q).distinct()
        if (palabras.isEmpty() || total == 0) return emptyList()
        val n = palabras.size

        val calidad = Array(n) { FloatArray(total) }     // mejor parecido de cada palabra, sin contar el campo
        val ponderada = Array(n) { FloatArray(total) }   // el mismo, multiplicado por el peso del campo
        val distancia = Distancia()
        for (capa in capas) {
            for (v in capa.vocabulario.indices) {
                val palabraIndice = capa.vocabulario[v]
                for (i in 0 until n) {
                    val s = CoincidenciaPalabra.puntuar(palabras[i], palabraIndice, distancia)
                    if (s <= 0f) continue
                    val cal = calidad[i]
                    val pon = ponderada[i]
                    for (k in capa.desplazamientos[v] until capa.desplazamientos[v + 1]) {
                        val d = capa.documentos[k]
                        if (s > cal[d]) cal[d] = s
                        val p = s * capa.pesos[k]
                        if (p > pon[d]) pon[d] = p
                    }
                }
            }
        }

        val titulos = capas[0].titulos
        val aciertos = ArrayList<Coincidencia>()
        for (d in 0 until total) {
            var sumaCalidad = 0f
            var mayor = 0f
            var sumaPonderada = 0f
            var todas = true
            for (i in 0 until n) {
                val c = calidad[i][d]
                sumaCalidad += c
                if (c > mayor) mayor = c
                if (c <= 0f) todas = false
                sumaPonderada += ponderada[i][d]
            }
            if (mayor <= 0f) continue
            val promedio = sumaCalidad / n
            val coincide = promedio >= UMBRAL_PROMEDIO - EPS ||
                (n >= 2 && promedio >= UMBRAL_COMPENSADO - EPS && mayor >= CALIDAD_FUERTE)
            if (!coincide) continue
            // Toda coincidencia que cubre TODAS las palabras queda por encima de cualquiera que
            // necesitó compensar una palabra ausente, sin importar en qué campos ocurrió
            val escalon = if (todas) ESCALON_COMPLETA else 0.0
            aciertos += Coincidencia(d, escalon + sumaPonderada.toDouble() / n + bonos(q, titulos[d]))
        }

        // Sin espacios o con ellos de más («timidasanta»): se busca como un bloque
        if (aciertos.isEmpty()) {
            val bloque = q.replace(" ", "")
            if (bloque.length >= 4) {
                val sinEspacios = capas[0].principalesSinEspacios
                for (d in 0 until total) {
                    if (sinEspacios[d].contains(bloque)) aciertos += Coincidencia(d, 0.7)
                }
            }
        }

        // Más relevante primero; a igualdad, el título más corto y luego el orden original
        aciertos.sortWith(
            compareByDescending<Coincidencia> { it.relevancia }
                .thenBy { titulos[it.documento].length }
                .thenBy { it.documento }
        )
        return if (aciertos.size > limite) aciertos.subList(0, limite).toList() else aciertos
    }

    // Frase igual al título, comienzo del título o contenida en él; y un empujoncito a los
    // títulos cortos (la consulta cubre más del título)
    private fun bonos(q: String, titulo: String): Double {
        if (titulo.isEmpty()) return 0.0
        var b = when {
            titulo == q -> 0.30
            titulo.startsWith(q) -> 0.15
            titulo.contains(q) -> 0.08
            else -> 0.0
        }
        b += 0.05 * min(1.0, q.length.toDouble() / titulo.length)
        return b
    }
}
