package com.project.nepantla

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

// ---------- Los audiolibros, en Radio (Andrew, 28 dic 2026) ----------

// Los libros de la biblioteca. Dentro de una carpeta de audiolibros, cada carpeta o cada archivo suelto es un libro, digan lo que digan
// sus etiquetas; los demás van por álbum, como la música
fun librosDe(audiolibros: List<Cancion>, carpetas: List<String>): List<GrupoAlbum> {
    val raices = carpetas.mapNotNull { rutaLegible(it)?.trimEnd('/')?.plus("/") }
    // Una dentro de otra: manda la de más adentro
    fun raizDe(ruta: String?) = ruta?.let { r -> raices.filter { r.startsWith(it, ignoreCase = true) }.maxByOrNull { it.length } }
    val porLibro = LinkedHashMap<String, ArrayList<Cancion>>()
    val sueltos = ArrayList<Cancion>()
    for (c in audiolibros) {
        val ruta = rutaLegible(c.ruta)
        val raiz = raizDe(ruta)
        if (ruta == null || raiz == null) sueltos += c
        else porLibro.getOrPut(raiz + ruta.substring(raiz.length).substringBefore('/')) { ArrayList() } += c
    }
    val deCarpeta = porLibro.map { (lugar, l) ->
        val nombre = when {
            // Un archivo suelto, o varias pistas del mismo (una hoja .cue)
            rutaLegible(l.first().ruta) == lugar -> if (l.size == 1) l.first().titulo else l.first().album
            else -> lugar.substringAfterLast('/')
        }
        GrupoAlbum("libro:$lugar", nombre, l.sortedWith(compareBy({ rutaLegible(it.ruta).orEmpty().substringBeforeLast('/').lowercase() }, { it.disco }, { it.pista }, { rutaLegible(it.ruta).orEmpty().lowercase() })))
    }
    return (deCarpeta + agruparAlbumes(sueltos)).sortedBy { nombreDeLibro(it).lowercase() }
}

// Los que no dicen su libro llevan el título del archivo
fun nombreDeLibro(libro: GrupoAlbum): String = if (libro.pistas.size == 1) libro.pistas.first().titulo else libro.nombre

fun detalleDeLibro(libro: GrupoAlbum): String {
    val autor = libro.pistas.first().artista.takeUnless { it == "Artista desconocido" }
    return listOfNotNull(autor, "${libro.pistas.size} partes".takeIf { libro.pistas.size > 1 }).joinToString(" · ").ifEmpty { textoDuracionTotal(libro.pistas.sumOf { it.duracionMs }) }
}

@Composable
internal fun AudiolibrosEnRadio(libros: List<GrupoAlbum>, acciones: AccionesReproductor, onAbrir: (GrupoAlbum) -> Unit) {
    val context = LocalContext.current
    var carpetas by remember { mutableStateOf(MarcasAudiolibro.carpetas(context)) }
    val elegir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { arbol ->
        if (arbol != null) {
            MarcasAudiolibro.agregarCarpeta(context, arbol)
            carpetas = MarcasAudiolibro.carpetas(context)
            Toast.makeText(context, "Buscando audiolibros en ${CarpetasMusica.nombre(arbol)}…", Toast.LENGTH_SHORT).show()
        }
    }
    if (libros.isEmpty() && carpetas.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(88.dp).background(MaterialTheme.colorScheme.primaryContainer, FormasExpresivas[0]), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_headphones), null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.height(16.dp))
            Text("Agrega tus audiolibros", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                "Escoge una carpeta. Cada carpeta de adentro, o cada archivo suelto, es un libro. Quedan aparte de tu música.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(20.dp))
            Button({ elegir.launch(null) }, Modifier.fillMaxWidth().height(52.dp)) { Text("Agregar carpeta", fontWeight = FontWeight.Bold) }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (libros.isEmpty()) MensajeEnTarjeta("Todavía no hay audiolibros en esas carpetas. Si las acabas de agregar, espera a que se lean.")
        libros.forEachIndexed { i, libro ->
            val varias = libro.pistas.size > 1
            FilaTarjeta(nombreDeLibro(libro), detalleDeLibro(libro), libro.pistas.first().id, null, primera = i == 0, ultima = i == libros.lastIndex) {
                if (varias) onAbrir(libro) else acciones.reproducir(libro.pistas, 0)
            }
        }
        SeccionDeFilas("De dónde salen") {
            carpetas.forEach { id ->
                fila("libros:$id") {
                    FilaAjuste(nombreCarpeta(id), icono = R.drawable.ic_folder) {
                        IconButton({ MarcasAudiolibro.quitarCarpeta(context, id); carpetas = MarcasAudiolibro.carpetas(context) }) { Icon(painterResource(R.drawable.ic_close), "Quitar carpeta") }
                    }
                }
            }
            fila("agregar") { FilaAjuste("Agregar carpeta", onClick = { elegir.launch(null) }, icono = R.drawable.ic_add) }
        }
        Text(
            "Quedan aparte de tu música. También puedes marcar uno desde Biblioteca o Inicio, manteniéndolo presionado. Al quitar una carpeta, sus archivos vuelven a tu música.",
            Modifier.padding(horizontal = 32.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MensajeEnTarjeta(texto: String) = Text(texto, Modifier.padding(horizontal = 32.dp, vertical = 20.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
