package com.project.nepantla.sonda

import com.project.nepantla.sonda.informe.Resumen
import com.project.nepantla.sonda.pruebas.ApiPrueba
import com.project.nepantla.sonda.pruebas.CapturaDump
import com.project.nepantla.sonda.pruebas.Combinacion
import com.project.nepantla.sonda.pruebas.EstadoEss
import com.project.nepantla.sonda.pruebas.ExtractorHilos
import com.project.nepantla.sonda.pruebas.FormatoPrueba
import com.project.nepantla.sonda.pruebas.MezcladorEss
import com.project.nepantla.sonda.pruebas.ResultadoPrueba
import com.project.nepantla.sonda.pruebas.Veredicto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MezcladorEssTest {

    /** Salida real de "tinymix 'nombre'" en el G8 (más ruido que debe ignorarse). */
    private val salida = """
        Es9218 Bypass: On
        Es9018 State: Bypass >Active Idle
        RX HPH Mode: CLS_H_INVALID >CLS_H_HIFI CLS_H_LP CLS_AB CLS_H_LOHIFI CLS_H_ULP CLS_AB_HIFI
        LGE ESS DIGITAL FILTER SETTING: 9 (dsrange 0->12)
        Es9218 NORMAL_HARMONIC LEFT: -1 -1 -1 -1 (dsrange 0->256)
        Es9218 AUX_HARMONIC RIGHT: 12 34 56 78 (dsrange 0->256)
        HPHL Impedance: 854
        Failed to mixer_ctl_get_array
        Otro control: 5
    """.trimIndent()

    @Test
    fun elComandoSoloLee() {
        val lineas = MezcladorEss.comando().split("; ")
        assertEquals(MezcladorEss.CONTROLES.size, lineas.size)
        // Cada lectura es exactamente: tinymix '<nombre>' 2>/dev/null (un solo argumento: nunca un valor)
        val patron = Regex("""^tinymix '([^']+)' 2>/dev/null$""")
        lineas.zip(MezcladorEss.CONTROLES).forEach { (l, nombre) ->
            val m = patron.matchEntire(l)
            assertTrue("No es una lectura: $l", m != null)
            assertEquals(nombre, m!!.groupValues[1])
        }
        // Un nombre con comillas podría colar un segundo argumento: se rechaza
        assertTrue(runCatching { MezcladorEss.lectura("X' 1 '") }.isFailure)
    }

    /** Cada nombre de la lista existe tal cual en el listado real de tinymix del G8 (mayúsculas incluidas). */
    @Test
    fun losNombresExistenEnElG8() {
        val listado = javaClass.getResource("/dumpsys/tinymix_g8.txt")!!.readText().lines()
            .filter { it.isNotBlank() }
            .map { it.split('\t')[3] } // "<nombre> <valor>" (el nombre ocupa 40 columnas)
        MezcladorEss.CONTROLES.forEach { n ->
            assertTrue("No existe en el G8: $n", listado.any { it.startsWith("$n ") })
        }
        // El nombre mal escrito que tuvo la 0.1.0 #15 no existe
        assertTrue(listado.none { it.startsWith("ES9218 AUX_HARMONIC RIGHT ") })
    }

    @Test
    fun interpretaLaSalidaDeTinymix() {
        val ess = MezcladorEss.parsear(salida)
        assertEquals("On", ess.controles[EstadoEss.BYPASS])
        assertEquals("Active", ess.controles["Es9018 State"]) // enum: el marcado con ">"
        assertEquals("Active", ess.estadoChip)
        assertEquals(false, ess.estadoHifi)
        assertEquals("CLS_H_HIFI", ess.controles["RX HPH Mode"])
        assertEquals("9", ess.controles["LGE ESS DIGITAL FILTER SETTING"])
        assertEquals("-1 -1 -1 -1", ess.controles["Es9218 NORMAL_HARMONIC LEFT"])
        assertEquals("12 34 56 78", ess.controles["Es9218 AUX_HARMONIC RIGHT"])
        assertEquals("854", ess.controles["HPHL Impedance"])
        // Ruido y controles fuera de la lista no entran
        assertEquals(7, ess.controles.size)
        assertEquals(true, ess.bypass)
        assertEquals(false, ess.activo)
        assertEquals(true, MezcladorEss.parsear("Es9218 Bypass: Off").activo)
        assertNull(MezcladorEss.parsear("Failed to open mixer").activo)
    }

    @Test
    fun resumenDelEssPorRuta() {
        val hilo = ExtractorHilos.hilos(javaClass.getResource("/dumpsys/flinger_g8.txt")!!.readText()).first()
        fun prueba(i: Int, mixPort: String, veredicto: String, bypass: String?) = ResultadoPrueba(
            i, Combinacion(ApiPrueba.AAUDIO, 384000, FormatoPrueba.I32, 1, 10), 247, "ok",
            captura = CapturaDump("", 40, true, true, null),
            // Como en el G8: con un stream abierto, Es9018 State pasa a Hifi aunque Bypass siga en On
            ess = bypass?.let { MezcladorEss.parsear("Es9218 Bypass: $it\nEs9018 State: Hifi") },
            hilo = hilo.copy(mixPort = mixPort), veredicto = veredicto,
        )
        val r = Resumen.de(listOf(
            prueba(0, "direct_pcm", Veredicto.DIRECTO, "Off"),
            prueba(1, "direct_pcm", Veredicto.DIRECTO, "Off"),
            prueba(2, "deep_buffer", Veredicto.MEZCLADOR, "On"),
            prueba(3, "primary output", Veredicto.MEZCLADOR, "Off"),
            prueba(4, "deep_buffer", Veredicto.MEZCLADOR, null), // sin lectura: no cuenta
        ))
        assertEquals(Resumen.ConteoEss(2, 2, 0, 2), r.essPorRuta["direct_pcm"])
        assertEquals(Resumen.ConteoEss(2, 1, 1, 2), r.essPorRuta["mezclador"])
        val filas = r.porVeredicto.getValue(Veredicto.DIRECTO)
        assertEquals(true, filas.first().essActivo)
        assertEquals("direct_pcm", filas.first().rutaEss)
        assertEquals(2, r.toJson().getJSONObject("essPorRuta").getJSONObject("direct_pcm").getInt("activo"))
    }
}
