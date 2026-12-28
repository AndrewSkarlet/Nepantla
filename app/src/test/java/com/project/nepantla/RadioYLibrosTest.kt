package com.project.nepantla

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class RadioYLibrosTest {
    private fun estacion(id: String, genero: String = "", favorita: Boolean = false) = Estacion(id, id, genero, Color.Red, "http://a.b/$id", favorita = favorita)

    private val dial = listOf(estacion("a", "Jazz"), estacion("b", "Pop", favorita = true), estacion("c", "jazz", favorita = true))

    @Test
    fun `las favoritas van primero en el dial, y el genero no mira mayusculas`() {
        assertEquals(listOf("b", "c", "a"), enElDial(dial, null).map { it.id })
        assertEquals(listOf("c", "a"), enElDial(dial, "Jazz").map { it.id })
    }

    @Test
    fun `se abre en la que suena, o en la ultima que se escucho`() {
        assertEquals(2, estacionDeInicio(dial, "c", listOf("b")))
        assertEquals(1, estacionDeInicio(dial, null, listOf("borrada", "b")))
        assertEquals(0, estacionDeInicio(dial, null, emptyList()))
    }

    @Test
    fun `las escuchadas no se repiten y no crecen sin fin`() {
        assertEquals(listOf("b", "a", "c"), conReciente(listOf("a", "b", "c"), "b"))
        assertEquals(10, (1..30).fold(emptyList<String>()) { l, i -> conReciente(l, "$i") }.size)
    }

    @Test
    fun `la favorita se guarda con su estacion`() {
        assertEquals(dial, estacionesDeTexto(estacionesATexto(dial)))
    }

    private fun libro(id: Long, ruta: String, album: String = "Álbum desconocido", pista: Int = 0) = cancion(id, "Parte $id", "Autora", album).also {
        for ((k, v) in mapOf("ruta" to ruta, "pista" to pista)) Cancion::class.java.getDeclaredField(k).apply { isAccessible = true }.set(it, v)
    }

    @Test
    fun `cada carpeta de adentro o cada archivo suelto es un libro`() {
        val todos = listOf(
            libro(1, "/storage/emulated/0/Libros/El faro/02.mp3"), libro(2, "primary:Libros/El faro/01.mp3"), libro(3, "/storage/emulated/0/Libros/suelto.m4b"),
            libro(4, "/storage/emulated/0/Music/otro.m4b", album = "Cuentos"), libro(5, "/storage/emulated/0/Music/otro2.m4b", album = "Cuentos")
        )
        val libros = librosDe(todos, listOf("primary:Libros"))
        assertEquals(listOf("Cuentos", "El faro", "Parte 3"), libros.map(::nombreDeLibro))
        assertEquals(listOf(2L, 1L), libros[1].pistas.map { it.id })
        assertEquals("Autora · 2 partes", detalleDeLibro(libros[1]))
    }

    @Test
    fun `lo de una carpeta de audiolibros sale de la musica, salvo lo que se quito a mano`() {
        val (musica, libros) = separarAudiolibros((1L..3L).map { libro(it, "/storage/emulated/0/Libros/$it.mp3") }, emptyList(), emptyMap(), emptySet(), quitados = setOf(2), deCarpeta = setOf(1, 2))
        assertEquals(listOf(1L), libros.map { it.id })
        assertEquals(listOf(2L, 3L), musica.map { it.id })
    }
}
