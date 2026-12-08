package com.project.nepantla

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
import androidx.activity.compose.BackHandler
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

// ---------- Búsqueda ----------

// Píldora de búsqueda: "Busca en tu biblioteca" + botón Cancelar al activarse
@Composable
fun BarraBusqueda(
    consulta: String,
    onConsulta: (String) -> Unit,
    buscando: Boolean,
    onActivar: () -> Unit,
    onCancelar: () -> Unit
) {
    val colores = MaterialTheme.colorScheme
    val foco = remember { FocusRequester() }
    LaunchedEffect(buscando) { if (buscando) foco.requestFocus() }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = colores.surfaceContainerHigh,
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 14.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_search),
                    contentDescription = null,
                    tint = colores.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (consulta.isEmpty()) {
                        Text(
                            "Busca en tu biblioteca",
                            color = colores.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                    BasicTextField(
                        value = consulta,
                        onValueChange = onConsulta,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colores.onSurface),
                        cursorBrush = SolidColor(colores.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(foco)
                            .onFocusChanged { if (it.isFocused) onActivar() }
                    )
                }
                if (consulta.isNotEmpty()) {
                    Text(
                        "✕",
                        color = colores.onSurfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onConsulta("") }
                            .padding(6.dp)
                    )
                }
            }
        }
        AnimatedVisibility(visible = buscando) {
            TextButton(onClick = onCancelar) { Text("Cancelar") }
        }
    }
}

@Composable
fun ResultadosBusqueda(
    canciones: List<Cancion>,
    albumes: List<GrupoAlbum>,
    artistas: List<Pair<String, List<Cancion>>>,
    consulta: String,
    acciones: AccionesReproductor,
    onMantener: (Cancion) -> Unit,
    onAbrirAlbum: (String) -> Unit,   // identidad del álbum
    onAbrirArtista: (String) -> Unit, // nombre del artista
    colecciones: Colecciones
) {
    val q = consulta.trim()
    if (q.isEmpty()) {
        MensajeSuave("Busca canciones, álbumes o artistas")
        return
    }
    val rArtistas = remember(q, artistas) { artistas.filter { it.first.contains(q, ignoreCase = true) } }
    val rAlbumes = remember(q, albumes) { albumes.filter { it.nombre.contains(q, ignoreCase = true) } }
    val rCanciones = remember(q, canciones) {
        canciones.filter {
            it.titulo.contains(q, ignoreCase = true) || it.artista.contains(q, ignoreCase = true)
        }
    }
    if (rArtistas.isEmpty() && rAlbumes.isEmpty() && rCanciones.isEmpty()) {
        MensajeSuave("Sin resultados para \"$q\"")
        return
    }

    LazyColumn(contentPadding = PaddingValues(bottom = EspacioFinal)) {
        if (rArtistas.isNotEmpty()) {
            item { EncabezadoResultados("Artistas") }
            // Tarjetas pegadas, como la lista de artistas (imagen de 9 lados).
            // Tocar abre la ficha del artista (no reproduce).
            val mostrados = rArtistas.take(5)
            itemsIndexed(mostrados, key = { _, a -> "ar:" + a.first }) { i, (nombre, pistas) ->
                FilaTarjeta(nombre, textoPistas(pistas.size), pistas.first().id, FormaArtista,
                    primera = i == 0, ultima = i == mostrados.lastIndex) { onAbrirArtista(nombre) }
                if (i < mostrados.lastIndex) Spacer(Modifier.height(3.dp))
            }
        }
        if (rAlbumes.isNotEmpty()) {
            item { EncabezadoResultados("Álbumes") }
            // Tocar abre el álbum para elegir una canción (no reproduce)
            val mostrados = rAlbumes.take(5)
            itemsIndexed(mostrados, key = { _, g -> "al:" + g.clave }) { i, grupo ->
                FilaTarjeta(grupo.nombre, grupo.artista, grupo.pistas.first().id, null,
                    primera = i == 0, ultima = i == mostrados.lastIndex) { onAbrirAlbum(grupo.clave) }
                if (i < mostrados.lastIndex) Spacer(Modifier.height(3.dp))
            }
        }
        if (rCanciones.isNotEmpty()) {
            item { EncabezadoResultados("Canciones") }
            // Mismas filas agrupadas que la lista de canciones de la biblioteca
            itemsIndexed(rCanciones, key = { _, c -> "c:" + c.id }) { i, c ->
                FilaCancionAgrupada(
                    c, posicion = i, total = rCanciones.size,
                    favorito = colecciones.esFavorito(c.id),
                    onClick = { acciones.reproducir(rCanciones, i) },
                    onMantener = { onMantener(c) }
                )
                if (i < rCanciones.lastIndex) Spacer(Modifier.height(3.dp))
            }
        }
    }
}

@Composable
internal fun EncabezadoResultados(texto: String) {
    Text(
        texto,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp)
    )
}

@Composable
internal fun MensajeSuave(texto: String) {
    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 48.dp, start = 32.dp, end = 32.dp)
    ) {
        Text(
            texto,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}
