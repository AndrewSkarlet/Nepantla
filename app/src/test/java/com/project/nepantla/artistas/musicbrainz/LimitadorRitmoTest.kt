package com.project.nepantla.artistas.musicbrainz

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LimitadorRitmoTest {
    @Test fun `entre solicitudes seguidas pasa al menos el intervalo`() = runBlocking {
        val t = TiempoFalso()
        val l = LimitadorRitmo(1100, t.reloj, t.espera)
        val horas = ArrayList<Long>()
        repeat(4) { l.conRitmo { horas += t.ms } }
        horas.zipWithNext().forEach { (a, b) -> assertTrue("${b - a} < 1100", b - a >= 1100) }
    }

    @Test fun `la primera solicitud no espera`() = runBlocking {
        val t = TiempoFalso()
        LimitadorRitmo(1100, t.reloj, t.espera).conRitmo { }
        assertTrue(t.esperas.isEmpty())
    }

    @Test fun `una pausa larga no deja ir mas rapido ni obliga a esperar de mas`() = runBlocking {
        val t = TiempoFalso()
        val l = LimitadorRitmo(1100, t.reloj, t.espera)
        l.conRitmo { }
        t.ms += 60_000 // pausa de un minuto
        l.conRitmo { }
        assertTrue(t.esperas.isEmpty())
        // y justo después sigue mandando el ritmo
        l.conRitmo { }
        assertEquals(1, t.esperas.size)
        assertTrue(t.esperas.single() in 1..1100)
    }

    @Test fun `una respuesta lenta cuenta y no se puede hacer rafaga despues`() = runBlocking {
        val t = TiempoFalso()
        val l = LimitadorRitmo(1100, t.reloj, t.espera)
        l.conRitmo { t.ms += 900 } // la respuesta tardó 0,9 s
        l.conRitmo { }
        assertEquals(listOf(1100L), t.esperas) // desde que terminó la anterior
    }

    @Test fun `llamadas simultaneas se ponen en fila`() = runBlocking {
        val t = TiempoFalso()
        val l = LimitadorRitmo(1100, t.reloj, t.espera)
        val horas = java.util.Collections.synchronizedList(ArrayList<Long>())
        (1..5).map { async(kotlinx.coroutines.Dispatchers.Default) { l.conRitmo { horas += t.ms } } }.awaitAll()
        val orden = horas.sorted()
        orden.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= 1100) }
    }

    @Test fun `el cliente limitado pasa todas las solicitudes por el limitador, tambien las de desempate`() = runBlocking {
        val t = TiempoFalso()
        val cliente = ClienteFalso(reloj = t.reloj)
        val c = ClienteLimitado(cliente, LimitadorRitmo(1100, t.reloj, t.espera))
        c.buscarArtista("a"); c.artistasConAlbum("a", "x"); c.buscarArtista("b")
        cliente.horas.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= 1100) }
        assertEquals(3, cliente.total.get())
    }
}
