package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

// Las pantallas armadas por un tema: lo escrito vuelve igual, lo malo se salta y se dice, y nunca se pierde el camino a Ajustes
class AcomodoTemaTest {
    private fun bien(t: String) = leerTema("tema { version: 1; nombre: \"X\" }\n$t") as LecturaTema.Bien
    private fun tema(t: String) = bien(t).also { assertEquals(emptyList<String>(), it.saltado) }.tema

    @Test
    fun las_comas_separan_renglones_y_los_espacios_piezas() {
        val r = tema("reproductor { acomodo: títulos(24) favorita, barra,\n  aleatorio anterior reproducir(72) siguiente repetir; encabezado: cerrar contexto mas }").reproductor
        assertEquals("titulos(24) favorita, barra, aleatorio anterior reproducir(72) siguiente repetir", r.acomodo!!.enTexto())
        assertEquals(listOf(2, 1, 5), r.acomodo.map { it.size })
        assertEquals(listOf(PiezaReproductor.CERRAR, PiezaReproductor.CONTEXTO, PiezaReproductor.MAS), r.encabezado!!.map { it.pieza })
    }

    @Test
    fun ninguno_no_es_lo_mismo_que_no_decir_nada() {
        assertNull(tema("reproductor { barra: linea }").reproductor.acomodo)
        val t = tema("reproductor { encabezado: ninguno; acomodo: ninguno } inicio { encabezado: ninguno } notificacion { botones: ninguno }")
        assertTrue(t.reproductor.encabezado!!.isEmpty() && t.reproductor.acomodo!!.isEmpty() && t.inicio.encabezado!!.isEmpty() && t.notificacion.botones!!.isEmpty())
        assertEquals(t, (leerTema(t.aTexto()) as LecturaTema.Bien).tema)
    }

    @Test
    fun una_pieza_mala_no_tira_las_demas() {
        val l = bien("reproductor { acomodo: barra xyz barra, reproducir(900) duracion(30) } navegacion { pestanas: tienda; nombre-tienda: Hola }")
        assertEquals("barra, reproducir(96) duracion", l.tema.reproductor.acomodo!!.enTexto())
        assertEquals(
            listOf(
                "reproductor › acomodo › xyz", "reproductor › acomodo › barra", "reproductor › acomodo › duracion(30)", "navegacion › pestanas › tienda", "navegacion › pestanas",
                "navegacion › nombre-tienda"
            ), l.saltado
        )
        assertNull(l.tema.navegacion.pestanas)
    }

    @Test
    fun hay_un_tope_de_renglones_y_de_piezas() {
        val muchas = List(40) { "espacio" }
        val l = bien("reproductor { acomodo: ${List(30) { muchas.joinToString(" ") }.joinToString(", ")} }")
        assertEquals(MAXIMO_RENGLONES, l.tema.reproductor.acomodo!!.size)
        assertTrue(l.tema.reproductor.acomodo.all { it.size == MAXIMO_PIEZAS })
    }

    @Test
    fun todo_lo_nuevo_vuelve_igual() {
        val t = TemaPropio(
            "Todo",
            reproductor = ReproductorTema(encabezado = listOf(PiezaPuesta(PiezaReproductor.MAS, 60)), acomodo = listOf(listOf(PiezaPuesta(PiezaReproductor.HUECO, 30))), margen = 30, esquinas = 40),
            mini = MiniTema(piezas = PiezaMini.entries.take(MAXIMO_PIEZAS), portada = 40, fondo = FondoMiniTema.PORTADA),
            navegacion = NavegacionTema(pestanas = PiezaNavegacion.entries, nombres = PiezaNavegacion.entries.associateWith { "Mi ${it.clave}" }, fondo = FondoBarraTema.LISO),
            inicio = InicioTema(PiezaEncabezado.entries, SeccionDeInicio.entries, SaludoTema.NOMBRE, TitulosInicioTema.GRANDES, 150, MezclasTema.TARJETAS),
            biblioteca = BibliotecaTema(SeccionesTema.TEXTO, FilasAlbumTema.LINEAS, 48, 2, false),
            notificacion = NotificacionTema(BotonDeAviso.entries, 25)
        )
        val l = leerTema(t.aTexto()) as LecturaTema.Bien
        assertEquals(emptyList<String>(), l.saltado)
        assertEquals(t, l.tema)
        for (p in PiezaReproductor.entries) {
            val u = TemaPropio("U", reproductor = ReproductorTema(acomodo = listOf(listOf(PiezaPuesta(p, p.medida?.last)))))
            assertEquals(u, (leerTema(u.aTexto()) as LecturaTema.Bien).tema)
        }
    }

    @Test
    fun ajustes_siempre_se_puede_abrir() {
        assertEquals(PESTANAS_DE_LA_APP, pestanasDeTema(null))
        assertEquals(listOf(PiezaNavegacion.BIBLIOTECA, PiezaNavegacion.AJUSTES), pestanasDeTema(tema("navegacion { pestanas: biblioteca }")))
        // En Inicio basta, pero solo si se puede llegar a Inicio y ese renglón está puesto
        assertEquals(listOf(PiezaNavegacion.INICIO), pestanasDeTema(tema("navegacion { pestanas: inicio } inicio { encabezado: saludo ajustes }")))
        assertTrue(PiezaNavegacion.AJUSTES in pestanasDeTema(tema("navegacion { pestanas: biblioteca } inicio { encabezado: saludo ajustes }")))
        assertTrue(PiezaNavegacion.AJUSTES in pestanasDeTema(tema("navegacion { pestanas: inicio } inicio { encabezado: saludo ajustes; secciones: nuevas }")))
        // Con cualquier combinación
        val azar = Random(7)
        repeat(3000) {
            fun <P> algunas(l: List<P>) = l.shuffled(azar).take(azar.nextInt(l.size + 1))
            val t = TemaPropio(
                "A", navegacion = NavegacionTema(pestanas = algunas(PiezaNavegacion.entries)),
                inicio = InicioTema(encabezado = algunas(PiezaEncabezado.entries).takeIf { azar.nextBoolean() }, secciones = algunas(SeccionDeInicio.entries).takeIf { azar.nextBoolean() })
            )
            val p = pestanasDeTema(t)
            val enInicio = PiezaNavegacion.INICIO in p && SeccionDeInicio.ENCABEZADO in seccionesDeInicio(t) && PiezaEncabezado.AJUSTES in encabezadoDeInicio(t)
            assertTrue(PiezaNavegacion.AJUSTES in p || enInicio)
            assertTrue(p.any { it.pestana == primeraPestana(t) } && p.any { it.pestana == pestanaDeCasa(t) })
            // Lo que no está en la barra se ofrece en Ajustes
            assertEquals(Pestana.entries.toSet() - Pestana.AJUSTES, (p.mapNotNull { it.pestana } + pestanasEscondidas(t)).toSet() - Pestana.AJUSTES)
        }
    }

    @Test
    fun los_nombres_de_las_pestanas_son_cortos_y_limpios() {
        val t = tema("navegacion { nombre-biblioteca: \"Tu biblioteca\"; nombre-inicio: \"Una palabra larguísima\" }")
        assertEquals("Tu biblioteca", nombreDePestana(t, PiezaNavegacion.BIBLIOTECA))
        assertEquals(14, nombreDePestana(t, PiezaNavegacion.INICIO).length)
        assertEquals("Radio", nombreDePestana(t, PiezaNavegacion.RADIO))
    }

    @Test
    fun los_botones_de_la_notificacion_van_a_los_lados_o_al_final() {
        assertEquals(LugaresDeAviso(null, null, emptyList()), lugaresDeAviso(null))
        fun de(t: String) = lugaresDeAviso(tema("notificacion { botones: $t }").notificacion.botones)
        assertEquals(LugaresDeAviso(null, null, listOf(BotonDeAviso.ALEATORIO, BotonDeAviso.FAVORITA)), de("aleatorio anterior reproducir siguiente favorita"))
        assertEquals(LugaresDeAviso(BotonDeAviso.FAVORITA, BotonDeAviso.CERRAR, listOf(BotonDeAviso.REPETIR)), de("repetir favorita reproducir cerrar"))
        // Solo quedan dos lugares más
        assertEquals(2, de("anterior reproducir siguiente favorita aleatorio repetir cerrar").otros.size)
    }

    @Test
    fun los_incluidos_conservan_todo_a_la_mano() {
        assertEquals(3, VARIANTES.size)
        for (t in VARIANTES) {
            val p = (t.reproductor.encabezado!! + t.reproductor.acomodo!!.flatten()).map { it.pieza }
            for (debe in listOf(PiezaReproductor.TITULOS, PiezaReproductor.BARRA, PiezaReproductor.ANTERIOR, PiezaReproductor.REPRODUCIR, PiezaReproductor.SIGUIENTE, PiezaReproductor.ALEATORIO,
                PiezaReproductor.REPETIR, PiezaReproductor.LETRA, PiezaReproductor.FILA, PiezaReproductor.SALIDA, PiezaReproductor.MAS, PiezaReproductor.CERRAR)) assertTrue("${t.nombre}: ${debe.clave}", debe in p)
            assertTrue(t.nombre, PiezaMini.REPRODUCIR in t.mini.piezas!!)
            assertFalse(t.nombre, pestanasDeTema(t).size > 5)
        }
        // Los que solo cambian colores dejan las pantallas como están
        assertTrue((TEMAS_DE_MUESTRA + TEMA_ZOE).all { it.reproductor.acomodo == null && it.navegacion.pestanas == null && it.inicio == InicioTema() && it.notificacion == NotificacionTema() })
    }

    @Test
    fun mover_piezas_no_pierde_ninguna() {
        val azar = Random(3)
        var r: Renglones<PiezaReproductor> = ACOMODO_DE_REPRODUCTOR
        val todas = r.flatten().map { it.pieza }.toSet()
        repeat(5000) {
            val renglon = azar.nextInt(r.size)
            val l = LugarDePieza(renglon, azar.nextInt(r[renglon].size))
            val pieza = r[l.r][l.i]
            r.moviendo(l, azar.nextBoolean(), unRenglon = false)?.let { (n, donde) ->
                assertEquals(pieza, n[donde.r][donde.i])
                r = n
            }
            assertEquals(todas, r.flatten().map { it.pieza }.toSet())
            assertTrue(r.size <= MAXIMO_RENGLONES && r.all { it.size in 1..MAXIMO_PIEZAS })
        }
    }

    @Test
    fun agregar_y_quitar_piezas() {
        val vacio = emptyList<List<PiezaPuesta<PiezaMini>>>()
        val (uno, donde) = vacio.conPieza(PiezaMini.PORTADA, null, unRenglon = true)!!
        assertEquals("portada", uno.enTexto())
        val (dos, segundo) = uno.conPieza(PiezaMini.TEXTOS, donde, unRenglon = true)!!
        assertEquals("portada textos" to LugarDePieza(0, 1), dos.enTexto() to segundo)
        assertEquals("textos", dos.sinPieza(LugarDePieza(0, 0)).enTexto())
        assertTrue(uno.sinPieza(donde).isEmpty())
        // En un renglón que ya está lleno no cabe otra
        val lleno = listOf(List(MAXIMO_PIEZAS) { PiezaPuesta(PiezaMini.ESPACIO) })
        assertNull(lleno.conPieza(PiezaMini.TEXTOS, LugarDePieza(0, 0), unRenglon = true))
        assertEquals(2, lleno.conPieza(PiezaMini.TEXTOS, LugarDePieza(0, 0), unRenglon = false)!!.first.size)
    }

    // Quien hace su primer tema copia de ahí: un ejemplo que se salta algo, o que no se abre, enseña mal
    @Test
    fun los_ejemplos_de_la_guia_sirven() {
        val ejemplos = listOf("GUIA_TEMAS", "FORMATO_NEPTEMA").flatMap { doc ->
            Regex("(?s)```css\n(.*?)```").findAll(java.io.File("../docs/$doc.md").readText()).map { it.groupValues[1] }.toList()
        }
        assertTrue(ejemplos.size >= 9)
        for (e in ejemplos) {
            val texto = if ("version:" in e) e else "tema { version: 1 }\n$e"
            val leido = leerTema(texto)
            assertTrue("$leido en:\n$e", leido is LecturaTema.Bien)
            assertEquals(e, emptyList<String>(), (leido as LecturaTema.Bien).saltado)
        }
    }
}
