package com.project.nepantla

import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.HorizontalDivider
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

// ---------- Burbujas y botones ----------

@Composable
fun BurbujaColeccion(
    titulo: String,
    detalle: String,
    @DrawableRes icono: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colores = MaterialTheme.colorScheme
    Surface(
        color = colores.secondaryContainer,
        shape = CircleShape,
        modifier = modifier
            .height(56.dp)
            .presionable(onClick = onClick, forma = CircleShape)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Surface(color = colores.secondary, shape = CircleShape, modifier = Modifier.size(40.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painterResource(icono),
                        contentDescription = null,
                        tint = colores.onSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column {
                // Tres burbujas en una fila: una sola línea, con puntos suspensivos si no cabe
                Text(titulo, fontWeight = FontWeight.SemiBold, color = colores.onSecondaryContainer,
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(
                    detalle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colores.onSecondaryContainer.copy(alpha = 0.75f),
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }
        }
    }
}

// Si onAtras es null no hay botón de atrás y el título sale grande, como
// encabezado principal de una pestaña (por ejemplo, Playlist).
@Composable
internal fun EncabezadoConAtras(titulo: String, onAtras: (() -> Unit)?, derecha: @Composable () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(
                start = if (onAtras != null) 8.dp else 20.dp,
                end = 16.dp,
                top = if (onAtras != null) 16.dp else 20.dp,
                bottom = 8.dp
            )
    ) {
        if (onAtras != null) {
            IconButton(onClick = onAtras) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = "Atrás")
            }
        }
        Text(
            titulo,
            style = if (onAtras != null) MaterialTheme.typography.headlineMedium
            else MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        derecha()
    }
}

// ---------- Sub-vistas: favoritos, listas y una lista ----------

@Composable
fun VistaCanciones(
    titulo: String,
    lista: List<Cancion>,
    vacio: String,
    acciones: AccionesReproductor,
    onAtras: () -> Unit,
    onMantener: (Cancion) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        EncabezadoConAtras(titulo, onAtras) {
            if (lista.isNotEmpty()) {
                BotonBurbuja(R.drawable.ic_shuffle, "Reproducción mixta") { acciones.mezclar(lista) }
            }
        }
        if (lista.isEmpty()) {
            MensajeSuave(vacio)
        } else {
            LazyColumn(
                contentPadding = PaddingValues(top = 4.dp, bottom = EspacioFinal),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                itemsIndexed(lista, key = { _, c -> c.id }) { i, c ->
                    FilaCancionAgrupada(
                        c,
                        posicion = i,
                        total = lista.size,
                        favorito = false,
                        onClick = { acciones.reproducir(lista, i) },
                        onMantener = { onMantener(c) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VistaListas(
    colecciones: Colecciones,
    porId: Map<Long, Cancion>,
    onAbrir: (String) -> Unit,
    onNueva: () -> Unit,
    onAtras: (() -> Unit)?,
    titulo: String = "Listas"
) {
    var borrar by remember { mutableStateOf<String?>(null) }
    val nombres = colecciones.listas.keys.sortedBy { it.lowercase() }

    Column(Modifier.fillMaxSize()) {
        EncabezadoConAtras(titulo, onAtras) {
            BotonBurbuja(R.drawable.ic_add, "Nueva lista", onClick = onNueva)
        }
        if (nombres.isEmpty()) {
            MensajeSuave("Aún no tienes listas. Toca + para crear una.")
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = EspacioFinal),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                items(nombres, key = { it }) { nombre ->
                    val ids = colecciones.listas[nombre] ?: emptyList()
                    val primera = ids.firstNotNullOfOrNull { porId[it] }
                    val forma = remember(nombre) { formaParaTexto(nombre) }
                    val interaccion = remember { MutableInteractionSource() }
                    Column(
                        Modifier.tocable(
                            interaccion,
                            onClick = { onAbrir(nombre) },
                            onLongClick = { borrar = nombre }
                        )
                    ) {
                        Box(
                            Modifier
                                .aspectRatio(1f)
                                .ondaEn(interaccion, forma)
                        ) {
                            Caratula(
                                texto = nombre,
                                tamano = 160.dp,
                                esquinas = 0.dp,
                                rellenar = true,
                                forma = forma,
                                id = primera?.id
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(nombre, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${ids.size} canciones",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    borrar?.let { nombre ->
        AlertDialog(
            onDismissRequest = { borrar = null },
            title = { BarrasDeHoja(ajustarBordes = false); Text("¿Borrar \"$nombre\"?") },
            text = { Text("Las canciones no se borran del teléfono, solo la lista.") },
            confirmButton = {
                TextButton(onClick = {
                    colecciones.borrarLista(nombre)
                    borrar = null
                }) { Text("Borrar") }
            },
            dismissButton = { TextButton(onClick = { borrar = null }) { Text("Cancelar") } }
        )
    }
}

// ---------- Menú de canción y diálogo de lista nueva ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MenuCancion(
    cancion: Cancion,
    colecciones: Colecciones,
    listaActual: String?,
    onCerrar: () -> Unit,
    onNuevaLista: () -> Unit,
    onAgregado: (String) -> Unit,
    acciones: AccionesReproductor? = null
) {
    val context = LocalContext.current
    val esFav = colecciones.esFavorito(cancion.id)

    // Los íconos del menú se pintan con el color de la portada de la canción
    val base = MaterialTheme.colorScheme
    val oscuro = base.onSurface.luminance() > 0.5f
    val semilla = rememberSemillaPortada(cancion.id)
    val tinte = remember(semilla, base, oscuro) {
        semilla?.let { esquemaDesdeSemilla(it, base, oscuro).primary } ?: base.primary
    }

    ModalBottomSheet(onDismissRequest = onCerrar) {
        BarrasDeHoja()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Caratula(cancion.titulo, tamano = 56.dp, esquinas = 16.dp, id = cancion.id)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(cancion.titulo, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    cancion.artista,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (acciones != null) {
            HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            OpcionMenu("Reproducir siguiente", R.drawable.ic_play_next, tinte) {
                acciones.reproducirSiguiente(listOf(cancion))
                Toast.makeText(context, "Sonará después de la canción actual", Toast.LENGTH_SHORT).show()
                onCerrar()
            }
            OpcionMenu("Agregar a la fila", R.drawable.ic_queue_add, tinte) {
                acciones.agregarAFila(listOf(cancion))
                Toast.makeText(context, "Agregada a la fila", Toast.LENGTH_SHORT).show()
                onCerrar()
            }
        }

        HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        OpcionMenu(
            texto = if (esFav) "Quitar de favoritos" else "Agregar a favoritos",
            icono = if (esFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
            tinte = tinte
        ) {
            colecciones.alternarFavorito(cancion.id)
            onCerrar()
        }

        if (listaActual != null) {
            OpcionMenu("Quitar de \"$listaActual\"", R.drawable.ic_playlist, tinte) {
                colecciones.quitarDeLista(listaActual, cancion.id)
                onCerrar()
            }
        }

        HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        Text(
            "Añadir a la lista",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 4.dp)
        )
        colecciones.listas.keys.sortedBy { it.lowercase() }
            .filter { it != listaActual }
            .forEach { nombre ->
                OpcionMenu(nombre, R.drawable.ic_playlist_add, tinte) {
                    colecciones.agregarALista(nombre, cancion.id)
                    onAgregado(nombre)
                    onCerrar()
                }
            }
        OpcionMenu("Nueva lista…", R.drawable.ic_add, tinte, onClick = onNuevaLista)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun OpcionMenu(
    texto: String,
    @DrawableRes icono: Int,
    tinte: Color = Color.Unspecified,
    onClick: () -> Unit
) {
    ListItem(
        headlineContent = { Text(texto) },
        leadingContent = {
            Icon(
                painterResource(icono),
                contentDescription = null,
                tint = if (tinte == Color.Unspecified) LocalContentColor.current else tinte
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick)
    )
}

@Composable
fun DialogoNuevaLista(onCerrar: () -> Unit, onCrear: (String) -> Unit) {
    var nombre by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { BarrasDeHoja(ajustarBordes = false); Text("Nueva lista") },
        text = {
            OutlinedTextField(
                value = nombre,
                onValueChange = { nombre = it },
                placeholder = { Text("Nombre de la lista") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp)
            )
        },
        confirmButton = {
            TextButton(onClick = { onCrear(nombre) }, enabled = nombre.isNotBlank()) { Text("Crear") }
        },
        dismissButton = { TextButton(onClick = onCerrar) { Text("Cancelar") } }
    )
}
