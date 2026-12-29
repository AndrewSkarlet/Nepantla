package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VerPorCarpetasTest {
    private fun en(id: Long, ruta: String?, pista: Int = 0) = cancion(id, "Canción $id", "Artista", "Álbum").also {
        for ((k, v) in mapOf("ruta" to ruta, "pista" to pista)) Cancion::class.java.getDeclaredField(k).apply { isAccessible = true }.set(it, v)
    }

    private val memorias = carpetasDeMusica(
        listOf(
            en(1, "/storage/emulated/0/Music/Luna/b.flac"), en(2, "/storage/emulated/0/Music/Luna/a.flac"), en(3, "primary:Music/suelta.ape"),
            en(4, "/storage/AB12-34CD/Discos/x.mp3"), en(5, null), en(6, "/storage/emulated/0/sola.mp3")
        )
    )

    @Test
    fun `cada memoria va aparte y lo que no tiene ruta no sale`() {
        assertEquals(listOf("En este teléfono", "En la tarjeta SD"), memorias.map { it.titulo })
        assertEquals(listOf("Music", "Fuera de carpetas"), memorias[0].carpetas.map { it.nombre })
        assertEquals(5, memorias.sumOf { m -> m.carpetas.sumOf { it.todas.size } })
    }

    @Test
    fun `una carpeta suma lo que tiene dentro, y sus canciones van por nombre de archivo`() {
        val music = memorias[0].carpetas.first()
        assertEquals("3 canciones · 1 carpeta", detalleDeCarpeta(music))
        assertEquals(listOf(2L, 1L, 3L), music.todas.map { it.id })
        assertEquals(listOf(3L), music.canciones.map { it.id })
    }

    @Test
    fun `las pistas de un disco en un solo archivo van en su orden`() {
        val disco = carpetasDeMusica(listOf(en(8, "/storage/emulated/0/Music/d.flac", 2), en(9, "/storage/emulated/0/Music/d.flac", 1)))
        assertEquals(listOf(9L, 8L), disco[0].carpetas[0].canciones.map { it.id })
    }

    @Test
    fun `el camino a una carpeta, y a una que ya no esta`() {
        assertEquals(listOf("Music", "Luna"), caminoACarpeta(memorias, "/storage/emulated/0/Music/Luna").map { it.nombre })
        assertEquals(listOf("Fuera de carpetas"), caminoACarpeta(memorias, "/storage/emulated/0").map { it.nombre })
        assertTrue(caminoACarpeta(memorias, "/storage/emulated/0/Lun").isEmpty())
    }

    @Test
    fun `cada etiqueta quita solo su filtro`() {
        val f = FiltrosAvanzados(generos = setOf("Rock"), formatos = setOf("FLAC"), anioDesde = 1990, estrellasDesde = 4)
        assertEquals(listOf("Rock", "Desde 1990", "4 o más estrellas", "FLAC"), etiquetasDe(f).map { it.first })
        assertEquals(f.copy(generos = emptySet()), etiquetasDe(f).first().second)
        assertTrue(etiquetasDe(FiltrosAvanzados()).isEmpty())
    }
}
