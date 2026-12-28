package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// La música que se detenía sola: insistir con la salida, el microcorte con la pantalla apagada y el registro de paradas
class ParadasTest {
    // Bluetooth que cambia de salida varias veces al conectarse: antes, la cuarta en 10 s dejaba la música en pausa
    @Test fun `la salida perdida varias veces seguidas no detiene la musica`() {
        val r = RecuperacionSalida()
        assertEquals(listOf(0L, 0L, 0L, 2_000L), listOf(100_000L, 101_000, 102_000, 103_000).map { r.perdida(it) })
    }

    @Test fun `espera cada vez mas y al final se rinde`() {
        val r = RecuperacionSalida()
        var ahora = 100_000L
        val esperas = mutableListOf<Long>()
        while (true) { val e = r.perdida(ahora) ?: break; esperas += e; ahora += e + 500 }
        assertEquals(listOf<Long>(0, 0, 0, 2_000, 4_000, 8_000, 16_000, 30_000), esperas)
        assertEquals("el siguiente play empieza de cero", 0L, r.perdida(ahora + 1_000))
    }

    @Test fun `si la salida aguanto, la cuenta empieza otra vez`() {
        val r = RecuperacionSalida()
        repeat(4) { r.perdida(100_000L + it) }
        // La cuarta se abrió a los 2 s; aguantó más de 10
        assertEquals(0L, r.perdida(100_003L + 2_000 + 10_001))
    }

    @Test fun `el telefono no se duerme mientras puede volver de un microcorte`() {
        val r = ReconexionSalida()
        assertFalse(r.esperaMicrocorte(1_000))
        r.desconectado("EarPods", ReglaSalida.USB_DIADEMA, 1_000)
        assertTrue(r.esperaMicrocorte(1_000 + RECONEXION_MICROCORTE_MS))
        assertFalse("no para siempre", r.esperaMicrocorte(1_001 + RECONEXION_MICROCORTE_MS + MARGEN_DETECCION_MS))
        r.ordenDelUsuario()
        assertFalse("la persona ya decidió", r.esperaMicrocorte(1_500))
    }

    // Volvió a los 2 s, pero la app lo notó a los 7
    @Test fun `cuenta cuando volvio y no cuando se noto`() {
        val r = ReconexionSalida()
        r.desconectado("EarPods", ReglaSalida.USB_DIADEMA, 10_000)
        assertEquals(ReconexionSalida.Reconexion.SEGUIR, r.reconectado("EarPods", ReglaSalida.USB_DIADEMA, cuandoVolvio(12_000, r.ido?.cuandoMs, 17_000)))
        assertEquals("un aviso de antes de irse no sirve", 17_000L, cuandoVolvio(9_000, 10_000, 17_000))
        assertEquals(17_000L, cuandoVolvio(12_000, null, 17_000))
    }

    @Test fun `el registro guarda las ultimas, en una linea cada una`() {
        val linea = lineaDeParada(0, "Otra app\ntomó el audio", pantallaApagada = true)
        assertTrue(linea, linea.endsWith(" · pantalla apagada · Otra app tomó el audio"))
        assertEquals(listOf("2", "3", "4"), conParada(listOf("1", "2", "3"), "4", 3))
        assertNull(conParada(emptyList(), linea, 3).singleOrNull { '\n' in it })
    }
}
