package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// La pestaña Sonido: qué modo está puesto y qué dicen sus tarjetas
class PantallaSonidoTest {
    @Test
    fun elModoSaleDelDacYDelInterruptor() {
        assertEquals(ModoDeSalida.AUTOMATICA, modoDeSalida(null, false))
        assertEquals(ModoDeSalida.XMIXED, modoDeSalida("DAC", false))
        assertEquals(ModoDeSalida.BITPERFECT, modoDeSalida("DAC", true))
        // Encendido y sin DAC todavía: sigue siendo el que se eligió
        assertEquals(ModoDeSalida.BITPERFECT, modoDeSalida(null, true))
    }

    @Test
    fun loQueNoSeSabeSeDice() {
        assertEquals(PasosDeSonido(listOf("Sin datos"), listOf("Sin datos"), listOf("Sin datos")), pasosDeSonido(null, null, null))
    }

    @Test
    fun elArchivoYLaSalidaSalenDeLoReal() {
        val p = pasosDeSonido(InfoAudio("FLAC", 24, 96_000, CategoriaCalidad.HR), null, "Audífonos")
        assertEquals("FLAC", p.archivo.first())
        assertEquals(listOf("Audífonos"), p.salida)
    }

    @Test
    fun insigniaCorta() {
        assertNull(textoCalidadCorto(null))
        assertEquals("Alta resolución", textoCalidadCorto(CategoriaCalidad.HR))
        assertEquals("Calidad CD", textoCalidadCorto(CategoriaCalidad.SQ))
        assertEquals("Comprimida", textoCalidadCorto(CategoriaCalidad.LOSSY))
    }

    @Test
    fun resumenesDeLasFilas() {
        assertEquals("Apagado", resumenDelEq(false, EfectosSonido()))
        assertEquals("Encendido · compresor suave · reverberación", resumenDelEq(true, EfectosSonido(compresor = NivelCompresor.SUAVE, sala = TipoSala.SALA)))
        assertEquals("Sin pausas · fundido corto al pausar", resumenDeCambio(0, FundidoPausa.CORTO))
        assertEquals("Mezcla de 6 s · sin fundido al pausar", resumenDeCambio(6, FundidoPausa.APAGADO))
    }

    @Test
    fun atrasRegresaAdeDondeSeAbrio() {
        assertEquals(PaginaSonido.AUDIFONOS, PaginaSonido.MIS_AUDIFONOS.padre)
        assertNull(PaginaSonido.ECUALIZADOR.padre)
        assertTrue(PaginaSonido.MIS_AUDIFONOS.nivel > PaginaSonido.AUDIFONOS.nivel)
    }

    // Un tema que dice cómo quiere su mini o su barra los conserva separados
    @Test
    fun elMuelleCedeAnteElTema() {
        assertTrue(usaMuelle(null))
        assertTrue(usaMuelle(TemaPropio("t", navegacion = NavegacionTema(indicador = false))))
        assertFalse(usaMuelle(TemaPropio("t", mini = MiniTema(estilo = EstiloMiniTema.entries.first()))))
        assertFalse(usaMuelle(TemaPropio("t", navegacion = NavegacionTema(estilo = EstiloNavegacionTema.FLOTANTE))))
    }
}
