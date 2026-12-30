package com.project.nepantla

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModosRepeticionTest {
    private val M = ModoRepeticion

    @Test fun `el boton los recorre en orden y vuelve a empezar`() {
        assertEquals(
            listOf("Una y parar", "Repetir lista", "Continua", "Repetir canción", "Bucle", "Hasta el final"),
            generateSequence(ModoRepeticion.HASTA_EL_FINAL) { it.siguiente() }.drop(1).take(6).map { it.titulo }.toList()
        )
    }

    // En «A continuación» están juntos: ninguno puede confundirse con el botón de ∞
    @Test fun `cada modo tiene su icono y ninguno es el de la fila sin fin`() {
        val iconos = ModoRepeticion.entries.map { it.icono }
        assertEquals(iconos.size, iconos.toSet().size)
        assertFalse(R.drawable.ic_all_inclusive in iconos)
    }

    @Test fun `a Media3 se le dice el mas parecido`() {
        assertEquals(
            listOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL, Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_ALL),
            ModoRepeticion.entries.map { it.media3 }
        )
        // Un control que repite lo que ya hay no quita el modo; otro sí
        assertEquals(ModoRepeticion.CONTINUA, M.deMedia3(Player.REPEAT_MODE_OFF, ModoRepeticion.CONTINUA))
        assertEquals(ModoRepeticion.REPETIR_CANCION, M.deMedia3(Player.REPEAT_MODE_ONE, ModoRepeticion.CONTINUA))
        assertEquals(ModoRepeticion.REPETIR_LISTA, M.deMedia3(Player.REPEAT_MODE_ALL, ModoRepeticion.UNA_Y_PARAR))
        assertEquals(ModoRepeticion.HASTA_EL_FINAL, M.deMedia3(Player.REPEAT_MODE_OFF, ModoRepeticion.BUCLE))
    }

    @Test fun `las colas de antes conservan su modo`() {
        // Guardaban la constante de Media3
        assertEquals(ModoRepeticion.HASTA_EL_FINAL, M.deCodigo(Player.REPEAT_MODE_OFF))
        assertEquals(ModoRepeticion.REPETIR_CANCION, M.deCodigo(Player.REPEAT_MODE_ONE))
        assertEquals(ModoRepeticion.REPETIR_LISTA, M.deCodigo(Player.REPEAT_MODE_ALL))
        ModoRepeticion.entries.forEach { assertEquals(it, M.deCodigo(it.codigo)) }
        assertEquals("uno de una versión futura", ModoRepeticion.HASTA_EL_FINAL, M.deCodigo(99))
        assertEquals(6, ModoRepeticion.entries.map { it.codigo }.toSet().size)
    }

    @Test fun `el modo se guarda y se lee con la cola`() = BaseSqlPrueba().use { b ->
        TablasCola.crear(b)
        val t = TablasCola(b)
        val filas = listOf(FilaCola(10, null, null, ORIGEN_CANCIONES))
        t.escribir(filas, EstadoCola(VERSION_COLA_GUARDADA, 0, 10, 0, ModoRepeticion.BUCLE.codigo, false), null, 1)
        val (leidas, estado, _) = t.leer()
        assertEquals(filas, leidas)
        assertEquals(ModoRepeticion.BUCLE, M.deCodigo(planRestauracion(leidas, estado) { true }!!.repeticion))
    }

    @Test fun `en una playlist Continua acaba al final y Bucle repite la lista`() {
        assertFalse(sigueConLaBiblioteca(ModoRepeticion.CONTINUA, OrigenFila.PLAYLIST))
        assertEquals(Player.REPEAT_MODE_OFF, repeticionDeLaFila(ModoRepeticion.CONTINUA, OrigenFila.PLAYLIST, false))
        assertEquals(Player.REPEAT_MODE_ALL, repeticionDeLaFila(ModoRepeticion.BUCLE, OrigenFila.PLAYLIST, false))
        // Fuera de una playlist Bucle no vuelve al principio de la fila, salvo que no haya con qué seguir
        assertEquals(Player.REPEAT_MODE_OFF, repeticionDeLaFila(ModoRepeticion.BUCLE, OrigenFila.ALBUM, false))
        assertEquals(Player.REPEAT_MODE_ALL, repeticionDeLaFila(ModoRepeticion.BUCLE, OrigenFila.ALBUM, true))
        assertEquals(Player.REPEAT_MODE_ALL, repeticionDeLaFila(ModoRepeticion.REPETIR_LISTA, OrigenFila.CANCIONES, false))
        for (m in ModoRepeticion.entries - ModoRepeticion.CONTINUA - ModoRepeticion.BUCLE) assertFalse(sigueConLaBiblioteca(m, OrigenFila.ALBUM))
    }

    private val a = listOf(pista(2, "dos", "A", pista = 2, albumId = 1), pista(1, "uno", "A", pista = 1, albumId = 1))
    private val b = listOf(pista(3, "tres", "B", pista = 1, albumId = 2))
    private val orden = OrdenDeBiblioteca(agruparAlbumes(b + a), listOf(a[0], b[0], a[1])) // canciones: 2, 3, 1

    private fun sigue(modo: ModoRepeticion, origen: OrigenFila, album: String?, vararg fila: Long) =
        continuacion(modo, origen, album, fila.toSet(), orden).map { it.id }

    @Test fun `Continua pasa al siguiente album y se detiene en el ultimo`() {
        assertEquals(listOf(3L), sigue(ModoRepeticion.CONTINUA, OrigenFila.ALBUM, a[0].identidadAlbum))
        assertTrue(sigue(ModoRepeticion.CONTINUA, OrigenFila.ALBUM, b[0].identidadAlbum).isEmpty())
        assertEquals("Bucle vuelve al primero, por número de pista", listOf(1L, 2L), sigue(ModoRepeticion.BUCLE, OrigenFila.ALBUM, b[0].identidadAlbum))
        assertTrue("un álbum que no está en la biblioteca", sigue(ModoRepeticion.BUCLE, OrigenFila.ALBUM, "id:99").isEmpty())
    }

    @Test fun `desde Canciones sigue el orden de Canciones`() {
        assertEquals(listOf(3L, 1L), sigue(ModoRepeticion.CONTINUA, OrigenFila.CANCIONES, null, 2L))
        assertEquals("con el aleatorio cuenta la más avanzada", listOf(1L), sigue(ModoRepeticion.CONTINUA, OrigenFila.CANCIONES, null, 3L, 2L))
        assertTrue(sigue(ModoRepeticion.CONTINUA, OrigenFila.CANCIONES, null, 1L, 2L).isEmpty())
        assertEquals(listOf(2L, 3L, 1L), sigue(ModoRepeticion.BUCLE, OrigenFila.CANCIONES, null, 1L))
    }

    private fun antes(modo: ModoRepeticion, origen: OrigenFila, album: String?, vararg fila: Long) =
        continuacionHaciaAtras(modo, origen, album, fila.toSet(), orden).map { it.id }

    // En la primera de la fila, «anterior» no hacía nada: no había álbum atrás
    @Test fun `hacia atras va el album anterior, y anterior llega a su ultima cancion`() {
        assertEquals(listOf(1L, 2L), antes(ModoRepeticion.CONTINUA, OrigenFila.ALBUM, b[0].identidadAlbum))
        assertTrue("el primero de la biblioteca", antes(ModoRepeticion.CONTINUA, OrigenFila.ALBUM, a[0].identidadAlbum).isEmpty())
        assertEquals("Bucle da la vuelta", listOf(3L), antes(ModoRepeticion.BUCLE, OrigenFila.ALBUM, a[0].identidadAlbum))
        assertTrue("un álbum que no está en la biblioteca", antes(ModoRepeticion.BUCLE, OrigenFila.ALBUM, "id:99").isEmpty())
        assertEquals("en Canciones, las de antes", listOf(2L, 3L), antes(ModoRepeticion.CONTINUA, OrigenFila.CANCIONES, null, 1L))
        assertTrue(antes(ModoRepeticion.BUCLE, OrigenFila.CANCIONES, null, 1L, 2L, 3L).isEmpty())
        assertTrue(antes(ModoRepeticion.CONTINUA, OrigenFila.PLAYLIST, b[0].identidadAlbum).isEmpty())
        assertTrue(antes(ModoRepeticion.HASTA_EL_FINAL, OrigenFila.ALBUM, b[0].identidadAlbum).isEmpty())
    }

    @Test fun `los demas modos no agregan nada`() {
        for (m in ModoRepeticion.entries - ModoRepeticion.CONTINUA - ModoRepeticion.BUCLE) assertTrue(sigue(m, OrigenFila.ALBUM, a[0].identidadAlbum).isEmpty())
        assertTrue(sigue(ModoRepeticion.CONTINUA, OrigenFila.PLAYLIST, a[0].identidadAlbum).isEmpty())
    }
}
