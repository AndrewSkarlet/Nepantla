package com.project.nepantla

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// ---------- Ficha de artista ----------
//
// Imagen del artista al centro (galleta de 9 lados, la misma forma que en la
// biblioteca), su nombre y un selector Expressive de dos secciones. Cada sección
// reutiliza los componentes de la biblioteca: Álbumes = CuadriculaAlbumes;
// Canciones = ListaCanciones. Cambiar de sección no pierde al artista ni el scroll.

private val SECCIONES_ARTISTA = listOf("Álbumes", "Canciones")

@Composable
fun PantallaArtista(
    nombre: String,
    pistas: List<Cancion>,
    albumes: List<GrupoAlbum>,
    acciones: AccionesReproductor,
    colecciones: Colecciones,
    onAtras: () -> Unit,
    onAbrirAlbum: (String) -> Unit,
    onMantener: (Cancion) -> Unit
) {
    // "Atrás" lo atiende la Biblioteca (regresa a donde se abrió la ficha)
    var seccion by rememberSaveable(nombre) { mutableIntStateOf(0) }
    // Estados de scroll propios: al cambiar de sección y volver, cada una sigue donde estaba
    val gridAlbumes = rememberLazyGridState()
    val listaCanciones = rememberLazyListState()
    val ordenadas = remember(pistas) { pistas.sortedBy { it.titulo.lowercase() } }

    Column(Modifier.fillMaxSize()) {
        EncabezadoConAtras("", onAtras)
        // ----- Imagen destacada y nombre -----
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
        ) {
            Caratula(
                nombre,
                tamano = 120.dp,
                esquinas = 0.dp,
                forma = FormaArtista,
                id = pistas.firstOrNull()?.id,
                resolucionMax = 512
            )
            Spacer(Modifier.height(14.dp))
            Text(
                nombre,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "${albumes.size} ${if (albumes.size == 1) "álbum" else "álbumes"} · " +
                    "${pistas.size} ${if (pistas.size == 1) "canción" else "canciones"}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(22.dp))
        // ----- Selector Álbumes / Canciones (el mismo de la biblioteca) + mezclar -----
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(horizontal = 20.dp)
        ) {
            GrupoConectado(
                opciones = SECCIONES_ARTISTA,
                seleccion = seccion,
                onSeleccion = { seccion = it },
                modifier = Modifier.weight(1f)
            )
            if (pistas.isNotEmpty()) {
                BotonBurbuja(R.drawable.ic_shuffle, "Reproducción mixta") { acciones.mezclar(pistas) }
            }
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(
                targetState = seccion,
                transitionSpec = {
                    val dir = targetState.compareTo(initialState)
                    (slideInHorizontally(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { it * dir / 6 } +
                        fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { -it * dir / 6 } +
                            fadeOut(tween(150)))
                },
                label = "seccionArtista",
                modifier = Modifier.fillMaxSize()
            ) { s ->
                // Un poco de aire arriba para que las portadas no queden pegadas al selector
                CompositionLocalProvider(LocalEspacioSuperior provides { 6.dp }) {
                    if (s == 0) {
                        CuadriculaAlbumes(albumes, acciones, onAbrir = onAbrirAlbum, estadoGrid = gridAlbumes, conIndice = false)
                    } else {
                        ListaCanciones(ordenadas, acciones, colecciones, onMantener, estadoLista = listaCanciones, conIndice = false)
                    }
                }
            }
        }
    }
}
