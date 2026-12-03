package com.project.nepantla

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
    onMantener: (Cancion) -> Unit,
    onAnadirALista: (List<Cancion>) -> Unit
) {
    val context = LocalContext.current
    var orden by rememberSaveable { mutableStateOf(OrdenPistas.PISTA) }
    val ordenadas = remember(pistas, orden) {
        when (orden) {
            OrdenPistas.PISTA -> pistas.sortedWith(
                compareBy<Cancion> { if (it.pista > 0) it.pista else Int.MAX_VALUE }.thenBy { it.titulo.lowercase() }
            )
            OrdenPistas.TITULO -> pistas.sortedBy { it.titulo.lowercase() }
            OrdenPistas.DURACION -> pistas.sortedBy { it.duracionMs }
        }
    }
    val primera = pistas.firstOrNull()
    val artista = remember(pistas) { pistas.map { it.artista }.distinct().let { if (it.size == 1) it[0] else it.first() } }

    // ----- Colores del álbum -----
    val base = MaterialTheme.colorScheme
    val oscuro = base.onSurface.luminance() > 0.5f
    val semilla = rememberSemillaPortada(primera?.id)
    val esquema = remember(semilla, base, oscuro) {
        semilla?.let { esquemaDesdeSemilla(it, base, oscuro) } ?: base
    }
    val fondo = if (oscuro) Color(0xFF0B0B0D) else Color(0xFFF6F5F7)
    // Color de la portada un poco más vivo, para que la zona de arriba se distinga
    // claramente del panel oscuro donde empieza la lista de canciones
    val vivo = remember(semilla, esquema) { semilla?.let { esquema.primaryContainer } ?: base.primaryContainer }
    val brillo = (semilla ?: base.primary).copy(alpha = if (oscuro) 0.85f else 0.5f)

    // ----- Calidad del audio (de la primera pista) -----
    val calidad by produceState<String?>(initialValue = null, primera?.id) {
        value = primera?.let { calidadDeAudio(context, it) }
    }

    MaterialTheme(colorScheme = esquema) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(fondo)
                    // Base teñida con el color de la portada en toda la parte de arriba
                    drawRect(
                        Brush.verticalGradient(
                            0f to vivo,
                            0.62f to vivo.copy(alpha = 0.75f),
                            1f to fondo
                        )
                    )
                    // Resplandor más vivo detrás de la portada
                    drawRect(
                        Brush.radialGradient(
                            colors = listOf(brillo, Color.Transparent),
                            center = Offset(size.width * 0.5f, size.height * 0.22f),
                            radius = size.width * 0.95f
                        )
                    )
                }
        ) {
            LazyColumn(
                contentPadding = PaddingValues(bottom = EspacioFinal),
                modifier = Modifier.fillMaxSize()
            ) {
                // ----- Encabezado -----
                item(key = "encabezado") {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 76.dp, start = 24.dp, end = 24.dp)
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(0.72f)
                                .aspectRatio(1f)
                                .shadow(18.dp, RoundedCornerShape(36.dp))
                        ) {
                            Caratula(album, tamano = 280.dp, esquinas = 36.dp, rellenar = true, id = primera?.id)
                        }
                        Spacer(Modifier.height(22.dp))
                        Text(
                            album,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            artista,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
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
                        Row(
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
                        Spacer(Modifier.height(28.dp))
                    }
                }

                // ----- Panel de pistas -----
                item(key = "panelArriba") {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                            .shadow(16.dp, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp))
                            .background(fondo, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp))
                    )
                }
                itemsIndexed(ordenadas, key = { _, c -> c.id }) { i, c ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(fondo)
                            .padding(horizontal = 14.dp, vertical = 1.5.dp)
                    ) {
                        FilaPistaAlbum(
                            numero = if (orden == OrdenPistas.PISTA && c.pista > 0) c.pista else i + 1,
                            cancion = c,
                            posicion = i,
                            total = ordenadas.size,
                            onClick = { acciones.reproducir(ordenadas, i) },
                            onMantener = { onMantener(c) },
                            onAlternar = acciones.alternar
                        )
                    }
                }
            }

            // ----- Barra superior flotante -----
            var menuAbierto by remember { mutableStateOf(false) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                BotonCirculoAlbum(R.drawable.ic_back, "Atrás", onAtras)
                Spacer(Modifier.weight(1f))
                BotonCirculoAlbum(R.drawable.ic_share, "Compartir") {
                    val texto = "Escuchando \"$album\" de $artista en Nepantla 🎧"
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
                            Toast.makeText(context, "Se reproducirá después de la canción actual", Toast.LENGTH_SHORT).show()
                        },
                        onAgregarAFila = {
                            acciones.agregarAFila(ordenadas)
                            Toast.makeText(context, "Agregado a la fila", Toast.LENGTH_SHORT).show()
                        },
                        onAnadirALista = { onAnadirALista(ordenadas) }
                    )
                }
            }
        }
    }
}

@Composable
private fun BotonCirculoAlbum(@DrawableRes icono: Int, descripcion: String, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        shape = CircleShape,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        modifier = Modifier.size(52.dp)
    ) {
        Icon(painterResource(icono), contentDescription = descripcion, modifier = Modifier.size(24.dp))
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
    onAnadirALista: () -> Unit
) {
    var eligiendoOrden by remember { mutableStateOf(false) }
    LaunchedEffect(abierto) { if (!abierto) eligiendoOrden = false }

    DropdownMenu(
        expanded = abierto,
        onDismissRequest = onCerrar,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        offset = DpOffset(0.dp, 8.dp)
    ) {
        AnimatedContent(
            targetState = eligiendoOrden,
            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(100)) },
            label = "menuAlbum"
        ) { ordenando ->
            Column(Modifier.width(260.dp)) {
                if (ordenando) {
                    OrdenPistas.entries.forEach { o ->
                        ItemMenuAlbum(
                            texto = o.titulo,
                            icono = if (o == orden) R.drawable.ic_check else null
                        ) {
                            onOrden(o)
                            onCerrar()
                        }
                    }
                } else {
                    ItemMenuAlbum("Ordenar canciones", R.drawable.ic_sort) { eligiendoOrden = true }
                    HorizontalDivider(Modifier.padding(horizontal = 8.dp))
                    ItemMenuAlbum("Reproducir siguiente", R.drawable.ic_play_next) {
                        onReproducirSiguiente(); onCerrar()
                    }
                    ItemMenuAlbum("Agregar a la fila", R.drawable.ic_queue_add) {
                        onAgregarAFila(); onCerrar()
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 8.dp))
                    ItemMenuAlbum("Añadir a la lista", R.drawable.ic_playlist_add) {
                        onAnadirALista(); onCerrar()
                    }
                }
            }
        }
    }
}

@Composable
private fun ItemMenuAlbum(texto: String, @DrawableRes icono: Int?, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(texto, style = MaterialTheme.typography.titleMedium) },
        leadingIcon = {
            if (icono != null) {
                Icon(painterResource(icono), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            } else {
                Spacer(Modifier.size(24.dp))
            }
        },
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp)
    )
}

// Una pista: número (o ecualizador si está sonando), título + duración, artistas y botón de play.
@Composable
private fun FilaPistaAlbum(
    numero: Int,
    cancion: Cancion,
    posicion: Int,
    total: Int,
    onClick: () -> Unit,
    onMantener: () -> Unit,
    onAlternar: () -> Unit
) {
    val grande = 28.dp
    val chica = 6.dp
    val forma = RoundedCornerShape(
        topStart = if (posicion == 0) grande else chica,
        topEnd = if (posicion == 0) grande else chica,
        bottomStart = if (posicion == total - 1) grande else chica,
        bottomEnd = if (posicion == total - 1) grande else chica
    )
    val estado = LocalEstadoReproductor.current
    val suena = estado?.idActual == cancion.id
    val interaccion = remember { MutableInteractionSource() }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .tocable(interaccion, onClick = onClick, onLongClick = onMantener, escalaPresion = 0.97f)
            .ondaEn(interaccion, forma)
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 1f), forma)
            .padding(start = 18.dp, end = 12.dp, top = 14.dp, bottom = 14.dp)
    ) {
        Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
            Text(
                "$numero",
                style = MaterialTheme.typography.titleMedium,
                color = if (suena) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    cancion.titulo,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (suena) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (cancion.duracionMs > 0) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        textoDuracion(cancion.duracionMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                cancion.artista,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        // El botón de play se convierte en píldora con barritas que bailan
        // cuando esta pista es la que suena (tocarla pausa / reanuda)
        val anchoBoton by animateDpAsState(
            targetValue = if (suena) 78.dp else 52.dp,
            animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow),
            label = "anchoBotonPista"
        )
        val colorBoton by animateColorAsState(
            if (suena) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
            label = "colorBotonPista"
        )
        val colorIcono by animateColorAsState(
            if (suena) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
            label = "colorIconoPista"
        )
        FilledTonalIconButton(
            onClick = { if (suena) onAlternar() else onClick() },
            shape = CircleShape,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = colorBoton,
                contentColor = colorIcono
            ),
            modifier = Modifier
                .width(anchoBoton)
                .height(52.dp)
        ) {
            AnimatedContent(
                targetState = suena,
                transitionSpec = {
                    (scaleIn(spring(dampingRatio = 0.55f)) + fadeIn()) togetherWith (scaleOut() + fadeOut())
                },
                label = "iconoPista"
            ) { sonando ->
                if (sonando) {
                    BarrasEcualizador(
                        animando = estado?.reproduciendo == true,
                        color = colorIcono,
                        modifier = Modifier.size(22.dp)
                    )
                } else {
                    Icon(painterResource(R.drawable.ic_play), contentDescription = "Reproducir", modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

// Lista de tus playlists para mandar ahí todo el álbum
@Composable
fun DialogoAnadirALista(
    colecciones: Colecciones,
    onElegir: (String) -> Unit,
    onNueva: () -> Unit,
    onCerrar: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { Text("Añadir a la lista") },
        text = {
            Column {
                colecciones.listas.keys.sortedBy { it.lowercase() }.forEach { nombre ->
                    OpcionMenu(nombre, R.drawable.ic_playlist) { onElegir(nombre) }
                }
                OpcionMenu("Nueva lista…", R.drawable.ic_add, onClick = onNueva)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onCerrar) { Text("Cancelar") } }
    )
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

// "24-bit/48kHz", "44.1kHz" o null si Android no lo sabe (necesita Android 12+)
private suspend fun calidadDeAudio(context: android.content.Context, cancion: Cancion): String? =
    withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 31) return@withContext null
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, cancion.uri)
            val tasa = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull()
            val bits = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull()
            if (tasa == null || tasa <= 0) return@withContext null
            val khz = if (tasa % 1000 == 0) "${tasa / 1000}" else String.format(java.util.Locale.US, "%.1f", tasa / 1000f)
            if (bits != null && bits > 0) "$bits-bit/${khz}kHz" else "${khz}kHz"
        } catch (e: Exception) {
            null
        } finally {
            mmr.release()
        }
    }
