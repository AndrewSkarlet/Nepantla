package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompartirLetraTest {
    private val lineas = listOf(LineaLetra(1000, "uno"), LineaLetra(2000, "dos"), LineaLetra(3000, "tres"), LineaLetra(4000, "cuatro"))

    @Test
    fun `las pausas no se pueden escoger`() {
        val letra = Letra(listOf(LineaLetra(0, ""), LineaLetra(1000, "uno"), LineaLetra(2000, "  "), LineaLetra(3000, "dos")), true)
        assertEquals(listOf("uno", "dos"), lineasParaCompartir(letra).map { it.texto })
    }

    @Test
    fun `caben cinco lineas y quedan en el orden de la cancion`() {
        assertEquals(listOf(1, 3), conLinea(listOf(3), 1))
        assertEquals(listOf(3), conLinea(listOf(1, 3), 1))
        val llenas = listOf(0, 1, 2, 3, 4)
        assertEquals(llenas, conLinea(llenas, 5))
        assertEquals(listOf(0, 1, 2, 3), conLinea(llenas, 4))
    }

    @Test
    fun `empieza por la linea que suena`() {
        assertEquals(listOf(1, 2, 3), lineasDeInicio(lineas, 2500))
        assertEquals(listOf(3), lineasDeInicio(lineas, 9000))
        // Antes de la primera, y sin saber la posición
        assertEquals(listOf(0, 1, 2), lineasDeInicio(lineas, 0))
        assertEquals(listOf(0, 1, 2), lineasDeInicio(lineas, null))
        assertEquals(emptyList<Int>(), lineasDeInicio(emptyList(), null))
    }

    @Test
    fun `la letra se achica hasta que cabe, y no pasa del minimo`() {
        assertEquals(78f, tamanoQueCabe(78f, 28f) { true })
        assertEquals(60f, tamanoQueCabe(78f, 28f) { it <= 60f })
        assertEquals(28f, tamanoQueCabe(78f, 28f) { false })
    }

    @Test
    fun `el nombre del archivo no lleva signos que no se permiten`() {
        assertEquals("Qué  AC DC", nombreDeArchivo("Qué? AC/DC"))
        assertEquals("Canción", nombreDeArchivo("???"))
    }

    @Test
    fun `el fondo queda borroso y sin escalones`() {
        val lado = 120
        // El peor caso: mitad negra y mitad blanca
        val negro = 0xFF000000.toInt()
        val borrosa = desenfocar(IntArray(lado * lado) { if (it % lado < lado / 2) negro else -1 }, lado, lado / 14)
        val fila = List(lado) { borrosa[60 * lado + it] and 255 }
        assertEquals(0, fila.first())
        assertEquals(255, fila.last())
        assertTrue("salto de ${fila.zipWithNext { a, b -> b - a }.max()}", fila.zipWithNext { a, b -> b - a }.all { it in 0..14 })
        // Derecha, no de lado: todas las filas son iguales
        assertEquals(fila, List(lado) { borrosa[it] and 255 })
        // Un color parejo no cambia, tampoco en las orillas
        val rojo = 0xFFC01020.toInt()
        assertTrue(desenfocar(IntArray(400) { rojo }, 20, 5).all { it == rojo })
    }
}
