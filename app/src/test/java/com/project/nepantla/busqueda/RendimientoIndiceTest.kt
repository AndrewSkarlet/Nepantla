package com.project.nepantla.busqueda

import com.project.nepantla.agruparAlbumes
import com.project.nepantla.busqueda.local.IndiceLocal
import com.project.nepantla.cancion
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

// Mide el índice con una biblioteca sintética grande: tamaño en memoria, tiempo de construcción
// y de consulta. Imprime las cifras («METRICA …») para el informe.
class RendimientoIndiceTest {

    private val silabas = listOf(
        "ba", "be", "bi", "bo", "bu", "ca", "ce", "ci", "co", "cu", "da", "de", "di", "do", "du", "fa", "fe", "fi", "fo",
        "ga", "ge", "gi", "go", "gu", "la", "le", "li", "lo", "lu", "ma", "me", "mi", "mo", "mu", "na", "ne", "ni", "no",
        "pa", "pe", "pi", "po", "ra", "re", "ri", "ro", "sa", "se", "si", "so", "su", "ta", "te", "ti", "to", "va", "ve", "vi", "za"
    )

    private fun vocabulario(rnd: Random, n: Int): List<String> = (0 until n).map {
        buildString { repeat(2 + rnd.nextInt(3)) { append(silabas[rnd.nextInt(silabas.size)]) } }
    }.distinct()

    // Palabras con distribución sesgada: unas pocas muy comunes y muchas raras, como en la realidad
    private fun palabra(rnd: Random, vocab: List<String>): String {
        val x = rnd.nextDouble()
        return vocab[(x * x * vocab.size).toInt().coerceAtMost(vocab.size - 1)]
    }

    private fun frase(rnd: Random, vocab: List<String>, min: Int, max: Int) =
        (0 until (min + rnd.nextInt(max - min + 1))).joinToString(" ") { palabra(rnd, vocab) }

    private fun usadoMB(): Double {
        repeat(3) { System.gc(); Thread.sleep(50) }
        val r = Runtime.getRuntime()
        return (r.totalMemory() - r.freeMemory()) / 1_048_576.0
    }

    @Test
    fun indice_de_diez_mil_canciones_memoria_y_tiempos() {
        val rnd = Random(42)
        val vocab = vocabulario(rnd, 12_000)
        val canciones = (1..10_000).map {
            cancion(it.toLong(), frase(rnd, vocab, 1, 6), frase(rnd, vocab, 1, 3), frase(rnd, vocab, 1, 4), albumId = (it / 10).toLong() + 1)
        }
        val albumes = agruparAlbumes(canciones)
        val artistas = canciones.groupBy { it.artista }.toList().sortedBy { it.first.lowercase() }

        val antes = usadoMB()
        val t0 = System.nanoTime()
        val indice = IndiceLocal.construir(canciones, albumes, artistas)
        val construccionMs = (System.nanoTime() - t0) / 1_000_000
        val despues = usadoMB()
        val estimadoMB = indice.estimarBytes() / 1_048_576.0   // solo la capa principal

        // Metadatos secundarios para todas (peor caso)
        val textos = canciones.associate { it.id to listOf(frase(rnd, vocab, 1, 1), "2020", frase(rnd, vocab, 1, 2)) }
        val a = usadoMB()
        val t1 = System.nanoTime()
        indice.agregarSecundarios(textos)
        val secundariaMs = (System.nanoTime() - t1) / 1_000_000
        val b = usadoMB()

        // Consultas típicas (todas dan resultados en un catálogo así): una palabra, dos, con errata, prefijo
        val ejemplo = canciones[5_000]
        val palabrasEjemplo = ejemplo.titulo.split(' ')
        val consultas = listOf(
            palabrasEjemplo.first(),
            palabrasEjemplo.take(2).joinToString(" "),
            palabrasEjemplo.first().dropLast(1) + "x",                 // errata
            palabrasEjemplo.first().take(3),                            // prefijo corto
            palabrasEjemplo.joinToString(" ") + " " + ejemplo.artista   // varias palabras
        )
        val capas = indice.capasCanciones()
        repeat(3) { consultas.forEach { Buscador.buscar(it, capas, 50) } }   // calentamiento
        val tiempos = consultas.map { q ->
            val ts = (1..10).map { val s = System.nanoTime(); Buscador.buscar(q, capas, 50); (System.nanoTime() - s) / 1_000_000.0 }
            q to ts.sorted()[ts.size / 2]
        }

        println("METRICA canciones=${canciones.size} albumes=${albumes.size} artistas=${artistas.size}")
        println("METRICA vocabulario_canciones=${capas[0].tamanoVocabulario}")
        println("METRICA construccion_ms=$construccionMs  secundaria_ms=$secundariaMs")
        println("METRICA indice_principal_estimado_MB=%.2f  medido_MB=%.2f".format(estimadoMB, despues - antes))
        println("METRICA con_secundaria_estimado_total_MB=%.2f  secundaria_medido_MB=%.2f".format(indice.estimarBytes() / 1_048_576.0, b - a))
        tiempos.forEach { (q, ms) -> println("METRICA consulta «$q» mediana_ms=%.1f".format(ms)) }

        assertTrue("el índice pesa demasiado: ${indice.estimarBytes() / 1_048_576.0} MB", indice.estimarBytes() < 40L * 1_048_576)
        assertTrue("consulta lenta: $tiempos", tiempos.all { it.second < 400.0 })
    }
}
