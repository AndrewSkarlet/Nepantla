package com.project.nepantla

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.content.ContentUris
import android.os.SystemClock
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.animation.core.RepeatMode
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
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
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

// ---------- Panel «Diagnóstico de reproducción» ----------
//
// Se abre al tocar la etiqueta de formato. Muestra lo que informa el motor activo
// (Nepantla Core) y permite grabar una sesión.
// Mientras está abierto se actualiza una vez por segundo; cerrado, no consulta nada.

private val RojoGrabar = Color(0xFFD32F2F)
private const val NO_DISPONIBLE = "No disponible"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaDiagnostico(cancion: Cancion?, onCerrar: () -> Unit) {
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
    // Nombre del archivo (sin carpeta): solo para mostrarlo aquí
    val nombreArchivo by produceState<String?>(initialValue = null, cancion?.id) {
        value = cancion?.let { c ->
            withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.query(
                        c.uri,
                        arrayOf(MediaStore.Audio.Media.DISPLAY_NAME), null, null, null
                    )?.use { if (it.moveToFirst()) it.getString(0) else null }
                }.getOrNull()
            }
        }
    }

    Solapa(onCerrar) {
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        ) {
            TituloHoja("Diagnóstico de reproducción")
            val motor = instantanea?.optString("motor_activo")
            ChipMotor(motor)
            Spacer(Modifier.height(12.dp))
            TarjetaGrabacion(onHistorial = { verHistorial = true })
            Spacer(Modifier.height(16.dp))

            val i = instantanea
            if (i == null) {
                Text("Leyendo…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val archivo = i.optJSONObject("archivo")
                val dec = i.optJSONObject("decodificador")
                val mot = i.optJSONObject("motor")
                val rem = i.optJSONObject("remuestreador")
                val sal = i.optJSONObject("salida")
                BloqueDiagnostico("Archivo de origen", listOf(
                    "Nombre" to (nombreArchivo ?: NO_DISPONIBLE),
                    "Contenedor" to texto(archivo, "contenedor"),
                    "Códec" to texto(archivo, "codec"),
                    "Frecuencia" to hz(archivo, "frecuencia_hz"),
                    "Bits" to texto(archivo, "bits", " bits"),
                    "Canales" to texto(archivo, "canales"),
                    "Duración" to duracion(archivo, "duracion_ms")
                ))
                BloqueDiagnostico("Decodificador", listOf(
                    "Nombre" to texto(dec, "nombre"),
                    "Versión" to texto(dec, "version"),
                    "Códec" to texto(dec, "codec"),
                    "Formato PCM" to texto(dec, "formato_pcm")
                ))
                BloqueDiagnostico("Motor", listOf(
                    "Nombre" to texto(mot, "nombre"),
                    "Versión" to texto(mot, "version"),
                    "Versión de la interfaz" to texto(mot, "version_interfaz"),
                    "Commit" to texto(mot, "commit")
                ))
                BloqueDiagnostico("Remuestreador", listOf(
                    "Solicitado" to texto(rem, "solicitado"),
                    "Activo" to siNo(rem, "activo"),
                    "Algoritmo" to texto(rem, "algoritmo"),
                    "Calidad" to texto(rem, "calidad"),
                    "Fase" to texto(rem, "fase"),
                    "Filtro empinado" to siNo(rem, "filtro_empinado"),
                    "Entrada" to hz(rem, "entrada_hz"),
                    "Salida" to hz(rem, "salida_hz"),
                    "Motor interno" to texto(rem, "motor_interno")
                ), nota = rem?.textoONulo("nota"))
                BloqueDiagnostico("Salida", listOf(
                    "Backend" to texto(sal, "backend"),
                    "Dispositivo" to texto(sal, "dispositivo"),
                    "Frecuencia solicitada" to hz(sal, "frecuencia_solicitada_hz"),
                    "Frecuencia aceptada" to hz(sal, "frecuencia_aceptada_hz"),
                    "Formato solicitado" to texto(sal, "formato_solicitado"),
                    "Formato aceptado" to texto(sal, "formato_aceptado"),
                    "Canales" to texto(sal, "canales"),
                    "Compartido o exclusivo" to texto(sal, "modo"),
                    "Ráfaga" to texto(sal, "rafaga_frames", " frames"),
                    "Capacidad del búfer" to texto(sal, "capacidad_bufer_frames", " frames"),
                    "Latencia (estimación)" to latencia(sal)
                ))
                BloqueDiagnostico("Hardware (flujo que suena)", filasHardware(i.optJSONObject("hardware")),
                    nota = "Lo que Android entrega al controlador de audio del dispositivo; lo que recibe el DAC no se puede leer. Desde Android 14.")
                BloqueDiagnostico("Hardware (sondeo)", filasHardware(i.optJSONObject("hardware_sondeo")),
                    nota = "Un flujo aparte que se abre al cambiar de dispositivo, sin baja latencia: puede ir por otro mezclador.")
                BloqueDiagnostico("Perfil de la salida", filasPerfilSalida(i.optJSONObject("perfil_salida")),
                    nota = "Si el flujo y el sondeo no coinciden manda el flujo, desde la siguiente vez que se abre la salida.")
                val tr = i.optJSONObject("transiciones")
                BloqueDiagnostico("Transición entre pistas", listOf(
                    "Pista siguiente" to when (tr?.textoONulo("siguiente")) {
                        null -> NO_DISPONIBLE
                        "LISTA" -> "Preparada" + (tr?.largoONulo("ms_preparacion")?.let { " en $it ms" } ?: "")
                        "PREPARANDO" -> "Preparando"
                        "FALLIDA" -> "No se pudo preparar"
                        else -> "Ninguna"
                    },
                    "Última transición" to (textoUltimaTransicion(tr) ?: NO_DISPONIBLE),
                    "Bit-perfect (sin remuestreo ni EQ)" to siNo(tr, "ultima_bit_perfecta"),
                    "Encoder delay / padding" to when (tr?.textoONulo("metadatos_gapless")) {
                        null -> NO_DISPONIBLE
                        "DECLARADOS_POR_EL_CONTENEDOR" -> "${tr?.largoONulo("retardo_codificador_frames") ?: 0} / ${tr?.largoONulo("relleno_codificador_frames") ?: 0} frames (se recortan)"
                        else -> "El archivo no los declara"
                    }
                ), nota = tr?.textoONulo("nota"))
            }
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
private fun ChipMotor(motor: String?) {
    val nombre = when (motor) {
        InstantaneaAudio.MOTOR_NEPANTLA -> "Nepantla Core"
        InstantaneaAudio.MOTOR_EXOPLAYER -> "ExoPlayer"
        else -> "…"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text("Motor activo: ", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
        Text(nombre, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
private fun TarjetaGrabacion(onHistorial: () -> Unit) {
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
        TextButton(onClick = onHistorial, modifier = Modifier.align(Alignment.End)) { Text("Historial de diagnósticos") }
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

@Composable
private fun BloqueDiagnostico(titulo: String, filas: List<Pair<String, String>>, nota: String? = null) {
    Text(titulo, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 6.dp, top = 4.dp, bottom = 6.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(colorTarjeta())
            .padding(horizontal = 18.dp, vertical = 12.dp)
    ) {
        filas.forEach { (etiqueta, valor) ->
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                Text(etiqueta, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.45f))
                Text(
                    valor,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (valor == NO_DISPONIBLE) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(0.55f)
                )
            }
        }
        nota?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

// ---------- Formato de valores (null = «No disponible», nunca 0) ----------

private fun texto(o: JSONObject?, clave: String, unidad: String = ""): String =
    if (o == null || o.isNull(clave)) NO_DISPONIBLE else o.opt(clave)?.toString() + unidad

private fun siNo(o: JSONObject?, clave: String): String =
    if (o == null || o.isNull(clave)) NO_DISPONIBLE else if (o.optBoolean(clave)) "Sí" else "No"

private fun hz(o: JSONObject?, clave: String): String =
    o?.largoONulo(clave)?.takeIf { it > 0 }?.let { "${textoKhz(it.toInt())} ($it Hz)" } ?: NO_DISPONIBLE

private fun duracion(o: JSONObject?, clave: String): String =
    o?.largoONulo(clave)?.let { ms -> val s = ms / 1000; "%d:%02d".format(s / 60, s % 60) } ?: NO_DISPONIBLE

private fun latencia(o: JSONObject?): String =
    o?.decimalONulo("latencia_estimada_ms")?.let { String.format(Locale.US, "≈ %.1f ms", it) } ?: NO_DISPONIBLE

// ---------- Historial propio del diagnóstico ----------

@Composable
fun HistorialDiagnostico(onCerrar: () -> Unit) {
    val context = LocalContext.current
    val version = DiagnosticoReproduccion.versionHistorial
    val archivos = remember(version) { DiagnosticoReproduccion.listar(context) }
    var exportando by remember { mutableStateOf<File?>(null) }
    var confirmarBorrado by remember { mutableStateOf(false) }
    val alcance = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { BarrasDeHoja(ajustarBordes = false); Text("Historial de diagnósticos") },
        text = {
            if (archivos.isEmpty()) {
                Text("Aún no hay grabaciones. Toca «Grabar sesión» en el diagnóstico de reproducción.")
            } else Column(Modifier.verticalScroll(rememberScrollState())) {
                archivos.forEach { archivo ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { exportando = archivo }
                            .padding(vertical = 8.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(fechaDe(archivo), style = MaterialTheme.typography.bodyLarge)
                            Text("${archivo.length() / 1024} KB", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { exportando = archivo }) { Text("Exportar") }
                        TextButton(onClick = { DiagnosticoReproduccion.borrar(archivo) }) { Text("Borrar") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onCerrar) { Text("Listo") } },
        dismissButton = {
            if (archivos.isNotEmpty()) TextButton(onClick = { confirmarBorrado = true }) { Text("Borrar todo") }
        }
    )
    if (confirmarBorrado) {
        AlertDialog(
            onDismissRequest = { confirmarBorrado = false },
            title = { BarrasDeHoja(ajustarBordes = false); Text("¿Borrar todos los diagnósticos?") },
            text = { Text("Se borran los informes guardados. El historial del Laboratorio no cambia.") },
            confirmButton = { TextButton(onClick = { DiagnosticoReproduccion.borrarTodo(context); confirmarBorrado = false }) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { confirmarBorrado = false }) { Text("Cancelar") } }
        )
    }
    exportando?.let { archivo ->
        // Bloque 6: títulos incluidos por defecto; solo se anonimizan los nombres Bluetooth
        var incluirNombres by remember(archivo) { mutableStateOf(true) }
        var incluirDispositivos by remember(archivo) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { exportando = null },
            title = { BarrasDeHoja(ajustarBordes = false); Text("Exportar informe") },
            text = {
                Column {
                    Text("Se comparte el informe (.nadreport) y una versión legible (.txt). Nunca incluye audio ni rutas.")
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
                        Text("Incluir títulos y nombres de archivo", modifier = Modifier.weight(1f))
                        Switch(checked = incluirNombres, onCheckedChange = { incluirNombres = it })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Text("Incluir nombres de dispositivos al exportar", modifier = Modifier.weight(1f))
                        Switch(checked = incluirDispositivos, onCheckedChange = { incluirDispositivos = it })
                    }
                    Text("Apagado: los nombres Bluetooth se cambian por «Bluetooth». Los de USB se quedan.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    // La preparación del informe va fuera del hilo principal
                    alcance.launch {
                        try {
                            DiagnosticoReproduccion.compartir(context, archivo, incluirNombres, incluirDispositivos)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            Toast.makeText(context, "No se pudo exportar: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                    exportando = null
                }) { Text("Compartir") }
            },
            dismissButton = { TextButton(onClick = { exportando = null }) { Text("Cancelar") } }
        )
    }
}

private fun fechaDe(archivo: File): String {
    // nepantla-reproduccion-20261207-153012 → 07/12/2026 15:30:12
    val sello = archivo.nameWithoutExtension.substringAfter("nepantla-reproduccion-", "")
    return runCatching {
        val fecha = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(sello)!!
        SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(fecha)
    }.getOrElse { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(archivo.lastModified())) }
}
