package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ConsolaDjTest {
    private fun motor(archivo: String) = File("../motor/src/consola/$archivo").readText()

    // La pantalla manda números y nombres: si el motor cambia los suyos, un botón sonaría a otra cosa o a nada
    @Test
    fun losSonidosYLasOrdenesSonLosDelMotor() {
        val nombres = motor("sonidos.rs").substringAfter("NOMBRES: [&str; 8] = [").substringBefore("]").split(",").map { it.trim().trim('"') }
        assertEquals(SONIDOS_CONSOLA, nombres)
        val mod = motor("mod.rs")
        val otras = listOf("sonar", "saltar", "tocar", "girar", "eco_tiempo", "cruce", "cruce_corte", "general", "sonido", "parar_todo")
        (PerillaPlato.entries.map { it.orden } + otras).forEach { assertTrue(it, "\"$it\"" in mod) }
        assertTrue("VELOCIDAD_MIN: f64 = ${VELOCIDAD_CONSOLA.start};" in mod && "VELOCIDAD_MAX: f64 = ${VELOCIDAD_CONSOLA.endInclusive};" in mod)
    }

    @Test
    fun cadaFuncionDelMotorExiste() {
        val jni = motor("jni.rs")
        listOf("Abrir", "Cerrar", "Cargar", "Mandar", "Estado", "Igualar").forEach { assertTrue(it, "Java_com_project_nepantla_MotorConsola_native$it(" in jni) }
    }

    @Test
    fun elDedoGiraElDisco() {
        // Un cuarto de vuelta en el sentido del reloj (en la pantalla, y crece hacia abajo): la canción avanza
        assertEquals(0.45, segundosDelGiro(100f, 0f, 0f, 100f, 100f), 1e-6)
        assertEquals(-0.45, segundosDelGiro(0f, 100f, 100f, 0f, 100f), 1e-6)
        // Al cruzar el lado izquierdo el ángulo salta de 180 a −180: no es una vuelta entera
        assertTrue(segundosDelGiro(-100f, 1f, -100f, -1f, 100f) in 0.0..0.02)
        // En el centro no gira
        assertEquals(0.0, segundosDelGiro(3f, 0f, -3f, 0f, 100f), 0.0)
    }

    @Test
    fun elEcoVaConElRitmo() {
        assertEquals(0.375, segundosDelEco(120.0), 1e-9)
        assertEquals(0.375, segundosDelEco(null), 1e-9)
        assertEquals(0.375, segundosDelEco(0.0), 1e-9)
        assertEquals(0.5, segundosDelEco(90.0), 1e-9)
    }

    @Test
    fun loQueDiceLaPantalla() {
        assertEquals("+3.0 %", textoPerilla(PerillaPlato.VELOCIDAD, 1.03f))
        assertEquals("apagado", textoPerilla(PerillaPlato.FILTRO, 0f))
        assertEquals("100 %", textoPerilla(PerillaPlato.GRAVES, 1f))
        assertEquals("Búfer 4.0 ms · CPU 12 % · cortes 1", textoDeSalida(JSONObject("""{"abierta":true,"rafaga":96,"bufer":192,"cortes":1}"""), 48_000, 0.12))
        assertTrue("reintentando" in textoDeSalida(JSONObject("""{"abierta":false}"""), 48_000, 0.0))
    }
}
