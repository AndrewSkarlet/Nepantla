package com.project.nepantla

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.project.nepantla.artistas.Artista
import com.project.nepantla.artistas.CancionesPopulares
import com.project.nepantla.artistas.ClasificadorLanzamientos
import com.project.nepantla.artistas.TipoLanzamiento
import com.project.nepantla.artistas.agruparApareceEn
import kotlinx.coroutines.launch

// ---------- Página del artista ----------
//
// Misma familia visual que la del álbum: imagen grande arriba, fondo con la imagen muy
// desenfocada y los colores de su portada, y un panel redondeado que sube con el contenido.
//
// Secciones (solo las que tienen algo):
//   Más escuchadas (con historial) o «Para empezar» (orden de la biblioteca, sin inventar
//   popularidad) · Álbumes · EP · Sencillos · Canciones · Aparece en.
//
// La imagen sale de artistas/ImagenesArtista.kt: personalizada → portada de álbum (si el
// ajuste está activado) → marcador.

private const val POPULARES = 5

@Composable
fun PantallaArtista(
    artista: Artista?,
    acciones: AccionesReproductor,
    colecciones: Colecciones,
    onAtras: () -> Unit,
    onAbrirAlbum: (String) -> Unit,
    seleccion: SeleccionBiblioteca, // pulsación larga en una canción
    // Línea discreta bajo el nombre (p. ej. tipo, país y año desde MusicBrainz); null = no hay
    infoExtra: String? = null
) {
    // El artista pudo desaparecer (se borraron sus canciones y se releyó la biblioteca)
    if (artista == null) {
        LaunchedEffect(Unit) { onAtras() }
        return
    }
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    val imagen = rememberImagenArtista(artista)

    val veces = remember(artista) { Historial.veces(context) }
    val populares = remember(artista, veces) { CancionesPopulares.de(artista.canciones, veces, POPULARES) }
    val discografia = remember(artista) { ClasificadorLanzamientos.clasificar(artista.albumes) }
    val apareceEn = remember(artista) { agruparApareceEn(artista.apareceEn) }
    val todas = remember(artista) { artista.canciones.sortedBy { it.titulo.lowercase() } }
    LaunchedEffect(todas) { seleccion.alcance = todas.map { claveCancion(it) } }
    // «Reproducir»: lo más escuchado primero si hay historial; si no, la biblioteca por título
    val paraReproducir = remember(artista, veces) {
        if (populares.conReproducciones) {
            val ids = populares.canciones.map { it.id }.toSet()
            populares.canciones + todas.filter { it.id !in ids }
        } else todas
    }

    // ----- Colores: los de su imagen, como en el álbum -----
    val base = MaterialTheme.colorScheme
    val oscuro = base.onSurface.luminance() > 0.5f
    val semilla = rememberSemillaPortada(imagen.idCancion)
    val esquema = remember(semilla, base, oscuro) { semilla?.let { esquemaDesdeSemilla(it, base, oscuro) } ?: base }
    val fondo = remember(semilla, oscuro) {
        val tinte = semilla ?: base.primary
        if (oscuro) lerp(Color(0xFF111114), tinte, 0.10f) else lerp(Color(0xFFF6F5F8), tinte, 0.06f)
    }
    val colorArriba = lerp(semilla ?: fondo, Color.Black, 0.28f)
    val iconosClaros = colorArriba.luminance() <= 0.5f
    val pestanaActiva = LocalPestanaActiva.current
    DisposableEffect(iconosClaros, pestanaActiva) {
        if (pestanaActiva) EstadoUI.iconosClarosPedidos = iconosClaros
        onDispose { if (pestanaActiva) EstadoUI.iconosClarosPedidos = null }
    }

    val elegirImagen = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) alcance.launch {
            if (!ImagenesArtistaPropias.guardar(context, artista.id, uri)) {
                Toast.makeText(context, "No se pudo usar esa imagen", Toast.LENGTH_SHORT).show()
            }
        }
    }

    MaterialTheme(colorScheme = esquema) {
        Box(Modifier.fillMaxSize()) {
            FondoAlbumDesenfocado(idPortada = if (imagen.bitmap != null) null else imagen.idCancion, superficie = fondo, respaldo = imagen.bitmap)

            val estadoLista = rememberLazyListState()
            LazyColumn(
                state = estadoLista,
                contentPadding = PaddingValues(bottom = EspacioFinal),
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val info = estadoLista.layoutInfo
                        val panel = info.visibleItemsInfo.firstOrNull { it.key == "panelArriba" }
                        val desde = when {
                            panel != null -> (panel.offset + panel.size).toFloat()
                            estadoLista.firstVisibleItemIndex > 1 -> 0f
                            else -> null
                        }
                        if (desde != null && desde < size.height) {
                            drawRect(fondo, topLeft = Offset(0f, desde), size = androidx.compose.ui.geometry.Size(size.width, size.height - desde))
                        }
                    }
            ) {
                // ----- Encabezado -----
                item(key = "encabezado") {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(top = 84.dp, start = 24.dp, end = 24.dp)
                    ) {
                        Box(Modifier.fillMaxWidth(0.62f).aspectRatio(1f).shadow(18.dp, FormaArtista)) {
                            ImagenDeArtista(artista, tamano = 240.dp, forma = FormaArtista, rellenar = true, resolucionMax = 512)
                        }
                        Spacer(Modifier.height(22.dp))
                        Text(
                            artista.nombre,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            detalleArtista(artista),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!artista.verificado) {
                            // Informativo: explica por qué no se sabe nada más de este nombre
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    painterResource(R.drawable.ic_info), contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "Identidad sin verificar: es un crédito completo y no se sabe si es un grupo o varios artistas",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                        if (infoExtra != null) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                infoExtra,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                        Spacer(Modifier.height(20.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = { acciones.reproducir(paraReproducir, 0) },
                                enabled = paraReproducir.isNotEmpty(),
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 24.dp),
                                modifier = Modifier.weight(1f).height(56.dp)
                            ) {
                                Icon(painterResource(R.drawable.ic_play), contentDescription = null, modifier = Modifier.size(22.dp))
                                Spacer(Modifier.width(10.dp))
                                Text("Reproducir", style = MaterialTheme.typography.titleMedium)
                            }
                            FilledTonalIconButton(
                                onClick = { acciones.mezclar(paraReproducir) },
                                enabled = paraReproducir.isNotEmpty(),
                                shape = CircleShape,
                                modifier = Modifier.size(56.dp)
                            ) {
                                Icon(painterResource(R.drawable.ic_shuffle), contentDescription = "Reproducción mixta")
                            }
                        }
                        Spacer(Modifier.height(28.dp))
                    }
                }

                item(key = "panelArriba") {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                            .shadow(16.dp, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp))
                            .background(fondo, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp))
                    )
                }

                // ----- Más escuchadas / Para empezar -----
                // Sin historial y con pocas canciones (hasta 10), la lista completa de abajo ya lo dice todo
                val mostrarPopulares = populares.canciones.isNotEmpty() &&
                    (populares.conReproducciones || todas.size > 2 * POPULARES)
                if (mostrarPopulares) {
                    item(key = "tituloPopulares") {
                        TituloSeccionArtista(if (populares.conReproducciones) "Más escuchadas" else "Para empezar", fondo)
                    }
                    itemsIndexed(populares.canciones, key = { _, c -> "pop:" + c.id }) { i, c ->
                        FilaDeArtista(fondo) {
                            FilaCancionAgrupada(
                                c, posicion = i, total = populares.canciones.size,
                                favorito = colecciones.esFavorito(c.id),
                                seleccionado = seleccion.activa && seleccion.contiene(claveCancion(c)),
                                onClick = { if (seleccion.activa) seleccion.alternar(claveCancion(c)) else acciones.reproducir(populares.canciones, i) },
                                onMantener = { if (seleccion.activa) seleccion.alternar(claveCancion(c)) else seleccion.empezar(claveCancion(c)) }
                            )
                        }
                    }
                }

                // ----- Discografía -----
                for (tipo in TipoLanzamiento.entries) {
                    val grupos = discografia.de(tipo)
                    if (grupos.isEmpty()) continue
                    item(key = "titulo" + tipo.name) { TituloSeccionArtista(tipo.plural, fondo) }
                    item(key = "fila" + tipo.name) { FilaDeAlbumes(grupos, fondo, onAbrirAlbum) }
                }

                // ----- Todas las canciones -----
                if (todas.isNotEmpty()) {
                    item(key = "tituloCanciones") { TituloSeccionArtista("Canciones", fondo) }
                    itemsIndexed(todas, key = { _, c -> "c:" + c.id }) { i, c ->
                        FilaDeArtista(fondo) {
                            FilaCancionAgrupada(
                                c, posicion = i, total = todas.size,
                                favorito = colecciones.esFavorito(c.id),
                                seleccionado = seleccion.activa && seleccion.contiene(claveCancion(c)),
                                onClick = { if (seleccion.activa) seleccion.alternar(claveCancion(c)) else acciones.reproducir(todas, i) },
                                onMantener = { if (seleccion.activa) seleccion.alternar(claveCancion(c)) else seleccion.empezar(claveCancion(c)) }
                            )
                        }
                    }
                }

                // ----- Aparece en: colaboraciones y recopilaciones -----
                if (apareceEn.isNotEmpty()) {
                    item(key = "tituloAparece") { TituloSeccionArtista("Aparece en", fondo) }
                    item(key = "filaAparece") { FilaDeAlbumes(apareceEn, fondo, onAbrirAlbum, conArtista = true) }
                }

                // Pie del panel: que el fondo llegue hasta abajo aunque haya poco contenido
                item(key = "pie") { Box(Modifier.fillMaxWidth().height(24.dp).background(fondo)) }
            }

            // ----- Velo superior y barra flotante -----
            val altoBarraEstado = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(altoBarraEstado + 48.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.30f),
                            0.6f to Color.Black.copy(alpha = 0.12f),
                            1f to Color.Transparent
                        )
                    )
            )
            var menuAbierto by remember { mutableStateOf(false) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                BotonCirculoAlbum(R.drawable.ic_back, "Atrás", onAtras)
                Spacer(Modifier.weight(1f))
                Box {
                    BotonCirculoAlbum(R.drawable.ic_more, "Más opciones") { menuAbierto = true }
                    DropdownMenu(expanded = menuAbierto, onDismissRequest = { menuAbierto = false }) {
                        DropdownMenuItem(
                            text = { Text("Reproducir siguiente") },
                            onClick = {
                                menuAbierto = false
                                acciones.reproducirSiguiente(paraReproducir)
                                Toast.makeText(context, "Se reproducirá después de la canción actual", Toast.LENGTH_SHORT).show()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Agregar a la fila") },
                            onClick = {
                                menuAbierto = false
                                acciones.agregarAFila(paraReproducir)
                                Toast.makeText(context, "Agregado a la fila", Toast.LENGTH_SHORT).show()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Cambiar imagen") },
                            onClick = {
                                menuAbierto = false
                                elegirImagen.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }
                        )
                        if (artista.id in ImagenesArtistaPropias.ids) {
                            DropdownMenuItem(
                                text = { Text("Quitar imagen personalizada") },
                                onClick = {
                                    menuAbierto = false
                                    ImagenesArtistaPropias.quitar(context, artista.id)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TituloSeccionArtista(texto: String, fondo: Color) {
    Box(Modifier.fillMaxWidth().background(fondo).padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 8.dp)) {
        Text(texto, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun FilaDeArtista(fondo: Color, contenido: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().background(fondo).padding(horizontal = 14.dp, vertical = 1.5.dp)) { contenido() }
}

// Álbumes en una fila que se desliza: portada, nombre y cuántas pistas
@Composable
private fun FilaDeAlbumes(
    albumes: List<GrupoAlbum>,
    fondo: Color,
    onAbrir: (String) -> Unit,
    conArtista: Boolean = false
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth().background(fondo).padding(bottom = 6.dp)
    ) {
        items(albumes, key = { it.clave }) { g ->
            Column(
                Modifier.width(140.dp).clip(RoundedCornerShape(18.dp)).clickable { onAbrir(g.clave) }
            ) {
                Caratula(g.nombre, tamano = 140.dp, esquinas = 18.dp, id = g.pistas.first().id, resolucionMax = 256)
                Spacer(Modifier.height(6.dp))
                Text(g.nombre, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    if (conArtista) g.artista.ifBlank { textoPistas(g.pistas.size) } else textoPistas(g.pistas.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
