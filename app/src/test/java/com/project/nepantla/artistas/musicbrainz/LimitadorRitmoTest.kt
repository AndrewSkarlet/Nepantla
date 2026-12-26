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

    @Test fun `lo que tardo la respuesta cuenta como espera, y una lenta no permite rafagas`() = runBlocking {
        val t = TiempoFalso()
        val l = LimitadorRitmo(1100, t.reloj, t.espera)
        l.conRitmo { t.ms += 900 } // la respuesta tardó 0,9 s
        l.conRitmo { }
        assertEquals(listOf(200L), t.esperas) // el límite es una por segundo, de inicio a inicio
        l.conRitmo { t.ms += 5_000 }
        val horas = ArrayList<Long>()
        repeat(3) { l.conRitmo { horas += t.ms } }
        horas.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= 1100) }
    }

    @Test fun `si piden esperar esperan todos y despues se va mas despacio un rato`() = runBlocking {
        val t = TiempoFalso()
        val l = LimitadorRitmo(1000, t.reloj, t.espera)
        val horas = ArrayList<Long>()
        runCatching { l.conRitmo { horas += t.ms; throw LimiteMB(7_000) } }
        repeat(8) { l.conRitmo { horas += t.ms } }
        assertEquals(listOf(7000L, 1800L, 1600L, 1400L, 1200L, 1000L, 1000L, 1000L), horas.zipWithNext { a, b -> b - a })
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
