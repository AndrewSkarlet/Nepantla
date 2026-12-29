package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CadenaDeAudioTest {
    private fun foto(estado: String = "REPRODUCIENDO", remuestreo: String = "", eq: String = "{\"activo\":false,\"plano\":true}", backend: String = "AUDIOTRACK", mas: String = "") = JSONObject("""
        {"sesion":7,"estado":"$estado","version_motor":"0.43.0",
         "origen":{"codec":"flac","frecuencia":44100,"bits":16,"canales":2},
         "remuestreo":{"solicitado":{"tipo":"SOXR","calidad":"MUY_ALTA"},"estado":"ACTIVO","entrada_hz":44100,"salida_hz":48000$remuestreo},
         "ganancia":{"modo":"ALBUM","origen":"ETIQUETA_ALBUM","ganancia_db":-6.2,"limitada_por_pico":false},
         "ecualizador":$eq,
         "salida":{"backend":"$backend","dispositivo_id":3,"frecuencia_aceptada":48000,"formato_aceptado":"ENTERO_32",
                   "hardware":{"frecuencia":48000,"formato":"ENTERO_16","canales":2}}$mas}""")

    private fun instantanea(f: JSONObject?) = InstantaneaAudio.desdeNepantla(f, "0.36.0", null) { "Altavoz · BOCINA_INTERNA" }
    private fun renglones(f: JSONObject?) = pasosDeCadena(instantanea(f)).map { "${it.nombre}: ${it.dato}" }

    @Test
    fun `un dato por paso, del archivo a la bocina`() {
        assertEquals(
            listOf("Archivo: FLAC · 44.1 kHz · 16 bits", "Volumen parejo: ReplayGain −6.2 dB", "Remuestreador: 44.1 → 48 kHz", "Ecualizador: Apagado", "Salida: AudioTrack · 32 bits", "Altavoz: 48 kHz · 16 bits"),
            renglones(foto())
        )
        assertEquals(listOf("ecualizador"), pasosDeCadena(instantanea(foto())).filter { !it.trabaja }.map { it.clave })
    }

    @Test
    fun `los efectos salen donde Core los aplica, y solo si hacen algo`() {
        val f = foto(
            remuestreo = ",\"downmix\":true,\"crossfeed\":\"medio\",\"efectos\":\"mono\",\"limitador\":true,\"muestras_limitadas\":12",
            eq = "{\"activo\":true,\"plano\":false,\"modo\":\"GRAFICO\",\"bandas\":12,\"origen\":\"GLOBAL\",\"preamp_total_db\":-3}",
            mas = ",\"tempo\":{\"activo\":true,\"velocidad\":1.25,\"tono\":0,\"mantener_tono\":true}"
        )
        val pasos = pasosDeCadena(instantanea(f))
        assertEquals(listOf("archivo", "canales", "volumen", "remuestreador", "velocidad", "ecualizador", "crossfeed", "efectos", "limitador", "salida", "aparato"), pasos.map { it.clave })
        assertTrue(pasos.all { it.trabaja })
        assertEquals("Gráfico · 12 bandas", pasos.first { it.clave == "ecualizador" }.dato)
        assertEquals("1.25x", pasos.first { it.clave == "velocidad" }.dato)
    }

    @Test
    fun `sin nada sonando no se inventa una cadena`() {
        assertTrue(renglones(null).isEmpty())
        assertFalse(haySonido(instantanea(null)))
        // Core conserva la última sesión: terminada, tampoco pasa nada por ahí
        assertFalse(haySonido(instantanea(foto(estado = "COMPLETADO"))))
        assertEquals(1, renglones(foto(estado = "COMPLETADO")).size)
        assertNull(llegaIntacta(instantanea(null)))
    }

    @Test
    fun `lo que no se sabe no se repite en los detalles`() {
        val detalles = pasosDeCadena(instantanea(foto())).flatMap { it.detalles } + masDatosDeCadena(instantanea(foto())).detalles
        assertTrue(detalles.isNotEmpty())
        assertTrue(detalles.all { b -> b.filas.isNotEmpty() && b.filas.none { it.second == "No disponible" } })
    }

    @Test
    fun `directo al DAC manda lo que Core entrega, y dice si llega intacta`() {
        val f = foto(backend = "USB_EXCLUSIVO", mas = ",\"cadena\":{\"cambios\":[]}")
        assertEquals("Salida: USB directo · 32 bits", renglones(f)[4])
        assertEquals("Altavoz: 48 kHz · 32 bits", renglones(f)[5])
        assertEquals(true, llegaIntacta(instantanea(f)))
        assertEquals(false, llegaIntacta(instantanea(foto(mas = ",\"cadena\":{\"cambios\":[\"ANDROID\"]}"))))
        assertNull(llegaIntacta(instantanea(foto())))
    }
}
