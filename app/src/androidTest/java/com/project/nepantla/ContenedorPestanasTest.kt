package com.project.nepantla

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.foundation.clickable
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Bloque 0.11.0 B3: ContenedorPestanas con la animación REAL (AnimatedContent).
// Corre en el teléfono o en un emulador:  ./gradlew connectedDebugAndroidTest
// (Las mismas reglas sin animación se prueban en la PC: NavegacionPestanasTest)
@RunWith(AndroidJUnit4::class)
class ContenedorPestanasTest {
    @get:Rule
    val regla = createAndroidComposeRule<ComponentActivity>()

    private var pestana by mutableStateOf(Pestana.INICIO)
    private val atendidos = mutableListOf<Pestana>()
    private val compuestas = mutableSetOf<Pestana>()

    private fun montar() {
        regla.setContent {
            ContenedorPestanas(pestana = pestana, modifier = Modifier.fillMaxSize()) { p ->
                var toques by rememberSaveable { mutableIntStateOf(0) }
                androidx.compose.runtime.DisposableEffect(p) {
                    compuestas += p
                    onDispose { compuestas -= p }
                }
                // Cada pestaña tiene "algo abierto" que su Atrás cerraría
                AtrasEnPestana { atendidos += p }
                Box(Modifier.fillMaxSize()) {
                    Text("${p.name}:$toques", Modifier.clickable { toques++ })
                }
            }
        }
    }

    @Test
    fun al_terminar_la_transicion_solo_queda_compuesta_la_pestana_elegida() {
        montar()
        regla.runOnIdle { pestana = Pestana.AJUSTES }
        regla.waitForIdle()
        regla.runOnIdle { assertEquals(setOf(Pestana.AJUSTES), compuestas) }
    }

    @Test
    fun el_estado_guardable_se_conserva_al_ir_y_volver() {
        montar()
        regla.onNodeWithText("INICIO:0").performClick().performClick()
        regla.onNodeWithText("INICIO:2").assertExists()
        regla.runOnIdle { pestana = Pestana.BIBLIOTECA }
        regla.onNodeWithText("BIBLIOTECA:0").performClick()
        regla.runOnIdle { pestana = Pestana.INICIO }
        regla.onNodeWithText("INICIO:2").assertExists()
        regla.runOnIdle { pestana = Pestana.BIBLIOTECA }
        regla.onNodeWithText("BIBLIOTECA:1").assertExists()
    }

    @Test
    fun a_media_transicion_atras_lo_atiende_la_pestana_que_entra() {
        montar()
        regla.waitForIdle()
        regla.mainClock.autoAdvance = false
        regla.runOnIdle { pestana = Pestana.PLAYLIST }
        regla.mainClock.advanceTimeBy(80) // a mitad de los 220 ms
        regla.runOnIdle {
            assertTrue("deben convivir las dos pestañas", compuestas.containsAll(listOf(Pestana.INICIO, Pestana.PLAYLIST)))
            regla.activity.onBackPressedDispatcher.onBackPressed()
            assertEquals(listOf(Pestana.PLAYLIST), atendidos)
        }
        regla.mainClock.autoAdvance = true
    }
}
