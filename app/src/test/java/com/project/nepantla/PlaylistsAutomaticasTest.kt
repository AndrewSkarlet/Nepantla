package com.project.nepantla

import com.project.nepantla.PlaylistAutomatica.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.project.nepantla.busqueda.local.ListaBuscable

// 0.30.0 #3: playlists con el análisis y el historial
class PlaylistsAutomaticasTest {
    private fun musica(bpm: Double? = null, tono: String? = null, energia: Double? = null, confianza: Double = 0.8) = PerfilMusical(
        bpm?.let { Dato(it, confianza, OrigenDato.DETECTADO) }, tono?.let { Dato(Tonalidad.deTexto(it)!!, confianza, OrigenDato.DETECTADO) }, energia
    )
    private fun de(id: Long, m: PerfilMusical = PerfilMusical(), veces: Int = 0, artista: String = "A$id", titulo: String = "T$id", agregada: Long = id) =
        DatosParecido(cancion(id, titulo, artista, "Álbum").also { c ->
            Cancion::class.java.getDeclaredField("fechaAgregada").apply { isAccessible = true }.set(c, agregada)
        }, m, veces = veces)
    private fun armar(datos: List<DatosParecido>, recientes: Map<Long, Int> = emptyMap(), dia: Long = 1) =
        armarPlaylists(datos, recientes, dia).mapValues { (_, l) -> l.map { it.id } }

    @Test
    fun sin_datos_no_se_inventa_ninguna() {
        assertTrue(armar(emptyList()).isEmpty())
        // Sin analizar ni escuchar, solo se sabe eso
        assertEquals(setOf(SIN_ESCUCHAR), armar((1L..20L).map { de(it) }).keys)
        assertTrue("menos de $MINIMO_AUTOMATICA no es una playlist", armar((1L..7L).map { de(it) }).isEmpty())
    }

    @Test
    fun las_del_historial() {
        val datos = (1L..10L).map { de(it, veces = 20 - it.toInt()) } +  // se oyen ahora
            (11L..20L).map { de(it, veces = it.toInt()) } +             // se oían
            (21L..30L).map { de(it, veces = 1) } +                      // una vez, hace mucho
            (31L..40L).map { de(it) }                                   // nunca
        val r = armar(datos, recientes = (1L..10L).associateWith { 12 - it.toInt() })
        assertEquals((1L..10L).toList(), r[EN_REPETICION])
        assertEquals((20L downTo 11L).toList(), r[REDESCUBRE])
        assertEquals("las más nuevas primero", (40L downTo 31L).toList(), r[SIN_ESCUCHAR])
        assertNull("sin analizar no se sabe qué se parece", r[TU_MEZCLA])
    }

    @Test
    fun la_energia_se_compara_con_tu_biblioteca() {
        // Todo entre 0.50 y 0.59: aun así hay más y menos intensas
        val r = armar((0L..29L).map { de(it + 1, musica(energia = 0.50 + it * 0.003)) })
        assertEquals((1L..10L).toSet(), r[TRANQUILAS]!!.toSet())
        assertEquals((21L..30L).toSet(), r[CON_ENERGIA]!!.toSet())
    }

    @Test
    fun para_correr_cuenta_el_doble_y_no_se_fia_de_lo_dudoso() {
        val datos = (1L..5L).map { de(it, musica(bpm = 160.0)) } + (6L..10L).map { de(it, musica(bpm = 85.0)) } +
            (11L..15L).map { de(it, musica(bpm = 120.0)) } + (16L..20L).map { de(it, musica(bpm = 160.0, confianza = 0.1)) }
        assertEquals((1L..10L).toSet(), armar(datos)[PARA_CORRER]!!.toSet())
    }

    @Test
    fun tu_mezcla_se_parece_a_lo_que_escuchas_y_no_lo_repite() {
        val gustos = (1L..3L).map { de(it, musica(120.0, "Am", 0.6), veces = 9) }
        val iguales = (4L..63L).map { de(it, musica(121.0, "Am", 0.6)) }
        val otras = (64L..123L).map { de(it, musica(90.0, "Eb", 0.1)) }
        val r = armar(gustos + iguales + otras, recientes = mapOf(1L to 5, 2L to 4, 3L to 3))[TU_MEZCLA]!!
        assertTrue("$r", r.size == MAXIMO_AUTOMATICA && r.all { it in 4L..63L })
    }

    @Test
    fun cambia_cada_dia_y_no_durante_el_dia() {
        val datos = (1L..400L).map { de(it, musica(100.0 + it % 40, "Am", it / 400.0)) }
        val hoy = armar(datos, dia = 1)[CON_ENERGIA]!!
        assertEquals(hoy, armar(datos, dia = 1)[CON_ENERGIA])
        assertNotEquals(hoy.toSet(), armar(datos, dia = 2)[CON_ENERGIA]!!.toSet())
        assertTrue("de las más intensas", hoy.size == MAXIMO_AUTOMATICA && hoy.all { it > 300 })
    }

    @Test
    fun ni_la_misma_en_otro_disco_ni_un_solo_artista() {
        val datos = (1L..20L).map { de(it, artista = "Ana") } + (21L..30L).map { de(it) } + de(31, titulo = "t30", artista = "a30")
        val r = armar(datos)[SIN_ESCUCHAR]!!
        assertEquals(listOf(20L, 19L, 18L, 17L, 16L), r.filter { it <= 20 })
        assertEquals("una de las dos", 1, r.count { it == 30L || it == 31L })
    }

    @Test
    fun cada_una_sigue_bien_a_la_anterior() {
        val datos = listOf(de(1, musica(120.0, "Am")), de(2, musica(90.0, "Eb")), de(3, musica(121.0, "Em")), de(4, musica(91.0, "Bb")), de(5, musica(120.0, "Am")))
        assertEquals(listOf(1L, 5L, 3L), encadenar(datos).take(3).map { it.cancion.id })
        assertEquals("sin datos, como venían", listOf(8L, 6L, 7L), encadenar(listOf(de(8), de(6), de(7))).map { it.cancion.id })
    }

    // Por título se perdería el orden en que van encadenadas
    @Test
    fun al_abrirlas_conservan_su_orden() {
        assertTrue(PlaylistAutomatica.entries.all { ordenInicialDeAutomatica(it.clave) == CriterioOrden.PERSONALIZADO })
        assertEquals(CriterioOrden.TITULO, ordenInicialDeAutomatica(LISTA_FAVORITAS))
        assertEquals(CriterioOrden.MAS_REPRODUCIDAS, ordenInicialDeAutomatica(LISTA_MAS_ESCUCHADAS))
    }

    @Test
    fun solo_se_ven_y_se_buscan_las_que_tienen_canciones() {
        assertEquals(listOf(LISTA_FAVORITAS, LISTA_MAS_ESCUCHADAS), clavesAutomaticas(emptySet()))
        assertEquals(
            listOf(LISTA_FAVORITAS, LISTA_MAS_ESCUCHADAS, TU_MEZCLA.clave, PARA_CORRER.clave), clavesAutomaticas(setOf(PARA_CORRER, TU_MEZCLA))
        )
        val buscable = automaticasBuscables(armarPlaylists((1L..9L).map { de(it) }, emptyMap(), 1)).single()
        assertEquals(ListaBuscable(SIN_ESCUCHAR.clave, "Sin escuchar", automatica = true, cantidad = 9, idPortada = 9), buscable)
    }

    @Test
    fun las_claves_no_chocan_y_dan_su_titulo() {
        assertEquals(PlaylistAutomatica.entries.size, PlaylistAutomatica.entries.map { it.clave }.toSet().size)
        for (p in PlaylistAutomatica.entries) {
            assertTrue(p.clave.startsWith(PREFIJO_AUTO) && p.clave != LISTA_FAVORITAS && p.clave != LISTA_MAS_ESCUCHADAS)
            assertEquals(p.titulo, tituloDeLista(p.clave))
        }
        assertEquals("Rock", tituloDeLista("Rock"))
        assertNull(PlaylistsAutomaticas.canciones("Rock"))
    }
}
