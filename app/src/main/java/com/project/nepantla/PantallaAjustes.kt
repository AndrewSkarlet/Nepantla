package com.project.nepantla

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
        ListItem(
            headlineContent = { Text("Motor de reproducción Nepantla (experimental)") },
            supportingContent = {
                Text(
                    when {
                        !MotorNepantla.disponible -> "El motor no está incluido en esta compilación"
                        AjustesAudio.motorNepantla -> "Toda la app suena con el motor Nepantla (Symphonia + AAudio). Sin velocidad ni tono; puede haber un pequeño silencio entre canciones"
                        else -> "Ahora: ExoPlayer (Media3). Actívalo para usar el motor Nepantla en toda la app"
                    }
                )
            },
            trailingContent = {
                Switch(
                    checked = AjustesAudio.motorNepantla,
                    enabled = MotorNepantla.disponible,
                    onCheckedChange = { AjustesAudio.cambiarMotorNepantla(it) }
                )
            },
            colors = sinFondo
        )
        if (AjustesAudio.motorNepantla) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    MotorNepantla.TipoRemuestreo.NINGUNO to "Sin remuestreo",
                    MotorNepantla.TipoRemuestreo.SOXR to "SoXr",
                    MotorNepantla.TipoRemuestreo.RUBATO_FFT to "Rubato FFT"
                ).forEach { (t, n) ->
                    FilterChip(selected = AjustesAudio.remuestreoGlobal == t, onClick = { AjustesAudio.cambiarRemuestreoGlobal(t) }, label = { Text(n) })
                }
            }
        }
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
        var enLaboratorio by remember { mutableStateOf(false) }
        ListItem(
            headlineContent = { Text("Laboratorio del motor") },
            supportingContent = { Text("Consola de diagnóstico del motor Nepantla, informes e historial de pruebas") },
            colors = sinFondo,
            modifier = Modifier.clickable { enLaboratorio = true }
        )
        if (enLaboratorio) PantallaLaboratorio(acciones, canciones) { enLaboratorio = false }
        ListItem(
            headlineContent = { Text("Versión de la app") },
            supportingContent = { Text(BuildConfig.VERSION_NAME) },
            colors = sinFondo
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
