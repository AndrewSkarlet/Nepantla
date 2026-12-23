package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Interfaz 1.2.0 #14: listas Estándar y Personalizadas
class AjustesDeListaTest {
    @Test
    fun etiqueta() {
        assertEquals("Estándar", etiquetaDeLista(esPersonalizada(marcadaAvanzada = false, conEcualizador = false)))
        assertEquals("Personalizada", etiquetaDeLista(esPersonalizada(marcadaAvanzada = true, conEcualizador = false)))
        // La que ya tenía ecualizador antes de existir el interruptor
        assertEquals("Personalizada", etiquetaDeLista(esPersonalizada(marcadaAvanzada = false, conEcualizador = true)))
    }

    @Test
    fun simpleQuitaElEcualizadorPropio() {
        assertEquals(7L, eqAlGuardar(avanzada = true, elegido = 7))
        assertNull(eqAlGuardar(avanzada = true, elegido = null))
        assertNull(eqAlGuardar(avanzada = false, elegido = 7))
    }

    @Test
    fun avanzadaSeGuardaYSigueALaLista() {
        val prefs = PrefsEnMemoria()
        val c = Colecciones(prefs)
        c.crearLista("Rock"); c.crearLista("Jazz")
        c.fijarAvanzada("Rock", true)
        assertEquals(setOf("Rock"), Colecciones(prefs).avanzadas)

        c.renombrarLista("Rock", "Rock 2")
        assertEquals(setOf("Rock 2"), c.avanzadas)
        c.renombrarLista("Jazz", "Jazz 2")
        assertEquals(setOf("Rock 2"), c.avanzadas)

        c.borrarLista("Rock 2")
        assertTrue(Colecciones(prefs).avanzadas.isEmpty())
        // Una lista nueva con el mismo nombre empieza Estándar
        c.crearLista("Rock 2")
        assertFalse("Rock 2" in c.avanzadas)
    }

    @Test
    fun noEscribeSiNadaCambia() {
        val prefs = PrefsEnMemoria()
        val c = Colecciones(prefs)
        c.fijarAvanzada("Rock", false)
        assertEquals(0, prefs.escrituras)
    }

    @Test
    fun queListaUsaCadaPerfil() {
        BaseSqlPrueba().use { base ->
            val perfiles = PerfilesEq(base)
            val asignaciones = AsignacionesEqSql(base)
            val graves = perfiles.crear("Graves", PerfilEq()).valor!!.id
            assertTrue(asignaciones.playlists().isEmpty())
            asignaciones.fijarPlaylist("Rock", graves)
            asignaciones.fijarPlaylist(LISTA_FAVORITAS, graves)
            assertEquals(mapOf("Rock" to graves, LISTA_FAVORITAS to graves), asignaciones.playlists())

            val eq = EqDeListas(perfiles.listar(), asignaciones.playlists())
            assertEquals("Graves", eq.de("Rock")?.nombre)
            assertNull(eq.de("Jazz"))
            asignaciones.fijarPlaylist("Rock", eqAlGuardar(avanzada = false, elegido = graves))
            assertNull(asignaciones.dePlaylist("Rock"))
        }
    }
}
