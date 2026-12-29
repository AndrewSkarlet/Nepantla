package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RespaldoAutomaticoTest {
    private val hora = 3_600_000L
    private val dia = 24 * hora

    @Test fun `toca segun cada cuanto`() {
        val ahora = 100 * dia
        assertFalse("apagado", tocaRespaldar(null, null, ahora))
        assertTrue("el primero", tocaRespaldar(CadaCuanto.MES, null, ahora))
        assertFalse(tocaRespaldar(CadaCuanto.SEMANA, ahora - 6 * dia, ahora))
        assertTrue(tocaRespaldar(CadaCuanto.SEMANA, ahora - 7 * dia, ahora))
        assertTrue(tocaRespaldar(CadaCuanto.MES, ahora - 30 * dia, ahora))
    }

    @Test fun `Android lo lanza un poco antes y no se salta un dia`() {
        val ahora = 100 * dia
        assertTrue(tocaRespaldar(CadaCuanto.DIA, ahora - 20 * hora, ahora))
        assertFalse("dos el mismo día, no", tocaRespaldar(CadaCuanto.DIA, ahora - 8 * hora, ahora))
    }

    @Test fun `si el reloj se atraso no espera meses`() = assertTrue(tocaRespaldar(CadaCuanto.DIA, 200 * dia, 100 * dia))

    @Test fun `solo borra los suyos, y los mas viejos`() {
        val suyos = (1..5).map { nombreDeAutomatico(it * 40 * dia) }
        val delaPersona = listOf("Nepantla 2026-12-01.nep", "Nepantla automático 2026-12-01 10.00 (copia).nep", "Nepantla automático.nep", "foto.jpg")
        assertEquals(suyos.take(2), respaldosQueSobran((delaPersona + suyos).shuffled(), 3))
        assertTrue(respaldosQueSobran(suyos + delaPersona, 10).isEmpty())
        assertEquals("nunca se quedan en cero", 4, respaldosQueSobran(suyos, 0).size)
    }

    @Test fun `la imagen de la carpeta o la de la cancion, la que se prefiera, y si falta la otra`() {
        assertEquals("canción", primeraPortada(false, { "carpeta" }) { "canción" })
        assertEquals("carpeta", primeraPortada(true, { "carpeta" }) { "canción" })
        assertEquals("canción", primeraPortada(true, { null }) { "canción" })
        assertEquals("carpeta", primeraPortada(false, { "carpeta" }) { null })
        primeraPortada(true, { "carpeta" }) { error("no se lee la que no hace falta") }
    }
}
