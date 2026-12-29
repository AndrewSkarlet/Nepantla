package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrosEnCursoTest {
    // Tres partes de una hora
    private fun parte(id: Long) = cancion(id, "Parte $id", "Autora", "El faro").also {
        Cancion::class.java.getDeclaredField("duracionMs").apply { isAccessible = true }.set(it, HORA)
    }
    private val libro = listOf(parte(1), parte(2), parte(3))

    @Test
    fun `sigue en la parte que se oyo al ultimo, no en la mas adelantada`() {
        assertNull(avanceDe(libro, emptyMap()))
        val a = avanceDe(libro, mapOf(1L to PuntoDeLibro(5, 10, terminada = true), 3L to PuntoDeLibro(9, 20), 2L to PuntoDeLibro(HORA / 2, 30)))!!
        assertEquals(1, a.indice)
        assertEquals(HORA / 2, a.ms)
        assertEquals(0.5f, a.fraccion, 0.001f)
        assertEquals("Parte 2 de 3 · faltan 1 h 30 min", textoDeAvance(a, 3))
    }

    @Test
    fun `una parte acabada sigue en la otra desde su principio, y la ultima acaba el libro`() {
        val a = avanceDe(libro, mapOf(1L to PuntoDeLibro(HORA, 10, terminada = true), 2L to PuntoDeLibro(500, 1)))!!
        assertEquals(1 to 0L, a.indice to a.ms)
        assertFalse(a.terminado)
        val b = avanceDe(libro, mapOf(3L to PuntoDeLibro(HORA, 10, terminada = true)))!!
        assertTrue(b.terminado)
        assertEquals(0 to 0L, b.indice to b.ms)
        assertEquals("Terminado", textoDeAvance(b, 3))
    }

    @Test
    fun `los ultimos segundos cuentan como acabada, y un audio sin duracion no`() {
        assertTrue(puntoAl(HORA - 4_000, HORA, 1).terminada)
        assertFalse(puntoAl(HORA - 6_000, HORA, 1).terminada)
        assertFalse(puntoAl(100, 0, 1).terminada)
        assertTrue(puntoAl(100, 0, 1, acabo = true).terminada)
        assertEquals(0L, puntoAl(-5, HORA, 1).ms)
    }

    @Test
    fun `lo guardado vuelve igual, y un dato danado no quita los demas`() {
        val puntos = mapOf(1L to PuntoDeLibro(1234, 99), -7L to PuntoDeLibro(HORA, 100, terminada = true))
        assertEquals(puntos, leerPuntos(escribirPuntos(puntos)))
        val marcas = mapOf(1L to listOf(MarcaDeLibro(10, "La carta", 5), MarcaDeLibro(2_000, "", 6)))
        assertEquals(marcas, leerMarcasDeLibro(escribirMarcasDeLibro(marcas)))
        assertEquals(mapOf(2L to PuntoDeLibro(5, 0)), leerPuntos("""{"1":"x","2":{"ms":5},"3":{"ms":-1},"otra":{"ms":1}}"""))
        assertEquals(emptyMap<Long, PuntoDeLibro>(), leerPuntos("no es json"))
        assertEquals(emptyMap<Long, List<MarcaDeLibro>>(), leerMarcasDeLibro("""{"1":[{"nombre":"sin tiempo"}],"2":5}"""))
    }

    @Test
    fun `las marcas van en orden, y dos toques seguidos ponen una`() {
        val l = listOf(9_000L, 1_000L, 1_400L).fold(emptyList<MarcaDeLibro>()) { l, ms -> conMarca(l, MarcaDeLibro(ms, "", 0)) }
        assertEquals(listOf(1_000L, 9_000L), l.map { it.ms })
    }

    @Test
    fun `al cambiar de id siguen a su archivo`() {
        assertEquals(mapOf(5L to PuntoDeLibro(2, 20)), puntosMudados(mapOf(1L to PuntoDeLibro(9, 10), 5L to PuntoDeLibro(2, 20)), mapOf(1L to 5L)))
        val m = marcasMudadas(mapOf(1L to listOf(MarcaDeLibro(9_000, "b", 0)), 5L to listOf(MarcaDeLibro(1, "a", 0))), mapOf(1L to 5L))
        assertEquals(listOf("a", "b"), m.getValue(5).map { it.nombre })
    }

    @Test
    fun `van en el respaldo con el id del telefono nuevo`() {
        val guardado: AjustesGuardados = mapOf(
            AUDIOLIBROS_NEP to mapOf(
                "marcados" to setOf("1"), LibrosEnCurso.CLAVE_PUNTOS to escribirPuntos(mapOf(1L to PuntoDeLibro(7, 8), 2L to PuntoDeLibro(1, 1))),
                LibrosEnCurso.CLAVE_MARCAS to escribirMarcasDeLibro(mapOf(3L to listOf(MarcaDeLibro(4, "x", 5))))
            )
        )
        assertEquals(setOf(1L, 2L, 3L), idsEnAjustes(guardado))
        assertEquals(TipoAjuste.TEXTO, tipoDeAjuste(AUDIOLIBROS_NEP, LibrosEnCurso.CLAVE_PUNTOS))
        val a = conIdsDeAqui(guardado) { id -> (id + 100).takeIf { id != 2L } }.getValue(AUDIOLIBROS_NEP)
        assertEquals(setOf("101"), a["marcados"])
        assertEquals(mapOf(101L to PuntoDeLibro(7, 8)), leerPuntos(a[LibrosEnCurso.CLAVE_PUNTOS] as String))
        assertEquals(setOf(103L), leerMarcasDeLibro(a[LibrosEnCurso.CLAVE_MARCAS] as String).keys)
    }

    @Test
    fun `en Inicio va primero el que se esta oyendo`() {
        val otros = listOf(GrupoAlbum("a", "A", listOf(parte(8))), GrupoAlbum("b", "B", listOf(parte(9))), GrupoAlbum("f", "Faro", libro))
        val puntos = mapOf(2L to PuntoDeLibro(5, 50), 8L to PuntoDeLibro(HORA, 90, terminada = true))
        assertEquals(listOf("f", "a", "b"), enOrdenDeInicio(otros, puntos).map { it.clave })
    }

    @Test
    fun `pasada la hora se dice con horas`() {
        assertEquals("1:15:20", textoDeTiempo(4_520_000))
        assertEquals("12:34", textoDeTiempo(754_000))
    }

    private companion object { const val HORA = 3_600_000L }
}
