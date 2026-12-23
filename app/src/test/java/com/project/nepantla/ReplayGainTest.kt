package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Nepantla 0.12.0 · bloque 4: ReplayGain del lado de la app (la decisión y la ganancia
// viven en Core: motor/src/replaygain.rs y sus pruebas)
class ReplayGainTest {
    // 0.19.0 #5: un análisis parcial (archivo cortado) no se guarda en la base
    @Test
    fun analisis_parcial_no_se_guarda() {
        val completo = JSONObject().put("lufs", -14.0).put("parcial", false).put("frames_obtenidos", 96000).put("frames_esperados", 96000)
        val parcial = JSONObject().put("lufs", -14.0).put("parcial", true).put("frames_obtenidos", 48000).put("frames_esperados", 96000)
        assertTrue(analisisGuardable(completo))
        assertFalse(analisisGuardable(parcial))
        // Un motor anterior no mandaba el campo: se guarda como antes
        assertTrue(analisisGuardable(JSONObject().put("lufs", -14.0)))
    }

    @Test
    fun peticion_lleva_modo_preamp_referencia_y_analisis() {
        val analisis = JSONObject().put("pista_lufs", -12.5)
        val j = JSONObject(peticionGanancia(ModoRg.PISTA, 2.5, -16.0, analisis))
        assertEquals("PISTA", j.getString("modo"))
        assertEquals(2.5, j.getDouble("preamp_db"), 1e-9)
        assertEquals(-16.0, j.getDouble("referencia_lufs"), 1e-9)
        assertEquals(-12.5, j.getJSONObject("analisis").getDouble("pista_lufs"), 1e-9)
    }

    @Test
    fun peticion_sin_analisis_y_preamp_acotado() {
        val j = JSONObject(peticionGanancia(ModoRg.ALBUM, 9.0, -18.0, null))
        assertEquals("ALBUM", j.getString("modo"))
        assertEquals(PREAMP_RG_MAX, j.getDouble("preamp_db"), 1e-9)
        assertFalse(j.has("analisis"))
        assertEquals(PREAMP_RG_MIN, JSONObject(peticionGanancia(ModoRg.APAGADO, -20.0, -18.0, null)).getDouble("preamp_db"), 1e-9)
    }

    @Test
    fun modo_desconocido_vuelve_a_album() {
        assertEquals(ModoRg.ALBUM, ModoRg.desdeClave(null))
        assertEquals(ModoRg.ALBUM, ModoRg.desdeClave("RARO"))
        assertEquals(ModoRg.APAGADO, ModoRg.desdeClave("APAGADO"))
    }

    @Test
    fun sonoridad_de_album_es_media_de_potencia_por_duracion() {
        // Dos pistas iguales: la misma sonoridad
        assertEquals(-14.0, sonoridadAlbum(listOf(-14.0 to 1000L, -14.0 to 3000L))!!, 1e-9)
        // −10 y −20 LUFS con la misma duración: 10·log10((0.1 + 0.01)/2) ≈ −12.596
        assertEquals(-12.596, sonoridadAlbum(listOf(-10.0 to 1000L, -20.0 to 1000L))!!, 1e-3)
        // La pista larga pesa más
        val larga = sonoridadAlbum(listOf(-10.0 to 9000L, -20.0 to 1000L))!!
        assertTrue(larga > -11.0)
        assertNull(sonoridadAlbum(emptyList()))
        assertNull(sonoridadAlbum(listOf(-10.0 to 0L)))
    }

    @Test
    fun texto_de_la_ganancia_por_origen() {
        fun g(origen: String, db: Double = 0.0, limitada: Boolean = false, etiquetas: Boolean = false) =
            JSONObject().put("origen", origen).put("ganancia_db", db)
                .put("limitada_por_pico", limitada).put("tiene_etiquetas", etiquetas)
        assertEquals("−6.20 dB · etiqueta de álbum", textoGanancia(g("ETIQUETA_ALBUM", -6.2)))
        assertEquals("+1.50 dB · etiqueta de pista (limitada por el pico)", textoGanancia(g("ETIQUETA_PISTA", 1.5, true)))
        assertEquals("−5.00 dB · análisis de pista", textoGanancia(g("ANALISIS_PISTA", -5.0)))
        assertEquals("Ninguna: sin etiquetas (se analiza en segundo plano)", textoGanancia(g("NINGUNO")))
        assertEquals("Apagado", textoGanancia(g("APAGADO")))
        assertEquals("Sin datos (sesión sin ReplayGain)", textoGanancia(null))
    }

    @Test
    fun activa_solo_con_ganancia_de_etiqueta_o_analisis() {
        assertTrue(gananciaActiva(JSONObject().put("origen", "ETIQUETA_ALBUM")))
        assertTrue(gananciaActiva(JSONObject().put("origen", "ANALISIS_ALBUM")))
        assertFalse(gananciaActiva(JSONObject().put("origen", "NINGUNO")))
        assertFalse(gananciaActiva(JSONObject().put("origen", "APAGADO")))
        assertFalse(gananciaActiva(null))
    }

    @Test
    fun la_pildora_indica_rg_cuando_esta_activo() {
        assertEquals("BitPerfect · 24 bits / 96 kHz · RG", unirPildora("BitPerfect", "24 bits / 96 kHz", true))
        assertEquals("BitPerfect · 24 bits / 96 kHz", unirPildora("BitPerfect", "24 bits / 96 kHz", false))
        assertEquals("FLAC · RG", unirPildora("FLAC", "", true))
    }

    // 0.28.0: la medida es de un archivo con cierto tamaño y fecha; antes valía para siempre por su id
    @Test
    fun la_medida_de_un_archivo_que_cambio_ya_no_vale() {
        fun fila(tamano: Long, modificado: Long, origen: OrigenArchivo = OrigenArchivo.MEDIASTORE) = FilaArchivo(
            1, origen, null, null, null, null, null, "a.flac", tamano, modificado, 0, true, false, "A", "Ana", "Álbum", null, 0, 1, 0, null, 1_000
        )
        val m = Sonoridad.Medida(-14.0, 0.9, 1_000, null, 1, fecha = 2_000_000, tamano = 100, modificado = 1_000)
        assertTrue(medidaVigente(m, fila(100, 1_000)))
        assertFalse(medidaVigente(m, fila(101, 1_000)))
        assertFalse("reemplazado por otro más viejo", medidaVigente(m, fila(100, 900)))
        // Medidas de antes, sin tamaño: por la fecha (MediaStore en segundos, las carpetas en ms)
        val vieja = m.copy(tamano = 0, modificado = 0)
        assertTrue(medidaVigente(vieja, fila(100, 1_999)))
        assertFalse(medidaVigente(vieja, fila(100, 2_001)))
        assertTrue(medidaVigente(vieja, fila(100, 1_999_999, OrigenArchivo.CARPETA)))
        assertFalse(medidaVigente(vieja, fila(100, 2_000_001, OrigenArchivo.CARPETA)))
    }
}
