package com.project.nepantla

import androidx.compose.material3.FilledTonalButton
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    val estadoCuadricula = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    var anadiendo by remember { mutableStateOf<List<Cancion>?>(null) }
    AlReseleccionar { if (abierta != null) abierta = null else estadoCuadricula.animateScrollToItem(0) }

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
                acciones = acciones,
                onAbrir = { abierta = it },
                onNueva = { creandoListaVacia = true },
                onAtras = null,
                titulo = "Playlist",
                estado = estadoCuadricula
            )
        } else {
            VistaDeLista(
                clave = nombre,
                porId = porId,
                colecciones = colecciones,
                acciones = acciones,
                onAtras = { abierta = null },
                onAnadirALista = { anadiendo = it },
                onMantener = { menuCancion = it },
                onRenombrada = { abierta = it }
            )
        }
    }

    anadiendo?.let { grupo ->
        DialogoAnadirALista(
            colecciones = colecciones,
            onElegir = { destino ->
                colecciones.agregarALista(destino, grupo.map { it.id })
                Toast.makeText(context, "Agregado a \"$destino\"", Toast.LENGTH_SHORT).show()
                anadiendo = null
            },
            onNueva = { creandoListaVacia = true; anadiendo = null },
            onCerrar = { anadiendo = null }
        )
    }

    menuCancion?.let { cancion ->
        MenuCancion(
            cancion = cancion,
            colecciones = colecciones,
            listaActual = abierta?.takeUnless { it.startsWith(PREFIJO_AUTO) },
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

// Diseño de la radio. Todavía no reproduce: las estaciones son de ejemplo y lo dicen.
private val ESTACIONES_EJEMPLO = listOf(
    Triple("Radio Bosque", "Indie en español", Color(0xFF5B8C3E)),
    Triple("Jazz de Medianoche", "Jazz", Color(0xFF3A6BB0)),
    Triple("Onda Tropical", "Cumbia y salsa", Color(0xFFC4492F))
)
private val GENEROS_RADIO = listOf("Noticias", "Rock", "Jazz", "Clásica", "Regional", "Electrónica")

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun PantallaRadio() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scroll = rememberScrollState()
    AlReseleccionar { scroll.animateScrollTo(0) }
    var fuente by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    fun pronto() = android.widget.Toast.makeText(context, "La radio llegará pronto", android.widget.Toast.LENGTH_SHORT).show()
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = EspacioFinal)
    ) {
        Text(
            "Radio", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 4.dp)
        )
        GrupoConectado(
            opciones = listOf("Internet", "FM"),
            seleccion = fuente,
            onSeleccion = { fuente = it },
            modifier = Modifier.padding(top = 16.dp, bottom = 20.dp)
        )
        if (fuente == 0) {
            Text(
                "Tus estaciones", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp, bottom = 10.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                ESTACIONES_EJEMPLO.forEachIndexed { i, (nombre, genero, color) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(formaEnGrupo(i, ESTACIONES_EJEMPLO.size))
                            .background(colorTarjeta())
                            .clickable { pronto() }
                            .padding(12.dp)
                    ) {
                        Box(
                            Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(color),
                            contentAlignment = Alignment.Center
                        ) { Text(nombre.take(1), color = Color.White, fontWeight = FontWeight.Bold) }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(nombre, style = MaterialTheme.typography.titleMedium)
                            Text("$genero · ejemplo", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(painterResource(R.drawable.ic_play), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text(
                "Explorar por género", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp, top = 24.dp, bottom = 6.dp)
            )
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GENEROS_RADIO.forEach { g -> FilledTonalButton(onClick = { pronto() }) { Text(g) } }
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth().padding(top = 48.dp, start = 24.dp, end = 24.dp)
            ) {
                Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.graphicsLayer(scaleX = 3f, scaleY = 3f)) {
                        IconoRadioAnimado(seleccionado = true, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text("FM próximamente", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "Depende de que el teléfono tenga receptor FM y deje usarlo a las apps",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
    androidx.compose.material3.FloatingActionButton(
        onClick = { pronto() },
        shape = androidx.compose.foundation.shape.CircleShape,
        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = EspacioFinal + 8.dp)
    ) {
        Icon(painterResource(R.drawable.ic_add), contentDescription = "Agregar estación")
    }
    }
}
