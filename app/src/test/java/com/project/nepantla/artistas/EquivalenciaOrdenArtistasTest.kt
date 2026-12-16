package com.project.nepantla.artistas

import com.project.nepantla.Cancion
import com.project.nepantla.GrupoAlbum
import com.project.nepantla.agruparAlbumes
import com.project.nepantla.busqueda.Normalizacion
import com.project.nepantla.cancion
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

// Interfaz 1.0.1 #2: agruparArtistas, ClasificadorLanzamientos.clasificar y CancionesPopulares.de
// calculan la clave normalizada una vez por elemento. Compara contra la versión anterior.
class EquivalenciaOrdenArtistasTest {

    // ---- Copias literales de la versión anterior ----

    private fun clasificarAnterior(albumes: List<GrupoAlbum>): Discografia {
        val porTipo = albumes.groupBy { ClasificadorLanzamientos.tipo(it) }
        val orden = compareByDescending<GrupoAlbum> { g -> g.pistas.maxOfOrNull { it.fechaAgregada } ?: 0L }
            .thenBy { Normalizacion.normalizar(it.nombre) }
        return Discografia(
            albumes = porTipo[TipoLanzamiento.ALBUM].orEmpty().sortedWith(orden),
            eps = porTipo[TipoLanzamiento.EP].orEmpty().sortedWith(orden),
            sencillos = porTipo[TipoLanzamiento.SENCILLO].orEmpty().sortedWith(orden)
        )
    }

    private fun popularesAnterior(canciones: List<Cancion>, veces: Map<Long, Int>, limite: Int = 5): Populares {
        val conDatos = canciones.filter { (veces[it.id] ?: 0) > 0 }
        if (conDatos.isNotEmpty()) {
            val orden = conDatos
                .sortedWith(compareByDescending<Cancion> { veces[it.id] ?: 0 }.thenBy { Normalizacion.normalizar(it.titulo) })
                .take(limite)
            return Populares(orden, true)
        }
        val razonable = canciones
            .sortedWith(
                compareBy<Cancion> { if (it.pista > 0) it.pista else Int.MAX_VALUE }
                    .thenBy { Normalizacion.normalizar(it.titulo) }
            )
            .take(limite)
        return Populares(razonable, false)
    }

    private val ordenArtistasAnterior = compareBy<Artista> { Normalizacion.normalizar(it.nombre) }.thenBy { it.id }

    // ---- Datos variados ----

    private val textos = listOf(
        "", "Tímida", "timida", "TÍMIDA", "Ñandú", "nandu", "Straße", "strasse", "Ørsted", "Łódź",
        "Don't Stop", "dont stop", "Don’t Stop", "AC/DC", "ac dc", "Æon", "aeon", "Björk", "bjork",
        "Café Tacvba", "Cafe Tacuba", "100 Años", "2Pac", "¡Ay!", "...", "🎵 Canción", "Zoé", "Zoe",
        "Los Ángeles Azules", "Ángeles", "angeles", "日本語", "Русский", "a", "A", "z",
        "Hit - Single", "Mini EP", "Algo [EP]", "Disco (Sencillo)"
    )
    private val creditos = listOf(
        "Queen", "queen", "QUEEN", "Beyoncé", "beyonce", "Bad Bunny", "Bad Bunny feat. J Balvin",
        "J Balvin & Bad Bunny", "Rosalía", "ROSALIA", "Café Tacvba", "Cafe Tacuba", "Björk", "Sigur Rós",
        "Zoé", "Zoe", "Mon Laferte, Juanes", "Various Artists", "Varios Artistas", "AC/DC", "Ørsted",
        "Simon & Garfunkel", "Earth, Wind & Fire", "日本語", "Ñ"
    )

    private fun <T> Random.de(l: List<T>) = l[nextInt(l.size)]

    // Como `cancion` de las pruebas, pero con fecha y número de pista variables
    private fun pista(id: Long, titulo: String, artista: String, album: String, albumId: Long,
                      artistaAlbum: String?, fecha: Long, numero: Int): Cancion {
        val c = cancion(id, titulo, artista, album, albumId, artistaAlbum)
        Cancion::class.java.getDeclaredField("fechaAgregada").apply { isAccessible = true }.set(c, fecha)
        Cancion::class.java.getDeclaredField("pista").apply { isAccessible = true }.set(c, numero)
        return c
    }

    private fun biblioteca(r: Random, tamano: Int): List<Cancion> {
        val albumes = List(r.nextInt(1, 12)) { i ->
            Triple(r.de(textos), i + 1L, if (r.nextBoolean()) r.de(creditos) else null)
        }
        return List(tamano) { i ->
            val (album, albumId, dueno) = r.de(albumes)
            pista(
                id = i + 1L, titulo = r.de(textos), artista = r.de(creditos), album = album, albumId = albumId,
                artistaAlbum = dueno,
                fecha = if (r.nextInt(3) == 0) 0L else r.nextLong(100, 104),
                numero = if (r.nextInt(3) == 0) 0 else r.nextInt(1, 4)
            )
        }
    }

    @Test
    fun `discografia y populares dan exactamente lo mismo que antes`() {
        val r = Random(20261216)
        repeat(400) { ronda ->
            val canciones = biblioteca(r, when (ronda % 5) { 0 -> 0; 1 -> 1; else -> r.nextInt(2, 80) })
            val grupos = agruparAlbumes(canciones)

            val antes = clasificarAnterior(grupos)
            val ahora = ClasificadorLanzamientos.clasificar(grupos)
            for (tipo in TipoLanzamiento.entries) {
                assertEquals("clasificar $tipo ronda=$ronda", antes.de(tipo), ahora.de(tipo))
            }

            // Con y sin reproducciones, con empates de veces y varios límites
            val veces = if (ronda % 2 == 0) emptyMap()
            else canciones.associate { it.id to r.nextInt(0, 3) }
            for (limite in listOf(0, 1, 5, 1000)) {
                val pa = popularesAnterior(canciones, veces, limite)
                val pn = CancionesPopulares.de(canciones, veces, limite)
                assertEquals("populares ronda=$ronda limite=$limite", pa.canciones, pn.canciones)
                assertEquals(pa.conReproducciones, pn.conReproducciones)
            }
        }
    }

    // El paso final de agruparArtistas era sortedWith(ordenArtistasAnterior) sobre artistas de id
    // único, así que su resultado era el único orden que respeta ese comparador: basta con
    // comprobar que la lista nueva ya está en ese orden y no cambia al reordenarla.
    @Test
    fun `agruparArtistas conserva el orden final de antes`() {
        val r = Random(42)
        repeat(200) { ronda ->
            val canciones = biblioteca(r, if (ronda % 10 == 0) 0 else r.nextInt(1, 120))
            val artistas = agruparArtistas(canciones, agruparAlbumes(canciones)).artistas
            assertEquals(artistas.size, artistas.map { it.id }.toSet().size)
            assertEquals("ronda=$ronda", artistas.sortedWith(ordenArtistasAnterior), artistas)
        }
    }
}
