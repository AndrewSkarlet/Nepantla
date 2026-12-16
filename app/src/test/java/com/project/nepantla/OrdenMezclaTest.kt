package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

// 0.14.0 #4a: el aleatorio baraja de verdad (Media3 1.11.1 no tiene orden aleatorio en
// SimpleBasePlayer: con Core la «Reproducción mixta» sonaba en orden desde una canción al azar)
class OrdenMezclaTest {

    // Elemento de la cola: se compara por identidad, como Elemento del reproductor
    private class E(val id: Int) {
        override fun toString() = "E$id"
    }

    // Lo que hace ReproductorNepantla con su lista y su índice en cada orden de Media3
    private class Cola(semilla: Int = 7) {
        val mezcla = OrdenMezcla<E>(Random(semilla))
        val lista = mutableListOf<E>()
        var indice = 0

        // handleSetMediaItems
        fun fijar(nuevos: List<E>, inicio: Int) {
            lista.clear()
            lista.addAll(nuevos)
            indice = inicio.coerceIn(0, (lista.size - 1).coerceAtLeast(0))
            indice = mezcla.alFijar(lista, indice)
        }

        // handleAddMediaItems
        fun agregar(index: Int, nuevos: List<E>) {
            lista.addAll(index, nuevos)
            if (index <= indice && lista.size > nuevos.size) indice += nuevos.size
            mezcla.alAgregar(lista, index, nuevos)
        }

        // handleRemoveMediaItems (sin el arranque de la siguiente)
        fun quitar(desde: Int, hasta: Int) {
            val actual = lista.getOrNull(indice)
            val quitaActual = indice in desde until hasta
            mezcla.alQuitar(lista.subList(desde, hasta).toList())
            repeat(hasta - desde) { lista.removeAt(desde) }
            if (lista.isEmpty()) indice = 0
            else if (quitaActual) indice = desde.coerceAtMost(lista.size - 1)
            else actual?.let { indice = lista.indexOf(it).coerceAtLeast(0) }
        }

        // handleMoveMediaItems
        fun mover(desde: Int, hasta: Int, nuevo: Int) {
            val actual = lista.getOrNull(indice)
            val movidos = lista.subList(desde, hasta).toList()
            repeat(hasta - desde) { lista.removeAt(desde) }
            lista.addAll(nuevo.coerceAtMost(lista.size), movidos)
            actual?.let { indice = lista.indexOf(it).coerceAtLeast(0) }
        }

        // handleSetShuffleModeEnabled
        fun aleatorio(encender: Boolean) {
            indice = if (encender) mezcla.activar(lista, indice) else mezcla.desactivar(lista, indice)
        }

        val actual get() = lista[indice]
    }

    private fun elementos(n: Int) = List(n) { E(it) }

    @Test
    fun encender_deja_la_actual_primero_y_baraja_el_resto() {
        val todos = elementos(30)
        val c = Cola()
        c.fijar(todos, inicio = 12)
        c.aleatorio(true)
        assertSame(todos[12], c.actual)
        assertEquals(0, c.indice)
        // Mismos elementos, ninguno perdido ni repetido
        assertEquals(todos.toSet(), c.lista.toSet())
        assertEquals(30, c.lista.size)
        // De verdad cambió el orden (con 29 por barajar, quedar igual es imposible en la práctica)
        assertNotEquals(todos.filter { it !== todos[12] }, c.lista.drop(1))
        assertTrue(c.mezcla.activa)
    }

    @Test
    fun reproduccion_mixta_baraja_de_verdad() {
        // Lo que hace MainActivity.mezclar: setMediaItems(lista, índice al azar) y luego aleatorio
        val todos = elementos(50)
        val c = Cola(semilla = 3)
        c.fijar(todos, inicio = 20)
        c.aleatorio(true)
        // Lo que sigue a la primera ya no es la 21, 22, 23… de la lista original
        assertNotEquals(todos.subList(21, 30), c.lista.subList(1, 10))
        assertEquals(todos.toSet(), c.lista.toSet())
    }

    @Test
    fun apagar_vuelve_al_orden_original_con_la_actual_en_su_lugar() {
        val todos = elementos(10)
        val c = Cola()
        c.fijar(todos, inicio = 4)
        c.aleatorio(true)
        // Avanza dos canciones en el orden barajado
        c.indice = 2
        val suena = c.actual
        c.aleatorio(false)
        assertEquals(todos, c.lista)
        assertSame(suena, c.actual)
        assertEquals(todos.indexOf(suena), c.indice)
        assertFalse(c.mezcla.activa)
        assertNull(c.mezcla.ordenOriginal())
    }

    @Test
    fun agregar_al_final_con_la_cola_barajada() {
        val todos = elementos(8)
        val c = Cola()
        c.fijar(todos, inicio = 0)
        c.aleatorio(true)
        val nuevos = listOf(E(100), E(101))
        c.agregar(c.lista.size, nuevos)
        // Suenan al final de lo barajado…
        assertEquals(nuevos, c.lista.takeLast(2))
        // …y quedan al final del orden original
        c.aleatorio(false)
        assertEquals(todos + nuevos, c.lista)
    }

    @Test
    fun reproducir_siguiente_con_la_cola_barajada() {
        val todos = elementos(8)
        val c = Cola()
        c.fijar(todos, inicio = 3)
        c.aleatorio(true)
        c.indice = 2
        val suena = c.actual
        val nuevo = E(200)
        // MainActivity.encolar(despuesDeLaActual = true): addMediaItems(actual + 1, …)
        c.agregar(c.indice + 1, listOf(nuevo))
        assertSame(nuevo, c.lista[c.indice + 1])
        assertSame(suena, c.actual)
        // En el orden original también queda justo después de la que sonaba
        c.aleatorio(false)
        assertSame(nuevo, c.lista[c.lista.indexOf(suena) + 1])
        assertEquals(9, c.lista.size)
        assertSame(suena, c.actual)
    }

    @Test
    fun agregar_antes_de_la_actual_corre_el_indice() {
        val todos = elementos(6)
        val c = Cola()
        c.fijar(todos, inicio = 0)
        c.aleatorio(true)
        c.indice = 3
        val suena = c.actual
        c.agregar(0, listOf(E(300)))
        assertSame(suena, c.actual)
        c.aleatorio(false)
        assertSame(suena, c.actual)
        assertEquals(7, c.lista.size)
    }

    @Test
    fun quitar_con_la_cola_barajada_quita_de_los_dos_ordenes() {
        val todos = elementos(10)
        val c = Cola()
        c.fijar(todos, inicio = 5)
        c.aleatorio(true)
        // Quita dos que no son la actual
        val quitados = c.lista.subList(3, 5).toList()
        c.quitar(3, 5)
        assertTrue(quitados.none { it in c.lista })
        assertSame(todos[5], c.actual)
        c.aleatorio(false)
        assertEquals(todos.filter { it !in quitados }, c.lista)
        assertSame(todos[5], c.actual)
    }

    @Test
    fun quitar_la_actual_con_la_cola_barajada() {
        val todos = elementos(6)
        val c = Cola()
        c.fijar(todos, inicio = 2)
        c.aleatorio(true)
        c.quitar(0, 1)
        assertFalse(todos[2] in c.lista)
        c.aleatorio(false)
        assertEquals(todos.filter { it !== todos[2] }, c.lista)
    }

    @Test
    fun mover_con_la_cola_barajada_no_cambia_el_orden_original() {
        val todos = elementos(8)
        val c = Cola()
        c.fijar(todos, inicio = 0)
        c.aleatorio(true)
        val antes = c.lista.toList()
        c.mover(5, 6, 1)
        assertSame(antes[5], c.lista[1])
        assertEquals(todos, c.mezcla.ordenOriginal())
        c.aleatorio(false)
        assertEquals(todos, c.lista)
        assertSame(todos[0], c.actual)
    }

    @Test
    fun cola_nueva_con_el_aleatorio_encendido_se_baraja() {
        val c = Cola()
        c.fijar(elementos(4), inicio = 0)
        c.aleatorio(true)
        val nueva = elementos(20)
        c.fijar(nueva, inicio = 7)
        assertSame(nueva[7], c.actual)
        assertEquals(0, c.indice)
        assertEquals(nueva.toSet(), c.lista.toSet())
        assertEquals(nueva, c.mezcla.ordenOriginal())
        c.aleatorio(false)
        assertEquals(nueva, c.lista)
        assertSame(nueva[7], c.actual)
    }

    @Test
    fun una_cancion_repetida_son_dos_elementos() {
        // Misma canción dos veces en la cola: se sigue cada una por separado
        val a1 = E(1); val b = E(2); val a2 = E(1); val c3 = E(3)
        val todos = listOf(a1, b, a2, c3)
        val c = Cola()
        c.fijar(todos, inicio = 2)
        c.aleatorio(true)
        assertSame(a2, c.actual)
        c.quitar(c.lista.indexOf(a1), c.lista.indexOf(a1) + 1)
        c.aleatorio(false)
        assertEquals(listOf(b, a2, c3), c.lista)
        assertSame(a2, c.actual)
    }

    @Test
    fun encender_dos_veces_o_apagar_sin_encender_no_hace_nada() {
        val todos = elementos(5)
        val c = Cola()
        c.fijar(todos, inicio = 1)
        c.aleatorio(false)
        assertEquals(todos, c.lista)
        assertEquals(1, c.indice)
        c.aleatorio(true)
        val barajada = c.lista.toList()
        c.aleatorio(true)
        assertEquals(barajada, c.lista)
    }

    @Test
    fun restaurar_el_orden_original_guardado() {
        // 0.14.0 #4: la cola vuelve en el orden en que sonaba y con su orden original
        val todos = elementos(5)
        val suena = listOf(todos[3], todos[0], todos[4], todos[1], todos[2])
        val c = Cola()
        c.lista.addAll(suena)
        c.mezcla.restaurar(c.lista, todos)
        assertTrue(c.mezcla.activa)
        assertEquals(suena, c.lista) // no se baraja de nuevo
        c.aleatorio(false)
        assertEquals(todos, c.lista)
        // Sin orden original, o con uno que no coincide: sin aleatorio
        val d = Cola()
        d.lista.addAll(suena)
        d.mezcla.restaurar(d.lista, null)
        assertFalse(d.mezcla.activa)
        d.mezcla.restaurar(d.lista, todos.take(4))
        assertFalse(d.mezcla.activa)
    }

    @Test
    fun cola_vacia_con_aleatorio() {
        val c = Cola()
        c.aleatorio(true)
        assertTrue(c.lista.isEmpty())
        assertEquals(0, c.indice)
        val nuevos = elementos(3)
        c.agregar(0, nuevos)
        c.aleatorio(false)
        assertEquals(nuevos, c.lista)
    }
}
