package com.project.nepantla.busqueda

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Calidad de la búsqueda sobre un catálogo realista y con palabras que se parecen entre sí:
// qué resultados son relevantes, cuáles son coincidencias débiles (por errata o por
// compensación) y que lo débil quede siempre por debajo de lo relevante.
class CalidadBusquedaTest {

    private class Pista(val titulo: String, val artista: String, val album: String)

    private val pistas = listOf(
        Pista("Love Story", "Taylor Swift", "Fearless"),                      // 0
        Pista("Move Along", "The All-American Rejects", "Move Along"),        // 1
        Pista("Live and Let Die", "Paul McCartney", "Band on the Run"),       // 2
        Pista("Lose Yourself", "Eminem", "8 Mile"),                           // 3
        Pista("Love of My Life", "Queen", "A Night at the Opera"),            // 4
        Pista("Lover", "Taylor Swift", "Lover"),                              // 5
        Pista("Amor Eterno", "Rocío Dúrcal", "Amor Eterno"),                  // 6
        Pista("Amar y Querer", "José José", "Amar y Querer"),                 // 7
        Pista("Mi Amor", "Los Panchos", "Boleros"),                           // 8
        Pista("Santa Lucía", "Trío Los Panchos", "Boleros"),                  // 9
        Pista("Santo Domingo", "Juan Luis Guerra", "Bachata Rosa"),           // 10
        Pista("TÍMIDA SANTA Y PELIGROSA", "Cachirula", "Desma"),              // 11
        Pista("Bohemian Rhapsody", "Queen", "A Night at the Opera"),          // 12
        Pista("Another One Bites the Dust", "Queen", "The Game"),             // 13
        Pista("Don't Stop Me Now", "Queen", "Jazz"),                          // 14
        Pista("Queen of Hearts", "Juice Newton", "Juice"),                    // 15
        Pista("Blinding Lights", "The Weeknd", "After Hours"),                // 16
        Pista("Save Your Tears", "The Weeknd", "After Hours"),                // 17
        Pista("Starboy", "The Weeknd", "Starboy"),                            // 18
        Pista("La Bamba", "Ritchie Valens", "Ritchie Valens"),                // 19
        Pista("Bamboléo", "Gipsy Kings", "Gipsy Kings"),                      // 20
        Pista("Hotel California", "Eagles", "Hotel California"),              // 21
        Pista("Californication", "Red Hot Chili Peppers", "Californication"), // 22
        Pista("Sweet Child o' Mine", "Guns N' Roses", "Appetite for Destruction"), // 23
        Pista("November Rain", "Guns N' Roses", "Use Your Illusion I"),       // 24
        Pista("Peligro", "Los Fabulosos Cadillacs", "Vasos Vacíos"),          // 25
        Pista("Matador", "Los Fabulosos Cadillacs", "El León"),               // 26
        Pista("Timidez", "Alguien", "Nada"),                                  // 27
        Pista("Rolling in the Deep", "Adele", "21"),                          // 28
        Pista("Someone Like You", "Adele", "21"),                             // 29
        Pista("Mar", "Ejemplo", "Mares"),                                     // 30
        Pista("Mar Adentro", "Ejemplo", "Mares"),                             // 31
        Pista("Sol", "Ejemplo", "Mares"),                                     // 32
        Pista("Sal", "Ejemplo", "Mares")                                      // 33
    )

    private val indice = IndiceBusqueda.construir(pistas.map {
        Documento(listOf(Campo(TipoCampo.TITULO, it.titulo), Campo(TipoCampo.ARTISTA, it.artista), Campo(TipoCampo.ALBUM, it.album)))
    })

    private fun buscar(q: String) = Buscador.buscar(q, listOf(indice), 100)
    private fun ids(q: String) = buscar(q).map { it.documento }

    // Para cada consulta: lo relevante (en cualquier orden) y lo débil que se tolera.
    // Todo lo relevante debe aparecer ANTES que todo lo débil; lo que no está en ninguna
    // de las dos listas no debe aparecer.
    private class Caso(val consulta: String, val relevantes: Set<Int>, val debiles: Set<Int> = emptySet())

    private val casos = listOf(
        Caso("love", setOf(0, 4, 5)),                                 // «lover» es prefijo; live/lose/move/november no
        Caso("love story", setOf(0), setOf(4, 5)),
        Caso("lovr story", setOf(0)),                                 // errata + compensación
        Caso("amor", setOf(6, 8)),                                     // ni «amar» ni «american»
        Caso("santa", setOf(9, 11), setOf(10)),                       // «santo» a una letra
        Caso("timida santa", setOf(11), setOf(9)),                    // «Santa Lucía» solo por compensación
        Caso("queen", setOf(4, 12, 13, 14, 15)),
        Caso("bohemian rapsody", setOf(12)),
        Caso("weeknd", setOf(16, 17, 18)),
        Caso("blinding", setOf(16)),
        Caso("california", setOf(21, 22), emptySet()),
        Caso("guns roses", setOf(23, 24)),
        Caso("lucia", setOf(9)),
        Caso("peligro", setOf(25, 11)),                               // prefijo de «peligrosa»
        Caso("tears", setOf(17)),
        Caso("adele", setOf(28, 29)),
        Caso("mar", setOf(30, 31), setOf(7)),                           // «amar»: «mar» dentro de otra palabra es débil
        Caso("sol", setOf(32))
    )

    @Test
    fun lo_relevante_va_antes_que_lo_debil_y_no_aparece_nada_ajeno() {
        val problemas = ArrayList<String>()
        for (c in casos) {
            val r = ids(c.consulta)
            val relevantes = c.relevantes
            val debiles = c.debiles
            // Se permiten además los que aparecen por el álbum/artista de un relevante (misma canción lógica)
            val ajenos = r.filter { it !in relevantes && it !in debiles && !esDeRelevantePorOtroCampo(c, it) }
            if (ajenos.isNotEmpty()) problemas += "«${c.consulta}»: ajenos ${ajenos.map { pistas[it].titulo }}"
            for (rel in relevantes) if (rel !in r) problemas += "«${c.consulta}»: falta ${pistas[rel].titulo}"
            val ultimaRelevante = relevantes.mapNotNull { r.indexOf(it).takeIf { i -> i >= 0 } }.maxOrNull() ?: -1
            val primeraDebil = debiles.mapNotNull { r.indexOf(it).takeIf { i -> i >= 0 } }.minOrNull() ?: Int.MAX_VALUE
            if (ultimaRelevante > primeraDebil) problemas += "«${c.consulta}»: una coincidencia débil pasa a una relevante: ${r.map { pistas[it].titulo }}"
        }
        assertTrue(problemas.joinToString("\n"), problemas.isEmpty())
    }

    // Canciones que comparten álbum o artista con una relevante y por eso salen legítimamente
    private fun esDeRelevantePorOtroCampo(c: Caso, d: Int): Boolean = when (c.consulta) {
        "mar" -> pistas[d].album == "Mares"
        "love" -> false
        "queen" -> pistas[d].artista == "Queen"
        else -> false
    }

    @Test
    fun erratas_reales_siguen_encontrando_lo_que_buscan() {
        val casosErrata = mapOf(
            "lvoe story" to 0,          // dos letras contiguas cambiadas (4 letras)
            "bohemain" to 12,
            "californa" to 21,
            "timda santa" to 11,
            "blindng" to 16,
            "wekend" to 16,
            "roling deep" to 28,        // doble letra perdida
            "sweat child" to 23
        )
        for ((q, esperado) in casosErrata) {
            val r = ids(q)
            assertTrue("«$q» debía encontrar «${pistas[esperado].titulo}» y devolvió ${r.map { pistas[it].titulo }}", esperado in r)
        }
    }

    @Test
    fun consultas_sin_sentido_no_devuelven_nada() {
        for (q in listOf("zzzz", "qwerty", "xkcd", "ñññ", "qqqq wwww", "asdfgh jklñ", "00000")) {
            assertTrue("«$q» devolvió ${ids(q).map { pistas[it].titulo }}", ids(q).isEmpty())
        }
    }

    @Test
    fun palabras_de_tres_letras_o_menos_no_se_difuminan() {
        // «sol» no debe traer «sal» ni «mar»
        assertEquals(listOf(32), ids("sol"))
        assertEquals(listOf(33), ids("sal"))
    }

    @Test
    fun una_palabra_ajena_no_trae_todo_el_catalogo() {
        // La palabra suelta que sí existe trae lo suyo; una consulta de dos palabras con una ajena
        // devuelve solo lo que contiene la buena, nunca otras cosas
        val r = ids("queen zzzzz")
        assertTrue(r.isNotEmpty())
        assertTrue(r.all { pistas[it].artista == "Queen" || pistas[it].titulo.contains("Queen") || pistas[it].artista.isNotEmpty() && "queen" in (pistas[it].titulo + " " + pistas[it].album).lowercase() })
    }

    @Test
    fun cada_coincidencia_compensada_queda_por_debajo_de_toda_coincidencia_completa() {
        // «timida santa»: la canción completa y «Santa Lucía» (solo una palabra)
        val r = buscar("timida santa")
        val completa = r.first { it.documento == 11 }.relevancia
        val debil = r.first { it.documento == 9 }.relevancia
        assertTrue("completa=$completa débil=$debil", completa - debil >= 0.3)
        // Aunque la débil sea por TÍTULO y la completa solo por álbum y artista
        val indice2 = IndiceBusqueda.construir(
            listOf(
                Documento(listOf(Campo(TipoCampo.TITULO, "Otra"), Campo(TipoCampo.ARTISTA, "Santa"), Campo(TipoCampo.ALBUM, "Timida"))),   // completa pero de campos bajos
                Documento(listOf(Campo(TipoCampo.TITULO, "Santa Lucia")))                                                           // solo una palabra, en el título
            )
        )
        val r2 = Buscador.buscar("timida santa", listOf(indice2))
        assertEquals(listOf(0, 1), r2.map { it.documento })
    }

    @Test
    fun completa_en_campos_secundarios_gana_a_debil_en_el_titulo() {
        val indice3 = IndiceBusqueda.construir(
            listOf(
                Documento(listOf(Campo(TipoCampo.TITULO, "Otra"), Campo(TipoCampo.SECUNDARIO, "timida santa"))),  // cubre las dos palabras, peso mínimo
                Documento(listOf(Campo(TipoCampo.TITULO, "Santa Lucia")))                                         // una sola, en el título
            )
        )
        assertEquals(listOf(0, 1), Buscador.buscar("timida santa", listOf(indice3)).map { it.documento })
    }
}
