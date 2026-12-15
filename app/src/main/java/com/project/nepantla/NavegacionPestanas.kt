package com.project.nepantla

import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier

// ---------- Navegación entre pestañas ----------
//
// Solo la pestaña seleccionada está compuesta. Antes, HorizontalPager con
// beyondViewportPageCount = 4 mantenía las cinco compuestas, medidas y colocadas.
// El estado de cada pestaña (scroll, búsqueda, lista/cuadrícula, sub-vista…) vive en
// rememberSaveable y se guarda por pestaña con rememberSaveableStateHolder: al volver,
// todo sigue donde estaba.
//
// Durante la transición conviven dos pestañas un momento. La que sale queda INACTIVA
// (LocalPestanaActiva = false): no atiende el botón Atrás ni cambia estados globales.

// true si el contenido pertenece a la pestaña seleccionada. Fuera de las pestañas
// (reproductor, hojas, diálogos) vale true: se comportan como siempre.
val LocalPestanaActiva = compositionLocalOf { true }

// BackHandler que solo actúa en la pestaña seleccionada: una pestaña que sale (o que
// no se ve) nunca intercepta el botón Atrás
@Composable
fun AtrasEnPestana(enabled: Boolean = true, onBack: () -> Unit) {
    BackHandler(enabled = enabled && LocalPestanaActiva.current, onBack = onBack)
}

// Contenido de una pestaña con su estado guardado aparte (clave = nombre de la pestaña)
@Composable
fun PestanaConEstado(
    guardados: SaveableStateHolder,
    pestana: Pestana,
    activa: Boolean,
    contenido: @Composable () -> Unit
) {
    guardados.SaveableStateProvider(pestana.name) {
        CompositionLocalProvider(LocalPestanaActiva provides activa, content = contenido)
    }
}

// Hacia dónde se desplaza la pestaña nueva: +1 si está a la derecha en la barra, -1 si
// está a la izquierda (como antes con el pager), 0 si es la misma
fun direccionTransicion(desde: Pestana, hacia: Pestana): Int = hacia.ordinal.compareTo(desde.ordinal)

// Transición corta: desplazamiento de 1/10 del ancho + fundido
private const val DURACION_ENTRADA_MS = 220
private const val DURACION_SALIDA_MS = 150
private const val FRACCION_DESPLAZAMIENTO = 10

@Composable
fun ContenedorPestanas(
    pestana: Pestana,
    modifier: Modifier = Modifier,
    contenido: @Composable (Pestana) -> Unit
) {
    val guardados = rememberSaveableStateHolder()
    AnimatedContent(
        targetState = pestana,
        modifier = modifier,
        transitionSpec = {
            val dir = direccionTransicion(initialState, targetState)
            (slideInHorizontally(tween(DURACION_ENTRADA_MS, easing = FastOutSlowInEasing)) { it * dir / FRACCION_DESPLAZAMIENTO } +
                fadeIn(tween(DURACION_ENTRADA_MS))) togetherWith
                (slideOutHorizontally(tween(DURACION_ENTRADA_MS, easing = FastOutSlowInEasing)) { -it * dir / FRACCION_DESPLAZAMIENTO } +
                    fadeOut(tween(DURACION_SALIDA_MS)))
        },
        label = "pestanas"
    ) { p ->
        // Visible = es la pestaña de destino; PostExit = es la que se va
        PestanaConEstado(guardados, p, activa = transition.targetState == EnterExitState.Visible) {
            contenido(p)
        }
    }
}

// Tocar en la barra la pestaña actual: primero regresa a su pantalla principal y,
// si ya está en ella, sube hasta arriba
@Composable
fun AlReseleccionar(accion: suspend () -> Unit) {
    val activa = LocalPestanaActiva.current
    val alEntrar = remember { EstadoUI.reseleccion }
    var atendida by remember { mutableIntStateOf(alEntrar) }
    val actual by rememberUpdatedState(accion)
    LaunchedEffect(EstadoUI.reseleccion) {
        if (activa && EstadoUI.reseleccion != atendida) {
            atendida = EstadoUI.reseleccion
            actual()
        }
    }
}
