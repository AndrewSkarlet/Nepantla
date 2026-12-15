package com.project.nepantla.artistas.musicbrainz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InfoMusicBrainzTest {
    @Test fun `tipo pais y año`() {
        val e = EntradaMB("queen", EstadoMB.RESUELTO, "m", "Queen", tipo = "Group", pais = "GB", inicio = "1970-06")
        assertEquals("Grupo · Reino Unido · desde 1970", InfoMusicBrainz.texto(e))
    }

    @Test fun `faltan datos`() {
        assertEquals("Solista", InfoMusicBrainz.texto(EntradaMB("x", EstadoMB.RESUELTO, "m", tipo = "Person")))
        assertNull(InfoMusicBrainz.texto(EntradaMB("x", EstadoMB.RESUELTO, "m")))
    }

    @Test fun `sin resolver no se muestra nada`() {
        assertNull(InfoMusicBrainz.texto(null))
        assertNull(InfoMusicBrainz.texto(EntradaMB("x", EstadoMB.AMBIGUO, tipo = "Group")))
        assertNull(InfoMusicBrainz.texto(EntradaMB("x", EstadoMB.SIN_COINCIDENCIA)))
    }
}
