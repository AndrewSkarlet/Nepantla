package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Vibrar con la música
class VibracionTest {
    @Test
    fun `solo vibra encendida, con vibrador y mientras suena algo`() {
        assertTrue(debeVibrar(encendida = true, puede = true, musica = true, radio = false))
        assertTrue(debeVibrar(encendida = true, puede = true, musica = false, radio = true))
        assertFalse(debeVibrar(encendida = false, puede = true, musica = true, radio = true))
        assertFalse(debeVibrar(encendida = true, puede = false, musica = true, radio = true))
        // En pausa
        assertFalse(debeVibrar(encendida = true, puede = true, musica = false, radio = false))
    }

    // createOneShot lanza una excepción fuera de 1..255 o sin duración
    @Test
    fun `con control de intensidad la fuerza se nota y siempre es valida`() {
        val pulsos = (-5..200).map { pulsoPara(it, conIntensidad = true)!! }
        assertTrue(pulsos.all { it.amplitud in 1..255 && it.ms in 1..60 })
        assertEquals(255, pulsoPara(100, true)!!.amplitud)
        assertTrue(pulsoPara(20, true)!!.amplitud < pulsoPara(80, true)!!.amplitud)
    }

    @Test
    fun `sin control de intensidad solo los golpes marcados, y mas largos los fuertes`() {
        assertNull(pulsoPara(10, conIntensidad = false))
        assertEquals(-1, pulsoPara(50, false)!!.amplitud)
        assertTrue(pulsoPara(40, false)!!.ms < pulsoPara(100, false)!!.ms)
    }

    // Lo de fábrica es lo que Andrew probó y le gustó
    @Test
    fun `de fabrica vibra como la primera version`() {
        assertEquals(Pulso(60, 255), pulsoPara(100, true))
        assertEquals(Pulso(42, 157), pulsoPara(50, true))
        assertEquals(30, fuerzaMinimaSencilla(DETALLE_DE_FABRICA))
        assertEquals(FuenteVibracion.GRAVES, FuenteVibracion.desdeClave("OTRA"))
    }

    @Test
    fun `la intensidad sube y baja sin salirse de lo que acepta Android`() {
        for (f in 1..100) {
            val pulsos = (0..200 step 10).map { pulsoPara(f, true, it)!! }
            assertTrue(pulsos.all { it.amplitud in 1..255 && it.ms in 1..75 })
            assertTrue(pulsos.zipWithNext().all { (a, b) -> a.amplitud <= b.amplitud && a.ms <= b.ms })
        }
        assertTrue(pulsoPara(80, true, 10)!!.amplitud < 30)
        assertTrue(pulsoPara(100, true, 150)!!.ms > 60)
    }

    @Test
    fun `sin control de intensidad el detalle decide que golpes flojos se sienten`() {
        assertEquals(listOf(60, 30, 5), listOf(0, 50, 100).map(::fuerzaMinimaSencilla))
        assertNull(pulsoPara(40, false, detalle = 0))
        assertEquals(Pulso(18, -1), pulsoPara(10, false, detalle = 100))
    }

    // Core deja 80 ms o más entre golpes: el pulso cabe y el teléfono descansa
    @Test
    fun `un pulso termina antes del siguiente golpe`() =
        listOf(true, false).forEach { assertTrue(pulsoPara(100, it)!!.ms <= 60) }
}
