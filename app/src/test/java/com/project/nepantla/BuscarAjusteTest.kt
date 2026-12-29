package com.project.nepantla

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuscarAjusteTest {
    private fun titulos(q: String) = buscarAjustes(q).map { it.titulo }

    @Test
    fun `se encuentra sin acentos, por otro nombre y por el lugar`() {
        assertEquals("Mis audífonos", titulos("audifonos").first())
        assertTrue("Volumen parejo" in titulos("replaygain"))
        assertTrue("Cambio de canción" in titulos("GAPLESS"))
        assertTrue("Omitir grabaciones" in titulos("biblioteca grabaciones"))
    }

    @Test
    fun `sin escribir nada no sale nada, y una palabra se busca desde su inicio`() {
        assertTrue(titulos("  ").isEmpty())
        assertTrue(titulos("zzz").isEmpty())
        assertTrue(titulos("ualizador").isEmpty())
    }

    @Test
    fun `lo que cambio de pagina se encuentra en la nueva`() {
        assertEquals(SeccionAjustes.TEMAS, buscarAjustes("temas").first { it.titulo == "Temas" }.seccion)
        assertEquals(SeccionAjustes.CARPETAS, buscarAjustes("agregar carpeta").first().seccion)
        assertEquals(SeccionAjustes.COMPORTAMIENTO, buscarAjustes("visualizador").first().seccion)
    }

    // Si alguien le cambia el nombre a un ajuste, la lupa lo seguiría anunciando con el de antes
    @Test
    fun `cada titulo existe en la app`() {
        val codigo = File("src/main/java/com/project/nepantla").listFiles { f -> f.extension == "kt" && f.name != "BuscarAjuste.kt" }!!.joinToString("\n") { it.readText() }
        assertEquals(emptyList<String>(), AJUSTES_BUSCABLES.map { it.titulo }.filter { "\"$it" !in codigo })
    }
}
