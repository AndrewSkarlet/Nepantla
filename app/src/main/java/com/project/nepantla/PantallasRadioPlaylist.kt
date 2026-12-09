package com.project.nepantla

import androidx.compose.foundation.layout.statusBarsPadding
import android.widget.Toast
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import kotlin.math.roundToInt
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// ---------- Pestaña Playlist ----------

// Muestra las mismas listas que Biblioteca > Listas, pero como pestaña propia:
// sin botón de atrás en la raíz, y al abrir una lista se entra a sus canciones.
@Composable
fun PantallaPlaylist(
    porId: Map<Long, Cancion>,   // Índice de la biblioteca (del repositorio: no se reconstruye aquí)
    acciones: AccionesReproductor,
    colecciones: Colecciones
) {
    // null = todas las listas; si no, el nombre de la lista abierta
    var abierta by rememberSaveable { mutableStateOf<String?>(null) }
    var menuCancion by remember { mutableStateOf<Cancion?>(null) }
    var creandoListaPara by remember { mutableStateOf<Cancion?>(null) }
    var creandoListaVacia by remember { mutableStateOf(false) }
    val context = LocalContext.current

    AtrasEnPestana(enabled = abierta != null) { abierta = null }

    AnimatedContent(
        targetState = abierta,
        transitionSpec = {
            (fadeIn(tween(220)) +
                scaleIn(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.96f)) togetherWith
                fadeOut(tween(120))
        },
        label = "playlistAbierta"
    ) { nombre ->
        if (nombre == null) {
            VistaListas(
                colecciones = colecciones,
                porId = porId,
                onAbrir = { abierta = it },
                onNueva = { creandoListaVacia = true },
                onAtras = null,
                titulo = "Playlist"
            )
        } else {
            VistaCanciones(
                titulo = nombre,
                lista = remember(colecciones.listas, nombre, porId) { (colecciones.listas[nombre] ?: emptyList()).mapNotNull { porId[it] } },
                vacio = "Mantén presionada cualquier canción en Biblioteca para agregarla a esta lista",
                acciones = acciones,
                onAtras = { abierta = null },
                onMantener = { menuCancion = it }
            )
        }
    }

    menuCancion?.let { cancion ->
        MenuCancion(
            cancion = cancion,
            colecciones = colecciones,
            listaActual = abierta,
            acciones = acciones,
            onCerrar = { menuCancion = null },
            onNuevaLista = {
                creandoListaPara = cancion
                menuCancion = null
            },
            onAgregado = { lista ->
                Toast.makeText(context, "Agregada a \"$lista\"", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (creandoListaPara != null || creandoListaVacia) {
        DialogoNuevaLista(
            onCerrar = {
                creandoListaPara = null
                creandoListaVacia = false
            },
            onCrear = { nombre ->
                if (colecciones.crearLista(nombre)) {
                    creandoListaPara?.let { colecciones.agregarALista(nombre.trim(), it.id) }
                } else {
                    Toast.makeText(context, "Ya existe una lista con ese nombre", Toast.LENGTH_SHORT).show()
                }
                creandoListaPara = null
                creandoListaVacia = false
            }
        )
    }
}

// ---------- Pestaña Radio ----------

// Por ahora es un espacio reservado: la pestaña ya existe en la navegación
// y aquí se construirá la función de radio.
@Composable
fun PantallaRadio() {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text(
            "Radio",
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp)
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = EspacioFinal)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.graphicsLayer(scaleX = 3f, scaleY = 3f)) {
                        IconoRadioAnimado(seleccionado = true, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    "Próximamente",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Aquí vivirá la radio de Nepantla",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
