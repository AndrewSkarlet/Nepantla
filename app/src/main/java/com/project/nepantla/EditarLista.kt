package com.project.nepantla

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.luminance
import kotlinx.coroutines.launch
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// ---------- Imagen propia de una lista ----------

object PortadasListas {
    // Cambia al guardar o quitar una imagen (las pantallas vuelven a leerla)
    var version by mutableIntStateOf(0)
        private set

    private fun archivo(context: Context, nombre: String): File {
        val carpeta = File(context.filesDir, "listas").apply { mkdirs() }
        val clave = Base64.encodeToString(nombre.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return File(carpeta, "$clave.jpg")
    }

    fun cargar(context: Context, nombre: String): ImageBitmap? =
        archivo(context, nombre).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() }

    suspend fun guardar(context: Context, nombre: String, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val mapa = leerImagenOrientada(context, uri, 1024) ?: return@withContext false
            archivo(context, nombre).outputStream().use { mapa.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            version++
            true
        } catch (e: Exception) {
            false
        }
    }

    fun renombrar(context: Context, viejo: String, nuevo: String) {
        val origen = archivo(context, viejo)
        if (origen.exists()) origen.renameTo(archivo(context, nuevo))
        version++
    }

    fun borrar(context: Context, nombre: String) {
        archivo(context, nombre).delete()
        version++
    }
}

@Composable
fun rememberPortadaLista(nombre: String): ImageBitmap? {
    val context = LocalContext.current
    val imagen by produceState<ImageBitmap?>(null, nombre, PortadasListas.version) {
        value = withContext(Dispatchers.IO) { PortadasListas.cargar(context, nombre) }
    }
    return imagen
}

// ---------- Pantalla completa que entra desde la derecha (como el ecualizador) ----------

@Composable
fun PantallaCompleta(onCerrar: () -> Unit, contenido: @Composable (cerrar: () -> Unit) -> Unit) {
    val visible = remember { MutableTransitionState(false).apply { targetState = true } }
    val cerrar = { visible.targetState = false }
    LaunchedEffect(visible.currentState, visible.isIdle) {
        if (visible.isIdle && !visible.currentState && !visible.targetState) onCerrar()
    }
    Dialog(onDismissRequest = cerrar, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BarrasDeHoja(ajustarBordes = false)
        (androidx.compose.ui.platform.LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        AnimatedVisibility(
            visibleState = visible,
            enter = slideInHorizontally { it },
            exit = slideOutHorizontally { it }
        ) {
            // El mismo fondo que el resto de la app: la portada de lo que suena, difuminada
            val base = LocalFondoBase.current ?: MaterialTheme.colorScheme.background.copy(alpha = 1f)
            val estado = LocalEstadoReproductor.current
            Box(Modifier.fillMaxSize().background(base)) {
                FondoDifuminado(estado?.let { it.idPortada ?: it.idActual }, base, base.luminance() < 0.5f)
                contenido(cerrar)
            }
        }
    }
}

// ---------- Editar una lista: nombre, imagen y canciones ----------

@Composable
fun EditarLista(
    nombre: String,
    porId: Map<Long, Cancion>,
    colecciones: Colecciones,
    onRenombrada: (String) -> Unit,
    onCerrar: () -> Unit
) {
    val context = LocalContext.current
    var titulo by remember { mutableStateOf(nombre) }
    val ids: SnapshotStateList<Long> = remember { (colecciones.listas[nombre] ?: emptyList()).toMutableStateList() }
    var imagenNueva by remember { mutableStateOf<Uri?>(null) }
    var quitarImagen by remember { mutableStateOf(false) }
    var eligiendo by remember { mutableStateOf(false) }
    var orden by remember { mutableStateOf(colecciones.orden(nombre)) }
    var eligiendoOrden by remember { mutableStateOf(false) }
    // Simple o Avanzada, y el ecualizador de la lista. `eq`: null hasta leerlo; hasta entonces no se toca al guardar
    val eq = rememberEqDeListas()
    val eqGuardado = eq?.de(nombre)?.id
    var avanzadaElegida by remember { mutableStateOf<Boolean?>(null) }
    val avanzada = avanzadaElegida ?: esPersonalizada(nombre in colecciones.avanzadas, eqGuardado != null)
    var eligiendoEq by remember { mutableStateOf(false) }
    // Velocidad, cambio de canción y volumen parejo propios: se quedan al guardar la lista
    var sonido by remember { mutableStateOf(colecciones.sonido(nombre)) }
    val veces = remember { Historial.veces(context) }
    val recientes = remember { Historial.recientes(context) }
    val extras by produceState(emptyMap<Long, ExtrasCancion>(), orden, ids.size) {
        value = if (orden.necesitaExtras) leerExtras(context, ids.toList()) else emptyMap()
    }
    val estadoLista = rememberLazyListState()
    val alcance = rememberCoroutineScope()
    var arrastrada by remember { mutableStateOf<Long?>(null) }
    var desplazamiento by remember { mutableFloatStateOf(0f) }
    val manual = orden == CriterioOrden.PERSONALIZADO
    val elegirImagen = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) { imagenNueva = uri; quitarImagen = false }
    }
    val propia = rememberPortadaLista(nombre)
    val vista by produceState<ImageBitmap?>(null, imagenNueva, quitarImagen, propia) {
        value = when {
            imagenNueva != null -> withContext(Dispatchers.IO) {
                runCatching { leerImagenOrientada(context, imagenNueva!!, 512) }.getOrNull()?.asImageBitmap()
            }
            quitarImagen -> null
            else -> propia
        }
    }

    PantallaCompleta(onCerrar = onCerrar) { cerrar ->
        fun guardar() {
            val nuevo = titulo.trim()
            if (nuevo.isEmpty()) { Toast.makeText(context, "Escribe un nombre", Toast.LENGTH_SHORT).show(); return }
            if (nuevo != nombre && nuevo in colecciones.listas) {
                Toast.makeText(context, "Ya existe una lista con ese nombre", Toast.LENGTH_SHORT).show(); return
            }
            if (nuevo != nombre) {
                colecciones.renombrarLista(nombre, nuevo)
                PortadasListas.renombrar(context, nombre, nuevo)
                PlaylistsEnCola.renombrada(context, nombre, nuevo) // 0.16.0 #4D: cola y EQ de la playlist
            }
            colecciones.fijarLista(nuevo, ids.toList())
            colecciones.fijarOrden(nuevo, orden)
            colecciones.fijarAvanzada(nuevo, avanzada)
            colecciones.fijarSonido(nuevo, sonidoAlGuardar(avanzada, sonido))
            val eqNuevo = eqAlGuardar(avanzada, eqGuardado)
            if (eq != null && eqNuevo != eqGuardado) {
                // Después del cambio de nombre, que va por el mismo hilo
                val app = context.applicationContext
                AlmacenEq.enSegundoPlano { AlmacenEq.asignaciones(app).fijarPlaylist(nuevo, eqNuevo) }
            }
            if (quitarImagen) PortadasListas.borrar(context, nuevo)
            imagenNueva?.let { uri ->
                // La imagen se guarda en segundo plano; la lista ya quedó guardada
                kotlinx.coroutines.MainScope().launch { PortadasListas.guardar(context, nuevo, uri) }
            }
            if (nuevo != nombre) onRenombrada(nuevo)
            cerrar()
        }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 32.dp, bottom = 8.dp)
            ) {
                BotonBurbuja(icono = R.drawable.ic_back, descripcion = "Cancelar", onClick = cerrar)
                Spacer(Modifier.width(14.dp))
                Text("Editar lista", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Button(onClick = ::guardar) { Text("Guardar") }
            }
            LazyColumn(
                state = estadoLista,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.weight(1f)
            ) {
                item {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                        Box(
                            Modifier
                                .size(168.dp)
                                .clip(RoundedCornerShape(28.dp))
                                .clickable { elegirImagen.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                        ) {
                            val imagen = vista
                            if (imagen != null) {
                                Image(imagen, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Caratula(titulo, tamano = 168.dp, esquinas = 28.dp, rellenar = true, id = ids.firstNotNullOfOrNull { porId[it] }?.id)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { elegirImagen.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                                Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Cambiar imagen")
                            }
                            if (vista != null) TextButton(onClick = { imagenNueva = null; quitarImagen = true }) { Text("Quitar") }
                        }
                    }
                }
                item {
                    OutlinedTextField(
                        value = titulo,
                        onValueChange = { titulo = it.take(40) },
                        label = { Text("Nombre") },
                        singleLine = true,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
                    )
                }
                item {
                    AjustesDeLista(avanzada, { avanzadaElegida = it }, eq?.perfiles?.firstOrNull { it.id == eqGuardado }, sonido, { sonido = it }) { eligiendoEq = true }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)) {
                        Text("Canciones (${ids.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        FilledTonalButton(onClick = { eligiendo = true }) {
                            Icon(painterResource(R.drawable.ic_add), null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Agregar canciones")
                        }
                    }
                }
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(colorTarjeta())
                            .clickable { eligiendoOrden = true }
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        IconoEnContenedor(R.drawable.ic_sort, tamano = 40.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Orden", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                orden.titulo + if (manual) " · arrastra ⠿ para acomodar" else " · ${orden.detalle}",
                                style = MaterialTheme.typography.bodyMedium, maxLines = 2
                            )
                        }
                        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val enLista = ids.mapNotNull { id -> porId[id] }
                val filas = if (manual) enLista else ordenarCanciones(enLista, orden, extras, veces, recientes)

                // Cambia de lugar la canción que se arrastra cuando pasa por encima de otra
                fun reordenar(id: Long) {
                    val info = estadoLista.layoutInfo
                    val actual = info.visibleItemsInfo.firstOrNull { it.key == id } ?: return
                    val centro = actual.offset + actual.size / 2f + desplazamiento
                    val destino = info.visibleItemsInfo.firstOrNull {
                        it.key is Long && it.key != id && centro >= it.offset && centro <= it.offset + it.size
                    }
                    if (destino != null) {
                        val de = ids.indexOf(id)
                        val a = ids.indexOf(destino.key as Long)
                        if (de >= 0 && a >= 0) {
                            val nuevoOffset = if (destino.index > actual.index) destino.offset + destino.size - actual.size else destino.offset
                            desplazamiento += actual.offset - nuevoOffset
                            ids.add(a, ids.removeAt(de))
                        }
                    }
                    // Cerca de un borde, la lista se desplaza sola
                    when {
                        centro < 140f -> alcance.launch { estadoLista.scrollBy(-26f) }
                        centro > info.viewportEndOffset - 140f -> alcance.launch { estadoLista.scrollBy(26f) }
                    }
                }
                items(filas, key = { it.id }) { c ->
                    val i = filas.indexOf(c)
                    val moviendo = arrastrada == c.id
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (moviendo) Modifier.zIndex(2f).graphicsLayer { translationY = desplazamiento; shadowElevation = 24f }
                                else Modifier.animateItem()
                            )
                            .clip(formaEnGrupo(i, filas.size))
                            .background(if (moviendo) MaterialTheme.colorScheme.surfaceContainerHighest else colorTarjeta())
                            .padding(start = if (manual) 2.dp else 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
                    ) {
                        if (manual) {
                            Icon(
                                painterResource(R.drawable.ic_drag), "Arrastrar para acomodar",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(44.dp)
                                    .padding(10.dp)
                                    .pointerInput(c.id) {
                                        detectDragGestures(
                                            onDragStart = { arrastrada = c.id; desplazamiento = 0f },
                                            onDragEnd = { arrastrada = null; desplazamiento = 0f },
                                            onDragCancel = { arrastrada = null; desplazamiento = 0f },
                                            onDrag = { cambio, arrastre ->
                                                cambio.consume()
                                                desplazamiento += arrastre.y
                                                reordenar(c.id)
                                            }
                                        )
                                    }
                            )
                        }
                        Caratula(c.titulo, tamano = 48.dp, esquinas = 12.dp, id = c.id, resolucionMax = 144)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.titulo, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                            Text(c.artista, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { ids.remove(c.id) }) { Icon(painterResource(R.drawable.ic_close), "Quitar de la lista") }
                    }
                }
                if (filas.isEmpty()) {
                    item { Text("Esta lista está vacía.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp)) }
                }
            }
        }
    }
    // Con el nombre guardado: si aquí se escribió otro, el EQ la sigue al guardar
    if (eligiendoEq) PantallaEqCompleta(DestinoEq.lista(nombre)) { eligiendoEq = false }
    if (eligiendoOrden) {
        HojaOrdenLista(actual = orden, subtitulo = titulo.ifBlank { nombre }, onElegir = { orden = it }, onCerrar = { eligiendoOrden = false })
    }
    if (eligiendo) {
        // Toda la biblioteca por título: una vez por biblioteca, no en cada recomposición
        val todas = remember(porId) { porId.values.sortedBy { it.titulo.lowercase() } }
        SelectorDeCanciones(todas, ids.toSet(), onCerrar = { eligiendo = false }) { elegidas ->
            ids.retainAll(elegidas.toSet())
            ids.addAll(elegidas.filter { it !in ids })
        }
    }
}

// Todas las canciones con casillas, con búsqueda
@Composable
private fun SelectorDeCanciones(
    canciones: List<Cancion>,
    iniciales: Set<Long>,
    onCerrar: () -> Unit,
    onListo: (List<Long>) -> Unit
) {
    var consulta by remember { mutableStateOf("") }
    val marcadas = remember { iniciales.toMutableStateList() }
    val visibles = remember(consulta, canciones) {
        if (consulta.isBlank()) canciones
        else canciones.filter { listOf(it.titulo, it.artista, it.album).any { t -> t.contains(consulta.trim(), ignoreCase = true) } }
    }
    PantallaCompleta(onCerrar = onCerrar) { cerrar ->
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 32.dp, bottom = 8.dp)) {
                BotonBurbuja(icono = R.drawable.ic_back, descripcion = "Cancelar", onClick = cerrar)
                Spacer(Modifier.width(14.dp))
                Text("Agregar canciones", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Button(onClick = { onListo(marcadas.toList()); cerrar() }) { Text("Listo (${marcadas.size})") }
            }
            OutlinedTextField(
                value = consulta,
                onValueChange = { consulta = it },
                placeholder = { Text("Buscar canción, artista o álbum") },
                singleLine = true,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            )
            LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                items(visibles, key = { it.id }) { c ->
                    val activa = c.id in marcadas
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(colorTarjeta())
                            .clickable { if (activa) marcadas.remove(c.id) else marcadas.add(c.id) }
                            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
                    ) {
                        Caratula(c.titulo, tamano = 48.dp, esquinas = 12.dp, id = c.id, resolucionMax = 144)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.titulo, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                            Text(c.artista, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Checkbox(checked = activa, onCheckedChange = { if (it) marcadas.add(c.id) else marcadas.remove(c.id) })
                    }
                }
            }
        }
    }
}
