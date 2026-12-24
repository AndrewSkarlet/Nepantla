package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

// 0.30.0 #2: ∞, seguir con canciones parecidas al acabarse la fila
class FilaInfinitaTest {
    private fun c(id: Long, artista: String = "A$id", titulo: String = "T$id") = cancion(id, titulo, artista, "Álbum")
    private fun ids(l: List<Cancion>) = l.map { it.id }

    @Test
    fun solo_actua_si_la_fila_se_acaba() {
        val actuan = ModoRepeticion.entries.filter { sigueSinFin(true, it) }
        assertEquals(listOf(ModoRepeticion.HASTA_EL_FINAL, ModoRepeticion.CONTINUA), actuan)
        assertTrue(ModoRepeticion.entries.none { sigueSinFin(false, it) })
    }

    @Test
    fun siguen_las_mas_parecidas_en_su_orden() {
        val biblioteca = (1L..60L).map { c(it) }
        val parecidas = (30L..34L).map { c(it) }
        val r = conQueSeguir(c(1), parecidas, biblioteca, setOf(1L), cuantas = 5, azar = Random(1))
        assertEquals(ids(parecidas), ids(r))
        // Con más donde elegir: de entre las mejores, sin perder el orden, y no siempre las mismas
        val muchas = (20L..50L).map { c(it) }
        val tandas = (1..8).map { ids(conQueSeguir(c(1), muchas, biblioteca, setOf(1L), cuantas = 5, azar = Random(it))) }
        for (t in tandas) {
            assertEquals(5, t.size)
            assertTrue("$t", t.all { it in 20L..29L } && t == t.sorted())
        }
        assertTrue(tandas.toSet().size > 1)
    }

    @Test
    fun no_repite_lo_de_la_fila_ni_en_otro_disco() {
        val biblioteca = listOf(c(1), c(2), c(3), c(4, artista = "A2", titulo = "t2"), c(5))
        val r = conQueSeguir(c(1), listOf(biblioteca[1], biblioteca[3], biblioteca[4]), biblioteca, setOf(1L, 2L), cuantas = 5, azar = Random(1))
        assertEquals(listOf(5L, 3L), ids(r))
    }

    @Test
    fun sin_analizar_sigue_el_mismo_artista_y_luego_lo_que_haya() {
        val biblioteca = listOf(c(1, "Ana"), c(2, "Luz"), c(3, "ANA"), c(4, "Luz"), c(5, "Ana"))
        val r = ids(conQueSeguir(biblioteca[0], emptyList(), biblioteca, setOf(1L), cuantas = 4, azar = Random(2)))
        assertEquals(setOf(3L, 5L), r.take(2).toSet())
        assertEquals(setOf(2L, 4L), r.drop(2).toSet())
    }

    @Test
    fun una_biblioteca_chica_no_se_acaba() {
        assertEquals("grande: no repite nada de la fila", (1L..10L).toSet(), sinRepetir((1L..10L).toList(), 3000))
        assertEquals("chica: solo lo último", setOf(4L, 5L, 6L), sinRepetir((1L..6L).toList(), 6))
        val biblioteca = (1L..6L).map { c(it) }
        var fila = listOf(1L)
        repeat(20) { fila = fila + ids(conQueSeguir(c(fila.last()), emptyList(), biblioteca, sinRepetir(fila, 6), azar = Random(it))) }
        assertTrue(fila.size > 40)
        assertTrue("nunca dos veces seguidas", fila.zipWithNext().none { (a, b) -> a == b })
    }

    @Test
    fun las_parecidas_dejan_fuera_las_de_la_fila() {
        val m = PerfilMusical(Dato(120.0, 1.0, OrigenDato.MANO), null, 0.6)
        val todas = listOf(DatosParecido(c(1), m), DatosParecido(c(2), m), DatosParecido(c(3, "a2", "t2"), m), DatosParecido(c(4), m))
        assertEquals(listOf(4L), parecidas(todas[0], todas, fuera = setOf(2L)).map { it.cancion.id })
    }

    @Test
    fun se_guarda_con_la_cola_y_vuelve() = BaseSqlPrueba().use { b ->
        TablasCola.crear(b)
        val t = TablasCola(b)
        val filas = listOf(FilaCola(10, null, null))
        val estado = EstadoCola(VERSION_COLA_GUARDADA, 0, 10, 0, 0, false, infinita = true)
        t.escribir(filas, estado, null, 1)
        assertEquals(estado, t.leer().second)
        assertTrue(planRestauracion(filas, t.leer().second) { true }!!.infinita)
        t.escribir(null, estado.copy(infinita = false), null, 2)
        assertFalse(t.leer().second!!.infinita)
    }

    @Test
    fun el_aviso_dice_si_va_a_actuar() {
        assertEquals("Al acabarse la fila, siguen canciones parecidas", avisoDeInfinita(true, ModoRepeticion.HASTA_EL_FINAL))
        assertEquals("∞ no actúa mientras esté «Repetir lista»", avisoDeInfinita(true, ModoRepeticion.REPETIR_LISTA))
        assertEquals("∞ apagado", avisoDeInfinita(false, ModoRepeticion.REPETIR_LISTA))
    }
}
