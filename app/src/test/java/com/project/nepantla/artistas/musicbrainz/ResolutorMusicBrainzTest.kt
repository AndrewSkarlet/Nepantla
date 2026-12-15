package com.project.nepantla.artistas.musicbrainz

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResolutorMusicBrainzTest {
    private val AHORA = 5_000L

    private fun resolver(c: ClienteFalso, clave: String = "queen", albumes: List<String> = emptyList()) =
        runBlocking { ResolutorMusicBrainz(c).resolver(clave, albumes, AHORA) }

    @Test fun `un candidato fiable se resuelve y guarda mbid y datos`() {
        val c = ClienteFalso(artistas = { listOf(candidato("m1", "Queen", alias = listOf("Queen Band"))) })
        val e = resolver(c)
        assertEquals(EstadoMB.RESUELTO, e.estado)
        assertEquals("m1", e.mbid); assertEquals("Queen", e.nombre)
        assertEquals("Group", e.tipo); assertEquals("GB", e.pais); assertEquals("1970", e.inicio)
        assertEquals(0L, e.proximoIntentoMs)
    }

    @Test fun `la primera consulta lleva solo el nombre normalizado y ningun album`() {
        val c = ClienteFalso(artistas = { listOf(candidato("m1", "Queen")) })
        resolver(c, albumes = listOf("Jazz", "News of the World"))
        assertEquals(listOf("artista:queen"), c.solicitudes)
    }

    @Test fun `sin candidatos o con puntaje bajo no hay coincidencia y se reintenta en 30 dias`() {
        val vacio = resolver(ClienteFalso(artistas = { emptyList() }))
        assertEquals(EstadoMB.SIN_COINCIDENCIA, vacio.estado)
        assertEquals(AHORA + ResolutorMusicBrainz.TREINTA_DIAS_MS, vacio.proximoIntentoMs)
        val bajo = resolver(ClienteFalso(artistas = { listOf(candidato("m1", "Queen", puntaje = 94)) }))
        assertEquals(EstadoMB.SIN_COINCIDENCIA, bajo.estado)
        assertNull(bajo.mbid)
    }

    @Test fun `un nombre parecido pero distinto no cuenta aunque el puntaje sea alto`() {
        val e = resolver(ClienteFalso(artistas = { listOf(candidato("m1", "Queens", puntaje = 100)) }))
        assertEquals(EstadoMB.SIN_COINCIDENCIA, e.estado)
    }

    @Test fun `el nombre se compara sin acentos ni mayusculas y tambien por alias`() {
        val a = resolver(ClienteFalso(artistas = { listOf(candidato("m1", "BEYONCÉ")) }), clave = "beyonce")
        assertEquals(EstadoMB.RESUELTO, a.estado)
        val b = resolver(ClienteFalso(artistas = { listOf(candidato("m2", "Soda Stereo Official", alias = listOf("Soda Stereo"))) }), clave = "soda stereo")
        assertEquals(EstadoMB.RESUELTO, b.estado)
        assertEquals("m2", b.mbid)
    }

    @Test fun `dos candidatos validos sin album quedan ambiguos y no se elige ninguno`() {
        val c = ClienteFalso(artistas = { listOf(candidato("m1", "Queen"), candidato("m2", "Queen", tipo = "Person")) })
        val e = resolver(c)
        assertEquals(EstadoMB.AMBIGUO, e.estado)
        assertNull(e.mbid)
        assertEquals(listOf("m1", "m2"), e.candidatos)
    }

    @Test fun `los albumes solo se usan para desempatar y resuelven si uno solo coincide`() {
        val c = ClienteFalso(
            artistas = { listOf(candidato("m1", "Queen"), candidato("m2", "Queen")) },
            albumes = { _, album -> if (album == "Jazz") setOf("m2") else emptySet() }
        )
        val e = resolver(c, albumes = listOf("Disco raro", "Jazz"))
        assertEquals(EstadoMB.RESUELTO, e.estado)
        assertEquals("m2", e.mbid)
        assertEquals(listOf("artista:queen", "album:queen|Disco raro", "album:queen|Jazz"), c.solicitudes)
    }

    @Test fun `si los albumes no deciden sigue ambiguo`() {
        val c = ClienteFalso(
            artistas = { listOf(candidato("m1", "Queen"), candidato("m2", "Queen")) },
            albumes = { _, _ -> setOf("m1", "m2") }
        )
        val e = resolver(c, albumes = listOf("Jazz"))
        assertEquals(EstadoMB.AMBIGUO, e.estado)
        assertEquals(listOf("m1", "m2"), e.candidatos)
    }

    @Test fun `se limita la cantidad de albumes enviados`() {
        val c = ClienteFalso(artistas = { listOf(candidato("m1", "Queen"), candidato("m2", "Queen")) })
        resolver(c, albumes = (1..10).map { "A$it" })
        assertEquals(1 + 3, c.solicitudes.size)
    }

    @Test fun `los errores del cliente se propagan sin guardar nada`() {
        val c = ClienteFalso(artistas = { throw SinConexionMB() })
        try { resolver(c); throw AssertionError() } catch (e: SinConexionMB) { assertTrue(true) }
    }
}
