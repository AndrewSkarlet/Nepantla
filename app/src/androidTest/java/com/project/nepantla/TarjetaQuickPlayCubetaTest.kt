package com.project.nepantla

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.util.Collections

// Bloque 0.11.0 M4: las tarjetas de «Reproducción rápida» de Inicio piden la cubeta 256
// (como las cuadrículas), no la 512. Corre en el teléfono (compilación Debug, donde
// existe la instrumentación P0):  ./gradlew connectedDebugAndroidTest
//
// Evidencia: la línea LECTURA de P0 lleva el tamaño con que Caratulas.leer() fue
// llamado (`pedido=`) y el resumen cuenta el fallo por cubeta (`cargar:N`). Se usa un id
// inexistente (único por prueba) para que no haya nada en caché: la petición llega a
// leer() y queda registrada con su cubeta. Un control con la misma Caratula SIN tope y
// el mismo tamaño debe pedir 512: así se demuestra que el tamaño de la prueba cae de
// verdad en la cubeta 512 y que es el tope de TarjetaQuickPlay el que la baja a 256.
@RunWith(AndroidJUnit4::class)
class TarjetaQuickPlayCubetaTest {
    @get:Rule
    val regla = createAndroidComposeRule<ComponentActivity>()

    private val lineas = Collections.synchronizedList(mutableListOf<String>())
    private lateinit var salidaOriginal: (String) -> Unit

    // Geometría real del Motorola Edge 60 Fusion (registro P0: densidad 2,8125, 1220 px de ancho)
    private val densidadMotorola = Density(2.8125f, 1f)
    private val ladoVerticalPx = 358    // 3 columnas: (1220 − 2·45 − 2·28) / 3
    private val ladoHorizontalPx = 413  // 6 columnas en horizontal (2712 px)

    @Before
    fun preparar() {
        salidaOriginal = DiagnosticoPortadas.salida
        DiagnosticoPortadas.reiniciar()
        DiagnosticoPortadas.salida = { lineas.add(it) }
    }

    @After
    fun restaurar() {
        DiagnosticoPortadas.salida = salidaOriginal
        DiagnosticoPortadas.reiniciar()
    }

    private fun idUnico(): Long = 900_000_000_000L + System.nanoTime() % 1_000_000_000L

    @Composable
    private fun ConLado(px: Int, contenido: @Composable () -> Unit) {
        CompositionLocalProvider(LocalDensity provides densidadMotorola) {
            val lado = with(densidadMotorola) { px.toDp() }
            Box(Modifier.requiredSize(lado)) { contenido() }
        }
    }

    // Espera la línea LECTURA del id y devuelve su `pedido`
    private fun pedidoDe(id: Long): Int {
        regla.waitUntil(timeoutMillis = 10_000) { lineas.toList().any { it.startsWith("LECTURA") && it.contains(" id=$id ") } }
        val linea = lineas.toList().first { it.startsWith("LECTURA") && it.contains(" id=$id ") }
        assertTrue("Debe pedirse por la vía cargar: $linea", linea.contains("via=cargar "))
        return Regex(" pedido=(\\d+) ").find(linea)!!.groupValues[1].toInt()
    }

    private fun fallosDelResumen(): String {
        lineas.clear()
        DiagnosticoPortadas.resumen("prueba")
        val resumen = lineas.toList().first { it.startsWith("RESUMEN") }
        return Regex("fallos=\\{([^}]*)\\}").find(resumen)!!.groupValues[1]
    }

    private fun cancion(id: Long) = Cancion(id, "Prueba", "Artista", "Álbum", 0L, Uri.EMPTY)

    @Test
    fun control_sin_tope_el_mismo_tamano_pide_512() {
        val id = idUnico()
        regla.setContent {
            ConLado(ladoVerticalPx) { Caratula("Prueba", tamano = 120.dp, esquinas = 16.dp, rellenar = true, id = id) }
        }
        assertEquals(512, pedidoDe(id))
        assertEquals("cargar:512=1", fallosDelResumen())
    }

    @Test
    fun tarjeta_quick_play_en_vertical_pide_256_y_no_512() {
        val id = idUnico()
        regla.setContent {
            ConLado(ladoVerticalPx) { TarjetaQuickPlay(cancion = cancion(id), onClick = {}) }
        }
        assertEquals(256, pedidoDe(id))
        val fallos = fallosDelResumen()
        assertEquals("cargar:256=1", fallos)
        assertFalse(fallos.contains("cargar:512"))
    }

    @Test
    fun tarjeta_quick_play_en_horizontal_pide_256_y_no_512() {
        val id = idUnico()
        regla.setContent {
            ConLado(ladoHorizontalPx) { TarjetaQuickPlay(cancion = cancion(id), onClick = {}) }
        }
        assertEquals(256, pedidoDe(id))
        val fallos = fallosDelResumen()
        assertEquals("cargar:256=1", fallos)
        assertFalse(fallos.contains("cargar:512"))
    }
}
