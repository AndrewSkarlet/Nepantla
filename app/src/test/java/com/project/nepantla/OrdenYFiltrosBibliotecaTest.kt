package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrdenYFiltrosBibliotecaTest {
    private var n = 1L

    // Una canción con fecha de agregado y duración
    private fun c(
        titulo: String, artista: String, album: String, albumId: Long, albumArtist: String? = artista,
        agregada: Long = 0, duracion: Long = 180_000, pista: Int = 0
    ): Cancion {
        val x = cancion(n++, titulo, artista, album, albumId, albumArtist)
        for ((campo, valor) in listOf("fechaAgregada" to agregada, "duracionMs" to duracion, "pista" to pista)) {
            Cancion::class.java.getDeclaredField(campo).apply { isAccessible = true }.set(x, if (campo == "pista") pista else valor)
        }
        return x
    }

    // Tres álbumes con rasgos distintos
    private val a1 = listOf(c("a1", "Zeta", "Alfa", 1, agregada = 100, duracion = 100_000), c("a2", "Zeta", "Alfa", 1, agregada = 100, duracion = 100_000))
    private val a2 = (1..5).map { c("b$it", "Beta", "Beto", 2, agregada = 300, duracion = 200_000) }
    private val a3 = listOf(c("c1", "Mu", "Cero", 3, agregada = 200, duracion = 60_000))
    private val todas = a1 + a2 + a3
    private val albumes = agruparAlbumes(todas)

    private val extras = mapOf(
        a1[0].id to ExtrasCancion(anio = 1999), a2[0].id to ExtrasCancion(anio = 2010), a2[1].id to ExtrasCancion(anio = 2012)
        // a3 sin año
    )
    private val veces = mapOf(a1[0].id to 3, a1[1].id to 2, a3[0].id to 9)
    private val recientes = listOf(a3[0].id, a1[0].id) // la de «Cero» sonó más recientemente

    private fun orden(c: CriterioBiblioteca, asc: Boolean = c.ascPorDefecto) =
        ordenarBiblioteca(albumes, OrdenBiblioteca(c, asc)) { metricasAlbum(it, extras, veces, recientes) }.map { it.nombre }

    @Test fun `los textos del orden concuerdan con cada seccion`() {
        val canciones = pluralDe(SeccionBiblioteca.CANCIONES)
        val albumes = pluralDe(SeccionBiblioteca.ALBUMES)
        assertEquals("Añadidas recientemente", CriterioBiblioteca.AGREGADO.titulo(canciones))
        assertEquals("Añadidos recientemente", CriterioBiblioteca.AGREGADO.titulo(albumes))
        assertEquals("Las últimas canciones incorporadas primero", CriterioBiblioteca.AGREGADO.detalle(false, canciones))
        assertEquals("Las canciones escuchadas recientemente", CriterioBiblioteca.ULTIMA.detalle(false, canciones))
        assertEquals("Las más largas primero", CriterioBiblioteca.DURACION.detalle(false, canciones))
        assertEquals("Los últimos álbumes incorporados primero", CriterioBiblioteca.AGREGADO.detalle(false, albumes))
        assertEquals("Los álbumes escuchados recientemente", CriterioBiblioteca.ULTIMA.detalle(false, albumes))
        CriterioBiblioteca.entries.forEach { c ->
            listOf(true, false).forEach { asc ->
                SeccionBiblioteca.entries.forEach { s ->
                    assertFalse("{" in c.detalle(asc, pluralDe(s)))
                    assertFalse("{" in c.titulo(pluralDe(s)))
                }
            }
        }
    }

    @Test fun `añadidos recientemente pone primero lo ultimo incorporado`() {
        assertEquals(listOf("Beto", "Cero", "Alfa"), orden(CriterioBiblioteca.AGREGADO))
        assertEquals(listOf("Alfa", "Cero", "Beto"), orden(CriterioBiblioteca.AGREGADO, asc = true))
    }

    @Test fun `titulo de la A a la Z y de la Z a la A`() {
        assertEquals(listOf("Alfa", "Beto", "Cero"), orden(CriterioBiblioteca.TITULO, true))
        assertEquals(listOf("Cero", "Beto", "Alfa"), orden(CriterioBiblioteca.TITULO, false))
    }

    @Test fun `artista agrupa alfabeticamente`() {
        assertEquals(listOf("Beto", "Cero", "Alfa"), orden(CriterioBiblioteca.ARTISTA, true)) // Beta, Mu, Zeta
        assertEquals(listOf("Alfa", "Cero", "Beto"), orden(CriterioBiblioteca.ARTISTA, false))
    }

    @Test fun `el año usa el mas reciente de sus pistas y deja al final lo que no lo tiene`() {
        assertEquals(listOf("Beto", "Alfa", "Cero"), orden(CriterioBiblioteca.ANIO))           // 2012, 1999, sin año
        assertEquals(listOf("Alfa", "Beto", "Cero"), orden(CriterioBiblioteca.ANIO, true))     // sin año sigue al final
    }

    @Test fun `numero de canciones mayor o menor`() {
        assertEquals(listOf("Beto", "Alfa", "Cero"), orden(CriterioBiblioteca.CANCIONES))
        assertEquals(listOf("Cero", "Alfa", "Beto"), orden(CriterioBiblioteca.CANCIONES, true))
    }

    @Test fun `duracion total mas largos o mas cortos`() {
        assertEquals(listOf("Beto", "Alfa", "Cero"), orden(CriterioBiblioteca.DURACION))       // 1000 s, 200 s, 60 s
        assertEquals(listOf("Cero", "Alfa", "Beto"), orden(CriterioBiblioteca.DURACION, true))
    }

    @Test fun `ultima reproduccion pone primero al escuchado hace poco y al final a los nunca escuchados`() {
        assertEquals(listOf("Cero", "Alfa", "Beto"), orden(CriterioBiblioteca.ULTIMA))
        assertEquals(listOf("Alfa", "Cero", "Beto"), orden(CriterioBiblioteca.ULTIMA, true)) // «Beto» nunca sonó: al final
    }

    @Test fun `reproducciones los mas escuchados primero`() {
        assertEquals(listOf("Cero", "Alfa", "Beto"), orden(CriterioBiblioteca.REPRODUCCIONES)) // 9, 5, 0
        assertEquals(listOf("Beto", "Alfa", "Cero"), orden(CriterioBiblioteca.REPRODUCCIONES, true))
    }

    @Test fun `los empates se resuelven por titulo`() {
        val m = ordenarBiblioteca(listOf("b", "a", "c"), OrdenBiblioteca(CriterioBiblioteca.CANCIONES, false)) {
            Metricas(it, "x", 0, 0, 1, 0, 0, 0)
        }
        assertEquals(listOf("a", "b", "c"), m)
    }

    @Test fun `el orden se guarda y se lee`() {
        val o = OrdenBiblioteca(CriterioBiblioteca.ANIO, false)
        assertEquals(o, OrdenBiblioteca.deTexto(o.serializar()))
        assertEquals(OrdenBiblioteca(), OrdenBiblioteca.deTexto("basura"))
        assertEquals(OrdenBiblioteca(), OrdenBiblioteca.deTexto(null))
        assertTrue(OrdenBiblioteca().esPredeterminado)
    }

    @Test fun `solo titulo y artista dan indice alfabetico`() {
        assertEquals("Alfa", textoDeIndice(OrdenBiblioteca(), metricasAlbum(albumes.first { it.nombre == "Alfa" }, extras, veces, recientes)))
        assertEquals("Zeta", textoDeIndice(OrdenBiblioteca(CriterioBiblioteca.ARTISTA), metricasAlbum(albumes.first { it.nombre == "Alfa" }, extras, veces, recientes)))
        assertNull(textoDeIndice(OrdenBiblioteca(CriterioBiblioteca.ANIO), metricasAlbum(albumes.first(), extras, veces, recientes)))
    }

    @Test fun `cada seccion ofrece los criterios que tienen sentido`() {
        assertEquals(8, criteriosDe(SeccionBiblioteca.ALBUMES).size)
        assertFalse(CriterioBiblioteca.CANCIONES in criteriosDe(SeccionBiblioteca.CANCIONES))
        assertFalse(CriterioBiblioteca.ARTISTA in criteriosDe(SeccionBiblioteca.ARTISTAS))
    }

    @Test fun `por estrellas, y las que no tienen van al final`() {
        val puestas = mapOf(a1[0].id to 3, a2[0].id to 5)
        val canciones = listOf(a3[0], a1[0], a2[0])
        fun orden(asc: Boolean) = ordenarBiblioteca(canciones, OrdenBiblioteca(CriterioBiblioteca.ESTRELLAS, asc)) { metricasCancion(it, extras, veces, recientes) { id -> puestas[id] ?: 0 } }.map { it.id }
        assertEquals(listOf(a2[0].id, a1[0].id, a3[0].id), orden(false))
        assertEquals(listOf(a1[0].id, a2[0].id, a3[0].id), orden(true))
        fun quedan(desde: Int) = filtrarCanciones(canciones, FiltrosAvanzados(estrellasDesde = desde), ContextoFiltro(emptyMap(), emptyMap(), { false }, emptyMap(), estrellas = { puestas[it] ?: 0 })).map { it.id }
        assertEquals(listOf(a2[0].id), quedan(4))
        assertEquals(listOf(a1[0].id, a2[0].id), quedan(1))
        assertEquals(listOf(a3[0].id), quedan(0))
    }

    // ----- Filtros -----

    private val perfiles = mapOf(
        a1[0].id to PerfilArchivo("FLAC", 96_000, true), a1[1].id to PerfilArchivo("FLAC", 96_000, true),
        a2[0].id to PerfilArchivo("MP3", 44_100, false), a2[1].id to PerfilArchivo("MP3", 44_100, false),
        a2[2].id to PerfilArchivo("MP3", 44_100, false), a2[3].id to PerfilArchivo("MP3", 44_100, false),
        a2[4].id to PerfilArchivo("MP3", 44_100, false), a3[0].id to PerfilArchivo("FLAC", 44_100, true)
    )
    private val extrasF = mapOf(
        a1[0].id to ExtrasCancion(anio = 1999, genero = "Rock"), a1[1].id to ExtrasCancion(anio = 1999, genero = "Rock"),
        a2[0].id to ExtrasCancion(anio = 2010, genero = "Pop"), a3[0].id to ExtrasCancion(anio = 2020, genero = "rock")
    )
    private val favs = setOf(a3[0].id)
    private fun ctx(artista: Set<Long>? = null) =
        ContextoFiltro(extrasF, perfiles, { it in favs }, tiposDeAlbumes(albumes), artista)

    private fun ids(f: FiltrosAvanzados, c: ContextoFiltro = ctx()) = filtrarCanciones(todas, f, c).map { it.id }.sorted()

    @Test fun `sin filtros no cambia nada`() {
        assertFalse(FiltrosAvanzados().activo)
        assertEquals(todas.map { it.id }.sorted(), ids(FiltrosAvanzados()))
        assertTrue(filtrarAlbumes(albumes, FiltrosAvanzados(), ctx()) === albumes)
    }

    @Test fun `tipo de lanzamiento incluye recopilacion`() {
        val mix = listOf(c("x", "P", "Compilado", 9, albumArtist = "Various Artists"), c("y", "Q", "Compilado", 9, albumArtist = "Various Artists"))
        val alb = agruparAlbumes(todas + mix)
        val t = tiposDeAlbumes(alb)
        assertEquals(TipoAlbum.RECOPILACION, t[alb.first { it.nombre == "Compilado" }.clave])
        assertEquals(TipoAlbum.SENCILLO, t[alb.first { it.nombre == "Cero" }.clave]) // 1 pista
        assertEquals(TipoAlbum.SENCILLO, t[alb.first { it.nombre == "Alfa" }.clave]) // 2 pistas
        assertEquals(TipoAlbum.EP, t[alb.first { it.nombre == "Beto" }.clave])       // 5 pistas
        val soloRecopilaciones = filtrarAlbumes(alb, FiltrosAvanzados(tipos = setOf(TipoAlbum.RECOPILACION)),
            ContextoFiltro(emptyMap(), emptyMap(), { false }, t))
        assertEquals(listOf("Compilado"), soloRecopilaciones.map { it.nombre })
    }

    @Test fun `genero sin distinguir mayusculas`() {
        assertEquals(listOf(a1[0].id, a1[1].id, a3[0].id).sorted(), ids(FiltrosAvanzados(generos = setOf("Rock"))))
    }

    @Test fun `intervalo de años y sin año se excluye`() {
        assertEquals(listOf(a1[0].id, a1[1].id, a2[0].id).sorted(), ids(FiltrosAvanzados(anioDesde = 1990, anioHasta = 2015)))
        assertEquals(listOf(a3[0].id), ids(FiltrosAvanzados(anioDesde = 2020)))
        assertEquals(listOf(a1[0].id, a1[1].id).sorted(), ids(FiltrosAvanzados(anioHasta = 1999)))
    }

    @Test fun `favoritos`() {
        assertEquals(listOf(a3[0].id), ids(FiltrosAvanzados(soloFavoritos = true)))
    }

    @Test fun `con y sin portada`() {
        assertEquals(3, ids(FiltrosAvanzados(portada = FiltroPortada.CON)).size)
        assertEquals(5, ids(FiltrosAvanzados(portada = FiltroPortada.SIN)).size)
    }

    @Test fun `formato y frecuencia`() {
        assertEquals(3, ids(FiltrosAvanzados(formatos = setOf("flac"))).size)
        assertEquals(5, ids(FiltrosAvanzados(formatos = setOf("MP3"))).size)
        assertEquals(2, ids(FiltrosAvanzados(frecuenciasHz = setOf(96_000))).size)
        assertEquals(listOf(a3[0].id), ids(FiltrosAvanzados(formatos = setOf("FLAC"), frecuenciasHz = setOf(44_100))))
    }

    @Test fun `un archivo sin analizar no coincide con filtros que necesitan el analisis`() {
        val sinAnalizar = ContextoFiltro(extrasF, emptyMap(), { false }, tiposDeAlbumes(albumes))
        assertTrue(ids(FiltrosAvanzados(formatos = setOf("FLAC")), sinAnalizar).isEmpty())
        assertTrue(FiltrosAvanzados(formatos = setOf("FLAC")).necesitaAnalisis)
        assertFalse(FiltrosAvanzados(soloFavoritos = true).necesitaAnalisis)
    }

    @Test fun `artista elegido`() {
        val del = a2.map { it.id }.toSet()
        assertEquals(del.sorted(), ids(FiltrosAvanzados(artistaId = "n:beta"), ctx(del)))
    }

    @Test fun `los filtros se combinan y los albumes quedan con lo que cumple`() {
        val f = FiltrosAvanzados(generos = setOf("rock"), formatos = setOf("FLAC"), anioHasta = 2000)
        assertEquals(listOf(a1[0].id, a1[1].id).sorted(), ids(f))
        val alb = filtrarAlbumes(albumes, f, ctx())
        assertEquals(listOf("Alfa"), alb.map { it.nombre })
        // Un álbum al que solo le coincide parte de sus pistas conserva esas
        val parcial = filtrarAlbumes(albumes, FiltrosAvanzados(anioDesde = 2012), ContextoFiltro(mapOf(a2[1].id to ExtrasCancion(anio = 2012)), emptyMap(), { false }, tiposDeAlbumes(albumes)))
        assertEquals(1, parcial.single().pistas.size)
        assertEquals(3, f.cantidadActivos)
    }

    @Test fun `los generos juntos se separan sin romper los que llevan barra`() {
        assertEquals(listOf("Latin", "Pop", "Pop Latino"), generosDe("Latin; Pop; Pop Latino"))
        assertEquals(listOf("Rap/Hip Hop", "Reggaeton", "Pop"), generosDe("Rap/Hip Hop, Reggaeton, Pop"))
        assertEquals(listOf("Hip-Hop/Rap"), generosDe(" Hip-Hop/Rap "))
        assertEquals(listOf("Rock"), generosDe("Rock; rock"))
        assertTrue(generosDe(null).isEmpty())
        val cuenta = contarGeneros(listOf(ExtrasCancion(genero = "Pop; Latin"), ExtrasCancion(genero = "pop"), ExtrasCancion(genero = "Latin")))
        assertEquals(listOf("Latin" to 2, "Pop" to 2), cuenta.sortedBy { it.first })
    }

    @Test fun `el filtro de genero encuentra canciones con varios generos`() {
        val e = mapOf(a1[0].id to ExtrasCancion(genero = "Soundtrack; Rock"), a1[1].id to ExtrasCancion(genero = "Pop"))
        val ctx = ContextoFiltro(e, emptyMap(), { false }, tiposDeAlbumes(albumes))
        assertEquals(listOf(a1[0].id), filtrarCanciones(todas, FiltrosAvanzados(generos = setOf("rock")), ctx).map { it.id })
    }
}
