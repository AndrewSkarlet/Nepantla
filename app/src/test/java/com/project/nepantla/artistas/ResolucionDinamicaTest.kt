package com.project.nepantla.artistas

import com.project.nepantla.Cancion
import com.project.nepantla.agruparAlbumes
import com.project.nepantla.cancion
import com.project.nepantla.artistas.musicbrainz.AlmacenMusicBrainz
import com.project.nepantla.artistas.musicbrainz.EntradaMB
import com.project.nepantla.artistas.musicbrainz.EstadoMB
import com.project.nepantla.artistas.musicbrainz.PersistenciaEnMemoria
import com.project.nepantla.artistas.musicbrainz.confirmado
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Orden distinto de colaboradores, evidencia de MusicBrainz, relaciones que se reconstruyen y
// créditos originales que no cambian.
class ResolucionDinamicaTest {
    private var n = 1L
    private fun c(titulo: String, artista: String, album: String, albumId: Long, albumArtist: String?) =
        cancion(n++, titulo, artista, album, albumId = albumId, artistaAlbum = albumArtist)

    private fun agrupar(canciones: List<Cancion>, externa: (String) -> Boolean = { false }) =
        agruparArtistas(canciones, agruparAlbumes(canciones), SinCorrecciones, externa)

    private fun BibliotecaArtistas.por(nombre: String) = artistas.firstOrNull { it.clave == NombresArtista.clave(nombre) }
    private fun Artista.titulos() = canciones.map { it.titulo }.sorted()
    private fun Artista.aparece() = apareceEn.map { it.titulo }.sorted()

    // Una biblioteca pequeña con colaboradores sin evidencia propia
    private fun biblioteca(): List<Cancion> = listOf(
        c("Solo 1", "Cachirula", "FRÍO", 1, "Cachirula"),
        c("Solo 2", "Cachirula", "FRÍO", 1, "Cachirula"),
        c("Chris 1", "Cachirula, Chris Redd", "Mix", 2, "Cachirula"),
        c("Chris 2", "Cachirula & Chris Redd", "Mix", 2, "Cachirula"),
        c("Pareja 1", "Fred again.. & Latin Mafia", "Pareja", 3, "Fred again.. & Latin Mafia"),
        c("Pareja 2", "Latin Mafia & Fred again..", "Pareja", 3, "Fred again.. & Latin Mafia")
    )

    // ---------- 1. Mismos participantes en distinto orden ----------

    @Test fun `la misma colaboracion en otro orden es una sola entrada y cada cancion conserva su credito`() {
        val lista = biblioteca()
        val bib = agrupar(lista)
        val pareja = bib.artistas.filter { '&' in it.clave }
        assertEquals(1, pareja.size)
        val e = pareja.single()
        assertFalse(e.verificado)
        assertEquals(listOf("Pareja 1", "Pareja 2"), e.titulos())
        // Ambos textos originales siguen intactos, canción por canción
        assertEquals("Fred again.. & Latin Mafia", bib.credito(lista.first { it.titulo == "Pareja 1" }).textoOriginal)
        assertEquals("Latin Mafia & Fred again..", bib.credito(lista.first { it.titulo == "Pareja 2" }).textoOriginal)
        assertEquals(TipoCredito.ENTERO_NO_VERIFICADO, bib.credito(lista.first { it.titulo == "Pareja 2" }).tipo)
        // El álbum es de esa entrada y no se duplica en «Aparece en»
        assertEquals(1, e.albumes.size)
        assertTrue(e.apareceEn.isEmpty())
        // El nombre que se muestra es uno de los dos originales
        assertTrue(e.nombre == "Fred again.. & Latin Mafia" || e.nombre == "Latin Mafia & Fred again..")
    }

    @Test fun `con otro separador y otro orden tambien es la misma entrada`() {
        val lista = listOf(
            c("a", "Ana, Beto", "X", 10, null), c("b", "Beto & Ana", "Y", 11, null), c("c", "Ana feat. Beto", "Z", 12, null)
        )
        val bib = agrupar(lista)
        assertEquals(1, bib.artistas.size)
        assertEquals(3, bib.artistas.single().canciones.size)
        assertEquals(listOf("Ana, Beto", "Beto & Ana", "Ana feat. Beto"), lista.map { bib.credito(it).textoOriginal })
    }

    @Test fun `otro conjunto de participantes no se une`() {
        val lista = listOf(c("a", "Ana & Beto", "X", 10, null), c("b", "Ana & Carla", "Y", 11, null), c("c", "Ana & Beto & Carla", "Z", 12, null))
        assertEquals(3, agrupar(lista).artistas.size)
    }

    // ---------- 4. MusicBrainz resuelve participantes que estaban sin identificar ----------

    @Test fun `los nombres sin resolver son candidatos para confirmar y nada se inventa`() {
        val bib = agrupar(biblioteca())
        assertNull(bib.por("Chris Redd"))
        val cand = bib.candidatos.first { it.clave == "chris redd" }
        assertEquals("Chris Redd", cand.nombre)
        assertEquals(2, cand.creditos)
        assertEquals(listOf("Mix"), cand.albumes)
        // Una identidad ya reconocida no es candidata
        assertTrue(bib.candidatos.none { it.clave == "cachirula" })
        // Más frecuentes primero
        assertEquals(bib.candidatos.sortedByDescending { it.creditos }.map { it.creditos }, bib.candidatos.map { it.creditos })
    }

    @Test fun `una identidad confirmada por MusicBrainz resuelve a quien estaba sin identificar`() {
        val lista = biblioteca()
        val antes = agrupar(lista)
        val despues = agrupar(lista, externa = { it == "chris redd" })
        val chris = despues.por("Chris Redd")
        assertNotNull(chris)
        assertEquals(Evidencia.MUSICBRAINZ, chris!!.evidencia)
        assertTrue(chris.verificado)
        // Sus canciones están en su perfil y, como el álbum es de Cachirula, también en «Aparece en»
        assertEquals(listOf("Chris 1", "Chris 2"), chris.titulos())
        assertEquals(listOf("Chris 1", "Chris 2"), chris.aparece())
        // Los créditos pasan de «sin resolver» a participantes
        val credito = despues.credito(lista.first { it.titulo == "Chris 1" })
        assertEquals(listOf("cachirula", "chris redd"), credito.participantes.map { it.clave })
        assertTrue(credito.sinResolver.isEmpty())
        assertEquals(listOf("Chris Redd"), antes.credito(lista.first { it.titulo == "Chris 1" }).sinResolver)
        // Ya no es candidato
        assertTrue(despues.candidatos.none { it.clave == "chris redd" })
        // Cachirula conserva sus relaciones
        assertEquals(antes.por("Cachirula")!!.titulos(), despues.por("Cachirula")!!.titulos())
        assertEquals(antes.por("Cachirula")!!.albumes.map { it.nombre }, despues.por("Cachirula")!!.albumes.map { it.nombre })
    }

    @Test fun `confirmar las partes de un credito entero lo convierte en colaboracion y reconstruye todo`() {
        val lista = listOf(
            c("Hit", "Nicky Jam & J Balvin feat. Maluma & Ozuna", "Disco", 30, "Nicky Jam & J Balvin feat. Maluma & Ozuna"),
            c("Otro", "Nicky Jam & J Balvin feat. Maluma & Ozuna", "Disco", 30, "Nicky Jam & J Balvin feat. Maluma & Ozuna")
        )
        val antes = agrupar(lista)
        assertEquals(1, antes.artistas.size); assertFalse(antes.artistas.single().verificado)
        // Solo se confirma a uno: el crédito es una colaboración con una parte identificada
        val parcial = agrupar(lista, externa = { it == "j balvin" })
        assertEquals(listOf("J Balvin"), parcial.artistas.map { it.nombre })
        assertEquals(listOf("Nicky Jam", "Maluma", "Ozuna"), parcial.credito(lista[0]).sinResolver)
        assertEquals(2, parcial.por("J Balvin")!!.canciones.size)
        assertEquals(1, parcial.por("J Balvin")!!.albumes.size)
        // Se confirma a los cuatro
        val todos = agrupar(lista, externa = { it in setOf("nicky jam", "j balvin", "maluma", "ozuna") })
        assertEquals(listOf("J Balvin", "Maluma", "Nicky Jam", "Ozuna"), todos.artistas.map { it.nombre })
        todos.artistas.forEach {
            assertEquals(2, it.canciones.size); assertEquals(1, it.albumes.size); assertTrue(it.apareceEn.isEmpty()); assertTrue(it.verificado)
        }
        assertTrue(todos.candidatos.isEmpty())
        // El crédito original sigue idéntico en los tres casos
        listOf(antes, parcial, todos).forEach {
            assertEquals("Nicky Jam & J Balvin feat. Maluma & Ozuna", it.credito(lista[0]).textoOriginal)
        }
    }

    @Test fun `la evidencia individual tiene prioridad sobre la de MusicBrainz`() {
        val lista = biblioteca()
        val bib = agrupar(lista, externa = { it == "cachirula" })
        assertEquals(Evidencia.INDIVIDUAL, bib.por("Cachirula")!!.evidencia)
    }

    // ---------- 5. Lo ambiguo no crea identidades, no fusiona y no cambia créditos ----------

    private fun almacen(vararg e: EntradaMB) = AlmacenMusicBrainz(PersistenciaEnMemoria()).also { a -> e.forEach { a.guardar(it) } }

    @Test fun `solo una coincidencia resuelta y fiable cuenta como evidencia`() {
        val a = almacen(
            EntradaMB("resuelto", EstadoMB.RESUELTO, mbid = "m1"),
            EntradaMB("sin mbid", EstadoMB.RESUELTO),
            EntradaMB("ambiguo", EstadoMB.AMBIGUO, candidatos = listOf("m2", "m3")),
            EntradaMB("nada", EstadoMB.SIN_COINCIDENCIA),
            EntradaMB("error", EstadoMB.ERROR)
        )
        assertTrue(a.confirmado("resuelto"))
        listOf("sin mbid", "ambiguo", "nada", "error", "no existe").forEach { assertFalse(it, a.confirmado(it)) }
    }

    @Test fun `un MusicBrainz ambiguo no crea identidades`() {
        val lista = biblioteca()
        val a = almacen(EntradaMB("chris redd", EstadoMB.AMBIGUO, candidatos = listOf("m2", "m3")))
        val bib = agrupar(lista, externa = a::confirmado)
        assertNull(bib.por("Chris Redd"))
        assertEquals(agrupar(lista).artistas.map { it.id }, bib.artistas.map { it.id })
        assertEquals(listOf("Chris Redd"), bib.credito(lista.first { it.titulo == "Chris 1" }).sinResolver)
    }

    @Test fun `dos identidades con el mismo MBID no se fusionan`() {
        val lista = listOf(
            c("a", "Soda Stereo", "A", 40, "Soda Stereo"), c("b", "S. Stereo", "B", 41, "S. Stereo")
        )
        val a = almacen(EntradaMB("soda stereo", EstadoMB.RESUELTO, mbid = "m9"), EntradaMB("s stereo", EstadoMB.RESUELTO, mbid = "m9"))
        val bib = agrupar(lista, externa = a::confirmado)
        assertEquals(2, bib.artistas.size)
        assertEquals(1, bib.por("Soda Stereo")!!.canciones.size)
        assertEquals(1, bib.por("S. Stereo")!!.canciones.size)
    }

    @Test fun `la confirmacion de un nombre no arrastra a nombres parecidos`() {
        val lista = listOf(c("a", "Cachirula, Chris Redd", "M", 50, "Cachirula"), c("b", "Cachirula, Chris Reed", "M", 50, "Cachirula"),
            c("s", "Cachirula", "M", 50, "Cachirula"))
        val bib = agrupar(lista, externa = { it == "chris redd" })
        assertNotNull(bib.por("Chris Redd"))
        assertNull(bib.por("Chris Reed"))
        assertEquals(listOf("Chris Reed"), bib.credito(lista[1]).sinResolver)
    }

    // ---------- 6. Reconstrucción de relaciones ----------

    private fun instantanea(b: BibliotecaArtistas) = b.artistas.map {
        listOf(it.id, it.nombre, it.evidencia, it.verificado, it.titulos(), it.aparece(), it.albumes.map { a -> a.nombre })
    }

    @Test fun `recalcular con los mismos datos da exactamente lo mismo`() {
        val lista = biblioteca()
        assertEquals(instantanea(agrupar(lista)), instantanea(agrupar(lista)))
        assertEquals(instantanea(agrupar(lista, { it == "chris redd" })), instantanea(agrupar(lista, { it == "chris redd" })))
    }

    @Test fun `al quitar la evidencia todo vuelve a como estaba`() {
        val lista = biblioteca()
        val base = instantanea(agrupar(lista))
        val conMb = instantanea(agrupar(lista, { it == "chris redd" }))
        assertTrue(base != conMb)
        assertEquals(base, instantanea(agrupar(lista, { false })))
    }

    @Test fun `al llegar canciones nuevas se reconstruyen las relaciones de las anteriores`() {
        val lista = biblioteca()
        val antes = agrupar(lista)
        assertNull(antes.por("Chris Redd"))
        // Llegan canciones con Chris Redd en otras combinaciones: ahora tiene evidencia secundaria
        val nuevas = lista + listOf(
            c("Nueva 1", "Chris Redd, Dani, Beto", "Otro", 60, null),
            c("Nueva 2", "Cachirula, Chris Redd, Joss", "Otro2", 61, "Cachirula"),
            c("Nueva 3", "Dani & Chris Redd & Eli", "Otro3", 62, "Dani")
        )
        val despues = agrupar(nuevas)
        val chris = despues.por("Chris Redd")
        assertNotNull(chris)
        // Sus canciones anteriores se unen a su perfil sin haber cambiado de crédito
        assertTrue("Chris 1" in chris!!.titulos() && "Chris 2" in chris.titulos())
        assertEquals(Evidencia.COLABORACIONES, chris.evidencia)
        assertEquals(listOf("Chris 1", "Chris 2", "Nueva 1", "Nueva 2", "Nueva 3"), chris.titulos())
        assertTrue(despues.credito(nuevas.first { it.titulo == "Chris 1" }).sinResolver.isEmpty())
        assertEquals("Cachirula, Chris Redd", despues.credito(nuevas.first { it.titulo == "Chris 1" }).textoOriginal)
        // Y Cachirula sigue teniendo las suyas
        assertTrue("Chris 1" in despues.por("Cachirula")!!.titulos())
    }

    // ---------- 7. Créditos originales intactos en todos los casos ----------

    @Test fun `ninguna resolucion cambia los creditos originales`() {
        val lista = biblioteca()
        val originales = lista.map { it.artista to it.artistaAlbum }
        val escenarios = listOf<(String) -> Boolean>({ false }, { it == "chris redd" }, { true })
        escenarios.forEach { externa ->
            val bib = agrupar(lista, externa)
            assertEquals(originales, lista.map { it.artista to it.artistaAlbum })
            lista.forEach { assertEquals(it.artista, bib.credito(it).textoOriginal) }
            lista.forEach { s -> assertEquals(s.artistaAlbum, bib.creditoDeAlbum(s)?.textoOriginal) }
        }
    }
}
