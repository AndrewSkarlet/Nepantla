package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// La revisión de calidad: lo que mide Core, y qué se dice de ello. Lo principal es no acusar a una canción buena
class RevisionCalidadTest {
    private val sana = RevisionArchivo(EstadoArchivo.BIEN)

    private fun medida(
        llega: Int = 21_800, corte: Int? = null, marcas: MarcasCompresion = MarcasCompresion.NINGUNA, bits: Int? = 16, conMusica: Int? = bits,
        md5: Boolean? = true, frecuencia: Int = 44_100, sinPerdida: Boolean = true
    ) = CalidadMedida(llega, corte, marcas, bits, conMusica, md5, frecuencia, 2, sinPerdida, List(32) { -20 - it }, List(96) { listOf(-20, -30, -40) })

    private fun titulo(c: CalidadMedida, r: RevisionArchivo? = sana) = veredicto(c, r, "FLAC").titulo

    @Test
    fun lo_que_mide_core_se_guarda_y_se_lee_igual() {
        val j = JSONObject(
            """{"bits":24,"bits_con_musica":17,"suma_md5":null,"frecuencia":48000,"canales":2,"sin_perdida":true,
            "calidad":{"tonos":[-20,-31,-90],"momentos":[[-10,-20,-30],[-11,-21,-31]],"llega_hz":16012,"corte_hz":16000,"marcas":"MP3"}}"""
        )
        assertEquals(
            CalidadMedida(
                16_012, 16_000, MarcasCompresion.MP3, 24, 17, null, 48_000, 2, true, listOf(-20, -31, -90), listOf(listOf(-10, -20, -30), listOf(-11, -21, -31))
            ),
            leerCalidad(filaDeCalidad(j))
        )
    }

    @Test
    fun lo_que_no_se_pudo_medir_no_vuelve_a_intentarse() {
        val fila = filaDeCalidad(JSONObject("""{"calidad":null}"""))
        assertTrue("vacío sería «falta medir»", fila.isNotEmpty())
        assertNull(leerCalidad(fila))
        for (roto in listOf(null, "", "x", "1;2\n3", "1;;MP9;16;16;;44100;2;true\n1\n1,2,3")) assertNull(leerCalidad(roto))
    }

    @Test
    fun una_cancion_buena_no_se_acusa() {
        assertEquals("Todo bien", titulo(medida()))
        // Los agudos se apagan solos, o se cortan donde los cortan muchas grabaciones buenas
        assertEquals("Todo bien", titulo(medida(llega = 12_000)))
        assertEquals("Todo bien", titulo(medida(corte = 20_300)))
        // Ni 20 bits en un archivo de 24, ni un FLAC sin suma
        assertEquals("Todo bien", titulo(medida(bits = 24, conMusica = 20, md5 = null)))
        // 96 kHz sin nada arriba, pero sin corte seco
        assertEquals(Animo.BIEN, veredicto(medida(llega = 21_000, frecuencia = 96_000, marcas = MarcasCompresion.SIN_BUSCAR, bits = 24), sana, "FLAC").animo)
    }

    @Test
    fun solo_las_marcas_dicen_que_viene_de_un_mp3() {
        assertEquals("Puede venir de un MP3", titulo(medida(corte = 16_000, marcas = MarcasCompresion.MP3)))
        assertEquals("Puede venir de un AAC", titulo(medida(marcas = MarcasCompresion.AAC)))
        // Un corte solo es una duda, y así se dice
        val v = veredicto(medida(corte = 16_000), sana, "FLAC")
        assertEquals(Veredicto(Animo.AVISO, "No es seguro", "Los agudos se cortan en 16 kHz, pero no hay marcas de compresión."), v)
        assertEquals("Es una sospecha, no una prueba. Tu archivo no se toca.", aclaracionDeRevision(v))
    }

    @Test
    fun lo_demas_que_no_cuadra() {
        assertEquals("Son 16 bits, no 24", titulo(medida(bits = 24, conMusica = 16)))
        assertEquals("Puede estar agrandada", titulo(medida(corte = 22_050, frecuencia = 96_000, bits = 24, marcas = MarcasCompresion.SIN_BUSCAR)))
        assertEquals("Está dañada", titulo(medida(marcas = MarcasCompresion.MP3), RevisionArchivo(EstadoArchivo.DANADO, MotivoDano.INCOMPLETO)))
    }

    @Test
    fun un_mp3_no_es_una_sospecha() {
        val mp3 = medida(corte = 16_000, marcas = MarcasCompresion.SIN_BUSCAR, bits = null, md5 = null, sinPerdida = false)
        assertEquals(Animo.BIEN, veredicto(mp3, sana, "MP3").animo)
        val puntos = puntosRevisados(mp3, sana)
        assertTrue(puntos.all { it.animo == Animo.BIEN })
        assertEquals(listOf("Suma MD5", "Sonido más agudo"), puntos.map { it.dato })
    }

    @Test
    fun los_puntos_cuadran_con_el_veredicto() {
        for (c in listOf(
            medida(), medida(corte = 16_000), medida(corte = 16_000, marcas = MarcasCompresion.MP3), medida(bits = 24, conMusica = 16), medida(corte = 20_300),
            medida(corte = 22_050, frecuencia = 96_000, bits = 24, marcas = MarcasCompresion.SIN_BUSCAR), medida(marcas = MarcasCompresion.VORBIS)
        )) assertEquals("$c", veredicto(c, sana, "FLAC").animo != Animo.BIEN, puntosRevisados(c, sana).any { it.animo != Animo.BIEN })
        assertEquals("16 de 22 kHz", puntosRevisados(medida(corte = 16_000), sana).first { it.dato == "Sonido más agudo" }.valor)
    }

    @Test
    fun las_medidas_y_el_reporte() {
        val c = medida(bits = 24)
        val m = medidasDeCalidad(c, SonoridadMedida(-9.9, 7.4, 1.0715, 1.0), 12.6, 1234, danada = false)
        assertEquals(
            listOf("−9.9 LUFS", "12.6 dB", "0.6 dBTP", "1 234 muestras", "0.0 dB", "7.4 LU", "24 de 24", "Estéreo", "Intacto"), m.flatten().map { it.valor }
        )
        assertEquals("Volumen: fuerte", m[0][0].que)
        // Lo que no se sabe no sale
        assertEquals(listOf("24 de 24", "Estéreo", "Dañado"), medidasDeCalidad(c, null, null, null, danada = true).flatten().map { it.valor })
        val texto = textoDelReporte("Título", "Ana", "24-bit · 44.1 kHz", veredicto(c, sana, "FLAC"), puntosRevisados(c, sana), m)
        assertTrue(texto, texto.startsWith("Título — Ana\n24-bit · 44.1 kHz\n\nTodo bien. Sin daños"))
        assertEquals("cada dato, una vez", 1, texto.lines().count { it.startsWith("Bits con música") })
    }

    @Test
    fun las_graficas_no_se_salen() {
        val c = medida(corte = 16_000)
        val barras = barrasDeTonos(c)
        assertEquals(32, barras.size)
        assertTrue(barras.all { it in 0f..1f })
        // Arriba del corte no hay barras, y la línea cae donde se acaban
        val primera = barras.indexOf(0f)
        assertTrue(barras.drop(primera).all { it == 0f })
        assertEquals(primera / 32f, lugarDeTono(c, 16_000), 1.01f / 32)
        assertFalse(barrasDeTonos(medida(llega = 22_050)).contains(0f))
        val capas = capasDeMomentos(c)
        assertEquals(1f, capas.maxOf { it.sum() }, 1e-4f)
        assertTrue(capas.flatten().all { it in 0f..1f })
        // Silencio a ratos, o todo igual de bajo: nada se divide entre cero
        assertTrue(capasDeMomentos(c.copy(momentos = List(96) { listOf(-120, -120, -120) })).flatten().all { it.isFinite() })
    }

    @Test
    fun las_celdas_van_de_dos_en_dos() {
        fun d(v: String) = DatoDeCancion("q", v)
        val largo = d("Alta resolución sin pérdida")
        assertEquals(listOf(listOf(largo), listOf(d("a"), d("b")), listOf(d("c")), listOf(largo)), deDosEnDos(listOf(largo, d("a"), d("b"), d("c"), largo)))
    }

    @Test
    fun la_calidad_no_vuelve_a_analizar_la_biblioteca() {
        assertFalse(ClaseAnalisis.CALIDAD in ClaseAnalisis.DE_LA_BIBLIOTECA)
        assertEquals(ClaseAnalisis.entries.size - 1, ClaseAnalisis.DE_LA_BIBLIOTECA.size)
    }
}
