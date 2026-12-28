package com.project.nepantla

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.FileProvider
import com.project.nepantla.busqueda.Normalizacion
import com.project.nepantla.red.AjustesFiesta
import com.project.nepantla.red.CuadrosQr
import com.project.nepantla.red.EnFiesta
import com.project.nepantla.red.Ficha
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- Modo fiesta: las pantallas (Interfaz 0.21.0) ----------
//
// Quien toca ve su invitación, a sus invitados y la fila; el invitado, lo que suena, la música y la fila. Todo pasa por
// Telefonos.conexion.fiesta (ModoFiesta.kt). Lo que se mueve respeta «Animaciones» y «Ajolote».

object FiestaUI { var abierta by mutableStateOf(false) }

private val TOPES_POR_PERSONA = listOf(1, 2, 3, 0)

// Sobre toda la app, como el reproductor
@Composable
fun CapaFiesta() {
    val fiesta = Telefonos.conexion.fiesta
    val estado by fiesta.estado.collectAsState()
    // Al entrar a la de otro se abre sola: es a lo que se vino
    val anfitrion = estado.ajena?.anfitrion?.id
    LaunchedEffect(anfitrion) { if (anfitrion != null) FiestaUI.abierta = true }
    val activa = estado.propia != null || estado.ajena != null
    // Que se acabe con la pantalla cerrada no la abre
    var hubo by remember { mutableStateOf(false) }
    LaunchedEffect(FiestaUI.abierta, activa) { hubo = FiestaUI.abierta && (hubo || activa) }
    AnimatedVisibility(
        visible = FiestaUI.abierta && (activa || hubo),
        enter = slideInVertically(spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow)) { it }, exit = slideOutVertically(tween(280, easing = FastOutSlowInEasing)) { it }
    ) {
        ProveerRelojAnimacion(activo = true) {
            // Con «Fondo con portada» esos colores vienen transparentes, y se veía la pantalla de atrás
            val arriba = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 1f)
            val abajo = MaterialTheme.colorScheme.surface.copy(alpha = 1f)
            Box(
                Modifier.fillMaxSize().background(Brush.verticalGradient(0f to arriba, 0.45f to abajo, 1f to abajo))
                    // No deja pasar los toques a la pantalla de atrás
                    .pointerInput(Unit) { detectTapGestures { } }
            ) {
                BackHandler { FiestaUI.abierta = false }
                val propia = estado.propia
                val ajena = estado.ajena
                when {
                    propia != null -> PantallaDeQuienToca(fiesta, propia)
                    ajena != null -> PantallaDeInvitado(fiesta, ajena)
                    else -> SeAcabo()
                }
            }
        }
    }
}

// ---------- La pestaña de «Conectar teléfonos» ----------

@Composable
internal fun TarjetaDeFiesta(estado: EstadoModoFiesta, onEmpezar: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(esquina(24))).background(colorTarjeta()).padding(16.dp)
    ) {
        Text(
            when {
                estado.propia != null -> "Tu fiesta está abierta"
                estado.ajena != null -> "Estás en la fiesta de ${estado.ajena.anfitrion.nombre}"
                else -> "Este teléfono toca y tus amigos ponen canciones en la fila."
            },
            style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center
        )
        if (estado.propia != null || estado.ajena != null) BotonGrande("Volver a la fiesta") { FiestaUI.abierta = true }
        else BotonGrande("Empezar una fiesta") { FiestaUI.abierta = true; onEmpezar() }
        Text(
            "Los invitados solo pueden buscar en tu música, poner canciones y ver la fila. Al terminar se borra lo que mandaron y los teléfonos se olvidan.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
        )
    }
}

// ---------- Quien toca ----------

private enum class Vista { FIESTA, FILA, INVITACION }

@Composable
private fun PantallaDeQuienToca(fiesta: ControlFiesta, e: FiestaPropia) {
    var vista by rememberSaveable { mutableStateOf(Vista.FIESTA) }
    BackHandler(enabled = vista != Vista.FIESTA) { vista = Vista.FIESTA }
    ConfetiDeFondo()
    AnimatedContent(vista, transitionSpec = { (fadeIn(tween(220)) + scaleIn(tween(220), 0.96f)) togetherWith fadeOut(tween(120)) }, label = "vistaFiesta") { v ->
        when (v) {
            Vista.FIESTA -> Anfitrion(fiesta, e) { vista = it }
            Vista.FILA -> FilaDelAnfitrion(fiesta, e) { vista = Vista.FIESTA }
            Vista.INVITACION -> Invitacion(e) { vista = Vista.FIESTA }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Anfitrion(fiesta: ControlFiesta, e: FiestaPropia, onVista: (Vista) -> Unit) {
    var sacando by remember { mutableStateOf<Telefono?>(null) }
    var terminando by remember { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Encabezado("Modo fiesta", { FiestaUI.abierta = false }) }
        // Brinca cuando llega alguien
        item { AjoloteDeFiesta(Modifier.fillMaxWidth().height(180.dp), saluda = e.invitados.size) }
        item { LetrasQueSaltan("Tu fiesta está abierta", MaterialTheme.typography.headlineMedium) }
        item {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (e.qr != null) {
                    QrQueAparece(e.qr)
                    DigitosQueGiran(e.codigo)
                    TextoSuave("Que lo lean con Nepantla, en tu mismo Wi-Fi.")
                } else TextoSuave("Conéctate a un Wi-Fi, o enciende la zona Wi-Fi de este teléfono, para que puedan entrar.")
            }
        }
        if (e.qr != null) item { BotonGrande("Compartir invitación") { onVista(Vista.INVITACION) } }
        e.atorada?.let { m ->
            item {
                Bloque {
                    Text("Está puesto «${m.titulo}»: las canciones de tus invitados no van a sonar.", style = MaterialTheme.typography.bodyMedium)
                    BotonTonal("Que siga la fila") { fiesta.destrabar() }
                }
            }
        }
        item {
            Bloque {
                Text(textoEnLaFiesta(e.invitados.size), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    e.invitados.forEach { t -> key(t.id) { Invitado(t, t.id in e.conectados) { sacando = t } } }
                }
                BotonTonal(if (e.porAprobar.isEmpty()) "Ver la fila · ${e.fila.size}" else "Ver la fila · ${e.porAprobar.size} por aprobar") { onVista(Vista.FILA) }
            }
        }
        item {
            Bloque {
                Text("Cómo se ponen las canciones", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                GrupoOpciones(listOf(Opcion("Por turnos"), Opcion("Abierta")), if (e.ajustes.turnos) 0 else 1) { fiesta.ajustar(e.ajustes.copy(turnos = it == 0)) }
                TextoSuave(
                    if (e.ajustes.turnos) "Se alternan, una de cada quien, para que nadie acapare." else "Cada quien pone las que quiera, y suenan como van llegando.", TextAlign.Start
                )
                TextoSuave("En las dos, solo tú puedes acomodar la fila.", TextAlign.Start)
                if (e.ajustes.turnos) Text("Canciones por persona, esperando a la vez", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                if (e.ajustes.turnos) GrupoOpciones(TOPES_POR_PERSONA.map { Opcion(if (it == 0) "Libre" else "$it") }, TOPES_POR_PERSONA.indexOf(e.ajustes.tope)) { fiesta.ajustar(e.ajustes.copy(tope = TOPES_POR_PERSONA[it])) }
                Cambio("Aprobar antes de poner", "Tú decides qué entra a la fila", e.ajustes.aprobar) { fiesta.ajustar(e.ajustes.copy(aprobar = it)) }
            }
        }
        item { TextButton({ terminando = true }) { Text("Terminar la fiesta", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold) } }
    }
    sacando?.let { t ->
        DialogoPregunta("¿Sacar a ${t.nombre}?", "Se quitan sus canciones de la fila y ya no podrá volver a esta fiesta.", "Sacar", "Cancelar", peligro = true, onRechazar = { sacando = null }) {
            sacando = null; fiesta.sacar(t)
        }
    }
    if (terminando) DialogoPregunta(
        "¿Terminar la fiesta?", "Los invitados salen y se borra lo que mandaron. La música sigue sonando.", "Terminar", "Cancelar", peligro = true, onRechazar = { terminando = false }
    ) { terminando = false; fiesta.terminar() }
}

@Composable
private fun FilaDelAnfitrion(fiesta: ControlFiesta, e: FiestaPropia, onAtras: () -> Unit) {
    // Al soltar una se ve ya en su lugar, sin esperar a que lo cuente la fiesta
    var fila by remember(e.fila) { mutableStateOf(e.fila) }
    val filaDeHoy by rememberUpdatedState(fila)
    var arrastrada by remember { mutableStateOf<Int?>(null) }
    var corrida by remember { mutableFloatStateOf(0f) }
    var altoFila by remember { mutableIntStateOf(1) }
    // Recién soltada ya está donde se ve: animarla la haría regresar y volver
    var soltada by remember { mutableStateOf(false) }
    LaunchedEffect(soltada) { if (soltada) { delay(400); soltada = false } }
    val paso = altoFila + with(LocalDensity.current) { 6.dp.toPx() }
    fun destinoDe(desde: Int) = (desde + (corrida / paso).roundToInt()).coerceIn(0, filaDeHoy.lastIndex.coerceAtLeast(0))
    fun mover(uid: Int, a: Int) {
        val c = filaDeHoy.firstOrNull { it.uid == uid } ?: return
        val demas = filaDeHoy - c
        val donde = a.coerceIn(0, demas.size)
        val nueva = demas.toMutableList().apply { add(donde, c) }
        if (nueva == filaDeHoy) return
        soltada = true
        fila = nueva
        fiesta.mover(uid, demas.getOrNull(donde)?.uid)
    }
    val desde = fila.indexOfFirst { it.uid == arrastrada }
    val destino = if (desde >= 0) destinoDe(desde) else -1
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item(key = "arriba") { Encabezado("La fila", onAtras) }
        if (e.porAprobar.isNotEmpty()) {
            item(key = "aprobar") { Seccion("Por aprobar") }
            items(e.porAprobar, key = { "p${it.uid}" }) { c ->
                FilaDeCancion(c, Modifier.animateItem(), portada = { PortadaDeAqui(c) }) {
                    BotonIcono(R.drawable.ic_close, "No poner ${c.titulo}") { fiesta.quitar(c.uid) }
                    BotonIcono(R.drawable.ic_check, "Poner ${c.titulo}", fuerte = true) { fiesta.aprobar(c.uid) }
                }
            }
        }
        e.sonando?.let { s ->
            item(key = "suena") { Seccion("Sonando") }
            item(key = "s${s.id}${s.uid}") { FilaDeCancion(s, Modifier.animateItem(), portada = { PortadaDeAqui(s) }) { BarrasEcualizador(e.suena, MaterialTheme.colorScheme.primary, Modifier.size(22.dp)) } }
        }
        item(key = "siguen") { Seccion(if (e.acomodada) "Siguen, como las acomodaste" else if (e.ajustes.turnos) "Siguen, por turnos" else "Siguen, como llegaron") }
        if (fila.isEmpty()) item(key = "nada") { TextoSuave("Nadie ha pedido nada. Mientras, suena tu fila de siempre.", TextAlign.Start, Modifier.padding(8.dp)) }
        itemsIndexed(fila, key = { _, c -> "f${c.uid}" }) { i, c ->
            val esta = i == desde
            // Las demás se hacen a un lado
            val seCorre by animateFloatAsState(if (desde < 0 || esta) 0f else if (i in (desde + 1)..destino) -paso else if (i in destino until desde) paso else 0f, if (desde < 0) snap() else spring(), label = "seCorre")
            FilaDeCancion(
                c,
                Modifier.zIndex(if (esta) 1f else 0f).then(if (desde >= 0 || soltada) Modifier else Modifier.animateItem())
                    .onSizeChanged { altoFila = it.height }
                    .graphicsLayer { translationY = if (esta) corrida else seCorre; if (esta) { scaleX = 1.02f; scaleY = 1.02f } },
                portada = { PortadaDeAqui(c) }
            ) {
                BotonIcono(R.drawable.ic_close, "Quitar ${c.titulo}") { fiesta.quitar(c.uid) }
                Box(
                    Modifier.size(48.dp)
                        // Sin poder arrastrar (TalkBack), lo mismo con acciones
                        .semantics {
                            customActions = listOf(
                                CustomAccessibilityAction("Que siga esta") { mover(c.uid, 0); true },
                                CustomAccessibilityAction("Subir") { mover(c.uid, i - 1); true },
                                CustomAccessibilityAction("Bajar") { mover(c.uid, i + 1); true }
                            )
                        }
                        .pointerInput(c.uid) {
                            detectDragGestures(
                                onDragStart = { corrida = 0f; arrastrada = c.uid },
                                onDrag = { cambio, d -> cambio.consume(); corrida += d.y },
                                onDragEnd = {
                                    val de = filaDeHoy.indexOfFirst { it.uid == c.uid }
                                    if (de >= 0) mover(c.uid, destinoDe(de))
                                    arrastrada = null; corrida = 0f
                                },
                                onDragCancel = { arrastrada = null; corrida = 0f }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) { Icon(painterResource(R.drawable.ic_drag), "Acomodar ${c.titulo}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        if (e.acomodada) item(key = "desacomodar") {
            TextButton({ fiesta.desacomodar() }) { Text(if (e.ajustes.turnos) "Volver a los turnos" else "Volver al orden en que llegaron", fontWeight = FontWeight.Bold) }
        }
    }
}

// ----- La invitación, que también se mueve -----

@Composable
private fun Invitacion(e: FiestaPropia, onAtras: () -> Unit) {
    val context = LocalContext.current
    val ambito = rememberCoroutineScope()
    val pintor = remember { PintorFiesta() }
    val qr = remember(e.qr) { e.qr?.let { runCatching { CuadrosQr.de(it) }.getOrNull() } }
    val nombre = e.nombre
    val reloj = rememberTiempoActivo(true)
    var haciendo by remember { mutableStateOf(false) }
    fun compartir(animada: Boolean) {
        val cuadros = qr ?: return
        if (haciendo) return
        haciendo = true
        ambito.launch {
            runCatching {
                val datos = withContext(Dispatchers.Default) { PintorFiesta().let { if (animada) it.invitacionGif(nombre, e.codigo, cuadros) else it.invitacionPng(nombre, e.codigo, cuadros) } }
                compartirImagen(context, datos, if (animada) "gif" else "png")
            }.onFailure { Toast.makeText(context, "No se pudo hacer la imagen", Toast.LENGTH_SHORT).show() }
            haciendo = false
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Encabezado("Invitación", onAtras) }
        item {
            Canvas(
                Modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(PintorFiesta.INVITACION_ANCHO.toFloat() / PintorFiesta.INVITACION_ALTO).clip(RoundedCornerShape(esquina(28)))
                    .semantics { contentDescription = "Invitación a la fiesta, con código QR"; role = Role.Image }
            ) {
                val t = reloj.value
                drawIntoCanvas { c ->
                    c.nativeCanvas.save()
                    (size.width / PintorFiesta.INVITACION_ANCHO).let { c.nativeCanvas.scale(it, it) }
                    pintor.invitacion(c.nativeCanvas, t, nombre, e.codigo, qr)
                    c.nativeCanvas.restore()
                }
            }
        }
        item { BotonGrande(if (haciendo) "Preparando…" else "Compartir animada", habilitado = !haciendo && qr != null) { compartir(true) } }
        item { BotonTonal("Compartir como imagen", habilitado = !haciendo && qr != null) { compartir(false) } }
        item { TextoSuave("Solo sirve en tu Wi-Fi y deja de funcionar al terminar la fiesta.") }
    }
}

private suspend fun compartirImagen(context: Context, datos: ByteArray, extension: String) {
    val archivo = withContext(Dispatchers.IO) { ContextoInforme.copiaTemporal(context, "Fiesta en Nepantla.$extension", datos) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.archivos", archivo)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/$extension"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Compartir invitación").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

// ---------- El invitado ----------

// Una portada que va volando a la fila
private class Vuelo(val desde: Offset, val portada: @Composable () -> Unit)

@Composable
private fun PantallaDeInvitado(fiesta: ControlFiesta, e: FiestaAjena) {
    val context = LocalContext.current
    val ambito = rememberCoroutineScope()
    var pestana by rememberSaveable { mutableIntStateOf(0) }
    var texto by rememberSaveable { mutableStateOf("") }
    var saliendo by remember { mutableStateOf(false) }
    val estado = e.estado
    val quedan = estado?.quedan
    val fila = estado?.fila.orEmpty()

    // Lo que está en camino, para no mandarlo dos veces
    val enCamino = remember { mutableStateListOf<String>() }
    val vuelos = remember { mutableStateListOf<Vuelo>() }
    var origen by remember { mutableStateOf(Offset.Zero) }
    var destino by remember { mutableStateOf(Offset.Zero) }
    fun poner(clave: String, desde: Offset, portada: @Composable () -> Unit, que: suspend () -> String) {
        if (clave in enCamino) return
        enCamino += clave
        ambito.launch {
            val r = que()
            if (r == PONIENDO_LISTA || r == PONIENDO_ESPERA) { if (PreferenciasVisuales.animaciones) vuelos += Vuelo(desde, portada) }
            Toast.makeText(context, r, Toast.LENGTH_SHORT).show()
            enCamino -= clave
        }
    }

    // La música del anfitrión, por partes
    val halladas = remember { mutableStateListOf<Ficha>() }
    var total by remember { mutableIntStateOf(-1) } // −1 = no se sabe
    LaunchedEffect(texto, e.conectado, pestana) {
        if (pestana != 0 || !e.conectado) return@LaunchedEffect
        delay(250)
        val r = fiesta.buscar(texto, 0) ?: return@LaunchedEffect
        halladas.clear(); halladas += r.canciones; total = r.total
    }
    // La de aquí
    val datos by remember(context) { BibliotecaCompartida.de(context).estado }.collectAsState()
    val mias by produceState(emptyList<Cancion>(), texto, datos, pestana) {
        if (pestana != 1) return@produceState
        value = withContext(Dispatchers.Default) {
            val palabras = Normalizacion.palabras(Normalizacion.normalizar(texto))
            datos.datos.porIdPropias.values.filter { c -> c.id !in datos.datos.remotas && c.id > 0 && Normalizacion.normalizar("${c.titulo} ${c.artista} ${c.album}").let { t -> palabras.all { it in t } } }.sortedBy { it.titulo.lowercase() }
        }
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { origen = it.positionInRoot() }) {
        ConfetiDeFondo(cuantos = 16)
        Column(Modifier.fillMaxSize().statusBarsPadding().imePadding().padding(horizontal = 16.dp)) {
            Encabezado("Fiesta de ${estado?.anfitrion ?: e.anfitrion.nombre}", onAtras = { FiestaUI.abierta = false }) { TextButton({ saliendo = true }) { Text("Salir", fontWeight = FontWeight.Bold) } }
            AnimatedVisibility(!e.conectado) { TextoSuave("Buscando el teléfono de la fiesta…", TextAlign.Start, Modifier.padding(bottom = 8.dp)) }
            Suena(fiesta, estado?.sonando)
            GrupoConectado(
                listOf("Su música", "Mi teléfono", if (estado == null) "La fila" else "La fila · ${estado.total}"), pestana, { pestana = it },
                Modifier.padding(vertical = 10.dp).onGloballyPositioned { destino = it.positionInRoot() + Offset(it.size.width * 0.8f, 0f) }
            )
            if (pestana != 2) {
                OutlinedTextField(
                    texto, { texto = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(esquina(24)), placeholder = { Text("Buscar una canción") },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                    trailingIcon = if (texto.isEmpty()) null else ({ IconButton({ texto = "" }) { Icon(painterResource(R.drawable.ic_close), "Borrar") } })
                )
                if (estado != null) AnimatedContent(textoQuedan(quedan), transitionSpec = { (slideInVertically { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut()) }, label = "quedan") {
                    Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
                }
            }
            val puede = e.conectado && quedan != 0
            LazyColumn(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (pestana) {
                    0 -> {
                        items(halladas, key = { "h${it.id}" }) { f ->
                            val portada: @Composable () -> Unit = { PortadaDeAlla(fiesta, f.id, f.titulo) }
                            FilaParaPoner(f.titulo, f.artista, Modifier.animateItem(), portada, fila.any { it.id == f.id } || estado?.sonando?.id == f.id, "h${f.id}" in enCamino, puede, "Poner") { desde -> poner("h${f.id}", desde, portada) { fiesta.poner(f) } }
                        }
                        if (total == 0) item { TextoSuave("No hay ninguna así. Prueba en «Mi teléfono».", TextAlign.Start, Modifier.padding(8.dp)) }
                        if (halladas.size in 1 until total) item(key = "mas${halladas.size}") {
                            LaunchedEffect(Unit) { fiesta.buscar(texto, halladas.size)?.let { r -> val ya = halladas.mapTo(HashSet()) { it.id }; halladas += r.canciones.filter { it.id !in ya }; if (r.canciones.isEmpty()) total = halladas.size } }
                            TextoSuave("Trayendo más…")
                        }
                    }
                    1 -> {
                        item { TextoSuave("Se manda a su teléfono y se borra al terminar la fiesta.", TextAlign.Start, Modifier.padding(horizontal = 4.dp)) }
                        items(mias, key = { "m${it.id}" }) { c ->
                            val portada: @Composable () -> Unit = { Caratula(c.titulo, 48.dp, 12.dp, id = c.id, resolucionMax = 144) }
                            FilaParaPoner(c.titulo, c.artista, Modifier.animateItem(), portada, fila.any { it.mia && it.titulo == c.titulo && it.artista == c.artista }, "m${c.id}" in enCamino, puede, "Enviar") { desde -> poner("m${c.id}", desde, portada) { fiesta.ponerMia(c) } }
                        }
                    }
                    else -> {
                        if (fila.isEmpty()) item { TextoSuave("La fila está vacía. ¡Pon la primera!", modifier = Modifier.padding(24.dp)) }
                        items(fila, key = { "q${it.uid}" }) { c ->
                            FilaDeCancion(c, Modifier.animateItem(), portada = { PortadaDeAlla(fiesta, c.id, c.titulo) }) {
                                if (c.mia) BotonIcono(R.drawable.ic_close, "Quitar ${c.titulo}") { ambito.launch { fiesta.quitarMia(c.uid) } }
                            }
                        }
                        if (estado != null && estado.total > fila.count { !it.esperando }) item { TextoSuave("Y ${estado.total - fila.count { !it.esperando }} más") }
                    }
                }
            }
        }
        vuelos.forEach { v -> key(v) { PortadaQueVuela(v, origen, destino) { vuelos -= v } } }
    }
    if (saliendo) DialogoPregunta("¿Salir de la fiesta?", "Se quita lo que mandaste desde tu teléfono. Para volver hará falta la invitación.", "Salir", "Cancelar", onRechazar = { saliendo = false }) {
        saliendo = false; FiestaUI.abierta = false; fiesta.salir()
    }
}

// Lo que suena en la fiesta. Al cambiar, la nueva entra desde abajo
@Composable
private fun Suena(fiesta: ControlFiesta, s: EnFiesta?) = Bloque {
    AnimatedContent(s, contentKey = { it?.id to it?.uid }, transitionSpec = { (slideInVertically { it / 2 } + fadeIn()) togetherWith (slideOutVertically { -it / 2 } + fadeOut()) }, label = "suena") { c ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)) {
            if (c == null) { AjoloteDeFiesta(Modifier.size(96.dp, 72.dp)); Text("Todavía no suena nada", style = MaterialTheme.typography.titleMedium) }
            else {
                PortadaDeAlla(fiesta, c.id, c.titulo, 72)
                Column(Modifier.weight(1f)) {
                    Text("SONANDO", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    Text(c.titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(c.artista, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (c.de.isNotEmpty()) Pidio(c)
                }
                BarrasEcualizador(true, MaterialTheme.colorScheme.primary, Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun FilaParaPoner(
    titulo: String, artista: String, modifier: Modifier, portada: @Composable () -> Unit, puesta: Boolean, enCamino: Boolean, puede: Boolean, accion: String, onPoner: (Offset) -> Unit
) {
    var sitio by remember { mutableStateOf(Offset.Zero) }
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(esquina(18))).background(colorTarjeta()).padding(8.dp)
    ) {
        Box(Modifier.onGloballyPositioned { sitio = it.positionInRoot() }) { portada() }
        Titulos(titulo, artista, Modifier.weight(1f))
        AnimatedContent(puesta, transitionSpec = { (scaleIn(spring(dampingRatio = 0.5f)) + fadeIn()) togetherWith fadeOut() }, label = "puesta") { ya ->
            if (ya) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(48.dp).padding(end = 6.dp)) {
                Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(4.dp))
                Text("En la fila", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            } else FilledTonalButton({ onPoner(sitio) }, Modifier.height(48.dp), enabled = puede && !enCamino) { Text(if (enCamino) "…" else accion, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun PortadaQueVuela(v: Vuelo, origen: Offset, destino: Offset, onFin: () -> Unit) {
    val avance = remember { Animatable(0f) }
    LaunchedEffect(Unit) { avance.animateTo(1f, tween(650, easing = FastOutSlowInEasing)); onFin() }
    val a = v.desde - origen; val b = destino - origen
    Box(
        Modifier.offset {
            val p = avance.value
            // Un arco, no una línea
            val sube = 4 * p * (1 - p) * 90.dp.toPx()
            IntOffset((a.x + (b.x - a.x) * p).roundToInt(), (a.y + (b.y - a.y) * p - sube).roundToInt())
        }.graphicsLayer { val p = avance.value; scaleX = 1f - 0.6f * p; scaleY = scaleX; rotationZ = 25f * p; alpha = if (p > 0.85f) (1f - p) / 0.15f else 1f }
    ) { v.portada() }
}

// ---------- Al terminar ----------

@Composable
private fun SeAcabo() = Column(
    Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)
) {
    AjoloteDeFiesta(Modifier.fillMaxWidth().height(180.dp), dormido = true)
    Text("La fiesta terminó", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    TextoSuave("Se borró lo que se mandó y los teléfonos se olvidaron.")
    BotonGrande("Cerrar", Modifier.widthIn(max = 260.dp)) { FiestaUI.abierta = false }
}

// ---------- Lo que se mueve ----------

@Composable
private fun ConfetiDeFondo(cuantos: Int = 26) {
    if (!PreferenciasVisuales.animaciones) return
    val pintor = remember { PintorFiesta() }
    val reloj = LocalRelojAnimacion.current
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 0.55f }) {
        // Despacio: detrás de lo que se lee
        val t = reloj.value / 3
        drawIntoCanvas { pintor.confeti(it.nativeCanvas, size.width, size.height, t, cuantos, 9.dp.toPx()) }
    }
}

// Al tocarlo, o cuando `saluda` crece, brinca y suelta confeti
@Composable
internal fun AjoloteDeFiesta(modifier: Modifier, dormido: Boolean = false, saluda: Int = 0) {
    if (!PreferenciasVisuales.ajolote) return
    val pintor = remember { PintorFiesta() }
    val reloj = rememberTiempoActivo(true)
    var desde by remember { mutableFloatStateOf(-10f) }
    var antes by remember { mutableIntStateOf(saluda) }
    LaunchedEffect(saluda) { if (saluda > antes) desde = reloj.value; antes = saluda }
    Canvas(
        modifier.clickable(remember { MutableInteractionSource() }, indication = null, enabled = !dormido) { desde = reloj.value }
            .clearAndSetSemantics { contentDescription = if (dormido) "El ajolote se durmió" else "Un ajolote con gorro de fiesta, bailando"; role = Role.Image }
    ) {
        val t = reloj.value
        val s = t - desde
        // 14 de alto con el gorro, y sitio para bailar
        val lado = minOf(size.height / 17f, size.width / 20f)
        val brinco = if (s in 0f..0.7f) 4 * (s / 0.7f) * (1 - s / 0.7f) * 0.5f else 0f
        drawIntoCanvas {
            pintor.ajolote(it.nativeCanvas, size.width / 2, size.height - lado, lado, t, dormido, brinco)
            pintor.estallido(it.nativeCanvas, size.width / 2, size.height * 0.45f, size.height, s)
        }
    }
}

// Letra por letra, con rebote. Por palabras, para que no se parta ninguna
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LetrasQueSaltan(texto: String, estilo: TextStyle) {
    var n = 0
    FlowRow(
        horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = texto }
    ) {
        texto.split(' ').forEach { palabra ->
            Row(Modifier.padding(horizontal = 4.dp)) {
                palabra.forEach { letra ->
                    val turno = n++
                    val salto = remember { Animatable(if (PreferenciasVisuales.animaciones) 0f else 1f) }
                    LaunchedEffect(Unit) { delay(turno * 35L); salto.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium)) }
                    Text(
                        "$letra", style = estilo, fontWeight = FontWeight.Bold,
                        modifier = Modifier.graphicsLayer { val v = salto.value; scaleX = v; scaleY = v; translationY = (1 - v) * 24.dp.toPx(); alpha = v.coerceIn(0f, 1f) }
                    )
                }
            }
        }
    }
}

// Los cuadros aparecen del centro hacia afuera. Siempre oscuro sobre blanco: al revés, muchas cámaras no lo leen
@Composable
private fun QrQueAparece(texto: String) {
    val cuadros = remember(texto) { runCatching { CuadrosQr.de(texto) }.getOrNull() } ?: return
    val avance = remember(texto) { Animatable(if (PreferenciasVisuales.animaciones) 0f else 1f) }
    LaunchedEffect(texto) { avance.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    Canvas(Modifier.size(224.dp).clip(RoundedCornerShape(20.dp)).background(Color.White).semantics { contentDescription = "Código QR de la invitación"; role = Role.Image }) {
        val lado = size.width / cuadros.lado
        val medio = cuadros.lado / 2f
        val hasta = avance.value * (medio * 1.45f + 4)
        for (y in 0 until cuadros.lado) for (x in 0 until cuadros.lado) if (cuadros[x, y]) {
            val crece = ((hasta - hypot(x + 0.5f - medio, y + 0.5f - medio)) / 4).coerceIn(0f, 1f)
            // Un poco más grandes, para que no queden rayas entre ellos
            if (crece > 0f) { val m = lado * crece + 0.5f; drawRect(Color.Black, Offset((x + 0.5f) * lado - m / 2, (y + 0.5f) * lado - m / 2), Size(m, m)) }
        }
    }
}

// Cada número gira hasta quedarse en el suyo, de izquierda a derecha
@Composable
private fun DigitosQueGiran(codigo: String?) = Row(
    horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.clearAndSetSemantics { contentDescription = "Código " + codigo.orEmpty().toList().joinToString(" ") }
) {
    codigo.orEmpty().forEachIndexed { i, d ->
        if (i == DIGITOS_CODIGO / 2) Spacer(Modifier.width(8.dp))
        val visto by produceState(if (PreferenciasVisuales.animaciones) '0' else d, codigo) {
            if (PreferenciasVisuales.animaciones) repeat(8 + i * 4) { value = '0' + (0..9).random(); delay(45) }
            value = d
        }
        Box(Modifier.size(38.dp, 50.dp).clip(RoundedCornerShape(esquina(12))).background(colorTarjeta()), contentAlignment = Alignment.Center) {
            Text("$visto", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
    }
}

// ---------- Piezas ----------

private fun colorDe(nombre: String) = Color(COLORES_CONFETI[(nombre.hashCode() and Int.MAX_VALUE) % COLORES_CONFETI.size])

@Composable
private fun Circulo(nombre: String, lado: Int, modifier: Modifier = Modifier) = Box(modifier.size(lado.dp).clip(CircleShape).background(colorDe(nombre)), contentAlignment = Alignment.Center) {
    Text(inicialDe(nombre), color = Color(0xFF2B2B2B), fontWeight = FontWeight.Bold, style = if (lado > 30) MaterialTheme.typography.titleLarge else MaterialTheme.typography.labelSmall)
}

// Entra con rebote. Al tocarlo, se le puede sacar
@Composable
private fun Invitado(t: Telefono, esta: Boolean, onToque: () -> Unit) {
    val entrada = remember { Animatable(if (PreferenciasVisuales.animaciones) 0f else 1f) }
    LaunchedEffect(Unit) { entrada.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow)) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.width(68.dp).graphicsLayer { scaleX = entrada.value; scaleY = entrada.value; alpha = if (esta) 1f else 0.5f }
            .clip(RoundedCornerShape(esquina(16))).clickable(onClickLabel = "Sacar de la fiesta", onClick = onToque).padding(vertical = 4.dp)
    ) {
        Circulo(t.nombre, 48)
        Text(t.nombre, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Encabezado(titulo: String, onAtras: () -> Unit, accion: @Composable () -> Unit = {}) = Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
    BotonBurbuja(R.drawable.ic_back, "Atrás", onClick = onAtras)
    Spacer(Modifier.width(12.dp))
    Text(titulo, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    accion()
}

@Composable
private fun Bloque(contenido: @Composable ColumnScope.() -> Unit) = Column(
    verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(esquina(24))).background(colorTarjeta()).padding(16.dp), content = contenido
)

@Composable
private fun TextoSuave(texto: String, alinear: TextAlign = TextAlign.Center, modifier: Modifier = Modifier) =
    Text(texto, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = alinear, modifier = modifier)

@Composable
private fun Seccion(texto: String) = Text(texto, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 2.dp))

@Composable
private fun Cambio(titulo: String, detalle: String, activo: Boolean, onCambio: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
    Column(Modifier.weight(1f)) {
        Text(titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        TextoSuave(detalle, TextAlign.Start)
    }
    Spacer(Modifier.width(12.dp))
    Interruptor(activo, onCambio, Modifier.semantics { contentDescription = titulo })
}

@Composable
private fun BotonIcono(icono: Int, descripcion: String, fuerte: Boolean = false, onClick: () -> Unit) =
    if (fuerte) Button(onClick, Modifier.size(48.dp), contentPadding = PaddingValues(0.dp)) { Icon(painterResource(icono), descripcion) }
    else IconButton(onClick) { Icon(painterResource(icono), descripcion) }

@Composable
private fun Titulos(titulo: String, artista: String, modifier: Modifier) = Column(modifier) {
    Text(titulo, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(artista, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Pidio(c: EnFiesta) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.padding(top = 3.dp)) {
    Circulo(c.de, 18)
    Text(
        (if (c.mia) "La pediste tú" else "Pidió ${c.de}") + if (c.esperando) " · Por aprobar" else "",
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun FilaDeCancion(c: EnFiesta, modifier: Modifier, portada: @Composable () -> Unit, acciones: @Composable () -> Unit) = Row(
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(esquina(18))).background(colorTarjeta()).padding(8.dp)
) {
    portada()
    Column(Modifier.weight(1f)) {
        Titulos(c.titulo, c.artista, Modifier)
        if (c.de.isNotEmpty()) Pidio(c)
    }
    acciones()
}

@Composable
private fun PortadaDeAqui(c: EnFiesta) = Caratula(c.titulo, 48.dp, 12.dp, id = c.id.toLongOrNull(), resolucionMax = 144)

// La trae del teléfono que toca; mientras, y si no tiene, la inicial
@Composable
private fun PortadaDeAlla(fiesta: ControlFiesta, id: String?, titulo: String, lado: Int = 48) {
    val imagen by produceState<ImageBitmap?>(null, id) { value = id?.let { fiesta.portada(it) } }
    imagen?.let { Image(it, null, Modifier.size(lado.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop) } ?: Caratula(titulo, lado.dp, 12.dp)
}
