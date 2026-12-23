package com.project.nepantla

import com.project.nepantla.artistas.Artista
import com.project.nepantla.artistas.BibliotecaArtistas
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.HorizontalDivider
import android.widget.Toast
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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

// ---------- Filas (vista de lista) ----------

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FilaGrupo(
    titulo: String,
    detalle: String,
    idPortada: Long,
    forma: androidx.compose.ui.graphics.Shape?,
    onLongClick: (() -> Unit)? = null,
    seleccionado: Boolean = false,
    divisor: Boolean = false, // Línea divisoria debajo (resultados de búsqueda)
    onClick: () -> Unit
) {
    val fondo by animateColorAsState(
        if (seleccionado) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        label = "fondoGrupo"
    )
    ListItem(
        headlineContent = { Text(titulo, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(detalle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingContent = {
            Box {
                Caratula(titulo, tamano = 50.dp, esquinas = 12.dp, forma = forma, id = idPortada, resolucionMax = 144)
                MarcaSeleccion(seleccionado, Modifier.align(Alignment.Center))
            }
        },
        // Fondo transparente: la lista usa el mismo fondo que el encabezado
        colors = ListItemDefaults.colors(containerColor = fondo),
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
    )
    if (divisor) {
        // Empieza donde empieza el texto (16 + 50 de la imagen + 16)
        HorizontalDivider(
            modifier = Modifier.padding(start = 82.dp, end = 16.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
        )
    }
}

// Palomita sobre la portada de un elemento seleccionado
@Composable
internal fun MarcaSeleccion(visible: Boolean, modifier: Modifier = Modifier) {
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter = scaleIn(spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium)) + fadeIn(),
        exit = scaleOut() + fadeOut(),
        modifier = modifier
    ) {
        Box(
            Modifier
                .size(30.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = "Seleccionado",
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun ListaCanciones(
    canciones: List<Cancion>,
    acciones: AccionesReproductor,
    colecciones: Colecciones,
    onMantener: (Cancion) -> Unit,
    estadoLista: LazyListState = rememberLazyListState(),
    seleccion: SeleccionBiblioteca? = null,
    conIndice: Boolean = true // false: sin hueco a la derecha para el índice A–Z
) {
    LazyColumn(
        state = estadoLista,
        contentPadding = rellenoDeLista(fin = 0.dp, abajo = EspacioFinal),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        itemsIndexed(canciones, key = { _, c -> "song_${c.id}" }, contentType = { _, _ -> "cancion" }) { i, c ->
            val clave = claveCancion(c)
            val modo = seleccion?.activa == true
            FilaCancionAgrupada(
                c,
                posicion = i,
                total = canciones.size,
                favorito = colecciones.esFavorito(c.id),
                seleccionado = modo && seleccion?.contiene(clave) == true,
                onClick = {
                    if (modo) seleccion?.alternar(clave) else acciones.reproducir(canciones, i)
                },
                onMantener = {
                    when {
                        seleccion == null -> onMantener(c)
                        modo -> seleccion.alternar(clave)
                        else -> seleccion.empezar(clave)
                    }
                }
            )
        }
    }
}

@Composable
fun ListaAlbumes(
    albumes: List<GrupoAlbum>,
    acciones: AccionesReproductor,
    onAbrir: (String) -> Unit = { clave -> albumes.firstOrNull { it.clave == clave }?.let { acciones.reproducir(it.pistas, 0) } },
    estadoLista: LazyListState = rememberLazyListState(),
    seleccion: SeleccionBiblioteca? = null,
    marcas: Map<String, MarcasAlbum> = emptyMap()
) {
    // Mismo estilo que la lista de canciones: tarjetas pegadas, con esquinas grandes arriba y abajo
    LazyColumn(
        state = estadoLista,
        contentPadding = rellenoDeLista(fin = 0.dp, abajo = EspacioFinal),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        itemsIndexed(albumes, key = { _, g -> "album_${g.clave}" }, contentType = { _, _ -> "album" }) { i, grupo ->
            val clave = claveAlbum(grupo.clave)
            val modo = seleccion?.activa == true
            FilaAlbumAgrupada(
                grupo, posicion = i, total = albumes.size,
                seleccionado = modo && seleccion?.contiene(clave) == true,
                onClick = { if (modo) seleccion?.alternar(clave) else onAbrir(grupo.clave) },
                onMantener = seleccion?.let { sel -> { if (sel.activa) sel.alternar(clave) else sel.empezar(clave) } },
                marcas = marcas[grupo.clave]
            )
        }
    }
}

// Una fila de álbum con el mismo diseño que FilaCancionAgrupada (tarjetas pegadas, esquinas por posición,
// portada de 52 dp). Si suena una de sus pistas, se resalta con las barras que bailan.
@Composable
fun FilaAlbumAgrupada(
    grupo: GrupoAlbum,
    posicion: Int,
    total: Int,
    onClick: () -> Unit,
    onMantener: (() -> Unit)?,
    seleccionado: Boolean = false,
    // «Álbum», «EP», «Single»: antes del artista
    tipo: String? = null,
    marcas: MarcasAlbum? = null
) {
    val estado = LocalEstadoReproductor.current
    val sonando by remember(grupo.clave, estado) { derivedStateOf { grupo.pistas.any { it.id == estado?.idActual } } }
    val reproduciendo by remember(grupo.clave, estado) { derivedStateOf { sonando && estado?.reproduciendo == true } }
    val colores = MaterialTheme.colorScheme
    val grande = 26.dp
    val chica = 6.dp
    val forma = RoundedCornerShape(
        topStart = if (posicion == 0) grande else chica, topEnd = if (posicion == 0) grande else chica,
        bottomStart = if (posicion == total - 1) grande else chica, bottomEnd = if (posicion == total - 1) grande else chica
    )
    val fondo by animateColorAsState(
        when {
            seleccionado -> colores.secondaryContainer
            sonando -> colores.primaryContainer
            else -> colores.surfaceContainer
        },
        label = "fondoFilaAlbum"
    )
    val textoPrincipal = if (sonando) colores.onPrimaryContainer else colores.onSurface
    val textoSecundario = if (sonando) colores.onPrimaryContainer.copy(alpha = 0.8f) else colores.onSurfaceVariant
    val primera = grupo.pistas.first()

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .presionable(onClick = onClick, escalaPresion = 0.97f, forma = forma, onLongClick = onMantener)
            .background(fondo)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Box {
            Caratula(grupo.nombre, tamano = 52.dp, esquinas = 12.dp, id = primera.id, resolucionMax = 144)
            MarcaSeleccion(seleccionado, Modifier.align(Alignment.Center))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                grupo.nombre, color = textoPrincipal, style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                listOfNotNull(tipo, primera.artista, textoPistas(grupo.pistas.size)).joinToString(" · "), color = textoSecundario,
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            marcas?.let { FilaMarcasAlbum(it, textoSecundario, Modifier.padding(top = 2.dp)) }
            EtiquetaOrigen(grupo.pistas)
        }
        AnimatedVisibility(visible = sonando) {
            BarrasEcualizador(
                animando = reproduciendo, color = colores.onPrimaryContainer,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp).size(width = 18.dp, height = 18.dp)
            )
        }
        Icon(
            painterResource(R.drawable.ic_chevron_right), contentDescription = null,
            tint = textoSecundario, modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
fun ListaArtistas(
    artistas: List<Artista>,
    estadoLista: LazyListState = rememberLazyListState(),
    onAbrir: (String) -> Unit // identidad del artista
) {
    // Agrupados por letra: el encabezado va dentro del primer elemento de cada grupo,
    // así la posición de cada artista en la lista coincide con el índice A–Z
    val letras = remember(artistas) { artistas.map { letraIndice(it.nombre) } }
    LazyColumn(
        state = estadoLista,
        contentPadding = rellenoDeLista(fin = 0.dp, abajo = EspacioFinal),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        itemsIndexed(artistas, key = { _, a -> "artist_${a.id}" }, contentType = { _, _ -> "artista" }) { i, artista ->
            val letra = letras[i]
            val imagen = rememberImagenArtista(artista)
            val primero = i == 0 || letras[i - 1] != letra
            val ultimo = i == artistas.lastIndex || letras[i + 1] != letra
            Column {
                if (primero) LetraGrupo(letra)
                FilaTarjeta(
                    titulo = artista.nombre,
                    detalle = detalleArtista(artista),
                    id = imagen.idCancion,
                    forma = FormaArtista,
                    primera = primero,
                    ultima = ultimo,
                    imagen = imagen.bitmap,
                    onClick = { onAbrir(artista.id) }
                )
            }
        }
    }
}

// ---------- Tarjetas pegadas (artistas y resultados de búsqueda) ----------

fun textoPistas(n: Int) = "$n ${if (n == 1) "pista" else "pistas"}"

// Letra que encabeza un grupo de tarjetas
@Composable
fun LetraGrupo(letra: Char) {
    Text(
        letra.toString(),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, top = 18.dp, bottom = 8.dp)
    )
}

// Tarjeta de un grupo pegado: la primera con esquinas grandes arriba y la última abajo
// (mismo lenguaje que las filas de canciones). Imagen, nombre, detalle y flecha.
@Composable
fun FilaTarjeta(
    titulo: String,
    detalle: String,
    id: Long?,
    forma: androidx.compose.ui.graphics.Shape?,
    primera: Boolean,
    ultima: Boolean,
    // Imagen propia (p. ej. la que el usuario puso a una lista): va en lugar de la portada de `id`
    imagen: androidx.compose.ui.graphics.ImageBitmap? = null,
    onClick: () -> Unit
) {
    val grande = 28.dp
    val chica = 6.dp
    val formaTarjeta = RoundedCornerShape(
        topStart = if (primera) grande else chica, topEnd = if (primera) grande else chica,
        bottomStart = if (ultima) grande else chica, bottomEnd = if (ultima) grande else chica
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .clip(formaTarjeta)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        if (imagen != null) {
            androidx.compose.foundation.Image(
                imagen, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.size(60.dp).clip(forma ?: RoundedCornerShape(14.dp))
            )
        } else {
            Caratula(titulo, tamano = 60.dp, esquinas = 14.dp, forma = forma, id = id, resolucionMax = 192)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                titulo,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                detalle,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ---------- Filas agrupadas (vista de lista de canciones) ----------

// Tarjetas pegadas entre sí: la primera con esquinas grandes arriba, la última abajo.
// La canción que suena se separa del grupo y se transforma en píldora con colores
// destacados, portada circular y barras que bailan.
@Composable
fun FilaCancionAgrupada(
    cancion: Cancion,
    posicion: Int,
    total: Int,
    favorito: Boolean,
    onClick: () -> Unit,
    onMantener: () -> Unit,
    seleccionado: Boolean = false,
    // Número de la canción en la lista (p. ej. 1–5 en la página del artista)
    numero: Int? = null,
    // Color de la tarjeta, cuando el de siempre se confunde con el fondo de la pantalla
    colorFondo: Color? = null
) {
    // derivedStateOf: cuando cambia la canción, solo se recomponen la fila que deja
    // de sonar y la que empieza (no toda la lista). El progreso nunca llega aquí.
    val estado = LocalEstadoReproductor.current
    val sonando by remember(cancion.id, estado) { derivedStateOf { estado?.idActual == cancion.id } }
    val reproduciendo by remember(cancion.id, estado) {
        derivedStateOf { estado?.idActual == cancion.id && estado.reproduciendo }
    }
    val colores = MaterialTheme.colorScheme

    val resorte = spring<Dp>(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow)
    val grande = 26.dp
    val chica = 6.dp
    val arriba by animateDpAsState(
        if (sonando) 44.dp else if (posicion == 0) grande else chica, resorte, label = "arriba"
    )
    val abajo by animateDpAsState(
        if (sonando) 44.dp else if (posicion == total - 1) grande else chica, resorte, label = "abajo"
    )
    val separacion by animateDpAsState(if (sonando) 10.dp else 0.dp, resorte, label = "separacion")
    // La píldora se encoge hacia adentro para que respire y destaque del grupo
    val margenLateral by animateDpAsState(if (sonando) 26.dp else 12.dp, resorte, label = "margenLateral")
    val rellenoVertical by animateDpAsState(if (sonando) 8.dp else 12.dp, resorte, label = "rellenoVertical")
    val tamanoPortada by animateDpAsState(if (sonando) 44.dp else 52.dp, resorte, label = "tamanoPortada")
    val esquinaPortada by animateDpAsState(if (sonando) 22.dp else 12.dp, resorte, label = "portada")
    val fondo by animateColorAsState(
        when {
            seleccionado -> colores.secondaryContainer
            sonando -> colores.primaryContainer
            else -> colorFondo ?: colores.surfaceContainer
        },
        label = "fondoFila"
    )
    val textoPrincipal by animateColorAsState(
        if (sonando) colores.onPrimaryContainer else colores.onSurface, label = "textoFila"
    )
    val textoSecundario by animateColorAsState(
        if (sonando) colores.onPrimaryContainer.copy(alpha = 0.8f) else colores.onSurfaceVariant,
        label = "texto2Fila"
    )
    val forma = RoundedCornerShape(topStart = arriba, topEnd = arriba, bottomStart = abajo, bottomEnd = abajo)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            // coerceAtLeast: el resorte rebota y puede pasar por valores negativos un instante
            .padding(horizontal = margenLateral.coerceAtLeast(0.dp), vertical = separacion.coerceAtLeast(0.dp))
            .presionable(
                onClick = onClick,
                escalaPresion = 0.97f,
                forma = forma,
                onLongClick = onMantener
            )
            .background(fondo)
            .padding(horizontal = 14.dp, vertical = rellenoVertical.coerceAtLeast(0.dp))
    ) {
        numero?.let {
            Text(
                "$it", color = textoSecundario, style = MaterialTheme.typography.titleMedium,
                maxLines = 1, modifier = Modifier.widthIn(min = 22.dp)
            )
            Spacer(Modifier.width(10.dp))
        }
        Box {
            Caratula(cancion.titulo, tamano = tamanoPortada, esquinas = esquinaPortada, id = cancion.id, resolucionMax = 144)
            MarcaSeleccion(seleccionado, Modifier.align(Alignment.Center))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            // En la píldora (más pequeña) la letra también se hace más compacta
            TituloConExplicito(
                cancion = cancion,
                titulo = cancion.titulo,
                color = textoPrincipal,
                style = if (sonando) MaterialTheme.typography.labelLarge
                else MaterialTheme.typography.bodyLarge,
                fontWeight = if (sonando) FontWeight.Bold else FontWeight.Medium,
                colorEtiqueta = textoSecundario
            )
            Text(
                cancion.artista,
                color = textoSecundario,
                style = if (sonando) MaterialTheme.typography.labelSmall
                else MaterialTheme.typography.bodyMedium,
                maxLines = if (sonando) 1 else 2,
                overflow = TextOverflow.Ellipsis
            )
            EtiquetaOrigen(listOf(cancion))
        }
        AnimatedVisibility(visible = sonando) {
            BarrasEcualizador(
                animando = reproduciendo,
                color = colores.onPrimaryContainer,
                modifier = Modifier
                    .padding(start = 8.dp, end = 12.dp)
                    .size(width = 18.dp, height = 18.dp)
            )
        }
        if (favorito && !sonando) {
            Icon(
                painterResource(R.drawable.ic_favorite),
                contentDescription = "Favorita",
                tint = colores.primary,
                modifier = Modifier
                    .padding(end = 10.dp)
                    .size(16.dp)
            )
        }
        Icon(
            painterResource(R.drawable.ic_play),
            contentDescription = null,
            tint = textoSecundario,
            modifier = Modifier.size(24.dp)
        )
    }
}

// ---------- Cuadrículas ----------

// Al tocar un elemento: todo se encoge con resorte, las esquinas de la portada se
// redondean más y la onda (ripple) se dibuja SOLO dentro de la portada.
@Composable
internal fun esquinasAlPresionar(interaccion: MutableInteractionSource, normal: Dp, presionado: Dp): Dp {
    val presion by interaccion.collectIsPressedAsState()
    val valor by animateDpAsState(
        targetValue = if (presion) presionado else normal,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium),
        label = "esquinasPortada"
    )
    return valor
}

// Álbumes en 2 columnas: portada cuadrada, nombre y artista abajo
@Composable
fun CuadriculaAlbumes(
    albumes: List<GrupoAlbum>,
    acciones: AccionesReproductor,
    onAbrir: (String) -> Unit = { clave -> albumes.firstOrNull { it.clave == clave }?.let { acciones.reproducir(it.pistas, 0) } },
    estadoGrid: LazyGridState = rememberLazyGridState(),
    seleccion: SeleccionBiblioteca? = null,
    conIndice: Boolean = true, // (el índice A–Z flota encima; el contenido siempre queda centrado)
    columnas: Int = 2,
    marcas: Map<String, MarcasAlbum> = emptyMap()
) {
    // Al cambiar de columnas: la cuadrícula se desvanece, se reacomoda sin verse y aparece
    var mostradas by remember { mutableIntStateOf(columnas) }
    val alfa = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(columnas) {
        if (columnas != mostradas) {
            alfa.animateTo(0f, androidx.compose.animation.core.tween(260))
            mostradas = columnas
        }
        alfa.animateTo(1f, androidx.compose.animation.core.tween(420))
    }
    // key: las celdas se crean de nuevo, así ninguna se desliza mientras aparece
    androidx.compose.runtime.key(mostradas) {
    LazyVerticalGrid(
        state = estadoGrid,
        columns = GridCells.Fixed(mostradas),
        contentPadding = rellenoDeLista(inicio = 16.dp, fin = 16.dp, abajo = EspacioFinal),
        horizontalArrangement = Arrangement.spacedBy(espacioEntre(mostradas)),
        verticalArrangement = Arrangement.spacedBy(espacioEntre(mostradas) + 4.dp),
        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = alfa.value }
    ) {
        items(albumes, key = { "album_${it.clave}" }, contentType = { "album" }) { grupo ->
            val (album, pistas) = grupo
            val interaccion = remember { MutableInteractionSource() }
            val clave = claveAlbum(grupo.clave)
            val modo = seleccion?.activa == true
            val elegido = modo && seleccion?.contiene(clave) == true
            val esquinas = esquinasAlPresionar(interaccion, normal = if (elegido) 30.dp else 18.dp, presionado = 36.dp)
            val escala by animateFloatAsState(if (elegido) 0.9f else 1f, label = "escalaAlbumElegido")
            Column(
                Modifier.animateItem().tocable(
                    interaccion,
                    onClick = { if (modo) seleccion?.alternar(clave) else onAbrir(grupo.clave) },
                    onLongClick = seleccion?.let { sel -> { if (sel.activa) sel.alternar(clave) else sel.empezar(clave) } }
                )
            ) {
                Box(
                    Modifier
                        .aspectRatio(1f)
                        .graphicsLayer { scaleX = escala; scaleY = escala }
                        .ondaEn(interaccion, RoundedCornerShape(esquinas))
                ) {
                    Caratula(album, tamano = 160.dp, esquinas = esquinas, rellenar = true, id = pistas.first().id, resolucionMax = 256)
                    marcas[grupo.clave]?.let { EtiquetasDeAlbum(it, compactas = mostradas >= 3) }
                    MarcaSeleccion(elegido, Modifier.align(Alignment.TopEnd).padding(8.dp))

                    // Círculo con barras si este álbum es el que está sonando
                    val estado = LocalEstadoReproductor.current
                    val idActual = estado?.idActual
                    val esteSuena = remember(idActual, pistas) { pistas.any { it.id == idActual } }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = esteSuena,
                        enter = scaleIn(spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                        exit = scaleOut() + fadeOut(),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            shadowElevation = 4.dp,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                BarrasEcualizador(
                                    animando = estado?.reproduciendo == true,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(album, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, style = estiloTitulo(mostradas))
                Text(
                    pistas.first().artista,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = estiloDetalle(mostradas),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                EtiquetaOrigen(pistas)
            }
        }
    }
    }
}

// Canciones en 3 columnas, como mosaicos
@Composable
fun CuadriculaCanciones(
    canciones: List<Cancion>,
    acciones: AccionesReproductor,
    onMantener: (Cancion) -> Unit,
    estadoGrid: LazyGridState = rememberLazyGridState(),
    seleccion: SeleccionBiblioteca? = null,
    columnas: Int = 3
) {
    LazyVerticalGrid(
        state = estadoGrid,
        columns = GridCells.Fixed(columnas),
        contentPadding = rellenoDeLista(inicio = 16.dp, fin = 16.dp, abajo = EspacioFinal),
        horizontalArrangement = Arrangement.spacedBy(espacioEntre(columnas)),
        verticalArrangement = Arrangement.spacedBy(espacioEntre(columnas) + 2.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        itemsIndexed(canciones, key = { _, c -> "song_${c.id}" }, contentType = { _, _ -> "cancion" }) { i, c ->
            val interaccion = remember { MutableInteractionSource() }
            val clave = claveCancion(c)
            val modo = seleccion?.activa == true
            val elegido = modo && seleccion?.contiene(clave) == true
            val esquinas = esquinasAlPresionar(interaccion, normal = if (elegido) 28.dp else 16.dp, presionado = 30.dp)
            val escala by animateFloatAsState(if (elegido) 0.88f else 1f, label = "escalaCancionElegida")
            Column(
                Modifier.animateItem().tocable(
                    interaccion,
                    onClick = { if (modo) seleccion?.alternar(clave) else acciones.reproducir(canciones, i) },
                    onLongClick = {
                        when {
                            seleccion == null -> onMantener(c)
                            modo -> seleccion.alternar(clave)
                            else -> seleccion.empezar(clave)
                        }
                    }
                )
            ) {
                Box(
                    Modifier
                        .aspectRatio(1f)
                        .graphicsLayer { scaleX = escala; scaleY = escala }
                        .ondaEn(interaccion, RoundedCornerShape(esquinas))
                ) {
                    Caratula(c.titulo, tamano = 120.dp, esquinas = esquinas, rellenar = true, id = c.id, resolucionMax = 256)
                    MarcaSeleccion(elegido, Modifier.align(Alignment.TopEnd).padding(6.dp))
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    c.titulo,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = estiloDetalle(columnas),
                    fontWeight = FontWeight.SemiBold
                )
                EtiquetaOrigen(listOf(c))
            }
        }
    }
}

// Artistas en 3 columnas, cada uno con su forma Expressive
@Composable
fun CuadriculaArtistas(
    artistas: List<Artista>,
    estadoGrid: LazyGridState = rememberLazyGridState(),
    columnas: Int = 3,
    onAbrir: (String) -> Unit // identidad del artista
) {
    LazyVerticalGrid(
        state = estadoGrid,
        columns = GridCells.Fixed(columnas),
        contentPadding = rellenoDeLista(inicio = 16.dp, fin = 16.dp, abajo = EspacioFinal),
        horizontalArrangement = Arrangement.spacedBy(espacioEntre(columnas)),
        verticalArrangement = Arrangement.spacedBy(espacioEntre(columnas) + 4.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(artistas, key = { "artist_${it.id}" }, contentType = { "artista" }) { artista ->
            // Todas con la misma forma (galleta de 9 lados), como en la búsqueda y la ficha
            val forma = FormaArtista
            val interaccion = remember { MutableInteractionSource() }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.animateItem().tocable(
                    interaccion,
                    onClick = { onAbrir(artista.id) },
                    escalaPresion = 0.9f
                )
            ) {
                Box(
                    Modifier
                        .aspectRatio(1f)
                        .ondaEn(interaccion, forma)
                ) {
                    ImagenDeArtista(artista, tamano = 120.dp, forma = forma, rellenar = true, resolucionMax = 256)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    artista.nombre,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = estiloTitulo(columnas),
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center
                )
                // Marca discreta (informativa): identidad que no está verificada
                if (!artista.verificado) {
                    Text(
                        TEXTO_SIN_VERIFICAR,
                        style = estiloDetalle(columnas),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

// ---------- Tamaños según las columnas de la cuadrícula (2 a 5, con zoom de dos dedos) ----------

internal const val COLUMNAS_MIN = 2
internal const val COLUMNAS_MAX = 5
// Los álbumes llevan texto de dos líneas: con 5 quedaba demasiado apretado
internal const val COLUMNAS_MAX_ALBUMES = 4

internal fun espacioEntre(columnas: Int) = when {
    columnas <= 2 -> 14.dp
    columnas == 3 -> 12.dp
    else -> 8.dp
}

@Composable
internal fun estiloTitulo(columnas: Int) = when {
    columnas <= 3 -> MaterialTheme.typography.bodyLarge
    columnas == 4 -> MaterialTheme.typography.bodyMedium
    else -> MaterialTheme.typography.bodySmall
}

@Composable
internal fun estiloDetalle(columnas: Int) = when {
    columnas <= 3 -> MaterialTheme.typography.bodySmall
    else -> MaterialTheme.typography.labelSmall
}
