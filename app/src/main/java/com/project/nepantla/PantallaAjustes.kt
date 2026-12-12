package com.project.nepantla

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

@Composable
fun PantallaAjustes(acciones: AccionesReproductor? = null, canciones: List<Cancion> = emptyList()) {
    // Con scroll: el mini reproductor y la barra de pestañas ya no tapan las últimas opciones
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(top = 24.dp, bottom = EspacioFinal)
    ) {
        Text(
            "Ajustes",
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
        )
        val sinFondo = ListItemDefaults.colors(containerColor = Color.Transparent)
        ListItem(
            headlineContent = { Text("Modo de audio avanzado") },
            supportingContent = { Text("El reproductor muestra la ruta de salida (BitPerfect) en vez del formato") },
            trailingContent = {
                Switch(
                    checked = AjustesAudio.modoAvanzado,
                    onCheckedChange = { AjustesAudio.cambiarModoAvanzado(it) }
                )
            },
            colors = sinFondo
        )
        ListItem(
            headlineContent = { Text("Salida directa (prueba)") },
            supportingContent = {
                Text(
                    when {
                        AjustesAudio.motorEfectivo == MotorReproduccion.NEPANTLA -> "Con Nepantla Core el reproductor muestra la ruta real (Directa o Mezclador)"
                        AjustesAudio.salidaDirecta -> "BitPerfect: directo al DAC, sin remuestreo"
                        else -> "BitPerfect × Mixed: pasa por el mezclador de Android"
                    }
                )
            },
            trailingContent = {
                Switch(
                    checked = AjustesAudio.salidaDirecta,
                    enabled = AjustesAudio.modoAvanzado && AjustesAudio.motorEfectivo != MotorReproduccion.NEPANTLA,
                    onCheckedChange = { AjustesAudio.cambiarSalidaDirecta(it) }
                )
            },
            colors = sinFondo
        )
        // ----- Motor de reproducción -----
        ListItem(
            headlineContent = { Text("Motor de reproducción") },
            supportingContent = {
                Text(
                    when {
                        AjustesAudio.motorNoDisponible -> "Nepantla Core no se pudo cargar: no se puede reproducir música en este dispositivo (el motor solo existe para arm64)" +
                            (MotorNepantla.errorCarga?.let { ". $it" } ?: "")
                        !MotorNepantla.disponible -> "Nepantla Core no está incluido en esta compilación; suena ExoPlayer"
                        AjustesAudio.motorNepantla -> "Nepantla Core: Symphonia + AAudio. Sin velocidad ni tono por ahora"
                        else -> "ExoPlayer (Media3): con velocidad y tono"
                    }
                )
            },
            colors = sinFondo
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
            MotorReproduccion.entries.forEachIndexed { i, m ->
                SegmentedButton(
                    selected = AjustesAudio.motor == m,
                    onClick = { AjustesAudio.cambiarMotor(m) },
                    enabled = m != MotorReproduccion.NEPANTLA || MotorNepantla.disponible,
                    shape = SegmentedButtonDefaults.itemShape(i, MotorReproduccion.entries.size)
                ) { Text(m.nombre) }
            }
        }
        if (AjustesAudio.motorNepantla && MotorNepantla.disponible) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
                val r = AjustesAudio.remuestreo
                ControlesRemuestreo(
                    config = r,
                    onTipo = { AjustesAudio.cambiarRemuestreo(r.copy(tipo = it)) },
                    onCalidad = { AjustesAudio.cambiarRemuestreo(r.copy(calidad = it)) },
                    onFase = { AjustesAudio.cambiarRemuestreo(r.copy(fase = it)) },
                    onEmpinado = { AjustesAudio.cambiarRemuestreo(r.copy(empinado = it)) },
                    onLongitud = {},
                    activo = true,
                    // Con el plan de salida siempre SoXR, calidad alta o muy alta
                    tipos = listOf(MotorNepantla.TipoRemuestreo.SOXR),
                    calidades = listOf(MotorNepantla.CalidadSoxr.ALTA, MotorNepantla.CalidadSoxr.MUY_ALTA),
                    titulo = "Remuestreo (SoXR)",
                    destino = "Convierte a la frecuencia exacta de la salida: la directa (352.8 o 384 kHz) o la del mezclador"
                )
                if (r != REMUESTREO_PREDETERMINADO) {
                    TextButton(onClick = { AjustesAudio.cambiarRemuestreo(REMUESTREO_PREDETERMINADO) }) { Text("Volver a SoXr Muy alta, fase lineal") }
                }
                // ----- Perfil de salida: calidad o eficiente -----
                Text("Perfil de salida", style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 8.dp))
                val opcionesPerfil = ReglaSalida.PerfilSalida.entries
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    opcionesPerfil.forEachIndexed { i, p ->
                        SegmentedButton(
                            selected = AjustesAudio.perfilSalida == p,
                            onClick = { AjustesAudio.cambiarPerfilSalida(p) },
                            shape = SegmentedButtonDefaults.itemShape(i, opcionesPerfil.size)
                        ) { Text(p.nombre) }
                    }
                }
                Text(AjustesAudio.perfilSalida.descripcion + ".", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
                // ----- Frecuencia en salida directa -----
                Text("Frecuencia en salida directa", style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 8.dp))
                val opcionesDirecta = ReglaSalida.FrecuenciaDirecta.entries
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    opcionesDirecta.forEachIndexed { i, f ->
                        SegmentedButton(
                            selected = AjustesAudio.frecuenciaDirecta == f,
                            onClick = { AjustesAudio.cambiarFrecuenciaDirecta(f) },
                            shape = SegmentedButtonDefaults.itemShape(i, opcionesDirecta.size)
                        ) { Text(f.nombre) }
                    }
                }
                Text(
                    AjustesAudio.frecuenciaDirecta.descripcion +
                        ". Solo con audífonos con cable, línea o USB con salida directa; en el resto, el mezclador.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp, top = 6.dp)
                )
                // ----- Calidad de SoXR en la ruta directa (bloque 7) -----
                Text("Calidad de SoXr en la salida directa", style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 8.dp))
                val opcionesCalidad = ReglaSalida.CalidadDirecta.entries
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    opcionesCalidad.forEachIndexed { i, c ->
                        SegmentedButton(
                            selected = AjustesAudio.calidadDirecta == c,
                            onClick = { AjustesAudio.cambiarCalidadDirecta(c) },
                            shape = SegmentedButtonDefaults.itemShape(i, opcionesCalidad.size)
                        ) { Text(c.nombre) }
                    }
                }
                Text(
                    AjustesAudio.calidadDirecta.descripcion + ". En el mezclador se usa la calidad de arriba.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp, top = 6.dp)
                )
                RutaSalidaActual.texto?.let {
                    Text("Ahora: $it", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
                }
                // ----- Margen antes de remuestrear y limitador (corrección 3) -----
                Text("Margen antes de remuestrear", style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 4.dp))
                Text(textoMargen(AjustesAudio.margenRemuestreo), style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 6.dp))
                Slider(
                    value = AjustesAudio.margenRemuestreo.toFloat(),
                    onValueChange = { AjustesAudio.cambiarMargenRemuestreo(it.toDouble()) },
                    valueRange = MARGEN_MINIMO_DB.toFloat()..0f,
                    steps = 17 // pasos de 0.5 dB
                )
                Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Limitador suave de picos", style = MaterialTheme.typography.bodyLarge)
                        Text("Después del remuestreo, baja con suavidad lo que pasaría de −0.3 dBFS en lugar de recortarlo",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = AjustesAudio.limitadorSuave, onCheckedChange = { AjustesAudio.cambiarLimitadorSuave(it) })
                }
                Text(
                    "Solo cuando Core remuestrea: baja la señal antes de SoXR para que los picos entre muestras no saturen. " +
                        "Si ReplayGain ya la baja, se aplica solo lo que falte. Sin remuestreo la salida no se toca.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp, top = 6.dp)
                )
                if (AjustesAudio.margenRemuestreo != MARGEN_PREDETERMINADO_DB || !AjustesAudio.limitadorSuave) {
                    TextButton(onClick = {
                        AjustesAudio.cambiarMargenRemuestreo(MARGEN_PREDETERMINADO_DB)
                        AjustesAudio.cambiarLimitadorSuave(true)
                    }) { Text("Volver a −3 dB con limitador") }
                }
                // ----- ReplayGain (bloque 4) -----
                Text("ReplayGain", style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 8.dp))
                val modosRg = ModoRg.entries
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    modosRg.forEachIndexed { i, m ->
                        SegmentedButton(
                            selected = AjustesAudio.modoRg == m,
                            onClick = { AjustesAudio.cambiarModoRg(m) },
                            shape = SegmentedButtonDefaults.itemShape(i, modosRg.size)
                        ) { Text(m.nombre) }
                    }
                }
                Text(
                    when (AjustesAudio.modoRg) {
                        ModoRg.ALBUM -> "Ganancia del álbum (si falta, la de la pista): respeta las diferencias entre canciones"
                        ModoRg.PISTA -> "Ganancia de cada pista: todas suenan parejo"
                        ModoRg.APAGADO -> "Sin ReplayGain: Core no aplica ninguna ganancia"
                    } + ". Sin etiquetas, Core mide la sonoridad (EBU R128) en segundo plano y la usa desde la siguiente reproducción; nunca se escribe en tus archivos.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp, top = 6.dp)
                )
                if (AjustesAudio.modoRg != ModoRg.APAGADO) {
                    val preamp = AjustesAudio.preampRg
                    Text(
                        "Preamp: " + String.format(java.util.Locale.US, "%+.1f dB", preamp).replace('-', '−'),
                        style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 6.dp, top = 10.dp)
                    )
                    Slider(
                        value = preamp.toFloat(),
                        onValueChange = { AjustesAudio.cambiarPreampRg(it.toDouble()) },
                        valueRange = PREAMP_RG_MIN.toFloat()..PREAMP_RG_MAX.toFloat(),
                        steps = 23 // pasos de 0.5 dB
                    )
                    Text("Nivel de referencia", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        REFERENCIAS_RG.forEach { r ->
                            FilterChip(
                                selected = AjustesAudio.referenciaRg == r,
                                onClick = { AjustesAudio.cambiarReferenciaRg(r) },
                                label = { Text(String.format(java.util.Locale.US, "%.0f LUFS", r).replace('-', '−')) }
                            )
                        }
                    }
                    Text(
                        "−18 LUFS es el de ReplayGain 2.0 (el de las etiquetas). Con la protección de pico, la ganancia nunca hace pasar de 0 dBFS. El volumen del sistema no cambia.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp, top = 4.dp)
                    )
                }
            }
        }
        CarpetasDeMusica(sinFondo)
        var historialDiagnostico by remember { mutableStateOf(false) }
        ListItem(
            headlineContent = { Text("Diagnóstico de reproducción") },
            supportingContent = { Text("Informes grabados. Para grabar uno, toca la etiqueta de formato en el reproductor") },
            colors = sinFondo,
            modifier = Modifier.clickable { historialDiagnostico = true }
        )
        if (historialDiagnostico) HistorialDiagnostico(onCerrar = { historialDiagnostico = false })
        // Motor y estilo de color (para comparar Clásico contra los estilos HCT)
        var eligiendoEstilo by remember { mutableStateOf(false) }
        ListItem(
            headlineContent = { Text("Estilo de color") },
            supportingContent = { Text(PreferenciasVisuales.estilo.titulo) },
            colors = sinFondo,
            modifier = Modifier.clickable { eligiendoEstilo = true }
        )
        if (eligiendoEstilo) {
            AlertDialog(
                onDismissRequest = { eligiendoEstilo = false },
                title = { BarrasDeHoja(ajustarBordes = false); Text("Estilo de color") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        EstiloColor.entries.forEach { e ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { PreferenciasVisuales.cambiarEstilo(e) }
                                    .padding(vertical = 10.dp)
                            ) {
                                RadioButton(selected = PreferenciasVisuales.estilo == e, onClick = { PreferenciasVisuales.cambiarEstilo(e) })
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(e.titulo, style = MaterialTheme.typography.titleSmall)
                                    Text(e.descripcion, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { eligiendoEstilo = false }) { Text("Listo") } }
            )
        }
        ListItem(
            headlineContent = { Text("Portada ligera en el reproductor") },
            supportingContent = { Text("Una sola imagen con degradados, sin fondo desenfocado. Para teléfonos con GPU modesta") },
            trailingContent = {
                Switch(checked = AjustesAudio.portadaLigera, onCheckedChange = { AjustesAudio.cambiarPortadaLigera(it) })
            },
            colors = sinFondo
        )
        ListItem(
            headlineContent = { Text("Tema") },
            supportingContent = { Text("Material You Expressive") },
            colors = sinFondo
        )
        val context = LocalContext.current
        var error by remember { mutableStateOf(RegistroErrores.leer(context)) }
        var viendoError by remember { mutableStateOf(false) }
        ListItem(
            headlineContent = { Text("Último error") },
            supportingContent = {
                Text(
                    error?.lineSequence()?.drop(4)?.firstOrNull { it.isNotBlank() } ?: "Sin errores registrados",
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            },
            colors = sinFondo,
            modifier = Modifier.clickable(enabled = error != null) { viendoError = true }
        )
        if (viendoError && error != null) {
            val portapapeles = LocalClipboard.current
            val alcance = rememberCoroutineScope()
            AlertDialog(
                onDismissRequest = { viendoError = false },
                title = { BarrasDeHoja(ajustarBordes = false); Text("Último error") },
                text = {
                    Text(
                        error ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 18,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        val texto = error ?: ""
                        alcance.launch { portapapeles.setClipEntry(ClipEntry(ClipData.newPlainText("Error de Nepantla", texto))) }
                        Toast.makeText(context, "Error copiado", Toast.LENGTH_SHORT).show()
                    }) { Text("Copiar") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        RegistroErrores.borrar(context)
                        error = null
                        viendoError = false
                    }) { Text("Borrar") }
                }
            )
        }
        // Laboratorio: herramienta interna, oculta tras «Opciones de desarrollador»
        // (como en Android: tocar 7 veces la versión de la app)
        if (AjustesAudio.opcionesDesarrollador) {
            var enLaboratorio by remember { mutableStateOf(false) }
            Text(
                "Opciones de desarrollador",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
            )
            ListItem(
                headlineContent = { Text("Laboratorio del motor") },
                supportingContent = { Text("Consola de diagnóstico del motor Nepantla, informes e historial de pruebas") },
                colors = sinFondo,
                modifier = Modifier.clickable { enLaboratorio = true }
            )
            ListItem(
                headlineContent = { Text("Ocultar opciones de desarrollador") },
                colors = sinFondo,
                modifier = Modifier.clickable { AjustesAudio.cambiarOpcionesDesarrollador(false) }
            )
            if (enLaboratorio) PantallaLaboratorio(acciones, canciones) { enLaboratorio = false }
        }
        var toquesVersion by remember { mutableIntStateOf(0) }
        var avisoToques by remember { mutableStateOf<Toast?>(null) }
        ListItem(
            headlineContent = { Text("Versión de la app") },
            supportingContent = { Text(BuildConfig.VERSION_NAME) },
            colors = sinFondo,
            modifier = Modifier.clickable {
                if (AjustesAudio.opcionesDesarrollador) {
                    avisoToques?.cancel()
                    avisoToques = Toast.makeText(context, "Las opciones de desarrollador ya están activas", Toast.LENGTH_SHORT).also { it.show() }
                    return@clickable
                }
                toquesVersion++
                val faltan = 7 - toquesVersion
                avisoToques?.cancel()
                avisoToques = if (faltan <= 0) {
                    toquesVersion = 0
                    AjustesAudio.cambiarOpcionesDesarrollador(true)
                    Toast.makeText(context, "Opciones de desarrollador activadas", Toast.LENGTH_SHORT)
                } else if (faltan <= 3) {
                    Toast.makeText(context, "Estás a $faltan ${if (faltan == 1) "paso" else "pasos"} de activar las opciones de desarrollador", Toast.LENGTH_SHORT)
                } else null
                avisoToques?.show()
            }
        )
        ListItem(
            headlineContent = { Text("Versión del motor") },
            // Llamada al motor (JNI): una sola vez, no en cada recomposición
            supportingContent = { Text(remember { MotorNepantla.version() } ?: "No incluido en esta compilación") },
            colors = sinFondo
        )
        ListItem(
            headlineContent = { Text("Versión de la interfaz") },
            supportingContent = { Text(BuildConfig.VERSION_INTERFAZ) },
            colors = sinFondo
        )
    }
}


// ---------- Carpetas de música (0.12.0, bloque 5b) ----------
// MediaStore no indexa APE, WavPack ni DSD: la app también recorre estas carpetas
@Composable
private fun CarpetasDeMusica(colores: ListItemColors) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var carpetas by remember { mutableStateOf(CarpetasMusica.lista(context)) }
    var abierto by remember { mutableStateOf(false) }
    val elegir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { arbol ->
        if (arbol != null) {
            CarpetasMusica.agregar(context, arbol)
            carpetas = CarpetasMusica.lista(context)
            BibliotecaCompartida.de(context).actualizar()
            Toast.makeText(context, "Buscando música en ${CarpetasMusica.nombre(arbol)}…", Toast.LENGTH_SHORT).show()
        }
    }
    ListItem(
        headlineContent = { Text("Carpetas de música") },
        supportingContent = {
            Text(if (carpetas.isEmpty()) "Para ver APE, WavPack y DSD, que Android no indexa"
                 else "${carpetas.size} ${if (carpetas.size == 1) "carpeta" else "carpetas"} · ${EscaneoPropio.ultimoResumen}")
        },
        colors = colores,
        modifier = Modifier.clickable { abierto = !abierto }
    )
    AnimatedVisibility(abierto) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
            carpetas.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(CarpetasMusica.nombre(c), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(start = 6.dp))
                    TextButton(onClick = {
                        CarpetasMusica.quitar(context, c)
                        carpetas = CarpetasMusica.lista(context)
                        BibliotecaCompartida.de(context).actualizar()
                    }) { Text("Quitar") }
                }
            }
            if (carpetas.isNotEmpty()) {
                var solo by remember { mutableStateOf(CarpetasMusica.soloEstas(context)) }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 6.dp, top = 4.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Solo estas carpetas", style = MaterialTheme.typography.bodyLarge)
                        Text(if (solo) "La biblioteca muestra solo lo que está dentro de estas carpetas"
                             else "Toda la música que Android conoce, más lo que Core encuentra en estas carpetas",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = solo, onCheckedChange = {
                        solo = it
                        CarpetasMusica.fijarSoloEstas(context, it)
                        BibliotecaCompartida.de(context).actualizar()
                    })
                }
            }
            Text(
                "Se agregan los archivos que Core lee y que Android no tiene en su biblioteca; " +
                    "lo que ya está en MediaStore se toma de ahí. Etiquetas y portadas las lee Core. Solo lectura: nada se escribe en tus archivos.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp, top = 4.dp)
            )
            Row {
                TextButton(onClick = {
                    // Empieza en la carpeta Música de la memoria interna
                    val inicio = android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Music")
                    runCatching { elegir.launch(inicio) }.onFailure { runCatching { elegir.launch(null) } }
                }) { Text("Agregar carpeta") }
                TextButton(onClick = { BibliotecaCompartida.de(context).actualizar() }) { Text("Volver a buscar") }
            }
        }
    }
}
