package com.project.nepantla.busqueda

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuscadorTest {

    private fun doc(titulo: String, artista: String = "", album: String = "", vararg secundarios: String) =
        Documento(
            listOfNotNull(
                Campo(TipoCampo.TITULO, titulo),
                artista.takeIf { it.isNotEmpty() }?.let { Campo(TipoCampo.ARTISTA, it) },
                album.takeIf { it.isNotEmpty() }?.let { Campo(TipoCampo.ALBUM, it) }
            ) + secundarios.map { Campo(TipoCampo.SECUNDARIO, it) }
        )

    private val timida = doc("TÍMIDA SANTA Y PELIGROSA", "Cachirula", "Desma")
    private val catalogo = listOf(
        timida,                                              // 0
        doc("Bohemian Rhapsody", "Queen", "A Night at the Opera"),   // 1
        doc("Queen of Hearts", "Juice Newton", "Juice"),     // 2
        doc("Santa Lucía", "Trío Los Panchos", "Boleros"),   // 3
        doc("Peligro", "Los Fabulosos", "Vasos Vacíos"),     // 4
        doc("Another One Bites the Dust", "Queen", "The Game"),      // 5
        doc("Timidez", "Alguien", "Nada")                    // 6
    )
    private val indice = IndiceBusqueda.construir(catalogo)

    private fun ids(consulta: String, vararg capas: IndiceBusqueda, limite: Int = 100) =
        Buscador.buscar(consulta, if (capas.isEmpty()) listOf(indice) else capas.toList(), limite).map { it.documento }

    // ----- Los ejemplos del encargo -----

    @Test
    fun encuentra_timida_santa_y_peligrosa_con_las_cinco_consultas() {
        for (q in listOf("timida santa", "santa peligrosa", "timda santa", "peligrosa timida", "timida sant")) {
            assertTrue("«$q» debería encontrar la canción: ${ids(q)}", 0 in ids(q))
        }
    }

    @Test
    fun la_cancion_buscada_queda_primera_con_sus_propias_palabras() {
        assertEquals(0, ids("timida santa").first())
        assertEquals(0, ids("santa peligrosa").first())
        assertEquals(0, ids("peligrosa timida").first())
        assertEquals(0, ids("timda santa").first())
    }

    @Test
    fun ignora_acentos_y_mayusculas_en_la_consulta() {
        assertEquals(ids("timida santa"), ids("TÍMIDA SANTA"))
        assertEquals(ids("lucia"), ids("LUCÍA"))
        assertTrue(3 in ids("santa lucia"))
    }

    // ----- Coincidencias parciales y orden -----

    @Test
    fun comienzo_de_palabra_subcadena_y_orden_libre() {
        assertTrue(1 in ids("bohem"))
        assertTrue(1 in ids("rhaps"))
        assertTrue(1 in ids("rhapsody bohemian"))
        assertTrue(1 in ids("opera night"))            // palabras del álbum, en otro orden
        assertTrue(0 in ids("peligr"))
        assertTrue(0 in ids("ida"))                    // dentro de «tímida»
    }

    @Test
    fun una_sola_palabra_con_errata() {
        assertTrue(1 in ids("bohemain"))               // letras intercambiadas
        assertTrue(1 in ids("rapsody"))                // falta una letra
        assertTrue(5 in ids("anothr"))
    }

    // ----- Compensación (ajuste 1) -----

    @Test
    fun una_coincidencia_fuerte_compensa_una_palabra_con_errata_o_ausente() {
        // «pelgrsa» está a 2 errores y su tolerancia es 1; «santa» es exacta
        assertTrue(0 in ids("pelgrsa santa"))
        // una palabra que no existe en ningún sitio no tumba la búsqueda
        assertTrue(0 in ids("xyzzy santa peligrosa"))
        assertTrue(0 in ids("timida zzzz"))
    }

    @Test
    fun lo_compensado_queda_por_debajo_de_lo_completo() {
        val completo = Buscador.buscar("santa peligrosa", listOf(indice)).first { it.documento == 0 }
        val compensado = Buscador.buscar("santa zzzz", listOf(indice)).first { it.documento == 0 }
        assertTrue(compensado.relevancia < completo.relevancia)
    }

    @Test
    fun sin_ninguna_coincidencia_fuerte_no_hay_resultados() {
        assertTrue(ids("zzzz").isEmpty())
        assertTrue(ids("qqqq wwww").isEmpty())
        assertTrue(ids("").isEmpty())
        assertTrue(ids("   ...  ").isEmpty())
    }

    @Test
    fun sin_espacios_se_busca_como_bloque() {
        assertTrue(0 in ids("timidasanta"))
        assertTrue(3 in ids("santalucia"))
    }

    // ----- Relevancia -----

    @Test
    fun titulo_pesa_mas_que_artista_y_artista_mas_que_album() {
        val docs = listOf(
            doc("Nada", "Otro", "Queen Greatest"),          // 0: solo álbum
            doc("Nada", "Queen", "Otro"),                    // 1: artista
            doc("Queen", "Otro", "Otro"),                    // 2: título
            doc("Nada", "Otro", "Otro", "queen")             // 3: solo secundario
        )
        val r = ids("queen", IndiceBusqueda.construir(docs))
        assertEquals(listOf(2, 1, 0, 3), r)
    }

    @Test
    fun exacto_antes_que_comienzo_antes_que_dentro_antes_que_errata() {
        val docs = listOf(
            doc("Cielo azul"),            // 0: la palabra exacta al comienzo
            doc("Cielo"),                 // 1: exacto
            doc("Cielos abiertos"),       // 2: comienzo de palabra
            doc("Mi cielo"),              // 3: palabra exacta dentro del título
            doc("Ciela")                  // 4: errata
        )
        val r = ids("cielo", IndiceBusqueda.construir(docs))
        assertEquals(1, r.first())
        assertTrue(r.indexOf(2) > r.indexOf(1))
        assertTrue(r.indexOf(4) > r.indexOf(2))
        assertTrue(r.indexOf(4) > r.indexOf(3))
    }

    @Test
    fun la_frase_exacta_del_titulo_gana() {
        val docs = listOf(doc("Santa Lucía de la Noche"), doc("Santa Lucía"), doc("Lucía Santa"))
        val r = ids("santa lucia", IndiceBusqueda.construir(docs))
        assertEquals(1, r.first())
        assertTrue(r.indexOf(0) < r.indexOf(2))        // en orden antes que al revés
    }

    @Test
    fun a_igual_relevancia_el_titulo_mas_corto_y_luego_el_orden() {
        val docs = listOf(doc("Mar"), doc("Mar"), doc("Mar"))
        assertEquals(listOf(0, 1, 2), ids("mar", IndiceBusqueda.construir(docs)))
    }

    @Test
    fun el_limite_recorta_sin_cambiar_el_orden() {
        val docs = (1..30).map { doc("Cancion $it") }
        val todos = ids("cancion", IndiceBusqueda.construir(docs))
        assertEquals(30, todos.size)
        assertEquals(todos.take(5), ids("cancion", IndiceBusqueda.construir(docs), limite = 5))
        assertTrue(Buscador.buscar("cancion", listOf(indice), limite = 0).isEmpty())
    }

    // ----- Capa secundaria (ajuste 3) -----

    @Test
    fun la_capa_secundaria_amplia_pero_no_es_necesaria_ni_adelanta() {
        val principal = IndiceBusqueda.construir(listOf(doc("Alma"), doc("Rock Nacional"), doc("Otra")))
        val secundaria = IndiceBusqueda.construir(
            listOf(
                Documento(listOf(Campo(TipoCampo.SECUNDARIO, "Jazz"))),
                Documento(emptyList()),
                Documento(listOf(Campo(TipoCampo.SECUNDARIO, "rock")))
            )
        )
        // Sin la capa secundaria la búsqueda ya funciona
        assertEquals(listOf(1), ids("rock", principal))
        // Con ella, también se encuentra por género, pero detrás del título
        assertEquals(listOf(1, 2), ids("rock", principal, secundaria))
        assertEquals(listOf(0), ids("jazz", principal, secundaria))
    }

    @Test
    fun las_capas_deben_tener_los_mismos_documentos() {
        val a = IndiceBusqueda.construir(listOf(doc("x")))
        val b = IndiceBusqueda.construir(listOf(doc("x"), doc("y")))
        try {
            Buscador.buscar("x", listOf(a, b))
            org.junit.Assert.fail("debió fallar")
        } catch (e: IllegalArgumentException) {
            // esperado
        }
    }

    @Test
    fun un_indice_vacio_no_falla() {
        assertTrue(Buscador.buscar("algo", listOf(IndiceBusqueda.VACIO)).isEmpty())
        assertTrue(Buscador.buscar("algo", emptyList()).isEmpty())
    }

    // ----- El índice se construye una vez y se reutiliza -----

    @Test
    fun el_indice_es_de_solo_lectura_y_da_lo_mismo_en_cada_consulta() {
        val primera = ids("timida santa")
        repeat(50) { assertEquals(primera, ids("timida santa")) }
        assertEquals(catalogo.size, indice.numDocumentos)
        assertTrue(indice.tamanoVocabulario > 0)
    }

    @Test
    fun consultas_simultaneas_son_seguras() {
        val errores = java.util.concurrent.atomic.AtomicInteger(0)
        val hilos = (1..8).map {
            Thread { repeat(200) { if (0 !in ids("timda santa")) errores.incrementAndGet() } }
        }
        hilos.forEach { it.start() }
        hilos.forEach { it.join() }
        assertEquals(0, errores.get())
    }
}
