package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Bloque 4 (Interfaz 0.10.0): búsqueda → artista → álbum y regreso
class NavegacionBibliotecaTest {

    @Test
    fun busqueda_artista_album_y_atras_dos_veces() {
        var estado: Pair<String?, List<String>> = null to emptyList()
        estado = NavegacionBiblioteca.abrir(estado.first, estado.second, "artista:Ana")
        estado = NavegacionBiblioteca.abrir(estado.first, estado.second, "album:id:7")
        assertEquals("album:id:7", estado.first)
        estado = NavegacionBiblioteca.regresar(estado.second)
        assertEquals("artista:Ana", estado.first)
        estado = NavegacionBiblioteca.regresar(estado.second)
        assertNull("vuelve a la vista principal (con la búsqueda como estaba)", estado.first)
        assertTrue(estado.second.isEmpty())
    }

    @Test
    fun abrir_la_misma_vista_no_la_apila_dos_veces() {
        val (actual, pila) = NavegacionBiblioteca.abrir("artista:Ana", emptyList(), "artista:Ana")
        assertEquals("artista:Ana", actual)
        assertTrue(pila.isEmpty())
    }

    @Test
    fun regresar_sin_pila_va_a_la_principal() {
        val (actual, pila) = NavegacionBiblioteca.regresar(emptyList())
        assertNull(actual)
        assertTrue(pila.isEmpty())
    }
}
