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
import androidx.compose.runtime.collectAsState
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
        AnadirALista(grupo, colecciones) { anadiendo = null }
    }

    menuCancion?.let { cancion ->
        MenuCancion(
            cancion = cancion,
            colecciones = colecciones,
            listaActual = abierta?.takeUnless { it.startsWith(PREFIJO_AUTO) },
            // 0.16.0 #4A: lo que se encole desde el menú viene de la playlist abierta
            acciones = acciones.desdePlaylist(abierta),
            onCerrar = { menuCancion = null }
        )
    }

    if (creandoListaVacia) {
        DialogoNuevaLista(
            onCerrar = { creandoListaVacia = false },
            onCrear = { nombre ->
                if (!colecciones.crearLista(nombre)) {
                    Toast.makeText(context, "Ya existe una lista con ese nombre", Toast.LENGTH_SHORT).show()
                }
                creandoListaVacia = false
            }
        )
    }
}

// ---------- Pestaña Radio ----------

// Tocar una estación la pone y abre su reproductor; mantenerla o tocar ⋮ abre sus opciones
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun PantallaRadio() {
    val context = LocalContext.current
    remember { Radio.iniciar(context) }
    val scroll = rememberScrollState()
    val ahora by Radio.fuente.ahora.collectAsState()
    var genero by rememberSaveable { mutableStateOf<String?>(null) }
    var agregando by rememberSaveable { mutableStateOf(false) }
    var opcionesDe by remember { mutableStateOf<Estacion?>(null) }
    val generos = generosDe(Radio.estaciones)
    // Si se borró la última de ese género, se ven todas
    val elegido = genero?.takeIf { g -> generos.any { it.equals(g, ignoreCase = true) } }
    val visibles = Radio.estaciones.filter { elegido == null || it.genero.trim().equals(elegido, ignoreCase = true) }
    AlReseleccionar { scroll.animateScrollTo(0) }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = EspacioFinal + 72.dp)
        ) {
            Text(
                "Radio", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 4.dp, bottom = 20.dp)
            )
            Text(
                "Tus estaciones", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp, bottom = 10.dp)
            )
            if (Radio.estaciones.isEmpty()) Text(
                "Aún no tienes estaciones. Agrega una con el botón + y su enlace.", style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, end = 4.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                visibles.forEachIndexed { i, e ->
                    val suya = ahora.de(e)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(formaEnGrupo(i, visibles.size))
                            .background(colorTarjeta())
                            .combinedClickable(onLongClick = { opcionesDe = e }) {
                                if (!Radio.fuente.disponible) EstadoUI.avisoMotorNoDisponible = true
                                else {
                                    if (!suya.estado.activa) Radio.fuente.escuchar(e)
                                    EstadoUI.estacionAbierta = e
                                }
                            }
                            .padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp)
                    ) {
                        Box(
                            Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(e.color),
                            contentAlignment = Alignment.Center
                        ) { Text(e.letra, color = Color.White, fontWeight = FontWeight.Bold) }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(e.nombre, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (suya.estado.activa) suya.sonando ?: suya.estado.texto else e.detalle, style = MaterialTheme.typography.bodyMedium,
                                color = if (suya.estado.activa) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton({ opcionesDe = e }) {
                            Icon(painterResource(R.drawable.ic_more_vert), "Opciones de ${e.nombre}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            // Con un solo género no hay nada que elegir
            if (generos.size > 1) {
                Text(
                    "Por género", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 4.dp, top = 24.dp, bottom = 6.dp)
                )
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    generos.forEach { g ->
                        if (g == elegido) androidx.compose.material3.Button({ genero = null }) { Text(g) }
                        else FilledTonalButton({ genero = g }) { Text(g) }
                    }
                }
            }
        }
        androidx.compose.material3.FloatingActionButton(
            onClick = { agregando = true },
            shape = androidx.compose.foundation.shape.CircleShape,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = EspacioFinal + 8.dp)
        ) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = "Agregar estación")
        }
    }
    if (agregando) DialogoEstacion(null) { agregando = false }
    opcionesDe?.let { e -> OpcionesDeEstacion(e, onBorrada = {}) { opcionesDe = null } }
}

// Editar y borrar. Las de muestra, igual que las propias
@Composable
fun OpcionesDeEstacion(estacion: Estacion, onBorrada: () -> Unit, onCerrar: () -> Unit) {
    var editando by remember { mutableStateOf(false) }
    var borrando by remember { mutableStateOf(false) }
    when {
        editando -> DialogoEstacion(estacion, onCerrar)
        borrando -> DialogoPregunta(
            "¿Borrar ${estacion.nombre}?", "Se quita de tus estaciones. Para tenerla otra vez hará falta su enlace.", "Borrar", "Cancelar",
            peligro = true, onRechazar = onCerrar
        ) { Radio.borrar(estacion); onCerrar(); onBorrada() }
        else -> HojaConTitulo(estacion.nombre, estacion.enlace, onCerrar = onCerrar) {
            GrupoTarjetas(listOf(
                TarjetaOpcion("Editar estación", R.drawable.ic_edit, iconoFinal = null) { editando = true },
                TarjetaOpcion("Borrar estación", R.drawable.ic_delete, iconoFinal = null) { borrando = true }
            ))
        }
    }
}

// `estacion` null: una nueva
@Composable
private fun DialogoEstacion(estacion: Estacion?, onCerrar: () -> Unit) {
    var nombre by rememberSaveable { mutableStateOf(estacion?.nombre.orEmpty()) }
    var enlace by rememberSaveable { mutableStateOf(estacion?.enlace.orEmpty()) }
    var genero by rememberSaveable { mutableStateOf(estacion?.genero.orEmpty()) }
    val valido = enlaceDeRadio(enlace)
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { BarrasDeHoja(ajustarBordes = false); Text(if (estacion == null) "Nueva estación" else "Editar estación") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(nombre, { nombre = it }, label = { Text("Nombre") }, singleLine = true)
                OutlinedTextField(
                    enlace, { enlace = it }, label = { Text("Enlace de la emisión") }, singleLine = true, isError = enlace.isNotBlank() && valido == null,
                    supportingText = { Text(if (enlace.isNotBlank() && valido == null) "No parece un enlace" else "El del audio, no el de la página. También sirve un .m3u o .pls") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled = false, keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri)
                )
                OutlinedTextField(genero, { genero = it }, label = { Text("Género (opcional)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (valido != null) Radio.poner(
                        Estacion(estacion?.id ?: java.util.UUID.randomUUID().toString(), nombre.trim(), genero.trim(), estacion?.color ?: colorDeEstacion(nombre), valido)
                    )
                    onCerrar()
                },
                enabled = nombre.isNotBlank() && valido != null
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onCerrar) { Text("Cancelar") } }
    )
}
