package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

// Bloque 7: correcciones de las pruebas de la #6.14
class BusquedasDiagnosticoTest {
    @Test
    fun sinBusquedas() {
        assertEquals("Ninguna", textoBusquedas(null))
        assertEquals("Ninguna", textoBusquedas(JSONObject("""{"cantidad":0,"ms_ultima":null,"ms_max":null,"ms_promedio":null}""")))
    }

    @Test
    fun conBusquedas() {
        val b = JSONObject("""{"cantidad":3,"ms_ultima":210,"ms_max":1050,"ms_promedio":400}""")
        assertEquals("3 · última 210 ms · máx 1050 ms · prom 400 ms", textoBusquedas(b))
    }
}
