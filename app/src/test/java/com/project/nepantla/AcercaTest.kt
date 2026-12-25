package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Interfaz 1.2.0 #17: Acerca de
class AcercaTest {
    @Test
    fun laVersionDeSymphoniaEsLaDelMotor() {
        val cargo = File("../motor/Cargo.toml").readText()
        assertTrue(Regex("""symphonia = \{ version = "${Regex.escape(VERSION_SYMPHONIA)}"""").containsMatchIn(cargo))
        // El repositorio oficial en ese commit, o la publicada sin nada más. Nunca un fork
        val fijados = cargo.substringAfter("[patch.crates-io]", "").substringBefore("\n[").lines().filter { it.startsWith("symphonia") }
        val esperados = COMMIT_SYMPHONIA?.let { commit ->
            listOf("symphonia", "symphonia-core").map { Regex("$it = \\{ git = \"https://github.com/pdeljanov/Symphonia\", rev = \"$commit[0-9a-f]{33}\" \\}") }
        }.orEmpty()
        assertEquals(esperados.size, fijados.size)
        assertTrue(esperados.zip(fijados).all { (forma, linea) -> forma.matches(linea) })
    }

    @Test
    fun losCreditosIncluyenLoQuePideCadaLicencia() {
        val todos = (CREDITOS_INTERFAZ + CREDITOS_MOTOR).associate { it.nombre to it.licencia }
        assertEquals("MIT", todos["Signalsmith Stretch"])
        assertEquals("LGPL 2.1", todos["libsoxr"])
        assertEquals("MPL 2.0", todos["Symphonia"])
        assertEquals(CREDITOS_INTERFAZ.size + CREDITOS_MOTOR.size, todos.size) // sin repetidos
    }

    @Test
    fun losDatosDelEquipoNoLlevanNadaPersonal() {
        assertEquals("Nepantla 1.2.0 · Motor 0.28.0 · Interfaz 1.2.0 · LG G8 · Android 14", datosDelEquipo("1.2.0", "0.28.0", "1.2.0", "LG G8", "14"))
        assertTrue("no disponible" in datosDelEquipo("1", null, "1", "x", "14"))
    }
}
