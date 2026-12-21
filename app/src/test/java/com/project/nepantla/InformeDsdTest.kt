package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// 0.20.0: el informe que se exporta (grabación de «Diagnóstico de reproducción») trae la sección
// «dsd» de la pista que suena. La foto es el contrato con el motor, que comprueba en su prueba
// dsd_en_la_foto_mientras_suena_y_por_pista que la suya trae los mismos campos.
class InformeDsdTest {
    private val foto = JSONObject(File("../motor/pruebas/diagnostico/foto_dsd.json").readText())

    // Lo mismo que la grabación: instantáneas de la foto del motor → informe → copia exportada
    private fun exportado(inicial: JSONObject?, final: JSONObject?): JSONObject {
        fun instantanea(f: JSONObject) = InstantaneaAudio.desdeNepantla(f, "1.0.0", "abc123")
        val informe = InformeReproduccion.ensamblar(JSONObject().put("cancion", JSONObject().put("titulo", "Privado")),
            inicial?.let(::instantanea), emptySequence(), final?.let(::instantanea), JSONObject())
        // Se guarda como texto y se vuelve a leer al exportar
        val leido = InformeReproduccion.migrar(JSONObject(informe.toString(2)))
        return InformeReproduccion.paraCompartir(leido, incluirNombres = false)
    }

    @Test
    fun el_nadreport_y_el_txt_traen_la_seccion_dsd() {
        // La grabación empezó con la pista ya sonando y se detuvo sin que terminara
        val j = exportado(inicial = foto, final = foto)
        for (parte in listOf("instantanea_inicial", "instantanea_final")) {
            val d = j.getJSONObject(parte).optJSONObject("dsd")
            assertTrue("falta «dsd» en $parte", d != null)
            val esperado = foto.getJSONObject("dsd")
            assertEquals(esperado.keys().asSequence().toSet(), d!!.keys().asSequence().toSet())
            for (k in esperado.keys()) assertEquals(k, esperado.get(k).toString(), d.get(k).toString())
        }
        val linea = "dsd: DSD128 · 5644800 Hz → 176400 Hz · modo ligero · f32 · tiempo real 21.57× (mín 14.2×) · " +
            "subdesbordamientos: motor 3, AAudio 1"
        val texto = InformeReproduccion.aTexto(j)
        assertEquals(texto, 2, texto.lines().count { it == linea })
    }

    @Test
    fun la_grabacion_que_empieza_antes_del_dsd_lo_trae_al_terminar() {
        val otra = JSONObject().put("sesion", 11).put("dsd", JSONObject.NULL)
        val j = exportado(inicial = otra, final = foto)
        assertFalse(j.getJSONObject("instantanea_inicial").has("dsd"))
        assertTrue(j.getJSONObject("instantanea_final").has("dsd"))
    }

    @Test
    fun sin_dsd_no_hay_seccion() {
        val otra = JSONObject().put("sesion", 11).put("dsd", JSONObject.NULL)
        val j = exportado(otra, otra)
        assertFalse(j.getJSONObject("instantanea_final").has("dsd"))
        assertFalse(InformeReproduccion.aTexto(j).lines().any { it.startsWith("dsd:") })
    }
}
