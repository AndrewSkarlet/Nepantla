package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

// Con hilos de verdad. Los plazos largos solo se agotan si algo falla
class TurnoDeAnalisisTest {
    private val turno = TurnoDeAnalisis(reintentoMs = 10)
    private fun CountDownLatch.esperar() = assertTrue("No llegó a tiempo", await(10, TimeUnit.SECONDS))
    private fun Thread.terminar() { join(10_000); assertFalse("Sigue esperando", isAlive) }

    @Test fun `la que suena entra sin que la biblioteca acabe la suya, y la suya se repite`() {
        val empezo = CountDownLatch(1)
        val medida = AtomicBoolean(false)
        val vueltas = AtomicInteger()
        val biblioteca = thread {
            do {
                val cancelada = CountDownLatch(1)
                val aMedias = turno.tomarCediendo(1, cancelada::countDown) {
                    empezo.countDown()
                    // Una canción larguísima: solo acaba si la cancelan, o si la que suena ya pasó
                    if (medida.get()) false else cancelada.await(20, TimeUnit.SECONDS)
                }
                vueltas.incrementAndGet()
            } while (aMedias)
        }
        empezo.esperar()
        val suena = thread { turno.tomarParaLaQueSuena(2, { true }) { medida.set(true) } }
        suena.terminar()
        biblioteca.terminar()
        assertTrue(medida.get())
        assertTrue(vueltas.get() >= 2)
    }

    @Test fun `si la cancelan antes de que empiece, se le repite`() {
        val conTurno = CountDownLatch(1)
        val perdidas = CountDownLatch(1)
        val registrada = AtomicBoolean(false)
        val cancelada = CountDownLatch(1)
        // Como Core: cancelar no hace nada con un análisis que todavía no se registró
        val soltar = { if (registrada.get()) cancelada.countDown() else perdidas.countDown() }
        val biblioteca = thread {
            turno.tomarCediendo(1, soltar) {
                conTurno.countDown()
                perdidas.await(10, TimeUnit.SECONDS)
                registrada.set(true)
                cancelada.await(20, TimeUnit.SECONDS)
            }
        }
        conTurno.esperar()
        thread { turno.tomarParaLaQueSuena(2, { true }) {} }.terminar()
        biblioteca.terminar()
        assertEquals(0, cancelada.count)
    }

    // Devuelve cuántas veces se le pidió soltar a la canción 1 mientras la otra esperaba
    private fun pedidasMientrasEspera(id: Long, sigueSonando: Boolean, cede: Boolean = true): Int {
        val conTurno = CountDownLatch(1)
        val acabar = CountDownLatch(1)
        val pedidas = AtomicInteger()
        val tarea = { conTurno.countDown(); acabar.await(10, TimeUnit.SECONDS) }
        val biblioteca = thread { if (cede) turno.tomarCediendo(1, { pedidas.incrementAndGet() }, tarea) else turno.tomar(tarea) }
        conTurno.esperar()
        val vueltas = CountDownLatch(3)
        val entro = AtomicBoolean(false)
        val otra = thread { turno.tomarParaLaQueSuena(id, { vueltas.countDown(); sigueSonando }) { entro.set(true) } }
        vueltas.esperar()
        assertFalse("Entró con el turno ocupado", entro.get())
        acabar.countDown()
        otra.terminar(); biblioteca.terminar()
        assertTrue(entro.get())
        return pedidas.get()
    }

    @Test fun `solo se cancela por la que suena, y no si ya van con ella`() {
        assertTrue(pedidasMientrasEspera(id = 2, sigueSonando = true) >= 1)
        assertEquals("Ya suena otra, o es del resto del álbum", 0, pedidasMientrasEspera(id = 2, sigueSonando = false))
        assertEquals("La biblioteca ya mide esa misma", 0, pedidasMientrasEspera(id = 1, sigueSonando = true))
        assertEquals("Lo que pidió la persona no se cancela", 0, pedidasMientrasEspera(id = 2, sigueSonando = true, cede = false))
    }

    @Test fun `un error suelta el turno`() {
        runCatching { turno.tomarCediendo(1, {}) { error("a propósito") } }
        runCatching { turno.tomarParaLaQueSuena(2, { true }) { error("a propósito") } }
        thread { turno.tomar {} }.terminar()
    }
}
