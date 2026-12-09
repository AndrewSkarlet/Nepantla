package com.project.nepantla

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Bloque 0.11.0 C4: la fila de reproducción con claves estables, en una LazyColumn real.
// Corre en el teléfono:  ./gradlew connectedDebugAndroidTest
@RunWith(AndroidJUnit4::class)
class ColaReordenarTest {
    @get:Rule
    val regla = createAndroidComposeRule<ComponentActivity>()

    private var cola by mutableStateOf((100L until 140L).toList())
    private lateinit var estadoLista: LazyListState
    private val creaciones = mutableMapOf<Long, Int>()

    private fun montar() {
        regla.setContent {
            estadoLista = rememberLazyListState()
            val claves = remember(cola) { clavesCola(cola) }
            ConservarPosicionPorIndice(estadoLista, cola)
            LazyColumn(state = estadoLista, modifier = Modifier.fillMaxSize()) {
                itemsIndexed(cola, key = { i, _ -> claves[i] }) { _, id ->
                    // Cuenta cuántas veces se crea la fila de cada canción
                    LaunchedEffect(Unit) { creaciones[id] = (creaciones[id] ?: 0) + 1 }
                    Text("$id", Modifier.height(76.dp))
                }
            }
        }
    }

    private fun mover(desde: Int, hasta: Int) {
        cola = cola.toMutableList().apply { add(hasta, removeAt(desde)) }
    }

    @Test
    fun mover_la_fila_de_arriba_no_desplaza_la_lista() {
        montar()
        regla.runOnIdle { kotlinx.coroutines.runBlocking { estadoLista.scrollToItem(5, 20) } }
        regla.runOnIdle { mover(desde = 5, hasta = 25) }
        regla.runOnIdle {
            assertEquals(5, estadoLista.firstVisibleItemIndex)
            assertEquals(20, estadoLista.firstVisibleItemScrollOffset)
        }
    }

    @Test
    fun las_filas_visibles_no_se_vuelven_a_crear_al_mover() {
        montar()
        regla.waitForIdle()
        regla.runOnIdle { mover(desde = 0, hasta = 3) }
        regla.waitForIdle()
        regla.runOnIdle {
            // Las cuatro filas del tramo movido siguen siendo las mismas composiciones
            listOf(100L, 101L, 102L, 103L).forEach { assertEquals("fila $it", 1, creaciones[it]) }
        }
    }
}
