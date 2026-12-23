package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.28.0: el informe de 30 canciones para comparar BPM y tonalidad
class InformeMusicalTest {
    private fun t(s: String) = Tonalidad.deTexto(s)!!

    @Test
    fun elige_las_que_mas_escuchas_y_otras_de_toda_la_biblioteca() {
        val canciones = (1L..300L).map { cancion(it, "T$it", "Artista ${it % 60}", "Álbum") }
        // 10 del mismo artista muy escuchadas, y otras 40
        val veces = (1..10).associate { it * 60L - 59 + 0L to 100 - it }.filterKeys { it <= 300 } + (61L..100L).associateWith { 5 }
        val l = elegirParaInforme(canciones, veces)
        assertEquals(30, l.size)
        assertEquals("sin repetir", 30, l.map { it.id }.toSet().size)
        assertEquals(20, l.count { (veces[it.id] ?: 0) > 0 && it in l.take(20) })
        assertTrue("dos por artista", l.take(20).groupBy { it.artista }.values.all { it.size <= 2 })
        assertEquals("las mismas cada vez", l, elegirParaInforme(canciones, veces))
        // Sin historial, todas repartidas; con una biblioteca chica, las que haya
        assertEquals(30, elegirParaInforme(canciones, emptyMap()).map { it.id }.toSet().size)
        assertEquals(4, elegirParaInforme(canciones.take(4), mapOf(2L to 1)).size)
        assertTrue(elegirParaInforme(emptyList(), emptyMap()).isEmpty())
    }

    @Test
    fun acertar_el_bpm_y_la_tonalidad() {
        assertEquals(Coincide.SI, comparaBpm(123.0, 120.0))
        assertEquals(Coincide.OCTAVA, comparaBpm(60.5, 120.0))
        assertEquals(Coincide.OCTAVA, comparaBpm(174.0, 87.0))
        assertEquals(Coincide.NO, comparaBpm(90.0, 120.0))
        assertEquals(Coincide.SI, comparaTonalidad(t("Am"), t("8A")))
        assertEquals("relativa", Coincide.CERCA, comparaTonalidad(t("C"), t("Am")))
        assertEquals("quinta", Coincide.CERCA, comparaTonalidad(t("Em"), t("Am")))
        assertEquals(Coincide.NO, comparaTonalidad(t("Eb"), t("Am")))
    }

    @Test
    fun la_hoja_y_el_resumen() {
        fun fila(id: Long, bpm: Deteccion<Double>?, tono: Deteccion<Tonalidad>?, real: CorreccionMusical = CorreccionMusical(), estado: RevisionArchivo? = RevisionArchivo(EstadoArchivo.BIEN)) =
            FilaInforme(cancion(id, "Uno, \"dos\"", "Ñu", "Álbum"), "FLAC", bpm, tono, 0.734, -9.51, 7.0, real, estado)
        val filas = listOf(
            fila(1, Deteccion(119.96, 0.42, 120.0, "stratum-dsp 2.2.0"), Deteccion(t("C"), 0.61, t("Am"), "stratum-dsp 2.2.0")),
            fila(2, Deteccion(64.0, 0.2, 90.0, "x"), Deteccion(t("Am"), 0.5, null, "x"), CorreccionMusical(128.0, t("Am"))),
            fila(3, Deteccion(100.0, 0.2, null, "x"), null),
            fila(4, null, null, estado = RevisionArchivo(EstadoArchivo.DANADO, MotivoDano.NO_ABRE))
        )
        val l = informeCsv(filas).trimEnd().lines()
        assertEquals(5, l.size)
        assertTrue(l[0].endsWith("BPM real,Tonalidad real,Nota"))
        assertEquals("1,\"Uno, \"\"dos\"\"\",Ñu,0:00,FLAC,120.0,42%,120.0,sí,C,8B,61%,Am,cerca,0.73,-9.5,7.0,,,", l[1])
        assertTrue("lo corregido sale como real", l[2].endsWith("128.0,Am,"))
        assertTrue(l[4].endsWith(",,No se puede abrir"))
        val r = resumenDelInforme(filas).lines()
        assertTrue(r[0], r[0].startsWith("4 canciones · stratum-dsp 2.2.0"))
        assertEquals("lo corregido manda sobre la etiqueta", "BPM (±4 %): 1 de 2 bien, 1 doble o mitad, 0 mal", r[1])
        assertEquals("Tonalidad: 1 de 2 bien, 1 cerca, 0 mal", r[2])
        assertTrue(resumenDelInforme(emptyList()).contains("ninguna trae con qué comparar"))
    }
}
