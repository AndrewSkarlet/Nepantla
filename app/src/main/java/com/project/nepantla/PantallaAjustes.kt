package com.project.nepantla

import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedContent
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
//
// Pantalla principal con categorías (modo «Simple»; «Avanzado» aún no existe). Cada
// categoría abre su propia página; «atrás» regresa a la lista.

private enum class SeccionAjustes(val titulo: String, val subtitulo: String, @DrawableRes val icono: Int) {
    PERFIL("Perfil", "Tu nombre, foto y biblioteca", R.drawable.ic_artist),
    SONIDO("Sonido", "Motor, remuestreo, ReplayGain", R.drawable.ic_volume_up),
    ECUALIZADOR("Ecualizador", "Ajusta el tono de tu música", R.drawable.ic_equalizer),
    SALIDAS("Salidas", "Dispositivo y ruta de audio", R.drawable.ic_speaker),
    APARIENCIA("Apariencia", "Color desde la portada", R.drawable.ic_grid),
    BIBLIOTECA("Biblioteca", "Carpetas, letras y grabaciones", R.drawable.ic_album),
    EXTENSIONES("Extensiones y temas", "Temas y complementos", R.drawable.ic_add),
    ACERCA("Acerca de", "Versiones y diagnóstico", R.drawable.ic_info)
}

@Composable
fun PantallaAjustes(
    acciones: AccionesReproductor? = null,
    canciones: List<Cancion> = emptyList(),
    colecciones: Colecciones
) {
    var abierta by rememberSaveable { mutableStateOf<SeccionAjustes?>(null) }
    var ecualizador by remember { mutableStateOf(false) }
    val scrollLista = rememberScrollState()
    BackHandler(enabled = abierta != null) { abierta = null }
    AlReseleccionar { if (abierta != null) abierta = null else scrollLista.animateScrollTo(0) }
    // Como pasar de pantalla: la nueva entra desde la derecha; al volver, al revés
    AnimatedContent(
        targetState = abierta,
        transitionSpec = {
            val avanza = targetState != null
            val muelle = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset(1, 1))
            (slideInHorizontally(muelle) { if (avanza) it else -it / 3 } + fadeIn(tween(220))) togetherWith
                (slideOutHorizontally(muelle) { if (avanza) -it / 3 else it } + fadeOut(tween(160)))
        },
        label = "paginaAjustes"
    ) { seccion ->
        // Perfil es la misma pantalla que se abre desde el saludo de Inicio
        if (seccion == SeccionAjustes.PERFIL) {
            Box(Modifier.fillMaxSize()) { PantallaPerfil(canciones, colecciones, onAtras = { abierta = null }) }
            return@AnimatedContent
        }
        // Con scroll: el mini reproductor y la barra de pestañas ya no tapan las últimas opciones
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(if (seccion == null) scrollLista else rememberScrollState())
                .statusBarsPadding()
                .padding(top = 24.dp, bottom = EspacioFinal)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = if (seccion == null) 20.dp else 16.dp, vertical = 8.dp)) {
                if (seccion != null) {
                    BotonBurbuja(icono = R.drawable.ic_back, descripcion = "Volver a Ajustes") { abierta = null }
                    Spacer(Modifier.width(14.dp))
                }
                Text(
                    seccion?.titulo ?: "Ajustes",
                    style = if (seccion == null) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.height(8.dp))
            // Las opciones de cada página son tarjetas agrupadas, como las listas
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                when (seccion) {
                    null -> ListaDeSecciones { if (it == SeccionAjustes.ECUALIZADOR) ecualizador = true else abierta = it }
                    SeccionAjustes.SONIDO -> AjustesSonido()
                    SeccionAjustes.SALIDAS -> AjustesSalidas()
                    SeccionAjustes.APARIENCIA -> AjustesApariencia()
                    SeccionAjustes.BIBLIOTECA -> AjustesBiblioteca()
                    SeccionAjustes.ACERCA -> AjustesAcercaDe(acciones, canciones)
                    SeccionAjustes.EXTENSIONES -> Tarjeta(0, 1) {
                        Text(
                            "Próximamente: temas y complementos.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp)
                        )
                    }
                    SeccionAjustes.ECUALIZADOR, SeccionAjustes.PERFIL -> {}
                }
            }
        }
    }
    if (ecualizador) PantallaEqPrueba(onCerrar = { ecualizador = false })
}

// Una tarjeta dentro del grupo de opciones (posición `i` de `total`)
@Composable
private fun Tarjeta(i: Int, total: Int, contenido: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(formaEnGrupo(i, total))
            .background(colorTarjeta()),
        content = contenido
    )
}

@Composable
private fun ListaDeSecciones(onAbrir: (SeccionAjustes) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        // Simple · Avanzado (deshabilitado por ahora)
        GrupoConectado(
            opciones = listOf("Simple", "Avanzado"),
            seleccion = 0,
            onSeleccion = {},
            deshabilitadas = setOf(1),
            modifier = Modifier.padding(top = 16.dp, bottom = 18.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SeccionAjustes.entries.forEachIndexed { i, s -> TarjetaSeccion(s, i, SeccionAjustes.entries.size) { onAbrir(s) } }
        }
    }
}

@Composable
private fun TarjetaSeccion(s: SeccionAjustes, i: Int, total: Int, onClick: () -> Unit) {
    // Expressive: al presionar, la tarjeta se vuelve píldora con rebote
    val toque = remember { MutableInteractionSource() }
    val presionada by toque.collectIsPressedAsState()
    val arriba by animateDpAsState(if (presionada) 36.dp else if (i == 0) 24.dp else 4.dp, spring(dampingRatio = 0.6f), label = "arriba")
    val abajo by animateDpAsState(if (presionada) 36.dp else if (i == total - 1) 24.dp else 4.dp, spring(dampingRatio = 0.6f), label = "abajo")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(
                RoundedCornerShape(
                    topStart = arriba.coerceAtLeast(0.dp), topEnd = arriba.coerceAtLeast(0.dp),
                    bottomStart = abajo.coerceAtLeast(0.dp), bottomEnd = abajo.coerceAtLeast(0.dp)
                )
            )
            .background(colorTarjeta())
            .clickable(interactionSource = toque, indication = androidx.compose.foundation.LocalIndication.current, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp)
    ) {
        if (s == SeccionAjustes.PERFIL) {
            AvatarPerfil(48.dp) // La foto, como en el saludo
        } else {
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(painterResource(s.icono), null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(s.titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(if (s == SeccionAjustes.PERFIL) PerfilUsuario.nombre else s.subtitulo, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AjustesSonido() {
    val sinFondo = ListItemDefaults.colors(containerColor = Color.Transparent)
    Tarjeta(0, if (MotorNepantla.disponible) 4 else 1) {
        // ----- Motor de reproducción (Nepantla Core, el único) -----
        ListItem(
            headlineContent = { Text("Motor de reproducción") },
            supportingContent = {
                Text(
                    if (AjustesAudio.motorNoDisponible) "Nepantla Core no se pudo cargar: no se puede reproducir música en este dispositivo (el motor solo existe para arm64)" +
                        (MotorNepantla.errorCarga?.let { ". $it" } ?: "")
                    else "Nepantla Core: Symphonia + AAudio"
                )
            },
            colors = sinFondo
        )
    }
    if (MotorNepantla.disponible) {
        Tarjeta(1, 4) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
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
                    destino = "Convierte a la frecuencia exacta del mezclador de Android (nunca sube por encima de ella)"
                )
                if (r != REMUESTREO_PREDETERMINADO) {
                    TextButton(onClick = { AjustesAudio.cambiarRemuestreo(REMUESTREO_PREDETERMINADO) }) { Text("Volver a SoXr Muy alta, fase lineal") }
                }
                RutaSalidaActual.texto?.let {
                    Text("Ahora: $it", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
                }
            }
        }
        Tarjeta(2, 4) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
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
            }
        }
        Tarjeta(3, 4) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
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
    }
}

@Composable
private fun AjustesSalidas() {
    val sinFondo = ListItemDefaults.colors(containerColor = Color.Transparent)
    Tarjeta(0, 2) {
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
    }
    Tarjeta(1, 2) {
        val context = LocalContext.current
        ListItem(
            headlineContent = { Text("Cambiar salida de audio") },
            supportingContent = { Text(RutaSalidaActual.texto ?: "Abre el selector de salida del sistema") },
            colors = sinFondo,
            modifier = Modifier.clickable { abrirSalidaDeAudio(context) }
        )
    }
}

@Composable
private fun AjustesApariencia() {
    val sinFondo = ListItemDefaults.colors(containerColor = Color.Transparent)
    Tarjeta(0, 3) {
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
    }
    Tarjeta(1, 3) {
        ListItem(
            headlineContent = { Text("Portada ligera en el reproductor") },
            supportingContent = { Text("Una sola imagen con degradados, sin fondo desenfocado. Para teléfonos con GPU modesta") },
            trailingContent = {
                Switch(checked = AjustesAudio.portadaLigera, onCheckedChange = { AjustesAudio.cambiarPortadaLigera(it) })
            },
            colors = sinFondo
        )
    }
    Tarjeta(2, 3) {
        ListItem(
            headlineContent = { Text("Tema") },
            supportingContent = { Text("Material You Expressive") },
            colors = sinFondo
        )
    }
}

@Composable
private fun AjustesBiblioteca() {
    val sinFondo = ListItemDefaults.colors(containerColor = Color.Transparent)
        val context = LocalContext.current
    Tarjeta(0, 2) {
        CarpetasDeMusica(sinFondo)
    }
    Tarjeta(1, 2) {
        var omitir by remember { mutableStateOf(CarpetasMusica.omitirGrabaciones(context)) }
        ListItem(
            headlineContent = { Text("Omitir grabaciones") },
            supportingContent = { Text("No muestra lo que está en las carpetas «Records», «Recordings» o «Call recordings»") },
            trailingContent = {
                Switch(checked = omitir, onCheckedChange = {
                    omitir = it
                    CarpetasMusica.fijarOmitirGrabaciones(context, it)
                    BibliotecaCompartida.de(context).actualizar()
                })
            },
            colors = sinFondo
        )
    }
        Text(
            "Para ver letras en archivos .lrc o .ttml, agrega en «Carpetas de música» la carpeta donde están tus canciones.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
}

@Composable
private fun AjustesAcercaDe(acciones: AccionesReproductor?, canciones: List<Cancion>) {
    val sinFondo = ListItemDefaults.colors(containerColor = Color.Transparent)
        var historialDiagnostico by remember { mutableStateOf(false) }
        Tarjeta(0, 2) {
        ListItem(
            headlineContent = { Text("Diagnóstico de reproducción") },
            supportingContent = { Text("Informes grabados. Para grabar uno, toca la etiqueta de formato en el reproductor") },
            colors = sinFondo,
            modifier = Modifier.clickable { historialDiagnostico = true }
        )
        }
        if (historialDiagnostico) HistorialDiagnostico(onCerrar = { historialDiagnostico = false })
        val context = LocalContext.current
        var error by remember { mutableStateOf(RegistroErrores.leer(context)) }
        var viendoError by remember { mutableStateOf(false) }
        Tarjeta(1, 2) {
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
        }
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
        TituloGrupo("Versiones")
        var toquesVersion by remember { mutableIntStateOf(0) }
        var avisoToques by remember { mutableStateOf<Toast?>(null) }
        Tarjeta(0, 3) {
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
        }
        Tarjeta(1, 3) {
        ListItem(
            headlineContent = { Text("Versión del motor") },
            // Llamada al motor (JNI): una sola vez, no en cada recomposición
            supportingContent = { Text(remember { MotorNepantla.version() } ?: "No incluido en esta compilación") },
            colors = sinFondo
        )
        }
        Tarjeta(2, 3) {
        ListItem(
            headlineContent = { Text("Versión de la interfaz") },
            supportingContent = { Text(BuildConfig.VERSION_INTERFAZ) },
            colors = sinFondo
        )
        }
        CreadorYCreditos()
        // Laboratorio: herramienta interna, oculta tras «Opciones de desarrollador»
        // (como en Android: tocar 7 veces la versión de la app)
        if (AjustesAudio.opcionesDesarrollador) {
            var enLaboratorio by remember { mutableStateOf(false) }
            TituloGrupo("Opciones de desarrollador")
            Tarjeta(0, 2) {
            ListItem(
                headlineContent = { Text("Laboratorio del motor") },
                supportingContent = { Text("Consola de diagnóstico del motor Nepantla, informes e historial de pruebas") },
                colors = sinFondo,
                modifier = Modifier.clickable { enLaboratorio = true }
            )
            }
            Tarjeta(1, 2) {
            ListItem(
                headlineContent = { Text("Ocultar opciones de desarrollador") },
                colors = sinFondo,
                modifier = Modifier.clickable { AjustesAudio.cambiarOpcionesDesarrollador(false) }
            )
            }
            if (enLaboratorio) PantallaLaboratorio(acciones, canciones) { enLaboratorio = false }
        }
}


// ---------- Carpetas de música (0.12.0, bloque 5b) ----------
// MediaStore no indexa APE, WavPack ni DSD: la app también recorre estas carpetas
@Composable
private fun CarpetasDeMusica(colores: ListItemColors) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var carpetas by remember { mutableStateOf(CarpetasMusica.lista(context)) }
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
        colors = colores
    )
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


@Composable
private fun TituloGrupo(texto: String) {
    Text(
        texto,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 32.dp, top = 20.dp, bottom = 8.dp)
    )
}

// ---------- Creador y créditos ----------

private const val GITHUB_CREADOR = "https://github.com/AndrewSkarlet"

// Lo que la app y el motor usan, con su licencia. Al añadir una dependencia, va aquí.
private val CREDITOS = listOf(
    "Kotlin y Jetpack Compose (Material 3)" to "Interfaz · Apache 2.0",
    "AndroidX (Core, Lifecycle, Activity, Palette, Graphics Shapes, Profile Installer)" to "Apache 2.0",
    "Media3 Session" to "Sesión multimedia y notificación · Apache 2.0",
    "Material Components for Android" to "Esquemas de color HCT · Apache 2.0",
    "Haze, de Chris Banes" to "Efecto de vidrio · Apache 2.0",
    "Rust" to "Lenguaje de Nepantla Core · MIT / Apache 2.0",
    "Symphonia" to "Decodificación de audio · MPL 2.0",
    "libopus" to "Decodificación de Opus · BSD",
    "WavPack" to "Decodificación de WavPack · BSD",
    "ape-decoder" to "Monkey's Audio · MIT / Apache 2.0",
    "libsoxr" to "Remuestreo · LGPL 2.1",
    "Rubato y audioadapter" to "Remuestreo · MIT / Apache 2.0",
    "ebur128" to "Sonoridad para ReplayGain · MIT",
    "AAudio, cpal y Oboe" to "Salida de audio · Apache 2.0",
    "jni, ndk, serde, ringbuf, log, android_logger, libc, cc" to "Piezas del motor · MIT / Apache 2.0"
)

@Composable
private fun CreadorYCreditos() {
    val enlaces = androidx.compose.ui.platform.LocalUriHandler.current
    val sinFondo = ListItemDefaults.colors(containerColor = Color.Transparent)
    TituloGrupo("Creador")
    Tarjeta(0, 1) {
        ListItem(
            headlineContent = { Text("AndrewSkarlet") },
            supportingContent = { Text("github.com/AndrewSkarlet") },
            trailingContent = { Icon(painterResource(R.drawable.ic_chevron_right), null) },
            colors = sinFondo,
            modifier = Modifier.clickable { runCatching { enlaces.openUri(GITHUB_CREADOR) } }
        )
    }
    TituloGrupo("Créditos")
    CREDITOS.forEachIndexed { i, (nombre, detalle) ->
        Tarjeta(i, CREDITOS.size) {
            ListItem(headlineContent = { Text(nombre) }, supportingContent = { Text(detalle) }, colors = sinFondo)
        }
    }
}
