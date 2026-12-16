package com.project.nepantla.artistas.musicbrainz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlmacenMusicBrainzTest {
    private val resuelto = EntradaMB(
        "beyonce", EstadoMB.RESUELTO, "m1", "Beyoncé\tKnowles\nX", listOf("Queen B", "ビヨンセ"), "Person", "US", "1997-01-01",
        intentos = 2, consultadoMs = 99
    )

    @Test fun `lo guardado sobrevive a reiniciar, con tabuladores saltos y alfabetos raros`() {
        val p = PersistenciaEnMemoria()
        AlmacenMusicBrainz(p).apply {
            guardar(resuelto)
            guardar(EntradaMB("raro", EstadoMB.AMBIGUO, candidatos = listOf("a", "b"), proximoIntentoMs = 7))
        }
        val otra = AlmacenMusicBrainz(p)
        assertEquals(resuelto, otra["beyonce"])
        assertEquals(listOf("a", "b"), otra["raro"]!!.candidatos)
        assertEquals(2, otra.todas().size)
    }

    @Test fun `un archivo danado se ignora sin romper nada`() {
        val p = PersistenciaEnMemoria("basura\n\t\t\nxx\tNOEXISTE\ty\n" + "a\tRESUELTO\tm\t\t\t\t\t\t\t1\t0\t0")
        val a = AlmacenMusicBrainz(p)
        assertEquals(1, a.todas().size)
        assertEquals("m", a["a"]!!.mbid)
    }

    @Test fun `lo resuelto nunca vuelve a ser pendiente`() {
        val a = AlmacenMusicBrainz(PersistenciaEnMemoria())
        a.guardar(resuelto)
        assertFalse(a.pendiente("beyonce", Long.MAX_VALUE))
        assertTrue(a.pendiente("nuevo", 0))
    }

    @Test fun `sin coincidencia, ambiguo y error esperan su fecha`() {
        val a = AlmacenMusicBrainz(PersistenciaEnMemoria())
        a.guardar(EntradaMB("s", EstadoMB.SIN_COINCIDENCIA, proximoIntentoMs = 1000))
        a.guardar(EntradaMB("e", EstadoMB.ERROR, proximoIntentoMs = 500))
        assertFalse(a.pendiente("s", 999)); assertTrue(a.pendiente("s", 1000))
        assertFalse(a.pendiente("e", 499)); assertTrue(a.pendiente("e", 500))
    }

    @Test fun `el resumen cuenta cada estado y los pendientes`() {
        val a = AlmacenMusicBrainz(PersistenciaEnMemoria())
        a.guardar(resuelto)
        a.guardar(EntradaMB("amb", EstadoMB.AMBIGUO, proximoIntentoMs = 10_000))
        a.guardar(EntradaMB("sin", EstadoMB.SIN_COINCIDENCIA, proximoIntentoMs = 10_000))
        a.guardar(EntradaMB("err", EstadoMB.ERROR, proximoIntentoMs = 0))
        val r = a.resumen(listOf("beyonce", "amb", "sin", "err", "falta"), ahora = 100)
        assertEquals(5, r.total); assertEquals(1, r.resueltos); assertEquals(1, r.ambiguos)
        assertEquals(1, r.sinCoincidencia); assertEquals(1, r.errores)
        assertEquals(2, r.pendientes) // «err» (ya venció) y «falta»
    }

    @Test fun `reintentar quita solo sin coincidencia y errores`() {
        val a = AlmacenMusicBrainz(PersistenciaEnMemoria())
        a.guardar(resuelto)
        a.guardar(EntradaMB("amb", EstadoMB.AMBIGUO))
        a.guardar(EntradaMB("sin", EstadoMB.SIN_COINCIDENCIA, proximoIntentoMs = Long.MAX_VALUE))
        a.guardar(EntradaMB("err", EstadoMB.ERROR, proximoIntentoMs = Long.MAX_VALUE))
        assertEquals(2, a.reintentarSinCoincidenciaYErrores())
        assertEquals(setOf("beyonce", "amb"), a.todas().map { it.clave }.toSet())
    }

    @Test fun `borrar todo deja el almacen vacio y avisa del cambio`() {
        val a = AlmacenMusicBrainz(PersistenciaEnMemoria())
        a.guardar(resuelto)
        val v = a.version.value
        a.borrarTodo()
        assertTrue(a.todas().isEmpty()); assertTrue(a.version.value > v)
    }

    @Test fun `mismo mbid en dos artistas es solo una sugerencia informativa`() {
        val a = AlmacenMusicBrainz(PersistenciaEnMemoria())
        a.guardar(EntradaMB("soda stereo", EstadoMB.RESUELTO, "m9", "Soda Stereo"))
        a.guardar(EntradaMB("s stereo", EstadoMB.RESUELTO, "m9", "Soda Stereo"))
        a.guardar(EntradaMB("otro", EstadoMB.RESUELTO, "m1", "Otro"))
        a.guardar(EntradaMB("fuera", EstadoMB.RESUELTO, "m9", "Soda Stereo"))
        val d = a.posiblesDuplicados(listOf("soda stereo", "s stereo", "otro"))
        assertEquals(1, d.size)
        assertEquals("m9", d.single().mbid)
        assertEquals(listOf("s stereo", "soda stereo"), d.single().claves)
        // No se tocó nada: las entradas siguen separadas
        assertEquals("m9", a["soda stereo"]!!.mbid); assertEquals("m9", a["s stereo"]!!.mbid)
        assertNull(a["soda stereo"]!!.candidatos.firstOrNull())
    }
}
