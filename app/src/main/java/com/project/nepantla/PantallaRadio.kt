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
import androidx.compose.foundation.horizontalScroll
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

// ---------- Pestaña Radio ----------

// En vivo (el carrusel, RadioEnVivo.kt) y Audiolibros. Los podcasts, después de la RC si Andrew quiere
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PantallaRadio(audiolibros: List<Cancion>, acciones: AccionesReproductor, colecciones: Colecciones, onBuscar: () -> Unit) {
    val context = LocalContext.current
    remember { Radio.iniciar(context) }
    var enLibros by rememberSaveable { mutableStateOf(false) }
    var libroAbierto by rememberSaveable { mutableStateOf<String?>(null) }
    var agregando by rememberSaveable { mutableStateOf(false) }
    var anadiendo by remember { mutableStateOf<List<Cancion>?>(null) }
    val scroll = rememberScrollState()
    val libros = remember(audiolibros) { librosDe(audiolibros, MarcasAudiolibro.carpetas(context)) }
    AlReseleccionar { if (libroAbierto != null) libroAbierto = null else scroll.animateScrollTo(0) }
    libros.firstOrNull { it.clave == libroAbierto }?.let { libro ->
        AtrasEnPestana { libroAbierto = null }
        PantallaAlbum(
            album = nombreDeLibro(libro), pistas = libro.pistas, acciones = acciones, onAtras = { libroAbierto = null }, onAnadirALista = { anadiendo = it }, colecciones = colecciones
        )
        anadiendo?.let { AnadirALista(it, colecciones) { anadiendo = null } }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).statusBarsPadding().padding(top = 24.dp, bottom = EspacioFinal)) {
        Row(Modifier.padding(start = 20.dp, end = 16.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Radio", Modifier.weight(1f), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            IconoDeEncabezado(R.drawable.ic_search, "Buscar en todo", onClick = onBuscar)
            if (!enLibros) IconoDeEncabezado(R.drawable.ic_add, "Agregar estación") { agregando = true }
        }
        GrupoConectado(listOf("En vivo", "Audiolibros"), if (enLibros) 1 else 0, { enLibros = it == 1 }, Modifier.padding(horizontal = 16.dp), fondoSinElegir = colorTarjeta())
        Spacer(Modifier.height(16.dp))
        if (enLibros) AudiolibrosEnRadio(libros, acciones) { libroAbierto = it.clave } else EnVivo()
    }
    if (agregando) DialogoEstacion(null) { agregando = false }
}

// Tocar una estación la pone y abre su reproductor; mantenerla o tocar ⋮ abre sus opciones
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EnVivo() {
    val ahora by Radio.fuente.ahora.collectAsState()
    var genero by rememberSaveable { mutableStateOf<String?>(null) }
    var opcionesDe by remember { mutableStateOf<Estacion?>(null) }
    val generos = generosDe(Radio.estaciones)
    // Si se borró la última de ese género, se ven todas
    val elegido = genero?.takeIf { g -> generos.any { it.equals(g, ignoreCase = true) } }
    val visibles = enElDial(Radio.estaciones, elegido)
    if (Radio.estaciones.isEmpty()) {
        Text(
            "Aún no tienes estaciones. Agrega una con el botón + y su enlace.", style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp)
        )
        return
    }
    // Con un solo género no hay nada que elegir
    if (generos.size > 1) Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        (listOf<String?>(null) + generos).forEach { g ->
            androidx.compose.material3.FilterChip(g == elegido, { genero = g }, { Text(g ?: "Todas") }, shape = RoundedCornerShape(if (g == elegido) 20.dp else 12.dp))
        }
    }
    CarruselDeRadio(visibles, ahora) { opcionesDe = it }
    Spacer(Modifier.height(20.dp))
    val recientes = Radio.recientes.mapNotNull { id -> Radio.estaciones.firstOrNull { it.id == id } }
    EscuchadasHacePoco(recientes, 16.dp)
    Text(
        "Tus estaciones", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 20.dp, top = if (recientes.isEmpty()) 0.dp else 22.dp, bottom = 10.dp)
    )
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        visibles.forEachIndexed { i, e ->
            val suya = ahora.de(e)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(formaEnGrupo(i, visibles.size))
                    .background(colorTarjeta())
                    .combinedClickable(onLongClick = { opcionesDe = e }) {
                        ponerEstacion(e)
                    }
                    .padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp)
            ) {
                LogoDeEstacion(e)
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
    opcionesDe?.let { e -> OpcionesDeEstacion(e, onBorrada = {}) { opcionesDe = null } }
}

// La pone, si no era la que ya sonaba, y abre su reproductor
fun ponerEstacion(e: Estacion) {
    if (!Radio.fuente.disponible) { EstadoUI.avisoMotorNoDisponible = true; return }
    if (!Radio.fuente.ahora.value.de(e).estado.activa) Radio.fuente.escuchar(e)
    EstadoUI.estacionAbierta = e
}

@Composable
internal fun LogoDeEstacion(e: Estacion) = Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(e.color), contentAlignment = Alignment.Center) {
    Text(e.letra, color = Color.White, fontWeight = FontWeight.Bold)
}

// En los resultados de la búsqueda
@Composable
internal fun FilaEstacionEncontrada(e: Estacion, posicion: Int, total: Int) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(formaEnGrupo(posicion, total)).background(MaterialTheme.colorScheme.surfaceContainer)
        .clickable { ponerEstacion(e) }.padding(horizontal = 16.dp, vertical = 12.dp)
) {
    LogoDeEstacion(e)
    Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f)) {
        Text(e.nombre, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(e.detalle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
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
                        Estacion(estacion?.id ?: java.util.UUID.randomUUID().toString(), nombre.trim(), genero.trim(), estacion?.color ?: colorDeEstacion(nombre), valido, favorita = estacion?.favorita == true)
                    )
                    onCerrar()
                },
                enabled = nombre.isNotBlank() && valido != null
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onCerrar) { Text("Cancelar") } }
    )
}
