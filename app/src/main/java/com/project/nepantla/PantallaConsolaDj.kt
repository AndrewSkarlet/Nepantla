package com.project.nepantla

import android.graphics.Paint
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.project.nepantla.busqueda.Normalizacion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

// ---------- PlaylistDJ (experimento): la consola, acostada ----------
//
// Arriba, las dos ondas corriendo con su rejilla, una sobre otra: si las rayas coinciden, los golpes también. Abajo, un plato
// a cada lado y la mesa en medio.

private const val CADA_MS = 16L
// Lo que se ve de cada canción a cada lado de la aguja, en segundos de lo que se oye
private const val SEGUNDOS_POR_LADO = 3.0

private val Fondo = Color(0xFF0C0C10)
private val Panel = Color(0xFF17171D)
private val Pieza = Color(0xFF25252E)
private val Tenue = Color(0xFF9A9AA8)
// Uno por plato, en todo lo suyo
private val ColoresPlato = listOf(Color(0xFF4FC3F7), Color(0xFFFF8A65))

private enum class Mesa(val titulo: String) { MEZCLA("Mezcla"), EFECTOS("Efectos"), REJILLA("Rejilla") }

@Composable
fun PantallaConsolaDj(canciones: List<Cancion>, onSalir: () -> Unit) {
    val context = LocalContext.current
    val ciclo = LocalLifecycleOwner.current.lifecycle
    val vista = LocalView.current
    val consola = remember { ConsolaDj(context) }
    var eligiendo by remember { mutableStateOf<EstadoPlato?>(null) }
    var mesa by remember { mutableStateOf(Mesa.MEZCLA) }
    val perfiles by produceState(emptyMap<Long, PerfilMusical>()) {
        value = withContext(Dispatchers.IO) { runCatching { perfilesMusicales(context) }.getOrDefault(emptyMap()) }
    }

    DisposableEffect(consola) {
        consola.abrir()
        // Mezclando no se toca la pantalla todo el tiempo
        vista.keepScreenOn = true
        onDispose { vista.keepScreenOn = false; consola.cerrar() }
    }
    // Sin servicio que la mantenga viva, en segundo plano Android la cortaría: mejor se para
    LaunchedEffect(consola, ciclo) { sondearMientrasVisible(ciclo, CADA_MS, alDejarDeVerse = { consola.pararTodo() }) { consola.leer() } }
    LaunchedEffect(consola.aviso) {
        consola.aviso?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show(); consola.aviso = null }
    }
    // Un gesto de atrás sin querer no debe cortar la mezcla
    var ultimoAtras by remember { mutableLongStateOf(0L) }
    val salir = {
        val ahora = android.os.SystemClock.elapsedRealtime()
        if (consola.platos.none { it.sonando } || ahora - ultimoAtras < 2_500) onSalir()
        else { ultimoAtras = ahora; Toast.makeText(context, "Otra vez para salir: la música se para", Toast.LENGTH_SHORT).show() }
    }
    BackHandler { if (eligiendo != null) eligiendo = null else salir() }

    Box(Modifier.fillMaxSize().background(Fondo).systemGestureExclusion().windowInsetsPadding(WindowInsets.displayCutout).padding(6.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.fillMaxWidth().weight(0.29f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                consola.platos.forEach { OndaCorriendo(consola, it, Modifier.fillMaxWidth().weight(1f)) }
            }
            Row(Modifier.fillMaxWidth().weight(0.71f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Plato(consola, consola.platos[0], Modifier.weight(1f)) { eligiendo = consola.platos[0] }
                Column(
                    Modifier.weight(1.35f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(Panel).padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(Modifier.height(32.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Mesa.entries.forEach { m -> Tecla(m.titulo, Modifier.weight(1f).fillMaxHeight(), encendida = mesa == m) { mesa = m } }
                        Tecla("Salir", Modifier.weight(0.7f).fillMaxHeight()) { salir() }
                    }
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        when (mesa) {
                            Mesa.MEZCLA -> Mezcla(consola)
                            Mesa.EFECTOS -> Efectos(consola)
                            Mesa.REJILLA -> Rejillas(consola)
                        }
                    }
                    Row(Modifier.height(38.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("1", color = ColoresPlato[0], fontWeight = FontWeight.Bold)
                        Fader(
                            consola.cruce, -1f..1f, 0f, "Crossfader: a la izquierda el plato 1, a la derecha el 2", Color.White,
                            Modifier.weight(1f).fillMaxHeight(), vertical = false, onCambio = consola::cruzar
                        )
                        Text("2", color = ColoresPlato[1], fontWeight = FontWeight.Bold)
                        Tecla("Corte", Modifier.width(56.dp).fillMaxHeight(), encendida = consola.corte) { consola.cambiarCorte(!consola.corte) }
                    }
                }
                Plato(consola, consola.platos[1], Modifier.weight(1f)) { eligiendo = consola.platos[1] }
            }
        }
        eligiendo?.let { p ->
            ElegirCancion(canciones, perfiles, p, onCerrar = { eligiendo = null }) { c ->
                eligiendo = null
                consola.cargar(p, c, perfiles[c.id]?.bpm?.valor)
            }
        }
    }
}

// ---------- Piezas ----------

// Actúa al bajar el dedo, no al soltarlo: tocando al ritmo, esa espera se nota
@Composable
private fun Tecla(
    texto: String, modifier: Modifier = Modifier, encendida: Boolean = false, habilitada: Boolean = true, color: Color = MaterialTheme.colorScheme.primary,
    detalle: String? = null, onToque: () -> Unit
) {
    val accion by rememberUpdatedState(onToque)
    val tinta = if (encendida) Color.Black else Color.White
    Column(
        modifier.clip(RoundedCornerShape(8.dp)).background(if (encendida) color else Pieza)
            .semantics(mergeDescendants = true) { role = Role.Button; selected = encendida; onClick { if (habilitada) accion(); true } }
            .pointerInput(habilitada) { if (habilitada) detectTapGestures(onPress = { accion() }) }
            .padding(horizontal = 3.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            texto, color = tinta.copy(alpha = if (habilitada) 1f else 0.35f), fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        detalle?.let { Text(it, color = tinta.copy(alpha = 0.7f), fontSize = 9.sp, lineHeight = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

// Se arrastra desde donde esté: tocar lejos no lo hace brincar. Dos toques lo regresan a su sitio
@Composable
private fun Fader(
    valor: Float, rango: ClosedFloatingPointRange<Float>, inicio: Float, descripcion: String, color: Color,
    modifier: Modifier, vertical: Boolean = true, onCambio: (Float) -> Unit
) {
    val actual by rememberUpdatedState(valor)
    val cambiar by rememberUpdatedState(onCambio)
    val largo = rango.endInclusive - rango.start
    Canvas(
        modifier.semantics {
            contentDescription = descripcion
            progressBarRangeInfo = ProgressBarRangeInfo(valor, rango)
            setProgress { cambiar(it.coerceIn(rango)); true }
        }.pointerInput(rango, vertical) {
            var antes = 0L
            awaitEachGesture {
                val dedo = awaitFirstDown(requireUnconsumed = false)
                dedo.consume()
                val doble = dedo.uptimeMillis - antes < viewConfiguration.doubleTapTimeoutMillis
                antes = dedo.uptimeMillis
                if (doble) cambiar(inicio)
                var v = if (doble) inicio else actual
                val recorrido = (if (vertical) size.height else size.width).toFloat() * 0.86f
                while (true) {
                    val c = awaitPointerEvent().changes.firstOrNull { it.id == dedo.id } ?: break
                    val d = c.position - c.previousPosition
                    val paso = (if (vertical) -d.y else d.x) / recorrido * largo
                    c.consume()
                    if (paso != 0f) {
                        // Un arrastre no es el primer toque de dos
                        if (abs(c.position.x - dedo.position.x) + abs(c.position.y - dedo.position.y) > viewConfiguration.touchSlop) antes = 0L
                        v = (v + paso).coerceIn(rango)
                        cambiar(v)
                    }
                    if (!c.pressed) break
                }
            }
        }
    ) {
        val (l, a) = if (vertical) size.height to size.width else size.width to size.height
        val pulgar = 14.dp.toPx()
        fun en(x: Float): Float = (x - rango.start) / largo * (l - pulgar) + pulgar / 2
        // Dibuja un rectángulo a lo largo del riel, de `de` a `hasta`
        fun barra(c: Color, de: Float, hasta: Float, ancho: Float) {
            val (i, f) = minOf(de, hasta) to maxOf(de, hasta)
            val borde = CornerRadius(3.dp.toPx())
            if (vertical) drawRoundRect(c, Offset((a - ancho) / 2, l - f), Size(ancho, f - i), borde)
            else drawRoundRect(c, Offset(i, (a - ancho) / 2), Size(f - i, ancho), borde)
        }
        barra(Pieza, 0f, l, 6.dp.toPx())
        barra(color.copy(alpha = 0.7f), en(inicio), en(valor), 6.dp.toPx())
        barra(Tenue, en(inicio) - 1.dp.toPx(), en(inicio) + 1.dp.toPx(), 14.dp.toPx())
        barra(color, en(valor) - pulgar / 2, en(valor) + pulgar / 2, minOf(a, 26.dp.toPx()))
    }
}

// La mano sobre la canción: `segundos` dice cuánta canción pasa del primer punto al segundo
private fun Modifier.scratch(consola: ConsolaDj, p: EstadoPlato, segundos: (Offset, Offset, IntSize) -> Double): Modifier = pointerInput(p) {
    awaitEachGesture {
        val dedo = awaitFirstDown(requireUnconsumed = false)
        dedo.consume()
        consola.tocar(p, true)
        try {
            var antes = dedo.position
            while (true) {
                val c = awaitPointerEvent().changes.firstOrNull { it.id == dedo.id } ?: break
                // Todos los puntos que Android juntó desde el cuadro anterior, no solo el último
                for (punto in c.historical.map { it.position } + c.position) {
                    consola.girar(p, segundos(antes, punto, size))
                    antes = punto
                }
                c.consume()
                if (!c.pressed) break
            }
        } finally {
            consola.tocar(p, false)
        }
    }
}

// ---------- Las ondas ----------

// Qué puntos de la onda caben en la pantalla. `porLado`: segundos de canción a cada lado de la aguja
fun puntosALaVista(posicion: Double, porLado: Double, porSegundo: Double, total: Int): IntRange {
    val desde = floor((posicion - porLado) * porSegundo).toInt().coerceAtLeast(0)
    val hasta = ceil((posicion + porLado) * porSegundo).toInt().coerceAtMost(total - 1)
    return desde..hasta
}

@Composable
private fun OndaCorriendo(consola: ConsolaDj, p: EstadoPlato, modifier: Modifier) {
    val color = ColoresPlato[p.numero]
    val (todo, graves) = remember(color) {
        fun pincel(c: Color) = Paint().apply { this.color = c.toArgb(); style = Paint.Style.STROKE }
        pincel(color.copy(alpha = 0.55f)) to pincel(Color.White.copy(alpha = 0.85f))
    }
    // Se usa el mismo arreglo en cada cuadro: pedir uno nuevo 60 veces por segundo despierta al recolector
    val rayas = remember { arrayOf(FloatArray(0)) }
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(Panel)) {
        Canvas(
            Modifier.fillMaxSize().clipToBounds().semantics { contentDescription = "Onda del plato ${p.numero + 1}: arrástrala para moverla" }
                .scratch(consola, p) { a, b, t -> (a.x - b.x) / t.width * SEGUNDOS_POR_LADO * 2 * p.perillas.getValue(PerillaPlato.VELOCIDAD) }
        ) {
            val (mitad, medio) = size.width / 2 to size.height / 2
            // A la velocidad que suena: así dos rejillas iguales se ven iguales
            val porLado = SEGUNDOS_POR_LADO * p.perillas.getValue(PerillaPlato.VELOCIDAD)
            val escala = (mitad / porLado)
            val pos = p.posicion
            fun x(segundo: Double): Float = (mitad + (segundo - pos) * escala).toFloat()

            val puntos = puntosALaVista(pos, porLado, p.puntosPorSegundo, p.detalle.length)
            if (!puntos.isEmpty()) {
                val n = puntos.last - puntos.first + 1
                if (rayas[0].size < n * 4) rayas[0] = FloatArray(n * 4 + 400)
                val r = rayas[0]
                fun dibujar(onda: String, pincel: Paint) {
                    pincel.strokeWidth = (escala / p.puntosPorSegundo).toFloat() + 0.5f
                    var k = 0
                    for (i in puntos) {
                        val alto = ((onda.getOrElse(i) { '(' } - '(') / 50f * medio * 0.94f).coerceAtLeast(0.5f)
                        val cx = x((i + 0.5) / p.puntosPorSegundo)
                        r[k++] = cx; r[k++] = medio - alto; r[k++] = cx; r[k++] = medio + alto
                    }
                    drawContext.canvas.nativeCanvas.drawLines(r, 0, k, pincel)
                }
                dibujar(p.detalle, todo)
                dibujar(p.graves, graves)
            }
            p.rejilla?.let { g ->
                val fin = minOf(pos + porLado, p.segundos)
                var n = ceil(g.golpe(maxOf(pos - porLado, 0.0))).toInt()
                while (g.segundo(n) <= fin) {
                    val compas = Math.floorMod(n, GOLPES_POR_COMPAS) == 0
                    val cx = x(g.segundo(n))
                    // La que empieza un compás, entera; las demás, solo en las orillas
                    if (compas) drawLine(Color(0xFFFF5252), Offset(cx, 0f), Offset(cx, size.height), 2.dp.toPx())
                    else for ((a, b) in listOf(0f to 0.22f, 0.78f to 1f)) {
                        drawLine(Color.White, Offset(cx, size.height * a), Offset(cx, size.height * b), 1.dp.toPx())
                    }
                    n++
                }
            }
            // La aguja
            drawLine(Color.White, Offset(mitad, 0f), Offset(mitad, size.height), 2.dp.toPx())
        }
        if (p.buscandoGolpes) Text("Buscando los golpes", Modifier.align(Alignment.TopStart).padding(4.dp), color = Color.White, fontSize = 10.sp)
    }
}

// La canción entera: lo que ya sonó va en color. Al tocarla se salta ahí
@Composable
private fun OndaEntera(consola: ConsolaDj, p: EstadoPlato, modifier: Modifier) {
    val sono = ColoresPlato[p.numero]
    Canvas(
        modifier.semantics { contentDescription = "Posición en la canción: toca para saltar" }
            .pointerInput(p) { detectTapGestures { if (p.segundos > 0) consola.saltar(p, it.x.toDouble() / size.width * p.segundos) } }
    ) {
        val barras = 100
        val ancho = size.width / barras
        val hasta = if (p.segundos > 0) p.posicion / p.segundos else 0.0
        repeat(barras) { i ->
            val tramo = p.onda.subList(p.onda.size * i / barras, p.onda.size * (i + 1) / barras)
            val alto = size.height * ((tramo.maxOrNull() ?: 0) / 100f).coerceIn(0.04f, 1f)
            drawRect(if (i < hasta * barras) sono else Tenue.copy(alpha = 0.45f), Offset(i * ancho, (size.height - alto) / 2), Size(ancho * 0.7f, alto))
        }
    }
}

// ---------- Un plato ----------

@Composable
private fun Plato(consola: ConsolaDj, p: EstadoPlato, modifier: Modifier, onElegir: () -> Unit) {
    val lista = p.cancion != null && p.avance == null
    val color = ColoresPlato[p.numero]
    Column(modifier.fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(Panel).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onElegir).background(Pieza).padding(horizontal = 8.dp, vertical = 3.dp)) {
            Text(p.cancion?.titulo ?: "Elegir canción", color = color, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                p.avance?.let { "Cargando $it %" } ?: p.cancion?.artista ?: "Plato ${p.numero + 1}: toca aquí",
                color = Tenue, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Tiempos(p)
        OndaEntera(consola, p, Modifier.fillMaxWidth().height(22.dp))
        val velocidad = @Composable {
            Column(Modifier.width(34.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                val v = p.perillas.getValue(PerillaPlato.VELOCIDAD)
                Fader(
                    v, PerillaPlato.VELOCIDAD.rango, 1f, "Velocidad del plato ${p.numero + 1}", color, Modifier.fillMaxWidth().weight(1f)
                ) { consola.mover(p, PerillaPlato.VELOCIDAD, it) }
                Text(String.format(java.util.Locale.US, "%+.1f", (v - 1) * 100), color = Tenue, fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1)
            }
        }
        val teclas = @Composable {
            Column(Modifier.width(58.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Tecla(if (p.sonando) "Pausa" else "Tocar", Modifier.fillMaxWidth().weight(1.4f), p.sonando, lista, color) { consola.alternar(p) }
                Tecla("Sync", Modifier.fillMaxWidth().weight(1f), habilitada = lista) { consola.igualar(p) }
                Tecla("Al inicio", Modifier.fillMaxWidth().weight(1f), habilitada = lista) { consola.saltar(p, 0.0) }
            }
        }
        // En espejo: las velocidades, en las orillas
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (p.numero == 0) velocidad() else teclas()
            Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) { Disco(consola, p) }
            if (p.numero == 0) teclas() else velocidad()
        }
    }
}

// Lo que va, los golpes, el BPM y lo que falta. La posición cambia 60 veces por segundo; estos textos, 10 como mucho
@Composable
private fun Tiempos(p: EstadoPlato) {
    val va by remember(p) { derivedStateOf { textoReloj(p.posicion) } }
    val falta by remember(p) { derivedStateOf { "-" + textoReloj(p.segundos - p.posicion) } }
    val cuenta by remember(p) { derivedStateOf { p.rejilla?.cuenta(p.posicion) } }
    val color = ColoresPlato[p.numero]
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(va, color = Color.White, fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(falta, color = Tenue, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.width(60.dp).height(12.dp)) {
                val golpe = cuenta?.substringAfter('.')?.toIntOrNull()
                repeat(GOLPES_POR_COMPAS) { i ->
                    drawCircle(if (golpe == i + 1) (if (i == 0) Color(0xFFFF5252) else color) else Pieza, 4.dp.toPx(), Offset(size.width * (i + 0.5f) / GOLPES_POR_COMPAS, size.height / 2))
                }
            }
            Text(cuenta ?: "–", color = Tenue, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Text(p.bpmAhora?.let(::textoBpm) ?: "–", color = color, fontSize = 16.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text("BPM", color = Tenue, fontSize = 9.sp, lineHeight = 11.sp)
        }
    }
}

@Composable
private fun Disco(consola: ConsolaDj, p: EstadoPlato) {
    val marca = ColoresPlato[p.numero]
    val surco = Color.White.copy(alpha = 0.10f)
    Canvas(
        Modifier.aspectRatio(1f)
            .semantics { contentDescription = "Disco del plato ${p.numero + 1}: arrástralo para hacer scratch" }
            .scratch(consola, p) { a, b, t ->
                val (cx, cy) = t.width / 2f to t.height / 2f
                segundosDelGiro(a.x - cx, a.y - cy, b.x - cx, b.y - cy, cx)
            }
    ) {
        val radio = size.minDimension / 2
        drawCircle(Color.Black, radio)
        for (k in 5..9) drawCircle(surco, radio * k / 10, style = Stroke(1.dp.toPx()))
        drawCircle(marca.copy(alpha = if (p.cancion == null) 0.25f else 0.85f), radio * 0.36f)
        drawCircle(Color.Black, radio * 0.05f)
        // Leída aquí, la posición solo vuelve a dibujar el disco
        rotate(((p.posicion / SEGUNDOS_POR_VUELTA) % 1.0 * 360).toFloat()) {
            drawLine(Color.White, Offset(center.x, center.y - radio * 0.42f), Offset(center.x, center.y - radio * 0.92f), 3.dp.toPx(), StrokeCap.Round)
        }
    }
}

// ---------- La mesa ----------

@Composable
private fun Mezcla(consola: ConsolaDj) = Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    consola.platos.forEach { p ->
        Row(Modifier.weight(1f).fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            PerillaPlato.entries.filter { it != PerillaPlato.VELOCIDAD }.forEach { cual ->
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    val valor = p.perillas.getValue(cual)
                    Fader(
                        valor, cual.rango, cual.inicio, "${cual.titulo} del plato ${p.numero + 1}: ${textoPerilla(cual, valor)}", ColoresPlato[p.numero],
                        Modifier.fillMaxWidth().weight(1f)
                    ) { consola.mover(p, cual, it) }
                    Text(cual.titulo.take(3), color = Tenue, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1)
                }
            }
        }
    }
}

internal fun textoPerilla(cual: PerillaPlato, valor: Float): String = when (cual) {
    PerillaPlato.VELOCIDAD -> String.format(java.util.Locale.US, "%+.1f %%", (valor - 1) * 100)
    PerillaPlato.FILTRO -> when {
        valor < -0.01f -> "sin agudos"
        valor > 0.01f -> "sin graves"
        else -> "apagado"
    }
    else -> "${Math.round(valor * 100)} %"
}

@Composable
private fun Efectos(consola: ConsolaDj) {
    // null = una vez
    var ritmo by remember { mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().height(32.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                // Aquí con `clickable`: al deslizar la fila no debe elegir nada
                (listOf<Int?>(null) + RITMOS_CONSOLA.indices).forEach { r ->
                    Box(
                        Modifier.fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(if (ritmo == r) MaterialTheme.colorScheme.primary else Pieza)
                            .clickable { ritmo = r }.padding(horizontal = 10.dp),
                        Alignment.Center
                    ) { Text(r?.let { RITMOS_CONSOLA[it] } ?: "Una vez", color = if (ritmo == r) Color.Black else Color.White, fontSize = 12.sp, maxLines = 1) }
                }
            }
            Tecla("Parar", Modifier.width(52.dp).fillMaxHeight(), habilitada = consola.bucles.any { it >= 0 }) { consola.pararBucles() }
        }
        SONIDOS_CONSOLA.withIndex().chunked(4).forEach { fila ->
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                fila.forEach { (i, nombre) ->
                    val va = consola.bucles[i]
                    Tecla(nombre, Modifier.weight(1f).fillMaxHeight(), encendida = va >= 0, detalle = RITMOS_CONSOLA.getOrNull(va)) { consola.tocarEfecto(i, ritmo) }
                }
            }
        }
    }
}

@Composable
private fun Rejillas(consola: ConsolaDj) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        consola.platos.forEach { p -> RejillaDe(consola, p, Modifier.weight(1f)) }
    }
    ConNombre("Volumen general") { Fader(consola.general, 0f..1f, 0.8f, "Volumen general", Color.White, it, vertical = false, onCambio = consola::cambiarGeneral) }
    ConNombre("Nivel de efectos") { Fader(consola.nivelSonidos, 0f..1.5f, 1f, "Nivel de los efectos", Color.White, it, vertical = false, onCambio = consola::cambiarNivelSonidos) }
    Text(consola.salida ?: "Abriendo la salida de audio", color = Tenue, fontSize = 10.sp)
}

@Composable
private fun ConNombre(nombre: String, contenido: @Composable (Modifier) -> Unit) = Row(Modifier.height(30.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(nombre, Modifier.width(100.dp), color = Color.White, fontSize = 11.sp, maxLines = 1)
    contenido(Modifier.weight(1f).fillMaxHeight())
}

@Composable
private fun RejillaDe(consola: ConsolaDj, p: EstadoPlato, modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val g = p.rejilla
    Text(
        when {
            p.buscandoGolpes -> "Buscando los golpes"
            g == null -> "Plato ${p.numero + 1}: sin rejilla"
            g.confianza < CONFIANZA_REJILLA -> "Plato ${p.numero + 1}: dudosa, revísala"
            else -> "Plato ${p.numero + 1}: lista"
        },
        Modifier.fillMaxWidth(), color = ColoresPlato[p.numero], fontSize = 11.sp, maxLines = 1, textAlign = TextAlign.Center
    )
    Teclas(g != null, "◀ 10 ms" to { consola.moverRejilla(p, -0.010) }, "10 ms ▶" to { consola.moverRejilla(p, 0.010) })
    Teclas(g != null, "½ golpe" to { consola.correrGolpes(p, 0.5) }, "1 golpe" to { consola.correrGolpes(p, 1.0) })
    Teclas(g != null, "BPM ÷2" to { consola.multiplicarBpm(p, 0.5) }, "BPM ×2" to { consola.multiplicarBpm(p, 2.0) })
    Teclas(g != null, "Aquí empieza el compás" to { consola.empezarCompasAqui(p) })
}

@Composable
private fun Teclas(habilitadas: Boolean, vararg teclas: Pair<String, () -> Unit>) = Row(Modifier.fillMaxWidth().height(32.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    teclas.forEach { (texto, accion) -> Tecla(texto, Modifier.weight(1f).fillMaxHeight(), habilitada = habilitadas, onToque = accion) }
}

// ---------- Elegir canción ----------

@Composable
private fun ElegirCancion(canciones: List<Cancion>, perfiles: Map<Long, PerfilMusical>, plato: EstadoPlato, onCerrar: () -> Unit, onElegir: (Cancion) -> Unit) {
    var texto by remember { mutableStateOf("") }
    val halladas by produceState(emptyList<Cancion>(), canciones, texto) {
        value = withContext(Dispatchers.Default) {
            val q = Normalizacion.normalizar(texto)
            // Una pista de un .cue es solo un trozo del archivo, y la consola lo leería entero
            canciones.filter { it.tramo == null && (q.isEmpty() || q in Normalizacion.normalizar("${it.titulo} ${it.artista}")) }
        }
    }
    // Tapa toda la consola: que un toque aquí no mueva lo de atrás
    Column(Modifier.fillMaxSize().background(Fondo).pointerInput(Unit) { detectTapGestures { } }.imePadding().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(texto, { texto = it }, Modifier.weight(1f), singleLine = true, label = { Text("Canción o artista para el plato ${plato.numero + 1}") })
            Tecla("Cerrar", Modifier.width(80.dp).height(44.dp), onToque = onCerrar)
        }
        Spacer(Modifier.height(6.dp))
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(halladas, key = { it.id }) { c ->
                Row(Modifier.fillMaxWidth().clickable { onElegir(c) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(c.titulo, color = Color.White, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(c.artista, color = Tenue, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val m = perfiles[c.id]
                    Text(
                        listOfNotNull(m?.bpm?.let { textoBpm(it.valor) }, m?.tonalidad?.valor?.camelot).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
        }
    }
}
