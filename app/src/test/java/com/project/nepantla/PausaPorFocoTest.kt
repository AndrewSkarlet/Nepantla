package com.project.nepantla

import android.media.AudioManager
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

    // ---------- #1.4: resultado de requestAudioFocus y cuándo se abandona el foco ----------

    @Test
    fun foco_concedido_deja_reproducir() = assertTrue(focoConcedido(AudioManager.AUDIOFOCUS_REQUEST_GRANTED))

    @Test
    fun foco_negado_por_una_llamada_no_reproduce() = assertFalse(focoConcedido(AudioManager.AUDIOFOCUS_REQUEST_FAILED))

    @Test
    fun foco_diferido_tampoco_reproduce() = assertFalse(focoConcedido(AudioManager.AUDIOFOCUS_REQUEST_DELAYED))

    @Test
    fun sin_audiomanager_se_deja_sonar() = assertTrue(focoConcedido(null))

    @Test
    fun pausa_del_usuario_abandona_el_foco() {
        val p = PausaPorFoco()
        p.cancelar() // handleSetPlayWhenReady(false)
        assertTrue(p.abandonaAlPausar())
    }

    @Test
    fun pausa_por_perdida_transitoria_no_abandona_el_foco() {
        val p = PausaPorFoco()
        p.perdidaTransitoria(sonaba = true)
        // Si se abandonara, no llegaría el GAIN que reanuda
        assertFalse(p.abandonaAlPausar())
        assertTrue(p.foco())
    }

    @Test
    fun perdida_permanente_audifonos_detener_y_fin_de_cola_abandonan() {
        val p = PausaPorFoco()
        p.perdidaTransitoria(sonaba = true)
        p.perdidaPermanente()
        assertTrue(p.abandonaAlPausar())
        p.perdidaTransitoria(sonaba = true)
        p.cancelar() // audífonos, detener, liberar, fin de cola, error
        assertTrue(p.abandonaAlPausar())
    }

    @Test
    fun una_perdida_transitoria_con_pausa_manual_previa_no_marca_nada() {
        val p = PausaPorFoco()
        p.perdidaTransitoria(sonaba = false)
        // Ya estaba en pausa del usuario (y ya abandonó el foco): no se reanuda
        assertTrue(p.abandonaAlPausar())
        assertFalse(p.foco())
    }

    @Test
    fun una_vez_reanudada_por_el_foco_ya_no_queda_pendiente() {
        val p = PausaPorFoco()
        p.perdidaTransitoria(sonaba = true)
        assertTrue(p.foco())
        // Si luego el usuario pausa, el foco sí se abandona
        assertTrue(p.abandonaAlPausar())
    }

    @Test
    fun play_negado_no_deja_una_reanudacion_pendiente() {
        val p = PausaPorFoco()
        p.perdidaTransitoria(sonaba = true)
        p.cancelar() // el usuario dio play durante la llamada y Android lo negó (negarPorFoco)
        assertFalse(p.foco())
        assertTrue(p.abandonaAlPausar())
    }
}
