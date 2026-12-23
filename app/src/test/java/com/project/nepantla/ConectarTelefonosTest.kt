package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Interfaz 1.2.0 #12: el contrato de Conectar teléfonos. Aún no conecta nada
class ConectarTelefonosTest {
    private val origenes = mapOf(1L to "Sala", 2L to "Sala", 3L to "Cocina")

    @Test
    fun elCodigoSonSeisDigitos() {
        assertEquals("482193", limpiarCodigo(" 482-193 "))
        assertEquals("482193", limpiarCodigo("4821937"))
        assertTrue(codigoCompleto("482193"))
        assertFalse(codigoCompleto("4821"))
        assertFalse(codigoCompleto("48219a"))
        assertFalse(codigoCompleto(""))
    }

    @Test
    fun elCodigoSeMuestraEnDosGrupos() {
        assertEquals("482 193", textoCodigo("482193"))
        assertEquals("––– –––", textoCodigo(null)) // nunca un código inventado
    }

    @Test
    fun laConexionDeHoyNoHaceNada() {
        val c: ConexionTelefonos = SinConexion
        c.compartir(true); c.permitirControl(true); c.elegirMedio(MedioConexion.BLUETOOTH)
        c.escucharDe(null, "482193"); c.controlar(Telefono("x", "Sala"), "482193"); c.enviarAqui()
        assertEquals(EstadoTelefonos(), c.estado.value)
        assertFalse(c.estado.value.disponible)
        assertTrue(c.estado.value.cercanos.isEmpty() && c.estado.value.origenes.isEmpty())
        assertNull(c.estado.value.controlando)
    }

    @Test
    fun filtroPorOrigen() {
        assertTrue(coincideOrigen(null, true) && coincideOrigen(null, false)) // mezcladas
        assertTrue(coincideOrigen(FiltroOrigen.ESTE, false))
        assertFalse(coincideOrigen(FiltroOrigen.ESTE, true))
        assertTrue(coincideOrigen(FiltroOrigen.COMPARTIDAS, true))
        assertFalse(coincideOrigen(FiltroOrigen.COMPARTIDAS, false))
        assertTrue(FiltrosAvanzados(origen = FiltroOrigen.ESTE).activo)
        assertEquals(1, FiltrosAvanzados(origen = FiltroOrigen.ESTE).cantidadActivos)
    }

    @Test
    fun elFiltroDejaSoloLasDeSuOrigen() {
        val canciones = listOf(cancion(1, "a", "x", "A"), cancion(9, "b", "x", "B"))
        val ctx = ContextoFiltro(emptyMap(), emptyMap(), { false }, emptyMap(), origenes = origenes)
        fun ids(o: FiltroOrigen?) = filtrarCanciones(canciones, FiltrosAvanzados(origen = o), ctx).map { it.id }
        assertEquals(listOf(1L, 9L), ids(null))
        assertEquals(listOf(9L), ids(FiltroOrigen.ESTE))
        assertEquals(listOf(1L), ids(FiltroOrigen.COMPARTIDAS))
    }

    @Test
    fun laEtiquetaDiceDeQueTelefonoViene() {
        assertEquals("Sala", origenComun(listOf(1, 2), origenes))
        assertNull(origenComun(listOf(1, 3), origenes))  // de dos teléfonos
        assertNull(origenComun(listOf(1, 9), origenes))  // una es de este
        assertNull(origenComun(listOf(9), origenes))
        assertNull(origenComun(listOf(1), emptyMap()))
        assertEquals("De Sala", textoOrigen("Sala"))
        assertEquals("Controlando Sala", textoControlando("Sala"))
    }
}
