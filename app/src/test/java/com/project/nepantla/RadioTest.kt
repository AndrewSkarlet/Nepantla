package com.project.nepantla

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Las estaciones y lo que ve la pantalla. La conexión, en ConexionRadioTest
class RadioTest {
    private fun e(id: String, genero: String = "") = Estacion(id, "Estación $id", genero, Color.Red, "https://radio.example/$id")

    @Test
    fun lasDeMuestraDicenQueLoSonYTienenEnlace() {
        assertTrue(Radio.EJEMPLOS.isNotEmpty())
        assertTrue(Radio.EJEMPLOS.all { it.ejemplo && it.detalle.endsWith("· ejemplo") && enlaceDeRadio(it.enlace) == it.enlace })
        assertEquals("Jazz", e("a", "Jazz").detalle)
        assertEquals("Radio", e("a").detalle)
    }

    @Test
    fun seGuardanYSeLeenIgual() {
        val lista = Radio.EJEMPLOS + e("a", "Noticias")
        assertEquals(lista, estacionesDeTexto(estacionesATexto(lista)))
        // Borradas todas, siguen borradas: no vuelven las de muestra
        assertEquals(emptyList<Estacion>(), estacionesDeTexto(estacionesATexto(emptyList())))
        assertNull(estacionesDeTexto("no es una lista"))
    }

    @Test
    fun unaFilaDanadaNoSeLlevaLasDemas() {
        val buena = estacionesATexto(listOf(e("a"))).removeSurrounding("[", "]")
        assertEquals(listOf("a"), estacionesDeTexto("""[5, {"nombre":"sin id"}, {"id":"b","enlace":"file:///algo"}, $buena, $buena]""")?.map { it.id })
    }

    @Test
    fun elEnlaceSoloPuedeSerDeInternet() {
        assertEquals("https://radio.example/vivo", enlaceDeRadio("  radio.example/vivo "))
        assertEquals("http://radio.example:8000/;", enlaceDeRadio("http://radio.example:8000/;"))
        for (malo in listOf("", "hola", "dos palabras.com", "file:///sdcard/a.mp3", "content://media/1", "ftp://radio.example/a", "https://", "javascript://a.b"))
            assertNull(malo, enlaceDeRadio(malo))
    }

    @Test
    fun estaSonandoSoloEnVivoYConTitulo() {
        assertEquals("Una · Otra", RadioAhora(EstadoRadio.EN_VIVO, " Una · Otra ").sonando)
        assertNull(RadioAhora(EstadoRadio.EN_VIVO, null).sonando)
        assertNull(RadioAhora(EstadoRadio.EN_VIVO, "  ").sonando)
        assertNull(RadioAhora(EstadoRadio.CONECTANDO, "Una").sonando)
        assertNull(RadioAhora(EstadoRadio.DETENIDA, "Una").sonando)
    }

    @Test
    fun cadaPantallaVeSoloLoDeSuEstacion() {
        val ahora = RadioAhora(EstadoRadio.EN_VIVO, "Una", estacion = e("a"))
        // La misma aunque se le cambiara el nombre
        assertEquals(ahora, ahora.de(e("a").copy(nombre = "Otro nombre")))
        assertEquals(RadioAhora(), ahora.de(e("b")))
        assertEquals(RadioAhora(), RadioAhora().de(e("b")))
    }

    @Test
    fun elBotonDetieneSoloSiEstaActiva() {
        assertEquals(listOf(EstadoRadio.CONECTANDO, EstadoRadio.EN_VIVO), EstadoRadio.entries.filter { it.activa })
        assertEquals("No se pudo conectar", EstadoRadio.SIN_CONEXION.texto)
    }

    @Test
    fun anteriorYSiguienteDanLaVuelta() {
        val lista = listOf(e("a"), e("b"), e("c"))
        val (a, b, c) = lista
        assertEquals(b, estacionVecina(lista, a, 1))
        assertEquals(a, estacionVecina(lista, c, 1))
        assertEquals(c, estacionVecina(lista, a, -1))
        assertEquals(b, estacionVecina(lista, a.copy(nombre = "Editada"), 1))
        assertEquals(a, estacionVecina(listOf(b), a, 1)) // ya no está en la lista
    }

    @Test
    fun losGenerosSonLosDeLasEstaciones() {
        assertEquals(listOf("Jazz", "Rock"), generosDe(listOf(e("a", "Jazz"), e("b", " jazz "), e("c"), e("d", "Rock"))))
        assertEquals(colorDeEstacion("Mi radio"), colorDeEstacion(" mi radio"))
    }

    @Test
    fun sinMotorNoSuena() {
        assertFalse(Radio.fuente.disponible)
        Radio.fuente.escuchar(Radio.EJEMPLOS.first())
        assertEquals(RadioAhora(), Radio.fuente.ahora.value)
    }
}
