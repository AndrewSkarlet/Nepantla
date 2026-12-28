package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Efectos de sonido (app 0.23.0): lo que se manda a Core
class EfectosSonidoTest {
    @Test fun `de fabrica solo el fundido corto`() {
        assertEquals(EfectosSonido(FundidoPausa.CORTO, 0, false, NivelCompresor.APAGADO, 0, TipoSala.APAGADA, REVERBERACION_DE_FABRICA), EfectosSonido())
        assertEquals(FundidoPausa.CORTO, FundidoPausa.desdeClave(null))
        assertEquals(listOf(NivelCompresor.APAGADO, TipoSala.APAGADA), listOf(NivelCompresor.desdeClave("OTRO"), TipoSala.desdeClave(null)))
    }

    @Test fun `con bit perfect no rige ninguno`() {
        val e = EfectosSonido(FundidoPausa.LARGO, -40, true, NivelCompresor.FUERTE, 80, TipoSala.SALA, 60)
        assertEquals(e, efectosVigentes(e, bitPerfect = false))
        val v = efectosVigentes(e, bitPerfect = true)
        assertEquals(EfectosSonido(fundidoPausa = FundidoPausa.APAGADO), v)
        assertEquals(0, v.fundidoPausa.ms)
    }

    @Test fun `el orden es el de Core`() {
        val motor = File("../motor/src/efectos.rs").readText()
        assertTrue("match n { 1 => Self::Suave, 2 => Self::Medio, 3 => Self::Fuerte, _ => Self::Apagado }" in motor)
        assertTrue("match n { 1 => Self::Cuarto, 2 => Self::Sala, 3 => Self::Catedral, _ => Self::Apagada }" in motor)
        assertEquals(listOf("APAGADO", "SUAVE", "MEDIO", "FUERTE"), NivelCompresor.entries.map { it.name })
        assertEquals(listOf("APAGADA", "CUARTO", "SALA", "CATEDRAL"), TipoSala.entries.map { it.name })
    }

    @Test fun `el balance se queda en el centro y dentro de sus limites`() {
        assertEquals(listOf(0, 0, 10, -100, 100), listOf(-7f, 7.9f, 8f, -100f, 100f).map(::pasoDeBalance))
        assertEquals(listOf("Al centro", "35 % izquierda", "5 % derecha"), listOf(0, -35, 5).map(::textoBalance))
        assertEquals(EfectosSonido(balance = 100, ancho = 0, reverberacion = 100), EfectosSonido(balance = 900, ancho = -3, reverberacion = 101).acotado())
    }
}
