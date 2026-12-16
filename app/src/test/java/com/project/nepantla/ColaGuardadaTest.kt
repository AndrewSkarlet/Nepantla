package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.14.0 #4: qué se restaura de la cola guardada (lógica pura; el almacén es SQLite)
class ColaGuardadaTest {

    private fun filas(vararg ids: Long) = ids.map { FilaCola(it, null, null) }
    private fun estado(indice: Int, id: Long?, posicion: Long = 42_000, repeticion: Int = 0, aleatorio: Boolean = false) =
        EstadoCola(VERSION_COLA_GUARDADA, indice, id, posicion, repeticion, aleatorio)

    @Test
    fun todas_existen_se_restaura_tal_cual() {
        val f = filas(10, 11, 12, 13)
        val p = planRestauracion(f, estado(2, 12, repeticion = 1), existe = { true })!!
        assertEquals(listOf(0, 1, 2, 3), p.conservadas)
        assertEquals(2, p.indice)
        assertEquals(42_000L, p.posicionMs)
        assertEquals(1, p.repeticion)
        assertNull(p.ordenOriginal)
    }

    @Test
    fun faltan_canciones_antes_de_la_actual_el_indice_se_corre() {
        val f = filas(10, 11, 12, 13, 14)
        val p = planRestauracion(f, estado(3, 13), existe = { it != 0 && it != 1 })!!
        assertEquals(listOf(2, 3, 4), p.conservadas)
        assertEquals(1, p.indice) // la 13, ahora en el lugar 1
        assertEquals(42_000L, p.posicionMs) // la actual sigue: conserva su posición
    }

    @Test
    fun la_actual_ya_no_existe_sigue_la_siguiente_desde_el_principio() {
        val f = filas(10, 11, 12, 13)
        val p = planRestauracion(f, estado(1, 11), existe = { it != 1 })!!
        assertEquals(listOf(0, 2, 3), p.conservadas)
        assertEquals(1, p.indice) // la 12
        assertEquals(0L, p.posicionMs)
    }

    @Test
    fun la_actual_era_la_ultima_y_ya_no_existe_queda_la_anterior() {
        val f = filas(10, 11, 12)
        val p = planRestauracion(f, estado(2, 12), existe = { it != 2 })!!
        assertEquals(listOf(0, 1), p.conservadas)
        assertEquals(1, p.indice)
        assertEquals(0L, p.posicionMs)
    }

    @Test
    fun ninguna_existe_no_se_restaura() {
        assertNull(planRestauracion(filas(10, 11), estado(0, 10), existe = { false }))
    }

    @Test
    fun cola_vacia_sin_estado_o_version_desconocida_no_se_restaura() {
        assertNull(planRestauracion(emptyList(), estado(0, null), existe = { true }))
        assertNull(planRestauracion(filas(10), null, existe = { true }))
        assertNull(planRestauracion(filas(10), estado(0, 10).copy(version = 99), existe = { true }))
    }

    @Test
    fun cancion_repetida_se_distingue_por_el_indice() {
        val f = filas(7, 8, 7, 9)
        val p = planRestauracion(f, estado(2, 7), existe = { true })!!
        assertEquals(2, p.indice) // la segunda vez que aparece la 7, no la primera
    }

    @Test
    fun indice_que_no_coincide_con_el_id_busca_la_fila_mas_cercana() {
        val f = filas(7, 8, 9, 7)
        assertEquals(3, indiceGuardado(f, estado(2, 7)))
        assertEquals(1, indiceGuardado(f, estado(1, 8)))
        assertEquals(2, indiceGuardado(f, estado(2, 55))) // id que no está: el índice tal cual
        assertEquals(3, indiceGuardado(f, estado(40, null))) // fuera de rango: acotado
    }

    @Test
    fun aleatorio_restaura_el_orden_original_sin_las_que_faltan() {
        // Suena: 30, 10, 20, 40; el original era 10, 20, 30, 40
        val f = listOf(FilaCola(30, null, 2), FilaCola(10, null, 0), FilaCola(20, null, 1), FilaCola(40, null, 3))
        val p = planRestauracion(f, estado(0, 30, aleatorio = true), existe = { it != 2 })!! // falta la 20
        assertEquals(listOf(0, 1, 3), p.conservadas) // 30, 10, 40
        // Original entre las conservadas: 10 (lugar 1), 30 (lugar 0), 40 (lugar 2)
        assertEquals(listOf(1, 0, 2), p.ordenOriginal)
    }

    @Test
    fun aleatorio_con_posiciones_incompletas_o_repetidas_se_restaura_sin_aleatorio() {
        val incompletas = listOf(FilaCola(1, null, 0), FilaCola(2, null, null))
        assertNull(planRestauracion(incompletas, estado(0, 1, aleatorio = true), existe = { true })!!.ordenOriginal)
        val repetidas = listOf(FilaCola(1, null, 0), FilaCola(2, null, 0))
        assertNull(planRestauracion(repetidas, estado(0, 1, aleatorio = true), existe = { true })!!.ordenOriginal)
    }

    @Test
    fun posiciones_originales_para_guardar() {
        // Suena en el orden de la lista; el original visita los índices 1, 2, 0
        assertEquals(listOf(2, 0, 1), posicionesOriginales(3, listOf(1, 2, 0)))
        assertEquals(listOf(null, null), posicionesOriginales(2, null))
        // Incoherente (tamaño distinto o índices repetidos): sin orden original
        assertEquals(listOf(null, null, null), posicionesOriginales(3, listOf(0, 1)))
        assertEquals(listOf(null, null), posicionesOriginales(2, listOf(0, 0)))
    }

    @Test
    fun guardar_y_restaurar_el_orden_original_dan_lo_mismo() {
        val original = listOf(3, 0, 4, 1, 2) // índices de la lista, en el orden original
        val pos = posicionesOriginales(5, original)
        val f = (0 until 5).map { FilaCola(100L + it, null, pos[it]) }
        val p = planRestauracion(f, estado(0, 100, aleatorio = true), existe = { true })!!
        assertEquals(original, p.ordenOriginal)
    }

    @Test
    fun la_firma_cambia_con_el_orden_y_con_el_original() {
        val a = filas(1, 2, 3)
        assertEquals(firmaCola(a), firmaCola(filas(1, 2, 3)))
        assertNotEquals(firmaCola(a), firmaCola(filas(1, 3, 2)))
        assertNotEquals(firmaCola(a), firmaCola(filas(1, 2)))
        assertNotEquals(firmaCola(a), firmaCola(a.map { it.copy(posOriginal = 0) }))
        assertNotEquals(firmaCola(emptyList()), firmaCola(filas(0)))
    }

    @Test
    fun la_posicion_se_guarda_solo_sonando_y_cada_intervalo() {
        assertEquals(30_000L, INTERVALO_GUARDAR_POSICION_MS)
        assertFalse(debeGuardarPosicion(sonando = false, ultimaMs = 0, ahoraMs = 100_000))
        assertFalse(debeGuardarPosicion(sonando = true, ultimaMs = 80_000, ahoraMs = 100_000))
        assertTrue(debeGuardarPosicion(sonando = true, ultimaMs = 70_000, ahoraMs = 100_000))
    }

    @Test
    fun consultas_en_tandas() {
        val ids = (1L..1201L).toList()
        val t = enTandas(ids)
        assertEquals(listOf(500, 500, 201), t.map { it.size })
        assertEquals(ids, t.flatten())
        assertTrue(enTandas(emptyList<Long>()).isEmpty())
    }
}
