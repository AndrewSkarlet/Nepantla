package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

// 0.35.1: en mezclado e infinito, la fila lleva 8 por venir y 8 anteriores
class VentanaFilaTest {
    // Una fila de `total` canciones que suena por la número `indice`
    private class Fila(total: Int, var indice: Int = 0, val vuelve: Boolean = false) {
        val ventana = VentanaFila<Int>()
        val lista = (0 until total).toMutableList()
        var fijas = 0
        val puestas = HashSet<Int>()
        val fallidas = HashSet<Int>()
        val suena: Int get() = lista[indice]
        val completa: List<Int> get() = ventana.completa(lista)
        init { acomodar() }
        fun acomodar() { indice = ventana.acomodar(lista, indice, fijas, vuelve, { it in puestas }, { it !in fallidas }) }
        fun mover(pasos: Int): Boolean = (indice + pasos in lista.indices).also { if (it) { indice += pasos; acomodar() } }
    }

    @Test
    fun quedan_ocho_por_venir_y_ocho_anteriores() {
        val f = Fila(3000)
        assertEquals((0..8).toList(), f.lista)
        repeat(100) { f.mover(1) }
        assertEquals(100, f.suena)
        assertEquals((92..108).toList(), f.lista)
        assertEquals("nada se pierde", (0 until 3000).toList(), f.completa)
    }

    @Test
    fun anterior_repite_lo_que_sono_y_no_se_traba_a_las_ocho() {
        val f = Fila(100)
        repeat(30) { f.mover(1) }
        for (esperada in 29 downTo 0) { assertTrue(f.mover(-1)); assertEquals(esperada, f.suena) }
        assertTrue("la primera de verdad", !f.mover(-1))
        repeat(99) { assertTrue(f.mover(1)) }
        assertEquals(99, f.suena)
        assertTrue("y la última", !f.mover(1))
    }

    @Test
    fun una_fila_chica_se_ve_entera() {
        val f = Fila(5)
        repeat(4) { f.mover(1); assertEquals((0..4).toList(), f.lista) }
    }

    @Test
    fun lo_que_puso_la_persona_y_lo_del_candado_no_se_esconde() {
        val f = Fila(100)
        f.puestas += 1000
        f.lista += 1000
        f.acomodar()
        assertEquals((0..8).toList() + 1000, f.lista)
        repeat(9) { f.mover(1) }
        assertEquals("sigue tras las que ya se veían", 1000, f.suena)
        assertEquals(9, f.lista[f.indice + 1])

        val c = Fila(100)
        c.lista.addAll(1, (1001..1006).toList())
        c.fijas = 12
        c.acomodar()
        assertEquals(12, c.lista.lastIndex)
    }

    @Test
    fun repetir_lista_empieza_otra_vez_por_la_mas_vieja() {
        val f = Fila(40, vuelve = true)
        repeat(100) { assertTrue(f.mover(1)) }
        assertEquals(100 % 40, f.suena)
        assertEquals((0 until 40).toSet(), f.completa.toSet())
        assertEquals(40, f.completa.size)
    }

    @Test
    fun las_que_fallan_dejan_su_lugar() {
        val f = Fila(100)
        f.fallidas += 1..8
        f.acomodar()
        assertEquals((0..16).toList(), f.lista)
    }

    @Test
    fun al_abrirla_vuelve_la_fila_entera_con_la_misma_sonando() {
        val azar = Random(7)
        val f = Fila(200, indice = 50)
        repeat(500) {
            f.mover(azar.nextInt(-8, 9))
            assertEquals((0 until 200).toList(), f.completa)
        }
        val suena = f.suena
        assertEquals(suena, f.lista[f.ventana.abrir(f.lista, f.indice)])
        assertEquals((0 until 200).toList(), f.lista)
    }
}
