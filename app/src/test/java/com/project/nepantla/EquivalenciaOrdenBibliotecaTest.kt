package com.project.nepantla

import com.project.nepantla.busqueda.Normalizacion
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

// Interfaz 1.0.1 #1: ordenarBiblioteca normaliza una vez por elemento.
// Compara el orden nuevo contra la versión anterior (copiada aquí tal cual) con datos variados.
class EquivalenciaOrdenBibliotecaTest {

    // Copia literal de ordenarBiblioteca antes del cambio
    private fun <T> ordenarAnterior(items: List<T>, orden: OrdenBiblioteca, metricas: (T) -> Metricas): List<T> {
        val m = items.map { it to metricas(it) }
        val titulo = Comparator<Pair<T, Metricas>> { a, b ->
            Normalizacion.normalizar(a.second.titulo).compareTo(Normalizacion.normalizar(b.second.titulo))
        }
        fun texto(sel: (Metricas) -> String) = Comparator<Pair<T, Metricas>> { a, b ->
            val c = Normalizacion.normalizar(sel(a.second)).compareTo(Normalizacion.normalizar(sel(b.second)))
            if (orden.ascendente) c else -c
        }
        fun numero(sel: (Metricas) -> Long, ausente: (Metricas) -> Boolean = { false }) = Comparator<Pair<T, Metricas>> { a, b ->
            val x = ausente(a.second); val y = ausente(b.second)
            when {
                x && y -> 0
                x -> 1
                y -> -1
                else -> sel(a.second).compareTo(sel(b.second)).let { if (orden.ascendente) it else -it }
            }
        }
        val base: Comparator<Pair<T, Metricas>> = when (orden.criterio) {
            CriterioBiblioteca.TITULO -> texto { it.titulo }
            CriterioBiblioteca.ARTISTA -> texto { it.artista }
            CriterioBiblioteca.AGREGADO -> numero({ it.agregado })
            CriterioBiblioteca.ANIO -> numero({ it.anio.toLong() }, { it.anio <= 0 })
            CriterioBiblioteca.CANCIONES -> numero({ it.canciones.toLong() })
            CriterioBiblioteca.DURACION -> numero({ it.duracionMs })
            CriterioBiblioteca.ULTIMA -> numero({ it.recencia.toLong() }, { it.recencia <= 0 })
            CriterioBiblioteca.REPRODUCCIONES -> numero({ it.reproducciones.toLong() })
            CriterioBiblioteca.ESTRELLAS -> numero({ it.estrellas.toLong() }, { it.estrellas <= 0 })
        }
        return m.sortedWith(base.then(titulo)).map { it.first }
    }

    // Textos con acentos, mayúsculas, signos, apóstrofos, letras plegadas, vacíos, emoji y
    // grafías distintas que normalizan igual (para forzar empates y probar la estabilidad)
    private val textos = listOf(
        "", " ", "Tímida", "timida", "TÍMIDA", "Tímida, Santa & Peligrosa", "tímida santa peligrosa",
        "Ñandú", "nandu", "Straße", "strasse", "Ørsted", "Łódź", "Don't Stop", "dont stop", "Don’t Stop",
        "AC/DC", "ac dc", "Æon", "aeon", "Café Tacvba", "Cafe Tacuba", "Björk", "bjork", "Œuvre",
        "100 Años", "99 Luftballons", "2Pac", "¡Ay!", "...", "♥", "🎵 Canción", "Zoé", "Zoe",
        "Los Ángeles Azules", "Ángeles", "angeles", "Éxitos", "exitos", "árbol", "Árbol", "Ålborg",
        "Ïñtërnâtiônàlizætiøn", "日本語", "Русский", "Ελληνικά", "مرحبا", "a", "A", "b", "z", "Z"
    )

    private fun metricasAzar(r: Random) = Metricas(
        titulo = textos[r.nextInt(textos.size)],
        artista = textos[r.nextInt(textos.size)],
        agregado = if (r.nextInt(4) == 0) 0L else r.nextLong(1_000_000L, 1_000_100L),
        anio = if (r.nextInt(3) == 0) 0 else r.nextInt(1990, 1996),
        canciones = r.nextInt(1, 6),
        duracionMs = r.nextLong(0, 5) * 60_000L,
        recencia = if (r.nextInt(3) == 0) 0 else r.nextInt(1, 5),
        reproducciones = r.nextInt(0, 4),
        estrellas = r.nextInt(0, 6)
    )

    @Test
    fun `el orden nuevo es identico al anterior en todos los criterios y direcciones`() {
        val r = Random(20261216)
        var casos = 0
        repeat(300) { ronda ->
            val tamano = when (ronda % 6) { 0 -> 0; 1 -> 1; 2 -> 2; else -> r.nextInt(3, 120) }
            // Elementos = índices, para que dos elementos con métricas iguales se distingan
            val metricas = List(tamano) { metricasAzar(r) }
            val items = List(tamano) { it }
            for (criterio in CriterioBiblioteca.entries) for (asc in listOf(true, false)) {
                val orden = OrdenBiblioteca(criterio, asc)
                val antes = ordenarAnterior(items, orden) { metricas[it] }
                val ahora = ordenarBiblioteca(items, orden) { metricas[it] }
                assertEquals("criterio=$criterio asc=$asc ronda=$ronda", antes, ahora)
                casos++
            }
        }
        assertEquals(300 * CriterioBiblioteca.entries.size * 2, casos)
    }

    @Test
    fun `metricas se pide una sola vez por elemento, igual que antes`() {
        val r = Random(7)
        val metricas = List(50) { metricasAzar(r) }
        for (criterio in CriterioBiblioteca.entries) {
            val llamadas = IntArray(50)
            ordenarBiblioteca(List(50) { it }, OrdenBiblioteca(criterio)) { llamadas[it]++; metricas[it] }
            assertEquals(List(50) { 1 }, llamadas.toList())
        }
    }
}
