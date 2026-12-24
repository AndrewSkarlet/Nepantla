package com.project.nepantla

import com.project.nepantla.MedidorConsumo.Estado
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Medidor de consumo (motor/dsp-64, bloque 0)
class MedidorConsumoTest {
    private var ahora = 0L
    private var pedida: Long? = null
    private val hechas = mutableListOf<Medicion>()
    // Gasta 10 ms de CPU y 12 µAh por segundo
    private val m = MedidorConsumo(
        muestra = { MuestraConsumo(ahora, ahora / 100, 3_000_000 - ahora * 12 / 1000, 80, mapOf("motor" to ahora / 200)) },
        programar = { pedida = ahora + it }, cancelar = { pedida = null }, reloj = { 77 }, alTerminar = { hechas += it }
    )

    private fun pasar(ms: Long) {
        val hasta = ahora + ms
        while (pedida?.let { it <= hasta } == true) { ahora = pedida!!; pedida = null; m.alarma() }
        ahora = hasta
    }

    private fun midiendo() {
        m.suena(true)
        m.preparar(pantalla = true, cargando = false)
        m.pantalla(false)
        pasar(ASENTAR_MS)
        assertEquals(Estado.MIDIENDO, m.estado)
    }

    @Test fun `empieza un minuto despues de apagar la pantalla y termina sola en una hora`() {
        m.suena(true)
        m.preparar(pantalla = true, cargando = false)
        pasar(600_000)
        assertEquals("con la pantalla encendida no mide", Estado.ESPERANDO, m.estado)
        m.pantalla(false)
        pasar(ASENTAR_MS - 1)
        assertEquals(Estado.ASENTANDO, m.estado)
        pasar(1 + DURACION_MEDICION_MS)
        assertEquals(Estado.APAGADO, m.estado)
        val r = hechas.single()
        assertEquals(FinMedicion.COMPLETA, r.fin)
        assertEquals("el minuto de asentar no cuenta", DURACION_MEDICION_MS, r.duracionMs)
        assertEquals(36.0, r.cpuPorHoraS, 1e-9)
        assertEquals(43.2, r.miliamperios!!, 1e-9)
        assertEquals("CPU 36.0 s por hora · batería 43.2 mA · 60 min", textoMedicion(r))
        assertEquals("motor 18.0 · lo demás 18.0", textoHilos(r))
        m.pantalla(true)
        assertEquals("ya terminada, encender la pantalla no hace otra", 1, hechas.size)
    }

    @Test fun `la pantalla, el cargador y la pausa la terminan, y se dice cual`() {
        for ((fin, estorbar) in listOf<Pair<FinMedicion, () -> Unit>>(
            FinMedicion.PANTALLA to { m.pantalla(true) }, FinMedicion.CARGANDO to { m.cargando(true) }, FinMedicion.PAUSA to { m.suena(false) },
            FinMedicion.A_MANO to { m.detener() }
        )) {
            hechas.clear()
            midiendo()
            pasar(20 * 60_000)
            estorbar()
            assertEquals(fin, hechas.single().fin)
            assertEquals(20 * 60_000L, hechas.single().duracionMs)
            assertEquals(Estado.APAGADO, m.estado)
            assertNull("sin alarmas pendientes", pedida)
        }
    }

    @Test fun `una muy corta no se guarda y sigue preparada`() {
        midiendo()
        pasar(MEDICION_MINIMA_MS - 1)
        m.pantalla(true)
        assertTrue(hechas.isEmpty())
        assertTrue(m.demasiadoCorta)
        assertEquals(Estado.ESPERANDO, m.estado)
        m.pantalla(false)
        pasar(ASENTAR_MS + DURACION_MEDICION_MS)
        assertEquals(FinMedicion.COMPLETA, hechas.single().fin)
    }

    @Test fun `cargando no empieza, y un estorbo antes del minuto lo vuelve a contar`() {
        m.suena(true)
        m.preparar(pantalla = false, cargando = true)
        pasar(ASENTAR_MS * 2)
        assertEquals(Estado.ESPERANDO, m.estado)
        m.cargando(false)
        pasar(ASENTAR_MS / 2)
        m.suena(false); m.suena(true)
        pasar(ASENTAR_MS / 2)
        assertEquals(Estado.ASENTANDO, m.estado)
        pasar(ASENTAR_MS / 2)
        assertEquals(Estado.MIDIENDO, m.estado)
    }

    @Test fun `sin contador de carga no hay dato, nunca cero`() {
        val a = MuestraConsumo(0, 0, null, null)
        val b = MuestraConsumo(3_600_000, 1_000, null, null)
        assertNull(medicionEntre(a, b, FinMedicion.COMPLETA, 0).miliamperios)
        assertNull("si la carga subió, algo cargó", medicionEntre(a.copy(cargaUah = 10), b.copy(cargaUah = 20), FinMedicion.COMPLETA, 0).cargaUah)
        assertTrue(textoMedicion(medicionEntre(a, b, FinMedicion.COMPLETA, 0)).contains("batería $SIN_MEDIDA"))
    }

    @Test fun `se guarda y se lee igual`() {
        val r = Medicion(5, 3_600_000, 1_234, null, 80, null, mapOf("a (b)" to 7L), FinMedicion.PANTALLA, "motor 0.31.0", listOf("Salida: AAudio"))
        assertEquals(r, Medicion.leer(JSONObject(r.aJson().toString())))
        val conCarga = r.copy(cargaUah = 43_000, nivelFin = 78)
        assertEquals(conCarga, Medicion.leer(JSONObject(conCarga.aJson().toString())))
        assertNull(Medicion.leer(JSONObject("{}")))
        assertNull(Medicion.leer(null))
    }

    @Test fun `la CPU de un hilo, aunque su nombre lleve parentesis`() {
        val stat = "123 (nepantla (motor) 1) S 1 2 3 4 5 6 7 8 9 10 250 50 0 0 20 0 60 0 999"
        assertEquals("nepantla (motor) 1" to 300L, leerStatDeHilo(stat))
        assertNull(leerStatDeHilo("123 sin nombre"))
        assertNull(leerStatDeHilo("123 (a) S 1"))
    }
}
