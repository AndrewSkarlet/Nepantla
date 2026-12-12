package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Bloque 0.11.0 #16 (R1): el reproductor deja de consultar al motor cada 250 ms en pausa
class SondeoMotorTest {
    @Test
    fun sonando_cada_250_ms() = assertEquals(250L, intervaloSondeo(sesionPropia = 7, playWhenReady = true))

    @Test
    fun en_pausa_una_vez_por_segundo() = assertEquals(1_000L, intervaloSondeo(sesionPropia = 7, playWhenReady = false))

    @Test
    fun sin_sesion_propia_no_se_sondea() {
        assertNull(intervaloSondeo(sesionPropia = -1, playWhenReady = true))
        assertNull(intervaloSondeo(sesionPropia = -1, playWhenReady = false))
    }

    // Revisión del motor: pantalla apagada y sin grabar, una vez por segundo también sonando
    @Test
    fun pantalla_apagada_sin_grabar_una_vez_por_segundo() {
        assertEquals(1_000L, intervaloSondeo(sesionPropia = 7, playWhenReady = true, ahorro = true))
        assertNull(intervaloSondeo(sesionPropia = -1, playWhenReady = true, ahorro = true))
    }

    // Revisión de la #7.20: el estado llega desde el hilo de sondeo
    @Test
    fun resultado_del_hilo_de_sondeo() {
        assertEquals(true to true, resultadoSondeo(cadena = 3, cadenaActual = 3, sesionPedida = 7, sesionActual = 7))
        // La sesión cambió mientras tanto: no se procesa, la cadena sigue
        assertEquals(false to true, resultadoSondeo(cadena = 3, cadenaActual = 3, sesionPedida = 7, sesionActual = 8))
        // Cadena vieja (se reactivó el sondeo): nada
        assertEquals(false to false, resultadoSondeo(cadena = 2, cadenaActual = 3, sesionPedida = 7, sesionActual = 7))
    }
}
