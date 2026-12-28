package com.project.nepantla

import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.animation.SizeTransform
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.blur
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.lerp
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.os.Build
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------- Pantalla de un álbum ----------
//
// Portada grande, título, artista, datos (pistas · duración · calidad), botones de
// Reproducir / mezclar y la lista de pistas. Toda la pantalla se tiñe con el color
// de la portada del álbum, igual que los íconos de su menú (⋯).

enum class OrdenPistas(val titulo: String) {
    PISTA("Número de pista"),
    TITULO("Título"),
    DURACION("Duración")
}

@Composable
fun PantallaAlbum(
    album: String,
    pistas: List<Cancion>,
    acciones: AccionesReproductor,
    onAtras: () -> Unit,
    onAnadirALista: (List<Cancion>) -> Unit,
    colecciones: Colecciones,
    // Si no es null, se muestra una lista: conserva su orden y la pulsación larga abre el menú
    subtituloLista: String? = null,
    // Solo en listas: quitar las elegidas de la lista (no borra archivos); null = no se puede
    onQuitarDeLista: ((List<Cancion>) -> Unit)? = null,
    // Solo en listas: «Ordenar canciones» abre la hoja de criterios en vez del menú sencillo
    onPedirOrden: (() -> Unit)? = null,
    portadaPropia: androidx.compose.ui.graphics.ImageBitmap? = null,
    onEditar: (() -> Unit)? = null,
    // Solo en listas: guardarla en un archivo, en el orden en que se ve
    onExportar: ((List<Cancion>) -> Unit)? = null,
    // Solo en listas propias: su nombre, para darle su ecualizador
    listaPropia: String? = null,
    // Solo en listas: lo que tiene distinto de lo general («EQ Mis graves · mezclar 6 s»)
    sonidoDeLista: String? = null,
    // El álbum de la biblioteca, para su descripción de internet; null en una lista
    grupo: GrupoAlbum? = null
) {
    val context = LocalContext.current
    val conInternet = AjustesArtistas.fotosDeInternet
    LaunchedEffect(grupo, conInternet) { if (grupo != null && conInternet) FichasInternet.buscarAlbum(context, grupo) }
    val ficha = grupo?.let { FichasInternet.deAlbum(it) }?.takeUnless { it.vacia }

    val irAlAlbum = LocalIrAlAlbum.current

    // Selección múltiple de pistas: el mismo panel que en Biblioteca
    val seleccion = remember { SeleccionBiblioteca() }
    var panelExpandido by remember { mutableStateOf(true) }
    var altoPanel by remember { mutableIntStateOf(0) }
    val colapsarAlDesplazar = rememberColapsarAlDesplazar(seleccion.activa) { panelExpandido = false }
    val eliminar = rememberEliminador { seleccion.salir() }
    LaunchedEffect(seleccion.activa) {
        if (seleccion.activa) panelExpandido = true
        EstadoUI.seleccionActiva = seleccion.activa
    }
    DisposableEffect(Unit) { onDispose { EstadoUI.seleccionActiva = false } }
    AtrasEnPestana(enabled = seleccion.activa) { seleccion.salir() }
    var orden by rememberSaveable { mutableStateOf(OrdenPistas.PISTA) }
    val marcas = remember(album, pistas) { if (subtituloLista == null) marcasDe(GrupoAlbum("", album, pistas)) else null }
    // «Disco 1», «Lado A»…: solo en el orden del álbum. Por id de la primera pista de cada tramo
    val tramos = remember(pistas, orden, marcas) {
        if (marcas == null || orden != OrdenPistas.PISTA || esAlbumDesconocido(album)) emptyList() else tramosDeAlbum(pistas, marcas.vinilo)
    }
    val ordenadas = remember(pistas, orden, tramos) {
        when (orden) {
            OrdenPistas.PISTA -> if (subtituloLista != null) pistas else tramos.flatMap { it.pistas }.ifEmpty { ordenarPistasDeAlbum(pistas) }
            OrdenPistas.TITULO -> pistas.sortedBy { it.titulo.lowercase() }
            OrdenPistas.DURACION -> pistas.sortedBy { it.duracionMs }
        }
    }
    val primera = pistas.firstOrNull()
    // Lo que cambia el tema puesto. Vacío: Nepantla Expresive
    val delTema = TemasUsuario.elegido?.album ?: AlbumTema()
    val filas = delTema.filas ?: FilasAlbumTema.TARJETAS
    val alineado = if (delTema.titulo == TituloAlbumTema.IZQUIERDA) TextAlign.Start else TextAlign.Center
    val formaPortada = RoundedCornerShape((delTema.esquinas ?: 36).dp)
    // firstOrNull: el álbum puede quedar vacío (p. ej. al borrar todas sus canciones)
    val artista = subtituloLista ?: remember(pistas) { pistas.firstOrNull()?.artista ?: "" }
    // Si el álbum se quedó sin canciones, no hay nada que mostrar: volver
    LaunchedEffect(pistas.isEmpty()) { if (pistas.isEmpty()) onAtras() }

    // cover.mp4, si el álbum lo trae: va arriba, de borde a borde, en lugar de la portada
    val video = rememberVideoPortada(if (subtituloLista == null) primera?.id else null)

    // ----- Colores del álbum -----
    val base = MaterialTheme.colorScheme
    val oscuro = base.onSurface.luminance() > 0.5f
    val semilla = rememberSemillaPortada(primera?.id)
    val esquema = remember(semilla, base, oscuro, PreferenciasVisuales.amoled) {
        semilla?.let { esquemaDesdeSemilla(it, base, oscuro) } ?: base
    }
    // Superficie de la lista: muy oscura (nunca negro puro) y teñida apenas
    // con el color dominante de la portada, para que la transición sea orgánica
    val negro = oscuro && PreferenciasVisuales.amoled
    val fondo = remember(semilla, oscuro, negro, TemasUsuario.elegido) {
        val tinte = semilla ?: base.primary
        if (negro) Color.Black else fondoDeTema(oscuro) ?: if (oscuro) lerp(Color(0xFF111114), tinte, 0.10f) else lerp(Color(0xFFF6F5F8), tinte, 0.06f)
    }
    // Las filas, un pelito más claras que la superficie
    val colorFila = lerp(fondo, if (oscuro) Color.White else Color.Black, 0.05f)

    // ----- Calidad del audio: de TODAS las pistas («Mixta» si no coinciden) -----
    val calidad by produceState<String?>(initialValue = null, pistas) {
        value = textoCalidadAlbum(calidadDeAlbum(pistas.map { infoDeAudio(context, it.id) }))
    }

    // Íconos de la barra de notificaciones según el color REAL de arriba: la portada
    // desenfocada con el velo de 28 % negro. Si es oscura → íconos blancos (también
    // en modo claro); si es clara → oscuros. Al salir se regresa a los del tema.
    val conPortada = PreferenciasVisuales.fondoConPortada
    val colorArriba = if ((conPortada && !delTema.plano) || video != null) lerp(semilla ?: fondo, Color.Black, 0.28f) else fondo
    val iconosClaros = colorArriba.luminance() <= 0.5f
    // Solo con la pestaña activa: al salir de Biblioteca (o durante la transición hacia
    // otra pestaña) se devuelven los íconos del tema
    val pestanaActiva = LocalPestanaActiva.current
    DisposableEffect(iconosClaros, pestanaActiva) {
        if (pestanaActiva) EstadoUI.iconosClarosPedidos = iconosClaros
        onDispose { if (pestanaActiva) EstadoUI.iconosClarosPedidos = null }
    }

    MaterialTheme(colorScheme = esquema) {
        // Raíz de borde a borde: el fondo se dibuja también detrás de la barra de notificaciones
        Box(Modifier.fillMaxSize().nestedScroll(colapsarAlDesplazar)) {
            val estadoLista = rememberLazyListState()
            if (delTema.plano) FondoDeTema(
                primera?.id, fondo, delTema.fondo == FondoReproductorTema.DEGRADADO, oscuro, respaldo = portadaPropia, hasta = 0.55f,
                // Con el encabezado ya fuera de la pantalla no queda tono que mostrar
                corrido = { if (estadoLista.firstVisibleItemIndex == 0) estadoLista.firstVisibleItemScrollOffset.toFloat() else Float.MAX_VALUE }
            )
            else FondoAlbumDesenfocado(idPortada = if (portadaPropia != null) null else primera?.id, superficie = fondo, respaldo = portadaPropia, conMovimiento = video != null)

            // El panel de pistas se pinta de forma continua hasta abajo (aunque el
            // álbum tenga una sola pista no queda hueco antes de la barra inferior)
            val anchoVentana = with(LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() }
            video?.let { v ->
                // Quieto, como el fondo: lo que sube es la tarjeta de pistas. Se desvanece donde empieza el nombre: también se lee de día
                Box(Modifier.fillMaxWidth().aspectRatio(PROPORCION_VIDEO).desvanecerAbajo(0.60f, 0.92f)) {
                    var videoCubre by remember { mutableStateOf(false) }
                    // La portada, hasta que se ve el primer cuadro
                    PortadaBordeABorde(primera?.id, Modifier.fillMaxSize().salvo { videoCubre })
                    VideoDePortada(v, Modifier.fillMaxSize()) { cubre -> videoCubre = cubre }
                }
            }
            LazyColumn(
                state = estadoLista,
                contentPadding = PaddingValues(
                    bottom = if (seleccion.activa) with(LocalDensity.current) { altoPanel.toDp() } + 12.dp else EspacioFinal
                ),
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        // Desde la mitad de la última pista, que ya es de ese color. Más arriba, al estirar la lista en su tope
                        // (Android 12 o más) este relleno, que no se estira, asomaba como una línea sobre el panel
                        val info = estadoLista.layoutInfo
                        val desde = info.visibleItemsInfo.lastOrNull()?.takeIf { it.index == info.totalItemsCount - 1 && (it.key is Long || it.key == "descripcion") }
                            ?.let { it.offset + it.size / 2f }
                        if (!delTema.plano && desde != null && desde < size.height) {
                            drawRect(fondo, topLeft = Offset(0f, desde), size = androidx.compose.ui.geometry.Size(size.width, size.height - desde))
                        }
                    }
            ) {
                // ----- Encabezado -----
                item(key = "encabezado") {
                    Column(
                        horizontalAlignment = if (alineado == TextAlign.Start) Alignment.Start else Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            // Deja libre la fila de botones (Atrás / Compartir / ⋯)
                            .padding(top = 84.dp, start = 24.dp, end = 24.dp)
                    ) {
                        // El nombre empieza donde el video ya se desvanece
                        if (video != null) Spacer(
                            Modifier.height((anchoVentana / PROPORCION_VIDEO * 0.83f - 84.dp - WindowInsets.statusBars.asPaddingValues().calculateTopPadding()).coerceAtLeast(0.dp))
                        ) else Box(
                            Modifier
                                .align(Alignment.CenterHorizontally)
                                .fillMaxWidth((delTema.portada ?: 72) / 100f)
                                .aspectRatio(1f)
                                .shadow(18.dp, formaPortada)
                        ) {
                            if (portadaPropia != null) {
                                androidx.compose.foundation.Image(
                                    portadaPropia, null, contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().clip(formaPortada)
                                )
                            } else if (subtituloLista != null) {
                                PortadaDeLista(album, remember(ordenadas) { portadasDeLista(ordenadas) }, 280.dp, (delTema.esquinas ?: 36).dp)
                            } else {
                                Caratula(album, tamano = 280.dp, esquinas = (delTema.esquinas ?: 36).dp, rellenar = true, id = primera?.id)
                            }
                        }
                        Spacer(Modifier.height(22.dp))
                        Text(
                            album,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = alineado,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        // «Vinyl rip · 2 discos»
                        if (marcas?.vinilo == true) InsigniaDeAlbum(R.drawable.ic_vinyl, listOfNotNull(VINYL_RIP, marcas.textoDiscos).joinToString(" · "))
                        sonidoDeLista?.let { InsigniaDeAlbum(R.drawable.ic_waveform, it) }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            artista,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            // El acento podría no leerse sobre un tono de la portada
                            color = if (delTema.fondo == FondoReproductorTema.DEGRADADO) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                            textAlign = alineado,
                            maxLines = if (subtituloLista != null) 2 else 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${pistas.size} ${if (pistas.size == 1) "pista" else "pistas"} · ${textoDuracionTotal(pistas.sumOf { it.duracionMs })}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            calidad?.let {
                                Text(" · ", style = MaterialTheme.typography.bodyMedium)
                                Icon(
                                    painterResource(R.drawable.ic_waveform),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                        when (val botones = delTema.botones ?: BotonesAlbumTema.PILDORA) {
                        BotonesAlbumTema.CIRCULO -> {
                            val estado = LocalEstadoReproductor.current
                            BotonesEnCirculo(
                                suenaAqui = pistas.any { it.id == estado?.idActual }, reproduciendo = estado?.reproduciendo == true,
                                onReproducir = { acciones.reproducir(ordenadas, 0) }, onAlternar = acciones.alternar, onMezclar = { acciones.mezclar(ordenadas) },
                                onALista = if (subtituloLista == null) ({ onAnadirALista(ordenadas) }) else null,
                                onAFila = {
                                    acciones.agregarAFila(ordenadas)
                                    Toast.makeText(context, "Agregado a la fila", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                        BotonesAlbumTema.PAR, BotonesAlbumTema.LLENO ->
                            DosBotones(botones == BotonesAlbumTema.LLENO, { acciones.reproducir(ordenadas, 0) }, { acciones.mezclar(ordenadas) })
                        BotonesAlbumTema.PILDORA -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = { acciones.reproducir(ordenadas, 0) },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 24.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(56.dp)
                            ) {
                                Icon(painterResource(R.drawable.ic_play), contentDescription = null, modifier = Modifier.size(22.dp))
                                Spacer(Modifier.width(10.dp))
                                Text("Reproducir", style = MaterialTheme.typography.titleMedium)
                            }
                            FilledTonalIconButton(
                                onClick = { acciones.mezclar(ordenadas) },
                                shape = CircleShape,
                                modifier = Modifier.size(56.dp)
                            ) {
                                Icon(painterResource(R.drawable.ic_shuffle), contentDescription = "Reproducción mixta")
                            }
                        }
                        }
                        Spacer(Modifier.height(if (delTema.plano) 16.dp else 28.dp))
                    }
                }

                // ----- Panel de pistas -----
                if (!delTema.plano) item(key = "panelArriba") {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                            .shadow(16.dp, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp))
                            .background(fondo, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp))
                    )
                }
                itemsIndexed(ordenadas, key = { _, c -> c.id }) { i, c ->
                    // Dentro de su disco (o su lado): cada uno es un grupo de filas con sus esquinas
                    val tramo = tramos.firstOrNull { t -> t.pistas.any { it.id == c.id } }
                    val enTramo = tramo?.pistas?.indexOfFirst { it.id == c.id } ?: i
                    // El encabezado va con la primera fila del tramo: la posición en la lista sigue siendo la de la pista
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .then(if (delTema.plano) Modifier else Modifier.background(fondo))
                            .padding(horizontal = if (filas == FilasAlbumTema.TARJETAS) 14.dp else 0.dp, vertical = if (filas == FilasAlbumTema.TARJETAS) 1.5.dp else 0.dp)
                    ) {
                        if (tramo != null && enTramo == 0) SeparadorDeDisco(
                            tramo.titulo, iconoDeDisco(marcas?.vinilo == true), Modifier.padding(top = if (i == 0) 0.dp else 12.dp, bottom = 6.dp)
                        )
                        val numero = if (subtituloLista == null && orden == OrdenPistas.PISTA && c.pista > 0) c.pista else enTramo + 1
                        val alTocar: () -> Unit = { if (seleccion.activa) seleccion.alternar(claveCancion(c)) else acciones.reproducir(ordenadas, i) }
                        val elegida = seleccion.activa && seleccion.contiene(claveCancion(c))
                        if (filas != FilasAlbumTema.TARJETAS) FilaPistaLisa(
                            numero.takeIf { delTema.numeros != false }, c, conLinea = filas == FilasAlbumTema.LINEAS && enTramo < (tramo?.pistas?.size ?: ordenadas.size) - 1,
                            // Con líneas, solo si no es el del álbum
                            conArtista = filas == FilasAlbumTema.LISAS || subtituloLista != null || !c.artista.equals(artista, ignoreCase = true),
                            conDuracion = delTema.duracion != false, seleccionada = elegida, onClick = alTocar, onMantener = { seleccion.mantener(claveCancion(c)) }
                        ) else FilaPistaAlbum(
                            numero = numero,
                            colorFila = colorFila,
                            cancion = c,
                            posicion = enTramo,
                            total = tramo?.pistas?.size ?: ordenadas.size,
                            seleccionado = elegida,
                            onClick = alTocar,
                            onMantener = {
                                seleccion.mantener(claveCancion(c))
                            },
                            onAlternar = acciones.alternar
                        )
                    }
                }
                if (ficha != null) item(key = "descripcion") { DescripcionInternet("Sobre el álbum", ficha, fondo, colorFila) }
            }

            // ----- Velo superior: garantiza que la hora/batería (íconos blancos)
            // siempre se lean, aunque la portada sea muy clara -----
            val altoBarraEstado = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            if ((conPortada && !delTema.plano) || video != null) Box(
                Modifier
                    .fillMaxWidth()
                    // Con video, más corto: tapa menos
                    .height(altoBarraEstado + if (video != null) 24.dp else 48.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.30f),
                            0.6f to Color.Black.copy(alpha = 0.12f),
                            1f to Color.Transparent
                        )
                    )
            )

            // ----- Barra superior flotante (solo ella se separa de la barra de estado) -----
            var menuAbierto by remember { mutableStateOf(false) }
            val ecualizar = LocalEcualizar.current
            // «Álbum desconocido» junta canciones de muchos: no lleva uno propio
            val destinoEq = if (subtituloLista != null) listaPropia?.let(DestinoEq::lista) else primera?.takeUnless { esAlbumDesconocido(it.album) }?.let { DestinoEq.album(it) }
            // Nepantla Red: enviar el álbum, o guardarlo aquí. En una lista, solo sus canciones
            val red by Telefonos.conexion.estado.collectAsState()
            val hayOtroTelefono = menuAbierto && remember(ordenadas, red) { opcionesDeRed(ordenadas, red).isNotEmpty() }
            var enviando by remember { mutableStateOf(false) }
            if (enviando) HojaOtroTelefono(ordenadas, album, albumCompleto = subtituloLista == null) { enviando = false }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                BotonCirculoAlbum(R.drawable.ic_back, "Atrás", onAtras)
                Spacer(Modifier.weight(1f))
                BotonCirculoAlbum(R.drawable.ic_share, "Compartir") {
                    val texto = if (subtituloLista != null) "Escuchando \"$album\" en Nepantla 🎧" else "Escuchando \"$album\" de $artista en Nepantla 🎧"
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, texto)
                    }
                    context.startActivity(Intent.createChooser(intent, "Compartir álbum"))
                }
                Spacer(Modifier.width(10.dp))
                Box {
                    BotonCirculoAlbum(R.drawable.ic_more, "Más opciones") { menuAbierto = true }
                    MenuAlbum(
                        abierto = menuAbierto,
                        onCerrar = { menuAbierto = false },
                        orden = orden,
                        onOrden = { orden = it },
                        onReproducirSiguiente = {
                            acciones.reproducirSiguiente(ordenadas)
                            Toast.makeText(context, acciones.avisoDeSiguiente(varias = false), Toast.LENGTH_SHORT).show()
                        },
                        onAgregarAFila = {
                            acciones.agregarAFila(ordenadas)
                            Toast.makeText(context, "Agregado a la fila", Toast.LENGTH_SHORT).show()
                        },
                        // En una lista: «Editar lista» (nombre, imagen y canciones); las
                        // automáticas no tienen ninguna de las dos
                        onAnadirALista = if (subtituloLista == null) ({ onAnadirALista(ordenadas) }) else null,
                        onEditar = onEditar,
                        onExportar = onExportar?.let { exportar -> { exportar(ordenadas) } },
                        onOtroTelefono = if (hayOtroTelefono) ({ enviando = true }) else null,
                        onPedirOrden = onPedirOrden,
                        ecualizador = destinoEq?.let { d -> (if (d.seAsigna) "Asignar EQ" else "Ecualizador") to { ecualizar(d) } }
                    )
                }
            }

            // ----- Panel de selección múltiple (el mismo de Biblioteca) -----
            fun elegidas() = ordenadas.filter { seleccion.contiene(claveCancion(it)) }
            PanelSeleccionCanciones(
                seleccion = seleccion,
                elegidas = ::elegidas,
                acciones = acciones,
                colecciones = colecciones,
                expandido = panelExpandido,
                onCambiarExpandido = { panelExpandido = it },
                onAlto = { altoPanel = it },
                onSeleccionarTodo = { seleccion.elegirTodos(ordenadas.map { claveCancion(it) }) },
                onAnadirALista = onAnadirALista,
                // En una lista el botón rojo quita de la lista; en un álbum borra los archivos
                onEliminar = if (subtituloLista == null) ({ eliminar(elegidas()) })
                else onQuitarDeLista?.let { quitar -> { quitar(elegidas()); seleccion.salir() } },
                etiquetaEliminar = if (subtituloLista == null) null else { n -> "Quitar $n de la lista" },
                onIrAlAlbum = irAlAlbumDeLaSeleccion(seleccion, ::elegidas) { irAlAlbum(it) }.takeIf { subtituloLista != null },
                onEcualizar = ecualizarLaSeleccion(seleccion, ::elegidas),
                dependeDe = arrayOf(ordenadas)
            )
        }
    }
}

@Composable
private fun InsigniaDeAlbum(@DrawableRes icono: Int, texto: String) {
    val color = MaterialTheme.colorScheme.onSecondaryContainer
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
            .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 5.dp)
    ) {
        Icon(painterResource(icono), null, tint = color, modifier = Modifier.size(16.dp))
        Text(texto, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
}

// La misma que la portada del reproductor
private const val PROPORCION_VIDEO = 0.80f

// «Disco 2», «Lado B»: chico y a la derecha, para no competir con las pistas
@Composable
private fun SeparadorDeDisco(titulo: String, @DrawableRes icono: Int, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.End),
        modifier = modifier.fillMaxWidth().padding(end = 12.dp).semantics(mergeDescendants = true) { heading() }
    ) {
        Icon(painterResource(icono), contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Text(titulo, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
    }
}

@Composable
internal fun BotonCirculoAlbum(@DrawableRes icono: Int, descripcion: String, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        shape = CircleShape,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        modifier = Modifier.size(44.dp)
    ) {
        Icon(painterResource(icono), contentDescription = descripcion, modifier = Modifier.size(22.dp))
    }
}

// Menú (⋯) del álbum: ordenar, reproducir siguiente, agregar a la fila y a una lista.
// Los íconos toman el color de la portada (colorScheme.primary de esta pantalla).
@Composable
private fun MenuAlbum(
    abierto: Boolean,
    onCerrar: () -> Unit,
    orden: OrdenPistas,
    onOrden: (OrdenPistas) -> Unit,
    onReproducirSiguiente: () -> Unit,
    onAgregarAFila: () -> Unit,
    onAnadirALista: (() -> Unit)?,
    onEditar: (() -> Unit)? = null,
    onExportar: (() -> Unit)? = null,
    onOtroTelefono: (() -> Unit)? = null,
    onPedirOrden: (() -> Unit)? = null,
    // Cómo se llama y qué abre
    ecualizador: Pair<String, () -> Unit>? = null
) {
    var eligiendoOrden by remember { mutableStateOf(false) }
    LaunchedEffect(abierto) { if (!abierto) eligiendoOrden = false }

    MenuFlotante(abierto, onCerrar) {
        AnimatedContent(
            targetState = eligiendoOrden,
            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(100)) },
            label = "menuAlbum"
        ) { ordenando ->
            Column(Modifier.width(260.dp)) {
                if (ordenando) {
                    OrdenPistas.entries.forEach { o ->
                        ItemMenuFlotante(
                            texto = o.titulo,
                            icono = if (o == orden) R.drawable.ic_check else null
                        ) {
                            onOrden(o)
                            onCerrar()
                        }
                    }
                } else {
                    ItemMenuFlotante("Ordenar canciones", R.drawable.ic_sort) {
                        if (onPedirOrden != null) { onPedirOrden(); onCerrar() } else eligiendoOrden = true
                    }
                    SeparadorMenu()
                    ItemMenuFlotante("Reproducir siguiente", R.drawable.ic_play_next) {
                        onReproducirSiguiente(); onCerrar()
                    }
                    ItemMenuFlotante("Agregar a la fila", R.drawable.ic_queue_add) {
                        onAgregarAFila(); onCerrar()
                    }
                    if (onAnadirALista != null) {
                        SeparadorMenu()
                        ItemMenuFlotante("Agregar a la lista", R.drawable.ic_playlist_add) {
                            onAnadirALista(); onCerrar()
                        }
                    }
                    if (ecualizador != null) {
                        SeparadorMenu()
                        ItemMenuFlotante(ecualizador.first, R.drawable.ic_equalizer) {
                            ecualizador.second(); onCerrar()
                        }
                    }
                    if (onOtroTelefono != null) {
                        SeparadorMenu()
                        ItemMenuFlotante("Enviar o guardar", R.drawable.ic_conectar) {
                            onOtroTelefono(); onCerrar()
                        }
                    }
                    if (onExportar != null) {
                        SeparadorMenu()
                        ItemMenuFlotante("Exportar como .m3u8", R.drawable.ic_file_upload) {
                            onExportar(); onCerrar()
                        }
                    }
                    if (onEditar != null) {
                        SeparadorMenu()
                        ItemMenuFlotante("Editar lista", R.drawable.ic_edit) {
                            onEditar(); onCerrar()
                        }
                    }
                }
            }
        }
    }
}

// Una pista: número (o ecualizador si está sonando), título + duración, artistas y botón de play.
@Composable
private fun FilaPistaAlbum(
    numero: Int,
    colorFila: Color,
    cancion: Cancion,
    posicion: Int,
    total: Int,
    onClick: () -> Unit,
    onMantener: () -> Unit,
    onAlternar: () -> Unit,
    seleccionado: Boolean = false
) {
    val estado = LocalEstadoReproductor.current
    val suena = estado?.idActual == cancion.id

    val forma = formaDeFila(suena, posicion, total)
    val interaccion = remember { MutableInteractionSource() }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .tocable(interaccion, onClick = onClick, onLongClick = onMantener, escalaPresion = 0.97f)
            .ondaEn(interaccion, forma)
            .background(fondoDeFila(suena, seleccionado, colorFila), forma)
            .padding(start = 18.dp, end = 12.dp, top = 14.dp, bottom = 14.dp)
    ) {
        Box(Modifier.width(30.dp), contentAlignment = Alignment.Center) {
            if (!seleccionado) {
                Text(
                    "$numero",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (suena) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            MarcaSeleccion(seleccionado)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                cancion.titulo,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (suena) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                cancion.artista,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        // Duración centrada verticalmente, justo antes del botón. Números tabulares
        // ("tnum") para que todas queden alineadas en una columna exacta.
        // En el álbum la «E» va al final, junto al tiempo (a su izquierda: así las
        // duraciones siguen alineadas en su columna)
        if (rememberExplicito(cancion)) {
            EtiquetaExplicito(if (suena) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (cancion.duracionMs > 0) {
            Spacer(Modifier.width(8.dp))
            Text(
                textoDuracion(cancion.duracionMs),
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = if (suena) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(12.dp))
        BotonDePista(suena, estado?.reproduciendo == true, onReproducir = onClick, onAlternar = onAlternar)
    }
}

// Fondo del álbum: la misma portada, agrandada 1.25× (para que no se vean bordes
// oscuros en las esquinas) y muy desenfocada, con un degradado encima que pasa de
// ~30 % de oscuridad arriba a la superficie de la lista abajo.
@Composable
internal fun FondoAlbumDesenfocado(idPortada: Long?, superficie: Color, respaldo: androidx.compose.ui.graphics.ImageBitmap? = null, conMovimiento: Boolean = false) {
    if (!PreferenciasVisuales.fondoConPortada) {
        Box(Modifier.fillMaxSize().background(superficie))
        return
    }
    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .background(superficie)
    ) {
        // Portada en baja resolución (80 px) desenfocada: ligera para la GPU
        PortadaDesenfocada(
            idPortada,
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.75f),
            respaldo = respaldo,
            conMovimiento = conMovimiento
        )
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.28f),
                        // De día la letra es oscura: con una portada oscura, al subir la lista el nombre quedaba sobre lo oscuro y no se leía
                        if (superficie.luminance() > 0.5f) 0.16f to superficie.copy(alpha = 0.64f) else 0.30f to superficie.copy(alpha = 0.35f),
                        0.55f to superficie.copy(alpha = 0.80f),
                        0.72f to superficie.copy(alpha = 0.97f),
                        1f to superficie
                    )
                )
        )
    }
}

// ---------- Utilidades ----------

fun textoDuracion(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

fun textoDuracionTotal(ms: Long): String {
    val min = ((ms + 30_000) / 60_000).toInt()
    return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
}
