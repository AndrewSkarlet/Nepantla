package com.project.nepantla

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.project.nepantla.busqueda.Normalizacion

// ---------- La biblioteca por carpetas (Andrew, 28 dic 2026) ----------
//
// Como están en el teléfono. Solo salen las que tienen música, y lo que no tiene una ruta (la música de otro teléfono) no sale.

class Carpeta(val ruta: String, val nombre: String, val dentro: List<Carpeta>, val canciones: List<Cancion>) {
    // Las suyas y las de las carpetas que tiene dentro, en el orden en que se ven
    val todas: List<Cancion> by lazy { dentro.flatMap { it.todas } + canciones }
    // La primera con portada posible: la de más arriba
    val muestra: Cancion? get() = canciones.firstOrNull() ?: dentro.firstNotNullOfOrNull { it.muestra }
}

// «En este teléfono», «En la tarjeta SD»: cada memoria con sus carpetas
class MemoriaConCarpetas(val titulo: String, val carpetas: List<Carpeta>)

private val MEMORIA_INTERNA = Regex("^/storage/emulated/\\d+(?=/)")
private val OTRA_MEMORIA = Regex("^/storage/[^/]+(?=/)")
// Un disco en un solo archivo son varias canciones con la misma ruta: van por su pista
private val EN_LA_CARPETA = compareBy<Pair<String, Cancion>>({ Normalizacion.normalizar(it.first) }, { it.second.disco }, { it.second.pista })

fun carpetasDeMusica(canciones: Collection<Cancion>): List<MemoriaConCarpetas> {
    class Nodo(val ruta: String) {
        val dentro = HashMap<String, Nodo>()
        val canciones = ArrayList<Pair<String, Cancion>>()
        fun lista(nombre: String): Carpeta = Carpeta(
            ruta, nombre, dentro.entries.sortedBy { Normalizacion.normalizar(it.key) }.map { it.value.lista(it.key) }, canciones.sortedWith(EN_LA_CARPETA).map { it.second }
        )
    }
    val raices = LinkedHashMap<String, Nodo>()
    for (c in canciones) {
        val ruta = rutaLegible(c.ruta) ?: continue
        val memoria = MEMORIA_INTERNA.find(ruta)?.value ?: OTRA_MEMORIA.find(ruta)?.value ?: ""
        val partes = ruta.removePrefix(memoria).split('/').filter { it.isNotEmpty() }
        if (partes.isEmpty()) continue
        var nodo = raices.getOrPut(memoria) { Nodo(memoria) }
        for (p in partes.dropLast(1)) nodo = nodo.dentro.getOrPut(p) { Nodo("${nodo.ruta}/$p") }
        nodo.canciones += partes.last() to c
    }
    // Primero el teléfono, luego las tarjetas y al final lo demás
    fun lugar(memoria: String) = when { memoria.startsWith("/storage/emulated/") -> 0; memoria.isNotEmpty() -> 1; else -> 2 }
    return raices.entries.sortedBy { lugar(it.key) }.map { (memoria, nodo) ->
        val titulo = listOf("En este teléfono", "En la tarjeta SD", "En otro lugar")[lugar(memoria)]
        val raiz = nodo.lista(titulo)
        // Las que están sueltas, fuera de cualquier carpeta
        val sueltas = if (raiz.canciones.isEmpty()) emptyList() else listOf(Carpeta(memoria.ifEmpty { "/" }, "Fuera de carpetas", emptyList(), raiz.canciones))
        MemoriaConCarpetas(titulo, raiz.dentro + sueltas)
    }
}

// La carpeta y las que la contienen, de afuera hacia adentro. Vacía: ya no está (se borró o se movió la música)
fun caminoACarpeta(memorias: List<MemoriaConCarpetas>, ruta: String): List<Carpeta> {
    fun en(l: List<Carpeta>): List<Carpeta> {
        for (c in l) {
            if (c.ruta == ruta) return listOf(c)
            if (ruta.startsWith(c.ruta + "/")) return en(c.dentro).let { if (it.isEmpty()) it else listOf(c) + it }
        }
        return emptyList()
    }
    return memorias.firstNotNullOfOrNull { m -> en(m.carpetas).takeIf { it.isNotEmpty() } } ?: emptyList()
}

fun detalleDeCarpeta(c: Carpeta): String =
    textoCanciones(c.todas.size) + when (c.dentro.size) { 0 -> ""; 1 -> " · 1 carpeta"; else -> " · ${c.dentro.size} carpetas" }

// `ruta` vacía: el principio
@Composable
fun VistaDeCarpetas(
    canciones: List<Cancion>, ruta: String, acciones: AccionesReproductor, colecciones: Colecciones, seleccion: SeleccionBiblioteca,
    onAbrir: (String) -> Unit, onAtras: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val memorias = remember(canciones) { carpetasDeMusica(canciones) }
    val camino = remember(memorias, ruta) { if (ruta.isEmpty()) emptyList() else caminoACarpeta(memorias, ruta) }
    val aqui = camino.lastOrNull()
    if (ruta.isNotEmpty() && aqui == null) {
        LaunchedEffect(Unit) { onAtras() }
        return
    }
    val sueltas = aqui?.canciones.orEmpty()
    LaunchedEffect(sueltas) { seleccion.alcance = sueltas.map { claveCancion(it) } }
    LazyColumn(
        contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 24.dp, bottom = EspacioFinal),
        verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxSize()
    ) {
        item(key = "titulo") {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
                BotonBurbuja(R.drawable.ic_back, "Atrás", onClick = onAtras)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(aqui?.nombre ?: "Carpetas", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(aqui?.let(::detalleDeCarpeta) ?: "Solo salen las que tienen música", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                }
            }
        }
        if (aqui == null) memorias.forEach { m ->
            item(key = "memoria:${m.titulo}:${m.carpetas.firstOrNull()?.ruta}") { TituloDeCarpetas(m.titulo) }
            filasDeCarpetas(m.carpetas, onAbrir)
        } else {
            if (camino.size > 1) item(key = "camino") { Camino(camino, onAbrir) }
            item(key = "botones") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Button({ acciones.reproducir(aqui.todas, 0) }, Modifier.weight(1f).height(56.dp)) {
                        Icon(painterResource(R.drawable.ic_play), null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Reproducir", fontWeight = FontWeight.Bold)
                    }
                    FilledTonalButton({ acciones.mezclar(aqui.todas) }, Modifier.weight(1f).height(56.dp)) {
                        Icon(painterResource(R.drawable.ic_shuffle), null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Mezclar", fontWeight = FontWeight.Bold)
                    }
                }
            }
            filasDeCarpetas(aqui.dentro, onAbrir)
            if (sueltas.isNotEmpty() && aqui.dentro.isNotEmpty()) item(key = "sueltas") { TituloDeCarpetas("Sueltas aquí") }
            itemsIndexed(sueltas, key = { _, x -> x.id }) { i, x ->
                FilaCancionAgrupada(
                    x, posicion = i, total = sueltas.size, favorito = colecciones.esFavorito(x.id), estrellas = colecciones.estrellasEnFila(x.id),
                    seleccionado = seleccion.activa && seleccion.contiene(claveCancion(x)),
                    onClick = { if (seleccion.activa) seleccion.alternar(claveCancion(x)) else acciones.reproducir(sueltas, i) },
                    onMantener = { seleccion.mantener(claveCancion(x)) }, onAlternar = acciones.alternar
                )
            }
        }
    }
}

@Composable
private fun TituloDeCarpetas(texto: String) = Text(
    texto, Modifier.padding(start = 28.dp, end = 24.dp, top = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary
)

private fun LazyListScope.filasDeCarpetas(carpetas: List<Carpeta>, onAbrir: (String) -> Unit) = itemsIndexed(carpetas, key = { _, x -> "carpeta:${x.ruta}:${x.nombre}" }) { i, x ->
    val c = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(formaEnGrupo(i, carpetas.size)).background(colorTarjeta()).clickable { onAbrir(x.ruta) }.padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        // Con canciones propias suele ser un disco: se reconoce por su portada
        if (x.canciones.isNotEmpty()) Caratula(x.nombre, 48.dp, 12.dp, id = x.muestra?.id, resolucionMax = 144) else IconoEnContenedor(R.drawable.ic_folder)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(x.nombre, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detalleDeCarpeta(x), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.onSurfaceVariant)
    }
}

// Music › Luna de Barro: se toca una y se va ahí
@Composable
private fun Camino(camino: List<Carpeta>, onAbrir: (String) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        camino.forEachIndexed { i, x ->
            val ultima = i == camino.lastIndex
            Text(
                x.nombre, Modifier.clip(CircleShape).then(if (ultima) Modifier else Modifier.clickable { onAbrir(x.ruta) }).padding(horizontal = 12.dp, vertical = 10.dp),
                style = MaterialTheme.typography.labelLarge, color = if (ultima) c.onSurfaceVariant else c.primary
            )
            if (!ultima) Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(16.dp), tint = c.onSurfaceVariant)
        }
    }
}
