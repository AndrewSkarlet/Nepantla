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

// ---------- Hoja de Biblioteca: Ordenar y Avanzado ----------

val FORMATOS_COMUNES = listOf("FLAC", "WAV", "ALAC", "MP3", "AAC", "OGG", "Opus", "AIFF", "WavPack", "APE", "DSD")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HojaFiltrosBiblioteca(
    seccion: SeccionBiblioteca,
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
    var pestana by rememberSaveable { mutableStateOf(0) }
    var eligiendoArtista by remember { mutableStateOf(false) }
    HojaConTitulo("Biblioteca", seccion.titulo, onCerrar = onCerrar, completa = true) {
        GrupoConectado(
            opciones = listOf("Ordenar", if (filtros.activo) "Avanzado · ${filtros.cantidadActivos}" else "Avanzado"),
            seleccion = pestana,
            onSeleccion = { pestana = it },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(14.dp))
        if (pestana == 0) PestanaOrden(seccion, orden, conEstrellas, onOrden)
        else PestanaAvanzado(filtros, onFiltros, generos, progresoAnalisis, audiolibros, conEstrellas) { eligiendoArtista = true }
    }
    if (eligiendoArtista) {
        SelectorArtista(
            artistas = artistas,
            onElegir = { a -> onFiltros(filtros.copy(artistaId = a?.id, artistaNombre = a?.nombre)); eligiendoArtista = false },
            onCerrar = { eligiendoArtista = false }
        )
    }
}

@Composable
private fun PestanaOrden(seccion: SeccionBiblioteca, orden: OrdenBiblioteca, conEstrellas: Boolean, onOrden: (OrdenBiblioteca) -> Unit) {
    val criterios = criteriosDe(seccion).filter { conEstrellas || it != CriterioBiblioteca.ESTRELLAS || it == orden.criterio }
    val plural = pluralDe(seccion)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        criterios.forEachIndexed { i, c ->
            val elegido = c == orden.criterio
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(formaEnGrupo(i, criterios.size))
                    .background(colorTarjeta())
                    .clickable {
                        // Tocar el criterio elegido lo invierte; otro criterio empieza en su dirección natural
                        if (elegido) onOrden(orden.copy(ascendente = !orden.ascendente)) else onOrden(OrdenBiblioteca.alElegir(c))
                    }
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(c.titulo(plural), style = MaterialTheme.typography.bodyLarge, fontWeight = if (elegido) FontWeight.Bold else FontWeight.Normal)
                    Text(
                        c.detalle(if (elegido) orden.ascendente else c.ascPorDefecto, plural),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (elegido) {
                    // La flecha indica la dirección; tocar la fila la invierte
                    Icon(
                        painterResource(R.drawable.ic_expand_more), if (orden.ascendente) "Ascendente" else "Descendente",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp).rotate(if (orden.ascendente) 180f else 0f)
                    )
                }
            }
        }
    }
    Text(
        "Toca el criterio elegido para invertir su dirección.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, top = 10.dp)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PestanaAvanzado(
    f: FiltrosAvanzados,
    onFiltros: (FiltrosAvanzados) -> Unit,
    generos: List<Pair<String, Int>>,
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
        TarjetaFuncion("Género", if (generos.isEmpty()) "Tus archivos no traen género en sus etiquetas." else null, lados = 0.dp) {
            if (generos.isNotEmpty()) {
                val lista = generos.take(40)
                GrupoOpcionesVarias(
                    lista.map { (g, n) -> Opcion("$g · $n") },
                    lista.indices.filterTo(HashSet()) { i -> f.generos.any { it.equals(lista[i].first, true) } }
                ) { i ->
                    val g = lista[i].first
                    val elegido = f.generos.any { it.equals(g, true) }
                    onFiltros(f.copy(generos = if (elegido) f.generos.filterNot { it.equals(g, true) }.toSet() else f.generos + g))
                }
            }
        }
        TarjetaFuncion("Año o intervalo de años", lados = 0.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CampoAnio("Desde", f.anioDesde, Modifier.weight(1f)) { onFiltros(f.copy(anioDesde = it)) }
                CampoAnio("Hasta", f.anioHasta, Modifier.weight(1f)) { onFiltros(f.copy(anioHasta = it)) }
            }
        }
        GrupoDeFilas(lados = 0.dp) {
            fila("favoritos") {
                FilaInterruptor("Solo favoritos", null, f.soloFavoritos, icono = R.drawable.ic_favorite) { onFiltros(f.copy(soloFavoritos = it)) }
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
