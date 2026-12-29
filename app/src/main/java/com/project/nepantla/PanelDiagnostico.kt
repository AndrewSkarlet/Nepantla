package com.project.nepantla

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.content.ContentUris
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- Hoja «Cadena de audio» (antes, «Diagnóstico de reproducción») ----------
//
// Se abre al tocar la etiqueta de formato. Muestra por dónde pasa la canción según el motor activo
// (Nepantla Core; los pasos se arman en CadenaDeAudio.kt) y, si se activó en Nepantla Depuración, permite grabar una sesión.
// Mientras está abierto se actualiza una vez por segundo; cerrado, no consulta nada.

private val RojoGrabar = Color(0xFFD32F2F)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaDiagnostico(onCerrar: () -> Unit) {
    val context = LocalContext.current
    var verHistorial by remember { mutableStateOf(false) }
    // Se actualiza cada segundo mientras la app está a la vista (la grabación del
    // diagnóstico no depende de esto: sigue en su propio hilo)
    val ciclo = LocalLifecycleOwner.current.lifecycle
    val instantanea by produceState<JSONObject?>(initialValue = null, ciclo) {
        sondearMientrasVisible(ciclo, 1000) {
            value = withContext(Dispatchers.IO) { DiagnosticoReproduccion.instantanea(context) }
        }
    }
    // Al cambiar de dispositivo el reproductor vuelve a sondear y a abrir su salida, también en pausa. Si no
    // hay sesión que lo haga (la cola terminó), se sondea desde aquí
    val generacion by PropiedadesAudio.generacion.collectAsState()
    LaunchedEffect(generacion) {
        delay(2000)
        if (PropiedadesAudio.enCache<DetectorSalida.Deteccion>("deteccion") == null) withContext(Dispatchers.IO) {
            runCatching { DetectorSalida.detectar(context) }
        }
    }
    val hay = instantanea?.let(::haySonido) == true
    HojaConTitulo("Cadena de audio", if (hay) "Toca un paso para ver sus detalles" else null, onCerrar = onCerrar, abajo = 12.dp) {
        // Grabar se activa en Ajustes › Nepantla Depuración
        if (Depuracion.grabacion) {
            TarjetaGrabacion(onHistorial = { verHistorial = true })
            Spacer(Modifier.height(16.dp))
        }

        val i = instantanea
        if (i == null) {
            Text("Leyendo…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            if (!hay) Text(
                "No hay nada sonando. Pon una canción para ver por dónde pasa.", Modifier.padding(start = 6.dp, end = 6.dp, bottom = 14.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val pasos = pasosDeCadena(i)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(esquina(24))).background(colorTarjeta()).padding(vertical = 6.dp)) {
                pasos.forEachIndexed { n, p -> key(p.clave) { FilaDePaso(p, primero = n == 0, ultimo = n == pasos.lastIndex) } }
            }
            if (llegaIntacta(i) == true) Text(
                "Nada cambia la música: el DAC la recibe tal como está en el archivo.", Modifier.padding(start = 6.dp, end = 6.dp, top = 12.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(esquina(24))).background(colorTarjeta())) { FilaDePaso(masDatosDeCadena(i), primero = true, ultimo = true, conPunto = false) }
        }
    }
    if (verHistorial) HistorialDiagnostico(onCerrar = { verHistorial = false })
}

// Lo que usa el hardware (secciones «hardware» y «hardware_sondeo» de la instantánea)
internal fun filasHardware(h: JSONObject?): List<Pair<String, String>> = listOf(
    "Frecuencia" to hz(h, "frecuencia_hz"),
    "Formato" to texto(h, "formato"),
    "Canales" to texto(h, "canales"),
    "Rendimiento del flujo" to texto(h, "modo_rendimiento"),
    "Dispositivo" to texto(h, "dispositivo")
)

// Con qué formato se trata la salida, de dónde se sabe y quién baja los bits (sección «perfil_salida»)
internal fun filasPerfilSalida(p: JSONObject?): List<Pair<String, String>> = listOf(
    "Salida" to texto(p, "salida"),
    "Formato" to texto(p, "formato"),
    "De dónde se sabe" to texto(p, "origen"),
    "Aprendido del flujo" to texto(p, "formato_flujo"),
    "Sondeo" to texto(p, "formato_sondeo"),
    "Core entrega" to texto(p, "formato_entregado"),
    "Baja los bits" to texto(p, "baja_los_bits")
)

// Cómo se pasó a la pista que suena (sección «transiciones» de la instantánea); null = no hubo o no se sabe
internal fun textoUltimaTransicion(tr: JSONObject?): String? = when (tr?.textoONulo("ultima_tipo")) {
    null -> null
    "GAPLESS" -> if (tr.textoONulo("ultima_continuidad") == "CONTINUA") "Gapless, sin cortes" else "Gapless con faltantes"
    "CROSSFADE" -> "Crossfade" + (tr.largoONulo("ultima_crossfade_ms")
        ?.let { ms -> " de " + java.math.BigDecimal(ms).movePointLeft(3).setScale(1, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + " s" } ?: "")
    else -> "Salida reabierta" + (tr.largoONulo("ultima_corte_ms")?.let { " (corte ≈ $it ms)" } ?: "")
}

@Composable
internal fun TarjetaGrabacion(onHistorial: (() -> Unit)?) {
    val context = LocalContext.current
    val grabando = DiagnosticoReproduccion.grabando
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(colorTarjeta())
            .padding(horizontal = 18.dp, vertical = 16.dp)
    ) {
        if (grabando) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PuntoGrabando()
                Spacer(Modifier.width(10.dp))
                Text("Grabando · ${tiempoGrabacion()}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = {
                    DiagnosticoReproduccion.detener(context) { archivo, error ->
                        Toast.makeText(context, error ?: "Informe guardado: ${archivo?.nameWithoutExtension}", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Detener y guardar") }
        } else {
            Text("Grabar sesión", style = MaterialTheme.typography.titleMedium)
            Text(
                "Registra desde ahora cambios de canción, pausas, búsquedas, cambios de dispositivo, errores y subdesbordamientos, hasta que la detengas. No graba audio ni rutas de archivos.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 10.dp)
            )
            Button(
                onClick = {
                    DiagnosticoReproduccion.empezar(context)?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                },
                colors = ButtonDefaults.buttonColors(containerColor = RojoGrabar, contentColor = Color.White),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Grabar sesión") }
        }
        if (onHistorial != null) TextButton(onClick = onHistorial, modifier = Modifier.align(Alignment.End)) { Text("Historial de diagnósticos") }
    }
}

// Punto rojo que late mientras se graba (también se usa en la etiqueta de formato)
@Composable
fun PuntoGrabando(tamano: androidx.compose.ui.unit.Dp = 12.dp) {
    val latido = rememberInfiniteTransition(label = "grabando")
    val a by latido.animateFloat(1f, 0.35f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "alfa")
    Box(
        Modifier
            .size(tamano)
            .alpha(a)
            .background(RojoGrabar, CircleShape)
    )
}

// mm:ss desde que empezó la grabación
@Composable
fun tiempoGrabacion(): String {
    val inicio = DiagnosticoReproduccion.inicioGrabacion
    // Solo con la app a la vista (es un texto en pantalla); al volver se pone al día
    val ciclo = LocalLifecycleOwner.current.lifecycle
    val ahora by produceState(SystemClock.elapsedRealtime(), inicio, ciclo) {
        sondearMientrasVisible(ciclo, 500) { value = SystemClock.elapsedRealtime() }
    }
    val s = ((ahora - inicio) / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(s / 60, s % 60)
}

// Un paso: su punto en la línea, el nombre y un solo dato. Al tocarlo se abre lo técnico ahí mismo
@Composable
private fun FilaDePaso(p: PasoDeCadena, primero: Boolean, ultimo: Boolean, conPunto: Boolean = true) {
    val c = MaterialTheme.colorScheme
    var abierto by rememberSaveable { mutableStateOf(false) }
    val seAbre = p.detalles.isNotEmpty()
    val giro by animateFloatAsState(if (abierto) 180f else 0f, label = "flechaDePaso")
    val apagado = c.onSurfaceVariant
    val linea = c.outlineVariant
    val punto = if (p.trabaja) c.primary else apagado
    Column(
        Modifier.fillMaxWidth()
            .then(if (seAbre) Modifier.clickable(onClickLabel = if (abierto) "Ocultar los detalles" else "Ver los detalles") { abierto = !abierto } else Modifier)
            .drawBehind {
                if (!conPunto) return@drawBehind
                val x = 28.dp.toPx(); val y = ALTO_DE_PASO.toPx() / 2; val r = 6.dp.toPx(); val aire = r + 4.dp.toPx(); val grueso = 2.dp.toPx()
                if (!primero) drawLine(linea, Offset(x, 0f), Offset(x, y - aire), grueso)
                if (!ultimo) drawLine(linea, Offset(x, y + aire), Offset(x, size.height), grueso)
                if (p.trabaja) drawCircle(punto, r, Offset(x, y)) else drawCircle(punto, r - grueso / 2, Offset(x, y), style = Stroke(grueso))
            }
            .padding(start = if (conPunto) 50.dp else 18.dp, end = 14.dp)
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = ALTO_DE_PASO), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(p.nombre, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = if (p.trabaja) c.onSurface else apagado)
            Text(p.dato, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = apagado, textAlign = TextAlign.End)
            if (seAbre) Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(20.dp).rotate(giro), tint = apagado)
            else Spacer(Modifier.width(20.dp))
        }
        AnimatedVisibility(abierto && seAbre) {
            Column(Modifier.padding(bottom = 12.dp)) { p.detalles.forEach { DetallesTecnicos(it) } }
        }
    }
}

private val ALTO_DE_PASO = 52.dp

@Composable
private fun DetallesTecnicos(b: BloqueTecnico) {
    b.titulo?.let { Text(it, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)) }
    b.filas.forEach { (etiqueta, valor) ->
        Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
            Text(etiqueta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.45f))
            Text(valor, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End, modifier = Modifier.weight(0.55f))
        }
    }
    b.nota?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) }
}

// ---------- Historial propio del diagnóstico ----------

@Composable
fun HistorialDiagnostico(onCerrar: () -> Unit) {
    val context = LocalContext.current
    val version = DiagnosticoReproduccion.versionHistorial
    val archivos = remember(version) { DiagnosticoReproduccion.listar(context) }
    var exportando by remember { mutableStateOf<File?>(null) }
    var confirmarBorrado by remember { mutableStateOf(false) }
    HojaConTitulo("Sesiones guardadas", if (archivos.isEmpty()) "Aún no hay. Se graban desde Nepantla Depuración" else "Toca una para compartirla", onCerrar = onCerrar, completa = true) {
        if (archivos.isNotEmpty()) {
            GrupoDeFilas(arriba = 0.dp, lados = 0.dp) {
                archivos.forEach { archivo ->
                    fila(archivo.name) {
                        FilaAjuste(fechaDe(archivo), "${archivo.length() / 1024} KB", icono = R.drawable.ic_stats, onClick = { exportando = archivo }) {
                            IconButton({ DiagnosticoReproduccion.borrar(archivo) }) { Icon(painterResource(R.drawable.ic_delete), "Borrar la del ${fechaDe(archivo)}", tint = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
            BotonReiniciar("Borrar todas") { confirmarBorrado = true }
        }
    }
    if (confirmarBorrado) {
        DialogoPregunta(
            "¿Borrar todos los diagnósticos?", "Se borran los informes guardados. No se puede deshacer.",
            "Borrar", "Cancelar", peligro = true, onRechazar = { confirmarBorrado = false }
        ) { DiagnosticoReproduccion.borrarTodo(context); confirmarBorrado = false }
    }
    exportando?.let { archivo ->
        DialogoExportar("Exportar informe", onCerrar = { exportando = null }) { incluirNombres, incluirDispositivos ->
            DiagnosticoReproduccion.compartir(context, archivo, incluirNombres, incluirDispositivos)
        }
    }
}

// Qué nombres van en lo que se comparte. Los títulos, incluidos de entrada; los Bluetooth, no: pueden ser personales
@Composable
internal fun DialogoExportar(titulo: String, onCerrar: () -> Unit, onCompartir: suspend (incluirNombres: Boolean, incluirDispositivos: Boolean) -> Unit) {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    var incluirNombres by remember { mutableStateOf(true) }
    var incluirDispositivos by remember { mutableStateOf(false) }
    var preparando by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { BarrasDeHoja(ajustarBordes = false); Text(titulo) },
        text = {
            Column {
                Text("Se comparte el informe (.nadreport) y una versión legible (.txt). Nunca incluye audio ni rutas.")
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp).alternable(incluirNombres) { incluirNombres = it }) {
                    Text("Incluir títulos y nombres de archivo", modifier = Modifier.weight(1f))
                    Interruptor(checked = incluirNombres, onCheckedChange = null)
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp).alternable(incluirDispositivos) { incluirDispositivos = it }) {
                    Text("Incluir nombres de dispositivos al exportar", modifier = Modifier.weight(1f))
                    Interruptor(checked = incluirDispositivos, onCheckedChange = null)
                }
                Text("Apagado: los nombres Bluetooth se cambian por «Bluetooth». Los de USB se quedan.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            // Se cierra al terminar de prepararlo: antes, cerrarlo cancelaría la preparación
            TextButton(enabled = !preparando, onClick = {
                preparando = true
                alcance.launch {
                    try {
                        onCompartir(incluirNombres, incluirDispositivos)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Toast.makeText(context, "No se pudo exportar: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                    onCerrar()
                }
            }) { Text(if (preparando) "Preparando…" else "Compartir") }
        },
        dismissButton = { TextButton(onClick = onCerrar) { Text("Cancelar") } }
    )
}

private fun fechaDe(archivo: File): String {
    // nepantla-reproduccion-20261207-153012 → 07/12/2026 15:30:12
    val sello = archivo.nameWithoutExtension.substringAfter("nepantla-reproduccion-", "")
    return runCatching {
        val fecha = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(sello)!!
        SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(fecha)
    }.getOrElse { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(archivo.lastModified())) }
}
