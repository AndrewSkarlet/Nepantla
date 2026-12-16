package com.project.nepantla.artistas

import com.project.nepantla.Cancion
import com.project.nepantla.agruparAlbumes
import com.project.nepantla.cancion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Casos tomados de los metadatos REALES de MediaStore del Motorola (diagnóstico de «Cachirula, …»).
// La resolución es una capa aparte: los créditos originales no se tocan.
class CreditosRealesTest {
    private var n = 1L
    private fun c(titulo: String, artista: String, album: String, albumId: Long, albumArtist: String?) =
        cancion(n++, titulo, artista, album, albumId = albumId, artistaAlbum = albumArtist)

    private fun agrupar(
        canciones: List<Cancion>,
        correcciones: CorreccionesArtistas = SinCorrecciones,
        externa: (String) -> Boolean = { false }
    ) = agruparArtistas(canciones, agruparAlbumes(canciones), correcciones, externa)

    private fun BibliotecaArtistas.por(nombre: String) = artistas.firstOrNull { it.clave == NombresArtista.clave(nombre) }
    private fun BibliotecaArtistas.nombres() = artistas.map { it.nombre }
    private fun Artista.titulos() = canciones.map { it.titulo }.sorted()
    private fun Artista.aparece() = apareceEn.map { it.titulo }.sorted()

    // ---------- El mundo de Cachirula ----------

    private val sexolandia = 1L
    private val frio = 2L
    private val mix = 3L
    private val obsesion = 4L
    private val ronroneame = 5L

    private val mundoCachirula: List<Cancion> = listOf(
        // Álbum de la pareja: Album Artist «Cachirula, Loojan»
        c("Intro", "Cachirula, Loojan", "SEXOLANDIA", sexolandia, "Cachirula, Loojan"),
        c("SEKS", "Cachirula, Loojan, Ruzzo doblezz", "SEXOLANDIA", sexolandia, "Cachirula, Loojan"),
        c("Chaka", "Cachirula, Loojan, Doony Graff", "SEXOLANDIA", sexolandia, "Cachirula, Loojan"),
        c("Enrola", "Cachirula, Loojan, Alnz G", "SEXOLANDIA", sexolandia, "Cachirula, Loojan"),
        c("BEIBY (Remix)", "Cachirula, Loojan, El Malilla", "SEXOLANDIA", sexolandia, "Cachirula, Loojan"),
        c("Doble D", "Cachirula, Morrow, Emex, Loojan, 8.am", "SEXOLANDIA", sexolandia, "Cachirula, Loojan"),
        // Un álbum solo de Cachirula, con una pista junto a Loojan
        c("Dime si recuerdas", "Cachirula, Loojan", "FRÍO", frio, "Cachirula"),
        c("Frío", "Cachirula", "FRÍO", frio, "Cachirula"),
        c("Soledad", "Cachirula", "FRÍO", frio, "Cachirula"),
        // Un mix: el álbum es de Cachirula; Loojan y otros son participantes
        c("Intro (Mixed)", "Cachirula & LOOJAN", "Mix", mix, "Cachirula"),
        c("BEIBY (Mixed)", "Cachirula, El Malilla & LOOJAN", "Mix", mix, "Cachirula"),
        c("Ñero (Mixed)", "Cachirula, Alu Mix & LOOJAN", "Mix", mix, "Cachirula"),
        c("Chris 1", "Cachirula, Chris Redd", "Mix", mix, "Cachirula"),
        c("Chris 2", "Cachirula & Chris Redd", "Mix", mix, "Cachirula"),
        // Otro grupo de colaboradores: Doony Graff aparece en combinaciones distintas
        c("Esclavaremix", "Yeyo", "#2016", obsesion, "La Obsesion, Yeyo & Doony Graff"),
        c("Doony 1", "La Obsesion, Yeyo & Doony Graff", "#2016", obsesion, "La Obsesion, Yeyo & Doony Graff"),
        c("Doony 2", "Yeyo & Doony Graff", "#2016", obsesion, "La Obsesion, Yeyo & Doony Graff"),
        // El Malilla en una combinación distinta (segunda firma)
        c("Ronroneame (Remix)", "Ruzzo Doblezz, El Bogueto, El Malilla & LOOJAN feat. Cachirula & Dj Drewther", "Ronroneame (Remix)", ronroneame,
            "Ruzzo Doblezz, El Bogueto, El Malilla & LOOJAN feat. Cachirula & Dj Drewther")
    )

    private val bibCachirula by lazy { agrupar(mundoCachirula) }

    @Test fun `las colaboraciones de Cachirula no crean identidades por cada combinacion`() {
        assertTrue("hay identidades con coma: ${bibCachirula.nombres()}", bibCachirula.artistas.none { ',' in it.nombre || '&' in it.nombre })
        // Cachirula tiene muchas combinaciones pero una sola identidad
        assertEquals(1, bibCachirula.artistas.count { it.clave == "cachirula" })
    }

    @Test fun `Loojan que nunca aparece solo se reconoce por la diversidad de sus colaboraciones`() {
        val loojan = bibCachirula.por("Loojan")
        assertNotNull(loojan)
        assertEquals(Evidencia.COLABORACIONES, loojan!!.evidencia)
        assertTrue(loojan.verificado)
        // Su nombre sale con la grafía más usada, no con las variantes de mayúsculas
        assertEquals("Loojan", loojan.nombre)
    }

    @Test fun `Cachirula tiene evidencia individual`() {
        assertEquals(Evidencia.INDIVIDUAL, bibCachirula.por("Cachirula")!!.evidencia)
    }

    @Test fun `Doony Graff y El Malilla se reconocen por combinaciones distintas`() {
        assertNotNull(bibCachirula.por("Doony Graff"))
        assertNotNull(bibCachirula.por("El Malilla"))
        assertEquals(Evidencia.COLABORACIONES, bibCachirula.por("Doony Graff")!!.evidencia)
    }

    @Test fun `un nombre que aparece en una sola combinacion queda sin resolver y no se inventa su identidad`() {
        assertNull(bibCachirula.por("Chris Redd"))
        assertNull(bibCachirula.por("Alnz G"))
        val credito = bibCachirula.creditos["Cachirula, Chris Redd"]!!
        assertEquals(TipoCredito.COLABORACION, credito.tipo)
        assertEquals(listOf("cachirula"), credito.participantes.map { it.clave })
        assertEquals(listOf("Chris Redd"), credito.sinResolver)
    }

    @Test fun `con muchas partes solo se reconocen las que tienen evidencia`() {
        val credito = bibCachirula.creditos["Cachirula, Morrow, Emex, Loojan, 8.am"]!!
        assertEquals(listOf("cachirula", "loojan"), credito.participantes.map { it.clave })
        assertEquals(listOf("Morrow", "Emex", "8.am"), credito.sinResolver)
    }

    @Test fun `los creditos originales de MediaStore no se modifican`() {
        mundoCachirula.forEach { s ->
            val r = bibCachirula.credito(s)
            assertEquals(s.artista, r.textoOriginal)
        }
        assertEquals("Cachirula, Morrow, Emex, Loojan, 8.am", mundoCachirula.first { it.titulo == "Doble D" }.artista)
    }

    @Test fun `todos los participantes identificados encuentran la cancion en sus Canciones`() {
        val cachirula = bibCachirula.por("Cachirula")!!
        val loojan = bibCachirula.por("Loojan")!!
        val doony = bibCachirula.por("Doony Graff")!!
        assertTrue("Chaka" in cachirula.titulos())
        assertTrue("Chaka" in loojan.titulos())
        assertTrue("Chaka" in doony.titulos())
        assertTrue("Doble D" in loojan.titulos())
    }

    @Test fun `Album Artist agrupa el album pero no excluye a los demas interpretes`() {
        // SEXOLANDIA es de Cachirula Y de Loojan (Album Artist «Cachirula, Loojan»)
        assertTrue(bibCachirula.por("Cachirula")!!.albumes.any { it.nombre == "SEXOLANDIA" })
        assertTrue(bibCachirula.por("Loojan")!!.albumes.any { it.nombre == "SEXOLANDIA" })
        // Doony Graff canta en él pero no es dueño
        assertFalse(bibCachirula.por("Doony Graff")!!.albumes.any { it.nombre == "SEXOLANDIA" })
        // El mix es solo de Cachirula, aunque Loojan cante en él
        assertFalse(bibCachirula.por("Loojan")!!.albumes.any { it.nombre == "Mix" })
        assertTrue(bibCachirula.por("Cachirula")!!.albumes.any { it.nombre == "Mix" })
    }

    @Test fun `Aparece en reune colaboraciones participaciones y recopilaciones`() {
        val loojan = bibCachirula.por("Loojan")!!
        // En el mix (álbum de otro) Loojan solo participa
        assertTrue("Intro (Mixed)" in loojan.aparece())
        assertTrue("BEIBY (Mixed)" in loojan.aparece())
        // En su propio álbum no se repite en «Aparece en»
        assertFalse("Intro" in loojan.aparece())
        val doony = bibCachirula.por("Doony Graff")!!
        assertTrue("Chaka" in doony.aparece())
        // Cachirula no aparece en sus propios álbumes
        assertFalse("Chaka" in bibCachirula.por("Cachirula")!!.aparece())
    }

    @Test fun `ninguna seccion repite una cancion`() {
        bibCachirula.artistas.forEach { a ->
            assertEquals(a.nombre, a.canciones.size, a.canciones.map { it.id }.distinct().size)
            assertEquals(a.nombre, a.apareceEn.size, a.apareceEn.map { it.id }.distinct().size)
        }
        // Un crédito que repite al mismo artista no lo duplica
        val rep = agrupar(listOf(
            c("Solo", "Cachirula", "S", 9, "Cachirula"), c("Solo2", "Cachirula", "S", 9, "Cachirula"),
            c("Dup", "Cachirula, LOOJAN & Loojan", "D", 10, null), c("Dup2", "Loojan, Cachirula", "D", 10, null),
            c("Dup3", "Cachirula & Loojan, Joss", "E", 11, null)
        ))
        assertEquals(1, rep.por("Cachirula")!!.canciones.count { it.titulo == "Dup" })
    }

    // ---------- Nombres colectivos legítimos ----------

    @Test fun `Earth Wind and Fire y Tyler The Creator se conservan enteros`() {
        val lista = listOf(
            c("September", "Earth, Wind & Fire", "Greatest Hits", 20, "Earth, Wind & Fire"),
            c("Boogie Wonderland", "Earth, Wind & Fire", "Greatest Hits", 20, "Earth, Wind & Fire"),
            c("Yonkers", "Tyler, The Creator", "Goblin", 21, "Tyler, The Creator"),
            c("EARFQUAKE", "Tyler, The Creator", "IGOR", 22, "Tyler, The Creator")
        )
        val bib = agrupar(lista)
        assertEquals(listOf("Earth, Wind & Fire", "Tyler, The Creator"), bib.nombres())
        listOf("earth", "wind", "fire", "tyler", "the creator").forEach { assertNull(it, bib.por(it)) }
        assertEquals(TipoCredito.INDIVIDUAL, bib.creditos["Earth, Wind & Fire"]!!.tipo)
        assertEquals(2, bib.por("Earth, Wind & Fire")!!.canciones.size)
    }

    @Test fun `un artista suelto con el nombre de un integrante no parte a un colectivo conocido`() {
        // Existe un artista llamado «Wind» y otro «Tyler»: aun así los colectivos conocidos no se dividen
        val lista = listOf(
            c("September", "Earth, Wind & Fire", "GH", 20, "Earth, Wind & Fire"),
            c("Aire", "Wind", "Aire", 23, "Wind"), c("Aire2", "Wind", "Aire", 23, "Wind"),
            c("Yonkers", "Tyler, The Creator", "Goblin", 21, "Tyler, The Creator"),
            c("Otro", "Tyler", "Otro", 24, "Tyler")
        )
        val bib = agrupar(lista)
        assertEquals(listOf("September"), bib.por("Earth, Wind & Fire")!!.titulos())
        assertEquals(listOf("Yonkers"), bib.por("Tyler, The Creator")!!.titulos())
        assertEquals(listOf("Aire", "Aire2"), bib.por("Wind")!!.titulos())
    }

    @Test fun `un colectivo desconocido sin evidencia de sus partes tampoco se divide`() {
        val lista = listOf(
            c("a", "Crosby, Stills & Nash", "CSN", 30, "Crosby, Stills & Nash"),
            c("b", "Crosby, Stills & Nash", "CSN", 30, "Crosby, Stills & Nash")
        )
        val bib = agrupar(lista)
        assertEquals(listOf("Crosby, Stills & Nash"), bib.nombres())
        assertFalse(bib.artistas.single().verificado) // no sabemos si es colectivo o colaboración
    }

    @Test fun `KDA y ACDC no se dividen por la barra pegada`() {
        assertEquals(listOf("K/DA"), NombresArtista.partes("K/DA"))
        assertEquals(listOf("AC/DC"), NombresArtista.partes("AC/DC"))
        assertEquals(listOf("AC/DC", "Brian Johnson"), NombresArtista.partes("AC/DC & Brian Johnson"))
        assertEquals(listOf("A", "B"), NombresArtista.partes("A / B"))
        val lista = listOf(
            c("Highway", "AC/DC", "HTH", 40, "AC/DC"), c("Thunder", "AC/DC", "HTH", 40, "AC/DC"),
            // K/DA solo aparece en colaboraciones, con compañías distintas
            c("NEVER GOING BACK", "K/DA, League of Legends & i-dle feat. Soyeon & MIYEON", "FIRESTARTER", 41, "K/DA & League of Legends"),
            c("GIRLS", "K/DA, DJ Sona, League of Legends & Sophie Powers feat. sorana & Royal & the Serpent", "FIRESTARTER", 41, "K/DA & League of Legends"),
            c("FIRESTARTER", "K/DA, League of Legends, i-dle & Mimi Webb feat. Sophie Powers, MIYEON & Soyeon", "FIRESTARTER", 41, "K/DA & League of Legends"),
            c("WATCH ME", "K/DA, League of Legends, Mimi Webb & Sophie Powers", "FIRESTARTER", 41, "K/DA & League of Legends")
        )
        val bib = agrupar(lista)
        assertNotNull(bib.por("AC/DC")); assertNull(bib.por("AC")); assertNull(bib.por("DC"))
        assertNotNull(bib.por("K/DA")); assertNull(bib.por("K")); assertNull(bib.por("DA"))
        assertNotNull(bib.por("League of Legends"))
        // El álbum es de K/DA y de League of Legends
        assertTrue(bib.por("K/DA")!!.albumes.any { it.nombre == "FIRESTARTER" })
        assertTrue(bib.por("League of Legends")!!.albumes.any { it.nombre == "FIRESTARTER" })
    }

    // ---------- Peso Pluma y Tito Double P ----------

    private val pesoYTito = listOf(
        c("intro", "Peso Pluma & Tito Double P", "DINASTÍA", 50, "Peso Pluma & Tito Double P"),
        c("dopamina", "Peso Pluma & Tito Double P", "DINASTÍA", 50, "Peso Pluma & Tito Double P"),
        c("7-3", "Peso Pluma & Tito Double P", "DINASTÍA", 50, "Peso Pluma & Tito Double P"),
        c("ME VALE V", "Tito Double P", "ACOMODO", 51, "Tito Double P"),
        c("COCO", "Tito Double P", "ACOMODO", 51, "Tito Double P")
    )

    @Test fun `Tito Double P tiene evidencia individual y Peso Pluma queda sin resolver por ser ambiguo`() {
        val bib = agrupar(pesoYTito)
        val tito = bib.por("Tito Double P")!!
        assertEquals(Evidencia.INDIVIDUAL, tito.evidencia)
        assertNull(bib.por("Peso Pluma"))   // solo aparece con Tito: no hay evidencia propia
        val credito = bib.creditos["Peso Pluma & Tito Double P"]!!
        assertEquals(TipoCredito.COLABORACION, credito.tipo)
        assertEquals(listOf("tito double p"), credito.participantes.map { it.clave })
        assertEquals(listOf("Peso Pluma"), credito.sinResolver)
        // Las canciones de la pareja están en el perfil de Tito, el álbum también
        assertEquals(5, tito.canciones.size)
        assertTrue(tito.albumes.any { it.nombre == "DINASTÍA" })
        // No se creó ninguna identidad con el nombre de la pareja
        assertTrue(bib.artistas.none { '&' in it.nombre })
    }

    @Test fun `una coincidencia fiable de MusicBrainz reconoce a Peso Pluma`() {
        val bib = agrupar(pesoYTito, externa = { it == "peso pluma" })
        val peso = bib.por("Peso Pluma")
        assertNotNull(peso)
        assertEquals(Evidencia.MUSICBRAINZ, peso!!.evidencia)
        assertEquals(3, peso.canciones.size)
        assertTrue(peso.albumes.any { it.nombre == "DINASTÍA" })
        assertEquals(listOf("peso pluma", "tito double p"), bib.creditos["Peso Pluma & Tito Double P"]!!.participantes.map { it.clave })
        assertTrue(bib.creditos["Peso Pluma & Tito Double P"]!!.sinResolver.isEmpty())
        // Tito sigue con su evidencia individual (tiene prioridad sobre la externa)
        assertEquals(Evidencia.INDIVIDUAL, bib.por("Tito Double P")!!.evidencia)
    }

    @Test fun `la coincidencia de MusicBrainz no fusiona nombres parecidos`() {
        val bib = agrupar(pesoYTito, externa = { it == "peso pluma" })
        assertNull(bib.por("Peso"))
        assertNull(bib.por("Pluma"))
    }

    // ---------- Ambiguos y no verificados ----------

    @Test fun `con dos combinaciones pero pocos companeros el caso sigue ambiguo`() {
        val lista = listOf(
            c("a", "Papa Roach & Hanumankind", "Leave", 60, "Papa Roach & Hanumankind"),
            c("b", "Papa Roach & Hanumankind", "Leave", 60, "Papa Roach & Hanumankind"),
            c("c", "Papa Roach & Hanumankind feat. Ana", "Leave", 60, "Papa Roach & Hanumankind")
        )
        val bib = agrupar(lista)
        assertNull(bib.por("Papa Roach")); assertNull(bib.por("Hanumankind"))
        val e = bib.artistas.firstOrNull { it.nombre == "Papa Roach & Hanumankind" }
        assertNotNull(e)
        assertFalse(e!!.verificado)
        assertEquals(Evidencia.NINGUNA, e.evidencia)
    }

    @Test fun `un credito completo no verificado aparece individualmente con su nombre original`() {
        val lista = listOf(
            c("Hit", "Nicky Jam & J Balvin feat. Maluma & Ozuna", "X", 70, "Nicky Jam & J Balvin feat. Maluma & Ozuna"),
            c("Tema", "Memphis Cult, Groove Dealers & SPLYXER", "Y", 71, "Memphis Cult, Groove Dealers & SPLYXER")
        )
        val bib = agrupar(lista)
        assertEquals(listOf("Memphis Cult, Groove Dealers & SPLYXER", "Nicky Jam & J Balvin feat. Maluma & Ozuna"), bib.nombres())
        bib.artistas.forEach { assertFalse(it.verificado); assertEquals(1, it.canciones.size) }
        assertEquals(TipoCredito.ENTERO_NO_VERIFICADO, bib.creditos["Nicky Jam & J Balvin feat. Maluma & Ozuna"]!!.tipo)
    }

    @Test fun `un orden distinto del mismo grupo es la misma entrada y no se fusiona por parecido`() {
        val lista = listOf(
            c("a", "Fred again.. & Latin Mafia", "A", 80, null), c("b", "Latin Mafia & Fred again..", "B", 81, null)
        )
        assertEquals(1, agrupar(lista).artistas.size)
        // Un nombre solo PARECIDO no se une
        val parecido = listOf(
            c("a", "Fred again.. & Latin Mafia", "A", 80, null), c("b", "Fred again & Latin Mafias", "B", 81, null)
        )
        assertEquals(2, agrupar(parecido).artistas.size)
    }

    // ---------- Reglas generales ----------

    @Test fun `un artista con credito individual es una identidad verificada`() {
        val bib = agrupar(listOf(c("Solo", "Yeyo", "A", 90, "Yeyo")))
        assertTrue(bib.por("Yeyo")!!.verificado)
        assertEquals(TipoCredito.INDIVIDUAL, bib.creditos["Yeyo"]!!.tipo)
    }

    @Test fun `entre parentesis feat tambien es una colaboracion`() {
        assertEquals(listOf("Drake", "Rihanna"), NombresArtista.partes("Drake (feat. Rihanna)"))
        assertEquals(listOf("Drake", "Rihanna"), NombresArtista.partes("Drake [ft. Rihanna]"))
        val bib = agrupar(listOf(
            c("Hit", "Drake (feat. Rihanna)", "TC", 100, "Drake"), c("Otra", "Drake", "TC", 100, "Drake"),
            c("Diamonds", "Rihanna", "U", 101, "Rihanna")
        ))
        assertEquals(listOf("Drake", "Rihanna"), bib.nombres())
        assertTrue("Hit" in bib.por("Rihanna")!!.titulos())
        assertTrue("Hit" in bib.por("Rihanna")!!.aparece())
    }

    @Test fun `una recopilacion Various Artists no es artista y sus pistas cuelgan de sus interpretes`() {
        val bib = agrupar(listOf(
            c("Uno", "Artista A", "Éxitos", 110, "Various Artists"), c("Dos", "Artista B", "Éxitos", 110, "Various Artists"),
            c("Tres", "Artista A", "Mi disco", 111, "Artista A")
        ))
        assertEquals(listOf("Artista A", "Artista B"), bib.nombres())
        assertTrue(bib.por("Artista A")!!.albumes.none { it.nombre == "Éxitos" })
        assertEquals(listOf("Uno"), bib.por("Artista A")!!.aparece())
        assertEquals(listOf("Dos"), bib.por("Artista B")!!.aparece())
        assertEquals(listOf("Dos"), bib.por("Artista B")!!.titulos())
    }

    @Test fun `la identidad se separa del credito del Album Artist y de los participantes`() {
        val bib = agrupar(mundoCachirula)
        val albumArtist = bib.creditoDeAlbum(mundoCachirula.first { it.album == "SEXOLANDIA" })
        assertNotNull(albumArtist)
        assertEquals("Cachirula, Loojan", albumArtist!!.textoOriginal)
        assertEquals(listOf("cachirula", "loojan"), albumArtist.participantes.map { it.clave })
        assertEquals(listOf("cachirula", "loojan"), bib.duenosDeAlbum(mundoCachirula.first { it.album == "SEXOLANDIA" }))
        assertTrue(bib.duenosDeAlbum(mundoCachirula.first { it.titulo == "Esclavaremix" }).containsAll(listOf("yeyo", "doony graff")))
    }

    @Test fun `una correccion manual puede declarar un nombre completo`() {
        val lista = listOf(
            c("a", "Simon & Garfunkel", "SG", 120, "Simon & Garfunkel"),
            c("b", "Simon", "S", 121, "Simon"), c("c", "Simon", "S", 121, "Simon"),
            c("d", "Garfunkel", "G", 122, "Garfunkel")
        )
        // Sin ayuda, «Simon» y «Garfunkel» tienen evidencia individual y el dúo se reparte
        assertNotNull(agrupar(lista).por("Simon"))
        assertNull(agrupar(lista).por("Simon & Garfunkel"))
        // Con la corrección, es un nombre completo
        val corr = CorreccionesEnMemoria(emptyMap(), nombresCompletos = setOf("simon garfunkel"))
        assertEquals(listOf("a"), agrupar(lista, corr).por("Simon & Garfunkel")!!.titulos())
    }
}
