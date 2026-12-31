package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// La última llave de FilaAjuste dibuja lo de la derecha: no es el toque. Con una acción ahí, la acción corre sola al pintarse la fila, y
// compila igual. Así, con un tema que quitaba pestañas, Ajustes saltaba a otra pantalla y no se podía volver a abrir (0.36.0 y 0.36.1)
class FilasAjustesTest {
    private val dibuja = Regex("""^(?:[A-Z]\w*\s*[({]|if\b|when\b|val\b|\w+\?\.let\b)""")

    private fun accionesAlPintar(codigo: String): List<String> = Regex("""\bFilaAjuste\(""").findAll(codigo).mapNotNull { m ->
        var i = m.range.last + 1
        var abiertos = 1
        while (abiertos > 0 && i < codigo.length) { if (codigo[i] == '(') abiertos++ else if (codigo[i] == ')') abiertos--; i++ }
        val resto = codigo.substring(i)
        if (!Regex("""^[ \t]*\{""").containsMatchIn(resto)) null
        else resto.substringAfter('{').lines().map { it.trim() }.first { it.isNotEmpty() && !it.startsWith("//") }.takeIf { !dibuja.containsMatchIn(it) }
    }.toList()

    @Test
    fun ninguna_fila_hace_algo_al_pintarse() {
        val malas = File("src/main/java/com/project/nepantla").walkTopDown().filter { it.extension == "kt" && it.name != "FilasAjustes.kt" }
            .flatMap { a -> accionesAlPintar(a.readText()).map { "${a.name}: $it" } }.toList()
        assertTrue("$malas", malas.isEmpty())
    }

    @Test
    fun reconoce_la_que_fallaba() {
        assertEquals(1, accionesAlPintar("""FilaAjuste(p.titulo, "Abrir", icono = iconoDePestana(p)) { EstadoUI.pestanaPedida = p }""").size)
        assertEquals(0, accionesAlPintar("""FilaAjuste(p.titulo, onClick = { EstadoUI.pestanaPedida = p }) { ValorYFlecha("Abrir") }""").size)
    }
}
