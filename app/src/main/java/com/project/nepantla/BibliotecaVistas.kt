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
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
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
import androidx.compose.ui.draw.drawBehind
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

// Cómo dibuja las filas el tema puesto. Sin tema: tarjetas pegadas
internal class EstiloDeFilas(val lisas: Boolean, val conLinea: Boolean, val portada: Dp, val esquinas: Dp, val conBoton: Boolean) {
    val alto = if (lisas) 7.dp else 12.dp
    val lados = if (lisas) 4.dp else 14.dp

    // La línea empieza donde el texto, y no va en la última
    fun linea(color: Color, ultima: Boolean): Modifier = if (!conLinea || ultima) Modifier else Modifier.drawBehind {
        drawLine(color, Offset((lados + portada + 14.dp).toPx(), size.height), Offset(size.width, size.height), 1.dp.toPx())
    }
}

internal fun estiloDeFilas(): EstiloDeFilas {
    val b = TemasUsuario.elegido?.biblioteca ?: BibliotecaTema()
    val filas = b.filas ?: FilasAlbumTema.TARJETAS
    return EstiloDeFilas(filas != FilasAlbumTema.TARJETAS, filas == FilasAlbumTema.LINEAS, (b.portada ?: 52).dp, (b.esquinasPortada ?: 12).dp, b.boton != false)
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
    conIndice: Boolean = true, // false: sin hueco a la derecha para el índice A–Z
    onMenu: ((Cancion) -> Unit)? = null,
    // Va antes de la primera y se desplaza con ellas
    cabecera: (@Composable () -> Unit)? = null
) {
    LazyColumn(
        state = estadoLista,
        contentPadding = rellenoDeLista(fin = 0.dp, abajo = EspacioFinal),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        if (cabecera != null) item(key = "cabecera", contentType = "cabecera") { Box(Modifier.padding(horizontal = 16.dp)) { cabecera() } }
        itemsIndexed(canciones, key = { _, c -> "song_${c.id}" }, contentType = { _, _ -> "cancion" }) { i, c ->
            val clave = claveCancion(c)
            val modo = seleccion?.activa == true
            FilaCancionAgrupada(
                c,
                posicion = i,
                total = canciones.size,
                favorito = colecciones.esFavorito(c.id),
                estrellas = colecciones.estrellasEnFila(c.id),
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
                },
                onAlternar = acciones.alternar,
                onMenu = onMenu?.takeUnless { modo }?.let { abrir -> { abrir(c) } },
                eligiendo = modo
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
    val estilo = estiloDeFilas()
    val forma = if (estilo.lisas) RoundedCornerShape(esquina(12)) else formaDeFila(sonando, posicion, total)
    val textoPrincipal = if (sonando) colores.primary else colores.onSurface
    val textoSecundario = colores.onSurfaceVariant
    val primera = grupo.pistas.first()

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .presionable(onClick = onClick, escalaPresion = 0.97f, forma = forma, onLongClick = onMantener)
            .background(if (!estilo.lisas) fondoDeFila(sonando, seleccionado, colores.surfaceContainer) else if (seleccionado) colores.secondaryContainer else Color.Transparent)
            .then(estilo.linea(colores.outlineVariant.copy(alpha = 0.55f), posicion == total - 1))
            .padding(horizontal = estilo.lados, vertical = estilo.alto)
    ) {
        Box {
            Caratula(grupo.nombre, tamano = estilo.portada, esquinas = estilo.esquinas, id = primera.id, resolucionMax = 144)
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
                animando = reproduciendo, color = colores.primary,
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

fun textoCanciones(n: Int) = "$n ${if (n == 1) "canción" else "canciones"}"

fun textoAlbumes(n: Int) = "$n ${if (n == 1) "álbum" else "álbumes"}"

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
    val estilo = estiloDeFilas()
    val formaTarjeta = RoundedCornerShape(
        topStart = if (primera) grande else chica, topEnd = if (primera) grande else chica,
        bottomStart = if (ultima) grande else chica, bottomEnd = if (ultima) grande else chica
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(if (estilo.lisas) RoundedCornerShape(esquina(12)) else formaTarjeta)
            .background(if (estilo.lisas) Color.Transparent else MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .then(estilo.linea(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), ultima))
            .padding(horizontal = estilo.lados, vertical = estilo.alto)
    ) {
        if (imagen != null) {
            androidx.compose.foundation.Image(
                imagen, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.size(estilo.portada).clip(forma ?: RoundedCornerShape(estilo.esquinas))
            )
        } else {
            Caratula(titulo, tamano = estilo.portada, esquinas = estilo.esquinas, forma = forma, id = id, resolucionMax = 144)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                titulo,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                detalle,
                style = MaterialTheme.typography.bodyMedium,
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

// Tarjetas pegadas entre sí: la primera con esquinas grandes arriba, la última abajo. La que suena cambia igual que en un álbum
// (FilaQueSuena.kt)
@Composable
fun FilaCancionAgrupada(
    cancion: Cancion,
    posicion: Int,
    total: Int,
    favorito: Boolean,
    // Con estrellas, cuántas lleva (0: ninguna); null: se puntúa de otra forma, y va el corazón
    estrellas: Int? = null,
    onClick: () -> Unit,
    onMantener: () -> Unit,
    // Pausar o reanudar, desde las barritas de la que suena
    onAlternar: () -> Unit,
    seleccionado: Boolean = false,
    // Número de la canción en la lista (p. ej. 1–5 en la página del artista)
    numero: Int? = null,
    // Color de la tarjeta, cuando el de siempre se confunde con el fondo de la pantalla
    colorFondo: Color? = null,
    // Con menú, los tres puntos van donde estaba el botón de reproducir (tocar la fila ya la pone)
    onMenu: (() -> Unit)? = null,
    // Se están eligiendo varias: a la derecha, un círculo por marcar
    eligiendo: Boolean = false
) {
    // derivedStateOf: cuando cambia la canción, solo se recomponen la fila que deja
    // de sonar y la que empieza (no toda la lista). El progreso nunca llega aquí.
    val estado = LocalEstadoReproductor.current
    val suena by remember(cancion.id, estado) { derivedStateOf { estado?.idActual == cancion.id } }
    val reproduciendo by remember(cancion.id, estado) { derivedStateOf { suena && estado?.reproduciendo == true } }
    val colores = MaterialTheme.colorScheme
    val estilo = estiloDeFilas()
    val forma = if (estilo.lisas) RoundedCornerShape(esquina(12)) else formaDeFila(suena, posicion, total)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .presionable(
                onClick = onClick,
                escalaPresion = 0.97f,
                forma = forma,
                onLongClick = onMantener
            )
            .background(if (!estilo.lisas) fondoDeFila(suena, seleccionado, colorFondo ?: colores.surfaceContainer) else if (seleccionado) colores.secondaryContainer else Color.Transparent)
            .then(estilo.linea(colores.outlineVariant.copy(alpha = 0.55f), posicion == total - 1))
            .padding(horizontal = estilo.lados, vertical = estilo.alto)
    ) {
        numero?.let {
            Text(
                "$it", color = if (suena) colores.primary else colores.onSurfaceVariant, style = MaterialTheme.typography.titleMedium,
                maxLines = 1, modifier = Modifier.widthIn(min = 22.dp)
            )
            Spacer(Modifier.width(10.dp))
        }
        Box {
            Caratula(cancion.titulo, tamano = estilo.portada, esquinas = estilo.esquinas, id = cancion.id, resolucionMax = 144)
            if (!eligiendo) MarcaSeleccion(seleccionado, Modifier.align(Alignment.Center))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            TituloConExplicito(
                cancion = cancion,
                titulo = cancion.titulo,
                color = if (suena) colores.primary else colores.onSurface,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                colorEtiqueta = if (suena) colores.primary else colores.onSurfaceVariant
            )
            Text(
                cancion.artista,
                color = colores.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            EtiquetaOrigen(listOf(cancion))
        }
        if (estrellas != null) { if (estrellas > 0) EstrellasEnFila(estrellas, Modifier.padding(start = 8.dp)) }
        else if (favorito) {
            Icon(
                painterResource(R.drawable.ic_favorite),
                contentDescription = "Favorita",
                tint = colores.primary,
                modifier = Modifier
                    .padding(start = 8.dp)
                    .size(16.dp)
            )
        }
        Spacer(Modifier.width(8.dp))
        when {
            eligiendo -> CirculoDeEleccion(seleccionado)
            // Tocar la fila ya la pone: sin botón quedan solo las barritas de la que suena
            onMenu == null -> if (suena || estilo.conBoton) BotonDePista(suena, reproduciendo, onReproducir = onClick, onAlternar = onAlternar)
            else -> {
                // Las barritas de la que suena se quedan: tocarlas pausa o reanuda
                if (suena) BotonDePista(true, reproduciendo, onReproducir = onClick, onAlternar = onAlternar)
                IconButton(onClick = onMenu, modifier = Modifier.offset(x = 8.dp)) { Icon(painterResource(R.drawable.ic_more_vert), "Más opciones de ${cancion.titulo}", tint = colores.onSurfaceVariant) }
            }
        }
    }
}

// Lleno con palomita, o solo la orilla
@Composable
internal fun CirculoDeEleccion(elegida: Boolean) {
    val c = MaterialTheme.colorScheme
    Box(
        Modifier.padding(horizontal = 8.dp).size(28.dp).then(if (elegida) Modifier.background(c.primary, CircleShape) else Modifier.border(2.dp, c.outline, CircleShape)),
        contentAlignment = Alignment.Center
    ) { if (elegida) Icon(painterResource(R.drawable.ic_check), "Elegida", Modifier.size(18.dp), tint = c.onPrimary) }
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
    columnas: Int = 3,
    cabecera: (@Composable () -> Unit)? = null
) {
    LazyVerticalGrid(
        state = estadoGrid,
        columns = GridCells.Fixed(columnas),
        contentPadding = rellenoDeLista(inicio = 16.dp, fin = 16.dp, abajo = EspacioFinal),
        horizontalArrangement = Arrangement.spacedBy(espacioEntre(columnas)),
        verticalArrangement = Arrangement.spacedBy(espacioEntre(columnas) + 2.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        if (cabecera != null) item(key = "cabecera", span = { GridItemSpan(maxLineSpan) }, contentType = "cabecera") { cabecera() }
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
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = estiloTitulo(columnas),
                    fontWeight = FontWeight.Medium,
                )
                // «Sin verificar» se dice en su página: aquí casi todos lo llevaban y no dejaba ver lo demás
                Text(
                    textoAlbumes(artista.albumes.size).takeIf { artista.albumes.isNotEmpty() } ?: textoCanciones(artista.canciones.size),
                    style = estiloDetalle(columnas), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
                )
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
