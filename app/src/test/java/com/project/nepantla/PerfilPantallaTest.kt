package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Interfaz 1.2.0 #17: Perfil
class PerfilPantallaTest {
    private fun salida(clave: String, nombre: String, ms: Long) = PerfilSalida(clave, nombre, "ENTERO_16", 2, null, "s", ms)
    private val cable = salida("CABLE", "Audífonos con cable", 5)
    private val dac = salida("USB|ka3", "Audífonos USB · KA3", 9)

    @Test
    fun laDeAhoraVaPrimero() {
        val l = misDispositivos(listOf(cable, dac), "CABLE", "Audífonos con cable")
        assertEquals(listOf("CABLE", "USB|ka3"), l.map { it.clave })
        assertEquals(listOf(true, false), l.map { it.enUso })
        assertEquals("16 bits", l[0].formato)
    }

    @Test
    fun laDeAhoraSaleAunqueNoHayaSonado() {
        val l = misDispositivos(listOf(cable, dac), "ALTAVOZ", "Altavoz")
        assertEquals(listOf("Altavoz", "Audífonos USB · KA3", "Audífonos con cable"), l.map { it.nombre })
        assertNull(l[0].formato) // aún no se sabe: no se inventa
        assertTrue(misDispositivos(emptyList(), null, null).isEmpty())
    }

    @Test
    fun iconosPorTipo() {
        assertEquals(R.drawable.ic_usb, iconoDeSalida("USB|ka3"))
        assertEquals(R.drawable.ic_bluetooth, iconoDeSalida(claveSalida(8, "Bocina")!!))
        assertEquals(R.drawable.ic_headphones, iconoDeSalida("CABLE"))
    }

    @Test
    fun loMasEscuchadoPorCancionArtistaYAlbum() {
        val canciones = listOf(cancion(1, "a", "X", "Uno"), cancion(2, "b", "X", "Uno"), cancion(3, "c", "Y", "Dos"), cancion(4, "d", "Z", "Tres"))
        val escuchas = mapOf(1L to Escucha(3, 10), 2L to Escucha(3, 90), 3L to Escucha(5, 1), 99L to Escucha(50, 1))
        assertEquals(listOf("c", "b", "a"), loMasEscuchado(canciones, escuchas, 0).map { it.nombre }) // empate: la que sonó más tiempo
        assertEquals(listOf("X" to 6, "Y" to 5), loMasEscuchado(canciones, escuchas, 1).map { it.nombre to it.veces })
        assertEquals(listOf("Uno", "Dos"), loMasEscuchado(canciones, escuchas, 2).map { it.nombre })
        val muchas = (1L..9L).map { cancion(it, "t$it", "A$it", "D$it") }
        assertEquals(5, loMasEscuchado(muchas, muchas.associate { it.id to Escucha(1, 1) }, 1).size)
    }
}
