package com.project.nepantla

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Bloque 0.11.0 B3: navegación por pestañas con una sola pestaña compuesta.
//
// Estas pruebas corren una composición REAL de Compose (runtime, sin interfaz) en la
// JVM: ejercitan PestanaConEstado y AtrasEnPestana tal como los usa ContenedorPestanas.
// La animación (AnimatedContent) no se puede ejecutar aquí; se simula su efecto:
// una pestaña a la vez, o dos durante la transición (la que sale, inactiva).

// Aplicador vacío: solo interesa el estado de la composición, no dibujar nada
private class ApplicadorVacio : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) {}
    override fun insertBottomUp(index: Int, instance: Unit) {}
    override fun remove(index: Int, count: Int) {}
    override fun move(from: Int, to: Int, count: Int) {}
    override fun onClear() {}
}

// Dueño de ciclo de vida y de Atrás, como los que provee una Activity
private class AnfitrionPrueba : LifecycleOwner, OnBackPressedDispatcherOwner {
    private val registro = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    override val lifecycle: Lifecycle get() = registro
    override val onBackPressedDispatcher = OnBackPressedDispatcher()
}

// Una composición headless que avanza cuadro a cuadro
private class Escena(private val alcance: CoroutineScope, registro: SaveableStateRegistry? = null) {
    val anfitrion = AnfitrionPrueba()
    private val reloj = BroadcastFrameClock()
    private val recomposer = Recomposer(alcance.coroutineContext + reloj)
    private val composicion = Composition(ApplicadorVacio(), recomposer)
    private val registroRaiz = registro

    init {
        alcance.launch(reloj) { recomposer.runRecomposeAndApplyChanges() }
    }

    fun mostrar(contenido: @Composable () -> Unit) {
        composicion.setContent {
            CompositionLocalProvider(
                // BackHandler busca el despachador en el árbol de vistas: en la JVM de
                // pruebas, android.view.View no tiene contenido (sin padre ni etiquetas),
                // así que usa el de LocalOnBackPressedDispatcherOwner
                LocalView provides android.view.View(null as android.content.Context?),
                LocalLifecycleOwner provides anfitrion,
                LocalOnBackPressedDispatcherOwner provides anfitrion,
                LocalSaveableStateRegistry provides registroRaiz
            ) { contenido() }
        }
    }

    suspend fun avanzar() {
        repeat(4) {
            Snapshot.sendApplyNotifications()
            reloj.sendFrame(System.nanoTime())
            yield()
        }
    }

    fun cerrar() {
        composicion.dispose()
        recomposer.cancel()
    }
}

// Contenido de prueba de una pestaña: un contador guardable (como el scroll o la
// búsqueda), un valor NO guardable, su propio Atrás y el registro de si está compuesta
private class Sonda {
    val compuestas = mutableSetOf<Pestana>()
    val contadores = mutableMapOf<Pestana, MutableIntState>()
    val noGuardables = mutableMapOf<Pestana, MutableIntState>()
    val activas = mutableMapOf<Pestana, Boolean>()
    val atrasAtendidoPor = mutableListOf<Pestana>()
    // Pestañas con una sub-vista abierta (su Atrás la cerraría)
    val conSubVista = mutableSetOf<Pestana>()

    @Composable
    fun Contenido(p: Pestana) {
        val contador = rememberSaveable { mutableIntStateOf(0) }
        val noGuardable = remember { mutableIntStateOf(0) }
        contadores[p] = contador
        noGuardables[p] = noGuardable
        activas[p] = LocalPestanaActiva.current
        DisposableEffect(p) {
            compuestas += p
            onDispose { compuestas -= p }
        }
        AtrasEnPestana(enabled = p in conSubVista) { atrasAtendidoPor += p }
    }
}

class NavegacionPestanasTest {

    @Test
    fun solo_la_pestana_seleccionada_esta_compuesta() = runBlocking {
        val sonda = Sonda()
        var pestana by mutableStateOf(Pestana.INICIO)
        val escena = Escena(this)
        escena.mostrar {
            val guardados = rememberSaveableStateHolder()
            key(pestana) { PestanaConEstado(guardados, pestana, activa = true) { sonda.Contenido(pestana) } }
        }
        escena.avanzar()
        assertEquals(setOf(Pestana.INICIO), sonda.compuestas)

        pestana = Pestana.AJUSTES
        escena.avanzar()
        assertEquals(setOf(Pestana.AJUSTES), sonda.compuestas)
        escena.cerrar()
    }

    @Test
    fun el_estado_guardable_de_cada_pestana_sobrevive_al_cambiar_de_pestana() = runBlocking {
        val sonda = Sonda()
        var pestana by mutableStateOf(Pestana.BIBLIOTECA)
        val escena = Escena(this)
        escena.mostrar {
            val guardados = rememberSaveableStateHolder()
            key(pestana) { PestanaConEstado(guardados, pestana, activa = true) { sonda.Contenido(pestana) } }
        }
        escena.avanzar()
        sonda.contadores.getValue(Pestana.BIBLIOTECA).intValue = 7 // p. ej. posición de scroll
        sonda.noGuardables.getValue(Pestana.BIBLIOTECA).intValue = 99

        pestana = Pestana.INICIO
        escena.avanzar()
        sonda.contadores.getValue(Pestana.INICIO).intValue = 3

        pestana = Pestana.PLAYLIST
        escena.avanzar()
        pestana = Pestana.BIBLIOTECA
        escena.avanzar()
        assertEquals(7, sonda.contadores.getValue(Pestana.BIBLIOTECA).intValue)
        // Lo que no se guarda (remember) se reinicia: por eso pedidoAqui y el nombre del
        // perfil pasaron a rememberSaveable
        assertEquals(0, sonda.noGuardables.getValue(Pestana.BIBLIOTECA).intValue)

        pestana = Pestana.INICIO
        escena.avanzar()
        assertEquals(3, sonda.contadores.getValue(Pestana.INICIO).intValue)
        escena.cerrar()
    }

    @Test
    fun el_estado_de_todas_las_pestanas_sobrevive_a_recrear_la_activity() = runBlocking {
        val sonda = Sonda()
        val registro1 = SaveableStateRegistry(null) { true }
        var pestana by mutableStateOf(Pestana.BIBLIOTECA)
        val escena1 = Escena(this, registro1)
        val contenido: @Composable () -> Unit = {
            val guardados = rememberSaveableStateHolder()
            key(pestana) { PestanaConEstado(guardados, pestana, activa = true) { sonda.Contenido(pestana) } }
        }
        escena1.mostrar(contenido)
        escena1.avanzar()
        sonda.contadores.getValue(Pestana.BIBLIOTECA).intValue = 5
        pestana = Pestana.AJUSTES
        escena1.avanzar()
        sonda.contadores.getValue(Pestana.AJUSTES).intValue = 2

        // Android guarda el estado y destruye la Activity (p. ej. cambio de tema)
        val guardado = registro1.performSave()
        escena1.cerrar()

        val escena2 = Escena(this, SaveableStateRegistry(guardado) { true })
        escena2.mostrar(contenido)
        escena2.avanzar()
        assertEquals(2, sonda.contadores.getValue(Pestana.AJUSTES).intValue)
        pestana = Pestana.BIBLIOTECA
        escena2.avanzar()
        assertEquals(5, sonda.contadores.getValue(Pestana.BIBLIOTECA).intValue)
        escena2.cerrar()
    }

    @Test
    fun atras_de_una_pestana_que_no_esta_compuesta_no_interviene() = runBlocking {
        val sonda = Sonda()
        sonda.conSubVista += Pestana.BIBLIOTECA // p. ej. un álbum abierto en Biblioteca
        var pestana by mutableStateOf(Pestana.BIBLIOTECA)
        val escena = Escena(this)
        escena.mostrar {
            val guardados = rememberSaveableStateHolder()
            key(pestana) { PestanaConEstado(guardados, pestana, activa = true) { sonda.Contenido(pestana) } }
        }
        escena.avanzar()
        val despachador = escena.anfitrion.onBackPressedDispatcher
        assertTrue(despachador.hasEnabledCallbacks())

        // En Inicio, Atrás ya no cierra el álbum invisible de Biblioteca: no hay nadie
        // que lo atienda y Android hace lo normal (salir)
        pestana = Pestana.INICIO
        escena.avanzar()
        assertFalse(despachador.hasEnabledCallbacks())
        despachador.onBackPressed()
        assertTrue(sonda.atrasAtendidoPor.isEmpty())

        // De vuelta en Biblioteca, su Atrás vuelve a funcionar
        pestana = Pestana.BIBLIOTECA
        escena.avanzar()
        despachador.onBackPressed()
        assertEquals(listOf(Pestana.BIBLIOTECA), sonda.atrasAtendidoPor)
        escena.cerrar()
    }

    @Test
    fun durante_la_transicion_solo_la_pestana_que_entra_atiende_atras() = runBlocking {
        // Como en AnimatedContent: la que sale sigue compuesta un momento, inactiva.
        // Se compone DESPUÉS de la que entra: sin la regla, su Atrás (registrado al
        // último) sería el que gana
        val sonda = Sonda()
        sonda.conSubVista += Pestana.BIBLIOTECA
        sonda.conSubVista += Pestana.PLAYLIST
        val escena = Escena(this)
        escena.mostrar {
            val guardados = rememberSaveableStateHolder()
            key(Pestana.PLAYLIST) { PestanaConEstado(guardados, Pestana.PLAYLIST, activa = true) { sonda.Contenido(Pestana.PLAYLIST) } }
            key(Pestana.BIBLIOTECA) { PestanaConEstado(guardados, Pestana.BIBLIOTECA, activa = false) { sonda.Contenido(Pestana.BIBLIOTECA) } }
        }
        escena.avanzar()
        assertEquals(false, sonda.activas[Pestana.BIBLIOTECA])
        assertEquals(true, sonda.activas[Pestana.PLAYLIST])

        escena.anfitrion.onBackPressedDispatcher.onBackPressed()
        assertEquals(listOf(Pestana.PLAYLIST), sonda.atrasAtendidoPor)
        escena.cerrar()
    }

    @Test
    fun una_pestana_que_sale_con_subvista_no_retiene_el_atras() = runBlocking {
        // Solo la que sale tiene algo que cerrar (p. ej. un álbum abierto): Atrás no debe
        // ir a ella, sino al comportamiento normal de Android
        val sonda = Sonda()
        sonda.conSubVista += Pestana.BIBLIOTECA
        val escena = Escena(this)
        escena.mostrar {
            val guardados = rememberSaveableStateHolder()
            key(Pestana.INICIO) { PestanaConEstado(guardados, Pestana.INICIO, activa = true) { sonda.Contenido(Pestana.INICIO) } }
            key(Pestana.BIBLIOTECA) { PestanaConEstado(guardados, Pestana.BIBLIOTECA, activa = false) { sonda.Contenido(Pestana.BIBLIOTECA) } }
        }
        escena.avanzar()
        assertFalse(escena.anfitrion.onBackPressedDispatcher.hasEnabledCallbacks())
        escena.anfitrion.onBackPressedDispatcher.onBackPressed()
        assertTrue(sonda.atrasAtendidoPor.isEmpty())
        escena.cerrar()
    }

    @Test
    fun fuera_de_las_pestanas_el_contenido_se_considera_activo() = runBlocking {
        // Reproductor, hojas y diálogos no están dentro de una pestaña: deben seguir
        // atendiendo Atrás como antes
        var activa: Boolean? = null
        var atendido = false
        val escena = Escena(this)
        escena.mostrar {
            activa = LocalPestanaActiva.current
            AtrasEnPestana { atendido = true }
        }
        escena.avanzar()
        assertEquals(true, activa)
        escena.anfitrion.onBackPressedDispatcher.onBackPressed()
        assertTrue(atendido)
        escena.cerrar()
    }

    @Test
    fun la_direccion_sigue_el_orden_de_la_barra() {
        assertEquals(1, direccionTransicion(Pestana.INICIO, Pestana.AJUSTES))
        assertEquals(-1, direccionTransicion(Pestana.PLAYLIST, Pestana.BIBLIOTECA))
        assertEquals(0, direccionTransicion(Pestana.RADIO, Pestana.RADIO))
    }
}

class AtrasDeLaAppTest {
    @org.junit.Test fun `desde otra pestaña se va a Biblioteca, y ahi hacen falta dos toques`() {
        for (p in Pestana.entries - Pestana.BIBLIOTECA) for (avisado in listOf(false, true))
            org.junit.Assert.assertEquals(AccionAtras.IR_A_BIBLIOTECA, accionAtras(p, avisado))
        org.junit.Assert.assertEquals(AccionAtras.AVISAR, accionAtras(Pestana.BIBLIOTECA, false))
        org.junit.Assert.assertEquals(AccionAtras.SALIR, accionAtras(Pestana.BIBLIOTECA, true))
    }
}
