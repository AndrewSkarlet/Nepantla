package com.project.nepantla

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.project.nepantla.busqueda.Normalizacion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------- Ajustes › Nepantla Depuración › PlaylistDJ (experimento) ----------
//
// Una pantalla para probar la consola en un teléfono; el diseño definitivo es otra cosa (docs/ESTADO-dj.md).

private const val CADA_MS = 16L

@Composable
fun AjustesConsolaDj(canciones: List<Cancion>) {
    val context = LocalContext.current
    val ciclo = LocalLifecycleOwner.current.lifecycle
    val vista = LocalView.current
    val consola = remember { ConsolaDj(context) }
    var eligiendo by remember { mutableStateOf<EstadoPlato?>(null) }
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

    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            consola.salida ?: "Abriendo la salida de audio", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            consola.platos.forEach { p -> Plato(consola, p, Modifier.weight(1f)) { eligiendo = p } }
        }
        TarjetaConsola("Crossfader") {
            Slider(
                consola.cruce, consola::cruzar, Modifier.semantics { contentDescription = "Crossfader: a la izquierda el plato 1, a la derecha el 2" },
                valueRange = -1f..1f
            )
            GrupoConectado(
                opciones = listOf("Suave", "Corte"), seleccion = if (consola.corte) 1 else 0,
                onSeleccion = { consola.cambiarCorte(it == 1) }, fondoSinElegir = colorSobreTarjeta()
            )
        }
        TarjetaConsola("Efectos de sonido") {
            SONIDOS_CONSOLA.withIndex().chunked(4).forEach { fila ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    fila.forEach { (i, nombre) -> Boton(nombre, Modifier.weight(1f)) { consola.sonido(i) } }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            consola.platos.forEach { p ->
                TarjetaConsola("Plato ${p.numero + 1}", Modifier.weight(1f)) {
                    PerillaPlato.entries.forEach { Perilla(consola, p, it) }
                }
            }
        }
        TarjetaConsola("Volumen general") {
            Slider(consola.general, consola::cambiarGeneral, Modifier.semantics { contentDescription = "Volumen general" })
        }
        Text(
            "Toca el nombre de un control para regresarlo a su sitio.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp)
        )
    }

    eligiendo?.let { p ->
        ElegirCancion(canciones, perfiles, onCerrar = { eligiendo = null }) { c ->
            eligiendo = null
            consola.cargar(p, c, perfiles[c.id]?.bpm?.valor)
        }
    }
}

@Composable
private fun TarjetaConsola(titulo: String, modifier: Modifier = Modifier, contenido: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(colorTarjeta()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(titulo, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        contenido()
    }
}

@Composable
private fun Boton(texto: String, modifier: Modifier = Modifier, habilitado: Boolean = true, onClick: () -> Unit) = FilledTonalButton(
    onClick, modifier.height(48.dp), enabled = habilitado, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
) { Text(texto, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }

@Composable
private fun Plato(consola: ConsolaDj, p: EstadoPlato, modifier: Modifier, onElegir: () -> Unit) {
    val lista = p.cancion != null && p.avance == null
    TarjetaConsola("Plato ${p.numero + 1}", modifier) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onElegir).background(colorSobreTarjeta()).padding(10.dp)) {
            Text(p.cancion?.titulo ?: "Elegir canción", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                p.avance?.let { "Cargando $it %" } ?: p.cancion?.artista ?: "Toca aquí", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Disco(consola, p)
        Onda(consola, p)
        // La posición cambia 60 veces por segundo; el texto, una
        val tiempo by remember(p) { derivedStateOf { textoDuracion((p.posicion * 1000).toLong() / 1000 * 1000) } }
        Text(
            "$tiempo · ${p.bpmAhora?.let { "${textoBpm(it)} BPM" } ?: "sin BPM"}", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Boton(if (p.sonando) "Pausa" else "Tocar", Modifier.weight(1f), lista) { consola.alternar(p) }
            Boton("Al inicio", Modifier.weight(1f), lista) { consola.saltar(p, 0.0) }
        }
        Boton("Igualar BPM", Modifier.fillMaxWidth(), lista) { consola.igualar(p) }
    }
}

@Composable
private fun Disco(consola: ConsolaDj, p: EstadoPlato) {
    val marca = MaterialTheme.colorScheme.primary
    val surco = Color.White.copy(alpha = 0.10f)
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(1f)
            .semantics { contentDescription = "Disco del plato ${p.numero + 1}: arrástralo para hacer scratch" }
            .pointerInput(p) {
                awaitEachGesture {
                    val dedo = awaitFirstDown(requireUnconsumed = false)
                    // Consumido: si no, la página se desplazaría con el dedo
                    dedo.consume()
                    consola.tocar(p, true)
                    try {
                        val (cx, cy) = (size.width / 2f to size.height / 2f)
                        var antes = dedo.position
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == dedo.id } ?: break
                            // Todos los puntos que Android juntó desde el cuadro anterior, no solo el último
                            for (punto in c.historical.map { it.position } + c.position) {
                                consola.girar(p, segundosDelGiro(antes.x - cx, antes.y - cy, punto.x - cx, punto.y - cy, cx))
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
    ) {
        val radio = size.minDimension / 2
        drawCircle(Color(0xFF15110D), radio)
        for (k in 5..9) drawCircle(surco, radio * k / 10, style = Stroke(1.dp.toPx()))
        drawCircle(marca.copy(alpha = if (p.cancion == null) 0.25f else 0.85f), radio * 0.36f)
        drawCircle(Color(0xFF15110D), radio * 0.05f)
        // Leída aquí, la posición solo vuelve a dibujar el disco
        rotate(((p.posicion / SEGUNDOS_POR_VUELTA) % 1.0 * 360).toFloat()) {
            drawLine(Color.White, Offset(center.x, center.y - radio * 0.42f), Offset(center.x, center.y - radio * 0.92f), 3.dp.toPx(), StrokeCap.Round)
        }
    }
}

// La canción entera: lo que ya sonó va en color. Al tocarla se salta ahí
@Composable
private fun Onda(consola: ConsolaDj, p: EstadoPlato) {
    val (sono, falta) = MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    Canvas(
        Modifier.fillMaxWidth().height(44.dp).semantics { contentDescription = "Posición en la canción: toca para saltar" }
            .pointerInput(p) { detectTapGestures { if (p.segundos > 0) consola.saltar(p, it.x.toDouble() / size.width * p.segundos) } }
    ) {
        val barras = 60
        val ancho = size.width / barras
        val hasta = if (p.segundos > 0) p.posicion / p.segundos else 0.0
        repeat(barras) { i ->
            val tramo = p.onda.subList(p.onda.size * i / barras, p.onda.size * (i + 1) / barras)
            val alto = size.height * ((tramo.maxOrNull() ?: 0) / 100f).coerceIn(0.04f, 1f)
            drawRect(if (i < hasta * barras) sono else falta, Offset(i * ancho, (size.height - alto) / 2), Size(ancho * 0.7f, alto))
        }
    }
}

@Composable
private fun Perilla(consola: ConsolaDj, p: EstadoPlato, cual: PerillaPlato) {
    val valor = p.perillas.getValue(cual)
    Column {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { consola.mover(p, cual, cual.inicio) }.padding(4.dp)) {
            Text(cual.titulo, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.width(4.dp).weight(1f))
            Text(textoPerilla(cual, valor), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(
            valor, { consola.mover(p, cual, it) }, Modifier.height(36.dp).semantics { contentDescription = "${cual.titulo} del plato ${p.numero + 1}" },
            valueRange = cual.rango
        )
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
private fun ElegirCancion(canciones: List<Cancion>, perfiles: Map<Long, PerfilMusical>, onCerrar: () -> Unit, onElegir: (Cancion) -> Unit) {
    var texto by remember { mutableStateOf("") }
    val halladas by produceState(emptyList<Cancion>(), canciones, texto) {
        value = withContext(Dispatchers.Default) {
            val q = Normalizacion.normalizar(texto)
            // Una pista de un .cue es solo un trozo del archivo, y la consola lo leería entero
            canciones.filter { it.tramo == null && (q.isEmpty() || q in Normalizacion.normalizar("${it.titulo} ${it.artista}")) }
        }
    }
    Solapa(onCerrar, completa = true, desplazable = false) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding()) {
            OutlinedTextField(texto, { texto = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Buscar canción o artista") })
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(halladas, key = { it.id }) { c ->
                    Row(Modifier.fillMaxWidth().clickable { onElegir(c) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.titulo, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(c.artista, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
}
