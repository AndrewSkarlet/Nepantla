package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// «Mis audífonos»: la lista que lleva la app, entera
class MisAudifonosTest {
    private val catalogo by lazy { File("src/main/assets/$ARCHIVO_AUDIFONOS").useLines { CatalogoAudifonos.leer(it) } }
    private fun nombres(texto: String) = catalogo.buscar(texto).map { it.nombre }

    @Test fun `todas las mediciones caben en el ecualizador`() {
        assertTrue(catalogo.modelos.size > 6000)
        val ajustes = catalogo.modelos.flatMap { m -> m.mediciones.map { m.nombre to it.ajuste() } }
        val mal = ajustes.filter { (_, a) -> validarPerfilEq(a.perfil).isNotEmpty() }.map { it.first }
        assertEquals(emptyList<String>(), mal)
        assertTrue("${ajustes.count { it.second.recortado }} recortadas", ajustes.count { it.second.recortado } in 1..300)
    }

    @Test fun `da lo mismo que importar el archivo de AutoEq`() {
        val texto = "AutoEq x\n=Alguien\tGRAS 43AG-7 over-ear\nMarca Uno\n\t0\t-61\tL105 55 70;3200 -40 200;H10000 160 70\n"
        val m = CatalogoAudifonos.leer(texto.lineSequence()).modelos.single().mediciones.single()
        val importado = ApoEq.importar(
            "Preamp: -6.1 dB\nFilter 1: ON LSC Fc 105 Hz Gain 5.5 dB Q 0.70\nFilter 2: ON PK Fc 3200 Hz Gain -4.0 dB Q 2.00\nFilter 3: ON HSC Fc 10000 Hz Gain 15.0 dB Q 0.70"
        ).valor!!.perfil
        assertEquals(importado, m.ajuste().perfil)
        assertTrue("pedía 16 dB", m.ajuste().recortado)
        assertEquals("Diadema · medido por Alguien con GRAS 43AG-7", m.fuente.texto)
    }

    @Test fun `busca por marca o modelo, con o sin guiones`() {
        for (t in listOf("wh1000xm4", "WH-1000XM4", "sony xm4", "xm4 SONY")) assertTrue(t, nombres(t).any { "WH-1000XM4" in it })
        assertEquals("el que se escribió va primero", "Moondrop Starfield", nombres("moondrop starfield").first())
        assertTrue(nombres("moondrop starfield").size > 1)
        assertEquals(emptyList<String>(), nombres("  "))
        assertEquals(emptyList<String>(), nombres("no existe este modelo"))
    }

    @Test fun `lo danado se salta`() {
        val c = CatalogoAudifonos.leer("AutoEq x\n=A\tin-ear\n\t0\t0\t100 0 70\nSin nada\nRoto\n\t9\t0\t100 0 70\n\t0\tx\t100 0 70\nBueno\n\t0\t0\t100 0 70".lineSequence())
        assertEquals(listOf("Bueno"), c.modelos.map { it.nombre })
        assertFalse(c.modelos[0].mediciones[0].ajuste().recortado)
    }
}
