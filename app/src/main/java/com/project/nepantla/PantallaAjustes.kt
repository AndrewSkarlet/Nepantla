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
    BIBLIOTECA("Biblioteca", "Carpetas, artistas y grabaciones", R.drawable.ic_album),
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
            // Cada página: secciones de filas agrupadas (FilasAjustes.kt)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                when (seccion) {
                    null -> ListaDeSecciones { abierta = it }
                    SeccionAjustes.SONIDO -> AjustesSonido()
                    SeccionAjustes.SALIDAS -> AjustesSalidas()
                    SeccionAjustes.APARIENCIA -> AjustesApariencia()
                    SeccionAjustes.BIBLIOTECA -> AjustesBiblioteca(canciones)
                    SeccionAjustes.ACERCA -> AjustesAcercaDe(acciones, canciones)
                    SeccionAjustes.EXTENSIONES -> SeccionDeFilas("Complementos") {
                        fila("pronto") { FilaAjuste("Temas y complementos", "Próximamente") }
                    }
                    SeccionAjustes.ECUALIZADOR -> Column(Modifier.padding(horizontal = 16.dp)) { ContenidoEqPrueba() }
                    SeccionAjustes.PERFIL -> {}
                }
            }
        }
    }
}

@Composable
private fun ListaDeSecciones(onAbrir: (SeccionAjustes) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        // Simple · Avanzado (0.15.0 #4.2, TEMPORAL: lo reemplazan los modos de #5 y #6)
        GrupoConectado(
            opciones = listOf("Simple", "Avanzado"),
            seleccion = if (AjustesAudio.ajustesAvanzados) 1 else 0,
            onSeleccion = { AjustesAudio.cambiarAjustesAvanzados(it == 1) },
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
    // ----- Motor de reproducción (Nepantla Core, el único) -----
    SeccionDeFilas("Motor") {
        fila("motor") {
            FilaAjuste(
                "Motor de reproducción",
                if (AjustesAudio.motorNoDisponible) "Nepantla Core no se pudo cargar: no se puede reproducir música en este dispositivo (el motor solo existe para arm64)" +
                    (MotorNepantla.errorCarga?.let { ". $it" } ?: "")
                else "Nepantla Core: Symphonia + AAudio"
            )
        }
    }
    if (!MotorNepantla.disponible) return

    // ----- Remuestreo: SoXR (predeterminado, calidad alta o muy alta), Rubato FFT o Rubato Sinc -----
    val r = AjustesAudio.remuestreo
    val calidades = listOf(MotorNepantla.CalidadSoxr.ALTA, MotorNepantla.CalidadSoxr.MUY_ALTA)
    val fases = MotorNepantla.FaseSoxr.entries
    val esSoxr = r.tipo == MotorNepantla.TipoRemuestreo.SOXR
    val esSinc = r.tipo == MotorNepantla.TipoRemuestreo.RUBATO_SINC
    val avanzado = AjustesAudio.ajustesAvanzados
    SeccionDeFilas(if (avanzado) "Remuestreo · Avanzado" else "Remuestreo") {
        // TEMPORAL (0.15.0 #2): solo para probar Rubato en el reproductor; se rediseña después
        fila("remuestreador") {
            FilaControl("Remuestreador (temporal, para pruebas)", "${r.tipo.descripcion} · se aplica al instante en la canción que suena") {
                GrupoConectado(
                    fondoSinElegir = colorSobreTarjeta(),
                    opciones = REMUESTREADORES_REPRODUCTOR.map { it.nombre },
                    seleccion = REMUESTREADORES_REPRODUCTOR.indexOf(r.tipo),
                    onSeleccion = { AjustesAudio.cambiarRemuestreo(r.copy(tipo = REMUESTREADORES_REPRODUCTOR[it])) }
                )
            }
        }
        fila("destino") {
            FilaAjuste(
                "Frecuencia de salida",
                "Convierte a la frecuencia exacta del mezclador de Android (nunca sube por encima de ella) · aplica al reiniciar" +
                    (RutaSalidaActual.texto?.let { "\nAhora: $it" } ?: "")
            )
        }
        // SoXR y Rubato Sinc comparten los niveles Alta y Muy alta (0.15.0 #4)
        if (esSoxr || esSinc) fila("calidad") {
            FilaControl(
                "Calidad",
                if (esSinc) "Alta: interpolación cuadrática · Muy alta: cúbica (${r.longitudSinc} puntos)" else null
            ) {
                GrupoConectado(
                    fondoSinElegir = colorSobreTarjeta(),
                    opciones = calidades.map { it.nombre },
                    seleccion = calidades.indexOf(r.calidad),
                    onSeleccion = { AjustesAudio.cambiarRemuestreo(r.copy(calidad = calidades[it])) }
                )
            }
        }
        if (esSoxr) fila("fase") {
            FilaControl(
                "Fase del filtro",
                when (r.fase) {
                    MotorNepantla.FaseSoxr.LINEAL -> "Sin distorsión de fase; un pequeño eco antes de los golpes (pre-ringing)"
                    MotorNepantla.FaseSoxr.INTERMEDIA -> "Punto medio entre lineal y mínima"
                    MotorNepantla.FaseSoxr.MINIMA -> "Sin eco previo a los golpes; desplaza la fase en agudos"
                }
            ) {
                GrupoConectado(
                    fondoSinElegir = colorSobreTarjeta(),
                    opciones = fases.map { it.nombre },
                    seleccion = fases.indexOf(r.fase),
                    onSeleccion = { AjustesAudio.cambiarRemuestreo(r.copy(fase = fases[it])) }
                )
            }
        }
        // Solo en Avanzado: longitud del filtro de Rubato Sinc (TEMPORAL, sin diseño)
        if (esSinc && avanzado) fila("longitud_sinc") {
            FilaControl(
                "Longitud del filtro (Sinc)",
                when {
                    r.longitudSinc >= 512 -> "512 puntos: el filtro más empinado; casi el doble de CPU que 256"
                    r.longitudSinc >= 256 -> "256 puntos (predeterminado): plano hasta 20 kHz"
                    else -> "${r.longitudSinc} puntos: menos CPU, pero recorta agudos cerca de 20 kHz y deja pasar más alias"
                }
            ) {
                GrupoConectado(
                    fondoSinElegir = colorSobreTarjeta(),
                    opciones = LONGITUDES_SINC_AVANZADO.map { "$it" },
                    seleccion = LONGITUDES_SINC_AVANZADO.indexOf(r.longitudSinc),
                    onSeleccion = { AjustesAudio.cambiarRemuestreo(r.copy(longitudSinc = LONGITUDES_SINC_AVANZADO[it])) }
                )
            }
        }
        if (esSoxr) fila("empinado") {
            FilaInterruptor("Filtro empinado", "Conserva más agudos cerca del límite; un poco más de CPU", r.empinado) {
                AjustesAudio.cambiarRemuestreo(r.copy(empinado = it))
            }
        }
        if (r != REMUESTREO_PREDETERMINADO) fila("restaurar") {
            FilaAjuste(
                "Restaurar el remuestreo", "SoXR en calidad muy alta, fase lineal", icono = R.drawable.ic_restablecer,
                onClick = { AjustesAudio.cambiarRemuestreo(REMUESTREO_PREDETERMINADO) }
            )
        }
    }

    // ----- Margen antes de remuestrear y limitador (corrección 3) -----
    SeccionDeFilas("Margen y limitador") {
        fila("margen") {
            FilaControl(
                "Margen antes de remuestrear",
                "Solo cuando Core remuestrea: baja la señal antes del remuestreador para que los picos entre muestras no saturen. " +
                    "Si ReplayGain ya la baja, se aplica solo lo que falte. Sin remuestreo la salida no se toca."
            ) {
                Text(textoMargen(AjustesAudio.margenRemuestreo), style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = AjustesAudio.margenRemuestreo.toFloat(),
                    onValueChange = { AjustesAudio.cambiarMargenRemuestreo(it.toDouble()) },
                    valueRange = MARGEN_MINIMO_DB.toFloat()..0f,
                    steps = 17 // pasos de 0.5 dB
                )
            }
        }
        fila("limitador") {
            FilaInterruptor(
                "Limitador suave de picos",
                "Después del remuestreo, baja con suavidad lo que pasaría de −0.3 dBFS en lugar de recortarlo",
                AjustesAudio.limitadorSuave
            ) { AjustesAudio.cambiarLimitadorSuave(it) }
        }
        if (AjustesAudio.margenRemuestreo != MARGEN_PREDETERMINADO_DB || !AjustesAudio.limitadorSuave) fila("restaurar") {
            FilaAjuste(
                "Restaurar margen y limitador", "−3 dB con el limitador encendido", icono = R.drawable.ic_restablecer,
                onClick = {
                    AjustesAudio.cambiarMargenRemuestreo(MARGEN_PREDETERMINADO_DB)
                    AjustesAudio.cambiarLimitadorSuave(true)
                }
            )
        }
    }

    // ----- ReplayGain (bloque 4) -----
    SeccionDeFilas("ReplayGain") {
        val modos = ModoRg.entries
        fila("modo") {
            FilaControl(
                "Modo",
                when (AjustesAudio.modoRg) {
                    ModoRg.ALBUM -> "Ganancia del álbum (si falta, la de la pista): respeta las diferencias entre canciones"
                    ModoRg.PISTA -> "Ganancia de cada pista: todas suenan parejo"
                    ModoRg.APAGADO -> "Sin ReplayGain: Core no aplica ninguna ganancia"
                } + ". Sin etiquetas, Core mide la sonoridad (EBU R128) en segundo plano y la usa desde la siguiente reproducción; nunca se escribe en tus archivos."
            ) {
                GrupoConectado(
                    fondoSinElegir = colorSobreTarjeta(),
                    opciones = modos.map { it.nombre },
                    seleccion = modos.indexOf(AjustesAudio.modoRg),
                    onSeleccion = { AjustesAudio.cambiarModoRg(modos[it]) }
                )
            }
        }
        if (AjustesAudio.modoRg != ModoRg.APAGADO) {
            fila("preamp") {
                val preamp = AjustesAudio.preampRg
                FilaControl("Preamp: " + String.format(java.util.Locale.US, "%+.1f dB", preamp).replace('-', '−')) {
                    Slider(
                        value = preamp.toFloat(),
                        onValueChange = { AjustesAudio.cambiarPreampRg(it.toDouble()) },
                        valueRange = PREAMP_RG_MIN.toFloat()..PREAMP_RG_MAX.toFloat(),
                        steps = 23 // pasos de 0.5 dB
                    )
                }
            }
            fila("referencia") {
                FilaControl(
                    "Nivel de referencia (LUFS)",
                    "−18 LUFS es el de ReplayGain 2.0 (el de las etiquetas). Con la protección de pico, la ganancia nunca hace pasar de 0 dBFS. El volumen del sistema no cambia."
                ) {
                    GrupoConectado(
                        fondoSinElegir = colorSobreTarjeta(),
                        opciones = REFERENCIAS_RG.map { String.format(java.util.Locale.US, "%.0f", it).replace('-', '−') },
                        seleccion = REFERENCIAS_RG.indexOf(AjustesAudio.referenciaRg),
                        onSeleccion = { AjustesAudio.cambiarReferenciaRg(REFERENCIAS_RG[it]) }
                    )
                }
            }
        }
    }
}

@Composable
private fun AjustesSalidas() {
    val context = LocalContext.current
    SeccionDeFilas("Salida de audio") {
        fila("avanzado") {
            FilaInterruptor(
                "Modo de audio avanzado",
                "El reproductor muestra la ruta de salida (BitPerfect) en vez del formato",
                AjustesAudio.modoAvanzado
            ) { AjustesAudio.cambiarModoAvanzado(it) }
        }
        fila("cambiar") {
            FilaAjuste(
                "Cambiar salida de audio",
                RutaSalidaActual.texto ?: "Abre el selector de salida del sistema",
                onClick = { abrirSalidaDeAudio(context) }
            )
        }
    }
}

@Composable
private fun AjustesApariencia() {
    // Motor y estilo de color (para comparar Clásico contra los estilos HCT)
    var eligiendoEstilo by remember { mutableStateOf(false) }
    SeccionDeFilas("Tema y portada") {
        fila("estilo") {
            FilaAjuste("Estilo de color", PreferenciasVisuales.estilo.titulo, onClick = { eligiendoEstilo = true })
        }
        fila("ligera") {
            FilaInterruptor(
                "Portada ligera en el reproductor",
                "Una sola imagen con degradados, sin fondo desenfocado. Para teléfonos con GPU modesta",
                AjustesAudio.portadaLigera
            ) { AjustesAudio.cambiarPortadaLigera(it) }
        }
        fila("tema") { FilaAjuste("Tema", "Material You Expressive") }
    }
    if (eligiendoEstilo) {
        Solapa(onCerrar = { eligiendoEstilo = false }, completa = true) {
            Column(Modifier.navigationBarsPadding().padding(bottom = 20.dp)) {
                Box(Modifier.padding(horizontal = 16.dp)) { TituloHoja("Estilo de color") }
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    val estilos = EstiloColor.entries
                    estilos.forEachIndexed { i, e ->
                        Column(Modifier.fillMaxWidth().clip(formaEnGrupo(i, estilos.size)).background(colorTarjeta())) {
                            FilaAjuste(e.titulo, e.descripcion, onClick = { PreferenciasVisuales.cambiarEstilo(e) }) {
                                if (PreferenciasVisuales.estilo == e) {
                                    Icon(painterResource(R.drawable.ic_check), "Elegido", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AjustesBiblioteca(canciones: List<Cancion>) {
    val context = LocalContext.current
    // Carpetas de música (0.12.0, bloque 5b): MediaStore no indexa APE, WavPack ni DSD, así
    // que la app también recorre estas carpetas
    var carpetas by remember { mutableStateOf(CarpetasMusica.lista(context)) }
    var solo by remember { mutableStateOf(CarpetasMusica.soloEstas(context)) }
    var omitir by remember { mutableStateOf(CarpetasMusica.omitirGrabaciones(context)) }
    val elegir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { arbol ->
        if (arbol != null) {
            CarpetasMusica.agregar(context, arbol)
            carpetas = CarpetasMusica.lista(context)
            BibliotecaCompartida.de(context).actualizar()
            Toast.makeText(context, "Buscando música en ${CarpetasMusica.nombre(arbol)}…", Toast.LENGTH_SHORT).show()
        }
    }

    SeccionDeFilas("Carpetas de música") {
        carpetas.forEach { c ->
            fila("carpeta:$c") {
                FilaAjuste(CarpetasMusica.nombre(c), icono = R.drawable.ic_folder) {
                    IconButton(onClick = {
                        CarpetasMusica.quitar(context, c)
                        carpetas = CarpetasMusica.lista(context)
                        BibliotecaCompartida.de(context).actualizar()
                    }) { Icon(painterResource(R.drawable.ic_close), "Quitar carpeta") }
                }
            }
        }
        if (carpetas.isNotEmpty()) fila("solo") {
            FilaInterruptor(
                "Solo estas carpetas",
                if (solo) "La biblioteca muestra solo lo que está dentro de estas carpetas"
                else "Toda la música que Android conoce, más lo que Core encuentra en estas carpetas",
                solo,
                icono = R.drawable.ic_album
            ) {
                solo = it
                CarpetasMusica.fijarSoloEstas(context, it)
                BibliotecaCompartida.de(context).actualizar()
            }
        }
        fila("agregar") {
            FilaAjuste(
                "Agregar carpeta",
                "Para ver APE, WavPack y DSD, que Android no indexa, y las letras .lrc o .ttml. Solo lectura: nada se escribe en tus archivos",
                icono = R.drawable.ic_add,
                onClick = {
                    // Empieza en la carpeta Música de la memoria interna
                    val inicio = android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Music")
                    runCatching { elegir.launch(inicio) }.onFailure { runCatching { elegir.launch(null) } }
                }
            )
        }
        fila("buscar") {
            FilaAjuste(
                "Volver a buscar",
                if (carpetas.isEmpty()) "Actualiza la biblioteca con los archivos nuevos o borrados"
                else EscaneoPropio.ultimoResumen,
                icono = R.drawable.ic_search,
                onClick = { BibliotecaCompartida.de(context).actualizar() }
            )
        }
    }

    SeccionDeFilas("Contenido") {
        fila("grabaciones") {
            FilaInterruptor(
                "Omitir grabaciones",
                "No muestra lo que está en las carpetas «Records», «Recordings» o «Call recordings»",
                omitir,
                icono = R.drawable.ic_waveform
            ) {
                omitir = it
                CarpetasMusica.fijarOmitirGrabaciones(context, it)
                BibliotecaCompartida.de(context).actualizar()
            }
        }
    }

    AjustesDeArtistas(canciones)
}

@Composable
private fun AjustesAcercaDe(acciones: AccionesReproductor?, canciones: List<Cancion>) {
    val context = LocalContext.current
    var historialDiagnostico by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(RegistroErrores.leer(context)) }
    var viendoError by remember { mutableStateOf(false) }
    var toquesVersion by remember { mutableIntStateOf(0) }
    var avisoToques by remember { mutableStateOf<Toast?>(null) }
    var enLaboratorio by remember { mutableStateOf(false) }

    SeccionDeFilas("Diagnóstico") {
        fila("informes") {
            FilaAjuste(
                "Diagnóstico de reproducción",
                "Informes grabados. Para grabar uno, toca la etiqueta de formato en el reproductor",
                onClick = { historialDiagnostico = true }
            )
        }
        fila("error") {
            FilaAjuste(
                "Último error",
                error?.lineSequence()?.drop(4)?.firstOrNull { it.isNotBlank() } ?: "Sin errores registrados",
                onClick = if (error != null) ({ viendoError = true }) else null
            )
        }
    }
    if (historialDiagnostico) HistorialDiagnostico(onCerrar = { historialDiagnostico = false })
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
                    overflow = TextOverflow.Ellipsis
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

    // Llamada al motor (JNI): una sola vez, no en cada recomposición
    val versionMotor = remember { MotorNepantla.version() }
    SeccionDeFilas("Versiones") {
        fila("app") {
            FilaAjuste("Versión de la app", BuildConfig.VERSION_NAME, onClick = {
                if (AjustesAudio.opcionesDesarrollador) {
                    avisoToques?.cancel()
                    avisoToques = Toast.makeText(context, "Las opciones de desarrollador ya están activas", Toast.LENGTH_SHORT).also { it.show() }
                } else {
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
            })
        }
        fila("motor") { FilaAjuste("Versión del motor", versionMotor ?: "No incluido en esta compilación") }
        fila("interfaz") { FilaAjuste("Versión de la interfaz", BuildConfig.VERSION_INTERFAZ) }
    }
    CreadorYCreditos()
    // Laboratorio: herramienta interna, oculta tras «Opciones de desarrollador»
    // (como en Android: tocar 7 veces la versión de la app)
    if (AjustesAudio.opcionesDesarrollador) {
        SeccionDeFilas("Opciones de desarrollador") {
            fila("laboratorio") {
                FilaAjuste(
                    "Laboratorio del motor",
                    "Consola de diagnóstico del motor Nepantla, informes e historial de pruebas",
                    onClick = { enLaboratorio = true }
                )
            }
            fila("ocultar") {
                FilaAjuste("Ocultar opciones de desarrollador", onClick = { AjustesAudio.cambiarOpcionesDesarrollador(false) })
            }
        }
        if (enLaboratorio) PantallaLaboratorio(acciones, canciones) { enLaboratorio = false }
    }
}

// ---------- Biblioteca → Artistas ----------
//
// Dos opciones INDEPENDIENTES:
//  · portadas de álbumes como imagen de artista: todo local, funciona sin Internet;
//  · enriquecer con MusicBrainz: servicio externo opcional (apagado de fábrica).
@Composable
private fun AjustesDeArtistas(canciones: List<Cancion>) {
    val context = LocalContext.current
    val almacenMb = remember { EnriquecimientoArtistas.almacen(context) }
    val versionMb by almacenMb.version.collectAsState()
    val firmaMb = remember(versionMb) { EnriquecimientoArtistas.firma(context) }
    // Con lo que MusicBrainz ya confirmó (si algo), como en Biblioteca
    val artistas = remember(canciones, firmaMb) { EnriquecimientoArtistas.agrupar(context, canciones, agruparAlbumes(canciones)) }
    var avisando by remember { mutableStateOf(false) }
    val mb = AjustesArtistas.enriquecerMusicBrainz

    val filasMb = if (mb) filasDeMusicBrainz(artistas) else null

    SeccionDeFilas("Artistas") {
        fila("portadas") {
            FilaInterruptor(
                "Usar portadas de álbumes como imágenes de artistas",
                "Si un artista no tiene imagen propia, se usa la portada de uno de sus álbumes. Funciona sin Internet. La imagen que tú elijas siempre tiene prioridad",
                AjustesArtistas.usarPortadasDeAlbum,
                icono = R.drawable.ic_artist
            ) { AjustesArtistas.cambiarPortadasDeAlbum(it) }
        }
        fila("musicbrainz") {
            FilaInterruptor(
                "Enriquecer información con MusicBrainz",
                "Identifica a tus artistas en MusicBrainz y guarda su identificador, tipo, país y año de inicio. Es opcional y no trae fotografías",
                mb,
                icono = R.drawable.ic_info
            ) {
                if (it) avisando = true
                else { AjustesArtistas.cambiarMusicBrainz(false); EnriquecimientoArtistas.apagar(context) }
            }
        }
        if (mb) fila("datos") {
            FilaInterruptor(
                "Permitir datos móviles",
                if (AjustesArtistas.permitirDatosMoviles) "Consulta también con datos móviles" else "Solo con Wi-Fi",
                AjustesArtistas.permitirDatosMoviles,
                icono = R.drawable.ic_smartphone
            ) { AjustesArtistas.cambiarDatosMoviles(it) }
        }
        filasMb?.invoke(this)
    }

    if (avisando) {
        AlertDialog(
            onDismissRequest = { avisando = false },
            title = { BarrasDeHoja(ajustarBordes = false); Text("Enriquecer con MusicBrainz") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Qué se envía", style = MaterialTheme.typography.titleSmall)
                    Text("A musicbrainz.org se envía el nombre de cada artista de tu biblioteca, en minúsculas y sin acentos; " +
                        "también el de los colaboradores que aparecen en los créditos y aún no se han podido identificar. " +
                        "Solo si varios artistas de MusicBrainz tienen ese mismo nombre, se envían además hasta 3 títulos de álbumes de ese artista para distinguirlos.")
                    Text("Qué no se envía", style = MaterialTheme.typography.titleSmall)
                    Text("Ni canciones, ni rutas o nombres de archivo, ni tus listas, historial o datos personales. " +
                        "Como en cualquier sitio web, el servicio recibe tu dirección IP.")
                    Text("Qué se guarda", style = MaterialTheme.typography.titleSmall)
                    Text("El identificador (MBID), el tipo, el país y el año de inicio quedan en tu teléfono para no repetir consultas. " +
                        "Puedes borrarlos cuando quieras. Por defecto solo se usa Wi-Fi.")
                }
            },
            confirmButton = {
                TextButton(onClick = { avisando = false; AjustesArtistas.cambiarMusicBrainz(true) }) { Text("Activar") }
            },
            dismissButton = { TextButton(onClick = { avisando = false }) { Text("Cancelar") } }
        )
    }
}

// Las filas de MusicBrainz dentro de «Artistas»: avance, acciones y posibles duplicados
@Composable
private fun filasDeMusicBrainz(artistas: com.project.nepantla.artistas.BibliotecaArtistas): FilasDeSeccion.() -> Unit {
    val context = LocalContext.current
    val almacen = remember { EnriquecimientoArtistas.almacen(context) }
    val cola = remember { EnriquecimientoArtistas.cola(context) }
    val version by almacen.version.collectAsState()
    val estado by cola.estado.collectAsState()
    // Lo que se consulta: nombres sin resolver (candidatos) e identidades verificadas
    val claves = remember(artistas) { EnriquecimientoArtistas.trabajos(artistas).map { it.clave } }
    val nombres = remember(artistas) { artistas.artistas.associate { it.clave to it.nombre } + artistas.candidatos.associate { it.clave to it.nombre } }
    val resumen = remember(version, claves, estado.hechosEstaVez, estado.fase) { almacen.resumen(claves, System.currentTimeMillis()) }
    val duplicados = remember(version, claves) { almacen.posiblesDuplicados(claves) }
    var borrando by remember { mutableStateOf(false) }
    val avance = estado
    val fase = avance.fase
    val activa = fase == com.project.nepantla.artistas.musicbrainz.FaseCola.EJECUTANDO ||
        fase == com.project.nepantla.artistas.musicbrainz.FaseCola.ESPERANDO_RED
    val pausada = fase == com.project.nepantla.artistas.musicbrainz.FaseCola.PAUSADA
    val permitirDatos = AjustesArtistas.permitirDatosMoviles

    if (borrando) {
        AlertDialog(
            onDismissRequest = { borrando = false },
            title = { Text("Borrar datos de MusicBrainz") },
            text = { Text("Se quitan los identificadores y datos guardados en este teléfono. Tu biblioteca no cambia. Podrás volver a identificar a tus artistas cuando quieras.") },
            confirmButton = { TextButton(onClick = { borrando = false; EnriquecimientoArtistas.borrarDatos(context) }) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { borrando = false }) { Text("Cancelar") } }
        )
    }

    val detalle = buildList {
        if (resumen.ambiguos > 0) add("${resumen.ambiguos} ambiguos")
        if (resumen.sinCoincidencia > 0) add("${resumen.sinCoincidencia} sin coincidencia")
        if (resumen.errores > 0) add("${resumen.errores} con error")
        if (resumen.pendientes > 0) add("${resumen.pendientes} pendientes")
    }.joinToString(" · ")

    return {
        fila("avance") {
            FilaAjuste("${resumen.resueltos} de ${resumen.total} identificados", detalle.ifEmpty { null }, icono = R.drawable.ic_stats)
            if (activa || pausada) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (avance.totalEstaVez > 0) {
                        LinearProgressIndicator(
                            progress = { avance.hechosEstaVez.toFloat() / avance.totalEstaVez },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Text(
                        when (fase) {
                            com.project.nepantla.artistas.musicbrainz.FaseCola.ESPERANDO_RED ->
                                if (permitirDatos) "Esperando conexión…" else "Esperando conexión Wi-Fi…"
                            com.project.nepantla.artistas.musicbrainz.FaseCola.PAUSADA -> "En pausa"
                            else -> "Consultando · ${avance.actual?.let { nombres[it] ?: it } ?: ""}"
                        } + " (${avance.hechosEstaVez} de ${avance.totalEstaVez})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        fila("cola") {
            when {
                activa -> FilaAjuste("Pausar", "Puedes continuar después", icono = R.drawable.ic_pause,
                    onClick = { EnriquecimientoArtistas.pausar(context) })
                pausada -> FilaAjuste("Reanudar", "Sigue donde se quedó", icono = R.drawable.ic_play,
                    onClick = { EnriquecimientoArtistas.reanudar(context) })
                else -> {
                    val primera = resumen.resueltos == 0 && resumen.pendientes == resumen.total
                    FilaAjuste(
                        if (primera) "Identificar artistas" else "Continuar",
                        if (resumen.pendientes > 0) "Consulta los ${resumen.pendientes} que faltan" else "No queda ninguno pendiente",
                        icono = R.drawable.ic_play,
                        habilitada = resumen.pendientes > 0,
                        onClick = { EnriquecimientoArtistas.iniciar(context, artistas) }
                    )
                }
            }
        }
        if (resumen.sinCoincidencia + resumen.errores > 0) fila("reintentar") {
            FilaAjuste(
                "Reintentar los que fallaron", "Vuelve a consultar los que no tuvieron coincidencia o dieron error",
                icono = R.drawable.ic_restablecer,
                onClick = { EnriquecimientoArtistas.reintentar(context, artistas) }
            )
        }
        fila("borrar") {
            FilaAjuste(
                "Borrar datos", "Quita lo guardado de MusicBrainz en este teléfono",
                icono = R.drawable.ic_delete,
                onClick = { borrando = true }
            ) { Icon(painterResource(R.drawable.ic_chevron_right), null) }
        }
        if (duplicados.isNotEmpty()) fila("duplicados") {
            FilaAjuste(
                "Posibles duplicados",
                "Comparten identificador en MusicBrainz. Es solo informativo: no se fusionan.\n" +
                    duplicados.take(20).joinToString("\n") { d -> "• " + d.claves.joinToString(" ≈ ") { nombres[it] ?: it } },
                icono = R.drawable.ic_artist
            )
        }
    }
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
    SeccionDeFilas("Creador") {
        fila("creador") {
            FilaAjuste("AndrewSkarlet", "github.com/AndrewSkarlet", onClick = { runCatching { enlaces.openUri(GITHUB_CREADOR) } }) {
                Icon(painterResource(R.drawable.ic_chevron_right), null)
            }
        }
    }
    SeccionDeFilas("Créditos") {
        CREDITOS.forEach { (nombre, detalle) -> fila(nombre) { FilaAjuste(nombre, detalle) } }
    }
}
