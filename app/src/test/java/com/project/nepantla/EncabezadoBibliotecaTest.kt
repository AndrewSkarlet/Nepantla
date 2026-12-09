package com.project.nepantla

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Bloque 0.11.0 C1: el encabezado plegable de Biblioteca ya no recompone las listas en
// cada cuadro del desplazamiento. El margen superior se calcula igual, pero se lee al medir.
class EncabezadoBibliotecaTest {

    // La fórmula de antes, tal cual estaba en VistaPrincipalBiblioteca (d65ce9d…7094ddb)
    private fun reservaAntes(altoBarraEstado: Dp, plegado: Float, alturaEncabezado: Int): Dp {
        val fraccionPlegado = if (alturaEncabezado > 0) (-plegado / alturaEncabezado).coerceIn(0f, 1f) else 0f
        return altoBarraEstado * fraccionPlegado
    }

    @Test
    fun la_reserva_superior_es_identica_a_la_de_antes() {
        for (barra in listOf(0.dp, 24.dp, 38.5f.dp)) for (altura in listOf(0, 1, 250, 731)) {
            var p = 0f
            while (p >= -900f) {
                assertEquals("barra=$barra altura=$altura plegado=$p", reservaAntes(barra, p, altura), reservaSuperior(barra, p, altura))
                p -= 13.7f
            }
            // Valores fuera de rango (rebote): también iguales
            assertEquals(reservaAntes(barra, 40f, altura), reservaSuperior(barra, 40f, altura))
        }
    }

    @Test
    fun el_relleno_equivale_a_paddingvalues_en_ambas_direcciones() {
        val nuevo = RellenoConArribaVariable(inicio = 16.dp, fin = 28.dp, abajo = 120.dp) { 66.dp }
        val antes = PaddingValues(start = 16.dp, top = 66.dp, end = 28.dp, bottom = 120.dp)
        for (dir in LayoutDirection.entries) {
            assertEquals(antes.calculateLeftPadding(dir), nuevo.calculateLeftPadding(dir))
            assertEquals(antes.calculateRightPadding(dir), nuevo.calculateRightPadding(dir))
        }
        assertEquals(antes.calculateTopPadding(), nuevo.calculateTopPadding())
        assertEquals(antes.calculateBottomPadding(), nuevo.calculateBottomPadding())
    }

    private class SinNodos : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) {}
        override fun insertBottomUp(index: Int, instance: Unit) {}
        override fun remove(index: Int, count: Int) {}
        override fun move(from: Int, to: Int, count: Int) {}
        override fun onClear() {}
    }

    @Test
    fun plegar_el_encabezado_no_recompone_las_listas_y_el_margen_si_se_actualiza() = runBlocking {
        val reloj = BroadcastFrameClock()
        val recomposer = Recomposer(coroutineContext + reloj)
        launch(reloj) { recomposer.runRecomposeAndApplyChanges() }
        val composicion = Composition(SinNodos(), recomposer)

        // Como VistaPrincipalBiblioteca: estados del plegado y la función estable que se provee
        val plegado = mutableFloatStateOf(0f)
        val altura = 300
        val barra = 30.dp
        var composicionesLista = 0
        var relleno: PaddingValues? = null
        composicion.setContent {
            val reservaArriba: () -> Dp = remember { { reservaSuperior(barra, plegado.floatValue, altura) } }
            val espacioSuperior: () -> Dp = remember { { AltoFilaFlotante + reservaArriba() } }
            CompositionLocalProvider(LocalEspacioSuperior provides espacioSuperior) {
                // Lo que hace cada lista (ListaCanciones, CuadriculaAlbumes…)
                composicionesLista++
                relleno = rellenoDeLista(fin = 28.dp, abajo = 120.dp)
            }
        }
        suspend fun cuadro() { Snapshot.sendApplyNotifications(); reloj.sendFrame(System.nanoTime()); yield() }
        // Línea base estable (el arranque de la composición puede recomponer una vez)
        repeat(5) { cuadro() }
        val base = composicionesLista
        assertEquals(AltoFilaFlotante + 4.dp, relleno!!.calculateTopPadding())

        // 30 cuadros de desplazamiento plegando el encabezado
        for (i in 1..30) {
            plegado.floatValue = -i * 10f
            cuadro()
        }
        assertEquals("la lista no debe recomponerse al plegar", base, composicionesLista)
        // Al medir, el margen ya refleja el plegado (mismo valor que la fórmula de antes)
        assertEquals(AltoFilaFlotante + reservaAntes(barra, -300f, altura) + 4.dp, relleno!!.calculateTopPadding())
        plegado.floatValue = -150f
        assertEquals(AltoFilaFlotante + reservaAntes(barra, -150f, altura) + 4.dp, relleno!!.calculateTopPadding())

        composicion.dispose()
        recomposer.cancel()
    }

    // Control positivo: el patrón ANTERIOR (proveer el Dp ya calculado al componer) sí
    // recompone la lista en cada cuadro. Demuestra que la prueba de arriba detecta el problema.
    @Test
    fun control_el_patron_anterior_si_recomponia_en_cada_cuadro() = runBlocking {
        val reloj = BroadcastFrameClock()
        val recomposer = Recomposer(coroutineContext + reloj)
        launch(reloj) { recomposer.runRecomposeAndApplyChanges() }
        val composicion = Composition(SinNodos(), recomposer)
        val localAnterior = androidx.compose.runtime.compositionLocalOf { 0.dp }
        val plegado = mutableFloatStateOf(0f)
        var composicionesLista = 0
        composicion.setContent {
            val reserva = reservaAntes(30.dp, plegado.floatValue, 300) // leído al componer, como antes
            CompositionLocalProvider(localAnterior provides AltoFilaFlotante + reserva) {
                ListaDePrueba(localAnterior) { composicionesLista++ }
            }
        }
        suspend fun cuadro() { Snapshot.sendApplyNotifications(); reloj.sendFrame(System.nanoTime()); yield() }
        repeat(5) { cuadro() }
        val base = composicionesLista
        for (i in 1..30) { plegado.floatValue = -i * 10f; cuadro() }
        // El reloj de prueba agrupa algunos cuadros: lo importante es que recompone una y
        // otra vez (aquí, en al menos 10 de los 30), mientras que el patrón nuevo, ninguna
        assertTrue("recomposiciones: ${composicionesLista - base}", composicionesLista - base >= 10)
        composicion.dispose()
        recomposer.cancel()
    }
}

// Una "lista" que lee el espacio superior (como hacían ListaCanciones y compañía)
@androidx.compose.runtime.Composable
private fun ListaDePrueba(local: androidx.compose.runtime.ProvidableCompositionLocal<Dp>, alComponer: () -> Unit) {
    alComponer()
    PaddingValues(top = local.current + 4.dp)
}
