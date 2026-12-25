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
        fun nombres(archivo: String, lista: String) =
            Regex("\"([^\"]+)\"").findAll(motor(archivo).substringAfter("pub const $lista: [&str;").substringAfter("[").substringBefore("]")).map { it.groupValues[1] }.toList()
        assertEquals(SONIDOS_CONSOLA, nombres("sonidos.rs", "NOMBRES"))
        assertEquals(RITMOS_CONSOLA, nombres("ritmo.rs", "RITMOS"))
        val mod = motor("mod.rs")
        val otras = listOf("sonar", "saltar", "tocar", "girar", "eco_tiempo", "cruce", "cruce_corte", "general", "sonido", "parar_todo", "bucle", "sonidos_nivel", "alinear", "rejilla_mover", "rejilla_golpes", "rejilla_aqui", "rejilla_cada")
        (PerillaPlato.entries.map { it.orden } + otras).forEach { assertTrue(it, "\"$it\"" in mod) }
        assertTrue("VELOCIDAD_MIN: f64 = ${VELOCIDAD_CONSOLA.start};" in mod && "VELOCIDAD_MAX: f64 = ${VELOCIDAD_CONSOLA.endInclusive};" in mod)
    }

    @Test
    fun cadaFuncionDelMotorExiste() {
        val jni = motor("jni.rs")
        listOf("Abrir", "Cerrar", "Cargar", "Mandar", "Estado", "Igualar", "Golpes").forEach { assertTrue(it, "Java_com_project_nepantla_MotorConsola_native$it(" in jni) }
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
    fun elTiempoYLosGolpes() {
        assertEquals("0:00.0", textoReloj(-1.0))
        assertEquals("1:05.3", textoReloj(65.3))
        assertEquals("12:00.0", textoReloj(720.0))
        val r = RejillaPlato(0.5, 0.5, 1.0)
        assertEquals(120.0, r.bpm, 1e-9)
        assertEquals(null, r.cuenta(0.2))
        assertEquals("1.1", r.cuenta(0.5))
        assertEquals("1.4", r.cuenta(2.0))
        assertEquals("2.1", r.cuenta(2.5))
        assertEquals(3.0, r.segundo(5), 1e-9)
    }

    @Test
    fun laRejillaQueNoSeSabeEsNull() {
        assertEquals(null, rejillaDe(null))
        assertEquals(null, rejillaDe(JSONObject("""{"rejilla":null}""")))
        assertEquals(RejillaPlato(0.2, 0.5, 0.9), rejillaDe(JSONObject("""{"rejilla":{"primero":0.2,"cada":0.5,"confianza":0.9}}""")))
    }

    // Un cuadro dibuja lo que cabe, y nunca se sale de la canción
    @Test
    fun soloSeDibujanLosPuntosQueSeVen() {
        assertEquals(1050..1950, puntosALaVista(posicion = 10.0, porLado = 3.0, porSegundo = 150.0, total = 45_000))
        assertEquals(0..450, puntosALaVista(0.0, 3.0, 150.0, 45_000))
        assertTrue(puntosALaVista(0.0, 3.0, 150.0, 0).isEmpty())
        assertEquals(44_550..44_999, puntosALaVista(300.0, 3.0, 150.0, 45_000))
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
