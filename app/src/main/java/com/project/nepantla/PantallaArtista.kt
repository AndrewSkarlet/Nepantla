package com.project.nepantla

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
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
//   popularidad), numeradas y con «Ver todas las canciones» · Álbumes · EP y sencillos ·
//   Aparece en.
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
    onVerCanciones: () -> Unit,
    // La guarda quien la abre: al volver de un álbum o de «Ver todas» sigue donde estaba
    estadoLista: LazyListState,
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
    val conInternet = AjustesArtistas.fotosDeInternet
    LaunchedEffect(artista, conInternet) { if (conInternet) FichasInternet.buscarArtista(context, artista) }
    val ficha = FichasInternet.deArtista(artista)?.takeUnless { it.vacia }
    val imagen = rememberImagenArtista(artista, LADO_FOTO_GRANDE)

    val veces = remember(artista) { Historial.veces(context) }
    val populares = remember(artista, veces) { CancionesPopulares.de(artista.canciones, veces, POPULARES) }
    val discografia = remember(artista) { ClasificadorLanzamientos.clasificar(artista.albumes) }
    val apareceEn = remember(artista) { agruparApareceEn(artista.apareceEn) }
    // EP y sencillos juntos, lo más reciente primero
    val cortos = remember(discografia) {
        (discografia.eps + discografia.sencillos).sortedWith(
            compareByDescending<GrupoAlbum> { g -> g.pistas.maxOfOrNull { it.fechaAgregada } ?: 0L }.thenBy { it.nombre.lowercase() }
        )
    }
    val todas = remember(artista) { artista.canciones.sortedBy { it.titulo.lowercase() } }
    // «Seleccionar todo» abarca lo que se ve en la página, no las que están en «Ver todas»
    LaunchedEffect(populares) { seleccion.alcance = populares.canciones.map { claveCancion(it) } }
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
    val semilla = rememberSemillaPortada(imagen.idColor)
    val esquema = remember(semilla, base, oscuro, PreferenciasVisuales.amoled) { semilla?.let { esquemaDesdeSemilla(it, base, oscuro) } ?: base }
    val negro = oscuro && PreferenciasVisuales.amoled
    val fondo = remember(semilla, oscuro, negro, TemasUsuario.elegido) {
        val tinte = semilla ?: base.primary
        if (negro) Color.Black else fondoDeTema(oscuro) ?: if (oscuro) lerp(Color(0xFF111114), tinte, 0.10f) else lerp(Color(0xFFF6F5F8), tinte, 0.06f)
    }
    val delTema = TemasUsuario.elegido?.album ?: AlbumTema()
    val conPortada = PreferenciasVisuales.fondoConPortada && !delTema.plano
    val colorArriba = if (conPortada) lerp(semilla ?: fondo, Color.Black, 0.28f) else fondo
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

    var menuAbierto by remember { mutableStateOf(false) }
    var anadiendo by remember { mutableStateOf(false) }

    // Las tarjetas de la lista, un poco más claras que el fondo para que se distingan
    val colorFila = lerp(fondo, if (oscuro) Color.White else Color.Black, 0.07f)

    MaterialTheme(colorScheme = esquema) {
        if (anadiendo) AnadirALista(todas, colecciones) { anadiendo = false }
        Box(Modifier.fillMaxSize()) {
            // El mismo fondo que los álbumes, también con un tema
            if (delTema.plano) FondoDeTema(
                imagen.idCancion, fondo, delTema.fondo == FondoReproductorTema.DEGRADADO, oscuro, respaldo = imagen.bitmap, hasta = 0.50f,
                corrido = { if (estadoLista.firstVisibleItemIndex == 0) estadoLista.firstVisibleItemScrollOffset.toFloat() else Float.MAX_VALUE }
            )
            else FondoAlbumDesenfocado(idPortada = if (imagen.bitmap != null) null else imagen.idCancion, superficie = fondo, respaldo = imagen.bitmap)

            LazyColumn(
                state = estadoLista,
                contentPadding = PaddingValues(bottom = EspacioFinal),
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        // Como en el álbum: desde la mitad de lo último de la lista. Pegado al panel, al estirarla asomaba una línea
                        val info = estadoLista.layoutInfo
                        val desde = info.visibleItemsInfo.lastOrNull()?.takeIf { it.index == info.totalItemsCount - 1 && it.index > 1 }?.let { it.offset + it.size / 2f }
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
                            ImagenDeArtista(artista, tamano = 240.dp, forma = FormaArtista, rellenar = true, resolucionMax = 512, ladoFoto = LADO_FOTO_GRANDE)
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
                            .then(if (delTema.plano) Modifier else Modifier.shadow(16.dp, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp)))
                            .background(fondo, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp))
                    )
                }

                // ----- Más escuchadas / Para empezar: numeradas, como las listas -----
                if (populares.canciones.isNotEmpty()) {
                    item(key = "tituloPopulares") {
                        TituloSeccionArtista(if (populares.conReproducciones) "Más escuchadas" else "Para empezar", fondo)
                    }
                    itemsIndexed(populares.canciones, key = { _, c -> "pop:" + c.id }) { i, c ->
                        FilaDeArtista(fondo) {
                            FilaCancionAgrupada(
                                c, posicion = i, total = populares.canciones.size, numero = i + 1, colorFondo = colorFila,
                                favorito = colecciones.esFavorito(c.id), estrellas = colecciones.estrellasEnFila(c.id),
                                seleccionado = seleccion.activa && seleccion.contiene(claveCancion(c)),
                                onClick = { if (seleccion.activa) seleccion.alternar(claveCancion(c)) else acciones.reproducir(populares.canciones, i) },
                                onMantener = { seleccion.mantener(claveCancion(c)) },
                                onAlternar = acciones.alternar
                            )
                        }
                    }
                    if (todas.size > populares.canciones.size) {
                        item(key = "verCanciones") {
                            Box(Modifier.fillMaxWidth().background(fondo).padding(horizontal = 12.dp, vertical = 8.dp)) {
                                FilledTonalButton(
                                    onClick = onVerCanciones,
                                    shape = CircleShape,
                                    modifier = Modifier.fillMaxWidth().height(52.dp)
                                ) { Text("Ver todas las canciones (${todas.size})", style = MaterialTheme.typography.titleSmall) }
                            }
                        }
                    }
                }

                // ----- Discografía: álbumes y, juntos, EP y sencillos -----
                if (discografia.albumes.isNotEmpty()) {
                    item(key = "tituloAlbumes") { TituloSeccionArtista(TipoLanzamiento.ALBUM.plural, fondo) }
                    item(key = "filaAlbumes") { FilaDeAlbumes(discografia.albumes, fondo, onAbrirAlbum) }
                }
                if (cortos.isNotEmpty()) {
                    item(key = "tituloCortos") { TituloSeccionArtista("EP y sencillos", fondo) }
                    item(key = "filaCortos") { FilaDeAlbumes(cortos, fondo, onAbrirAlbum) }
                }

                // ----- Aparece en: colaboraciones y recopilaciones -----
                if (apareceEn.isNotEmpty()) {
                    item(key = "tituloAparece") { TituloSeccionArtista("Aparece en", fondo) }
                    item(key = "filaAparece") { FilaDeAlbumes(apareceEn, fondo, onAbrirAlbum, conArtista = true) }
                }

                if (ficha != null) item(key = "descripcion") { DescripcionInternet("Sobre ${artista.nombre}", ficha, fondo, colorFila) }

                // Pie del panel: que el fondo llegue hasta abajo aunque haya poco contenido
                item(key = "pie") { Box(Modifier.fillMaxWidth().height(24.dp).background(fondo)) }
            }

            // ----- Velo superior y barra flotante -----
            val altoBarraEstado = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            if (conPortada) Box(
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                BotonCirculoAlbum(R.drawable.ic_back, "Atrás", onAtras)
                Spacer(Modifier.weight(1f))
                Box {
                    BotonCirculoAlbum(R.drawable.ic_more, "Más opciones") { menuAbierto = true }
                    // La misma hoja del álbum
                    if (menuAbierto) HojaConTitulo(artista.nombre, textoPistas(paraReproducir.size), onCerrar = { menuAbierto = false }, completa = true) {
                        GrupoTarjetas(buildList {
                        fun opcion(texto: String, icono: Int, hacer: () -> Unit) =
                            add(TarjetaOpcion(texto, icono, iconoFinal = null) { menuAbierto = false; hacer() })
                        opcion("Reproducir siguiente", R.drawable.ic_play_next) {
                            acciones.reproducirSiguiente(paraReproducir)
                            Toast.makeText(context, acciones.avisoDeSiguiente(varias = true), Toast.LENGTH_SHORT).show()
                        }
                        opcion("Agregar a la fila", R.drawable.ic_queue_add) {
                            acciones.agregarAFila(paraReproducir)
                            Toast.makeText(context, "Agregadas a la fila", Toast.LENGTH_SHORT).show()
                        }
                        opcion("Agregar a una lista", R.drawable.ic_playlist_add) { anadiendo = true }
                        opcion("Cambiar imagen", R.drawable.ic_edit) {
                            elegirImagen.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                        if (artista.id in ImagenesArtistaPropias.ids) {
                            opcion("Quitar imagen personalizada", R.drawable.ic_delete) {
                                ImagenesArtistaPropias.quitar(context, artista.id)
                            }
                        }
                        }, separacion = 2.dp)
                    }
                }
            }
        }
    }
}

// «Ver todas las canciones»: la lista completa del artista, numerada
@Composable
fun PantallaCancionesDeArtista(
    artista: Artista?,
    acciones: AccionesReproductor,
    colecciones: Colecciones,
    seleccion: SeleccionBiblioteca,
    onAtras: () -> Unit
) {
    if (artista == null) {
        LaunchedEffect(Unit) { onAtras() }
        return
    }
    val todas = remember(artista) { artista.canciones.sortedBy { it.titulo.lowercase() } }
    LaunchedEffect(todas) { seleccion.alcance = todas.map { claveCancion(it) } }
    LazyColumn(
        contentPadding = PaddingValues(
            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 24.dp,
            bottom = EspacioFinal
        ),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "titulo") {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
                BotonBurbuja(icono = R.drawable.ic_back, descripcion = "Atrás", onClick = onAtras)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(artista.nombre, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(textoCanciones(todas.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        itemsIndexed(todas, key = { _, c -> c.id }) { i, c ->
            FilaCancionAgrupada(
                c, posicion = i, total = todas.size, numero = i + 1,
                favorito = colecciones.esFavorito(c.id), estrellas = colecciones.estrellasEnFila(c.id),
                seleccionado = seleccion.activa && seleccion.contiene(claveCancion(c)),
                onClick = { if (seleccion.activa) seleccion.alternar(claveCancion(c)) else acciones.reproducir(todas, i) },
                onMantener = { seleccion.mantener(claveCancion(c)) },
                onAlternar = acciones.alternar
            )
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
    Box(Modifier.fillMaxWidth().background(fondo).padding(vertical = 1.5.dp)) { contenido() }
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
            val toque = remember { MutableInteractionSource() }
            // Solo la portada se recorta y se oprime; un borde redondo sobre el texto lo cortaba
            Column(Modifier.width(140.dp).clickable(interactionSource = toque, indication = null) { onAbrir(g.clave) }) {
                Box(Modifier.presionable(onClick = { onAbrir(g.clave) }, interaccion = toque, forma = RoundedCornerShape(18.dp))) {
                    Caratula(g.nombre, tamano = 140.dp, esquinas = 18.dp, id = g.pistas.first().id, resolucionMax = 256)
                }
                Spacer(Modifier.height(6.dp))
                // Siempre dos líneas: si la fila cambiara de alto al deslizarla, lo de abajo «bailaría»
                Text(g.nombre, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
