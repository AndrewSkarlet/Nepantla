package com.project.nepantla

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Velocidad y tono, cambio de canción y volumen parejo por lista. Que se oigan, y el cambio de una lista a otra, hay que probarlo en
// un teléfono
class SonidoDeListaTest {
    private val propio = SonidoDeLista(AjusteTempo(1.25f, -2f, false), crossfadeS = 0, modoRg = ModoRg.APAGADO)

    @After
    fun comoEstaba() {
        AjustesAudio.alCambiarTempoDeLista = null
        AjustesAudio.fijarSonidoDeLista(null, SonidoDeLista.GENERAL)
        AjustesAudio.fijarBitPerfect(false)
        AjustesAudio.cambiarTempo(AjusteTempo())
        AjustesAudio.cambiarCrossfade(segundos = 0)
        AjustesAudio.cambiarModoRg(ModoRg.AUTOMATICO)
    }

    @Test
    fun loGuardadoVuelveIgual() {
        val todos = mapOf("Correr" to propio, "Con \"comillas\" ñ" to SonidoDeLista(crossfadeS = 7), "Solo tono" to SonidoDeLista(tempo = AjusteTempo(semitonos = 3f)))
        assertEquals(todos, leerSonidos(escribirSonidos(todos)))
        for (v in 50..200) (v / 100f).let { assertEquals(it, leerSonidos(escribirSonidos(mapOf("a" to SonidoDeLista(AjusteTempo(it)))))["a"]?.tempo?.velocidad) }
    }

    // Puede venir de un respaldo dañado o de otra versión
    @Test
    fun loQueNoSeEntiendeUsaElGeneral() {
        assertTrue(leerSonidos(null).isEmpty())
        assertTrue(leerSonidos("no es json").isEmpty())
        assertTrue(leerSonidos("""{"a":5,"b":{},"c":{"volumen_parejo":"OTRO","mezcla_s":"x","tempo":1}}""").isEmpty())
        assertEquals(
            mapOf("a" to SonidoDeLista(AjusteTempo(VELOCIDAD_MAXIMA, -12f), CROSSFADE_MAXIMO_S)),
            leerSonidos("""{"a":{"tempo":{"velocidad":900,"semitonos":-80},"mezcla_s":99}}""")
        )
    }

    @Test
    fun sigueALaListaYSeVaConElla() {
        val prefs = PrefsEnMemoria()
        val c = Colecciones(prefs)
        var avisos = 0
        c.alCambiarSonido = { avisos++ }
        c.crearLista("Correr")
        c.fijarSonido("Correr", propio)
        c.fijarSonido("Correr", propio)
        assertEquals("solo avisa si cambia", 1, avisos)
        assertEquals(propio, Colecciones(prefs).sonido("Correr"))

        c.renombrarLista("Correr", "Trotar")
        assertEquals(mapOf("Trotar" to propio), Colecciones(prefs).sonidos)
        // Guardar sin cambiar el nombre no lo pierde
        c.renombrarLista("Trotar", "Trotar")
        assertEquals(propio, c.sonido("Trotar"))

        c.borrarLista("Trotar")
        assertTrue(Colecciones(prefs).sonidos.isEmpty())
    }

    @Test
    fun simpleQuitaLoPropio() {
        assertEquals(propio, sonidoAlGuardar(avanzada = true, elegido = propio))
        assertEquals(SonidoDeLista.GENERAL, sonidoAlGuardar(avanzada = false, elegido = propio))
    }

    @Test
    fun rigeLoDeLaListaYAlSalirVuelveElGeneral() {
        val general = AjusteTempo(velocidad = 0.9f)
        AjustesAudio.cambiarTempo(general)
        AjustesAudio.cambiarCrossfade(segundos = 5)
        AjustesAudio.fijarSonidoDeLista("Correr", propio)
        assertEquals(propio.tempo, AjustesAudio.tempo)
        assertEquals(0, AjustesAudio.crossfadeMs)
        assertEquals(ModoRg.APAGADO, AjustesAudio.modoRgDe(propio))
        // Lo que la lista no cambia sigue siendo lo general
        AjustesAudio.fijarSonidoDeLista("Otra", SonidoDeLista(crossfadeS = 3))
        assertEquals(general, AjustesAudio.tempo)
        assertEquals(3000, AjustesAudio.crossfadeMs)
        assertEquals(ModoRg.AUTOMATICO, AjustesAudio.modoRgDe(SonidoDeLista(crossfadeS = 3)))

        AjustesAudio.fijarSonidoDeLista(null, SonidoDeLista.GENERAL)
        assertEquals(general, AjustesAudio.tempo)
        assertEquals(5000, AjustesAudio.crossfadeMs)
        assertEquals(5, AjustesAudio.crossfadeS)
    }

    @Test
    fun conBitPerfectNoAlteraLaMusica() {
        AjustesAudio.fijarSonidoDeLista("Correr", propio.copy(crossfadeS = 8, modoRg = ModoRg.PISTA))
        AjustesAudio.fijarBitPerfect(true)
        assertTrue(AjustesAudio.tempo.neutro)
        assertTrue(AjustesAudio.tempoDe(propio).neutro)
        assertEquals(0, AjustesAudio.crossfadeMs)
        assertEquals(ModoRg.APAGADO, AjustesAudio.modoRgDe(SonidoDeLista(modoRg = ModoRg.PISTA)))
        AjustesAudio.fijarBitPerfect(false)
        assertEquals(propio.tempo, AjustesAudio.tempo)
    }

    // En la hoja del reproductor, o desde los audífonos, con una lista que tiene la suya
    @Test
    fun moverLaVelocidadCambiaLaDeLaListaYNoLaGeneral() {
        var pedido: Pair<String, AjusteTempo>? = null
        AjustesAudio.alCambiarTempoDeLista = { l, t -> pedido = l to t }
        AjustesAudio.fijarSonidoDeLista("Correr", propio)
        AjustesAudio.cambiarTempo(AjusteTempo(1.5f))
        assertEquals("Correr" to AjusteTempo(1.5f), pedido)
        assertEquals(AjusteTempo(), AjustesAudio.tempoPedido)
        // Sin velocidad propia, se mueve la general
        pedido = null
        AjustesAudio.fijarSonidoDeLista("Otra", SonidoDeLista(crossfadeS = 3))
        AjustesAudio.cambiarTempo(AjusteTempo(1.5f))
        assertNull(pedido)
        assertEquals(AjusteTempo(1.5f), AjustesAudio.tempoPedido)
    }

    // Si suenan igual, las canciones se encadenan sin cortes
    @Test
    fun cuandoSuenanALaMismaVelocidad() {
        assertTrue(mismoTempo(AjusteTempo(mantenerTono = false), AjusteTempo()))
        assertTrue(mismoTempo(AjusteTempo(1.1f), AjusteTempo(1.1f)))
        assertFalse(mismoTempo(AjusteTempo(1.1f), AjusteTempo()))
        assertFalse(mismoTempo(AjusteTempo(1.1f, mantenerTono = false), AjusteTempo(1.1f)))
    }

    @Test
    fun loQueDiceCadaFila() {
        assertEquals(listOf(USAR_EL_GENERAL, "Normal", "1.25x · −2 semitonos"), listOf(null, AjusteTempo(), propio.tempo).map(::textoTempoDeLista))
        assertEquals(listOf(USAR_EL_GENERAL, "Sin pausas", "Mezclar · 6 s"), listOf(null, 0, 6).map(::textoMezclaDeLista))
        assertEquals(listOf(USAR_EL_GENERAL, "Por canción", "Desactivado"), listOf(null, ModoRg.PISTA, ModoRg.APAGADO).map(::textoVolumenDeLista))
    }
}
