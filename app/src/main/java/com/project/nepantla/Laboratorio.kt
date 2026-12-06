package com.project.nepantla

import android.content.ClipData
import android.media.AudioManager
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

// ---------- Laboratorio del motor: consola de diagnóstico ----------
//
// Prueba el motor Nepantla con la canción actual (ExoPlayer se pausa, no se
// modifica) y muestra en vivo qué pasa en cada etapa del pipeline.
// Lo que el motor no sabe se muestra como "Desconocido", nunca como 0.

private val PESTANAS = listOf("Resumen", "Pipeline", "Rendimiento", "Formatos", "Eventos")
private val NIVELES = listOf("RASTREO", "DEPURACION", "INFO", "ADVERTENCIA", "ERROR")
private val NOMBRE_NIVEL = mapOf(
    "RASTREO" to "Rastreo", "DEPURACION" to "Depuración", "INFO" to "Info",
    "ADVERTENCIA" to "Advertencia", "ERROR" to "Error"
)
private val MODULOS = listOf("MOTOR", "LECTOR", "DECODIFICADOR", "PCM", "BUFER", "SALIDA", "JNI")
private val NOMBRE_MODULO = mapOf(
    "MOTOR" to "Motor", "LECTOR" to "Lector", "DECODIFICADOR" to "Decodificador", "PCM" to "PCM",
    "BUFER" to "Búfer", "SALIDA" to "Salida", "JNI" to "JNI"
)
private val NOMBRE_ESTADO = mapOf(
    "INACTIVO" to "Inactivo", "INICIALIZANDO" to "Inicializando", "LEYENDO" to "Leyendo",
    "DECODIFICANDO" to "Decodificando", "PROCESANDO" to "Procesando", "LLENANDO_BUFER" to "Llenando búfer",
    "INICIANDO_SALIDA" to "Iniciando salida", "REPRODUCIENDO" to "Reproduciendo", "EN_PAUSA" to "En pausa",
    "VACIANDO" to "Vaciando búfer", "COMPLETADO" to "Completado", "DETENIENDO" to "Deteniendo",
    "DETENIDO" to "Detenido", "ERROR_RECUPERABLE" to "Error recuperable", "ERROR_FATAL" to "Error fatal"
)
private val ESTADOS_ACTIVOS = setOf(
    "INICIALIZANDO", "LEYENDO", "DECODIFICANDO", "PROCESANDO", "LLENANDO_BUFER",
    "INICIANDO_SALIDA", "REPRODUCIENDO", "EN_PAUSA", "VACIANDO", "DETENIENDO"
)
private const val DESCONOCIDO = "Desconocido"
private const val MAX_HISTORIA = 120 // ≈30 s a 4 muestras por segundo

private fun numero(x: Double?, decimales: Int = 1, unidad: String = "") =
    x?.let { String.format(Locale.US, "%.${decimales}f", it) + unidad } ?: DESCONOCIDO

private fun JSONObject?.t(clave: String, unidad: String = ""): String =
    this?.textoONulo(clave)?.let { it + unidad } ?: DESCONOCIDO

private fun hz(o: JSONObject?, clave: String) = o?.largoONulo(clave)?.let { textoKhz(it.toInt()) } ?: DESCONOCIDO

private fun SnapshotStateList<Float>.agregar(v: Float) {
    add(v)
    if (size > MAX_HISTORIA) removeAt(0)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HojaLaboratorio(acciones: AccionesReproductor?, canciones: List<Cancion>, onCerrar: () -> Unit) {
    val context = LocalContext.current
    val estadoReproductor = LocalEstadoReproductor.current
    val alcance = rememberCoroutineScope()
    val cancion = remember(estadoReproductor?.idActual, canciones) { canciones.firstOrNull { it.id == estadoReproductor?.idActual } }

    var backend by rememberSaveable { mutableStateOf(MotorNepantla.Backend.AAUDIO) }
    var exclusivo by rememberSaveable { mutableStateOf(false) }
    var pestana by rememberSaveable { mutableIntStateOf(0) }
    var foto by remember { mutableStateOf<JSONObject?>(null) }
    var errorInicio by remember { mutableStateOf<String?>(null) }
    var verInforme by remember { mutableStateOf(false) }
    val eventos = remember { mutableStateListOf<JSONObject>() }
    var ultimoEvento by remember { mutableLongStateOf(0L) }
    val historiaBufer = remember { mutableStateListOf<Float>() }
    val historiaRtf = remember { mutableStateListOf<Float>() }
    val historiaFaltantes = remember { mutableStateListOf<Float>() }

    // Consulta al motor 4 veces por segundo (el motor responde con una foto atómica)
    LaunchedEffect(Unit) {
        while (true) {
            val (f, nuevos) = withContext(Dispatchers.Default) {
                MotorNepantla.estado() to MotorNepantla.eventos(ultimoEvento)
            }
            foto = f
            for (i in 0 until nuevos.length()) nuevos.optJSONObject(i)?.let { e ->
                eventos.add(e)
                ultimoEvento = maxOf(ultimoEvento, e.optLong("id"))
            }
            if (eventos.size > 1500) eventos.removeRange(0, eventos.size - 1500)
            val m = f?.optJSONObject("metricas")
            if (f?.optString("estado") in ESTADOS_ACTIVOS && m != null) {
                historiaBufer.agregar((m.decimalONulo("bufer_ocupacion_porcentaje") ?: 0.0).toFloat())
                historiaRtf.agregar((m.decimalONulo("factor_tiempo_real_ventana") ?: 0.0).toFloat())
                historiaFaltantes.agregar(m.optLong("subdesbordamientos").toFloat())
            }
            delay(250)
        }
    }
    DisposableEffect(Unit) { onDispose { MotorNepantla.detener() } }

    val estadoMotor = foto?.optString("estado") ?: "INACTIVO"
    val activo = estadoMotor in ESTADOS_ACTIVOS
    val pausado = estadoMotor == "EN_PAUSA"

    ModalBottomSheet(onDismissRequest = onCerrar, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        BarrasDeHoja()
        Column(
            Modifier
                .fillMaxHeight(0.94f)
                .navigationBarsPadding()
        ) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("Laboratorio del motor", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "Consola de diagnóstico · motor ${MotorNepantla.version() ?: "no disponible"}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            PrimaryScrollableTabRow(selectedTabIndex = pestana, edgePadding = 12.dp, containerColor = Color.Transparent) {
                PESTANAS.forEachIndexed { i, nombre ->
                    Tab(selected = pestana == i, onClick = { pestana = i }, text = { Text(nombre) })
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (pestana) {
                    0 -> Desplazable {
                        Resumen(foto, cancion, errorInicio)
                        Spacer(Modifier.height(14.dp))
                        Controles(
                            backend = backend, onBackend = { backend = it },
                            exclusivo = exclusivo, onExclusivo = { exclusivo = it },
                            activo = activo
                        )
                    }
                    1 -> Desplazable { Pipeline(foto) }
                    2 -> Desplazable { Rendimiento(foto, historiaBufer, historiaRtf, historiaFaltantes) }
                    3 -> Desplazable { Formatos(foto) }
                    else -> Eventos(eventos, onLimpiar = { eventos.clear() })
                }
            }
            // Barra de acciones (siempre visible)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    enabled = MotorNepantla.disponible && cancion != null,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).height(52.dp),
                    onClick = {
                        val c = cancion ?: return@Button
                        acciones?.pausar() // Que ExoPlayer no suene encima
                        historiaBufer.clear(); historiaRtf.clear(); historiaFaltantes.clear()
                        alcance.launch {
                            errorInicio = withContext(Dispatchers.IO) { MotorNepantla.reproducir(context, c, backend, exclusivo) }
                        }
                    }
                ) {
                    Icon(painterResource(R.drawable.ic_play), null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (activo) "Reiniciar" else "Probar")
                }
                FilledTonalIconButton(
                    enabled = activo,
                    onClick = { MotorNepantla.pausar(!pausado) },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.size(52.dp)
                ) {
                    Icon(painterResource(if (pausado) R.drawable.ic_play else R.drawable.ic_pause), if (pausado) "Reanudar" else "Pausa")
                }
                FilledTonalIconButton(
                    enabled = activo,
                    onClick = { alcance.launch(Dispatchers.IO) { MotorNepantla.detener() } },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.size(52.dp)
                ) {
                    Icon(painterResource(R.drawable.ic_close), "Detener")
                }
                FilledTonalIconButton(
                    enabled = foto?.has("sesion") == true,
                    onClick = { verInforme = true },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.size(52.dp)
                ) {
                    Icon(painterResource(R.drawable.ic_share), "Exportar informe")
                }
            }
        }
    }

    if (verInforme) VistaPreviaInforme(cancion, onCerrar = { verInforme = false })
}

@Composable
private fun Desplazable(contenido: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        content = contenido
    )
}

// Grupo de filas clave/valor (seleccionables para copiar)
@Composable
private fun Filas(titulo: String?, filas: List<Pair<String, String>>) {
    if (titulo != null) Text(
        titulo,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 6.dp)
    )
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            filas.forEachIndexed { i, (k, v) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(formaEnGrupo(i, filas.size))
                        .background(colorTarjeta())
                        .padding(horizontal = 18.dp, vertical = 12.dp)
                ) {
                    Text(k, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(150.dp))
                    Text(
                        v,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (v == DESCONOCIDO) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

// ---------- Resumen ----------

@Composable
private fun Resumen(foto: JSONObject?, cancion: Cancion?, errorInicio: String?) {
    val origen = foto?.optJSONObject("origen")
    val salida = foto?.optJSONObject("salida")
    val m = foto?.optJSONObject("metricas")
    val estado = foto?.optString("estado") ?: "INACTIVO"
    val duracion = foto?.largoONulo("duracion_ms")
    val filas = buildList {
        add("Motor" to if (MotorNepantla.disponible) "Disponible" else "No disponible")
        MotorNepantla.errorCarga?.let { add("Motivo de carga" to it) }
        add("Canción" to (cancion?.titulo ?: "Pon a sonar algo primero"))
        if (foto?.has("sesion") == true) {
            add("Sesión" to "#${foto.optLong("sesion")} · ${if (foto.optString("backend") == "CPAL_OBOE") "cpal / Oboe" else "AAudio directo"}")
            add("Estado" to (NOMBRE_ESTADO[estado] ?: estado))
            foto.textoONulo("motivo")?.let { add("Motivo de cierre" to it) }
            add("Avance" to "${textoDuracion(foto.optLong("posicion_ms"))} / ${duracion?.let(::textoDuracion) ?: DESCONOCIDO}")
            add("Origen" to "${origen.t("codec")} · ${hz(origen, "frecuencia")} · ${origen?.largoONulo("bits")?.let { "$it bits" } ?: DESCONOCIDO}")
            add("Salida" to "${hz(salida, "frecuencia_aceptada")} aceptados · ${salida.t("modo_compartido")}")
            add("Búfer" to numero(m?.decimalONulo("bufer_ocupacion_porcentaje"), 0, " %"))
            add("Subdesbordamientos" to "${m?.optLong("subdesbordamientos") ?: 0} motor · ${m?.optLong("subdesbordamientos_sistema") ?: 0} AAudio")
        }
        errorInicio?.let { add("Error al iniciar" to it) }
    }
    Filas(null, filas)
    MotorNepantla.errorCarga?.let { BotonCopiar("Copiar el motivo", it) }
}

@Composable
private fun BotonCopiar(texto: String, contenido: String) {
    val context = LocalContext.current
    val portapapeles = LocalClipboard.current
    val alcance = rememberCoroutineScope()
    TextButton(onClick = {
        alcance.launch { portapapeles.setClipEntry(ClipEntry(ClipData.newPlainText("Nepantla", contenido))) }
        Toast.makeText(context, "Copiado", Toast.LENGTH_SHORT).show()
    }) { Text(texto) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Controles(
    backend: MotorNepantla.Backend,
    onBackend: (MotorNepantla.Backend) -> Unit,
    exclusivo: Boolean,
    onExclusivo: (Boolean) -> Unit,
    activo: Boolean
) {
    Text("Salida de audio", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
    val opciones = MotorNepantla.Backend.entries
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        opciones.forEachIndexed { i, b ->
            SegmentedButton(
                selected = backend == b,
                onClick = { onBackend(b) },
                shape = SegmentedButtonDefaults.itemShape(i, opciones.size)
            ) { Text(b.nombre) }
        }
    }
    Text(
        backend.descripcion + if (activo) " · aplica al reiniciar" else "",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 6.dp)
    )
    if (backend == MotorNepantla.Backend.AAUDIO) {
        Row(
            Modifier
                .padding(top = 10.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(colorTarjeta())
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Pedir modo exclusivo", style = MaterialTheme.typography.bodyLarge)
                Text("Android puede negarlo; el informe dirá qué concedió", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = exclusivo, onCheckedChange = onExclusivo)
        }
    }
}

// ---------- Pipeline ----------

@Composable
private fun Pipeline(foto: JSONObject?) {
    val origen = foto?.optJSONObject("origen")
    val pcm = foto?.optJSONObject("pcm")
    val salida = foto?.optJSONObject("salida")
    val m = foto?.optJSONObject("metricas")
    val estado = foto?.optString("estado") ?: "INACTIVO"
    val hay = foto?.has("sesion") == true
    val etapas = listOf(
        Triple("Archivo", origen.t("contenedor"), if (origen != null) "LISTO" else "—"),
        Triple("Lector", m?.let { "${it.optLong("bytes_leidos") / 1024} KiB leídos · ${it.optLong("errores_lectura")} errores" } ?: DESCONOCIDO, if (hay && origen != null) "LISTO" else "—"),
        Triple("Decodificador", "Symphonia · ${origen.t("codec")} · ${m?.optLong("paquetes") ?: 0} paquetes, ${m?.optLong("paquetes_danados") ?: 0} dañados", if (estado in ESTADOS_ACTIVOS) "ACTIVO" else if (hay) "INACTIVO" else "—"),
        Triple("PCM interno", "${pcm.t("precision_procesamiento")} · ${pcm?.optLong("canales")?.takeIf { pcm.has("canales") } ?: DESCONOCIDO} canales", if (pcm != null) "LISTO" else "—"),
        Triple("DSP", "No implementado: el audio pasa sin procesar", "SIN_DSP"),
        Triple("Búfer", "${numero(m?.decimalONulo("bufer_ocupacion_porcentaje"), 0, " %")} · ${m?.largoONulo("bufer_audio_ms")?.let { "$it ms de audio" } ?: DESCONOCIDO}", if (estado in ESTADOS_ACTIVOS) "ACTIVO" else "—"),
        Triple("Salida", "${salida.t("backend")} · ${hz(salida, "frecuencia_aceptada")} · ${salida.t("formato_aceptado")}", if (estado == "REPRODUCIENDO") "SONANDO" else if (salida != null) "ABIERTA" else "—"),
        Triple("Android", "Modo ${salida.t("modo_compartido")} · mezclador ${hz(salida, "frecuencia_mezclador_sondeo")}", if (salida != null) "LISTO" else "—")
    )
    Filas("Estado: ${NOMBRE_ESTADO[estado] ?: estado}", etapas.map { (n, d, e) -> "$n  ·  ${e.lowercase().replaceFirstChar { it.uppercase() }}" to d })
    foto?.optJSONArray("conversiones")?.takeIf { it.length() > 0 }?.let { c ->
        Filas("Conversiones aplicadas", (0 until c.length()).map { "${it + 1}" to c.getString(it) })
    }
}

// ---------- Rendimiento ----------

@Composable
private fun Rendimiento(foto: JSONObject?, bufer: List<Float>, rtf: List<Float>, faltantes: List<Float>) {
    val m = foto?.optJSONObject("metricas")
    Grafica("Ocupación del búfer (%)", bufer, maximo = 100f)
    Grafica("Velocidad de decodificación (× tiempo real, ventana de 1 s)", rtf)
    Grafica("Subdesbordamientos acumulados", faltantes)
    Filas("Lectura", listOf(
        "Bytes leídos" to (m?.optLong("bytes_leidos")?.toString() ?: DESCONOCIDO),
        "Velocidad" to numero(m?.decimalONulo("lectura_bytes_por_segundo")?.div(1024 * 1024), 1, " MiB/s"),
        "Errores" to (m?.optLong("errores_lectura")?.toString() ?: DESCONOCIDO)
    ))
    Filas("Decodificación", listOf(
        "Paquetes" to "${m?.optLong("paquetes") ?: 0} (${m?.optLong("paquetes_danados") ?: 0} dañados)",
        "Frames por segundo" to numero(m?.decimalONulo("frames_por_segundo"), 0),
        "Por paquete" to "prom ${numero(m?.decimalONulo("ms_promedio_paquete"), 3, " ms")} · máx ${numero(m?.decimalONulo("ms_max_paquete"), 3, " ms")}",
        "Tiempo real" to "prom ${numero(m?.decimalONulo("factor_tiempo_real_promedio"), 0, "×")} · mín ${numero(m?.decimalONulo("factor_tiempo_real_min"), 0, "×")} · máx ${numero(m?.decimalONulo("factor_tiempo_real_max"), 0, "×")}"
    ))
    Filas("Búfer", listOf(
        "Capacidad" to (m?.optLong("bufer_capacidad_frames")?.let { "$it frames" } ?: DESCONOCIDO),
        "Ocupado" to "${m?.optLong("bufer_ocupado_frames") ?: 0} frames · ${m?.largoONulo("bufer_audio_ms")?.let { "$it ms" } ?: DESCONOCIDO}",
        "Ocupación" to "prom ${numero(m?.decimalONulo("bufer_ocupacion_promedio_porcentaje"), 0, " %")} · máx ${numero(m?.decimalONulo("bufer_ocupacion_max_porcentaje"), 0, " %")}",
        "Subdesbordamientos" to "${m?.optLong("subdesbordamientos") ?: 0}",
        "Esperas (búfer lleno)" to "${m?.optLong("esperas_bufer_lleno") ?: 0} · normal",
        "Recuperaciones" to "${m?.optLong("recuperaciones") ?: 0}"
    ))
    Filas("Salida", listOf(
        "Frames enviados" to "${m?.optLong("frames_enviados") ?: 0}",
        "Callbacks" to "${m?.optLong("callbacks") ?: 0} de ${m?.largoONulo("frames_por_callback")?.toString() ?: DESCONOCIDO} frames",
        "Subdesb. de AAudio" to "${m?.optLong("subdesbordamientos_sistema") ?: 0}",
        "Errores" to "${m?.optLong("errores_salida") ?: 0}"
    ))
    Filas("General", listOf(
        "Inicialización" to (m?.largoONulo("ms_inicializacion")?.let { "$it ms" } ?: DESCONOCIDO),
        "Tiempo de sesión" to (foto?.largoONulo("tiempo_sesion_ms")?.let(::textoDuracion) ?: DESCONOCIDO),
        "Errores recuperables" to "${m?.optLong("errores_recuperables") ?: 0}",
        "Errores fatales" to "${m?.optLong("errores_fatales") ?: 0}"
    ))
}

@Composable
private fun Grafica(titulo: String, valores: List<Float>, maximo: Float? = null) {
    val color = MaterialTheme.colorScheme.primary
    val guia = MaterialTheme.colorScheme.outlineVariant
    Column(
        Modifier
            .padding(bottom = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(colorTarjeta())
            .padding(16.dp)
    ) {
        Row {
            Text(titulo, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(valores.lastOrNull()?.let { String.format(Locale.US, "%.0f", it) } ?: "—", style = MaterialTheme.typography.titleMedium)
        }
        Canvas(Modifier.padding(top = 8.dp).fillMaxWidth().height(56.dp)) {
            drawLine(guia, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            if (valores.size < 2) return@Canvas
            val tope = (maximo ?: valores.max()).coerceAtLeast(1f)
            val paso = size.width / (MAX_HISTORIA - 1)
            val inicio = size.width - paso * (valores.size - 1)
            val camino = Path()
            valores.forEachIndexed { i, v ->
                val x = inicio + paso * i
                val y = size.height - (v.coerceIn(0f, tope) / tope) * size.height
                if (i == 0) camino.moveTo(x, y) else camino.lineTo(x, y)
            }
            drawPath(camino, color, style = Stroke(2.dp.toPx()))
        }
    }
}

// ---------- Formatos por etapa ----------

@Composable
private fun Formatos(foto: JSONObject?) {
    val context = LocalContext.current
    val origen = foto?.optJSONObject("origen")
    val pcm = foto?.optJSONObject("pcm")
    val salida = foto?.optJSONObject("salida")
    val am = remember { context.getSystemService(AudioManager::class.java) }
    Filas("Archivo de origen", listOf(
        "Contenedor" to origen.t("contenedor"),
        "Códec" to origen.t("codec"),
        "Frecuencia" to hz(origen, "frecuencia"),
        "Profundidad" to (origen?.largoONulo("bits")?.let { "$it bits" } ?: DESCONOCIDO),
        "Canales" to "${origen.t("canales")} · ${origen.t("distribucion")}",
        "Pista" to "${origen.t("pista_seleccionada")} de ${origen?.optInt("pistas_totales") ?: DESCONOCIDO}"
    ))
    Filas("Decodificador", listOf(
        "Biblioteca" to origen.t("decodificador"),
        "Entrega" to "Muestras FLOTANTE_32 entrelazadas"
    ))
    Filas("PCM interno", listOf(
        "Frecuencia" to hz(pcm, "frecuencia"),
        "Canales" to pcm.t("canales"),
        "Precisión" to pcm.t("precision_procesamiento"),
        "Acomodo" to pcm.t("entrelazado"),
        "Bits del archivo" to (pcm?.largoONulo("bits_originales")?.let { "$it bits (no se cambian)" } ?: DESCONOCIDO)
    ))
    Filas("Pedido a la salida", listOf(
        "Backend" to salida.t("backend"),
        "Frecuencia" to hz(salida, "frecuencia_solicitada"),
        "Canales" to salida.t("canales_solicitados"),
        "Formato" to salida.t("formato_solicitado")
    ))
    Filas("Aceptado por la salida", listOf(
        "Frecuencia" to hz(salida, "frecuencia_aceptada"),
        "Canales" to salida.t("canales_aceptados"),
        "Formato" to salida.t("formato_aceptado"),
        "Modo" to salida.t("modo_compartido"),
        "Rendimiento" to salida.t("modo_rendimiento"),
        "Ráfaga" to salida.t("frames_por_rafaga", " frames"),
        "Capacidad" to salida.t("capacidad_bufer_frames", " frames"),
        "Latencia estimada" to numero(salida?.decimalONulo("latencia_estimada_ms"), 1, " ms")
    ))
    Filas("Android", listOf(
        "Mezclador (sondeo)" to hz(salida, "frecuencia_mezclador_sondeo"),
        "Frecuencia nativa" to (am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.let { textoKhz(it) } ?: DESCONOCIDO),
        "Frames por búfer" to (am?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER) ?: DESCONOCIDO),
        "Al DAC" to "No verificable desde la app"
    ))
    salida?.optJSONArray("notas")?.takeIf { it.length() > 0 }?.let { n ->
        Filas("Notas", (0 until n.length()).map { "•" to n.getString(it) })
    }
}

// ---------- Eventos ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Eventos(eventos: List<JSONObject>, onLimpiar: () -> Unit) {
    var nivelVista by rememberSaveable { mutableIntStateOf(1) }
    var nivelCaptura by rememberSaveable { mutableIntStateOf(1) }
    var modulos by remember { mutableStateOf(MODULOS.toSet()) }
    val visibles = remember(eventos.size, nivelVista, modulos) {
        eventos.filter { NIVELES.indexOf(it.optString("nivel")) >= nivelVista && it.optString("modulo") in modulos }
    }
    val lista = rememberLazyListState()
    LaunchedEffect(visibles.size) { if (visibles.isNotEmpty()) lista.animateScrollToItem(visibles.size - 1) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NIVELES.forEachIndexed { i, n ->
                FilterChip(selected = nivelVista == i, onClick = { nivelVista = i }, label = { Text(if (i == 0) "Todo" else "${NOMBRE_NIVEL[n]}+") })
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MODULOS.forEach { mod ->
                FilterChip(
                    selected = mod in modulos,
                    onClick = { modulos = if (mod in modulos) modulos - mod else modulos + mod },
                    label = { Text(NOMBRE_MODULO[mod] ?: mod) }
                )
            }
        }
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BotonCopiar("Copiar", visibles.joinToString("\n") { lineaEvento(it) })
            TextButton(onClick = onLimpiar) { Text("Limpiar vista") }
            Spacer(Modifier.weight(1f))
            var menu by remember { mutableStateOf(false) }
            Box {
                TextButton(onClick = { menu = true }) { Text("Captura: ${NOMBRE_NIVEL[NIVELES[nivelCaptura]]}") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    NIVELES.forEachIndexed { i, n ->
                        DropdownMenuItem(text = { Text("Guardar desde ${NOMBRE_NIVEL[n]}") }, onClick = {
                            nivelCaptura = i; MotorNepantla.nivelMinimo(i); menu = false
                        })
                    }
                }
            }
        }
        if (visibles.isEmpty()) {
            Text("Sin eventos", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
        }
        LazyColumn(state = lista, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            items(visibles, key = { it.optLong("id") }) { e -> FilaEvento(e) }
        }
    }
}

private fun lineaEvento(e: JSONObject) =
    "${e.optLong("t_ms")} ms [${e.optString("nivel")}] ${e.optString("modulo")} ${e.optString("codigo")}: ${e.optString("descripcion")}"

@Composable
private fun FilaEvento(e: JSONObject) {
    val nivel = e.optString("nivel")
    val color = when (nivel) {
        "ERROR" -> MaterialTheme.colorScheme.error
        "ADVERTENCIA" -> MaterialTheme.colorScheme.tertiary
        "INFO" -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    SelectionContainer {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(colorTarjeta())
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(NOMBRE_NIVEL[nivel] ?: nivel, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.Bold)
                Text("  ·  ${NOMBRE_MODULO[e.optString("modulo")] ?: e.optString("modulo")}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Text("${e.optLong("t_ms")} ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, fontFamily = FontFamily.Monospace)
            }
            Text(e.optString("descripcion"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
            Text(e.optString("codigo"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, fontFamily = FontFamily.Monospace)
        }
    }
}

// ---------- Informe ----------

@Composable
private fun VistaPreviaInforme(cancion: Cancion?, onCerrar: () -> Unit) {
    val context = LocalContext.current
    var incluirNombre by rememberSaveable { mutableStateOf(false) }
    val informe = remember(incluirNombre) { InformeDiagnostico.crear(context, cancion, incluirNombre) }
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { Text("Informe de diagnóstico") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Incluir nombre de la canción", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = incluirNombre, onCheckedChange = { incluirNombre = it })
                }
                Text(
                    "Se comparte un .nadreport (JSON) y un .txt. Nunca incluye rutas de archivos.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Box(
                    Modifier
                        .heightIn(max = 380.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(colorTarjeta())
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    SelectionContainer {
                        Text(informe?.texto ?: "El motor no tiene una sesión para informar", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = informe != null, onClick = {
                informe?.let { runCatching { InformeDiagnostico.compartir(context, it) }.onFailure { e ->
                    Toast.makeText(context, "No se pudo compartir: ${e.message}", Toast.LENGTH_LONG).show()
                } }
            }) { Text("Compartir") }
        },
        dismissButton = {
            Row {
                informe?.let { BotonCopiar("Copiar JSON", it.json.toString(2)) }
                TextButton(onClick = onCerrar) { Text("Cerrar") }
            }
        }
    )
}
