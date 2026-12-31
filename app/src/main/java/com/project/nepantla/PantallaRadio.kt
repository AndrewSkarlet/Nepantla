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
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.launch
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
import androidx.compose.foundation.layout.imePadding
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
    PaginaFija({
        Row(Modifier.padding(start = 20.dp, end = 16.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(nombreDePestana(TemasUsuario.elegido, PiezaNavegacion.RADIO), Modifier.weight(1f), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            IconoDeEncabezado(R.drawable.ic_search, "Buscar en todo", onClick = onBuscar)
            if (!enLibros) IconoDeEncabezado(R.drawable.ic_add, "Agregar estación") { agregando = true }
        }
        GrupoConectado(listOf("En vivo", "Audiolibros"), if (enLibros) 1 else 0, { enLibros = it == 1 }, Modifier.padding(horizontal = 16.dp), fondoSinElegir = colorTarjeta())
        // Con el teclado abierto, lo de internet queda detrás: así se puede deslizar hasta ahí
    }, Modifier.imePadding(), scroll = scroll, separacion = 0.dp) {
        Spacer(Modifier.height(8.dp))
        if (enLibros) AudiolibrosEnRadio(libros, acciones) { libroAbierto = it.clave } else EnVivo()
    }
    if (agregando) HojaEstacion(null) { agregando = false }
}

// Tocar una estación la pone y abre su reproductor; mantenerla o tocar ⋮ abre sus opciones
@Composable
private fun EnVivo() {
    val ahora by Radio.fuente.ahora.collectAsState()
    var genero by rememberSaveable { mutableStateOf<String?>(null) }
    var opcionesDe by remember { mutableStateOf<Estacion?>(null) }
    var consulta by rememberSaveable { mutableStateOf("") }
    CampoDeEstaciones(consulta, { consulta = it })
    if (consulta.isNotBlank()) {
        AtrasEnPestana { consulta = "" }
        EstacionesBuscadas(consulta, ahora) { opcionesDe = it }
    } else if (Radio.estaciones.isEmpty()) Text(
        "Aún no tienes estaciones. Búscalas por su nombre, o agrega una con el botón + y su enlace.", style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp)
    ) else {
        val generos = generosDe(Radio.estaciones)
        // Si se borró la última de ese género, se ven todas
        val elegido = genero?.takeIf { g -> generos.any { it.equals(g, ignoreCase = true) } }
        val visibles = enElDial(Radio.estaciones, elegido)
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
        TituloDeEstaciones("Tus estaciones", if (recientes.isEmpty()) 0.dp else 22.dp)
        ListaDeEstaciones(visibles, ahora, { opcionesDe = it })
    }
    opcionesDe?.let { e -> OpcionesDeEstacion(e, onBorrada = {}) { opcionesDe = null } }
}

@Composable
private fun TituloDeEstaciones(texto: String, arriba: Dp) =
    Text(texto, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = arriba, bottom = 10.dp))

@Composable
private fun CampoDeEstaciones(consulta: String, onCambio: (String) -> Unit, foco: androidx.compose.ui.focus.FocusManager = LocalFocusManager.current) = OutlinedTextField(
    consulta, onCambio, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), singleLine = true, shape = CircleShape,
    placeholder = { Text("Buscar estaciones por nombre", maxLines = 1, overflow = TextOverflow.Ellipsis) },
    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null, Modifier.padding(start = 6.dp)) },
    trailingIcon = if (consulta.isEmpty()) null else ({ IconButton({ onCambio("") }) { Icon(painterResource(R.drawable.ic_close), "Borrar lo escrito") } }),
    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled = false, imeAction = androidx.compose.ui.text.input.ImeAction.Search),
    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { foco.clearFocus() })
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListaDeEstaciones(estaciones: List<Estacion>, ahora: RadioAhora, onOpciones: (Estacion) -> Unit) = Column(
    Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)
) {
    estaciones.forEachIndexed { i, e ->
        val suya = ahora.de(e)
        // Las de internet todavía no son de la persona: en lugar de opciones, agregarla
        val guardada = Radio.estaciones.firstOrNull { it.id == e.id || it.enlace == e.enlace }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(formaEnGrupo(i, estaciones.size))
                .background(colorTarjeta())
                .combinedClickable(onLongClick = { guardada?.let(onOpciones) }) { ponerEstacion(guardada ?: e) }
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
            if (guardada != null) IconButton({ onOpciones(guardada) }) {
                Icon(painterResource(R.drawable.ic_more_vert), "Opciones de ${e.nombre}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            } else IconButton({ Radio.poner(e) }) { Icon(painterResource(R.drawable.ic_add), "Agregar ${e.nombre} a tus estaciones", tint = MaterialTheme.colorScheme.primary) }
        }
    }
}

// Primero las suyas, sin salir del teléfono. En internet, solo si toca el botón
@Composable
private fun EstacionesBuscadas(consulta: String, ahora: RadioAhora, onOpciones: (Estacion) -> Unit) {
    val alcance = rememberCoroutineScope()
    val suyas = remember(consulta, Radio.estaciones) { buscarEstaciones(Radio.estaciones, consulta) }
    var buscando by remember(consulta) { mutableStateOf(false) }
    var fallo by remember(consulta) { mutableStateOf(false) }
    var halladas by remember(consulta) { mutableStateOf<List<Estacion>?>(null) }
    var avisando by remember { mutableStateOf(false) }
    val foco = LocalFocusManager.current
    fun buscar() {
        foco.clearFocus() // el teclado taparía lo que se encuentre
        buscando = true
        fallo = false
        alcance.launch { DirectorioRadio.buscar(consulta).let { halladas = it; fallo = it == null; buscando = false } }
    }
    TituloDeEstaciones("Tus estaciones", 4.dp)
    if (suyas.isEmpty()) NotaDeRadio("Ninguna de las tuyas se llama así.") else ListaDeEstaciones(suyas, ahora, onOpciones)
    TituloDeEstaciones("En internet", 22.dp)
    val encontradas = halladas
    when {
        encontradas == null -> {
            NotaDeRadio(if (fallo) "No se pudo buscar. Revisa tu conexión." else "Lo que escribiste se envía a Radio Browser, un directorio abierto de estaciones.")
            BotonGrande(if (buscando) "Buscando…" else if (fallo) "Reintentar" else "Buscar en internet", Modifier.padding(horizontal = 16.dp), habilitado = !buscando) {
                if (Radio.directorioAceptado) buscar() else avisando = true
            }
        }
        encontradas.isEmpty() -> NotaDeRadio("El directorio no tiene ninguna con ese nombre.")
        else -> {
            ListaDeEstaciones(encontradas, ahora, onOpciones)
            NotaDeRadio("De Radio Browser. Las agrega la gente: alguna puede no sonar.", 10.dp)
        }
    }
    if (avisando) DialogoPregunta(
        "¿Buscar en internet?", "Lo que escribas se envía a Radio Browser (radio-browser.info), un directorio abierto de estaciones. También puede ver tu dirección IP. No se envía nada de tu música ni qué estación escoges.",
        "Buscar", "Ahora no", onRechazar = { avisando = false }
    ) { avisando = false; Radio.aceptarDirectorio(); buscar() }
}

@Composable
private fun NotaDeRadio(texto: String, arriba: Dp = 0.dp) = Text(
    texto, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = arriba, bottom = 12.dp)
)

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

// Editar y borrar. Las integradas, igual que las propias
@Composable
fun OpcionesDeEstacion(estacion: Estacion, onBorrada: () -> Unit, onCerrar: () -> Unit) {
    var editando by remember { mutableStateOf(false) }
    var borrando by remember { mutableStateOf(false) }
    when {
        editando -> HojaEstacion(estacion, onCerrar)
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
private fun HojaEstacion(estacion: Estacion?, onCerrar: () -> Unit) {
    var nombre by rememberSaveable { mutableStateOf(estacion?.nombre.orEmpty()) }
    var enlace by rememberSaveable { mutableStateOf(estacion?.enlace.orEmpty()) }
    var genero by rememberSaveable { mutableStateOf(estacion?.genero.orEmpty()) }
    val valido = enlaceDeRadio(enlace)
    HojaConTitulo(if (estacion == null) "Agregar una estación" else "Editar estación", if (estacion == null) "Queda entre las tuyas, en el dial" else null, onCerrar = onCerrar, completa = true) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val ancho = Modifier.fillMaxWidth()
            OutlinedTextField(nombre, { nombre = it }, ancho, label = { Text("Nombre") }, singleLine = true, shape = CircleShape)
            OutlinedTextField(
                enlace, { enlace = it }, ancho, label = { Text("Enlace de la emisión") }, singleLine = true, shape = CircleShape, isError = enlace.isNotBlank() && valido == null,
                supportingText = { Text(if (enlace.isNotBlank() && valido == null) "No parece un enlace" else "El del audio, no el de la página. También sirve un .m3u8, .m3u o .pls") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled = false, keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri)
            )
            OutlinedTextField(genero, { genero = it }, ancho, label = { Text("Género (opcional)") }, singleLine = true, shape = CircleShape)
            BotonGrande("Guardar", Modifier.padding(top = 6.dp), habilitado = nombre.isNotBlank() && valido != null) {
                if (valido != null) Radio.poner(
                    Estacion(estacion?.id ?: java.util.UUID.randomUUID().toString(), nombre.trim(), genero.trim(), estacion?.color ?: colorDeEstacion(nombre), valido, favorita = estacion?.favorita == true, pais = estacion?.pais.orEmpty())
                )
                onCerrar()
            }
        }
    }
}
