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
import java.util.Collections

// Bloque 0.11.0 C5: búsqueda de la biblioteca fuera del hilo principal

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

    @Test
    fun mismos_criterios_de_siempre() {
        // Canciones por título o artista, sin distinguir mayúsculas, en el mismo orden
        val r = buscarEnBiblioteca("queen", canciones, albumes, artistas)
        assertEquals(listOf(c1, c3), r.canciones)
        assertEquals(listOf("QUEEN", "Queen"), r.artistas.map { it.first }.sorted())
        assertTrue(r.albumes.isEmpty())

        val opera = buscarEnBiblioteca("OPERA", canciones, albumes, artistas)
        assertEquals(listOf("A Night at the Opera", "Opera prima"), opera.albumes.map { it.nombre })
        assertTrue(opera.canciones.isEmpty()) // "opera" no está en títulos ni artistas

        val rapsodia = buscarEnBiblioteca("rapsod", canciones, albumes, artistas)
        assertEquals(listOf(c2), rapsodia.canciones) // "Rhapsody" no coincide con "rapsod"
        assertTrue(buscarEnBiblioteca("zzz", canciones, albumes, artistas).vacio)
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
            resultado = rememberResultadosBusqueda(q, datos, albumes, artistas, Dispatchers.Default) { a, b, c, d ->
                buscadas += a; hilos += Thread.currentThread(); buscarEnBiblioteca(a, b, c, d)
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
        assertEquals(listOf(c1, c3), resultado!!.canciones)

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
        var resultado: ResultadoBusqueda? = ResultadoBusqueda("x", emptyList(), emptyList(), emptyList(), listOf(Any(), Any(), Any()))
        val escena = Escena(this) {
            resultado = rememberResultadosBusqueda("queen", canciones, albumes, artistas, Dispatchers.Default) { a, b, c, d ->
                Thread.sleep(200); buscarEnBiblioteca(a, b, c, d)
            }.value
        }
        escena.cuadro()
        assertNull(resultado)
        withTimeout(3_000) { while (resultado == null) { escena.cuadro(); delay(10) } }
        assertEquals("queen", resultado!!.consulta)
        escena.cerrar()
    }
}
