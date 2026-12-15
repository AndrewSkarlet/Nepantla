package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Test

// 0.13.0 (R5 del retiro de ExoPlayer): las portadas que no son de Nepantla se reducen sin Media3
class CargadorPortadasTest {
    @Test
    fun la_reduccion_deja_el_lado_mayor_en_el_tamano_o_mas() {
        assertEquals(1, CargadorPortadas.escalaReduccion(512, 512))
        assertEquals(1, CargadorPortadas.escalaReduccion(1000, 512))
        assertEquals(2, CargadorPortadas.escalaReduccion(1024, 512))
        assertEquals(4, CargadorPortadas.escalaReduccion(3000, 512))
        assertEquals(1, CargadorPortadas.escalaReduccion(100, 512))
    }
}
