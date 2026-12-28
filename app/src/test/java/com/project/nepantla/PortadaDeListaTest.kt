package com.project.nepantla

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PortadaDeListaTest {
    private fun de(id: Long, album: String) = cancion(id, "Canción $id", "Artista", album, albumId = album.hashCode().toLong().and(0xFFFF) + 1)

    @Test
    fun `cuatro portadas de albumes distintos, y con menos una sola`() {
        val lista = listOf(de(1, "Uno"), de(2, "Uno"), de(3, "Dos"), de(4, "Tres"), de(5, "Cuatro"), de(6, "Cinco"))
        assertEquals(listOf(1L, 3L, 4L, 5L), portadasDeLista(lista).map { it.id })
        assertEquals(listOf(1L), portadasDeLista(lista.take(4)).map { it.id })
        assertEquals(emptyList<ParteDePortada>(), portadasDeLista(emptyList()))
    }

    @Test
    fun `el resumen solo dice lo que la lista tiene distinto`() {
        assertNull(resumenDeSonido(null, SonidoDeLista.GENERAL))
        assertEquals("EQ Mis graves · mezclar 6 s", resumenDeSonido("Mis graves", SonidoDeLista(crossfadeS = 6)))
        assertEquals("sin mezclar · velocidad normal · sin volumen parejo", resumenDeSonido(null, SonidoDeLista(AjusteTempo(), 0, ModoRg.APAGADO)))
    }

    @Test
    fun `deshacer devuelve cada cancion a su lugar, y respeta lo que se hizo despues`() {
        assertEquals(listOf(1L, 2L, 3L), listaAlDeshacer(listOf(1, 2, 3), listOf(1, 3), listOf(1, 3)))
        assertEquals(listOf(3L, 1L, 9L, 2L), listaAlDeshacer(listOf(1, 2, 3), listOf(1, 3), listOf(3, 1, 9)))
        // Si mientras tanto se volvió a agregar, no queda dos veces
        assertEquals(listOf(1L, 3L, 2L), listaAlDeshacer(listOf(1, 2, 3), listOf(1, 3), listOf(1, 3, 2)))
    }

    @Test
    fun `una estacion se encuentra por su nombre o su genero`() {
        val lista = listOf(Estacion("a", "Radio Clásica", "Clásica", Color.Red, "http://a.b"), Estacion("b", "Pop Total", "Éxitos", Color.Red, "http://a.b"), Estacion("c", "Onda Pop", "Pop", Color.Red, "http://a.b"))
        assertEquals(listOf("a"), buscarEstaciones(lista, "clasica").map { it.id })
        assertEquals(listOf("b", "c"), buscarEstaciones(lista, "pop").map { it.id })
        assertEquals(listOf("b"), buscarEstaciones(lista, "exitos total").map { it.id })
        assertEquals(emptyList<String>(), buscarEstaciones(lista, "otal").map { it.id })
        assertEquals(emptyList<String>(), buscarEstaciones(lista, "  ").map { it.id })
    }
}
