package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

// Bloque 7: correcciones de las pruebas de la #6.14
class BusquedasDiagnosticoTest {
    @Test
    fun sinBusquedas() {
        assertEquals("Ninguna", textoBusquedas(null))
        assertEquals("Ninguna", textoBusquedas(JSONObject("""{"cantidad":0,"ms_ultima":null,"ms_max":null,"ms_promedio":null}""")))
    }

    @Test
    fun conBusquedas() {
        val b = JSONObject("""{"cantidad":3,"ms_ultima":210,"ms_max":1050,"ms_promedio":400}""")
        assertEquals("3 · última 210 ms · máx 1050 ms · prom 400 ms", textoBusquedas(b))
    }
}

class MedidorHiloPrincipalTest {
    @Test
    fun anotaVecesUltimaYMaxima() {
        MedidorHiloPrincipal.olvidar()
        assertEquals("Sin mediciones", MedidorHiloPrincipal.resumen())
        MedidorHiloPrincipal.anotar("cambio_de_pista", 3.0)
        MedidorHiloPrincipal.anotar("cambio_de_pista", 12.5)
        MedidorHiloPrincipal.anotar("cambio_de_pista", 1.0)
        val m = MedidorHiloPrincipal.medida("cambio_de_pista")!!
        assertEquals(3L, m.veces)
        assertEquals(1.0, m.ultimaMs, 0.0)
        assertEquals(12.5, m.maxMs, 0.0)
        assertEquals("cambio_de_pista 3× · máx 12.5 ms · última 1.0 ms", MedidorHiloPrincipal.resumen())
    }

    @Test
    fun loLentoSeAvisa() {
        MedidorHiloPrincipal.olvidar()
        val avisos = mutableListOf<String>()
        MedidorHiloPrincipal.alPasarDelLimite = { n, _ -> avisos += n }
        try {
            val r = MedidorHiloPrincipal.medir("rapido") { 7 }
            assertEquals(7, r)
            MedidorHiloPrincipal.medir("lento") { Thread.sleep(MedidorHiloPrincipal.LIMITE_MS + 10) }
            assertEquals(listOf("lento"), avisos)
            assertEquals(1L, MedidorHiloPrincipal.medida("rapido")?.veces)
        } finally {
            MedidorHiloPrincipal.alPasarDelLimite = null
        }
    }
}

class CalidadDirectaTest {
    private fun perfil() = listOf(ReglaSalida.Perfil(ReglaSalida.PCM_32, listOf(352_800, 384_000), listOf(0xC)))

    @Test
    fun altaPorDefectoYViajaEnElPlan() {
        val p = ReglaSalida.plan(perfil(), 48_000, ReglaSalida.AUDIFONOS_CABLE, ReglaSalida.FrecuenciaDirecta.FIJA_384)
        assertEquals(ReglaSalida.Ruta.DIRECTA, p.ruta)
        assertEquals(ReglaSalida.CalidadDirecta.ALTA, p.calidadDirecta)
        assertEquals("ALTA", JSONObject(p.aJson()).getString("calidad_directa"))
        val muy = p.copy(calidadDirecta = ReglaSalida.CalidadDirecta.MUY_ALTA)
        assertEquals("MUY_ALTA", JSONObject(muy.aJson()).getString("calidad_directa"))
        // Cambiarla reabre la salida directa (se oye otro filtro)
        org.junit.Assert.assertFalse(p.mismaSalidaQue(muy))
        assertEquals(ReglaSalida.CalidadDirecta.ALTA, ReglaSalida.CalidadDirecta.desdeClave(null))
        assertEquals(ReglaSalida.CalidadDirecta.MUY_ALTA, ReglaSalida.CalidadDirecta.desdeClave("MUY_ALTA"))
    }

    @Test
    fun enElMezcladorLaCalidadDirectaNoReabre() {
        val p = ReglaSalida.plan(emptyList(), 48_000, ReglaSalida.ALTAVOZ, ReglaSalida.FrecuenciaDirecta.FIJA_384)
        assertEquals(ReglaSalida.Ruta.MEZCLADOR, p.ruta)
        org.junit.Assert.assertTrue(p.mismaSalidaQue(p.copy(calidadDirecta = ReglaSalida.CalidadDirecta.MUY_ALTA)))
    }
}
