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
    onCerrar: () -> Unit
) {
    var pestana by rememberSaveable { mutableStateOf(0) }
    var eligiendoArtista by remember { mutableStateOf(false) }
    Solapa(onCerrar, completa = true) {
        Column(
            Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 20.dp)
        ) {
            TituloHoja("Biblioteca", seccion.titulo)
            GrupoConectado(
                opciones = listOf("Ordenar", if (filtros.activo) "Avanzado · ${filtros.cantidadActivos}" else "Avanzado"),
                seleccion = pestana,
                onSeleccion = { pestana = it },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(14.dp))
            if (pestana == 0) PestanaOrden(seccion, orden, onOrden, onCerrar)
            else PestanaAvanzado(filtros, onFiltros, generos, progresoAnalisis, audiolibros) { eligiendoArtista = true }
        }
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
private fun PestanaOrden(seccion: SeccionBiblioteca, orden: OrdenBiblioteca, onOrden: (OrdenBiblioteca) -> Unit, onCerrar: () -> Unit) {
    val criterios = criteriosDe(seccion)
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
    onElegirArtista: () -> Unit
) {
    fun <T> alternar(conjunto: Set<T>, x: T) = if (x in conjunto) conjunto - x else conjunto + x

    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Grupo("Origen") {
            val context = androidx.compose.ui.platform.LocalContext.current
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FiltroOrigen.entries.forEach { o ->
                    FilterChip(selected = f.origen == o, label = { Text(o.titulo) }, onClick = {
                        // Sin teléfonos que conectar, la biblioteca se quedaría vacía
                        if (o == FiltroOrigen.COMPARTIDAS && !Telefonos.conexion.estado.value.disponible) avisarProximamente(context)
                        else onFiltros(f.copy(origen = if (f.origen == o) null else o))
                    })
                }
            }
        }
        Grupo("Tipo") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TipoAlbum.entries.forEach { t ->
                    FilterChip(selected = t in f.tipos, onClick = { onFiltros(f.copy(tipos = alternar(f.tipos, t))) }, label = { Text(t.titulo) })
                }
            }
        }
        Grupo("Artista") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onElegirArtista) { Text(f.artistaNombre ?: "Todos") }
                if (f.artistaId != null) TextButton(onClick = { onFiltros(f.copy(artistaId = null, artistaNombre = null)) }) { Text("Quitar") }
            }
        }
        Grupo("Género") {
            if (generos.isEmpty()) {
                Text("Tus archivos no traen género en sus etiquetas.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    generos.take(40).forEach { (g, n) ->
                        val elegido = f.generos.any { it.equals(g, true) }
                        FilterChip(
                            selected = elegido,
                            onClick = { onFiltros(f.copy(generos = if (elegido) f.generos.filterNot { it.equals(g, true) }.toSet() else f.generos + g)) },
                            label = { Text("$g · $n") }
                        )
                    }
                }
            }
        }
        Grupo("Año o intervalo de años") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CampoAnio("Desde", f.anioDesde, Modifier.weight(1f)) { onFiltros(f.copy(anioDesde = it)) }
                CampoAnio("Hasta", f.anioHasta, Modifier.weight(1f)) { onFiltros(f.copy(anioHasta = it)) }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { onFiltros(f.copy(soloFavoritos = !f.soloFavoritos)) }.padding(vertical = 2.dp)
        ) {
            Text("Solo favoritos", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
            Switch(checked = f.soloFavoritos, onCheckedChange = { onFiltros(f.copy(soloFavoritos = it)) })
        }
        Grupo("Portada") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FiltroPortada.entries.forEach { p ->
                    FilterChip(selected = f.portada == p, onClick = { onFiltros(f.copy(portada = p)) }, label = { Text(p.titulo) })
                }
            }
        }
        Grupo("Calidad de audio") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FORMATOS_COMUNES.forEach { x ->
                    val elegido = f.formatos.any { it.equals(x, true) }
                    FilterChip(
                        selected = elegido,
                        onClick = { onFiltros(f.copy(formatos = if (elegido) f.formatos.filterNot { it.equals(x, true) }.toSet() else f.formatos + x)) },
                        label = { Text(x) }
                    )
                }
            }
        }
        Grupo("Frecuencia de muestreo") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FRECUENCIAS_COMUNES_HZ.forEach { hz ->
                    FilterChip(selected = hz in f.frecuenciasHz, onClick = { onFiltros(f.copy(frecuenciasHz = alternar(f.frecuenciasHz, hz))) }, label = { Text(textoKhz(hz)) })
                }
            }
        }
        if (f.necesitaAnalisis) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (progreso != null) {
                    LinearProgressIndicator(progress = { progreso.first.toFloat() / progreso.second.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
                    Text("Leyendo formato, frecuencia, portada y letra de tus archivos… ${progreso.first} de ${progreso.second}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("Formato, frecuencia y portada se leen una sola vez de tus archivos y se guardan en el teléfono.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        // Último filtro: cambia la música por los audiolibros
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { onFiltros(f.copy(soloAudiolibros = !f.soloAudiolibros)) }.padding(vertical = 2.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text("Audiolibros", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                Text(
                    if (audiolibros == 0) "No hay ninguno. Para marcar uno, deja presionada una canción o un álbum"
                    else "Ver solo tus audiolibros ($audiolibros)",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = f.soloAudiolibros, onCheckedChange = { onFiltros(f.copy(soloAudiolibros = it)) })
        }
        if (f.activo) TextButton(onClick = { onFiltros(FiltrosAvanzados()) }) { Text("Restablecer filtros") }
    }
}

@Composable
private fun Grupo(titulo: String, contenido: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(titulo, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        contenido()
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
                OutlinedTextField(value = q, onValueChange = { q = it }, singleLine = true, label = { Text("Buscar") }, modifier = Modifier.fillMaxWidth())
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
