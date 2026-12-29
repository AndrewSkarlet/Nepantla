package com.project.nepantla

import com.project.nepantla.artistas.Artista
import com.project.nepantla.artistas.BibliotecaArtistas
import com.project.nepantla.busqueda.Acceso
import com.project.nepantla.busqueda.EstadoConsulta
import com.project.nepantla.busqueda.CoordinadorBusqueda
import com.project.nepantla.busqueda.local.ProveedorLocal
import com.project.nepantla.busqueda.local.ListaBuscable
import com.project.nepantla.busqueda.buscarSeguro
import com.project.nepantla.busqueda.TipoContenido
import com.project.nepantla.busqueda.RespuestaProveedor
import com.project.nepantla.busqueda.Consulta
import android.widget.Toast
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import androidx.compose.runtime.produceState
import androidx.compose.runtime.State
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import kotlin.math.roundToInt
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// ---------- Búsqueda ----------

// Píldora de búsqueda: "Busca en tu biblioteca" + botón Cancelar al activarse
@Composable
fun BarraBusqueda(
    consulta: String,
    onConsulta: (String) -> Unit,
    buscando: Boolean,
    onActivar: () -> Unit,
    onCancelar: () -> Unit,
    // Botón(es) a un lado de la píldora (p. ej. el filtro); se esconden al buscar
    acciones: (@Composable () -> Unit)? = null,
    // Flotante: la píldora lleva sombra para despegarse del contenido que pasa detrás
    flotante: Boolean = false,
    indicacion: String = "Busca en tu biblioteca"
) {
    val colores = MaterialTheme.colorScheme
    val foco = remember { FocusRequester() }
    LaunchedEffect(buscando) { if (buscando) foco.requestFocus() }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = colores.surfaceContainerHigh,
            shadowElevation = if (flotante) 6.dp else 0.dp,
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 14.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_search),
                    contentDescription = null,
                    tint = colores.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (consulta.isEmpty()) {
                        Text(
                            indicacion,
                            color = colores.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                    BasicTextField(
                        value = consulta,
                        onValueChange = onConsulta,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colores.onSurface),
                        cursorBrush = SolidColor(colores.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(foco)
                            .onFocusChanged { if (it.isFocused) onActivar() }
                    )
                }
                if (consulta.isNotEmpty()) {
                    Text(
                        "✕",
                        color = colores.onSurfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onConsulta("") }
                            .padding(6.dp)
                    )
                }
            }
        }
        AnimatedVisibility(visible = buscando) {
            TextButton(onClick = onCancelar) { Text("Cancelar") }
        }
        // Sin botones no queda su hueco: la píldora llega hasta donde llega lo de abajo
        if (acciones != null) AnimatedVisibility(visible = !buscando) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(10.dp))
                acciones()
            }
        }
    }
}

// ---------- Búsqueda en la biblioteca ----------

// Lo encontrado para una consulta, ya traducido a lo que la pantalla sabe abrir, en orden de
// relevancia dentro de cada grupo
internal class ResultadoBusqueda(
    val consulta: String,
    val artistas: List<Pair<String, List<Cancion>>>,
    val albumes: List<GrupoAlbum>,
    val canciones: List<Cancion>,
    val listas: List<ListaBuscable>,
    // De qué datos de la biblioteca salió (si cambian, se vuelve a buscar)
    private val origen: List<Any>,
    val fallo: Boolean = false,
    // Canciones encontradas por su letra (0.27.0), y con qué índice de letras se buscó
    val letras: List<LetraEncontrada> = emptyList(),
    val versionLetras: Int = 0
) {
    val vacio: Boolean get() = !fallo && artistas.isEmpty() && albumes.isEmpty() && canciones.isEmpty() && listas.isEmpty() && letras.isEmpty()
    fun esDe(
        canciones: List<Cancion>, albumes: List<GrupoAlbum>,
        artistas: List<Pair<String, List<Cancion>>>, listas: List<ListaBuscable>
    ): Boolean = origen[0] === canciones && origen[1] === albumes && origen[2] === artistas && origen[3] == listas
}

// Una canción y la línea de su letra. `ms`: cuándo se canta (null = letra sin sincronizar)
class LetraEncontrada(val cancion: Cancion, val linea: String, val ms: Long?)

// Tope por tipo de contenido; con búsqueda difusa conviene no devolver miles de coincidencias débiles
internal const val LIMITE_RESULTADOS = 300
private const val TIEMPO_MAXIMO_BUSQUEDA_MS = 5_000L

// Pregunta al proveedor de la biblioteca local (índice ya construido) y traduce sus resultados
// a lo que abre la pantalla. Se llama fuera del hilo principal. Sustituye a la antigua
// comparación por subcadenas: ahora también tolera erratas, orden distinto de palabras,
// y busca por álbum; ver busqueda/.
internal suspend fun buscarEnLocal(
    q: String,
    canciones: List<Cancion>,
    albumes: List<GrupoAlbum>,
    artistas: List<Pair<String, List<Cancion>>>,
    listas: List<ListaBuscable>
): ResultadoBusqueda {
    val origen = listOf<Any>(canciones, albumes, artistas, listas)
    val biblioteca = BusquedaLocal.de(canciones, albumes, artistas)
    val versionLetras = LetrasBiblioteca.version
    // Hoy solo está conectado el proveedor local; otros se añadirán a esta lista sin tocar nada más
    val coordinador = CoordinadorBusqueda(ProveedorLocal(biblioteca.indice, { listas }, letras = { LetrasBiblioteca.actual }), tiempoPorProveedorMs = TIEMPO_MAXIMO_BUSQUEDA_MS)
    val federada = coordinador.buscar(Consulta(q, limite = LIMITE_RESULTADOS))
    if (federada.estados.any { it is EstadoConsulta.Fallo && it.proveedorId == ProveedorLocal.ID }) {
        return ResultadoBusqueda(q, emptyList(), emptyList(), emptyList(), emptyList(), origen, fallo = true)
    }
    val porLista = listas.associateBy { it.clave }
    val rArtistas = ArrayList<Pair<String, List<Cancion>>>()
    val rAlbumes = ArrayList<GrupoAlbum>()
    val rCanciones = ArrayList<Cancion>()
    val rListas = ArrayList<ListaBuscable>()
    val rLetras = ArrayList<LetraEncontrada>()
    // La pantalla solo sabe abrir lo local; los resultados de otras fuentes se mostrarán cuando exista su interfaz
    for (r in federada.resultados.filter { it.acceso is Acceso.Local }) {
        when (r.tipo) {
            TipoContenido.CANCION -> r.idOriginal.toLongOrNull()?.let { biblioteca.cancionPorId[it] }?.let { rCanciones += it }
            TipoContenido.ALBUM -> biblioteca.albumPorClave[r.idOriginal]?.let { rAlbumes += it }
            TipoContenido.ARTISTA -> biblioteca.artistaPorNombre[r.idOriginal]?.let { rArtistas += r.idOriginal to it }
            TipoContenido.LISTA -> porLista[r.idOriginal]?.let { rListas += it }
            TipoContenido.LETRA -> r.idOriginal.toLongOrNull()?.let { biblioteca.cancionPorId[it] }
                ?.let { rLetras += LetraEncontrada(it, r.detalle.orEmpty(), r.posicionMs) }
        }
    }
    return ResultadoBusqueda(q, rArtistas, rAlbumes, rCanciones, rListas, origen, letras = rLetras, versionLetras = versionLetras)
}

// Espera tras la última tecla antes de buscar (solo mientras se escribe)
internal const val ESPERA_TECLEO_MS = 120L

// Busca fuera del hilo principal. Mientras se escribe, cada tecla cancela la búsqueda
// anterior y espera un momento a que se deje de escribir; la primera búsqueda y los
// cambios de la biblioteca no esperan. Mientras llega el resultado se conserva el
// anterior (null = todavía no hay ninguno para mostrar).
@Composable
internal fun rememberResultadosBusqueda(
    q: String,
    canciones: List<Cancion>,
    albumes: List<GrupoAlbum>,
    artistas: List<Pair<String, List<Cancion>>>,
    listas: List<ListaBuscable>,
    calculo: CoroutineDispatcher = Dispatchers.Default,
    buscar: suspend (String, List<Cancion>, List<GrupoAlbum>, List<Pair<String, List<Cancion>>>, List<ListaBuscable>) -> ResultadoBusqueda = ::buscarEnLocal
): State<ResultadoBusqueda?> {
    // Mientras se leen las letras por primera vez, lo que va llegando aparece sin volver a escribir
    val versionLetras = LetrasBiblioteca.version
    return produceState<ResultadoBusqueda?>(null, q, canciones, albumes, artistas, listas, versionLetras) {
    val previo = value
    if (previo != null && previo.consulta == q && previo.versionLetras == versionLetras && previo.esDe(canciones, albumes, artistas, listas)) return@produceState
    if (previo != null && previo.consulta != q) delay(ESPERA_TECLEO_MS)
    value = withContext(calculo) { buscar(q, canciones, albumes, artistas, listas) }
    }
}

@Composable
fun ResultadosBusqueda(
    canciones: List<Cancion>,
    albumes: List<GrupoAlbum>,
    artistas: List<Pair<String, List<Cancion>>>,
    consulta: String,
    acciones: AccionesReproductor,
    seleccion: SeleccionBiblioteca,   // pulsación larga en una canción
    onAbrirAlbum: (String) -> Unit,   // identidad del álbum
    onAbrirArtista: (String) -> Unit, // identidad del artista
    bibliotecaArtistas: BibliotecaArtistas,
    colecciones: Colecciones,
    listas: List<ListaBuscable>,
    onAbrirLista: (String) -> Unit    // clave de la lista
) {
    val q = consulta.trim()
    if (q.isEmpty()) {
        MensajeSuave("Busca canciones, álbumes, artistas, listas, estaciones de radio o un trozo de la letra")
        return
    }
    val context = LocalContext.current
    remember { Radio.iniciar(context) }
    // El filtrado ya no corre en el hilo principal en cada tecla (ver rememberResultadosBusqueda)
    val resultado = rememberResultadosBusqueda(q, canciones, albumes, artistas, listas).value
    if (resultado == null) {
        IndicadorDeCarga() // nada al principio: solo si tarda
        return
    }
    if (resultado.fallo) {
        MensajeSuave("No se pudo completar la búsqueda. Intenta de nuevo.")
        return
    }
    val estaciones = remember(resultado.consulta, Radio.estaciones) { buscarEstaciones(Radio.estaciones, resultado.consulta) }
    if (resultado.vacio && estaciones.isEmpty()) {
        MensajeSuave("Sin resultados para \"${resultado.consulta}\"")
        return
    }
    val rArtistas = resultado.artistas
    val rAlbumes = resultado.albumes
    val rCanciones = resultado.canciones
    val rListas = resultado.listas
    val rLetras = resultado.letras
    LaunchedEffect(rCanciones) { seleccion.alcance = rCanciones.map { claveCancion(it) } }

    LazyColumn(contentPadding = PaddingValues(bottom = EspacioFinal)) {
        if (rArtistas.isNotEmpty()) {
            item { EncabezadoResultados("Artistas") }
            // Tarjetas pegadas, como la lista de artistas (imagen de 9 lados).
            // Tocar abre la ficha del artista (no reproduce).
            val mostrados = rArtistas.take(5)
            itemsIndexed(mostrados, key = { _, a -> "ar:" + a.first }) { i, (nombre, pistas) ->
                // El mismo artista y la misma imagen que en la lista de Artistas
                val artista = bibliotecaArtistas.porNombre[nombre]
                val imagen = artista?.let { rememberImagenArtista(it) }
                FilaTarjeta(nombre, artista?.let { detalleArtista(it) } ?: textoPistas(pistas.size),
                    imagen?.idCancion ?: pistas.first().id, FormaArtista,
                    primera = i == 0, ultima = i == mostrados.lastIndex, imagen = imagen?.bitmap
                ) { artista?.let { onAbrirArtista(it.id) } }
                if (i < mostrados.lastIndex) Spacer(Modifier.height(3.dp))
            }
        }
        if (rAlbumes.isNotEmpty()) {
            item { EncabezadoResultados("Álbumes") }
            // Tocar abre el álbum para elegir una canción (no reproduce)
            val mostrados = rAlbumes.take(5)
            itemsIndexed(mostrados, key = { _, g -> "al:" + g.clave }) { i, grupo ->
                FilaTarjeta(grupo.nombre, grupo.artista, grupo.pistas.first().id, null,
                    primera = i == 0, ultima = i == mostrados.lastIndex) { onAbrirAlbum(grupo.clave) }
                if (i < mostrados.lastIndex) Spacer(Modifier.height(3.dp))
            }
        }
        if (rListas.isNotEmpty()) {
            item { EncabezadoResultados("Listas") }
            // Tocar abre la lista (tuya o automática); no reproduce
            val mostradas = rListas.take(5)
            itemsIndexed(mostradas, key = { _, l -> "li:" + l.clave }) { i, lista ->
                // La misma portada que en Listas: la imagen que le pusiste, o la de su primera canción (aquí son muy chicas para cuatro)
                val propia = if (lista.automatica) null else rememberPortadaLista(lista.clave)
                FilaTarjeta(
                    lista.titulo,
                    if (lista.automatica) "Lista automática · ${textoPistas(lista.cantidad)}" else "Lista · ${textoPistas(lista.cantidad)}",
                    lista.idPortada, null, primera = i == 0, ultima = i == mostradas.lastIndex,
                    onClick = { onAbrirLista(lista.clave) },
                    imagen = propia
                )
                if (i < mostradas.lastIndex) Spacer(Modifier.height(3.dp))
            }
        }
        if (rCanciones.isNotEmpty()) {
            item { EncabezadoResultados("Canciones") }
            // Mismas filas agrupadas que la lista de canciones de la biblioteca
            itemsIndexed(rCanciones, key = { _, c -> "c:" + c.id }) { i, c ->
                FilaCancionAgrupada(
                    c, posicion = i, total = rCanciones.size,
                    favorito = colecciones.esFavorito(c.id),
                    seleccionado = seleccion.activa && seleccion.contiene(claveCancion(c)),
                    onClick = { if (seleccion.activa) seleccion.alternar(claveCancion(c)) else acciones.reproducir(rCanciones, i) },
                    onMantener = { seleccion.mantener(claveCancion(c)) },
                    onAlternar = acciones.alternar
                )
                if (i < rCanciones.lastIndex) Spacer(Modifier.height(3.dp))
            }
        }
        if (estaciones.isNotEmpty()) {
            item { EncabezadoResultados("Radio") }
            // Como en su pestaña: tocarla la pone y abre su reproductor
            itemsIndexed(estaciones, key = { _, e -> "ra:" + e.id }) { i, e ->
                FilaEstacionEncontrada(e, i, estaciones.size)
                if (i < estaciones.lastIndex) Spacer(Modifier.height(3.dp))
            }
        }
        if (rLetras.isNotEmpty()) {
            item { EncabezadoResultados("Letras") }
            // Tocar reproduce esa canción desde la línea encontrada (si la letra está sincronizada)
            itemsIndexed(rLetras, key = { _, l -> "le:" + l.cancion.id }) { i, l ->
                FilaLetraEncontrada(l, primera = i == 0, ultima = i == rLetras.lastIndex) {
                    acciones.reproducir(rLetras.map { it.cancion }, i, l.ms ?: 0L)
                }
                if (i < rLetras.lastIndex) Spacer(Modifier.height(3.dp))
            }
        }
    }
}

// TEMPORAL, sin diseño (Andrew): la canción y, debajo, la línea encontrada
@Composable
private fun FilaLetraEncontrada(l: LetraEncontrada, primera: Boolean, ultima: Boolean, onClick: () -> Unit) {
    val colores = MaterialTheme.colorScheme
    val (grande, chica) = 28.dp to 6.dp
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .clip(
                RoundedCornerShape(
                    topStart = if (primera) grande else chica, topEnd = if (primera) grande else chica,
                    bottomStart = if (ultima) grande else chica, bottomEnd = if (ultima) grande else chica
                )
            )
            .background(colores.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Caratula(l.cancion.titulo, tamano = 48.dp, esquinas = 12.dp, forma = null, id = l.cancion.id, resolucionMax = 144)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("«${l.linea}»", style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(l.cancion.titulo, l.cancion.artista, l.ms?.let { textoDuracion(it) }).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium, color = colores.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// Un indicador discreto que solo aparece si la búsqueda tarda más de un momento
@Composable
private fun IndicadorDeCarga() {
    val visible by produceState(false) { delay(400); value = true }
    if (visible) {
        Box(Modifier.fillMaxSize().padding(top = 48.dp), contentAlignment = Alignment.TopCenter) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(28.dp))
        }
    }
}

@Composable
internal fun EncabezadoResultados(texto: String) {
    Text(
        texto,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp)
    )
}

@Composable
internal fun MensajeSuave(texto: String) {
    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 48.dp, start = 32.dp, end = 32.dp)
    ) {
        Text(
            texto,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}
