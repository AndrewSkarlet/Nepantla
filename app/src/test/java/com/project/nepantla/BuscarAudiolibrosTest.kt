package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Test

class BuscarAudiolibrosTest {
    private val libros = listOf(
        cancion(1, "Capítulo 1", "Juan Rulfo", "Pedro Páramo"),
        cancion(2, "Capítulo 2", "Juan Rulfo", "Pedro Páramo"),
        cancion(3, "La metamorfosis", "Franz Kafka", "La metamorfosis")
    )

    private fun ids(q: String) = buscarAudiolibros(libros, q).map { it.id }

    @Test fun `sin consulta salen todos`() {
        assertEquals(listOf(1L, 2L, 3L), ids("  "))
    }

    @Test fun `busca por titulo, autor o libro sin mayusculas ni acentos`() {
        assertEquals(listOf(1L, 2L), ids("paramo"))
        assertEquals(listOf(3L), ids("KAFKA"))
        assertEquals(listOf(2L), ids("rulfo capitulo 2"))
        assertEquals(emptyList<Long>(), ids("borges"))
    }
}
