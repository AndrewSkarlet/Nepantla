package com.project.nepantla.descargador

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** La única pantalla. Nepantla la abre por su acción `com.project.nepantla.EXTENSION`: ver AndroidManifest.xml. */
class PantallaDescargador : ComponentActivity() {
    /** Lo que mandó otra app con «Compartir». */
    private var compartido by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) recibir(intent)
        setContent { Tema { Descargador(compartido) { compartido = "" } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        recibir(intent)
    }

    private fun recibir(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND) compartido = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().take(2000)
    }
}

@Composable
private fun Tema(contenido: @Composable () -> Unit) {
    val oscuro = isSystemInDarkTheme()
    val contexto = LocalContext.current
    val colores = when {
        Build.VERSION.SDK_INT < 31 -> if (oscuro) darkColorScheme() else lightColorScheme()
        oscuro -> dynamicDarkColorScheme(contexto)
        else -> dynamicLightColorScheme(contexto)
    }
    MaterialTheme(colores) { Surface(Modifier.fillMaxSize(), content = contenido) }
}

@Composable
private fun Descargador(compartido: String, recibido: () -> Unit) {
    val contexto = LocalContext.current
    val foco = LocalFocusManager.current
    val alcance = rememberCoroutineScope()
    var texto by remember { mutableStateOf("") }
    var hallazgo by remember { mutableStateOf<Hallazgo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busqueda by remember { mutableStateOf<Job?>(null) }
    var acerca by remember { mutableStateOf(false) }
    val permiso = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { /* Sin él también baja, solo que no se ve la notificación */ }

    fun mirar() {
        if (texto.isBlank()) return
        foco.clearFocus()
        busqueda?.cancel()
        hallazgo = null
        error = null
        lateinit var esta: Job
        esta = alcance.launch {
            val r = withContext(Dispatchers.IO) { runCatching { YtDlp.de(contexto).mirar(texto) } }
            r.onSuccess { hallazgo = it }.onFailure { error = it.message ?: "No se pudo" }
            busqueda = null
        }
        busqueda = esta
    }
    LaunchedEffect(compartido) {
        if (compartido.isNotBlank()) {
            texto = compartido
            recibido()
            mirar()
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 56.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Descargador", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                TextButton({ acerca = true }) { Text("Acerca de") }
            }
            Text(
                "Baja solo lo que tengas permiso de bajar: tu música, la de licencia libre o la que su autor permita.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            OutlinedTextField(
                texto, { texto = it }, Modifier.fillMaxWidth(),
                label = { Text("Enlace, o qué buscar") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { mirar() }),
            )
        }
        item {
            Button({ mirar() }, Modifier.fillMaxWidth(), enabled = texto.isNotBlank() && busqueda == null) {
                if (busqueda == null) Text("Buscar") else CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
        error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
        hallazgo?.let { h ->
            item(key = h.url) {
                Encontrada(h) { final, conVideo ->
                    if (Build.VERSION.SDK_INT >= 33) permiso.launch(Manifest.permission.POST_NOTIFICATIONS)
                    Servicio.pedir(contexto, final, conVideo)
                    hallazgo = null
                    texto = ""
                }
            }
        }
        if (Servicio.lista.isNotEmpty()) item { Text("Descargas", style = MaterialTheme.typography.titleMedium) }
        items(Servicio.lista) { Fila(it) }
    }
    if (acerca) Acerca { acerca = false }
}

@Composable
private fun Encontrada(h: Hallazgo, bajar: (Hallazgo, Boolean) -> Unit) {
    var titulo by remember { mutableStateOf(h.titulo) }
    var artista by remember { mutableStateOf(h.artista) }
    var video by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                listOfNotNull(h.fuente, h.formato, h.segundos?.let { "%d:%02d".format(it / 60, it % 60) }).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
            )
            OutlinedTextField(titulo, { titulo = it }, Modifier.fillMaxWidth(), label = { Text("Título") }, singleLine = true)
            OutlinedTextField(artista, { artista = it }, Modifier.fillMaxWidth(), label = { Text("Artista") }, singleLine = true)
            Column(Modifier.selectableGroup()) {
                Opcion("Solo la canción", !video) { video = false }
                if (h.conVideo) Opcion("Canción y video", video) { video = true }
            }
            Button({ bajar(h.copy(titulo = titulo.trim(), artista = artista.trim()), video) }, Modifier.fillMaxWidth()) { Text("Bajar") }
        }
    }
}

@Composable
private fun Opcion(texto: String, puesta: Boolean, elegir: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(puesta, role = Role.RadioButton, onClick = elegir).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(puesta, null)
        Text(texto, Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun Fila(d: Descarga) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(d.hallazgo.titulo, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when (d.paso) {
                    Descarga.Paso.ESPERA -> "En espera"
                    Descarga.Paso.AUDIO -> "Bajando la canción"
                    Descarga.Paso.VIDEO -> "Bajando el video"
                    Descarga.Paso.LISTA -> "Lista · ${d.nota}"
                    Descarga.Paso.FALLO -> d.nota
                    Descarga.Paso.CANCELADA -> "Cancelada"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (d.paso == Descarga.Paso.FALLO) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (d.paso == Descarga.Paso.AUDIO || d.paso == Descarga.Paso.VIDEO) {
                val avance = d.avance
                if (avance == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ avance }, Modifier.fillMaxWidth())
            }
        }
        if (d.activa) TextButton({ d.parar = true }) { Text("Cancelar") }
    }
}

@Composable
private fun Acerca(cerrar: () -> Unit) {
    val contexto = LocalContext.current
    val alcance = rememberCoroutineScope()
    var versiones by remember { mutableStateOf("Preparando yt-dlp…") }
    var estado by remember { mutableStateOf("") }
    var ocupada by remember { mutableStateOf(true) }
    val licencias = remember { contexto.assets.open("licencias.txt").bufferedReader().use { it.readText() } }
    LaunchedEffect(Unit) {
        versiones = withContext(Dispatchers.IO) {
            runCatching { YtDlp.de(contexto) }.fold({ "yt-dlp ${it.version}\nQuickJS ${it.quickjs ?: "no disponible: YouTube puede fallar"}" }, { it.message ?: "yt-dlp no abrió" })
        }
        ocupada = false
    }
    AlertDialog(
        onDismissRequest = cerrar,
        title = { Text("Acerca de") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Extensión de ejemplo para Nepantla. Guarda en ${Guardar.CARPETA.replace("Download", "Descargas")}, sin volver a comprimir.")
                Text(versiones)
                if (estado.isNotEmpty()) Text(estado, color = MaterialTheme.colorScheme.primary)
                TextButton({
                    ocupada = true
                    estado = "Buscando…"
                    alcance.launch {
                        estado = withContext(Dispatchers.IO) { runCatching { YtDlp.de(contexto).actualizar() } }.fold(
                            { if (it == null) "Ya tienes la última" else "Lista la $it. Se usa cuando cierres del todo la app y la vuelvas a abrir" },
                            { it.message ?: "No se pudo" },
                        )
                        ocupada = false
                    }
                }, enabled = !ocupada) { Text("Actualizar yt-dlp") }
                Text(licencias, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(cerrar) { Text("Cerrar") } },
    )
}
