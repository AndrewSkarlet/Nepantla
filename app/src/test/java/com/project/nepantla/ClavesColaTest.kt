package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

// Bloque 0.11.0 C4: claves de la fila de reproducción que no dependen de la posición
class ClavesColaTest {

    // Lo que hace MediaController.moveMediaItem(desde, hasta)
    private fun mover(cola: List<Long>, desde: Int, hasta: Int): List<Long> =
        cola.toMutableList().apply { add(hasta, removeAt(desde)) }

    @Test
    fun son_unicas_aunque_una_cancion_este_repetida() {
        val claves = clavesCola(listOf(5L, 7L, 5L, 9L, 5L))
        assertEquals(listOf("5#0", "7#0", "5#1", "9#0", "5#2"), claves)
        assertEquals(claves.size, claves.toSet().size)
    }

    @Test
    fun al_mover_una_cancion_ninguna_fila_cambia_de_clave() {
        val antes = listOf(10L, 11L, 12L, 13L, 14L, 15L)
        val despues = mover(antes, desde = 1, hasta = 4)
        val clavePorIdAntes = antes.zip(clavesCola(antes)).toMap()
        val clavePorIdDespues = despues.zip(clavesCola(despues)).toMap()
        // Cada canción conserva exactamente su clave en su nueva posición
        assertEquals(clavePorIdAntes, clavePorIdDespues)
    }

    @Test
    fun con_la_clave_anterior_el_tramo_movido_si_cambiaba() {
        // Por qué se cambió: "cola_${i}_$id" dependía de la posición
        fun claveVieja(cola: List<Long>) = cola.mapIndexed { i, id -> "cola_${i}_$id" }
        val antes = listOf(10L, 11L, 12L, 13L)
        val despues = mover(antes, desde = 0, hasta = 3)
        val cambiadasViejas = claveVieja(despues).filter { it !in claveVieja(antes) }.size
        val cambiadasNuevas = clavesCola(despues).filter { it !in clavesCola(antes) }.size
        assertEquals(4, cambiadasViejas)
        assertEquals(0, cambiadasNuevas)
    }

    @Test
    fun con_repetidas_las_claves_siguen_el_orden_de_aparicion() {
        // Al mover una repetida por encima de otra igual, intercambian clave: son filas
        // idénticas (misma canción), así que no se nota; lo importante es que sigan siendo únicas
        val despues = mover(listOf(5L, 7L, 5L), desde = 2, hasta = 0)
        assertEquals(listOf("5#0", "5#1", "7#0"), clavesCola(despues))
        assertNotEquals(clavesCola(despues)[0], clavesCola(despues)[1])
    }

    @Test
    fun cola_vacia() {
        assertEquals(emptyList<String>(), clavesCola(emptyList()))
    }
}
