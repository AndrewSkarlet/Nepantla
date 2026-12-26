package com.project.nepantla.artistas.musicbrainz

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class ColaEnriquecimientoTest {
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun cerrar() { alcance.cancel() }

    private val tiempo = TiempoFalso()
    private val almacen = AlmacenMusicBrainz(PersistenciaEnMemoria())

    private fun trabajos(vararg claves: String) = claves.map { TrabajoMB(it, listOf("Álbum de $it")) }

    private fun cola(
        cliente: ClienteFalso,
        red: () -> Boolean = { true },
        esperarRed: suspend (Long) -> Unit = { delay(2) }
    ): ColaEnriquecimiento {
        val limitado = ClienteLimitado(cliente, LimitadorRitmo(1100, tiempo.reloj, tiempo.espera))
        return ColaEnriquecimiento(ResolutorMusicBrainz(limitado), almacen, red, ahora = tiempo.reloj, esperar = esperarRed, esperaRedMs = 1)
    }

    private fun esperarFin(c: ColaEnriquecimiento) = runBlocking {
        withTimeout(10_000) { while (c.estado.value.fase != FaseCola.TERMINADA) delay(5) }
    }

    private val unico = ClienteFalso(artistas = { n -> listOf(candidato("id-$n", n.replaceFirstChar { it.uppercase() })) }, reloj = tiempo.reloj)

    @Test fun `identifica a todos y guarda sus mbid`() {
        val c = cola(unico)
        c.iniciar(alcance, trabajos("alfa", "beta", "gamma"))
        esperarFin(c)
        assertEquals(listOf("id-alfa", "id-beta", "id-gamma"), listOf("alfa", "beta", "gamma").map { almacen[it]!!.mbid })
        assertEquals(3, c.estado.value.hechosEstaVez)
    }

    @Test fun `no repite consultas ya resueltas`() {
        val c = cola(unico)
        c.iniciar(alcance, trabajos("alfa", "beta"))
        esperarFin(c)
        val antes = unico.total.get()
        val c2 = cola(unico)
        c2.iniciar(alcance, trabajos("alfa", "beta", "gamma"))
        esperarFin(c2)
        assertEquals(antes + 1, unico.total.get()) // solo gamma
    }

    @Test fun `no repite sin coincidencia hasta que venza su plazo`() {
        val vacio = ClienteFalso(reloj = tiempo.reloj)
        val c = cola(vacio)
        c.iniciar(alcance, trabajos("nadie"))
        esperarFin(c)
        assertEquals(EstadoMB.SIN_COINCIDENCIA, almacen["nadie"]!!.estado)
        val c2 = cola(vacio)
        c2.iniciar(alcance, trabajos("nadie"))
        assertEquals(FaseCola.TERMINADA, c2.estado.value.fase)
        assertEquals(1, vacio.total.get())
        tiempo.ms += ResolutorMusicBrainz.TREINTA_DIAS_MS + 1
        val c3 = cola(vacio)
        c3.iniciar(alcance, trabajos("nadie"))
        esperarFin(c3)
        assertEquals(2, vacio.total.get())
    }

    @Test fun `sin red permitida no se envia ninguna solicitud y se espera`() {
        val red = AtomicBoolean(false)
        val c = cola(unico, red = { red.get() })
        c.iniciar(alcance, trabajos("alfa"))
        runBlocking { withTimeout(5000) { while (c.estado.value.fase != FaseCola.ESPERANDO_RED) delay(5) } }
        assertEquals(0, unico.total.get())
        assertEquals(null, almacen["alfa"])
        red.set(true)
        esperarFin(c)
        assertEquals(1, unico.total.get())
        assertEquals(EstadoMB.RESUELTO, almacen["alfa"]!!.estado)
    }

    @Test fun `perder la conexion a mitad no pierde al artista ni guarda error`() {
        val falla = AtomicBoolean(true)
        val cliente = ClienteFalso(artistas = { n -> if (falla.get()) throw SinConexionMB() else listOf(candidato("id-$n", n.replaceFirstChar { it.uppercase() })) }, reloj = tiempo.reloj)
        val c = cola(cliente)
        c.iniciar(alcance, trabajos("alfa"))
        runBlocking { withTimeout(5000) { while (cliente.total.get() < 2) delay(5) } }
        assertEquals(null, almacen["alfa"])
        falla.set(false)
        esperarFin(c)
        assertEquals(EstadoMB.RESUELTO, almacen["alfa"]!!.estado)
    }

    @Test fun `con red pero sin respuesta del servicio no dice esperando red y lleva el motivo`() {
        val falla = AtomicBoolean(true)
        val cliente = ClienteFalso(artistas = { n -> if (falla.get()) throw SinConexionMB("certificado") else listOf(candidato("id-$n", n.replaceFirstChar { it.uppercase() })) }, reloj = tiempo.reloj)
        val c = cola(cliente)
        c.iniciar(alcance, trabajos("alfa"))
        runBlocking { withTimeout(5000) { while (c.estado.value.fase != FaseCola.SIN_RESPUESTA) delay(5) } }
        assertEquals("certificado", c.estado.value.motivo)
        assertEquals(null, almacen["alfa"])
        falla.set(false)
        esperarFin(c)
        assertEquals(EstadoMB.RESUELTO, almacen["alfa"]!!.estado)
    }

    @Test fun `si el servicio pide esperar se espera lo pedido y se reintenta`() {
        val esperas = ArrayList<Long>()
        var primera = true
        val cliente = ClienteFalso(artistas = { n ->
            if (primera) { primera = false; throw LimiteMB(7_000) } else listOf(candidato("id-$n", n.replaceFirstChar { it.uppercase() }))
        }, reloj = tiempo.reloj)
        val fases = ArrayList<FaseCola>()
        lateinit var c: ColaEnriquecimiento
        c = cola(cliente, esperarRed = { esperas += it; fases += c.estado.value.fase })
        c.iniciar(alcance, trabajos("alfa"))
        esperarFin(c)
        assertEquals(listOf(7_000L), esperas)
        assertEquals("el Wi-Fi no tiene la culpa", listOf(FaseCola.OCUPADO), fases)
        assertEquals(EstadoMB.RESUELTO, almacen["alfa"]!!.estado)
    }

    @Test fun `un error del servidor se guarda con espera creciente y la cola sigue`() {
        val cliente = ClienteFalso(artistas = { n ->
            if (n == "mal") throw ErrorServidorMB(500) else listOf(candidato("id-$n", n.replaceFirstChar { it.uppercase() }))
        }, reloj = tiempo.reloj)
        val c = cola(cliente)
        c.iniciar(alcance, trabajos("mal", "bien"))
        esperarFin(c)
        val e = almacen["mal"]!!
        assertEquals(EstadoMB.ERROR, e.estado)
        assertTrue(e.proximoIntentoMs > tiempo.ms)
        assertEquals(EstadoMB.RESUELTO, almacen["bien"]!!.estado)
        assertEquals(60L * 60 * 1000, ColaEnriquecimiento.esperaTrasError(1))
        assertTrue(ColaEnriquecimiento.esperaTrasError(3) > ColaEnriquecimiento.esperaTrasError(2))
    }

    @Test fun `un artista ambiguo se registra como ambiguo y nada se fusiona`() {
        val cliente = ClienteFalso(artistas = { listOf(candidato("m1", "Queen"), candidato("m2", "Queen")) }, reloj = tiempo.reloj)
        val c = cola(cliente)
        c.iniciar(alcance, listOf(TrabajoMB("queen", emptyList())))
        esperarFin(c)
        assertEquals(EstadoMB.AMBIGUO, almacen["queen"]!!.estado)
        assertEquals(null, almacen["queen"]!!.mbid)
    }

    @Test fun `pausar detiene las solicitudes nuevas y reanudar sigue sin saltarse a nadie`() {
        val compuerta = CompletableDeferred<Unit>()
        val cliente = ClienteFalso(artistas = { n -> listOf(candidato("id-$n", n.replaceFirstChar { it.uppercase() })) }, reloj = tiempo.reloj)
        cliente.antes = { if (cliente.total.get() == 0) compuerta.await() }
        val c = cola(cliente)
        c.iniciar(alcance, trabajos("a1", "b2", "c3"))
        runBlocking { withTimeout(5000) { while (c.estado.value.actual != "a1") delay(5) } }
        c.pausar()
        compuerta.complete(Unit)                       // termina la solicitud en vuelo
        runBlocking { withTimeout(5000) { while (c.estado.value.fase != FaseCola.PAUSADA || almacen["a1"] == null) delay(5) } }
        runBlocking { delay(150) }
        assertEquals(1, cliente.total.get())           // nada nuevo mientras está en pausa
        assertEquals(FaseCola.PAUSADA, c.estado.value.fase)
        c.reanudar()
        esperarFin(c)
        assertEquals(listOf("artista:a1", "artista:b2", "artista:c3"), cliente.solicitudes)
    }

    @Test fun `el ritmo se respeta aunque se pause, se reanude y se pierda la red`() {
        val falla = AtomicBoolean(true)
        val cliente = ClienteFalso(artistas = { n ->
            if (falla.get() && n == "b2") throw SinConexionMB()
            listOf(candidato("id-$n", n.replaceFirstChar { it.uppercase() }))
        }, reloj = tiempo.reloj)
        val c = cola(cliente)
        c.iniciar(alcance, trabajos("a1", "b2", "c3"))
        runBlocking { withTimeout(5000) { while (cliente.total.get() < 3) delay(5) } } // a1, b2 (falla), b2 (falla)…
        c.pausar(); runBlocking { delay(30) }; falla.set(false); c.reanudar()
        esperarFin(c)
        assertTrue(cliente.horas.size >= 4)
        cliente.horas.zipWithNext().forEach { (a, b) -> assertTrue("solicitudes a ${b - a} ms", b - a >= 1100) }
    }

    @Test fun `detener cancela y deja el estado inactivo`() {
        val c = cola(unico, red = { false })
        c.iniciar(alcance, trabajos("alfa"))
        runBlocking { withTimeout(5000) { while (c.estado.value.fase != FaseCola.ESPERANDO_RED) delay(5) } }
        c.detener()
        assertEquals(FaseCola.INACTIVA, c.estado.value.fase)
        assertFalse(unico.total.get() > 0)
    }

    @Test fun `iniciar dos veces no lanza dos procesos`() {
        val c = cola(unico)
        c.iniciar(alcance, trabajos("alfa", "beta"))
        c.iniciar(alcance, trabajos("alfa", "beta"))
        esperarFin(c)
        assertEquals(2, unico.total.get())
    }
}
