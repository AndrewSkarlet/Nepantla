package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Bloque 3 (Interfaz 0.10.0): calidad de álbumes y contenido explícito
class CalidadAlbumTest {
    private val flac16 = InfoAudio("FLAC", 16, 44_100, CategoriaCalidad.SQ)
    private val flac24 = InfoAudio("FLAC", 24, 96_000, CategoriaCalidad.HR)
    private val flac24_48 = InfoAudio("FLAC", 24, 48_000, CategoriaCalidad.HR)
    private val alac16 = InfoAudio("ALAC", 16, 44_100, CategoriaCalidad.SQ)
    private val mp3 = InfoAudio("MP3", null, 44_100, CategoriaCalidad.LOSSY)

    @Test
    fun todas_iguales_es_uniforme() {
        val c = calidadDeAlbum(listOf(flac24, flac24, flac24))
        assertEquals(CalidadAlbum.Uniforme(flac24), c)
        assertEquals("FLAC · 24-bit · 96 kHz", textoCalidadAlbum(c))
    }

    @Test
    fun sencillo_de_una_pista() {
        assertEquals(CalidadAlbum.Uniforme(mp3), calidadDeAlbum(listOf(mp3)))
        assertEquals("MP3 · 44.1 kHz", textoCalidadAlbum(calidadDeAlbum(listOf(mp3))))
    }

    @Test
    fun distinta_profundidad_es_mixta() {
        assertEquals(CalidadAlbum.Mixta, calidadDeAlbum(listOf(flac16, flac24)))
    }

    @Test
    fun distinta_frecuencia_es_mixta() {
        assertEquals(CalidadAlbum.Mixta, calidadDeAlbum(listOf(flac24, flac24_48)))
    }

    @Test
    fun distinto_codec_es_mixta_aunque_coincidan_bits_y_frecuencia() {
        assertEquals(CalidadAlbum.Mixta, calidadDeAlbum(listOf(flac16, alac16)))
        assertEquals("Mixta", textoCalidadAlbum(calidadDeAlbum(listOf(flac16, alac16))))
    }

    @Test
    fun nunca_toma_la_maxima_ni_la_primera() {
        // Primera pista HR y el resto SQ: no es "24-bit"
        assertEquals(CalidadAlbum.Mixta, calidadDeAlbum(listOf(flac24, flac16, flac16)))
    }

    @Test
    fun pista_ilegible_no_permite_afirmar_uniforme() {
        assertEquals(CalidadAlbum.Desconocida, calidadDeAlbum(listOf(flac16, null)))
        assertNull(textoCalidadAlbum(CalidadAlbum.Desconocida))
        // Pero si las que sí se leyeron ya difieren, es mixta
        assertEquals(CalidadAlbum.Mixta, calidadDeAlbum(listOf(flac16, null, flac24)))
        assertEquals(CalidadAlbum.Desconocida, calidadDeAlbum(emptyList()))
    }
}

class ContenidoExplicitoTest {
    @Test
    fun solo_explicito_cuando_el_motor_lo_reconoce() {
        assertEquals(ContenidoExplicito.Estado.EXPLICITO, ContenidoExplicito.deMotor("EXPLICITO"))
        assertEquals(ContenidoExplicito.Estado.NO_EXPLICITO, ContenidoExplicito.deMotor("NO_EXPLICITO"))
        assertEquals(ContenidoExplicito.Estado.CENSURADO, ContenidoExplicito.deMotor("CENSURADO"))
    }

    @Test
    fun sin_dato_fiable_no_se_marca() {
        for (c in listOf("SIN_ETIQUETA", "NO_RECONOCIDO", "NO_DISPONIBLE", "", null, "explicito")) {
            assertEquals("contenido=$c", ContenidoExplicito.Estado.SIN_DATO, ContenidoExplicito.deMotor(c))
        }
    }
}
