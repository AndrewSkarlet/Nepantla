package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Test

// Preparación M1 (0.11.0): fija la reducción actual de las portadas incrustadas, que es
// la entrada del análisis de color. Si una optimización futura cambia estos valores para
// la cubeta 512 o 1024, el tema cromático de las portadas cambiaría: esta prueba falla.
class MuestraPortadaTest {

    // El bucle original, copiado tal cual (referencia independiente)
    private fun original(w: Int, h: Int, t: Int): Int {
        var muestra = 1
        while (w / (muestra * 2) >= t && h / (muestra * 2) >= t) muestra *= 2
        return muestra
    }

    @Test
    fun igual_al_bucle_original_en_todo_el_rango() {
        for (t in intArrayOf(512, 1024, 1440))
            for (w in 1..6000 step 7)
                for (h in intArrayOf(1, 300, 511, 512, 513, 1023, 1024, 1025, 1500, 2048, 3000, 5760, w))
                    assertEquals("$w x $h @ $t", original(w, h, t), muestraSinBajarDe(w, h, t))
    }

    @Test
    fun valores_de_referencia_entrada_cromatica() {
        // Cubeta 512 (la que pide colorDePortada): lado decodificado = original / muestra
        assertEquals(1, muestraSinBajarDe(500, 500, 512))    // pequeña: sin reducir
        assertEquals(1, muestraSinBajarDe(1000, 1000, 512))  // 1000 px (casi el doble)
        assertEquals(2, muestraSinBajarDe(1024, 1024, 512))  // 512 px exactos
        assertEquals(2, muestraSinBajarDe(1400, 1400, 512))  // 700 px
        assertEquals(2, muestraSinBajarDe(3000, 1500, 512))  // manda el lado corto: 1500x750
        assertEquals(4, muestraSinBajarDe(3000, 3000, 512))  // 750 px
        assertEquals(8, muestraSinBajarDe(5000, 5000, 512))  // 625 px
        // Cubeta 1024 (también puede llegar al color si ya estaba en memoria)
        assertEquals(1, muestraSinBajarDe(1500, 1500, 1024))
        assertEquals(2, muestraSinBajarDe(3000, 3000, 1024))
        // Reproductor (1440)
        assertEquals(1, muestraSinBajarDe(2879, 2879, 1440))
        assertEquals(2, muestraSinBajarDe(2880, 2880, 1440))
    }
}
