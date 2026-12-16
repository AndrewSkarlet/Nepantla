package com.project.nepantla.busqueda

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NormalizacionYDifusoTest {

    @Test
    fun quita_acentos_y_distingue_nada_de_mayusculas() {
        assertEquals("timida santa y peligrosa", Normalizacion.normalizar("TÍMIDA SANTA Y PELIGROSA"))
        assertEquals("cancion de ninos", Normalizacion.normalizar("Canción de Niños"))
        assertEquals("zoe bjork", Normalizacion.normalizar("Zoë Björk"))
        assertEquals("cafe", Normalizacion.normalizar("Café"))
        // Letras que NFD no descompone
        assertEquals("strasse lodz", Normalizacion.normalizar("Straße Łódź"))
        assertEquals("o", Normalizacion.normalizar("Ø"))
    }

    @Test
    fun la_puntuacion_separa_palabras_pero_el_apostrofo_no() {
        assertEquals("a b c", Normalizacion.normalizar("  A -- b,,,c  "))
        assertEquals("dont stop", Normalizacion.normalizar("Don't Stop"))
        assertEquals("dont stop", Normalizacion.normalizar("Don’t   Stop"))
        assertEquals("rock roll", Normalizacion.normalizar("Rock & Roll"))
        assertEquals("feat jenny", Normalizacion.normalizar("(feat. Jenny)"))
        assertEquals("", Normalizacion.normalizar("   ...  "))
        assertEquals("", Normalizacion.normalizar(""))
    }

    @Test
    fun conserva_numeros_y_otros_alfabetos() {
        assertEquals("21 savage 2019", Normalizacion.normalizar("21 Savage — 2019"))
        assertEquals("夜に駆ける", Normalizacion.normalizar("夜に駆ける"))
        assertEquals("привет мир", Normalizacion.normalizar("Привет, МИР"))
    }

    @Test
    fun es_idempotente() {
        val textos = listOf("TÍMIDA, Santa & Peligrosa", "Don't Stop Me Now", "Ñandú", "ß")
        for (t in textos) {
            val una = Normalizacion.normalizar(t)
            assertEquals(una, Normalizacion.normalizar(una))
        }
    }

    @Test
    fun palabras_de_un_texto_normalizado() {
        assertEquals(listOf("a", "b"), Normalizacion.palabras("a b"))
        assertTrue(Normalizacion.palabras("").isEmpty())
    }

    // ----- Distancia -----

    private val d = Distancia()

    @Test
    fun distancia_con_inserciones_borrados_sustituciones_y_transposiciones() {
        assertEquals(0, d.acotada("santa", "santa", 2))
        assertEquals(1, d.acotada("timda", "timida", 2))      // falta una letra
        assertEquals(1, d.acotada("timidaa", "timida", 2))    // sobra una
        assertEquals(1, d.acotada("santo", "santa", 2))       // letra distinta
        assertEquals(1, d.acotada("pelgirosa", "peligrosa", 2)) // dos letras intercambiadas
        assertEquals(2, d.acotada("pelgrsa", "peligrosa", 3))
    }

    @Test
    fun distancia_acotada_corta_y_devuelve_max_mas_uno() {
        assertEquals(2, d.acotada("abcdef", "uvwxyz", 1))
        assertEquals(2, d.acotada("a", "abcd", 1))       // el largo ya lo descarta
        assertEquals(1, d.acotada("", "a", 1))
        assertEquals(2, d.acotada("", "abc", 1))
    }

    @Test
    fun la_misma_instancia_sirve_para_muchos_pares_y_largos() {
        assertEquals(1, d.acotada("a".repeat(60), "a".repeat(59), 2))
        assertEquals(1, d.acotada("timda", "timida", 2))
        assertEquals(0, d.acotada("x", "x", 1))
    }

    // ----- Parecido entre palabras -----

    private fun p(q: String, t: String) = CoincidenciaPalabra.puntuar(q, t, d)

    @Test
    fun escala_de_parecido() {
        assertEquals(1f, p("santa", "santa"), 0f)
        assertTrue(p("sant", "santa") in 0.85f..0.93f)              // comienzo
        assertEquals(0.60f, p("s", "santa"), 0f)                    // una letra
        assertTrue(p("ida", "timida") in 0.55f..0.66f)              // dentro
        assertEquals(0.75f, p("timda", "timida"), 0f)               // una errata
        assertEquals(0.62f, p("peligrosaxx", "peligrosa"), 0f)        // dos erratas en palabra larga
        assertEquals(0.75f, p("pelgrosa", "peligrosa"), 0f)
        assertTrue(p("timdi", "timida") >= 0.6f)                    // errata mientras se escribe
        assertEquals(0f, p("zzzz", "santa"), 0f)
    }

    @Test
    fun palabras_cortas_y_numeros_no_se_difuminan() {
        assertEquals(0f, p("sol", "sal"), 0f)
        assertEquals(0f, p("2019", "2018"), 0f)
        assertEquals(0, CoincidenciaPalabra.tolerancia("amor"))
        assertEquals(1, CoincidenciaPalabra.tolerancia("santa"))
        assertEquals(2, CoincidenciaPalabra.tolerancia("peligrosa"))
        assertEquals(0, CoincidenciaPalabra.tolerancia("sol"))
    }

    @Test
    fun cuatro_letras_solo_toleran_dos_contiguas_cambiadas() {
        assertEquals(0f, p("love", "live"), 0f)
        assertEquals(0f, p("love", "move"), 0f)
        assertEquals(0f, p("amor", "amar"), 0f)
        assertEquals(0.75f, p("amro", "amor"), 0f)
        assertEquals(0.75f, p("lvoe", "love"), 0f)
        assertEquals(0f, p("abcd", "abdd"), 0f)
        assertEquals(0f, p("amor", "amor".reversed()), 0f)
    }

    @Test
    fun la_errata_mientras_se_escribe_pide_cinco_letras_y_la_misma_inicial() {
        assertEquals(0f, p("love", "november"), 0f)    // antes «nove»~«love» sacaba «November Rain» con «love»
        assertEquals(0f, p("amor", "american"), 0f)    // antes «amer»~«amor» sacaba «American» con «amor»
        assertEquals(0f, p("lovem", "november"), 0f)   // distinta inicial, aunque sean 5 letras
        assertEquals(0.66f, p("timdi", "timida"), 0f)
    }
}
