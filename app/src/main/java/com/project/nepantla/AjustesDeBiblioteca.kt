package com.project.nepantla

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
internal fun AjustesBiblioteca(canciones: List<Cancion>, colecciones: Colecciones, onPuntuar: () -> Unit, onAnalizar: () -> Unit) {
    val context = LocalContext.current
    EstadoDeLaBiblioteca()
    GrupoDeFilas {
        fila("analizar") {
            FilaAjuste("Analizar mi música", "Archivos dañados, ritmo y tono", icono = R.drawable.ic_analyze, onClick = onAnalizar) {
                Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.primary)
            }
        }
    }

    GrupoDeFilas { fila("puntuar") { FilaQueAbre("Puntuar canciones", colecciones.formaDePuntuar.titulo, R.drawable.ic_estrella, onPuntuar) } }

    // MediaStore no indexa APE, WavPack ni DSD: la app también recorre estas carpetas
    var carpetas by remember { mutableStateOf(CarpetasMusica.lista(context)) }
    var solo by remember { mutableStateOf(CarpetasMusica.soloEstas(context)) }
    var omitir by remember { mutableStateOf(CarpetasMusica.omitirGrabaciones(context)) }
    var deCarpeta by remember { mutableStateOf(CarpetasMusica.portadaDeCarpeta(context)) }
    val elegir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { arbol ->
        if (arbol != null) {
            CarpetasMusica.agregar(context, arbol)
            carpetas = CarpetasMusica.lista(context)
            BibliotecaCompartida.de(context).actualizar()
            Toast.makeText(context, "Buscando música en ${CarpetasMusica.nombre(arbol)}…", Toast.LENGTH_SHORT).show()
        }
    }
    SeccionDeFilas("Carpetas de música") {
        carpetas.forEach { c ->
            fila("carpeta:$c") {
                FilaAjuste(CarpetasMusica.nombre(c), icono = R.drawable.ic_folder) {
                    IconButton(onClick = {
                        CarpetasMusica.quitar(context, c)
                        carpetas = CarpetasMusica.lista(context)
                        BibliotecaCompartida.de(context).actualizar()
                    }) { Icon(painterResource(R.drawable.ic_close), "Quitar carpeta") }
                }
            }
        }
        if (carpetas.isNotEmpty()) fila("solo") {
            FilaInterruptor(
                "Solo estas carpetas",
                if (solo) "La biblioteca muestra solo lo que está dentro de estas carpetas"
                else "Toda la música que Android conoce, más lo que Core encuentra en estas carpetas",
                solo,
                icono = R.drawable.ic_album
            ) {
                solo = it
                CarpetasMusica.fijarSoloEstas(context, it)
                BibliotecaCompartida.de(context).actualizar()
            }
        }
        fila("agregar") {
            FilaAjuste(
                "Agregar carpeta",
                "Solo lectura: para ver APE, WavPack, DSD e ISO de SACD, que Android no indexa; las letras .lrc o .ttml, y los discos con hoja .cue separados en canciones",
                icono = R.drawable.ic_add,
                onClick = {
                    // Empieza en la carpeta Música de la memoria interna
                    val inicio = android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Music")
                    runCatching { elegir.launch(inicio) }.onFailure { runCatching { elegir.launch(null) } }
                }
            )
        }
    }
    SeccionDeFilas("Contenido") {
        fila("grabaciones") {
            FilaInterruptor(
                "Omitir grabaciones",
                "No muestra lo que está en las carpetas «Records», «Recordings» o «Call recordings»",
                omitir,
                icono = R.drawable.ic_waveform
            ) {
                omitir = it
                CarpetasMusica.fijarOmitirGrabaciones(context, it)
                BibliotecaCompartida.de(context).actualizar()
            }
        }
        fila("portada") {
            FilaInterruptor(
                "Preferir la imagen de la carpeta",
                if (deCarpeta) "Primero cover.jpg, folder.jpg o front.jpg de su carpeta; si no hay, la que trae la canción"
                else "Manda la imagen que trae cada canción. La de su carpeta solo se usa si no trae",
                deCarpeta, icono = R.drawable.ic_folder
            ) {
                deCarpeta = it
                CarpetasMusica.fijarPortadaDeCarpeta(context, it)
                Caratulas.olvidarTodo()
            }
        }
        // Con el permiso de audio, Android no enseña las imágenes que hay junto a la música
        if (deCarpeta && carpetas.isEmpty()) fila("portada-aviso") {
            FilaAjuste("Falta elegir tu carpeta", "Android solo deja ver las imágenes que están dentro de una carpeta elegida arriba, en «Carpetas de música»", icono = R.drawable.ic_info)
        }
    }
    AjustesDeArtistas(canciones)
}

// Cuánta música hay, y buscar o reconstruir con su avance
@Composable
private fun EstadoDeLaBiblioteca() {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    val estado by remember { BibliotecaCompartida.de(context) }.estado.collectAsState()
    val leyendo = AnalisisArchivos.progreso
    var preguntando by remember { mutableStateOf(false) }
    var reconstruyendo by remember { mutableStateOf(false) }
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
    TarjetaAjolote(
        AJOLOTE_TRABAJA,
        when {
            reconstruyendo || leyendo != null -> "Construyendo tu biblioteca…"
            ocupada -> "Buscando cambios…"
            resultado != null -> "¡Listo! Todo acomodado"
            total == 1 -> "1 canción en tu biblioteca"
            else -> "$total canciones en tu biblioteca"
        },
        when {
            leyendo != null -> "Leyendo etiquetas y letras: ${leyendo.first} de ${leyendo.second}"
            ocupada -> "Puedes seguir usando la app"
            resultado != null -> resultado
            else -> "Buscar cambios solo lee lo nuevo o modificado."
        }
    ) {
        if (ocupada) ProveerRelojAnimacion(activo = true) {
            // Sin saber cuánto falta, la onda sola
            BarraOndulada(
                progreso = leyendo?.let { it.first.toFloat() / it.second.coerceAtLeast(1) } ?: 1f, animar = true,
                colorActivo = MaterialTheme.colorScheme.primary, colorFondo = colorTramoRestante(), grosor = 4.dp, modifier = Modifier.fillMaxWidth().height(22.dp)
            )
        } else {
            BotonGrande("Buscar cambios") { buscar() }
            OutlinedButton({ preguntando = true }, Modifier.fillMaxWidth().height(48.dp)) { Text("Reconstruir biblioteca", fontWeight = FontWeight.Bold) }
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
