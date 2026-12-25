package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.34.1: a Media3 solo se le avisa si algo cambió
class LoDichoTest {
    private class Fila(var item: Any = Any(), var ms: Long = 200_000)
    private val lista = MutableList(3_500) { Fila() }
    private val dicho = LoDicho<Fila>({ it.item }, { it.ms })
    private val resto = listOf<Any?>(4, true, null)
    private fun decir(pos: Long = 10_000, vel: Float = 1f, t: Long = 0) = dicho.anotar(lista, resto, pos, vel, t)
    private fun cambio(pos: Long = 10_000, vel: Float = 1f, t: Long = 0, l: List<Fila> = lista, r: List<Any?> = resto) = dicho.cambio(l, r, pos, vel, t)

    @Test fun `una hora sonando sin cambios no avisa ni una vez`() {
        assertTrue("al empezar, sí", cambio())
        decir()
        // El sondeo llega unos ms tarde, nunca igual
        assertEquals(0, (1L..3_600).count { s -> cambio(pos = 10_000 + s * 1_000 - s % 30, t = s * 1_000) })
        decir(vel = 1.25f)
        assertFalse("a otra velocidad también avanza sola", cambio(pos = 10_000 + 75_000, vel = 1.25f, t = 60_000))
        decir(vel = 0f)
        assertFalse("en pausa no se mueve", cambio(vel = 0f, t = 60_000))
    }

    @Test fun `la posicion se corrige si se aparta`() {
        decir()
        assertFalse(cambio(pos = 11_000 + DERIVA_MAXIMA_MS, t = 1_000))
        assertTrue(cambio(pos = 11_000 + DERIVA_MAXIMA_MS + 1, t = 1_000))
        assertTrue("se atoró: el motor no avanzó", cambio(pos = 10_000, t = 1_000))
        assertTrue("pausa", cambio(vel = 0f))
    }

    @Test fun `cualquier cambio de la fila se avisa`() {
        decir()
        assertTrue(cambio(l = lista.dropLast(1)))
        assertTrue("cambiar de lugar", cambio(l = lista.toMutableList().also { val x = it.removeAt(5); it.add(6, x) }))
        assertTrue("la misma canción, en otro elemento", cambio(l = lista.toMutableList().also { it[7] = Fila(it[7].item) }))
        assertTrue("indice, estado, modo…", cambio(r = listOf(5, true, null)))
        lista.last().ms = 201_000
        assertTrue("se supo cuánto dura", cambio())
        decir(); assertFalse(cambio())
        lista[9].item = Any()
        assertTrue("se renombró su playlist", cambio())
        decir(); assertFalse(cambio())
    }

    // Que el sondeo no vuelva a avisar siempre
    @Test fun `el sondeo pregunta antes de avisar`() {
        val texto = java.io.File("src/main/java/com/project/nepantla/ReproductorNepantla.kt").readText()
        val sondeo = texto.substringAfter("private fun revisarMotor(").substringBefore("private fun revisarSalto(")
        assertTrue("if (hayAlgoNuevo()) invalidateState()" in sondeo)
    }
}
