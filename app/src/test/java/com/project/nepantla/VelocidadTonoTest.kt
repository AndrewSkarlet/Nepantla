package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Velocidad y tono (0.23.0): límites, BitPerfect, plan de salida y lo que ve Media3
class VelocidadTonoTest {
    @Test
    fun conBitPerfectNoSeAplican() {
        val pedido = AjusteTempo(1.5f, 2f)
        assertEquals(pedido, tempoVigente(pedido, bitPerfect = false))
        assertTrue(tempoVigente(pedido, bitPerfect = true).neutro)
    }

    @Test
    fun seAcotan() {
        assertEquals(AjusteTempo(2f, -12f), AjusteTempo(9f, -40f).acotado())
        assertEquals(AjusteTempo(), AjusteTempo(Float.NaN, Float.POSITIVE_INFINITY).acotado())
        assertEquals("sin decimales de más", 1.1f, AjusteTempo(1.1000001f).acotado().velocidad)
        assertFalse(AjusteTempo(semitonos = 1f).neutro)
        assertTrue("mantener el tono no cambia nada por sí solo", AjusteTempo(mantenerTono = false).neutro)
    }

    @Test
    fun loQueVeMedia3YLoQuePide() {
        assertEquals(2f, AjusteTempo(1f, 12f).factorTono, 1e-5f)
        assertEquals("como un disco", 1.5f, AjusteTempo(1.5f, 0f, mantenerTono = false).factorTono, 1e-5f)
        assertEquals(AjusteTempo(1.25f, 12f), tempoDeMedia3(1.25f, 2f))
        assertEquals(AjusteTempo(1.25f, 0f), tempoDeMedia3(1.25f, 1f))
        assertEquals("un tono imposible no rompe nada", AjusteTempo(1.25f, 0f), tempoDeMedia3(1.25f, 0f))
    }

    @Test
    fun seguirPistaPasaAlMezclador() {
        val plan = ReglaSalida.plan(48_000, ReglaSalida.ALTAVOZ).copy(frecuenciaPista = true, bitsPista = true)
        assertEquals("a 1× no se toca", plan, planConTempo(plan, AjusteTempo()))
        val p = planConTempo(plan, AjusteTempo(1.25f))
        assertFalse(p.frecuenciaPista || p.bitsPista)
        val fija = plan.copy(frecuenciaPista = false, bitsPista = false, frecuenciaFija = 96_000)
        assertEquals("una frecuencia fija la eligió la persona", fija, planConTempo(fija, AjusteTempo(1.25f)))
    }

    @Test
    fun elMenuDiceLoQueHayPuesto() {
        assertEquals("normal: sin subtítulo", null, textoResumenTempo(AjusteTempo()))
        assertEquals("1.25x", textoResumenTempo(AjusteTempo(1.25f)))
        assertEquals("−3 semitonos", textoResumenTempo(AjusteTempo(semitonos = -3f)))
        assertEquals("0.75x · +1 semitono", textoResumenTempo(AjusteTempo(0.75f, 1f)))
        assertEquals("con BitPerfect no rige nada", null, textoResumenTempo(tempoVigente(AjusteTempo(1.25f), bitPerfect = true)))
        assertEquals(listOf("+2", "−3", "0", "+0.5"), listOf(2f, -3f, 0f, 0.5f).map(::textoTono))
    }

    @Test
    fun textos() {
        assertEquals("Normal", textoSemitonos(0f))
        assertEquals("+1 semitono", textoSemitonos(1f))
        assertEquals("−3 semitonos", textoSemitonos(-3f))
        val j = org.json.JSONObject("""{"velocidad":1.25,"tono":2,"mantener_tono":true,"activo":true,"veces_tiempo_real":24.5}""")
        assertEquals("velocidad_y_tono: 1.25x · tono +2 semitonos · Signalsmith Stretch · 24.5 veces el tiempo real", textoTempo(j))
    }

    // 0.24.0: Media3 hace withSpeed() y conserva el tono publicado. En modo disco ese ya lleva la velocidad, y
    // volver a 1× dejaba el tono subido y el modo cambiado
    @Test
    fun setPlaybackSpeedDesdeFueraRespetaElModo() {
        val disco = AjusteTempo(1.25f, 0f, mantenerTono = false)
        fun soloVelocidad(actual: AjusteTempo, v: Float) = tempoDeMedia3(v, actual.factorTono, actual)
        assertEquals(AjusteTempo(1f, 0f, mantenerTono = false), soloVelocidad(disco, 1f))
        assertEquals(AjusteTempo(1.5f, 0f, mantenerTono = false), soloVelocidad(disco, 1.5f))
        assertEquals(AjusteTempo(0.8f, 2f, mantenerTono = false), soloVelocidad(disco.copy(semitonos = 2f), 0.8f))
        assertEquals(AjusteTempo(1.5f, -3f), soloVelocidad(AjusteTempo(1.25f, -3f), 1.5f))
        for (s in -12..12) for (v in listOf(0.5f, 0.75f, 1.25f, 2f)) for (mantener in listOf(true, false))
            assertEquals(AjusteTempo(1.1f, s.toFloat(), mantener), soloVelocidad(AjusteTempo(v, s.toFloat(), mantener), 1.1f))
    }

    // Si también cambia el tono, los semitonos salen según el modo, que se conserva
    @Test
    fun siCambiaElTonoCuentaElModo() {
        val disco = AjusteTempo(1.25f, 0f, mantenerTono = false)
        assertEquals("todo a lo normal", AjusteTempo(1f, 0f, mantenerTono = false), tempoDeMedia3(1f, 1f, disco))
        assertEquals("una octava sobre lo de la velocidad", AjusteTempo(1.5f, 12f, mantenerTono = false), tempoDeMedia3(1.5f, 3f, disco))
        assertEquals(AjusteTempo(1.5f, 12f), tempoDeMedia3(1.5f, 2f, AjusteTempo(1.25f)))
        assertEquals("un tono imposible no cambia el que hay", AjusteTempo(1.5f, 2f), tempoDeMedia3(1.5f, 0f, AjusteTempo(1f, 2f)))
    }

    // 0.24.0: con BitPerfect la petición se guardaba sin verse y aparecía al quitarlo
    @Test
    fun conBitPerfectMedia3NoPuedePedirla() {
        val c = androidx.media3.common.Player.COMMAND_SET_SPEED_AND_PITCH
        assertTrue(c in comandosDelReproductor(bitPerfect = false))
        assertFalse(c in comandosDelReproductor(bitPerfect = true))
        assertEquals("lo demás no cambia", comandosDelReproductor(false).filter { it != c }, comandosDelReproductor(true).toList())
    }

    @Test
    fun unPulsoMasOMenosSiempreSeMueve() {
        for (base in listOf(60.0, 96.0, 127.98, 180.0, 400.0)) {
            var v = 1f
            repeat(20) { velocidadConUnPulso(base, v, haciaArriba = true).let { n -> assertTrue("$base a $v", n > v && bpmConVelocidad(base, n) > bpmConVelocidad(base, v)); v = n } }
            assertTrue(velocidadConUnPulso(base, v, haciaArriba = false) < v)
        }
        assertEquals(VELOCIDAD_MAXIMA, velocidadConUnPulso(100.0, VELOCIDAD_MAXIMA, haciaArriba = true))
        assertEquals(VELOCIDAD_MINIMA, velocidadConUnPulso(100.0, VELOCIDAD_MINIMA, haciaArriba = false))
    }

    @Test
    fun elRitmoSaleDeLosToques() {
        var toques = emptyList<Long>()
        for (n in 0..2) toques = conToque(toques, n * 500L)
        assertNull(bpmDeToques(toques))
        toques = conToque(toques, 1_500)
        assertEquals(120.0, bpmDeToques(toques)!!, 1e-9)
        assertEquals("tras una pausa se empieza de nuevo", listOf(9_000L), conToque(toques, 9_000))
        assertNull("todos a la vez no es un ritmo", bpmDeToques(listOf(5, 5, 5, 5)))
        // Tocar cada dos pulsos, o dos por pulso, pide lo mismo
        for (veces in listOf(0.25, 0.5, 1.0, 2.0, 4.0)) assertEquals(1.1f, velocidadAlRitmo(100.0, 110.0 * veces))
        assertEquals(1f, velocidadAlRitmo(0.0, 120.0))
    }
}
