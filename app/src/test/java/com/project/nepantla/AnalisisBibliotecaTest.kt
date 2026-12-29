package com.project.nepantla

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 0.28.0: lo analizado de cada canción, con el SQL real
class AnalisisBibliotecaTest {
    private val base = BaseSqlPrueba()
    private val tablas = TablasBiblioteca(base)

    @After fun cerrar() = base.close()

    private fun fila(id: Long, nombre: String = "t$id.flac", tamano: Long = 100 + id, modificado: Long = 5, agregado: Long = id) = FilaArchivo(
        id, OrigenArchivo.MEDIASTORE, null, "/m/$nombre", "external_primary", "Music/", null, nombre, tamano, modificado, agregado, true, false, "T$id", "Ana",
        "Álbum", null, 7, 1, 0, "Rock", 1_000
    )

    private fun guardar(vararg f: FilaArchivo) = tablas.aplicar(CambiosBiblioteca(poner = f.toList())).also {
        tablas.ponerVista("x", tablas.archivos().filter { it.presente }.map { it.id }, emptyList())
    }

    private val informe = JSONObject(
        """{"estado":"DANADO","motivo":"DATOS_DANADOS","detalles":["Datos dañados en 5851 ms: se perdieron 105 ms","otro"],"danos":2,"parcial":false,
        "lufs":-9.5,"rango_sonoridad_lu":4.25,"pico_real":1.02,"pico_muestra":0.99,"muestras_recortadas":12,"rango_dinamico_db":7.5,"energia":0.81,
        "huella":"AQAA_-","bpm":119.98,"bpm_confianza":0.42,"tonalidad":"Am","tonalidad_confianza":0.65,"detector":"stratum-dsp 2.2.0",
        "bpm_otro":59.99,"bpm_confianza_cuenta":0.8,"bpm_etiqueta":null,"tonalidad_etiqueta":"C",
        "bits":16,"bits_con_musica":16,"suma_md5":true,"frecuencia":44100,"canales":2,"sin_perdida":true,
        "calidad":{"tonos":[-20,-30],"momentos":[[-10,-20,-30]],"llega_hz":21000,"corte_hz":null,"marcas":"NINGUNA"}}"""
    )

    @Test
    fun lo_que_dice_core_se_guarda_y_se_lee_igual() {
        guardar(fila(1), fila(2))
        assertTrue(tablas.guardarAnalisis(fila(1), filasDeInforme(informe), 9))
        val a = tablas.analisisDe(1)
        assertEquals(ClaseAnalisis.entries.toSet(), a.keys)
        assertEquals(
            RevisionArchivo(EstadoArchivo.DANADO, MotivoDano.DATOS_DANADOS, false, 2, listOf("Datos dañados en 5851 ms: se perdieron 105 ms", "otro")),
            leerRevision(a.getValue(ClaseAnalisis.DANADO))
        )
        assertEquals(SonoridadMedida(-9.5, 4.25, 1.02, 0.99), leerSonoridad(a.getValue(ClaseAnalisis.SONORIDAD)))
        assertEquals(listOf("12", "7.5", "0.81", "AQAA_-"), listOf(ClaseAnalisis.RECORTE, ClaseAnalisis.RANGO, ClaseAnalisis.ENERGIA, ClaseAnalisis.HUELLA).map { a[it] })
        assertEquals(Deteccion(119.98, 0.42, null, "stratum-dsp 2.2.0", 59.99, 0.8), leerBpm(a.getValue(ClaseAnalisis.BPM)))
        assertEquals(Deteccion(Tonalidad(9, true), 0.65, Tonalidad(0, false), "stratum-dsp 2.2.0"), leerTonalidad(a.getValue(ClaseAnalisis.TONALIDAD)))
        assertEquals(listOf(-20, -30), leerCalidad(a.getValue(ClaseAnalisis.CALIDAD))?.tonos)
        assertEquals(listOf(1L to MotivoDano.DATOS_DANADOS), tablas.danados().map { (f, r) -> f.id to r.motivo })
        assertEquals(mapOf(1L to "0.81"), tablas.analisis(ClaseAnalisis.ENERGIA))
        // Cambió mientras se analizaba: no se guarda
        assertFalse(tablas.guardarAnalisis(fila(2, tamano = 1), filasDeInforme(informe), 9))
        assertTrue(tablas.analisisDe(2).isEmpty())
    }

    @Test
    fun el_bpm_vale_lo_que_dijo_core_tambien_en_las_lentas() {
        assertEquals(Deteccion(60.0, 0.8, null, "x", 120.0, 0.55), leerBpm("60.0;0.8;;x;120.0;0.55"))
        // Una fila de antes, sin la segunda opción
        assertEquals(Deteccion(46.75, 0.3, 60.0, "x"), leerBpm("46.75;0.3;60.0;x"))
        assertNull(leerBpm(";;;;;").valor)
        assertEquals(Dato(60.0, 0.8, OrigenDato.DETECTADO), perfilMusical(null, "60.0;0.8;;x;120.0;0.55", null, null).bpm)
        // Lo corregido a mano manda, y la etiqueta va antes que lo detectado
        assertEquals(Dato(61.0, 1.0, OrigenDato.MANO), perfilMusical(CorreccionMusical(bpm = 61.0), "120.0;0.8;;x;60.0;0.5", null, null).bpm)
        assertEquals(OrigenDato.ETIQUETA, perfilMusical(null, "120.0;0.8;60.0;x;60.0;0.5", null, null).bpm?.origen)
    }

    @Test
    fun una_confianza_baja_no_descarta_el_resultado() {
        val p = perfilMusical(null, "128.0;0.007;;x", "Am;0.0;;x", null)
        assertEquals(Dato(128.0, 0.007, OrigenDato.DETECTADO), p.bpm)
        assertEquals(Dato(Tonalidad(9, true), 0.0, OrigenDato.DETECTADO), p.tonalidad)
    }

    @Test
    fun un_archivo_sin_nada_que_medir_no_se_repite() {
        guardar(fila(1), fila(2))
        val nada = JSONObject("""{"estado":"NO_COMPATIBLE","motivo":null,"detalles":["Formato no compatible: AC-3"],"danos":0,"parcial":false,"lufs":null}""")
        tablas.guardarAnalisis(fila(1), filasDeInforme(nada), 9)
        tablas.guardarAnalisis(fila(2), filasSinAnalizar(), 9)
        assertEquals(0, tablas.cuantasPorAnalizar())
        // La que se dejó sin analizar no cuenta como buena
        assertEquals(1, tablas.cuantasEnEstado(EstadoArchivo.SIN_ANALIZAR))
        assertTrue(tablas.cuantasEnEstado(EstadoArchivo.BIEN) <= 1)
        assertEquals(setOf(ClaseAnalisis.DANADO), tablas.analisisDe(1).filterKeys { it !in setOf(ClaseAnalisis.SONORIDAD, ClaseAnalisis.BPM, ClaseAnalisis.TONALIDAD, ClaseAnalisis.CALIDAD) }.keys)
        assertEquals(EstadoArchivo.NO_COMPATIBLE, leerRevision(tablas.analisisDe(1).getValue(ClaseAnalisis.DANADO))?.estado)
        assertEquals(EstadoArchivo.SIN_ANALIZAR, leerRevision(tablas.analisisDe(2).getValue(ClaseAnalisis.DANADO))?.estado)
        assertNull(leerBpm(tablas.analisisDe(1).getValue(ClaseAnalisis.BPM)).valor)
        assertTrue(tablas.danados().isEmpty())
    }

    @Test
    fun sigue_donde_iba_y_solo_repite_lo_que_cambio() {
        guardar(fila(1), fila(2), fila(3))
        tablas.ponerVista("x", listOf(1, 2), listOf(3))
        assertEquals("lo más nuevo primero, sin audiolibros", listOf(2L, 1L), tablas.porAnalizar().map { it.id })
        assertEquals(2 to 2, tablas.cuantasMusica() to tablas.cuantasPorAnalizar())
        tablas.guardarAnalisis(fila(2), filasDeInforme(informe), 9)
        assertEquals("al volver a abrir, solo falta la otra", listOf(1L), tablas.porAnalizar().map { it.id })
        tablas.guardarAnalisis(fila(1), filasDeInforme(informe), 9)
        assertTrue(tablas.porAnalizar().isEmpty())
        // Otro título sin tocar el archivo: no se repite. Otra fecha: sí
        tablas.aplicar(CambiosBiblioteca(poner = listOf(fila(1).copy(titulo = "Otro"))))
        assertTrue(tablas.porAnalizar().isEmpty())
        tablas.aplicar(CambiosBiblioteca(poner = listOf(fila(1, modificado = 6))))
        assertEquals(listOf(1L), tablas.porAnalizar().map { it.id })
        // Un dato con una versión anterior también se rehace, y mientras tanto vale
        base.ejecutar("UPDATE analisis SET version = 0 WHERE id = 2 AND clase = 'BPM'")
        assertEquals(listOf(2L, 1L), tablas.porAnalizar().map { it.id })
        assertEquals(1, tablas.analisis(ClaseAnalisis.BPM).size)
    }

    @Test
    fun lo_analizado_antes_de_la_revision_de_calidad_no_se_repite() {
        guardar(fila(1))
        tablas.ponerVista("x", listOf(1), emptyList())
        tablas.guardarAnalisis(fila(1), filasDeInforme(informe) - ClaseAnalisis.CALIDAD, 9)
        assertEquals(0, tablas.cuantasPorAnalizar())
        assertTrue(tablas.porAnalizar().isEmpty())
        // Se mide al abrir la hoja de esa canción
        assertFalse(ClaseAnalisis.CALIDAD in tablas.analisisDe(1))
    }

    @Test
    fun volver_a_analizar_deja_todo_pendiente_y_lo_de_antes_sigue_valiendo() {
        guardar(fila(1), fila(2))
        tablas.ponerVista("x", listOf(1, 2), emptyList())
        for (id in 1L..2L) tablas.guardarAnalisis(fila(id), filasDeInforme(informe), 9)
        assertEquals(0, tablas.cuantasPorAnalizar())
        tablas.repetirAnalisis()
        assertEquals(2, tablas.cuantasPorAnalizar())
        assertEquals("mientras se rehace, vale lo de antes", 2, tablas.analisis(ClaseAnalisis.BPM).size)
        tablas.guardarAnalisis(fila(2), filasDeInforme(informe), 10)
        assertEquals(listOf(1L), tablas.porAnalizar().map { it.id })
    }

    @Test
    fun con_otro_motor_solo_se_repite_lo_que_el_anterior_no_leia() {
        guardar(fila(1), fila(2))
        tablas.ponerVista("x", listOf(1, 2), emptyList())
        val nada = JSONObject("""{"estado":"NO_COMPATIBLE","motivo":null,"detalles":["Formato no compatible: AC-3"],"danos":0,"parcial":false}""")
        tablas.guardarAnalisis(fila(1), filasDeInforme(informe), 9)
        tablas.guardarAnalisis(fila(2), filasDeInforme(nada), 9)
        assertEquals(0, tablas.cuantasPorAnalizar())
        tablas.repetirNoCompatibles("0.31.0")
        assertEquals(listOf(2L), tablas.porAnalizar().map { it.id })
        // Si tampoco puede, no se insiste hasta el siguiente
        tablas.guardarAnalisis(fila(2), filasDeInforme(nada), 10)
        tablas.repetirNoCompatibles("0.31.0")
        assertEquals(0, tablas.cuantasPorAnalizar())
        tablas.repetirNoCompatibles("0.32.0")
        assertEquals(listOf(2L), tablas.porAnalizar().map { it.id })
    }

    @Test
    fun el_analisis_sigue_al_archivo_si_android_le_cambia_el_id() {
        guardar(fila(1, "a.flac", 10), fila(2, "b.flac", 20), fila(3, "c.flac", 30))
        for ((id, n) in listOf(1L to "a.flac", 2L to "b.flac", 3L to "c.flac")) {
            tablas.guardarAnalisis(fila(id, n, id * 10), mapOf(ClaseAnalisis.ENERGIA to "0.$id"), 9)
        }
        // Movido de carpeta: el 1 desaparece y es el 9. Y Android rehace su base: el 2 y el 3 se cruzan
        val mudados = tablas.aplicar(CambiosBiblioteca(poner = listOf(fila(9, "a.flac", 10), fila(2, "c.flac", 30), fila(3, "b.flac", 20)), borrar = setOf(1)))
        assertEquals(mapOf(1L to 9L, 2L to 3L, 3L to 2L), mudados)
        assertEquals(mapOf(9L to "0.1", 3L to "0.2", 2L to "0.3"), tablas.analisis(ClaseAnalisis.ENERGIA))
        // Con el mismo nombre pero otro contenido no es el mismo
        assertTrue(tablas.aplicar(CambiosBiblioteca(poner = listOf(fila(12, "a.flac", 11)), borrar = setOf(9))).isEmpty())
        assertEquals(setOf(2L, 3L), tablas.analisis(ClaseAnalisis.ENERGIA).keys)
    }

    @Test
    fun tonalidades_y_rueda_camelot() {
        for ((texto, nombre, camelot) in listOf(
            Triple("Am", "Am", "8A"), Triple("C", "C", "8B"), Triple("8A", "Am", "8A"), Triple("1m", "Am", "8A"), Triple("1d", "C", "8B"), Triple("g#m", "G#m", "1A"),
            Triple("Ab minor", "G#m", "1A"), Triple("B", "B", "1B"), Triple("F# major", "F#", "2B"), Triple("12a", "C#m", "12A"), Triple("G♭", "F#", "2B"), Triple(" D ", "D", "10B")
        )) {
            val t = Tonalidad.deTexto(texto)
            assertEquals(texto, nombre to camelot, t?.nombre to t?.camelot)
        }
        for (malo in listOf("", "H", "13A", "0B", "Amarillo", "la menor", "8C")) assertNull(malo, Tonalidad.deTexto(malo))
        for (t in Tonalidad.TODAS) { assertEquals(t, Tonalidad.deTexto(t.nombre)); assertEquals(t, Tonalidad.deTexto(t.camelot)) }
        fun c(a: String, b: String) = Tonalidad.deTexto(a)!!.compatibleCon(Tonalidad.deTexto(b)!!)
        assertEquals(1.0, c("Am", "Am"), 0.0)
        assertTrue(c("Am", "C") > c("Am", "Em") && c("Am", "Em") > c("Am", "A") && c("Am", "A") > c("Am", "Eb"))
        assertEquals("12A y 1A son vecinas", 0.8, c("12A", "1A"), 0.0)
        assertEquals(0.0, c("Am", "Ebm"), 0.0)
        for (a in Tonalidad.TODAS) for (b in Tonalidad.TODAS) assertEquals(a.compatibleCon(b), b.compatibleCon(a), 0.0)
    }
}

class AvanceAnalisisTest {
    @Test
    fun texto_del_avance() {
        assertEquals("0 de 0", textoAvance(AvanceAnalisis(false, 0, 0, 0)))
        assertEquals("10 de 100 · 1 dañada", textoAvance(AvanceAnalisis(true, 10, 100, 1)))
        assertEquals("10 de 100 · faltan unos 15 min", textoAvance(AvanceAnalisis(true, 10, 100, 0, 10_000)))
        assertEquals("461 de 3461 · 3 dañadas · faltan unas 8 h", textoAvance(AvanceAnalisis(true, 461, 3461, 3, 10_000)))
        assertEquals("terminado, ya no dice cuánto falta", "9 de 9", textoAvance(AvanceAnalisis(false, 9, 9, 0, 10_000)))
    }

    @Test
    fun una_cancion_que_cierra_la_app_se_deja_a_la_tercera() {
        assertEquals(0, AnalizadorBiblioteca.intentosDe(null, 5))
        assertEquals(2, AnalizadorBiblioteca.intentosDe("5;2", 5))
        assertEquals("era otra", 0, AnalizadorBiblioteca.intentosDe("5;2", 6))
        assertEquals(0, AnalizadorBiblioteca.intentosDe("roto", 5))
        assertEquals("un archivo propio", 1, AnalizadorBiblioteca.intentosDe("-77;1", -77))
    }
}
