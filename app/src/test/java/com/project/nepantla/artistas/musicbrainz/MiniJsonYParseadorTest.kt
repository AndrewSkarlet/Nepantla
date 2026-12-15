package com.project.nepantla.artistas.musicbrainz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniJsonYParseadorTest {
    @Test fun `lee objetos listas textos con escapes y numeros`() {
        val v = MiniJson.objeto(MiniJson.leer("""{"a":[1,2.5,-3e2],"b":"x\"y\\z\né","c":true,"d":null,"e":{}}"""))!!
        assertEquals(listOf(1.0, 2.5, -300.0), MiniJson.lista(v["a"]))
        assertEquals("x\"y\\z\né", v["b"])
        assertEquals(true, v["c"])
        assertNull(v["d"])
        assertTrue(MiniJson.objeto(v["e"])!!.isEmpty())
    }

    @Test fun `un json roto da error controlado`() {
        for (malo in listOf("", "{", "[1,", """{"a" 1}""", """{"a":"sin cerrar""", "{} x", "tru")) {
            try { MiniJson.leer(malo); throw AssertionError("«$malo» debía fallar") } catch (e: MiniJson.ErrorJson) { }
        }
    }

    private val ARTISTAS = """
        {"created":"2026-01-01","count":2,"offset":0,"artists":[
          {"id":"0383dadf-2a4e-4d10-a46a-e9e041da8eb3","type":"Group","score":100,"name":"Queen","country":"GB",
           "life-span":{"begin":"1970","ended":false},"aliases":[{"name":"クイーン","sort-name":"x"},{"name":"Queen Band"}]},
          {"id":"otro","score":60,"name":"Queens"}
        ]}"""

    @Test fun `parsea candidatos de artistas con alias tipo pais e inicio`() {
        val l = ParseadorMB.artistas(ARTISTAS)
        assertEquals(2, l.size)
        val q = l[0]
        assertEquals("0383dadf-2a4e-4d10-a46a-e9e041da8eb3", q.mbid)
        assertEquals("Queen", q.nombre); assertEquals(100, q.puntaje)
        assertEquals("Group", q.tipo); assertEquals("GB", q.pais); assertEquals("1970", q.inicio)
        assertEquals(listOf("クイーン", "Queen Band"), q.alias)
        assertNull(l[1].tipo); assertNull(l[1].inicio); assertTrue(l[1].alias.isEmpty())
    }

    @Test fun `parsea los artistas de los grupos de lanzamientos`() {
        val ids = ParseadorMB.artistasDeLanzamientos(
            """{"release-groups":[{"title":"A","artist-credit":[{"name":"X","artist":{"id":"id1"}},{"artist":{"id":"id2"}}]},
                {"title":"B","artist-credit":[{"artist":{"id":"id1"}}]}]}"""
        )
        assertEquals(setOf("id1", "id2"), ids)
    }

    @Test fun `una respuesta que no es lo esperado se rechaza`() {
        try { ParseadorMB.artistas("[1,2]"); throw AssertionError() } catch (e: RespuestaInvalidaMB) { }
        try { ParseadorMB.artistas("<html>"); throw AssertionError() } catch (e: RespuestaInvalidaMB) { }
        assertTrue(ParseadorMB.artistas("""{"artists":[]}""").isEmpty())
    }

    @Test fun `el agente identifica la app con la url del proyecto y sin correo`() {
        val a = ClienteMusicBrainzHttp.agente("0.0.2 Alpha")
        assertEquals("Nepantla/0.0.2 Alpha ( https://github.com/AndrewSkarlet/Nepantla )", a)
        assertTrue('@' !in a)
    }
}
