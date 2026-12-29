package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Puntuar: la favorita, «Me gusta» y las estrellas nunca se contradicen
class PuntuarTest {
    private val prefs = PrefsEnMemoria()
    private val c = Colecciones(prefs)

    @Test
    fun deFabricaSoloFavoritas() {
        assertEquals(FormaDePuntuar.FAVORITAS, c.formaDePuntuar)
        assertNull(c.estrellasEnFila(1))
    }

    @Test
    fun soloCincoEstrellasEsFavoritaYCuatroEsPreferente() {
        c.fijarEstrellas(1, 5); c.fijarEstrellas(2, 4); c.fijarEstrellas(3, 3)
        assertEquals(setOf(1L), c.favoritos)
        assertEquals(setOf(2L), c.preferentes)
        c.fijarEstrellas(1, 2)
        assertFalse(c.esFavorito(1))
        assertEquals(2, c.estrellasDe(1))
        c.fijarEstrellas(1, 0)
        assertEquals(0, c.estrellasDe(1))
    }

    @Test
    fun laQueYaEraFavoritaEmpiezaConCinco() {
        c.alternarFavorito(1)
        assertEquals(5, c.estrellasDe(1))
        c.alternarFavorito(1)
        assertEquals(0, c.estrellasDe(1))
    }

    @Test
    fun quitarLaFavoritaOlvidaLasEstrellasQueLoContradicen() {
        c.fijarEstrellas(1, 5)
        c.alternarFavorito(1)
        assertEquals(0, c.estrellasDe(1))
        c.fijarEstrellas(1, 2)
        c.alternarFavorito(1)
        assertEquals(5, c.estrellasDe(1))
    }

    @Test
    fun meGustaYNoMeGustaSeExcluyen() {
        assertNull(c.gusta(1))
        c.fijarGusta(1, true); assertEquals(true, c.gusta(1)); assertTrue(c.esFavorito(1))
        c.fijarGusta(1, false); assertEquals(false, c.gusta(1)); assertFalse(c.esFavorito(1))
        c.alternarFavorito(1); assertEquals(true, c.gusta(1))
        c.fijarGusta(1, null); assertNull(c.gusta(1))
    }

    @Test
    fun preferenteYNoMeGustaSeExcluyen() {
        c.fijarGusta(1, false); c.fijarEstrellas(1, 4)
        assertNull(c.gusta(1))
        c.fijarGusta(1, false)
        assertEquals(emptySet<Long>(), c.preferentes)
    }

    // Hasta la 0.29.0, una de 4 estrellas se guardaba también como favorita
    @Test
    fun lasDeCuatroGuardadasComoFavoritasPasanAPreferentes() {
        val viejas = PrefsEnMemoria()
        viejas.edit().putStringSet("favoritos", setOf("1", "2", "3")).putString("estrellas", "1:4,2:5").apply()
        val otra = Colecciones(viejas)
        assertEquals(setOf(2L, 3L), otra.favoritos)
        assertEquals(setOf(1L), otra.preferentes)
    }

    @Test
    fun preferentesVaDebajoDeFavoritasYSoloConEstrellas() {
        assertEquals(listOf(LISTA_FAVORITAS, LISTA_PREFERENTES, LISTA_MAS_ESCUCHADAS), listasFijas(FormaDePuntuar.ESTRELLAS))
        assertEquals(listOf(LISTA_FAVORITAS, LISTA_MAS_ESCUCHADAS), listasFijas(FormaDePuntuar.FAVORITAS))
    }

    @Test
    fun seGuardaYSigueALaCancionSiCambiaDeId() {
        c.cambiarFormaDePuntuar(FormaDePuntuar.ESTRELLAS)
        c.fijarEstrellas(1, 3); c.fijarGusta(2, false)
        c.mudar(mapOf(1L to 10L, 2L to 20L))
        val otra = Colecciones(prefs)
        assertEquals(FormaDePuntuar.ESTRELLAS, otra.formaDePuntuar)
        assertEquals(3, otra.estrellasDe(10)); assertEquals(0, otra.estrellasDe(1))
        assertEquals(false, otra.gusta(20))
    }

    @Test
    fun loGuardadoMalNoRompeNada() {
        assertEquals(mapOf(5L to 3), leerEstrellas("5:3,x:2,7:9,8,,-:1"))
        assertEquals(emptyMap<Long, Int>(), leerEstrellas(null))
    }
}
