package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.28.0: qué BPM y tonalidad mandan, lo corregido a mano, y las canciones parecidas
class ParecidasTest {
    private fun t(s: String) = Tonalidad.deTexto(s)!!
    private fun <T> d(v: T, c: Double = 0.8) = Dato(v, c, OrigenDato.DETECTADO)
    private fun musica(bpm: Double?, tono: String?, energia: Double?, c: Double = 0.8) = PerfilMusical(bpm?.let { d(it, c) }, tono?.let { d(t(it), c) }, energia)
    private fun de(id: Long, m: PerfilMusical, generos: Set<String> = emptySet(), veces: Int = 0, meses: Set<String> = emptySet(), titulo: String = "T$id", artista: String = "A$id") =
        DatosParecido(cancion(id, titulo, artista, "Álbum"), m, generos, veces, meses)
    private fun ids(l: List<Parecida>) = l.map { it.cancion.id }

    @Test
    fun manda_lo_escrito_a_mano_luego_la_etiqueta_y_luego_lo_detectado() {
        val bpm = "64.0;0.4;128;stratum-dsp 2.2.0"
        val tono = "Am;0.65;;stratum-dsp 2.2.0"
        val p = perfilMusical(null, bpm, tono, "0.7")
        assertEquals(Dato(128.0, 0.9, OrigenDato.ETIQUETA), p.bpm)
        assertEquals(Dato(t("Am"), 0.65, OrigenDato.DETECTADO), p.tonalidad)
        assertEquals(0.7, p.energia!!, 0.0)
        val c = perfilMusical(CorreccionMusical(127.5, t("C")), bpm, tono, "")
        assertEquals(Dato(127.5, 1.0, OrigenDato.MANO), c.bpm)
        assertEquals(Dato(t("C"), 1.0, OrigenDato.MANO), c.tonalidad)
        assertNull(c.energia)
        assertEquals(PerfilMusical(), perfilMusical(null, null, ";;;", null))
        // Vale aunque la canción no esté analizada
        assertEquals(OrigenDato.MANO, perfilMusical(CorreccionMusical(bpm = 90.0), null, null, null).bpm?.origen)
    }

    @Test
    fun las_correcciones_se_escriben_y_se_leen_igual() {
        for (c in listOf(CorreccionMusical(127.98, t("F#m")), CorreccionMusical(bpm = 90.0), CorreccionMusical(tonalidad = t("Bb")))) {
            assertEquals(c, CorreccionesMusicales.leer(CorreccionesMusicales.escribir(c)))
        }
        assertTrue(CorreccionesMusicales.leer(null).vacia && CorreccionesMusicales.leer("9999;zz").vacia)
        assertEquals(127.98, leerBpmEscrito(" 127,98 ")!!, 0.0)
        for (malo in listOf("", "rápido", "5", "900")) assertNull(malo, leerBpmEscrito(malo))
        assertEquals(listOf("128", "127.5"), listOf(textoBpm(128.0), textoBpm(127.52)))
    }

    @Test
    fun el_doble_y_la_mitad_del_bpm() {
        // Con el campo vacío parte del que vale hoy; si ya se escribió algo, de eso
        assertEquals(87.0, bpmPorVeces("", 174.0, 0.5)!!, 0.0)
        assertEquals(120.0, bpmPorVeces("60", 174.0, 2.0)!!, 0.0)
        assertEquals(63.75, bpmPorVeces(" 127,5 ", null, 0.5)!!, 0.0)
        // Nada de dónde partir, algo mal escrito, o un resultado fuera de 20 a 400
        assertNull(bpmPorVeces("", null, 2.0))
        assertNull(bpmPorVeces("rápido", 120.0, 2.0))
        assertNull(bpmPorVeces("", 210.0, 2.0))
        assertNull(bpmPorVeces("38", null, 0.5))
    }

    @Test
    fun cada_rasgo_ordena_por_su_lado() {
        val yo = de(1, musica(120.0, "Am", 0.6), setOf("rock"))
        val igual = de(2, musica(121.0, "Am", 0.6), setOf("rock"))
        val otroRitmo = de(3, musica(95.0, "Am", 0.6), setOf("rock"))
        val choca = de(4, musica(121.0, "Eb", 0.6), setOf("rock"))
        val tranquila = de(5, musica(121.0, "Am", 0.1), setOf("rock"))
        val otroGenero = de(6, musica(121.0, "Am", 0.6), setOf("bolero"))
        val nada = de(7, PerfilMusical())
        val r = parecidas(yo, listOf(nada, otroGenero, tranquila, choca, otroRitmo, igual, yo))
        assertEquals(2L, r.first().cancion.id)
        assertTrue("sin la propia", 1L !in ids(r))
        assertEquals("sin datos, la última", 7L, r.last().cancion.id)
        assertTrue(r.all { it.puntos in 0.0..1.0 } && r.first().puntos > 0.95)
        assertEquals(0.0, r.first { it.cancion.id == 4L }.rasgos.getValue(RasgoParecido.TONALIDAD), 0.0)
        assertTrue("dice en qué se parece, y solo lo que se comparó", r.last().rasgos.isEmpty() && RasgoParecido.HISTORIAL !in r.first().rasgos)
    }

    @Test
    fun el_doble_y_la_mitad_son_casi_el_mismo_ritmo() {
        assertEquals(1.0, parecidoBpm(120.0, 120.0), 1e-9)
        assertEquals(0.8, parecidoBpm(120.0, 60.0), 1e-9)
        assertEquals(0.8, parecidoBpm(60.0, 120.0), 1e-9)
        assertTrue(parecidoBpm(120.0, 126.0) in 0.4..0.8)
        assertEquals(0.0, parecidoBpm(120.0, 90.0), 1e-9)
    }

    @Test
    fun una_deteccion_dudosa_pesa_menos() {
        fun lista(confianza: Double) = parecidas(
            de(1, musica(120.0, null, 0.6, confianza)),
            listOf(de(2, musica(120.0, null, 0.4, confianza)), de(3, musica(95.0, null, 0.6, confianza)))
        )
        assertEquals("seguro: manda el ritmo", 2L, ids(lista(1.0)).first())
        assertEquals("dudoso: manda la energía", 3L, ids(lista(0.1)).first())
    }

    @Test
    fun el_historial_desempata() {
        val m = musica(120.0, "Am", 0.6)
        val r = parecidas(
            de(1, m, veces = 5, meses = setOf("2026-11")),
            listOf(de(2, m), de(3, m, veces = 40, meses = setOf("2026-01")), de(4, m, veces = 40, meses = setOf("2026-11")))
        )
        assertEquals(listOf(4L, 3L, 2L), ids(r))
        // Solo con historial no hay de qué decir que se parecen
        assertTrue(parecidas(de(1, PerfilMusical(), veces = 5), listOf(de(2, m, veces = 9))).isEmpty())
    }

    @Test
    fun ni_la_misma_en_otro_disco_ni_un_artista_que_lo_llena_todo() {
        val m = musica(120.0, "Am", 0.6)
        val yo = de(1, m, titulo = "Tímida", artista = "Ana")
        val r = parecidas(yo, listOf(
            de(2, m, titulo = "TIMIDA", artista = "ana"),
            de(3, m, titulo = "a", artista = "Luz"), de(4, m, titulo = "b", artista = "Luz"), de(5, m, titulo = "c", artista = "Luz"),
            de(6, m, titulo = "d", artista = "Sol"), de(7, m, titulo = "D", artista = "Sol")
        ), porArtista = 2)
        assertEquals(listOf(3L, 4L, 6L), ids(r))
        assertEquals(1, parecidas(yo, listOf(de(3, m), de(4, m)), limite = 1).size)
    }
}
