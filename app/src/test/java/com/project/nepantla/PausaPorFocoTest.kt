package com.project.nepantla

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Bloque 0.13.0 #1.1: reanudar solo si la pausa la causó la pérdida transitoria de foco
class PausaPorFocoTest {
    @Test
    fun una_llamada_breve_pausa_y_al_volver_el_foco_reanuda() {
        val p = PausaPorFoco()
        p.perdidaTransitoria(sonaba = true)
        assertTrue(p.foco())
    }

    @Test
    fun la_reanudacion_se_consume_una_sola_vez() {
        val p = PausaPorFoco()
        p.perdidaTransitoria(sonaba = true)
        assertTrue(p.foco())
        assertFalse(p.foco())
    }

    @Test
    fun si_ya_estaba_en_pausa_a_mano_no_reanuda() {
        val p = PausaPorFoco()
        p.perdidaTransitoria(sonaba = false)
        assertFalse(p.foco())
    }

    @Test
    fun si_el_usuario_pausa_durante_la_perdida_no_reanuda() {
        val p = PausaPorFoco()
        p.perdidaTransitoria(sonaba = true)
        p.cancelar() // el usuario dio play y luego pausa, o pausó: cualquier orden suya
        assertFalse(p.foco())
    }

    @Test
    fun la_perdida_permanente_no_reanuda() {
        val p = PausaPorFoco()
        p.perdidaTransitoria(sonaba = true)
        p.perdidaPermanente()
        assertFalse(p.foco())
    }

    @Test
    fun los_audifonos_desconectados_durante_la_llamada_no_reanudan() {
        val p = PausaPorFoco()
        p.perdidaTransitoria(sonaba = true)
        p.cancelar() // ACTION_AUDIO_BECOMING_NOISY
        assertFalse(p.foco())
    }

    @Test
    fun una_segunda_perdida_transitoria_sigue_reanudando() {
        val p = PausaPorFoco()
        p.perdidaTransitoria(sonaba = true)
        p.perdidaTransitoria(sonaba = false) // ya estaba en pausa por el foco
        assertTrue(p.foco())
    }

    @Test
    fun sin_perdida_el_foco_no_hace_nada() {
        assertFalse(PausaPorFoco().foco())
    }
}
