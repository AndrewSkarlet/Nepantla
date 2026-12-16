package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// 0.15.0 #3: reaplicar la configuración en la canción que suena
class ReaplicarConfiguracionTest {
    private fun decidir(hayCola: Boolean = true, preparado: Boolean = true, terminado: Boolean = false, arrancando: Boolean = false, haySesion: Boolean = true) =
        decidirReaplicacion(hayCola, preparado, terminado, arrancando, haySesion)

    @Test
    fun con_sesion_se_reabre() = assertEquals(Reaplicacion.REABRIR, decidir())

    @Test
    fun arrancando_se_vuelve_a_pedir() {
        // Aún no suena: no hay nada que fundir, basta con pedirla otra vez con lo nuevo
        assertEquals(Reaplicacion.VOLVER_A_PEDIR, decidir(arrancando = true, haySesion = false))
        assertEquals(Reaplicacion.VOLVER_A_PEDIR, decidir(arrancando = true, haySesion = true))
    }

    @Test
    fun sin_sesion_o_sin_cola_no_hace_nada() {
        // La siguiente canción que empiece ya usa la configuración nueva
        assertEquals(Reaplicacion.NADA, decidir(haySesion = false))
        assertEquals(Reaplicacion.NADA, decidir(hayCola = false))
        assertEquals(Reaplicacion.NADA, decidir(preparado = false))
        assertEquals(Reaplicacion.NADA, decidir(terminado = true))
        assertEquals(Reaplicacion.NADA, decidir(terminado = true, arrancando = true))
    }

    @Test
    fun cambios_rapidos_se_aplican_una_vez_300_ms_despues_del_ultimo() {
        val a = AgrupadorCambios(REAPLICAR_ESPERA_MS)
        assertNull(a.faltan(0))
        a.pedir("AJUSTE_REMUESTREO", 1_000)
        assertEquals(300L, a.faltan(1_000))
        a.pedir("AJUSTE_REMUESTREO", 1_150) // otro cambio antes de que pase la espera
        assertEquals(150L, a.faltan(1_300))
        a.pedir("OTRO", 1_400)
        assertEquals(300L, a.faltan(1_400))
        assertEquals(0L, a.faltan(1_700))
        assertEquals(0L, a.faltan(5_000))
        // Una sola vez, con todos los motivos (sin repetir)
        assertEquals(listOf("AJUSTE_REMUESTREO", "OTRO"), a.tomar())
        assertNull(a.faltan(5_000))
        assertEquals(emptyList<String>(), a.tomar())
    }

    @Test
    fun la_espera_es_de_300_ms() = assertEquals(300L, REAPLICAR_ESPERA_MS)
}
