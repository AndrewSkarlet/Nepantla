package com.project.nepantla

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.project.nepantla.artistas.Artista
import com.project.nepantla.busqueda.Normalizacion

// ---------- Hoja de Biblioteca: Ordenar y filtrar ----------
//
// Una sola hoja (rediseño, interfaz 0.35.0): el orden, cómo se ve y qué se muestra. Los demás filtros se abren ahí mismo

val FORMATOS_COMUNES = listOf("FLAC", "WAV", "ALAC", "MP3", "AAC", "OGG", "Opus", "AIFF", "WavPack", "APE", "DSD")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HojaFiltrosBiblioteca(
    seccion: SeccionBiblioteca,
    // Cuántos se ven con lo que está puesto
    quedan: Int,
    enCuadricula: Boolean,
    onCuadricula: (Boolean) -> Unit,
    orden: OrdenBiblioteca,
    onOrden: (OrdenBiblioteca) -> Unit,
    filtros: FiltrosAvanzados,
    onFiltros: (FiltrosAvanzados) -> Unit,
    generos: List<Pair<String, Int>>,
    artistas: List<Artista>,
    progresoAnalisis: Pair<Int, Int>?,
    audiolibros: Int,
    conEstrellas: Boolean,
    onCerrar: () -> Unit
) {
    // Con filtros puestos (además de favoritas y géneros, que ya se ven) se abre desplegada: para cambiarlos no hay que buscarlos
    var conMas by rememberSaveable { mutableStateOf(filtros.copy(soloFavoritos = false, generos = emptySet()).activo) }
    var eligiendoArtista by remember { mutableStateOf(false) }
    val etiquetas = etiquetasDe(filtros)
    val total = "$quedan ${nombreDe(seccion, quedan)}"
    HojaConTitulo("Ordenar y filtrar", if (etiquetas.isEmpty()) null else "${textoDePuestos(etiquetas.size)} · $total", onCerrar = onCerrar, completa = true) {
        if (etiquetas.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 4.dp)) {
            etiquetas.forEach { (nombre, sinEl) ->
                InputChip(
                    selected = true, onClick = { onFiltros(sinEl) }, label = { Text(nombre) }, shape = CircleShape,
                    trailingIcon = { Icon(painterResource(R.drawable.ic_close), "Quitar $nombre", Modifier.size(16.dp)) }
                )
            }
        }
        TituloDeHoja("Ordenar por")
        val criterios = criteriosDe(seccion).filter { conEstrellas || it != CriterioBiblioteca.ESTRELLAS || it == orden.criterio }
        val plural = pluralDe(seccion)
        GrupoOpciones(
            criterios.map { Opcion(it.corto(plural) + if (it == orden.criterio) (if (orden.ascendente) " ↑" else " ↓") else "") },
            criterios.indexOf(orden.criterio)
        ) { i -> onOrden(alTocarCriterio(orden, criterios[i])) }
        Text(
            "${orden.criterio.detalle(orden.ascendente, plural)}. Toca otra vez el elegido para invertirlo.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp, top = 8.dp)
        )
        TituloDeHoja("Ver")
        GrupoConectado(listOf("Cuadrícula", "Lista"), if (enCuadricula) 0 else 1, { onCuadricula(it == 0) })
        TituloDeHoja("Géneros")
        Generos(filtros.generos, generos) { onFiltros(filtros.copy(generos = it)) }
        TituloDeHoja("Mostrar")
        GrupoDeFilas(arriba = 0.dp, lados = 0.dp) {
            fila("favoritas") {
                FilaInterruptor("Solo favoritas", null, filtros.soloFavoritos, icono = R.drawable.ic_favorite) { onFiltros(filtros.copy(soloFavoritos = it)) }
            }
            fila("mas") {
                FilaAjuste("Más filtros", "Tipo, artista, año, calidad…", onClick = { conMas = !conMas }, icono = R.drawable.ic_tune) {
                    Icon(painterResource(R.drawable.ic_expand_more), if (conMas) "Esconder" else "Mostrar", Modifier.rotate(if (conMas) 180f else 0f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (conMas) MasFiltros(filtros, onFiltros, progresoAnalisis, audiolibros, conEstrellas) { eligiendoArtista = true }
        BotonGrande(if (quedan == 0) "Nada coincide" else "Ver $total", Modifier.padding(top = 12.dp), habilitado = quedan > 0, onClick = onCerrar)
    }
    if (eligiendoArtista) {
        SelectorArtista(
            artistas = artistas,
            onElegir = { a -> onFiltros(filtros.copy(artistaId = a?.id, artistaNombre = a?.nombre)); eligiendoArtista = false },
            onCerrar = { eligiendoArtista = false }
        )
    }
}

// Los que más canciones tienen, y los demás al tocar «Ver los…». Se pueden escoger varios
@Composable
private fun Generos(elegidos: Set<String>, generos: List<Pair<String, Int>>, onCambio: (Set<String>) -> Unit) {
    if (generos.isEmpty()) return Text(
        "Tus archivos no traen género en sus etiquetas.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 8.dp)
    )
    var todos by rememberSaveable { mutableStateOf(false) }
    val visibles = generosALaVista(generos, elegidos, todos)
    GrupoOpcionesVarias(visibles.map { (g, n) -> Opcion("$g · $n") }, visibles.indices.filterTo(HashSet()) { i -> elegidos.any { it.equals(visibles[i].first, true) } }) { i ->
        val g = visibles[i].first
        onCambio(if (elegidos.any { it.equals(g, true) }) elegidos.filterNotTo(LinkedHashSet()) { it.equals(g, true) } else elegidos + g)
    }
    if (generos.size > GENEROS_A_LA_VISTA) TextButton({ todos = !todos }) {
        Text(if (todos) "Ver menos" else "Ver los ${generos.size} géneros", fontWeight = FontWeight.Bold)
    }
}

internal const val GENEROS_A_LA_VISTA = 8

// Un género elegido no se esconde, aunque tenga pocas canciones: si no, no se sabría que está puesto
internal fun generosALaVista(generos: List<Pair<String, Int>>, elegidos: Set<String>, todos: Boolean): List<Pair<String, Int>> =
    if (todos) generos else generos.filterIndexed { i, (g, _) -> i < GENEROS_A_LA_VISTA || elegidos.any { it.equals(g, true) } }

@Composable
internal fun TituloDeHoja(texto: String) = Text(
    texto, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 8.dp, top = 16.dp, bottom = 8.dp)
)

// Tocar el criterio elegido lo invierte; otro empieza en su dirección natural
internal fun alTocarCriterio(orden: OrdenBiblioteca, tocado: CriterioBiblioteca): OrdenBiblioteca =
    if (tocado == orden.criterio) orden.copy(ascendente = !orden.ascendente) else OrdenBiblioteca.alElegir(tocado)

internal fun textoDePuestos(n: Int) = if (n == 1) "1 filtro puesto" else "$n filtros puestos"

// «álbum» o «álbumes»
internal fun nombreDe(seccion: SeccionBiblioteca, n: Int): String = when (seccion) {
    SeccionBiblioteca.ALBUMES -> if (n == 1) "álbum" else "álbumes"
    SeccionBiblioteca.CANCIONES -> if (n == 1) "canción" else "canciones"
    SeccionBiblioteca.ARTISTAS -> if (n == 1) "artista" else "artistas"
    SeccionBiblioteca.LISTAS -> if (n == 1) "lista" else "listas"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MasFiltros(
    f: FiltrosAvanzados,
    onFiltros: (FiltrosAvanzados) -> Unit,
    progreso: Pair<Int, Int>?,
    audiolibros: Int,
    conEstrellas: Boolean,
    onElegirArtista: () -> Unit
) {
    fun <T> alternar(conjunto: Set<T>, x: T) = if (x in conjunto) conjunto - x else conjunto + x
    val context = androidx.compose.ui.platform.LocalContext.current

    // Como las páginas de Ajustes con muchas opciones: una tarjeta por filtro, opciones que llenan la fila y los
    // interruptores en filas que se tocan enteras. Mismo orden de siempre. Sin márgenes a los lados: la hoja ya los pone
    Column {
        TarjetaFuncion("Origen", lados = 0.dp) {
            val origenes = FiltroOrigen.entries
            GrupoOpciones(origenes.map { Opcion(it.titulo) }, origenes.indexOf(f.origen)) { i ->
                val o = origenes[i]
                // Sin teléfonos que conectar, la biblioteca se quedaría vacía
                if (o == FiltroOrigen.COMPARTIDAS && !Telefonos.conexion.estado.value.disponible) avisarProximamente(context)
                else onFiltros(f.copy(origen = if (f.origen == o) null else o))
            }
        }
        TarjetaFuncion("Tipo", lados = 0.dp) {
            val tipos = TipoAlbum.entries
            GrupoOpcionesVarias(tipos.map { Opcion(it.titulo) }, tipos.indices.filterTo(HashSet()) { tipos[it] in f.tipos }) {
                onFiltros(f.copy(tipos = alternar(f.tipos, tipos[it])))
            }
        }
        TarjetaFuncion("Artista", lados = 0.dp) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BotonTonal(f.artistaNombre ?: "Todos", Modifier.weight(1f), onClick = onElegirArtista)
                if (f.artistaId != null) TextButton(onClick = { onFiltros(f.copy(artistaId = null, artistaNombre = null)) }) { Text("Quitar", fontWeight = FontWeight.Bold) }
            }
        }
        TarjetaFuncion("Año o intervalo de años", lados = 0.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CampoAnio("Desde", f.anioDesde, Modifier.weight(1f)) { onFiltros(f.copy(anioDesde = it)) }
                CampoAnio("Hasta", f.anioHasta, Modifier.weight(1f)) { onFiltros(f.copy(anioHasta = it)) }
            }
        }
        // También si ya estaba puesto: si no, quien cambia de forma no lo podría quitar
        if (conEstrellas || f.estrellasDesde != null) TarjetaFuncion("Estrellas", lados = 0.dp) {
            val desde = listOf(5, 4, 3, 1, 0)
            GrupoOpciones(listOf("5", "4 o más", "3 o más", "Con alguna", "Sin puntuar").map { Opcion(it) }, desde.indexOf(f.estrellasDesde)) {
                onFiltros(f.copy(estrellasDesde = desde[it].takeIf { n -> n != f.estrellasDesde }))
            }
        }
        TarjetaFuncion("Portada", lados = 0.dp) {
            val portadas = FiltroPortada.entries
            GrupoOpciones(portadas.map { Opcion(it.titulo) }, portadas.indexOf(f.portada)) { onFiltros(f.copy(portada = portadas[it])) }
        }
        val ayudaAnalisis = if (!f.necesitaAnalisis) null
            else if (progreso != null) "Leyendo formato, frecuencia, portada y letra de tus archivos… ${progreso.first} de ${progreso.second}"
            else "Formato, frecuencia y portada se leen una sola vez de tus archivos y se guardan en el teléfono."
        TarjetaFuncion("Calidad de audio", lados = 0.dp) {
            GrupoOpcionesVarias(FORMATOS_COMUNES.map { Opcion(it) }, FORMATOS_COMUNES.indices.filterTo(HashSet()) { i -> f.formatos.any { it.equals(FORMATOS_COMUNES[i], true) } }) { i ->
                val x = FORMATOS_COMUNES[i]
                val elegido = f.formatos.any { it.equals(x, true) }
                onFiltros(f.copy(formatos = if (elegido) f.formatos.filterNot { it.equals(x, true) }.toSet() else f.formatos + x))
            }
        }
        TarjetaFuncion("Frecuencia de muestreo", ayudaAnalisis, lados = 0.dp) {
            GrupoOpcionesVarias(FRECUENCIAS_COMUNES_HZ.map { Opcion(textoKhz(it)) }, FRECUENCIAS_COMUNES_HZ.indices.filterTo(HashSet()) { FRECUENCIAS_COMUNES_HZ[it] in f.frecuenciasHz }) {
                onFiltros(f.copy(frecuenciasHz = alternar(f.frecuenciasHz, FRECUENCIAS_COMUNES_HZ[it])))
            }
            if (f.necesitaAnalisis && progreso != null) {
                LinearProgressIndicator(progress = { progreso.first.toFloat() / progreso.second.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
            }
        }
        // Último filtro: cambia la música por los audiolibros
        GrupoDeFilas(lados = 0.dp) {
            fila("audiolibros") {
                FilaInterruptor(
                    "Audiolibros",
                    if (audiolibros == 0) "No hay ninguno. Para marcar uno, deja presionada una canción o un álbum"
                    else "Ver solo tus audiolibros ($audiolibros)",
                    f.soloAudiolibros, icono = R.drawable.ic_audiobook
                ) { onFiltros(f.copy(soloAudiolibros = it)) }
            }
        }
        // Lo que se puede deshacer de esta sección, al final y en rojo
        if (f.activo) BotonReiniciar("Restablecer filtros", Modifier.padding(top = 8.dp)) { onFiltros(FiltrosAvanzados()) }
    }
}

@Composable
private fun CampoAnio(etiqueta: String, valor: Int?, modifier: Modifier, onValor: (Int?) -> Unit) {
    var texto by remember(valor) { mutableStateOf(valor?.toString() ?: "") }
    OutlinedTextField(
        value = texto,
        onValueChange = { nuevo ->
            val limpio = nuevo.filter { it.isDigit() }.take(4)
            texto = limpio
            onValor(limpio.toIntOrNull()?.takeIf { limpio.length == 4 } ?: if (limpio.isEmpty()) null else valor)
        },
        label = { Text(etiqueta) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        shape = CircleShape,
        modifier = modifier
    )
}

@Composable
private fun SelectorArtista(artistas: List<Artista>, onElegir: (Artista?) -> Unit, onCerrar: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val visibles = remember(q, artistas) {
        val n = Normalizacion.normalizar(q)
        (if (n.isEmpty()) artistas else artistas.filter { Normalizacion.normalizar(it.nombre).contains(n) }).take(200)
    }
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { BarrasDeHoja(ajustarBordes = false); Text("Artista") },
        text = {
            Column {
                OutlinedTextField(value = q, onValueChange = { q = it }, singleLine = true, label = { Text("Buscar") }, shape = CircleShape, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.height(320.dp)) {
                    item { Text("Todos", modifier = Modifier.fillMaxWidth().clickable { onElegir(null) }.padding(vertical = 12.dp), fontWeight = FontWeight.SemiBold) }
                    items(visibles, key = { it.id }) { a ->
                        Text(a.nombre, modifier = Modifier.fillMaxWidth().clickable { onElegir(a) }.padding(vertical = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onCerrar) { Text("Cerrar") } }
    )
}
