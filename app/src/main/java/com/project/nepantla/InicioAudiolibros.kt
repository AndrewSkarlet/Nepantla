package com.project.nepantla

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// ---------- Inicio → Audiolibros ----------
//
// Debajo de «Mezcla de hoy», una tarjeta por libro (los que vienen en varios archivos salen
// como uno). La sección no aparece si no hay audiolibros. «Ver todo» abre la lista completa, con
// su propia búsqueda.

internal fun enOrdenDeInicio(libros: List<GrupoAlbum>, puntos: Map<Long, PuntoDeLibro>): List<GrupoAlbum> =
    libros.sortedByDescending { l -> avanceDe(l.pistas, puntos)?.takeUnless { it.terminado }?.cuando ?: 0L }

// Elegir un libro es elegir todos sus archivos
private fun SeleccionBiblioteca.tieneLibro(libro: GrupoAlbum) = activa && libro.pistas.all { contiene(claveCancion(it)) }

private fun SeleccionBiblioteca.alternarLibro(libro: GrupoAlbum) {
    val claves = libro.pistas.map { claveCancion(it) }
    when {
        !activa -> { empezar(claves.first()); elegirTodos(claves) }
        claves.all { contiene(it) } -> claves.forEach { if (contiene(it)) alternar(it) }
        else -> elegirTodos(claves)
    }
}

@Composable
internal fun FilaDeAudiolibros(
    audiolibros: List<Cancion>,
    acciones: AccionesReproductor,
    seleccion: SeleccionBiblioteca,
    onVerTodo: () -> Unit
) {
    val context = LocalContext.current
    val porNombre = remember(audiolibros) { librosDe(audiolibros, MarcasAudiolibro.carpetas(context)) }
    val puntos = LibrosEnCurso.puntos
    // Primero el que se está oyendo. Los terminados y los que no se han empezado, después
    val libros = remember(porNombre, puntos) { enOrdenDeInicio(porNombre, puntos) }
    Column {
        TituloDeInicio("Audiolibros", onVerTodo)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(libros, key = { _, l -> l.clave }) { _, libro ->
                val toque = remember { MutableInteractionSource() }
                val elegido = seleccion.tieneLibro(libro)
                val escala by animateFloatAsState(if (elegido) 0.88f else 1f, label = "escalaLibroElegido")
                val primera = libro.pistas.first()
                val avance = avanceDe(libro.pistas, puntos)
                Column(Modifier.animateItem().width(132.dp)) {
                    Box(
                        Modifier
                            .graphicsLayer { scaleX = escala; scaleY = escala }
                            .presionable(
                                onClick = { if (seleccion.activa) seleccion.alternarLibro(libro) else seguirLibro(libro, acciones) },
                                interaccion = toque,
                                forma = RoundedCornerShape(20.dp),
                                onLongClick = { seleccion.alternarLibro(libro) }
                            )
                    ) {
                        Caratula(texto = primera.titulo, tamano = 132.dp, esquinas = 20.dp, id = primera.id, resolucionMax = 256)
                        MarcaSeleccion(elegido, Modifier.align(Alignment.TopEnd).padding(6.dp))
                    }
                    // Sin empezar, su lugar queda vacío: así los nombres van parejos y la fila no cambia de alto
                    if (avance?.terminado == false) BarraDeAvance(avance.fraccion, Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp)) else Spacer(Modifier.height(12.dp))
                    Spacer(Modifier.height(8.dp))
                    Text(
                        nombreDeLibro(libro),
                        style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    Text(
                        avance?.let { if (it.terminado) "Terminado" else "Faltan ${textoDuracionTotal(it.faltan)}" } ?: detalleDeLibro(libro),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun ListaDeAudiolibros(
    audiolibros: List<Cancion>,
    acciones: AccionesReproductor,
    colecciones: Colecciones,
    seleccion: SeleccionBiblioteca,
    onAtras: () -> Unit
) {
    var buscando by rememberSaveable { mutableStateOf(false) }
    var consulta by rememberSaveable { mutableStateOf("") }
    val foco = LocalFocusManager.current
    fun cancelar() {
        buscando = false
        consulta = ""
        foco.clearFocus()
    }
    // Con una selección abierta, «atrás» la cierra primero; luego la búsqueda y luego la lista
    AtrasEnPestana(enabled = !seleccion.activa, onBack = onAtras)
    AtrasEnPestana(enabled = buscando && !seleccion.activa) { cancelar() }
    LaunchedEffect(seleccion.activa) { if (seleccion.activa) foco.clearFocus() }

    // Por libro y, dentro de cada libro, en orden de sus partes
    val ordenados = remember(audiolibros) { agruparAlbumes(audiolibros).flatMap { it.pistas } }
    val visibles = remember(ordenados, consulta) { buscarAudiolibros(ordenados, consulta) }
    LaunchedEffect(visibles) { seleccion.alcance = visibles.map { claveCancion(it) } }
    // Se quitó el último: no queda nada que mostrar
    LaunchedEffect(audiolibros.isEmpty()) { if (audiolibros.isEmpty()) onAtras() }

    val filas = androidx.compose.foundation.lazy.rememberLazyListState()
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = 24.dp)) {
    EncabezadoDePagina("Audiolibros", onAtras, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    LazyColumn(
        state = filas, contentPadding = PaddingValues(bottom = EspacioFinal), verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.weight(1f).fillMaxWidth().fundirBajoElTitulo { filas.subido() }
    ) {
        item(key = "busqueda") {
            BarraBusqueda(
                consulta = consulta,
                onConsulta = { consulta = it },
                buscando = buscando,
                onActivar = { buscando = true },
                onCancelar = { cancelar() },
                indicacion = "Busca en tus audiolibros"
            )
        }
        if (visibles.isEmpty()) {
            item(key = "nada") {
                Text(
                    "Sin resultados para \"${consulta.trim()}\"",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp)
                )
            }
        }
        itemsIndexed(visibles, key = { _, c -> c.id }) { i, c ->
            val clave = claveCancion(c)
            // La fila ya trae sus márgenes, los mismos que en Biblioteca
            FilaCancionAgrupada(
                c, posicion = i, total = visibles.size,
                favorito = colecciones.esFavorito(c.id),
                seleccionado = seleccion.activa && seleccion.contiene(clave),
                onClick = { if (seleccion.activa) seleccion.alternar(clave) else acciones.reproducir(visibles, i) },
                onMantener = { seleccion.mantener(clave) },
                onAlternar = acciones.alternar
            )
        }
    }
    }
}
