package com.project.nepantla

import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.material3.FilledTonalButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

// ---------- Ajustes › Biblioteca (Interfaz 1.2.0 #17) ----------

@Composable
internal fun AjustesBiblioteca(canciones: List<Cancion>, colecciones: Colecciones, onAbrir: (SeccionAjustes) -> Unit) {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    var preguntando by remember { mutableStateOf(false) }
    var reconstruyendo by remember { mutableStateOf(false) }
    val carpetas = remember { CarpetasMusica.lista(context) }
    var solo by remember { mutableStateOf(CarpetasMusica.soloEstas(context)) }
    var deCarpeta by remember { mutableStateOf(CarpetasMusica.portadaDeCarpeta(context)) }

    EstadoDeLaBiblioteca(reconstruyendo)
    SeccionDeFilas("Tu gusto") {
        fila("puntuar") { FilaQueAbre("Puntuar canciones", colecciones.formaDePuntuar.titulo, R.drawable.ic_favorite) { onAbrir(SeccionAjustes.PUNTUAR) } }
        fila("portadas") {
            FilaInterruptor(
                "Portadas como foto de artista",
                "Si un artista no tiene imagen propia, se usa la portada de uno de sus álbumes. Funciona sin Internet. La imagen que tú elijas siempre tiene prioridad",
                AjustesArtistas.usarPortadasDeAlbum, icono = R.drawable.ic_artist
            ) { AjustesArtistas.cambiarPortadasDeAlbum(it) }
        }
    }
    SeccionDeFilas("De dónde sale") {
        // Sin carpetas elegidas no hay otra cosa que mostrar
        fila("todo") {
            FilaInterruptor(
                "Todo el teléfono", if (solo) "Apagado: solo lo de tus carpetas elegidas" else "Toda la música que Android conoce",
                !solo, icono = R.drawable.ic_smartphone, habilitada = carpetas.isNotEmpty()
            ) {
                solo = !it
                CarpetasMusica.fijarSoloEstas(context, !it)
                BibliotecaCompartida.de(context).actualizar()
            }
        }
        fila("carpetas") {
            FilaQueAbre("Carpetas elegidas", if (carpetas.isEmpty()) "Ninguna. Para APE, WavPack, DSD, letras y hojas .cue" else contar(carpetas.size, "carpeta", "carpetas"), R.drawable.ic_folder) {
                onAbrir(SeccionAjustes.CARPETAS)
            }
        }
        fila("portada") {
            FilaInterruptor(
                "Preferir la imagen de la carpeta",
                if (deCarpeta) "Primero cover.jpg, folder.jpg o front.jpg de su carpeta; si no hay, la que trae la canción"
                else "Manda la imagen que trae cada canción. La de su carpeta solo se usa si no trae",
                deCarpeta, icono = R.drawable.ic_image
            ) {
                deCarpeta = it
                CarpetasMusica.fijarPortadaDeCarpeta(context, it)
                Caratulas.olvidarTodo()
            }
        }
        // Con el permiso de audio, Android no enseña las imágenes que hay junto a la música
        if (deCarpeta && carpetas.isEmpty()) fila("portada-aviso") {
            FilaQueAbre("Falta elegir tu carpeta", "Android solo deja ver las imágenes que están dentro de una carpeta elegida", R.drawable.ic_info) { onAbrir(SeccionAjustes.CARPETAS) }
        }
    }
    AjustesDeArtistas(canciones)
    SeccionDeFilas("Cuidado") {
        fila("analizar") { FilaQueAbre("Analizar mi música", "Archivos dañados, ritmo y tono", R.drawable.ic_analyze) { onAbrir(SeccionAjustes.ANALIZADOR) } }
        fila("reconstruir") {
            FilaAjuste("Reconstruir biblioteca", "Vuelve a leer todo desde cero", icono = R.drawable.ic_restablecer, habilitada = !reconstruyendo, onClick = { preguntando = true })
        }
    }
    if (preguntando) DialogoPregunta(
        "¿Reconstruir biblioteca?",
        "Se olvida lo leído de tus archivos y se crea desde cero; con mucha música puede tardar varios minutos. Tus listas, favoritos, historial, " +
            "ecualizadores y perfiles se quedan como están, y tus archivos de música no se tocan.",
        "Borrar y reconstruir", "Cancelar", peligro = true, onRechazar = { preguntando = false }
    ) {
        preguntando = false
        reconstruyendo = true
        alcance.launch { try { BibliotecaCompartida.reconstruir(context) } finally { reconstruyendo = false } }
    }
}

// MediaStore no indexa APE, WavPack ni DSD: la app también recorre estas carpetas
@Composable
internal fun AjustesCarpetas() {
    val context = LocalContext.current
    var carpetas by remember { mutableStateOf(CarpetasMusica.lista(context)) }
    var solo by remember { mutableStateOf(CarpetasMusica.soloEstas(context)) }
    var omitir by remember { mutableStateOf(CarpetasMusica.omitirGrabaciones(context)) }
    val elegir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { arbol ->
        if (arbol != null) {
            CarpetasMusica.agregar(context, arbol)
            carpetas = CarpetasMusica.lista(context)
            BibliotecaCompartida.de(context).actualizar()
            Toast.makeText(context, "Buscando música en ${CarpetasMusica.nombre(arbol)}…", Toast.LENGTH_SHORT).show()
        }
    }
    GrupoDeFilas {
        if (carpetas.isEmpty()) fila("ninguna") { FilaAjuste("Ninguna todavía", "Sale toda la música que Android conoce", icono = R.drawable.ic_folder) }
        carpetas.forEach { c ->
            fila("carpeta:$c") {
                FilaAjuste(CarpetasMusica.nombre(c), icono = R.drawable.ic_folder) {
                    IconButton(onClick = {
                        CarpetasMusica.quitar(context, c)
                        carpetas = CarpetasMusica.lista(context)
                        solo = CarpetasMusica.soloEstas(context)
                        BibliotecaCompartida.de(context).actualizar()
                    }) { Icon(painterResource(R.drawable.ic_close), "Quitar ${CarpetasMusica.nombre(c)}") }
                }
            }
        }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = MARGEN_DE_BLOQUE)) {
        FilledTonalButton({
            // Empieza en la carpeta Música de la memoria interna
            val inicio = android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Music")
            runCatching { elegir.launch(inicio) }.onFailure { runCatching { elegir.launch(null) } }
        }, Modifier.fillMaxWidth().height(52.dp)) {
            Icon(painterResource(R.drawable.ic_add), null, Modifier.padding(end = 8.dp))
            Text("Agregar carpeta", fontWeight = FontWeight.Bold)
        }
        Text(
            "Solo lectura: para ver APE, WavPack, DSD e ISO de SACD, que Android no indexa; las letras .lrc o .ttml, y los discos con hoja .cue separados en canciones.",
            Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    SeccionDeFilas("Qué se muestra") {
        if (carpetas.isNotEmpty()) fila("solo") {
            FilaInterruptor(
                "Solo estas carpetas",
                if (solo) "La biblioteca muestra solo lo que está dentro de estas carpetas"
                else "Apagado: toda la música que Android conoce, más lo que Core encuentra en estas carpetas",
                solo
            ) {
                solo = it
                CarpetasMusica.fijarSoloEstas(context, it)
                BibliotecaCompartida.de(context).actualizar()
            }
        }
        fila("grabaciones") {
            FilaInterruptor("Omitir grabaciones", "Notas de voz y llamadas: lo que está en «Records», «Recordings» o «Call recordings»", omitir) {
                omitir = it
                CarpetasMusica.fijarOmitirGrabaciones(context, it)
                BibliotecaCompartida.de(context).actualizar()
            }
        }
    }
    Text(
        "Para ver tu música por carpetas: Biblioteca, Canciones, Carpetas.",
        Modifier.padding(horizontal = 32.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

// Cuánta música hay, y buscar lo nuevo. El ajolote y su avance, solo mientras trabaja
@Composable
private fun EstadoDeLaBiblioteca(reconstruyendo: Boolean) {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    val estado by remember { BibliotecaCompartida.de(context) }.estado.collectAsState()
    val leyendo = AnalisisArchivos.progreso
    var buscando by remember { mutableStateOf(false) }
    var resultado by remember { mutableStateOf<String?>(null) }
    val ocupada = reconstruyendo || buscando || estado.cargando || leyendo != null

    fun buscar() = alcance.launch {
        val antes = estado.datos.canciones.mapTo(HashSet()) { it.id }
        buscando = true
        try {
            BibliotecaCompartida.de(context).actualizar().join()
            // Un archivo pudo cambiar de etiquetas o de portada: se vuelven a leer cuando se vean
            Caratulas.olvidarLasQueFaltan()
            ContenidoExplicito.olvidar()
            VideosPortada.olvidar()
            resultado = textoResultadoActualizacion(antes, BibliotecaCompartida.de(context).estado.value)
        } finally { buscando = false }
    }

    val total = estado.datos.unicas.size
    if (!ocupada) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = MARGEN_DE_BLOQUE).fillMaxWidth().clip(RoundedCornerShape(esquina(24))).background(colorTarjeta()).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(if (total == 1) "1 canción" else "$total canciones", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(resultado ?: "Buscar solo lee lo nuevo o modificado", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FilledTonalButton({ buscar() }, Modifier.height(48.dp)) { Text("Buscar nuevas", fontWeight = FontWeight.Bold) }
        }
        return
    }
    TarjetaAjolote(
        AJOLOTE_TRABAJA, if (reconstruyendo || leyendo != null) "Construyendo tu biblioteca…" else "Buscando cambios…",
        if (leyendo != null) "Leyendo etiquetas y letras: ${leyendo.first} de ${leyendo.second}" else "Puedes seguir usando la app"
    ) {
        ProveerRelojAnimacion(activo = true) {
            // Sin saber cuánto falta, la onda sola
            BarraOndulada(
                progreso = leyendo?.let { it.first.toFloat() / it.second.coerceAtLeast(1) } ?: 1f, animar = true,
                colorActivo = MaterialTheme.colorScheme.primary, colorFondo = colorTramoRestante(), grosor = 4.dp, modifier = Modifier.fillMaxWidth().height(22.dp)
            )
        }
    }
}
