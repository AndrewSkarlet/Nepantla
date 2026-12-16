package com.project.nepantla

import androidx.compose.foundation.shape.RoundedCornerShape
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// ---------- Perfil del usuario ----------
//
// Nombre y foto guardados en el teléfono (la foto se copia a la carpeta privada
// de la app, reducida a 512 px, así no depende de que el archivo original exista).
object PerfilUsuario {
    var nombre by mutableStateOf("AndrewDev")
        private set
    // Cambia cada vez que se guarda una foto nueva (para volver a cargarla)
    var versionFoto by mutableIntStateOf(0)
        private set

    private const val ARCHIVO_FOTO = "perfil.jpg"

    fun iniciar(context: Context) {
        nombre = context.getSharedPreferences("nepantla_ajustes", Context.MODE_PRIVATE)
            .getString("perfilNombre", "AndrewDev") ?: "AndrewDev"
    }

    fun cambiarNombre(context: Context, nuevo: String) {
        val limpio = nuevo.trim().ifEmpty { "AndrewDev" }
        nombre = limpio
        context.getSharedPreferences("nepantla_ajustes", Context.MODE_PRIVATE)
            .edit().putString("perfilNombre", limpio).apply()
    }

    fun archivoFoto(context: Context) = File(context.filesDir, ARCHIVO_FOTO)

    suspend fun guardarFoto(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val bmp = leerImagenOrientada(context, uri, 512) ?: return@withContext false
            archivoFoto(context).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            withContext(Dispatchers.Main) { versionFoto++ }
            true
        } catch (e: Exception) {
            false
        }
    }

    fun quitarFoto(context: Context) {
        archivoFoto(context).delete()
        versionFoto++
    }
}

// Galleta de 6 lados (Material 3 Expressive) para la foto de perfil
internal val FormaGalleta6: Shape by lazy {
    FormaPoligono(
        RoundedPolygon.star(
            numVerticesPerRadius = 6,
            innerRadius = 0.8f,
            rounding = CornerRounding(0.5f),
            innerRounding = CornerRounding(0.5f)
        ).normalized()
    )
}

// Foto de perfil con forma de galleta; sin foto, la inicial del nombre
@Composable
fun AvatarPerfil(tamano: Dp, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val context = LocalContext.current
    val foto by produceState<ImageBitmap?>(initialValue = null, PerfilUsuario.versionFoto) {
        value = withContext(Dispatchers.IO) {
            val archivo = PerfilUsuario.archivoFoto(context)
            if (archivo.exists()) BitmapFactory.decodeFile(archivo.path)?.asImageBitmap() else null
        }
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(tamano)
            .clip(FormaGalleta6)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        val img = foto
        if (img != null) {
            Image(img, contentDescription = "Foto de perfil", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Text(
                PerfilUsuario.nombre.take(1).uppercase(),
                fontSize = (tamano.value * 0.42f).sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

@Composable
fun PantallaPerfil(
    canciones: List<Cancion>,
    colecciones: Colecciones,
    onAtras: () -> Unit
) {
    val context = LocalContext.current
    val foco = LocalFocusManager.current
    AtrasEnPestana(onBack = onAtras)
    // Guardable: lo escrito y aún no confirmado sigue ahí al volver a la pestaña
    var nombre by rememberSaveable { mutableStateOf(PerfilUsuario.nombre) }
    var guardandoFoto by remember { mutableStateOf<Uri?>(null) }
    val elegirFoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        guardandoFoto = uri
    }
    LaunchedEffect(guardandoFoto) {
        guardandoFoto?.let {
            if (!PerfilUsuario.guardarFoto(context, it)) {
                Toast.makeText(context, "No se pudo usar esa imagen", Toast.LENGTH_SHORT).show()
            }
            guardandoFoto = null
        }
    }
    // Artistas con la misma agrupación que la biblioteca (una variante de mayúsculas no cuenta doble)
    val contextoPerfil = LocalContext.current
    val almacenMbPerfil = remember { EnriquecimientoArtistas.almacen(contextoPerfil) }
    val versionMbPerfil by almacenMbPerfil.version.collectAsState()
    val firmaMbPerfil = remember(versionMbPerfil) { EnriquecimientoArtistas.firma(contextoPerfil) }
    val artistasDeLaBiblioteca = remember(canciones, firmaMbPerfil) {
        EnriquecimientoArtistas.agrupar(contextoPerfil, canciones, agruparAlbumes(canciones)).artistas.size
    }
    val estadisticas = remember(canciones, artistasDeLaBiblioteca, colecciones.listas.size) {
        listOf(
            "Canciones" to canciones.size,
            "Álbumes" to canciones.map { it.identidadAlbum }.distinct().size,
            "Artistas" to artistasDeLaBiblioteca,
            "Favoritas" to canciones.count { colecciones.esFavorito(it.id) },
            "Listas" to colecciones.listas.size
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = EspacioFinal)
    ) {
        // Encabezado igual al de las páginas de Ajustes
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.statusBarsPadding().padding(top = 24.dp, bottom = 8.dp)) {
            BotonBurbuja(icono = R.drawable.ic_back, descripcion = "Atrás", onClick = onAtras)
            Spacer(Modifier.width(14.dp))
            Text("Perfil", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))

        // Foto + botones
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            AvatarPerfil(140.dp, onClick = { elegirFoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = { elegirFoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Cambiar foto")
                }
                val hayFoto = remember(PerfilUsuario.versionFoto) { PerfilUsuario.archivoFoto(context).exists() }
                if (hayFoto) {
                    FilledTonalButton(onClick = { PerfilUsuario.quitarFoto(context) }) {
                        Icon(painterResource(R.drawable.ic_close), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Quitar")
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = nombre,
            onValueChange = { nombre = it.take(30) },
            label = { Text("Nombre") },
            singleLine = true,
            shape = CircleShape,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                PerfilUsuario.cambiarNombre(context, nombre)
                foco.clearFocus()
            }),
            trailingIcon = {
                if (nombre.trim() != PerfilUsuario.nombre) {
                    FilledIconButton(
                        onClick = {
                            PerfilUsuario.cambiarNombre(context, nombre)
                            foco.clearFocus()
                        },
                        modifier = Modifier.padding(end = 6.dp)
                    ) { Icon(painterResource(R.drawable.ic_check), "Guardar nombre") }
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(24.dp))
        ResumenDeEscucha(canciones)

        Spacer(Modifier.height(24.dp))
        Text(
            "Tu biblioteca",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 4.dp, bottom = 10.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            estadisticas.forEachIndexed { i, (etiqueta, valor) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(formaEnGrupo(i, estadisticas.size))
                        .background(colorTarjeta())
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                ) {
                    Text(etiqueta, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text("$valor", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

// ---------- Resumen de escucha (como el «rewind» de fin de mes) ----------

@Composable
private fun ResumenDeEscucha(canciones: List<Cancion>) {
    val context = LocalContext.current
    var periodo by rememberSaveable { mutableIntStateOf(0) }
    val datos = remember(periodo) {
        when (periodo) {
            0 -> Historial.delMes(context, Historial.mes())
            1 -> Historial.delMes(context, Historial.mes(1))
            else -> Historial.total(context)
        }
    }
    val porId = remember(canciones) { canciones.associateBy { it.id } }
    val oidas = datos.entries.mapNotNull { (id, e) -> porId[id]?.let { it to e } }
        .sortedWith(compareByDescending<Pair<Cancion, Escucha>> { it.second.veces }.thenByDescending { it.second.segundos })
    val minutos = datos.values.sumOf { it.segundos } / 60
    val reproducciones = datos.values.sumOf { it.veces }
    fun veces(n: Int) = if (n == 1) "1 vez" else "$n veces"
    val artistas = oidas.groupBy { it.first.artista }.map { (nombre, l) -> nombre to l.sumOf { it.second.veces } }
        .sortedByDescending { it.second }.take(5)
    val album = oidas.groupBy { it.first.identidadAlbum }.values.maxByOrNull { l -> l.sumOf { it.second.veces } }

    Text(
        "Tu resumen",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 4.dp, bottom = 10.dp)
    )
    GrupoConectado(listOf("Este mes", "Mes pasado", "Todo"), periodo, { periodo = it }, Modifier.padding(bottom = 10.dp))
    if (datos.isEmpty()) {
        Text(
            "Aún no hay escuchas en este periodo. Se cuentan desde esta versión de la app.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
        )
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("$minutos" to "minutos", "$reproducciones" to "reproducciones", "${oidas.size}" to "canciones").forEach { (cifra, rotulo) ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer).padding(vertical = 16.dp)
            ) {
                val color = MaterialTheme.colorScheme.onPrimaryContainer
                Text(cifra, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = color, maxLines = 1)
                Text(rotulo, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1)
            }
        }
    }
    GrupoResumen("Tus canciones", oidas.take(5).map { it.first.titulo to veces(it.second.veces) })
    GrupoResumen("Tus artistas", artistas.map { it.first to veces(it.second) })
    album?.let { l -> GrupoResumen("Tu álbum", listOf(l.first().first.album to veces(l.sumOf { it.second.veces }))) }
}

@Composable
private fun GrupoResumen(titulo: String, filas: List<Pair<String, String>>) {
    if (filas.isEmpty()) return
    Text(
        titulo,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 8.dp)
    )
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        filas.forEachIndexed { i, (nombre, dato) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clip(formaEnGrupo(i, filas.size)).background(colorTarjeta())
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Text("${i + 1}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(28.dp))
                Text(nombre, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                Text(dato, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
