package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Test

class OrdenTest {
    private fun f(id: Long, titulo: String, artista: String = "x", album: String = "a", pista: Int = 0, dur: Long = 0, agr: Long = 0, e: ExtrasCancion? = null) =
        FilaOrden(id, titulo, artista, album, artista, dur, pista, agr, e)

    private fun ids(l: List<FilaOrden>) = l.map { it.id }
    private val filas = listOf(
        f(1, "banana", "Zeta", "B", pista = 2, dur = 300, agr = 10, e = ExtrasCancion(anio = 2010, genero = "Rock", archivo = "b.flac", carpeta = "/m/b", modificada = 5)),
        f(2, "Apple", "alfa", "A", pista = 1, dur = 100, agr = 30, e = ExtrasCancion(anio = 1999, archivo = "a.flac", carpeta = "/m/a", modificada = 9)),
        f(3, "cereza", "Beta", "A", pista = 0, dur = 200, agr = 20, e = ExtrasCancion(anio = 0, genero = "Jazz", archivo = "c.flac", carpeta = "/m/a", modificada = 1))
    )

    @Test fun contenido() {
        assertEquals(listOf(2L, 1L, 3L), ids(ordenarFilas(filas, CriterioOrden.TITULO, emptyMap(), emptyList())))
        assertEquals(listOf(2L, 3L, 1L), ids(ordenarFilas(filas, CriterioOrden.ARTISTA, emptyMap(), emptyList())))
        assertEquals(listOf(2L, 3L, 1L), ids(ordenarFilas(filas, CriterioOrden.DURACION, emptyMap(), emptyList())))
        // Sin número de pista o sin año: al final
        assertEquals(listOf(2L, 1L, 3L), ids(ordenarFilas(filas, CriterioOrden.PISTA, emptyMap(), emptyList())))
        assertEquals(listOf(2L, 1L, 3L), ids(ordenarFilas(filas, CriterioOrden.ANIO, emptyMap(), emptyList())))
        assertEquals(listOf(3L, 1L, 2L), ids(ordenarFilas(filas, CriterioOrden.GENERO, emptyMap(), emptyList())))
    }

    @Test fun actividad() {
        assertEquals(listOf(2L, 3L, 1L), ids(ordenarFilas(filas, CriterioOrden.AGREGADA_RECIENTE, emptyMap(), emptyList())))
        assertEquals(listOf(1L, 3L, 2L), ids(ordenarFilas(filas, CriterioOrden.AGREGADA_ANTIGUA, emptyMap(), emptyList())))
        assertEquals(listOf(3L, 1L, 2L), ids(ordenarFilas(filas, CriterioOrden.ULTIMA_REPRODUCCION, emptyMap(), listOf(3L, 1L))))
        assertEquals(listOf(1L, 2L, 3L), ids(ordenarFilas(filas, CriterioOrden.MAS_REPRODUCIDAS, mapOf(1L to 5, 3L to 0), emptyList())))
        assertEquals(listOf(2L, 1L, 3L), ids(ordenarFilas(filas, CriterioOrden.MODIFICADA, emptyMap(), emptyList())))
    }

    @Test fun organizacion() {
        assertEquals(listOf(1L, 2L, 3L), ids(ordenarFilas(filas, CriterioOrden.PERSONALIZADO, emptyMap(), emptyList())))
        assertEquals(listOf(2L, 3L, 1L), ids(ordenarFilas(filas, CriterioOrden.ORIGINAL_ALBUM, emptyMap(), emptyList())))
        assertEquals(listOf(2L, 1L, 3L), ids(ordenarFilas(filas, CriterioOrden.NOMBRE_ARCHIVO, emptyMap(), emptyList())))
        assertEquals(listOf(2L, 3L, 1L), ids(ordenarFilas(filas, CriterioOrden.CARPETA, emptyMap(), emptyList())))
    }

    @Test fun nombresGuardados() {
        assertEquals(CriterioOrden.ANIO, CriterioOrden.deNombre("ANIO"))
        assertEquals(CriterioOrden.PERSONALIZADO, CriterioOrden.deNombre("cualquier cosa"))
    }
}
