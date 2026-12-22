package com.project.nepantla

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

// Bloque 0.11.0 A1: los sondeos de pantalla (volumen, diagnóstico, reloj de grabación)
// solo corren con la app a la vista.
class SondeoVisibleTest {
    private class Duenio : LifecycleOwner {
        val registro = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registro
    }

    @Test
    fun consulta_al_estar_visible_se_detiene_en_segundo_plano_y_vuelve_al_regresar() = runBlocking {
        val duenio = Duenio().apply { registro.currentState = Lifecycle.State.RESUMED }
        val consultas = AtomicInteger(0)
        val trabajo = launch { sondearMientrasVisible(duenio.lifecycle, 20) { consultas.incrementAndGet() } }

        delay(110)
        val visibles = consultas.get()
        assertTrue("debe consultar al instante y luego cada 20 ms: $visibles", visibles in 3..10)

        // La app pasa a segundo plano (onStop): STARTED → CREATED
        duenio.registro.currentState = Lifecycle.State.CREATED
        delay(30) // margen para que se cancele el bucle
        val alSalir = consultas.get()
        delay(200)
        assertEquals("sin consultas en segundo plano", alSalir, consultas.get())

        // Vuelve a la vista: consulta inmediata y sigue
        duenio.registro.currentState = Lifecycle.State.STARTED
        delay(10)
        assertTrue("consulta inmediata al volver", consultas.get() > alSalir)
        delay(60)
        assertTrue(consultas.get() >= alSalir + 3)

        trabajo.cancel()
        val alCerrar = consultas.get()
        delay(100)
        assertEquals("al cerrar la pantalla se detiene", alCerrar, consultas.get())
    }

    @Test
    fun sin_llegar_a_visible_no_consulta_nunca() = runBlocking {
        val duenio = Duenio().apply { registro.currentState = Lifecycle.State.CREATED }
        val consultas = AtomicInteger(0)
        val trabajo = launch { sondearMientrasVisible(duenio.lifecycle, 10) { consultas.incrementAndGet() } }
        delay(100)
        assertEquals(0, consultas.get())
        // Destruida: tampoco
        duenio.registro.currentState = Lifecycle.State.DESTROYED
        delay(50)
        assertEquals(0, consultas.get())
        trabajo.cancel()
    }

    // 0.24.0: la hoja de velocidad y tono le pide al motor un búfer corto; en segundo plano lo seguía
    // renovando
    @Test
    fun avisa_al_dejar_de_verse_y_al_cerrar() = runBlocking {
        val duenio = Duenio().apply { registro.currentState = Lifecycle.State.RESUMED }
        val avisos = mutableListOf<Boolean>()
        val trabajo = launch { sondearMientrasVisible(duenio.lifecycle, 10_000, { avisos += false }) { avisos += true } }
        delay(30)
        assertEquals(listOf(true), avisos)
        duenio.registro.currentState = Lifecycle.State.CREATED
        delay(30)
        assertEquals("a segundo plano", listOf(true, false), avisos)
        duenio.registro.currentState = Lifecycle.State.RESUMED
        delay(30)
        assertEquals("de vuelta", listOf(true, false, true), avisos)
        trabajo.cancel()
        trabajo.join()
        assertEquals("al cerrar la hoja", listOf(true, false, true, false), avisos)
        // Cerrada en segundo plano: ya se había avisado
        duenio.registro.currentState = Lifecycle.State.CREATED
        val otro = launch { sondearMientrasVisible(duenio.lifecycle, 10_000, { avisos += false }) { avisos += true } }
        delay(30)
        otro.cancel()
        otro.join()
        assertEquals(4, avisos.size)
    }
}
