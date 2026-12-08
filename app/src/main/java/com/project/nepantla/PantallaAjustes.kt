package com.project.nepantla

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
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
                    if (AjustesAudio.salidaDirecta) "BitPerfect: directo al DAC, sin remuestreo"
                    else "BitPerfect × Mixed: pasa por el mezclador de Android"
                )
            },
            trailingContent = {
                Switch(
                    checked = AjustesAudio.salidaDirecta,
                    enabled = AjustesAudio.modoAvanzado,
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
                    // En la reproducción normal solo los de razón fija ya probados
                    tipos = listOf(MotorNepantla.TipoRemuestreo.NINGUNO, MotorNepantla.TipoRemuestreo.SOXR, MotorNepantla.TipoRemuestreo.RUBATO_FFT),
                    titulo = "Remuestreo"
                )
                if (r != REMUESTREO_PREDETERMINADO) {
                    TextButton(onClick = { AjustesAudio.cambiarRemuestreo(REMUESTREO_PREDETERMINADO) }) { Text("Volver a SoXr Muy alta, fase lineal") }
                }
            }
        }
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
        // ----- Diagnóstico: registro de eventos para encontrar cierres -----
        ListItem(
            headlineContent = { Text("Efectos de desenfoque") },
            supportingContent = { Text("Vidrio de la barra y del mini reproductor, fondos difuminados. Apágalo si la app se traba") },
            trailingContent = {
                Switch(checked = AjustesAudio.efectosDesenfoque, onCheckedChange = { AjustesAudio.cambiarEfectosDesenfoque(it) })
            },
            colors = sinFondo
        )
        ListItem(
            headlineContent = { Text("Indicador de contenido explícito") },
            supportingContent = { Text("Lee la etiqueta de cada canción para mostrar la «E». Apágalo si sospechas que causa cierres") },
            trailingContent = {
                Switch(checked = AjustesAudio.mostrarExplicito, onCheckedChange = { AjustesAudio.cambiarMostrarExplicito(it) })
            },
            colors = sinFondo
        )
        ListItem(
            headlineContent = { Text("Registrar eventos") },
            supportingContent = { Text("Anota navegación, gestos, memoria, lecturas y bloqueos para saber por qué se cierra la app") },
            trailingContent = {
                Switch(checked = RegistroEventos.activo, onCheckedChange = { RegistroEventos.cambiarActivo(it) })
            },
            colors = sinFondo
        )
        var viendoRegistro by remember { mutableStateOf(false) }
        ListItem(
            headlineContent = { Text("Ver registro de eventos") },
            supportingContent = { Text("Copiar o compartir para enviarlo") },
            colors = sinFondo,
            modifier = Modifier.clickable { viendoRegistro = true }
        )
        if (viendoRegistro) {
            val registro = remember { RegistroEventos.leer(context) }
            val portapapeles = LocalClipboard.current
            val alcance = rememberCoroutineScope()
            AlertDialog(
                onDismissRequest = { viendoRegistro = false },
                title = { BarrasDeHoja(ajustarBordes = false); Text("Registro de eventos") },
                text = {
                    Text(
                        if (registro.isEmpty()) "Vacío. Activa «Registrar eventos», usa la app hasta que se cierre y vuelve aquí."
                        else registro.takeLast(4_000),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                    )
                },
                confirmButton = {
                    Row {
                        TextButton(onClick = {
                            // Compartir como texto (lo más reciente, hasta ~300 KB)
                            val envio = android.content.Intent(android.content.Intent.ACTION_SEND)
                                .setType("text/plain")
                                .putExtra(android.content.Intent.EXTRA_SUBJECT, "Registro de Nepantla")
                                .putExtra(android.content.Intent.EXTRA_TEXT, registro.takeLast(300_000))
                            context.startActivity(android.content.Intent.createChooser(envio, "Compartir registro"))
                        }, enabled = registro.isNotEmpty()) { Text("Compartir") }
                        TextButton(onClick = {
                            alcance.launch { portapapeles.setClipEntry(ClipEntry(ClipData.newPlainText("Registro de Nepantla", registro.takeLast(300_000)))) }
                            Toast.makeText(context, "Registro copiado", Toast.LENGTH_SHORT).show()
                        }, enabled = registro.isNotEmpty()) { Text("Copiar") }
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        RegistroEventos.borrar(context)
                        viendoRegistro = false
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
            supportingContent = { Text(MotorNepantla.version() ?: "No incluido en esta compilación") },
            colors = sinFondo
        )
        ListItem(
            headlineContent = { Text("Versión de la interfaz") },
            supportingContent = { Text(BuildConfig.VERSION_INTERFAZ) },
            colors = sinFondo
        )
    }
}
