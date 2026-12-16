package com.project.nepantla

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.project.nepantla.busqueda.Consulta
import com.project.nepantla.busqueda.RespuestaProveedor
import com.project.nepantla.busqueda.TipoContenido
import com.project.nepantla.busqueda.local.IndiceLocal
import com.project.nepantla.busqueda.local.ListaBuscable
import com.project.nepantla.busqueda.local.ProveedorLocal
import java.util.Collections

// Bloque 0.11.0 C5: búsqueda de la biblioteca fuera del hilo principal.
// Desde la integración del motor de búsqueda: la biblioteca se consulta con el proveedor local.

private class SinNodos : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) {}
    override fun insertBottomUp(index: Int, instance: Unit) {}
    override fun remove(index: Int, count: Int) {}
    override fun move(from: Int, to: Int, count: Int) {}
    override fun onClear() {}
}

class BusquedaBibliotecaTest {
    private val c1 = cancion(1, "Bohemian Rhapsody", "Queen", "A Night at the Opera", albumId = 1)
    private val c2 = cancion(2, "Rapsodia", "Banda X", "Sueños", albumId = 2)
    private val c3 = cancion(3, "Otra", "QUEEN", "Innuendo", albumId = 3)
    private val c4 = cancion(4, "Nada que ver", "Alguien", "Opera prima", albumId = 4)
    private val canciones = listOf(c1, c2, c3, c4)
    private val albumes = agruparAlbumes(canciones)
    private val artistas = canciones.groupBy { it.artista }.toList().sortedBy { it.first.lowercase() }

    private val listas = listOf(
        ListaBuscable("Rock favorito", "Rock favorito", cantidad = 2, idPortada = 1),
        ListaBuscable(LISTA_FAVORITAS, "Favoritas", automatica = true, cantidad = 1, idPortada = 3)
    )

    private fun ids(l: List<Cancion>) = l.map { it.id }.toSet()

    private suspend fun buscar(q: String) = buscarEnLocal(q, canciones, albumes, artistas, listas)

    // La búsqueda de antes (subcadenas, sin distinguir mayúsculas), solo como referencia de la
    // equivalencia: artistas y álbumes por nombre; canciones por título o artista
    private class Antigua(val artistas: List<String>, val albumes: List<String>, val canciones: List<Cancion>)
    private fun antigua(q: String) = Antigua(
        artistas.filter { it.first.contains(q, ignoreCase = true) }.map { it.first },
        albumes.filter { it.nombre.contains(q, ignoreCase = true) }.map { it.nombre },
        canciones.filter { it.titulo.contains(q, ignoreCase = true) || it.artista.contains(q, ignoreCase = true) }
    )

    @Test
    fun mismos_criterios_de_siempre() = runBlocking {
        // Canciones por artista, sin distinguir mayúsculas
        val r = buscar("queen")
        assertEquals(setOf(1L, 3L), ids(r.canciones))
        assertEquals(listOf("QUEEN", "Queen"), r.artistas.map { it.first }.sorted())
        // NUEVO: también salen los álbumes DE ese artista (antes solo los que se llamaban «queen»)
        assertEquals(listOf("A Night at the Opera", "Innuendo"), r.albumes.map { it.nombre }.sorted())

        // Álbumes por nombre… y, NUEVO, las canciones también salen por coincidencia de álbum:
        // antes «opera» no devolvía canciones; ahora devuelve las de esos álbumes
        val opera = buscar("OPERA")
        assertEquals(listOf("A Night at the Opera", "Opera prima"), opera.albumes.map { it.nombre }.sorted())
        assertEquals(setOf(1L, 4L), ids(opera.canciones))   // c1 y c4 por su álbum

        // «rapsod» sigue encontrando «Rapsodia» y no «Rhapsody» (no es una errata de una letra)
        assertEquals(listOf(c2), buscar("rapsod").canciones)
        assertTrue(buscar("zzz").vacio)
    }

    @Test
    fun la_coincidencia_por_titulo_tiene_mas_relevancia_que_la_de_album() = runBlocking {
        val porTitulo = cancion(10, "Opera", "X", "Otro", albumId = 10)
        val porAlbum = cancion(11, "Nada", "X", "Opera", albumId = 11)
        // La biblioteca los trae con el de álbum primero: el orden de los resultados es por relevancia
        val cs = listOf(porAlbum, porTitulo)
        val al = agruparAlbumes(cs)
        val ar = cs.groupBy { it.artista }.toList()
        assertEquals(listOf(porTitulo, porAlbum), buscarEnLocal("opera", cs, al, ar, emptyList()).canciones)

        val proveedor = ProveedorLocal(IndiceLocal.construir(cs, al, ar))
        val canciones = (proveedor.buscar(Consulta("opera", tipos = setOf(TipoContenido.CANCION))) as RespuestaProveedor.Exito).resultados
        assertEquals(listOf("10", "11"), canciones.map { it.idOriginal })
        assertTrue(canciones[0].relevancia > canciones[1].relevancia)
    }

    @Test
    fun equivalencia_funcional_con_la_busqueda_anterior() = runBlocking {
        // Todo lo que encontraba la búsqueda de antes lo sigue encontrando la nueva (puede
        // devolver además erratas y álbumes). Consultas de 3+ letras o palabras completas.
        val consultas = listOf(
            "queen", "QUEEN", "Queen", "opera", "rapsod", "night", "innuendo", "ver", "nada que", "bohemian rhapsody",
            "ueen", "rhapsody", "otra", "prima", "banda", "sueños", "zzz", "grande"
        )
        for (q in consultas) {
            val vieja = antigua(q)
            val nueva = buscar(q)
            assertTrue("«$q» artistas: ${vieja.artistas} no están en ${nueva.artistas.map { it.first }}",
                nueva.artistas.map { it.first }.containsAll(vieja.artistas))
            assertTrue("«$q» álbumes", nueva.albumes.map { it.nombre }.containsAll(vieja.albumes))
            assertTrue("«$q» canciones: ${vieja.canciones.map { it.titulo }} no están en ${nueva.canciones.map { it.titulo }}",
                nueva.canciones.containsAll(vieja.canciones))
        }
    }

    @Test
    fun consultas_de_una_o_dos_letras_coinciden_por_comienzo_de_palabra_no_por_el_medio() = runBlocking {
        // Diferencia deliberada con la búsqueda anterior: «ue» ya no encuentra «Queen»
        assertTrue(antigua("ue").canciones.isNotEmpty())
        assertTrue(buscar("ue").canciones.isEmpty())
        // pero por comienzo sí: «qu» → Queen
        // «qu» también es el comienzo de «que» (c4)
        assertTrue(ids(buscar("qu").canciones).containsAll(setOf(1L, 3L)))
    }

    @Test
    fun las_listas_tambien_se_encuentran_y_traen_lo_necesario_para_abrirlas() = runBlocking {
        val r = buscar("rock")
        assertEquals(listOf(listas[0]), r.listas)
        // «favoritas» encuentra la automática primero y, más débil, «Rock favorito» (singular)
        assertEquals(LISTA_FAVORITAS, buscar("favoritas").listas.first().clave)
        assertTrue(buscar("zzz").listas.isEmpty())
    }

    @Test
    fun una_busqueda_que_falla_no_se_confunde_con_sin_resultados() {
        val fallida = ResultadoBusqueda("x", emptyList(), emptyList(), emptyList(), emptyList(), listOf(Any()), fallo = true)
        assertTrue(fallida.fallo)
        assertTrue(!fallida.vacio)
    }

    // Composición headless que usa rememberResultadosBusqueda tal como la pantalla
    private class Escena(alcance: CoroutineScope, contenido: @androidx.compose.runtime.Composable () -> Unit) {
        private val reloj = BroadcastFrameClock()
        private val recomposer = Recomposer(alcance.coroutineContext + reloj)
        private val composicion = Composition(SinNodos(), recomposer)
        init {
            alcance.launch(reloj) { recomposer.runRecomposeAndApplyChanges() }
            composicion.setContent(contenido)
        }
        suspend fun cuadro() {
            Snapshot.sendApplyNotifications()
            reloj.sendFrame(System.nanoTime())
            yield()
        }
        fun cerrar() { composicion.dispose(); recomposer.cancel() }
    }

    @Test
    fun busca_fuera_del_hilo_principal_y_solo_la_ultima_consulta_al_escribir() = runBlocking {
        val hiloQueCompone = Thread.currentThread()
        val buscadas = Collections.synchronizedList(mutableListOf<String>())
        val hilos = Collections.synchronizedList(mutableListOf<Thread>())
        var q by mutableStateOf("q")
        var datos by mutableStateOf(canciones)
        var resultado: ResultadoBusqueda? = null
        val escena = Escena(this) {
            resultado = rememberResultadosBusqueda(q, datos, albumes, artistas, emptyList(), Dispatchers.Default) { a, b, c, d, e ->
                buscadas += a; hilos += Thread.currentThread(); buscarEnLocal(a, b, c, d, e)
            }.value
        }
        suspend fun esperar(condicion: () -> Boolean) = withTimeout(3_000) {
            while (!condicion()) { escena.cuadro(); delay(5) }
        }

        // La primera búsqueda no espera (no hay nada que mostrar todavía)
        escena.cuadro()
        esperar { resultado != null }
        assertEquals("q", resultado!!.consulta)
        assertTrue(hilos.none { it === hiloQueCompone })

        // Se escribe rápido: "qu", "que", "queen" sin pausas
        for (t in listOf("qu", "que", "queen")) { q = t; escena.cuadro() }
        // Mientras tanto se sigue mostrando el resultado anterior (no "Sin resultados")
        assertEquals("q", resultado!!.consulta)
        esperar { resultado!!.consulta == "queen" }
        assertEquals(listOf("q", "queen"), buscadas.toList())
        assertEquals(setOf(1L, 3L), resultado!!.canciones.map { it.id }.toSet())

        // Sin cambios no se vuelve a buscar
        repeat(10) { escena.cuadro() }
        delay(ESPERA_TECLEO_MS * 2)
        repeat(3) { escena.cuadro() }
        assertEquals(2, buscadas.size)

        // La biblioteca cambia (p. ej. se actualizó): se busca otra vez, sin esperar al tecleo
        val anterior = resultado
        datos = listOf(c1)
        escena.cuadro()
        esperar { resultado !== anterior }
        assertEquals(listOf(c1), resultado!!.canciones)
        assertEquals(3, buscadas.size)
        escena.cerrar()
    }

    @Test
    fun mientras_no_hay_resultado_no_se_muestra_nada() = runBlocking {
        // Sin resultado todavía, la pantalla no dice "Sin resultados" por error
        var resultado: ResultadoBusqueda? = ResultadoBusqueda("x", emptyList(), emptyList(), emptyList(), emptyList(), listOf(Any(), Any(), Any(), Any()))
        val escena = Escena(this) {
            resultado = rememberResultadosBusqueda("queen", canciones, albumes, artistas, emptyList(), Dispatchers.Default) { a, b, c, d, e ->
                Thread.sleep(200); buscarEnLocal(a, b, c, d, e)
            }.value
        }
        escena.cuadro()
        assertNull(resultado)
        withTimeout(3_000) { while (resultado == null) { escena.cuadro(); delay(10) } }
        assertEquals("queen", resultado!!.consulta)
        escena.cerrar()
    }
}
