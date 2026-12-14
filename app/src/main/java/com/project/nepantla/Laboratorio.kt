package com.project.nepantla

import kotlinx.coroutines.CancellationException
import android.content.ClipData
import android.os.Build
import androidx.compose.ui.graphics.luminance
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.text.SimpleDateFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

// ---------- Laboratorio del motor: consola de diagnóstico ----------
//
// Prueba el motor Nepantla con la canción actual (el reproductor se pausa, no se
// modifica) y muestra en vivo qué pasa en cada etapa del pipeline.
// Lo que el motor no sabe se muestra como "Desconocido", nunca como 0.

private val PESTANAS = listOf("Resumen", "Pipeline", "Rendimiento", "Formatos", "Salida directa", "Eventos", "Historial")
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
private val ESTADOS_FINALES = setOf("COMPLETADO", "DETENIDO", "ERROR_FATAL")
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

// Pantalla completa (no una hoja): así el desplazamiento no pelea con el gesto
// de cerrar, y caben todas las herramientas.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantallaLaboratorio(acciones: AccionesReproductor?, canciones: List<Cancion>, onCerrar: () -> Unit) {
    val context = LocalContext.current
    val estadoReproductor = LocalEstadoReproductor.current
    val alcance = rememberCoroutineScope()
    val cancionReproductor = remember(estadoReproductor?.idActual, canciones) { canciones.firstOrNull { it.id == estadoReproductor?.idActual } }
    // Laboratorio › Abrir archivo: cualquier archivo, sin pasar por la biblioteca (bloque 5b)
    var archivoAbierto by remember { mutableStateOf<Cancion?>(null) }
    val cancion = archivoAbierto ?: cancionReproductor

    var backend by rememberSaveable { mutableStateOf(MotorNepantla.Backend.AAUDIO) }
    var exclusivo by rememberSaveable { mutableStateOf(false) }
    var tipoRem by rememberSaveable { mutableStateOf(MotorNepantla.TipoRemuestreo.NINGUNO) }
    var calidadRem by rememberSaveable { mutableStateOf(MotorNepantla.CalidadSoxr.MUY_ALTA) }
    var faseRem by rememberSaveable { mutableStateOf(MotorNepantla.FaseSoxr.LINEAL) }
    var empinadoRem by rememberSaveable { mutableStateOf(false) }
    var longitudRem by rememberSaveable { mutableIntStateOf(256) }
    val configRem = MotorNepantla.ConfigRemuestreo(tipoRem, calidadRem, faseRem, empinadoRem, longitudRem)
    var pestana by rememberSaveable { mutableIntStateOf(0) }
    var foto by remember { mutableStateOf<JSONObject?>(null) }
    var errorInicio by remember { mutableStateOf<String?>(null) }
    var informeAbierto by remember { mutableStateOf<InformeDiagnostico.Informe?>(null) }
    var versionHistorial by remember { mutableIntStateOf(0) }
    // Canción con la que se lanzó la prueba (para el historial)
    var cancionSesion by remember { mutableStateOf<Cancion?>(null) }
    // Sesión que lanzó el Laboratorio (al salir solo se detiene esa, no la del reproductor)
    var sesionLab by remember { mutableLongStateOf(-1L) }
    val eventos = remember { mutableStateListOf<JSONObject>() }
    // Frecuencia de la canción actual (la familia 44.1/48 del detector de salida)
    val frecuenciaCancion by produceState<Int?>(null, cancion?.id) {
        value = cancion?.let { runCatching { infoDeAudio(context, it.id)?.tasaHz }.getOrNull() }
    }
    var ultimoEvento by remember { mutableLongStateOf(0L) }
    val historiaBufer = remember { mutableStateListOf<Float>() }
    val historiaRtf = remember { mutableStateListOf<Float>() }
    val historiaFaltantes = remember { mutableStateListOf<Float>() }
    // Canción de la sesión que muestra la foto (bloque 7, punto 6): la del Laboratorio si la
    // lanzó él; si no, la que suena en el reproductor (por el token que le dio a Core)
    fun cancionDe(f: JSONObject?): Cancion? {
        val sesion = f?.optLong("sesion", -1) ?: -1
        if (sesion >= 0 && sesion == sesionLab) return cancionSesion
        val token = f?.optLong("pista_actual", 0) ?: 0
        val id = token.takeIf { it > 0 }?.let { DiagnosticoReproduccion.resolverToken?.invoke(it) }?.toLongOrNull()
        return canciones.firstOrNull { it.id == id } ?: cancionReproductor ?: cancionSesion
    }
    // Lanza una prueba con la canción del reproductor o con un archivo abierto a mano
    fun probar(c: Cancion) {
        acciones?.pausar() // Que el reproductor no suene encima
        historiaBufer.clear(); historiaRtf.clear(); historiaFaltantes.clear()
        val anterior = cancionSesion
        cancionSesion = c
        alcance.launch {
            errorInicio = withContext(Dispatchers.IO) {
                // Si había una prueba a medias, su informe se guarda antes de reiniciar
                ExperimentoSalida.detener()
                MotorNepantla.detener()
                if (HistorialMotor.guardarSiFalta(context, anterior)) versionHistorial++
                // Con AAudio, el mismo plan de salida que el reproductor (cpal no lo usa)
                val plan = if (backend == MotorNepantla.Backend.AAUDIO)
                    runCatching { DetectorSalida.plan(context, AjustesAudio.frecuenciaDirecta).aJson() }.getOrDefault("")
                else ""
                MotorNepantla.reproducir(context, c, backend, exclusivo, configRem, plan,
                    ganancia = Sonoridad.peticion(c.id, c.identidadAlbum))
                    .also { if (it == null) sesionLab = MotorNepantla.ultimaSesion }
            }
        }
    }
    // Experimento de salida (propuesta o manual): un solo flujo, que la barra pausa y detiene
    var experimento by remember { mutableStateOf<JSONObject?>(null) }

    // Consulta al motor 4 veces por segundo (el motor responde con una foto atómica)
    LaunchedEffect(Unit) {
        while (true) {
            val (f, nuevos) = withContext(Dispatchers.Default) {
                MotorNepantla.estado() to MotorNepantla.eventos(ultimoEvento)
            }
            foto = f
            val exp = withContext(Dispatchers.Default) { ExperimentoSalida.estado(context) }
            experimento = exp
            // Seguridad: el tono no suena para siempre si uno se olvida
            if ((exp?.optDouble("segundos") ?: 0.0) > ExperimentoSalida.SEGUNDOS_MAXIMOS) {
                withContext(Dispatchers.IO) { ExperimentoSalida.detener() }
            }
            for (i in 0 until nuevos.length()) nuevos.optJSONObject(i)?.let { e ->
                eventos.add(e)
                ultimoEvento = maxOf(ultimoEvento, e.optLong("id"))
            }
            if (eventos.size > 1500) eventos.removeRange(0, eventos.size - 1500)
            val m = f?.optJSONObject("metricas")
            val estado = f?.optString("estado")
            if (estado in ESTADOS_ACTIVOS && m != null) {
                historiaBufer.agregar((m.optJSONObject("bufer")?.decimalONulo("ocupacion_porcentaje") ?: 0.0).toFloat())
                historiaRtf.agregar((m.optJSONObject("decodificacion")?.decimalONulo("factor_tiempo_real_ventana") ?: 0.0).toFloat())
                historiaFaltantes.agregar((m.optJSONObject("salida")?.optLong("subdesbordamientos_motor") ?: 0L).toFloat())
            }
            // Al terminar una prueba, su informe va solo al historial
            // (antes armaba el informe completo en cada vuelta solo para descubrir que ya estaba guardado)
            if (estado in ESTADOS_FINALES && f?.has("sesion") == true && !HistorialMotor.yaGuardada(f?.optLong("sesion") ?: -1L)) {
                val c = cancionDe(f)
                val nuevo = withContext(Dispatchers.IO) { HistorialMotor.guardarSiFalta(context, c) }
                if (nuevo) versionHistorial++
            }
            delay(250)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            // Detener y guardar fuera del hilo de la interfaz
            val c = cancionSesion
            val propia = sesionLab
            Thread {
                ExperimentoSalida.detener()
                MotorNepantla.detenerSi(propia)
                if (propia >= 0) HistorialMotor.guardarSiFalta(context.applicationContext, c)
            }.start()
        }
    }

    val estadoMotor = foto?.optString("estado") ?: "INACTIVO"
    val activo = estadoMotor in ESTADOS_ACTIVOS
    val pausado = estadoMotor == "EN_PAUSA"
    // La barra controla lo que esté sonando: el experimento si lo hay, si no la prueba del motor
    val experimentoActivo = experimento != null
    val hayFlujo = activo || experimentoActivo
    val enPausa = if (experimentoActivo) experimento?.optBoolean("pausado") == true else pausado

    // Colores fijos del sistema (Material You de Android), no los de la portada:
    // el tema de la portada usa superficies transparentes y aquí se leen datos
    val oscuroLab = MaterialTheme.colorScheme.onSurface.luminance() > 0.5f
    val esquemaSistema = remember(oscuroLab) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (oscuroLab) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else if (oscuroLab) darkColorScheme() else lightColorScheme()
    }

    Dialog(
        onDismissRequest = onCerrar,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
      MaterialTheme(colorScheme = esquemaSistema) {
        // Íconos de la barra según el fondo del Laboratorio (oscuros sobre fondo claro)
        BarrasDeHoja(iconosOscuros = !oscuroLab)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Row(Modifier.padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onCerrar) { Icon(painterResource(R.drawable.ic_back), "Volver") }
                    Column(Modifier.weight(1f)) {
                        Text("Laboratorio del motor", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(
                            "Consola de diagnóstico · motor ${MotorNepantla.version() ?: "no disponible"}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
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
                            Spacer(Modifier.height(14.dp))
                            AbrirArchivo(
                                abierto = archivoAbierto,
                                onElegido = { uri ->
                                    alcance.launch {
                                        val c = withContext(Dispatchers.IO) { cancionDeUri(context, uri) }
                                        archivoAbierto = c
                                        probar(c)
                                    }
                                },
                                onQuitar = { archivoAbierto = null }
                            )
                            Spacer(Modifier.height(14.dp))
                            ArchivosDePrueba()
                            Spacer(Modifier.height(14.dp))
                            PruebasEcualizador(foto)
                            Spacer(Modifier.height(14.dp))
                            ControlesRemuestreo(
                                config = configRem,
                                onTipo = { tipoRem = it }, onCalidad = { calidadRem = it }, onFase = { faseRem = it },
                                onEmpinado = { empinadoRem = it }, onLongitud = { longitudRem = it },
                                activo = activo
                            )
                        }
                        1 -> Desplazable { Pipeline(foto) }
                        2 -> Desplazable { Rendimiento(foto, historiaBufer, historiaRtf, historiaFaltantes) }
                        3 -> Desplazable {
                            Formatos(foto)
                            Spacer(Modifier.height(14.dp))
                            FormatosBiblioteca()
                        }
                        4 -> Desplazable {
                            PestanaSalidaDirecta(
                                frecuenciaArchivo = frecuenciaCancion,
                                vivo = experimento,
                                antesDeProbar = { acciones?.pausar() }, // Que el reproductor no suene encima
                                // Fuera del hilo principal y antes de abrir: cualquier sesión de Core (también
                                // la del reproductor en pausa, que puede tener ocupada la salida directa)
                                detenerLoQueSuena = { MotorNepantla.detener() }
                            )
                        }
                        5 -> Eventos(eventos, onLimpiar = { eventos.clear() })
                        else -> Historial(versionHistorial, onAbrir = { informeAbierto = it }, onCambio = { versionHistorial++ })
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
                            probar(c)
                        }
                    ) {
                        Icon(painterResource(R.drawable.ic_play), null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (activo) "Reiniciar" else "Probar")
                    }
                    FilledTonalIconButton(
                        enabled = hayFlujo,
                        onClick = {
                            if (experimentoActivo) alcance.launch(Dispatchers.IO) { ExperimentoSalida.pausar(!enPausa) }
                            else MotorNepantla.pausar(!pausado)
                        },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.size(52.dp)
                    ) {
                        Icon(painterResource(if (enPausa) R.drawable.ic_play else R.drawable.ic_pause), if (enPausa) "Reanudar" else "Pausa")
                    }
                    FilledTonalButton(
                        enabled = hayFlujo,
                        onClick = {
                            if (experimentoActivo) ExperimentoSalida.anotar("DETENER", JSONObject().put("pedido_por", "BARRA"))
                            val motorActivo = activo
                            alcance.launch(Dispatchers.IO) {
                                ExperimentoSalida.detener()
                                if (motorActivo) MotorNepantla.detener() // como antes hacía la X
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        modifier = Modifier.height(52.dp)
                    ) {
                        Icon(painterResource(R.drawable.ic_close), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Detener")
                    }
                    FilledTonalIconButton(
                        enabled = foto?.has("sesion") == true,
                        // El informe (motor por JNI + JSON) se arma fuera del hilo principal
                        onClick = { alcance.launch { informeAbierto = withContext(Dispatchers.IO) { InformeDiagnostico.crear(context, cancionDe(foto)) } } },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.size(52.dp)
                    ) {
                        Icon(painterResource(R.drawable.ic_share), "Exportar informe")
                    }
                }
            }
        }
        informeAbierto?.let { VistaPreviaInforme(it, onCerrar = { informeAbierto = null }) }
      }
    }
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
    val sal = m?.optJSONObject("salida")
    val bkSub = m?.optJSONObject("backend")?.optJSONObject("subdesbordamientos")
    val estado = foto?.optString("estado") ?: "INACTIVO"
    val duracion = foto?.largoONulo("duracion_ms")
    val filas = buildList {
        add("Motor" to if (MotorNepantla.disponible) "Disponible" else "No disponible")
        MotorNepantla.errorCarga?.let { add("Motivo de carga" to it) }
        add("Canción" to (cancion?.titulo ?: "Pon a sonar algo primero"))
        if (foto?.has("sesion") == true) {
            add("Sesión" to "#${foto.optLong("sesion")} · ${if (foto.optString("backend") == "CPAL_OBOE") "cpal / Oboe" else "AAudio nativo"}")
            add("Estado" to (NOMBRE_ESTADO[estado] ?: estado))
            foto.textoONulo("motivo")?.let { add("Motivo de cierre" to it) }
            add("Avance" to "${textoDuracion(foto.optLong("posicion_ms"))} / ${duracion?.let(::textoDuracion) ?: DESCONOCIDO}")
            add("Origen" to "${origen.t("codec")} · ${hz(origen, "frecuencia")} · ${origen?.largoONulo("bits")?.let { "$it bits" } ?: DESCONOCIDO}")
            add("Salida" to "${hz(salida, "frecuencia_aceptada")} aceptados · ${salida.t("modo_compartido")}")
            add("Dispositivo" to nombreSalida(foto))
            add("Ruta de salida" to (textoRuta(foto.optJSONObject("ruta_salida")) ?: "Sin plan (frecuencia del archivo o del mezclador)"))
            add("Búfer" to numero(m?.optJSONObject("bufer")?.decimalONulo("ocupacion_porcentaje"), 0, " %"))
            add("Subdesb. del motor" to "${sal?.optLong("subdesbordamientos_motor") ?: 0}")
            add("Subdesb. del sistema" to (bkSub?.largoONulo("valor")?.toString() ?: "No disponible en este backend"))
            // Nivel antes de convertir a 32 bits: pista que suena y total de la sesión
            val remPista = foto.optJSONObject("remuestreo")
            val nivelSesion = m?.optJSONObject("nivel")
            add("ReplayGain" to textoGanancia(foto.optJSONObject("ganancia")))
            add("Muestras saturadas" to textoMuestrasSaturadas(remPista, nivelSesion))
            add("Muestras limitadas" to textoMuestrasLimitadas(remPista, nivelSesion))
            add(etiquetaPicoSalida(remPista) to textoPicoSalida(remPista, nivelSesion))
            add("Nivel RMS" to textoRmsSalida(remPista, nivelSesion))
            add("Búsquedas" to textoBusquedas(m?.optJSONObject("busquedas")))
            add("Hilo principal" to MedidorHiloPrincipal.resumen())
        }
        errorInicio?.let { add("Error al iniciar" to it) }
    }
    Filas(null, filas)
    MotorNepantla.errorCarga?.let { BotonCopiar("Copiar el motivo", it) }
}

@Composable
private fun BotonCopiar(texto: String, contenido: String, anonimizar: Boolean = true) {
    val context = LocalContext.current
    val portapapeles = LocalClipboard.current
    val alcance = rememberCoroutineScope()
    TextButton(onClick = {
        // Lo copiado sale de la app: sin nombres Bluetooth salvo que el informe ya lo decidió
        val copia = if (anonimizar) PrivacidadDispositivos.texto(contenido) else contenido
        alcance.launch { portapapeles.setClipEntry(ClipEntry(ClipData.newPlainText("Nepantla", copia))) }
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

// Laboratorio › Abrir archivo (bloque 5b): cualquier archivo con el selector de Android,
// sin pasar por la biblioteca. Sirve para probar formatos que la biblioteca no ve.
@Composable
private fun AbrirArchivo(abierto: Cancion?, onElegido: (android.net.Uri) -> Unit, onQuitar: () -> Unit) {
    val elegir = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onElegido(uri) }
    Text("Abrir archivo", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, bottom = 4.dp))
    Text(
        abierto?.let { "${it.titulo} — ${it.artista}. «Probar» vuelve a usar este archivo hasta que lo quites." }
            ?: "Reproduce con Core cualquier archivo (APE, WavPack, DSD, Opus…), sin pasar por la biblioteca.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(enabled = MotorNepantla.disponible, onClick = { elegir.launch(arrayOf("audio/*", "application/octet-stream", "*/*")) }) {
            Text("Abrir archivo")
        }
        if (abierto != null) TextButton(onClick = onQuitar) { Text("Usar la canción del reproductor") }
    }
}

@Composable
private fun ArchivosDePrueba() {
    val context = LocalContext.current
    val alcance = rememberCoroutineScope()
    var trabajando by remember { mutableStateOf(false) }
    var resultado by remember { mutableStateOf<String?>(null) }
    Text("Archivos de prueba", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, bottom = 4.dp))
    Text(
        "Formatos: tres WAV de 44.1 kHz (16, 24 y 32 bits flotante). Frecuencias: cuatro WAV de 24 bits a 44.1, 48, 96 y 192 kHz con tonos, barrido, señal muy baja y casi a escala completa. Todos de 30 s.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(
            enabled = MotorNepantla.disponible && !trabajando,
            onClick = {
                trabajando = true
                alcance.launch {
                    resultado = withContext(Dispatchers.IO) { MotorNepantla.generarPruebas(context) }
                    trabajando = false
                }
            }
        ) { Text("16 / 24 / 32 bits") }
        FilledTonalButton(
            enabled = MotorNepantla.disponible && !trabajando,
            onClick = {
                trabajando = true
                alcance.launch {
                    resultado = withContext(Dispatchers.IO) { MotorNepantla.generarPruebasFrecuencia(context) }
                    trabajando = false
                }
            }
        ) { Text("44.1 a 192 kHz") }
    }
    if (trabajando) Text("Creando…", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
    resultado?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
    }
}

// ---------- Ecualizador v1: perfiles de prueba (0.13.0, bloque 2) ----------
// Mientras no exista la pantalla del EQ. Se guardan como el perfil de la app y aplican a todo lo
// que suene con Core (el reproductor y el Laboratorio).
private val PERFILES_PRUEBA_EQ = listOf(
    "Plano" to """{"version":1,"modo":"GRAFICO","grafico":{"ganancias_db":[0,0,0,0,0,0,0,0,0,0]}}""",
    "+6 dB graves" to """{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"SHELF_BAJO","frecuencia_hz":120,"q":0.7071,"ganancia_db":6}]}}""",
    "Corte en medios" to """{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PICO","frecuencia_hz":1500,"q":1,"ganancia_db":-9}]}}""",
    "Paso alto 200 Hz" to """{"version":1,"modo":"PARAMETRICO","parametrico":{"bandas":[{"tipo":"PASO_ALTO","frecuencia_hz":200,"q":0.7071}]}}""",
    "Sin EQ" to ""
)

private fun textoRespuestaEq(r: JSONObject?): String {
    if (r == null) return "Sin motor: el perfil se guardó para cuando Core esté disponible"
    r.optJSONObject("error")?.let { return "Error ${it.optString("codigo")}: ${it.optString("mensaje")}" }
    val e = r.optJSONObject("ecualizador") ?: return "Aplicado"
    return when {
        !e.optBoolean("activo") -> "Sin ecualizador"
        e.optBoolean("plano") -> "Plano: Core se salta el EQ (las muestras salen intactas)"
        else -> "Aplicado: ${e.optString("modo").lowercase()}, preamp ${numero(e.optDouble("preamp_db"), 1, " dB")} " +
            "(${if (e.optBoolean("preamp_automatico")) "automático" else "manual"}), pico de la respuesta ${numero(e.optDouble("pico_db"), 1, " dB")}"
    }
}

@Composable
private fun PruebasEcualizador(foto: JSONObject?) {
    var resultado by remember { mutableStateOf<String?>(null) }
    var pantalla by remember { mutableStateOf(false) }
    var deslizadores by remember { mutableStateOf(false) }
    if (deslizadores) PantallaEqPrueba(onCerrar = { deslizadores = false; pantalla = false })
    // Encendido: se renueva el aviso cada 10 s (en el motor vale 30 s; si la app muere, vuelve solo a 1 s)
    LaunchedEffect(pantalla) {
        if (pantalla) {
            while (true) {
                MotorNepantla.pantallaEcualizador(true)
                delay(10_000)
            }
        } else {
            MotorNepantla.pantallaEcualizador(false)
        }
    }
    // Al cerrar el Laboratorio el aviso se retira
    DisposableEffect(Unit) { onDispose { MotorNepantla.pantallaEcualizador(false) } }
    Text("Ecualizador (prueba)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, bottom = 4.dp))
    Text(
        "Perfiles fijos del Ecualizador v1 mientras no exista su pantalla. Se aplican a lo que suena con Nepantla Core (también el reproductor) y quedan guardados.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)
    )
    FilledTonalButton(
        enabled = MotorNepantla.disponible,
        onClick = { deslizadores = true },
        modifier = Modifier.padding(bottom = 8.dp)
    ) { Text("Abrir ecualizador de prueba (10 bandas)") }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PERFILES_PRUEBA_EQ.forEach { (nombre, perfil) ->
            FilledTonalButton(
                enabled = MotorNepantla.disponible,
                onClick = { resultado = textoRespuestaEq(AjustesAudio.cambiarEcualizador(perfil)) }
            ) { Text(nombre) }
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Pantalla del EQ abierta", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Búfer bajo (200 ms; 400 con APE y DSD) para que un cambio se oiga pronto" +
                    (foto?.takeIf { it.has("bufer_objetivo_ms") }?.let { " · ahora: ${it.optLong("bufer_objetivo_ms")} ms" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = pantalla, enabled = MotorNepantla.disponible, onCheckedChange = { pantalla = it })
    }
    resultado?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
    }
}

// Pantalla temporal del ecualizador (solo pruebas, no es el diseño final): 10 deslizadores de
// ±12 dB, preamp manual, headroom automático, encendido, y en vivo el preamp efectivo y el pico
// que calcula Core. Mientras está abierta avisa «pantalla del EQ abierta» (búfer bajo).
// También la abre la opción «Ecualizador» del reproductor hasta que exista la pantalla final.
@Composable
internal fun PantallaEqPrueba(onCerrar: () -> Unit) {
    var estado by remember { mutableStateOf(EstadoEqPrueba.desdePerfil(AjustesAudio.perfilEcualizador)) }
    var respuesta by remember { mutableStateOf<JSONObject?>(null) }
    // Al abrir: aviso renovado cada 10 s (en el motor vale 30 s); al cerrar se retira
    LaunchedEffect(Unit) {
        // El resumen del perfil guardado (volver a mandarlo no cambia lo que suena)
        respuesta = MotorNepantla.fijarEcualizador(AjustesAudio.perfilEcualizador)
        while (true) {
            MotorNepantla.pantallaEcualizador(true)
            delay(10_000)
        }
    }
    DisposableEffect(Unit) { onDispose { MotorNepantla.pantallaEcualizador(false) } }
    fun aplicar(nuevo: EstadoEqPrueba) {
        estado = nuevo
        respuesta = AjustesAudio.cambiarEcualizador(nuevo.aPerfil())
    }
    Dialog(onDismissRequest = onCerrar, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.92f), shape = RoundedCornerShape(28.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                Text("Ecualizador (prueba)", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Pantalla temporal para probar Core, no el diseño final. Mientras está abierta el búfer del motor baja a 200 ms.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
                // En vivo: lo que calculó Core con el último cambio
                val eq = respuesta?.optJSONObject("ecualizador")
                val error = respuesta?.optJSONObject("error")
                Text(
                    when {
                        respuesta == null -> "Sin motor"
                        error != null -> "Error ${error.optString("codigo")}: ${error.optString("mensaje")}"
                        eq == null || !eq.optBoolean("activo") -> "Apagado"
                        eq.optBoolean("plano") -> "Plano: Core lo salta (muestras intactas)"
                        else -> "Preamp efectivo ${textoDbEq(eq.decimalONulo("preamp_db"))} · pico calculado ${textoDbEq(eq.decimalONulo("pico_db"))}" +
                            (eq.decimalONulo("preamp_adaptativo_db")?.takeIf { it < 0.0 }?.let { " · adaptativo ${textoDbEq(it)}" } ?: "")
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Encendido", Modifier.weight(1f))
                    Switch(checked = estado.activo, onCheckedChange = { aplicar(estado.copy(activo = it)) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Headroom automático", Modifier.weight(1f))
                    Switch(checked = estado.headroomAutomatico, onCheckedChange = { aplicar(estado.copy(headroomAutomatico = it)) })
                }
                Text(
                    "Preamp manual ${textoDbEq(estado.preampDb.toDouble())}" + if (estado.headroomAutomatico) " (sin usar: automático)" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 6.dp)
                )
                Slider(
                    value = estado.preampDb,
                    onValueChange = { aplicar(estado.copy(preampDb = EstadoEqPrueba.redondearMedio(it))) },
                    valueRange = PREAMP_EQ_MIN_DB..PREAMP_EQ_MAX_DB,
                    enabled = !estado.headroomAutomatico
                )
                CENTROS_EQ_PRUEBA.forEachIndexed { i, nombre ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$nombre Hz", style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(56.dp))
                        Slider(
                            value = estado.ganancias[i],
                            onValueChange = { v ->
                                aplicar(estado.copy(ganancias = estado.ganancias.toMutableList().also { it[i] = EstadoEqPrueba.redondearMedio(v) }))
                            },
                            valueRange = -GANANCIA_EQ_PRUEBA_DB..GANANCIA_EQ_PRUEBA_DB,
                            modifier = Modifier.weight(1f)
                        )
                        Text(textoDbEq(estado.ganancias[i].toDouble()), style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(76.dp))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { aplicar(estado.copy(ganancias = List(BANDAS_EQ_PRUEBA) { 0f })) }) { Text("Todo a 0") }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = onCerrar) { Text("Cerrar") }
                }
            }
        }
    }
}

// ---------- Pipeline ----------

@Composable
private fun Pipeline(foto: JSONObject?) {
    val origen = foto?.optJSONObject("origen")
    val pcm = foto?.optJSONObject("pcm")
    val salida = foto?.optJSONObject("salida")
    val metricas = foto?.optJSONObject("metricas")
    val lec = metricas?.optJSONObject("lectura")
    val dec = metricas?.optJSONObject("decodificacion")
    val buf = metricas?.optJSONObject("bufer")
    val estado = foto?.optString("estado") ?: "INACTIVO"
    val hay = foto?.has("sesion") == true
    val etapas = listOf(
        Triple("Archivo", origen.t("contenedor"), if (origen != null) "LISTO" else "—"),
        Triple("Lector", lec?.let { "${it.optLong("bytes_leidos") / 1024} KiB leídos · ${it.optLong("errores")} errores" } ?: DESCONOCIDO, if (hay && origen != null) "LISTO" else "—"),
        Triple("Decodificador", "${origen.t("decodificador")} · ${origen.t("codec")} · ${dec?.optLong("paquetes") ?: 0} paquetes, ${dec?.optLong("paquetes_danados") ?: 0} dañados", if (estado in ESTADOS_ACTIVOS) "ACTIVO" else if (hay) "INACTIVO" else "—"),
        Triple("PCM interno", "${pcm.t("precision_procesamiento")} · ${pcm?.optLong("canales")?.takeIf { pcm.has("canales") } ?: DESCONOCIDO} canales", if (pcm != null) "LISTO" else "—"),
        foto?.optJSONObject("remuestreo").let { r ->
            Triple(
                "Remuestreo",
                when (r?.optString("estado")) {
                    "ACTIVO" -> "${r.optString("motor")} · ${textoKhz(r.optInt("entrada_hz"))} → ${textoKhz(r.optInt("salida_hz"))}"
                    "NO_NECESARIO" -> "No hace falta: el archivo ya está a la frecuencia del mezclador"
                    "SIN_DESTINO", "ERROR" -> r.optString("nota")
                    null -> DESCONOCIDO
                    else -> "No solicitado: Android convierte si hace falta"
                },
                r?.optString("estado") ?: "—"
            )
        },
        foto?.optJSONObject("ganancia").let { g ->
            // La única ganancia de Core además del margen: ReplayGain en f64
            Triple("ReplayGain", textoGanancia(g), if (gananciaActiva(g)) "ACTIVO" else "SIN_GANANCIA")
        },
        Triple("Búfer", "${numero(buf?.decimalONulo("ocupacion_porcentaje"), 0, " %")} · ${buf?.largoONulo("audio_ms")?.let { "$it ms de audio" } ?: DESCONOCIDO}", if (estado in ESTADOS_ACTIVOS) "ACTIVO" else "—"),
        Triple("Salida", "${nombreSalida(foto)} · ${salida.t("backend")} · ${hz(salida, "frecuencia_aceptada")} · ${salida.t("formato_aceptado")}", if (estado == "REPRODUCIENDO") "SONANDO" else if (salida != null) "ABIERTA" else "—"),
        Triple("Android", "Modo ${salida.t("modo_compartido")} · mezclador ${hz(salida, "frecuencia_mezclador_sondeo")}", if (salida != null) "LISTO" else "—")
    )
    Filas("Estado: ${NOMBRE_ESTADO[estado] ?: estado}", etapas.map { (n, d, e) -> "$n  ·  ${e.lowercase().replaceFirstChar { it.uppercase() }}" to d })
    if (hay) {
        val remPista = foto?.optJSONObject("remuestreo")
        val nivelSesion = metricas?.optJSONObject("nivel")
        Filas("Nivel antes de convertir a 32 bits (medido en f64)", listOf(
            "Muestras saturadas" to textoMuestrasSaturadas(remPista, nivelSesion),
            etiquetaPicoSalida(remPista) to textoPicoSalida(remPista, nivelSesion),
            "Nivel RMS" to textoRmsSalida(remPista, nivelSesion),
            "Muestras limitadas" to textoMuestrasLimitadas(remPista, nivelSesion),
            "Margen" to textoMargenAplicado(remPista)
        ))
    }
    foto?.optJSONArray("conversiones")?.takeIf { it.length() > 0 }?.let { c ->
        Filas("Conversiones aplicadas", (0 until c.length()).map { "${it + 1}" to c.getString(it) })
    }
}

// ---------- Rendimiento ----------

@Composable
private fun Rendimiento(foto: JSONObject?, bufer: List<Float>, rtf: List<Float>, faltantes: List<Float>) {
    val m = foto?.optJSONObject("metricas")
    val lec = m?.optJSONObject("lectura")
    val dec = m?.optJSONObject("decodificacion")
    val buf = m?.optJSONObject("bufer")
    val sal = m?.optJSONObject("salida")
    val bk = m?.optJSONObject("backend")
    val cie = m?.optJSONObject("cierre")
    val gen = m?.optJSONObject("general")
    fun n(o: JSONObject?, k: String) = o?.largoONulo(k)?.toString() ?: DESCONOCIDO
    Grafica("Ocupación del búfer (%)", bufer, maximo = 100f)
    Grafica("Velocidad de decodificación (× tiempo real, ventana de 1 s)", rtf)
    Grafica("Subdesbordamientos del motor (acumulados)", faltantes)
    Filas("Lectura · medido", listOf(
        "Bytes leídos" to n(lec, "bytes_leidos"),
        "Velocidad" to numero(lec?.decimalONulo("bytes_por_segundo")?.div(1024 * 1024), 1, " MiB/s"),
        "Errores" to n(lec, "errores")
    ))
    Filas("Decodificación · medido", listOf(
        "Paquetes" to "${n(dec, "paquetes")} (${n(dec, "paquetes_danados")} dañados)",
        "Frames decodificados" to n(dec, "frames_decodificados"),
        "Por paquete" to "prom ${numero(dec?.decimalONulo("ms_promedio_paquete"), 3, " ms")} · máx ${numero(dec?.decimalONulo("ms_max_paquete"), 3, " ms")}",
        "Tiempo real" to "prom ${numero(dec?.decimalONulo("factor_tiempo_real_promedio"), 0, "×")} · mín ${numero(dec?.decimalONulo("factor_tiempo_real_min"), 0, "×")} · máx ${numero(dec?.decimalONulo("factor_tiempo_real_max"), 0, "×")}"
    ))
    Filas("Búfer · medido", listOf(
        "Capacidad" to "${n(buf, "capacidad_frames")} frames",
        "Ocupado ahora" to "${n(buf, "ocupado_frames")} frames · ${buf?.largoONulo("audio_ms")?.let { "$it ms" } ?: DESCONOCIDO}",
        "Ocupación" to "prom ${numero(buf?.decimalONulo("ocupacion_promedio_porcentaje"), 0, " %")} · máx ${numero(buf?.decimalONulo("ocupacion_max_porcentaje"), 0, " %")} (${n(buf, "muestras_ocupacion")} muestras)",
        "Escritos en el búfer" to "${n(buf, "frames_escritos")} frames",
        "Esperas (búfer lleno)" to "${n(buf, "esperas_bufer_lleno")} · normal"
    ))
    m?.optJSONObject("remuestreo")?.takeIf { it.optBoolean("activo") }?.let { r ->
        Filas("Remuestreo · medido", listOf(
            "Frames entrada / salida" to "${n(r, "frames_entrada")} / ${n(r, "frames_salida")}",
            "Tiempo de CPU" to "${n(r, "ms")} ms",
            "Velocidad" to numero(r.decimalONulo("factor_tiempo_real"), 0, "× tiempo real"),
            "Desviación" to (r.largoONulo("desviacion_frames")?.let { "$it frames frente a lo ideal" } ?: DESCONOCIDO)
        ))
    }
    Filas("Callbacks de salida · medido por el motor", listOf(
        "Callbacks" to "${n(sal, "callbacks")} (${n(sal, "callbacks_en_silencio")} en silencio)",
        "Frames por callback" to "mín ${n(sal, "frames_por_callback_min")} · máx ${n(sal, "frames_por_callback_max")} · prom ${numero(sal?.decimalONulo("frames_por_callback_promedio"), 1)}",
        "Pedidos / escritos" to "${n(sal, "frames_solicitados")} / ${n(sal, "frames_escritos")}",
        "Audio / silencio" to "${n(sal, "frames_consumidos")} / ${n(sal, "frames_silencio")}",
        "Subdesb. del motor" to n(sal, "subdesbordamientos_motor"),
        "Errores" to n(sal, "errores")
    ))
    Filas("Propio del backend", listOf(
        "Subdesb. del sistema" to textoMedicion(bk?.optJSONObject("subdesbordamientos")),
        "Desbordamientos" to textoMedicion(bk?.optJSONObject("desbordamientos"))
    ))
    Filas("Cierre y coherencia", listOf(
        "Pendientes al final" to (cie?.largoONulo("frames_pendientes_al_final")?.let { "$it frames" } ?: "La sesión no ha terminado"),
        "No escritos" to "${n(cie, "frames_no_escritos")} frames",
        "Descartados" to (cie?.largoONulo("frames_descartados")?.let { "$it frames" } ?: DESCONOCIDO),
        "Decodificación" to textoCuadra(cie, "cuadra_decodificacion"),
        "Búfer" to textoCuadra(cie, "cuadra_bufer")
    ))
    Filas("General", listOf(
        "Inicialización" to (gen?.largoONulo("ms_inicializacion")?.let { "$it ms" } ?: DESCONOCIDO),
        "Tiempo de sesión" to (foto?.largoONulo("tiempo_sesion_ms")?.let(::textoDuracion) ?: DESCONOCIDO),
        "Errores recuperables" to n(gen, "errores_recuperables"),
        "Errores fatales" to n(gen, "errores_fatales")
    ))
}

private fun textoMedicion(o: JSONObject?): String = when {
    o == null -> DESCONOCIDO
    !o.isNull("valor") -> "${o.optLong("valor")} · medido"
    o.optString("tipo") == "NO_APLICA" -> "No aplica"
    else -> "No disponible"
} + (o?.optString("fuente")?.let { "\n$it" } ?: "")

private fun textoCuadra(o: JSONObject?, clave: String) = when {
    o == null || o.isNull(clave) -> "Se revisa al terminar"
    o.optBoolean(clave) -> "Cuadra"
    else -> "No cuadra"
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
    // Del caché: se pregunta a Android al abrir la pestaña y si cambia un dispositivo,
    // no en cada recomposición (antes eran 2 llamadas binder 4 veces por segundo)
    LaunchedEffect(Unit) { PropiedadesAudio.refrescar() }
    // Con qué uso quedó registrada la pista en Android (en el G8, las FAST salen GAME)
    val usoAndroid by produceState(emptyList<JSONObject>(), foto?.optLong("sesion")) {
        while (true) {
            value = withContext(Dispatchers.IO) { UsoAndroid.reproducciones(context) }
            kotlinx.coroutines.delay(2_000)
        }
    }
    val generacion by PropiedadesAudio.generacion.collectAsState()
    val mezclador by produceState<PropiedadesAudio.Mezclador?>(null, generacion) {
        value = withContext(Dispatchers.IO) { PropiedadesAudio.mezclador(context) }
    }
    Filas("Archivo de origen", listOf(
        "Contenedor" to origen.t("contenedor"),
        "Códec" to origen.t("codec"),
        "Formato de muestra" to origen.t("formato_muestra"),
        "Frecuencia" to hz(origen, "frecuencia"),
        "Profundidad" to (origen?.largoONulo("bits")?.let { "$it bits" } ?: DESCONOCIDO),
        "A Float64" to origen.t("conversion_pcm"),
        "Canales" to "${origen.t("canales")} · ${origen.t("distribucion")}",
        "Pista" to "${origen.t("pista_seleccionada")} de ${origen?.optInt("pistas_totales") ?: DESCONOCIDO}"
    ))
    Filas("Decodificador", listOf(
        "Biblioteca" to origen.t("decodificador"),
        "Entrega" to "Muestras FLOTANTE_64 entrelazadas"
    ))
    Filas("PCM interno", listOf(
        "Frecuencia" to hz(pcm, "frecuencia"),
        "Canales" to pcm.t("canales"),
        "Precisión" to pcm.t("precision_procesamiento"),
        "Acomodo" to pcm.t("entrelazado"),
        "Bits del archivo" to (pcm?.largoONulo("bits_originales")?.let { "$it bits (no se cambian)" } ?: DESCONOCIDO)
    ))
    foto?.optJSONObject("remuestreo")?.let { r ->
        Filas("Remuestreo del motor", listOf(
            "Estado" to when (r.optString("estado")) {
                "ACTIVO" -> "Activo"
                "NO_NECESARIO" -> "No hace falta"
                "NO_SOLICITADO" -> "No solicitado"
                "SIN_DESTINO" -> "Sin destino conocido"
                "ERROR" -> "Error"
                else -> DESCONOCIDO
            },
            "Elegido" to r.optString("descripcion"),
            "Motor" to (r.textoONulo("motor") ?: "—"),
            "Frecuencias" to "${textoKhz(r.optInt("entrada_hz"))} → ${textoKhz(r.optInt("salida_hz"))}",
            "Retardo del filtro" to (r.decimalONulo("retardo_frames")?.let { numero(it, 1, " frames") } ?: DESCONOCIDO),
            "Vaciado final" to (r.textoONulo("vaciado")?.let { v -> "$v${r.largoONulo("frames_vaciado")?.let { " · $it frames" } ?: ""}" } ?: "—")
        ) + (r.textoONulo("nota")?.let { listOf("Nota" to it) } ?: emptyList()))
    }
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
        "Uso / contenido pedidos" to "${salida.t("uso")} / ${salida.t("contenido")}",
        "Uso según Android" to textoUsoAndroid(usoAndroid, salida?.let { if (it.isNull("dispositivo_id")) null else it.optInt("dispositivo_id") }),
        "Ráfaga" to salida.t("frames_por_rafaga", " frames"),
        "Capacidad" to salida.t("capacidad_bufer_frames", " frames"),
        "Latencia estimada" to numero(salida?.decimalONulo("latencia_estimada_ms"), 1, " ms"),
        "Dispositivo" to "${nombreSalida(foto)} (id ${salida.t("dispositivo_id")})",
        "MMAP" to (salida?.let { if (it.isNull("mmap_en_uso")) "No consultable (API pública)" else if (it.optBoolean("mmap_en_uso")) "Sí" else "No" } ?: DESCONOCIDO)
    ))
    Filas("Android", listOf(
        "Mezclador (sondeo)" to hz(salida, "frecuencia_mezclador_sondeo"),
        "Frecuencia nativa" to (mezclador?.hz?.let { textoKhz(it) } ?: DESCONOCIDO),
        "Frames por búfer" to (mezclador?.framesPorBufer?.toString() ?: DESCONOCIDO),
        "Al DAC" to "No verificado: Android no da evidencia de lo que recibe el DAC"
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

// ---------- Historial ----------

@Composable
private fun Historial(version: Int, onAbrir: (InformeDiagnostico.Informe) -> Unit, onCambio: () -> Unit) {
    val context = LocalContext.current
    val archivos = remember(version) { HistorialMotor.listar(context) }
    var confirmarBorrado by remember { mutableStateOf(false) }
    val formato = remember { SimpleDateFormat("d MMM yyyy · HH:mm", Locale.forLanguageTag("es-MX")) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${archivos.size} informes · se guardan solos al terminar cada prueba",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(enabled = archivos.isNotEmpty(), onClick = { confirmarBorrado = true }) { Text("Borrar historial") }
        }
        if (archivos.isEmpty()) {
            Text("Aún no hay pruebas guardadas", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            items(archivos.size, key = { archivos[it].name }) { i ->
                val archivo = archivos[i]
                // Cada informe se lee y se interpreta fuera del hilo principal
                val informe by produceState<InformeDiagnostico.Informe?>(null, archivo) {
                    value = withContext(Dispatchers.IO) { HistorialMotor.leer(archivo) }
                }
                val j = informe?.json
                val motor = j?.optJSONObject("motor")
                val origen = motor?.optJSONObject("origen")
                val cancion = j?.optJSONObject("cancion")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(formaEnGrupo(i, archivos.size))
                        .background(colorTarjeta())
                        .clickable(enabled = informe != null) { informe?.let(onAbrir) }
                        .padding(start = 18.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(cancion?.optString("titulo") ?: "Canción sin nombre", style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                        Text(
                            "${if (motor?.optString("backend_salida") == "CPAL_OBOE") "cpal / Oboe" else "AAudio nativo"} · " +
                                "${hz(origen, "frecuencia")} · ${NOMBRE_ESTADO[motor?.optString("estado_final")] ?: DESCONOCIDO}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            j?.optString("creado")?.let { runCatching { formato.format(SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).parse(it)!!) }.getOrNull() } ?: archivo.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    IconButton(onClick = { HistorialMotor.borrar(archivo); onCambio() }) {
                        Icon(painterResource(R.drawable.ic_delete), "Borrar este informe")
                    }
                }
            }
        }
    }
    if (confirmarBorrado) {
        AlertDialog(
            onDismissRequest = { confirmarBorrado = false },
            title = { Text("¿Borrar todo el historial?") },
            text = { Text("Se borrarán ${archivos.size} informes. No se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = { HistorialMotor.borrarTodo(context); confirmarBorrado = false; onCambio() }) { Text("Borrar") }
            },
            dismissButton = { TextButton(onClick = { confirmarBorrado = false }) { Text("Cancelar") } }
        )
    }
}

// ---------- Vista previa y compartir ----------

@Composable
private fun VistaPreviaInforme(original: InformeDiagnostico.Informe, onCerrar: () -> Unit) {
    val context = LocalContext.current
    // Bloque 6: el nombre de la canción va por defecto; solo se anonimizan los Bluetooth
    var incluirNombre by rememberSaveable { mutableStateOf(true) }
    var incluirDispositivos by rememberSaveable { mutableStateOf(false) }
    val alcance = rememberCoroutineScope()
    val informe = remember(original, incluirNombre, incluirDispositivos) {
        InformeDiagnostico.paraCompartir(original, incluirNombre, incluirDispositivos)
    }
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { Text("Informe de diagnóstico") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Incluir nombre de la canción", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = incluirNombre, onCheckedChange = { incluirNombre = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Incluir nombres de dispositivos al exportar", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = incluirDispositivos, onCheckedChange = { incluirDispositivos = it })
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
                        Text(informe.texto, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                // La preparación de las copias va fuera del hilo principal
                alcance.launch {
                    try {
                        InformeDiagnostico.compartir(context, original, incluirNombre, incluirDispositivos)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Toast.makeText(context, "No se pudo compartir: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }) { Text("Compartir") }
        },
        dismissButton = {
            Row {
                BotonCopiar("Copiar JSON", informe.json.toString(2), anonimizar = false)
                TextButton(onClick = onCerrar) { Text("Cerrar") }
            }
        }
    )
}

// Nombre del dispositivo que suena: el del detector (se actualiza al cambiar de salida)
// o el que Core recibió en el plan al abrir
private fun nombreSalida(foto: JSONObject?): String =
    DetectorSalida.nombreEnCache() ?: foto?.optJSONObject("ruta_salida")?.textoONulo("dispositivo") ?: DESCONOCIDO

// ---------- Formatos de la biblioteca (bloque 5a) ----------
//
// Cuenta los archivos de la biblioteca por extensión y marca los que Core todavía no lee.
@Composable
private fun FormatosBiblioteca() {
    val context = LocalContext.current
    val filas by produceState<List<FilaFormato>?>(null) {
        value = withContext(Dispatchers.IO) {
            val nombres = mutableListOf<String>()
            runCatching {
                context.contentResolver.query(
                    android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    arrayOf(android.provider.MediaStore.Audio.Media.DISPLAY_NAME), null, null, null
                )?.use { c -> while (c.moveToNext()) c.getString(0)?.let { nombres += it } }
            }
            resumenFormatos(nombres, MotorNepantla.formatosSoportados.keys)
        }
    }
    val lista = filas
    Filas("Formatos de la biblioteca", when {
        lista == null -> listOf("" to "Contando…")
        lista.isEmpty() -> listOf("" to "Sin archivos de audio en la biblioteca")
        else -> lista.map { f ->
            f.extension.uppercase() to "${f.cantidad} ${if (f.cantidad == 1) "archivo" else "archivos"} · " +
                if (f.soportado) (MotorNepantla.formatosSoportados[f.extension] ?: "Core lo lee") else "Core todavía no lo lee"
        }
    })
}
