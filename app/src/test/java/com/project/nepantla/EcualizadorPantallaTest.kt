package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Interfaz 1.2.0 #19: textos y posiciones de la pantalla del ecualizador
class EcualizadorPantallaTest {
    @Test
    fun los_deslizadores_cubren_los_rangos_de_core() {
        assertEquals(20.0, hzDeLugar(0f), 0.0)
        assertEquals(20_000.0, hzDeLugar(1f), 0.0)
        assertEquals(1000.0, hzDeLugar(lugarDeHz(1000.0)), 1.0)
        for (t in TipoFiltroEq.entries) {
            assertEquals(Q_MIN_EQ, qDeLugar(0f, t.qMax), 0.0)
            assertEquals(t.qMax, qDeLugar(1f, t.qMax), 0.0)
            assertEquals(0.71, qDeLugar(lugarDeQ(0.71, t.qMax), t.qMax), 0.011)
        }
    }

    @Test
    fun los_numeros_se_leen_cortos() {
        assertEquals(listOf("80", "1k", "12.5k", "62.5"), listOf(80.0, 1000.0, 12_500.0, 62.5).map(::textoHzCorto))
        assertEquals(listOf("+4.5", "−3", "0", "+12"), listOf(4.5, -3.0, 0.0, 12.0).map(::textoDbCorto))
        assertEquals("100", textoHzCorto(100.0))
    }

    @Test
    fun la_curva_crece_si_no_cabe() {
        assertEquals(12.0, escalaDeCurva(listOf(0.0, -12.0)), 0.0)
        assertEquals(24.0, escalaDeCurva(listOf(20.0)), 0.0)
    }

    @Test
    fun avisa_si_otro_ecualizador_manda_mas() {
        val deLista = EqDePista(FuenteEq.PLAYLIST, 1, "Rock", "{}")
        assertTrue("«Rock» (playlist)" in notaDeNivel(FuenteEq.GLOBAL, null, "Intro", null, deLista))
        assertFalse("manda más" in notaDeNivel(FuenteEq.CANCION, null, "Intro", null, EqDePista(FuenteEq.GLOBAL, 1, "Mío", "{}")))
        assertFalse("manda más" in notaDeNivel(FuenteEq.GLOBAL, null, null, null, null))
        val deAudifonos = EqDePista(FuenteEq.DISPOSITIVO, 1, "Graves", "{}")
        assertTrue("«Graves» (dispositivo)" in notaDeNivel(FuenteEq.GLOBAL, null, "Intro", null, deAudifonos))
        assertFalse("manda más" in notaDeNivel(FuenteEq.ALBUM, null, "Intro", "Uno", deAudifonos))
        val destino = DestinoEq.dispositivo(DispositivoAudio("CABLE", "Audífonos con cable", null, true))
        assertTrue("queda en este dispositivo" in notaDeNivel(FuenteEq.DISPOSITIVO, destino, null, null, null))
        assertEquals("Audífonos USB · fiio ka3", nombreDeClaveSalida("USB|fiio ka3"))
        assertEquals("Altavoz", nombreDeClaveSalida("ALTAVOZ"))
        assertTrue("en esta lista" in notaDeNivel(FuenteEq.PLAYLIST, DestinoEq.lista("Rock"), null, null, deLista))
    }

    @Test
    fun el_nombre_dice_de_donde_sale() {
        val g = PerfilGuardado(1, "Mío", PerfilEq(), 0, 0)
        assertEquals("Mío", nombreDelEq(null, g, null))
        assertEquals("Personalizado", nombreDelEq(BorradorEq(PerfilEq()), g, null))
        assertEquals("Global", nombreDelEq(null, null, EqDePista(FuenteEq.GLOBAL, 1, "Global", "{}")))
        assertEquals("Sin ecualizador", nombreDelEq(null, null, EqDePista.NINGUNO))
    }
}
