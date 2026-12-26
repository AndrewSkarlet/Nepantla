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
    fun de_fabrica_es_automatico() {
        assertEquals(ModoRg.AUTOMATICO, ModoRg.desdeClave(null))
        assertEquals(ModoRg.AUTOMATICO, ModoRg.desdeClave("RARO"))
        assertEquals(ModoRg.ALBUM, ModoRg.desdeClave("ALBUM"))
        assertEquals(ModoRg.PISTA, ModoRg.desdeClave("PISTA"))
        assertEquals(ModoRg.APAGADO, ModoRg.desdeClave("APAGADO"))
    }

    @Test
    fun a_core_nunca_le_llega_automatico() {
        // No lo conoce. Sin fila de donde deducirlo (la radio), por canción
        assertEquals("PISTA", JSONObject(peticionGanancia(ModoRg.AUTOMATICO, 0.0, -18.0, null)).getString("modo"))
    }

    // «A3» = la pista 3 del álbum A; «-» = sin álbum
    private fun modos(fila: String, aleatorio: Boolean = false): String {
        val l = fila.split(' ').map { if (it == "-") null else LugarEnAlbum(it.take(1), it.drop(1).toInt()) }
        return l.indices.joinToString("") { i -> modoAutomatico(aleatorio, l.size, i) { l[it] }.name.take(1) }
    }

    @Test
    fun automatico_por_album_en_un_disco_y_por_cancion_al_mezclar() {
        assertEquals("AAAA", modos("A1 A2 A3 A4"))
        assertEquals("Disco 1 y disco 2", "AAAA", modos("A1001 A1002 A2001 A2002"))
        assertEquals("Faltan pistas en el teléfono", "AAA", modos("A2 A5 A9"))
        assertEquals("Dos discos seguidos", "AAAAAA", modos("A1 A2 A3 B1 B2 B3"))
        assertEquals("Una agregada en medio", "AAAPAAA", modos("A1 A2 A3 B7 A4 A5 A6"))
        assertEquals("Un disco de dos", "AA", modos("A1 A2"))
        assertEquals("Lista variada", "PPPP", modos("A1 B4 C2 D9"))
        assertEquals("Dos seguidas en una lista variada", "PPPP", modos("B4 A1 A2 C3"))
        assertEquals("Un álbum en otro orden", "PPPP", modos("A3 A1 A4 A2"))
        assertEquals("Con aleatorio, aunque salgan en orden", "PPP", modos("A1 A2 A3", aleatorio = true))
        assertEquals("Una suelta", "P", modos("A1"))
        assertEquals("Una carpeta sin etiquetas: mismo «álbum», sin número", "PPP", modos("A0 A0 A0"))
        assertEquals("PPP", modos("- - -"))
        assertEquals(ModoRg.PISTA, modoAutomatico(false, 0, -1) { null })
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
