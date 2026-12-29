package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Biblioteca según la propuesta (interfaz 0.35.0)
class BibliotecaRedisenoTest {

    @Test
    fun la_cabecera_de_canciones_dice_cuantas_y_en_que_orden() {
        assertEquals("1,284 · A–Z", textoDeCantidad(1284, OrdenBiblioteca()))
        assertEquals("3 · Z–A", textoDeCantidad(3, OrdenBiblioteca(CriterioBiblioteca.TITULO, ascendente = false)))
        assertEquals("3 · Añadidas recientemente", textoDeCantidad(3, OrdenBiblioteca.alElegir(CriterioBiblioteca.AGREGADO)))
    }

    @Test
    fun tocar_el_orden_elegido_lo_invierte_y_otro_empieza_en_su_sentido() {
        val porTitulo = OrdenBiblioteca()
        assertEquals(OrdenBiblioteca(CriterioBiblioteca.TITULO, false), alTocarCriterio(porTitulo, CriterioBiblioteca.TITULO))
        assertEquals(OrdenBiblioteca(CriterioBiblioteca.REPRODUCCIONES, false), alTocarCriterio(porTitulo, CriterioBiblioteca.REPRODUCCIONES))
    }

    @Test
    fun los_textos_concuerdan() {
        assertEquals("1 elegida", textoDeElegidas(1))
        assertEquals("3 elegidas", textoDeElegidas(3))
        assertEquals("2 elegidos", textoDeElegidas(2, masculino = true))
        assertEquals("Agregadas", CriterioBiblioteca.AGREGADO.corto(pluralDe(SeccionBiblioteca.CANCIONES)))
        assertEquals("Más oídos", CriterioBiblioteca.REPRODUCCIONES.corto(pluralDe(SeccionBiblioteca.ALBUMES)))
        assertEquals("0 canciones", textoDeLista(emptyList()))
        assertEquals("1 filtro puesto", textoDePuestos(1))
        for (s in SeccionBiblioteca.entries) assertEquals(pluralDe(s), nombreDe(s, 2))
    }

    @Test
    fun el_mejor_resultado_es_el_que_se_llama_igual() {
        val artistas = listOf("Luna de Barro"); val albumes = listOf("Lunar", "Luna"); val canciones = listOf("Luna", "Siete Lunas")
        // Igual gana a «empieza así», aunque sea un álbum
        mejorResultado("luna", artistas, albumes, canciones).let { assertEquals(ClaseEncontrada.ALBUMES, it!!.clase); assertEquals(1, it.indice) }
        mejorResultado("Luna de", artistas, albumes, canciones).let { assertEquals(ClaseEncontrada.ARTISTAS, it!!.clase) }
        // Sin parecido claro no se inventa uno
        assertNull(mejorResultado("barro", artistas, albumes, canciones))
        assertNull(mejorResultado("  ", artistas, albumes, canciones))
    }

    @Test
    fun el_genero_elegido_nunca_se_esconde() {
        val generos = (1..12).map { "Género $it" to 13 - it }
        assertEquals((1..8).map { "Género $it" }, generosALaVista(generos, emptySet(), false).map { it.first })
        assertEquals("Género 11", generosALaVista(generos, setOf("género 11"), false).last().first)
        assertEquals(generos, generosALaVista(generos, emptySet(), true))
    }
}
