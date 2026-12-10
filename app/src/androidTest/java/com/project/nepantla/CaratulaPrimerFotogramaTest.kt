package com.project.nepantla

import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections

// Bloque 0.11.0 M4b: si la portada ya está en RAM, Caratula la muestra desde el PRIMER
// fotograma (sin la inicial), también con `rellenar`. Corre en el teléfono, compilación
// Debug:  ./gradlew connectedDebugAndroidTest
//
// Usa portadas REALES del teléfono (MediaStore): se cargan primero en la RAM con
// Caratulas.cargar (la caché es privada) y luego se compone Caratula con el reloj de
// Compose detenido: lo que se ve en ese primer fotograma es la composición inicial.
// Si el teléfono no tiene canciones con portada (o la app no tiene permiso para
// leerlas), las pruebas que las necesitan se omiten (assume), no pasan en falso.
@RunWith(AndroidJUnit4::class)
class CaratulaPrimerFotogramaTest {
    @get:Rule
    val regla = createAndroidComposeRule<ComponentActivity>()

    private val lineas = Collections.synchronizedList(mutableListOf<String>())
    private lateinit var salidaOriginal: (String) -> Unit
    private val contexto get() = regla.activity.applicationContext

    // Geometría del Motorola Edge 60 Fusion (P0): densidad 2,8125
    private val densidad = Density(2.8125f, 1f)
    private val INICIAL = "Ж" // letra que solo puede venir de esta prueba

    @Before
    fun preparar() {
        salidaOriginal = DiagnosticoPortadas.salida
        DiagnosticoPortadas.salida = { lineas.add(it) }
    }

    @After
    fun restaurar() {
        DiagnosticoPortadas.salida = salidaOriginal
        DiagnosticoPortadas.reiniciar()
    }

    // Ids de canciones del teléfono; cada prueba usa los suyos para no compartir caché
    private fun idsDelTelefono(): List<Long> = runCatching {
        contexto.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Audio.Media._ID),
            "${MediaStore.Audio.Media.IS_MUSIC} != 0", null, "${MediaStore.Audio.Media._ID} DESC"
        )?.use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }
    }.getOrNull().orEmpty()

    // Una canción con portada, distinta para cada prueba, ya cargada en RAM en `cubeta`
    private fun portadaEnRam(desplazamiento: Int, cubeta: Int): Long {
        val candidatas = idsDelTelefono().drop(desplazamiento * 25).take(25)
        val id = candidatas.firstOrNull { runBlocking { Caratulas.cargar(contexto, it, cubeta) } != null }
        assumeTrue("No hay canciones con portada accesibles en el teléfono", id != null)
        // Lo anterior fue preparación: se empieza a contar desde aquí
        DiagnosticoPortadas.reiniciar()
        lineas.clear()
        return id!!
    }

    @Composable
    private fun ConLado(px: Int, contenido: @Composable () -> Unit) {
        CompositionLocalProvider(LocalDensity provides densidad) {
            Box(Modifier.requiredSize(with(densidad) { px.toDp() })) { contenido() }
        }
    }

    // Compone con el reloj detenido: el árbol que se consulta es el del primer fotograma
    private fun componerPrimerFotograma(contenido: @Composable () -> Unit) {
        regla.mainClock.autoAdvance = false
        regla.setContent(contenido)
    }

    private fun dejarCorrer() {
        regla.mainClock.autoAdvance = true
        regla.waitForIdle()
        Thread.sleep(300) // por si quedara una lectura en el hilo de fondo
        regla.waitForIdle()
    }

    private fun lecturasDe(id: Long) = lineas.toList().filter { it.startsWith("LECTURA") && it.contains(" id=$id ") }

    private fun resumen(campo: String): String {
        lineas.clear()
        DiagnosticoPortadas.resumen("prueba")
        val r = lineas.toList().first { it.startsWith("RESUMEN") }
        return Regex("$campo=\\{([^}]*)\\}").find(r)!!.groupValues[1]
    }

    @Test
    fun rellenar_con_portada_en_ram_se_ve_desde_el_primer_fotograma() {
        val id = portadaEnRam(0, 256)
        componerPrimerFotograma {
            // Tarjeta de Inicio: ~358 px, tope 256
            ConLado(358) { Caratula("${INICIAL}prueba", tamano = 120.dp, esquinas = 16.dp, rellenar = true, id = id, resolucionMax = 256) }
        }
        regla.onNodeWithText(INICIAL).assertDoesNotExist()
        dejarCorrer()
        regla.onNodeWithText(INICIAL).assertDoesNotExist()
        assertTrue("No debe volver a leer lo que ya está en RAM", lecturasDe(id).isEmpty())
        assertEquals("cargar:256=1", resumen("aciertos"))
        assertEquals("", resumen("fallos"))
    }

    @Test
    fun tamano_fijo_con_portada_en_ram_se_ve_desde_el_primer_fotograma() {
        val id = portadaEnRam(1, 144)
        componerPrimerFotograma {
            Caratula("${INICIAL}prueba", tamano = 50.dp, esquinas = 14.dp, id = id, resolucionMax = 144)
        }
        regla.onNodeWithText(INICIAL).assertDoesNotExist()
        dejarCorrer()
        assertTrue(lecturasDe(id).isEmpty())
        assertEquals("cargar:144=1", resumen("aciertos"))
    }

    @Test
    fun control_sin_portada_en_ram_muestra_la_inicial_y_pide_solo_la_cubeta_real() {
        // Id inexistente: nada en RAM. Cuadrícula de listas: nominal 160 dp (450 px → 512),
        // medida ~545 px → 1024. Solo debe pedirse la real (1024), nunca la estimada.
        val id = 900_000_000_000L + System.nanoTime() % 1_000_000_000L
        DiagnosticoPortadas.reiniciar(); lineas.clear()
        componerPrimerFotograma {
            ConLado(545) { Caratula("${INICIAL}prueba", tamano = 160.dp, esquinas = 0.dp, rellenar = true, id = id) }
        }
        regla.onNodeWithText(INICIAL).assertExists()
        dejarCorrer()
        regla.waitUntil(10_000) { lecturasDe(id).isNotEmpty() }
        val pedidos = lecturasDe(id).map { Regex(" pedido=(\\d+) ").find(it)!!.groupValues[1].toInt() }
        assertEquals(listOf(1024), pedidos)
        val fallos = resumen("fallos")
        assertEquals("cargar:1024=1", fallos)
        assertFalse(fallos.contains("cargar:512"))
    }

    @Test
    fun listas_estimada_512_medida_1024_con_1024_en_ram_no_vuelve_a_leer() {
        val id = portadaEnRam(2, 1024)
        componerPrimerFotograma {
            ConLado(545) { Caratula("${INICIAL}prueba", tamano = 160.dp, esquinas = 0.dp, rellenar = true, id = id) }
        }
        // La estimada (512) ya la sirve la entrada de 1024
        regla.onNodeWithText(INICIAL).assertDoesNotExist()
        dejarCorrer()
        regla.onNodeWithText(INICIAL).assertDoesNotExist()
        assertTrue(lecturasDe(id).isEmpty())
        assertEquals("cargar:1024=1", resumen("aciertos"))
        assertEquals("", resumen("fallos"))
    }

    @Test
    fun listas_con_solo_512_en_ram_la_muestra_y_pide_1024() {
        val id = portadaEnRam(3, 512)
        componerPrimerFotograma {
            ConLado(545) { Caratula("${INICIAL}prueba", tamano = 160.dp, esquinas = 0.dp, rellenar = true, id = id) }
        }
        // Primer fotograma: la de 512 (estimada) en vez de la inicial
        regla.onNodeWithText(INICIAL).assertDoesNotExist()
        dejarCorrer()
        regla.waitUntil(10_000) { lecturasDe(id).isNotEmpty() }
        val pedidos = lecturasDe(id).map { Regex(" pedido=(\\d+) ").find(it)!!.groupValues[1].toInt() }
        assertEquals("Con el tamaño real se pide 1024, una sola vez", listOf(1024), pedidos)
        regla.onNodeWithText(INICIAL).assertDoesNotExist()
        assertFalse(resumen("fallos").contains("cargar:512"))
    }
}
