package com.project.nepantla

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.key
import com.project.nepantla.artistas.fichas.AvisoDescarga
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import android.content.ClipData
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import android.widget.Toast
import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star
import androidx.graphics.shapes.toPath
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin


// ---------- Ajustes ----------
//
// Inicio con las secciones del diseño y una página por función; «atrás» regresa a la de la que salió. «Opciones
// avanzadas» muestra lo técnico de Sonido, que casi nadie necesita.
// Lo del audio vive en la pestaña Sonido (PantallaSonido.kt) desde la interfaz 0.29.0.

private const val GRUPO_NEPANTLA = "Nepantla"

internal enum class SeccionAjustes(
    val titulo: String, val subtitulo: String, @param:DrawableRes val icono: Int, val grupo: String?,
    val padre: SeccionAjustes? = null
) {
    PERFIL("Perfil", "Tu nombre, foto y dispositivos", R.drawable.ic_artist, ""),
    APARIENCIA("Apariencia", "Luz, tema y color", R.drawable.ic_palette, "Tu app"),
    COMPORTAMIENTO("Mientras suena", "Visualizador, video y vibración", R.drawable.ic_waveform, "Tu app"),
    BIBLIOTECA("Biblioteca", "Carpetas, artistas y análisis", R.drawable.ic_folder, "Tu app"),
    CONECTAR("Juntos", "Otros teléfonos y modo fiesta", R.drawable.ic_smartphone, "Tu app"),
    RESPALDO("Respaldo", "Guarda y restaura lo tuyo", R.drawable.ic_file_download, "Tu app"),
    EXTENSIONES("Extensiones", "De otras apps", R.drawable.ic_add, "Tu app"),
    ACERCA("Acerca de", "Versiones, ayuda y créditos", R.drawable.ic_info, GRUPO_NEPANTLA),
    // Solo se ve si se activó (Depuracion.kt)
    DEPURACION("Nepantla Depuración", "El motor en vivo, consola y grabación", R.drawable.ic_stats, GRUPO_NEPANTLA),

    // Páginas dentro de otra
    TEMAS("Temas", "Hechos por ti o por otros", R.drawable.ic_palette, null, padre = APARIENCIA),
    CARPETAS("Carpetas elegidas", "De dónde sale tu música", R.drawable.ic_folder, null, padre = BIBLIOTECA),
    PUNTUAR("Puntuar canciones", "Con favoritas, «Me gusta» o estrellas", R.drawable.ic_estrella, null, padre = BIBLIOTECA),
    ANALIZADOR("Analizar mi música", "Archivos dañados, ritmo y tono", R.drawable.ic_analyze, null, padre = BIBLIOTECA),
    NOVEDADES("Novedades", "Lo nuevo y lo corregido", R.drawable.ic_sparkle, null, padre = ACERCA),
    DESARROLLO("Acerca de", "Sobre el desarrollo de Nepantla", R.drawable.ic_info, null, padre = ACERCA),
    REPORTAR("Reportar un problema", "Cuéntanos qué falló", R.drawable.ic_flag, null, padre = ACERCA),
    PRIVACIDAD("Política de privacidad", "Qué se guarda y qué sale de tu teléfono", R.drawable.ic_shield, null, padre = ACERCA),
    CODIGO("Código fuente", "Dónde descargar el código de las librerías", R.drawable.ic_code, null, padre = ACERCA),
    LICENCIAS("Licencias", "Textos completos y autores", R.drawable.ic_check, null, padre = ACERCA),
    TECNOLOGIAS("Tecnologías", "Lo que otras personas hicieron y Nepantla usa", R.drawable.ic_vinyl, null, padre = ACERCA);

    // Cuántas páginas hay por encima: decide hacia qué lado se desliza
    val nivel: Int get() = if (padre == null) 1 else 1 + padre.nivel
}

// Lo que se ve en el inicio, en orden: título del grupo (vacío: sin título) y sus filas
internal fun gruposDeAjustes(depuracion: Boolean): List<Pair<String, List<SeccionAjustes>>> =
    SeccionAjustes.entries
        .filter { it.grupo != null && (depuracion || it != SeccionAjustes.DEPURACION) }
        .groupBy { it.grupo!! }.toList()

@Composable
fun PantallaAjustes(
    acciones: AccionesReproductor? = null,
    canciones: List<Cancion> = emptyList(),
    colecciones: Colecciones
) {
    var abierta by rememberSaveable { mutableStateOf<SeccionAjustes?>(null) }
    val scrollLista = rememberScrollState()
    var buscando by rememberSaveable { mutableStateOf(false) }
    var consulta by rememberSaveable { mutableStateOf("") }
    val foco = LocalFocusManager.current
    val dejarDeBuscar = { buscando = false; consulta = ""; foco.clearFocus() }
    BackHandler(enabled = buscando) { dejarDeBuscar() }
    // Va después: con una página abierta desde la búsqueda, «atrás» vuelve a los resultados
    BackHandler(enabled = abierta != null) { abierta = abierta?.padre }
    AlReseleccionar { if (abierta != null) abierta = null else if (buscando) dejarDeBuscar() else scrollLista.animateScrollTo(0) }
    // Como pasar de pantalla: la nueva entra desde la derecha; al volver, al revés
    AnimatedContent(
        targetState = abierta,
        transitionSpec = {
            val avanza = (targetState?.nivel ?: 0) > (initialState?.nivel ?: 0)
            val muelle = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset(1, 1))
            (slideInHorizontally(muelle) { if (avanza) it else -it / 3 } + fadeIn(tween(220))) togetherWith
                (slideOutHorizontally(muelle) { if (avanza) -it / 3 else it } + fadeOut(tween(160)))
        },
        label = "paginaAjustes"
    ) { seccion ->
        // Perfil es la misma pantalla que se abre desde el saludo de Inicio
        if (seccion == SeccionAjustes.PERFIL) {
            Box(Modifier.fillMaxSize()) { PantallaPerfil(canciones, colecciones, onAtras = { abierta = null }) }
            return@AnimatedContent
        }
        // Con scroll: el mini reproductor y la barra de pestañas ya no tapan las últimas opciones
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(if (seccion == null) scrollLista else rememberScrollState())
                .statusBarsPadding()
                .padding(top = 24.dp, bottom = EspacioFinal)
        ) {
            var juntos by rememberSaveable { mutableStateOf(PaginaJuntos.INICIO) }
            val pedidoDeTema = remember { mutableStateOf<PedidoDeTema?>(null) }
            when {
                seccion == SeccionAjustes.CONECTAR -> EncabezadoDePagina(juntos.titulo, { if (juntos == PaginaJuntos.INICIO) abierta = null else juntos = PaginaJuntos.INICIO }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                seccion != null -> EncabezadoDePagina(seccion.titulo, { abierta = seccion.padre }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), "Volver a ${seccion.padre?.titulo ?: "Ajustes"}") {
                    if (seccion == SeccionAjustes.TEMAS) {
                        IconoDeEncabezado(R.drawable.ic_folder, "Abrir un tema") { pedidoDeTema.value = PedidoDeTema.ABRIR }
                        IconoDeEncabezado(R.drawable.ic_add, "Crear un tema") { pedidoDeTema.value = PedidoDeTema.CREAR }
                    }
                }
                // El campo solo mientras se busca, como en Biblioteca
                buscando -> BarraBusqueda(consulta, { consulta = it }, true, onActivar = {}, onCancelar = dejarDeBuscar, indicacion = "Busca un ajuste")
                else -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
                    Text("Ajustes", Modifier.weight(1f), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    IconoDeEncabezado(R.drawable.ic_search, "Buscar un ajuste") { buscando = true }
                }
            }
            Spacer(Modifier.height(8.dp))
            // Cada página: secciones de filas agrupadas (FilasAjustes.kt)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                when (seccion) {
                    null -> if (buscando) ResultadosDeAjustes(consulta) { foco.clearFocus(); abierta = it } else InicioDeAjustes { abierta = it }
                    SeccionAjustes.CONECTAR -> AjustesConectar(juntos) { juntos = it }
                    SeccionAjustes.APARIENCIA -> AjustesApariencia { abierta = SeccionAjustes.TEMAS }
                    SeccionAjustes.BIBLIOTECA -> AjustesBiblioteca(canciones, colecciones) { abierta = it }
                    SeccionAjustes.CARPETAS -> AjustesCarpetas()
                    SeccionAjustes.PUNTUAR -> AjustesPuntuar(colecciones)
                    SeccionAjustes.COMPORTAMIENTO -> AjustesComportamiento()
                    SeccionAjustes.RESPALDO -> AjustesRespaldo()
                    SeccionAjustes.ANALIZADOR -> AjustesAnalizador()
                    SeccionAjustes.ACERCA -> AjustesAcercaDe { abierta = it }
                    SeccionAjustes.NOVEDADES -> AjustesNovedades()
                    SeccionAjustes.DESARROLLO -> AjustesDesarrollo()
                    SeccionAjustes.REPORTAR -> AjustesReportar()
                    SeccionAjustes.PRIVACIDAD -> AjustesPrivacidad()
                    SeccionAjustes.CODIGO -> AjustesCodigoFuente()
                    SeccionAjustes.LICENCIAS -> AjustesLicencias()
                    SeccionAjustes.TECNOLOGIAS -> AjustesTecnologias()
                    SeccionAjustes.TEMAS -> AjustesTemas(pedidoDeTema)
                    SeccionAjustes.EXTENSIONES -> AjustesExtensiones()
                    SeccionAjustes.DEPURACION -> AjustesDepuracion { abierta = null }
                    SeccionAjustes.PERFIL -> {}
                }
            }
        }
    }
}

@Composable
private fun InicioDeAjustes(onAbrir: (SeccionAjustes) -> Unit) {
    val context = LocalContext.current
    val avanzado = AjustesAudio.modoAudio == ModoAudio.AVANZADO
    var preguntando by remember { mutableStateOf(false) }
    val subtitulos = subtitulosDeAjustes()
    gruposDeAjustes(Depuracion.activa).forEach { (grupo, secciones) ->
        if (grupo.isNotEmpty()) TituloSeccion(grupo)
        if (grupo == GRUPO_NEPANTLA) GrupoDeFilas {
            fila("avanzadas") {
                // Avanzado es también el modo de salida Avanzado. Al apagarlo se conserva lo elegido
                FilaInterruptor("Opciones avanzadas", "Para toda la app: muestra más detalles técnicos", avanzado, icono = R.drawable.ic_tune) {
                    if (!it) AjustesAudio.cambiarModoAudio(AjustesAudio.modoAlSalirDeAvanzado())
                    else if (PreferenciasVisuales.aceptoAvanzado) AjustesAudio.cambiarModoAudio(ModoAudio.AVANZADO)
                    else preguntando = true
                }
            }
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            secciones.forEachIndexed { i, s ->
                key(s) { TarjetaSeccion(s, subtitulos[s] ?: s.subtitulo, i, secciones.size) { onAbrir(s) } }
            }
        }
    }
    if (preguntando) DialogoPregunta(
        "¿Activar las opciones avanzadas?", "Vas a modificar parámetros de la reproducción y el comportamiento del motor, bajo tu propio riesgo.",
        "Entiendo, continuar", "Mejor no", onRechazar = { preguntando = false }
    ) {
        preguntando = false
        PreferenciasVisuales.aceptarAvanzado(context)
        AjustesAudio.cambiarModoAudio(ModoAudio.AVANZADO)
    }
}

// Lo que cada una tiene puesto ahora. La que no esté aquí lleva su subtítulo de siempre
@Composable
private fun subtitulosDeAjustes(): Map<SeccionAjustes, String> {
    val context = LocalContext.current
    val datos by produceState<Triple<Long, Long?, Int>?>(null) {
        value = withContext(Dispatchers.IO) {
            Triple(
                Historial.delMes(context, Historial.mes()).values.sumOf { it.segundos } / 60, RespaldoAutomatico.ultimo(context),
                Extensiones.externas(context).count { Extensiones.confianza(it) == Confianza.ACEPTADA }
            )
        }
    }
    return buildMap {
        put(SeccionAjustes.APARIENCIA, "${modoEnUso().titulo} · ${TemasUsuario.elegido?.nombre ?: SIN_TEMA}")
        put(SeccionAjustes.ACERCA, "Nepantla ${BuildConfig.VERSION_NAME}")
        datos?.let { (minutos, ultimo, activas) ->
            if (minutos > 0) put(SeccionAjustes.PERFIL, if (minutos == 1L) "1 minuto este mes" else "$minutos minutos este mes")
            if (ultimo != null) put(SeccionAjustes.RESPALDO, "El último automático, ${haceCuantosDias(ultimo, System.currentTimeMillis())}")
            if (activas > 0) put(SeccionAjustes.EXTENSIONES, "$activas de otras apps")
        }
    }
}

// Por fecha y no por horas: lo de anoche es «ayer» aunque hayan pasado ocho
internal fun haceCuantosDias(momento: Long, ahora: Long, zona: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
    fun dia(ms: Long) = Math.floorDiv(ms + zona.getOffset(ms), 86_400_000L)
    val dias = dia(ahora) - dia(momento)
    // Con el reloj atrasado saldría negativo
    return if (dias <= 0) "hoy" else if (dias == 1L) "ayer" else "hace $dias días"
}

@Composable
private fun TarjetaSeccion(s: SeccionAjustes, subtitulo: String, i: Int, total: Int, onClick: () -> Unit) {
    // Expressive: al presionar, la tarjeta se vuelve píldora con rebote
    val toque = remember { MutableInteractionSource() }
    val presionada by toque.collectIsPressedAsState()
    val arriba by animateDpAsState(esquina(if (presionada) 36 else if (i == 0) 24 else 8), spring(dampingRatio = 0.6f), label = "arriba")
    val abajo by animateDpAsState(esquina(if (presionada) 36 else if (i == total - 1) 24 else 8), spring(dampingRatio = 0.6f), label = "abajo")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(
                RoundedCornerShape(
                    topStart = arriba.coerceAtLeast(0.dp), topEnd = arriba.coerceAtLeast(0.dp),
                    bottomStart = abajo.coerceAtLeast(0.dp), bottomEnd = abajo.coerceAtLeast(0.dp)
                )
            )
            .background(colorTarjeta())
            .clickable(interactionSource = toque, indication = androidx.compose.foundation.LocalIndication.current, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        // La foto, como en el saludo
        if (s == SeccionAjustes.PERFIL) AvatarPerfil(56.dp) else IconoEnContenedor(s.icono)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(if (s == SeccionAjustes.PERFIL) PerfilUsuario.nombre else s.titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitulo, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun AjustesSalidas() {
    val context = LocalContext.current
    SeccionDeFilas("Salida de audio") {
        fila("pildora") {
            FilaInterruptor(
                "Ver la salida en el reproductor",
                "Agrega el mezclador de Android y su frecuencia",
                AjustesAudio.pildoraMuestraRuta, icono = R.drawable.ic_info
            ) { AjustesAudio.cambiarPildoraMuestraRuta(it) }
        }
        fila("cambiar") {
            FilaAjuste(
                "Cambiar salida de audio",
                RutaSalidaActual.texto ?: "Abre el selector de salida del sistema",
                icono = R.drawable.ic_speaker,
                onClick = { abrirSalidaDeAudio(context) }
            )
        }
    }
}

// ---------- Biblioteca → Artistas ----------
//
// Dos opciones INDEPENDIENTES (las portadas como foto de artista, que no usan internet, van en «Tu gusto»):
//  · enriquecer con MusicBrainz: servicio externo opcional (apagado de fábrica);
//  · fotos y descripciones: de internet, opcional (apagado de fábrica). FichasInternet.kt
@Composable
internal fun AjustesDeArtistas(canciones: List<Cancion>) {
    val context = LocalContext.current
    val almacenMb = remember { EnriquecimientoArtistas.almacen(context) }
    val versionMb by almacenMb.version.collectAsState()
    val firmaMb = remember(versionMb) { EnriquecimientoArtistas.firma(context) }
    // Con lo que MusicBrainz ya confirmó (si algo), como en Biblioteca
    val artistas = remember(canciones, firmaMb) { EnriquecimientoArtistas.agrupar(context, canciones, agruparAlbumes(canciones)) }
    var avisando by remember { mutableStateOf(false) }
    var avisandoFotos by remember { mutableStateOf(false) }
    var borrandoMb by remember { mutableStateOf(false) }
    var borrandoFotos by remember { mutableStateOf(false) }
    val mb = AjustesArtistas.enriquecerMusicBrainz
    val fotos = AjustesArtistas.fotosDeInternet

    val filasMb = if (mb) filasDeMusicBrainz(artistas) else null

    SeccionDeFilas("Desde internet") {
        fila("musicbrainz") {
            FilaInterruptor(
                "Completar con MusicBrainz",
                "Identifica a tus artistas en MusicBrainz y guarda su identificador, tipo, país y año de inicio. Es opcional y no trae fotografías ni descripciones",
                mb,
                icono = R.drawable.ic_info
            ) {
                if (it) avisando = true
                else { AjustesArtistas.cambiarMusicBrainz(false); EnriquecimientoArtistas.apagar(context) }
            }
        }
        fila("fotos") {
            FilaInterruptor(
                "Fotos y descripciones",
                "Baja de internet la foto y la historia de tus artistas y álbumes, y la portada de los álbumes que no tienen. La imagen que tú elijas siempre tiene prioridad",
                fotos,
                icono = R.drawable.ic_image
            ) {
                if (it) avisandoFotos = true
                else { AjustesArtistas.cambiarFotosDeInternet(false); FichasInternet.detener(); Caratulas.olvidarTodo() }
            }
        }
        if (mb || fotos) fila("datos") {
            FilaInterruptor(
                "Permitir datos móviles",
                if (AjustesArtistas.permitirDatosMoviles) "Consulta también con datos móviles" else "Solo con Wi-Fi",
                AjustesArtistas.permitirDatosMoviles,
                icono = R.drawable.ic_smartphone
            ) { AjustesArtistas.cambiarDatosMoviles(it) }
        }
        if (fotos) fila("descargar") { FilaDescargarFichas(artistas, canciones) }
        filasMb?.invoke(this)
    }
    // Al final de la sección, como todo lo que borra
    if (fotos) BotonReiniciar("Borrar fotos y descripciones") { borrandoFotos = true }
    if (mb) BotonReiniciar("Borrar datos de MusicBrainz") { borrandoMb = true }

    if (borrandoMb) {
        DialogoPregunta(
            "¿Borrar los datos de MusicBrainz?",
            "Se quitan los identificadores y datos guardados en este teléfono. Tu biblioteca no cambia. Podrás volver a identificar a tus artistas cuando quieras.",
            "Borrar", "Cancelar", peligro = true, onRechazar = { borrandoMb = false }
        ) { borrandoMb = false; EnriquecimientoArtistas.borrarDatos(context) }
    }
    if (borrandoFotos) {
        DialogoPregunta(
            "¿Borrar las fotos y descripciones?",
            "Se quitan las que se bajaron de internet. Tu música, tus portadas y las imágenes que elegiste no cambian. Mientras la opción siga encendida, se bajan otra vez al abrir cada artista o álbum.",
            "Borrar", "Cancelar", peligro = true, onRechazar = { borrandoFotos = false }
        ) {
            borrandoFotos = false
            FichasInternet.borrar(context)
            // Los identificadores que hicieron falta para bajarlas: con MusicBrainz apagado no hay otro botón que los borre
            if (!mb) EnriquecimientoArtistas.borrarDatos(context)
        }
    }

    if (avisandoFotos) {
        AlertDialog(
            onDismissRequest = { avisandoFotos = false },
            title = { BarrasDeHoja(ajustarBordes = false); Text("Fotos y descripciones") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Qué se envía", style = MaterialTheme.typography.titleSmall)
                    Text("Al abrir un artista o un álbum, o al descargar todos, se envía su nombre a musicbrainz.org para identificarlo; si varios artistas se llaman igual, " +
                        "también hasta 3 títulos de sus álbumes. Con el resultado se piden la descripción a Wikipedia, la foto a Wikimedia Commons (mediante Wikidata) y, " +
                        "solo si el álbum no tiene portada, una a Cover Art Archive, que está en Internet Archive.")
                    Text("Qué no se envía", style = MaterialTheme.typography.titleSmall)
                    Text("Ni archivos, ni tus listas, historial o datos personales. Como cualquier sitio web, esos servicios reciben tu dirección IP y " +
                        "pueden saber qué artistas y álbumes se consultan desde ella.")
                    Text("Qué se guarda", style = MaterialTheme.typography.titleSmall)
                    Text("Las fotos, los textos y las portadas quedan en tu teléfono para verlos sin conexión. Tus archivos de música no se modifican, y puedes borrar todo cuando quieras. " +
                        "Si hay duda sobre cuál es, no se muestra nada. Por defecto solo se usa Wi-Fi.")
                }
            },
            confirmButton = {
                TextButton(onClick = { avisandoFotos = false; AjustesArtistas.cambiarFotosDeInternet(true); Caratulas.portadasNuevas() }) { Text("Activar") }
            },
            dismissButton = { TextButton(onClick = { avisandoFotos = false }) { Text("Cancelar") } }
        )
    }

    if (avisando) {
        AlertDialog(
            onDismissRequest = { avisando = false },
            title = { BarrasDeHoja(ajustarBordes = false); Text("Enriquecer con MusicBrainz") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Qué se envía", style = MaterialTheme.typography.titleSmall)
                    Text("A musicbrainz.org se envía el nombre de cada artista de tu biblioteca, en minúsculas y sin acentos; " +
                        "también el de los colaboradores que aparecen en los créditos y aún no se han podido identificar. " +
                        "Solo si varios artistas de MusicBrainz tienen ese mismo nombre, se envían además hasta 3 títulos de álbumes de ese artista para distinguirlos.")
                    Text("Qué no se envía", style = MaterialTheme.typography.titleSmall)
                    Text("Ni canciones, ni rutas o nombres de archivo, ni tus listas, historial o datos personales. " +
                        "Como en cualquier sitio web, el servicio recibe tu dirección IP.")
                    Text("Qué se guarda", style = MaterialTheme.typography.titleSmall)
                    Text("El identificador (MBID), el tipo, el país y el año de inicio quedan en tu teléfono para no repetir consultas. " +
                        "Puedes borrarlos cuando quieras. Por defecto solo se usa Wi-Fi.")
                }
            },
            confirmButton = {
                TextButton(onClick = { avisando = false; AjustesArtistas.cambiarMusicBrainz(true) }) { Text("Activar") }
            },
            dismissButton = { TextButton(onClick = { avisando = false }) { Text("Cancelar") } }
        )
    }
}

// Una espera de unos segundos es normal (los servicios la piden seguido) y contarla hace parpadear el texto: solo se dice la que dura
@Composable
private fun avisoQueDura(aviso: String?): String? {
    var visible by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(aviso) {
        if (aviso != null) delay(10_000)
        visible = aviso
    }
    return visible
}

// Bajar las de toda la biblioteca, con su avance. Sin tocarla, se bajan al abrir cada artista o álbum
@Composable
private fun FilaDescargarFichas(artistas: com.project.nepantla.artistas.BibliotecaArtistas, canciones: List<Cancion>) {
    val context = LocalContext.current
    val estado by FichasInternet.estado.collectAsState()
    val aviso = avisoQueDura(when (estado.aviso) {
        AvisoDescarga.SIN_RED -> if (AjustesArtistas.permitirDatosMoviles) "Esperando conexión" else "Esperando conexión Wi-Fi"
        AvisoDescarga.SIN_RESPUESTA -> "No responden, se vuelve a intentar"
        AvisoDescarga.OCUPADO -> "Los servicios están ocupados, sigue en un momento"
        null -> null
    })
    if (estado.activa) {
        FilaAjuste("Detener la descarga", "Lo que ya se bajó se queda", icono = R.drawable.ic_stop, onClick = { FichasInternet.detener() })
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LinearProgressIndicator(progress = { estado.hechos.toFloat() / estado.total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
            Text(
                (aviso ?: "Buscando fotos y descripciones") + " · ${estado.hechos} de ${estado.total}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        val guardadas = FichasInternet.cuantas()
        FilaAjuste(
            "Descargar las que faltan",
            when {
                estado.total > 0 && estado.conError > 0 -> "Terminó: $guardadas con foto o descripción, y ${estado.conError} no respondieron"
                estado.total > 0 -> "Terminó: $guardadas con foto o descripción. De los demás no se encontró, o hubo duda sobre cuál es"
                guardadas > 0 -> "$guardadas con foto o descripción. Puede tardar unos segundos por cada una"
                else -> "Las de toda tu biblioteca. Puede tardar unos segundos por cada una"
            },
            icono = R.drawable.ic_file_download,
            onClick = { FichasInternet.descargarTodas(context, artistas, agruparAlbumes(canciones)) }
        )
    }
}

// Las filas de MusicBrainz dentro de «Artistas»: avance, acciones y posibles duplicados
@Composable
private fun filasDeMusicBrainz(artistas: com.project.nepantla.artistas.BibliotecaArtistas): FilasDeSeccion.() -> Unit {
    val context = LocalContext.current
    val almacen = remember { EnriquecimientoArtistas.almacen(context) }
    val cola = remember { EnriquecimientoArtistas.cola(context) }
    val version by almacen.version.collectAsState()
    val estado by cola.estado.collectAsState()
    // Lo que se consulta: nombres sin resolver (candidatos) e identidades verificadas
    val claves = remember(artistas) { EnriquecimientoArtistas.trabajos(artistas).map { it.clave } }
    val nombres = remember(artistas) { artistas.artistas.associate { it.clave to it.nombre } + artistas.candidatos.associate { it.clave to it.nombre } }
    val resumen = remember(version, claves, estado.hechosEstaVez, estado.fase) { almacen.resumen(claves, System.currentTimeMillis()) }
    val duplicados = remember(version, claves) { almacen.posiblesDuplicados(claves) }
    val avance = estado
    val fase = avance.fase
    val activa = fase == com.project.nepantla.artistas.musicbrainz.FaseCola.EJECUTANDO ||
        fase == com.project.nepantla.artistas.musicbrainz.FaseCola.ESPERANDO_RED ||
        fase == com.project.nepantla.artistas.musicbrainz.FaseCola.SIN_RESPUESTA ||
        fase == com.project.nepantla.artistas.musicbrainz.FaseCola.OCUPADO
    val pausada = fase == com.project.nepantla.artistas.musicbrainz.FaseCola.PAUSADA
    val aviso = avisoQueDura(when (fase) {
        com.project.nepantla.artistas.musicbrainz.FaseCola.ESPERANDO_RED -> if (AjustesArtistas.permitirDatosMoviles) "Esperando conexión" else "Esperando conexión Wi-Fi"
        com.project.nepantla.artistas.musicbrainz.FaseCola.SIN_RESPUESTA -> "MusicBrainz no responde, se vuelve a intentar" + (avance.motivo?.let { " (${it.take(80)})" } ?: "")
        com.project.nepantla.artistas.musicbrainz.FaseCola.OCUPADO -> "MusicBrainz está ocupado, sigue en un momento"
        else -> null
    })

    val detalle = buildList {
        if (resumen.ambiguos > 0) add("${resumen.ambiguos} ambiguos")
        if (resumen.sinCoincidencia > 0) add("${resumen.sinCoincidencia} sin coincidencia")
        if (resumen.errores > 0) add("${resumen.errores} con error")
        if (resumen.pendientes > 0) add("${resumen.pendientes} pendientes")
    }.joinToString(" · ")

    return {
        fila("avance") {
            FilaAjuste("${resumen.resueltos} de ${resumen.total} identificados", detalle.ifEmpty { null }, icono = R.drawable.ic_stats)
            if (activa || pausada) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (avance.totalEstaVez > 0) {
                        LinearProgressIndicator(
                            progress = { avance.hechosEstaVez.toFloat() / avance.totalEstaVez },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Text(
                        (if (pausada) "En pausa" else aviso ?: "Buscando artistas") + " · ${avance.hechosEstaVez} de ${avance.totalEstaVez}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        fila("cola") {
            when {
                activa -> FilaAjuste("Pausar", "Puedes continuar después", icono = R.drawable.ic_pause,
                    onClick = { EnriquecimientoArtistas.pausar(context) })
                pausada -> FilaAjuste("Reanudar", "Sigue donde se quedó", icono = R.drawable.ic_play,
                    onClick = { EnriquecimientoArtistas.reanudar(context) })
                else -> {
                    val primera = resumen.resueltos == 0 && resumen.pendientes == resumen.total
                    FilaAjuste(
                        if (primera) "Identificar artistas" else "Continuar",
                        if (resumen.pendientes > 0) "Consulta los ${resumen.pendientes} que faltan" else "No queda ninguno pendiente",
                        icono = R.drawable.ic_play,
                        habilitada = resumen.pendientes > 0,
                        onClick = { EnriquecimientoArtistas.iniciar(context, artistas) }
                    )
                }
            }
        }
        if (resumen.sinCoincidencia + resumen.errores > 0) fila("reintentar") {
            FilaAjuste(
                "Reintentar los que fallaron", "Vuelve a consultar los que no tuvieron coincidencia o dieron error",
                icono = R.drawable.ic_restablecer,
                onClick = { EnriquecimientoArtistas.reintentar(context, artistas) }
            )
        }
        if (duplicados.isNotEmpty()) fila("duplicados") {
            FilaAjuste(
                "Posibles duplicados",
                "Comparten identificador en MusicBrainz. Es solo informativo: no se fusionan.\n" +
                    duplicados.take(20).joinToString("\n") { d -> "• " + d.claves.joinToString(" ≈ ") { nombres[it] ?: it } },
                icono = R.drawable.ic_artist
            )
        }
    }
}
