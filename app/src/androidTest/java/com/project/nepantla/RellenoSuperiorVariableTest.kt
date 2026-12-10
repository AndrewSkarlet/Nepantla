package com.project.nepantla

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Bloque 0.11.0 C1: rellenoSuperiorVariable debe medir y colocar exactamente como
// Modifier.padding(top = …). Corre en el teléfono:  ./gradlew connectedDebugAndroidTest
@RunWith(AndroidJUnit4::class)
class RellenoSuperiorVariableTest {
    @get:Rule
    val regla = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun mide_y_coloca_igual_que_padding_top() {
        val arriba = mutableStateOf(0.dp)
        regla.setContent {
            Box(Modifier.size(300.dp, 500.dp)) {
                Box(Modifier.fillMaxWidth().padding(top = arriba.value).padding(8.dp).fillMaxHeight().testTag("padding"))
            }
            Box(Modifier.size(300.dp, 500.dp)) {
                Box(Modifier.fillMaxWidth().rellenoSuperiorVariable { arriba.value }.padding(8.dp).fillMaxHeight().testTag("variable"))
            }
        }
        for (valor in listOf(0.dp, 12.dp, 24.5f.dp, 48.dp, 600.dp)) {
            regla.runOnIdle { arriba.value = valor }
            val a = regla.onNodeWithTag("padding").getUnclippedBoundsInRoot()
            val b = regla.onNodeWithTag("variable").getUnclippedBoundsInRoot()
            assertEquals("top con $valor", a.top, b.top)
            assertEquals("alto con $valor", a.height, b.height)
            assertEquals("ancho con $valor", a.width, b.width)
        }
    }
}
