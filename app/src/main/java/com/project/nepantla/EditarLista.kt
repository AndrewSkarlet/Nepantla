package com.project.nepantla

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
            val limites = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, limites) }
            var muestra = 1
            while (limites.outWidth / (muestra * 2) >= 1024 && limites.outHeight / (muestra * 2) >= 1024) muestra *= 2
            val mapa = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = muestra })
            } ?: return@withContext false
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
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background.copy(alpha = 1f)) {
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
    val elegirImagen = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) { imagenNueva = uri; quitarImagen = false }
    }
    val propia = rememberPortadaLista(nombre)
    val vista by produceState<ImageBitmap?>(null, imagenNueva, quitarImagen, propia) {
        value = when {
            imagenNueva != null -> withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(imagenNueva!!)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 }) }
                }.getOrNull()?.asImageBitmap()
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
            }
            colecciones.fijarLista(nuevo, ids.toList())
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
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)
            ) {
                BotonBurbuja(icono = R.drawable.ic_back, descripcion = "Cancelar", onClick = cerrar)
                Spacer(Modifier.width(14.dp))
                Text("Editar lista", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Button(onClick = ::guardar) { Text("Guardar") }
            }
            LazyColumn(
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
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)) {
                        Text("Canciones (${ids.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        FilledTonalButton(onClick = { eligiendo = true }) {
                            Icon(painterResource(R.drawable.ic_add), null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Agregar canciones")
                        }
                    }
                }
                val filas = ids.mapNotNull { id -> porId[id] }
                items(filas, key = { it.id }) { c ->
                    val i = filas.indexOf(c)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(formaEnGrupo(i, filas.size)).background(colorTarjeta()).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
                    ) {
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
    if (eligiendo) {
        SelectorDeCanciones(porId.values.sortedBy { it.titulo.lowercase() }, ids.toSet(), onCerrar = { eligiendo = false }) { elegidas ->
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
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)) {
                BotonBurbuja(icono = R.drawable.ic_back, descripcion = "Cancelar", onClick = cerrar)
                Spacer(Modifier.width(14.dp))
                Text("Agregar canciones", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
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
